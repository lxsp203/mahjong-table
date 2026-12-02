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

    // ---- 手臂（P2）----

    /** 上臂（肩→肘）。 */
    public static final double ARM_UPPER = 0.30;
    /** 前臂（肘→腕）。 */
    public static final double ARM_FOREARM = 0.35;
    /** 手（腕→指尖）。 */
    public static final double ARM_HAND = 0.10;
    /** 总臂展 = 0.75。 */
    public static final double ARM_REACH = ARM_UPPER + ARM_FOREARM + ARM_HAND;
    /** 目标不能比这个更近（再近手臂就折死了，夹到最小伸展）。 */
    public static final double ARM_MIN = 0.15;

    /** 肩点离地高度（格）。桌面在 0.85，站姿肩高 1.42。 */
    public static final double SHOULDER_Y = 1.42;
    /**
     * 悬停伸手时肩点前探（格）。
     *
     * <p>§13.2 原写 0.55；A 方案改成 0.60 —— 14 格手牌带横向 1.75 格，0.75 的臂展必须
     * 配合"肩点沿桌边侧移"和更深一点的前探，才能让两端也在可达半径内。</p>
     */
    public static final double ARM_LEAN_FORWARD = 0.60;
    /** 悬停伸手时肩点下沉（格）。 */
    public static final double ARM_LEAN_DOWN = 0.24;
    /**
     * 肩点沿桌边最多侧移（格）。
     *
     * <p><b>这是 A 方案的核心</b>：手臂只有 0.75 格，而手牌带 14 格横向 1.75 格；
     * 肩点固定时两端距肩 1.12 格，§13.4 的"四座位 × 14 格 ≤0.05"不可能全过。
     * 让肩点跟着悬停的那一格沿桌边走（最多 0.70），14 格才都能落到可达球内。</p>
     */
    public static final double ARM_LATERAL_MAX = 0.70;
    /** 静止（REST）时肩点在身体侧面的偏移（沿桌边，格）。 */
    public static final double ARM_REST_LATERAL = 0.35;
    /** 抓取瞬间指尖到牌心的容差（格）。 */
    public static final double ARM_GRAB_EPS = 0.05;

    private AnimTuning() {
    }
}
