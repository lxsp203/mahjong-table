package mahjong.mc.dev;

import mahjong.mc.layout.TableSize;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.netty.buffer.Unpooled;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.game.TableDriver;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlock;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.server.ServerTables;
import mahjong.mc.server.TableNbt;
import mahjong.mc.wire.PublicTable;

/**
 * 开发用：<b>服务端自动验收</b>（工作目录放一个 {@code .autotest-dev} 才生效）。
 *
 * <p>不用人进游戏点：它自己在世界里放下 5×5 的牌桌、补 4 个假座位（各 100 钻），然后把
 * 真钱局一局一局打下去，每一步对着真实的 {@code ServerTables} → {@code TableDriver} →
 * {@code Table} → {@code GameState} → {@code Ledger} 走，最后写一份报告并停服。</p>
 *
 * <h2>它验什么</h2>
 *
 * <ul>
 *   <li><b>方块实体会被登记</b>：程序放桌 → BE onLoad → {@code TableStore} + 驱动层；</li>
 *   <li><b>开局门</b>：第 1、2、3 局开局瞬间 {@code presenting == true}（v0.5.0 那个洞的回归）；</li>
 *   <li><b>真钱局守恒</b>：4 × 100 = 400，打完一局仍是 400；</li>
 *   <li><b>33b</b>：第 2 局结束后关掉一个假座位的自动确认 → 30 秒后它被判离桌、退款、整桌转只记分；</li>
 *   <li><b>E1 持久化</b>：{@code TableNbt} 往返（开局前）+ 局中快照恢复成"本局作废"且钱守恒；</li>
 *   <li><b>不会卡死</b>：三局都能在时限内推进到结算。</li>
 * </ul>
 *
 * <h2>它验不了什么</h2>
 *
 * <p>客户端的东西（HUD、输入层、包）。那些要真客户端，见 {@code DevAutoShot}。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerAutoTest {

    private static final Path FLAG = Path.of(".autotest-dev");
    private static final Path REPORT = Path.of("autotest-report.txt");

    /** 桌子放这里（主世界）。平地世界里 y=100 是空气，直接 setBlock 覆盖。 */
    private static final BlockPos TABLE_POS = new BlockPos(16, 100, 16);
    /** 每个假座位带多少钻（4 × 100 = 真钱桌总额 400）。 */
    private static final int MOCK_AMOUNT = 100;
    /** 三局 + 33b 的 30 秒窗口，给到 10 分钟；超了就算失败。 */
    private static final int DEADLINE_TICKS = 12_000;

    private enum Stage {
        BUILD,
        WAIT_HAND1,
        IN_HAND1,
        WAIT_HAND2,
        IN_HAND2,
        WAIT_KICK,
        IN_HAND3,
        DONE
    }

    private static boolean enabled;
    private static boolean finished;
    private static Stage stage = Stage.BUILD;
    private static long startTick = -1;
    private static ServerLevel level;
    private static TableDriver driver;
    private static Table table;
    /** 被关掉自动确认的那个假座位（33b 场景）。 */
    private static UUID target;
    /** 本次自测坐下的假座位（重跑同一个存档时，不把上一次的退款算进来）。 */
    private static final List<UUID> sessionMocks = new ArrayList<>();
    /** 它被踢走时的余额（对账用）。 */
    private static int targetWallet;
    /** 局中的 E1 快照只验一次。 */
    private static boolean midHandPersistChecked;
    private static final List<String> lines = new ArrayList<>();
    private static int checks;
    private static int failures;

    private ServerAutoTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        enabled = Files.exists(FLAG);
        if (!enabled) {
            return;
        }
        finished = false;
        stage = Stage.BUILD;
        startTick = -1;
        lines.clear();
        checks = 0;
        failures = 0;
        target = null;
        targetWallet = 0;
        log("启动：自动验收开始（工作目录有 .autotest-dev）");
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (!enabled || finished || event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        try {
            step(server);
        } catch (RuntimeException ex) {
            fail("自测异常：" + ex);
            ex.printStackTrace();
            finish(server);
        }
    }

    private static void step(MinecraftServer server) {
        level = server.overworld();
        long now = level.getGameTime();
        if (startTick < 0) {
            startTick = now;
        }
        if (now - startTick > DEADLINE_TICKS) {
            fail("超过时限 " + DEADLINE_TICKS + " tick 还没走完（stage=" + stage + "）");
            finish(server);
            return;
        }
        switch (stage) {
            case BUILD -> {
                if (now - startTick >= 20) {
                    build(level, now);
                }
            }
            case WAIT_HAND1 -> {
                if (table.handNumber() >= 1) {
                    check(driver.presenting(now), "第 1 局开局设了发牌门");
                    checkWire();
                    if (!midHandPersistChecked) {
                        midHandPersistChecked = true;
                        checkPersistMidHand();
                    }
                    stage = Stage.IN_HAND1;
                }
            }
            case IN_HAND1 -> {
                if (table.phase() == Table.Phase.SETTLING) {
                    afterHand(1);
                    stage = Stage.WAIT_HAND2;
                }
            }
            case WAIT_HAND2 -> {
                if (table.handNumber() >= 2) {
                    check(driver.presenting(now), "第 2 局开局设了发牌门");
                    stage = Stage.IN_HAND2;
                }
            }
            case IN_HAND2 -> {
                if (table.phase() == Table.Phase.SETTLING) {
                    afterHand(2);
                    pickTarget();
                    stage = Stage.WAIT_KICK;
                }
            }
            case WAIT_KICK -> {
                if (table.handNumber() >= 3) {
                    check(table.humanCount() == 3, "33b 把一个假座位踢下了桌（剩 3 人）");
                    check(table.mode() == Table.Mode.SCORE, "踢人之后整桌转只记分");
                    check(table.isScoreLocked(), "只记分是单向锁死");
                    int refund = ServerTables.devMockRefund(target);
                    check(refund == targetWallet,
                            "被踢的假座位退款 " + refund + " 钻（应等于离桌时余额 " + targetWallet + "）");
                    check(totalDiamonds() == 400, "踢人后总额仍守恒：" + totalDiamonds());
                    stage = Stage.IN_HAND3;
                }
            }
            case IN_HAND3 -> {
                if (table.phase() == Table.Phase.SETTLING) {
                    afterHand(3);
                    check(table.checkFailure() == null, "三局都没有不变量问题");
                    checkRestart();
                    stage = Stage.DONE;
                    finish(server);
                }
            }
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------

    private static void build(ServerLevel level, long now) {
        // 世界里如果早就有同一张桌子（同一个存档重跑），先拆干净
        if (ServerTables.table(level, TABLE_POS) != null) {
            ServerTables.unregister(level, TABLE_POS);
        }
        for (int dx = 0; dx < TableSize.STANDARD.side; dx++) {
            for (int dz = 0; dz < TableSize.STANDARD.side; dz++) {
                level.setBlockAndUpdate(TABLE_POS.offset(dx, 0, dz),
                        ModBlocks.TABLE.get().defaultBlockState()
                                .setValue(TableBlock.PART, TableSize.STANDARD.part(dx, dz)));
            }
        }
        // 别用 setBlock 的返回值：同一个存档重跑时"状态没变"也会返回 false，那不是失败
        boolean ok = true;
        for (int dx = 0; dx < TableSize.STANDARD.side; dx++) {
            for (int dz = 0; dz < TableSize.STANDARD.side; dz++) {
                var state = level.getBlockState(TABLE_POS.offset(dx, 0, dz));
                ok &= state.is(ModBlocks.TABLE.get())
                        && state.getValue(TableBlock.PART) == TableSize.STANDARD.part(dx, dz);
            }
        }
        check(ok, "16 块牌桌都放下去了");
        // 新旧桌紧挨着放。先拆旧桌远角，再从新桌子块拆除并恢复，防止按错进位数串桌。
        var block = ModBlocks.TABLE.get();
        BlockPos old = TABLE_POS.offset(4, 0, 0);
        for (int x=0; x<5; x++) for (int z=0; z<5; z++) {
            level.setBlockAndUpdate(old.offset(x,0,z), block.defaultBlockState()
                    .setValue(TableBlock.PART, TableSize.LEGACY.part(x,z)));
        }
        var corner = old.offset(4,0,4);
        check(TableBlock.masterPos(corner, level.getBlockState(corner)).equals(old), "旧桌角回推主块");
        level.removeBlock(corner, false);
        check(level.isEmptyBlock(old) && level.getBlockState(TABLE_POS.offset(3,0,3)).is(block), "拆旧桌不动新桌");
        level.removeBlock(TABLE_POS.offset(3,0,3), false);
        check(level.isEmptyBlock(TABLE_POS) && level.isEmptyBlock(TABLE_POS.offset(0,0,3)), "从新桌角拆除整桌");
        level.setBlockAndUpdate(TABLE_POS, block.defaultBlockState());
        block.setPlacedBy(level, TABLE_POS, block.defaultBlockState(), null, net.minecraft.world.item.ItemStack.EMPTY);
        check(level.getBlockState(TABLE_POS.offset(3,0,3)).is(block)
                && level.isEmptyBlock(old), "新桌实际放置只占 4×4");
        driver = ServerTables.driver(level, TABLE_POS);
        table = driver.table();
        check(table != null, "方块实体登记出了桌子");
        List<UUID> before = ServerTables.devMockIds();
        int added = ServerTables.mockSeatAt(level, ServerTables.ref(level, TABLE_POS),
                driver, 4, MOCK_AMOUNT);
        sessionMocks.clear();
        for (UUID id : ServerTables.devMockIds()) {
            if (!before.contains(id)) {
                sessionMocks.add(id);
            }
        }
        check(added == 4, "补了 4 个假座位（各 " + MOCK_AMOUNT + " 钻）");
        check(walletSum() == 400, "真钱桌总额 400（4 × " + MOCK_AMOUNT + "）");
        checkPersistBeforeHand();
        log("t=" + now + " 桌子放好并补 4 个假座位，等筹备期结束");
        stage = Stage.WAIT_HAND1;
    }

    // ------------------------------------------------------------------
    // 持久化（E1）：NBT 往返 + 局中快照
    // ------------------------------------------------------------------

    /** E1：开局前存一次、读回来逐项对 —— 座位 / 钱包 / 模式 / 庄家 / 局号 / 阶段。 */
    private static void checkPersistBeforeHand() {
        CompoundTag saved = TableNbt.save(Map.of(TABLE_POS, table));
        Table back = TableNbt.load(saved).get(TABLE_POS);
        check(back != null, "E1：NBT 往返读回一张桌");
        if (back == null) {
            return;
        }
        check(back.handNumber() == table.handNumber(), "E1：局号（" + back.handNumber() + "）");
        check(back.dealer() == table.dealer(), "E1：庄家（" + back.dealer() + "）");
        check(back.mode() == table.mode(), "E1：模式（" + back.mode() + "）");
        check(back.isScoreLocked() == table.isScoreLocked(), "E1：单向锁");
        check(back.phase() == table.phase(), "E1：阶段（" + back.phase() + "）");
        check(walletSumOf(back) == 400, "E1：四个假座位的钱包和 400");
        int humans = 0;
        for (Seat s : Seat.values()) {
            Table.Player p = back.player(s);
            if (p != null && p.human) {
                humans++;
            }
        }
        check(humans == 4, "E1：四个真人座位都回来了");
    }

    /**
     * E1：局中快照 —— 恢复只能"本局作废"，所以阶段落到 SETTLING、没有牌局、
     * 押注全额退回（钱守恒 400）。真要"局中续打"得走 replay，不走快照。
     */
    private static void checkPersistMidHand() {
        CompoundTag saved = TableNbt.save(Map.of(TABLE_POS, table));
        Table back = TableNbt.load(saved).get(TABLE_POS);
        check(back != null, "E1(局中)：NBT 往返读回一张桌");
        if (back == null) {
            return;
        }
        check(back.phase() == Table.Phase.SETTLING, "E1(局中)：恢复成本局作废（SETTLING）");
        check(back.game() == null, "E1(局中)：没有正在进行的牌局");
        check(back.handNumber() == table.handNumber(), "E1(局中)：局号不变");
        check(walletSumOf(back) == 400, "E1(局中)：押注退回，总额仍 400");
    }

    /**
     * E1：把"服务器重启"在同一个进程里重放一遍 —— 存档 → 清运行时 → 从 NBT 重建 → 再登记座位。
     *
     * <p>验的是 {@code restoreSeats} 那段接线（生产路径唯一没被离线自检覆盖的部分）：
     * 桌子还在、局号/模式/单向锁/余额都对、{@code SEATED} 重建成功。</p>
     */
    private static void checkRestart() {
        int moneyDown = walletSum();
        int hand = table.handNumber();
        Table.Mode mode = table.mode();
        boolean locked = table.isScoreLocked();
        Table before = table;
        UUID seated = null;
        for (UUID id : sessionMocks) {
            if (ServerTables.devIsSeated(id)) {
                seated = id;
                break;
            }
        }
        int seatedBefore = ServerTables.devSeatedCount();

        ServerTables.devReload(level);

        Table back = ServerTables.table(level, TABLE_POS);
        check(back != null, "E1(重启)：桌子从存档里回来了");
        if (back == null) {
            return;
        }
        check(back != before, "E1(重启)：是重新构造的对象（不是同一个引用）");
        check(back.handNumber() == hand, "E1(重启)：局号 " + back.handNumber());
        check(back.mode() == mode, "E1(重启)：模式 " + back.mode());
        check(back.isScoreLocked() == locked, "E1(重启)：单向锁");
        check(back.phase() == Table.Phase.SETTLING, "E1(重启)：局末状态（" + back.phase() + "）");
        check(walletSumOf(back) == moneyDown, "E1(重启)：桌上余额还是 " + moneyDown);
        check(ServerTables.devSeatedCount() == seatedBefore,
                "E1(重启)：座位登记重建（" + ServerTables.devSeatedCount() + " 个）");
        check(seated != null && ServerTables.devIsSeated(seated),
                "E1(重启)：假座位的 UUID 回到了登记表");
    }

    /** 每局结束时记一笔：结束原因、倍数、谁的庄、四个人余额之和。 */
    private static void afterHand(int hand) {
        GameState game = table.game();
        String reason = game == null ? "?" : String.valueOf(game.endReason());
        String extra = "";
        if (game != null && game.endReason() == GameState.EndReason.WIN) {
            extra = " " + game.winner() + " 和牌 ×" + game.winResult().multiplier
                    + (game.winFrom() == null ? " 自摸" : " 点炮 " + game.winFrom());
        }
        // 总额 = 还坐在桌上的人 + 已经退给假座位的钱（第 3 局开始前有一个人被 33b 踢走）
        int sum = totalDiamonds();
        check(table.checkFailure() == null, "第 " + hand + " 局没有不变量问题");
        check(sum == 400, "第 " + hand + " 局打完总额仍是 400（实际 " + sum + "）");
        if (hand <= 2) {
            check(table.mode() == Table.Mode.MONEY, "第 " + hand + " 局是真钱局");
        } else {
            check(table.mode() == Table.Mode.SCORE, "第 " + hand + " 局已是只记分局");
        }
        log("t=" + level.getGameTime() + " 第 " + hand + " 局结束：" + reason + extra
                + "，桌上余额和 " + walletSum() + " + 已退 " + (sum - walletSum()) + " = " + sum);
        checkSettlement(hand);
    }

    /**
     * D4：局末的结算数据（给结算面板用的那一份）。
     *
     * <p>它走公开视图的 NBT，所以要验三件事：数据在不在、算得对不对（净额和为零）、
     * 存读一圈之后还是不是同一个东西。</p>
     */
    private static void checkSettlement(int hand) {
        PublicTable view = PublicTable.of(table);
        PublicTable.Settlement s = view.settlement();
        check(s != null, "第 " + hand + " 局有结算数据（D4）");
        if (s == null) {
            return;
        }
        check(s.reason() == table.game().endReason(), "结算原因和对局一致");
        int netSum = 0;
        for (int i = 0; i < 4; i++) {
            netSum += s.net(i);
        }
        check(netSum == 0, "四家净额之和为 0（实际 " + netSum + "）");
        if (hand == 1) {
            boolean ok = true;
            for (Seat seat : Seat.values()) {
                Table.Player p = table.player(seat);
                ok &= p != null && p.wallet == MOCK_AMOUNT + s.net(seat.index());
            }
            check(ok, "第 1 局：每人余额 = 100 + 净额");
        }
        if (hand >= 3) {
            check(!s.money(), "第 3 局的结算标成只记分");
            boolean scores = true;
            for (Seat seat : Seat.values()) {
                scores &= s.scores()[seat.index()] == table.game().score(seat);
            }
            check(scores, "只记分局的得分抄对了");
        }
        PublicTable copy = PublicTable.load(view.save());
        PublicTable.Settlement c = copy.settlement();
        check(c != null && c.reason() == s.reason() && c.winner() == s.winner()
                        && c.multiplier() == s.multiplier() && c.money() == s.money()
                        && c.net(0) == s.net(0) && c.net(3) == s.net(3)
                        && c.names()[0].equals(s.names()[0]),
                "结算字段 NBT 往返");
    }

    /** 第 2 局结束后挑一个假座位，关掉它的自动确认 —— 30 秒后应被判离桌。 */
    private static void pickTarget() {
        List<UUID> ids = sessionMocks;
        if (ids.isEmpty()) {
            fail("没有假座位可以拿来测 33b");
            return;
        }
        target = ids.get(ids.size() - 1);
        Seat seat = table.seatOf(target);
        targetWallet = seat == null ? 0 : table.player(seat).wallet;
        ServerTables.devAuto(target, false);
        log("t=" + level.getGameTime() + " 关掉最后一个假座位的自动确认（余额 " + targetWallet
                + " 钻），等 33b 超时");
    }


    private static int walletSum() {
        return walletSumOf(table);
    }

    /** 某张桌上真人的钱包之和（E1 的往返对账用）。 */
    private static int walletSumOf(Table t) {
        int sum = 0;
        for (Seat s : Seat.values()) {
            Table.Player p = t.player(s);
            if (p != null && p.human) {
                sum += p.wallet;
            }
        }
        return sum;
    }

    /** 桌上余额 + 已经退掉的假座位余额 = 这一桌的总额（真钱桌应当恒为 400）。 */
    private static int totalDiamonds() {
        int sum = walletSum();
        for (UUID id : sessionMocks) {
            sum += ServerTables.devMockRefund(id);
        }
        return sum;
    }

    // ------------------------------------------------------------------
    // 线格式往返（以前一直缺的那一块）
    // ------------------------------------------------------------------

    /**
     * 公开视图的 NBT 往返 + 座位状态包的缓冲区往返。
     *
     * <p>这两条以前没有任何断言：{@code PublicTable.save/load} 只在"客户端收到方块实体更新"时
     * 才被执行，写错一个键名就要等到实机看不见牌才发现。它们需要 Minecraft 的 NBT / 缓冲区类，
     * 所以只能放在这个"在游戏里跑"的自测里。</p>
     */
    private static void checkWire() {
        PublicTable before = PublicTable.of(table);
        CompoundTag tag = before.save();
        PublicTable after = PublicTable.load(tag);
        check(after.handNumber() == before.handNumber(), "线格式：局号");
        check(after.dealer() == before.dealer(), "线格式：庄家");
        check(after.wall() == before.wall(), "线格式：牌墙剩余");
        check(after.wallTail() == before.wallTail(), "线格式：尾端消耗（C2）");
        check(after.dieA() == before.dieA() && after.dieB() == before.dieB(), "线格式：骰子");
        check(after.startSeat() == before.startSeat() && after.startStack() == before.startStack(),
                "线格式：开牌墩");
        boolean seats = true;
        for (int i = 0; i < 4 && seats; i++) {
            TableSnapshot.SeatState a = before.seats()[i];
            TableSnapshot.SeatState b = after.seats()[i];
            seats = a.handCount() == b.handCount() && a.hasDraw() == b.hasDraw()
                    && a.river().length == b.river().length
                    && a.melds().size() == b.melds().size();
        }
        check(seats, "线格式：四家的张数 / 牌河 / 副露");
        check(after.winnerSeat() == before.winnerSeat() && after.winTile() == before.winTile(),
                "线格式：胜负字段");

        for (Seat seat : Seat.values()) {
            var own = mahjong.mc.net.ClientboundHand.forSeat(TABLE_POS, table, seat);
            FriendlyByteBuf handBuf = new FriendlyByteBuf(Unpooled.buffer());
            mahjong.mc.net.ClientboundHand.encode(own, handBuf);
            var decoded = mahjong.mc.net.ClientboundHand.decode(handBuf);
            handBuf.release();
            check(decoded.session == table.session && decoded.seq == after.animSeq()
                    && decoded.handNumber == table.handNumber() && decoded.seat == seat.index()
                    && decoded.hasDraw == (seat == table.dealer())
                    && java.util.Arrays.equals(decoded.kinds, own.kinds)
                    && java.util.Arrays.deepEquals(decoded.melds, own.melds), "手牌包往返 " + seat);
        }
        ClientboundSeatState state = new ClientboundSeatState(TABLE_POS, 42L, 8L, 13, 7, 2, Table.Phase.RUNNING,
                false, GameState.Phase.SELF_ACTION, Table.Mode.MONEY, false, 123, 1,
                Table.Waiting.RESPONSE, 45, true, false, false, 66,
                List.of(new GameState.Option(GameState.ActionType.DISCARD, 5)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ClientboundSeatState.encode(state, buf);
        ClientboundSeatState copy = ClientboundSeatState.decode(buf);
        check(copy.seq == state.seq && copy.action == state.action && copy.session == state.session && copy.table.equals(state.table) && copy.handNumber == state.handNumber
                        && copy.seat == state.seat && copy.escrow == state.escrow
                        && copy.remainingTicks == state.remainingTicks
                        && copy.waitingSeat == state.waitingSeat
                        && copy.options.equals(state.options),
                "线格式：ClientboundSeatState 编解码往返");
    }

    // ------------------------------------------------------------------

    private static void check(boolean ok, String what) {
        checks++;
        if (ok) {
            lines.add("  OK   " + what);
        } else {
            failures++;
            lines.add("  [X]  " + what);
            MahjongMod.LOG.warn("[mahjong autotest] [X] {}", what);
        }
    }

    private static void fail(String why) {
        failures++;
        checks++;
        lines.add("  [X]  " + why);
        MahjongMod.LOG.warn("[mahjong autotest] [X] {}", why);
    }

    private static void log(String line) {
        lines.add(line);
        MahjongMod.LOG.info("[mahjong autotest] {}", line);
    }

    private static void finish(MinecraftServer server) {
        if (finished) {
            return;
        }
        finished = true;
        String result = failures == 0 ? "PASS" : "FAIL";
        lines.add("");
        lines.add("RESULT: " + result + "（" + checks + " 项检查，" + failures + " 失败）");
        String text = "mahjong 服务端自动验收（.autotest-dev）\n\n"
                + String.join("\n", lines) + "\n";
        try {
            Files.writeString(REPORT, text, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            MahjongMod.LOG.warn("[mahjong autotest] 写报告失败：{}", ex.toString());
        }
        MahjongMod.LOG.info("[mahjong autotest] RESULT: {}（{} 项检查，{} 失败）",
                result, checks, failures);
        log("报告已写到 " + REPORT.toAbsolutePath());
        // 停服：让 runServer 任务自己退出
        server.halt(false);
    }

}
