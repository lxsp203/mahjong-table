package mahjong.mc.net;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;

import mahjong.mc.layout.HandOrder;

/**
 * 客户端缓存：每个主块坐标一份"我自己的手牌"。
 *
 * <p>只有 {@link ClientboundHand} 会写它，而且服务端只发"你这个座位"的那一份 ——
 * 所以这里永远不会有别人的牌。</p>
 *
 * <p><b>理牌（D6）</b>：存进来的顺序会先按当前 {@link HandOrder.Mode} 重排一遍
 * （最后一张 = 摸牌位，不动）。这样 HUD / 输入层 / 平面图 / 3D 手牌**读的是同一份顺序**，
 * 不会出现"界面排好了、桌上还是乱的"。</p>
 */
public final class ClientHands {

    /** 一份手牌视图。 */
    public record View(long session, int hand, long seq, boolean drawn, int seat, int[] kinds, int[][] melds) {
    }

    private static final Map<BlockPos, View> HANDS = new HashMap<>();

    /** 每收到一个包 +1：渲染缓存用它判断"手牌变了，牌位要重算"。 */
    private static int version;

    /** 当前理牌方式（默认按牌种，和服务端顺序一致）。 */
    private static HandOrder.Mode mode = HandOrder.Mode.SUIT;

    private ClientHands() {
    }

    public static void put(ClientboundHand msg) {
        if (msg.seat < 0) {
            clear();
            ClientSeatStates.clear();
            return;
        }
        View old = HANDS.get(msg.table);
        if (old != null && old.session == msg.session && old.seq > msg.seq) return;
        HANDS.clear(); // 一名玩家只能坐一桌
        int[] ordered = HandOrder.apply(msg.kinds, mode, msg.hasDraw);
        HANDS.put(msg.table, new View(msg.session, msg.handNumber, msg.seq, msg.hasDraw, msg.seat, ordered, msg.melds));
        // 只有真的换了牌才 +1：服务端每个动作都会发一次手牌包，不能每次都让界面重建
        if (old == null || old.session != msg.session || old.hand != msg.handNumber || old.seat() != msg.seat
                || !Arrays.equals(old.kinds(), ordered)
                || !sameMelds(old.melds(), msg.melds)) {
            version++;
        }
    }

    /** 当前理牌方式。 */
    public static HandOrder.Mode mode() {
        return mode;
    }

    /**
     * 循环切换理牌方式：按牌种 → 字牌优先 → 按张数 → 按牌种…
     *
     * <p>已经收到的手牌会就地重排并 +1 版本号，输入层 / 渲染缓存在下一拍自己重建。</p>
     *
     * @return 切换后的方式（调用方拿去提示）
     */
    public static HandOrder.Mode cycleMode() {
        HandOrder.Mode[] all = HandOrder.Mode.values();
        mode = all[(mode.ordinal() + 1) % all.length];
        HANDS.replaceAll((pos, view) ->
                new View(view.session, view.hand, view.seq, view.drawn, view.seat(),
                        HandOrder.apply(view.kinds(), mode, view.drawn), view.melds()));
        version++;
        return mode;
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
        version++;
        HANDS.clear();
    }
}
