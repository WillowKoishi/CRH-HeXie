package willow.train.hexie.consist.sync;

import static willow.train.hexie.base.network.PacketIO.readCell;
import static willow.train.hexie.base.network.PacketIO.readString;
import static willow.train.hexie.base.network.PacketIO.readUuid;
import static willow.train.hexie.base.network.PacketIO.requireBounded;
import static willow.train.hexie.base.network.PacketIO.requireEncodeCount;
import static willow.train.hexie.base.network.PacketIO.writeCell;
import static willow.train.hexie.base.network.PacketIO.writeString;
import static willow.train.hexie.base.network.PacketIO.writeUuid;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.network.StreamPacketCodec;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.SyncMessage.Body;
import willow.train.hexie.consist.sync.SyncMessage.CellChange;
import willow.train.hexie.consist.sync.SyncMessage.CellPatch;
import willow.train.hexie.consist.sync.SyncMessage.Composition;
import willow.train.hexie.consist.sync.SyncMessage.GetBody;
import willow.train.hexie.consist.sync.SyncMessage.Interest;
import willow.train.hexie.track.engine.BoundaryPort;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionPage;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.engine.RegionSnapshot;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.EdgeAttributes;
import willow.train.hexie.track.spi.PortalLink;
import willow.train.hexie.track.spi.StationDirectoryFeed;

/**
 * Pure-Java binary v2 codecs for consist synchronization messages over {@code base.network.NetworkChannel}.
 *
 * <p>Serializes {@link BlockStateData#payload()} strictly via {@link CellPayloadBinaryCodec} with zero SNBT
 * strings and enforces crash-safe pre-allocation bounds on every decode.
 */
public final class ConsistSyncProtocol {
    public static final int FORMAT_V2 = 2;

    public static final int MAX_TRAINS = 4_096;
    public static final int MAX_CARRIAGES_PER_TRAIN = 256;
    public static final int MAX_REMOVED_TRAINS = 4_096;
    public static final int MAX_BODY_BYTES = 16 * 1024 * 1024;
    public static final int MAX_PATCH_CHANGES = 65_536;
    public static final int MAX_PROPERTIES = BodyCells.MAX_PROPERTIES_PER_CELL;
    public static final int MAX_ID_BYTES = 256;
    public static final int MAX_PROPERTY_BYTES = 256;
    private static final BodyCells.BlockStateLimits PATCH_LIMITS =
            new BodyCells.BlockStateLimits(MAX_ID_BYTES, MAX_PROPERTY_BYTES);
    public static final int MAX_REGION_EDGES = 65_536;
    public static final int MAX_REGION_BOUNDARY_PORTS = 65_536;

    private ConsistSyncProtocol() {}

    public static final PacketId INTEREST = PacketId.hexie("consist_interest");
    public static final PacketId COMPOSITION = PacketId.hexie("consist_composition");
    public static final PacketId GET_BODY = PacketId.hexie("consist_get_body");
    public static final PacketId BODY = PacketId.hexie("consist_body");
    public static final PacketId CELL_PATCH = PacketId.hexie("consist_cell_patch");
    public static final PacketId REGION = PacketId.hexie("consist_region");
    public static final PacketId GET_REGION = PacketId.hexie("consist_get_region");
    public static final PacketId L1_MAP_SUBSCRIBE_C2S = PacketId.hexie("track_l1_map_subscribe");
    public static final PacketId L1_MAP_SNAPSHOT_S2C = PacketId.hexie("track_l1_map_snapshot");
    public static final PacketId L1_MAP_TRAINS_S2C = PacketId.hexie("track_l1_map_trains");
    public static final PacketId L1_MAP_FRAME_S2C = PacketId.hexie("track_l1_map_frame");

    /** Channel 3 C2S subscription toggle for L1 macro-network maps and dispatcher views. */
    public record L1MapSubscribeMsg(boolean subscribe, String dimensionId, boolean trainUpdates, boolean framed) {
        public L1MapSubscribeMsg(boolean subscribe, String dimensionId, boolean trainUpdates) {
            this(subscribe, dimensionId, trainUpdates, false);
        }

        public L1MapSubscribeMsg(boolean subscribe, String dimensionId) {
            this(subscribe, dimensionId, false);
        }

        public L1MapSubscribeMsg {
            Objects.requireNonNull(dimensionId, "dimensionId");
            if (!subscribe) trainUpdates = framed = false;
        }
    }

    /** Channel 3 lightweight train marker for L1 system maps. */
    public record L1TrainBlip(UUID trainId, Point3 headPos, double speedMps, boolean derailed) {
        public L1TrainBlip {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(headPos, "headPos");
            if (!Double.isFinite(headPos.x()) || !Double.isFinite(headPos.y()) || !Double.isFinite(headPos.z())) {
                throw new IllegalArgumentException("Non-finite L1TrainBlip headPos");
            }
            if (!Double.isFinite(speedMps)) {
                throw new IllegalArgumentException("Non-finite L1TrainBlip speedMps: " + speedMps);
            }
        }
    }

    /** Replaces all markers on a previously delivered map. An empty list removes the last train. */
    public record L1MapTrainsMsg(String dimensionId, long topologyRevision, List<L1TrainBlip> trains) {
        public L1MapTrainsMsg {
            Objects.requireNonNull(dimensionId, "dimensionId");
            trains = List.copyOf(trains);
        }

        public L1MapSnapshotMsg applyTo(L1MapSnapshotMsg map) {
            if (map == null || topologyRevision != map.topologyRevision()
                    || !dimensionId.equals(map.dimensionId())) return map;
            return new L1MapSnapshotMsg(dimensionId, topologyRevision, map.edges(), map.stations(), trains,
                    map.lines(), map.portalLinks());
        }
    }

    /** Channel 3 S2C snapshot of dimension-wide L1 edges, stations, and live train markers. */
    public record L1MapSnapshotMsg(
            String dimensionId,
            long topologyRevision,
            List<TrackNetwork.L1EdgeSummary> edges,
            List<StationDirectoryFeed.StationAnchor> stations,
            List<L1TrainBlip> trains,
            List<StationDirectoryFeed.LineMetadata> lines,
            List<PortalLink> portalLinks) {
        public L1MapSnapshotMsg(String dimensionId, long topologyRevision, List<TrackNetwork.L1EdgeSummary> edges,
                                List<StationDirectoryFeed.StationAnchor> stations, List<L1TrainBlip> trains) {
            this(dimensionId, topologyRevision, edges, stations, trains, List.of(), List.of());
        }

        public L1MapSnapshotMsg {
            Objects.requireNonNull(dimensionId, "dimensionId");
            edges = List.copyOf(edges);
            stations = List.copyOf(stations);
            lines = List.copyOf(lines);
            portalLinks = List.copyOf(portalLinks);
            trains = List.copyOf(trains);
        }
    }

    /** Referenced edges are omitted from the inline geometry and resolved before applying a page. */
    public sealed interface RegionMsg {
        RegionKey key();
        default Map<Long, Long> references() { return Map.of(); }
        default Map<Long, EdgeGeometry> geometry() { return Map.of(); }

        record Snapshot(RegionSnapshot page, boolean subscribe, Map<Long, Long> references) implements RegionMsg {
            public Snapshot(RegionSnapshot page, boolean subscribe) {
                this(page, subscribe, Map.of());
            }
            public Snapshot {
                Objects.requireNonNull(page, "page");
                references = Map.copyOf(references);
            }
            @Override public RegionKey key() { return page.page().key(); }
            @Override public Map<Long, EdgeGeometry> geometry() { return page.edges(); }
        }

        record Delta(RegionPatch patch, Map<Long, Long> references) implements RegionMsg {
            public Delta(RegionPatch patch) { this(patch, Map.of()); }
            public Delta {
                Objects.requireNonNull(patch, "patch");
                references = Map.copyOf(references);
            }
            @Override public RegionKey key() { return patch.key(); }
            @Override public Map<Long, EdgeGeometry> geometry() { return patch.changed(); }
        }

        record Fragment(RegionKey key, int offset, boolean last, byte[] data) implements RegionMsg {}

        record Leave(RegionKey key) implements RegionMsg {
            public Leave {
                Objects.requireNonNull(key, "key");
            }
        }
    }

    public static final PacketCodec<Interest> INTEREST_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, Interest msg) throws IOException {
            writeUuid(out, msg.carriageId());
            out.writeLong(msg.interestSeq());
            out.writeBoolean(msg.tracking());
        }

        @Override
        protected Interest read(DataInputStream in) throws IOException {
            return new Interest(readUuid(in), in.readLong(), in.readBoolean());
        }
    };

    public static final PacketCodec<Composition> COMPOSITION_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, Composition msg) throws IOException {
            requireEncodeCount(msg.changed().size(), MAX_TRAINS, "changedCount");
            requireEncodeCount(msg.removed().size(), MAX_REMOVED_TRAINS, "removedCount");
            out.writeLong(msg.compositionRevision());
            out.writeInt(msg.changed().size());
            for (TrainComposition tc : msg.changed()) {
                writeUuid(out, tc.trainId());
                int n = tc.orderedCarriages().size();
                requireEncodeCount(n, MAX_CARRIAGES_PER_TRAIN, "carriageCount");
                out.writeInt(n);
                for (int i = 0; i < n; i++) {
                    writeUuid(out, tc.orderedCarriages().get(i));
                    out.writeBoolean(tc.reversed().get(i));
                    out.writeLong(tc.contentRevisions().get(i));
                }
            }
            out.writeInt(msg.removed().size());
            for (UUID id : msg.removed()) writeUuid(out, id);
        }

        @Override
        protected Composition read(DataInputStream in) throws IOException {
            long rev = in.readLong();
            int changedCount = requireBounded(in.readInt(), MAX_TRAINS, "changedCount");
            List<TrainComposition> changed = new ArrayList<>(Math.min(changedCount, 64));
            for (int i = 0; i < changedCount; i++) {
                UUID trainId = readUuid(in);
                int n = requireBounded(in.readInt(), MAX_CARRIAGES_PER_TRAIN, "carriageCount");
                List<UUID> cars = new ArrayList<>(Math.min(n, 32));
                List<Boolean> reversed = new ArrayList<>(Math.min(n, 32));
                List<Long> revs = new ArrayList<>(Math.min(n, 32));
                for (int j = 0; j < n; j++) {
                    cars.add(readUuid(in));
                    reversed.add(in.readBoolean());
                    revs.add(in.readLong());
                }
                changed.add(new TrainComposition(trainId, cars, reversed, revs));
            }
            int removedCount = requireBounded(in.readInt(), MAX_REMOVED_TRAINS, "removedCount");
            List<UUID> removed = new ArrayList<>(Math.min(removedCount, 64));
            for (int i = 0; i < removedCount; i++) removed.add(readUuid(in));
            return new Composition(rev, changed, removed);
        }
    };

    public static final PacketCodec<GetBody> GET_BODY_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, GetBody msg) throws IOException {
            writeUuid(out, msg.carriageId());
            out.writeLong(msg.interestSeq());
            out.writeLong(msg.haveContentRevision());
        }

        @Override
        protected GetBody read(DataInputStream in) throws IOException {
            return new GetBody(readUuid(in), in.readLong(), in.readLong());
        }
    };

    public static final PacketCodec<Body> BODY_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, Body msg) throws IOException {
            byte[] cells = msg.cells();
            requireEncodeCount(cells.length, MAX_BODY_BYTES, "bodyCellBytes");
            writeUuid(out, msg.carriageId());
            out.writeLong(msg.interestSeq());
            out.writeLong(msg.contentRevision());
            out.writeInt(cells.length);
            out.write(cells);
        }

        @Override
        protected Body read(DataInputStream in) throws IOException {
            UUID id = readUuid(in);
            long seq = in.readLong();
            long rev = in.readLong();
            int len = in.readInt();
            if (len < 0 || len > MAX_BODY_BYTES || len > in.available()) {
                throw new EOFException("Invalid cell byte length: " + len);
            }
            byte[] cellBytes = new byte[len];
            in.readFully(cellBytes);
            return new Body(id, seq, rev, cellBytes);
        }
    };

    static boolean fitsCellPatch(List<CellChange> changes) {
        if (changes.size() > MAX_PATCH_CHANGES) return false;
        for (CellChange change : changes) {
            if (change.block().isPresent() && !PATCH_LIMITS.fits(change.block().get())) return false;
        }
        return true;
    }

    public static final PacketCodec<CellPatch> CELL_PATCH_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, CellPatch msg) throws IOException {
            requireEncodeCount(msg.changes().size(), MAX_PATCH_CHANGES, "changeCount");
            out.writeByte(FORMAT_V2);
            writeUuid(out, msg.carriageId());
            out.writeLong(msg.interestSeq());
            out.writeLong(msg.baseRevision());
            out.writeLong(msg.newRevision());
            out.writeInt(msg.changes().size());
            for (CellChange c : msg.changes()) {
                writeCell(out, c.cell());
                out.writeBoolean(c.block().isPresent());
                if (c.block().isPresent()) {
                    BodyCells.writeBlockState(out, c.block().get(), PATCH_LIMITS);
                }
            }
        }

        @Override
        protected CellPatch read(DataInputStream in) throws IOException {
            int version = in.readUnsignedByte();
            if (version != FORMAT_V2) {
                throw new IOException("Unsupported CellPatch format version: " + version);
            }
            UUID id = readUuid(in);
            long seq = in.readLong();
            long base = in.readLong();
            long next = in.readLong();
            if (next <= base) {
                throw new IOException("CellPatch content revision must advance: " + base + " -> " + next);
            }
            int count = requireBounded(in.readInt(), MAX_PATCH_CHANGES, "changeCount");
            List<CellChange> changes = new ArrayList<>(Math.min(count, 64));
            for (int i = 0; i < count; i++) {
                Cell cell = readCell(in);
                Optional<BlockStateData> block = in.readBoolean()
                        ? Optional.of(BodyCells.readBlockState(in, PATCH_LIMITS))
                        : Optional.empty();
                changes.add(new CellChange(cell, block));
            }
            return new CellPatch(id, seq, base, next, changes);
        }
    };

    public static final PacketCodec<RegionKey> GET_REGION_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, RegionKey msg) throws IOException {
            writeRegionKey(out, msg);
        }

        @Override
        protected RegionKey read(DataInputStream in) throws IOException {
            return readRegionKey(in);
        }
    };

    public static final PacketCodec<RegionMsg> REGION_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, RegionMsg msg) throws IOException {
            out.writeByte(FORMAT_V2);
            if (msg instanceof RegionMsg.Snapshot s) {
                out.writeByte(s.references().isEmpty() ? 0 : 3);
                RegionPage page = s.page().page();
                out.writeBoolean(s.subscribe());
                writeRegionKey(out, page.key());
                out.writeLong(page.regionRevision());
                requireEncodeCount(page.edgeIds().size(), MAX_REGION_EDGES, "edgeIdCount");
                out.writeInt(page.edgeIds().size());
                for (long edgeId : page.edgeIds()) out.writeLong(edgeId);
                writeBoundaryPortList(out, page.boundary());
                writeEdgeMap(out, s.page().edges());
                if (!s.references().isEmpty()) writeReferences(out, s.references());
            } else if (msg instanceof RegionMsg.Delta d) {
                out.writeByte(d.references().isEmpty() ? 1 : 4);
                RegionPatch p = d.patch();
                writeRegionKey(out, p.key());
                out.writeLong(p.baseRevision());
                out.writeLong(p.newRevision());
                writeEdgeMap(out, p.changed());
                requireEncodeCount(p.removed().size(), MAX_REGION_EDGES, "removedEdgeCount");
                out.writeInt(p.removed().size());
                for (long removedId : p.removed()) out.writeLong(removedId);
                out.writeBoolean(p.boundary().isPresent());
                if (p.boundary().isPresent()) {
                    writeBoundaryPortList(out, p.boundary().get());
                }
                if (!d.references().isEmpty()) writeReferences(out, d.references());
            } else if (msg instanceof RegionMsg.Fragment f) {
                out.writeByte(5);
                writeRegionKey(out, f.key());
                out.writeInt(f.offset());
                out.writeBoolean(f.last());
                out.write(f.data());
            } else if (msg instanceof RegionMsg.Leave l) {
                out.writeByte(2);
                writeRegionKey(out, l.key());
            } else {
                throw new IOException("Unsupported RegionMsg type: " + msg.getClass().getName());
            }
        }

        @Override
        protected RegionMsg read(DataInputStream in) throws IOException {
            int version = in.readUnsignedByte();
            if (version != FORMAT_V2) {
                throw new IOException("Unsupported RegionMsg format version: " + version);
            }
            int tag = in.readUnsignedByte();
            return switch (tag) {
                case 0, 3 -> {
                    boolean subscribe = in.readBoolean();
                    RegionKey key = readRegionKey(in);
                    long regionRev = in.readLong();
                    int edgeIdCount = requireBounded(in.readInt(), MAX_REGION_EDGES, "edgeIdCount");
                    List<Long> edgeIds = new ArrayList<>(Math.min(edgeIdCount, 64));
                    for (int i = 0; i < edgeIdCount; i++) edgeIds.add(in.readLong());
                    List<BoundaryPort> boundary = readBoundaryPortList(in);
                    Map<Long, EdgeGeometry> edges = readEdgeMap(in);
                    RegionPage page = new RegionPage(key, regionRev, edgeIds, boundary);
                    yield new RegionMsg.Snapshot(new RegionSnapshot(page, edges), subscribe,
                            tag == 3 ? readReferences(in, edges.size()) : Map.of());
                }
                case 1, 4 -> {
                    RegionKey key = readRegionKey(in);
                    long baseRev = in.readLong();
                    long newRev = in.readLong();
                    if (newRev <= baseRev) {
                        throw new IOException("RegionPatch revision must advance: " + baseRev + " -> " + newRev);
                    }
                    Map<Long, EdgeGeometry> changed = readEdgeMap(in);
                    int removedCount = requireBounded(in.readInt(), MAX_REGION_EDGES, "removedEdgeCount");
                    Set<Long> removed = new LinkedHashSet<>(Math.min(removedCount, 64));
                    for (int i = 0; i < removedCount; i++) removed.add(in.readLong());
                    Optional<List<BoundaryPort>> boundary = in.readBoolean()
                            ? Optional.of(readBoundaryPortList(in))
                            : Optional.empty();
                    yield new RegionMsg.Delta(new RegionPatch(key, baseRev, newRev, changed, removed, boundary),
                            tag == 4 ? readReferences(in, changed.size()) : Map.of());
                }
                case 2 -> new RegionMsg.Leave(readRegionKey(in));
                case 5 -> new RegionMsg.Fragment(readRegionKey(in), in.readInt(), in.readBoolean(), in.readAllBytes());
                default -> throw new IOException("Unknown RegionMsg tag: " + tag);
            };
        }
    };

    public static final PacketCodec<L1MapSubscribeMsg> L1_MAP_SUBSCRIBE_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, L1MapSubscribeMsg msg) throws IOException {
            out.writeByte(FORMAT_V2);
            // The low bit stays compatible with the original boolean subscription.
            out.writeByte(msg.subscribe() ? 1 | (msg.trainUpdates() ? 2 : 0) | (msg.framed() ? 4 : 0) : 0);
            writeString(out, msg.dimensionId(), MAX_ID_BYTES);
        }

        @Override
        protected L1MapSubscribeMsg read(DataInputStream in) throws IOException {
            int version = in.readUnsignedByte();
            if (version != FORMAT_V2) {
                throw new IOException("Unsupported L1MapSubscribeMsg format version: " + version);
            }
            int flags = in.readUnsignedByte();
            String dimensionId = readString(in, MAX_ID_BYTES);
            return new L1MapSubscribeMsg((flags & 1) != 0, dimensionId, (flags & 2) != 0, (flags & 4) != 0);
        }
    };

    public static final PacketCodec<L1MapSnapshotMsg> L1_MAP_SNAPSHOT_CODEC = new StreamPacketCodec<>("consist sync packet") {
        @Override
        protected void write(DataOutputStream out, L1MapSnapshotMsg msg) throws IOException {
            out.writeByte(FORMAT_V2);
            writeString(out, msg.dimensionId(), MAX_ID_BYTES);
            out.writeLong(msg.topologyRevision());

            out.writeInt(msg.edges().size());
            for (TrackNetwork.L1EdgeSummary edge : msg.edges()) {
                writeL1EdgeSummary(out, edge);
            }

            out.writeInt(msg.stations().size());
            for (StationDirectoryFeed.StationAnchor station : msg.stations()) {
                writeStationAnchor(out, station);
            }

            writeL1Trains(out, msg.trains());
        }

        @Override
        protected L1MapSnapshotMsg read(DataInputStream in) throws IOException {
            int version = in.readUnsignedByte();
            if (version != FORMAT_V2) {
                throw new IOException("Unsupported L1MapSnapshotMsg format version: " + version);
            }
            String dimensionId = readString(in, MAX_ID_BYTES);
            long topologyRev = in.readLong();

            int edgeCount = requireBounded(in.readInt(), in.available(), "l1EdgeCount");
            List<TrackNetwork.L1EdgeSummary> edges = new ArrayList<>(Math.min(edgeCount, 64));
            for (int i = 0; i < edgeCount; i++) {
                edges.add(readL1EdgeSummary(in));
            }

            int stationCount = requireBounded(in.readInt(), in.available(), "l1StationCount");
            List<StationDirectoryFeed.StationAnchor> stations = new ArrayList<>(Math.min(stationCount, 64));
            for (int i = 0; i < stationCount; i++) {
                stations.add(readStationAnchor(in));
            }

            return new L1MapSnapshotMsg(dimensionId, topologyRev, edges, stations, readL1Trains(in));
        }
    };

    public static final PacketCodec<L1MapTrainsMsg> L1_MAP_TRAINS_CODEC = new StreamPacketCodec<>("L1 map trains") {
        @Override
        protected void write(DataOutputStream out, L1MapTrainsMsg msg) throws IOException {
            out.writeByte(FORMAT_V2);
            writeString(out, msg.dimensionId(), MAX_ID_BYTES);
            out.writeLong(msg.topologyRevision());
            writeL1Trains(out, msg.trains());
        }

        @Override
        protected L1MapTrainsMsg read(DataInputStream in) throws IOException {
            if (in.readUnsignedByte() != FORMAT_V2) throw new IOException("Unsupported L1 train marker format");
            return new L1MapTrainsMsg(readString(in, MAX_ID_BYTES), in.readLong(), readL1Trains(in));
        }
    };

    static void writeL1Trains(DataOutputStream out, List<L1TrainBlip> trains) throws IOException {
        out.writeInt(trains.size());
        for (L1TrainBlip train : trains) {
            writeUuid(out, train.trainId());
            writePoint3(out, train.headPos());
            out.writeDouble(train.speedMps());
            out.writeBoolean(train.derailed());
        }
    }

    static List<L1TrainBlip> readL1Trains(DataInputStream in) throws IOException {
        int trainCount = requireBounded(in.readInt(), in.available(), "l1TrainCount");
        List<L1TrainBlip> trains = new ArrayList<>(Math.min(trainCount, 64));
        for (int i = 0; i < trainCount; i++) {
            UUID trainId = readUuid(in);
            Point3 headPos = readPoint3(in);
            double speedMps = in.readDouble();
            if (!Double.isFinite(speedMps)) {
                throw new IOException("Non-finite L1TrainBlip speedMps: " + speedMps);
            }
            boolean derailed = in.readBoolean();
            trains.add(new L1TrainBlip(trainId, headPos, speedMps, derailed));
        }
        return trains;
    }

    private static void writeRegionKey(DataOutputStream out, RegionKey key) throws IOException {
        Objects.requireNonNull(key, "key");
        Id dim = Objects.requireNonNull(key.dimensionId(), "dimensionId");
        writeString(out, dim.namespace(), MAX_ID_BYTES);
        writeString(out, dim.path(), MAX_ID_BYTES);
        out.writeLong(key.networkId());
        out.writeInt(key.regionX());
        out.writeInt(key.regionZ());
    }

    private static RegionKey readRegionKey(DataInputStream in) throws IOException {
        Id dim = new Id(readString(in, MAX_ID_BYTES), readString(in, MAX_ID_BYTES));
        return new RegionKey(dim, in.readLong(), in.readInt(), in.readInt());
    }

    private static void writeBoundaryPortList(DataOutputStream out, List<BoundaryPort> ports) throws IOException {
        requireEncodeCount(ports.size(), MAX_REGION_BOUNDARY_PORTS, "boundaryPortCount");
        out.writeInt(ports.size());
        for (BoundaryPort port : ports) {
            Objects.requireNonNull(port, "port");
            out.writeLong(port.nodeId());
            writeRegionKey(out, port.neighbor());
        }
    }

    private static List<BoundaryPort> readBoundaryPortList(DataInputStream in) throws IOException {
        int count = requireBounded(in.readInt(), MAX_REGION_BOUNDARY_PORTS, "boundaryPortCount");
        List<BoundaryPort> ports = new ArrayList<>(Math.min(count, 64));
        for (int i = 0; i < count; i++) {
            ports.add(new BoundaryPort(in.readLong(), readRegionKey(in)));
        }
        return ports;
    }

    private static void writeReferences(DataOutputStream out, Map<Long, Long> refs) throws IOException {
        requireEncodeCount(refs.size(), MAX_REGION_EDGES, "referenceCount");
        out.writeInt(refs.size());
        for (var entry : refs.entrySet()) {
            out.writeLong(entry.getKey());
            out.writeLong(entry.getValue());
        }
    }

    private static Map<Long, Long> readReferences(DataInputStream in, int inline) throws IOException {
        int count = requireBounded(in.readInt(), MAX_REGION_EDGES - inline, "referenceCount");
        Map<Long, Long> refs = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) refs.put(in.readLong(), in.readLong());
        return refs;
    }

    private static void writeEdgeMap(DataOutputStream out, Map<Long, EdgeGeometry> edges) throws IOException {
        requireEncodeCount(edges.size(), MAX_REGION_EDGES, "regionEdgeCount");
        out.writeInt(edges.size());
        for (var entry : edges.entrySet()) {
            out.writeLong(Objects.requireNonNull(entry.getKey(), "edgeId"));
            writeEdgeGeometry(out, Objects.requireNonNull(entry.getValue(), "edgeGeometry"));
        }
    }

    private static Map<Long, EdgeGeometry> readEdgeMap(DataInputStream in) throws IOException {
        int count = requireBounded(in.readInt(), MAX_REGION_EDGES, "regionEdgeCount");
        Map<Long, EdgeGeometry> edges = new LinkedHashMap<>(Math.min(count, 64));
        for (int i = 0; i < count; i++) {
            long id = in.readLong();
            EdgeGeometry geom = readEdgeGeometry(in);
            edges.put(id, geom);
        }
        return edges;
    }

    public static void writeEdgeGeometry(DataOutputStream out, EdgeGeometry edge) throws IOException {
        out.writeLong(edge.edgeId());
        out.writeLong(edge.fromNode());
        out.writeLong(edge.toNode());
        out.writeLong(edge.geometryRevision());
        List<Point3> samples = edge.samples();
        out.writeInt(samples.size());
        for (Point3 p : samples) {
            out.writeDouble(p.x());
            out.writeDouble(p.y());
            out.writeDouble(p.z());
        }
        List<Float> rollRad = edge.rollRad();
        out.writeInt(rollRad.size());
        for (float r : rollRad) {
            out.writeFloat(r);
        }
    }

    public static EdgeGeometry readEdgeGeometry(DataInputStream in) throws IOException {
        long edgeId = in.readLong();
        long fromNode = in.readLong();
        long toNode = in.readLong();
        long geomRev = in.readLong();
        int sampleCount = requireBounded(in.readInt(), in.available() / (3 * Double.BYTES), "edgeSampleCount");
        if (sampleCount < 2) {
            throw new IOException("EdgeGeometry needs at least two samples: " + sampleCount);
        }
        List<Point3> samples = new ArrayList<>(sampleCount);
        for (int i = 0; i < sampleCount; i++) {
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IOException("Non-finite EdgeGeometry sample Point3: (" + x + ", " + y + ", " + z + ")");
            }
            samples.add(new Point3(x, y, z));
        }
        int rollCount = requireBounded(in.readInt(), in.available() / Float.BYTES, "edgeRollCount");
        if (rollCount != 0 && rollCount != sampleCount) {
            throw new IOException("EdgeGeometry rollRad count (" + rollCount
                    + ") must be 0 or match sampleCount (" + sampleCount + ")");
        }
        List<Float> rollRad;
        if (rollCount == 0) {
            rollRad = List.of();
        } else {
            rollRad = new ArrayList<>(Math.min(rollCount, 64));
            for (int i = 0; i < rollCount; i++) {
                float r = in.readFloat();
                if (!Float.isFinite(r)) {
                    throw new IOException("Non-finite EdgeGeometry rollRad: " + r);
                }
                rollRad.add(r);
            }
        }
        return new EdgeGeometry(edgeId, fromNode, toNode, geomRev, samples, rollRad);
    }

    static void writeL1EdgeSummary(DataOutputStream out, TrackNetwork.L1EdgeSummary edge) throws IOException {
        Objects.requireNonNull(edge, "edge");
        out.writeLong(edge.edgeId());
        out.writeLong(edge.fromNode());
        out.writeLong(edge.toNode());
        if (!Double.isFinite(edge.lengthM()) || edge.lengthM() < 0.0) {
            throw new IOException("Invalid L1EdgeSummary lengthM: " + edge.lengthM());
        }
        out.writeDouble(edge.lengthM());
        writePoint3(out, Objects.requireNonNull(edge.startPos(), "startPos"));
        writePoint3(out, Objects.requireNonNull(edge.endPos(), "endPos"));
        writeEdgeAttributes(out, edge.attributes() == null ? EdgeAttributes.DEFAULT : edge.attributes());
    }

    static TrackNetwork.L1EdgeSummary readL1EdgeSummary(DataInputStream in) throws IOException {
        long edgeId = in.readLong();
        long fromNode = in.readLong();
        long toNode = in.readLong();
        double lengthM = in.readDouble();
        if (!Double.isFinite(lengthM) || lengthM < 0.0) {
            throw new IOException("Invalid L1EdgeSummary lengthM: " + lengthM);
        }
        Point3 startPos = readPoint3(in);
        Point3 endPos = readPoint3(in);
        EdgeAttributes attrs = readEdgeAttributes(in);
        return new TrackNetwork.L1EdgeSummary(edgeId, fromNode, toNode, lengthM, startPos, endPos, attrs);
    }

    private static void writeEdgeAttributes(DataOutputStream out, EdgeAttributes attrs) throws IOException {
        out.writeDouble(attrs.maxSpeedMps());
        out.writeByte(attrs.travelRule().ordinal());
        out.writeByte(attrs.electrification().ordinal());
        out.writeDouble(attrs.overheadWireHeightM());
        out.writeInt(attrs.gaugeMm());
        writeString(out, attrs.lineId(), Integer.MAX_VALUE);
        out.writeInt(attrs.conflictGroupIds().size());
        for (long groupId : attrs.conflictGroupIds()) {
            out.writeLong(groupId);
        }
        out.writeInt(attrs.tags().size());
        for (String tag : attrs.tags()) {
            writeString(out, tag, Integer.MAX_VALUE);
        }
    }

    private static EdgeAttributes readEdgeAttributes(DataInputStream in) throws IOException {
        double maxSpeedMps = in.readDouble();
        if (!Double.isNaN(maxSpeedMps) && (!Double.isFinite(maxSpeedMps) || maxSpeedMps <= 0.0)) {
            throw new IOException("Invalid EdgeAttributes maxSpeedMps: " + maxSpeedMps);
        }
        EdgeAttributes.TravelRule[] rules = EdgeAttributes.TravelRule.values();
        int ruleOrd = in.readUnsignedByte();
        if (ruleOrd >= rules.length) {
            throw new IOException("Invalid EdgeAttributes travelRule ordinal: " + ruleOrd);
        }
        EdgeAttributes.Electrification[] elecs = EdgeAttributes.Electrification.values();
        int elecOrd = in.readUnsignedByte();
        if (elecOrd >= elecs.length) {
            throw new IOException("Invalid EdgeAttributes electrification ordinal: " + elecOrd);
        }
        double wireHeightM = in.readDouble();
        if (!Double.isNaN(wireHeightM) && (!Double.isFinite(wireHeightM) || wireHeightM <= 0.0)) {
            throw new IOException("Invalid EdgeAttributes overheadWireHeightM: " + wireHeightM);
        }
        int gaugeMm = in.readInt();
        if (gaugeMm <= 0) {
            throw new IOException("Invalid EdgeAttributes gaugeMm: " + gaugeMm);
        }
        String lineId = readString(in, in.available());
        int conflictCount = requireBounded(in.readInt(), in.available(), "conflictGroupCount");
        Set<Long> conflictGroups = new LinkedHashSet<>(Math.min(conflictCount, 16));
        for (int i = 0; i < conflictCount; i++) {
            conflictGroups.add(in.readLong());
        }
        int tagCount = requireBounded(in.readInt(), in.available(), "edgeTagCount");
        Set<String> tags = new LinkedHashSet<>(Math.min(tagCount, 16));
        for (int i = 0; i < tagCount; i++) {
            tags.add(readString(in, in.available()));
        }
        return new EdgeAttributes(maxSpeedMps, rules[ruleOrd], elecs[elecOrd], wireHeightM,
                gaugeMm, lineId, conflictGroups, tags);
    }

    static void writeStationAnchor(DataOutputStream out, StationDirectoryFeed.StationAnchor s)
            throws IOException {
        Objects.requireNonNull(s, "stationAnchor");
        writeString(out, s.stationId(), Integer.MAX_VALUE);
        writeString(out, s.displayName(), Integer.MAX_VALUE);
        writeString(out, s.platformId(), Integer.MAX_VALUE);
        out.writeInt(s.lineIds().size());
        for (String lineId : s.lineIds()) {
            writeString(out, lineId, Integer.MAX_VALUE);
        }
        out.writeLong(s.edgeId());
        out.writeDouble(s.startS());
        out.writeDouble(s.endS());
        out.writeDouble(s.stopMarkerS());
        out.writeByte(s.facing().ordinal());
        out.writeByte(s.doorSide().ordinal());
    }

    static StationDirectoryFeed.StationAnchor readStationAnchor(DataInputStream in) throws IOException {
        String stationId = readString(in, in.available());
        String displayName = readString(in, in.available());
        String platformId = readString(in, in.available());
        int lineCount = requireBounded(in.readInt(), in.available(), "stationLineIdCount");
        Set<String> lineIds = new LinkedHashSet<>(Math.min(lineCount, 16));
        for (int i = 0; i < lineCount; i++) {
            lineIds.add(readString(in, in.available()));
        }
        long edgeId = in.readLong();
        double startS = in.readDouble();
        double endS = in.readDouble();
        double stopMarkerS = in.readDouble();
        if (!Double.isFinite(startS) || startS < 0.0
                || !Double.isFinite(endS) || endS < 0.0
                || !Double.isFinite(stopMarkerS) || stopMarkerS < 0.0) {
            throw new IOException("Invalid StationAnchor arc-length bounds");
        }
        Direction[] dirs = Direction.values();
        int dirOrd = in.readUnsignedByte();
        if (dirOrd >= dirs.length) {
            throw new IOException("Invalid StationAnchor facing ordinal: " + dirOrd);
        }
        StationDirectoryFeed.DoorSide[] sides = StationDirectoryFeed.DoorSide.values();
        int sideOrd = in.readUnsignedByte();
        if (sideOrd >= sides.length) {
            throw new IOException("Invalid StationAnchor doorSide ordinal: " + sideOrd);
        }
        return new StationDirectoryFeed.StationAnchor(
                stationId, displayName, platformId, lineIds, edgeId, startS, endS, stopMarkerS,
                dirs[dirOrd], sides[sideOrd]);
    }

    static void writePoint3(DataOutputStream out, Point3 p) throws IOException {
        out.writeDouble(p.x());
        out.writeDouble(p.y());
        out.writeDouble(p.z());
    }

    static Point3 readPoint3(DataInputStream in) throws IOException {
        double x = in.readDouble();
        double y = in.readDouble();
        double z = in.readDouble();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IOException("Non-finite Point3: (" + x + ", " + y + ", " + z + ")");
        }
        return new Point3(x, y, z);
    }
}
