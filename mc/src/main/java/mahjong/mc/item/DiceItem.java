package mahjong.mc.item;

import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * 骰子（D 组）：一个纯材料，不参与掷骰 —— 桌上那两颗是渲染层的，点数由服务端随机。
 *
 * <p>这个子类只为了 tooltip：它是玩家唯一一个"从村民那里买"的入口物品，
 * 不在物品上写一句，没人知道该去找石匠。</p>
 */
public final class DiceItem extends Item {

    public DiceItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip,
                                TooltipFlag flag) {
        Tips.desc(tooltip, "item.mahjong.dice.desc");
        Tips.shift(tooltip, "item.mahjong.dice.more");
        super.appendHoverText(stack, level, tooltip, flag);
    }
}
