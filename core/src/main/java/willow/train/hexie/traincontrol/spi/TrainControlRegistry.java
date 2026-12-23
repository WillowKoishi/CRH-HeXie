package willow.train.hexie.traincontrol.spi;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2TrainControlSystem;

/** Registry for pluggable {@link TrainControlSystem} implementations (API-5). */
public final class TrainControlRegistry {
    private final Map<String, TrainControlSystem> systems = new LinkedHashMap<>();
    private String defaultSystemId;

    public TrainControlRegistry() {
        register(Ctcs2TrainControlSystem.INSTANCE);
        defaultSystemId = Ctcs2TrainControlSystem.ID;
    }

    public synchronized void register(TrainControlSystem system) {
        Objects.requireNonNull(system, "system");
        if (system.id() == null || system.id().isBlank()) {
            throw new IllegalArgumentException("TrainControlSystem id must be non-blank");
        }
        systems.put(system.id(), system);
    }

    public synchronized void setDefault(String id) {
        if (!systems.containsKey(id)) throw new IllegalArgumentException("Unknown TrainControlSystem: " + id);
        defaultSystemId = id;
    }

    public synchronized TrainControlSystem defaultSystem() {
        return systems.get(defaultSystemId);
    }

    public synchronized Optional<TrainControlSystem> find(String id) {
        return Optional.ofNullable(systems.get(id));
    }

    /** Equipment follows the driving desk, independently of the schedule owner's priority.
     * An uninstrumented desk uses the first equipped car in consist order. */
    public synchronized TrainControlSystem equipped(Iterable<UUID> cars, UUID deskCar,
                                                    Function<UUID, String> equipment) {
        String id = deskCar == null ? null : equipment.apply(deskCar);
        if (id == null) {
            for (UUID car : cars) {
                id = equipment.apply(car);
                if (id != null) break;
            }
        }
        return id == null ? defaultSystem() : systems.getOrDefault(id, defaultSystem());
    }

    public synchronized Collection<String> ids() {
        return Collections.unmodifiableCollection(new java.util.ArrayList<>(systems.keySet()));
    }
}
