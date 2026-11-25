package mahjong.mc;

import com.mojang.logging.LogUtils;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

import mahjong.mc.registry.ModBlocks;

/**
 * Mod 入口。
 *
 * <p>这个类刻意保持"薄"：只做注册，不放任何规则判断。
 * 规则全部在 {@code mahjong.core / mahjong.ai / mahjong.game} 里，
 * 牌桌几何在 {@code mahjong.mc.layout} 里（纯数学，无 MC 依赖）。</p>
 */
@Mod(MahjongMod.MODID)
public final class MahjongMod {

    public static final String MODID = "mahjong";
    public static final Logger LOG = LogUtils.getLogger();

    public MahjongMod(FMLJavaModLoadingContext context) {
        IEventBus modBus = context.getModEventBus();

        ModBlocks.BLOCKS.register(modBus);
        ModBlocks.ITEMS.register(modBus);
        ModBlocks.BLOCK_ENTITIES.register(modBus);

        modBus.addListener(this::commonSetup);
        modBus.addListener(this::buildCreativeTabs);

        MinecraftForge.EVENT_BUS.register(this);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        LOG.info("[mahjong] common setup");
    }

    private void buildCreativeTabs(final BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(ModBlocks.TABLE_ITEM.get());
        }
    }
}
