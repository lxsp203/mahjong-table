package mahjong.mc.client;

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
 * <h2>这一版一直画：桌沿 REST / 输入层手牌带</h2>
 *
 * <p>坐下、第一人称时就一直画（原版手随之隐藏）：平时手搭在**桌沿**（不放进手牌带，避免被立牌
 * 挡住），输入层打开时伸到手牌带中心。近景大小由 {@code AnimTuning.ARM_SCALE} 控制（0.65）；
 * P2.3 再按 hover 的那一格走，P2.4 才做拿起/甩出/推倒。</p>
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
            return;
        }
        BlockPos table = ClientSeatStates.latest();
        if (table == null) {
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null) {
            return;
        }
        int seat = state.seat;

        // 输入层开着 = 轮到我要动：手伸到手牌带中心（P2.3 再按 hover 的格子走）。
        // 平时（REST）手搭在**桌沿**上，不放进手牌带里 —— 立牌会把手挡住。
        ArmRig.Point target;
        if (mc.screen instanceof TableInputScreen) {
            target = ArmRig.handPoint(seat, 0,
                    TableGeom.TABLE_TOP_Y + TableGeom.TILE_H / 2);
        } else {
            double[] anchor = ArmRig.seatAnchor(seat);
            double[] inward = ArmRig.inward(seat);
            double inwardDist = TableGeom.SEAT_R - TableGeom.TABLE_HALF;
            target = new ArmRig.Point(
                    anchor[0] + inward[0] * inwardDist, 1.0,
                    anchor[1] + inward[1] * inwardDist);
        }
        ArmRig.Arm arm = ArmRig.reach(seat, target);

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
        drawSegment(pose, buffers, type, model, arm.shoulder(), arm.fingertip(), cam, center, light);
        buffers.endBatch(type);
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
     * 什么时候画世界手臂：坐着、第一人称即可（**平时也画**，手搭在桌沿；输入层打开时伸到手牌带）。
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
