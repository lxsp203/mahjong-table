package mahjong.mc.layout;

import java.util.ArrayList;
import java.util.List;

/**
 * 发牌动画的几何：53 张牌从牌墙的哪一墩、飞到哪一只手。
 *
 * <p>纯数学，零 MC 依赖，渲染器只负责按进度插值。规则见 {@code 规则总表-v2.md} §13：
 * 每人 2 墩（4 张）× 3 圈，庄家再跳牌 2 张、其余各 1 张 —— 庄 14、闲 13。</p>
 */
public final class DealPlan {

    /** 发出去多少张：13 × 4 + 庄家第 14 张。 */
    public static final int DEALT = 53;
    /** 每张牌飞多久（tick）。 */
    public static final int FLIGHT_TICKS = 8;
    /** 整个发牌动画多长：最后一张起飞 + 飞行时间。 */
    public static final int TOTAL_TICKS = DEALT + FLIGHT_TICKS;
    /** 骰子滚多久（tick）—— 发牌动画之前还要等它停稳。 */
    public static final int ROLL_TICKS = 45;

    /**
     * 一局从"开始"到"能看明白牌面"一共多少 tick（骰子 + 发牌）。
     *
     * <p><b>服务端要按这个数压住第一个动作</b>：牌局在服务端，动画在客户端，如果开局就出牌，
     * 动画还没放完牌河就先多了一张（2026-11-27 实机踩到）。开桌节奏属于牌桌，不属于动画。</p>
     */
    public static final int PRESENT_TICKS = ROLL_TICKS + TOTAL_TICKS;

    /** 一张被发的牌：从 (sx, sy, sz) 飞到 (tx, ty, tz)，尺寸/朝向用手牌的。 */
    public record Flight(int kind, PlacedTile.Face face, int wallDir,
                         double sx, double sy, double sz,
                         double tx, double ty, double tz) {
    }

    private DealPlan() {
    }

    /**
     * 发牌动画进行到 {@code ticks} 时，墙上**还剩几张**。
     *
     * <p>这是发牌动画的另一半：每飞出一张，墙上就得少一张 —— 否则飞出去的那张会在原地留个
     * <b>分身</b>（飞行牌就是从那一墩起飞的）。所以缺口不是"发完才出现"，而是跟着一张张长出来。</p>
     *
     * <p><b>时间线</b>：掷骰（{@code ticks < 0}，约 45 tick）满环 {@code final + 53}；
     * 发牌期间一张张减；{@code ticks >= TOTAL_TICKS} 之后等于服务端给的最终张数。
     * 早先 {@code ticks <= 0} 被直接当成"发完了"，于是掷骰那两秒就画成满缺口、发牌一开始又跳回满环
     * —— 2026-12-01 实机看不出是"长出来的"，只看到"一开始就有"。</p>
     *
     * @param finalCount 服务端视图里的最终剩余张数（正常是 83）
     * @param ticks      发牌动画进度（tick，可为负）
     */
    public static int wallDuringDeal(int finalCount, float ticks) {
        if (ticks >= TOTAL_TICKS) {
            return finalCount;
        }
        if (ticks <= 0f) {
            return finalCount + DEALT;          // 还没开始飞：满环，一张都没少
        }
        int started = Math.min(DEALT, (int) ticks + 1);
        return finalCount + (DEALT - started);
    }

    /**
     * 生成发牌动画。
     *
     * @param dealer 庄家座位
     */
    public static List<Flight> build(TableSnapshot snap, int startSeat, int startStack, int dealer) {
        List<List<PlacedTile>> hands = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            List<PlacedTile> band = new ArrayList<>();
            Layout.band(band, seat, snap.seats()[seat],
                    seat == snap.viewerSeat() ? snap.viewerHand() : null);
            List<PlacedTile> hand = new ArrayList<>();
            for (PlacedTile t : band) {
                if (t.zone() == PlacedTile.Zone.HAND) {
                    hand.add(t);
                }
            }
            hands.add(hand);
        }

        int base = Math.floorMod(startSeat * TableGeom.WALL_STACKS_PER_SIDE + startStack,
                TableGeom.WALL_STACKS);
        List<Flight> out = new ArrayList<>(DEALT);
        for (int i = 0; i < DEALT; i++) {
            int seat;
            int slot;
            if (i < 48) {
                // 3 圈 × 4 家 × 4 张
                int round = i / 16;
                int within = i % 16;
                seat = (dealer + within / 4) % 4;
                slot = round * 4 + within % 4;
            } else {
                // 庄家跳牌 2 张，其余三家各 1 张
                int k = i - 48;
                if (k < 2) {
                    seat = dealer;
                    slot = 12 + k;
                } else {
                    seat = (dealer + k - 1) % 4;
                    slot = 12;
                }
            }
            List<PlacedTile> hand = hands.get(seat);
            if (slot >= hand.size()) {
                continue;
            }
            PlacedTile target = hand.get(slot);

            // 源：牌墙序列的第 i 张。一墩 2 张，**先拿上面那张、再拿下面那张** ——
            // 反过来（先下后上）在物理上不可能，而且发出去 53 张是奇数，
            // 最后会剩下一张"下层被抽走、上层悬在半空"的牌（真踩过）。
            int idx = (base + i / 2) % TableGeom.WALL_STACKS;
            int wSeat = idx / TableGeom.WALL_STACKS_PER_SIDE;
            int wK = idx % TableGeom.WALL_STACKS_PER_SIDE;
            double along = (wK - (TableGeom.WALL_STACKS_PER_SIDE - 1) / 2.0) * TableGeom.TILE_W;
            double y = TableGeom.TILE_T / 2 + (1 - i % 2) * TableGeom.TILE_T;

            out.add(new Flight(target.kind(), target.face(), (wSeat + 2) & 3,
                    Layout.wx(wSeat, along, TableGeom.WALL_R), y,
                    Layout.wz(wSeat, along, TableGeom.WALL_R),
                    target.cx(), target.cy(), target.cz()));
        }
        return out;
    }
}
