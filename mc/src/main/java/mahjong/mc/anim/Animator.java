package mahjong.mc.anim;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import mahjong.game.GameEvent;
import mahjong.mc.layout.PlacedTile;

/**
 * 把"服务端发来的事件 + 前后两份牌位"变成一串 {@link Motion}。**纯 Java，零 Minecraft 依赖。**
 *
 * <h2>为什么靠"前后 diff"而不是给每张牌编号</h2>
 * <p>牌桌上同一张牌没有身份（{@code Hand} 内部就是计数），加编号要动 {@code Layout} 和 127 项布局自检。
 * 而 {@code Layout} 是纯函数：同一份快照算出来的牌<b>逐位相等</b>，所以"上一帧有、这一帧没有"就是
 * 可靠的消失集合。事件只用来<b>确定语义</b>（这次消失的是"摸"还是"打"），位置一律从 diff 里取。</p>
 *
 * <h2>为什么不按位置配对手牌</h2>
 * <p>手牌是居中排的：13 张 → 14 张时整排会平移半格，于是"每一张手牌"都算消失又出现。所以手牌一律按
 * <b>牌种</b>配对（手牌本来就是 multiset，同种的哪一张都一样）；牌墙/牌河/副露按区域取。</p>
 *
 * <h2>背压</h2>
 * <p>一次刷新里新事件超过 {@link AnimTuning#MAX_NEW_EVENTS} 条、或者序号出现缺口，直接
 * <b>snap</b>（不播动画，回到静态布局）。宁可跳一下，也不补播一串旧动作。</p>
 */
public final class Animator {

    /** 当前这一帧的静态布局（服务端权威）。 */
    private List<PlacedTile> tiles = List.of();
    /**
     * diff 的基准：**上一条"带事件"的视图**的布局。
     *
     * <p>不能用"上一次 update 的布局" —— 公开视图和手牌包是两条包、到达顺序不保证，
     * 中间那一帧会是一半新一半旧的混合布局。拿它当基准，第二次到达时两边的差就只剩一半，
     * 摸牌/打牌会静默地不播（这个坑在写断言时没暴露，读包的发送顺序才看出来）。</p>
     */
    private List<PlacedTile> baseline = List.of();
    /** 正在飞的牌。 */
    private final List<Motion> active = new ArrayList<>();
    /** 已经消费到的最后一个事件序号；{@code Long.MIN_VALUE} = 还没收到过。 */
    private long lastSeq = Long.MIN_VALUE;
    /** 因为漏包/积压而 snap 过几次（调试用）。 */
    private int snaps;
    /** 建过的动画条数（调试用）。 */
    private int built;

    /** 换世界 / 断线时清空。 */
    public void reset() {
        tiles = List.of();
        baseline = List.of();
        active.clear();
        lastSeq = Long.MIN_VALUE;
        snaps = 0;
        built = 0;
    }

    /**
     * 把 diff 基准挪到这一份牌位上，<b>并把事件序号一起吃掉</b>。
     *
     * <p>发牌动画期间墙上的牌一张张少（每帧都在变），但那是发牌动画自己的事：
     * 既不播局中动画，也不该让这几十张"墙少掉的牌"混进第一张摸牌的 diff 里 ——
     * 否则摸牌会从牌墙上一个随便挑的位置起飞。</p>
     *
     * <p>同时把 {@code seq} 记下来：否则发牌结束后第一条视图会一次带好几条新事件，
     * 触发 {@link AnimTuning#MAX_NEW_EVENTS} 的 snap —— 发完牌的第一打就被吞掉了。</p>
     */
    public void rebase(List<PlacedTile> next, long seq) {
        if (next == null) {
            return;
        }
        tiles = next;
        baseline = next;
        active.clear();
        lastSeq = seq;
    }

    /**
     * 收到一份新视图。
     *
     * @param next   这一帧的静态布局（{@code Layout.layout(...)} 的结果）
     * @param seq    最后一个事件的序号（{@code PublicTable.animSeq()}）
     * @param packed 最近几条事件（{@code PublicTable.animEvents()}，4 个 int 一条，旧 → 新）
     * @param nowMs  客户端墙钟（毫秒）
     */
    public void update(List<PlacedTile> next, long seq, int[] packed, long nowMs) {
        tiles = next == null ? List.of() : next;
        active.removeIf(m -> m.done(nowMs));

        int n = AnimEvent.count(packed);
        if (lastSeq == Long.MIN_VALUE) {
            // 首包（刚进世界 / 刚换维度）：只记基线，一条都不播 —— 否则会把环里的旧事件全放一遍
            lastSeq = seq;
            baseline = tiles;
            active.clear();
            return;
        }
        long fresh = seq - lastSeq;
        if (fresh <= 0) {
            return;                                  // 没有新事件：基准不动，等另一半包到齐再算
        }
        lastSeq = seq;
        if (fresh > n) {
            snaps++;                                 // 环里没有那么多条 = 中间漏了
            baseline = tiles;
            active.clear();
            return;
        }
        if (fresh > AnimTuning.MAX_NEW_EVENTS) {
            snaps++;                                 // 一次来太多条 = 已经积压，直接追上
            baseline = tiles;
            active.clear();
            return;
        }
        List<PlacedTile> prev = baseline;
        baseline = tiles;
        if (prev.isEmpty() || tiles.isEmpty()) {
            active.clear();
            return;
        }

        List<PlacedTile> gone = difference(prev, tiles);
        List<PlacedTile> born = difference(tiles, prev);
        int from = n - (int) fresh;
        for (int i = from; i < n; i++) {
            AnimEvent e = AnimEvent.unpack(packed, i);
            if (e == null) {
                continue;
            }
            if (e.type() == GameEvent.Type.HAND_START) {
                // 新的一局：把上一局的残余丢掉。注意是 continue 不是 return —— 同一条视图里
                // 事件可能既带 HAND_START 又带"开局第一打"，return 会把后者一起吞掉。
                active.clear();
                continue;
            }
            int before = active.size();
            plan(gone, born, e, nowMs);
            built += active.size() - before;
        }
    }

    /** 正在飞的牌（渲染器每帧问一次）。 */
    public List<Motion> motions(long nowMs) {
        if (active.isEmpty()) {
            return List.of();
        }
        List<Motion> out = null;
        for (Motion m : active) {
            if (!m.done(nowMs)) {
                if (out == null) {
                    out = new ArrayList<>(active.size());
                }
                out.add(m);
            }
        }
        return out == null ? List.of() : out;
    }

    /** 这一帧要"扣掉"的静态牌：终点正在被动画画的那些。 */
    public Set<PlacedTile> hidden(long nowMs) {
        List<Motion> moving = motions(nowMs);
        if (moving.isEmpty()) {
            return Set.of();
        }
        Set<PlacedTile> out = new HashSet<>();
        for (PlacedTile t : tiles) {
            for (Motion m : moving) {
                if (m.endsAt(t)) {
                    out.add(t);
                    break;
                }
            }
        }
        return out;
    }

    public int snaps() {
        return snaps;
    }

    public int built() {
        return built;
    }

    public long lastSeq() {
        return lastSeq;
    }

    // ------------------------------------------------------------------
    // 逐事件造动画
    // ------------------------------------------------------------------

    private void plan(List<PlacedTile> gone, List<PlacedTile> born, AnimEvent e, long now) {
        switch (e.type()) {
            case DRAW -> draw(gone, born, e.kind(), AnimTuning.DRAW_MS, AnimTuning.LIFT_DRAW, now);
            case DRAW_KONG -> drawKong(gone, born, e.kind(), AnimTuning.DRAW_KONG_MS,
                    AnimTuning.LIFT_DRAW_KONG, now);
            case DISCARD -> discard(gone, born, e.kind(), now);
            case PONG -> meld(gone, born, e.kind(), 2, AnimTuning.MELD_MS, AnimTuning.LIFT_MELD, now);
            case KONG_CONCEALED -> meld(gone, born, e.kind(), 4, AnimTuning.MELD_MS,
                    AnimTuning.LIFT_MELD, now);
            case KONG_EXPOSED -> meld(gone, born, e.kind(), 3, AnimTuning.KONG_MS,
                    AnimTuning.LIFT_MELD, now);
            case KONG_ADDED -> meld(gone, born, e.kind(), 1, AnimTuning.MELD_MS,
                    AnimTuning.LIFT_MELD, now);
            default -> {
                // WIN / DRAW_GAME / ABORT：这一版不做位移（摊牌本来就是静态布局，先直切）
            }
        }
    }

    /** 摸牌：牌墙那一张 → 手里多出来的那一张。 */
    private void draw(List<PlacedTile> gone, List<PlacedTile> born, int kind,
                      int durMs, double lift, long now) {
        PlacedTile src = first(gone, PlacedTile.Zone.WALL);
        // 手牌从右往左是"副露 → 手牌 → 摸牌位"，所以同种牌里取最后一张就是刚摸到的那张
        PlacedTile dst = lastByKind(born, kind, PlacedTile.Zone.HAND);
        if (src == null || dst == null) {
            return;
        }
        active.add(motion(src, dst, durMs, lift, now));
    }

    /**
     * 杠后补牌：从牌墙的**另一端**（尾端）飞过来（C2）。
     *
     * <p>{@link Layout} 现在把尾端的缺口画在 base 前面那一端，所以板面上最后一张墙牌
     * 就是这一张；不能再用 {@link #first(List, PlacedTile.Zone)} —— 那是正常摸牌的那一端。</p>
     */
    private void drawKong(List<PlacedTile> gone, List<PlacedTile> born, int kind,
                          int durMs, double lift, long now) {
        PlacedTile src = last(gone, PlacedTile.Zone.WALL);
        PlacedTile dst = lastByKind(born, kind, PlacedTile.Zone.HAND);
        if (src == null || dst == null) {
            return;
        }
        active.add(motion(src, dst, durMs, lift, now));
    }

    /** 打牌：手里那张 → 牌河新格。 */
    private void discard(List<PlacedTile> gone, List<PlacedTile> born, int kind, long now) {
        PlacedTile dst = first(born, PlacedTile.Zone.RIVER);
        PlacedTile src = firstByKind(gone, kind, PlacedTile.Zone.HAND);
        if (src == null || dst == null) {
            return;
        }
        active.add(motion(src, dst, AnimTuning.DISCARD_MS, AnimTuning.LIFT_DISCARD, now));
    }

    /**
     * 碰 / 杠：手里的（+ 别人牌河里那张）→ 副露带。
     *
     * @param fromHand 从手里走几张（碰 2 / 明杠 3 / 暗杠 4 / 补杠 1）
     */
    private void meld(List<PlacedTile> gone, List<PlacedTile> born, int kind, int fromHand,
                      int durMs, double lift, long now) {
        List<PlacedTile> dsts = byZone(born, PlacedTile.Zone.MELD);
        if (dsts.isEmpty()) {
            return;
        }
        List<PlacedTile> srcs = new ArrayList<>(4);
        List<PlacedTile> hand = byKind(gone, kind, PlacedTile.Zone.HAND);
        for (int i = 0; i < Math.min(fromHand, hand.size()); i++) {
            srcs.add(hand.get(i));
        }
        // 明杠还吃走牌河里那张（碰 / 暗杠 / 补杠没有）
        List<PlacedTile> river = byKind(gone, kind, PlacedTile.Zone.RIVER);
        if (!river.isEmpty() && srcs.size() < dsts.size()) {
            srcs.add(river.get(0));
        }
        if (srcs.isEmpty()) {
            return;
        }
        int count = Math.min(srcs.size(), dsts.size());
        for (int i = 0; i < count; i++) {
            active.add(motion(srcs.get(i), dsts.get(i), durMs, lift, now));
        }
    }

    private static Motion motion(PlacedTile src, PlacedTile dst, int preferredMs, double lift, long now) {
        Motion m = new Motion(dst.kind(), dst.face(),
                src.cx(), src.cy(), src.cz(),
                dst.cx(), dst.cy(), dst.cz(),
                dst.sx(), dst.sy(), dst.sz(),
                now, preferredMs, lift);
        int dur = AnimTuning.duration(m.distance(), preferredMs);
        return dur == preferredMs ? m : new Motion(dst.kind(), dst.face(),
                src.cx(), src.cy(), src.cz(),
                dst.cx(), dst.cy(), dst.cz(),
                dst.sx(), dst.sy(), dst.sz(),
                now, dur, lift);
    }

    // ------------------------------------------------------------------
    // 集合工具
    // ------------------------------------------------------------------

    /** 在 {@code a} 里但不在 {@code b} 里（牌位是 record，逐值相等）。 */
    static List<PlacedTile> difference(List<PlacedTile> a, List<PlacedTile> b) {
        Set<PlacedTile> skip = new HashSet<>(b);
        List<PlacedTile> out = new ArrayList<>();
        for (PlacedTile t : a) {
            if (!skip.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    static List<PlacedTile> byZone(List<PlacedTile> list, PlacedTile.Zone zone) {
        List<PlacedTile> out = new ArrayList<>(4);
        for (PlacedTile t : list) {
            if (t.zone() == zone) {
                out.add(t);
            }
        }
        return out;
    }

    static List<PlacedTile> byKind(List<PlacedTile> list, int kind, PlacedTile.Zone zone) {
        List<PlacedTile> out = new ArrayList<>(4);
        for (PlacedTile t : list) {
            if (t.zone() == zone && (kind < 0 || t.kind() == kind)) {
                out.add(t);
            }
        }
        return out;
    }

    static PlacedTile first(List<PlacedTile> list, PlacedTile.Zone zone) {
        for (PlacedTile t : list) {
            if (t.zone() == zone) {
                return t;
            }
        }
        return null;
    }

    /**
     * 这个区域里**最后一个**牌位（{@link Layout} 的列表是从牌头排到牌尾的）。
     * C2 用它取尾端刚被杠补走的那张。
     */
    static PlacedTile last(List<PlacedTile> list, PlacedTile.Zone zone) {
        for (int i = list.size() - 1; i >= 0; i--) {
            PlacedTile t = list.get(i);
            if (t.zone() == zone) {
                return t;
            }
        }
        return null;
    }

    static PlacedTile firstByKind(List<PlacedTile> list, int kind, PlacedTile.Zone zone) {
        PlacedTile loose = null;
        for (PlacedTile t : list) {
            if (t.zone() != zone) {
                continue;
            }
            if (kind < 0 || t.kind() == kind) {
                return t;
            }
            if (loose == null) {
                loose = t;                       // 牌种对不上（暗杠对别人是 -1）就退而求其次
            }
        }
        return loose;
    }

    /** 同 {@link #firstByKind}，但取最后一个（手牌带里最后一张 = 摸牌位）。 */
    static PlacedTile lastByKind(List<PlacedTile> list, int kind, PlacedTile.Zone zone) {
        PlacedTile loose = null;
        for (int i = list.size() - 1; i >= 0; i--) {
            PlacedTile t = list.get(i);
            if (t.zone() != zone) {
                continue;
            }
            if (kind < 0 || t.kind() == kind) {
                return t;
            }
            if (loose == null) {
                loose = t;
            }
        }
        return loose;
    }
}
