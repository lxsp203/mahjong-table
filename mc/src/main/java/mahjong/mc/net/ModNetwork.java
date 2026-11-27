package mahjong.mc.net;

import net.minecraft.resources.ResourceLocation;

import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import mahjong.mc.MahjongMod;

/**
 * 网络通道：目前只有一条 **服务端 → 客户端** 的"你的手牌"。
 *
 * <p>公开视图不走这里（它挂在方块实体的 update tag 上，原版帮你发），
 * 所以通道上只有必须"按人下发"的东西 —— 也就是牌面。</p>
 */
public final class ModNetwork {

    private static final String VERSION = "1";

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
    }
}
