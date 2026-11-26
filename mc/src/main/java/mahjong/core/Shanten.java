package mahjong.core;

/**
 * 向听数：距离和牌还差几张有效牌（规则 44 的核心）。
 *
 * <pre>
 * -1 = 已和牌
 *  0 = 听牌（差 1 张）
 *  1 = 差 2 张
 *  ...
 * </pre>
 *
 * <p>公式：{@code shanten = 2*need - 2* melts - taatsu - pair}，
 * 其中 {@code need = 4 - 副露数}，且约束 {@code melds + taatsu <= need}、{@code pair <= 1}。</p>
 *
 * <p>七对单独算一套公式（不与标准型混合），取两者较小值。</p>
 *
 * <p><b>已知限制</b>：本算法只看手牌形状，不看"这张牌还有没有剩"。
 * 所以「4 组面子 + 单张、但那张牌 4 张全在自己手里」会被算成 0 向听，
 * 实际并不听牌（死听）。要判断真听牌请用 {@link WinChecker#isTenpai(Hand)}。</p>
 */
public final class Shanten {

    /** 已和牌。 */
    public static final int WIN = -1;

    private Shanten() {
    }

    public static int of(Hand hand) {
        int need = 4 - hand.meldCount();
        int s = standard(hand.counts(), need);
        if (hand.meldCount() == 0) {
            s = Math.min(s, sevenPairs(hand.counts()));
        }
        return s;
    }

    /** 直接从 counts + 副露数算（不复制）。 */
    public static int of(int[] counts, int meldCount) {
        int need = 4 - meldCount;
        return standard(counts, need);
    }

    /**
     * 七对的向听数。
     *
     * <p>注意：本规则允许<b>龙七对</b>（四张算两对），所以不能用"必须 7 个不同种类"的经典公式。
     * 正确口径：四张 = 2 对；手里有 P 对、O 张"单吊"（奇数的种类）时，
     * 还差 {@code 7 - P - O} 个新对子。</p>
     */
    public static int sevenPairs(int[] counts) {
        int pairs = 0;
        int odd = 0;
        int total = 0;
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            pairs += counts[k] / 2;
            if ((counts[k] & 1) == 1) {
                odd++;
            }
            total += counts[k];
        }
        if (total > 14) {
            return Integer.MAX_VALUE;
        }
        return 6 - pairs + Math.max(0, 7 - pairs - odd);
    }

    // ------------------------------------------------------------------

    private static int standard(int[] source, int need) {
        int[] c = source.clone();
        int[] best = {Integer.MAX_VALUE};
        search(c, 0, 0, 0, 0, need, best);
        return best[0];
    }

    /**
     * @param i      当前 kind
     * @param melds  已成面子数
     * @param taatsu 搭子数
     * @param pair   是否已有雀头
     */
    private static void search(int[] c, int i, int melds, int taatsu, int pair, int need, int[] best) {
        if (i >= Tile.KIND_COUNT) {
            int value = 2 * need - 2 * melds - taatsu - pair;
            if (value < best[0]) {
                best[0] = value;
            }
            return;
        }
        if (c[i] == 0) {
            search(c, i + 1, melds, taatsu, pair, need, best);
            return;
        }

        // 刻子
        if (c[i] >= 3 && melds + taatsu < need) {
            c[i] -= 3;
            search(c, i, melds + 1, taatsu, pair, need, best);
            c[i] += 3;
        }
        // 顺子
        if (Tile.isSequenceStart(i) && c[i + 1] > 0 && c[i + 2] > 0 && melds + taatsu < need) {
            c[i]--;
            c[i + 1]--;
            c[i + 2]--;
            search(c, i, melds + 1, taatsu, pair, need, best);
            c[i]++;
            c[i + 1]++;
            c[i + 2]++;
        }
        // 对子当雀头
        if (c[i] >= 2 && pair == 0) {
            c[i] -= 2;
            search(c, i, melds, taatsu, 1, need, best);
            c[i] += 2;
        }
        // 对子当搭子
        if (c[i] >= 2 && melds + taatsu < need) {
            c[i] -= 2;
            search(c, i, melds, taatsu + 1, pair, need, best);
            c[i] += 2;
        }
        // 两面/边张搭子 i,i+1（8-9 也算，所以用 isTaatsuStart 而不是 isSequenceStart）
        if (Tile.isTaatsuStart(i) && c[i + 1] > 0 && melds + taatsu < need) {
            c[i]--;
            c[i + 1]--;
            search(c, i, melds, taatsu + 1, pair, need, best);
            c[i]++;
            c[i + 1]++;
        }
        // 嵌张搭子 i,i+2
        if (i + 2 < Tile.KIND_COUNT && Tile.isNumber(i) && Tile.isNumber(i + 2)
                && Tile.suitOf(i) == Tile.suitOf(i + 2) && c[i + 2] > 0
                && melds + taatsu < need) {
            c[i]--;
            c[i + 2]--;
            search(c, i, melds, taatsu + 1, pair, need, best);
            c[i]++;
            c[i + 2]++;
        }
        // 当作孤张丢掉一个
        c[i]--;
        search(c, i, melds, taatsu, pair, need, best);
        c[i]++;
    }
}
