package mahjong.mc.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.mc.anim.SeatMotion.Cue;
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundMobBubble;
import mahjong.mc.net.ModNetwork;

/** 桌边互动。玩家只选择座位和短语，是否能回应由服务器判定。 */
public final class GuestScreen extends Screen {
    private final BlockPos table;
    private final UiButton[] seats = new UiButton[4], phrases = new UiButton[4];
    private final int[] ids = new int[4];
    private int selected = -1, left, top;
    private final long session;
    private final String turn;
    private final boolean fromDetails;

    GuestScreen(BlockPos table) {
        this(table, true);
    }

    GuestScreen(BlockPos table, boolean fromDetails) {
        super(Component.literal("桌边互动"));
        this.fromDetails = fromDetails;
        var state = ClientSeatStates.get(table);
        this.session = state == null ? -1 : state.session;
        this.turn = TableInputScreen.needsInput(state) ? TableInputScreen.signature(state,table) : null;
        this.table = table;
    }

    @Override protected void init() {
        left = (width-288)/2;
        top = (height-144)/2;
        var state = ClientSeatStates.get(table);
        if (state == null || state.session != session) return;
        String[] labels = {"打招呼", "好牌！", "开个玩笑", "再来一局"};
        Cue[] cues = {Cue.GREET, Cue.PRAISE, Cue.TEASE, Cue.AGAIN};
        for (int i=0; i<4; i++) {
            int slot = i;
            int x = left+10+i*68;
            seats[i] = addRenderableWidget(UiButton.of(x,top+30,64,20,Component.empty(),
                    b -> { selected = slot; refresh(); }));
            phrases[i] = addRenderableWidget(UiButton.of(x,top+74,64,20,Component.literal(labels[i]),
                    b -> send(cues[slot])));
        }
        addRenderableWidget(UiButton.of(left+10, top+114, 130, 19, modeLabel(), b -> {
            TableGuests.cycle();
            ((UiButton)b).relabel(modeLabel().getString());
            refresh();
        }));
        addRenderableWidget(UiButton.of(left+148,top+114,130,19,Component.literal(fromDetails ? "返回详情" : "返回牌局"),
                b -> {
                    if (fromDetails && !TableInputScreen.needsInput(ClientSeatStates.get(table))) {
                        minecraft.setScreen(new TableScreen(table));
                    } else onClose();
                }));
        refresh();
    }

    private Component modeLabel() { return Component.literal("本机显示 · " + TableGuests.mode.label); }

    private void refresh() {
        int first = -1;
        for (int i=0; i<4; i++) {
            var actor = TableGuests.at(table, session, i);
            if (actor != null && first < 0) first = i;
            ids[i] = actor == null ? -1 : actor.id();
            seats[i].active = actor != null;
        }
        if (selected < 0 || ids[selected] < 0) selected = first;
        for (int i=0; i<4; i++) {
            var actor = TableGuests.at(table, session, i);
            String who = actor == null ? "—" : actor.maid() ? "女仆" : "村民";
            seats[i].relabel((selected == i ? "◆ " : "") + Seat.of(i).label() + " " + who);
            phrases[i].active = selected >= 0 && TableGuests.mode != TableGuests.Mode.OFF;
        }
    }

    private void send(Cue cue) {
        var actor = TableGuests.at(table, session, selected);
        if (actor == null || actor.id() != ids[selected]) return;
        ModNetwork.CHANNEL.sendToServer(new ClientboundMobBubble.Request(session, selected, actor.uuid(), cue));
        onClose();
    }

    @Override public void onClose() {
        var state = ClientSeatStates.get(table);
        if (state != null && session == state.session && ClientSeatStates.fresh(table,1500)
                && TableInputScreen.needsInput(state) && !TableInputScreen.needsConfirm(state)) {
            minecraft.setScreen(new TableInputScreen(table));
        } else super.onClose();
    }

    @Override public void tick() {
        var state = ClientSeatStates.get(table);
        if (state == null || session != state.session || !ClientSeatStates.fresh(table,1500)
                || state.seat < 0) { super.onClose(); return; }
        // 自己主动打开的互动能停留到本次操作结束。新回合、碰杠响应和结算优先。
        if (turn == null ? TableInputScreen.needsInput(state)
                : !TableInputScreen.needsInput(state) || !turn.equals(TableInputScreen.signature(state,table))) {
            onClose();
            return;
        }
        for (int i=0; i<4; i++) {
            var actor = TableGuests.at(table,session,i);
            if ((actor == null ? -1 : actor.id()) != ids[i]) { refresh(); break; }
        }
    }

    @Override public void render(GuiGraphics g, int x, int y, float partial) {
        renderBackground(g);
        UiKit.panel(g,left,top,288,144);
        UiKit.title(g,font,"桌边互动",width/2,top+9,264);
        String info = selected < 0 ? "等待村民或女仆入座"
                : TableGuests.mode == TableGuests.Mode.OFF ? "开启动作或完整互动后可发送"
                : "向" + Seat.of(selected).label() + "家说一句";
        g.drawCenteredString(font,info,width/2,top+57,UiTheme.TEXT_GOLD);
        var state = ClientSeatStates.get(table);
        String tip = turn == null ? "短语只用于互动，不会确认开局" : "发送后返回牌局";
        if (turn != null && state != null && state.remainingTicks >= 0) {
            tip += " · 剩余 " + ((state.remainingTicks+19)/20) + " 秒，计时继续";
        }
        g.drawCenteredString(font,tip,width/2,top+99,UiTheme.TEXT_BODY);
        super.render(g,x,y,partial);
    }

    @Override public boolean isPauseScreen() { return false; }
}
