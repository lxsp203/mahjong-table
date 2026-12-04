package mahjong.mc.item;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.loading.FMLEnvironment;

/**
 * 三个物品共用的 tooltip 画法（D 组）。
 *
 * <p>都走 {@code Component.translatable(...)}，中英文各自在 {@code lang/} 里 ——
 * 物品名本来就是这么做的，tooltip 跟着走同一套，英文客户端才不是一片中文。</p>
 *
 * <p><b>为什么 Shift 判断要挡一层 {@code FMLEnvironment.dist}</b>：{@code Screen} 是客户端类，
 * 专用服务端的类加载器里没有它。{@code appendHoverText} 正常只在客户端渲染 tooltip 时调用，
 * 但"正常不会"不等于"结构上不会" —— 加一道短路判断，服务端就算调到这个方法也不会去加载
 * {@code net.minecraft.client.gui.screens.Screen}。</p>
 */
final class Tips {

    private Tips() {
    }

    /** 一句话说明（灰）。 */
    static void desc(List<Component> lines, String key) {
        lines.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
    }

    /**
     * 按 Shift 展开的详情。
     *
     * <p>没按 Shift 时只留一句"按住 Shift 看详情"，而不是把三行全摊开 ——
     * 物品栏的 tooltip 一长，鼠标移到旁边就把整屏挡住了。</p>
     */
    static void shift(List<Component> lines, String... keys) {
        if (!shiftDown()) {
            lines.add(Component.translatable("tooltip.mahjong.shift")
                    .withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        for (String key : keys) {
            lines.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
        }
    }

    private static boolean shiftDown() {
        return FMLEnvironment.dist.isClient()
                && net.minecraft.client.gui.screens.Screen.hasShiftDown();
    }
}
