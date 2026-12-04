package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.game.Table;
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.UiAtlas;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;

/**
 * D3：座位面板（{@code J} 键，或 {@code M} 详情里的「座位」按钮）—— <b>A3 之后换成了国风卡片</b>。
 *
 * <p>补的是"入座 / 离桌"这两件事在界面上的入口：</p>
 * <ul>
 *   <li><b>没坐下</b>：一个有「入座」按钮的卡片；</li>
 *   <li><b>坐下了</b>：显示座位 / 局数 / 阶段 / 托管 / 模式 / 轮次，一颗「离开游戏」；
 *       OP 在筹备期/局间还会看到「开始游戏」（等于 {@code /mahjong start}）。</li>
 * </ul>
 *
 * <p><b>局中离桌要两次点击</b>：第一次把按钮变成"再点一次确认离桌"，第二次才发包。
 * 这条比潜行右键还严格 —— 按钮就在眼前，更容易误触，而代价是本局作废 + 整桌转只记分
 * （规则 33c / Q18=B，见 N1）。</p>
 *
 * <p>排队不在这里：局中右键桌子就是排队（规则 32），入座由驱动层在局末自动完成。</p>
 */
public final class TableSeatScreen extends Screen {

    private static final int CARD_W = 268;
    private static final int CARD_H = 112;

    private final BlockPos table;
    /** 局中离桌的第一次点击。 */
    private boolean confirming;
    /** 上次建按钮时的状态版本：OP/阶段变化后「开始游戏」要能出现/消失。 */
    private int lastStateVersion = -1;

    private int cardLeft;
    private int cardTop;

    public TableSeatScreen(BlockPos table) {
        super(Component.literal("麻将桌 · 座位"));
        this.table = table;
    }

    @Override
    protected void init() {
        cardLeft = (this.width - CARD_W) / 2;
        cardTop = (this.height - CARD_H) / 2;
        ClientboundSeatState state = ClientSeatStates.get(table);
        lastStateVersion = ClientSeatStates.version();

        int bw = 78;
        int gap = 4;
        int y = cardTop + CARD_H - 26;

        if (state != null) {
            int n = state.canStart ? 3 : 2;
            int x = cardLeft + (CARD_W - (bw * n + gap * (n - 1))) / 2;
            if (state.canStart) {
                addRenderableWidget(UiButton.icon(x, y, bw, 18, Component.literal("开始游戏"),
                        UiAtlas.ICON_DICE, b -> {
                            if (this.minecraft != null && this.minecraft.player != null) {
                                this.minecraft.player.connection.sendCommand("mahjong start");
                            }
                            this.onClose();
                        }));
                x += bw + gap;
            }
            addRenderableWidget(UiButton.icon(x, y, bw, 18,
                    Component.literal(leaveLabel(state)), UiAtlas.ICON_SEAT, b -> {
                        if (state.tablePhase == Table.Phase.RUNNING && !confirming) {
                            confirming = true;
                            ((UiButton) b).relabel(leaveLabel(state));
                            return;
                        }
                        ServerboundAction.send(table, ServerboundAction.INTENT_LEAVE, null, -1);
                        this.onClose();
                    }));
            x += bw + gap;
            addRenderableWidget(UiButton.of(x, y, bw, 18, Component.literal("关闭"), b -> this.onClose()));
        } else {
            int x = cardLeft + (CARD_W - (bw * 2 + gap)) / 2;
            addRenderableWidget(UiButton.icon(x, y, bw, 18, Component.literal("入座"), UiAtlas.ICON_SEAT, b -> {
                ServerboundAction.send(table, ServerboundAction.INTENT_SIT, null, -1);
                this.onClose();
            }));
            addRenderableWidget(UiButton.of(x + bw + gap, y, bw, 18, Component.literal("关闭"),
                    b -> this.onClose()));
        }
    }

    private String leaveLabel(ClientboundSeatState state) {
        if (state.tablePhase != Table.Phase.RUNNING) {
            return "离开游戏";
        }
        return confirming ? "再点一次" : "离开（作废）";
    }

    @Override
    public void tick() {
        if (ClientSeatStates.version() != lastStateVersion) {
            this.clearWidgets();
            this.init();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        UiKit.panel(g, cardLeft, cardTop, CARD_W, CARD_H);

        int cx = cardLeft + CARD_W / 2;
        UiKit.title(g, this.font, "麻将桌 · 座位", cx, cardTop + 8, CARD_W - 24);

        ClientboundSeatState state = ClientSeatStates.get(table);
        int x = cardLeft + 14;
        int y = cardTop + 28;
        if (state == null) {
            UiKit.label(g, this.font, "还没坐下", x, y, UiTheme.TEXT_GOLD);
            y += UiTheme.ROW_H;
            UiKit.label(g, this.font, "点「入座」，或直接右键桌子", x, y, UiTheme.TEXT_BODY);
            y += UiTheme.ROW_H;
            UiKit.label(g, this.font, "局中右键 = 排队，局末自动入座", x, y, UiTheme.TEXT_DIM);
        } else {
            UiKit.label(g, this.font,
                    "座位 " + Seat.of(state.seat).label() + " · 第 " + state.handNumber + " 局 · "
                            + phaseName(state.tablePhase), x, y, UiTheme.TEXT_BODY);
            y += UiTheme.ROW_H;
            UiKit.label(g, this.font, "托管 " + state.escrow + " 钻 · "
                            + (state.mode == Table.Mode.MONEY ? "真钱" : "只记分")
                            + (state.scoreLocked ? "（锁只记分）" : ""),
                    x, y, UiTheme.TEXT_BODY);
            y += UiTheme.ROW_H;
            String turn = turnText(state);
            if (!turn.isEmpty()) {
                UiKit.label(g, this.font, turn, x, y,
                        state.waitingSeat == state.seat ? UiTheme.TEXT_GOLD : UiTheme.TEXT_DIM);
                y += UiTheme.ROW_H;
            }
            if (state.tablePhase == Table.Phase.RUNNING) {
                UiKit.label(g, this.font, "局中离开 = 本局作废（规则 33c）", x, y, UiTheme.TEXT_BAD);
            }
        }

        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, "J / Esc 关闭", cx, cardTop + CARD_H + 6, UiTheme.TEXT_DIM);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String phaseName(Table.Phase phase) {
        return switch (phase) {
            case WAITING -> "等待开局";
            case RUNNING -> "牌局进行中";
            case SETTLING -> "局末";
            case CLOSED -> "已关闭";
        };
    }

    private static String turnText(ClientboundSeatState state) {
        if (state.presenting) {
            return "发牌中…";
        }
        String seconds = state.remainingTicks >= 0
                ? "（还剩 " + ((state.remainingTicks + 19) / 20) + " 秒）" : "";
        if (state.tablePhase == Table.Phase.WAITING) {
            return "等人 / 筹备中" + seconds;
        }
        if (state.tablePhase == Table.Phase.SETTLING) {
            return state.confirmed ? "已确认，等其他人" + seconds : "请确认下一局" + seconds;
        }
        if (state.waitingSeat == state.seat) {
            return (state.waitingKind == Table.Waiting.RESPONSE ? "轮到你响应" : "轮到你出牌") + seconds;
        }
        if (state.waitingSeat >= 0) {
            return "等 " + Seat.of(state.waitingSeat).label() + " 家";
        }
        return "";
    }
}
