package mahjong.mc.layout;

/**
 * 牌面 / 牌背 / 牌侧在图集里的位置。<b>纯数学，零 Minecraft 依赖</b>。
 *
 * <p>图集 2048² 的划分：</p>
 * <pre>
 *   桌面      (0,0)       512²     uv 0.0000–0.2500
 *   木料·上   (512,0)      64²     台面侧板 / 凸边
 *   底座木料  (576,0)      64²     底座 / 桌腿 / 束腰（和上面的木料不同色）
 *   金料      (512,64)     64²
 *   牌图      (0,512) 起   8 列 × 128×176：
 *        槽 0–33 = 34 种牌面，槽 34 = 牌背，槽 35 = 牌侧
 * </pre>
 *
 * <p>渲染器和离线预览都从这里取 UV，避免两边各写一份、改一处忘一处。</p>
 */
public final class TileAtlas {

    /** 图集边长。 */
    public static final int SIZE = 2048;
    /** 一块材质（木料 / 底座木料 / 金料）的边长。 */
    public static final int MAT = 64;
    /** 台面侧板 / 凸边的木料。 */
    public static final int WOOD_X = 512;
    public static final int WOOD_Y = 0;
    /** 底座 / 腿 / 束腰的木料（另一块色）。 */
    public static final int WOOD_BASE_X = 576;
    public static final int WOOD_BASE_Y = 0;
    /** 金料。 */
    public static final int GOLD_X = 512;
    public static final int GOLD_Y = 64;
    /** 一个牌面 / 牌背的像素尺寸。 */
    public static final int FACE_W = 128;
    public static final int FACE_H = 176;
    /** 牌图每行放几个。 */
    public static final int COLS = 8;
    /** 牌图区左上角。 */
    public static final int ORIGIN_X = 0;
    public static final int ORIGIN_Y = 512;
    /** 牌背、牌侧的槽位。 */
    public static final int BACK_SLOT = 34;
    public static final int SIDE_SLOT = 35;

    /** 牌种数量。 */
    public static final int KINDS = 34;

    /** 骰子面：6 张 64×64，放在图集 (1536,0) 起的横排。 */
    public static final int DICE_X0 = 1536;
    public static final int DICE_Y0 = 0;
    public static final int DICE_SIZE = 64;

    private TileAtlas() {
    }

    /** 骰子点数（1–6）在图集里的像素矩形。 */
    public static int[] diceRect(int value) {
        int x0 = DICE_X0 + (value - 1) * DICE_SIZE;
        return new int[] {x0, DICE_Y0, x0 + DICE_SIZE, DICE_Y0 + DICE_SIZE};
    }

    /** 牌种 → 槽位；看不见牌面的（kind &lt; 0）回落到牌背。 */
    public static int slot(int kind) {
        return (kind >= 0 && kind < KINDS) ? kind : BACK_SLOT;
    }

    /** 槽位在图集里的像素矩形 {@code {x0, y0, x1, y1}}。 */
    public static int[] rect(int slot) {
        int col = slot % COLS;
        int row = slot / COLS;
        int x0 = ORIGIN_X + col * FACE_W;
        int y0 = ORIGIN_Y + row * FACE_H;
        return new int[] {x0, y0, x0 + FACE_W, y0 + FACE_H};
    }

    /** 某个世界朝向该贴哪一面。 */
    public static Role role(PlacedTile tile, PlacedTile.Face dir) {
        if (tile.face() == dir) {
            // 关键：看不见的牌（kind = -1）连正面也贴牌背，站到别人身后也偷看不到
            return tile.revealed() ? Role.FRONT : Role.BACK;
        }
        if (opposite(tile.face()) == dir) {
            return Role.BACK;
        }
        return Role.SIDE;
    }

    /** 一面的角色。 */
    public enum Role {
        /** 牌面（34 种之一）。 */
        FRONT,
        /** 牌背（全局一张）。 */
        BACK,
        /** 牌侧（浅灰白）。 */
        SIDE
    }

    /** 取反方向。 */
    public static PlacedTile.Face opposite(PlacedTile.Face f) {
        return switch (f) {
            case UP -> PlacedTile.Face.DOWN;
            case DOWN -> PlacedTile.Face.UP;
            case EAST -> PlacedTile.Face.WEST;
            case WEST -> PlacedTile.Face.EAST;
            case SOUTH -> PlacedTile.Face.NORTH;
            case NORTH -> PlacedTile.Face.SOUTH;
        };
    }

    /**
     * 平放牌（{@code face = UP}）的顶面四角，按 <b>左下、右下、右上、左上</b> 排 ——
     * 正好对应 UV 的 {@code (u0,v1), (u1,v1), (u1,v0), (u0,v0)}。
     *
     * <p>方向由 {@link PlacedTile#faceDir()} 决定：牌面顶部指向哪，字就从哪边读正。
     * 盒子本身仍是轴对齐的，<b>只转贴图</b>。</p>
     *
     * @return {@code {{左下x,左下z}, {右下x,右下z}, {右上x,右上z}, {左上x,左上z}}}
     */
    public static double[][] topCorners(PlacedTile t, double x0, double z0, double x1, double z1) {
        double tx;
        double tz;
        double rx;
        double rz;
        switch (t.faceDir() & 3) {
            case 0 -> {
                tx = 1;
                tz = 0;
                rx = 0;
                rz = 1;
            }
            case 1 -> {
                tx = 0;
                tz = 1;
                rx = -1;
                rz = 0;
            }
            case 2 -> {
                tx = -1;
                tz = 0;
                rx = 0;
                rz = -1;
            }
            default -> {
                tx = 0;
                tz = -1;
                rx = 1;
                rz = 0;
            }
        }
        double hx = (x1 - x0) / 2;
        double hz = (z1 - z0) / 2;
        double cx = x0 + hx;
        double cz = z0 + hz;
        double ht = tx != 0 ? hx : hz;
        double hr = rx != 0 ? hx : hz;
        return new double[][] {
                {cx - tx * ht - rx * hr, cz - tz * ht - rz * hr},
                {cx - tx * ht + rx * hr, cz - tz * ht + rz * hr},
                {cx + tx * ht + rx * hr, cz + tz * ht + rz * hr},
                {cx + tx * ht - rx * hr, cz + tz * ht - rz * hr}};
    }
}
