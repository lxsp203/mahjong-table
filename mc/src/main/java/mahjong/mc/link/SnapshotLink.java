package mahjong.mc.link;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import mahjong.core.Hand;
import mahjong.core.Meld;
import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.mc.layout.TableSnapshot;

/**
 * 逻辑层 → 视觉层的翻译：把一局 {@link GameState} 变成一份 {@link TableSnapshot}。
 *
 * <p><b>为什么必须有这个类</b>：在这之前，两边的每一处对应关系都只是"应该对得上"的约定 ——
 * {@code GameState} 从来没有产出过 {@code TableSnapshot}，牌桌上画的是
 * {@code TableBlockEntity.demoSnapshot()} 里写死的 14 张牌。也就是说"逻辑层"和"视觉层"
 * 在代码里**没有任何一条路径相连**。</p>
 *
 * <p><b>为什么放在 mc 侧而不是逻辑层</b>：它同时认识 {@code mahjong.game} 和
 * {@code mahjong.mc.layout}，是唯一知道两边的类。逻辑层不认识视觉层，视觉层（{@code Layout}）
 * 也不认识逻辑层 —— 依赖方向必须是 {@code link → game}、{@code link → layout}，
 * 两边都不知道 link 存在。</p>
 *
 * <p><b>为什么按 viewer 生成</b>：暗杠对别人是不可见的（规则 66），对自己必须看得见。
 * 所以同一时刻四份快照是<b>不一样</b>的 —— 公开部分相同，各自的暗牌和暗杠不同。
 * {@link LinkTest} 会同时验"脱敏对不对"和"公开部分四份是否一致"。</p>
 *
 * <p>这里的每一处映射都有 {@link LinkTest} 的断言守着，而且它不需要启动 MC 就能跑
 * （{@code test-link.bat}）。</p>
 */
public final class SnapshotLink {

    public static int publicKind(mahjong.game.GameEvent event) {
        return switch (event.type) {
            case DRAW, DRAW_KONG, KONG_CONCEALED -> -1;
            default -> event.kind;
        };
    }

    private SnapshotLink() {
    }

    /**
     * 给观看者 {@code viewer} 生成一份快照：公开信息 + 他自己的手牌与副露。
     *
     * <p>别人的暗牌按 {@link TableSnapshot.SeatState#handCount()} 只给张数，牌面根本不出现在
     * 结构里；别人的暗杠给 4 个 {@code -1}（{@code Layout} 会把 {@code kind < 0} 画成牌背）。</p>
     */
    public static TableSnapshot of(GameState g, Seat viewer) {
        TableSnapshot.SeatState[] seats = new TableSnapshot.SeatState[4];
        for (Seat s : Seat.values()) {
            Hand h = g.hand(s);
            seats[s.index()] = new TableSnapshot.SeatState(
                    h.concealedTiles(),
                    melds(h, s == viewer),
                    kinds(g.river(s)), g.drawnFor(s) >= 0);
        }
        int winner = g.winner() == null ? -1 : g.winner().index();
        return new TableSnapshot(seats, g.wall().remaining(), viewer.index(), kinds(g.hand(viewer)),
                winner, g.winTile(), winner < 0 ? null : kinds(g.hand(g.winner())),
                g.wall().tailDrawn());
    }

    /**
     * 把一手牌摊成渲染要的 {@code int[]}：按 kind 升序。
     *
     * <p>必须是<b>确定的顺序</b>：{@code Hand} 内部只存计数，如果每次按"碰巧的遍历顺序"摊开，
     * 摸一张牌会让整排手牌重排一次，看起来就是手牌在跳。</p>
     */
    public static int[] kinds(Hand h) {
        int[] out = new int[h.concealedTiles()];
        int i = 0;
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            for (int n = 0; n < h.count(k); n++) {
                out[i++] = k;
            }
        }
        return out;
    }

    /**
     * 副露，每组一截 {@code int[]}（碰 3 张、杠 4 张）。
     *
     * @param own 是不是观看者自己的副露；不是的话，暗杠整组填 {@code -1}
     */
    public static List<int[]> melds(Hand h, boolean own) {
        List<int[]> out = new ArrayList<>(h.meldCount());
        for (Meld m : h.melds()) {
            int n = m.tileCount();
            int[] arr = new int[n];
            Arrays.fill(arr, (own || m.isRevealedToOthers()) ? m.tileKind() : -1);
            out.add(arr);
        }
        return out;
    }

    /** {@code List<Integer>} → {@code int[]}（牌河在逻辑层是 List，公开信息）。 */
    public static int[] kinds(List<Integer> list) {
        int[] a = new int[list.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = list.get(i);
        }
        return a;
    }

    /**
     * 手牌的<b>显示顺序</b>：按 kind 升序，**把刚摸到的那张放到最后**。
     *
     * <p>{@code Layout} 把"手牌区最后一个格位"当成摸牌位单独隔开。以前直接把排序后的数组
     * 发出去，隔开的永远是 kind 最大的那张 —— 你摸 1 万，它把 9 万摆出来（N8）。</p>
     *
     * @param drawnKind 刚摸到的牌；{@code -1} 或已经打出去（手里没有）时照常排序
     */
    public static int[] handForDisplay(Hand h, int drawnKind) {
        int n = h.concealedTiles();
        int[] out = new int[n];
        int i = 0;
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            int c = h.count(k);
            if (k == drawnKind && c > 0) {
                c--;                         // 留下一张到最后
            }
            for (int j = 0; j < c; j++) {
                out[i++] = k;
            }
        }
        if (drawnKind >= 0 && h.count(drawnKind) > 0) {
            out[i++] = drawnKind;
        }
        return out;
    }
}
