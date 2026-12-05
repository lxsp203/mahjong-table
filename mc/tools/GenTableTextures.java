import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TileAtlas;
import mahjong.mc.layout.UiTheme;

/**
 * 生成牌桌贴图（B/C 的 C 组）。
 *
 * <h2>为什么分区不手画</h2>
 * <p>桌面上的手牌带 / 副露区 / 牌河 / 牌墙环，<b>全部由 {@link TableGeom} 的常量算出来</b>，
 * 和 {@code Layout} 用的是同一份数字。改任何一个尺寸，重跑 {@code gen-textures.bat}
 * 贴图就跟着变 —— <b>贴图和布局在结构上不可能对不上</b>。</p>
 *
 * <h2>这一版加了什么（2026-12-04）</h2>
 * <ul>
 *   <li>绒布：更深的墨绿 + 双层织纹 + 细噪点 + 径向暗角；</li>
 *   <li>分区：2px 格位线（原来 1px、对比 3.5%，远处必被滤掉）+ 牌河金框 + 14 格短标尺；</li>
 *   <li>三条金线：墙环内、墙环外、手牌带外；</li>
 *   <li>中央玉璧：金环 + 方孔 + 四向金点（不是原来的十字）；</li>
 *   <li>四角祥云：双层描边（暗影 + 金线），更粗；</li>
 *   <li>木料：可平铺的竖纹（不再每格一道亮边，S6）；金料：拉丝高光；</li>
 *   <li>牌面 / 牌背 / 牌侧 / 骰子交给 {@link TileArt}（玉石）。</li>
 * </ul>
 *
 * <p>产出：{@code table_atlas.png}（2048²）、{@code docs/table-zones-debug.png}、
 * {@code docs/tiles-faces.png}、{@code docs/tiles-24x33.png}。</p>
 */
public final class GenTableTextures {

    private static final int TOP = 512;
    private static final int WOOD = 64;
    /** 相对 256 基准的缩放，用来放像素级的细节（字体、线宽、边距）。 */
    private static final double SCALE = TOP / 256.0;
    /** 每格多少像素。 */
    private static final double PX_PER_BLOCK = TOP / TableGeom.TABLE_SIZE;

    // ---- 木料（可平铺的深紫檀） ----
    // 主色 / 暗色可以用 -Dwood.mid / -Dwood.dark 覆盖，只为试色：
    //   java -Dwood.mid=0x5A2A22 -Dwood.dark=0x321410 GenTableTextures out/variants/zitan
    private static final int W_DARK = Integer.getInteger("wood.dark", 0x2E100C);
    private static final int W_MID = Integer.getInteger("wood.mid", 0x5E2A1E);

    // ---- 底座木料（底座 / 桌腿 / 束腰）：比紫檀更深一档，上下分开 ----
    private static final int WB_DARK = Integer.getInteger("wood.base.dark", 0x1E130B);
    private static final int WB_MID = Integer.getInteger("wood.base.mid", 0x3A2A1C);

    // ---- 金线（和 UiTheme 同一份金色） ----
    private static final int GOLD = UiTheme.GOLD;
    private static final int GOLD_HI = 0xE8CE94;
    private static final int GOLD_MID = 0xA8884A;

    // ---- 绒布：比 UI 的 FELT 更深，玉牌放上去才立得住 ----
    private static final int F_MID = 0x17503F;

    // 分区编号
    private static final byte Z_EMPTY = 0;
    private static final byte Z_CENTER = 1;
    private static final byte Z_WALL = 2;
    private static final byte Z_RIVER = 3;
    private static final byte Z_BAND = 4;
    private static final byte Z_RIM = 5;
    private static final byte Z_MELD = 6;

    /** 手牌带的名义半宽（14 格位）。 */
    private static final double HAND_HALF = TableGeom.HAND_SPAN / 2;
    /** 牌河的名义半宽（6 列）。 */
    private static final double RIVER_HALF = TableGeom.RIVER_COLS * TableGeom.TILE_W / 2;

    private GenTableTextures() {
    }

    public static void main(String[] args) throws Exception {
        // 带参数 = 试色模式：只把图集写到指定目录，不动仓库里的真图集和 docs。
        boolean variant = args.length > 0;
        File dir = variant
                ? new File(args[0])
                : new File("src/main/resources/assets/mahjong/textures/block");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir.getAbsolutePath());
        }
        ImageIO.write(atlas(), "PNG", new File(dir, "table_atlas.png"));
        if (variant) {
            System.out.println("写出 " + new File(dir, "table_atlas.png").getPath()
                    + "（试色：木料 " + String.format("%06X / %06X", W_MID, W_DARK) + "）");
            return;
        }

        File docs = new File("docs");
        if (!docs.isDirectory() && !docs.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + docs.getAbsolutePath());
        }
        ImageIO.write(zoneDebug(), "PNG", new File(docs, "table-zones-debug.png"));
        TileArt.writeSheets(docs);

        System.out.println("写出 table_atlas.png (" + TileAtlas.SIZE + "²) 到 " + dir.getAbsolutePath());
        System.out.println("写出 docs/table-zones-debug.png（高饱和分区图）");
        System.out.println("写出 docs/tiles-faces.png（36 张 1:1）与 docs/tiles-24x33.png（验收尺寸）");
        System.out.printf("每格 %.1f px；墙环 %.0f~%.0f px，牌河 %.0f~%.0f px，手牌带 %.0f~%.0f px%n",
                PX_PER_BLOCK,
                TableGeom.WALL_IN * PX_PER_BLOCK, TableGeom.WALL_OUT * PX_PER_BLOCK,
                TableGeom.RIVER_IN * PX_PER_BLOCK, TableGeom.RIVER_OUT * PX_PER_BLOCK,
                TableGeom.BAND_IN * PX_PER_BLOCK, TableGeom.BAND_OUT * PX_PER_BLOCK);
    }

    // ================================================================
    // 桌面
    // ================================================================

    private static BufferedImage top() {
        BufferedImage img = new BufferedImage(TOP, TOP, BufferedImage.TYPE_INT_ARGB);

        // 1. 每个像素属于哪个区
        byte[] zone = new byte[TOP * TOP];
        for (int py = 0; py < TOP; py++) {
            double wz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            for (int px = 0; px < TOP; px++) {
                double wx = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                zone[py * TOP + px] = classify(wx, wz);
            }
        }

        // 2. 底色：绒布（外圈的木料会被 3D 凸边盖住，但仍要铺满，防漏底）
        double cx = TOP / 2.0;
        for (int py = 0; py < TOP; py++) {
            for (int px = 0; px < TOP; px++) {
                byte z = zone[py * TOP + px];
                img.setRGB(px, py, z == Z_RIM ? woodAt(px, py) : feltFor(z, px, py, cx));
            }
        }

        // 3. 格位线（2px）+ 牌河金框
        gridLines(img, zone);
        riverFrames(img, zone);

        // 4. 区界凹槽
        borders(img, zone);

        // 5. 三条金线（半透明金要"混合进"底图，不能把 alpha 写进图集 ——
        //    entityCutout 会把半透明像素当镂空）
        squareRing(img, TableGeom.WALL_IN - 0.018, 1, GOLD, 0.42);
        squareRing(img, TableGeom.WALL_OUT + 0.018, 1, GOLD, 0.42);
        squareRing(img, TableGeom.BAND_OUT + 0.006, 1, GOLD, 0.60);

        // 6. 中央玉璧 + 7. 四角祥云
        medallion(img);
        cornerClouds(img);

        return img;
    }

    /** 判断一个世界坐标点属于哪个区。 */
    private static byte classify(double x, double z) {
        double ring = Math.max(Math.abs(x), Math.abs(z));
        if (ring <= TableGeom.WALL_IN) {
            return Z_CENTER;
        }
        if (ring <= TableGeom.WALL_OUT) {
            return Z_WALL;
        }
        for (int seat = 0; seat < 4; seat++) {
            double[] ar = toSeat(seat, x, z);
            double along = ar[0];
            double r = ar[1];
            if (r >= TableGeom.BAND_IN && r <= TableGeom.BAND_OUT && Math.abs(along) <= HAND_HALF) {
                return Z_BAND;
            }
            if (r >= TableGeom.MELD_IN && r <= TableGeom.MELD_OUT && Math.abs(along) <= HAND_HALF) {
                return Z_MELD;
            }
            if (r >= TableGeom.RIVER_IN && r <= TableGeom.RIVER_OUT && Math.abs(along) <= RIVER_HALF) {
                return Z_RIVER;
            }
        }
        return ring > TableGeom.BAND_OUT ? Z_RIM : Z_EMPTY;
    }

    /** 世界坐标 → 这个座位的 (along, r)。与 {@code Layout.wx/wz} 同一套约定。 */
    private static double[] toSeat(int seat, double x, double z) {
        return switch (seat) {
            case 0 -> new double[] {z, x};
            case 1 -> new double[] {-x, z};
            case 2 -> new double[] {-z, -x};
            default -> new double[] {x, -z};
        };
    }

    /** 各区的绒布底色：中央压暗、牌河提亮、手牌带再亮一点，靠明度区分。 */
    private static int feltFor(byte zone, int px, int py, double cx) {
        int base = switch (zone) {
            case Z_CENTER -> -9;
            case Z_WALL -> -3;
            case Z_RIVER -> 8;
            case Z_MELD -> 6;
            case Z_BAND -> 12;
            default -> 0;
        };

        double dx = (px - cx) / cx;
        double dy = (py - cx) / cx;
        double d = Math.min(1.0, Math.sqrt(dx * dx + dy * dy) / 1.24);

        // 两层织纹：1px 的交错 + 5px 的正纹，最后叠一点伪随机。
        // 第一版 2px/±3 在 512² 上会变成一张很显眼的"方格纸"，所以把对比降到 ±1。
        int weave = ((px + py) & 1) == 0 ? 1 : -1;
        int weave2 = ((px / 5 - py / 5) % 2 == 0) ? 1 : 0;
        int noise = (((px * 73856093) ^ (py * 19349663)) & 7) - 3;
        int v = base + weave + weave2 + noise + 1
                + (int) Math.round(-30 * Math.pow(d, 1.15));

        // 手牌带 / 副露带：靠副露那一端（along 为负）偏暖，暗示副露从右端长出来
        if (zone == Z_BAND || zone == Z_MELD) {
            double x = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            double z = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            double along = Math.abs(x) > Math.abs(z)
                    ? (x > 0 ? z : -z)
                    : (z > 0 ? -x : x);
            double warmth = Math.max(0, Math.min(1, -along / HAND_HALF));
            int rgb = shade(F_MID, v + (int) (warmth * 6));
            int r = Math.min(255, ((rgb >> 16) & 0xFF) + (int) (warmth * 22));
            int b = Math.max(0, (rgb & 0xFF) - (int) (warmth * 14));
            return 0xFF000000 | (r << 16) | (((rgb >> 8) & 0xFF) << 8) | b;
        }

        return shade(F_MID, v);
    }

    /**
     * 格位线：牌河 6×4、手牌带 14 格、副露带。
     *
     * <p>这一版从 1px/对比 −9 改成 <b>2px/对比 −22</b>：102.4 px 一格、每格位 12.8px，
     * 1px 的 3.5% 明度差在远处会被 mipmap 直接吃掉（M5 的真实原因）。</p>
     */
    private static void gridLines(BufferedImage img, byte[] zone) {
        double line = 1.6 / PX_PER_BLOCK;
        for (int py = 0; py < TOP; py++) {
            for (int px = 0; px < TOP; px++) {
                byte z = zone[py * TOP + px];
                if (z != Z_RIVER && z != Z_BAND && z != Z_MELD) {
                    continue;
                }
                double x = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                double zz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                boolean onLine = false;
                boolean tick = false;
                for (int seat = 0; seat < 4 && !onLine; seat++) {
                    double[] ar = toSeat(seat, x, zz);
                    double along = ar[0];
                    double r = ar[1];

                    if (z == Z_RIVER && Math.abs(along) <= RIVER_HALF
                            && r >= TableGeom.RIVER_IN && r <= TableGeom.RIVER_OUT) {
                        double a = along / TableGeom.TILE_W;
                        onLine = Math.abs(a - Math.rint(a)) * TableGeom.TILE_W < line;
                        double b = (r - TableGeom.RIVER_IN) / TableGeom.RIVER_ROW_STEP;
                        onLine |= Math.abs(b - Math.rint(b)) * TableGeom.RIVER_ROW_STEP < line;
                    } else if (z == Z_BAND && Math.abs(along) <= HAND_HALF
                            && r >= TableGeom.BAND_IN && r <= TableGeom.BAND_OUT) {
                        // 手牌带只在**外沿 5px** 画短标尺；整条带被牌盖住，画满反而脏
                        if (r > TableGeom.BAND_OUT - 0.05) {
                            double a = along / TableGeom.TILE_W;
                            tick = Math.abs(a - Math.rint(a)) * TableGeom.TILE_W < line;
                        }
                    } else if (z == Z_MELD && Math.abs(along) <= HAND_HALF
                            && r >= TableGeom.MELD_IN && r <= TableGeom.MELD_OUT) {
                        if (r < TableGeom.MELD_IN + 0.04) {
                            double a = along / (TableGeom.TILE_W * 3);
                            tick = Math.abs(a - Math.rint(a)) * TableGeom.TILE_W * 3 < line * 1.4;
                        }
                    }
                }
                if (onLine) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -22));
                } else if (tick) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -16));
                }
            }
        }
    }

    /** 每个座位的牌河四周围一条 1px 金线（和格位线一起看，像一块"牌河垫"）。 */
    private static void riverFrames(BufferedImage img, byte[] zone) {
        double t = 1.4 / PX_PER_BLOCK;
        for (int py = 0; py < TOP; py++) {
            for (int px = 0; px < TOP; px++) {
                if (zone[py * TOP + px] != Z_RIVER) {
                    continue;
                }
                double x = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                double zz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                for (int seat = 0; seat < 4; seat++) {
                    double[] ar = toSeat(seat, x, zz);
                    double along = ar[0];
                    double r = ar[1];
                    if (Math.abs(along) > RIVER_HALF || r < TableGeom.RIVER_IN
                            || r > TableGeom.RIVER_OUT) {
                        continue;
                    }
                    boolean edge = Math.abs(Math.abs(along) - RIVER_HALF) < t
                            || Math.abs(r - TableGeom.RIVER_IN) < t
                            || Math.abs(r - TableGeom.RIVER_OUT) < t;
                    if (edge) {
                        img.setRGB(px, py, blend(img.getRGB(px, py), GOLD, 0.45));
                    }
                }
            }
        }
    }

    /** 区与区的交界画一条 2px 暗线 + 内侧 1px 亮线（凹槽）。 */
    private static void borders(BufferedImage img, byte[] zone) {
        for (int py = 0; py < TOP; py++) {
            for (int px = 0; px < TOP; px++) {
                byte z = zone[py * TOP + px];
                boolean edge = false;
                if (px + 1 < TOP && zone[py * TOP + px + 1] != z) {
                    edge = true;
                }
                if (py + 1 < TOP && zone[(py + 1) * TOP + px] != z) {
                    edge = true;
                }
                if (edge) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -26));
                }
            }
        }
        for (int py = 2; py < TOP - 2; py++) {
            for (int px = 2; px < TOP - 2; px++) {
                byte z = zone[py * TOP + px];
                if (zone[(py - 2) * TOP + px] != z || zone[py * TOP + px - 2] != z) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), 9));
                }
            }
        }
    }

    /**
     * 中央玉璧：外圈淡金 + 玉盘 + 方孔 + 四向金点。
     *
     * <p>刻意留出 r=70px 以外的空白 —— 东南西北四个方位字是运行时画的，
     * 中心只做"印章"感的图案，不抢字。</p>
     */
    private static void medallion(BufferedImage img) {
        int c = TOP / 2;
        ringCircle(img, c, c, 66, 1, GOLD, 0.30);

        fillCircle(img, c, c, 46, shade(F_MID, -18));
        ringCircle(img, c, c, 46, 3, GOLD, 1.0);
        ringCircle(img, c, c, 40, 1, GOLD_HI, 0.55);

        // 方孔
        for (int y = c - 11; y <= c + 11; y++) {
            for (int x = c - 11; x <= c + 11; x++) {
                img.setRGB(x, y, shade(F_MID, -28));
            }
        }
        box(img, c - 11, c - 11, c + 11, c + 11, GOLD);
        box(img, c - 10, c - 10, c + 10, c + 10, shade(F_MID, -22));

        // 四向金点
        int[][] dirs = {{0, -60}, {60, 0}, {0, 60}, {-60, 0}};
        for (int[] d : dirs) {
            fillCircle(img, c + d[0], c + d[1], 3, GOLD);
        }
    }

    /**
     * 四角金云纹：暗影 + 金线两层，位置在空绒布上（r≈1.36 格、45°）。
     */
    private static void cornerClouds(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int half = TOP / 2;
        int off = (int) Math.round(1.36 * PX_PER_BLOCK);
        double size = 0.32 * PX_PER_BLOCK;

        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                cloud(g, half + sx * off, half + sy * off, size, 4.2f, alpha(0x1E2C24, 90));
            }
        }
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                cloud(g, half + sx * off, half + sy * off, size, 2.4f, alpha(GOLD, 210));
            }
        }
        g.dispose();
    }

    /**
     * 一朵"如意云"：三个云头 + 一条波浪云脚 + 两端卷尾。
     *
     * <p>第一版用三个椭圆拼，缩小后读起来像"88"；这一版是一条连续的曲线，
     * 云头在上、卷尾在两侧，30px 左右能看出是云。</p>
     */
    private static void cloud(Graphics2D g, double cx, double cy, double r,
                              float width, int rgb) {
        g.setColor(new Color(rgb, true));
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Double();
        // 云脚
        p.moveTo(cx - r * 1.15, cy + r * 0.20);
        p.curveTo(cx - r * 0.80, cy + r * 0.62, cx - r * 0.30, cy + r * 0.62,
                cx - r * 0.05, cy + r * 0.18);
        p.curveTo(cx + r * 0.20, cy - r * 0.20, cx + r * 0.78, cy - r * 0.20,
                cx + r * 1.15, cy + r * 0.20);
        // 三个云头
        p.moveTo(cx - r * 0.62, cy + r * 0.10);
        p.curveTo(cx - r * 0.98, cy - r * 0.72, cx - r * 0.22, cy - r * 1.02,
                cx - r * 0.02, cy - r * 0.30);
        p.curveTo(cx + r * 0.18, cy - r * 1.06, cx + r * 0.98, cy - r * 0.55,
                cx + r * 0.62, cy + r * 0.10);
        g.draw(p);
        // 两端的卷尾
        g.draw(new Arc2D.Double(cx - r * 1.45, cy - r * 0.18, r * 0.62, r * 0.62,
                70, 230, Arc2D.OPEN));
        g.draw(new Arc2D.Double(cx + r * 0.83, cy - r * 0.18, r * 0.62, r * 0.62,
                120, 230, Arc2D.OPEN));
    }

    // ================================================================
    // 小工具
    // ================================================================

    private static int alpha(int rgb, int a) {
        return ((a & 0xFF) << 24) | (rgb & 0x00FFFFFF);
    }

    private static int blend(int dst, int src, double t) {
        int r = (int) Math.round(((dst >> 16) & 0xFF) * (1 - t) + ((src >> 16) & 0xFF) * t);
        int g = (int) Math.round(((dst >> 8) & 0xFF) * (1 - t) + ((src >> 8) & 0xFF) * t);
        int b = (int) Math.round((dst & 0xFF) * (1 - t) + (src & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static void fillCircle(BufferedImage img, int cx, int cy, int r, int rgb) {
        int r2 = r * r;
        for (int y = -r; y <= r; y++) {
            for (int x = -r; x <= r; x++) {
                if (x * x + y * y > r2) {
                    continue;
                }
                int px = cx + x;
                int py = cy + y;
                if (px >= 0 && px < TOP && py >= 0 && py < TOP) {
                    img.setRGB(px, py, rgb);
                }
            }
        }
    }

    private static void ringCircle(BufferedImage img, int cx, int cy, int r, int thickness,
                                   int rgb, double opacity) {
        int r2 = r * r;
        int in2 = (r - thickness) * (r - thickness);
        for (int y = -r; y <= r; y++) {
            for (int x = -r; x <= r; x++) {
                int d2 = x * x + y * y;
                if (d2 > r2 || d2 < in2) {
                    continue;
                }
                int px = cx + x;
                int py = cy + y;
                if (px >= 0 && px < TOP && py >= 0 && py < TOP) {
                    img.setRGB(px, py, blend(img.getRGB(px, py), rgb, opacity));
                }
            }
        }
    }

    /** 以桌心为原点、边长为 2*half 块的正方形金线（按 opacity 混进底图，保持不透明）。 */
    private static void squareRing(BufferedImage img, double half, int thickness,
                                   int rgb, double opacity) {
        int c = TOP / 2;
        int h = (int) Math.round(half * PX_PER_BLOCK);
        for (int i = -h; i <= h; i++) {
            for (int t = 0; t < thickness; t++) {
                putBlend(img, c + i, c - h + t, rgb, opacity);
                putBlend(img, c + i, c + h - t, rgb, opacity);
                putBlend(img, c - h + t, c + i, rgb, opacity);
                putBlend(img, c + h - t, c + i, rgb, opacity);
            }
        }
    }

    private static void putBlend(BufferedImage img, int x, int y, int rgb, double opacity) {
        if (x >= 0 && x < TOP && y >= 0 && y < TOP) {
            img.setRGB(x, y, blend(img.getRGB(x, y), rgb, opacity));
        }
    }

    private static void put(BufferedImage img, int x, int y, int rgb) {
        if (x >= 0 && x < TOP && y >= 0 && y < TOP) {
            img.setRGB(x, y, rgb);
        }
    }

    private static void box(BufferedImage img, int x0, int y0, int x1, int y1, int rgb) {
        for (int x = x0; x <= x1; x++) {
            put(img, x, y0, rgb);
            put(img, x, y1, rgb);
        }
        for (int y = y0; y <= y1; y++) {
            put(img, x0, y, rgb);
            put(img, x1, y, rgb);
        }
    }

    // ================================================================
    // 木料 / 金料（64²，可平铺）
    // ================================================================

    /** 台面侧板 / 凸边那一块木料。 */
    private static BufferedImage wood() {
        return woodTile(W_MID, W_DARK);
    }

    /** 底座 / 桌腿 / 束腰那一块木料（另一块色）。 */
    private static BufferedImage woodBase() {
        return woodTile(WB_MID, WB_DARK);
    }

    private static BufferedImage woodTile(int mid, int dark) {
        BufferedImage img = new BufferedImage(WOOD, WOOD, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < WOOD; y++) {
            for (int x = 0; x < WOOD; x++) {
                img.setRGB(x, y, woodAt(x, y, mid, dark));
            }
        }
        return img;
    }

    /**
     * 一点可平铺的木纹：三组整数周期的正弦（64 是周期，所以左右/上下接得上），
     * 不再在 v=0/v=1 画亮暗边 —— 那正是"每格一道亮线"（S6）的来源。
     *
     * <p>同一套花纹、只换 {@code mid}/{@code dark} 两个颜色，所以上下两块木料看起来是
     * 同一种木头的两种色，而不是两种拼在一起的花。</p>
     */
    private static int woodAt(int x, int y, int mid, int dark) {
        double g = Math.sin(2 * Math.PI * (3.0 * x / WOOD) + 1.3 * Math.sin(2 * Math.PI * 2.0 * y / WOOD));
        double fine = Math.sin(2 * Math.PI * (11.0 * x / WOOD) + 0.9 * y / WOOD);
        int v = (int) Math.round(g * 8 + fine * 2.5);
        int base = mix(mid, dark, 0.28 + 0.22 * Math.sin(2 * Math.PI * y / WOOD));
        if (((x * 13 + y * 29) & 15) == 0) {
            v -= 7;                                  // 木孔
        }
        return shade(base, v);
    }

    /** 桌面顶上那圈木边（凸边下面露出来的一线）：跟台面那块的木料同一个色。 */
    private static int woodAt(int x, int y) {
        return woodAt(x, y, W_MID, W_DARK);
    }

    private static BufferedImage gold() {
        BufferedImage img = new BufferedImage(WOOD, WOOD, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < WOOD; y++) {
            for (int x = 0; x < WOOD; x++) {
                double s = Math.sin(2 * Math.PI * 2.0 * (x + y) / WOOD);
                int v = 8 + (int) Math.round(s * 10) + (((x * 3 + y * 5) % 5) - 2);
                if (s > 0.72) {
                    v += 8;
                }
                img.setRGB(x, y, shade(GOLD_MID, v));
            }
        }
        return img;
    }

    private static int mix(int a, int b, double t) {
        double u = t < 0 ? 0 : Math.min(t, 1);
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - u) + ((b >> 16) & 0xFF) * u);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - u) + ((b >> 8) & 0xFF) * u);
        int bl = (int) Math.round((a & 0xFF) * (1 - u) + (b & 0xFF) * u);
        return (r << 16) | (g << 8) | bl;
    }

    private static int shade(int rgb, int delta) {
        int r = clamp(((rgb >> 16) & 0xFF) + delta);
        int g = clamp(((rgb >> 8) & 0xFF) + delta);
        int b = clamp((rgb & 0xFF) + delta);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    // ================================================================
    // 图集：桌面 + 木料 + 金料 + 牌 + 骰子
    // ================================================================

    private static final int ATLAS = TileAtlas.SIZE;

    private static BufferedImage atlas() throws Exception {
        BufferedImage img = new BufferedImage(ATLAS, ATLAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.drawImage(top(), 0, 0, null);
        g.drawImage(wood(), TileAtlas.WOOD_X, TileAtlas.WOOD_Y, null);
        g.drawImage(woodBase(), TileAtlas.WOOD_BASE_X, TileAtlas.WOOD_BASE_Y, null);
        g.drawImage(gold(), TileAtlas.GOLD_X, TileAtlas.GOLD_Y, null);

        for (int kind = 0; kind < TileAtlas.KINDS; kind++) {
            drawAt(g, TileArt.front(kind), kind);
        }
        drawAt(g, TileArt.back(), TileAtlas.BACK_SLOT);
        drawAt(g, TileArt.side(), TileAtlas.SIDE_SLOT);

        for (int v = 1; v <= 6; v++) {
            int[] r = TileAtlas.diceRect(v);
            g.drawImage(TileArt.die(v), r[0], r[1], null);
        }

        g.dispose();
        System.out.println("图集 " + ATLAS + "²：桌面(0,0)512²  木料(512,0)64²  底座木料(576,0)64²  "
                + "金料(512,64)64²");
        System.out.println("            木料 " + String.format("%06X/%06X", W_MID, W_DARK)
                + "  底座 " + String.format("%06X/%06X", WB_MID, WB_DARK));
        System.out.println("            牌图 (0,512) 起 8 列 × " + TileAtlas.FACE_W + "×"
                + TileAtlas.FACE_H + "：槽 0–33 牌面、34 牌背、35 牌侧");
        return img;
    }

    private static void drawAt(Graphics2D g, BufferedImage tile, int slot) {
        int[] r = TileAtlas.rect(slot);
        g.drawImage(tile, r[0], r[1], null);
    }

    // ================================================================
    // 调试图
    // ================================================================

    /** 高饱和分区图，纯调试用。 */
    private static BufferedImage zoneDebug() {
        BufferedImage img = new BufferedImage(TOP, TOP, BufferedImage.TYPE_INT_ARGB);
        for (int py = 0; py < TOP; py++) {
            double wz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            for (int px = 0; px < TOP; px++) {
                double wx = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                int c = switch (classify(wx, wz)) {
                    case Z_CENTER -> 0x55555A;
                    case Z_WALL -> 0xE0C040;
                    case Z_RIVER -> 0x3D7EC4;
                    case Z_BAND -> 0xD9534A;
                    case Z_MELD -> 0xE08A3C;
                    case Z_RIM -> 0x8B5A2B;
                    default -> 0x2A2A2E;
                };
                img.setRGB(px, py, 0xFF000000 | c);
            }
        }
        winds(img);
        return img;
    }

    /**
     * 把四个方位字画进<b>调试图</b>（只是为了让调试图好读，游戏里不用这张）。
     *
     * <p>游戏里的字由游戏字体在运行时绘制，不在这张图里。</p>
     */
    private static void winds(BufferedImage img) {
        String[] glyph = {"東", "南", "西", "北"};
        int[] angle = {270, 0, 90, 180};
        double r = TableGeom.WALL_IN * 0.70;

        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setFont(TileArt.cjk(Font.BOLD, (int) Math.round(18 * SCALE)));
        g.setColor(new Color(0xC9, 0xA9, 0x63, 190));
        FontMetrics fm = g.getFontMetrics();

        for (int seat = 0; seat < 4; seat++) {
            double x = 0;
            double z = 0;
            switch (seat) {
                case 0 -> x = r;
                case 1 -> z = r;
                case 2 -> x = -r;
                default -> z = -r;
            }
            int px = (int) Math.round((x + TableGeom.TABLE_HALF) * PX_PER_BLOCK);
            int py = (int) Math.round((z + TableGeom.TABLE_HALF) * PX_PER_BLOCK);

            AffineTransform old = g.getTransform();
            g.translate(px, py);
            g.rotate(Math.toRadians(angle[seat]));
            g.drawString(glyph[seat], -fm.stringWidth(glyph[seat]) / 2,
                    (fm.getAscent() - fm.getDescent()) / 2);
            g.setTransform(old);
        }
        g.dispose();
    }
}
