package mahjong.mc.anim;

import java.util.List;
import java.util.Set;

import mahjong.mc.layout.PlacedTile;

/**
 * 某一瞬间的动画帧：正在飞的牌 + 正在推倒的牌 + 还没开始推的立牌 + 要在静态层里扣掉的牌。
 *
 * <p>{@code ms} 是算出这一帧用的客户端墙钟 —— 渲染器必须用<b>同一个</b>时间插值，
 * 否则同一帧里 25 个方块实体各算各的，牌会抖（每个 BER 画自己那一列）。</p>
 *
 * @param pending 和牌推倒里**还没到开始时刻**的那些牌：它们已经从静态层扣掉了（终点是平牌），
 *                但这一帧还得画成原来的立牌，等 {@link PushMotion#started} 之后交给推倒动画。
 */
public record Frame(long ms, List<Motion> motions, List<Motion> slides, List<PushMotion> pushes,
                    List<PlacedTile> pending, Set<PlacedTile> hidden) {

    public static Frame empty(long ms) {
        return new Frame(ms, List.of(), List.of(), List.of(), List.of(), Set.of());
    }

    public boolean idle() {
        return motions.isEmpty() && slides.isEmpty() && pushes.isEmpty() && pending.isEmpty();
    }
}
