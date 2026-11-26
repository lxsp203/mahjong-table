package mahjong.mc.registry;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;

/** 所有注册项。 */
public final class ModBlocks {

    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, MahjongMod.MODID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, MahjongMod.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MahjongMod.MODID);

    /**
     * 麻将桌。
     *
     * <p>{@code noOcclusion()} 是必须的：桌面只有 0.89 格高（台面 0.85 + 凸边 0.04），不是整块，
     * 否则相邻方块的贴面会被错误剔除。</p>
     */
    public static final RegistryObject<Block> TABLE = BLOCKS.register("table", () -> new TableBlock(
            BlockBehaviour.Properties.of()
                    .mapColor(MapColor.WOOD)
                    .strength(2.0f, 6.0f)
                    .sound(SoundType.WOOD)
                    .noOcclusion()));

    public static final RegistryObject<BlockEntityType<TableBlockEntity>> TABLE_BE =
            BLOCK_ENTITIES.register("table", () -> BlockEntityType.Builder
                    .of(TableBlockEntity::new, TABLE.get())
                    .build(null));

    public static final RegistryObject<Item> TABLE_ITEM = ITEMS.register("table",
            () -> new BlockItem(TABLE.get(), new Item.Properties()));

    private ModBlocks() {
    }
}
