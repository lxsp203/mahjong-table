package mahjong.game;

/**
 * 牌局事件回调。
 *
 * <p>只有一个方法，所以可以直接写成 lambda：{@code g.setListener(System.out::println)}。</p>
 *
 * <p><b>约定</b>：</p>
 * <ul>
 *   <li>回调里<b>只能读</b>，不要反向调用 {@link GameState} 的动作方法 —— 那会在状态机中途插进来。</li>
 *   <li>回调抛异常不会破坏牌局：{@link GameState} 会记进 {@code checkFailure} 并继续。
 *       理由是要接网络/动画，监听器出 bug 不该把一局牌带走。</li>
 * </ul>
 */
@FunctionalInterface
public interface GameListener {

    /** 什么都不做。{@link GameState} 的默认监听器。 */
    GameListener NONE = event -> {
    };

    void onEvent(GameEvent event);
}
