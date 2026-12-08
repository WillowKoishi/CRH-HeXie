package willow.train.hexie.running.bogey;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;

/**
 * Pure-Java API-1 network protocol for the Harmony Wrench (和谐扳手), strictly matching
 * original {@code FloorHeightPacket} server-authoritative session semantics:
 * <ul>
 *   <li>{@link #APPLY_C2S}: carries ONLY {@code (offhand, hotbarSlot, value, action)} — ZERO
 *       client-supplied {@code carriageId}, {@code hasTargetPos}, or {@code targetCell}. All targets
 *       are owned authoritatively by server-side {@link WrenchSessionController}.</li>
 *   <li>{@link #OPEN_SLIDER_S2C}: initial slider-open handshake for running carriages; subsequent
 *       confirmation/cancellation STILL resolves exclusively against server-side
 *       {@link WrenchSessionController}.</li>
 *   <li>ZERO {@code CYCLE_MODE_C2S} (mode cycling is Shift+Right-Click only).</li>
 * </ul>
 */
public final class WrenchProtocol {
    public static final PacketId APPLY_C2S = PacketId.hexie("wrench_apply");
    public static final PacketId OPEN_SLIDER_S2C = PacketId.hexie("wrench_open_slider");

    public static final int MODE_HEIGHT = 0;
    public static final int MODE_LONGITUDINAL = 1;
    public static final int MODE_DOOR_DIRECTION = 2;

    private static final int APPLY_BYTES = 1 + 4 + 4 + 1;
    private static final int OPEN_SLIDER_BYTES = 1 + 4 + 1 + 4;

    /** Exact 1:1 port of {@code FloorHeightPacketAction}. */
    public enum Action {
        OPEN,
        CONFIRM,
        CANCEL,
        CONFIRM_DOOR_DIRECTION;

        public static Action fromOrdinal(int ordinal) {
            Action[] values = values();
            if (ordinal < 0 || ordinal >= values.length) {
                throw new IllegalArgumentException("Invalid WrenchProtocol.Action ordinal: " + ordinal);
            }
            return values[ordinal];
        }
    }

    /**
     * Exact 1:1 C2S payload matching {@code FloorHeightPacket(hand, hotbarSlot, height, action)}.
     * Server resolves target block/door/carriage authoritatively from {@link WrenchSessionController}.
     */
    public record ApplyMsg(
            boolean offhand,
            int hotbarSlot,
            int value,
            Action action
    ) {
        public ApplyMsg {
            Objects.requireNonNull(action, "action");
        }

        public ApplyMsg(boolean offhand, int hotbarSlot, int value) {
            this(offhand, hotbarSlot, value, Action.CONFIRM);
        }
    }

    /**
     * S2C initial slider-open handshake for running carriages carrying only the hand, slot,
     * slider mode ordinal ({@link #MODE_HEIGHT}/{@link #MODE_LONGITUDINAL}/{@link #MODE_DOOR_DIRECTION}),
     * and server-authoritative initial slider value.
     */
    public record OpenSliderMsg(
            boolean offhand,
            int hotbarSlot,
            int modeOrdinal,
            int initialValue
    ) {
        public OpenSliderMsg {
            if (!isValidSliderModeOrdinal(modeOrdinal)) {
                throw new IllegalArgumentException("Invalid slider mode ordinal: " + modeOrdinal);
            }
        }
    }

    public static boolean isValidSliderModeOrdinal(int modeOrdinal) {
        return modeOrdinal == MODE_HEIGHT
                || modeOrdinal == MODE_LONGITUDINAL
                || modeOrdinal == MODE_DOOR_DIRECTION;
    }

    public static final PacketCodec<ApplyMsg> APPLY_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(ApplyMsg msg) {
            Objects.requireNonNull(msg, "msg");
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(APPLY_BYTES);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeBoolean(msg.offhand());
                out.writeInt(msg.hotbarSlot());
                out.writeInt(msg.value());
                out.writeByte(msg.action().ordinal());
                return baos.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public ApplyMsg decode(byte[] bytes) {
            if (bytes == null || bytes.length != APPLY_BYTES) {
                throw new IllegalArgumentException("Invalid WrenchProtocol.ApplyMsg length: "
                        + (bytes == null ? -1 : bytes.length));
            }
            try {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
                boolean offhand = in.readBoolean();
                int hotbarSlot = in.readInt();
                int value = in.readInt();
                Action action = Action.fromOrdinal(in.readUnsignedByte());
                return new ApplyMsg(offhand, hotbarSlot, value, action);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    };

    public static final PacketCodec<OpenSliderMsg> OPEN_SLIDER_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(OpenSliderMsg msg) {
            Objects.requireNonNull(msg, "msg");
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(OPEN_SLIDER_BYTES);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeBoolean(msg.offhand());
                out.writeInt(msg.hotbarSlot());
                out.writeByte(msg.modeOrdinal());
                out.writeInt(msg.initialValue());
                return baos.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public OpenSliderMsg decode(byte[] bytes) {
            if (bytes == null || bytes.length != OPEN_SLIDER_BYTES) {
                throw new IllegalArgumentException("Invalid WrenchProtocol.OpenSliderMsg length: "
                        + (bytes == null ? -1 : bytes.length));
            }
            try {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
                boolean offhand = in.readBoolean();
                int hotbarSlot = in.readInt();
                int modeOrdinal = in.readUnsignedByte();
                int initialValue = in.readInt();
                return new OpenSliderMsg(offhand, hotbarSlot, modeOrdinal, initialValue);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    };

    private WrenchProtocol() {}
}
