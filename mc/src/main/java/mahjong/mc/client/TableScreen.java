package mahjong.mc.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;

/**
 * D1 的最小牌桌界面：自己的手牌 + 可选动作 + 倒计时 + 确认。
 *
 * <p>快捷键 {@code M} 打开。点手牌 = 出牌；点“碰/杠/胡/过” = 响应；
 * 局末点“确认下一局”。3D 牌桌仍然是主视图，这个界面只解决“看不清/敲命令太慢”。</p>
 */
public final class TableScreen extends Screen {

    private final BlockPos table;
    private int lastHandVersion = -1;
    private int lastStateVersion = -1;

    public TableScreen(BlockPos table) {
        super(Component.literal("麻将桌"));
        this.table = table;
    }

    @Override
    protected void init() {
        lastHandVersion = ClientHands.version();
        lastStateVersion = ClientSeatStates.version();
        ClientHands.View hand = ClientHands.get(table);
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (hand == null || state == null) {
            return;
        }

        // ---- 手牌：点一下就是出牌 ----
        int n = hand.kinds().length;
        if (n > 0) {
            int bw = Math.max(16, Math.min(40, (this.width - 30) / n - 2));
            int gap = 2;
            int total = n * bw + (n - 1) * gap;
            int x = (this.width - total) / 2;
            int y = this.height - 46;
            boolean canDiscard = state.gamePhase == GameState.Phase.SELF_ACTION
                    && state.hasOption(GameState.ActionType.DISCARD);
            for (int i = 0; i < n; i++) {
                int kind = hand.kinds()[i];
                Button b = Button.builder(Component.literal(Tile.name(kind)), btn ->
                                ServerboundAction.send(table, ServerboundAction.INTENT_GAME,
                                        GameState.ActionType.DISCARD, kind))
                        .bounds(x + i * (bw + gap), y, bw, 20)
                        .build();
                b.active = canDiscard;
                addRenderableWidget(b);
            }
        }

        // ---- 非出牌动作：碰 / 杠 / 胡 / 过 ----
        List<GameState.Option> actions = new ArrayList<>();
        for (GameState.Option o : state.options) {
            if (o.type != GameState.ActionType.DISCARD) {
                actions.add(o);
            }
        }
        if (!actions.isEmpty()) {
            int bw = 68;
            int gap = 4;
            int total = actions.size() * bw + (actions.size() - 1) * gap;
            int x = (this.width - total) / 2;
            int y = this.height - 74;
            for (GameState.Option o : actions) {
                Button b = Button.builder(Component.literal(label(o)), btn ->
                                ServerboundAction.send(table, ServerboundAction.INTENT_GAME, o.type, o.kind))
                        .bounds(x, y, bw, 20)
                        .build();
                addRenderableWidget(b);
                x += bw + gap;
            }
        }

        // ---- 局末确认 ----
        if (state.tablePhase == Table.Phase.SETTLING && !state.confirmed) {
            addRenderableWidget(Button.builder(Component.literal("确认下一局"), btn ->
                            ServerboundAction.send(table, ServerboundAction.INTENT_CONFIRM, null, -1))
                    .bounds(this.width / 2 - 50, this.height - 102, 100, 20)
                    .build());
        }
    }

    @Override
    public void tick() {
        if (ClientHands.version() != lastHandVersion || ClientSeatStates.version() != lastStateVersion) {
            lastHandVersion = ClientHands.version();
            lastStateVersion = ClientSeatStates.version();
            this.clearWidgets();
            this.init();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);

        int cx = this.width / 2;
        g.drawCenteredString(this.font, this.title, cx, 8, 0xFFFFFF);

        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null) {
            g.drawCenteredString(this.font, Component.literal("还没收到牌桌状态"), cx, 30, 0xFFFF80);
            return;
        }

        int y = 26;
        String head = "第 " + state.handNumber + " 局 · " + Seat.of(state.seat).label()
                + " · " + modeName(state.mode) + (state.scoreLocked ? "（锁只记分）" : "")
                + " · 托管 " + state.escrow + " 钻 · 牌墙 " + state.wall + " 张";
        g.drawString(this.font, head, 12, y, 0xE0E0E0);
        y += 14;
        g.drawString(this.font, turnText(state), 12, y, 0xFFFF80);
        y += 14;

        ClientHands.View hand = ClientHands.get(table);
        if (hand != null) {
            g.drawString(this.font, "手牌：" + handText(hand.kinds()), 12, y, 0xA0FFA0);
        }
        g.drawString(this.font, "点手牌出牌 · Esc 关闭 · M 打开", 12, this.height - 14, 0x808080);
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

    private static String label(GameState.Option o) {
        return switch (o.type) {
            case WIN -> "胡 " + tileName(o.kind);
            case PONG -> "碰 " + tileName(o.kind);
            case KONG_EXPOSED -> "明杠 " + tileName(o.kind);
            case KONG_CONCEALED -> "暗杠 " + tileName(o.kind);
            case KONG_ADDED -> "补杠 " + tileName(o.kind);
            case PASS -> "过";
            case DISCARD -> "打 " + tileName(o.kind);
        };
    }

    private static String tileName(int kind) {
        return kind < 0 ? "?" : Tile.name(kind);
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
