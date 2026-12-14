package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;

import mahjong.mc.anim.Frame;
import mahjong.mc.anim.HandPose;
import mahjong.mc.anim.ArmRig;
import mahjong.mc.anim.Motion;
import mahjong.mc.anim.TilePose;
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
 * <p>桌体与牌各使用所选皮肤的同布局图集，风位嵌在桌布上。阴影独立提交。</p>
 *
 * <h2>为什么每块只画自己那一列</h2>
 *
 * <p>MC 按区块段（16³）做视锥剔除，BER 只在所在段可见时被调用。整桌的几何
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

    private static final boolean ENGRAVED = !"off".equalsIgnoreCase(System.getProperty("mahjong.engraving"));
    private static final PlacedTile[] DEALERS = {TileGeo.dealer(0), TileGeo.dealer(1),
            TileGeo.dealer(2), TileGeo.dealer(3)};
    // 各列桌布没有固定的绘制顺序。接触阴影独立缓存，等整桌不透明几何画完再混合。
    private static final RenderType CONTACT_TYPE = RenderType.entityShadow(TableSkins.Finish.JADE.atlas);
    private static final MultiBufferSource.BufferSource SHADOWS =
            MultiBufferSource.immediate(new BufferBuilder(4096));

    static void finishContacts() {
        SHADOWS.endBatch(CONTACT_TYPE);
    }

    /** 地面软阴影。 */
    private static final RenderType ATLAS_SHADOW_TYPE = TableSkins.Finish.JADE.fade;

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
    // 牌
    // ================================================================

    /** 调试开关：{@link DevWorldShot} 分四张截图时逐层关掉，用来定位问题在哪一层。 */
    static boolean DBG_NO_SHADOW;
    static boolean DBG_NO_TILES;
    private static final boolean CONTACT = !"off".equalsIgnoreCase(System.getProperty("mahjong.shadows"));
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
        var size = be.size();
        pose.translate(size.half - dx, size.lift, size.half - dz);
        pose.scale(size.scale, size.scale, size.scale);
        Matrix4f m = pose.last().pose();
        // 牌面有额外的局部旋转，已在 TileSink 中处理。这里把世界法线转入观察空间。
        SINK.normal = pose.last().normal();

        // 本块负责的那一列（以桌心为原点）
        float cx0 = (dx - size.half) / size.scale;
        float cx1 = (dx + 1 - size.half) / size.scale;
        float cz0 = (dz - size.half) / size.scale;
        float cz1 = (dz + 1 - size.half) / size.scale;

        var style = TableSkins.styleAt(master);
        var finish = TableSkins.tableFor(style);
        RenderType wood = finish.solid;
        var body = TableParts.faces(size);

        // 桌体：只有一份几何，和离线预览读的是同一个 TableParts.faces()
        if (!DBG_NO_BODY) {
            VertexConsumer vc = buffers.getBuffer(wood);
            for (var f : body) {
                if (f.kind != TableParts.Kind.SHADOW && !surface(f))
                    drawFace(vc, m, packedLight, packedOverlay, f, 255, cx0, cx1, cz0, cz1);
            }
            vc = buffers.getBuffer(finish.surface);
            for (var f : body) {
                if (f.kind != TableParts.Kind.SHADOW && surface(f))
                    drawFace(vc, m, packedLight, packedOverlay, f, 255, cx0, cx1, cz0, cz1);
            }
        }

        // 地面软阴影：整桌仅主块画一次
        if (dx == 0 && dz == 0 && !DBG_NO_SHADOW) {
            drawGroundShadow(buffers, m, packedOverlay, body);
        }

        var view = TableBlockEntity.view(master);
        if (!DBG_NO_TILES && view != null && view.handNumber() > 0) {
            PlacedTile marker = DEALERS[view.dealer().index()];
            if (marker.cx() >= cx0 && marker.cx() < cx1 && marker.cz() >= cz0 && marker.cz() < cz1) {
                SINK.vc = buffers.getBuffer(wood);
                SINK.m = m;
                SINK.light = packedLight;
                SINK.ov = packedOverlay;
                SINK.alpha = 255;
                TileGeo.emitDealer(marker, FELT_Y, SINK);
                if (CONTACT && !DBG_NO_SHADOW) {
                    contact(SHADOWS, m, packedOverlay, marker.cx(), marker.cz(), 0, .154, .94);
                }
            }
        }

        // ---- 牌：一张牌整块由"盖住牌心"的那个方块画，跨列也不裁，避免 UV 被拉歪 ----
        // 看得到谁的手牌由服务端决定（B1.3 的 per-player 包），渲染器不再按站位猜
        // C1：流局时整桌牌一起淡出；桌面/骰子不淡。
        if (!DBG_NO_TILES) {
            drawTiles(buffers, m, packedLight, packedOverlay, be, partialTick,
                    be.drawFade(), TableSkins.tilesFor(style), cx0, cx1, cz0, cz1);
            if (CONTACT && !DBG_NO_SHADOW && dx == 2 && dz == 2 && be.drawFade() > .005f
                    && be.dealTicks(partialTick) >= DealPlan.TOTAL_TICKS) {
                contacts(SHADOWS, m, packedOverlay, be, master);
            }
        }

        // ---- 骰子 ----
        drawDice(buffers, wood, pose, packedLight, packedOverlay, be, partialTick, cx0, cx1, cz0, cz1);

        pose.popPose();
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    // ================================================================
    // 面：裁剪 + 明暗 + 顶点色
    // ================================================================

    // 桌布和木框的上平面共用一张连续 2048² 纹样，斜边、金属和侧面仍取材质图集。
    private static boolean surface(TableParts.Face f) {
        return f.uv == TableParts.Uv.FELT || (f.uv == TableParts.Uv.TOP && f.y[0] > .88f);
    }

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
        // 内部分界上的立面只归右侧列，最外圈必须保留 ±2.5 处的整块桌边。
        if (maxX < cx0 || minX > cx1 || maxZ < cz0 || minZ > cz1
                || (minX == cx1 && cx1 < TableGeom.TABLE_HALF)
                || (minZ == cz1 && cz1 < TableGeom.TABLE_HALF)) {
            return;
        }

        float[] src = CLIP_A;
        for (int i = 0; i < n; i++) {
            int o = i * 6;
            src[o] = f.x[i];
            src[o + 1] = f.y[i];
            src[o + 2] = f.z[i];
            src[o + 3] = surface(f) ? .5f + f.x[i] / (float) TableGeom.TABLE_SIZE : f.u[i];
            src[o + 4] = surface(f) ? .5f + f.z[i] / (float) TableGeom.TABLE_SIZE : f.v[i];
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
                .normal(SINK.normal, f.nx, f.ny, f.nz)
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
    private static void drawGroundShadow(MultiBufferSource buffers, Matrix4f m, int ov, List<TableParts.Face> body) {
        for (TableParts.Face f : body) {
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
                        .normal(SINK.normal, f.nx, f.ny, f.nz)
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
                                  TableBlockEntity be, float partialTick, float fade, TableSkins.Finish tilesFinish,
                                  float cx0, float cx1, float cz0, float cz1) {
        if (fade <= 0.005f) {
            return;                                  // C1：流局淡出完成，牌全没了
        }
        List<PlacedTile> tiles = be.tilesFor();
        if (tiles.isEmpty()) {
            return;
        }
        int alpha = Math.max(0, Math.min(255, Math.round(255f * fade)));
        RenderType type = alpha >= 255 ? tilesFinish.solid : tilesFinish.fade;
        float ticks = be.dealTicks(partialTick);
        boolean dealing = ticks < DealPlan.TOTAL_TICKS;
        // 发牌期间不接局中动画：那一段由 drawFlights 负责，两套动画叠在一起会重影
        BlockPos master = be.masterPos();
        Frame frame = dealing ? Frame.empty(0) : ArmRenderer.frame(be, master);
        Set<PlacedTile> hidden = frame.hidden();
        HandPicker picker = !dealing && alpha == 255 && Minecraft.getInstance().screen instanceof TableInputScreen input
                ? input.picker : null;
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
            double amount = ArmRenderer.hover(master, t);
            if (picker != null && t.zone() == PlacedTile.Zone.HAND && t.revealed()) {
                picker.rendered(master, t, m, amount);
            }
            if (amount > 0) {
                SINK.gain = 1f + .10f * (float) amount;
                rigid(vc, m, light, ov, t.kind(), HandPose.raised(t, amount), alpha, cx0, cx1, cz0, cz1);
                SINK.gain = 1f;
            } else {
                tileBox(vc, m, light, ov, t, alpha);
            }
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

    /** 由中心块统一提交，阴影不会在每个子块重复叠加。复用桌子图集的软阴影。 */
    private static void contacts(MultiBufferSource buffers, Matrix4f m, int ov, TableBlockEntity be, BlockPos master) {
        Frame frame = ArmRenderer.frame(be, master);
        float opacity = be.drawFade();
        for (Motion motion : frame.motions()) {
            TilePose p = motion.at(frame.ms());
            contact(buffers, m, ov, p.x(), p.z(), p.y(), .115, opacity);
        }
        for (var push : frame.pushes()) {
            if (!push.started(frame.ms())) continue;
            TilePose p = push.at(frame.ms());
            contact(buffers, m, ov, p.x(), p.z(), p.y(), .115, opacity);
        }
        // 只给落桌的底层投影。运动牌、待推倒牌的静态目标已在 hidden 中。
        for (PlacedTile t : be.tilesFor()) {
            if (t.cy() - t.sy() * .5 > .034 || frame.hidden().contains(t)) continue;
            double amount = ArmRenderer.hover(master, t);
            double radius = t.face().isHorizontal() ? .109 : .134;
            contact(buffers, m, ov, t.cx(), t.cz(), amount * HandPose.RAISE,
                    radius, opacity * (.51 + .32 * amount));
        }
        for (Motion mtn : frame.slides()) {
            TilePose p = mtn.at(frame.ms());
            contact(buffers, m, ov, p.x(), p.z(), p.y(), .108, opacity * .68);
        }
        for (PlacedTile t : frame.pending()) {
            contact(buffers, m, ov, t.cx(), t.cz(), 0, .109, opacity * .51);
        }
        for (ArmRig.Side side : ArmRig.Side.values()) {
            var tip = ArmRenderer.tip(master, side);
            if (tip != null) contact(buffers, m, ov, tip.x(), tip.z(), tip.y() - FELT_Y, .18, opacity);
        }
    }

    private static void contact(MultiBufferSource buffers, Matrix4f m, int ov, double x, double z,
                                double height, double radius, double fade) {
        float r = (float) (radius + .16 * height);
        int alpha = (int) (178 * fade * Math.max(0, 1 - height / .55));
        float edge = (float) TableGeom.BAND_OUT;
        if (alpha <= 0 || Math.max(Math.abs(x), Math.abs(z)) >= edge + r) return;
        // 只裁去落在木框上的部分，牌靠近边沿时保留内侧的半片阴影。
        float a = (float) x, b = (float) z;
        float x0 = Math.max(-edge, a - r), x1 = Math.min(edge, a + r);
        float z0 = Math.max(-edge, b - r), z1 = Math.min(edge, b + r);
        float u = (TileAtlas.SHADOW_X + TileAtlas.SHADOW_SIZE / 2f) / ATLAS;
        float v = (TileAtlas.SHADOW_Y + TileAtlas.SHADOW_SIZE / 2f) / ATLAS;
        float d = (TileAtlas.SHADOW_SIZE - 1f) / (2 * r * ATLAS);
        float u0 = u + (x0-a)*d, u1 = u + (x1-a)*d;
        float v0 = v + (z0-b)*d, v1 = v + (z1-b)*d;
        float y = FELT_Y + .0018f;
        VertexConsumer vc = buffers.getBuffer(CONTACT_TYPE);
        vert(vc, m, x0, y, z0, u0, v0, 0, 1, 0, 0xF000F0, ov, 0, alpha);
        vert(vc, m, x0, y, z1, u0, v1, 0, 1, 0, 0xF000F0, ov, 0, alpha);
        vert(vc, m, x1, y, z1, u1, v1, 0, 1, 0, 0xF000F0, ov, 0, alpha);
        vert(vc, m, x1, y, z0, u1, v0, 0, 1, 0, 0xF000F0, ov, 0, alpha);
    }

    private static void drawPushes(VertexConsumer vc, Matrix4f m, int light, int ov, Frame frame,
                                   int alpha, float cx0, float cx1, float cz0, float cz1) {
        long now = frame.ms();
        for (mahjong.mc.anim.PushMotion p : frame.pushes()) {
            if (!p.started(now)) {
                continue;
            }
            rigid(vc, m, light, ov, p.kind(), p.at(now), alpha, cx0, cx1, cz0, cz1);
        }
    }

    private static void drawMotions(VertexConsumer vc, Matrix4f m, int light, int ov, Frame frame,
                                    int alpha, float cx0, float cx1, float cz0, float cz1) {
        for (Motion mo : frame.motions()) {
            rigid(vc, m, light, ov, mo.kind(), mo.at(frame.ms()), alpha, cx0, cx1, cz0, cz1);
        }
        for (Motion mo : frame.slides()) {
            rigid(vc, m, light, ov, mo.kind(), mo.at(frame.ms()), alpha, cx0, cx1, cz0, cz1);
        }
    }

    private static void rigid(VertexConsumer vc, Matrix4f m, int light, int ov, int kind, TilePose p,
                              int alpha, float cx0, float cx1, float cz0, float cz1) {
        if (p.x() < cx0 || p.x() >= cx1 || p.z() < cz0 || p.z() >= cz1) return;
        // 用同一标准牌网格，同时变换顶点和法线。静态牌仍走原有几何。
        Matrix4f rotation = new Matrix4f().rotateY((float) p.yaw()).rotateX((float) p.pitch());
        SINK.rotation = rotation;
        SINK.m = new Matrix4f(m).translate((float) p.x(), FELT_Y + (float) p.y(), (float) p.z()).mul(rotation);
        SINK.vc = vc;
        SINK.light = light;
        SINK.ov = ov;
        SINK.alpha = alpha;
        TileGeo.emit(new PlacedTile(kind, 0, 0, 0, TableGeom.TILE_W, TableGeom.TILE_H, TableGeom.TILE_T,
                PlacedTile.Face.SOUTH, PlacedTile.Zone.HAND, 0), 0, SINK);
        SINK.rotation = null;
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
            rigid(vc, m, light, ov, f.kind(),
                    TilePose.between(PlacedTile.Face.DOWN, f.wallDir(), f.face(), 0, px, py, pz, e),
                    alpha, cx0, cx1, cz0, cz1);
        }
    }

    // ================================================================
    // ================================================================
    // 一张牌
    // ================================================================

    /** 槽位 → UV 矩形，类加载时算一次。 */
    private static final Uv[] SLOT_UV = new Uv[TileAtlas.SLOT_COUNT];

    static {
        for (int i = 0; i < SLOT_UV.length; i++) {
            int[] r = TileAtlas.rect(i);
            SLOT_UV[i] = new Uv((r[0]+.5f) / ATLAS, (r[1]+.5f) / ATLAS, (r[2]-.5f) / ATLAS, (r[3]-.5f) / ATLAS);
        }
    }

    /**
     * 一张牌。几何在 {@link TileGeo} 里（纯 Java，和离线渲染共用同一份）：
     * 八边形双层牌体，牌身、图案底层和开孔表层共用同一刚体变换。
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
        Matrix4f rotation;
        org.joml.Matrix3f normal;
        int light;
        int ov;
        int alpha;
        float gain = 1f;
        final org.joml.Vector3f scratch = new org.joml.Vector3f();

        @Override
        public boolean engraved() {
            // 整桌淡出使用完整色层，避免半透明表层与底图混合两次。
            return ENGRAVED && alpha == 255;
        }

        @Override
        public void quad(int slot,
                         float x0, float y0, float z0,
                         float x1, float y1, float z1,
                         float x2, float y2, float z2,
                         float x3, float y3, float z3,
                         float nx, float ny, float nz) {
            Uv uv = SLOT_UV[slot];
            if (rotation != null) {
                var n = rotation.transformDirection(nx, ny, nz, scratch);
                nx = n.x; ny = n.y; nz = n.z;
            }
            // 立起的树脂牌从上方补一点漫反射，避免侧向光与模型自带的阴影叠加后看不清字。
            // 槽底、槽壁、表层使用相同方向，保留相对明暗与实际深度。
            if (Math.abs(ny) < .8f) {
                float fill = 1.15f * (1f - Math.abs(ny) / .8f);
                scratch.set(nx, ny + fill, nz).normalize();
                nx = scratch.x; ny = scratch.y; nz = scratch.z;
            }
            int shade = Math.max(0, Math.min(255, Math.round(faceLight(nx, ny, nz) * 255 * gain * TileAtlas.materialLight(slot))));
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
                .normal(SINK.normal, nx, ny, nz)
                .endVertex();
    }
    // 骰子
    // ================================================================

    private static void drawDice(MultiBufferSource buffers, RenderType wood, PoseStack pose, int light, int ov,
                                 TableBlockEntity be, float partialTick,
                                 float cx0, float cx1, float cz0, float cz1) {
        float t = be.rollProgress(partialTick);
        if (inside(-0.11f, 0.0f, cx0, cx1, cz0, cz1)) {
            drawDie(buffers, wood, pose, light, ov, be.dieA(), -0.11f, 0.0f, t);
        }
        if (inside(0.11f, 0.0f, cx0, cx1, cz0, cz1)) {
            drawDie(buffers, wood, pose, light, ov, be.dieB(), 0.11f, 0.0f, t);
        }
    }

    private static boolean inside(float x, float z, float cx0, float cx1, float cz0, float cz1) {
        return x >= cx0 && x < cx1 && z >= cz0 && z < cz1;
    }

    private static void drawDie(MultiBufferSource buffers, RenderType wood, PoseStack pose, int light, int ov,
                                int value, float x, float z, float t) {
        // M3：真骰子约 2.5 cm，牌高 16.9 cm，比例约 1:6。0.058 → 0.116 格。
        float h = 0.058f;
        boolean second = x > 0;
        t = Math.min(1f, t / (second ? 1f : 0.87f));
        float ease = (1f - t) * (1f - t);
        float rx = settleX(value) + (second ? -810f : 705f) * ease;
        float rz = settleZ(value) + (second ? 420f : -565f) * ease;
        // 每次触地间隔逐渐缩短。按旋转后的竖直半径修正高度，骰角不会切进毡面。
        double phase = 3 * (1 - Math.pow(1 - t, 1.45));
        double hop = Math.abs(Math.sin(Math.PI * phase)) * ease * (second ? 0.23 : 0.19);
        double a = Math.toRadians(rx), b = Math.toRadians(rz);
        double radius = h * (Math.abs(Math.sin(a)) + Math.abs(Math.cos(a)) *
                (Math.abs(Math.cos(b)) + Math.abs(Math.sin(b))));
        double drift = (second ? 1 : -1) * ease;
        pose.pushPose();
        pose.translate(x + 0.21 * drift, TableGeom.TABLE_TOP_Y + radius + hop,
                z + 0.29 * drift + Math.sin(t * 9) * ease * 0.06);
        pose.mulPose(Axis.YP.rotationDegrees((second ? 270f : -200f) * ease));
        pose.mulPose(Axis.XP.rotationDegrees(rx));
        pose.mulPose(Axis.ZP.rotationDegrees(rz));
        VertexConsumer vc = buffers.getBuffer(wood);
        cube(vc, pose.last(), light, ov, h);
        pose.popPose();
    }

    /** 骰子面标签：+Y=1、−Y=6、−Z=2、+Z=5、+X=3、−X=4。 */
    private static void cube(VertexConsumer vc, PoseStack.Pose m, int light, int ov, float h) {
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

    private static void diceFace(VertexConsumer vc, PoseStack.Pose m, int light, int ov, int value,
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

    private static void vert(VertexConsumer vc, PoseStack.Pose m,
                             float x, float y, float z, float u, float v,
                             float nx, float ny, float nz, int light, int ov, int shade) {
        vc.vertex(m.pose(), x, y, z)
                .color(shade, shade, shade, 255)
                .uv(u, v)
                .overlayCoords(ov)
                .uv2(light)
                .normal(m.normal(), nx, ny, nz)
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

}
