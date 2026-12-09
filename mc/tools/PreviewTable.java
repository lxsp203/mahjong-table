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

import mahjong.mc.layout.TableParts;

/**
 * 牌桌的离线等距预览。
 *
 * <p>直接读 {@link TableParts#faces()} —— 和游戏里渲染的是<b>同一份几何</b>，
 * 所以这张图能代表游戏里看到的东西。</p>
 *
 * <p>不带贴图，只用纯色 + 三个面的明暗，目的是核对<b>比例、层次、哪些面被挡住</b>。</p>
 *
 * <p>跑法：{@code preview-table.bat}（在 mc/ 下）。输出 {@code docs/table-preview.png}。</p>
 */
public final class PreviewTable {

    private static final int W = 1500;
    private static final int H = 1000;
    private static final double SCALE = 108.0;

    // 三种材质的基础色
    private static final Color C_WOOD = new Color(0x5C, 0x3B, 0x22);
    /** 底座 / 桌腿 / 束腰（和上面那块木料不同色）。 */
    private static final Color C_WOOD_BASE = new Color(0x2A, 0x25, 0x20);
    private static final Color C_GOLD = new Color(0xC9, 0xA9, 0x63);
    private static final Color C_FELT = new Color(0x1E, 0x5E, 0x4F);

    private PreviewTable() {
    }

    public static void main(String[] args) throws Exception {
        BufferedImage img = render();
        File dir = new File("docs");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir.getAbsolutePath());
        }
        ImageIO.write(img, "PNG", new File(dir, "table-preview.png"));
        System.out.println("写出 docs/table-preview.png");
    }

    // ================================================================

    private static BufferedImage render() {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        g.setPaint(new java.awt.GradientPaint(0, 0, new Color(0x1A, 0x18, 0x16), 0, H,
                new Color(0x0A, 0x09, 0x08)));
        g.fillRect(0, 0, W, H);

        g.setColor(new Color(0xE8, 0xD9, 0xB8));
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 22));
        g.drawString("牌桌离线预览（和游戏同一份几何 · TableParts）", 40, 44);

        List<TableParts.Face> faces = new ArrayList<>(TableParts.faces());
        // 等距图用画家算法：先画远离相机的面（x+z 小的），再画近的
        faces.removeIf(f -> f.kind == TableParts.Kind.SHADOW);
        faces.sort(Comparator.comparingDouble(f -> f.x[0] + f.z[0]));

        for (TableParts.Face f : faces) {
            drawFace(g, f);
        }

        legend(g);
        g.dispose();
        return img;
    }

    /** 一块面：按材质取色，按法线做明暗（和游戏同一套光）。 */
    private static void drawFace(Graphics2D g, TableParts.Face f) {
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
        for (int i = 0; i < f.n; i++) {
            add(poly, f.x[i], f.y[i], f.z[i]);
        }
        g.setColor(scale(base, light));
        g.fill(poly);
        g.setColor(new Color(0, 0, 0, 55));
        g.setStroke(new BasicStroke(0.8f));
        g.draw(poly);
    }

    /** 四个角点（世界坐标）→ 投影 → 填充。 */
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
        g.setColor(new Color(0, 0, 0, 90));
        g.setStroke(new BasicStroke(1f));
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
        Color[] cs = {C_WOOD, C_GOLD, C_FELT};
        String[] names = {"木料", "金料", "绒布（台面顶面）"};
        int y = H - 90;
        for (int i = 0; i < cs.length; i++) {
            g.setColor(cs[i]);
            g.fillRect(40, y + i * 24 - 12, 16, 16);
            g.setColor(new Color(0xC8, 0xC0, 0xB0));
            g.drawString(names[i], 66, y + i * 24);
        }
    }
}
