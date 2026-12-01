package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.Table;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/**
 * D1 的详细信息面板（M 键）。
 *
 * <p>真正的操作已经常驻在物品栏上方的 {@link TableHud}：手牌点击、碰/杠/胡/过、确认。
 * 这个面板只负责“看”：局号、座位、模式、托管、牌墙、回合状态、完整手牌文本。</p>
 */
public final class TableScreen extends Screen {

    private final BlockPos table;

    public TableScreen(BlockPos table) {
        super(Component.literal("麻将桌 · 详情"));
        this.table = table;
    }

    @Override
    protected void init() {
        // 详情的"操作"在 TableHud；这里只放入口：理牌（D6）+ 平面图（D2）。
        // （不靠 N / R 键：Screen 打开时按键不会触发 KeyMapping。）
        this.addRenderableWidget(net.minecraft.client.gui.components.Button
                .builder(Component.literal("理牌：" + ClientHands.mode().label()), b -> {
                    var mode = ClientHands.cycleMode();
                    b.setMessage(Component.literal("理牌：" + mode.label()));
                })
                .bounds(this.width - 162, 8, 82, 18)
                .build());
        this.addRenderableWidget(net.minecraft.client.gui.components.Button
                .builder(Component.literal("平面图"), b -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new TableMapScreen(this.table));
                    }
                })
                .bounds(this.width - 76, 8, 68, 18)
                .build());
        // D3：座位面板（入座 / 离桌）也放一个入口，别让玩家记 J
        this.addRenderableWidget(net.minecraft.client.gui.components.Button
                .builder(Component.literal("座位"), b -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new TableSeatScreen(this.table));
                    }
                })
                .bounds(8, this.height - 28, 60, 18)
                .build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);

        int cx = this.width / 2;
        g.drawCenteredString(this.font, this.title, cx, 8, 0xFFFFFF);

        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null || !ClientSeatStates.fresh(table, 1500)) {
            g.drawCenteredString(this.font, Component.literal("还没收到牌桌状态"), cx, 30, 0xFFFF80);
            return;
        }

        int y = 30;
        g.drawString(this.font, "第 " + state.handNumber + " 局 · " + Seat.of(state.seat).label()
                + " · " + modeName(state.mode) + (state.scoreLocked ? "（锁只记分）" : ""), 12, y, 0xE0E0E0);
        y += 14;
        g.drawString(this.font, "托管 " + state.escrow + " 钻 · 牌墙 " + state.wall + " 张", 12, y, 0xE0E0E0);
        y += 14;
        g.drawString(this.font, turnText(state), 12, y, 0xFFFF80);
        y += 14;

        ClientHands.View hand = ClientHands.get(table);
        if (hand != null) {
            g.drawString(this.font, "手牌：" + handText(hand.kinds()), 12, y, 0xA0FFA0);
        }
        g.drawString(this.font, "操作按钮在物品栏上方 · Esc 关闭", 12, this.height - 14, 0x808080);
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
        if (state.presenting) {
            return "发牌中…";
        }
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

    private static String handText(int[] kinds) {
        StringBuilder sb = new StringBuilder();
        for (int kind : kinds) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Tile.name(kind));
        }
        return sb.toString();
    }
}
