package mahjong.mc.net;

import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import mahjong.mc.client.ClientSeatPanel;

/**
 * S2C：让这个客户端打开某张桌子的座位面板（真正的 GUI 按钮：开始 / 离开）。
 *
 * <p>为什么不让客户端自己监听 Shift+右键：Forge 的 {@code RightClickBlock} 在单机/联机下
 * 的触发时机不一致，实测服务端先收到交互、面板没有打开。服务端在 {@code leaveByShiftClick}
 * 里直接发这一条包最稳，且不依赖客户端有没有及时收到 {@code ClientboundSeatState}。</p>
 *
 * <p>客户端类只在 {@link DistExecutor} 的 CLIENT 分支里引用，专用服务端不会加载
 * {@code ClientSeatPanel}。</p>
 */
public final class ClientboundOpenSeat {

    public final BlockPos table;

    public ClientboundOpenSeat(BlockPos table) {
        this.table = table;
    }

    public static void encode(ClientboundOpenSeat m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.table);
    }

    public static ClientboundOpenSeat decode(FriendlyByteBuf buf) {
        return new ClientboundOpenSeat(buf.readBlockPos());
    }

    public static void handle(ClientboundOpenSeat m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientSeatPanel.open(m.table)));
        ctx.get().setPacketHandled(true);
    }
}
