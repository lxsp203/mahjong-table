package mahjong.mc.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import org.lwjgl.glfw.GLFW;

import mahjong.mc.MahjongMod;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.registry.ModMenus;

/** 客户端专用注册（只在物理客户端执行，专用服务器不会加载）。 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {

    /** 独立的键名避免旧版 options.txt 中保存的默认 M 继续冲突。 */
    public static final KeyMapping OPEN_TABLE = new KeyMapping(
            "key.mahjong.table_panel", GLFW.GLFW_KEY_O, "key.categories.mahjong");

    public static final KeyMapping INTERACT = new KeyMapping(
            "key.mahjong.interact", GLFW.GLFW_KEY_K, "key.categories.mahjong");

    /** D2：打开平面图（俯视图）的快捷键。 */
    public static final KeyMapping OPEN_MAP = new KeyMapping(
            "key.mahjong.open_map", GLFW.GLFW_KEY_N, "key.categories.mahjong");

    /** D6：理牌 —— 循环切换手牌显示顺序（按牌种 / 字牌优先 / 按张数）。 */
    public static final KeyMapping SORT_HAND = new KeyMapping(
            "key.mahjong.sort_hand", GLFW.GLFW_KEY_R, "key.categories.mahjong");

    /** D3：座位面板（入座 / 离桌）。 */
    public static final KeyMapping SEAT_PANEL = new KeyMapping(
            "key.mahjong.seat_panel", GLFW.GLFW_KEY_J, "key.categories.mahjong");

    private ClientSetup() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN_TABLE);
        event.register(INTERACT);
        event.register(OPEN_MAP);
        event.register(SORT_HAND);
        event.register(SEAT_PANEL);
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlocks.TABLE_BE.get(), TableRenderer::new);
    }

    /** 钱包用原版的一行容器界面（9 格、只收钻石）。1.20.1 没有 RegisterMenuScreensEvent，走 client setup。 */
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(ModMenus.WALLET.get(), ContainerScreen::new);
            if (net.minecraftforge.fml.ModList.get().isLoaded("touhou_little_maid")) {
                try {
                    Class.forName("mahjong.mc.mob.tlm.MaidGestures").getMethod("install").invoke(null);
                } catch (ReflectiveOperationException | LinkageError e) {
                    MahjongMod.LOG.warn("[mahjong] 当前女仆版本只使用通用桌边动作", e);
                }
            }
        });
    }
}