package mahjong.core;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * 和牌判定：4 组面子 + 1 雀头，或七对。
 *
 * <p>规则要点：</p>
 * <ul>
 *   <li>刻子：34 种牌全可用；顺子：仅万/饼/条，同门连续 3 张（规则 4/5）</li>
 *   <li>字牌永不组顺子（规则 5）</li>
 *   <li>副露里的碰/杠各算 1 组面子；杠按 4 张的刻子计（规则 8 + Q5）</li>
 *   <li>七对必须全手牌、无任何副露（规则 9）</li>
 *   <li>暗牌张数 = 14 - 3 * 副露数</li>
 * </ul>
 */
public final class WinChecker {

    private static final int MAX_DECOMPOSITIONS = 512;

    private WinChecker() {
    }

    /** 一种拆法：雀头 + 若干面子（暗牌部分）。 */
    public static final class Decomp {
        public final int pairKind;
        /** 每组面子编码：kind*2 + (0=刻子, 1=顺子)。 */
        public final int[] melds;
        public final boolean allTriplets;

        Decomp(int pairKind, int[] melds) {
            this.pairKind = pairKind;
            this.melds = melds;
            boolean ok = true;
            for (int enc : melds) {
                if ((enc & 1) == 1) {
                    ok = false;
                    break;
                }
            }
            this.allTriplets = ok;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append('(').append(Tile.name(pairKind)).append(')').append(' ');
            for (int enc : melds) {
                int kind = enc >>> 1;
                if ((enc & 1) == 0) {
                    sb.append(Tile.name(kind)).append(Tile.name(kind)).append(Tile.name(kind));
                } else {
                    sb.append(Tile.name(kind)).append(Tile.name(kind + 1)).append(Tile.name(kind + 2));
                }
                sb.append(' ');
            }
            return sb.toString().trim();
        }
    }

    // ------------------------------------------------------------------
    // 和牌
    // ------------------------------------------------------------------

    /** 是否和牌（标准型或七对）。 */
    public static boolean isWinning(Hand hand) {
        return isSevenPairs(hand) || isStandardWin(hand);
    }

    /** 标准型：4 组面子 + 1 雀头。 */
    public static boolean isStandardWin(Hand hand) {
        return !decompositions(hand).isEmpty();
    }

    /** 七对（七对必须全手牌、无副露；四张同牌算两对）。 */
    public static boolean isSevenPairs(Hand hand) {
        if (hand.meldCount() != 0 || hand.concealedTiles() != 14) {
            return false;
        }
        int[] c = hand.counts();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if ((c[k] & 1) != 0) {
                return false;
            }
        }
        return true;
    }

    /** 龙七对：七对中含有四张相同（算两对）。 */
    public static boolean isDragonSevenPairs(Hand hand) {
        if (!isSevenPairs(hand)) {
            return false;
        }
        int[] c = hand.counts();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (c[k] == 4) {
                return true;
            }
        }
        return false;
    }

    /** 枚举暗牌部分的所有拆法。 */
    public static List<Decomp> decompositions(Hand hand) {
        List<Decomp> out = new ArrayList<>();
        int need = hand.needConcealedMelds();
        if (need < 0 || need > 4) {
            return out;
        }
        // 拆法枚举要就地增删计数，所以必须拿副本（A7）：
        // 以前直接用 hand.counts()，中途抛异常就把这手牌改坏了。
        int[] c = hand.countsCopy();
        int total = 0;
        for (int n : c) {
            total += n;
        }
        if (total != need * 3 + 2) {
            return out;
        }
        for (int p = 0; p < Tile.KIND_COUNT; p++) {
            if (c[p] < 2) {
                continue;
            }
            c[p] -= 2;
            int[] acc = new int[Math.max(need, 1)];
            solve(c, 0, 0, need, acc, p, out);
            c[p] += 2;
            if (out.size() >= MAX_DECOMPOSITIONS) {
                break;
            }
        }
        return out;
    }

    private static void solve(int[] c, int from, int depth, int need, int[] acc, int pair, List<Decomp> out) {
        if (depth == need) {
            for (int k = 0; k < Tile.KIND_COUNT; k++) {
                if (c[k] != 0) {
                    return;
                }
            }
            int[] melds = new int[need];
            System.arraycopy(acc, 0, melds, 0, need);
            out.add(new Decomp(pair, melds));
            return;
        }
        int k = from;
        while (k < Tile.KIND_COUNT && c[k] == 0) {
            k++;
        }
        if (k >= Tile.KIND_COUNT) {
            return;
        }
        if (c[k] >= 3) {
            c[k] -= 3;
            acc[depth] = k << 1;
            solve(c, k, depth + 1, need, acc, pair, out);
            c[k] += 3;
        }
        if (Tile.isSequenceStart(k) && c[k + 1] > 0 && c[k + 2] > 0) {
            c[k]--;
            c[k + 1]--;
            c[k + 2]--;
            acc[depth] = (k << 1) | 1;
            solve(c, k, depth + 1, need, acc, pair, out);
            c[k]++;
            c[k + 1]++;
            c[k + 2]++;
        }
    }

    // ------------------------------------------------------------------
    // 听牌
    // ------------------------------------------------------------------

    /** 听牌张（13 张等待态）。返回的 BitSet 里置位的 kind 即进张。 */
    public static BitSet waitingTiles(Hand hand) {
        return waitingTiles(hand, null);
    }

    /**
     * 真听牌张：进张还必须"牌墙里还有"（S7）。
     *
     * <p>{@link #waitingTiles(Hand)} 只知道自己手里有几张 —— 如果等的牌四张全在别人的
     * 牌河/副露里，它照样会说"听牌"，这就是**死听**。把公开信息里已经看得见的张数扣掉，
     * 剩下的才是真能摸到的进张。</p>
     *
     * <p>注意 {@code visibleExcludingOwn} 的口径与 {@code AiView.visibleTiles()} 一致：
     * **不含自己手牌**（自己手里的由 {@code hand.count(kind)} 补上）。</p>
     *
     * @param visibleExcludingOwn 34 种牌各自已经亮在桌面上的张数；{@code null} = 不考虑别人的牌
     */
    public static BitSet waitingTiles(Hand hand, int[] visibleExcludingOwn) {
        BitSet out = new BitSet(Tile.KIND_COUNT);
        int[] c = hand.counts();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            int seenElsewhere = visibleExcludingOwn == null ? 0
                    : Math.max(0, visibleExcludingOwn[k]);
            if (c[k] + seenElsewhere >= 4) {
                continue;   // 4 张全在自己手里或全亮在桌上，不可能再摸到
            }
            Hand copy = hand.copy();
            copy.add(k);
            if (isWinning(copy)) {
                out.set(k);
            }
        }
        return out;
    }

    /** 加一张 kind 后是否成和。 */
    public static boolean isWinningWith(Hand hand, int kind) {
        if (hand.count(kind) >= 4) {
            return false;
        }
        Hand copy = hand.copy();
        copy.add(kind);
        return isWinning(copy);
    }

    /** 是否听牌（至少有一个进张）。 */
    public static boolean isTenpai(Hand hand) {
        return !waitingTiles(hand).isEmpty();
    }

    /**
     * 是否**真**听牌：进张里至少有一种还没被桌面亮完（S7）。
     *
     * <p>和 {@link #waitingTiles(Hand, int[])} 语义相同，但找到第一种活进张就返回 ——
     * AI 每回合要问很多次，不需要把所有进张都列出来。</p>
     *
     * @param visibleExcludingOwn 口径同 {@link #waitingTiles(Hand, int[])}
     */
    public static boolean isTenpai(Hand hand, int[] visibleExcludingOwn) {
        int[] c = hand.counts();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            int seenElsewhere = visibleExcludingOwn == null ? 0
                    : Math.max(0, visibleExcludingOwn[k]);
            if (c[k] + seenElsewhere >= 4) {
                continue;
            }
            Hand copy = hand.copy();
            copy.add(k);
            if (isWinning(copy)) {
                return true;
            }
        }
        return false;
    }

    /** 是否存在一种"全部由刻子组成"的拆法（用于碰碰胡）。 */
    public static boolean hasAllTripletsDecomposition(Hand hand) {
        for (Decomp d : decompositions(hand)) {
            if (d.allTriplets) {
                return true;
            }
        }
        return false;
    }
}
