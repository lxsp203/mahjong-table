package mahjong.mc.item;

import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * 麻将桌的方块物品（D 组）。
 *
 * <p>以前直接用 {@code BlockItem}，物品栏里只有名字。现在换成这个薄子类，只为了
 * {@link #appendHoverText} 能挂上两行提示：一句"怎么用"，Shift 展开"什么条件下能打"。</p>
 *
 * <p>方块本身的行为（放置、破坏、{@code onRemove} 的回滚）一行没动 —— 那在
 * {@code TableBlock} 里，和物品类型无关。</p>
 */
public final class TableItem extends BlockItem {

    public TableItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip,
                                TooltipFlag flag) {
        Tips.desc(tooltip, "item.mahjong.table.desc");
        Tips.shift(tooltip, "item.mahjong.table.more");
        super.appendHoverText(stack, level, tooltip, flag);
    }
}
