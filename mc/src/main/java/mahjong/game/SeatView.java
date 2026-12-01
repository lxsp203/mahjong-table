package mahjong.game;

import java.util.List;

import mahjong.core.Seat;
import mahjong.game.GameState.Option;

/**
 * "我这个座位现在能做什么" —— 对外只发**属于这个座位**的可选动作。
 *
 * <p><b>为什么要单独一个类</b>：{@link GameState#options()} 回答的是"现在轮到的人能做什么"，
 * 它是**行动者视角**。而 D0 的 {@code ClientboundSeatState} 是<b>按人下发</b>的：每 0.5 秒给
 * 桌上每个坐着的人都构造一份。直接把 {@code game.options()} 塞进去，等于把当前行动者的
 * 整手牌（SELF_ACTION 时 {@code DISCARD} 选项逐个列出他手里每一种牌）发给全桌。</p>
 *
 * <p>所以这里做两件事：</p>
 * <ol>
 *   <li>只有<b>行动者本人</b>拿到他那一份选项；其他人一律空表；</li>
 *   <li>这条判断是纯 Java、可离线自检的 —— {@code LinkTest} 在一整局每一步 × 4 个座位上验，
 *       {@code SelfTest} 里也有一条快速版本。</li>
 * </ol>
 *
 * <p><b>注意</b>：这只是一道"发不发出去"的闸，规则本身仍在 {@link GameState#allowsSelfAction}
 * 里。两道闸必须同时存在 —— 前者防"看得到"，后者防"做得出"。</p>
 */
public final class SeatView {

    private SeatView() {
    }

    /**
     * 座位 {@code viewerSeat} 现在该收到的可选动作。
     *
     * @param viewerSeat 0=东 1=南 2=西 3=北；{@code -1} = 旁观者
     * @return 只有"现在该他动"的座位会拿到非空表；其余一律空表（不可变）
     */
    public static List<Option> optionsFor(int viewerSeat, GameState game) {
        if (game == null || viewerSeat < 0 || viewerSeat >= 4) {
            return List.of();
        }
        Seat actor = game.actor();
        if (actor == null || actor.index() != viewerSeat) {
            return List.of();
        }
        return List.copyOf(game.options());
    }
}
