package willow.train.hexie.compat.aeronautics.simulated;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import java.lang.reflect.Field;
import java.util.List;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;

/** Client-only workaround for the missing dimension lock list in Simulated 1.3.2. */
public final class HeXieSimulatedClientCompat {
    private HeXieSimulatedClientCompat() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(HeXieSimulatedClientCompat::onClientSetup);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        ModList.get().getModContainerById("simulated")
                .filter(container -> "1.3.2".equals(container.getModInfo().getVersion().toString()))
                .ifPresent(container -> event.enqueueWork(HeXieSimulatedClientCompat::initializeMissingLocks));
    }

    private static void initializeMissingLocks() {
        try {
            Class<?> clientClass = Class.forName("dev.simulated_team.simulated.SimulatedClient");
            Object handler = clientClass.getField("PHYSICS_STAFF_CLIENT_HANDLER").get(null);
            Field locksField = handler.getClass().getDeclaredField("locks");
            if (!locksField.trySetAccessible()) {
                HexieAeronauticsMod.LOGGER.warn("Simulated physics staff lock compatibility not applied: lock map inaccessible");
                return;
            }
            Object locks = locksField.get(handler);
            if (!(locks instanceof Object2ObjectMap<?, ?> lockMap)) {
                HexieAeronauticsMod.LOGGER.warn("Simulated physics staff lock compatibility not applied: unsupported lock map");
                return;
            }
            initializeDefault(lockMap);
        } catch (ReflectiveOperationException | SecurityException exception) {
            HexieAeronauticsMod.LOGGER.warn("Could not initialize Simulated physics staff lock compatibility", exception);
        }
    }

    private static <K, V> void initializeDefault(Object2ObjectMap<K, V> lockMap) {
        if (lockMap.defaultReturnValue() != null) return;
        @SuppressWarnings("unchecked")
        V noLocks = (V) List.of();
        lockMap.defaultReturnValue(noLocks);
        HexieAeronauticsMod.LOGGER.info("Initialized missing-dimension physics staff locks for Simulated 1.3.2");
    }
}
