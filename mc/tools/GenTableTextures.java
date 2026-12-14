import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TileAtlas;

/**
 * 生成三套材质。table_surface 为独立的 2048² 桌布和木框，table_atlas 为牌、木料、
 * 金件及阴影使用的 2048² 图集。图集左上角保留 1024² 桌面缩略图供离线工具使用。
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
    private static final int GOLD_HI = 0xF0DCA8;
    private static final int GOLD_MID = 0xB08C4A;
    private static final int GOLD_DK = 0x6B5222;

    // ---- 绒布 ----
    private record Finish(String suffix, int felt, int timber, int backing, int ivory, int accent) {}
    private static final Finish[] FINISHES = {
        new Finish("",       0x185344, W_MID,    0x174E41, 0xE9F4D9, 0xE1BC75),
        new Finish("_blue",  0x234957, 0x34343A, 0x1D416F, 0xF3F6FF, 0xC7DDD3),
        new Finish("_amber", 0x702C36, 0x643521, 0xAC6325, 0xFFF0CF, 0xFFDC86)
    };
    private static Finish finish;
    private static int F_MID;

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
        for (Finish style : FINISHES) {
            finish = style;
            F_MID = style.felt;
            BufferedImage cloth = surface();
            ImageIO.write(cloth, "PNG", new File(dir, "table_surface" + style.suffix + ".png"));
            ImageIO.write(atlas(cloth), "PNG", new File(dir, "table_atlas" + style.suffix + ".png"));
        }
        finish = FINISHES[0];
        F_MID = finish.felt;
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

    // 与 docs/v081-table-concept.html 共用 500 × 500 构图。每 100 单位对应一个模型单位。
    private static BufferedImage surface() {
        int size = 2048;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int j = 0; j < size; j++) {
            double y = (j + .5) * 500 / size - 250;
            for (int i = 0; i < size; i++) {
                double x = (i + .5) * 500 / size - 250;
                double r = Math.max(Math.abs(x), Math.abs(y));
                int grain = hash(i, j);
                int color;
                if (r > 227.5) {
                    // 四根木框各顺着长边走纹，45° 接角。
                    double s = Math.abs(x) > Math.abs(y) ? y : x;
                    double t = r + .26*Math.sin(s*.042 + r*.27) + .15*Math.sin(s*.082);
                    double fibers = 5*Math.cos(t*3.4) + 2*Math.cos(t*12) + 3*Math.sin(t*.7);
                    if (Math.abs(Math.abs(x) - Math.abs(y)) < .35) fibers -= 26;
                    color = shade(finish.timber, (int) fibers + (grain & 3));
                } else {
                    double nap = ((grain & 15) - 7.5) * .48
                            + 1.35 * Math.sin((i+j)*1.56) + .9*Math.sin((i-j)*1.06)
                            + 1.3 * Math.sin(i*.033) * Math.sin(j*.041);
                    double dark = .16*smoothstep(160, 227, r) + .35*smoothstep(222, 228, r);
                    color = shade(mix(F_MID, 0x061410, dark), (int)Math.round(nap));
                }
                img.setRGB(i, j, color);
            }
        }
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.translate(size/2, size/2);
        g.scale(size/500., size/500.);
        ink(g, .85f, 115);
        g.drawRect(-222,-222,444,444);
        g.drawOval(-43,-43,86,86);
        ink(g, .8f, 76);
        g.drawOval(-39,-39,78,78);
        for (int n=0; n<4; n++) {
            AffineTransform saved = g.getTransform();
            g.rotate((n-1)*Math.PI/2);
            // 扶手外圈回纹。内侧另有一圈几何铜条。
            ink(g, .72f, 150);
            g.drawLine(-244,-245,244,-245);
            for (int k=-10;k<10;k++) {
                int u = k*11;
                line(g,u,-243,u+9,-243,u+9,-239,u+3,-239,u+3,-241,u+6,-241);
            }
            ink(g, 1.05f, 108);
            for (int sign : new int[]{-1,1}) {
                line(g,sign*33,129,sign*39,129,sign*39,135);
                line(g,sign*33,197,sign*39,197,sign*39,191);
            }
            g.drawLine(-6,103,6,103);
            Path2D.Double petal = new Path2D.Double();
            petal.moveTo(-26,21);
            petal.quadTo(-14,16,-8,26);
            petal.lineTo(0,35);
            petal.lineTo(8,26);
            petal.quadTo(14,16,26,21);
            petal.moveTo(-8,26);
            petal.quadTo(0,13,8,26);
            g.draw(petal);
            line(g,0,30,-3,26,0,22,3,26,0,30);
            if (finish == FINISHES[0]) clouds(g);
            else if (finish == FINISHES[1]) plum(g);
            else mountains(g);
            wind(g, "東南西北".substring(n,n+1));
            g.setTransform(saved);
        }
        g.dispose();
        return img;
    }

    private static void line(Graphics2D g, double... p) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(p[0], p[1]);
        for (int i=2; i<p.length; i+=2) path.lineTo(p[i], p[i+1]);
        g.draw(path);
    }

    private static void ink(Graphics2D g, float width, int alpha) {
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color((alpha << 24) | finish.accent, true));
    }

    private static void clouds(Graphics2D g) {
        ink(g, 1.15f, 144);
        line(g,-208,-129,-208,-193,-194,-193,-194,-207,-128,-207);
        line(g,-201,-130,-201,-185,-181,-185,-181,-200,-130,-200);
        g.drawRect(-214,-213,13,13);
        Path2D.Double p = new Path2D.Double();
        p.moveTo(-188,-177);
        p.curveTo(-177,-175,-176,-163,-166,-164);
        p.curveTo(-168,-177,-150,-182,-146,-171);
        p.curveTo(-143,-163,-153,-158,-156,-165);
        p.moveTo(-146,-171);
        p.curveTo(-124,-169,-131,-146,-147,-150);
        p.curveTo(-141,-133,-165,-126,-168,-146);
        p.curveTo(-178,-150,-175,-161,-166,-164);
        p.moveTo(-184,-180);
        p.curveTo(-164,-174,-167,-203,-145,-188);
        p.curveTo(-138,-183,-130,-182,-124,-186);
        p.moveTo(-177,-179);
        p.curveTo(-160,-180,-160,-190,-150,-185);
        p.moveTo(-180,-175);
        p.curveTo(-174,-159,-202,-154,-186,-135);
        p.curveTo(-180,-128,-179,-122,-182,-117);
        p.moveTo(-164,-155); p.quadTo(-152,-154,-154,-144);
        p.moveTo(-156,-151); p.quadTo(-151,-155,-144,-154);
        p.moveTo(-125,-169); p.quadTo(-106,-169,-95,-180);
        p.moveTo(-168,-125); p.quadTo(-168,-106,-179,-95);
        g.draw(p);
    }

    private static void plum(Graphics2D g) {
        ink(g, .9f, 81);
        line(g,-210,-130,-210,-210,-120,-210,-152,-173,-183,-179,-210,-151);
        line(g,-183,-179,-191,-210);
        line(g,-152,-173,-140,-153,-120,-157);
        ink(g, 2.1f, 144);
        Path2D.Double twig = new Path2D.Double();
        twig.moveTo(-214,-112);
        twig.quadTo(-182,-140,-176,-167);
        g.draw(twig);
        line(g,-176,-167,-136,-184,-111,-178);
        line(g,-180,-150,-154,-155,-132,-148);
        line(g,-186,-129,-201,-165,-196,-186);
        for (int[] xy : new int[][]{{-196,-182},{-162,-158},{-136,-184},{-123,-147}}) {
            var save = g.getTransform();
            g.translate(xy[0],xy[1]);
            g.rotate(xy[0]*.1);
            ink(g,.6f,174);
            for (int k=0;k<5;k++) {
                g.rotate(Math.PI*2/5);
                g.fill(new Ellipse2D.Double(-3.5,-9.7,7,9.4));
            }
            g.setColor(new Color(0xB07A58));
            g.fillOval(-2,-2,4,4);
            g.setTransform(save);
        }
    }

    private static void mountains(Graphics2D g) {
        var save = g.getTransform();
        g.translate(-158,-158);
        g.rotate(-Math.PI/4);
        ink(g,1.25f,155);
        line(g,-63,-17,-38,-4,-29,-13,-18,-12,3,-35,28,-8,43,-13,64,-2);
        line(g,-16,-2,2,-29,14,-7);
        line(g,-50,-6,-32,4);
        line(g,13,-18,28,1);
        ink(g,1.05f,137);
        for (int row=0;row<3;row++) {
            for (int k=0;k<5-row;k++) {
                int x=-51+row*13+26*k, y=10+row*13;
                for (int r=13;r>1;r-=4) {
                    Path2D.Double wave = new Path2D.Double();
                    wave.moveTo(x-r,y);
                    wave.quadTo(x,y-1.45*r,x+r,y);
                    g.draw(wave);
                }
            }
        }
        g.setTransform(save);
    }

    private static void wind(Graphics2D g, String text) {
        g.translate(0,77);
        var plaque = new java.awt.Polygon(new int[]{-11,11,18,18,11,-11,-18,-18},
                new int[]{-18,-18,-11,11,18,18,11,-11},8);
        g.setColor(new Color(mix(F_MID,0x090C0B,.6)));
        g.fill(plaque);
        g.setStroke(new BasicStroke(1.6f));
        g.setPaint(new GradientPaint(-5,-16,new Color(shade(finish.accent,28)),
                8,15,new Color(shade(finish.accent,-62))));
        g.draw(plaque);
        ink(g,.65f,210);
        g.drawRoundRect(-15,-15,30,30,6,6);
        Font font = new Font("KaiTi", Font.PLAIN, 26);
        if (!font.canDisplay(text.charAt(0))) font = TileArt.cjk(Font.BOLD, 23);
        var glyph = font.createGlyphVector(g.getFontRenderContext(),text).getOutline();
        var bounds = glyph.getBounds2D();
        g.translate(-bounds.getCenterX(),-bounds.getCenterY());
        g.setColor(new Color(shade(finish.accent,30)));
        g.fill(glyph);
        g.setStroke(new BasicStroke(.5f));
        g.draw(glyph);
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

    // 木料：256²（4 个模型单位一个周期）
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

    /** 完整色层留给凹槽底和二维界面。表层只沿本牌笔画镂空，外框与天然石纹不打孔。 */
    private static void carve(Graphics2D atlas, int kind) {
        int w = TileAtlas.FACE_W, h = TileAtlas.FACE_H;
        BufferedImage art = TileArt.front(kind);
        BufferedImage shell = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        TileArt.jadePanel(shell, kind * 37 + 11);
        boolean[] ink = new boolean[w*h];
        for (int y = 13; y < h - 13; y++) {
            for (int x = 13; x < w - 13; x++) {
                ink[y*w+x] = luma(shell.getRGB(x,y)) - luma(art.getRGB(x,y)) > 52;
            }
        }
        int holes = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y*w+x, rgb = art.getRGB(x,y);
                boolean inner = x > 1 && x < w-2 && y > 1 && y < h-2;
                if (ink[i]) {
                    // 上沿遮光，下沿反光，保留字色与鱼纹细节。
                    int bevel = (!ink[i-w] ? -26 : 0) + (!ink[i-1] ? -15 : 0)
                            + (!ink[i+w] ? 13 : 0) + (!ink[i+1] ? 7 : 0);
                    art.setRGB(x,y,shade(rgb,bevel));
                    shell.setRGB(x,y,0);
                    holes++;
                } else {
                    if (finish != FINISHES[0]) rgb = mix(rgb, shade(finish.ivory, luma(rgb)-226), .83);
                    int lip = 0;
                    if (inner) {
                        if (ink[i+w] || ink[i+1]) lip -= 30;
                        if (ink[i-w] || ink[i-1]) lip += 30;
                    }
                    shell.setRGB(x,y,shade(rgb,lip));
                    art.setRGB(x,y,shade(rgb,lip/2));
                }
            }
        }
        if (holes < 80 || holes > w*h/2) throw new IllegalStateException("牌面开孔异常 " + kind + " " + holes);
        drawAt(atlas, art, kind);
        drawAt(atlas, shell, TileAtlas.SHELL + kind);
    }

    private static int luma(int rgb) {
        return (54 * (rgb >> 16 & 255) + 183 * (rgb >> 8 & 255) + 19 * (rgb & 255)) / 256;
    }

    private static BufferedImage sideStrip(int base, boolean back) {
        BufferedImage img = new BufferedImage(TileAtlas.FACE_W, TileAtlas.FACE_H, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < img.getHeight(); y++) {
            double t = y / (double) img.getHeight();
            int light = (int) (9 - 30*t + 11*Math.exp(-Math.pow((t-.15)/.12,2)));
            if (back && y < 12 || !back && y > 169) light -= 23;
            for (int x = 0; x < img.getWidth(); x++) {
                img.setRGB(x,y,shade(base,light + (int) (2*Math.sin(.13*x+.02*y))));
            }
        }
        return img;
    }

    private static BufferedImage backing() {
        if (finish == FINISHES[0]) return TileArt.back();
        BufferedImage img = sideStrip(finish.backing, false);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(finish.accent));
        g.setStroke(new BasicStroke(2.5f));
        g.drawRoundRect(8,8,111,159,13,13);
        g.setStroke(new BasicStroke(1.3f));
        g.drawRoundRect(14,14,99,147,10,10);
        g.translate(64,88);
        // 青花八瓣与琥珀回纹两种对称背纹，牌背不依赖牌种。
        for (int i = 0; i < 8; i++) {
            if (finish == FINISHES[1]) g.drawOval(-10,-41,20,32);
            else g.drawRect(-12,-34,24,24);
            g.rotate(Math.PI/4);
        }
        g.fillOval(-6,-6,12,12);
        g.dispose();
        return img;
    }

    private static BufferedImage dealer(boolean label) {
        BufferedImage img = sideStrip(0xB4221D, false);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0xFFE09C));
        g.setStroke(new BasicStroke(5));
        g.drawRoundRect(5,6,117,163,14,14);
        if (label) {
            g.scale(1, 176/128.0);
            letter(g, "庄", 64, 64, 90, 0xFFF1BB);
        }
        g.dispose();
        return img;
    }

    private static void letter(Graphics2D g, String text, int x, int y, int size, int rgb) {
        g.setFont(TileArt.cjk(Font.BOLD, size));
        FontMetrics fm = g.getFontMetrics();
        int left = x - fm.stringWidth(text)/2;
        int base = y + (fm.getAscent() - fm.getDescent())/2;
        g.setColor(new Color(0x241C13));
        g.drawString(text,left-1,base-1);
        g.setColor(new Color(rgb));
        g.drawString(text,left,base);
    }

    private static BufferedImage atlas(BufferedImage cloth) throws Exception {
        BufferedImage img = new BufferedImage(ATLAS, ATLAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(cloth, TileAtlas.FELT_X, TileAtlas.FELT_Y, FELT, FELT, null);
        int wood = finish.timber;
        boolean classic = finish == FINISHES[0];
        int shadow = classic ? W_DARK : mix(wood, 0x100904, .65);
        int light = classic ? W_HI : mix(wood, 0xFFE0B0, .19);
        g.drawImage(wood(wood, shadow, light, 37, 2.6),
                TileAtlas.WOOD_X, TileAtlas.WOOD_Y, null);
        g.drawImage(wood(classic ? WB_MID : mix(wood, shadow, .35), classic ? WB_DARK : shadow,
                classic ? WB_HI : wood, 29, 2.1),
                TileAtlas.WOOD_BASE_X, TileAtlas.WOOD_BASE_Y, null);
        g.drawImage(gold(), TileAtlas.GOLD_X, TileAtlas.GOLD_Y, null);
        g.drawImage(trim(wood, shadow, light),
                TileAtlas.TRIM_WOOD_X, TileAtlas.TRIM_WOOD_Y, null);
        g.drawImage(trim(GOLD_MID, GOLD_DK, GOLD_HI),
                TileAtlas.TRIM_GOLD_X, TileAtlas.TRIM_GOLD_Y, null);
        g.drawImage(shadow(), TileAtlas.SHADOW_X, TileAtlas.SHADOW_Y, null);

        for (int kind = 0; kind < TileAtlas.KINDS; kind++) {
            carve(g, kind);
        }
        drawAt(g, backing(), TileAtlas.BACK_SLOT);
        drawAt(g, sideStrip(finish.ivory, false), TileAtlas.SIDE_SLOT);
        drawAt(g, sideStrip(finish.backing, true), TileAtlas.BACK_EDGE);
        drawAt(g, sideStrip(mix(finish.ivory, 0xFFFFFF, .4), false), TileAtlas.FACE_EDGE);
        drawAt(g, dealer(true), TileAtlas.DEALER);
        drawAt(g, dealer(false), TileAtlas.DEALER_SIDE);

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
                + "：槽 0–33 牌面、34–39 牌背/牌侧/庄牌、40–73 凹刻遮罩");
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
