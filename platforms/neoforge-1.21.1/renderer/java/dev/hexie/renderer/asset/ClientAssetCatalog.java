package dev.hexie.renderer.asset;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

/**
 * Strictly append-only, multi-process-safe client-global asset catalog + packed blob store
 * ({@code .minecraft/hexie_cache/catalog/}):
 * <ul>
 *   <li>Shared across ALL local worlds and multiplayer servers on the same MC client instance.</li>
 *   <li>Appends immutable asset blobs into {@code blobs_0000.hxb} and records fixed-size 60-byte
 *       entries in {@code catalog.bin} under an OS-level {@link FileLock} with CRC32 verification.</li>
 *   <li>Corrupt or truncated records are marked negative in RAM and skipped cleanly — never deletes
 *       or overwrites published blobs.</li>
 * </ul>
 */
public final class ClientAssetCatalog {
    public static final int DOMAIN_MESH = 1;
    public static final int DOMAIN_CUTOUT_WORLD = 2;
    public static final int DOMAIN_CUTOUT_STRUCT = 3;
    public static final int DOMAIN_SURFACE = 4;
    /** Exact-UV mesh cache domain (prevents stale cross-session block-atlas UVs without deleting legacy blobs). */
    public static final int DOMAIN_MESH_V2 = 5;

    private static final int RECORD_MAGIC = 0x48584331; // "HXC1"
    private static final int RECORD_BYTES = 60; // magic(4)+domain(4)+id(32)+blobId(4)+offset(8)+len(4)+crc32(4)
    private static final long MAX_BLOB_FILE_BYTES = 256L * 1024L * 1024L;

    public record CatalogKey(int domain, AssetId id) {}
    public record CatalogEntry(int domain, AssetId id, int blobId, long offset, int length, int crc32) {}

    private static volatile Path rootDir;
    private static volatile boolean indexLoaded;
    private static final Object IO_LOCK = new Object();
    private static final ConcurrentHashMap<CatalogKey, CatalogEntry> INDEX = new ConcurrentHashMap<>(1024);
    private static final Set<CatalogKey> CORRUPT_NEGATIVES = ConcurrentHashMap.newKeySet();

    private ClientAssetCatalog() {}

    public static void setRootDir(Path dir) {
        if (dir != null && !dir.equals(rootDir)) {
            rootDir = dir;
            indexLoaded = false;
        }
    }

    public static Path rootDir() {
        Path d = rootDir;
        if (d != null) return d;
        try {
            d = Path.of("").toAbsolutePath().resolve("hexie_cache").resolve("catalog");
        } catch (Exception e) {
            d = Path.of(System.getProperty("java.io.tmpdir"), "hexie_cache", "catalog");
        }
        rootDir = d;
        return d;
    }

    /** Loads the append-only catalog index into memory once (idempotent). */
    public static void ensureIndexLoaded() {
        if (indexLoaded) return;
        synchronized (IO_LOCK) {
            if (indexLoaded) return;
            Path catFile = rootDir().resolve("catalog.bin");
            if (Files.isRegularFile(catFile)) {
                try (FileChannel ch = FileChannel.open(catFile, StandardOpenOption.READ)) {
                    long size = ch.size();
                    long validRecords = size / RECORD_BYTES;
                    ByteBuffer buf = ByteBuffer.allocate(RECORD_BYTES * 64).order(ByteOrder.LITTLE_ENDIAN);
                    long pos = 0L;
                    long remaining = validRecords * RECORD_BYTES;
                    byte[] idBytes = new byte[32];
                    while (pos < remaining) {
                        buf.clear();
                        int want = (int) Math.min(buf.capacity(), remaining - pos);
                        buf.limit(want);
                        int read = ch.read(buf, pos);
                        if (read < RECORD_BYTES) break;
                        buf.flip();
                        int recs = read / RECORD_BYTES;
                        for (int i = 0; i < recs; i++) {
                            int magic = buf.getInt();
                            int domain = buf.getInt();
                            buf.get(idBytes);
                            int blobId = buf.getInt();
                            long offset = buf.getLong();
                            int length = buf.getInt();
                            int crc = buf.getInt();
                            if (magic == RECORD_MAGIC && length > 0 && offset >= 0L && blobId >= 0) {
                                AssetId aid = AssetId.fromDigest(idBytes);
                                INDEX.putIfAbsent(new CatalogKey(domain, aid),
                                        new CatalogEntry(domain, aid, blobId, offset, length, crc));
                            }
                        }
                        pos += (long) recs * RECORD_BYTES;
                    }
                } catch (Exception ignored) {
                    // Best-effort catalog read; never crash client startup.
                }
            }
            indexLoaded = true;
        }
    }

    public static Map<CatalogKey, CatalogEntry> snapshotEntries() {
        ensureIndexLoaded();
        return Map.copyOf(INDEX);
    }

    public static int entryCount() {
        ensureIndexLoaded();
        return INDEX.size();
    }

    /** Reads and CRC32-verifies an immutable blob from the shared catalog, or returns {@code null} on miss/corruption. */
    public static byte[] readBlob(int domain, AssetId id) {
        if (id == null) return null;
        ensureIndexLoaded();
        CatalogKey key = new CatalogKey(domain, id);
        if (CORRUPT_NEGATIVES.contains(key)) return null;
        CatalogEntry entry = INDEX.get(key);
        if (entry == null) return null;
        return readEntry(key, entry);
    }

    public static byte[] readEntry(CatalogKey key, CatalogEntry entry) {
        if (entry == null || entry.length() <= 0) return null;
        if (CORRUPT_NEGATIVES.contains(key)) return null;
        Path blobFile = blobPath(entry.blobId());
        if (!Files.isRegularFile(blobFile)) {
            CORRUPT_NEGATIVES.add(key);
            return null;
        }
        try (FileChannel ch = FileChannel.open(blobFile, StandardOpenOption.READ)) {
            byte[] out = new byte[entry.length()];
            ByteBuffer bb = ByteBuffer.wrap(out);
            long pos = entry.offset();
            while (bb.hasRemaining()) {
                int r = ch.read(bb, pos);
                if (r <= 0) {
                    CORRUPT_NEGATIVES.add(key);
                    return null;
                }
                pos += r;
            }
            if (crc32(out) != entry.crc32()) {
                CORRUPT_NEGATIVES.add(key);
                return null;
            }
            return out;
        } catch (Exception ignored) {
            CORRUPT_NEGATIVES.add(key);
            return null;
        }
    }

    /** Strictly append-only publish of an immutable asset blob under a cross-process file lock. */
    public static boolean appendBlob(int domain, AssetId id, byte[] payload) {
        if (id == null || payload == null || payload.length == 0) return false;
        ensureIndexLoaded();
        CatalogKey key = new CatalogKey(domain, id);
        if (INDEX.containsKey(key)) return true;

        int checksum = crc32(payload);
        synchronized (IO_LOCK) {
            if (INDEX.containsKey(key)) return true;
            try {
                Path dir = rootDir();
                Files.createDirectories(dir);
                Path lockFile = dir.resolve("catalog.lock");
                try (FileChannel lockCh = FileChannel.open(lockFile,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     FileLock ignoredLock = lockCh.lock()) {
                    // Choose active blob file < 256 MiB
                    int blobId = 0;
                    Path blobFile = blobPath(blobId);
                    while (Files.isRegularFile(blobFile) && Files.size(blobFile) + payload.length > MAX_BLOB_FILE_BYTES) {
                        blobId++;
                        blobFile = blobPath(blobId);
                    }
                    long offset;
                    try (FileChannel bch = FileChannel.open(blobFile,
                            StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                        offset = bch.size();
                        bch.position(offset);
                        ByteBuffer bb = ByteBuffer.wrap(payload);
                        while (bb.hasRemaining()) bch.write(bb);
                    }
                    ByteBuffer rec = ByteBuffer.allocate(RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
                    rec.putInt(RECORD_MAGIC);
                    rec.putInt(domain);
                    byte[] idBytes = new byte[32];
                    id.writeBytes(idBytes, 0);
                    rec.put(idBytes);
                    rec.putInt(blobId);
                    rec.putLong(offset);
                    rec.putInt(payload.length);
                    rec.putInt(checksum);
                    rec.flip();

                    Path catFile = dir.resolve("catalog.bin");
                    try (FileChannel cch = FileChannel.open(catFile,
                            StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                        while (rec.hasRemaining()) cch.write(rec);
                    }
                    INDEX.putIfAbsent(key, new CatalogEntry(domain, id, blobId, offset, payload.length, checksum));
                    CORRUPT_NEGATIVES.remove(key);
                    return true;
                }
            } catch (IOException ignored) {
                return false;
            }
        }
    }

    private static Path blobPath(int blobId) {
        return rootDir().resolve(String.format("blobs_%04d.hxb", blobId));
    }

    private static int crc32(byte[] data) {
        CRC32 c = new CRC32();
        c.update(data);
        return (int) c.getValue();
    }
}
