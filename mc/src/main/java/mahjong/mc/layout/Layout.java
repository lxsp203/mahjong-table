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

    /** 凸边（桌沿台阶）高出绒布多少 —— 摊牌的牌要抬到它上面，不然会切进木头里。 */
    private static final double LIP_Y = 0.04;

    private Layout() {
    }

    // ================================================================
    // 入口
    // ================================================================

    /** 算出整张桌子上的所有牌（开牌墩默认在东家那面墙的右端，等价于 {@code layout(s, 0, 0)}）。 */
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
            boolean winner = seat == s.winnerSeat();
            int[] faceHand = mine ? s.viewerHand() : (winner ? s.winnerHand() : null);
            // 摊牌：赢家整手推倒（平放、正面朝天），和牌张再抬一档跳出来
            band(out, seat, st, faceHand, winner, s.winTile());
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
        band(out, seat, st, ownHand, false, -1);
    }

    /**
     * 手牌 + 副露。
     *
     * @param faceHand 这个座位**看得见的牌面**（自己的手牌 / 摊牌后赢家的手牌），别人传 null
     * @param flat     true = 推倒摊牌：整手平放、正面朝天
     * @param winTile  和牌张（摊牌时抬高一档单独挑出来），-1 = 无
     */
    static void band(List<PlacedTile> out, int seat, TableSnapshot.SeatState st, int[] faceHand,
                     boolean flat, int winTile) {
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
            int kind = (faceHand != null && i < faceHand.length) ? faceHand[i] : -1;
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
        // 摊牌用平放，进深变成牌高：往外挪到刚好不压副露的位置，并抬到凸边之上
        double flatR = TableGeom.MELD_OUT + TILE_H / 2;
        double flatY = LIP_Y + TILE_T / 2;

        double a = -span / 2;
        boolean highlighted = false;
        for (Slot s : slots) {
            a += s.pre;
            double along = a + s.width / 2;
            if (s.zone == PlacedTile.Zone.MELD) {
                // 平放：(切向, 垂直, 径向) = (TILE_W, TILE_T, TILE_H)
                // 牌面顶部朝桌心，主人从外侧看才是正的
                out.add(place(seat, s.kind, along, meldR, TILE_T / 2,
                        TILE_W, TILE_T, TILE_H, PlacedTile.Face.UP, PlacedTile.Zone.MELD,
                        (seat + 2) & 3));
            } else if (flat) {
                // 摊牌：整手推倒。和牌张抬高一档，让它从一排平放的牌里跳出来
                boolean win = !highlighted && winTile >= 0 && s.kind == winTile;
                if (win) {
                    highlighted = true;
                }
                out.add(place(seat, s.kind, along, flatR, flatY + (win ? 0.03 : 0),
                        TILE_W, TILE_T, TILE_H, PlacedTile.Face.UP, PlacedTile.Zone.HAND,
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

    /**
     * 牌河：6 列 × 4 行 = 24 格位。
     *
     * <p>一家的出牌次数可能超过 24（每杠一次多打一张，理论上限 26）。格位是桌面上的物理
     * 约束，改不了，所以<b>超了就只摆最近 24 张</b> —— 老的自然滚出去（真实牌桌上牌河
     * 也就二十来张，多了本来也要拢一拢）。注意这里是取<b>尾部</b>，不是取头部：
     * 取头部会让最新的那张牌看不见，而那正是所有人最关心的一张。</p>
     */
    static void river(List<PlacedTile> out, int seat, int[] tiles) {
        if (tiles == null) {
            return;
        }
        int n = Math.min(tiles.length, TableGeom.RIVER_CAP);
        int from = tiles.length - n;
        for (int i = 0; i < n; i++) {
            int col = i % RIVER_COLS;
            int row = i / RIVER_COLS;
            double along = (col - (RIVER_COLS - 1) / 2.0) * TILE_W;
            double r = RIVER_IN + row * RIVER_ROW_STEP + TILE_H / 2;
            // 平放，正面朝上；牌面顶部朝桌心，打牌的人从外侧看是正的
            out.add(place(seat, tiles[from + i], along, r, TILE_T / 2,
                    TILE_W, TILE_T, TILE_H, PlacedTile.Face.UP, PlacedTile.Zone.RIVER,
                    (seat + 2) & 3));
        }
    }

    // ================================================================
    // 牌墙：方环，四边各 17 墩
    // ================================================================

    /**
     * 牌墙。牌从开牌墩起沿出牌方向被吃掉（§13 · 51b），所以<b>剩下的墩在环上排成一整段
     * "末尾"</b>：缺口紧贴开牌墩、朝出牌方向扩大，而不是反过来。
     *
     * <p>换句话说：开牌墩是缺口的第一墩，不是牌墙的第一墩。别写成"从开牌墩起排
     * <code>remaining/2</code> 墩"——那样画出来的是被吃掉的那一段。</p>
     *
     * <p><b>半墩只在缺口那一侧，而且是下面的那张</b>：发出去 53 张是奇数，开牌墩那一墩
     * 上层先被拿走、剩的是压在下层的那张（牌只能从上面拿）。所以张数为奇数时，
     * 第一墩画 1 张、<b>落在桌面上</b>；后面的墩都是满的。</p>
     *
     * <p>⚠️ 这一条和 {@code DealPlan} 的取牌层序是一对：谁先拿、剩哪张，两处必须同时改。
     * 早期两处都按"先下后上"写，结果剩下的是上层那张 —— 看起来就是一张牌悬在半空。</p>
     *
     * <p>杠后补牌从另一端取（{@code Wall.drawTail()} 取序列末尾），视觉上就是<b>开牌墩前面
     * 那一墩</b>。本方法只按 {@code remaining} 画，不知道已经补过几个杠，所以
     * "另一端也让出一张"这件事现在还没画出来——接逻辑层时把补牌张数一起传进来即可。</p>
     */
    static void wall(List<PlacedTile> out, int remaining, int startSeat, int startStack) {
        if (remaining <= 0) {
            return;
        }
        int stacks = (remaining + 1) / 2;
        int base = Math.floorMod(startSeat * WALL_STACKS_PER_SIDE + startStack,
                TableGeom.WALL_STACKS);
        // 牌从 base 起被吃掉，所以剩下的 stacks 墩是环上"最后一段"：从 base 往回数 stacks 墩，
        // 也就是说 base 本身已经空了，最后一张牌落在 base 的前一墩（杠就从那里补）
        int start = Math.floorMod(base + TableGeom.WALL_STACKS - stacks, TableGeom.WALL_STACKS);
        // 奇数张 -> 缺口那一墩只剩下面那张（上层先被拿走）
        int headTiles = (remaining & 1) == 1 ? 1 : 2;
        for (int k = 0; k < stacks; k++) {
            int idx = (start + k) % TableGeom.WALL_STACKS;
            int seat = idx / WALL_STACKS_PER_SIDE;
            int i = idx % WALL_STACKS_PER_SIDE;
            double along = (i - (WALL_STACKS_PER_SIDE - 1) / 2.0) * TILE_W;
            int tilesInStack = k == 0 ? headTiles : 2;
            for (int t = 0; t < tilesInStack; t++) {
                double y = TILE_T / 2 + t * TILE_T;
                out.add(place(seat, -1, along, WALL_R, y,
                        TILE_W, TILE_T, TILE_H, PlacedTile.Face.DOWN, PlacedTile.Zone.WALL, 0));
            }
        }
    }
}
