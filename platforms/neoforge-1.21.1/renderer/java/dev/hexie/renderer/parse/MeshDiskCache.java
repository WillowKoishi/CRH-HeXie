package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Strictly append-only persistent binary disk cache (§6.1) for deduplicated, seam-locked
 * {@link IndexedLodMesh} assets stored under {@code .minecraft/hexie_cache/models/}.
 * Keyed by a 128-bit content hash (format version + vertex positions, normals, UVs, and colors) so
 * high-poly OBJ/BakedModel assets are compiled ONCE and loaded directly into GPU arenas with zero
 * runtime simplification or vertex-dedup cost across launches.
 */
public final class MeshDiskCache {
    private static final int MAGIC = 0x48584D31; // "HXM1"
    private static final int FORMAT_VERSION = 2;
    private static final int COMPILED_MAGIC = 0x4858434D; // "HXCM"
    private static final int COMPILED_VERSION = 1;
    private static final int COMPILED_HEADER_BYTES = 12;
    private static final int MAX_COMPILED_TRIS = 1_000_000;
    private static final int MAX_COMPILED_STRINGS = 4096;
    private static final int MAX_COMPILED_STRING_BYTES = 1024;
    private static final long MAX_COMPILED_FILE_BYTES = 64L * 1024L * 1024L;
    private static final int TRI_FIXED_BYTES = 4 + 4 + 4 + 1 + (3 * 8 * Float.BYTES);
    private static final int HEADER_BYTES = 44;
    private static final int MAX_VERTICES = 2_000_000;
    private static final int MAX_INDICES = 6_000_000;
    private static final int MAX_LODS = 8;
    private static final long MAX_FILE_BYTES = HEADER_BYTES
            + (long) MAX_LODS * 8L
            + (long) MAX_VERTICES * IndexedLodMesh.FLOATS_PER_VERTEX * Float.BYTES
            + (long) MAX_INDICES * Integer.BYTES;

    public record MeshKey(long h1, long h2) {}

    private static volatile Path cacheDir;
    private static volatile java.util.function.Consumer<CompiledMesh> compiledReadyListener;
    private static final AtomicInteger TMP_SEQ = new AtomicInteger();
    private static final AtomicBoolean PREWARM_STARTED = new AtomicBoolean();
    private static final ConcurrentHashMap<MeshKey, IndexedLodMesh> RAM_CACHE = new ConcurrentHashMap<>(512);
    private static final ConcurrentHashMap<MeshKey, CompiledMesh> COMPILED_RAM_CACHE = new ConcurrentHashMap<>(512);
    private static final ExecutorService IO_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HeXie-MeshDiskCacheIO");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private MeshDiskCache() {}

    public static void setCompiledReadyListener(java.util.function.Consumer<CompiledMesh> listener) {
        compiledReadyListener = listener;
        if (listener != null && !COMPILED_RAM_CACHE.isEmpty()) {
            for (CompiledMesh mesh : COMPILED_RAM_CACHE.values()) {
                listener.accept(mesh);
            }
        }
    }

    public static void notifyCompiledReady(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return;
        java.util.function.Consumer<CompiledMesh> listener = compiledReadyListener;
        if (listener != null) {
            listener.accept(mesh);
        }
    }

    public static java.util.Collection<CompiledMesh> allPrewarmedCompiled() {
        return COMPILED_RAM_CACHE.values();
    }

    public static void setCacheDir(Path dir) {
        if (dir != null) {
            cacheDir = dir;
        }
    }

    public static Path cacheDir() {
        return resolveCacheDir();
    }

    static IndexedLodMesh getRam(long h1, long h2) {
        return RAM_CACHE.get(new MeshKey(h1, h2));
    }

    static IndexedLodMesh putRam(long h1, long h2, IndexedLodMesh mesh) {
        if (mesh == null) return null;
        IndexedLodMesh prev = RAM_CACHE.putIfAbsent(new MeshKey(h1, h2), mesh);
        return prev != null ? prev : mesh;
    }

    /** Asynchronously pre-warms all existing {@code .hxm} mesh files into the append-only RAM cache. */
    public static void prewarmFromDiskAsync() {
        if (!PREWARM_STARTED.compareAndSet(false, true)) return;
        Path dir = resolveCacheDir();
        if (dir == null) return;
        IO_POOL.execute(() -> prewarmFromDisk(dir));
    }

    private static void prewarmFromDisk(Path dir) {
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.forEach(file -> {
                    if (!Files.isRegularFile(file)) return;
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".hxm")) return;
                    MeshKey key = parseKeyFromFilename(name, ".hxm");
                    if (key == null || RAM_CACHE.containsKey(key)) return;
                    IndexedLodMesh loaded = loadFile(file, key);
                    if (loaded != null) {
                        RAM_CACHE.putIfAbsent(key, loaded);
                    }
                });
            } catch (Exception ignored) {
                // Best-effort startup prewarm; never fails game load on I/O errors.
            }
        }
        Path compiledDir = dir.resolve("compiled");
        if (Files.isDirectory(compiledDir)) {
            try (Stream<Path> files = Files.list(compiledDir)) {
                files.forEach(file -> {
                    if (!Files.isRegularFile(file)) return;
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".hxcm")) return;
                    MeshKey key = parseKeyFromFilename(name, ".hxcm");
                    if (key == null || COMPILED_RAM_CACHE.containsKey(key)) return;
                    CompiledMesh loaded = loadCompiledFile(file);
                    if (loaded != null && !loaded.isEmpty()) {
                        CompiledMesh prev = COMPILED_RAM_CACHE.putIfAbsent(key, loaded);
                        CompiledMesh canonical = prev != null ? prev : loaded;
                        IndexedLodMesh.prewarmAsync(canonical);
                        notifyCompiledReady(canonical);
                    }
                });
            } catch (Exception ignored) {
                // Best-effort startup prewarm; never fails game load on I/O errors.
            }
        }
    }

    private static MeshKey parseKeyFromFilename(String name, String suffix) {
        int us = name.indexOf('_');
        int dot = name.lastIndexOf(suffix);
        if (us <= 0 || dot <= us + 1) return null;
        try {
            long h1 = Long.parseUnsignedLong(name.substring(0, us), 16);
            long h2 = Long.parseUnsignedLong(name.substring(us + 1, dot), 16);
            return new MeshKey(h1, h2);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** Deterministic 128-bit cache key for a content-addressed procedural or compiled mesh. */
    public static long[] compiledKeyHash(String geometryId, long revision) {
        long h1 = 0xCBF29CE484222325L ^ COMPILED_VERSION;
        long h2 = 0x9E3779B97F4A7C15L ^ revision;
        h1 = mix(h1, revision);
        if (geometryId != null) {
            for (int i = 0, n = geometryId.length(); i < n; i++) {
                char c = geometryId.charAt(i);
                h1 = mix(h1, c);
                h2 = mix2(h2, c + (long) i * 31L);
            }
        }
        return new long[]{h1, h2};
    }

    /** Returns an already-prewarmed or on-disk canonical {@link CompiledMesh}, or {@code null} on miss. */
    public static CompiledMesh loadCompiled(long h1, long h2) {
        MeshKey key = new MeshKey(h1, h2);
        CompiledMesh ram = COMPILED_RAM_CACHE.get(key);
        if (ram != null) return ram;
        Path file = compiledFileFor(h1, h2);
        CompiledMesh loaded = loadCompiledFile(file);
        if (loaded != null && !loaded.isEmpty()) {
            CompiledMesh prev = COMPILED_RAM_CACHE.putIfAbsent(key, loaded);
            CompiledMesh canonical = prev != null ? prev : loaded;
            IndexedLodMesh.prewarmAsync(canonical);
            notifyCompiledReady(canonical);
            return canonical;
        }
        return null;
    }

    /** Persists a canonical {@link CompiledMesh} append-only in RAM and asynchronously to {@code models/compiled/*.hxcm}. */
    public static void saveCompiledAsync(long h1, long h2, CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty() || mesh.triangles().size() > MAX_COMPILED_TRIS) return;
        MeshKey key = new MeshKey(h1, h2);
        COMPILED_RAM_CACHE.putIfAbsent(key, mesh);
        notifyCompiledReady(mesh);
        IO_POOL.execute(() -> saveCompiledFile(h1, h2, mesh));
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

    static IndexedLodMesh load(long h1, long h2) {
        MeshKey key = new MeshKey(h1, h2);
        IndexedLodMesh ram = RAM_CACHE.get(key);
        if (ram != null) return ram;
        Path file = fileFor(h1, h2);
        IndexedLodMesh loaded = loadFile(file, key);
        if (loaded != null) {
            IndexedLodMesh prev = RAM_CACHE.putIfAbsent(key, loaded);
            return prev != null ? prev : loaded;
        }
        return null;
    }

    private static IndexedLodMesh loadFile(Path file, MeshKey contentKey) {
        if (file == null || !Files.isRegularFile(file)) return null;
        try {
            long fileSize = Files.size(file);
            if (fileSize < HEADER_BYTES || fileSize > MAX_FILE_BYTES) return null;
            byte[] raw = Files.readAllBytes(file);
            if (raw.length < HEADER_BYTES) return null;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (buf.getInt() != MAGIC || buf.getInt() != FORMAT_VERSION) return null;
            int vertexCount = buf.getInt();
            int indexCount = buf.getInt();
            int lodCount = buf.getInt();
            if (vertexCount <= 0 || vertexCount > MAX_VERTICES
                    || indexCount <= 0 || indexCount > MAX_INDICES
                    || lodCount != 1) return null;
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
            return new IndexedLodMesh(contentKey, verts, vertexCount, inds, lodCount, lodOff, lodCnt,
                    minX, minY, minZ, maxX, maxY, maxZ);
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

    private static Path fileFor(long h1, long h2) {
        Path dir = resolveCacheDir();
        if (dir == null) return null;
        return dir.resolve(Long.toUnsignedString(h1, 16) + "_" + Long.toUnsignedString(h2, 16) + ".hxm");
    }

    private static Path compiledFileFor(long h1, long h2) {
        Path dir = resolveCacheDir();
        if (dir == null) return null;
        return dir.resolve("compiled").resolve(Long.toUnsignedString(h1, 16) + "_" + Long.toUnsignedString(h2, 16) + ".hxcm");
    }

    private static CompiledMesh loadCompiledFile(Path file) {
        if (file == null || !Files.isRegularFile(file)) return null;
        try {
            long size = Files.size(file);
            if (size < COMPILED_HEADER_BYTES || size > MAX_COMPILED_FILE_BYTES) return null;
            byte[] raw = Files.readAllBytes(file);
            if (raw.length < COMPILED_HEADER_BYTES) return null;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (buf.getInt() != COMPILED_MAGIC || buf.getInt() != COMPILED_VERSION) return null;
            int strCount = buf.getInt();
            if (strCount < 0 || strCount > MAX_COMPILED_STRINGS) return null;
            String[] strings = new String[strCount];
            for (int i = 0; i < strCount; i++) {
                if (buf.remaining() < 4) return null;
                int len = buf.getInt();
                if (len < 0 || len > MAX_COMPILED_STRING_BYTES || buf.remaining() < len) return null;
                byte[] sb = new byte[len];
                buf.get(sb);
                strings[i] = new String(sb, StandardCharsets.UTF_8);
            }
            if (buf.remaining() < 4) return null;
            int triCount = buf.getInt();
            if (triCount <= 0 || triCount > MAX_COMPILED_TRIS) return null;
            long need = (long) triCount * TRI_FIXED_BYTES;
            if (buf.remaining() != need) return null;
            List<CompiledMesh.Tri> tris = new ArrayList<>(triCount);
            for (int i = 0; i < triCount; i++) {
                int faceId = buf.getInt();
                int matIdx = buf.getInt();
                if (matIdx < 0 || matIdx >= strCount) return null;
                int argb = buf.getInt();
                boolean translucent = buf.get() != 0;
                CompiledMesh.Vertex a = readVertex(buf);
                CompiledMesh.Vertex b = readVertex(buf);
                CompiledMesh.Vertex c = readVertex(buf);
                if (a == null || b == null || c == null) return null;
                tris.add(new CompiledMesh.Tri(faceId, a, b, c, strings[matIdx], argb, translucent));
            }
            return CompiledMesh.ofCanonical(tris);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static CompiledMesh.Vertex readVertex(ByteBuffer buf) {
        float px = buf.getFloat(), py = buf.getFloat(), pz = buf.getFloat();
        float nx = buf.getFloat(), ny = buf.getFloat(), nz = buf.getFloat();
        float u = buf.getFloat(), v = buf.getFloat();
        if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(pz)
                || !Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)
                || !Float.isFinite(u) || !Float.isFinite(v)) {
            return null;
        }
        return new CompiledMesh.Vertex(new Vec(px, py, pz), new Vec(nx, ny, nz), u, v);
    }

    private static void saveCompiledFile(long h1, long h2, CompiledMesh mesh) {
        Path file = compiledFileFor(h1, h2);
        if (file == null || Files.exists(file)) return;
        try {
            List<CompiledMesh.Tri> tris = mesh.triangles();
            int triCount = tris.size();
            if (triCount <= 0 || triCount > MAX_COMPILED_TRIS) return;
            Map<String, Integer> strIndex = new HashMap<>();
            List<byte[]> strBytes = new ArrayList<>();
            long strTotalBytes = 0L;
            for (int i = 0; i < triCount; i++) {
                String mat = tris.get(i).materialId();
                if (mat == null) mat = "";
                if (!strIndex.containsKey(mat)) {
                    byte[] utf = mat.getBytes(StandardCharsets.UTF_8);
                    if (utf.length > MAX_COMPILED_STRING_BYTES || strBytes.size() >= MAX_COMPILED_STRINGS) return;
                    strIndex.put(mat, strBytes.size());
                    strBytes.add(utf);
                    strTotalBytes += 4L + utf.length;
                }
            }
            long totalBytes = COMPILED_HEADER_BYTES + strTotalBytes + 4L + (long) triCount * TRI_FIXED_BYTES;
            if (totalBytes <= COMPILED_HEADER_BYTES || totalBytes > MAX_COMPILED_FILE_BYTES) return;
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);

            ByteBuffer buf = ByteBuffer.allocate((int) totalBytes).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(COMPILED_MAGIC);
            buf.putInt(COMPILED_VERSION);
            buf.putInt(strBytes.size());
            for (byte[] sb : strBytes) {
                buf.putInt(sb.length);
                buf.put(sb);
            }
            buf.putInt(triCount);
            for (int i = 0; i < triCount; i++) {
                CompiledMesh.Tri t = tris.get(i);
                String mat = t.materialId() != null ? t.materialId() : "";
                buf.putInt(t.originalFaceId());
                buf.putInt(strIndex.get(mat));
                buf.putInt(t.argb());
                buf.put((byte) (t.translucent() ? 1 : 0));
                putVertex(buf, t.a());
                putVertex(buf, t.b());
                putVertex(buf, t.c());
            }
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
                        // Strictly append-only.
                    } catch (AtomicMoveNotSupportedException ignored) {
                        try {
                            Files.move(tmp, file);
                            moved = true;
                        } catch (FileAlreadyExistsException ignored2) {
                            // Strictly append-only.
                        }
                    }
                }
            } finally {
                if (!moved) {
                    try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
                }
            }
        } catch (Exception ignored) {
            // Best-effort disk cache.
        }
    }

    private static void putVertex(ByteBuffer buf, CompiledMesh.Vertex v) {
        buf.putFloat((float) v.pos().x()).putFloat((float) v.pos().y()).putFloat((float) v.pos().z());
        buf.putFloat((float) v.normal().x()).putFloat((float) v.normal().y()).putFloat((float) v.normal().z());
        buf.putFloat((float) v.u()).putFloat((float) v.v());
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
