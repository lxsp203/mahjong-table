package mahjong.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import mahjong.ai.AiView;
import mahjong.ai.Difficulty;
import mahjong.ai.MahjongAI;
import mahjong.ai.TierController;
import mahjong.core.Hand;
import mahjong.core.Meld;
import mahjong.core.Scorer;
import mahjong.core.Seat;
import mahjong.core.Shanten;
import mahjong.core.Tile;
import mahjong.core.Wall;
import mahjong.core.WinChecker;
import mahjong.game.GameState;
import mahjong.game.GameState.ActionType;
import mahjong.game.GameState.EndReason;
import mahjong.game.GameState.Option;
import mahjong.game.GameState.Phase;

/**
 * AI 层自检：向听数正确性、决策合法性、过水行为、难度对比、动态难度。
 */
public final class AiTest {

    private static int checks;
    private static int failed;

    private AiTest() {
    }

    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        testShantenBasics();
        testShantenBoundary();
        testShantenWithMelds();
        testTenpaiPreserved();
        testOverpass();
        testNoPongWhenTenpai();
        testTierController();
        testGames();
        testHighVsLow();

        long ms = System.currentTimeMillis() - t0;
        System.out.println();
        System.out.println("AI 自检项：" + checks + "，失败：" + failed + "，耗时 " + ms + "ms");
        if (failed > 0) {
            System.out.println("结果：失败");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }

    // ==================================================================
    // 工具
    // ==================================================================

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) {
            failed++;
            System.out.println("  [X] " + msg);
        }
    }

    private static void eq(long expected, long actual, String msg) {
        checks++;
        if (expected != actual) {
            failed++;
            System.out.println("  [X] " + msg + "（期望 " + expected + "，实际 " + actual + "）");
        }
    }

    private static void eq(Object expected, Object actual, String msg) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            failed++;
            System.out.println("  [X] " + msg + "（期望 " + expected + "，实际 " + actual + "）");
        }
    }

    private static Hand H(String s) {
        Hand h = new Hand();
        List<Integer> digits = new ArrayList<>();
        for (char c : s.toCharArray()) {
            if (c == ' ' || c == '|') {
                continue;
            }
            if (c >= '1' && c <= '9') {
                digits.add(c - '0');
                continue;
            }
            int suit;
            switch (c) {
                case 'm': case 'w': suit = 0; break;
                case 'p': suit = 1; break;
                case 's': suit = 2; break;
                case 'z': suit = 3; break;
                default: throw new IllegalArgumentException("非法字符：" + c);
            }
            for (int d : digits) {
                if (suit == 3) {
                    if (d <= 4) {
                        h.add(Tile.of(Tile.SUIT_WIND, d - 1));
                    } else {
                        h.add(Tile.of(Tile.SUIT_DRAGON, d - 5));
                    }
                } else {
                    h.add(Tile.of(suit, d - 1));
                }
            }
            digits.clear();
        }
        return h;
    }

    // ==================================================================
    // 1. 向听数基本值
    // ==================================================================

    private static void testShantenBasics() {
        System.out.println("[A1] 向听数基本值");

        eq(-1, Shanten.of(H("123m456m789m123p11s")), "和牌 = -1");
        eq(0, Shanten.of(H("123m456m789m123p5s")), "听牌 = 0");
        eq(0, Shanten.of(H("123m456m789m1235p")), "双碰听 = 0");
        eq(-1, Shanten.of(H("11223344556677m")), "七对和牌 = -1");
        eq(0, Shanten.of(H("1122334455667m")), "七对听牌 = 0");

        // 一向上听
        Hand h = H("123m456m789m12p5s9s");
        check(Shanten.of(h) >= 1, "散张手牌向听数 >= 1");

        // 4 张孤张字牌，向听数会明显偏高
        Hand junk = H("123m456m789p1z2z3z4z");
        check(Shanten.of(junk) >= 2, "带 4 张孤张字牌 >= 2 向听");
    }

    // ==================================================================
    // 2. 向听数与和牌/听牌的一致性（强校验）
    // ==================================================================

    private static void testShantenBoundary() {
        System.out.println("[A2] 向听数边界（构造和牌/听牌 + 随机 20000 手）");

        Random rnd = new Random(777);
        int winBad = 0;
        int tenpaiBad = 0;
        int genWins = 0;
        int genTenpai = 0;

        // 构造必然和牌的手 -> shanten 必须 -1
        for (int i = 0; i < 5000; i++) {
            Hand w = randomWinningHand(rnd);
            genWins++;
            if (Shanten.of(w) != -1) {
                winBad++;
                if (winBad <= 3) {
                    System.out.println("    和牌却算错：" + w + " -> " + Shanten.of(w));
                }
            }
            // 去掉一张 -> 必然听牌 -> shanten 必须 0
            List<Integer> kinds = new ArrayList<>();
            for (int k = 0; k < Tile.KIND_COUNT; k++) {
                if (w.count(k) > 0) {
                    kinds.add(k);
                }
            }
            int drop = kinds.get(rnd.nextInt(kinds.size()));
            Hand t = w.copy();
            t.remove(drop);
            genTenpai++;
            if (Shanten.of(t) != 0) {
                tenpaiBad++;
                if (tenpaiBad <= 3) {
                    System.out.println("    听牌却算错：" + t + " -> " + Shanten.of(t));
                }
            }
        }

        // 随机手：shanten==0 必须等价于听牌；14 张 shanten==-1 必须等价于和牌
        int mismatches0 = 0;
        int mismatchesWin = 0;
        int tenpaiCount = 0;
        int deadWaits = 0;

        for (int i = 0; i < 10000; i++) {
            Hand h = randomNearHand(rnd, i % 2 == 0);
            int s = Shanten.of(h);
            boolean tenpai = WinChecker.isTenpai(h);
            if (s == 0) {
                tenpaiCount++;
            }
            if ((s == 0) != tenpai) {
                // 唯一允许的情况：死听（差的那张 4 张全在自己手里）
                if (s == 0 && hasFourCopyKind(h)) {
                    deadWaits++;
                } else {
                    mismatches0++;
                    if (mismatches0 <= 3) {
                        System.out.println("    不一致：" + h + " shanten=" + s + " tenpai=" + tenpai);
                    }
                }
            }
            h.add(deckFreeTile(h, rnd));
            int s14 = Shanten.of(h);
            boolean win = WinChecker.isWinning(h);
            if ((s14 == -1) != win) {
                mismatchesWin++;
                if (mismatchesWin <= 3) {
                    System.out.println("    不一致：" + h + " shanten=" + s14 + " win=" + win);
                }
            }
        }
        System.out.println("    构造 " + genWins + " 手和牌 / " + genTenpai + " 手听牌；"
                + "随机（含扰动）13 张里 0 向听 " + tenpaiCount + " 手（其中死听 " + deadWaits + " 手）");
        check(winBad == 0, "构造的和牌手：shanten 必须是 -1（错 " + winBad + " 手）");
        check(tenpaiBad == 0, "和牌去掉一张：shanten 必须是 0（错 " + tenpaiBad + " 手）");
        check(mismatches0 == 0, "13 张：shanten==0 必须等价于听牌（死听除外，错 " + mismatches0 + " 手）");
        check(mismatchesWin == 0, "14 张：shanten==-1 必须等价于和牌（错 " + mismatchesWin + " 手）");
    }

    /** 手里有种牌已经 4 张了。 */
    private static boolean hasFourCopyKind(Hand h) {
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (h.count(k) >= 4) {
                return true;
            }
        }
        return false;
    }

    /** 随机造一手 13 张：一半是和牌手直接去掉一张（必然听牌），一半再随机换几张。 */
    private static Hand randomNearHand(Random rnd, boolean perturb) {
        Hand h = randomWinningHand(rnd);
        removeRandom(h, rnd);
        if (perturb) {
            int swaps = 1 + rnd.nextInt(3);
            for (int i = 0; i < swaps; i++) {
                removeRandom(h, rnd);
                h.add(freeKind(h, rnd));
            }
        }
        return h;
    }

    private static void removeRandom(Hand h, Random rnd) {
        List<Integer> kinds = new ArrayList<>();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (h.count(k) > 0) {
                kinds.add(k);
            }
        }
        h.remove(kinds.get(rnd.nextInt(kinds.size())));
    }

    private static int freeKind(Hand h, Random rnd) {
        while (true) {
            int k = rnd.nextInt(Tile.KIND_COUNT);
            if (h.count(k) < 4) {
                return k;
            }
        }
    }

    private static int deckFreeTile(Hand h, Random rnd) {
        return freeKind(h, rnd);
    }

    /** 随机造一手必然和牌（4 组 + 1 对，遵守每种 4 张）。 */
    private static Hand randomWinningHand(Random rnd) {
        while (true) {
            int[] counts = new int[Tile.KIND_COUNT];
            boolean ok = true;
            for (int g = 0; g < 4 && ok; g++) {
                if (rnd.nextBoolean()) {
                    int k = rnd.nextInt(Tile.KIND_COUNT);
                    if (counts[k] + 3 > 4) {
                        ok = false;
                    } else {
                        counts[k] += 3;
                    }
                } else {
                    int suit = rnd.nextInt(3);
                    int k = suit * 9 + rnd.nextInt(7);
                    if (counts[k] >= 4 || counts[k + 1] >= 4 || counts[k + 2] >= 4) {
                        ok = false;
                    } else {
                        counts[k]++;
                        counts[k + 1]++;
                        counts[k + 2]++;
                    }
                }
            }
            int p = rnd.nextInt(Tile.KIND_COUNT);
            if (ok && counts[p] + 2 <= 4) {
                counts[p] += 2;
                Hand h = new Hand();
                for (int k = 0; k < Tile.KIND_COUNT; k++) {
                    for (int c = 0; c < counts[k]; c++) {
                        h.add(k);
                    }
                }
                if (WinChecker.isWinning(h)) {
                    return h;
                }
            }
        }
    }

    private static void shuffle(int[] a, Random rnd) {
        for (int i = a.length - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            int t = a[i];
            a[i] = a[j];
            a[j] = t;
        }
    }

    // ==================================================================
    // 3. 副露后的向听数
    // ==================================================================

    private static void testShantenWithMelds() {
        System.out.println("[A3] 带副露的向听数");

        int east = Tile.of(Tile.SUIT_WIND, 0);

        Hand h = H("123m456m789p11s");          // 暗牌 11 张
        h.addMeld(Meld.pong(east, Seat.SOUTH));
        eq(-1, Shanten.of(h), "1 碰 + 3 组 + 对 = 和牌");

        Hand h2 = H("123m456m789p1s");          // 暗牌 10 张
        h2.addMeld(Meld.pong(east, Seat.SOUTH));
        eq(0, Shanten.of(h2), "1 碰 + 3 组 + 单张 = 听牌");

        Hand h3 = H("123m456m789p11s");
        h3.addMeld(Meld.kongConcealed(east, Seat.EAST));
        eq(-1, Shanten.of(h3), "暗杠同样算一组面子");

        Hand h4 = H("123m456m789p1s");
        h4.addMeld(Meld.kongConcealed(east, Seat.EAST));
        eq(0, Shanten.of(h4), "暗杠 + 单张 = 听牌");
    }

    // ==================================================================
    // 4. 高档 AI 不会拆掉听牌
    // ==================================================================

    private static void testTenpaiPreserved() {
        System.out.println("[A4] 听牌不会被拆");

        int[] east = {
                Tile.of(0, 0), Tile.of(0, 1), Tile.of(0, 2),
                Tile.of(0, 3), Tile.of(0, 4), Tile.of(0, 5),
                Tile.of(0, 6), Tile.of(0, 7), Tile.of(0, 8),
                Tile.of(1, 1), Tile.of(1, 2), Tile.of(1, 3),
                Tile.of(2, 4),
                Tile.of(3, 0)
        };
        int[] filler = {
                Tile.of(1, 5), Tile.of(1, 6), Tile.of(1, 7), Tile.of(1, 8),
                Tile.of(2, 0), Tile.of(2, 1), Tile.of(2, 2), Tile.of(2, 3),
                Tile.of(2, 5), Tile.of(2, 6), Tile.of(2, 7), Tile.of(2, 8), Tile.of(3, 1)
        };
        Wall wall = wall(east, filler, filler, filler);
        GameState g = new GameState(Seat.EAST, wall, false);
        g.start();

        MahjongAI ai = new MahjongAI(Seat.EAST, Difficulty.HIGH);
        Option o = ai.decide(AiView.of(g, Seat.EAST));
        eq(ActionType.DISCARD, o.type, "应该打牌");
        eq(Tile.of(3, 0), o.kind, "应该打掉孤张东");

        g.act(Seat.EAST, o.type, o.kind);
        eq(0, Shanten.of(g.hand(Seat.EAST)), "打完后仍然是听牌");
    }

    // ==================================================================
    // 5. 过水（规则 46）
    // ==================================================================

    private static void testOverpass() {
        System.out.println("[A5] 过水（牌墙阈值）");

        int[] east = {
                Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0),
                Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1),
                Tile.of(3, 2), Tile.of(3, 2), Tile.of(3, 2),
                Tile.of(3, 3), Tile.of(3, 3), Tile.of(3, 3),
                Tile.of(2, 4), Tile.of(4, 0)
        };
        int[] south = {
                Tile.of(0, 0), Tile.of(0, 1), Tile.of(0, 2),
                Tile.of(0, 3), Tile.of(0, 4), Tile.of(0, 5),
                Tile.of(0, 6), Tile.of(0, 7), Tile.of(0, 8),
                Tile.of(1, 1), Tile.of(1, 2), Tile.of(1, 3),
                Tile.of(2, 4)
        };
        int[] west = {
                Tile.of(2, 0), Tile.of(2, 1), Tile.of(2, 2),
                Tile.of(2, 6), Tile.of(2, 7), Tile.of(2, 8),
                Tile.of(4, 0), Tile.of(4, 0),
                Tile.of(4, 1), Tile.of(4, 1),
                Tile.of(4, 2), Tile.of(4, 2),
                Tile.of(0, 0)
        };
        int[] north = {
                Tile.of(1, 0), Tile.of(1, 0), Tile.of(1, 0),
                Tile.of(1, 1), Tile.of(1, 1), Tile.of(1, 1),
                Tile.of(1, 2), Tile.of(1, 2), Tile.of(1, 2),
                Tile.of(2, 3), Tile.of(2, 4), Tile.of(2, 5),
                Tile.of(2, 4)
        };

        // 牌墙 83 张：默认阈值 24 -> 应该过水
        GameState g = new GameState(Seat.EAST, wall(east, south, west, north), false);
        g.start();
        g.act(Seat.EAST, ActionType.DISCARD, Tile.of(2, 4));
        check(g.actor() == Seat.SOUTH, "轮到南家响应");

        MahjongAI passAi = new MahjongAI(Seat.SOUTH, Difficulty.HIGH,
                new MahjongAI.Config(24, true), new Random(1));
        Option o1 = passAi.decide(AiView.of(g, Seat.SOUTH));
        eq(ActionType.PASS, o1.type, "牌墙 83 > 24 -> 过水，等自摸");

        // 阈值调到 200 -> 应该直接胡
        MahjongAI takeAi = new MahjongAI(Seat.SOUTH, Difficulty.HIGH,
                new MahjongAI.Config(200, true), new Random(1));
        Option o2 = takeAi.decide(AiView.of(g, Seat.SOUTH));
        eq(ActionType.WIN, o2.type, "牌墙 83 < 200 -> 能胡就胡");

        // 关掉过水 -> 直接胡
        MahjongAI noPass = new MahjongAI(Seat.SOUTH, Difficulty.HIGH,
                new MahjongAI.Config(24, false), new Random(1));
        eq(ActionType.WIN, noPass.decide(AiView.of(g, Seat.SOUTH)).type, "关闭过水 -> 直接胡");

        // 低档不会过水
        MahjongAI low = new MahjongAI(Seat.SOUTH, Difficulty.LOW,
                new MahjongAI.Config(24, true), new Random(1));
        eq(ActionType.WIN, low.decide(AiView.of(g, Seat.SOUTH)).type, "低档 -> 能胡就胡");
    }

    // ==================================================================
    // 6. 听牌时不碰
    // ==================================================================

    private static void testNoPongWhenTenpai() {
        System.out.println("[A6] 听牌不碰（保门清）");

        Hand tenpai = H("123m456m789m55p5s7s");     // 听 6条
        eq(0, Shanten.of(tenpai), "这手牌听 6条");

        Hand afterPong = tenpai.copy();
        afterPong.remove(Tile.of(1, 4));            // 拿走 1 张 5饼
        afterPong.remove(Tile.of(1, 4));            // 再拿走 1 张
        afterPong.addMeld(Meld.pong(Tile.of(1, 4), null));

        int bestAfter = Integer.MAX_VALUE;
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (afterPong.count(k) == 0) {
                continue;
            }
            Hand t = afterPong.copy();
            t.remove(k);
            bestAfter = Math.min(bestAfter, Shanten.of(t));
        }
        check(bestAfter >= Shanten.of(tenpai),
                "碰完再打一张，向听数不会变好（bestAfter=" + bestAfter + "，碰前=" + Shanten.of(tenpai) + "）");
    }

    // ==================================================================
    // 7. 动态难度
    // ==================================================================

    private static void testTierController() {
        System.out.println("[A7] 动态难度（规则 48/49）");

        TierController c = new TierController(true);
        eq(Difficulty.HIGH.ordinal(), c.current().ordinal(), "默认高档");
        c.onHandEnd(false, false);
        eq(Difficulty.HIGH.ordinal(), c.current().ordinal(), "输 1 局不降档");
        c.onHandEnd(false, false);
        eq(Difficulty.LOW.ordinal(), c.current().ordinal(), "连输 2 局降档");
        c.onHandEnd(false, false);
        eq(Difficulty.LOW.ordinal(), c.current().ordinal(), "继续输保持低档");
        c.onHandEnd(true, false);
        eq(Difficulty.HIGH.ordinal(), c.current().ordinal(), "赢 1 局升档");

        // 流局不计入
        TierController c2 = new TierController(true);
        c2.onHandEnd(false, true);
        c2.onHandEnd(false, true);
        eq(Difficulty.HIGH.ordinal(), c2.current().ordinal(), "流局不计入连败");

        // 关闭时永远高档
        TierController c3 = new TierController(false);
        for (int i = 0; i < 5; i++) {
            c3.onHandEnd(false, false);
        }
        eq(Difficulty.HIGH.ordinal(), c3.current().ordinal(), "未启用时固定高档");
    }

    // ==================================================================
    // 8. 4 个 AI 对局（规则 50）
    // ==================================================================

    private static void testGames() {
        System.out.println("[A8] 4 个 AI 对局");

        int hands = 40;
        int wins = 0;
        int draws = 0;
        int selfDraws = 0;
        long multSum = 0;
        int maxMult = 0;
        int maxSteps = 0;
        int[] histogram = new int[16];

        for (int i = 0; i < hands; i++) {
            GameState g = new GameState(Seat.of(i % 4), 5000L + i, false);
            g.start();
            MahjongAI[] ais = new MahjongAI[4];
            for (Seat s : Seat.values()) {
                ais[s.index()] = new MahjongAI(s, Difficulty.HIGH,
                        new MahjongAI.Config(24, true), new Random(i * 31L + s.index()));
            }
            int steps = 0;
            while (g.phase() != Phase.ENDED) {
                Seat actor = g.actor();
                Option o = ais[actor.index()].decide(AiView.of(g, actor));
                g.act(actor, o.type, o.kind);
                steps++;
                if (steps > 3000) {
                    throw new IllegalStateException("对局未结束");
                }
            }
            maxSteps = Math.max(maxSteps, steps);
            if (g.endReason() == EndReason.WIN) {
                wins++;
                if (g.winFrom() == null) {
                    selfDraws++;
                }
                int m = g.winResult().multiplier;
                multSum += m;
                maxMult = Math.max(maxMult, m);
                histogram[Math.min(m, histogram.length - 1)]++;
            } else {
                draws++;
            }
        }
        StringBuilder hist = new StringBuilder();
        for (int m = 1; m < histogram.length; m++) {
            if (histogram[m] > 0) {
                hist.append(m == histogram.length - 1 ? m + "+" : String.valueOf(m))
                        .append("x").append(histogram[m]).append(' ');
            }
        }
        System.out.println("    " + hands + " 局：" + wins + " 和牌（自摸 " + selfDraws + "）/ "
                + draws + " 流局，平均倍数 "
                + (wins == 0 ? "0" : String.format("%.2f", (double) multSum / wins))
                + "，最高 ×" + maxMult + "，最长 " + maxSteps + " 步");
        System.out.println("    倍数分布：" + hist);
        eq(hands, wins + draws, "每局都结束");
        check(wins > 0, "AI 能互相打完整局（规则 50）");
    }

    // ==================================================================
    // 9. 高档 vs 低档
    // ==================================================================

    private static void testHighVsLow() {
        System.out.println("[A9] 高档 vs 低档");

        int hands = 150;
        int highWins = 0;
        int lowWins = 0;
        int draws = 0;

        // 东家高档（关闭过水以隔离牌效因素），其余三家低档
        MahjongAI.Config cfg = new MahjongAI.Config(24, false);
        for (int i = 0; i < hands; i++) {
            GameState g = new GameState(Seat.EAST, 9000L + i, false);
            g.start();
            MahjongAI[] ais = new MahjongAI[4];
            ais[Seat.EAST.index()] = new MahjongAI(Seat.EAST, Difficulty.HIGH, cfg,
                    new Random(i));
            for (Seat s : Seat.values()) {
                if (s != Seat.EAST) {
                    ais[s.index()] = new MahjongAI(s, Difficulty.LOW, cfg, new Random(i + 7));
                }
            }
            int steps = 0;
            while (g.phase() != Phase.ENDED) {
                Seat actor = g.actor();
                Option o = ais[actor.index()].decide(AiView.of(g, actor));
                g.act(actor, o.type, o.kind);
                steps++;
                if (steps > 3000) {
                    throw new IllegalStateException("对局未结束");
                }
            }
            if (g.endReason() != EndReason.WIN) {
                draws++;
            } else if (g.winner() == Seat.EAST) {
                highWins++;
            } else {
                lowWins++;
            }
        }
        double rate = (double) highWins / hands;
        System.out.println("    " + hands + " 局：高档赢 " + highWins + " 局（" + Math.round(rate * 100)
                + "%），低档三家合计 " + lowWins + "，流局 " + draws);
        check(rate > 0.25, "高档对低档的赢率应高于随机 25%（实际 " + Math.round(rate * 100) + "%）");
    }

    // ==================================================================
    // 工具：可控牌墙
    // ==================================================================

    private static Wall wall(int[] east, int[] south, int[] west, int[] north) {
        int[][] hands = {east, south, west, north};
        int[] pos = new int[53];
        int[] tiles = new int[53];
        int i = 0;
        // 发牌顺序只有一份：SelfTest.dealPos（真实打法，庄家起 2 墩 × 3 圈 + 跳牌）
        for (int s = 0; s < 4; s++) {
            for (int slot = 0; slot < hands[s].length; slot++) {
                pos[i] = SelfTest.dealPos(Seat.EAST, Seat.of(s), slot);
                tiles[i] = hands[s][slot];
                i++;
            }
        }

        int[] seq = new int[136];
        Arrays.fill(seq, -1);
        int[] remaining = new int[Tile.KIND_COUNT];
        Arrays.fill(remaining, 4);
        for (int j = 0; j < pos.length; j++) {
            seq[pos[j]] = tiles[j];
            remaining[tiles[j]]--;
        }
        int k = 0;
        for (int j = 0; j < seq.length; j++) {
            if (seq[j] != -1) {
                continue;
            }
            while (remaining[k] == 0) {
                k++;
            }
            seq[j] = k;
            remaining[k]--;
        }
        return Wall.fromSequence(seq);
    }
}
