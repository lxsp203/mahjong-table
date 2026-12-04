package mahjong.mc.net;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import mahjong.mc.client.UiNotice;

/**
 * S2C：一条**提示**（E · 聊天栏静音里的 toast / banner）。
 *
 * <p><b>为什么需要单独的包</b>：{@code CHAT} 和 {@code ACTION_BAR} 用原版的
 * {@code displayClientMessage(.., false|true)} 就够了，但那两种都只有"文字"这一个维度。
 * toast 和中央大标题要的是<b>客户端自己画</b>（位置、时长、淡出都由客户端定），
 * 而且它们必须能在<b>没坐在座位上</b>的时候到（比如离桌之后"托管 100 钻已退回"），
 * 所以不能挂在 {@code ClientboundSeatState} 上（那个只发给坐着的人）。</p>
 *
 * <p>包里只有两个字段：通道序号 + 文本。通道用 {@code mahjong.game.NoticeKind} 的序号，
 * 服务端不认识的序号客户端直接丢掉（版本不一致时不至于崩）。</p>
 *
 * <p>客户端类只在 {@link DistExecutor} 的 CLIENT 分支里引用，专用服务端不会加载
 * {@link UiNotice}。</p>
 */
public final class ClientboundNotice {

    /** 一条提示最多多长。服务端自己也不该发长文本；这里是畸形包的最后一道闸。 */
    private static final int MAX_LEN = 160;

    /** {@code mahjong.game.NoticeKind} 的序号（TOAST / BANNER）。 */
    public final int kind;
    public final String text;

    public ClientboundNotice(int kind, String text) {
        this.kind = kind;
        this.text = text == null ? "" : text;
    }

    public static void encode(ClientboundNotice m, FriendlyByteBuf buf) {
        buf.writeVarInt(m.kind);
        buf.writeUtf(m.text, MAX_LEN);
    }

    public static ClientboundNotice decode(FriendlyByteBuf buf) {
        return new ClientboundNotice(buf.readVarInt(), buf.readUtf(MAX_LEN));
    }

    public static void handle(ClientboundNotice m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> UiNotice.push(m.kind, m.text)));
        ctx.get().setPacketHandled(true);
    }
}
