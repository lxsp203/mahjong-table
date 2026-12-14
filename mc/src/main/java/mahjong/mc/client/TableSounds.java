package mahjong.mc.client;

import mahjong.mc.block.TableBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import mahjong.mc.anim.SoundCue;

/** 牌桌专用音效。可用 -Dmahjong.sound=off 静音。 */
public final class TableSounds {

    /** 开/关；默认开。 */
    private static final boolean ENABLED =
            !"off".equalsIgnoreCase(System.getProperty("mahjong.sound", "on"));

    /** 多远以内才播（格）。坐下的人都在 4 格内。 */
    private static final double RANGE = 20.0;

    private TableSounds() {
    }

    /**
     * 在牌桌中心播一个 cue；{@code cue == null} / 太远 / 没进世界时什么都不做。
     *
     * <p>用 {@code playLocalSound} 而不是 {@code playSound}：这是纯客户端表现，
     * 不需要服务端再发一遍。</p>
     */
    public static void play(BlockPos master, SoundCue cue) {
        if (!ENABLED || cue == null || master == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        var size = TableBlock.sizeAt(mc.level, master);
        double x = master.getX() + size.half;
        double y = master.getY() + size.top + 0.10;
        double z = master.getZ() + size.half;
        if (mc.player.distanceToSqr(x, y, z) > RANGE * RANGE) {
            return;
        }

        SoundEvent sound = mahjong.mc.registry.ModSounds.get(cue);
        float volume = switch (cue) {
            case DRAW -> 0.38f;
            case DISCARD, DICE -> 0.54f;
            case PONG, KONG -> 0.65f;
            default -> 0.72f;
        };
        float pitch = cue == SoundCue.WIN || cue == SoundCue.DICE ? 1f
                : 0.97f + mc.level.random.nextFloat() * 0.06f;
        mc.level.playLocalSound(x, y, z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }
}
