package mahjong.mc.layout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import mahjong.core.Tile;

import static mahjong.mc.layout.TableGeom.BAND_IN;
import static mahjong.mc.layout.TableGeom.BAND_OUT;
import static mahjong.mc.layout.TableGeom.RIM;
import static mahjong.mc.layout.TableGeom.RIVER_IN;
import static mahjong.mc.layout.TableGeom.RIVER_OUT;
import static mahjong.mc.layout.TableGeom.TABLE_HALF;
import static mahjong.mc.layout.TableGeom.TILE_H;
import static mahjong.mc.layout.TableGeom.TILE_T;
import static mahjong.mc.layout.TableGeom.TILE_W;
import static mahjong.mc.layout.TableGeom.WALL_IN;
import static mahjong.mc.layout.TableGeom.WALL_OUT;
import static mahjong.mc.layout.TableGeom.WALL_SIDE;
import static mahjong.mc.layout.TableGeom.WALL_STACKS;

/**
 * 布局自检。**零 MC 依赖**，{@code javac && java} 就能跑，不需要启动 Minecraft。
 *
 * <p>它守的是三件事：</p>
 * <ol>
 *   <li><b>几何自洽</b>：各区半径不互相压盖、牌全在桌面内、牌墙四角不撞</li>
 *   <li><b>张数守恒</b>：画出来的牌数 = 快照里的牌数（不管怎么摆，不能凭空多一张少一张）</li>
 *   <li><b>视觉可读</b>：手牌张角落在 60°~85°（低于就太小、高于就看不全）</li>
 * </ol>
 */
public final class LayoutTest {

    private static int total;
    private static int failed;

    private LayoutTest() {
    }

    public static void main(String[] args) {
        section("新旧桌尺寸与几何");
        for (TableSize size : TableSize.values()) {
            for (int x=0; x<size.side; x++) for (int z=0; z<size.side; z++) {
                int id = size.part(x,z);
                check(size + " 主块定位 " + id, TableSize.of(id)==size && size.dx(id)==x && size.dz(id)==z);
            }
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            boolean fits = true;
            boolean visible = true;
            for (var f : TableParts.faces(size)) {
                if (f.kind == TableParts.Kind.SHADOW) continue;
                for (int i=0; i<f.n; i++) {
                    double y = size.lift + size.scale*f.y[i];
                    double edge = Math.max(Math.abs(f.x[i]), Math.abs(f.z[i]));
                    if (size == TableSize.STANDARD && edge > BAND_OUT && y > size.top) {
                        double sight = size.top + (edge - BAND_OUT) * (TableGeom.EYE_Y-size.top)
                                / (TableGeom.SEAT_R-BAND_OUT);
                        visible &= y <= sight;
                    }
                    min = Math.min(min,y);
                    max = Math.max(max,y);
                    fits &= size.scale * Math.max(Math.abs(f.x[i]),Math.abs(f.z[i])) <= size.half + 1e-6;
                }
            }
            if (size == TableSize.STANDARD) check("站姿视线越过内沿到达手牌底边", visible);
            check(size + " 桌体不越过占地", fits);
            checkNear(size + " 桌脚落地", min, 0, 1e-6);
            checkNear(size + " 桌沿高度", max, size == TableSize.STANDARD ? 1 : .89, 1e-6);
            checkNear(size + " 视角落在手牌带",
                    Math.tan(Math.toRadians(size.seatedPitch())) * size.scale * TableGeom.eyeToHandHorizontal(),
                    TableGeom.EYE_Y - size.top, 1e-6);
            checkNear(size + " 桌布高度", size.lift + TableGeom.TABLE_TOP_Y * size.scale, size.top, 1e-6);
            for (int seat = 0; seat < 4; seat++) {
                double[] anchor = size.seat(seat);
                double r = Math.hypot(anchor[0],anchor[1]);
                check(size + " 座位不穿桌 " + seat, r > size.half + .3);
                checkNear(size + " 手牌视角 " + seat, 2*Math.toDegrees(Math.atan(
                        size.scale * TableGeom.HAND_SPAN / (2*(r-size.scale*TableGeom.bandCenter())))),
                        TableGeom.handSpanDegrees(), 1e-5);
            }
        }

        section("单桌外观");
        check("跟随个人偏好", TableStyle.LOCAL.valid());
        for (String wood : List.of("rosewood", "ebony", "walnut")) {
            for (String tile : List.of("jade", "blue", "amber")) {
                check(wood + " / " + tile, new TableStyle(wood, tile).valid());
            }
        }
        check("未知桌面", !new TableStyle("unknown", "blue").valid());
        check("未知牌背", !new TableStyle("ebony", "unknown").valid());
        check("不接受半套本地设置", !new TableStyle("local", "jade").valid());
        check("旧桌空值不作为指定材质", !new TableStyle("", "").valid());

        section("几何常量");
        geometry();

        section("开局");
        initial();

        section("张数守恒");
        counts();

        section("桌面边界");
        bounds();

        section("无重叠");
        overlap();

        section("牌墙缺口");
        wallGap();

        section("牌墙尾端（C2）");
        wallTail();

        section("平放牌几何");
        flatGeometry();
        section("双层牌、凹刻与庄位");
        carvedTiles();

        section("极端局面");
        extremes();

        section("四座位对称");
        symmetry();

        section("站位 → 座位");
        viewSeat();

        section("摊牌");
        showdown();

        section("理牌");
        handOrder();

        section("UI 图集");
        ui();

        System.out.printf("%n自检项：%d，失败：%d%n", total, failed);
        if (failed > 0) {
            System.out.println("结果：有失败");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }

    // ================================================================

    private static void section(String name) {
        System.out.println("[" + name + "]");
    }

    /**
     * UI 图集的几何自检（A1/A2）。
     *
     * <p>这些断言守的是"图集里每一块不越界、不重叠、尺寸整除"—— 一旦有人在
     * {@link UiAtlas} 里挪了某个矩形忘了挪别的，生成器会画出一张看起来"能用"但其实是错的图，
     * 而 9 宫格切错只会表现成"边框歪了 1 px"，肉眼很难发现。能变红的地方就别靠眼睛。</p>
     */
    private static void ui() {
        check("所有矩形都在 " + UiAtlas.SIZE + "² 内且互不重叠", UiAtlas.wellFormed());
        check("九宫格源块 = 边框 × 3",
                UiAtlas.NINE_SRC == UiAtlas.BORDER_PX * 3);
        check("主题的 BORDER 和 UiAtlas.BORDER_PX 一致",
                UiTheme.BORDER == UiAtlas.BORDER_PX);
        check("面板 = 12×12",
                UiAtlas.panel()[2] == UiAtlas.NINE_SRC && UiAtlas.panel()[3] == UiAtlas.NINE_SRC);
        boolean steps = true;
        for (int s = 0; s < UiAtlas.BTN_STATES; s++) {
            steps &= UiAtlas.button(s)[0] == UiAtlas.NINE_SRC * (s + 1);
        }
        check("四个按钮状态依次右移一格", steps);
        check("小牌面正好是 3D 牌面的 1:1（整数倍）",
                TileAtlas.FACE_W == UiAtlas.MINI_W && TileAtlas.FACE_H == UiAtlas.MINI_H);
        check("小牌面槽 34 = 牌背、35 = 牌侧，且落在最后一行",
                UiAtlas.miniSlot(-1) == UiAtlas.MINI_BACK
                        && UiAtlas.mini(34)[1] == UiAtlas.MINI_Y0 + 4 * UiAtlas.MINI_H
                        && UiAtlas.mini(35)[0] == 3 * UiAtlas.MINI_W);
        check("牌面区最后一行在 " + UiAtlas.SIZE + " 以内",
                UiAtlas.mini(35)[1] + UiAtlas.MINI_H <= UiAtlas.SIZE);
        check("六个基色互不相同",
                UiTheme.INK != UiTheme.FELT && UiTheme.INK != UiTheme.IVORY
                        && UiTheme.GOLD != UiTheme.VERMILION
                        && UiTheme.GOLD != UiTheme.INK_BLACK
                        && UiTheme.IVORY != UiTheme.VERMILION);
    }    private static void check(String what, boolean ok) {
        total++;
        if (!ok) {
            failed++;
        }
        System.out.println("  " + (ok ? "OK   " : "FAIL ") + what);
    }

    private static void checkNear(String what, double actual, double expect, double tol) {
        boolean ok = Math.abs(actual - expect) <= tol;
        total++;
        if (!ok) {
            failed++;
        }
        System.out.printf("  %s %s = %.4f（期望 %.4f ±%.4f）%n",
                ok ? "OK   " : "FAIL ", what, actual, expect, tol);
    }

    // ================================================================

    private static void geometry() {
        check("牌墙 68 墩 × 2 = 136 张", WALL_STACKS * 2 == 136);
        // 方环边长 = 17 张牌宽；内径必须比边长一半大，否则四个转角互相压盖
        check(String.format("牌墙转角不撞：内径 %.4f > 边长一半 %.4f", WALL_IN, WALL_SIDE / 2),
                WALL_IN > WALL_SIDE / 2);
        check(String.format("牌河在墙外：%.4f > %.4f", RIVER_IN, WALL_OUT), RIVER_IN > WALL_OUT);
        check(String.format("手牌带在河外：%.4f > %.4f", BAND_IN, RIVER_OUT), BAND_IN > RIVER_OUT);
        check(String.format("手牌带不越桌沿：%.4f + %.3f <= %.4f", BAND_OUT, RIM, TABLE_HALF),
                BAND_OUT + RIM <= TABLE_HALF);
        check(String.format("牌河 %d 行装得下单人多于 17 张", TableGeom.RIVER_ROWS),
                TableGeom.RIVER_CAP >= 17);

        double deg = TableGeom.handSpanDegrees();
        check(String.format("手牌张角 %.1f° 落在 60~85", deg), deg >= 60 && deg <= 85);
        double down = TableGeom.lookDownDegrees();
        check(String.format("俯角 %.1f° 落在 25~45", down), down >= 25 && down <= 45);
        System.out.printf("        （座位半径 %.2f，眼到牌 %.3f 格）%n",
                TableGeom.SEAT_R, TableGeom.eyeToHandHorizontal());
    }

    private static void initial() {
        TableSnapshot s = TableSnapshot.initial(0);
        List<PlacedTile> tiles = Layout.layout(s);

        long hand = count(tiles, PlacedTile.Zone.HAND);
        long wall = count(tiles, PlacedTile.Zone.WALL);
        check(String.format("手牌 13×3 + 14 = 53 张（实际 %d）", hand), hand == 53);
        check(String.format("牌墙 83 张（实际 %d）", wall), wall == 83);
        check("牌河为空", count(tiles, PlacedTile.Zone.RIVER) == 0);
        check(String.format("合计 %d 张", tiles.size()), tiles.size() == 136);

        // 只有自己的手牌看得见，别人全是 -1
        long revealedHand = tiles.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.HAND && t.revealed())
                .count();
        check("没有 viewerHand 时，所有手牌都不可见", revealedHand == 0);

        // 牌墙全部牌背朝上
        boolean allDown = tiles.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.WALL)
                .allMatch(t -> t.face() == PlacedTile.Face.DOWN);
        check("牌墙全部面朝下", allDown);

        // 立着的牌只有手牌和副露
        List<PlacedTile> standing = tiles.stream().filter(t -> t.face().isHorizontal()).toList();
        check(String.format("立着的牌 %d 张 = 全部手牌", standing.size()),
                standing.size() == hand);
    }

    private static void counts() {
        int[] myHand = new int[14];
        for (int i = 0; i < 14; i++) {
            myHand[i] = i % 34;
        }
        TableSnapshot s = TableSnapshot.initial(0);
        TableSnapshot withHand = new TableSnapshot(s.seats(), s.wallRemaining(), 0, myHand);
        List<PlacedTile> tiles = Layout.layout(withHand);

        List<PlacedTile> mine = tiles.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.HAND && t.revealed())
                .toList();
        check(String.format("自己的 14 张全部可见（实际 %d）", mine.size()), mine.size() == 14);

        int[] kinds = mine.stream().mapToInt(PlacedTile::kind).sorted().toArray();
        boolean same = true;
        for (int i = 0; i < 14; i++) {
            same &= kinds[i] == i;
        }
        check("牌面和输入的 id 一一对应", same);
    }

    private static void bounds() {
        for (TableSnapshot snap : scenarios()) {
            List<PlacedTile> tiles = Layout.layout(snap);
            double maxX = 0;
            double maxZ = 0;
            double minY = 1;
            double maxY = 0;
            for (PlacedTile t : tiles) {
                maxX = Math.max(maxX, Math.max(Math.abs(t.minX()), Math.abs(t.maxX())));
                maxZ = Math.max(maxZ, Math.max(Math.abs(t.minZ()), Math.abs(t.maxZ())));
                minY = Math.min(minY, t.minY());
                maxY = Math.max(maxY, t.maxY());
            }
            check(String.format("|x|max = %.3f <= %.3f", maxX, TABLE_HALF), maxX <= TABLE_HALF + 1e-9);
            check(String.format("|z|max = %.3f <= %.3f", maxZ, TABLE_HALF), maxZ <= TABLE_HALF + 1e-9);
            check(String.format("y ∈ [%.3f, %.3f]，不陷进桌子", minY, maxY), minY >= -1e-9);
        }
    }

    private static void overlap() {
        for (TableSnapshot snap : scenarios()) {
            List<PlacedTile> tiles = Layout.layout(snap);
            String bad = null;
            outer:
            for (int i = 0; i < tiles.size(); i++) {
                for (int j = i + 1; j < tiles.size(); j++) {
                    if (tiles.get(i).intersects(tiles.get(j), 1e-6)) {
                        bad = tiles.get(i) + " × " + tiles.get(j);
                        break outer;
                    }
                }
            }
            if (bad == null) {
                check(String.format("%d 张牌两两不相交", tiles.size()), true);
            } else {
                check("发现重叠：" + bad, false);
            }
        }
    }

    private static void extremes() {
        // 四副露（都是杠）+ 单张手牌：最宽的带子
        List<int[]> fourKongs = new ArrayList<>();
        for (int m = 0; m < 4; m++) {
            fourKongs.add(new int[]{m * 4, m * 4 + 1, m * 4 + 2, m * 4 + 3});
        }
        TableSnapshot.SeatState wide = new TableSnapshot.SeatState(2, fourKongs, new int[0]);
        TableSnapshot.SeatState normal = TableSnapshot.SeatState.plain(13);

        TableSnapshot s = new TableSnapshot(
                new TableSnapshot.SeatState[]{normal, wide, normal, normal}, 60, 1, new int[]{0, 1});
        List<PlacedTile> tiles = Layout.layout(s);
        check(String.format("四杠 + 2 张手牌 = %d 张副露", count(tiles, PlacedTile.Zone.MELD)),
                count(tiles, PlacedTile.Zone.MELD) == 16);

        double maxReach = tiles.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.MELD)
                .mapToDouble(t -> Math.max(Math.abs(t.cx()), Math.abs(t.cz())))
                .max().orElse(0);
        check(String.format("最宽副露伸出到 %.3f，仍在桌面内", maxReach),
                maxReach < TableGeom.TABLE_HALF);

        // 牌墙耗尽 + 满牌河
        int[] fullRiver = new int[TableGeom.RIVER_CAP];
        for (int i = 0; i < fullRiver.length; i++) {
            fullRiver[i] = i % 34;
        }
        TableSnapshot.SeatState drained = new TableSnapshot.SeatState(13, List.of(), fullRiver);
        TableSnapshot empty = new TableSnapshot(
                new TableSnapshot.SeatState[]{drained, drained, drained, drained}, 0, 0, null);
        List<PlacedTile> t2 = Layout.layout(empty);
        check("牌墙 0 张时不画任何墙牌", count(t2, PlacedTile.Zone.WALL) == 0);
        check(String.format("四人满牌河 = %d 张", count(t2, PlacedTile.Zone.RIVER)),
                count(t2, PlacedTile.Zone.RIVER) == 4L * TableGeom.RIVER_CAP);

        // 剩 1 张：只有半墩
        TableSnapshot one = new TableSnapshot(
                new TableSnapshot.SeatState[]{normal, normal, normal, normal}, 1, 0, null);
        check("牌墙剩 1 张时只画 1 张", count(Layout.layout(one), PlacedTile.Zone.WALL) == 1);

        // 牌河比格位多：只摆最近 24 张，而且最后一张必须还在（取尾部，不取头部）
        int over = TableGeom.RIVER_CAP + 2;
        int[] longRiver = new int[over];
        for (int i = 0; i < over; i++) {
            longRiver[i] = i % 34;
        }
        TableSnapshot.SeatState busy = new TableSnapshot.SeatState(13, List.of(), longRiver);
        TableSnapshot s2 = new TableSnapshot(
                new TableSnapshot.SeatState[]{busy, normal, normal, normal}, 20, 0, null);
        List<PlacedTile> t3 = Layout.layout(s2);
        check(String.format("牌河 %d 张时只摆 %d 张", over, TableGeom.RIVER_CAP),
                count(t3, PlacedTile.Zone.RIVER) == TableGeom.RIVER_CAP);
        boolean keepsLast = t3.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.RIVER)
                .anyMatch(t -> t.kind() == longRiver[over - 1]);
        check("超额时最新的那张还在牌河里", keepsLast);
        boolean dropsOldest = t3.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.RIVER)
                .noneMatch(t -> t.kind() == longRiver[0]);
        check("超额时最早那张滚出去了", dropsOldest);
    }

    /**
     * 服务端和客户端共用 {@link ViewSeat} 来决定"你站哪边 = 看哪家"。
     *
     * <p>两边各写一份公式是这个项目最不该重犯的错误 —— 错位了很难看出来
     * （服务端发东家的牌、客户端把西家点亮）。</p>
     */
    private static void viewSeat() {
        check("+X 边 = 東", ViewSeat.of(3.0, 0.2) == 0);
        check("+Z 边 = 南", ViewSeat.of(0.2, 3.0) == 1);
        check("−X 边 = 西", ViewSeat.of(-3.0, -0.2) == 2);
        check("−Z 边 = 北", ViewSeat.of(-0.2, -3.0) == 3);
        check("斜着站归到最近的一边", ViewSeat.of(2.0, 1.0) == 0 && ViewSeat.of(1.0, 2.0) == 1);
        check("正对角按 x 轴优先（确定性）", ViewSeat.of(2.0, -2.0) == 0);
    }

    /**
     * B1.7 摊牌：赢家整手推倒（平放、正面朝天），和牌张再抬高一点跳出来。
     *
     * <p>为什么平放：立着的牌只有一个方向看得见正面，平放是唯一"四面都能看到牌面"的姿态；
     * 对面读倒的问题由结算文字解决（见 ServerTables.announceSettlement）。</p>
     */
    private static void showdown() {
        int[] winnerHand = new int[14];
        for (int i = 0; i < 14; i++) {
            winnerHand[i] = i;
        }
        int winTile = winnerHand[13];
        TableSnapshot.SeatState st = new TableSnapshot.SeatState(14, List.of(), new int[0]);
        TableSnapshot.SeatState plain = TableSnapshot.SeatState.plain(13);
        TableSnapshot snap = new TableSnapshot(
                new TableSnapshot.SeatState[]{st, plain, plain, plain}, 20, -1, null,
                0, winTile, winnerHand);

        List<PlacedTile> tiles = Layout.layout(snap);
        // 其它三家还是立着的（face 朝外），只有摊牌的那家是平放（UP）
        List<PlacedTile> hand = tiles.stream()
                .filter(t -> t.zone() == PlacedTile.Zone.HAND)
                .filter(t -> t.face() == PlacedTile.Face.UP)
                .toList();
        check("摊牌：14 张都推倒了（" + hand.size() + "）", hand.size() == 14);
        check("摊牌：牌面全都看得见", hand.stream().allMatch(t -> t.kind() >= 0));

        double rest = hand.stream().filter(t -> t.kind() != winTile)
                .mapToDouble(PlacedTile::maxY).max().orElse(0);
        double top = hand.stream().filter(t -> t.kind() == winTile)
                .mapToDouble(PlacedTile::maxY).max().orElse(0);
        check(String.format("和牌张抬高了（%.3f > %.3f）", top, rest), top > rest + 1e-9);

        boolean overlap = false;
        outer:
        for (int i = 0; i < tiles.size(); i++) {
            for (int j = i + 1; j < tiles.size(); j++) {
                if (tiles.get(i).intersects(tiles.get(j), 1e-6)) {
                    overlap = true;
                    break outer;
                }
            }
        }
        check("摊牌后排布不重叠", !overlap);
    }

    private static void symmetry() {
        TableSnapshot.SeatState same = TableSnapshot.SeatState.plain(13);
        TableSnapshot s = new TableSnapshot(
                new TableSnapshot.SeatState[]{same, same, same, same}, 83, 0, null);
        List<PlacedTile> tiles = Layout.layout(s);

        double[] handX = new double[4];
        for (PlacedTile t : tiles) {
            if (t.zone() != PlacedTile.Zone.HAND) {
                continue;
            }
            int seat = seatOf(t.cx(), t.cz());
            handX[seat] += Math.abs(seat % 2 == 0 ? t.cx() : t.cz());
        }
        boolean equal = true;
        for (int i = 1; i < 4; i++) {
            equal &= Math.abs(handX[i] - handX[0]) < 1e-9;
        }
        check("四个座位的手牌带完全对称", equal);

        // 每个座位的墙牌数量（缺口方向单独在 wallGap() 里查）
        int[] wallPerSeat = new int[4];
        for (PlacedTile t : tiles) {
            if (t.zone() == PlacedTile.Zone.WALL) {
                wallPerSeat[seatOf(t.cx(), t.cz())]++;
            }
        }
        check(String.format("墙牌总数 = %d + %d + %d + %d = 83", wallPerSeat[0], wallPerSeat[1],
                        wallPerSeat[2], wallPerSeat[3]),
                wallPerSeat[0] + wallPerSeat[1] + wallPerSeat[2] + wallPerSeat[3] == 83);
    }

    // ================================================================
    // 牌墙缺口
    // ================================================================

    /**
     * 缺口必须在<b>开牌墩那一侧</b>：牌从开牌墩起沿出牌方向被吃掉（§13 · 51b），
     * 所以剩下的墩是环上一整段"末尾"，最后一墩就贴在开牌墩前面
     * —— 不是从开牌墩起排 {@code remaining/2} 墩（那画的是被吃掉的那一段）。
     */
    private static void wallGap() {
        TableSnapshot.SeatState same = TableSnapshot.SeatState.plain(13);
        TableSnapshot s = new TableSnapshot(
                new TableSnapshot.SeatState[]{same, same, same, same}, 83, 0, null);

        // 开局 83 张 = 42 墩；发出去 53 张 = 26 墩 + 1 张 -> 缺口从开牌墩起吞掉前 26 墩
        int consumedStacks = (136 - 83) / 2;

        for (int seat = 0; seat < 4; seat++) {
            for (int stack : new int[]{0, 7, 16}) {
                int base = Math.floorMod(seat * TableGeom.WALL_STACKS_PER_SIDE + stack,
                        TableGeom.WALL_STACKS);
                int[] perStack = new int[TableGeom.WALL_STACKS];
                double[] minY = new double[TableGeom.WALL_STACKS];
                Arrays.fill(minY, 9);
                int total = 0;
                for (PlacedTile t : Layout.layout(s, seat, stack)) {
                    if (t.zone() != PlacedTile.Zone.WALL) {
                        continue;
                    }
                    int off = Math.floorMod(ringIndex(t) - base, TableGeom.WALL_STACKS);
                    perStack[off]++;
                    minY[off] = Math.min(minY[off], t.minY());
                    total++;
                }

                int first = -1;
                int last = -1;
                int half = -1;
                for (int k = 0; k < perStack.length; k++) {
                    if (perStack[k] == 0) {
                        continue;
                    }
                    if (first < 0) {
                        first = k;
                    }
                    last = k;
                    if (perStack[k] != 2) {
                        half = k;
                    }
                }

                check(String.format("开牌墩 %d/%d：缺口从开牌墩起吃掉 %d 墩（第一墩在 +%d）",
                        seat, stack, consumedStacks, first), first == consumedStacks);
                check(String.format("开牌墩 %d/%d：最后一墩贴在开牌墩前面（+%d）",
                        seat, stack, last), last == TableGeom.WALL_STACKS - 1);
                check(String.format("开牌墩 %d/%d：半墩只有一处、在缺口那一侧、且落桌面上（只剩下面那张）",
                        seat, stack), half == first && Math.abs(minY[half]) < 1e-9);

                // 每一墩最低的那张都必须贴在桌面上 —— 悬空的那张牌就是这么漏出去的
                boolean noFloat = true;
                for (int k = 0; k < perStack.length; k++) {
                    if (perStack[k] > 0) {
                        noFloat &= minY[k] < 1e-9;
                    }
                }
                check(String.format("开牌墩 %d/%d：没有悬空的牌", seat, stack), noFloat);
                check(String.format("开牌墩 %d/%d：墙牌 %d 张", seat, stack, total), total == 83);
            }
        }

        // 张数为偶数时没有半墩；换个开牌墩（西家右端第 6 墩），缺口跟着走
        TableSnapshot even = new TableSnapshot(
                new TableSnapshot.SeatState[]{same, same, same, same}, 82, 0, null);
        int base = 2 * TableGeom.WALL_STACKS_PER_SIDE + 5;
        int[] perStack = new int[TableGeom.WALL_STACKS];
        for (PlacedTile t : Layout.layout(even, 2, 5)) {
            if (t.zone() == PlacedTile.Zone.WALL) {
                perStack[Math.floorMod(ringIndex(t) - base, TableGeom.WALL_STACKS)]++;
            }
        }
        int half = -1;
        int first = -1;
        for (int k = 0; k < perStack.length; k++) {
            if (perStack[k] != 0 && perStack[k] != 2) {
                half = k;
            }
            if (perStack[k] > 0 && first < 0) {
                first = k;
            }
        }
        check("剩 82 张（偶数）时没有半墩", half < 0);
        check(String.format("剩 82 张时缺口吃掉 %d 墩（第一墩在 +%d）", (136 - 82) / 2, first),
                first == (136 - 82) / 2);
    }

    /**
     * C2：杠补牌从牌尾吃，缺口要长在**开牌墩的另一端**。
     *
     * <p>以前 {@code Layout.wall} 只拿到"还剩几张"，所以每次杠都画成"从牌头又摸走一张"：
     * 头端缺口变大、尾端一张不少。现在把 {@code wallTailDrawn} 一起传进来，两端各画各的缺口。</p>
     */
    private static void wallTail() {
        TableSnapshot.SeatState same = TableSnapshot.SeatState.plain(13);

        // 同样"一共吃掉 54 张"（136 - 82）：尾端吃得越多，头端就吃得越少。
        // T=0：头 54 张，尾端 67 墩是满的；T=1：头 53、尾 1，两端各一个半墩（都只剩下层）；
        // T=2：头 52、尾 2，尾端整墩消失；T=3：头 51、尾 3，尾端再从 66 墩的上面拿一张。
        int[][] expect = {
                // tail, firstStack, firstTiles, lastStack, lastTiles
                {0, 27, 2, 67, 2},
                {1, 26, 1, 67, 1},
                {2, 26, 2, 66, 2},
                {3, 25, 1, 66, 1},
        };
        for (int[] e : expect) {
            int tail = e[0];
            TableSnapshot s = new TableSnapshot(
                    new TableSnapshot.SeatState[]{same, same, same, same}, 82, 0, null,
                    -1, -1, null, tail);
            List<PlacedTile> tiles = Layout.layout(s);
            int[] perStack = new int[TableGeom.WALL_STACKS];
            double[] minY = new double[TableGeom.WALL_STACKS];
            Arrays.fill(minY, 9);
            int count = 0;
            for (PlacedTile t : tiles) {
                if (t.zone() != PlacedTile.Zone.WALL) {
                    continue;
                }
                int k = ringIndex(t);              // 开牌墩 = 东家右端第 0 墩，base = 0
                perStack[k]++;
                minY[k] = Math.min(minY[k], t.minY());
                count++;
            }
            int first = -1;
            int last = -1;
            for (int k = 0; k < perStack.length; k++) {
                if (perStack[k] > 0) {
                    if (first < 0) {
                        first = k;
                    }
                    last = k;
                }
            }
            check(String.format("C2 尾端 %d 张：墙 %d 张", tail, count), count == 82);
            check(String.format("C2 尾端 %d 张：头端第一墩 +%d（%d 张）", tail, first, perStack[first]),
                    first == e[1] && perStack[first] == e[2]);
            check(String.format("C2 尾端 %d 张：尾端最后一墩 +%d（%d 张）", tail, last, perStack[last]),
                    last == e[3] && perStack[last] == e[4]);
            check(String.format("C2 尾端 %d 张：尾端%s", tail,
                            tail == 0 ? "还是满墩（还没杠）" : "不再是满墩（缺口长在这一端）"),
                    tail == 0 ? perStack[67] == 2 : perStack[67] < 2);
            boolean noFloat = true;
            for (int k = 0; k < perStack.length; k++) {
                if (perStack[k] > 0) {
                    noFloat &= minY[k] < 1e-9;
                }
            }
            check(String.format("C2 尾端 %d 张：没有悬空的牌", tail), noFloat);
        }

        // 换一个开牌墩，尾端缺口也要跟着 base 走：base = 西家右端第 6 墩（39 墩）
        int base = 2 * TableGeom.WALL_STACKS_PER_SIDE + 5;
        TableSnapshot moved = new TableSnapshot(
                new TableSnapshot.SeatState[]{same, same, same, same}, 82, 0, null,
                -1, -1, null, 1);
        int[] perStack = new int[TableGeom.WALL_STACKS];
        for (PlacedTile t : Layout.layout(moved, 2, 5)) {
            if (t.zone() == PlacedTile.Zone.WALL) {
                perStack[Math.floorMod(ringIndex(t) - base, TableGeom.WALL_STACKS)]++;
            }
        }
        check("C2 换开牌墩：头端半墩在 +26（仍是开牌墩那一侧）", perStack[26] == 1);
        check("C2 换开牌墩：尾端半墩在 +67（开牌墩前面那一墩）", perStack[67] == 1);
        int total = 0;
        for (int n : perStack) {
            total += n;
        }
        check("C2 换开牌墩：墙牌仍是 82 张（实际 " + total + "）", total == 82);
    }

    /** 由墙牌的世界坐标反推它在 68 墩环上的下标（0..67）。 */
    private static int ringIndex(PlacedTile t) {
        int seat = seatOf(t.cx(), t.cz());
        double along = switch (seat) {
            case 0 -> t.cz();
            case 1 -> -t.cx();
            case 2 -> -t.cz();
            default -> t.cx();
        };
        int perSide = TableGeom.WALL_STACKS_PER_SIDE;
        int i = (int) Math.round(along / TILE_W + (perSide - 1) / 2.0);
        return seat * perSide + i;
    }

    /** 由坐标反推座位（近似即可，只用于自检）。 */
    private static int seatOf(double x, double z) {
        if (Math.abs(x) >= Math.abs(z)) {
            return x >= 0 ? 0 : 2;
        }
        return z >= 0 ? 1 : 3;
    }

    private static List<TableSnapshot> scenarios() {
        List<TableSnapshot> list = new ArrayList<>();
        list.add(TableSnapshot.initial(0));

        int[] river8 = new int[8];
        for (int i = 0; i < river8.length; i++) {
            river8[i] = i;
        }
        List<int[]> twoMelds = new ArrayList<>();
        twoMelds.add(new int[]{1, 2, 3});
        twoMelds.add(new int[]{5, 6, 7});
        TableSnapshot.SeatState mid = new TableSnapshot.SeatState(8, twoMelds, river8);
        TableSnapshot.SeatState plain13 = TableSnapshot.SeatState.plain(13);
        // 8 + 6 = 14 格位，刚好是满的
        list.add(new TableSnapshot(
                new TableSnapshot.SeatState[]{plain13, mid, plain13, plain13}, 50, 1, new int[8]));

        int[] full = new int[TableGeom.RIVER_CAP];
        TableSnapshot.SeatState late = new TableSnapshot.SeatState(4, List.of(), full);
        list.add(new TableSnapshot(
                new TableSnapshot.SeatState[]{late, late, late, late}, 6, 2, null));
        return list;
    }

    // ================================================================
    // 平放牌的几何：盒子长宽必须跟着 faceDir 换轴
    // ================================================================

    /**
     * 2026-12-09 的 bug：{@link TileGeo} 给 UP/DOWN 算局部半宽时写死 {@code lhx=hx / lhy=hz}，
     * faceDir=0/2 时整张牌（不是贴图）被转 90°：
     * <ul>
     *   <li>牌墙全部 faceDir=0 → 四面墙都横躺，17 墩按 {@code TILE_W} 排，相邻墩压进 0.044 格；</li>
     *   <li>东/西两家的牌河横躺，南/北却是竖的。</li>
     * </ul>
     *
     * <p>这里直接量 {@link TileGeo#emit} 发出来的世界 AABB —— 它必须等于
     * {@link PlacedTile} 自己的 {@code sx/sy/sz}，不管 faceDir 是几。</p>
     */
    private static void flatGeometry() {
        // 平放牌的 sx/sz 跟着座位轴走：東/西径向沿 X（sx=TILE_H），南/北径向沿 Z（sz=TILE_H）。
        // faceDir 必须和这套轴一致（牌面顶部朝自己），所以四种 dir 各测一次。
        for (int dir = 0; dir < 4; dir++) {
            boolean even = dir % 2 == 0;
            double sx = even ? TILE_H : TILE_W;
            double sz = even ? TILE_W : TILE_H;
            checkFlatBox("牌河 dir=" + dir, sx, TILE_T, sz, dir, PlacedTile.Face.UP);
            checkFlatBox("牌墙 dir=" + dir, sx, TILE_T, sz, dir, PlacedTile.Face.DOWN);
            checkFlatBox("副露 dir=" + dir, sx, TILE_T, sz, dir, PlacedTile.Face.UP);
        }

        for (int seat = 0; seat < 4; seat++) {
            final int s = seat;
            List<PlacedTile> row = new ArrayList<>();
            Layout.river(row, seat, new int[]{0, 1, 2, 3, 4, 5});
            // 六个列按切向坐标排序（西/南的 along 是负方向，排序后仍是同一排）
            row.sort((a, b) -> Double.compare(
                    s % 2 == 0 ? a.cz() : a.cx(),
                    s % 2 == 0 ? b.cz() : b.cx()));
            check("座位 " + seat + " 牌河 6 张", row.size() == 6);
            for (int i = 0; i + 1 < row.size(); i++) {
                double gap = (s % 2 == 0
                        ? row.get(i + 1).cz() - row.get(i).cz()
                        : row.get(i + 1).cx() - row.get(i).cx()) - TILE_W;
                checkNear("座位 " + seat + " 河 " + i + "→" + (i + 1) + " 切向缝",
                        gap, TableGeom.RIVER_COL_STEP - TILE_W, 1e-4);
            }
            check("座位 " + seat + " 牌河牌面顶朝桌心（萬朝自己）",
                    row.get(0).faceDir() == ((seat + 2) & 3));
        }
    }

    private static void checkFlatBox(String what, double sx, double sy, double sz,
                                     int dir, PlacedTile.Face face) {
        PlacedTile t = new PlacedTile(0, 0, 0, 0, sx, sy, sz, face,
                PlacedTile.Zone.RIVER, dir);
        float[] b = {Float.MAX_VALUE, -Float.MAX_VALUE,
                Float.MAX_VALUE, -Float.MAX_VALUE,
                Float.MAX_VALUE, -Float.MAX_VALUE};
        TileGeo.emit(t, 0f, (slot,
                             x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3,
                             nx, ny, nz) -> {
            include(b, x0, y0, z0);
            include(b, x1, y1, z1);
            include(b, x2, y2, z2);
            include(b, x3, y3, z3);
        });
        checkNear(what + " x 宽", b[1] - b[0], sx, 1e-4);
        checkNear(what + " y 高", b[3] - b[2], sy, 1e-4);
        checkNear(what + " z 深", b[5] - b[4], sz, 1e-4);
    }

    private static void carvedTiles() {
        for (int kind = 0; kind < TileAtlas.KINDS; kind++) {
            int[] shell = TileAtlas.rect(TileAtlas.SHELL + kind);
            check("色层、表层左右分区且槽壁轮廓重合 " + kind,
                    shell[0] >= TileAtlas.SIZE / 2 && shell[2] <= TileAtlas.SIZE && shell[3] <= TileAtlas.SIZE
                    && Arrays.equals(shell, TileAtlas.rect(TileAtlas.GROOVE_RIM + kind))
                    && Arrays.equals(shell, TileAtlas.rect(TileAtlas.GROOVE_WALL + kind)));
            PlacedTile t = new PlacedTile(kind, 0, 0, 0, TILE_W, TILE_H, TILE_T,
                    PlacedTile.Face.SOUTH, PlacedTile.Zone.HAND, 0);
            float[] depth = new float[TileAtlas.SLOT_COUNT];
            int[] faces = new int[TileAtlas.SLOT_COUNT];
            TileGeo.emit(t, 0, (slot, x0,y0,z0, x1,y1,z1, x2,y2,z2, x3,y3,z3, nx,ny,nz) -> {
                depth[slot] = z0;
                faces[slot]++;
            });
            check("牌面有两层内壁且色槽深度正确 " + kind,
                    faces[kind] == 1 && faces[TileAtlas.SHELL + kind] == 1
                    && depth[kind] < depth[TileAtlas.GROOVE_WALL + kind]
                    && depth[TileAtlas.GROOVE_WALL + kind] < depth[TileAtlas.GROOVE_RIM + kind]
                    && depth[TileAtlas.GROOVE_RIM + kind] < depth[TileAtlas.SHELL + kind]
                    && Math.abs(depth[TileAtlas.SHELL + kind] - depth[kind] - TileGeo.ENGRAVING) < 1e-6);
            check("牌身两层贯穿四角 " + kind, faces[TileAtlas.BACK_EDGE] == 16
                    && faces[TileAtlas.SIDE_SLOT] == 8 && faces[TileAtlas.FACE_EDGE] == 8);
        }
        for (var face : PlacedTile.Face.values()) {
            boolean flat = !face.isHorizontal();
            var hidden = new PlacedTile(face == PlacedTile.Face.DOWN ? 7 : -1, 0,0,0,
                    TILE_W, flat ? TILE_T : TILE_H, flat ? TILE_H : TILE_T, face, PlacedTile.Zone.WALL, 3);
            int[] leaks = {0};
            TileGeo.emit(hidden, 0, (slot, x0,y0,z0, x1,y1,z1, x2,y2,z2, x3,y3,z3, nx,ny,nz) -> {
                if (slot < TileAtlas.KINDS || slot >= TileAtlas.SHELL) leaks[0]++;
            });
            check("未公开的牌不显示字色和凹槽 " + face, leaks[0] == 0);
        }
        for (int seat = 0; seat < 4; seat++) {
            PlacedTile marker = TileGeo.dealer(seat);
            check("庄牌在本座位左侧、避开手牌 " + seat, marker.face() == Layout.outward(seat)
                    && Math.min(Math.abs(marker.cx()), Math.abs(marker.cz())) - .082 > TableGeom.HAND_SPAN/2
                    && Math.max(Math.abs(marker.cx()), Math.abs(marker.cz())) + .046 < BAND_OUT
                    && Math.abs(marker.cy() - marker.sy()/2) < 1e-6);
        }
        boolean valid = true;
        for (var f : TableParts.faces()) {
            for (int i = 0; i < f.n; i++) {
                valid &= f.u[i] >= 0 && f.u[i] <= 1 && f.v[i] >= 0 && f.v[i] <= 1
                        && f.y[i] >= 0 && f.y[i] <= TableParts.totalHeight() + 1e-5;
            }
        }
        check("桌体、牙板和横撑顶点在高度及图集范围内", valid);
    }

    private static void include(float[] b, float x, float y, float z) {
        b[0] = Math.min(b[0], x);
        b[1] = Math.max(b[1], x);
        b[2] = Math.min(b[2], y);
        b[3] = Math.max(b[3], y);
        b[4] = Math.min(b[4], z);
        b[5] = Math.max(b[5], z);
    }

    private static long count(List<PlacedTile> tiles, PlacedTile.Zone zone) {
        return tiles.stream().filter(t -> t.zone() == zone).count();
    }

    // ================================================================
    // 理牌（D6）
    // ================================================================

    /**
     * 三种显示顺序都只重排"摸牌位之前"的那一段，最后一张永远不动。
     *
     * <p>这条断言写的是**约定**，不是实现：服务端用最后一位表示摸到的牌
     * （{@code SnapshotLink.handForDisplay}），客户端换排法不能把这个信息弄丢。</p>
     */
    private static void handOrder() {
        // 一手 13 张：0(2) 9(3) 18/20/22(各1) 27(2) 31 33，最后 5 是刚摸到的
        int[] hand = {0, 0, 9, 9, 9, 18, 20, 22, 27, 27, 31, 33, 5};
        int drawn = hand[hand.length - 1];

        check("碰后全手理牌", Arrays.equals(new int[]{1,2,3,4,5},
                HandOrder.apply(new int[]{2,3,4,5,1}, HandOrder.Mode.SUIT, false)));
        check("真实摸牌独立", HandOrder.apply(new int[]{2,3,4,5,1}, HandOrder.Mode.SUIT, true)[4] == 1);
        int[] suit = HandOrder.apply(hand, HandOrder.Mode.SUIT);
        check("按牌种：长度不变", suit.length == hand.length);
        check("按牌种：摸牌位还在最后", suit[suit.length - 1] == drawn);
        check("按牌种：前面按 kind 升序", ascending(suit, 0, suit.length - 1));
        check("按牌种：牌张只换顺序、没多没少", sameMultiset(suit, hand));

        int[] honor = HandOrder.apply(hand, HandOrder.Mode.HONOR_FIRST);
        check("字牌优先：摸牌位还在最后", honor[honor.length - 1] == drawn);
        boolean sawNumber = false;
        boolean honorFirst = true;
        for (int i = 0; i < honor.length - 1; i++) {
            boolean isHonor = Tile.isHonor(honor[i]);
            if (!isHonor) {
                sawNumber = true;
            } else if (sawNumber) {
                honorFirst = false;               // 字牌出现在数字牌之后
            }
        }
        check("字牌优先：风/箭全部排在数字牌前面", honorFirst);
        check("字牌优先：牌张没多没少", sameMultiset(honor, hand));

        int[] byCount = HandOrder.apply(hand, HandOrder.Mode.COUNT);
        check("按张数：摸牌位还在最后", byCount[byCount.length - 1] == drawn);
        check("按张数：牌张没多没少", sameMultiset(byCount, hand));
        // 9 是三张（碰到摸牌位之前最多），应该排第一；0/27 各两张排其后；单张最后
        int[] expectHead = {9, 9, 9, 0, 0, 27, 27, 18, 20, 22, 31, 33};
        check("按张数：三张 -> 对子 -> 单张，同数按牌种", Arrays.equals(
                Arrays.copyOf(byCount, byCount.length - 1), expectHead));

        check("重复调用是幂等的（按牌种）",
                Arrays.equals(HandOrder.apply(suit, HandOrder.Mode.SUIT), suit));
        check("换排法再换回来还是原顺序",
                Arrays.equals(HandOrder.apply(HandOrder.apply(hand, HandOrder.Mode.HONOR_FIRST),
                        HandOrder.Mode.SUIT), suit));

        check("空手牌不炸", HandOrder.apply(new int[0], HandOrder.Mode.COUNT).length == 0);
        check("null 当空手牌", HandOrder.apply(null, null).length == 0);
        check("单张保持原样", Arrays.equals(HandOrder.apply(new int[]{7}, HandOrder.Mode.COUNT),
                new int[]{7}));
        check("null 模式按牌种处理", Arrays.equals(HandOrder.apply(hand, null), suit));
    }

    /** 前 {@code [from, to)} 段是否非降序。 */
    private static boolean ascending(int[] a, int from, int to) {
        for (int i = from + 1; i < to; i++) {
            if (a[i - 1] > a[i]) {
                return false;
            }
        }
        return true;
    }

    /** 两个数组是不是同一副牌（逐 kind 计数相等）。 */
    private static boolean sameMultiset(int[] a, int[] b) {
        int[] count = new int[34];
        for (int k : a) {
            count[k]++;
        }
        for (int k : b) {
            count[k]--;
        }
        for (int c : count) {
            if (c != 0) {
                return false;
            }
        }
        return true;
    }
}
