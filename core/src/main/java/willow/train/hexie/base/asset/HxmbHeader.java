package willow.train.hexie.base.asset;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** The material table precedes all triangle data in both versions of a workbench mesh. */
public final class HxmbHeader {
    public static final int MAGIC = 0x48584D42;
    public static final int VERSION = 2;
    public static final int MAX_BLOB_BYTES = 16 * 1024 * 1024;

    // Some legacy writers used the entire unsigned-short index range. Allow a hash per slot.
    private static final int MAX_MATERIALS = 1 << 16;
    public static final int MAX_TEXTURE_CHARS = 64 * MAX_MATERIALS;

    private HxmbHeader() {}

    @FunctionalInterface
    public interface MaterialSink {
        void add(String texture, int argb, boolean translucent);
    }

    public static boolean isGzip(byte[] bytes) {
        return bytes != null && bytes.length >= 2
                && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B;
    }

    public static DataInputStream open(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length > MAX_BLOB_BYTES) throw new IOException("Invalid HXMB size");
        int buffer = Math.max(128, Math.min(512, bytes.length / 8));
        return new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(bytes), buffer));
    }

    /** Return the format version and leave the stream at the triangle count. */
    public static int read(DataInputStream in, MaterialSink sink) throws IOException {
        int magic = in.readInt();
        if (magic != MAGIC) throw new IOException("Invalid HXMB magic: " + Integer.toHexString(magic));
        int version = in.readInt();
        if (version != 1 && version != VERSION) throw new IOException("Unsupported HXMB version: " + version);
        int count = in.readInt();
        if (count < 0 || count > MAX_MATERIALS) throw new IOException("Invalid HXMB material count");
        int remaining = MAX_TEXTURE_CHARS;
        for (int i = 0; i < count; i++) {
            String texture = in.readUTF();
            remaining -= texture.length();
            if (remaining < 0) throw new IOException("HXMB texture table too large");
            sink.add(texture, in.readInt(), in.readBoolean());
        }
        return version;
    }

    /** Read references in material order. A partial table must not publish any of its entries. */
    public static List<String> textureHashes(byte[] bytes) {
        if (!isGzip(bytes) || bytes.length > MAX_BLOB_BYTES) return List.of();
        try (DataInputStream in = open(bytes)) {
            List<String> hashes = new ArrayList<>();
            read(in, (texture, argb, translucent) -> {
                if (AssetHash.isValidHex(texture)) hashes.add(texture);
            });
            return hashes;
        } catch (IOException invalidHeader) {
            return List.of();
        }
    }
}
