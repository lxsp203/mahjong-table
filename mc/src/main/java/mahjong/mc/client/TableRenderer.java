package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableParts;

/**
 * 牌桌渲染器。
 *
 * <h2>为什么是"每块画自己那一列"</h2>
 *
 * <p>Minecraft 是按<b>区块段</b>（16×16×16）做视锥剔除的：一个 BlockEntityRenderer
 * 只会在<b>它所在区块段可见</b>时被调用。如果整张 5×5 桌子的几何全挂在主块上，
 * 那么主块所在的段一出视锥，<b>整张桌子就会瞬间消失</b>。</p>
 *
 * <p>所以这里把几何按块分摊：每块只画落在自己那一列 1×1 范围内的部分，
 * 而且被切开的那一面不画（那是块与块之间的剖切面，不是真实表面）。
 * 这样无论从哪个角度看，视野里的块各自画自己那一份，桌子永远完整。</p>
 *
 * <h2>结构（自下而上）</h2>
 * <pre>
 *   桌腿   0.00 → 0.50   四根，内缩
 *   裙板   0.50 → 0.58   比台面内缩，压出阴影线
 *   台面   0.58 → 0.66   5.0 × 5.0，顶面用 table_top 贴图
 *   凸边   0.66 → 0.69   内沿 BAND_OUT，比绒布高 3cm
 * </pre>
 */
public class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {

    private static final ResourceLocation TOP_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_top.png");
    private static final ResourceLocation WOOD_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_wood.png");
    private static final ResourceLocation GOLD_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_gold.png");

    private static final RenderType TOP_TYPE = RenderType.entityCutoutNoCull(TOP_TEX);
    private static final RenderType WOOD_TYPE = RenderType.entityCutoutNoCull(WOOD_TEX);
    private static final RenderType GOLD_TYPE = RenderType.entityCutoutNoCull(GOLD_TEX);

    private static final float HALF = (float) TableGeom.TABLE_HALF;
    /** 绒布上表面 = 布局里 y=0 的那一层。 */
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;

    /** 方位字离桌心的半径，和桌面贴图的分区用同一条常量。 */
    private static final float WIND_R = (float) (TableGeom.WALL_IN * 0.70);

    /** 四家的字。用游戏字体画，不做贴图。 */
    private static final String[] WINDS = {"東", "南", "西", "北"};
    /** 每个座位对应的 Y 轴旋转，让字正对自己那一侧。 */
    private static final float[] WIND_ANGLE = {90f, 0f, -90f, 180f};
    private static final int WIND_COLOR_TOP = 0xFFFFE3A3;
    private static final int WIND_COLOR_BOTTOM = 0xFF3FA46E;
    /** 字体缩放：MC 字形高 8 px，乘 0.035 约 0.28 格。 */
    private static final float WIND_SCALE = 0.035f;
    /** 字心离绒布的高度。 */
    private static final float WIND_TEXT_Y = 0.20f;
    /** 渐变在字体局部坐标里的上下沿（drawInBatch 的 y 传 -4，字形高 8）。 */
    private static final float WIND_GRAD_TOP = -4f;
    private static final float WIND_GRAD_BOTTOM = 4f;

    private static final float EPS = 1e-5f;

    public TableRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TableBlockEntity be, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BlockPos master = be.masterPos();
        int dx = be.getBlockPos().getX() - master.getX();
        int dz = be.getBlockPos().getZ() - master.getZ();

        pose.pushPose();
        // 渲染原点是本块的角，移到桌子中心
        pose.translate(2.5 - dx, 0.0, 2.5 - dz);
        Matrix4f m = pose.last().pose();

        // 本块负责的那一列（以桌心为原点）
        float cx0 = dx - 2.5f;
        float cx1 = cx0 + 1.0f;
        float cz0 = dz - 2.5f;
        float cz1 = cz0 + 1.0f;

        VertexConsumer wood = buffers.getBuffer(WOOD_TYPE);
        VertexConsumer top = buffers.getBuffer(TOP_TYPE);
        VertexConsumer gold = buffers.getBuffer(GOLD_TYPE);

        // 几何只有一份：和离线预览读的是同一个 TableParts.all()
        for (TableParts.Part p : TableParts.all()) {
            boolean texturedTop = p.kind() == TableParts.Kind.TOP;
            VertexConsumer body = switch (p.kind()) {
                case WOOD, TOP -> wood;
                case GOLD -> gold;
            };
            box(body, texturedTop ? top : null, m, packedLight, packedOverlay,
                    p.x0(), p.y0(), p.z0(), p.x1(), p.y1(), p.z1(),
                    texturedTop, cx0, cx1, cz0, cz1);
        }

        // ---- 东南西北：只由盖住它的那一块画 ----
        drawWinds(buffers, pose, m, cx0, cx1, cz0, cz1);

        pose.popPose();
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    // ================================================================
    // 东南西北
    // ================================================================

    /**
     * 画四家的方位：一块<b>立起来的字牌</b>，字是纵向渐变色。
     *
     * <p><b>不用贴图、也不用着色器</b>：字直接调游戏的 {@link Font} 画，
     * 渐变由 {@link GradientFont} 在每个顶点上按局部 y 插值实现。</p>
     *
     * <p>好处：零资产、跟着游戏字体设置走、以后能按庄家换色、能做中英文。</p>
     *
     * <p>每块只画落在自己这一列里的方位，保证和桌子其它部分一起出现、一起消失。</p>
     */
    private static void drawWinds(MultiBufferSource buffers, PoseStack pose, Matrix4f m,
                                  float cx0, float cx1, float cz0, float cz1) {
        Font font = Minecraft.getInstance().font;

        for (int seat = 0; seat < 4; seat++) {
            float cx;
            float cz;
            float rtx;
            float rtz;
            float nx;
            float nz;
            // 座位 = 世界方位：0 東(+X) 1 南(+Z) 2 西(−X) 3 北(−Z)
            switch (seat) {
                case 0:
                    cx = WIND_R;
                    cz = 0f;
                    rtx = 0f;
                    rtz = -1f;
                    nx = 1f;
                    nz = 0f;
                    break;
                case 1:
                    cx = 0f;
                    cz = WIND_R;
                    rtx = 1f;
                    rtz = 0f;
                    nx = 0f;
                    nz = 1f;
                    break;
                case 2:
                    cx = -WIND_R;
                    cz = 0f;
                    rtx = 0f;
                    rtz = 1f;
                    nx = -1f;
                    nz = 0f;
                    break;
                default:
                    cx = 0f;
                    cz = -WIND_R;
                    rtx = -1f;
                    rtz = 0f;
                    nx = 0f;
                    nz = -1f;
                    break;
            }

            if (cx + WIND_SCALE * 12f <= cx0 || cx - WIND_SCALE * 12f >= cx1
                    || cz + WIND_SCALE * 12f <= cz0 || cz - WIND_SCALE * 12f >= cz1) {
                continue;
            }

            // 字：游戏字体 + 纵向渐变，不用贴图也不用 shader
            String text = WINDS[seat];
            float w = font.width(text);
            pose.pushPose();
            pose.translate(cx, FELT_Y + WIND_TEXT_Y, cz);
            pose.mulPose(Axis.YP.rotationDegrees(WIND_ANGLE[seat]));
            pose.scale(WIND_SCALE, -WIND_SCALE, WIND_SCALE);
            GradientFont.draw(font, text, -w / 2f, -4f, pose.last().pose(), buffers,
                    WIND_GRAD_TOP, WIND_GRAD_BOTTOM, WIND_COLOR_TOP, WIND_COLOR_BOTTOM);
            pose.popPose();
        }
    }


    // ================================================================
    // 几何
    // ================================================================

    /**
     * 轴对齐长方体，<b>裁剪到本列</b>。
     *
     * <p>被切开的那四个侧面不画 —— 它们是块与块之间的剖切面，画了会看到内部。</p>
     */
    private static void box(VertexConsumer wood, VertexConsumer topTex,
                            Matrix4f m, int light, int ov,
                            float x0, float y0, float z0,
                            float x1, float y1, float z1,
                            boolean texturedTop,
                            float cx0, float cx1, float cz0, float cz1) {
        float ax0 = Math.max(x0, cx0);
        float ax1 = Math.min(x1, cx1);
        float az0 = Math.max(z0, cz0);
        float az1 = Math.min(z1, cz1);
        if (ax0 >= ax1 || az0 >= az1) {
            return;
        }

        // 面在世界里的两个边长，用来铺 UV（1 个贴图块 = 1 格）
        float ex = ax1 - ax0;
        float ez = az1 - az0;
        float ey = y1 - y0;

        // 上 +Y
        if (texturedTop && topTex != null) {
            topFace(topTex, m, light, ov, ax0, y0, az0, ax1, y1, az1);
        } else {
            quad(wood, m, light, ov,
                    ax0, y1, az1, ax1, y1, az1, ax1, y1, az0, ax0, y1, az0,
                    ex, ez, 0, 1, 0);
        }
        // 下 -Y
        quad(wood, m, light, ov,
                ax0, y0, az0, ax1, y0, az0, ax1, y0, az1, ax0, y0, az1,
                ex, ez, 0, -1, 0);

        // 北 -Z：只有原始表面就在这一侧时才画
        if (z0 >= cz0 - EPS) {
            quad(wood, m, light, ov,
                    ax1, y0, az0, ax0, y0, az0, ax0, y1, az0, ax1, y1, az0,
                    ex, ey, 0, 0, -1);
        }
        // 南 +Z
        if (z1 <= cz1 + EPS) {
            quad(wood, m, light, ov,
                    ax0, y0, az1, ax1, y0, az1, ax1, y1, az1, ax0, y1, az1,
                    ex, ey, 0, 0, 1);
        }
        // 西 -X
        if (x0 >= cx0 - EPS) {
            quad(wood, m, light, ov,
                    ax0, y0, az0, ax0, y0, az1, ax0, y1, az1, ax0, y1, az0,
                    ez, ey, -1, 0, 0);
        }
        // 东 +X
        if (x1 <= cx1 + EPS) {
            quad(wood, m, light, ov,
                    ax1, y0, az1, ax1, y0, az0, ax1, y1, az0, ax1, y1, az1,
                    ez, ey, 1, 0, 0);
        }
    }

    /** 顶面：整张桌面图按世界坐标铺，所以 UV 由位置反算。 */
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

    /**
     * 一个四边形面。
     *
     * <p>UV 按<b>世界尺寸</b>铺（{@code uMax}/{@code vMax} 是这个面在世界里的宽高），
     * 一个贴图块 = 1 格。不能固定 0..1 —— 那样 0.14 格高的桌腿侧面会把整张贴图压成一条，
     * 5 格长的裙板会把贴图拉宽 5 倍，而且贴图顶部那行高光会每格重复一道。</p>
     */
    private static void quad(VertexConsumer vc, Matrix4f m, int light, int ov,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             float uMax, float vMax,
                             float nx, float ny, float nz) {
        vertex(vc, m, ax, ay, az, 0f, vMax, nx, ny, nz, light, ov);
        vertex(vc, m, bx, by, bz, uMax, vMax, nx, ny, nz, light, ov);
        vertex(vc, m, cx, cy, cz, uMax, 0f, nx, ny, nz, light, ov);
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
