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
import mahjong.mc.anim.AnimTuning;
import mahjong.mc.block.TableBlockEntity;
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

    // 默认直接使用本家牌位。仅在显式关闭 3D 点牌时注册旧版手牌按钮。
    private int[] kinds = new int[0];
    private final List<TileButton> handButtons = new ArrayList<>();
    private UiButton interact;
    private int handW;
    private int actionW;
    private int panelTop, panelBottom, hintTop, hintBottom;
    /** 鼠标停在第几张手牌上；-1 = 没停在任何一张（手回 REST）。 */
    private int hoveredHand = -1;
    final HandPicker picker = new HandPicker();
    private int worldHover = -1;
    private long submittedUntil;
    private int devTarget = -1;
    private int devWait;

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
        var hand = ClientHands.get(state.table);
        var view = mahjong.mc.block.TableBlockEntity.view(state.table);
        return state.waitingSeat == state.seat && hand != null && view != null
                && hand.session() == state.session && hand.hand() == state.handNumber
                && hand.seq() == state.seq && view.animSeq() == state.seq;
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
        return state.session + ":" + state.action + ":" + table.toShortString() + ":" + state.handNumber + ":" + state.seat + ":"
                + state.tablePhase + ":" + state.waitingSeat + ":" + state.waitingKind + ":"
                + state.confirmed + ":" + state.options.hashCode();
    }

    @Override
    protected void init() {
        picker.clear();
        worldHover = -1;
        handButtons.clear();
        kinds = new int[0];
        handW = 0;
        hoveredHand = -1;
        ClientboundSeatState state = ClientSeatStates.get(table);
        ClientHands.View hand = ClientHands.get(table);
        if (lastStateVersion != ClientSeatStates.version()) submittedUntil = 0;
        lastHandVersion = ClientHands.version();
        lastStateVersion = ClientSeatStates.version();
        if (state == null) {
            return;
        }

        if (hand != null) kinds = hand.kinds();
        panelBottom = WaitDisplay.panelBottom(minecraft, height);
        int rowBottom = panelBottom - 5;
        if (!HandPicker.ENABLED && kinds.length > 0) {
            int gap = 2;
            int bw = Math.max(14, Math.min(34, (width - 30) / kinds.length - gap));
            int handH = TileButton.heightFor(bw);
            handW = kinds.length * (bw + gap) - gap;
            int handX = (width - handW) / 2;
            int handY = rowBottom - handH;
            boolean active = state.gamePhase == GameState.Phase.SELF_ACTION
                    && state.hasOption(GameState.ActionType.DISCARD);
            for (int i = 0; i < kinds.length; i++) {
                int slot = i;
                TileButton b = TileButton.of(table, handX + i * (bw + gap), handY, bw, handH,
                        kinds[i], btn -> discard(slot));
                b.active = active;
                addRenderableWidget(b);
                handButtons.add(b);
            }
            rowBottom = handY - 8;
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
        int actionH = 18;
        int actionY = rowBottom - actionH;
        hintBottom = hintTop = panelTop = (actions.isEmpty() ? rowBottom : actionY) - 17;

        int x = (width - actionW) / 2;
        for (Act a : actions) {
            UiButton b = UiButton.of(x, actionY, aw, actionH, Component.literal(a.label), btn ->
                    ServerboundAction.send(table, a.intent, a.type, a.kind));
            addRenderableWidget(b);
            x += aw + agap;
        }

        interact = null;
        if (state.gamePhase == GameState.Phase.SELF_ACTION && state.hasOption(GameState.ActionType.DISCARD)) {
            String key = ClientSetup.INTERACT.getTranslatedKeyMessage().getString();
            String label = ClientSetup.INTERACT.isUnbound() || font.width(key) > 28 ? "互动" : "互动 [" + key + "]";
            interact = addRenderableWidget(UiButton.of(width-76,8,68,18,Component.literal(label),b -> openInteraction()));
            updateInteraction();
        }

        int forced = forcedHover();
        if (forced >= 0 && kinds.length > 0) {
            hoveredHand = Math.min(forced, kinds.length - 1);
        }
    }

    private void updateInteraction() {
        if (interact == null) return;
        var state = ClientSeatStates.get(table);
        boolean visible = false;
        if (state != null) for (int i=0; i<4; i++) {
            if (TableGuests.at(table,state.session,i) != null) { visible = true; break; }
        }
        interact.visible = visible;
        interact.active = visible && canDiscardNow();
    }

    private boolean openInteraction() {
        if (!canDiscardNow()) return false;
        minecraft.setScreen(new GuestScreen(table, false));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (ClientSetup.INTERACT.isActiveAndMatches(com.mojang.blaze3d.platform.InputConstants.getKey(key,scan))
                && openInteraction()) return true;
        return super.keyPressed(key,scan,modifiers);
    }

    @Override
    public void tick() {
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state == null || !ClientSeatStates.fresh(table, 1500) || !needsInput(state)) {
            // 网络状态切换期间关闭旧界面，不把新动作记成玩家按过 Esc。
            super.onClose();
            return;
        }
        // 开发钩子：让世界手臂在下一帧之前就知道要伸到哪一格（截图用）。
        int forced = forcedHover();
        if (forced >= 0 && kinds.length > 0) {
            hoveredHand = Math.min(forced, kinds.length - 1);
        }
        if (ClientHands.version() != lastHandVersion || ClientSeatStates.version() != lastStateVersion) {
            this.clearWidgets();
            this.init();
        } else updateInteraction();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 悬停：世界手臂在 GUI 之前画，所以这里记下的是给下一帧用的；
        // mouseMoved 也会更新，鼠标一动就能跟上。.arm-hover 存在时强制覆盖（截图/调参）。
        var window = minecraft.getWindow();
        double x = minecraft.mouseHandler.xpos() * width / window.getScreenWidth();
        double y = minecraft.mouseHandler.ypos() * height / window.getScreenHeight();
        if (devTarget >= 0) {
            var ndc = picker.center(devTarget);
            if (ndc != null) {
                x = (ndc.x + 1) * width / 2;
                y = (1 - ndc.y) * height / 2;
            }
        }
        updateHover(x, y);
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state != null) {
            String status = statusText(state);
            boolean canDiscard = canDiscardNow();
            var hints = WaitDisplay.get(state);
            int discard = canDiscard && hoveredHand >= 0 ? kinds[hoveredHand] : -1;
            // 极小窗口中把听牌提示放到桌面上方，给中间的立牌留出点击区域。
            hintBottom = panelTop < height / 2 + 32 ? height / 4 : panelTop;
            hintTop = WaitDisplay.draw(g, font, width, hintBottom, hints, discard);
            if (HandPicker.ENABLED && canDiscard) {
                String prompt = worldHover >= 0 ? "左键打出「" + tileName(kinds[worldHover]) + "」"
                        : !minecraft.options.getCameraType().isFirstPerson() ? "Esc 后切回第一人称，按 " + ClientSetup.OPEN_TABLE.getTranslatedKeyMessage().getString()
                        : "左键点桌上手牌";
                if (worldHover < 0 && hints != null && hints.canReady() && picker.ready()) {
                    prompt = "可听牌，移到手牌查看";
                }
                status = prompt + "  ·  " + status;
            }
            int panelW = Math.max(font.width(status), Math.max(handW, actionW)) + 16;
            UiKit.panel(g, (width - panelW) / 2, panelTop, panelW, panelBottom - panelTop);
            g.drawCenteredString(font, status, width / 2, panelTop + 5, UiTheme.TEXT_GOLD);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 透明：3D 牌桌保持可见
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        updateHover(mouseX, mouseY);
        super.mouseMoved(mouseX, mouseY);
    }

    private boolean canDiscardNow() {
        if (kinds.length == 0 || TableBlockEntity.nowMs() < submittedUntil
                || lastHandVersion != ClientHands.version() || lastStateVersion != ClientSeatStates.version()
                || !ClientSeatStates.fresh(table, 1500)) return false;
        var state = ClientSeatStates.get(table);
        var hand = ClientHands.get(table);
        return state != null && hand != null && hand.seat() == state.seat && state.seat >= 0
                && state.tablePhase == Table.Phase.RUNNING && state.gamePhase == GameState.Phase.SELF_ACTION
                && state.hasOption(GameState.ActionType.DISCARD) && needsInput(state);
    }

    void beginPicking(TableBlockEntity be) {
        if (HandPicker.ENABLED && table.equals(be.getBlockPos()) && canDiscardNow()) {
            picker.begin(be, ClientHands.get(table));
        }
    }

    private int tableAt(double x, double y) {
        if (interact != null && interact.visible && interact.isMouseOver(x,y)) return -1;
        if (y >= panelTop || (y >= hintTop && y < hintBottom) || !picker.ready() || !canDiscardNow()) return -1;
        int index = picker.pick(x, y, width, height, worldHover);
        return index >= 0 && index < kinds.length ? index : -1;
    }

    private boolean discard(int slot) {
        if (slot < 0 || slot >= kinds.length || !canDiscardNow()) return false;
        submittedUntil = TableBlockEntity.nowMs() + AnimTuning.GRAB_TIMEOUT_MS;
        picker.clear();
        worldHover = hoveredHand = -1;
        ArmRenderer.startThrow(table, slot, kinds.length);
        ServerboundAction.send(table, ServerboundAction.INTENT_GAME,
                GameState.ActionType.DISCARD, kinds[slot]);
        return true;
    }

    private void updateHover(double x, double y) {
        int forced = forcedHover();
        int gui = handAt(x, y);
        worldHover = forced < 0 && gui < 0 ? tableAt(x, y) : -1;
        hoveredHand = forced >= 0 ? Math.min(forced, kinds.length - 1) : Math.max(gui, worldHover);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) return true;
        if (button > 0 && ClientSetup.INTERACT.isActiveAndMatches(
                com.mojang.blaze3d.platform.InputConstants.Type.MOUSE.getOrCreate(button)) && openInteraction()) return true;
        if (button != 0) return false;
        return discard(tableAt(x, y));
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
        int scan = DevAutoShot.scanSlot();
        if (scan >= 0) return scan;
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
        return kinds.length;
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

    /** 开发验收走桌面点牌或真实可见按钮，不直接发包。 */
    public String devClickFirstActive() {
        if (DevAutoShot.scanSlot() >= 0 && kinds.length > 0) return null;
        if (DevAutoShot.GUEST_SCAN && canDiscardNow() && DevAutoShot.testGreeting(this)) return null;
        if (HandPicker.ENABLED && canDiscardNow()) return devClickTable();
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button && button != interact && button.active) {
                String label = button.getMessage().getString();
                return mouseClicked(button.getX() + button.getWidth() / 2.0,
                        button.getY() + button.getHeight() / 2.0, 0) ? label : null;
            }
        }
        return null;
    }

    /** 仅在隔离截图世界中依次试点左端、摸牌位和中间。每次先校对所有实际可见的牌心。 */
    private String devClickTable() {
        if (++devWait > 60) {
            DevAutoShot.pickFailed = true;
            mahjong.mc.MahjongMod.LOG.error("[mahjong] pick timeout, ready={} hover={} target={}",
                    picker.ready(), worldHover, devTarget);
            return null;
        }
        int n = kinds.length;
        if (devTarget < 0) {
            for (int i = 0; i < n; i++) {
                var p = picker.center(i);
                if (p == null || tableAt((1+p.x)*width/2, (1-p.y)*height/2) != i) return null;
            }
            devTarget = switch (DevAutoShot.picked % 3) {
                case 0 -> 0;
                case 1 -> n - 1;
                default -> n / 2;
            };
            devWait = 0;
            return null;
        }
        if (devWait < 6 || worldHover != devTarget) return null;
        var p = picker.center(devTarget);
        if (p == null) return null;
        double x = (1+p.x)*width/2, y = (1-p.y)*height/2;
        int target = devTarget;
        DevAutoShot.capturePick(minecraft);
        boolean ok = children().stream().noneMatch(TileButton.class::isInstance)
                && (actionW > 0 || !mouseClicked(width / 2.0, height - 35, 0)) && !mouseClicked(x,y,1) && !mouseClicked(1,1,0)
                && mouseClicked(x,y,0) && !mouseClicked(x,y,0);
        if (!ok) DevAutoShot.pickFailed = true;
        else DevAutoShot.picked++;
        devTarget = -1;
        devWait = 0;
        return ok ? "3D #" + target + " " + tileName(kinds[target]) : null;
    }

    /** 开发自测用：界面上现在有没有"可点"的按钮（判"输入层真的弹出来了"）。 */
    public boolean devHasActiveButton() {
        if (HandPicker.ENABLED && canDiscardNow()) return true;
        for (GuiEventListener child : this.children()) {
            if (child instanceof Button button && button != interact && button.active) {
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
