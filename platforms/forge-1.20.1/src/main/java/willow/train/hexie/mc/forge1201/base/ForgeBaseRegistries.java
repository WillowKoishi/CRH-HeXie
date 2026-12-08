package willow.train.hexie.mc.forge1201.base;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;

/** Native MC 1.20.1 Forge Z0 base entity registrations ({@link HexieSeatEntity}). */
public final class ForgeBaseRegistries {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, HexieCore.MOD_ID);

    public static final RegistryObject<EntityType<HexieSeatEntity>> SEAT_ENTITY =
            ENTITIES.register("seat", () -> EntityType.Builder.<HexieSeatEntity>of(HexieSeatEntity::new, MobCategory.MISC)
                    .sized(0.25f, 0.25f)
                    .clientTrackingRange(5)
                    .updateInterval(Integer.MAX_VALUE)
                    .noSummon()
                    .build("seat"));

    private ForgeBaseRegistries() {}

    public static void register(IEventBus modBus) {
        ENTITIES.register(modBus);
    }
}
