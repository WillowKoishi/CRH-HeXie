package willow.train.hexie.running.coupler;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;

/** Pure-Java coupler type and adapter registry (API-5). */
public final class CouplerRegistry {
    private final Map<BlockId, CouplerType> types = new LinkedHashMap<>();
    private final Map<String, CouplerAdapter> adapters = new LinkedHashMap<>();

    public synchronized void registerType(CouplerType type) {
        Objects.requireNonNull(type, "type");
        if (types.putIfAbsent(type.id(), type) != null) {
            throw new IllegalArgumentException("Duplicate coupler type: " + type.id());
        }
        if (type.directOnly()) {
            CouplingRules.directOnly(type.model());
        }
    }

    public synchronized void registerAdapter(CouplerAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter");
        if (adapters.putIfAbsent(adapter.itemId(), adapter) != null) {
            throw new IllegalArgumentException("Duplicate coupler adapter: " + adapter.itemId());
        }
    }

    /** Convenience registration helper so content packs do not need direct {@code consist} imports. */
    public synchronized void registerStandardCoupler(BlockId id, String model, boolean rigid,
                                                     Point3 start, Point3 complete,
                                                     double maxExtension, boolean directOnly) {
        registerStandardCoupler(id, model, rigid, 0.0, 0.0, start, complete, maxExtension, directOnly);
    }

    /** Exact-axis registration helper preserving authored JSON/Ref {@code model_axis} coordinates. */
    public synchronized void registerStandardCoupler(BlockId id, String model, boolean rigid,
                                                     double axisX, double axisZ,
                                                     Point3 start, Point3 complete,
                                                     double maxExtension, boolean directOnly) {
        registerType(new CouplerType(
                id, model, rigid ? CouplingKind.RIGID : CouplingKind.ARTICULATED,
                new CouplingEndpoint.Axis(axisX, axisZ), start, complete, maxExtension, directOnly));
    }

    /** Convenience adapter registration helper for content packs. */
    public synchronized void registerStandardAdapter(String itemId, String firstModel,
                                                     String secondModel, double thickness) {
        registerAdapter(new CouplerAdapter(itemId, firstModel, secondModel, thickness));
    }

    /** Exact-offset adapter registration preserving authored vertical/lateral contact offset. */
    public synchronized void registerStandardAdapter(String itemId, String firstModel,
                                                     String secondModel, double thickness, Point3 offset) {
        registerAdapter(new CouplerAdapter(itemId, firstModel, secondModel, thickness, offset));
    }

    public synchronized Optional<CouplerType> findType(BlockId id) {
        return Optional.ofNullable(types.get(id));
    }

    public synchronized Optional<CouplerAdapter> findAdapter(String itemId) {
        return Optional.ofNullable(adapters.get(itemId));
    }

    public synchronized Collection<CouplerType> allTypes() {
        return Collections.unmodifiableCollection(new java.util.ArrayList<>(types.values()));
    }
}
