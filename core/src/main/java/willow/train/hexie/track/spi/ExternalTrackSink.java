package willow.train.hexie.track.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.track.engine.BoundaryPort;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.EndState;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.graph.TrackGeometry;

/**
 * Inbound SPI (API-2 / SPI #1) for external railway backends (Create, MTR 4.1, Railx, etc.)
 * to feed physical track topology, attributes, portal links, and geometry changes into HeXie's
 * canonical internal track graph.
 */
public interface ExternalTrackSink {
    RegionKey region(long chunkKey);

    void addEdge(RailwayGraph.TrackEdge edge);

    void loadPage(RegionKey region, long revision, List<BoundaryPort> boundary);

    void setAvailability(RegionKey region, EndState availability);

    void locateSwitch(long nodeId, RegionKey region);

    List<RegionPatch> editChunk(long chunkKey, Collection<RailwayGraph.TrackEdge> replacements,
                                Set<Long> removed, Map<RegionKey, List<BoundaryPort>> boundaries);

    EdgeGeometry measureEdge(long edgeId, long fromNode, long toNode, long revision, TrackGeometry geometry);

    /** Sets backend-neutral edge attributes (speed limit, travel rule, electrification, gauge, conflicts, tags). */
    default void setEdgeAttributes(long edgeId, EdgeAttributes attributes) {}

    /** Returns the edge attributes for {@code edgeId}, or {@link EdgeAttributes#DEFAULT} if none are attached. */
    default EdgeAttributes edgeAttributes(long edgeId) {
        return EdgeAttributes.DEFAULT;
    }

    /** Registers or updates a cross-dimension portal link between two track graph nodes. */
    default void addPortalLink(PortalLink link) {}

    /** Removes a previously registered portal link by its portal ID. */
    default void removePortalLink(long portalId) {}

    /** Returns an unmodifiable view of all currently registered portal links. */
    default Collection<PortalLink> portalLinks() {
        return List.of();
    }
}
