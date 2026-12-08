package willow.train.hexie.traincontrol.spi;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    public synchronized Collection<String> ids() {
        return Collections.unmodifiableCollection(new java.util.ArrayList<>(systems.keySet()));
    }
}
