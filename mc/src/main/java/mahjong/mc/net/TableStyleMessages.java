package mahjong.mc.net;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.client.TableStyleScreen;
import mahjong.mc.layout.TableStyle;
import mahjong.mc.server.ServerTables;

/** 编辑以打开时的桌子会话及外观为准，提交时重新核对权限和目标。 */
public final class TableStyleMessages {
    private TableStyleMessages() {}

    public static boolean allowed(ServerPlayer player) {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    public static int openTarget(ServerPlayer player) {
        if (player.pick(6, 1, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && player.level().getBlockEntity(hit.getBlockPos()) instanceof TableBlockEntity part) {
            return open(player, part.masterPos());
        }
        player.sendSystemMessage(Component.literal("请靠近并瞄准一张麻将桌"));
        return 0;
    }

    public static int open(ServerPlayer player, BlockPos master) {
        if (!allowed(player)) return 0;
        var level = player.serverLevel();
        if (level.getBlockEntity(master) instanceof TableBlockEntity be && be.isMaster()) {
            var table = ServerTables.table(level, master);
            if (table != null) {
                ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                        new Open(master, table.session, be.style()));
                return 1;
            }
        }
        player.sendSystemMessage(Component.literal("牌桌尚未就绪，请稍后重试"));
        return 0;
    }

    private static void write(FriendlyByteBuf buf, TableStyle style) {
        buf.writeUtf(style.table(), 16).writeUtf(style.tile(), 16);
    }

    private static TableStyle read(FriendlyByteBuf buf) {
        return new TableStyle(buf.readUtf(16), buf.readUtf(16));
    }

    public record Open(BlockPos master, long session, TableStyle original) {
        public void encode(FriendlyByteBuf buf) {
            buf.writeBlockPos(master).writeLong(session);
            write(buf, original);
        }

        public static Open decode(FriendlyByteBuf buf) {
            return new Open(buf.readBlockPos(), buf.readLong(), read(buf));
        }

        public void handle(Supplier<NetworkEvent.Context> ctx) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> TableStyleScreen.open(this));
            ctx.get().setPacketHandled(true);
        }
    }

    public record Save(Open target, TableStyle next) {
        public void encode(FriendlyByteBuf buf) {
            target.encode(buf);
            write(buf, next);
        }

        public static Save decode(FriendlyByteBuf buf) {
            return new Save(Open.decode(buf), read(buf));
        }

        public void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer player = ctx.get().getSender();
            if (player != null) player.sendSystemMessage(Component.literal(apply(player)));
            ctx.get().setPacketHandled(true);
        }

        private String apply(ServerPlayer player) {
            if (!allowed(player)) return "需要管理员权限才能修改牌桌外观";
            if (!next.valid()) return "无效的牌桌外观";
            var level = player.serverLevel();
            BlockPos pos = target.master();
            if (!pos.closerToCenterThan(player.position(), 10) || !level.hasChunkAt(pos)
                    || !(level.getBlockEntity(pos) instanceof TableBlockEntity be) || !be.isMaster()) {
                return "请回到原来的牌桌旁重新打开设置";
            }
            var table = ServerTables.table(level, pos);
            if (table == null || table.session != target.session() || !be.style().equals(target.original())) {
                return "这张牌桌已发生变化，请重新打开外观设置";
            }
            be.setStyle(next);
            return next.equals(TableStyle.LOCAL) ? "本桌已恢复使用各玩家的个人外观" : "已保存本桌外观，所有玩家可见";
        }
    }
}
