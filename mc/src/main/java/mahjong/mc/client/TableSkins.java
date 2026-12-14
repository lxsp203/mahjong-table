package mahjong.mc.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.TableStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** 本地偏好独立保存。每次绘制优先使用该桌主块同步的指定外观。 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, value = Dist.CLIENT)
public final class TableSkins {
    enum Finish {
        JADE(TableStyle.JADE, "", "松烟青", "青玉"),
        BLUE(TableStyle.BLUE, "_blue", "雨过天青", "青花"),
        AMBER(TableStyle.AMBER, "_amber", "绛云红", "琥珀");

        final String tableId, tileId, tableName, tileName;
        final ResourceLocation atlas;
        final RenderType solid, fade, surface;
        final ResourceLocation cloth;

        Finish(TableStyle preset, String suffix, String tableName, String tileName) {
            this.tableId = preset.table();
            this.tileId = preset.tile();
            this.tableName = tableName;
            this.tileName = tileName;
            atlas = ResourceLocation.fromNamespaceAndPath(MahjongMod.MODID, "textures/block/table_atlas" + suffix + ".png");
            cloth = ResourceLocation.fromNamespaceAndPath(MahjongMod.MODID, "textures/block/table_surface" + suffix + ".png");
            surface = RenderType.entityCutoutNoCull(cloth);
            solid = RenderType.entityCutoutNoCull(atlas);
            fade = RenderType.entityTranslucent(atlas);
        }
    }

    private static final Path CONFIG = FMLPaths.CONFIGDIR.get().resolve("mahjong-skins.properties");
    static Finish table = Finish.JADE;
    static Finish tiles = Finish.JADE;

    static {
        Properties p = new Properties();
        if (Files.isRegularFile(CONFIG)) {
            try (var in = Files.newInputStream(CONFIG)) {
                p.load(in);
            } catch (IOException | IllegalArgumentException e) {
                MahjongMod.LOG.warn("无法读取麻将皮肤设置", e);
            }
        }
        for (Finish f : Finish.values()) {
            if (f.tableId.equals(p.getProperty("table"))) table = f;
            if (f.tileId.equals(p.getProperty("tile"))) tiles = f;
        }
    }

    private TableSkins() {}

    private static final Finish[] FINISHES = Finish.values();

    static TableStyle styleAt(BlockPos master) {
        var level = Minecraft.getInstance().level;
        if (level != null && level.getBlockEntity(master) instanceof TableBlockEntity desk && desk.isMaster()) {
            return desk.style();
        }
        return TableStyle.LOCAL;
    }

    static Finish tableFor(TableStyle style) {
        for (Finish f : FINISHES) if (f.tableId.equals(style.table())) return f;
        return table;
    }

    static Finish tilesFor(TableStyle style) {
        for (Finish f : FINISHES) if (f.tileId.equals(style.tile())) return f;
        return tiles;
    }

    public static ResourceLocation tileAtlas(BlockPos master) {
        return tilesFor(styleAt(master)).atlas;
    }

    @SubscribeEvent
    public static void commands(RegisterClientCommandsEvent event) {
        var root = Commands.literal("mahjongskin").executes(ctx -> {
            ctx.getSource().sendSuccess(() -> Component.literal(description()), false);
            return 1;
        });
        var tableCmd = Commands.literal("table");
        var tileCmd = Commands.literal("tile");
        for (Finish style : Finish.values()) {
            tableCmd.then(Commands.literal(style.tableId).executes(ctx -> {
                table = style;
                String result = save();
                ctx.getSource().sendSuccess(() -> Component.literal(result), false);
                return 1;
            }));
            tileCmd.then(Commands.literal(style.tileId).executes(ctx -> {
                tiles = style;
                String result = save();
                ctx.getSource().sendSuccess(() -> Component.literal(result), false);
                return 1;
            }));
        }
        event.getDispatcher().register(root.then(tableCmd).then(tileCmd));
    }

    private static String description() {
        return "个人偏好 " + table.tableName + " · " + tiles.tileName + "（已指定外观的牌桌优先）";
    }

    private static String save() {
        Properties p = new Properties();
        p.setProperty("tile", tiles.tileId);
        p.setProperty("table", table.tableId);
        try (var out = Files.newOutputStream(CONFIG)) {
            p.store(out, "mahjongskin");
            return description();
        } catch (IOException e) {
            MahjongMod.LOG.warn("无法保存麻将皮肤设置", e);
            return description() + "（本次生效，配置写入失败）";
        }
    }
}
