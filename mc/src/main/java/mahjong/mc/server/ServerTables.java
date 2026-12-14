package mahjong.mc.server;

import mahjong.mc.layout.TableSize;
import mahjong.mc.block.TableBlock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.NoticeKind;
import mahjong.game.SeatView;
import mahjong.game.Table;
import mahjong.game.TableDriver;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.item.WalletItem;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.ViewSeat;
import mahjong.mc.mob.MobChat;
import mahjong.mc.mob.MobSeats;
import mahjong.mc.net.ClientboundHand;
import mahjong.mc.net.ClientboundNotice;
import mahjong.mc.net.ClientboundOpenSeat;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ModNetwork;
import mahjong.mc.registry.ModItems;

/**
 * 服务端适配层：把 Minecraft 接进 {@link TableDriver}。
 *
 * <h2>这一层还剩什么</h2>
 *
 * <ul>
 *   <li>事件 → 副作用：驱动层报"谁入座了/谁该退多少钱"，这里把它变成聊天、钱包、{@code PendingStore}、
 *       区块强制加载和视图包；</li>
 *   <li>座位登记 {@code UUID → TableRef}：驱动层只管"这张桌子上谁坐哪"，"这个人现在在哪张桌"
 *       是跨桌的事，留在这里；</li>
 *   <li>渲染/网络：公开视图、per-player 手牌包、UI 状态包。</li>
 * </ul>
 *
 * <p><b>座位键从 BlockPos 改成 (维度, 坐标)</b>：以前 {@code SEATED} 只记一个 {@code BlockPos}，
 * 而查表用的是"玩家当前所在维度" —— 人一传送走，{@code seatedTable()} 就返回 null，
 * 于是他能再坐一张桌（第一张的托管变孤儿），也不能 {@code /mahjong leave}。
 * 现在键里带维度，查表不再依赖玩家站在哪。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerTables {

    /** 人机每几步走一步（20 tick = 1 秒；6 tick ≈ 0.3 秒，和 B0 的观感接近）。 */
    private static final int STEP_TICKS = 6;
    /**
     * 开局后先等多久再让第一个动作发生：骰子 + 发牌 + 20 tick 余量。
     *
     * <p>牌局在服务端、动画在客户端，不压住的话"发牌还没放完就有人打牌"（实机踩到）。
     * 多留的 20 tick 是给"视图包晚到"的：客户端要收到换局才会开始播动画。</p>
     */
    private static final int DEAL_PAUSE = DealPlan.PRESENT_TICKS + 20;

    /** 坐下后的筹备期秒数；V1 联机测试可用 -Dmahjong.lobbySeconds=180 拉长。 */
    private static final int LOBBY_SECONDS = Integer.getInteger("mahjong.lobbySeconds", 20);
    /** 坐下后的筹备期（可以等人，也可以 /mahjong start 跳过）。 */
    private static final int LOBBY_START_TICKS = LOBBY_SECONDS * 20;
    /**
     * 一局打完到下一局之间的窗口（默认 10 秒；可用 -Dmahjong.betweenSeconds 调）。
     *
     * <p>以前和筹备期共用 {@code lobbySeconds=20}；用户实机后要求局间短一点 ——
     * 结算面板看完了就该开下一局，10 秒足够，也仍然给"来不及看战报"的人留了缓冲。</p>
     */
    private static final int BETWEEN_SECONDS = Integer.getInteger("mahjong.betweenSeconds", 10);
    private static final int BETWEEN_TICKS = BETWEEN_SECONDS * 20;
    /**
     * 局末确认窗口：30 秒不确认 → 视为离桌（规则 33b）。
     *
     * <p>V1 单人控四个客户端时可用 {@code -Dmahjong.confirmSeconds=300} 放宽；
     * 规则值不变，只是测试档。</p>
     */
    private static final int CONFIRM_SECONDS = Integer.getInteger("mahjong.confirmSeconds", 30);
    private static final int CONFIRM_TICKS = CONFIRM_SECONDS * 20;
    /**
     * 响应窗口超时（规则 19：10–15 秒）。
     *
     * <p>V1 单人控四个客户端时可用 {@code -Dmahjong.responseSeconds=60} 放宽。</p>
     */
    private static final int RESPONSE_SECONDS = Integer.getInteger("mahjong.responseSeconds", 12);
    private static final int RESPONSE_TICKS = RESPONSE_SECONDS * 20;
    /**
     * 自己回合出牌超时（规则 19b 的参数）。**2026-12-03 起默认 40 秒**
     * （原来 15 秒，用户实机后要求放宽）。
     *
     * <p>V1 单人控四个客户端时可用 {@code -Dmahjong.discardSeconds=120} 放宽。</p>
     */
    private static final int DISCARD_SECONDS = Integer.getInteger("mahjong.discardSeconds", 40);
    private static final int DISCARD_TICKS = DISCARD_SECONDS * 20;
    /** 掉线宽限（规则 19b：60 秒）。 */
    private static final int OFFLINE_TICKS = 60 * 20;
    /**
     * 从存档恢复后、**还没登录过**的人的宽限（E1）。
     *
     * <p>开服那一刻所有人都不在线，按 60 秒算等于"谁没在开服一分钟内登录，谁就丢座位"。
     * 默认 5 分钟，可用 {@code -Dmahjong.restoreSeconds=600} 放宽；配 0 等于关掉这个特性。</p>
     */
    private static final int RESTORE_OFFLINE_TICKS =
            Integer.getInteger("mahjong.restoreSeconds", 300) * 20;

    /** 一次驱动的全部时间参数（规则值只有这一份）。 */
    private static final TableDriver.Config CONFIG = new TableDriver.Config(
            STEP_TICKS, DEAL_PAUSE, LOBBY_START_TICKS, BETWEEN_TICKS,
            CONFIRM_TICKS, RESPONSE_TICKS, DISCARD_TICKS, OFFLINE_TICKS, RESTORE_OFFLINE_TICKS);

    // ------------------------------------------------------------------
    // 登记表
    // ------------------------------------------------------------------

    /**
     * 一张桌子的键：<b>维度 + 主块坐标</b>。
     *
     * <p>以前服务端那几张静态表只按 {@code BlockPos} 做键，而 {@code TableStore} 按维度 ——
     * 两个维度同坐标的两张桌会共享开门时间、队列和超时。现在键里带维度，这一整类问题消失。</p>
     */
    public record TableRef(ResourceKey<Level> dimension, BlockPos pos) {

        public TableRef {
            pos = pos.immutable();
        }
    }

    /** 每张桌子一个驱动（键 = 维度 + 主块坐标）。 */
    private static final Map<TableRef, TableDriver> DRIVERS = new HashMap<>();
    /** 玩家 → 他坐的那张桌子。**只认 UUID，不看他现在站在哪个维度**。 */
    private static final Map<UUID, TableRef> SEATED = new HashMap<>();
    /** UUID → 在线玩家引用（发手牌用；离线的会被清掉）。 */
    private static final Map<UUID, ServerPlayer> SEATED_PLAYERS = new HashMap<>();
    /** 已经播报过结算的局号（每局只发一次）。 */
    private static final Map<TableRef, Integer> SETTLED = new HashMap<>();
    /**
     * 上次给 {@link TableStore} 标脏时看到的 {@link Table#version()}。
     *
     * <p>E1 的真实写盘契约是 {@code SavedData} 只有 dirty 才写。以前只有建桌 / 拆桌会
     * {@code setDirty()}，座位、局号、钱包、确认状态变化都不会落盘 —— 4224 项测试直接调
     * {@code TableNbt.save()}，测不到这一层。这里按版本号补上。</p>
     */
    private static final Map<TableRef, Integer> LAST_VERSION = new HashMap<>();

    // ------------------------------------------------------------------
    // 开发钩子
    // ------------------------------------------------------------------

    /**
     * 自动托管的人（开发用）：服务器工作目录放一个 {@code .autoplay-dev} 文件，
     * 登录的人就会被自动安排座位、并由 AI 替他出牌 —— 人只需要看。
     *
     * <p>文件名带 {@code -dev}：生产服务器上误留一个旧的 {@code .autoplay} 不会生效。</p>
     */
    private static final Set<UUID> AUTO = new HashSet<>();
    private static final java.nio.file.Path AUTOPLAY_FLAG = java.nio.file.Path.of(".autoplay-dev");
    /** 演示局开关（开发用）：放一个 {@code .demo} 文件，放下桌子才会自己打一局给人看。 */
    private static final java.nio.file.Path DEMO_FLAG = java.nio.file.Path.of(".demo");

    /**
     * 假座位（**只在 {@code .mock-dev} 存在时可用**）。
     *
     * <p>真钱桌要求"4 个真人"（规则 41），而"真人"在逻辑层只是
     * {@code Table.Player.human == true} + 余额 ≥ 4 + 一个 UUID —— 不要求真有连接。
     * 所以一个人一台机器也能验真钱桌：自己坐一家，另外三家用假座位补上，
     * 押注 / 倍数 / 截断 / 结算 / 退款走的还是同一段 {@code Ledger} + {@code TableDriver} 代码。</p>
     *
     * <p><b>它证明不了什么</b>：假人的"钱包"是整数不是物品，所以"3 个人各自掏出 100 钻"那一步
     * 证明不了（那一步由 {@code WalletTest} 和实机钱包验证覆盖）。</p>
     */
    private static final Set<UUID> MOCK = new java.util.LinkedHashSet<>();
    private static final Map<UUID, String> MOCK_NAMES = new HashMap<>();
    private static final Map<UUID, Integer> MOCK_IDS = new HashMap<>();
    private static final Map<UUID, Integer> MOCK_REFUND = new HashMap<>();
    private static final java.nio.file.Path MOCK_FLAG = java.nio.file.Path.of(".mock-dev");
    /** 自动补假人（配合 .autoplay-dev 做无人值守验证）：放 .mock-auto 时，登录玩家坐下来后自动补 3 个假人。 */
    private static final java.nio.file.Path MOCK_AUTO_FLAG = java.nio.file.Path.of(".mock-auto");
    /**
     * V2 断线重连测试（开发用）：放 {@code .v2-kick} 时，{@code /mahjong vkick} 会把调用者踢下线。
     *
     * <p>踢的是**服务端连接**（和掉线一样），客户端会走真正的"连接丢失 → 重连"路径；
     * 正式服没有这个文件，命令只会报"没开"。</p>
     */
    private static final java.nio.file.Path V2_KICK_FLAG = java.nio.file.Path.of(".v2-kick");
    /** 放 {@code .v2-stop}：服务器每 20 tick 看一次，看到就停服（给自动验收收尾用）。 */
    private static final java.nio.file.Path V2_STOP_FLAG = java.nio.file.Path.of(".v2-stop");
    /**
     * 放 {@code .v2-table}：开服时在 (16,100,16) 放一张 4×4 牌桌（V2 的专用服务器没有"摆桌"的客户端）。
     */
    private static final java.nio.file.Path V2_TABLE_FLAG = java.nio.file.Path.of(".v2-table");
    private static int mockSeq;
    private static boolean autoMockDone;

    private ServerTables() {
    }

    // ==================================================================
    // 驱动 / 登记
    // ==================================================================

    public static TableRef ref(ServerLevel level, BlockPos master) {
        return new TableRef(level.dimension(), master);
    }

    /**
     * 取这张桌子的驱动（没有就建一个）。
     *
     * <p>驱动持有 {@link Table}、计时、队列和座位；这里只保证"每张桌子恰好一个"。</p>
     */
    public static TableDriver driver(ServerLevel level, BlockPos master) {
        TableRef key = ref(level, master);
        return DRIVERS.computeIfAbsent(key, k -> new TableDriver(
                TableStore.get(level).getOrCreate(master), CONFIG,
                new ServerPlayers(level.getServer()), AUTO::contains));
    }

    public static TableDriver driver(TableRef ref) {
        return DRIVERS.get(ref);
    }

    /** 方块实体加载时登记这张桌子。 */
    public static void register(ServerLevel level, BlockPos master) {
        TableStore.get(level).getOrCreate(master);
        driver(level, master);
    }

    /**
     * 开服：把存档里的座位登记放回 {@code SEATED} / {@code PendingStore}（E1）。
     *
     * <p>{@link TableStore} 已经把桌子（座位、模式、庄家、局号、钱包）从 NBT 读回来了；
     * 这一步补上"谁坐在哪张桌"这份跨桌索引，并告诉驱动层"这张桌子是恢复的"
     * （离线宽限从 {@code RESTORE_OFFLINE_TICKS} 算，而不是 60 秒）。</p>
     *
     * <p><b>不恢复运行时计时</b>：筹备期 / 局间 / 确认窗口 / 发牌门都从"现在"重新数 ——
     * 恢复旧计时只会让玩家在登录前就超时。</p>
     */
    public static void restoreSeats(MinecraftServer server) {
        int tables = 0;
        int humans = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
                Table table = entry.getValue();
                TableRef key = ref(level, entry.getKey());
                TableDriver d = driver(level, entry.getKey());
                d.onRestore();
                tables++;
                if (table.phase() == Table.Phase.CLOSED) {
                    continue;                    // 已经关掉的桌子没有真人（33b/33c 只在没人时关桌）
                }
                for (Seat s : Seat.values()) {
                    Table.Player p = table.player(s);
                    if (p == null || !p.human || p.uuid == null) {
                        continue;
                    }
                    SEATED.put(p.uuid, key);
                    PendingStore.get(server).set(p.uuid, p.wallet);
                    humans++;
                }
            }
        }
        if (tables > 0) {
            MahjongMod.LOG.info("[mahjong] 从存档恢复 {} 张桌子、{} 个真人座位（离线宽限 {} 秒）",
                    tables, humans, RESTORE_OFFLINE_TICKS / 20);
        }
    }

    /** 放下桌子时要不要开演示局（默认关；开发时在工作目录放一个 {@code .demo}）。 */
    public static boolean demoEnabled() {
        return java.nio.file.Files.exists(DEMO_FLAG);
    }

    /**
     * 拆桌：先把座位上的钱报出来退掉，再拆驱动和表。
     *
     * <p>以前这里按 {@code SEATED} 找钱，而 {@code SEATED} 是单键 —— 人不在同维度就找不到；
     * 现在键里带维度，找得到。</p>
     */
    public static void unregister(ServerLevel level, BlockPos master) {
        TableRef key = ref(level, master);
        MinecraftServer server = level.getServer();
        Table table = TableStore.get(level).get(master);

        // 0) G：先把这张桌子上的女仆/村民放掉，再拆座位和方块
        MobSeats.releaseTable(level, key);

        // 1) 先清"登记还在、座位已经不在表里"的脏数据（钱记在待领表里）
        List<UUID> stale = new ArrayList<>();
        for (Map.Entry<UUID, TableRef> entry : SEATED.entrySet()) {
            if (entry.getValue().equals(key)
                    && (table == null || table.seatOf(entry.getKey()) == null)) {
                stale.add(entry.getKey());
            }
        }
        for (UUID uuid : stale) {
            SEATED.remove(uuid);
            SEATED_PLAYERS.remove(uuid);
            int amount = PendingStore.get(server).take(uuid);
            if (amount > 0) {
                ServerPlayer player = server.getPlayerList().getPlayer(uuid);
                if (player != null) {
                    giveEscrow(player, amount);
                    toast(player, "桌子被拆了，取回托管 " + amount + " 钻");
                } else {
                    PendingStore.get(server).set(uuid, amount);
                }
            }
        }

        // 2) 座位还在的人：驱动层把金额报出来，走同一条退款路
        TableDriver d = DRIVERS.remove(key);
        if (d != null) {
            d.destroy();
            dispatch(level, key, d.drainEvents());
        }

        TableStore.get(level).remove(master);
        if (Boolean.TRUE.equals(FORCED.remove(key))) force(level, master, false);
        SETTLED.remove(key);
        LAST_VERSION.remove(key);
        MobChat.forget(level, key);
    }

    /** 玩家坐的桌子（没有就 null）。<b>不看玩家当前在哪个维度</b>。 */
    public static Table seatedTable(ServerPlayer player) {
        TableRef key = SEATED.get(player.getUUID());
        return key == null ? null : table(player.getServer(), key);
    }


    /** 玩家坐的那张桌子（带维度；没坐返回 null）。 */
    public static TableRef tableRefOf(ServerPlayer player) {
        return SEATED.get(player.getUUID());
    }

    private static Table table(MinecraftServer server, TableRef key) {
        if (server == null) {
            return null;
        }
        ServerLevel level = server.getLevel(key.dimension());
        return level == null ? null : TableStore.get(level).get(key.pos());
    }

    private static TableDriver driverOf(ServerPlayer player) {
        TableRef key = SEATED.get(player.getUUID());
        if (key == null || player.getServer() == null) {
            return null;
        }
        ServerLevel level = player.getServer().getLevel(key.dimension());
        return level == null ? null : DRIVERS.get(key);
    }

    /** 取某张桌子（不在服务端或没登记时返回 null）。 */
    public static Table table(Level level, BlockPos master) {
        if (!(level instanceof ServerLevel server)) {
            return null;
        }
        return TableStore.get(server).get(master);
    }

    // ==================================================================
    // 事件 → 副作用
    // ==================================================================

    /**
     * 驱动层说出来的话，在这里变成聊天、退款、待领表和日志。
     *
     * <p>这是整条链上唯一碰 {@code ServerPlayer} 和 {@code ItemStack} 的地方。</p>
     */
    private static void dispatch(ServerLevel level, TableRef key, List<TableDriver.Event> events) {
        if (events.isEmpty()) {
            return;
        }
        MinecraftServer server = level.getServer();
        PendingStore pending = PendingStore.get(server);
        for (TableDriver.Event event : events) {
            if (event instanceof TableDriver.Event.Message m) {
                ServerPlayer player = server.getPlayerList().getPlayer(m.player());
                if (player != null) {
                    notice(player, m.kind(), m.text());
                }
            } else if (event instanceof TableDriver.Event.Seated s) {
                for (TableDriver other : DRIVERS.values()) other.cancelQueue(s.player());
                SEATED.put(s.player(), key);
                ServerPlayer player = server.getPlayerList().getPlayer(s.player());
                if (player != null) {
                    SEATED_PLAYERS.put(s.player(), player);
                    // C1 §6.6：坐下就钉在座位上；开始/离开都在 J 座位面板的 GUI 按钮里
                    toast(player, "已坐下 · J 或潜行右键打开座位面板");
                }
                pending.set(s.player(), s.amount());
                MahjongMod.LOG.info("[mahjong] {} 入座 {}，托管 {} 钻（{} 人）",
                        name(server, s.player()), s.seat(), s.amount(),
                        DRIVERS.containsKey(key) ? DRIVERS.get(key).table().humanCount() : 0);
            } else if (event instanceof TableDriver.Event.Freed f) {
                if (!SEATED.remove(f.player(), key)) {
                    MahjongMod.LOG.warn("[mahjong] 跳过已处理或其他桌的退款 {} {}", key, f.player());
                    continue;
                }
                ServerPlayer leaving = server.getPlayerList().getPlayer(f.player());
                if (leaving != null) ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> leaving),
                        ClientboundHand.clear(key.pos()));
                SEATED_PLAYERS.remove(f.player());
                refund(level, key, f.player(), f.amount(), f.reason());
            } else if (event instanceof TableDriver.Event.HandStarted h) {
                MahjongMod.LOG.info("[mahjong] {} 第 {} 局开始，庄家 {}",
                        key.pos().toShortString(), h.handNumber(), h.dealer());
                // E：开局也走中央大标题。它出现在发牌动画（约 2.8 秒）的同一个窗口里，
                // 所以玩家看到的是"第 1 局 · 庄家 东"压着牌墙长出来的过程。
                String headline = "第 " + h.handNumber() + " 局 · 庄家 " + h.dealer();
                for (ServerPlayer p : playersAt(key)) {
                    banner(p, headline);
                }
            }
        }
    }

    /** 一笔退款：在线进钱包，离线进待领表，假座位记日志。 */
    private static void refund(ServerLevel level, TableRef key, UUID uuid, int amount, String reason) {
        MinecraftServer server = level.getServer();
        PendingStore pending = PendingStore.get(server);
        if (isMock(uuid)) {
            mockRefund(uuid, amount, reason);
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(uuid);
        if (player == null) {
            pending.set(uuid, amount);
            return;
        }
        if (amount > 0) {
            giveEscrow(player, amount);
        }
        pending.remove(uuid);
        toast(player, reason + "；托管 " + amount + " 钻已退回背包里的钱袋");
        MahjongMod.LOG.info("[mahjong] {} {}（托管 {} 钻已退）", name(server, uuid), reason, amount);
    }

    private static String name(MinecraftServer server, UUID uuid) {
        if (uuid == null) {
            return "?";
        }
        if (isMock(uuid)) {
            return MOCK_NAMES.getOrDefault(uuid, "假人");
        }
        ServerPlayer player = server.getPlayerList().getPlayer(uuid);
        return player == null ? uuid.toString().substring(0, 8) : player.getName().getString();
    }

    // ==================================================================
    // 驱动层要的"人"
    // ==================================================================

    /** 把 Minecraft 的玩家表 / 钱包接到 {@link TableDriver.Players} 上。 */
    private static final class ServerPlayers implements TableDriver.Players {

        private final MinecraftServer server;

        ServerPlayers(MinecraftServer server) {
            this.server = server;
        }

        @Override
        public boolean available(UUID uuid) {
            return !SEATED.containsKey(uuid);
        }

        @Override
        public boolean online(UUID uuid) {
            return isMock(uuid) || server.getPlayerList().getPlayer(uuid) != null;
        }

        @Override
        public int id(UUID uuid) {
            if (isMock(uuid)) {
                return MOCK_IDS.getOrDefault(uuid, -1000);
            }
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            return player == null ? -1 : player.getId();
        }

        @Override
        public String name(UUID uuid) {
            return ServerTables.name(server, uuid);
        }

        @Override
        public int drain(UUID uuid) {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            if (player == null) {
                return -1;
            }
            int amount = 0;
            boolean any = false;
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (stack.getItem() instanceof WalletItem) {
                    amount += WalletItem.drain(stack);
                    any = true;
                }
            }
            return any ? amount : -1;
        }

        @Override
        public void refund(UUID uuid, int amount) {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            if (player != null) {
                giveEscrow(player, amount);
            } else if (amount > 0) {
                PendingStore.get(server).set(uuid, amount);
            }
        }
    }

    // ==================================================================
    // 命令 / 交互入口
    // ==================================================================

    /** 右键牌桌：普通右键入座，潜行右键离桌。 */
    public static InteractionResult interact(ServerPlayer player, ServerLevel level, BlockPos master) {
        if (player.isShiftKeyDown()) {
            leaveByShiftClick(player, level, master);
        } else {
            sit(player, level, master);
        }
        return InteractionResult.CONSUME;
    }

    /**
     * D3：界面点「入座」。
     *
     * <p>不走 {@link #interact} —— 那个会看潜行状态（潜行 = 离桌），而界面按钮和按键状态无关。
     * 距离与"这是不是桌子"由 {@code ServerboundAction} 先验过。</p>
     */
    public static void sitFromUi(ServerPlayer player, ServerLevel level, BlockPos master) {
        sit(player, level, master);
    }

    /**
     * 潜行右键：**只给一个「离开游戏」按钮，不直接离桌**。
     *
     * <p>以前局中直接离桌会让本局作废（规则 33c）、整桌永久只记分（Q18=B），
     * 潜行右键又太容易误触；后来改成"局中显示一个可点击的确认"，但局间仍会直接走 ——
     * 玩家在局间手滑一下同样会退出座位。现在无论局中局间，潜行右键都只把按钮发到聊天栏，
     * 点一下才真的走；{@code /mahjong leave} 仍是明确出口。</p>
     */
    private static void leaveByShiftClick(ServerPlayer player, ServerLevel level, BlockPos master) {
        TableRef key = SEATED.get(player.getUUID());
        if (key == null) {
            chat(player, "你没坐在麻将桌上（普通右键入座）");
            return;
        }
        if (!key.pos().equals(master)) {
            chat(player, "你坐在另一张桌子上；离桌请对那张桌潜行右键，或 /mahjong leave");
            return;
        }
        TableDriver d = DRIVERS.get(key);
        if (d == null) {
            leave(player);                       // 桌子已经不在了：直接清登记
            return;
        }
        // 服务端直接让客户端开座位面板；不依赖客户端事件/聊天按钮。
        ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new ClientboundOpenSeat(key.pos()));
    }

    /**
     * 入座：座位由"站在哪一侧"算出来，钱和牌桌登记交给驱动层。
     *
     * <p>局中右键会被驱动层转成排队（规则 32）。</p>
     */
    private static void sit(ServerPlayer player, ServerLevel level, BlockPos master) {
        if (SEATED.containsKey(player.getUUID())) {
            chat(player, "你已经在一张桌子上了（潜行右键离桌）");
            return;
        }
        TableDriver d = driver(level, master);
        double half = TableBlock.sizeAt(level, master).half;
        Seat seat = Seat.of(ViewSeat.of(
                player.getX() - (master.getX() + half),
                player.getZ() - (master.getZ() + half)));
        d.sit(seat, player.getUUID(), level.getGameTime());
        if (d.queuePosition(player.getUUID()) > 0) {
            for (TableDriver other : DRIVERS.values()) {
                if (other != d) other.cancelQueue(player.getUUID());
            }
        }
        dispatch(level, ref(level, master), d.drainEvents());
    }

    /** 离桌（潜行右键 / {@code /mahjong leave}）。<b>在哪个维度都能离</b>。 */
    public static void leaveByCommand(ServerPlayer player) {
        leave(player);
    }

    /**
     * 命令 / 网络包的一条人类动作：发牌门、响应窗口的牌面修正、错误提示全在驱动层。
     *
     * @return 真的走了这一步
     */
    public static boolean act(ServerPlayer player, GameState.ActionType type, int kind) {
        TableRef key = SEATED.get(player.getUUID());
        TableDriver d = key == null ? null : DRIVERS.get(key);
        if (d == null || player.getServer() == null) {
            chat(player, "没找到你的座位");
            return false;
        }
        ServerLevel level = player.getServer().getLevel(key.dimension());
        if (level == null) {
            chat(player, "没找到你的座位");
            return false;
        }
        boolean ok = d.act(player.getUUID(), type, kind, level.getGameTime());
        dispatch(level, key, d.drainEvents());
        return ok;
    }

    private static void leave(ServerPlayer player) {
        TableRef key = SEATED.get(player.getUUID());
        if (key == null) {
            for (TableDriver other : DRIVERS.values()) {
                if (other.cancelQueue(player.getUUID())) {
                    toast(player, "已取消排队");
                    return;
                }
            }
            chat(player, "你没坐在麻将桌上");
            return;
        }
        TableDriver d = DRIVERS.get(key);
        ServerLevel level = player.getServer() == null ? null : player.getServer().getLevel(key.dimension());
        if (d == null || level == null) {
            SEATED.remove(player.getUUID());
            SEATED_PLAYERS.remove(player.getUUID());
            chat(player, "这张桌子已经不在了");
            return;
        }
        d.leave(player.getUUID());
        dispatch(level, key, d.drainEvents());
    }

    /** 托管余额（没坐 / 没桌返回 -1）。 */
    public static int escrow(ServerPlayer player) {
        TableDriver d = driverOf(player);
        return d == null ? -1 : d.escrow(player.getUUID());
    }

    /** 排队第几位（0 = 没排队）。 */
    public static int queuePosition(ServerPlayer player) {
        for (TableDriver d : DRIVERS.values()) {
            int position = d.queuePosition(player.getUUID());
            if (position > 0) {
                return position;
            }
        }
        return 0;
    }

    /** 排队信息（不在任何队列里返回空串）。 */
    public static String queueText(ServerPlayer player) {
        for (TableDriver d : DRIVERS.values()) {
            String text = d.queueText(player.getUUID());
            if (!text.isEmpty()) {
                return text;
            }
        }
        return "";
    }

    /** 还要等几 tick 才能动作；{@code <= 0} = 可以。 */
    public static int readyIn(ServerPlayer player) {
        TableDriver d = driverOf(player);
        if (d == null) {
            return 0;
        }
        long now = d.table() == null ? 0L : gameTime(player);
        return d.readyIn(now);
    }

    private static long gameTime(ServerPlayer player) {
        TableRef key = SEATED.get(player.getUUID());
        if (key == null || player.getServer() == null) {
            return 0L;
        }
        ServerLevel level = player.getServer().getLevel(key.dimension());
        return level == null ? 0L : level.getGameTime();
    }

    /** 给 /mahjong info 用的一行状态。 */
    public static String statusText(ServerPlayer player) {
        TableDriver d = driverOf(player);
        return d == null ? "" : d.statusText(gameTime(player));
    }

    /** 命令版：开局（跳过筹备期 / 局间）。 */
    public static boolean startNowByPlayer(ServerPlayer player, Table table) {
        TableRef key = SEATED.get(player.getUUID());
        TableDriver d = key == null ? null : DRIVERS.get(key);
        if (d == null || player.getServer() == null) {
            chat(player, "没找到你的桌子");
            return false;
        }
        ServerLevel level = player.getServer().getLevel(key.dimension());
        if (level == null) {
            chat(player, "没找到你的桌子");
            return false;
        }
        boolean ok = d.startNow(player.getUUID(), level.getGameTime());
        dispatch(level, key, d.drainEvents());
        if (ok) {
            MahjongMod.LOG.info("[mahjong] {} {} 手动开局", key.pos().toShortString(),
                    player.getName().getString());
        }
        return ok;
    }

    /** 命令版散桌。 */
    public static boolean resetByPlayer(ServerPlayer player, Table table) {
        return resetTable(player, table);
    }

    /** /mahjong reset：散桌（只记分 → 可以重新打真钱）。 */
    public static boolean resetTable(ServerPlayer player, Table table) {
        try {
            table.reset();
        } catch (IllegalStateException ex) {
            chat(player, "局中不能散桌（先离桌或等这局打完）");
            return false;
        }
        TableRef key = SEATED.get(player.getUUID());
        TableDriver d = key == null ? null : DRIVERS.get(key);
        if (d != null) {
            d.onReset();
            d.drainEvents();
        }
        chat(player, "已散桌：模式 " + table.mode() + "，庄家 " + table.dealer());
        return true;
    }

    // ==================================================================
    // S1：假座位（`.mock-dev` 才生效）
    // ==================================================================

    public static boolean mockEnabled() {
        return java.nio.file.Files.exists(MOCK_FLAG);
    }

    public static boolean isMock(UUID id) {
        return id != null && MOCK.contains(id);
    }

    /** 给命令用：在"我坐的这张桌子"上补 {@code count} 个假人，各带 {@code amount} 钻。 */
    public static int mockSeat(ServerPlayer caller, int count, int amount) {
        if (!mockEnabled()) {
            chat(caller, "假座位没开：在服务器工作目录放一个 .mock-dev 再重启");
            return 0;
        }
        TableRef key = SEATED.get(caller.getUUID());
        TableDriver d = key == null ? null : DRIVERS.get(key);
        if (d == null) {
            chat(caller, "先坐到牌桌上，再补假人");
            return 0;
        }
        if (d.table().phase() == Table.Phase.RUNNING) {
            chat(caller, "局中不能加假人（等这一局打完）");
            return 0;
        }
        ServerLevel level = caller.getServer() == null ? null : caller.getServer().getLevel(key.dimension());
        if (level == null) {
            return 0;
        }
        int added = mockSeatAt(level, key, d, count, amount);
        dispatch(level, key, d.drainEvents());
        if (added > 0) {
            chat(caller, "已补 " + added + " 个假人（各 " + amount + " 钻）—— 现在 "
                    + d.table().humanCount() + "/4 真人（含假座位），开局时判定模式");
        } else {
            chat(caller, "没有空座位了（现在 " + d.table().humanCount() + "/4 人）");
        }
        return added;
    }

    /**
     * 开发自测用：补假座位并立刻把 {@code Seated} 事件派发出去（{@code mockSeatAt} 只入座，
     * 不 dispatch）。G 的 {@code DevMobSeats} 需要一个"不用真人登录也能开局"的桌子。
     */
    public static int devMockSeat(ServerLevel level, TableRef key, TableDriver d, int count, int amount) {
        int added = mockSeatAt(level, key, d, count, amount);
        dispatch(level, key, d.drainEvents());
        return added;
    }

    /** 真正的入座：假人不碰背包，余额直接记在 {@code Table.Player.wallet} 里。 */
    public static int mockSeatAt(ServerLevel level, TableRef key, TableDriver d, int count, int amount) {
        int added = 0;
        for (Seat s : Seat.values()) {
            if (added >= count) {
                break;
            }
            if (!d.canSit(s)) {
                continue;
            }
            mockSeq++;
            UUID id = UUID.nameUUIDFromBytes(("mahjong-mock-" + mockSeq)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String name = "假人" + mockSeq;
            if (!d.sitMock(s, -1000 - mockSeq, id, name, amount, level.getGameTime())) {
                continue;
            }
            MOCK.add(id);
            MOCK_NAMES.put(id, name);
            MOCK_IDS.put(id, -1000 - mockSeq);
            MOCK_REFUND.put(id, 0);
            AUTO.add(id);                                   // 由 AI 代打（autoAct）
            added++;
        }
        return added;
    }

    // ------------------------------------------------------------------
    // 开发自测用（只有 ServerAutoTest 会调，命令层碰不到）
    // ------------------------------------------------------------------

    /** 关掉 / 打开某个 UUID 的自动托管（自测里用来制造"没人确认"的 33b 场景）。 */
    public static void devAuto(UUID uuid, boolean on) {
        if (uuid == null) {
            return;
        }
        if (on) {
            AUTO.add(uuid);
        } else {
            AUTO.remove(uuid);
        }
    }

    /** 假座位到目前为止退过多少钻（对账用）。 */
    public static int devMockRefund(UUID uuid) {
        return uuid == null ? 0 : MOCK_REFUND.getOrDefault(uuid, 0);
    }

    /** 当前所有假座位的 UUID（按入座顺序）。 */
    public static List<UUID> devMockIds() {
        return new ArrayList<>(MOCK);
    }

    /**
     * 开发自测用：把"服务器重启"在同一个进程里重放一遍（E1 的验收）。
     *
     * <p>存档 → 清运行时静态表 → 用同一份 NBT 重建 {@link TableStore} → 再走一遍
     * {@link #restoreSeats}。和真重启的差别只有 JVM 和世界文件，代码路径是同一条
     * （{@code TableNbt.save} / {@code TableNbt.load} / {@code Table.restore}）。</p>
     *
     * <p>注意它<b>不退款</b>：重启不是拆桌，钱应该还在座位上。</p>
     */
    public static void devReload(ServerLevel level) {
        CompoundTag nbt = TableNbt.save(TableStore.get(level).all());
        FORCED.forEach((key, active) -> {
            ServerLevel owner = level.getServer().getLevel(key.dimension());
            if (active && owner != null) force(owner, key.pos(), false);
        });
        DRIVERS.clear();
        SEATED.clear();
        SEATED_PLAYERS.clear();
        FORCED.clear();
        SETTLED.clear();
        LAST_VERSION.clear();
        TableStore.get(level).devReplace(TableNbt.load(nbt));
        restoreSeats(level.getServer());
    }

    /** 开发自测用：现在登记在册的座位数（跨维度）。 */
    public static int devSeatedCount() {
        return SEATED.size();
    }

    /** 开发自测用：这个 UUID 现在是否还登记着座位。 */
    public static boolean devIsSeated(UUID uuid) {
        return uuid != null && SEATED.containsKey(uuid);
    }

    /** V2 测试开关：服务器工作目录有 {@code .v2-kick} 才允许 {@code /mahjong vkick}。 */
    public static boolean v2KickEnabled() {
        return java.nio.file.Files.exists(V2_KICK_FLAG);
    }

    /**
     * 开发自测用（V2）：在服务器世界里摆一张 4×4 牌桌。
     *
     * <p>专用服务器没有"客户端摆桌"这条路，而 V2 要验的是"坐下 → 被踢 → 重连"，
     * 所以脚本用 {@code .v2-table} 让服务端自己放一张。</p>
     */
    public static void devPlaceTable(ServerLevel level, BlockPos master) {
        if (TableStore.get(level).get(master) != null) {
            unregister(level, master);
        }
        for (int dx = 0; dx < TableSize.STANDARD.side; dx++) {
            for (int dz = 0; dz < TableSize.STANDARD.side; dz++) {
                level.setBlockAndUpdate(master.offset(dx, 0, dz),
                        mahjong.mc.registry.ModBlocks.TABLE.get().defaultBlockState()
                                .setValue(mahjong.mc.block.TableBlock.PART, TableSize.STANDARD.part(dx, dz)));
            }
        }
        register(level, master);
        MahjongMod.LOG.info("[mahjong] .v2-table：在 {} 摆了一张牌桌", master.toShortString());
    }

    /** V2：把调用者**从服务端踢下线**（和掉线同一条路），客户端会走"连接丢失 → 重连"。 */
    public static void devVkick(ServerPlayer player) {
        MahjongMod.LOG.info("[mahjong] V2：主动断开 {}（测试）", player.getName().getString());
        player.connection.disconnect(Component.literal("V2 测试：服务器主动断开"));
    }

    /** 清掉我这张桌子上的假人（局中不允许）。 */
    public static int mockClear(ServerPlayer caller) {
        TableRef key = SEATED.get(caller.getUUID());
        TableDriver d = key == null ? null : DRIVERS.get(key);
        if (d == null) {
            chat(caller, "先坐到牌桌上");
            return 0;
        }
        if (d.table().phase() == Table.Phase.RUNNING) {
            chat(caller, "局中不能清假人");
            return 0;
        }
        ServerLevel level = caller.getServer() == null ? null : caller.getServer().getLevel(key.dimension());
        int removed = 0;
        List<UUID> cleared = new ArrayList<>();
        for (UUID id : new ArrayList<>(MOCK)) {
            if (!SEATED.containsKey(id) || !key.equals(SEATED.get(id))) {
                continue;
            }
            d.leave(id);
            cleared.add(id);
            removed++;
        }
        if (level != null) {
            dispatch(level, key, d.drainEvents());
        } else {
            d.drainEvents();
        }
        // 假座位表也要跟着清：不然 isMock 永远为真、MOCK_NAMES 只增不减
        for (UUID id : cleared) {
            MOCK.remove(id);
            MOCK_NAMES.remove(id);
            MOCK_IDS.remove(id);
            MOCK_REFUND.remove(id);
        }
        chat(caller, "清掉 " + removed + " 个假人");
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
    private static void logMockBalances(TableDriver d, TableRef key) {
        for (UUID id : MOCK) {
            if (!key.equals(SEATED.get(id))) {
                continue;
            }
            MahjongMod.LOG.info("[mahjong] 假人 {} 余额 {} 钻",
                    MOCK_NAMES.getOrDefault(id, "-"), Math.max(0, d.escrow(id)));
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
        for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
            TableRef key = ref(level, entry.getKey());
            TableDriver d = DRIVERS.get(key);
            if (d == null) {
                continue;
            }
            Table t = entry.getValue();
            if (t.isDemoMode() || t.phase() == Table.Phase.RUNNING) {
                continue;
            }
            if (t.humanCount() < 1) {
                continue;
            }
            autoMockDone = true;
            int added = mockSeatAt(level, key, d, Math.max(0, 4 - t.humanCount()), 100);
            dispatch(level, key, d.drainEvents());
            MahjongMod.LOG.info("[mahjong] .mock-auto：{} 补了 {} 个假人（现在 {}/4 人）",
                    entry.getKey().toShortString(), added, t.humanCount());
            return;
        }
    }

    // ==================================================================
    // 掉线 / 上线
    // ==================================================================

    @SubscribeEvent
    public static void onServerStarted(net.minecraftforge.event.server.ServerStartedEvent event) {
        restoreSeats(event.getServer());
        if (java.nio.file.Files.exists(V2_TABLE_FLAG)) {
            devPlaceTable(event.getServer().overworld(), new BlockPos(16, 100, 16));
        }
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
        // 座位保留、钱留在桌上：60 秒内回来还能接着打（规则 19b）。
        // 宽限计时由驱动层自己数（它每一拍看一次 Players.online），这里只把托管额落盘。
        SEATED_PLAYERS.remove(player.getUUID());
        TableRef key = SEATED.get(player.getUUID());
        if (key != null) {
            TableDriver d = DRIVERS.get(key);
            MinecraftServer server = player.getServer();
            if (d != null && server != null) {
                int escrow = d.escrow(player.getUUID());
                if (escrow >= 0) {
                    PendingStore.get(server).set(player.getUUID(), escrow);
                }
            }
            MahjongMod.LOG.info("[mahjong] {} 掉线，开始 {} 秒宽限",
                    player.getName().getString(), OFFLINE_TICKS / 20);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (java.nio.file.Files.exists(AUTOPLAY_FLAG)) {
            AUTO.add(player.getUUID());
        }

        MinecraftServer server = player.getServer();
        // 先取走待领记录；只有"没有座位"时才真的退钱，回到座位就恢复成当前托管额
        int pending = server == null ? 0 : PendingStore.get(server).take(player.getUUID());

        TableRef key = SEATED.get(player.getUUID());
        TableDriver d = key == null ? null : DRIVERS.get(key);
        if (key == null || d == null || player.getServer() == null) {
            if (key != null) {
                SEATED.remove(player.getUUID());
            }
            if (pending > 0) {
                giveEscrow(player, pending);
                toast(player, "取回托管 " + pending + " 钻");
            }
            return;
        }
        Seat seat = d.seatOf(player.getUUID());
        if (seat == null) {
            SEATED.remove(player.getUUID());
            if (pending > 0) {
                giveEscrow(player, pending);
                toast(player, "取回托管 " + pending + " 钻");
            }
            return;
        }
        // B1.8：重连回原来的座位。认人靠 UUID —— 重连后实体 id 会变
        d.onReconnect(player.getUUID(), player.getId());
        d.drainEvents();
        SEATED_PLAYERS.put(player.getUUID(), player);
        // 回到座位：托管仍在桌上；把待领记录恢复成当前托管额，作为崩溃/停机的兜底
        if (server != null && d.escrow(player.getUUID()) >= 0) {
            PendingStore.get(server).set(player.getUUID(), d.escrow(player.getUUID()));
        }
        ServerLevel level = server == null ? null : server.getLevel(key.dimension());
        if (level != null) {
            pushView(level, key.pos(), player);
        }
        toast(player, d.table().game() == null && d.table().phase() == Table.Phase.SETTLING
                ? "已回到 " + seat + " 座；重启前那一局已作废（押注退回），/mahjong confirm 开下一局"
                : "已回到 " + seat + " 座（牌局还在）");
        MahjongMod.LOG.info("[mahjong] {} 重连回到 {} 座", player.getName().getString(), seat);
    }

    /**
     * 重连时只补发给他一个人：公开视图 + 他自己的手牌。
     *
     * <p>平时这两样都是"版本变了才发"，而重连时版本可能早就停在原处（比如局间），
     * 所以必须在登录那一刻主动推一次，否则他要等到下一次状态变化才看得见牌。</p>
     */
    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        TableRef key = SEATED.get(player.getUUID());
        if (key != null && key.dimension().equals(player.level().dimension())) {
            pushView(player.serverLevel(), key.pos(), player);
        }
    }

    private static void pushView(ServerLevel level, BlockPos pos, ServerPlayer player) {
        if (player.level() != level) return;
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
        ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                ClientboundHand.forSeat(pos, table, seat));
    }

    // ==================================================================
    // 每 tick
    // ==================================================================

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.level.isClientSide()) {
            return;
        }
        if (!(event.level instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        if (now % 20 == 0 && java.nio.file.Files.exists(V2_STOP_FLAG)) {
            MahjongMod.LOG.info("[mahjong] 收到 .v2-stop，停服");
            level.getServer().halt(false);
            return;
        }
        autoSeatAll(level);
        maybeAutoMock(level, now);
        for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
            TableRef key = ref(level, entry.getKey());
            Table table = entry.getValue();
            TableDriver d = driver(level, entry.getKey());

            // 1) 驱动层：掉线 / 开局 / 换局 / 超时 / 推进 / 提示
            int beforeTick = table.version();
            d.tick(now);
            dispatch(level, key, d.drainEvents());

            // 1.2) G：筹备期最后 10 秒请女仆/村民走到空座。
            // 必须在 d.tick 之后：这时开局 / 队列 / 真人顶座都已经落定；
            // 也必须在实体 tick 之后（本事件就是 LevelTickEvent.END），导航才不会被 AI 覆盖。
            MobSeats.tick(level, key, table, d, now);

            // 1.25) 只在确认落座后消费牌局公开事件。
            MobChat.onTableTick(level, key, table, now);

            // 1.3) E1：Table 状态变了就标脏 —— SavedData 只在 dirty 时写盘。
            int tableVersion = table.version();
            Integer storedVersion = LAST_VERSION.put(key, tableVersion);
            if (storedVersion == null || storedVersion != tableVersion) {
                TableStore.get(level).setDirty();
            }

            // 1.5) 坐下即锁定位置（C1 §6.6）：打牌时人不能走，手才动得起来
            lockSeats(level, entry.getKey(), table);

            // 2) 结算（B1.7）：一局结束时给桌上的人播一条战报（每人一份文字，才看得清）
            announceSettlement(level, table, key);

            // 3) 区块：局中强制加载，局间释放（B1.2，Q21）
            boolean want = table.phase() == Table.Phase.RUNNING;
            Boolean had = FORCED.get(key);
            if (Boolean.TRUE.equals(had) != want) {
                force(level, key.pos(), want);
                FORCED.put(key, want);
            }

            // 4) D0/D1：每 0.5 秒给坐在这张桌上的每个人推一份"自己的 UI 状态"
            if (now % 10 == 0 || storedVersion == null || storedVersion != tableVersion || beforeTick != tableVersion) {
                pushSeatStates(level, key, d);
            }
        }
    }

    /** 每张桌子的强制加载状态（避免每 tick 重复下/撤 ticket）。 */
    private static final Map<TableRef, Boolean> FORCED = new HashMap<>();

    /** 座位锁的容差（格）：小于它就当人已经站好了，不传送。 */
    private static final double LOCK_SLOP = 0.3;

    /**
     * 坐下即锁定位置：把人钉在 {@link TableGeom#seatAnchor} 上。
     *
     * <p>为什么要有这个：打牌时人不能一边走一边看手臂做动作；而且"座位"必须是权威事实 ——
     * 以前坐下了还能走开二十格，手牌包仍按座位发，两边对不上。</p>
     *
     * <p>做法是<b>宽容差 + 少传送</b>：客户端自己在 {@code MovementInputUpdateEvent} 里把移动输入清零
     * （手感是"输入被吃掉"，不是"被拽回来"）；这里只在真漂了 0.3 格以上时才拉一次，
     * 免得每 tick 发传送包把客户端搞抖。</p>
     */
    private static void lockSeats(ServerLevel level, BlockPos master, Table table) {
        if (table == null) {
            return;
        }
        List<ServerPlayer> players = seatedAt(level, master);
        if (players.isEmpty()) {
            return;
        }
        for (ServerPlayer p : players) {
            Seat seat = table.seatOf(p.getUUID());
            if (seat == null || p.level() != level || p.isPassenger()) {
                continue;                                  // 没座位 / 在别的维度 / 坐着载具：都不动他
            }
            var size = TableBlock.sizeAt(level, master);
            double[] a = size.seat(seat.index());
            double ax = master.getX() + size.half + a[0];
            double az = master.getZ() + size.half + a[1];
            double ay = master.getY();
            if (p.position().distanceToSqr(ax, ay, az) <= LOCK_SLOP * LOCK_SLOP) {
                continue;
            }
            // 脚下没地方就别拉：否则人被吊在半空
            if (!level.getBlockState(BlockPos.containing(ax, ay - 0.2, az)).blocksMotion()) {
                continue;
            }
            p.teleportTo(level, ax, ay, az, p.getYRot(), p.getXRot());
            p.setDeltaMovement(0, 0, 0);
        }
    }

    /** 给桌上每个真人推一份自己的 UI 状态（可选动作、倒计时、确认状态、托管）。 */
    private static void pushSeatStates(ServerLevel level, TableRef key, TableDriver d) {
        for (ServerPlayer player : playersAt(key)) {
            if (player.level() != level) {
                continue;
            }
            ClientboundSeatState state = seatState(key, d, player, level.getGameTime());
            if (state != null) {
                ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), state);
            }
        }
    }

    /** 构造某个玩家的 UI 状态包。 */
    private static ClientboundSeatState seatState(TableRef key, TableDriver d, ServerPlayer player, long now) {
        Seat seat = d.seatOf(player.getUUID());
        if (seat == null) {
            return null;
        }
        Table table = d.table();
        GameState game = table.game();
        boolean presenting = d.presenting(now);
        Table.Waiting waiting = d.waitingKind(now);
        Seat waitSeat = d.waitingSeat(now);
        // options 只发给"现在该他动"的那个座位（见 SeatView）
        List<GameState.Option> options = presenting
                ? List.of() : SeatView.optionsFor(seat.index(), game);
        boolean canStart = player.hasPermissions(2)
                && (table.phase() == Table.Phase.WAITING || table.phase() == Table.Phase.SETTLING);
        return new ClientboundSeatState(key.pos(), table.session, table.animSeq(),
                game == null ? 0 : game.actions().size(), table.handNumber(), seat.index(), table.phase(),
                presenting, game == null ? GameState.Phase.ENDED : game.phase(),
                table.mode(), table.isScoreLocked(),
                table.player(seat).wallet, waitSeat == null ? -1 : waitSeat.index(), waiting,
                d.remainingTicks(seat, now), table.isConfirmed(seat), table.allConfirmed(), canStart,
                game == null ? 0 : game.wall().remaining(), options);
    }

    /** 坐在这张桌子上的人（只认座位，旁观者不算）。 */
    public static List<ServerPlayer> seatedAt(ServerLevel level, BlockPos master) {
        return playersAt(ref(level, master));
    }

    private static List<ServerPlayer> playersAt(TableRef key) {
        List<ServerPlayer> out = new ArrayList<>();
        for (Map.Entry<UUID, TableRef> entry : SEATED.entrySet()) {
            if (!entry.getValue().equals(key)) {
                continue;
            }
            ServerPlayer player = SEATED_PLAYERS.get(entry.getKey());
            if (player != null) {
                out.add(player);
            }
        }
        return out;
    }

    /**
     * 一局结束的战报（B1.7）。
     *
     * <p>桌上亮牌解决"看得见"，这条文字解决"看得清"：谁胡的、胡的什么牌、多少倍、
     * 谁付谁收。<b>每个客户端收到的都是同一份</b>，所以不存在"对面读倒"的问题。</p>
     *
     * <p><b>E 之后它只做两件事</b>：给桌上每个人弹一条中央大标题（"第 N 局 · 东家 和牌 ×8"）
     * 和一条确认提示的 toast，外加一行服务端日志。原来那两行聊天（标题 + 四家收付）
     * 已经删掉 —— 收付明细本来就在 D4 结算面板里，再往聊天栏打一遍既多余又挡牌桌。</p>
     */
    private static void announceSettlement(ServerLevel level, Table table, TableRef key) {
        if (table.phase() != Table.Phase.SETTLING) {
            return;
        }
        Integer done = SETTLED.get(key);
        if (done != null && done == table.handNumber()) {
            return;
        }
        if (done == null && table.handNumber() == 0) {
            return;
        }
        SETTLED.put(key, table.handNumber());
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
                head.append(" ").append(Tile.name(game.winTile()));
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
            } else if (game.endReason() == GameState.EndReason.WIN) {
                detail.append(p.name).append(' ').append(game.score(s)).append(" 分 · ");
            }
        }
        // E：战报<b>不再往聊天栏打两行</b> —— 那两行会直接把牌桌盖住（实机截图）。
        // 短标题进中央大标题（太长会超出窗口），细节本来就在结算面板里（D4），
        // 确认的引导进右上角 toast。完整账目仍然只走下面那行服务端日志。
        String headline;
        if (game.endReason() == GameState.EndReason.WIN) {
            headline = "第 " + table.handNumber() + " 局 · " + game.winner() + "家 和牌 ×"
                    + game.winResult().multiplier;
        } else if (game.endReason() == GameState.EndReason.DRAW) {
            headline = "第 " + table.handNumber() + " 局 · 流局";
        } else {
            headline = "第 " + table.handNumber() + " 局 · 中止";
        }
        String hint = "点「确认下一局」；" + CONFIRM_SECONDS + " 秒不确认视为离桌";
        for (ServerPlayer player : playersAt(key)) {
            banner(player, headline);
            toast(player, hint);
        }
        // 一行账本：谁胡的、收付多少、结算后每家余额 —— V1 对账只需要服务端这一份日志
        StringBuilder wallets = new StringBuilder("余额：");
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p != null && p.human) {
                wallets.append(p.name).append(' ').append(p.wallet).append(" · ");
            }
        }
        MahjongMod.LOG.info("[mahjong] {} {} | {} | {}", key.pos().toShortString(), head, detail, wallets);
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

    // ==================================================================
    // 自动托管（开发钩子）
    // ==================================================================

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
            TableRef key = ref(level, entry.getKey());
            TableDriver d = driver(level, entry.getKey());
            if (d.table().phase() == Table.Phase.RUNNING && !d.table().isDemoMode()) {
                continue;   // 真人的局中不能加入（规则 32），等局间窗口
            }
            Seat seat = d.freeSeat();
            if (seat == null) {
                continue;
            }
            if (d.table().isDemoMode()) {
                d.table().endDemo();
            }
            // 开发用的是"直接给 100 钻"，所以走 sitMock；真钱桌的托管路径由真人入座覆盖
            if (!d.sitMock(seat, player.getId(), player.getUUID(),
                    player.getName().getString(), 100, level.getGameTime())) {
                continue;
            }
            dispatch(level, key, d.drainEvents());
            chat(player, "自动托管入座 " + seat + "（开发用）");
            MahjongMod.LOG.info("[mahjong] {} 自动入座 {} @{}",
                    player.getName().getString(), seat, entry.getKey().toShortString());
            return;
        }
    }

    // ==================================================================
    // 钱包
    // ==================================================================

    /**
     * 把托管的钱装回钱包。
     *
     * <p><b>先把背包里已有的钱包全部填满，实在装不下才发新钱包。</b> 以前只往"找到的第一个
     * 钱包"里塞，塞不下就直接 {@code new} 一个 —— 而那个 first 一旦满了（576），每次退款
     * 都会多出一个新钱包：玩家坐一局、离一局，背包里就多一个，滚几次就攒出一堆空钱包。
     * 2026-12-05 实机就是这样攒到 5 个（576 + 200 + 3 个空的），并误以为"托管没成功"。</p>
     *
     * <p>钱包是可合成物品，玩家本来就能有好几个；退款只负责把"金额"放回去，不该顺手发新物品。</p>
     */
    public static void giveEscrow(ServerPlayer player, int amount) {
        if (amount <= 0) {
            return;
        }
        int left = amount;
        // 1) 已有的钱包先装满（可能不止一个）
        for (int i = 0; i < player.getInventory().getContainerSize() && left > 0; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() instanceof WalletItem) {
                left = WalletItem.fill(stack, left);
            }
        }
        // 2) 全满了才发新钱包；连背包都塞不进去就掉在脚下
        int made = 0;
        while (left > 0) {
            ItemStack wallet = new ItemStack(ModItems.WALLET.get());
            left = WalletItem.fill(wallet, left);
            if (!player.getInventory().add(wallet)) {
                player.drop(wallet, false);
            }
            made++;
        }
        if (made > 0) {
            MahjongMod.LOG.info("[mahjong] {} 退款 {} 钻：背包里的钱包装不下，补发 {} 个新钱包",
                    player.getName().getString(), amount, made);
        }
    }

    // ------------------------------------------------------------------
    // 提示通道（E · 聊天栏静音）
    // ------------------------------------------------------------------

    /**
     * 一条提示按通道分发 —— <b>全工程唯一往玩家眼前写字的地方</b>。
     *
     * <p>{@code CHAT} / {@code ACTION_BAR} 用原版机制（聊天栏 / 物品栏上方那一行），
     * {@code TOAST} / {@code BANNER} 发 {@link ClientboundNotice} 让客户端自己画。
     * 判据见 {@link NoticeKind} 的类注释。</p>
     */
    private static void notice(ServerPlayer player, NoticeKind kind, String text) {
        if (player == null || text == null || text.isEmpty()) {
            return;
        }
        if (kind.needsPacket()) {
            ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new ClientboundNotice(kind.ordinal(), text));
            return;
        }
        player.displayClientMessage(Component.literal(text), kind == NoticeKind.ACTION_BAR);
    }

    /** 聊天栏：<b>只给命令回执和报错</b>。 */
    private static void chat(ServerPlayer player, String text) {
        notice(player, NoticeKind.CHAT, text);
    }

    /** 右上角弹一下：入座 / 离桌 / 退款 / 排队 / 重连。 */
    private static void toast(ServerPlayer player, String text) {
        notice(player, NoticeKind.TOAST, text);
    }

    /** 物品栏上方一行：轮到你 / 还在发牌。 */
    private static void bar(ServerPlayer player, String text) {
        notice(player, NoticeKind.ACTION_BAR, text);
    }

    /** 中央大标题：开局 / 和牌 / 流局。 */
    private static void banner(ServerPlayer player, String text) {
        notice(player, NoticeKind.BANNER, text);
    }

    // ==================================================================
    // 停服
    // ==================================================================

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
                TableRef key = ref(level, entry.getKey());
                Table table = entry.getValue();
                for (Seat s : Seat.values()) {
                    Table.Player p = table.player(s);
                    if (p != null && p.human && p.uuid != null && !isMock(p.uuid)) {
                        pending.set(p.uuid, p.wallet);
                    }
                }
                TableDriver d = DRIVERS.get(key);
                if (d != null) {
                    logMockBalances(d, key);       // 假人不会登录，余额只记日志
                }
            }
        }
        // G：生物标记和实体一起存档；只清运行时映射，不释放生物。
        MobSeats.onServerStopping();
        MobChat.clear();
        DRIVERS.clear();
        SEATED.clear();
        SEATED_PLAYERS.clear();
        AUTO.clear();
        SETTLED.clear();
        FORCED.clear();
        LAST_VERSION.clear();
        MOCK.clear();
        MOCK_NAMES.clear();
        MOCK_IDS.clear();
        MOCK_REFUND.clear();
        autoMockDone = false;
        MahjongMod.LOG.info("[mahjong] 服务器停止：托管已记入待领表，运行时状态已清空");
    }

    // 临时区块票由主块坐标区分所有者。相邻桌、原版强加载和其他模组互不撤票。
    private static final net.minecraft.server.level.TicketType<BlockPos> TABLE_TICKET =
            net.minecraft.server.level.TicketType.create("mahjong:playing", BlockPos::compareTo);

    private static void force(ServerLevel level, BlockPos master, boolean forced) {
        var chunks = level.getChunkSource();
        for (int x = master.getX() >> 4; x <= (master.getX() + 4) >> 4; x++) {
            for (int z = master.getZ() >> 4; z <= (master.getZ() + 4) >> 4; z++) {
                var chunk = new net.minecraft.world.level.ChunkPos(x, z);
                if (forced) chunks.addRegionTicket(TABLE_TICKET, chunk, 2, master);
                else chunks.removeRegionTicket(TABLE_TICKET, chunk, 2, master);
            }
        }
    }
}
