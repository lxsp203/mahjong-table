package mahjong.mc.block;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import mahjong.mc.MahjongMod;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.registry.ModBlocks;

/**
 * 牌桌的方块实体。
 *
 * <p>25 块各有一个，每块只负责画自己那一列（见 {@code TableRenderer}）。</p>
 *
 * <p>后面接管逻辑层时，这里会挂一个 {@code mahjong.game.Table} 实例，
 * 但规则判断一律不进这个类 —— 它只做"容器 + 持久化 + 同步"。</p>
 */
public class TableBlockEntity extends BlockEntity {

    /** 逻辑层还没接（阶段 5）：先用一个固定的中局演示局面。 */
    private static TableSnapshot demo;
    private static List<PlacedTile> demoTiles;

    /** 演示用的两颗骰子（1–6），及掷出的时刻。 */
    private static final java.util.Random RNG = new java.util.Random();
    /** 骰子滚多久（tick，按 20 tps 折算成秒）。 */
    private static final float ROLL_TICKS = 45f;
    private static int dieA = -1;
    private static int dieB;
    /** 掷出时刻（墙钟，纳秒）。用墙钟避免客户端补 tick 把动画瞬间跳过。 */
    private static long rolledAtNanos;
    /** 缓存：当前墙起点 / 墙上剩余张数对应的那套牌位置。 */
    private static int cacheSeat = -1;
    private static int cacheStack = -1;
    private static int cacheWall = -1;
    /** 发牌动画的起终点。 */
    private static List<DealPlan.Flight> flights;
    /** 调试：发牌阶段（0 未开始 / 1 进行中 / 2 结束）与最近一次的 tick 值。 */
    private static int dealPhase;
    public static float lastDealTicks;

    /** 演示局面的庄家（规则 27：首局东家做庄）。 */
    private static final int DEALER = 0;

    public TableBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.TABLE_BE.get(), pos, state);
    }

    /** 我是不是主块。 */
    public boolean isMaster() {
        BlockState state = getBlockState();
        return state.hasProperty(TableBlock.PART) && state.getValue(TableBlock.PART) == 0;
    }

    /** 主块的世界坐标。 */
    public BlockPos masterPos() {
        return TableBlock.masterPos(worldPosition, getBlockState());
    }

    /** 桌子在世界里的中心点（5×5 的正中）。渲染和布局都从这里算。 */
    public net.minecraft.world.phys.Vec3 tableCenter() {
        BlockPos m = masterPos();
        return new net.minecraft.world.phys.Vec3(m.getX() + 2.5, m.getY(), m.getZ() + 2.5);
    }

    // ------------------------------------------------------------------
    // 牌
    // ------------------------------------------------------------------

    /**
     * 本桌当前的牌局快照。
     *
     * <p><b>临时</b>：逻辑层还没接，先返回一个固定的中局演示局面，用来在游戏里看牌。
     * 阶段 5 换成"服务端推、客户端读"，脱敏规则见 {@link TableSnapshot}。</p>
     */
    public TableSnapshot snapshot() {
        if (demo == null) {
            demo = demoSnapshot();
        }
        return demo;
    }

    /** 渲染用：桌上所有牌的位置。按"快照 + 开牌墩 + 墙上还剩几张"缓存，变了才重算。 */
    public List<PlacedTile> tiles() {
        ensureRolled();
        int seat = wallStartSeat();
        int stack = wallStartStack();
        int wallNow = wallCountNow();
        // 一个缓存键管住三样东西：开牌墩、墙上张数（发牌动画期间每 tick 都在变）
        if (demoTiles == null || cacheSeat != seat || cacheStack != stack || cacheWall != wallNow) {
            TableSnapshot s = snapshot();
            demoTiles = Layout.layout(
                    new TableSnapshot(s.seats(), wallNow, s.viewerSeat(), s.viewerHand()), seat, stack);
            flights = DealPlan.build(s, seat, stack, DEALER);
            cacheSeat = seat;
            cacheStack = stack;
            cacheWall = wallNow;
        }
        return demoTiles;
    }

    /**
     * 现在墙上还剩几张。
     *
     * <p>发牌动画每飞出一张，墙上就该少一张 —— 否则缺口不会跟着长出来，而飞出去的牌
     * 又是从墙上起飞的，会变成"凭空出现"。飞完 53 张之后就等于快照里的张数。</p>
     */
    private int wallCountNow() {
        int finalCount = snapshot().wallRemaining();
        float ticks = dealTicks(0f);
        if (ticks <= 0f || ticks >= DealPlan.TOTAL_TICKS) {
            return finalCount;
        }
        // 第 i 张牌在 ticks >= i 时起飞（见 TableRenderer.drawFlights 的 local 计算）
        int off = Math.min(DealPlan.DEALT, (int) ticks + 1);
        return finalCount + (DealPlan.DEALT - off);
    }

    /** 发牌动画：53 张牌从墙到手的起终点。 */
    public List<DealPlan.Flight> dealFlights() {
        tiles();
        return flights;
    }

    /**
     * 发牌动画跑了多少 tick（负数 = 还没开始）。骰子停稳之后才发牌。
     *
     * <p>用<b>墙钟时间</b>而不是 {@code level.getGameTime()}：客户端刚进世界时会一次性
     * 补几百 tick，用游戏时间会让动画瞬间跳到结尾。墙钟也不受暂停影响。</p>
     */
    public float dealTicks(float partialTick) {
        if (level == null) {
            return DealPlan.TOTAL_TICKS;
        }
        ensureRolled();
        float sec = (System.nanoTime() - rolledAtNanos) / 1e9f;
        lastDealTicks = sec * 20f - ROLL_TICKS;
        int ph = lastDealTicks < 0 ? 0 : (lastDealTicks < DealPlan.TOTAL_TICKS ? 1 : 2);
        if (ph != dealPhase) {
            dealPhase = ph;
            MahjongMod.LOG.info("[mahjong] deal phase {} at ticks={}", ph, lastDealTicks);
        }
        return lastDealTicks;
    }

    // ------------------------------------------------------------------
    // 骰子 / 开牌墩（B1：纯表现层，逻辑层接进来之前先用演示值）
    // ------------------------------------------------------------------

    public int dieA() {
        ensureRolled();
        return dieA;
    }

    public int dieB() {
        ensureRolled();
        return dieB;
    }

    /** 两颗骰子的点数和 p（2–12）。 */
    public int diceSum() {
        ensureRolled();
        return dieA + dieB;
    }

    /** 开牌墩在谁面前：从庄家起沿上家方向数 p 家（庄家算第 1 家）。 */
    public int wallStartSeat() {
        return Math.floorMod(DEALER - (diceSum() - 1), 4);
    }

    /** 开牌墩：从那面墙的右端数 p 墩（0 起）。一面墙 17 墩，p ≤ 12 不会绕圈。 */
    public int wallStartStack() {
        return (diceSum() - 1) % TableGeom.WALL_STACKS_PER_SIDE;
    }

    /** 骰子滚动进度：0 = 刚掷出，1 = 停稳。 */
    public float rollProgress(float partialTick) {
        if (level == null) {
            return 1f;
        }
        ensureRolled();
        float sec = (System.nanoTime() - rolledAtNanos) / 1e9f;
        return Math.max(0f, Math.min(1f, sec * 20f / ROLL_TICKS));
    }

    private void ensureRolled() {
        if (dieA > 0) {
            return;
        }
        dieA = 1 + RNG.nextInt(6);
        dieB = 1 + RNG.nextInt(6);
        rolledAtNanos = System.nanoTime();
        if (level != null) {
            MahjongMod.LOG.info("[mahjong] dice {} + {} = {}", dieA, dieB, dieA + dieB);
        }
    }

    /** 开发用：重掷骰子并清掉牌位置缓存（截图钩子重搭场景时调用）。 */
    public static void resetDice() {
        dieA = -1;
        dieB = 0;
        demoTiles = null;
        flights = null;
        cacheSeat = -1;
        cacheStack = -1;
        cacheWall = -1;
        dealPhase = 0;
    }

    /** 开局演示局面：136 张全在桌上（庄 14 / 闲 13 / 牌墙 83）。 */
    private static TableSnapshot demoSnapshot() {
        int[] myHand = {0, 1, 2, 3, 4, 5, 6, 7, 9, 9, 11, 13, 17, 20};
        return new TableSnapshot(
                new TableSnapshot.SeatState[] {
                        new TableSnapshot.SeatState(14, List.of(), new int[0]),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13),
                        TableSnapshot.SeatState.plain(13)},
                83, 0, myHand);
    }
}
