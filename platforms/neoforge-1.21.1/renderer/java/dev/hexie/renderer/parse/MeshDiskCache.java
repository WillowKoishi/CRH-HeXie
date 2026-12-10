package dev.hexie.renderer.parse;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Strictly append-only persistent binary disk cache (§6.1) for deduplicated, seam-locked
 * {@link IndexedLodMesh} assets stored under {@code .minecraft/hexie_cache/models/}.
 * Keyed by a 128-bit content hash (format version + vertex positions, normals, UVs, and colors) so
 * high-poly OBJ/BakedModel assets are compiled ONCE and loaded directly into GPU arenas with zero
 * runtime simplification or vertex-dedup cost across launches.
 */
public final class MeshDiskCache {
    private static final int MAGIC = 0x48584D31; // "HXM1"
    private static final int FORMAT_VERSION = 1;
    private static final int HEADER_BYTES = 44;
    private static final int MAX_VERTICES = 2_000_000;
    private static final int MAX_INDICES = 6_000_000;
    private static final int MAX_LODS = 8;
    private static final long MAX_FILE_BYTES = HEADER_BYTES
            + (long) MAX_LODS * 8L
            + (long) MAX_VERTICES * IndexedLodMesh.FLOATS_PER_VERTEX * Float.BYTES
            + (long) MAX_INDICES * Integer.BYTES;

    private static volatile Path cacheDir;
    private static final AtomicInteger TMP_SEQ = new AtomicInteger();

    private MeshDiskCache() {}

    public static void setCacheDir(Path dir) {
        if (dir != null) {
            cacheDir = dir;
        }
    }

    public static Path cacheDir() {
        return resolveCacheDir();
    }

    static long[] contentHash(List<CompiledMesh.Tri> triangles, int start, int end) {
        long h1 = 0xCBF29CE484222325L ^ FORMAT_VERSION;
        long h2 = 0x9E3779B97F4A7C15L ^ ((long) (end - start) << 32);
        for (int i = start; i < end; i++) {
            CompiledMesh.Tri t = triangles.get(i);
            h1 = mix(h1, t.argb());
            h2 = mix2(h2, t.translucent() ? 1L : 0L);
            for (int c = 0; c < 3; c++) {
                CompiledMesh.Vertex v = c == 0 ? t.a() : (c == 1 ? t.b() : t.c());
                float pxf = (float) v.pos().x(), pyf = (float) v.pos().y(), pzf = (float) v.pos().z();
                float nxf = (float) v.normal().x(), nyf = (float) v.normal().y(), nzf = (float) v.normal().z();
                float uf = (float) v.u(), vvf = (float) v.v();
                long px = Float.floatToRawIntBits(pxf == 0f ? 0f : pxf) & 0xFFFFFFFFL;
                long py = Float.floatToRawIntBits(pyf == 0f ? 0f : pyf) & 0xFFFFFFFFL;
                long pz = Float.floatToRawIntBits(pzf == 0f ? 0f : pzf) & 0xFFFFFFFFL;
                long nx = Float.floatToRawIntBits(nxf == 0f ? 0f : nxf) & 0xFFFFFFFFL;
                long ny = Float.floatToRawIntBits(nyf == 0f ? 0f : nyf) & 0xFFFFFFFFL;
                long nz = Float.floatToRawIntBits(nzf == 0f ? 0f : nzf) & 0xFFFFFFFFL;
                long u = Float.floatToRawIntBits(uf == 0f ? 0f : uf) & 0xFFFFFFFFL;
                long vv = Float.floatToRawIntBits(vvf == 0f ? 0f : vvf) & 0xFFFFFFFFL;
                h1 = mix(h1, (px << 32) | py);
                h2 = mix2(h2, (pz << 32) | u);
                h1 = mix(h1, (nx << 32) | ny);
                h2 = mix2(h2, (nz << 32) | vv);
            }
        }
        return new long[]{h1, h2};
    }

    static IndexedLodMesh deserialize(byte[] raw) {
        if (raw == null || raw.length < HEADER_BYTES || raw.length > MAX_FILE_BYTES) return null;
        try {
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (buf.getInt() != MAGIC || buf.getInt() != FORMAT_VERSION) return null;
            int vertexCount = buf.getInt();
            int indexCount = buf.getInt();
            int lodCount = buf.getInt();
            if (vertexCount <= 0 || vertexCount > MAX_VERTICES
                    || indexCount <= 0 || indexCount > MAX_INDICES
                    || lodCount <= 0 || lodCount > MAX_LODS) return null;
            float minX = buf.getFloat(), minY = buf.getFloat(), minZ = buf.getFloat();
            float maxX = buf.getFloat(), maxY = buf.getFloat(), maxZ = buf.getFloat();
            if (!Float.isFinite(minX) || !Float.isFinite(minY) || !Float.isFinite(minZ)
                    || !Float.isFinite(maxX) || !Float.isFinite(maxY) || !Float.isFinite(maxZ)
                    || minX > maxX || minY > maxY || minZ > maxZ) return null;

            long expectedBytes = HEADER_BYTES + (long) lodCount * 8L
                    + (long) vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX * Float.BYTES
                    + (long) indexCount * Integer.BYTES;
            if (raw.length != expectedBytes) return null;

            int[] lodOff = new int[lodCount];
            int[] lodCnt = new int[lodCount];
            for (int i = 0; i < lodCount; i++) {
                lodOff[i] = buf.getInt();
                lodCnt[i] = buf.getInt();
                if (lodOff[i] < 0 || lodCnt[i] < 0 || (long) lodOff[i] + lodCnt[i] > indexCount) return null;
            }
            float[] verts = new float[vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX];
            buf.asFloatBuffer().get(verts);
            buf.position(buf.position() + verts.length * Float.BYTES);
            int[] inds = new int[indexCount];
            buf.asIntBuffer().get(inds);
            for (int idx : inds) {
                if (idx < 0 || idx >= vertexCount) return null;
            }
            return new IndexedLodMesh(verts, vertexCount, inds, lodCount, lodOff, lodCnt,
                    minX, minY, minZ, maxX, maxY, maxZ);
        } catch (Exception ignored) {
            return null;
        }
    }

    static byte[] serialize(IndexedLodMesh mesh) {
        if (mesh == null || mesh.vertexCount <= 0 || mesh.vertexCount > MAX_VERTICES
                || mesh.vertices == null || mesh.vertices.length != mesh.vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX
                || mesh.indices == null || mesh.indices.length == 0 || mesh.indices.length > MAX_INDICES
                || mesh.lodCount <= 0 || mesh.lodCount > MAX_LODS
                || mesh.lodIndexOffset == null || mesh.lodIndexCount == null
                || mesh.lodIndexOffset.length < mesh.lodCount || mesh.lodIndexCount.length < mesh.lodCount) {
            return null;
        }
        long totalBytesLong = HEADER_BYTES + (long) mesh.lodCount * 8L
                + (long) mesh.vertices.length * Float.BYTES
                + (long) mesh.indices.length * Integer.BYTES;
        if (totalBytesLong <= HEADER_BYTES || totalBytesLong > MAX_FILE_BYTES) return null;
        byte[] out = new byte[(int) totalBytesLong];
        ByteBuffer buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(MAGIC);
        buf.putInt(FORMAT_VERSION);
        buf.putInt(mesh.vertexCount);
        buf.putInt(mesh.indices.length);
        buf.putInt(mesh.lodCount);
        buf.putFloat(mesh.minX).putFloat(mesh.minY).putFloat(mesh.minZ);
        buf.putFloat(mesh.maxX).putFloat(mesh.maxY).putFloat(mesh.maxZ);
        for (int i = 0; i < mesh.lodCount; i++) {
            buf.putInt(mesh.lodIndexOffset[i]);
            buf.putInt(mesh.lodIndexCount[i]);
        }
        buf.asFloatBuffer().put(mesh.vertices);
        buf.position(buf.position() + mesh.vertices.length * Float.BYTES);
        buf.asIntBuffer().put(mesh.indices);
        return out;
    }

    static IndexedLodMesh load(long h1, long h2) {
        Path file = fileFor(h1, h2);
        if (file == null || !Files.isRegularFile(file)) return null;
        try {
            long fileSize = Files.size(file);
            if (fileSize < HEADER_BYTES || fileSize > MAX_FILE_BYTES) return null;
            return deserialize(Files.readAllBytes(file));
        } catch (Exception ignored) {
            return null;
        }
    }

    static void save(long h1, long h2, IndexedLodMesh mesh) {
        if (mesh == null || mesh.vertexCount <= 0 || mesh.vertexCount > MAX_VERTICES
                || mesh.vertices == null || mesh.vertices.length != mesh.vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX
                || mesh.indices == null || mesh.indices.length == 0 || mesh.indices.length > MAX_INDICES
                || mesh.lodCount <= 0 || mesh.lodCount > MAX_LODS
                || mesh.lodIndexOffset == null || mesh.lodIndexCount == null
                || mesh.lodIndexOffset.length < mesh.lodCount || mesh.lodIndexCount.length < mesh.lodCount) {
            return;
        }
        Path file = fileFor(h1, h2);
        if (file == null || Files.exists(file)) return;
        try {
            long totalBytesLong = HEADER_BYTES + (long) mesh.lodCount * 8L
                    + (long) mesh.vertices.length * Float.BYTES
                    + (long) mesh.indices.length * Integer.BYTES;
            if (totalBytesLong <= HEADER_BYTES || totalBytesLong > MAX_FILE_BYTES) return;

            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            ByteBuffer buf = ByteBuffer.allocate((int) totalBytesLong).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(MAGIC);
            buf.putInt(FORMAT_VERSION);
            buf.putInt(mesh.vertexCount);
            buf.putInt(mesh.indices.length);
            buf.putInt(mesh.lodCount);
            buf.putFloat(mesh.minX).putFloat(mesh.minY).putFloat(mesh.minZ);
            buf.putFloat(mesh.maxX).putFloat(mesh.maxY).putFloat(mesh.maxZ);
            for (int i = 0; i < mesh.lodCount; i++) {
                buf.putInt(mesh.lodIndexOffset[i]);
                buf.putInt(mesh.lodIndexCount[i]);
            }
            buf.asFloatBuffer().put(mesh.vertices);
            buf.position(buf.position() + mesh.vertices.length * Float.BYTES);
            buf.asIntBuffer().put(mesh.indices);
            buf.position(buf.position() + mesh.indices.length * Integer.BYTES);
            buf.flip();

            Path tmp = file.resolveSibling(file.getFileName().toString()
                    + "." + Long.toUnsignedString(Thread.currentThread().threadId(), 36)
                    + "." + Long.toUnsignedString(System.nanoTime(), 36)
                    + "." + Integer.toUnsignedString(TMP_SEQ.getAndIncrement(), 36)
                    + ".tmp");
            boolean moved = false;
            try {
                try (FileChannel ch = FileChannel.open(tmp,
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    while (buf.hasRemaining()) ch.write(buf);
                }
                if (!Files.exists(file)) {
                    try {
                        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
                        moved = true;
                    } catch (FileAlreadyExistsException ignored) {
                        // Strictly append-only: keep existing cached mesh file.
                    } catch (AtomicMoveNotSupportedException ignored) {
                        try {
                            Files.move(tmp, file);
                            moved = true;
                        } catch (FileAlreadyExistsException ignored2) {
                            // Strictly append-only: keep existing cached mesh file.
                        }
                    }
                }
            } finally {
                if (!moved) {
                    // Clean up ONLY our aborted transient temp file; never deletes target cache files.
                    try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
                }
            }
        } catch (Exception ignored) {
            // Disk cache is best-effort; never fail rendering on read-only directories.
        }
    }

    @FunctionalInterface
    interface PrewarmSink {
        void accept(long h1, long h2, IndexedLodMesh mesh);
    }

    /** Scans the append-only {@code hexie_cache/models/} directory and loads all valid {@code .hxm} meshes into RAM. */
    static void prewarmAllIntoRam(PrewarmSink sink) {
        Path dir = resolveCacheDir();
        if (dir == null || !Files.isDirectory(dir)) return;
        try (var files = Files.list(dir)) {
            files.forEach(file -> {
                if (!Files.isRegularFile(file)) return;
                String name = file.getFileName().toString();
                if (!name.endsWith(".hxm")) return;
                int sep = name.indexOf('_');
                if (sep <= 0) return;
                try {
                    long h1 = Long.parseUnsignedLong(name.substring(0, sep), 16);
                    long h2 = Long.parseUnsignedLong(name.substring(sep + 1, name.length() - 4), 16);
                    IndexedLodMesh loaded = load(h1, h2);
                    if (loaded != null) {
                        sink.accept(h1, h2, loaded);
                    }
                } catch (Exception ignored) {
                    // Ignore malformed filenames cleanly.
                }
            });
        } catch (Exception ignored) {
            // Best-effort startup prewarm.
        }
    }

    private static Path fileFor(long h1, long h2) {
        Path dir = resolveCacheDir();
        if (dir == null) return null;
        return dir.resolve(Long.toUnsignedString(h1, 16) + "_" + Long.toUnsignedString(h2, 16) + ".hxm");
    }

    private static Path resolveCacheDir() {
        Path d = cacheDir;
        if (d != null) return d;
        try {
            Path cwd = Path.of("").toAbsolutePath();
            d = cwd.resolve("hexie_cache").resolve("models");
        } catch (Exception e) {
            d = Path.of(System.getProperty("java.io.tmpdir"), "hexie_cache", "models");
        }
        cacheDir = d;
        return d;
    }

    private static long mix(long h, long v) {
        return (h ^ v) * 0x100000001B3L;
    }

    private static long mix2(long h, long v) {
        h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }
}
