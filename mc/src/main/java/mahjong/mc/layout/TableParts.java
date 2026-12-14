package mahjong.mc.layout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 牌桌本体的几何：<b>一张显式的面列表</b>。
 *
 * <h2>为什么从"盒子"改成"面"</h2>
 *
 * <p>2026-12-08 之前这里是 31 个轴对齐盒子，渲染器每个盒子画 6 个面。看起来"像纸糊的"，
 * 根因之一就是：<b>所有边都是 90° 直角</b>。真实的家具没有一条直角边 —— 台面板的边要倒角、
 * 凸边要做出扶手的圆头、桌腿要收分、底座要退进去。这些都不是盒子能表达的。</p>
 *
 * <p>现在几何直接给面（{@link Face}），每个面带自己的法线和 UV 模式，所以可以自由地做
 * 倒角、圆角、锥形腿、束腰断面。渲染器只负责把它们裁到本列、算顶点色、画出来。</p>
 *
 * <h2>坐标系</h2>
 * <p>原点 = 桌心，{@code y = 0} 是地面；绒布面在 {@link TableGeom#TABLE_TOP_Y}（0.85），
 * 凸边最高点 0.89。长度单位 = 1 MC 格。</p>
 *
 * <h2>为什么几何只有这一份</h2>
 * <p>游戏渲染器、离线渲染器、两个旧预览工具都读 {@link #faces()}。改尺寸只改这一处，
 * 两边不会各改各的（以前就出现过"预览是好的、游戏里 UV 采到透明区"）。</p>
 */
public final class TableParts {

    /** 一块面用哪种材质。 */
    public enum Kind {
        /** 木料（台面侧板、凸边）—— 图集 (1024,0) 的 256²。 */
        WOOD,
        /** 底座木料（束腰 / 桌腿 / 横撑）—— 图集 (1280,0)，比上面那档更深。 */
        WOOD_BASE,
        /** 金料（束腰金线、脚箍）。 */
        GOLD,
        /** 台面板：顶面用绒布图，其余面用木料。 */
        TOP,
        /** 地面软阴影（唯一一张半透明面）。 */
        SHADOW
    }

    /** 一块面怎么取 UV。 */
    public enum Uv {
        /** 侧面：u = 沿墙方向的世界坐标，v = 世界高度（木纹水平走）。 */
        WALL,
        /** 水平面：u = x，v = z（木纹沿 x 走）。 */
        TOP,
        /** 桌面：整块绒布图按 5×5 铺满。 */
        FELT,
        /** 断面：v 跨过倒角宽度（0 = 内沿、1 = 外沿），用倒角专用渐变图。 */
        TRIM,
        /** 窄条金线：v 铺满这条线的高度（世界坐标采样只会取到 1 个像素）。 */
        BAND,
        /** 桌腿：木纹竖直走（u = 绕腿周长，v = 世界高度）。 */
        LEG
    }

    /** 一个面：最多 4 个顶点，每个顶点带自己的 UV 与 AO。 */
    public static final class Face {
        public final Kind kind;
        public final Uv uv;
        public final int n;
        public final float[] x = new float[4];
        public final float[] y = new float[4];
        public final float[] z = new float[4];
        public final float[] u = new float[4];
        public final float[] v = new float[4];
        /** 逐顶点环境遮蔽（1 = 不吃阴影）：越贴地越暗。 */
        public final float[] ao = new float[4];
        public final float nx;
        public final float ny;
        public final float nz;

        Face(Kind kind, Uv uv, int n, float nx, float ny, float nz) {
            this.kind = kind;
            this.uv = uv;
            this.n = n;
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
        }

        /** 顶点 i 的"沿墙方向"世界坐标。 */
        float along(int i) {
            return Math.abs(nx) > Math.abs(nz) ? z[i] : x[i];
        }

        void swap(int a, int b) {
            swapArr(x, a, b);
            swapArr(y, a, b);
            swapArr(z, a, b);
            swapArr(u, a, b);
            swapArr(v, a, b);
            swapArr(ao, a, b);
        }

        private static void swapArr(float[] arr, int a, int b) {
            float t = arr[a];
            arr[a] = arr[b];
            arr[b] = t;
        }
    }

    // ================================================================
    // 尺寸（改这里就改了整张桌子）
    // ================================================================

    private static final float HALF = (float) TableGeom.TABLE_HALF;
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;

    /** 台面板：底面 0.72、绒布 0.85。 */
    private static final float TOP_BOTTOM = 0.720f;
    /** 台面板下沿的倒角。 */
    private static final float TOP_CHAMFER = 0.015f;

    /** 凸边（扶手）：内沿、最高点。 */
    private static final float RIM_IN = (float) TableGeom.BAND_OUT + 0.010f;
    private static final float RIM_TOP = 0.890f;

    /** 束腰：比台面退进 0.25 格。 */
    private static final float APRON_HALF = 2.250f;
    private static final float APRON_BOTTOM = 0.600f;
    private static final float APRON_CHAMFER = 0.015f;

    /** 束腰上的金线（比面凸出 2 mm，不做台肩 —— 太小的台肩会闪烁）。 */
    private static final float GOLD_BAND_Y0 = 0.700f;
    private static final float GOLD_BAND_Y1 = 0.714f;
    private static final float GOLD_BAND_HALF = APRON_HALF + 0.002f;

    /** 脚箍（金），带上下两道倒角。 */
    private static final float FOOT_HALF = 0.128f;
    private static final float FOOT_TOP = 0.058f;
    private static final float FOOT_CHAMFER = 0.012f;

    /** 桌腿：上粗下细，四角切一刀。 */
    private static final float LEG_AT = 1.980f;
    private static final float LEG_TOP_HALF = 0.132f;
    private static final float LEG_TOP_Y = APRON_BOTTOM;
    private static final float LEG_BOT_HALF = 0.108f;
    /**
     * 腿底高度 = 脚箍顶再往下 1 mm，让腿**插进**脚箍里。
     *
     * <p>2026-12-09 修：原来腿底 0.070、脚箍顶 0.058，中间空 12 mm；
     * 加上脚箍顶面是个"开口环"（内圈 0.116 > 腿底 0.108），实机能从缝里
     * 直接看到地面，表现为腿底一圈白/亮虚线，像贴图碎了。</p>
     */
    private static final float LEG_BOT_Y = FOOT_TOP - 0.001f;
    private static final float LEG_CUT = 0.030f;

    /** 底部横撑：离地 0.10，截面 0.10 × 0.055。 */
    private static final float RAIL_Y0 = 0.100f;
    private static final float RAIL_Y1 = 0.155f;
    private static final float RAIL_HALF = 0.050f;

    /** 地面阴影半径。 */
    private static final float SHADOW_HALF = 3.30f;
    private static final float SHADOW_Y = 0.004f;

    private TableParts() {
    }

    /** 台面总高（凸边最高点），给方块碰撞箱用。 */
    public static float totalHeight() {
        return RIM_TOP;
    }

    // ================================================================
    // 面列表（几何是静态的，只算一次）
    // ================================================================

    /** 新旧桌各自缓存，几何只生成一次。 */
    private static final class Geometry {
        static final List<Face> ORIGINAL = build(TableSize.LEGACY);
        static final List<Face> STANDARD = build(TableSize.STANDARD);
    }

    public static List<Face> faces(TableSize size) {
        return size == TableSize.STANDARD ? Geometry.STANDARD : Geometry.ORIGINAL;
    }

    public static List<Face> faces() {
        return faces(TableSize.LEGACY);
    }

    private static List<Face> build(TableSize size) {
        List<Face> out = new ArrayList<>(256);
        legs(out);
        rails(out);
        joinery(out);
        out.add(shadow());
        // 牌桌整体抬升，脚套、横撑和阴影仍贴地，中间的锥形桌腿相应拉长。
        if (size.lift != 0) {
            for (Face f : out) {
                for (int i = 0; i < f.n; i++) {
                    if (f.y[i] <= .18f) f.y[i] -= size.lift / size.scale;
                }
            }
        }
        apron(out);
        top(out);
        rim(out, size);
        return Collections.unmodifiableList(out);
    }

    // ================================================================
    // 台面板 + 绒布
    // ================================================================

    private static void top(List<Face> out) {
        // 侧面：倒角以上到绒布面
        wall(out, Kind.TOP, Uv.WALL, HALF, TOP_BOTTOM + TOP_CHAMFER, .747f, +1);
        // 线脚向内收，嵌入铜条，外沿始终在 5×5 方块的渲染范围内。
        float groove = HALF - .005f;
        annulus(out, Kind.TOP, Uv.TRIM, HALF, .747f, groove, .751f, 1, 1, 0);
        wall(out, Kind.WOOD_BASE, Uv.WALL, groove, .751f, .768f, +1);
        wall(out, Kind.GOLD, Uv.BAND, groove, .768f, .778f, +1);
        annulus(out, Kind.TOP, Uv.TRIM, groove, .778f, HALF, .783f, 1, -1, 0);
        wall(out, Kind.TOP, Uv.WALL, HALF, .783f, FELT_Y, +1);
        // 下沿倒角（朝外下）
        annulus(out, Kind.TOP, Uv.TRIM, HALF, TOP_BOTTOM + TOP_CHAMFER,
                HALF - TOP_CHAMFER, TOP_BOTTOM, 0, -1, 0);
        // 底面（被束腰遮住大半，仍然画：站在桌下能看见）
        flat(out, Kind.WOOD_BASE, Uv.TOP, HALF - TOP_CHAMFER, TOP_BOTTOM, -1);
        // 绒布
        felt(out);
    }

    /** 绒布：一整块 5×5，UV 直接铺满图集的桌面区域。 */
    private static void felt(List<Face> out) {
        Face f = new Face(Kind.TOP, Uv.FELT, 4, 0, 1, 0);
        set(f, 0, -HALF, FELT_Y, -HALF);
        set(f, 1, HALF, FELT_Y, -HALF);
        set(f, 2, HALF, FELT_Y, HALF);
        set(f, 3, -HALF, FELT_Y, HALF);
        for (int i = 0; i < 4; i++) {
            f.u[i] = TileAtlas.feltU(f.x[i]);
            f.v[i] = TileAtlas.feltV(f.z[i]);
            f.ao[i] = 1f;
        }
        align(f);
        out.add(f);
    }

    // ================================================================
    // 凸边（扶手）
    // ================================================================

    private static void rim(List<Face> out, TableSize size) {
        boolean compact = size == TableSize.STANDARD;
        float crest = compact ? (1f - size.lift) / size.scale : RIM_TOP;
        // 从手牌底边到站姿视点的斜率约 0.68。内沿缓升，避免将万字牌底部遮掉。
        float lip = compact ? .854f : .872f;
        float bevel = compact ? .862f : .886f;
        float shoulder = compact ? .878f : RIM_TOP;
        float inner = compact ? crest - .002f : crest;
        wall(out, Kind.WOOD, Uv.WALL, RIM_IN, FELT_Y, lip, -1);
        annulus(out, Kind.WOOD, Uv.TRIM, RIM_IN, lip, RIM_IN+.014f, bevel, 0,1,0);
        annulus(out, Kind.WOOD, Uv.TRIM, RIM_IN+.014f, bevel, RIM_IN+.044f, shoulder, 0,1,0);
        // 木料在铜嵌条处断开，两侧削出窄斜面。避免浮在顶面上的共面金线。
        annulus(out, Kind.WOOD, Uv.TOP, HALF-.038f, crest, HALF-.141f, crest, 0,1,0);
        annulus(out, Kind.WOOD_BASE, Uv.TRIM, HALF-.141f, crest, HALF-.146f, crest-.003f, 0,1,0);
        annulus(out, Kind.GOLD, Uv.TRIM, HALF-.146f, crest-.003f, HALF-.156f, crest-.003f, 0,1,0);
        annulus(out, Kind.WOOD, Uv.TRIM, HALF-.156f, crest-.003f, HALF-.161f, inner, 0,1,0);
        annulus(out, Kind.WOOD, Uv.TOP, HALF-.161f, inner, RIM_IN+.044f, shoulder, 0,1,0);
        annulus(out, Kind.WOOD, Uv.TRIM, HALF - 0.008f, crest - .006f, HALF - 0.038f, crest,
                1, 1, 0);
        annulus(out, Kind.WOOD, Uv.TRIM, HALF, 0.870f, HALF - 0.008f, crest - .006f, 1, 1, 0);
        // 外立面（和台面板的侧面接成一条 0.15 格高的墙）
        wall(out, Kind.WOOD, Uv.WALL, HALF, 0.870f, FELT_Y, +1);
    }

    // ================================================================
    // 束腰 / 金线
    // ================================================================

    private static void apron(List<Face> out) {
        wall(out, Kind.WOOD_BASE, Uv.WALL, APRON_HALF, APRON_BOTTOM + APRON_CHAMFER,
                TOP_BOTTOM, +1);
        annulus(out, Kind.WOOD_BASE, Uv.TRIM, APRON_HALF, APRON_BOTTOM + APRON_CHAMFER,
                APRON_HALF - APRON_CHAMFER, APRON_BOTTOM, 0, -1, 0);
        flat(out, Kind.WOOD_BASE, Uv.TOP, APRON_HALF - APRON_CHAMFER, APRON_BOTTOM, -1);

        // 金线：一圈 1.4 cm 的铜箍（走 BAND UV，v 铺满这条线的高度）
        wall(out, Kind.GOLD, Uv.BAND, GOLD_BAND_HALF, GOLD_BAND_Y0, GOLD_BAND_Y1, +1);
    }

    // ================================================================
    // 桌腿 / 脚箍 / 横撑
    // ================================================================

    private static void legs(List<Face> out) {
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                leg(out, sx * LEG_AT, sz * LEG_AT);
            }
        }
    }

    /**
     * 一条腿：八边形截面的锥体（四角切 0.03 的斜刀）。
     *
     * <p>上粗下细 —— 直柱腿是"桌子"，收分腿才是"家具"。</p>
     */
    private static void leg(List<Face> out, float cx, float cz) {
        float ht = LEG_TOP_HALF;
        float hb = LEG_BOT_HALF;
        float ct = ht - LEG_CUT;
        float cb = hb - LEG_CUT * (hb / ht);

        float[][] topOct = octagon(cx, cz, ht, ct);
        float[][] botOct = octagon(cx, cz, hb, cb);

        for (int i = 0; i < 8; i++) {
            int j = (i + 1) & 7;
            quad(out, Kind.WOOD_BASE, Uv.LEG, cx, cz,
                    topOct[i][0], LEG_TOP_Y, topOct[i][1],
                    topOct[j][0], LEG_TOP_Y, topOct[j][1],
                    botOct[j][0], LEG_BOT_Y, botOct[j][1],
                    botOct[i][0], LEG_BOT_Y, botOct[i][1]);
        }
        // 腿底封口（看不见，但能从桌下瞄到；不给封口会漏出天空色）
        Face cap = new Face(Kind.WOOD_BASE, Uv.LEG, 4, 0, -1, 0);
        set(cap, 0, cx - hb + cb, LEG_BOT_Y, cz - hb + cb);
        set(cap, 1, cx + hb - cb, LEG_BOT_Y, cz - hb + cb);
        set(cap, 2, cx + hb - cb, LEG_BOT_Y, cz + hb - cb);
        set(cap, 3, cx - hb + cb, LEG_BOT_Y, cz + hb - cb);
        legUv(cap, cx, cz);
        align(cap);
        out.add(cap);

        // 腿肩承接牙板，足端与黄铜脚箍之间留一圈收口。
        boxFaces(out, Kind.WOOD, cx-.15f,.495f,cz-.15f,cx+.15f,.599f,cz+.15f,true,true);
        boxFaces(out, Kind.GOLD, cx-.145f,.479f,cz-.145f,cx+.145f,.495f,cz+.145f,false,true);
        boxFaces(out, Kind.WOOD, cx-.122f,.058f,cz-.122f,cx+.122f,.079f,cz+.122f,true,false);
        foot(out, cx, cz);
    }

    /** 八边形角点（顺序：北、东北切角、东、东南切角、南、西南切角、西、西北切角）。 */
    private static float[][] octagon(float cx, float cz, float h, float cut) {
        return new float[][] {
                {cx - cut, cz - h},
                {cx + cut, cz - h},
                {cx + h, cz - cut},
                {cx + h, cz + cut},
                {cx + cut, cz + h},
                {cx - cut, cz + h},
                {cx - h, cz + cut},
                {cx - h, cz - cut}};
    }

    /** 金脚箍：带上下倒角的小方墩，托在腿下面。 */
    private static void foot(List<Face> out, float cx, float cz) {
        float h = FOOT_HALF;
        float c = FOOT_CHAMFER;
        float top = FOOT_TOP;

        // 四个立面（拐角重叠，垂直相交不可见）
        boxFaces(out, Kind.GOLD, cx - h, c, cz - h, cx + h, top - c, cz + h, false, false);
        // 下倒角（朝外下）
        annulusAt(out, Kind.GOLD, Uv.TRIM, cx, cz, h, c, h - c, 0f, 0, -1, 0);
        // 上倒角（朝外上）
        annulusAt(out, Kind.GOLD, Uv.TRIM, cx, cz, h, top - c, h - c, top, 0, 1, 0);
        // 顶面盖板：腿底只占中间，脚箍内圈 0.116；不盖会从缝里看到地面
        flatAt(out, Kind.GOLD, Uv.TOP, cx, cz, h - c, top, +1);
        // 底面
        flatAt(out, Kind.GOLD, Uv.TOP, cx, cz, h - c, 0f, -1);
    }

    /** 四侧使用相同的牙板、阶梯牙头和横撑上沿。沿桌边的局部坐标逐面旋转。 */
    private static void joinery(List<Face> out) {
        for (int face = 0; face < 4; face++) {
            bar(out, face, Kind.WOOD, 0, 1.84f, .528f, .599f, LEG_AT, .083f);
            bar(out, face, Kind.WOOD_BASE, 0, 1.82f, .511f, .529f, LEG_AT, .090f);
            bar(out, face, Kind.WOOD, 0, 1.88f, RAIL_Y1, .175f, LEG_AT, .036f);
            for (int sign : new int[]{-1, 1}) {
                bar(out, face, Kind.WOOD, sign*1.671f,.160f,.448f,.512f,LEG_AT,.069f);
                bar(out, face, Kind.WOOD_BASE, sign*1.795f,.073f,.365f,.449f,LEG_AT,.062f);
                bar(out, face, Kind.GOLD, sign*1.78f,.021f,RAIL_Y0-.003f,.178f,LEG_AT,.054f);
            }
        }
    }

    private static void bar(List<Face> out, int face, Kind kind, float x, float half,
                            float bottom, float top, float radius, float thickness) {
        float z = face < 2 ? radius : -radius;
        if ((face & 1) == 0) {
            boxFaces(out, kind, x-half,bottom,z-thickness,x+half,top,z+thickness,true,true);
        } else {
            boxFaces(out, kind, z-thickness,bottom,x-half,z+thickness,top,x+half,true,true);
        }
    }

    /** 底部横撑：连接四条腿，让"桌子下面"不再是一片空洞。 */
    private static void rails(List<Face> out) {
        for (int i = 0; i < 2; i++) {
            float s = i == 0 ? -1 : 1;
            // 沿 X 的两根
            boxFaces(out, Kind.WOOD_BASE, -LEG_AT, RAIL_Y0, s * LEG_AT - RAIL_HALF,
                    LEG_AT, RAIL_Y1, s * LEG_AT + RAIL_HALF, true, true);
            // 沿 Z 的两根
            boxFaces(out, Kind.WOOD_BASE, s * LEG_AT - RAIL_HALF, RAIL_Y0, -LEG_AT,
                    s * LEG_AT + RAIL_HALF, RAIL_Y1, LEG_AT, true, true);
        }
    }

    // ================================================================
    // 地面阴影
    // ================================================================

    private static Face shadow() {
        Face f = new Face(Kind.SHADOW, Uv.FELT, 4, 0, 1, 0);
        set(f, 0, -SHADOW_HALF, SHADOW_Y, -SHADOW_HALF);
        set(f, 1, SHADOW_HALF, SHADOW_Y, -SHADOW_HALF);
        set(f, 2, SHADOW_HALF, SHADOW_Y, SHADOW_HALF);
        set(f, 3, -SHADOW_HALF, SHADOW_Y, SHADOW_HALF);
        for (int i = 0; i < 4; i++) {
            f.u[i] = (f.x[i] + SHADOW_HALF) / (2 * SHADOW_HALF);
            f.v[i] = (f.z[i] + SHADOW_HALF) / (2 * SHADOW_HALF);
            f.ao[i] = 1f;
        }
        align(f);
        return f;
    }

    // ================================================================
    // 基本体
    // ================================================================

    /**
     * 一圈竖墙：以桌心为轴、半径 {@code r} 的方形，从 {@code y0} 到 {@code y1}。
     *
     * <p>{@code sign} = +1 法线朝外（桌面外沿），−1 朝内（凸边内侧）。</p>
     */
    private static void wall(List<Face> out, Kind k, Uv uv, float r, float y0, float y1, int sign) {
        float[][] along = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        float[][] outw = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int i = 0; i < 4; i++) {
            float ax = along[i][0];
            float az = along[i][1];
            float ox = outw[i][0];
            float oz = outw[i][1];
            Face f = new Face(k, uv, 4, ox * sign, 0, oz * sign);
            set(f, 0, -ax * r + ox * r, y0, -az * r + oz * r);
            set(f, 1, ax * r + ox * r, y0, az * r + oz * r);
            set(f, 2, ax * r + ox * r, y1, az * r + oz * r);
            set(f, 3, -ax * r + ox * r, y1, -az * r + oz * r);
            if (uv == Uv.BAND) {
                bandUv(f, y0, y1);
            } else {
                wallUv(f);
            }
            align(f);
            out.add(f);
        }
    }

    /**
     * 一圈斜带（倒角 / 圆角 / 扶手顶面）：外方 {@code (rA,yA)} 到内方 {@code (rB,yB)}。
     *
     * <p>四个梯形拼成一个方环，<b>拐角 45° 斜接</b> —— 四条边各自铺满的话，拐角会有两块
     * 共面的顶面互相打架（z-fighting）。这里的拆法正好无缝。</p>
     *
     * @param hint 法线应该朝哪边（只用它定符号，避免剖面走向决定正反）
     */
    private static void annulus(List<Face> out, Kind k, Uv uv, float rA, float yA, float rB, float yB,
                                float hx, float hy, float hz) {
        ring(out, k, uv, 0f, 0f, rA, yA, rB, yB, hx, hy, hz);
    }

    private static void annulusAt(List<Face> out, Kind k, Uv uv, float cx, float cz,
                                  float rA, float yA, float rB, float yB,
                                  float hx, float hy, float hz) {
        ring(out, k, uv, cx, cz, rA, yA, rB, yB, hx, hy, hz);
    }

    private static void ring(List<Face> out, Kind k, Uv uv, float cx, float cz,
                             float rA, float yA, float rB, float yB,
                             float hx, float hy, float hz) {
        if (Math.abs(rA - rB) < 1e-6f && Math.abs(yA - yB) < 1e-6f) {
            return;
        }
        float[][] along = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        float[][] outw = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int i = 0; i < 4; i++) {
            float ax = along[i][0];
            float az = along[i][1];
            float ox = outw[i][0];
            float oz = outw[i][1];
            float px0 = cx - ax * rA + ox * rA;
            float pz0 = cz - az * rA + oz * rA;
            float px1 = cx + ax * rA + ox * rA;
            float pz1 = cz + az * rA + oz * rA;
            float px2 = cx + ax * rB + ox * rB;
            float pz2 = cz + az * rB + oz * rB;
            float px3 = cx - ax * rB + ox * rB;
            float pz3 = cz - az * rB + oz * rB;
            // 法线：由三点叉积，再用 hint 定符号
            float ux = px1 - px0;
            float uy = 0f;
            float uz = pz1 - pz0;
            float vx = px2 - px0;
            float vy = yB - yA;
            float vz = pz2 - pz0;
            float nx = uy * vz - uz * vy;
            float ny = uz * vx - ux * vz;
            float nz = ux * vy - uy * vx;
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len < 1e-9f) {
                continue;
            }
            nx /= len;
            ny /= len;
            nz /= len;
            if (nx * hx + ny * hy + nz * hz < 0) {
                nx = -nx;
                ny = -ny;
                nz = -nz;
            }
            Face f = new Face(k, uv, 4, nx, ny, nz);
            set(f, 0, px0, yA, pz0);
            set(f, 1, px1, yA, pz1);
            set(f, 2, px2, yB, pz2);
            set(f, 3, px3, yB, pz3);
            if (uv == Uv.TRIM) {
                trimUv(f);
            } else {
                wallUv(f);
            }
            align(f);
            out.add(f);
        }
    }

    /** 以桌心为中心的水平方块。{@code ySign} = +1 朝上、−1 朝下。 */
    private static void flat(List<Face> out, Kind k, Uv uv, float r, float y, int ySign) {
        Face f = new Face(k, uv, 4, 0, ySign, 0);
        set(f, 0, -r, y, -r);
        set(f, 1, r, y, -r);
        set(f, 2, r, y, r);
        set(f, 3, -r, y, r);
        boxUv(f, true);
        align(f);
        out.add(f);
    }

    /** 水平小方块（以 cx,cz 为中心）。 */
    private static void flatAt(List<Face> out, Kind k, Uv uv, float cx, float cz,
                               float r, float y, int ySign) {
        Face f = new Face(k, uv, 4, 0, ySign, 0);
        set(f, 0, cx - r, y, cz - r);
        set(f, 1, cx + r, y, cz - r);
        set(f, 2, cx + r, y, cz + r);
        set(f, 3, cx - r, y, cz + r);
        boxUv(f, true);
        align(f);
        out.add(f);
    }

    /** 一个轴对齐盒子；{@code top}/{@code bottom} 控制要不要画顶/底。 */
    private static void boxFaces(List<Face> out, Kind k,
                                 float x0, float y0, float z0, float x1, float y1, float z1,
                                 boolean top, boolean bottom) {
        out.add(boxFace(k, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0));
        out.add(boxFace(k, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0));
        out.add(boxFace(k, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, 0, 0, -1));
        out.add(boxFace(k, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1));
        if (top) {
            out.add(boxFace(k, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0));
        }
        if (bottom) {
            out.add(boxFace(k, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0));
        }
    }

    private static Face boxFace(Kind k,
                                float ax, float ay, float az,
                                float bx, float by, float bz,
                                float cx, float cy, float cz,
                                float dx, float dy, float dz,
                                float nx, float ny, float nz) {
        Face f = new Face(k, Uv.WALL, 4, nx, ny, nz);
        set(f, 0, ax, ay, az);
        set(f, 1, bx, by, bz);
        set(f, 2, cx, cy, cz);
        set(f, 3, dx, dy, dz);
        if (Math.abs(ny) > 0.5f) {
            boxUv(f, true);
        } else {
            wallUv(f);
        }
        align(f);
        return f;
    }

    /** 一个四边形：法线由三点叉积推出，再用"离桌心更远"定符号。 */
    private static void quad(List<Face> out, Kind k, Uv uv, float cxCenter, float czCenter,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz) {
        float ux = bx - ax;
        float uy = by - ay;
        float uz = bz - az;
        float vx = cx - ax;
        float vy = cy - ay;
        float vz = cz - az;
        float nx = uy * vz - uz * vy;
        float ny = uz * vx - ux * vz;
        float nz = ux * vy - uy * vx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-9f) {
            return;
        }
        nx /= len;
        ny /= len;
        nz /= len;
        float mx = (ax + bx + cx + dx) / 4 - cxCenter;
        float mz = (az + bz + cz + dz) / 4 - czCenter;
        if (nx * mx + nz * mz < 0) {
            nx = -nx;
            ny = -ny;
            nz = -nz;
        }
        Face f = new Face(k, uv, 4, nx, ny, nz);
        set(f, 0, ax, ay, az);
        set(f, 1, bx, by, bz);
        set(f, 2, cx, cy, cz);
        set(f, 3, dx, dy, dz);
        if (uv == Uv.LEG) {
            legUv(f, cxCenter, czCenter);
        } else {
            wallUv(f);
        }
        align(f);
        out.add(f);
    }

    // ================================================================
    // UV / 顶点色
    // ================================================================

    private static void set(Face f, int i, float px, float py, float pz) {
        f.x[i] = px;
        f.y[i] = py;
        f.z[i] = pz;
    }

    /** 侧面 UV：沿墙方向 × 世界高度。 */
    private static void wallUv(Face f) {
        for (int i = 0; i < f.n; i++) {
            f.u[i] = TileAtlas.u(f.along(i), regionX(f.kind), regionSize(f.kind));
            f.v[i] = TileAtlas.v(f.y[i], regionY(f.kind), regionSize(f.kind));
            f.ao[i] = ao(f.y[i]);
        }
    }

    /** 水平面 UV：x / z 直接铺。 */
    private static void boxUv(Face f, boolean horizontal) {
        for (int i = 0; i < f.n; i++) {
            f.u[i] = TileAtlas.u(f.x[i], regionX(f.kind), regionSize(f.kind));
            f.v[i] = TileAtlas.v(horizontal ? f.z[i] : f.y[i], regionY(f.kind), regionSize(f.kind));
            f.ao[i] = ao(f.y[i]);
        }
    }

    /** 窄条金线：v 铺满线高，u 沿长度缓慢变化（金料图集的 v 是横断面）。 */
    private static void bandUv(Face f, float y0, float y1) {
        float dy = Math.max(1e-6f, y1 - y0);
        for (int i = 0; i < f.n; i++) {
            f.u[i] = TileAtlas.u(f.along(i) * 0.5f, TileAtlas.GOLD_X, TileAtlas.GOLD_SIZE);
            float t = (f.y[i] - y0) / dy;
            f.v[i] = (TileAtlas.GOLD_Y + t * (TileAtlas.GOLD_SIZE - 1)) / (float) TileAtlas.SIZE;
            f.ao[i] = ao(f.y[i]);
        }
    }

    /**
     * 断面 UV：u 沿棱、v 跨棱（0 = 内沿，1 = 外沿）。
     *
     * <p>⚠️ v 必须换算成<b>图集 UV</b>（{@code (ry + t*63)/2048}），不能直接写 0/1 ——
     * 写 0/1 会让每条倒角去采样"整张图集从顶到底的一条竖线"，v≈1 那一端正好是牌面区，
     * 于是桌沿上出现一排白色亮点（2026-12-08 实机踩到）。</p>
     */
    private static void trimUv(Face f) {
        int ry = f.kind == Kind.GOLD ? TileAtlas.TRIM_GOLD_Y : TileAtlas.TRIM_WOOD_Y;
        for (int i = 0; i < f.n; i++) {
            int rx = f.kind == Kind.GOLD ? TileAtlas.TRIM_GOLD_X : TileAtlas.TRIM_WOOD_X;
            f.u[i] = TileAtlas.u(f.along(i) * 0.25f, rx, TileAtlas.TRIM_SIZE);
            float t = (i < 2) ? 1f : 0f;
            f.v[i] = (ry + t * (TileAtlas.TRIM_SIZE - 1)) / (float) TileAtlas.SIZE;
            f.ao[i] = ao(f.y[i]);
        }
    }

    /**
     * 桌腿：木纹竖直走。
     *
     * <p>木料图集的纹理线是“竖线”（constant u，沿 v 延伸）。所以 u 要沿腿的**周长**、
     * v 要沿**高度**，腿上的纹才是竖的；反过来（u = 高度）会把纹转成水平一圈圈，
     * 而且八个面各自从不同的 along 起算，拐角处纹路会断开 —— 实机看起来就是“贴图碎了”。</p>
     *
     * <p>接缝放在**朝桌心**的那个内角：从外面看不到。每张腿的接缝因此各自藏在自己后面。</p>
     */
    private static void legUv(Face f, float cxCenter, float czCenter) {
        float ref = (float) Math.atan2(-czCenter, -cxCenter);
        float tau = (float) (Math.PI * 2);
        for (int i = 0; i < f.n; i++) {
            if (Math.abs(f.ny) > 0.5f) {
                // 腿底封口：水平面，按 x/z 铺（基本看不见，脚箍盖板会盖住）
                f.u[i] = TileAtlas.u(f.x[i], TileAtlas.WOOD_BASE_X, TileAtlas.WOOD_BASE_SIZE);
                f.v[i] = TileAtlas.v(f.z[i], TileAtlas.WOOD_BASE_Y, TileAtlas.WOOD_BASE_SIZE);
            } else {
                float ang = (float) Math.atan2(f.z[i] - czCenter, f.x[i] - cxCenter) - ref;
                ang = (ang % tau + tau) % tau;
                // 平均外接半径 ≈ (0.132 + 0.108) / 2；角度 × 半径 ≈ 周长
                float around = ang * 0.120f;
                f.u[i] = TileAtlas.u(around, TileAtlas.WOOD_BASE_X, TileAtlas.WOOD_BASE_SIZE);
                f.v[i] = TileAtlas.v(f.y[i], TileAtlas.WOOD_BASE_Y, TileAtlas.WOOD_BASE_SIZE);
            }
            f.ao[i] = ao(f.y[i]);
        }
    }

    private static int regionX(Kind k) {
        return switch (k) {
            case WOOD, TOP -> TileAtlas.WOOD_X;
            case WOOD_BASE -> TileAtlas.WOOD_BASE_X;
            case GOLD -> TileAtlas.GOLD_X;
            case SHADOW -> TileAtlas.SHADOW_X;
        };
    }

    private static int regionY(Kind k) {
        return switch (k) {
            case WOOD, TOP -> TileAtlas.WOOD_Y;
            case WOOD_BASE -> TileAtlas.WOOD_BASE_Y;
            case GOLD -> TileAtlas.GOLD_Y;
            case SHADOW -> TileAtlas.SHADOW_Y;
        };
    }

    private static int regionSize(Kind k) {
        return switch (k) {
            case WOOD, TOP -> TileAtlas.WOOD_SIZE;
            case WOOD_BASE -> TileAtlas.WOOD_BASE_SIZE;
            case GOLD -> TileAtlas.GOLD_SIZE;
            case SHADOW -> TileAtlas.SHADOW_SIZE;
        };
    }

    /** 贴地的地方暗一点（假的接触遮蔽）。 */
    private static float ao(float y) {
        float t = Math.min(1f, Math.max(0f, y / 0.5f));
        t = t * t * (3 - 2 * t);
        return 0.82f + 0.18f * t;
    }

    /** 按法线把绕向统一成"从法线一侧看是逆时针"，离线渲染的背面剔除才不会误杀。 */
    private static void align(Face f) {
        if (f.n < 3) {
            return;
        }
        float ux = f.x[1] - f.x[0];
        float uy = f.y[1] - f.y[0];
        float uz = f.z[1] - f.z[0];
        float vx = f.x[2] - f.x[0];
        float vy = f.y[2] - f.y[0];
        float vz = f.z[2] - f.z[0];
        float cx = uy * vz - uz * vy;
        float cy = uz * vx - ux * vz;
        float cz = ux * vy - uy * vx;
        if (cx * f.nx + cy * f.ny + cz * f.nz < 0) {
            f.swap(1, f.n - 1);
        }
    }
}
