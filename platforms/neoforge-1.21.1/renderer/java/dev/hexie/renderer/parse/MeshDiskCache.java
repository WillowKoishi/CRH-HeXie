package dev.hexie.renderer.parse;

import dev.hexie.renderer.Vec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * HXCM 按模型 ID 和版本查找，保留材质和原始面信息。
 * HXM 按顶点内容查找，不同贴图可以共享同一份索引网格。
 * 新数据写入 MeshPack。旧的独立文件仅按需读取，始终保留原件。
 */
public final class MeshDiskCache {
    private static final int MAGIC = 0x48584D31; // "HXM1"
    // Old .hxm keys use a weaker hash and must always pass matchesSource before being used.
    private static final int LEGACY_INDEXED = 0x48584D30;
    private static final int FORMAT_VERSION = 2;
    private static final int COMPILED_MAGIC = MeshCacheCodec.MODEL.magic;
    private static final long MAX_COMPILED_FILE_BYTES = MeshCacheCodec.MAX_BYTES;
    private static final int HEADER_BYTES = 44;
    private static final int MAX_VERTICES = 2_000_000;
    private static final int MAX_INDICES = 6_000_000;
    private static final int MAX_LODS = 8;
    private static final long MAX_FILE_BYTES = HEADER_BYTES
            + (long) MAX_LODS * 8L
            + (long) MAX_VERTICES * IndexedLodMesh.FLOATS_PER_VERTEX * Float.BYTES
            + (long) MAX_INDICES * Integer.BYTES;

    public record MeshKey(long h1, long h2) {}

    private static volatile MeshDiskCache active;
    private final Path root;
    private final MeshPack pack;
    private volatile Boolean hasLooseMeshes;
    private static volatile java.util.function.Consumer<CompiledMesh> compiledReadyListener;
    private final ConcurrentHashMap<MeshKey, IndexedLodMesh.Range> indexed = new ConcurrentHashMap<>(512);
    private final ConcurrentHashMap<MeshKey, CompiledMesh> compiled = new ConcurrentHashMap<>(512);
    private final ConcurrentHashMap<MeshPack.Entry, CompiledMesh> decodedPayloads = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<CompiledMesh, MeshPack.Entry> storedPayloads = new ConcurrentHashMap<>();
    private record CompiledIdentity(List<CompiledMesh.Tri> triangles, List<CompiledMesh.Submesh> submeshes,
                                    java.util.Set<Integer> seams, boolean canonical) {}
    private final ConcurrentHashMap<CompiledIdentity, CompiledMesh> byContent = new ConcurrentHashMap<>();

    private CompiledMesh share(CompiledMesh mesh) {
        var id = new CompiledIdentity(mesh.triangles(), mesh.submeshes(), mesh.seamVertices(), mesh.isCanonical());
        CompiledMesh existing = byContent.putIfAbsent(id, mesh);
        return existing == null ? mesh : existing;
    }

    private static final ExecutorService IO_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HeXie-MeshDiskCacheIO");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private MeshDiskCache(Path root) {
        this.root = root;
        this.pack = new MeshPack(root);
    }

    public static void setCompiledReadyListener(java.util.function.Consumer<CompiledMesh> listener) {
        compiledReadyListener = listener;
    }

    public static void notifyCompiledReady(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return;
        java.util.function.Consumer<CompiledMesh> listener = compiledReadyListener;
        if (listener != null) {
            listener.accept(mesh);
        }
    }

    public static synchronized void setCacheDir(Path dir) {
        if (dir == null || (active != null && active.root.equals(dir))) return;
        MeshDiskCache previous = active;
        if (previous != null) IO_POOL.execute(previous.pack::close);
        MeshDiskCache next = new MeshDiskCache(dir);
        active = next;
        IO_POOL.execute(() -> {
            if (Files.isRegularFile(dir.resolve(MeshPack.INDEX))) next.pack.open();
        });
    }

    private static MeshDiskCache current() {
        MeshDiskCache cache = active;
        if (cache != null) return cache;
        synchronized (MeshDiskCache.class) {
            if (active == null) setCacheDir(defaultCacheDir());
            return active;
        }
    }

    public static Path cacheDir() {
        MeshDiskCache cache = active;
        return cache == null ? defaultCacheDir() : cache.root;
    }

    /** Deterministic 128-bit cache key for a content-addressed procedural or compiled mesh. */
    public static long[] compiledKeyHash(String geometryId, long revision) {
        long h1 = 0xCBF29CE484222325L ^ MeshCacheCodec.MODEL.baseVersion;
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

    /** Returns an in-memory or on-disk canonical {@link CompiledMesh}, or {@code null} on miss. */
    public static CompiledMesh loadCompiled(long h1, long h2) {
        return loadCompiled(h1, h2, null);
    }

    public static CompiledMesh loadCompiled(long h1, long h2, CompiledMesh.VertexPool pool) {
        MeshDiskCache cache = current();
        MeshKey key = new MeshKey(h1, h2);
        return cache.compiled.computeIfAbsent(key, k -> cache.loadCompiledFile(k, pool));
    }

    public static CompiledMesh saveCompiledAsync(long h1, long h2, CompiledMesh mesh) {
        if (mesh == null || !mesh.diskCacheable() || mesh.isEmpty()
                || mesh.triangles().size() > MeshCacheCodec.MAX_TRIS) return mesh;
        MeshDiskCache cache = current();
        MeshKey key = new MeshKey(h1, h2);
        CompiledMesh shared = cache.share(mesh);
        if (cache.compiled.putIfAbsent(key, shared) == null) {
            IO_POOL.execute(() -> cache.saveCompiledFile(key, shared));
        }
        return shared;
    }

    // 旧版 1.0.3 直接使用浮点位，后续格式把正负零视为相同的值。
    private static long pair(double a, double b, boolean preserveSignedZero) {
        float high = (float) a, low = (float) b;
        if (!preserveSignedZero) {
            if (high == 0f) high = 0f;
            if (low == 0f) low = 0f;
        }
        return ((long) Float.floatToRawIntBits(high) << 32)
                | Integer.toUnsignedLong(Float.floatToRawIntBits(low));
    }

    private static final int PACKED_KEY = 0;
    private static MeshKey contentHash(List<CompiledMesh.Tri> triangles, int start, int end,
                                       int version, boolean includeLayer) {
        boolean preserveSignedZero = version == 1;
        long h1 = 0xCBF29CE484222325L ^ (version == PACKED_KEY ? FORMAT_VERSION : version);
        long h2 = 0x9E3779B97F4A7C15L ^ ((long) (end - start) << 32);
        for (int i = start; i < end; i++) {
            CompiledMesh.Tri t = triangles.get(i);
            h1 = mix(h1, t.argb());
            // 图层由绘制批次决定。统一用旧的不透明键，顶点本身的 ARGB 仍然参与计算。
            h2 = mix2(h2, includeLayer && t.translucent() ? 1L : 0L);
            for (int c = 0; c < 3; c++) {
                CompiledMesh.Vertex v = c == 0 ? t.a() : (c == 1 ? t.b() : t.c());
                Vec p = v.pos(), n = v.normal();
                h1 = mix(h1, pair(p.x(), p.y(), preserveSignedZero));
                h2 = mix2(h2, pair(p.z(), v.u(), preserveSignedZero));
                h1 = mix(h1, pair(n.x(), n.y(), preserveSignedZero));
                h2 = mix2(h2, pair(n.z(), v.v(), preserveSignedZero));
                if (version == PACKED_KEY) {
                    // 新键混合两部分，避免只改变 X 坐标时大量碰撞。
                    h1 = Long.rotateLeft(h1, 27) + h2;
                    h2 = Long.rotateLeft(h2, 31) ^ h1;
                }
            }
        }
        return new MeshKey(h1, h2);
    }

    static MeshKey indexedKey(List<CompiledMesh.Tri> triangles, int start, int end) {
        return contentHash(triangles, start, end, PACKED_KEY, false);
    }

    static IndexedLodMesh.Range indexedRange(List<CompiledMesh.Tri> triangles, int start, int end) {
        MeshKey key = indexedKey(triangles, start, end);
        return current().indexed.computeIfAbsent(key, k -> new IndexedLodMesh.Range(k, end - start));
    }

    // Serialized by the range shared by all models with this exact payload.
    static IndexedLodMesh loadIndexed(MeshKey k, List<CompiledMesh.Tri> triangles, int start, int end) {
        MeshDiskCache cache = current();
        IndexedLodMesh mesh = decodeIndexed(k, cache.pack.read(MAGIC, k.h1, k.h2, MAX_FILE_BYTES));
        if (mesh == null) mesh = cache.readLegacyIndexed(k, triangles, start, end);
        if (mesh != null) return mesh;

        IndexedLodMesh built = IndexedLodMesh.build(k, triangles, start, end, 1f);
        if (built.vertexCount > 0) IO_POOL.execute(() -> cache.save(k, built));
        return built;
    }

    private IndexedLodMesh readLegacyIndexed(MeshKey key, List<CompiledMesh.Tri> triangles, int start, int end) {
        // Older packed translucent submeshes used the same layout with the layer bit set.
        if (pack.hasKind(MAGIC) && triangles.get(start).translucent()) {
            MeshKey old = contentHash(triangles, start, end, PACKED_KEY, true);
            IndexedLodMesh mesh = decodeIndexed(key, pack.read(MAGIC, old.h1, old.h2, MAX_FILE_BYTES));
            if (mesh != null && mesh.matchesSource(triangles, start, end)) return mesh;
        }
        boolean packed = pack.hasKind(LEGACY_INDEXED);
        boolean loose = hasLooseMeshes();
        if (!packed && !loose) return null;
        for (int version = FORMAT_VERSION; version >= 1; version--) {
            MeshKey old = contentHash(triangles, start, end, version, true);
            byte[] raw = packed ? pack.read(LEGACY_INDEXED, old.h1, old.h2, MAX_FILE_BYTES) : null;
            if (raw == null && loose) raw = readLoose(MAGIC, old, MAX_FILE_BYTES);
            IndexedLodMesh mesh = decodeIndexed(key, raw);
            // 旧键可能碰撞，必须核对实际顶点后才能复用。
            if (mesh != null && mesh.matchesSource(triangles, start, end)) return mesh;
        }
        return null;
    }

    private boolean hasLooseMeshes() {
        Boolean present = hasLooseMeshes;
        if (present != null) return present;
        try (var files = Files.newDirectoryStream(root, "*.hxm")) {
            present = files.iterator().hasNext();
        } catch (IOException | SecurityException | java.nio.file.DirectoryIteratorException e) {
            present = false;
        }
        hasLooseMeshes = present;
        return present;
    }

    private byte[] readLoose(int kind, MeshKey key, long limit) {
        String stem = Long.toUnsignedString(key.h1, 16) + "_" + Long.toUnsignedString(key.h2, 16);
        Path legacy = kind == MAGIC ? root.resolve(stem + ".hxm")
                : root.resolve("compiled").resolve(stem + ".hxcm");
        try {
            if (!Files.isRegularFile(legacy) || Files.size(legacy) > limit) return null;
            return Files.readAllBytes(legacy);
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    // Optional per-record envelope. Older HXM/HXCM payloads remain directly readable, with no migration.
    private static final int DEFLATED = 0x48585A31; // HXZ1
    private static final int PREFIX_BYTES = 8;

    // An older pack may already store the same mesh under a different key. Keep its
    // immutable bytes if the full serialized model matches, including normals and UVs.
    private MeshPack.Entry store(int kind, MeshKey key, byte[] raw) throws IOException {
        MeshPack.Entry prior = pack.matchingPayload(raw);
        return prior != null ? pack.link(kind, key.h1, key.h2, prior)
                : pack.append(kind, key.h1, key.h2, compact(raw));
    }

    private static byte[] compact(byte[] raw) {
        if (raw.length < 256) return raw;
        Deflater encoder = new Deflater(Deflater.BEST_SPEED);
        try {
            encoder.setInput(raw);
            encoder.finish();
            // Bound scratch space and never store a larger payload than the original.
            byte[] buffer = new byte[raw.length];
            int size = encoder.deflate(buffer, PREFIX_BYTES, buffer.length - PREFIX_BYTES) + PREFIX_BYTES;
            if (!encoder.finished() || size >= raw.length) return raw;
            ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).putInt(DEFLATED).putInt(raw.length);
            return Arrays.copyOf(buffer, size);
        } finally {
            encoder.end();
        }
    }

    private static byte[] expand(byte[] bytes, long limit) throws DataFormatException {
        if (bytes == null || bytes.length < PREFIX_BYTES || bytes.length > limit) return null;
        ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (header.getInt() != DEFLATED) return bytes;
        int size = header.getInt();
        if (size <= bytes.length || size > limit || size > (long) bytes.length * 1024L) return null;
        Inflater decoder = new Inflater();
        try {
            decoder.setInput(bytes, PREFIX_BYTES, bytes.length - PREFIX_BYTES);
            byte[] raw = new byte[size];
            int written = decoder.inflate(raw);
            return written == size && decoder.finished() && decoder.getRemaining() == 0 ? raw : null;
        } finally {
            decoder.end();
        }
    }

    private static IndexedLodMesh decodeIndexed(MeshKey contentKey, byte[] raw) {
        try {
            raw = expand(raw, MAX_FILE_BYTES);
            if (raw == null || raw.length < HEADER_BYTES) return null;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (buf.getInt() != MAGIC) return null;
            int version = buf.getInt();
            // 1.0.3 used a different hash seed and preserved signed zeros. Its LOD0 layout is identical.
            if (version != 1 && version != FORMAT_VERSION) return null;
            int vertexCount = buf.getInt();
            int indexCount = buf.getInt();
            int lodCount = buf.getInt();
            if (vertexCount <= 0 || vertexCount > MAX_VERTICES
                    || indexCount <= 0 || indexCount > MAX_INDICES || indexCount % 3 != 0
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
                if (lodOff[i] != 0 || lodCnt[i] != indexCount) return null;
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

    private void save(MeshKey key, IndexedLodMesh mesh) {
        if (mesh == null || mesh.vertexCount <= 0 || mesh.vertexCount > MAX_VERTICES
                || mesh.vertices == null || mesh.vertices.length != mesh.vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX
                || mesh.indices == null || mesh.indices.length == 0 || mesh.indices.length > MAX_INDICES
                || mesh.lodCount <= 0 || mesh.lodCount > MAX_LODS
                || mesh.lodIndexOffset == null || mesh.lodIndexCount == null
                || mesh.lodIndexOffset.length < mesh.lodCount || mesh.lodIndexCount.length < mesh.lodCount) {
            return;
        }
        try {
            long totalBytesLong = HEADER_BYTES + (long) mesh.lodCount * 8L
                    + (long) mesh.vertices.length * Float.BYTES
                    + (long) mesh.indices.length * Integer.BYTES;
            if (totalBytesLong <= HEADER_BYTES || totalBytesLong > MAX_FILE_BYTES) return;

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
            store(MAGIC, key, buf.array());
        } catch (Exception ignored) {
            // Disk cache is best-effort; never fail rendering on read-only directories.
        }
    }

    private CompiledMesh loadCompiledFile(MeshKey key, CompiledMesh.VertexPool pool) {
        MeshPack.Entry payload = pack.payloadId(COMPILED_MAGIC, key.h1, key.h2);
        if (payload != null) {
            CompiledMesh hit = decodedPayloads.computeIfAbsent(payload, ignored ->
                    decodeShared(pack.read(COMPILED_MAGIC, key.h1, key.h2, MAX_COMPILED_FILE_BYTES), pool));
            if (hit != null) {
                storedPayloads.putIfAbsent(hit, payload);
                return hit;
            }
        }
        return decodeShared(readLoose(COMPILED_MAGIC, key, MAX_COMPILED_FILE_BYTES), pool);
    }

    private CompiledMesh decodeShared(byte[] raw, CompiledMesh.VertexPool pool) {
        try {
            var decoded = MeshCacheCodec.MODEL.decode(expand(raw, MAX_COMPILED_FILE_BYTES), 0, 1, pool);
            return decoded == null ? null : share(decoded.meshes()[0]);
        } catch (DataFormatException corrupt) {
            return null;
        }
    }

    private void saveCompiledFile(MeshKey key, CompiledMesh mesh) {
        try {
            // share() 已核对完整模型。相同模型的新 ID 只写索引，无需再序列化或读回比对。
            MeshPack.Entry known = storedPayloads.get(mesh);
            if (known != null) {
                pack.link(COMPILED_MAGIC, key.h1, key.h2, known);
                return;
            }
            ByteBuffer buf = MeshCacheCodec.MODEL.encode(0, 0, mesh);
            if (buf == null) return;
            MeshPack.Entry stored = store(COMPILED_MAGIC, key, buf.array());
            if (stored != null) storedPayloads.putIfAbsent(mesh, stored);
        } catch (Exception ignored) {
            // Best-effort disk cache.
        }
    }

    private static Path defaultCacheDir() {
        try {
            return Path.of("").toAbsolutePath().resolve("hexie_cache").resolve("models");
        } catch (Exception e) {
            return Path.of(System.getProperty("java.io.tmpdir"), "hexie_cache", "models");
        }
    }

    private static long mix(long h, long v) {
        return (h ^ v) * 0x100000001B3L;
    }

    private static long mix2(long h, long v) {
        h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }
}
