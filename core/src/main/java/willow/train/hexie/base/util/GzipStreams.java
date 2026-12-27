package willow.train.hexie.base.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Shared protection for compressed user data. Count actual uncompressed bytes, including
 * concatenated members, without trusting the gzip footer or allocating the declared size.
 * Reserve most of the heap for the decoded object graph, the game and concurrent readers.
 */
public final class GzipStreams {
    private static final long BUDGET = Runtime.getRuntime().maxMemory() / 8;

    private GzipStreams() {}

    private static void check(long bytes) throws IOException {
        if (bytes > BUDGET) {
            throw new IOException("Not enough heap for uncompressed data (budget " + BUDGET + " bytes)");
        }
    }

    public static InputStream input(InputStream source, int bufferSize) throws IOException {
        return new InputStream() {
            private final GZIPInputStream gzip = new GZIPInputStream(source, bufferSize);
            private long expanded;

            @Override public int read() throws IOException {
                int value = gzip.read();
                if (value != -1) check(++expanded);
                return value;
            }

            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                int n = gzip.read(bytes, offset, length);
                if (n > 0) check(expanded += n);
                return n;
            }

            @Override public void close() throws IOException { gzip.close(); }
            @Override public int available() throws IOException { return gzip.available(); }
        };
    }

    /** Apply the same budget during export, so a local round trip cannot fail only on read. */
    public static OutputStream output(OutputStream destination, int bufferSize) throws IOException {
        return new GZIPOutputStream(destination, bufferSize) {
            @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                check(def.getBytesRead() + length);
                super.write(bytes, offset, length);
            }
        };
    }
}
