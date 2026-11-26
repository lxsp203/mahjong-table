package mahjong.mc.link;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import mahjong.ai.AiView;
import mahjong.ai.Difficulty;
import mahjong.ai.MahjongAI;
import mahjong.core.Meld;
import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.GameState.Option;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableSnapshot;

/**
 * 接缝自检：**一整局牌，每一步**都把真实状态翻成快照，然后验 8 条不变量。
 *
 * <p>它是"逻辑层和视觉层到底接不接得上"的唯一可执行答案。不需要启动 Minecraft，
 * 也不需要网络：{@code javac} + {@code java} 就能跑（{@code test-link.bat}）。</p>
 *
 * <p>为什么值得单独存在：这两层之间以前一条代码路径都没有，联调时才会发现"张数不对"
 * "别人的暗杠露了"这类问题。现在它们在每次构建里就会被抓到。</p>
 *
 * <p>验的 8 条：</p>
 * <ol>
 *   <li><b>张数守恒</b>：快照里 牌墙 + 四家暗牌 + 副露实际张数 + 牌河 = 136</li>
 *   <li><b>牌墙</b>：快照的 {@code wallRemaining} = {@code Wall.remaining()}</li>
 *   <li><b>张数不变量</b>：每家暗牌 13+杠 ~ 14+杠（规则 17）；牌河 ≤ 24 格位</li>
 *   <li><b>自己的手牌</b>：张数与快照一致、kind 合法、按 kind 升序</li>
 *   <li><b>脱敏</b>：别人的暗杠整组 {@code -1}（且必须是 4 张）；自己的一律看得见</li>
 *   <li><b>副露长度</b>：3（碰）或 4（杠）</li>
 *   <li><b>画得出来</b>：{@code Layout} 画出的盒子数 = 快照里的总张数</li>
 *   <li><b>公开部分与 viewer 无关</b>：四份快照的牌河、暗牌张数、已露出的副露完全一致</li>
 * </ol>
 */
public final class LinkTest {

    /** 跑几局（不同种子，覆盖碰 / 杠 / 和牌 / 流局）。 */
    private static final int HANDS = 8;
    /** 保险丝：一局超过这么多步一定是卡住了。 */
    private static final int MAX_STEPS = 3000;

    private static int checks;
    private static int failed;
    /** 覆盖率计数：证明"脱敏"那些断言不是空转的。 */
    private static int meldSeen;
    private static int konngSeen;
    private static int hiddenSeen;

    private LinkTest() {
    }

    public static void main(String[] args) {
        System.out.println("[L1] 一整局：每一步都把真状态翻成快照并验 8 条不变量");

        int totalSteps = 0;
        for (int i = 0; i < HANDS; i++) {
            long seed = 700001L + i * 7919L;
            totalSteps += playHand(seed);
        }

        System.out.println();
        System.out.println("    副露样本：" + meldSeen + " 组（杠 " + konngSeen
                + " 组，其中藏起来给别人看的 " + hiddenSeen + " 组）");
        System.out.println("自检项：" + checks + "，失败：" + failed
                + "（" + HANDS + " 局 / " + totalSteps + " 步）");
        if (failed > 0) {
            System.out.println("结果：失败");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }

    // ==================================================================

    /** 打完一局，每步验一次；返回步数。 */
    private static int playHand(long seed) {
        GameState g = new GameState(Seat.EAST, seed, false);
        MahjongAI[] ai = new MahjongAI[4];
        for (Seat s : Seat.values()) {
            ai[s.index()] = new MahjongAI(s, Difficulty.HIGH, new MahjongAI.Config(24, true),
                    new Random(seed + s.index() * 31L));
        }

        g.start();
        report(verifyAll(g), "种子 " + seed + " 开局");

        int steps = 0;
        while (g.phase() != GameState.Phase.ENDED) {
            Seat actor = g.actor();
            if (actor == null) {
                throw new IllegalStateException("没结束却没人能动：" + g);
            }
            Option o = ai[actor.index()].decide(AiView.of(g, actor));
            g.act(actor, o.type, o.kind);
            steps++;
            if (steps > MAX_STEPS) {
                throw new IllegalStateException("一局超过 " + MAX_STEPS + " 步，卡住了：" + g);
            }
            report(verifyAll(g), "种子 " + seed + " 第 " + steps + " 步");
        }

        String end = g.endReason() == GameState.EndReason.WIN
                ? g.winner() + " 和牌 ×" + g.winResult().multiplier
                : "流局";
        System.out.printf("    种子 %d：%d 步，%s%n", seed, steps, end);
        return steps;
    }

    /** 一步内只算一项，失败才打印细节。 */
    private static void report(String bad, String tag) {
        checks++;
        if (bad != null) {
            failed++;
            System.out.println("  [X] " + tag + "：" + bad);
        }
    }

    // ==================================================================
    // 四份快照 + 8 条不变量
    // ==================================================================

    /** @return 失败描述，全过返回 null */
    private static String verifyAll(GameState g) {
        TableSnapshot[] snaps = new TableSnapshot[4];
        for (Seat v : Seat.values()) {
            snaps[v.index()] = SnapshotLink.of(g, v);
            String bad = verifyOne(g, snaps[v.index()], v);
            if (bad != null) {
                return "viewer=" + v + "：" + bad;
            }
        }
        return verifySamePublic(g, snaps);
    }

    private static String verifyOne(GameState g, TableSnapshot s, Seat viewer) {
        // (2) 牌墙
        if (s.wallRemaining() != g.wall().remaining()) {
            return "牌墙 " + s.wallRemaining() + " != Wall.remaining() " + g.wall().remaining();
        }
        // (1) 总张数
        int total = s.wallRemaining();
        for (Seat seat : Seat.values()) {
            TableSnapshot.SeatState st = s.seats()[seat.index()];
            total += st.handCount();
            for (int[] meld : st.melds()) {
                total += meld.length;
            }
            total += Math.min(st.river().length, TableGeom.RIVER_CAP);
        }
        if (total != Tile.TOTAL) {
            return "快照总张数 " + total + " != " + Tile.TOTAL;
        }
        // (3)(6) 张数不变量 + 副露长度 + 牌河长度
        for (Seat seat : Seat.values()) {
            TableSnapshot.SeatState st = s.seats()[seat.index()];
            int kongs = 0;
            int meldTiles = 0;
            for (int[] meld : st.melds()) {
                if (meld.length == 4) {
                    kongs++;
                } else if (meld.length != 3) {
                    return seat + " 副露长度 " + meld.length + "（应 3 或 4）";
                }
                meldTiles += meld.length;
                for (int k : meld) {
                    if (k >= Tile.KIND_COUNT) {
                        return seat + " 副露有非法 kind " + k;
                    }
                }
            }
            // 规则 17 说的是「暗牌 + 副露实际张数 = 13 + 杠数 / 14 + 杠数」
            int tiles = st.handCount() + meldTiles;
            if (tiles < 13 + kongs || tiles > 14 + kongs) {
                return seat + " 暗牌 " + st.handCount() + " + 副露 " + meldTiles
                        + " = " + tiles + " 张，不满足 13+" + kongs + " ~ 14+" + kongs
                        + "（规则 17）";
            }
            if (st.river().length > TableGeom.RIVER_CAP) {
                return seat + " 牌河 " + st.river().length + " > " + TableGeom.RIVER_CAP + " 格位";
            }
            for (int k : st.river()) {
                if (k < 0 || k >= Tile.KIND_COUNT) {
                    return seat + " 牌河有非法 kind " + k;
                }
            }
        }
        // (4) 自己的手牌
        TableSnapshot.SeatState mine = s.seats()[viewer.index()];
        if (s.viewerSeat() != viewer.index()) {
            return "viewerSeat " + s.viewerSeat() + " != " + viewer.index();
        }
        if (s.viewerHand() == null) {
            return "自己的手牌是 null";
        }
        if (s.viewerHand().length != mine.handCount()) {
            return "自己的手牌 " + s.viewerHand().length + " 张 != 快照报的 " + mine.handCount();
        }
        for (int i = 0; i < s.viewerHand().length; i++) {
            int k = s.viewerHand()[i];
            if (k < 0 || k >= Tile.KIND_COUNT) {
                return "自己的手牌有非法 kind " + k;
            }
            if (i > 0 && s.viewerHand()[i - 1] > k) {
                return "自己的手牌没按 kind 升序（第 " + i + " 张）";
            }
        }
        // (5) 脱敏
        for (Seat seat : Seat.values()) {
            boolean own = seat == viewer;
            for (int[] meld : s.seats()[seat.index()].melds()) {
                boolean hidden = true;
                for (int k : meld) {
                    hidden &= k < 0;
                }
                if (viewer == Seat.EAST) {
                    meldSeen++;
                    if (meld.length == 4) {
                        konngSeen++;
                    }
                    if (hidden) {
                        hiddenSeen++;
                    }
                }
                if (own && hidden) {
                    return "自己的副露被藏起来了（" + seat + "）";
                }
                if (!own && hidden && meld.length != 4) {
                    return "别人的副露被藏了，但它不是杠（长度 " + meld.length + "）";
                }
            }
        }
        // (7) 画得出来
        List<PlacedTile> tiles = Layout.layout(s, 0, 0);
        int expect = s.wallRemaining();
        for (Seat seat : Seat.values()) {
            TableSnapshot.SeatState st = s.seats()[seat.index()];
            expect += st.handCount();
            for (int[] meld : st.melds()) {
                expect += meld.length;
            }
            expect += Math.min(st.river().length, TableGeom.RIVER_CAP);
        }
        if (tiles.size() != expect) {
            return "Layout 画了 " + tiles.size() + " 个盒子，快照里应 " + expect + " 张";
        }
        return null;
    }

    /** (8) 公开信息不能随 viewer 变；别人的暗杠必须只在别人的快照里是 -1。 */
    private static String verifySamePublic(GameState g, TableSnapshot[] snaps) {
        for (Seat seat : Seat.values()) {
            int idx = seat.index();
            int[] river = snaps[0].seats()[idx].river();
            int hand = snaps[0].seats()[idx].handCount();
            for (Seat v : Seat.values()) {
                if (!Arrays.equals(snaps[v.index()].seats()[idx].river(), river)) {
                    return "牌河随 viewer 变了（" + seat + "）";
                }
                if (snaps[v.index()].seats()[idx].handCount() != hand) {
                    return "暗牌张数随 viewer 变了（" + seat + "）";
                }
            }
            // 副露：自己的那份是真的；露出来过的必须四份都一样，没露过的别人必须全是 -1
            List<Meld> melds = g.hand(seat).melds();
            for (int i = 0; i < melds.size(); i++) {
                int[] ownView = snaps[idx].seats()[idx].melds().get(i);
                for (Seat v : Seat.values()) {
                    int[] other = snaps[v.index()].seats()[idx].melds().get(i);
                    if (melds.get(i).isRevealedToOthers()) {
                        if (!Arrays.equals(other, ownView)) {
                            return "已露出的副露不一致（" + seat + " 第 " + i + " 组）";
                        }
                    } else if (v != seat) {
                        boolean hidden = true;
                        for (int k : other) {
                            hidden &= k < 0;
                        }
                        if (!hidden) {
                            return "暗杠露给了 " + v + "（" + seat + " 第 " + i + " 组）";
                        }
                    }
                }
            }
        }
        return null;
    }
}
