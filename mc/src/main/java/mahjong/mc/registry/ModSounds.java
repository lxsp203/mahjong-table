package mahjong.mc.registry;

import java.util.EnumMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import mahjong.mc.MahjongMod;
import mahjong.mc.anim.SoundCue;

public final class ModSounds {
    public static final DeferredRegister<SoundEvent> EVENTS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, MahjongMod.MODID);
    private static final EnumMap<SoundCue, RegistryObject<SoundEvent>> SOUNDS = new EnumMap<>(SoundCue.class);
    static {
        for (SoundCue cue : SoundCue.values()) {
            String name = "table." + cue.name().toLowerCase(java.util.Locale.ROOT);
            SOUNDS.put(cue, EVENTS.register(name, () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(MahjongMod.MODID, name))));
        }
    }
    private ModSounds() {}
    public static SoundEvent get(SoundCue cue) { return SOUNDS.get(cue).get(); }
}
