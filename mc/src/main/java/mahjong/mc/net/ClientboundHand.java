package mahjong.mc.net;

import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

/**
 * 服务端 → 客户端：**你这个座位**的手牌。
 *
 * <p>公开视图（{@code wire.PublicTable}）走方块实体 update tag，所有人都一样；
 * 这一条是唯一带牌面的包，也**只发给当事人**。包里只有他那个座位的 13/14 张和副露，
 * 不含别人的任何牌 —— 这是 B1.3 的反作弊边界。</p>
 *
 * <p>{@link #kinds} 已经排好序，并且<b>把刚摸到的那张放在最后</b>：
 * {@code Layout} 把"手牌区最后一个格位"当成摸牌位单独隔开，这样隔开的那张才是真的摸到的牌
 * （以前按 kind 排序，隔开的永远是最大那张 —— 你摸 1 万它摆 9 万）。</p>
 */
public final class ClientboundHand {

    public final BlockPos table;
    /** 这个包是给哪个座位的（0=東 1=南 2=西 3=北）。 */
    public final int seat;
    /** 暗牌，已排序，摸到的那张在最后。 */
    public final int[] kinds;
    /** 自己的副露（暗杠对自己也看得见）。 */
    public final int[][] melds;

    public final long session;
    public final int handNumber;
    public final long seq;
    public final boolean hasDraw;

    public static ClientboundHand forSeat(BlockPos pos, mahjong.game.Table table, mahjong.core.Seat seat) {
        var g = table.game();
        int drawn = g.drawnFor(seat);
        return new ClientboundHand(pos, table.session, table.handNumber(), table.animSeq(), drawn >= 0,
                seat.index(), mahjong.mc.link.SnapshotLink.handForDisplay(g.hand(seat), drawn),
                mahjong.mc.link.SnapshotLink.melds(g.hand(seat), true).toArray(int[][]::new));
    }

    public static ClientboundHand clear(BlockPos pos) {
        return new ClientboundHand(pos, 0, 0, 0, false, -1, new int[0], new int[0][]);
    }

    private ClientboundHand(BlockPos table, long session, int handNumber, long seq, boolean hasDraw,
                            int seat, int[] kinds, int[][] melds) {
        this.session = session;
        this.handNumber = handNumber;
        this.seq = seq;
        this.hasDraw = hasDraw;
        this.table = table;
        this.seat = seat;
        this.kinds = kinds;
        this.melds = melds;
    }

    public static void encode(ClientboundHand m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.table);
        buf.writeLong(m.session);
        buf.writeVarInt(m.handNumber);
        buf.writeVarLong(m.seq);
        buf.writeBoolean(m.hasDraw);
        buf.writeVarInt(m.seat);
        buf.writeVarInt(m.kinds.length);
        for (int k : m.kinds) {
            buf.writeVarInt(k);
        }
        buf.writeVarInt(m.melds.length);
        for (int[] meld : m.melds) {
            buf.writeVarInt(meld.length);
            for (int k : meld) {
                buf.writeVarInt(k);
            }
        }
    }

    public static ClientboundHand decode(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        long session = buf.readLong();
        int hand = buf.readVarInt();
        long seq = buf.readVarLong();
        boolean drawn = buf.readBoolean();
        int seat = buf.readVarInt();
        int[] kinds = new int[buf.readVarInt()];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = buf.readVarInt();
        }
        int[][] melds = new int[buf.readVarInt()][];
        for (int i = 0; i < melds.length; i++) {
            melds[i] = new int[buf.readVarInt()];
            for (int j = 0; j < melds[i].length; j++) {
                melds[i][j] = buf.readVarInt();
            }
        }
        return new ClientboundHand(pos, session, hand, seq, drawn, seat, kinds, melds);
    }

    public static void handle(ClientboundHand m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> ClientHands.put(m));
        ctx.get().setPacketHandled(true);
    }
}
