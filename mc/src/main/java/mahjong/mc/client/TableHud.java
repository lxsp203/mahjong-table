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
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.UiAtlas;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/**
 * 桌面点牌时只显示状态和操作提示，避免在其他人出牌时重新弹出整排手牌。
 *
 * <p>它只负责"看得见"；Minecraft 没开 Screen 时鼠标是锁住的，所以真正可点的
 * 那一层是 {@link TableInputScreen}——轮到你时自动弹出、带光标，点完自动收起。</p>
 *
 * <p><b>A 组收尾之后它也是 UiKit 的一套</b>：面板走 {@link UiKit#panel}，动作按钮走
 * {@link UiButton#face}（和输入层同一张九宫格底）。HUD 不是 Screen，用不了 widget，
 * 所以这里只画"长得一样"，点击仍由输入层负责。</p>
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
        ClientHands.View hand = HandPicker.ENABLED ? null : ClientHands.get(table);

        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        Window window = event.getWindow();
        int sw = window.getGuiScaledWidth();
        int sh = window.getGuiScaledHeight();

        if (state.presenting) {
            // 发牌动画还没放完：只提示，不显示可点的手牌/动作
            g.drawCenteredString(font, "发牌中…", sw / 2, sh - 40, UiTheme.TEXT_GOLD);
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
        // 显式启用旧版按钮时沿用原有牌面比例。
        int handH = n == 0 ? 0 : TileButton.heightFor(tw);
        int handY = WaitDisplay.panelBottom(mc, sh) - 4 - handH;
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

        // A 组收尾：面板和输入层用同一张九宫格（4px 边框），所以四周留 6px 内边距，
        // 牌和按钮都不压在描边上；底边只留 4px，保证不碰到物品栏。
        int panelTop = actionCount > 0 ? actionY - 20 : handY - 20;
        int panelBottom = handY + handH + 4;
        String status = statusText(state);
        boolean empty = status.isEmpty() && actionCount == 0 && n == 0;
        WaitDisplay.draw(g, font, sw, empty ? panelBottom : panelTop, WaitDisplay.get(state), -1);
        if (empty) return;
        int panelWidth = Math.max(font.width(status), Math.max(actionW, handW)) + 16;
        int panelLeft = (sw - panelWidth) / 2;
        int panelRight = panelLeft + panelWidth;
        UiKit.panel(g, panelLeft, panelTop, panelRight - panelLeft, panelBottom - panelTop);

        if (!status.isEmpty()) {
            g.drawCenteredString(font, status, sw / 2, panelTop + 4, UiTheme.TEXT_GOLD);
        }

        int x = actionX;
        for (GameState.Option o : actions) {
            UiButton.face(g, x, actionY, aw, actionH, actionLabel(o), UiAtlas.BTN_NORMAL);
            x += aw + agap;
        }
        if (confirm) {
            UiButton.face(g, x, actionY, aw, actionH, "确认下一局", UiAtlas.BTN_NORMAL);
        }

        boolean canDiscard = state.gamePhase == GameState.Phase.SELF_ACTION
                && state.hasOption(GameState.ActionType.DISCARD);
        if (hand != null) {
            x = handX;
            for (int kind : hand.kinds()) {
                TileButton.drawTile(g, table, x, handY, tw, handH, kind);
                if (!canDiscard) {
                    // 不是自己回合：牌面照样看得见，压一层暗表示"现在点不了"
                    g.fill(x, handY, x + tw, handY + handH, 0xA0000000);
                }
                x += tw + gap;
            }
        }
    }

    // ------------------------------------------------------------------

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
        String key = ClientSetup.OPEN_TABLE.getTranslatedKeyMessage().getString();
        String social = "";
        if (!ClientSetup.INTERACT.isUnbound()) {
            for (int i=0; i<4; i++) {
                if (TableGuests.at(state.table,state.session,i) != null) {
                    social = " · " + ClientSetup.INTERACT.getTranslatedKeyMessage().getString() + " 互动";
                    break;
                }
            }
        }
        String seconds = state.remainingTicks >= 0
                ? " " + ((state.remainingTicks + 19) / 20) + "s" : "";
        if (state.tablePhase == Table.Phase.WAITING) {
            if (TableInputScreen.needsConfirm(state)) {
                return "请确认下一局（" + key + " 操作）" + seconds;
            }
            return "筹备中" + seconds + social;
        }
        if (state.tablePhase == Table.Phase.SETTLING) {
            return (state.confirmed ? "已确认，等其他人" : "请确认下一局（" + key + " 操作）") + seconds;
        }
        if (state.waitingSeat == state.seat) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "轮到你（" + what + "）" + seconds + " · " + key + " 操作 · "
                    + ClientSetup.OPEN_MAP.getTranslatedKeyMessage().getString() + " 平面图";
        }
        if (state.waitingSeat >= 0) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "等 " + Seat.of(state.waitingSeat).label() + " " + what + social;
        }
        return "";
    }
}
