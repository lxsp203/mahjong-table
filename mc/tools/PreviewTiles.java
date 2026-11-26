import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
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

/**
 * 牌桌 + 牌的离线预览（<b>纯色</b>，不带贴图）。
 *
 * <p>和 {@code preview-table.bat} 的区别：那个只画桌体，这个把 {@link Layout} 算出来的每一张牌
 * 也画上去 —— 用来核对<b>牌的密度、朝向、牌背/牌面该贴在哪一面</b>，不用开游戏。</p>
 *
 * <p>配色只是占位：牌背用 3 号参考图的暗青，牌面先用象牙白，牌侧浅灰白。
 * 真正的牌面/牌背要进图集，这里只验证几何和分区。</p>
 *
 * <p>跑法：{@code preview-tiles.bat}（在 mc/ 下）。输出 {@code docs/table-tiles-preview.png}。</p>
 */
public final class PreviewTiles {

    private static final int W = 1600;
    private static final int H = 1100;
    private static final double SCALE = 132.0;

    private static final Color C_WOOD = new Color(0x5C, 0x3B, 0x22);
    private static final Color C_GOLD = new Color(0xC9, 0xA9, 0x63);
    private static final Color C_FELT = new Color(0x1E, 0x5E, 0x4F);

    /** 牌面：象牙白。 */
    private static final Color C_FRONT = new Color(0xEF, 0xE7, 0xD2);
    /** 牌背：3 号参考图的暗青。 */
    private static final Color C_BACK = new Color(0x1D, 0x4A, 0x4D);
    /** 牌侧：浅灰白。 */
    private static final Color C_SIDE = new Color(0xB9, 0xB4, 0xA4);

    private PreviewTiles() {
    }

    /** 一个轴对齐盒子 + 三个可见面各自的颜色。 */
    private record Box(double x0, double y0, double z0,
                       double x1, double y1, double z1,
                       Color top, Color east, Color south) {
        /** 等距投影下越靠 +x/+z 越近，画家算法按它排。 */
        double depth() {
            return x0 + z0;
        }
    }

    public static void main(String[] args) throws Exception {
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

        g.setPaint(new java.awt.GradientPaint(0, 0, new Color(0x1A, 0x18, 0x16), 0, H,
                new Color(0x0A, 0x09, 0x08)));
        g.fillRect(0, 0, W, H);

        g.setColor(new Color(0xE8, 0xD9, 0xB8));
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 22));
        g.drawString("牌桌 + 牌的离线预览 · " + label + "（纯色 · 布局来自 Layout）", 40, 44);

        List<PlacedTile> tiles = Layout.layout(snap);

        List<Box> boxes = new ArrayList<>(TableParts.all().size() + tiles.size());
        boxes.addAll(tableBoxes());
        boxes.addAll(tileBoxes(tiles));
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
    // 桌体
    // ================================================================

    private static List<Box> tableBoxes() {
        List<Box> out = new ArrayList<>();
        for (TableParts.Part p : TableParts.all()) {
            Color base = switch (p.kind()) {
                case GOLD -> C_GOLD;
                case TOP -> C_FELT;
                case WOOD -> C_WOOD;
            };
            // 台面板的顶面是绒布，四个侧面是木料
            Color side = p.kind() == TableParts.Kind.TOP ? C_WOOD : base;
            out.add(new Box(p.x0(), p.y0(), p.z0(), p.x1(), p.y1(), p.z1(),
                    base, side, side));
        }
        return out;
    }

    // ================================================================
    // 牌
    // ================================================================

    private static List<Box> tileBoxes(List<PlacedTile> tiles) {
        List<Box> out = new ArrayList<>(tiles.size());
        for (PlacedTile t : tiles) {
            double y0 = TableGeom.TABLE_TOP_Y + t.minY();
            double y1 = TableGeom.TABLE_TOP_Y + t.maxY();
            out.add(new Box(t.minX(), y0, t.minZ(), t.maxX(), y1, t.maxZ(),
                    faceColor(t, PlacedTile.Face.UP),
                    faceColor(t, PlacedTile.Face.EAST),
                    faceColor(t, PlacedTile.Face.SOUTH)));
        }
        return out;
    }

    /**
     * 这个朝向上该贴什么颜色：正面 / 牌背 / 侧面。
     *
     * <p>关键：{@code kind = -1} 的牌（别人的暗牌、牌墙）<b>连正面也画成牌背</b> ——
     * 否则站到别人身后就能从侧面看见牌面。这条和逻辑层的脱敏边界是同一件事。</p>
     */
    private static Color faceColor(PlacedTile t, PlacedTile.Face dir) {
        if (t.face() == dir) {
            return t.revealed() ? C_FRONT : C_BACK;
        }
        if (opposite(t.face()) == dir) {
            return C_BACK;
        }
        return C_SIDE;
    }

    private static PlacedTile.Face opposite(PlacedTile.Face f) {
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
    // 画
    // ================================================================

    private static void drawBox(Graphics2D g, Box b) {
        // 顶面
        fill(g, b.top, 1.00,
                b.x0, b.y1, b.z0,
                b.x1, b.y1, b.z0,
                b.x1, b.y1, b.z1,
                b.x0, b.y1, b.z1);
        // 南面 +Z
        fill(g, b.south, 0.82,
                b.x0, b.y0, b.z1,
                b.x1, b.y0, b.z1,
                b.x1, b.y1, b.z1,
                b.x0, b.y1, b.z1);
        // 东面 +X
        fill(g, b.east, 0.66,
                b.x1, b.y0, b.z0,
                b.x1, b.y0, b.z1,
                b.x1, b.y1, b.z1,
                b.x1, b.y1, b.z0);
    }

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
        double cos = Math.cos(Math.toRadians(30));
        double sin = Math.sin(Math.toRadians(30));
        double sx = (x - z) * cos * SCALE + W / 2.0;
        double sy = ((x + z) * sin - y) * SCALE + H / 2.0 + 60;
        poly.addPoint((int) Math.round(sx), (int) Math.round(sy));
    }

    private static Color scale(Color c, double f) {
        return new Color(
                (int) Math.min(255, c.getRed() * f),
                (int) Math.min(255, c.getGreen() * f),
                (int) Math.min(255, c.getBlue() * f));
    }

    private static void legend(Graphics2D g) {
        g.setFont(new Font("Microsoft YaHei", Font.PLAIN, 15));
        Color[] cs = {C_FRONT, C_BACK, C_SIDE, C_WOOD, C_GOLD, C_FELT};
        String[] names = {"牌面（象牙白）", "牌背（3 号参考图的暗青）", "牌侧（浅灰白）",
                "木料", "金料", "绒布"};
        int y = H - 150;
        for (int i = 0; i < cs.length; i++) {
            g.setColor(cs[i]);
            g.fillRect(40, y + i * 22 - 11, 16, 14);
            g.setColor(new Color(0xC8, 0xC0, 0xB0));
            g.drawString(names[i], 66, y + i * 22);
        }
    }

    // ================================================================
    // 演示用的一桌牌
    // ================================================================

    /** 开局：庄家 14 张、闲家 13 张、牌墙 83 张（= 136 − 53）。 */
    private static TableSnapshot initial() {
        int[] hand = {0, 0, 1, 2, 3, 4, 9, 9, 9, 13, 17, 20, 27, 31};
        return new TableSnapshot(
                new TableSnapshot.SeatState[]{
                        new TableSnapshot.SeatState(14, List.of(), new int[0]),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13)},
                83, 0, hand);
    }

    /** 一个中局快照：有副露、有牌河、四个人手牌张数不同。 */
    private static TableSnapshot demo() {
        int[] viewerHand = {0, 0, 1, 2, 3, 4, 9, 9, 9, 13};
        TableSnapshot.SeatState east = new TableSnapshot.SeatState(
                10, List.of(new int[]{4, 4, 4}), new int[]{1, 2, 3, 31, 20, 20});
        TableSnapshot.SeatState south = new TableSnapshot.SeatState(
                13, List.of(), new int[]{5, 6, 7, 8, 9});
        TableSnapshot.SeatState west = new TableSnapshot.SeatState(
                10, List.of(new int[]{27, 27, 27}), new int[]{18, 19, 21, 22, 23, 24, 25, 26});
        TableSnapshot.SeatState north = new TableSnapshot.SeatState(
                14, List.of(), new int[]{0, 1, 2});
        return new TableSnapshot(
                new TableSnapshot.SeatState[]{east, south, west, north}, 46, 0, viewerHand);
    }
}
