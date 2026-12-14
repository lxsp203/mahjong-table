package mahjong.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import mahjong.core.Seat;

/**
 * 一张牌桌的<b>驱动层</b>：座位登记、开局节奏、超时、排队、局末确认、退款事件。
 *
 * <h2>为什么要有这个类</h2>
 *
 * <p>以前这些判断全在 {@code mc/server/ServerTables} 里（1627 行、12 张静态表、零离线断言），
 * 于是"第 2 局没有发牌门""局间坐下被当成已确认""36b 踢了人不退款"这类问题只能在实机里撞见。
 * 这个类把它们搬成<b>纯 Java + 注入时钟</b>，{@code test-driver.bat} 不启动 Minecraft 就能验。</p>
 *
 * <h2>它不做什么</h2>
 *
 * <ul>
 *   <li>不碰 Minecraft：牌局是 {@link Table}，钱是 {@link Players} 接口（{@code test} 里用假实现）。</li>
 *   <li>不碰渲染/网络：要发出去的话和要退的钱都变成 {@link Event}，由 {@code ServerTables} 消费。</li>
 *   <li>不持有时钟：{@code now} 由调用方传（服务端是 {@code level.getGameTime()}，测试自己数）。</li>
 * </ul>
 *
 * <h2>一张桌子的生命周期</h2>
 *
 * <pre>
 * WAITING（筹备期）→ beginHand → RUNNING → 一局结束 → SETTLING（局间 + 等确认）→ beginHand
 *                        ↑                                            │
 *                        └──────────── 33b 超时 / 36b 余额不足 ────────┘
 * </pre>
 *
 * <p><b>开局只有一个入口 {@link #beginHand}</b>：{@code startHand} + 结算被踢的人 + arm 发牌门 +
 * 排下一步。三条开局路径（筹备期、局间、{@code /mahjong start}）都走它 —— 这是 v0.5.1 的教训：
 * 一条判断如果只写在调用点、没写在唯一入口，就一定会漏。</p>
 */
public final class TableDriver {

    // ==================================================================
    // 配置
    // ==================================================================

    /**
     * 时间参数（单位 tick）。全是构造时注入的，所以规则值只有一份、测试可以调到很小。
     *
     * @param stepTicks      AI 每几步走一步
     * @param dealPauseTicks 开局后压住人类动作多久（骰子 + 发牌动画 + 视图包余量）
     * @param lobbyTicks     第一个人坐下后的筹备期
     * @param betweenTicks   一局打完到下一局之间的窗口
     * @param confirmTicks   局末确认截止（规则 33b）
     * @param responseTicks  响应窗口超时（规则 19：视为过）
     * @param discardTicks   自己回合出牌超时（规则 19b：判离桌）
     * @param offlineTicks   掉线宽限（规则 19b）
     * @param restoreOfflineTicks 从存档恢复后、**还没登录过**的人的宽限（E1：开服后给人留足登录时间）
     */
    public record Config(int stepTicks, int dealPauseTicks, int lobbyTicks, int betweenTicks,
                         int confirmTicks, int responseTicks, int discardTicks, int offlineTicks,
                         int restoreOfflineTicks) {

        public Config {
            if (stepTicks <= 0 || dealPauseTicks < 0 || lobbyTicks <= 0 || betweenTicks <= 0
                    || confirmTicks <= 0 || responseTicks <= 0 || discardTicks <= 0
                    || offlineTicks <= 0 || restoreOfflineTicks < 0) {
                throw new IllegalArgumentException("时间参数必须是正数（dealPause 可以等于 0）");
            }
        }

        /**
         * 生产默认值：一步 6 tick、筹备 20 秒、局间 10 秒、确认 30 秒、响应 12 秒、出牌 40 秒、
         * 掉线 60 秒、**恢复后未登录 5 分钟**。
         *
         * @param dealPauseTicks 由 MC 侧传入（{@code DealPlan.PRESENT_TICKS + 20}）——
         *                       常量仍然只有 {@code DealPlan} 一份
         */
        public static Config of(int dealPauseTicks) {
            return new Config(6, dealPauseTicks, 400, 200, 600, 240, 800, 1200, 6000);
        }

        /** 测试/工具用：只关心节奏时的小数字。 */
        public static Config tiny(int dealPauseTicks) {
            return new Config(1, dealPauseTicks, 20, 20, 30, 12, 15, 60, 100);
        }

        public int seconds(int ticks) {
            return Math.max(1, (ticks + 19) / 20);
        }
    }

    // ==================================================================
    // 外部世界（MC 侧实现；测试用假实现）
    // ==================================================================

    /**
     * 驱动层需要的"人"：在线与否、实体 id、名字、钱包。
     *
     * <p>把它做成接口而不是直接吃 {@code ServerPlayer}，是为了让整个类留在纯 Java 里 ——
     * 钱的口子只有 {@link #drain} / {@link #refund} 两个，其余一行不认识 Minecraft。</p>
     */
    public interface Players {
        /** 入座和排队转正都须在提取钱包之前核对全服座位。 */
        default boolean available(UUID uuid) { return true; }


        /** 在线吗。<b>假座位算在线</b>（它们没有连接，但对牌局而言在场）。 */
        boolean online(UUID uuid);

        /** 实体 id（坐进 {@link Table.Player#id}）；离线返回 -1。 */
        int id(UUID uuid);

        /** 名字（聊天栏/日志用）；离线返回 {@code "?"}。 */
        String name(UUID uuid);

        /** 取走这个人钱包里的全部钻石（入座托管）；<b>没有钱包返回 -1</b>。 */
        int drain(UUID uuid);

        /** 入座失败时把刚取走的钱还回去。 */
        void refund(UUID uuid, int amount);
    }

    // ==================================================================
    // 事件（由 ServerTables 消费成聊天/退款/日志）
    // ==================================================================

    /** 驱动层要说的话和要退的钱。 */
    public sealed interface Event {

        /**
         * 一条提示，带**通道**（E · 聊天栏静音）。
         *
         * <p>{@link NoticeKind} 决定它出现在哪：聊天栏（命令回执 / 报错）、物品栏上方的
         * 行动条（轮到你 / 还剩 N 秒）、右上角 toast（入座 / 退款 / 排队）、中央大标题
         * （开局 / 和牌）。以前这些话全挤在聊天栏，一局刷 6–8 行，结算战报直接把牌桌盖住。</p>
         */
        record Message(UUID player, NoticeKind kind, String text) implements Event {
        }

        /** 有人入座了，托管金额 = amount（ServerTables 要写 PendingStore）。 */
        record Seated(UUID player, Seat seat, int amount) implements Event {
        }

        /**
         * 座位空了，钱要退出（离桌 / 超时 / 掉线 / 确认超时 / 余额不足 / 拆桌）。
         *
         * <p>驱动层没有背包，所以只报金额和原因；退到钱包还是待领表由 {@code ServerTables} 决定。</p>
         */
        record Freed(UUID player, int amount, String reason) implements Event {
        }

        /** 一局开始了（发牌门已经 arm）。 */
        record HandStarted(int handNumber, Seat dealer) implements Event {
        }
    }

    // ==================================================================
    // 状态
    // ==================================================================

    private final Table table;
    private final Config cfg;
    private final Players players;
    private final Predicate<UUID> autoActor;
    private final DealGate gate;

    private final List<Event> out = new ArrayList<>();
    /** 掉线宽限的起点（按 UUID）。 */
    private final Map<UUID, Long> offlineSince = new HashMap<>();
    /** 这张桌子是从存档恢复的（E1）：还没登录过的人享受"恢复宽限"而不是 60 秒。 */
    private boolean restored;
    /** 恢复之后已经见过一次在线的人（见过之后回到普通 60 秒宽限）。 */
    private final Set<UUID> seenOnline = new HashSet<>();
    /** 局中右键排队（有序）。 */
    private final LinkedHashSet<UUID> queue = new LinkedHashSet<>();
    /** 本局已经用聊天栏提示过的人（每条只发一次；换桌/散桌就清）。 */
    private final Set<String> told = new HashSet<>();

    /** 下一次 AI 推进的时刻。 */
    private long nextStepAt;
    /** 筹备期截止；0 = 没在筹备。 */
    private long lobbyAt;
    /** 局间窗口截止；0 = 不在局间。 */
    private long nextHandAt;
    /** 局末确认截止；0 = 没有确认窗口。 */
    private long confirmAt;
    /** 当前在等谁、等什么、从什么时候开始。 */
    private Turn turn;
    /** 上一次"轮到你"的提示 key（避免每 tick 刷屏）。 */
    private String lastHint;

    private record Turn(Seat seat, Table.Waiting kind, long since, UUID uuid) {
    }

    public TableDriver(Table table, Config config, Players players, Predicate<UUID> autoActor) {
        this.table = table;
        this.cfg = config;
        this.players = players;
        this.autoActor = autoActor == null ? u -> false : autoActor;
        this.gate = new DealGate(config.dealPauseTicks());
    }

    public Table table() {
        return table;
    }

    public Config config() {
        return cfg;
    }

    // ==================================================================
    // 座位
    // ==================================================================

    /** 这个座位现在能不能坐（空座 / 人机 / 演示占位都能顶掉）。 */
    public boolean canSit(Seat seat) {
        Table.Player current = table.player(seat);
        return current == null || !current.human || current.id == Table.DEMO_PLAYER_ID;
    }

    /** 先找第一个能坐的座位（假座位 / 自动托管用）。 */
    public Seat freeSeat() {
        for (Seat s : Seat.values()) {
            if (canSit(s)) {
                return s;
            }
        }
        return null;
    }

    public Seat seatOf(UUID uuid) {
        return table.seatOf(uuid);
    }

    public boolean isSeated(UUID uuid) {
        return uuid != null && table.seatOf(uuid) != null;
    }

    /**
     * "直接离桌"要不要先确认（N1）。
     *
     * <p>局中离桌会让本局作废（规则 33c）。Shift+右键离桌这个入口太容易误触 ——
     * 一次手滑就毁掉整局，还会把整桌永久打成只记分（{@code scoreLocked}）。所以局中
     * 一律先问一句，由调用方决定怎么确认；{@code /mahjong leave} 是明确意图，不走这里。</p>
     *
     * @return 坐着、且牌局进行中 → true（要先确认）
     */
    public boolean needsLeaveConfirm(UUID uuid) {
        if (uuid == null || !isSeated(uuid)) {
            return false;
        }
        return table.phase() == Table.Phase.RUNNING;
    }

    /**
     * 入座 + 钱包托管。
     *
     * <p>金额由 {@link Players#drain} 现取（清空他背包里所有钱包）；没有钱包就拒绝，不动桌子。
     * 局中<b>自动排队</b>（规则 32 不允许局中加入）。</p>
     *
     * <p>约定：返回 false 时钱一定没被拿走，或者已经 {@link Players#refund} 还回去了 ——
     * 调用方不需要（也不应该）再退一次。</p>
     */
    public boolean sit(Seat seat, UUID uuid, long now) {
        if (uuid == null) {
            return false;
        }
        if (isSeated(uuid) || !players.available(uuid)) {
            message(uuid, NoticeKind.CHAT, "你已经在这张桌子上了");
            return false;
        }
        if (!table.isDemoMode() && table.phase() == Table.Phase.RUNNING) {
            queue(uuid);                      // 局中右键 = 排队（规则 32）
            return false;
        }
        if (!canSit(seat)) {
            message(uuid, NoticeKind.CHAT, seat + " 已经有人了，换一侧站");
            return false;
        }
        int amount = players.drain(uuid);
        if (amount < 0) {
            message(uuid, NoticeKind.CHAT, "背包里要有麻将钱包（右键钱包可以放钻石）");
            return false;
        }
        if (!place(seat, players.id(uuid), uuid, players.name(uuid), amount, now)) {
            players.refund(uuid, amount);
            return false;
        }
        return true;
    }

    /**
     * 假座位 / 开发用：金额直接给，不碰背包（S1 一台机器验真钱桌）。
     *
     * <p>它证明不了"钱是从钱包里掏出来的"—— 那一步由 {@code WalletTest} 和实机覆盖。</p>
     */
    public boolean sitMock(Seat seat, int entityId, UUID uuid, String name, int amount, long now) {
        if (uuid == null || isSeated(uuid) || !canSit(seat)) {
            return false;
        }
        return place(seat, entityId, uuid, name, amount, now);
    }

    private boolean place(Seat seat, int entityId, UUID uuid, String name, int amount, long now) {
        if (table.isDemoMode()) {
            table.endDemo();          // 演示局收掉：真人来了，桌子回到"刚放下来"的状态
        }
        Table.Player player = new Table.Player(entityId, uuid, name, true, amount);
        try {
            table.sit(player, seat);
        } catch (IllegalStateException ex) {
            message(uuid, NoticeKind.CHAT, ex.getMessage() == null ? "入座失败" : ex.getMessage());
            return false;
        }
        // 坐下之后先等一个筹备期（期间每有人坐下就重置）
        lobbyAt = now + cfg.lobbyTicks();
        out.add(new Event.Seated(uuid, seat, amount));
        message(uuid, NoticeKind.TOAST, "入座 " + seat + "，托管 " + amount + " 钻（钻石已收走，空钱包留在背包）；"
                + cfg.seconds(cfg.lobbyTicks()) + " 秒后开局（" + table.humanCount() + "/4 人）");
        return true;
    }

    /**
     * 离开座位。金额由 {@link Event.Freed} 报出去，钱由调用方退。
     *
     * @return 真的离开了（false = 没坐在这张桌子上）
     */
    public boolean leave(UUID uuid) {
        Seat seat = table.seatOf(uuid);
        if (seat == null) {
            message(uuid, NoticeKind.CHAT, "你没坐在这张桌子上");
            return false;
        }
        int amount = table.player(seat).wallet;
        table.leave(uuid);
        clearSeatState(seat, uuid);
        out.add(new Event.Freed(uuid, amount, "离桌"));
        return true;
    }

    /** 局中右键：排队，等这一局结束再入座。 */
    public void queue(UUID uuid) {
        if (uuid == null) {
            return;
        }
        if (queue.contains(uuid)) {
            message(uuid, NoticeKind.TOAST, "你已经在排队了（第 " + position(uuid) + " 位）");
            return;
        }
        queue.add(uuid);
        Seat waiting = table.waitingSeat();
        String who = waiting == null ? "" : "（这局在等 " + waiting + "）";
        message(uuid, NoticeKind.TOAST, "局中不能加入，已为你排队第 " + position(uuid) + " 位" + who
                + "；这一局结束后自动入座");
    }

    public boolean cancelQueue(UUID uuid) {
        return queue.remove(uuid);
    }

    public int queuePosition(UUID uuid) {
        return queue.contains(uuid) ? position(uuid) : 0;
    }

    /** 排队信息（没排队返回空串）。 */
    public String queueText(UUID uuid) {
        if (uuid == null || !queue.contains(uuid)) {
            return "";
        }
        return "排队第 " + position(uuid) + " 位（这一局结束后入座）";
    }

    private int position(UUID uuid) {
        int i = 1;
        for (UUID id : queue) {
            if (id.equals(uuid)) {
                return i;
            }
            i++;
        }
        return i;
    }

    /** 把这个座位的计时/掉线状态清掉（离桌、被踢、超时共用）。 */
    private void clearSeatState(Seat seat, UUID uuid) {
        if (turn != null && seat != null && turn.seat() == seat) {
            turn = null;
        }
        if (uuid != null) {
            offlineSince.remove(uuid);
        }
    }

    // ==================================================================
    // 确认 / 动作
    // ==================================================================

    /** 确认下一局（规则 31）。 */
    public void confirm(UUID uuid) {
        table.confirm(uuid);
    }

    /**
     * 一条人类动作。发牌门内一律拒绝（40 秒计时也从门外才开始）。
     *
     * @return 真的走了这一步
     */
    public boolean act(UUID uuid, GameState.ActionType type, int kind, long now) {
        Seat seat = table.seatOf(uuid);
        if (seat == null) {
            message(uuid, NoticeKind.CHAT, "没找到你的座位");
            return false;
        }
        long wait = gate.remaining(now);
        if (wait > 0) {
            message(uuid, NoticeKind.ACTION_BAR, "还在发牌，等 " + cfg.seconds((int) wait) + " 秒");
            return false;
        }
        GameState game = table.game();
        int actual = kind;
        // 响应窗口只有一张牌可选，和 /mahjong 命令一致
        if (game != null && game.phase() == GameState.Phase.RESPONSE
                && type != GameState.ActionType.PASS) {
            actual = game.lastDiscardKind();
        }
        try {
            table.act(seat, type, actual);
            // 玩家动作也占用一个播放节拍，避免下一家 AI 在同 tick 连续出牌。
            nextStepAt = now + cfg.stepTicks();
            turn = null;
        } catch (IllegalStateException | IllegalArgumentException ex) {
            message(uuid, NoticeKind.CHAT, ex.getMessage() == null ? "这个动作现在不合法" : ex.getMessage());
            return false;
        }
        return true;
    }

    /** /mahjong start：跳过筹备期 / 局间窗口，立刻开下一局。 */
    public boolean startNow(UUID uuid, long now) {
        if (table.phase() == Table.Phase.RUNNING) {
            message(uuid, NoticeKind.CHAT, "已经在打了");
            return false;
        }
        if (table.humanCount() < 1) {
            message(uuid, NoticeKind.CHAT, "桌上没人");
            return false;
        }
        // "我准备好了"：先把自己算作已确认，否则会在"还有别人没确认"上卡死 —— 而那个别人就是自己
        table.confirm(uuid);
        if (table.handNumber() > 0 && !table.allConfirmed()) {
            message(uuid, NoticeKind.ACTION_BAR, "其他人还没确认下一局（规则 31）");
            return false;
        }
        if (!table.isDemoMode() && !allHumansOnline()) {
            message(uuid, NoticeKind.ACTION_BAR,
                    "有人掉线，等他回来或 " + cfg.seconds(cfg.offlineTicks()) + " 秒宽限结束");
            return false;
        }
        lobbyAt = 0;
        nextHandAt = 0;
        confirmAt = 0;
        if (!beginHand(now)) {
            message(uuid, NoticeKind.CHAT, "开不了局（余额或座位问题，见上一条提示）");
            return false;
        }
        message(uuid, NoticeKind.CHAT, "已开局");
        return true;
    }

    // ==================================================================
    // 连接
    // ==================================================================

    /** 重连：实体 id 会变，座位按 UUID 认；回来重新计时（宽限期里不累计出牌超时）。 */
    public void onReconnect(UUID uuid, int newId) {
        table.rebind(uuid, newId);
        offlineSince.remove(uuid);
        turn = null;
    }

    /**
     * 拆桌：把每个真人座位的托管都报出去（钱不能跟着方块一起消失）。
     *
     * <p>只报事件，不退款 —— 调用方知道自己手里有没有 {@code ServerPlayer}。</p>
     */
    public void destroy() {
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p != null && p.human && p.uuid != null) {
                out.add(new Event.Freed(p.uuid, p.wallet, "桌子被拆了"));
            }
        }
    }

    /** 散桌：清掉所有计时和队列（桌子回到"刚放下来"）。 */
    public void onReset() {
        lobbyAt = 0;
        nextHandAt = 0;
        confirmAt = 0;
        turn = null;
        queue.clear();
        told.clear();
        lastHint = null;
        nextStepAt = 0;
        gate.reset();
    }

    // ==================================================================
    // 每 tick
    // ==================================================================

    /**
     * 服务端每 tick 调一次。
     *
     * <p>顺序照抄原来的 {@code onLevelTick}：掉线 → 开局/换局 → 超时 → 推进 → 提示。
     * "结算播报"不在驱动层（它是表现层的事），由 {@code ServerTables} 在同一 tick 里另调。</p>
     */
    public void tick(long now) {
        expireOffline(now);
        drive(now);
        tickTurnTimeout(now);
        stepIfDue(now);
    }

    /**
     * 这张桌子是从存档恢复出来的（E1）：座位已经在 {@code Table} 里，人还没登录。
     *
     * <p>恢复后不能按 60 秒算宽限 —— 开服那一刻所有人都不在线，按 60 秒算等于
     * "谁没在开服一分钟内登录，谁就丢座位"。所以恢复过的人先用
     * {@link Config#restoreOfflineTicks()}，**登录过一次**之后才回到普通宽限。</p>
     */
    public void onRestore() {
        restored = true;
    }

    /**
     * 这个人的掉线宽限（tick）。
     *
     * <p>两种口径：恢复后还没登录过的人用"恢复宽限"；其余一律用规则值 60 秒。
     * 恢复宽限配成 0 等于关掉这个特性。</p>
     */
    private long offlineGrace(UUID uuid) {
        if (restored && cfg.restoreOfflineTicks() > 0 && !seenOnline.contains(uuid)) {
            return cfg.restoreOfflineTicks();
        }
        return cfg.offlineTicks();
    }

    /** 掉线宽限：超过时限判离桌（规则 19b / 33c），钱由调用方退。 */
    private void expireOffline(long now) {
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p == null || !p.human || p.uuid == null) {
                continue;
            }
            if (players.online(p.uuid)) {
                offlineSince.remove(p.uuid);
                seenOnline.add(p.uuid);
                continue;
            }
            long since = offlineSince.computeIfAbsent(p.uuid, k -> now);
            if (now - since < offlineGrace(p.uuid)) {
                continue;
            }
            offlineSince.remove(p.uuid);
            int amount = p.wallet;
            table.leave(p.uuid);
            clearSeatState(s, p.uuid);
            out.add(new Event.Freed(p.uuid, amount,
                    "掉线超过 " + cfg.seconds((int) offlineGrace(p.uuid)) + " 秒，判离桌"));
        }
    }

    /** 开一局 / 开下一局（筹备期、局间、确认窗口、33b 超时都在这里）。 */
    private void drive(long now) {
        if (table.phase() == Table.Phase.WAITING) {
            nextHandAt = 0;
            if (table.humanCount() < 1) {
                lobbyAt = 0;
                return;                       // 桌上没人，不排开局
            }
            if (!table.isDemoMode() && !allHumansOnline()) {
                return;                       // 有人在掉线宽限里：等他回来，或宽限到期补人机
            }
            // 局末之后重新坐下的人（规则 31）：WAITING 阶段也要等他本人确认
            if (table.handNumber() > 0 && !table.allConfirmed()) {
                if (confirmAt == 0) {
                    confirmAt = now + cfg.confirmTicks();
                    return;
                }
                if (now < confirmAt) {
                    return;
                }
                table.timeoutConfirm();
                settleKicked(cfg.seconds(cfg.confirmTicks()) + " 秒未确认下一局，已视为离桌");
                confirmAt = 0;
                return;
            }
            confirmAt = 0;
            if (lobbyAt == 0) {
                lobbyAt = now + cfg.lobbyTicks();
                return;
            }
            if (now < lobbyAt) {
                return;                       // 筹备期：等人、等 /mahjong start
            }
            lobbyAt = 0;
            beginHand(now);
            return;
        }
        if (table.phase() != Table.Phase.SETTLING) {
            confirmAt = 0;
            return;
        }
        // 局间窗口：先把排队的人放上桌，再倒计时开下一局
        drainQueue();
        if (nextHandAt == 0) {
            nextHandAt = now + cfg.betweenTicks();
            confirmAt = now + cfg.confirmTicks();
            return;
        }
        // 规则 33b：局末确认超时 → 视为离桌（退款 + 释放座位）。
        // **只踢"在线且未确认"的人**：从存档恢复（E1）时，座位已经回来了、人还没登录，
        // 他们有 5 分钟的恢复宽限（expireOffline）；30 秒的确认超时如果按"所有未确认的人"算，
        // 开服半分钟就会把还没进来的人全踢掉（README 里挂了很久的那条 ⚠️）。
        if (confirmAt != 0 && now >= confirmAt && !table.allConfirmed()) {
            table.timeoutConfirm(seat -> {
                Table.Player p = table.player(seat);
                return p != null && p.uuid != null && players.online(p.uuid);
            });
            settleKicked(cfg.seconds(cfg.confirmTicks()) + " 秒未确认下一局，已视为离桌");
            confirmAt = table.allConfirmed() ? 0 : now + cfg.confirmTicks();
        }
        if (now < nextHandAt) {
            return;
        }
        autoConfirm();
        if (!table.allConfirmed()) {
            return;                           // 等确认超时，不再每个局间窗口重开
        }
        if (!table.isDemoMode() && !allHumansOnline()) {
            return;                           // 有人掉线：等回来或宽限到期
        }
        nextHandAt = 0;
        confirmAt = 0;
        beginHand(now);
    }

    /**
     * <b>全工程唯一的开局入口</b>。
     *
     * <p>开局要同时做三件事，漏一件就是一个真 bug：</p>
     * <ol>
     *   <li>{@code table.startHand()}（真钱桌还会押注）</li>
     *   <li>把 36b 余额不足被踢的人报出去（{@link Event.Freed}），由调用方退款、清登记</li>
     *   <li><b>arm 发牌门</b>：骰子 + 发牌动画放完之前不许人类动作</li>
     * </ol>
     */
    private boolean beginHand(long now) {
        try {
            table.startHand();
        } catch (IllegalStateException ex) {
            // 开不了局：可能是"没人""还没确认""余额不足"——把可能被踢的人照样交出去
            settleKicked("余额不足 " + Table.STAKE + " 钻，已自动离座");
            return false;
        }
        settleKicked("余额不足 " + Table.STAKE + " 钻，已自动离座");
        gate.onHandStart(now);
        nextStepAt = now + cfg.dealPauseTicks();
        out.add(new Event.HandStarted(table.handNumber(), table.dealer()));
        return true;
    }

    /**
     * 36b / 33b 被踢下座位的人：报出去，钱由调用方退。
     *
     * <p>原因按每个人的余额挑：{@code wallet < 底注} 一定是 36b（余额不足），
     * 其余才用调用方给的 reason。以前这里一律报"余额不足"，排障时会把 33b 的确认超时看错。</p>
     */
    private void settleKicked(String reason) {
        for (Table.Player p : table.takeKicked()) {
            if (p.uuid == null) {
                continue;
            }
            String why = p.wallet < Table.STAKE
                    ? "余额不足 " + Table.STAKE + " 钻，已自动离座"
                    : reason;
            out.add(new Event.Freed(p.uuid, p.wallet, why));
        }
    }

    /** 演示局 / 托管玩家自动点头；真正的真人要自己确认。 */
    private void autoConfirm() {
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p == null || !p.human) {
                continue;
            }
            if (table.isDemoMode() || (p.uuid != null && autoActor.test(p.uuid))) {
                table.confirm(p.id);
            }
        }
    }

    /** 每个真人都在线吗（人机 / 空座不算；假座位由 {@link Players#online} 回答"在线"）。 */
    private boolean allHumansOnline() {
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p == null || !p.human) {
                continue;
            }
            if (p.uuid == null || !players.online(p.uuid)) {
                return false;
            }
        }
        return true;
    }

    /** 局间把排队的人按顺序放上桌（入座那一刻才托管）。 */
    private void drainQueue() {
        if (queue.isEmpty() || table.phase() == Table.Phase.RUNNING) {
            return;
        }
        Iterator<UUID> it = queue.iterator();
        while (it.hasNext()) {
            UUID uuid = it.next();
            if (isSeated(uuid) || !players.available(uuid)) {
                it.remove();
                continue;
            }
            Seat free = freeSeat();
            if (free == null) {
                it.remove();
                message(uuid, NoticeKind.TOAST, "桌子坐满了，先不排队了");
                continue;
            }
            int id = players.id(uuid);
            if (id < 0) {
                continue;                    // 掉线了，先留着
            }
            int amount = players.drain(uuid);
            if (amount < 0) {
                it.remove();
                message(uuid, NoticeKind.CHAT, "轮到你了，但背包里没有麻将钱包；已取消排队");
                continue;
            }
            Table.Player player = new Table.Player(id, uuid, players.name(uuid), true, amount);
            try {
                table.sit(player, free);
            } catch (IllegalStateException ex) {
                players.refund(uuid, amount);
                continue;
            }
            it.remove();
            out.add(new Event.Seated(uuid, free, amount));
            message(uuid, NoticeKind.TOAST, "排队结束，入座 " + free + "，托管 " + amount + " 钻");
        }
    }

    /** 超时：响应 12 秒 → 过；出牌 40 秒 → 判离桌（托管由调用方退）。 */
    private void tickTurnTimeout(long now) {
        if (presenting(now)) {
            turn = null;                      // 发牌动画期间不计时，放完再从头算
            return;
        }
        Table.Waiting kind = table.waitingFor();
        Seat seat = table.waitingSeat();
        if (kind == Table.Waiting.NONE || seat == null) {
            turn = null;
            return;
        }
        Table.Player who = table.player(seat);
        if (who == null) {
            turn = null;
            return;
        }
        if (who.uuid != null && offlineSince.containsKey(who.uuid)) {
            turn = null;                      // 掉线的人不叠出牌超时，交给 60 秒宽限
            return;
        }
        if (turn == null || turn.seat() != seat || turn.kind() != kind) {
            turn = new Turn(seat, kind, now, who.uuid);
            return;
        }
        int limit = kind == Table.Waiting.RESPONSE ? cfg.responseTicks() : cfg.discardTicks();
        int left = limit - (int) (now - turn.since());
        if (left > 0) {
            // E 之后这里**不再**发"还剩 N 秒"的行动条：HUD / 选牌层的状态行本来就带倒计时，
            // 两条同时出现会说同一件事（真机截图确认过），而且原版行动条的位置正好压在
            // 我们的面板中间。
            return;
        }
        turn = null;
        if (kind == Table.Waiting.RESPONSE) {
            table.timeoutResponse();
            return;
        }
        int amount = who.wallet;
        table.timeoutDiscard();
        clearSeatState(seat, who.uuid);
        out.add(new Event.Freed(who.uuid, amount, "出牌超时，判离桌（规则 19b）"));
    }

    /** 每 {@code stepTicks} 推进一步（最多一个人机动作）。 */
    private void stepIfDue(long now) {
        if (nextStepAt != 0 && now < nextStepAt) {
            return;
        }
        nextStepAt = now + cfg.stepTicks();
        if (!autoAct()) {
            table.step();
        }
        hintActor(now);
    }

    /** 托管玩家：轮到他时用 AI 替他走一步（开发用自动播放 / 假座位）。 */
    private boolean autoAct() {
        if (table.waitingFor() == Table.Waiting.NONE) {
            return false;
        }
        Seat seat = table.waitingSeat();
        if (seat == null) {
            return false;
        }
        Table.Player who = table.player(seat);
        if (who == null || who.uuid == null || !autoActor.test(who.uuid)) {
            return false;
        }
        return table.autoAct(seat);
    }

    /** 提示"轮到你"（每个动作步一次，不刷屏）。 */
    private void hintActor(long now) {
        if (presenting(now)) {
            return;                           // 发牌还没放完，先别喊"你出牌"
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
        if (key.equals(lastHint)) {
            return;
        }
        lastHint = key;
        // E 之后"轮到你"不再发行动条：HUD / 选牌层的状态行已经写着"轮到你（出牌）40s"，
        // 原版行动条再打一遍是重复，而且它固定画在物品栏上方，会插进我们的面板中间。
        // 这里只保留"每局每人一次"的操作指引（toast）。
        String toldKey = "hint" + table.handNumber() + ":" + actor;
        if (told.add(toldKey)) {
            out.add(new Event.Message(who.uuid, NoticeKind.TOAST, "你出牌：/mahjong d <牌>（Tab 补全），"
                    + cfg.seconds(cfg.discardTicks()) + " 秒不出会判离桌"));
        }
    }

    // ==================================================================
    // 查询（ServerTables / 命令 / UI 状态包用）
    // ==================================================================

    /** 现在还在放骰子/发牌动画吗。 */
    public boolean presenting(long now) {
        return gate.presenting(now);
    }

    /** 还要等几 tick 才能动作（{@code <= 0} = 可以）。 */
    public int readyIn(long now) {
        long left = gate.remaining(now);
        return left <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, left);
    }

    /**
     * 筹备期还剩多少 tick；{@code -1} = 现在不在筹备期（局中 / 局间 / 确认窗口 / 桌上没人）。
     *
     * <p>G 的"最后 10 秒开始吸女仆和村民"需要一个只读的节奏查询面。驱动层本来就持有
     * {@code lobbyAt}，但它是私有的；把这段判断留在这里，MC 层（{@code MobSeats}）就不用
     * 自己猜"现在离开局还有多久"，也能被 {@code TableDriverTest} 离线验。</p>
     *
     * <p>已经到点但还没被 tick 开局的瞬间返回 {@code 0}（不是 {@code -1}）—— 调用方
     * 仍可把 {@code 0 <= rem <= threshold} 当成"最后窗口"。</p>
     */
    public long lobbyRemaining(long now) {
        if (table.phase() != Table.Phase.WAITING || lobbyAt == 0) {
            return -1L;
        }
        return Math.max(0L, lobbyAt - now);
    }

    /** 现在在等谁（发牌门内 / 人机回合 / 局间都是 null）。 */
    public Seat waitingSeat(long now) {
        return presenting(now) ? null : table.waitingSeat();
    }

    /** 现在等的是什么（发牌门内是 {@code NONE}）。 */
    public Table.Waiting waitingKind(long now) {
        return presenting(now) ? Table.Waiting.NONE : table.waitingFor();
    }

    /** 这个座位现在离"该他动"还剩几 tick（{-1} = 没有倒计时）。 */
    public int remainingTicks(Seat viewer, long now) {
        if (presenting(now)) {
            return -1;
        }
        if (table.phase() == Table.Phase.WAITING) {
            long at = table.handNumber() > 0 && !table.allConfirmed() ? confirmAt : lobbyAt;
            return at == 0 ? -1 : (int) (at - now);
        }
        if (table.phase() == Table.Phase.SETTLING) {
            if (confirmAt != 0 && !table.allConfirmed()) {
                return (int) (confirmAt - now);
            }
            return -1;
        }
        if (table.phase() == Table.Phase.RUNNING && waitingSeat(now) == viewer) {
            Turn t = turn;
            if (t != null && t.seat() == viewer && t.kind() == table.waitingFor()) {
                int limit = t.kind() == Table.Waiting.RESPONSE ? cfg.responseTicks() : cfg.discardTicks();
                return limit - (int) (now - t.since());
            }
        }
        return -1;
    }

    /** 托管金额（没坐返回 -1）。 */
    public int escrow(UUID uuid) {
        Seat seat = table.seatOf(uuid);
        return seat == null ? -1 : table.player(seat).wallet;
    }

    /** /mahjong info 那一行：筹备期 / 局间 / 确认 / 等谁出牌，带剩余秒数。 */
    public String statusText(long now) {
        if (table.phase() == Table.Phase.WAITING) {
            if (lobbyAt != 0) {
                return "开局倒计时：" + seconds(lobbyAt - now) + " 秒（/mahjong start 跳过，需 OP）";
            }
            if (confirmAt != 0 && !table.allConfirmed()) {
                return "确认还剩 " + seconds(confirmAt - now) + " 秒";
            }
            return "";
        }
        if (table.phase() == Table.Phase.SETTLING) {
            StringBuilder sb = new StringBuilder();
            if (nextHandAt != 0) {
                sb.append("下一局：").append(seconds(nextHandAt - now)).append(" 秒");
            }
            if (confirmAt != 0 && !table.allConfirmed()) {
                if (sb.length() > 0) {
                    sb.append(" · ");
                }
                sb.append("确认还剩 ").append(seconds(confirmAt - now)).append(" 秒");
            }
            return sb.length() == 0 ? "等下一局" : sb.toString();
        }
        if (table.phase() == Table.Phase.RUNNING) {
            Table.Waiting waiting = table.waitingFor();
            Seat seat = table.waitingSeat();
            if (waiting == Table.Waiting.NONE || seat == null) {
                return "";
            }
            Table.Player who = table.player(seat);
            String what = waiting == Table.Waiting.RESPONSE ? "响应" : "出牌";
            String text = "等 " + (who == null ? seat + " 家" : who.name) + " " + what;
            Turn t = turn;
            if (t != null && t.seat() == seat && t.kind() == waiting) {
                int limit = waiting == Table.Waiting.RESPONSE ? cfg.responseTicks() : cfg.discardTicks();
                text += "，还剩 " + seconds(limit - (now - t.since())) + " 秒";
            }
            return text;
        }
        return "";
    }


    /** 取走这一拍产生的事件（调用方负责翻译成聊天/退款/日志）。 */
    public List<Event> drainEvents() {
        if (out.isEmpty()) {
            return List.of();
        }
        List<Event> copy = new ArrayList<>(out);
        out.clear();
        return copy;
    }

    // ==================================================================
    // 小工具
    // ==================================================================

    /**
     * 攒一条提示 —— **通道由调用点决定**（E · 聊天栏静音）。
     *
     * <p>每条都必须显式给 {@link NoticeKind}，这是刻意的：让"这句话凭什么写进聊天栏"
     * 在代码里看得见，而不是靠一个默认值兜底。判据见 {@link NoticeKind} 的类注释。</p>
     */
    private void message(UUID uuid, NoticeKind kind, String text) {
        if (uuid != null && text != null && !text.isEmpty()) {
            out.add(new Event.Message(uuid, kind, text));
        }
    }

    private long seconds(long ticks) {
        return ticks <= 0 ? 0 : (ticks + 19) / 20;
    }
}
