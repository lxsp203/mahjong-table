package mahjong.mc.layout;

/**
 * 一张牌的几何：<b>盒体 + 牌面那一侧的四条倒角</b>。纯数学、零 Minecraft 依赖。
 *
 * <h2>为什么要倒角</h2>
 *
 * <p>方块实体渲染不经过原版的 AO，6 面直角的盒子摆在一起就是"一副纸牌"。把牌面那一侧的
 * 四条棱各切 6 mm，每条棱就多出一条法线不同的窄面 —— 配合渲染器的逐面明暗，厚度立刻读得出来，
 * 相邻牌之间也会自然出现一道细缝（真牌本来也有）。</p>
 *
 * <h2>为什么单独抽出来</h2>
 *
 * <p>游戏渲染器要"零分配"地画 136 张牌，离线渲染器要把同一批面喂进软光栅。两边的局部几何
 * 必须是同一份 —— 否则又是一个"预览好看、游戏里不对"的坑（这项目已经踩过一次）。</p>
 *
 * <p>做法：把牌看成局部坐标系里的一个盒子（<b>+Z = 牌面朝向</b>），所有面在局部坐标里写死；
 * 六种朝向只是三根轴不同。{@link Sink#quad} 收到的是 12 个<b>世界坐标</b>和一个图集槽位。</p>
 */
public final class TileGeo {

    /** 牌棱倒角（格）。12.5 cm 的牌上 6 mm，和真牌的比例接近。 */
    public static final float BEVEL = 0.006f;

    private TileGeo() {
    }

    /** 接面的地方：槽位 + 四个世界坐标角 + 世界法线。 */
    public interface Sink {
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
        float ihx = lhx - b;
        float ihy = lhy - b;
        float ez = lhz - b;

        int art = TileAtlas.role(t, t.face()) == TileAtlas.Role.FRONT
                ? TileAtlas.slot(t.kind()) : TileAtlas.BACK_SLOT;
        int side = TileAtlas.SIDE_SLOT;
        int back = TileAtlas.BACK_SLOT;

        // 背面（−Z）
        emit(sink, back, cx, cy, cz, ax, ay, az, 0, 0, -1,
                -lhx, -lhy, -lhz, lhx, -lhy, -lhz, lhx, lhy, -lhz, -lhx, lhy, -lhz);
        // 四个侧面：从 −Z 到 ez
        emit(sink, side, cx, cy, cz, ax, ay, az, 1, 0, 0,
                lhx, -lhy, -lhz, lhx, lhy, -lhz, lhx, lhy, ez, lhx, -lhy, ez);
        emit(sink, side, cx, cy, cz, ax, ay, az, -1, 0, 0,
                -lhx, -lhy, -lhz, -lhx, lhy, -lhz, -lhx, lhy, ez, -lhx, -lhy, ez);
        emit(sink, side, cx, cy, cz, ax, ay, az, 0, 1, 0,
                -lhx, lhy, -lhz, lhx, lhy, -lhz, lhx, lhy, ez, -lhx, lhy, ez);
        emit(sink, side, cx, cy, cz, ax, ay, az, 0, -1, 0,
                -lhx, -lhy, -lhz, lhx, -lhy, -lhz, lhx, -lhy, ez, -lhx, -lhy, ez);
        // 牌面（内缩 b）
        emit(sink, art, cx, cy, cz, ax, ay, az, 0, 0, 1,
                -ihx, -ihy, lhz, ihx, -ihy, lhz, ihx, ihy, lhz, -ihx, ihy, lhz);
        // 四条倒角：外侧棱（z = ez）→ 牌面边（z = lhz）
        emit(sink, side, cx, cy, cz, ax, ay, az, 1, 0, 1,
                lhx, -lhy, ez, lhx, lhy, ez, ihx, ihy, lhz, ihx, -ihy, lhz);
        emit(sink, side, cx, cy, cz, ax, ay, az, -1, 0, 1,
                -lhx, lhy, ez, -lhx, -lhy, ez, -ihx, -ihy, lhz, -ihx, ihy, lhz);
        emit(sink, side, cx, cy, cz, ax, ay, az, 0, 1, 1,
                lhx, lhy, ez, -lhx, lhy, ez, -ihx, ihy, lhz, ihx, ihy, lhz);
        emit(sink, side, cx, cy, cz, ax, ay, az, 0, -1, 1,
                -lhx, -lhy, ez, lhx, -lhy, ez, ihx, -ihy, lhz, -ihx, -ihy, lhz);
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
