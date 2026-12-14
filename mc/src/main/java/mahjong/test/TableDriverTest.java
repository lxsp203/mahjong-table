package mahjong.test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.NoticeKind;
import mahjong.game.Table;
import mahjong.game.TableDriver;

/**
 * 驱动层自检（D 组）：把原来只能在实机里撞见的"开局节奏 / 超时 / 排队 / 退款"离线验一遍。
 *
 * <p>这些断言以前一条都不存在 —— {@code ServerTables} 那 1,627 行没有任何测试引用，
 * 而钱、时间、队列全在那一层。这个文件和 {@code TableDriver} 一起把那一层搬到
 * "不启动 Minecraft 也能变红"的地方。</p>
 *
 * <p><b>它测不到什么</b>：Minecraft 的东西（方块实体、网络包、钱包物品的 NBT）。那些仍归实机。</p>
 */
public final class TableDriverTest {

    private static int checks;
    private static int failed;

    private static final UUID A = uuid("A");
    private static final UUID B = uuid("B");
    private static final UUID C = uuid("C");
    private static final UUID D = uuid("D");
    private static final UUID E = uuid("E");

    private TableDriverTest() {
    }

    public static void main(String[] args) {
        testFirstHand();
        testLobbyRemaining();
        testSecondHand();
        testStartNow();
        testGateRejectsAction();
        testDiscardTimeoutStartsAfterGate();
        testBalanceKick();
        testConfirmTimeout();
        testQueue();
        testOfflineGrace();
        testReconnect();
        testLeaveAndDestroy();
        testLeaveConfirm();
        testRestoreGrace();
        testRestoreSettlingConfirm();
        testNoticeChannels();
        testHandStaysSilent();

        System.out.println();
        System.out.println("驱动层自检项：" + checks + "，失败：" + failed);
        if (failed > 0) {
            System.out.println("结果：失败");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }

    // ==================================================================
    // D1：首局 —— 筹备期 → 开局 → 发牌门
    // ==================================================================

    private static void testFirstHand() {
        System.out.println("[D1] 首局：筹备期 → 开局 → 发牌门");
        Rig r = new Rig(7);
        r.seatAll(100);

        r.advance(r.cfg.lobbyTicks() - 1);
        check(!r.has(TableDriver.Event.HandStarted.class), "筹备期没到，不开局");
        check(r.driver.statusText(r.now).contains("开局倒计时"), "筹备期有倒计时文案");

        r.advance(1);
        check(r.has(TableDriver.Event.HandStarted.class), "第 " + r.cfg.lobbyTicks() + " tick 开局");
        eq(Table.Phase.RUNNING, r.table.phase(), "开局后是 RUNNING");
        eq(1, r.table.handNumber(), "第 1 局");
        eq(Seat.EAST, r.table.dealer(), "首局东家做庄");
        check(r.driver.presenting(r.now), "开局瞬间在发牌门里");
        check(r.driver.readyIn(r.now) > 0, "门内 readyIn > 0");
        eq(null, r.driver.waitingSeat(r.now), "门内不告诉客户端「该你动」");
        eq(Table.Waiting.NONE, r.driver.waitingKind(r.now), "门内 waitingKind = NONE");

        r.advance(r.cfg.dealPauseTicks() - 1);
        check(r.driver.presenting(r.now), "门还没放完");
        r.advance(1);
        check(!r.driver.presenting(r.now), "门放完了");
        eq(0, r.driver.readyIn(r.now), "门外 readyIn = 0");
    }

    // ==================================================================
    // D17：筹备期剩余（G · 最后 10 秒窗口的纯逻辑入口）
    // ==================================================================

    private static void testLobbyRemaining() {
        System.out.println("[D17] 筹备期剩余：只在 WAITING 的 lobby 里有值");
        Rig r = new Rig(1701L);
        eq(-1L, r.driver.lobbyRemaining(r.now), "没坐下 / 没排筹备期 -> -1");

        r.seat(A, Seat.EAST, 100);
        eq((long) r.cfg.lobbyTicks(), r.driver.lobbyRemaining(r.now),
                "刚坐下：剩余 = lobbyTicks");
        r.advance(5);
        eq((long) r.cfg.lobbyTicks() - 5, r.driver.lobbyRemaining(r.now),
                "过 5 tick：剩余递减");

        r.advance(r.cfg.lobbyTicks());
        eq(Table.Phase.RUNNING, r.table.phase(), "到点已开局");
        eq(-1L, r.driver.lobbyRemaining(r.now), "开局后不在筹备期 -> -1");
    }

    // ==================================================================
    // D2：第 2 局同样要设门（v0.5.0 只对首局成立的那个洞）
    // ==================================================================

    private static void testSecondHand() {
        System.out.println("[D2] 第 2 局：局间确认后开局，同样有发牌门");
        Rig r = new Rig(11);
        r.seatAll(100);
        r.auto.addAll(List.of(A, B, C, D));
        r.advance(r.cfg.lobbyTicks());
        check(r.has(TableDriver.Event.HandStarted.class), "第 1 局开始");

        check(r.runUntil(() -> r.table.phase() == Table.Phase.SETTLING, 5000), "第 1 局打完");
        eq(1, r.count(TableDriver.Event.HandStarted.class), "只开过 1 局");

        r.advance(1);                              // 局间窗口从下一拍才开始算
        r.advance(r.cfg.betweenTicks() - 1);
        eq(1, r.count(TableDriver.Event.HandStarted.class), "局间窗口没到，不开第 2 局");
        r.advance(1);
        eq(2, r.count(TableDriver.Event.HandStarted.class), "第 2 局开始");
        check(r.driver.presenting(r.now), "第 2 局开局也在门里");
        r.advance(r.cfg.dealPauseTicks());
        check(!r.driver.presenting(r.now), "第 2 局门放完");
    }

    // ==================================================================
    // D3：/mahjong start 的开局路径也要设门
    // ==================================================================

    private static void testStartNow() {
        System.out.println("[D3] /mahjong start：手动开局也要设门");
        Rig r = new Rig(13);
        r.seatAll(100);
        check(!r.driver.presenting(r.now), "还没开局，不算发牌中");
        check(r.driver.startNow(A, r.now), "手动开局成功");
        eq(Table.Phase.RUNNING, r.table.phase(), "真的开了");
        check(r.driver.presenting(r.now), "手动开局也 arm 了门");
        check(!r.driver.startNow(A, r.now + 1), "已经在打了，不能重复开");
    }

    // ==================================================================
    // D4：门内的动作被拒
    // ==================================================================

    private static void testGateRejectsAction() {
        System.out.println("[D4] 门内动作被拒，牌局一动不动");
        Rig r = new Rig(17);
        r.seatAll(100);
        r.driver.startNow(A, r.now);
        r.drain();
        int kind = firstKind(r.table, Seat.EAST);
        check(kind >= 0, "东家有牌可打");
        int before = r.table.game().actions().size();
        check(!r.driver.act(A, GameState.ActionType.DISCARD, kind, r.now), "门内出牌被拒");
        r.drain();
        eq(before, r.table.game().actions().size(), "动作记录没变");
        check(anyMessage(r.events, "还在发牌"), "提示了「还在发牌」");
    }

    // ==================================================================
    // D5：出牌 15 秒从门外才开始算（规则 19b）
    // ==================================================================

    private static void testDiscardTimeoutStartsAfterGate() {
        System.out.println("[D5] 出牌超时从发牌门放完才开始算");
        Rig r = new Rig(19);
        r.seat(A, Seat.EAST, 100);                 // 1 真人 + 3 人机
        r.advance(r.cfg.lobbyTicks());
        check(r.has(TableDriver.Event.HandStarted.class), "开局");
        r.advance(r.cfg.dealPauseTicks());
        check(!r.driver.presenting(r.now), "门放完");
        eq(Table.Waiting.SELF_DISCARD, r.driver.waitingKind(r.now), "现在等东家出牌");

        r.advance(r.cfg.discardTicks() - 1);
        check(!r.has(TableDriver.Event.Freed.class), "还差 1 tick，不判离桌");
        r.advance(1);
        List<TableDriver.Event.Freed> freed = events(TableDriver.Event.Freed.class, r.events);
        eq(1, freed.size(), "判离桌一次");
        check(freed.get(0).reason().contains("出牌超时"), "原因是出牌超时");
        eq(100, freed.get(0).amount(), "托管 100 要退回");
    }

    // ==================================================================
    // D6：36b 余额不足 —— 踢人 + 退款事件 + 整桌转只记分
    // ==================================================================

    private static void testBalanceKick() {
        System.out.println("[D6] 36b：余额不足 4 钻 → 踢下座位、退款、整桌只记分");
        Rig r = new Rig(23);
        r.seat(A, Seat.EAST, 3);
        r.seat(B, Seat.SOUTH, 100);
        r.seat(C, Seat.WEST, 100);
        r.seat(D, Seat.NORTH, 100);
        r.auto.addAll(List.of(B, C, D));
        r.advance(r.cfg.lobbyTicks());

        List<TableDriver.Event.Freed> freed = events(TableDriver.Event.Freed.class, r.events);
        eq(1, freed.size(), "踢掉一个人");
        eq(A, freed.get(0).player(), "被踢的是余额 3 钻那个");
        eq(3, freed.get(0).amount(), "退 3 钻");
        check(freed.get(0).reason().contains("余额不足"), "原因是余额不足");
        eq(3, r.table.humanCount(), "桌上剩 3 个真人");
        eq(Table.Mode.SCORE, r.table.mode(), "整桌转只记分");
        check(r.table.isScoreLocked(), "单向锁死（Q18=B）");
    }

    // ==================================================================
    // D7：33b 局末 30 秒没人确认 → 全员判离桌、退款、桌子可重开
    // ==================================================================

    private static void testConfirmTimeout() {
        System.out.println("[D7] 33b：局末没人确认 → 全员离桌并退款");
        Rig r = new Rig(29);
        r.seatAll(100);
        r.auto.addAll(List.of(A, B, C, D));
        r.advance(r.cfg.lobbyTicks());
        check(r.runUntil(() -> r.table.phase() == Table.Phase.SETTLING, 5000), "第 1 局打完");
        r.auto.clear();                            // 从这一刻起不再自动确认
        r.advance(1);                              // 确认窗口从下一拍才开始算

        r.advance(r.cfg.confirmTicks() - 1);
        eq(0, r.count(TableDriver.Event.Freed.class), "确认窗口内不踢人");
        r.advance(1);
        List<TableDriver.Event.Freed> freed = events(TableDriver.Event.Freed.class, r.events);
        eq(4, freed.size(), "四个人全部离桌");
        int total = 0;
        for (TableDriver.Event.Freed f : freed) {
            check(f.reason().contains("未确认"), "原因是确认超时：" + f.reason());
            check(f.amount() >= 0, "退款金额不会是负数");
            total += f.amount();
        }
        // 真钱桌一局打完每人的余额都变了，但总额必须守恒（4 × 100）
        eq(400, total, "四个人退款的总额守恒");
        eq(0, r.table.humanCount(), "桌上没有真人了");
        eq(Table.Phase.CLOSED, r.table.phase(), "桌子关闭");

        // 桌子可重开：新的人坐下、确认，还能再开一局
        r.seat(E, Seat.EAST, 100);
        r.driver.confirm(E);
        r.advance(r.cfg.lobbyTicks());
        eq(2, r.count(TableDriver.Event.HandStarted.class), "关掉的桌子重开了");
    }

    // ==================================================================
    // D8：局中排队 → 局末按序入座、各托管一次
    // ==================================================================

    private static void testQueue() {
        System.out.println("[D8] 局中排队：按序入座、入座那一刻才托管");
        Rig r = new Rig(31);
        r.seat(A, Seat.EAST, 100);
        r.auto.add(A);
        r.advance(r.cfg.lobbyTicks());
        check(r.has(TableDriver.Event.HandStarted.class), "第 1 局开始");

        r.players.join(B, "乙", 100);
        r.players.join(C, "丙", 100);
        check(!r.driver.sit(Seat.SOUTH, B, r.now), "局中不能直接坐");
        check(!r.driver.sit(Seat.WEST, C, r.now), "局中不能直接坐");
        eq(1, r.driver.queuePosition(B), "B 排第 1 位");
        eq(2, r.driver.queuePosition(C), "C 排第 2 位");
        eq(100, r.players.wallet(B), "排队期间钱还在自己兜里");
        r.players.join(D, "丁", 77);
        r.driver.sit(Seat.NORTH, D, r.now);
        r.players.elsewhere.add(D);
        r.driver.queue(E);
        check(r.driver.cancelQueue(E) && r.driver.queuePosition(E) == 0, "换桌撤回排队");

        check(r.runUntil(() -> r.table.phase() == Table.Phase.SETTLING, 5000), "这一局打完");
        r.advance(1);                              // 局间第一拍就 drainQueue
        eq(Seat.SOUTH, r.table.seatOf(B), "B 顶上第一个空位");
        eq(Seat.WEST, r.table.seatOf(C), "C 顶上第二个空位");
        eq(0, r.players.wallet(B), "B 的钱托管了");
        eq(100, r.driver.escrow(B), "B 的托管额 100");
        eq(0, r.driver.queuePosition(B), "B 已经不在队列里");
        eq(3, r.count(TableDriver.Event.Seated.class), "三个人各一条入座事件");
        eq(77, r.players.wallet(D), "其他桌已入座，不能再托管");
        eq(0, r.driver.queuePosition(D), "排队转正前再检查跨桌状态");
        check(!r.driver.isSeated(D), "跨桌不会重复分配座位");
    }

    // ==================================================================
    // D9：掉线宽限 60 秒
    // ==================================================================

    private static void testOfflineGrace() {
        System.out.println("[D9] 掉线：60 秒宽限内不踢，超时判离桌");
        Rig r = new Rig(37);
        r.seat(A, Seat.EAST, 100);
        r.auto.add(A);
        r.advance(r.cfg.lobbyTicks());
        check(r.has(TableDriver.Event.HandStarted.class), "开局");

        r.players.setOffline(A);
        r.advance(r.cfg.offlineTicks());
        check(!r.has(TableDriver.Event.Freed.class), "宽限内不踢");
        r.advance(1);
        List<TableDriver.Event.Freed> freed = events(TableDriver.Event.Freed.class, r.events);
        eq(1, freed.size(), "宽限到期判离桌");
        check(freed.get(0).reason().contains("掉线"), "原因是掉线");
        eq(100, freed.get(0).amount(), "托管要退回");
        eq(null, r.table.seatOf(A), "座位已经空出来");
    }

    // ==================================================================
    // D10：重连回原座位
    // ==================================================================

    private static void testReconnect() {
        System.out.println("[D10] 宽限内重连：座位和钱都还在");
        Rig r = new Rig(41);
        r.seat(A, Seat.EAST, 100);
        r.auto.add(A);
        r.advance(r.cfg.lobbyTicks());
        r.players.setOffline(A);
        r.advance(r.cfg.offlineTicks() / 2);

        r.players.setOnline(A);
        r.driver.onReconnect(A, r.players.id(A));
        r.advance(r.cfg.offlineTicks());
        check(!r.has(TableDriver.Event.Freed.class), "重连回来不再判离桌");
        eq(Seat.EAST, r.table.seatOf(A), "还在东家");
        eq(100, r.driver.escrow(A), "托管没变");
    }

    // ==================================================================
    // D11：离桌 / 拆桌的退款事件
    // ==================================================================

    private static void testLeaveAndDestroy() {
        System.out.println("[D11] 离桌和拆桌都要把钱报出来");
        Rig r = new Rig(43);
        r.seatAll(100);
        check(r.driver.leave(A), "离桌成功");
        r.drain();
        List<TableDriver.Event.Freed> freed = events(TableDriver.Event.Freed.class, r.events);
        eq(1, freed.size(), "离桌报了一笔");
        eq(100, freed.get(0).amount(), "退 100");
        check(freed.get(0).reason().contains("离桌"), "原因是离桌");
        eq(null, r.table.seatOf(A), "座位空了");
        check(!r.driver.leave(A), "没坐着不能离桌");

        r.driver.destroy();
        r.drain();
        List<TableDriver.Event.Freed> after = events(TableDriver.Event.Freed.class, r.events);
        eq(4, after.size(), "拆桌把剩下三个人都报出来");
        for (int i = 1; i < after.size(); i++) {
            check(after.get(i).reason().contains("拆"), "原因是拆桌");
        }
    }

    // ==================================================================
    // D12：局中"直接离桌"要先确认（N1）
    // ==================================================================

    private static void testLeaveConfirm() {
        System.out.println("[D12] 局中潜行右键：先确认，不直接作废");
        Rig r = new Rig(11);
        r.seatAll(100);

        check(!r.driver.needsLeaveConfirm(A), "筹备期离桌不用确认");
        check(!r.driver.needsLeaveConfirm(E), "没坐下的人不需要确认");

        r.advance(r.cfg.lobbyTicks());
        eq(Table.Phase.RUNNING, r.table.phase(), "已开局");
        check(r.driver.needsLeaveConfirm(A), "局中离桌必须先确认（N1）");
        check(!r.driver.needsLeaveConfirm(E), "旁观者永远不需要确认");

        // 确认之后真的走命令 /mahjong leave，才允许离桌
        check(r.driver.leave(A), "确认后离桌成功");
        r.drain();
        List<TableDriver.Event.Freed> freed = events(TableDriver.Event.Freed.class, r.events);
        eq(1, freed.size(), "离桌报一笔退款");
        eq(100, freed.get(0).amount(), "退款金额 = 托管额");
        check(!r.driver.needsLeaveConfirm(B), "局已作废（SETTLING），剩下的人不用再确认");
    }

    // ==================================================================
    // D13：存档恢复的宽限（E1）
    // ==================================================================

    /**
     * 开服那一刻四家都不在线。如果按普通 60 秒宽限算，谁没在两分钟内登录谁就丢座位 ——
     * 存档恢复等于白做了。所以恢复过的桌子对"还没登录过"的人用
     * {@code Config.restoreOfflineTicks()}；**登录过一次**之后才回到普通宽限。
     */
    private static void testRestoreGrace() {
        System.out.println("[D13] 存档恢复：没登录过的人有更长宽限（E1）");
        TableDriver.Config cfg = TableDriver.Config.tiny(10);

        Table table = new Table(31337L);
        FakePlayers online = new FakePlayers();
        UUID[] all = {A, B, C, D};
        for (UUID u : all) {
            online.join(u, name(u), 100);
        }
        TableDriver first = new TableDriver(table, cfg, online, u -> false);
        for (Seat s : Seat.values()) {
            check(first.sit(s, all[s.index()], 0), "先坐满 " + s);
        }
        Table restored = Table.restore(table.snapshot());

        FakePlayers offline = new FakePlayers();
        for (UUID u : all) {
            offline.join(u, name(u), 100);
            offline.setOffline(u);
        }
        TableDriver d = new TableDriver(restored, cfg, offline, u -> false);
        d.onRestore();

        long now = 0;
        for (int i = 0; i < cfg.offlineTicks(); i++) {
            d.tick(++now);
        }
        check(d.isSeated(A), "D13.a 恢复后过了普通宽限（" + cfg.offlineTicks() + " tick）也没踢");
        while (now < cfg.restoreOfflineTicks()) {
            d.tick(++now);
        }
        check(d.isSeated(A), "D13.a 恢复宽限差 1 tick 还在");
        d.tick(++now);
        check(!d.isSeated(A), "D13.a 到恢复宽限（" + cfg.restoreOfflineTicks() + " tick）判离桌");

        // 登录过一次之后 -> 回到普通 60 秒宽限
        Table table2 = new Table(31338L);
        FakePlayers online2 = new FakePlayers();
        for (UUID u : all) {
            online2.join(u, name(u), 100);
        }
        TableDriver first2 = new TableDriver(table2, cfg, online2, u -> false);
        for (Seat s : Seat.values()) {
            check(first2.sit(s, all[s.index()], 0), "第二张桌坐满 " + s);
        }
        Table restored2 = Table.restore(table2.snapshot());

        FakePlayers p2 = new FakePlayers();
        for (UUID u : all) {
            p2.join(u, name(u), 100);
            p2.setOffline(u);
        }
        TableDriver d2 = new TableDriver(restored2, cfg, p2, u -> false);
        d2.onRestore();

        long t = 0;
        p2.setOnline(A);
        d2.tick(++t);                          // A 登录了（seenOnline）
        p2.setOffline(A);                      // 又掉线
        for (int i = 0; i < cfg.offlineTicks(); i++) {
            d2.tick(++t);
        }
        check(d2.isSeated(A), "D13.b 登录过一次的人按普通宽限（还没到）");
        d2.tick(++t);
        check(!d2.isSeated(A), "D13.b 普通宽限到了就踢");
    }

    // ==================================================================
    // D16：局末恢复时 33b 不能越过恢复宽限
    // ==================================================================

    /**
     * 局中存档恢复出来的是 {@code SETTLING}（本局作废、押注退回），而 33b 的确认窗口
     * 只有 30 秒 —— 如果它按"所有未确认的真人"算，开服半分钟就会把**还没登录**的人
     * 全部踢下座位，5 分钟的恢复宽限等于没有（README 里挂了很久的那条 ⚠️）。
     *
     * <p>{@code [D13]} 用的是 {@code WAITING} 快照，所以永远走不到这一支；这里用
     * <b>局中（RUNNING）</b>快照把恢复落在 {@code SETTLING}，然后明确一条：
     * <b>33b 只踢"在线且未确认"的人</b>，没登录的人由恢复宽限收尾。</p>
     */
    private static void testRestoreSettlingConfirm() {
        System.out.println("[D16] 局末恢复：33b 只踢在线未确认者（不越过 E1 的恢复宽限）");

        // 先真的开一局，让快照落在 RUNNING
        Rig r = new Rig(107);
        r.seatAll(100);
        check(r.driver.startNow(A, r.now), "D16 先开一局（快照要落在局中）");
        eq(Table.Phase.RUNNING, r.table.phase(), "D16 快照前是 RUNNING");

        Table restored = Table.restore(r.table.snapshot());
        eq(Table.Phase.SETTLING, restored.phase(), "D16 局中快照恢复成 SETTLING");

        // 恢复后：四家都还没登录（开服那一刻的真实情况）
        FakePlayers people = new FakePlayers();
        for (UUID u : List.of(A, B, C, D)) {
            people.join(u, name(u), 100);
            people.setOffline(u);
        }
        TableDriver d = new TableDriver(restored, r.cfg, people, u -> false);
        d.onRestore();

        long now = 0;
        for (int i = 0; i < r.cfg.confirmTicks() + 1; i++) {
            d.tick(++now);
        }
        for (UUID u : List.of(A, B, C, D)) {
            check(d.isSeated(u), "D16 33b 超时点（" + r.cfg.confirmTicks() + " tick）没踢没登录的 "
                    + name(u));
        }

        // 登录了但一直不点确认：33b 照常判离桌（规则没被放松）
        people.setOnline(A);
        for (int i = 0; i < r.cfg.confirmTicks() + 1; i++) {
            d.tick(++now);
        }
        check(!d.isSeated(A), "D16 登录了但不确认 → 33b 照常判离桌");
        for (UUID u : List.of(B, C, D)) {
            check(d.isSeated(u), "D16 还没登录的 " + name(u) + " 仍在座（由恢复宽限收尾）");
        }

        // 剩下的三个人到恢复宽限才走 —— 不是被 30 秒的确认超时踢掉的
        while (now < r.cfg.restoreOfflineTicks()) {
            d.tick(++now);
        }
        d.tick(++now);
        for (UUID u : List.of(B, C, D)) {
            check(!d.isSeated(u), "D16 到恢复宽限才判离桌：" + name(u));
        }
    }

    // ==================================================================
    // D14 / D15：E · 聊天栏静音（每条提示走哪个通道）
    // ==================================================================

    /**
     * 每条提示的**通道**对不对 —— 这是"聊天栏静音"唯一能在离线验的部分。
     *
     * <p>判据（和 {@link NoticeKind} 的类注释一致）：玩家主动敲命令才看得到 → CHAT；
     * 报错 → CHAT；每秒都在变的状态 → ACTION_BAR；其余状态变化 → TOAST。</p>
     */
    private static void testNoticeChannels() {
        System.out.println("[D14] 消息通道：谁说给谁看（E · 聊天栏静音）");

        // 1）入座是状态变化，不该刷聊天栏
        Rig r1 = new Rig(101);
        r1.players.join(A, name(A), 100);
        r1.driver.sit(Seat.EAST, A, r1.now);
        r1.drain();
        check(hasKind(r1.events, NoticeKind.TOAST, "入座"), "入座 → TOAST");
        check(!hasKind(r1.events, NoticeKind.CHAT, "入座"), "入座不再写聊天栏");

        // 2）没钱包是报错，必须留在聊天栏
        Rig r2 = new Rig(102);
        r2.players.join(B, name(B), -1);          // drain 返回 -1 = 背包里没有钱包
        r2.driver.sit(Seat.EAST, B, r2.now);
        r2.drain();
        check(hasKind(r2.events, NoticeKind.CHAT, "钱包"), "没钱包 → CHAT（报错不许藏）");

        // 3）座位被占也是报错
        Rig r3 = new Rig(103);
        r3.players.join(A, name(A), 100);
        r3.driver.sit(Seat.EAST, A, r3.now);
        r3.drain();
        r3.players.join(B, name(B), 100);
        r3.driver.sit(Seat.EAST, B, r3.now);
        r3.drain();
        check(hasKind(r3.events, NoticeKind.CHAT, "已经有人了"), "座位被占 → CHAT");

        // 4）发牌门内动作：一闪而过的状态，走行动条
        Rig r4 = new Rig(104);
        r4.seat(A, Seat.EAST, 100);
        r4.advance(r4.cfg.lobbyTicks());
        check(r4.has(TableDriver.Event.HandStarted.class), "D14 预备：开局了");
        r4.driver.act(A, GameState.ActionType.DISCARD, firstKind(r4.table, Seat.EAST), r4.now);
        r4.drain();
        check(hasKind(r4.events, NoticeKind.ACTION_BAR, "还在发牌"), "发牌门内动作 → ACTION_BAR");

        // 5）"轮到你"在 HUD / 选牌层的状态行里，**不再**发行动条（真机上会重复）
        Rig r5 = new Rig(105);
        r5.seat(A, Seat.EAST, 100);
        r5.advance(r5.cfg.lobbyTicks() + r5.cfg.dealPauseTicks());
        r5.runUntil(() -> hasKind(r5.events, NoticeKind.TOAST, "你出牌"), 3000);
        check(hasKind(r5.events, NoticeKind.TOAST, "你出牌"), "出牌指引 → TOAST");
        check(!hasKind(r5.events, NoticeKind.ACTION_BAR, "轮到你"),
                "轮到你不再发行动条（HUD 已经写了，两条会撞在一起）");
    }

    /**
     * <b>E 的验收线</b>：一整局打下来，聊天栏新增 <b>0</b> 条（要求是 ≤ 2）。
     *
     * <p>四家都交给 AI（{@code autoActor}），所以这一局里没有任何"命令回执"要进聊天栏；
     * 会发生的事全是被压到 toast / 行动条的状态提示。这条断言把"静音"从"看着像"
     * 变成"能变红"。</p>
     */
    private static void testHandStaysSilent() {
        System.out.println("[D15] 一整局：聊天栏 0 条（E 的验收线 ≤ 2）");
        Rig r = new Rig(106);
        r.seatAll(100);
        r.auto.addAll(List.of(A, B, C, D));       // 四家都自动出牌，整局不需要人操作
        boolean ended = r.runUntil(() -> r.table.phase() == Table.Phase.SETTLING, 20000);
        check(ended, "一局真的打完了（否则下面的统计没意义）");
        eq(0, countKind(r.events, NoticeKind.CHAT), "一整局聊天栏 0 条");
        check(countKind(r.events, NoticeKind.TOAST) > 0, "有 toast（入座 / 出牌指引）");
        // 正常一局不该有行动条：轮到你 / 倒计时在 HUD 和选牌层的状态行里，
        // 原版行动条的位置又会插进那两个面板中间，所以 E 之后一条都不发。
        eq(0, countKind(r.events, NoticeKind.ACTION_BAR), "正常一局没有行动条（不重复喊轮到你）");
    }

    // ==================================================================
    // 夹具
    // ==================================================================

    /** 一张桌 + 一个假玩家世界 + 一个可推进的时钟。 */
    private static final class Rig {

        final Table table;
        final FakePlayers players = new FakePlayers();
        final Set<UUID> auto = new HashSet<>();
        final TableDriver driver;
        final TableDriver.Config cfg;
        final List<TableDriver.Event> events = new ArrayList<>();
        long now;

        Rig(long seed) {
            this.table = new Table(seed);
            this.cfg = TableDriver.Config.tiny(10);
            this.driver = new TableDriver(table, cfg, players, auto::contains);
        }

        void seat(UUID uuid, Seat seat, int diamonds) {
            players.join(uuid, name(uuid), diamonds);
            check(driver.sit(seat, uuid, now), name(uuid) + " 坐进 " + seat);
            drain();
        }

        void seatAll(int diamonds) {
            seat(A, Seat.EAST, diamonds);
            seat(B, Seat.SOUTH, diamonds);
            seat(C, Seat.WEST, diamonds);
            seat(D, Seat.NORTH, diamonds);
        }

        void tick() {
            now++;
            driver.tick(now);
            drain();
        }

        void advance(int ticks) {
            for (int i = 0; i < ticks; i++) {
                tick();
            }
        }

        boolean runUntil(BooleanSupplier cond, int maxTicks) {
            for (int i = 0; i < maxTicks; i++) {
                if (cond.getAsBoolean()) {
                    return true;
                }
                tick();
            }
            return cond.getAsBoolean();
        }

        void drain() {
            events.addAll(driver.drainEvents());
        }

        boolean has(Class<? extends TableDriver.Event> type) {
            return count(type) > 0;
        }

        int count(Class<? extends TableDriver.Event> type) {
            int n = 0;
            for (TableDriver.Event e : events) {
                if (type.isInstance(e)) {
                    n++;
                }
            }
            return n;
        }
    }

    /** 假世界：谁在线、叫什么、兜里多少钻。 */
    private static final class FakePlayers implements TableDriver.Players {
        final Set<UUID> elsewhere = new HashSet<>();

        public boolean available(UUID id) { return !elsewhere.contains(id); }


        private final Map<UUID, Integer> wallets = new HashMap<>();
        private final Map<UUID, Integer> ids = new HashMap<>();
        private final Map<UUID, String> names = new HashMap<>();
        private int nextId = 100;

        void join(UUID uuid, String name, int diamonds) {
            ids.put(uuid, nextId++);
            names.put(uuid, name);
            if (diamonds >= 0) {
                wallets.put(uuid, diamonds);
            }
        }

        void setOffline(UUID uuid) {
            ids.remove(uuid);
        }

        void setOnline(UUID uuid) {
            ids.putIfAbsent(uuid, nextId++);
        }

        int wallet(UUID uuid) {
            return wallets.getOrDefault(uuid, 0);
        }

        @Override
        public boolean online(UUID uuid) {
            return ids.containsKey(uuid);
        }

        @Override
        public int id(UUID uuid) {
            Integer id = ids.get(uuid);
            return id == null ? -1 : id;
        }

        @Override
        public String name(UUID uuid) {
            return names.getOrDefault(uuid, "?");
        }

        @Override
        public int drain(UUID uuid) {
            Integer wallet = wallets.remove(uuid);
            return wallet == null ? -1 : wallet;
        }

        @Override
        public void refund(UUID uuid, int amount) {
            wallets.merge(uuid, amount, Integer::sum);
        }
    }

    // ==================================================================
    // 小工具
    // ==================================================================

    private static int firstKind(Table table, Seat seat) {
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            if (table.game().hand(seat).count(k) > 0) {
                return k;
            }
        }
        return -1;
    }

    private static boolean anyMessage(List<TableDriver.Event> events, String needle) {
        for (TableDriver.Event e : events) {
            if (e instanceof TableDriver.Event.Message m && m.text().contains(needle)) {
                return true;
            }
        }
        return false;
    }

    /** 有没有一条**指定通道**的提示，且正文含某个片段。 */
    private static boolean hasKind(List<TableDriver.Event> events, NoticeKind kind, String needle) {
        for (TableDriver.Event e : events) {
            if (e instanceof TableDriver.Event.Message m && m.kind() == kind
                    && m.text().contains(needle)) {
                return true;
            }
        }
        return false;
    }

    /** 某个通道的提示条数（E 的验收线就靠它数聊天栏）。 */
    private static int countKind(List<TableDriver.Event> events, NoticeKind kind) {
        int n = 0;
        for (TableDriver.Event e : events) {
            if (e instanceof TableDriver.Event.Message m && m.kind() == kind) {
                n++;
            }
        }
        return n;
    }

    private static <T extends TableDriver.Event> List<T> events(Class<T> type,
                                                                List<TableDriver.Event> from) {
        List<T> out = new ArrayList<>();
        for (TableDriver.Event e : from) {
            if (type.isInstance(e)) {
                out.add(type.cast(e));
            }
        }
        return out;
    }

    private static String name(UUID uuid) {
        if (uuid.equals(A)) {
            return "甲";
        }
        if (uuid.equals(B)) {
            return "乙";
        }
        if (uuid.equals(C)) {
            return "丙";
        }
        if (uuid.equals(D)) {
            return "丁";
        }
        return "戊";
    }

    private static UUID uuid(String name) {
        return UUID.nameUUIDFromBytes(("driver-test-" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) {
            failed++;
            System.out.println("  [X] " + msg);
        }
    }

    private static void eq(Object expected, Object actual, String msg) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            failed++;
            System.out.println("  [X] " + msg + "（期望 " + expected + "，实际 " + actual + "）");
        }
    }
}
