package willow.train.hexie.mc.neoforge1211.consist;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;

/** Native MC 1.21.1 NeoForge Z2 consist entity registration. */
public final class NeoForgeConsistRegistries {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, HexieCore.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<CarriageRuntimeEntity>> CARRIAGE_ENTITY =
            ENTITIES.register("carriage_runtime", () -> EntityType.Builder.<CarriageRuntimeEntity>of(
                            CarriageRuntimeEntity::new, MobCategory.MISC)
                    .sized(1, 1)
                    .fireImmune()
                    .setTrackingRange(15)
                    .setUpdateInterval(20)
                    .setShouldReceiveVelocityUpdates(false)
                    .noSummon()
                    .build("carriage_runtime"));

    private NeoForgeConsistRegistries() {}

    public static void register(IEventBus modBus) {
        ENTITIES.register(modBus);
    }
}
