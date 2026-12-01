package mahjong.test;

import java.util.List;
import java.util.Random;

import mahjong.ai.AiView;
import mahjong.ai.Difficulty;
import mahjong.ai.MahjongAI;
import mahjong.core.Seat;
import mahjong.game.GameState.ActionType;
import mahjong.game.GameState.EndReason;
import mahjong.game.GameState.Option;
import mahjong.game.Table;

/**
 * 多局层自检：模式判定、轮庄、补人机、离桌、确认、动态难度。
 */
public final class TableTest {

    private static int checks;
    private static int failed;
    private static final Random RND = new Random(424242L);

    private TableTest() {
    }

    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        testMoneyTable();
        testEmptySeatFillsBot();
        testAbortKeepsDealerAndMoney();
        testWinnerBecomesDealer();
        testMidHandLeave();
        testSitBackButStayScore();
        testConfirmTimeout();
        testBrokePlayerKicked();
        testTenHands();
        testTierEnabled();
        testNoHuman();
        testScoreTableKeepsBrokeHuman();
        testResetTable();
        testStepAndDice();
        testEndDemo();
        testTimeouts();
        testRebind();
        testAutoAct();
        testSitNeedsConfirm();
        testWaitingNeedsConfirm();
        testSnapshotRestore();
        testRestoreScoreTable();

        long ms = System.currentTimeMillis() - t0;
        System.out.println();
        System.out.println("多局层自检项：" + checks + "，失败：" + failed + "，耗时 " + ms + "ms");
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

    private static Table moneyTable(int wallet) {
        Table t = new Table(987654L);
        int id = 1;
        for (Seat s : Seat.values()) {
            t.sit(new Table.Player(id, "真人" + s.label(), true, wallet), s);
            id++;
        }
        return t;
    }

    /** 用高档 AI 代替真人出牌，保证对局能正常结束。 */
    private static void playOut(Table t) {
        int guard = 0;
        while (t.phase() == Table.Phase.RUNNING) {
            Seat actor = t.game().actor();
            if (actor == null) {
                break;
            }
            Table.Player p = t.player(actor);
            if (p != null && p.human) {
                MahjongAI helper = new MahjongAI(actor, Difficulty.HIGH,
                        new MahjongAI.Config(24, false), new Random(RND.nextLong()));
                Option o = helper.decide(AiView.of(t.game(), actor));
                t.act(actor, o.type, o.kind);
            } else {
                t.pump();
            }
            if (++guard > 5000) {
                throw new IllegalStateException("对局卡住");
            }
        }
    }

    private static void confirmAll(Table t) {
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            if (p != null && p.human) {
                t.confirm(p.id);
            }
        }
    }

    private static int totalWallet(Table t) {
        int sum = 0;
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            if (p != null) {
                sum += p.wallet;
            }
        }
        return sum;
    }

    private static int humanSeatId(Table t) {
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            if (p != null && p.human) {
                return p.id;
            }
        }
        throw new IllegalStateException("没有真人");
    }

    // ==================================================================
    // 1. 4 真人 = 真钱
    // ==================================================================

    private static void testMoneyTable() {
        System.out.println("[T1] 4 真人 -> 真钱模式");

        Table t = moneyTable(100);
        t.startHand();
        eq(Table.Mode.MONEY.ordinal(), t.mode().ordinal(), "4 真人应为真钱模式");
        check(t.isMoneyHand(), "本局应真的收钱");
        playOut(t);

        System.out.println("    " + t.lastLog() + "，余额合计 " + totalWallet(t));
        eq(400, totalWallet(t), "总额守恒（100 x 4）");
        for (Seat s : Seat.values()) {
            check(t.player(s).wallet >= 0, "余额不为负：" + s);
        }
    }

    // ==================================================================
    // 2. 空座补人机 -> 无货币
    // ==================================================================

    private static void testEmptySeatFillsBot() {
        System.out.println("[T2] 空座自动补人机");

        Table t = new Table(111L);
        t.sit(new Table.Player(1, "真人A", true, 100), Seat.EAST);
        t.startHand();

        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "有人机 -> 无货币模式");
        check(!t.isMoneyHand(), "无货币模式不建账本");
        check(t.player(Seat.SOUTH) != null && !t.player(Seat.SOUTH).human, "南家补了人机");
        eq(3, countBots(t), "补满 3 个人机");
        playOut(t);
        check(t.phase() == Table.Phase.SETTLING, "本局结束");
        check(t.player(Seat.EAST).score >= 0, "记分不为负");
    }

    private static int countBots(Table t) {
        int n = 0;
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            if (p != null && !p.human) {
                n++;
            }
        }
        return n;
    }

    // ==================================================================
    // 3. 中止：庄家不变、钱不动
    // ==================================================================

    private static void testAbortKeepsDealerAndMoney() {
        System.out.println("[T3] 局中离桌 = 本局作废");

        Table t = moneyTable(100);
        t.startHand();
        Seat dealer = t.dealer();
        int before = totalWallet(t);

        Seat lost = t.seatOf(humanSeatId(t));
        Table.Player leaving = t.player(lost);
        int leavingWallet = leaving.wallet;

        t.leave(leaving.id);
        eq(EndReason.ABORTED.ordinal(), t.game().endReason().ordinal(), "结束原因是中止");
        eq(dealer.ordinal(), t.dealer().ordinal(), "庄家不变（视同流局）");
        eq(before, totalWallet(t) + leavingWallet, "押注全额退回：桌上 3 人 + 离桌者的钱 = 原总额");
        eq(leavingWallet, leaving.wallet, "离桌者的余额也没被扣");
        check(t.isScoreLocked(), "有人机补位 -> 模式锁死为无货币");
    }

    // ==================================================================
    // 4. 赢家做庄
    // ==================================================================

    private static void testWinnerBecomesDealer() {
        System.out.println("[T4] 赢家做庄 / 流局连庄");

        Table t = moneyTable(100);
        int wins = 0;
        int draws = 0;
        for (int hand = 0; hand < 12 && t.phase() != Table.Phase.CLOSED; hand++) {
            Seat before = t.dealer();
            t.startHand();
            playOut(t);
            EndReason reason = t.game().endReason();
            if (reason == EndReason.WIN) {
                wins++;
                eq(t.game().winner().ordinal(), t.dealer().ordinal(), "赢家成为新庄家");
            } else {
                draws++;
                eq(before.ordinal(), t.dealer().ordinal(), "流局不换庄");
            }
            confirmAll(t);
            if (t.phase() == Table.Phase.CLOSED) {
                break;
            }
            // 有人破产导致踢人时停止
            if (t.humanCount() < 4) {
                break;
            }
        }
        System.out.println("    12 局内：和牌 " + wins + "，流局 " + draws);
        check(wins + draws > 0, "至少打了一局");
    }

    // ==================================================================
    // 5. 局中离桌 -> 下一局补人机
    // ==================================================================

    private static void testMidHandLeave() {
        System.out.println("[T5] 局中离桌 -> 下一局补人机");

        Table t = moneyTable(100);
        t.startHand();
        int leaving = humanSeatId(t);
        Seat seat = t.seatOf(leaving);
        t.leave(leaving);

        check(t.player(seat) == null, "座位上没人了");
        check(t.phase() == Table.Phase.SETTLING, "本局结束进入确认阶段");

        confirmAll(t);
        t.startHand();
        Table.Player filled = t.player(seat);
        check(filled != null && !filled.human, "空座补上了人机");
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "模式降级为无货币");
        eq(3, t.humanCount(), "剩 3 个真人");
    }

    // ==================================================================
    // 6. 坐回但不回真钱（Q18=B）
    // ==================================================================

    private static void testSitBackButStayScore() {
        System.out.println("[T6] 坐回不恢复真钱模式");

        Table t = new Table(555L);
        int id = 1;
        for (Seat s : Seat.values()) {
            t.sit(new Table.Player(id++, "真人" + s.label(), true, 100), s);
        }
        t.startHand();
        Seat target = Seat.SOUTH;
        Table.Player leaving = t.player(target);
        t.leave(leaving.id);
        confirmAll(t);
        t.startHand();
        playOut(t);
        confirmAll(t);

        // 局间坐回自己原来的座位
        t.sit(new Table.Player(leaving.id, leaving.name, true, leaving.wallet), target);
        eq(target.ordinal(), t.seatOf(leaving.id).ordinal(), "坐回原座位");
        eq(4, t.humanCount(), "又满 4 真人");

        // 33d 的"坐回"也属于"新坐下"：规则 31 要求他自己确认一次（P0-B）
        check(!t.isConfirmed(target), "坐回后未确认");
        t.confirm(leaving.id);
        t.startHand();
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "仍然是无货币（单向锁定）");
        check(!t.isMoneyHand(), "不再收真钱");
    }

    // ==================================================================
    // 7. 确认与超时
    // ==================================================================

    private static void testConfirmTimeout() {
        System.out.println("[T7] 确认下一局与超时离桌");

        Table t = moneyTable(100);
        t.startHand();
        playOut(t);

        check(!t.allConfirmed(), "真人都还没确认");
        t.confirm(t.player(Seat.EAST).id);
        t.confirm(t.player(Seat.SOUTH).id);
        t.confirm(t.player(Seat.WEST).id);
        check(!t.allConfirmed(), "确认 3 个还不够");

        t.timeoutConfirm();
        check(t.allConfirmed(), "超时后未确认者离桌，剩下视为全部确认");
        eq(3, t.humanCount(), "少了 1 个真人");
        check(t.player(Seat.NORTH) == null || !t.player(Seat.NORTH).human,
                "未确认的北家已离桌");
        List<Table.Player> timedOut = t.takeKicked();
        check(timedOut.size() == 1 && timedOut.get(0).name.equals("真人北"),
                "确认超时名单带出北家（给驱动方退款）");
        check(t.takeKicked().isEmpty(), "被踢名单取一次就清空");

        t.startHand();
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "补人机后降级为无货币");
    }

    // ==================================================================
    // 8. 余额不足自动离座
    // ==================================================================

    private static void testBrokePlayerKicked() {
        System.out.println("[T8] 余额不足 4 自动离座");

        Table t = new Table(777L);
        int id = 1;
        for (Seat s : Seat.values()) {
            int money = (s == Seat.WEST) ? 3 : 100;
            t.sit(new Table.Player(id++, "真人" + s.label(), true, money), s);
        }
        t.startHand();
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "有人 <4 钻 -> 无货币启动");
        Table.Player west = t.player(Seat.WEST);
        check(west != null && !west.human, "西家已被踢下座位换人机");
        eq(3, t.humanCount(), "剩 3 个真人");
        List<Table.Player> broke = t.takeKicked();
        check(broke.size() == 1 && broke.get(0).wallet == 3,
                "36b 被踢名单带出 3 钻托管（给驱动方退款）");
    }

    // ==================================================================
    // 9. 连打十局
    // ==================================================================

    private static void testTenHands() {
        System.out.println("[T9] 连续 10 局");

        Table t = moneyTable(200);
        int total = totalWallet(t);
        int played = 0;
        for (int i = 0; i < 10; i++) {
            if (t.phase() == Table.Phase.CLOSED) {
                break;
            }
            t.startHand();
            playOut(t);
            played++;
            confirmAll(t);
            if (t.mode() == Table.Mode.MONEY) {
                eq(total, totalWallet(t), "第 " + played + " 局后总额守恒");
            } else {
                break;
            }
        }
        System.out.println("    打了 " + played + " 局，最终模式 " + t.mode()
                + "，余额合计 " + totalWallet(t));
        check(played >= 5, "至少打满 5 局");
        check(t.checkFailure() == null, "这些局里不变量从未被破坏（" + t.checkFailure() + "）");
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            if (p != null) {
                check(p.wallet >= 0, "余额不为负：" + s);
            }
        }
    }

    // ==================================================================
    // 10. 动态难度开关
    // ==================================================================

    private static void testTierEnabled() {
        System.out.println("[T10] 动态难度只在 1 真人 + 3 人机时启用");

        Table money = moneyTable(100);
        money.startHand();
        check(!money.tier().isEnabled(), "4 真人桌不启用动态难度");
        eq(Difficulty.HIGH.ordinal(), money.tier().current().ordinal(), "固定高档");

        Table solo = new Table(888L);
        solo.sit(new Table.Player(1, "真人A", true, 100), Seat.EAST);
        solo.startHand();
        check(solo.tier().isEnabled(), "1 真人 + 3 人机启用动态难度");

        // 打到真人连输 2 局为止
        int hands = 0;
        while (hands < 20 && solo.tier().lossStreak() < 2 && solo.phase() != Table.Phase.CLOSED) {
            if (solo.phase() == Table.Phase.SETTLING) {
                confirmAll(solo);
            }
            if (hands > 0) {
                solo.startHand();
            }
            playOut(solo);
            hands++;
        }
        System.out.println("    打 " + hands + " 局后：" + solo.tier());
        check(solo.tier().lossStreak() >= 2 || solo.tier().current() == Difficulty.LOW,
                "连输时应触发降档（当前 " + solo.tier() + "）");
    }

    // ==================================================================
    // 11. 没有真人不能开局
    // ==================================================================

    private static void testScoreTableKeepsBrokeHuman() {
        System.out.println("[T12] 只记分桌不踢穷真人 / 全踢光要关桌");

        // 1 个真人 + 3 人机 = 只记分桌，钱包 0 也该能坐（记分根本不用钱）
        Table t = new Table(4321L);
        t.sit(new Table.Player(1, "穷鬼", true, 0), Seat.EAST);
        t.startHand();
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "只有 1 个真人 -> 只记分");
        Table.Player p = t.player(Seat.EAST);
        check(p != null && p.human, "钱包 0 也留在座位上");
        eq(1, t.humanCount(), "真人还在，没被换成人机");

        // 4 个真人全部 <4：按 36b 全被踢 → 没有真人 → 必须明确关桌，而不是停在半死状态
        Table t2 = new Table(4322L);
        for (Seat s : Seat.values()) {
            t2.sit(new Table.Player(10 + s.index(), "穷" + s.label(), true, 3), s);
        }
        boolean threw = false;
        try {
            t2.startHand();
        } catch (IllegalStateException e) {
            threw = true;
        }
        check(threw, "全都不到 4 钻 -> 开局报错");
        check(t2.phase() == Table.Phase.CLOSED, "并且桌子已经关闭");
    }
    private static void testResetTable() {
        System.out.println("[T13] 散桌 / 重置：练手之后还能打真钱");

        // 一个人先开一桌练手 -> 必然补 3 个人机 -> 只记分 + 锁死
        Table t = new Table(555L);
        t.sit(new Table.Player(1, "我", true, 100), Seat.EAST);
        t.startHand();
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "一个人 + 3 人机 -> 只记分");
        check(t.isScoreLocked(), "锁死");

        // 局中不许散桌
        boolean threw = false;
        try {
            t.reset();
        } catch (IllegalStateException e) {
            threw = true;
        }
        check(threw, "牌局进行中不能散桌");

        // 打完这一局，三个朋友坐上来（顶掉人机）
        playOut(t);
        for (Seat s : new Seat[]{Seat.SOUTH, Seat.WEST, Seat.NORTH}) {
            t.sit(new Table.Player(10 + s.index(), "朋友" + s.label(), true, 100), s);
        }
        eq(4, t.humanCount(), "四个真人到齐");
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "没散桌之前仍然只记分");

        t.reset();
        eq(Table.Mode.MONEY.ordinal(), t.mode().ordinal(), "散桌之后恢复真钱模式");
        check(!t.isScoreLocked(), "解锁了");
        eq(Seat.EAST.index(), t.dealer().index(), "庄家回到东家（首局规矩）");

        confirmAll(t);
        t.startHand();
        check(t.isMoneyHand(), "下一局真的是真钱");
    }
    private static void testNoHuman() {
        System.out.println("[T11] 没有真人不能开局");

        Table t = new Table(1L);
        boolean threw = false;
        try {
            t.startHand();
        } catch (IllegalStateException e) {
            threw = true;
        }
        check(threw, "0 真人开局应报错（规则 34）");
    }

    // ==================================================================
    // 14. B1.1：一步一推 + 开牌骰子 + 两张桌子互不干扰
    // ==================================================================

    private static void testStepAndDice() {
        System.out.println("[T14] 步进驱动 + 开牌骰子（B1.1）");

        // 真人坐南家：庄家（东家）是人机，所以一开始就有自动动作可走
        Table t = new Table(1234L);
        t.sit(new Table.Player(1, "真人A", true, 100), Seat.SOUTH);
        t.startHand();
        eq(Seat.EAST.ordinal(), t.game().actor().ordinal(), "庄家（人机）先动");

        int v0 = t.version();
        check(t.step(), "还有自动动作可走");
        check(t.version() > v0, "step 只推进一步（版本号 +1）");
        check(t.game().actor() != null, "走完一步仍有人能动");

        // 一路推到真人，不该越过
        int guard = 0;
        while (t.phase() == Table.Phase.RUNNING && t.step() && guard++ < 200) {
            // 继续
        }
        if (t.phase() == Table.Phase.RUNNING) {
            check(t.player(t.game().actor()).human, "停下时轮到真人（" + t.game().actor() + "）");
        }

        // 骰子与开牌墩（§13.2）
        check(t.diceSum() >= 2 && t.diceSum() <= 12, "骰子和在 2–12（" + t.diceSum() + "）");
        check(t.wallStartStack() >= 0 && t.wallStartStack() < 17,
                "开牌墩在 0–16 墩内（" + t.wallStartStack() + "）");
        eq(Math.floorMod(t.dealer().index() - (t.diceSum() - 1), 4), t.wallStartSeat(),
                "开牌墩座位 = 庄家往上家方向数 p 家");

        // 两张桌子：推进 A 不能动到 B
        Table a = new Table(11L);
        Table b = new Table(22L);
        a.sit(new Table.Player(10, "A", true, 100), Seat.SOUTH);
        b.sit(new Table.Player(20, "B", true, 100), Seat.SOUTH);
        a.startHand();
        b.startHand();
        int bVersion = b.version();
        int bWall = b.game().wall().remaining();
        for (int i = 0; i < 5 && a.step(); i++) {
            // 只推 A
        }
        check(b.version() == bVersion, "推进 A 不改 B 的版本号");
        eq(bWall, b.game().wall().remaining(), "推进 A 不改 B 的牌墙");
        check(a.game() != b.game(), "两张桌子各有一局");
        check(a.handNumber() == 1 && b.handNumber() == 1, "两桌各算自己的局号");

        playOut(a);
        check(b.phase() == Table.Phase.RUNNING, "打完 A 之后 B 还在打");
    }

    // ==================================================================
    // 15. 演示局收掉（B1.4）
    // ==================================================================

    /**
     * 第一个真人坐下时，演示局必须能被干净地收掉：占位玩家没了、只记分锁解开、
     * 桌子回到"刚放下来"的状态 —— 否则朋友来了也没法从练手桌切回去。
     */
    private static void testEndDemo() {
        System.out.println("[T15] 演示局收掉：真人坐下后回到干净状态（B1.4）");

        Table t = new Table(31L);
        t.enableDemo();
        check(t.isDemoMode(), "演示模式开着");
        eq(1, t.humanCount(), "演示模式有一个占位玩家");

        t.startHand();
        check(t.phase() == Table.Phase.RUNNING, "演示局跑起来了");

        t.endDemo();
        check(!t.isDemoMode(), "演示模式关掉了");
        check(t.phase() == Table.Phase.WAITING, "回到等待开局（" + t.phase() + "）");
        check(!t.isScoreLocked(), "只记分锁解开了");
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            check(p == null || !p.human, s + " 上没有真人占位");
        }

        // 真人坐下之后能正常开局：1 真人 + 3 人机 = 只记分桌
        t.sit(new Table.Player(5, "真人", true, 100), Seat.SOUTH);
        t.startHand();
        eq(Table.Mode.SCORE.ordinal(), t.mode().ordinal(), "1 真人 + 3 人机 -> 只记分");
        eq(1, t.humanCount(), "真人还在座位上");
    }

    // ==================================================================
    // 16. B1.6：超时判决
    // ==================================================================

    /**
     * 逻辑层只回答"在等谁、等什么、判什么"，多久算超时由驱动方决定。
     * 这条守的是两个判决本身：响应超时 = 过（规则 19）、出牌超时 = 离桌（规则 19b → 33c）。
     */
    private static void testTimeouts() {
        System.out.println("[T16] 超时：等谁 / 判什么（B1.6）");

        Table t = moneyTable(100);
        t.startHand();
        eq(Table.Waiting.SELF_DISCARD.ordinal(), t.waitingFor().ordinal(), "开局就在等庄家出牌");
        eq(Seat.EAST.ordinal(), t.waitingSeat().ordinal(), "等的是东家");
        check(!t.timeoutResponse(), "没在响应窗口时，响应超时不该生效");

        check(t.timeoutDiscard(), "出牌超时生效");
        eq(EndReason.ABORTED.ordinal(), t.game().endReason().ordinal(), "本局作废（规则 33c）");
        check(t.isScoreLocked(), "有人机补位 -> 转只记分");
        eq(3, t.humanCount(), "东家被换成人机");
        check(!t.timeoutDiscard(), "局间没有'等真人出牌'");
        check(!t.timeoutResponse(), "局间没有响应窗口");

        // 人机回合不算"等真人"
        Table solo = new Table(77L);
        solo.sit(new Table.Player(9, "真人", true, 100), Seat.SOUTH);
        solo.startHand();
        eq(Table.Waiting.NONE.ordinal(), solo.waitingFor().ordinal(), "人机回合不算在等真人");
    }

    // ==================================================================
    // 17. B1.8：断线重连
    // ==================================================================

    /**
     * 重连后 {@code ServerPlayer.getId()} 会变，但坐的还是同一个座位。
     * 座位归属必须认 UUID，否则命令、离桌、退款全找不到人。
     */
    // ==================================================================
    // 18. 托管（开发自动播放 / 规则 19b 的另一种处理）
    // ==================================================================

    private static void testAutoAct() {
        System.out.println("[T18] 托管：AI 替真人走一步");

        Table t = moneyTable(100);
        t.startHand();
        Seat seat = t.game().actor();
        eq(Table.Waiting.SELF_DISCARD.ordinal(), t.waitingFor().ordinal(), "轮到一个真人出牌");

        int before = t.version();
        check(t.autoAct(seat), "托管替他走了一步");
        check(t.version() > before, "版本号 +1");
        check(t.autoAct(null) == false, "没有座位时不动");
    }
    private static void testRebind() {
        System.out.println("[T17] 重连：实体 id 变了，座位和钱都还在（B1.8）");

        java.util.UUID uuid = java.util.UUID.randomUUID();
        Table t = new Table(42L);
        t.sit(new Table.Player(1001, uuid, "真人A", true, 128), Seat.SOUTH);
        t.startHand();

        eq(Seat.SOUTH.ordinal(), t.seatOf(uuid).ordinal(), "按 UUID 找得到座位");
        eq(Seat.SOUTH.ordinal(), t.seatOf(1001).ordinal(), "按旧实体 id 也找得到");

        // 模拟重连：新实体 id
        t.rebind(uuid, 2002);
        check(t.seatOf(1001) == null, "旧 id 已失效");
        eq(Seat.SOUTH.ordinal(), t.seatOf(2002).ordinal(), "新 id 认到同一个座位");
        eq(128, t.player(Seat.SOUTH).wallet, "托管金额没丢");
        eq(1, t.humanCount(), "座位还是那个人");

        t.confirm(uuid);
        check(t.allConfirmed(), "按 UUID 确认下一局生效");

        java.util.UUID other = java.util.UUID.randomUUID();
        check(t.seatOf(other) == null, "别人的 UUID 认不到座位");
    }

    // ==================================================================
    // 19. 局间入座必须重新确认（规则 31 / 33d）
    // ==================================================================

    /**
     * 背景：{@code afterHand()} 把**人机座位**的 confirmed 置为 true；{@code leave()} 又会把
     * 空出来的座位置 true。局间坐进这两种座位的人如果继承了这个 true，
     * {@code allConfirmed()} 立刻成立 —— 下一局在他没点确认的情况下就开了。
     *
     * <p>规则 31 说"下一局需手动确认"，33d 说"局间坐回"，两者合起来的含义是：
     * <b>只要你是新坐下的，就得自己点一下确认。</b></p>
     */
    private static void testSitNeedsConfirm() {
        System.out.println("[T19] 局间入座必须重新确认（规则 31 / 33d）");

        java.util.UUID ua = java.util.UUID.randomUUID();
        java.util.UUID ub = java.util.UUID.randomUUID();
        java.util.UUID uc = java.util.UUID.randomUUID();
        java.util.UUID ud = java.util.UUID.randomUUID();      // 顶掉人机的
        java.util.UUID ue = java.util.UUID.randomUUID();      // 坐进空座的

        Table t = new Table(9090L);
        t.sit(new Table.Player(1, ua, "A", true, 100), Seat.EAST);
        t.sit(new Table.Player(2, ub, "B", true, 100), Seat.SOUTH);
        t.sit(new Table.Player(3, uc, "C", true, 100), Seat.WEST);
        t.startHand();                                        // 北家补人机
        playOut(t);
        check(t.phase() == Table.Phase.SETTLING, "一局打完进入局末（" + t.phase() + "）");
        check(!t.allConfirmed(), "刚打完时真人还没确认");

        t.leave(ua);                                          // 东家空出来
        // 其余两位先确认 —— 这样"能不能开局"就只取决于新坐下的那两位
        t.confirm(ub);
        t.confirm(uc);
        check(t.allConfirmed(), "只剩人机和空座时，allConfirmed 成立（局间状态的起点）");

        // ---- T19.a 坐进空座 ----
        t.sit(new Table.Player(4, ue, "E", true, 100), Seat.EAST);
        check(!t.isConfirmed(Seat.EAST), "T19.a 坐进空座 -> 未确认");

        // ---- T19.d 顶掉人机 ----
        t.sit(new Table.Player(5, ud, "D", true, 100), Seat.NORTH);
        check(!t.isConfirmed(Seat.NORTH), "T19.d 顶掉人机坐下 -> 未确认");

        // ---- T19.b 有人没确认 -> 不能开局（改前：新人继承 true，这里会直接开） ----
        boolean threw = false;
        try {
            t.startHand();
        } catch (IllegalStateException ex) {
            threw = true;
        }
        check(threw, "T19.b 有人没确认 -> startHand 拒绝（规则 31）");

        // ---- T19.c 全员确认后能开，而且新坐下的两个人真的在局里 ----
        t.confirm(ue);
        t.confirm(ud);
        check(t.allConfirmed(), "T19.c 四人都确认了");

        boolean started = false;
        try {
            t.startHand();
            started = true;
        } catch (IllegalStateException ex) {
            // 走到这里说明 T19.b 那一步已经错误地开过局了
        }
        check(started, "T19.c 全员确认后能开下一局");
        check(t.phase() == Table.Phase.RUNNING, "T19.c 牌局跑起来了");
        check(t.player(Seat.EAST) != null && ue.equals(t.player(Seat.EAST).uuid),
                "T19.c 坐进空座的那位在局里");
        check(t.player(Seat.NORTH) != null && ud.equals(t.player(Seat.NORTH).uuid),
                "T19.c 顶掉人机的那位在局里");
    }

    // ==================================================================
    // 20. 局末重坐：WAITING 阶段也要确认，且 33b 兜得住
    // ==================================================================

    /**
     * 实机场景（2026-12-01）：1 真人 + 3 人机，被出牌超时踢掉 → 桌子没人了 → 关闭；
     * 重新坐下 → 桌子回到 {@code WAITING}，但局号还是 1、本人未确认。
     * 这时 {@code startHand()} 会拒绝，而驱动层每 20 秒重试一次 —— **永远是 20 秒倒计时，
     * 永远开不了局**。表现就是"输入 /mahjong start 之后一直让我等 20 秒"。
     *
     * <p>这里钉两件事：① 未确认就不能开局；② {@link Table#timeoutConfirm()} 在 WAITING
     * 阶段同样有效（否则那 20 秒会无限重试）。</p>
     */
    private static void testWaitingNeedsConfirm() {
        System.out.println("[T20] 局末重坐：WAITING 阶段也要确认（33b 兜底）");

        java.util.UUID ua = java.util.UUID.randomUUID();
        Table t = new Table(777L);
        t.sit(new Table.Player(1, ua, "A", true, 128), Seat.EAST);
        t.startHand();                                        // 3 个人机
        playOut(t);
        check(t.phase() == Table.Phase.SETTLING, "一局打完进入局末（" + t.phase() + "）");
        eq(1, t.handNumber(), "局号 1");

        t.leave(ua);                                          // 唯一的真人走了
        eq(Table.Phase.CLOSED.ordinal(), t.phase().ordinal(), "没有真人了，桌子关闭");

        t.sit(new Table.Player(2, ua, "A", true, 128), Seat.EAST);
        eq(Table.Phase.WAITING.ordinal(), t.phase().ordinal(), "重坐后回到等待开局");
        check(!t.isConfirmed(Seat.EAST), "重坐的人未确认");

        boolean threw = false;
        try {
            t.startHand();
        } catch (IllegalStateException ex) {
            threw = true;
        }
        check(threw, "未确认 -> startHand 拒绝（这就是 20 秒循环的根）");

        t.timeoutConfirm();                                   // 33b：WAITING 阶段也兜得住
        java.util.List<Table.Player> kicked = t.takeKicked();
        eq(1, kicked.size(), "超时未确认 -> 判离桌");
        eq(128, kicked.get(0).wallet, "托管额度跟着人走，交给驱动方退款");
        eq(Table.Phase.CLOSED.ordinal(), t.phase().ordinal(), "人都走了，桌子关闭");
    }

    // ==================================================================
    // 21. 存档：快照往返（E1）
    // ==================================================================

    /**
     * 一张真钱桌打到一半时存档，读回来应该：
     *
     * <ul>
     *   <li>座位 / UUID / 钱包 / 模式 / 庄家 / 局号 / 骰子 / 开牌墩 全部对得上；</li>
     *   <li><b>局中的那局按作废处理</b>（{@code RUNNING} → {@code SETTLING}，没有 game）——
     *       因为 {@code Player.wallet} 在本局结算前一直是"本局开始前"的数，押注在
     *       {@code Ledger} 里，丢掉账本正好等于"押注全额退回"（规则 29b）；</li>
     *   <li>钱一分不多不少；下一局还能正常开，还是真钱桌。</li>
     * </ul>
     */
    private static void testSnapshotRestore() {
        System.out.println("[T21] 存档：桌子快照往返（E1）");

        Table t = new Table(4242L);
        java.util.UUID[] uuids = new java.util.UUID[4];
        int id = 1;
        for (Seat s : Seat.values()) {
            uuids[s.index()] = java.util.UUID.randomUUID();
            t.sit(new Table.Player(id++, uuids[s.index()], "真人" + s.label(), true,
                    100 - s.index() * 10), s);
        }
        t.startHand();
        eq(Table.Mode.MONEY.ordinal(), t.mode().ordinal(), "T21.a 4 真人够钱 -> 真钱桌");

        // 局中打一张，保证快照不是"刚发完牌"的空壳
        Seat actor = t.game().actor();
        int discard = -1;
        for (Option o : t.game().options()) {
            if (o.type == ActionType.DISCARD) {
                discard = o.kind;
                break;
            }
        }
        t.act(actor, ActionType.DISCARD, discard);

        int moneyBefore = totalWallet(t);
        Table.Snapshot snap = t.snapshot();
        Table r = Table.restore(snap);

        eq(t.handNumber(), r.handNumber(), "T21.a 局号");
        eq(t.dealer().ordinal(), r.dealer().ordinal(), "T21.a 庄家");
        eq(t.mode().ordinal(), r.mode().ordinal(), "T21.a 模式");
        check(!r.isScoreLocked(), "T21.a 真钱桌不该被锁成只记分");
        eq(t.dieA(), r.dieA(), "T21.a 骰子 A");
        eq(t.dieB(), r.dieB(), "T21.a 骰子 B");
        eq(t.wallStartSeat(), r.wallStartSeat(), "T21.a 开牌墩座位");
        eq(t.wallStartStack(), r.wallStartStack(), "T21.a 开牌墩墩号");
        eq(Table.Phase.SETTLING.ordinal(), r.phase().ordinal(), "T21.b 局中快照恢复成局间（本局作废）");
        check(r.game() == null, "T21.b 没有正在进行的牌局");

        for (Seat s : Seat.values()) {
            Table.Player p = r.player(s);
            check(p != null, "T21.a 座位 " + s + " 还在");
            if (p == null) {
                continue;
            }
            check(uuids[s.index()].equals(p.uuid), "T21.a 座位 " + s + " 的 UUID");
            eq(100 - s.index() * 10, p.wallet, "T21.c 局中保存的钱 = 本局开始前（押注未扣）");
            check(!r.isConfirmed(s), "T21.b 恢复后未确认（下一局要重新点）");
        }
        eq(moneyBefore, totalWallet(r), "T21.c 恢复前后总额守恒");

        for (Seat s : Seat.values()) {
            r.confirm(r.player(s).id);
        }
        r.startHand();
        eq(2, r.handNumber(), "T21.d 恢复后能开下一局");
        eq(Table.Mode.MONEY.ordinal(), r.mode().ordinal(), "T21.d 仍是真钱桌");
        eq(Table.STAKE, r.game().ledger().escrow(Seat.EAST), "T21.d 押注重新扣（钱数没被恢复弄乱）");
        eq(Table.STAKE, r.game().ledger().escrow(Seat.NORTH), "T21.d 四家都重新扣押注");
    }

    // ==================================================================
    // 22. 存档：只记分桌 / 新桌 / 关桌（E1）
    // ==================================================================

    /**
     * 只记分桌恢复三件事：得分、{@code scoreLocked}（单向锁不能因为重启被解开）、局号。
     * 另外钉住"新桌恢复后不能被误锁成只记分"（默认值是 {@code Mode.SCORE}，
     * 如果恢复时用模式反推锁，就会把一张新桌永久打死）。
     */
    private static void testRestoreScoreTable() {
        System.out.println("[T22] 存档：只记分桌 / 新桌 / 关桌（E1）");

        java.util.UUID ua = java.util.UUID.randomUUID();
        Table t = new Table(5150L);
        t.sit(new Table.Player(1, ua, "A", true, 20), Seat.EAST);
        t.startHand();                                   // 空座补人机 -> 只记分 + 单向锁
        playOut(t);
        int eastScore = t.player(Seat.EAST).score;
        int hand = t.handNumber();

        Table r = Table.restore(t.snapshot());
        eq(Table.Mode.SCORE.ordinal(), r.mode().ordinal(), "T22.a 只记分模式一起恢复");
        check(r.isScoreLocked(), "T22.a 单向锁一起恢复（重启不能解锁）");
        eq(hand, r.handNumber(), "T22.a 局号");
        eq(eastScore, r.player(Seat.EAST).score, "T22.a 得分");
        eq(Table.Phase.SETTLING.ordinal(), r.phase().ordinal(), "T22.a 局末状态原样恢复");

        // 新桌：WAITING / 0 局 / 没锁
        Table fresh = new Table(1L);
        Table rf = Table.restore(fresh.snapshot());
        eq(Table.Phase.WAITING.ordinal(), rf.phase().ordinal(), "T22.b 新桌恢复还是等待开局");
        eq(0, rf.handNumber(), "T22.b 局号 0");
        check(!rf.isScoreLocked(), "T22.b 新桌不该被恢复误锁成只记分");

        // 关掉的桌子：把同一张桌唯一的真人请走（省一次整局对局）
        t.leave(ua);
        eq(Table.Phase.CLOSED.ordinal(), t.phase().ordinal(), "T22.c 没真人了 -> 关桌");
        Table rc = Table.restore(t.snapshot());
        eq(Table.Phase.CLOSED.ordinal(), rc.phase().ordinal(), "T22.c 关桌状态一起恢复");
        rc.sit(new Table.Player(2, java.util.UUID.randomUUID(), "D", true, 30), Seat.EAST);
        eq(Table.Phase.WAITING.ordinal(), rc.phase().ordinal(), "T22.c 坐进来重新开门");
    }
}
