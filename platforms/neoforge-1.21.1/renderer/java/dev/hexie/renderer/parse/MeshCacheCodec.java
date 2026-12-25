package dev.hexie.renderer.parse;

import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh.Tri;
import dev.hexie.renderer.parse.CompiledMesh.Vertex;
import dev.hexie.renderer.parse.CompiledMesh.VertexPool;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;

/**
 * Common canonical triangle stream for compiled models (HXCM) and window cutouts (HXSM).
 * Keep the original byte layout when possible. The extended layouts add an optional cell
 * per face and use the same seam table for both kinds of mesh.
 */
enum MeshCacheCodec {
    MODEL(0x4858434D, 1),
    OPENING(0x4858534D, 3);

    static final int MAX_TRIS = 1_000_000;
    static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final int MAX_MATERIALS = 4096;
    private static final int MAX_STRING_BYTES = 1024;
    private static final int MAX_SEAMS = 2_000_000;
    private static final int VERTEX_BYTES = 8 * Float.BYTES;
    private static final int TRI_BYTES = 3 * Integer.BYTES + 1 + 3 * VERTEX_BYTES;
    private static final int CELL_BYTES = 3 * Integer.BYTES;
    private static final int TRANSLUCENT = 1, HAS_CELL = 2;

    final int magic;
    final int baseVersion;

    MeshCacheCodec(int magic, int baseVersion) {
        this.magic = magic;
        this.baseVersion = baseVersion;
    }

    record Payload(int flags, CompiledMesh[] meshes) {}

    private String material(Tri t) {
        return this == MODEL ? Objects.requireNonNullElse(t.materialId(), "") : CompiledMesh.normalizeMaterialId(t.materialId());
    }

    ByteBuffer encode(int kind, int flags, CompiledMesh... meshes) {
        var ids = new HashMap<String, Integer>();
        var strings = new ArrayList<byte[]>();
        long bytes = (this == MODEL ? 12L : 20L); // header and material count
        boolean extended = false;
        for (CompiledMesh mesh : meshes) {
            var faces = mesh.triangles();
            int seams = mesh.seamVertices().size();
            if (faces.size() > MAX_TRIS || seams > MAX_SEAMS) return null;
            if (this == MODEL && seams > 0) extended = true;
            bytes += Integer.BYTES + (long) faces.size() * TRI_BYTES + (long) seams * Integer.BYTES;
            if (bytes > MAX_BYTES) return null;
            for (Tri face : faces) {
                if (face.sourceCell() != null) {
                    extended = true;
                    bytes += CELL_BYTES;
                }
                String id = material(face);
                if (ids.containsKey(id)) continue;
                if (id.length() > MAX_STRING_BYTES || ids.size() >= MAX_MATERIALS) return null;
                byte[] utf = id.getBytes(StandardCharsets.UTF_8);
                if (utf.length > MAX_STRING_BYTES) return null;
                ids.put(id, ids.size());
                strings.add(utf);
                bytes += (this == MODEL ? Integer.BYTES : Short.BYTES) + utf.length;
            }
        }
        boolean withSeams = this == OPENING || extended;
        if (withSeams) bytes += (long) meshes.length * Integer.BYTES;
        if (bytes > MAX_BYTES) return null;

        var buf = ByteBuffer.allocate((int) bytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(magic).putInt(extended ? baseVersion + 1 : baseVersion);
        if (this == OPENING) buf.putInt(kind).putInt(flags);
        buf.putInt(strings.size());
        for (byte[] utf : strings) {
            if (this == MODEL) buf.putInt(utf.length);
            else buf.putShort((short) utf.length);
            buf.put(utf);
        }
        for (CompiledMesh mesh : meshes) writeMesh(buf, mesh, withSeams, ids);
        return buf.flip();
    }

    private void writeMesh(ByteBuffer buf, CompiledMesh mesh, boolean withSeams, Map<String, Integer> ids) {
        buf.putInt(mesh.triangles().size());
        if (withSeams) buf.putInt(mesh.seamVertices().size());
        for (Tri t : mesh.triangles()) {
            buf.putInt(t.originalFaceId()).putInt(ids.get(material(t))).putInt(t.argb());
            Cell cell = t.sourceCell();
            buf.put((byte) ((t.translucent() ? TRANSLUCENT : 0) | (cell == null ? 0 : HAS_CELL)));
            if (cell != null) buf.putInt(cell.x()).putInt(cell.y()).putInt(cell.z());
            putVertex(buf, t.a());
            putVertex(buf, t.b());
            putVertex(buf, t.c());
        }
        for (int seam : mesh.seamVertices()) buf.putInt(seam);
    }

    private static void putVertex(ByteBuffer buf, Vertex v) {
        buf.putFloat((float) v.pos().x()).putFloat((float) v.pos().y()).putFloat((float) v.pos().z());
        buf.putFloat((float) v.normal().x()).putFloat((float) v.normal().y()).putFloat((float) v.normal().z());
        buf.putFloat((float) v.u()).putFloat((float) v.v());
    }

    Payload decode(byte[] raw, int kind, int meshCount, VertexPool pool) {
        if (raw == null || raw.length > MAX_BYTES) return null;
        var buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        try {
            if (buf.getInt() != magic) return null;
            int version = buf.getInt();
            boolean extended = version == baseVersion + 1;
            if (!extended && version != baseVersion) return null;
            if (this == OPENING && buf.getInt() != kind) return null;
            int flags = this == OPENING ? buf.getInt() : 0;
            int count = buf.getInt();
            if (count < 0 || count > MAX_MATERIALS) return null;
            var strings = new String[count];
            for (int i = 0; i < count; i++) {
                int len = this == MODEL ? buf.getInt() : Short.toUnsignedInt(buf.getShort());
                if (len < 0 || len > MAX_STRING_BYTES || len > buf.remaining()) return null;
                strings[i] = new String(raw, buf.position(), len, StandardCharsets.UTF_8);
                buf.position(buf.position() + len);
            }
            var meshes = new CompiledMesh[meshCount];
            for (int i = 0; i < meshes.length; i++) {
                meshes[i] = readMesh(buf, strings, extended, pool);
                if (meshes[i] == null) return null;
            }
            return buf.hasRemaining() ? null : new Payload(flags, meshes);
        } catch (BufferUnderflowException truncated) {
            return null;
        }
    }

    private CompiledMesh readMesh(ByteBuffer buf, String[] strings, boolean extended, VertexPool pool) {
        int count = buf.getInt();
        int seamCount = this == OPENING || extended ? buf.getInt() : 0;
        if (count < 0 || count > MAX_TRIS || seamCount < 0 || seamCount > MAX_SEAMS) return null;
        long required = (long) count * TRI_BYTES + (long) seamCount * Integer.BYTES;
        if (buf.remaining() < required || (this == MODEL && !extended && buf.remaining() != required)) return null;
        if (count == 0) return this == OPENING && seamCount == 0 ? CompiledMesh.EMPTY : null;

        var tris = new ArrayList<Tri>(count);
        Cell lastCell = null;
        Tri previous = null;
        int previousStart = 0;
        for (int i = 0; i < count; i++) {
            int faceId = buf.getInt(), material = buf.getInt(), argb = buf.getInt();
            if (material < 0 || material >= strings.length) return null;
            int bits = Byte.toUnsignedInt(buf.get());
            if (bits > (extended ? TRANSLUCENT | HAS_CELL : TRANSLUCENT)) return null;
            Cell cell = null;
            if ((bits & HAS_CELL) != 0) {
                int x = buf.getInt(), y = buf.getInt(), z = buf.getInt();
                if (lastCell == null || lastCell.x() != x || lastCell.y() != y || lastCell.z() != z) {
                    lastCell = new Cell(x, y, z);
                }
                cell = lastCell;
            }
            // Optional cells can consume bytes beyond the minimum size checked above.
            if (buf.remaining() < 3 * VERTEX_BYTES) return null;
            int start = buf.position();
            Vertex a = readVertex(buf, pool, previous, previousStart);
            Vertex b = readVertex(buf, pool, previous, previousStart);
            Vertex c = readVertex(buf, pool, previous, previousStart);
            if (a == null || b == null || c == null) return null;
            var t = new Tri(faceId, a, b, c, strings[material], argb, (bits & TRANSLUCENT) != 0, cell);
            tris.add(pool == null ? t : pool.share(t));
            if (pool == null) {
                previous = t;
                previousStart = start;
            }
        }
        if (seamCount == 0) return CompiledMesh.ofCanonical(tris);
        var seams = new HashSet<Integer>();
        for (int i = 0; i < seamCount; i++) {
            int seam = buf.getInt();
            if (seam < 0 || !seams.add(seam)) return null;
        }
        return CompiledMesh.ofCanonical(tris, null, seams);
    }

    // Compare all eight floats in pairs, preserving signed zero and exact UV and normal bits.
    private static boolean sameVertex(ByteBuffer buf, int a, int b) {
        return buf.getLong(a) == buf.getLong(b) && buf.getLong(a + 8) == buf.getLong(b + 8)
                && buf.getLong(a + 16) == buf.getLong(b + 16) && buf.getLong(a + 24) == buf.getLong(b + 24);
    }

    private static Vertex readVertex(ByteBuffer buf, VertexPool pool, Tri previous, int previousStart) {
        // Adjacent triangles commonly share two corners. Only unpooled reads use this shortcut.
        if (previous != null) {
            int at = buf.position();
            Vertex shared = sameVertex(buf, at, previousStart) ? previous.a()
                    : sameVertex(buf, at, previousStart + VERTEX_BYTES) ? previous.b()
                    : sameVertex(buf, at, previousStart + 2 * VERTEX_BYTES) ? previous.c() : null;
            if (shared != null) {
                buf.position(at + VERTEX_BYTES);
                return shared;
            }
        }
        float px = buf.getFloat(), py = buf.getFloat(), pz = buf.getFloat();
        float nx = buf.getFloat(), ny = buf.getFloat(), nz = buf.getFloat();
        float u = buf.getFloat(), v = buf.getFloat();
        if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(pz)
                || !Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)
                || !Float.isFinite(u) || !Float.isFinite(v)) return null;
        var vertex = new Vertex(new Vec(px, py, pz), new Vec(nx, ny, nz), u, v);
        return pool == null ? vertex : pool.share(vertex);
    }
}
