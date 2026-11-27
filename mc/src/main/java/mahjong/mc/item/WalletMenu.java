package mahjong.mc.item;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import mahjong.mc.registry.ModMenus;

/**
 * 钱包界面：一行 9 格，**只收钻石**。
 *
 * <p>用原版的 {@code ChestMenu} + {@code ContainerScreen} 就够了 —— 槽位同步、拖拽、
 * 快速移动全是原版行为，不需要自己发包，也不需要画 GUI。</p>
 *
 * <p><b>为什么记的是"槽位号"而不是物品引用</b>：原版打开界面只把 menuType 和 id 发给客户端，
 * 客户端要靠自己的背包重建菜单。所以两边都按"主手选中的那一格"去找钱包 ——
 * 这也是 {@link WalletItem} 只允许主手打开的原因（副手没法保证两边取到同一个槽）。</p>
 */
public class WalletMenu extends ChestMenu {

    private final Inventory inventory;
    private final int slot;
    private final SimpleContainer container;

    public WalletMenu(int id, Inventory inventory, int slot) {
        super(ModMenus.WALLET.get(), id, inventory, WalletItem.load(inventory.getItem(slot)), 1);
        this.inventory = inventory;
        this.slot = slot;
        this.container = (SimpleContainer) this.getContainer();
        // 把自动生成的槽位换成"只收钻石"的
        for (int i = 0; i < 9; i++) {
            int index = i;
            this.slots.set(i, new Slot(this.container, index, 8 + i * 18, 18) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return stack.is(Items.DIAMOND);
                }
            });
        }
    }

    /** 关界面时把 9 格写回物品 NBT（两个端都会调到，客户端写的是自己的副本）。 */
    @Override
    public void removed(Player player) {
        super.removed(player);
        ItemStack stack = this.inventory.getItem(this.slot);
        if (stack.getItem() instanceof WalletItem) {
            WalletItem.save(stack, this.container);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return player.isAlive() && this.inventory.getItem(this.slot).getItem() instanceof WalletItem;
    }
}
