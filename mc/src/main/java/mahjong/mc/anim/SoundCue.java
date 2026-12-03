package mahjong.mc.anim;

import mahjong.game.GameEvent;

/**
 * C4：一个 {@link GameEvent} 该配哪种声音。**纯 Java，零 Minecraft 依赖。**
 *
 * <p>渲染层拿到的是"事件"，声音层不应该再猜一遍"这是摸还是杠摸"；所以映射放在这里，
 * {@code AnimTest [A15]} 可以不开游戏就验。真正播放声音的 {@code TableSounds} 只负责
 * "cue → 原版 SoundEvent + 音量/音高"。</p>
 *
 * <p>PASS / ABORT 没有声音：前者没有位移，后者是异常收尾，硬加一声反而干扰。</p>
 */
public enum SoundCue {

    /** 开局掷骰 + 发牌开始。 */
    DICE,
    /** 正常摸牌 / 杠后补牌。 */
    DRAW,
    /** 打出一张。 */
    DISCARD,
    /** 碰。 */
    PONG,
    /** 明杠 / 暗杠 / 补杠。 */
    KONG,
    /** 和牌。 */
    WIN,
    /** 流局。 */
    DRAW_GAME;

    /**
     * 事件 → 声音；不发声的事件返回 {@code null}。
     *
     * <p>杠后补牌（{@code DRAW_KONG}）归到 {@link #DRAW}：它是"摸一张"的同一个动作，
     * 只是牌从尾端来；如果单列一种 cue，客户端还要再准备一份音效。</p>
     */
    public static SoundCue forEvent(GameEvent.Type type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case HAND_START -> DICE;
            case DRAW, DRAW_KONG -> DRAW;
            case DISCARD -> DISCARD;
            case PONG -> PONG;
            case KONG_EXPOSED, KONG_CONCEALED, KONG_ADDED -> KONG;
            case WIN -> WIN;
            case DRAW_GAME -> DRAW_GAME;
            case PASS, ABORT -> null;
        };
    }
}
