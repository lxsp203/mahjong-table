package mahjong.mc.mob.tlm;

import java.util.List;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitSounds;
import com.mojang.datafixers.util.Pair;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.item.ItemStack;

import mahjong.mc.MahjongMod;
import mahjong.mc.registry.ModBlocks;

/**
 * 「打麻将」工作模式（TLM 任务）。
 *
 * <p>注册由 {@link MahjongMaidExtension} 通过 TLM 的 {@code @LittleMaidExtension}
 * 扫描完成；这个任务本身<b>不做麻将逻辑</b>：它只是让女仆出现在 TLM 的工作模式列表里，
 * 并作为 {@code MobSeats} 的门槛 —— 只有当前任务是 {@link #UID} 的女仆才会被请到牌桌。</p>
 *
 * <p>行为交给 {@code MobSeats}：到座后 {@code setNoAi} 定格；离开座位/拆桌照旧释放。
 * 因此这里不需要脑任务，{@code createBrainTasks} 返回空表；TLM 的核心脑（跟随、看、
 * 移动）仍然在，只是没有这个任务自己的行为。</p>
 */
public final class MahjongMaidTask implements IMaidTask {

    /** 工作模式 ID；TLM 的 {@code getName()} 默认会读 {@code task.mahjong.mahjong}。 */
    public static final ResourceLocation UID = new ResourceLocation(MahjongMod.MODID, "mahjong");

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    /** 工作模式图标：直接用麻将桌物品的 16×16 图标。 */
    @Override
    public ItemStack getIcon() {
        return new ItemStack(ModBlocks.TABLE_ITEM.get());
    }

    /** 用 TLM 自己的女仆 idle 音，不额外做音源。 */
    @Override
    public SoundEvent getAmbientSound(EntityMaid maid) {
        return InitSounds.MAID_IDLE.get();
    }

    /** 任务本身没有脑行为；位置/定格由 MobSeats 负责。 */
    @Override
    public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> createBrainTasks(EntityMaid maid) {
        return List.of();
    }
}
