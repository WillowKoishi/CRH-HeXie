package willow.train.hexie.mc.forge1201.consist;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;

/** Native MC 1.20.1 Forge Z2 consist entity registration. */
public final class ForgeConsistRegistries {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, HexieCore.MOD_ID);

    public static final RegistryObject<EntityType<CarriageRuntimeEntity>> CARRIAGE_ENTITY =
            ENTITIES.register("carriage_runtime", () -> EntityType.Builder.<CarriageRuntimeEntity>of(
                            CarriageRuntimeEntity::new, MobCategory.MISC)
                    .sized(3.2f, 3.8f)
                    .clientTrackingRange(16)
                    .updateInterval(1)
                    .noSummon()
                    .build("carriage_runtime"));

    private ForgeConsistRegistries() {}

    public static void register(IEventBus modBus) {
        ENTITIES.register(modBus);
    }
}
