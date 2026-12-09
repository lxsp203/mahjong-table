package mahjong.mc.client;

import java.util.ArrayList;
import java.util.List;

import org.joml.Quaternionf;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.anim.AnimTuning;
import mahjong.mc.anim.ArmRig;
import mahjong.mc.anim.ArmThrow;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/**
 * P2.2：第一人称手臂的**世界坐标 pass**（不是原版 {@code ItemInHandRenderer} 那条相机空间管线）。
 *
 * <h2>两条 pass 的区别</h2>
 *
 * <p>原版第一人称手在 {@code GameRenderer.renderItemInHand} → {@code ItemInHandRenderer} 里，
 * 是<b>相机空间</b>的：手永远在画面前、不会被桌子挡住、旁观者也看不见。本类走的是
 * {@link RenderLevelStageEvent} 的<b>世界几何</b>：手臂有真实的桌心/座位坐标，会被桌沿挡住，
 * P4 的"别人的手"也能复用同一套（把 {@code mc.player} 换成桌上的其他玩家）。</p>
 *
 * <h2>为什么必须自己写</h2>
 *
 * <p>原版手不是"在世界里画两个盒子"：要自己取相机相对的 {@link PoseStack}、把
 * {@link ArmRig} 出的肩/指尖换成世界坐标、把直臂的 +Y 转到"肩→指尖"的方向、
 * 贴玩家皮肤（{@code RenderType.entityCutoutNoCull}）、按手臂位置取 {@code packedLight}、
 * 处理深度（桌子 BER 在 {@code AFTER_BLOCK_ENTITIES}，本类在 {@code AFTER_ENTITIES}，
 * 桌子后画、靠深度挡住臂）。同时用 {@link RenderHandEvent} 取消原版手，否则会看到两只手。</p>
 *
 * <h2>什么时候画：只在选牌 / 出牌时</h2>
 *
 * <p>平时第一人称用<b>原版手</b>（相机空间，跟着视角走，不会出现“手臂飘在桌上”）；
 * 只有 {@link TableInputScreen} 打开（选牌）或点击出牌的三段动画还在播时，才取消原版手、
 * 改画这支世界手臂：手从桌沿 REST 伸到悬停的牌上方，点击后抓 / 前送 / 回位。
 * 这样既保留了“手真的在桌上”的交互，又不会在平时转头时看到一只脱离身体的手臂。</p>
 *
 * <p>回退：{@code -Dmahjong.arm=world} 回到旧的“坐下就一直画”；{@code -Dmahjong.arm=off}
 * 完全不接管原版手。</p>
 *
 * <p>近景粗细由 {@code AnimTuning.ARM_SCALE} 控制（1.0 = 原版比例：slim 3 px、wide 4 px）。
 * <b>整条手臂从肩画到指尖</b>：皮肤纹理的 12 px 与模型的 0.75 格 1:1 对应 ——
 * 袖口在肩那一端、手在指尖那一端。以前只画靠手的 0.38 格，却把整条 12 px 的 UV
 * 压进这 6 px，袖口就被画到了手腕上（默认皮肤 Efe 是长袖，看起来是一条青带）。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE,
        value = Dist.CLIENT)
public final class ArmRenderer {

    /**
     * 手臂模式：
     * <ul>
     *   <li>{@code interact}（默认）：只有选牌 / 出牌时画世界手臂，平时原版手；</li>
     *   <li>{@code world} / {@code on}：旧行为，坐下第一人称就一直画；</li>
     *   <li>{@code off}：完全不接管，原版手。</li>
     * </ul>
     */
    private static final String ARM_MODE = System.getProperty("mahjong.arm", "interact");
    private static final boolean ENABLED = !"off".equalsIgnoreCase(ARM_MODE);
    private static final boolean ALWAYS_DRAW = "world".equalsIgnoreCase(ARM_MODE)
            || "on".equalsIgnoreCase(ARM_MODE);

    /** 手臂模型高 12 px = 0.75 格（一段骨按它缩放）。 */
    private static final double MODEL_ARM = 12.0 / 16.0;

    /**
     * 右臂模型：<b>wide 是 4×12×4，slim 是 3×12×3</b>，UV 都是 (40,16)。
     *
     * <p>皮肤分 wide / slim 两种模型，<b>手臂纹理的 UV 布局跟着宽度变</b>（slim 的侧面从
     * u+3 开始、不是 u+4）。以前固定按 wide 的 4×12×4 画，遇到 slim 皮肤（比如默认皮肤
     * Efe）整块纹理就错位一列 —— 袖口和手的边界都会被画到错误的位置。用
     * {@code player.getModelName()} 选模型，两种皮肤各用各的布局。</p>
     */
    private static ModelPart ARM_WIDE;
    private static ModelPart ARM_SLIM;

    /** 正在显示的手臂端点（指数平滑后的值；没画时是 null）。 */
    private static ArmRig.Point shownShoulder;
    private static ArmRig.Point shownTip;
    private static long shownAtNanos;
    private static int shownSeat = -1;
    /** 开发探针（`.anim-log`）：每秒一行，P2.3/P2.4 调参时看悬停目标。 */
    private static long armLogAt;

    /** P2.4a：正在播的点击出牌（座位 / 牌心 / 开始时刻）；-1 = 没有。 */
    private static int throwSeat = -1;
    private static long throwStartNanos;
    private static ArmRig.Point throwCard;

    private ArmRenderer() {
    }

    // ------------------------------------------------------------------
    // 事件
    // ------------------------------------------------------------------

    /**
     * 只在世界手臂接管的帧藏掉原版手：输入层打开 / 出牌动画播放中。
     *
     * <p>平时不取消 —— 原版手是相机空间的，跟着视角走，不会出现“手臂飘在桌上”。</p>
     */
    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (wantsWorldArm(Minecraft.getInstance())) {
            event.setCanceled(true);
        }
    }

    /**
     * 世界坐标里画手臂。
     *
     * <p>用 {@code AFTER_ENTITIES}：桌子 BER 在它后面（{@code AFTER_BLOCK_ENTITIES}）画，
     * 深度测试会让桌沿挡住手臂；手在桌子前面时则正常盖住桌沿。</p>
     */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!wantsWorldArm(mc)) {
            resetArm();
            return;
        }
        BlockPos table = ClientSeatStates.latest();
        if (table == null) {
            resetArm();
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null) {
            resetArm();
            return;
        }
        int seat = state.seat;

        // REST：手搭在桌沿、手牌带外侧 —— 不是手牌带正中，那会正好挡住立牌。
        // 输入层打开且鼠标停在某张手牌上：手伸到 3D 对应的那一张上方（P2.3）。
        // 点击后：P2.4a 的三段（抓 / 前送 / 回 REST）优先，输入层关了也继续播完。
        ArmRig.Point target = ArmRig.restTarget(seat);
        boolean hovering = false;
        boolean throwing = false;
        if (throwSeat >= 0 && throwSeat != seat) {
            clearThrow();
        }
        ArmRig.Arm desired = null;
        if (throwSeat == seat && throwCard != null) {
            long elapsed = (System.nanoTime() - throwStartNanos) / 1_000_000L;
            ArmThrow.Pose pose = ArmThrow.pose(seat, throwCard, elapsed);
            if (pose.phase() == ArmThrow.Phase.DONE) {
                clearThrow();
            } else {
                throwing = true;
                target = pose.target();
                desired = pose.phase() == ArmThrow.Phase.RETURN
                        ? ArmRig.rest(seat, target) : ArmRig.reach(seat, target);
            }
        }
        if (!throwing && mc.screen instanceof TableInputScreen input) {
            ArmRig.Point hover = handTarget(mc, table, seat, input.hoveredHand(), input.handCount());
            if (hover != null) {
                // 悬停只把手停在牌**上方**，不压住牌面；点击才落到牌心。
                target = new ArmRig.Point(hover.x(), hover.y() + AnimTuning.ARM_HOVER_LIFT, hover.z());
                hovering = true;
            }
        }
        if (desired == null) {
            desired = hovering ? ArmRig.reach(seat, target) : ArmRig.rest(seat, target);
        }
        double tau = throwing ? AnimTuning.THROW_TAU : AnimTuning.ARM_FOLLOW_TAU;
        ArmRig.Arm arm = smooth(seat, desired, tau);
        if (mc.screen instanceof TableInputScreen input
                && java.nio.file.Files.exists(java.nio.file.Path.of(".anim-log"))) {
            long now = System.nanoTime();
            if (now - armLogAt > 1_000_000_000L) {
                armLogAt = now;
                MahjongMod.LOG.info("[mahjong] arm hover={} count={} hovering={} throwing={} target={} arm={}",
                        input.hoveredHand(), input.handCount(), hovering, throwing, target,
                        String.format("%.2f,%.2f,%.2f -> %.2f,%.2f,%.2f",
                                arm.shoulder().x(), arm.shoulder().y(), arm.shoulder().z(),
                                arm.fingertip().x(), arm.fingertip().y(), arm.fingertip().z()));
            }
        }

        Vec3 center = new Vec3(table.getX() + 2.5, table.getY(), table.getZ() + 2.5);
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        // RenderLevelStageEvent 不提供 MultiBufferSource：要自己拿 level 的 bufferSource，
        // 画完再把自己这一批 flush 掉（这正是"自己写管线"的一部分）。
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType type = RenderType.entityCutoutNoCull(mc.player.getSkinTextureLocation());

        ArmRig.Point tip = arm.fingertip();
        BlockPos lightPos = BlockPos.containing(
                center.x + tip.x(), center.y + tip.y(), center.z + tip.z());
        int light = LightTexture.pack(
                mc.level.getBrightness(LightLayer.BLOCK, lightPos),
                mc.level.getBrightness(LightLayer.SKY, lightPos));

        boolean slim = "slim".equals(mc.player.getModelName());
        ModelPart model = armModel(slim);
        // 从肩画到指尖：纹理 1:1，袖口在肩端（通常在画面外），手在指尖。
        // 以前在这里截到"靠手的 0.38 格"，但 UV 仍是整条 12 px —— 袖口被压到手腕上，
        // 那条青带就是这么来的（默认皮肤 Efe 是长袖，更明显）。
        ArmRig.Point drawnFrom = arm.shoulder();
        drawSegment(pose, buffers, type, model, drawnFrom, arm.fingertip(), cam, center, light);
        buffers.endBatch(type);
    }

    // ------------------------------------------------------------------
    // 悬停 / 平滑
    // ------------------------------------------------------------------

    /**
     * 输入层第 {@code hovered} 张手牌 → 桌面上那一张的牌心。
     *
     * <p>手牌数组第 0 张在 {@code +along} 端（玩家的左手边、屏幕左），所以按 along
     * <b>从大到小</b>排，第 i 张就是 HUD 从左往右第 i 颗按钮。目标点直接读
     * {@link TableBlockEntity#tilesFor()}，不在这里重算布局 —— 手和牌必须来自同一帧。</p>
     *
     * @return {@code null} = 没有悬停 / 手牌还没到 / 数量对不上（调用方回 REST）
     */
    private static ArmRig.Point handTarget(Minecraft mc, BlockPos table, int seat,
                                           int hovered, int count) {
        if (hovered < 0 || count <= 0
                || !(mc.level.getBlockEntity(table) instanceof TableBlockEntity be)) {
            return null;
        }
        PlacedTile.Face own = Layout.outward(seat);
        List<PlacedTile> hand = new ArrayList<>(count);
        for (PlacedTile t : be.tilesFor()) {
            if (t.zone() == PlacedTile.Zone.HAND && t.face() == own) {
                hand.add(t);
            }
        }
        if (hand.size() != count || hovered >= hand.size()) {
            return null;
        }
        hand.sort((a, b) -> Double.compare(along(seat, b), along(seat, a)));
        PlacedTile t = hand.get(hovered);
        return new ArmRig.Point(t.cx(), TableGeom.TABLE_TOP_Y + t.cy(), t.cz());
    }

    /** 一张手牌在座位坐标系的「沿桌边」位置（只用到 x/z）。 */
    private static double along(int seat, PlacedTile t) {
        return ArmRig.alongOf(seat, new ArmRig.Point(t.cx(), 0.0, t.cz()));
    }

    /**
     * 手在 REST / 悬停 / 相邻格子之间跟随：指数平滑，避免瞬移。
     *
     * <p>时间常数 {@link AnimTuning#ARM_FOLLOW_TAU}；换座位或重新坐下时直接归位，
     * 不从上一张桌子飞过来。</p>
     */
    private static ArmRig.Arm smooth(int seat, ArmRig.Arm desired, double tau) {
        long now = System.nanoTime();
        if (shownSeat != seat || shownShoulder == null || shownTip == null || shownAtNanos == 0L) {
            shownSeat = seat;
            shownShoulder = desired.shoulder();
            shownTip = desired.fingertip();
            shownAtNanos = now;
            return desired;
        }
        double dt = Math.min(0.10, Math.max(0.0, (now - shownAtNanos) / 1e9));
        shownAtNanos = now;
        double a = 1.0 - Math.exp(-dt / tau);
        shownShoulder = lerp(shownShoulder, desired.shoulder(), a);
        shownTip = lerp(shownTip, desired.fingertip(), a);
        return new ArmRig.Arm(shownShoulder, shownTip, desired.reachable(),
                shownTip.distance(desired.fingertip()));
    }

    private static ArmRig.Point lerp(ArmRig.Point a, ArmRig.Point b, double t) {
        return new ArmRig.Point(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t);
    }

    /** 不画了（离桌 / 换视角）：把平滑和出牌状态清掉，下次直接归位。 */
    private static void resetArm() {
        shownShoulder = null;
        shownTip = null;
        shownAtNanos = 0L;
        shownSeat = -1;
        clearThrow();
    }

    /** 清掉正在播的点击出牌。 */
    private static void clearThrow() {
        throwSeat = -1;
        throwCard = null;
        throwStartNanos = 0L;
    }

    /**
     * P2.4a：输入层某张手牌被点击 → 开始播"抓 / 前送 / 回 REST"。
     *
     * <p>由 {@link TableInputScreen} 的按钮回调在发包**之前**调用。这里只记下牌心和开始时刻，
     * 三段的姿势由纯 Java 的 {@link ArmThrow#pose} 算；输入层随即被服务端状态关掉也不影响播完。</p>
     *
     * @param table 主块坐标
     * @param index 手牌按钮下标（0 = 最左）
     * @param count 手牌张数
     */
    public static void startThrow(BlockPos table, int index, int count) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || table == null) {
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null) {
            return;
        }
        ArmRig.Point card = handTarget(mc, table, state.seat, index, count);
        if (card == null) {
            return;
        }
        throwSeat = state.seat;
        throwCard = card;
        throwStartNanos = System.nanoTime();
    }

    // ------------------------------------------------------------------
    // 模型 / 每段骨
    // ------------------------------------------------------------------

    /**
     * 右臂盒子：wide 4×12×4 / slim 3×12×3，UV 都是 (40,16)。
     *
     * <p>尺寸决定 UV 布局（宽度 = 2·(w+d)，slim 的侧面和端面都窄 1 px），所以必须按
     * 玩家皮肤的模型来选，不能两种皮肤共用一个盒子。</p>
     */
    private static ModelPart armModel(boolean slim) {
        ModelPart cached = slim ? ARM_SLIM : ARM_WIDE;
        if (cached != null) {
            return cached;
        }
        MeshDefinition mesh = new MeshDefinition();
        CubeListBuilder cube = slim
                ? CubeListBuilder.create().texOffs(40, 16).addBox(-1.5f, 0, -1.5f, 3, 12, 3)
                : CubeListBuilder.create().texOffs(40, 16).addBox(-2, 0, -2, 4, 12, 4);
        mesh.getRoot().addOrReplaceChild("arm", cube, PartPose.ZERO);
        ModelPart built = LayerDefinition.create(mesh, 64, 64).bakeRoot();
        if (slim) {
            ARM_SLIM = built;
        } else {
            ARM_WIDE = built;
        }
        return built;
    }

    /**
     * 画这根直臂：从 {@code from} 到 {@code to}（桌心坐标，y 相对地面）。
     *
     * <p>{@code PoseStack} 是相机相对世界；先 translate 到肩点（减相机），再把
     * {@code ModelPart} 的 +Y 转到"肩 → 指尖"的方向，最后把 12 px 的模型拉/压到臂长。</p>
     */
    private static void drawSegment(PoseStack pose, MultiBufferSource buffers, RenderType type,
                                    ModelPart model,
                                    ArmRig.Point from, ArmRig.Point to,
                                    Vec3 cam, Vec3 center, int light) {
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double dz = to.z() - from.z();
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6) {
            return;
        }
        pose.pushPose();
        pose.translate(center.x + from.x() - cam.x,
                center.y + from.y() - cam.y,
                center.z + from.z() - cam.z);
        pose.mulPose(new Quaternionf().rotationTo(0f, 1f, 0f,
                (float) (dx / len), (float) (dy / len), (float) (dz / len)));
        // 横截面按模型原始比例（ARM_SCALE=1.0 就是原版手臂的粗细），长度按"肩→指尖"缩放
        pose.scale((float) AnimTuning.ARM_SCALE, (float) (len / MODEL_ARM),
                (float) AnimTuning.ARM_SCALE);
        VertexConsumer vc = buffers.getBuffer(type);
        model.render(pose, vc, light, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
        pose.popPose();
    }

    // ------------------------------------------------------------------
    // 判定
    // ------------------------------------------------------------------

    /**
     * 这一帧是否由世界手臂接管原版手。
     *
     * <ul>
     *   <li>默认 {@code interact}：输入层打开（选牌）或出牌动画还在播；</li>
     *   <li>{@code -Dmahjong.arm=world|on}：旧行为，坐下第一人称就一直画；</li>
     *   <li>{@code -Dmahjong.arm=off}：永远不接管。</li>
     * </ul>
     */
    private static boolean wantsWorldArm(Minecraft mc) {
        if (!ENABLED || !isSeatedFirstPerson(mc)) {
            return false;
        }
        if (ALWAYS_DRAW) {
            return true;
        }
        return mc.screen instanceof TableInputScreen || throwSeat >= 0;
    }

    /** 坐着 + 第一人称：这套手臂可能出现的范围。 */
    private static boolean isSeatedFirstPerson(Minecraft mc) {
        return isSeated(mc) && mc.options.getCameraType().isFirstPerson();
    }

    /** 我是不是正坐在一张还有用的牌桌上（和 {@code ClientEvents.isSeated} 同一套口径）。 */
    private static boolean isSeated(Minecraft mc) {
        if (mc.player == null || mc.level == null) {
            return false;
        }
        BlockPos table = ClientSeatStates.latest();
        if (table == null || !ClientSeatStates.fresh(table, 1500)) {
            return false;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        return state != null && state.seat >= 0 && state.tablePhase != Table.Phase.CLOSED;
    }
}
