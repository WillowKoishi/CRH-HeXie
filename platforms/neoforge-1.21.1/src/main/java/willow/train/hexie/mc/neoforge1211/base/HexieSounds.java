package willow.train.hexie.mc.neoforge1211.base;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;

/** Native MC 1.21.1 sound event registry matching original {@code SoundsInit}. */
public final class HexieSounds {
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(Registries.SOUND_EVENT, HexieCore.MOD_ID);

    public static final DeferredHolder<SoundEvent, SoundEvent> CROSSING_RINGING =
            registerSoundEvent("crossing_ringing");

    public static final DeferredHolder<SoundEvent, SoundEvent> BEEP_TURNSTILE =
            registerSoundEvent("beep_turnstile");

    public static final DeferredHolder<SoundEvent, SoundEvent> CHUFF =
            registerSoundEvent("chuff");

    private HexieSounds() {}

    private static DeferredHolder<SoundEvent, SoundEvent> registerSoundEvent(String name) {
        return SOUND_EVENTS.register(name, () -> SoundEvent.createVariableRangeEvent(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, name)));
    }

    public static void register(IEventBus modBus) {
        SOUND_EVENTS.register(modBus);
    }
}
