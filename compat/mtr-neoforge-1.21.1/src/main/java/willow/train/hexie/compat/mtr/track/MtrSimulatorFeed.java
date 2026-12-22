package willow.train.hexie.compat.mtr.track;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.mtr.core.data.Rail;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongMaps;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import org.slf4j.Logger;
import willow.train.hexie.compat.mtr.mixin.RailSignalAccessor;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.SimulatorSnapshot;

/** One producer per TSC simulator. Only immutable data crosses to the Minecraft tick thread. */
public final class MtrSimulatorFeed {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<String, MtrSimulatorFeed> SOURCES = new ConcurrentHashMap<>();
    private static final AtomicBoolean READY = new AtomicBoolean();

    record Frame(SimulatorSnapshot tracks, Map<String, Map<Long, Long>> occupied) {}

    private final Simulator simulator;
    private final String dimension;
    private volatile boolean dirty = true;
    // Only the simulator thread touches edits. A null value denotes removal.
    private final Map<String, Rail> edits = new HashMap<>();
    private boolean reloadRails = true;
    private boolean directoryDirty = true;
    private volatile boolean inFlight;
    private volatile Frame latest;
    // Only the simulator thread reads live rail objects. Reuse scratch space for stable reservations.
    private final Long2LongOpenHashMap colors = new Long2LongOpenHashMap(2);
    private final Map<String, RailSignalAccessor> signalRails = new HashMap<>();

    private MtrSimulatorFeed(Simulator simulator, String dimension) {
        this.simulator = simulator;
        this.dimension = dimension;
    }

    private static MtrSimulatorFeed source(Simulator simulator) {
        if (SOURCES.isEmpty()) return null;
        var source = SOURCES.get(MtrSimulatorAccess.toMcDimensionId(simulator.dimension));
        return source != null && source.simulator == simulator ? source : null;
    }

    public static void dataChanged(Simulator simulator) {
        var source = source(simulator);
        if (source == null) return;
        source.directoryDirty = true;
        if (!(simulator.rails instanceof MtrTrackSet<?>)) source.reloadRails = true;
        source.dirty = true;
    }

    static void railEdited(Simulator simulator, Rail rail, boolean present) {
        var source = source(simulator);
        if (source == null || source.reloadRails) return;
        if (rail == null) source.reloadRails = true;
        else source.edits.put(rail.getHexId(), present ? rail : null);
        source.dirty = true;
    }

    public static void signalChanged(Rail rail) {
        for (var source : SOURCES.values()) {
            Frame frame = source.latest;
            if (frame == null || source.reloadRails) continue;
            var old = frame.tracks.railsByHexId().get(rail.getHexId());
            if (old != null && old.railMath() == rail.railMath && !source.edits.containsKey(rail.getHexId())) {
                source.edits.put(rail.getHexId(), rail);
                source.dirty = true;
            }
        }
    }

    static void clear() {
        SOURCES.clear();
        READY.set(false);
    }

    static boolean takeChanges() {
        return READY.get() && READY.getAndSet(false);
    }

    static void levelAvailable() {
        READY.set(true);
    }

    static Frame latest(String dimension) {
        var source = SOURCES.get(dimension);
        return source == null ? null : source.latest;
    }

    static void schedule() {
        for (Simulator simulator : MtrSimulatorAccess.activeSimulators()) {
            String dim = MtrSimulatorAccess.toMcDimensionId(simulator.dimension);
            var source = SOURCES.get(dim);
            if (source == null || source.simulator != simulator) {
                source = new MtrSimulatorFeed(simulator, dim);
                SOURCES.put(dim, source);
            }
            source.request();
        }
    }

    // Only the Minecraft thread submits work. A late result stays on its original source after a reload.
    private void request() {
        if (inFlight || (!dirty && signalRails.isEmpty())) return;
        inFlight = true;
        simulator.run(this::capture);
    }

    private void capture() {
        try {
            Frame previous = latest;
            SimulatorSnapshot tracks;
            boolean refresh = dirty || previous == null;
            if (refresh) {
                dirty = false;
                tracks = MtrTrackGraphBridge.captureSnapshotOnSimulatorThread(dimension, simulator,
                        previous == null ? null : previous.tracks, signalRails, reloadRails ? null : edits, directoryDirty);
                reloadRails = directoryDirty = false;
                edits.clear();
            } else {
                tracks = previous.tracks;
            }
            var occupied = captureOccupancy(previous == null ? Map.of() : previous.occupied, refresh);
            if (previous == null || previous.tracks != tracks || previous.occupied != occupied) {
                latest = new Frame(tracks, occupied);
                READY.set(true);
            }
        } catch (RuntimeException ex) {
            reloadRails = directoryDirty = dirty = true;
            LOGGER.debug("HeXie MTR snapshot capture failed for {}", dimension, ex);
        } finally {
            inFlight = false;
        }
    }

    private Map<String, Map<Long, Long>> captureOccupancy(Map<String, Map<Long, Long>> previous, boolean refresh) {
        Map<String, Map<Long, Long>> changed = null;
        if (refresh) {
            for (String id : previous.keySet()) {
                if (signalRails.containsKey(id)) continue;
                if (changed == null) changed = new HashMap<>(previous);
                changed.remove(id);
            }
        }
        for (var entry : signalRails.entrySet()) {
            String id = entry.getKey();
            var old = previous.get(id);
            var current = captureBlockedColors(entry.getValue(), old);
            if (current == old) continue;
            if (changed == null) changed = new HashMap<>(previous);
            if (current == null) changed.remove(id);
            else changed.put(id, current);
        }
        return changed == null ? previous : Map.copyOf(changed);
    }

    private Map<Long, Long> captureBlockedColors(RailSignalAccessor rail, Map<Long, Long> previous) {
        colors.clear();
        // Preserve MTR's priority: current occupancy overrides old and pre-reserved entries.
        collect(rail.hexie$getPreBlockedVehicleIdsOld());
        collect(rail.hexie$getPreBlockedVehicleIds());
        collect(rail.hexie$getCurrentlyBlockedVehicleIdsOld());
        collect(rail.hexie$getCurrentlyBlockedVehicleIds());
        if (colors.isEmpty()) return null;
        if (colors.equals(previous)) return previous;
        if (colors.size() == 1) {
            long key = colors.keySet().iterator().nextLong();
            return Long2LongMaps.singleton(key, colors.get(key));
        }
        return Long2LongMaps.unmodifiable(colors.clone());
    }

    private void collect(Long2LongAVLTreeMap entries) {
        if (entries.isEmpty()) return;
        if (entries.size() == 1) {
            long key = entries.firstLongKey();
            colors.put(key, entries.get(key));
            return;
        }
        for (Long2LongMap.Entry entry : entries.long2LongEntrySet()) {
            colors.put(entry.getLongKey(), entry.getLongValue());
        }
    }
}
