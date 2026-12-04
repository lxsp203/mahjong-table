package mahjong.mc.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.game.NoticeKind;
import mahjong.mc.MahjongMod;

/**
 * 右上角 toast + 屏幕中央大标题（E · 聊天栏静音的客户端那一半）。
 *
 * <p><b>为什么要自己画</b>：原版的 {@code SystemToast} 是"成就 / 配方解锁"那种样式
 * （左上角、灰色、带图标位），拿来放"托管 100 钻已退回"既不像也不好看。这里只用
 * {@code g.fill} + 字体，不引入任何贴图 —— 和 A 组的国风 UI 图集不冲突，以后要换皮
 * 只改这个类的三个常量。</p>
 *
 * <p><b>时间用 {@code System.nanoTime} 而不是 tick</b>：淡入淡出要按帧插值，tick
 * （20 Hz）会让淡出看起来一顿一顿。这和 {@code Animator} 用墙钟是同一个理由。</p>
 *
 * <p><b>不排队会怎样</b>：入座 + 排队 + 退款可能在同一秒内发生。所以 toast 是队列
 * （最多同时 4 条，超了丢最老的），banner 是"后一条盖前一条"（同时出现两条大标题
 * 本来就没意义）。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class UiNotice {

    /** toast 存活时长（毫秒）：看清楚的底线。 */
    private static final long TOAST_LIFE_MS = 2500;
    /** banner 存活时长：比"和牌推倒"（约 0.74 秒）+ 结算面板延迟（1.5 秒）稍长一点。 */
    private static final long BANNER_LIFE_MS = 2000;
    /** 淡入 / 淡出各占多久。 */
    private static final long FADE_IN_MS = 150;
    private static final long FADE_OUT_MS = 400;
    /** 同时最多显示几条 toast（再多就盖住右上角了）。 */
    private static final int MAX_TOASTS = 4;

    /** 一条提示。{@code bornMs} 是它出现时的墙钟。 */
    private record Entry(String text, long bornMs, long lifeMs) {

        float alpha(long now) {
            long age = now - bornMs;
            if (age < 0) {
                return 0f;
            }
            if (age < FADE_IN_MS) {
                return age / (float) FADE_IN_MS;
            }
            long left = lifeMs - age;
            if (left <= 0) {
                return 0f;
            }
            if (left < FADE_OUT_MS) {
                return left / (float) FADE_OUT_MS;
            }
            return 1f;
        }

        boolean expired(long now) {
            return now - bornMs >= lifeMs;
        }
    }

    private static final List<Entry> TOASTS = new ArrayList<>();
    private static Entry banner;

    private UiNotice() {
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    /**
     * 收一条提示（由 {@code ClientboundNotice} 在主线程调）。
     *
     * @param kindOrdinal {@link NoticeKind} 的序号；认不出的直接丢掉
     */
    public static void push(int kindOrdinal, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        NoticeKind[] all = NoticeKind.values();
        if (kindOrdinal < 0 || kindOrdinal >= all.length) {
            return;                          // 版本不一致：宁可不显示，也不要越界
        }
        switch (all[kindOrdinal]) {
            case TOAST -> {
                long now = nowMs();
                TOASTS.add(new Entry(text, now, TOAST_LIFE_MS));
                while (TOASTS.size() > MAX_TOASTS) {
                    TOASTS.remove(0);
                }
            }
            case BANNER -> banner = new Entry(text, nowMs(), BANNER_LIFE_MS);
            default -> {
                // CHAT / ACTION_BAR 走原版机制，不该发到这个包；收到就当没看见
            }
        }
    }

    /** 换世界 / 断线时清空（否则旧提示会跟着下一个世界弹出来）。 */
    public static void clear() {
        TOASTS.clear();
        banner = null;
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) {
            return;
        }
        long now = nowMs();
        TOASTS.removeIf(e -> e.expired(now));
        if (banner != null && banner.expired(now)) {
            banner = null;
        }
        if (TOASTS.isEmpty() && banner == null) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        int sw = event.getWindow().getGuiScaledWidth();

        drawToasts(g, font, sw, now);
        if (banner != null) {
            drawBanner(g, font, sw, now);
        }
    }

    // ------------------------------------------------------------------
    // 画
    // ------------------------------------------------------------------

    /** 右上角往下排；每条左边一条金线，右上角那种"轻提示"的观感。 */
    private static void drawToasts(GuiGraphics g, Font font, int sw, long now) {
        int right = sw - 6;
        int y = 6;
        for (Entry e : TOASTS) {
            float a = e.alpha(now);
            if (a <= 0f) {
                continue;
            }
            int w = font.width(e.text()) + 14;
            int h = 14;
            int x = right - w;
            int bg = withAlpha(0x10161C, a * 0.88f);
            int accent = withAlpha(0xC9A961, a);
            g.fill(x, y, x + w, y + h, bg);
            g.fill(x, y, x + 2, y + h, accent);
            g.drawString(font, e.text(), x + 7, y + 3, withAlpha(0xF3EAD3, a), false);
            y += h + 3;
        }
    }

    /** 中央偏上方的"大标题"：放大 1.4 倍，底下一层暗色衬底。 */
    private static void drawBanner(GuiGraphics g, Font font, int sw, long now) {
        float a = banner.alpha(now);
        if (a <= 0f) {
            return;
        }
        float scale = 1.4f;
        int textW = Math.round(font.width(banner.text()) * scale);
        int textH = Math.round(font.lineHeight * scale);
        int cx = sw / 2;
        int y = Math.max(24, g.guiHeight() / 6);

        int padX = 12;
        int padY = 5;
        int left = cx - textW / 2 - padX;
        int top = y - padY;
        int right = cx + textW / 2 + padX;
        int bottom = y + textH + padY;

        g.fill(left, top, right, bottom, withAlpha(0x10161C, a * 0.82f));
        g.fill(left, top, right, top + 1, withAlpha(0xC9A961, a));
        g.fill(left, bottom - 1, right, bottom, withAlpha(0xC9A961, a * 0.6f));

        g.pose().pushPose();
        g.pose().translate(cx, y, 0f);
        g.pose().scale(scale, scale, 1f);
        g.drawCenteredString(font, banner.text(), 0, 0, withAlpha(0xF3EAD3, a));
        g.pose().popPose();
    }

    /** ARGB，把 alpha 换成 {@code a}（0..1）。 */
    private static int withAlpha(int rgb, float a) {
        int alpha = Math.max(0, Math.min(255, Math.round(255f * a)));
        return (alpha << 24) | (rgb & 0x00FFFFFF);
    }
}
