package mahjong.mc.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import org.lwjgl.glfw.GLFW;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;

/**
 * D1 的常驻 HUD：手牌 + 动作按钮直接画在**物品栏上方**，不用按 M。
 *
 * <p>M 仍然保留，只打开详细信息面板；这里负责“随时能点”的两块：
 * 手牌（点一张即出牌）和非出牌动作（碰/杠/胡/过/确认）。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class TableHud {

    private static final List<Hit> HITS = new ArrayList<>();

    private TableHud() {
    }

    /** 一个可点击区域。 */
    private record Hit(BlockPos table, int x, int y, int w, int h,
                       int intent, GameState.ActionType type, int kind) {
    }

    /** 一个动作按钮。 */
    private record Act(int intent, GameState.ActionType type, int kind, String label) {
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        HITS.clear();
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

        // 非出牌动作 + 局末确认
        List<Act> actions = new ArrayList<>();
        for (GameState.Option o : state.options) {
            if (o.type != GameState.ActionType.DISCARD) {
                actions.add(new Act(ServerboundAction.INTENT_GAME, o.type, o.kind, actionLabel(o)));
            }
        }
        if (state.tablePhase == Table.Phase.SETTLING && !state.confirmed) {
            actions.add(new Act(ServerboundAction.INTENT_CONFIRM, null, -1, "确认下一局"));
        }

        // 手牌：贴物品栏上方
        int handH = 18;
        int handY = sh - 44;
        int gap = 2;
        int n = hand == null ? 0 : hand.kinds().length;
        int maxHandW = sw - 20;
        int tw = n == 0 ? 18 : Math.max(14, Math.min(22, maxHandW / n - gap));
        int handW = n * tw + Math.max(0, n - 1) * gap;
        int handX = (sw - handW) / 2;

        // 动作：手牌再上移一层
        int actionH = 18;
        int actionY = handY - 22;
        int agap = 4;
        int aw = 52;
        int actionW = actions.size() * aw + Math.max(0, actions.size() - 1) * agap;
        if (actionW > sw - 20 && !actions.isEmpty()) {
            aw = Math.max(34, (sw - 20 - Math.max(0, actions.size() - 1) * agap) / actions.size());
            actionW = actions.size() * aw + Math.max(0, actions.size() - 1) * agap;
        }
        int actionX = (sw - actionW) / 2;

        int panelTop = actionY - 16;
        int panelBottom = handY + handH + 4;
        int panelLeft = Math.min(handX, actions.isEmpty() ? handX : actionX) - 4;
        int panelRight = Math.max(handX + handW, actions.isEmpty() ? handX + handW : actionX + actionW) + 4;
        g.fill(panelLeft, panelTop, panelRight, panelBottom, 0x70000000);
        g.fill(panelLeft, panelTop, panelRight, panelTop + 1, 0x40FFFFFF);
        g.fill(panelLeft, panelBottom - 1, panelRight, panelBottom, 0x40000000);

        // 一行状态：轮到谁 / 还剩几秒
        String status = statusText(state);
        if (!status.isEmpty()) {
            g.drawCenteredString(font, status, sw / 2, panelTop + 1, 0xFFFFFF80);
        }

        // 动作按钮
        int x = actionX;
        for (Act a : actions) {
            drawButton(g, font, x, actionY, aw, actionH, a.label, true);
            HITS.add(new Hit(table, x, actionY, aw, actionH, a.intent, a.type, a.kind));
            x += aw + agap;
        }

        // 手牌按钮
        boolean canDiscard = state.gamePhase == GameState.Phase.SELF_ACTION
                && state.hasOption(GameState.ActionType.DISCARD);
        x = handX;
        if (hand != null) {
            for (int kind : hand.kinds()) {
                drawButton(g, font, x, handY, tw, handH, Tile.name(kind), canDiscard);
                if (canDiscard) {
                    HITS.add(new Hit(table, x, handY, tw, handH,
                            ServerboundAction.INTENT_GAME, GameState.ActionType.DISCARD, kind));
                }
                x += tw + gap;
            }
        }
    }

    @SubscribeEvent
    public static void onMouse(InputEvent.MouseButton.Pre event) {
        if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT
                || event.getAction() != GLFW.GLFW_PRESS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui) {
            return;
        }
        Window window = mc.getWindow();
        double gx = mc.mouseHandler.xpos() * window.getGuiScaledWidth() / (double) window.getScreenWidth();
        double gy = mc.mouseHandler.ypos() * window.getGuiScaledHeight() / (double) window.getScreenHeight();
        for (Hit hit : HITS) {
            if (gx >= hit.x && gx < hit.x + hit.w && gy >= hit.y && gy < hit.y + hit.h) {
                ServerboundAction.send(hit.table, hit.intent, hit.type, hit.kind);
                event.setCanceled(true);
                return;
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
            return "筹备中" + seconds;
        }
        if (state.tablePhase == Table.Phase.SETTLING) {
            return (state.confirmed ? "已确认，等其他人" : "请确认下一局") + seconds;
        }
        if (state.waitingSeat == state.seat) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "轮到你（" + what + "）" + seconds;
        }
        if (state.waitingSeat >= 0) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "等 " + Seat.of(state.waitingSeat).label() + " " + what;
        }
        return "";
    }
}
