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
 */
public final class GameState {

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

    // ---- 固定配置 ----
    private final Seat dealer;
    private final Wall wall;
    private final boolean moneyMode;
    private final Ledger ledger;

    // ---- 动态状态 ----
    private final Hand[] hands = new Hand[4];
    private final List<List<Integer>> rivers = new ArrayList<>();
    private final int[] score = new int[4];            // 人机模式：只增不减的分数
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
        this(dealer, new Wall(seed), moneyMode);
    }

    /** 测试专用：使用指定牌墙。 */
    public GameState(Seat dealer, Wall wall, boolean moneyMode) {
        this.dealer = dealer;
        this.wall = wall;
        this.moneyMode = moneyMode;
        this.ledger = moneyMode ? new Ledger() : null;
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
        debugCheck();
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
            respond(seat, type);
            return;
        }
        if (seat != turn) {
            throw new IllegalStateException("还没轮到 " + seat + "，当前是 " + turn);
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
        debugCheck();
    }

    /** 响应窗口：过。 */
    public void pass(Seat seat) {
        act(seat, ActionType.PASS, -1);
    }

    private void respond(Seat seat, ActionType type) {
        Candidate c = pending.get(pendingIndex);
        if (seat != c.seat) {
            throw new IllegalStateException("现在该 " + c.seat + " 响应，不是 " + seat);
        }
        if (type == ActionType.PASS) {
            pendingIndex++;
            if (pendingIndex >= pending.size()) {
                pending.clear();
                pendingIndex = 0;
                nextTurn();
            }
            return;
        }
        if (type != c.type) {
            throw new IllegalStateException("当前只能响应 " + c.type);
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
        debugCheck();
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
        h.remove(kind);
        h.remove(kind);
        h.addMeld(Meld.pong(kind, lastDiscardSeat));
        takeDiscardTileFromRiver();

        turn = seat;
        mustDiscardOnly = true;
        drawWasKong = false;
        drawWasFirstNormal = false;
        atDeal = false;
        phase = Phase.SELF_ACTION;
    }

    private void doKongExposed(Seat seat, int kind) {
        Hand h = hands[seat.index()];
        h.remove(kind);
        h.remove(kind);
        h.remove(kind);
        h.addMeld(Meld.kongExposed(kind, lastDiscardSeat));
        takeDiscardTileFromRiver();

        if (moneyMode) {
            ledger.charge(lastDiscardSeat, seat, 4, "明杠");
        }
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
        }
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

        if (moneyMode && payer != null) {
            ledger.charge(payer, seat, 4, "补杠");
        }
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
    }

    private void endDraw() {
        phase = Phase.ENDED;
        endReason = EndReason.DRAW;
        if (moneyMode) {
            ledger.voidHand();
        }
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
    }

    private void takeDiscardTileFromRiver() {
        List<Integer> river = rivers.get(lastDiscardSeat.index());
        if (river.isEmpty()) {
            throw new IllegalStateException("牌河里没有可拿的牌");
        }
        river.remove(river.size() - 1);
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
