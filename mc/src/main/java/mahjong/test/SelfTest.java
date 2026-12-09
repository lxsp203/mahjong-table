package mahjong.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

import mahjong.ai.MahjongAI;
import mahjong.core.Hand;
import mahjong.core.Ledger;
import mahjong.core.Meld;
import mahjong.core.Scorer;
import mahjong.core.Seat;
import mahjong.core.Shanten;
import mahjong.core.Tile;
import mahjong.core.Wall;
import mahjong.core.WinChecker;
import mahjong.game.Action;
import mahjong.game.GameEvent;
import mahjong.game.DealGate;
import mahjong.game.GameState;
import mahjong.game.GameState.ActionType;
import mahjong.game.GameState.EndReason;
import mahjong.game.GameState.Option;
import mahjong.game.GameState.Phase;
import mahjong.game.SeatView;

/**
 * 离线自检。不依赖 MC / 网络 / UI。
 *
 * <pre>
 * java -cp out mahjong.test.SelfTest
 * </pre>
 */
public final class SelfTest {

    private static int checks;
    private static int failed;

    private SelfTest() {
    }

    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        testTileEncoding();
        testSeatOrder();
        testBasicWin();
        testHonorRules();
        testSevenPairs();
        testWithMelds();
        testWaitingTiles();
        testScorerMultipliers();
        testScorerMaxMultiplier();
        testLedgerBasic();
        testLedgerTruncation();
        testLedgerProportional();
        testLedgerOrder();
        testLedgerVoid();
        testDealOrder();
        testResponseOrder();
        testDrawAndRefund();
        testHeavenlyWin();
        testAddedKongDecline();
        testKongScore();
        testRandomGames();
        testEarthlyWin();
        testActionReplay();
        testEventStream();
        testActionValidation();
        testDealGate();
        testDeadWait();

        long ms = System.currentTimeMillis() - t0;
        System.out.println();
        System.out.println("自检项：" + checks + "，失败：" + failed + "，耗时 " + ms + "ms");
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

    /**
     * 断言某个调用抛指定类型的异常。
     *
     * <p>为什么不只 catch {@code Exception}：畸形输入被拒时的**类型**本身就是约定
     * （{@code IllegalArgumentException} = 输入不合法，{@code IllegalStateException} = 状态不对）。
     * 类型错了，上层（命令层 / 网络层）就没法区分"客户端发错了"和"服务器状态坏了"。</p>
     */
    private static void expectThrow(Class<? extends RuntimeException> type, Runnable body, String msg) {
        checks++;
        try {
            body.run();
            failed++;
            System.out.println("  [X] " + msg + "（没有抛异常）");
        } catch (RuntimeException ex) {
            if (!type.isInstance(ex)) {
                failed++;
                System.out.println("  [X] " + msg + "（抛的是 " + ex.getClass().getSimpleName()
                        + "：" + ex.getMessage() + "）");
            }
        }
    }

    /** 断言某个调用**不**抛异常（用于"被拒之后状态仍然自洽"这类）。 */
    private static void expectNoThrow(Runnable body, String msg) {
        checks++;
        try {
            body.run();
        } catch (RuntimeException ex) {
            failed++;
            System.out.println("  [X] " + msg + "（抛了 " + ex.getClass().getSimpleName()
                    + "：" + ex.getMessage() + "）");
        }
    }

    /**
     * 简写解析：1-9 + m/p/s/z 后缀。
     * z: 1-4=东南西北，5=中，6=发，7=白。
     */
    private static Hand H(String s) {
        Hand h = new Hand();
        List<Integer> digits = new ArrayList<>();
        for (char c : s.toCharArray()) {
            if (c == ' ' || c == '|' || c == '+') {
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
        if (!digits.isEmpty()) {
            throw new IllegalArgumentException("末尾缺后缀：" + s);
        }
        return h;
    }

    private static Hand handOf(int... kinds) {
        Hand h = new Hand();
        for (int k : kinds) {
            h.add(k);
        }
        return h;
    }

    private static int[] concat(int[]... arrays) {
        int n = 0;
        for (int[] a : arrays) {
            n += a.length;
        }
        int[] out = new int[n];
        int i = 0;
        for (int[] a : arrays) {
            System.arraycopy(a, 0, out, i, a.length);
            i += a.length;
        }
        return out;
    }

    // ==================================================================
    // 1. 牌与编码
    // ==================================================================

    private static void testTileEncoding() {
        System.out.println("[1] 牌池与编码");
        eq(34, Tile.KIND_COUNT, "种类 34");
        eq(136, Tile.TOTAL, "总数 136");
        eq(136, Tile.fullDeck().length, "牌堆 136 张");

        int[] counts = new int[Tile.KIND_COUNT];
        for (int k : Tile.fullDeck()) {
            counts[k]++;
        }
        boolean allFour = true;
        for (int c : counts) {
            if (c != 4) {
                allFour = false;
            }
        }
        check(allFour, "每种恰好 4 张");

        eq(0, Tile.suitOf(0), "0 = 万");
        eq(0, Tile.suitOf(8), "8 = 万9");
        eq(1, Tile.suitOf(9), "9 = 饼");
        eq(2, Tile.suitOf(18), "18 = 条");
        eq(Tile.SUIT_WIND, Tile.suitOf(27), "27 = 风");
        eq(Tile.SUIT_DRAGON, Tile.suitOf(31), "31 = 箭");

        check(!Tile.isHonor(26), "26 不是字牌");
        check(Tile.isHonor(27), "27 是字牌");
        check(Tile.isSequenceStart(0), "万1 可为顺子起点");
        check(Tile.isSequenceStart(6), "万7 可为顺子起点");
        check(!Tile.isSequenceStart(7), "万8 不能为顺子起点");
        check(!Tile.isSequenceStart(8), "万9 不能为顺子起点");
        check(!Tile.isSequenceStart(27), "东 不能为顺子起点");
        check(!Tile.isSequenceStart(31), "中 不能为顺子起点");

        eq(0, Tile.rankOf(0), "万1 rank=0");
        eq(8, Tile.rankOf(8), "万9 rank=8");
        eq(0, Tile.rankOf(27), "东 rank=0");
        eq(3, Tile.rankOf(30), "北 rank=3");
        eq(2, Tile.rankOf(33), "白 rank=2");

        check("1万".equals(Tile.name(0)), "0 显示 1万");
        check("东".equals(Tile.name(27)), "27 显示 东");
        check("中".equals(Tile.name(31)) && "发".equals(Tile.name(32))
                        && "白".equals(Tile.name(33)),
                "箭牌 31/32/33 依次是 中/发/白（与图集里 红中 / 绿发 / 蓝白 的配色一致）");
    }

    // ==================================================================
    // 2. 座次
    // ==================================================================

    private static void testSeatOrder() {
        System.out.println("[2] 座次与下家");
        check(Seat.EAST.next() == Seat.SOUTH, "东的下家是南");
        check(Seat.SOUTH.next() == Seat.WEST, "南的下家是西");
        check(Seat.WEST.next() == Seat.NORTH, "西的下家是北");
        check(Seat.NORTH.next() == Seat.EAST, "北的下家是东");
        check(Seat.EAST.prev() == Seat.NORTH, "东的上家是北");

        eq(1, Seat.stepFrom(Seat.EAST, Seat.SOUTH), "东→南 1 步");
        eq(3, Seat.stepFrom(Seat.EAST, Seat.NORTH), "东→北 3 步");
        eq(0, Seat.stepFrom(Seat.WEST, Seat.WEST), "同一家 0 步");
        check(Seat.after(Seat.NORTH, 2) == Seat.SOUTH, "北的第 2 个下家是南");
    }

    // ==================================================================
    // 3. 基本和牌
    // ==================================================================

    private static void testBasicWin() {
        System.out.println("[3] 基本和牌判定");

        check(WinChecker.isWinning(H("123m456m789m123p11s")), "4 组 + 1 对（含顺子）");
        check(WinChecker.isWinning(H("111m222m333m444m55m")), "4 刻子 + 1 对");
        check(WinChecker.isWinning(H("111m222m333m444m55s")), "跨门刻子 + 对");
        check(!WinChecker.isWinning(H("123m456m789m123p12s")), "两张不同作雀头 -> 不和");
        check(!WinChecker.isWinning(H("123m456m789m123p")), "只有 12 张 -> 不和");

        // 8-9-1 不能绕回
        Hand wrap = handOf(7, 8, 0, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4);
        check(!WinChecker.isWinning(wrap), "8-9-1 不是顺子");

        // 顺子不能跨门
        Hand cross = handOf(6, 7, 9, 10, 10, 10, 11, 11, 11, 12, 12, 12, 13, 13);
        check(!WinChecker.isWinning(cross), "顺子不能跨门");

        // 多拆法都要枚举出来
        List<WinChecker.Decomp> ds = WinChecker.decompositions(H("11122233344455m"));
        check(ds.size() >= 2, "11122233344455 至少 2 种拆法");
        boolean hasTriplets = false;
        boolean hasNormal = false;
        for (WinChecker.Decomp d : ds) {
            if (d.allTriplets) {
                hasTriplets = true;
            } else {
                hasNormal = true;
            }
        }
        check(hasTriplets, "存在全刻子拆法（碰碰胡）");
        check(hasNormal, "存在顺子拆法（普通）");
    }

    // ==================================================================
    // 4. 字牌约束
    // ==================================================================

    private static void testHonorRules() {
        System.out.println("[4] 字牌不能组顺子");

        Hand h = handOf(27, 28, 29, 0, 0, 0, 1, 1, 1, 2, 2, 2, 9, 9);
        check(!WinChecker.isWinning(h), "东南西 不能当顺子");

        Hand h2 = handOf(31, 32, 33, 0, 0, 0, 1, 1, 1, 2, 2, 2, 9, 9);
        check(!WinChecker.isWinning(h2), "中发白 不能当顺子");

        check(WinChecker.isWinning(H("111z222z333z444z55z")), "东南西北 各 3 张 + 箭对 = 和牌");
        check(WinChecker.isWinning(H("111m222z333z444z55z")), "万刻 + 字刻 混搭");
    }

    // ==================================================================
    // 5. 七对
    // ==================================================================

    private static void testSevenPairs() {
        System.out.println("[5] 七对 / 龙七对");

        check(WinChecker.isSevenPairs(H("1122334455p6677s")), "7 个对子");
        check(!WinChecker.isSevenPairs(H("11223344556678m")), "6 对 + 2 单 -> 不是七对");
        check(!WinChecker.isDragonSevenPairs(H("1122334455p6677s")), "普通七对不是龙七对");
        check(WinChecker.isDragonSevenPairs(H("1111m2222m3333p44s")), "含四张 -> 龙七对");
        check(WinChecker.isSevenPairs(H("1111m22334455p66s")), "四张算两对");

        Hand melded = H("1122334455p6677s");
        melded.addMeld(Meld.pong(0, Seat.SOUTH));
        check(!WinChecker.isSevenPairs(melded), "有副露就不是七对");

        check(WinChecker.isStandardWin(H("11223344556677m")), "同一手牌也能拆成标准型");
    }

    // ==================================================================
    // 6. 带副露
    // ==================================================================

    private static void testWithMelds() {
        System.out.println("[6] 副露张数与和牌");

        Hand h = H("123m456m789m11s");
        h.addMeld(Meld.pong(9, Seat.SOUTH));
        eq(11, h.concealedTiles(), "1 副露 -> 暗牌 11 张");
        eq(14, h.concealedTiles() + 3, "总张数 14");
        check(WinChecker.isWinning(h), "1 碰 + 3 组 + 1 对 = 和牌");

        Hand h2 = H("123m456m11s");
        h2.addMeld(Meld.pong(9, Seat.SOUTH));
        h2.addMeld(Meld.kongConcealed(10, Seat.EAST));
        eq(8, h2.concealedTiles(), "2 副露（含杠）-> 暗牌 8 张");
        eq(15, h2.concealedTiles() + 3 + 4, "含杠总张数 = 14 + 1");
        eq(1, h2.kongCount(), "杠数 1");
        check(WinChecker.isWinning(h2), "碰 + 暗杠 + 2 组 + 1 对 = 和牌");

        Hand bad = H("123m456m11s");
        bad.addMeld(Meld.pong(9, Seat.SOUTH));
        check(!WinChecker.isWinning(bad), "暗牌 8 张 + 1 碰（共 11 张）不和");

        Hand m1 = H("123m456m789m11s");
        m1.addMeld(Meld.kongConcealed(9, Seat.EAST));
        check(m1.isConcealedHand(), "只有暗杠 -> 仍是门清");

        Hand m2 = H("123m456m789m11s");
        m2.addMeld(Meld.pong(9, Seat.SOUTH));
        check(!m2.isConcealedHand(), "碰 -> 破坏门清");

        Hand m3 = H("123m456m789m11s");
        m3.addMeld(Meld.kongExposed(9, Seat.SOUTH));
        check(!m3.isConcealedHand(), "明杠 -> 破坏门清");

        Hand m4 = H("123m456m789m11s");
        m4.addMeld(Meld.kongAdded(9, Seat.SOUTH, Seat.EAST));
        check(!m4.isConcealedHand(), "补杠 -> 破坏门清");
    }

    // ==================================================================
    // 7. 听牌
    // ==================================================================

    private static void testWaitingTiles() {
        System.out.println("[7] 听牌");

        Hand h = H("123m456m789m123p5s");
        BitSet w = WinChecker.waitingTiles(h);
        eq(1, w.cardinality(), "只有 1 个进张");
        check(w.get(Tile.of(2, 4)), "进张 = 5条");

        // 4 张全在手里不算进张
        Hand h4 = H("1111m222m333m44m5m");
        BitSet w4 = WinChecker.waitingTiles(h4);
        check(!w4.get(Tile.of(0, 0)), "手里已有 4 张 1万，不可能再摸到");

        // 明显不听
        check(!WinChecker.isTenpai(H("159m159p159s1234z")), "13 张孤张不听");

        // 13 张听牌
        check(WinChecker.isTenpai(H("123m456m789m123p5s")), "13 张听牌");
    }

    // ==================================================================
    // 8. 倍数
    // ==================================================================

    private static void testScorerMultipliers() {
        System.out.println("[8] 倍数表");

        Scorer.Context self = Scorer.Context.selfDraw();
        Scorer.Context plain = Scorer.Context.plain();

        // 七对 ×2（不叠门清）
        eq(2, Scorer.score(H("1122334455p6677s"), self).multiplier, "七对 = 2");

        // 龙七对 ×4（不是 ×8）
        eq(4, Scorer.score(H("1111m2222m3333p44s"), self).multiplier, "龙七对 = 4");

        // 七对 + 清一色 = 4
        eq(4, Scorer.score(H("11223344556677p"), self).multiplier, "七对 + 清一色 = 4");

        // 龙七对 + 清一色 = 8
        eq(8, Scorer.score(H("11112222333344m"), self).multiplier, "龙七对 + 清一色 = 8");

        // 天胡 + 龙七对 + 字一色 = 8*4*4 = 128
        Hand dragonHonors = H("1111z2222z3333z44z");
        check(WinChecker.isDragonSevenPairs(dragonHonors), "字牌龙七对成立");
        eq(128, Scorer.score(dragonHonors, new Scorer.Context(false, false, true, false)).multiplier,
                "天胡 + 龙七对 + 字一色 = 128");

        // 碰碰胡 + 清一色 + 门清 = 8
        eq(8, Scorer.score(H("111m222m333m444m55m"), self).multiplier,
                "碰碰胡 + 清一色 + 门清 = 8");

        // 清一色 + 门清 = 4
        eq(4, Scorer.score(H("123m456m789m234m55m"), self).multiplier, "清一色 + 门清 = 4");

        // 普通 + 门清 = 2
        eq(2, Scorer.score(H("123m456m789m123p55s"), self).multiplier, "普通 + 门清 = 2");
        eq(2, Scorer.score(H("123m456m789m123p55s"), plain).multiplier, "点炮同样 = 2");

        // 字一色 + 碰碰胡 + 门清 = 16
        eq(16, Scorer.score(H("111z222z333z444z55z"), self).multiplier,
                "字一色 + 碰碰胡 + 门清 = 16");

        // 天胡 + 字一色 + 碰碰胡 = 8*4*2 = 64（天胡不叠门清）
        eq(64, Scorer.score(H("111z222z333z444z55z"), new Scorer.Context(false, false, true, false)).multiplier,
                "天胡 + 字一色 + 碰碰胡 = 64");

        // 杠上开花：暗杠不破门清 -> 碰碰胡 2 * 门清 2 * 杠花 4 = 16
        Hand kongDark = H("222m333m444m55m");
        kongDark.addMeld(Meld.kongConcealed(Tile.of(Tile.SUIT_WIND, 0), Seat.EAST));
        eq(16, Scorer.score(kongDark, new Scorer.Context(true, true, false, false)).multiplier,
                "碰碰胡 + 门清（暗杠）+ 杠上开花 = 16");

        // 明杠破门清 -> 碰碰胡 2 * 杠花 4 = 8
        Hand kongLight = H("222m333m444m55m");
        kongLight.addMeld(Meld.kongExposed(Tile.of(Tile.SUIT_WIND, 0), Seat.SOUTH));
        eq(8, Scorer.score(kongLight, new Scorer.Context(true, true, false, false)).multiplier,
                "碰碰胡（明杠破门清）+ 杠上开花 = 8");

        // 从高不从低
        eq(8, Scorer.score(H("11122233344455m"), self).multiplier,
                "11122233344455m 取碰碰胡拆法 = 8");

        // 清一色 / 字一色
        check(Scorer.isFlush(H("123m456m789m234m55m")), "清一色判定");
        check(!Scorer.isFlush(H("123m456m789m234p55m")), "混门不是清一色");
        check(Scorer.isAllHonors(H("111z222z333z444z55z")), "字一色判定");
        check(!Scorer.isAllHonors(H("111z222z333m444z55z")), "有万不是字一色");
    }

    private static void testScorerMaxMultiplier() {
        System.out.println("[9] 理论最大倍数");
        Hand h = H("111z222z333z444z55z");
        Scorer.Result r = Scorer.score(h, new Scorer.Context(true, false, false, true));
        eq(128, r.multiplier, "地胡+字一色+碰碰胡+门清 = 128");
        System.out.println("    最大倍数明细：" + r);
    }

    // ==================================================================
    // 10. 账本
    // ==================================================================

    private static void testLedgerBasic() {
        System.out.println("[10] 账本：基本点炮");

        Ledger l = new Ledger();
        for (Seat s : Seat.values()) {
            l.setBalance(s, 100);
        }
        for (Seat s : Seat.values()) {
            l.seatIn(s, 4);
        }
        eq(96, l.balance(Seat.EAST), "入座后余额 96");
        eq(4, l.escrow(Seat.EAST), "入座后托管 4");
        eq(100, l.total(Seat.EAST), "可用总额仍 100");

        l.charge(Seat.SOUTH, Seat.EAST, 4, "点炮");
        Ledger.Settlement st = l.commit();
        eq(4, st.paid[Seat.SOUTH.index()], "输家实付 4");
        eq(4, st.received[Seat.EAST.index()], "赢家实收 4");
        eq(96, l.balance(Seat.SOUTH), "输家余额 96（净损 4）");
        eq(104, l.balance(Seat.EAST), "赢家余额 104");
        eq(0, l.escrow(Seat.SOUTH), "结算后托管清零");

        int sum = 0;
        for (Seat s : Seat.values()) {
            sum += l.balance(s);
        }
        eq(400, sum, "总额守恒");
    }

    private static void testLedgerTruncation() {
        System.out.println("[11] 账本：余额截断");

        Ledger l = new Ledger();
        for (Seat s : Seat.values()) {
            l.setBalance(s, 20);
            l.seatIn(s, 4);
        }
        l.charge(Seat.SOUTH, Seat.EAST, 32, "点炮");
        Ledger.Settlement st = l.commit();
        eq(32, st.owed[Seat.SOUTH.index()], "应付 32");
        eq(20, st.paid[Seat.SOUTH.index()], "实付 20（减到 0）");
        eq(0, l.balance(Seat.SOUTH), "输家余额归零");
        eq(40, l.balance(Seat.EAST), "赢家只收实付 20（原 20 + 收 20）");

        int sum = 0;
        for (Seat s : Seat.values()) {
            sum += l.balance(s);
        }
        eq(80, sum, "截断后总额仍守恒");
    }

    private static void testLedgerProportional() {
        System.out.println("[12] 账本：多债权人按比例");

        Ledger l = new Ledger();
        for (Seat s : Seat.values()) {
            l.setBalance(s, 0);
        }
        l.setBalance(Seat.SOUTH, 100);
        l.charge(Seat.SOUTH, Seat.EAST, 512, "点炮");
        l.charge(Seat.SOUTH, Seat.WEST, 4, "杠款");
        l.charge(Seat.SOUTH, Seat.NORTH, 4, "杠款");
        Ledger.Settlement st = l.commit();
        eq(100, st.paid[Seat.SOUTH.index()], "实付 100");
        eq(98, st.received[Seat.EAST.index()], "最大债权人得 98");
        eq(1, st.received[Seat.WEST.index()], "小额债权人得 1");
        eq(1, st.received[Seat.NORTH.index()], "小额债权人得 1");
        eq(100, st.received[Seat.EAST.index()] + st.received[Seat.WEST.index()]
                + st.received[Seat.NORTH.index()], "分配总额 = 实付");
    }

    /**
     * 结算结果必须与座位分配无关。
     *
     * <p>以前 `commit()` 是边结算边取可付额，而收款方即时入账 —— 于是"过一手"的钱会看
     * 座位顺序而定：付款方排在过手人前面就过不去，排在后面就过得去。这里把同一笔经济
     * 关系摆到两组不同的座位上，要求结果完全一致。</p>
     */
    private static void testLedgerOrder() {
        System.out.println("[13b] 账本：结算与座位顺序无关");

        // 付款方 → 过一手（手里 0）→ 最终收款方，各付 10
        int[] forward = passThrough(Seat.EAST, Seat.SOUTH, Seat.WEST);    // 付款方座位序在前
        int[] backward = passThrough(Seat.NORTH, Seat.SOUTH, Seat.WEST);  // 付款方座位序在后

        check(forward[0] == backward[0] && forward[1] == backward[1]
                && forward[2] == backward[2], "换座位分配结果必须一样");
        eq(10, forward[0] + forward[1] + forward[2], "钱没凭空消失");
        eq(0, forward[0], "付款方扣光");
        eq(0, forward[2], "过手人本局可付 0（不算本局收到的钱），最终收款方收不到");
    }

    /** 三个角色摆到指定座位上，结算后返回 {付款方, 过一手, 收款方} 的余额。 */
    private static int[] passThrough(Seat payer, Seat middle, Seat payee) {
        Ledger l = new Ledger();
        l.setBalance(payer, 10);
        l.charge(payer, middle, 10, "过一手");
        l.charge(middle, payee, 10, "过一手");
        l.commit();
        return new int[]{l.balance(payer), l.balance(middle), l.balance(payee)};
    }
    private static void testLedgerVoid() {
        System.out.println("[13] 账本：流局作废");

        Ledger l = new Ledger();
        for (Seat s : Seat.values()) {
            l.setBalance(s, 100);
            l.seatIn(s, 4);
        }
        l.charge(Seat.NORTH, Seat.EAST, 12, "暗杠");
        eq(1, l.pendingEntries().size(), "杠款已记账");
        l.voidHand();
        eq(100, l.balance(Seat.EAST), "流局后押注退回");
        eq(100, l.balance(Seat.NORTH), "流局后付款方余额不变");
        eq(0, l.pendingEntries().size(), "账本清空");
    }

    // ==================================================================
    // 21. 发牌顺序（§13 · 51）
    // ==================================================================

    /**
     * 发牌顺序已经写进 {@link #dealPos}，这里是它的规格断言 + 和状态机实际发牌的对照。
     *
     * <p>这条是"逻辑层 vs 视觉层"那次分叉的护栏：{@code GameState.start()}、
     * {@code DealPlan}、测试夹具三处任一改动而不对齐，这里立刻红灯。</p>
     */
    private static void testDealOrder() {
        System.out.println("[21] 发牌顺序：庄家起 2 墩 × 3 圈 + 跳牌");

        // ---- 顺序本身 ----
        eq(0, dealPos(Seat.EAST, Seat.EAST, 0), "庄家第 1 张 = 墙里第 0 张");
        eq(3, dealPos(Seat.EAST, Seat.EAST, 3), "庄家第 4 张（一墩 2 张 ×2）连着拿");
        eq(4, dealPos(Seat.EAST, Seat.SOUTH, 0), "南家第 1 张 = 墙里第 4 张（下一家接着拿 4 张）");
        eq(16, dealPos(Seat.EAST, Seat.EAST, 4), "庄家第 5 张 = 第 2 圈开头");
        eq(32, dealPos(Seat.EAST, Seat.EAST, 8), "庄家第 9 张 = 第 3 圈开头");
        eq(48, dealPos(Seat.EAST, Seat.EAST, 12), "庄家跳牌第 1 张");
        eq(49, dealPos(Seat.EAST, Seat.EAST, 13), "庄家跳牌第 2 张 = 第 14 张");
        eq(50, dealPos(Seat.EAST, Seat.SOUTH, 12), "南家第 13 张在跳牌之后");
        eq(52, dealPos(Seat.EAST, Seat.NORTH, 12), "北家第 13 张 = 最后一张");

        // ---- 换庄家：起点跟着庄家走 ----
        eq(0, dealPos(Seat.SOUTH, Seat.SOUTH, 0), "南家做庄时庄家先拿");
        eq(12, dealPos(Seat.SOUTH, Seat.EAST, 0), "南家做庄时东家第 1 张排在第 4 家");

        // ---- 四个庄家位下 0..52 都恰好用一次 ----
        boolean allOnce = true;
        for (Seat d : Seat.values()) {
            BitSet used = new BitSet(53);
            for (Seat s : Seat.values()) {
                int n = s == d ? 14 : 13;
                for (int slot = 0; slot < n; slot++) {
                    int p = dealPos(d, s, slot);
                    if (used.get(p)) {
                        allOnce = false;
                    }
                    used.set(p);
                }
            }
            allOnce &= used.cardinality() == 53;
        }
        check(allOnce, "四个庄家位下：0..52 每个下标恰好用一次");

        // ---- 和状态机实际发出来的牌对照 ----
        // 每家一段互不重叠的牌，乱了立刻看得出来
        int[][] hands = new int[4][];
        for (int s = 0; s < 4; s++) {
            int n = s == 0 ? 14 : 13;
            hands[s] = new int[n];
            for (int i = 0; i < n; i++) {
                hands[s][i] = s * 8 + (i % 8);
            }
        }
        GameState g = new GameState(Seat.EAST,
                wallFor(hands[0], hands[1], hands[2], hands[3]), false);
        g.start();

        eq(83, g.wall().remaining(), "发完 53 张，牌墙剩 83 张");
        for (Seat seat : Seat.values()) {
            int[] expect = new int[Tile.KIND_COUNT];
            for (int k : hands[seat.index()]) {
                expect[k]++;
            }
            boolean same = true;
            for (int k = 0; k < Tile.KIND_COUNT; k++) {
                same &= g.hand(seat).count(k) == expect[k];
            }
            eq(seat == Seat.EAST ? 14 : 13, g.hand(seat).concealedTiles(), seat + " 张数");
            check(same, seat + " 拿到的就是夹具给它的那 13/14 张");
        }
    }


    /** 构造可控牌墙：指定位置换成指定 kind，其余用剩下的牌补满。 */
    private static Wall buildWall(int[] positions, int[] tiles) {
        int[] seq = new int[136];
        Arrays.fill(seq, -1);
        int[] remaining = new int[Tile.KIND_COUNT];
        Arrays.fill(remaining, 4);
        for (int i = 0; i < positions.length; i++) {
            int pos = positions[i];
            int kind = tiles[i];
            if (seq[pos] != -1) {
                throw new IllegalArgumentException("位置重复：" + pos);
            }
            seq[pos] = kind;
            remaining[kind]--;
            if (remaining[kind] < 0) {
                throw new IllegalArgumentException("牌超额：kind " + kind);
            }
        }
        int k = 0;
        for (int i = 0; i < seq.length; i++) {
            if (seq[i] != -1) {
                continue;
            }
            while (remaining[k] == 0) {
                k++;
            }
            seq[i] = k;
            remaining[k]--;
        }
        return Wall.fromSequence(seq);
    }

    /**
     * 真实发牌顺序（§13 · 51）：牌墙下标 ← 哪个座位的第几格位。
     *
     * <p>庄家起、每人 2 墩（4 张）× 3 圈；然后庄家跳牌 2 张（上层），其余三家各 1 张。
     * 和 {@code GameState.start()} / {@code DealPlan.build()} 是同一套映射，
     * 改动时三处必须一起改，否则"第几张给谁"会对不上（{@link #testDealOrder()} 会当场报）。</p>
     *
     * <p>包内共享：{@code AiTest} 建夹具时也用这一份。</p>
     *
     * @param dealer 庄家
     * @param seat   哪个座位
     * @param slot   这个座位的第几张（庄家 0..13，闲家 0..12）
     */
    static int dealPos(Seat dealer, Seat seat, int slot) {
        int d = Seat.stepFrom(dealer, seat);
        if (slot < 12) {
            return (slot / 4) * 16 + d * 4 + slot % 4;
        }
        return d == 0 ? 48 + (slot - 12) : 49 + d;   // 跳牌
    }

    /**
     * 把四家起手牌按真实发牌顺序摊进牌墙，再按顺序排上 {@code draws}（发完 53 张之后要摸的牌）。
     */
    private static Wall wallWithDraws(int[][] hands, int[] draws) {
        int dealt = 0;
        for (int[] h : hands) {
            dealt += h.length;
        }
        int[] pos = new int[dealt + draws.length];
        int[] tiles = new int[pos.length];
        int i = 0;
        for (int s = 0; s < 4; s++) {
            for (int slot = 0; slot < hands[s].length; slot++) {
                pos[i] = dealPos(Seat.EAST, Seat.of(s), slot);
                tiles[i] = hands[s][slot];
                i++;
            }
        }
        for (int j = 0; j < draws.length; j++) {
            pos[i] = dealt + j;
            tiles[i] = draws[j];
            i++;
        }
        return buildWall(pos, tiles);
    }

    private static Wall wallFor(int[] east, int[] south, int[] west, int[] north) {
        if (east.length != 14 || south.length != 13 || west.length != 13 || north.length != 13) {
            throw new IllegalArgumentException("张数不对");
        }
        return wallWithDraws(new int[][]{east, south, west, north}, new int[0]);
    }

    /**
     * 只关心东家起手牌时的夹具：另外三家用一组固定的填充牌。
     *
     * <p>填充牌与 {@link #testActionValidation()} 用到的牌叠起来不超过 4 张/种，
     * 否则 {@code buildWall} 会当场报"牌超额"。</p>
     */
    private static GameState gameWithEastHand(int[] east) {
        if (east.length != 14) {
            throw new IllegalArgumentException("东家要给 14 张，实际 " + east.length);
        }
        int[] south = {12, 13, 14, 21, 22, 23, 29, 30, 31, 32, 33, 3, 5};
        int[] west = {6, 7, 8, 15, 16, 17, 24, 25, 26, 27, 28, 4, 9};
        int[] north = {0, 1, 2, 9, 10, 11, 18, 19, 20, 29, 30, 31, 32};
        return new GameState(Seat.EAST, wallFor(east, south, west, north), false);
    }

    // ==================================================================
    // 14. 响应窗口顺序
    // ==================================================================

    private static void testResponseOrder() {
        System.out.println("[14] 响应窗口：多家能胡，最近者优先");

        int[] east = {
                Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0),
                Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1),
                Tile.of(3, 2), Tile.of(3, 2), Tile.of(3, 2),
                Tile.of(3, 3), Tile.of(3, 3), Tile.of(3, 3),
                Tile.of(2, 4), Tile.of(4, 0)
        };
        // 南：123m 456m 789m 234p + 5条（听 5条）
        int[] south = {
                Tile.of(0, 0), Tile.of(0, 1), Tile.of(0, 2),
                Tile.of(0, 3), Tile.of(0, 4), Tile.of(0, 5),
                Tile.of(0, 6), Tile.of(0, 7), Tile.of(0, 8),
                Tile.of(1, 1), Tile.of(1, 2), Tile.of(1, 3),
                Tile.of(2, 4)
        };
        // 西：杂牌，不含 5条
        int[] west = {
                Tile.of(2, 0), Tile.of(2, 1), Tile.of(2, 2),
                Tile.of(2, 6), Tile.of(2, 7), Tile.of(2, 8),
                Tile.of(4, 0), Tile.of(4, 0),
                Tile.of(4, 1), Tile.of(4, 1),
                Tile.of(4, 2), Tile.of(4, 2),
                Tile.of(0, 0)
        };
        // 北：111p 222p 333p 456s + 5条（也听 5条）
        int[] north = {
                Tile.of(1, 0), Tile.of(1, 0), Tile.of(1, 0),
                Tile.of(1, 1), Tile.of(1, 1), Tile.of(1, 1),
                Tile.of(1, 2), Tile.of(1, 2), Tile.of(1, 2),
                Tile.of(2, 3), Tile.of(2, 4), Tile.of(2, 5),
                Tile.of(2, 4)
        };

        Wall wall = wallFor(east, south, west, north);
        GameState g = new GameState(Seat.EAST, wall, false);
        g.start();

        eq(13, g.hand(Seat.SOUTH).concealedTiles(), "南家 13 张");
        eq(14, g.hand(Seat.EAST).concealedTiles(), "庄家 14 张");

        g.act(Seat.EAST, ActionType.DISCARD, Tile.of(2, 4));
        check(g.phase() == Phase.RESPONSE, "进入响应窗口");
        check(g.actor() == Seat.SOUTH, "最近的一家（南）先被询问");

        boolean canWin = false;
        for (Option o : g.options()) {
            if (o.type == ActionType.WIN) {
                canWin = true;
            }
        }
        check(canWin, "南家可以胡");

        g.pass(Seat.SOUTH);
        check(g.actor() == Seat.NORTH, "南家过后顺延到北家");

        g.act(Seat.NORTH, ActionType.WIN, Tile.of(2, 4));
        check(g.phase() == Phase.ENDED, "北家胡牌结束");
        check(g.winner() == Seat.NORTH, "赢家是北家");
        check(g.endReason() == EndReason.WIN, "结束原因是和牌");
        eq(2, g.winResult().multiplier, "北家倍数 = 门清 ×2");
    }

    // ==================================================================
    // 15. 流局与退款
    // ==================================================================

    private static void testDrawAndRefund() {
        System.out.println("[15] 流局与押注退回");

        int[] seq = new int[53];
        int[] remaining = new int[Tile.KIND_COUNT];
        Arrays.fill(remaining, 4);
        for (int i = 0; i < 53; i++) {
            int k = 0;
            while (remaining[k] == 0) {
                k++;
            }
            seq[i] = k;
            remaining[k]--;
        }
        Wall wall = Wall.fromSequence(seq);

        GameState g = new GameState(Seat.EAST, wall, true);
        for (Seat s : Seat.values()) {
            g.setBalance(s, 100);
            g.seatIn(s, 4);
        }
        g.start();
        eq(0, g.wall().remaining(), "发完 53 张后牌墙为空");
        check(g.phase() == Phase.SELF_ACTION, "庄家仍要先打一张");

        g.act(Seat.EAST, ActionType.DISCARD, firstKind(g.hand(Seat.EAST)));
        check(g.phase() == Phase.ENDED, "下家摸牌时流局");
        check(g.endReason() == EndReason.DRAW, "结束原因是流局");

        for (Seat s : Seat.values()) {
            eq(100, g.ledger().balance(s), "流局后押注全额退回：" + s);
        }
    }

    private static int firstKind(Hand h) {
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (h.count(k) > 0) {
                return k;
            }
        }
        throw new IllegalStateException("空手牌");
    }

    // ==================================================================
    // 16. 天胡
    // ==================================================================

    private static void testHeavenlyWin() {
        System.out.println("[16] 天胡");

        int[] east = {
                Tile.of(0, 0), Tile.of(0, 0), Tile.of(0, 0),
                Tile.of(0, 1), Tile.of(0, 1), Tile.of(0, 1),
                Tile.of(0, 2), Tile.of(0, 2), Tile.of(0, 2),
                Tile.of(0, 3), Tile.of(0, 3), Tile.of(0, 3),
                Tile.of(0, 4), Tile.of(0, 4)
        };
        int[] filler13 = {
                Tile.of(1, 0), Tile.of(1, 1), Tile.of(1, 2), Tile.of(1, 3),
                Tile.of(1, 4), Tile.of(1, 5), Tile.of(1, 6), Tile.of(1, 7),
                Tile.of(2, 0), Tile.of(2, 1), Tile.of(2, 2), Tile.of(2, 3), Tile.of(2, 4)
        };
        Wall wall = wallFor(east, filler13, filler13, filler13);
        GameState g = new GameState(Seat.EAST, wall, false);
        g.start();

        boolean canWin = false;
        for (Option o : g.options()) {
            if (o.type == ActionType.WIN) {
                canWin = true;
            }
        }
        check(canWin, "庄家起手即可胡（天胡）");

        g.act(Seat.EAST, ActionType.WIN, -1);
        check(g.winner() == Seat.EAST, "庄家天胡");
        eq(east[13], g.winTile(), "天胡的和牌张 = 庄家起手第 14 张");
        eq(32, g.winResult().multiplier, "天胡 + 碰碰胡 + 清一色 = 32");
    }

    // ==================================================================
    // 18. 地胡（Q1=A：第一次「正常摸牌」即胡，杠的补牌不算）
    // ==================================================================

    private static void testEarthlyWin() {
        System.out.println("[18] 地胡");

        int[] east = {
                Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0),
                Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1),
                Tile.of(3, 2), Tile.of(3, 2), Tile.of(3, 2),
                Tile.of(3, 3), Tile.of(3, 3), Tile.of(3, 3),
                Tile.of(4, 0), Tile.of(4, 2)
        };
        // 南：123m456m789m234p + 5条（听 5条）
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
                Tile.of(0, 0), Tile.of(0, 1), Tile.of(0, 2)
        };
        int[] north = {
                Tile.of(1, 0),
                Tile.of(1, 5), Tile.of(1, 5), Tile.of(1, 5),
                Tile.of(1, 6), Tile.of(1, 6), Tile.of(1, 6),
                Tile.of(1, 7), Tile.of(1, 7), Tile.of(1, 7),
                Tile.of(1, 8), Tile.of(1, 8), Tile.of(1, 8)
        };

        // 第 54 张（= 南家第一次摸牌）放 5条
        Wall wall = wallWithDraws(
                new int[][]{east, south, west, north}, new int[]{Tile.of(2, 4)});
        GameState g = new GameState(Seat.EAST, wall, false);
        g.start();

        // 庄家打一张没人要的牌（发）
        g.act(Seat.EAST, ActionType.DISCARD, Tile.of(4, 2));
        check(g.phase() == Phase.SELF_ACTION, "无人响应，轮到南家");

        boolean canWin = false;
        for (Option o : g.options()) {
            if (o.type == ActionType.WIN) {
                canWin = true;
            }
        }
        check(canWin, "南家第一次摸牌即胡（地胡）");

        g.act(Seat.SOUTH, ActionType.WIN, Tile.of(2, 4));
        check(g.winner() == Seat.SOUTH, "地胡赢家是南家");
        // 地胡 ×8 × 门清 ×2 = 16
        eq(16, g.winResult().multiplier, "地胡 + 门清 = 16");
    }

    // ==================================================================
    // 19. 随机对局
    // ==================================================================

    /** 一点点牌效：留对子、留搭子，打孤张。纯随机打牌和牌率接近 0，测不到和牌路径。 */
    private static int heuristicDiscard(Hand h, Random rnd) {
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            int c = h.count(k);
            if (c == 0) {
                continue;
            }
            double s = c >= 2 ? 10 + c : 0;
            if (Tile.isNumber(k)) {
                for (int d = -2; d <= 2; d++) {
                    if (d == 0) {
                        continue;
                    }
                    int n = k + d;
                    if (n < 0 || n >= Tile.KIND_COUNT) {
                        continue;
                    }
                    if (Tile.isNumber(n) && Tile.suitOf(n) == Tile.suitOf(k) && h.count(n) > 0) {
                        s += 3.0 - Math.abs(d);
                    }
                }
            }
            s += rnd.nextDouble() * 0.5;
            if (s < bestScore) {
                bestScore = s;
                best = k;
            }
        }
        return best;
    }

    private static void testRandomGames() {
        System.out.println("[17] 随机对局（状态机压力测试）");

        int hands = 300;
        int wins = 0;
        int draws = 0;
        int maxSteps = 0;
        int totalKongs = 0;
        int totalPongs = 0;
        Random rnd = new Random(20260101L);

        for (int i = 0; i < hands; i++) {
            Seat dealer = Seat.of(i % 4);
            boolean money = (i % 2 == 0);
            GameState g = new GameState(dealer, 1000L + i, money);
            if (money) {
                for (Seat s : Seat.values()) {
                    g.setBalance(s, 40 + rnd.nextInt(60));
                    g.seatIn(s, 4);
                }
            }
            g.start();

            int steps = 0;
            while (g.phase() != Phase.ENDED) {
                Seat actor = g.actor();
                List<Option> opts = g.options();
                if (opts.isEmpty()) {
                    throw new IllegalStateException("无可行动作：" + g);
                }
                // 自检：能胡就必须能选胡
                boolean hasWin = false;
                for (Option o : opts) {
                    if (o.type == ActionType.WIN) {
                        hasWin = true;
                    }
                }
                if (g.phase() == Phase.SELF_ACTION) {
                    boolean shouldWin = WinChecker.isWinning(g.hand(actor));
                    if (shouldWin != hasWin) {
                        throw new IllegalStateException("自摸检测不一致：" + g.hand(actor));
                    }
                }

                Option chosen = null;
                for (Option o : opts) {
                    if (o.type == ActionType.WIN) {
                        chosen = o;
                        break;
                    }
                }
                if (chosen == null && g.phase() == Phase.SELF_ACTION) {
                    List<Option> kongs = new ArrayList<>();
                    for (Option o : opts) {
                        if (o.type == ActionType.KONG_CONCEALED || o.type == ActionType.KONG_ADDED) {
                            kongs.add(o);
                        }
                    }
                    if (!kongs.isEmpty() && rnd.nextBoolean()) {
                        chosen = kongs.get(rnd.nextInt(kongs.size()));
                    } else {
                        chosen = new Option(ActionType.DISCARD, heuristicDiscard(g.hand(actor), rnd));
                    }
                }
                if (chosen == null) {
                    // 响应窗口：碰/杠以一定概率接受，否则过
                    List<Option> acts = new ArrayList<>();
                    for (Option o : opts) {
                        if (o.type != ActionType.PASS) {
                            acts.add(o);
                        }
                    }
                    if (!acts.isEmpty() && rnd.nextInt(100) < 70) {
                        chosen = acts.get(rnd.nextInt(acts.size()));
                        if (chosen.type == ActionType.KONG_EXPOSED) {
                            totalKongs++;
                        } else if (chosen.type == ActionType.PONG) {
                            totalPongs++;
                        }
                    } else {
                        chosen = new Option(ActionType.PASS, -1);
                    }
                }

                g.act(actor, chosen.type, chosen.kind);
                steps++;
                if (steps > 4000) {
                    throw new IllegalStateException("对局未在 4000 步内结束：" + g);
                }
            }
            maxSteps = Math.max(maxSteps, steps);

            if (g.endReason() == EndReason.WIN) {
                wins++;
            } else {
                draws++;
            }
            if (g.ledger() != null) {
                int sum = 0;
                for (Seat s : Seat.values()) {
                    if (g.ledger().balance(s) < 0) {
                        throw new IllegalStateException("余额为负：" + s);
                    }
                    sum += g.ledger().balance(s);
                }
                if (g.endReason() == EndReason.DRAW) {
                    // 流局不该改变任何人的余额
                    // （这里只能验非负，具体退款在 [15] 已单独验）
                }
            }
        }

        System.out.println("    " + hands + " 局：" + wins + " 和牌 / " + draws + " 流局，最长 "
                + maxSteps + " 步，杠 " + totalKongs + " 次、碰 " + totalPongs + " 次");
        eq(hands, wins + draws, "每局都正常结束");
        check(wins > hands * 3 / 4, "和牌率应高于 75%（实际 " + wins + "/" + hands + "）");
        check(draws > 0, "应该出现流局（验证流局分支被覆盖）");
        check(totalKongs > 0, "应该出现杠（验证杠流程）");
        check(totalPongs > 0, "应该出现碰（验证碰流程）");
    }

    // ==================================================================
    // 20. 规则 14：补杠放弃即永久放弃
    // ==================================================================

    private static void testAddedKongDecline() {
        System.out.println("[20] 补杠：放弃即永久放弃（规则 14）");

        // ---- 单元层：标记本身，以及 copy 会不会丢 ----
        Hand unit = H("1m");
        unit.addMeld(Meld.pong(4, Seat.SOUTH));
        unit.add(4);
        check(unit.addedKongCandidates().contains(4), "有碰 + 第 4 张 -> 是补杠候选");
        unit.declineAddedKong(4);
        check(!unit.addedKongCandidates().contains(4), "放弃后不再出现在候选里");
        check(!unit.copy().addedKongCandidates().contains(4), "copy 要保留放弃标记");

        // ---- 对局层：碰 -> 下一圈摸到第 4 张 -> 打别的牌 -> 再下一圈不能再补 ----
        final int five = Tile.of(0, 4);   // 5万
        int[] east = concat(
                new int[]{five, five},
                new int[]{Tile.of(0, 0), Tile.of(0, 1), Tile.of(0, 3), Tile.of(0, 5),
                        Tile.of(0, 7), Tile.of(1, 0), Tile.of(1, 2), Tile.of(1, 4),
                        Tile.of(1, 6), Tile.of(1, 8), Tile.of(2, 0), Tile.of(2, 2)});
        int[] south = concat(
                new int[]{five},
                new int[]{Tile.of(2, 1), Tile.of(2, 3), Tile.of(2, 5), Tile.of(2, 7),
                        Tile.of(1, 1), Tile.of(1, 3), Tile.of(1, 5), Tile.of(1, 7),
                        Tile.of(0, 1), Tile.of(0, 3), Tile.of(0, 5), Tile.of(0, 7)});
        int[] west = {
                Tile.of(3, 0), Tile.of(3, 1), Tile.of(3, 2), Tile.of(3, 3),
                Tile.of(4, 0), Tile.of(4, 1), Tile.of(4, 2),
                Tile.of(2, 4), Tile.of(2, 6), Tile.of(2, 8),
                Tile.of(0, 2), Tile.of(0, 6), Tile.of(0, 8)};
        int[] north = {
                Tile.of(3, 0), Tile.of(3, 1), Tile.of(3, 2), Tile.of(3, 3),
                Tile.of(4, 0), Tile.of(4, 1), Tile.of(4, 2),
                Tile.of(2, 4), Tile.of(2, 6), Tile.of(2, 8),
                Tile.of(0, 2), Tile.of(0, 6), Tile.of(0, 8)};

        // 摸牌顺序（发完 53 张之后按序摸）：南首摸、南/西/北各一张，然后东摸到第 4 张 5万
        int[] drawKind = {
                Tile.of(2, 8), Tile.of(1, 8), Tile.of(2, 0), Tile.of(2, 2), five,
                Tile.of(0, 1), Tile.of(0, 3), Tile.of(0, 5), Tile.of(0, 7)};

        GameState g = new GameState(Seat.EAST,
                wallWithDraws(new int[][]{east, south, west, north}, drawKind), false);
        g.start();

        // 庄家先打 1条，没人要
        g.act(Seat.EAST, ActionType.DISCARD, Tile.of(2, 0));
        passAll(g);
        check(g.phase() == Phase.SELF_ACTION && g.actor() == Seat.SOUTH, "轮到南家摸牌");

        // 南家摸一张后打出 5万
        g.act(Seat.SOUTH, ActionType.DISCARD, five);
        while (g.phase() == Phase.RESPONSE && g.actor() != Seat.EAST) {
            g.pass(g.actor());
        }
        check(g.phase() == Phase.RESPONSE && g.actor() == Seat.EAST, "轮到东家响应 5万");
        check(hasOption(g, ActionType.PONG), "东家能碰 5万");
        g.act(Seat.EAST, ActionType.PONG, five);
        check(g.hand(Seat.EAST).hasPong(five), "碰成功");

        // 碰完必须打牌；这一步本来就没给补杠选项，不该被记成"放弃"
        g.act(Seat.EAST, ActionType.DISCARD, Tile.of(0, 0));
        passAll(g);

        discardTurn(g, Seat.SOUTH);
        discardTurn(g, Seat.WEST);
        discardTurn(g, Seat.NORTH);
        check(g.phase() == Phase.SELF_ACTION && g.actor() == Seat.EAST, "又一次轮到东家");
        check(hasOption(g, ActionType.KONG_ADDED), "摸到第 4 张 -> 提供补杠");

        // 不打补杠、改打 2万 = 永久放弃
        g.act(Seat.EAST, ActionType.DISCARD, Tile.of(0, 1));
        passAll(g);

        discardTurn(g, Seat.SOUTH);
        discardTurn(g, Seat.WEST);
        discardTurn(g, Seat.NORTH);
        check(g.phase() == Phase.SELF_ACTION && g.actor() == Seat.EAST, "再轮到东家");
        check(!hasOption(g, ActionType.KONG_ADDED), "放弃后不再提供补杠");
        check(!g.hand(Seat.EAST).addedKongCandidates().contains(five), "补杠候选里不再有 5万");
        eq(1, g.hand(Seat.EAST).count(five), "第 4 张 5万还握在手里（只是不能再补）");
    }

    // ==================================================================
    // 30. 计分模式的杠分（规则 42 修订 / Q24，2026-12-08）
    // ==================================================================

    /**
     * 计分模式（人机桌）杠也计分：明杠 / 补杠 +4，暗杠 +12。
     *
     * <p>金额与真钱杠款同额，但时点不同：计分模式没有账本，杠成立时**立即**入分；
     * 真钱模式仍然只记进账本、和牌时兑现、流局作废。两组断言必须同时绿，
     * 否则说明 {@code moneyMode} 的分支被写串了。</p>
     */
    private static void testKongScore() {
        System.out.println("[30] 计分模式：杠也计分（明/补 +4，暗杠 +12）");

        // ---- 暗杠：东家 4 张 1万，起手就能杠 ----
        int[] eastDark = {
                Tile.of(0, 0), Tile.of(0, 0), Tile.of(0, 0), Tile.of(0, 0),
                Tile.of(0, 1), Tile.of(0, 2), Tile.of(0, 3), Tile.of(0, 4),
                Tile.of(0, 5), Tile.of(0, 6), Tile.of(0, 7), Tile.of(0, 8),
                Tile.of(1, 0), Tile.of(1, 1)
        };
        int[] southDark = {
                Tile.of(1, 2), Tile.of(1, 3), Tile.of(1, 4), Tile.of(1, 5),
                Tile.of(1, 6), Tile.of(1, 7), Tile.of(1, 8),
                Tile.of(2, 0), Tile.of(2, 1), Tile.of(2, 2),
                Tile.of(2, 3), Tile.of(2, 4), Tile.of(2, 5)
        };
        int[] westDark = {
                Tile.of(2, 6), Tile.of(2, 7), Tile.of(2, 8),
                Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0),
                Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1),
                Tile.of(3, 2), Tile.of(3, 2)
        };
        int[] northDark = {
                Tile.of(3, 3), Tile.of(3, 3), Tile.of(3, 3), Tile.of(3, 3),
                Tile.of(4, 0), Tile.of(4, 0), Tile.of(4, 0), Tile.of(4, 0),
                Tile.of(4, 1), Tile.of(4, 1), Tile.of(4, 1), Tile.of(4, 1),
                Tile.of(4, 2)
        };

        GameState g = new GameState(Seat.EAST,
                wallFor(eastDark, southDark, westDark, northDark), false);
        g.start();
        g.act(Seat.EAST, ActionType.KONG_CONCEALED, Tile.of(0, 0));
        eq(12, g.score(Seat.EAST), "计分模式暗杠立刻 +12");
        eq(0, g.score(Seat.SOUTH), "暗杠不给别人加分");
        check(g.hand(Seat.EAST).melds().size() == 1
                        && g.hand(Seat.EAST).melds().get(0).type() == Meld.Type.KONG_CONCEALED,
                "暗杠副露成立");

        // ---- 明杠：东家打出 1万，南家手里 3 张 -> 南家明杠 ----
        int[] eastLight = {
                Tile.of(0, 0),
                Tile.of(0, 1), Tile.of(0, 2), Tile.of(0, 3), Tile.of(0, 4),
                Tile.of(0, 5), Tile.of(0, 6), Tile.of(0, 7), Tile.of(0, 8),
                Tile.of(1, 0), Tile.of(1, 1), Tile.of(1, 2), Tile.of(1, 3), Tile.of(1, 4)
        };
        int[] southLight = {
                Tile.of(0, 0), Tile.of(0, 0), Tile.of(0, 0),
                Tile.of(1, 5), Tile.of(1, 6), Tile.of(1, 7), Tile.of(1, 8),
                Tile.of(2, 0), Tile.of(2, 1), Tile.of(2, 2),
                Tile.of(2, 3), Tile.of(2, 4), Tile.of(2, 5)
        };
        int[] westLight = {
                Tile.of(2, 6), Tile.of(2, 7), Tile.of(2, 8),
                Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0), Tile.of(3, 0),
                Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1), Tile.of(3, 1),
                Tile.of(3, 2), Tile.of(3, 2)
        };

        GameState g2 = new GameState(Seat.EAST,
                wallFor(eastLight, southLight, westLight, northDark), false);
        g2.start();
        g2.act(Seat.EAST, ActionType.DISCARD, Tile.of(0, 0));
        check(g2.phase() == Phase.RESPONSE, "打出 1万 进入响应窗口");
        g2.act(Seat.SOUTH, ActionType.KONG_EXPOSED, Tile.of(0, 0));
        eq(4, g2.score(Seat.SOUTH), "计分模式明杠立刻 +4");
        eq(0, g2.score(Seat.EAST), "放杠的人不加分");

        // ---- 真钱模式：同一次暗杠只记账本、不动分数 ----
        GameState money = new GameState(Seat.EAST,
                wallFor(eastDark, southDark, westDark, northDark), true);
        for (Seat s : Seat.values()) {
            money.setBalance(s, 100);
            money.seatIn(s, 4);
        }
        money.start();
        money.act(Seat.EAST, ActionType.KONG_CONCEALED, Tile.of(0, 0));
        eq(0, money.score(Seat.EAST), "真钱模式暗杠不计分");
        eq(3, money.ledger().pendingEntries().size(), "真钱模式暗杠记 3 笔杠款");
    }

    /** 所有人都「过」，直到退出响应窗口。 */
    private static void passAll(GameState g) {
        while (g.phase() == Phase.RESPONSE) {
            g.pass(g.actor());
        }
    }

    /** 轮到 seat 时打一张最靠前的牌，然后把响应窗口全过掉。 */
    private static void discardTurn(GameState g, Seat seat) {
        if (g.phase() != Phase.SELF_ACTION || g.actor() != seat) {
            throw new IllegalStateException("不是 " + seat + " 的自回合：" + g);
        }
        g.act(seat, ActionType.DISCARD, firstKind(g.hand(seat)));
        passAll(g);
    }

    private static boolean hasOption(GameState g, ActionType type) {
        for (Option o : g.options()) {
            if (o.type == type) {
                return true;
            }
        }
        return false;
    }

    // ==================================================================
    // 22. 动作记录与重放（A1）
    // ==================================================================

    /**
     * 同一 seed + 同一串动作 = 同一局。
     *
     * <p>这条是"回放 / 断线重连"的地基：它一旦绿，就说明状态机里没有藏在随机数或
     * 系统时间里的状态 —— 重放出错只可能是动作记录本身错了。</p>
     */
    private static void testActionReplay() {
        System.out.println("[22] 动作记录与重放");
        int hands = 60;
        int mismatches = 0;
        long totalActions = 0;
        int maxActions = 0;

        for (int i = 0; i < hands; i++) {
            Seat dealer = Seat.of(i % 4);
            long seed = 730001L + i * 7919L;

            GameState live = new GameState(dealer, seed, (i % 3) == 0);
            if (live.ledger() != null) {
                for (Seat s : Seat.values()) {
                    live.setBalance(s, 20 + i);
                    live.seatIn(s, 4);
                }
            }
            live.start();
            playOutRandomly(live, new Random(seed));
            List<Action> recorded = new ArrayList<>(live.actions());

            GameState replay = new GameState(dealer, seed, live.ledger() != null);
            if (replay.ledger() != null) {
                for (Seat s : Seat.values()) {
                    replay.setBalance(s, 20 + i);
                    replay.seatIn(s, 4);
                }
            }
            replay.start();
            for (Action a : recorded) {
                replay.act(a.seat, a.type, a.kind);
            }

            String diff = diffState(live, replay);
            if (diff == null && !replay.actions().equals(recorded)) {
                diff = "重放出来的动作序列不一致";
            }
            if (diff != null) {
                mismatches++;
                System.out.println("  [X] 种子 " + seed + " 重放不一致：" + diff);
            }
            totalActions += recorded.size();
            maxActions = Math.max(maxActions, recorded.size());
        }

        check(mismatches == 0, "重放后终局逐项一致（" + hands + " 局，" + mismatches + " 处不一致）");
        check(totalActions > hands * 30L, "动作记录非空转（平均每局 " + (totalActions / hands) + " 步）");
        System.out.println("    " + hands + " 局重放全过，平均 " + (totalActions / hands)
                + " 步/局，最长 " + maxActions + " 步");

        // 没有 seed 的牌局不能假装能重放
        GameState noSeed = new GameState(Seat.EAST, Wall.seeded(1L), false);
        check(!noSeed.hasSeed(), "定制牌墙的牌局没有 seed（不能重放）");
        check(noSeed.actions().isEmpty(), "开局前动作序列为空");
    }

    /** 两局逐项比对；相等返回 null，否则返回第一处差异。 */
    private static String diffState(GameState a, GameState b) {
        if (a.endReason() != b.endReason()) {
            return "结束原因 " + a.endReason() + " vs " + b.endReason();
        }
        if (a.winner() != b.winner()) {
            return "赢家 " + a.winner() + " vs " + b.winner();
        }
        if (a.winTile() != b.winTile()) {
            return "和牌张 " + a.winTile() + " vs " + b.winTile();
        }
        if (a.winFrom() != b.winFrom()) {
            return "点炮者 " + a.winFrom() + " vs " + b.winFrom();
        }
        if (a.winResult() != null && b.winResult() != null
                && a.winResult().multiplier != b.winResult().multiplier) {
            return "倍数 " + a.winResult().multiplier + " vs " + b.winResult().multiplier;
        }
        if ((a.winResult() == null) != (b.winResult() == null)) {
            return "和牌结果有无不一致";
        }
        if (a.wall().remaining() != b.wall().remaining()) {
            return "牌墙 " + a.wall().remaining() + " vs " + b.wall().remaining();
        }
        if (a.ledger() != null && b.ledger() != null) {
            for (Seat s : Seat.values()) {
                if (a.ledger().balance(s) != b.ledger().balance(s)) {
                    return s + " 余额 " + a.ledger().balance(s) + " vs " + b.ledger().balance(s);
                }
            }
        }
        for (Seat s : Seat.values()) {
            if (a.hand(s).concealedTiles() != b.hand(s).concealedTiles()) {
                return s + " 暗牌张数 " + a.hand(s).concealedTiles() + " vs " + b.hand(s).concealedTiles();
            }
            for (int k = 0; k < Tile.KIND_COUNT; k++) {
                if (a.hand(s).count(k) != b.hand(s).count(k)) {
                    return s + " " + Tile.name(k) + " 张数 " + a.hand(s).count(k) + " vs " + b.hand(s).count(k);
                }
            }
            if (!a.hand(s).melds().toString().equals(b.hand(s).melds().toString())) {
                return s + " 副露 " + a.hand(s).melds() + " vs " + b.hand(s).melds();
            }
            if (!a.river(s).equals(b.river(s))) {
                return s + " 牌河";
            }
            if (a.score(s) != b.score(s)) {
                return s + " 得分 " + a.score(s) + " vs " + b.score(s);
            }
            if (!a.hand(s).addedKongCandidates().equals(b.hand(s).addedKongCandidates())) {
                return s + " 补杠候选";
            }
        }
        return null;
    }

    /**
     * 随机把一局打完 —— 只负责产生动作，不做断言。
     * 策略和 [17] 的随机对局一致：能胡就胡、有杠随机杠、否则挑"最孤"的牌打。
     */
    private static void playOutRandomly(GameState g, Random rnd) {
        int guard = 0;
        while (g.phase() != Phase.ENDED) {
            Seat actor = g.actor();
            List<Option> opts = g.options();
            Option chosen = null;
            for (Option o : opts) {
                if (o.type == ActionType.WIN) {
                    chosen = o;
                    break;
                }
            }
            if (chosen == null && g.phase() == Phase.SELF_ACTION) {
                List<Option> kongs = new ArrayList<>();
                for (Option o : opts) {
                    if (o.type == ActionType.KONG_CONCEALED || o.type == ActionType.KONG_ADDED) {
                        kongs.add(o);
                    }
                }
                if (!kongs.isEmpty() && rnd.nextBoolean()) {
                    chosen = kongs.get(rnd.nextInt(kongs.size()));
                } else {
                    chosen = new Option(ActionType.DISCARD, heuristicDiscard(g.hand(actor), rnd));
                }
            }
            if (chosen == null) {
                List<Option> acts = new ArrayList<>();
                for (Option o : opts) {
                    if (o.type != ActionType.PASS) {
                        acts.add(o);
                    }
                }
                if (!acts.isEmpty() && rnd.nextInt(100) < 70) {
                    chosen = acts.get(rnd.nextInt(acts.size()));
                } else {
                    chosen = new Option(ActionType.PASS, -1);
                }
            }
            if (chosen == null) {
                throw new IllegalStateException("没有可选动作：" + g);
            }
            g.act(actor, chosen.type, chosen.kind);
            if (++guard > 4000) {
                throw new IllegalStateException("对局未在 4000 步内结束：" + g);
            }
        }
    }

    // ==================================================================
    // 23. 事件流（A2）
    // ==================================================================

    /**
     * 事件流必须"说得出刚才发生了什么"：摸牌 / 杠补牌 / 打牌 / 副露 / 过 / 结束，
     * 而且数量能对上牌墙和牌河。这条绿了，动画和回放就不用再靠 diff 猜。
     */
    private static void testEventStream() {
        System.out.println("[23] 事件流：摸 / 杠摸 / 打 / 副露 / 过 / 结束");

        List<GameEvent> events = new ArrayList<>();
        Seat dealer = Seat.EAST;
        long seed = 880001L;
        GameState g = new GameState(dealer, seed, false);
        g.setListener(events::add);
        g.start();
        playOutRandomly(g, new Random(seed));

        check(!events.isEmpty() && events.get(0).type == GameEvent.Type.HAND_START, "第一条是 HAND_START");
        if (!events.isEmpty()) {
            check(events.get(0).seat == dealer, "HAND_START 带庄家");
            check(events.get(0).wall == 83, "HAND_START 时牌墙剩 83（136 − 53）");
        }

        int draws = 0;
        int kongDraws = 0;
        int discards = 0;
        int kongs = 0;
        int fromRiver = 0;
        int lastWall = Integer.MAX_VALUE;
        boolean monotonic = true;
        for (GameEvent e : events) {
            if (e.type == GameEvent.Type.DRAW) {
                draws++;
            } else if (e.type == GameEvent.Type.DRAW_KONG) {
                kongDraws++;
            } else if (e.type == GameEvent.Type.DISCARD) {
                discards++;
            } else if (e.isMeld() && e.type != GameEvent.Type.PONG) {
                kongs++;
            }
            // 碰 / 明杠会把打出来的那张从牌河里拿走，所以牌河长度 = 出牌数 − 这两种副露数
            if (e.type == GameEvent.Type.PONG || e.type == GameEvent.Type.KONG_EXPOSED) {
                fromRiver++;
            }
            if (e.wall > lastWall) {
                monotonic = false;
            }
            lastWall = e.wall;
        }

        int drawn = Tile.TOTAL - 53 - g.wall().remaining();
        eq(drawn, draws + kongDraws, "摸牌事件数 = 实际从牌墙拿走的张数");
        eq(discards, totalRiver(g) + fromRiver, "DISCARD 事件数 = 牌河总长 + 被碰/明杠拿走的张数");
        eq(kongs, countKongMelds(g), "杠事件数 = 实际杠数");
        check(monotonic, "事件里的牌墙张数单调不增");
        check(draws > 0, "至少有一次正常摸牌");

        GameEvent last = events.get(events.size() - 1);
        boolean endedRight = (g.endReason() == EndReason.WIN && last.type == GameEvent.Type.WIN)
                || (g.endReason() == EndReason.DRAW && last.type == GameEvent.Type.DRAW_GAME);
        check(endedRight, "最后一条事件与结束原因一致（" + g.endReason() + " / " + last.type + "）");
        if (g.endReason() == EndReason.WIN) {
            eq(g.winTile(), last.kind, "WIN 事件带和牌张");
            check((g.winFrom() == null) == (last.from == null), "WIN 事件的来源座位与 winFrom 一致");
        }

        // 监听器抛异常不能带走一局牌 —— 以后网络 / 动画就挂在这条线上
        GameState boom = new GameState(Seat.EAST, 12345L, false);
        boom.setListener(e -> {
            throw new RuntimeException("boom");
        });
        boom.start();
        playOutRandomly(boom, new Random(7));
        check(boom.checkFailure() != null, "监听器异常被记进 checkFailure");
        check(boom.phase() == Phase.ENDED, "监听器抛异常时牌局照常打完");
    }

    private static int totalRiver(GameState g) {
        int n = 0;
        for (Seat s : Seat.values()) {
            n += g.river(s).size();
        }
        return n;
    }

    private static int countKongMelds(GameState g) {
        int n = 0;
        for (Seat s : Seat.values()) {
            n += g.hand(s).kongCount();
        }
        return n;
    }

    // ==================================================================
    // 24. 动作校验：畸形动作不能改坏牌局（P0-A）
    // ==================================================================

    /**
     * 背景：{@code ServerboundAction} 把客户端给的 {@code (type, kind)} 直接交给
     * {@link GameState#act}，而 act 只校验"轮到谁"，不校验这个动作在不在 {@code options()} 里。
     *
     * <p>于是暗杠 / 补杠的"先删牌、后抛异常"会把一手牌删残，下一拍 {@code debugCheck()} 发现
     * 总数不是 136 → 本局作废。**一条畸形包 = 一个"弃局"按钮**（规则 §12 风险 1 的即时版），
     * 而且还能绕过规则 14 的"放弃补杠"照样收杠款。</p>
     *
     * <p>这里钉住的是：<b>非法动作要被拒在"改状态之前"，并且用 IllegalArgumentException。</b></p>
     */
    private static void testActionValidation() {
        System.out.println("[24] 动作校验：畸形动作不能改坏牌局（P0-A）");

        final int five = Tile.of(0, 4);                 // 5万
        final int[] tail11 = {0, 1, 2, 9, 10, 11, 18, 19, 20, 27, 28};
        final int[] oneFive = concat(new int[]{five}, new int[]{
                0, 1, 2, 9, 10, 11, 18, 19, 20, 27, 28, 29, 30});

        // ---- 24.a 手里只有 3 张就暗杠：现在会先删掉 3 张再抛 ----
        GameState a = gameWithEastHand(concat(new int[]{five, five, five}, tail11));
        a.start();
        expectThrow(IllegalArgumentException.class,
                () -> a.act(Seat.EAST, ActionType.KONG_CONCEALED, five),
                "24.a 3 张就暗杠 -> IllegalArgumentException");
        eq(3, a.hand(Seat.EAST).count(five), "24.a 被拒后 5万 还是 3 张");
        eq(14, a.hand(Seat.EAST).concealedTiles(), "24.a 被拒后手牌仍是 14 张");
        expectNoThrow(a::debugCheck, "24.a 被拒后不变量仍然成立（总数 136）");
        check(a.phase() == Phase.SELF_ACTION && a.actor() == Seat.EAST, "24.a 被拒后还轮着东家");
        eq(0, a.actions().size(), "24.a 被拒的动作不记进 actions");

        // ---- 24.b 手里 1 张、没碰过，却补杠：现在会先删 1 张再抛 ----
        GameState b = gameWithEastHand(oneFive);
        b.start();
        expectThrow(IllegalArgumentException.class,
                () -> b.act(Seat.EAST, ActionType.KONG_ADDED, five),
                "24.b 没碰过就补杠 -> IllegalArgumentException");
        eq(1, b.hand(Seat.EAST).count(five), "24.b 被拒后 5万 还是 1 张");
        eq(14, b.hand(Seat.EAST).concealedTiles(), "24.b 被拒后手牌仍是 14 张");
        expectNoThrow(b::debugCheck, "24.b 被拒后不变量仍然成立");

        // ---- 24.c 牌面越界：现在直接 AIOOBE（未捕获） ----
        GameState c = gameWithEastHand(oneFive);
        c.start();
        expectThrow(IllegalArgumentException.class,
                () -> c.act(Seat.EAST, ActionType.DISCARD, -1),
                "24.c 出牌 kind = -1 -> IllegalArgumentException");
        expectThrow(IllegalArgumentException.class,
                () -> c.act(Seat.EAST, ActionType.DISCARD, 999),
                "24.c 出牌 kind = 999 -> IllegalArgumentException");
        eq(14, c.hand(Seat.EAST).concealedTiles(), "24.c 越界出牌后手牌不变");

        // ---- 24.d 已经放弃补杠（规则 14），直接发包还能补 + 收杠款 ----
        GameState d = gameWithEastHand(oneFive);
        d.start();
        Hand dh = d.hand(Seat.EAST);
        dh.addMeld(Meld.pong(five, Seat.SOUTH));         // 伪造"已经碰过"
        dh.declineAddedKong(five);                        // 规则 14：永久放弃
        int before = dh.concealedTiles();
        expectThrow(IllegalArgumentException.class,
                () -> d.act(Seat.EAST, ActionType.KONG_ADDED, five),
                "24.d 放弃过补杠再补 -> IllegalArgumentException");
        eq(before, dh.concealedTiles(), "24.d 被拒后手牌没少");
        check(dh.melds().size() == 1 && dh.melds().get(0).type() == Meld.Type.PONG,
                "24.d 碰没被升级成杠（杠款也不会发生）");

        // ---- 24.e 合法动作不能误伤 ----
        GameState e = gameWithEastHand(oneFive);
        e.start();
        e.act(Seat.EAST, ActionType.DISCARD, Tile.of(2, 0));
        eq(13, e.hand(Seat.EAST).concealedTiles(), "24.e 合法出牌照旧生效");
        eq(1, e.actions().size(), "24.e 合法动作记进 actions");

        // ---- 24.g 状态包只给行动者发选项（P0-C） ----
        GameState gv = gameWithEastHand(oneFive);
        gv.start();
        check(SeatView.optionsFor(Seat.EAST.index(), gv).size() > 0, "24.g 行动者拿得到选项");
        check(SeatView.optionsFor(Seat.SOUTH.index(), gv).isEmpty(), "24.g 非行动者拿不到选项");
        check(SeatView.optionsFor(Seat.WEST.index(), gv).isEmpty(), "24.g 非行动者拿不到选项（西）");
        check(SeatView.optionsFor(-1, gv).isEmpty(), "24.g 旁观者拿不到选项");
        check(SeatView.optionsFor(Seat.EAST.index(), null).isEmpty(), "24.g 没有牌局时为空");

        // ---- 24.f 真出了坏状态，debugCheck 仍然兜得住（这条是护栏，改前改后都该绿） ----
        GameState f = gameWithEastHand(concat(new int[]{five, five, five}, tail11));
        f.start();
        f.setFailFast(false);
        Hand fh = f.hand(Seat.EAST);
        fh.remove(five);
        fh.remove(five);
        fh.remove(five);                                  // 手工制造"旧 bug 的后果"
        f.act(Seat.EAST, ActionType.DISCARD, Tile.of(0, 0));
        check(f.endReason() == EndReason.ABORTED, "24.f 坏状态 -> 本局作废，不是裸奔");
        check(f.checkFailure() != null, "24.f 作废原因记进了 checkFailure");
    }

    // ==================================================================
    // 25. 开牌门：每一局开局都要压住人类动作（P0-D）
    // ==================================================================

    /**
     * 背景：发牌门以前是 {@code ServerTables} 里的一行 {@code PRESENT_UNTIL.put(...)}，
     * 只挂在三条开局路径中的一条（筹备期）上。于是第 2 局、以及 {@code /mahjong start}
     * 都没有门：HUD 立刻显示"轮到你"，输入层立刻弹出，15 秒计时从发牌开始算。
     *
     * <p>这条钉住的是"门"本身：没开局不许说是发牌中；每次开局都重新压满；
     * 压完立刻放行；<b>连续两局各压一次</b>（旧实现第二局会漏）。</p>
     */
    private static void testDealGate() {
        System.out.println("[25] 开牌门：每一局开局都压住人类动作（P0-D）");

        DealGate gate = new DealGate(126);
        check(!gate.presenting(0), "25.a 还没开局 -> 不算发牌中");
        eq(0, gate.remaining(0), "25.a 没开局时不用等");

        gate.onHandStart(1000);
        check(gate.presenting(1000), "25.b 开局那一刻就在发牌");
        check(gate.presenting(1125), "25.b 差 1 tick 还在发牌");
        check(!gate.presenting(1126), "25.b 满了 126 tick 就放行");
        eq(0, gate.remaining(1126), "25.b 放行后不用等");

        // 第二局：这是旧实现漏掉的那条
        gate.onHandStart(2000);
        check(gate.presenting(2001), "25.c 第 2 局开局同样压住");
        check(!gate.presenting(2126), "25.c 第 2 局也会放行");

        // 计时从门外开始：门外 + 15 秒才是出牌超时（这里只验"门外还在压"）
        gate.onHandStart(3000);
        eq(126, gate.remaining(3000), "25.d 一整段都在等");
        eq(1, gate.remaining(3125), "25.d 剩 1 tick");
        eq(0, gate.remaining(3126), "25.d 到点");

        // pause = 0 等于关掉这个特性
        DealGate off = new DealGate(0);
        off.onHandStart(500);
        check(!off.presenting(500), "25.e pause=0 -> 不压");

        // 散桌 -> 门复位
        gate.reset();
        check(!gate.presenting(3000), "25.f 复位后不再发牌");
        check(!gate.isArmed(), "25.f 复位后没有开过局");
    }

    /**
     * [26] 死听（S7）：向听数只看自己手里那 13 张，看不到"等的牌已经全亮了"。
     *
     * <p>一手 {@code 123p 456p 789p 11s 23m} 等 1m / 4m，表面是两面听；
     * 但 1m 和 4m 各 4 张全在别人牌河里时，它其实一张也等不到 —— 这就是死听。
     * AI 的打牌排序用 {@code MahjongAI.effectiveShanten} 把这种牌按一向听算。</p>
     */
    private static void testDeadWait() {
        System.out.println("[26] 死听：进张还剩不剩（S7）");

        Hand hand = H("123p456p789p11s23m");
        eq(13, hand.concealedTiles(), "26.a 夹具是 13 张");
        eq(0, Shanten.of(hand), "26.a 向听数是 0（它以为自己听牌了）");
        BitSet waits = WinChecker.waitingTiles(hand);
        check(waits.get(Tile.of(0, 0)), "26.b 的进张包含 1m");
        check(waits.get(Tile.of(0, 3)), "26.b 的进张包含 4m");
        check(!waits.get(Tile.of(0, 1)), "26.b 2m 不是进张");

        int[] visible = new int[Tile.KIND_COUNT];
        visible[Tile.of(0, 0)] = 4;
        visible[Tile.of(0, 3)] = 4;
        check(!WinChecker.isTenpai(hand, visible), "26.c 两张进张各 4 张全亮 -> 死听");
        check(WinChecker.isTenpai(hand), "26.c 不看桌面时仍然算听牌（老口径）");
        eq(1, MahjongAI.effectiveShanten(hand, visible), "26.d 死听按一向听参与打牌排序");

        int[] onlyOne = new int[Tile.KIND_COUNT];
        onlyOne[Tile.of(0, 0)] = 4;
        check(WinChecker.isTenpai(hand, onlyOne), "26.e 只亮完 1m，4m 还活着 -> 真听牌");
        eq(0, MahjongAI.effectiveShanten(hand, onlyOne), "26.e 真听牌仍是 0 向听");

        int[] empty = new int[Tile.KIND_COUNT];
        eq(0, MahjongAI.effectiveShanten(hand, empty), "26.f 什么都没亮 -> 0 向听");
        eq(1, MahjongAI.effectiveShanten(H("123p456p789p11s2m5m9s9s"), empty),
                "26.g 一向听不受影响");
    }
}
