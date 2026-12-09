import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import javax.imageio.ImageIO;

import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableParts;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.layout.TileAtlas;

/**
 * 牌桌 + 牌的离线预览（<b>牌带贴图</b>，桌体仍是纯色）。
 *
 * <p>和 {@code preview-table.bat} 的区别：那个只画桌体，这个把 {@link Layout} 算出来的每一张牌
 * 也画上去，而且直接从 {@code table_atlas.png} 取 UV —— 和游戏里 {@code TableRenderer} 用的是
 * 同一份图集、同一套 {@link TileAtlas} 映射。所以这张图能代表游戏里的样子。</p>
 *
 * <p>等距投影是平行投影，每个面都是平行四边形，仿射变换贴图是精确的（不需要透视校正）。</p>
 *
 * <p>跑法：{@code preview-tiles.bat}（在 mc/ 下）。输出 {@code docs/table-tiles-*.png}。</p>
 */
public final class PreviewTiles {

    private static final int W = 1600;
    private static final int H = 1100;
    private static final double SCALE = 132.0;

    private static final Color C_WOOD = new Color(0x4A, 0x2F, 0x1C);
    /** 底座 / 桌腿 / 束腰（和上面那块木料不同色）。 */
    private static final Color C_WOOD_BASE = new Color(0x2A, 0x25, 0x20);
    private static final Color C_GOLD = new Color(0xC9, 0xA9, 0x61);
    private static final Color C_FELT = new Color(0x17, 0x50, 0x3F);

    private static BufferedImage atlas;

    private PreviewTiles() {
    }

    /** 一个轴对齐盒子。{@code tile} 非空时按贴图画，否则按纯色画（桌体）。 */
    private record Box(double x0, double y0, double z0,
                       double x1, double y1, double z1,
                       Color top, Color east, Color south,
                       PlacedTile tile, boolean topTexture) {
        /** 等距投影下越靠 +x/+z 越近，画家算法按它排。 */
        double depth() {
            return x0 + z0;
        }
    }

    public static void main(String[] args) throws Exception {
        File tex = new File("src/main/resources/assets/mahjong/textures/block/table_atlas.png");
        atlas = ImageIO.read(tex);
        if (atlas == null) {
            throw new IllegalStateException("读不到图集：" + tex.getAbsolutePath());
        }
        write(render(initial(), "开局 · 136 张"), "table-tiles-initial.png");
        write(render(demo(), "中局 · 有副露和牌河"), "table-tiles-preview.png");
    }

    private static void write(BufferedImage img, String name) throws Exception {
        File dir = new File("docs");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir.getAbsolutePath());
        }
        ImageIO.write(img, "PNG", new File(dir, name));
        System.out.println("写出 docs/" + name);
    }

    // ================================================================

    private static BufferedImage render(TableSnapshot snap, String label) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        g.setPaint(new java.awt.GradientPaint(0, 0, new Color(0x1A, 0x18, 0x16), 0, H,
                new Color(0x0A, 0x09, 0x08)));
        g.fillRect(0, 0, W, H);

        g.setColor(new Color(0xE8, 0xD9, 0xB8));
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 22));
        g.drawString("牌桌 + 牌的离线预览 · " + label + "（桌体 / 牌都读 table_atlas.png）", 40, 44);

        List<PlacedTile> tiles = Layout.layout(snap);

        drawTableFaces(g);
        List<Box> boxes = new ArrayList<>(tileBoxes(tiles));
        boxes.sort(Comparator
                .comparingDouble(Box::y0)
                .thenComparingDouble(Box::depth));

        for (Box b : boxes) {
            drawBox(g, b);
        }

        int wall = 0;
        for (PlacedTile t : tiles) {
            if (t.zone() == PlacedTile.Zone.WALL) {
                wall++;
            }
        }
        g.setFont(new Font("Microsoft YaHei", Font.PLAIN, 18));
        g.setColor(new Color(0xC8, 0xC0, 0xB0));
        g.drawString("共 " + tiles.size() + " 张牌（牌墙 " + wall + "，另 "
                + (tiles.size() - wall) + " 张在手上/河里）", W - 520, 44);

        legend(g);
        g.dispose();
        return img;
    }

    // ================================================================
    // 盒子的来源
    // ================================================================

    /** 桌体：直接按面画（和游戏同一份几何），画家算法按 x+z 排。 */
    private static void drawTableFaces(Graphics2D g) {
        List<TableParts.Face> faces = new ArrayList<>();
        for (TableParts.Face f : TableParts.faces()) {
            if (f.kind != TableParts.Kind.SHADOW) {
                faces.add(f);
            }
        }
        faces.sort(Comparator.comparingDouble(f -> f.x[0] + f.z[0]));
        for (TableParts.Face f : faces) {
            Color base = switch (f.kind) {
                case GOLD -> C_GOLD;
                case TOP -> f.uv == TableParts.Uv.FELT ? C_FELT : C_WOOD;
                case WOOD_BASE -> C_WOOD_BASE;
                case WOOD -> C_WOOD;
                case SHADOW -> C_WOOD_BASE;
            };
            double d = f.nx * -0.46 + f.ny * 0.80 + f.nz * 0.39;
            double light = f.ny < -0.5 ? 0.52 : 0.70 + 0.30 * Math.max(0, d);
            Polygon poly = new Polygon();
            add(poly, f.x[0], f.y[0], f.z[0]);
            add(poly, f.x[1], f.y[1], f.z[1]);
            add(poly, f.x[2], f.y[2], f.z[2]);
            add(poly, f.x[3], f.y[3], f.z[3]);
            g.setColor(scale(base, light));
            g.fill(poly);
            g.setColor(new Color(0, 0, 0, 45));
            g.setStroke(new BasicStroke(0.7f));
            g.draw(poly);
        }
    }



    private static List<Box> tileBoxes(List<PlacedTile> tiles) {
        List<Box> out = new ArrayList<>(tiles.size());
        for (PlacedTile t : tiles) {
            double y0 = TableGeom.TABLE_TOP_Y + t.minY();
            double y1 = TableGeom.TABLE_TOP_Y + t.maxY();
            out.add(new Box(t.minX(), y0, t.minZ(), t.maxX(), y1, t.maxZ(),
                    null, null, null, t, false));
        }
        return out;
    }

    // ================================================================
    // 画
    // ================================================================

    private static void drawBox(Graphics2D g, Box b) {
        if (b.tile() != null) {
            drawTile(g, b);
            return;
        }
        if (b.topTexture()) {
            // 台面顶：直接把 atlas 的 (0,0)512² 铺到 5×5 上（和 TableRenderer.topFace 同一块）
            texQuad(g, 0, 0, 512, 512, 1.00,
                    b.x0(), b.y1(), b.z0(),
                    b.x1(), b.y1(), b.z0(),
                    b.x1(), b.y1(), b.z1(),
                    b.x0(), b.y1(), b.z1());
        } else {
            // 顶面
            fill(g, b.top(), 1.00,
                    b.x0(), b.y1(), b.z0(),
                    b.x1(), b.y1(), b.z0(),
                    b.x1(), b.y1(), b.z1(),
                    b.x0(), b.y1(), b.z1());
        }
        // 南面 +Z
        fill(g, b.south(), 0.82,
                b.x0(), b.y0(), b.z1(),
                b.x1(), b.y0(), b.z1(),
                b.x1(), b.y1(), b.z1(),
                b.x0(), b.y1(), b.z1());
        // 东面 +X
        fill(g, b.east(), 0.66,
                b.x1(), b.y0(), b.z0(),
                b.x1(), b.y0(), b.z1(),
                b.x1(), b.y1(), b.z1(),
                b.x1(), b.y1(), b.z0());
    }

    /**
     * 一块任意贴图矩形贴到四个世界点上（等距是平行投影，仿射变换精确）。
     * 四个点按 {@code (sx0,sy0) → (sx1,sy0) → (sx1,sy1) → (sx0,sy1)} 对应。
     */
    private static void texQuad(Graphics2D g, int sx0, int sy0, int sx1, int sy1, double light,
                                double ax, double ay, double az,
                                double bx, double by, double bz,
                                double cx, double cy, double cz,
                                double dx, double dy, double dz) {
        double[] p0 = proj(ax, ay, az);
        double[] p1 = proj(bx, by, bz);
        double[] p3 = proj(dx, dy, dz);

        double du = sx1 - sx0;
        double dv = sy1 - sy0;
        double a = (p1[0] - p0[0]) / du;
        double bb = (p1[1] - p0[1]) / du;
        double c = (p3[0] - p0[0]) / dv;
        double d = (p3[1] - p0[1]) / dv;
        double e = p0[0] - a * sx0 - c * sy0;
        double f = p0[1] - bb * sx0 - d * sy0;

        Polygon poly = new Polygon();
        add(poly, ax, ay, az);
        add(poly, bx, by, bz);
        add(poly, cx, cy, cz);
        add(poly, dx, dy, dz);

        AffineTransform old = g.getTransform();
        Shape oldClip = g.getClip();
        g.setClip(poly);
        g.transform(new AffineTransform(a, bb, c, d, e, f));
        g.drawImage(atlas, sx0, sy0, sx1, sy1, sx0, sy0, sx1, sy1, null);
        g.setTransform(old);
        g.setClip(oldClip);

        int shade = (int) Math.round((1.0 - light) * 150);
        if (shade > 0) {
            g.setColor(new Color(0, 0, 0, shade));
            g.fill(poly);
        }
        g.setColor(new Color(0, 0, 0, 55));
        g.setStroke(new BasicStroke(0.7f));
        g.draw(poly);
    }

    /** 一张牌：顶面、南面、东面，每面从图集取 UV。 */
    private static void drawTile(Graphics2D g, Box b) {
        PlacedTile t = b.tile();
        // 顶面 +Y：平放的牌按 faceDir 转贴图，让主人读正
        double[][] top = TileAtlas.topCorners(t, b.x0(), b.z0(), b.x1(), b.z1());
        texFace(g, t, PlacedTile.Face.UP, 1.00,
                top[0][0], b.y1(), top[0][1],
                top[1][0], b.y1(), top[1][1],
                top[2][0], b.y1(), top[2][1],
                top[3][0], b.y1(), top[3][1]);
        // 南面 +Z
        texFace(g, t, PlacedTile.Face.SOUTH, 0.82,
                b.x0(), b.y0(), b.z1(),
                b.x1(), b.y0(), b.z1(),
                b.x1(), b.y1(), b.z1(),
                b.x0(), b.y1(), b.z1());
        // 东面 +X
        texFace(g, t, PlacedTile.Face.EAST, 0.66,
                b.x1(), b.y0(), b.z1(),
                b.x1(), b.y0(), b.z0(),
                b.x1(), b.y1(), b.z0(),
                b.x1(), b.y1(), b.z1());
    }

    /**
     * 一个贴图面。四个角按 {@code (u0,v1) → (u1,v1) → (u1,v0) → (u0,v0)} 对应，
     * 和渲染器 {@code TableRenderer.face()} 的顺序完全一致。
     */
    private static void texFace(Graphics2D g, PlacedTile t, PlacedTile.Face dir, double light,
                                double ax, double ay, double az,
                                double bx, double by, double bz,
                                double cx, double cy, double cz,
                                double dx, double dy, double dz) {
        TileAtlas.Role role = TileAtlas.role(t, dir);
        int slot = switch (role) {
            case FRONT -> TileAtlas.slot(t.kind());
            case BACK -> TileAtlas.BACK_SLOT;
            case SIDE -> TileAtlas.SIDE_SLOT;
        };
        int[] r = TileAtlas.rect(slot);

        double[] p0 = proj(ax, ay, az);
        double[] p1 = proj(bx, by, bz);
        double[] p3 = proj(dx, dy, dz);

        // 源点：P0 ↔ (r0,r3)、P1 ↔ (r2,r3)、P3 ↔ (r0,r1)
        double du = r[2] - r[0];
        double dv = r[1] - r[3];
        double a = (p1[0] - p0[0]) / du;
        double bb = (p1[1] - p0[1]) / du;
        double c = (p3[0] - p0[0]) / dv;
        double d = (p3[1] - p0[1]) / dv;
        double e = p0[0] - a * r[0] - c * r[3];
        double f = p0[1] - bb * r[0] - d * r[3];

        Polygon poly = new Polygon();
        add(poly, ax, ay, az);
        add(poly, bx, by, bz);
        add(poly, cx, cy, cz);
        add(poly, dx, dy, dz);

        AffineTransform old = g.getTransform();
        Shape oldClip = g.getClip();
        g.setClip(poly);
        g.transform(new AffineTransform(a, bb, c, d, e, f));
        g.drawImage(atlas, r[0], r[1], r[2], r[3], r[0], r[1], r[2], r[3], null);
        g.setTransform(old);
        g.setClip(oldClip);

        // 明暗
        int shade = (int) Math.round((1.0 - light) * 150);
        if (shade > 0) {
            g.setColor(new Color(0, 0, 0, shade));
            g.fill(poly);
        }
        g.setColor(new Color(0, 0, 0, 60));
        g.setStroke(new BasicStroke(0.7f));
        g.draw(poly);
    }

    private static double[] proj(double x, double y, double z) {
        double cos = Math.cos(Math.toRadians(30));
        double sin = Math.sin(Math.toRadians(30));
        return new double[] {
                (x - z) * cos * SCALE + W / 2.0,
                ((x + z) * sin - y) * SCALE + H / 2.0 + 60};
    }

    /** 四个角点（世界坐标）→ 投影 → 填充纯色。 */
    private static void fill(Graphics2D g, Color base, double light,
                             double ax, double ay, double az,
                             double bx, double by, double bz,
                             double cx, double cy, double cz,
                             double dx, double dy, double dz) {
        Polygon poly = new Polygon();
        add(poly, ax, ay, az);
        add(poly, bx, by, bz);
        add(poly, cx, cy, cz);
        add(poly, dx, dy, dz);

        g.setColor(scale(base, light));
        g.fill(poly);
        g.setColor(new Color(0, 0, 0, 70));
        g.setStroke(new BasicStroke(0.8f));
        g.draw(poly);
    }

    private static void add(Polygon poly, double x, double y, double z) {
        double[] p = proj(x, y, z);
        poly.addPoint((int) Math.round(p[0]), (int) Math.round(p[1]));
    }

    private static Color scale(Color c, double f) {
        return new Color(
                (int) Math.min(255, c.getRed() * f),
                (int) Math.min(255, c.getGreen() * f),
                (int) Math.min(255, c.getBlue() * f));
    }



    private static void legend(Graphics2D g) {
        g.setFont(new Font("Microsoft YaHei", Font.PLAIN, 15));
        Color[] cs = {new Color(0xEF, 0xE7, 0xD2), new Color(0x1D, 0x4A, 0x4D),
                new Color(0xB9, 0xB4, 0xA4), C_WOOD, C_GOLD, C_FELT};
        String[] names = {"牌面（34 种·玉）", "牌背（玉璧）", "牌侧", "木料", "金料", "绒布"};
        int y = H - 150;
        for (int i = 0; i < cs.length; i++) {
            g.setColor(cs[i]);
            g.fillRect(40, y + i * 22 - 11, 16, 14);
            g.setColor(new Color(0xC8, 0xC0, 0xB0));
            g.drawString(names[i], 66, y + i * 22);
        }
    }

    // ================================================================
    // 演示局面
    // ================================================================

    /** 开局：庄家 14 张、闲家 13 张、牌墙 83 张（= 136 − 53）。 */
    private static TableSnapshot initial() {
        int[] hand = {0, 0, 1, 2, 3, 4, 9, 9, 9, 13, 17, 20, 27, 31};
        return new TableSnapshot(
                new TableSnapshot.SeatState[] {
                        new TableSnapshot.SeatState(14, List.of(), new int[0]),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13)},
                83, 0, hand);
    }

    /** 中局：有副露、有牌河、四家张数不同。 */
    private static TableSnapshot demo() {
        int[] viewerHand = {0, 0, 1, 2, 3, 4, 9, 9, 9, 13};
        TableSnapshot.SeatState east = new TableSnapshot.SeatState(
                10, List.of(new int[] {4, 4, 4}), new int[] {1, 2, 3, 31, 20, 20});
        TableSnapshot.SeatState south = new TableSnapshot.SeatState(
                13, List.of(), new int[] {5, 6, 7, 8, 9});
        TableSnapshot.SeatState west = new TableSnapshot.SeatState(
                10, List.of(new int[] {27, 27, 27}), new int[] {18, 19, 21, 22, 23, 24, 25, 26});
        TableSnapshot.SeatState north = new TableSnapshot.SeatState(
                14, List.of(), new int[] {0, 1, 2});
        return new TableSnapshot(
                new TableSnapshot.SeatState[] {east, south, west, north}, 46, 0, viewerHand);
    }
}
