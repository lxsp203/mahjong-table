package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.registry.ModItems;
import mahjong.mc.server.ServerTables;

/**
 * 开发钩子：{@code run\.item-shot} 存在时，给玩家三个物品并拍两张图 ——
 * <b>手持</b>（第一人称，看物品在手里的样子）和 <b>tooltip</b>（三种物品 + 中英文提示）。
 *
 * <p>它和 {@link DevGuiShot}（六屏）分开，因为这一组验的是"物品"，不是牌桌界面。
 * 拍完自己退出，截图落在 {@code run/screenshots/mahjong-items-*.png}。</p>
 *
 * <p>物品直接塞进快捷栏，不走 {@code /give}：开发环境里没有 OP，也免得依赖命令权限。
 * 客户端那一份也选到 0 号槽，保证第一人称手里拿的就是麻将桌。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class DevItemShot {

    private static final Path FLAG = Path.of(".item-shot");

    /** {@code -1} = 还没启动；{@code >= 0} = 第几 tick。 */
    private static int tick = -1;
    private static int step;
    /** 下一步最早在哪个 tick（截图读上一帧，必须等界面画出来）。 */
    private static int waitUntil;
    private static boolean stopping;

    private DevItemShot() {
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (tick < 0) {
            if (!Files.exists(FLAG)) {
                return;
            }
            MahjongMod.LOG.info("[mahjong] item-shot armed（物品图标 + tooltip）");
            mc.options.pauseOnLostFocus = false;
            tick = 0;
        }
        tick++;
        MinecraftServer server = mc.getSingleplayerServer();
        if (mc.level == null || mc.player == null || server == null) {
            return;
        }
        if (tick < waitUntil) {
            return;
        }
        switch (step) {
            case 0 -> {
                if (tick < 60) {
                    return;                          // 等世界稳定
                }
                give(server);
                mc.player.getInventory().selected = 0;
                // 输入层如果正开着，走 onClose：它会把这次"该你动"标记成已忽略，
                // 12 tick 后拍手持时才不会又被弹回来。
                if (mc.screen instanceof TableInputScreen input) {
                    input.onClose();
                } else {
                    mc.setScreen(null);
                }
                step = 1;
                // 离桌后客户端还会拿旧状态当"坐着"最多 2 秒（fresh 的窗口），
                // 这期间 ArmRenderer 会 cancel 原版手持物；等它过期再拍。
                waitUntil = tick + 50;
            }
            case 1 -> {
                shot(mc, "items-held");
                step = 2;
                waitUntil = tick + 80;               // 等"新配方解锁"的 toast 淡出
            }
            case 2 -> {
                mc.setScreen(new ItemShowcaseScreen());
                step = 3;
                waitUntil = tick + 5;                // 等一帧真正画出界面
            }
            case 3 -> {
                shot(mc, "items-tooltip");
                step = 4;
                waitUntil = tick + 3;
            }
            default -> {
                if (!stopping) {
                    stopping = true;
                    MahjongMod.LOG.info("[mahjong] item-shot：两张拍完，停客户端");
                    mc.stop();
                }
            }
        }
    }

    /** 把三个物品放进快捷栏 0–2（服务端权威的那一份）。 */
    private static void give(MinecraftServer server) {
        if (server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        // 先离桌：坐着的玩家由 ArmRenderer 接管第一人称手（它不画手持物），
        // 站着才能让原版把"手里拿的东西"画出来。
        if (ServerTables.seatedTable(player) != null) {
            ServerTables.leaveByCommand(player);
        }
        player.getInventory().setItem(0, new ItemStack(ModBlocks.TABLE_ITEM.get()));
        player.getInventory().setItem(1, new ItemStack(ModItems.WALLET.get()));
        player.getInventory().setItem(2, new ItemStack(ModItems.DICE.get()));
        player.getInventory().selected = 0;
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        MahjongMod.LOG.info("[mahjong] item-shot：已离桌，三个物品已放进快捷栏 0–2");
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, "mahjong-" + name + ".png",
                mc.getMainRenderTarget(),
                c -> MahjongMod.LOG.info("[mahjong] screenshot {}: {}", name, c.getString()));
    }
}
