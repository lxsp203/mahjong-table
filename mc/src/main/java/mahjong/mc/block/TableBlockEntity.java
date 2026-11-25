package mahjong.mc.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import mahjong.mc.registry.ModBlocks;

/**
 * 牌桌的方块实体。
 *
 * <p>四块各有一个，但<b>只有主块（{@code part=0}）负责渲染整张桌子</b>，
 * 另外三块 {@link #isMaster()} 为 false，渲染器直接返回。</p>
 *
 * <p>后面接管逻辑层时，这里会挂一个 {@code mahjong.game.Table} 实例，
 * 但规则判断一律不进这个类 —— 它只做"容器 + 持久化 + 同步"。</p>
 */
public class TableBlockEntity extends BlockEntity {

    public TableBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlocks.TABLE_BE.get(), pos, state);
    }

    /** 我是不是四块里的主块。 */
    public boolean isMaster() {
        BlockState state = getBlockState();
        return state.hasProperty(TableBlock.PART) && state.getValue(TableBlock.PART) == 0;
    }

    /** 主块的世界坐标。 */
    public BlockPos masterPos() {
        return TableBlock.masterPos(worldPosition, getBlockState());
    }

    /** 桌子在世界里的中心点（2×2 的正中）。渲染和布局都从这里算。 */
    public net.minecraft.world.phys.Vec3 tableCenter() {
        BlockPos m = masterPos();
        return new net.minecraft.world.phys.Vec3(m.getX() + 1.0, m.getY(), m.getZ() + 1.0);
    }
}
