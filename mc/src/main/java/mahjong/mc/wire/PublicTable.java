package mahjong.mc.wire;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import mahjong.core.Ledger;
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
 * <p><b>结算也是公开的</b>（D4）：真实牌桌上结算要摊在桌面给四家看 —— 谁付谁收、
 * 多少倍、哪些番。所以 {@link Settlement} 也走这条公开通道，而不是新开一个包。
 * 别人的<b>钱包余额</b>仍然只在 {@code ClientboundSeatState} 里发给本人。</p>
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
        /* C2：已经从牌尾（杠补牌）取走几张；两个缺口各长各的 */
        int wallTail,
        int dieA,
        int dieB,
        int startSeat,
        int startStack,
        TableSnapshot.SeatState[] seats,
        int winnerSeat,
        int winTile,
        int[] winnerHand,
        Settlement settlement,
        /* C1：动画事件（见 animSeq / animEvents 的说明） */
        long animSeq,
        int[] animEvents) {

    /**
     * 一条事件在数组里占几个 int：{@code type / seat / kind / from}。
     *
     * <p><b>为什么事件跟公开视图走同一条包</b>：事件和它对应的状态必须原子 ——
     * 分开两条通道就会出现"先收到事件、后收到状态"，动画只能猜。重连时也只会拿到
     * 环里最后几条，客户端靠 {@link #animSeq} 判断该不该播（见 {@code Animator#update}）。</p>
     */
    public static final int EVENT_INTS = 4;

    /**
     * 一局的结算（D4）：局末摊在桌上给四家看。
     *
     * @param reason     为什么结束（和牌 / 流局 / 中止）
     * @param money      真钱局（{@code paid/received/owed} 有意义）还是只记分局（{@code scores} 有意义）
     * @param winner     赢家座位；-1 = 没人和牌
     * @param winTile    和的那张牌；-1 = 没有
     * @param winFrom    点炮的人；-1 = 自摸 / 没和
     * @param multiplier 倍数（流局/中止时为 0）
     * @param parts      倍数明细（"碰碰胡×2" 这种，来自 {@code Scorer}）
     * @param names      四家的名字（按座位索引）
     * @param paid       每家实际付出
     * @param received   每家实际收到
     * @param owed       每家本应付出（截断前）
     * @param scores     只记分模式下每家的得分
     * @param notes      截断 / 按比例分配的说明（规则 40e/40f）
     */
    public record Settlement(
            GameState.EndReason reason,
            boolean money,
            int winner,
            int winTile,
            int winFrom,
            int multiplier,
            String[] parts,
            String[] names,
            int[] paid,
            int[] received,
            int[] owed,
            int[] scores,
            String[] notes) {

        /** 这个座位的净额（收 − 付）。 */
        public int net(int seat) {
            return received[seat] - paid[seat];
        }
    }

    /** 还没开局（桌子刚放下）时的样子。 */
    public static PublicTable initial(int dealerIndex) {
        TableSnapshot s = TableSnapshot.initial(dealerIndex);
        return new PublicTable(0, Seat.of(dealerIndex), GameState.Phase.SELF_ACTION,
                s.wallRemaining(), 0, 1, 1, dealerIndex, 0, s.seats(), -1, -1, null, null, 0,
                new int[0]);
    }

    /**
     * 打过牌、但现在没有牌局的桌子（E1 恢复之后）的样子。
     *
     * <p>局号 / 庄家 / 阶段 / 骰子照实写，牌面全空（牌局本身恢复不了：局中保存按
     * "本局作废"处理）。<b>不能</b>退回 {@link #initial(int)} —— 那个写死"第 0 局、
     * 满牌墙、SELF_ACTION"，客户端会把恢复过的桌子当成刚放下的新桌。</p>
     */
    private static PublicTable restored(Table t) {
        TableSnapshot.SeatState[] seats = new TableSnapshot.SeatState[4];
        for (int i = 0; i < 4; i++) {
            seats[i] = new TableSnapshot.SeatState(0, List.<int[]>of(), new int[0]);
        }
        // 牌局本身不恢复：对外就报"这一局已经结束、没有牌"。桌子的真实阶段
        //（WAITING / SETTLING / CLOSED）走 per-player 的 ClientboundSeatState。
        return new PublicTable(t.handNumber(), t.dealer(), GameState.Phase.ENDED, 0, 0,
                t.dieA(), t.dieB(), t.wallStartSeat(), t.wallStartStack(),
                seats, -1, -1, null, null, t.animSeq(), new int[0]);
    }

    public static PublicTable of(Table t) {
        GameState g = t.game();
        if (g == null) {
            return t.handNumber() == 0 ? initial(t.dealer().index()) : restored(t);
        }
        TableSnapshot.SeatState[] seats = new TableSnapshot.SeatState[4];
        for (Seat s : Seat.values()) {
            seats[s.index()] = new TableSnapshot.SeatState(
                    g.hand(s).concealedTiles(),
                    SnapshotLink.melds(g.hand(s), false),   // 公开视角：别人的暗杠是 -1
                    SnapshotLink.kinds(g.river(s)), g.drawnFor(s) >= 0);
        }
        int winner = g.winner() == null ? -1 : g.winner().index();
        return new PublicTable(t.handNumber(), t.dealer(), g.phase(), g.wall().remaining(),
                g.wall().tailDrawn(),
                t.dieA(), t.dieB(), t.wallStartSeat(), t.wallStartStack(), seats,
                winner, g.winTile(),
                winner < 0 ? null : SnapshotLink.handForDisplay(g.hand(g.winner()), g.winTile()),
                settlementOf(t, g),
                t.animSeq(), encodeEvents(t.recentEvents(4)));
    }

    /**
     * {@link GameEvent} → 扁平 int 数组（4 个一段，旧 → 新）。
     *
     * <p>{@code PASS} 已经在 {@code Table} 里被挡掉了：它没有位移，留着只会让
     * "漏了几条"的差值算错。</p>
     */
    private static int[] encodeEvents(List<mahjong.game.GameEvent> events) {
        int[] out = new int[events.size() * EVENT_INTS];
        int i = 0;
        for (mahjong.game.GameEvent e : events) {
            out[i++] = e.type.ordinal();
            out[i++] = e.seat == null ? -1 : e.seat.index();
            out[i++] = SnapshotLink.publicKind(e);
            out[i++] = e.from == null ? -1 : e.from.index();
        }
        return out;
    }

    /**
     * 把 {@code GameState} 的结算翻成公开数据（D4）。
     *
     * <p>没结束（{@code endReason == NONE}）时返回 null —— 局中不该有结算面板。</p>
     */
    private static Settlement settlementOf(Table t, GameState g) {
        if (g.endReason() == GameState.EndReason.NONE) {
            return null;
        }
        String[] names = new String[4];
        int[] scores = new int[4];
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            names[s.index()] = p == null ? "—" : p.name;
            scores[s.index()] = g.score(s);
        }
        Ledger.Settlement st = g.settlement();
        int[] paid = new int[4];
        int[] received = new int[4];
        int[] owed = new int[4];
        String[] notes;
        if (st != null) {
            System.arraycopy(st.paid, 0, paid, 0, 4);
            System.arraycopy(st.received, 0, received, 0, 4);
            System.arraycopy(st.owed, 0, owed, 0, 4);
            notes = st.notes.toArray(new String[0]);
        } else {
            notes = new String[0];
        }
        String[] parts = g.winResult() == null
                ? new String[0] : g.winResult().parts.toArray(new String[0]);
        return new Settlement(g.endReason(), st != null,
                g.winner() == null ? -1 : g.winner().index(),
                g.winTile(),
                g.winFrom() == null ? -1 : g.winFrom().index(),
                g.winResult() == null ? 0 : g.winResult().multiplier,
                parts, names, paid, received, owed, scores, notes);
    }

    /** 交给 {@code Layout} 的快照：viewer 未知，所以没有"我"的手牌面；赢家的手牌是公开的。 */
    public TableSnapshot snapshot() {
        return new TableSnapshot(seats, wall, -1, null, winnerSeat, winTile, winnerHand, wallTail);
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
        tag.putInt("wallTail", wallTail);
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
        if (settlement != null) {
            tag.put("settle", saveSettlement(settlement));
        }
        // C1：动画事件（ring 里最近几条）+ 最后一条的序号
        tag.putLong("aseq", animSeq);
        tag.putIntArray("aev", animEvents == null ? new int[0] : animEvents);

        ListTag seatsTag = new ListTag();
        for (TableSnapshot.SeatState st : seats) {
            CompoundTag s = new CompoundTag();
            s.putInt("n", st.handCount());
            s.putBoolean("draw", st.hasDraw());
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
            seats[i] = new TableSnapshot.SeatState(s.getInt("n"), melds, s.getIntArray("river"), s.getBoolean("draw"));
        }
        int phase = tag.getInt("phase");
        GameState.Phase[] phases = GameState.Phase.values();
        return new PublicTable(
                tag.getInt("hand"),
                Seat.of(tag.getInt("dealer")),
                phases[Math.floorMod(phase, phases.length)],
                tag.getInt("wall"),
                tag.getInt("wallTail"),
                Math.max(1, tag.getInt("dieA")),
                Math.max(1, tag.getInt("dieB")),
                tag.getInt("startSeat"),
                tag.getInt("startStack"),
                seats,
                tag.getInt("winner") - 1,
                tag.getInt("winTile") - 1,
                tag.contains("winnerHand") ? tag.getIntArray("winnerHand") : null,
                tag.contains("settle", Tag.TAG_COMPOUND) ? loadSettlement(tag.getCompound("settle")) : null,
                tag.getLong("aseq"),
                tag.getIntArray("aev"));
    }

    // ------------------------------------------------------------------
    // 结算的 NBT
    // ------------------------------------------------------------------

    private static CompoundTag saveSettlement(Settlement s) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("reason", s.reason().ordinal());
        tag.putBoolean("money", s.money());
        tag.putInt("winner", s.winner() + 1);
        tag.putInt("winTile", s.winTile() + 1);
        tag.putInt("winFrom", s.winFrom() + 1);
        tag.putInt("mult", s.multiplier());
        tag.put("parts", strings(s.parts()));
        tag.put("names", strings(s.names()));
        tag.putIntArray("paid", s.paid());
        tag.putIntArray("received", s.received());
        tag.putIntArray("owed", s.owed());
        tag.putIntArray("scores", s.scores());
        tag.put("notes", strings(s.notes()));
        return tag;
    }

    private static Settlement loadSettlement(CompoundTag tag) {
        GameState.EndReason[] reasons = GameState.EndReason.values();
        return new Settlement(
                reasons[Math.floorMod(tag.getInt("reason"), reasons.length)],
                tag.getBoolean("money"),
                tag.getInt("winner") - 1,
                tag.getInt("winTile") - 1,
                tag.getInt("winFrom") - 1,
                tag.getInt("mult"),
                strings(tag.getList("parts", Tag.TAG_STRING)),
                padNames(strings(tag.getList("names", Tag.TAG_STRING))),
                pad(tag.getIntArray("paid")),
                pad(tag.getIntArray("received")),
                pad(tag.getIntArray("owed")),
                pad(tag.getIntArray("scores")),
                strings(tag.getList("notes", Tag.TAG_STRING)));
    }

    private static ListTag strings(String[] values) {
        ListTag list = new ListTag();
        for (String v : values) {
            list.add(StringTag.valueOf(v == null ? "" : v));
        }
        return list;
    }

    private static String[] strings(ListTag list) {
        String[] out = new String[list.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = list.getString(i);
        }
        return out;
    }

    private static int[] pad(int[] values) {
        if (values.length == 4) {
            return values;
        }
        int[] out = new int[4];
        System.arraycopy(values, 0, out, 0, Math.min(4, values.length));
        return out;
    }

    private static String[] padNames(String[] values) {
        String[] out = new String[4];
        for (int i = 0; i < 4; i++) {
            out[i] = i < values.length ? values[i] : "—";
        }
        return out;
    }
}
