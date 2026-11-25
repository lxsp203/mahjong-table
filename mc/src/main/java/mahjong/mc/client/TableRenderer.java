package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.TableGeom;

/**
 * 牌桌渲染器。整张 5×5 的桌子由<b>主块</b>一次画完，另外十五块直接返回。
 *
 * <h2>结构（自下而上）</h2>
 * <pre>
 *   桌腿   0.00 → 0.50   四根 0.20 见方，内缩到 ±1.75
 *   裙板   0.50 → 0.58   内缩，压出阴影线
 *   台面   0.58 → 0.66   4.0 × 4.0 的板，顶面用 table_top 贴图
 *   凸边   0.66 → 0.69   内沿 BAND_OUT 的木框，<b>真的比绒布高 3cm</b>
 * </pre>
 */
public class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {

    private static final ResourceLocation TOP_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_top.png");
    private static final ResourceLocation WOOD_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_wood.png");
    private static final ResourceLocation WIND_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_winds.png");

    private static final RenderType TOP_TYPE = RenderType.entityCutoutNoCull(TOP_TEX);
    private static final RenderType WOOD_TYPE = RenderType.entityCutoutNoCull(WOOD_TEX);

    /** 方位字图集，给 {@link WindFlame} 的渲染类型用。 */
    static ResourceLocation windTexture() {
        return WIND_TEX;
    }

    private static final float HALF = (float) TableGeom.TABLE_HALF;
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;
    private static final float SLAB_T = 0.08f;
    private static final float LIP_Y = FELT_Y + 0.03f;
    /** 凸边内沿：就在手牌带外面一点点。 */
    private static final float LIP_IN = (float) TableGeom.BAND_OUT + 0.012f;
    private static final float APRON_HALF = HALF - 0.13f;
    private static final float APRON_Y1 = FELT_Y - SLAB_T;

    private static final float LEG_HALF = 0.13f;
    private static final float LEG_AT = HALF - 0.31f;

    /** 方位字离桌心的半径，和桌面贴图的分区用同一条常量。 */
    private static final float WIND_R = (float) (TableGeom.WALL_IN * 0.70);
    /** 立牌半宽 / 半高。字和火共用这一个四边形。 */
    private static final float WIND_W = 0.17f;
    private static final float WIND_H = 0.21f;

    public TableRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TableBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        if (!be.isMaster()) {
            return;
        }

        pose.pushPose();
        // 渲染原点在主块，桌子中心在 5×5 的正中
        pose.translate(2.5, 0.0, 2.5);
        Matrix4f m = pose.last().pose();

        VertexConsumer wood = buffers.getBuffer(WOOD_TYPE);
        VertexConsumer top = buffers.getBuffer(TOP_TYPE);

        // 火焰的时间推进：用世界时间，暂停/时间流速变化都会跟着走
        if (be.getLevel() != null) {
            WindFlame.tick((be.getLevel().getGameTime() + partialTick) / 20.0f);
        }

        // ---- 桌腿 ----
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                float cx = sx * LEG_AT;
                float cz = sz * LEG_AT;
                box(wood, null, m, packedLight, packedOverlay,
                        cx - LEG_HALF, 0f, cz - LEG_HALF,
                        cx + LEG_HALF, APRON_Y1, cz + LEG_HALF, false);
            }
        }

        // ---- 裙板 ----
        box(wood, null, m, packedLight, packedOverlay,
                -APRON_HALF, APRON_Y1 - 0.08f, -APRON_HALF,
                APRON_HALF, APRON_Y1, APRON_HALF, false);

        // ---- 台面（顶面用桌面贴图）----
        box(wood, top, m, packedLight, packedOverlay,
                -HALF, APRON_Y1, -HALF,
                HALF, FELT_Y, HALF, true);

        // ---- 凸边：四条，真的比绒布高 ----
        box(wood, null, m, packedLight, packedOverlay,
                -HALF, FELT_Y, -HALF, HALF, LIP_Y, -LIP_IN, false);
        box(wood, null, m, packedLight, packedOverlay,
                -HALF, FELT_Y, LIP_IN, HALF, LIP_Y, HALF, false);
        box(wood, null, m, packedLight, packedOverlay,
                -HALF, FELT_Y, -LIP_IN, -LIP_IN, LIP_Y, LIP_IN, false);
        box(wood, null, m, packedLight, packedOverlay,
                LIP_IN, FELT_Y, -LIP_IN, HALF, LIP_Y, LIP_IN, false);

        // ---- 东南西北：立起来 + 绿色火焰 ----
        drawWinds(buffers, m);

        pose.popPose();
    }

    @Override
    public boolean shouldRenderOffScreen(TableBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 160;
    }

    // ================================================================
    // 东南西北
    // ================================================================

    /**
     * 画四家的方位：一块<b>立起来的字牌</b>，字上烧着绿火。
     *
     * <p><b>为什么不在贴图里烤死</b>：方位是游戏状态，不是美术资产。庄家轮转、
     * 座位变化、以后要把东风高亮，都要求它能跟着变。</p>
     *
     * <p><b>火不是另画一块平面</b>：每个座位只有一个四边形，字形贴图和火焰都在
     * 同一个面上，由 {@link WindFlame} 的片元着色器合成 —— 火的"燃料"就是字形的 alpha。
     * 所以火是<b>烧在笔画上</b>的，不是垫在字后面的一团光。</p>
     */
    private static void drawWinds(MultiBufferSource buffers, Matrix4f m) {
        RenderType type = WindFlame.type();
        if (type == null) {
            return;
        }
        VertexConsumer vc = buffers.getBuffer(type);

        for (int seat = 0; seat < 4; seat++) {
            float cx;
            float cz;
            float rtx;
            float rtz;
            // 座位 = 世界方位：0 東(+X) 1 南(+Z) 2 西(−X) 3 北(−Z)
            // rt = 该座位看过去时的"右"
            switch (seat) {
                case 0:
                    cx = WIND_R;
                    cz = 0f;
                    rtx = 0f;
                    rtz = -1f;
                    break;
                case 1:
                    cx = 0f;
                    cz = WIND_R;
                    rtx = 1f;
                    rtz = 0f;
                    break;
                case 2:
                    cx = -WIND_R;
                    cz = 0f;
                    rtx = 0f;
                    rtz = 1f;
                    break;
                default:
                    cx = 0f;
                    cz = -WIND_R;
                    rtx = -1f;
                    rtz = 0f;
                    break;
            }

            // 图集 2×2：東(0,0) 南(.5,0) 西(0,.5) 北(.5,.5)
            float u0 = (seat % 2) * 0.5f;
            float v0 = (seat / 2) * 0.5f;
            standing(vc, m, cx, cz, FELT_Y, WIND_W, WIND_H, rtx, rtz,
                    u0, u0 + 0.5f, v0, v0 + 0.5f);
        }
    }

    /**
     * 一块立在桌面上的四边形。顶点格式是 {@code POSITION_COLOR_TEX}，
     * 所以只写位置 / 颜色 / UV，不写光照和法线。
     *
     * @param vTop    顶边的 V（图集里格子的上沿，值更小）
     * @param vBottom 底边的 V（格子下沿，值更大）
     */
    private static void standing(VertexConsumer vc, Matrix4f m,
                                 float cx, float cz, float baseY, float halfW, float halfH,
                                 float rtx, float rtz,
                                 float u0, float u1, float vTop, float vBottom) {
        float y0 = baseY;
        float y1 = baseY + halfH * 2f;
        vc.vertex(m, cx - rtx * halfW, y0, cz - rtz * halfW)
                .color(255, 255, 255, 255).uv(u0, vBottom).endVertex();
        vc.vertex(m, cx + rtx * halfW, y0, cz + rtz * halfW)
                .color(255, 255, 255, 255).uv(u1, vBottom).endVertex();
        vc.vertex(m, cx + rtx * halfW, y1, cz + rtz * halfW)
                .color(255, 255, 255, 255).uv(u1, vTop).endVertex();
        vc.vertex(m, cx - rtx * halfW, y1, cz - rtz * halfW)
                .color(255, 255, 255, 255).uv(u0, vTop).endVertex();
    }

    // ================================================================
    // 几何
    // ================================================================

    private static void box(VertexConsumer wood, VertexConsumer topTex,
                            Matrix4f m, int light, int ov,
                            float x0, float y0, float z0,
                            float x1, float y1, float z1,
                            boolean texturedTop) {
        if (texturedTop && topTex != null) {
            topFace(topTex, m, light, ov, x0, y0, z0, x1, y1, z1);
        } else {
            quad(wood, m, light, ov,
                    x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0);
        }
        quad(wood, m, light, ov,
                x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0);
        quad(wood, m, light, ov,
                x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1);
        quad(wood, m, light, ov,
                x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1);
        quad(wood, m, light, ov,
                x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0);
        quad(wood, m, light, ov,
                x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0);
    }

    /** 顶面：整张桌面图按世界坐标铺，所以 UV 由位置反算，和布局用同一套映射。 */
    private static void topFace(VertexConsumer vc, Matrix4f m, int light, int ov,
                                float x0, float y0, float z0,
                                float x1, float y1, float z1) {
        float u0 = (x0 + HALF) / (2 * HALF);
        float u1 = (x1 + HALF) / (2 * HALF);
        float v0 = (z0 + HALF) / (2 * HALF);
        float v1 = (z1 + HALF) / (2 * HALF);

        vertex(vc, m, x0, y1, z1, u0, v1, 0, 1, 0, light, ov);
        vertex(vc, m, x1, y1, z1, u1, v1, 0, 1, 0, light, ov);
        vertex(vc, m, x1, y1, z0, u1, v0, 0, 1, 0, light, ov);
        vertex(vc, m, x0, y1, z0, u0, v0, 0, 1, 0, light, ov);
    }

    private static void quad(VertexConsumer vc, Matrix4f m, int light, int ov,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             float nx, float ny, float nz) {
        vertex(vc, m, ax, ay, az, 0f, 1f, nx, ny, nz, light, ov);
        vertex(vc, m, bx, by, bz, 1f, 1f, nx, ny, nz, light, ov);
        vertex(vc, m, cx, cy, cz, 1f, 0f, nx, ny, nz, light, ov);
        vertex(vc, m, dx, dy, dz, 0f, 0f, nx, ny, nz, light, ov);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m,
                               float x, float y, float z,
                               float u, float v,
                               float nx, float ny, float nz,
                               int light, int ov) {
        vc.vertex(m, x, y, z)
                .color(255, 255, 255, 255)
                .uv(u, v)
                .overlayCoords(ov)
                .uv2(light)
                .normal(nx, ny, nz)
                .endVertex();
    }
}
