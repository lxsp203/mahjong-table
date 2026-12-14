package mahjong.mc.block;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import mahjong.mc.layout.TableStyle;
import mahjong.mc.layout.TableSize;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.anim.Animator;
import mahjong.mc.anim.Fade;
import mahjong.mc.anim.Frame;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.layout.ViewSeat;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientboundHand;
import mahjong.mc.net.ModNetwork;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.server.ServerTables;
import mahjong.mc.wire.PublicTable;

/**
 * 牌桌的方块实体。
 *
 * <p>每块各有一个，每块只负责画自己那一列（见 {@code TableRenderer}）。</p>
 *
 * <h2>B1.1 / B1.3：服务端权威 + 渲染句柄</h2>
 *
 * <ul>
 *   <li><b>状态</b>在服务端 {@link mahjong.mc.server.TableStore}（键 = 主块坐标），
 *       方块实体不持有 {@code GameState}；</li>
 *   <li><b>推进</b>由 {@link ServerTables} 在每个 level tick 里按节拍调 {@code Table.step()}；</li>
 *   <li><b>公开视图</b>走原版方块实体 update tag（{@link PublicTable}）；</li>
 *   <li><b>自己的手牌</b>走 per-player 包（{@link ClientboundHand}），只发给当事人 ——
 *       所以 {@link ClientHands} 里永远只有"我"这一份牌面。</li>
 * </ul>
 *
 * <p>坐在哪一家由 {@link ViewSeat} 按站位算（B1.4 接上入座后换成真实座位）；
 * 没有手牌包的人（旁观者）看到的是全牌背。</p>
 */
public class TableBlockEntity extends BlockEntity {

    /** 骰子滚多久（tick）—— 和 {@link DealPlan#ROLL_TICKS} 同一个数，别各写一份。 */
    private static final float ROLL_TICKS = DealPlan.ROLL_TICKS;
    /** 手牌包发给多远以内的玩家。 */
    private static final int HAND_RADIUS = 64;

    /** 开发钩子：工作目录放一个 {@code .anim-log}，每秒在日志里打一行动画状态。 */
    private static final java.nio.file.Path ANIM_LOG =
            java.nio.file.Path.of(".anim-log");
    private static long animLogAt;

    /** 客户端缓存：**按主块坐标分开**，所以两张桌子互不干扰。 */
    private static final Map<BlockPos, View> VIEWS = new HashMap<>();

    /** 调试：发牌动画当前跑到第几 tick。 */
    public static float lastDealTicks;

    /** 一张桌子在客户端的全部派生数据（快照 / 牌位 / 发牌动画 / 计时）。 */
    private static final class View {
        long session;
        PublicTable table;
        TableSnapshot snap;
        List<PlacedTile> tiles;
        List<DealPlan.Flight> flights;
        int tilesWall = -1;
        int tilesSeat = -99;
        int tilesHand = -1;
        boolean dirty = true;
        long dealStartNanos;
        int handNumber;
        /** C1：流局淡出的起点（{@code 0} = 没在淡出）。 */
        long drawFadeAtNanos;
        /** C1：事件驱动的牌动画。 */
        final Animator animator = new Animator();
        /** 每帧只算一次（同桌所有方块实体共用）。 */
        Frame frame = Frame.empty(0);
    }

    // 外观属于桌子本身。仅主块持久化，不随开局、清桌或玩家离座重置。
    private TableStyle style = TableStyle.LOCAL;

    public TableStyle style() {
        return style;
    }

    public void setStyle(TableStyle next) {
        if (!(level instanceof ServerLevel server) || !isMaster() || !next.valid() || next.equals(style)) return;
        style = next;
        setChanged();
        server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    private void writeStyle(CompoundTag tag) {
        if (isMaster() && !style.equals(TableStyle.LOCAL)) {
            tag.putString("TableFinish", style.table());
            tag.putString("TileFinish", style.tile());
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        writeStyle(tag);
    }

    /** 服务端：上次广播的版本号。 */
    private int lastSentVersion = Integer.MIN_VALUE;

    public TableBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.TABLE_BE.get(), pos, state);
    }

    /** 我是不是主块。 */
    public boolean isMaster() {
        BlockState state = getBlockState();
        return state.hasProperty(TableBlock.PART) && state.getValue(TableBlock.PART) == size().first;
    }

    /** 主块的世界坐标。 */
    public BlockPos masterPos() {
        return TableBlock.masterPos(worldPosition, getBlockState());
    }

    public TableSize size() {
        return TableBlock.size(getBlockState());
    }

    /** 整桌中心在地面上的投影。 */
    public Vec3 tableCenter() {
        BlockPos m = masterPos();
        return new Vec3(m.getX() + size().half, m.getY(), m.getZ() + size().half);
    }

    /**
     * 渲染包围盒放大到整张桌子。
     *
     * <p>默认是"自己那一格"，于是站在桌边低头看的时候，主块所在的区块段一出视锥，
     * 地面阴影（只由主块画）就会突然消失。整张桌子是一个整体，任何一块可见就都该画。</p>
     */
    @Override
    public net.minecraft.world.phys.AABB getRenderBoundingBox() {
        BlockPos m = masterPos();
        return new net.minecraft.world.phys.AABB(
                m.getX() - 1.2, m.getY() - 0.4, m.getZ() - 1.2,
                m.getX() + size().side + 1.2, m.getY() + 1.6, m.getZ() + size().side + 1.2);
    }

    // ------------------------------------------------------------------
    // 服务端
    // ------------------------------------------------------------------

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide && isMaster()) {
            ServerTables.register((ServerLevel) level, worldPosition);
        }
    }

    /** 服务端每 tick 一次：版本变了就广播公开视图 + 给每个玩家发他自己的手牌。 */
    public void tick() {
        if (level == null || level.isClientSide || !isMaster()) {
            return;
        }
        Table table = ServerTables.table(level, worldPosition);
        if (table == null || table.version() == lastSentVersion) {
            return;
        }
        lastSentVersion = table.version();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        sendHands(table);
    }

    /**
     * 只发"**你坐的那个座位**"的牌面。
     *
     * <p>以前是按"你站在桌子哪一侧"算的 —— 于是旁观者站在东边就能收到东家的牌，
     * 绕一圈能看四家（B1.4 之后这就是个实打实的漏洞）。现在只认座位：
     * 没坐下的人一张都收不到，坐下的人只收到自己那一份。</p>
     */
    private void sendHands(Table table) {
        GameState game = table.game();
        if (game == null || !(level instanceof ServerLevel server)) {
            return;
        }
        for (ServerPlayer player : ServerTables.seatedAt(server, worldPosition)) {
            Seat seat = table.seatOf(player.getUUID());
            if (seat == null) {
                continue;
            }
            if (player.level() != level) continue;
            ClientboundHand msg = ClientboundHand.forSeat(worldPosition, table, seat);
            ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = super.getUpdateTag();
        writeStyle(tag);
        if (level != null && !level.isClientSide) {
            Table table = ServerTables.table(level, worldPosition);
            if (table != null) {
                tag.putLong("session", table.session);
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
        if (isMaster()) {
            TableStyle saved = new TableStyle(tag.getString("TableFinish"), tag.getString("TileFinish"));
            style = saved.valid() ? saved : TableStyle.LOCAL;
        }
        if (level != null && level.isClientSide && tag.contains("view")) {
            applyView(masterPos(), tag.getLong("session"), PublicTable.load(tag.getCompound("view")));
        }
    }

    private static void applyView(BlockPos master, long session, PublicTable incoming) {
        View view = VIEWS.get(master);
        if (view == null || view.session != session) {
            view = new View();
            view.session = session;
            VIEWS.put(master, view);
        }
        if (view.table != null && incoming.animSeq() < view.table.animSeq()) return;
        if (view.handNumber != incoming.handNumber()) {
            // 已经看过这张桌子（view.table != null）才算"换局"，要播发牌动画；
            // 刚进世界第一次收到，直接摆好，不补放动画。
            if (view.table != null && incoming.handNumber() > 0 && incoming.phase() != GameState.Phase.ENDED) {
                view.dealStartNanos = System.nanoTime();
            }
            view.handNumber = incoming.handNumber();
        }
        view.table = incoming;
        view.snap = incoming.snapshot();
        view.dirty = true;
        view.flights = null;
        // C1：流局从"收到这条视图"开始计时淡出；换局 / 和牌 / 中止都复位。
        boolean draw = incoming.settlement() != null
                && incoming.settlement().reason() == GameState.EndReason.DRAW;
        if (draw) {
            if (view.drawFadeAtNanos == 0L) {
                view.drawFadeAtNanos = System.nanoTime();
            }
        } else {
            view.drawFadeAtNanos = 0L;
        }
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

    /** 断开连接时清掉按坐标缓存的视图（B1.8：换服/换世界后别拿旧数据画）。 */
    public static void clearClientCache() {
        VIEWS.clear();
    }

    // ------------------------------------------------------------------
    // 给渲染层用（客户端）
    // ------------------------------------------------------------------

    /**
     * 我坐哪一家：有手牌包就用包里的座位，否则 -1（旁观者 → 全牌背）。
     */
    private ClientHands.View currentHand() {
        View v = VIEWS.get(masterPos());
        ClientHands.View h = ClientHands.get(masterPos());
        return v != null && h != null && v.session == h.session() && v.handNumber == h.hand()
                && h.seq() == v.table.animSeq() ? h : null;
    }

    public int viewerSeat() {
        ClientHands.View hand = currentHand();
        return hand == null ? -1 : hand.seat();
    }

    /** 观看者看到的快照：公开视图 + 自己那份手牌。 */
    public TableSnapshot snapshotFor() {
        View view = VIEWS.get(masterPos());
        if (view == null) {
            return TableSnapshot.initial(0);
        }
        TableSnapshot snap = view.snap;
        ClientHands.View hand = currentHand();
        if (hand != null) {
            TableSnapshot.SeatState[] seats = snap.seats().clone();
            TableSnapshot.SeatState own = seats[hand.seat()];
            List<int[]> melds = new ArrayList<>();
            for (int[] m : hand.melds()) {
                melds.add(m);
            }
            seats[hand.seat()] = new TableSnapshot.SeatState(own.handCount(), melds, own.river(), hand.drawn());
            snap = new TableSnapshot(seats, snap.wallRemaining(), hand.seat(), hand.kinds(),
                    snap.winnerSeat(), snap.winTile(), snap.winnerHand(), snap.wallTailDrawn());
        }
        return withWall(snap, wallCountNow(view));
    }

    /** 观看者看到的牌位。缓存键含牌墙张数和手牌版本，所以发牌/摸打时会重算。 */
    public List<PlacedTile> tilesFor() {
        View view = VIEWS.get(masterPos());
        if (view == null) {
            return List.of();
        }
        ClientHands.View own = ClientHands.get(masterPos());
        if (own != null && own.session() == view.session && currentHand() == null && view.tiles != null) {
            return view.tiles;
        }
        // 只在墙牌张数、公开快照或私有手牌变化时重排；否则整段发牌画的是
        // "发牌开始那一帧"的牌位 —— 缺口要么一开始就是满的，要么到打第一张才突然出现。
        boolean dealing = dealTicksOf(view) < DealPlan.TOTAL_TICKS;
        int wall = wallCountNow(view);
        if (view.dirty || view.tiles == null || wall != view.tilesWall || view.tilesHand != ClientHands.version()) {
            view.dirty = false;
            TableSnapshot snap = snapshotFor();
            if (view.tilesHand != ClientHands.version()) view.flights = null;
            view.tiles = Layout.layout(snap, view.table.startSeat(), view.table.startStack());
            if (view.flights == null && dealing) {
                view.flights = DealPlan.build(snap, view.table.startSeat(), view.table.startStack(),
                        view.table.dealer().index());
            }
            view.tilesWall = snap.wallRemaining();
            view.tilesSeat = snap.viewerSeat();
            view.tilesHand = ClientHands.version();
            if (dealing) {
                // 发牌期间的墙变化不算"事件"：只跟基准，并把此刻的事件序号吃掉
                view.animator.rebase(view.tiles, view.table.animSeq());
            } else {
                // C1：牌位重算之后喂给动画器 —— 它拿"上一条带事件的视图的牌位"和这一份做 diff
                view.animator.update(view.tiles, view.table.animSeq(), view.table.animEvents(),
                        nowMs());
            }
        }
        return view.tiles;
    }

    /** 客户端墙钟（毫秒）。<b>不用 gameTime</b>：刚进世界会一次性补几百 tick（坑 #28）。 */
    public static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    public Animator animation() {
        View view = VIEWS.get(masterPos());
        return view == null ? null : view.animator;
    }

    /**
     * 这一帧的动画：正在飞的牌 + 要在静态层里扣掉的牌。
     *
     * <p>同桌所有方块实体每帧各问一次，所以按毫秒缓存 —— 同一帧里所有人拿到的 {@code ms} 相同，
     * 插值才不会各走各的。</p>
     */
    public Frame frame() {
        long now = nowMs();
        View view = VIEWS.get(masterPos());
        if (view == null) {
            return Frame.empty(now);
        }
        tilesFor();                         // 需要时会重建牌位并喂动画器
        if (view.frame.ms() == now) {
            return view.frame;
        }
        view.frame = new Frame(now, view.animator.motions(now), view.animator.slides(now), view.animator.pushes(now),
                view.animator.pending(now), view.animator.hidden(now));
        if (now - animLogAt >= 1000 && java.nio.file.Files.exists(ANIM_LOG)) {
            animLogAt = now;
            int wallTiles = 0;
            int handTiles = 0;
            for (PlacedTile t : view.tiles) {
                if (t.zone() == PlacedTile.Zone.WALL) {
                    wallTiles++;
                } else if (t.zone() == PlacedTile.Zone.HAND) {
                    handTiles++;
                }
            }
            float dt = dealTicksOf(view);
            MahjongMod.LOG.info(
                    "[mahjong] anim 桌={} 发牌={} tick={} 墙服务端={} 尾={} 墙画出={} 手画出={} 牌位={}"
                            + " seq={} 飞行={} 建过={} snap={}",
                    masterPos().toShortString(), dt < DealPlan.TOTAL_TICKS ? "中" : "完",
                    String.format("%.1f", dt), view.table.wall(), view.table.wallTail(),
                    wallTiles, handTiles,
                    view.tiles.size(), view.animator.lastSeq(), view.frame.motions().size(),
                    view.animator.built(), view.animator.snaps());
        }
        return view.frame;
    }

    /** 发牌动画：53 张牌从墙到手的起终点。 */
    public List<DealPlan.Flight> dealFlights() {
        tilesFor();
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
        // 发牌期间 frame() 不会被调用（那一段由发牌动画负责），所以探针也得在这儿打一行，
        // 否则"墙有没有一张张少"恰恰没有数据。
        if (view != null && lastDealTicks < DealPlan.TOTAL_TICKS && java.nio.file.Files.exists(ANIM_LOG)) {
            long now = nowMs();
            if (now - animLogAt >= 500) {
                animLogAt = now;
                int wallTiles = 0;
                for (PlacedTile t : tilesFor()) {
                    if (t.zone() == PlacedTile.Zone.WALL) {
                        wallTiles++;
                    }
                }
                MahjongMod.LOG.info("[mahjong] anim 桌={} 发牌=中 tick={} 墙服务端={} 墙画出={}",
                        masterPos().toShortString(), String.format("%.1f", lastDealTicks),
                        view.table.wall(), wallTiles);
            }
        }
        return lastDealTicks;
    }

    /**
     * C1：流局淡出的当前 alpha（1 = 不透明，0 = 完全消失）。
     *
     * <p>同桌所有方块实体每帧各问一次，只做一次减法和 {@link Fade#alpha}，没有分配。</p>
     */
    public float drawFade() {
        View view = VIEWS.get(masterPos());
        if (view == null || view.drawFadeAtNanos == 0L) {
            return 1f;
        }
        long elapsedMs = (System.nanoTime() - view.drawFadeAtNanos) / 1_000_000L;
        return Fade.alpha(elapsedMs);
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
     * <p>发牌动画每飞出一张，墙上就该少一张 —— 否则缺口不会跟着长出来，而且飞出去的牌会在
     * 原地留个分身。算法在 {@link DealPlan#wallDuringDeal}（纯函数，有离线断言）。</p>
     */
    private static int wallCountNow(View view) {
        return DealPlan.wallDuringDeal(view.table.wall(), dealTicksOf(view));
    }

    private static TableSnapshot withWall(TableSnapshot s, int wall) {
        return new TableSnapshot(s.seats(), wall, s.viewerSeat(), s.viewerHand(),
                s.winnerSeat(), s.winTile(), s.winnerHand(), s.wallTailDrawn());
    }
}
