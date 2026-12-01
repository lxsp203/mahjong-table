package mahjong.mc.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;

import mahjong.core.Seat;
import mahjong.game.DealGate;
import mahjong.game.GameState;
import mahjong.game.SeatView;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.item.WalletItem;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.ViewSeat;
import mahjong.mc.link.SnapshotLink;
import mahjong.mc.net.ClientboundHand;
import mahjong.mc.net.ClientboundSeatState;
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
    /** 每张桌子当前的开牌门（骰子 + 发牌 + 视图包余量）。 */
    private static final Map<BlockPos, DealGate> GATES = new HashMap<>();
    /** 每张桌子当前的强制加载状态（避免每 tick 重复下/撤 ticket）。 */
    private static final Map<BlockPos, Boolean> FORCED = new HashMap<>();
    /** 局间等待：什么时候开下一局。 */
    private static final Map<BlockPos, Long> NEXT_HAND = new HashMap<>();
    /** 局末确认截止时刻（规则 33b：不点确认超时 → 视为离桌）。 */
    private static final Map<BlockPos, Long> CONFIRM = new HashMap<>();
    /** 筹备期：第一个人坐下之后，等到什么时候才开局。 */
    private static final Map<BlockPos, Long> LOBBY = new HashMap<>();
    /** 局中右键排队：这一局结束后按顺序入座。 */
    private static final Map<BlockPos, java.util.LinkedHashSet<UUID>> QUEUE = new HashMap<>();

    /** 筹备期/局间秒数；V1 联机测试可用 -Dmahjong.lobbySeconds=180 拉长。 */
    private static final int LOBBY_SECONDS = Integer.getInteger("mahjong.lobbySeconds", 20);
    /** 坐下后的筹备期（可以等人，也可以 /mahjong start 跳过）。 */
    private static final int LOBBY_START_TICKS = LOBBY_SECONDS * 20;
    /** 一局打完到下一局之间的窗口（同样可以跳过）。 */
    private static final int LOBBY_BETWEEN_TICKS = LOBBY_SECONDS * 20;
    /**
     * 局末确认窗口：30 秒不确认 → 视为离桌（规则 33b）。
     *
     * <p>V1 单人控四个客户端时可用 {@code -Dmahjong.confirmSeconds=300} 放宽；
     * 规则值不变，只是测试档。</p>
     */
    private static final int CONFIRM_SECONDS = Integer.getInteger("mahjong.confirmSeconds", 30);
    private static final int CONFIRM_TICKS = CONFIRM_SECONDS * 20;

    /** 已经播报过结算的局号（每局只发一次）。 */
    private static final Map<BlockPos, Integer> SETTLED = new HashMap<>();

    /**
     * 响应窗口超时（规则 19：10–15 秒）。
     *
     * <p>V1 单人控四个客户端时可用 {@code -Dmahjong.responseSeconds=60} 放宽。</p>
     */
    private static final int RESPONSE_SECONDS = Integer.getInteger("mahjong.responseSeconds", 12);
    private static final int RESPONSE_TICKS = RESPONSE_SECONDS * 20;
    /**
     * 自己回合出牌超时（规则 19b：15 秒）。
     *
     * <p>2026-11-30 从测试期的 60 秒改回规则值。V1 单人控四个客户端时可用
     * {@code -Dmahjong.discardSeconds=120} 放宽；规则值不变。</p>
     */
    private static final int DISCARD_SECONDS = Integer.getInteger("mahjong.discardSeconds", 15);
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
    /** UUID → 在线玩家引用（发手牌用；离线的会被清掉）。 */
    private static final Map<UUID, ServerPlayer> SEATED_PLAYERS = new HashMap<>();
    /**
     * 自动托管的人（开发用）：服务器工作目录放一个 {@code .autoplay-dev} 文件，
     * 登录的人就会被自动安排座位、并由 AI 替他出牌 —— 人只需要看。
     *
     * <p>文件名带 {@code -dev}：生产服务器上误留一个旧的 {@code .autoplay} 不会生效。</p>
     */
    private static final java.util.Set<UUID> AUTO = new java.util.HashSet<>();
    private static final java.nio.file.Path AUTOPLAY_FLAG = java.nio.file.Path.of(".autoplay-dev");

    // ------------------------------------------------------------------
    // S1 联机验证：假座位
    // ------------------------------------------------------------------

    /**
     * 假座位（**只在 {@code .mock-dev} 存在时可用**）。
     *
     * <p>真钱桌要求"4 个真人"（规则 41），而"真人"在逻辑层只是
     * {@code Table.Player.human == true} + 余额 ≥ 4 + 一个 UUID —— 不要求真有连接。
     * 所以一个人一台机器也能验真钱桌：自己坐一家，另外三家用假座位补上，
     * 押注 / 倍数 / 截断 / 结算 / 退款走的还是同一段 {@code Ledger} + {@code ServerTables} 代码。</p>
     *
     * <p><b>它证明不了什么</b>：假人的"钱包"是整数不是物品，所以"3 个人各自掏出 100 钻"那一步
     * 证明不了（那一步由 {@code WalletTest} 和实机钱包验证覆盖）。</p>
     */
    private static final java.util.Set<UUID> MOCK = new java.util.LinkedHashSet<>();
    private static final Map<UUID, String> MOCK_NAMES = new HashMap<>();
    private static final Map<UUID, Integer> MOCK_REFUND = new HashMap<>();
    private static final java.nio.file.Path MOCK_FLAG = java.nio.file.Path.of(".mock-dev");
    /** 自动补假人（配合 .autoplay-dev 做无人值守验证）：放 .mock-auto 时，登录玩家坐下来后自动补 3 个假人。 */
    private static final java.nio.file.Path MOCK_AUTO_FLAG = java.nio.file.Path.of(".mock-auto");
    private static int mockSeq;
    private static boolean autoMockDone;
    /** 演示局开关（开发用）：放一个 {@code .demo} 文件，放下桌子才会自己打一局给人看。 */
    private static final java.nio.file.Path DEMO_FLAG = java.nio.file.Path.of(".demo");
    /** 本局已经用聊天栏提示过的人（每条只发一次）。 */
    private static final java.util.Set<String> TOLD = new java.util.HashSet<>();

    /** 已经提示过"轮到你"的那一步，避免每 tick 刷屏。 */
    private static final Map<BlockPos, String> LAST_HINT = new HashMap<>();

    private ServerTables() {
    }

    /**
     * 方块实体加载时登记这张桌子。
     *
     * <p><b>不在这里开演示模式</b>：{@code onLoad} 在区块每次重新加载时都会跑，玩家走开
     * 再回来就会把已经关掉的演示局重新点起来，桌子永远停不下来。演示局只在"放下桌子的
     * 那一刻"由 {@code TableBlock.setPlacedBy} 开一次。</p>
     */
    public static void register(ServerLevel level, BlockPos master) {
        TableStore.get(level).getOrCreate(master);
    }

    /** 放下桌子时要不要开演示局（默认关；开发时在工作目录放一个 {@code .demo}）。 */
    public static boolean demoEnabled() {
        return java.nio.file.Files.exists(DEMO_FLAG);
    }

    public static void unregister(ServerLevel level, BlockPos master) {
        // 拆桌之前先把坐着的人的钱还了，否则钱跟着桌子一起消失
        refundSeated(level, master);
        TableStore.get(level).remove(master);
        force(level, master, false);
        FORCED.remove(master);
        NEXT_STEP.remove(master);
        GATES.remove(master);
        NEXT_HAND.remove(master);
        LOBBY.remove(master);
        QUEUE.remove(master);
        TURN.remove(master);
        CONFIRM.remove(master);
        SETTLED.remove(master);
        LAST_HINT.remove(master);
    }

    private static void refundSeated(ServerLevel level, BlockPos master) {
        Table table = TableStore.get(level).get(master);
        if (table == null) {
            return;
        }
        PendingStore pending = PendingStore.get(level.getServer());
        for (Map.Entry<UUID, BlockPos> entry : new HashMap<>(SEATED).entrySet()) {
            if (!entry.getValue().equals(master)) {
                continue;
            }
            UUID uuid = entry.getKey();
            SEATED.remove(uuid);
            SEATED_PLAYERS.remove(uuid);
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(uuid);
            Seat seat = table.seatOf(uuid);
            int amount = seat == null ? pending.take(uuid) : table.player(seat).wallet;
            if (isMock(uuid)) {
                MOCK.remove(uuid);
                AUTO.remove(uuid);
                mockRefund(uuid, amount, "拆桌");
                continue;
            }
            if (player == null) {
                if (amount > 0) {
                    pending.set(uuid, amount);     // 离线：留待下次登录
                }
                continue;
            }
            if (amount > 0) {
                giveEscrow(player, amount);
            }
            pending.remove(uuid);
            message(player, "桌子被拆了，取回托管 " + amount + " 钻");
        }
    }

    /** 坐在这张桌子上的人（只认座位，旁观者不算）。发手牌专用。 */
    public static java.util.List<SeatedEntry> seatedAt(BlockPos table) {
        java.util.List<SeatedEntry> out = new java.util.ArrayList<>();
        for (Map.Entry<UUID, BlockPos> entry : SEATED.entrySet()) {
            if (!entry.getValue().equals(table)) {
                continue;
            }
            ServerPlayer player = SEATED_PLAYERS.get(entry.getKey());
            if (player != null) {
                out.add(new SeatedEntry(player));
            }
        }
        return out;
    }

    /** 一个"坐着的人"。 */
    public record SeatedEntry(ServerPlayer player) {
    }

    /** 玩家坐的桌子（没有就 null）。 */
    public static Table seatedTable(ServerPlayer player) {
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null || !(player.level() instanceof ServerLevel level)) {
            return null;
        }
        return table(level, pos);
    }

    /** 玩家坐的桌子的主块坐标（没坐返回 null）。 */
    public static BlockPos tablePosOf(ServerPlayer player) {
        return SEATED.get(player.getUUID());
    }

    /**
     * 还要等几 tick 才能动作；{@code <= 0} = 可以。
     *
     * <p>开牌阶段（骰子 + 飞牌）牌局在服务端已经 RUNNING 了，但表现层还没放完；
     * 人类动作（命令 / 输入层包）必须在这里等，否则"发牌还没放完就能出牌"。</p>
     */
    public static int readyIn(ServerPlayer player) {
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null) {
            return 0;
        }
        DealGate gate = GATES.get(pos);
        if (gate == null) {
            return 0;
        }
        long now = player.level().getGameTime();
        return (int) Math.max(0L, gate.remaining(now));
    }

    /** 这张桌子还在放骰子/发牌动画吗。 */
    private static boolean presenting(BlockPos pos, long now) {
        DealGate gate = GATES.get(pos);
        return gate != null && gate.presenting(now);
    }

    /** 这张桌子的开牌门（没有就建一个）。 */
    private static DealGate gate(BlockPos pos) {
        return GATES.computeIfAbsent(pos, p -> new DealGate(DEAL_PAUSE));
    }

    /** 托管余额（没坐 / 没桌返回 -1）。 */
    public static int escrow(ServerPlayer player) {
        Table table = seatedTable(player);
        Seat seat = table == null ? null : table.seatOf(player.getUUID());
        return table == null || seat == null ? -1 : table.player(seat).wallet;
    }

    /** 排队第几位（0 = 没排队；只对已经坐下的人有意义）。 */
    public static int queuePosition(ServerPlayer player) {
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null) {
            return 0;
        }
        java.util.LinkedHashSet<UUID> line = QUEUE.get(pos);
        if (line == null || !line.contains(player.getUUID())) {
            return 0;
        }
        return position(line, player.getUUID());
    }

    /** 排队信息（不在任何队列里返回空串）。 */
    public static String queueText(ServerPlayer player) {
        for (Map.Entry<BlockPos, java.util.LinkedHashSet<UUID>> entry : QUEUE.entrySet()) {
            if (entry.getValue().contains(player.getUUID())) {
                return "排队第 " + position(entry.getValue(), player.getUUID())
                        + " 位（这一局结束后入座）";
            }
        }
        return "";
    }

    /**
     * 给 /mahjong info 用的一行状态：筹备期 / 局间 / 确认 / 等谁出牌，带剩余秒数。
     */
    public static String statusText(ServerPlayer player) {
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null || !(player.level() instanceof ServerLevel level)) {
            return "";
        }
        Table table = table(level, pos);
        if (table == null) {
            return "";
        }
        long now = level.getGameTime();
        if (table.phase() == Table.Phase.WAITING) {
            Long at = LOBBY.get(pos);
            return at == null ? "" : "开局倒计时：" + seconds(at - now) + " 秒（/mahjong start 跳过，需 OP）";
        }
        if (table.phase() == Table.Phase.SETTLING) {
            StringBuilder sb = new StringBuilder();
            Long at = NEXT_HAND.get(pos);
            if (at != null) {
                sb.append("下一局：").append(seconds(at - now)).append(" 秒");
            }
            Long confirm = CONFIRM.get(pos);
            if (confirm != null && !table.allConfirmed()) {
                if (sb.length() > 0) {
                    sb.append(" · ");
                }
                sb.append("确认还剩 ").append(seconds(confirm - now)).append(" 秒");
            }
            if (sb.length() == 0) {
                sb.append("等下一局");
            }
            return sb.toString();
        }
        if (table.phase() == Table.Phase.RUNNING) {
            Table.Waiting waiting = table.waitingFor();
            Seat seat = table.waitingSeat();
            if (waiting == Table.Waiting.NONE || seat == null) {
                return "";
            }
            Table.Player who = table.player(seat);
            boolean mine = who != null && who.uuid != null && who.uuid.equals(player.getUUID());
            String what = waiting == Table.Waiting.RESPONSE ? "响应" : "出牌";
            String text = mine ? "轮到你了（" + what + "）"
                    : "等 " + (who == null ? seat + " 家" : who.name) + " " + what;
            Turn turn = TURN.get(pos);
            if (turn != null && turn.seat() == seat && turn.kind() == waiting) {
                int limit = waiting == Table.Waiting.RESPONSE ? RESPONSE_TICKS : DISCARD_TICKS;
                long left = limit - (now - turn.since());
                text += "，还剩 " + seconds(left) + " 秒";
            }
            return text;
        }
        return "";
    }

    /** tick → 秒（向上取整，负数按 0）。 */
    private static long seconds(long ticks) {
        return ticks <= 0 ? 0 : (ticks + 19) / 20;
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
        // 局中：自动排队，这一局结束后入座（规则 32 不允许局中加入）
        if (!table.isDemoMode() && table.phase() == Table.Phase.RUNNING) {
            queue(player, table, master);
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
        SEATED_PLAYERS.put(player.getUUID(), player);
        // E1-lite：托管金额按 UUID 落盘。正常离桌时删；掉线/停机/崩溃时下次登录退。
        PendingStore.get(player.getServer()).set(player.getUUID(), amount);
        // 坐下之后先等 20 秒（等人凑齐），期间每有人坐下就重置
        LOBBY.put(master, player.level().getGameTime() + LOBBY_START_TICKS);
        int humans = table.humanCount();
        message(player, "入座 " + seat + "，托管 " + amount + " 钻；" + (LOBBY_START_TICKS / 20)
                + " 秒后开局（现在 " + humans + "/4 人，等人可以再坐，急用 /mahjong start）");
        MahjongMod.LOG.info("[mahjong] {} 入座 {}，托管 {} 钻（{}/4 人）",
                player.getName().getString(), seat, amount, humans);
    }

    // ------------------------------------------------------------------
    // S1：假座位（`.mock-dev` 才生效）
    // ------------------------------------------------------------------

    public static boolean mockEnabled() {
        return java.nio.file.Files.exists(MOCK_FLAG);
    }

    public static boolean isMock(UUID id) {
        return id != null && MOCK.contains(id);
    }

    /** 给命令用：在"我坐的这张桌子"上补 {@code count} 个假人，各带 {@code amount} 钻。 */
    public static int mockSeat(ServerPlayer caller, int count, int amount) {
        if (!mockEnabled()) {
            message(caller, "假座位没开：在服务器工作目录放一个 .mock-dev 再重启");
            return 0;
        }
        Table table = seatedTable(caller);
        BlockPos pos = SEATED.get(caller.getUUID());
        if (table == null || pos == null) {
            message(caller, "先坐到牌桌上，再补假人");
            return 0;
        }
        if (table.phase() == Table.Phase.RUNNING) {
            message(caller, "局中不能加假人（等这一局打完）");
            return 0;
        }
        int added = mockSeatAt(table, pos, count, amount);
        if (added > 0) {
            message(caller, "已补 " + added + " 个假人（各 " + amount + " 钻）—— 现在 "
                    + table.humanCount() + "/4 真人（含假座位），开局时判定模式");
        } else {
            message(caller, "没有空座位了（现在 " + table.humanCount() + "/4 人）");
        }
        return added;
    }

    /** 真正的入座：假人不碰背包，余额直接记在 {@code Table.Player.wallet} 里。 */
    public static int mockSeatAt(Table table, BlockPos pos, int count, int amount) {
        int added = 0;
        for (Seat s : Seat.values()) {
            if (added >= count) {
                break;
            }
            Table.Player current = table.player(s);
            if (current != null && current.human && current.id != Table.DEMO_PLAYER_ID) {
                continue;                                   // 真人（或演示占位之外的真人）座位跳过
            }
            mockSeq++;
            UUID id = UUID.nameUUIDFromBytes(("mahjong-mock-" + mockSeq)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String name = "假人" + mockSeq;
            try {
                table.sit(new Table.Player(-1000 - mockSeq, id, name, true, amount), s);
            } catch (IllegalStateException ex) {
                continue;
            }
            MOCK.add(id);
            MOCK_NAMES.put(id, name);
            MOCK_REFUND.put(id, 0);
            SEATED.put(id, pos);
            AUTO.add(id);                                   // 由 AI 代打（autoAct）
            added++;
            MahjongMod.LOG.info("[mahjong] {} 入座 {}，托管 {} 钻", name, s, amount);
        }
        return added;
    }

    /** 清掉我这张桌子上的假人（局中不允许）。 */
    public static int mockClear(ServerPlayer caller) {
        Table table = seatedTable(caller);
        BlockPos pos = SEATED.get(caller.getUUID());
        if (table == null || pos == null) {
            message(caller, "先坐到牌桌上");
            return 0;
        }
        if (table.phase() == Table.Phase.RUNNING) {
            message(caller, "局中不能清假人");
            return 0;
        }
        int removed = 0;
        for (UUID id : new ArrayList<>(MOCK)) {
            if (!pos.equals(SEATED.get(id))) {
                continue;
            }
            Seat seat = table.seatOf(id);
            int refund = seat == null ? 0 : table.player(seat).wallet;
            if (seat != null) {
                table.leave(id);
            }
            MOCK.remove(id);
            SEATED.remove(id);
            AUTO.remove(id);
            PendingStore.get(caller.getServer()).remove(id);
            mockRefund(id, refund, "清假人");
            removed++;
        }
        message(caller, "清掉 " + removed + " 个假人");
        return removed;
    }

    /** 假人的"退款"没有背包可装，记一笔日志（验证时对账用）。 */
    private static void mockRefund(UUID id, int amount, String why) {
        if (id == null) {
            return;
        }
        int total = MOCK_REFUND.merge(id, Math.max(0, amount), Integer::sum);
        MahjongMod.LOG.info("[mahjong] 假人 {} 退款 {} 钻（{}），累计 {}",
                MOCK_NAMES.getOrDefault(id, String.valueOf(id)), amount, why, total);
    }

    /** 假人余额一览（停服/排查用）。 */
    private static void logMockBalances(Table table, BlockPos pos) {
        for (UUID id : MOCK) {
            if (!pos.equals(SEATED.get(id))) {
                continue;
            }
            Seat seat = table.seatOf(id);
            int wallet = seat == null ? 0 : table.player(seat).wallet;
            MahjongMod.LOG.info("[mahjong] 假人 {} 余额 {} 钻", MOCK_NAMES.getOrDefault(id, "-"), wallet);
        }
    }

    /**
     * {@code .mock-auto}：登录玩家坐下来之后自动补齐 3 个假人（无人值守验证用）。
     *
     * <p>配合 {@code .autoplay-dev}：玩家自动入座（AI 代打）+ 假人补齐 → 一台机器、一个客户端、
     * 一局真钱牌全自动跑完，结算行直接进服务端日志。</p>
     */
    private static void maybeAutoMock(ServerLevel level, long now) {
        if (autoMockDone || !java.nio.file.Files.exists(MOCK_AUTO_FLAG) || now < 200) {
            return;
        }
        for (Map.Entry<BlockPos, Table> e : TableStore.get(level).all().entrySet()) {
            Table t = e.getValue();
            if (t.isDemoMode() || t.phase() == Table.Phase.RUNNING) {
                continue;
            }
            int humans = 0;
            for (Seat s : Seat.values()) {
                Table.Player p = t.player(s);
                if (p != null && p.human) {
                    humans++;
                }
            }
            if (humans < 1) {
                continue;
            }
            autoMockDone = true;
            int added = mockSeatAt(t, e.getKey(), Math.max(0, 4 - humans), 100);
            MahjongMod.LOG.info("[mahjong] .mock-auto：{} 补了 {} 个假人（现在 {}/4 人）",
                    e.getKey().toShortString(), added, t.humanCount());
            return;
        }
    }

    /** 局中右键：排队，等这一局结束再入座。 */
    private static void queue(ServerPlayer player, Table table, BlockPos master) {
        java.util.LinkedHashSet<UUID> line = QUEUE.computeIfAbsent(master, p -> new java.util.LinkedHashSet<>());
        if (line.contains(player.getUUID())) {
            message(player, "你已经在排队了（第 " + position(line, player.getUUID()) + " 位）");
            return;
        }
        line.add(player.getUUID());
        String waiting = table.waitingSeat() == null ? "" : "（这局在等 " + table.waitingSeat() + "）";
        message(player, "局中不能加入，已为你排队第 " + position(line, player.getUUID())
                + " 位" + waiting + "；这一局结束后自动入座");
    }

    private static int position(java.util.LinkedHashSet<UUID> line, UUID uuid) {
        int i = 1;
        for (UUID id : line) {
            if (id.equals(uuid)) {
                return i;
            }
            i++;
        }
        return i;
    }

    private static void leave(ServerPlayer player, Table table) {
        Seat seat = table.seatOf(player.getUUID());
        if (seat == null) {
            message(player, "你没坐在这张桌子上");
            return;
        }
        int amount = table.player(seat).wallet;
        table.leave(player.getUUID());
        SEATED.remove(player.getUUID());
        SEATED_PLAYERS.remove(player.getUUID());
        giveEscrow(player, amount);
        PendingStore.get(player.getServer()).remove(player.getUUID());
        message(player, "离桌，取回 " + amount + " 钻");
        MahjongMod.LOG.info("[mahjong] {} 离桌，取回 {} 钻", player.getName().getString(), amount);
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

    /**
     * 开发用：{@code .recipe-check} 存在时，服务器起来后把两条配方是否加载打出来。
     *
     * <p>为什么需要：配方是数据包资源，加载失败只会让"合成表里没有"，不会报错到游戏里 ——
     * 这正是"写完了但玩家做不出来"的经典哑火点，值得一条能一眼看到的日志。</p>
     */
    @SubscribeEvent
    public static void onServerStarted(net.minecraftforge.event.server.ServerStartedEvent event) {
        if (!java.nio.file.Files.exists(java.nio.file.Path.of(".recipe-check"))) {
            return;
        }
        net.minecraft.world.item.crafting.RecipeManager rm = event.getServer().getRecipeManager();
        MahjongMod.LOG.info("[mahjong] recipe check：table={} wallet={} 配方总数={}",
                rm.byKey(new net.minecraft.resources.ResourceLocation("mahjong", "table")).isPresent(),
                rm.byKey(new net.minecraft.resources.ResourceLocation("mahjong", "wallet")).isPresent(),
                rm.getRecipes().size());
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 座位保留、钱留在桌上：60 秒内回来还能接着打（规则 19b）
        SEATED_PLAYERS.remove(player.getUUID());
        if (SEATED.containsKey(player.getUUID())) {
            Table table = seatedTable(player);
            Seat seat = table == null ? null : table.seatOf(player.getUUID());
            if (seat != null) {
                // 把最新托管额写进待领表：这段时间服务器停了/崩了，下次登录还能退
                PendingStore.get(player.getServer()).set(player.getUUID(), table.player(seat).wallet);
            }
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
        if (java.nio.file.Files.exists(AUTOPLAY_FLAG)) {
            AUTO.add(player.getUUID());
        }

        MinecraftServer server = player.getServer();
        // 先取走待领记录；只有"没有座位"时才真的退钱，回到座位就恢复成当前托管额
        int pending = server == null ? 0 : PendingStore.get(server).take(player.getUUID());

        // B1.8：重连回原来的座位。认人靠 UUID —— 重连后实体 id 会变
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null || !(player.level() instanceof ServerLevel level)) {
            if (pending > 0) {
                giveEscrow(player, pending);
                message(player, "取回托管 " + pending + " 钻");
            }
            return;
        }
        Table table = table(level, pos);
        Seat seat = table == null ? null : table.seatOf(player.getUUID());
        if (seat == null) {
            SEATED.remove(player.getUUID());
            if (pending > 0) {
                giveEscrow(player, pending);
                message(player, "取回托管 " + pending + " 钻");
            }
            return;
        }
        table.rebind(player.getUUID(), player.getId());
        SEATED_PLAYERS.put(player.getUUID(), player);
        // 回到座位：托管仍在桌上；把待领记录恢复成当前托管额，作为崩溃/停机的兜底
        if (server != null) {
            PendingStore.get(server).set(player.getUUID(), table.player(seat).wallet);
        }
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
        autoSeatAll(level);
        maybeAutoMock(level, now);
        for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
            BlockPos pos = entry.getKey();
            Table table = entry.getValue();

            // 1) 开局 / 下一局。B1.1 还没有入座，先由演示模式把牌局跑起来。
            drive(level, table, pos, now);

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
                if (!autoAct(table)) {
                    table.step();
                }
                hintTurn(level, table, pos);
            }

            // D0/D1：每 0.5 秒给坐在这张桌上的每个人推一份"自己的 UI 状态"
            if (now % 10 == 0) {
                pushSeatStates(level, table, pos);
            }
        }
    }

    /** 给桌上每个真人推一份自己的 UI 状态（可选动作、倒计时、确认状态、托管）。 */
    private static void pushSeatStates(ServerLevel level, Table table, BlockPos pos) {
        for (SeatedEntry entry : seatedAt(pos)) {
            ServerPlayer player = entry.player();
            if (player.level() != level) {
                continue;
            }
            ClientboundSeatState state = seatState(level, pos, table, player);
            if (state != null) {
                ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), state);
            }
        }
    }

    /** 构造某个玩家的 UI 状态包。 */
    private static ClientboundSeatState seatState(ServerLevel level, BlockPos pos, Table table,
                                                  ServerPlayer player) {
        Seat seat = table.seatOf(player.getUUID());
        if (seat == null) {
            return null;
        }
        GameState game = table.game();
        long now = level.getGameTime();
        boolean presenting = table.phase() == Table.Phase.RUNNING && presenting(pos, now);
        Table.Waiting waiting = presenting ? Table.Waiting.NONE : table.waitingFor();
        Seat waitSeat = presenting ? null : table.waitingSeat();
        int remaining = -1;
        if (presenting) {
            // 发牌动画没放完：不给动作、不给倒计时
        } else if (table.phase() == Table.Phase.WAITING) {
            // 局末重坐的人要先确认：这时倒计时走的是确认窗口，不是筹备期。
            Long at = table.handNumber() > 0 && !table.allConfirmed()
                    ? CONFIRM.get(pos) : LOBBY.get(pos);
            if (at != null) {
                remaining = (int) (at - now);
            }
        } else if (table.phase() == Table.Phase.SETTLING) {
            Long at = CONFIRM.get(pos);
            if (at != null && !table.allConfirmed()) {
                remaining = (int) (at - now);
            }
        } else if (table.phase() == Table.Phase.RUNNING && waitSeat == seat) {
            Turn turn = TURN.get(pos);
            if (turn != null && turn.seat() == seat && turn.kind() == waiting) {
                int limit = waiting == Table.Waiting.RESPONSE ? RESPONSE_TICKS : DISCARD_TICKS;
                remaining = limit - (int) (now - turn.since());
            }
        }
        // options 只发给"现在该他动"的那个座位。直接把 game.options() 塞进去等于把当前行动者的
        // 整手牌（DISCARD 选项逐个列出他手里每种牌）发给全桌 —— 见 SeatView。
        java.util.List<GameState.Option> options = presenting
                ? java.util.List.of() : SeatView.optionsFor(seat.index(), game);
        return new ClientboundSeatState(pos, table.handNumber(), seat.index(), table.phase(),
                presenting, game == null ? GameState.Phase.ENDED : game.phase(),
                table.mode(), table.isScoreLocked(),
                table.player(seat).wallet, waitSeat == null ? -1 : waitSeat.index(), waiting,
                remaining, table.isConfirmed(seat), table.allConfirmed(),
                game == null ? 0 : game.wall().remaining(), options);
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
        // 结算后托管额变了：立刻刷新待领表，崩溃/停机时按最新金额退
        syncPending(level, table);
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
        String text = head + "\n" + detail + "（/mahjong confirm 开下一局；"
                + CONFIRM_SECONDS + " 秒不确认视为离桌）";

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
        // 一行账本：谁胡的、收付多少、结算后每家余额 —— V1 对账只需要服务端这一份日志
        // （以前只记 head，四家的钱要翻四个客户端聊天栏才拼得出来）。
        StringBuilder wallets = new StringBuilder("余额：");
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p != null && p.human) {
                wallets.append(p.name).append(' ').append(p.wallet).append(" · ");
            }
        }
        MahjongMod.LOG.info("[mahjong] {} {} | {} | {}", pos.toShortString(), head, detail, wallets);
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
            SEATED_PLAYERS.remove(uuid);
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
            PendingStore.get(level.getServer()).set(uuid, amount);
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
        if (presenting(pos, now)) {
            TURN.remove(pos);             // 发牌动画期间不计时，放完再从头算 15 秒
            return;
        }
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
            SEATED_PLAYERS.remove(turn.uuid());
        }
        if (player != null) {
            giveEscrow(player, amount);
            PendingStore.get(level.getServer()).remove(turn.uuid());
            message(player, "出牌超时，判离桌（规则 19b）；托管 " + amount + " 钻已退回");
        } else if (turn.uuid() != null && isMock(turn.uuid())) {
            mockRefund(turn.uuid(), amount, "出牌超时");
        } else if (turn.uuid() != null) {
            PendingStore.get(level.getServer()).set(turn.uuid(), amount);
        }
        MahjongMod.LOG.info("[mahjong] {} 出牌超时 → 判离桌", pos.toShortString());
    }

    /**
     * 让桌子自己往下走：等着的开一局、打完的停几秒再开下一局。
     *
     * <p>局末流程：20 秒窗口 → 全员确认才开；{@value #CONFIRM_SECONDS} 秒内不确认的，
     * 按规则 33b 判离桌（退款 + 释放座位）。有人在掉线宽限里时不抢开下一局。</p>
     */
    private static void drive(ServerLevel level, Table table, BlockPos pos, long now) {
        if (table.phase() == Table.Phase.WAITING) {
            NEXT_HAND.remove(pos);
            if (table.humanCount() < 1) {
                LOBBY.remove(pos);
                return;                       // 桌上没人，不排开局
            }
            if (!table.isDemoMode() && !allHumansOnline(level, table)) {
                return;                       // 有人在掉线宽限里：等他回来，或宽限到期补人机
            }
            // 局末之后重新坐下的人（规则 31）：WAITING 阶段也要等他本人确认。
            // 以前这里直接 startHand()，会抛"还有真人没确认"，然后每 20 秒重试一次、
            // 永远开不了局，而界面上连确认按钮都不给（只有 SETTLING 才显示）。
            if (table.handNumber() > 0 && !table.allConfirmed()) {
                Long confirmAt = CONFIRM.get(pos);
                if (confirmAt == null) {
                    CONFIRM.put(pos, now + CONFIRM_TICKS);
                    return;
                }
                if (now < confirmAt) {
                    return;
                }
                table.timeoutConfirm();
                settleKicked(level, table, CONFIRM_SECONDS + " 秒未确认下一局，已视为离桌");
                CONFIRM.remove(pos);
                return;
            }
            CONFIRM.remove(pos);
            Long at = LOBBY.get(pos);
            if (at == null) {
                LOBBY.put(pos, now + LOBBY_START_TICKS);
                return;
            }
            if (now < at) {
                return;                       // 筹备期：等人、等 /mahjong start
            }
            LOBBY.remove(pos);
            try {
                beginHand(level, table, pos, now);
            } catch (IllegalStateException ex) {
                settleKicked(level, table, "余额不足 " + Table.STAKE + " 钻，已自动离座");
                MahjongMod.LOG.warn("[mahjong] {} 开不了局：{}", pos.toShortString(), ex.getMessage());
            }
            return;
        }
        if (table.phase() != Table.Phase.SETTLING) {
            CONFIRM.remove(pos);
            return;
        }
        // 局间窗口：先把排队的人放上桌，再倒计时开下一局
        drainQueue(level, table, pos);
        Long at = NEXT_HAND.get(pos);
        if (at == null) {
            NEXT_HAND.put(pos, now + LOBBY_BETWEEN_TICKS);
            CONFIRM.put(pos, now + CONFIRM_TICKS);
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
        // 规则 33b：局末确认超时 → 视为离桌（退款 + 释放座位）
        Long confirmAt = CONFIRM.get(pos);
        if (confirmAt != null && now >= confirmAt && !table.allConfirmed()) {
            table.timeoutConfirm();
            settleKicked(level, table, CONFIRM_SECONDS + " 秒未确认下一局，已视为离桌");
            if (table.allConfirmed()) {
                CONFIRM.remove(pos);
            } else {
                CONFIRM.put(pos, now + CONFIRM_TICKS);   // 理论上不会发生
            }
        }
        if (now < at) {
            return;
        }
        // 演示局 / 托管玩家自动点头；真正的真人要自己 /mahjong confirm
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p == null || !p.human) {
                continue;
            }
            if (table.isDemoMode() || (p.uuid != null && AUTO.contains(p.uuid))) {
                table.confirm(p.id);
            }
        }
        if (!table.allConfirmed()) {
            return;                           // 等确认超时，不再每 20 秒重开窗口
        }
        if (!table.isDemoMode() && !allHumansOnline(level, table)) {
            return;                           // 有人掉线：等回来或宽限到期
        }
        NEXT_HAND.remove(pos);
        CONFIRM.remove(pos);
        try {
            beginHand(level, table, pos, now);
        } catch (IllegalStateException ex) {
            settleKicked(level, table, "余额不足 " + Table.STAKE + " 钻，已自动离座");
            MahjongMod.LOG.warn("[mahjong] {} 下一局开不了：{}", pos.toShortString(), ex.getMessage());
        }
    }

    /**
     * 余额不足 / 确认超时被 {@link Table} 踢下座位的人：退款、清登记、发提示。
     *
     * <p>座位已经被换成人机或清空，钱只留在 {@link Table.Player#wallet} 里；不处理就会
     * 出现"人已经不在座位上，但 SEATED 还记着、钱也没了"的卡死状态。</p>
     */
    private static void settleKicked(ServerLevel level, Table table, String reason) {
        PendingStore pending = PendingStore.get(level.getServer());
        for (Table.Player p : table.takeKicked()) {
            if (p.uuid == null) {
                continue;
            }
            SEATED.remove(p.uuid);
            SEATED_PLAYERS.remove(p.uuid);
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(p.uuid);
            if (isMock(p.uuid)) {
                mockRefund(p.uuid, p.wallet, reason);
                continue;
            }
            if (player == null) {
                pending.set(p.uuid, p.wallet);       // 离线：留待下次登录
                continue;
            }
            giveEscrow(player, p.wallet);
            pending.remove(p.uuid);
            message(player, reason + "；托管 " + p.wallet + " 钻已退回");
            MahjongMod.LOG.info("[mahjong] {} {}（托管 {} 钻已退）",
                    p.name, reason, p.wallet);
        }
    }

    /** 结算后把桌上每个真人的当前托管额刷新到待领表。 */
    private static void syncPending(ServerLevel level, Table table) {
        PendingStore pending = PendingStore.get(level.getServer());
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p != null && p.human && p.uuid != null) {
                pending.set(p.uuid, p.wallet);
            }
        }
    }

    /** 桌上所有真人都在线吗（人机 / 空座不算）。 */
    private static boolean allHumansOnline(ServerLevel level, Table table) {
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p == null || !p.human) {
                continue;
            }
            if (p.uuid == null) {
                return false;                    // 演示占位
            }
            if (isMock(p.uuid)) {
                continue;                        // 假座位没有连接，但对牌局而言"在线"
            }
            if (level.getServer().getPlayerList().getPlayer(p.uuid) == null) {
                return false;
            }
        }
        return true;
    }

    /** 局间把排队的人按顺序放上桌（入座那一刻才托管）。 */
    private static void drainQueue(ServerLevel level, Table table, BlockPos pos) {
        java.util.LinkedHashSet<UUID> line = QUEUE.get(pos);
        if (line == null || line.isEmpty() || table.phase() == Table.Phase.RUNNING) {
            return;
        }

        for (UUID uuid : new java.util.ArrayList<>(line)) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(uuid);
            if (player == null) {
                continue;                    // 掉线了，先留着
            }
            // 找空位（人机 / 空座 / 演示占位都能顶掉）
            Seat free = null;
            for (Seat s : Seat.values()) {
                Table.Player p = table.player(s);
                if (p == null || !p.human || p.id == Table.DEMO_PLAYER_ID) {
                    free = s;
                    break;
                }
            }
            if (free == null) {
                message(player, "桌子坐满了，先不排队了");
                line.remove(uuid);
                continue;
            }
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
                message(player, "轮到你了，但背包里没有麻将钱包；已取消排队");
                line.remove(uuid);
                continue;
            }
            try {
                table.sit(new Table.Player(player.getId(), player.getUUID(),
                        player.getName().getString(), true, amount), free);
            } catch (IllegalStateException ex) {
                giveEscrow(player, amount);
                continue;
            }
            line.remove(uuid);
            SEATED.put(uuid, pos);
            SEATED_PLAYERS.put(uuid, player);
            PendingStore.get(level.getServer()).set(uuid, amount);
            message(player, "排队结束，入座 " + free + "，托管 " + amount + " 钻");
            MahjongMod.LOG.info("[mahjong] {} 排队的 {} 入座 {}",
                    pos.toShortString(), player.getName().getString(), free);
        }
        if (line.isEmpty()) {
            QUEUE.remove(pos);
        }
    }

    /** 命令版：座位的桌子坐标从登记表里取。 */
    public static boolean startNowByPlayer(ServerPlayer player, Table table) {
        BlockPos pos = SEATED.get(player.getUUID());
        if (pos == null) {
            message(player, "没找到你的桌子");
            return false;
        }
        return startNow(player, table, pos);
    }

    /** 命令版散桌。 */
    public static boolean resetByPlayer(ServerPlayer player, Table table) {
        return resetTable(player, table);
    }

    /**
     * 开一局 —— **全工程唯一的开局入口**。
     *
     * <p>开局要同时做三件事，漏一件就是一个真 bug：</p>
     * <ol>
     *   <li>{@code table.startHand()}（真钱桌还会押注）</li>
     *   <li>把 36b 余额不足被踢的人退款并清登记（{@code settleKicked}）</li>
     *   <li><b>arm 开牌门</b>：骰子 + 发牌动画放完之前不许人类动作</li>
     * </ol>
     *
     * <p>以前这三件事散在三条开局路径里（筹备期开局 / 局间开下一局 / {@code /mahjong start}），
     * 第 3 件只写在第一条上 —— 于是第 2 局起和第 2、3 条路径都没有门。收敛到这里之后，
     * 调用方只需要"开局就调它"，漏不了。</p>
     */
    private static void beginHand(ServerLevel level, Table table, BlockPos pos, long now) {
        table.startHand();
        settleKicked(level, table, "余额不足 " + Table.STAKE + " 钻，已自动离座");
        gate(pos).onHandStart(now);
        NEXT_STEP.put(pos, now + DEAL_PAUSE);
        MahjongMod.LOG.info("[mahjong] {} 第 {} 局开始，庄家 {}", pos.toShortString(),
                table.handNumber(), table.dealer());
    }

    /** /mahjong start：跳过筹备期 / 局间窗口，立刻开下一局。 */
    public static boolean startNow(ServerPlayer player, Table table, BlockPos pos) {
        if (table.phase() == Table.Phase.RUNNING) {
            message(player, "已经在打了");
            return false;
        }
        if (table.humanCount() < 1) {
            message(player, "桌上没人");
            return false;
        }
        // "/mahjong start" 本身就是"我准备好了"：先把自己算作已确认。
        // 否则会在"还有别人没确认"上卡死 —— 而那个"别人"其实就是自己。
        table.confirm(player.getUUID());
        // 首局没有"确认下一局"这回事（handNumber = 0）；只有局末才需要规则 31
        if (table.handNumber() > 0 && !table.allConfirmed()) {
            message(player, "其他人还没确认下一局（规则 31）");
            return false;
        }
        ServerLevel level = (ServerLevel) player.level();
        if (!table.isDemoMode() && !allHumansOnline(level, table)) {
            message(player, "有人掉线，等他回来或 60 秒宽限结束");
            return false;
        }
        LOBBY.remove(pos);
        NEXT_HAND.remove(pos);
        CONFIRM.remove(pos);
        try {
            beginHand(level, table, pos, player.level().getGameTime());
            message(player, "已开局");
            MahjongMod.LOG.info("[mahjong] {} {} 手动开局", pos.toShortString(), player.getName().getString());
            return true;
        } catch (IllegalStateException ex) {
            settleKicked(level, table, "余额不足 " + Table.STAKE + " 钻，已自动离座");
            message(player, ex.getMessage() == null ? "开不了局" : ex.getMessage());
            return false;
        }
    }

    /** /mahjong reset：散桌（只记分 → 可以重新打真钱）。 */
    public static boolean resetTable(ServerPlayer player, Table table) {
        try {
            table.reset();
            message(player, "已散桌：模式 " + table.mode() + "，庄家 " + table.dealer());
            return true;
        } catch (IllegalStateException ex) {
            message(player, "局中不能散桌（先离桌或等这局打完）");
            return false;
        }
    }

    /** 托管玩家：轮到他时用 AI 替他走一步。 */
    private static boolean autoAct(Table table) {
        if (table.waitingFor() == Table.Waiting.NONE) {
            return false;
        }
        Seat seat = table.waitingSeat();
        if (seat == null) {
            return false;
        }
        Table.Player who = table.player(seat);
        if (who == null || who.uuid == null || !AUTO.contains(who.uuid)) {
            return false;
        }
        return table.autoAct(seat);
    }

    /** 托管玩家坐下：找第一张有空位、且没有"局中锁桌"的桌子。 */
    private static void autoSeatAll(ServerLevel level) {
        if (AUTO.isEmpty()) {
            return;
        }
        for (UUID uuid : AUTO) {
            if (SEATED.containsKey(uuid)) {
                continue;
            }
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(uuid);
            if (player == null || player.level() != level) {
                continue;
            }
            autoSeat(level, player);
        }
    }

    private static void autoSeat(ServerLevel level, ServerPlayer player) {
        for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
            Table table = entry.getValue();
            if (table.phase() == Table.Phase.RUNNING && !table.isDemoMode()) {
                continue;   // 真人的局中不能加入（规则 32），等局间窗口
            }
            for (Seat seat : Seat.values()) {
                Table.Player current = table.player(seat);
                if (current != null && current.human && current.id != Table.DEMO_PLAYER_ID) {
                    continue;
                }
                if (table.isDemoMode()) {
                    table.endDemo();
                }
                try {
                    table.sit(new Table.Player(player.getId(), player.getUUID(),
                            player.getName().getString(), true, 100), seat);
                } catch (IllegalStateException ex) {
                    continue;
                }
                SEATED.put(player.getUUID(), entry.getKey());
                SEATED_PLAYERS.put(player.getUUID(), player);
                PendingStore.get(level.getServer()).set(player.getUUID(), 100);
                message(player, "自动托管入座 " + seat + "（开发用）");
                MahjongMod.LOG.info("[mahjong] {} 自动入座 {} @{}",
                        player.getName().getString(), seat, entry.getKey().toShortString());
                return;
            }
        }
    }

    /**
     * 轮到你时在动作条上提示一句（D1 的雏形；B1.6 会换成带倒计时的提醒）。
     */
    private static void hintTurn(ServerLevel level, Table table, BlockPos pos) {
        if (presenting(pos, level.getGameTime())) {
            return;                       // 发牌还没放完，先别喊"你出牌"
        }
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
     * 服务器停止：把所有座位上的托管写进待领表，清掉运行时状态。
     *
     * <p>钱包在入座时已经清零，托管只存在 {@code Table.Player.wallet} 里；不写这一笔，
     * 停服 / 退出世界后钱就跟着内存一起没了。下次登录 {@link #onLogin} 发现"没有座位"，
     * 会把待领额退回钱包。</p>
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        MinecraftServer server = event.getServer();
        PendingStore pending = PendingStore.get(server);
        for (ServerLevel level : server.getAllLevels()) {
            for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
                Table table = entry.getValue();
                for (Seat s : Seat.values()) {
                    Table.Player p = table.player(s);
                    if (p != null && p.human && p.uuid != null && !isMock(p.uuid)) {
                        pending.set(p.uuid, p.wallet);
                    }
                }
                logMockBalances(table, entry.getKey());       // 假人不会登录，余额只记日志
            }
        }
        SEATED.clear();
        SEATED_PLAYERS.clear();
        OFFLINE_SINCE.clear();
        AUTO.clear();
        QUEUE.clear();
        TURN.clear();
        LOBBY.clear();
        NEXT_HAND.clear();
        NEXT_STEP.clear();
        GATES.clear();
        FORCED.clear();
        SETTLED.clear();
        LAST_HINT.clear();
        TOLD.clear();
        CONFIRM.clear();
        MahjongMod.LOG.info("[mahjong] 服务器停止：托管已记入待领表，运行时状态已清空");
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
