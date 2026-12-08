package willow.train.hexie.mc.neoforge1211.base;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;

/** Native MC 1.21.1 NeoForge Z0 base entity registrations ({@link HexieSeatEntity}). */
public final class NeoForgeBaseRegistries {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, HexieCore.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<HexieSeatEntity>> SEAT_ENTITY =
            ENTITIES.register("yz_seat_entity", () -> EntityType.Builder.<HexieSeatEntity>of(HexieSeatEntity::new, MobCategory.MISC)
                    .sized(0.2F, 0.2F)
                    .build("yz_seat_entity"));

    private NeoForgeBaseRegistries() {}

    public static void register(IEventBus modBus) {
        ENTITIES.register(modBus);
    }
}
