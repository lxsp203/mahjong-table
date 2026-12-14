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
    public static final int SORT_MS = 145;
    public static final int MELD_STAGGER_MS = 16;
    public static final int DRAW_MS = 250;
    /** 杠后补牌：墙尾 → 手牌带。 */
    public static final int DRAW_KONG_MS = 240;
    /** 打牌：手牌带 → 牌河。 */
    public static final int DISCARD_MS = 240;
    /** 碰 / 暗杠 / 补杠的牌。 */
    public static final int MELD_MS = 220;
    /** 明杠（4 张）。 */
    public static final int KONG_MS = 240;

    // ---- 弧线：飞行途中额外抬高多少格 ----

    public static final double LIFT_DRAW = 0.135;
    public static final double LIFT_DRAW_KONG = 0.155;
    public static final double LIFT_DISCARD = 0.12;
    public static final double LIFT_MELD = 0.105;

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
    /** 近景横截面缩放。皮肤模型仍按 slim 3×12×4、wide 4×12×4 取样。 */
    public static final double ARM_SCALE = .79;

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
    public static final double ARM_FOLLOW_TAU = 0.047;
    /**
     * 第一人称「靠近手的那一段」（格）。<b>当前未使用</b>（2026-12-03）：
     * 改成整臂从肩画到指尖以后不再截断 —— 截断会让整条 12 px 的 UV 压进 6 px，
     * 袖口被画到手腕上。保留这个数只是为了以后想重新截断时有个可调值。
     *
     * <p>历史：从肩到指尖画全长（0.75）在近景太大（P2.2 截图里的"横梁"），
     * 当时只画离指尖 0.38 格以内的一段；现在靠 {@code ARM_SCALE=0.52} 控制粗细，
     * 整臂看起来不再是横梁，于是回到 1:1 的纹理映射。</p>
     */
    public static final double ARM_DRAW_LENGTH = 0.38;
    /**
     * 悬停时「更短的一截」（格）。<b>当前未使用</b>（2026-12-03），理由同上。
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
    public static final int GRAB_TIMEOUT_MS = 1400;
    public static final int HAND_SWITCH_MS = 72;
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
