package mahjong.mc.layout;

import java.util.Arrays;

import mahjong.core.Tile;

/**
 * 理牌：把服务端发来的手牌顺序重新排一遍（D6）。
 *
 * <p>服务端发的顺序已经是"按 kind 升序、**刚摸到的那张放最后**"
 * （{@code SnapshotLink.handForDisplay}），{@link Layout} 把最后一个格位单独隔开当摸牌位。
 * 所以这里只做**显示偏好**：同一手牌换一种排法，<b>仅有摸牌时保留最后一张</b> ——
 * 换了排法还能一眼看见刚摸的是什么。</p>
 *
 * <p>纯函数、零 MC 依赖，由 {@code test-link.bat} 的 {@code LayoutTest [理牌]} 守着。</p>
 */
public final class HandOrder {

    /** 显示顺序。 */
    public enum Mode {
        /** 按牌种：万 → 饼 → 条 → 风 → 箭，同类按点数（默认，就是服务端顺序）。 */
        SUIT("按牌种"),
        /** 字牌优先：风 / 箭在前，数字牌在后。 */
        HONOR_FIRST("字牌优先"),
        /** 按张数：成对 / 成刻的牌聚在一起，张数多的在前，同数再按牌种。 */
        COUNT("按张数");

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        /** 给 HUD 提示用的一行字。 */
        public String label() {
            return label;
        }
    }

    private HandOrder() {
    }

    /**
     * 按 {@code mode} 重排一手牌；**最后一张保持原位**（摸牌位）。
     *
     * <p>输入约定：{@code kinds} 是服务端顺序（最后一张 = 刚摸到的那张）。返回的是新数组，
     * 调用方可以随便持有 —— {@code Layout} 的缓存键只看版本号，不看数组身份。</p>
     *
     * @param kinds 手牌；{@code null} 当空手牌
     * @param mode  显示顺序；{@code null} 当 {@link Mode#SUIT}
     */
    public static int[] apply(int[] kinds, Mode mode) {
        return apply(kinds, mode, true);
    }

    public static int[] apply(int[] kinds, Mode mode, boolean hasDraw) {
        if (kinds == null || kinds.length == 0) {
            return new int[0];
        }
        int n = kinds.length;
        int[] out = kinds.clone();
        if (n < 2) {
            return out;
        }
        Mode m = mode == null ? Mode.SUIT : mode;
        int sorted = hasDraw ? n - 1 : n;
        Integer[] head = new Integer[sorted];
        for (int i = 0; i < sorted; i++) {
            head[i] = out[i];
        }
        int[] counts = new int[Tile.KIND_COUNT];
        for (int k : kinds) {
            if (k >= 0 && k < Tile.KIND_COUNT) {
                counts[k]++;
            }
        }
        Arrays.sort(head, switch (m) {
            case HONOR_FIRST -> (a, b) -> {
                boolean ha = Tile.isHonor(a);
                boolean hb = Tile.isHonor(b);
                if (ha != hb) {
                    return ha ? -1 : 1;
                }
                return Integer.compare(a, b);
            };
            case COUNT -> (a, b) -> {
                int byCount = Integer.compare(counts[b], counts[a]);   // 张数多的在前
                return byCount != 0 ? byCount : Integer.compare(a, b);
            };
            case SUIT -> (a, b) -> Integer.compare(a, b);
        });
        for (int i = 0; i < sorted; i++) {
            out[i] = head[i];
        }
        return out;
    }
}
