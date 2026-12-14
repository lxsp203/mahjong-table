package mahjong.mc.layout;

/**
 * 图集分区：牌面 / 牌背 / 牌侧 / 桌面绒布 / 木料 / 木料·底座 / 金料 / 断面 / 阴影 / 骰子。
 * <b>纯数学，零 Minecraft 依赖</b>。
 *
 * <p>2048² 的划分（2026-12-08 重排：绒布从 512² 提到 1024²，木料从 64² 提到 256²）：</p>
 *
 * <pre>
 *   绒布      (0,0)        1024²   uv 0.0000–0.5000
 *   木料      (1024,0)      256²   4 m 一个周期（64 px/格）
 *   底座木料  (1280,0)      256²   同上，另一档色
 *   金料      (1024,256)     64²   竖向条纹：薄金件上下各一道高光
 *   断面·木   (1088,256)     64²   倒角专用：横向渐变（暗→亮），u 沿棱、v 跨棱
 *   断面·金   (1152,256)     64²
 *   阴影      (1024,320)    128²   径向 alpha，铺在地面上
 *   骰子      (1024,448)  6×64²
 *   牌图      (0,1024) 起   8 列 × 128×176：槽 0–33 牌面、34 牌背、35–37 牌身、38–39 庄牌
 *   开孔表层  (1024,1024) 起 8 列 × 128×176：34 张。两层槽壁共用同一套 UV
 * </pre>
 *
 * <p>渲染器、离线渲染、贴图生成器都从这里取 UV / 像素矩形，避免各写一份、改一处忘一处。
 * 上一次踩的坑就是这个：图集从 1024² 扩到 2048² 时渲染器里写死的 {@code 0.5} 没跟着改，
 * 木料采到透明区，整张桌体被 cutout 当镂空扔掉。</p>
 */
public final class TileAtlas {

    /** 图集边长。 */
    public static final int SIZE = 2048;
    /** 世界像素密度：1 格 = 64 px。木料 / 金料的平铺周期都由它推出来。 */
    public static final float PX_PER_BLOCK = 64f;

    // ---- 桌面（绒布）----
    public static final int FELT_X = 0;
    public static final int FELT_Y = 0;
    public static final int FELT_SIZE = 1024;

    // ---- 木料：台面侧板 / 凸边 ----
    public static final int WOOD_X = 1024;
    public static final int WOOD_Y = 0;
    public static final int WOOD_SIZE = 256;
    /** 木料一个平铺周期有多少格（256 px ÷ 64 px/格）。 */
    public static final float WOOD_PERIOD = WOOD_SIZE / PX_PER_BLOCK;

    // ---- 木料：底座 / 桌腿 / 束腰（另一档色）----
    public static final int WOOD_BASE_X = 1280;
    public static final int WOOD_BASE_Y = 0;
    public static final int WOOD_BASE_SIZE = 256;

    // ---- 金料 ----
    public static final int GOLD_X = 1024;
    public static final int GOLD_Y = 256;
    public static final int GOLD_SIZE = 64;
    public static final float GOLD_PERIOD = GOLD_SIZE / PX_PER_BLOCK;

    // ---- 断面（倒角 / 圆角专用）----
    public static final int TRIM_WOOD_X = 1088;
    public static final int TRIM_WOOD_Y = 256;
    public static final int TRIM_GOLD_X = 1152;
    public static final int TRIM_GOLD_Y = 256;
    public static final int TRIM_SIZE = 64;

    // ---- 地面软阴影 ----
    public static final int SHADOW_X = 1024;
    public static final int SHADOW_Y = 320;
    public static final int SHADOW_SIZE = 128;

    // ---- 骰子 ----
    public static final int DICE_X0 = 1024;
    public static final int DICE_Y0 = 448;
    public static final int DICE_SIZE = 64;

    // ---- 牌图 ----
    /** 一个牌面 / 牌背的像素尺寸。 */
    public static final int FACE_W = 128;
    public static final int FACE_H = 176;
    /** 牌图每行放几个。 */
    public static final int COLS = 8;
    /** 牌图区左上角。 */
    public static final int ORIGIN_X = 0;
    public static final int ORIGIN_Y = 1024;
    /** 牌种数量。 */
    public static final int KINDS = 34;
    /** 牌背、牌侧的槽位。 */
    public static final int BACK_SLOT = 34;
    public static final int SIDE_SLOT = 35;
    public static final int BACK_EDGE = 36;
    public static final int FACE_EDGE = 37;
    public static final int DEALER = 38;
    public static final int DEALER_SIDE = 39;
    /** 镂空的正面层在右下象限，与左下的 34 张完整牌面一一对应。 */
    public static final int SHELL = 40;
    public static final int GROOVE_RIM = SHELL + KINDS;
    public static final int GROOVE_WALL = GROOVE_RIM + KINDS;
    public static final int SLOT_COUNT = GROOVE_WALL + KINDS;

    public static float materialLight(int slot) {
        if (slot >= GROOVE_WALL) return .31f;
        if (slot >= GROOVE_RIM) return .59f;
        if (slot >= SHELL || slot < KINDS) return 1.075f;
        return 1;
    }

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
        int index = slot < SHELL ? slot : (slot - SHELL) % KINDS;
        int col = index % COLS + (slot >= SHELL ? COLS : 0);
        int row = index / COLS;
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
        /** 牌侧（浅玉白）。 */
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

    // ================================================================
    // UV 换算：世界尺寸 → 图集 UV
    // ================================================================

    /** 世界坐标（格）→ 图集 u（已折回指定区域）。 */
    public static float u(float world, int regionX, int regionSize) {
        float px = Math.floorMod(Math.round(world * PX_PER_BLOCK), regionSize);
        return (regionX + px) / (float) SIZE;
    }

    /** 世界坐标（格）→ 图集 v（已折回指定区域）。 */
    public static float v(float world, int regionY, int regionSize) {
        float px = Math.floorMod(Math.round(world * PX_PER_BLOCK), regionSize);
        return (regionY + px) / (float) SIZE;
    }

    /** 桌面：世界坐标 → 绒布区域的图集 UV（不是 0..1，已经带上区域偏移）。 */
    public static float feltU(float world) {
        float t = (world + (float) TableGeom.TABLE_HALF) / (float) TableGeom.TABLE_SIZE;
        return (FELT_X + t * (FELT_SIZE - 1)) / (float) SIZE;
    }

    /** 桌面：世界坐标 → 绒布区域的图集 UV。 */
    public static float feltV(float world) {
        float t = (world + (float) TableGeom.TABLE_HALF) / (float) TableGeom.TABLE_SIZE;
        return (FELT_Y + t * (FELT_SIZE - 1)) / (float) SIZE;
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
