package mahjong.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 倍数计算（规则 8 / §8）。
 *
 * <p>9 项倍数：七对 ×2、龙七对 ×4、碰碰胡 ×2、清一色 ×2、字一色 ×4、门清 ×2、
 * 杠上开花 ×4、天胡 ×8、地胡 ×8。</p>
 *
 * <p>关键规则：</p>
 * <ul>
 *   <li>龙七对 = ×4（<b>不是</b> 七对×2 再乘 ×4）</li>
 *   <li>门清不与"必然门清"的牌型叠加：七对 / 龙七对 / 天胡（§8.2）</li>
 *   <li>地胡允许先碰先杠 → 地胡<b>可以</b>叠门清</li>
 *   <li>多种拆法 / 七对型与标准型同时成立 → 取倍数最大（§8.5）</li>
 *   <li>杠上开花与地胡互斥（Q1=A）</li>
 * </ul>
 */
public final class Scorer {

    private Scorer() {
    }

    /** 和牌上下文。 */
    public static final class Context {
        public final boolean selfDraw;
        public final boolean kongFlower;
        public final boolean heavenly;
        public final boolean earthly;

        public Context(boolean selfDraw, boolean kongFlower, boolean heavenly, boolean earthly) {
            this.selfDraw = selfDraw;
            this.kongFlower = kongFlower;
            this.heavenly = heavenly;
            this.earthly = earthly;
        }

        public static Context plain() {
            return new Context(false, false, false, false);
        }

        public static Context selfDraw() {
            return new Context(true, false, false, false);
        }
    }

    /** 计算结果。 */
    public static final class Result {
        /** 总倍数 M。 */
        public final int multiplier;
        /** 命中的倍数项（人类可读）。 */
        public final List<String> parts;
        /** 是否用了七对型（false = 标准型）。 */
        public final boolean sevenPairsForm;
        public final boolean dragonSevenPairs;
        public final boolean allTriplets;
        public final boolean flush;
        public final boolean allHonors;
        public final boolean concealed;

        Result(int multiplier, List<String> parts, boolean sevenPairsForm, boolean dragonSevenPairs,
               boolean allTriplets, boolean flush, boolean allHonors, boolean concealed) {
            this.multiplier = multiplier;
            this.parts = Collections.unmodifiableList(parts);
            this.sevenPairsForm = sevenPairsForm;
            this.dragonSevenPairs = dragonSevenPairs;
            this.allTriplets = allTriplets;
            this.flush = flush;
            this.allHonors = allHonors;
            this.concealed = concealed;
        }

        @Override
        public String toString() {
            return "x" + multiplier + " " + parts;
        }
    }

    public static Result score(Hand hand, Context ctx) {
        boolean sp = WinChecker.isSevenPairs(hand);
        boolean dragon = WinChecker.isDragonSevenPairs(hand);
        boolean standard = WinChecker.isStandardWin(hand);
        if (!sp && !standard) {
            throw new IllegalArgumentException("不是和牌型：" + hand);
        }

        boolean honors = isAllHonors(hand);
        boolean flush = !honors && isFlush(hand);
        boolean concealed = hand.isConcealedHand();

        int suitMult = honors ? 4 : (flush ? 2 : 1);
        int contextMult = 1;
        String contextName = null;
        if (ctx.heavenly) {
            contextMult = 8;
            contextName = "天胡x8";
        } else if (ctx.earthly) {
            contextMult = 8;
            contextName = "地胡x8";
        } else if (ctx.kongFlower && ctx.selfDraw) {
            contextMult = 4;
            contextName = "杠上开花x4";
        }

        int best = 0;
        List<String> bestParts = null;
        boolean bestFormSp = false;

        // ---- 候选一：七对型（不叠门清）----
        if (sp) {
            int m = dragon ? 4 : 2;
            List<String> parts = new ArrayList<>();
            parts.add(dragon ? "龙七对x4" : "七对x2");
            m *= suitMult;
            if (honors) {
                parts.add("字一色x4");
            } else if (flush) {
                parts.add("清一色x2");
            }
            m *= contextMult;
            if (contextName != null) {
                parts.add(contextName);
            }
            if (m > best) {
                best = m;
                bestParts = parts;
                bestFormSp = true;
            }
        }

        // ---- 候选二：标准型 ----
        if (standard) {
            boolean triplets = WinChecker.hasAllTripletsDecomposition(hand);
            int m = triplets ? 2 : 1;
            List<String> parts = new ArrayList<>();
            if (triplets) {
                parts.add("碰碰胡x2");
            }
            m *= suitMult;
            if (honors) {
                parts.add("字一色x4");
            } else if (flush) {
                parts.add("清一色x2");
            }
            m *= contextMult;
            if (contextName != null) {
                parts.add(contextName);
            }
            // 门清：例外只有「七对/龙七对/天胡」，标准型里只有天胡要排除
            if (concealed && !ctx.heavenly) {
                m *= 2;
                parts.add("门清x2");
            }
            if (m > best) {
                best = m;
                bestParts = parts;
                bestFormSp = false;
            }
        }

        return new Result(best, bestParts, bestFormSp, dragon, WinChecker.hasAllTripletsDecomposition(hand),
                flush, honors, concealed);
    }

    /** 清一色：所有牌（含副露与杠）同一门，且是万/饼/条。 */
    public static boolean isFlush(Hand hand) {
        int suit = -1;
        int[] c = hand.counts();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (c[k] == 0) {
                continue;
            }
            int s = Tile.suitOf(k);
            if (s >= 3) {
                return false;
            }
            if (suit == -1) {
                suit = s;
            } else if (suit != s) {
                return false;
            }
        }
        for (Meld m : hand.melds()) {
            int s = Tile.suitOf(m.tileKind());
            if (s >= 3) {
                return false;
            }
            if (suit == -1) {
                suit = s;
            } else if (suit != s) {
                return false;
            }
        }
        return suit != -1;
    }

    /** 字一色：所有牌（含副露与杠）全为字牌。 */
    public static boolean isAllHonors(Hand hand) {
        int[] c = hand.counts();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (c[k] > 0 && !Tile.isHonor(k)) {
                return false;
            }
        }
        for (Meld m : hand.melds()) {
            if (!Tile.isHonor(m.tileKind())) {
                return false;
            }
        }
        return true;
    }
}
