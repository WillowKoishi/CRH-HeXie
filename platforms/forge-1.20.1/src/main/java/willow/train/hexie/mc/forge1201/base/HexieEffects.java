package willow.train.hexie.mc.forge1201.base;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;
import willow.train.hexie.station.facilities.StationFacilities;

/** Native MC 1.21.1 MobEffect registry matching original {@code EffectInit}. */
public final class HexieEffects {
    public static final DeferredRegister<MobEffect> MOB_EFFECTS =
            DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, HexieCore.MOD_ID);

    public static final RegistryObject<MobEffect> NOODLE_SMELL = MOB_EFFECTS.register(
            "noodle_smell",
            () -> new InstantNoodlesEffect(MobEffectCategory.BENEFICIAL, StationFacilities.NOODLE_SMELL_EFFECT_COLOR));

    private HexieEffects() {}

    public static void register(IEventBus modBus) {
        MOB_EFFECTS.register(modBus);
    }
}
