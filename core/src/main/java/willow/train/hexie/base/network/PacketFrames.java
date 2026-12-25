package willow.train.hexie.base.network;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** One ordered S2C byte stream. Only individual network frames have a size limit. */
public final class PacketFrames {
    private static final int HEADER = Integer.BYTES;

    private PacketFrames() {}

    /** Split an already encoded snapshot, leaving room for the platform's envelope. */
    public static List<byte[]> split(byte[] snapshot) {
        int stride = NetworkChannel.MAX_PAYLOAD_BYTES - 1024;
        var parts = new ArrayList<byte[]>();
        for (int start = 0; start < snapshot.length; start += stride) {
            int length = Math.min(stride, snapshot.length - start);
            var frame = ByteBuffer.allocate(HEADER + length);
            frame.putInt(start + length == snapshot.length ? ~parts.size() : parts.size());
            parts.add(frame.put(snapshot, start, length).array());
        }
        return parts;
    }

    @FunctionalInterface
    public interface Encoder {
        void write(DataOutputStream out) throws IOException;
    }

    public static List<byte[]> encode(Encoder encoder) {
        Output frames = new Output();
        try (var out = new DataOutputStream(frames)) {
            encoder.write(out);
            frames.finish(true);
            return frames.parts;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static final class Output extends OutputStream {
        private final List<byte[]> parts = new ArrayList<>();
        private byte[] buffer = new byte[128];
        private int size = HEADER;

        private void finish(boolean last) {
            byte[] bytes = size == buffer.length ? buffer : Arrays.copyOf(buffer, size);
            // The complement marks the last part without requiring a sizing pass over the map.
            ByteBuffer.wrap(bytes).putInt(last ? ~parts.size() : parts.size());
            parts.add(bytes);
            if (!last) {
                buffer = new byte[NetworkChannel.MAX_PAYLOAD_BYTES];
                size = HEADER;
            }
        }

        private void grow(int required) {
            int capacity = Math.max(required, buffer.length * 2);
            buffer = Arrays.copyOf(buffer, Math.min(capacity, NetworkChannel.MAX_PAYLOAD_BYTES));
        }

        @Override public void write(int value) {
            if (size == NetworkChannel.MAX_PAYLOAD_BYTES) finish(false);
            if (size == buffer.length) grow(size + 1);
            buffer[size++] = (byte) value;
        }

        @Override public void write(byte[] data, int offset, int length) {
            while (length > 0) {
                if (size == NetworkChannel.MAX_PAYLOAD_BYTES) finish(false);
                int count = Math.min(length, NetworkChannel.MAX_PAYLOAD_BYTES - size);
                if (size + count > buffer.length) grow(size + count);
                System.arraycopy(data, offset, buffer, size, count);
                size += count;
                offset += count;
                length -= count;
            }
        }
    }

    /** Per connection and packet id. Decode only after the final frame, without concatenating buffers. */
    public static final class Receiver {
        private final List<byte[]> parts = new ArrayList<>();

        public void reset() {
            parts.clear();
        }

        public DataInputStream accept(byte[] bytes) {
            if (bytes.length <= HEADER) {
                reset();
                throw new IllegalArgumentException("Empty packet frame");
            }
            int header = ByteBuffer.wrap(bytes).getInt();
            int index = header < 0 ? ~header : header;
            if (index == 0) reset();
            if (index != parts.size()) {
                reset();
                throw new IllegalArgumentException("Out of order packet frame " + index);
            }
            parts.add(bytes);
            if (header >= 0) return null;
            var stream = new DataInputStream(new Input(List.copyOf(parts)));
            reset();
            return stream;
        }
    }

    private static final class Input extends InputStream {
        private final List<byte[]> parts;
        private int part;
        private int offset = HEADER;
        private long remaining;

        Input(List<byte[]> parts) {
            this.parts = parts;
            for (byte[] bytes : parts) remaining += bytes.length - HEADER;
        }

        @Override public int available() { return (int) Math.min(remaining, Integer.MAX_VALUE); }

        private byte[] current() {
            if (offset == parts.get(part).length) {
                part++;
                offset = HEADER;
            }
            return parts.get(part);
        }

        @Override public int read() {
            if (remaining == 0) return -1;
            remaining--;
            return current()[offset++] & 255;
        }

        @Override public int read(byte[] target, int pos, int length) {
            if (length == 0) return 0;
            if (remaining == 0) return -1;
            byte[] source = current();
            int count = Math.min(length, source.length - offset);
            System.arraycopy(source, offset, target, pos, count);
            remaining -= count;
            offset += count;
            return count;
        }
    }
}
