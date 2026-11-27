package mahjong.mc.registry;

import net.minecraft.world.item.Item;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import mahjong.mc.MahjongMod;
import mahjong.mc.item.WalletItem;

/** 物品注册（方块物品在 {@link ModBlocks} 里）。 */
public final class ModItems {

    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, MahjongMod.MODID);

    /** 麻将钱包：9 格、只收钻石，右键打开（§14 · 52）。 */
    public static final RegistryObject<Item> WALLET = ITEMS.register("wallet",
            () -> new WalletItem(new Item.Properties()));

    private ModItems() {
    }
}
