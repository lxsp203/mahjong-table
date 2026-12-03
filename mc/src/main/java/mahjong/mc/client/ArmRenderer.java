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
 * <h2>这一版一直画：桌沿右手边 REST / 悬停到手牌</h2>
 *
 * <p>坐下、第一人称时就一直画（原版手随之隐藏）：平时手搭在**桌沿、玩家右手边**
 * （不放在手牌带正中，避免挡住立牌）；输入层打开且鼠标停在某张手牌上时，手伸到桌面上
 * 对应的那一张**上方**（P2.3，`ARM_HOVER_LIFT`，不压住牌面；P2.4 点击才落下去抓）。
 * 手的端点用指数平滑跟随，换格子不会瞬移。
 * 近景粗细由 {@code AnimTuning.ARM_SCALE} 控制（0.52），并且只画靠手的那一段
 * （{@link AnimTuning#ARM_DRAW_LENGTH}）。P2.4 才做拿起/甩出/推倒。</p>
 *
 * <p>回退：{@code -Dmahjong.arm=off} 时两条事件都不动，行为和没开这个 pass 时完全一致
 * （原版第一人称手照常显示）。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE,
        value = Dist.CLIENT)
public final class ArmRenderer {

    /** 开/关这个 pass；{@code -Dmahjong.arm=off} 回退到原版手。 */
    private static final boolean ENABLED =
            !"off".equalsIgnoreCase(System.getProperty("mahjong.arm", "on"));

    /** 手臂模型高 12 px = 0.75 格（一段骨按它缩放）。 */
    private static final double MODEL_ARM = 12.0 / 16.0;

    /** 4×12×4 的右臂（UV 40,16）；懒加载，全局一份。 */
    private static ModelPart ARM;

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
     * 藏掉原版第一人称手（连手持物一起）：坐下就藏，换成世界手臂。
     *
     * <p>{@code -Dmahjong.arm=off} 时不取消，原版手照常显示（回退用）。</p>
     */
    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (shouldDraw(Minecraft.getInstance())) {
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
        if (!shouldDraw(mc)) {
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

        ModelPart model = armModel();
        // 只画靠手的那一段：全长在近景太大，会把半个屏幕压成一根横梁。
        // 悬停时更短：手抬到牌上方后，靠近肩的那段仍会从上方压过中间的手牌。
        // 点击出牌时恢复正常长度，看得出"抓 + 送"。
        double drawLen = (hovering && !throwing)
                ? AnimTuning.ARM_HOVER_DRAW_LENGTH : AnimTuning.ARM_DRAW_LENGTH;
        ArmRig.Point drawnFrom = toward(arm.shoulder(), arm.fingertip(), drawLen);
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

    /** 从 {@code from} 朝 {@code to} 走到离 {@code to} 最多 {@code maxLen} 的位置。 */
    private static ArmRig.Point toward(ArmRig.Point from, ArmRig.Point to, double maxLen) {
        double len = from.distance(to);
        if (len <= maxLen || len < 1e-9) {
            return from;
        }
        double k = (len - maxLen) / len;
        return new ArmRig.Point(
                from.x() + (to.x() - from.x()) * k,
                from.y() + (to.y() - from.y()) * k,
                from.z() + (to.z() - from.z()) * k);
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
     * 一个 4×12×4 的手臂盒子，UV (40,16)，从枢轴沿 +Y 延伸 12 px。
     *
     * <p>注意这是 <b>wide</b> 手臂；slim 皮肤是 3×12×3，UV 也不同。P2.2 先按 wide 画，
     * slim 的模型在后面跟着补（这一版先看位置和遮挡对不对）。</p>
     */
    private static ModelPart armModel() {
        if (ARM == null) {
            MeshDefinition mesh = new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("arm",
                    CubeListBuilder.create().texOffs(40, 16).addBox(-2, 0, -2, 4, 12, 4),
                    PartPose.ZERO);
            ARM = LayerDefinition.create(mesh, 64, 64).bakeRoot();
        }
        return ARM;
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
        // 横截面缩到 ARM_SCALE（第一人称近景太大），长度仍按"肩→指尖"缩放，指尖不离开牌心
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
     * 什么时候画世界手臂：坐着、第一人称即可（**平时也画**，手搭在桌沿右手边；
     * 输入层打开且悬停某张手牌时伸到那一张）。
     *
     * <p>一开始想"只在输入层画"，实机反馈是"手臂没了" —— 平时没有手反而更奇怪。现在一直都画，
     * 只用 {@code ARM_SCALE} 控制近景大小（0.65 = 原宽度的 65%）。</p>
     */
    private static boolean shouldDraw(Minecraft mc) {
        return ENABLED && isSeated(mc) && mc.options.getCameraType().isFirstPerson();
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
