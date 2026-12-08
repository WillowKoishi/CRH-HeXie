package willow.train.hexie.station.sign;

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
import java.util.Objects;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java API-1 network protocol for 3x3 Ground Station Sign (落地站牌) C2S edit submission,
 * replacing original {@code H:\hexie GroundStationSignUpdatePacket} with zero SNBT and strict
 * {@link GroundStationSignService#MAX_TEXT} (64) &amp; {@link GroundStationSignService#FONT_COUNT} (3) bounds.
 */
public final class GroundStationSignProtocol {
    public static final PacketId UPDATE_C2S = PacketId.hexie("station/ground_station_sign_update");

    public static final int FIELD_COUNT = 4;
    public static final int MAX_TEXT = GroundStationSignService.MAX_TEXT;
    public static final int FONT_COUNT = GroundStationSignService.FONT_COUNT;
    public static final int FONT_STYLE_UNCHANGED = -1;
    public static final int DEFAULT_INK_ARGB = GroundStationSignService.INK_ARGB;

    /**
     * Upper wire UTF-8 byte bound per field (128 Unicode scalars * 4 UTF-8 bytes = 512 bytes,
     * matching original {@code GroundStationSignUpdatePacket}'s {@code buf.readUtf(128)} cap before
     * {@link GroundStationSignService#clean(String)} enforces {@code MAX_TEXT = 64}).
     */
    public static final int MAX_WIRE_FIELD_UTF8_BYTES = MAX_TEXT * 2 * 4;
    public static final int MAX_PAYLOAD_BYTES = 4096;

    private GroundStationSignProtocol() {}

    /**
     * Strong-typed C2S ground station sign edit submission.
     *
     * @param x         root block X
     * @param y         root block Y
     * @param z         root block Z
     * @param fields    exactly 4 sanitized fields ({@code stationName, stationPinyin, prevStation, nextStation})
     * @param fontStyle {@link #FONT_STYLE_UNCHANGED} ({@code -1}) to keep existing font, or {@code 0..FONT_COUNT-1}
     * @param inkArgb   opaque ARGB ink color (defaults to {@link GroundStationSignService#INK_ARGB})
     */
    public record UpdateSubmit(int x, int y, int z, String[] fields, int fontStyle, int inkArgb) {
        public UpdateSubmit {
            if (fields == null || fields.length != FIELD_COUNT) {
                throw new IllegalArgumentException(
                        "GroundStationSign UpdateSubmit requires exactly " + FIELD_COUNT + " fields");
            }
            if (fontStyle != FONT_STYLE_UNCHANGED && (fontStyle < 0 || fontStyle >= FONT_COUNT)) {
                throw new IllegalArgumentException(
                        "Invalid ground station sign fontStyle (expected -1 or 0.." + (FONT_COUNT - 1) + "): " + fontStyle);
            }
            String[] cleaned = new String[FIELD_COUNT];
            for (int i = 0; i < FIELD_COUNT; i++) {
                cleaned[i] = GroundStationSignService.clean(fields[i]);
            }
            fields = cleaned;
            inkArgb = (inkArgb & 0xFF000000) == 0 ? (0xFF000000 | inkArgb) : inkArgb;
        }

        public UpdateSubmit(int x, int y, int z, String[] fields) {
            this(x, y, z, fields, FONT_STYLE_UNCHANGED, DEFAULT_INK_ARGB);
        }

        public UpdateSubmit(int x, int y, int z, String[] fields, int fontStyle) {
            this(x, y, z, fields, fontStyle, DEFAULT_INK_ARGB);
        }

        public UpdateSubmit(Cell cell, String[] fields) {
            this(Objects.requireNonNull(cell, "cell").x(), cell.y(), cell.z(), fields, FONT_STYLE_UNCHANGED, DEFAULT_INK_ARGB);
        }

        public UpdateSubmit(Cell cell, GroundStationSignService.SignContent content) {
            this(Objects.requireNonNull(cell, "cell").x(), cell.y(), cell.z(),
                    Objects.requireNonNull(content, "content").toFields(), content.fontStyle(), DEFAULT_INK_ARGB);
        }

        @Override
        public String[] fields() {
            return fields.clone();
        }

        public Cell cell() {
            return new Cell(x, y, z);
        }

        public String[] fieldsCopy() {
            return fields.clone();
        }

        public boolean hasFontStyle() {
            return fontStyle != FONT_STYLE_UNCHANGED;
        }

        public GroundStationSignService.SignContent applyTo(GroundStationSignService.SignContent current) {
            int nextStyle = hasFontStyle()
                    ? fontStyle
                    : (current != null ? current.fontStyle() : 0);
            return GroundStationSignService.SignContent.fromFields(fields, nextStyle);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof UpdateSubmit other)) return false;
            return x == other.x
                    && y == other.y
                    && z == other.z
                    && fontStyle == other.fontStyle
                    && inkArgb == other.inkArgb
                    && Arrays.equals(fields, other.fields);
        }

        @Override
        public int hashCode() {
            int h = Objects.hash(x, y, z, fontStyle, inkArgb);
            return 31 * h + Arrays.hashCode(fields);
        }

        @Override
        public String toString() {
            return "UpdateSubmit[x=" + x + ", y=" + y + ", z=" + z
                    + ", fields=" + Arrays.toString(fields)
                    + ", fontStyle=" + fontStyle
                    + ", inkArgb=0x" + Integer.toHexString(inkArgb) + "]";
        }
    }

    public static final PacketCodec<UpdateSubmit> UPDATE_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(UpdateSubmit msg) {
            Objects.requireNonNull(msg, "msg");
            ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
            try (DataOutputStream out = new DataOutputStream(baos)) {
                out.writeInt(msg.x());
                out.writeInt(msg.y());
                out.writeInt(msg.z());
                String[] msgFields = msg.fields();
                for (int i = 0; i < FIELD_COUNT; i++) {
                    String cleaned = GroundStationSignService.clean(msgFields[i]);
                    byte[] utf8 = cleaned.getBytes(StandardCharsets.UTF_8);
                    if (utf8.length > MAX_WIRE_FIELD_UTF8_BYTES) {
                        throw new IllegalArgumentException(
                                "Encoded field " + i + " exceeds MAX_WIRE_FIELD_UTF8_BYTES: " + utf8.length);
                    }
                    out.writeInt(utf8.length);
                    out.write(utf8);
                }
                out.writeByte(msg.fontStyle());
                out.writeInt(msg.inkArgb());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return baos.toByteArray();
        }

        @Override
        public UpdateSubmit decode(byte[] payload) {
            if (payload == null || payload.length == 0 || payload.length > MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException(
                        "Invalid ground station sign update payload length: " + (payload == null ? -1 : payload.length));
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                int x = in.readInt();
                int y = in.readInt();
                int z = in.readInt();
                String[] fields = new String[FIELD_COUNT];
                for (int i = 0; i < FIELD_COUNT; i++) {
                    int byteLen = in.readInt();
                    if (byteLen < 0 || byteLen > MAX_WIRE_FIELD_UTF8_BYTES || byteLen > in.available()) {
                        throw new IllegalArgumentException(
                                "Invalid field " + i + " UTF-8 byte length: " + byteLen);
                    }
                    byte[] utf8 = in.readNBytes(byteLen);
                    fields[i] = GroundStationSignService.clean(decodeStrictUtf8(utf8));
                }
                int fontStyle = in.readByte();
                if (fontStyle != FONT_STYLE_UNCHANGED && (fontStyle < 0 || fontStyle >= FONT_COUNT)) {
                    throw new IllegalArgumentException(
                            "Decoded ground station sign fontStyle out of bounds: " + fontStyle);
                }
                int inkArgb = in.readInt();
                if (in.read() != -1) {
                    throw new IllegalArgumentException("Trailing bytes in ground station sign update packet");
                }
                return new UpdateSubmit(x, y, z, fields, fontStyle, inkArgb);
            } catch (IOException e) {
                throw new IllegalArgumentException("Malformed ground station sign update packet", e);
            }
        }
    };

    public static byte[] encodeUpdate(UpdateSubmit submit) {
        return UPDATE_CODEC.encode(submit);
    }

    public static UpdateSubmit decodeUpdate(byte[] payload) {
        return UPDATE_CODEC.decode(payload);
    }

    public static void sendUpdate(NetworkChannel channel, UpdateSubmit submit) {
        Objects.requireNonNull(channel, "channel");
        channel.sendToServer(UPDATE_C2S, encodeUpdate(submit));
    }

    private static String decodeStrictUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }
}
