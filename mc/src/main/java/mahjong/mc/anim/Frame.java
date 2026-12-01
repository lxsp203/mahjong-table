package mahjong.mc.anim;

import java.util.List;
import java.util.Set;

import mahjong.mc.layout.PlacedTile;

/**
 * 某一瞬间的动画帧：正在飞的牌 + 要在静态层里扣掉的牌。
 *
 * <p>{@code ms} 是算出这一帧用的客户端墙钟 —— 渲染器必须用<b>同一个</b>时间插值，
 * 否则同一帧里 25 个方块实体各算各的，牌会抖（每个 BER 画自己那一列）。</p>
 */
public record Frame(long ms, List<Motion> motions, Set<PlacedTile> hidden) {

    public static Frame empty(long ms) {
        return new Frame(ms, List.of(), Set.of());
    }

    public boolean idle() {
        return motions.isEmpty();
    }
}
