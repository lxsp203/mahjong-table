package mahjong.mc.anim;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import mahjong.core.Seat;
import mahjong.game.GameEvent;
import mahjong.mc.layout.Layout;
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
    /** 正在推倒的牌（P2.4b）。 */
    private final List<PushMotion> pushes = new ArrayList<>();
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
        pushes.clear();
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
        pushes.clear();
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
        pushes.removeIf(p -> p.done(nowMs));

        int n = AnimEvent.count(packed);
        if (lastSeq == Long.MIN_VALUE) {
            // 首包（刚进世界 / 刚换维度）：只记基线，一条都不播 —— 否则会把环里的旧事件全放一遍
            lastSeq = seq;
            baseline = tiles;
            active.clear();
            pushes.clear();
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
            pushes.clear();
            return;
        }
        if (fresh > AnimTuning.MAX_NEW_EVENTS) {
            snaps++;                                 // 一次来太多条 = 已经积压，直接追上
            baseline = tiles;
            active.clear();
            pushes.clear();
            return;
        }
        List<PlacedTile> prev = baseline;
        baseline = tiles;
        if (prev.isEmpty() || tiles.isEmpty()) {
            active.clear();
            pushes.clear();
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
                pushes.clear();
                continue;
            }
            int beforeMotions = active.size();
            int beforePushes = pushes.size();
            plan(gone, born, e, nowMs);
            built += (active.size() - beforeMotions) + (pushes.size() - beforePushes);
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

    /** 正在推倒的牌（渲染器每帧问一次；包括还没开始的，用来画 pending）。 */
    public List<PushMotion> pushes(long nowMs) {
        if (pushes.isEmpty()) {
            return List.of();
        }
        List<PushMotion> out = null;
        for (PushMotion p : pushes) {
            if (!p.done(nowMs)) {
                if (out == null) {
                    out = new ArrayList<>(pushes.size());
                }
                out.add(p);
            }
        }
        return out == null ? List.of() : out;
    }

    /**
     * 还没开始推、但已经从静态层扣掉的那些牌：这一帧要按**立牌**画出来。
     *
     * <p>没有它，平放的终点从第一帧就被 {@link #hidden} 扣掉，而推倒又还没开始 ——
     * 中间会空出一块；有了它，整手才是"一张接一张"倒下去。</p>
     */
    public List<PlacedTile> pending(long nowMs) {
        List<PlacedTile> out = null;
        for (PushMotion p : pushes) {
            if (!p.started(nowMs) && !p.done(nowMs)) {
                if (out == null) {
                    out = new ArrayList<>(pushes.size());
                }
                out.add(p.source());
            }
        }
        return out == null ? List.of() : out;
    }

    /** 这一帧要"扣掉"的静态牌：终点正在被动画画的那些（飞行的 + 推倒的）。 */
    public Set<PlacedTile> hidden(long nowMs) {
        List<Motion> moving = motions(nowMs);
        List<PushMotion> pushing = pushes(nowMs);
        if (moving.isEmpty() && pushing.isEmpty()) {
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
            for (PushMotion p : pushing) {
                if (p.endsAt(t)) {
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
            case WIN -> win(gone, born, e.seat(), e.kind(), now);
            default -> {
                // DRAW_GAME / ABORT：没有"赢家整手推倒"，保持静态
            }
        }
    }

    /** 摸牌：牌墙那一张 → 手里多出来的那一张。 */
    private void draw(List<PlacedTile> gone, List<PlacedTile> born, int kind,
                      int durMs, double lift, long now) {
        PlacedTile src = first(gone, PlacedTile.Zone.WALL);
        // 手牌从右往左是"副露 → 摸牌位 → 手牌"；摸牌位在列表里是**第一张**手牌
        PlacedTile dst = firstByKind(born, kind, PlacedTile.Zone.HAND);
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
        PlacedTile dst = firstByKind(born, kind, PlacedTile.Zone.HAND);
        if (src == null || dst == null) {
            return;
        }
        active.add(motion(src, dst, durMs, lift, now));
    }

    /**
     * P2.4b：和牌后赢家整手推倒。
     *
     * <p>旧的一手是立牌（{@code face = outward(seat)}），新的一手是平牌（{@code face = UP}）；
     * 两边按牌种配对，从**最左**往**最右**倒（摸牌位/和牌张在最右，最后倒），每张错开
     * {@link AnimTuning#PUSH_STAGGER_MS}。</p>
     *
     * <p>没开始的那些牌由 {@link #pending} 画回立牌，平放的静态终点由 {@link #hidden} 扣掉；
     * 这样才是一张接一张的波浪，而不是整手一瞬间变平。</p>
     */
    private void win(List<PlacedTile> gone, List<PlacedTile> born, int seatIndex,
                     int winKind, long now) {
        if (seatIndex < 0) {
            return;
        }
        PlacedTile.Face own = Layout.outward(seatIndex);
        List<PlacedTile> old = new ArrayList<>();
        for (PlacedTile t : gone) {
            if (t.zone() == PlacedTile.Zone.HAND && t.face() == own) {
                old.add(t);
            }
        }
        List<PlacedTile> flat = new ArrayList<>();
        for (PlacedTile t : born) {
            if (t.zone() == PlacedTile.Zone.HAND && t.face() == PlacedTile.Face.UP) {
                flat.add(t);
            }
        }
        if (old.isEmpty() || flat.isEmpty()) {
            return;
        }
        // 从最左往最右倒（+along = 玩家左手边）；和牌张挪到最后，单独强调。
        flat.sort((a, b) -> Double.compare(along(seatIndex, b), along(seatIndex, a)));
        for (int i = 0; i < flat.size(); i++) {
            if (flat.get(i).kind() == winKind && i != flat.size() - 1) {
                flat.add(flat.remove(i));
                break;
            }
        }
        // 点炮：和牌张本来在牌河里，所以新的一手比旧的立牌多一张。最后一张平牌
        // （和牌张）必须从牌河那张起飞；否则它配不到旧立牌，`take` 返回 null，
        // 结果就是"和牌张第一帧已经平放在手里，其余 13 张才一张张倒"。
        // 自摸时 old 与 flat 等长，没有这一张，走原来的配对。
        PlacedTile riverSource = (winKind >= 0 && old.size() < flat.size())
                ? riverTileFor(gone, winKind) : null;
        for (int i = 0; i < flat.size(); i++) {
            PlacedTile dst = flat.get(i);
            boolean fromRiver = i == flat.size() - 1 && riverSource != null
                    && dst.kind() == winKind;
            PlacedTile src = fromRiver ? riverSource : take(old, dst.kind());
            if (src == null) {
                continue;
            }
            pushes.add(new PushMotion(dst.kind(), src.face(), dst.face(),
                    src.cx(), src.cy(), src.cz(),
                    dst.cx(), dst.cy(), dst.cz(),
                    src.sx(), src.sy(), src.sz(),
                    dst.sx(), dst.sy(), dst.sz(),
                    now + (long) i * AnimTuning.PUSH_STAGGER_MS, AnimTuning.PUSH_MS));
        }
    }

    /**
     * 点炮时从"这一帧消失的牌"里找牌河上的和牌张。
     *
     * <p>牌河是公开信息，所以哪怕观看者看不到赢家的旧手牌（{@code kind = -1}），
     * 这张牌的牌面仍然是对的。找不到同牌种时退回第一张牌河牌 —— 位置仍然在牌河上，
     * 比从手牌带起飞接近事实。</p>
     */
    private static PlacedTile riverTileFor(List<PlacedTile> gone, int winKind) {
        PlacedTile fallback = null;
        for (PlacedTile t : gone) {
            if (t.zone() != PlacedTile.Zone.RIVER) {
                continue;
            }
            if (t.kind() == winKind) {
                return t;
            }
            if (fallback == null) {
                fallback = t;
            }
        }
        return fallback;
    }

    /** 从池子里取一张同牌种的；牌种对不上（暗牌 -1）就退而求其次取第一张。 */
    private static PlacedTile take(List<PlacedTile> pool, int kind) {
        for (int i = 0; i < pool.size(); i++) {
            if (pool.get(i).kind() == kind) {
                return pool.remove(i);
            }
        }
        return pool.isEmpty() ? null : pool.remove(0);
    }

    /** 一张手牌在座位坐标系的「沿桌边」位置（只用到 x/z）。 */
    private static double along(int seat, PlacedTile t) {
        return ArmRig.alongOf(seat, new ArmRig.Point(t.cx(), 0.0, t.cz()));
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

}
