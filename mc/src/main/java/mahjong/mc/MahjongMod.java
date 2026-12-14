package mahjong.mc;

import com.mojang.logging.LogUtils;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

import mahjong.mc.registry.ModBlocks;
import mahjong.mc.registry.ModCreativeTabs;
import mahjong.mc.registry.ModItems;
import mahjong.mc.registry.ModMenus;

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
        ModItems.ITEMS.register(modBus);
        ModMenus.MENUS.register(modBus);
        mahjong.mc.registry.ModSounds.EVENTS.register(modBus);
        ModCreativeTabs.TABS.register(modBus);

        modBus.addListener(this::commonSetup);

        MinecraftForge.EVENT_BUS.register(this);
    }

    /** /mahjong 命令（B1.5 的命令形式）。 */
    @SubscribeEvent
    public void onRegisterCommands(net.minecraftforge.event.RegisterCommandsEvent event) {
        mahjong.mc.command.MahjongCommand.register(event.getDispatcher());
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        // 网络通道两端都要有（专用服务器也要注册）
        event.enqueueWork(mahjong.mc.net.ModNetwork::register);
        LOG.info("[mahjong] common setup");
    }
}
