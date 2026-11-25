package mahjong.mc.client;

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
 * 方位字的自定义着色器与渲染类型。
 *
 * <p>走 MC 自己的 core shader 系统：{@code assets/mahjong/shaders/core/mahjong_wind.*}。
 * 顶点格式是 {@link DefaultVertexFormat#POSITION_COLOR_TEX} —— <b>不带 lightmap</b>，
 * 因为字和火都要自发光，不该被房间亮度压暗。</p>
 *
 * <p>混色用普通 alpha 混合（字是实的），火焰的亮度由片元着色器叠加。</p>
 *
 * <p>注意：{@code RenderStateShard} 里的现成 shard 常量在 1.20.1 是 {@code protected}，
 * mod 用不了，所以这里自己构造。</p>
 */
public final class WindFlame {

    /** 普通 alpha 混合：字要看得清，不能只靠加法堆亮度。 */
    private static final RenderStateShard.TransparencyStateShard BLEND =
            new RenderStateShard.TransparencyStateShard("mahjong_wind_blend",
                    () -> {
                        RenderSystem.enableBlend();
                        RenderSystem.defaultBlendFunc();
                    },
                    () -> RenderSystem.disableBlend());

    /** 只写颜色，不写深度：字和火是同一个面，不参与深度排序。 */
    private static final RenderStateShard.WriteMaskStateShard COLOR_ONLY =
            new RenderStateShard.WriteMaskStateShard(true, false);

    /** 双面可见。 */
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

    /** 字的渲染类型。着色器还没加载好时返回 null，调用方跳过。 */
    public static RenderType type() {
        if (shader == null) {
            return null;
        }
        if (type == null) {
            type = RenderType.create(
                    "mahjong_wind_glyph",
                    DefaultVertexFormat.POSITION_COLOR_TEX,
                    Mode.QUADS,
                    256,
                    false,
                    true,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(WindFlame::shader))
                            .setTextureState(new RenderStateShard.TextureStateShard(
                                    TableRenderer.windTexture(), false, false))
                            .setTransparencyState(BLEND)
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
