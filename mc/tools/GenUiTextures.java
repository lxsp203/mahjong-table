import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import mahjong.mc.layout.UiAtlas;
import mahjong.mc.layout.UiTheme;

/**
 * 生成 UI 图集 {@code assets/mahjong/textures/gui/ui.png}（1024²）。
 *
 * <h2>它生成什么</h2>
 * <ul>
 *   <li><b>面板九宫格</b> 12×12（边框 4）：墨绿底 + 金描边 + 象牙内衬；</li>
 *   <li><b>按钮四态</b> 各 12×12：normal / hover / pressed / disabled；</li>
 *   <li><b>分隔线</b> 8×2；</li>
 *   <li><b>六个 16×16 图标</b>：座位 / 骰子 / 牌 / 钱袋 / 时钟 / 骰点；</li>
 *   <li><b>36 张牌面</b> 128×176：从 {@code table_atlas} 的 128×176 <b>1:1 原样复制</b>。</li>
 * </ul>
 *
 * <h2>为什么不再预缩小</h2>
 *
 * <p>32×44 在 GUI scale 2 下会被放大到 52×70 物理像素，糊；而且这张 GUI 图集没有
 * mipmap，128×176 缩到 52×70 是真正的降采样。生成器仍然从 {@code table_atlas} 取图，
 * 所以牌面永远只有一份，不会和 3D 牌面漂开。</p>
 *
 * <h2>坐标从哪来</h2>
 *
 * <p>全部读 {@link UiAtlas} —— 和运行时 {@code UiKit} 同一份数字，不可能对不上。
 * 颜色全部读 {@link UiTheme}。</p>
 *
 * <p>跑法：{@code mc\gen-ui-textures.bat}（只编译 {@code mc/layout} + 本文件，不带 Forge）。</p>
 */
public final class GenUiTextures {

    /** 输入：3D 牌图集。 */
    private static final File SRC_ATLAS = new File(
            "src/main/resources/assets/mahjong/textures/block/table_atlas.png");
    /** 输出：UI 图集。 */
    private static final File OUT = new File(
            "src/main/resources/assets/mahjong/textures/gui/ui.png");
    /** 输出：2 倍预览图（垫一层棋盘格，方便看透明区域）。 */
    private static final File PREVIEW = new File("docs/ui-atlas-preview.png");

    /** 预览放大倍数（1024² 放大 2 倍到 2048²，够看）。 */
    private static final int PREVIEW_SCALE = 2;

    private GenUiTextures() {
    }

    public static void main(String[] args) throws Exception {
        BufferedImage ui = new BufferedImage(UiAtlas.SIZE, UiAtlas.SIZE,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = ui.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        panel(ui, g);
        for (int state = 0; state < UiAtlas.BTN_STATES; state++) {
            button(ui, g, state);
        }
        divider(ui, g);
        icons(ui, g);
        g.dispose();

        if (!miniTiles(ui)) {
            System.out.println("  [X] 读不到 " + SRC_ATLAS.getPath() + "，小牌面没生成");
            return;
        }

        OUT.getParentFile().mkdirs();
        ImageIO.write(ui, "PNG", OUT);
        System.out.println("wrote " + OUT.getPath() + "  " + ui.getWidth() + "x" + ui.getHeight());

        if (PREVIEW.getParentFile().mkdirs()) {
            // 目录刚建出来
        }
        ImageIO.write(preview(ui), "PNG", PREVIEW);
        System.out.println("wrote " + PREVIEW.getPath() + "  (x" + PREVIEW_SCALE + " 预览)");
    }

    // ================================================================
    // 九宫格：面板 / 按钮
    // ================================================================

    /** 面板：墨绿底、金描边、象牙内衬、2 px 圆角。 */
    private static void panel(BufferedImage img, Graphics2D g) {
        int[] r = UiAtlas.panel();
        int x = r[0];
        int y = r[1];
        int s = r[2];
        fill(img, x, y, s, s, UiTheme.PANEL_BG);
        border(img, x, y, s, s, UiTheme.alpha(UiTheme.GOLD, 1f));
        border(img, x + 1, y + 1, s - 2, s - 2, UiTheme.alpha(UiTheme.IVORY, 0.10f));
        // 四角切掉 2 px，九宫格拼起来就是圆角
        roundCorners(img, x, y, s, s, UiTheme.RADIUS);
    }

    /** 按钮四态。 */
    private static void button(BufferedImage img, Graphics2D g, int state) {
        int[] r = UiAtlas.button(state);
        int x = r[0];
        int y = r[1];
        int s = r[2];

        int base;
        int edge;
        switch (state) {
            case UiAtlas.BTN_HOVER -> {
                base = 0xF236604E;                       // 比 normal 亮一档
                edge = UiTheme.alpha(UiTheme.GOLD, 1f);
            }
            case UiAtlas.BTN_PRESSED -> {
                base = 0xF21B382C;                       // 按下去：更暗
                edge = UiTheme.alpha(UiTheme.GOLD, 0.78f);
            }
            case UiAtlas.BTN_DISABLED -> {
                base = 0xC83A3F3C;
                edge = UiTheme.alpha(0x8A8A8A, 0.42f);
            }
            default -> {
                base = 0xF0274A3B;
                edge = UiTheme.alpha(UiTheme.GOLD, 0.55f);
            }
        }
        fill(img, x, y, s, s, base);
        border(img, x, y, s, s, edge);

        if (state != UiAtlas.BTN_DISABLED) {
            // 上沿一道象牙高光、下沿一道黑，做出"凸起"
            hLine(img, x + 1, y + 1, s - 2, UiTheme.alpha(UiTheme.IVORY, state == UiAtlas.BTN_HOVER ? 0.34f : 0.16f));
            hLine(img, x + 1, y + s - 2, s - 2, UiTheme.alpha(0x000000, 0.42f));
        } else {
            hLine(img, x + 1, y + s - 2, s - 2, UiTheme.alpha(0x000000, 0.22f));
        }
        roundCorners(img, x, y, s, s, UiTheme.RADIUS);
    }

    /** 分隔线：金线 + 下面的阴影。 */
    private static void divider(BufferedImage img, Graphics2D g) {
        int[] r = UiAtlas.divider();
        hLine(img, r[0], r[1], r[2], UiTheme.alpha(UiTheme.GOLD, 0.45f));
        hLine(img, r[0], r[1] + 1, r[2], UiTheme.alpha(0x000000, 0.30f));
    }

    // ================================================================
    // 图标
    // ================================================================

    private static void icons(BufferedImage img, Graphics2D g) {
        drawIcon(img, g, UiAtlas.ICON_SEAT, GenUiTextures::iconSeat);
        drawIcon(img, g, UiAtlas.ICON_DICE, GenUiTextures::iconDice);
        drawIcon(img, g, UiAtlas.ICON_TILE, GenUiTextures::iconTile);
        drawIcon(img, g, UiAtlas.ICON_WALLET, GenUiTextures::iconWallet);
        drawIcon(img, g, UiAtlas.ICON_CLOCK, GenUiTextures::iconClock);
        drawIcon(img, g, UiAtlas.ICON_DOTS, GenUiTextures::iconDots);
    }

    private interface Painter {
        void paint(Graphics2D g);
    }

    private static void drawIcon(BufferedImage img, Graphics2D g, int id, Painter painter) {
        int[] r = UiAtlas.icon(id);
        Graphics2D c = (Graphics2D) g.create();
        c.translate(r[0], r[1]);
        // 注意：new Color(int, true) 把这个 int 当 **ARGB** 解析，高字节是 alpha。
        // UiTheme 里的颜色是 0xRRGGBB（高字节 0），直接传进去会变成"全透明"——
        // 第一版就是这样：图集生成成功、零报错、图标位置一片空。必须补上不透明的 alpha。
        c.setColor(new Color(UiTheme.IVORY | 0xFF000000, true));
        painter.paint(c);
        c.dispose();
    }

    /** 座位：一个圆脑袋 + 一个肩膀弧。 */
    private static void iconSeat(Graphics2D g) {
        g.fill(new Ellipse2D.Double(5.5, 2.5, 5, 5));
        g.fill(new RoundRectangle2D.Double(2.5, 9.0, 11, 5.5, 5.5, 5.5));
    }

    /** 骰子：圆角方框 + 三个点。 */
    private static void iconDice(Graphics2D g) {
        g.setStroke(new BasicStroke(1.4f));
        g.draw(new RoundRectangle2D.Double(2.5, 2.5, 11, 11, 3, 3));
        g.fill(new Ellipse2D.Double(5.0, 5.0, 2.2, 2.2));
        g.fill(new Ellipse2D.Double(8.8, 8.8, 2.2, 2.2));
        g.fill(new Ellipse2D.Double(8.8, 5.0, 2.2, 2.2));
    }

    /** 一张牌：竖着的圆角矩形 + 一条横纹。 */
    private static void iconTile(Graphics2D g) {
        g.fill(new RoundRectangle2D.Double(5.0, 1.5, 6, 13, 1.6, 1.6));
        g.setColor(new Color(UiTheme.INK | 0xFF000000, true));
        g.fill(new RoundRectangle2D.Double(6.6, 3.6, 2.8, 2.8, 1.0, 1.0));
        g.fill(new RoundRectangle2D.Double(6.6, 8.4, 2.8, 2.8, 1.0, 1.0));
    }

    /** 钱袋：下面一个圆肚子，上面一个扎口。 */
    private static void iconWallet(Graphics2D g) {
        g.fill(new Ellipse2D.Double(2.5, 5.5, 11, 9.5));
        g.fill(new RoundRectangle2D.Double(6.0, 2.0, 4, 4.5, 2, 2));
        g.setColor(new Color(UiTheme.INK | 0xFF000000, true));
        g.fill(new RoundRectangle2D.Double(5.6, 7.6, 4.8, 1.6, 0.8, 0.8));
    }

    /** 时钟：圆圈 + 两根指针。 */
    private static void iconClock(Graphics2D g) {
        g.setStroke(new BasicStroke(1.4f));
        g.draw(new Ellipse2D.Double(2.0, 2.0, 12, 12));
        g.fill(new RoundRectangle2D.Double(7.4, 4.6, 1.4, 4.4, 0.7, 0.7));
        g.fill(new RoundRectangle2D.Double(7.8, 8.0, 3.4, 1.4, 0.7, 0.7));
    }

    /** 骰点：四个点。 */
    private static void iconDots(Graphics2D g) {
        double d = 3.2;
        double a = 3.6;
        double b = 9.2;
        g.fill(new Ellipse2D.Double(a, a, d, d));
        g.fill(new Ellipse2D.Double(b, a, d, d));
        g.fill(new Ellipse2D.Double(a, b, d, d));
        g.fill(new Ellipse2D.Double(b, b, d, d));
    }

    // ================================================================
    // 小牌面
    // ================================================================

    /** 从 3D 图集裁 128×176，1:1 贴进图集的小牌面区（GUI 图集无 mipmap，缩小由 GPU 做）。 */
    private static boolean miniTiles(BufferedImage ui) throws Exception {
        if (!SRC_ATLAS.isFile()) {
            return false;
        }
        BufferedImage atlas = ImageIO.read(SRC_ATLAS);
        if (atlas == null) {
            return false;
        }
        int slots = UiAtlas.MINI_COLS * UiAtlas.MINI_ROWS;
        for (int slot = 0; slot < slots; slot++) {
            int[] src = mahjong.mc.layout.TileAtlas.rect(slot);
            int sw = src[2] - src[0];
            int sh = src[3] - src[1];
            BufferedImage small = boxDownscale(atlas, src[0], src[1], sw, sh,
                    UiAtlas.MINI_W, UiAtlas.MINI_H);
            int[] dst = UiAtlas.mini(slot);
            Graphics2D g = ui.createGraphics();
            g.drawImage(small, dst[0], dst[1], null);
            g.dispose();
        }
        return true;
    }

    /**
     * 面积平均缩小（box filter）。
     *
     * <p>要求 {@code sw % dw == 0 && sh % dh == 0}。现在源和目标都是 128×176（1:1），
     * 比率 1，逐像素原样复制；这个函数留着以后改小尺寸时仍然精确。</p>
     */
    private static BufferedImage boxDownscale(BufferedImage src, int sx, int sy,
                                              int sw, int sh, int dw, int dh) {
        BufferedImage out = new BufferedImage(dw, dh, BufferedImage.TYPE_INT_ARGB);
        int bx = Math.max(1, sw / dw);
        int by = Math.max(1, sh / dh);
        for (int y = 0; y < dh; y++) {
            for (int x = 0; x < dw; x++) {
                long a = 0;
                long r = 0;
                long gg = 0;
                long b = 0;
                int n = 0;
                for (int dy = 0; dy < by; dy++) {
                    for (int dx = 0; dx < bx; dx++) {
                        int px = sx + x * bx + dx;
                        int py = sy + y * by + dy;
                        if (px >= src.getWidth() || py >= src.getHeight()) {
                            continue;
                        }
                        int argb = src.getRGB(px, py);
                        int alpha = (argb >>> 24) & 0xFF;
                        // 透明像素不参与颜色平均，否则边缘会发黑
                        a += alpha;
                        r += ((argb >> 16) & 0xFF) * alpha;
                        gg += ((argb >> 8) & 0xFF) * alpha;
                        b += (argb & 0xFF) * alpha;
                        n++;
                    }
                }
                if (n == 0 || a == 0) {
                    out.setRGB(x, y, 0);
                    continue;
                }
                int alpha = (int) (a / n);
                int cr = (int) (r / a);
                int cg = (int) (gg / a);
                int cb = (int) (b / a);
                out.setRGB(x, y, (alpha << 24) | (cr << 16) | (cg << 8) | cb);
            }
        }
        return out;
    }

    // ================================================================
    // 小工具
    // ================================================================

    private static void fill(BufferedImage img, int x, int y, int w, int h, int argb) {
        for (int dy = 0; dy < h; dy++) {
            for (int dx = 0; dx < w; dx++) {
                blit(img, x + dx, y + dy, argb);
            }
        }
    }

    /** src-over：把 {@code argb} 叠到已有像素上。 */
    private static void blit(BufferedImage img, int x, int y, int argb) {
        if (x < 0 || y < 0 || x >= img.getWidth() || y >= img.getHeight()) {
            return;
        }
        int dst = img.getRGB(x, y);
        int sa = (argb >>> 24) & 0xFF;
        if (sa == 0) {
            return;
        }
        if (sa == 255) {
            img.setRGB(x, y, argb);
            return;
        }
        int da = (dst >>> 24) & 0xFF;
        int sr = (argb >> 16) & 0xFF;
        int sg = (argb >> 8) & 0xFF;
        int sb = argb & 0xFF;
        int dr = (dst >> 16) & 0xFF;
        int dg = (dst >> 8) & 0xFF;
        int db = dst & 0xFF;
        float as = sa / 255f;
        float ad = da / 255f;
        float ao = as + ad * (1 - as);
        if (ao <= 0) {
            img.setRGB(x, y, 0);
            return;
        }
        int or = Math.round((sr * as + dr * ad * (1 - as)) / ao);
        int og = Math.round((sg * as + dg * ad * (1 - as)) / ao);
        int ob = Math.round((sb * as + db * ad * (1 - as)) / ao);
        int oa = Math.round(ao * 255);
        img.setRGB(x, y, (oa << 24) | (clamp(or) << 16) | (clamp(og) << 8) | clamp(ob));
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** 1 px 边框（画在矩形最外圈）。 */
    private static void border(BufferedImage img, int x, int y, int w, int h, int argb) {
        hLine(img, x, y, w, argb);
        hLine(img, x, y + h - 1, w, argb);
        vLine(img, x, y, h, argb);
        vLine(img, x + w - 1, y, h, argb);
    }

    private static void hLine(BufferedImage img, int x, int y, int w, int argb) {
        for (int i = 0; i < w; i++) {
            blit(img, x + i, y, argb);
        }
    }

    private static void vLine(BufferedImage img, int x, int y, int h, int argb) {
        for (int i = 0; i < h; i++) {
            blit(img, x, y + i, argb);
        }
    }

    /** 把圆角外面的像素抹掉（2 px 圆角只影响四个角的 1×1）。 */
    private static void roundCorners(BufferedImage img, int x, int y, int w, int h, int radius) {
        for (int dy = 0; dy < radius; dy++) {
            for (int dx = 0; dx < radius; dx++) {
                // 只用"到角点的曼哈顿距离 > radius"来切，2 px 圆角就是切掉 1 个像素
                if (dx + dy < radius - 1) {
                    img.setRGB(x + dx, y + dy, 0);
                    img.setRGB(x + w - 1 - dx, y + dy, 0);
                    img.setRGB(x + dx, y + h - 1 - dy, 0);
                    img.setRGB(x + w - 1 - dx, y + h - 1 - dy, 0);
                }
            }
        }
    }

    /** 4 倍最近邻放大 + 棋盘格垫底，用来肉眼检查整张图集。 */
    private static BufferedImage preview(BufferedImage src) {
        int w = src.getWidth() * PREVIEW_SCALE;
        int h = src.getHeight() * PREVIEW_SCALE;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int cx = (x / 8 + y / 8) % 2 == 0 ? 0x33 : 0x22;
                out.setRGB(x, y, (0xFF << 24) | (cx << 16) | (cx << 8) | cx);
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = src.getRGB(x / PREVIEW_SCALE, y / PREVIEW_SCALE);
                if (((p >>> 24) & 0xFF) > 0) {
                    out.setRGB(x, y, p | 0xFF000000);
                }
            }
        }
        // 标出各个区域的分界，方便对坐标
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(0xFF00FF));
        g.setStroke(new BasicStroke(1f));
        int[] r = UiAtlas.panel();
        g.drawRect(r[0] * PREVIEW_SCALE, r[1] * PREVIEW_SCALE,
                (UiAtlas.NINE_SRC * (1 + UiAtlas.BTN_STATES)) * PREVIEW_SCALE - 1,
                UiAtlas.NINE_SRC * PREVIEW_SCALE - 1);
        g.setColor(new Color(0x00FFFF));
        g.drawRect(0, UiAtlas.MINI_Y0 * PREVIEW_SCALE,
                UiAtlas.MINI_W * UiAtlas.MINI_COLS * PREVIEW_SCALE - 1,
                UiAtlas.MINI_H * UiAtlas.MINI_ROWS * PREVIEW_SCALE - 1);
        g.dispose();
        return out;
    }
}
