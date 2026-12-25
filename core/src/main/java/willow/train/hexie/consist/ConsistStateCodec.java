package willow.train.hexie.consist;

import static willow.train.hexie.base.network.PacketIO.readEnum;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.BogeyParameters;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.consist.sync.BodyCells;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Pure-Java binary persistence codec ({@code HXCS} v6, reads v4/v5) for Z2 {@link ConsistManager} world SavedData.
 *
 * <p>Persists authoritative consist topology ({@link ConsistTopology#dimensionId()}, canonical
 * un-flipped {@link CarriageDefinition}s with unshifted {@link CarriageDefinition#baseBogeys()},
 * {@link CarriageDefinition#baseCouplings()}, and integer {@link CarriageDefinition#floorHeight()}
 * in {@code 10..30}, {@link ConsistTopology#reversed()}, {@link ConsistTopology#connections()},
 * {@link DerailState}, optional {@link TrackAnchor}, world {@link Pose}, and carriage local cells
 * and anchored attachments via {@link BodyCells} v2 / {@code CellPayloadBinaryCodec} with zero SNBT).
 *
 * <p>Decodes and validates the entire stream atomically before mutating {@link ConsistManager} or
 * {@code outAnchors}, enforcing strict OOM-safe pre-allocation bounds, finite-number checks, and
 * trailing-byte rejection on corrupt payloads.
 */
public final class ConsistStateCodec {
    /** Binary envelope magic ({@code "HXCS"}). */
    public static final int MAGIC = 0x48584353;
    /** Binary format version 6 (v5 + occupied directed track edges in TrackAnchor for exact turnout restoration). */
    public static final int FORMAT_VERSION = 6;

    public static final int MAX_CONSISTS = 4_096;
    public static final int MAX_CARRIAGES_PER_CONSIST = 256;
    public static final int MAX_TOTAL_CARRIAGES = 8_192;
    public static final int MAX_BOGEYS_PER_CARRIAGE = 128;
    public static final int MAX_AXLES_PER_BOGEY = 64;
    public static final int MAX_COUPLERS_PER_CARRIAGE = 128;
    public static final int MAX_ADAPTER_LAYERS = 32;
    public static final int MAX_RENDER_STATE_PROPS = 256;
    public static final int MAX_CONNECTIONS_PER_CONSIST = 1_024;
    public static final int MAX_OCCUPIED_EDGES = 1_024;
    public static final int MAX_ID_BYTES = 512;
    public static final int MAX_PROP_STRING_BYTES = 1_024;
    public static final int MAX_DETAIL_BYTES = 4_096;
    public static final int MAX_TOTAL_CELLS = 2_097_152;
    public static final int MAX_TOTAL_ATTACHMENTS = 524_288;

    private static final int MIN_CONSIST_BYTES = 32;
    private static final int MIN_CARRIAGE_BYTES = 64;
    private static final int MIN_BOGEY_BYTES = 64;
    private static final int MIN_AXLE_BYTES = Double.BYTES;
    private static final int MIN_COUPLER_BYTES = 64;
    private static final int MIN_ADAPTER_ITEM_BYTES = 32;
    private static final int MIN_PROP_ENTRY_BYTES = Integer.BYTES * 2;
    private static final int MIN_DERAILED_POSE_BYTES = 72;
    private static final int MIN_CONNECTION_BYTES = Long.BYTES * 4;
    private static final int MIN_OCCUPIED_EDGE_BYTES = Long.BYTES + 1;

    /** Directed edge entry persisted inside {@link TrackAnchor} to preserve exact turnout branches across reload. */
    public record OccupiedEdge(long edgeId, boolean backward) {}

    /** Saved track anchor enabling exact on-track restoration across world save/reload without teleporting. */
    public record TrackAnchor(
            String dimensionId,
            long edgeId,
            boolean backward,
            double arcOffsetMeters,
            List<OccupiedEdge> occupiedEdges,
            int anchorEdgeIndex) {
        public TrackAnchor {
            dimensionId = (dimensionId == null || dimensionId.isBlank())
                    ? ConsistTopology.DEFAULT_DIMENSION_ID
                    : dimensionId.trim();
            if (!Double.isFinite(arcOffsetMeters)) {
                throw new IllegalArgumentException("Non-finite track anchor arcOffsetMeters: " + arcOffsetMeters);
            }
            occupiedEdges = occupiedEdges == null ? List.of() : List.copyOf(occupiedEdges);
            if (occupiedEdges.isEmpty()) {
                anchorEdgeIndex = -1;
            } else if (anchorEdgeIndex < 0 || anchorEdgeIndex >= occupiedEdges.size()) {
                throw new IllegalArgumentException("Invalid anchorEdgeIndex " + anchorEdgeIndex
                        + " for occupiedEdges size " + occupiedEdges.size());
            }
        }

        public TrackAnchor(String dimensionId, long edgeId, boolean backward, double arcOffsetMeters) {
            this(dimensionId, edgeId, backward, arcOffsetMeters, List.of(), -1);
        }
    }

    private record DecodedConsist(ConsistManager.Registration registration, double speedMps,
                                  double brakingMultiplier, DerailState derailState, TrackAnchor anchor) {
        void install(ConsistManager manager, Map<UUID, TrackAnchor> anchors) {
            UUID trainId = manager.register(registration).trainId();
            manager.updateMotionState(trainId, speedMps, brakingMultiplier, derailState);
            if (anchors != null && anchor != null) anchors.put(trainId, anchor);
        }
    }

    /** A successful save must fit the same world-wide limits as a restore. */
    private static final class Totals {
        private int carriages;
        private int cells;
        private int attachments;

        void addCarriages(int count) throws IOException {
            carriages = add(carriages, count, MAX_TOTAL_CARRIAGES, "carriage");
        }

        void addBody(int cellCount, int attachmentCount) throws IOException {
            cells = add(cells, cellCount, MAX_TOTAL_CELLS, "cell");
            attachments = add(attachments, attachmentCount, MAX_TOTAL_ATTACHMENTS, "attachment");
        }

        private static int add(int current, int count, int limit, String label) throws IOException {
            if (count > limit - current) throw new IOException("Total " + label + " count exceeds limit " + limit);
            return current + count;
        }
    }

    private static final class DecodeBudget {
        final Set<UUID> seenTrainIds = new HashSet<>();
        final Set<UUID> seenCarriageIds = new HashSet<>();
        final Totals totals = new Totals();
    }

    private ConsistStateCodec() {}

    public static byte[] encodeAll(ConsistManager manager) throws IOException {
        return encodeAll(manager, id -> null);
    }

    public static byte[] encodeAll(ConsistManager manager,
                                   Function<UUID, TrackAnchor> anchorLookup) throws IOException {
        Objects.requireNonNull(manager, "manager");
        var consists = manager.allConsists();
        Totals totals = new Totals();
        if (consists.size() > MAX_CONSISTS) {
            throw new IOException("Consist count exceeds limit " + MAX_CONSISTS + ": " + consists.size());
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(consists.size(), 32) * 256 + 16);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeInt(consists.size());
            for (ConsistTopology topo : consists) {
                TrackAnchor anchor = anchorLookup == null ? null : anchorLookup.apply(topo.trainId());
                writeConsist(out, topo, manager, anchor, totals);
            }
        }
        return baos.toByteArray();
    }

    public static void decodeInto(byte[] bytes, ConsistManager manager) throws IOException {
        decodeInto(bytes, manager, null);
    }

    public static void decodeInto(byte[] bytes, ConsistManager manager,
                                  Map<UUID, TrackAnchor> outAnchors) throws IOException {
        decodeInto(bytes, manager, outAnchors, id -> "");
    }

    /** Only v4 had to get its name from separate data. A v5 empty name is authoritative. */
    public static void decodeInto(byte[] bytes, ConsistManager manager, Map<UUID, TrackAnchor> outAnchors,
                                  Function<UUID, String> legacyName) throws IOException {
        Objects.requireNonNull(manager, "manager");
        if (bytes == null || bytes.length == 0) {
            return;
        }
        List<DecodedConsist> decoded;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid ConsistStateCodec magic: 0x" + Integer.toHexString(magic));
            }
            int version = in.readInt();
            if (version != 4 && version != 5 && version != FORMAT_VERSION) {
                throw new IOException("Unsupported ConsistStateCodec version: " + version
                        + " (expected 4, 5, or " + FORMAT_VERSION + ")");
            }
            int count = readBoundedCount(in, 0, MAX_CONSISTS, MIN_CONSIST_BYTES, "consistCount");
            DecodeBudget budget = new DecodeBudget();
            decoded = new ArrayList<>(Math.min(count, 64));
            for (int i = 0; i < count; i++) {
                decoded.add(readConsist(in, budget, version, legacyName));
            }
            if (in.read() != -1) {
                throw new IOException("Trailing bytes after ConsistStateCodec payload");
            }
            // A duplicate in the last entry must also leave the first train and its anchors untouched.
            for (DecodedConsist dc : decoded) manager.requireAvailable(dc.registration());
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid consist state data: " + e.getMessage(), e);
        }
        for (DecodedConsist dc : decoded) dc.install(manager, outAnchors);
    }

    // -------------------------------------------------------------------------
    // Consist envelope
    // -------------------------------------------------------------------------

    private static void writeConsist(DataOutputStream out, ConsistTopology topo, ConsistManager mgr,
                                     TrackAnchor anchor, Totals totals) throws IOException {
        checkDerailedCarriages(topo.trainId(), topo.derailState(), topo.definitions());
        writeUuid(out, topo.trainId());
        writeString(out, topo.dimensionId(), MAX_ID_BYTES, "dimensionId");
        writeString(out, topo.trainName(), TrainName.MAX_UTF8_BYTES, "trainName");
        out.writeByte(topo.kind().ordinal());
        writeFiniteDouble(out, topo.speedMps(), "speedMps");
        writeFiniteDouble(out, topo.readings().brakingMultiplier(), "brakingMultiplier");
        writeDerailState(out, topo.derailState());

        int carCount = topo.orderedCarriages().size();
        if (carCount < 1 || carCount > MAX_CARRIAGES_PER_CONSIST) {
            throw new IOException("Consist carriage count out of bounds: " + carCount);
        }
        totals.addCarriages(carCount);
        out.writeInt(carCount);
        for (int i = 0; i < carCount; i++) {
            UUID carId = topo.orderedCarriages().get(i);
            CarriageDefinition def = topo.definitions().get(carId);
            if (def == null) {
                throw new IOException("Missing CarriageDefinition for carriage " + carId);
            }
            out.writeBoolean(topo.reversed().get(i));
            writeCarriageDef(out, def);
            CarriageBlockSpace space = mgr.blockSpace(carId)
                    .orElseThrow(() -> new IOException("Missing block space for carriage " + carId));
            var cells = space.cells();
            var attachments = space.anchoredAttachments();
            totals.addBody(cells.size(), attachments.size());
            writePose(out, space.worldPose());
            BodyCells.writeCells(out, cells);
            BodyCells.writeAnchoredAttachments(out, attachments);
        }

        List<CouplingConnection> connections = topo.connections();
        if (connections.size() > MAX_CONNECTIONS_PER_CONSIST) {
            throw new IOException("Consist connection count exceeds limit "
                    + MAX_CONNECTIONS_PER_CONSIST + ": " + connections.size());
        }
        out.writeInt(connections.size());
        for (CouplingConnection conn : connections) {
            writeUuid(out, conn.first());
            writeUuid(out, conn.second());
        }

        out.writeBoolean(anchor != null);
        if (anchor != null) {
            writeString(out, anchor.dimensionId(), MAX_ID_BYTES, "anchor.dimensionId");
            out.writeLong(anchor.edgeId());
            out.writeBoolean(anchor.backward());
            writeFiniteDouble(out, anchor.arcOffsetMeters(), "anchor.arcOffsetMeters");
            List<OccupiedEdge> occupied = anchor.occupiedEdges();
            if (occupied.size() > MAX_OCCUPIED_EDGES) {
                throw new IOException("TrackAnchor occupied edge count exceeds limit "
                        + MAX_OCCUPIED_EDGES + ": " + occupied.size());
            }
            out.writeInt(occupied.size());
            if (!occupied.isEmpty()) {
                out.writeInt(anchor.anchorEdgeIndex());
                for (OccupiedEdge oe : occupied) {
                    out.writeLong(oe.edgeId());
                    out.writeBoolean(oe.backward());
                }
            }
        }
    }

    private static DecodedConsist readConsist(DataInputStream in, DecodeBudget budget, int version,
                                               Function<UUID, String> legacyName) throws IOException {
        UUID trainId = readUuid(in);
        if (!budget.seenTrainIds.add(trainId)) {
            throw new IOException("Duplicate trainId in stream: " + trainId);
        }
        String dimensionId = readNonBlankString(in, MAX_ID_BYTES, "dimensionId");
        String trainName = version == 4 ? legacyName.apply(trainId) : readString(in, TrainName.MAX_UTF8_BYTES, "trainName");
        VehicleKind kind = readEnum(in, VehicleKind.class, "VehicleKind");
        double speedMps = readFiniteDouble(in, "speedMps");
        double brakingMultiplier = readPositiveFiniteDouble(in, "brakingMultiplier");
        DerailState derailState = readDerailState(in);

        int carCount = readBoundedCount(in, 1, MAX_CARRIAGES_PER_CONSIST, MIN_CARRIAGE_BYTES, "carriageCount");
        budget.totals.addCarriages(carCount);

        List<UUID> orderedCarriages = new ArrayList<>(Math.min(carCount, 64));
        List<Boolean> reversed = new ArrayList<>(Math.min(carCount, 64));
        Map<UUID, CarriageDefinition> definitions = new LinkedHashMap<>(Math.min(carCount * 2, 128));
        Map<UUID, CarriageBlockSpace> spaces = new LinkedHashMap<>(Math.min(carCount * 2, 128));

        for (int i = 0; i < carCount; i++) {
            boolean rev = in.readBoolean();
            CarriageDefinition def = readCarriageDef(in);
            UUID carId = def.id();
            if (!budget.seenCarriageIds.add(carId)) {
                throw new IOException("Duplicate carriageId in stream: " + carId);
            }
            spaces.put(carId, readBody(in, carId, budget.totals));
            orderedCarriages.add(carId);
            reversed.add(rev);
            definitions.put(carId, def);
        }

        checkDerailedCarriages(trainId, derailState, definitions);

        int connCount = readBoundedCount(in, 0, MAX_CONNECTIONS_PER_CONSIST, MIN_CONNECTION_BYTES, "connectionCount");
        List<CouplingConnection> connections = new ArrayList<>(Math.min(connCount, 64));
        for (int i = 0; i < connCount; i++) {
            connections.add(new CouplingConnection(readUuid(in), readUuid(in)));
        }

        TrackAnchor anchor = null;
        if (in.readBoolean()) {
            String anchorDim = readNonBlankString(in, MAX_ID_BYTES, "anchor.dimensionId");
            long anchorEdgeId = in.readLong();
            boolean anchorBackward = in.readBoolean();
            double anchorArcOffset = readFiniteDouble(in, "anchor.arcOffsetMeters");
            List<OccupiedEdge> occupied = List.of();
            int anchorEdgeIndex = -1;
            if (version >= 6) {
                int occupiedCount = readBoundedCount(in, 0, MAX_OCCUPIED_EDGES, MIN_OCCUPIED_EDGE_BYTES,
                        "anchor.occupiedEdges");
                if (occupiedCount > 0) {
                    anchorEdgeIndex = in.readInt();
                    if (anchorEdgeIndex < 0 || anchorEdgeIndex >= occupiedCount) {
                        throw new IOException("Invalid anchor.anchorEdgeIndex " + anchorEdgeIndex
                                + " for occupiedEdges count " + occupiedCount);
                    }
                    List<OccupiedEdge> edges = new ArrayList<>(Math.min(occupiedCount, 64));
                    for (int i = 0; i < occupiedCount; i++) {
                        edges.add(new OccupiedEdge(in.readLong(), in.readBoolean()));
                    }
                    occupied = edges;
                }
            }
            anchor = new TrackAnchor(anchorDim, anchorEdgeId, anchorBackward, anchorArcOffset, occupied, anchorEdgeIndex);
        }

        // Aggregate capabilities are independent of speed. The multiplier and speed were checked above.
        var registration = ConsistManager.prepareConsist(trainId, dimensionId, orderedCarriages, reversed,
                definitions, spaces, connections, kind, trainName);
        return new DecodedConsist(registration, speedMps, brakingMultiplier, derailState, anchor);
    }

    private static CarriageBlockSpace readBody(DataInputStream in, UUID carId, Totals totals) throws IOException {
        Pose pose = readPose(in);
        Map<Cell, BlockStateData> cells = BodyCells.readCells(in);
        List<BodyCells.AnchoredAttachment> attachments = BodyCells.readAnchoredAttachments(in);
        totals.addBody(cells.size(), attachments.size());
        CarriageBlockSpace space = new CarriageBlockSpace(carId, 1L, cells);
        space.updateWorldPose(pose);
        for (var entry : attachments) {
            UUID attachmentId = entry.attachment().attachmentId();
            if (space.attachment(attachmentId).isPresent()) {
                throw new IOException("Duplicate attachmentId in carriage " + carId + ": " + attachmentId);
            }
            space.putAttachment(entry.anchorCell(), entry.attachment());
        }
        return space;
    }

    private static void checkDerailedCarriages(UUID trainId, DerailState derailState,
                                               Map<UUID, CarriageDefinition> definitions) throws IOException {
        for (UUID derailedCarId : derailState.derailedCarriages().keySet()) {
            if (!definitions.containsKey(derailedCarId)) {
                throw new IOException("Derailed pose references carriage not in consist "
                        + trainId + ": " + derailedCarId);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Canonical un-flipped, unshifted CarriageDefinition (floorHeight 10..30 SSOT)
    // -------------------------------------------------------------------------

    private static void writeCarriageDef(DataOutputStream out, CarriageDefinition def) throws IOException {
        writeUuid(out, def.id());
        writeFiniteDouble(out, def.rearExtent(), "rearExtent");
        writeFiniteDouble(out, def.frontExtent(), "frontExtent");
        out.writeInt(def.floorHeight());

        List<BogeyDefinition> baseBogeys = def.baseBogeys();
        if (baseBogeys.isEmpty() || baseBogeys.size() > MAX_BOGEYS_PER_CARRIAGE) {
            throw new IOException("Carriage bogey count out of bounds: " + baseBogeys.size());
        }
        out.writeInt(baseBogeys.size());
        for (BogeyDefinition b : baseBogeys) {
            writeUuid(out, b.id());
            writeString(out, b.modelId(), MAX_ID_BYTES, "bogey.modelId");
            writeFiniteDouble(out, b.offset(), "bogey.offset");
            writeFiniteDouble(out, b.geometry().wheelRadius(), "bogey.wheelRadius");
            List<Double> axles = b.geometry().axlePositions();
            if (axles.size() > MAX_AXLES_PER_BOGEY || (axles.isEmpty() && !BuiltinBogeyModel.isArticulatedPlate(b.modelId()))) {
                throw new IOException("Bogey axle count out of bounds: " + axles.size());
            }
            out.writeInt(axles.size());
            for (double ap : axles) {
                writeFiniteDouble(out, ap, "bogey.axlePosition");
            }
            BogeyParameters params = b.parameters();
            writeFiniteDouble(out, params.loadKg(), "bogey.loadKg");
            writeFiniteDouble(out, params.tractionForceN(), "bogey.tractionForceN");
            writeFiniteDouble(out, params.brakeForceN(), "bogey.brakeForceN");
            writeFiniteDouble(out, params.rollingResistanceN(), "bogey.rollingResistanceN");
            writeFiniteDouble(out, params.wheelRadiusM(), "bogey.wheelRadiusM");
            writeFiniteDouble(out, params.driveRatio(), "bogey.driveRatio");
            writeFiniteDouble(out, params.resistanceLinearNsPerM(), "bogey.resistanceLinear");
            writeFiniteDouble(out, params.resistanceQuadraticNs2PerM2(), "bogey.resistanceQuadratic");
            writeFiniteDouble(out, params.tractionPowerW(), "bogey.tractionPowerW");
            writePoint3(out, b.mount().bodyPoint());
            writePoint3(out, b.mount().trackPivot());
            out.writeByte(b.mount().type().ordinal());
            writeFiniteDouble(out, b.mount().lateralLimit(), "bogey.lateralLimit");
            out.writeBoolean(b.reversed());
        }

        List<CouplingEndpoint> baseCouplings = def.baseCouplings();
        if (baseCouplings.size() > MAX_COUPLERS_PER_CARRIAGE) {
            throw new IOException("Carriage coupler count out of bounds: " + baseCouplings.size());
        }
        out.writeInt(baseCouplings.size());
        for (CouplingEndpoint ep : baseCouplings) {
            writeUuid(out, ep.id());
            writePoint3(out, ep.blockCenter());
            out.writeByte(ep.facing().ordinal());
            writeFiniteDouble(out, ep.axis().x(), "coupler.axis.x");
            writeFiniteDouble(out, ep.axis().z(), "coupler.axis.z");
            writePoint3(out, ep.start());
            writePoint3(out, ep.complete());
            out.writeByte(ep.kind().ordinal());
            writeFiniteDouble(out, ep.maxExtension(), "coupler.maxExtension");
            writeString(out, ep.model(), MAX_ID_BYTES, "coupler.model");
            writeCouplerAdapter(out, ep.adapter());
            writeCouplerVisual(out, ep.visual());
        }
    }

    private static CarriageDefinition readCarriageDef(DataInputStream in) throws IOException {
        UUID id = readUuid(in);
        double rear = readFiniteDouble(in, "rearExtent");
        double front = readFiniteDouble(in, "frontExtent");
        int floorHeight = in.readInt();
        if (!CarriageDefinition.validFloorHeight(floorHeight)) {
            throw new IOException("Invalid floorHeight (expected "
                    + CarriageDefinition.MIN_FLOOR_HEIGHT + ".." + CarriageDefinition.MAX_FLOOR_HEIGHT
                    + "): " + floorHeight);
        }

        int bCount = readBoundedCount(in, 1, MAX_BOGEYS_PER_CARRIAGE, MIN_BOGEY_BYTES, "bogeyCount");
        List<BogeyDefinition> baseBogeys = new ArrayList<>(Math.min(bCount, 16));
        for (int i = 0; i < bCount; i++) {
            UUID bid = readUuid(in);
            String modelId = readNonBlankString(in, MAX_ID_BYTES, "bogey.modelId");
            double offset = readFiniteDouble(in, "bogey.offset");
            boolean plate = BuiltinBogeyModel.isArticulatedPlate(modelId);
            double wheelRad = plate ? readFiniteDouble(in, "bogey.wheelRadius") : readPositiveFiniteDouble(in, "bogey.wheelRadius");
            int axleCount = readBoundedCount(in, plate ? 0 : 1, MAX_AXLES_PER_BOGEY, MIN_AXLE_BYTES, "axleCount");
            List<Double> axles = new ArrayList<>(Math.min(axleCount, 16));
            for (int j = 0; j < axleCount; j++) {
                axles.add(readFiniteDouble(in, "bogey.axlePosition"));
            }
            BogeyGeometry geom = new BogeyGeometry(wheelRad, axles);
            BogeyParameters params = new BogeyParameters(
                    readFiniteDouble(in, "bogey.loadKg"),
                    readFiniteDouble(in, "bogey.tractionForceN"),
                    readFiniteDouble(in, "bogey.brakeForceN"),
                    readFiniteDouble(in, "bogey.rollingResistanceN"),
                    readFiniteDouble(in, "bogey.wheelRadiusM"),
                    readFiniteDouble(in, "bogey.driveRatio"),
                    readFiniteDouble(in, "bogey.resistanceLinear"),
                    readFiniteDouble(in, "bogey.resistanceQuadratic"),
                    readFiniteDouble(in, "bogey.tractionPowerW"));
            BogeyMount mount = new BogeyMount(
                    readPoint3(in),
                    readPoint3(in),
                    readEnum(in, MountType.class, "MountType"),
                    readFiniteDouble(in, "bogey.lateralLimit"));
            boolean bogeyRev = in.readBoolean();
            baseBogeys.add(new BogeyDefinition(bid, modelId, offset, geom, params, mount, bogeyRev));
        }

        int cCount = readBoundedCount(in, 0, MAX_COUPLERS_PER_CARRIAGE, MIN_COUPLER_BYTES, "couplerCount");
        List<CouplingEndpoint> baseCouplings = new ArrayList<>(Math.min(cCount, 16));
        for (int i = 0; i < cCount; i++) {
            UUID eid = readUuid(in);
            Point3 center = readPoint3(in);
            CouplingFacing facing = readEnum(in, CouplingFacing.class, "CouplingFacing");
            CouplingEndpoint.Axis axis = new CouplingEndpoint.Axis(
                    readFiniteDouble(in, "coupler.axis.x"),
                    readFiniteDouble(in, "coupler.axis.z"));
            Point3 start = readPoint3(in);
            Point3 complete = readPoint3(in);
            CouplingKind kind = readEnum(in, CouplingKind.class, "CouplingKind");
            double maxExt = readFiniteDouble(in, "coupler.maxExtension");
            String model = readNonBlankString(in, MAX_ID_BYTES, "coupler.model");
            CouplerAdapter adapter = readCouplerAdapter(in);
            CouplingEndpoint.Visual visual = readCouplerVisual(in);
            baseCouplings.add(new CouplingEndpoint(
                    eid, center, facing, axis, start, complete, kind, maxExt, model, adapter, visual));
        }

        return new CarriageDefinition(id, baseBogeys, baseCouplings, rear, front, floorHeight);
    }

    // -------------------------------------------------------------------------
    // CouplerAdapter & CouplingEndpoint.Visual
    // -------------------------------------------------------------------------

    public static void writeCouplerAdapter(DataOutputStream out, CouplerAdapter adapter) throws IOException {
        out.writeBoolean(adapter != null);
        if (adapter == null) {
            return;
        }
        writeString(out, adapter.itemId(), MAX_ID_BYTES, "adapter.itemId");
        writeString(out, adapter.firstModel(), MAX_ID_BYTES, "adapter.firstModel");
        writeString(out, adapter.secondModel(), MAX_ID_BYTES, "adapter.secondModel");
        writeFiniteDouble(out, adapter.thickness(), "adapter.thickness");
        writePoint3(out, adapter.offset());
        List<CouplerAdapter> layers = adapter.layers();
        if (layers.size() > MAX_ADAPTER_LAYERS) {
            throw new IOException("CouplerAdapter layer count out of bounds: " + layers.size());
        }
        out.writeInt(layers.size());
        for (CouplerAdapter layer : layers) {
            writeString(out, layer.itemId(), MAX_ID_BYTES, "adapter.layer.itemId");
            writeString(out, layer.firstModel(), MAX_ID_BYTES, "adapter.layer.firstModel");
            writeString(out, layer.secondModel(), MAX_ID_BYTES, "adapter.layer.secondModel");
            writeFiniteDouble(out, layer.thickness(), "adapter.layer.thickness");
            writePoint3(out, layer.offset());
        }
    }

    public static CouplerAdapter readCouplerAdapter(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return null;
        }
        String itemId = readNonBlankString(in, MAX_ID_BYTES, "adapter.itemId");
        String first = readNonBlankString(in, MAX_ID_BYTES, "adapter.firstModel");
        String second = readNonBlankString(in, MAX_ID_BYTES, "adapter.secondModel");
        double thickness = readPositiveFiniteDouble(in, "adapter.thickness");
        Point3 offset = readPoint3(in);
        int layerCount = readBoundedCount(in, 0, MAX_ADAPTER_LAYERS, MIN_ADAPTER_ITEM_BYTES, "adapterLayerCount");
        if (layerCount == 0) {
            return new CouplerAdapter(itemId, first, second, thickness, offset);
        }
        List<CouplerAdapter> layers = new ArrayList<>(Math.min(layerCount, 8));
        for (int i = 0; i < layerCount; i++) {
            String layerItemId = readNonBlankString(in, MAX_ID_BYTES, "adapter.layer.itemId");
            String layerFirst = readNonBlankString(in, MAX_ID_BYTES, "adapter.layer.firstModel");
            String layerSecond = readNonBlankString(in, MAX_ID_BYTES, "adapter.layer.secondModel");
            double layerThickness = readPositiveFiniteDouble(in, "adapter.layer.thickness");
            Point3 layerOffset = readPoint3(in);
            layers.add(new CouplerAdapter(layerItemId, layerFirst, layerSecond, layerThickness, layerOffset));
        }
        return new CouplerAdapter(itemId, first, second, thickness, layers, offset);
    }

    private static void writeRenderState(DataOutputStream out, CouplingEndpoint.RenderState state) throws IOException {
        out.writeBoolean(state != null);
        if (state == null) {
            return;
        }
        writeString(out, state.block(), MAX_ID_BYTES, "renderState.block");
        Map<String, String> sorted = new TreeMap<>(state.properties());
        if (sorted.size() > MAX_RENDER_STATE_PROPS) {
            throw new IOException("RenderState property count exceeds limit "
                    + MAX_RENDER_STATE_PROPS + ": " + sorted.size());
        }
        out.writeInt(sorted.size());
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            writeString(out, e.getKey(), MAX_PROP_STRING_BYTES, "renderState.propKey");
            writeString(out, e.getValue(), MAX_PROP_STRING_BYTES, "renderState.propValue");
        }
    }

    private static CouplingEndpoint.RenderState readRenderState(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return null;
        }
        String block = readNonBlankString(in, MAX_ID_BYTES, "renderState.block");
        int count = readBoundedCount(in, 0, MAX_RENDER_STATE_PROPS, MIN_PROP_ENTRY_BYTES, "renderStateProps");
        Map<String, String> props = new LinkedHashMap<>(Math.min(count, 32));
        for (int i = 0; i < count; i++) {
            props.put(
                    readString(in, MAX_PROP_STRING_BYTES, "renderState.propKey"),
                    readString(in, MAX_PROP_STRING_BYTES, "renderState.propValue"));
        }
        return new CouplingEndpoint.RenderState(block, props);
    }

    public static void writeCouplerVisual(DataOutputStream out, CouplingEndpoint.Visual visual) throws IOException {
        out.writeBoolean(visual != null);
        if (visual == null) {
            return;
        }
        out.writeByte(visual.facing().ordinal());
        writeRenderState(out, visual.fixed());
        writeRenderState(out, visual.shiftedFixed());
        writeRenderState(out, visual.moving());
        writePoint3(out, visual.origin());
        writePoint3(out, visual.movingOffset());
    }

    public static CouplingEndpoint.Visual readCouplerVisual(DataInputStream in) throws IOException {
        if (!in.readBoolean()) {
            return null;
        }
        CouplingFacing facing = readEnum(in, CouplingFacing.class, "VisualFacing");
        CouplingEndpoint.RenderState fixed = readRenderState(in);
        CouplingEndpoint.RenderState shiftedFixed = readRenderState(in);
        CouplingEndpoint.RenderState moving = readRenderState(in);
        if (fixed == null || shiftedFixed == null) {
            throw new IOException("CouplingEndpoint.Visual missing required fixed/shiftedFixed RenderState");
        }
        Point3 origin = readPoint3(in);
        Point3 movingOffset = readPoint3(in);
        return new CouplingEndpoint.Visual(facing, fixed, shiftedFixed, moving, origin, movingOffset);
    }

    // -------------------------------------------------------------------------
    // DerailState & Pose
    // -------------------------------------------------------------------------

    private static void writeDerailState(DataOutputStream out, DerailState d) throws IOException {
        out.writeByte(d.status().ordinal());
        out.writeByte(d.reason().ordinal());
        writeString(out, d.detail(), MAX_DETAIL_BYTES, "derail.detail");
        Map<UUID, DerailState.DerailedPose> sorted = new TreeMap<>(d.derailedCarriages());
        if (sorted.size() > MAX_CARRIAGES_PER_CONSIST) {
            throw new IOException("Derailed carriage count exceeds limit "
                    + MAX_CARRIAGES_PER_CONSIST + ": " + sorted.size());
        }
        out.writeInt(sorted.size());
        for (Map.Entry<UUID, DerailState.DerailedPose> e : sorted.entrySet()) {
            writeUuid(out, e.getKey());
            DerailState.DerailedPose p = e.getValue();
            writePoint3(out, p.position());
            writeFiniteDouble(out, p.yaw(), "derailed.yaw");
            writeFiniteDouble(out, p.pitch(), "derailed.pitch");
            writeFiniteDouble(out, p.roll(), "derailed.roll");
            writeFiniteDouble(out, p.residualSpeedMps(), "derailed.residualSpeedMps");
        }
    }

    private static DerailState readDerailState(DataInputStream in) throws IOException {
        DerailState.Status status = readEnum(in, DerailState.Status.class, "DerailStatus");
        DerailState.Reason reason = readEnum(in, DerailState.Reason.class, "DerailReason");
        String detail = readString(in, MAX_DETAIL_BYTES, "derail.detail");
        int n = readBoundedCount(in, 0, MAX_CARRIAGES_PER_CONSIST, MIN_DERAILED_POSE_BYTES, "derailedCarriages");
        Map<UUID, DerailState.DerailedPose> map = new LinkedHashMap<>(Math.min(n, 64));
        for (int i = 0; i < n; i++) {
            UUID cid = readUuid(in);
            Point3 pos = readPoint3(in);
            DerailState.DerailedPose pose = new DerailState.DerailedPose(
                    pos,
                    readFiniteDouble(in, "derailed.yaw"),
                    readFiniteDouble(in, "derailed.pitch"),
                    readFiniteDouble(in, "derailed.roll"),
                    readFiniteDouble(in, "derailed.residualSpeedMps"));
            if (map.put(cid, pose) != null) {
                throw new IOException("Duplicate derailed carriage UUID: " + cid);
            }
        }
        return new DerailState(status, reason, detail, map);
    }

    private static void writePose(DataOutputStream out, Pose p) throws IOException {
        if (p == null || p.position() == null || p.rotation() == null) {
            throw new IOException("Null carriage world pose");
        }
        checkRotation(p.rotation());
        writeFiniteDouble(out, p.position().x(), "pose.position.x");
        writeFiniteDouble(out, p.position().y(), "pose.position.y");
        writeFiniteDouble(out, p.position().z(), "pose.position.z");
        writeFiniteDouble(out, p.rotation().x(), "pose.rotation.x");
        writeFiniteDouble(out, p.rotation().y(), "pose.rotation.y");
        writeFiniteDouble(out, p.rotation().z(), "pose.rotation.z");
        writeFiniteDouble(out, p.rotation().w(), "pose.rotation.w");
    }

    private static Pose readPose(DataInputStream in) throws IOException {
        double px = readFiniteDouble(in, "pose.position.x");
        double py = readFiniteDouble(in, "pose.position.y");
        double pz = readFiniteDouble(in, "pose.position.z");
        double qx = readFiniteDouble(in, "pose.rotation.x");
        double qy = readFiniteDouble(in, "pose.rotation.y");
        double qz = readFiniteDouble(in, "pose.rotation.z");
        double qw = readFiniteDouble(in, "pose.rotation.w");
        Quat rotation = new Quat(qx, qy, qz, qw);
        checkRotation(rotation);
        return new Pose(new Vec(px, py, pz), rotation);
    }

    private static void checkRotation(Quat q) throws IOException {
        double length = Math.hypot(Math.hypot(q.x(), q.y()), Math.hypot(q.z(), q.w()));
        if (!(length > 0.0) || !Double.isFinite(length)) {
            throw new IOException("Invalid pose quaternion length: " + length);
        }
    }

    // -------------------------------------------------------------------------
    // Primitive bounded I/O helpers
    // -------------------------------------------------------------------------

    private static int readBoundedCount(DataInputStream in, int min, int max,
                                        int minBytesPerElement, String label) throws IOException {
        int n = in.readInt();
        if (n < min || n > max) {
            throw new IOException("Invalid " + label + " (expected " + min + ".." + max + "): " + n);
        }
        if ((long) n * minBytesPerElement > in.available()) {
            throw new IOException("Truncated " + label + ": declared " + n
                    + " entries exceed remaining " + in.available() + " bytes");
        }
        return n;
    }

    private static void writeFiniteDouble(DataOutputStream out, double value, String label) throws IOException {
        if (!Double.isFinite(value)) {
            throw new IOException("Non-finite " + label + ": " + value);
        }
        out.writeDouble(value);
    }

    private static double readFiniteDouble(DataInputStream in, String label) throws IOException {
        double value = in.readDouble();
        if (!Double.isFinite(value)) {
            throw new IOException("Non-finite " + label + ": " + value);
        }
        return value;
    }

    private static double readPositiveFiniteDouble(DataInputStream in, String label) throws IOException {
        double value = readFiniteDouble(in, label);
        if (value <= 0.0) {
            throw new IOException("Non-positive " + label + ": " + value);
        }
        return value;
    }

    private static void writePoint3(DataOutputStream out, Point3 p) throws IOException {
        if (p == null) {
            throw new IOException("Null Point3");
        }
        writeFiniteDouble(out, p.x(), "point.x");
        writeFiniteDouble(out, p.y(), "point.y");
        writeFiniteDouble(out, p.z(), "point.z");
    }

    private static Point3 readPoint3(DataInputStream in) throws IOException {
        return new Point3(
                readFiniteDouble(in, "point.x"),
                readFiniteDouble(in, "point.y"),
                readFiniteDouble(in, "point.z"));
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        if (id == null) {
            throw new IOException("Null UUID");
        }
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeString(DataOutputStream out, String text, int maxBytes, String label) throws IOException {
        byte[] b = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        if (b.length > maxBytes) {
            throw new IOException(label + " UTF-8 length exceeds limit " + maxBytes + ": " + b.length);
        }
        out.writeInt(b.length);
        if (b.length > 0) {
            out.write(b);
        }
    }

    private static String readString(DataInputStream in, int maxBytes, String label) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes || len > in.available()) {
            throw new IOException("Invalid " + label + " length (max=" + maxBytes + "): " + len);
        }
        if (len == 0) {
            return "";
        }
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, StandardCharsets.UTF_8);
    }

    private static String readNonBlankString(DataInputStream in, int maxBytes, String label) throws IOException {
        String value = readString(in, maxBytes, label).trim();
        if (value.isEmpty()) {
            throw new IOException("Blank " + label);
        }
        return value;
    }
}
