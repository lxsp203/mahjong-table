package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import mahjong.mc.MahjongMod;
import mahjong.mc.anim.Frame;
import mahjong.mc.anim.Motion;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableParts;
import mahjong.mc.layout.TileAtlas;
import mahjong.mc.layout.TileGeo;

import java.util.List;
import java.util.Set;

/**
 * 牌桌渲染器。
 *
 * <h2>为什么只有一张贴图</h2>
 *
 * <p>原先桌面 / 木料 / 金料是三个 {@link RenderType}、三张贴图，结果在游戏里
 * <b>全部被画成了金料那张</b>（整张桌子一片土黄）。改成一张 2048×2048 的图集，
 * 各种材质靠 UV 区域区分，全程只有一个 RenderType —— 从根上不会绑错，
 * 而且只要一次 draw call。</p>
 *
 * <h2>为什么每块只画自己那一列</h2>
 *
 * <p>MC 按区块段（16³）做视锥剔除，BER 只在所在段可见时被调用。整张 5×5 的几何
 * 全挂在主块上的话，主块那段一出视锥整张桌子就消失。所以几何按块分摊：
 * 每块只画落在自己 1×1 列里的部分，被切开的面不画。</p>
 *
 * <h2>2026-12-08：光从哪来</h2>
 *
 * <p>方块实体渲染器拿到的 {@code packedLight} 是<b>这个方块位置</b>的光照，桌体所有面
 * 都一样；原版的 AO 也只作用于方块模型，不作用于 {@code BufferSource} 里的顶点。
 * 于是"纸糊感"的第一因：顶面、侧面、底面一样亮，桌子不投影、不接地。</p>
 *
 * <p>现在补三件事：</p>
 * <ol>
 *   <li><b>逐面明暗</b>：按面法线算一盏固定方向光的 {@code ambient + diffuse}，
 *       写进顶点色（RGBA 的 RGB 是乘上去的，alpha 留给流局淡出）；</li>
 *   <li><b>逐顶点 AO</b>：几何自带的 {@code ao[]}，越贴地越暗（假接触遮蔽）；</li>
 *   <li><b>地面软阴影</b>：几何里那张 {@code SHADOW} 面，只由主块画一次，
 *       走 {@code entityTranslucent} 混合。</li>
 * </ol>
 */
public class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {

    private static final ResourceLocation ATLAS_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_atlas.png");
    private static final RenderType ATLAS_TYPE = RenderType.entityCutoutNoCull(ATLAS_TEX);
    /** C1：流局淡出用带混合的 RenderType；不淡出时仍走 cutout（更快、无排序问题）。 */
    private static final RenderType ATLAS_FADE_TYPE = RenderType.entityTranslucent(ATLAS_TEX);
    /** 地面软阴影：唯一一处透明混合。 */
    private static final RenderType ATLAS_SHADOW_TYPE = RenderType.entityTranslucent(ATLAS_TEX);

    /** 图集尺寸。 */
    private static final float ATLAS = TileAtlas.SIZE;

    /** 绒布上表面 = 布局里 y=0 的那一层。 */
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;

    // ================================================================
    // 光
    // ================================================================

    /** 固定方向光（指向光源）：左上前方。 */
    private static final float LX = -0.46f;
    private static final float LY = 0.80f;
    private static final float LZ = 0.39f;
    /** 环境项：没有任何面会低于这个亮度。 */
    private static final float AMBIENT = 0.70f;
    /** 漫反射项。 */
    private static final float DIFFUSE = 0.30f;
    /** 底面：没有反弹光，单独压暗。 */
    private static final float DOWN_LIGHT = 0.52f;

    // ================================================================
    // 裁剪用的临时缓冲（渲染线程单线程，避免每帧分配）
    // ================================================================

    private static final float[] CLIP_A = new float[8 * 6];
    private static final float[] CLIP_B = new float[8 * 6];

    // ================================================================
    // 东南西北
    // ================================================================

    private static final float WIND_R = 0.90f;
    private static final String[] WINDS = {"東", "南", "西", "北"};
    private static final float[] WIND_ANGLE = {90f, 0f, -90f, 180f};
    private static final int WIND_COLOR_TOP = 0xFFFFE3A3;
    private static final int WIND_COLOR_BOTTOM = 0xFF3FA46E;
    private static final float WIND_SCALE = 0.035f;
    private static final float WIND_TEXT_Y = 0.20f;
    private static final float WIND_GRAD_TOP = -4f;
    private static final float WIND_GRAD_BOTTOM = 4f;

    // ================================================================
    // 牌
    // ================================================================

    /** 调试开关：{@link DevWorldShot} 分四张截图时逐层关掉，用来定位问题在哪一层。 */
    static boolean DBG_NO_SHADOW;
    static boolean DBG_NO_TILES;
    static boolean DBG_NO_BODY;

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

        VertexConsumer vc = buffers.getBuffer(ATLAS_TYPE);

        // 桌体：只有一份几何，和离线预览读的是同一个 TableParts.faces()
        if (!DBG_NO_BODY) {
            for (TableParts.Face f : TableParts.faces()) {
                if (f.kind == TableParts.Kind.SHADOW) {
                    continue;                      // 阴影只由主块画，见下
                }
                drawFace(vc, m, packedLight, packedOverlay, f, 255, cx0, cx1, cz0, cz1);
            }
        }

        // 地面软阴影：25 块里只有主块画一次（否则叠 25 层，黑成一块炭）
        if (dx == 0 && dz == 0 && !DBG_NO_SHADOW) {
            drawGroundShadow(buffers, m, packedOverlay);
        }

        // ---- 东南西北：只由盖住它的那一块画 ----
        drawWinds(buffers, pose, m, cx0, cx1, cz0, cz1);

        // ---- 牌：一张牌整块由"盖住牌心"的那个方块画，跨列也不裁，避免 UV 被拉歪 ----
        // 看得到谁的手牌由服务端决定（B1.3 的 per-player 包），渲染器不再按站位猜
        // C1：流局时整桌牌一起淡出；桌面/骰子不淡。
        if (!DBG_NO_TILES) {
            drawTiles(buffers, m, packedLight, packedOverlay, be, partialTick,
                    be.drawFade(), cx0, cx1, cz0, cz1);
        }

        // ---- 骰子 ----
        drawDice(buffers, pose, packedLight, packedOverlay, be, partialTick, cx0, cx1, cz0, cz1);

        pose.popPose();
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    // ================================================================
    // 面：裁剪 + 明暗 + 顶点色
    // ================================================================

    /** 一个几何面裁到本列之后画出来。 */
    private static void drawFace(VertexConsumer vc, Matrix4f m, int light, int ov,
                                 TableParts.Face f, int alpha,
                                 float cx0, float cx1, float cz0, float cz1) {
        int n = f.n;
        if (n < 3) {
            return;
        }
        // 快速剔除：整个面都不在本列
        float minX = f.x[0];
        float maxX = f.x[0];
        float minZ = f.z[0];
        float maxZ = f.z[0];
        for (int i = 1; i < n; i++) {
            minX = Math.min(minX, f.x[i]);
            maxX = Math.max(maxX, f.x[i]);
            minZ = Math.min(minZ, f.z[i]);
            maxZ = Math.max(maxZ, f.z[i]);
        }
        if (maxX <= cx0 || minX >= cx1 || maxZ <= cz0 || minZ >= cz1) {
            return;
        }

        float[] src = CLIP_A;
        for (int i = 0; i < n; i++) {
            int o = i * 6;
            src[o] = f.x[i];
            src[o + 1] = f.y[i];
            src[o + 2] = f.z[i];
            src[o + 3] = f.u[i];
            src[o + 4] = f.v[i];
            src[o + 5] = f.ao[i];
        }
        int count = n;
        float[] dst = CLIP_B;
        count = clip(src, count, dst, 0, cx0, +1);
        if (count < 3) {
            return;
        }
        count = clip(dst, count, src, 0, cx1, -1);
        if (count < 3) {
            return;
        }
        count = clip(src, count, dst, 2, cz0, +1);
        if (count < 3) {
            return;
        }
        count = clip(dst, count, src, 2, cz1, -1);
        if (count < 3) {
            return;
        }

        int shade = Math.round(255 * faceLight(f.nx, f.ny, f.nz));
        if (count == 4) {
            // 最常见的分支：裁完还是四边形，直接喂一个 quad
            for (int i = 0; i < 4; i++) {
                polyVert(vc, m, src, i, f, light, ov, shade, alpha);
            }
            return;
        }
        // 裁出 3 / 5 / 6 个顶点时按三角形扇拆。
        // ⚠️ 每个三角形必须补第 4 个顶点：entityCutoutNoCull 的顶点模式是 **QUADS**，
        // 顶点流按 4 个一组解释。只喂 3 个顶点，后面的顶点就会错位、把整张桌子撕成三角碎片。
        for (int i = 1; i + 1 < count; i++) {
            polyVert(vc, m, src, 0, f, light, ov, shade, alpha);
            polyVert(vc, m, src, i, f, light, ov, shade, alpha);
            polyVert(vc, m, src, i + 1, f, light, ov, shade, alpha);
            polyVert(vc, m, src, i + 1, f, light, ov, shade, alpha);
        }
    }

    private static void polyVert(VertexConsumer vc, Matrix4f m, float[] buf, int i,
                                 TableParts.Face f, int light, int ov, int shade, int alpha) {
        int o = i * 6;
        int c = Math.max(0, Math.min(255, Math.round(shade * buf[o + 5])));
        vc.vertex(m, buf[o], buf[o + 1], buf[o + 2])
                .color(c, c, c, alpha)
                .uv(buf[o + 3], buf[o + 4])
                .overlayCoords(ov)
                .uv2(light)
                .normal(f.nx, f.ny, f.nz)
                .endVertex();
    }

    /**
     * Sutherland–Hodgman：把凸多边形裁到半空间 {@code sign * (coord - value) >= 0}。
     *
     * @param axis 0 = x、2 = z
     * @param sign +1 = 保留不小于 value 的一侧
     */
    private static int clip(float[] in, int n, float[] out, int axis, float value, int sign) {
        int m = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float di = (in[i * 6 + axis] - value) * sign;
            float dj = (in[j * 6 + axis] - value) * sign;
            boolean ini = di >= 0;
            boolean inj = dj >= 0;
            if (ini) {
                copy(in, i, out, m++);
            }
            if (ini != inj && m < 8) {
                float t = di / (di - dj);
                int o = m * 6;
                for (int k = 0; k < 6; k++) {
                    out[o + k] = in[i * 6 + k] + (in[j * 6 + k] - in[i * 6 + k]) * t;
                }
                m++;
            }
            if (m >= 8) {
                return m;
            }
        }
        return m;
    }

    private static void copy(float[] src, int i, float[] dst, int j) {
        int a = i * 6;
        int b = j * 6;
        dst[b] = src[a];
        dst[b + 1] = src[a + 1];
        dst[b + 2] = src[a + 2];
        dst[b + 3] = src[a + 3];
        dst[b + 4] = src[a + 4];
        dst[b + 5] = src[a + 5];
    }

    /** 一块面的亮度：环境 + 方向光。底面单独压暗（没有反弹光）。 */
    private static float faceLight(float nx, float ny, float nz) {
        if (ny < -0.5f) {
            return DOWN_LIGHT;
        }
        float d = nx * LX + ny * LY + nz * LZ;
        return AMBIENT + DIFFUSE * Math.max(0f, d);
    }

    /**
     * 地面阴影：几何里那张 SHADOW 面，UV 换成图集的阴影区。
     *
     * <p>贴图是"黑色 + alpha 渐变"，顶点色给白色，所以混合出来只是压暗地面。
     * 用 {@code entityTranslucent}：它在不透明几何之后画，不会和桌体抢深度。</p>
     */
    private static void drawGroundShadow(MultiBufferSource buffers, Matrix4f m, int ov) {
        for (TableParts.Face f : TableParts.faces()) {
            if (f.kind != TableParts.Kind.SHADOW) {
                continue;
            }
            VertexConsumer vc = buffers.getBuffer(ATLAS_SHADOW_TYPE);
            for (int i = 0; i < f.n; i++) {
                float u = (TileAtlas.SHADOW_X + f.u[i] * TileAtlas.SHADOW_SIZE) / ATLAS;
                float v = (TileAtlas.SHADOW_Y + f.v[i] * TileAtlas.SHADOW_SIZE) / ATLAS;
                vc.vertex(m, f.x[i], f.y[i], f.z[i])
                        .color(255, 255, 255, 255)
                        .uv(u, v)
                        .overlayCoords(ov)
                        .uv2(0xF000F0)
                        .normal(f.nx, f.ny, f.nz)
                        .endVertex();
            }
        }
    }

    // ================================================================
    // 牌
    // ================================================================

    /** 一个 UV 矩形（v0 = 贴图顶部）。 */
    private record Uv(float u0, float v0, float u1, float v1) {
    }

    private static void drawTiles(MultiBufferSource buffers, Matrix4f m, int light, int ov,
                                  TableBlockEntity be, float partialTick, float fade,
                                  float cx0, float cx1, float cz0, float cz1) {
        if (fade <= 0.005f) {
            return;                                  // C1：流局淡出完成，牌全没了
        }
        List<PlacedTile> tiles = be.tilesFor();
        if (tiles.isEmpty()) {
            return;
        }
        int alpha = Math.max(0, Math.min(255, Math.round(255f * fade)));
        RenderType type = alpha >= 255 ? ATLAS_TYPE : ATLAS_FADE_TYPE;
        float ticks = be.dealTicks(partialTick);
        boolean dealing = ticks < DealPlan.TOTAL_TICKS;
        // 发牌期间不接局中动画：那一段由 drawFlights 负责，两套动画叠在一起会重影
        Frame frame = dealing ? Frame.empty(0) : be.frame();
        Set<PlacedTile> hidden = frame.hidden();
        VertexConsumer vc = buffers.getBuffer(type);
        for (PlacedTile t : tiles) {
            if (dealing && t.zone() == PlacedTile.Zone.HAND) {
                continue;
            }
            if (!hidden.isEmpty() && hidden.contains(t)) {
                continue;
            }
            if (t.cx() < cx0 || t.cx() >= cx1 || t.cz() < cz0 || t.cz() >= cz1) {
                continue;
            }
            tileBox(vc, m, light, ov, t, alpha);
        }
        if (dealing) {
            drawFlights(vc, m, light, ov, be, ticks, alpha, cx0, cx1, cz0, cz1);
            return;
        }
        for (PlacedTile t : frame.pending()) {
            if (t.cx() < cx0 || t.cx() >= cx1 || t.cz() < cz0 || t.cz() >= cz1) {
                continue;
            }
            tileBox(vc, m, light, ov, t, alpha);
        }
        drawMotions(vc, m, light, ov, frame, alpha, cx0, cx1, cz0, cz1);
        drawPushes(vc, m, light, ov, frame, alpha, cx0, cx1, cz0, cz1);
    }

    private static void drawPushes(VertexConsumer vc, Matrix4f m, int light, int ov, Frame frame,
                                   int alpha, float cx0, float cx1, float cz0, float cz1) {
        long now = frame.ms();
        for (mahjong.mc.anim.PushMotion p : frame.pushes()) {
            if (!p.started(now)) {
                continue;
            }
            PlacedTile t = p.at(now);
            if (t.cx() < cx0 || t.cx() >= cx1 || t.cz() < cz0 || t.cz() >= cz1) {
                continue;
            }
            tileBox(vc, m, light, ov, t, alpha);
        }
    }

    private static void drawMotions(VertexConsumer vc, Matrix4f m, int light, int ov, Frame frame,
                                    int alpha, float cx0, float cx1, float cz0, float cz1) {
        long now = frame.ms();
        for (Motion mo : frame.motions()) {
            double px = mo.x(now);
            double py = mo.y(now);
            double pz = mo.z(now);
            if (px < cx0 || px >= cx1 || pz < cz0 || pz >= cz1) {
                continue;
            }
            PlacedTile flying = new PlacedTile(mo.kind(), px, py, pz,
                    mo.w(), mo.h(), mo.d(), mo.face(), PlacedTile.Zone.HAND, 0);
            tileBox(vc, m, light, ov, flying, alpha);
        }
    }

    private static void drawFlights(VertexConsumer vc, Matrix4f m, int light, int ov,
                                    TableBlockEntity be, float ticks, int alpha,
                                    float cx0, float cx1, float cz0, float cz1) {
        List<DealPlan.Flight> list = be.dealFlights();
        for (int i = 0; i < list.size(); i++) {
            float local = (ticks - i) / (float) DealPlan.FLIGHT_TICKS;
            if (local <= 0f) {
                continue;
            }
            local = Math.min(1f, local);
            float e = local * local * (3f - 2f * local);

            DealPlan.Flight f = list.get(i);
            double px = f.sx() + (f.tx() - f.sx()) * e;
            double pz = f.sz() + (f.tz() - f.sz()) * e;
            double py = f.sy() + (f.ty() - f.sy()) * e + 0.18 * Math.sin(Math.PI * e);

            if (px < cx0 || px >= cx1 || pz < cz0 || pz >= cz1) {
                continue;
            }
            PlacedTile flying = new PlacedTile(f.kind(), px, py, pz,
                    TableGeom.TILE_W, TableGeom.TILE_H, TableGeom.TILE_T,
                    f.face(), PlacedTile.Zone.HAND, 0);
            tileBox(vc, m, light, ov, flying, alpha);
        }
    }

    // ================================================================
    // ================================================================
    // 一张牌
    // ================================================================

    /** 槽位 → UV 矩形，类加载时算一次。 */
    private static final Uv[] SLOT_UV = new Uv[TileAtlas.SIDE_SLOT + 1];

    static {
        for (int i = 0; i < SLOT_UV.length; i++) {
            int[] r = TileAtlas.rect(i);
            SLOT_UV[i] = new Uv(r[0] / ATLAS, r[1] / ATLAS, r[2] / ATLAS, r[3] / ATLAS);
        }
    }

    /**
     * 一张牌。几何在 {@link TileGeo} 里（纯 Java，和离线渲染共用同一份）：
     * 盒体 6 个面 + 牌面那一侧 4 条 6 mm 倒角。
     */
    private static void tileBox(VertexConsumer vc, Matrix4f m, int light, int ov, PlacedTile t,
                                int alpha) {
        SINK.vc = vc;
        SINK.m = m;
        SINK.light = light;
        SINK.ov = ov;
        SINK.alpha = alpha;
        TileGeo.emit(t, FELT_Y, SINK);
    }

    /** 把 {@link TileGeo} 的面直接写进顶点流（复用同一个实例，避免每帧分配）。 */
    private static final class TileSink implements TileGeo.Sink {
        VertexConsumer vc;
        Matrix4f m;
        int light;
        int ov;
        int alpha;

        @Override
        public void quad(int slot,
                         float x0, float y0, float z0,
                         float x1, float y1, float z1,
                         float x2, float y2, float z2,
                         float x3, float y3, float z3,
                         float nx, float ny, float nz) {
            Uv uv = SLOT_UV[slot];
            int shade = Math.max(0, Math.min(255, Math.round(faceLight(nx, ny, nz) * 255)));
            vert(vc, m, x0, y0, z0, uv.u0, uv.v1, nx, ny, nz, light, ov, shade, alpha);
            vert(vc, m, x1, y1, z1, uv.u1, uv.v1, nx, ny, nz, light, ov, shade, alpha);
            vert(vc, m, x2, y2, z2, uv.u1, uv.v0, nx, ny, nz, light, ov, shade, alpha);
            vert(vc, m, x3, y3, z3, uv.u0, uv.v0, nx, ny, nz, light, ov, shade, alpha);
        }
    }

    private static final TileSink SINK = new TileSink();

    private static void vert(VertexConsumer vc, Matrix4f m,
                             float x, float y, float z, float u, float v,
                             float nx, float ny, float nz, int light, int ov, int shade,
                             int alpha) {
        vc.vertex(m, x, y, z)
                .color(shade, shade, shade, alpha)
                .uv(u, v)
                .overlayCoords(ov)
                .uv2(light)
                .normal(nx, ny, nz)
                .endVertex();
    }
    // 骰子
    // ================================================================

    private static void drawDice(MultiBufferSource buffers, PoseStack pose, int light, int ov,
                                 TableBlockEntity be, float partialTick,
                                 float cx0, float cx1, float cz0, float cz1) {
        float t = be.rollProgress(partialTick);
        if (inside(-0.11f, 0.0f, cx0, cx1, cz0, cz1)) {
            drawDie(buffers, pose, light, ov, be.dieA(), -0.11f, 0.0f, t);
        }
        if (inside(0.11f, 0.0f, cx0, cx1, cz0, cz1)) {
            drawDie(buffers, pose, light, ov, be.dieB(), 0.11f, 0.0f, t);
        }
    }

    private static boolean inside(float x, float z, float cx0, float cx1, float cz0, float cz1) {
        return x >= cx0 && x < cx1 && z >= cz0 && z < cz1;
    }

    private static void drawDie(MultiBufferSource buffers, PoseStack pose, int light, int ov,
                                int value, float x, float z, float t) {
        // M3：真骰子约 2.5 cm，牌高 16.9 cm，比例约 1:6。0.058 → 0.116 格。
        float h = 0.058f;
        float ease = (1f - t) * (1f - t);
        float rx = settleX(value) + 720f * ease;
        float rz = settleZ(value) + 360f * ease;
        float hop = Math.abs((float) Math.sin(t * Math.PI * 3)) * (1f - t) * 0.10f;

        pose.pushPose();
        pose.translate(x, TableGeom.TABLE_TOP_Y + h + hop, z);
        pose.mulPose(Axis.XP.rotationDegrees(rx));
        pose.mulPose(Axis.ZP.rotationDegrees(rz));
        VertexConsumer vc = buffers.getBuffer(ATLAS_TYPE);
        cube(vc, pose.last().pose(), light, ov, h);
        pose.popPose();
    }

    /** 骰子面标签：+Y=1、−Y=6、−Z=2、+Z=5、+X=3、−X=4。 */
    private static void cube(VertexConsumer vc, Matrix4f m, int light, int ov, float h) {
        diceFace(vc, m, light, ov, 1, 0, 1, 0,
                -h, h, h, h, h, h, h, h, -h, -h, h, -h);
        diceFace(vc, m, light, ov, 6, 0, -1, 0,
                -h, -h, -h, h, -h, -h, h, -h, h, -h, -h, h);
        diceFace(vc, m, light, ov, 3, 1, 0, 0,
                h, -h, h, h, -h, -h, h, h, -h, h, h, h);
        diceFace(vc, m, light, ov, 4, -1, 0, 0,
                -h, -h, -h, -h, -h, h, -h, h, h, -h, h, -h);
        diceFace(vc, m, light, ov, 5, 0, 0, 1,
                -h, -h, h, h, -h, h, h, h, h, -h, h, h);
        diceFace(vc, m, light, ov, 2, 0, 0, -1,
                h, -h, -h, -h, -h, -h, -h, h, -h, h, h, -h);
    }

    private static void diceFace(VertexConsumer vc, Matrix4f m, int light, int ov, int value,
                                 float nx, float ny, float nz,
                                 float ax, float ay, float az,
                                 float bx, float by, float bz,
                                 float cx, float cy, float cz,
                                 float dx, float dy, float dz) {
        int[] r = TileAtlas.diceRect(value);
        int shade = Math.max(0, Math.min(255, Math.round(faceLight(nx, ny, nz) * 255)));
        Uv uv = new Uv(r[0] / ATLAS, r[1] / ATLAS, r[2] / ATLAS, r[3] / ATLAS);
        vert(vc, m, ax, ay, az, uv.u0, uv.v1, nx, ny, nz, light, ov, shade);
        vert(vc, m, bx, by, bz, uv.u1, uv.v1, nx, ny, nz, light, ov, shade);
        vert(vc, m, cx, cy, cz, uv.u1, uv.v0, nx, ny, nz, light, ov, shade);
        vert(vc, m, dx, dy, dz, uv.u0, uv.v0, nx, ny, nz, light, ov, shade);
    }

    private static void vert(VertexConsumer vc, Matrix4f m,
                             float x, float y, float z, float u, float v,
                             float nx, float ny, float nz, int light, int ov, int shade) {
        vc.vertex(m, x, y, z)
                .color(shade, shade, shade, 255)
                .uv(u, v)
                .overlayCoords(ov)
                .uv2(light)
                .normal(nx, ny, nz)
                .endVertex();
    }

    /** 把某个点数转到朝上需要的 X 轴角度。 */
    private static float settleX(int value) {
        return switch (value) {
            case 2 -> 90f;
            case 5 -> -90f;
            case 6 -> 180f;
            default -> 0f;
        };
    }

    /** 把某个点数转到朝上需要的 Z 轴角度。 */
    private static float settleZ(int value) {
        return switch (value) {
            case 3 -> 90f;
            case 4 -> -90f;
            default -> 0f;
        };
    }

    // ================================================================
    // 东南西北
    // ================================================================

    private static void drawWinds(MultiBufferSource buffers, PoseStack pose, Matrix4f m,
                                  float cx0, float cx1, float cz0, float cz1) {
        Font font = Minecraft.getInstance().font;

        for (int seat = 0; seat < 4; seat++) {
            float cx;
            float cz;
            switch (seat) {
                case 0 -> {
                    cx = WIND_R;
                    cz = 0f;
                }
                case 1 -> {
                    cx = 0f;
                    cz = WIND_R;
                }
                case 2 -> {
                    cx = -WIND_R;
                    cz = 0f;
                }
                default -> {
                    cx = 0f;
                    cz = -WIND_R;
                }
            }

            if (cx + 0.3f <= cx0 || cx - 0.3f >= cx1
                    || cz + 0.3f <= cz0 || cz - 0.3f >= cz1) {
                continue;
            }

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
}
