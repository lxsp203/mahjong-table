import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import javax.imageio.ImageIO;

import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableParts;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.layout.TileGeo;
import mahjong.mc.layout.TileAtlas;

/**
 * 牌桌的离线渲染（真实贴图 · 透视 · 深度缓冲 · 软阴影）。
 *
 * <p><b>输入和游戏渲染器完全同源</b>：桌体几何 {@link TableParts#all()}、牌位
 * {@link Layout#layout}、UV 区域 {@link TileAtlas}、贴图 {@code table_atlas.png}。
 * 唯一的区别是光栅化方式：这里逐像素 z-buffer，游戏里按块分摊 + 画家顺序。</p>
 *
 * <p>已有的 {@code PreviewTable} / {@code PreviewTiles} 是等距平行投影 + 仿射贴图，
 * 桌体只能上纯色（木料 / 金料是 64² 小图，仿射铺不平），也表达不了"桌腿被台面压住"。
 * 这个工具把桌体和牌都当三角形喂进 z-buffer，于是木料 / 金料 / 绒布 / 牌面可以一起用真贴图。</p>
 *
 * <p>跑法：{@code render-table.bat}（在 mc/ 下）。输出 {@code docs/table-render*.png}。</p>
 */
public final class RenderTable {

    // ================================================================
    // 输出
    // ================================================================

    private static final int OUT_W = 1800;
    private static final int OUT_H = 1250;
    /** 超采样倍数（先放大画，再缩回来当抗锯齿）。 */
    private static final int SS = 3;
    private static final int W = OUT_W * SS;
    private static final int H = OUT_H * SS;

    private static final String ATLAS_PATH =
            "src/main/resources/assets/mahjong/textures/block/table_atlas.png";

    // ================================================================
    // 光（和游戏里 TableRenderer 的常量逐字一致）
    // ================================================================

    /** 固定方向光：左上前方。 */
    private static final double[] LIGHT = norm(-0.46, 0.80, 0.39);
    private static final double AMBIENT = 0.70;
    private static final double DIFFUSE = 0.30;
    private static final double DOWN_LIGHT = 0.52;
    /** 离屏渲染不再额外提亮：贴图是按游戏里的亮度调的。 */
    private static final double EXPOSURE = 1.0;

    private static final double HALF = TableGeom.TABLE_HALF;
    private static final double FELT_Y = TableGeom.TABLE_TOP_Y;

    // ================================================================
    // 状态（单线程，一次渲染一套）
    // ================================================================

    private static Tex atlas;
    private static int[] out;
    private static float[] zbuf;

    private static double[] camRight;
    private static double[] camUp;
    private static double[] camFwd;
    private static double[] camEye;
    private static double focal;
    private static double cx;
    private static double cy;

    private RenderTable() {
    }

    private record Camera(double[] eye, double[] target, double fovY) {
    }

    // ================================================================
    // 入口
    // ================================================================

    /** 输出目录（默认 docs；可传相对 / 绝对路径覆盖）。 */
    private static File outDir = new File("docs");

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            outDir = new File(args[0]);
        }
        // -Datlas=… 换一张图集（试色 / 对照组用）；默认读仓库里的真图集
        String atlasPath = System.getProperty("atlas", ATLAS_PATH);
        BufferedImage src = ImageIO.read(new File(atlasPath));
        if (src == null) {
            throw new IllegalStateException("读不到图集：" + new File(atlasPath).getAbsolutePath());
        }
        atlas = new Tex(src);
        if (atlas.w != TileAtlas.SIZE) {
            throw new IllegalStateException("图集边长 " + atlas.w + "，期望 " + TileAtlas.SIZE);
        }
        // -Dviews=hero 只出主图（试色时省时间）
        String views = System.getProperty("views", "all");
        boolean heroOnly = "hero".equals(views);

        Camera hero = orbit(15.0, 34, 45, 0.42, 30.0);
        Camera close = orbit(5.6, 26, 56, 0.95, 42.0);
        Camera leg = legView();
        Camera seat = seatView();

        render(hero, demo(), "中局 · 副露 / 牌河", "table-render.png");
        if (heroOnly) {
            return;
        }
        render(hero, initial(), "开局 · 庄家 14 张", "table-render-initial.png");
        render(close, demo(), "近景 · 桌沿 / 扶手 / 牌背", "table-render-closeup.png");
        render(leg, demo(), "桌腿特写 · 腿 / 脚箍 / 横撑", "table-render-leg.png");
        render(seat, demo(), "坐姿视角 · 东家", "table-render-seat.png");
    }

    /** 真正的第一人称机位：眼高 1.62、离桌心 3.47、朝桌心低头 31.6°。 */
    private static Camera seatView() {
        double r = TableGeom.SEAT_R;
        double eyeY = TableGeom.TABLE_TOP_Y + TableGeom.EYE_ABOVE_TOP;
        double[] eye = {r, eyeY, 0.0};
        double[] target = {0.0, TableGeom.TABLE_TOP_Y + 0.14, 0.0};
        return new Camera(eye, target, 70.0);
    }

    /** 桌腿特写：站在东南角外侧、膝盖高度，正对近处那条腿。 */
    private static Camera legView() {
        return new Camera(new double[] {4.35, 1.05, 4.35},
                new double[] {1.98, 0.30, 1.98}, 55.0);
    }

    /** 修复前 / 后并排：左边就是现在游戏里的样子（桌体全透明）。 */
    private static void composeCompare() throws Exception {
        BufferedImage a = ImageIO.read(new File(outDir, "table-render-before.png"));
        BufferedImage b = ImageIO.read(new File(outDir, "table-render.png"));        // 去掉各自自带的标题 / 页脚，只看画面
        int cropTop = 70;
        int cropH = OUT_H - 120;
        int w = OUT_W / 2;
        int h = cropH / 2;
        int head = 64;
        BufferedImage img = new BufferedImage(w * 2, h + head, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x11, 0x0F, 0x0D));
        g.fillRect(0, 0, w * 2, h + head);
        g.drawImage(a, 0, head, w, head + h, 0, cropTop, OUT_W, cropTop + cropH, null);
        g.drawImage(b, w, head, w * 2, head + h, 0, cropTop, OUT_W, cropTop + cropH, null);
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 22));
        g.setColor(new Color(0xFF, 0xA0, 0x90));
        g.drawString("修复前：木料 / 金料 UV = 0.5 → 采到透明区，桌体被裁掉", 34, 40);
        g.setColor(new Color(0xA8, 0xE0, 0xB0));
        g.drawString("修复后：UV = 512/2048 = 0.25（桌腿 / 束腰 / 底座 / 凸边都回来了）", w + 34, 40);
        g.setColor(new Color(255, 255, 255, 60));
        g.drawLine(w, head, w, head + h);
        g.dispose();
        ImageIO.write(img, "PNG", new File(outDir, "table-render-compare.png"));
        System.out.println("写出 " + new File(outDir, "table-render-compare.png").getPath());
    }

    /** 极坐标机位：方位角 az（度，+X 转向 +Z）、俯角 el（度）、距离 d。 */
    private static Camera orbit(double d, double elDeg, double azDeg, double targetY, double fovY) {
        double el = Math.toRadians(elDeg);
        double az = Math.toRadians(azDeg);
        double[] t = {0, targetY, 0};
        double[] e = {
                t[0] + d * Math.cos(el) * Math.cos(az),
                t[1] + d * Math.sin(el),
                t[2] + d * Math.cos(el) * Math.sin(az)};
        return new Camera(e, t, fovY);
    }

    // ================================================================
    // 渲染
    // ================================================================

    private static void render(Camera cam, TableSnapshot snap, String caption, String fileName)
            throws Exception {
        setupCamera(cam);

        BufferedImage canvas = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        paintBackdrop(g);

        out = ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();
        zbuf = new float[W * H];
        Arrays.fill(zbuf, 0f);

        List<Quad> quads = buildQuads(snap);
        List<Quad> shadows = new ArrayList<>();
        buildShadows(shadows);

        quads.sort(Comparator.comparingDouble((Quad q) -> -q.depthKey()));
        for (Quad q : quads) {
            drawQuad(q);
        }
        // 阴影是不透明几何画完之后才混合的（和游戏里的 translucent pass 同一个顺序）
        for (Quad q : shadows) {
            drawQuad(q);
        }

        g.setColor(new Color(0xE8, 0xD9, 0xB8));
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 22 * SS));
        g.drawString("麻将桌 · 离线渲染（TableParts + TileGeo + Layout + table_atlas.png）",
                40 * SS, 46 * SS);
        g.setFont(new Font("Microsoft YaHei", Font.PLAIN, 18 * SS));
        g.setColor(new Color(0xC8, 0xC0, 0xB0));
        g.drawString(caption, W - (520 + caption.length() * 18) * SS, 46 * SS);
        g.dispose();

        BufferedImage img = downsample(canvas);
        Graphics2D og = img.createGraphics();
        og.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        og.setColor(new Color(0x9A, 0x92, 0x84));
        og.setFont(new Font("Microsoft YaHei", Font.PLAIN, 16));
        og.drawString("桌面 5.0 × 5.0 格 · 台面高 0.85 · 牌 0.125 × 0.169 × 0.086 格"
                + " · 光架与游戏同源（AMBIENT 0.70 + DIFFUSE 0.30）", 40, OUT_H - 34);
        og.dispose();

        if (!outDir.isDirectory() && !outDir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + outDir.getAbsolutePath());
        }
        ImageIO.write(img, "PNG", new File(outDir, fileName));
        System.out.println("写出 " + new File(outDir, fileName).getPath());
    }

    private static void setupCamera(Camera cam) {
        camEye = cam.eye();
        camFwd = norm(cam.target()[0] - cam.eye()[0],
                cam.target()[1] - cam.eye()[1],
                cam.target()[2] - cam.eye()[2]);
        camRight = norm(-camFwd[2], 0, camFwd[0]);
        camUp = norm(
                camRight[1] * camFwd[2] - camRight[2] * camFwd[1],
                camRight[2] * camFwd[0] - camRight[0] * camFwd[2],
                camRight[0] * camFwd[1] - camRight[1] * camFwd[0]);
        focal = (H / 2.0) / Math.tan(Math.toRadians(cam.fovY()) / 2);
        cx = W / 2.0;
        cy = H / 2.0;
    }

    // ================================================================
    // 背景 / 软阴影
    // ================================================================

    private static void paintBackdrop(Graphics2D g) {
        g.setPaint(new GradientPaint(0, 0, new Color(0x1B, 0x19, 0x17), 0, H,
                new Color(0x08, 0x08, 0x07)));
        g.fillRect(0, 0, W, H);

        double[] c = projectWorld(0, 0, 0);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(c[0], c[1] + H * 0.05),
                (float) (Math.min(W, H) * 0.66),
                new float[] {0f, 0.5f, 1f},
                new Color[] {new Color(0x4E, 0x45, 0x3A, 200),
                        new Color(0x2B, 0x26, 0x20, 130),
                        new Color(0x00, 0x00, 0x00, 0)}));
        g.fillRect(0, 0, W, H);
    }

        /**
     * 地面阴影：几何里那张 SHADOW 面（和游戏同一个来源），贴图是"黑 + alpha"。
     *
     * <p>游戏里走 {@code entityTranslucent}，在这里就是不写深度、直接混合。</p>
     */
    private static void buildShadows(List<Quad> out) {
        for (TableParts.Face f : TableParts.faces()) {
            if (f.kind != TableParts.Kind.SHADOW) {
                continue;
            }
            Quad q = newQuad(out);
            q.tex = atlas;
            q.rx = TileAtlas.SHADOW_X;
            q.ry = TileAtlas.SHADOW_Y;
            q.rw = TileAtlas.SHADOW_SIZE;
            q.rh = TileAtlas.SHADOW_SIZE;
            q.blend = true;
            q.unlit = true;
            q.nx = f.nx;
            q.ny = f.ny;
            q.nz = f.nz;
            for (int i = 0; i < f.n; i++) {
                setV(q, i, f.x[i], f.y[i], f.z[i]);
                q.u[i] = f.u[i] * TileAtlas.SHADOW_SIZE + TileAtlas.SHADOW_X;
                q.v[i] = f.v[i] * TileAtlas.SHADOW_SIZE + TileAtlas.SHADOW_Y;
            }
            if (f.n == 3) {
                q.x[3] = q.x[2];
                q.y[3] = q.y[2];
                q.z[3] = q.z[2];
                q.u[3] = q.u[2];
                q.v[3] = q.v[2];
            }
        }
    }

    // ================================================================
    // 几何 → 四边形
    // ================================================================
    // ================================================================

    private static final class Quad {
        final double[] x = new double[4];
        final double[] y = new double[4];
        final double[] z = new double[4];
        final double[] u = new double[4];
        final double[] v = new double[4];
        double nx;
        double ny;
        double nz;
        Tex tex;
        int rx;
        int ry;
        int rw;
        int rh;
        boolean wrap;
        boolean cutout;
        boolean twoSided;
        /** 自发光（东南西北的字卡不参与明暗）。 */
        boolean unlit;
        /** 亮度已经由几何算好（和游戏同一个光架），不要再拿 lambert 乘一遍。 */
        boolean baked;
        /** 透明混合（地面阴影）。 */
        boolean blend;
        double lit = 1;
        /** 调试用：不为 0 时直接用这个颜色（-Ddebug=1 看材质归属）。 */
        int flat;

        double depthKey() {
            double s = 0;
            for (int i = 0; i < 4; i++) {
                s += x[i] + z[i];
            }
            return s / 4;
        }
    }

    /** 一块面的取样区域（像素）：把双线性限制在材质块内，边界不会漏到隔壁。 */
    private static int[] regionOf(TableParts.Kind kind, TableParts.Uv uv) {
        if (uv == TableParts.Uv.FELT) {
            return new int[] {TileAtlas.FELT_X, TileAtlas.FELT_Y,
                    TileAtlas.FELT_SIZE, TileAtlas.FELT_SIZE};
        }
        if (uv == TableParts.Uv.TRIM) {
            return kind == TableParts.Kind.GOLD
                    ? new int[] {TileAtlas.TRIM_GOLD_X, TileAtlas.TRIM_GOLD_Y,
                            TileAtlas.TRIM_SIZE, TileAtlas.TRIM_SIZE}
                    : new int[] {TileAtlas.TRIM_WOOD_X, TileAtlas.TRIM_WOOD_Y,
                            TileAtlas.TRIM_SIZE, TileAtlas.TRIM_SIZE};
        }
        return switch (kind) {
            case WOOD, TOP -> new int[] {TileAtlas.WOOD_X, TileAtlas.WOOD_Y,
                    TileAtlas.WOOD_SIZE, TileAtlas.WOOD_SIZE};
            case WOOD_BASE -> new int[] {TileAtlas.WOOD_BASE_X, TileAtlas.WOOD_BASE_Y,
                    TileAtlas.WOOD_BASE_SIZE, TileAtlas.WOOD_BASE_SIZE};
            case GOLD -> new int[] {TileAtlas.GOLD_X, TileAtlas.GOLD_Y,
                    TileAtlas.GOLD_SIZE, TileAtlas.GOLD_SIZE};
            case SHADOW -> new int[] {TileAtlas.SHADOW_X, TileAtlas.SHADOW_Y,
                    TileAtlas.SHADOW_SIZE, TileAtlas.SHADOW_SIZE};
        };
    }

    /** 和游戏 TableRenderer 完全同一套光。 */
    private static double faceLight(double nx, double ny, double nz) {
        if (ny < -0.5) {
            return DOWN_LIGHT;
        }
        double d = nx * LIGHT[0] + ny * LIGHT[1] + nz * LIGHT[2];
        return AMBIENT + DIFFUSE * Math.max(0, d);
    }

    private static List<Quad> buildQuads(TableSnapshot snap) {
        List<Quad> out = new ArrayList<>(2400);
        String only = System.getProperty("scene", "all");
        boolean table = only.equals("all") || only.startsWith("table") || only.equals("felt");
        boolean tiles = only.equals("all") || only.equals("tiles") || only.equals("table-tiles");
        boolean winds = only.equals("all") || only.equals("winds");
        boolean dice = only.equals("all") || only.equals("dice");
        if (table) {
            addTable(out);
        }
        if (tiles) {
            addTiles(out, snap);
        }
        if (dice) {
            addDice(out);
        }
        if (winds) {
            addWinds(out);
        }
        return out;
    }

    // ---- 桌体 ----

    private static void addTable(List<Quad> out) {
        boolean feltOnly = "felt".equals(System.getProperty("scene"));
        for (TableParts.Face f : TableParts.faces()) {
            if (f.kind == TableParts.Kind.SHADOW) {
                continue;
            }
            if (feltOnly && f.uv != TableParts.Uv.FELT) {
                continue;
            }
            if (System.getProperty("clip") != null) {
                addClipped(out, f);
                continue;
            }
            Quad q = newQuad(out);
            q.tex = atlas;
            int[] reg = regionOf(f.kind, f.uv);
            q.rx = reg[0];
            q.ry = reg[1];
            q.rw = reg[2];
            q.rh = reg[3];
            q.cutout = true;
            q.baked = true;
            q.nx = f.nx;
            q.ny = f.ny;
            q.nz = f.nz;
            q.lit = faceLight(f.nx, f.ny, f.nz);
            for (int i = 0; i < 4; i++) {
                int k = Math.min(i, f.n - 1);
                q.x[i] = f.x[k];
                q.y[i] = f.y[k];
                q.z[i] = f.z[k];
                q.u[i] = f.u[k] * TileAtlas.SIZE;
                q.v[i] = f.v[k] * TileAtlas.SIZE;
            }
        }
    }

    /**
     * 模拟游戏里的按列裁剪：把一块面裁到 25 个 1×1 列里，各自成四边形。
     *
     * <p>和 {@code TableRenderer.drawFace} 用同一套 Sutherland–Hodgman（四平面）。</p>
     */
    private static void addClipped(List<Quad> out, TableParts.Face f) {
        float[] a = new float[8 * 6];
        float[] b = new float[8 * 6];
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                float cx0 = dx - 2.5f;
                float cx1 = cx0 + 1;
                float cz0 = dz - 2.5f;
                float cz1 = cz0 + 1;
                for (int i = 0; i < 4; i++) {
                    int o = i * 6;
                    a[o] = f.x[i];
                    a[o + 1] = f.y[i];
                    a[o + 2] = f.z[i];
                    a[o + 3] = f.u[i];
                    a[o + 4] = f.v[i];
                    a[o + 5] = f.ao[i];
                }
                int n = 4;
                n = clipPoly(a, n, b, 0, cx0, +1);
                if (n < 3) continue;
                n = clipPoly(b, n, a, 0, cx1, -1);
                if (n < 3) continue;
                n = clipPoly(a, n, b, 2, cz0, +1);
                if (n < 3) continue;
                n = clipPoly(b, n, a, 2, cz1, -1);
                if (n < 3) continue;
                int[] reg = regionOf(f.kind, f.uv);
                for (int i = 1; i + 1 < n; i++) {
                    Quad q = newQuad(out);
                    q.tex = atlas;
                    q.rx = reg[0];
                    q.ry = reg[1];
                    q.rw = reg[2];
                    q.rh = reg[3];
                    q.cutout = true;
                    q.baked = true;
                    q.nx = f.nx;
                    q.ny = f.ny;
                    q.nz = f.nz;
                    q.lit = faceLight(f.nx, f.ny, f.nz);
                    for (int k = 0; k < 4; k++) {
                        int src = k == 0 ? 0 : (k == 1 ? i : (k == 2 ? i + 1 : i + 1));
                        setV(q, k, a[src * 6], a[src * 6 + 1], a[src * 6 + 2]);
                        q.u[k] = a[src * 6 + 3] * TileAtlas.SIZE;
                        q.v[k] = a[src * 6 + 4] * TileAtlas.SIZE;
                    }
                }
            }
        }
    }

    private static int clipPoly(float[] in, int n, float[] out, int axis, float value, int sign) {
        int m = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float di = (in[i * 6 + axis] - value) * sign;
            float dj = (in[j * 6 + axis] - value) * sign;
            boolean ini = di >= 0;
            boolean inj = dj >= 0;
            if (ini) {
                System.arraycopy(in, i * 6, out, m * 6, 6);
                m++;
            }
            if (ini != inj && m < 8) {
                float t = di / (di - dj);
                int o = m * 6;
                for (int k = 0; k < 6; k++) {
                    out[o + k] = in[i * 6 + k] + (in[j * 6 + k] - in[i * 6 + k]) * t;
                }
                m++;
            }
            if (m >= 8) return m;
        }
        return m;
    }

    // ---- 牌 ----

    private static void addTiles(List<Quad> out, TableSnapshot snap) {
        // 和游戏同一个 TileGeo：盒体 + 牌面那一侧 6 mm 倒角
        TileGeo.Sink sink = (slot,
                             x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3,
                             nx, ny, nz) -> {
            int[] r = TileAtlas.rect(slot);
            Quad q = new Quad();
            out.add(q);
            q.tex = atlas;
            q.rx = 0;
            q.ry = 0;
            q.rw = atlas.w;
            q.rh = atlas.h;
            q.cutout = true;
            q.baked = true;
            q.nx = nx;
            q.ny = ny;
            q.nz = nz;
            q.lit = faceLight(nx, ny, nz);
            setV(q, 0, x0, y0, z0);
            setV(q, 1, x1, y1, z1);
            setV(q, 2, x2, y2, z2);
            setV(q, 3, x3, y3, z3);
            q.u[0] = r[0];
            q.u[1] = r[2];
            q.u[2] = r[2];
            q.u[3] = r[0];
            q.v[0] = r[3];
            q.v[1] = r[3];
            q.v[2] = r[1];
            q.v[3] = r[1];
        };
        for (PlacedTile t : Layout.layout(snap)) {
            TileGeo.emit(t, (float) FELT_Y, sink);
        }
    }
    // ---- 骰子 ----

    private static void addDice(List<Quad> out) {
        // 和 TableRenderer.drawDice 同一位置、同一尺寸（半高 0.058 格）
        addDie(out, -0.11, 5, false);
        addDie(out, 0.11, 3, true);
    }

    private static void addDie(List<Quad> out, double dx, int value, boolean eastIsThree) {
        double h = 0.058;
        double cy0 = FELT_Y + h;
        int top = value;
        int bottom = 7 - value;
        int east = eastIsThree ? 3 : 4;
        int west = 7 - east;
        int north = 2;
        int south = 5;

        // 角点顺序与 TableRenderer.cube 的六个面一致
        dieFace(out, top, dx, cy0, h,
                -1, 1, 1, 1, 1, 1, 1, 1, -1, -1, 1, -1, 0, 1, 0);
        dieFace(out, bottom, dx, cy0, h,
                -1, -1, -1, 1, -1, -1, 1, -1, 1, -1, -1, 1, 0, -1, 0);
        dieFace(out, east, dx, cy0, h,
                1, -1, 1, 1, -1, -1, 1, 1, -1, 1, 1, 1, 1, 0, 0);
        dieFace(out, west, dx, cy0, h,
                -1, -1, -1, -1, -1, 1, -1, 1, 1, -1, 1, -1, -1, 0, 0);
        dieFace(out, south, dx, cy0, h,
                -1, -1, 1, 1, -1, 1, 1, 1, 1, -1, 1, 1, 0, 0, 1);
        dieFace(out, north, dx, cy0, h,
                1, -1, -1, -1, -1, -1, -1, 1, -1, 1, 1, -1, 0, 0, -1);
    }

    /** 骰子的一面：{@code (cx,cy,h)} 是立方体中心与半边长，角点用 ±1 的相对量给。 */
    private static void dieFace(List<Quad> out, int value, double dx, double cy0, double h,
                                double ax, double ay, double az,
                                double bx, double by, double bz,
                                double cx2, double cy2, double cz2,
                                double ex, double ey, double ez,
                                double nx, double ny, double nz) {
        int[] r = TileAtlas.diceRect(value);
        face(out,
                dx + ax * h, cy0 + ay * h, az * h,
                dx + bx * h, cy0 + by * h, bz * h,
                dx + cx2 * h, cy0 + cy2 * h, cz2 * h,
                dx + ex * h, cy0 + ey * h, ez * h,
                r[0], r[1], r[2] - r[0], r[3] - r[1], false,
                r[0], r[1], r[2] - r[0], r[3] - r[1],
                nx, ny, nz);
        if (Boolean.getBoolean("debug")) {
            out.get(out.size() - 1).flat = 0xFFFF8000;
        }
    }

    // ---- 东南西北 ----

    private static final String[] WINDS = {"東", "南", "西", "北"};
    private static final double WIND_R = 0.90;
    private static final double WIND_CARD = 0.30;

    private static void addWinds(List<Quad> out) {
        for (int seat = 0; seat < 4; seat++) {
            double dx = seat == 0 ? 1 : (seat == 2 ? -1 : 0);
            double dz = seat == 1 ? 1 : (seat == 3 ? -1 : 0);
            double px = dx * WIND_R;
            double pz = dz * WIND_R;
            double midY = FELT_Y + 0.19;
            // 牌面"向右"：从自己那一侧看过去是正的
            double rx = dz;
            double rz = -dx;
            double hw = WIND_CARD / 2;

            Quad q = newQuad(out);
            q.tex = windCard(WINDS[seat]);
            q.rx = 0;
            q.ry = 0;
            q.rw = q.tex.w;
            q.rh = q.tex.h;
            q.cutout = true;
            // 只画正对自己那一侧的那一面：背面是镜像字，画出来像渲染 bug
            q.unlit = true;
            q.twoSided = false;
            if (Boolean.getBoolean("debug")) {
                q.flat = 0xFF00FF00;
            }
            q.nx = dx;
            q.ny = 0;
            q.nz = dz;
            set(q,
                    px - rx * hw, midY - hw, pz - rz * hw,
                    px + rx * hw, midY - hw, pz + rz * hw,
                    px + rx * hw, midY + hw, pz + rz * hw,
                    px - rx * hw, midY + hw, pz - rz * hw);
            q.u[0] = 0;
            q.u[1] = q.tex.w;
            q.u[2] = q.tex.w;
            q.u[3] = 0;
            q.v[0] = q.tex.h;
            q.v[1] = q.tex.h;
            q.v[2] = 0;
            q.v[3] = 0;
        }
    }

    private static Tex windCard(String ch) {
        BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 104));
        Shape s = g.getFont().createGlyphVector(g.getFontRenderContext(), ch).getOutline();
        java.awt.geom.Rectangle2D b = s.getBounds2D();
        g.translate(64 - b.getCenterX(), 64 - b.getCenterY());
        g.setPaint(new GradientPaint(0, -46, new Color(0xFF, 0xE3, 0xA3),
                0, 46, new Color(0x3F, 0xA4, 0x6E)));
        g.fill(s);
        g.dispose();
        return new Tex(img);
    }

    // ================================================================
    // 面 / 盒子的构造
    // ================================================================

    private static Quad newQuad(List<Quad> out) {
        Quad q = new Quad();
        out.add(q);
        return q;
    }

    private static void setV(Quad q, int i, double x, double y, double z) {
        q.x[i] = x;
        q.y[i] = y;
        q.z[i] = z;
    }

    private static void set(Quad q,
                            double ax, double ay, double az,
                            double bx, double by, double bz,
                            double cx2, double cy2, double cz2,
                            double dx, double dy, double dz) {
        q.x[0] = ax;
        q.y[0] = ay;
        q.z[0] = az;
        q.x[1] = bx;
        q.y[1] = by;
        q.z[1] = bz;
        q.x[2] = cx2;
        q.y[2] = cy2;
        q.z[2] = cz2;
        q.x[3] = dx;
        q.y[3] = dy;
        q.z[3] = dz;
    }

    /**
     * 一个贴图面。
     *
     * <p>{@code (rx,ry,rw,rh)} 是贴图里允许取样的区域（木料 / 金料靠 {@code wrap} 平铺，
     * 免得 64² 的区域被一脚踩到隔壁的牌面上）；{@code (u0,v0,du,dv)} 是这个世界面
     * 实际覆盖的 UV 范围。四个角按渲染器的约定：{@code a→(u0,v1) b→(u1,v1)
     * c→(u1,v0) d→(u0,v0)}。</p>
     */
    private static void face(List<Quad> out,
                             double ax, double ay, double az,
                             double bx, double by, double bz,
                             double cx2, double cy2, double cz2,
                             double dx, double dy, double dz,
                             int rx, int ry, int rw, int rh, boolean wrap,
                             double u0, double v0, double du, double dv,
                             double nx, double ny, double nz) {
        Quad q = newQuad(out);
        q.tex = atlas;
        q.rx = rx;
        q.ry = ry;
        q.rw = rw;
        q.rh = rh;
        q.wrap = wrap;
        q.nx = nx;
        q.ny = ny;
        q.nz = nz;
        if (Boolean.getBoolean("debug")) {
            q.flat = rx == TileAtlas.FELT_X && ry == TileAtlas.FELT_Y ? 0xFFFF00FF
                    : (rx == TileAtlas.WOOD_X ? 0xFF00FFFF
                    : (rx == TileAtlas.WOOD_BASE_X ? 0xFF40FF40
                    : (rx == TileAtlas.GOLD_X ? 0xFFFFFF00 : 0xFFFFFFFF)));
        }
        set(q, ax, ay, az, bx, by, bz, cx2, cy2, cz2, dx, dy, dz);
        q.u[0] = u0;
        q.u[1] = u0 + du;
        q.u[2] = u0 + du;
        q.u[3] = u0;
        q.v[0] = v0 + dv;
        q.v[1] = v0 + dv;
        q.v[2] = v0;
        q.v[3] = v0;
    }

    // ================================================================
    // 光栅化
    // ================================================================

    private static void drawQuad(Quad q) {
        double[] zc = new double[4];
        double[] sx = new double[4];
        double[] sy = new double[4];
        double[] iz = new double[4];
        double[] uz = new double[4];
        double[] vz = new double[4];

        double near = 0.04;
        for (int i = 0; i < 4; i++) {
            double px = q.x[i] - camEye[0];
            double py = q.y[i] - camEye[1];
            double pz = q.z[i] - camEye[2];
            double d = px * camFwd[0] + py * camFwd[1] + pz * camFwd[2];
            if (d < near) {
                return;                                  // 相机太近：整面跳过
            }
            zc[i] = d;
        }

        if (!q.twoSided && System.getProperty("nocull") == null) {
            // 面朝眼睛才画：n·(eye − 面心) > 0
            double mx = camEye[0] - (q.x[0] + q.x[1] + q.x[2] + q.x[3]) / 4;
            double my = camEye[1] - (q.y[0] + q.y[1] + q.y[2] + q.y[3]) / 4;
            double mz = camEye[2] - (q.z[0] + q.z[1] + q.z[2] + q.z[3]) / 4;
            if (q.nx * mx + q.ny * my + q.nz * mz <= 0) {
                return;
            }
        }

        double lit;
        if (q.unlit) {
            lit = 1.0;
        } else if (q.baked) {
            lit = q.lit;                       // 几何已经按游戏那套光架算好
        } else {
            lit = AMBIENT + DIFFUSE * Math.max(0, q.nx * LIGHT[0] + q.ny * LIGHT[1]
                    + q.nz * LIGHT[2]);
            if (q.ny < 0) {
                lit *= 0.55;
            }
            q.lit = lit;
        }

        for (int i = 0; i < 4; i++) {
            double px = q.x[i] - camEye[0];
            double py = q.y[i] - camEye[1];
            double pz = q.z[i] - camEye[2];
            double vx = px * camRight[0] + py * camRight[1] + pz * camRight[2];
            double vy = px * camUp[0] + py * camUp[1] + pz * camUp[2];
            iz[i] = 1.0 / zc[i];
            sx[i] = cx + vx * focal * iz[i];
            sy[i] = cy - vy * focal * iz[i];
            uz[i] = q.u[i] * iz[i];
            vz[i] = q.v[i] * iz[i];
        }

        // 纹理足迹：每子像素盖住几个 texel（放大 → 1，缩小 → >1）
        double quadArea = Math.abs(shoelace(sx, sy));
        double uvArea = Math.abs((q.u[1] - q.u[0]) * (q.v[3] - q.v[0])
                - (q.u[3] - q.u[0]) * (q.v[1] - q.v[0]));
        double footprint = quadArea > 1 ? Math.sqrt(uvArea / quadArea) : 1;
        int taps = (int) Math.min(3, Math.max(1, Math.ceil(footprint * 0.9)));
        double tapSpan = Math.max(1.0, footprint);


        tri(q, 0, 1, 2, sx, sy, iz, uz, vz, taps, tapSpan);
        tri(q, 0, 2, 3, sx, sy, iz, uz, vz, taps, tapSpan);
    }

    private static double shoelace(double[] sx, double[] sy) {
        double a = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            a += sx[i] * sy[j] - sx[j] * sy[i];
        }
        return a / 2;
    }

    private static void tri(Quad q, int i0, int i1, int i2,
                            double[] sx, double[] sy, double[] iz,
                            double[] uz, double[] vz, int taps, double tapSpan) {
        double ax = sx[i0];
        double ay = sy[i0];
        double bx = sx[i1];
        double by = sy[i1];
        double cxx = sx[i2];
        double cyy = sy[i2];

        double den = (by - cyy) * (ax - cxx) + (cxx - bx) * (ay - cyy);
        if (Math.abs(den) < 1e-9) {
            return;
        }
        int a;
        int b;
        int c;
        if (den < 0) {
            a = i0;
            b = i2;
            c = i1;
            ax = sx[a];
            ay = sy[a];
            bx = sx[b];
            by = sy[b];
            cxx = sx[c];
            cyy = sy[c];
            den = -den;
        } else {
            a = i0;
            b = i1;
            c = i2;
        }

        int minX = (int) Math.max(0, Math.floor(Math.min(ax, Math.min(bx, cxx))));
        int maxX = (int) Math.min(W - 1, Math.ceil(Math.max(ax, Math.max(bx, cxx))));
        int minY = (int) Math.max(0, Math.floor(Math.min(ay, Math.min(by, cyy))));
        int maxY = (int) Math.min(H - 1, Math.ceil(Math.max(ay, Math.max(by, cyy))));
        if (minX > maxX || minY > maxY) {
            return;
        }

        for (int y = minY; y <= maxY; y++) {
            double py = y + 0.5;
            int row = y * W;
            for (int x = minX; x <= maxX; x++) {
                double px = x + 0.5;
                double w0 = ((by - cyy) * (px - cxx) + (cxx - bx) * (py - cyy)) / den;
                if (w0 < -1e-9) {
                    continue;
                }
                double w1 = ((cyy - ay) * (px - cxx) + (ax - cxx) * (py - cyy)) / den;
                if (w1 < -1e-9) {
                    continue;
                }
                double w2 = 1 - w0 - w1;
                if (w2 < -1e-9) {
                    continue;
                }
                int idx = row + x;
                double zinv = w0 * iz[a] + w1 * iz[b] + w2 * iz[c];
                if (zinv <= zbuf[idx]) {
                    continue;
                }
                double u = (w0 * uz[a] + w1 * uz[b] + w2 * uz[c]) / zinv;
                double v = (w0 * vz[a] + w1 * vz[b] + w2 * vz[c]) / zinv;
                int col = sample(q, u, v, taps, tapSpan);
                int alpha = (col >>> 24) & 0xFF;
                if (q.blend) {
                    // 阴影：不写深度，直接按 alpha 混到画面上（和游戏的 translucent pass 一个意思）
                    if (alpha == 0) {
                        continue;
                    }
                    out[idx] = blendArgb(out[idx], shade(col, q.lit), alpha / 255.0);
                    continue;
                }
                if (alpha < 40) {
                    continue;
                }
                zbuf[idx] = (float) zinv;
                out[idx] = shade(col, q.lit);
            }
        }
    }

    private static int blendArgb(int dst, int src, double a) {
        int sr = (src >> 16) & 0xFF;
        int sg = (src >> 8) & 0xFF;
        int sb = src & 0xFF;
        int dr = (dst >> 16) & 0xFF;
        int dg = (dst >> 8) & 0xFF;
        int db = dst & 0xFF;
        int r = (int) Math.round(dr * (1 - a) + sr * a);
        int g = (int) Math.round(dg * (1 - a) + sg * a);
        int b = (int) Math.round(db * (1 - a) + sb * a);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** 取色：缩小到 1 texel / 子像素以下时，用 taps×taps 次双线性覆盖足迹。 */
    private static int sample(Quad q, double u, double v, int taps, double span) {
        if (q.flat != 0) {
            return q.flat;
        }
        if (taps <= 1) {
            return bilinear(q, u, v);
        }
        double half = span / 2;
        int r0 = 0;
        int g0 = 0;
        int b0 = 0;
        int a0 = 0;
        for (int j = 0; j < taps; j++) {
            double vv = v + (j + 0.5) / taps * span - half;
            for (int i = 0; i < taps; i++) {
                double uu = u + (i + 0.5) / taps * span - half;
                int c = bilinear(q, uu, vv);
                int ca = (c >>> 24) & 0xFF;
                r0 += ((c >> 16) & 0xFF) * ca / 255;
                g0 += ((c >> 8) & 0xFF) * ca / 255;
                b0 += (c & 0xFF) * ca / 255;
                a0 += ca;
            }
        }
        int n = taps * taps;
        if (a0 == 0) {
            return 0;
        }
        return ((a0 / n) << 24) | ((r0 / n) << 16) | ((g0 / n) << 8) | (b0 / n);
    }

    private static int bilinear(Quad q, double u, double v) {
        Tex t = q.tex;
        double uu = u;
        double vv = v;
        if (q.wrap) {
            uu = q.rx + mod(uu - q.rx, q.rw);
            vv = q.ry + mod(vv - q.ry, q.rh);
        } else {
            uu = Math.min(Math.max(uu, q.rx), q.rx + q.rw - 1.001);
            vv = Math.min(Math.max(vv, q.ry), q.ry + q.rh - 1.001);
        }
        int x0 = (int) Math.floor(uu);
        int y0 = (int) Math.floor(vv);
        double fx = uu - x0;
        double fy = vv - y0;
        int x1 = Math.min(x0 + 1, t.w - 1);
        int y1 = Math.min(y0 + 1, t.h - 1);
        x0 = Math.min(Math.max(x0, 0), t.w - 1);
        y0 = Math.min(Math.max(y0, 0), t.h - 1);

        int c00 = t.p[y0 * t.w + x0];
        int c10 = t.p[y0 * t.w + x1];
        int c01 = t.p[y1 * t.w + x0];
        int c11 = t.p[y1 * t.w + x1];
        double w00 = (1 - fx) * (1 - fy);
        double w10 = fx * (1 - fy);
        double w01 = (1 - fx) * fy;
        double w11 = fx * fy;

        int a = (int) (w00 * ((c00 >>> 24) & 0xFF) + w10 * ((c10 >>> 24) & 0xFF)
                + w01 * ((c01 >>> 24) & 0xFF) + w11 * ((c11 >>> 24) & 0xFF));
        int r = (int) (w00 * ((c00 >> 16) & 0xFF) + w10 * ((c10 >> 16) & 0xFF)
                + w01 * ((c01 >> 16) & 0xFF) + w11 * ((c11 >> 16) & 0xFF));
        int g = (int) (w00 * ((c00 >> 8) & 0xFF) + w10 * ((c10 >> 8) & 0xFF)
                + w01 * ((c01 >> 8) & 0xFF) + w11 * ((c11 >> 8) & 0xFF));
        int b = (int) (w00 * (c00 & 0xFF) + w10 * (c10 & 0xFF)
                + w01 * (c01 & 0xFF) + w11 * (c11 & 0xFF));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int shade(int argb, double lit) {
        int a = argb >>> 24;
        double k = lit * EXPOSURE;
        int r = (int) (((argb >> 16) & 0xFF) * k);
        int g = (int) (((argb >> 8) & 0xFF) * k);
        int b = (int) ((argb & 0xFF) * k);
        return (a << 24) | (Math.min(255, r) << 16) | (Math.min(255, g) << 8)
                | Math.min(255, b);
    }

    private static double mod(double a, double n) {
        double m = a % n;
        return m < 0 ? m + n : m;
    }

    // ================================================================
    // 投影 / 工具
    // ================================================================

    private static double[] projectWorld(double x, double y, double z) {
        double px = x - camEye[0];
        double py = y - camEye[1];
        double pz = z - camEye[2];
        double d = px * camFwd[0] + py * camFwd[1] + pz * camFwd[2];
        if (d < 1e-4) {
            d = 1e-4;
        }
        double vx = px * camRight[0] + py * camRight[1] + pz * camRight[2];
        double vy = px * camUp[0] + py * camUp[1] + pz * camUp[2];
        return new double[] {cx + vx * focal / d, cy - vy * focal / d};
    }

    private static double[] projectOutput(double x, double y, double z) {
        double[] s = projectWorld(x, y, z);
        return new double[] {s[0] / SS, s[1] / SS};
    }

    private static BufferedImage downsample(BufferedImage src) {
        BufferedImage dst = new BufferedImage(OUT_W, OUT_H, BufferedImage.TYPE_INT_ARGB);
        int[] sp = ((DataBufferInt) src.getRaster().getDataBuffer()).getData();
        int[] dp = ((DataBufferInt) dst.getRaster().getDataBuffer()).getData();
        int n = SS * SS;
        for (int y = 0; y < OUT_H; y++) {
            for (int x = 0; x < OUT_W; x++) {
                int r = 0;
                int g = 0;
                int b = 0;
                for (int j = 0; j < SS; j++) {
                    int row = (y * SS + j) * W + x * SS;
                    for (int i = 0; i < SS; i++) {
                        int c = sp[row + i];
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                    }
                }
                dp[y * OUT_W + x] = 0xFF000000 | ((r / n) << 16) | ((g / n) << 8) | (b / n);
            }
        }
        return dst;
    }

    private static double[] norm(double x, double y, double z) {
        double l = Math.sqrt(x * x + y * y + z * z);
        return l == 0 ? new double[] {0, 0, 0} : new double[] {x / l, y / l, z / l};
    }

    /** 一张 ARGB 贴图的像素。 */
    private static final class Tex {
        final int w;
        final int h;
        final int[] p;

        Tex(BufferedImage img) {
            w = img.getWidth();
            h = img.getHeight();
            p = img.getRGB(0, 0, w, h, null, 0, w);
        }
    }

    // ================================================================
    // 演示局面（与 PreviewTiles 同一份，方便对照）
    // ================================================================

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
