package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import mahjong.mc.client.TableSkins.Finish;
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.TableStyle;
import mahjong.mc.layout.TileAtlas;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ModNetwork;
import mahjong.mc.net.TableStyleMessages;

/** 预览只使用本面板的草稿。Esc、取消、换桌都不会改动玩家本地配置。 */
public final class TableStyleScreen extends Screen {
    private static final int W = 308, H = 216;
    private final TableStyleMessages.Open target;
    private TableStyle draft;
    private int left, top;
    private UiButton save;

    private TableStyleScreen(TableStyleMessages.Open target) {
        super(Component.literal("本桌外观"));
        this.target = target;
        this.draft = target.original();
    }

    public static void open(TableStyleMessages.Open target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.player != null) mc.setScreen(new TableStyleScreen(target));
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        for (Finish f : Finish.values()) {
            int row = f.ordinal() * 23;
            button(159, 53 + row, 70, f.tableName, () ->
                    choose(new TableStyle(f.tableId, TableSkins.tilesFor(draft).tileId)));
            button(235, 53 + row, 60, f.tileName, () ->
                    choose(new TableStyle(TableSkins.tableFor(draft).tableId, f.tileId)));
        }
        button(159, 129, 136, "跟随玩家个人偏好", () -> choose(TableStyle.LOCAL));
        button(13, 184, 82, "取消", this::onClose);
        save = button(159, 184, 136, "保存本桌外观", () -> {
            ModNetwork.CHANNEL.sendToServer(new TableStyleMessages.Save(target, draft));
            onClose();
        });
        choose(draft);
    }

    private void choose(TableStyle style) {
        draft = style;
        save.active = !draft.equals(target.original());
    }

    private UiButton button(int x, int y, int w, String text, Runnable action) {
        return addRenderableWidget(UiButton.of(left + x, top + y, w, 19, Component.literal(text),
                b -> action.run()));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        UiKit.panel(g, left, top, W, H);
        UiKit.title(g, font, "麻将桌 · 外观设置", left + W / 2, top + 9, W - 26);
        UiKit.label(g, font, "预览", left + 13, top + 36, UiTheme.TEXT_GOLD);
        UiKit.labelRight(g, font, target.master().toShortString(), left + 146, top + 36, UiTheme.TEXT_DIM);
        g.drawCenteredString(font, "牌桌", left + 194, top + 36, UiTheme.TEXT_GOLD);
        g.drawCenteredString(font, "麻将牌", left + 265, top + 36, UiTheme.TEXT_GOLD);
        Finish wood = TableSkins.tableFor(draft);
        Finish tiles = TableSkins.tilesFor(draft);
        preview(g, wood, tiles);
        boolean local = draft.equals(TableStyle.LOCAL);
        g.drawCenteredString(font, local ? "各玩家看到自己的配色" : "本桌所有玩家看到同一配色",
                left + 227, top + 159, UiTheme.TEXT_BODY);
        super.render(g, mouseX, mouseY, partialTick);
        if (local) {
            selected(g, 159, 129, 136);
        } else {
            selected(g, 159, 53 + wood.ordinal() * 23, 70);
            selected(g, 235, 53 + tiles.ordinal() * 23, 60);
        }
    }

    private void selected(GuiGraphics g, int x, int y, int w) {
        g.renderOutline(left + x - 1, top + y - 1, w + 2, 21, UiTheme.TEXT_GOLD);
    }

    private void preview(GuiGraphics g, Finish wood, Finish tiles) {
        int x = left + 13, y = top + 53;
        int size = TileAtlas.SIZE;
        g.blit(wood.cloth, x + 6, y, 120, 120, 0, 0, size, size, size, size);
        for (int i = 0; i < 9; i++) tile(g, tiles, x + 14 + 12 * i, y + 11, 10, 14, TileAtlas.BACK_SLOT);
        tile(g, tiles, x + 26, y + 84, 17, 24, 0);
        tile(g, tiles, x + 45, y + 84, 17, 24, 13);
        tile(g, tiles, x + 64, y + 84, 17, 24, 18);
        tile(g, tiles, x + 90, y + 84, 17, 24, TileAtlas.BACK_SLOT);
    }

    private static void tile(GuiGraphics g, Finish finish, int x, int y, int w, int h, int slot) {
        int[] r = TileAtlas.rect(slot);
        g.fill(x + 1, y + 2, x + w + 1, y + h + 2, 0x78000000);
        g.blit(finish.atlas, x, y, w, h, r[0], r[1], TileAtlas.FACE_W, TileAtlas.FACE_H,
                TileAtlas.SIZE, TileAtlas.SIZE);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
