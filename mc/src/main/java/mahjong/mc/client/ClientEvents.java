package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.anim.ArmRig;
import mahjong.mc.anim.SoundCue;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.wire.PublicTable;

/**
 * 客户端杂项事件。
 *
 * <p>B1.8：断开连接时把"按主块坐标缓存"的两份数据（公开视图 + 自己手牌）清掉。
 * 它们是 static 的 —— 不清的话，换个世界 / 换台服务器后，同一个坐标上会拿旧牌面画出来。</p>
 *
 * <p>D1：轮到你时自动弹 {@link TableInputScreen}（带光标，按钮在物品栏上方）；
 * Esc 取消后本轮不再自动弹，按牌桌快捷键 可手动重开。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientEvents {

    /** 已经自动弹过 / 被玩家取消的那个"该你动"状态签名。 */
    private static String lastAuto = "";

    /** 开发钩子：{@code DevWorldShot} 自动截图时把它置真，别弹输入层挡桌子。 */
    public static boolean DEV_NO_AUTO_INPUT;

    /**
     * 开发自测：工作目录放一个 {@code .click}，输入层弹出时由代码替玩家点第一个可点的按钮。
     *
     * <p>它走的是 {@link TableInputScreen#devClickFirstActive()} → {@code AbstractWidget.onClick}
     * → 按钮回调 → {@code ServerboundAction}，所以验的是"界面 → 网络包 → 服务端"整条链，
     * 不是绕过界面直接发包。</p>
     */
    private static final java.nio.file.Path CLICK_FLAG = java.nio.file.Path.of(".click");
    private static int lastClickTick;
    private static int clicks;
    /** 已经自动弹过结算面板的局号（D4：每局只弹一次）。 */
    private static int settlementShown = -1;
    private static long currentSession;

    // ---- D5：坐下后的视角 ----

    /**
     * 视角模式。
     *
     * <p>{@code on}（默认）：刚坐下 / 换座位时用 0.5 秒转到座位视角，**之后不再每 tick 拉回** ——
     * 玩家想转头看对家、看牌河都行，鼠标不会被抢。<br>
     * {@code lock}：旧行为，每 tick 硬拉回座位视角（长时间看会"弹回"，只适合演示/截图）。<br>
     * {@code off}：连坐下那一下也不转，位置锁仍然生效。</p>
     */
    private enum SeatViewMode {
        OFF, ONCE, LOCK
    }

    /** {@code -Dmahjong.seatView=on|lock|off}。 */
    private static final SeatViewMode SEAT_VIEW_MODE = seatViewMode(
            System.getProperty("mahjong.seatView", "on"));
    /** 从"现在看的方向"转到座位视角用多少 tick（0.5 秒）。 */
    private static final int FACE_TICKS = 10;
    /** 当前座位；-1 = 没坐 / 不转。 */
    private static int faceSeat = -1;
    /** 这一次"坐下转向"已经结束；{@code ONCE} 模式下之后不再碰鼠标。 */
    private static boolean faceSettled;
    private static int faceStartTick;
    private static float faceFromYaw;
    private static float faceFromPitch;
    /**
     * P2.4b：结算面板延迟多少 tick 再弹。
     *
     * <p>和牌推倒约 0.74 秒（14 张 × 40ms + 220ms）；面板立刻弹出会把整手盖住，
     * 所以先让牌倒完，再弹结算。1.5 秒（30 tick）留一点余量。</p>
     */
    private static final int SETTLE_DELAY_TICKS = 30;
    /** 这一局结算面板最早什么时候可以弹；{@code -1} = 还没排。 */
    private static int settleAt = -1;
    private static int settleHand = -1;

    // ---- C4：事件 → 声音 ----

    /** 上一次播过声音的那张桌子和事件序号；{@code Long.MIN_VALUE} = 还没建立基线。 */
    private static BlockPos lastSoundTable;
    private static long lastSoundSeq = Long.MIN_VALUE;

    /** 开发自测：到现在为止"代码点击"了几次（`DevAutoShot` 写报告用）。 */
    public static int devClicks() {
        return clicks;
    }

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        resetWorld();
    }

    @SubscribeEvent
    public static void onUnload(net.minecraftforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) resetWorld();
    }

    private static void resetWorld() {
        currentSession = 0;
        faceSeat = -1;
        ArmRenderer.resetArm();
        TableBlockEntity.clearClientCache();
        ClientHands.clear();
        ClientSeatStates.clear();
        lastAuto = "";
        settlementShown = -1;
        settleAt = -1;
        settleHand = -1;
        clicks = 0;
        lastSoundTable = null;
        lastSoundSeq = Long.MIN_VALUE;
        // E：退世界/换服时把还没消失的 toast 和 banner 清掉，免得跟到下一个世界
        UiNotice.clear();
        ClientBubbles.clear();
        TableGuests.clear();
    }

    /** 玩家 Esc 关掉输入层后，同一次"该你动"不再自动弹。 */
    public static void dismissAuto(String signature) {
        lastAuto = signature == null ? "" : signature;
    }

    /**
     * C1 §6.6：坐下之后不能走动。
     *
     * <p>这里是<b>手感</b>那一半（把输入吃掉，人就站得住，不会一抖一抖）；权威那一半在
     * {@code ServerTables.lockSeats}（漂 0.3 格以上才拉一次）。潜行<b>不锁</b> —— 它是离桌入口。</p>
     */
    @SubscribeEvent
    public static void onMovementInput(MovementInputUpdateEvent event) {
        if (!isSeated()) {
            return;
        }
        net.minecraft.client.player.Input input = event.getInput();
        input.forwardImpulse = 0f;
        input.leftImpulse = 0f;
        input.jumping = false;
        input.up = false;
        input.down = false;
    }

    /** 我是不是正坐在一张还在用的牌桌上。 */
    private static boolean isSeated() {
        BlockPos table = ClientSeatStates.latest();
        if (table == null || !ClientSeatStates.fresh(table, 2000)) {
            return false;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        return state != null && state.seat >= 0 && state.tablePhase != Table.Phase.CLOSED;
    }

    /**
     * D5：坐下后**转一次**座位视角；默认不持续抢鼠标。
     *
     * <p>位置锁已经在服务端（{@code lockSeats}），但视线是自由的 —— 轮到你时如果正看着别处，
     * 输入层在弹、桌上的牌却不在画面里。这里只在刚坐下 / 换座位时用 0.5 秒从当前方向转过去，
     * 转完就交还鼠标；想转头看对家、看牌河不会被每 tick 拉回。</p>
     *
     * <p>老的"每 tick 硬拉回"保留成 {@code -Dmahjong.seatView=lock}（演示/截图用）；
     * {@code off} 连坐下那一下也不转，位置锁仍在。</p>
     */
    private static void lockSeatView(Minecraft mc) {
        if (SEAT_VIEW_MODE == SeatViewMode.OFF || !isSeated()) {
            faceSeat = -1;
            faceSettled = false;
            return;
        }
        BlockPos table = ClientSeatStates.latest();
        ClientboundSeatState state = table == null ? null : ClientSeatStates.get(table);
        if (state == null || state.seat < 0) {
            faceSeat = -1;
            faceSettled = false;
            return;
        }
        int seat = state.seat;
        float targetYaw = ArmRig.seatYaw(seat);
        float targetPitch = TableBlock.sizeAt(mc.level, table).seatedPitch();
        if (faceSeat != seat) {
            faceSeat = seat;
            faceSettled = false;
            faceStartTick = mc.player.tickCount;
            faceFromYaw = mc.player.getYRot();
            faceFromPitch = mc.player.getXRot();
        }
        if (faceSettled) {
            return;                                  // ONCE：转完就不再碰鼠标
        }
        int elapsed = mc.player.tickCount - faceStartTick;
        if (elapsed < 0) {
            // 重生 / 客户端实体重建：tickCount 会归零，从当前方向重新起 0.5 秒，不跳。
            faceStartTick = mc.player.tickCount;
            faceFromYaw = mc.player.getYRot();
            faceFromPitch = mc.player.getXRot();
            elapsed = 0;
            faceSettled = false;
        }
        float yaw;
        float pitch;
        if (elapsed < FACE_TICKS) {
            float t = (elapsed + 1) / (float) FACE_TICKS;
            float e = t * t * (3 - 2 * t);
            yaw = faceFromYaw + shortestAngle(faceFromYaw, targetYaw) * e;
            pitch = faceFromPitch + (targetPitch - faceFromPitch) * e;
        } else {
            yaw = targetYaw;
            pitch = targetPitch;
            if (SEAT_VIEW_MODE == SeatViewMode.ONCE) {
                faceSettled = true;                  // 最后一下落到精确值，下一 tick 起自由
            }
        }
        // 保留一帧的旧角度给渲染插值，避免相机硬跳。
        mc.player.yRotO = mc.player.getYRot();
        mc.player.xRotO = mc.player.getXRot();
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
    }

    /** 解析 {@code mahjong.seatView}；认不出的值按默认 {@code on}。 */
    private static SeatViewMode seatViewMode(String raw) {
        if (raw == null) {
            return SeatViewMode.ONCE;
        }
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "off", "false", "0" -> SeatViewMode.OFF;
            case "lock" -> SeatViewMode.LOCK;
            default -> SeatViewMode.ONCE;
        };
    }

    /** 从 {@code from} 转到 {@code to} 的最短角度差（−180..180）。 */
    private static float shortestAngle(float from, float to) {
        return (to - from + 540f) % 360f - 180f;
    }

    /** 开局立即播放骰声，飞牌和副露按动画的实际落点时间播放。 */
    private static void playTableSounds() {
        BlockPos table = ClientSeatStates.latest();
        if (table == null || !ClientSeatStates.fresh(table, 1500)) {
            lastSoundTable = null;
            lastSoundSeq = Long.MIN_VALUE;
            return;
        }
        PublicTable view = TableBlockEntity.view(table);
        if (view == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getBlockEntity(table) instanceof TableBlockEntity be)) return;
        if (be.rollProgress(0) < 1 && (!table.equals(lastSoundTable) || view.animSeq() != lastSoundSeq)) {
            TableSounds.play(table, SoundCue.DICE);
        }
        lastSoundTable = table;
        lastSoundSeq = view.animSeq();
        be.tilesFor();
        if (be.animation() != null) {
            for (SoundCue cue : be.animation().impacts(TableBlockEntity.nowMs())) TableSounds.play(table, cue);
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        // D5：坐下之后视线也锁在座位；不然轮到你时如果正在看别处，桌上的牌就不在画面里。
        lockSeatView(mc);
        // C4：和动画共用一份事件序号，按落点时间消费碰撞声。
        playTableSounds();
        if (java.nio.file.Files.exists(CLICK_FLAG)) {
            maybeAutoClick(mc);
        }
        // D6：理牌（R）。放在"有界面就 return"之前 —— 但 Screen 打开时 KeyMapping 本来就不触发，
        // 所以这里实际只在正常游玩（HUD 可见）时生效；牌桌详情面板里另有一颗按钮。
        while (ClientSetup.SORT_HAND.consumeClick()) {
            var mode = ClientHands.cycleMode();
            mc.player.displayClientMessage(Component.literal("理牌：" + mode.label()), true);
        }
        if (mc.screen != null) {
            return;
        }

        while (ClientSetup.INTERACT.consumeClick()) {
            BlockPos table = ClientSeatStates.latest();
            if (table == null || !ClientSeatStates.fresh(table, 1500)) continue;
            var state = ClientSeatStates.get(table);
            if (state != null && state.seat >= 0 && !TableInputScreen.needsConfirm(state)) {
                mc.setScreen(new GuestScreen(table, false));
                return;
            }
        }

        // 牌桌快捷键：局末先看结算（D4）；轮到你操作就开输入层；否则开详情
        while (ClientSetup.OPEN_TABLE.consumeClick()) {
            BlockPos table = ClientSeatStates.latest();
            if (table == null) {
                continue;
            }
            ClientboundSeatState state = ClientSeatStates.get(table);
            if (hasSettlement(table)) {
                mc.setScreen(new TableSettlementScreen(table));
            } else if (state != null && ClientSeatStates.fresh(table, 1500)
                    && TableInputScreen.needsInput(state)) {
                mc.setScreen(new TableInputScreen(table));
            } else {
                mc.setScreen(new TableScreen(table));
            }
        }
        if (mc.screen != null) {
            return;
        }

        // N：平面图（D2）。任何时候都能看 —— 它只读公开视图 + 自己那份手牌，不需要"该你动"
        while (ClientSetup.OPEN_MAP.consumeClick()) {
            BlockPos mapTable = ClientSeatStates.latest();
            if (mapTable != null) {
                mc.setScreen(new TableMapScreen(mapTable));
            }
        }
        if (mc.screen != null) {
            return;
        }
        // J：座位面板（D3）—— 坐着就对自己这张，没坐就看准星对着的桌子
        while (ClientSetup.SEAT_PANEL.consumeClick()) {
            BlockPos target = seatPanelTarget(mc);
            if (target != null) {
                mc.setScreen(new TableSeatScreen(target));
            }
        }
        if (mc.screen != null) {
            return;
        }
        // 轮到你时自动弹输入层（每次"该你动"只弹一次）；局末先弹结算（每局一次）
        BlockPos table = ClientSeatStates.latest();
        if (table == null || !ClientSeatStates.fresh(table, 1500)) {
            return;
        }
        long session = ClientSeatStates.get(table).session;
        if (currentSession != session) {
            currentSession = session;
            settlementShown = settleAt = settleHand = -1;
            lastAuto = "";
        }
        if (hasSettlement(table)) {
            // 局末已经能看到摊牌：输入层如果还开着（可能是最后一打出牌那一层），
            // 先关掉，让结算面板接管"确认下一局"——否则 .click 会在输入层上先点掉确认，
            // 下一局直接开始，结算面板只剩"关闭"（2026-12-02 自动验收踩到）。
            if (mc.screen instanceof TableInputScreen) {
                mc.setScreen(null);
            }
            // 等"这一局"的状态包到齐再弹：公开视图（结算）比状态包早几拍，
            // 太早弹面板会读到上一拍的 confirmed，于是"确认下一局"按钮根本不出现。
            int hand = TableBlockEntity.view(table).handNumber();
            ClientboundSeatState fresh = ClientSeatStates.get(table);
            boolean ready = fresh != null && fresh.handNumber == hand
                    && (fresh.tablePhase == Table.Phase.SETTLING
                    || (fresh.tablePhase == Table.Phase.WAITING && fresh.handNumber > 0));
            if (ready && settlementShown != hand) {
                // P2.4b：先让赢家整手推倒（~0.74s），再弹结算面板盖住桌面。
                if (settleHand != hand) {
                    settleHand = hand;
                    settleAt = mc.player.tickCount + SETTLE_DELAY_TICKS;
                }
                if (mc.player.tickCount < settleAt) {
                    return;
                }
                settlementShown = hand;
                mc.setScreen(new TableSettlementScreen(table));
                // 给自动截图留时间：面板上第一次点击至少等 10 tick
                lastClickTick = mc.player.tickCount;
            }
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
        if (state != null && state.tablePhase == Table.Phase.SETTLING) {
            // 局末：公开视图（结算）比状态包晚几拍，这几拍里先别抢着弹输入层 ——
            // 否则玩家会在输入层点掉"确认"，结算面板再弹出来时就只剩"关闭"了。
            return;
        }
        if (DEV_NO_AUTO_INPUT) {
            return;                     // 自动截图时别让输入层挡住桌子
        }
        if (state == null || !TableInputScreen.needsInput(state)) {
            return;
        }
        String sig = TableInputScreen.signature(state, table);
        if (sig.equals(lastAuto)) {
            return;
        }
        lastAuto = sig;
        lastClickTick = mc.player.tickCount - 4;
        mc.setScreen(new TableInputScreen(table));
    }

    /**
     * J 的目标桌：**坐着的优先**；没坐就看准星对着的那张桌子（D3 的"入座"路径）。
     *
     * <p>只看"最近一次状态包"不够 —— 人离开座位之后旧状态还会在缓存里留一会儿，
     * 所以必须同时要求它还是新鲜的（{@code fresh}）。</p>
     */
    private static BlockPos seatPanelTarget(Minecraft mc) {
        BlockPos latest = ClientSeatStates.latest();
        if (latest != null && ClientSeatStates.get(latest) != null
                && ClientSeatStates.fresh(latest, 1500)) {
            return latest;
        }
        if (mc.level != null && mc.hitResult instanceof BlockHitResult hit) {
            var state = mc.level.getBlockState(hit.getBlockPos());
            if (state.getBlock() instanceof TableBlock) {
                return TableBlock.masterPos(hit.getBlockPos(), state);
            }
        }
        return null;
    }

    /** 这张桌子现在有没有"摊开的结算"（D4）。 */
    private static boolean hasSettlement(BlockPos table) {
        PublicTable view = TableBlockEntity.view(table);
        return view != null && view.settlement() != null
                && view.phase() == GameState.Phase.ENDED;
    }

    /** 开发自测：轮到你 / 局末结算时，由代码点一下第一个可点的按钮（每 10 tick 最多一次）。 */
    private static void maybeAutoClick(Minecraft mc) {
        int now = mc.player.tickCount;
        if (now - lastClickTick < 10) {
            return;
        }
        String label;
        String screenName;
        int buttons;
        if (mc.screen instanceof TableInputScreen input) {
            if (!input.devHasActiveButton()) {
                return;
            }
            label = input.devClickFirstActive();
            screenName = "输入层";
            buttons = input.devButtonCount();
        } else if (mc.screen instanceof TableSettlementScreen settle) {
            if (!settle.devHasActiveButton()) {
                return;
            }
            label = settle.devClickFirstActive();
            screenName = "结算面板";
            buttons = settle.devButtonCount();
        } else {
            return;
        }
        if (label != null) {
            lastClickTick = now;
            clicks++;
            MahjongMod.LOG.info("[mahjong client] 自动点击{} #{}：{}（界面共 {} 个按钮）",
                    screenName, clicks, label, buttons);
        }
    }
}
