package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.client.ui.UiButton;
import mahjong.mc.client.ui.UiKit;
import mahjong.mc.layout.UiTheme;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.net.ServerboundAction;

/**
 * D1 的**带光标的输入层**：轮到你时自动弹出，按钮就画在物品栏上方。
 *
 * <p>为什么必须有这一层：Minecraft 在没有 Screen 的时候鼠标是被锁住的（用来转视角），
 * HUD 上的按钮看得见却点不到。这个 Screen 背景透明、不暂停游戏，只负责把鼠标放出来，
 * 让玩家点手牌/碰杠胡过；点完/超时/不需要你操作时自动关掉。</p>
 */
public final class TableInputScreen extends Screen {

    private final BlockPos table;
    private int lastHandVersion = -1;
    private int lastStateVersion = -1;

    // 布局（render 用）
    private int handX;
    private int handY;
    private int handW;
    private int handH = 20;
    private int actionX;
    private int actionY;
    private int actionW;
    private int actionH = 18;
    private int panelTop;
    /** 手牌按钮，按显示顺序（index 0 = 最左）。P2.3 的悬停映射要用。 */
    private final List<Button> handButtons = new ArrayList<>();
    /** 鼠标停在第几张手牌上；-1 = 没停在任何一张（手回 REST）。 */
    private int hoveredHand = -1;

    /**
     * 开发钩子：{@code run/.arm-hover} 里的数字 = 强制悬停第几张手牌。
     *
     * <p>只给 P2.3 的截图/调参用（人不在电脑前时也能让手伸到指定一格）。
     * 文件不存在 = 正常跟随鼠标。</p>
     */
    private static final Path ARM_HOVER = Path.of(".arm-hover");
    private static int forcedHover = -2;

    public TableInputScreen(BlockPos table) {
        super(Component.literal("选牌"));
        this.table = table;
    }

    /** 现在是不是需要这个玩家动作（出牌/响应/确认）。 */
    public static boolean needsInput(ClientboundSeatState state) {
        if (state == null || state.presenting) {
            return false;
        }
        if (needsConfirm(state)) {
            return true;
        }
        return state.waitingSeat == state.seat;
    }

    /**
     * 是不是在等他点「确认下一局」。
     *
     * <p>两种时候会发生：局末结算（SETTLING），以及<b>局末之后重新坐下</b>（WAITING 且局号 > 0）。
     * 后者以前不给按钮，于是那个人只能干等，驱动层每 20 秒重试一次、永远开不了局
     * （2026-12-01 实机踩到的"输入 start 一直等 20 秒"）。</p>
     */
    public static boolean needsConfirm(ClientboundSeatState state) {
        if (state == null || state.confirmed) {
            return false;
        }
        return state.tablePhase == Table.Phase.SETTLING
                || (state.tablePhase == Table.Phase.WAITING && state.handNumber > 0);
    }

    /** 同一次"该你动"的签名：状态没变时不重复自动弹。 */
    public static String signature(ClientboundSeatState state, BlockPos table) {
        return table.toShortString() + ":" + state.handNumber + ":" + state.seat + ":"
                + state.tablePhase + ":" + state.waitingSeat + ":" + state.waitingKind + ":"
                + state.confirmed + ":" + state.options.hashCode();
    }

    @Override
    protected void init() {
        handButtons.clear();
        hoveredHand = -1;
        ClientboundSeatState state = ClientSeatStates.get(table);
        ClientHands.View hand = ClientHands.get(table);
        lastHandVersion = ClientHands.version();
        lastStateVersion = ClientSeatStates.version();
        if (state == null) {
            return;
        }

        int n = hand == null ? 0 : hand.kinds().length;
        int gap = 2;
        // 牌面是 128×176（≈0.727），宽度定了高度就得跟着走，否则牌会被拉扁 ——
        // 一眼就能看出"这张牌和桌上那张不是同一个东西"。
        int bw = n == 0 ? 18 : Math.max(14, Math.min(34, (this.width - 30) / n - gap));
        handH = TileButton.heightFor(bw);
        handW = n * bw + Math.max(0, n - 1) * gap;
        handX = (this.width - handW) / 2;
        handY = this.height - 26 - handH;
        boolean canDiscard = state.gamePhase == GameState.Phase.SELF_ACTION
                && state.hasOption(GameState.ActionType.DISCARD);
        if (hand != null) {
            for (int i = 0; i < n; i++) {
                int slot = i;
                int kind = hand.kinds()[i];
                TileButton b = TileButton.of(handX + i * (bw + gap), handY, bw, handH, kind, btn -> {
                            // P2.4a：先让手开始"抓 / 前送"，再发包；牌的飞行仍由服务端事件驱动。
                            ArmRenderer.startThrow(table, slot, n);
                            ServerboundAction.send(table, ServerboundAction.INTENT_GAME,
                                    GameState.ActionType.DISCARD, kind);
                        });
                b.active = canDiscard;
                addRenderableWidget(b);
                handButtons.add(b);
            }
        }

        List<Act> actions = new ArrayList<>();
        for (GameState.Option o : state.options) {
            if (o.type != GameState.ActionType.DISCARD) {
                actions.add(new Act(ServerboundAction.INTENT_GAME, o.type, o.kind, actionLabel(o)));
            }
        }
        if (needsConfirm(state)) {
            actions.add(new Act(ServerboundAction.INTENT_CONFIRM, null, -1, "确认下一局"));
        }

        int aw = 68;
        int agap = 4;
        actionW = actions.size() * aw + Math.max(0, actions.size() - 1) * agap;
        if (actionW > this.width - 24 && !actions.isEmpty()) {
            aw = Math.max(40, (this.width - 24 - Math.max(0, actions.size() - 1) * agap) / actions.size());
            actionW = actions.size() * aw + Math.max(0, actions.size() - 1) * agap;
        }
        actionX = (this.width - actionW) / 2;
        actionY = handY - 26;
        // 没有可选动作（碰/杠/胡/过）时不留那一行空位 —— 否则面板中间空一大块
        panelTop = actions.isEmpty() ? handY - 18 : actionY - 18;

        int x = actionX;
        for (Act a : actions) {
            UiButton b = UiButton.of(x, actionY, aw, actionH, Component.literal(a.label), btn ->
                    ServerboundAction.send(table, a.intent, a.type, a.kind));
            addRenderableWidget(b);
            x += aw + agap;
        }

        int forced = forcedHover();
        if (forced >= 0 && !handButtons.isEmpty()) {
            hoveredHand = Math.min(forced, handButtons.size() - 1);
        }
    }

    @Override
    public void tick() {
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null || !ClientSeatStates.fresh(table, 1500) || !needsInput(state)) {
            this.onClose();
            return;
        }
        // 开发钩子：让世界手臂在下一帧之前就知道要伸到哪一格（截图用）。
        int forced = forcedHover();
        if (forced >= 0 && !handButtons.isEmpty()) {
            hoveredHand = Math.min(forced, handButtons.size() - 1);
        }
        if (ClientHands.version() != lastHandVersion || ClientSeatStates.version() != lastStateVersion) {
            lastHandVersion = ClientHands.version();
            lastStateVersion = ClientSeatStates.version();
            this.clearWidgets();
            this.init();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 悬停：世界手臂在 GUI 之前画，所以这里记下的是给下一帧用的；
        // mouseMoved 也会更新，鼠标一动就能跟上。.arm-hover 存在时强制覆盖（截图/调参）。
        int forced = forcedHover();
        hoveredHand = forced >= 0
                ? Math.min(forced, Math.max(0, handButtons.size() - 1))
                : handAt(mouseX, mouseY);
        // 故意不画全屏背景：只盖住物品栏上方这一条
        ClientboundSeatState state = ClientSeatStates.get(table);
        int top = panelTop;
        int bottom = handY + handH + 6;
        if (state != null) {
            int left = Math.min(handX, actionX) - 8;
            int right = Math.max(handX + handW, actionX + actionW) + 8;
            UiKit.panel(g, left, top, right - left, bottom - top);
            String status = statusText(state);
            if (!status.isEmpty()) {
                g.drawCenteredString(this.font, status, this.width / 2, top + 5, UiTheme.TEXT_GOLD);
            }
        }
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, "Esc 取消（本轮不再自动弹出）", this.width / 2,
                top - 11, UiTheme.TEXT_DIM);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 透明：3D 牌桌保持可见
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        hoveredHand = handAt(mouseX, mouseY);
        super.mouseMoved(mouseX, mouseY);
    }

    /** 鼠标停在哪张手牌上（0 = 最左）；-1 = 没有。只认可点的牌（响应窗口里不能出牌）。 */
    private int handAt(double mouseX, double mouseY) {
        for (int i = 0; i < handButtons.size(); i++) {
            Button b = handButtons.get(i);
            if (b.active
                    && mouseX >= b.getX() && mouseX < b.getX() + b.getWidth()
                    && mouseY >= b.getY() && mouseY < b.getY() + b.getHeight()) {
                return i;
            }
        }
        return -1;
    }

    /** 读一次的开发钩子；文件不存在或内容不是数字都当没开。 */
    private static int forcedHover() {
        if (forcedHover == -2) {
            forcedHover = -1;
            try {
                if (Files.exists(ARM_HOVER)) {
                    forcedHover = Integer.parseInt(Files.readString(ARM_HOVER).trim());
                }
            } catch (Exception ignored) {
                // 读不到就当没开：不影响正常游玩
            }
        }
        return forcedHover;
    }

    /** 输入层上有几张手牌（悬停映射的边界）。 */
    public int handCount() {
        return handButtons.size();
    }

    /** 现在悬停在第几张手牌上；-1 = 手回 REST。 */
    public int hoveredHand() {
        return hoveredHand;
    }

    @Override
    public void onClose() {
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state != null) {
            ClientEvents.dismissAuto(signature(state, table));
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /**
     * 开发自测用：**替玩家点一下**当前第一个可点的按钮（手牌优先，其次是动作按钮）。
     *
     * <p>走的是 {@code AbstractWidget.onClick} —— 和真鼠标点下去是同一条路，包含
     * {@code active} 判断和按钮自己的回调，所以它验的是"输入层到网络包"这条链，
     * 不是绕过界面直接发包。</p>
     *
     * @return 点到的那颗按钮的文案；没有可点的返回 null
     */
    public String devClickFirstActive() {
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button && button.active) {
                String label = button.getMessage().getString();
                button.onClick(button.getX() + button.getWidth() / 2.0,
                        button.getY() + button.getHeight() / 2.0);
                return label;
            }
        }
        return null;
    }

    /** 开发自测用：界面上现在有没有"可点"的按钮（判"输入层真的弹出来了"）。 */
    public boolean devHasActiveButton() {
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button && button.active) {
                return true;
            }
        }
        return false;
    }

    /** 开发自测用：这个界面现在挂着几个按钮（手牌 + 动作）。 */
    public int devButtonCount() {
        int n = 0;
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------

    private record Act(int intent, GameState.ActionType type, int kind, String label) {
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
        if (state.presenting) {
            return "发牌中…";
        }
        String seconds = state.remainingTicks >= 0
                ? "（还剩 " + ((state.remainingTicks + 19) / 20) + " 秒）" : "";
        if (Table.Phase.SETTLING == state.tablePhase || Table.Phase.WAITING == state.tablePhase) {
            if (needsConfirm(state)) {
                return "请确认下一局" + seconds;
            }
        }
        if (state.tablePhase == Table.Phase.WAITING) {
            return "筹备中" + seconds;
        }
        if (state.waitingSeat == state.seat) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "轮到你（" + what + "）" + seconds;
        }
        if (state.waitingSeat >= 0) {
            String what = state.waitingKind == Table.Waiting.RESPONSE ? "响应" : "出牌";
            return "等 " + Seat.of(state.waitingSeat).label() + " 家 " + what;
        }
        return "";
    }
}
