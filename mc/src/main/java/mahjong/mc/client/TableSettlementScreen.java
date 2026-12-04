package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;
import mahjong.mc.wire.PublicTable;

/**
 * D4：<b>结算面板</b> —— A3 之后换成了国风卡片。
 *
 * <p>一局打完自动摊开：谁胡的、什么牌、几倍、番种明细、四家「收 / 付 / 净」、
 * 自己的余额、截断说明，加一颗「确认下一局」。数据仍然走公开视图的 NBT（没新开包）。</p>
 *
 * <p>别人的<b>钱包余额</b>不在公开视图里，所以这里只显示"收 / 付 / 净"，只有自己那行显示托管。</p>
 */
public final class TableSettlementScreen extends Screen {

    /** 卡片的最大宽度；实际宽度会按窗口收窄（见 {@link #init()}）。 */
    private static final int CARD_MAX_W = 344;
    /**
     * 卡片高度。
     *
     * <p>不能太贪：GUI 缩放到 2 时窗口只有 240 逻辑像素高，218 的卡片会压到物品栏
     * （实机截图确认过）。192 刚好在物品栏上方留出缝。</p>
     */
    private static final int CARD_H = 192;
    private static final int PAD = 14;

    private final BlockPos table;

    private PublicTable view;
    private PublicTable.Settlement settlement;
    private ClientboundSeatState state;

    private int cardLeft;
    private int cardTop;
    /**
     * 这一帧的卡片宽度。
     *
     * <p>以前写死 344：GUI 逻辑宽 < 344 时（例如 640×480 窗口、scale 2 → 320 逻辑像素）
     * 卡片会左右各被裁掉 12px，按钮和"收/付/净"一起露在屏幕外。现在按窗口收窄，
     * 列宽本来就是从卡片左边算的，所以 304 宽也放得下。</p>
     */
    private int cardW;
    /** 上一次建按钮时的状态版本：状态包晚到几拍，到了要重建按钮（否则"确认"永远不出现）。 */
    private int lastStateVersion = -1;

    public TableSettlementScreen(BlockPos table) {
        super(Component.literal("本局结算"));
        this.table = table;
    }

    @Override
    protected void init() {
        view = TableBlockEntity.view(table);
        settlement = view == null ? null : view.settlement();
        state = ClientSeatStates.get(table);
        lastStateVersion = ClientSeatStates.version();

        cardW = Math.min(CARD_MAX_W, this.width - 16);
        cardLeft = (this.width - cardW) / 2;
        cardTop = (this.height - CARD_H) / 2;

        int y = cardTop + CARD_H - 26;
        if (needsConfirm()) {
            addRenderableWidget(UiButton.of(cardLeft + PAD, y, 100, 18,
                    Component.literal("确认下一局"), b -> {
                        ServerboundAction.send(table, ServerboundAction.INTENT_CONFIRM, null, -1);
                        onClose();
                    }));
            addRenderableWidget(UiButton.of(cardLeft + cardW - PAD - 100, y, 100, 18,
                    Component.literal("关闭"), b -> onClose()));
        } else {
            addRenderableWidget(UiButton.of(cardLeft + (cardW - 100) / 2, y, 100, 18,
                    Component.literal("关闭"), b -> onClose()));
        }
    }

    /**
     * 每 tick 刷新一次数据：公开视图（结算）和状态包（确认没确认）不是同一时刻到的，
     * 而且状态会在"有人确认/超时踢人"时变 —— 不刷新的话按钮就会停在旧结论上。
     */
    @Override
    public void tick() {
        if (ClientSeatStates.version() != lastStateVersion) {
            this.clearWidgets();
            this.init();
            return;
        }
        view = TableBlockEntity.view(table);
        settlement = view == null ? null : view.settlement();
        state = ClientSeatStates.get(table);
    }

    private boolean needsConfirm() {
        return state != null && !state.confirmed
                && (state.tablePhase == Table.Phase.SETTLING
                || (state.tablePhase == Table.Phase.WAITING && state.handNumber > 0));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        UiKit.panel(g, cardLeft, cardTop, cardW, CARD_H);

        int cx = cardLeft + cardW / 2;
        int x = cardLeft + PAD;
        int y = cardTop + 8;

        UiKit.title(g, this.font, title(), cx, y, cardW - 2 * PAD);
        y += this.font.lineHeight + 8;

        if (settlement == null) {
            UiKit.label(g, this.font, "这一局还没结束（没有结算数据）", x, y + 6, UiTheme.TEXT_DIM);
            super.render(g, mouseX, mouseY, partialTick);
            return;
        }

        // 真钱桌流局时 settlement() 是空的（账本被 voidHand 丢掉），这时不能按"得分"显示 ——
        // 以状态包里的模式为准，缺了才退回结算自己的标记。
        boolean money = settlement.money() || (state != null && state.mode == Table.Mode.MONEY);

        // 表头
        int cSeat = x;
        int cName = x + 26;
        int cA = x + 130;
        int cB = x + 180;
        int cC = x + 230;
        int dim = UiTheme.TEXT_DIM;
        UiKit.label(g, this.font, "座位", cSeat, y, dim);
        UiKit.label(g, this.font, "名字", cName, y, dim);
        if (money) {
            UiKit.label(g, this.font, "收", cA, y, dim);
            UiKit.label(g, this.font, "付", cB, y, dim);
            UiKit.label(g, this.font, "净", cC, y, dim);
        } else {
            UiKit.label(g, this.font, "本局得分", cA, y, dim);
        }
        y += 11;
        UiKit.divider(g, x, y, cardW - 2 * PAD);
        y += 4;

        for (Seat s : Seat.values()) {
            int i = s.index();
            boolean mine = state != null && state.seat == i;
            int color = mine ? UiTheme.TEXT_GOLD : UiTheme.TEXT_BODY;
            UiKit.label(g, this.font, (mine ? "▶ " : "  ") + s.label(), cSeat, y, color);
            UiKit.label(g, this.font, clamp(settlement.names()[i], 9), cName, y,
                    settlement.winner() == i ? UiTheme.TEXT_GOOD : color);
            if (money) {
                String received = settlement.received()[i] == 0 ? "—" : "+" + settlement.received()[i];
                String paid = settlement.paid()[i] == 0 ? "—" : "-" + settlement.paid()[i];
                int net = settlement.net(i);
                String netText = net == 0 ? "0" : (net > 0 ? "+" + net : String.valueOf(net));
                int netColor = net > 0 ? UiTheme.TEXT_GOOD : (net < 0 ? UiTheme.TEXT_BAD : color);
                UiKit.label(g, this.font, received, cA, y, color);
                UiKit.label(g, this.font, paid, cB, y, color);
                UiKit.label(g, this.font, netText, cC, y, netColor);
            } else {
                int score = settlement.scores()[i];
                UiKit.label(g, this.font, score == 0 ? "—" : "+" + score, cA, y,
                        score > 0 ? UiTheme.TEXT_GOOD : color);
            }
            y += 12;
        }

        y += 3;
        if (settlement.parts().length > 0) {
            UiKit.label(g, this.font, "倍数明细：" + String.join(" · ", settlement.parts()),
                    x, y, UiTheme.TEXT_GOLD);
            y += 12;
        }
        if (money && settlement.owed().length == 4) {
            boolean truncated = false;
            for (int i = 0; i < 4; i++) {
                if (settlement.owed()[i] > settlement.paid()[i]) {
                    truncated = true;
                }
            }
            if (truncated) {
                UiKit.label(g, this.font, "有人的应付被余额截断（见下方说明）", x, y, UiTheme.TEXT_BAD);
                y += 12;
            }
        }
        if (settlement.notes().length > 0) {
            for (String note : settlement.notes()) {
                if (y > cardTop + CARD_H - 48) {
                    break;
                }
                UiKit.label(g, this.font, "· " + clamp(note, 42), x, y, UiTheme.TEXT_DIM);
                y += UiTheme.LINE_H;
            }
        }

        // 自己那一份（别人的余额不在公开视图里）
        if (state != null) {
            String mine = money
                    ? "你（" + Seat.of(state.seat).label() + "）：托管 " + state.escrow + " 钻"
                    : "你（" + Seat.of(state.seat).label() + "）：记分桌";
            UiKit.label(g, this.font, mine, x, cardTop + CARD_H - 42, UiTheme.TEXT_GOLD);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------

    private String title() {
        if (view == null) {
            return "本局结算";
        }
        String head = "第 " + view.handNumber() + " 局 · ";
        if (settlement == null) {
            return head + "进行中";
        }
        return switch (settlement.reason()) {
            case WIN -> head + Seat.of(settlement.winner()).label() + "家 和牌 "
                    + (settlement.winTile() < 0 ? "?" : Tile.name(settlement.winTile()))
                    + " ×" + settlement.multiplier()
                    + (settlement.winFrom() < 0
                    ? " 自摸" : " 点炮 " + Seat.of(settlement.winFrom()).label() + "家");
            case DRAW -> head + "流局（本局作废，押注退回）";
            case ABORTED -> head + "中止（有人离桌，本局作废）";
            default -> head + "结算";
        };
    }

    private static String clamp(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    // ------------------------------------------------------------------
    // 开发自测（`autotest-client.bat` 用：代码替玩家点按钮）
    // ------------------------------------------------------------------

    /** 点第一个可点的按钮，返回它的文案（没有返回 null）。 */
    public String devClickFirstActive() {
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button && button.active) {
                String label = button.getMessage().getString();
                MahjongMod.LOG.info("[mahjong client] 结算面板按钮：{}", label);
                button.onClick(button.getX() + button.getWidth() / 2.0,
                        button.getY() + button.getHeight() / 2.0);
                return label;
            }
        }
        return null;
    }

    public boolean devHasActiveButton() {
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button && button.active) {
                return true;
            }
        }
        return false;
    }

    public int devButtonCount() {
        int n = 0;
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button) {
                n++;
            }
        }
        return n;
    }
}
