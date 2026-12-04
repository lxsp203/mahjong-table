package mahjong.mc.client.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import mahjong.mc.layout.UiAtlas;
import mahjong.mc.layout.UiTheme;

/**
 * 国风按钮：九宫格底 + 象牙文字，四种状态里用到三种（normal / hover / disabled）。
 *
 * <h2>为什么还是 {@code Button} 的子类</h2>
 *
 * <p>和 {@code TileButton} 同一个理由：点击、{@code active}、键盘焦点、朗读原版都给了，
 * 只覆写 {@link #renderWidget}。于是 {@code devClickFirstActive()} 那条自动验收的链
 * <b>一行都不用改</b>——它只认 {@code instanceof Button} 和 {@code .active}。</p>
 *
 * <h2>为什么 {@code pressed} 状态没用上</h2>
 *
 * <p>1.20.1 的 {@code AbstractButton} <b>没有</b> "按下但还没松开"这个可读状态：
 * {@code mouseClicked} 直接触发 {@code onClick}，中间没有窗口。图集里那一块留着
 * （以后换成自己处理点击时要用），但这里的按下态暂时等同 hover。</p>
 *
 * <h2>图标</h2>
 *
 * <p>{@link #icon} 不是 null 时画在文字左边 4 px 处，整组（图标 + 文字）在按钮里居中。
 * 图标取自同一张 {@code ui.png}，所以和面板是一套。</p>
 */
public final class UiButton extends Button {

    /** 图标 id（{@link UiAtlas#ICON_SEAT} 等）；-1 = 不要图标。 */
    private final int icon;

    private UiButton(int x, int y, int w, int h, Component text, int icon, OnPress onPress) {
        super(x, y, w, h, text, onPress, DEFAULT_NARRATION);
        this.icon = icon;
    }

    /** 纯文字按钮。 */
    public static UiButton of(int x, int y, int w, int h, Component text, OnPress onPress) {
        return new UiButton(x, y, w, h, text, -1, onPress);
    }

    /**
     * 带图标的按钮 —— <b>目前没有任何界面在用</b>（2026-12-04 去掉的）。
     *
     * <p>原因看图就明白：{@code GenUiTextures} 里的图标是 AWT 抗锯齿画的矢量图形，
     * 缩到 16×16 就是一团糊边，和 Minecraft 的像素风格也不搭。用户实机看过之后直接要求去掉。</p>
     *
     * <p>接口和 {@code UiAtlas} 里的图标资源都留着：以后要重做成**像素画**（不做抗锯齿、
     * 一像素一像素摆）再挂回来，改的是生成器里的 {@code iconSeat/iconDice/...} 那几个方法，
     * 这一层的调用方式不用动。</p>
     */
    public static UiButton icon(int x, int y, int w, int h, Component text, int iconId, OnPress onPress) {
        return new UiButton(x, y, w, h, text, iconId, onPress);
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        boolean hover = this.active
                && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;

        int state = !this.active ? UiAtlas.BTN_DISABLED
                : hover ? UiAtlas.BTN_HOVER : UiAtlas.BTN_NORMAL;
        UiKit.nineSlice(g, x, y, w, h, UiAtlas.button(state));

        int color = !this.active ? UiTheme.TEXT_DIM
                : hover ? UiTheme.TEXT_TITLE : UiTheme.TEXT_BODY;

        String text = getMessage().getString();
        var font = UiKit.font();
        int pad = this.icon >= 0 ? UiAtlas.ICON_SIZE + 3 : 0;
        int total = font.width(text) + pad;
        int textX = x + (w - total) / 2 + pad;
        int textY = y + (h - font.lineHeight) / 2 + 1;
        if (this.icon >= 0) {
            UiKit.icon(g, this.icon, textX - pad, y + (h - UiAtlas.ICON_SIZE) / 2);
        }
        g.drawString(font, text, textX, textY, color, false);
    }

    /** 换文案（"开始游戏" → "再点一次确认"这种）。返回自己，方便链式。 */
    public UiButton relabel(String text) {
        setMessage(Component.literal(text));
        return this;
    }

    /**
     * 只画"按钮底 + 居中文案"的静态版本 —— 给 {@code TableHud} 用。
     *
     * <p>HUD 不是 {@code Screen}，挂不了 widget，但它上面那些动作按钮必须和输入层里的
     * 按钮长得一模一样，否则"看得见的"和"点得到的"就成了两套皮。这里把底和字的画法
     * 抽出来，HUD 直接按状态调用。</p>
     *
     * @param state {@link UiAtlas#BTN_NORMAL}（可点）或 {@link UiAtlas#BTN_DISABLED}（灰）
     */
    public static void face(GuiGraphics g, int x, int y, int w, int h, String text, int state) {
        UiKit.nineSlice(g, x, y, w, h, UiAtlas.button(state));
        var font = UiKit.font();
        int color = state == UiAtlas.BTN_DISABLED ? UiTheme.TEXT_DIM : UiTheme.TEXT_BODY;
        g.drawString(font, text, x + (w - font.width(text)) / 2,
                y + (h - font.lineHeight) / 2 + 1, color, false);
    }
}
