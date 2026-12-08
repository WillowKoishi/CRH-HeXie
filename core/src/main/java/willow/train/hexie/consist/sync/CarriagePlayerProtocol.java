package willow.train.hexie.consist.sync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java Z2/Z3 wire protocol synchronizing carriage-block-relative player positions and login/seat handoffs:
 * <ul>
 *   <li>{@link #PLAYER_RELATIVE_MOVE_C2S}: pure-client authoritative report of a player's local feet
 *       relative to a carriage's block grid (or a single world-space exit report upon detaching);
 *       trusted by the server with zero server-side carriage collision or carry validation.</li>
 *   <li>{@link #PLAYER_RESTORE_ACK_C2S}: explicit client acknowledgement completing a server-initiated
 *       login placement handoff before subsequent attached or world-exit reports (1:1 parity with
 *       {@code CarriageRestoreAckPacket}).</li>
 *   <li>{@link #PLAYER_RELATIVE_STATE_S2C}: server relay broadcasting attached players' carriage-local
 *       coordinates to observers (so remote players stay locked smoothly inside fast-moving trains),
 *       and delivering login relative-position restoration ({@code restore = true}) to reconnecting owners.</li>
 * </ul>
 *
 * <p>All decoders enforce exact byte-length bounds, strict boolean wire bytes ({@code 0}/{@code 1}),
 * trailing-byte rejection, finite floating-point coordinates/angles, and non-nil UUID invariants.</p>
 */
public final class CarriagePlayerProtocol {
    public static final PacketId PLAYER_RELATIVE_MOVE_C2S =
            PacketId.hexie("consist/player_rel_move_c2s");
    public static final PacketId PLAYER_RESTORE_ACK_C2S =
            PacketId.hexie("consist/player_restore_ack_c2s");
    public static final PacketId PLAYER_RELATIVE_STATE_S2C =
            PacketId.hexie("consist/player_rel_state_s2c");

    /** Sentinel UUID used only when detached ({@code attached == false}) and no carriage UUID applies. */
    public static final UUID NIL_UUID = new UUID(0L, 0L);

    /** Exact wire byte length of {@link RelativeMoveC2S}: 1 + 16 + 24 + 4 + 4 + 1 + 24 + 8 = 82 bytes. */
    public static final int MOVE_PAYLOAD_BYTES = 82;
    /** Exact wire byte length of {@link RestoreAckC2S}: 8 bytes. */
    public static final int RESTORE_ACK_PAYLOAD_BYTES = 8;
    /** Exact wire byte length of {@link RelativeStateS2C}: 16 + 1 + 16 + 24 + 4 + 4 + 1 + 8 + 8 = 82 bytes. */
    public static final int STATE_PAYLOAD_BYTES = 82;

    /** Client -> Server relative movement / world-exit / optional piggybacked restore-ACK payload. */
    public record RelativeMoveC2S(
            boolean attached,
            UUID carriageId,
            Vec position,      // carriage-local block coordinates when attached; world exit coordinates when detached
            float yaw,         // carriage-relative yaw (deg) when attached; world yaw (deg) when detached
            float pitch,
            boolean onGround,
            Vec localDelta,    // carriage-local movement delta this tick
            long restoreToken  // 0 normally; matches S2C restoreToken to finish login handoff
    ) {
        public RelativeMoveC2S {
            carriageId = carriageId == null ? NIL_UUID : carriageId;
            if (attached && isNilUuid(carriageId)) {
                throw new IllegalArgumentException("Attached RelativeMoveC2S requires non-nil carriageId");
            }
            Objects.requireNonNull(position, "position");
            if (!isFinite(position)) {
                throw new IllegalArgumentException("Non-finite RelativeMoveC2S position: " + position);
            }
            if (!Float.isFinite(yaw)) {
                throw new IllegalArgumentException("Non-finite RelativeMoveC2S yaw: " + yaw);
            }
            if (!Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Non-finite RelativeMoveC2S pitch: " + pitch);
            }
            localDelta = localDelta == null ? Vec.ZERO : localDelta;
            if (!isFinite(localDelta)) {
                throw new IllegalArgumentException("Non-finite RelativeMoveC2S localDelta: " + localDelta);
            }
        }
    }

    /** Client -> Server acknowledgement completing a login placement handoff token. */
    public record RestoreAckC2S(long restoreToken) {}

    /** Server -> Client relative state broadcast (to remote observers) or login restore command (to owner). */
    public record RelativeStateS2C(
            UUID playerId,
            boolean attached,
            UUID carriageId,
            Vec position,      // carriage-local block coordinates when attached; world coordinates when detached
            float yaw,         // carriage-relative yaw (deg) when attached; world yaw (deg) when detached
            float pitch,
            boolean restore,   // true only for login relative-position recovery sent to the owning player
            long sampleTick,
            long restoreToken
    ) {
        public RelativeStateS2C {
            Objects.requireNonNull(playerId, "playerId");
            if (isNilUuid(playerId)) {
                throw new IllegalArgumentException("RelativeStateS2C requires non-nil playerId");
            }
            carriageId = carriageId == null ? NIL_UUID : carriageId;
            if (attached && isNilUuid(carriageId)) {
                throw new IllegalArgumentException("Attached RelativeStateS2C requires non-nil carriageId");
            }
            Objects.requireNonNull(position, "position");
            if (!isFinite(position)) {
                throw new IllegalArgumentException("Non-finite RelativeStateS2C position: " + position);
            }
            if (!Float.isFinite(yaw)) {
                throw new IllegalArgumentException("Non-finite RelativeStateS2C yaw: " + yaw);
            }
            if (!Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Non-finite RelativeStateS2C pitch: " + pitch);
            }
        }
    }

    public static final PacketCodec<RelativeMoveC2S> MOVE_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(RelativeMoveC2S message) {
            return encodeMove(message);
        }

        @Override
        public RelativeMoveC2S decode(byte[] payload) {
            return decodeMove(payload);
        }
    };

    public static final PacketCodec<RestoreAckC2S> RESTORE_ACK_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(RestoreAckC2S message) {
            return encodeRestoreAck(message);
        }

        @Override
        public RestoreAckC2S decode(byte[] payload) {
            return decodeRestoreAck(payload);
        }
    };

    public static final PacketCodec<RelativeStateS2C> STATE_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(RelativeStateS2C message) {
            return encodeState(message);
        }

        @Override
        public RelativeStateS2C decode(byte[] payload) {
            return decodeState(payload);
        }
    };

    private CarriagePlayerProtocol() {}

    public static boolean isNilUuid(UUID id) {
        return id == null || (id.getMostSignificantBits() == 0L && id.getLeastSignificantBits() == 0L);
    }

    public static boolean isFinite(Vec vec) {
        return vec != null
                && Double.isFinite(vec.x())
                && Double.isFinite(vec.y())
                && Double.isFinite(vec.z());
    }

    public static byte[] encodeMove(RelativeMoveC2S msg) {
        Objects.requireNonNull(msg, "msg");
        var baos = new ByteArrayOutputStream(MOVE_PAYLOAD_BYTES);
        try (var out = new DataOutputStream(baos)) {
            out.writeBoolean(msg.attached());
            writeUuid(out, msg.carriageId());
            writeVec(out, msg.position());
            out.writeFloat(msg.yaw());
            out.writeFloat(msg.pitch());
            out.writeBoolean(msg.onGround());
            writeVec(out, msg.localDelta());
            out.writeLong(msg.restoreToken());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return baos.toByteArray();
    }

    public static RelativeMoveC2S decodeMove(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException("Null RelativeMoveC2S payload");
        }
        if (bytes.length != MOVE_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "Invalid RelativeMoveC2S payload length: expected " + MOVE_PAYLOAD_BYTES + ", got " + bytes.length);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            boolean attached = readStrictBoolean(in, "attached");
            UUID carriageId = readUuid(in);
            if (attached && isNilUuid(carriageId)) {
                throw new IOException("Attached RelativeMoveC2S has nil carriageId");
            }
            Vec pos = readFiniteVec(in, "position");
            float yaw = readFiniteFloat(in, "yaw");
            float pitch = readFiniteFloat(in, "pitch");
            boolean onGround = readStrictBoolean(in, "onGround");
            Vec localDelta = readFiniteVec(in, "localDelta");
            long restoreToken = in.readLong();
            ensureNoTrailingBytes(in, "RelativeMoveC2S");
            return new RelativeMoveC2S(attached, carriageId, pos, yaw, pitch, onGround, localDelta, restoreToken);
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid RelativeMoveC2S payload", ex);
        }
    }

    public static byte[] encodeRestoreAck(RestoreAckC2S msg) {
        Objects.requireNonNull(msg, "msg");
        var baos = new ByteArrayOutputStream(RESTORE_ACK_PAYLOAD_BYTES);
        try (var out = new DataOutputStream(baos)) {
            out.writeLong(msg.restoreToken());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return baos.toByteArray();
    }

    public static RestoreAckC2S decodeRestoreAck(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException("Null RestoreAckC2S payload");
        }
        if (bytes.length != RESTORE_ACK_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "Invalid RestoreAckC2S payload length: expected " + RESTORE_ACK_PAYLOAD_BYTES + ", got " + bytes.length);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            long token = in.readLong();
            ensureNoTrailingBytes(in, "RestoreAckC2S");
            return new RestoreAckC2S(token);
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid RestoreAckC2S payload", ex);
        }
    }

    public static byte[] encodeState(RelativeStateS2C msg) {
        Objects.requireNonNull(msg, "msg");
        var baos = new ByteArrayOutputStream(STATE_PAYLOAD_BYTES);
        try (var out = new DataOutputStream(baos)) {
            writeUuid(out, msg.playerId());
            out.writeBoolean(msg.attached());
            writeUuid(out, msg.carriageId());
            writeVec(out, msg.position());
            out.writeFloat(msg.yaw());
            out.writeFloat(msg.pitch());
            out.writeBoolean(msg.restore());
            out.writeLong(msg.sampleTick());
            out.writeLong(msg.restoreToken());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return baos.toByteArray();
    }

    public static RelativeStateS2C decodeState(byte[] bytes) {
        if (bytes == null) {
            throw new IllegalArgumentException("Null RelativeStateS2C payload");
        }
        if (bytes.length != STATE_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "Invalid RelativeStateS2C payload length: expected " + STATE_PAYLOAD_BYTES + ", got " + bytes.length);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            UUID playerId = readUuid(in);
            if (isNilUuid(playerId)) {
                throw new IOException("RelativeStateS2C has nil playerId");
            }
            boolean attached = readStrictBoolean(in, "attached");
            UUID carriageId = readUuid(in);
            if (attached && isNilUuid(carriageId)) {
                throw new IOException("Attached RelativeStateS2C has nil carriageId");
            }
            Vec pos = readFiniteVec(in, "position");
            float yaw = readFiniteFloat(in, "yaw");
            float pitch = readFiniteFloat(in, "pitch");
            boolean restore = readStrictBoolean(in, "restore");
            long sampleTick = in.readLong();
            long restoreToken = in.readLong();
            ensureNoTrailingBytes(in, "RelativeStateS2C");
            return new RelativeStateS2C(
                    playerId, attached, carriageId, pos, yaw, pitch, restore, sampleTick, restoreToken);
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid RelativeStateS2C payload", ex);
        }
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeVec(DataOutputStream out, Vec v) throws IOException {
        out.writeDouble(v.x());
        out.writeDouble(v.y());
        out.writeDouble(v.z());
    }

    private static Vec readFiniteVec(DataInputStream in, String field) throws IOException {
        double x = in.readDouble();
        double y = in.readDouble();
        double z = in.readDouble();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IOException("Non-finite " + field + ": (" + x + ", " + y + ", " + z + ")");
        }
        return new Vec(x, y, z);
    }

    private static float readFiniteFloat(DataInputStream in, String field) throws IOException {
        float value = in.readFloat();
        if (!Float.isFinite(value)) {
            throw new IOException("Non-finite " + field + ": " + value);
        }
        return value;
    }

    private static boolean readStrictBoolean(DataInputStream in, String field) throws IOException {
        int raw = in.readUnsignedByte();
        if (raw == 0) return false;
        if (raw == 1) return true;
        throw new IOException("Invalid boolean wire byte for " + field + ": " + raw);
    }

    private static void ensureNoTrailingBytes(DataInputStream in, String packetName) throws IOException {
        if (in.read() != -1) {
            throw new IOException("Trailing bytes in " + packetName + " payload");
        }
    }
}
