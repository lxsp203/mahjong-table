package mahjong.mc.layout;

/**
 * 国风主题：<b>墨绿 + 象牙 + 金</b>。纯常量，零 Minecraft 依赖。
 *
 * <h2>为什么放在 {@code mc.layout} 而不是 {@code mc.client.ui}</h2>
 *
 * <p>因为**生成贴图的工具也要用它**。{@code gen-ui-textures.bat} 和 {@code gen-textures.bat}
 * 一样，只编译 {@code mc/layout/*.java} + 一个 {@code tools/*.java}（故意不带 Forge）——
 * 这样贴图和代码用的是同一份颜色，改一个数重新生成图集，两边不会漂。
 * 放在 client 包里工具就够不着了（那会连带把 Minecraft 拖进编译）。</p>
 *
 * <p>同理，{@link UiAtlas} 的矩形定义也在这里，生成器和 {@code UiKit} 读同一份坐标 ——
 * 和 {@code TileAtlas} 被 {@code GenTableTextures} 与 {@code TableRenderer} 共用是一个道理。</p>
 *
 * <h2>颜色怎么定的</h2>
 *
 * <p>全部取自"国风牌桌"的直觉：桌面是墨绿绒布，纸牌是象牙白，描边和强调是旧金色，
 * 只用朱红做"和牌/危险"这一件事。**颜色只有这六个**，其余都是它们的透明度变体 ——
 * 六个以上就记不住了，界面会花。</p>
 */
public final class UiTheme {

    // ================================================================
    // 六个基色
    // ================================================================

    /** 墨绿：面板底、深色背景。 */
    public static final int INK = 0x1E3A32;
    /** 绒布绿：按钮底、次级面。 */
    public static final int FELT = 0x2E5B45;
    /** 象牙：正文、浅色面。 */
    public static final int IVORY = 0xF3EAD3;
    /** 旧金：描边、强调、标题。 */
    public static final int GOLD = 0xC9A961;
    /** 朱红：和牌 / 危险 / 负值。 */
    public static final int VERMILION = 0xA63528;
    /** 墨黑：文字、阴影。 */
    public static final int INK_BLACK = 0x22262A;

    // ================================================================
    // 语义色（都带 alpha，直接喂 GuiGraphics.fill）
    // ================================================================

    /** 面板底：墨绿、略透（能看见一点世界）。 */
    public static final int PANEL_BG = 0xE81E3A32;
    /** 面板描边：金。 */
    public static final int PANEL_BORDER = 0xFFC9A961;
    /** 面板内衬：象牙，低透明 —— 描边里再来一圈"纸感"。 */
    public static final int PANEL_INNER = 0x30F3EAD3;
    /** 投影：面板外一圈黑，让它在亮背景上立起来。 */
    public static final int SHADOW = 0x60000000;

    /** 标题文字。 */
    public static final int TEXT_TITLE = 0xFFF3EAD3;
    /** 正文。 */
    public static final int TEXT_BODY = 0xFFE6DDC6;
    /** 次要 / 禁用。 */
    public static final int TEXT_DIM = 0xFF9A9080;
    /** 金色文字（"轮到你"这类强调）。 */
    public static final int TEXT_GOLD = 0xFFE8CE94;
    /** 好消息（收钱 / 和牌）。 */
    public static final int TEXT_GOOD = 0xFF8FD08F;
    /** 坏消息（付钱 / 被踢）。 */
    public static final int TEXT_BAD = 0xFFE08A7A;

    // ================================================================
    // 度量（GUI 像素）
    // ================================================================

    /** 圆角半径（只在贴图的角块里体现）。 */
    public static final int RADIUS = 2;
    /** 九宫格边框宽度：和 {@link UiAtlas#BORDER_PX} 必须一致。 */
    public static final int BORDER = 4;
    /** 面板内边距。 */
    public static final int PAD = 7;
    /** 标题条高度。 */
    public static final int TITLE_H = 14;
    /** 表格行高。 */
    public static final int ROW_H = 11;
    /** 按钮标准高度。 */
    public static final int BTN_H = 16;
    /** 正文行距（和字体 9 px 匹配）。 */
    public static final int LINE_H = 11;

    private UiTheme() {
    }

    /**
     * 把颜色换成指定透明度。
     *
     * @param rgb {@code 0xRRGGBB}（有没有 alpha 都行，会被覆盖）
     * @param a   0..1
     */
    public static int alpha(int rgb, float a) {
        int v = Math.max(0, Math.min(255, Math.round(255f * a)));
        return (v << 24) | (rgb & 0x00FFFFFF);
    }
}
