package mahjong.mc.link;

import java.util.ArrayList;
import java.util.List;

import mahjong.core.Hand;
import mahjong.core.Meld;
import mahjong.core.Tile;
import mahjong.core.WinChecker;
import mahjong.mc.layout.TableSnapshot;

/** 本人可见的听口。未见数包含对手暗牌，不能用来判断牌墙里有几张。 */
public final class WaitHints {
    public record Out(int kind, int unseen) {}
    public record Result(List<Out> outs, int unseen) {
        public boolean ready() { return unseen > 0; }
    }

    public static final Result NONE = new Result(List.of(), 0);
    private final Result[] discards = new Result[Tile.KIND_COUNT];
    private Result current = NONE;
    private boolean canReady;

    public Result current() { return current; }
    public boolean canReady() { return canReady; }
    public Result afterDiscard(int kind) {
        return kind >= 0 && kind < discards.length && discards[kind] != null ? discards[kind] : NONE;
    }

    public WaitHints(TableSnapshot snapshot) {
        int seat = snapshot.viewerSeat();
        int[] own = snapshot.viewerHand();
        if (seat < 0 || seat >= snapshot.seats().length || own == null || snapshot.winnerSeat() >= 0) return;
        var self = snapshot.seats()[seat];
        int size = own.length + self.melds().size() * 3;
        if (self.handCount() != own.length || (size != 13 && size != 14)) return;

        int[] known = new int[Tile.KIND_COUNT];
        Hand hand = new Hand();
        for (int kind : own) {
            if (kind < 0 || kind >= known.length || ++known[kind] > 4) return;
            hand.add(kind);
        }
        for (var player : snapshot.seats()) {
            for (int k : player.river()) if (k >= 0 && k < known.length) known[k]++;
            for (int[] meld : player.melds()) {
                // 别家的暗杠由四个 -1 表示，不能推断牌种。
                for (int k : meld) if (k >= 0 && k < known.length) known[k]++;
            }
        }
        for (int[] group : self.melds()) {
            if ((group.length != 3 && group.length != 4) || group[0] < 0 || group[0] >= known.length) return;
            // 快照只有张数和牌种。判和只用面子数，不从这里推断杠的来源或计番。
            hand.addMeld(group.length == 3 ? Meld.pong(group[0], null) : Meld.kongExposed(group[0], null));
        }
        if (size == 13) {
            current = evaluate(hand, known);
            return;
        }
        for (int kind : own) {
            if (discards[kind] != null) continue;
            // 弃牌进入牌河，玩家已知的总数不变。
            hand.remove(kind);
            discards[kind] = evaluate(hand, known);
            hand.add(kind);
            canReady |= discards[kind].ready();
        }
    }

    private static Result evaluate(Hand hand, int[] known) {
        var waits = WinChecker.waitingTiles(hand);
        if (waits.isEmpty()) return NONE;
        List<Out> outs = new ArrayList<>();
        int total = 0;
        for (int k = waits.nextSetBit(0); k >= 0; k = waits.nextSetBit(k + 1)) {
            int left = Math.max(0, 4 - known[k]);
            outs.add(new Out(k, left));
            total += left;
        }
        return new Result(List.copyOf(outs), total);
    }
}
