package mahjong.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import mahjong.core.Hand;
import mahjong.core.Ledger;
import mahjong.core.Meld;
import mahjong.core.Scorer;
import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.core.Wall;
import mahjong.core.WinChecker;

/**
 * 单局状态机。
 *
 * <p>流程（规则 4/5/6 章）：</p>
 * <pre>
 * 发牌（庄 14 / 闲 13）
 *   → 庄家打牌（不摸牌）
 *   → 响应窗口（胡 → 明杠 → 碰，层内按座次、过则顺延）
 *   → 下家摸牌 → 自己回合（打牌 / 暗杠 / 补杠 / 自摸）
 *   → 杠：墙尾补 1 张 → 继续自己回合
 *   → 和牌 / 流局
 * </pre>
 *
 * <p>本类只管"一局"；多局轮庄、模式切换在更外层。</p>
 *
 * <p><b>可观测性</b>：每个动作都会记一条 {@link Action}（回放用），并派发一个 {@link GameEvent}
 * （动画 / 网络用）。两者都在状态改完之后产生，顺序与 {@link #act} 的调用顺序一致。</p>
 */
public final class GameState {

    /** 用现成 {@link Wall} 构造时的 seed 占位：这一局没有种子，不能重放。 */
    public static final long NO_SEED = Long.MIN_VALUE;

    /** 阶段。 */
    public enum Phase {
        /** 轮到某人自己出牌（可打牌/杠/自摸）。 */
        SELF_ACTION,
        /** 别人打出一张牌后的响应窗口。 */
        RESPONSE,
        /** 本局结束。 */
        ENDED
    }

    /** 结束原因。 */
    public enum EndReason { NONE, WIN, DRAW, ABORTED }

    /** 动作类型。 */
    public enum ActionType {
        DISCARD, WIN, PONG, KONG_EXPOSED, KONG_CONCEALED, KONG_ADDED, PASS
    }

    /** 一个可选动作。 */
    public static final class Option {
        public final ActionType type;
        public final int kind;

        public Option(ActionType type, int kind) {
            this.type = type;
            this.kind = kind;
        }

        @Override
        public String toString() {
            return kind < 0 ? type.toString() : type + ":" + Tile.name(kind);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Option)) {
                return false;
            }
            Option x = (Option) o;
            return x.type == type && x.kind == kind;
        }

        @Override
        public int hashCode() {
            return type.ordinal() * 31 + kind;
        }
    }

    private static final class Candidate {
        final Seat seat;
        final ActionType type;

        Candidate(Seat seat, ActionType type) {
            this.seat = seat;
            this.type = type;
        }
    }

    /**
     * 计分模式下一次杠的分值（2026-12-08 起，规则 42 修订 / Q24）。
     *
     * <p>与真钱杠款同额：明杠、补杠各 4；暗杠 3 家各 4，所以合计 12。
     * 但计分模式没有账本，杠成立时**立即**计入本局得分，流局 / 中止也不退回
     * （规则 43「总分只增不减」）。真钱模式仍然只记进账本、和牌时兑现、流局作废。</p>
     */
    private static final int KONG_SCORE = 4;

    // ---- 固定配置 ----
    private final Seat dealer;
    private final Wall wall;
    private final boolean moneyMode;
    private final Ledger ledger;
    /** 牌墙种子；{@link #NO_SEED} = 用现成牌墙构造，不能重放。 */
    private final long seed;

    // ---- 动作记录 / 事件（A1 / A2）----
    private final List<Action> actions = new ArrayList<>();
    private GameListener listener = GameListener.NONE;
    /**
     * 不变量被破坏时是否直接抛异常。
     *
     * <p>测试保持 {@code true}（有问题当场红）；服务端 / 客户端驱动设成 {@code false} ——
     * 一条断言不该崩服务器主线程（A10），而是把这一局作废。</p>
     */
    private boolean failFast = true;
    /** 出过的第一个问题（不变量或监听器），没出过为 null。 */
    private String checkFailure;

    // ---- 动态状态 ----
    private final Hand[] hands = new Hand[4];
    private final List<List<Integer>> rivers = new ArrayList<>();
    private final int[] score = new int[4];            // 人机模式：只增不减的分数（含杠分）
    private final boolean[] everDrawnNormal = new boolean[4];

    private Phase phase = Phase.SELF_ACTION;
    private EndReason endReason = EndReason.NONE;
    private Seat turn;

    private int lastDiscardKind = -1;
    private Seat lastDiscardSeat;
    private int lastDrawnKind = -1;

    private boolean atDeal;              // 庄家起手 14 张，天胡判定用
    private boolean drawWasKong;         // 这张是杠后补的牌
    private boolean drawWasFirstNormal;  // 这是本人的第一次正常摸牌（地胡）
    private boolean mustDiscardOnly;     // 碰之后只能打牌

    private final List<Candidate> pending = new ArrayList<>();
    private int pendingIndex;

    private Seat winner;
    private int winTile = -1;
    private Seat winFrom;
    private Scorer.Result winResult;
    private Ledger.Settlement settlement;

    public GameState(Seat dealer, long seed, boolean moneyMode) {
        this(dealer, new Wall(seed), moneyMode, seed);
    }

    /** 测试专用：使用指定牌墙（没有 seed，因此不能重放）。 */
    public GameState(Seat dealer, Wall wall, boolean moneyMode) {
        this(dealer, wall, moneyMode, NO_SEED);
    }

    private GameState(Seat dealer, Wall wall, boolean moneyMode, long seed) {
        this.dealer = dealer;
        this.wall = wall;
        this.moneyMode = moneyMode;
        this.ledger = moneyMode ? new Ledger() : null;
        this.seed = seed;
        for (int i = 0; i < 4; i++) {
            hands[i] = new Hand();
            rivers.add(new ArrayList<>());
        }
    }

    // ------------------------------------------------------------------
    // 开局
    // ------------------------------------------------------------------

    /** 入座押注（真人模式）。必须在 start() 前调用。 */
    public void seatIn(Seat seat, int stake) {
        if (!moneyMode) {
            throw new IllegalStateException("人机模式不收押注");
        }
        ledger.seatIn(seat, stake);
    }

    public void setBalance(Seat seat, int value) {
        if (moneyMode) {
            ledger.setBalance(seat, value);
        }
    }

    public Ledger ledger() {
        return ledger;
    }

    /** 牌墙种子；{@link #NO_SEED} 表示这一局用现成牌墙构造，不能重放。 */
    public long seed() {
        return seed;
    }

    public boolean hasSeed() {
        return seed != NO_SEED;
    }

    /**
     * 本局到目前为止的动作序列（按发生顺序）。
     *
     * <p>拿去重放即可复现整局：新开一个 {@code GameState(dealer, seed, moneyMode)}、
     * {@code start()}，然后逐条 {@code act(a.seat, a.type, a.kind)}。</p>
     */
    public List<Action> actions() {
        return Collections.unmodifiableList(actions);
    }

    /** 订阅事件流；传 null 等于取消订阅。 */
    public void setListener(GameListener l) {
        this.listener = l == null ? GameListener.NONE : l;
    }

    /**
     * 不变量被破坏时是否抛异常（默认 {@code true}）。
     *
     * <p>服务端 / 客户端驱动请设 {@code false}：不抛，而是把这一局标成中止并记进
     * {@link #checkFailure()}。测试保持默认值，才能"有问题当场红"。</p>
     */
    public void setFailFast(boolean value) {
        this.failFast = value;
    }

    /** 出过的第一个问题（不变量或监听器）；没出过为 null。 */
    public String checkFailure() {
        return checkFailure;
    }

    /**
     * 发牌并进入庄家的第一个回合。
     *
     * <p>按 §13 · 51 的真实打法：<b>庄家起、每人 2 墩（4 张）× 3 圈</b>，然后庄家跳牌再拿
     * 2 张、其余三家各 1 张 —— 庄 14、闲 13。牌墙序列是从开牌墩起的环序，所以这里只管
     * 顺序消费；"开牌墩在墙上哪一墩"是骰子定的，属于渲染层（Layout / DealPlan）的事。</p>
     *
     * <p>注意：这套顺序必须和 {@code DealPlan} 的 {@code i → 座位/格位} 映射逐张一致，
     * 否则动画里飞出去的牌和手里实际的牌是两回事。</p>
     */
    public void start() {
        // 3 圈 × 4 家 × 2 墩（4 张）
        for (int round = 0; round < 3; round++) {
            for (int d = 0; d < 4; d++) {
                Hand h = hands[(dealer.index() + d) & 3];
                for (int j = 0; j < 4; j++) {
                    h.add(wall.drawHead());
                }
            }
        }
        // 跳牌：庄家 2 张（上层），其余各 1 张。
        // 庄家第 14 张必须记进 lastDrawnKind：天胡时它就是和牌张（否则是 -1）
        hands[dealer.index()].add(wall.drawHead());
        lastDrawnKind = wall.drawHead();
        hands[dealer.index()].add(lastDrawnKind);
        for (int d = 1; d <= 3; d++) {
            hands[(dealer.index() + d) & 3].add(wall.drawHead());
        }

        turn = dealer;
        atDeal = true;
        phase = Phase.SELF_ACTION;
        fire(GameEvent.handStart(dealer, wall.remaining()));
        checkAfterAction();
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    public Phase phase() {
        return phase;
    }

    public EndReason endReason() {
        return endReason;
    }

    public Seat dealer() {
        return dealer;
    }

    public Seat turn() {
        return turn;
    }

    public Wall wall() {
        return wall;
    }

    public Hand hand(Seat seat) {
        return hands[seat.index()];
    }

    public List<Integer> river(Seat seat) {
        return Collections.unmodifiableList(rivers.get(seat.index()));
    }

    public int lastDiscardKind() {
        return lastDiscardKind;
    }

    /**
     * 本回合摸到的那张（杠补的也算）。
     *
     * <p>给"手牌显示顺序"用：B1.3 的 per-player 包把这张放到最后，
     * 渲染层才会把真正摸到的那张隔开摆（以前隔开的永远是 kind 最大那张）。</p>
     */
    public int lastDrawnKind() {
        return lastDrawnKind;
    }

    public int drawnFor(Seat seat) {
        if (phase == Phase.ENDED) return seat == winner ? winTile : -1;
        return phase == Phase.SELF_ACTION && turn == seat && !mustDiscardOnly ? lastDrawnKind : -1;
    }

    public Seat lastDiscardSeat() {
        return lastDiscardSeat;
    }

    public Seat winner() {
        return winner;
    }

    public int winTile() {
        return winTile;
    }

    public Seat winFrom() {
        return winFrom;
    }

    public Scorer.Result winResult() {
        return winResult;
    }

    public Ledger.Settlement settlement() {
        return settlement;
    }

    public int score(Seat seat) {
        return score[seat.index()];
    }

    /** 当前该由谁动作；已结束返回 null。 */
    public Seat actor() {
        if (phase == Phase.ENDED) {
            return null;
        }
        if (phase == Phase.RESPONSE) {
            return pending.get(pendingIndex).seat;
        }
        return turn;
    }

    /** 当前可执行的动作列表。 */
    public List<Option> options() {
        List<Option> out = new ArrayList<>();
        if (phase == Phase.ENDED) {
            return out;
        }
        if (phase == Phase.RESPONSE) {
            Candidate c = pending.get(pendingIndex);
            out.add(new Option(c.type, lastDiscardKind));
            out.add(new Option(ActionType.PASS, -1));
            return out;
        }
        Hand h = hands[turn.index()];
        if (!mustDiscardOnly && WinChecker.isWinning(h)) {
            out.add(new Option(ActionType.WIN, lastDrawnKind));
        }
        if (!mustDiscardOnly) {
            for (int k = 0; k < Tile.KIND_COUNT; k++) {
                if (h.canKongConcealed(k)) {
                    out.add(new Option(ActionType.KONG_CONCEALED, k));
                }
            }
            for (int k : h.addedKongCandidates()) {
                out.add(new Option(ActionType.KONG_ADDED, k));
            }
        }
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (h.count(k) > 0) {
                out.add(new Option(ActionType.DISCARD, k));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 动作
    // ------------------------------------------------------------------

    public void act(Seat seat, ActionType type, int kind) {
        if (phase == Phase.ENDED) {
            throw new IllegalStateException("本局已结束");
        }
        if (phase == Phase.RESPONSE) {
            respond(seat, type, kind);
            return;
        }
        if (seat != turn) {
            throw new IllegalStateException("还没轮到 " + seat + "，当前是 " + turn);
        }
        // 客户端给的 (type, kind) 是不可信的：越界、或者不在 options() 里，就在这里拒掉。
        // 以前没有这一道，doKongConcealed / doKongAdded 会"先删牌、后抛异常"，把一手牌删残，
        // 下一拍 debugCheck 发现总数不对就把本局作废 —— 一条畸形包等于一个"弃局"按钮。
        if (!allowsSelfAction(type, kind)) {
            throw new IllegalArgumentException("现在不能执行 " + type
                    + (kind >= 0 && kind < Tile.KIND_COUNT ? "：" + Tile.name(kind) : ""));
        }
        switch (type) {
            case DISCARD:
                doDiscard(seat, kind);
                break;
            case WIN:
                doWinSelfDraw(seat);
                break;
            case KONG_CONCEALED:
                doKongConcealed(seat, kind);
                break;
            case KONG_ADDED:
                doKongAdded(seat, kind);
                break;
            default:
                throw new IllegalArgumentException("自己回合不能执行 " + type);
        }
        checkAfterAction();
    }

    /**
     * 这个座位现在能不能做这个动作 —— 与 {@link #options()} **同一份语义**，但便宜得多。
     *
     * <p>两条必须同时成立：一是"规则允许"（有这张牌、听牌、能杠、没放弃过），二是"界面上
     * 会给你这个选项"。{@link #act} 在改任何状态之前先问这一句，非法动作就只抛异常、
     * 不留下半成品状态。</p>
     *
     * <p>注意 {@code WIN} 不校验 {@code kind}：自摸的牌面由服务端自己从
     * {@code lastDrawnKind} 取，命令层传的是 -1。</p>
     */
    public boolean allowsSelfAction(ActionType type, int kind) {
        if (type == null || phase != Phase.SELF_ACTION) {
            return false;
        }
        Hand h = hands[turn.index()];
        switch (type) {
            case DISCARD:
                return kind >= 0 && kind < Tile.KIND_COUNT && h.count(kind) > 0;
            case WIN:
                return !mustDiscardOnly && WinChecker.isWinning(h);
            case KONG_CONCEALED:
                return !mustDiscardOnly && kind >= 0 && kind < Tile.KIND_COUNT
                        && h.canKongConcealed(kind);
            case KONG_ADDED:
                return !mustDiscardOnly && kind >= 0 && kind < Tile.KIND_COUNT
                        && h.canKongAdded(kind);
            default:
                // PONG / KONG_EXPOSED / PASS 只在响应窗口里发生，走 respond()。
                return false;
        }
    }

    /** 响应窗口：过。 */
    public void pass(Seat seat) {
        act(seat, ActionType.PASS, -1);
    }

    private void respond(Seat seat, ActionType type, int kind) {
        Candidate c = pending.get(pendingIndex);
        if (seat != c.seat) {
            throw new IllegalStateException("现在该 " + c.seat + " 响应，不是 " + seat);
        }
        if (type == ActionType.PASS) {
            record(seat, ActionType.PASS, -1);
            fire(GameEvent.pass(seat, c.type, wall.remaining()));
            pendingIndex++;
            if (pendingIndex >= pending.size()) {
                pending.clear();
                pendingIndex = 0;
                nextTurn();
            }
            checkAfterAction();
            return;
        }
        if (type != c.type) {
            throw new IllegalStateException("当前只能响应 " + c.type);
        }
        // A6：响应窗口里只有打出来那一张可选，传进来的 kind 必须就是它。
        // 以前这里直接忽略 kind —— 传错也静默成功，动作记录会带错牌，回放就对不上。
        if (kind != lastDiscardKind) {
            throw new IllegalArgumentException("响应窗口的牌是 "
                    + (lastDiscardKind < 0 ? "无" : Tile.name(lastDiscardKind))
                    + "，传进来的是 " + (kind < 0 ? "无" : Tile.name(kind)));
        }
        pending.clear();
        pendingIndex = 0;
        switch (type) {
            case WIN:
                doWinOnDiscard(seat);
                break;
            case KONG_EXPOSED:
                doKongExposed(seat, lastDiscardKind);
                break;
            case PONG:
                doPong(seat, lastDiscardKind);
                break;
            default:
                throw new IllegalArgumentException("响应窗口不能执行 " + type);
        }
        checkAfterAction();
    }

    // ------------------------------------------------------------------
    // 具体动作
    // ------------------------------------------------------------------

    private void doDiscard(Seat seat, int kind) {
        Hand h = hands[seat.index()];
        // 规则 14：本回合能补杠却不补（打了别的牌）＝ 永久放弃。
        // 碰完"只能打牌"的那一次不算 —— 那一步本来就没给过补杠选项。
        if (!mustDiscardOnly) {
            for (int k : h.addedKongCandidates()) {
                h.declineAddedKong(k);
            }
        }
        h.remove(kind);
        rivers.get(seat.index()).add(kind);

        lastDiscardKind = kind;
        lastDiscardSeat = seat;
        atDeal = false;
        mustDiscardOnly = false;

        record(seat, ActionType.DISCARD, kind);
        fire(GameEvent.discard(seat, kind, wall.remaining()));
        buildResponseWindow();
    }

    private void buildResponseWindow() {
        pending.clear();
        pendingIndex = 0;
        int k = lastDiscardKind;
        // 第 1 层：胡（层内按座次，逐一询问；过则顺延）
        for (int d = 1; d <= 3; d++) {
            Seat s = Seat.after(lastDiscardSeat, d);
            if (WinChecker.isWinningWith(hands[s.index()], k)) {
                pending.add(new Candidate(s, ActionType.WIN));
            }
        }
        // 第 2 层：明杠
        for (int d = 1; d <= 3; d++) {
            Seat s = Seat.after(lastDiscardSeat, d);
            if (hands[s.index()].canKongExposed(k)) {
                pending.add(new Candidate(s, ActionType.KONG_EXPOSED));
            }
        }
        // 第 3 层：碰
        for (int d = 1; d <= 3; d++) {
            Seat s = Seat.after(lastDiscardSeat, d);
            if (hands[s.index()].canPong(k)) {
                pending.add(new Candidate(s, ActionType.PONG));
            }
        }
        if (pending.isEmpty()) {
            nextTurn();
        } else {
            phase = Phase.RESPONSE;
        }
    }

    private void doPong(Seat seat, int kind) {
        Hand h = hands[seat.index()];
        Seat from = lastDiscardSeat;
        h.remove(kind);
        h.remove(kind);
        h.addMeld(Meld.pong(kind, from));
        takeDiscardTileFromRiver();

        turn = seat;
        mustDiscardOnly = true;
        drawWasKong = false;
        drawWasFirstNormal = false;
        atDeal = false;
        phase = Phase.SELF_ACTION;

        record(seat, ActionType.PONG, kind);
        fire(GameEvent.meld(GameEvent.Type.PONG, seat, kind, from, wall.remaining()));
    }

    private void doKongExposed(Seat seat, int kind) {
        Hand h = hands[seat.index()];
        Seat from = lastDiscardSeat;
        h.remove(kind);
        h.remove(kind);
        h.remove(kind);
        h.addMeld(Meld.kongExposed(kind, from));
        takeDiscardTileFromRiver();

        if (moneyMode) {
            ledger.charge(from, seat, 4, "明杠");
        } else {
            score[seat.index()] += KONG_SCORE;
        }
        record(seat, ActionType.KONG_EXPOSED, kind);
        fire(GameEvent.meld(GameEvent.Type.KONG_EXPOSED, seat, kind, from, wall.remaining()));
        drawTailFor(seat);
    }

    private void doKongConcealed(Seat seat, int kind) {
        Hand h = hands[seat.index()];
        h.remove(kind);
        h.remove(kind);
        h.remove(kind);
        h.remove(kind);
        h.addMeld(Meld.kongConcealed(kind, seat));

        if (moneyMode) {
            for (Seat s : Seat.values()) {
                if (s != seat) {
                    ledger.charge(s, seat, 4, "暗杠");
                }
            }
        } else {
            score[seat.index()] += KONG_SCORE * 3;
        }
        record(seat, ActionType.KONG_CONCEALED, kind);
        fire(GameEvent.meld(GameEvent.Type.KONG_CONCEALED, seat, kind, null, wall.remaining()));
        drawTailFor(seat);
    }

    private void doKongAdded(Seat seat, int kind) {
        Hand h = hands[seat.index()];
        Seat payer = null;
        for (Meld m : h.melds()) {
            if (m.type() == Meld.Type.PONG && m.tileKind() == kind) {
                payer = m.from();
                break;
            }
        }
        h.remove(kind);
        h.upgradePongToKong(kind);

        if (moneyMode) {
            if (payer != null) {
                ledger.charge(payer, seat, 4, "补杠");
            }
        } else {
            score[seat.index()] += KONG_SCORE;
        }
        record(seat, ActionType.KONG_ADDED, kind);
        fire(GameEvent.meld(GameEvent.Type.KONG_ADDED, seat, kind, payer, wall.remaining()));
        drawTailFor(seat);
    }

    /** 杠后从牌尾补牌；牌墙已空则立即流局（规则 29d）。 */
    private void drawTailFor(Seat seat) {
        if (wall.isEmpty()) {
            endDraw();
            return;
        }
        int k = wall.drawTail();
        hands[seat.index()].add(k);
        lastDrawnKind = k;

        turn = seat;
        phase = Phase.SELF_ACTION;
        drawWasKong = true;
        drawWasFirstNormal = false;
        atDeal = false;
        mustDiscardOnly = false;

        fire(GameEvent.drawKong(seat, k, wall.remaining()));
    }

    private void nextTurn() {
        turn = turn.next();
        beginTurn();
    }

    private void beginTurn() {
        if (wall.isEmpty()) {
            endDraw();
            return;
        }
        int k = wall.drawHead();
        hands[turn.index()].add(k);
        lastDrawnKind = k;

        boolean firstNormal = !everDrawnNormal[turn.index()];
        everDrawnNormal[turn.index()] = true;

        phase = Phase.SELF_ACTION;
        drawWasKong = false;
        drawWasFirstNormal = firstNormal;
        atDeal = false;
        mustDiscardOnly = false;

        fire(GameEvent.draw(turn, k, wall.remaining()));
    }

    // ------------------------------------------------------------------
    // 结算
    // ------------------------------------------------------------------

    private void doWinSelfDraw(Seat seat) {
        boolean heavenly = atDeal;
        boolean earthly = drawWasFirstNormal && seat != dealer;
        Scorer.Context ctx = new Scorer.Context(true, drawWasKong, heavenly, earthly);
        finishWin(seat, hands[seat.index()], ctx, lastDrawnKind, null);
    }

    private void doWinOnDiscard(Seat seat) {
        Hand scoringHand = hands[seat.index()].copy();
        scoringHand.add(lastDiscardKind);
        Scorer.Context ctx = new Scorer.Context(false, false, false, false);
        // 点炮的那张被赢家拿走：牌河少一张、手里多一张（C3：和牌张要能在桌上看见）
        takeDiscardTileFromRiver();
        hands[seat.index()].add(lastDiscardKind);
        finishWin(seat, scoringHand, ctx, lastDiscardKind, lastDiscardSeat);
    }

    private void finishWin(Seat seat, Hand scoringHand, Scorer.Context ctx, int winTile, Seat from) {
        Scorer.Result r = Scorer.score(scoringHand, ctx);
        this.winner = seat;
        this.winTile = winTile;
        this.winFrom = from;
        this.winResult = r;

        if (moneyMode) {
            if (ctx.selfDraw) {
                for (Seat s : Seat.values()) {
                    if (s != seat) {
                        ledger.charge(s, seat, 4 * r.multiplier, "自摸");
                    }
                }
            } else {
                ledger.charge(from, seat, 4 * r.multiplier, "点炮");
            }
            this.settlement = ledger.commit();
        } else {
            int payers = ctx.selfDraw ? 3 : 1;
            score[seat.index()] += 4 * r.multiplier * payers;
        }

        phase = Phase.ENDED;
        endReason = EndReason.WIN;
        record(seat, ActionType.WIN, this.winTile);
        fire(GameEvent.win(seat, this.winTile, from, wall.remaining()));
    }

    private void endDraw() {
        phase = Phase.ENDED;
        endReason = EndReason.DRAW;
        if (moneyMode) {
            ledger.voidHand();
        }
        fire(GameEvent.drawGame(wall.remaining()));
    }

    /**
     * 外部原因中止本局（规则 33c：局中有人离桌）。
     * 结算效果与流局一致：账本丢弃、押注退回。
     */
    public void abort() {
        if (phase == Phase.ENDED) {
            return;
        }
        phase = Phase.ENDED;
        endReason = EndReason.ABORTED;
        if (moneyMode) {
            ledger.voidHand();
        }
        fire(GameEvent.abort(wall.remaining()));
    }

    private void takeDiscardTileFromRiver() {
        List<Integer> river = rivers.get(lastDiscardSeat.index());
        if (river.isEmpty()) {
            throw new IllegalStateException("牌河里没有可拿的牌");
        }
        river.remove(river.size() - 1);
    }

    // ------------------------------------------------------------------
    // 动作记录 / 事件派发（A1 / A2）
    // ------------------------------------------------------------------

    private void record(Seat seat, ActionType type, int kind) {
        actions.add(new Action(seat, type, kind));
    }

    private void fire(GameEvent event) {
        try {
            listener.onEvent(event);
        } catch (RuntimeException ex) {
            // 监听器（以后是网络/动画）出 bug 不该带走一局牌，记下来继续。
            // 注意：动作已经发生，事件丢了也只能丢，不能回滚。
            noteFailure("事件监听器抛异常：" + ex);
        }
    }

    private void noteFailure(String what) {
        if (checkFailure == null) {
            checkFailure = what;
        }
    }

    /**
     * 动作之后的全局自检。
     *
     * <p>{@link #failFast} 为真时照旧抛（测试要"当场红"）；为假时不抛，而是把这一局作废
     * —— 生产环境不能让一条断言崩掉服务器主线程（A10）。</p>
     */
    private void checkAfterAction() {
        try {
            debugCheck();
        } catch (RuntimeException ex) {
            noteFailure(ex.getMessage() == null ? ex.toString() : ex.getMessage());
            if (failFast) {
                throw ex;
            }
            if (phase != Phase.ENDED) {
                abort();
            }
        }
    }

    // ------------------------------------------------------------------
    // 自检
    // ------------------------------------------------------------------

    /** 校验全局不变量：牌总数 136、每家张数 13+杠 ~ 14+杠。 */
    public void debugCheck() {
        int total = wall.remaining();
        for (Seat s : Seat.values()) {
            Hand h = hands[s.index()];
            int tiles = h.concealedTiles();
            for (Meld m : h.melds()) {
                tiles += m.tileCount();
            }
            total += tiles;
            total += rivers.get(s.index()).size();
            int kong = h.kongCount();
            if (tiles < 13 + kong || tiles > 14 + kong) {
                throw new IllegalStateException("张数不变量被破坏：" + s + " 有 " + tiles
                        + " 张、" + kong + " 个杠");
            }
        }
        if (total != wall.initialSize()) {
            throw new IllegalStateException("牌总数应为 " + wall.initialSize() + "，实际 " + total);
        }
    }

    @Override
    public String toString() {
        return "GameState{" + phase + ", turn=" + turn + ", wall=" + wall.remaining()
                + (winner != null ? ", winner=" + winner : "") + "}";
    }
}
