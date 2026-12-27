package willow.train.hexie.builder.carrier;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.graph.GraphTrackGeometry;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;

/** The server selects the branch. Clients replay its ordered geometry, including repeated laps and cant. */
public final class DeploymentRoute {
    private DeploymentRoute() {}

    public static long signature(TrackNetwork network, TrackNetwork.ConnectedRoute path) {
        long value = 1;
        for (var edge : path.edges()) {
            value = 31 * value + edge.edgeId();
            value = 31 * value + edge.direction().ordinal();
            value = 31 * value + network.graph().geometry(edge.edgeId()).geometryRevision();
        }
        return value == 0 ? 1 : value;
    }

    public static void write(DataOutputStream out, TrackNetwork network, TrackNetwork.ConnectedRoute path)
            throws IOException {
        Map<Long, Integer> seen = new HashMap<>();
        out.writeInt(path.edges().size());
        for (var edge : path.edges()) {
            out.writeBoolean(edge.direction() == Direction.BACKWARD);
            Integer index = seen.putIfAbsent(edge.edgeId(), seen.size());
            out.writeInt(index == null ? -1 : index);
            if (index == null) {
                ConsistSyncProtocol.writeEdgeGeometry(out, network.graph().geometry(edge.edgeId()));
            }
        }
    }

    public static TrackRoute read(DataInputStream in, ArcLengthTable.Cache tables) throws IOException {
        int count = in.readInt();
        // A directed segment needs at least the direction and an index, even for a repeated edge.
        if (count < 1 || count > in.available() / (1 + Integer.BYTES)) {
            throw new IOException("Invalid route size: " + count);
        }
        var unique = new ArrayList<GraphTrackGeometry>();
        var segments = new ArrayList<TrackRoute.DirectedSegment>(Math.min(count, 64));
        for (int i = 0; i < count; i++) {
            boolean reverse = in.readBoolean();
            int index = in.readInt();
            if (index == -1) {
                EdgeGeometry geometry = ConsistSyncProtocol.readEdgeGeometry(in);
                index = unique.size();
                unique.add(new GraphTrackGeometry(tables.get(geometry)));
            } else if (index < 0 || index >= unique.size()) {
                throw new IOException("Invalid route edge index");
            }
            segments.add(new TrackRoute.DirectedSegment(unique.get(index), reverse));
        }
        return TrackRoute.directed(segments);
    }
}
