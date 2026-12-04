package mahjong.mc.layout;

/**
 * UI 图集 {@code textures/gui/ui.png} 的坐标表。<b>纯数学，零 Minecraft 依赖</b>。
 *
 * <p>和 {@link TileAtlas} 同一个角色：贴图生成器（{@code tools/GenUiTextures}）和运行时
 * （{@code client/ui/UiKit}）读同一份数字，改布局只改这里，两边不可能漂。</p>
 *
 * <h2>图集怎么排（1024 × 1024）</h2>
 *
 * <pre>
 *   y 0..12    面板九宫格 12×12 | 按钮 normal / hover / pressed / disabled 各 12×12
 *   y 12..14   分隔线 8×2
 *   y 16..32   六个 16×16 图标（座位 / 骰子 / 牌 / 钱袋 / 时钟 / 骰点）
 *   y 32..912  小牌面：8 列 × 128 宽 = 1024，5 行 × 176 高 = 880
 *              槽 0–33 = 34 种牌面，槽 34 = 牌背，槽 35 = 牌侧
 * </pre>
 *
 * <p><b>小牌面的现状</b>：这里放的是 <b>128×176 全尺寸</b>牌面（和 {@link TileAtlas} 的
 * 3D 牌面 1:1），不再是 32×44。GUI scale 2 下，14 张手牌的格子约 26×35 逻辑像素 =
 * 52×70 物理像素；32×44 的源会被放大，必然糊。全尺寸 GUI 图集没有 mipmap，
 * 缩到 52×70 是真正的降采样。</p>
 *
 * <p>矩形格式统一是 <b>{@code {x, y, w, h}}</b>（注意：{@link TileAtlas} 用的是
 * {@code {x0,y0,x1,y1}}，两者不一样，别抄错）。</p>
 */
public final class UiAtlas {

    /** 图集边长。 */
    public static final int SIZE = 1024;

    // ================================================================
    // 九宫格（面板 / 按钮一套尺寸）
    // ================================================================

    /** 九宫格源块边长 = {@link #BORDER_PX} × 3。 */
    public static final int NINE_SRC = 12;
    /** 边框宽度：四角是 4×4，四边各 4 宽，中间 4×4 拉伸。 */
    public static final int BORDER_PX = 4;

    /** 面板。 */
    public static final int[] PANEL = {0, 0, NINE_SRC, NINE_SRC};

    /** 按钮四种状态。 */
    public static final int BTN_NORMAL = 0;
    public static final int BTN_HOVER = 1;
    public static final int BTN_PRESSED = 2;
    public static final int BTN_DISABLED = 3;
    public static final int BTN_STATES = 4;

    /** 分隔线（横向拉伸）。 */
    public static final int[] DIVIDER = {0, 12, 8, 2};

    // ================================================================
    // 图标
    // ================================================================

    /** 图标边长。 */
    public static final int ICON_SIZE = 16;
    /** 图标个数。 */
    public static final int ICONS = 6;

    public static final int ICON_SEAT = 0;     // 座位 / 人
    public static final int ICON_DICE = 1;     // 骰子
    public static final int ICON_TILE = 2;     // 一张牌
    public static final int ICON_WALLET = 3;   // 钱袋
    public static final int ICON_CLOCK = 4;    // 时钟
    public static final int ICON_DOTS = 5;     // 点数

    /** 图标行起始 y。 */
    public static final int ICON_Y = 16;

    // ================================================================
    // 小牌面
    // ================================================================

    /** 一个小牌面的尺寸：和 {@code table_atlas} 的 128×176 <b>1:1</b>。 */
    public static final int MINI_W = 128;
    public static final int MINI_H = 176;
    /** 每行放几个。 */
    public static final int MINI_COLS = 8;
    /** 小牌面区左上角。 */
    public static final int MINI_X0 = 0;
    public static final int MINI_Y0 = 32;
    /** 牌种数量、牌背 / 牌侧槽位（和 {@link TileAtlas} 一致）。 */
    public static final int MINI_KINDS = 34;
    public static final int MINI_BACK = 34;
    public static final int MINI_SIDE = 35;
    /** 一共 36 个槽 → 5 行（最后一行只用 4 格）。 */
    public static final int MINI_ROWS = 5;

    private UiAtlas() {
    }

    /** 面板九宫格的源矩形 {@code {x,y,w,h}}。 */
    public static int[] panel() {
        return copy(PANEL);
    }

    /** 按钮状态（{@link #BTN_NORMAL} 等）的源矩形。 */
    public static int[] button(int state) {
        int s = Math.floorMod(state, BTN_STATES);
        return new int[] {PANEL[0] + (s + 1) * NINE_SRC, PANEL[1], NINE_SRC, NINE_SRC};
    }

    /** 分隔线源矩形。 */
    public static int[] divider() {
        return copy(DIVIDER);
    }

    /** 图标（{@link #ICON_SEAT} 等）的源矩形。 */
    public static int[] icon(int id) {
        int i = Math.floorMod(id, ICONS);
        return new int[] {i * ICON_SIZE, ICON_Y, ICON_SIZE, ICON_SIZE};
    }

    /** 牌种 → 小牌面槽位；看不见牌面的（{@code kind < 0}）回落到牌背。 */
    public static int miniSlot(int kind) {
        return (kind >= 0 && kind < MINI_KINDS) ? kind : MINI_BACK;
    }

    /** 小牌面槽位的源矩形。 */
    public static int[] mini(int slot) {
        int s = Math.floorMod(slot, MINI_COLS * MINI_ROWS);
        int col = s % MINI_COLS;
        int row = s / MINI_COLS;
        return new int[] {MINI_X0 + col * MINI_W, MINI_Y0 + row * MINI_H, MINI_W, MINI_H};
    }

    // ================================================================
    // 一致性检查（{@code LayoutTest} 用）
    // ================================================================

    /** 所有矩形是否都落在图集范围里、且互不重叠。 */
    public static boolean wellFormed() {
        int[][] all = new int[1 + BTN_STATES + 1 + ICONS + MINI_COLS * MINI_ROWS][];
        int n = 0;
        all[n++] = panel();
        for (int s = 0; s < BTN_STATES; s++) {
            all[n++] = button(s);
        }
        all[n++] = divider();
        for (int i = 0; i < ICONS; i++) {
            all[n++] = icon(i);
        }
        for (int s = 0; s < MINI_COLS * MINI_ROWS; s++) {
            all[n++] = mini(s);
        }
        for (int i = 0; i < n; i++) {
            if (!inside(all[i])) {
                return false;
            }
            for (int j = i + 1; j < n; j++) {
                if (overlaps(all[i], all[j])) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean inside(int[] r) {
        return r[0] >= 0 && r[1] >= 0 && r[0] + r[2] <= SIZE && r[1] + r[3] <= SIZE;
    }

    private static boolean overlaps(int[] a, int[] b) {
        return a[0] < b[0] + b[2] && b[0] < a[0] + a[2]
                && a[1] < b[1] + b[3] && b[1] < a[1] + a[3];
    }

    private static int[] copy(int[] src) {
        return src.clone();
    }
}
