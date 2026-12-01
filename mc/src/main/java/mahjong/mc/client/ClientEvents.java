package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.net.ClientHands;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;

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

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        TableBlockEntity.clearClientCache();
        ClientHands.clear();
        ClientSeatStates.clear();
        lastAuto = "";
    }

    /** 玩家 Esc 关掉输入层后，同一次"该你动"不再自动弹。 */
    public static void dismissAuto(String signature) {
        lastAuto = signature == null ? "" : signature;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) {
            return;
        }

        // M：需要操作就直接开输入层（带光标）；否则开详情
        while (ClientSetup.OPEN_TABLE.consumeClick()) {
            BlockPos table = ClientSeatStates.latest();
            if (table == null) {
                continue;
            }
            ClientboundSeatState state = ClientSeatStates.get(table);
            if (state != null && ClientSeatStates.fresh(table, 1500)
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
        // 轮到你时自动弹输入层（每次"该你动"只弹一次）
        BlockPos table = ClientSeatStates.latest();
        if (table == null || !ClientSeatStates.fresh(table, 1500)) {
            return;
        }
        ClientboundSeatState state = ClientSeatStates.get(table);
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
}
