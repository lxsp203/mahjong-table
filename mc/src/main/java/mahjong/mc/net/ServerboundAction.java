package mahjong.mc.net;

import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.block.TableBlock;
import mahjong.mc.registry.ModBlocks;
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
    /** D3：界面点「入座」。 */
    public static final int INTENT_SIT = 3;

    public final BlockPos table;
    public final int intent;
    private final long session;
    private final int hand;
    private final int action;
    /** 只有 {@link #INTENT_GAME} 有；confirm / leave 为 null。 */
    public final GameState.ActionType type;
    public final int kind;

    private ServerboundAction(BlockPos table, int intent, GameState.ActionType type, int kind,
                              long session, int hand, int action) {
        this.session = session;
        this.hand = hand;
        this.action = action;
        this.table = table;
        this.intent = intent;
        this.type = type;
        this.kind = kind;
    }

    /** 客户端入口。 */
    public static void send(BlockPos table, int intent, GameState.ActionType type, int kind) {
        var state = ClientSeatStates.get(table);
        if (state == null && intent != INTENT_SIT) return;
        ModNetwork.CHANNEL.sendToServer(new ServerboundAction(table, intent, type, kind,
                state == null ? 0 : state.session, state == null ? 0 : state.handNumber,
                state == null ? 0 : state.action));
    }

    public static void encode(ServerboundAction m, FriendlyByteBuf buf) {
        buf.writeBlockPos(m.table);
        buf.writeVarInt(m.intent);
        buf.writeVarInt(m.type == null ? 0 : m.type.ordinal() + 1);
        buf.writeVarInt(m.kind);
        buf.writeLong(m.session);
        buf.writeVarInt(m.hand);
        buf.writeVarInt(m.action);
    }

    public static ServerboundAction decode(FriendlyByteBuf buf) {
        BlockPos table = buf.readBlockPos();
        int intent = buf.readVarInt();
        int typeOrdinal = buf.readVarInt();
        GameState.ActionType[] types = GameState.ActionType.values();
        GameState.ActionType type = typeOrdinal == 0 ? null
                : types[Math.floorMod(typeOrdinal - 1, types.length)];
        int kind = buf.readVarInt();
        return new ServerboundAction(table, intent, type, kind, buf.readLong(), buf.readVarInt(), buf.readVarInt());
    }

    public static void handle(ServerboundAction m, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        ServerPlayer player = context.getSender();
        if (player != null) {
            handleServer(m, player);
        }
        context.setPacketHandled(true);
    }

    /**
     * D3：界面点「入座」。
     *
     * <p>不走右键那条路（{@code ServerTables.interact} 会看潜行状态），所以这里自己补两道闸：
     * 目标必须真的是一张桌子（顺手把非主块坐标归一化成主块）、而且人在 8 格以内 ——
     * 否则一个改包的客户端能坐到任意坐标去。</p>
     */
    private static void handleSit(ServerboundAction msg, ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        var state = level.getBlockState(msg.table);
        if (!state.is(ModBlocks.TABLE.get())) {
            return;
        }
        BlockPos master = TableBlock.masterPos(msg.table, state);
        double dx = player.getX() - (master.getX() + TableBlock.size(state).half);
        double dz = player.getZ() - (master.getZ() + TableBlock.size(state).half);
        if (dx * dx + dz * dz > 64.0) {
            return;                          // 8 格之外：不是"站在桌边入座"
        }
        ServerTables.sitFromUi(player, level, master);
    }

    private static void handleServer(ServerboundAction msg, ServerPlayer player) {
        ServerTables.TableRef seated = ServerTables.tableRefOf(player);
        if (msg.intent == INTENT_SIT) {
            handleSit(msg, player);
            return;
        }
        if (seated == null || !seated.pos().equals(msg.table)) {
            return;
        }
        var driver = ServerTables.driver(seated);
        if (driver == null || driver.table().session != msg.session) return;
        if (msg.intent == INTENT_LEAVE) {
            // 离桌不看维度：人传送到别的维度之后，也该能把自己那张桌子退掉
            ServerTables.leaveByCommand(player);
            return;
        }
        if (!(player.level() instanceof ServerLevel level)
                || !level.dimension().equals(seated.dimension())) {
            return;                          // 跨维度不能直接动牌
        }
        Table table = ServerTables.table(level, seated.pos());
        if (table == null || table.handNumber() != msg.hand || table.seatOf(player.getUUID()) == null) {
            return;
        }
        if (msg.intent == INTENT_CONFIRM) {
            table.confirm(player.getUUID());
            return;
        }
        if (msg.type == null || table.game() == null || table.game().actions().size() != msg.action) {
            return;
        }
        ServerTables.act(player, msg.type, msg.kind);
    }
}
