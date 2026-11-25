package mahjong.mc.layout;

import java.util.ArrayList;
import java.util.List;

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

        section("极端局面");
        extremes();

        section("四座位对称");
        symmetry();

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

    private static void check(String what, boolean ok) {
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

        // 每个座位的墙牌数量相同
        int[] wallPerSeat = new int[4];
        for (PlacedTile t : tiles) {
            if (t.zone() == PlacedTile.Zone.WALL) {
                wallPerSeat[seatOf(t.cx(), t.cz())]++;
            }
        }
        // 牌墙从東起按顺序消耗，所以张数应当是"前几边满、后面递减到 0"的形状
        boolean prefix = true;
        for (int i = 1; i < 4; i++) {
            prefix &= wallPerSeat[i] <= wallPerSeat[i - 1];
        }
        check("牌墙按东起顺序消耗，张数逐边递减到 0", prefix);
        check(String.format("墙牌总数 = %d + %d + %d + %d = 83", wallPerSeat[0], wallPerSeat[1],
                        wallPerSeat[2], wallPerSeat[3]),
                wallPerSeat[0] + wallPerSeat[1] + wallPerSeat[2] + wallPerSeat[3] == 83);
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

    private static long count(List<PlacedTile> tiles, PlacedTile.Zone zone) {
        return tiles.stream().filter(t -> t.zone() == zone).count();
    }
}
