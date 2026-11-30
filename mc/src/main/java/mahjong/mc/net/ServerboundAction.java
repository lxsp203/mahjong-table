package mahjong.mc.net;

import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.server.ServerTables;

/**
 * 客户端 → 服务端：一条牌桌动作（D0）。
 *
 * <p>D1 的界面点手牌/动作按钮走这条，不再拼命令。服务端只认
 * “你这个 UUID 坐的那张桌子”，包里的 {@code table} 对不上就丢弃。</p>
 */
public final class ServerboundAction {

    public static final int INTENT_GAME = 0;
    public static final int INTENT_CONFIRM = 1;
    public static final int INTENT_LEAVE = 2;

    public final BlockPos table;
    public final int intent;
    /** 只有 {@link #INTENT_GAME} 有；confirm / leave 为 null。 */
    public final GameState.ActionType type;
    public final int kind;

    public ServerboundAction(BlockPos table, int intent, GameState.ActionType type, int kind) {
        this.table = table;
        this.intent = intent;
        this.type = type;
        this.kind = kind;
    }

    /** 客户端入口。 */
    public static void send(BlockPos table, int intent, GameState.ActionType type, int kind) {
        ModNetwork.CHANNEL.sendToServer(new ServerboundAction(table, intent, type, kind));
    }

    public static void encode(ServerboundAction m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.table);
        buf.writeVarInt(m.intent);
        buf.writeVarInt(m.type == null ? 0 : m.type.ordinal() + 1);
        buf.writeVarInt(m.kind);
    }

    public static ServerboundAction decode(FriendlyByteBuf buf) {
        BlockPos table = buf.readBlockPos();
        int intent = buf.readVarInt();
        int typeOrdinal = buf.readVarInt();
        GameState.ActionType[] types = GameState.ActionType.values();
        GameState.ActionType type = typeOrdinal == 0 ? null
                : types[Math.floorMod(typeOrdinal - 1, types.length)];
        int kind = buf.readVarInt();
        return new ServerboundAction(table, intent, type, kind);
    }

    public static void handle(ServerboundAction m, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        ServerPlayer player = context.getSender();
        if (player != null) {
            handleServer(m, player);
        }
        context.setPacketHandled(true);
    }

    private static void handleServer(ServerboundAction msg, ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        BlockPos seated = ServerTables.tablePosOf(player);
        if (seated == null || !seated.equals(msg.table)) {
            return;
        }
        Table table = ServerTables.table(level, seated);
        if (table == null) {
            return;
        }
        Seat seat = table.seatOf(player.getUUID());
        if (seat == null) {
            return;
        }
        if (msg.intent == INTENT_CONFIRM) {
            table.confirm(player.getUUID());
            return;
        }
        if (msg.intent == INTENT_LEAVE) {
            ServerTables.leaveByCommand(player);
            return;
        }
        if (msg.type == null) {
            return;
        }
        int wait = ServerTables.readyIn(player);
        if (wait > 0) {
            player.displayClientMessage(Component.literal(
                    "还在发牌，等 " + ((wait + 19) / 20) + " 秒"), false);
            return;
        }
        GameState game = table.game();
        int kind = msg.kind;
        // 响应窗口只有一张牌可选，和 /mahjong 命令一致
        if (game != null && game.phase() == GameState.Phase.RESPONSE
                && msg.type != GameState.ActionType.PASS) {
            kind = game.lastDiscardKind();
        }
        try {
            table.act(seat, msg.type, kind);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            player.displayClientMessage(Component.literal(
                    ex.getMessage() == null ? "这个动作现在不合法" : ex.getMessage()), false);
        }
    }
}
