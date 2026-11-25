package mahjong.mc.layout;

/**
 * 牌桌几何常量。全部是**纯数学**，不依赖 Minecraft。
 *
 * <p>坐标系：原点 = 桌心，+X 东、+Z 南、+Y 上。
 * {@code y = 0} 是<strong>桌面上表面</strong>，所以牌的 y 从 0 往上算。
 * 长度单位 = 1 MC 格（1 m）。</p>
 *
 * <h2>为什么是这些数</h2>
 *
 * <p>牌桌的比例不是随手拍的，是被三条硬约束夹出来的：</p>
 *
 * <ol>
 *   <li><b>牌墙方环</b>：一局 136 张 = 68 墩，四边各 17 墩。
 *       一墩宽一张牌，所以方环边长硬性等于 {@code 17 × TILE_W}。
 *       同时四边的转角要互不重叠，于是墙的内径必须 <b>大于</b> 边长的一半 ——
 *       这就是 {@link #WALL_IN} 比 {@code 17 × TILE_W / 2} 大一点的原因。</li>
 *   <li><b>径向预算</b>：从桌心往外依次是 墙 → 牌河 → 手牌带 → 桌沿，
 *       四段加起来必须小于桌面半宽。{@code LayoutTest} 会断言这一点。</li>
 *   <li><b>视角</b>：手牌 14 格位的宽度，在座位距离处要占约 70° 张角 ——
 *       这是真实麻将的手感（低头一看，自己的牌占大半视野）。</li>
 * </ol>
 *
 * <p>改任何一个数，先跑 {@code LayoutTest}。</p>
 */
public final class TableGeom {

    private TableGeom() {
    }

    // ================================================================
    // 桌面
    // ================================================================

    /** 桌面边长（格）。正好占满 2×2 方块的脚印，和网格对齐。 */
    public static final double TABLE_SIZE = 2.0;
    /** 桌面半宽。 */
    public static final double TABLE_HALF = TABLE_SIZE / 2;
    /** 桌面高度（离地），即上表面的 y。桌腿 0.52 + 裙板 0.08 + 台面 0.06。 */
    public static final double TABLE_TOP_Y = 0.66;
    /** 桌沿宽度（纯装饰，牌不越过的缓冲）。 */
    public static final double RIM = 0.03;

    // ================================================================
    // 牌（宽 × 高 × 厚）
    // ================================================================

    /** 牌宽（沿桌边方向）。 */
    public static final double TILE_W = 0.055;
    /** 牌高（立起来时的高度）。 */
    public static final double TILE_H = 0.074;
    /** 牌厚（立起来时的径向进深）。 */
    public static final double TILE_T = 0.038;

    // ================================================================
    // 牌墙：方环，四边各 17 墩，每墩 2 张
    // ================================================================

    /** 每边墩数。 */
    public static final int WALL_STACKS_PER_SIDE = 17;
    /** 总墩数 = 68。 */
    public static final int WALL_STACKS = WALL_STACKS_PER_SIDE * 4;
    /** 方环边长 = 17 张牌宽。 */
    public static final double WALL_SIDE = WALL_STACKS_PER_SIDE * TILE_W;
    /** 牌墙内沿半径。比 {@code WALL_SIDE/2} 大一点，让四角不重叠。 */
    public static final double WALL_IN = WALL_SIDE / 2 + 0.0125;
    /** 牌墙中心线半径。 */
    public static final double WALL_R = WALL_IN + TILE_H / 2;
    /** 牌墙外沿半径。 */
    public static final double WALL_OUT = WALL_R + TILE_H / 2;
    /** 一墩的垂直步进（两张叠起来）。 */
    public static final double WALL_STACK_STEP = TILE_T;

    // ================================================================
    // 牌河：6 列 × 4 行，每人一段
    // ================================================================

    public static final int RIVER_COLS = 6;
    public static final int RIVER_ROWS = 4;
    /** 单人牌河容量。 */
    public static final int RIVER_CAP = RIVER_COLS * RIVER_ROWS;
    /** 牌河内沿半径。 */
    public static final double RIVER_IN = WALL_OUT + 0.010;
    /** 每行向外推的距离。 */
    public static final double RIVER_ROW_STEP = TILE_H + 0.002;
    /** 牌河外沿半径。 */
    public static final double RIVER_OUT = RIVER_IN + RIVER_ROWS * RIVER_ROW_STEP;

    // ================================================================
    // 手牌带（手牌 + 副露共用一条带）
    // ================================================================

    /** 手牌带内沿半径（牌的正面朝桌心）。 */
    public static final double BAND_IN = RIVER_OUT + 0.007;
    /** 手牌带外沿半径。 */
    public static final double BAND_OUT = BAND_IN + TILE_T;
    /** 手牌格位数。 */
    public static final int HAND_SLOTS = 14;
    /** 14 个格位的总宽度。 */
    public static final double HAND_SPAN = HAND_SLOTS * TILE_W;
    /** 副露组之间的空隙。 */
    public static final double MELD_GAP = TILE_W * 0.35;
    /** 摸到的那张牌与手牌之间的空隙。 */
    public static final double DRAWN_GAP = TILE_W * 0.45;

    // ================================================================
    // 座位与相机
    // ================================================================

    /** 座位离桌心的水平距离。 */
    public static final double SEAT_R = 1.43;
    /** 坐姿视点高于桌面的距离。 */
    public static final double EYE_ABOVE_TOP = 0.50;
    /** 坐姿视点离地高度。 */
    public static final double EYE_Y = TABLE_TOP_Y + EYE_ABOVE_TOP;

    // ================================================================
    // 派生量（给测试和渲染用）
    // ================================================================

    /** 手牌带中心半径。 */
    public static double bandCenter() {
        return (BAND_IN + BAND_OUT) / 2;
    }

    /** 眼睛到自己手牌带的水平距离。 */
    public static double eyeToHandHorizontal() {
        return SEAT_R - bandCenter();
    }

    /** 自己的 14 张手牌在眼睛里占的水平张角（度）。 */
    public static double handSpanDegrees() {
        return Math.toDegrees(2 * Math.atan((HAND_SPAN / 2) / eyeToHandHorizontal()));
    }

    /** 视线压到桌面上的俯角（度）。 */
    public static double lookDownDegrees() {
        return Math.toDegrees(Math.atan(EYE_ABOVE_TOP / eyeToHandHorizontal()));
    }
}
