package mahjong.mc.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.item.WalletItem;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.ViewSeat;
import mahjong.mc.link.SnapshotLink;
import mahjong.mc.net.ClientboundHand;
import mahjong.mc.net.ModNetwork;
import mahjong.mc.registry.ModItems;

/**
 * 服务端驱动：每张桌子按自己的节奏推进一步，并按 B1.2 的定案管理区块强制加载。
 *
 * <pre>
 * 注册   方块实体 onLoad（放置 / 区块加载都会走到）
 * 注销   TableBlock.onRemove（拆桌 / 爆炸 / /setblock；区块卸载<b>不</b>触发）
 * 推进   每个 level tick 末尾，每 {@value #STEP_TICKS} tick 调一次 {@link Table#step()}
 * 加载   牌局 RUNNING 时对桌子占用的区块下 force-load ticket，局间释放（Q21）
 * </pre>
 *
 * <p><b>为什么不是一次 pump 跑到底</b>：一次 {@code pump()} 会把"推到轮到真人为止"的
 * 十几步塞进同一个 tick（B0 踩过，坑 #33）。这里一步一个节拍，服务器不会被某张桌子卡住。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerTables {

    /** 人机每几步走一步（20 tick = 1 秒；6 tick ≈ 0.3 秒，和 B0 的观感接近）。 */
    private static final int STEP_TICKS = 6;
    /** 一局结束后隔多少 tick 开下一局（演示模式；40 tick = 2 秒）。 */
    private static final int NEXT_HAND_DELAY = 40;
    /**
     * 开局后先等多久再让第一个动作发生：骰子 + 发牌 + 20 tick 余量。
     *
     * <p>牌局在服务端、动画在客户端，不压住的话"发牌还没放完就有人打牌"（实机踩到）。
     * 人类桌同样需要这段时间看牌，所以这属于牌桌节奏，不属于表现层。
     * 多留的 20 tick 是给"视图包晚到"的：客户端要收到换局才会开始播动画。</p>
     */
    private static final int DEAL_PAUSE = DealPlan.PRESENT_TICKS + 20;

    /** 每张桌子的下一次推进时刻。 */
    private static final Map<BlockPos, Long> NEXT_STEP = new HashMap<>();
    /** 每张桌子当前的强制加载状态（避免每 tick 重复下/撤 ticket）。 */
    private static final Map<BlockPos, Boolean> FORCED = new HashMap<>();
    /** 局间等待：什么时候开下一局。 */
    private static final Map<BlockPos, Long> NEXT_HAND = new HashMap<>();

    /** 已经播报过结算的局号（每局只发一次）。 */
    private static final Map<BlockPos, Integer> SETTLED = new HashMap<>();

    /** 响应窗口超时（规则 19：10–15 秒）。 */
    private static final int RESPONSE_TICKS = 12 * 20;
    /**
     * 自己回合出牌超时（规则 19b 的「参数」）。
     *
     * <p>规则建议 15 秒，但第一次玩的人要边看手牌边敲命令，15 秒根本不够 ——
     * 实机测试时两个人都是这么被踢的。测试期放宽到 60 秒；正式上线改回 15 只需改这一个数。</p>
     */
    private static final int DISCARD_SECONDS = 60;
    private static final int DISCARD_TICKS = DISCARD_SECONDS * 20;
    /** 掉线宽限（规则 19b：60 秒）。 */
    private static final int OFFLINE_TICKS = 60 * 20;

    /** 每张桌子"正在等谁"的计时起点。 */
    private static final Map<BlockPos, Turn> TURN = new HashMap<>();
    /** 掉线的人从什么时候开始算宽限。 */
    private static final Map<java.util.UUID, Long> OFFLINE_SINCE = new HashMap<>();

    /** 一次等待：等哪个座位、等什么、什么时候开始。 */
    private record Turn(Seat seat, Table.Waiting kind, long since, java.util.UUID uuid) {
    }

    /** 玩家 → 他坐的那张桌子（主块坐标）。B1.4 的座位登记。 */
    private static final Map<UUID, BlockPos> SEATED = new HashMap<>();
    /** 掉线时来不及还的钱：下次登录再还。 */
    private static final Map<UUID, Integer> PENDING = new HashMap<>();
    /** 本局已经用聊天栏提示过的人（每条只发一次）。 */
    private static final java.util.Set<String> TOLD = new java.util.HashSet<>();

    /** 已经提示过"轮到你"的那一步，避免每 tick 刷屏。 */
    private static final Map<BlockPos, String> LAST_HINT = new HashMap<>();

    private ServerTables() {
    }

    public static void register(ServerLevel level, BlockPos master) {
        TableStore.get(level).getOrCreate(master).enableDemo();
    }

    public static void unregister(ServerLevel level, BlockPos master) {
        // 拆桌之前先把坐着的人的钱还了，否则钱跟着桌子一起消失
        refundSeated(level, master);
        TableStore.get(level).remove(master);
        force(level, master, false);
        FORCED.remove(master);
        NEXT_STEP.remove(master);
        NEXT_HAND.remove(master);
    }

    private static void refundSeated(ServerLevel level, BlockPos master) {
        Table table = TableStore.get(level).get(master);
        if (table == null) {
            return;
        }
        for (Map.Entry<UUID, BlockPos> entry : new HashMap<>(SEATED).entrySet()) {
            if (!entry.getValue().equals(master)) {
                continue;
            }
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
            SEATED.remove(entry.getKey());
            if (player == null || !(player.level() instanceof ServerLevel)) {
                continue;
            }
            Seat seat = table.seatOf(player.getId());
            if (seat == null) {
                continue;
            }
            int amount = table.player(seat).wallet;
            giveEscrow(player, amount);
            message(player, "桌子被拆了，取回托管 " + amount + " 钻");
        }
    }

    /** 玩家坐的桌子（没有就 null）。 */
    public static Table seatedTable(ServerPlayer player) {
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null || !(player.level() instanceof ServerLevel level)) {
            return null;
        }
        return table(level, pos);
    }

    /** 右键牌桌：普通右键入座，潜行右键离桌。 */
    public static InteractionResult interact(ServerPlayer player, ServerLevel level, BlockPos master) {
        Table table = table(level, master);
        if (table == null) {
            return InteractionResult.PASS;
        }
        if (player.isShiftKeyDown()) {
            leave(player, table);
        } else {
            sit(player, table, master);
        }
        return InteractionResult.CONSUME;
    }

    /**
     * 入座 + 钱包托管。
     *
     * <p>钱包里的钻石当场清空、余额记到牌桌上（{@code Table.Player.wallet}）——
     * 打牌期间钱包是空的，掉了也不心疼；离桌时按余额装回来。</p>
     */
    private static void sit(ServerPlayer player, Table table, BlockPos master) {
        if (seatedTable(player) != null) {
            message(player, "你已经在一张桌子上了（潜行右键离桌）");
            return;
        }
        // 演示局可以随时收掉；真人的局才锁桌（规则 32）
        if (!table.isDemoMode() && table.phase() == Table.Phase.RUNNING) {
            message(player, "局中不能加入（规则 32）");
            return;
        }
        Seat seat = Seat.of(ViewSeat.of(
                player.getX() - (master.getX() + 2.5),
                player.getZ() - (master.getZ() + 2.5)));
        Table.Player current = table.player(seat);
        if (current != null && current.human && current.id != Table.DEMO_PLAYER_ID) {
            message(player, seat + " 已经有人了，换一侧站");
            return;
        }
        // 把身上所有钱包一起托管（有多个钱包时不能只算第一个）
        int amount = 0;
        boolean anyWallet = false;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() instanceof WalletItem) {
                amount += WalletItem.drain(stack);
                anyWallet = true;
            }
        }
        if (!anyWallet) {
            message(player, "背包里要有麻将钱包（右键钱包可以放钻石）");
            return;
        }
        if (table.isDemoMode()) {
            table.endDemo();
        }
        try {
            table.sit(new Table.Player(player.getId(), player.getUUID(),
                    player.getName().getString(), true, amount), seat);
        } catch (IllegalStateException ex) {
            giveEscrow(player, amount);
            message(player, ex.getMessage() == null ? "入座失败，钱已退回" : ex.getMessage() + "（钱已退回）");
            return;
        }
        SEATED.put(player.getUUID(), master);
        message(player, "入座 " + seat + "，托管 " + amount + " 钻（轮到你就用 /mahjong d 1m 出牌，打不出就 /mahjong 看帮助）");    }

    private static void leave(ServerPlayer player, Table table) {
        Seat seat = table.seatOf(player.getId());
        if (seat == null) {
            message(player, "你没坐在这张桌子上");
            return;
        }
        int amount = table.player(seat).wallet;
        table.leave(player.getId());
        SEATED.remove(player.getUUID());
        giveEscrow(player, amount);
        message(player, "离桌，取回 " + amount + " 钻");
    }

    /** 把托管的钱装回钱包（没有钱包就发一个新的，装不下就掉在脚下）。 */
    public static void giveEscrow(ServerPlayer player, int amount) {
        int left = amount;
        int guard = 0;
        while (left > 0 && guard++ < 64) {
            int slot = findWallet(player);
            if (slot >= 0) {
                left = WalletItem.fill(player.getInventory().getItem(slot), left);
                if (left <= 0) {
                    return;
                }
            }
            ItemStack wallet = new ItemStack(ModItems.WALLET.get());
            left = WalletItem.fill(wallet, left);
            if (!player.getInventory().add(wallet)) {
                player.drop(wallet, false);
            }
        }
    }

    private static int findWallet(Player player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            if (player.getInventory().getItem(i).getItem() instanceof WalletItem) {
                return i;
            }
        }
        return -1;
    }

    private static void message(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), false);
    }

    // ------------------------------------------------------------------
    // 掉线：先给 60 秒宽限，过了才判离桌（规则 19b）
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 座位保留、钱留在桌上：60 秒内回来还能接着打（规则 19b）
        if (SEATED.containsKey(player.getUUID())) {
            OFFLINE_SINCE.put(player.getUUID(), player.level().getGameTime());
            MahjongMod.LOG.info("[mahjong] {} 掉线，开始 60 秒宽限", player.getName().getString());
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        OFFLINE_SINCE.remove(player.getUUID());
        Integer amount = PENDING.remove(player.getUUID());
        if (amount != null && amount > 0) {
            giveEscrow(player, amount);
        }

        // B1.8：重连回原来的座位。认人靠 UUID —— 重连后实体 id 会变
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        Table table = table(level, pos);
        Seat seat = table == null ? null : table.seatOf(player.getUUID());
        if (seat == null) {
            SEATED.remove(player.getUUID());
            return;
        }
        table.rebind(player.getUUID(), player.getId());
        // 宽限期里不累计出牌超时，回来重新计时
        TURN.remove(pos);
        pushView(level, pos, player);
        message(player, "已回到 " + seat + " 座（牌局还在）");
        MahjongMod.LOG.info("[mahjong] {} 重连回到 {} 座", player.getName().getString(), seat);
    }

    /**
     * 重连时只补发给他一个人：公开视图 + 他自己的手牌。
     *
     * <p>平时这两样都是"版本变了才发"，而重连时版本可能早就停在原处（比如局间），
     * 所以必须在登录那一刻主动推一次，否则他要等到下一次状态变化才看得见牌。</p>
     */
    private static void pushView(ServerLevel level, BlockPos pos, ServerPlayer player) {
        if (level.getBlockEntity(pos) instanceof TableBlockEntity be) {
            player.connection.send(ClientboundBlockEntityDataPacket.create(be));
        }
        Table table = table(level, pos);
        if (table == null || table.game() == null) {
            return;
        }
        Seat seat = table.seatOf(player.getUUID());
        if (seat == null) {
            return;
        }
        GameState game = table.game();
        int[] kinds = SnapshotLink.handForDisplay(game.hand(seat), game.lastDrawnKind());
        ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new ClientboundHand(pos, seat.index(), kinds, SnapshotLink.melds(game.hand(seat), true)));
    }

    /** 取某张桌子（不在服务端或没登记时返回 null）。 */
    public static Table table(Level level, BlockPos master) {
        if (!(level instanceof ServerLevel server)) {
            return null;
        }
        return TableStore.get(server).get(master);
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.level.isClientSide()) {
            return;
        }
        if (!(event.level instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        expireOffline(level, now);
        for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
            BlockPos pos = entry.getKey();
            Table table = entry.getValue();

            // 1) 开局 / 下一局。B1.1 还没有入座，先由演示模式把牌局跑起来。
            drive(table, pos, now);

            // 2) 超时（B1.6）：响应 12 秒 → 过；出牌 15 秒 → 判离桌
            tickTurnTimeout(level, table, pos, now);

            // 3) 结算（B1.7）：一局结束时给桌上的人播一条战报（每人一份文字，才看得清）
            announceSettlement(level, table, pos);

            // 2) 区块：局中强制加载，局间释放（B1.2，Q21）
            boolean want = table.phase() == Table.Phase.RUNNING;
            Boolean had = FORCED.get(pos);
            if (had == null || had != want) {
                force(level, pos, want);
                FORCED.put(pos, want);
            }

            // 3) 推进：每张桌子各走各的节奏
            Long next = NEXT_STEP.get(pos);
            if (next == null || now >= next) {
                NEXT_STEP.put(pos, now + STEP_TICKS);
                table.step();
                hintTurn(level, table, pos);
                // 诊断：确认"开局 → 第一个动作"隔了发牌那么久（DEV 用，只在第 1 局打一条）
                if (table.handNumber() == 1 && table.game() != null
                        && table.game().actions().size() == 1) {
                    MahjongMod.LOG.info("[mahjong] {} 第一个动作", pos.toShortString());
                }
            }
        }
    }

    /**
     * 一局结束的战报（B1.7）。
     *
     * <p>桌上亮牌解决"看得见"，这条文字解决"看得清"：谁胡的、胡的什么牌、多少倍、
     * 谁付谁收。<b>每个客户端收到的都是同一份</b>，所以不存在"对面读倒"的问题。</p>
     */
    private static void announceSettlement(ServerLevel level, Table table, BlockPos pos) {
        if (table.phase() != Table.Phase.SETTLING) {
            return;
        }
        Integer done = SETTLED.get(pos);
        if (done != null && done == table.handNumber()) {
            return;
        }
        SETTLED.put(pos, table.handNumber());
        GameState game = table.game();
        if (game == null) {
            return;
        }
        StringBuilder head = new StringBuilder("第 " + table.handNumber() + " 局：");
        if (game.endReason() == GameState.EndReason.WIN) {
            head.append(game.winner()).append("家 和牌");
            if (game.winTile() >= 0) {
                head.append(" ").append(mahjong.core.Tile.name(game.winTile()));
            }
            head.append(" ×").append(game.winResult().multiplier);
            if (!game.winResult().parts.isEmpty()) {
                head.append("（").append(String.join(" ", game.winResult().parts)).append("）");
            }
            head.append(game.winFrom() == null ? " 自摸" : " 点炮 " + game.winFrom());
        } else if (game.endReason() == GameState.EndReason.DRAW) {
            head.append("流局，本局作废");
        } else {
            head.append("中止（有人离桌），本局作废");
        }

        StringBuilder detail = new StringBuilder(
                game.settlement() != null ? "收付：" : "得分：");
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p == null) {
                continue;
            }
            if (game.settlement() != null) {
                int net = game.settlement().received[s.index()] - game.settlement().paid[s.index()];
                detail.append(p.name).append(' ').append(net >= 0 ? "+" : "").append(net).append(" · ");
            } else {
                detail.append(p.name).append(' ').append(game.score(s)).append(" 分 · ");
            }
        }
        String text = head + "\n" + detail + "（/mahjong confirm 开下一局）";

        Component message = Component.literal(text);
        for (ServerPlayer player : level.players()) {
            if (!SEATED.containsKey(player.getUUID())) {
                continue;
            }
            if (!SEATED.get(player.getUUID()).equals(pos)) {
                continue;
            }
            player.sendSystemMessage(message);
        }
        MahjongMod.LOG.info("[mahjong] {} {}", pos.toShortString(), head);
    }

    /**
     * 掉线宽限：60 秒没回来 → 判离桌（规则 19b / 33c），钱先记着、下次登录还。
     */
    private static void expireOffline(ServerLevel level, long now) {
        if (OFFLINE_SINCE.isEmpty()) {
            return;
        }
        for (java.util.UUID uuid : new ArrayList<>(OFFLINE_SINCE.keySet())) {
            if (now - OFFLINE_SINCE.get(uuid) < OFFLINE_TICKS) {
                continue;
            }
            OFFLINE_SINCE.remove(uuid);
            if (level.getServer().getPlayerList().getPlayer(uuid) != null) {
                continue;
            }
            BlockPos pos = SEATED.remove(uuid);
            if (pos == null) {
                continue;
            }
            Table table = table(level, pos);
            if (table == null) {
                continue;
            }
            Seat seat = table.seatOf(uuid);
            if (seat == null) {
                continue;
            }
            int amount = table.player(seat).wallet;
            table.leave(uuid);
            PENDING.put(uuid, amount);
            MahjongMod.LOG.info("[mahjong] {} 掉线超过 60 秒，判离桌（托管 {} 钻待领）",
                    pos.toShortString(), amount);
        }
    }

    /**
     * 回合超时。
     *
     * <ul>
     *   <li>响应窗口 12 秒 → 视为「过」（规则 19）</li>
     *   <li>该出牌 15 秒 → 判离桌（规则 19b → 33c），托管退回</li>
     *   <li>对方已掉线时不叠加出牌超时 —— 交给 60 秒宽限</li>
     * </ul>
     */
    private static void tickTurnTimeout(ServerLevel level, Table table, BlockPos pos, long now) {
        Table.Waiting kind = table.waitingFor();
        Seat seat = table.waitingSeat();
        if (kind == Table.Waiting.NONE || seat == null) {
            TURN.remove(pos);
            return;
        }
        Table.Player who = table.player(seat);
        if (who == null) {
            TURN.remove(pos);
            return;
        }
        if (who.uuid != null && OFFLINE_SINCE.containsKey(who.uuid)) {
            TURN.remove(pos);
            return;
        }
        Turn turn = TURN.get(pos);
        if (turn == null || turn.seat() != seat || turn.kind() != kind) {
            TURN.put(pos, new Turn(seat, kind, now, who.uuid));
            return;
        }
        int limit = kind == Table.Waiting.RESPONSE ? RESPONSE_TICKS : DISCARD_TICKS;
        int left = limit - (int) (now - turn.since());
        if (left > 0) {
            if (left % 20 == 0) {
                for (Map.Entry<java.util.UUID, BlockPos> e : SEATED.entrySet()) {
                    if (e.getValue().equals(pos)) {
                        ServerPlayer p = level.getServer().getPlayerList().getPlayer(e.getKey());
                        if (p != null && table.seatOf(p.getId()) == seat) {
                            p.displayClientMessage(Component.literal("还剩 " + (left / 20) + " 秒"), true);
                        }
                    }
                }
            }
            return;
        }
        TURN.remove(pos);
        if (kind == Table.Waiting.RESPONSE) {
            table.timeoutResponse();
            MahjongMod.LOG.info("[mahjong] {} 响应超时 → 视为过", pos.toShortString());
            return;
        }
        int amount = who.wallet;
        ServerPlayer player = turn.uuid() == null ? null
                : level.getServer().getPlayerList().getPlayer(turn.uuid());
        table.timeoutDiscard();
        if (turn.uuid() != null) {
            SEATED.remove(turn.uuid());
        }
        if (player != null) {
            giveEscrow(player, amount);
            message(player, "出牌超时，判离桌（规则 19b）；托管 " + amount + " 钻已退回");
        } else if (turn.uuid() != null) {
            PENDING.put(turn.uuid(), amount);
        }
        MahjongMod.LOG.info("[mahjong] {} 出牌超时 → 判离桌", pos.toShortString());
    }

    /**
     * 让桌子自己往下走：等着的开一局、打完的停几秒再开下一局。
     *
     * <p><b>B1.1 的临时逻辑</b>：演示模式替真人点"确认下一局"（规则 31 的流程照走，
     * 只是点头的是占位玩家）。B1.4 接上入座、B1.6 接上超时之后，这段换成真正的确认与超时。</p>
     */
    private static void drive(Table table, BlockPos pos, long now) {
        if (table.phase() == Table.Phase.WAITING) {
            NEXT_HAND.remove(pos);
            try {
                table.startHand();
                // 骰子 + 发牌放完之前不许有任何动作，否则动画没放完牌河就多了一张
                NEXT_STEP.put(pos, now + DEAL_PAUSE);
                if (table.handNumber() == 1) {
                    MahjongMod.LOG.info("[mahjong] {} 第 1 局开始，庄家 {}", pos.toShortString(), table.dealer());
                }
            } catch (IllegalStateException ex) {
                // 桌上没人（B1.4 之前只有演示占位玩家会在这里兜住）
                MahjongMod.LOG.debug("[mahjong] 开不了局：{}", ex.getMessage());
            }
            return;
        }
        if (table.phase() != Table.Phase.SETTLING) {
            return;
        }
        if (!table.isDemoMode()) {
            // 真人桌：所有人点了确认就开下一局（规则 31），不替他们点头
            if (table.allConfirmed()) {
                NEXT_HAND.remove(pos);
                try {
                    table.startHand();
                    NEXT_STEP.put(pos, now + DEAL_PAUSE);
                    MahjongMod.LOG.info("[mahjong] {} 第 {} 局开始，庄家 {}",
                            pos.toShortString(), table.handNumber(), table.dealer());
                } catch (IllegalStateException ex) {
                    MahjongMod.LOG.debug("[mahjong] 下一局开不了：{}", ex.getMessage());
                }
            }
            return;
        }
        Long at = NEXT_HAND.get(pos);
        if (at == null) {
            NEXT_HAND.put(pos, now + NEXT_HAND_DELAY);
            GameState g = table.game();
            if (g != null && g.endReason() == GameState.EndReason.WIN) {
                MahjongMod.LOG.info("[mahjong] {} 第 {} 局：{} 和牌 ×{}", pos.toShortString(),
                        table.handNumber(), table.dealer(), g.winResult().multiplier);
            } else if (g != null) {
                MahjongMod.LOG.info("[mahjong] {} 第 {} 局：{}", pos.toShortString(),
                        table.handNumber(), g.endReason());
            }
            return;
        }
        if (now < at) {
            return;
        }
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p != null && p.human) {
                table.confirm(p.id);
            }
        }
        if (table.allConfirmed()) {
            NEXT_HAND.remove(pos);
            try {
                table.startHand();
                NEXT_STEP.put(pos, now + DEAL_PAUSE);
            } catch (IllegalStateException ex) {
                MahjongMod.LOG.debug("[mahjong] 下一局开不了：{}", ex.getMessage());
            }
        }
    }

    /**
     * 轮到真人时在动作条上提示一句（D1 的雏形；B1.6 会换成带倒计时的提醒）。
     */
    private static void hintTurn(ServerLevel level, Table table, BlockPos pos) {
        GameState game = table.game();
        if (game == null) {
            return;
        }
        Seat actor = game.actor();
        if (actor == null) {
            return;
        }
        Table.Player who = table.player(actor);
        if (who == null || !who.human) {
            return;
        }
        String key = table.handNumber() + ":" + game.actions().size() + ":" + actor;
        if (key.equals(LAST_HINT.get(pos))) {
            return;
        }
        LAST_HINT.put(pos, key);
        StringBuilder sb = new StringBuilder("轮到你（").append(actor).append("）");
        for (GameState.Option option : game.options()) {
            if (option.type == GameState.ActionType.WIN) {
                sb.append(" · 能胡！");
                break;
            }
        }
        sb.append(" · /mahjong info 看手牌");
        Component text = Component.literal(sb.toString());
        for (Map.Entry<UUID, BlockPos> entry : SEATED.entrySet()) {
            if (!entry.getValue().equals(pos)) {
                continue;
            }
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player != null && table.seatOf(player.getId()) == actor) {
                player.displayClientMessage(text, true);
                String told = "hint" + table.handNumber() + ":" + actor;
                if (!TOLD.contains(told)) {
                    TOLD.add(told);
                    player.sendSystemMessage(Component.literal(
                            "你出牌：/mahjong d <牌>（Tab 补全），" + DISCARD_SECONDS + " 秒不出会判离桌"));
                }
            }
        }
    }

    /** 命令版离桌（潜行右键也可以）。 */
    public static void leaveByCommand(ServerPlayer player) {
        Table table = seatedTable(player);
        if (table == null) {
            message(player, "你没坐在麻将桌上");
            return;
        }
        leave(player, table);
    }

    /**
     * 对桌子占用的区块下 / 撤强制加载。
     *
     * <p>5×5 的桌子从角上放，最多跨 <b>2×2 = 4 个区块</b>（B1.2 的注意点）。</p>
     */
    private static void force(ServerLevel level, BlockPos master, boolean forced) {
        int x0 = master.getX() >> 4;
        int z0 = master.getZ() >> 4;
        int x1 = (master.getX() + 4) >> 4;
        int z1 = (master.getZ() + 4) >> 4;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                level.setChunkForced(cx, cz, forced);
            }
        }
    }
}
