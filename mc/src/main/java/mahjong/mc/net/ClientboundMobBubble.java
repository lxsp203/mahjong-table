package mahjong.mc.net;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import mahjong.mc.client.ClientBubbles;

/**
 * S2C：女仆 / 村民头顶的一句聊天气泡（不是聊天栏）。
 *
 * <p>只在“真人出牌”时由服务端触发；客户端自己画气泡，所以不会进聊天栏，
 * 也不会被 E 的静音规则影响。{@code style} 只是配色：0 = 女仆（关心），
 * 1 = 村民（嘴臭）。</p>
 */
public final class ClientboundMobBubble {

    /** 一句话最多多长，防畸形包。 */
    private static final int MAX_LEN = 96;

    public final int entityId;
    public final int style;
    public final String text;

    public ClientboundMobBubble(int entityId, int style, String text) {
        this.entityId = entityId;
        this.style = style;
        this.text = text == null ? "" : text;
    }

    public static void encode(ClientboundMobBubble m, FriendlyByteBuf buf) {
        buf.writeVarInt(m.entityId);
        buf.writeVarInt(m.style);
        buf.writeUtf(m.text, MAX_LEN);
    }

    public static ClientboundMobBubble decode(FriendlyByteBuf buf) {
        return new ClientboundMobBubble(buf.readVarInt(), buf.readVarInt(),
                buf.readUtf(MAX_LEN));
    }

    public static void handle(ClientboundMobBubble m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientBubbles.push(m.entityId, m.style, m.text)));
        ctx.get().setPacketHandled(true);
    }
}
