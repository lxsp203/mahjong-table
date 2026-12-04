package mahjong.mc.item;

import java.util.List;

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
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import mahjong.economy.Wallet;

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
 * <p><b>余额的算术在 {@link Wallet} 里</b>（纯 Java，{@code WalletTest} 能验）；这个类只做
 * "NBT ↔ 模型"的适配。<b>NBT 是唯一真相</b>：{@link #readSlot} / {@link #writeSlot} 每次
 * 都重新解析，不做内存副本 —— 界面那边因此可以"写直达"，不会出现"关界面时把托管退款覆盖掉"。</p>
 *
 * <p>只允许<b>主手</b>打开：菜单要靠"主手选中的槽位"在两端定位同一个物品，
 * 副手没法保证一致（见 {@link WalletMenu}）。</p>
 */
public class WalletItem extends Item {

    /** 钱包容量（格数 × 每格 64）。 */
    public static final int CAPACITY = Wallet.CAPACITY;
    /** 一格最多多少。 */
    public static final int PER_SLOT = Wallet.PER_SLOT;
    /** NBT 里存 9 格的键。 */
    private static final String KEY_ITEMS = "Items";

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

    /**
     * 物品提示（D 组）：一句"只收钻石"，Shift 展开容量与托管规则。
     *
     * <p>"入座时整包托管"这条一定要写在物品上 —— 第一次玩的人看到钱包被清空，
     * 第一反应是钱没了。</p>
     */
    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip,
                                TooltipFlag flag) {
        Tips.desc(tooltip, "item.mahjong.wallet.desc");
        Tips.shift(tooltip, "item.mahjong.wallet.more");
        super.appendHoverText(stack, level, tooltip, flag);
    }

    // ------------------------------------------------------------------
    // NBT ↔ 9 格容器
    // ------------------------------------------------------------------

    public static boolean isWallet(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof WalletItem;
    }

    /** 从物品 NBT 读出 9 格容器（**快照**，改它不会影响物品）。 */
    public static SimpleContainer load(ItemStack stack) {
        SimpleContainer container = new SimpleContainer(Wallet.SLOTS);
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(KEY_ITEMS)) {
            container.fromTag(tag.getList(KEY_ITEMS, Tag.TAG_COMPOUND));
        }
        return container;
    }

    /** 把 9 格容器写回物品 NBT。 */
    public static void save(ItemStack stack, SimpleContainer container) {
        stack.getOrCreateTag().put(KEY_ITEMS, container.createTag());
    }

    /** 读某一格（界面"写直达"用：每次都从 NBT 现读，不持有副本）。 */
    public static ItemStack readSlot(ItemStack stack, int slot) {
        return load(stack).getItem(slot);
    }

    /** 写某一格（界面"写直达"用：立刻落 NBT，不存在"关界面时整体覆盖"）。 */
    public static void writeSlot(ItemStack stack, int slot, ItemStack value) {
        SimpleContainer container = load(stack);
        container.setItem(slot, value);
        save(stack, container);
    }

    // ------------------------------------------------------------------
    // 余额（走 Wallet 模型）
    // ------------------------------------------------------------------

    /** 包里的余额。 */
    public static Wallet contents(ItemStack stack) {
        if (!isWallet(stack)) {
            return Wallet.empty();
        }
        SimpleContainer container = load(stack);
        int n = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack s = container.getItem(i);
            if (s.is(Items.DIAMOND)) {
                n += s.getCount();
            }
        }
        return Wallet.of(n);
    }

    /** 钱包里的钻石数。 */
    public static int diamonds(ItemStack stack) {
        return contents(stack).diamonds();
    }

    /** 清空钱包，返回拿走的钻石数（入座托管）。 */
    public static int drain(ItemStack stack) {
        int n = diamonds(stack);
        CompoundTag tag = stack.getTag();
        if (tag != null) {
            tag.remove(KEY_ITEMS);
        }
        return n;
    }

    /** 装进去，返回**没装下**的数量（超出 576 的部分）。 */
    public static int fill(ItemStack stack, int amount) {
        if (!isWallet(stack) || amount <= 0) {
            return Math.max(0, amount);
        }
        Wallet wallet = contents(stack);
        int left = wallet.fill(amount);
        if (left != amount) {
            writeDiamonds(stack, wallet.diamonds());
        }
        return left;
    }

    /** 把 {@code total} 张钻石铺进 9 格（每格最多 64）。 */
    private static void writeDiamonds(ItemStack stack, int total) {
        SimpleContainer container = new SimpleContainer(Wallet.SLOTS);
        int left = Math.max(0, Math.min(Wallet.CAPACITY, total));
        for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
            int put = Math.min(Wallet.PER_SLOT, left);
            container.setItem(i, new ItemStack(Items.DIAMOND, put));
            left -= put;
        }
        save(stack, container);
    }
}
