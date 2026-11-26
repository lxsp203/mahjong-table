package mahjong.game;

import mahjong.core.Seat;
import mahjong.core.Tile;

/**
 * 一局里"**刚才发生了什么**"。
 *
 * <p><b>为什么需要它</b>：在这之前 {@link GameState#act} 返回 {@code void}，上层只能靠
 * "前后状态 diff"猜发生了什么 —— 而"正常摸一张"和"杠后补一张"在状态上长得一模一样
 * （都是手牌 +1、牌墙 −1），动画必猜错。有了事件流，"摸"和"杠摸"是两个不同的事件，
 * 不需要猜。</p>
 *
 * <p><b>它是纯数据</b>：不含时间戳、不含随机数、不含 Minecraft 类型，可以原样塞进网络包
 * （B1.3），也可以写进日志做回放。</p>
 *
 * <p><b>顺序约定</b>：事件在状态已经改完之后派发，{@link #wall} 是"这个动作做完之后"
 * 的牌墙剩余张数，所以同一局的事件序列里它<b>单调不增</b>。组合动作会派发多个事件，
 * 顺序固定为：</p>
 * <pre>
 * 碰      ：PONG
 * 明杠    ：KONG_EXPOSED → DRAW_KONG
 * 暗杠    ：KONG_CONCEALED → DRAW_KONG
 * 补杠    ：KONG_ADDED → DRAW_KONG
 * 出牌    ：DISCARD →（若有响应）PONG / KONG_EXPOSED / WIN；否则下家的 DRAW
 * 杠后补牌摸空：DRAW_KONG 不派发，直接 DRAW_GAME
 * </pre>
 */
public final class GameEvent {

    /** 事件类型。 */
    public enum Type {
        /** 开局发完牌，轮到庄家出牌。{@code seat} = 庄家。 */
        HAND_START,
        /** 正常摸牌（牌头）。 */
        DRAW,
        /** 杠后补牌（牌尾）。和 {@link #DRAW} 分开，动画/统计才不会混。 */
        DRAW_KONG,
        /** 打出一张牌。 */
        DISCARD,
        /** 碰。 */
        PONG,
        /** 明杠（别人打出的第 4 张）。 */
        KONG_EXPOSED,
        /** 暗杠。 */
        KONG_CONCEALED,
        /** 补杠（碰升级）。 */
        KONG_ADDED,
        /** 响应窗口里「过」。{@link #target} 是被放弃的动作。 */
        PASS,
        /** 和牌。{@code from == null} 表示自摸。 */
        WIN,
        /** 流局（牌墙摸空）。 */
        DRAW_GAME,
        /** 外部原因中止（局中有人离桌）。 */
        ABORT
    }

    public final Type type;
    /** 谁做的（{@code DRAW_GAME} / {@code ABORT} 为 null）。 */
    public final Seat seat;
    /** 涉及的牌（{@code -1} = 无）。 */
    public final int kind;
    /** 来源座位：明杠/点炮/碰的放牌者；自摸、暗杠为 null。 */
    public final Seat from;
    /** 事件发生后的牌墙剩余张数。 */
    public final int wall;
    /** 仅 {@link Type#PASS}：被放弃的那个动作。 */
    public final GameState.ActionType target;

    private GameEvent(Type type, Seat seat, int kind, Seat from, int wall, GameState.ActionType target) {
        this.type = type;
        this.seat = seat;
        this.kind = kind;
        this.from = from;
        this.wall = wall;
        this.target = target;
    }

    // ------------------------------------------------------------------
    // 工厂：每个事件一个，参数固定，避免调用方传错位置
    // ------------------------------------------------------------------

    public static GameEvent handStart(Seat dealer, int wall) {
        return new GameEvent(Type.HAND_START, dealer, -1, null, wall, null);
    }

    public static GameEvent draw(Seat seat, int kind, int wall) {
        return new GameEvent(Type.DRAW, seat, kind, null, wall, null);
    }

    public static GameEvent drawKong(Seat seat, int kind, int wall) {
        return new GameEvent(Type.DRAW_KONG, seat, kind, null, wall, null);
    }

    public static GameEvent discard(Seat seat, int kind, int wall) {
        return new GameEvent(Type.DISCARD, seat, kind, null, wall, null);
    }

    /** 碰 / 明杠 / 暗杠 / 补杠。 */
    public static GameEvent meld(Type type, Seat seat, int kind, Seat from, int wall) {
        if (type != Type.PONG && type != Type.KONG_EXPOSED
                && type != Type.KONG_CONCEALED && type != Type.KONG_ADDED) {
            throw new IllegalArgumentException("不是副露事件：" + type);
        }
        return new GameEvent(type, seat, kind, from, wall, null);
    }

    public static GameEvent pass(Seat seat, GameState.ActionType target, int wall) {
        return new GameEvent(Type.PASS, seat, -1, null, wall, target);
    }

    /** @param from 点炮者；自摸传 null */
    public static GameEvent win(Seat seat, int kind, Seat from, int wall) {
        return new GameEvent(Type.WIN, seat, kind, from, wall, null);
    }

    public static GameEvent drawGame(int wall) {
        return new GameEvent(Type.DRAW_GAME, null, -1, null, wall, null);
    }

    public static GameEvent abort(int wall) {
        return new GameEvent(Type.ABORT, null, -1, null, wall, null);
    }

    /** 是不是"拿回一张牌并收进副露"的事件（不含摸牌）。 */
    public boolean isMeld() {
        return type == Type.PONG || type == Type.KONG_EXPOSED
                || type == Type.KONG_CONCEALED || type == Type.KONG_ADDED;
    }

    /** 是不是从牌墙拿牌（正常摸 / 杠补）。 */
    public boolean isDraw() {
        return type == Type.DRAW || type == Type.DRAW_KONG;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(type.name());
        if (seat != null) {
            sb.append(' ').append(seat);
        }
        if (kind >= 0) {
            sb.append(' ').append(Tile.name(kind));
        }
        if (from != null) {
            sb.append(" ← ").append(from);
        }
        if (target != null) {
            sb.append(" (放弃 ").append(target).append(')');
        }
        sb.append(" wall=").append(wall);
        return sb.toString();
    }
}
