package mahjong.mc.anim;

/**
 * 动画的可调参数，<b>全部集中在这里</b>。
 *
 * <p>调手感时只改这一个文件里的数：每轮改一个、跑 {@code AnimTest}、进游戏看一局。
 * 散在渲染器里的魔法数字一律搬进来 —— 这是"参数要集中成一个数"那条经验的复用。</p>
 *
 * <p>预算：服务端 6 tick 一步 = 300 ms。单条动画不得超过它，超了宁可压缩，
 * 也不许让动画侵占下一步（见 {@code 动画方案.md} §12.6）。</p>
 */
public final class AnimTuning {

    // ---- 时长（毫秒）----

    /**
     * 目标飞行速度（格/秒）。实际时长 = {@code max(基础时长, 距离/这个数)}，再夹到上下限。
     *
     * <p>为什么按距离定时长：从牌墙对面摸一张要走 2.4 格，从自己这面墙摸只走 1.0 格 ——
     * 固定 220 ms 的话前者快到看不清、后者慢到发飘。</p>
     */
    public static final double TARGET_SPEED = 6.5;
    /** 再近也不快于这个（毫秒）。 */
    public static final int MIN_MS = 120;
    /** 再远也不慢于这个（毫秒）—— 必须落在 300 ms 的一步之内。 */
    public static final int MAX_MS = 260;

    /** 摸牌：墙 → 手牌带。 */
    public static final int DRAW_MS = 220;
    /** 杠后补牌：墙尾 → 手牌带。 */
    public static final int DRAW_KONG_MS = 240;
    /** 打牌：手牌带 → 牌河。 */
    public static final int DISCARD_MS = 240;
    /** 碰 / 暗杠 / 补杠的牌。 */
    public static final int MELD_MS = 220;
    /** 明杠（4 张）。 */
    public static final int KONG_MS = 240;

    // ---- 弧线：飞行途中额外抬高多少格 ----

    public static final double LIFT_DRAW = 0.06;
    public static final double LIFT_DRAW_KONG = 0.08;
    public static final double LIFT_DISCARD = 0.12;
    public static final double LIFT_MELD = 0.05;

    // ---- 背压 ----

    /** 一次刷新里最多播几条；超了直接 snap（网络抖动后不补播）。 */
    public static final int MAX_NEW_EVENTS = 2;

    /** 速度上限（格/秒）。超过说明参数写错了，{@code AnimTest} 会红。 */
    public static final double MAX_SPEED = 12.0;

    /** 一张牌该飞多久：按距离算，夹在 {@link #MIN_MS} ~ {@link #MAX_MS} 之间。 */
    public static int duration(double distance, int preferredMs) {
        int byDistance = (int) Math.round(distance / TARGET_SPEED * 1000);
        return Math.min(MAX_MS, Math.max(MIN_MS, Math.max(preferredMs, byDistance)));
    }

    /** 判断"这张牌就是那个终点"的容差（格）。 */
    public static final double POS_EPS = 1e-4;

    private AnimTuning() {
    }
}
