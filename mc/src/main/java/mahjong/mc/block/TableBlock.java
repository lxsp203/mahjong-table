package mahjong.mc.block;

import javax.annotation.Nullable;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import mahjong.mc.net.TableStyleMessages;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import mahjong.game.Table;
import mahjong.mc.server.ServerTables;

import mahjong.mc.layout.TableSize;

/** 新桌为 4×4。part 0..24 保留给旧桌，25..40 表示新桌，从西北主块向东、南展开。 */
public class TableBlock extends BaseEntityBlock {
    private static final TableSize NEW = TableSize.STANDARD;
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, NEW.first + NEW.side * NEW.side - 1);
    private static final VoxelShape OLD_SHAPE = Block.box(0, 0, 0, 16, 14.24, 16);

    public static TableSize size(BlockState state) {
        return TableSize.of(state.getValue(PART));
    }

    public static TableSize sizeAt(BlockGetter level, BlockPos master) {
        BlockState state = level.getBlockState(master);
        return state.hasProperty(PART) ? size(state) : NEW;
    }

    public TableBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART, NEW.first));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PART);
    }

    /** 由多块渲染器绘制，本体不产生任何静态几何。 */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    /**
     * 牌桌对寻路是**整块障碍**。
     *
     * <p>牌桌有自定义碰撞箱，原版 {@code WalkNodeEvaluator}
     * 会把它当成可走的 OPEN 节点；女仆/村民寻路到桌子对面时会直接往桌面上走，
     * 然后卡在桌角。这里显式返回 {@link BlockPathTypes#BLOCKED}，pathfinder 才会绕桌走。</p>
     */
    @Override
    public BlockPathTypes getBlockPathType(BlockState state, BlockGetter level, BlockPos pos,
                                          @Nullable net.minecraft.world.entity.Mob mob) {
        return BlockPathTypes.BLOCKED;
    }

    /**
     * 给方块实体挂 ticker。
     *
     * <p>B1.1 起牌局在服务端：ticker 只挂在服务端，主块用它广播公开视图
     * （{@link TableBlockEntity#tick()} 自己判断是不是主块）。客户端不需要 tick。</p>
     */
    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof TableBlockEntity table) {
                table.tick();
            }
        };
    }

    /**
     * 方块真的从世界里消失时（拆桌 / 爆炸 / {@code /setblock}）注销这张桌子。
     *
     * <p><b>牌局进行中（RUNNING / SETTLING）不注销，而是把块放回去</b>：创造模式、爆炸、
     * {@code /setblock}、{@code /fill} 这些绕开挖掘进度的路径都靠这里兜底；生存模式的挖掘
     * 由 {@link #getDestroyProgress} 返回 0 挡掉，掉落由 {@link #playerDestroy} 挡掉。</p>
     *
     * <p>不用 {@code BlockEntity.setRemoved()}：那个在<b>区块卸载</b>时也会调用，
     * 会把还在打的牌局误删。{@code onRemove} 只在方块被替换时触发。</p>
     *
     * <p><b>任意一块被移除都拆整桌</b>（S4）：以前只有玩家拆会清掉其余子块，爆炸或
     * {@code /setblock} 只毁掉被点名的这一块 —— 桌面上留下 24 个孤儿块（每个还带渲染器），
     * 世界里出现"半张桌子"。现在无论哪一块先没，都走同一条 {@link #teardown}；
     * 牌局中是例外（放回去）。</p>
     */
    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!level.isClientSide && state.is(this) && !newState.is(this)) {
            if (gameActive(level, pos, state)) {
                // 牌局进行中：不管是挖、创造模式、爆炸还是 /setblock，都把它放回去。
                // （挖/放回去的瞬间由 getDestroyProgress / playerDestroy 一起兜住）
                level.setBlock(pos, state, Block.UPDATE_ALL);
                return;
            }
            BlockPos master = masterPos(pos, state);
            if (!TEARING_DOWN.contains(master)) {
                teardownExcept(level, master, null, size(state));
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    /** 正在拆的桌子（主块坐标）。防止"清兄弟块"时每一块都再触发一次拆桌。 */
    private static final Set<BlockPos> TEARING_DOWN = new HashSet<>();

    /**
     * 拆整桌，但可以留一块不主动清（{@code keep}）。
     *
     * <p>玩家拆桌时要留<b>被点的那一块</b>给原版去毁 —— 战利品表要走正常的掉落路径，
     * 自己 {@code setBlock(AIR)} 掉的话桌子就不掉物品了。</p>
     */
    private void teardownExcept(Level level, BlockPos master, @Nullable BlockPos keep, TableSize size) {
        TEARING_DOWN.add(master);
        try {
            for (int dx = 0; dx < size.side; dx++) {
                for (int dz = 0; dz < size.side; dz++) {
                    BlockPos p = master.offset(dx, 0, dz);
                    BlockState sibling = level.getBlockState(p);
                    if (!p.equals(keep) && sibling.is(this) && size(sibling) == size
                            && masterPos(p, sibling).equals(master)) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
            if (level instanceof ServerLevel server) {
                ServerTables.unregister(server, master);
            }
        } finally {
            TEARING_DOWN.remove(master);
        }
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return size(state) == NEW ? net.minecraft.world.phys.shapes.Shapes.block() : OLD_SHAPE;
    }

    /**
     * 牌局进行中（RUNNING / SETTLING）挖不动：返回 0，生存模式连进度都没有。
     *
     * <p>创造模式 / 爆炸 / 命令不受这个影响，由 {@link #onRemove} 把块放回去兜底；
     * 掉落由 {@link #playerDestroy} 挡掉，防止"拆一块 → 刷一个桌子的物品"。</p>
     */
    @Override
    public float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (gameActive(level, pos, state)) {
            return 0.0F;
        }
        return super.getDestroyProgress(state, player, level, pos);
    }

    /** 牌局进行中不给掉落（块会被 {@link #onRemove} 放回去）。 */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        if (!level.isClientSide && gameActive(level, pos, state)) {
            return;
        }
        super.playerDestroy(level, player, pos, state, blockEntity, tool);
    }

    /** 这张桌子是不是正在打（RUNNING / SETTLING）。只有服务端知道权威阶段。 */
    private static boolean gameActive(BlockGetter level, BlockPos pos, BlockState state) {
        if (!(level instanceof ServerLevel server)) {
            return false;
        }
        Table table = ServerTables.table(server, masterPos(pos, state));
        return table != null
                && (table.phase() == Table.Phase.RUNNING || table.phase() == Table.Phase.SETTLING);
    }

    /**
     * 右键：空手站到哪一侧就坐哪一家；<b>潜行右键</b>是离桌（B1.4）。
     *
     * <p>入座会把钱包里的钻石"托管"到牌桌上（钱包当场清空），离桌再按余额装回来 ——
     * 见 {@link mahjong.mc.server.ServerTables#interact}。</p>
     *
     * <p><b>局中潜行右键不会直接离桌</b>（N1）：局中离开 = 本局作废 + 整桌永久只记分，
     * 太容易被误触毁掉。局中只给一个可点击的「确认离桌」，命令 {@code /mahjong leave} 不受影响。</p>
     */
    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide || !(player instanceof ServerPlayer serverPlayer)
                || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (hand == InteractionHand.MAIN_HAND && !player.isShiftKeyDown()
                && player.getItemInHand(hand).is(Items.BRUSH) && TableStyleMessages.allowed(serverPlayer)) {
            TableStyleMessages.open(serverPlayer, masterPos(pos, state));
            return InteractionResult.SUCCESS;
        }
        return ServerTables.interact(serverPlayer, serverLevel, masterPos(pos, state));
    }

    // ================================================================
    // 放置
    // ================================================================

    /** 主块放在点击位置，其余 15 块朝 +X / +Z 铺开。16 格必须都能替换。 */
    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        for (int dx = 0; dx < NEW.side; dx++) {
            for (int dz = 0; dz < NEW.side; dz++) {
                if (!level.getBlockState(pos.offset(dx, 0, dz)).canBeReplaced(context)) {
                    return null;
                }
            }
        }
        return defaultBlockState().setValue(PART, NEW.first);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        if (level.isClientSide) {
            return;
        }
        for (int dx = 0; dx < NEW.side; dx++) {
            for (int dz = 0; dz < NEW.side; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                level.setBlock(pos.offset(dx, 0, dz),
                        defaultBlockState().setValue(PART, NEW.part(dx, dz)), Block.UPDATE_ALL);
            }
        }
        // 新桌子先自己打一局给人看（开发用；服务器工作目录放 .demo 才开）。
        // 只在"放下桌子"这一刻开 —— onLoad 每次区块重载都会跑，在那里开会让桌子永远停不下来。
        var table = ServerTables.table(level, pos);
        if (table != null && ServerTables.demoEnabled()) {
            table.enableDemo();
        }
    }

    // ================================================================
    // 拆除
    // ================================================================

    /** 拆任何一块，整张桌子一起消失，只掉一个物品；**牌局进行中不允许拆**。 */
    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            if (gameActive(level, pos, state)) {
                if (player instanceof ServerPlayer sp) {
                    sp.displayClientMessage(Component.literal(
                            "牌局进行中，不能拆桌；先 /mahjong leave（OP 可 /mahjong reset）"), false);
                }
                return;
            }
            // 留 pos 给原版去毁：它走正常掉落（只掉一个桌子），并且会再触发一次 onRemove
            // （那时全场已经清空，teardown 是幂等的）。
            teardownExcept(level, masterPos(pos, state), pos, size(state));
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    // ================================================================
    // 主块定位
    // ================================================================

    /** 由任意一块反推主块位置。 */
    public static BlockPos masterPos(BlockPos pos, BlockState state) {
        int part = state.getValue(PART);
        TableSize size = size(state);
        return pos.offset(-size.dx(part), 0, -size.dz(part));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TableBlockEntity(pos, state);
    }
}
