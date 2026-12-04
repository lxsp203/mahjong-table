package mahjong.mc.client;

import java.util.List;
import java.util.Optional;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import mahjong.mc.client.ui.UiKit;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.registry.ModItems;

/**
 * 开发钩子用的一屏：三个物品各 3 倍大，右边是它们的 tooltip。
 *
 * <p><b>为什么自己画 tooltip</b>：原版 tooltip 只在鼠标悬停时出现，
 * 而自动截图没有鼠标。这里直接调 {@code ItemStack.getTooltipLines(...)} —— 走的是和
 * 悬停完全同一条 {@code appendHoverText} 链，所以文案 / 折行 / 颜色都是真结果。</p>
 *
 * <p>它只给 {@link DevItemShot} 用，不注册进任何按键 / 菜单。</p>
 */
public final class ItemShowcaseScreen extends Screen {

    private final ItemStack[] stacks = {
            new ItemStack(ModBlocks.TABLE_ITEM.get()),
            new ItemStack(ModItems.WALLET.get()),
            new ItemStack(ModItems.DICE.get()),
    };

    public ItemShowcaseScreen() {
        super(Component.literal("物品图标与 tooltip"));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        int left = 20;
        int top = 16;
        UiKit.panel(g, left, top, this.width - 2 * left, this.height - 2 * top);
        UiKit.title(g, this.font, "物品图标 + tooltip", this.width / 2, top + 6,
                this.width - 2 * left - 24);

        for (int i = 0; i < stacks.length; i++) {
            int y = top + 44 + i * 56;
            g.pose().pushPose();
            g.pose().translate(left + 24, y, 0);
            g.pose().scale(3f, 3f, 1f);
            g.renderItem(stacks[i], 0, 0);
            g.pose().popPose();
            List<Component> lines = stacks[i].getTooltipLines(Minecraft.getInstance().player,
                    TooltipFlag.Default.NORMAL);
            g.renderTooltip(this.font, lines, Optional.empty(), left + 92, y - 2);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
