package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;

/**
 * 客户端杂项事件。
 *
 * <p>B1.8：断开连接时把"按主块坐标缓存"的两份数据（公开视图 + 自己手牌）清掉。
 * 它们是 static 的 —— 不清的话，换个世界 / 换台服务器后，同一个坐标上会拿旧牌面画出来。</p>
 *
 * <p>D1：{@code M} 打开牌桌界面。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientEvents {

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        TableBlockEntity.clearClientCache();
        ClientHands.clear();
        ClientSeatStates.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) {
            return;
        }
        while (ClientSetup.OPEN_TABLE.consumeClick()) {
            BlockPos table = ClientSeatStates.latest();
            if (table != null) {
                mc.setScreen(new TableScreen(table));
            }
        }
    }
}
