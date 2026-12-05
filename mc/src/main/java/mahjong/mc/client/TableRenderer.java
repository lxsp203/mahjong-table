package mahjong.mc.client;

import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import mahjong.core.Seat;
import mahjong.mc.MahjongMod;
import mahjong.mc.anim.Frame;
import mahjong.mc.anim.Motion;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableParts;
import mahjong.mc.layout.TileAtlas;

import java.util.List;
import java.util.Set;

/**
 * 牌桌渲染器。
 *
 * <h2>为什么只有一张贴图</h2>
 *
 * <p>原先桌面 / 木料 / 金料是三个 {@link RenderType}、三张贴图，结果在游戏里
 * <b>全部被画成了金料那张</b>（整张桌子一片土黄）。改成一张 2048×2048 的图集，
 * 三种材质靠 UV 区域区分，全程只有一个 RenderType —— 从根上不会绑错，
 * 而且只要一次 draw call。</p>
 *
 * <pre>
 *   桌面  (0,0)     512²   uv 0.0000~0.2500
 *   木料  (512,0)    64²   uv 0.2500~0.2812, 0.0000~0.0312
 *   金料  (512,64)   64²   uv 0.2500~0.2812, 0.0312~0.0625
 * </pre>
 * <p>（图集划分的唯一来源是 {@link TileAtlas}，这里只是给人看的。）</p>
 *
 * <h2>为什么每块只画自己那一列</h2>
 *
 * <p>MC 按区块段（16³）做视锥剔除，BER 只在所在段可见时被调用。整张 5×5 的几何
 * 全挂在主块上的话，主块那段一出视锥整张桌子就消失。所以几何按块分摊：
 * 每块只画落在自己 1×1 列里的部分，被切开的面不画。</p>
 */
public class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {

    private static final ResourceLocation ATLAS_TEX =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_atlas.png");
    private static final RenderType ATLAS_TYPE = RenderType.entityCutoutNoCull(ATLAS_TEX);
    /** C1：流局淡出用带混合的 RenderType；不淡出时仍走 cutout（更快、无排序问题）。 */
    private static final RenderType ATLAS_FADE_TYPE = RenderType.entityTranslucent(ATLAS_TEX);

    /** 图集尺寸。 */
    private static final float ATLAS = TileAtlas.SIZE;
    /** 一个贴图块（64px）在 UV 里的大小，也就是"1 格"。 */
    private static final float TILE_UV = 64f / ATLAS;
    /** 桌面区域（512px）。 */
    private static final float TOP_UV = 512f / ATLAS;
    /**
     * 三种材质在图集里的 u 起点（像素 → UV）。<b>不要写死数字</b>：1024² 图集时代这里
     * 是 {@code 0.5}，图集扩到 2048² 后没跟着改，整张桌体就被当成镂空扔掉了。
     * 现在统一从 {@link TileAtlas} 的像素坐标算。
     */
    private static final float WOOD_U = TileAtlas.WOOD_X / ATLAS;
    /** 底座 / 桌腿 / 束腰那一块木料（另一块色）。 */
    private static final float WOOD_BASE_U = TileAtlas.WOOD_BASE_X / ATLAS;
    /** 金料。 */
    private static final float GOLD_U = TileAtlas.GOLD_X / ATLAS;
    private static final float GOLD_V = TileAtlas.GOLD_Y / ATLAS;

    private static final float HALF = (float) TableGeom.TABLE_HALF;
    /** 绒布上表面 = 布局里 y=0 的那一层。 */
    private static final float FELT_Y = (float) TableGeom.TABLE_TOP_Y;

    private static final float EPS = 1e-5f;

    // ================================================================
    // 东南西北
    // ================================================================

    /**
     * 方位字离桌心的半径。放在牌墙里侧（1.09），把正中间让给骰子 ——
     * 原来 0.765 会把骰子挡在字后面。
     */
    private static final float WIND_R = 0.90f;
    private static final String[] WINDS = {"東", "南", "西", "北"};
    /** 每个座位对应的 Y 轴旋转，让字正对自己那一侧。 */
    private static final float[] WIND_ANGLE = {90f, 0f, -90f, 180f};
    private static final int WIND_COLOR_TOP = 0xFFFFE3A3;
    private static final int WIND_COLOR_BOTTOM = 0xFF3FA46E;
    private static final float WIND_SCALE = 0.035f;
    private static final float WIND_TEXT_Y = 0.20f;
    private static final float WIND_GRAD_TOP = -4f;
    private static final float WIND_GRAD_BOTTOM = 4f;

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

        // 几何只有一份：和离线预览读的是同一个 TableParts.all()
        for (TableParts.Part p : TableParts.all()) {
            boolean isTop = p.kind() == TableParts.Kind.TOP;
            // 台面的顶面由 topFace() 铺桌面图；它的侧面用"上面那块"木料。
            // 底座 / 桌腿 / 束腰用另一块木料（上下两色）。
            float u0 = switch (p.kind()) {
                case GOLD -> GOLD_U;
                case WOOD_BASE -> WOOD_BASE_U;
                default -> WOOD_U;
            };
            float v0 = p.kind() == TableParts.Kind.GOLD ? GOLD_V : 0f;
            box(vc, m, packedLight, packedOverlay,
                    p.x0(), p.y0(), p.z0(), p.x1(), p.y1(), p.z1(),
                    isTop, u0, v0, cx0, cx1, cz0, cz1);
        }

        // ---- 东南西北：只由盖住它的那一块画 ----
        drawWinds(buffers, pose, m, cx0, cx1, cz0, cz1);

        // ---- 牌：一张牌整块由"盖住牌心"的那个方块画，跨列也不裁，避免 UV 被拉歪 ----
        // 看得到谁的手牌由服务端决定（B1.3 的 per-player 包），渲染器不再按站位猜
        // C1：流局时整桌牌一起淡出；桌面/骰子不淡。
        drawTiles(buffers, m, packedLight, packedOverlay, be, partialTick,
                be.drawFade(), cx0, cx1, cz0, cz1);

        // ---- 骰子：B1 的演示，位置固定在桌面中央偏东 ----
        drawDice(buffers, pose, packedLight, packedOverlay, be, partialTick, cx0, cx1, cz0, cz1);

        pose.popPose();
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    // ================================================================
    // 几何
    // ================================================================

    /**
     * 轴对齐长方体，<b>裁剪到本列</b>。
     *
     * @param isTop kind == TOP 时，顶面用桌面区域；侧面永远是木料
     * @param u0    贴图 u 起点：木料 / 金料都是 {@link #WOOD_U}（512/2048）
     * @param v0    贴图 v 起点：木料 0，金料 {@link #GOLD_V}
     */
    private static void box(VertexConsumer vc, Matrix4f m, int light, int ov,
                            float x0, float y0, float z0,
                            float x1, float y1, float z1,
                            boolean isTop, float u0, float v0,
                            float cx0, float cx1, float cz0, float cz1) {
        float ax0 = Math.max(x0, cx0);
        float ax1 = Math.min(x1, cx1);
        float az0 = Math.max(z0, cz0);
        float az1 = Math.min(z1, cz1);
        if (ax0 >= ax1 || az0 >= az1) {
            return;
        }

        float ex = ax1 - ax0;
        float ez = az1 - az0;
        float ey = y1 - y0;

        // 上 +Y
        if (isTop) {
            topFace(vc, m, light, ov, ax0, y1, az0, ax1, az1);
        } else {
            quad(vc, m, light, ov,
                    ax0, y1, az1, ax1, y1, az1, ax1, y1, az0, ax0, y1, az0,
                    u0, v0, u0 + ex * TILE_UV, v0 + ez * TILE_UV, 0, 1, 0);
        }
        // 下 -Y
        quad(vc, m, light, ov,
                ax0, y0, az0, ax1, y0, az0, ax1, y0, az1, ax0, y0, az1,
                u0, v0, u0 + ex * TILE_UV, v0 + ez * TILE_UV, 0, -1, 0);

        // 北 -Z：只有原始表面就在这一侧时才画
        if (z0 >= cz0 - EPS) {
            quad(vc, m, light, ov,
                    ax1, y0, az0, ax0, y0, az0, ax0, y1, az0, ax1, y1, az0,
                    u0, v0, u0 + ex * TILE_UV, v0 + ey * TILE_UV, 0, 0, -1);
        }
        // 南 +Z
        if (z1 <= cz1 + EPS) {
            quad(vc, m, light, ov,
                    ax0, y0, az1, ax1, y0, az1, ax1, y1, az1, ax0, y1, az1,
                    u0, v0, u0 + ex * TILE_UV, v0 + ey * TILE_UV, 0, 0, 1);
        }
        // 西 -X
        if (x0 >= cx0 - EPS) {
            quad(vc, m, light, ov,
                    ax0, y0, az0, ax0, y0, az1, ax0, y1, az1, ax0, y1, az0,
                    u0, v0, u0 + ez * TILE_UV, v0 + ey * TILE_UV, -1, 0, 0);
        }
        // 东 +X
        if (x1 <= cx1 + EPS) {
            quad(vc, m, light, ov,
                    ax1, y0, az1, ax1, y0, az0, ax1, y1, az0, ax1, y1, az1,
                    u0, v0, u0 + ez * TILE_UV, v0 + ey * TILE_UV, 1, 0, 0);
        }
    }

    /** 台面顶面：整张桌面图按世界坐标铺，落在图集的 (0,0)~(0.5,0.5) 区域。 */
    private static void topFace(VertexConsumer vc, Matrix4f m, int light, int ov,
                                float x0, float y0, float z0, float x1, float z1) {
        float u0 = (x0 + HALF) / (2 * HALF) * TOP_UV;
        float u1 = (x1 + HALF) / (2 * HALF) * TOP_UV;
        float v0 = (z0 + HALF) / (2 * HALF) * TOP_UV;
        float v1 = (z1 + HALF) / (2 * HALF) * TOP_UV;

        float y = y0;
        vertex(vc, m, x0, y, z1, u0, v1, 0, 1, 0, light, ov);
        vertex(vc, m, x1, y, z1, u1, v1, 0, 1, 0, light, ov);
        vertex(vc, m, x1, y, z0, u1, v0, 0, 1, 0, light, ov);
        vertex(vc, m, x0, y, z0, u0, v0, 0, 1, 0, light, ov);
    }

    /**
     * 一个四边形面。UV 由调用方按<b>世界尺寸</b>算好传进来（1 个贴图块 = 1 格），
     * 不能固定 0..1 —— 那样 0.14 格高的桌腿会把整张贴图压成一条。
     */
    private static void quad(VertexConsumer vc, Matrix4f m, int light, int ov,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             float u0, float v0, float u1, float v1,
                             float nx, float ny, float nz) {
        vertex(vc, m, ax, ay, az, u0, v1, nx, ny, nz, light, ov);
        vertex(vc, m, bx, by, bz, u1, v1, nx, ny, nz, light, ov);
        vertex(vc, m, cx, cy, cz, u1, v0, nx, ny, nz, light, ov);
        vertex(vc, m, dx, dy, dz, u0, v0, nx, ny, nz, light, ov);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m,
                               float x, float y, float z,
                               float u, float v,
                               float nx, float ny, float nz,
                               int light, int ov) {
        vertex(vc, m, x, y, z, u, v, nx, ny, nz, light, ov, 255);
    }

    /** 带透明度的顶点（C1：流局淡出；不透明时 alpha = 255）。 */
    private static void vertex(VertexConsumer vc, Matrix4f m,
                               float x, float y, float z,
                               float u, float v,
                               float nx, float ny, float nz,
                               int light, int ov, int alpha) {
        vc.vertex(m, x, y, z)
                .color(255, 255, 255, alpha)
                .uv(u, v)
                .overlayCoords(ov)
                .uv2(light)
                .normal(nx, ny, nz)
                .endVertex();
    }

    // ================================================================
    // 牌
    // ================================================================

    /** 一个 UV 矩形（v0 = 贴图顶部）。 */
    private record Uv(float u0, float v0, float u1, float v1) {
    }

    /**
     * 画本块负责的牌。
     *
     * <p>和桌体不同，这里<b>不裁切</b>：一张牌整块交给"盖住牌心"的那个方块画。
     * 裁切会让牌面 UV 跟着被拉，而牌只有 12.5 cm 宽，跨列最多溢出 6 cm，看不出来。</p>
     */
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
            // 发牌动画期间，手牌先不画 —— 由下面的"飞行中的牌"顶替
            if (dealing && t.zone() == PlacedTile.Zone.HAND) {
                continue;
            }
            // C1：正在飞的那张的终点先扣掉，否则会和飞行中的牌重影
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
        // P2.4b：还没开始推的那些牌，按立牌补回来（它们已经从静态层扣掉了）
        for (PlacedTile t : frame.pending()) {
            if (t.cx() < cx0 || t.cx() >= cx1 || t.cz() < cz0 || t.cz() >= cz1) {
                continue;
            }
            tileBox(vc, m, light, ov, t, alpha);
        }
        drawMotions(vc, m, light, ov, frame, alpha, cx0, cx1, cz0, cz1);
        drawPushes(vc, m, light, ov, frame, alpha, cx0, cx1, cz0, cz1);
    }

    /** P2.4b：正在从立到平的那张，尺寸在起止之间插值。 */
    private static void drawPushes(VertexConsumer vc, Matrix4f m, int light, int ov, Frame frame,
                                   int alpha, float cx0, float cx1, float cz0, float cz1) {
        long now = frame.ms();
        for (mahjong.mc.anim.PushMotion p : frame.pushes()) {
            if (!p.started(now)) {
                continue;                      // 还没开始：由 pending 画成立牌
            }
            PlacedTile t = p.at(now);
            if (t.cx() < cx0 || t.cx() >= cx1 || t.cz() < cz0 || t.cz() >= cz1) {
                continue;
            }
            tileBox(vc, m, light, ov, t, alpha);
        }
    }

    /** C1：局中动画 —— 每张牌按它自己的起终点插值。 */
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

    /** 发牌动画：每张牌从墙上的位置飞到手位，带一点抛物线。 */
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

    /** 一张牌：6 个面，每个面按"正面 / 牌背 / 侧面"各取一块 UV。 */
    private static void tileBox(VertexConsumer vc, Matrix4f m, int light, int ov, PlacedTile t,
                                int alpha) {
        float x0 = (float) t.minX();
        float x1 = (float) t.maxX();
        float y0 = FELT_Y + (float) t.minY();
        float y1 = FELT_Y + (float) t.maxY();
        float z0 = (float) t.minZ();
        float z1 = (float) t.maxZ();

        double[][] top = TileAtlas.topCorners(t, x0, z0, x1, z1);
        face(vc, m, light, ov, uv(t, PlacedTile.Face.UP), 0, 1, 0,
                (float) top[0][0], y1, (float) top[0][1],
                (float) top[1][0], y1, (float) top[1][1],
                (float) top[2][0], y1, (float) top[2][1],
                (float) top[3][0], y1, (float) top[3][1], alpha);
        face(vc, m, light, ov, uv(t, PlacedTile.Face.DOWN), 0, -1, 0,
                x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, alpha);
        face(vc, m, light, ov, uv(t, PlacedTile.Face.EAST), 1, 0, 0,
                x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, alpha);
        face(vc, m, light, ov, uv(t, PlacedTile.Face.WEST), -1, 0, 0,
                x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, alpha);
        face(vc, m, light, ov, uv(t, PlacedTile.Face.SOUTH), 0, 0, 1,
                x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, alpha);
        face(vc, m, light, ov, uv(t, PlacedTile.Face.NORTH), 0, 0, -1,
                x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, alpha);
    }

    /**
     * 一个面：四个角按 {@code (u0,v1) → (u1,v1) → (u1,v0) → (u0,v0)} 对应。
     * v0 是贴图顶部，所以贴图的上边永远落在世界坐标的高处 —— 字不会倒。
     */
    private static void face(VertexConsumer vc, Matrix4f m, int light, int ov, Uv uv,
                             float nx, float ny, float nz,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz) {
        face(vc, m, light, ov, uv, nx, ny, nz, ax, ay, az, bx, by, bz,
                cx, cy, cz, dx, dy, dz, 255);
    }

    /** 带透明度的面（C1：流局淡出；不透明时 alpha = 255）。 */
    private static void face(VertexConsumer vc, Matrix4f m, int light, int ov, Uv uv,
                             float nx, float ny, float nz,
                             float ax, float ay, float az,
                             float bx, float by, float bz,
                             float cx, float cy, float cz,
                             float dx, float dy, float dz,
                             int alpha) {
        vertex(vc, m, ax, ay, az, uv.u0, uv.v1, nx, ny, nz, light, ov, alpha);
        vertex(vc, m, bx, by, bz, uv.u1, uv.v1, nx, ny, nz, light, ov, alpha);
        vertex(vc, m, cx, cy, cz, uv.u1, uv.v0, nx, ny, nz, light, ov, alpha);
        vertex(vc, m, dx, dy, dz, uv.u0, uv.v0, nx, ny, nz, light, ov, alpha);
    }

    /** 这个朝向该贴哪一块 UV。 */
    private static Uv uv(PlacedTile t, PlacedTile.Face dir) {
        TileAtlas.Role role = TileAtlas.role(t, dir);
        int slot = switch (role) {
            case FRONT -> TileAtlas.slot(t.kind());
            case BACK -> TileAtlas.BACK_SLOT;
            case SIDE -> TileAtlas.SIDE_SLOT;
        };
        int[] r = TileAtlas.rect(slot);
        return new Uv(r[0] / ATLAS, r[1] / ATLAS, r[2] / ATLAS, r[3] / ATLAS);
    }

    // ================================================================
    // 骰子
    // ================================================================

    /**
     * 两颗骰子：掷出后先滚 45 tick（约 2.2 秒），再停到最终点数。
     *
     * <p>停稳时通过旋转把点数那一面转到 +Y。旋转用"整圈 + 终点"的写法，
     * t→1 时正好落在终点角度上，不会突兀。</p>
     */
    private static void drawDice(MultiBufferSource buffers, PoseStack pose, int light, int ov,
                                 TableBlockEntity be, float partialTick,
                                 float cx0, float cx1, float cz0, float cz1) {
        float t = be.rollProgress(partialTick);
        // 放在桌面正中间、左右对称；两颗跨列也没问题，各自只由盖住自己的那一块画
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
        // M3：原来 0.085 → 0.17 格的立方，和一张牌一样高（真骰子约 2.5 cm，
        // 牌高 16.9 cm，比例约 1:6）。0.058 → 0.116 格，落在牌高的一半以内。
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
        face(vc, m, light, ov, diceUv(1), 0, 1, 0,
                -h, h, h, h, h, h, h, h, -h, -h, h, -h);
        face(vc, m, light, ov, diceUv(6), 0, -1, 0,
                -h, -h, -h, h, -h, -h, h, -h, h, -h, -h, h);
        face(vc, m, light, ov, diceUv(3), 1, 0, 0,
                h, -h, h, h, -h, -h, h, h, -h, h, h, h);
        face(vc, m, light, ov, diceUv(4), -1, 0, 0,
                -h, -h, -h, -h, -h, h, -h, h, h, -h, h, -h);
        face(vc, m, light, ov, diceUv(5), 0, 0, 1,
                -h, -h, h, h, -h, h, h, h, h, -h, h, h);
        face(vc, m, light, ov, diceUv(2), 0, 0, -1,
                h, -h, -h, -h, -h, -h, -h, h, -h, h, h, -h);
    }

    private static Uv diceUv(int value) {
        int[] r = TileAtlas.diceRect(value);
        return new Uv(r[0] / ATLAS, r[1] / ATLAS, r[2] / ATLAS, r[3] / ATLAS);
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

    /**
     * 画四家的方位：一块<b>立起来的字牌</b>，字是纵向渐变色。
     *
     * <p><b>不用贴图、也不用着色器</b>：字直接调游戏的 {@link Font} 画，
     * 渐变由 {@link GradientFont} 在每个顶点上按局部 y 插值实现。</p>
     */
    private static void drawWinds(MultiBufferSource buffers, PoseStack pose, Matrix4f m,
                                  float cx0, float cx1, float cz0, float cz1) {
        Font font = Minecraft.getInstance().font;

        for (int seat = 0; seat < 4; seat++) {
            float cx;
            float cz;
            float rtx;
            float rtz;
            // 座位 = 世界方位：0 東(+X) 1 南(+Z) 2 西(−X) 3 北(−Z)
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
