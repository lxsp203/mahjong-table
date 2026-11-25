package mahjong.mc.block;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 麻将桌：一个 <b>2 × 2 的多块结构</b>。
 *
 * <p>为什么不是单块：桌面必须 1.96 格（牌墙 17 墩 + 牌河 4 行 + 14 格位手牌带
 * 的径向预算决定的，见 {@code mahjong.mc.layout.TableGeom}），而 Minecraft 会把
 * 一个方块的碰撞箱裁在它自己那一格里。所以只能用四块拼。</p>
 *
 * <p>四块的形态很简单：每块就是 <b>1 × 1 × 0.62 的实心台阶</b>，
 * 拼起来正好是 1.96 × 0.62 × 1.96。碰撞箱天然正确，不需要自定义形状。</p>
 *
 * <p>{@link #PART} 标记自己是四块里的哪一块：0 是主块（最小 x / 最小 z 那个角），
 * 1 = +X，2 = +Z，3 = +X+Z。桌面整体由主块的 {@code BlockEntityRenderer} 一次画完，
 * 另外三块什么都不画。</p>
 *
 * <p>桌子是正方形、四边对称，所以<b>不需要朝向属性</b>。</p>
 */
public class TableBlock extends BaseEntityBlock {

    /** 四块里的第几块：0 主块，1 = +X，2 = +Z，3 = +X+Z。 */
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 3);

    /** 单块碰撞箱：1 × 1 见方、0.69 格高（台面 0.66 + 凸边 0.03）。 */
    private static final VoxelShape SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 11.04, 16.0);

    public TableBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART, 0));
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

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    // ================================================================
    // 放置
    // ================================================================

    /** 主块放在点击位置，另外三块朝 +X / +Z 铺开。四格必须都能替换，否则放不下。 */
    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                if (!level.getBlockState(pos.offset(dx, 0, dz)).canBeReplaced(context)) {
                    return null;
                }
            }
        }
        return defaultBlockState().setValue(PART, 0);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        if (level.isClientSide) {
            return;
        }
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                level.setBlock(pos.offset(dx, 0, dz),
                        defaultBlockState().setValue(PART, dx + 2 * dz), Block.UPDATE_ALL);
            }
        }
    }

    // ================================================================
    // 拆除
    // ================================================================

    /** 拆任何一块，整张桌子一起消失，只掉一个物品。 */
    @Override
    public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            BlockPos master = masterPos(pos, state);
            for (int dx = 0; dx <= 1; dx++) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockPos p = master.offset(dx, 0, dz);
                    if (!p.equals(pos) && level.getBlockState(p).is(this)) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
        }
        super.playerWillDestroy(level, pos, state, player);
    }

    // ================================================================
    // 主块定位
    // ================================================================

    /** 由任意一块反推主块位置。 */
    public static BlockPos masterPos(BlockPos pos, BlockState state) {
        int part = state.getValue(PART);
        return pos.offset(-(part & 1), 0, -(part >> 1));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TableBlockEntity(pos, state);
    }
}
