import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import mahjong.mc.layout.TileAtlas;

/**
 * 牌面 / 牌背 / 牌侧的画法：<b>玉石</b>。
 *
 * <p>为什么单独一个文件：{@link GenTableTextures} 负责桌面和 2048² 图集的拼装，
 * 这里只管"一格 128×176 的牌长什么样"。两边共用 {@link TileAtlas} 的槽位，
 * 改牌面不用碰桌面，改桌面也不用碰牌。</p>
 *
 * <h2>玉石的画法</h2>
 *
 * <p>不是"把象牙色改成绿色"，而是四层叠出来的：</p>
 * <ol>
 *   <li><b>底</b>：左上亮、右下暗的玉青色渐变；</li>
 *   <li><b>石纹</b>：三组不同频率的正弦叠加（确定性，不用随机数），只做 ±8 的明度扰动
 *       —— 多了会像大理石，少了像塑料；</li>
 *   <li><b>抛光</b>：外圈 2px 深色倒角 + 内圈斜向高光 + 一层很淡的顶部反光；</li>
 *   <li><b>刻字</b>：阴影画在字的右下（+1,+2），主色画在原位 —— 读起来是"凹进去"，
 *       而不是"贴上去"。</li>
 * </ol>
 *
 * <p><b>不透明</b>是硬约束：{@code entityCutoutNoCull} 会把圆角外的 alpha 裁成洞，
 * 所以整格先铺底色，再在中间画圆角玉牌。</p>
 *
 * <p>跑法：由 {@code gen-textures.bat} 调 {@link #main} 之外的生成器间接调用；
 * 也可以单独看 {@code docs/tiles-faces.png} 与 {@code docs/tiles-24x33.png}。</p>
 */
public final class TileArt {

    public static final int TW = TileAtlas.FACE_W;
    public static final int TH = TileAtlas.FACE_H;

    // ---- 玉石（青玉：比第一版更绿一档，白得发灰就不像玉了） ----
    private static final int J_HI = 0xE9F3DB;
    private static final int J_LIGHT = 0xD6E7C6;
    private static final int J_MID = 0xB8CFA2;
    private static final int J_DARK = 0x93B07F;
    private static final int J_EDGE = 0x64805A;
    private static final int J_SHADOW = 0x4A6645;
    private static final int J_DEEP = 0x284232;

    // ---- 墨色 / 朱红 / 靛蓝 / 翠绿 ----
    private static final Color INK = new Color(0x1B, 0x28, 0x20);
    private static final Color RED = new Color(0x99, 0x32, 0x26);
    private static final Color GREEN = new Color(0x1F, 0x56, 0x3A);
    private static final Color BLUE = new Color(0x2A, 0x4C, 0x76);

    // ---- 金 ----
    private static final Color GOLD = new Color(0xC9, 0xA9, 0x61);
    private static final Color GOLD_HI = new Color(0xEC, 0xD8, 0xA2);
    private static final Color GOLD_DK = new Color(0x6E, 0x5A, 0x30);

    private static final String[] NUM = {"一", "二", "三", "四", "五", "六", "七", "八", "九"};
    private static final String[] WIND = {"東", "南", "西", "北"};
    private static final String[] DRAGON = {"中", "發", "白"};

    /** 1–9 个点的落点（归一化到内容框）。7 改成 2-3-2、8 改成 2×4、9 改成 3×3，给足间距。 */
    private static final double[][][] PIPS = {
            {{0.50, 0.50}},
            {{0.50, 0.26}, {0.50, 0.74}},
            {{0.24, 0.22}, {0.50, 0.50}, {0.76, 0.78}},
            {{0.28, 0.26}, {0.72, 0.26}, {0.28, 0.74}, {0.72, 0.74}},
            {{0.26, 0.22}, {0.74, 0.22}, {0.50, 0.50}, {0.26, 0.78}, {0.74, 0.78}},
            {{0.30, 0.20}, {0.70, 0.20}, {0.30, 0.50}, {0.70, 0.50}, {0.30, 0.80}, {0.70, 0.80}},
            {{0.20, 0.16}, {0.50, 0.16}, {0.80, 0.16}, {0.32, 0.50}, {0.68, 0.50},
                    {0.32, 0.84}, {0.68, 0.84}},
            {{0.32, 0.13}, {0.68, 0.13}, {0.32, 0.37}, {0.68, 0.37},
                    {0.32, 0.63}, {0.68, 0.63}, {0.32, 0.87}, {0.68, 0.87}},
            {{0.20, 0.14}, {0.50, 0.14}, {0.80, 0.14}, {0.20, 0.50}, {0.50, 0.50},
                    {0.80, 0.50}, {0.20, 0.86}, {0.50, 0.86}, {0.80, 0.86}}
    };

    /** 饼的半径：7/8/9 必须缩小，否则 3 列 / 4 行会叠在一起（上一版 7 饼挤成一团的原因）。 */
    private static final double[] PIP_R = {17, 15.5, 14.5, 14, 13.5, 12.5, 11, 10.5, 9.5};

    /** 鱼的长度（竖着，沿 Y 轴）：1 条最大，7/8/9 要缩到能塞进 3 列 / 3 行。 */
    private static final double[] FISH_LEN = {112, 66, 66, 48, 46, 48, 42, 34, 40};

    /**
     * 鱼的排法 = 饼的 {@link #PIPS}（2026-12-04 用户定的规则）：
     * 3 条斜着、5 条 2-1-2、6 条 2×3、7 条 3-2-2、8 条 2-2-2-2、9 条 3×3。
     *
     * <p>之前那张"鱼专用位置表"已删：鱼和饼共用同一套落点，只有长度
     * （{@link #FISH_LEN}）不同 —— 竖鱼的"高"要缩到不压到下一行。</p>
     */

    private TileArt() {
    }

    // ================================================================
    // 入口
    // ================================================================

    /** 一张牌面：0–8 万 / 9–17 饼 / 18–26 条 / 27–30 风 / 31–33 箭。 */
    public static BufferedImage front(int kind) {
        BufferedImage img = new BufferedImage(TW, TH, BufferedImage.TYPE_INT_ARGB);
        jadePanel(img, kind * 37 + 11);
        Graphics2D g = img.createGraphics();
        aag(g);

        if (kind < 9) {
            wan(g, kind);
        } else if (kind < 18) {
            bing(g, kind - 9 + 1);
        } else if (kind < 27) {
            tiao(g, kind - 18 + 1);
        } else {
            honor(g, kind);
        }

        // 牌面内圈的一道细刻线：把"玉牌"和"内容"分开，缩小后是一条干净的边
        g.setColor(new Color(0x5C, 0x7A, 0x54, 60));
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(11, 11, TW - 22, TH - 22, 7, 7);

        g.dispose();
        return img;
    }

    /** 牌背：深玉底 + 金框 + 中央"玉璧方孔" + 四角云纹。 */
    public static BufferedImage back() {
        BufferedImage img = new BufferedImage(TW, TH, BufferedImage.TYPE_INT_ARGB);
        jadeBackPanel(img);
        Graphics2D g = img.createGraphics();
        aag(g);

        // 双层金框
        g.setColor(new Color(0xC9, 0xA9, 0x61, 235));
        g.setStroke(new BasicStroke(2.4f));
        g.drawRoundRect(8, 8, TW - 16, TH - 16, 12, 12);
        g.setColor(new Color(0xC9, 0xA9, 0x61, 150));
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(14, 14, TW - 28, TH - 28, 9, 9);

        // 中央玉璧：金环 + 方孔
        double cx = TW / 2.0;
        double cy = TH * 0.50;
        double r = 38;
        g.setColor(new Color(0x1B, 0x35, 0x2A));
        g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g.setColor(GOLD_DK);
        g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g.setColor(GOLD_HI);
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g.setColor(new Color(0x1B, 0x35, 0x2A));
        g.fillRect((int) (cx - 11), (int) (cy - 11), 22, 22);
        g.setColor(GOLD);
        g.setStroke(new BasicStroke(2.4f));
        g.drawRect((int) (cx - 11), (int) (cy - 11), 22, 22);

        // 四角云纹：只画一个象限，其余三个用镜像变换 —— 保证左右 / 上下严格对称
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                double x = sx > 0 ? 26 : TW - 26;
                double y = sy > 0 ? 30 : TH - 30;
                cornerMotif(g, x, y, sx, sy);
            }
        }

        g.dispose();
        return img;
    }

    /** 牌侧：浅玉色的窄条，上下各一道倒角暗线。 */
    public static BufferedImage side() {
        BufferedImage img = new BufferedImage(TW, TH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        aag(g);
        g.setPaint(new GradientPaint(0, 0, new Color(0xE4, 0xEF, 0xD6), 0, TH,
                new Color(0xB4, 0xCD, 0xA2)));
        g.fillRect(0, 0, TW, TH);

        // 石纹（很淡，侧脸只要"是同一块玉"）
        for (int y = 0; y < TH; y++) {
            for (int x = 0; x < TW; x++) {
                int c = img.getRGB(x, y);
                int d = (int) Math.round(Math.sin(x * 0.09 + y * 0.021) * 4);
                img.setRGB(x, y, shade(c, d));
            }
        }

        g.setColor(new Color(0x6B, 0x86, 0x62, 210));
        g.fillRect(0, 0, TW, 4);
        g.fillRect(0, TH - 4, TW, 4);
        g.setColor(new Color(0xF4, 0xF9, 0xEE, 150));
        g.fillRect(0, 5, TW, 2);
        g.setColor(new Color(0x5C, 0x7A, 0x54, 90));
        g.fillRect(0, TH - 7, TW, 2);
        g.dispose();
        return img;
    }

    /** 骰子的一面：玉白底 + 朱红 / 墨绿点。 */
    public static BufferedImage die(int value) {
        int s = TileAtlas.DICE_SIZE;
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        aag(g);

        g.setColor(new Color(0x7E, 0x98, 0x74));
        g.fillRect(0, 0, s, s);
        g.setPaint(new GradientPaint(0, 0, new Color(0xF6, 0xFA, 0xF0), s, s,
                new Color(0xD6, 0xE2, 0xCC)));
        g.fillRoundRect(2, 2, s - 4, s - 4, 13, 13);

        // 倒角
        g.setColor(new Color(0x7E, 0x98, 0x74, 220));
        g.setStroke(new BasicStroke(1.6f));
        g.drawRoundRect(2, 2, s - 4, s - 4, 13, 13);
        g.setColor(new Color(0xFF, 0xFF, 0xFF, 120));
        g.setStroke(new BasicStroke(2f));
        g.drawRoundRect(5, 5, s - 10, s - 10, 10, 10);

        Color pip = (value == 1 || value == 4) ? RED : new Color(0x24, 0x46, 0x36);
        double r = 6.6;
        double bx = 12;
        double by = 12;
        double bw = s - 24.0;
        double bh = s - 24.0;
        for (double[] p : PIPS[value - 1]) {
            double cx = bx + p[0] * bw;
            double cy = by + p[1] * bh;
            g.setColor(new Color(0x1E, 0x2C, 0x24, 60));
            g.fill(new Ellipse2D.Double(cx - r + 1, cy - r + 2, r * 2, r * 2));
            g.setColor(pip);
            g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
            g.setColor(new Color(0xFF, 0xFF, 0xFF, 80));
            g.fill(new Ellipse2D.Double(cx - r * 0.55, cy - r * 0.6, r * 0.7, r * 0.7));
        }
        g.dispose();
        return img;
    }

    // ================================================================
    // 玉牌底
    // ================================================================

    private static void jadePanel(BufferedImage img, int seed) {
        for (int y = 0; y < TH; y++) {
            for (int x = 0; x < TW; x++) {
                double t = 0.10 + 0.62 * (0.60 * x / TW + 0.40 * y / TH);
                double m = marble(x + seed, y + seed * 3);
                t += m * 0.05;
                int rgb = mix(J_HI, J_MID, clamp01(t));

                // 左上角的一团柔光（抛光的玉）
                double gl = Math.exp(-((x - 30) * (x - 30) + (y - 36) * (y - 36)) / (2.0 * 40 * 40));
                rgb = mix(rgb, J_HI, gl * 0.28);

                // 石纹：云状斑 + 细脉（细脉只在 |sin| 很小时出现，所以是线不是块）
                if (m < 0) {
                    rgb = mix(rgb, J_DARK, -m * 0.34);
                } else {
                    rgb = mix(rgb, J_HI, m * 0.12);
                }
                double vein = Math.sin((x + seed) * 0.075 + (y + seed) * 0.031
                        + Math.sin((y + seed) * 0.052) * 2.4);
                if (Math.abs(vein) < 0.085) {
                    rgb = mix(rgb, J_DARK, 0.22);
                }

                // 四周压暗
                double dx = (x - TW * 0.5) / (TW * 0.62);
                double dy = (y - TH * 0.5) / (TH * 0.62);
                double d = Math.min(1.0, Math.sqrt(dx * dx + dy * dy));
                rgb = shade(rgb, (int) Math.round(-9 * d));

                img.setRGB(x, y, 0xFF000000 | rgb);
            }
        }

        Graphics2D g = img.createGraphics();
        aag(g);
        // 外圈倒角：左上白、右下黑
        g.setColor(new Color(0x4F, 0x6B, 0x4A, 200));
        g.setStroke(new BasicStroke(2.4f));
        g.drawRoundRect(1, 1, TW - 2, TH - 2, 11, 11);
        g.setPaint(new GradientPaint(3, 3, new Color(0xFF, 0xFF, 0xFF, 150),
                TW * 0.62f, TH * 0.62f, new Color(0xFF, 0xFF, 0xFF, 0)));
        g.setStroke(new BasicStroke(2.6f));
        g.drawRoundRect(4, 4, TW - 8, TH - 8, 9, 9);
        g.setPaint(new GradientPaint(TW, TH, new Color(0x1E, 0x2C, 0x24, 100),
                TW * 0.45f, TH * 0.45f, new Color(0x1E, 0x2C, 0x24, 0)));
        g.setStroke(new BasicStroke(2f));
        g.drawRoundRect(3, 3, TW - 6, TH - 6, 10, 10);

        // 顶部一道很淡的反光
        g.setPaint(new GradientPaint(0, 5, new Color(0xFF, 0xFF, 0xFF, 55),
                0, TH * 0.46f, new Color(0xFF, 0xFF, 0xFF, 0)));
        g.fillRoundRect(4, 5, TW - 8, (int) (TH * 0.44), 9, 9);
        g.dispose();
    }

    private static void jadeBackPanel(BufferedImage img) {
        for (int y = 0; y < TH; y++) {
            for (int x = 0; x < TW; x++) {
                // 牌背必须**严格对称**：石纹取左上象限再镜像，底色用居中的径向渐变。
                int mx = Math.min(x, TW - 1 - x);
                int my = Math.min(y, TH - 1 - y);
                double m = marble(mx + 21, my + 7);
                double dx = (x - TW * 0.5) / (TW * 0.5);
                double dy = (y - TH * 0.5) / (TH * 0.5);
                double d = Math.min(1.0, Math.sqrt(dx * dx + dy * dy));
                double t = 0.42 - 0.30 * d + m * 0.03;
                int rgb = mix(0x3A6A52, J_DEEP, clamp01(t));
                if (m < 0) {
                    rgb = mix(rgb, 0x16291F, -m * 0.16);
                } else {
                    rgb = mix(rgb, 0x4C7A60, m * 0.14);
                }
                rgb = shade(rgb, (int) Math.round(-8 * d));
                img.setRGB(x, y, 0xFF000000 | rgb);
            }
        }

        Graphics2D g = img.createGraphics();
        aag(g);
        g.setColor(new Color(0x16, 0x29, 0x1F));
        g.fillRect(0, 0, TW, 3);
        g.fillRect(0, TH - 3, TW, 3);
        g.fillRect(0, 0, 3, TH);
        g.fillRect(TW - 3, 0, 3, TH);
        g.setColor(new Color(0x6E, 0x8C, 0x6A, 160));
        g.setStroke(new BasicStroke(2f));
        g.drawRoundRect(4, 4, TW - 8, TH - 8, 11, 11);
        g.dispose();
    }

    // ================================================================
    // 万 / 饼 / 条 / 字
    // ================================================================

    private static void wan(Graphics2D g, int rank) {
        engraved(g, NUM[rank], TW / 2.0, 78, cjk(Font.BOLD, 54), INK);
        engraved(g, "萬", TW / 2.0, 150, cjk(Font.BOLD, 68), RED);
    }

    private static void bing(Graphics2D g, int n) {
        double bx = 16;
        double by = 24;
        double bw = TW - 32.0;
        double bh = TH - 48.0;
        double r = PIP_R[n - 1];
        Color[] ring = {BLUE, RED, GREEN};
        for (int i = 0; i < n; i++) {
            double cx = bx + PIPS[n - 1][i][0] * bw;
            double cy = by + PIPS[n - 1][i][1] * bh;
            Color c = ring[i % 3];

            // 凹槽阴影
            g.setColor(new Color(0x1E, 0x2C, 0x24, 55));
            g.fill(new Ellipse2D.Double(cx - r + 1, cy - r + 2, r * 2, r * 2));
            // 深色圈
            g.setColor(c.darker().darker());
            g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
            // 彩色环
            g.setColor(c);
            g.fill(new Ellipse2D.Double(cx - r * 0.82, cy - r * 0.82, r * 1.64, r * 1.64));
            // 玉芯
            g.setColor(new Color(0xE8, 0xF2, 0xDF));
            g.fill(new Ellipse2D.Double(cx - r * 0.40, cy - r * 0.40, r * 0.80, r * 0.80));
            // 高光
            g.setColor(new Color(0xFF, 0xFF, 0xFF, 110));
            g.fill(new Ellipse2D.Double(cx - r * 0.62, cy - r * 0.72, r * 0.55, r * 0.45));
        }
    }

    /**
     * 条：<b>鱼</b>（参考图里的"玉牌上一条发光的小鱼"）。
     *
     * <p>1 条是一条大鱼 + 水纹 + 气泡；2–9 条按同一张 {@link #PIPS} 排小鱼。
     * 鱼是侧视、鼻子朝左，深绿灯芯 + 浅色描边 —— 在青玉底上像刻进去的一条鱼。</p>
     */
    /**
     * 条：<b>竖着的小鱼</b>（头朝上、尾朝下，身体窄）。
     *
     * <p>排列**完全跟饼走**（{@link #PIPS}）：3 斜、5 是 2-1-2、6 是 2×3、
     * 7 是 3-2-2、8 是 2-2-2-2、9 是 3×3。1 条是一条大鱼 + 水纹 + 气泡。</p>
     */
    private static void tiao(Graphics2D g, int n) {
        double bx = 10;
        double by = 14;
        double bw = TW - 20.0;
        double bh = TH - 28.0;
        double len = FISH_LEN[n - 1];
        if (n == 1) {
            double cx = TW / 2.0;
            double cy = TH * 0.50;
            g.setColor(new Color(0x9F, 0xC8, 0x96, 70));
            g.fill(new Ellipse2D.Double(cx - 44, cy - 70, 88, 140));
            fish(g, cx, cy, len, true);
            ripple(g, cx, cy + 66, 28);
            ripple(g, cx, cy + 76, 38);
            bubble(g, cx + 30, cy - 58, 3);
            bubble(g, cx + 38, cy - 46, 2);
            bubble(g, cx + 26, cy - 38, 2);
            return;
        }
        for (int i = 0; i < n; i++) {
            double cx = bx + PIPS[n - 1][i][0] * bw;
            double cy = by + PIPS[n - 1][i][1] * bh;
            fish(g, cx, cy, len, len >= 45);
        }
    }

    /**
     * 一条竖着的卡通小鱼（按用户给的线稿）：圆头、大眼、咧嘴带牙、背鳍/胸鳍、下方分叉长尾。
     *
     * <p>身体是浅玉色、轮廓是深绿灯芯；小号（7/8/9 条）把身体压深一档，保证 24×33 下
     * 还能看出"一条鱼"，而不是一块浅色。头朝上、尾朝下。</p>
     */
    private static void fish(Graphics2D g, double cx, double cy, double len, boolean big) {
        double w = len * 0.14;
        AffineTransform old = g.getTransform();
        g.translate(cx, cy);

        Color line = new Color(0x1B, 0x3A, 0x2B);
        Color bodyFill = big ? new Color(0xB2, 0xCF, 0x9C) : new Color(0x7F, 0xAE, 0x6E);
        Color finFill = big ? new Color(0xA6, 0xC6, 0x90) : new Color(0x72, 0xA2, 0x63);
        Color shade = new Color(0x4F, 0x7A, 0x48, 100);
        Color belly = big ? new Color(0xF0, 0xF7, 0xE4) : new Color(0xDC, 0xEB, 0xCF);
        float lw = big ? 2.4f : 1.7f;

        // 尾巴（先画，压在身体下面）：两片长叶、中间一个缺口
        Path2D tail = new Path2D.Double();
        tail.moveTo(0, len * 0.22);
        tail.quadTo(-w * 0.55, len * 0.33, -w * 1.25, len * 0.56);
        tail.quadTo(-w * 0.55, len * 0.44, 0, len * 0.40);
        tail.quadTo(w * 0.55, len * 0.44, w * 1.25, len * 0.56);
        tail.quadTo(w * 0.55, len * 0.33, 0, len * 0.22);
        tail.closePath();

        // 背鳍（右侧）
        Path2D dorsal = new Path2D.Double();
        dorsal.moveTo(w * 0.68, -len * 0.36);
        dorsal.quadTo(w * 1.75, -len * 0.30, w * 1.02, -len * 0.10);
        dorsal.closePath();

        // 胸鳍（左侧）
        Path2D pect = new Path2D.Double();
        pect.moveTo(-w * 0.66, -len * 0.02);
        pect.quadTo(-w * 1.65, len * 0.05, -w * 1.15, len * 0.17);
        pect.quadTo(-w * 0.75, len * 0.12, -w * 0.66, -len * 0.02);
        pect.closePath();

        // 身体：圆头、细身、收尾柄
        Path2D body = new Path2D.Double();
        body.moveTo(-w * 0.30, -len * 0.47);
        body.curveTo(w * 0.35, -len * 0.53, w * 0.90, -len * 0.44, w * 1.02, -len * 0.30);
        body.curveTo(w * 1.10, -len * 0.18, w * 0.95, -len * 0.02, w * 0.60, len * 0.10);
        body.curveTo(w * 0.35, len * 0.18, w * 0.18, len * 0.22, 0, len * 0.24);
        body.curveTo(-w * 0.30, len * 0.18, -w * 0.75, len * 0.10, -w * 0.92, -len * 0.04);
        body.curveTo(-w * 1.05, -len * 0.20, -w * 0.85, -len * 0.40, -w * 0.30, -len * 0.47);
        body.closePath();

        g.setColor(finFill);
        g.fill(tail);
        g.fill(dorsal);
        g.fill(pect);
        g.setColor(line);
        g.setStroke(new BasicStroke(lw, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(tail);
        g.draw(dorsal);
        g.draw(pect);

        // 身体底色 + 左侧阴影 + 右侧高光
        g.setColor(bodyFill);
        g.fill(body);
        Shape oldClip = g.getClip();
        g.clip(body);
        g.setColor(shade);
        g.fill(new Ellipse2D.Double(-w * 1.2, -len * 0.12, w * 1.35, len * 0.34));
        g.setColor(belly);
        g.fill(new Ellipse2D.Double(-w * 0.05, -len * 0.10, w * 0.95, len * 0.30));
        g.setClip(oldClip);
        g.setColor(line);
        g.setStroke(new BasicStroke(lw, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(body);

        // 鳃
        g.setColor(new Color(0x1B, 0x3A, 0x2B, 150));
        g.setStroke(new BasicStroke(big ? 1.6f : 1.2f, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(w * 0.25, -len * 0.32, w * 0.62, len * 0.18,
                90, 180, Arc2D.OPEN));

        // 眼：大、圆、白底黑瞳 + 高光
        double eyeR = Math.max(2.2, len * 0.062);
        double ex = w * 0.28;
        double ey = -len * 0.345;
        g.setColor(new Color(0xF8, 0xFB, 0xF2));
        g.fill(new Ellipse2D.Double(ex - eyeR, ey - eyeR, eyeR * 2, eyeR * 2));
        g.setColor(line);
        g.setStroke(new BasicStroke(big ? 1.6f : 1.2f));
        g.draw(new Ellipse2D.Double(ex - eyeR, ey - eyeR, eyeR * 2, eyeR * 2));
        g.setColor(new Color(0x10, 0x22, 0x1A));
        g.fill(new Ellipse2D.Double(ex - eyeR * 0.45, ey - eyeR * 0.45,
                eyeR * 0.9, eyeR * 0.9));
        g.setColor(new Color(0xFF, 0xFF, 0xFF));
        g.fill(new Ellipse2D.Double(ex - eyeR * 0.10, ey - eyeR * 0.45,
                eyeR * 0.35, eyeR * 0.35));

        // 嘴（右下方，笑）
        Path2D mouth = new Path2D.Double();
        mouth.moveTo(w * 0.62, -len * 0.255);
        mouth.quadTo(w * 1.02, -len * 0.205, w * 0.80, -len * 0.125);
        g.setColor(line);
        g.setStroke(new BasicStroke(big ? 1.7f : 1.2f, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
        g.draw(mouth);

        if (big) {
            // 三颗小牙，挂在嘴上
            for (int i = 0; i < 3; i++) {
                double tx = w * (0.66 + i * 0.10);
                double ty = -len * (0.215 - i * 0.018);
                Path2D tooth = new Path2D.Double();
                tooth.moveTo(tx, ty);
                tooth.lineTo(tx + w * 0.055, ty + len * 0.040);
                tooth.lineTo(tx + w * 0.11, ty);
                tooth.closePath();
                g.setColor(new Color(0xFF, 0xFF, 0xFF));
                g.fill(tooth);
                g.setColor(new Color(0x1B, 0x3A, 0x2B, 200));
                g.setStroke(new BasicStroke(1f));
                g.draw(tooth);
            }
            // 尾纹
            g.setColor(new Color(0x1B, 0x3A, 0x2B, 120));
            g.setStroke(new BasicStroke(1.4f));
            g.draw(new Line2D.Double(0, len * 0.26, -w * 0.85, len * 0.48));
            g.draw(new Line2D.Double(0, len * 0.26, w * 0.85, len * 0.48));
        }

        g.setTransform(old);
    }

    private static void ripple(Graphics2D g, double cx, double cy, double r) {
        g.setColor(new Color(0x8F, 0xBC, 0x8E, 110));
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(cx - r, cy - r * 0.35, r * 2, r * 0.7, 200, 140, Arc2D.OPEN));
    }

    private static void bubble(Graphics2D g, double cx, double cy, double r) {
        g.setColor(new Color(0xE8, 0xF2, 0xDF, 150));
        g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
        g.setColor(new Color(0xFF, 0xFF, 0xFF, 160));
        g.fill(new Ellipse2D.Double(cx - r * 0.5, cy - r * 0.5, r * 0.6, r * 0.6));
    }

    private static void honor(Graphics2D g, int kind) {
        if (kind == 33) {
            // 白：空框 + 蓝边（传统白板）。框比第一版大一圈：88×128 内框 72×112。
            g.setColor(BLUE);
            g.setStroke(new BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawRoundRect(20, 24, TW - 40, TH - 48, 10, 10);
            g.setColor(new Color(0x2A, 0x4C, 0x76, 165));
            g.setStroke(new BasicStroke(1.8f));
            g.drawRoundRect(28, 32, TW - 56, TH - 64, 7, 7);
            return;
        }
        String s;
        Color c;
        switch (kind) {
            case 27: s = WIND[0]; c = BLUE; break;
            case 28: s = WIND[1]; c = BLUE; break;
            case 29: s = WIND[2]; c = BLUE; break;
            case 30: s = WIND[3]; c = BLUE; break;
            case 31: s = DRAGON[0]; c = RED; break;
            default: s = DRAGON[1]; c = GREEN; break;
        }
        engraved(g, s, TW / 2.0, TH * 0.5 + 34, cjk(Font.BOLD, 86), c);
    }

    // ================================================================
    // 小工具
    // ================================================================

    /** 刻字：右下亮边 + 原位主色，读起来是凹进去的。 */
    private static void engraved(Graphics2D g, String text, double cx, double baseline,
                                 Font f, Color color) {
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        int x = (int) Math.round(cx - fm.stringWidth(text) / 2.0);
        int y = (int) Math.round(baseline);

        g.setColor(new Color(0xFF, 0xFF, 0xFF, 120));
        g.drawString(text, x + 1, y + 2);
        g.setColor(new Color(0x1E, 0x2C, 0x24, 55));
        g.drawString(text, x - 1, y - 1);
        g.setColor(color);
        g.drawString(text, x, y);
    }

    /**
     * 牌背的一个角饰：在一个象限里画"如意角"，另外三个角由 {@code sx/sy} 镜像。
     *
     * <p>第一版用 {@code dir} 手算 x 偏移，四个角并不严格互为镜像；这一版把
     * 镜像交给 {@link AffineTransform#scale}，左右上下一定对称。</p>
     */
    private static void cornerMotif(Graphics2D g, double x, double y, int sx, int sy) {
        AffineTransform old = g.getTransform();
        g.translate(x, y);
        g.scale(sx, sy);
        g.setColor(new Color(0xC9, 0xA9, 0x61, 220));
        g.setStroke(new BasicStroke(2.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        // 角上的小回纹：两层直角弧 + 一个点，再往中心伸两条短线
        g.draw(new Arc2D.Double(0, 0, 16, 16, 90, 90, Arc2D.OPEN));
        g.draw(new Arc2D.Double(5, 5, 14, 14, 90, 90, Arc2D.OPEN));
        g.fill(new Ellipse2D.Double(1.4, 1.4, 4.6, 4.6));
        g.draw(new Line2D.Double(18, 0, 30, 0));
        g.draw(new Line2D.Double(0, 18, 0, 30));
        g.setTransform(old);
    }

    /** 三组正弦叠出来的石纹，确定性（同一个 x/y 永远同一个值）。 */
    private static double marble(int x, int y) {
        double a = Math.sin(x * 0.042 + y * 0.019 + Math.sin(y * 0.028) * 1.7);
        double b = Math.sin(x * 0.105 - y * 0.071 + Math.sin(x * 0.023) * 2.1);
        double c = Math.sin(x * 0.215 + y * 0.187);
        return a * 0.55 + b * 0.30 + c * 0.15;
    }

    private static int mix(int a, int b, double t) {
        double u = clamp01(t);
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - u) + ((b >> 16) & 0xFF) * u);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - u) + ((b >> 8) & 0xFF) * u);
        int bl = (int) Math.round((a & 0xFF) * (1 - u) + (b & 0xFF) * u);
        return (r << 16) | (g << 8) | bl;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1);
    }

    static int shade(int rgb, int delta) {
        int r = clamp255(((rgb >> 16) & 0xFF) + delta);
        int g = clamp255(((rgb >> 8) & 0xFF) + delta);
        int b = clamp255((rgb & 0xFF) + delta);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    private static void aag(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    /** 系统 CJK 字体：找不到雅黑就退到别的，再不行用逻辑字体（至少不会缺字）。 */
    public static Font cjk(int style, int size) {
        String[] names = {"Microsoft YaHei", "SimHei", "Noto Sans CJK SC",
                "Source Han Sans SC", "WenQuanYi Zen Hei", Font.SANS_SERIF};
        for (String name : names) {
            Font f = new Font(name, style, size);
            if (f.canDisplay('萬') && f.canDisplay('東')) {
                return f;
            }
        }
        return new Font(Font.SANS_SERIF, style, size);
    }

    // ================================================================
    // 预览图（给人看的，不进游戏）
    // ================================================================

    /**
     * 两张验收图：
     * <ul>
     *   <li>{@code docs/tiles-faces.png}：36 张 1:1 牌面（34 面 + 背 + 侧），看细节；</li>
     *   <li>{@code docs/tiles-24x33.png}：全部缩到 <b>24×33</b> 再 4× 最近邻放大，
     *       看"最远那面牌墙"还能不能逐张认出来。</li>
     * </ul>
     */
    public static void writeSheets(File docs) throws Exception {
        BufferedImage faces = new BufferedImage(6 * (TW + 18) + 40, 6 * (TH + 24) + 50,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = faces.createGraphics();
        aag(g);
        g.setColor(new Color(0x18, 0x16, 0x14));
        g.fillRect(0, 0, faces.getWidth(), faces.getHeight());
        g.setColor(new Color(0xE8, 0xD9, 0xB8));
        g.setFont(cjk(Font.BOLD, 20));
        g.drawString("牌面 1:1 · 34 面 + 牌背 + 牌侧（玉石）", 20, 30);
        for (int i = 0; i < 36; i++) {
            int col = i % 6;
            int row = i / 6;
            int x = 20 + col * (TW + 18);
            int y = 44 + row * (TH + 24);
            BufferedImage img = i < 34 ? front(i) : (i == 34 ? back() : side());
            g.drawImage(img, x, y, null);
            g.setColor(new Color(0xC8, 0xC0, 0xB0));
            g.setFont(cjk(Font.PLAIN, 13));
            g.drawString(i < 34 ? label(i) : (i == 34 ? "牌背" : "牌侧"), x, y + TH + 16);
        }
        g.dispose();
        ImageIO.write(faces, "PNG", new File(docs, "tiles-faces.png"));

        int cellW = 24;
        int cellH = 33;
        int zoom = 4;
        int gap = 10;
        int cols = 8;
        int rows = 5;
        BufferedImage small = new BufferedImage(cols * (cellW * zoom + gap) + gap,
                rows * (cellH * zoom + 22 + gap) + 40, BufferedImage.TYPE_INT_ARGB);
        Graphics2D s = small.createGraphics();
        aag(s);
        s.setColor(new Color(0x18, 0x16, 0x14));
        s.fillRect(0, 0, small.getWidth(), small.getHeight());
        s.setColor(new Color(0xE8, 0xD9, 0xB8));
        s.setFont(cjk(Font.BOLD, 16));
        s.drawString("缩到 24×33 再 4× 最近邻放大 —— 最远那面牌墙的辨识度", gap, 26);
        s.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        for (int i = 0; i < 36; i++) {
            int col = i % cols;
            int row = i / cols;
            int x = gap + col * (cellW * zoom + gap);
            int y = 38 + row * (cellH * zoom + 22 + gap);
            BufferedImage img = i < 34 ? front(i) : (i == 34 ? back() : side());
            BufferedImage tiny = down(img, cellW, cellH);
            s.drawImage(tiny, x, y, cellW * zoom, cellH * zoom, null);
            s.setColor(new Color(0x44, 0x3A, 0x2E));
            s.drawRect(x - 1, y - 1, cellW * zoom + 1, cellH * zoom + 1);
            s.setColor(new Color(0xC8, 0xC0, 0xB0));
            s.setFont(cjk(Font.PLAIN, 12));
            s.drawString(i < 34 ? label(i) : (i == 34 ? "背" : "侧"),
                    x, y + cellH * zoom + 15);
        }
        s.dispose();
        ImageIO.write(small, "PNG", new File(docs, "tiles-24x33.png"));
    }

    private static String label(int kind) {
        if (kind < 9) {
            return (kind + 1) + "万";
        }
        if (kind < 18) {
            return (kind - 8) + "饼";
        }
        if (kind < 27) {
            return (kind - 17) + "条";
        }
        if (kind < 31) {
            return WIND[kind - 27];
        }
        return DRAGON[kind - 31];
    }

    /** 面积平均缩图（缩到 24×33 用的是这个，不是双线性）。 */
    private static BufferedImage down(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int sw = src.getWidth();
        int sh = src.getHeight();
        for (int y = 0; y < h; y++) {
            int y0 = y * sh / h;
            int y1 = Math.max(y0 + 1, (y + 1) * sh / h);
            for (int x = 0; x < w; x++) {
                int x0 = x * sw / w;
                int x1 = Math.max(x0 + 1, (x + 1) * sw / w);
                long r = 0;
                long g = 0;
                long b = 0;
                int n = 0;
                for (int yy = y0; yy < y1; yy++) {
                    for (int xx = x0; xx < x1; xx++) {
                        int c = src.getRGB(xx, yy);
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                        n++;
                    }
                }
                out.setRGB(x, y, 0xFF000000 | ((int) (r / n) << 16)
                        | ((int) (g / n) << 8) | (int) (b / n));
            }
        }
        return out;
    }
}
