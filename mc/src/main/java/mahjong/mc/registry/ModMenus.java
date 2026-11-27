package mahjong.mc.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

import mahjong.mc.MahjongMod;
import mahjong.mc.item.WalletMenu;

/** 容器菜单注册。 */
public final class ModMenus {

    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, MahjongMod.MODID);

    /**
     * 钱包界面。客户端重建菜单时只能拿到 menuType + id，所以要靠"主手选中的槽位"
     * 在自己的背包里找到同一个钱包（见 {@link WalletMenu}）。
     */
    public static final RegistryObject<MenuType<WalletMenu>> WALLET = MENUS.register("wallet",
            () -> new MenuType<WalletMenu>(
                    (id, inventory) -> new WalletMenu(id, inventory, inventory.selected),
                    FeatureFlags.VANILLA_SET));

    private ModMenus() {
    }
}
