package mahjong.mc.client;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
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
import mahjong.mc.anim.ArmMesh;
import mahjong.mc.anim.ArmRig.Point;
import mahjong.mc.anim.ArmRig.Side;
import mahjong.mc.anim.Frame;
import mahjong.mc.anim.HandAction;
import mahjong.mc.anim.HandPose;
import mahjong.mc.anim.TilePose;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/** 在桌心坐标系求解双臂。只处理本机第一人称，不改变相机、游戏时钟或服务器状态。 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ArmRenderer {
    private static final String MODE = System.getProperty("mahjong.arm", "interact");
    private static final boolean ENABLED = !"off".equalsIgnoreCase(MODE);
    private static final boolean ALWAYS = "world".equalsIgnoreCase(MODE) || "on".equalsIgnoreCase(MODE);
    private static final boolean HOVER = !"off".equalsIgnoreCase(System.getProperty("mahjong.hover"));
    private static final Side[] SIDES = Side.values();
    private static final HandPose[] hands = new HandPose[2];
    private static final Map<PlacedTile, Double> lifts = new HashMap<>();
    private static BlockPos desk;
    private static Frame localFrame;
    private static long session, last;
    private static int seat = -1;
    private static Side selected;
    private static HandAction.Grab grab;
    private static boolean showing;
    private static double vanillaDrop;
    private static boolean translated;

    private ArmRenderer() {}

    static void resetArm() {
        vanillaDrop = 0;
        desk = null;
        localFrame = null;
        seat = -1;
        last = 0;
        selected = null;
        grab = null;
        showing = false;
        hands[0] = hands[1] = null;
        lifts.clear();
    }

    private static void bind(BlockPos table, ClientboundSeatState state) {
        if (!table.equals(desk) || state.session != session || state.seat != seat) {
            resetArm();
            desk = table;
            session = state.session;
            seat = state.seat;
        }
    }

    // 同桌所有子块与手腕共用这一帧的时间，避免跨过毫秒边界时出现短暂分离。
    static Frame frame(TableBlockEntity be, BlockPos master) {
        return localFrame != null && master.equals(desk) ? localFrame : be.frame();
    }

    static boolean hasHover(BlockPos master) {
        return !lifts.isEmpty() && master.equals(desk);
    }

    static double hover(BlockPos master, PlacedTile tile) {
        if (lifts.isEmpty() || !master.equals(desk) || tile.zone() != PlacedTile.Zone.HAND) return 0;
        return HandPose.smooth(lifts.getOrDefault(tile, 0.0));
    }

    static Point tip(BlockPos master, Side side) {
        HandPose hand = hands[side.ordinal()];
        return hand == null || vanillaDrop < 1 || !master.equals(desk) ? null : hand.tip();
    }

    // Layout.band 按从右到左发射手牌，HUD 从左到右。数量不匹配时等待下一份视图。
    private static PlacedTile slot(List<PlacedTile> tiles, int index, int count) {
        if (index < 0 || index >= count) return null;
        int seen = 0;
        PlacedTile result = null;
        var face = Layout.outward(seat);
        for (PlacedTile t : tiles) {
            if (t.zone() == PlacedTile.Zone.HAND && t.face() == face && ++seen == count - index) result = t;
        }
        return seen == count ? result : null;
    }

    private static Side main(Minecraft mc) {
        return mc.player.getMainArm() == HumanoidArm.LEFT ? Side.LEFT : Side.RIGHT;
    }

    public static void startThrow(BlockPos table, int index, int count) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || table == null
                || !(mc.level.getBlockEntity(table) instanceof TableBlockEntity be)) return;
        var state = ClientSeatStates.get(table);
        if (state == null || state.seat < 0) return;
        bind(table, state);
        PlacedTile tile = slot(be.tilesFor(), index, count);
        if (tile == null || be.animation() == null) return;
        long now = TableBlockEntity.nowMs();
        Side side = HandPose.choose(index, count, main(mc), selected);
        HandPose from = hands[side.ordinal()];
        double amount = hover(table, tile);
        grab = new HandAction.Grab(tile, side, now, from == null ? HandPose.tucked(seat, side) : from, amount);
        be.animation().grab(tile, now, amount);
    }

    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (vanillaDrop <= 0 || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        if (showing && vanillaDrop >= 1) {
            event.setCanceled(true);
        } else if (!translated) {
            // Forge 双手共用此 PoseStack，GameRenderer 在手持物绘制完后出栈。
            event.getPoseStack().translate(0, -.62 * HandPose.smooth(vanillaDrop), 0);
            translated = true;
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            TableRenderer.finishContacts();
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof TableInputScreen screen) screen.picker.clear();
        BlockPos table = ClientSeatStates.latest();
        if (mc.player == null || mc.level == null || !mc.options.getCameraType().isFirstPerson()
                || table == null || !ClientSeatStates.fresh(table, 1500)
                || !(mc.level.getBlockEntity(table) instanceof TableBlockEntity be)) {
            resetArm();
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null || state.seat < 0 || state.tablePhase == Table.Phase.CLOSED) {
            resetArm();
            return;
        }
        bind(table, state);
        var size = be.size();
        Vec3 center = be.tableCenter().add(0, size.lift, 0);
        Vec3 cam = event.getCamera().getPosition();
        var look = event.getCamera().getLookVector();
        Vec3 toward = center.add(0, .9 * size.scale, 0).subtract(cam).normalize();
        boolean facing = toward.dot(new Vec3(look.x(), look.y(), look.z())) > .53;
        Frame frame = be.frame();
        localFrame = frame;
        long now = frame.ms();
        long dt = last == 0 ? 16 : Math.max(0, Math.min(100, now - last));
        last = now;
        TableInputScreen input = facing && mc.screen instanceof TableInputScreen screen ? screen : null;
        if (input != null) input.beginPicking(be);
        PlacedTile focus = input == null ? null : slot(be.tilesFor(), input.hoveredHand(), input.handCount());
        if (focus != null) selected = HandPose.choose(input.hoveredHand(), input.handCount(), main(mc), selected);
        else selected = null;
        var animator = be.animation();
        var flight = animator == null ? null : animator.release();
        HandPose held = grab == null ? null : grab.sample(seat, flight, now);
        if (held == null) grab = null;
        if (grab != null) focus = flight == null ? grab.tile() : null;
        if (HOVER) updateHover(focus, dt);
        showing = false;
        if (!ENABLED) return;
        HandPose left = grab == null && facing ? HandAction.automatic(seat, Side.LEFT, frame) : null;
        HandPose right = grab == null && facing ? HandAction.automatic(seat, Side.RIGHT, frame) : null;
        boolean automatic = left != null || right != null;
        for (Side side : SIDES) {
            HandPose goal = null;
            boolean fixed = grab != null && side == grab.side();
            if (facing) {
                if (fixed) goal = held;
                else if (automatic) goal = side == Side.LEFT ? left : right;
                else if (grab == null) {
                    if (goal == null && focus != null && selected == side) {
                        TilePose tile = HandPose.raised(focus, hover(table, focus));
                        double breath = Math.sin(now * .003 + seat) * .004;
                        goal = HandPose.hover(seat, side, tile, breath);
                    }
                    if (goal == null && (ALWAYS || input != null && focus == null) && side == main(mc)) {
                        goal = new HandPose(HandPose.local(seat, side.sign() * .68, 1.01, 2.74), side.sign() * .18);
                    }
                }
            }
            advance(side, goal, fixed && facing, dt);
        }
        translated = false;
        vanillaDrop = Math.max(0, Math.min(1, vanillaDrop + (showing ? dt : -dt) / (double) AnimTuning.HAND_SWITCH_MS));
        if (!showing || vanillaDrop < 1) return;
        var buffers = mc.renderBuffers().bufferSource();
        RenderType type = RenderType.entityCutoutNoCull(mc.player.getSkinTextureLocation());
        for (Side side : SIDES) {
            HandPose hand = hands[side.ordinal()];
            if (hand != null) render(mc, event.getPoseStack(), buffers, type, side, hand, cam, center, size.scale);
        }
        buffers.endBatch(type);
    }

    private static void updateHover(PlacedTile focus, long dt) {
        double step = dt / (double) HandPose.HOVER_MS;
        for (Iterator<Map.Entry<PlacedTile, Double>> it = lifts.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            if (entry.getKey().equals(focus)) continue;
            double next = entry.getValue() - step;
            if (next <= 0) it.remove();
            else entry.setValue(next);
        }
        if (focus != null && grab == null) lifts.put(focus, Math.min(1, lifts.getOrDefault(focus, 0.0) + step));
    }

    private static void advance(Side side, HandPose goal, boolean fixed, long dt) {
        int index = side.ordinal();
        HandPose before = hands[index];
        if (before == null && goal == null) return;
        HandPose rest = HandPose.tucked(seat, side);
        if (before == null) before = rest;
        HandPose next = fixed ? goal : before.mix(goal == null ? rest : goal, 1 - Math.exp(-dt / (1000 * AnimTuning.ARM_FOLLOW_TAU)));
        if (goal == null && next.tip().distance(rest.tip()) < .035) {
            hands[index] = null;
            return;
        }
        hands[index] = next;
        showing = true;
    }

    private static void render(Minecraft mc, PoseStack pose, MultiBufferSource buffers, RenderType type,
                               Side side, HandPose hand, Vec3 cam, Vec3 center, float scale) {
        Point tip = hand.tip();
        BlockPos at = BlockPos.containing(center.x + scale * tip.x(), center.y + scale * tip.y(), center.z + scale * tip.z());
        int light = LightTexture.pack(mc.level.getBrightness(LightLayer.BLOCK, at),
                mc.level.getBrightness(LightLayer.SKY, at));
        boolean slim = "slim".equals(mc.player.getModelName());
        boolean sleeve = mc.player.isModelPartShown(side == Side.LEFT
                ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
        pose.pushPose();
        if (DevAutoShot.elbowView()) {
            DevAutoShot.poseElbow(pose, seat, side, hand);
        } else {
            pose.translate(center.x - cam.x, center.y - cam.y, center.z - cam.z);
            pose.scale(scale, scale, scale);
        }
        var matrix = pose.last();
        var vc = buffers.getBuffer(type);
        ArmMesh.Sink sink = (p, n, u, v) -> vc.vertex(matrix.pose(), (float) p.x(), (float) p.y(), (float) p.z())
                .color(255, 255, 255, 255).uv(u / 64, v / 64)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(matrix.normal(), (float) n.x(), (float) n.y(), (float) n.z()).endVertex();
        ArmMesh mesh = new ArmMesh(seat, side, hand, slim);
        mesh.emit(false, sink);
        if (sleeve) mesh.emit(true, sink);
        pose.popPose();
    }
}
