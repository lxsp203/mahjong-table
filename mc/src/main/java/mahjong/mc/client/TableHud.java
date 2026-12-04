package mahjong.mc.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/**
 * D1 的常驻 HUD：手牌 + 动作直接画在**物品栏上方**。
 *
 * <p>它只负责"看得见"；Minecraft 没开 Screen 时鼠标是锁住的，所以真正可点的
 * 那一层是 {@link TableInputScreen}——轮到你时自动弹出、带光标，点完自动收起。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class TableHud {

    private TableHud() {
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui) {
            return;
        }
        BlockPos table = ClientSeatStates.latest();
        if (table == null || !ClientSeatStates.fresh(table, 1500)) {
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null) {
            return;
        }
        ClientHands.View hand = ClientHands.get(table);

        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        Window window = event.getWindow();
        int sw = window.getGuiScaledWidth();
        int sh = window.getGuiScaledHeight();

        if (state.presenting) {
            // 发牌动画还没放完：只提示，不显示可点的手牌/动作
            g.drawCenteredString(font, "发牌中…", sw / 2, sh - 40, 0xFFFFFF80);
            return;
        }

        List<GameState.Option> actions = new ArrayList<>();
        for (GameState.Option o : state.options) {
            if (o.type != GameState.ActionType.DISCARD) {
                actions.add(o);
            }
        }
        boolean confirm = TableInputScreen.needsConfirm(state);

        int gap = 2;
        int n = hand == null ? 0 : hand.kinds().length;
        int maxHandW = sw - 20;
        int tw = n == 0 ? 18 : Math.max(12, Math.min(22, maxHandW / n - gap));
        // 和输入层同一个比例（128:176），牌底离屏幕底边 26px（物品栏上方）
        int handH = TileButton.heightFor(tw);
        int handY = sh - 26 - handH;
        int handW = n * tw + Math.max(0, n - 1) * gap;
        int handX = (sw - handW) / 2;

        int actionH = 18;
        int actionY = handY - 22;
        int agap = 4;
        int aw = 52;
        int actionCount = actions.size() + (confirm ? 1 : 0);
        int actionW = actionCount * aw + Math.max(0, actionCount - 1) * agap;
        if (actionW > sw - 20 && actionCount > 0) {
            aw = Math.max(34, (sw - 20 - Math.max(0, actionCount - 1) * agap) / actionCount);
            actionW = actionCount * aw + Math.max(0, actionCount - 1) * agap;
        }
        int actionX = (sw - actionW) / 2;

        int panelTop = actionCount > 0 ? actionY - 16 : handY - 16;
        int panelBottom = handY + handH + 4;
        int panelLeft = Math.min(handX, actionX) - 4;
        int panelRight = Math.max(handX + handW, actionX + actionW) + 4;
        g.fill(panelLeft, panelTop, panelRight, panelBottom, 0x70000000);
        g.fill(panelLeft, panelTop, panelRight, panelTop + 1, 0x40FFFFFF);
        g.fill(panelLeft, panelBottom - 1, panelRight, panelBottom, 0x40000000);

        String status = statusText(state);
        if (!status.isEmpty()) {
            g.drawCenteredString(font, status, sw / 2, panelTop + 1, 0xFFFFFF80);
        }

        int x = actionX;
        for (GameState.Option o : actions) {
            drawButton(g, font, x, actionY, aw, actionH, actionLabel(o), true);
            x += aw + agap;
        }
        if (confirm) {
            drawButton(g, font, x, actionY, aw, actionH, "确认下一局", true);
        }

        boolean canDiscard = state.gamePhase == GameState.Phase.SELF_ACTION
                && state.hasOption(GameState.ActionType.DISCARD);
        if (hand != null) {
            x = handX;
            for (int kind : hand.kinds()) {
                TileButton.drawTile(g, x, handY, tw, handH, kind);
                if (!canDiscard) {
                    // 不是自己回合：牌面照样看得见，压一层暗表示"现在点不了"
                    g.fill(x, handY, x + tw, handY + handH, 0xA0000000);
                }
                x += tw + gap;
            }
        }
    }

    // ------------------------------------------------------------------

    private static void drawButton(GuiGraphics g, Font font, int x, int y, int w, int h,
                                   String text, boolean active) {
        int base = active ? 0xCC5A5A5A : 0x80303030;
        int edge = active ? 0x80FFFFFF : 0x40FFFFFF;
        g.fill(x, y, x + w, y + h, base);
        g.fill(x, y, x + w, y + 1, edge);
        g.fill(x, y, x + 1, y + h, edge);
        g.fill(x, y + h - 1, x + w, y + h, 0x90000000);
        g.fill(x + w - 1, y, x + w, y + h, 0x90000000);
        g.drawCenteredString(font, text, x + w / 2, y + (h - 8) / 2,
                active ? 0xFFFFFFFF : 0xFF808080);
    }

    private static String actionLabel(GameState.Option o) {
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

    private static String statusText(ClientboundSeatState state) {
        String seconds = state.remainingTicks >= 0
                ? " " + ((state.remainingTicks + 19) / 20) + "s" : "";
        if (state.tablePhase == Table.Phase.WAITING) {
            if (TableInputScreen.needsConfirm(state)) {
                return "请确认下一局（M 操作）" + seconds;
            }
            return "筹备中" + seconds;
        }
        if (state.tablePhase == Table.Phase.SETTLING) {
            return (state.confirmed ? "已确认，等其他人" : "请确认下一局（M 操作）") + seconds;
        }
        if (state.waitingSeat == state.seat) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "轮到你（" + what + "）" + seconds + " · M 操作 · N 平面图";
        }
        if (state.waitingSeat >= 0) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "等 " + Seat.of(state.waitingSeat).label() + " " + what;
        }
        return "";
    }
}
