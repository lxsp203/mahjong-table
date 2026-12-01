package mahjong.mc.server;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import mahjong.game.Table;

/**
 * 一个维度里所有的牌桌：<b>键 = 主块坐标</b>。
 *
 * <p>这是 B1.1 的核心：牌局状态不再挂在 {@code static} 字段上（那样两张桌子会互相踩、
 * 也不跟着存档走），而是挂在 {@link SavedData} 里 —— 跟着维度存档走、按坐标分开，
 * 方块实体退化成渲染句柄。</p>
 *
 * <p><b>E1（v0.5.4 起）存档不再是空的</b>：字段编码在 {@link TableNbt}，存的是
 * {@link Table.Snapshot}（座位 / 模式 / 庄家 / 局号 / 骰子 / 钱包 / 确认）。局中保存时
 * 本局按作废处理（下界说明见 {@link Table.Snapshot}），钱由 {@code PendingStore} 与
 * 座位上的余额共同兜底。</p>
 */
public final class TableStore extends SavedData {

    private static final String NAME = "mahjong_tables";

    private final Map<BlockPos, Table> tables = new HashMap<>();

    private TableStore() {
    }

    public static TableStore get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TableStore::load, TableStore::new, NAME);
    }

    public Table getOrCreate(BlockPos master) {
        BlockPos key = master.immutable();
        Table t = tables.get(key);
        if (t == null) {
            t = new Table(seedFor(key));
            tables.put(key, t);
            setDirty();
        }
        return t;
    }

    public Table get(BlockPos master) {
        return tables.get(master);
    }

    public Table remove(BlockPos master) {
        Table t = tables.remove(master);
        if (t != null) {
            setDirty();
        }
        return t;
    }

    /** 只读视图；遍历时不要改表。 */
    public Map<BlockPos, Table> all() {
        return Collections.unmodifiableMap(tables);
    }

    /**
     * 开发自测用：整体替换表（模拟"重启后从 NBT 读回来"）。
     *
     * <p>生产路径是 {@link #load(CompoundTag)}；这个口子只是让 {@code ServerAutoTest}
     * 能在同一个进程里把"重启"重放一遍，验 {@code restoreSeats} 那段接线。</p>
     */
    public void devReplace(Map<BlockPos, Table> replacement) {
        tables.clear();
        tables.putAll(replacement);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        return TableNbt.save(tables);
    }

    private static TableStore load(CompoundTag tag) {
        TableStore store = new TableStore();
        store.tables.putAll(TableNbt.load(tag));
        return store;
    }

    /** 同一张桌子每次重建都拿到同一副牌墙（但 E1 之前重启会重新开局，所以只是"稳定"。 */
    private static long seedFor(BlockPos p) {
        return p.asLong() * 0x9E3779B97F4A7C15L;
    }
}
