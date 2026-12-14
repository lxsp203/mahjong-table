package mahjong.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import mahjong.ai.AiView;
import mahjong.ai.MahjongAI;
import mahjong.ai.TierController;
import mahjong.core.Seat;
import mahjong.game.GameState.ActionType;
import mahjong.game.GameState.EndReason;
import mahjong.game.GameState.Option;

/**
 * 牌桌 / 多局层（规则 24–34、36–43、47–50）。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>座位与模式：4 真人 = 真钱，出现人机 = 只记分（规则 36 / 36b / 41）</li>
 *   <li>轮庄：赢家做庄；庄家赢或流局则连庄（规则 28 / 30b）</li>
 *   <li>补人机：空座、离桌、超时未确认（规则 33 / 33b / 33c）</li>
 *   <li>确认下一局：真人对局需手动确认，人机自动确认（规则 31 / 50）</li>
 *   <li>动态难度：只在 1 真人 + 3 人机时启用（规则 48）</li>
 * </ul>
 *
 * <p><b>模式是单向的</b>（Q18=B）：一旦桌上出现过人机，本桌从此只记分，
 * 直到散桌重开。真人在局间坐回也不会恢复真实结算。</p>
 */
public final class Table {

    /** 结算模式。 */
    public enum Mode {
        /** 4 个真人，真实钻石。 */
        MONEY,
        /**
         * 只记分（不下注、不扣钱）。两种来源都会进这里：
         * 桌上有人机，或者本桌已经 {@code scoreLocked}（出现过人机之后永久锁死，规则 41 / Q18=B）。
         */
        SCORE
    }

    /** 牌桌阶段。 */
    public enum Phase {
        /** 等待开局 / 局间等待。 */
        WAITING,
        /** 牌局进行中（不可入座）。 */
        RUNNING,
        /** 本局已结束，等所有人确认下一局。 */
        SETTLING,
        /** 没有真人了，桌子关闭。 */
        CLOSED
    }

    /** 一个参与者。 */
    public static final class Player {
        /** 实体 id。**重连后会变**，所以座位归属按 UUID 认，断线重连时用 rebind 更新它。 */
        public int id;
        /** 玩家 UUID（B1.6：掉线宽限要按 UUID 找座位；人机 / 演示占位为 null）。 */
        public final java.util.UUID uuid;
        public final String name;
        public final boolean human;
        /** 真实钻石余额（只在 MONEY 模式变动）。 */
        public int wallet;
        /** 人机模式的累计分（只增不减，规则 43）。 */
        public int score;

        public Player(int id, String name, boolean human, int wallet) {
            this(id, null, name, human, wallet);
        }

        public Player(int id, java.util.UUID uuid, String name, boolean human, int wallet) {
            this.id = id;
            this.uuid = uuid;
            this.name = name;
            this.human = human;
            this.wallet = wallet;
        }

        @Override
        public String toString() {
            return name + (human ? "" : "[AI]");
        }
    }

    /** 固定底注（规则 35）。 */
    public static final int STAKE = 4;

    /** 演示模式占位玩家的 id（B1.1 用，B1.4 接上入座后删）。 */
    public static final int DEMO_PLAYER_ID = -100;

    private final Player[] seats = new Player[4];
    private final MahjongAI[] bots = new MahjongAI[4];
    private final boolean[] confirmed = new boolean[4];
    /** 本局开始 / 局末被踢下座位的人（36b / 33b），由驱动方退款并释放座位。 */
    private final List<Player> kicked = new ArrayList<>();
    private final TierController tier = new TierController(false);
    private final List<String> log = new ArrayList<>();
    private final Random random;
    private final long seedBase;
    // 运行期桌子身份，和洗牌种子完全独立。重建或重载时开始新的同步会话。
    public final long session = java.util.UUID.randomUUID().getLeastSignificantBits();

    private Mode mode = Mode.SCORE;
    /** 一旦转成只记分，就再也不回真钱（Q18=B）。 */
    private boolean scoreLocked;
    /** 累计的不变量 / 监听器问题，散桌（{@link #reset()}）时清空（A10 的观测口）。 */
    private String checkFailure;
    /**
     * 演示模式（B1.1 的临时驱动）：四个座位都交给人机推。
     *
     * <p>B1.4 接上入座之后删掉 —— 那时候"谁在打"由真人和补位人机决定，
     * 不再需要 {@link #DEMO_PLAYER_ID} 这个占位。</p>
     */
    private boolean demoMode;
    private Phase phase = Phase.WAITING;
    private Seat dealer = Seat.EAST;      // 规则 27：首局东侧座位做庄
    private GameState game;
    private int handNumber;

    /** 牌墙一面有几墩（136 张 = 68 墩 = 4 × 17）。和 `mc.layout.TableGeom` 是同一个数。 */
    private static final int WALL_STACKS_PER_SIDE = 17;

    /** 本局两颗骰子（§13.2：只掷一次，2–12）。服务端决定，客户端只显示。 */
    private int dieA = 1;
    private int dieB = 1;
    /** 开牌墩所在的座位与"从该面墙右端数第几墩"。 */
    private int wallStartSeat;
    private int wallStartStack;
    /** 状态版本号：每次状态变化 +1，用来判断"要不要给客户端重发视图"。 */
    private int version;

    /** 动画事件环留几条（C1）：够一次突发（明杠/补杠 = 两步事件）+ 几步余量。 */
    private static final int ANIM_RING = 8;
    /**
     * 最近发生的几个 {@link GameEvent}（C1 动画的输入）。
     *
     * <p>只留最近 {@link #ANIM_RING} 条：客户端每 4 tick 收一次视图，一步 6 tick，
     * 稳态下每次恰好一条；留 8 条是为了"杠"那一步的两条 + 网络抖动时的追赶余量。</p>
     */
    private final java.util.ArrayDeque<GameEvent> animRing = new java.util.ArrayDeque<>();
    /** 事件序号：单调递增，跨局不清零 —— 客户端靠它去重、靠差值判断"漏了几条"。 */
    private long animSeq;

    public Table() {
        this(20260101L);
    }

    public Table(long seed) {
        this.seedBase = seed;
        this.random = new Random(seed);
    }

    // ==================================================================
    // 座位
    // ==================================================================

    /** 局间入座 / 坐回自己座位（规则 32 / 33d）。 */
    public void sit(Player player, Seat seat) {
        if (phase == Phase.RUNNING) {
            throw new IllegalStateException("局中不能加入（规则 32）");
        }
        Player current = seats[seat.index()];
        if (current != null && current.human && current.id != DEMO_PLAYER_ID) {
            throw new IllegalStateException(seat + " 已有人");
        }
        seats[seat.index()] = player;
        // 新坐下的人一律"未确认下一局"（规则 31）。这一行以前没有，于是局间顶掉人机 / 坐进
        // 空座的人会继承上一位的 confirmed=true，下一局在他没点确认的情况下就开了（33d）。
        confirmed[seat.index()] = false;
        // 只把「已关闭」的桌子重新打开。不要无条件打回 WAITING ——
        // 那会让 SETTLING（等全员确认）被一个入座动作跳过（A4，违反规则 31）。
        if (phase == Phase.CLOSED) {
            phase = Phase.WAITING;
        }
        version++;
        note(player + " 入座 " + seat);
    }

    /** 离桌（规则 33c / 33b）。局中离桌会让本局作废。 */
    public void leave(int playerId) {
        Seat seat = seatOf(playerId);
        if (seat == null) {
            return;
        }
        leaveSeat(seat);
    }

    private void leaveSeat(Seat seat) {
        Player p = seats[seat.index()];
        version++;
        note(p + " 离桌 " + seat);
        if (phase == Phase.RUNNING) {
            game.abort();
            scoreLocked = true;               // 有人机补位 -> 无货币
            seats[seat.index()] = null;
            afterHand();
        } else {
            seats[seat.index()] = null;
            confirmed[seat.index()] = true;
            if (phase == Phase.SETTLING && allConfirmed()) {
                phase = Phase.WAITING;
            }
        }
        if (humanCount() == 0) {
            phase = Phase.CLOSED;
            note("没有真人了，桌子关闭");
        }
    }

    public Seat seatOf(int playerId) {
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p != null && p.id == playerId) {
                return s;
            }
        }
        return null;
    }

    /** 按 UUID 找座位（B1.6 的掉线宽限用）。 */
    public Seat seatOf(java.util.UUID uuid) {
        if (uuid == null) {
            return null;
        }
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p != null && uuid.equals(p.uuid)) {
                return s;
            }
        }
        return null;
    }

    /**
     * 重连：把座位上的实体 id 换成新的。
     *
     * <p>断线重连后 {@code ServerPlayer.getId()} 会变，但坐的还是同一个座位（UUID 不变）。
     * 不更新的话，seatOf(player.getId()) 会找不到人 —— 命令、离桌、托管退款全失效。</p>
     */
    public void rebind(java.util.UUID uuid, int newId) {
        Seat seat = seatOf(uuid);
        if (seat != null) {
            seats[seat.index()].id = newId;
            version++;
        }
    }

    /** 按 UUID 确认下一局（规则 31）。 */
    public void confirm(java.util.UUID uuid) {
        Seat seat = seatOf(uuid);
        if (seat != null && !confirmed[seat.index()]) {
            confirmed[seat.index()] = true;
            version++;
        }
    }

    /** 按 UUID 离桌（规则 33c）。 */
    public void leave(java.util.UUID uuid) {
        Seat seat = seatOf(uuid);
        if (seat != null) {
            leaveSeat(seat);
        }
    }

    public Player player(Seat seat) {
        return seats[seat.index()];
    }

    public int humanCount() {
        int n = 0;
        for (Player p : seats) {
            if (p != null && p.human) {
                n++;
            }
        }
        return n;
    }

    // ==================================================================
    // 开局
    // ==================================================================

    /**
     * 开始一局。调用前应确保 {@link #allConfirmed()} 为真（或首局）。
     */
    public void startHand() {
        if (phase == Phase.RUNNING) {
            throw new IllegalStateException("上一局还没结束");
        }
        // A4 / 规则 31：非首局必须全员确认过才能开。
        // 以前这里能绕过 —— 写死一张"下一局"的调用就开了，sit() 还会把 SETTLING 打回 WAITING。
        if (handNumber > 0 && !allConfirmed()) {
            throw new IllegalStateException("还有真人没确认下一局（规则 31）");
        }
        prepareSeats();
        if (humanCount() < 1) {
            // 走到这里说明"座位上空无一人"或"唯一的真人都被 36b 踢掉了"。
            // 必须把桌子关掉再报错 —— 否则它会停在 WAITING，等一个永远不来的下一局。
            phase = Phase.CLOSED;
            note("没有真人了，桌子关闭");
            throw new IllegalStateException(
                    "桌上没有真人（座位空着，或余额不足 " + STAKE + " 被自动离座），本桌关闭（规则 34）");
        }
        handNumber++;

        // §13.2：一次掷两颗（2–12）。从庄家起沿上家方向数 p 家、那面墙右端数 p 墩。
        dieA = 1 + random.nextInt(6);
        dieB = 1 + random.nextInt(6);
        int p = dieA + dieB;
        wallStartSeat = Math.floorMod(dealer.index() - (p - 1), 4);
        wallStartStack = (p - 1) % WALL_STACKS_PER_SIDE;

        game = new GameState(dealer, seedBase + handNumber * 7919L, mode == Mode.MONEY);
        // 生产驱动：不变量被破坏时把本局作废，而不是把异常抛到服务器主线程上（A10）。
        // 测试仍可直接调 game.debugCheck() 当场红。
        game.setFailFast(false);
        // C1：把事件流接进环里。监听器抛异常不会带走牌局（GameState 自己兜）。
        game.setListener(this::onAnimEvent);
        if (mode == Mode.MONEY) {
            for (Seat s : Seat.values()) {
                game.setBalance(s, seats[s.index()].wallet);
                game.seatIn(s, STAKE);
            }
        }
        game.start();
        for (int i = 0; i < 4; i++) {
            confirmed[i] = false;
        }
        phase = Phase.RUNNING;
        version++;
        note("第 " + handNumber + " 局开始，庄家 " + dealer + "，模式 " + mode);
        // 这里不 pump：服务端由 tick 里的 step() 一步一推，测试自己调 pump()。
    }

    /** 检查座位、决定模式、补人机。 */
    private void prepareSeats() {
        // 规则 33：空座补人机
        for (Seat s : Seat.values()) {
            if (seats[s.index()] == null) {
                seats[s.index()] = makeBot(s);
                note("空座 " + s + " 补人机");
            }
        }
        // 规则 36b：余额 < 4 的真人自动离座、补人机。
        // **只对"本来会是真钱桌"的牌桌做**（4 个真人 + 没锁死）：只记分桌根本不用钱，
        // 钱包多少都该能坐。以前这里无条件踢，结果会把记分桌上唯一那个（可能只是
        // 上一桌输光了的）真人踢掉，然后 startHand 抛"真人最少 1 个"。
        if (!scoreLocked && allHuman()) {
            for (Seat s : Seat.values()) {
                Player p = seats[s.index()];
                if (p.human && p.wallet < STAKE) {
                    note(p + " 余额 " + p.wallet + " < " + STAKE + "，自动离座，整桌转只记分");
                    kicked.add(p);
                    seats[s.index()] = makeBot(s);
                }
            }
        }
        // 模式：4 个真人、每人都够 4 钻、且没锁死，才是真钱桌
        mode = computeMode();
        if (mode == Mode.SCORE) {
            scoreLocked = true;
        }
        // 规则 48：动态难度只在 1 真人 + 3 人机时启用
        tier.setEnabled(humanCount() == 1);
        for (Seat s : Seat.values()) {
            if (!seats[s.index()].human) {
                bots[s.index()] = new MahjongAI(s, tier.current(),
                        new MahjongAI.Config(), new Random(random.nextLong()));
            }
        }
    }

    /** 四个座位都是真人吗（调用前空座已经补过人机）。 */
    private boolean allHuman() {
        for (Seat s : Seat.values()) {
            if (!seats[s.index()].human) {
                return false;
            }
        }
        return true;
    }

    /** 按当前座位和钱包算模式，<b>不</b>改 {@link #scoreLocked}。空座、人机、余额不足都算只记分。 */
    private Mode computeMode() {
        if (scoreLocked) {
            return Mode.SCORE;
        }
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p == null || !p.human || p.wallet < STAKE) {
                return Mode.SCORE;
            }
        }
        return Mode.MONEY;
    }

    /**
     * 散桌 / 重置：把这张桌子退回"刚放下来"的状态。
     *
     * <p><b>为什么需要</b>：桌上出现人机之后本桌永久只记分（Q18=B），而"一个人先开一桌
     * 练手"必然会引入人机 —— 于是朋友来了也打不了真钱，只能把方块拆了重放。这个方法就是
     * 那个"拆了重放"，但不用拆方块。</p>
     *
     * <p><b>做什么</b>：解锁 {@link #scoreLocked}、按当前座位重算模式、庄家回到东家
     * （规则 27：首局东侧座位做庄）。<b>不赶人</b> —— 人机座位本来就能被真人顶掉
     * （{@link #sit}），所以四个人坐下之后就能重新打成真钱桌。</p>
     *
     * <p><b>不允许在牌局进行中调用</b>：局中要退请走 {@link #leave}（本局作废）。</p>
     */
    public void reset() {
        if (phase == Phase.RUNNING) {
            throw new IllegalStateException("牌局进行中不能散桌（要退请走 leave，本局作废）");
        }
        scoreLocked = false;
        checkFailure = null;
        mode = computeMode();
        dealer = Seat.EAST;
        if (phase == Phase.CLOSED) {
            phase = Phase.WAITING;
        }
        version++;
        note("散桌（重置）：模式 = " + mode + "，庄家回到 " + dealer);
    }

    private Player makeBot(Seat seat) {
        return new Player(-1 - seat.index(), "人机" + seat.label(), false, 0);
    }

    // ==================================================================
    // 推进
    // ==================================================================

    /** 一直跑 AI，直到需要真人动作或本局结束（测试用；服务端请用 {@link #step()}）。 */
    public void pump() {
        int guard = 0;
        while (step()) {
            if (++guard > 5000) {
                throw new IllegalStateException("pump 空转，牌局走不下去：" + this);
            }
        }
    }

    /**
     * 推进一步：**最多做一个人机动作**。
     *
     * <p>服务端每个节拍只该调它一次 —— 一次 {@link #pump()} 会把"推到轮到真人为止"的
     * 十几步全塞进同一个 tick（B0 踩过，坑 #33）。</p>
     *
     * @return 之后还有没有自动动作要跑（false = 等真人 / 已结束 / 没开局）
     */
    public boolean step() {
        if (phase != Phase.RUNNING || game == null) {
            return false;
        }
        Seat actor = game.actor();
        if (actor == null) {
            return false;
        }
        Player p = seats[actor.index()];
        if (!demoMode && p != null && p.human) {
            return false;
        }
        botAct(actor);
        return phase == Phase.RUNNING;
    }

    /**
     * 托管：用 AI 替**这个座位**走一步（不管他是不是真人）。
     *
     * <p>两个用处：规则 19b 的"局内改托管"（B1.6 的另一种处理方式），
     * 以及开发用自动播放 —— 让两个客户端自己坐下、自己打完，人只需要看。</p>
     *
     * @return 真的走了一步
     */
    public boolean autoAct(Seat seat) {
        if (phase != Phase.RUNNING || game == null || seat == null || game.actor() != seat) {
            return false;
        }
        botAct(seat);
        return true;
    }

    /** 让 AI 替指定座位做一个动作（step / autoAct 共用）。 */
    private void botAct(Seat actor) {
        MahjongAI bot = bots[actor.index()];
        if (bot == null) {
            // 不该发生：prepareSeats 给每个非真人座位都建了 AI。
            // 但托管 / 中途换人可能留下空洞，补建一个总比 NPE 好（A9）。
            bot = new MahjongAI(actor, tier.current(), new MahjongAI.Config(),
                    new Random(random.nextLong()));
            bots[actor.index()] = bot;
            note("座位 " + actor + " 缺 AI，已补建");
        }
        Option o = bot.decide(AiView.of(game, actor));
        game.act(actor, o.type, o.kind);
        version++;
        if (game.phase() == GameState.Phase.ENDED) {
            afterHand();
        }
    }

    /** 真人动作。 */
    public void act(Seat seat, ActionType type, int kind) {
        if (phase != Phase.RUNNING) {
            throw new IllegalStateException("现在不是牌局进行中");
        }
        if (game == null) {
            throw new IllegalStateException("还没有牌局（先 startHand）");
        }
        game.act(seat, type, kind);
        version++;
        if (game.phase() == GameState.Phase.ENDED) {
            afterHand();
        }
        // 也不 pump：真人动完，人机该走的那几步交给服务端 tick（或测试显式调 pump）。
    }

    private void afterHand() {
        phase = Phase.SETTLING;
        version++;
        // 记下这一局里不变量/监听器出过的问题（A10）：不能因为换了一局就忘了。
        if (game != null && game.checkFailure() != null) {
            checkFailure = game.checkFailure();
        }

        // 结算落账
        if (mode == Mode.MONEY && game.ledger() != null) {
            for (Seat s : Seat.values()) {
                if (seats[s.index()] != null) {
                    seats[s.index()].wallet = game.ledger().balance(s);
                }
            }
        } else {
            for (Seat s : Seat.values()) {
                if (seats[s.index()] != null) {
                    seats[s.index()].score += game.score(s);
                }
            }
        }

        // 轮庄（规则 28 / 30b）
        if (game.endReason() == EndReason.WIN) {
            dealer = game.winner();
            note("第 " + handNumber + " 局：" + seats[dealer.index()] + " 和牌，×"
                    + game.winResult().multiplier);
        } else if (game.endReason() == EndReason.ABORTED) {
            note("第 " + handNumber + " 局：中止，本局作废");
        } else {
            note("第 " + handNumber + " 局：流局，本局作废");
        }

        // 动态难度（规则 48）
        if (tier.isEnabled()) {
            boolean humanWon = game.endReason() == EndReason.WIN
                    && seats[game.winner().index()] != null
                    && seats[game.winner().index()].human;
            tier.onHandEnd(humanWon, game.endReason() != EndReason.WIN);
        }

        // 确认下一局：人机自动确认（规则 50）
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            confirmed[s.index()] = (p == null || !p.human);
        }
    }

    // ==================================================================
    // 确认下一局（规则 31 / 33b）
    // ==================================================================

    public void confirm(int playerId) {
        Seat seat = seatOf(playerId);
        if (seat == null || confirmed[seat.index()]) {
            return;
        }
        confirmed[seat.index()] = true;
        version++;
    }

    public boolean allConfirmed() {
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p != null && p.human && !confirmed[s.index()]) {
                return false;
            }
        }
        return true;
    }

    /** 这个座位确认下一局了吗（D1 的确认按钮用）。 */
    public boolean isConfirmed(Seat seat) {
        return confirmed[seat.index()];
    }

    /**
     * 超时未确认 -> 视为离桌，补人机（规则 33b）。
     *
     * <p><b>SETTLING 和 WAITING 都要能用</b>：一次超时被判离桌之后，剩下的全是人机，
     * 桌子会短暂进入 {@code WAITING}；这时重新坐进来的人同样是"未确认"，也要能被 33b 兜住，
     * 否则那 20 秒筹备期会一直重试、永远开不了局（2026-12-01 实机踩到）。</p>
     */
    public void timeoutConfirm() {
        timeoutConfirm(null);
    }

    /**
     * 同上，但只处理 {@code eligible} 选中的座位（{@code null} = 不限）。
     *
     * <p><b>为什么要有这个过滤</b>：局中/局末从存档恢复（E1）时，座位已经回到
     * {@code Table}，人却还没登录。33b 的 30 秒确认超时如果按"所有未确认的真人"算，
     * 开服半分钟就会把还没进来的人全部踢掉，5 分钟的恢复宽限等于没有（README 里那条 ⚠️）。
     * 所以驱动层在 {@code SETTLING} 只交"在线且未确认"的人进来；
     * <b>没登录的人由驱动层的恢复宽限（{@code expireOffline}）收尾</b>。</p>
     */
    public void timeoutConfirm(java.util.function.Predicate<Seat> eligible) {
        if (phase != Phase.SETTLING && phase != Phase.WAITING) {
            return;
        }
        List<Seat> leaving = new ArrayList<>();
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p != null && p.human && !confirmed[s.index()]
                    && (eligible == null || eligible.test(s))) {
                leaving.add(s);
            }
        }
        for (Seat s : leaving) {
            Player p = seats[s.index()];
            note(p + " 超时未确认，视为离桌");
            kicked.add(p);
            seats[s.index()] = null;
            confirmed[s.index()] = true;
        }
        if (!leaving.isEmpty()) {
            version++;
        }
        if (humanCount() == 0 && phase != Phase.CLOSED) {
            phase = Phase.CLOSED;
            version++;
        }
    }

    /**
     * 取走自上次调用以来被踢下座位的玩家（36b 余额不足 / 33b 确认超时），并清空。
     *
     * <p>座位已经被换成人机或清空，钱只在这个 {@link Player} 对象里 —— 驱动方必须
     * 拿它去退款、清登记表、发提示。</p>
     */
    public List<Player> takeKicked() {
        List<Player> out = new ArrayList<>(kicked);
        kicked.clear();
        return out;
    }

    // ==================================================================
    // 查询
    // ==================================================================

    public Mode mode() {
        return mode;
    }

    public Phase phase() {
        return phase;
    }

    public Seat dealer() {
        return dealer;
    }

    public GameState game() {
        return game;
    }

    /** 不变量 / 监听器出过的第一个问题；没出过为 null（A10 的观测口）。 */
    public String checkFailure() {
        return checkFailure;
    }

    public int handNumber() {
        return handNumber;
    }

    /** 第一颗骰子（1–6）。 */
    public int dieA() {
        return dieA;
    }

    /** 第二颗骰子（1–6）。 */
    public int dieB() {
        return dieB;
    }

    public int diceSum() {
        return dieA + dieB;
    }

    /** 开牌墩所在座位（0=东）。 */
    public int wallStartSeat() {
        return wallStartSeat;
    }

    /** 开牌墩：从该面墙右端数第几墩（0 起）。 */
    public int wallStartStack() {
        return wallStartStack;
    }

    /** 状态版本号，每次变化 +1。给"要不要重发视图"当键。 */
    public int version() {
        return version;
    }

    // ------------------------------------------------------------------
    // 动画事件环（C1）
    // ------------------------------------------------------------------

    /** 最后一个事件的序号。<b>跨局不清零</b> —— 客户端靠它判断"漏了几条"。 */
    public long animSeq() {
        return animSeq;
    }

    /** 最近 {@code max} 条事件（旧 → 新）。没有就是空表。 */
    public java.util.List<GameEvent> recentEvents(int max) {
        if (animRing.isEmpty() || max <= 0) {
            return java.util.List.of();
        }
        int skip = Math.max(0, animRing.size() - max);
        java.util.List<GameEvent> out = new java.util.ArrayList<>(Math.min(max, animRing.size()));
        int i = 0;
        for (GameEvent e : animRing) {
            if (i++ < skip) {
                continue;
            }
            out.add(e);
        }
        return out;
    }

    /**
     * 收一条事件。
     *
     * <p>{@code PASS} 不进环：它没有位移，只会把"漏了几条"的账算乱（客户端按 seq 差值判断漏包，
     * 而 PASS 是"什么都没发生"）。{@code HAND_START} 进环，用来给客户端一个"这一局从这里开始"的锚点。</p>
     */
    private void onAnimEvent(GameEvent e) {
        if (e == null || e.type == GameEvent.Type.PASS) {
            return;
        }
        animSeq++;
        animRing.addLast(e);
        while (animRing.size() > ANIM_RING) {
            animRing.removeFirst();
        }
    }

    // ------------------------------------------------------------------
    // 超时查询面（A3 / B1.6）
    // ------------------------------------------------------------------

    /** 现在在等谁、等什么。 */
    public enum Waiting {
        /** 没在等真人（人机回合 / 局间 / 已结束）。 */
        NONE,
        /** 等真人响应别人的弃牌（规则 19：超时视为「过」）。 */
        RESPONSE,
        /** 等真人自己出牌（规则 19b：超时判离桌）。 */
        SELF_DISCARD
    }

    /**
     * 现在是不是在等某个真人。
     *
     * <p>逻辑层不持有时钟 —— 多久算超时由驱动方决定（{@code ServerTables} 里是 12 / 40 秒），
     * 这里只回答"等的是谁、等的是什么"，以及判决方法。</p>
     */
    public Waiting waitingFor() {
        if (phase != Phase.RUNNING || game == null) {
            return Waiting.NONE;
        }
        Seat actor = game.actor();
        if (actor == null) {
            return Waiting.NONE;
        }
        Player p = seats[actor.index()];
        if (p == null || !p.human || demoMode) {
            return Waiting.NONE;
        }
        return game.phase() == GameState.Phase.RESPONSE ? Waiting.RESPONSE : Waiting.SELF_DISCARD;
    }

    /** 在等哪个座位（没有就 null）。 */
    public Seat waitingSeat() {
        return waitingFor() == Waiting.NONE ? null : game.actor();
    }

    /** 响应窗口超时：视为「过」，并继续往下走（规则 19）。 */
    public boolean timeoutResponse() {
        if (waitingFor() != Waiting.RESPONSE) {
            return false;
        }
        Seat actor = game.actor();
        note(seats[actor.index()] + " 响应超时，视为过");
        game.pass(actor);
        version++;
        if (game.phase() == GameState.Phase.ENDED) {
            afterHand();
        }
        return true;
    }

    /** 出牌超时：判离桌（规则 19b → 33c：本局作废、补人机、整桌转只记分）。 */
    public boolean timeoutDiscard() {
        if (waitingFor() != Waiting.SELF_DISCARD) {
            return false;
        }
        Seat actor = game.actor();
        Player p = seats[actor.index()];
        note(p + " 出牌超时，判离桌（规则 19b）");
        leaveSeat(actor);
        return true;
    }

    /**
     * 打开演示模式：没有真人时塞一个占位玩家，四家都交给人机推。
     *
     * <p><b>B1.1 的临时驱动</b>——这一版还没有入座（B1.4），但牌桌要能自己跑起来给客户端看。
     * B1.4 接上右键入座之后，这个方法连同 {@link #DEMO_PLAYER_ID} 一起删。</p>
     */
    public void enableDemo() {
        demoMode = true;
        if (humanCount() == 0) {
            seats[Seat.EAST.index()] = new Player(DEMO_PLAYER_ID, "练习者", true, 100);
        }
        version++;
    }

    public boolean isDemoMode() {
        return demoMode;
    }

    /**
     * 收掉演示局：第一个真人坐下时调用（B1.4）。
     *
     * <p>演示模式是"还没有入座功能"时让桌子自己跑起来的临时办法。真人来了之后：
     * 中止演示局、清掉占位玩家、解锁只记分 —— 桌子回到"刚放下来"的状态，
     * 接下来是 1 真人 + 3 人机的记分桌（凑满 4 真人且都有钱才会变真钱桌）。</p>
     */
    public void endDemo() {
        if (!demoMode) {
            return;
        }
        demoMode = false;
        if (game != null && phase == Phase.RUNNING) {
            game.abort();
        }
        Player placeholder = seats[Seat.EAST.index()];
        if (placeholder != null && placeholder.id == DEMO_PLAYER_ID) {
            seats[Seat.EAST.index()] = null;
        }
        scoreLocked = false;
        checkFailure = null;
        // 演示局不算"上一局"：真人没打过这局，不该被要求点确认（规则 31）。
        // 所以局号和庄家一起退回"刚放下来"的状态 —— 否则真人桌会从"演示的第 N 局"接着数，
        // 而且 handNumber > 0 会让第一局卡在"还有真人没确认"上。
        handNumber = 0;
        dealer = Seat.EAST;
        for (int i = 0; i < 4; i++) {
            confirmed[i] = true;
        }
        if (phase == Phase.RUNNING || phase == Phase.SETTLING) {
            phase = Phase.WAITING;
        }
        version++;
        note("真人入座，演示局收掉");
    }

    public TierController tier() {
        return tier;
    }

    public boolean isScoreLocked() {
        return scoreLocked;
    }

    /** 本局是否真的收了钱。 */
    public boolean isMoneyHand() {
        return game != null && game.ledger() != null;
    }

    public List<String> log() {
        return Collections.unmodifiableList(log);
    }

    // ==================================================================
    // 存档 / 恢复（E1）
    // ==================================================================

    /** 一个座位在存档里的样子。人机的 {@code uuid} 为 null。 */
    public record SeatSnapshot(int id, java.util.UUID uuid, String name, boolean human,
                               int wallet, int score, boolean confirmed) {
    }

    /**
     * 一张桌子的可存档快照。
     *
     * <p><b>只存"桌子层"，不存牌局本身</b>：座位、模式、庄家、局号、骰子、确认状态。
     * 局中保存时 {@code wallet} 还是本局开始前的数（{@link #afterHand()} 才会把账本写回），
     * 所以 {@link #restore(Snapshot)} 把 {@code RUNNING} 当成"本局作废"落到 {@code SETTLING} ——
     * 与规则 29b / 33c 的口径一致：账本丢弃、押注全额退回，钱不会多也不会少。</p>
     *
     * <p>这样做的代价是"局中重启 = 本局作废"，收益是不用给 {@code GameState} 写一套
     * 序列化、也不会恢复出半局不一致的牌。真要做到"局中续打"，正确做法是用 A1 的
     * {@code Action} 记录 + seed 重放，而不是快照牌状态。</p>
     *
     * @param phase 保存时的阶段；{@code RUNNING} 在恢复时会变成 {@code SETTLING}
     */
    public record Snapshot(long seed, int handNumber, Seat dealer, Mode mode, boolean scoreLocked,
                           Phase phase, int dieA, int dieB, int wallStartSeat, int wallStartStack,
                           SeatSnapshot[] seats) {
    }

    /** 现在这张桌子的快照（纯数据，序列化交给 {@code mc/server}）。 */
    public Snapshot snapshot() {
        SeatSnapshot[] out = new SeatSnapshot[4];
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p == null) {
                continue;
            }
            out[s.index()] = new SeatSnapshot(p.id, p.uuid, p.name, p.human,
                    p.wallet, p.score, confirmed[s.index()]);
        }
        return new Snapshot(seedBase, handNumber, dealer, mode, scoreLocked, phase,
                dieA, dieB, wallStartSeat, wallStartStack, out);
    }

    /**
     * 从快照恢复一张桌子。
     *
     * <p>恢复出来的桌子**没有正在进行的牌局**：保存时若在局中，本局按作废处理
     * （{@code SETTLING}，庄家不变 —— 流局/中止连庄，规则 30b），下一局从局间窗口重新开。</p>
     *
     * <p>不恢复的东西：日志、演示模式（开发用）、机器人对象（下一局 {@code prepareSeats} 重建）、
     * 驱动层的计时（由 {@code TableDriver} 从"现在"重新数）。</p>
     */
    public static Table restore(Snapshot s) {
        Table t = new Table(s.seed());
        t.handNumber = Math.max(0, s.handNumber());
        t.dealer = s.dealer() == null ? Seat.EAST : s.dealer();
        t.mode = s.mode() == null ? Mode.SCORE : s.mode();
        t.scoreLocked = s.scoreLocked();
        t.dieA = clamp(s.dieA(), 1, 6);
        t.dieB = clamp(s.dieB(), 1, 6);
        t.wallStartSeat = Math.floorMod(s.wallStartSeat(), 4);
        t.wallStartStack = clamp(s.wallStartStack(), 0, WALL_STACKS_PER_SIDE - 1);
        t.phase = s.phase() == null ? Phase.WAITING
                : (s.phase() == Phase.RUNNING ? Phase.SETTLING : s.phase());

        SeatSnapshot[] ss = s.seats() == null ? new SeatSnapshot[4] : s.seats();
        for (Seat seat : Seat.values()) {
            SeatSnapshot p = seat.index() < ss.length ? ss[seat.index()] : null;
            if (p == null) {
                t.confirmed[seat.index()] = false;
                continue;
            }
            Player player = new Player(p.id(), p.uuid(), p.name() == null ? "?" : p.name(),
                    p.human(), Math.max(0, p.wallet()));
            player.score = p.score();
            t.seats[seat.index()] = player;
            t.confirmed[seat.index()] = p.confirmed();
        }
        t.version++;
        t.note("从存档恢复：第 " + t.handNumber + " 局之后，" + t.phase + "，庄家 " + t.dealer);
        return t;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public String lastLog() {
        return log.isEmpty() ? "" : log.get(log.size() - 1);
    }

    private void note(String s) {
        log.add(s);
        if (log.size() > 200) {
            log.remove(0);
        }
    }
}
