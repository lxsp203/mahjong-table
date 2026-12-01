package mahjong.mc.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import mahjong.core.Seat;
import mahjong.game.Table;

/**
 * 牌桌的 NBT 线格式（E1）。
 *
 * <p>{@link TableStore} 的 {@code save/load} 只做容器的转交，真正的字段编码在这里 ——
 * 这样"存档格式"有一份独立的、能单独测的实现（服务端自动验收里就有一项 NBT 往返）。</p>
 *
 * <p>存的全是 {@link Table.Snapshot} 里的东西：座位（UUID / 名字 / 人机 / 钱包 / 得分 /
 * 是否已确认）、模式、庄家、局号、骰子、开牌墩。**不存牌局本身** —— 局中保存时
 * 恢复会按"本局作废、押注退回"处理，理由见 {@link Table.Snapshot}。</p>
 *
 * <p>{@code format} 是存档版本号：以后加字段 / 改语义时先看它，再决定要不要迁移。
 * 读到不认识的高版本时，宁可当空存档（桌子重建、钱由 {@code PendingStore} 兜底），
 * 也不要读出半张桌子。</p>
 */
public final class TableNbt {

    /** 当前格式版本。v1 = E1 的第一个版本。 */
    public static final int FORMAT = 1;

    private static final String KEY_FORMAT = "format";
    private static final String KEY_TABLES = "tables";

    private TableNbt() {
    }

    /** 把"主块坐标 → 牌桌"整张表编成一棵 NBT。 */
    public static CompoundTag save(Map<BlockPos, Table> tables) {
        CompoundTag root = new CompoundTag();
        root.putInt(KEY_FORMAT, FORMAT);
        ListTag list = new ListTag();
        for (Map.Entry<BlockPos, Table> entry : tables.entrySet()) {
            list.add(saveOne(entry.getKey(), entry.getValue()));
        }
        root.put(KEY_TABLES, list);
        return root;
    }

    /** 从 NBT 读回"主块坐标 → 牌桌"。空 / 未知版本返回空表。 */
    public static Map<BlockPos, Table> load(CompoundTag root) {
        Map<BlockPos, Table> out = new HashMap<>();
        if (root == null || !root.contains(KEY_FORMAT)) {
            return out;                       // 旧存档（B1.1 只存了个空容器）
        }
        int format = root.getInt(KEY_FORMAT);
        if (format <= 0 || format > FORMAT) {
            return out;                       // 未来版本：不冒险读
        }
        ListTag list = root.getList(KEY_TABLES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            BlockPos pos = new BlockPos(c.getInt("x"), c.getInt("y"), c.getInt("z"));
            out.put(pos, loadOne(c));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 单桌
    // ------------------------------------------------------------------

    private static CompoundTag saveOne(BlockPos pos, Table table) {
        Table.Snapshot s = table.snapshot();
        CompoundTag c = new CompoundTag();
        c.putInt("x", pos.getX());
        c.putInt("y", pos.getY());
        c.putInt("z", pos.getZ());
        c.putLong("seed", s.seed());
        c.putInt("hand", s.handNumber());
        c.putInt("dealer", s.dealer() == null ? 0 : s.dealer().ordinal());
        c.putInt("mode", s.mode() == null ? Table.Mode.SCORE.ordinal() : s.mode().ordinal());
        c.putBoolean("locked", s.scoreLocked());
        c.putInt("phase", s.phase() == null ? 0 : s.phase().ordinal());
        c.putInt("dieA", s.dieA());
        c.putInt("dieB", s.dieB());
        c.putInt("startSeat", s.wallStartSeat());
        c.putInt("startStack", s.wallStartStack());

        ListTag seats = new ListTag();
        Table.SeatSnapshot[] ss = s.seats();
        for (int i = 0; i < 4; i++) {
            Table.SeatSnapshot p = ss != null && i < ss.length ? ss[i] : null;
            if (p == null) {
                continue;                     // 空座不写；读的时候就是 null
            }
            CompoundTag pc = new CompoundTag();
            pc.putInt("seat", i);
            pc.putInt("id", p.id());
            if (p.uuid() != null) {
                pc.putUUID("uuid", p.uuid());
            }
            pc.putString("name", p.name() == null ? "?" : p.name());
            pc.putBoolean("human", p.human());
            pc.putInt("wallet", p.wallet());
            pc.putInt("score", p.score());
            pc.putBoolean("confirmed", p.confirmed());
            seats.add(pc);
        }
        c.put("seats", seats);
        return c;
    }

    private static Table loadOne(CompoundTag c) {
        Table.SeatSnapshot[] ss = new Table.SeatSnapshot[4];
        ListTag seats = c.getList("seats", Tag.TAG_COMPOUND);
        for (int i = 0; i < seats.size(); i++) {
            CompoundTag pc = seats.getCompound(i);
            int seat = pc.getInt("seat");
            if (seat < 0 || seat >= 4 || ss[seat] != null) {
                continue;
            }
            UUID uuid = pc.hasUUID("uuid") ? pc.getUUID("uuid") : null;
            ss[seat] = new Table.SeatSnapshot(
                    pc.getInt("id"),
                    uuid,
                    pc.getString("name"),
                    pc.getBoolean("human"),
                    pc.getInt("wallet"),
                    pc.getInt("score"),
                    pc.getBoolean("confirmed"));
        }
        Seat[] seatValues = Seat.values();
        Table.Mode[] modes = Table.Mode.values();
        Table.Phase[] phases = Table.Phase.values();
        Table.Snapshot s = new Table.Snapshot(
                c.getLong("seed"),
                c.getInt("hand"),
                seatValues[Math.floorMod(c.getInt("dealer"), seatValues.length)],
                modes[Math.floorMod(c.getInt("mode"), modes.length)],
                c.getBoolean("locked"),
                phases[Math.floorMod(c.getInt("phase"), phases.length)],
                c.getInt("dieA"),
                c.getInt("dieB"),
                c.getInt("startSeat"),
                c.getInt("startStack"),
                ss);
        return Table.restore(s);
    }
}
