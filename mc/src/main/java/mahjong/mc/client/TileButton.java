package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import mahjong.core.Tile;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.TileAtlas;

/**
 * 一张**牌面按钮**：长得就是牌，不是"1万"两个字。
 *
 * <h2>为什么是 {@code Button} 的子类，而不是自绘控件</h2>
 *
 * <p>点击、{@code active}、键盘/手柄焦点、朗读（narration）这些东西 {@link Button} 已经全有了。
 * 只覆写 {@link #renderWidget} 把"原版灰底 + 文字"换成牌面，其余一律照旧 —— 于是
 * <b>自动验收那条链不用改</b>：{@code TableInputScreen.devClickFirstActive()} 走的是
 * {@code AbstractWidget.onClick}，和真鼠标点下去是同一条路。</p>
 *
 * <p>{@link #getMessage()} 仍然是牌名（"1万"），所以自动验收的日志里照样能读出来
 * "这一次点掉的是哪一张" —— 牌面只是画法变了，身份没变。</p>
 *
 * <h2>为什么牌面要按 128:176 拉伸</h2>
 *
 * <p>{@link TileAtlas} 里一个牌面是 128×176（真牌的宽高比 ≈ 0.727）。按钮的宽度由
 * "一行塞下几张"算出来，高度就必须跟着宽度按这个比例走，否则牌会被拉扁 ——
 * 玩家一眼就能看出"这张牌和桌上那张不是同一个东西"。</p>
 */
public final class TileButton extends Button {

    /**
     * 这个按钮代表哪一张牌；{@code < 0} 会画成牌背（{@link TileAtlas#slot} 兜底）。
     */
    private final int kind;
    private final BlockPos table;

    private TileButton(BlockPos table, int x, int y, int w, int h, int kind, OnPress onPress) {
        super(x, y, w, h, Component.literal(kind < 0 ? "?" : Tile.name(kind)), onPress,
                DEFAULT_NARRATION);
        this.kind = kind;
        this.table = table;
    }

    /** 造一张牌面按钮。 */
    public static TileButton of(BlockPos table, int x, int y, int w, int h, int kind, OnPress onPress) {
        return new TileButton(table, x, y, w, h, kind, onPress);
    }

    /** 宽度固定时，按牌面比例算出来的高度。 */
    public static int heightFor(int width) {
        return UiKit.tileHeight(width);
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        drawTile(g, table, x, y, w, h, kind);

        if (!this.active) {
            // 不能打的牌（响应窗口里点不了）：压一层暗，仍看得清是哪张
            g.fill(x, y, x + w, y + h, 0xA0000000);
            return;
        }
        // 鼠标停在这一张上：亮一点 + 金边，配合 3D 手臂的悬停（P2.3）
        if (mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h) {
            g.fill(x, y, x + w, y + h, 0x22FFFFFF);
            outline(g, x, y, w, h, 0xFFC9A961);
        }
    }

    /** 一圈 1px 边框。 */
    private static void outline(GuiGraphics g, int x, int y, int w, int h, int argb) {
        g.fill(x, y, x + w, y + 1, argb);
        g.fill(x, y + h - 1, x + w, y + h, argb);
        g.fill(x, y, x + 1, y + h, argb);
        g.fill(x + w - 1, y, x + w, y + h, argb);
    }

    /**
     * 把一张牌面画进任意矩形（HUD 也用这个，所以单独暴露成静态方法）。
     *
     * <p>读的是当前皮肤图集 里的 <b>128×176 全尺寸</b>牌面（GUI 图集，无 mipmap），
     * 按目标矩形缩小。以前是 32×44，GUI scale 2 下会被放大，糊。</p>
     *
     * @param kind 牌种；{@code < 0} 画牌背
     */
    public static void drawTile(GuiGraphics g, BlockPos table, int x, int y, int w, int h, int kind) {
        UiKit.tileIcon(g, table, x, y, w, h, kind);
    }
}
