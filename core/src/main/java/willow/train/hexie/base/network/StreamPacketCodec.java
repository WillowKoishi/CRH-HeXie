package willow.train.hexie.base.network;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;

/** A complete in-memory packet. Each protocol owns its field order and optional legacy fields. */
public abstract class StreamPacketCodec<T> implements PacketCodec<T> {
    private final String description;
    private final int fixedBytes;

    protected StreamPacketCodec(String description) {
        this(description, -1);
    }

    protected StreamPacketCodec(String description, int fixedBytes) {
        this.description = description;
        this.fixedBytes = fixedBytes;
    }

    protected abstract void write(DataOutputStream out, T message) throws IOException;
    protected abstract T read(DataInputStream in) throws IOException;

    @Override
    public final byte[] encode(T message) {
        Objects.requireNonNull(message, "msg");
        var buffer = new ByteArrayOutputStream(fixedBytes >= 0 ? fixedBytes : 64);
        try (var out = new DataOutputStream(buffer)) {
            write(out, message);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        checkSize(buffer.size());
        return buffer.toByteArray();
    }

    @Override
    public final T decode(byte[] bytes) {
        if (bytes == null) throw new IllegalArgumentException("Null " + description);
        checkSize(bytes.length);
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            T message = read(in);
            if (in.read() != -1) throw new IOException("Trailing bytes in " + description);
            return message;
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid " + description, e);
        }
    }

    private void checkSize(int length) {
        if (fixedBytes >= 0 && length != fixedBytes) {
            throw new IllegalArgumentException("Invalid " + description + " length: expected "
                    + fixedBytes + ", got " + length);
        }
    }
}
