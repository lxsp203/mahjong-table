package mahjong.mc.client;

import org.joml.Matrix3f;
import org.joml.Matrix4f;

import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;

/**
 * 用游戏字体画字，但颜色是<b>纵向渐变</b>的。
 *
 * <h2>为什么需要这一层</h2>
 * <p>{@link Font#drawInBatch} 只能给整串字<b>一个</b>颜色，做不出渐变。
 * 但字体最终是把每个字拆成若干四边形、带着顶点色写进 {@link VertexConsumer} 的。
 * 所以这里包一层 {@link MultiBufferSource}：</p>
 *
 * <ul>
 *   <li>顶点写进来时，记住它的局部 y；</li>
 *   <li>{@code color()} 被调用时，按这个 y 在两端颜色之间插值，覆盖原来的颜色。</li>
 * </ul>
 *
 * <p>结果是<b>不用任何贴图、也不用 shader</b>，就能给游戏字体刷上渐变。</p>
 */
final class GradientFont {

    private GradientFont() {
    }

    /**
     * 画一串渐变色的字。
     *
     * @param yTop        渐变起点（字体局部坐标里的上沿）
     * @param yBottom     渐变终点
     * @param topColor    ARGB，顶部颜色
     * @param bottomColor ARGB，底部颜色
     */
    static void draw(Font font, String text, float x, float y,
                     Matrix4f matrix, MultiBufferSource buffers,
                     float yTop, float yBottom,
                     int topColor, int bottomColor) {
        MultiBufferSource gradient = type ->
                new Consumer(buffers.getBuffer(type), yTop, yBottom, topColor, bottomColor);
        font.drawInBatch(text, x, y, 0xFFFFFFFF, false, matrix, gradient,
                Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
    }

    /** 把颜色按局部 y 换成渐变，其余全部原样转发。 */
    private static final class Consumer implements VertexConsumer {

        private final VertexConsumer out;
        private final float yTop;
        private final float yBottom;
        private final int top;
        private final int bottom;

        private float lastY;

        Consumer(VertexConsumer out, float yTop, float yBottom, int top, int bottom) {
            this.out = out;
            this.yTop = yTop;
            this.yBottom = yBottom;
            this.top = top;
            this.bottom = bottom;
        }

        // ---- 顶点：记住局部 y ----

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            lastY = (float) y;
            out.vertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer vertex(Matrix4f m, float x, float y, float z) {
            lastY = y;
            out.vertex(m, x, y, z);
            return this;
        }

        @Override
        public void vertex(float x, float y, float z, float r, float g, float b, float a,
                           float u, float v, int overlay, int light,
                           float nx, float ny, float nz) {
            int c = colorAt(y);
            out.vertex(x, y, z,
                    ((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f,
                    ((c >>> 24) & 0xFF) / 255f,
                    u, v, overlay, light, nx, ny, nz);
        }

        // ---- 颜色：换成渐变 ----

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            int c = colorAt(lastY);
            out.color((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF, (c >>> 24) & 0xFF);
            return this;
        }

        @Override
        public VertexConsumer color(float r, float g, float b, float a) {
            int c = colorAt(lastY);
            out.color(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f,
                    (c & 0xFF) / 255f, ((c >>> 24) & 0xFF) / 255f);
            return this;
        }

        /** t = 0 顶端，1 底端。 */
        private int colorAt(float y) {
            float span = yBottom - yTop;
            float t = span <= 0f ? 0f : (y - yTop) / span;
            t = t < 0f ? 0f : (t > 1f ? 1f : t);

            int ar = (top >> 16) & 0xFF;
            int ag = (top >> 8) & 0xFF;
            int ab = top & 0xFF;
            int aa = (top >>> 24) & 0xFF;
            int br = (bottom >> 16) & 0xFF;
            int bg = (bottom >> 8) & 0xFF;
            int bb = bottom & 0xFF;
            int ba = (bottom >>> 24) & 0xFF;

            int r = (int) (ar + (br - ar) * t);
            int g = (int) (ag + (bg - ag) * t);
            int b = (int) (ab + (bb - ab) * t);
            int a = (int) (aa + (ba - aa) * t);
            return (a << 24) | (r << 16) | (g << 8) | b;
        }

        // ---- 其余原样转发 ----

        @Override
        public VertexConsumer uv(float u, float v) {
            out.uv(u, v);
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            out.overlayCoords(u, v);
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            out.uv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            out.normal(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer normal(Matrix3f m, float x, float y, float z) {
            out.normal(m, x, y, z);
            return this;
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            out.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            out.unsetDefaultColor();
        }

        @Override
        public void endVertex() {
            out.endVertex();
        }
    }
}
