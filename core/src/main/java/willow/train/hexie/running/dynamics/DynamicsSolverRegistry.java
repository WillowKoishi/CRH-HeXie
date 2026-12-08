package willow.train.hexie.running.dynamics;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Registry for pluggable {@link DynamicsSolver} implementations (API-5). */
public final class DynamicsSolverRegistry {
    private final Map<String, DynamicsSolver> solvers = new LinkedHashMap<>();
    private String activeId;

    public DynamicsSolverRegistry() {
        register(DefaultRailDynamicsSolver.INSTANCE);
        activeId = DefaultRailDynamicsSolver.ID;
    }

    public synchronized void register(DynamicsSolver solver) {
        Objects.requireNonNull(solver, "solver");
        if (solver.id() == null || solver.id().isBlank()) {
            throw new IllegalArgumentException("DynamicsSolver id must be non-blank");
        }
        solvers.put(solver.id(), solver);
    }

    public synchronized void selectActive(String id) {
        if (!solvers.containsKey(id)) throw new IllegalArgumentException("Unknown DynamicsSolver: " + id);
        activeId = id;
    }

    public synchronized DynamicsSolver active() {
        return solvers.get(activeId);
    }

    public synchronized Optional<DynamicsSolver> find(String id) {
        return Optional.ofNullable(solvers.get(id));
    }

    public synchronized Collection<String> ids() {
        return Collections.unmodifiableCollection(new java.util.ArrayList<>(solvers.keySet()));
    }
}
