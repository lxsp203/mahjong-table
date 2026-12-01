package mahjong.mc.registry;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

import mahjong.mc.MahjongMod;

/** 独立的创造模式物品栏。 */
public final class ModCreativeTabs {

    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MahjongMod.MODID);

    public static final RegistryObject<CreativeModeTab> MAIN = TABS.register("main", () ->
            CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.mahjong"))
                    .icon(() -> new ItemStack(ModBlocks.TABLE_ITEM.get()))
                    .displayItems((params, output) -> {
                        output.accept(ModBlocks.TABLE_ITEM.get());
                        output.accept(ModItems.WALLET.get());
                        output.accept(ModItems.DICE.get());
                    })
                    .build());

    private ModCreativeTabs() {
    }
}
