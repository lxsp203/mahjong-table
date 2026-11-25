import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;

import javax.imageio.ImageIO;

/**
 * 生成牌桌贴图。产出直接写进 {@code src/main/resources/assets/mahjong/textures/block/}。
 *
 * <p>两张：</p>
 * <ul>
 *   <li>{@code table_top.png} 256×256 —— 整个 2×2 桌面一张图：木框 + 金线 + 绒布 + 中央暗纹</li>
 *   <li>{@code table_wood.png} 64×64 —— 木料，给侧板 / 裙板 / 桌腿用</li>
 * </ul>
 *
 * <p>木框宽度必须和 {@code TableGeom} 的布局对齐：桌面 2.0 格 = 256 px，
 * 所以 130.9 px/格；牌最外沿在 0.913 格，框从 0.913 到 1.0，正好 11 px。</p>
 *
 * <p>跑法：{@code gen-textures.bat}（在 mc/ 目录下）。</p>
 */
public final class GenTableTextures {

    private static final int TOP = 256;
    private static final int WOOD = 64;
    private static final int FRAME = 11;

    // ---- 木料 ----
    private static final int W_DARK = 0x3A2414;
    private static final int W_MID = 0x5C3B22;
    private static final int W_LIGHT = 0x7C5334;

    // ---- 金线 ----
    private static final int GOLD = 0xC9A963;
    private static final int GOLD_HI = 0xE8CE94;

    // ---- 绒布 ----
    private static final int F_DARK = 0x154438;
    private static final int F_MID = 0x1D5A4C;
    private static final int F_LIGHT = 0x2C7564;

    private GenTableTextures() {
    }

    public static void main(String[] args) throws Exception {
        File dir = new File("src/main/resources/assets/mahjong/textures/block");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir.getAbsolutePath());
        }
        ImageIO.write(top(), "PNG", new File(dir, "table_top.png"));
        ImageIO.write(wood(), "PNG", new File(dir, "table_wood.png"));
        System.out.println("写出 table_top.png (256x256) 与 table_wood.png (64x64) 到 " + dir.getAbsolutePath());
    }

    // ================================================================

    private static BufferedImage top() {
        BufferedImage img = new BufferedImage(TOP, TOP, BufferedImage.TYPE_INT_ARGB);

        // 1. 先铺两层木料当底色，让框里的纹理连续
        for (int y = 0; y < TOP; y++) {
            int rowTone = grainRow(y);
            for (int x = 0; x < TOP; x++) {
                img.setRGB(x, y, woodAt(x, y, rowTone));
            }
        }

        // 2. 绒布：留出 FRAME 宽的框
        int inner = TOP - FRAME;
        double cx = TOP / 2.0;
        for (int y = FRAME; y < inner; y++) {
            for (int x = FRAME; x < inner; x++) {
                img.setRGB(x, y, feltAt(x, y, cx));
            }
        }

        // 3. 绒布中央的暗纹（两道圆角方框，麻将桌很典型）
        medallion(img, 38);
        medallion(img, 46);

        // 4. 绒布内边一圈暗色，营造"框压住布"的层次
        line(img, FRAME, FRAME, inner - 1, FRAME, shade(F_DARK, -6));
        line(img, FRAME, FRAME, FRAME, inner - 1, shade(F_DARK, -6));
        line(img, FRAME, inner - 1, inner - 1, inner - 1, shade(F_DARK, 10));
        line(img, inner - 1, FRAME, inner - 1, inner - 1, shade(F_DARK, 10));

        // 5. 金线：压在木框和绒布的缝上
        line(img, FRAME - 1, FRAME - 1, inner, FRAME - 1, GOLD);
        line(img, FRAME - 1, FRAME - 1, FRAME - 1, inner, GOLD);
        line(img, FRAME - 1, inner, inner, inner, GOLD_HI);
        line(img, inner, FRAME - 1, inner, inner, GOLD_HI);

        // 6. 外缘倒角：上左提亮、下右压暗
        for (int i = 0; i < 2; i++) {
            int tone = W_LIGHT + (1 - i) * 0x08;
            line(img, i, i, TOP - 1 - i, i, tone);
            line(img, i, i, i, TOP - 1 - i, tone);
            int dark = shade(W_DARK, -6 + i * 4);
            line(img, i, TOP - 1 - i, TOP - 1 - i, TOP - 1 - i, dark);
            line(img, TOP - 1 - i, i, TOP - 1 - i, TOP - 1 - i, dark);
        }

        return img;
    }

    private static void medallion(BufferedImage img, int inset) {
        int x0 = inset;
        int x1 = TOP - 1 - inset;
        int tone = shade(F_LIGHT, -8);
        line(img, x0, x0, x1, x0, tone);
        line(img, x0, x1, x1, x1, tone);
        line(img, x0, x0, x0, x1, tone);
        line(img, x1, x0, x1, x1, tone);
        // 四角留个小缺口，别像个死板的方框
        int cut = 6;
        int bg = F_MID;
        line(img, x0, x0, x0 + cut, x0, bg);
        line(img, x1 - cut, x0, x1, x0, bg);
        line(img, x0, x1, x0 + cut, x1, bg);
        line(img, x1 - cut, x1, x1, x1, bg);
    }

    // ================================================================

    private static BufferedImage wood() {
        BufferedImage img = new BufferedImage(WOOD, WOOD, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < WOOD; y++) {
            int rowTone = grainRow(y);
            for (int x = 0; x < WOOD; x++) {
                img.setRGB(x, y, woodAt(x, y, rowTone));
            }
        }
        // 顶部一点高光、底部压暗，让立面有体积感
        for (int x = 0; x < WOOD; x++) {
            img.setRGB(x, 0, shade(W_LIGHT, 6));
            img.setRGB(x, 1, shade(W_LIGHT, -2));
            img.setRGB(x, WOOD - 1, shade(W_DARK, -8));
        }
        return img;
    }

    /** 每行的木纹明暗（一条行 = 一道纹理）。 */
    private static int grainRow(int y) {
        int a = (y * 5) % 17 - 8;
        int b = ((y / 7) % 3) - 1;
        return a + b * 3;
    }

    /** 木料像素：底色 + 行向纹理 + 细噪声 + 偶发深纹。 */
    private static int woodAt(int x, int y, int rowTone) {
        int noise = ((x * 13 + y * 29) % 7) - 3;
        int v = rowTone + noise;
        if ((y % 11) == 0) {
            v -= 9;
        }
        if ((y % 23) == 5) {
            v += 6;
        }
        return shade(v >= 0 ? W_LIGHT : W_MID, v);
    }

    /** 绒布像素：底色 + 织纹 + 径向压暗。 */
    private static int feltAt(int x, int y, double cx) {
        double dx = (x - cx) / cx;
        double dy = (y - cx) / cx;
        double d = Math.min(1.0, Math.sqrt(dx * dx + dy * dy) / 1.28);

        // 2×2 的织纹更明显，让一大片绿不至于死板
        int weave = ((x / 2 + y / 2) % 2 == 0) ? 3 : -2;
        int noise = ((x * 31 + y * 17) % 7) - 3;
        int v = 5 + (int) (-30 * d) + weave + noise;
        return shade(F_MID, v);
    }

    // ================================================================

    private static void line(BufferedImage img, int x0, int y0, int x1, int y1, int rgb) {
        int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= n; i++) {
            double t = n == 0 ? 0 : (double) i / n;
            int x = (int) Math.round(x0 + (x1 - x0) * t);
            int y = (int) Math.round(y0 + (y1 - y0) * t);
            if (x >= 0 && y >= 0 && x < img.getWidth() && y < img.getHeight()) {
                img.setRGB(x, y, 0xFF000000 | (rgb & 0xFFFFFF));
            }
        }
    }

    /** 在基色上加减一个亮度值，保持色相。 */
    private static int shade(int rgb, int delta) {
        int r = clamp(((rgb >> 16) & 0xFF) + delta);
        int g = clamp(((rgb >> 8) & 0xFF) + delta);
        int b = clamp((rgb & 0xFF) + delta);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    /** 保留：以后加随机的花纹时用。 */
    @SuppressWarnings("unused")
    private static final Random RNG = new Random(20261125L);
}
