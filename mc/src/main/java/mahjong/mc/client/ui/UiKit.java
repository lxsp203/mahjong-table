package mahjong.mc.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import mahjong.mc.MahjongMod;
import mahjong.mc.layout.UiAtlas;
import mahjong.mc.layout.TileAtlas;
import mahjong.mc.client.TableSkins;
import net.minecraft.core.BlockPos;
import mahjong.mc.layout.UiTheme;

/**
 * 自绘 UI 的公共零件（A1/A2）：面板、分隔线、标题、图标、小牌面、九宫格。
 *
 * <h2>只有这几件，不多做</h2>
 *
 * <p>六个界面要长得一致，靠的不是组件库，是<b>同一套色 + 同一套边距</b>。所以这里只提供
 * 六个最基础的画法，任何一处觉得"缺个控件"时先想想能不能用这六个拼出来 —— 拼不出来
 * 说明布局本身该改，而不是再加一个控件。</p>
 *
 * <h2>九宫格怎么切</h2>
 *
 * <p>图集里一块 {@link UiAtlas#NINE_SRC}×{@link UiAtlas#NINE_SRC} 的源块，按
 * {@link UiAtlas#BORDER_PX} 切成 3×3：四角原样贴、四边单向拉伸、中心双向拉伸。
 * 由于图里只有横平竖直的线，拉伸不会出现变形。</p>
 *
 * <p><b>太小的控件会退化</b>：宽或高小于 {@code 2×边框 + 2} 时直接填底色 ——
 * 硬切九宫格会切出负宽度，画出垃圾。</p>
 */
public final class UiKit {

    /** UI 图集（1024²，由 {@code gen-ui-textures.bat} 生成；小牌面是 128×176 全尺寸）。 */
    public static final ResourceLocation UI =
            new ResourceLocation(MahjongMod.MODID, "textures/gui/ui.png");

    private UiKit() {
    }

    // ==================================================================
    // 面板
    // ==================================================================

    /** 一块面板：投影 + 九宫格底 + 金描边。 */
    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, UiTheme.SHADOW);
        nineSlice(g, x, y, w, h, UiAtlas.panel());
    }

    /**
     * 一条分隔线（横向拉满）。
     *
     * @param w 宽度；源块是 8×2，拉伸不会变形
     */
    public static void divider(GuiGraphics g, int x, int y, int w) {
        int[] r = UiAtlas.divider();
        blit(g, x, y, w, r[3], r[0], r[1], r[2], r[3]);
    }

    // ==================================================================
    // 文字
    // ==================================================================

    /**
     * 面板标题：居中、象牙色、下面压一条金线。
     *
     * <p>以前六个界面的标题都是"直接 drawCenteredString 一行白字"，和正文分不开；
     * 加一条线之后不用加粗也能一眼看出哪里是标题。</p>
     *
     * @param cy 标题**基线**（会在这行字下面 2 px 画线）
     */
    public static void title(GuiGraphics g, Font font, String text, int cx, int cy, int width) {
        g.drawCenteredString(font, text, cx, cy, UiTheme.TEXT_TITLE);
        int lineY = cy + font.lineHeight + 1;
        int half = Math.min(width / 2, 96);
        divider(g, cx - half, lineY, half * 2);
    }

    /** 一行正文（不换行，超长不管 —— 调用方自己 clamp）。 */
    public static void label(GuiGraphics g, Font font, String text, int x, int y, int color) {
        g.drawString(font, text, x, y, color, false);
    }

    /** 一行靠右对齐的正文。 */
    public static void labelRight(GuiGraphics g, Font font, String text, int rightX, int y, int color) {
        g.drawString(font, text, rightX - font.width(text), y, color, false);
    }

    // ==================================================================
    // 图标 / 小牌面
    // ==================================================================

    /** 画一个 16×16 图标（{@link UiAtlas#ICON_SEAT} 等）。 */
    public static void icon(GuiGraphics g, int id, int x, int y) {
        int[] r = UiAtlas.icon(id);
        blit(g, x, y, UiAtlas.ICON_SIZE, UiAtlas.ICON_SIZE, r[0], r[1], r[2], r[3]);
    }

    /**
     * 画一张牌面（读 {@code ui.png} 里的 128×176 全尺寸牌面，缩放到任意矩形）。
     *
     * <p>GUI scale 2 下，14 张手牌的格子约 26×35 逻辑像素 = 52×70 物理像素；
     * 源现在是 128×176，是真正的降采样。以前 32×44 的源会被放大，必然糊。
     * GUI 图集没有 mipmap，不会在缩小时被采样到模糊的 mip 级。</p>
     *
     * @param kind 牌种；{@code < 0} 画牌背
     */
    public static void tileIcon(GuiGraphics g, BlockPos table, int x, int y, int w, int h, int kind) {
        int[] r = TileAtlas.rect(TileAtlas.slot(kind));
        g.blit(TableSkins.tileAtlas(table), x, y, w, h, r[0], r[1], TileAtlas.FACE_W, TileAtlas.FACE_H,
                TileAtlas.SIZE, TileAtlas.SIZE);
    }

    /** 手牌槽位的推荐高度（按 128:176 的牌面比例）。 */
    public static int tileHeight(int width) {
        return Math.max(12, Math.round(width * UiAtlas.MINI_H / (float) UiAtlas.MINI_W));
    }

    // ==================================================================
    // 九宫格
    // ==================================================================

    /**
     * 九宫格贴图。
     *
     * @param src {@code {x, y, w, h}}，宽高必须是 {@code 3 × BORDER_PX}
     */
    public static void nineSlice(GuiGraphics g, int x, int y, int w, int h, int[] src) {
        int b = UiAtlas.BORDER_PX;
        if (w < 2 * b + 2 || h < 2 * b + 2) {
            g.fill(x, y, x + w, y + h, UiTheme.PANEL_BG);
            return;
        }
        int sx = src[0];
        int sy = src[1];
        int s = UiAtlas.SIZE;
        int mw = w - 2 * b;
        int mh = h - 2 * b;
        // 四角
        piece(g, x, y, b, b, sx, sy, s);
        piece(g, x + w - b, y, b, b, sx + 2 * b, sy, s);
        piece(g, x, y + h - b, b, b, sx, sy + 2 * b, s);
        piece(g, x + w - b, y + h - b, b, b, sx + 2 * b, sy + 2 * b, s);
        // 四边（单向拉伸）
        piece(g, x + b, y, mw, b, sx + b, sy, s);
        piece(g, x + b, y + h - b, mw, b, sx + b, sy + 2 * b, s);
        piece(g, x, y + b, b, mh, sx, sy + b, s);
        piece(g, x + w - b, y + b, b, mh, sx + 2 * b, sy + b, s);
        // 中心（双向拉伸）
        piece(g, x + b, y + b, mw, mh, sx + b, sy + b, s);
    }

    // ==================================================================
    // 底层
    // ==================================================================

    private static void piece(GuiGraphics g, int dx, int dy, int dw, int dh, int sx, int sy, int size) {
        int b = UiAtlas.BORDER_PX;
        g.blit(UI, dx, dy, dw, dh, sx, sy, b, b, size, size);
    }

    private static void blit(GuiGraphics g, int dx, int dy, int dw, int dh,
                             int sx, int sy, int sw, int sh) {
        g.blit(UI, dx, dy, dw, dh, sx, sy, sw, sh, UiAtlas.SIZE, UiAtlas.SIZE);
    }

    /** 字体（{@code Button} 里拿不到 Screen 的 font，统一走这里）。 */
    public static Font font() {
        return Minecraft.getInstance().font;
    }
}
