package willow.train.hexie.consist.sync;

import static willow.train.hexie.base.network.PacketIO.readFiniteFloat;
import static willow.train.hexie.base.network.PacketIO.readUuid;
import static willow.train.hexie.base.network.PacketIO.writeUuid;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.network.StreamPacketCodec;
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

    public static final PacketCodec<RelativeMoveC2S> MOVE_CODEC = new StreamPacketCodec<>("RelativeMoveC2S payload", MOVE_PAYLOAD_BYTES) {
        @Override
        protected void write(DataOutputStream out, RelativeMoveC2S msg) throws IOException {
            out.writeBoolean(msg.attached());
            writeUuid(out, msg.carriageId());
            writeVec(out, msg.position());
            out.writeFloat(msg.yaw());
            out.writeFloat(msg.pitch());
            out.writeBoolean(msg.onGround());
            writeVec(out, msg.localDelta());
            out.writeLong(msg.restoreToken());
        }

        @Override
        protected RelativeMoveC2S read(DataInputStream in) throws IOException {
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
            return new RelativeMoveC2S(attached, carriageId, pos, yaw, pitch, onGround, localDelta, restoreToken);
        }
    };

    public static final PacketCodec<RestoreAckC2S> RESTORE_ACK_CODEC = new StreamPacketCodec<>("RestoreAckC2S payload", RESTORE_ACK_PAYLOAD_BYTES) {
        @Override
        protected void write(DataOutputStream out, RestoreAckC2S msg) throws IOException {
            out.writeLong(msg.restoreToken());
        }

        @Override
        protected RestoreAckC2S read(DataInputStream in) throws IOException {
            long token = in.readLong();
            return new RestoreAckC2S(token);
        }
    };

    public static final PacketCodec<RelativeStateS2C> STATE_CODEC = new StreamPacketCodec<>("RelativeStateS2C payload", STATE_PAYLOAD_BYTES) {
        @Override
        protected void write(DataOutputStream out, RelativeStateS2C msg) throws IOException {
            writeUuid(out, msg.playerId());
            out.writeBoolean(msg.attached());
            writeUuid(out, msg.carriageId());
            writeVec(out, msg.position());
            out.writeFloat(msg.yaw());
            out.writeFloat(msg.pitch());
            out.writeBoolean(msg.restore());
            out.writeLong(msg.sampleTick());
            out.writeLong(msg.restoreToken());
        }

        @Override
        protected RelativeStateS2C read(DataInputStream in) throws IOException {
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
            return new RelativeStateS2C(
                    playerId, attached, carriageId, pos, yaw, pitch, restore, sampleTick, restoreToken);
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
        return MOVE_CODEC.encode(msg);
    }

    public static RelativeMoveC2S decodeMove(byte[] bytes) {
        return MOVE_CODEC.decode(bytes);
    }

    public static byte[] encodeRestoreAck(RestoreAckC2S msg) {
        return RESTORE_ACK_CODEC.encode(msg);
    }

    public static RestoreAckC2S decodeRestoreAck(byte[] bytes) {
        return RESTORE_ACK_CODEC.decode(bytes);
    }

    public static byte[] encodeState(RelativeStateS2C msg) {
        return STATE_CODEC.encode(msg);
    }

    public static RelativeStateS2C decodeState(byte[] bytes) {
        return STATE_CODEC.decode(bytes);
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

    private static boolean readStrictBoolean(DataInputStream in, String field) throws IOException {
        int raw = in.readUnsignedByte();
        if (raw == 0) return false;
        if (raw == 1) return true;
        throw new IOException("Invalid boolean wire byte for " + field + ": " + raw);
    }
}
