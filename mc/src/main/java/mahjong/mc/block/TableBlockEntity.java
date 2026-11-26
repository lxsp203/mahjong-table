package mahjong.mc.block;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import mahjong.ai.AiView;
import mahjong.ai.Difficulty;
import mahjong.ai.MahjongAI;
import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.GameState.Option;
import mahjong.mc.MahjongMod;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.link.SnapshotLink;
import mahjong.mc.registry.ModBlocks;

/**
 * 牌桌的方块实体。
 *
 * <p>25 块各有一个，每块只负责画自己那一列（见 {@code TableRenderer}）。</p>
 *
 * <h2>B0：客户端跑一局真牌</h2>
 *
 * <p>逻辑层第一次真正被驱动起来：四个座位全由 {@link MahjongAI} 顶着，
 * 每 {@value #STEP_TICKS} tick 推进一步，每步之后用 {@link SnapshotLink} 把
 * {@link GameState} 翻成快照、交给 {@link Layout} 画出来。</p>
 *
 * <p><b>这一层是临时驱动</b>，只为了"不用写网络就能看见它在动"：</p>
 * <ul>
 *   <li>状态挂在 {@code static} 上 —— 一个客户端只跑一桌，世界里放两张桌子会互相踩。B1 改成
 *       "按主块坐标注册 + 服务端权威"。</li>
 *   <li>只在客户端 tick（{@code level.isClientSide}）—— 单人时服务端那份不推进，避免两边各跑一局。
 *       联机时必须搬到服务端，否则每个人看到的牌局都不一样。</li>
 *   <li>没有入座、没有动作输入、没有超时 —— 玩家在这一步是观众。</li>
 * </ul>
 *
 * <p>规则判断一行都不在这里：这个类只做"推进、缓存、翻译"。</p>
 */
public class TableBlockEntity extends BlockEntity {

    /** 两步之间隔多少 tick（20 tps 下约 0.4 秒一步；一局 50~90 步 ≈ 20~40 秒）。 */
    private static final int STEP_TICKS = 8;
    /** 一局结束后隔多少 tick 开下一局。 */
    private static final int NEXT_HAND_DELAY = 60;
    /** 骰子滚多久（tick，按 20 tps 折算成秒）。 */
    private static final float ROLL_TICKS = 45f;
    /** 演示局面的庄家（规则 27：首局东家做庄）。 */
    private static final int DEALER = 0;

    // ------------------------------------------------------------------
    // B0 的临时状态：全客户端共享一份
    // ------------------------------------------------------------------

    private static final java.util.Random RNG = new java.util.Random();
    /** 当前这一局。 */
    private static GameState game;
    /** 四个座位的人机。 */
    private static MahjongAI[] bots;
    private static int handNumber;
    /** 每次状态变化 +1，给渲染缓存当键。 */
    private static int version;
    /** 上一次推进的 tick。 */
    private static long lastStepAt;
    /** 这一局结束之后，什么时候开下一局。 */
    private static long nextHandAt;

    // ------------------------------------------------------------------
    // 骰子 / 开牌墩
    // ------------------------------------------------------------------

    private static int dieA = -1;
    private static int dieB;
    /** 掷出时刻（墙钟，纳秒）。用墙钟避免客户端补 tick 把动画瞬间跳过。 */
    private static long rolledAtNanos;

    // ------------------------------------------------------------------
    // 缓存（viewer + 版本 + 开牌墩 + 墙上张数）
    // ------------------------------------------------------------------

    private static TableSnapshot cachedSnapshot;
    private static int cachedSnapshotKey = -1;
    private static List<PlacedTile> cachedTiles;
    private static List<DealPlan.Flight> cachedFlights;
    private static int cacheViewer = -1;
    private static int cacheVersion = -1;
    private static int cacheWall = -1;
    private static int cacheSeat = -1;
    private static int cacheStack = -1;

    /** 调试：发牌阶段（0 未开始 / 1 进行中 / 2 结束）与最近一次的 tick 值。 */
    private static int dealPhase;
    public static float lastDealTicks;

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
    // 推进（B0 的临时驱动）
    // ------------------------------------------------------------------

    /**
     * 每 tick 一次（由 {@code TableBlock.getTicker} 挂上）。
     *
     * <p>三条闸门，顺序不能换：① 只在客户端、只在主块；② 发牌动画没放完不动；
     * ③ 每 {@value #STEP_TICKS} tick 最多走一步 —— 一次 {@code Table.pump()} 会连做十几步
     * （每步约 1 ms），全塞进一个 tick 会掉帧。</p>
     */
    public void tick() {
        if (level == null || !level.isClientSide || !isMaster()) {
            return;
        }
        ensureRolled();
        long now = level.getGameTime();
        if (game == null) {
            startHand(now);
            return;
        }
        // 1. 发牌动画还没放完
        if (dealTicks(0f) < DealPlan.TOTAL_TICKS) {
            return;
        }
        // 2. 这一局结束了，等一会儿开下一局
        if (game.phase() == GameState.Phase.ENDED) {
            if (now >= nextHandAt) {
                startHand(now);
            }
            return;
        }
        // 3. 节流
        if (now - lastStepAt < STEP_TICKS) {
            return;
        }
        lastStepAt = now;

        Seat actor = game.actor();
        if (actor == null) {
            return;
        }
        Option o = bots[actor.index()].decide(AiView.of(game, actor));
        game.act(actor, o.type, o.kind);
        version++;
        if (game.checkFailure() != null) {
            // A10：不变量被破坏时作废本局，不崩渲染线程；但必须喊出来，否则等于静默丢局
            MahjongMod.LOG.warn("[mahjong] 牌局自检发现问题：{}", game.checkFailure());
        }

        if (game.phase() == GameState.Phase.ENDED) {
            nextHandAt = now + NEXT_HAND_DELAY;
            MahjongMod.LOG.info("[mahjong] 第 {} 局结束：{}", handNumber,
                    game.endReason() == GameState.EndReason.WIN
                            ? game.winner() + " 和牌 ×" + game.winResult().multiplier
                            : "流局");
        }
    }

    /** 开一局新的：四个座位都是人机，重新掷骰子，发牌动画重放。 */
    private static void startHand(long now) {
        handNumber++;
        version++;
        game = new GameState(Seat.EAST, 20260101L + handNumber * 7919L, false);
        // A10：演示驱动也不该被一条断言带走（与 Table.startHand 一致）
        game.setFailFast(false);
        game.start();
        bots = new MahjongAI[4];
        for (Seat s : Seat.values()) {
            bots[s.index()] = new MahjongAI(s, Difficulty.HIGH, new MahjongAI.Config(24, true),
                    new java.util.Random(s.index() * 31L + handNumber));
        }
        // 每局重掷骰子 + 重放发牌动画
        dieA = -1;
        rolledAtNanos = 0L;
        lastStepAt = now;
        nextHandAt = Long.MAX_VALUE;
        MahjongMod.LOG.info("[mahjong] 第 {} 局开始（客户端演示，4 个人机）", handNumber);
    }

    // ------------------------------------------------------------------
    // 给渲染层用
    // ------------------------------------------------------------------

    /** 观看者看到的快照（按 viewer 生成：别人的暗牌只有张数、暗杠是 -1）。 */
    public TableSnapshot snapshotFor(Seat viewer) {
        if (game == null) {
            return TableSnapshot.initial(DEALER);
        }
        int key = (version << 8) | viewer.index();
        if (cachedSnapshot == null || cachedSnapshotKey != key) {
            cachedSnapshot = SnapshotLink.of(game, viewer);
            cachedSnapshotKey = key;
        }
        return cachedSnapshot;
    }

    /** 观看者看到的牌位。缓存键里含 version，所以牌局一变就重算。 */
    public List<PlacedTile> tilesFor(Seat viewer) {
        ensureRolled();
        int seat = wallStartSeat();
        int stack = wallStartStack();
        int wall = wallCountNow();
        if (cachedTiles == null || cacheViewer != viewer.index() || cacheVersion != version
                || cacheWall != wall || cacheSeat != seat || cacheStack != stack) {
            TableSnapshot snap = withWall(snapshotFor(viewer), wall);
            cachedTiles = Layout.layout(snap, seat, stack);
            cachedFlights = DealPlan.build(snapshotFor(viewer), seat, stack, DEALER);
            cacheViewer = viewer.index();
            cacheVersion = version;
            cacheWall = wall;
            cacheSeat = seat;
            cacheStack = stack;
        }
        return cachedTiles;
    }

    /** 发牌动画：53 张牌从墙到手的起终点。 */
    public List<DealPlan.Flight> dealFlights(Seat viewer) {
        tilesFor(viewer);
        return cachedFlights;
    }

    /** 把快照里的牌墙张数换掉（发牌动画期间墙上还没空出来）。 */
    private static TableSnapshot withWall(TableSnapshot s, int wall) {
        return new TableSnapshot(s.seats(), wall, s.viewerSeat(), s.viewerHand());
    }

    /**
     * 现在墙上还剩几张。
     *
     * <p>发牌动画每飞出一张，墙上就该少一张 —— 否则缺口不会跟着长出来，而飞出去的牌
     * 又是从墙上起飞的，会变成"凭空出现"。飞完 53 张之后就等于逻辑层真实的剩余张数。</p>
     */
    private int wallCountNow() {
        int finalCount = game == null ? 0 : game.wall().remaining();
        float ticks = dealTicks(0f);
        if (ticks <= 0f || ticks >= DealPlan.TOTAL_TICKS) {
            return finalCount;
        }
        int off = Math.min(DealPlan.DEALT, (int) ticks + 1);
        return finalCount + (DealPlan.DEALT - off);
    }

    // ------------------------------------------------------------------
    // 骰子 / 开牌墩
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
        return (diceSum() - 1) % 17;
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

    private static void ensureRolled() {
        if (dieA > 0) {
            return;
        }
        dieA = 1 + RNG.nextInt(6);
        dieB = 1 + RNG.nextInt(6);
        rolledAtNanos = System.nanoTime();
    }

    /** 开发用：重掷骰子、重来一局，并清掉缓存（截图钩子重搭场景时调用）。 */
    public static void resetDice() {
        dieA = -1;
        dieB = 0;
        rolledAtNanos = 0L;
        game = null;
        bots = null;
        version++;
        cachedSnapshot = null;
        cachedSnapshotKey = -1;
        cachedTiles = null;
        cachedFlights = null;
        cacheViewer = -1;
        cacheVersion = -1;
        cacheWall = -1;
        cacheSeat = -1;
        cacheStack = -1;
        dealPhase = 0;
        nextHandAt = Long.MAX_VALUE;
    }

    /** 当前局（调试/测试用；B1 会换成服务端持有的实例）。 */
    public static GameState game() {
        return game;
    }
}
