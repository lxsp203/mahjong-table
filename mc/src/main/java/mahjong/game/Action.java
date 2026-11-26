package mahjong.game;

import mahjong.core.Seat;
import mahjong.core.Tile;

/**
 * 一条动作记录：**谁，做了什么，哪张牌**。
 *
 * <p>它是回放与断线重连的最小单位。一局 = {@code (dealer, seed)} + 一串 Action：</p>
 * <pre>
 *   GameState a = new GameState(dealer, seed, moneyMode);
 *   a.start();
 *   for (Action x : recorded) a.act(x.seat, x.type, x.kind);
 *   // a 与记录时的终局逐项相等
 * </pre>
 *
 * <p><b>为什么不是直接重发状态</b>：状态里有一半是"推导结果"（谁该动、响应窗口里排到谁），
 * 重发状态等于把状态机复制一遍；而动作序列只有一个真相来源，回放还能顺带验证状态机本身。</p>
 *
 * <p>骰子点数不在这里：它只影响"牌墙上从哪一墩开始拿"，不改变任何一张牌的归属
 * （{@code GameState.start()} 只按顺序消费 {@link mahjong.core.Wall}）。它属于**牌桌层**
 * 的开局记录，B1.3 由服务端连同 Action 一起记。</p>
 */
public final class Action {

    public final Seat seat;
    public final GameState.ActionType type;
    /** 动作指向的牌；{@code PASS} 为 -1，自摸为摸到的那张。 */
    public final int kind;

    public Action(Seat seat, GameState.ActionType type, int kind) {
        if (seat == null || type == null) {
            throw new IllegalArgumentException("动作缺少座位或类型");
        }
        this.seat = seat;
        this.type = type;
        this.kind = kind;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Action)) {
            return false;
        }
        Action a = (Action) o;
        return a.seat == seat && a.type == type && a.kind == kind;
    }

    @Override
    public int hashCode() {
        return seat.ordinal() * 131 + type.ordinal() * 7 + kind;
    }

    @Override
    public String toString() {
        return seat + " " + type + (kind >= 0 ? ":" + Tile.name(kind) : "");
    }
}
