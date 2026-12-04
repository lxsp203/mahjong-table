package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.TableSnapshot;
import mahjong.mc.layout.TileAtlas;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.wire.PublicTable;

/**
 * D2 平面图：一张可查看的**俯视图**。
 *
 * <p>解决的是物理可见性问题（README D2 / 坑 #29）：对面的牌河在 5~6 格之外、方位字又挡着桌心的骰子。
 * 真实牌桌上这也没救，所以用 UI 解决 —— 这里把四家手牌张数、牌河、副露、牌墙、骰子、轮到谁
 * 全部摊在一张 2D 图上。</p>
 *
 * <h2>数据从哪来</h2>
 * <ul>
 *   <li>{@link TableBlockEntity#snapshotFor()}：公开视图 + 自己那一份手牌（已经有脱敏，
 *       别人的暗杠是 {@code -1}，别人的手牌只有张数）</li>
 *   <li>{@link TableBlockEntity#view(BlockPos)}：局号、庄家、骰子、开牌墩</li>
 *   <li>{@link ClientSeatStates}：轮到谁、倒计时、托管</li>
 * </ul>
 * <b>不新增网络包</b>：D2 是"把已经发给客户端的东西换个画法"。
 *
 * <h2>朝向</h2>
 * 永远把**自己那一侧放在下方**（真实牌桌的摆法）。旋转量由"我坐哪家"决定，
 * 和 3D 桌面的方位一致：我＝下，下家＝左（因为物理坐标是 +X 东 / +Z 南）。
 *
 * <h2>画法</h2>
 * 牌面直接 blit 图集里的小图（{@link TileAtlas#rect(int)}），所以这张图上的牌长得和桌面上的一样。
 * 所有牌一律**正着画**（不跟着四边旋转）—— 俯视图是给人读的，转着读更累。
 */
public final class TableMapScreen extends Screen {

    private static final ResourceLocation ATLAS =
            new ResourceLocation(MahjongMod.MODID, "textures/block/table_atlas.png");

    /** 手牌：基准尺寸（按 side=360 设计，其余窗口按比例缩）。 */
    private static final int HAND_W = 12;
    private static final int HAND_H = 16;
    /** 副露：略小。 */
    private static final int MELD_W = 10;
    private static final int MELD_H = 14;
    /** 牌河：24 格（6 列 × 4 行）。 */
    private static final int RIVER_W = 8;
    private static final int RIVER_H = 11;
    private static final int RIVER_COLS = 6;
    private static final int RIVER_ROWS = 4;

    /** 设计基准：这张图是照着 360×360 的方格调的，窗口小了整体等比缩。 */
    private static final int BASE = 360;

    /** 三条带子离桌边的深度（像素）。 */
    private static final int HAND_DEPTH = 6;
    private static final int MELD_DEPTH = 28;
    private static final int RIVER_DEPTH = 48;

    // A3：颜色统一走 UiTheme，不再自带一套
    private static final int BG = 0xE612201B;                      // 地图内层底：比面板更深一档
    private static final int BORDER = UiTheme.PANEL_BORDER;
    private static final int TEXT = UiTheme.TEXT_BODY;
    private static final int DIM = UiTheme.TEXT_DIM;
    private static final int HILITE = UiTheme.TEXT_GOLD;
    private static final int MINE = UiTheme.TEXT_GOOD;

    private final BlockPos table;

    /** 本次渲染算出来的几何（init 里窗口尺寸可能还没定，所以放在 render 里算）。 */
    private int left;
    private int top;
    private int side;
    private int cx;
    private int cy;
    /** 缩放后的实际像素尺寸。 */
    private int handW;
    private int handH;
    private int meldW;
    private int meldH;
    private int riverW;
    private int riverH;
    private int gap;
    private int handDepth;
    private int meldDepth;
    private int riverDepth;

    /** 只打一次诊断日志，方便调布局。 */
    private static boolean logged;

    public TableMapScreen(BlockPos table) {
        super(Component.literal("牌桌平面图"));
        this.table = table;
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);

        Minecraft mc = Minecraft.getInstance();
        TableBlockEntity be = blockEntity(mc);
        if (be == null) {
            g.drawCenteredString(this.font, "还没收到这张桌子的视图", this.width / 2, this.height / 2, DIM);
            return;
        }
        TableSnapshot snap = be.snapshotFor();
        PublicTable view = TableBlockEntity.view(this.table);
        ClientboundSeatState state = ClientSeatStates.get(this.table);

        computeGeometry();
        int viewer = snap.viewerSeat() < 0 ? 0 : snap.viewerSeat();

        // 卡片：正好框住地图（4px 边框画在地图外面，不占任何牌位）
        UiKit.panel(g, this.left - 4, this.top - 4, this.side + 8, this.side + 8);
        g.fill(this.left, this.top, this.left + this.side, this.top + this.side, BG);

        // 四家
        for (Seat s : Seat.values()) {
            int rel = (s.index() - viewer + 4) & 3;          // 0 下 1 左 2 上 3 右
            TableSnapshot.SeatState st = snap.seats()[s.index()];
            boolean mine = s.index() == snap.viewerSeat();
            boolean winner = s.index() == snap.winnerSeat();
            drawHand(g, rel, s, st, snap, mine, winner);
            drawMelds(g, rel, st);
            drawRiver(g, rel, st);
            drawSideLabel(g, rel, s, view, mine, winner, state);
        }

        drawCenter(g, view, snap, state);
        drawFooter(g, state);
    }

    private void computeGeometry() {
        int avail = Math.min(this.width - 70, this.height - 80);
        this.side = Math.max(150, Math.min(360, avail));
        this.left = (this.width - this.side) / 2;
        this.top = (this.height - this.side) / 2 + 2;
        this.cx = this.left + this.side / 2;
        this.cy = this.top + this.side / 2;

        // 所有尺寸按 side 等比缩 —— 以前写死 12×16，窗口一窄（GUI scale 2）14 张牌就会撑出边框。
        double k = this.side / (double) BASE;
        this.gap = Math.max(1, (int) Math.round(1 * k));
        this.handW = Math.max(5, (int) Math.round(HAND_W * k));
        this.handH = Math.max(7, (int) Math.round(HAND_H * k));
        this.meldW = Math.max(4, (int) Math.round(MELD_W * k));
        this.meldH = Math.max(6, (int) Math.round(MELD_H * k));
        this.riverW = Math.max(4, (int) Math.round(RIVER_W * k));
        this.riverH = Math.max(5, (int) Math.round(RIVER_H * k));
        this.handDepth = Math.max(2, (int) Math.round(HAND_DEPTH * k));
        this.meldDepth = Math.max(this.handDepth + this.handH + 2, (int) Math.round(MELD_DEPTH * k));
        this.riverDepth = Math.max(this.meldDepth + this.meldH + 2, (int) Math.round(RIVER_DEPTH * k));

        if (!logged) {
            logged = true;
            MahjongMod.LOG.info("[mahjong] map: gui={}x{} side={} handTile={}x{} riverTile={}x{}",
                    this.width, this.height, this.side, this.handW, this.handH, this.riverW, this.riverH);
        }
    }

    // ---- 三条带子 ----

    /** 手牌：自己的看得见，别人的只画张数。 */
    private void drawHand(GuiGraphics g, int rel, Seat s, TableSnapshot.SeatState st,
                          TableSnapshot snap, boolean mine, boolean winner) {
        int n = st.handCount();
        int[] faces = mine ? snap.viewerHand() : (winner ? snap.winnerHand() : null);
        int step = alongStep(rel, this.handW, this.handH);
        int start = (this.side - (n * step - this.gap)) / 2;
        for (int i = 0; i < n; i++) {
            int kind = faces != null && i < faces.length ? faces[i] : -1;
            drawTile(g, rel, start + i * step, this.handDepth, this.handW, this.handH, kind);
        }
        if (mine) {
            // 自己这一边标一条绿色基线，一眼看出"我在下面"
            int d = this.handDepth + this.handH + 1;
            int[] p = place(rel, 0, d, this.side, 1);
            g.fill(p[0], p[1], p[0] + (rel % 2 == 0 ? this.side : 1), p[1] + (rel % 2 == 0 ? 1 : this.side), MINE);
        }
    }

    /** 副露：一组一截，暗杠的 -1 会画成牌背（TileAtlas.slot 处理）。 */
    private void drawMelds(GuiGraphics g, int rel, TableSnapshot.SeatState st) {
        java.util.List<int[]> melds = st.melds();
        if (melds.isEmpty()) {
            return;
        }
        int step = alongStep(rel, this.meldW, this.meldH);
        int total = 0;
        for (int[] m : melds) {
            total += m.length * step - this.gap + 3;
        }
        total -= 3;
        int along = (this.side - total) / 2;
        for (int[] m : melds) {
            for (int kind : m) {
                drawTile(g, rel, along, this.meldDepth, this.meldW, this.meldH, kind);
                along += step;
            }
            along += 3;
        }
    }

    /** 牌河：24 格，从外圈往桌心长。 */
    private void drawRiver(GuiGraphics g, int rel, TableSnapshot.SeatState st) {
        int[] river = st.river();
        int cols = RIVER_COLS;
        int total = cols * (this.riverW + this.gap) - this.gap;
        int start = (this.side - total) / 2;
        int n = Math.min(river.length, RIVER_COLS * RIVER_ROWS);
        for (int i = 0; i < n; i++) {
            int col = i % RIVER_COLS;
            int row = i / RIVER_COLS;
            int along = start + col * (this.riverW + this.gap);
            int depth = this.riverDepth + row * (this.riverH + this.gap);
            drawTile(g, rel, along, depth, this.riverW, this.riverH, river[i]);
        }
    }

    /** 方位字 + 庄/我/当前行动者。 */
    private void drawSideLabel(GuiGraphics g, int rel, Seat s, PublicTable view,
                               boolean mine, boolean winner, ClientboundSeatState state) {
        StringBuilder sb = new StringBuilder(s.label());
        if (view != null && view.dealer() == s) {
            sb.append(" 庄");
        }
        if (mine) {
            sb.append(" 我");
        }
        if (winner) {
            sb.append(" 胡");
        }
        int color = winner ? HILITE : (mine ? MINE : DIM);
        int w = this.font.width(sb.toString());
        switch (rel) {
            case 0 -> g.drawString(this.font, sb.toString(), this.cx - w / 2, this.top + this.side + 8, color, false);
            case 2 -> g.drawString(this.font, sb.toString(), this.cx - w / 2, this.top - 15, color, false);
            case 1 -> g.drawString(this.font, sb.toString(), this.left - w - 7, this.cy - 4, color, false);
            default -> g.drawString(this.font, sb.toString(), this.left + this.side + 7, this.cy - 4, color, false);
        }
        // 当前在等这一家：在它那条带子内侧画一道亮边
        if (state != null && state.waitingSeat == s.index() && state.waitingSeat >= 0) {
            int[] p = place(rel, 0, 2, this.side, 2);
            if (rel % 2 == 0) {
                g.fill(p[0], p[1], p[0] + this.side, p[1] + 2, HILITE);
            } else {
                int[] q = place(rel, 0, 0, 2, this.side);
                g.fill(q[0], q[1], q[0] + 2, q[1] + this.side, HILITE);
            }
        }
    }

    // ---- 中间 ----

    private void drawCenter(GuiGraphics g, PublicTable view, TableSnapshot snap, ClientboundSeatState state) {
        int y = this.cy - 26;

        String wall = String.valueOf(snap.wallRemaining());
        g.drawCenteredString(this.font, "牌墙 " + wall + " 张", this.cx, y, TEXT);
        y += 12;

        if (view != null) {
            // 两颗骰子：直接用图集里的骰子面
            int d = 16;
            drawSprite(g, this.cx - d - 2, y, d, d, TileAtlas.diceRect(view.dieA()));
            drawSprite(g, this.cx + 2, y, d, d, TileAtlas.diceRect(view.dieB()));
            y += d + 4;
            String who = "第 " + view.handNumber() + " 局 · 庄 " + view.dealer().label();
            g.drawCenteredString(this.font, who, this.cx, y, DIM);
            y += 11;
        }

        String turn = turnText(state);
        g.drawCenteredString(this.font, turn, this.cx, y, HILITE);
    }

    /**
     * 页脚：<b>放到卡片上方的右侧</b>，不再钉在窗口底部。
     *
     * <p>以前固定画在 {@code height - 12}，GUI 缩放到 2 时窗口只有 240 逻辑像素高，
     * 这一行正好压在物品栏上（截图里能看到）。现在和标题同一行：标题在卡片左上角外，
     * 页脚右对齐到窗口右边 —— 两段都在卡片上方，永远不会碰到物品栏。</p>
     *
     * <p>文案也缩短了：模式（真钱/只记分）已经在 M / J 里，这里只留"Esc + 托管"，
     * 免得 320 逻辑宽时和中间的方位字撞上。</p>
     */
    private void drawFooter(GuiGraphics g, ClientboundSeatState state) {
        String hint = "Esc 关闭";
        if (state != null) {
            hint += " · 托管 " + state.escrow + " 钻";
        }
        int w = this.font.width(hint);
        g.drawString(this.font, hint, this.width - 8 - w, this.top - 15, DIM, false);
        // 标题放在卡片左上角的外面一行 —— 和上方方位字同一个高度，但一个靠左、一个居中
        g.drawString(this.font, this.title.getString(), this.left - 4, this.top - 15, TEXT, false);
    }

    private static String turnText(ClientboundSeatState state) {
        if (state == null) {
            return "";
        }
        if (state.presenting) {
            return "发牌中…";
        }
        if (state.tablePhase == Table.Phase.SETTLING) {
            return state.confirmed ? "已确认，等其他人" : "请确认下一局";
        }
        if (state.tablePhase == Table.Phase.WAITING) {
            return "筹备中";
        }
        if (state.waitingSeat < 0) {
            return "";
        }
        String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
        String who = state.waitingSeat == state.seat ? "你" : Seat.of(state.waitingSeat).label();
        String secs = state.remainingTicks >= 0 ? "（" + ((state.remainingTicks + 19) / 20) + "s）" : "";
        return "等 " + who + " " + what + secs;
    }

    // ------------------------------------------------------------------
    // 几何 + 画牌
    // ------------------------------------------------------------------

    /** 沿某一边前进的步长：上下两条是横向，左右两条是纵向。 */
    private int alongStep(int rel, int w, int h) {
        return (rel % 2 == 0 ? w : h) + this.gap;
    }

    /**
     * 局部坐标 → 屏幕坐标。
     *
     * @param rel   0 下 / 1 左 / 2 上 / 3 右
     * @param along 沿着这一边的偏移（像素，从"这一边读起来的上/左端"算）
     * @param depth 从桌边往桌心的深度（像素）
     * @param w     要放的宽度
     * @param h     要放的高度
     * @return {@code {x, y}}
     */
    private int[] place(int rel, int along, int depth, int w, int h) {
        int x = switch (rel) {
            case 0 -> this.left + along;
            case 1 -> this.left + depth;
            case 2 -> this.left + this.side - along - w;
            default -> this.left + this.side - depth - w;
        };
        int y = switch (rel) {
            case 0 -> this.top + this.side - depth - h;
            case 1 -> this.top + along;
            case 2 -> this.top + depth;
            default -> this.top + this.side - along - h;
        };
        return new int[] {x, y};
    }

    /** 画一张牌：kind &lt; 0 自动变牌背。 */
    private void drawTile(GuiGraphics g, int rel, int along, int depth, int w, int h, int kind) {
        int[] p = place(rel, along, depth, w, h);
        int[] r = TileAtlas.rect(TileAtlas.slot(kind));
        g.blit(ATLAS, p[0], p[1], w, h, r[0], r[1], TileAtlas.FACE_W, TileAtlas.FACE_H,
                TileAtlas.SIZE, TileAtlas.SIZE);
    }

    /** 画一个图集里的方块（骰子）。 */
    private void drawSprite(GuiGraphics g, int x, int y, int w, int h, int[] rect) {
        int rw = rect[2] - rect[0];
        int rh = rect[3] - rect[1];
        g.blit(ATLAS, x, y, w, h, rect[0], rect[1], rw, rh, TileAtlas.SIZE, TileAtlas.SIZE);
    }

    private static void outline(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        g.fill(x0, y0, x1, y0 + 1, color);
        g.fill(x0, y1 - 1, x1, y1, color);
        g.fill(x0, y0, x0 + 1, y1, color);
        g.fill(x1 - 1, y0, x1, y1, color);
    }

    private TableBlockEntity blockEntity(Minecraft mc) {
        if (mc.level == null) {
            return null;
        }
        BlockEntity be = mc.level.getBlockEntity(this.table);
        return be instanceof TableBlockEntity t ? t : null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** 牌名（调试 / 以后加 tooltip 用）。 */
    static String tileName(int kind) {
        return kind < 0 ? "" : Tile.name(kind);
    }
}
