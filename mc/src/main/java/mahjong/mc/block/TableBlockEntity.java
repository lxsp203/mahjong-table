package mahjong.mc.block;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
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

    /** 渲染用：桌上所有牌的位置。按快照缓存，快照变了才重算。 */
    public List<PlacedTile> tiles() {
        if (demoTiles == null) {
            demoTiles = Layout.layout(snapshot());
        }
        return demoTiles;
    }

    /** 一个中局演示局面：有副露、有牌河、四家张数不同。 */
    private static TableSnapshot demoSnapshot() {
        int[] myHand = {0, 0, 1, 2, 3, 4, 9, 9, 9, 13};
        return new TableSnapshot(
                new TableSnapshot.SeatState[] {
                        new TableSnapshot.SeatState(10, List.of(new int[] {4, 4, 4}),
                                new int[] {1, 2, 3, 31, 20, 20}),
                        new TableSnapshot.SeatState(13, List.of(), new int[] {5, 6, 7, 8, 9}),
                        new TableSnapshot.SeatState(10, List.of(new int[] {27, 27, 27}),
                                new int[] {18, 19, 21, 22, 23, 24, 25, 26}),
                        new TableSnapshot.SeatState(14, List.of(), new int[] {0, 1, 2})},
                46, 0, myHand);
    }
}
