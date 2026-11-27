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
 * <p><b>B1.1 的 NBT 还是空的</b>：{@link Table} 里的座位、模式、局号、seed、动作序列
 * 都还没写序列化，那是 E1 的事。现在只保证"容器在、表按坐标分开、重启后由方块实体重新登记"。</p>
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

    @Override
    public CompoundTag save(CompoundTag tag) {
        // E1：这里要写每桌的 Table（座位、模式、局号、seed、动作序列）。
        // B1.1 只保证"容器跟着存档走一遍"，重启后由方块实体 onLoad 重新登记一张新桌。
        return tag;
    }

    private static TableStore load(CompoundTag tag) {
        return new TableStore();
    }

    /** 同一张桌子每次重建都拿到同一副牌墙（但 E1 之前重启会重新开局，所以只是"稳定"。 */
    private static long seedFor(BlockPos p) {
        return p.asLong() * 0x9E3779B97F4A7C15L;
    }
}
