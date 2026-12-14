package mahjong.mc.link;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import mahjong.ai.AiView;
import mahjong.ai.Difficulty;
import mahjong.ai.MahjongAI;
import mahjong.core.Meld;
import mahjong.core.Scorer;
import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.core.WinChecker;
import mahjong.game.GameState;
import mahjong.game.GameState.Option;
import mahjong.game.SeatView;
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
    /** [L3]：按座位下发的选项，每步 × 4 个座位。 */
    private static int viewChecks;
    private static int viewFailed;
    /** 覆盖率计数：证明"脱敏"那些断言不是空转的。 */
    private static int meldSeen;
    private static int konngSeen;
    private static int hiddenSeen;

    private LinkTest() {
    }

    public static void main(String[] args) {
        System.out.println("[L1] 一整局：每一步都把真状态翻成快照并验 8 条不变量");

        checkWaitHints();
        int totalSteps = 0;
        for (int i = 0; i < HANDS; i++) {
            long seed = 700001L + i * 7919L;
            totalSteps += playHand(seed);
        }

        structureReport(60);

        System.out.println();
        System.out.println("    副露样本：" + meldSeen + " 组（杠 " + konngSeen
                + " 组，其中藏起来给别人看的 " + hiddenSeen + " 组）");
        System.out.printf("[L3] 每步 × 4 座位：非行动者不拿选项 —— %d 次检查，失败 %d%n",
                viewChecks, viewFailed);

        checks += viewChecks;
        failed += viewFailed;

        System.out.println("自检项：" + checks + "，失败：" + failed
                + "（" + HANDS + " 局 / " + totalSteps + " 步 + 60 局结构统计）");

        if (failed > 0) {
            System.out.println("结果：失败");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }

    // ==================================================================
    // [L2] 一整局的结构统计：牌河会不会爆、副露分布、牌型覆盖
    // ==================================================================

    /**
     * 连续打 {@code hands} 局，统计"真实对局会长成什么样"。
     *
     * <p>为什么要在接网络之前跑这个：有几个上限是<b>渲染层</b>定的，逻辑层不知道 ——
     * 最要紧的是 {@code Layout.river} 只画 {@code RIVER_CAP}（24）格位，超出的牌会被
     * <b>静默丢掉</b>。人类玩家比 AI 慢得多，但每一家的出牌次数一样多，所以这条上限必须在这里确认。</p>
     */
    private static void structureReport(int hands) {
        System.out.println();
        System.out.println("[L2] 一整局的结构：" + hands + " 局统计");

        int maxRiver = 0;
        Seat maxRiverSeat = null;
        int maxConcealed = 0;
        int maxSteps = 0;
        int[] meldByType = new int[Meld.Type.values().length];
        int wins = 0;
        int selfDraw = 0;
        int draws = 0;
        int sevenPairs = 0;
        int allTriplets = 0;
        int flush = 0;
        int honors = 0;
        int heavenly = 0;
        int earthly = 0;
        int kongFlower = 0;

        for (int i = 0; i < hands; i++) {
            long seed = 900001L + i * 104729L;
            GameState g = runQuiet(seed);


            for (Seat s : Seat.values()) {
                int river = g.river(s).size();
                if (river > maxRiver) {
                    maxRiver = river;
                    maxRiverSeat = s;
                }
                maxConcealed = Math.max(maxConcealed, g.hand(s).concealedTiles());
                for (Meld m : g.hand(s).melds()) {
                    meldByType[m.type().ordinal()]++;
                }
            }
            if (g.wall().remaining() >= 0) {
                maxSteps = Math.max(maxSteps, 136 - 53 - g.wall().remaining());
            }

            if (g.endReason() == GameState.EndReason.WIN) {
                wins++;
                if (g.winFrom() == null) {
                    selfDraw++;
                }
                Scorer.Result r = g.winResult();
                sevenPairs += r.sevenPairsForm ? 1 : 0;
                allTriplets += r.allTriplets ? 1 : 0;
                flush += r.flush ? 1 : 0;
                honors += r.allHonors ? 1 : 0;
                for (String p : r.parts) {
                    heavenly += p.startsWith("天胡") ? 1 : 0;
                    earthly += p.startsWith("地胡") ? 1 : 0;
                    kongFlower += p.startsWith("杠上开花") ? 1 : 0;
                }
            } else {
                draws++;
            }
        }

        System.out.printf("    牌河最长 %d 格（%s），渲染格位上限 %d%s%n",
                maxRiver, maxRiverSeat, TableGeom.RIVER_CAP,
                maxRiver <= TableGeom.RIVER_CAP ? "" : "   ← 超了会被静默丢掉！");
        System.out.printf("    暗牌最多 %d 张；摸牌次数最多 %d%n", maxConcealed, maxSteps);
        System.out.printf("    副露：碰 %d / 明杠 %d / 暗杠 %d / 补杠 %d%n",
                meldByType[Meld.Type.PONG.ordinal()], meldByType[Meld.Type.KONG_EXPOSED.ordinal()],
                meldByType[Meld.Type.KONG_CONCEALED.ordinal()], meldByType[Meld.Type.KONG_ADDED.ordinal()]);
        System.out.printf("    和牌 %d（自摸 %d / 点炮 %d），流局 %d%n",
                wins, selfDraw, wins - selfDraw, draws);
        System.out.printf("    牌型命中：七对 %d、碰碰胡 %d、清一色 %d、字一色 %d、天胡 %d、地胡 %d、杠上开花 %d%n",
                sevenPairs, allTriplets, flush, honors, heavenly, earthly, kongFlower);

        // 渲染格位只有 24，超了只摆最近 24 张（Layout.river 取尾部）。所以这里只保证
        // "不会离谱到超出理论上限"：一手牌最多 83 次摸牌，均分到四家再算上每杠多打一张。
        checks++;
        int hardLimit = TableGeom.RIVER_CAP + 4;
        if (maxRiver > hardLimit) {
            failed++;
            System.out.println("  [X] 牌河 " + maxRiver + " 张，超出理论上限 " + hardLimit
                    + "（每杠多打一张，四杠最多多 4 张）");
        }
        if (maxRiver > TableGeom.RIVER_CAP) {
            System.out.println("    注意：有牌河超过 " + TableGeom.RIVER_CAP
                    + " 格位，画面上只摆最近 24 张（Layout.river 取尾部，不丢最新那张）");
        }
        checks++;
        if (wins + draws != hands) {
            failed++;
            System.out.println("  [X] 有局没结束：" + (hands - wins - draws));
        }
    }

    /** 打完一局，只关心结果（不做每步校验，跑得快）。 */
    private static GameState runQuiet(long seed) {
        GameState g = new GameState(Seat.EAST, seed, false);
        MahjongAI[] ai = bots(seed);
        g.start();
        int steps = 0;
        while (g.phase() != GameState.Phase.ENDED) {
            Seat actor = g.actor();
            if (actor == null) {
                throw new IllegalStateException("没结束却没人能动：" + g);
            }
            Option o = ai[actor.index()].decide(AiView.of(g, actor));
            g.act(actor, o.type, o.kind);
            if (++steps > MAX_STEPS) {
                throw new IllegalStateException("一局超过 " + MAX_STEPS + " 步：" + g);
            }
        }
        return g;
    }

    /** 四个座位四台人机。 */
    private static MahjongAI[] bots(long seed) {
        MahjongAI[] ai = new MahjongAI[4];
        for (Seat s : Seat.values()) {
            ai[s.index()] = new MahjongAI(s, Difficulty.HIGH, new MahjongAI.Config(24, true),
                    new Random(seed + s.index() * 31L));
        }
        return ai;
    }

    // ==================================================================

    /** 打完一局，每步验一次；返回步数。 */
    private static int playHand(long seed) {
        GameState g = new GameState(Seat.EAST, seed, false);
        MahjongAI[] ai = bots(seed);

        g.start();
        report(verifyAll(g), "种子 " + seed + " 开局");
        verifySeatViews(g, "种子 " + seed + " 开局");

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
            verifySeatViews(g, "种子 " + seed + " 第 " + steps + " 步");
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
    // [L3] 按座位下发：非行动者拿不到任何选项
    // ==================================================================

    /**
     * D0 的 {@code ClientboundSeatState} 是**按人**下发的，服务端每 0.5 秒给桌上每个人各构造
     * 一份。如果直接把 {@code game.options()} 塞进去，当前行动者的**整手牌**（SELF_ACTION 时
     * {@code DISCARD} 选项逐个列出他手里每一种牌）就会发给全桌。
     *
     * <p>这条断言在一整局每一步 × 4 个座位上跑：非行动者必须拿到空表，行动者必须拿到非空表。
     * 它守的是"看不见"，和 {@code GameState.allowsSelfAction} 守的"做不出"是两道独立的闸。</p>
     */
    private static void verifySeatViews(GameState g, String tag) {
        Seat actor = g.actor();
        for (Seat v : Seat.values()) {
            viewChecks++;
            List<Option> got = SeatView.optionsFor(v.index(), g);
            if (v == actor) {
                if (got.isEmpty()) {
                    viewFailed++;
                    System.out.println("  [X] " + tag + "：行动者 " + v + " 收到空选项");
                }
            } else if (!got.isEmpty()) {
                viewFailed++;
                System.out.println("  [X] " + tag + "：非行动者 " + v + " 收到了 " + got.size()
                        + " 个选项（" + got + "）← 手牌泄漏");
            }
        }
        // 旁观者永远什么都没有
        viewChecks++;
        if (!SeatView.optionsFor(-1, g).isEmpty()) {
            viewFailed++;
            System.out.println("  [X] " + tag + "：旁观者收到了选项");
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
            if (g.phase() != GameState.Phase.ENDED) checkWaitView(g, v, snaps[v.index()]);
            String bad = verifyOne(g, snaps[v.index()], v);
            if (bad != null) {
                return "viewer=" + v + "：" + bad;
            }
        }
        return verifySamePublic(g, snaps);
    }

    /** 逐座位用实际手牌和独立的公开计数对照客户端快照。 */
    private static void checkWaitView(GameState game, Seat seat, TableSnapshot snapshot) {
        var hints = new WaitHints(snapshot);
        var view = AiView.of(game, seat);
        var hand = view.hand();
        boolean discard = hand.concealedTiles() % 3 == 2;
        boolean ready = false;
        for (int d = -1; d < Tile.KIND_COUNT; d++) {
            if (discard ? d < 0 || hand.count(d) == 0 : d >= 0) continue;
            if (discard) hand.remove(d);
            var result = discard ? hints.afterDiscard(d) : hints.current();
            var expected = WinChecker.waitingTiles(hand);
            int total = 0;
            boolean match = true;
            for (var out : result.outs()) {
                int k = out.kind();
                int left = 4 - view.visibleCount(k) - hand.count(k) - (k == d ? 1 : 0);
                match &= expected.get(k) && left == out.unseen();
                total += left;
                expected.clear(k);
            }
            ready |= total > 0;
            report(match && expected.isEmpty() && result.unseen() == total ? null : "听口或未见数不符",
                    seat + " 舍牌 " + d);
            if (discard) hand.add(d);
        }
        if (discard) report(ready == hints.canReady() ? null : "可听状态不符", seat + " 预览");
    }

    private static void checkWaitHints() {
        var seats = TableSnapshot.initial(0).seats();
        int[] pairs = {0,0, 3,3, 7,7, 10,10, 16,16, 22,22, 30,30};
        var hints = new WaitHints(new TableSnapshot(seats, 83, 0, pairs));
        report(hints.afterDiscard(30).outs().equals(List.of(new WaitHints.Out(30, 2))) ? null
                : "舍牌也算已知", "七对");
        report(hints.afterDiscard(31) == WaitHints.NONE && hints.afterDiscard(-1) == WaitHints.NONE
                ? null : "错误牌位仍有提示", "无效牌位");
        seats[0] = TableSnapshot.SeatState.plain(13);
        seats[1] = new TableSnapshot.SeatState(10, List.of(new int[]{-1,-1,-1,-1}), new int[]{30});
        var waiting = Arrays.copyOf(pairs, 13);
        hints = new WaitHints(new TableSnapshot(seats, 63, 0, waiting));
        report(hints.current().unseen() == 2 ? null : "隐蔽副露不能扣减", "暗杠");
        seats[1] = new TableSnapshot.SeatState(10, List.of(new int[]{30,30,30}), new int[0]);
        hints = new WaitHints(new TableSnapshot(seats, 60, 0, waiting));
        report(!hints.current().ready() && hints.current().outs().size() == 1
                && hints.current().unseen() == 0 ? null : "已出尽的听口", "死听");
        seats[0] = new TableSnapshot.SeatState(10, List.of(new int[]{2,2,2,2}), new int[0]);
        var kong = new int[]{0,1, 9,10,11, 18,19,20, 29,29};
        hints = new WaitHints(new TableSnapshot(seats, 50, 0, kong));
        report(hints.current().outs().equals(List.of(new WaitHints.Out(2, 0))) ? null
                : "自己的杠应扣足四张", "杠后听牌");
        hints = new WaitHints(new TableSnapshot(seats, 50, -1, null));
        report(!hints.canReady() && hints.current().outs().isEmpty() ? null : "旁观拿到听牌", "旁观");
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
