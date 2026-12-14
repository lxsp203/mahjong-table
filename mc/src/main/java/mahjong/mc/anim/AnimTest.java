package mahjong.mc.anim;

import java.util.ArrayList;
import java.util.List;

import mahjong.game.GameEvent;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.layout.TableSize;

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
        var east = mahjong.core.Seat.EAST;
        check(mahjong.mc.link.SnapshotLink.publicKind(GameEvent.draw(east, 9, 80)) == -1, "摸牌事件只展示动作");
        check(mahjong.mc.link.SnapshotLink.publicKind(GameEvent.drawKong(east, 9, 79)) == -1, "杠补只展示动作");
        check(mahjong.mc.link.SnapshotLink.publicKind(GameEvent.meld(GameEvent.Type.KONG_CONCEALED,
                east, 9, null, 80)) == -1, "暗杠事件只展示动作");
        check(mahjong.mc.link.SnapshotLink.publicKind(GameEvent.discard(east, 9, 80)) == 9, "牌河事件展示牌面");
        draw();
        discard();
        tilePicking();
        guestMotion();
        clickedPair();
        hands();
        armMesh();
        pong();
        drawKong();
        armIk();
        restArm();
        armThrow();
        winPush();
        winPushDiscard();
        soundCues();
        drawFade();
        seatYaw();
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
        check(an.hidden(1001).contains(m.target()), "飞牌终点从静态层扣掉");
        check(an.hidden(1001).size() == 1 + an.slides(1001).size(), "所有理牌和飞牌的终点恰好隐藏一次");
        check(!an.slides(1001).isEmpty() && an.slides(1200).isEmpty(), "理牌自动收拢后复位");
        var drawFrame = sample(an, m.startMs() + m.durMs() - 1);
        var catchHand = HandAction.automatic(0, ArmRig.Side.RIGHT, drawFrame);
        check(catchHand != null && Math.abs(catchHand.tip().x() - m.tx()) < .09, "摸牌末段接到手牌带");
        check(HandAction.automatic(1, ArmRig.Side.RIGHT, drawFrame) == null, "其他座位摸牌时不伸手");
        check(an.impacts(end - 1).isEmpty() && an.impacts(end).equals(List.of(SoundCue.DRAW))
                && an.impacts(end).isEmpty(), "落牌音效在到达时只触发一次");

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

    private record SkinVertex(ArmRig.Point p, ArmRig.Point n, float u, float v) {}
    private record Edge(ArmRig.Point a, ArmRig.Point b) {}

    /** 实际提交给渲染器的四边形必须首尾闭合、朝向一致，皮肤跨肘时不能换行错位。 */
    private static void armMesh() {
        for (int seat = 0; seat < 4; seat++) {
            for (var side : ArmRig.Side.values()) {
                for (boolean slim : new boolean[]{false, true}) {
                    boolean closed = true, facing = true, uv = true, sleeveOutside = true;
                    HandPose rest = HandPose.tucked(seat, side);
                    HandPose reach = new HandPose(HandPose.local(seat, .92 * side.sign(), 1.12, 1.94),
                            .55 * side.sign());
                    for (int step = 0; step <= 20; step++) {
                        var pose = rest.mix(reach, step / 20.0);
                        var mesh = new ArmMesh(seat, side, pose, slim);
                        List<SkinVertex> base = new ArrayList<>();
                        for (boolean sleeve : new boolean[]{false, true}) {
                            List<SkinVertex> vertices = sleeve ? new ArrayList<>() : base;
                            mesh.emit(sleeve, (p, n, u, v) -> vertices.add(new SkinVertex(p, n, u, v)));
                            var edges = new java.util.HashSet<Edge>();
                            int quads = vertices.size() / 4;
                            int strips = (quads - 2) / 4;
                            closed &= strips >= 4 && strips * 4 + 2 == quads;
                            int u = side == ArmRig.Side.LEFT ? (sleeve ? 48 : 32) : 40;
                            int v = side == ArmRig.Side.LEFT ? 48 : (sleeve ? 32 : 16);
                            for (int i = 0; i < vertices.size(); i += 4) {
                                for (int j = 0; j < 4; j++) {
                                    var a = vertices.get(i + j);
                                    var b = vertices.get(i + (j + 1) % 4);
                                    var c = vertices.get(i + (j + 2) % 4);
                                    closed &= edges.add(new Edge(a.p, b.p));
                                    var x = b.p.minus(a.p);
                                    var y = c.p.minus(a.p);
                                    var n = b.n;
                                    double area = n.x() * (x.y()*y.z() - x.z()*y.y())
                                            + n.y() * (x.z()*y.x() - x.x()*y.z())
                                            + n.z() * (x.x()*y.y() - x.y()*y.x());
                                    facing &= area > 1e-8 && Math.abs(n.length() - 1) < 1e-8;
                                    uv &= a.u >= u && a.u <= u + (slim ? 14 : 16) && a.v >= v && a.v <= v + 16;
                                    if (sleeve) {
                                        var delta = a.p.minus(base.get(i + j).p);
                                        sleeveOutside &= delta.x()*a.n.x() + delta.y()*a.n.y() + delta.z()*a.n.z() > .009;
                                    }
                                }
                                if (i / 4 >= strips * 4) continue;
                                int row = (i / 4) % strips;
                                var start = vertices.get(i);
                                var end = vertices.get(i + 1);
                                uv &= end.v > start.v;
                                if (row == 0) uv &= start.v == v + 4;
                                else uv &= start.equals(vertices.get(i - 3)) && vertices.get(i + 3).equals(vertices.get(i - 2));
                                if (row == strips / 2) uv &= start.v == v + 10;
                                if (row == strips - 1) uv &= end.v == v + 16;
                            }
                            for (var edge : edges) closed &= edges.contains(new Edge(edge.b, edge.a));
                        }
                    }
                    String name = seat + "/" + side + (slim ? "/slim" : "/wide");
                    check(closed, "网格边成对闭合 " + name);
                    check(facing, "收手到伸手各面无翻折 " + name);
                    check(uv, "皮肤与袖层沿肘部连续 " + name);
                    check(sleeveOutside, "袖层在皮肤外侧 " + name);
                }
            }
        }
    }

    private static void hands() {
        var left = ArmRig.Side.LEFT;
        var right = ArmRig.Side.RIGHT;
        check(HandPose.choose(0, 14, right, null) == left, "左端用左手");
        check(HandPose.choose(13, 14, left, null) == right, "右端用右手");
        check(HandPose.choose(6, 14, left, null) == left && HandPose.choose(7, 14, right, null) == right,
                "中间优先惯用手");
        check(HandPose.choose(7, 14, right, left) == left && HandPose.choose(6, 14, left, right) == right,
                "跨过中线时不来回换手");
        for (int seat = 0; seat < 4; seat++) {
            for (var side : ArmRig.Side.values()) {
                for (double r : new double[]{1.84, 2.28, 2.85}) {
                    var point = HandPose.local(seat, .82 * side.sign(), 1.09, r);
                    var bones = new HandPose(point, .15).solve(seat, side);
                    check(near(ArmRig.alongOf(seat, point), .82 * side.sign())
                                    && near(bones.shoulder().distance(bones.elbow()), .55)
                                    && near(bones.elbow().distance(bones.wrist()), .55)
                                    && point.equals(bones.wrist()), "双骨定位 " + seat + "/" + side + "/" + r);
                }
            }
        }
    }

    private static Frame sample(Animator animator, long now) {
        return new Frame(now, animator.motions(now), animator.slides(now), animator.pushes(now),
                animator.pending(now), animator.hidden(now));
    }

    private static void both(Animator animator, long now, String label) {
        var frame = sample(animator, now);
        var left = HandAction.automatic(0, ArmRig.Side.LEFT, frame);
        var right = HandAction.automatic(0, ArmRig.Side.RIGHT, frame);
        check(left != null && right != null && ArmRig.alongOf(0, left.tip()) > ArmRig.alongOf(0, right.tip()),
                label + " 双手朝向与间距");
        check(HandAction.automatic(2, ArmRig.Side.RIGHT, frame) == null, label + " 对家动作不接管本机");
    }

    private static void guestMotion() {
        for (int seat=0; seat<4; seat++) {
            check(Math.abs(SeatMotion.heading(seat, (seat+2)%4, -1)) < .001, "正视对家 " + seat);
            check(near(SeatMotion.heading(seat, (seat+1)%4, -1), -45)
                    && near(SeatMotion.heading(seat,(seat+3)%4,-1),45), "邻座视角 " + seat);
            check(SeatMotion.heading(seat,seat,0) * SeatMotion.heading(seat,seat,5) < 0,
                    "第一排左右落点 " + seat);
        }
        int social = 0;
        for (var cue : SeatMotion.Cue.values()) {
            if (cue.social()) social++;
            for (boolean maid : new boolean[]{true,false}) {
                var rest = SeatMotion.sample(SeatMotion.Cue.REST,maid,0,10,0,0);
                check(rest.equals(SeatMotion.sample(cue,maid,0,10,45,20))
                        && rest.equals(SeatMotion.sample(cue,maid,cue.duration,10,45,20)),
                        "动作首尾归位 " + cue + "/" + maid);
                boolean range = true;
                for (double age=0; age<=cue.duration; age+=.25) {
                    var p = SeatMotion.sample(cue,maid,age,10+age,45,20);
                    var a = SeatMotion.arms(cue,age);
                    range &= Math.abs(p.yaw())<=61 && Math.abs(p.pitch())<=30
                            && Math.abs(p.lean())<=11 && Math.abs(p.tilt())<=8
                            && p.lift()>=0 && p.lift()<=.15 && a.weight()>=0 && a.weight()<=1;
                }
                check(range,"姿态边界 " + cue + "/" + maid);
            }
            check(SeatMotion.arms(cue,cue.duration).weight()==0, "手臂复位 " + cue);
        }
        check(social==4, "只开放四种短语");
        check(SeatMotion.sample(SeatMotion.Cue.WIN,true,10,10,0,0).lift()>.1, "女仆赢牌小跳");
        check(SeatMotion.arms(SeatMotion.Cue.PONG,9).folded() < -20, "村民碰牌抬臂");
        check(SeatMotion.arms(SeatMotion.Cue.GREET,12).wave() < -25, "女仆挥手向外避开面部");
    }

    private static void tilePicking() {
        TilePose origin = new TilePose(0, 0, 0, 0, 0);
        var straight = new TileRay(0, 0, 1, 0, 0, -1);
        check(near(straight.hit(origin), 1 - TableGeom.TILE_T / 2), "正面命中牌面");
        check(straight.hit(origin) < straight.hit(new TilePose(0, 0, -.2, 0, 0)), "重叠牌选择前一张");
        check(Double.isInfinite(new TileRay(0, 0, 1, 0, 0, 1).hit(origin)), "忽略背后的牌");
        check(Double.isInfinite(new TileRay(0, 0, 1, 1, 0, 0).hit(origin)), "平行射线在牌外");
        check(Double.isInfinite(new TileRay(TableGeom.TILE_W/2-.001, TableGeom.TILE_H/2-.001,
                1, 0, 0, -1).hit(origin)), "倒角外不命中");
        for (int seat = 0; seat < 4; seat++) {
            var seats = TableSnapshot.initial(seat).seats();
            var snapshot = new TableSnapshot(seats, 83, seat, withPair(hand(14), 5));
            var row = Layout.layout(snapshot).stream()
                    .filter(t -> t.zone() == PlacedTile.Zone.HAND && t.revealed()).toList();
            check(row.size() == 14, "本家可见手牌 " + seat);
            var a = row.get(0);
            var b = row.get(1);
            var axis = ArmRig.inward(seat);
            var gap = new TileRay((a.cx()+b.cx())/2-axis[0], a.cy(), (a.cz()+b.cz())/2-axis[1],
                    axis[0], 0, axis[1]);
            check(row.stream().noneMatch(t -> Double.isFinite(gap.hit(HandPose.raised(t, 0)))),
                    "摸牌间隙不能出牌 " + seat);
            for (var size : TableSize.values()) {
                var eye = size.seat(seat);
                double x = eye[0]/size.scale, y = (TableGeom.EYE_Y-size.top)/size.scale, z = eye[1]/size.scale;
                for (int i = 0; i < row.size(); i++) {
                    for (int lift = 0; lift <= 1; lift++) {
                        var p = HandPose.raised(row.get(i), lift);
                        var ray = new TileRay(x, y, z, p.x()-x, p.y()-y, p.z()-z);
                        double hit = ray.hit(p);
                        boolean first = hit > 0 && hit < 1;
                        for (int j = 0; j < row.size(); j++) {
                            if (i != j && ray.hit(HandPose.raised(row.get(j), 0)) <= hit) first = false;
                        }
                        check(first, "本家点牌 " + size + "/" + seat + "/" + i + "/" + lift);
                    }
                }
            }
        }
    }

    private static void clickedPair() {
        int[] kinds = withPair(hand(14), 5);
        var before = Layout.layout(snap(14, 83, kinds));
        TableSnapshot next = snap(13, 82, without(kinds, 5));
        next.seats()[0] = new TableSnapshot.SeatState(13, List.of(), new int[]{5});
        next.seats()[1] = TableSnapshot.SeatState.plain(14);
        var selected = before.stream().filter(t -> t.kind() == 5).reduce((a,b) -> b).orElseThrow();
        Animator animator = new Animator();
        animator.update(before, 1, new int[0], 0);
        animator.grab(selected, 50, 1);
        animator.update(Layout.layout(next), 3, concat(packed(GameEvent.Type.DISCARD, 0, 5),
                packed(GameEvent.Type.DRAW, 1, -1)), 80);
        var m = animator.release();
        var up = HandPose.raised(selected, 1);
        check(near(up.y(), selected.cy() + .031) && near(up.pitch(), Math.toRadians(5)), "悬停抬牌与倾角");
        check(m != null && up.equals(m.at(m.startMs())), "悬停与抓牌姿态连续");
        var side = ArmRig.Side.LEFT;
        var grab = new HandAction.Grab(selected, side, 50, HandPose.tucked(0, side), 1);
        check(grab.sample(0, null, 1600) == null, "未确认时能超时收手");
        check(grab.sample(0, null, m.startMs()).equals(grab.sample(0, m, m.startMs())), "服务器确认时手腕连续");
        check(m.durMs() <= AnimTuning.MAX_MS, "手臂收回不延长飞牌时间");
        long pull = m.startMs() + 50;
        check(m.x(pull) > m.fx() && m.y(pull) > up.y(), "出牌先上提并向玩家回带");
        check(near(grab.sample(0, m, pull).tip().x(), m.x(pull) + .065), "回带期间手跟随牌");
        check(grab.sample(0, m, 690) == null, "常规出牌 640ms 内收手");
        check(m != null && selected.equals(m.source()), "同牌种按实际点击位置飞出");
        check(m != null && m.startMs() == 50 + AnimTuning.THROW_GRAB_MS, "提前收到确认也等到抓取再离手");
        check(animator.motions(90).get(1).target().face() == Layout.outward(1), "连发事件只匹配对应座位");
        var card = new ArmRig.Point(m.fx(), m.fy() + TableGeom.TABLE_TOP_Y, m.fz());
        var tip = ArmThrow.follow(0, card, m, m.startMs() + 50).target();
        check(near(tip.x(), m.x(m.startMs() + 50)) && near(tip.y(), TableGeom.TABLE_TOP_Y + m.y(m.startMs() + 50)),
                "指尖和牌共用轨迹");
        check(ArmThrow.follow(0, card, m, m.startMs() + ArmThrow.heldMs(m) + AnimTuning.THROW_RETURN_MS).phase() == ArmThrow.Phase.DONE, "出牌后手回位");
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
        both(an, 645, "碰");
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
     * C2：杠补牌从牌墙**尾端**起飞。
     *
     * <p>{@code Layout.wall} 现在把尾端缺口画在开牌墩前面那一墩，所以上一帧列表里
     * 最后一张墙牌就是刚补走的那张。{@code DRAW_KONG} 不能再取 {@code first}。</p>
     */
    private static void drawKong() {
        System.out.println("[A8] 杠补牌从尾端起飞（C2）");
        int k = 13;
        TableSnapshot before = snap(13, 83, 0, hand(13));
        TableSnapshot after = snap(14, 82, 1, hand(14));

        List<PlacedTile> a = Layout.layout(before);
        List<PlacedTile> b = Layout.layout(after);
        Animator an = new Animator();
        an.update(a, 5, new int[0], 0);
        an.update(b, 6, packed(GameEvent.Type.DRAW_KONG, 0, k), 1000);

        List<Motion> ms = an.motions(1001);
        check(ms.size() == 1, "杠补一张 = 一条动画（实际 " + ms.size() + "）");
        if (ms.isEmpty()) {
            return;
        }
        Motion m = ms.get(0);
        PlacedTile src = at(a, m.fx(), m.fy(), m.fz());
        PlacedTile tail = lastWall(a);
        check(src != null && src.zone() == PlacedTile.Zone.WALL, "起点在牌墙上（实际 " + src + "）");
        check(tail != null && src != null
                        && near(m.fx(), tail.cx()) && near(m.fy(), tail.cy()) && near(m.fz(), tail.cz()),
                "起点是上一帧的**最后一张**墙牌（尾端），不是开牌墩那一端");
        check(src != null && src.cy() > 0.1, "尾端拿的是上层那张（下层留在牌墙上）");
        PlacedTile handTile = at(b, m.tx(), m.ty(), m.tz());
        check(handTile != null && handTile.zone() == PlacedTile.Zone.HAND,
                "终点是自己手牌带（实际 " + handTile + "）");

        // 尾端那一墩在 after 里只剩下层：上层已经飞走，留下的牌不能悬空
        PlacedTile remaining = lastWall(b);
        check(remaining != null && remaining.cy() < 0.1,
                "杠完之后尾端留的是下层（实际 y=" + (remaining == null ? "无" : remaining.cy()) + "）");
    }

    /**
     * P2.1：直臂瞄准 —— 四座位 × 14 格，指尖必须落在牌心 ±0.05 内。
     *
     * <p>这条就是 A 方案的验收：手牌带 14 格横向 1.75 格，臂展只有 0.75；如果肩点固定，
     * 两端距肩 1.12 格，四座位 × 14 格不可能全过。{@link ArmRig#reach} 让肩点跟着目标
     * 沿桌边侧移（最多 0.70），才把 14 格都拉回可达球内。手臂是 MC 的一根 4×12×4 直臂，
     * 没有肘；这里只验"指尖到目标"，不验关节。</p>
     */
    private static void armIk() {
        System.out.println("[A9] 直臂瞄准（P2.1）");
        int[] hand = new int[14];
        for (int i = 0; i < 14; i++) {
            hand[i] = i;
        }

        double worst = 0;
        int slots = 0;
        boolean allReach = true;
        for (int seat = 0; seat < 4; seat++) {
            TableSnapshot.SeatState[] states = new TableSnapshot.SeatState[4];
            for (int s = 0; s < 4; s++) {
                states[s] = s == seat
                        ? new TableSnapshot.SeatState(14, List.of(), new int[0])
                        : TableSnapshot.SeatState.plain(0);
            }
            TableSnapshot snap = new TableSnapshot(states, 83, seat, hand, -1, -1, null, 0);
            int n = 0;
            for (PlacedTile t : Layout.layout(snap)) {
                if (t.zone() != PlacedTile.Zone.HAND) {
                    continue;
                }
                n++;
                ArmRig.Point target = new ArmRig.Point(
                        t.cx(), TableGeom.TABLE_TOP_Y + t.cy(), t.cz());
                ArmRig.Arm arm = ArmRig.reach(seat, target);
                worst = Math.max(worst, arm.error());
                allReach &= arm.reachable();
                slots++;
            }
            check(n == 14, "座位 " + seat + " 的 14 格都在手牌带上（实际 " + n + "）");
        }
        check(allReach && slots == 56, "四座位 × 14 格：全部可达（实际 " + slots + " 格）");
        check(worst <= AnimTuning.ARM_GRAB_EPS,
                String.format("指尖误差 ≤ %.2f 格（最大 %.4f）", AnimTuning.ARM_GRAB_EPS, worst));

        // 目标超距：整条手臂伸直，指尖停在可达球面上
        ArmRig.Point shoulder = ArmRig.restShoulder(0, ArmRig.Side.RIGHT);
        ArmRig.Arm over = ArmRig.solve(shoulder, new ArmRig.Point(0, 1.0, 0));
        check(!over.reachable(), "超距目标：reachable=false");
        check(Math.abs(over.fingertip().distance(shoulder) - AnimTuning.ARM_REACH) < 1e-9,
                String.format("超距目标：指尖停在 %.3f 格（臂展 %.2f）",
                        over.fingertip().distance(shoulder), AnimTuning.ARM_REACH));

        // 静止肩点：在身体侧面、肩高 1.42
        ArmRig.Point rest = ArmRig.restShoulder(0, ArmRig.Side.RIGHT);
        check(Math.abs(rest.y() - AnimTuning.SHOULDER_Y) < 1e-9, "静止肩点高度 = 1.42");
        check(Math.abs(ArmRig.alongOf(0, rest) + AnimTuning.ARM_REST_LATERAL) < 1e-9,
                "静止肩点在座位侧面（沿桌边 -0.35）");

        // 四个锚点在 SEAT_R 上、相邻两个垂直
        for (int i = 0; i < 4; i++) {
            double[] a = ArmRig.seatAnchor(i);
            check(Math.abs(Math.hypot(a[0], a[1]) - TableGeom.SEAT_R) < 1e-9,
                    "座位 " + i + " 锚点半径 = SEAT_R");
            double[] b = ArmRig.seatAnchor((i + 1) & 3);
            check(Math.abs(a[0] * b[0] + a[1] * b[1]) < 1e-9,
                    "座位 " + i + " 与下一家锚点垂直");
        }

        // 侧移不超过上限：最边上的牌，肩点沿桌边 ≤ 0.70
        TableSnapshot.SeatState[] one = {
                new TableSnapshot.SeatState(14, List.of(), new int[0]),
                TableSnapshot.SeatState.plain(0),
                TableSnapshot.SeatState.plain(0),
                TableSnapshot.SeatState.plain(0)};
        double maxLateral = 0;
        for (PlacedTile t : Layout.layout(new TableSnapshot(one, 83, 0, hand, -1, -1, null, 0))) {
            if (t.zone() != PlacedTile.Zone.HAND) {
                continue;
            }
            ArmRig.Point target = new ArmRig.Point(
                    t.cx(), TableGeom.TABLE_TOP_Y + t.cy(), t.cz());
            ArmRig.Point sh = ArmRig.reachShoulder(0, target);
            maxLateral = Math.max(maxLateral, Math.abs(ArmRig.alongOf(0, sh)));
        }
        check(maxLateral <= AnimTuning.ARM_LATERAL_MAX + 1e-9,
                String.format("肩点侧移不超过 %.2f（最大 %.3f）",
                        AnimTuning.ARM_LATERAL_MAX, maxLateral));
    }

    /**
     * P2.2 REST + P2.3 左右顺序：手搭桌沿右手边；3D 手牌和 HUD 同向。
     *
     * <p>这里守的是两件能算的事：REST 臂长必须接近整根小臂（不是被前探压出来的短柱），
     * 以及手牌数组第 0 张必须落在玩家左手边（屏幕左）—— 否则悬停第 i 颗按钮会指到另一张牌。</p>
     */
    private static void restArm() {
        System.out.println("[A10] REST 手臂 + 手牌左右顺序（P2.2/P2.3）");
        for (int seat = 0; seat < 4; seat++) {
            ArmRig.Point target = ArmRig.restTarget(seat);
            ArmRig.Arm arm = ArmRig.rest(seat, target);
            check(arm.reachable(), "座位 " + seat + " 的 REST 目标可达");
            check(arm.error() <= 1e-9,
                    String.format("座位 %d 的 REST 指尖误差 %.4f", seat, arm.error()));
            double len = arm.fingertip().distance(arm.shoulder());
            check(len > 0.70 && len <= AnimTuning.ARM_REACH,
                    String.format("座位 %d 的 REST 臂长 %.3f（>0.70，接近整根小臂）", seat, len));
            check(Math.abs(ArmRig.alongOf(seat, target) - AnimTuning.ARM_REST_ALONG) < 1e-9,
                    "座位 " + seat + " 的 REST 手在右手边（along = "
                            + AnimTuning.ARM_REST_ALONG + "）");
            check(Math.abs(target.y() - AnimTuning.ARM_REST_Y) < 1e-9,
                    "座位 " + seat + " 的 REST 手在桌沿高度");
        }

        int[] hand = new int[14];
        for (int i = 0; i < hand.length; i++) {
            hand[i] = i;
        }
        TableSnapshot.SeatState[] states = new TableSnapshot.SeatState[4];
        for (int s = 0; s < 4; s++) {
            states[s] = s == 0 ? new TableSnapshot.SeatState(14, List.of(), new int[0])
                    : TableSnapshot.SeatState.plain(0);
        }
        TableSnapshot snap = new TableSnapshot(states, 83, 0, hand, -1, -1, null, 0);
        List<PlacedTile> mine = new ArrayList<>();
        for (PlacedTile t : Layout.layout(snap)) {
            if (t.zone() == PlacedTile.Zone.HAND && t.face() == Layout.outward(0)) {
                mine.add(t);
            }
        }
        check(mine.size() == 14, "自己的手牌 14 张（实际 " + mine.size() + "）");
        mine.sort((a, b) -> Double.compare(
                ArmRig.alongOf(0, new ArmRig.Point(a.cx(), 0, a.cz())),
                ArmRig.alongOf(0, new ArmRig.Point(b.cx(), 0, b.cz()))));
        check(mine.get(0).kind() == 13,
                "最右（along 最小）是摸牌位 kind=13（实际 " + mine.get(0).kind() + "）");
        check(mine.get(13).kind() == 0,
                "最左（along 最大）是手牌第 0 张（实际 " + mine.get(13).kind() + "）");
        double gap = ArmRig.alongOf(0, new ArmRig.Point(mine.get(1).cx(), 0, mine.get(1).cz()))
                - ArmRig.alongOf(0, new ArmRig.Point(mine.get(0).cx(), 0, mine.get(0).cz()));
        check(gap > TableGeom.TILE_W + 1e-9,
                String.format("摸牌位和手牌之间有缺口（%.3f > %.3f）", gap, TableGeom.TILE_W));
    }

    /**
     * P2.4a：点击出牌的三段（抓 → 前送 → 回 REST）是确定的，能离线断言。
     *
     * <p>牌不在这条时间线里：点击后 {@code Animator} 的 {@code DISCARD} 事件负责牌从手牌带飞走；
     * 这里只守"手什么时候到牌心、送多远、什么时候回桌沿"。</p>
     */
    private static void armThrow() {
        System.out.println("[A11] 点击出牌时间线（P2.4a）");
        ArmRig.Point card = new ArmRig.Point(TableGeom.bandCenter(),
                TableGeom.TABLE_TOP_Y + TableGeom.TILE_H / 2, 0.0);

        ArmThrow.Pose start = ArmThrow.pose(0, card, 0);
        check(start.phase() == ArmThrow.Phase.GRAB, "起点是 GRAB");
        check(Math.abs(start.target().y()
                        - (card.y() + AnimTuning.ARM_HOVER_LIFT)) < 1e-9,
                "起点在牌上方（悬停高度）");

        ArmThrow.Pose grab = ArmThrow.pose(0, card, AnimTuning.THROW_GRAB_MS);
        check(grab.phase() == ArmThrow.Phase.PUSH, "抓到牌进入 PUSH");
        check(Math.abs(grab.target().y() - card.y()) < 1e-9, "抓取时指尖到牌心高度");

        ArmRig.Point push = ArmThrow.pushTarget(0, card);
        ArmThrow.Pose pushed = ArmThrow.pose(0, card,
                AnimTuning.THROW_GRAB_MS + AnimTuning.THROW_PUSH_MS);
        check(pushed.phase() == ArmThrow.Phase.RETURN, "前送完进入 RETURN");
        check(Math.abs(pushed.target().x() - push.x()) < 1e-9
                        && Math.abs(pushed.target().z() - push.z()) < 1e-9,
                "前送终点 = 牌心朝桌心 0.18");
        check(push.x() < card.x(), "座位 0 的前送方向朝桌心（-X）");

        ArmThrow.Pose done = ArmThrow.pose(0, card, ArmThrow.totalMs());
        ArmRig.Point rest = ArmRig.restTarget(0);
        check(done.phase() == ArmThrow.Phase.DONE
                        && Math.abs(done.target().x() - rest.x()) < 1e-9
                        && Math.abs(done.target().y() - rest.y()) < 1e-9
                        && Math.abs(done.target().z() - rest.z()) < 1e-9,
                "结束时回到 REST");
        check(ArmThrow.totalMs() == 680,
                "总时长 680ms（实际 " + ArmThrow.totalMs() + "）");
    }

    /**
     * P2.4b：和牌推倒 —— 赢家 14 张立牌按 40ms 错峰变成平牌，和牌张最后倒。
     *
     * <p>起止尺寸必须不同（立：高而薄；平：矮而深），否则推到一半就看不出"倒"；
     * 每张卡的 start 决定波浪，全部结束前静态终点要被 hidden 扣掉、未开始的那张要由 pending 补回立牌。</p>
     */
    private static void winPush() {
        System.out.println("[A12] 和牌推倒（P2.4b）");
        int[] hand = new int[14];
        for (int i = 0; i < hand.length; i++) {
            hand[i] = i;
        }
        TableSnapshot.SeatState mine = new TableSnapshot.SeatState(14, List.of(), new int[0]);
        TableSnapshot.SeatState other = TableSnapshot.SeatState.plain(13);
        TableSnapshot.SeatState[] states = {mine, other, other, other};
        TableSnapshot before = new TableSnapshot(states, 83, 0, hand, -1, -1, null, 0);
        TableSnapshot after = new TableSnapshot(states, 83, 0, hand, 0, 13, hand, 0);
        List<PlacedTile> a = Layout.layout(before);
        List<PlacedTile> b = Layout.layout(after);

        Animator an = new Animator();
        an.update(a, 5, new int[0], 0);
        check(an.pushes(0).isEmpty(), "推倒前没有 Push");
        an.update(b, 6, packed(GameEvent.Type.WIN, 0, 13), 1000);

        List<PushMotion> ps = an.pushes(1000);
        both(an, 1350, "推倒");
        check(ps.size() == 14, "赢家 14 张都进推倒（实际 " + ps.size() + "）");
        if (ps.size() != 14) {
            return;
        }
        check(ps.get(0).startMs() == 1000, "第一张立刻开始");
        check(ps.get(13).startMs() == 1000 + 13L * AnimTuning.PUSH_STAGGER_MS,
                "最后一张按 40ms 错峰（实际 " + ps.get(13).startMs() + "）");
        check(ps.stream().allMatch(p -> p.durMs() == AnimTuning.PUSH_MS),
                "每张推倒时长 " + AnimTuning.PUSH_MS + "ms");
        check(ps.get(0).fromFace() == Layout.outward(0) && ps.get(0).toFace() == PlacedTile.Face.UP,
                "朝向：立牌朝外 → 平牌朝上");
        // 座位 0 的 box 是 sx=径向厚、sz=沿桌边宽，所以水平两维是 {W,T} 的集合，不按轴断言。
        check(Math.abs(ps.get(0).fh() - TableGeom.TILE_H) < 1e-9
                        && Math.abs(ps.get(0).fw() * ps.get(0).fd()
                        - TableGeom.TILE_W * TableGeom.TILE_T) < 1e-9
                        && Math.abs(ps.get(0).fw() + ps.get(0).fd()
                        - (TableGeom.TILE_W + TableGeom.TILE_T)) < 1e-9,
                "起点尺寸是立牌（高×厚）");
        check(Math.abs(ps.get(0).th() - TableGeom.TILE_T) < 1e-9
                        && Math.abs(ps.get(0).tw() * ps.get(0).td()
                        - TableGeom.TILE_W * TableGeom.TILE_H) < 1e-9
                        && Math.abs(ps.get(0).tw() + ps.get(0).td()
                        - (TableGeom.TILE_W + TableGeom.TILE_H)) < 1e-9,
                "终点尺寸是平牌（厚×高）");
        PushMotion first = ps.get(0);
        TilePose middle = first.at(1000 + first.durMs() / 2);
        check(middle.pitch() < 0 && middle.pitch() > -Math.PI / 2, "推倒经过真实倾角");
        check(near(first.at(1000).x(), first.fx()) && near(first.at(1220).x(), first.tx())
                && near(first.at(1220).y(), first.ty()), "旋转两端与布局完全衔接");
        for (int seat = 0; seat < 4; seat++) {
            double up = TilePose.yaw(PlacedTile.Face.UP, (seat + 2) & 3);
            check(near(Math.sin(up), Math.sin(TilePose.yaw(Layout.outward(seat), 0))) &&
                    near(Math.cos(up), Math.cos(TilePose.yaw(Layout.outward(seat), 0))), "四家翻转朝向 " + seat);
        }
        check(ps.get(13).kind() == 13, "和牌张（13）最后倒");
        check(an.hidden(1000).size() == 14, "14 张平牌终点都从静态层扣掉");
        check(an.pending(1000).size() == 13, "第一张开始后，还有 13 张立牌要补");
        check(an.pushes(1000 + AnimTuning.PUSH_MS
                + 13L * AnimTuning.PUSH_STAGGER_MS).isEmpty(), "全部推完就清空");
    }

    /**
     * P2.4b 补丁：点炮时和牌张从牌河起飞。
     *
     * <p>场景刻意选"观看者不是赢家"：旧快照里赢家的 13 张手牌对观看者是牌背
     * （{@code kind = -1}），而和牌张在牌河里、牌面公开。旧实现只能配出 13 条 push，
     * 第 14 张平牌（和牌张）没有来源，结果它第一帧就静态平放在手里。</p>
     */
    private static void winPushDiscard() {
        System.out.println("[A14] 点炮推倒：和牌张从牌河起飞（P2.4b）");
        int[] viewerHand = hand(13);
        int[] winnerHand = new int[14];
        for (int i = 0; i < 13; i++) {
            winnerHand[i] = i;
        }
        winnerHand[13] = 5;                       // 和牌张

        TableSnapshot.SeatState[] before = {
                new TableSnapshot.SeatState(13, List.of(), new int[] {5}),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13)};
        TableSnapshot.SeatState[] after = {
                new TableSnapshot.SeatState(13, List.of(), new int[0]),
                new TableSnapshot.SeatState(14, List.of(), new int[0]),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13)};
        TableSnapshot beforeSnap = new TableSnapshot(before, 83, 0, viewerHand, -1, -1, null, 0);
        TableSnapshot afterSnap = new TableSnapshot(after, 83, 0, viewerHand, 1, 5, winnerHand, 0);
        List<PlacedTile> a = Layout.layout(beforeSnap);
        List<PlacedTile> b = Layout.layout(afterSnap);

        PlacedTile river = null;
        for (PlacedTile t : a) {
            if (t.zone() == PlacedTile.Zone.RIVER && t.kind() == 5) {
                river = t;
            }
        }
        check(river != null, "点炮前牌河里有和牌张");

        Animator an = new Animator();
        an.update(a, 5, new int[0], 0);
        an.update(b, 6, packed(GameEvent.Type.WIN, 1, 5), 1000);

        List<PushMotion> ps = an.pushes(1000);
        check(ps.size() == 14, "点炮 14 张平牌都有推倒（实际 " + ps.size() + "）");
        if (ps.size() != 14 || river == null) {
            return;
        }
        check(ps.get(13).kind() == 5, "和牌张最后倒");
        check(ps.get(13).startMs() == 1000 + 13L * AnimTuning.PUSH_STAGGER_MS,
                "和牌张最后一张开始");
        check(ps.get(13).fromFace() == PlacedTile.Face.UP,
                "和牌张起点是平放（牌河）而不是立牌");
        check(Math.abs(ps.get(13).fx() - river.cx()) < 1e-9
                        && Math.abs(ps.get(13).fz() - river.cz()) < 1e-9,
                "和牌张起点 = 牌河里那张的位置");
        check(an.hidden(1000).size() == 14, "14 张平牌终点都被扣掉");
        check(an.pending(1000).size() == 13, "第一张开始后还有 13 张要补");
    }

    /** C4：事件 → 声音的映射（真正的播放要进游戏听，这里钉"哪条事件该响"）。 */
    private static void soundCues() {
        System.out.println("[A15] 音效映射（C4）");
        check(SoundCue.forEvent(GameEvent.Type.HAND_START) == SoundCue.DICE, "开局 → 骰子");
        check(SoundCue.forEvent(GameEvent.Type.DRAW) == SoundCue.DRAW, "正常摸牌 → 摸牌声");
        check(SoundCue.forEvent(GameEvent.Type.DRAW_KONG) == SoundCue.DRAW,
                "杠后补牌也是摸牌声");
        check(SoundCue.forEvent(GameEvent.Type.DISCARD) == SoundCue.DISCARD, "打牌 → 打牌声");
        check(SoundCue.forEvent(GameEvent.Type.PONG) == SoundCue.PONG, "碰 → 碰声");
        check(SoundCue.forEvent(GameEvent.Type.KONG_EXPOSED) == SoundCue.KONG, "明杠 → 杠声");
        check(SoundCue.forEvent(GameEvent.Type.KONG_CONCEALED) == SoundCue.KONG, "暗杠 → 杠声");
        check(SoundCue.forEvent(GameEvent.Type.KONG_ADDED) == SoundCue.KONG, "补杠 → 杠声");
        check(SoundCue.forEvent(GameEvent.Type.WIN) == SoundCue.WIN, "和牌 → 和牌声");
        check(SoundCue.forEvent(GameEvent.Type.DRAW_GAME) == SoundCue.DRAW_GAME, "流局 → 流局声");
        check(SoundCue.forEvent(GameEvent.Type.PASS) == null, "过没有声音");
        check(SoundCue.forEvent(GameEvent.Type.ABORT) == null, "中止没有声音");
    }

    /** C1：流局淡出的透明度曲线。 */
    private static void drawFade() {
        System.out.println("[A16] 流局淡出（C1）");
        check(Fade.alpha(-1) == 1f, "刚开始 / 负数 → 不透明");
        check(Fade.alpha(0) == 1f, "0ms → 不透明");
        check(Fade.alpha(Fade.HOLD_MS) == 1f, "保持期结束仍不透明");
        float mid = Fade.alpha(Fade.HOLD_MS + Fade.FADE_MS / 2L);
        check(mid > 0.35f && mid < 0.65f, "淡出一半时约 0.5（实际 " + mid + "）");
        check(Fade.alpha(Fade.HOLD_MS + Fade.FADE_MS) == 0f, "淡出结束 → 完全消失");
        check(Fade.alpha(Fade.HOLD_MS + Fade.FADE_MS + 500) == 0f, "之后保持消失");
        float prev = 1f;
        boolean monotone = true;
        for (long t = 0; t <= Fade.HOLD_MS + Fade.FADE_MS + 100; t += 10) {
            float a = Fade.alpha(t);
            if (a > prev + 1e-6f) {
                monotone = false;
            }
            prev = a;
        }
        check(monotone, "透明度单调不增（不会闪回来）");
    }

    /** D5：坐下后视线朝桌心的 yaw（MC：0=南 / 90=西 / 180=北 / −90=东）。 */
    private static void seatYaw() {
        System.out.println("[A13] 座位视角（D5）");
        check(Math.abs(ArmRig.seatYaw(0) - 90) < 1e-6, "东座朝西（yaw 90）");
        check(Math.abs(ArmRig.seatYaw(1) - 180) < 1e-6, "南座朝北（yaw 180）");
        check(Math.abs(ArmRig.seatYaw(2) + 90) < 1e-6, "西座朝东（yaw -90）");
        check(Math.abs(ArmRig.seatYaw(3)) < 1e-6, "北座朝南（yaw 0）");
        double down = TableGeom.lookDownDegrees();
        check(down >= 25 && down <= 45,
                String.format("座位俯角 %.1f° 落在 25~45", down));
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
        return snap(handCount, wall, 0, viewerHand);
    }

    private static TableSnapshot snap(int handCount, int wall, int tail, int[] viewerHand) {
        return new TableSnapshot(new TableSnapshot.SeatState[] {
                new TableSnapshot.SeatState(handCount, List.of(), new int[0]),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13),
                TableSnapshot.SeatState.plain(13)},
                wall, 0, viewerHand, -1, -1, null, tail);
    }

    private static PlacedTile lastWall(List<PlacedTile> tiles) {
        for (int i = tiles.size() - 1; i >= 0; i--) {
            if (tiles.get(i).zone() == PlacedTile.Zone.WALL) {
                return tiles.get(i);
            }
        }
        return null;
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
