package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.game.Table;
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/**
 * D1 的详细信息面板（M 键）—— <b>A3 之后换成了国风卡片</b>。
 *
 * <p>以前是"左上角一行行左对齐堆文字"，六个界面里最不像界面的一个。现在是一张
 * 居中卡片：标题 + 三行信息 + <b>手牌直接画成牌面</b> + 底部三颗按钮。</p>
 *
 * <p>手牌从文字改成牌面不只是好看：14 张写成"2万 2万 5万…"大约 50 个字符，
 * 在 854×480 下会顶到面板外面；画成 16×22 的牌面正好一行放下，而且和桌面上、
 * 和选牌层里是同一张图。</p>
 */
public final class TableScreen extends Screen {

    /** 卡片尺寸。 */
    private static final int CARD_W = 300;
    private static final int CARD_H = 122;

    private final BlockPos table;

    private int cardLeft;
    private int cardTop;

    public TableScreen(BlockPos table) {
        super(Component.literal("麻将桌 · 详情"));
        this.table = table;
    }

    @Override
    protected void init() {
        cardLeft = (this.width - CARD_W) / 2;
        cardTop = (this.height - CARD_H) / 2;

        // 三颗大小一致的按钮排在卡片底部
        int bw = 92;
        int gap = 4;
        int x = cardLeft + (CARD_W - (bw * 3 + gap * 2)) / 2;
        int y = cardTop + CARD_H - 26;

        // 理牌（D6）：不靠 R 键 —— Screen 打开时按键不会触发 KeyMapping
        UiButton sort = UiButton.of(x, y, bw, 18,
                Component.literal("理牌：" + ClientHands.mode().label()), b -> {
                    var mode = ClientHands.cycleMode();
                    ((UiButton) b).relabel("理牌：" + mode.label());
                });
        addRenderableWidget(sort);

        x += bw + gap;
        addRenderableWidget(UiButton.icon(x, y, bw, 18, Component.literal("平面图"),
                mahjong.mc.layout.UiAtlas.ICON_TILE, b -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new TableMapScreen(this.table));
                    }
                }));

        x += bw + gap;
        addRenderableWidget(UiButton.icon(x, y, bw, 18, Component.literal("座位"),
                mahjong.mc.layout.UiAtlas.ICON_SEAT, b -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new TableSeatScreen(this.table));
                    }
                }));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        UiKit.panel(g, cardLeft, cardTop, CARD_W, CARD_H);

        int cx = cardLeft + CARD_W / 2;
        UiKit.title(g, this.font, "麻将桌 · 详情", cx, cardTop + 8, CARD_W - 24);

        ClientboundSeatState state = ClientSeatStates.get(table);
        int x = cardLeft + 14;
        int y = cardTop + 28;
        if (state == null || !ClientSeatStates.fresh(table, 1500)) {
            UiKit.label(g, this.font, "还没收到牌桌状态", x, y, UiTheme.TEXT_DIM);
            super.render(g, mouseX, mouseY, partialTick);
            return;
        }

        UiKit.label(g, this.font,
                "第 " + state.handNumber + " 局 · " + Seat.of(state.seat).label()
                        + " · " + modeName(state.mode) + (state.scoreLocked ? "（锁只记分）" : ""),
                x, y, UiTheme.TEXT_BODY);
        y += UiTheme.ROW_H;
        UiKit.label(g, this.font, "托管 " + state.escrow + " 钻 · 牌墙 " + state.wall + " 张",
                x, y, UiTheme.TEXT_BODY);
        y += UiTheme.ROW_H;
        if (state.presenting) {
            UiKit.label(g, this.font, "发牌中…", x, y, UiTheme.TEXT_GOLD);
        } else {
            UiKit.label(g, this.font, turnText(state), x, y,
                    state.waitingSeat == state.seat ? UiTheme.TEXT_GOLD : UiTheme.TEXT_DIM);
        }

        // 手牌：直接画牌面（16 宽 × 22 高，14 张 + 13 个 2px 缝 = 250，正好放得下）
        y += UiTheme.ROW_H + 4;
        ClientHands.View hand = ClientHands.get(table);
        if (hand != null && hand.kinds().length > 0) {
            int tw = 16;
            int gap = 2;
            int th = UiKit.tileHeight(tw);
            int startX = cardLeft + (CARD_W - (tw * hand.kinds().length + gap * (hand.kinds().length - 1))) / 2;
            for (int i = 0; i < hand.kinds().length; i++) {
                UiKit.tileIcon(g, startX + i * (tw + gap), y, tw, th, hand.kinds()[i]);
            }
        }

        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, "Esc 关闭", cx, cardTop + CARD_H + 6, UiTheme.TEXT_DIM);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------

    private static String modeName(Table.Mode mode) {
        return mode == Table.Mode.MONEY ? "真钱" : "只记分";
    }

    private static String turnText(ClientboundSeatState state) {
        String seconds = state.remainingTicks >= 0
                ? "（还剩 " + ((state.remainingTicks + 19) / 20) + " 秒）" : "";
        if (state.tablePhase == Table.Phase.WAITING) {
            if (TableInputScreen.needsConfirm(state)) {
                return "请确认下一局" + seconds;
            }
            return "筹备中/等人" + seconds;
        }
        if (state.tablePhase == Table.Phase.SETTLING) {
            return (state.confirmed ? "已确认，等其他人" : "请确认下一局") + seconds;
        }
        if (state.waitingSeat == state.seat) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "轮到你了（" + what + "）" + seconds;
        }
        if (state.waitingSeat >= 0) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "等 " + Seat.of(state.waitingSeat).label() + " 家 " + what;
        }
        return "—";
    }
}
