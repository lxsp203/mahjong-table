package mahjong.mc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import mahjong.mc.anim.SoundCue;
import mahjong.mc.layout.TableGeom;

/**
 * C4 第一版：**用原版音效**给牌桌事件配音（摸 / 打 / 碰 / 杠 / 和 / 流局 / 骰子）。
 *
 * <p>为什么不先做自定义 ogg：这一版要的是"有没有声音、和动作对不对得上"，
 * 原版音效已经够做 A/B；等手感和资源定了再换自己的音源，映射层不用动。</p>
 *
 * <p>回退：{@code -Dmahjong.sound=off}。音量/音高都集中在 {@link #play} 里，
 * 以后调手感只改这一处。</p>
 */
public final class TableSounds {

    /** 开/关；默认开。 */
    private static final boolean ENABLED =
            !"off".equalsIgnoreCase(System.getProperty("mahjong.sound", "on"));

    /** 多远以内才播（格）。牌桌本身 5×5，坐下的人都在 4 格内。 */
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
        double x = master.getX() + 2.5;
        double y = master.getY() + TableGeom.TABLE_TOP_Y + 0.10;
        double z = master.getZ() + 2.5;
        if (mc.player.distanceToSqr(x, y, z) > RANGE * RANGE) {
            return;
        }

        SoundEvent sound;
        float volume;
        float pitch;
        switch (cue) {
            case DICE -> {
                sound = SoundEvents.WOOD_HIT;
                volume = 0.7f;
                pitch = 0.70f;
            }
            case DRAW -> {
                sound = SoundEvents.ITEM_PICKUP;
                volume = 0.40f;
                pitch = 0.90f;
            }
            case DISCARD -> {
                sound = SoundEvents.WOOD_PLACE;
                volume = 0.55f;
                pitch = 1.30f;
            }
            case PONG -> {
                sound = SoundEvents.NOTE_BLOCK_PLING.value();
                volume = 0.70f;
                pitch = 1.20f;
            }
            case KONG -> {
                sound = SoundEvents.NOTE_BLOCK_BASS.value();
                volume = 0.90f;
                pitch = 0.80f;
            }
            case WIN -> {
                sound = SoundEvents.NOTE_BLOCK_CHIME.value();
                volume = 1.00f;
                pitch = 1.00f;
            }
            case DRAW_GAME -> {
                sound = SoundEvents.NOTE_BLOCK_BASS.value();
                volume = 0.70f;
                pitch = 0.55f;
            }
            default -> {
                return;
            }
        }
        mc.level.playLocalSound(x, y, z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }
}
