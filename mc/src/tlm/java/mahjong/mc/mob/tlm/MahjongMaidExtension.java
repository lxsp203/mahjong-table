package mahjong.mc.mob.tlm;

import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.LittleMaidExtension;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;

import mahjong.mc.MahjongMod;

/**
 * TLM 的扩展入口：TLM 在 {@code FMLCommonSetupEvent} 扫描所有 {@code @LittleMaidExtension}
 * 类，并调用 {@link #addMaidTask(TaskManager)}。我们在这里把「打麻将」注册成工作模式。
 *
 * <p>这个类只存在于 {@code src/tlm/java} source set；没有 TLM jar 时不会编译，
 * 主 jar 仍然能构建/运行（只是没有这个工作模式）。</p>
 */
@LittleMaidExtension
public final class MahjongMaidExtension implements ILittleMaid {

    @Override
    public void addMaidTask(TaskManager manager) {
        manager.add(new MahjongMaidTask());
        MahjongMod.LOG.info("[mahjong] TLM 工作模式已注册：{}", MahjongMaidTask.UID);
    }
}
