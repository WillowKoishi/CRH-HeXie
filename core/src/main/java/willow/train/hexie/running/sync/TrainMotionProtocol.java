package willow.train.hexie.running.sync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.consist.model.DerailState;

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

    public static final int MAX_TRAINS_PER_BATCH = 4_096;
    public static final int MAX_CARRIAGES_PER_TRAIN = 256;
    public static final int MAX_BOGEYS_PER_CARRIAGE = 64;
    public static final int MAX_BOGEYS_PER_TRAIN = 2_048;
    public static final int MAX_ROUTE_EDGES = 4_096;
    public static final int MAX_ID_BYTES = 512;

    private static final int FLAG_ON_TRACK = 1 << 0;
    private static final int FLAG_STOPPED = 1 << 1;
    private static final int FLAG_HAS_ROUTE_EDGES = 1 << 2;
    private static final int FLAG_HAS_FALLBACK_POSES = 1 << 3;
    private static final int FLAG_ANCHOR_FORWARD = 1 << 4;

    public static final PacketId TRAIN_META_S2C = PacketId.hexie("running_train_meta");
    public static final PacketId TRAIN_MOTION_S2C = PacketId.hexie("running_train_motion");

    private TrainMotionProtocol() {}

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
            if (!Float.isFinite(wheelRadiusM) || wheelRadiusM <= 0.0f) {
                throw new IllegalArgumentException("BogeyMeta wheelRadiusM must be positive finite: " + wheelRadiusM);
            }
            if (!Float.isFinite(mountX) || !Float.isFinite(mountY) || !Float.isFinite(mountZ)) {
                throw new IllegalArgumentException("BogeyMeta mount coordinates must be finite");
            }
            if (!Float.isFinite(trackPivotX) || !Float.isFinite(trackPivotY) || !Float.isFinite(trackPivotZ)) {
                throw new IllegalArgumentException("BogeyMeta trackPivot coordinates must be finite");
            }
        }
    }

    /** Static per-carriage metadata sent only on train join/topology/floor-height change. */
    public record CarriageMeta(
            UUID carriageId,
            boolean reversed,
            float floorOffsetM,
            List<BogeyMeta> bogeys) {
        public CarriageMeta {
            Objects.requireNonNull(carriageId, "carriageId");
            if (!Float.isFinite(floorOffsetM)) {
                throw new IllegalArgumentException("CarriageMeta floorOffsetM must be finite: " + floorOffsetM);
            }
            bogeys = List.copyOf(bogeys);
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

    public static final PacketCodec<TrainMetaMsg> TRAIN_META_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(TrainMetaMsg msg) {
            Objects.requireNonNull(msg, "msg");
            requireEncodeCount(msg.carriages().size(), MAX_CARRIAGES_PER_TRAIN, "carriageCount");
            return writeBytes(out -> {
                out.writeByte(FORMAT_V2);
                writeUuid(out, msg.trainId());
                out.writeLong(msg.metaRevision());
                writeString(out, msg.dimensionId(), MAX_ID_BYTES);
                out.writeShort(msg.carriages().size());
                for (CarriageMeta cm : msg.carriages()) {
                    requireEncodeCount(cm.bogeys().size(), MAX_BOGEYS_PER_CARRIAGE, "bogeyCount");
                    writeUuid(out, cm.carriageId());
                    out.writeBoolean(cm.reversed());
                    out.writeFloat(cm.floorOffsetM());
                    out.writeShort(cm.bogeys().size());
                    for (BogeyMeta bm : cm.bogeys()) {
                        writeUuid(out, bm.bogeyId());
                        writeString(out, bm.modelId(), MAX_ID_BYTES);
                        out.writeFloat(bm.wheelRadiusM());
                        out.writeBoolean(bm.reversed());
                        out.writeFloat(bm.mountX());
                        out.writeFloat(bm.mountY());
                        out.writeFloat(bm.mountZ());
                        out.writeFloat(bm.trackPivotX());
                        out.writeFloat(bm.trackPivotY());
                        out.writeFloat(bm.trackPivotZ());
                    }
                }
            });
        }

        @Override public TrainMetaMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> {
                int version = in.readUnsignedByte();
                if (version != FORMAT_V1 && version != FORMAT_V2) {
                    throw new IOException("Unsupported TrainMetaMsg format version: " + version);
                }
                UUID trainId = readUuid(in);
                long metaRev = in.readLong();
                if (metaRev < 0L) {
                    throw new IOException("Negative metaRevision: " + metaRev);
                }
                String dimId = readString(in, MAX_ID_BYTES);
                int carCount = requireBounded(in.readUnsignedShort(), MAX_CARRIAGES_PER_TRAIN, "carriageCount");
                List<CarriageMeta> carriages = new ArrayList<>(Math.min(carCount, 32));
                for (int i = 0; i < carCount; i++) {
                    UUID carId = readUuid(in);
                    boolean carRev = in.readBoolean();
                    float floorOffset = readFiniteFloat(in, "floorOffsetM");
                    int bogeyCount = requireBounded(in.readUnsignedShort(), MAX_BOGEYS_PER_CARRIAGE, "bogeyCount");
                    List<BogeyMeta> bogeys = new ArrayList<>(Math.min(bogeyCount, 8));
                    for (int j = 0; j < bogeyCount; j++) {
                        UUID bogeyId = readUuid(in);
                        String modelId = readString(in, MAX_ID_BYTES);
                        float wheelRadius = readFiniteFloat(in, "wheelRadiusM");
                        if (wheelRadius <= 0.0f) {
                            throw new IOException("Non-positive wheelRadiusM: " + wheelRadius);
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
                    carriages.add(new CarriageMeta(carId, carRev, floorOffset, bogeys));
                }
                return new TrainMetaMsg(trainId, metaRev, dimId, carriages);
            });
        }
    };

    public static final PacketCodec<TrainMotionBatchMsg> TRAIN_MOTION_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(TrainMotionBatchMsg msg) {
            Objects.requireNonNull(msg, "msg");
            requireEncodeCount(msg.updatedTrains().size(), MAX_TRAINS_PER_BATCH, "updatedTrainCount");
            requireEncodeCount(msg.removedTrainIds().size(), MAX_TRAINS_PER_BATCH, "removedTrainCount");
            return writeBytes(out -> {
                out.writeByte(FORMAT_V1);
                out.writeLong(msg.serverTick());
                out.writeShort(msg.updatedTrains().size());
                out.writeShort(msg.removedTrainIds().size());
                for (TrainMotionEntry entry : msg.updatedTrains()) {
                    writeMotionEntry(out, entry);
                }
                for (UUID removed : msg.removedTrainIds()) {
                    writeUuid(out, Objects.requireNonNull(removed, "removedTrainId"));
                }
            });
        }

        @Override public TrainMotionBatchMsg decode(byte[] bytes) {
            return readBytes(bytes, in -> {
                int version = in.readUnsignedByte();
                if (version != FORMAT_V1) {
                    throw new IOException("Unsupported TrainMotionBatchMsg format version: " + version);
                }
                long serverTick = in.readLong();
                int updatedCount = requireBounded(in.readUnsignedShort(), MAX_TRAINS_PER_BATCH, "updatedTrainCount");
                int removedCount = requireBounded(in.readUnsignedShort(), MAX_TRAINS_PER_BATCH, "removedTrainCount");
                List<TrainMotionEntry> updated = new ArrayList<>(Math.min(updatedCount, 32));
                for (int i = 0; i < updatedCount; i++) {
                    updated.add(readMotionEntry(in));
                }
                List<UUID> removed = new ArrayList<>(Math.min(removedCount, 32));
                for (int i = 0; i < removedCount; i++) {
                    removed.add(readUuid(in));
                }
                return new TrainMotionBatchMsg(serverTick, updated, removed);
            });
        }
    };

    private static void writeMotionEntry(DataOutputStream out, TrainMotionEntry e) throws IOException {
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
            requireEncodeCount(e.bogeyOffsetsFromAnchorM().size(), MAX_BOGEYS_PER_TRAIN, "bogeyOffsetCount");
            out.writeShort(e.bogeyOffsetsFromAnchorM().size());
            for (float offset : e.bogeyOffsetsFromAnchorM()) {
                out.writeFloat(offset);
            }
        }
        if (hasRouteEdges) {
            requireEncodeCount(e.routeEdges().size(), MAX_ROUTE_EDGES, "routeEdgeCount");
            out.writeShort(e.routeEdges().size());
            for (RouteEdgeRef ref : e.routeEdges()) {
                out.writeLong(ref.edgeId());
                out.writeBoolean(ref.forward());
            }
        }
        if (hasFallbackPoses) {
            requireEncodeCount(e.fallbackPoses().size(), MAX_CARRIAGES_PER_TRAIN, "fallbackCarriageCount");
            out.writeShort(e.fallbackPoses().size());
            for (FallbackCarriagePose car : e.fallbackPoses()) {
                writeUuid(out, car.carriageId());
                out.writeDouble(car.posX());
                out.writeDouble(car.posY());
                out.writeDouble(car.posZ());
                out.writeFloat(car.yaw());
                out.writeFloat(car.pitch());
                out.writeFloat(car.roll());
                requireEncodeCount(car.bogeys().size(), MAX_BOGEYS_PER_CARRIAGE, "fallbackBogeyCount");
                out.writeShort(car.bogeys().size());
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

    private static TrainMotionEntry readMotionEntry(DataInputStream in) throws IOException {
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
            int offsetCount = requireBounded(in.readUnsignedShort(), MAX_BOGEYS_PER_TRAIN, "bogeyOffsetCount");
            List<Float> offsets = new ArrayList<>(Math.min(offsetCount, 32));
            for (int i = 0; i < offsetCount; i++) {
                offsets.add(readFiniteFloat(in, "bogeyOffset"));
            }
            bogeyOffsets = offsets;
        }

        List<RouteEdgeRef> routeEdges = List.of();
        if (hasRouteEdges) {
            int edgeCount = requireBounded(in.readUnsignedShort(), MAX_ROUTE_EDGES, "routeEdgeCount");
            List<RouteEdgeRef> edges = new ArrayList<>(Math.min(edgeCount, 64));
            for (int i = 0; i < edgeCount; i++) {
                edges.add(new RouteEdgeRef(in.readLong(), in.readBoolean()));
            }
            routeEdges = edges;
        }

        List<FallbackCarriagePose> fallbackPoses = List.of();
        if (hasFallbackPoses) {
            int carCount = requireBounded(in.readUnsignedShort(), MAX_CARRIAGES_PER_TRAIN, "fallbackCarriageCount");
            List<FallbackCarriagePose> cars = new ArrayList<>(Math.min(carCount, 16));
            for (int i = 0; i < carCount; i++) {
                UUID carId = readUuid(in);
                double cx = readFiniteDouble(in, "carPosX");
                double cy = readFiniteDouble(in, "carPosY");
                double cz = readFiniteDouble(in, "carPosZ");
                float yaw = readFiniteFloat(in, "yaw");
                float pitch = readFiniteFloat(in, "pitch");
                float roll = readFiniteFloat(in, "roll");
                int bogeyCount = requireBounded(in.readUnsignedShort(), MAX_BOGEYS_PER_CARRIAGE, "fallbackBogeyCount");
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

    @FunctionalInterface private interface Writer { void write(DataOutputStream out) throws IOException; }
    @FunctionalInterface private interface Reader<T> { T read(DataInputStream in) throws IOException; }

    private static byte[] writeBytes(Writer writer) {
        var baos = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(baos)) {
            writer.write(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return baos.toByteArray();
    }

    private static <T> T readBytes(byte[] bytes, Reader<T> reader) {
        if (bytes == null) {
            throw new IllegalArgumentException("Null train motion sync packet");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            T value = reader.read(in);
            if (in.read() != -1) {
                throw new IOException("Trailing train motion payload bytes");
            }
            return value;
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid train motion sync packet", e);
        }
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeString(DataOutputStream out, String text, int maxBytes) throws IOException {
        byte[] b = Objects.requireNonNull(text, "text").getBytes(StandardCharsets.UTF_8);
        if (b.length > maxBytes) {
            throw new IOException("UTF-8 string exceeds max length " + maxBytes + ": " + b.length);
        }
        out.writeInt(b.length);
        if (b.length > 0) {
            out.write(b);
        }
    }

    private static String readString(DataInputStream in, int maxBytes) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes || len > in.available()) {
            throw new EOFException("Invalid string length (max=" + maxBytes + "): " + len);
        }
        if (len == 0) return "";
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, StandardCharsets.UTF_8);
    }

    private static float readFiniteFloat(DataInputStream in, String label) throws IOException {
        float v = in.readFloat();
        if (!Float.isFinite(v)) {
            throw new IOException("Non-finite " + label + ": " + v);
        }
        return v;
    }

    private static double readFiniteDouble(DataInputStream in, String label) throws IOException {
        double v = in.readDouble();
        if (!Double.isFinite(v)) {
            throw new IOException("Non-finite " + label + ": " + v);
        }
        return v;
    }

    private static int requireBounded(int count, int max, String label) throws IOException {
        if (count < 0 || count > max) {
            throw new IOException(label + " out of bounds (max=" + max + "): " + count);
        }
        return count;
    }

    private static void requireEncodeCount(int count, int max, String label) {
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(label + " out of bounds (max=" + max + "): " + count);
        }
    }
}
