package willow.train.hexie.consist.model;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable authoritative snapshot of one train consist owned by Z2 ({@code consist}).
 * Shared read-only with {@code running}, {@code animation}, {@code traincontrol},
 * {@code builder}, {@code interaction}, and outbound API-2 feedback sinks.
 *
 * <h3>Single-Source-of-Truth Reversal &amp; Dimension Contract</h3>
 * <ul>
 *   <li>{@link #definitions()} ALWAYS stores canonical <b>un-flipped</b> {@link CarriageDefinition}s
 *       matching {@code CarriageBlockSpace} local coordinates ({@code -Z} = canonical front,
 *       {@code +Z} = canonical rear).</li>
 *   <li>{@link #reversed()} is the sole authoritative per-carriage 180-degree reversal column
 *       aligned 1:1 with {@link #orderedCarriages()} (so {@code rearrangeConsist} never stores
 *       double-flipped definitions).</li>
 *   <li>{@link #dimensionId()} is always non-blank (e.g. {@code "minecraft:overworld"}) so every
 *       consumer can enforce O(1) dimension checks without secondary maps.</li>
 * </ul>
 */
public record ConsistTopology(
        UUID trainId,
        String dimensionId,
        List<UUID> orderedCarriages,
        List<Boolean> reversed,
        Map<UUID, CarriageDefinition> definitions,
        List<CouplingConnection> connections,
        DerailState derailState,
        double speedMps,
        ConsistCapabilities capabilities,
        ConsistReadings readings,
        long revision,
        VehicleKind kind,
        String trainName
) {
    public static final String DEFAULT_DIMENSION_ID = "minecraft:overworld";

    public ConsistTopology(UUID trainId, String dimensionId, List<UUID> orderedCarriages, List<Boolean> reversed,
                           Map<UUID, CarriageDefinition> definitions, List<CouplingConnection> connections,
                           DerailState derailState, double speedMps, ConsistCapabilities capabilities,
                           ConsistReadings readings, long revision, VehicleKind kind) {
        this(trainId, dimensionId, orderedCarriages, reversed, definitions, connections,
                derailState, speedMps, capabilities, readings, revision, kind, "");
    }

    /** Backward-compatible constructor defaulting {@link #dimensionId()} to {@link #DEFAULT_DIMENSION_ID}. */
    public ConsistTopology(
            UUID trainId,
            List<UUID> orderedCarriages,
            List<Boolean> reversed,
            Map<UUID, CarriageDefinition> definitions,
            List<CouplingConnection> connections,
            DerailState derailState,
            double speedMps,
            ConsistCapabilities capabilities,
            ConsistReadings readings,
            long revision,
            VehicleKind kind) {
        this(trainId, DEFAULT_DIMENSION_ID, orderedCarriages, reversed, definitions,
                connections, derailState, speedMps, capabilities, readings, revision, kind);
    }

    public ConsistTopology {
        Objects.requireNonNull(trainId, "trainId");
        if (dimensionId == null || dimensionId.isBlank()) {
            throw new IllegalArgumentException("dimensionId must be non-blank");
        }
        dimensionId = dimensionId.trim();
        trainName = TrainName.normalize(trainName);
        orderedCarriages = List.copyOf(orderedCarriages);
        reversed = List.copyOf(reversed);
        definitions = Map.copyOf(definitions);
        connections = List.copyOf(connections);
        Objects.requireNonNull(derailState, "derailState");
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(readings, "readings");
        Objects.requireNonNull(kind, "kind");
        if (orderedCarriages.isEmpty()) {
            throw new IllegalArgumentException("Consist requires at least one carriage");
        }
        if (orderedCarriages.size() != reversed.size()) {
            throw new IllegalArgumentException("Carriage order and reversal columns disagree");
        }
        var seen = new HashSet<UUID>(orderedCarriages.size() * 2);
        for (UUID id : orderedCarriages) {
            if (!seen.add(id)) {
                throw new IllegalArgumentException("Duplicate carriage UUID in consist order: " + id);
            }
            CarriageDefinition def = definitions.get(id);
            if (def == null) {
                throw new IllegalArgumentException("Missing CarriageDefinition for " + id);
            }
            if (!id.equals(def.id())) {
                throw new IllegalArgumentException("CarriageDefinition UUID mismatch for " + id + " vs " + def.id());
            }
        }
        if (definitions.size() != orderedCarriages.size()) {
            throw new IllegalArgumentException("definitions contains entries not in orderedCarriages");
        }
        if (!Double.isFinite(speedMps)) {
            throw new IllegalArgumentException("Non-finite consist speed");
        }
        if (revision < 0L) {
            throw new IllegalArgumentException("Consist revision must be non-negative");
        }
    }

    public boolean containsCarriage(UUID carriageId) {
        return carriageId != null && definitions.containsKey(carriageId);
    }

    public int carriageCount() {
        return orderedCarriages.size();
    }

    public int indexOfCarriage(UUID carriageId) {
        return carriageId == null ? -1 : orderedCarriages.indexOf(carriageId);
    }

    public boolean isCarriageReversed(UUID carriageId) {
        int idx = indexOfCarriage(carriageId);
        return idx >= 0 && Boolean.TRUE.equals(reversed.get(idx));
    }

    public boolean isReversedAt(int index) {
        return Boolean.TRUE.equals(reversed.get(index));
    }

    public UUID frontCarriageId() {
        return orderedCarriages.get(0);
    }

    public UUID rearCarriageId() {
        return orderedCarriages.get(orderedCarriages.size() - 1);
    }

    public boolean isInDimension(String otherDimensionId) {
        return otherDimensionId != null && dimensionId.equals(otherDimensionId.trim());
    }

    public CarriageDefinition definition(UUID carriageId) {
        return carriageId == null ? null : definitions.get(carriageId);
    }
}
