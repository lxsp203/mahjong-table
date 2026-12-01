package mahjong.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import mahjong.core.Hand;
import mahjong.core.Meld;
import mahjong.core.Seat;
import mahjong.core.Shanten;
import mahjong.core.Tile;
import mahjong.core.WinChecker;
import mahjong.game.GameState;
import mahjong.game.GameState.ActionType;
import mahjong.game.GameState.Option;
import mahjong.game.GameState.Phase;

/**
 * 人机决策（规则 44–46）。
 *
 * <p>高档 = A1 档：向听数 -> 有效牌张数 -> 平手时优先打孤张。</p>
 *
 * <p>规则 45 由类型保证：本类只接收 {@link AiView}，拿不到牌局对象的引用。</p>
 */
public final class MahjongAI {

    /** 可调参数。 */
    public static final class Config {
        /** 过水阈值（规则 46 / §5.12 B 方案）：牌墙剩余 > 此值就等自摸。 */
        public int overpassWallThreshold = 24;
        /** 是否允许过水；关掉就变成"能胡就胡"。 */
        public boolean allowOverpass = true;

        public Config() {
        }

        public Config(int overpassWallThreshold, boolean allowOverpass) {
            this.overpassWallThreshold = overpassWallThreshold;
            this.allowOverpass = allowOverpass;
        }
    }

    private final Seat seat;
    private final Difficulty difficulty;
    private final Config config;
    private final Random random;

    public MahjongAI(Seat seat, Difficulty difficulty) {
        this(seat, difficulty, new Config(), new Random(0));
    }

    public MahjongAI(Seat seat, Difficulty difficulty, Config config, Random random) {
        this.seat = seat;
        this.difficulty = difficulty;
        this.config = config;
        this.random = random;
    }

    public Seat seat() {
        return seat;
    }

    public Difficulty difficulty() {
        return difficulty;
    }

    // ==================================================================
    // 主入口
    // ==================================================================

    public Option decide(AiView view) {
        List<Option> opts = view.options();
        if (opts.isEmpty()) {
            throw new IllegalStateException("不是自己的回合，没有可选动作：" + view);
        }

        // ---- 1. 能和就和（除非决定过水）----
        Option win = find(opts, ActionType.WIN);
        if (win != null) {
            if (view.phase() == Phase.SELF_ACTION) {
                return win;                      // 自摸必胡
            }
            if (!shouldOverpass(view)) {
                return win;                      // 点炮：牌墙不多了，赶紧胡
            }
            return pass();                       // 点炮：过水，等自摸
        }

        // ---- 2. 自己回合 ----
        if (view.phase() == Phase.SELF_ACTION) {
            Option kong = chooseSelfKong(opts, view);
            if (kong != null) {
                return kong;
            }
            return chooseDiscard(opts, view);
        }

        // ---- 3. 响应别人打出的牌 ----
        Option kongExposed = find(opts, ActionType.KONG_EXPOSED);
        if (kongExposed != null && acceptExposedKong(view, kongExposed.kind)) {
            return kongExposed;
        }
        Option pong = find(opts, ActionType.PONG);
        if (pong != null && acceptPong(view, pong.kind)) {
            return pong;
        }
        return pass();
    }

    // ==================================================================
    // 过水（规则 46）
    // ==================================================================

    private boolean shouldOverpass(AiView view) {
        if (difficulty == Difficulty.LOW || !config.allowOverpass) {
            return false;                        // 低档不会算过水
        }
        return view.wallRemaining() > config.overpassWallThreshold;
    }

    // ==================================================================
    // 打牌
    // ==================================================================

    private Option chooseDiscard(List<Option> opts, AiView view) {
        List<Integer> candidates = new ArrayList<>();
        for (Option o : opts) {
            if (o.type == ActionType.DISCARD) {
                candidates.add(o.kind);
            }
        }
        if (candidates.isEmpty()) {
            throw new IllegalStateException("没有可打的牌");
        }
        if (candidates.size() == 1) {
            return new Option(ActionType.DISCARD, candidates.get(0));
        }

        Hand hand = view.hand();
        if (difficulty == Difficulty.LOW) {
            return new Option(ActionType.DISCARD, pickWeakest(hand, candidates, view));
        }
        return new Option(ActionType.DISCARD, pickBestDiscard(hand, candidates, view));
    }

    /** 高档：向听数最小 -> 有效牌最多 -> 孤张优先。 */
    private int pickBestDiscard(Hand hand, List<Integer> candidates, AiView view) {
        int bestShanten = Integer.MAX_VALUE;
        List<Integer> tied = new ArrayList<>();

        for (int k : candidates) {
            Hand after = hand.copy();
            after.remove(k);
            int s = Shanten.of(after);
            if (s < bestShanten) {
                bestShanten = s;
                tied.clear();
                tied.add(k);
            } else if (s == bestShanten) {
                tied.add(k);
            }
        }

        // S7：平手里把"死听"的候选剔掉（等的牌已经全亮在桌上）。只在平手时才问 ——
        // isTenpai 要枚举 34 种牌，每手牌都问会拖慢 AI 一倍。
        if (bestShanten == 0 && tied.size() > 1) {
            int[] visible = view.visibleTiles();
            List<Integer> alive = new ArrayList<>(tied.size());
            for (int k : tied) {
                Hand after = hand.copy();
                after.remove(k);
                if (WinChecker.isTenpai(after, visible)) {
                    alive.add(k);
                }
            }
            if (!alive.isEmpty()) {
                tied = alive;                 // 全死听就保持原样：换哪张都一样等不到
            }
        }

        if (tied.size() == 1) {
            return tied.get(0);
        }

        // 平手：比有效牌张数（最多算 4 个候选，避免开销）
        int limit = Math.min(tied.size(), 4);
        int bestKind = tied.get(0);
        int bestUkeire = -1;
        int bestTieBreak = Integer.MAX_VALUE;

        for (int i = 0; i < limit; i++) {
            int k = tied.get(i);
            Hand after = hand.copy();
            after.remove(k);
            int ukeire = ukeire(after, bestShanten, view);
            int tieBreak = isolationScore(hand, k);
            if (ukeire > bestUkeire || (ukeire == bestUkeire && tieBreak < bestTieBreak)) {
                bestUkeire = ukeire;
                bestKind = k;
                bestTieBreak = tieBreak;
            }
        }
        return bestKind;
    }

    /** 有效牌：摸到它会降向听数的牌，还剩几张（4 - 已知）。 */
    private int ukeire(Hand hand, int currentShanten, AiView view) {
        int[] visible = view.visibleTiles();
        int total = 0;
        for (int t = 0; t < Tile.KIND_COUNT; t++) {
            int known = visible[t] + hand.count(t);
            if (known >= 4) {
                continue;
            }
            Hand after = hand.copy();
            after.add(t);
            if (Shanten.of(after) < currentShanten) {
                total += 4 - known;
            }
        }
        return total;
    }

    /**
     * 死听感知的向听数：**死听按一向听算**（S7）。
     *
     * <p>向听数只看自己手里那 13 张，所以"等的牌已经四张全亮在桌上"也会算成 0 向听。
     * 这个方法给"这一手到底是真听还是死听"一个判据（自检 / 将来做防守读牌用）。</p>
     *
     * <p>打牌时没有对每个候选都调它 —— {@link WinChecker#isTenpai(Hand, int[])} 要枚举
     * 34 种牌，每回合全量问一遍会让 AI 慢一倍。实际做法见 {@code pickBestDiscard}：
     * 只在**平手候选**里把死听剔掉。</p>
     *
     * @param visibleExcludingOwn 口径同 {@code WinChecker.waitingTiles(Hand, int[])}
     */
    public static int effectiveShanten(Hand hand, int[] visibleExcludingOwn) {
        int s = Shanten.of(hand);
        if (s == 0 && !WinChecker.isTenpai(hand, visibleExcludingOwn)) {
            return 1;
        }
        return s;
    }

    /** 低档：完全不看向听数，只按"留对子、留搭子"打分，打分最低的。 */
    private int pickWeakest(Hand hand, List<Integer> candidates, AiView view) {
        int best = candidates.get(0);
        int bestScore = Integer.MAX_VALUE;
        for (int k : candidates) {
            int score = isolationScore(hand, k);
            if (score < bestScore) {
                bestScore = score;
                best = k;
            }
        }
        return best;
    }

    /** 分越低越该打：孤张 0 分，有对子/邻近牌加分。 */
    private int isolationScore(Hand hand, int kind) {
        int c = hand.count(kind);
        int score = (c - 1) * 8;
        if (Tile.isNumber(kind)) {
            for (int d = -2; d <= 2; d++) {
                if (d == 0) {
                    continue;
                }
                int n = kind + d;
                if (n < 0 || n >= Tile.KIND_COUNT) {
                    continue;
                }
                if (Tile.isNumber(n) && Tile.suitOf(n) == Tile.suitOf(kind)) {
                    score += hand.count(n) * (3 - Math.abs(d));
                }
            }
        }
        if (Tile.isHonor(kind)) {
            score -= 1;          // 字牌价值略低
        }
        return score;
    }

    // ==================================================================
    // 杠
    // ==================================================================

    private Option chooseSelfKong(List<Option> opts, AiView view) {
        Hand hand = view.hand();
        Option dark = find(opts, ActionType.KONG_CONCEALED);
        if (dark != null && acceptConcealedKong(hand, dark.kind)) {
            return dark;
        }
        Option added = find(opts, ActionType.KONG_ADDED);
        if (added != null) {
            return added;        // 补杠：碰都碰了，杠稳赚
        }
        return null;
    }

    /** 暗杠：除非这手牌其实走七对更近，否则杠（杠保门清、还收 3 家钱）。 */
    private boolean acceptConcealedKong(Hand hand, int kind) {
        if (difficulty == Difficulty.LOW) {
            return false;
        }
        if (hand.meldCount() == 0) {
            int sp = Shanten.sevenPairs(hand.countsCopy());
            int std = Shanten.of(hand.countsCopy(), 0);
            if (sp < std) {
                return false;
            }
        }
        return true;
    }

    /** 明杠：破门清，但多摸一张还收 4 钻。只要向听数不变差就杠。 */
    private boolean acceptExposedKong(AiView view, int kind) {
        if (difficulty == Difficulty.LOW) {
            return false;
        }
        Hand before = view.hand();
        int beforeShanten = Shanten.of(before);
        Hand after = before.copy();
        after.remove(kind);
        after.remove(kind);
        after.remove(kind);
        after.addMeld(Meld.kongExposed(kind, null));
        return Shanten.of(after) <= beforeShanten;
    }

    // ==================================================================
    // 碰
    // ==================================================================

    /** 碰：只有当"碰完打一张"能把向听数降下来才碰。 */
    private boolean acceptPong(AiView view, int kind) {
        if (difficulty == Difficulty.LOW) {
            return false;
        }
        Hand before = view.hand();
        int beforeShanten = Shanten.of(before);
        if (beforeShanten <= 0) {
            return false;        // 已经听牌，不破坏门清去碰
        }
        Hand after = before.copy();
        after.remove(kind);
        after.remove(kind);
        after.addMeld(Meld.pong(kind, null));

        int best = Integer.MAX_VALUE;
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (after.count(k) == 0) {
                continue;
            }
            Hand t = after.copy();
            t.remove(k);
            best = Math.min(best, Shanten.of(t));
        }
        return best < beforeShanten;
    }

    // ==================================================================
    // 工具
    // ==================================================================

    private static Option find(List<Option> opts, ActionType type) {
        for (Option o : opts) {
            if (o.type == type) {
                return o;
            }
        }
        return null;
    }

    private static Option pass() {
        return new Option(ActionType.PASS, -1);
    }

    /** 打乱用的随机数（保留给将来的随机化策略）。 */
    Random random() {
        return random;
    }
}
