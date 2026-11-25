package mahjong.mc.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.AbstractUniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;

import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.RegisterShadersEvent;

import java.io.IOException;

import mahjong.mc.MahjongMod;

/**
 * 方位火焰的着色器与渲染类型。
 *
 * <p>走 MC 自己的 core shader 系统：{@code assets/mahjong/shaders/core/mahjong_wind.*}。
 * 顶点格式用 {@link DefaultVertexFormat#POSITION_COLOR_TEX} —— <b>不带 lightmap</b>，
 * 因为火焰要自发光，不该被房间亮度压暗。</p>
 *
 * <p>混合是加法、只写颜色不写深度：火叠在字上会发亮，也不会互相遮挡出硬边。</p>
 *
 * <p>注意：{@code RenderStateShard} 里的那些现成 shard 常量在 1.20.1 是
 * {@code protected}，mod 用不了，所以这里自己构造等价的三件套。</p>
 */
public final class WindFlame {

    /** 加法混合。 */
    private static final RenderStateShard.TransparencyStateShard ADDITIVE =
            new RenderStateShard.TransparencyStateShard("mahjong_wind_additive",
                    () -> {
                        RenderSystem.enableBlend();
                        RenderSystem.blendFuncSeparate(
                                GlStateManager.SourceFactor.SRC_ALPHA,
                                GlStateManager.DestFactor.ONE,
                                GlStateManager.SourceFactor.ONE,
                                GlStateManager.DestFactor.ZERO);
                    },
                    () -> {
                        RenderSystem.disableBlend();
                        RenderSystem.defaultBlendFunc();
                    });

    /** 不写深度，只写颜色。 */
    private static final RenderStateShard.WriteMaskStateShard COLOR_ONLY =
            new RenderStateShard.WriteMaskStateShard(true, false);

    /** 双面可见（从背面也能看到火）。 */
    private static final RenderStateShard.CullStateShard NO_CULL =
            new RenderStateShard.CullStateShard(false);

    private static ShaderInstance shader;
    private static RenderType type;

    private WindFlame() {
    }

    /** 由 {@link ClientSetup} 在着色器加载阶段调用。 */
    public static void registerShaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(
                new ShaderInstance(event.getResourceProvider(),
                        new ResourceLocation(MahjongMod.MODID, "mahjong_wind"),
                        DefaultVertexFormat.POSITION_COLOR_TEX),
                instance -> shader = instance);
    }

    public static ShaderInstance shader() {
        return shader;
    }

    /** 火焰的渲染类型。着色器还没加载好时返回 null，调用方跳过即可。 */
    public static RenderType type() {
        if (shader == null) {
            return null;
        }
        if (type == null) {
            type = RenderType.create(
                    "mahjong_wind_flame",
                    DefaultVertexFormat.POSITION_COLOR_TEX,
                    Mode.QUADS,
                    256,
                    false,
                    true,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(WindFlame::shader))
                            .setTransparencyState(ADDITIVE)
                            .setWriteMaskState(COLOR_ONLY)
                            .setCullState(NO_CULL)
                            .createCompositeState(false));
        }
        return type;
    }

    /** 推进时间。每帧调一次，单位是秒。 */
    public static void tick(float seconds) {
        if (shader != null) {
            AbstractUniform uniform = shader.safeGetUniform("Time");
            if (uniform != null) {
                uniform.set(seconds);
            }
        }
    }
}
