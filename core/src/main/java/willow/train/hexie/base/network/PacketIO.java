package willow.train.hexie.base.network;

import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.Cell;

/** Shared primitive fields for byte-array packets, save data and archive streams. */
public final class PacketIO {
    private PacketIO() {}

    // Enum.values() clones the array for each field. Keep the wire order private and
    // associate it with the declaring class, including across different class loaders.
    private static final ClassValue<Object[]> ENUM_VALUES = new ClassValue<>() {
        @Override
        protected Object[] computeValue(Class<?> type) {
            return type.getEnumConstants();
        }
    };

    public static <E extends Enum<E>> E readEnum(DataInput in, Class<E> type, String label) throws IOException {
        int ordinal = in.readUnsignedByte();
        Object[] values = ENUM_VALUES.get(type);
        if (ordinal >= values.length) throw new IOException(invalidOrdinal(label, ordinal));
        return type.cast(values[ordinal]);
    }

    /** Older payload codecs report invalid fields as argument errors and truncation as I/O errors. */
    public static <E extends Enum<E>> E readEnumUnchecked(DataInput in, Class<E> type, String label) throws IOException {
        int ordinal = in.readUnsignedByte();
        Object[] values = ENUM_VALUES.get(type);
        if (ordinal >= values.length) throw new IllegalArgumentException(invalidOrdinal(label, ordinal));
        return type.cast(values[ordinal]);
    }

    private static String invalidOrdinal(String label, int ordinal) {
        return "Invalid " + label + " ordinal: " + ordinal;
    }

    public static void writeUuid(DataOutput out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    public static UUID readUuid(DataInput in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    public static void writeCell(DataOutput out, Cell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    public static Cell readCell(DataInput in) throws IOException {
        return new Cell(in.readInt(), in.readInt(), in.readInt());
    }

    public static void writeString(DataOutput out, String text) throws IOException {
        writeString(out, text, Integer.MAX_VALUE);
    }

    public static void writeString(DataOutput out, String text, int maxBytes) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new IOException("UTF-8 string exceeds max length " + maxBytes + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    /**
     * Read an exact byte count without allocating an array based on an unverified
     * length. DataInput can wrap a compressed stream where available() is not
     * the number of remaining bytes.
     */
    public static byte[] readBytes(DataInput in, int length) throws IOException {
        if (length < 0) throw new IOException("Negative byte count: " + length);
        byte[] chunk = new byte[Math.min(length, 8192)];
        if (length == chunk.length) {
            in.readFully(chunk);
            return chunk;
        }
        var bytes = new ByteArrayOutputStream(chunk.length);
        for (int remaining = length; remaining > 0; ) {
            int n = Math.min(remaining, chunk.length);
            in.readFully(chunk, 0, n);
            bytes.write(chunk, 0, n);
            remaining -= n;
        }
        return bytes.toByteArray();
    }

    /** Stream-safe UTF-8 with a four-byte length prefix. */
    public static String readString(DataInput in) throws IOException {
        return new String(readBytes(in, in.readInt()), StandardCharsets.UTF_8);
    }

    /** For protocols using a four-byte byte count and replacement of malformed UTF-8. */
    public static String readString(DataInputStream in, int maxBytes) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > maxBytes || length > in.available()) {
            throw new EOFException("Invalid string length (max=" + maxBytes + "): " + length);
        }
        if (length == 0) return "";
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** Signage and coupler data require valid UTF-8 even when the length is in bounds. */
    public static String decodeStrictUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    public static float readFiniteFloat(DataInput in, String label) throws IOException {
        float v = in.readFloat();
        if (!Float.isFinite(v)) {
            throw new IOException("Non-finite " + label + ": " + v);
        }
        return v;
    }

    public static double readFiniteDouble(DataInput in, String label) throws IOException {
        double v = in.readDouble();
        if (!Double.isFinite(v)) {
            throw new IOException("Non-finite " + label + ": " + v);
        }
        return v;
    }

    public static int requireBounded(int count, int max, String label) throws IOException {
        if (count < 0 || count > max) {
            throw new IOException(label + " out of bounds (max=" + max + "): " + count);
        }
        return count;
    }

    public static void requireEncodeCount(int count, int max, String label) {
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(label + " out of bounds (max=" + max + "): " + count);
        }
    }
}
