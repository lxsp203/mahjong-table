package mahjong.mc.net;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import mahjong.game.GameState;
import mahjong.game.Table;

/**
 * 服务端 → 客户端：**只给本人**的牌桌 UI 状态（D0）。
 *
 * <p>公开视图（{@code PublicTable}）是所有人一样的；这个包补的是“我这一侧”的东西：
 * 我现在能做什么、在等谁、还剩几秒、确认了没有、托管多少。D1 的牌桌界面只靠它 +
 * {@link ClientboundHand} 就能画出来。</p>
 */
public final class ClientboundSeatState {

    public final BlockPos table;
    public final long session;
    public final long seq;
    public final int action;
    public final int handNumber;
    public final int seat;
    public final Table.Phase tablePhase;
    /** 发牌动画还没放完：客户端不要弹输入层，也不显示可点的手牌。 */
    public final boolean presenting;
    public final GameState.Phase gamePhase;
    public final Table.Mode mode;
    public final boolean scoreLocked;
    public final int escrow;
    public final int waitingSeat;
    public final Table.Waiting waitingKind;
    public final int remainingTicks;
    public final boolean confirmed;
    public final boolean allConfirmed;
    /** 服务端认定这个玩家现在可以 `/mahjong start`（OP + 桌子在筹备期/局间）。 */
    public final boolean canStart;
    public final int wall;
    public final List<GameState.Option> options;

    public ClientboundSeatState(BlockPos table, long session, long seq, int action, int handNumber, int seat, Table.Phase tablePhase,
                                boolean presenting, GameState.Phase gamePhase, Table.Mode mode,
                                boolean scoreLocked, int escrow, int waitingSeat,
                                Table.Waiting waitingKind, int remainingTicks, boolean confirmed,
                                boolean allConfirmed, boolean canStart, int wall,
                                List<GameState.Option> options) {
        this.table = table;
        this.session = session;
        this.seq = seq;
        this.action = action;
        this.handNumber = handNumber;
        this.seat = seat;
        this.tablePhase = tablePhase;
        this.presenting = presenting;
        this.gamePhase = gamePhase;
        this.mode = mode;
        this.scoreLocked = scoreLocked;
        this.escrow = escrow;
        this.waitingSeat = waitingSeat;
        this.waitingKind = waitingKind;
        this.remainingTicks = remainingTicks;
        this.confirmed = confirmed;
        this.allConfirmed = allConfirmed;
        this.canStart = canStart;
        this.wall = wall;
        this.options = List.copyOf(options);
    }

    public boolean hasOption(GameState.ActionType type) {
        for (GameState.Option o : options) {
            if (o.type == type) {
                return true;
            }
        }
        return false;
    }

    /** 影响按钮布局/可用性的字段有没有变（倒计时不算）。 */
    public boolean controlsDiffer(ClientboundSeatState o) {
        return o.session != session || o.action != action || o.seq != seq || o.handNumber != handNumber
                || o.seat != seat
                || o.tablePhase != tablePhase
                || o.presenting != presenting
                || o.gamePhase != gamePhase
                || o.waitingSeat != waitingSeat
                || o.waitingKind != waitingKind
                || o.confirmed != confirmed
                || o.allConfirmed != allConfirmed
                || o.canStart != canStart
                || !options.equals(o.options);
    }

    public static void encode(ClientboundSeatState m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.table);
        buf.writeLong(m.session);
        buf.writeVarLong(m.seq);
        buf.writeVarInt(m.action);
        buf.writeVarInt(m.handNumber);
        buf.writeVarInt(m.seat);
        buf.writeVarInt(m.tablePhase.ordinal());
        buf.writeBoolean(m.presenting);
        buf.writeVarInt(m.gamePhase.ordinal());
        buf.writeVarInt(m.mode.ordinal());
        buf.writeBoolean(m.scoreLocked);
        buf.writeVarInt(m.escrow);
        buf.writeVarInt(m.waitingSeat + 1);
        buf.writeVarInt(m.waitingKind.ordinal());
        buf.writeVarInt(m.remainingTicks + 1);
        buf.writeBoolean(m.confirmed);
        buf.writeBoolean(m.allConfirmed);
        buf.writeBoolean(m.canStart);
        buf.writeVarInt(m.wall);
        buf.writeVarInt(m.options.size());
        for (GameState.Option o : m.options) {
            buf.writeVarInt(o.type.ordinal());
            buf.writeVarInt(o.kind);
        }
    }

    public static ClientboundSeatState decode(FriendlyByteBuf buf) {
        BlockPos table = buf.readBlockPos();
        long session = buf.readLong();
        long seq = buf.readVarLong();
        int action = buf.readVarInt();
        int handNumber = buf.readVarInt();
        int seat = buf.readVarInt();
        Table.Phase[] tablePhases = Table.Phase.values();
        GameState.Phase[] gamePhases = GameState.Phase.values();
        Table.Mode[] modes = Table.Mode.values();
        Table.Waiting[] waitings = Table.Waiting.values();
        GameState.ActionType[] types = GameState.ActionType.values();
        Table.Phase tablePhase = tablePhases[Math.floorMod(buf.readVarInt(), tablePhases.length)];
        boolean presenting = buf.readBoolean();
        GameState.Phase gamePhase = gamePhases[Math.floorMod(buf.readVarInt(), gamePhases.length)];
        Table.Mode mode = modes[Math.floorMod(buf.readVarInt(), modes.length)];
        boolean scoreLocked = buf.readBoolean();
        int escrow = buf.readVarInt();
        int waitingSeat = buf.readVarInt() - 1;
        Table.Waiting waitingKind = waitings[Math.floorMod(buf.readVarInt(), waitings.length)];
        int remaining = buf.readVarInt() - 1;
        boolean confirmed = buf.readBoolean();
        boolean allConfirmed = buf.readBoolean();
        boolean canStart = buf.readBoolean();
        int wall = buf.readVarInt();
        int n = buf.readVarInt();
        List<GameState.Option> options = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            GameState.ActionType type = types[Math.floorMod(buf.readVarInt(), types.length)];
            options.add(new GameState.Option(type, buf.readVarInt()));
        }
        return new ClientboundSeatState(table, session, seq, action, handNumber, seat, tablePhase, presenting, gamePhase,
                mode, scoreLocked, escrow, waitingSeat, waitingKind, remaining, confirmed,
                allConfirmed, canStart, wall, options);
    }

    public static void handle(ClientboundSeatState m, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> ClientSeatStates.put(m));
        ctx.get().setPacketHandled(true);
    }
}
