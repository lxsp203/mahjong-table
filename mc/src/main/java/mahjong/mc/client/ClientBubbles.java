package mahjong.mc.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;

/**
 * 女仆 / 村民头顶的聊天气泡（客户端渲染那一半）。
 *
 * <p><b>为什么不用聊天栏</b>：E 组已经规定“一局聊天栏 0 条”；而且聊天栏会把
 * “谁在说话”这个信息丢掉。气泡直接投影到实体头顶，谁说的、什么态度，一眼就能看出来。</p>
 *
 * <p><b>为什么画在屏幕空间</b>：世界空间画布要自己处理 billboard、深度、透明排序；
 * 这里只是把实体头顶的世界坐标手工投到屏幕（和相机同一套 look/up/left 基），
 * 再用 {@link GuiGraphics} 画圆角/描边/文字，稳定且不受地形遮挡影响。</p>
 *
 * <p>气泡会随距离缩小（按透视比例），但为了可读性限制在 0.75–1.15 倍之间。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientBubbles {

    /** 一条气泡活多久（毫秒）。 */
    private static final long LIFE_MS = 2400;
    private static final long FADE_IN_MS = 160;
    private static final long FADE_OUT_MS = 360;
    /** 最多同时保留几条（防止狂刷）。 */
    private static final int MAX_BUBBLES = 5;
    /** 超过这个距离不画。 */
    private static final double MAX_DIST = 42.0;
    /** 一句话最多占多宽（GUI 像素）。 */
    private static final int MAX_TEXT_W = 190;

    private record Bubble(BlockPos table, int style, String text, long bornMs) {

        float alpha(long now) {
            long age = now - bornMs;
            if (age < 0 || age >= LIFE_MS) {
                return 0f;
            }
            if (age < FADE_IN_MS) {
                return age / (float) FADE_IN_MS;
            }
            long left = LIFE_MS - age;
            if (left < FADE_OUT_MS) {
                return left / (float) FADE_OUT_MS;
            }
            return 1f;
        }

        boolean expired(long now) {
            return now - bornMs >= LIFE_MS;
        }
    }

    /** 按实体 id 保存；同一实体新气泡覆盖旧的。 */
    private static final Map<Integer, Bubble> BUBBLES = new HashMap<>();

    private ClientBubbles() {
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    /** 由 {@code ClientboundMobBubble} 在主线程调用。 */
    public static void push(BlockPos table, int entityId, int style, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        BUBBLES.values().removeIf(b -> b.table.equals(table));
        BUBBLES.put(entityId, new Bubble(table, style, text, nowMs()));
        if (BUBBLES.size() > MAX_BUBBLES) {
            Iterator<Integer> it = BUBBLES.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    static void remove(int id) { BUBBLES.remove(id); }

    public static void clear() {
        BUBBLES.clear();
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || (mc.screen != null && !(mc.screen instanceof TableInputScreen))) {
            return;
        }
        if (BUBBLES.isEmpty()) {
            return;
        }
        long now = nowMs();
        BUBBLES.values().removeIf(b -> b.expired(now));
        if (BUBBLES.isEmpty()) {
            return;
        }

        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        int sw = event.getWindow().getGuiScaledWidth();
        int sh = event.getWindow().getGuiScaledHeight();
        float partial = mc.getFrameTime();

        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 camPos = camera.getPosition();
        Vec3 look = toVec(camera.getLookVector());
        Vec3 up = toVec(camera.getUpVector());
        Vec3 left = toVec(camera.getLeftVector());
        double fov = Math.toRadians(mc.options.fov().get()) / 2.0;
        double focal = (sh / 2.0) / Math.tan(fov);

        List<Integer> dead = new ArrayList<>();
        for (Map.Entry<Integer, Bubble> entry : BUBBLES.entrySet()) {
            Entity entity = mc.level.getEntity(entry.getKey());
            if (entity == null || entity.isRemoved()) {
                dead.add(entry.getKey());
                continue;
            }
            Bubble bubble = entry.getValue();
            float alpha = bubble.alpha(now);
            if (alpha <= 0f) {
                continue;
            }

            double ex = Mth.lerp(partial, entity.xOld, entity.getX());
            double ey = Mth.lerp(partial, entity.yOld, entity.getY());
            double ez = Mth.lerp(partial, entity.zOld, entity.getZ());
            Vec3 head = new Vec3(ex, ey + Math.max(entity.getBbHeight(), bubble.style == 0 ? 2.13 : 1.9) + 0.12, ez);
            Vec3 rel = head.subtract(camPos);
            double depth = rel.dot(look);
            if (depth < 0.35 || depth > MAX_DIST) {
                continue;
            }
            double sx = sw / 2.0 - rel.dot(left) * focal / depth;
            double sy = sh / 2.0 - rel.dot(up) * focal / depth;
            if (sx < -80 || sx > sw + 80 || sy < -sh * .35 || sy > sh + 40) {
                continue;
            }

            String text = elide(font, bubble.text(), MAX_TEXT_W);
            int tw = font.width(text);
            int bw = tw + 18;
            int bh = 18;
            int x = Mth.clamp((int) Math.round(sx - bw / 2.0), 2, Math.max(2, sw - bw - 2));
            int y = (int) Math.round(sy - bh - 8);
            // 靠近屏幕上沿时，气泡要整体下移，不能只留一条边在屏幕外。
            if (y < 14) {
                y = 14;
            }
            if (y + bh > sh - 4) {
                y = Math.max(14, sh - bh - 4);
            }

            boolean maid = bubble.style() == 0;
            int bg = maid ? 0xFFF7E9CB : 0xFF2A2A2A;
            int border = maid ? 0xFFC9A961 : 0xFFA63528;
            int accent = maid ? 0xFFE8CE94 : 0xFFA63528;
            int textColor = maid ? 0xFF3A2A1A : 0xFFF3EAD3;

            int bgA = withAlpha(bg, alpha * 0.96f);
            int borderA = withAlpha(border, alpha);
            int accentA = withAlpha(accent, alpha);
            int textA = withAlpha(textColor, alpha);

            // 尾巴（先画，压在气泡底边下面，看起来才是从头顶冒出来的）
            int tx = x + bw / 2;
            for (int i = 0; i < 5; i++) {
                g.fill(tx - i, y + bh + i, tx + i + 1, y + bh + i + 1, borderA);
            }
            for (int i = 0; i < 4; i++) {
                g.fill(tx - i + 1, y + bh + i, tx + i, y + bh + i + 1, bgA);
            }

            g.fill(x - 1, y - 1, x + bw + 1, y + bh + 1, borderA);
            g.fill(x, y, x + bw, y + bh, bgA);
            g.fill(x, y, x + 3, y + bh, accentA);
            g.drawString(font, text, x + 9, y + 5, textA, false);
        }
        for (int id : dead) {
            BUBBLES.remove(id);
        }
    }

    private static Vec3 toVec(org.joml.Vector3f v) {
        return new Vec3(v.x(), v.y(), v.z());
    }

    private static String elide(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int budget = maxWidth - font.width(ellipsis);
        int end = text.length();
        while (end > 1 && font.width(text.substring(0, end)) > budget) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }

    private static int withAlpha(int argb, float a) {
        int alpha = Math.max(0, Math.min(255, Math.round(255f * a)));
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
