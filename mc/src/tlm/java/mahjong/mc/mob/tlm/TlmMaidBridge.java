package mahjong.mc.mob.tlm;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;

import net.minecraft.world.entity.LivingEntity;

import mahjong.mc.MahjongMod;
import mahjong.mc.mob.MaidTaskBridge;

/**
 * {@link MaidTaskBridge} 的 TLM 实现。只在 TLM 存在时由 {@code MaidTaskBridge.Holder}
 * 通过反射加载；没有 TLM 时这个类根本不会被加载。
 */
public final class TlmMaidBridge implements MaidTaskBridge {

    public TlmMaidBridge() {
        MahjongMod.LOG.info("[mahjong] TLM 桥已加载（工作模式门控）");
    }

    @Override
    public boolean isMahjongTask(LivingEntity entity) {
        if (!(entity instanceof EntityMaid maid)) {
            return false;
        }
        IMaidTask task = maid.getTask();
        return task != null && MahjongMaidTask.UID.equals(task.getUid());
    }

    @Override
    public boolean setMahjongTask(LivingEntity entity) {
        if (!(entity instanceof EntityMaid maid)) {
            return false;
        }
        return TaskManager.findTask(MahjongMaidTask.UID)
                .map(task -> {
                    maid.setTask(task);
                    return true;
                })
                .orElseGet(() -> {
                    MahjongMod.LOG.warn("[mahjong] 找不到 TLM 任务 {}（扩展未注册？）",
                            MahjongMaidTask.UID);
                    return false;
                });
    }
}
