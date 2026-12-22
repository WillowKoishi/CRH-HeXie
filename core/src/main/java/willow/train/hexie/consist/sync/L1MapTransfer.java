package willow.train.hexie.consist.sync;

import static willow.train.hexie.base.network.PacketIO.readString;
import static willow.train.hexie.base.network.PacketIO.readUuid;
import static willow.train.hexie.base.network.PacketIO.requireBounded;
import static willow.train.hexie.base.network.PacketIO.writeString;
import static willow.train.hexie.base.network.PacketIO.writeUuid;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.readL1EdgeSummary;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.readL1Trains;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.readPoint3;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.readStationAnchor;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.writeL1EdgeSummary;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.writeL1Trains;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.writePoint3;
import static willow.train.hexie.consist.sync.ConsistSyncProtocol.writeStationAnchor;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.network.PacketFrames;
import willow.train.hexie.consist.sync.ConsistSyncProtocol.L1MapSnapshotMsg;
import willow.train.hexie.consist.sync.ConsistSyncProtocol.L1MapTrainsMsg;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackNetwork.L1Changes;
import willow.train.hexie.track.graph.TrackNetwork.L1EdgeSummary;
import willow.train.hexie.track.spi.PortalLink;
import willow.train.hexie.track.spi.StationDirectoryFeed.LineMetadata;
import willow.train.hexie.track.spi.StationDirectoryFeed.StationAnchor;

/** Framed system maps. A delta names the affected edges and replaces only changed directories. */
public final class L1MapTransfer {
    private static final int FULL = 1, STATIONS = 2, LINES = 4, PORTALS = 8;

    private L1MapTransfer() {}

    public static List<byte[]> snapshot(TrackNetwork net, L1MapTrainsMsg frame) {
        return encode(net, frame, null);
    }

    public static List<byte[]> changes(TrackNetwork net, L1MapTrainsMsg frame, L1Changes edits) {
        return encode(net, frame, edits.full() ? null : edits);
    }

    public static List<byte[]> markers(L1MapTrainsMsg frame) {
        return PacketFrames.encode(out -> {
            header(out, frame, 0);
            out.writeInt(0);
            writeL1Trains(out, frame.trains());
        });
    }

    private static void header(DataOutputStream out, L1MapTrainsMsg frame, int flags) throws IOException {
        out.writeByte(flags);
        writeString(out, frame.dimensionId(), Integer.MAX_VALUE);
        out.writeLong(frame.topologyRevision());
    }

    private static List<byte[]> encode(TrackNetwork net, L1MapTrainsMsg frame, L1Changes edits) {
        return PacketFrames.encode(out -> {
            int flags = edits == null ? FULL | STATIONS | LINES | PORTALS :
                    (edits.stations() ? STATIONS : 0) | (edits.lines() ? LINES : 0) | (edits.portals() ? PORTALS : 0);
            header(out, frame, flags);
            if (edits == null) {
                var edges = net.l1TopologySummary();
                out.writeInt(edges.size());
                for (var edge : edges) writeEdge(out, edge);
            } else {
                var ids = edits.edges();
                out.writeInt(ids.size());
                for (long id : ids) {
                    boolean present = net.hasEdge(id);
                    out.writeBoolean(present);
                    if (present) writeEdge(out, net.l1EdgeSummary(id));
                    else out.writeLong(id);
                }
            }
            if ((flags & STATIONS) != 0) {
                Collection<StationAnchor> stations = net.allStations();
                out.writeInt(stations.size());
                for (var station : stations) writeStationAnchor(out, station);
            }
            if ((flags & LINES) != 0) {
                Collection<LineMetadata> lines = net.allLines();
                out.writeInt(lines.size());
                for (var line : lines) {
                    writeString(out, line.lineId(), Integer.MAX_VALUE);
                    writeString(out, line.displayName(), Integer.MAX_VALUE);
                    out.writeInt(line.colorArgb());
                    out.writeBoolean(line.loop());
                    out.writeInt(line.orderedStationIds().size());
                    for (String stop : line.orderedStationIds()) writeString(out, stop, Integer.MAX_VALUE);
                }
            }
            if ((flags & PORTALS) != 0) {
                Collection<PortalLink> portals = net.portalLinks();
                out.writeInt(portals.size());
                for (var link : portals) {
                    out.writeLong(link.portalId());
                    writeString(out, link.fromDim().toString(), Integer.MAX_VALUE);
                    out.writeLong(link.fromNode());
                    writeString(out, link.toDim().toString(), Integer.MAX_VALUE);
                    out.writeLong(link.toNode());
                    out.writeBoolean(link.bidirectional());
                }
            }
            writeL1Trains(out, frame.trains());
        });
    }

    private static void writeEdge(DataOutputStream out, L1EdgeSummary edge) throws IOException {
        writeL1EdgeSummary(out, edge);
        List<Point3> points = edge.samples();
        out.writeInt(points.size() - 2);
        for (int i = 1; i < points.size() - 1; i++) writePoint3(out, points.get(i));
        out.writeBoolean(!edge.rollRad().isEmpty());
        for (float cant : edge.rollRad()) out.writeFloat(cant);
        writeExits(out, edge.forwardExits());
        writeExits(out, edge.backwardExits());
        out.writeBoolean(edge.physicalGraph() != null);
        if (edge.physicalGraph() != null) writeUuid(out, edge.physicalGraph());
    }

    private static void writeExits(DataOutputStream out, List<DirectedEdge> exits) throws IOException {
        out.writeInt(exits.size());
        for (var exit : exits) {
            out.writeLong(exit.edgeId());
            out.writeBoolean(exit.direction() == Direction.FORWARD);
        }
    }

    /** A dimension switch may race the tail of a response already on the wire. */
    public static final class Receiver {
        private final PacketFrames.Receiver frames = new PacketFrames.Receiver();
        private String dimension;
        private volatile L1MapSnapshotMsg current;

        public void subscribe(String dimension) {
            this.dimension = dimension;
            current = null;
        }

        public void disconnect() {
            frames.reset();
            subscribe(null);
        }

        public void accept(byte[] payload) {
            var in = frames.accept(payload);
            if (in != null && dimension != null) current = read(in, current, dimension);
        }

        public void snapshot(L1MapSnapshotMsg snapshot) {
            if (dimension != null && (dimension.isEmpty() || dimension.equals(snapshot.dimensionId()))) current = snapshot;
        }

        public void markers(L1MapTrainsMsg markers) {
            current = markers.applyTo(current);
        }

        public L1MapSnapshotMsg current() { return current; }
    }

    private static L1MapSnapshotMsg read(DataInputStream in, L1MapSnapshotMsg current, String requested) {
        try (in) {
            int flags = in.readUnsignedByte();
            String dim = text(in);
            long revision = in.readLong();
            boolean full = (flags & FULL) != 0;
            if (!requested.isEmpty() && !requested.equals(dim)) return current;
            if (!full && (current == null || !dim.equals(current.dimensionId()))) return current;
            List<L1EdgeSummary> edges;
            int count = count(in);
            if (full) {
                edges = new ArrayList<>();
                for (int i = 0; i < count; i++) edges.add(readEdge(in));
            } else if (count == 0) {
                edges = current.edges();
            } else {
                var edits = new LinkedHashMap<Long, L1EdgeSummary>();
                for (int i = 0; i < count; i++) {
                    if (in.readBoolean()) {
                        var edge = readEdge(in);
                        edits.put(edge.edgeId(), edge);
                    } else edits.put(in.readLong(), null);
                }
                edges = new ArrayList<>(current.edges().size());
                for (var old : current.edges()) {
                    long id = old.edgeId();
                    if (!edits.containsKey(id)) edges.add(old);
                    else {
                        var replacement = edits.remove(id);
                        if (replacement != null) edges.add(replacement);
                    }
                }
                for (var added : edits.values()) if (added != null) edges.add(added);
            }
            List<StationAnchor> stations = full ? List.of() : current.stations();
            if ((flags & STATIONS) != 0) {
                stations = new ArrayList<>();
                for (int i = count(in); i > 0; i--) stations.add(readStationAnchor(in));
            }
            List<LineMetadata> lines = full ? List.of() : current.lines();
            if ((flags & LINES) != 0) {
                lines = new ArrayList<>();
                for (int i = count(in); i > 0; i--) {
                    String id = text(in), name = text(in);
                    int argb = in.readInt();
                    boolean loop = in.readBoolean();
                    List<String> stops = new ArrayList<>();
                    for (int j = count(in); j > 0; j--) stops.add(text(in));
                    lines.add(new LineMetadata(id, name, argb, stops, loop));
                }
            }
            List<PortalLink> portals = full ? List.of() : current.portalLinks();
            if ((flags & PORTALS) != 0) {
                portals = new ArrayList<>();
                for (int i = count(in); i > 0; i--) {
                    portals.add(new PortalLink(in.readLong(), Id.parse(text(in)), in.readLong(),
                            Id.parse(text(in)), in.readLong(), in.readBoolean()));
                }
            }
            var trains = readL1Trains(in);
            if (in.available() != 0) throw new IOException("Trailing L1 map bytes");
            return new L1MapSnapshotMsg(dim, revision, edges, stations, trains, lines, portals);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid L1 map update", ex);
        }
    }

    private static String text(DataInputStream in) throws IOException {
        return readString(in, in.available());
    }

    private static int count(DataInputStream in) throws IOException {
        return requireBounded(in.readInt(), in.available(), "L1 item count");
    }

    private static L1EdgeSummary readEdge(DataInputStream in) throws IOException {
        var edge = readL1EdgeSummary(in);
        int interior = count(in);
        List<Point3> points = edge.samples();
        if (interior != 0) {
            points = new ArrayList<>();
            points.add(edge.startPos());
            for (int i = 0; i < interior; i++) points.add(readPoint3(in));
            points.add(edge.endPos());
        }
        List<Float> rolls = List.of();
        if (in.readBoolean()) {
            rolls = new ArrayList<>(points.size());
            for (int i = 0; i < points.size(); i++) rolls.add(in.readFloat());
        }
        var forward = readExits(in);
        var backward = readExits(in);
        UUID owner = in.readBoolean() ? readUuid(in) : null;
        return new L1EdgeSummary(edge.edgeId(), edge.fromNode(), edge.toNode(), edge.lengthM(),
                edge.startPos(), edge.endPos(), edge.attributes(), points, rolls, forward, backward, owner);
    }

    private static List<DirectedEdge> readExits(DataInputStream in) throws IOException {
        int count = count(in);
        if (count == 0) return List.of();
        List<DirectedEdge> exits = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            exits.add(new DirectedEdge(in.readLong(), in.readBoolean() ? Direction.FORWARD : Direction.BACKWARD));
        }
        return exits;
    }
}
