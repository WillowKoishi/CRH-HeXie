package willow.train.hexie.mc.forge1201.base;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;

/** Native MC 1.21.1 sound event registry matching original {@code SoundsInit}. */
public final class HexieSounds {
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, HexieCore.MOD_ID);

    public static final RegistryObject<SoundEvent> CROSSING_RINGING =
            registerSoundEvent("crossing_ringing");

    public static final RegistryObject<SoundEvent> BEEP_TURNSTILE =
            registerSoundEvent("beep_turnstile");

    public static final RegistryObject<SoundEvent> CHUFF =
            registerSoundEvent("chuff");

    private HexieSounds() {}

    private static RegistryObject<SoundEvent> registerSoundEvent(String name) {
        return SOUND_EVENTS.register(name, () -> SoundEvent.createVariableRangeEvent(
                new ResourceLocation(HexieCore.MOD_ID, name)));
    }

    public static void register(IEventBus modBus) {
        SOUND_EVENTS.register(modBus);
    }
}
