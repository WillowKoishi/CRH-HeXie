package willow.train.hexie.signage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java API-1 unified binary C2S protocol for ALL 10 carriage signage editors plus moving-carriage
 * editor-open requests ({@code D3-16}), replacing all 10 legacy {@code H:\hexie} C2S sign packets and
 * {@code CreatePanelEditorOpenPacket} with strong-typed records, sealed {@link EditTarget}
 * ({@link StaticTarget} | {@link MovingTarget}), container-ID validation, strict UTF-8 &amp; length
 * bounds, and zero raw SNBT strings.
 */
public final class SignageProtocol {
    public static final int FORMAT_V1 = 1;
    public static final int MAX_PAYLOAD_BYTES = 32_768;

    private static final int TARGET_STATIC = 1;
    private static final int TARGET_MOVING = 2;

    // Exact code-point & wire-byte upper bounds matching original H:\hexie packets
    public static final int MAX_SIGN_TEXT_CP     = SignTypography.MAX_SIGN_TEXT;      // 384
    public static final int MAX_MARKING_TEXT_CP  = SignTypography.MAX_MARKING_TEXT;   // 128
    public static final int MAX_PANEL_TEXT_WIRE  = 128;                               // PanelText(FriendlyByteBuf): 128
    public static final int MAX_FONT_ID_CP       = PanelTextData.MAX_FONT_LENGTH;     // 128
    public static final int MAX_HEAD_WIRE_CP     = SignTypography.MAX_HEAD_NUMBER * 2;// 64 (HeadNumberUpdatePacket)
    public static final int MAX_SS7D_DIGITS_CP   = 4;
    public static final int MAX_SS7D_UNIT_CP     = SignTypography.MAX_SS7D_UNIT;      // 12
    public static final int MAX_ENDFACE_FIELD_CP = SignDataModels.EndFace25gMarkings.MAX_FIELD_LENGTH; // 24

    // API-1 PacketIds for all 10 C2S editors + moving editor open request
    public static final PacketId CARRIAGE_TYPE_SIGN_UPDATE = PacketId.hexie("signage/carriage_type_sign_update");
    public static final PacketId CARRIAGE_NO_SIGN_UPDATE   = PacketId.hexie("signage/carriage_no_sign_update");
    public static final PacketId LACQUERED_BOARD_UPDATE    = PacketId.hexie("signage/lacquered_board_update");
    public static final PacketId TRAIN_SPEED_SIGN_UPDATE   = PacketId.hexie("signage/train_speed_sign_update");
    public static final PacketId CARRIAGE_NUMBER_UPDATE    = PacketId.hexie("signage/carriage_number_update");
    public static final PacketId PANEL_TEXT_UPDATE         = PacketId.hexie("signage/panel_text_update");
    public static final PacketId CARRIAGE_MARKING_UPDATE   = PacketId.hexie("signage/carriage_marking_update");
    public static final PacketId HEAD_NUMBER_UPDATE        = PacketId.hexie("signage/head_number_update");
    public static final PacketId SS7D_NUMBER_UPDATE        = PacketId.hexie("signage/ss7d_number_update");
    public static final PacketId END_FACE_25G_UPDATE       = PacketId.hexie("signage/end_face_25g_update");
    public static final PacketId OPEN_MOVING_EDITOR        = PacketId.hexie("signage/open_moving_editor");

    private SignageProtocol() {}

    // =========================================================================
    // Sealed Edit Target (Static World Cell vs Moving Carriage Cell)
    // =========================================================================

    public sealed interface EditTarget permits StaticTarget, MovingTarget {
        Cell cell();

        boolean isMoving();
    }

    public record StaticTarget(int x, int y, int z) implements EditTarget {
        public StaticTarget(Cell cell) {
            this(Objects.requireNonNull(cell, "cell").x(), cell.y(), cell.z());
        }

        @Override
        public Cell cell() {
            return new Cell(x, y, z);
        }

        @Override
        public boolean isMoving() {
            return false;
        }
    }

    public record MovingTarget(UUID carriageId, Cell cell) implements EditTarget {
        public MovingTarget {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(cell, "cell");
        }

        @Override
        public boolean isMoving() {
            return true;
        }
    }

    /**
     * Authoritative container-session check ({@code D3-16}) shared across all 10 C2S handlers:
     * requires matching {@code containerId}, live {@code stillValid}, and exact {@link EditTarget} match.
     */
    public static boolean validateContainerSession(
            int packetContainerId,
            int openContainerId,
            boolean stillValid,
            EditTarget openTarget,
            EditTarget packetTarget) {
        return stillValid
                && packetContainerId >= 0
                && packetContainerId == openContainerId
                && openTarget != null
                && openTarget.equals(packetTarget);
    }

    // =========================================================================
    // Strong-Typed C2S Submission Records (All 10 Signage Editors + Moving Open)
    // =========================================================================

    /** Editor #1: Traditional 5-field 25-series carriage type sign ({@code CarriageTypeSignUpdatePacket}). */
    public record CarriageTypeSignSubmit(
            int containerId,
            EditTarget target,
            String[] fields,
            int colorRgb
    ) {
        public static final int FIELD_COUNT = 5;

        public CarriageTypeSignSubmit {
            Objects.requireNonNull(target, "target");
            if (fields == null || fields.length != FIELD_COUNT) {
                throw new IllegalArgumentException("CarriageTypeSignSubmit requires exactly 5 fields");
            }
            String[] copy = new String[FIELD_COUNT];
            for (int i = 0; i < FIELD_COUNT; i++) {
                copy[i] = SignTypography.clean(fields[i], MAX_SIGN_TEXT_CP);
            }
            fields = copy;
            colorRgb &= 0xFFFFFF;
        }

        @Override
        public String[] fields() {
            return fields.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriageTypeSignSubmit that
                    && containerId == that.containerId
                    && colorRgb == that.colorRgb
                    && target.equals(that.target)
                    && Arrays.equals(fields, that.fields);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(containerId, target, colorRgb) + Arrays.hashCode(fields);
        }

        @Override
        public String toString() {
            return "CarriageTypeSignSubmit[containerId=" + containerId
                    + ", target=" + target
                    + ", fields=" + Arrays.toString(fields)
                    + ", colorRgb=0x" + Integer.toHexString(colorRgb) + "]";
        }
    }

    /** Editor #2: Traditional carriage number plaque ({@code CarriageNoSignUpdatePacket}). */
    public record CarriageNoSignSubmit(
            int containerId,
            EditTarget target,
            String message,
            int colorRgb,
            boolean left
    ) {
        public CarriageNoSignSubmit {
            Objects.requireNonNull(target, "target");
            message = SignTypography.clean(message, MAX_SIGN_TEXT_CP);
            colorRgb &= 0xFFFFFF;
        }
    }

    /** Editor #3: Traditional 16-slot lacquered route board ({@code LacqueredBoardPacket}). */
    public record LacqueredBoardSubmit(
            int containerId,
            EditTarget target,
            SignDataModels.LacqueredBoard board
    ) {
        public LacqueredBoardSubmit {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(board, "board");
        }
    }

    /** Editor #4: Traditional speed-limit slab sign ({@code TrainSpeedSignUpdatePacket}). */
    public record TrainSpeedSignSubmit(
            int containerId,
            EditTarget target,
            String speedText,
            int colorRgb,
            float xOffset,
            float yOffset,
            boolean xRevert,
            boolean yRevert
    ) {
        public TrainSpeedSignSubmit(int containerId, EditTarget target, String speedText, int colorRgb) {
            this(containerId, target, speedText, colorRgb, 0.0f, 0.0f, false, false);
        }

        public TrainSpeedSignSubmit(int containerId, EditTarget target, SignDataModels.TrainSpeedSign sign) {
            this(containerId, target,
                    Objects.requireNonNull(sign, "sign").speedText(),
                    sign.colorRgb(),
                    sign.xOffset(), sign.yOffset(),
                    sign.xRevert(), sign.yRevert());
        }

        public TrainSpeedSignSubmit {
            Objects.requireNonNull(target, "target");
            speedText = SignTypography.clean(speedText, MAX_SIGN_TEXT_CP);
            colorRgb &= 0xFFFFFF;
            if (!Float.isFinite(xOffset) || !Float.isFinite(yOffset)) {
                throw new IllegalArgumentException("TrainSpeedSign offsets must be finite");
            }
            xOffset = Math.max(-4.0f, Math.min(4.0f, xOffset));
            yOffset = Math.max(-4.0f, Math.min(4.0f, yOffset));
        }

        public SignDataModels.TrainSpeedSign toModel() {
            return new SignDataModels.TrainSpeedSign(speedText, colorRgb, xOffset, yOffset, xRevert, yRevert);
        }
    }

    /** Editor #5: Electronic 2-digit LED carriage number ({@code CarriageNumberUpdatePacket}). */
    public record CarriageNumberSubmit(
            int containerId,
            EditTarget target,
            String carriageNumber
    ) {
        public CarriageNumberSubmit {
            Objects.requireNonNull(target, "target");
            if (!PassengerCarriageNumber.valid(carriageNumber)) {
                throw new IllegalArgumentException("Invalid electronic carriage number: " + carriageNumber);
            }
        }
    }

    /** Editor #6: Custom exterior panel text label slot 0..1 ({@code PanelTextUpdatePacket}). */
    public record PanelTextSubmit(
            int containerId,
            EditTarget target,
            int slot,
            PanelTextData text
    ) {
        public PanelTextSubmit {
            Objects.requireNonNull(target, "target");
            if (slot < 0 || slot > 1) {
                throw new IllegalArgumentException("PanelText slot out of bounds (expected 0 or 1): " + slot);
            }
            Objects.requireNonNull(text, "text");
        }
    }

    /** Editor #7: Modern EMU 3-field or 25-series 5-field vehicle markings ({@code CarriageMarkingUpdatePacket}). */
    public record CarriageMarkingSubmit(
            int containerId,
            EditTarget target,
            PanelMarkingStyle style,
            String[] fields,
            int colorRgb,
            boolean descLeft
    ) {
        public CarriageMarkingSubmit {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(style, "style");
            int expected = style.fieldCount();
            if (fields == null || fields.length != expected) {
                throw new IllegalArgumentException(
                        "CarriageMarkingSubmit for " + style + " requires exactly " + expected + " fields");
            }
            String[] copy = new String[expected];
            for (int i = 0; i < expected; i++) {
                copy[i] = SignTypography.clean(fields[i], MAX_MARKING_TEXT_CP);
            }
            fields = copy;
            colorRgb &= 0xFFFFFF;
        }

        @Override
        public String[] fields() {
            return fields.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriageMarkingSubmit that
                    && containerId == that.containerId
                    && colorRgb == that.colorRgb
                    && descLeft == that.descLeft
                    && style == that.style
                    && target.equals(that.target)
                    && Arrays.equals(fields, that.fields);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(containerId, target, style, colorRgb, descLeft) + Arrays.hashCode(fields);
        }

        @Override
        public String toString() {
            return "CarriageMarkingSubmit[containerId=" + containerId
                    + ", target=" + target
                    + ", style=" + style
                    + ", fields=" + Arrays.toString(fields)
                    + ", colorRgb=0x" + Integer.toHexString(colorRgb)
                    + ", descLeft=" + descLeft + "]";
        }
    }

    /** Editor #8: CRH2A nose/head number plate ({@code HeadNumberUpdatePacket}). */
    public record HeadNumberSubmit(
            int containerId,
            EditTarget target,
            String headNumber
    ) {
        public HeadNumberSubmit {
            Objects.requireNonNull(target, "target");
            headNumber = SignTypography.clean(headNumber, SignTypography.MAX_HEAD_NUMBER);
        }
    }

    /** Editor #9: SS7D locomotive number plates, bureau/depot &amp; end mark ({@code SS7DNumberUpdatePacket}). */
    public record Ss7dNumberSubmit(
            int containerId,
            EditTarget target,
            SignDataModels.Ss7dNumberPlate plate
    ) {
        public Ss7dNumberSubmit {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(plate, "plate");
        }
    }

    /** Editor #10: 25G DC600V end-face markings &amp; emblem tint ({@code Carriage25EndFaceMarkingsPacket.UpdateC2S}). */
    public record EndFace25gSubmit(
            int containerId,
            EditTarget target,
            SignDataModels.EndFace25gMarkings markings
    ) {
        public EndFace25gSubmit {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(markings, "markings");
        }
    }

    /**
     * C2S request to open a server-validated signage editor on a moving carriage
     * (replaces {@code CreatePanelEditorOpenPacket} using carriage UUID + local cell &amp; ray hit).
     */
    public record OpenMovingEditorRequest(
            MovingTarget target,
            Cell clickedCell,
            Face hitFace,
            Vec localHitPoint,
            boolean offhand,
            boolean sneaking
    ) {
        public OpenMovingEditorRequest {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(clickedCell, "clickedCell");
            Objects.requireNonNull(hitFace, "hitFace");
            Objects.requireNonNull(localHitPoint, "localHitPoint");
            if (!Double.isFinite(localHitPoint.x())
                    || !Double.isFinite(localHitPoint.y())
                    || !Double.isFinite(localHitPoint.z())) {
                throw new IllegalArgumentException("OpenMovingEditorRequest localHitPoint must be finite");
            }
        }
    }

    // =========================================================================
    // PacketCodec Instances
    // =========================================================================

    public static final PacketCodec<CarriageTypeSignSubmit> CARRIAGE_TYPE_SIGN_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(CarriageTypeSignSubmit m) { return encodeCarriageTypeSign(m); }
        @Override public CarriageTypeSignSubmit decode(byte[] p) { return decodeCarriageTypeSign(p); }
    };

    public static final PacketCodec<CarriageNoSignSubmit> CARRIAGE_NO_SIGN_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(CarriageNoSignSubmit m) { return encodeCarriageNoSign(m); }
        @Override public CarriageNoSignSubmit decode(byte[] p) { return decodeCarriageNoSign(p); }
    };

    public static final PacketCodec<LacqueredBoardSubmit> LACQUERED_BOARD_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(LacqueredBoardSubmit m) { return encodeLacqueredBoard(m); }
        @Override public LacqueredBoardSubmit decode(byte[] p) { return decodeLacqueredBoard(p); }
    };

    public static final PacketCodec<TrainSpeedSignSubmit> TRAIN_SPEED_SIGN_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(TrainSpeedSignSubmit m) { return encodeTrainSpeedSign(m); }
        @Override public TrainSpeedSignSubmit decode(byte[] p) { return decodeTrainSpeedSign(p); }
    };

    public static final PacketCodec<CarriageNumberSubmit> CARRIAGE_NUMBER_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(CarriageNumberSubmit m) { return encodeCarriageNumber(m); }
        @Override public CarriageNumberSubmit decode(byte[] p) { return decodeCarriageNumber(p); }
    };

    public static final PacketCodec<PanelTextSubmit> PANEL_TEXT_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(PanelTextSubmit m) { return encodePanelText(m); }
        @Override public PanelTextSubmit decode(byte[] p) { return decodePanelText(p); }
    };

    public static final PacketCodec<CarriageMarkingSubmit> CARRIAGE_MARKING_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(CarriageMarkingSubmit m) { return encodeCarriageMarking(m); }
        @Override public CarriageMarkingSubmit decode(byte[] p) { return decodeCarriageMarking(p); }
    };

    public static final PacketCodec<HeadNumberSubmit> HEAD_NUMBER_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(HeadNumberSubmit m) { return encodeHeadNumber(m); }
        @Override public HeadNumberSubmit decode(byte[] p) { return decodeHeadNumber(p); }
    };

    public static final PacketCodec<Ss7dNumberSubmit> SS7D_NUMBER_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(Ss7dNumberSubmit m) { return encodeSs7dNumber(m); }
        @Override public Ss7dNumberSubmit decode(byte[] p) { return decodeSs7dNumber(p); }
    };

    public static final PacketCodec<EndFace25gSubmit> END_FACE_25G_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(EndFace25gSubmit m) { return encodeEndFace25g(m); }
        @Override public EndFace25gSubmit decode(byte[] p) { return decodeEndFace25g(p); }
    };

    public static final PacketCodec<OpenMovingEditorRequest> OPEN_MOVING_EDITOR_CODEC = new PacketCodec<>() {
        @Override public byte[] encode(OpenMovingEditorRequest m) { return encodeOpenMovingEditor(m); }
        @Override public OpenMovingEditorRequest decode(byte[] p) { return decodeOpenMovingEditor(p); }
    };

    // =========================================================================
    // Symmetric Binary Encode / Decode Methods (All 10 Editors + Moving Open)
    // =========================================================================

    // --- #1 CarriageTypeSign ---

    public static byte[] encodeCarriageTypeSign(CarriageTypeSignSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            String[] fields = submit.fields();
            for (int i = 0; i < CarriageTypeSignSubmit.FIELD_COUNT; i++) {
                writeBoundedUtf8(out, fields[i], MAX_SIGN_TEXT_CP);
            }
            out.writeInt(submit.colorRgb() & 0xFFFFFF);
        });
    }

    public static CarriageTypeSignSubmit decodeCarriageTypeSign(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String[] fields = new String[CarriageTypeSignSubmit.FIELD_COUNT];
            for (int i = 0; i < CarriageTypeSignSubmit.FIELD_COUNT; i++) {
                fields[i] = readBoundedUtf8(in, MAX_SIGN_TEXT_CP);
            }
            int colorRgb = in.readInt() & 0xFFFFFF;
            return new CarriageTypeSignSubmit(containerId, target, fields, colorRgb);
        });
    }

    // --- #2 CarriageNoSign ---

    public static byte[] encodeCarriageNoSign(CarriageNoSignSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            writeBoundedUtf8(out, submit.message(), MAX_SIGN_TEXT_CP);
            out.writeInt(submit.colorRgb() & 0xFFFFFF);
            out.writeBoolean(submit.left());
        });
    }

    public static CarriageNoSignSubmit decodeCarriageNoSign(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String message = readBoundedUtf8(in, MAX_SIGN_TEXT_CP);
            int colorRgb = in.readInt() & 0xFFFFFF;
            boolean left = in.readBoolean();
            return new CarriageNoSignSubmit(containerId, target, message, colorRgb, left);
        });
    }

    // --- #3 LacqueredBoard ---

    public static byte[] encodeLacqueredBoard(LacqueredBoardSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        SignDataModels.LacqueredBoard b = submit.board();
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            out.writeInt(b.boardType());
            List<String> msgs = b.messages();
            out.writeInt(msgs.size());
            for (int i = 0; i < msgs.size(); i++) {
                writeBoundedUtf8(out, msgs.get(i), MAX_SIGN_TEXT_CP);
            }
            out.writeDouble(b.xOffset());
            out.writeInt(b.beltColorRgb() & 0xFFFFFF);
            out.writeInt(b.textColorRgb() & 0xFFFFFF);
            out.writeInt(b.pinyinColorRgb() & 0xFFFFFF);
        });
    }

    public static LacqueredBoardSubmit decodeLacqueredBoard(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            int boardType = in.readInt();
            if (boardType < 0 || boardType > 64) {
                throw new IOException("LacqueredBoard boardType out of bounds: " + boardType);
            }
            int count = in.readInt();
            if (count < 0 || count > SignDataModels.LacqueredBoard.SLOT_COUNT) {
                throw new IOException("LacqueredBoard message slot count out of bounds: " + count);
            }
            String[] msgs = new String[count];
            for (int i = 0; i < count; i++) {
                msgs[i] = readBoundedUtf8(in, MAX_SIGN_TEXT_CP);
            }
            double xOffset = in.readDouble();
            if (!Double.isFinite(xOffset)) {
                throw new IOException("LacqueredBoard xOffset is not finite: " + xOffset);
            }
            int belt = in.readInt() & 0xFFFFFF;
            int text = in.readInt() & 0xFFFFFF;
            int pinyin = in.readInt() & 0xFFFFFF;
            SignDataModels.LacqueredBoard board = SignDataModels.LacqueredBoard.ofMessages(
                    boardType, msgs, belt, text, pinyin, xOffset);
            return new LacqueredBoardSubmit(containerId, target, board);
        });
    }

    // --- #4 TrainSpeedSign ---

    public static byte[] encodeTrainSpeedSign(TrainSpeedSignSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            writeBoundedUtf8(out, submit.speedText(), MAX_SIGN_TEXT_CP);
            out.writeInt(submit.colorRgb() & 0xFFFFFF);
            out.writeFloat(submit.xOffset());
            out.writeFloat(submit.yOffset());
            out.writeBoolean(submit.xRevert());
            out.writeBoolean(submit.yRevert());
        });
    }

    public static TrainSpeedSignSubmit decodeTrainSpeedSign(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String speedText = readBoundedUtf8(in, MAX_SIGN_TEXT_CP);
            int colorRgb = in.readInt() & 0xFFFFFF;
            float xOffset = in.readFloat();
            float yOffset = in.readFloat();
            if (!Float.isFinite(xOffset) || !Float.isFinite(yOffset)) {
                throw new IOException("TrainSpeedSign offsets must be finite");
            }
            boolean xRevert = in.readBoolean();
            boolean yRevert = in.readBoolean();
            return new TrainSpeedSignSubmit(containerId, target, speedText, colorRgb, xOffset, yOffset, xRevert, yRevert);
        });
    }

    // --- #5 Electronic Carriage Number ---

    public static byte[] encodeCarriageNumber(CarriageNumberSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            writeBoundedUtf8(out, submit.carriageNumber(), PassengerCarriageNumber.MAX_DIGITS);
        });
    }

    public static CarriageNumberSubmit decodeCarriageNumber(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String num = readBoundedUtf8(in, PassengerCarriageNumber.MAX_DIGITS);
            if (!PassengerCarriageNumber.valid(num)) {
                throw new IOException("Invalid electronic carriage number: '" + num + "'");
            }
            return new CarriageNumberSubmit(containerId, target, num);
        });
    }

    // --- #6 PanelText ---

    public static byte[] encodePanelText(PanelTextSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        PanelTextData t = submit.text();
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            out.writeByte(submit.slot());
            writeBoundedUtf8(out, t.text(), MAX_PANEL_TEXT_WIRE);
            writeBoundedUtf8(out, t.fontId(), MAX_FONT_ID_CP);
            out.writeFloat(t.size());
            out.writeInt(t.color() & 0xFFFFFF);
            out.writeInt(t.x());
            out.writeInt(t.y());
            out.writeInt(t.spacing());
        });
    }

    public static PanelTextSubmit decodePanelText(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            int slot = in.readUnsignedByte();
            if (slot > 1) {
                throw new IOException("PanelText slot out of bounds: " + slot);
            }
            String text = readBoundedUtf8(in, MAX_PANEL_TEXT_WIRE);
            String fontId = readBoundedUtf8(in, MAX_FONT_ID_CP);
            if (!SignTypography.isValidResourceId(fontId)) {
                throw new IOException("Invalid PanelText font identifier: '" + fontId + "'");
            }
            float size = in.readFloat();
            if (!Float.isFinite(size) || size <= 0.0f || size > PanelTextData.MAX_SIZE) {
                throw new IOException("PanelText font size out of bounds: " + size);
            }
            int color = in.readInt() & 0xFFFFFF;
            int x = in.readInt();
            int y = in.readInt();
            int spacing = in.readInt();
            PanelTextData data = new PanelTextData(text, fontId, size, color, x, y, spacing);
            return new PanelTextSubmit(containerId, target, slot, data);
        });
    }

    // --- #7 CarriageMarking ---

    public static byte[] encodeCarriageMarking(CarriageMarkingSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            out.writeByte(submit.style().ordinal());
            String[] fields = submit.fields();
            out.writeByte(fields.length);
            for (int i = 0; i < fields.length; i++) {
                writeBoundedUtf8(out, fields[i], MAX_MARKING_TEXT_CP);
            }
            out.writeInt(submit.colorRgb() & 0xFFFFFF);
            out.writeBoolean(submit.descLeft());
        });
    }

    public static CarriageMarkingSubmit decodeCarriageMarking(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            int styleOrd = in.readUnsignedByte();
            PanelMarkingStyle[] styles = PanelMarkingStyle.values();
            if (styleOrd >= styles.length) {
                throw new IOException("Invalid PanelMarkingStyle ordinal: " + styleOrd);
            }
            PanelMarkingStyle style = styles[styleOrd];
            int count = in.readUnsignedByte();
            if (count != style.fieldCount()) {
                throw new IOException("Marking field count " + count + " does not match " + style);
            }
            String[] fields = new String[count];
            for (int i = 0; i < count; i++) {
                fields[i] = readBoundedUtf8(in, MAX_MARKING_TEXT_CP);
            }
            int colorRgb = in.readInt() & 0xFFFFFF;
            boolean descLeft = in.readBoolean();
            return new CarriageMarkingSubmit(containerId, target, style, fields, colorRgb, descLeft);
        });
    }

    // --- #8 CRH2A HeadNumber ---

    public static byte[] encodeHeadNumber(HeadNumberSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            writeBoundedUtf8(out, submit.headNumber(), MAX_HEAD_WIRE_CP);
        });
    }

    public static HeadNumberSubmit decodeHeadNumber(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String number = readBoundedUtf8(in, MAX_HEAD_WIRE_CP);
            return new HeadNumberSubmit(containerId, target, number);
        });
    }

    // --- #9 SS7D NumberPlate ---

    public static byte[] encodeSs7dNumber(Ss7dNumberSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        SignDataModels.Ss7dNumberPlate p = submit.plate();
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            writeBoundedUtf8(out, p.digits(), MAX_SS7D_DIGITS_CP);
            writeBoundedUtf8(out, p.bureau(), MAX_SS7D_UNIT_CP);
            writeBoundedUtf8(out, p.depot(), MAX_SS7D_UNIT_CP);
            out.writeBoolean(p.depotVisible());
            out.writeBoolean(p.secondEnd());
        });
    }

    public static Ss7dNumberSubmit decodeSs7dNumber(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String digits = readBoundedUtf8(in, MAX_SS7D_DIGITS_CP);
            String bureau = readBoundedUtf8(in, MAX_SS7D_UNIT_CP);
            String depot = readBoundedUtf8(in, MAX_SS7D_UNIT_CP);
            if (!SignTypography.validSs7dDigits(digits)) {
                throw new IOException("Invalid SS7D digits: '" + digits + "'");
            }
            if (!SignTypography.validSs7dUnit(bureau) || !SignTypography.validSs7dUnit(depot)) {
                throw new IOException("Invalid SS7D bureau/depot unit string");
            }
            boolean depotVisible = in.readBoolean();
            boolean secondEnd = in.readBoolean();
            return new Ss7dNumberSubmit(containerId, target,
                    new SignDataModels.Ss7dNumberPlate(digits, bureau, depot, depotVisible, secondEnd));
        });
    }

    // --- #10 25G DC600V EndFace ---

    public static byte[] encodeEndFace25g(EndFace25gSubmit submit) {
        Objects.requireNonNull(submit, "submit");
        SignDataModels.EndFace25gMarkings m = submit.markings();
        return encodeFrame(out -> {
            writeHeader(out, submit.containerId(), submit.target());
            writeBoundedUtf8(out, m.depot(), MAX_ENDFACE_FIELD_CP);
            writeBoundedUtf8(out, m.capacity(), MAX_ENDFACE_FIELD_CP);
            writeBoundedUtf8(out, m.tareWeight(), MAX_ENDFACE_FIELD_CP);
            writeBoundedUtf8(out, m.loadWeight(), MAX_ENDFACE_FIELD_CP);
            writeBoundedUtf8(out, m.totalLength(), MAX_ENDFACE_FIELD_CP);
            writeBoundedUtf8(out, m.conversionLength(), MAX_ENDFACE_FIELD_CP);
            writeBoundedUtf8(out, m.endNumber(), MAX_ENDFACE_FIELD_CP);
            for (int i = 0; i < SignDataModels.EndFace25gMarkings.REPAIR_ROWS; i++) {
                writeBoundedUtf8(out, m.repairDates().get(i), MAX_ENDFACE_FIELD_CP);
            }
            for (int i = 0; i < SignDataModels.EndFace25gMarkings.REPAIR_ROWS; i++) {
                writeBoundedUtf8(out, m.repairUnits().get(i), MAX_ENDFACE_FIELD_CP);
            }
            out.writeInt(m.emblemColor() & 0xFFFFFF);
        });
    }

    public static EndFace25gSubmit decodeEndFace25g(byte[] payload) {
        return decodeFrame(payload, in -> {
            int containerId = in.readInt();
            EditTarget target = readTarget(in);
            String depot = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String capacity = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String tare = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String load = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String totalLen = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String convLen = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String endNum = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            String[] dates = new String[SignDataModels.EndFace25gMarkings.REPAIR_ROWS];
            String[] units = new String[SignDataModels.EndFace25gMarkings.REPAIR_ROWS];
            for (int i = 0; i < dates.length; i++) {
                dates[i] = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            }
            for (int i = 0; i < units.length; i++) {
                units[i] = readBoundedUtf8(in, MAX_ENDFACE_FIELD_CP);
            }
            int emblemColor = in.readInt() & 0xFFFFFF;
            SignDataModels.EndFace25gMarkings markings = new SignDataModels.EndFace25gMarkings(
                    depot, capacity, tare, load, totalLen, convLen, endNum,
                    List.of(dates), List.of(units), emblemColor);
            return new EndFace25gSubmit(containerId, target, markings);
        });
    }

    // --- #11 OpenMovingEditorRequest ---

    public static byte[] encodeOpenMovingEditor(OpenMovingEditorRequest req) {
        Objects.requireNonNull(req, "req");
        return encodeFrame(out -> {
            writeTarget(out, req.target());
            out.writeInt(req.clickedCell().x());
            out.writeInt(req.clickedCell().y());
            out.writeInt(req.clickedCell().z());
            out.writeByte(req.hitFace().ordinal());
            out.writeDouble(req.localHitPoint().x());
            out.writeDouble(req.localHitPoint().y());
            out.writeDouble(req.localHitPoint().z());
            out.writeBoolean(req.offhand());
            out.writeBoolean(req.sneaking());
        });
    }

    public static OpenMovingEditorRequest decodeOpenMovingEditor(byte[] payload) {
        return decodeFrame(payload, in -> {
            EditTarget rawTarget = readTarget(in);
            if (!(rawTarget instanceof MovingTarget moving)) {
                throw new IOException("OpenMovingEditorRequest requires MovingTarget");
            }
            Cell clicked = new Cell(in.readInt(), in.readInt(), in.readInt());
            int faceOrd = in.readUnsignedByte();
            Face[] faces = Face.values();
            if (faceOrd >= faces.length) {
                throw new IOException("Invalid Face ordinal: " + faceOrd);
            }
            double hx = in.readDouble();
            double hy = in.readDouble();
            double hz = in.readDouble();
            if (!Double.isFinite(hx) || !Double.isFinite(hy) || !Double.isFinite(hz)) {
                throw new IOException("Non-finite localHitPoint in OpenMovingEditorRequest");
            }
            boolean offhand = in.readBoolean();
            boolean sneaking = in.readBoolean();
            return new OpenMovingEditorRequest(moving, clicked, faces[faceOrd], new Vec(hx, hy, hz), offhand, sneaking);
        });
    }

    // =========================================================================
    // NetworkChannel C2S Send Convenience Methods
    // =========================================================================

    public static void sendCarriageTypeSign(NetworkChannel channel, CarriageTypeSignSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(CARRIAGE_TYPE_SIGN_UPDATE, encodeCarriageTypeSign(submit));
    }

    public static void sendCarriageNoSign(NetworkChannel channel, CarriageNoSignSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(CARRIAGE_NO_SIGN_UPDATE, encodeCarriageNoSign(submit));
    }

    public static void sendLacqueredBoard(NetworkChannel channel, LacqueredBoardSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(LACQUERED_BOARD_UPDATE, encodeLacqueredBoard(submit));
    }

    public static void sendTrainSpeedSign(NetworkChannel channel, TrainSpeedSignSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(TRAIN_SPEED_SIGN_UPDATE, encodeTrainSpeedSign(submit));
    }

    public static void sendCarriageNumber(NetworkChannel channel, CarriageNumberSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(CARRIAGE_NUMBER_UPDATE, encodeCarriageNumber(submit));
    }

    public static void sendPanelText(NetworkChannel channel, PanelTextSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(PANEL_TEXT_UPDATE, encodePanelText(submit));
    }

    public static void sendCarriageMarking(NetworkChannel channel, CarriageMarkingSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(CARRIAGE_MARKING_UPDATE, encodeCarriageMarking(submit));
    }

    public static void sendHeadNumber(NetworkChannel channel, HeadNumberSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(HEAD_NUMBER_UPDATE, encodeHeadNumber(submit));
    }

    public static void sendSs7dNumber(NetworkChannel channel, Ss7dNumberSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(SS7D_NUMBER_UPDATE, encodeSs7dNumber(submit));
    }

    public static void sendEndFace25g(NetworkChannel channel, EndFace25gSubmit submit) {
        Objects.requireNonNull(channel, "channel").sendToServer(END_FACE_25G_UPDATE, encodeEndFace25g(submit));
    }

    public static void sendOpenMovingEditor(NetworkChannel channel, OpenMovingEditorRequest request) {
        Objects.requireNonNull(channel, "channel").sendToServer(OPEN_MOVING_EDITOR, encodeOpenMovingEditor(request));
    }

    // =========================================================================
    // Wire Framing & Strict UTF-8 Helpers
    // =========================================================================

    @FunctionalInterface
    private interface FrameWriter {
        void write(DataOutputStream out) throws IOException;
    }

    @FunctionalInterface
    private interface FrameReader<T> {
        T read(DataInputStream in) throws IOException;
    }

    private static byte[] encodeFrame(FrameWriter writer) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(FORMAT_V1);
            writer.write(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] bytes = baos.toByteArray();
        if (bytes.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "Encoded signage packet exceeds MAX_PAYLOAD_BYTES (" + MAX_PAYLOAD_BYTES + "): " + bytes.length);
        }
        return bytes;
    }

    private static <T> T decodeFrame(byte[] payload, FrameReader<T> reader) {
        if (payload == null || payload.length == 0 || payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(
                    "Invalid signage packet payload length: " + (payload == null ? -1 : payload.length));
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int version = in.readUnsignedByte();
            if (version != FORMAT_V1) {
                throw new IOException("Unsupported signage protocol version: " + version);
            }
            T result = reader.read(in);
            if (in.read() != -1) {
                throw new IOException("Trailing bytes in signage protocol packet");
            }
            return result;
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed signage protocol packet: " + e.getMessage(), e);
        }
    }

    private static void writeHeader(DataOutputStream out, int containerId, EditTarget target) throws IOException {
        out.writeInt(containerId);
        writeTarget(out, target);
    }

    private static void writeTarget(DataOutputStream out, EditTarget target) throws IOException {
        if (target instanceof StaticTarget st) {
            out.writeByte(TARGET_STATIC);
            out.writeInt(st.x());
            out.writeInt(st.y());
            out.writeInt(st.z());
        } else if (target instanceof MovingTarget mt) {
            out.writeByte(TARGET_MOVING);
            out.writeLong(mt.carriageId().getMostSignificantBits());
            out.writeLong(mt.carriageId().getLeastSignificantBits());
            out.writeInt(mt.cell().x());
            out.writeInt(mt.cell().y());
            out.writeInt(mt.cell().z());
        } else {
            throw new IOException("Unsupported EditTarget: " + target);
        }
    }

    private static EditTarget readTarget(DataInputStream in) throws IOException {
        int tag = in.readUnsignedByte();
        return switch (tag) {
            case TARGET_STATIC -> new StaticTarget(in.readInt(), in.readInt(), in.readInt());
            case TARGET_MOVING -> {
                UUID carriageId = new UUID(in.readLong(), in.readLong());
                Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
                yield new MovingTarget(carriageId, cell);
            }
            default -> throw new IOException("Unknown EditTarget tag: " + tag);
        };
    }

    private static void writeBoundedUtf8(DataOutputStream out, String value, int maxCodePoints) throws IOException {
        String safe = value == null ? "" : value;
        int cpCount = safe.codePointCount(0, safe.length());
        if (cpCount > maxCodePoints) {
            throw new IllegalArgumentException(
                    "String code point count " + cpCount + " exceeds max " + maxCodePoints);
        }
        byte[] utf8 = safe.getBytes(StandardCharsets.UTF_8);
        int maxBytes = maxCodePoints * 4;
        if (utf8.length > maxBytes) {
            throw new IllegalArgumentException(
                    "UTF-8 byte length " + utf8.length + " exceeds max " + maxBytes);
        }
        out.writeInt(utf8.length);
        if (utf8.length > 0) {
            out.write(utf8);
        }
    }

    private static String readBoundedUtf8(DataInputStream in, int maxCodePoints) throws IOException {
        int maxBytes = maxCodePoints * 4;
        int byteLen = in.readInt();
        if (byteLen < 0 || byteLen > maxBytes || byteLen > in.available()) {
            throw new IOException("UTF-8 byte length out of bounds (max=" + maxBytes + "): " + byteLen);
        }
        if (byteLen == 0) {
            return "";
        }
        byte[] utf8 = new byte[byteLen];
        in.readFully(utf8);
        String decoded = decodeStrictUtf8(utf8);
        int cpCount = decoded.codePointCount(0, decoded.length());
        if (cpCount > maxCodePoints) {
            throw new IOException("Decoded code point count " + cpCount + " exceeds max " + maxCodePoints);
        }
        return decoded;
    }

    private static String decodeStrictUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }
}
