package mahjong.mc.layout;

/**
 * 牌面 / 牌背 / 牌侧在图集里的位置。<b>纯数学，零 Minecraft 依赖</b>。
 *
 * <p>图集 2048² 的划分：</p>
 * <pre>
 *   桌面  (0,0)      512²     uv 0.0000–0.2500
 *   木料  (512,0)     64²
 *   金料  (512,64)    64²
 *   牌图  (0,512) 起   8 列 × 128×176：
 *        槽 0–33 = 34 种牌面，槽 34 = 牌背，槽 35 = 牌侧
 * </pre>
 *
 * <p>渲染器和离线预览都从这里取 UV，避免两边各写一份、改一处忘一处。</p>
 */
public final class TileAtlas {

    /** 图集边长。 */
    public static final int SIZE = 2048;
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

    private TileAtlas() {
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
}
