package mahjong.mc.net;

import net.minecraft.resources.ResourceLocation;

import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.simple.SimpleChannel;

import mahjong.mc.MahjongMod;

/**
 * 网络通道（D0）：
 * <ul>
 *   <li>S2C：自己的手牌（{@link ClientboundHand}）+ 自己的 UI 状态（{@link ClientboundSeatState}）</li>
 *   <li>C2S：牌桌动作（{@link ServerboundAction}）—— D1 界面点按钮走这条</li>
 * </ul>
 *
 * <p>公开视图不走这里（它挂在方块实体的 update tag 上，原版帮你发），
 * 所以通道上只有必须"按人下发 / 按人上行"的东西。</p>
 *
 * <p><b>协议版本 12</b>：桌边互动、座位和预置短语。
 * 与早期版本不兼容 —— 客户端和服务端的包表必须一致，版本不同直接拒绝连接。</p>
 */
public final class ModNetwork {

    private static final String VERSION = "12";

    public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(new ResourceLocation(MahjongMod.MODID, "main"))
            .networkProtocolVersion(() -> VERSION)
            .clientAcceptedVersions(VERSION::equals)
            .serverAcceptedVersions(VERSION::equals)
            .simpleChannel();

    private static boolean registered;

    private ModNetwork() {
    }

    /** 在 {@code FMLCommonSetupEvent} 里调用（mod bus）。 */
    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        int id = 0;
        CHANNEL.messageBuilder(ClientboundHand.class, id++)
                .encoder(ClientboundHand::encode)
                .decoder(ClientboundHand::decode)
                .consumerMainThread(ClientboundHand::handle)
                .add();
        CHANNEL.messageBuilder(ClientboundSeatState.class, id++)
                .encoder(ClientboundSeatState::encode)
                .decoder(ClientboundSeatState::decode)
                .consumerMainThread(ClientboundSeatState::handle)
                .add();
        CHANNEL.messageBuilder(ServerboundAction.class, id++)
                .encoder(ServerboundAction::encode)
                .decoder(ServerboundAction::decode)
                .consumerMainThread(ServerboundAction::handle)
                .add();
        CHANNEL.messageBuilder(ClientboundOpenSeat.class, id++)
                .encoder(ClientboundOpenSeat::encode)
                .decoder(ClientboundOpenSeat::decode)
                .consumerMainThread(ClientboundOpenSeat::handle)
                .add();
        // E：toast / banner。CHAT 和 ACTION_BAR 走原版 displayClientMessage，不占包。
        CHANNEL.messageBuilder(ClientboundNotice.class, id++)
                .encoder(ClientboundNotice::encode)
                .decoder(ClientboundNotice::decode)
                .consumerMainThread(ClientboundNotice::handle)
                .add();
        // 女仆和村民的动作、气泡及玩家互动。
        CHANNEL.messageBuilder(ClientboundMobBubble.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ClientboundMobBubble::encode)
                .decoder(ClientboundMobBubble::decode)
                .consumerMainThread(ClientboundMobBubble::handle)
                .add();
        CHANNEL.messageBuilder(ClientboundMobBubble.Request.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ClientboundMobBubble.Request::encode)
                .decoder(ClientboundMobBubble.Request::decode)
                .consumerMainThread(ClientboundMobBubble.Request::handle)
                .add();
        CHANNEL.messageBuilder(TableStyleMessages.Open.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TableStyleMessages.Open::encode)
                .decoder(TableStyleMessages.Open::decode)
                .consumerMainThread(TableStyleMessages.Open::handle)
                .add();
        CHANNEL.messageBuilder(TableStyleMessages.Save.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(TableStyleMessages.Save::encode)
                .decoder(TableStyleMessages.Save::decode)
                .consumerMainThread(TableStyleMessages.Save::handle)
                .add();
    }
}
