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
        public final int id;
        public final String name;
        public final boolean human;
        /** 真实钻石余额（只在 MONEY 模式变动）。 */
        public int wallet;
        /** 人机模式的累计分（只增不减，规则 43）。 */
        public int score;

        public Player(int id, String name, boolean human, int wallet) {
            this.id = id;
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

    private final Player[] seats = new Player[4];
    private final MahjongAI[] bots = new MahjongAI[4];
    private final boolean[] confirmed = new boolean[4];
    private final TierController tier = new TierController(false);
    private final List<String> log = new ArrayList<>();
    private final Random random;
    private final long seedBase;

    private Mode mode = Mode.SCORE;
    /** 一旦转成只记分，就再也不回真钱（Q18=B）。 */
    private boolean scoreLocked;
    /** 累计的不变量 / 监听器问题，散桌（{@link #reset()}）时清空（A10 的观测口）。 */
    private String checkFailure;
    private Phase phase = Phase.WAITING;
    private Seat dealer = Seat.EAST;      // 规则 27：首局东侧座位做庄
    private GameState game;
    private int handNumber;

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
        if (current != null && current.human) {
            throw new IllegalStateException(seat + " 已有人");
        }
        seats[seat.index()] = player;
        // 只把「已关闭」的桌子重新打开。不要无条件打回 WAITING ——
        // 那会让 SETTLING（等全员确认）被一个入座动作跳过（A4，违反规则 31）。
        if (phase == Phase.CLOSED) {
            phase = Phase.WAITING;
        }
        note(player + " 入座 " + seat);
    }

    /** 离桌（规则 33c / 33b）。局中离桌会让本局作废。 */
    public void leave(int playerId) {
        Seat seat = seatOf(playerId);
        if (seat == null) {
            return;
        }
        Player p = seats[seat.index()];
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

        game = new GameState(dealer, seedBase + handNumber * 7919L, mode == Mode.MONEY);
        // 生产驱动：不变量被破坏时把本局作废，而不是把异常抛到服务器主线程上（A10）。
        // 测试仍可直接调 game.debugCheck() 当场红。
        game.setFailFast(false);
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
        note("第 " + handNumber + " 局开始，庄家 " + dealer + "，模式 " + mode);
        pump();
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
        note("散桌（重置）：模式 = " + mode + "，庄家回到 " + dealer);
    }

    private Player makeBot(Seat seat) {
        return new Player(-1 - seat.index(), "人机" + seat.label(), false, 0);
    }

    // ==================================================================
    // 推进
    // ==================================================================

    /** 一直跑 AI，直到需要真人动作或本局结束。 */
    public void pump() {
        while (phase == Phase.RUNNING) {
            if (game == null) {
                break;
            }
            Seat actor = game.actor();
            if (actor == null) {
                break;
            }
            Player p = seats[actor.index()];
            if (p != null && p.human) {
                break;
            }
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
            if (game.phase() == GameState.Phase.ENDED) {
                afterHand();
            }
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
        if (game.phase() == GameState.Phase.ENDED) {
            afterHand();
        } else {
            pump();
        }
    }

    private void afterHand() {
        phase = Phase.SETTLING;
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
        if (seat == null) {
            return;
        }
        confirmed[seat.index()] = true;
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

    /** 超时未确认 -> 视为离桌，补人机（规则 33b）。 */
    public void timeoutConfirm() {
        if (phase != Phase.SETTLING) {
            return;
        }
        List<Seat> leaving = new ArrayList<>();
        for (Seat s : Seat.values()) {
            Player p = seats[s.index()];
            if (p != null && p.human && !confirmed[s.index()]) {
                leaving.add(s);
            }
        }
        for (Seat s : leaving) {
            note(seats[s.index()] + " 超时未确认，视为离桌");
            seats[s.index()] = null;
            confirmed[s.index()] = true;
        }
        if (humanCount() == 0) {
            phase = Phase.CLOSED;
        }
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
