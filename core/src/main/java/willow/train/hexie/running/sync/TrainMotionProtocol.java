package willow.train.hexie.running.sync;

import static willow.train.hexie.base.network.PacketIO.readFiniteDouble;
import static willow.train.hexie.base.network.PacketIO.readFiniteFloat;
import static willow.train.hexie.base.network.PacketIO.readString;
import static willow.train.hexie.base.network.PacketIO.readUuid;
import static willow.train.hexie.base.network.PacketIO.requireBounded;
import static willow.train.hexie.base.network.PacketIO.writeString;
import static willow.train.hexie.base.network.PacketIO.writeUuid;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.network.StreamPacketCodec;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Pure-Java binary codecs for Channel 2 on-track scalar train motion synchronization and rare
 * static train metadata updates over {@code base.network.NetworkChannel}.
 *
 * <p>In steady-state moving operation, each 8-carriage / 16-bogey train encodes in strictly
 * 120 payload bytes (plus a 13-byte batch header), while stationary trains consume 0 B/s.
 */
public final class TrainMotionProtocol {
    public static final int FORMAT_V1 = 1;
    public static final int FORMAT_V2 = 2;
    public static final int FORMAT_V3 = 3;
    public static final int FORMAT_V4 = 4;

    // V3 reuses the carriage reversal byte. Only articulated entries have a suffix.
    private static final int META_REVERSED = 1;
    private static final int META_ARTICULATED = 2;
    // ArticulatedCarriageSolver can suspend a rigid body from one or two seats.
    private static final int MAX_PLATE_LINKS = 2;

    private static final int FLAG_ON_TRACK = 1 << 0;
    private static final int FLAG_STOPPED = 1 << 1;
    private static final int FLAG_HAS_ROUTE_EDGES = 1 << 2;
    private static final int FLAG_HAS_FALLBACK_POSES = 1 << 3;
    private static final int FLAG_ANCHOR_FORWARD = 1 << 4;

    public static final PacketId TRAIN_META_S2C = PacketId.hexie("running_train_meta");
    public static final PacketId TRAIN_MOTION_S2C = PacketId.hexie("running_train_motion");

    private TrainMotionProtocol() {}

    private static boolean validWheelRadius(String modelId, float radius) {
        return Float.isFinite(radius) && (radius > 0
                || (radius == 0 && BuiltinBogeyModel.isArticulatedPlate(modelId)));
    }

    /**
     * Static per-bogey metadata sent only on train join/topology change.
     * {@code (mountX, mountY, mountZ)} is the effective canonical carriage-local {@code bodyPoint}
     * (already shifted by {@code -floorOffsetM}), matching {@code CarriageDefinition.effectiveBogeys()}.
     * {@code (trackPivotX, trackPivotY, trackPivotZ)} is the bogey-local track attachment pivot
     * ({@code model.pivot() + (0, blockCenterHeight, 0)}), matching {@code RigidCarriageSolver.rail}.
     */
    public record BogeyMeta(
            UUID bogeyId,
            String modelId,
            float wheelRadiusM,
            boolean reversed,
            float mountX,
            float mountY,
            float mountZ,
            float trackPivotX,
            float trackPivotY,
            float trackPivotZ) {
        public BogeyMeta(
                UUID bogeyId,
                String modelId,
                float wheelRadiusM,
                boolean reversed,
                float mountX,
                float mountY,
                float mountZ) {
            this(bogeyId, modelId, wheelRadiusM, reversed, mountX, mountY, mountZ, 0.0f, 0.0f, 0.0f);
        }

        public BogeyMeta {
            Objects.requireNonNull(bogeyId, "bogeyId");
            if (modelId == null || modelId.isBlank()) {
                throw new IllegalArgumentException("BogeyMeta modelId must be non-blank");
            }
            if (!validWheelRadius(modelId, wheelRadiusM)) {
                throw new IllegalArgumentException("Invalid wheel radius for " + modelId + ": " + wheelRadiusM);
            }
            if (!Float.isFinite(mountX) || !Float.isFinite(mountY) || !Float.isFinite(mountZ)) {
                throw new IllegalArgumentException("BogeyMeta mount coordinates must be finite");
            }
            if (!Float.isFinite(trackPivotX) || !Float.isFinite(trackPivotY) || !Float.isFinite(trackPivotZ)) {
                throw new IllegalArgumentException("BogeyMeta trackPivot coordinates must be finite");
            }
        }
    }

    /** A plate mount on this carriage and its driving seat in the other carriage's local frame. */
    public record PlateLink(int mountIndex, int seatCarIndex, float seatX, float seatY, float seatZ) {
        public PlateLink {
            if (mountIndex < 0 || seatCarIndex < 0) {
                throw new IllegalArgumentException("Plate link index out of bounds");
            }
            if (!Float.isFinite(seatX) || !Float.isFinite(seatY) || !Float.isFinite(seatZ)) {
                throw new IllegalArgumentException("Seat coordinates must be finite");
            }
        }
    }

    /**
     * Static per-carriage metadata sent only on train join/topology/floor-height change.
     * seatSpan is the signed distance along the route from a single support to a free seat.
     */
    public record CarriageMeta(
            UUID carriageId,
            boolean reversed,
            float floorOffsetM,
            List<BogeyMeta> bogeys,
            float seatSpan,
            List<PlateLink> plateLinks) {
        public CarriageMeta(UUID carriageId, boolean reversed, float floorOffsetM, List<BogeyMeta> bogeys) {
            this(carriageId, reversed, floorOffsetM, bogeys, 0.0f, List.of());
        }

        public CarriageMeta {
            Objects.requireNonNull(carriageId, "carriageId");
            if (!Float.isFinite(floorOffsetM)) {
                throw new IllegalArgumentException("CarriageMeta floorOffsetM must be finite: " + floorOffsetM);
            }
            bogeys = List.copyOf(bogeys);
            if (!Float.isFinite(seatSpan)) throw new IllegalArgumentException("Seat span must be finite");
            plateLinks = List.copyOf(plateLinks);
            if (plateLinks.size() > MAX_PLATE_LINKS) throw new IllegalArgumentException("Too many plate links");
            int firstMount = -1;
            for (PlateLink link : plateLinks) {
                int index = link.mountIndex();
                if (index >= bogeys.size() || !BuiltinBogeyModel.isArticulatedPlate(bogeys.get(index).modelId())) {
                    throw new IllegalArgumentException("Missing plate at mount " + index);
                }
                if (index == firstMount) throw new IllegalArgumentException("Duplicate plate mount " + index);
                firstMount = index;
            }
        }

        private boolean articulated() {
            return seatSpan != 0 || !plateLinks.isEmpty();
        }
    }

    /** S2C rare static metadata snapshot for one train consist. */
    public record TrainMetaMsg(
            UUID trainId,
            long metaRevision,
            String dimensionId,
            List<CarriageMeta> carriages) {
        public TrainMetaMsg {
            Objects.requireNonNull(trainId, "trainId");
            if (metaRevision < 0L) {
                throw new IllegalArgumentException("TrainMetaMsg metaRevision must be non-negative: " + metaRevision);
            }
            if (dimensionId == null || dimensionId.isBlank()) {
                throw new IllegalArgumentException("TrainMetaMsg dimensionId must be non-blank");
            }
            carriages = List.copyOf(carriages);
            for (int i = 0; i < carriages.size(); i++) {
                for (PlateLink link : carriages.get(i).plateLinks()) {
                    if (link.seatCarIndex() == i || link.seatCarIndex() >= carriages.size()) {
                        throw new IllegalArgumentException("Invalid seat carriage " + link.seatCarIndex());
                    }
                }
            }
        }
    }

    /** Directed track edge reference forming a train's active route window. */
    public record RouteEdgeRef(long edgeId, boolean forward) {}

    /** Full world-space bogey fallback sample used only when derailed or missing L0 regions. */
    public record FallbackBogeyPose(
            UUID bogeyId,
            double posX,
            double posY,
            double posZ,
            float tanX,
            float tanY,
            float tanZ,
            float upX,
            float upY,
            float upZ,
            float wheelRpm) {
        public FallbackBogeyPose {
            Objects.requireNonNull(bogeyId, "bogeyId");
            if (!Double.isFinite(posX) || !Double.isFinite(posY) || !Double.isFinite(posZ)
                    || !Float.isFinite(tanX) || !Float.isFinite(tanY) || !Float.isFinite(tanZ)
                    || !Float.isFinite(upX) || !Float.isFinite(upY) || !Float.isFinite(upZ)
                    || !Float.isFinite(wheelRpm)) {
                throw new IllegalArgumentException("Non-finite FallbackBogeyPose value");
            }
        }
    }

    /** Full world-space carriage fallback pose used only when derailed or missing L0 regions. */
    public record FallbackCarriagePose(
            UUID carriageId,
            double posX,
            double posY,
            double posZ,
            float yaw,
            float pitch,
            float roll,
            List<FallbackBogeyPose> bogeys) {
        public FallbackCarriagePose {
            Objects.requireNonNull(carriageId, "carriageId");
            if (!Double.isFinite(posX) || !Double.isFinite(posY) || !Double.isFinite(posZ)
                    || !Float.isFinite(yaw) || !Float.isFinite(pitch) || !Float.isFinite(roll)) {
                throw new IllegalArgumentException("Non-finite FallbackCarriagePose value");
            }
            bogeys = List.copyOf(bogeys);
        }
    }

    /**
     * Compact scalar motion update for a single train. When {@code onTrack && fallbackPoses.isEmpty()}
     * and {@code routeEdges.isEmpty()} (steady-state heartbeat), encodes in strictly
     * {@code 56 + 4 * bogeyCount} bytes (120 B for an 8-carriage / 16-bogey train).
     */
    public record TrainMotionEntry(
            UUID trainId,
            long metaRevision,
            DerailState.Status derailStatus,
            boolean onTrack,
            boolean stopped,
            float speedMps,
            float accelMps2,
            long anchorEdgeId,
            boolean anchorForward,
            double anchorEdgeDistM,
            int routeRevision,
            List<RouteEdgeRef> routeEdges,
            List<Float> bogeyOffsetsFromAnchorM,
            List<FallbackCarriagePose> fallbackPoses) {
        public TrainMotionEntry {
            Objects.requireNonNull(trainId, "trainId");
            if (metaRevision < 0L) {
                throw new IllegalArgumentException("metaRevision must be non-negative: " + metaRevision);
            }
            Objects.requireNonNull(derailStatus, "derailStatus");
            if (!Float.isFinite(speedMps) || !Float.isFinite(accelMps2) || !Double.isFinite(anchorEdgeDistM)) {
                throw new IllegalArgumentException("Non-finite scalar motion state");
            }
            routeEdges = List.copyOf(routeEdges);
            bogeyOffsetsFromAnchorM = List.copyOf(bogeyOffsetsFromAnchorM);
            for (Float offset : bogeyOffsetsFromAnchorM) {
                if (offset == null || !Float.isFinite(offset)) {
                    throw new IllegalArgumentException("Non-finite bogey offset: " + offset);
                }
            }
            fallbackPoses = List.copyOf(fallbackPoses);
        }
    }

    /** S2C batched scalar motion updates and AOI removals for one server tick. */
    public record TrainMotionBatchMsg(
            long serverTick,
            List<TrainMotionEntry> updatedTrains,
            List<UUID> removedTrainIds) {
        public TrainMotionBatchMsg {
            updatedTrains = List.copyOf(updatedTrains);
            removedTrainIds = List.copyOf(removedTrainIds);
        }
    }

    // Keep the compact legacy encodings when they can represent every field. Metadata v4
    // and motion v2 widen the 16-bit collection counts and 8-bit plate indexes to 32 bits.
    private static int metadataVersion(TrainMetaMsg msg) {
        if (msg.carriages().size() > 0xffff) return FORMAT_V4;
        int version = FORMAT_V2;
        for (CarriageMeta car : msg.carriages()) {
            if (car.bogeys().size() > 0xffff) return FORMAT_V4;
            if (!car.articulated()) continue;
            version = FORMAT_V3;
            for (PlateLink link : car.plateLinks()) {
                if (link.mountIndex() > 0xff || link.seatCarIndex() > 0xff) return FORMAT_V4;
            }
        }
        return version;
    }

    private static boolean needsWideCounts(TrainMotionBatchMsg msg) {
        if (msg.updatedTrains().size() > 0xffff || msg.removedTrainIds().size() > 0xffff) return true;
        for (TrainMotionEntry entry : msg.updatedTrains()) {
            if (entry.bogeyOffsetsFromAnchorM().size() > 0xffff || entry.routeEdges().size() > 0xffff
                    || entry.fallbackPoses().size() > 0xffff) return true;
            for (FallbackCarriagePose car : entry.fallbackPoses()) {
                if (car.bogeys().size() > 0xffff) return true;
            }
        }
        return false;
    }

    private static void writeCount(DataOutputStream out, int count, boolean wide) throws IOException {
        if (wide) out.writeInt(count);
        else out.writeShort(count);
    }

    private static int readCount(DataInputStream in, boolean wide, int minBytes, String field) throws IOException {
        int count = wide ? in.readInt() : in.readUnsignedShort();
        return requireBounded(count, in.available() / minBytes, field);
    }

    private static void writePlateIndex(DataOutputStream out, int value, boolean wide) throws IOException {
        if (wide) out.writeInt(value);
        else out.writeByte(value);
    }

    private static int readPlateIndex(DataInputStream in, boolean wide) throws IOException {
        return wide ? in.readInt() : in.readUnsignedByte();
    }

    public static final PacketCodec<TrainMetaMsg> TRAIN_META_CODEC = new StreamPacketCodec<>("train motion sync packet") {
        @Override
        protected void write(DataOutputStream out, TrainMetaMsg msg) throws IOException {
            int version = metadataVersion(msg);
            boolean wide = version == FORMAT_V4;
            out.writeByte(version);
            writeUuid(out, msg.trainId());
            out.writeLong(msg.metaRevision());
            writeString(out, msg.dimensionId());
            writeCount(out, msg.carriages().size(), wide);
            for (CarriageMeta cm : msg.carriages()) {
                writeUuid(out, cm.carriageId());
                out.writeByte((cm.reversed() ? META_REVERSED : 0) | (cm.articulated() ? META_ARTICULATED : 0));
                out.writeFloat(cm.floorOffsetM());
                writeCount(out, cm.bogeys().size(), wide);
                for (BogeyMeta bm : cm.bogeys()) {
                    writeUuid(out, bm.bogeyId());
                    writeString(out, bm.modelId());
                    out.writeFloat(bm.wheelRadiusM());
                    out.writeBoolean(bm.reversed());
                    out.writeFloat(bm.mountX());
                    out.writeFloat(bm.mountY());
                    out.writeFloat(bm.mountZ());
                    out.writeFloat(bm.trackPivotX());
                    out.writeFloat(bm.trackPivotY());
                    out.writeFloat(bm.trackPivotZ());
                }
                if (cm.articulated()) {
                    out.writeFloat(cm.seatSpan());
                    out.writeByte(cm.plateLinks().size());
                    for (PlateLink link : cm.plateLinks()) {
                        writePlateIndex(out, link.mountIndex(), wide);
                        writePlateIndex(out, link.seatCarIndex(), wide);
                        out.writeFloat(link.seatX());
                        out.writeFloat(link.seatY());
                        out.writeFloat(link.seatZ());
                    }
                }
            }
        }

        @Override
        protected TrainMetaMsg read(DataInputStream in) throws IOException {
            int version = in.readUnsignedByte();
            if (version < FORMAT_V1 || version > FORMAT_V4) {
                throw new IOException("Unsupported TrainMetaMsg format version: " + version);
            }
            UUID trainId = readUuid(in);
            long metaRev = in.readLong();
            if (metaRev < 0L) {
                throw new IOException("Negative metaRevision: " + metaRev);
            }
            boolean wide = version == FORMAT_V4;
            String dimId = readString(in);
            int carCount = readCount(in, wide, 23, "carriageCount");
            List<CarriageMeta> carriages = new ArrayList<>(Math.min(carCount, 32));
            for (int i = 0; i < carCount; i++) {
                UUID carId = readUuid(in);
                int flags = in.readUnsignedByte();
                if (version >= FORMAT_V3 && (flags & ~(META_REVERSED | META_ARTICULATED)) != 0) {
                    throw new IOException("Invalid carriage metadata flags: " + flags);
                }
                boolean carRev = version < FORMAT_V3 ? flags != 0 : (flags & META_REVERSED) != 0;
                float floorOffset = readFiniteFloat(in, "floorOffsetM");
                int bogeyCount = readCount(in, wide, version == FORMAT_V1 ? 37 : 49, "bogeyCount");
                List<BogeyMeta> bogeys = new ArrayList<>(Math.min(bogeyCount, 8));
                for (int j = 0; j < bogeyCount; j++) {
                    UUID bogeyId = readUuid(in);
                    String modelId = readString(in);
                    float wheelRadius = readFiniteFloat(in, "wheelRadiusM");
                    if (!validWheelRadius(modelId, wheelRadius)) {
                        throw new IOException("Invalid wheel radius for " + modelId + ": " + wheelRadius);
                    }
                    boolean bogeyRev = in.readBoolean();
                    float mx = readFiniteFloat(in, "mountX");
                    float my = readFiniteFloat(in, "mountY");
                    float mz = readFiniteFloat(in, "mountZ");
                    float px = version >= FORMAT_V2 ? readFiniteFloat(in, "trackPivotX") : 0.0f;
                    float py = version >= FORMAT_V2 ? readFiniteFloat(in, "trackPivotY") : 0.0f;
                    float pz = version >= FORMAT_V2 ? readFiniteFloat(in, "trackPivotZ") : 0.0f;
                    bogeys.add(new BogeyMeta(bogeyId, modelId, wheelRadius, bogeyRev, mx, my, mz, px, py, pz));
                }
                if (version >= FORMAT_V3 && (flags & META_ARTICULATED) != 0) {
                    float span = readFiniteFloat(in, "seatSpan");
                    int count = requireBounded(in.readUnsignedByte(), MAX_PLATE_LINKS, "plateLinkCount");
                    List<PlateLink> links = new ArrayList<>(count);
                    for (int j = 0; j < count; j++) {
                        links.add(new PlateLink(readPlateIndex(in, wide), readPlateIndex(in, wide),
                                readFiniteFloat(in, "seatX"), readFiniteFloat(in, "seatY"), readFiniteFloat(in, "seatZ")));
                    }
                    carriages.add(new CarriageMeta(carId, carRev, floorOffset, bogeys, span, links));
                } else {
                    carriages.add(new CarriageMeta(carId, carRev, floorOffset, bogeys));
                }
            }
            return new TrainMetaMsg(trainId, metaRev, dimId, carriages);
        }
    };

    public static final PacketCodec<TrainMotionBatchMsg> TRAIN_MOTION_CODEC = new StreamPacketCodec<>("train motion sync packet") {
        @Override
        protected void write(DataOutputStream out, TrainMotionBatchMsg msg) throws IOException {
            boolean wide = needsWideCounts(msg);
            out.writeByte(wide ? FORMAT_V2 : FORMAT_V1);
            out.writeLong(msg.serverTick());
            writeCount(out, msg.updatedTrains().size(), wide);
            writeCount(out, msg.removedTrainIds().size(), wide);
            for (TrainMotionEntry entry : msg.updatedTrains()) {
                writeMotionEntry(out, entry, wide);
            }
            for (UUID removed : msg.removedTrainIds()) {
                writeUuid(out, Objects.requireNonNull(removed, "removedTrainId"));
            }
        }

        @Override
        protected TrainMotionBatchMsg read(DataInputStream in) throws IOException {
            int version = in.readUnsignedByte();
            if (version != FORMAT_V1 && version != FORMAT_V2) {
                throw new IOException("Unsupported TrainMotionBatchMsg format version: " + version);
            }
            boolean wide = version == FORMAT_V2;
            long serverTick = in.readLong();
            int updatedCount = readCount(in, wide, 34, "updatedTrainCount");
            int removedCount = readCount(in, wide, 16, "removedTrainCount");
            List<TrainMotionEntry> updated = new ArrayList<>(Math.min(updatedCount, 32));
            for (int i = 0; i < updatedCount; i++) {
                updated.add(readMotionEntry(in, wide));
            }
            List<UUID> removed = new ArrayList<>(Math.min(removedCount, 32));
            for (int i = 0; i < removedCount; i++) {
                removed.add(readUuid(in));
            }
            return new TrainMotionBatchMsg(serverTick, updated, removed);
        }
    };

    private static void writeMotionEntry(DataOutputStream out, TrainMotionEntry e, boolean wide) throws IOException {
        Objects.requireNonNull(e, "entry");
        boolean hasRouteEdges = !e.routeEdges().isEmpty();
        boolean hasFallbackPoses = !e.fallbackPoses().isEmpty();
        int flags = (e.onTrack() ? FLAG_ON_TRACK : 0)
                | (e.stopped() ? FLAG_STOPPED : 0)
                | (hasRouteEdges ? FLAG_HAS_ROUTE_EDGES : 0)
                | (hasFallbackPoses ? FLAG_HAS_FALLBACK_POSES : 0)
                | (e.anchorForward() ? FLAG_ANCHOR_FORWARD : 0);

        writeUuid(out, e.trainId());
        out.writeLong(e.metaRevision());
        out.writeByte(e.derailStatus().ordinal());
        out.writeByte(flags);
        out.writeFloat(e.speedMps());
        out.writeFloat(e.accelMps2());

        if (e.onTrack()) {
            out.writeLong(e.anchorEdgeId());
            out.writeDouble(e.anchorEdgeDistM());
            out.writeInt(e.routeRevision());
            writeCount(out, e.bogeyOffsetsFromAnchorM().size(), wide);
            for (float offset : e.bogeyOffsetsFromAnchorM()) {
                out.writeFloat(offset);
            }
        }
        if (hasRouteEdges) {
            writeCount(out, e.routeEdges().size(), wide);
            for (RouteEdgeRef ref : e.routeEdges()) {
                out.writeLong(ref.edgeId());
                out.writeBoolean(ref.forward());
            }
        }
        if (hasFallbackPoses) {
            writeCount(out, e.fallbackPoses().size(), wide);
            for (FallbackCarriagePose car : e.fallbackPoses()) {
                writeUuid(out, car.carriageId());
                out.writeDouble(car.posX());
                out.writeDouble(car.posY());
                out.writeDouble(car.posZ());
                out.writeFloat(car.yaw());
                out.writeFloat(car.pitch());
                out.writeFloat(car.roll());
                writeCount(out, car.bogeys().size(), wide);
                for (FallbackBogeyPose b : car.bogeys()) {
                    writeUuid(out, b.bogeyId());
                    out.writeDouble(b.posX());
                    out.writeDouble(b.posY());
                    out.writeDouble(b.posZ());
                    out.writeFloat(b.tanX());
                    out.writeFloat(b.tanY());
                    out.writeFloat(b.tanZ());
                    out.writeFloat(b.upX());
                    out.writeFloat(b.upY());
                    out.writeFloat(b.upZ());
                    out.writeFloat(b.wheelRpm());
                }
            }
        }
    }

    private static TrainMotionEntry readMotionEntry(DataInputStream in, boolean wide) throws IOException {
        UUID trainId = readUuid(in);
        long metaRev = in.readLong();
        if (metaRev < 0L) {
            throw new IOException("Negative metaRevision: " + metaRev);
        }
        DerailState.Status[] statuses = DerailState.Status.values();
        int statusOrd = in.readUnsignedByte();
        if (statusOrd >= statuses.length) {
            throw new IOException("Invalid DerailState.Status ordinal: " + statusOrd);
        }
        DerailState.Status derailStatus = statuses[statusOrd];
        int flags = in.readUnsignedByte();
        if ((flags & ~0x1F) != 0) {
            throw new IOException("Unknown TrainMotionEntry flag bits: 0x" + Integer.toHexString(flags));
        }
        boolean onTrack = (flags & FLAG_ON_TRACK) != 0;
        boolean stopped = (flags & FLAG_STOPPED) != 0;
        boolean hasRouteEdges = (flags & FLAG_HAS_ROUTE_EDGES) != 0;
        boolean hasFallbackPoses = (flags & FLAG_HAS_FALLBACK_POSES) != 0;
        boolean anchorForward = (flags & FLAG_ANCHOR_FORWARD) != 0;

        float speedMps = readFiniteFloat(in, "speedMps");
        float accelMps2 = readFiniteFloat(in, "accelMps2");

        long anchorEdgeId = 0L;
        double anchorEdgeDistM = 0.0;
        int routeRevision = 0;
        List<Float> bogeyOffsets = List.of();
        if (onTrack) {
            anchorEdgeId = in.readLong();
            anchorEdgeDistM = readFiniteDouble(in, "anchorEdgeDistM");
            routeRevision = in.readInt();
            int offsetCount = readCount(in, wide, Float.BYTES, "bogeyOffsetCount");
            List<Float> offsets = new ArrayList<>(Math.min(offsetCount, 32));
            for (int i = 0; i < offsetCount; i++) {
                offsets.add(readFiniteFloat(in, "bogeyOffset"));
            }
            bogeyOffsets = offsets;
        }

        List<RouteEdgeRef> routeEdges = List.of();
        if (hasRouteEdges) {
            int edgeCount = readCount(in, wide, 9, "routeEdgeCount");
            List<RouteEdgeRef> edges = new ArrayList<>(Math.min(edgeCount, 64));
            for (int i = 0; i < edgeCount; i++) {
                edges.add(new RouteEdgeRef(in.readLong(), in.readBoolean()));
            }
            routeEdges = edges;
        }

        List<FallbackCarriagePose> fallbackPoses = List.of();
        if (hasFallbackPoses) {
            int carCount = readCount(in, wide, 54, "fallbackCarriageCount");
            List<FallbackCarriagePose> cars = new ArrayList<>(Math.min(carCount, 16));
            for (int i = 0; i < carCount; i++) {
                UUID carId = readUuid(in);
                double cx = readFiniteDouble(in, "carPosX");
                double cy = readFiniteDouble(in, "carPosY");
                double cz = readFiniteDouble(in, "carPosZ");
                float yaw = readFiniteFloat(in, "yaw");
                float pitch = readFiniteFloat(in, "pitch");
                float roll = readFiniteFloat(in, "roll");
                int bogeyCount = readCount(in, wide, 68, "fallbackBogeyCount");
                List<FallbackBogeyPose> bogeys = new ArrayList<>(Math.min(bogeyCount, 8));
                for (int j = 0; j < bogeyCount; j++) {
                    UUID bogeyId = readUuid(in);
                    double bx = readFiniteDouble(in, "bogeyPosX");
                    double by = readFiniteDouble(in, "bogeyPosY");
                    double bz = readFiniteDouble(in, "bogeyPosZ");
                    float tx = readFiniteFloat(in, "tanX");
                    float ty = readFiniteFloat(in, "tanY");
                    float tz = readFiniteFloat(in, "tanZ");
                    float ux = readFiniteFloat(in, "upX");
                    float uy = readFiniteFloat(in, "upY");
                    float uz = readFiniteFloat(in, "upZ");
                    float rpm = readFiniteFloat(in, "wheelRpm");
                    bogeys.add(new FallbackBogeyPose(bogeyId, bx, by, bz, tx, ty, tz, ux, uy, uz, rpm));
                }
                cars.add(new FallbackCarriagePose(carId, cx, cy, cz, yaw, pitch, roll, bogeys));
            }
            fallbackPoses = cars;
        }

        return new TrainMotionEntry(
                trainId, metaRev, derailStatus, onTrack, stopped, speedMps, accelMps2,
                anchorEdgeId, anchorForward, anchorEdgeDistM, routeRevision,
                routeEdges, bogeyOffsets, fallbackPoses);
    }
}
