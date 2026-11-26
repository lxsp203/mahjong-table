import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import mahjong.mc.layout.TableGeom;

/**
 * 生成牌桌贴图。
 *
 * <h2>为什么不手画分区</h2>
 * <p>桌面上的手牌带 / 副露区 / 牌河 / 牌墙环，<b>全部由 {@link TableGeom} 的常量算出来</b>，
 * 和 {@code Layout} 用的是同一份数字。改任何一个尺寸，重跑 {@code gen-textures.bat}
 * 贴图就跟着变 —— <b>贴图和布局在结构上不可能对不上</b>。</p>
 *
 * <h2>分区是怎么定的</h2>
 * <p>桌面上的"半径"是<b>切比雪夫距离</b> {@code max(|x|,|z|)}，所以每一层是一个同心方环。
 * 但牌河和手牌带不是整圈，是<b>每个座位一段</b>（宽 6 列 / 14 格位），
 * 所以还要把坐标转到座位坐标系里判断。</p>
 *
 * <p>产出到 {@code src/main/resources/assets/mahjong/textures/block/}：</p>
 * <ul>
 *   <li>{@code table_top.png} 256×256 —— 整个 2×2 桌面</li>
 *   <li>{@code table_wood.png} 64×64 —— 木料（侧板 / 裙板 / 桌腿）</li>
 * </ul>
 */
public final class GenTableTextures {

    private static final int TOP = 512;
    private static final int WOOD = 64;
    /** 相对 256 基准的缩放，用来放像素级的细节（字体、线宽、边距）。 */
    private static final double SCALE = TOP / 256.0;
    /** 每格多少像素。 */
    private static final double PX_PER_BLOCK = TOP / TableGeom.TABLE_SIZE;

    // ---- 木料 ----
    private static final int W_DARK = 0x3A2414;
    private static final int W_MID = 0x5C3B22;
    private static final int W_LIGHT = 0x7C5334;

    // ---- 金线 ----
    private static final int GOLD = 0xC9A963;
    private static final int GOLD_HI = 0xE8CE94;
    private static final int GOLD_MID = 0xA8884A;

    // ---- 绒布 ----
    private static final int F_MID = 0x1E5E4F;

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
        File dir = new File("src/main/resources/assets/mahjong/textures/block");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + dir.getAbsolutePath());
        }
        ImageIO.write(atlas(), "PNG", new File(dir, "table_atlas.png"));

        // 物品栏图标：桌面缩小到 64x64（item/generated 要求 1:1 的正方形贴图）
        BufferedImage icon = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D ga = icon.createGraphics();
        ga.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        ga.drawImage(top(), 0, 0, 64, 64, null);
        ga.dispose();
        ImageIO.write(icon, "PNG", new File(dir, "table_icon.png"));

        // 调试图：同一份 classify，只是换成高饱和配色，用来核对分区边界
        File docs = new File("docs");
        if (!docs.isDirectory() && !docs.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + docs.getAbsolutePath());
        }
        ImageIO.write(zoneDebug(), "PNG", new File(docs, "table-zones-debug.png"));

        System.out.println("写出 table_top.png (" + TOP + "x" + TOP + ") 与 table_wood.png (64x64) 到 "
                + dir.getAbsolutePath());
        System.out.println("写出 docs/table-zones-debug.png（高饱和分区图，核对边界用）");
        System.out.printf("每格 %.1f px；墙环 %.0f~%.0f px，牌河 %.0f~%.0f px，手牌带 %.0f~%.0f px%n",
                PX_PER_BLOCK,
                TableGeom.WALL_IN * PX_PER_BLOCK, TableGeom.WALL_OUT * PX_PER_BLOCK,
                TableGeom.RIVER_IN * PX_PER_BLOCK, TableGeom.RIVER_OUT * PX_PER_BLOCK,
                TableGeom.BAND_IN * PX_PER_BLOCK, TableGeom.BAND_OUT * PX_PER_BLOCK);
    }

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

    // ================================================================
    // 桌面
    // ================================================================

    private static BufferedImage top() {
        BufferedImage img = new BufferedImage(TOP, TOP, BufferedImage.TYPE_INT_ARGB);

        // 1. 先算每个像素属于哪个区
        byte[] zone = new byte[TOP * TOP];
        for (int py = 0; py < TOP; py++) {
            double wz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            for (int px = 0; px < TOP; px++) {
                double wx = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                zone[py * TOP + px] = classify(wx, wz);
            }
        }

        // 2. 铺底色
        double cx = TOP / 2.0;
        for (int py = 0; py < TOP; py++) {
            for (int px = 0; px < TOP; px++) {
                byte z = zone[py * TOP + px];
                if (z == Z_RIM) {
                    img.setRGB(px, py, woodAt(px, py, grainRow(py)));
                } else {
                    img.setRGB(px, py, feltFor(z, px, py, cx));
                }
            }
        }

        // 3. 区内的格位线（牌河 6×4、手牌带 14 格）
        gridLines(img, zone);
        // 4. 区与区之间的描边
        borders(img, zone);
        // 5. 中央的暗纹
        medallion(img);

        // 6. 四角的金云纹（仙舟风格）
        cornerClouds(img);

        return img;
    }

    /**
     * 四角金云纹。
     *
     * <p>位置选在"空绒布"上：半径约 1.36 格、45° 方向 —— 那里既不在牌河矩形里，
     * 也不在手牌带里，铺满牌之后依然露得出来。</p>
     */
    private static void cornerClouds(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke((float) (2.2 * SCALE), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0xC9, 0xA9, 0x63, 130));

        int half = TOP / 2;
        int off = (int) Math.round(1.36 * PX_PER_BLOCK);
        double size = 0.30 * PX_PER_BLOCK;

        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                cloud(g, half + sx * off, half + sy * off, size);
            }
        }
        g.dispose();
    }

    /** 一朵简化的祥云：三个云头 + 两圈云尾。 */
    private static void cloud(Graphics2D g, double cx, double cy, double r) {
        g.draw(new Ellipse2D.Double(cx - r * 0.75, cy - r * 0.35, r * 0.95, r * 0.85));
        g.draw(new Ellipse2D.Double(cx - r * 0.10, cy - r * 0.60, r * 0.85, r * 0.80));
        g.draw(new Ellipse2D.Double(cx - r * 0.95, cy - r * 0.05, r * 0.75, r * 0.70));
        g.drawArc((int) (cx - r * 0.55), (int) (cy + r * 0.15), (int) (r * 1.15), (int) (r * 0.95), 190, 160);
        g.drawArc((int) (cx + r * 0.10), (int) (cy + r * 0.05), (int) (r * 0.80), (int) (r * 0.70), 200, 140);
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
            double along;
            double r;
            switch (seat) {
                case 0:
                    along = z;
                    r = x;
                    break;
                case 1:
                    along = -x;
                    r = z;
                    break;
                case 2:
                    along = -z;
                    r = -x;
                    break;
                default:
                    along = x;
                    r = -z;
                    break;
            }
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

    /** 各区的绒布底色：中央压暗、牌河提亮、手牌带再亮一点，靠明度区分。 */
    private static int feltFor(byte zone, int px, int py, double cx) {
        int base = switch (zone) {
            case Z_CENTER -> -13;
            case Z_WALL -> -5;
            case Z_RIVER -> 7;
            case Z_MELD -> 5;
            case Z_BAND -> 10;
            default -> 0;
        };

        double dx = (px - cx) / cx;
        double dy = (py - cx) / cx;
        double d = Math.min(1.0, Math.sqrt(dx * dx + dy * dy) / 1.28);

        int weave = ((px / 2 + py / 2) % 2 == 0) ? 3 : -2;
        int noise = ((px * 31 + py * 17) % 7) - 3;
        int v = base + weave + noise + 3 + (int) (-26 * d);

        // 手牌带：右端（along 为负）偏暖，暗示副露从那一头长出来。
        // 边界是动态的（取决于已经碰了几次），所以这里只做渐变，不画死线。
        if (zone == Z_BAND || zone == Z_MELD) {
            double x = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            double z = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
            double along = Math.abs(x) > Math.abs(z)
                    ? (x > 0 ? z : -z)
                    : (z > 0 ? -x : x);
            double warmth = Math.max(0, Math.min(1, -along / HAND_HALF));
            int rgb = shade(F_MID, v + (int) (warmth * 8));
            int r = Math.min(255, ((rgb >> 16) & 0xFF) + (int) (warmth * 26));
            int b = Math.max(0, (rgb & 0xFF) - (int) (warmth * 16));
            return 0xFF000000 | (r << 16) | (((rgb >> 8) & 0xFF) << 8) | b;
        }

        return shade(F_MID, v);
    }

    // ================================================================

    /** 牌河 6×4 的格位线、手牌带 14 格的分隔线。 */
    private static void gridLines(BufferedImage img, byte[] zone) {
        for (int py = 0; py < TOP; py++) {
            for (int px = 0; px < TOP; px++) {
                byte z = zone[py * TOP + px];
                if (z != Z_RIVER && z != Z_BAND && z != Z_MELD) {
                    continue;
                }
                double x = (px + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;
                double zz = (py + 0.5) / PX_PER_BLOCK - TableGeom.TABLE_HALF;

                boolean onLine = false;
                for (int seat = 0; seat < 4 && !onLine; seat++) {
                    double along;
                    double r;
                    switch (seat) {
                        case 0:
                            along = zz;
                            r = x;
                            break;
                        case 1:
                            along = -x;
                            r = zz;
                            break;
                        case 2:
                            along = -zz;
                            r = -x;
                            break;
                        default:
                            along = x;
                            r = -zz;
                            break;
                    }
                    double step = TableGeom.TILE_W;
                    double a = along / step;
                    if (Math.abs(a - Math.rint(a)) * step < 0.006) {
                        onLine = true;
                    }
                    if (z == Z_RIVER) {
                        double b = (r - TableGeom.RIVER_IN) / TableGeom.RIVER_ROW_STEP;
                        onLine |= Math.abs(b - Math.rint(b)) * TableGeom.RIVER_ROW_STEP < 0.006;
                    }
                }
                if (onLine) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -9));
                }
            }
        }
    }

    /** 区与区的交界画一条暗线，边界自动跟常量走。 */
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
                    img.setRGB(px, py, shade(img.getRGB(px, py), -20));
                }
            }
        }
        // 交界内侧再补一圈亮线，做出"凹槽"的感觉
        for (int py = 1; py < TOP - 1; py++) {
            for (int px = 1; px < TOP - 1; px++) {
                byte z = zone[py * TOP + px];
                if (zone[(py - 1) * TOP + px] != z || zone[py * TOP + px - 1] != z) {
                    img.setRGB(px, py, shade(img.getRGB(px, py), -10));
                }
            }
        }
    }

    /**
     * 中央方区的暗纹：靠墙的一圈内框 + 中心十字（发牌区）。
     *
     * <p>刻意留出中间大片空白 —— 那里要放东南西北四个方位字。</p>
     */
    private static void medallion(BufferedImage img) {
        int inner = (int) Math.round(TableGeom.WALL_IN * PX_PER_BLOCK);
        int c = TOP / 2;
        int a = (int) Math.round(5 * SCALE);
        int b = (int) Math.round(7 * SCALE);
        box(img, c - inner + a, c - inner + a, c + inner - a, c + inner - a, shade(F_MID, 9));
        box(img, c - inner + b, c - inner + b, c + inner - b, c + inner - b, shade(F_MID, 3));
        int arm = (int) Math.round(12 * SCALE);
        for (int i = -arm; i <= arm; i++) {
            img.setRGB(c + i, c, GOLD);
            img.setRGB(c, c + i, GOLD);
        }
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
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, (int) Math.round(18 * SCALE)));
        g.setColor(new Color(0xC9, 0xA9, 0x63, 170));
        FontMetrics fm = g.getFontMetrics();

        for (int seat = 0; seat < 4; seat++) {
            double x = 0;
            double z = 0;
            switch (seat) {
                case 0:
                    x = r;
                    break;
                case 1:
                    z = r;
                    break;
                case 2:
                    x = -r;
                    break;
                default:
                    z = -r;
                    break;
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

    private static void box(BufferedImage img, int x0, int y0, int x1, int y1, int rgb) {
        for (int x = x0; x <= x1; x++) {
            img.setRGB(x, y0, rgb);
            img.setRGB(x, y1, rgb);
        }
        for (int y = y0; y <= y1; y++) {
            img.setRGB(x0, y, rgb);
            img.setRGB(x1, y, rgb);
        }
    }

    // ================================================================
    // 木料
    // ================================================================

    /** 金料：给桌腿箍、层间饰线用。 */
    private static BufferedImage gold() {
        BufferedImage img = new BufferedImage(WOOD, WOOD, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < WOOD; y++) {
            for (int x = 0; x < WOOD; x++) {
                int streak = ((x * 7 + y * 3) % 11) - 5;
                img.setRGB(x, y, shade(GOLD_MID, 10 + streak));
            }
        }
        for (int x = 0; x < WOOD; x++) {
            img.setRGB(x, 0, GOLD_HI);
            img.setRGB(x, 1, shade(GOLD_HI, -10));
            img.setRGB(x, WOOD - 1, shade(GOLD_MID, -20));
        }
        return img;
    }
    private static BufferedImage wood() {
        BufferedImage img = new BufferedImage(WOOD, WOOD, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < WOOD; y++) {
            int rowTone = grainRow(y);
            for (int x = 0; x < WOOD; x++) {
                img.setRGB(x, y, woodAt(x, y, rowTone));
            }
        }
        for (int x = 0; x < WOOD; x++) {
            img.setRGB(x, 0, shade(W_LIGHT, 6));
            img.setRGB(x, 1, shade(W_LIGHT, -2));
            img.setRGB(x, WOOD - 1, shade(W_DARK, -8));
        }
        return img;
    }

    private static int grainRow(int y) {
        int a = (y * 5) % 17 - 8;
        int b = ((y / 7) % 3) - 1;
        return a + b * 3;
    }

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

    // ================================================================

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
    // 图集：桌面 + 木料 + 金料 三块拼一张
    //
    // 为什么合并：三个独立贴图 + 三个 RenderType 在游戏里被绑成了同一张
    // （全都画成了金料色）。一张图集 + 一个 RenderType 从根上没有这个问题，
    // 还省成一次 draw call。
    //
    // 布局（1024x1024）：
    //   桌面  (0,0)     512x512   uv 0.0000~0.5000
    //   木料  (512,0)    64x64    uv 0.5000~0.5625, 0.0000~0.0625
    //   金料  (512,64)   64x64    uv 0.5000~0.5625, 0.0625~0.1250
    // ================================================================

    private static final int ATLAS = 1024;

    private static BufferedImage atlas() throws Exception {
        BufferedImage img = new BufferedImage(ATLAS, ATLAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.drawImage(top(), 0, 0, null);
        g.drawImage(wood(), 512, 0, null);
        g.drawImage(gold(), 512, 64, null);
        g.dispose();
        System.out.println("图集布局：桌面(0,0)512²  木料(512,0)64²  金料(512,64)64²");
        return img;
    }
}
