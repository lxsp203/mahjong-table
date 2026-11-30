package mahjong.mc.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 托管退款待领表（E1-lite）。
 *
 * <p>座位上的托管金额按 UUID 持久化到主世界存档：</p>
 * <ul>
 *   <li>入座 / 每局结算后：写入当前托管额；</li>
 *   <li>正常离桌 / 被踢：退款成功后删除；</li>
 *   <li>掉线、拆桌、服务器停止：保留记录，下次登录退到钱包。</li>
 * </ul>
 *
 * <p><b>为什么需要它</b>：钱包在入座时被清空，托管只存在 {@code Table.Player.wallet}
 * 里，而 {@code TableStore} 还没有序列化。没有这张表，服务器一停/一崩，座位上的
 * 钻石就跟着内存一起消失。它不恢复牌局，只保证“钱不会凭空没”。</p>
 */
public final class PendingStore extends SavedData {

    private static final String NAME = "mahjong_pending";

    private final Map<UUID, Integer> amounts = new HashMap<>();

    private PendingStore() {
    }

    /** 主世界一份（跨维度共用；UUID 是全局的）。 */
    public static PendingStore get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(PendingStore::load, PendingStore::new, NAME);
    }

    /** 写入/覆盖某个人的待领金额；{@code amount <= 0} 等于删除。 */
    public void set(UUID uuid, int amount) {
        if (uuid == null) {
            return;
        }
        if (amount <= 0) {
            remove(uuid);
            return;
        }
        Integer old = amounts.put(uuid, amount);
        if (old == null || old != amount) {
            setDirty();
        }
    }

    /** 取走并删除；没有记录返回 0。 */
    public int take(UUID uuid) {
        if (uuid == null) {
            return 0;
        }
        Integer value = amounts.remove(uuid);
        if (value == null) {
            return 0;
        }
        setDirty();
        return value;
    }

    public void remove(UUID uuid) {
        if (uuid != null && amounts.remove(uuid) != null) {
            setDirty();
        }
    }

    public int get(UUID uuid) {
        return uuid == null ? 0 : amounts.getOrDefault(uuid, 0);
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Integer> entry : amounts.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putUUID("id", entry.getKey());
            c.putInt("amount", entry.getValue());
            list.add(c);
        }
        tag.put("entries", list);
        return tag;
    }

    private static PendingStore load(CompoundTag tag) {
        PendingStore store = new PendingStore();
        ListTag list = tag.getList("entries", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            if (c.hasUUID("id")) {
                store.amounts.put(c.getUUID("id"), c.getInt("amount"));
            }
        }
        return store;
    }
}
