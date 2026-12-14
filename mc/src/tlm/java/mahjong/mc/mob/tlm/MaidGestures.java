package mahjong.mc.mob.tlm;

import java.util.ArrayList;
import java.util.HashMap;

import com.github.tartaricacid.touhoulittlemaid.api.event.client.RenderMaidEvent;
import com.github.tartaricacid.touhoulittlemaid.client.animation.inner.IAnimation;
import com.github.tartaricacid.touhoulittlemaid.client.animation.script.ModelRendererWrapper;
import com.github.tartaricacid.touhoulittlemaid.client.model.bedrock.BedrockModel;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.common.MinecraftForge;

import mahjong.mc.client.TableGuests;

/** 在 TLM 自身的姿态求解之后混入两肩角度，模型交给下一个角色之前还原。 */
public final class MaidGestures implements IAnimation<Mob> {
    private final BedrockModel<Mob> model;
    private MaidGestures(BedrockModel<Mob> model) { this.model = model; }
    public static void install() {
        MinecraftForge.EVENT_BUS.addListener(net.minecraftforge.eventbus.api.EventPriority.LOWEST, MaidGestures::renderMaid);
    }
    private static void renderMaid(RenderMaidEvent event) {
        var maid = event.getMaid();
        if (maid.isYsmModel() || !TableGuests.hasArmAction(maid.asEntity())) return;
        // TLM 只在本次事件被接管时使用传回的模型数据。保留当前皮肤和原始动画顺序。
        var models = com.github.tartaricacid.touhoulittlemaid.client.resource.CustomPackLoader.MAID_MODELS;
        String id = maid.getModelId();
        var model = models.getModel(id).orElse(null);
        var info = models.getInfo(id).orElse(null);
        var animations = models.getAnimation(id).orElse(null);
        if (model == null || info == null || animations == null || !model.hasRightArm() || !model.hasLeftArm()) return;
        var data = event.getModelData();
        var combined = new ArrayList<>(animations);
        combined.add(new MaidGestures(model));
        data.setInfo(info);
        data.setModel(model);
        data.setAnimations(combined);
        event.setCanceled(true);
    }

    @Override public void setRotationAngles(float limb, float amount, float age, float yaw, float pitch,
                                            float scale, Mob mob, HashMap<String, ModelRendererWrapper> parts) {
        var pose = TableGuests.arms(mob);
        if (pose == null || pose.weight() == 0 || !mob.getMainHandItem().isEmpty()
                || !mob.getOffhandItem().isEmpty()) return;
        var r = model.getRightArm();
        var l = model.getLeftArm();
        float rx = r.xRot, rz = r.zRot, lx = l.xRot, lz = l.zRot;
        float w = (float)pose.weight();
        r.xRot += w*((float)Math.toRadians(pose.right()) - rx);
        r.zRot += w*((float)Math.toRadians(pose.wave()) - rz);
        l.xRot += w*((float)Math.toRadians(pose.left()) - lx);
        l.zRot += w*((float)Math.toRadians(pose.left() < -90 ? -pose.wave() : -Math.min(25,Math.abs(pose.wave()))*.55) - lz);
        TableGuests.restoreAfterDrawing(mob, () -> {
            r.xRot = rx; r.zRot = rz;
            l.xRot = lx; l.zRot = lz;
        });
    }
}
