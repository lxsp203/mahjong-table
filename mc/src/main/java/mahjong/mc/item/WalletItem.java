package mahjong.mc.item;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

/**
 * 麻将钱包（§14 · 52）。
 *
 * <p><b>它就是一个 9 格口袋，只收钻石。</b>9 × 64 = 576 钻，够真钱桌打很久；
 * 余额 = 里面钻石的总数。做成"容器"而不是"一个 NBT 计数"，是为了白拿原版的
 * 槽位同步、拖拽和防复制逻辑 —— 自己维护一个数字反而要把这些重新踩一遍。</p>
 *
 * <p><b>托管（B 方案）</b>：入座时钱包当场清空、余额记到牌桌上；离桌时按余额装回来。
 * 所以打牌期间它是一个<b>空钱包</b> —— 掉了、被抢了、塞进末影箱都只是丢了个空口袋，
 * 钱在桌上等你回来。这也消掉了"钱包里一份、账本里一份"的双份窗口。</p>
 *
 * <p>只允许<b>主手</b>打开：菜单要靠"主手选中的槽位"在两端定位同一个物品，
 * 副手没法保证一致（见 {@link WalletMenu}）。</p>
 */
public class WalletItem extends Item {

    /** 钱包容量（格数 × 每格 64）。 */
    public static final int CAPACITY = 9 * 64;

    public WalletItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResultHolder.pass(stack);
        }
        if (!level.isClientSide) {
            int slot = player.getInventory().selected;
            player.openMenu(new SimpleMenuProvider(
                    (id, inventory, p) -> new WalletMenu(id, inventory, slot),
                    Component.translatable("item.mahjong.wallet")));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    // ------------------------------------------------------------------
    // 余额（9 格容器 ↔ 物品 NBT）
    // ------------------------------------------------------------------

    /** 从物品 NBT 读出 9 格容器。 */
    public static SimpleContainer load(ItemStack stack) {
        SimpleContainer container = new SimpleContainer(9);
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains("Items")) {
            container.fromTag(tag.getList("Items", Tag.TAG_COMPOUND));
        }
        return container;
    }

    /** 把钱包装回物品 NBT。 */
    public static void save(ItemStack stack, SimpleContainer container) {
        stack.getOrCreateTag().put("Items", container.createTag());
    }

    /** 钱包里的钻石数。 */
    public static int diamonds(ItemStack stack) {
        if (!(stack.getItem() instanceof WalletItem)) {
            return 0;
        }
        SimpleContainer container = load(stack);
        int n = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack s = container.getItem(i);
            if (s.is(Items.DIAMOND)) {
                n += s.getCount();
            }
        }
        return n;
    }

    /** 清空钱包，返回拿走的钻石数。 */
    public static int drain(ItemStack stack) {
        int n = diamonds(stack);
        CompoundTag tag = stack.getTag();
        if (tag != null) {
            tag.remove("Items");
        }
        return n;
    }

    /** 装进去，返回**没装下**的数量（超出 576 的部分）。 */
    public static int fill(ItemStack stack, int amount) {
        int left = amount;
        SimpleContainer container = load(stack);
        for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
            ItemStack s = container.getItem(i);
            if (s.isEmpty()) {
                int put = Math.min(64, left);
                container.setItem(i, new ItemStack(Items.DIAMOND, put));
                left -= put;
            } else if (s.is(Items.DIAMOND)) {
                int put = Math.min(s.getMaxStackSize() - s.getCount(), left);
                s.grow(put);
                left -= put;
            }
        }
        save(stack, container);
        return left;
    }
}
