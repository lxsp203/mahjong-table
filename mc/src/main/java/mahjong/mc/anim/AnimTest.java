package mahjong.mc.anim;

import java.util.ArrayList;
import java.util.List;

import mahjong.game.GameEvent;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableSnapshot;

/**
 * 动画的离线自检（C1）。
 *
 * <p>守的是"看得对不对"里<b>能算</b>的那一半：起点/终点必须等于布局给的槽位、牌数不能丢、
 * 速度不能离谱、漏包必须 snap。手感（时长、弧线、手臂姿势）不在这一层，只能进游戏看。</p>
 */
public final class AnimTest {

    private static int total;
    private static int failed;

    public static void main(String[] args) {
        draw();
        discard();
        pong();
        splitPackets();
        rebaseConsumesSeq();
        backpressure();
        dealWall();
        System.out.println("动画自检项：" + total + "，失败：" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    /**
     * 发牌动画期间墙上的张数（缺口）：掷骰时满环、发牌时一张张减、发完等于服务端给的数。
     *
     * <p>2026-12-01 实机报的 bug：掷骰那两秒缺口就已经是满的。根因是 {@code ticks <= 0}
     * 被当成"发完了"，直接返回最终张数。</p>
     */
    private static void dealWall() {
        System.out.println("[A6] 发牌期间墙上的张数（缺口）");
        int fin = 83;
        check(DealPlan.wallDuringDeal(fin, -45f) == 136, "掷骰时是满环 136（实际 "
                + DealPlan.wallDuringDeal(fin, -45f) + "）");
        check(DealPlan.wallDuringDeal(fin, -0.01f) == 136, "发牌第 0 帧仍是 136");
        check(DealPlan.wallDuringDeal(fin, 0.01f) == 135, "飞出第一张 → 135");
        check(DealPlan.wallDuringDeal(fin, 26f) == 136 - 27, "飞到一半 → 109（缺口 27）");
        check(DealPlan.wallDuringDeal(fin, DealPlan.TOTAL_TICKS) == fin,
                "发完 → 83（缺口 53）");

        // 单调不增，而且正好少 53 张
        int prev = Integer.MAX_VALUE;
        boolean monotone = true;
        for (float t = -DealPlan.ROLL_TICKS; t <= DealPlan.TOTAL_TICKS + 2; t += 0.25f) {
            int n = DealPlan.wallDuringDeal(fin, t);
            if (n > prev) {
                monotone = false;
            }
            prev = n;
        }
        check(monotone, "整段时间里张数单调不增（不会跳回满环）");
        check(DealPlan.wallDuringDeal(fin, -DealPlan.ROLL_TICKS)
                        - DealPlan.wallDuringDeal(fin, DealPlan.TOTAL_TICKS) == DealPlan.DEALT,
                "一共正好少 53 张");
    }

    // ------------------------------------------------------------------

    /** 摸牌：墙上一张 → 手里多出来的那张。 */
    private static void draw() {
        System.out.println("[A1] 摸牌");
        TableSnapshot before = snap(13, 83, hand(13));
        TableSnapshot after = snap(14, 82, hand(14));
        List<PlacedTile> a = Layout.layout(before);
        List<PlacedTile> b = Layout.layout(after);

        Animator an = new Animator();
        an.update(a, 5, new int[0], 0);                       // 基线：首包不播
        check(an.motions(0).isEmpty(), "首包不播动画");

        an.update(b, 6, packed(GameEvent.Type.DRAW, 0, 13), 1000);
        List<Motion> ms = an.motions(1001);
        check(ms.size() == 1, "摸一张 = 一条动画（实际 " + ms.size() + "）");
        if (ms.isEmpty()) {
            return;
        }
        Motion m = ms.get(0);
        PlacedTile wallTile = at(a, m.fx(), m.fy(), m.fz());
        check(wallTile != null && wallTile.zone() == PlacedTile.Zone.WALL,
                "起点是牌墙上的那张（实际 " + wallTile + "）");
        PlacedTile handTile = at(b, m.tx(), m.ty(), m.tz());
        check(handTile != null && handTile.zone() == PlacedTile.Zone.HAND,
                "终点是自己手牌带上那张（实际 " + handTile + "）");
        check(handTile != null && handTile.kind() == 13, "牌面用的是终点那张（13）");
        check(m.speed() <= AnimTuning.MAX_SPEED,
                String.format("速度 %.2f 格/秒 不超过上限 %.1f", m.speed(), AnimTuning.MAX_SPEED));

        // 端点：t=0 在起点、t=末在终点
        check(near(m.x(1000), m.fx()) && near(m.y(1000), m.fy()) && near(m.z(1000), m.fz()),
                "t=0 时位置等于起点");
        long end = 1000 + m.durMs();
        check(near(m.x(end), m.tx()) && near(m.y(end), m.ty()) && near(m.z(end), m.tz()),
                "t=末时位置等于终点");

        // 飞行中的牌要把静态布局里的终点那张扣掉，否则会重影
        check(an.hidden(1001).size() == 1, "终点那张被静态层扣掉（防重影）");

        // 播完之后不再返回
        check(an.motions(end + 1).isEmpty(), "播完就不再有动画");
    }

    /** 打牌：手里那张 → 牌河新格。 */
    private static void discard() {
        System.out.println("[A2] 打牌");
        TableSnapshot before = snap(14, 82, hand(14));
        TableSnapshot after = new TableSnapshot(
                new TableSnapshot.SeatState[] {
                        new TableSnapshot.SeatState(13, List.of(), new int[] {5}),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13)},
                82, 0, without(hand(14), 5));

        Animator an = new Animator();
        an.update(Layout.layout(before), 1, new int[0], 0);
        an.update(Layout.layout(after), 2, packed(GameEvent.Type.DISCARD, 0, 5), 500);

        List<Motion> ms = an.motions(501);
        check(ms.size() == 1, "打一张 = 一条动画（实际 " + ms.size() + "）");
        if (ms.isEmpty()) {
            return;
        }
        Motion m = ms.get(0);
        PlacedTile river = null;
        for (PlacedTile t : Layout.layout(after)) {
            if (t.zone() == PlacedTile.Zone.RIVER) {
                river = t;
            }
        }
        check(river != null && m.endsAt(river), "落点是牌河里那一格");
        check(m.kind() == 5, "牌面是打出去的那张（5）");
    }

    /** 碰：手里两张 + 别人牌河一张 → 副露带三张。 */
    private static void pong() {
        System.out.println("[A3] 碰");
        int k = 7;
        TableSnapshot before = new TableSnapshot(
                new TableSnapshot.SeatState[] {
                        new TableSnapshot.SeatState(13, List.of(), new int[0]),
                        new TableSnapshot.SeatState(13, List.of(), new int[] {k}),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13)},
                60, 0, withPair(hand(13), k));

        TableSnapshot after = new TableSnapshot(
                new TableSnapshot.SeatState[] {
                        new TableSnapshot.SeatState(11, List.of(new int[] {k, k, k}), new int[0]),
                        new TableSnapshot.SeatState(13, List.of(), new int[0]),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13)},
                60, 0, without(without(withPair(hand(13), k), k), k));

        Animator an = new Animator();
        an.update(Layout.layout(before), 1, new int[0], 0);
        an.update(Layout.layout(after), 2, packed(GameEvent.Type.PONG, 0, k), 500);

        List<Motion> ms = an.motions(501);
        check(ms.size() == 3, "碰 = 三条动画（实际 " + ms.size() + "）");
        int meldEnds = 0;
        for (Motion m : ms) {
            for (PlacedTile t : Layout.layout(after)) {
                if (m.endsAt(t) && t.zone() == PlacedTile.Zone.MELD) {
                    meldEnds++;
                    break;
                }
            }
        }
        check(meldEnds == ms.size(), "全部落到副露带（实际 " + meldEnds + "）");
    }

    /**
     * 两条包分先后到：手牌包先到（手已更新、牌墙还没变），公开视图后到（墙也变了）。
     *
     * <p>这时候 "<b>上一次 update 的布局</b>" 会是半新半旧的混合状态。如果拿它当 diff 基准，
     * 第二次到达时差集就只剩牌墙那一半，摸牌动画会静默消失 —— 所以要拿"上一条带事件的视图"当基准。</p>
     */
    private static void splitPackets() {
        System.out.println("[A5] 手牌包与公开视图分先后到");
        TableSnapshot oldState = snap(13, 83, hand(13));
        TableSnapshot halfNew = snap(14, 83, hand(14));    // 手已到、墙还没到
        TableSnapshot fullNew = snap(14, 82, hand(14));    // 墙也到了，并带上事件

        Animator an = new Animator();
        an.update(Layout.layout(oldState), 1, new int[0], 0);
        an.update(Layout.layout(halfNew), 1, new int[0], 16);
        check(an.motions(17).isEmpty(), "半新状态不播（没有新事件）");

        an.update(Layout.layout(fullNew), 2, packed(GameEvent.Type.DRAW, 0, 13), 32);
        check(an.motions(33).size() == 1,
                "另一半到齐后照常播一条（实际 " + an.motions(33).size() + "）");
    }

    /**
     * 发牌期间的 rebase：墙一张张少不算事件，但**必须把序号吃掉**，
     * 否则发完牌的第一打会因为"一次来好几条"被 snap 吞掉。
     */
    private static void rebaseConsumesSeq() {
        System.out.println("[A7] 发牌期间 rebase 要吃掉序号");
        TableSnapshot beforeDeal = snap(13, 83, hand(13));
        TableSnapshot afterDeal = snap(14, 82, hand(14));     // 发完牌：手多一张、墙少一张
        TableSnapshot afterDraw = snap(15, 81, hand(15));     // 发完牌后的第一条事件：又摸一张

        Animator an = new Animator();
        an.update(Layout.layout(beforeDeal), 1, new int[0], 0);   // 进世界：基线
        // 发牌：墙每帧在变，序号停在 1（HAND_START）
        an.rebase(Layout.layout(beforeDeal), 1);
        an.rebase(Layout.layout(afterDeal), 1);

        // 发牌结束后的第一条事件：序号 2，应该正常播
        an.update(Layout.layout(afterDraw), 2, packed(GameEvent.Type.DRAW, 0, 14), 100);
        check(an.motions(101).size() == 1, "发完牌的第一条事件照常播（实际 "
                + an.motions(101).size() + "）");
        check(an.snaps() == 0, "没有触发 snap（实际 " + an.snaps() + "）");
    }

    /** 背压：首包不播、漏包 snap、一次来太多条 snap。 */
    private static void backpressure() {
        System.out.println("[A4] 背压");
        TableSnapshot a = snap(13, 83, hand(13));
        TableSnapshot b = snap(14, 82, hand(14));

        Animator an = new Animator();
        an.update(Layout.layout(a), 10, new int[0], 0);
        check(an.motions(0).isEmpty(), "首包只记基线");

        // 序号跳了 3（漏了两条）→ 不补播
        an.update(Layout.layout(b), 13, packed(GameEvent.Type.DRAW, 0, 13), 100);
        check(an.motions(101).isEmpty(), "序号有缺口 → snap，不补播");
        check(an.snaps() == 1, "snap 计数 = 1（实际 " + an.snaps() + "）");

        // 一次来 3 条（超过 MAX_NEW_EVENTS）→ snap
        Animator an2 = new Animator();
        an2.update(Layout.layout(a), 0, new int[0], 0);
        int[] three = concat(packed(GameEvent.Type.HAND_START, 0, -1),
                concat(packed(GameEvent.Type.DRAW, 0, 13), packed(GameEvent.Type.DRAW, 0, 13)));
        an2.update(Layout.layout(b), 3, three, 100);
        check(an2.motions(101).isEmpty(), "一次来 3 条 → snap");
        check(an2.snaps() == 1, "snap 计数 = 1（实际 " + an2.snaps() + "）");

        // 同一条视图又来一次 → 不重复播
        Animator an3 = new Animator();
        an3.update(Layout.layout(a), 0, new int[0], 0);
        an3.update(Layout.layout(b), 1, packed(GameEvent.Type.DRAW, 0, 13), 100);
        check(an3.motions(101).size() == 1, "正常一条会播");
        an3.update(Layout.layout(b), 1, packed(GameEvent.Type.DRAW, 0, 13), 120);
        check(an3.motions(121).size() == 1, "同一个 seq 再来一次不重复播");
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static TableSnapshot snap(int handCount, int wall, int[] viewerHand) {
        return new TableSnapshot(new TableSnapshot.SeatState[] {
                new TableSnapshot.SeatState(handCount, List.of(), new int[0]),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13)},
                wall, 0, viewerHand);
    }

    private static int[] hand(int n) {
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = i % 34;
        }
        return out;
    }

    /** 把前两张换成 {@code k}（用来凑出"手里有一对"）。 */
    private static int[] withPair(int[] hand, int k) {
        int[] out = hand.clone();
        out[0] = k;
        out[1] = k;
        return out;
    }

    private static int[] without(int[] hand, int k) {
        List<Integer> out = new ArrayList<>(hand.length);
        boolean removed = false;
        for (int v : hand) {
            if (!removed && v == k) {
                removed = true;
                continue;
            }
            out.add(v);
        }
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = out.get(i);
        }
        return arr;
    }

    private static int[] packed(GameEvent.Type type, int seat, int kind) {
        return new int[] {type.ordinal(), seat, kind, -1};
    }

    private static int[] concat(int[] a, int[] b) {
        int[] out = new int[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static PlacedTile at(List<PlacedTile> tiles, double x, double y, double z) {
        for (PlacedTile t : tiles) {
            if (near(t.cx(), x) && near(t.cy(), y) && near(t.cz(), z)) {
                return t;
            }
        }
        return null;
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < AnimTuning.POS_EPS;
    }

    private static void check(boolean ok, String what) {
        total++;
        if (ok) {
            System.out.println("  [ok] " + what);
        } else {
            failed++;
            System.out.println("  [X]  " + what);
        }
    }
}
