package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.TableGeom;

/**
 * 牌桌渲染器。
 *
 * <p>只画桌子本体（木框 + 绒布），牌还没开始画。整张 1.96 格的桌面由<b>主块</b>
 * 一次性画完，另外三块直接返回。</p>
 *
 * <p>先用<strong>纯色几何</strong>（白色贴图 + 顶点色）把形状定下来，暂时不做贴图管线。
 * 这样能先确认比例和位置对不对，再花时间画贴图。</p>
 */
public class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {

    /** MC 自带的 1×1 纯白贴图，配合顶点色就能画出任意纯色。 */
    private static final ResourceLocation WHITE = new ResourceLocation("textures/misc/white.png");
    private static final RenderType TYPE = RenderType.entityCutoutNoCull(WHITE);

    // ---- 配色 ----
    private static final float[] WOOD = {0.455f, 0.306f, 0.192f};
    private static final float[] FELT = {0.165f, 0.447f, 0.373f};

    /** 桌面半宽。 */
    private static final float HALF = (float) TableGeom.TABLE_HALF;
    /** 桌面高度。 */
    private static final float TOP = (float) TableGeom.TABLE_TOP_Y;
    /** 绒布半宽（木框宽度 = HALF − FELT_HALF）。 */
    private static final float FELT_HALF = (float) TableGeom.TABLE_HALF - 0.06f;

    public TableRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TableBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        if (!be.isMaster()) {
            return;
        }

        VertexConsumer vc = buffers.getBuffer(TYPE);

        pose.pushPose();
        // 渲染原点在主块，桌子中心 2×2 的正中，所以偏移 (1, 0, 1)
        pose.translate(1.0, 0.0, 1.0);
        Matrix4f m = pose.last().pose();

        // 绒布：中间一块，顶面就是 TABLE_TOP_Y
        box(vc, m, packedLight, packedOverlay,
                -FELT_HALF, 0f, -FELT_HALF,
                FELT_HALF, TOP, FELT_HALF, FELT);

        // 木框：四条边，与绒布同高，XZ 上不重叠，不会 z-fighting
        box(vc, m, packedLight, packedOverlay,
                -HALF, 0f, -HALF, HALF, TOP, -FELT_HALF, WOOD);
        box(vc, m, packedLight, packedOverlay,
                -HALF, 0f, FELT_HALF, HALF, TOP, HALF, WOOD);
        box(vc, m, packedLight, packedOverlay,
                -HALF, 0f, -FELT_HALF, -FELT_HALF, TOP, FELT_HALF, WOOD);
        box(vc, m, packedLight, packedOverlay,
                FELT_HALF, 0f, -FELT_HALF, HALF, TOP, FELT_HALF, WOOD);

        pose.popPose();
    }

    /** 桌面比它所在的方块大，不能因为主块被视锥剔除就整张消失。 */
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

    /** 画一个轴对齐长方体（6 个面）。 */
    private static void box(VertexConsumer vc, Matrix4f m, int light, int overlay,
                            float x0, float y0, float z0,
                            float x1, float y1, float z1,
                            float[] color) {
        float r = color[0];
        float g = color[1];
        float b = color[2];

        // 上 +Y
        quad(vc, m, light, overlay, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, 0, 1, 0);
        // 下 -Y
        quad(vc, m, light, overlay, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, 0, -1, 0);
        // 北 -Z
        quad(vc, m, light, overlay, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, 0, 0, -1);
        // 南 +Z
        quad(vc, m, light, overlay, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, 0, 0, 1);
        // 西 -X
        quad(vc, m, light, overlay, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, -1, 0, 0);
        // 东 +X
        quad(vc, m, light, overlay, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, 1, 0, 0);
    }

    private static void quad(VertexConsumer vc, Matrix4f m, int light, int overlay,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             float r, float g, float b,
                             float nx, float ny, float nz) {
        vertex(vc, m, ax, ay, az, r, g, b, 0f, 1f, nx, ny, nz, light, overlay);
        vertex(vc, m, bx, by, bz, r, g, b, 1f, 1f, nx, ny, nz, light, overlay);
        vertex(vc, m, cx, cy, cz, r, g, b, 1f, 0f, nx, ny, nz, light, overlay);
        vertex(vc, m, dx, dy, dz, r, g, b, 0f, 0f, nx, ny, nz, light, overlay);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m,
                               float x, float y, float z,
                               float r, float g, float b,
                               float u, float v,
                               float nx, float ny, float nz,
                               int light, int overlay) {
        vc.vertex(m, x, y, z)
                .color(r, g, b, 1.0f)
                .uv(u, v)
                .overlayCoords(overlay)
                .uv2(light)
                .normal(nx, ny, nz)
                .endVertex();
    }
}
