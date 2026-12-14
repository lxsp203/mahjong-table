package mahjong.mc.layout;

/**
 * 牌桌几何常量。全部是**纯数学**，不依赖 Minecraft。
 *
 * <p>坐标系：原点 = 桌心，+X 东、+Z 南、+Y 上。
 * {@code y = 0} 是<strong>桌面上表面</strong>，所以牌的 y 从 0 往上算。
 * 布局用固定的模型单位。世界尺寸通过 {@link TableSize} 换算，新桌每单位 0.8 格，旧桌每单位 1 格。</p>
 *
 * <h2>为什么模型使用 5 × 5 单位</h2>
 *
 * <p>2026-12-08 把桌面从 4 格见方拉到 5 格：不是越大越好，是<b>径向上有六段要放</b>：
 * 牌墙环、牌河、副露带、手牌带、桌沿，再加桌心。2 × 2 的桌子把这些塞完之后，
 * 副露和手牌只能共用一条带 —— 而副露是<b>平放</b>的（要吃 {@code TILE_H} 深），
 * 手牌是<b>立着</b>的（只吃 {@code TILE_T}），共用一条带就意味着带子必须按大的来，
 * 且视觉上分不开。</p>
 *
 * <p>现在每段都是独立的一圈（从桌心往外）：</p>
 *
 * <pre>
 *   牌墙环   r 1.093 ~ 1.262   （17 墩 × 2 层，方环；长边朝桌心）
 *   牌河     r 1.287 ~ 1.980   （6 列 × 4 行 = 24 格位/人；列距含 6 mm 缝）
 *   副露带   r 1.998 ~ 2.168   （碰/杠平放）
 *   手牌带   r 2.180 ~ 2.266   （立牌，14 格位）
 *   桌沿     r 2.270 ~ 2.500   （0.23 宽，放装饰）
 * </pre>
 *
 * <p>三条硬约束没变：牌墙一墩宽一张牌所以方环边长 = {@code 17 × TILE_W}；
 * 四角不能互相压盖所以 {@code WALL_IN} 要比边长一半大；手牌 14 格位要在座位处占约 70°。</p>
 */
public final class TableGeom {

    private TableGeom() {
    }

    // ================================================================
    // 桌面
    // ================================================================

    /** 模型边长。放置时的方块数见 TableSize.side。 */
    public static final double TABLE_SIZE = 5.0;
    /** 桌面半宽。 */
    public static final double TABLE_HALF = TABLE_SIZE / 2;
    /** 桌面上表面高度（离地）。 */
    public static final double TABLE_TOP_Y = 0.85;

    // ================================================================
    // 牌（宽 × 高 × 厚）
    // ================================================================

    /** 牌宽（沿桌边方向，所有格位的节距都是它）。 */
    public static final double TILE_W = 0.125;
    /** 牌高（立起来时的高度）。 */
    public static final double TILE_H = 0.169;
    /** 牌厚（立起来时的径向进深）。 */
    public static final double TILE_T = 0.086;

    // ================================================================
    // 牌墙：方环，四边各 17 墩，每墩 2 张
    // ================================================================

    public static final int WALL_STACKS_PER_SIDE = 17;
    public static final int WALL_STACKS = WALL_STACKS_PER_SIDE * 4;
    /** 方环边长 = 17 张牌宽。 */
    public static final double WALL_SIDE = WALL_STACKS_PER_SIDE * TILE_W;
    /** 牌墙内沿。必须大于 {@code WALL_SIDE / 2}，否则四个转角互相压盖。 */
    public static final double WALL_IN = WALL_SIDE / 2 + 0.031;
    /** 牌墙中心线半径。 */
    public static final double WALL_R = WALL_IN + TILE_H / 2;
    /** 牌墙外沿。 */
    public static final double WALL_OUT = WALL_R + TILE_H / 2;

    // ================================================================
    // 牌河：6 列 × 4 行，每人一段
    // ================================================================

    public static final int RIVER_COLS = 6;
    public static final int RIVER_ROWS = 4;
    public static final int RIVER_CAP = RIVER_COLS * RIVER_ROWS;
    public static final double RIVER_IN = WALL_OUT + 0.025;
    /** 行距：牌高 + 4 mm 缝。 */
    public static final double RIVER_ROW_STEP = TILE_H + 0.004;
    /**
     * 列距：牌宽 + **6 mm 缝**。
     *
     * <p>2026-12-09：以前列距直接用 {@link #TILE_W}，牌和牌正好贴边，观感像"没有空隙"。
     * 牌河是"打出去的一张张牌"，不是整块砖，列向也要留缝；行向本来就有 4 mm。</p>
     */
    public static final double RIVER_COL_STEP = TILE_W + 0.006;
    /**
     * 牌河半宽（沿桌边方向）：6 列的中心跨度 + 最外一张牌的一半。
     *
     * <p>不能再用 {@code RIVER_COLS * TILE_W / 2} —— 那是"牌挨着牌"的算法，
     * 加了列缝之后会小 3 mm，桌面印的格位线 / 金框会切进最外一张牌。</p>
     */
    public static final double RIVER_HALF =
            (RIVER_COLS - 1) * RIVER_COL_STEP / 2 + TILE_W / 2;
    public static final double RIVER_OUT = RIVER_IN + RIVER_ROWS * RIVER_ROW_STEP;

    // ================================================================
    // 副露带（碰/杠，平放）
    // ================================================================

    /** 副露带内沿。 */
    public static final double MELD_IN = RIVER_OUT + 0.019;
    /** 副露带外沿：平放的牌要吃掉整个牌高。 */
    public static final double MELD_OUT = MELD_IN + TILE_H;

    // ================================================================
    // 手牌带（立牌）
    // ================================================================

    /** 手牌带内沿。 */
    public static final double BAND_IN = MELD_OUT + 0.0125;
    /** 手牌带外沿：立牌只吃牌厚。 */
    public static final double BAND_OUT = BAND_IN + TILE_T;

    /**
     * 最外圈桌沿宽度（装饰，不放牌）。
     *
     * <p><b>必须由手牌带外沿反推，不能写死数字</b>（S5）：以前这里是
     * {@code TABLE_HALF - 2.266 - 0.004}，2.266 是当时 {@link #BAND_OUT} 的值。
     * 一旦改牌厚 / 牌高 / 牌河行距，{@code BAND_OUT} 会动而桌沿不动，牌会压到桌沿上
     * 而没人报警。现在桌沿永远是"手牌带外沿到桌边"再收 4mm。</p>
     *
     * <p>声明顺序也有讲究：它依赖 {@link #BAND_OUT}，所以放在后面 —— Java 的简单名
     * 前向引用在初始化器里是非法的，写死数字当初大概就是为了绕开这一点。</p>
     */
    public static final double RIM = TABLE_HALF - BAND_OUT - 0.004;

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

    /** 座位离桌心的水平距离。站着打，不用坐姿。 */
    public static final double SEAT_R = 3.473;
    /**
     * 站姿视点高于桌面的距离。
     *
     * <p>原桌站姿眼高 1.62、桌面 0.85，相差 0.77。配合 {@link #SEAT_R} 得到约 32° 俯角，
     * 刚好是"低头看自己牌"的角度。</p>
     */
    public static final double EYE_ABOVE_TOP = 0.77;
    /** 视点离地高度。 */
    public static final double EYE_Y = TABLE_TOP_Y + EYE_ABOVE_TOP;

    // ================================================================
    // 派生量
    // ================================================================

    /** 手牌带中心半径。 */
    public static double bandCenter() {
        return (BAND_IN + BAND_OUT) / 2;
    }

    /** 副露带中心半径。 */
    public static double meldCenter() {
        return (MELD_IN + MELD_OUT) / 2;
    }

    /** 眼睛到自己手牌带的水平距离。 */
    public static double eyeToHandHorizontal() {
        return SEAT_R - bandCenter();
    }

    /** 14 张手牌在眼睛里占的水平张角（度）。 */
    public static double handSpanDegrees() {
        return Math.toDegrees(2 * Math.atan((HAND_SPAN / 2) / eyeToHandHorizontal()));
    }

    /** 视线压到桌面上的俯角（度）。 */
    public static double lookDownDegrees() {
        return Math.toDegrees(Math.atan(EYE_ABOVE_TOP / eyeToHandHorizontal()));
    }

    /**
     * 座位锚点：**坐下之后人就钉在这里**（C1 §6.6 的"锁定位置"）。
     *
     * <p>和 {@link #SEAT_R} 同一个来源 —— 布局按这个半径算张角，锁定按这个半径钉人，
     * 两边不会是两个数。坐标约定见 {@code Layout.wx/wz}：東 +X、南 +Z、西 −X、北 −Z。</p>
     *
     * @return {@code {dx, dz}}，相对桌心
     */
    public static double[] seatAnchor(int seat) {
        return switch (Math.floorMod(seat, 4)) {
            case 0 -> new double[] {SEAT_R, 0};
            case 1 -> new double[] {0, SEAT_R};
            case 2 -> new double[] {-SEAT_R, 0};
            default -> new double[] {0, -SEAT_R};
        };
    }
}
