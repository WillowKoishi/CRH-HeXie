package willow.train.hexie.track.graph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import willow.train.hexie.track.engine.SignalAnchor;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed.LineMetadata;
import willow.train.hexie.track.spi.StationDirectoryFeed.StationAnchor;

/** Last published directory for one backend in one dimension. Owned by the server tick thread. */
public final class TrackDirectorySync {
    private Map<Long, SignalAnchor> signals = Map.of();
    private Map<String, StationAnchor> stations = Map.of();
    private Map<String, LineMetadata> lines = Map.of();

    public void signals(SignalAnchorFeed feed, Map<Long, SignalAnchor> desired, LongConsumer onRemoval) {
        if (publishChanges(signals, desired, ids -> {
            ids.forEach(onRemoval::accept);
            feed.removeSignalAnchors(ids);
        }, feed::updateSignalAnchors)) signals = Map.copyOf(desired);
    }

    public void stations(StationDirectoryFeed feed, Map<String, StationAnchor> desired) {
        if (publishChanges(stations, desired, feed::removeStations, feed::updateStations)) {
            stations = Map.copyOf(desired);
        }
    }

    public void lines(StationDirectoryFeed feed, Map<String, LineMetadata> desired) {
        if (publishChanges(lines, desired, feed::removeLines, feed::updateLines)) lines = Map.copyOf(desired);
    }

    /** Compare a complete directory or just the union of owners involved in one edit. */
    public static <K, V> boolean publishChanges(Map<K, V> previous, Map<K, V> desired,
                                                Consumer<Collection<K>> remove, Consumer<Collection<V>> update) {
        if (previous.isEmpty() && desired.isEmpty()) return false;
        var removed = new ArrayList<K>();
        var changed = new ArrayList<V>();
        for (K key : previous.keySet()) {
            if (!desired.containsKey(key)) removed.add(key);
        }
        desired.forEach((key, value) -> {
            if (!value.equals(previous.get(key))) changed.add(value);
        });
        if (removed.isEmpty() && changed.isEmpty()) return false;
        if (!removed.isEmpty()) remove.accept(removed);
        if (!changed.isEmpty()) update.accept(changed);
        return true;
    }
}
