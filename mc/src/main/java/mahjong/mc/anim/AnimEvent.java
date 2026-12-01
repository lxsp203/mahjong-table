package mahjong.mc.anim;

import mahjong.game.GameEvent;

/**
 * 客户端解出来的一条动画事件（C1）。
 *
 * <p>线上是 4 个 int（见 {@code PublicTable#EVENT_INTS}），到这里才变成有类型的东西。
 * 类型直接复用 {@link GameEvent.Type} —— 两边是同一个 jar，不另抄一份枚举，
 * 免得"服务器加了事件、客户端忘了加"。</p>
 *
 * @param type 事件类型
 * @param seat 谁做的；-1 = 没有（流局 / 中止）
 * @param kind 涉及的牌；-1 = 无
 * @param from 来源座位（点炮 / 被碰的那家）；-1 = 无
 */
public record AnimEvent(GameEvent.Type type, int seat, int kind, int from) {

    private static final GameEvent.Type[] TYPES = GameEvent.Type.values();

    /** 从扁平数组里解出第 {@code i} 条（越界返回 null）。 */
    public static AnimEvent unpack(int[] packed, int i) {
        if (packed == null || packed.length < (i + 1) * 4) {
            return null;
        }
        int p = i * 4;
        GameEvent.Type type = TYPES[Math.floorMod(packed[p], TYPES.length)];
        return new AnimEvent(type, packed[p + 1], packed[p + 2], packed[p + 3]);
    }

    /** 扁平数组里有几条。 */
    public static int count(int[] packed) {
        return packed == null ? 0 : packed.length / 4;
    }

    @Override
    public String toString() {
        return type + (seat >= 0 ? " seat=" + seat : "") + (kind >= 0 ? " kind=" + kind : "")
                + (from >= 0 ? " from=" + from : "");
    }
}
