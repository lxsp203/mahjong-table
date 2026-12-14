package mahjong.mc.net;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;

/** 客户端缓存：每个主块坐标一份"我自己的 UI 状态"（D0）。 */
public final class ClientSeatStates {

    private static final Map<BlockPos, ClientboundSeatState> STATES = new HashMap<>();
    private static final Map<BlockPos, Long> UPDATED = new HashMap<>();
    private static BlockPos last;
    private static int version;

    private ClientSeatStates() {
    }

    public static void put(ClientboundSeatState state) {
        if (!state.table.equals(last)) clear();
        ClientboundSeatState old = STATES.put(state.table, state);
        UPDATED.put(state.table, System.currentTimeMillis());
        last = state.table;
        // 倒计时每 0.5 秒都在变，但按钮不变；只让"控制面"变化触发界面重建
        if (old == null || old.controlsDiffer(state)) {
            version++;
        }
    }

    /** 状态是不是还在更新（离桌后服务端不再发，HUD 要自己消失）。 */
    public static boolean fresh(BlockPos table, long millis) {
        Long at = UPDATED.get(table);
        return at != null && System.currentTimeMillis() - at <= millis;
    }

    public static ClientboundSeatState get(BlockPos table) {
        return STATES.get(table);
    }

    /** 最近一次收到状态的桌子（快捷键打开界面用）。 */
    public static BlockPos latest() {
        return last;
    }

    public static int version() {
        return version;
    }

    public static void clear() {
        version++;
        STATES.clear();
        UPDATED.clear();
        last = null;
    }
}
