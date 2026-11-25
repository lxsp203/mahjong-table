package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.TableGeom;

/**
 * 牌桌渲染器。整张 2×2 的桌子由<b>主块</b>一次画完，另外三块直接返回。
 *
 * <h2>结构（自下而上）</h2>
 * <pre>
 *   桌腿   0.00 → 0.52   四根 0.12 见方，内缩到 ±0.86
 *   裙板   0.52 → 0.60   1.86 见方的箱体，比台面内缩，形成阴影线
 *   台面   0.60 → 0.66   2.0 × 2.0 的板，顶面用 table_top 贴图
 *   凸边   0.66 → 0.69   内沿 0.925 的木框，<b>真的比绒布高 3cm</b>
 * </pre>
 *
 * <p>凸边是这张桌子"像个桌子"的关键：它产生一条真实的明暗交界，
 * 比在贴图上画一条线有说服力得多。</p>
 */
public class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {

    private static final ResourceLocation TOP_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_top.png");
    private static final ResourceLocation WOOD_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_wood.png");

    private static final RenderType TOP_TYPE = RenderType.entityCutoutNoCull(TOP_TEX);
    private static final RenderType WOOD_TYPE = RenderType.entityCutoutNoCull(WOOD_TEX);

    /** 台面半宽（正好占满 2×2 的脚印）。 */
    private static final float HALF = (float) TableGeom.TABLE_HALF;
    /** 绒布上表面 = 布局里 y=0 的那一层。 */
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;
    /** 台面板厚。 */
    private static final float SLAB_T = 0.06f;
    /** 凸边上沿。 */
    private static final float LIP_Y = FELT_Y + 0.03f;
    /** 凸边内沿：牌最外沿 0.913，留一点余量。 */
    private static final float LIP_IN = 0.925f;
    /** 裙板外沿。 */
    private static final float APRON_HALF = 0.93f;
    /** 裙板上沿 / 桌腿上沿。 */
    private static final float APRON_Y1 = FELT_Y - SLAB_T;

    private static final float LEG_HALF = 0.06f;
    private static final float LEG_AT = 0.86f;

    public TableRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TableBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        if (!be.isMaster()) {
            return;
        }

        pose.pushPose();
        // 渲染原点在主块，桌子中心在 2×2 的正中
        pose.translate(1.0, 0.0, 1.0);
        Matrix4f m = pose.last().pose();

        VertexConsumer wood = buffers.getBuffer(WOOD_TYPE);
        VertexConsumer top = buffers.getBuffer(TOP_TYPE);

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

        pose.popPose();
    }

    @Override
    public boolean shouldRenderOffScreen(TableBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 128;
    }

    // ================================================================
    // 几何
    // ================================================================

    /**
     * 轴对齐长方体。
     *
     * @param topTex 顶面用这个 {@link VertexConsumer} 画（{@code null} 表示顶面也用木料）
     */
    private static void box(VertexConsumer wood, VertexConsumer topTex,
                            Matrix4f m, int light, int ov,
                            float x0, float y0, float z0,
                            float x1, float y1, float z1,
                            boolean texturedTop) {
        // 上 +Y
        if (texturedTop && topTex != null) {
            topFace(topTex, m, light, ov, x0, y0, z0, x1, y1, z1);
        } else {
            quad(wood, m, light, ov,
                    x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0);
        }
        // 下 -Y
        quad(wood, m, light, ov,
                x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0);
        // 北 -Z
        quad(wood, m, light, ov,
                x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1);
        // 南 +Z
        quad(wood, m, light, ov,
                x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1);
        // 西 -X
        quad(wood, m, light, ov,
                x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0);
        // 东 +X
        quad(wood, m, light, ov,
                x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0);
    }

    /** 顶面：把整张 2×2 的图贴上去，所以 UV 按世界坐标算。 */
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
