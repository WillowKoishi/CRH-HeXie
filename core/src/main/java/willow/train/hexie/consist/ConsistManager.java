package willow.train.hexie.consist;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistCapabilities;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.ConsistReadings;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.consist.sync.SyncServerTracker;
import willow.train.hexie.consist.sync.VehicleSyncTypes.TrainRecord;

/**
 * Authoritative Z2 lifecycle owner for all carriages, carriage local {@link CarriageBlockSpace}s,
 * train consists, {@link DerailState}, and {@link SyncServerTracker} composition publishing.
 *
 * <h3>Locked V3 Single-Source-of-Truth Invariants</h3>
 * <ul>
 *   <li>External railway compatibility layers are strictly forbidden from creating, destroying,
 *       relocating, or auto-recovering carriages managed here. Manual removal and derailment
 *       recovery occur exclusively through Harmony Floppy (single carriage) or Harmony Magneto-Optical Disc
 *       (whole consist).</li>
 *   <li>{@link #definitions} ALWAYS stores canonical <b>un-flipped, unshifted</b>
 *       {@link CarriageDefinition}s matching {@link CarriageBlockSpace} local coordinates;
 *       per-carriage 180-degree orientation lives strictly in {@link ConsistTopology#reversed()}
 *       and {@link #rearrangeConsist} never mutates canonical definitions.</li>
 *   <li>Floor height lives strictly in {@link CarriageDefinition#floorHeight()} ({@code 10..30},
 *       {@code DEFAULT=20}, {@code ORIGINAL=24 -> 0.4074}) and typed {@link BogeyCellData} /
 *       {@link HeadCellData.Crh2Head} payloads with zero cumulative vertical drift and zero SNBT.</li>
 *   <li>Consist splits (both {@link #splitConsistAfter} and interior carriage removal via
 *       {@link #removeCarriageSplitting}) fire {@link LifecycleListener#onConsistSplit} atomically
 *       without premature {@code onConsistChanged}, preserve {@code dimensionId}, and partition
 *       {@link DerailState} cleanly via {@link DerailState#subsetForCarriages}.</li>
 * </ul>
 */
public final class ConsistManager {
    /** Exact stopped-speed threshold verbatim from {@code VehicleRuntimeConsistOps.MAX_STOPPED_SPEED_MPS}. */
    public static final double MAX_STOPPED_SPEED_MPS = 0.05;

    public interface LifecycleListener {
        default void onConsistCreated(ConsistTopology topology) {}
        default void onConsistChanged(ConsistTopology topology) {}
        default void onTrainNameChanged(UUID trainId, String trainName) {}
        /** Release shared simulation state while the original consist still owns all its carriages. */
        default void beforeCarriagesDetached(UUID trainId) {}
        default void onConsistSplit(UUID originalTrainId, ConsistTopology head, ConsistTopology tail) {}
        default void onConsistRemoved(UUID trainId) {}
    }

    /** Alias for {@link LifecycleListener} matching Z2-C03 architectural specification naming. */
    public interface ConsistListener extends LifecycleListener {}

    public record RecoveredCarriage(CarriageDefinition definition, CarriageBlockSpace blockSpace) {
        public RecoveredCarriage {
            Objects.requireNonNull(definition, "definition");
            Objects.requireNonNull(blockSpace, "blockSpace");
        }
    }

    public record RecoveredConsist(UUID trainId, String dimensionId, List<RecoveredCarriage> carriages,
                                   List<Boolean> reversed, List<CouplingConnection> connections) {
        public RecoveredConsist(UUID trainId, List<RecoveredCarriage> carriages,
                                List<Boolean> reversed, List<CouplingConnection> connections) {
            this(trainId, ConsistTopology.DEFAULT_DIMENSION_ID, carriages, reversed, connections);
        }

        public RecoveredConsist {
            Objects.requireNonNull(trainId, "trainId");
            dimensionId = normalizeDimensionId(dimensionId);
            carriages = List.copyOf(carriages);
            reversed = List.copyOf(reversed);
            connections = List.copyOf(connections);
        }
    }

    /** Sealed outcome of single-carriage removal via {@link #removeCarriageSplitting(UUID)}. */
    public sealed interface RemovalOutcome permits
            RemovalOutcome.ConsistDissolved,
            RemovalOutcome.ConsistShrunk,
            RemovalOutcome.ConsistSplit {

        RecoveredCarriage removed();

        /** The removed carriage was the sole member; its consist has been dissolved. */
        record ConsistDissolved(UUID dissolvedTrainId, RecoveredCarriage removed) implements RemovalOutcome {
            public ConsistDissolved {
                Objects.requireNonNull(dissolvedTrainId, "dissolvedTrainId");
                Objects.requireNonNull(removed, "removed");
            }
        }

        /** The removed carriage sat at the front or rear end; the remaining consist shrunk in place. */
        record ConsistShrunk(ConsistTopology remaining, RecoveredCarriage removed) implements RemovalOutcome {
            public ConsistShrunk {
                Objects.requireNonNull(remaining, "remaining");
                Objects.requireNonNull(removed, "removed");
            }
        }

        /**
         * The removed carriage sat in the interior ({@code 0 < idx < n - 1}); the consist split
         * atomically into {@code head} (retaining {@code originalTrainId}) and {@code tail} (new UUID).
         */
        record ConsistSplit(UUID originalTrainId, ConsistTopology head, ConsistTopology tail,
                            RecoveredCarriage removed) implements RemovalOutcome {
            public ConsistSplit {
                Objects.requireNonNull(originalTrainId, "originalTrainId");
                Objects.requireNonNull(head, "head");
                Objects.requireNonNull(tail, "tail");
                Objects.requireNonNull(removed, "removed");
            }
        }
    }

    private static final class Entry {
        final UUID trainId;
        final String dimensionId;
        final List<UUID> orderedCarriages;
        final List<Boolean> reversed;
        final List<CouplingConnection> connections;
        final VehicleKind kind;
        String trainName = "";
        DerailState derailState;
        double speedMps;
        double brakingMultiplier;
        long revision;
        ConsistTopology cachedSnapshot;
        boolean snapshotDirty;

        Entry(UUID trainId, String dimensionId, List<UUID> orderedCarriages, List<Boolean> reversed,
              List<CouplingConnection> connections, VehicleKind kind) {
            this.trainId = trainId;
            this.dimensionId = dimensionId;
            this.orderedCarriages = new ArrayList<>(orderedCarriages);
            this.reversed = new ArrayList<>(reversed);
            this.connections = new ArrayList<>(connections);
            this.kind = kind;
            this.derailState = DerailState.ON_TRACK;
            this.speedMps = 0.0;
            this.brakingMultiplier = 1.0;
            this.revision = 1L;
        }
    }

    private record EndpointPair(CouplingEndpoint highHook, CouplingEndpoint lowHook) {}

    private final Map<UUID, CarriageDefinition> definitions = new LinkedHashMap<>();
    private final Map<UUID, CarriageBlockSpace> spaces = new LinkedHashMap<>();
    private final Map<UUID, TrainCommand> commandedByCarriage = new LinkedHashMap<>();
    private final Map<UUID, Entry> consists = new LinkedHashMap<>();
    private final Map<UUID, UUID> carriageToTrain = new HashMap<>();
    private final List<LifecycleListener> listeners = new ArrayList<>();
    private final List<SyncMessage.Composition> pendingCompositions = new ArrayList<>();
    private final SyncServerTracker syncTracker;

    public ConsistManager() {
        this.syncTracker = new SyncServerTracker(spaces::get);
    }

    public SyncServerTracker syncTracker() { return syncTracker; }

    /**
     * Drains incremental composition updates (including train removals from Floppy/Magneto-Optical Disc pickup
     * and consist coupling/splitting) accumulated since the previous server broadcast.
     */
    public List<SyncMessage.Composition> drainPendingCompositions() {
        if (pendingCompositions.isEmpty()) return List.of();
        List<SyncMessage.Composition> out = List.copyOf(pendingCompositions);
        pendingCompositions.clear();
        return out;
    }

    public void addLifecycleListener(LifecycleListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeLifecycleListener(LifecycleListener listener) {
        listeners.remove(listener);
    }

    public void addConsistListener(LifecycleListener listener) {
        addLifecycleListener(listener);
    }

    public void removeConsistListener(LifecycleListener listener) {
        removeLifecycleListener(listener);
    }

    /** Registers a newly deployed single carriage or multi-carriage consist in the default overworld dimension. */
    public ConsistTopology createConsist(UUID trainId, List<CarriageDefinition> carriages,
                                         List<Boolean> reversed, List<CouplingConnection> connections,
                                         Map<UUID, Map<Cell, BlockStateData>> carriageCells,
                                         VehicleKind kind) {
        return createConsist(trainId, ConsistTopology.DEFAULT_DIMENSION_ID,
                carriages, reversed, connections, carriageCells, kind);
    }

    /** Registers a newly deployed single carriage or multi-carriage consist in {@code dimensionId}. */
    public ConsistTopology createConsist(UUID trainId, String dimensionId,
                                         List<CarriageDefinition> carriages,
                                         List<Boolean> reversed, List<CouplingConnection> connections,
                                         Map<UUID, Map<Cell, BlockStateData>> carriageCells,
                                         VehicleKind kind) {
        Objects.requireNonNull(carriages, "carriages");
        List<UUID> ids = new ArrayList<>(carriages.size());
        Map<UUID, CarriageDefinition> defsMap = new LinkedHashMap<>(carriages.size() * 2);
        Map<UUID, CarriageBlockSpace> spacesMap = new LinkedHashMap<>(carriages.size() * 2);
        for (CarriageDefinition def : carriages) {
            Objects.requireNonNull(def, "carriage");
            UUID cid = def.id();
            if (defsMap.put(cid, def) != null) {
                throw new IllegalArgumentException("Duplicate carriageId in consist: " + cid);
            }
            ids.add(cid);
            Map<Cell, BlockStateData> cells = carriageCells == null
                    ? Map.of() : carriageCells.getOrDefault(cid, Map.of());
            spacesMap.put(cid, new CarriageBlockSpace(cid, 1L, cells));
        }
        return createConsist(trainId, dimensionId, ids, reversed, defsMap, spacesMap, connections, kind);
    }

    /**
     * Authoritative dimension-aware consist creation accepting pre-built canonical
     * {@link CarriageDefinition}s and {@link CarriageBlockSpace}s.
     */
    public ConsistTopology createConsist(UUID trainId, String dimensionId,
                                         List<UUID> orderedCarriages,
                                         List<Boolean> reversed,
                                         Map<UUID, CarriageDefinition> carriageDefinitions,
                                         Map<UUID, CarriageBlockSpace> carriageSpaces,
                                         List<CouplingConnection> connections,
                                         VehicleKind kind) {
        return createConsist(trainId, dimensionId, orderedCarriages, reversed, carriageDefinitions,
                carriageSpaces, connections, kind, "");
    }

    public ConsistTopology createConsist(UUID trainId, String dimensionId,
                                         List<UUID> orderedCarriages,
                                         List<Boolean> reversed,
                                         Map<UUID, CarriageDefinition> carriageDefinitions,
                                         Map<UUID, CarriageBlockSpace> carriageSpaces,
                                         List<CouplingConnection> connections,
                                         VehicleKind kind, String trainName) {
        return register(prepareConsist(trainId, dimensionId, orderedCarriages, reversed, carriageDefinitions,
                carriageSpaces, connections, kind, trainName));
    }

    // World restore prepares every train before publishing the first composition or lifecycle event.
    record Registration(ConsistTopology initial, List<CarriageBlockSpace> spaces) {}

    static Registration prepareConsist(UUID trainId, String dimensionId, List<UUID> orderedCarriages,
                                        List<Boolean> reversed, Map<UUID, CarriageDefinition> carriageDefinitions,
                                        Map<UUID, CarriageBlockSpace> carriageSpaces, List<CouplingConnection> connections,
                                        VehicleKind kind, String trainName) {
        Objects.requireNonNull(trainId, "trainId");
        String normDim = normalizeDimensionId(dimensionId);
        Objects.requireNonNull(orderedCarriages, "orderedCarriages");
        Objects.requireNonNull(reversed, "reversed");
        Objects.requireNonNull(carriageDefinitions, "carriageDefinitions");
        Objects.requireNonNull(connections, "connections");
        Objects.requireNonNull(kind, "kind");
        if (orderedCarriages.isEmpty() || orderedCarriages.size() != reversed.size()) {
            throw new IllegalArgumentException("Consist requires non-empty aligned carriages and reversals");
        }

        Map<UUID, CarriageDefinition> resolved = new LinkedHashMap<>(orderedCarriages.size() * 2);
        Set<UUID> seenBogeys = new HashSet<>();
        Set<UUID> seenEndpoints = new HashSet<>();
        List<CarriageBlockSpace> resolvedSpaces = new ArrayList<>(orderedCarriages.size());

        for (UUID cid : orderedCarriages) {
            Objects.requireNonNull(cid, "carriageId");
            CarriageDefinition def = carriageDefinitions.get(cid);
            if (def == null || !cid.equals(def.id())) {
                throw new IllegalArgumentException("Missing or mismatched CarriageDefinition for " + cid);
            }
            if (resolved.put(cid, def) != null) {
                throw new IllegalArgumentException("Duplicate carriageId in consist: " + cid);
            }
            for (BogeyDefinition b : def.baseBogeys()) {
                if (!seenBogeys.add(b.id())) {
                    throw new IllegalArgumentException("Duplicate bogey UUID in consist: " + b.id());
                }
            }
            for (CouplingEndpoint ep : def.baseCouplings()) {
                if (!seenEndpoints.add(ep.id())) {
                    throw new IllegalArgumentException("Duplicate endpoint UUID in consist: " + ep.id());
                }
            }
            CarriageBlockSpace space = carriageSpaces == null ? null : carriageSpaces.get(cid);
            if (space == null) {
                space = new CarriageBlockSpace(cid, 1L, Map.of());
            } else if (!cid.equals(space.spaceId())) {
                throw new IllegalArgumentException("CarriageBlockSpace UUID mismatch for " + cid + " vs " + space.spaceId());
            }
            resolvedSpaces.add(space);
        }
        // Aggregate overflow is possible even when every individual bogey is valid.
        ConsistCapabilities caps = ConsistCapabilities.fromCarriages(resolved.values(), 1.0);
        ConsistReadings readings = new ConsistReadings(0, caps.massKg(), caps.maximumBrakeForceN(), 0, 0, 1, caps);
        ConsistTopology initial = new ConsistTopology(trainId, normDim, orderedCarriages, reversed, resolved,
                connections, DerailState.ON_TRACK, 0, caps, readings, 1L, kind, trainName);
        return new Registration(initial, List.copyOf(resolvedSpaces));
    }

    void requireAvailable(Registration registration) {
        ConsistTopology train = registration.initial();
        if (consists.containsKey(train.trainId())) {
            throw new IllegalArgumentException("Duplicate trainId: " + train.trainId());
        }
        for (UUID id : train.orderedCarriages()) {
            if (definitions.containsKey(id)) throw new IllegalArgumentException("Duplicate carriageId: " + id);
        }
    }

    ConsistTopology register(Registration registration) {
        requireAvailable(registration);
        ConsistTopology topology = registration.initial();
        for (CarriageBlockSpace space : registration.spaces()) {
            UUID cid = space.spaceId();
            CarriageDefinition def = topology.definition(cid);
            syncAttachedBogeyHeights(space, def.floorHeight());
            definitions.put(cid, def);
            spaces.put(cid, space);
            commandedByCarriage.put(cid, TrainCommand.NEUTRAL);
            carriageToTrain.put(cid, topology.trainId());
        }
        Entry entry = new Entry(topology.trainId(), topology.dimensionId(), topology.orderedCarriages(),
                topology.reversed(), topology.connections(), topology.kind());
        entry.trainName = topology.trainName();
        entry.cachedSnapshot = topology;
        consists.put(entry.trainId, entry);
        publishComposition(List.of(toTrainRecord(entry)), List.of());
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistCreated(topology);
        }
        return topology;
    }

    public Optional<ConsistTopology> consist(UUID trainId) {
        Entry entry = trainId == null ? null : consists.get(trainId);
        return entry == null ? Optional.empty() : Optional.of(snapshot(entry));
    }

    /** Renames do not change the physical topology or require rebuilding a running consist. */
    public boolean renameTrain(UUID trainId, String trainName) {
        Entry entry = consists.get(trainId);
        if (entry == null) return false;
        String normalized = TrainName.normalize(trainName);
        if (entry.trainName.equals(normalized)) return false;
        entry.trainName = normalized;
        entry.snapshotDirty = true;
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onTrainNameChanged(trainId, normalized);
        }
        return true;
    }

    public Optional<ConsistTopology> consistOfCarriage(UUID carriageId) {
        UUID trainId = carriageId == null ? null : carriageToTrain.get(carriageId);
        return trainId == null ? Optional.empty() : consist(trainId);
    }

    public boolean hasConsists() {
        return !consists.isEmpty();
    }

    public Collection<ConsistTopology> allConsists() {
        if (consists.isEmpty()) return List.of();
        List<ConsistTopology> list = new ArrayList<>(consists.size());
        for (Entry e : consists.values()) list.add(snapshot(e));
        return Collections.unmodifiableList(list);
    }

    public Collection<ConsistTopology> consistsInDimension(String dimensionId) {
        if (dimensionId == null || dimensionId.isBlank()) {
            return List.of();
        }
        String normDim = dimensionId.trim();
        List<ConsistTopology> list = new ArrayList<>();
        for (Entry e : consists.values()) {
            if (e.dimensionId.equals(normDim)) {
                list.add(snapshot(e));
            }
        }
        return Collections.unmodifiableList(list);
    }

    public Optional<CarriageBlockSpace> blockSpace(UUID carriageId) {
        return carriageId == null ? Optional.empty() : Optional.ofNullable(spaces.get(carriageId));
    }

    public Optional<CarriageDefinition> definition(UUID carriageId) {
        return carriageId == null ? Optional.empty() : Optional.ofNullable(definitions.get(carriageId));
    }

    /**
     * Resolves whether {@code endpointId} on {@code carriageId} sits on the outer {@link ConsistEnd#FRONT}
     * or {@link ConsistEnd#REAR} of {@code trainId} (accounting for per-carriage reversal).
     */
    public Optional<ConsistEnd> resolveCouplingEnd(UUID trainId, UUID carriageId, UUID endpointId) {
        if (trainId == null || carriageId == null || endpointId == null) return Optional.empty();
        Entry entry = consists.get(trainId);
        if (entry == null) return Optional.empty();
        int idx = entry.orderedCarriages.indexOf(carriageId);
        if (idx < 0) return Optional.empty();
        CarriageDefinition def = definitions.get(carriageId);
        if (def == null) return Optional.empty();
        CouplingEndpoint ep = findEndpoint(def, endpointId);
        if (ep == null) return Optional.empty();
        boolean rev = Boolean.TRUE.equals(entry.reversed.get(idx));
        CouplingFacing effectiveFacing = rev ? ep.facing().opposite() : ep.facing();
        if (effectiveFacing == CouplingFacing.NORTH && idx == 0) {
            return Optional.of(ConsistEnd.FRONT);
        }
        if (effectiveFacing == CouplingFacing.SOUTH && idx == entry.orderedCarriages.size() - 1) {
            return Optional.of(ConsistEnd.REAR);
        }
        return Optional.empty();
    }

    /** Finds the active {@link CouplingConnection} referencing {@code endpointId} within {@code trainId}, if any. */
    public Optional<CouplingConnection> findConnection(UUID trainId, UUID endpointId) {
        if (trainId == null || endpointId == null) return Optional.empty();
        Entry entry = consists.get(trainId);
        if (entry == null) return Optional.empty();
        for (CouplingConnection c : entry.connections) {
            if (c.first().equals(endpointId) || c.second().equals(endpointId)) {
                return Optional.of(c);
            }
        }
        return Optional.empty();
    }

    public boolean isEndpointConnected(UUID trainId, UUID endpointId) {
        return findConnection(trainId, endpointId).isPresent();
    }

    public void setCommand(UUID trainId, TrainCommand command) {
        Objects.requireNonNull(command, "command");
        Entry entry = requireEntry(trainId);
        boolean changed = false;
        for (UUID carId : entry.orderedCarriages) {
            TrainCommand prev = commandedByCarriage.put(carId, command);
            if (!command.equals(prev)) {
                changed = true;
            }
        }
        if (changed) {
            entry.snapshotDirty = true;
        }
    }

    public TrainCommand commandForCarriage(UUID carriageId) {
        return commandedByCarriage.getOrDefault(carriageId, TrainCommand.NEUTRAL);
    }

    public ConsistTopology updateMotionState(UUID trainId, double speedMps, double brakingMultiplier,
                                             DerailState derailState) {
        Objects.requireNonNull(derailState, "derailState");
        if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite speed");
        if (!Double.isFinite(brakingMultiplier) || brakingMultiplier <= 0) {
            throw new IllegalArgumentException("Invalid brakingMultiplier");
        }
        Entry entry = requireEntry(trainId);
        // Hard V3 invariant: a DERAILED consist cannot silently transition back to ON_TRACK or AT_TRACK_END.
        if (entry.derailState.isDerailed() && !derailState.isDerailed()) {
            throw new IllegalStateException(
                    "Derailed consist " + trainId + " cannot auto-recover; pick up with Harmony Floppy or Magneto-Optical Disc");
        }
        boolean stateChanged = !entry.derailState.equals(derailState);
        boolean scalarChanged = Double.compare(entry.speedMps, speedMps) != 0
                || Double.compare(entry.brakingMultiplier, brakingMultiplier) != 0;
        if (!stateChanged && !scalarChanged) return snapshot(entry);
        entry.speedMps = speedMps;
        entry.brakingMultiplier = brakingMultiplier;
        entry.derailState = derailState;
        if (stateChanged) {
            entry.revision++;
        }
        entry.snapshotDirty = true;
        ConsistTopology topology = snapshot(entry);
        if (stateChanged) {
            for (LifecycleListener listener : List.copyOf(listeners)) {
                listener.onConsistChanged(topology);
            }
        }
        return topology;
    }

    private static boolean syncAttachedBogeyHeights(CarriageBlockSpace space, int floorHeight) {
        boolean changed = false;
        for (var entry : space.anchoredAttachments()) {
            if (entry.attachment().payload() instanceof BogeyAttachmentPayload bp
                    && bp.bogey().floorHeight() != floorHeight) {
                space.putAttachment(entry.anchorCell(),
                        AttachmentData.bogey(bp.withBogey(bp.bogey().withFloorHeight(floorHeight))));
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Atomically updates a single carriage's canonical floor height ({@code 10..30}, {@code DEFAULT=20},
     * {@code ORIGINAL=24 -> 0.4074}) on BOTH its canonical unshifted {@link CarriageDefinition} via
     * {@link CarriageDefinition#withFloorHeight(int)} AND every typed {@link BogeyCellData} / enabled
     * {@link HeadCellData.Crh2Head} cell and floor-mounted {@link BogeyAttachmentPayload}.
     */
    public ConsistTopology setCarriageFloorHeight(UUID trainId, UUID carriageId, int floorHeight) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(carriageId, "carriageId");
        if (!CarriageDefinition.validFloorHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between "
                    + CarriageDefinition.MIN_FLOOR_HEIGHT + " and " + CarriageDefinition.MAX_FLOOR_HEIGHT
                    + ": " + floorHeight);
        }
        Entry entry = requireEntry(trainId);
        if (!trainId.equals(carriageToTrain.get(carriageId))) {
            throw new IllegalArgumentException("Carriage " + carriageId + " does not belong to consist " + trainId);
        }
        CarriageDefinition currentDef = definitions.get(carriageId);
        CarriageBlockSpace space = spaces.get(carriageId);
        if (currentDef == null || space == null) {
            throw new IllegalStateException("Missing carriage state for " + carriageId);
        }

        CarriageDefinition updatedDef = currentDef.withFloorHeight(floorHeight);
        boolean defChanged = !updatedDef.equals(currentDef);
        if (defChanged) {
            definitions.put(carriageId, updatedDef);
        }

        boolean anyCellChanged = false;
        List<Map.Entry<Cell, BlockStateData>> cellSnapshot = new ArrayList<>(space.cells().entrySet());
        for (Map.Entry<Cell, BlockStateData> cellEntry : cellSnapshot) {
            BlockStateData state = cellEntry.getValue();
            CellPayload payload = state.payload().orElse(null);
            if (payload instanceof BogeyCellData bogey) {
                if (bogey.floorHeight() != floorHeight) {
                    anyCellChanged |= space.setBlock(cellEntry.getKey(),
                            state.withPayload(bogey.withFloorHeight(floorHeight)));
                }
            } else if (payload instanceof HeadCellData.Crh2Head crh2Head) {
                if (crh2Head.bogeyEnabled() && crh2Head.bogey().floorHeight() != floorHeight) {
                    BogeyCellData updatedBogey = crh2Head.bogey().withFloorHeight(floorHeight);
                    anyCellChanged |= space.setBlock(cellEntry.getKey(),
                            state.withPayload(crh2Head.withBogey(true, updatedBogey)));
                }
            }
        }

        // The top compensates body lift using its stored height. Update the space revision as well.
        anyCellChanged |= syncAttachedBogeyHeights(space, floorHeight);
        if (defChanged || anyCellChanged) {
            entry.revision++;
            entry.snapshotDirty = true;
            ConsistTopology topology = snapshot(entry);
            for (LifecycleListener listener : List.copyOf(listeners)) {
                listener.onConsistChanged(topology);
            }
            return topology;
        }
        return snapshot(entry);
    }

    /** Convenience overload of {@link #setCarriageFloorHeight(UUID, UUID, int)} resolving the owning consist. */
    public ConsistTopology setCarriageFloorHeight(UUID carriageId, int floorHeight) {
        Objects.requireNonNull(carriageId, "carriageId");
        UUID trainId = carriageToTrain.get(carriageId);
        if (trainId == null) {
            throw new IllegalArgumentException("Unknown carriage: " + carriageId);
        }
        return setCarriageFloorHeight(trainId, carriageId, floorHeight);
    }

    /**
     * Replaces one carriage's canonical un-flipped {@link CarriageDefinition} (e.g., after persisting
     * a bogey longitudinal mount shift, bogey reversal, or floor-height edit from Z4 {@code TrainSimulationWorld}).
     */
    public ConsistTopology updateCarriageDefinition(UUID carriageId, CarriageDefinition updatedDefinition) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(updatedDefinition, "updatedDefinition");
        if (!carriageId.equals(updatedDefinition.id())) {
            throw new IllegalArgumentException("CarriageDefinition UUID mismatch: " + carriageId + " vs " + updatedDefinition.id());
        }
        UUID trainId = carriageToTrain.get(carriageId);
        if (trainId == null) {
            throw new IllegalArgumentException("Unknown carriage: " + carriageId);
        }
        Entry entry = requireEntry(trainId);
        CarriageDefinition previous = definitions.get(carriageId);
        if (updatedDefinition.equals(previous)) {
            return snapshot(entry);
        }
        definitions.put(carriageId, updatedDefinition);
        entry.revision++;
        entry.snapshotDirty = true;
        ConsistTopology topology = snapshot(entry);
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistChanged(topology);
        }
        return topology;
    }

    /**
     * Installs or removes a {@link CouplerAdapter} on a free (uncoupled) coupling endpoint, keeping
     * canonical {@link CarriageDefinition} and the native or add-on cell in {@link CarriageBlockSpace}
     * synchronized atomically.
     */
    public ConsistTopology setCouplingAdapter(UUID carriageId, UUID endpointId, CouplerAdapter nextAdapter) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(endpointId, "endpointId");
        UUID trainId = carriageToTrain.get(carriageId);
        if (trainId == null) {
            throw new IllegalArgumentException("Unknown carriage: " + carriageId);
        }
        Entry entry = requireEntry(trainId);
        if (isEndpointConnected(trainId, endpointId)) {
            throw new IllegalStateException("Release the coupling before changing adapters");
        }
        CarriageDefinition currentDef = definitions.get(carriageId);
        if (currentDef == null) {
            throw new IllegalStateException("Missing carriage definition: " + carriageId);
        }
        CouplingEndpoint ep = findEndpoint(currentDef, endpointId);
        if (ep == null) {
            throw new IllegalArgumentException("Unknown coupling endpoint " + endpointId + " on carriage " + carriageId);
        }
        CarriageDefinition updatedDef = currentDef.withCouplingAdapter(endpointId, nextAdapter);
        boolean defChanged = !updatedDef.equals(currentDef);

        boolean cellChanged = false;
        CarriageBlockSpace space = spaces.get(carriageId);
        if (space != null) {
            Cell couplerCell = cellForPoint(ep.blockCenter());
            BlockStateData state = space.getBlock(couplerCell);
            var updated = CouplerCatalog.instance().withMountedAdapter(state, ep.model(), nextAdapter);
            if (!updated.equals(state)) cellChanged = space.setBlock(couplerCell, updated);
        }
        if (defChanged) definitions.put(carriageId, updatedDef);
        if (defChanged || cellChanged) {
            entry.revision++;
            entry.snapshotDirty = true;
            ConsistTopology topology = snapshot(entry);
            for (LifecycleListener listener : List.copyOf(listeners)) {
                listener.onConsistChanged(topology);
            }
            return topology;
        }
        return snapshot(entry);
    }

    /**
     * Atomically reorders and/or flips carriages 180 degrees inside a stopped, non-derailed consist.
     *
     * <p><b>SSOT guarantee:</b> canonical un-flipped {@link #definitions} are NEVER mutated;
     * {@code newReversed} is the sole reversal source of truth, and adjacent junction connections
     * are selected and validated directly against canonical definitions plus {@code newReversed}
     * (matching {@code VehicleRuntimeConsistOps}).
     */
    public ConsistTopology rearrangeConsist(UUID trainId, List<UUID> newOrder, List<Boolean> newReversed) {
        return rearrangeConsistInternal(trainId, newOrder, newReversed, null);
    }

    /**
     * Atomically reorders and/or flips carriages 180 degrees inside a stopped, non-derailed consist
     * using caller-supplied adjacent {@code explicitConnections}, validating rigid compatibility
     * and facing alignment without ever mutating canonical {@link #definitions}.
     */
    public ConsistTopology rearrangeConsist(UUID trainId, List<UUID> newOrder, List<Boolean> newReversed,
                                            List<CouplingConnection> explicitConnections) {
        Objects.requireNonNull(explicitConnections, "explicitConnections");
        return rearrangeConsistInternal(trainId, newOrder, newReversed, explicitConnections);
    }

    private ConsistTopology rearrangeConsistInternal(UUID trainId, List<UUID> newOrder, List<Boolean> newReversed,
                                                     List<CouplingConnection> explicitConnections) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(newOrder, "newOrder");
        Objects.requireNonNull(newReversed, "newReversed");
        Entry entry = requireEntry(trainId);

        if (newOrder.isEmpty()) {
            throw new IllegalArgumentException("INVALID_CONSIST:empty");
        }
        if (newOrder.size() != newReversed.size()) {
            throw new IllegalArgumentException("INVALID_CONSIST:size");
        }

        Set<UUID> targetIds = new HashSet<>(newOrder.size() * 2);
        List<Boolean> cleanReversed = new ArrayList<>(newReversed.size());
        for (int i = 0; i < newOrder.size(); i++) {
            UUID id = Objects.requireNonNull(newOrder.get(i), "newOrder[" + i + "]");
            Boolean rev = Objects.requireNonNull(newReversed.get(i), "newReversed[" + i + "]");
            if (!targetIds.add(id)) {
                throw new IllegalArgumentException("INVALID_CONSIST:duplicate");
            }
            if (!definitions.containsKey(id)) {
                throw new IllegalArgumentException("INVALID_CONSIST:unknown");
            }
            cleanReversed.add(rev);
        }
        Set<UUID> currentIds = new HashSet<>(entry.orderedCarriages);
        if (!currentIds.equals(targetIds)) {
            throw new IllegalArgumentException("INVALID_CONSIST:membership");
        }
        if (entry.derailState.isDerailed()) {
            throw new IllegalStateException("TRAIN_DERAILED");
        }
        if (Math.abs(entry.speedMps) > MAX_STOPPED_SPEED_MPS) {
            throw new IllegalStateException("TRAIN_MOVING");
        }

        List<CouplingConnection> nextConnections;
        if (explicitConnections == null) {
            nextConnections = selectRearrangedConnections(entry, newOrder, cleanReversed);
        } else {
            nextConnections = validateExplicitRearrangeConnections(newOrder, cleanReversed, explicitConnections);
        }

        // Commit topology ONLY — canonical un-flipped definitions are NEVER mutated!
        entry.orderedCarriages.clear();
        entry.orderedCarriages.addAll(newOrder);
        entry.reversed.clear();
        entry.reversed.addAll(cleanReversed);
        entry.connections.clear();
        entry.connections.addAll(nextConnections);
        entry.speedMps = 0.0;
        resetThrottlePreservingMaxBrake(entry.orderedCarriages);
        entry.revision++;
        entry.snapshotDirty = true;
        publishComposition(List.of(toTrainRecord(entry)), List.of());
        ConsistTopology topology = snapshot(entry);
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistChanged(topology);
        }
        return topology;
    }

    /**
     * Replaces structural topology for callers supplying complete updated consist records.
     * Callers performing reorder/flip operations should prefer {@link #rearrangeConsist} so
     * canonical un-flipped definitions are never overwritten with runtime-flipped copies.
     */
    public ConsistTopology updateTopology(UUID trainId, List<UUID> orderedCarriages, List<Boolean> reversed,
                                          List<CouplingConnection> connections,
                                          Map<UUID, CarriageDefinition> updatedDefinitions) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(orderedCarriages, "orderedCarriages");
        Objects.requireNonNull(reversed, "reversed");
        Objects.requireNonNull(connections, "connections");
        Entry entry = requireEntry(trainId);
        if (orderedCarriages.isEmpty() || orderedCarriages.size() != reversed.size()) {
            throw new IllegalArgumentException("Invalid updated consist order");
        }

        Set<UUID> seen = new HashSet<>(orderedCarriages.size() * 2);
        List<Boolean> cleanReversed = new ArrayList<>(reversed.size());
        for (int i = 0; i < orderedCarriages.size(); i++) {
            UUID id = Objects.requireNonNull(orderedCarriages.get(i), "orderedCarriages[" + i + "]");
            Boolean rev = Objects.requireNonNull(reversed.get(i), "reversed[" + i + "]");
            if (!seen.add(id)) {
                throw new IllegalArgumentException("Duplicate carriage in updated topology: " + id);
            }
            if (!definitions.containsKey(id) || !trainId.equals(carriageToTrain.get(id))) {
                throw new IllegalArgumentException("Carriage " + id + " does not belong to consist " + trainId);
            }
            cleanReversed.add(rev);
        }
        if (!seen.equals(new HashSet<>(entry.orderedCarriages))) {
            throw new IllegalArgumentException("updateTopology cannot add or drop carriages from consist " + trainId);
        }
        List<CouplingConnection> cleanConns = new ArrayList<>(connections.size());
        for (CouplingConnection c : connections) {
            cleanConns.add(Objects.requireNonNull(c, "connection"));
        }
        if (updatedDefinitions != null) {
            for (var e : updatedDefinitions.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    throw new IllegalArgumentException("Null entry in updatedDefinitions");
                }
                if (!e.getKey().equals(e.getValue().id())) {
                    throw new IllegalArgumentException("Updated CarriageDefinition UUID mismatch for " + e.getKey());
                }
            }
            for (var e : updatedDefinitions.entrySet()) {
                if (seen.contains(e.getKey())) {
                    definitions.put(e.getKey(), e.getValue());
                }
            }
        }
        entry.orderedCarriages.clear();
        entry.orderedCarriages.addAll(orderedCarriages);
        entry.reversed.clear();
        entry.reversed.addAll(cleanReversed);
        entry.connections.clear();
        entry.connections.addAll(cleanConns);
        entry.revision++;
        entry.snapshotDirty = true;
        publishComposition(List.of(toTrainRecord(entry)), List.of());
        ConsistTopology topology = snapshot(entry);
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistChanged(topology);
        }
        return topology;
    }

    /**
     * Merges {@code trainB} onto {@code trainA} across any of the 4 end-to-end pairs
     * ({@code FRONT}/{@code REAR} × {@code FRONT}/{@code REAR}) via an explicit player-initiated
     * coupler link (never auto-coupled during deployment):
     * <ul>
     *   <li>{@code A.REAR + B.FRONT}: {@code [A..., B...]}</li>
     *   <li>{@code A.FRONT + B.REAR}: {@code [B..., A...]}</li>
     *   <li>{@code A.REAR + B.REAR}: {@code [A..., reverseOrderAndFlip(B)...]}</li>
     *   <li>{@code A.FRONT + B.FRONT}: {@code [reverseOrderAndFlip(B)..., A...]}</li>
     * </ul>
     *
     * <p>Validates distinct consists, identical {@code dimensionId}, non-derailed state, actual end-carriage
     * ownership &amp; end-facing alignment, unoccupied endpoints, {@link CouplingKind#RIGID}
     * (throwing {@link UnsupportedOperationException} for non-rigid endpoints), and
     * {@link CouplingRules#canCouple} / {@link CouplingEndpoint#matches} (including mounted
     * rescue adapters). Canonical {@link #definitions} are never mutated.
     */
    public ConsistTopology coupleConsists(UUID trainA, ConsistEnd endA,
                                          UUID trainB, ConsistEnd endB,
                                          CouplingConnection link) {
        if (trainA == null || trainB == null || trainA.equals(trainB)) {
            throw new IllegalArgumentException("Coupling requires two distinct consists");
        }
        Objects.requireNonNull(endA, "endA");
        Objects.requireNonNull(endB, "endB");
        Objects.requireNonNull(link, "link");
        if (link.first().equals(link.second())) {
            throw new IllegalArgumentException("Coupling endpoints must be distinct: " + link.first());
        }

        // Validate ALL preconditions BEFORE mutating any consist state.
        Entry a = requireEntry(trainA);
        Entry b = requireEntry(trainB);
        if (!a.dimensionId.equals(b.dimensionId)) {
            throw new IllegalArgumentException(
                    "Cannot couple consists in different dimensions: " + a.dimensionId + " vs " + b.dimensionId);
        }
        if (a.derailState.isDerailed() || b.derailState.isDerailed()) {
            throw new IllegalStateException("Cannot couple a derailed consist");
        }

        int idxA = endA.carriageIndex(a.orderedCarriages.size());
        int idxB = endB.carriageIndex(b.orderedCarriages.size());
        UUID carA = a.orderedCarriages.get(idxA);
        UUID carB = b.orderedCarriages.get(idxB);
        boolean revA = Boolean.TRUE.equals(a.reversed.get(idxA));
        boolean revB = Boolean.TRUE.equals(b.reversed.get(idxB));

        CarriageDefinition defA = definitions.get(carA);
        CarriageDefinition defB = definitions.get(carB);
        if (defA == null || defB == null) {
            throw new IllegalStateException("Missing carriage definition at coupling end");
        }

        CouplingEndpoint rawEpA = findEndpoint(defA, link.first());
        CouplingEndpoint rawEpB = findEndpoint(defB, link.second());
        if (rawEpA == null || rawEpB == null) {
            rawEpA = findEndpoint(defA, link.second());
            rawEpB = findEndpoint(defB, link.first());
        }
        if (rawEpA == null || rawEpB == null) {
            throw new IllegalArgumentException("Coupling endpoints must belong to the specified consist ends");
        }
        if (isEndpointOccupiedIn(a.connections, rawEpA.id()) || isEndpointOccupiedIn(a.connections, rawEpB.id())
                || isEndpointOccupiedIn(b.connections, rawEpA.id()) || isEndpointOccupiedIn(b.connections, rawEpB.id())) {
            throw new IllegalStateException("Occupied coupling endpoint");
        }
        if (rawEpA.facing() != expectedCanonicalFacing(endA, revA)) {
            throw new IllegalArgumentException("Coupling endpoint on trainA does not face " + endA);
        }
        if (rawEpB.facing() != expectedCanonicalFacing(endB, revB)) {
            throw new IllegalArgumentException("Coupling endpoint on trainB does not face " + endB);
        }

        CouplingEndpoint epA = effectiveEndpoint(carA, rawEpA);
        CouplingEndpoint epB = effectiveEndpoint(carB, rawEpB);
        CouplingRules.requireRigid(epA, epB);
        if (!epA.matches(epB) || !CouplingRules.canCouple(epA, epB)) {
            throw new IllegalArgumentException(
                    "Incompatible coupler models: " + epA.effectiveModel() + " / " + epB.effectiveModel());
        }

        return mergeValidatedConsists(a, b, endA, endB, link);
    }

    /**
     * Convenience overload merging {@code trainB}'s {@link ConsistEnd#FRONT} onto {@code trainA}'s
     * {@link ConsistEnd#REAR}. Unconditionally delegates to the full 5-argument validated
     * {@link #coupleConsists(UUID, ConsistEnd, UUID, ConsistEnd, CouplingConnection)}.
     */
    public ConsistTopology coupleConsists(UUID trainA, UUID trainB, CouplingConnection link) {
        return coupleConsists(trainA, ConsistEnd.REAR, trainB, ConsistEnd.FRONT, link);
    }

    private ConsistTopology mergeValidatedConsists(Entry a, Entry b,
                                                   ConsistEnd endA, ConsistEnd endB,
                                                   CouplingConnection link) {
        boolean bBeforeA = (endA == ConsistEnd.FRONT);
        boolean flipB = (endA == endB);

        List<UUID> bCars = new ArrayList<>(b.orderedCarriages.size());
        List<Boolean> bRevs = new ArrayList<>(b.reversed.size());
        if (flipB) {
            for (int i = b.orderedCarriages.size() - 1; i >= 0; i--) {
                bCars.add(b.orderedCarriages.get(i));
                bRevs.add(!Boolean.TRUE.equals(b.reversed.get(i)));
            }
        } else {
            bCars.addAll(b.orderedCarriages);
            bRevs.addAll(b.reversed);
        }

        List<UUID> mergedCars = new ArrayList<>(a.orderedCarriages.size() + bCars.size());
        List<Boolean> mergedRevs = new ArrayList<>(a.reversed.size() + bRevs.size());
        if (bBeforeA) {
            mergedCars.addAll(bCars);
            mergedCars.addAll(a.orderedCarriages);
            mergedRevs.addAll(bRevs);
            mergedRevs.addAll(a.reversed);
        } else {
            mergedCars.addAll(a.orderedCarriages);
            mergedCars.addAll(bCars);
            mergedRevs.addAll(a.reversed);
            mergedRevs.addAll(bRevs);
        }

        double massA = consistMassKg(a.orderedCarriages);
        double massB = consistMassKg(b.orderedCarriages);
        double signedSpeedB = flipB ? -b.speedMps : b.speedMps;
        double mergedSpeed = (massA + massB) > 0.0
                ? (massA * a.speedMps + massB * signedSpeedB) / (massA + massB)
                : a.speedMps;

        consists.remove(b.trainId);
        a.orderedCarriages.clear();
        a.orderedCarriages.addAll(mergedCars);
        a.reversed.clear();
        a.reversed.addAll(mergedRevs);
        a.connections.addAll(b.connections);
        a.connections.add(Objects.requireNonNull(link, "link"));
        a.speedMps = mergedSpeed;
        if (a.trainName.isEmpty()) a.trainName = b.trainName;
        for (UUID carId : b.orderedCarriages) {
            carriageToTrain.put(carId, a.trainId);
        }
        resetThrottlePreservingMaxBrake(a.orderedCarriages);
        a.revision++;
        a.snapshotDirty = true;
        publishComposition(List.of(toTrainRecord(a)), List.of(b.trainId));
        ConsistTopology merged = snapshot(a);
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistRemoved(b.trainId);
            listener.onConsistChanged(merged);
        }
        return merged;
    }

    private void prepareDetach(UUID trainId) {
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.beforeCarriagesDetached(trainId);
        }
    }

    /**
     * Atomically splits a multi-carriage consist right after {@code splitAfterIndex} (0-based),
     * producing a new trailing consist while preserving {@code dimensionId}, splitting
     * {@link DerailState} cleanly via {@link DerailState#subsetForCarriages}, keeping all
     * {@link CarriageBlockSpace}s and canonical definitions intact, and firing
     * {@link LifecycleListener#onConsistSplit} after both halves are ready.
     */
    public ConsistTopology splitConsistAfter(UUID trainId, int splitAfterIndex) {
        Entry a = requireEntry(trainId);
        int total = a.orderedCarriages.size();
        if (splitAfterIndex < 0 || splitAfterIndex >= total - 1) {
            throw new IllegalArgumentException(
                    "Cannot split consist of size " + total + " after index " + splitAfterIndex);
        }
        UUID newTrainId = UUID.randomUUID();
        List<UUID> headCars = new ArrayList<>(a.orderedCarriages.subList(0, splitAfterIndex + 1));
        List<Boolean> headRev = new ArrayList<>(a.reversed.subList(0, splitAfterIndex + 1));
        List<UUID> tailCars = new ArrayList<>(a.orderedCarriages.subList(splitAfterIndex + 1, total));
        List<Boolean> tailRev = new ArrayList<>(a.reversed.subList(splitAfterIndex + 1, total));

        Set<UUID> headEndpoints = collectEndpoints(headCars);
        Set<UUID> tailEndpoints = collectEndpoints(tailCars);
        List<CouplingConnection> headConns = new ArrayList<>();
        List<CouplingConnection> tailConns = new ArrayList<>();
        for (CouplingConnection c : a.connections) {
            boolean fH = headEndpoints.contains(c.first()), sH = headEndpoints.contains(c.second());
            boolean fT = tailEndpoints.contains(c.first()), sT = tailEndpoints.contains(c.second());
            if (fH && sH) headConns.add(c);
            else if (fT && sT) tailConns.add(c);
        }

        DerailState originalDerail = a.derailState;
        // AT_TRACK_END is a boundary condition; after splitting, let the solver re-detect it
        // only on whichever half actually sits at the track end instead of sticking on trailing cars.
        DerailState headDerail = originalDerail.isAtTrackEnd()
                ? DerailState.ON_TRACK : originalDerail.subsetForCarriages(headCars);
        DerailState tailDerail = originalDerail.isAtTrackEnd()
                ? DerailState.ON_TRACK : originalDerail.subsetForCarriages(tailCars);

        prepareDetach(trainId);
        // The controlling desk may be on either side. Drop the old train-wide traction demand.
        resetThrottlePreservingMaxBrake(headCars);
        resetThrottlePreservingMaxBrake(tailCars);
        a.orderedCarriages.clear();
        a.orderedCarriages.addAll(headCars);
        a.reversed.clear();
        a.reversed.addAll(headRev);
        a.connections.clear();
        a.connections.addAll(headConns);
        a.derailState = headDerail;
        a.revision++;
        a.snapshotDirty = true;

        Entry b = new Entry(newTrainId, a.dimensionId, tailCars, tailRev, tailConns, a.kind);
        b.trainName = a.trainName;
        b.derailState = tailDerail;
        b.speedMps = a.speedMps;
        b.brakingMultiplier = a.brakingMultiplier;
        consists.put(newTrainId, b);
        for (UUID cid : tailCars) {
            carriageToTrain.put(cid, newTrainId);
        }

        publishComposition(List.of(toTrainRecord(a), toTrainRecord(b)), List.of());
        ConsistTopology headSnap = snapshot(a);
        ConsistTopology tailSnap = snapshot(b);
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistSplit(trainId, headSnap, tailSnap);
        }
        return tailSnap;
    }

    /**
     * Uncouples an active adjacent connection referencing {@code endpointId} within {@code trainId}
     * by delegating atomically to {@link #splitConsistAfter(UUID, int)}. Returns {@link Optional#empty()}
     * if {@code endpointId} is not currently connected.
     */
    public Optional<ConsistTopology> splitConsistAtEndpoint(UUID trainId, UUID endpointId) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(endpointId, "endpointId");
        Entry entry = requireEntry(trainId);
        CouplingConnection match = null;
        for (CouplingConnection c : entry.connections) {
            if (c.first().equals(endpointId) || c.second().equals(endpointId)) {
                match = c;
                break;
            }
        }
        if (match == null) {
            return Optional.empty();
        }
        int idxFirst = indexOfCarriageOwningEndpoint(entry, match.first());
        int idxSecond = indexOfCarriageOwningEndpoint(entry, match.second());
        if (idxFirst < 0 || idxSecond < 0 || Math.abs(idxFirst - idxSecond) != 1) {
            throw new IllegalStateException("Connected endpoints are not on adjacent carriages: " + match);
        }
        return Optional.of(splitConsistAfter(trainId, Math.min(idxFirst, idxSecond)));
    }

    /**
     * Sole authorized single-carriage removal &amp; derailment recovery operation (Harmony Floppy).
     * Works identically on {@code ON_TRACK}, {@code AT_TRACK_END}, and {@code DERAILED} carriages:
     * <ul>
     *   <li>If sole carriage ({@code n == 1}): dissolves consist and fires {@code onConsistRemoved}.</li>
     *   <li>If front/rear end carriage ({@code idx == 0 || idx == n - 1}): shrinks consist in place
     *       and fires {@code onConsistChanged}.</li>
     *   <li>If interior carriage ({@code 0 < idx < n - 1}): atomically splits remaining
     *       {@code [0..idx-1]} and {@code [idx+1..n-1]} into two independent consists preserving
     *       {@code dimensionId} and splitting {@link DerailState} via {@link DerailState#subsetForCarriages},
     *       firing {@link LifecycleListener#onConsistSplit} after both halves are ready.</li>
     * </ul>
     */
    public RemovalOutcome removeCarriageSplitting(UUID carriageId) {
        Objects.requireNonNull(carriageId, "carriageId");
        UUID trainId = carriageToTrain.get(carriageId);
        if (trainId == null) {
            throw new IllegalArgumentException("Unknown carriage: " + carriageId);
        }
        Entry entry = requireEntry(trainId);
        int idx = entry.orderedCarriages.indexOf(carriageId);
        if (idx < 0) {
            throw new IllegalStateException("Carriage index mismatch for " + carriageId + " in consist " + trainId);
        }
        int total = entry.orderedCarriages.size();

        prepareDetach(trainId);
        if (total == 1) {
            // Retire from SyncServerTracker BEFORE dropping space content so membership deltas read valid revisions.
            syncTracker.retire(carriageId).ifPresent(pendingCompositions::add);
            CarriageDefinition def = definitions.remove(carriageId);
            CarriageBlockSpace space = spaces.remove(carriageId);
            commandedByCarriage.remove(carriageId);
            carriageToTrain.remove(carriageId);
            consists.remove(trainId);
            for (LifecycleListener listener : List.copyOf(listeners)) {
                listener.onConsistRemoved(trainId);
            }
            return new RemovalOutcome.ConsistDissolved(trainId, new RecoveredCarriage(def, space));
        }

        if (idx == 0 || idx == total - 1) {
            syncTracker.retire(carriageId).ifPresent(pendingCompositions::add);
            CarriageDefinition def = definitions.remove(carriageId);
            CarriageBlockSpace space = spaces.remove(carriageId);
            commandedByCarriage.remove(carriageId);
            carriageToTrain.remove(carriageId);
            entry.orderedCarriages.remove(idx);
            entry.reversed.remove(idx);
            Set<UUID> removedEndpoints = collectEndpointsForDef(def);
            entry.connections.removeIf(c -> removedEndpoints.contains(c.first()) || removedEndpoints.contains(c.second()));
            entry.derailState = entry.derailState.withoutCarriage(carriageId);
            entry.revision++;
            entry.snapshotDirty = true;
            ConsistTopology updated = snapshot(entry);
            for (LifecycleListener listener : List.copyOf(listeners)) {
                listener.onConsistChanged(updated);
            }
            return new RemovalOutcome.ConsistShrunk(updated, new RecoveredCarriage(def, space));
        }

        // Interior carriage (0 < idx < total - 1): split atomically into two independent consists.
        UUID newTrainId = UUID.randomUUID();
        List<UUID> headCars = new ArrayList<>(entry.orderedCarriages.subList(0, idx));
        List<Boolean> headRev = new ArrayList<>(entry.reversed.subList(0, idx));
        List<UUID> tailCars = new ArrayList<>(entry.orderedCarriages.subList(idx + 1, total));
        List<Boolean> tailRev = new ArrayList<>(entry.reversed.subList(idx + 1, total));

        Set<UUID> headEndpoints = collectEndpoints(headCars);
        Set<UUID> tailEndpoints = collectEndpoints(tailCars);
        List<CouplingConnection> headConns = new ArrayList<>();
        List<CouplingConnection> tailConns = new ArrayList<>();
        for (CouplingConnection c : entry.connections) {
            boolean fH = headEndpoints.contains(c.first()), sH = headEndpoints.contains(c.second());
            boolean fT = tailEndpoints.contains(c.first()), sT = tailEndpoints.contains(c.second());
            if (fH && sH) headConns.add(c);
            else if (fT && sT) tailConns.add(c);
        }

        DerailState originalDerail = entry.derailState;
        DerailState headDerail = originalDerail.subsetForCarriages(headCars);
        DerailState tailDerail = originalDerail.subsetForCarriages(tailCars);

        resetThrottlePreservingMaxBrake(headCars);
        resetThrottlePreservingMaxBrake(tailCars);
        entry.orderedCarriages.clear();
        entry.orderedCarriages.addAll(headCars);
        entry.reversed.clear();
        entry.reversed.addAll(headRev);
        entry.connections.clear();
        entry.connections.addAll(headConns);
        entry.derailState = headDerail;
        entry.revision++;
        entry.snapshotDirty = true;

        Entry tailEntry = new Entry(newTrainId, entry.dimensionId, tailCars, tailRev, tailConns, entry.kind);
        tailEntry.trainName = entry.trainName;
        tailEntry.derailState = tailDerail;
        tailEntry.speedMps = entry.speedMps;
        tailEntry.brakingMultiplier = entry.brakingMultiplier;
        consists.put(newTrainId, tailEntry);
        for (UUID cid : tailCars) {
            carriageToTrain.put(cid, newTrainId);
        }

        // Publish ONE atomic composition transitioning {trainId -> head, newTrainId -> tail}
        // BEFORE removing the dropped carriage's space.
        publishComposition(List.of(toTrainRecord(entry), toTrainRecord(tailEntry)), List.of());

        CarriageDefinition def = definitions.remove(carriageId);
        CarriageBlockSpace space = spaces.remove(carriageId);
        commandedByCarriage.remove(carriageId);
        carriageToTrain.remove(carriageId);

        ConsistTopology headSnap = snapshot(entry);
        ConsistTopology tailSnap = snapshot(tailEntry);
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistSplit(trainId, headSnap, tailSnap);
        }
        return new RemovalOutcome.ConsistSplit(trainId, headSnap, tailSnap, new RecoveredCarriage(def, space));
    }

    /**
     * Sole authorized single-carriage pickup &amp; derailment recovery path (Harmony Floppy).
     * Delegates to {@link #removeCarriageSplitting(UUID)} so interior carriage pickups split
     * the consist cleanly into two independent consists.
     */
    public RecoveredCarriage pickUpCarriageWithFloppy(UUID carriageId) {
        return removeCarriageSplitting(carriageId).removed();
    }

    /**
     * Sole authorized whole-consist pickup &amp; derailment recovery path (Harmony Magneto-Optical Disc).
     * Works identically on {@code ON_TRACK}, {@code AT_TRACK_END}, and {@code DERAILED} consists.
     */
    public RecoveredConsist pickUpConsistWithMagnetoOpticalDisc(UUID trainId) {
        Objects.requireNonNull(trainId, "trainId");
        Entry entry = consists.remove(trainId);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown consist: " + trainId);
        }
        publishComposition(List.of(), List.of(trainId));
        List<RecoveredCarriage> recovered = new ArrayList<>(entry.orderedCarriages.size());
        for (UUID carId : entry.orderedCarriages) {
            carriageToTrain.remove(carId);
            commandedByCarriage.remove(carId);
            CarriageDefinition def = definitions.remove(carId);
            CarriageBlockSpace space = spaces.remove(carId);
            recovered.add(new RecoveredCarriage(def, space));
        }
        for (LifecycleListener listener : List.copyOf(listeners)) {
            listener.onConsistRemoved(trainId);
        }
        return new RecoveredConsist(trainId, entry.dimensionId, recovered,
                List.copyOf(entry.reversed), List.copyOf(entry.connections));
    }

    private List<CouplingConnection> selectRearrangedConnections(Entry entry, List<UUID> newOrder,
                                                                 List<Boolean> newReversed) {
        int n = newOrder.size();
        if (n <= 1) {
            return List.of();
        }

        Map<UUID, UUID> existingPartners = new HashMap<>();
        for (CouplingConnection c : entry.connections) {
            existingPartners.put(c.first(), c.second());
            existingPartners.put(c.second(), c.first());
        }

        List<CouplingConnection> result = new ArrayList<>(n - 1);
        for (int k = 0; k < n - 1; k++) {
            EndpointPair pair = selectAndValidateJunction(
                    k, newOrder.get(k), newReversed.get(k),
                    newOrder.get(k + 1), newReversed.get(k + 1),
                    existingPartners);
            result.add(new CouplingConnection(pair.highHook().id(), pair.lowHook().id()));
        }
        return result;
    }

    private EndpointPair selectAndValidateJunction(int junctionIndex,
                                                   UUID highCarId, boolean highReversed,
                                                   UUID lowCarId, boolean lowReversed,
                                                   Map<UUID, UUID> existingPartners) {
        CarriageDefinition highDef = definitions.get(highCarId);
        CarriageDefinition lowDef = definitions.get(lowCarId);
        CouplingFacing requiredHighFacing = expectedCanonicalFacing(ConsistEnd.REAR, highReversed);
        CouplingFacing requiredLowFacing = expectedCanonicalFacing(ConsistEnd.FRONT, lowReversed);

        // Most negative effective routeOffset = outermost south/rear end of highCar.
        List<CouplingEndpoint> souths = highDef.baseCouplings().stream()
                .filter(e -> e.facing() == requiredHighFacing)
                .map(e -> effectiveEndpoint(highCarId, e))
                .sorted(Comparator.comparingDouble((CouplingEndpoint e) -> effectiveRouteOffset(e, highReversed)))
                .toList();
        // Most positive effective routeOffset = outermost north/front end of lowCar.
        List<CouplingEndpoint> norths = lowDef.baseCouplings().stream()
                .filter(e -> e.facing() == requiredLowFacing)
                .map(e -> effectiveEndpoint(lowCarId, e))
                .sorted(Comparator.comparingDouble((CouplingEndpoint e) -> effectiveRouteOffset(e, lowReversed)).reversed())
                .toList();

        if (souths.isEmpty()) {
            throw new IllegalArgumentException("MISSING_HIGH_COUPLER|" + junctionIndex);
        }
        if (norths.isEmpty()) {
            throw new IllegalArgumentException("MISSING_LOW_COUPLER|" + junctionIndex);
        }

        // First prefer an already-connected pair if it remains fully valid.
        for (CouplingEndpoint s : souths) {
            UUID prev = existingPartners.get(s.id());
            if (prev == null) continue;
            for (CouplingEndpoint n : norths) {
                if (n.id().equals(prev) && CouplingRules.canCouple(s, n) && s.matches(n)) {
                    return new EndpointPair(s, n);
                }
            }
        }
        // Next prefer the outermost fully valid pair.
        for (CouplingEndpoint s : souths) {
            for (CouplingEndpoint n : norths) {
                if (CouplingRules.canCouple(s, n) && s.matches(n)) {
                    return new EndpointPair(s, n);
                }
            }
        }

        // Report exact failure reason of the primary (outermost) pair matching VehicleRuntimeConsistOps.
        CouplingEndpoint primaryHigh = souths.get(0);
        CouplingEndpoint primaryLow = norths.get(0);
        if (primaryHigh.kind() != CouplingKind.RIGID || primaryLow.kind() != CouplingKind.RIGID) {
            throw new IllegalArgumentException("NON_RIGID|" + junctionIndex);
        }
        if (CouplingRules.isDirectOnly(primaryHigh.model()) || CouplingRules.isDirectOnly(primaryLow.model())
                || CouplingRules.isDirectOnly(primaryHigh.effectiveModel())
                || CouplingRules.isDirectOnly(primaryLow.effectiveModel())) {
            if (primaryHigh.adapter() != null || primaryLow.adapter() != null) {
                throw new IllegalArgumentException("DIRECT_ONLY_ADAPTER|" + junctionIndex);
            }
        }
        throw new IllegalArgumentException("MODEL_MISMATCH|" + junctionIndex
                + "|" + primaryHigh.effectiveModel() + "|" + primaryLow.effectiveModel());
    }

    private List<CouplingConnection> validateExplicitRearrangeConnections(List<UUID> newOrder,
                                                                          List<Boolean> newReversed,
                                                                          List<CouplingConnection> explicit) {
        Map<UUID, Integer> indexByCarriage = new HashMap<>(newOrder.size() * 2);
        Map<UUID, UUID> ownerByEndpoint = new HashMap<>();
        Map<UUID, CouplingEndpoint> endpointById = new HashMap<>();
        for (int i = 0; i < newOrder.size(); i++) {
            UUID cid = newOrder.get(i);
            indexByCarriage.put(cid, i);
            CarriageDefinition def = definitions.get(cid);
            if (def != null) {
                for (CouplingEndpoint ep : def.baseCouplings()) {
                    ownerByEndpoint.put(ep.id(), cid);
                    endpointById.put(ep.id(), effectiveEndpoint(cid, ep));
                }
            }
        }
        Set<UUID> used = new HashSet<>(explicit.size() * 2);
        Set<Integer> coveredJunctions = new HashSet<>(Math.max(1, newOrder.size()));
        List<CouplingConnection> validated = new ArrayList<>(explicit.size());
        for (CouplingConnection conn : explicit) {
            Objects.requireNonNull(conn, "connection");
            if (!used.add(conn.first()) || !used.add(conn.second())) {
                throw new IllegalStateException("Occupied coupling endpoint in rearrange connections");
            }
            UUID owner1 = ownerByEndpoint.get(conn.first());
            UUID owner2 = ownerByEndpoint.get(conn.second());
            if (owner1 == null || owner2 == null || owner1.equals(owner2)) {
                throw new IllegalArgumentException("Invalid rearrange coupling connection: " + conn);
            }
            int idx1 = indexByCarriage.get(owner1);
            int idx2 = indexByCarriage.get(owner2);
            if (Math.abs(idx1 - idx2) != 1) {
                throw new IllegalArgumentException("Coupling connection must link adjacent carriages: " + conn);
            }
            CouplingEndpoint ep1 = endpointById.get(conn.first());
            CouplingEndpoint ep2 = endpointById.get(conn.second());
            CouplingRules.requireRigid(ep1, ep2);
            if (!ep1.matches(ep2) || !CouplingRules.canCouple(ep1, ep2)) {
                throw new IllegalArgumentException(
                        "Incompatible coupler models: " + ep1.effectiveModel() + " / " + ep2.effectiveModel());
            }
            int highIdx = Math.min(idx1, idx2);
            int lowIdx = Math.max(idx1, idx2);
            boolean firstIsHigh = idx1 < idx2;
            CouplingEndpoint highEp = firstIsHigh ? ep1 : ep2;
            CouplingEndpoint lowEp = firstIsHigh ? ep2 : ep1;
            boolean highRev = Boolean.TRUE.equals(newReversed.get(highIdx));
            boolean lowRev = Boolean.TRUE.equals(newReversed.get(lowIdx));
            if (highEp.facing() != expectedCanonicalFacing(ConsistEnd.REAR, highRev)
                    || lowEp.facing() != expectedCanonicalFacing(ConsistEnd.FRONT, lowRev)) {
                throw new IllegalArgumentException("Coupling endpoints are not aligned at junction: " + conn);
            }
            coveredJunctions.add(highIdx);
            validated.add(conn);
        }
        if (newOrder.size() > 1 && coveredJunctions.size() != newOrder.size() - 1) {
            throw new IllegalArgumentException(
                    "Rearranged consist requires every adjacent carriage pair to be coupled ("
                            + coveredJunctions.size() + "/" + (newOrder.size() - 1) + ")");
        }
        return validated;
    }

    /**
     * Resolves the effective coupling endpoint for {@code raw} on {@code carriageId}, enriching from
     * the native or add-on cell in {@link CarriageBlockSpace} when an adapter was mounted on the cell.
     */
    private CouplingEndpoint effectiveEndpoint(UUID carriageId, CouplingEndpoint raw) {
        if (raw.adapter() != null) {
            return raw;
        }
        CarriageBlockSpace space = spaces.get(carriageId);
        if (space == null) {
            return raw;
        }
        Cell couplerCell = cellForPoint(raw.blockCenter());
        var adapter = CouplerCatalog.instance().resolveMountedAdapter(space.getBlock(couplerCell), raw.model(), null);
        return adapter == null ? raw : raw.withAdapter(adapter);
    }

    private static double effectiveRouteOffset(CouplingEndpoint ep, boolean carriageReversed) {
        double raw = ep.routeOffset();
        return carriageReversed ? -raw : raw;
    }

    private static CouplingFacing expectedCanonicalFacing(ConsistEnd end, boolean carriageReversed) {
        CouplingFacing effective = (end == ConsistEnd.FRONT) ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
        return carriageReversed ? effective.opposite() : effective;
    }

    private static CouplingEndpoint findEndpoint(CarriageDefinition def, UUID endpointId) {
        for (CouplingEndpoint ep : def.baseCouplings()) {
            if (ep.id().equals(endpointId)) {
                return ep;
            }
        }
        return null;
    }

    private static boolean isEndpointOccupiedIn(List<CouplingConnection> connections, UUID endpointId) {
        for (CouplingConnection c : connections) {
            if (c.first().equals(endpointId) || c.second().equals(endpointId)) {
                return true;
            }
        }
        return false;
    }

    private int indexOfCarriageOwningEndpoint(Entry entry, UUID endpointId) {
        for (int i = 0; i < entry.orderedCarriages.size(); i++) {
            CarriageDefinition def = definitions.get(entry.orderedCarriages.get(i));
            if (def != null && findEndpoint(def, endpointId) != null) {
                return i;
            }
        }
        return -1;
    }

    private Set<UUID> collectEndpoints(Collection<UUID> carriageIds) {
        Set<UUID> out = new HashSet<>();
        for (UUID cid : carriageIds) {
            CarriageDefinition def = definitions.get(cid);
            if (def != null) {
                for (CouplingEndpoint ep : def.baseCouplings()) {
                    out.add(ep.id());
                }
            }
        }
        return out;
    }

    private static Set<UUID> collectEndpointsForDef(CarriageDefinition def) {
        Set<UUID> out = new HashSet<>();
        if (def != null) {
            for (CouplingEndpoint ep : def.baseCouplings()) {
                out.add(ep.id());
            }
        }
        return out;
    }

    private double consistMassKg(List<UUID> carriageIds) {
        double mass = 0.0;
        for (UUID cid : carriageIds) {
            CarriageDefinition def = definitions.get(cid);
            if (def != null) {
                mass += def.massKg();
            }
        }
        return mass;
    }

    private void resetThrottlePreservingMaxBrake(List<UUID> carriageIds) {
        double maxBrake = 0.0;
        for (UUID cid : carriageIds) {
            maxBrake = Math.max(maxBrake, commandedByCarriage.getOrDefault(cid, TrainCommand.NEUTRAL).brake());
        }
        TrainCommand reset = new TrainCommand(0.0, maxBrake);
        for (UUID cid : carriageIds) {
            commandedByCarriage.put(cid, reset);
        }
    }

    private static Cell cellForPoint(Point3 point) {
        return new Cell(
                (int) Math.floor(point.x()),
                (int) Math.floor(point.y()),
                (int) Math.floor(point.z()));
    }

    private static String normalizeDimensionId(String dimensionId) {
        if (dimensionId == null || dimensionId.isBlank()) {
            throw new IllegalArgumentException("dimensionId must be non-blank");
        }
        return dimensionId.trim();
    }

    private Entry requireEntry(UUID trainId) {
        Entry entry = trainId == null ? null : consists.get(trainId);
        if (entry == null) throw new IllegalArgumentException("Unknown consist: " + trainId);
        return entry;
    }

    private SyncMessage.Composition publishComposition(List<TrainRecord> changed, List<UUID> removed) {
        SyncMessage.Composition comp = syncTracker.compose(changed, removed);
        pendingCompositions.add(comp);
        return comp;
    }

    private TrainRecord toTrainRecord(Entry entry) {
        List<TrainRecord.Member> members = new ArrayList<>(entry.orderedCarriages.size());
        for (int i = 0; i < entry.orderedCarriages.size(); i++) {
            members.add(new TrainRecord.Member(entry.orderedCarriages.get(i), entry.reversed.get(i)));
        }
        return new TrainRecord(entry.trainId, members);
    }

    private ConsistTopology snapshot(Entry entry) {
        ConsistTopology cached = entry.cachedSnapshot;
        if (cached != null && !entry.snapshotDirty) return cached;

        // Structural edits advance the revision. Speed, driver input and the display name can
        // change every tick while the same immutable order, connections and definitions remain valid.
        boolean sameStructure = cached != null && cached.revision() == entry.revision;
        boolean sameCaps = sameStructure && cached.capabilities().brakingMultiplier() == entry.brakingMultiplier;
        List<UUID> cars = sameStructure ? cached.orderedCarriages() : entry.orderedCarriages;
        Map<UUID, CarriageDefinition> defs;
        ConsistCapabilities caps;
        if (sameCaps) {
            defs = cached.definitions();
            caps = cached.capabilities();
        } else {
            // Sum in carriage order. Map.copyOf does not preserve that order.
            defs = new LinkedHashMap<>(cars.size() * 2);
            for (UUID id : cars) defs.put(id, definitions.get(id));
            caps = ConsistCapabilities.fromCarriages(defs.values(), entry.brakingMultiplier);
        }

        double traction = 0, brake = 0;
        for (UUID id : cars) {
            TrainCommand cmd = commandedByCarriage.getOrDefault(id, TrainCommand.NEUTRAL);
            brake = Math.max(brake, cmd.brake());
            double requested = Math.abs(cmd.throttle());
            if (requested <= traction) continue;
            for (BogeyDefinition bogey : defs.get(id).baseBogeys()) {
                if (bogey.parameters().availableTractionN(entry.speedMps) > 0) {
                    traction = requested;
                    break;
                }
            }
        }
        ConsistReadings readings = new ConsistReadings(entry.speedMps, caps.massKg(), caps.maximumBrakeForceN(),
                traction, brake, entry.brakingMultiplier, caps);
        entry.cachedSnapshot = new ConsistTopology(entry.trainId, entry.dimensionId, cars,
                sameStructure ? cached.reversed() : entry.reversed, defs,
                sameStructure ? cached.connections() : entry.connections,
                entry.derailState, entry.speedMps, caps, readings, entry.revision, entry.kind, entry.trainName);
        entry.snapshotDirty = false;
        return entry.cachedSnapshot;
    }
}
