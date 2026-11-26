package mahjong.mc.layout;

import java.util.ArrayList;
import java.util.List;

import static mahjong.mc.layout.TableGeom.BAND_IN;
import static mahjong.mc.layout.TableGeom.DRAWN_GAP;
import static mahjong.mc.layout.TableGeom.MELD_GAP;
import static mahjong.mc.layout.TableGeom.RIVER_COLS;
import static mahjong.mc.layout.TableGeom.RIVER_IN;
import static mahjong.mc.layout.TableGeom.RIVER_ROW_STEP;
import static mahjong.mc.layout.TableGeom.TILE_H;
import static mahjong.mc.layout.TableGeom.TILE_T;
import static mahjong.mc.layout.TableGeom.TILE_W;
import static mahjong.mc.layout.TableGeom.WALL_R;
import static mahjong.mc.layout.TableGeom.WALL_STACKS_PER_SIDE;

/**
 * 把一份 {@link TableSnapshot} 变成桌面上**每一张牌的位置**。
 *
 * <p>纯函数、无状态、零 Minecraft 依赖。整个渲染层只是它的消费者。</p>
 *
 * <h2>坐标约定</h2>
 * <p>每个座位用 {@code (along, r)} 两个量描述位置：</p>
 * <ul>
 *   <li>{@code r}：离桌心的径向距离</li>
 *   <li>{@code along}：沿桌边方向的偏移。<b>{@code +along} 是该座位的左手边</b></li>
 * </ul>
 * <p>四个座位统一用这一套，所以摆牌逻辑只写一遍。</p>
 *
 * <h2>为什么手牌和副露共用一条带</h2>
 * <p>每碰一次：手牌 −2、副露 +3，但总格位永远接近 14。所以副露从<b>右边</b>长出来，
 * 手牌被往左挤，整条带尽量居中。杠更特殊：明杠 4 张占 4 个格位。</p>
 */
public final class Layout {

    private Layout() {
    }

    // ================================================================
    // 入口
    // ================================================================

    /** 算出整张桌子上的所有牌（牌墙从东家那端开始，等价于 {@code layout(s, 0, 0)}）。 */
    public static List<PlacedTile> layout(TableSnapshot s) {
        return layout(s, 0, 0);
    }

    /**
     * 算出整张桌子上的所有牌。
     *
     * @param startSeat  开牌墩所在的座位（0=東）
     * @param startStack 从该座位牌墙<b>右端</b>数第几墩（0 起）
     */
    public static List<PlacedTile> layout(TableSnapshot s, int startSeat, int startStack) {
        List<PlacedTile> out = new ArrayList<>(256);
        for (int seat = 0; seat < 4; seat++) {
            TableSnapshot.SeatState st = s.seats()[seat];
            boolean mine = seat == s.viewerSeat();
            band(out, seat, st, mine ? s.viewerHand() : null);
            river(out, seat, st.river());
        }
        wall(out, s.wallRemaining(), startSeat, startStack);
        return out;
    }

    // ================================================================
    // 座位坐标系
    // ================================================================

    /** 把座位的 {@code (along, r)} 换成世界 x。 */
    static double wx(int seat, double along, double r) {
        switch (seat) {
            case 0:
                return r;          // 東：径向 +X，切向 +Z
            case 1:
                return -along;     // 南：径向 +Z，切向 −X
            case 2:
                return -r;         // 西：径向 −X，切向 −Z
            default:
                return along;      // 北：径向 −Z，切向 +X
        }
    }

    /** 把座位的 {@code (along, r)} 换成世界 z。 */
    static double wz(int seat, double along, double r) {
        switch (seat) {
            case 0:
                return along;
            case 1:
                return r;
            case 2:
                return -along;
            default:
                return -r;
        }
    }

    /** 该座位"朝外"（背离桌心）的世界方向，也就是自己手牌正面的朝向。 */
    static PlacedTile.Face outward(int seat) {
        switch (seat) {
            case 0:
                return PlacedTile.Face.EAST;
            case 1:
                return PlacedTile.Face.SOUTH;
            case 2:
                return PlacedTile.Face.WEST;
            default:
                return PlacedTile.Face.NORTH;
        }
    }

    /**
     * 在某个座位的坐标系里放一张牌。
     *
     * @param tang 沿桌边方向的尺寸
     * @param vert 垂直尺寸
     * @param rad  径向尺寸
     */
    static PlacedTile place(int seat, int kind, double along, double r, double y,
                            double tang, double vert, double rad,
                            PlacedTile.Face face, PlacedTile.Zone zone, int faceDir) {
        double sx;
        double sz;
        if (seat % 2 == 0) {
            sx = rad;      // 東/西：径向沿 X
            sz = tang;
        } else {
            sx = tang;
            sz = rad;
        }
        return new PlacedTile(kind, wx(seat, along, r), y, wz(seat, along, r), sx, vert, sz, face, zone, faceDir);
    }

    // ================================================================
    // 手牌 + 副露：一条带
    // ================================================================

    /** 一个格位：牌 id、区域、前置空隙、宽度。 */
    private record Slot(int kind, PlacedTile.Zone zone, double pre, double width) {
    }

    static void band(List<PlacedTile> out, int seat, TableSnapshot.SeatState st, int[] ownHand) {
        List<Slot> slots = new ArrayList<>(20);

        // 副露在最右边（along 最小），组与组之间留空隙
        List<int[]> melds = st.melds() == null ? List.of() : st.melds();
        for (int m = 0; m < melds.size(); m++) {
            int[] meld = melds.get(m);
            for (int i = 0; i < meld.length; i++) {
                double pre = (i == 0 && m > 0) ? MELD_GAP : 0;
                // 副露平放，但<b>仍然占一个标准格位</b>（沿桌边方向 TILE_W），
                // 这样它和手牌、和桌面贴图上的 14 格线，用的是同一个节距。
                slots.add(new Slot(meld[i], PlacedTile.Zone.MELD, pre, TILE_W));
            }
        }

        // 手牌：13 张或 14 张；14 张时最后一张是摸到的，单独隔开放在最左
        int handCount = st.handCount();
        boolean holdingDrawn = handCount % 3 == 2;
        for (int i = 0; i < handCount; i++) {
            boolean drawn = holdingDrawn && i == handCount - 1;
            int kind = (ownHand != null && i < ownHand.length) ? ownHand[i] : -1;
            slots.add(new Slot(kind, PlacedTile.Zone.HAND, drawn ? DRAWN_GAP : 0, TILE_W));
        }

        if (slots.isEmpty()) {
            return;
        }

        double span = 0;
        for (Slot s : slots) {
            span += s.pre + s.width;
        }

        // 手牌和副露各占一条独立的环带：手牌立在外圈，副露平放在它里侧。
        // 两条带的格位节距都是 TILE_W，所以沿桌边方向永远对齐。
        double handR = TableGeom.bandCenter();
        double meldR = TableGeom.meldCenter();

        double a = -span / 2;
        for (Slot s : slots) {
            a += s.pre;
            double along = a + s.width / 2;
            if (s.zone == PlacedTile.Zone.MELD) {
                // 平放：(切向, 垂直, 径向) = (TILE_W, TILE_T, TILE_H)
                // 牌面顶部朝桌心，主人从外侧看才是正的
                out.add(place(seat, s.kind, along, meldR, TILE_T / 2,
                        TILE_W, TILE_T, TILE_H, PlacedTile.Face.UP, PlacedTile.Zone.MELD,
                        (seat + 2) & 3));
            } else {
                // 立着：(切向, 垂直, 径向) = (TILE_W, TILE_H, TILE_T)
                out.add(place(seat, s.kind, along, handR, TILE_H / 2,
                        TILE_W, TILE_H, TILE_T, outward(seat), PlacedTile.Zone.HAND, 0));
            }
            a += s.width;
        }
    }

    // ================================================================
    // 牌河：6 列 × 4 行，外向排
    // ================================================================

    static void river(List<PlacedTile> out, int seat, int[] tiles) {
        if (tiles == null) {
            return;
        }
        int n = Math.min(tiles.length, TableGeom.RIVER_CAP);
        for (int i = 0; i < n; i++) {
            int col = i % RIVER_COLS;
            int row = i / RIVER_COLS;
            double along = (col - (RIVER_COLS - 1) / 2.0) * TILE_W;
            double r = RIVER_IN + row * RIVER_ROW_STEP + TILE_H / 2;
            // 平放，正面朝上；牌面顶部朝桌心，打牌的人从外侧看是正的
            out.add(place(seat, tiles[i], along, r, TILE_T / 2,
                    TILE_W, TILE_T, TILE_H, PlacedTile.Face.UP, PlacedTile.Zone.RIVER,
                    (seat + 2) & 3));
        }
    }

    // ================================================================
    // 牌墙：方环，四边各 17 墩
    // ================================================================

    /**
     * 牌墙。牌从开牌墩开始沿出牌方向消耗，所以缺口从开牌墩那一头扩大；
     * 杠后补牌从另一端取。
     *
     * <p><b>注意</b>：规则 §13 · 51b 已定"开牌墩由骰子定"；这里按 {@code (startSeat, startStack)}
     * 把 68 墩排成一个环，缺口从开牌墩开始。</p>
     */
    static void wall(List<PlacedTile> out, int remaining, int startSeat, int startStack) {
        if (remaining <= 0) {
            return;
        }
        int stacks = (remaining + 1) / 2;
        int base = Math.floorMod(startSeat * WALL_STACKS_PER_SIDE + startStack,
                TableGeom.WALL_STACKS);
        for (int k = 0; k < stacks; k++) {
            int idx = (base + k) % TableGeom.WALL_STACKS;
            int seat = idx / WALL_STACKS_PER_SIDE;
            int i = idx % WALL_STACKS_PER_SIDE;
            double along = (i - (WALL_STACKS_PER_SIDE - 1) / 2.0) * TILE_W;
            int tilesInStack = Math.min(2, remaining - 2 * k);
            for (int t = 0; t < tilesInStack; t++) {
                double y = TILE_T / 2 + t * TILE_T;
                out.add(place(seat, -1, along, WALL_R, y,
                        TILE_W, TILE_T, TILE_H, PlacedTile.Face.DOWN, PlacedTile.Zone.WALL, 0));
            }
        }
    }
}
