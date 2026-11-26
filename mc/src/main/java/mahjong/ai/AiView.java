package mahjong.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import mahjong.core.Hand;
import mahjong.core.Meld;
import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.GameState.Option;
import mahjong.game.GameState.Phase;

/**
 * AI 能看到的全部信息（规则 45：不能偷看他人手牌）。
 *
 * <p>这个是**唯一的入口**：{@link MahjongAI} 只接收 AiView，拿不到 {@link GameState}，
 * 所以结构上就不可能出现"偷看"。</p>
 *
 * <p>可见范围：自己的手牌、牌河、所有已露出的副露、牌墙剩余张数。
 * <b>暗杠对别人不可见</b>（{@link MeldView#tileKind} 为 -1），与规则 66"暗杠不算露牌"一致。</p>
 */
public final class AiView {

    /** 别人能看到的副露。 */
    public static final class MeldView {
        public final Meld.Type type;
        /** 牌面；-1 表示不可见（暗杠）。 */
        public final int tileKind;
        public final Seat from;

        MeldView(Meld.Type type, int tileKind, Seat from) {
            this.type = type;
            this.tileKind = tileKind;
            this.from = from;
        }

        public boolean isKong() {
            return type != Meld.Type.PONG;
        }

        public int tileCount() {
            return isKong() ? 4 : 3;
        }

        @Override
        public String toString() {
            return type + (tileKind < 0 ? "(暗)" : Tile.name(tileKind));
        }
    }

    private final Seat self;
    private final Hand hand;
    private final int wallRemaining;
    private final List<List<Integer>> rivers = new ArrayList<>();
    private final List<List<MeldView>> melds = new ArrayList<>();
    private final List<Option> options = new ArrayList<>();
    private final Phase phase;
    private final int lastDiscardKind;
    private final Seat lastDiscardSeat;
    private final Seat dealer;
    private final int[] visible;

    private AiView(GameState g, Seat self) {
        this.self = self;
        this.hand = g.hand(self).copy();
        this.wallRemaining = g.wall().remaining();
        this.phase = g.phase();
        this.lastDiscardKind = g.lastDiscardKind();
        this.lastDiscardSeat = g.lastDiscardSeat();
        this.dealer = g.dealer();
        this.visible = new int[Tile.KIND_COUNT];

        for (Seat s : Seat.values()) {
            List<Integer> river = new ArrayList<>(g.river(s));
            rivers.add(Collections.unmodifiableList(river));
            for (int k : river) {
                visible[k]++;
            }
            List<MeldView> list = new ArrayList<>();
            for (Meld m : g.hand(s).melds()) {
                boolean own = (s == self);
                boolean revealed = m.isRevealedToOthers() || own;
                MeldView mv = new MeldView(m.type(), revealed ? m.tileKind() : -1, m.from());
                list.add(mv);
                if (revealed) {
                    visible[m.tileKind()] += m.tileCount();
                }
            }
            melds.add(Collections.unmodifiableList(list));
        }

        if (g.actor() == self) {
            this.options.addAll(g.options());
        }
    }

    /** 构造 AI 视角。 */
    public static AiView of(GameState game, Seat self) {
        return new AiView(game, self);
    }

    public Seat self() {
        return self;
    }

    /** 自己手牌的副本（改它不会影响牌局）。 */
    public Hand hand() {
        return hand.copy();
    }

    public int wallRemaining() {
        return wallRemaining;
    }

    public Phase phase() {
        return phase;
    }

    public Seat dealer() {
        return dealer;
    }

    public int lastDiscardKind() {
        return lastDiscardKind;
    }

    public Seat lastDiscardSeat() {
        return lastDiscardSeat;
    }

    public List<Integer> river(Seat seat) {
        return rivers.get(seat.index());
    }

    public List<MeldView> melds(Seat seat) {
        return melds.get(seat.index());
    }

    /** 当前可选动作（不是自己回合时为空）。 */
    public List<Option> options() {
        return Collections.unmodifiableList(options);
    }

    /**
     * 别人可见的牌数统计（含牌河 + 已露出的副露），不含自己手牌。
     * 用于算有效牌剩余张数（规则 §5.11）。
     */
    public int[] visibleTiles() {
        return visible.clone();
    }

    /** 公开信息里某种牌还剩几张（不含自己手牌）。 */
    public int visibleCount(int kind) {
        return visible[kind];
    }

    @Override
    public String toString() {
        return "AiView{" + self + " " + hand + " wall=" + wallRemaining + "}";
    }
}
