import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TileAtlas;
import mahjong.mc.layout.UiTheme;

/**
 * 生成牌桌贴图。
 *
 * <h2>2026-12-08：全部重画</h2>
 *
 * <p>上一版的问题是"看起来像纸糊的"，贴图这一半的原因是：木料是一张 64² 的低对比棕块、
 * 1 m 一个周期重复，金件是一条斜纹带，绒布是一张 512² 的"印刷品"（102 px/格，
 * 还烘焙了一层径向暗角）。这一版：</p>
 *
 * <ul>
 *   <li><b>木料 256²</b>（4 m 一个周期）：细直纹 + 大色带 + 1 px 纤维 + 稀疏毛孔，
 *       周期内所有正弦都是整数频率，接缝处严丝合缝；</li>
 *   <li><b>金件</b>：专用"横断面"图 —— v 跨过金线的宽度，做出两侧暗、中间亮的金属圆边，
 *       不再是平涂；</li>
 *   <li><b>断面图</b>（{@code TRIM}）：倒角专用的明暗渐变，桌体每一条斜边都用它；</li>
 *   <li><b>绒布 1024²</b>（204 px/格）：细纤维 + 低频斑驳，<b>去掉烘焙暗角</b>（那是假光），
 *       改成在贴图里把凸边根部的接触阴影画进去（几何是静态的，这个阴影是真的）；</li>
 *   <li><b>阴影 128²</b>：径向 alpha，铺在地面上，替掉"桌子不投影"这件事。</li>
 * </ul>
 *
 * <p>产出：{@code table_atlas.png}（2048²）、{@code docs/table-zones-debug.png}、
 * {@code docs/tiles-faces.png}、{@code docs/tiles-24x33.png}。</p>
 */
public final class GenTableTextures {

    private static final int FELT = TileAtlas.FELT_SIZE;
    private static final int WOOD = TileAtlas.WOOD_SIZE;
    private static final int TRIM = TileAtlas.TRIM_SIZE;
    private static final int SHADOW = TileAtlas.SHADOW_SIZE;

    /** 绒布每格多少像素。 */
    private static final double PX_PER_BLOCK = FELT / TableGeom.TABLE_SIZE;

    private static final double TAU = Math.PI * 2;

    // ---- 木料：紫檀 ----
    private static final int W_MID = Integer.getInteger("wood.mid", 0x5C2A1B);
    private static final int W_DARK = Integer.getInteger("wood.dark", 0x2C1109);
    private static final int W_HI = Integer.getInteger("wood.hi", 0x81402A);

    // ---- 底座木料：更深一档，同样带纹理 ----
    private static final int WB_MID = Integer.getInteger("wood.base.mid", 0x4A2A18);
    private static final int WB_DARK = Integer.getInteger("wood.base.dark", 0x22120A);
    private static final int WB_HI = Integer.getInteger("wood.base.hi", 0x6B3C23);

    // ---- 金 ----
    private static final int GOLD = UiTheme.GOLD;
    private static final int GOLD_HI = 0xF0DCA8;
    private static final int GOLD_MID = 0xB08C4A;
    private static final int GOLD_DK = 0x6B5222;

    // ---- 绒布 ----
    private static final int F_MID = 0x1A5A45;

    // 分区编号
    private static final byte Z_EMPTY = 0;
    private static final byte Z_CENTER = 1;
    private static final byte Z_WALL = 2;
    private static final byte Z_RIVER = 3;
    private static final byte Z_BAND = 4;
    private static final byte Z_RIM = 5;
    private static final byte Z_MELD = 6;

    private static final double HAND_HALF = TableGeom.HAND_SPAN / 2;
    private static final double RIVER_HALF = TableGeom.RIVER_HALF;

    private GenTableTextures() {
    }

    public static void main(String[] args) throws Exception {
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
        System.out.println("写出 docs/table-zones-debug.png");
        System.out.println("写出 docs/tiles-faces.png 与 docs/tiles-24x33.png");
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
        BufferedImage img = new BufferedImage(FELT, FELT, BufferedImage.TYPE_INT_ARGB);
        byte[] zone = new byte[FELT * FELT];
        for (int py = 0; py < FELT; py++) {
            double wz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            for (int px = 0; px < FELT; px++) {
                double wx = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                zone[py * FELT + px] = classify(wx, wz);
            }
        }

        // 1. 底：绒布（每个像素按区、按位置算一次颜色）
        for (int py = 0; py < FELT; py++) {
            for (int px = 0; px < FELT; px++) {
                byte z = zone[py * FELT + px];
                img.setRGB(px, py, z == Z_RIM ? 0xFF000000 | W_DARK : feltAt(z, px, py));
            }
        }

        // 2. 格位线 / 牌河金框 / 区界凹槽
        gridLines(img, zone);
        riverFrames(img, zone);
        borders(img, zone);

        // 3. 三条金线（半透明金要"混合进"底图，不能把 alpha 写进图集 —— cutout 会把半透明当镂空）
        squareRing(img, TableGeom.WALL_IN - 0.020, 2, GOLD, 0.55);
        squareRing(img, TableGeom.WALL_OUT + 0.020, 2, GOLD, 0.50);
        squareRing(img, TableGeom.BAND_OUT + 0.008, 2, GOLD, 0.62);

        // 4. 中央玉璧 + 四角祥云（这一版都是"浮雕"：先压暗影，再提亮边，最后才上金色）
        medallion(img);
        cornerClouds(img);

        // 5. 凸边根部的接触阴影：几何是静态的，这条阴影是真的，不是假暗角
        rimContactShadow(img);

        return img;
    }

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

    private static double[] toSeat(int seat, double x, double z) {
        return switch (seat) {
            case 0 -> new double[] {z, x};
            case 1 -> new double[] {-x, z};
            case 2 -> new double[] {-z, -x};
            default -> new double[] {x, -z};
        };
    }

    /**
     * 绒布底色：纤维 + 低频斑驳 + 分区细微明度。
     *
     * <p><b>没有暗角</b>：上一版的径向暗角是"烘焙上去的光"，相机一动就露馅了。
     * 现在只在凸边根部画一道真实的接触阴影（{@link #rimContactShadow}）。</p>
     */
    private static int feltAt(byte zone, int px, int py) {
        int base = switch (zone) {
            case Z_CENTER -> -4;
            case Z_WALL -> -1;
            case Z_RIVER -> 5;
            case Z_MELD -> 4;
            case Z_BAND -> 7;
            default -> 0;
        };

        // 细纤维：两个方向的短周期交错（204 px/格 → 1–2 px 的绒面）
        int fiber = ((px * 7 + py * 3) & 3) == 0 ? 1 : 0;
        fiber += ((px * 13 - py * 5) & 7) == 0 ? 1 : 0;
        int weave = ((px + py) & 1) == 0 ? 1 : 0;
        // 低频斑驳（周期 1/8 格，和 tiling 无关，只是让大面积不死板）
        double mottle = Math.sin(TAU * px / 96.0 + 0.7) * Math.sin(TAU * py / 112.0 + 1.9)
                + 0.5 * Math.sin(TAU * (px + py) / 160.0);
        int noise = ((hash(px, py) & 7) - 3);

        int v = base + fiber + weave + noise + (int) Math.round(mottle * 2.4);
        return shade(F_MID, v);
    }

    /** 格位线：牌河 6×4、手牌带 14 格、副露带。2 px 暗线 + 内侧 1 px 亮边（凹陷感）。 */
    private static void gridLines(BufferedImage img, byte[] zone) {
        double line = 2.2 / PX_PER_BLOCK;
        for (int py = 0; py < FELT; py++) {
            for (int px = 0; px < FELT; px++) {
                byte z = zone[py * FELT + px];
                if (z != Z_RIVER && z != Z_BAND && z != Z_MELD) {
                    continue;
                }
                double x = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                double zz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                boolean groove = false;
                boolean lip = false;
                for (int seat = 0; seat < 4 && !groove; seat++) {
                    double[] ar = toSeat(seat, x, zz);
                    double along = ar[0];
                    double r = ar[1];

                    if (z == Z_RIVER && Math.abs(along) <= RIVER_HALF
                            && r >= TableGeom.RIVER_IN && r <= TableGeom.RIVER_OUT) {
                        // 列线按 RIVER_COL_STEP 排（牌宽 + 6 mm 缝），和 Layout.river 同一份数字
                        double a = along / TableGeom.RIVER_COL_STEP;
                        double b = (r - TableGeom.RIVER_IN) / TableGeom.RIVER_ROW_STEP;
                        double da = Math.abs(a - Math.rint(a)) * TableGeom.RIVER_COL_STEP;
                        double db = Math.abs(b - Math.rint(b)) * TableGeom.RIVER_ROW_STEP;
                        groove = da < line || db < line;
                        lip = !groove && (da < line * 2.1 || db < line * 2.1);
                    } else if (z == Z_BAND && Math.abs(along) <= HAND_HALF
                            && r >= TableGeom.BAND_IN && r <= TableGeom.BAND_OUT) {
                        if (r > TableGeom.BAND_OUT - 0.05) {
                            double a = along / TableGeom.TILE_W;
                            groove = Math.abs(a - Math.rint(a)) * TableGeom.TILE_W < line;
                        }
                    } else if (z == Z_MELD && Math.abs(along) <= HAND_HALF
                            && r >= TableGeom.MELD_IN && r <= TableGeom.MELD_OUT) {
                        if (r < TableGeom.MELD_IN + 0.045) {
                            double a = along / (TableGeom.TILE_W * 3);
                            groove = Math.abs(a - Math.rint(a)) * TableGeom.TILE_W * 3 < line * 1.4;
                        }
                    }
                }
                if (groove) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -20));
                } else if (lip) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), 7));
                }
            }
        }
    }

    /** 每个座位的牌河四周一条 2 px 金线（像一块"牌河垫"的包边）。 */
    private static void riverFrames(BufferedImage img, byte[] zone) {
        double t = 2.0 / PX_PER_BLOCK;
        for (int py = 0; py < FELT; py++) {
            for (int px = 0; px < FELT; px++) {
                if (zone[py * FELT + px] != Z_RIVER) {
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
                        img.setRGB(px, py, blend(img.getRGB(px, py), GOLD, 0.5));
                    }
                }
            }
        }
    }

    /** 区与区的交界：2 px 暗线 + 内侧亮线。 */
    private static void borders(BufferedImage img, byte[] zone) {
        int w = 3;
        for (int py = 0; py < FELT; py++) {
            for (int px = 0; px < FELT; px++) {
                byte z = zone[py * FELT + px];
                boolean edge = (px + 1 < FELT && zone[py * FELT + px + 1] != z)
                        || (py + 1 < FELT && zone[(py + 1) * FELT + px] != z);
                if (edge) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -22));
                }
            }
        }
        for (int py = w; py < FELT - w; py++) {
            for (int px = w; px < FELT - w; px++) {
                byte z = zone[py * FELT + px];
                if (zone[(py - w) * FELT + px] != z || zone[py * FELT + px - w] != z) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), 6));
                }
            }
        }
    }

    /**
     * 凸边根部的接触阴影：从 r = BAND_OUT 往内 18 cm 逐渐变亮。
     *
     * <p>这条阴影是<b>真实</b>的（凸边确实比绒布高 4 cm，会把光挡住），而且是静态的，
     * 烘焙进贴图不会随相机变化 —— 和上一版的"径向暗角"是两件事。</p>
     */
    private static void rimContactShadow(BufferedImage img) {
        for (int py = 0; py < FELT; py++) {
            double wz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            for (int px = 0; px < FELT; px++) {
                double wx = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                double ring = Math.max(Math.abs(wx), Math.abs(wz));
                double t = (ring - (TableGeom.BAND_OUT - 0.18)) / 0.18;
                if (t <= 0) {
                    continue;
                }
                t = Math.min(1.0, t);
                double k = t * t * (3 - 2 * t);
                img.setRGB(px, py, shade(img.getRGB(px, py), (int) Math.round(-26 * k)));
            }
        }
    }

    /**
     * 中央玉璧：淡金环 + 玉盘 + 方孔 + 四向金点。
     *
     * <p>这一版按 1024² 的尺度画（204 px/格），并且是"浮雕"：外影 + 内亮 + 金线。</p>
     */
    private static void medallion(BufferedImage img) {
        int c = FELT / 2;
        int rOuter = (int) Math.round(0.30 * PX_PER_BLOCK);
        int rInner = (int) Math.round(0.235 * PX_PER_BLOCK);
        int hole = (int) Math.round(0.055 * PX_PER_BLOCK);

        embossCircle(img, c, c, rOuter, 2, GOLD, 0.55);
        fillCircle(img, c, c, rInner, shade(F_MID, -8));
        embossCircle(img, c, c, rInner, 3, GOLD, 0.9);

        // 方孔
        for (int y = c - hole; y <= c + hole; y++) {
            for (int x = c - hole; x <= c + hole; x++) {
                img.setRGB(x, y, shade(F_MID, -18));
            }
        }
        box(img, c - hole, c - hole, c + hole, c + hole, GOLD);
        box(img, c - hole + 2, c - hole + 2, c + hole - 2, c + hole - 2, shade(F_MID, -12));

        // 四向金点
        int d = (int) Math.round(0.26 * PX_PER_BLOCK);
        int[][] dirs = {{0, -d}, {d, 0}, {0, d}, {-d, 0}};
        for (int[] p : dirs) {
            embossDot(img, c + p[0], c + p[1], 5);
        }
    }

    /**
     * 四角金云：暗影 + 金线 + 高光三层，读起来像"压出来的"而不是"印上去的"。
     */
    private static void cornerClouds(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        int half = FELT / 2;
        int off = (int) Math.round(1.36 * PX_PER_BLOCK);
        double size = 0.26 * PX_PER_BLOCK;

        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                cloud(g, half + sx * off + 2, half + sy * off + 3, size, 8f, alpha(0x082E20, 150));
            }
        }
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                cloud(g, half + sx * off - 2, half + sy * off - 2, size, 5f, alpha(0x86C79E, 70));
            }
        }
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                cloud(g, half + sx * off, half + sy * off, size, 2.6f, alpha(GOLD, 170));
            }
        }
        g.dispose();
    }

    private static void cloud(Graphics2D g, double cx, double cy, double r, float width, int rgb) {
        g.setColor(new Color(rgb, true));
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Double();
        p.moveTo(cx - r * 1.15, cy + r * 0.20);
        p.curveTo(cx - r * 0.80, cy + r * 0.62, cx - r * 0.30, cy + r * 0.62,
                cx - r * 0.05, cy + r * 0.18);
        p.curveTo(cx + r * 0.20, cy - r * 0.20, cx + r * 0.78, cy - r * 0.20,
                cx + r * 1.15, cy + r * 0.20);
        p.moveTo(cx - r * 0.62, cy + r * 0.10);
        p.curveTo(cx - r * 0.98, cy - r * 0.72, cx - r * 0.22, cy - r * 1.02,
                cx - r * 0.02, cy - r * 0.30);
        p.curveTo(cx + r * 0.18, cy - r * 1.06, cx + r * 0.98, cy - r * 0.55,
                cx + r * 0.62, cy + r * 0.10);
        g.draw(p);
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
                put(img, cx + x, cy + y, rgb);
            }
        }
    }

    /** 一圈"浮雕"圆环：外侧先压暗、内侧提亮，最后在中间上色。 */
    private static void embossCircle(BufferedImage img, int cx, int cy, int r, int thickness,
                                     int rgb, double opacity) {
        int r2 = r * r;
        int in2 = (r - thickness) * (r - thickness);
        for (int y = -r - 1; y <= r + 1; y++) {
            for (int x = -r - 1; x <= r + 1; x++) {
                int d2 = x * x + y * y;
                if (d2 > (r + 1) * (r + 1) || d2 < (r - thickness - 1) * (r - thickness - 1)) {
                    continue;
                }
                int px = cx + x;
                int py = cy + y;
                if (d2 > r2) {
                    blendAt(img, px, py, 0x000000, 0.28);
                } else if (d2 < in2) {
                    blendAt(img, px, py, 0xFFFFFF, 0.10);
                } else {
                    blendAt(img, px, py, rgb, opacity);
                }
            }
        }
    }

    private static void embossDot(BufferedImage img, int cx, int cy, int r) {
        for (int y = -r; y <= r; y++) {
            for (int x = -r; x <= r; x++) {
                int d2 = x * x + y * y;
                if (d2 > r * r) {
                    continue;
                }
                if (y > 0 || x > 0) {
                    blendAt(img, cx + x, cy + y, 0x000000, 0.25);
                }
                blendAt(img, cx + x, cy + y, GOLD, 0.85);
            }
        }
    }

    private static void blendAt(BufferedImage img, int x, int y, int rgb, double t) {
        if (x < 0 || y < 0 || x >= img.getWidth() || y >= img.getHeight()) {
            return;
        }
        img.setRGB(x, y, blend(img.getRGB(x, y), rgb, t));
    }

    private static void squareRing(BufferedImage img, double half, int thickness,
                                   int rgb, double opacity) {
        int c = FELT / 2;
        int h = (int) Math.round(half * PX_PER_BLOCK);
        for (int i = -h; i <= h; i++) {
            for (int t = 0; t < thickness; t++) {
                blendAt(img, c + i, c - h + t, rgb, opacity);
                blendAt(img, c + i, c + h - t, rgb, opacity);
                blendAt(img, c - h + t, c + i, rgb, opacity);
                blendAt(img, c + h - t, c + i, rgb, opacity);
            }
        }
    }

    private static void put(BufferedImage img, int x, int y, int rgb) {
        if (x >= 0 && y >= 0 && x < img.getWidth() && y < img.getHeight()) {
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
    // 木料：256²（4 m 一个周期）
    // ================================================================

    private static BufferedImage wood(int mid, int dark, int hi, int ridge, double warp) {
        BufferedImage img = new BufferedImage(WOOD, WOOD, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < WOOD; y++) {
            for (int x = 0; x < WOOD; x++) {
                img.setRGB(x, y, 0xFF000000 | woodAt(x, y, mid, dark, hi, ridge, warp));
            }
        }
        return img;
    }

    /**
     * 一块可平铺的木料。
     *
     * <p>所有正弦都是整数周期（以 256 像素为周期），所以四个边接得上；接缝处没有亮暗边
     * （那正是老 S6"每格一道亮线"的来源）。纹理沿 x 走（u 方向），桌腿用 {@code Uv.LEG}
     * 把 u 映射到高度，所以腿上是竖纹、横档上是横纹 —— 和真木器一致。</p>
     */
    private static int woodAt(int x, int y, int mid, int dark, int hi, int ridge, double warpAmp) {
        double u = x / (double) WOOD;
        double v = y / (double) WOOD;

        // 纹理线的横向起伏（低频，周期在 v 上）
        double warp = warpAmp * Math.sin(TAU * 2 * v)
                + warpAmp * 0.45 * Math.sin(TAU * 5 * v + 1.3)
                + warpAmp * 0.18 * Math.sin(TAU * 11 * v + 0.7);
        double phase = ridge * u + warp * 0.16;
        double f = phase - Math.floor(phase);
        double d = Math.min(f, 1 - f);
        double line = Math.pow(Math.max(0, 1 - d * 3.4), 2.0);

        // 大色带 + 1 px 级纤维
        double band = 0.5 + 0.5 * Math.sin(TAU * (3 * u + 0.22 * Math.sin(TAU * 2 * v)));
        double fine = 0.5 + 0.5 * Math.sin(TAU * (61 * u + 17 * v) + 2.1);
        double fine2 = 0.5 + 0.5 * Math.sin(TAU * (149 * u - 23 * v) + 0.4);

        int base = mix(mid, dark, 0.22 + 0.34 * band);
        int rgb = mix(base, dark, line * 0.72);
        rgb = mix(rgb, hi, band * 0.10);
        int dv = (int) Math.round((fine - 0.5) * 7 + (fine2 - 0.5) * 4
                + (band - 0.5) * 9 + (line - 0.35) * 6);
        rgb = shade(rgb, dv);

        // 毛孔：稀疏的短划（沿纹理方向）
        int h = hash(x & 255, y & 255);
        if ((h & 511) < 5) {
            rgb = shade(rgb, -16);
        }
        return rgb;
    }

    private static BufferedImage gold() {
        BufferedImage img = new BufferedImage(TRIM, TRIM, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < TRIM; y++) {
            for (int x = 0; x < TRIM; x++) {
                img.setRGB(x, y, 0xFF000000 | goldAt(x, y));
            }
        }
        return img;
    }

    /**
     * 金料：v 是"横断面" —— 两侧压暗、两道高光、中间略暗，像一根拉出来的铜条。
     *
     * <p>金线只有 1.4 cm 高，按世界坐标采样只能取到 1 个像素，所以金线必须走
     * {@code Uv.BAND}：v 直接铺满这条线的高度。</p>
     */
    private static int goldAt(int x, int y) {
        double v = y / (double) TRIM;
        double profile = 0.55
                + 0.62 * Math.exp(-Math.pow((v - 0.24) / 0.13, 2))
                + 0.30 * Math.exp(-Math.pow((v - 0.52) / 0.16, 2))
                + 0.52 * Math.exp(-Math.pow((v - 0.79) / 0.12, 2));
        // 拉丝：沿 u 的极细条纹
        double brush = 0.5 + 0.5 * Math.sin(TAU * (x * 3.0 / TRIM) + 0.8 * Math.sin(TAU * y / TRIM));
        int rgb = mix(GOLD_DK, GOLD_HI, Math.min(1, profile * 0.72 + brush * 0.10));
        return shade(rgb, (int) Math.round((brush - 0.5) * 10));
    }

    /** 断面：v 跨过倒角宽度（0 = 内沿、1 = 外沿），对称的明暗渐变。 */
    private static BufferedImage trim(int mid, int dark, int light) {
        BufferedImage img = new BufferedImage(TRIM, TRIM, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < TRIM; y++) {
            double v = y / (double) (TRIM - 1);
            // 中间偏外亮一点：边沿先暗，靠近外沿有一道高光，最外侧再压暗
            double k = 0.35
                    + 0.55 * Math.exp(-Math.pow((v - 0.30) / 0.22, 2))
                    + 0.30 * Math.exp(-Math.pow((v - 0.78) / 0.16, 2));
            for (int x = 0; x < TRIM; x++) {
                double grain = 0.5 + 0.5 * Math.sin(TAU * (x * 5.0 / TRIM + 0.3 * v));
                int rgb = mix(mix(dark, mid, Math.min(1, k)), light, Math.max(0, k - 0.75) * 1.6);
                rgb = shade(rgb, (int) Math.round((grain - 0.5) * 8));
                img.setRGB(x, y, 0xFF000000 | rgb);
            }
        }
        return img;
    }

    /** 地面软阴影：径向 alpha（黑），边缘平滑收掉。 */
    private static BufferedImage shadow() {
        BufferedImage img = new BufferedImage(SHADOW, SHADOW, BufferedImage.TYPE_INT_ARGB);
        double c = SHADOW / 2.0;
        for (int y = 0; y < SHADOW; y++) {
            for (int x = 0; x < SHADOW; x++) {
                double dx = (x + 0.5 - c) / c;
                double dy = (y + 0.5 - c) / c;
                double r = Math.sqrt(dx * dx + dy * dy);
                double a = 1 - smoothstep(0.35, 1.0, r);
                a *= 0.92;
                int ai = (int) Math.round(a * 255);
                img.setRGB(x, y, (ai << 24) | 0x000000);
            }
        }
        return img;
    }

    private static double smoothstep(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    // ================================================================
    // 图集
    // ================================================================

    private static final int ATLAS = TileAtlas.SIZE;

    private static BufferedImage atlas() throws Exception {
        BufferedImage img = new BufferedImage(ATLAS, ATLAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(top(), TileAtlas.FELT_X, TileAtlas.FELT_Y, null);
        g.drawImage(wood(W_MID, W_DARK, W_HI, 34, 2.4),
                TileAtlas.WOOD_X, TileAtlas.WOOD_Y, null);
        g.drawImage(wood(WB_MID, WB_DARK, WB_HI, 29, 2.1),
                TileAtlas.WOOD_BASE_X, TileAtlas.WOOD_BASE_Y, null);
        g.drawImage(gold(), TileAtlas.GOLD_X, TileAtlas.GOLD_Y, null);
        g.drawImage(trim(0x6A3423, 0x2E1409, 0x9A5A3C),
                TileAtlas.TRIM_WOOD_X, TileAtlas.TRIM_WOOD_Y, null);
        g.drawImage(trim(GOLD_MID, GOLD_DK, GOLD_HI),
                TileAtlas.TRIM_GOLD_X, TileAtlas.TRIM_GOLD_Y, null);
        g.drawImage(shadow(), TileAtlas.SHADOW_X, TileAtlas.SHADOW_Y, null);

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

        System.out.println("图集 " + ATLAS + "²：绒布(0,0)" + FELT + "²  木料(" + TileAtlas.WOOD_X
                + ",0)" + WOOD + "²  底座(" + TileAtlas.WOOD_BASE_X + ",0)  金料("
                + TileAtlas.GOLD_X + "," + TileAtlas.GOLD_Y + ")");
        System.out.println("            断面 (" + TileAtlas.TRIM_WOOD_X + "/"
                + TileAtlas.TRIM_GOLD_X + ",256)  阴影 (" + TileAtlas.SHADOW_X + ","
                + TileAtlas.SHADOW_Y + ")  骰子 (" + TileAtlas.DICE_X0 + "," + TileAtlas.DICE_Y0 + ")");
        System.out.println("            牌图 (0," + TileAtlas.ORIGIN_Y + ") 起 8 列 × "
                + TileAtlas.FACE_W + "×" + TileAtlas.FACE_H
                + "：槽 0–33 牌面、34 牌背、35 牌侧");
        return img;
    }

    private static void drawAt(Graphics2D g, BufferedImage tile, int slot) {
        int[] r = TileAtlas.rect(slot);
        g.drawImage(tile, r[0], r[1], null);
    }

    // ================================================================
    // 调试图
    // ================================================================

    private static BufferedImage zoneDebug() {
        int size = 512;
        double scale = size / (double) FELT;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int py = 0; py < size; py++) {
            double wz = ((py + 0.5) / scale + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            for (int px = 0; px < size; px++) {
                double wx = ((px + 0.5) / scale + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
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
        winds(img, size);
        return img;
    }

    private static void winds(BufferedImage img, int size) {
        String[] glyph = {"東", "南", "西", "北"};
        int[] angle = {270, 0, 90, 180};
        double r = TableGeom.WALL_IN * 0.70;
        double scale = size / (double) FELT;

        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setFont(TileArt.cjk(Font.BOLD, (int) Math.round(20 * scale)));
        g.setColor(new Color(0xC9, 0xA9, 0x63, 200));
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
            int px = (int) Math.round((x + TableGeom.TABLE_HALF) * PX_PER_BLOCK * scale);
            int py = (int) Math.round((z + TableGeom.TABLE_HALF) * PX_PER_BLOCK * scale);

            AffineTransform old = g.getTransform();
            g.translate(px, py);
            g.rotate(Math.toRadians(angle[seat]));
            g.drawString(glyph[seat], -fm.stringWidth(glyph[seat]) / 2,
                    (fm.getAscent() - fm.getDescent()) / 2);
            g.setTransform(old);
        }
        g.dispose();
    }

    // ================================================================
    // 颜色工具
    // ================================================================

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

    /** 像素级哈希（只取决于 0..255 的坐标，所以贴图接缝处一致）。 */
    private static int hash(int x, int y) {
        int h = x * 73856093 ^ y * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return h & 0xFFFF;
    }
}
