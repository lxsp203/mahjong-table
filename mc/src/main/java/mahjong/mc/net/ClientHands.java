package mahjong.mc.net;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;

/**
 * 客户端缓存：每个主块坐标一份"我自己的手牌"。
 *
 * <p>只有 {@link ClientboundHand} 会写它，而且服务端只发"你这个座位"的那一份 ——
 * 所以这里永远不会有别人的牌。</p>
 */
public final class ClientHands {

    /** 一份手牌视图。 */
    public record View(int seat, int[] kinds, int[][] melds) {
    }

    private static final Map<BlockPos, View> HANDS = new HashMap<>();

    /** 每收到一个包 +1：渲染缓存用它判断"手牌变了，牌位要重算"。 */
    private static int version;

    private ClientHands() {
    }

    public static void put(ClientboundHand msg) {
        View old = HANDS.put(msg.table, new View(msg.seat, msg.kinds, msg.melds));
        // 只有真的换了牌才 +1：服务端每个动作都会发一次手牌包，不能每次都让界面重建
        if (old == null || old.seat() != msg.seat
                || !Arrays.equals(old.kinds(), msg.kinds)
                || !sameMelds(old.melds(), msg.melds)) {
            version++;
        }
    }

    private static boolean sameMelds(int[][] a, int[][] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!Arrays.equals(a[i], b[i])) {
                return false;
            }
        }
        return true;
    }

    public static int version() {
        return version;
    }

    /** 没有就是 null（旁观者 / 还没收到包）。 */
    public static View get(BlockPos table) {
        return HANDS.get(table);
    }

    public static void clear() {
        HANDS.clear();
    }
}
