package mahjong.mc.layout;

import java.util.List;

/**
 * 布局函数的输入：**一个时刻的牌桌状态**。
 *
 * <p>刻意和逻辑层解耦：这里只有"张数 / 牌 id / 已打出的牌"，
 * 不引用 {@code mahjong.game} 的任何类型。接 MC 时由服务端把
 * {@code GameState} 翻译成这个结构。</p>
 *
 * <p><b>反作弊边界</b>：别人的暗牌在这里只能是 {@code -1}（张数知道，牌面不知道）。
 * 所以这个结构可以整份发给客户端 —— 它本来就是"公开信息 + 自己的手牌"。</p>
 *
 * @param seats         四个座位，下标 0=東 1=南 2=西 3=北
 * @param wallRemaining 牌墙剩余张数
 * @param viewerSeat    观看者坐哪
 * @param viewerHand    观看者自己的手牌（长度 = {@code seats[viewerSeat].handCount()}），可为 null
 * @param winnerSeat    本局赢家（-1 = 没结束 / 流局）；有值时它的手牌**推倒亮给所有人看**
 * @param winTile       和牌张（-1 = 无）；Layout 会把它抬高一点单独挑出来
 * @param winnerHand    赢家的手牌牌面（公开：摊牌），没有赢家时为 null
 * @param wallTailDrawn 已经从**牌尾**（杠补牌）取走几张。{@code wallRemaining} 只说明"还剩几张"，
 *                      分不清缺口在牌头还是牌尾；C2 用它把尾端的缺口画在开牌墩的**另一端**。
 */
public record TableSnapshot(
        SeatState[] seats,
        int wallRemaining,
        int viewerSeat,
        int[] viewerHand,
        int winnerSeat,
        int winTile,
        int[] winnerHand,
        int wallTailDrawn) {

    /** 旧的四参形式（没有赢家信息、没有尾端消耗），测试夹具用得最多。 */
    public TableSnapshot(SeatState[] seats, int wallRemaining, int viewerSeat, int[] viewerHand) {
        this(seats, wallRemaining, viewerSeat, viewerHand, -1, -1, null, 0);
    }

    /** 旧的七参形式（没有尾端消耗）。 */
    public TableSnapshot(SeatState[] seats, int wallRemaining, int viewerSeat, int[] viewerHand,
                         int winnerSeat, int winTile, int[] winnerHand) {
        this(seats, wallRemaining, viewerSeat, viewerHand, winnerSeat, winTile, winnerHand, 0);
    }

    /**
     * 一个座位在**公开视角**下的状态。
     *
     * @param handCount 暗牌张数（别人只知道这个）
     * @param melds     副露，每组 3 张（碰/明杠实为 4）或 4 张（杠）；牌面公开
     * @param river     牌河，按打出顺序
     */
    public record SeatState(int handCount, List<int[]> melds, int[] river, boolean hasDraw) {
        public SeatState(int handCount, List<int[]> melds, int[] river) {
            this(handCount, melds, river, handCount % 3 == 2);
        }

        public static SeatState plain(int handCount) {
            return new SeatState(handCount, List.of(), new int[0]);
        }
    }

    /** 开局：庄家 14 张，其余 13 张，牌墙 83 张（136 − 53）。 */
    public static TableSnapshot initial(int dealerSeat) {
        SeatState[] s = new SeatState[4];
        for (int i = 0; i < 4; i++) {
            s[i] = SeatState.plain(i == dealerSeat ? 14 : 13);
        }
        return new TableSnapshot(s, 83, dealerSeat, null, -1, -1, null);
    }

    /** 空桌，用来逐项填。 */
    public static TableSnapshot blank() {
        SeatState[] s = new SeatState[4];
        for (int i = 0; i < 4; i++) {
            s[i] = SeatState.plain(0);
        }
        return new TableSnapshot(s, 0, 0, null, -1, -1, null);
    }
}
