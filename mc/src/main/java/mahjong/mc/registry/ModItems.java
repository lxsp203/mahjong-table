package mahjong.mc.registry;

import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import mahjong.mc.MahjongMod;
import mahjong.mc.item.DiceItem;
import mahjong.mc.item.WalletItem;

/** 物品注册（方块物品在 {@link ModBlocks} 里）。 */
public final class ModItems {

    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, MahjongMod.MODID);

    /** 麻将钱包：9 格、只收钻石，右键打开（§14 · 52）。 */
    public static final RegistryObject<Item> WALLET = ITEMS.register("wallet",
            () -> new WalletItem(new Item.Properties()));

    /**
     * 骰子：做麻将桌的材料（1 骰子 + 4 木板），从村民那里买（{@code DiceTrades}）。
     *
     * <p>它只是一个"材料"，不参与掷骰 —— 桌上那两颗是渲染层的，点数由服务端随机。
     * 之所以做成物品，是为了给麻将桌一个**玩家能自己拿到的入口**（在此之前只能创造拿）。
     * D 组起用 {@link DiceItem}：只为了挂两行 tooltip（去哪买、能合什么）。</p>
     */
    public static final RegistryObject<Item> DICE = ITEMS.register("dice",
            () -> new DiceItem(new Item.Properties()));

    private ModItems() {
    }
}
