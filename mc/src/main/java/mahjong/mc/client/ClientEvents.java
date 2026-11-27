package mahjong.mc.client;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.net.ClientHands;

/**
 * 客户端杂项事件。
 *
 * <p>B1.8：断开连接时把"按主块坐标缓存"的两份数据（公开视图 + 自己手牌）清掉。
 * 它们是 static 的 —— 不清的话，换个世界 / 换台服务器后，同一个坐标上会拿旧牌面画出来。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientEvents {

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        TableBlockEntity.clearClientCache();
        ClientHands.clear();
    }
}
