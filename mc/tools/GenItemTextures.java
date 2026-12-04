import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

/**
 * 生成三个物品图标（16×16，<b>纯像素画</b>）：麻将桌 / 麻将钱包 / 骰子（D 组）。
 *
 * <h2>为什么这次一格一格画</h2>
 *
 * <p>A3 的按钮图标是 AWT 矢量 + 抗锯齿画的，缩到 16×16 是一团糊边，实机看过之后被去掉了。
 * 物品图标在物品栏里只有 16×16（GUI scale 2 时 32×32），任何抗锯齿都会被放大成灰边。
 * 所以这里不用 {@code Graphics2D} 画形状，而是<b>直接往 16×16 的像素矩阵里写颜色</b>：
 * 没有半透明边缘、没有字体、没有缩放，换机器也不会变。</p>
 *
 * <h2>三个图标分别长什么样</h2>
 * <ul>
 *   <li><b>麻将桌</b>：俯视 —— 深木框 + 金线 + 墨绿绒布 + 四张象牙牌 + 中央金牌；</li>
 *   <li><b>钱包</b>：墨绿荷包 + 金色抽绳 + 正面一张象牙牌（带朱红牌纹）；</li>
 *   <li><b>骰子</b>：象牙白 + 朱红五点 + 上左高光 / 下右阴影 / 一圈圆角描边。</li>
 * </ul>
 *
 * <p>跑法：{@code mc\gen-item-textures.bat}（只编译本文件，不需要 Forge）。
 * 输出三个 PNG 到 {@code assets/mahjong/textures/item/}，外加一张 10 倍预览
 * {@code docs/items-preview.png}（深底 / 浅底各一行，方便看透明边缘和对比度）。</p>
 *
 * <p>两个参数是可选的开发用法：{@code java GenItemTextures <图标目录> <预览路径>}，
 * 不给就用仓库里的默认路径。</p>
 */
public final class GenItemTextures {

    /** 物品图标的边长（Minecraft 的约定）。 */
    private static final int N = 16;

    // ================================================================
    // 调色板：只用这几支笔（和 UiTheme / 桌布牌面同一套国风色）
    // ================================================================

    private static final int CLEAR = 0x00000000;

    /** 描边：近黑的暖褐，比纯黑柔和。 */
    private static final int OUTLINE = 0xFF16100B;
    private static final int WOOD_D = 0xFF4A2E18;
    private static final int WOOD = 0xFF6E4522;
    private static final int WOOD_L = 0xFF8A5C2E;
    private static final int GOLD_D = 0xFF8C7238;
    private static final int GOLD = 0xFFC9A961;
    private static final int GOLD_L = 0xFFE8CE94;
    private static final int FELT_D = 0xFF224534;
    private static final int FELT = 0xFF2E5B45;
    private static final int FELT_L = 0xFF3B6E54;
    private static final int IVORY_D = 0xFFCFC4AC;
    private static final int IVORY = 0xFFF3EAD3;
    private static final int IVORY_L = 0xFFFFF8E7;
    private static final int RED = 0xFFA63528;
    private static final int GREEN = 0xFF2F7D5A;
    private static final int BLUE = 0xFF3A5E8A;
    /** 骰子外面的投影（唯一的半透明像素）。 */
    private static final int SHADOW = 0x50000000;

    // ================================================================
    // 输出
    // ================================================================

    private static final File DEFAULT_DIR =
            new File("src/main/resources/assets/mahjong/textures/item");
    private static final File DEFAULT_PREVIEW = new File("docs/items-preview.png");
    private static final int PREVIEW_SCALE = 10;

    private GenItemTextures() {
    }

    public static void main(String[] args) throws Exception {
        File dir = args.length > 0 ? new File(args[0]) : DEFAULT_DIR;
        File preview = args.length > 1 ? new File(args[1]) : DEFAULT_PREVIEW;
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("建不了目录：" + dir);
        }
        File parent = preview.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("建不了目录：" + parent);
        }

        int[][] table = table();
        int[][] wallet = wallet();
        int[][] dice = dice();

        write(table, new File(dir, "table.png"), "麻将桌");
        write(wallet, new File(dir, "wallet.png"), "麻将钱包");
        write(dice, new File(dir, "dice.png"), "骰子");
        preview(preview, table, wallet, dice);

        System.out.println("已生成：");
        System.out.println("  " + new File(dir, "table.png").getPath());
        System.out.println("  " + new File(dir, "wallet.png").getPath());
        System.out.println("  " + new File(dir, "dice.png").getPath());
        System.out.println("  " + preview.getPath());
    }

    // ================================================================
    // 麻将桌
    // ================================================================

    /**
     * 俯视麻将桌：16×16 满格。
     *
     * <pre>
     *   1px 描边 → 2px 木框 → 1px 金线 → 8×8 绒布
     *   绒布四角各一张 3×3 的牌（上下左右各留 2px 缝）
     *   正中央 2×2 金牌
     * </pre>
     */
    private static int[][] table() {
        int[][] p = new int[N][N];

        fill(p, 0, 0, 15, 15, OUTLINE);
        fill(p, 1, 1, 14, 14, WOOD);
        fill(p, 2, 2, 13, 13, WOOD);
        fill(p, 3, 3, 12, 12, GOLD);
        fill(p, 4, 4, 11, 11, FELT);

        // 木框：上左亮、下右暗，再点几粒木纹
        hline(p, 2, 1, 13, WOOD_L);
        vline(p, 1, 2, 13, WOOD_L);
        hline(p, 2, 14, 13, WOOD_D);
        vline(p, 14, 2, 13, WOOD_D);
        put(p, 5, 1, WOOD_D);
        put(p, 10, 1, WOOD_D);
        put(p, 3, 14, WOOD_D);
        put(p, 8, 14, WOOD_D);
        put(p, 1, 6, WOOD_D);
        put(p, 14, 10, WOOD_D);

        // 金线：上左亮、下右暗
        hline(p, 4, 3, 11, GOLD_L);
        vline(p, 3, 4, 11, GOLD_L);
        hline(p, 4, 12, 11, GOLD_D);
        vline(p, 12, 4, 11, GOLD_D);

        // 绒布：四张牌占掉四个边，中间留一个十字（真实牌桌也是四面牌墙围着桌心）
        // 只给外圈一点点暗，避免十字上出现"亮条"

        // 四张牌：3×3，中间留 2×2 的十字缝
        tile(p, 4, 4, RED);
        tile(p, 9, 4, GREEN);
        tile(p, 4, 9, BLUE);
        tile(p, 9, 9, RED);

        // 中央金牌（2×2，带一点斜面）
        put(p, 7, 7, GOLD_L);
        put(p, 8, 7, GOLD);
        put(p, 7, 8, GOLD);
        put(p, 8, 8, GOLD_D);

        return p;
    }

    /**
     * 一张 3×3 的牌：上排亮、中排牌面（中间 1px 牌纹）、下排右两格暗。
     *
     * @param mark 牌纹的颜色（朱红 / 墨绿 / 靛蓝）
     */
    private static void tile(int[][] p, int x, int y, int mark) {
        put(p, x, y, IVORY_L);
        put(p, x + 1, y, IVORY_L);
        put(p, x + 2, y, IVORY_L);
        put(p, x, y + 1, IVORY);
        put(p, x + 1, y + 1, mark);
        put(p, x + 2, y + 1, IVORY);
        put(p, x, y + 2, IVORY);
        put(p, x + 1, y + 2, IVORY_D);
        put(p, x + 2, y + 2, IVORY_D);
    }

    // ================================================================
    // 麻将钱包
    // ================================================================

    /**
     * 墨绿荷包：金色抽绳、上左亮下右暗、正面一张象牙牌。
     *
     * <p>轮廓按行给左右端点（含端点），每行先整行描边、再往内缩 1px 填布 ——
     * 这样圆角/收口都是 1px 的，不会出现双线。</p>
     */
    private static int[][] wallet() {
        int[][] p = new int[N][N];

        // 袋口的金结（2×2）
        put(p, 7, 1, GOLD_L);
        put(p, 8, 1, GOLD_D);

        // y → {x0, x1}；描边 + 填布
        int[][] rows = {
                {2, 5, 10},   // 颈
                {3, 4, 11},   // 肩
                {4, 3, 12},
                {5, 3, 12},
                {6, 3, 12},
                {7, 3, 12},
                {8, 3, 12},
                {9, 3, 12},
                {10, 3, 12},
                {11, 3, 12},
                {12, 3, 12},
                {13, 4, 11},
                {14, 5, 10},
        };
        for (int[] r : rows) {
            int y = r[0];
            int x0 = r[1];
            int x1 = r[2];
            hline(p, x0, y, x1, OUTLINE);
            if (x1 - x0 > 1) {
                hline(p, x0 + 1, y, x1 - 1, FELT);
            }
        }

        // 布面的明暗：左边一列亮、右边一列暗、最下面一行暗
        for (int[] r : rows) {
            int y = r[0];
            int x0 = r[1];
            int x1 = r[2];
            if (x1 - x0 <= 1) {
                continue;
            }
            put(p, x0 + 1, y, FELT_L);
            put(p, x1 - 1, y, FELT_D);
        }
        for (int y = 13; y <= 14; y++) {
            for (int x = 0; x < N; x++) {
                if (p[y][x] == FELT) {
                    p[y][x] = FELT_D;
                }
            }
        }

        // 金色抽绳：横向穿在肩部，两端露一个结
        hline(p, 5, 3, 10, GOLD_D);
        put(p, 4, 3, GOLD);
        put(p, 11, 3, GOLD);

        // 正面一张象牙牌（4×4，正中 2×2 朱红牌纹）
        put(p, 6, 6, IVORY_L);
        put(p, 7, 6, IVORY_L);
        put(p, 8, 6, IVORY_L);
        put(p, 9, 6, IVORY_L);
        put(p, 6, 7, IVORY);
        put(p, 7, 7, RED);
        put(p, 8, 7, RED);
        put(p, 9, 7, IVORY);
        put(p, 6, 8, IVORY);
        put(p, 7, 8, RED);
        put(p, 8, 8, RED);
        put(p, 9, 8, IVORY_D);
        put(p, 6, 9, IVORY_D);
        put(p, 7, 9, IVORY_D);
        put(p, 8, 9, IVORY_D);
        put(p, 9, 9, IVORY_D);

        return p;
    }

    // ================================================================
    // 骰子
    // ================================================================

    /** 象牙白骰子：14×14 圆角 + 朱红五点 + 一圈高光/阴影 + 右下投影。 */
    private static int[][] dice() {
        int[][] p = new int[N][N];

        // 右下投影（半透明，只在这里用）
        hline(p, 2, 15, 13, SHADOW);
        vline(p, 15, 2, 14, SHADOW);

        // 骰身
        fill(p, 1, 1, 14, 14, OUTLINE);
        fill(p, 2, 2, 13, 13, IVORY);

        // 圆角：四个角各切掉 1px
        put(p, 1, 1, CLEAR);
        put(p, 14, 1, CLEAR);
        put(p, 1, 14, CLEAR);
        put(p, 14, 14, CLEAR);

        // 上左高光 / 下右阴影
        hline(p, 2, 2, 13, IVORY_L);
        vline(p, 2, 2, 13, IVORY_L);
        hline(p, 2, 13, 13, IVORY_D);
        vline(p, 13, 2, 13, IVORY_D);

        // 五点
        pip(p, 3, 3);
        pip(p, 11, 3);
        pip(p, 7, 7);
        pip(p, 3, 11);
        pip(p, 11, 11);

        return p;
    }

    /** 一颗 2×2 的朱红骰点。 */
    private static void pip(int[][] p, int x, int y) {
        put(p, x, y, RED);
        put(p, x + 1, y, RED);
        put(p, x, y + 1, RED);
        put(p, x + 1, y + 1, RED);
    }

    // ================================================================
    // 像素工具
    // ================================================================

    private static void put(int[][] p, int x, int y, int argb) {
        if (x >= 0 && x < N && y >= 0 && y < N) {
            p[y][x] = argb;
        }
    }

    /** 实心矩形（含端点）。 */
    private static void fill(int[][] p, int x0, int y0, int x1, int y1, int argb) {
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                put(p, x, y, argb);
            }
        }
    }

    private static void hline(int[][] p, int x0, int y, int x1, int argb) {
        for (int x = x0; x <= x1; x++) {
            put(p, x, y, argb);
        }
    }

    private static void vline(int[][] p, int x, int y0, int y1, int argb) {
        for (int y = y0; y <= y1; y++) {
            put(p, x, y, argb);
        }
    }

    // ================================================================
    // 输出 / 预览
    // ================================================================

    private static BufferedImage image(int[][] p) {
        BufferedImage img = new BufferedImage(N, N, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                img.setRGB(x, y, p[y][x]);
            }
        }
        return img;
    }

    /**
     * 写一个图标，并做一次"真的画出来了"检查。
     *
     * <p>A3 的教训：图集生成成功、零报错、文件大小正常，但图标整块是透明的。
     * 所以这里数一遍不透明像素；少于 {@link #MIN_OPAQUE} 就直接失败，不留下坏图。</p>
     */
    private static void write(int[][] p, File file, String name) throws Exception {
        int opaque = 0;
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                if ((p[y][x] >>> 24) >= 0x80) {
                    opaque++;
                }
            }
        }
        if (opaque < MIN_OPAQUE) {
            throw new IllegalStateException(name + " 只有 " + opaque + " 个不透明像素，画坏了");
        }
        ImageIO.write(image(p), "png", file);
        System.out.println(name + "：不透明像素 " + opaque + "/256");
    }

    /** 一个 16×16 图标至少要占这么多格，否则多半是画空了。 */
    private static final int MIN_OPAQUE = 64;

    /**
     * 预览：深底 / 浅底各一行，10 倍最近邻放大（不插值，否则看不出像素边缘）。
     *
     * <p>预览里的中文用系统字体 + 抗锯齿 —— 它只是给人看的对照图，不进游戏。</p>
     */
    private static void preview(File file, int[][]... icons) throws Exception {
        int cell = N * PREVIEW_SCALE;
        int gap = 16;
        int gutter = 54;
        int labelH = 22;
        int margin = 16;
        int cols = icons.length;
        int width = margin * 2 + gutter + cols * cell + (cols - 1) * gap;
        int height = margin * 2 + 2 * (cell + labelH + gap);
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 14));

        String[] names = {"麻将桌", "麻将钱包", "骰子"};
        int[] backgrounds = {0xFF202020, 0xFFC8C8C8};
        String[] rows = {"深底", "浅底"};

        for (int row = 0; row < 2; row++) {
            int y = margin + row * (cell + labelH + gap);
            g.setColor(new Color(backgrounds[row], true));
            g.fillRect(margin, y, width - margin * 2, cell + labelH);
            g.setColor(row == 0 ? new Color(0xFFE8CE94) : new Color(0xFF3A2A18));
            g.drawString(rows[row], margin + 2, y + 16);
            for (int i = 0; i < cols; i++) {
                int x = margin + gutter + i * (cell + gap);
                g.drawImage(image(icons[i]), x, y + labelH, cell, cell, null);
                g.setColor(row == 0 ? new Color(0xFFF3EAD3) : new Color(0xFF2A2018));
                g.drawString(names[i], x + 4, y + 16);
            }
        }
        g.dispose();
        ImageIO.write(img, "png", file);
    }
}
