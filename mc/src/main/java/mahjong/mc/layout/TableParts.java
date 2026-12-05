package mahjong.mc.layout;

import java.util.ArrayList;
import java.util.List;

/**
 * 牌桌本体的几何：一组轴对齐盒子。
 *
 * <p><b>为什么单独抽出来</b>：渲染器和离线预览工具必须画的是同一份东西。
 * 之前在渲染器里手写盒子，改尺寸时肉眼对不齐、贴图和几何各改各的，踩过好几次。
 * 现在几何只有这一份，两边都从 {@link #all()} 读。</p>
 *
 * <p>坐标以桌心为原点、{@code y = 0} 是地面；绒布面在 {@link TableGeom#TABLE_TOP_Y}。</p>
 */
public final class TableParts {

    /** 盒子用哪种材质。 */
    public enum Kind {
        /** 木料（台面侧板、凸边）—— 图集里 (512,0) 那一块。 */
        WOOD,
        /** 底座木料（底座 / 桌腿 / 束腰）—— 图集里 (576,0)，和上面那块不同色。 */
        WOOD_BASE,
        /** 金料（箍线、饰线）。 */
        GOLD,
        /** 台面板：顶面用桌面贴图，其余面用木料。 */
        TOP
    }

    /** 一个轴对齐盒子。 */
    public record Part(Kind kind,
                       float x0, float y0, float z0,
                       float x1, float y1, float z1) {
    }

    // ---- 剖面 ----
    private static final float HALF = (float) TableGeom.TABLE_HALF;
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;

    /** 底座。 */
    private static final float PLINTH_HALF = HALF - 0.06f;
    private static final float PLINTH_Y1 = 0.14f;

    /** 桌腿 + 腿箍。 */
    private static final float LEG_HALF = 0.115f;
    private static final float LEG_AT = HALF - 0.40f;
    private static final float LEG_Y1 = 0.62f;
    private static final float LEG_BAND_Y0 = 0.34f;
    private static final float LEG_BAND_Y1 = 0.40f;

    /** 束腰：比台面收进，压出阴影线。 */
    private static final float WAIST_HALF = HALF - 0.14f;
    private static final float WAIST_Y0 = LEG_Y1;
    private static final float WAIST_Y1 = FELT_Y - 0.06f;

    /** 凸边：内高外低两级台阶。内沿紧贴手牌带外沿。 */
    private static final float LIP_IN = (float) TableGeom.BAND_OUT + 0.010f;
    private static final float LIP_MID = HALF - 0.10f;
    private static final float LIP_Y_IN = FELT_Y + 0.04f;
    private static final float LIP_Y_OUT = FELT_Y + 0.02f;

    private static final float GOLD_T = 0.012f;

    private TableParts() {
    }

    /** 全部盒子，从下往上。 */
    public static List<Part> all() {
        List<Part> out = new ArrayList<>(48);

        // ---- 底座 ----
        out.add(new Part(Kind.WOOD_BASE, -PLINTH_HALF, 0f, -PLINTH_HALF,
                PLINTH_HALF, PLINTH_Y1, PLINTH_HALF));
        // 底座上沿一道金边（只做一圈窄边，不能铺成整片金板）
        ring(out, PLINTH_HALF + 0.015f, 0.04f, PLINTH_Y1, PLINTH_Y1 + 0.018f);

        // ---- 桌腿 + 腿箍 ----
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                float x = sx * LEG_AT;
                float z = sz * LEG_AT;
                out.add(new Part(Kind.WOOD_BASE,
                        x - LEG_HALF, PLINTH_Y1, z - LEG_HALF,
                        x + LEG_HALF, LEG_Y1, z + LEG_HALF));
                out.add(new Part(Kind.GOLD,
                        x - LEG_HALF - GOLD_T, LEG_BAND_Y0, z - LEG_HALF - GOLD_T,
                        x + LEG_HALF + GOLD_T, LEG_BAND_Y1, z + LEG_HALF + GOLD_T));
            }
        }

        // ---- 束腰 ----
        out.add(new Part(Kind.WOOD_BASE, -WAIST_HALF, WAIST_Y0, -WAIST_HALF,
                WAIST_HALF, WAIST_Y1, WAIST_HALF));
        // 束腰上沿的金箍，压在台面下面形成阴影线（同样只做窄边）
        ring(out, WAIST_HALF + 0.03f, 0.05f, WAIST_Y1 - 0.025f, WAIST_Y1);

        // ---- 台面 ----
        out.add(new Part(Kind.TOP, -HALF, WAIST_Y1, -HALF, HALF, FELT_Y, HALF));

        // ---- 凸边：内高 ----
        out.add(new Part(Kind.WOOD, -HALF, FELT_Y, -LIP_MID, HALF, LIP_Y_IN, -LIP_IN));
        out.add(new Part(Kind.WOOD, -HALF, FELT_Y, LIP_IN, HALF, LIP_Y_IN, LIP_MID));
        out.add(new Part(Kind.WOOD, -LIP_MID, FELT_Y, -LIP_IN, -LIP_IN, LIP_Y_IN, LIP_IN));
        out.add(new Part(Kind.WOOD, LIP_IN, FELT_Y, -LIP_IN, LIP_MID, LIP_Y_IN, LIP_IN));

        // ---- 凸边：外低 ----
        out.add(new Part(Kind.WOOD, -HALF, FELT_Y, -HALF, HALF, LIP_Y_OUT, -LIP_MID));
        out.add(new Part(Kind.WOOD, -HALF, FELT_Y, LIP_MID, HALF, LIP_Y_OUT, HALF));
        out.add(new Part(Kind.WOOD, -HALF, FELT_Y, -LIP_MID, -LIP_MID, LIP_Y_OUT, LIP_MID));
        out.add(new Part(Kind.WOOD, LIP_MID, FELT_Y, -LIP_MID, HALF, LIP_Y_OUT, LIP_MID));

        // ---- 两级台阶之间的金线 ----
        out.add(new Part(Kind.GOLD, -HALF, FELT_Y, -LIP_MID - GOLD_T,
                HALF, LIP_Y_OUT + 0.004f, -LIP_MID + GOLD_T));
        out.add(new Part(Kind.GOLD, -HALF, FELT_Y, LIP_MID - GOLD_T,
                HALF, LIP_Y_OUT + 0.004f, LIP_MID + GOLD_T));
        out.add(new Part(Kind.GOLD, -LIP_MID - GOLD_T, FELT_Y, -LIP_MID,
                -LIP_MID + GOLD_T, LIP_Y_OUT + 0.004f, LIP_MID));
        out.add(new Part(Kind.GOLD, LIP_MID - GOLD_T, FELT_Y, -LIP_MID,
                LIP_MID + GOLD_T, LIP_Y_OUT + 0.004f, LIP_MID));

        return out;
    }

    /** 台面总高（含凸边），给方块碰撞箱用。 */
    public static float totalHeight() {
        return LIP_Y_IN;
    }

    /**
     * 沿方形边缘铺一圈金料。
     *
     * <p>这里必须是<b>四条窄边</b>，不能铺成一整块板 —— 铺成板会把下一层的顶面
     * 整个刷成金色，整张桌子就"全是金的"了。</p>
     *
     * @param half      外沿半宽
     * @param thickness 边的宽度
     */
    private static void ring(List<Part> out, float half, float thickness, float y0, float y1) {
        float t = thickness;
        out.add(new Part(Kind.GOLD, -half, y0, -half, half, y1, -half + t));
        out.add(new Part(Kind.GOLD, -half, y0, half - t, half, y1, half));
        out.add(new Part(Kind.GOLD, -half, y0, -half + t, -half + t, y1, half - t));
        out.add(new Part(Kind.GOLD, half - t, y0, -half + t, half, y1, half - t));
    }
}
