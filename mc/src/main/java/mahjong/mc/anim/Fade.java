package mahjong.mc.anim;

/**
 * C1 的流局淡出：**纯 Java 的透明度曲线**，渲染器只负责把 alpha 写进顶点。
 *
 * <p>时间线：先保持 {@link #HOLD_MS}（让玩家看清"这是流局"），再用
 * {@link #FADE_MS} 平滑淡到 0。总时长 1.3 秒，早于结算面板的 1.5 秒延迟 ——
 * 牌先消失，面板再摊开，不会互相盖住。</p>
 *
 * <p>和 {@code Motion}/{@code PushMotion} 一样，这里不依赖 Minecraft；{@code AnimTest}
 * 能直接断言"什么时候该多透明"。</p>
 */
public final class Fade {

    /** 淡出前保持多久（毫秒）。 */
    public static final int HOLD_MS = 300;
    /** 从 1 淡到 0 用多久（毫秒）。 */
    public static final int FADE_MS = 1000;

    private Fade() {
    }

    /**
     * 流局后第 {@code elapsedMs} 毫秒的透明度（1 = 不透明，0 = 完全消失）。
     *
     * <p>负数 / 刚开始 → 1；超过 {@code HOLD + FADE} → 0。中间用 smoothstep，
     * 起步和收尾都不硬。</p>
     */
    public static float alpha(long elapsedMs) {
        if (elapsedMs <= HOLD_MS) {
            return 1f;
        }
        long t = elapsedMs - HOLD_MS;
        if (t >= FADE_MS) {
            return 0f;
        }
        float p = t / (float) FADE_MS;
        float e = p * p * (3f - 2f * p);
        return 1f - e;
    }
}
