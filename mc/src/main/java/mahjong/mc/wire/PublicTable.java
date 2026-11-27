package mahjong.mc.wire;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.link.SnapshotLink;

/**
 * 一张牌桌的**公开视图**：所有客户端都能看到的那些东西。
 *
 * <p>它是 B1.1 的服务端 → 客户端通道：服务端把 {@link Table} 里"不涉及隐私"的部分
 * 编成 NBT，挂在主块实体的 update tag 上广播。客户端拿到就能画牌墙、牌河、副露、
 * 骰子和开牌墩 —— <b>但看不到任何人的手牌</b>（{@code snapshot()} 里
 * {@code viewerHand = null}、{@code viewerSeat = -1}）。</p>
 *
 * <p>自己那 13 张要等 B1.3 的 per-player 包；这一版宁可"全是牌背"，也不把别人的牌
 * 塞进公开包。</p>
 *
 * <p><b>唯一的例外是摊牌</b>（B1.7）：一局结束后赢家的手牌本来就要亮给所有人看
 * （真实麻将也是推倒摊开），所以 {@code winnerSeat / winTile / winnerHand} 是公开字段。</p>
 *
 * <p><b>为什么在 {@code mc.wire} 而不是 {@code mc.link}</b>：{@code link} 是
 * {@code test-link.bat} 用"不带 Forge 的 javac"编译的纯 Java 守卫，而这个类必须认识
 * Minecraft 的 NBT。放错包会让守卫当场变红（已经踩过一次）。</p>
 */
public record PublicTable(
        int handNumber,
        Seat dealer,
        GameState.Phase phase,
        int wall,
        int dieA,
        int dieB,
        int startSeat,
        int startStack,
        TableSnapshot.SeatState[] seats,
        int winnerSeat,
        int winTile,
        int[] winnerHand) {

    /** 还没开局（桌子刚放下）时的样子。 */
    public static PublicTable initial(int dealerIndex) {
        TableSnapshot s = TableSnapshot.initial(dealerIndex);
        return new PublicTable(0, Seat.of(dealerIndex), GameState.Phase.SELF_ACTION,
                s.wallRemaining(), 1, 1, dealerIndex, 0, s.seats(), -1, -1, null);
    }

    public static PublicTable of(Table t) {
        GameState g = t.game();
        if (g == null) {
            return initial(t.dealer().index());
        }
        TableSnapshot.SeatState[] seats = new TableSnapshot.SeatState[4];
        for (Seat s : Seat.values()) {
            seats[s.index()] = new TableSnapshot.SeatState(
                    g.hand(s).concealedTiles(),
                    SnapshotLink.melds(g.hand(s), false),   // 公开视角：别人的暗杠是 -1
                    SnapshotLink.kinds(g.river(s)));
        }
        int winner = g.winner() == null ? -1 : g.winner().index();
        return new PublicTable(t.handNumber(), t.dealer(), g.phase(), g.wall().remaining(),
                t.dieA(), t.dieB(), t.wallStartSeat(), t.wallStartStack(), seats,
                winner, g.winTile(),
                winner < 0 ? null : SnapshotLink.kinds(g.hand(g.winner())));
    }

    /** 交给 {@code Layout} 的快照：viewer 未知，所以没有"我"的手牌面；赢家的手牌是公开的。 */
    public TableSnapshot snapshot() {
        return new TableSnapshot(seats, wall, -1, null, winnerSeat, winTile, winnerHand);
    }

    // ------------------------------------------------------------------
    // NBT
    // ------------------------------------------------------------------

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("hand", handNumber);
        tag.putInt("dealer", dealer.ordinal());
        tag.putInt("phase", phase.ordinal());
        tag.putInt("wall", wall);
        tag.putInt("dieA", dieA);
        tag.putInt("dieB", dieB);
        tag.putInt("startSeat", startSeat);
        tag.putInt("startStack", startStack);
        // NBT 没有 null：-1 存成 0，读的时候再减回去
        tag.putInt("winner", winnerSeat + 1);
        tag.putInt("winTile", winTile + 1);
        if (winnerHand != null) {
            tag.putIntArray("winnerHand", winnerHand);
        }

        ListTag seatsTag = new ListTag();
        for (TableSnapshot.SeatState st : seats) {
            CompoundTag s = new CompoundTag();
            s.putInt("n", st.handCount());
            s.putIntArray("river", st.river());
            ListTag melds = new ListTag();
            for (int[] m : st.melds()) {
                melds.add(new IntArrayTag(m));
            }
            s.put("melds", melds);
            seatsTag.add(s);
        }
        tag.put("seats", seatsTag);
        return tag;
    }

    public static PublicTable load(CompoundTag tag) {
        TableSnapshot.SeatState[] seats = new TableSnapshot.SeatState[4];
        ListTag seatsTag = tag.getList("seats", Tag.TAG_COMPOUND);
        for (int i = 0; i < 4; i++) {
            CompoundTag s = seatsTag.getCompound(i);
            List<int[]> melds = new ArrayList<>();
            ListTag meldTag = s.getList("melds", Tag.TAG_INT_ARRAY);
            for (int j = 0; j < meldTag.size(); j++) {
                melds.add(meldTag.getIntArray(j));
            }
            seats[i] = new TableSnapshot.SeatState(s.getInt("n"), melds, s.getIntArray("river"));
        }
        int phase = tag.getInt("phase");
        GameState.Phase[] phases = GameState.Phase.values();
        return new PublicTable(
                tag.getInt("hand"),
                Seat.of(tag.getInt("dealer")),
                phases[Math.floorMod(phase, phases.length)],
                tag.getInt("wall"),
                Math.max(1, tag.getInt("dieA")),
                Math.max(1, tag.getInt("dieB")),
                tag.getInt("startSeat"),
                tag.getInt("startStack"),
                seats,
                tag.getInt("winner") - 1,
                tag.getInt("winTile") - 1,
                tag.contains("winnerHand") ? tag.getIntArray("winnerHand") : null);
    }
}
