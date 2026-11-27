package mahjong.mc.block;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import mahjong.core.Seat;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.wire.PublicTable;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.server.ServerTables;

/**
 * 牌桌的方块实体。
 *
 * <p>25 块各有一个，每块只负责画自己那一列（见 {@code TableRenderer}）。</p>
 *
 * <h2>B1.1：从"客户端跑牌局"改成"服务端权威 + 渲染句柄"</h2>
 *
 * <p>以前牌局挂在 {@code static} 字段上、只在客户端 tick —— 一张世界只能有一桌，联机时
 * 每个人各跑一局。现在：</p>
 *
 * <ul>
 *   <li><b>状态</b>在服务端 {@link mahjong.mc.server.TableStore}（键 = 主块坐标），
 *       方块实体不再持有 {@code GameState}；</li>
 *   <li><b>推进</b>由 {@link ServerTables} 在每个 level tick 里按节拍调 {@code Table.step()}；</li>
 *   <li><b>同步</b>走原版的方块实体 update tag：主块把 {@link PublicTable}（公开视图）编成 NBT
 *       广播，客户端按主块坐标缓存再画。</li>
 * </ul>
 *
 * <p><b>这一版看不到自己的手牌</b>：公开视图里没有牌面，{@link PublicTable#snapshot()} 的
 * {@code viewerHand} 是 {@code null} —— 于是 136 张牌里除了牌河/副露，手牌全是牌背。
 * 自己那 13 张要等 B1.3 的 per-player 包。</p>
 */
public class TableBlockEntity extends BlockEntity {

    /** 服务端每几 tick 看一次版本号（真正发不发由版本号决定）。 */
    private static final int VIEW_TICKS = 4;
    /** 骰子滚多久（tick）—— 和 {@link DealPlan#ROLL_TICKS} 同一个数，别各写一份。 */
    private static final float ROLL_TICKS = DealPlan.ROLL_TICKS;

    /** 客户端缓存：**按主块坐标分开**，所以两张桌子互不干扰。 */
    private static final Map<BlockPos, View> VIEWS = new HashMap<>();

    /** 调试：发牌动画当前跑到第几 tick。 */
    public static float lastDealTicks;

    /** 一张桌子在客户端的全部派生数据（快照 / 牌位 / 发牌动画 / 计时）。 */
    private static final class View {
        PublicTable table;
        TableSnapshot snap;
        List<PlacedTile> tiles;
        List<DealPlan.Flight> flights;
        int tilesViewer = -1;
        int tilesWall = -1;
        long dealStartNanos;
        int handNumber;
    }

    /** 服务端：上次广播的版本号。 */
    private int lastSentVersion = Integer.MIN_VALUE;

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
    public Vec3 tableCenter() {
        BlockPos m = masterPos();
        return new Vec3(m.getX() + 2.5, m.getY(), m.getZ() + 2.5);
    }

    // ------------------------------------------------------------------
    // 服务端
    // ------------------------------------------------------------------

    /**
     * 放桌 / 区块加载都会走到这里：登记到服务端的表集合。
     *
     * <p>放在 {@code onLoad} 而不是 {@code setPlacedBy}，是为了让"读档后重新进世界"
     * 也自动登记（B1.1 的 NBT 还是空的，重启后是一张新桌）。</p>
     */
    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide && isMaster()) {
            ServerTables.register((ServerLevel) level, worldPosition);
        }
    }

    /** 服务端每 tick 一次：版本变了就广播公开视图。 */
    public void tick() {
        if (level == null || level.isClientSide || !isMaster()) {
            return;
        }
        if (level.getGameTime() % VIEW_TICKS != 0) {
            return;
        }
        var table = ServerTables.table(level, worldPosition);
        if (table == null || table.version() == lastSentVersion) {
            return;
        }
        lastSentVersion = table.version();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = super.getUpdateTag();
        if (level != null && !level.isClientSide) {
            var table = ServerTables.table(level, worldPosition);
            if (table != null) {
                tag.put("view", PublicTable.of(table).save());
            }
        }
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /** 客户端：收到公开视图 → 缓存 → 需要时重放开牌动画。 */
    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (level != null && level.isClientSide && tag.contains("view")) {
            applyView(masterPos(), PublicTable.load(tag.getCompound("view")));
        }
    }

    private static void applyView(BlockPos master, PublicTable incoming) {
        View view = VIEWS.computeIfAbsent(master, p -> new View());
        if (view.handNumber != incoming.handNumber()) {
            // 已经看过这张桌子（view.table != null）才算"换局"，要播发牌动画；
            // 刚进世界第一次收到，直接摆好，不补放动画。
            if (view.table != null) {
                view.dealStartNanos = System.nanoTime();
            }
            view.handNumber = incoming.handNumber();
        }
        view.table = incoming;
        view.snap = incoming.snapshot();
        view.tiles = null;
        view.flights = null;
    }

    /**
     * 客户端缓存里的公开视图（开发钩子 / 调试用）；还没收到过就返回 {@code null}。
     *
     * @param master 主块坐标
     */
    public static PublicTable view(BlockPos master) {
        View view = VIEWS.get(master);
        return view == null ? null : view.table;
    }

    // ------------------------------------------------------------------
    // 给渲染层用
    // ------------------------------------------------------------------

    /** 观看者看到的快照（B1.1 里没有自己的手牌，见类注释）。 */
    public TableSnapshot snapshotFor(Seat viewer) {
        View view = VIEWS.get(masterPos());
        if (view == null) {
            return TableSnapshot.initial(0);
        }
        return withWall(view.snap, wallCountNow(view));
    }

    /** 观看者看到的牌位。缓存键含"牌墙张数"，所以发牌动画期间会逐帧重算。 */
    public List<PlacedTile> tilesFor(Seat viewer) {
        View view = VIEWS.get(masterPos());
        if (view == null) {
            return List.of();
        }
        int wall = wallCountNow(view);
        if (view.tiles == null || view.tilesViewer != viewer.index() || view.tilesWall != wall) {
            TableSnapshot snap = withWall(view.snap, wall);
            view.tiles = Layout.layout(snap, view.table.startSeat(), view.table.startStack());
            view.flights = DealPlan.build(snap, view.table.startSeat(), view.table.startStack(),
                    view.table.dealer().index());
            view.tilesViewer = viewer.index();
            view.tilesWall = wall;
        }
        return view.tiles;
    }

    /** 发牌动画：53 张牌从墙到手的起终点。 */
    public List<DealPlan.Flight> dealFlights(Seat viewer) {
        tilesFor(viewer);
        View view = VIEWS.get(masterPos());
        return view == null || view.flights == null ? List.of() : view.flights;
    }

    /**
     * 发牌动画跑了多少 tick（负数 = 还没开始，>= {@link DealPlan#TOTAL_TICKS} = 已放完）。
     *
     * <p>用<b>墙钟</b>而不是 {@code level.getGameTime()}：客户端刚进世界会一次性补几百 tick，
     * 用游戏时间会让动画瞬间跳到结尾（坑 #28）。</p>
     */
    public float dealTicks(float partialTick) {
        View view = VIEWS.get(masterPos());
        lastDealTicks = view == null ? DealPlan.TOTAL_TICKS : dealTicksOf(view);
        return lastDealTicks;
    }

    /** 骰子滚动进度：0 = 刚掷出，1 = 停稳。 */
    public float rollProgress(float partialTick) {
        View view = VIEWS.get(masterPos());
        if (view == null || view.dealStartNanos == 0L) {
            return 1f;
        }
        float sec = (System.nanoTime() - view.dealStartNanos) / 1e9f;
        return Math.max(0f, Math.min(1f, sec * 20f / ROLL_TICKS));
    }

    public int dieA() {
        View view = VIEWS.get(masterPos());
        return view == null ? 1 : view.table.dieA();
    }

    public int dieB() {
        View view = VIEWS.get(masterPos());
        return view == null ? 1 : view.table.dieB();
    }

    public int diceSum() {
        return dieA() + dieB();
    }

    // ------------------------------------------------------------------
    // 派生量
    // ------------------------------------------------------------------

    private static float dealTicksOf(View view) {
        if (view.dealStartNanos == 0L) {
            return DealPlan.TOTAL_TICKS;
        }
        float sec = (System.nanoTime() - view.dealStartNanos) / 1e9f;
        return sec * 20f - ROLL_TICKS;
    }

    /**
     * 现在墙上还剩几张。
     *
     * <p>发牌动画每飞出一张，墙上就该少一张 —— 否则缺口不会跟着长出来。飞完 53 张之后
     * 就等于服务端视图里的真实剩余张数。</p>
     */
    private static int wallCountNow(View view) {
        int finalCount = view.table.wall();
        float ticks = dealTicksOf(view);
        if (ticks <= 0f || ticks >= DealPlan.TOTAL_TICKS) {
            return finalCount;
        }
        int off = Math.min(DealPlan.DEALT, (int) ticks + 1);
        return finalCount + (DealPlan.DEALT - off);
    }

    private static TableSnapshot withWall(TableSnapshot s, int wall) {
        return new TableSnapshot(s.seats(), wall, s.viewerSeat(), s.viewerHand());
    }
}
