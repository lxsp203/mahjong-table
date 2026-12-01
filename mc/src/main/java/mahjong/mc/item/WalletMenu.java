package mahjong.mc.item;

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
 * <h2>为什么是"写直达"（P0-E）</h2>
 *
 * <p>以前的做法是：开界面时把物品 NBT 读成一份 {@code SimpleContainer} <b>副本</b>，
 * 关界面（{@code removed()}）时再把副本整体写回，落点还是"<b>那个热键栏槽位里当时装的钱包</b>"。
 * 这带来两个真问题：</p>
 * <ol>
 *   <li><b>退款被覆盖</b>：玩家开着钱包界面被出牌超时踢掉 → 服务端把托管退款写进物品 NBT
 *       → 玩家关界面 → 旧副本整体覆盖 → 退款消失；</li>
 *   <li><b>换包复制</b>：界面开着时把另一个钱包换进那一格，关界面会把 A 的内容写进 B，
 *       而 A 自己的 NBT 还在 —— 100 变 200。</li>
 * </ol>
 *
 * <p>现在：容器直接读写<b>打开时那个 {@link ItemStack} 对象</b>的 NBT（{@link WalletItem#readSlot} /
 * {@link WalletItem#writeSlot}），每次点击立刻落盘。没有副本、没有"关界面时写回"，
 * 上面两类问题在结构上不存在。</p>
 *
 * <p>为什么记"槽位号"进构造函数：原版打开界面只把 menuType 和 id 发给客户端，客户端要靠自己的
 * 背包重建菜单，所以两端都按"主手选中的那一格"找钱包；找到之后立刻换成物品引用，之后与槽位无关。</p>
 */
public class WalletMenu extends ChestMenu {

    /** 打开界面的那一个钱包（物品引用，不随槽位变化）。 */
    private final ItemStack wallet;

    public WalletMenu(int id, Inventory inventory, int slot) {
        this(id, inventory, inventory.getItem(slot));
    }

    private WalletMenu(int id, Inventory inventory, ItemStack wallet) {
        super(ModMenus.WALLET.get(), id, inventory, new WalletContainer(wallet), 1);
        this.wallet = wallet;
        // 把自动生成的槽位换成"只收钻石"的
        for (int i = 0; i < WalletItem.CAPACITY / WalletItem.PER_SLOT; i++) {
            int index = i;
            this.slots.set(i, new Slot(this.getContainer(), index, 8 + i * 18, 18) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return stack.is(Items.DIAMOND);
                }
            });
        }
    }

    @Override
    public boolean stillValid(Player player) {
        // 用的是"这个物品对象还在不在背包里"，不是"这一格还是不是一个钱包" ——
        // 后者在换包时会把内容写错对象（P0-E 的根因）。
        return player.isAlive() && player.getInventory().items.contains(this.wallet);
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        // 每次点击都已经写进 NBT 了，这里不需要（也不应该）再"整体写回"。
    }

    /**
     * 9 格容器：读写都直接落到物品 NBT 上。
     *
     * <p>不做内存副本之后，"外部写入"（托管退款、{@code fill()}）和"界面里的改动"是同一份数据，
     * 谁后写谁生效，不会互相覆盖成中间态。</p>
     */
    private static final class WalletContainer extends SimpleContainer {

        private final ItemStack wallet;

        WalletContainer(ItemStack wallet) {
            super(WalletItem.CAPACITY / WalletItem.PER_SLOT);
            this.wallet = wallet;
        }

        @Override
        public int getContainerSize() {
            return WalletItem.CAPACITY / WalletItem.PER_SLOT;
        }

        @Override
        public ItemStack getItem(int slot) {
            return WalletItem.readSlot(wallet, slot);
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            WalletItem.writeSlot(wallet, slot, stack);
        }

        /**
         * 取走若干张。
         *
         * <p>必须自己实现：{@code SimpleContainer.removeItem} 改的是它内部那个列表，
         * 而这个容器是"活视图"，内部列表永远是空的 —— 不覆写的话，从钱包里往外拿钻石
         * 会静默失败（拿不到，而且不报错）。</p>
         */
        @Override
        public ItemStack removeItem(int slot, int amount) {
            ItemStack current = getItem(slot);
            if (current.isEmpty() || amount <= 0) {
                return ItemStack.EMPTY;
            }
            ItemStack taken = current.split(amount);
            setItem(slot, current);
            return taken;
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            ItemStack current = getItem(slot);
            if (!current.isEmpty()) {
                setItem(slot, ItemStack.EMPTY);
            }
            return current;
        }

        @Override
        public boolean isEmpty() {
            for (int i = 0; i < getContainerSize(); i++) {
                if (!getItem(i).isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public void clearContent() {
            for (int i = 0; i < getContainerSize(); i++) {
                setItem(i, ItemStack.EMPTY);
            }
        }

        @Override
        public void setChanged() {
            // 每次 setItem / removeItem 已经写进 NBT，这里不用再做什么。
        }
    }
}
