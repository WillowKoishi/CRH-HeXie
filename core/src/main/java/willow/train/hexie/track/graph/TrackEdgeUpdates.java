package willow.train.hexie.track.graph;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RailwayGraph.TrackEdge;
import willow.train.hexie.track.spi.ExternalTrackSink;

/** One backend snapshot of sampled rails. Group edits by chunk without touching unrelated edges. */
public final class TrackEdgeUpdates {
    private final RailwayGraph graph;
    private final Map<Long, Set<Long>> removals = new LinkedHashMap<>();
    private final Map<Long, List<TrackEdge>> replacements = new LinkedHashMap<>();

    public TrackEdgeUpdates(RailwayGraph graph) {
        this.graph = graph;
    }

    /** On first sync, also prune this backend's stale edges restored from disk. */
    public void removeMissing(Set<Long> tracked, Set<Long> desired, boolean firstSync, LongPredicate owns) {
        for (long id : firstSync ? graph.allEdgeIds() : tracked) {
            if (!owns.test(id) || desired.contains(id) || !graph.hasEdge(id)) continue;
            long chunk = graph.trackEdge(id).chunks().iterator().next();
            removals.computeIfAbsent(chunk, k -> new LinkedHashSet<>()).add(id);
        }
    }

    /** The graph owns revisions. Matching saved geometry needs no edit, even after a restart. */
    public void replaceIfChanged(EdgeGeometry sampled) {
        long id = sampled.edgeId();
        if (graph.hasEdge(id)) {
            EdgeGeometry current = graph.geometry(id);
            if (current.fromNode() == sampled.fromNode() && current.toNode() == sampled.toNode()
                    && current.samples().equals(sampled.samples()) && current.rollRad().equals(sampled.rollRad())) {
                return;
            }
        }
        Set<Long> chunks = TrackNetwork.collectEdgeChunks(sampled);
        long primary = chunks.iterator().next();
        replacements.computeIfAbsent(primary, k -> new ArrayList<>()).add(new TrackEdge(sampled, chunks));
    }

    public void applyTo(ExternalTrackSink sink) {
        removals.forEach((chunk, ids) -> sink.editChunk(chunk, List.of(), ids, Map.of()));
        // Replacing an existing ID is a single graph edit, including when its footprint moves.
        replacements.forEach((chunk, edges) -> sink.editChunk(chunk, edges, Set.of(), Map.of()));
    }
}
