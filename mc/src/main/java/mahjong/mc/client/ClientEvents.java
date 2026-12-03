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
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.TableGeom;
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
 * Esc 取消后本轮不再自动弹，按 {@code M} 可手动重开。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientEvents {

    /** 已经自动弹过 / 被玩家取消的那个"该你动"状态签名。 */
    private static String lastAuto = "";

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

    // ---- D5：坐下后视角也钉在座位 ----

    /** {@code -Dmahjong.seatView=off} 回退到自由视角（位置锁仍然生效）。 */
    private static final boolean SEAT_VIEW =
            !"off".equalsIgnoreCase(System.getProperty("mahjong.seatView", "on"));
    /** 从"现在看的方向"转到座位视角用多少 tick（0.5 秒）。 */
    private static final int FACE_TICKS = 10;
    /** 当前锁定的座位；-1 = 没锁。 */
    private static int faceSeat = -1;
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

    /** 开发自测：到现在为止"代码点击"了几次（`DevAutoShot` 写报告用）。 */
    public static int devClicks() {
        return clicks;
    }

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        TableBlockEntity.clearClientCache();
        ClientHands.clear();
        ClientSeatStates.clear();
        lastAuto = "";
        settlementShown = -1;
        settleAt = -1;
        settleHand = -1;
        clicks = 0;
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
     * D5：坐下之后把视线也钉在座位上（朝桌心、低头看手牌）。
     *
     * <p>位置锁已经在服务端（{@code lockSeats}），但视线是自由的 —— 轮到你时如果正看着别处，
     * 输入层在弹、桌上的牌却不在画面里。这里在客户端每 tick 把 yaw/pitch 拉回座位视角：
     * 换座位/刚坐下时用 0.5 秒从当前方向转过去，之后保持。</p>
     *
     * <p>回退：{@code -Dmahjong.seatView=off}（位置锁仍在，只是视角自由）。</p>
     */
    private static void lockSeatView(Minecraft mc) {
        if (!SEAT_VIEW || !isSeated()) {
            faceSeat = -1;
            return;
        }
        BlockPos table = ClientSeatStates.latest();
        ClientboundSeatState state = table == null ? null : ClientSeatStates.get(table);
        if (state == null || state.seat < 0) {
            faceSeat = -1;
            return;
        }
        int seat = state.seat;
        float targetYaw = ArmRig.seatYaw(seat);
        float targetPitch = (float) TableGeom.lookDownDegrees();
        if (faceSeat != seat) {
            faceSeat = seat;
            faceStartTick = mc.player.tickCount;
            faceFromYaw = mc.player.getYRot();
            faceFromPitch = mc.player.getXRot();
        }
        int elapsed = mc.player.tickCount - faceStartTick;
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
        }
        // 保留一帧的旧角度给渲染插值，避免相机硬跳。
        mc.player.yRotO = mc.player.getYRot();
        mc.player.xRotO = mc.player.getXRot();
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
    }

    /** 从 {@code from} 转到 {@code to} 的最短角度差（−180..180）。 */
    private static float shortestAngle(float from, float to) {
        return (to - from + 540f) % 360f - 180f;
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
        if (java.nio.file.Files.exists(CLICK_FLAG)) {
            maybeAutoClick(mc);
        }
        // D6：理牌（R）。放在"有界面就 return"之前 —— 但 Screen 打开时 KeyMapping 本来就不触发，
        // 所以这里实际只在正常游玩（HUD 可见）时生效；M 详情面板里另有一颗按钮。
        while (ClientSetup.SORT_HAND.consumeClick()) {
            var mode = ClientHands.cycleMode();
            mc.player.displayClientMessage(Component.literal("理牌：" + mode.label()), true);
        }
        if (mc.screen != null) {
            return;
        }

        // M：局末先看结算（D4）；轮到你操作就开输入层；否则开详情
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
        if (state == null || !TableInputScreen.needsInput(state)) {
            return;
        }
        String sig = TableInputScreen.signature(state, table);
        if (sig.equals(lastAuto)) {
            return;
        }
        lastAuto = sig;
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
    private static boolean hasSettlement(BlockPos table) {        PublicTable view = TableBlockEntity.view(table);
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
