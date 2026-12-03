package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** 客户端侧：打开某张桌子的座位面板（由 {@code ClientboundOpenSeat} 在客户端主线程调用）。 */
public final class ClientSeatPanel {

    private ClientSeatPanel() {
    }

    public static void open(BlockPos table) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.level != null && table != null) {
            mc.setScreen(new TableSeatScreen(table));
        }
    }
}
