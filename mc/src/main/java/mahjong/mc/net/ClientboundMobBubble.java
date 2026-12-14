package mahjong.mc.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import mahjong.mc.anim.SeatMotion.Cue;
import mahjong.mc.client.TableGuests;
import mahjong.mc.mob.MobChat;

/** 按桌同步入座名单和动作。只传公开座位和河位，无手牌、候选动作或牌种。 */
public record ClientboundMobBubble(BlockPos table, long session, int hand, List<Actor> actors) {
    public record Actor(int id, UUID uuid, int seat, boolean maid, Cue cue, int focus, int river, String text) {}

    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(table).writeLong(session);
        buf.writeVarInt(hand).writeByte(actors.size());
        for (var a : actors) {
            buf.writeVarInt(a.id).writeUUID(a.uuid).writeByte(a.seat).writeBoolean(a.maid);
            buf.writeEnum(a.cue).writeByte(a.focus).writeByte(a.river);
            buf.writeUtf(a.text, 64);
        }
    }

    public static ClientboundMobBubble decode(FriendlyByteBuf buf) {
        var pos = buf.readBlockPos();
        long session = buf.readLong();
        int hand = buf.readVarInt(), count = buf.readUnsignedByte();
        if (count > 4) throw new IllegalArgumentException("座位超过四个");
        List<Actor> cast = new ArrayList<>(count);
        for (int i = 0; i < count; i++) cast.add(new Actor(buf.readVarInt(), buf.readUUID(),
                buf.readUnsignedByte(), buf.readBoolean(), buf.readEnum(Cue.class),
                buf.readByte(), buf.readByte(), buf.readUtf(64)));
        return new ClientboundMobBubble(pos, session, hand, cast);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> TableGuests.receive(this));
        ctx.get().setPacketHandled(true);
    }

    /** 客户端只能选择预置短语与目标。 */
    public record Request(long session, int seat, UUID target, Cue cue) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeLong(session).writeByte(seat);
            buf.writeUUID(target).writeEnum(cue);
        }
        public static Request decode(FriendlyByteBuf buf) {
            return new Request(buf.readLong(), buf.readUnsignedByte(), buf.readUUID(), buf.readEnum(Cue.class));
        }
        public void handle(Supplier<NetworkEvent.Context> ctx) {
            var sender = ctx.get().getSender();
            if (sender != null && seat < 4 && cue.social()) MobChat.request(sender, this);
            ctx.get().setPacketHandled(true);
        }
    }
}
