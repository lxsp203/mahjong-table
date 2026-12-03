package mahjong.mc.anim;

import mahjong.mc.layout.TableGeom;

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

    /**
     * 臂展（格）。**MC 的手臂是一段 4×12×4 的直臂**：12 px = 0.75 格，从肩到指尖，
     * 没有肘、没有前臂/手腕的分段（`PlayerModel` 里就是一根）。
     */
    public static final double ARM_REACH = 0.75;
    /** 目标不能比这个更近（再近手臂就缩没了，夹到最小伸展）。 */
    public static final double ARM_MIN = 0.15;
    /**
     * 第一人称手臂的**视觉粗细缩放**（只改横截面，不改"指尖到目标"的长度）。
     *
     * <p>世界坐标的 1:1 手臂在近景太大（2026-12-02 实机：用户说"手太大"）；原版第一人称手
     * 是相机空间且缩过的。这里把 4×12×4 的横截面缩到一半，长度仍然按肩→指尖算，
     * 所以指尖还在牌心上，只是手臂变细。调这一个数即可：0.52 是 P2.2 实机对比后
     * 取的值（0.65 太粗、0.50 又偏细；配合"只画靠手的一段"看的是这一段）。</p>
     */
    public static final double ARM_SCALE = 0.52;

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
    /**
     * REST 时肩点前探（格）。比抓牌的 {@link #ARM_LEAN_FORWARD} 浅得多：
     * 手只搭在桌沿，不需要探到牌心；探得越深，手臂被压得越短，看起来就越像一根柱子。
     */
    public static final double ARM_REST_LEAN_FORWARD = 0.33;
    /** REST 时肩点下沉（格）。 */
    public static final double ARM_REST_LEAN_DOWN = 0.24;
    /**
     * REST 时手搭在桌沿上的「沿桌边」位置（格）。负数 = 玩家右手边。
     *
     * <p>不能是 0（正中）：那正好挡在手牌带中间。手也不该真的落到牌心高度，
     * 而是搭在桌沿（凸边）上，比手牌带低一截。</p>
     */
    public static final double ARM_REST_ALONG = -0.95;
    /** 手臂横截面的一半（格）：4 px 的模型按 {@link #ARM_SCALE} 缩放后的一半。 */
    public static final double ARM_HALF_THICKNESS = 4.0 / 16.0 * ARM_SCALE / 2;
    /**
     * REST 时手的高度（离地，格）：桌沿凸边（桌面 + 4 cm）+ 半个臂厚。
     *
     * <p>让手臂的<b>底面正好落在桌沿上</b>，而不是插进木头里（实机截图里那一截棕色就是这个）。</p>
     */
    public static final double ARM_REST_Y =
            TableGeom.TABLE_TOP_Y + 0.04 + ARM_HALF_THICKNESS;
    /**
     * 手在 REST / 悬停之间跟随的时间常数（秒）。
     *
     * <p>指数平滑：0.05 秒的时间常数约 95% 在 150 ms 内到位。悬停跳格时手不会瞬移。</p>
     */
    public static final double ARM_FOLLOW_TAU = 0.05;
    /**
     * 第一人称只画「靠近手的那一段」（格）。
     *
     * <p>从肩到指尖画全长（0.75）在近景太大：肩离相机只有 0.5–0.7 格，整根手臂会像一根横梁
     * 压过半个屏幕（P2.2 实机截图）。只画离指尖 0.38 格以内的这一段 —— 看起来是小臂 + 手，
     * 近端在画面边缘/输入层后面，不再挡视野。世界坐标/遮挡关系不变（别人的手 P4 仍可复用）。</p>
     */
    public static final double ARM_DRAW_LENGTH = 0.38;
    /**
     * 悬停时只画更短的一截（格）。
     *
     * <p>悬停手抬到牌上方后，如果还画 0.38 格，靠近肩的那一段会从上方压过中间的手牌；
     * 0.18 格只剩"手 + 一小截腕"，整段都在牌顶上方，中间牌面不会被挡。</p>
     */
    public static final double ARM_HOVER_DRAW_LENGTH = 0.18;
    /**
     * P2.3 悬停时手在牌面上方多高（格）。**悬停不是抓牌**：手停在牌的上方，
     * 不压住牌面；P2.4 点击时才落到牌心去抓。
     *
     * <p>0.20 让手底停在牌顶上方约 5 cm（牌心 0.935 + 0.20 - 半臂厚 0.065 ≈ 1.07），
     * 牌面在手的下方还能看见；0.15 时手底刚贴牌顶、中间那张仍会被手本身盖住，
     * 0.28 实机又嫌太高，最后取 0.20。</p>
     */
    public static final double ARM_HOVER_LIFT = 0.20;
    /** 抓取瞬间指尖到牌心的容差（格）。 */
    public static final double ARM_GRAB_EPS = 0.05;

    // ---- P2.4a 点击出牌的手部时间线 ----

    /** 从悬停上方落到牌心（抓）用多久（毫秒）。 */
    public static final int THROW_GRAB_MS = 120;
    /** 抓住后向前送（朝桌心）用多久（毫秒）。 */
    public static final int THROW_PUSH_MS = 160;
    /** 松手后回到桌沿 REST 用多久（毫秒）。 */
    public static final int THROW_RETURN_MS = 400;
    /** 前送的距离（格，朝桌心）。 */
    public static final double THROW_PUSH_INWARD = 0.18;
    /** 前送时略微抬起（格），避免手插进桌面。 */
    public static final double THROW_PUSH_UP = 0.02;
    /** 出牌动画期间的手部跟随时间常数（秒）：比悬停更跟手。 */
    public static final double THROW_TAU = 0.02;

    // ---- P2.4b 和牌推倒 ----

    /** 单张牌从立到平用多久（毫秒）。 */
    public static final int PUSH_MS = 220;
    /** 相邻两张牌开始倒的间隔（毫秒）。 */
    public static final int PUSH_STAGGER_MS = 40;

    private AnimTuning() {
    }
}
