package dev.hexie.renderer.parse;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Persistent binary disk cache (§6.1) for deduplicated, seam-locked {@link IndexedLodMesh} assets.
 * Keyed by a 128-bit content hash (format version + vertex positions, normals, UVs, and colors) so
 * high-poly OBJ/BakedModel assets are compiled ONCE and loaded directly into GPU arenas with zero
 * runtime simplification or vertex-dedup cost across launches.
 */
final class MeshDiskCache {
    private static final int MAGIC = 0x48584D31; // "HXM1"
    private static final int FORMAT_VERSION = 1;
    private static volatile Path cacheDir;

    private MeshDiskCache() {}

    static long[] contentHash(List<CompiledMesh.Tri> triangles, int start, int end) {
        long h1 = 0xCBF29CE484222325L ^ FORMAT_VERSION;
        long h2 = 0x9E3779B97F4A7C15L ^ ((long) (end - start) << 32);
        for (int i = start; i < end; i++) {
            CompiledMesh.Tri t = triangles.get(i);
            h1 = mix(h1, t.argb());
            h2 = mix2(h2, t.translucent() ? 1L : 0L);
            for (int c = 0; c < 3; c++) {
                CompiledMesh.Vertex v = c == 0 ? t.a() : (c == 1 ? t.b() : t.c());
                long px = Float.floatToRawIntBits((float) v.pos().x()) & 0xFFFFFFFFL;
                long py = Float.floatToRawIntBits((float) v.pos().y()) & 0xFFFFFFFFL;
                long pz = Float.floatToRawIntBits((float) v.pos().z()) & 0xFFFFFFFFL;
                long nx = Float.floatToRawIntBits((float) v.normal().x()) & 0xFFFFFFFFL;
                long ny = Float.floatToRawIntBits((float) v.normal().y()) & 0xFFFFFFFFL;
                long nz = Float.floatToRawIntBits((float) v.normal().z()) & 0xFFFFFFFFL;
                long u = Float.floatToRawIntBits((float) v.u()) & 0xFFFFFFFFL;
                long vv = Float.floatToRawIntBits((float) v.v()) & 0xFFFFFFFFL;
                h1 = mix(h1, (px << 32) | py);
                h2 = mix2(h2, (pz << 32) | u);
                h1 = mix(h1, (nx << 32) | ny);
                h2 = mix2(h2, (nz << 32) | vv);
            }
        }
        return new long[]{h1, h2};
    }

    static IndexedLodMesh load(long h1, long h2) {
        Path file = fileFor(h1, h2);
        if (file == null || !Files.isRegularFile(file)) return null;
        try {
            byte[] raw = Files.readAllBytes(file);
            if (raw.length < 44) return null;
            ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (buf.getInt() != MAGIC || buf.getInt() != FORMAT_VERSION) return null;
            int vertexCount = buf.getInt();
            int indexCount = buf.getInt();
            int lodCount = buf.getInt();
            if (vertexCount < 0 || indexCount < 0 || lodCount < 0 || lodCount > 8) return null;
            float minX = buf.getFloat(), minY = buf.getFloat(), minZ = buf.getFloat();
            float maxX = buf.getFloat(), maxY = buf.getFloat(), maxZ = buf.getFloat();

            long expectedBytes = 44L + (long) lodCount * 8L
                    + (long) vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX * 4L
                    + (long) indexCount * 4L;
            if (raw.length != expectedBytes) return null;

            int[] lodOff = new int[lodCount];
            int[] lodCnt = new int[lodCount];
            for (int i = 0; i < lodCount; i++) {
                lodOff[i] = buf.getInt();
                lodCnt[i] = buf.getInt();
            }
            float[] verts = new float[vertexCount * IndexedLodMesh.FLOATS_PER_VERTEX];
            buf.asFloatBuffer().get(verts);
            buf.position(buf.position() + verts.length * Float.BYTES);
            int[] inds = new int[indexCount];
            buf.asIntBuffer().get(inds);
            return new IndexedLodMesh(verts, vertexCount, inds, lodCount, lodOff, lodCnt,
                    minX, minY, minZ, maxX, maxY, maxZ);
        } catch (Exception ignored) {
            return null;
        }
    }

    static void save(long h1, long h2, IndexedLodMesh mesh) {
        if (mesh == null || mesh.vertexCount <= 0 || mesh.indices.length == 0) return;
        Path file = fileFor(h1, h2);
        if (file == null) return;
        try {
            Files.createDirectories(file.getParent());
            int totalBytes = 44 + mesh.lodCount * 8
                    + mesh.vertices.length * Float.BYTES
                    + mesh.indices.length * Integer.BYTES;
            ByteBuffer buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN);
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

            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                while (buf.hasRemaining()) ch.write(buf);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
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

    private static Path resolveCacheDir() {
        Path d = cacheDir;
        if (d != null) return d;
        try {
            Path cwd = Path.of("").toAbsolutePath();
            d = cwd.resolve(".hexie_mesh_cache");
        } catch (Exception e) {
            d = Path.of(System.getProperty("java.io.tmpdir"), "hexie_mesh_cache");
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
