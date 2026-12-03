package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.game.Table;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;

/**
 * D3：座位面板（{@code J} 键，或 {@code M} 详情里的「座位」按钮）。
 *
 * <p>补的是"入座 / 离桌"这两件事在界面上的入口：</p>
 * <ul>
 *   <li><b>没坐下</b>：对着桌子按 {@code J} → 一个有「入座」按钮的面板；</li>
 *   <li><b>坐下了</b>：显示座位 / 托管 / 阶段，一个「离开游戏」按钮；OP 在筹备期/局间
 *       还会看到「开始游戏」（等于 {@code /mahjong start}）。</li>
 * </ul>
 *
 * <p><b>局中离桌要两次点击</b>：第一次把按钮变成"再点一次确认离桌"，第二次才发包。
 * 这条比潜行右键还严格 —— 按钮就在眼前，更容易误触，而代价是本局作废 + 整桌转只记分
 * （规则 33c / Q18=B，见 N1）。</p>
 *
 * <p>排队不在这里：局中右键桌子就是排队（规则 32），入座由驱动层在局末自动完成。
 * 面板底部只写这一句提示。</p>
 */
public final class TableSeatScreen extends Screen {

    private final BlockPos table;
    /** 局中离桌的第一次点击。 */
    private boolean confirming;
    /** 上次建按钮时的状态版本：OP/阶段变化后「开始游戏」要能出现/消失。 */
    private int lastStateVersion = -1;

    public TableSeatScreen(BlockPos table) {
        super(Component.literal("麻将桌 · 座位"));
        this.table = table;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = this.height / 2 + 10;
        ClientboundSeatState state = ClientSeatStates.get(table);
        lastStateVersion = ClientSeatStates.version();

        if (state != null) {
            if (state.canStart) {
                this.addRenderableWidget(Button.builder(Component.literal("开始游戏"), b -> {
                    if (this.minecraft != null && this.minecraft.player != null) {
                        this.minecraft.player.connection.sendCommand("mahjong start");
                    }
                    this.onClose();
                }).bounds(cx - 62, y, 124, 20).build());
                y += 26;
            }
            this.addRenderableWidget(Button.builder(Component.literal(leaveLabel(state)), b -> {
                if (state.tablePhase == Table.Phase.RUNNING && !confirming) {
                    confirming = true;
                    b.setMessage(Component.literal(leaveLabel(state)));
                    return;
                }
                ServerboundAction.send(table, ServerboundAction.INTENT_LEAVE, null, -1);
                this.onClose();
            }).bounds(cx - 62, y, 124, 20).build());
        } else {
            this.addRenderableWidget(Button.builder(Component.literal("入座（按我站的一侧）"), b -> {
                ServerboundAction.send(table, ServerboundAction.INTENT_SIT, null, -1);
                this.onClose();
            }).bounds(cx - 62, y, 124, 20).build());
        }
        this.addRenderableWidget(Button.builder(Component.literal("关闭"), b -> this.onClose())
                .bounds(cx - 40, y + 26, 80, 20).build());
    }

    private String leaveLabel(ClientboundSeatState state) {
        if (state.tablePhase != Table.Phase.RUNNING) {
            return "离开游戏";
        }
        return confirming ? "再点一次确认离开" : "离开游戏（本局作废）";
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
        super.render(g, mouseX, mouseY, partialTick);

        int cx = this.width / 2;
        g.drawCenteredString(this.font, this.title, cx, 16, 0xFFFFFF);

        ClientboundSeatState state = ClientSeatStates.get(table);
        int y = 40;
        if (state == null) {
            g.drawCenteredString(this.font, Component.literal("还没坐下"), cx, y, 0xFFFF80);
            y += 16;
            g.drawCenteredString(this.font, Component.literal("点下面的「入座」，或直接右键桌子"), cx, y, 0xE0E0E0);
            y += 14;
            g.drawCenteredString(this.font, Component.literal("局中右键桌子 = 排队，本局结束后自动入座"), cx, y, 0x808080);
        } else {
            g.drawCenteredString(this.font, Component.literal("座位 " + Seat.of(state.seat).label()
                    + " · 第 " + state.handNumber + " 局 · " + phaseName(state.tablePhase)), cx, y, 0xFFFFFF);
            y += 16;
            g.drawCenteredString(this.font, Component.literal("托管 " + state.escrow + " 钻 · "
                    + (state.mode == Table.Mode.MONEY ? "真钱" : "只记分")
                    + (state.scoreLocked ? "（锁只记分）" : "")), cx, y, 0xE0E0E0);
            y += 14;
            String turn = turnText(state);
            if (!turn.isEmpty()) {
                g.drawCenteredString(this.font, Component.literal(turn), cx, y, 0xFFFF80);
            }
            y += 16;
            if (state.tablePhase == Table.Phase.RUNNING) {
                g.drawCenteredString(this.font, Component.literal("局中离开会让本局作废（规则 33c）"), cx, y, 0xFF8080);
            }
        }
        g.drawCenteredString(this.font, Component.literal("J / Esc 关闭"), cx, this.height - 20, 0x808080);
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
