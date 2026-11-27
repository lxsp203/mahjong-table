package mahjong.mc.client;

import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import mahjong.mc.MahjongMod;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.registry.ModMenus;

/** 客户端专用注册（只在物理客户端执行，专用服务器不会加载）。 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {

    private ClientSetup() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlocks.TABLE_BE.get(), TableRenderer::new);
    }

    /** 钱包用原版的一行容器界面（9 格、只收钻石）。1.20.1 没有 RegisterMenuScreensEvent，走 client setup。 */
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() ->
                MenuScreens.register(ModMenus.WALLET.get(), ContainerScreen::new));
    }
}