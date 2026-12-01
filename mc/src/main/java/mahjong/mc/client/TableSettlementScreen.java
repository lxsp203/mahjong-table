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
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;
import mahjong.mc.wire.PublicTable;

/**
 * D4：**结算面板**。
 *
 * <p>以前一局打完只有聊天栏一行字："谁胡的、多少倍、收付多少"。倍数怎么来的（碰碰胡 ×2、
 * 清一色 ×4…）、谁付谁收、自己余额变成多少，全要玩家自己算。这个面板把
 * {@link PublicTable.Settlement} 摊开：标题一行，四家一张表，下面是番种明细和截断说明。</p>
 *
 * <p><b>数据来源</b>：公开视图（方块实体 NBT）里的结算块 + 本人的状态包（确认没确认、托管多少）。
 * 别人的<b>钱包余额</b>不在公开视图里，所以这里只显示"收 / 付 / 净"，只有自己那行显示余额。</p>
 *
 * <p>局末自动弹一次（见 {@link ClientEvents}），也可以按 {@code M} 重新打开。</p>
 */
public final class TableSettlementScreen extends Screen {

    private final BlockPos table;

    private PublicTable view;
    private PublicTable.Settlement settlement;
    private ClientboundSeatState state;

    private int panelLeft;
    private int panelTop;
    private int panelRight;
    private int panelBottom;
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

        int w = 336;
        int h = 214;
        panelLeft = (width - w) / 2;
        panelTop = (height - h) / 2;
        panelRight = panelLeft + w;
        panelBottom = panelTop + h;

        int center = (panelLeft + panelRight) / 2;
        if (needsConfirm()) {
            addRenderableWidget(Button.builder(Component.literal("确认下一局"), b -> {
                ServerboundAction.send(table, ServerboundAction.INTENT_CONFIRM, null, -1);
                onClose();
            }).bounds(center - 106, panelBottom - 28, 100, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(center + 6, panelBottom - 28, 100, 20).build());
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
        g.fill(panelLeft, panelTop, panelRight, panelBottom, 0xE0141414);
        g.fill(panelLeft, panelTop, panelRight, panelTop + 1, 0x60FFFFFF);

        int x = panelLeft + 14;
        int y = panelTop + 10;
        g.drawString(font, title(), x, y, 0xFFFFFF80, false);
        y += 16;

        if (settlement == null) {
            g.drawString(font, "这一局还没结束（没有结算数据）", x, y, 0xFFAAAAAA, false);
            super.render(g, mouseX, mouseY, partialTick);
            return;
        }

        // 真钱桌流局时 settlement() 是空的（账本被 voidHand 丢掉），这时不能按"得分"显示 ——
        // 以状态包里的模式为准，缺了才退回结算自己的标记。
        boolean money = settlement.money()
                || (state != null && state.mode == Table.Mode.MONEY);
        if (money) {
            g.drawString(font, "座位", x, y, 0xFFB0B0B0, false);
            g.drawString(font, "名字", x + 34, y, 0xFFB0B0B0, false);
            g.drawString(font, "收", x + 150, y, 0xFFB0B0B0, false);
            g.drawString(font, "付", x + 200, y, 0xFFB0B0B0, false);
            g.drawString(font, "净", x + 250, y, 0xFFB0B0B0, false);
        } else {
            g.drawString(font, "座位", x, y, 0xFFB0B0B0, false);
            g.drawString(font, "名字", x + 34, y, 0xFFB0B0B0, false);
            g.drawString(font, "本局得分", x + 150, y, 0xFFB0B0B0, false);
        }
        y += 12;
        g.fill(panelLeft + 12, y, panelRight - 12, y + 1, 0x30FFFFFF);
        y += 4;

        for (Seat s : Seat.values()) {
            int i = s.index();
            boolean mine = state != null && state.seat == i;
            int color = mine ? 0xFFFFE080 : 0xFFE0E0E0;
            String who = (mine ? "▶ " : "  ") + s.label();
            g.drawString(font, who, x, y, color, false);
            g.drawString(font, clamp(settlement.names()[i], 10), x + 34, y,
                    settlement.winner() == i ? 0xFF80FF80 : color, false);
            if (money) {
                String received = settlement.received()[i] == 0 ? "—" : "+" + settlement.received()[i];
                String paid = settlement.paid()[i] == 0 ? "—" : "-" + settlement.paid()[i];
                int net = settlement.net(i);
                String netText = net == 0 ? "0" : (net > 0 ? "+" + net : String.valueOf(net));
                int netColor = net > 0 ? 0xFF80FF80 : (net < 0 ? 0xFFFF8080 : color);
                g.drawString(font, received, x + 150, y, color, false);
                g.drawString(font, paid, x + 200, y, color, false);
                g.drawString(font, netText, x + 250, y, netColor, false);
            } else {
                int score = settlement.scores()[i];
                g.drawString(font, score == 0 ? "—" : "+" + score, x + 150, y,
                        score > 0 ? 0xFF80FF80 : color, false);
            }
            y += 13;
        }

        y += 4;
        if (settlement.parts().length > 0) {
            g.drawString(font, "倍数明细：" + String.join(" · ", settlement.parts()),
                    x, y, 0xFFA0D0FF, false);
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
                g.drawString(font, "有人的应付被余额截断（见下方说明）", x, y, 0xFFFFA0A0, false);
                y += 12;
            }
        }
        if (settlement.notes().length > 0) {
            for (String note : settlement.notes()) {
                if (y > panelBottom - 52) {
                    break;
                }
                g.drawString(font, "· " + clamp(note, 44), x, y, 0xFFB0B0B0, false);
                y += 11;
            }
        }

        // 自己那一份（别人的余额不在公开视图里）
        if (state != null) {
            String mine = money
                    ? "你（" + Seat.of(state.seat).label() + "）：托管 " + state.escrow + " 钻"
                    : "你（" + Seat.of(state.seat).label() + "）：记分桌";
            g.drawString(font, mine, x, panelBottom - 44, 0xFFFFE080, false);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------
    // 文本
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
