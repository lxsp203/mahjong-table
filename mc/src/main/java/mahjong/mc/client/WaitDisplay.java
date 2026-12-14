package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.link.WaitHints;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

/** 只在当前玩家的屏幕上显示，旁观、切局和同步中的旧包都不出提示。 */
final class WaitDisplay {
    private record Key(BlockPos table, long session, int hand, long seq, int seat, int version) {}
    private static Key key;
    private static WaitHints cache;
    private static WaitHints.Result last;
    private static boolean preview;
    private static Component label;

    private WaitDisplay() {}

    /** 生存模式为血量、饱食度和经验条留空。 */
    static int panelBottom(Minecraft mc, int height) {
        if (mc.options.hideGui) return height - 21;
        return height - (mc.gameMode != null && mc.gameMode.canHurtPlayer() ? 46 : 25);
    }

    static WaitHints get(ClientboundSeatState state) {
        if (state.tablePhase != Table.Phase.RUNNING || state.gamePhase == GameState.Phase.ENDED
                || state.presenting || state.seat < 0 || !ClientSeatStates.fresh(state.table, 1500)) return null;
        var level = Minecraft.getInstance().level;
        var hand = ClientHands.get(state.table);
        if (level == null || hand == null || hand.session() != state.session || hand.seq() != state.seq
                || hand.seat() != state.seat || hand.hand() != state.handNumber
                || !(level.getBlockEntity(state.table) instanceof TableBlockEntity desk)
                || desk.viewerSeat() != state.seat) return null;
        Key next = new Key(state.table, state.session, state.handNumber, state.seq, state.seat, ClientHands.version());
        if (!next.equals(key)) {
            cache = new WaitHints(desk.snapshotFor());
            key = next;
        }
        return cache;
    }

    private static Component format(WaitHints.Result waits, boolean afterDiscard) {
        if (last == waits && preview == afterDiscard) return label;
        String title = afterDiscard ? "打出后听" : "已听";
        if (!waits.ready()) title = afterDiscard ? "打出后无余张" : "听口已尽";
        var line = Component.literal(title)
                .withStyle(s -> s.withColor(UiTheme.TEXT_GOLD & 0xffffff));
        for (var out : waits.outs()) {
            int color = out.unseen() == 0 ? UiTheme.TEXT_BAD : UiTheme.TEXT_TITLE;
            line.append(Component.literal("   " + Tile.name(out.kind()) + " ×" + out.unseen())
                    .withStyle(s -> s.withColor(color & 0xffffff)));
        }
        if (waits.ready()) {
            line.append(Component.literal("   ·   未见 " + waits.unseen() + " 张")
                    .withStyle(s -> s.withColor(UiTheme.TEXT_GOOD & 0xffffff)));
        }
        last = waits;
        preview = afterDiscard;
        label = line;
        return line;
    }

    /** 文本不注册控件。返回实际占用的上边界，供点牌层排除遮挡。 */
    static int draw(GuiGraphics g, Font font, int width, int bottom, WaitHints hints, int discard) {
        if (hints == null) return bottom;
        var result = discard >= 0 ? hints.afterDiscard(discard) : hints.current();
        if (result.outs().isEmpty()) return bottom;
        var text = format(result, discard >= 0);
        var rows = font.split(text, width - 30);
        int h = rows.size() * (font.lineHeight + 2) + 6;
        int w = Math.min(width - 10, font.width(text) + 18);
        int left = (width - w) / 2, top = bottom - h - 2;
        g.fill(left, top, left+w, bottom-2, 0xEA102820);
        g.fill(left, top, left+2, bottom-2, UiTheme.PANEL_BORDER);
        int y = top + 4;
        for (var row : rows) {
            g.drawString(font, row, (width - font.width(row)) / 2, y, UiTheme.TEXT_BODY);
            y += font.lineHeight + 2;
        }
        return top;
    }
}
