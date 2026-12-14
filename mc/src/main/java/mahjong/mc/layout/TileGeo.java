package mahjong.mc.layout;

/** 静止牌与飞牌共用的双层牌体，局部 +Z 指向牌面，+Y 指向字头。 */
public final class TileGeo {

    /** 牌棱倒角（格）。12.5 cm 的牌上 6 mm，和真牌的比例接近。 */
    public static final float BEVEL = 0.006f;

    /** 色料比表面低 1.4 mm。表层只在笔画处开口，遮挡关系随视角变化。 */
    public static final float ENGRAVING = .0014f;
    private static final float CORNER = .010f;
    // 从下边向右绕一圈。相邻边在四个角各切掉一个三角形。
    private static final int[] X = {-1, 1, 1, 1, 1, -1, -1, -1};
    private static final int[] Y = {-1,-1,-1, 1, 1,  1,  1, -1};

    private TileGeo() {
    }

    /** 接面的地方：槽位 + 四个世界坐标角 + 世界法线。 */
    public interface Sink {
        default boolean engraved() { return true; }
        void quad(int slot,
                  float x0, float y0, float z0,
                  float x1, float y1, float z1,
                  float x2, float y2, float z2,
                  float x3, float y3, float z3,
                  float nx, float ny, float nz);
    }

    /**
     * 画一张牌。
     *
     * @param t     牌位（y 是相对绒布面的）
     * @param baseY 绒布面的世界高度（{@link TableGeom#TABLE_TOP_Y}）
     */
    public static void emit(PlacedTile t, float baseY, Sink sink) {
        emit(t, baseY, sink, false);
    }

    /** 独立于手牌和差分动画的红漆庄牌，靠近庄家手牌带左侧。 */
    public static PlacedTile dealer(int seat) {
        double[] axis = TableGeom.seatAnchor(seat);
        double x = axis[0] / TableGeom.SEAT_R, z = axis[1] / TableGeom.SEAT_R;
        return new PlacedTile(-1, 2.05*x - 1.16*z, .084, 2.05*z + 1.16*x,
                x == 0 ? .164 : .092, .168, x == 0 ? .092 : .164,
                Layout.outward(seat), PlacedTile.Zone.HAND, 0);
    }

    public static void emitDealer(PlacedTile marker, float baseY, Sink sink) {
        emit(marker, baseY, sink, true);
    }

    private static void emit(PlacedTile t, float baseY, Sink sink, boolean marker) {
        float cx = (float) t.cx();
        float cz = (float) t.cz();
        float cy = baseY + (float) t.cy();

        float hx = (float) t.sx() / 2;
        float hy = (float) t.sy() / 2;
        float hz = (float) t.sz() / 2;

        float[] ax;
        float[] ay;
        float[] az;
        float lhx;
        float lhy;
        float lhz;
        switch (t.face()) {
            case UP, DOWN -> {
                int dir = t.faceDir() & 3;
                // 和 TileAtlas.topCorners 同一套：dir = 牌面顶部朝 +X / +Z / −X / −Z
                ax = switch (dir) {
                    case 0 -> new float[] {0, 0, 1};
                    case 1 -> new float[] {-1, 0, 0};
                    case 2 -> new float[] {0, 0, -1};
                    default -> new float[] {1, 0, 0};
                };
                ay = switch (dir) {
                    case 0 -> new float[] {1, 0, 0};
                    case 1 -> new float[] {0, 0, 1};
                    case 2 -> new float[] {-1, 0, 0};
                    default -> new float[] {0, 0, -1};
                };
                az = t.face() == PlacedTile.Face.UP
                        ? new float[] {0, 1, 0} : new float[] {0, -1, 0};
                if (t.face() == PlacedTile.Face.DOWN) {
                    ax[0] = -ax[0];
                    ax[2] = -ax[2];
                }
                // 牌的局部坐标永远是「X = 牌宽（128 px）、Y = 牌高（176 px）」；
                // 平放时只是把这两根轴转到世界上（ax/ay），**不能**拿世界 AABB 的
                // hx/hz 直接当局部半宽 —— 东/西两家把长边放在 X 上，那样会把
                // 牌的长宽对调：牌墙四面横躺、相邻两墩互相压进去，东/西牌河也横躺。
                // 2026-12-09 修。
                float shortHalf = Math.min(hx, hz);
                float longHalf = Math.max(hx, hz);
                lhx = shortHalf;
                lhy = longHalf;
                lhz = hy;
            }
            case EAST -> {
                ax = new float[] {0, 0, -1};
                ay = new float[] {0, 1, 0};
                az = new float[] {1, 0, 0};
                lhx = hz;
                lhy = hy;
                lhz = hx;
            }
            case WEST -> {
                ax = new float[] {0, 0, 1};
                ay = new float[] {0, 1, 0};
                az = new float[] {-1, 0, 0};
                lhx = hz;
                lhy = hy;
                lhz = hx;
            }
            case SOUTH -> {
                ax = new float[] {1, 0, 0};
                ay = new float[] {0, 1, 0};
                az = new float[] {0, 0, 1};
                lhx = hx;
                lhy = hy;
                lhz = hz;
            }
            default -> {
                ax = new float[] {-1, 0, 0};
                ay = new float[] {0, 1, 0};
                az = new float[] {0, 0, -1};
                lhx = hx;
                lhy = hy;
                lhz = hz;
            }
        }

        float b = Math.min(BEVEL, Math.min(lhx, lhy) * 0.12f);
        float ix = lhx - b, iy = lhy - b;
        float front = lhz - b, rear = -front;
        float join = -lhz * .39f;
        float cut = Math.min(CORNER, b * 1.8f);
        int art = t.revealed() ? TileAtlas.slot(t.kind()) : TileAtlas.BACK_SLOT;
        int back = marker ? TileAtlas.DEALER : TileAtlas.BACK_SLOT;
        if (marker) art = back;
        int base = marker ? TileAtlas.DEALER_SIDE : TileAtlas.BACK_EDGE;
        int side = marker ? TileAtlas.DEALER_SIDE : TileAtlas.SIDE_SLOT;
        int bevel = marker ? TileAtlas.DEALER_SIDE : TileAtlas.FACE_EDGE;
        // 每圈 8 个面。四个斜角贯穿两层，前后两道圆边各收至矩形贴图。
        for (int i = 0; i < 8; i++) {
            int j = (i + 1) & 7;
            float x0 = X[i] * (lhx - ((i & 2) == 0 ? cut : 0));
            float y0 = Y[i] * (lhy - ((i & 2) == 0 ? 0 : cut));
            float x1 = X[j] * (lhx - ((j & 2) == 0 ? cut : 0));
            float y1 = Y[j] * (lhy - ((j & 2) == 0 ? 0 : cut));
            float nx = (X[i] + X[j]) * .5f, ny = (Y[i] + Y[j]) * .5f;
            float ax0 = X[i]*ix, ay0 = Y[i]*iy, ax1 = X[j]*ix, ay1 = Y[j]*iy;
            float slope = (i & 1) == 0 ? 1 : (2*b - cut) / b;
            emit(sink, base, cx, cy, cz, ax, ay, az, nx, ny, -slope,
                    ax0,ay0,-lhz, ax1,ay1,-lhz, x1,y1,rear, x0,y0,rear);
            emit(sink, base, cx, cy, cz, ax, ay, az, nx, ny, 0,
                    x0,y0,rear, x1,y1,rear, x1,y1,join, x0,y0,join);
            emit(sink, side, cx, cy, cz, ax, ay, az, nx, ny, 0,
                    x0,y0,join, x1,y1,join, x1,y1,front, x0,y0,front);
            emit(sink, bevel, cx, cy, cz, ax, ay, az, nx, ny, slope,
                    x0,y0,front, x1,y1,front, ax1,ay1,lhz, ax0,ay0,lhz);
        }
        emit(sink, back, cx, cy, cz, ax, ay, az, 0, 0, -1,
                ix,-iy,-lhz, -ix,-iy,-lhz, -ix,iy,-lhz, ix,iy,-lhz);
        boolean carved = art != back && sink.engraved();
        float bed = carved ? lhz - ENGRAVING : lhz;
        emit(sink, art, cx, cy, cz, ax, ay, az, 0, 0, 1,
                -ix,-iy,bed, ix,-iy,bed, ix,iy,bed, -ix,iy,bed);
        if (carved) {
            // 从槽底到表面复用两道深浅不同的轮廓。斜看时先见槽壁，避免露白。
            float wall = bed + ENGRAVING / 3, rim = lhz - ENGRAVING / 3;
            emit(sink, TileAtlas.GROOVE_WALL + art, cx, cy, cz, ax, ay, az, 0, 0, 1,
                    -ix,-iy,wall, ix,-iy,wall, ix,iy,wall, -ix,iy,wall);
            emit(sink, TileAtlas.GROOVE_RIM + art, cx, cy, cz, ax, ay, az, 0, 0, 1,
                    -ix,-iy,rim, ix,-iy,rim, ix,iy,rim, -ix,iy,rim);
            emit(sink, TileAtlas.SHELL + art, cx, cy, cz, ax, ay, az, 0, 0, 1,
                    -ix,-iy,lhz, ix,-iy,lhz, ix,iy,lhz, -ix,iy,lhz);
        }
    }

    /** 一个局部面：法线转到世界，12 个局部角也转过去，交给 sink。 */
    private static void emit(Sink sink, int slot,
                             float cx, float cy, float cz,
                             float[] ax, float[] ay, float[] az,
                             float lnx, float lny, float lnz,
                             float x0, float y0, float z0,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3) {
        float nx = ax[0] * lnx + ay[0] * lny + az[0] * lnz;
        float ny = ax[1] * lnx + ay[1] * lny + az[1] * lnz;
        float nz = ax[2] * lnx + ay[2] * lny + az[2] * lnz;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        nx /= len;
        ny /= len;
        nz /= len;
        sink.quad(slot,
                cx + ax[0] * x0 + ay[0] * y0 + az[0] * z0,
                cy + ax[1] * x0 + ay[1] * y0 + az[1] * z0,
                cz + ax[2] * x0 + ay[2] * y0 + az[2] * z0,
                cx + ax[0] * x1 + ay[0] * y1 + az[0] * z1,
                cy + ax[1] * x1 + ay[1] * y1 + az[1] * z1,
                cz + ax[2] * x1 + ay[2] * y1 + az[2] * z1,
                cx + ax[0] * x2 + ay[0] * y2 + az[0] * z2,
                cy + ax[1] * x2 + ay[1] * y2 + az[1] * z2,
                cz + ax[2] * x2 + ay[2] * y2 + az[2] * z2,
                cx + ax[0] * x3 + ay[0] * y3 + az[0] * z3,
                cy + ax[1] * x3 + ay[1] * y3 + az[1] * z3,
                cz + ax[2] * x3 + ay[2] * y3 + az[2] * z3,
                nx, ny, nz);
    }
}
