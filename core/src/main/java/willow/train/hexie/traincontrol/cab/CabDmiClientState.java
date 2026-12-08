package willow.train.hexie.traincontrol.cab;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.NetworkRegistry;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketHandler;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.DmiSnapshotMsg;

/**
 * Pure-Java per-train client receiver cache for {@link CabInteractionProtocol#DMI_STATE_S2C} telemetry,
 * feeding 3D console CTCS2-200H LCD displays, passenger information displays, and the driving console HUD
 * without any standalone 2D DMI popup screen.
 *
 * <p>Session-scoped: entries persist across chunk unloads and are cleared strictly on client logout /
 * server disconnect via {@link #clearSession()}.
 */
public final class CabDmiClientState {
    public static final int RANGE_8KM = 8000;
    public static final int DEFAULT_PLANNING_RANGE_M = 16000;

    public record Entry(
            UUID trainId,
            CabDisplayState displayState,
            String origin,
            String destination,
            int planningRangeM
    ) {
        public Entry {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(displayState, "displayState");
            origin = origin == null ? "" : origin;
            destination = destination == null ? "" : destination;
            planningRangeM = (planningRangeM == RANGE_8KM) ? RANGE_8KM : DEFAULT_PLANNING_RANGE_M;
        }

        public Entry(UUID trainId, CabDisplayState displayState, String origin, String destination) {
            this(trainId, displayState, origin, destination, DEFAULT_PLANNING_RANGE_M);
        }
    }

    private static final ConcurrentHashMap<UUID, Entry> BY_TRAIN = new ConcurrentHashMap<>();
    private static final Map<NetworkChannel, Boolean> INSTALLED_CHANNELS = new WeakHashMap<>();
    private static volatile Entry latest;

    private static final PacketHandler DMI_HANDLER = (ctx, payload) -> {
        DmiSnapshotMsg snap = CabInteractionProtocol.DMI_SNAPSHOT_CODEC.decode(payload);
        update(snap);
    };

    private CabDmiClientState() {}

    /**
     * Registers the {@link CabInteractionProtocol#DMI_STATE_S2C} client receiver on {@code registry}.
     * Idempotent per registry instance; carries zero upward dependency on the bootstrap container.
     */
    public static void installClientHandler(NetworkRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        if (!registry.hasHandler(PacketDirection.S2C, CabInteractionProtocol.DMI_STATE_S2C)) {
            registry.register(PacketDirection.S2C, CabInteractionProtocol.DMI_STATE_S2C, DMI_HANDLER);
        }
    }

    /**
     * Registers the {@link CabInteractionProtocol#DMI_STATE_S2C} client receiver on {@code channel}.
     * Idempotent per channel instance; carries zero upward dependency on the bootstrap container.
     */
    public static void installClientHandler(NetworkChannel channel) {
        Objects.requireNonNull(channel, "channel");
        synchronized (INSTALLED_CHANNELS) {
            if (INSTALLED_CHANNELS.containsKey(channel)) {
                return;
            }
            channel.register(PacketDirection.S2C, CabInteractionProtocol.DMI_STATE_S2C, DMI_HANDLER);
            INSTALLED_CHANNELS.put(channel, Boolean.TRUE);
        }
    }

    /** Applies a decoded {@link DmiSnapshotMsg} into the per-train cache and updates the latest entry. */
    public static void update(DmiSnapshotMsg snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        update(new Entry(
                snapshot.trainId(),
                snapshot.toDisplayState(),
                snapshot.originName(),
                snapshot.destinationName(),
                snapshot.planningRangeM()));
    }

    /** Inserts or replaces a per-train DMI entry and records it as the most recent update. */
    public static void update(Entry entry) {
        Objects.requireNonNull(entry, "entry");
        BY_TRAIN.put(entry.trainId(), entry);
        latest = entry;
    }

    /** Convenience overload updating the per-train cache with explicit origin, destination, and planning range. */
    public static void update(UUID trainId, CabDisplayState displayState,
                              String origin, String destination, int planningRangeM) {
        update(new Entry(trainId, displayState, origin, destination, planningRangeM));
    }

    /** Convenience overload updating the per-train cache with empty route endpoints and default 16 km range. */
    public static void update(UUID trainId, CabDisplayState displayState) {
        update(new Entry(trainId, displayState, "", "", DEFAULT_PLANNING_RANGE_M));
    }

    /** Looks up the cached DMI telemetry entry for a specific {@code trainId}. */
    public static Optional<Entry> forTrain(UUID trainId) {
        return trainId == null ? Optional.empty() : Optional.ofNullable(BY_TRAIN.get(trainId));
    }

    /** Returns the most recently updated entry in the active client session, if any. */
    public static Optional<Entry> latestEntry() {
        return Optional.ofNullable(latest);
    }

    /** Returns the most recently received {@link CabDisplayState} in the active session, if any. */
    public static Optional<CabDisplayState> latestDisplayState() {
        Entry cur = latest;
        return cur == null ? Optional.empty() : Optional.of(cur.displayState());
    }

    /** Returns the planning range (8000 m or 16000 m) of the latest entry, defaulting to 16000 m when empty. */
    public static int latestPlanningRangeM() {
        Entry cur = latest;
        return cur == null ? DEFAULT_PLANNING_RANGE_M : cur.planningRangeM();
    }

    /** Removes a specific train's DMI entry (for explicit consist disassembly ONLY, never chunk unload). */
    public static void removeTrain(UUID trainId) {
        if (trainId == null) return;
        Entry removed = BY_TRAIN.remove(trainId);
        if (removed != null) {
            Entry cur = latest;
            if (cur != null && trainId.equals(cur.trainId())) {
                latest = BY_TRAIN.values().stream().findFirst().orElse(null);
            }
        }
    }

    /**
     * Clears all cached DMI telemetry entries.
     * MUST be called strictly on client logout / server disconnect — NEVER on chunk unload.
     */
    public static void clearSession() {
        BY_TRAIN.clear();
        latest = null;
    }
}
