package willow.train.hexie.custom.workbench;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Pure-Java triangle mesh representation + compact GZIP binary codec ({@code HXMB} v2)
 * for Model Workbench imported external models, migrated verbatim from {@code H:\hexie}.
 */
public record WorkbenchMeshData(
        List<MaterialGroup> materials,
        List<Tri> triangles,
        int formatVersion
) {
    public static final int MAGIC = 0x48584D42; // "HXMB"
    public static final int VERSION = 2;
    public static final int MAX_TRIANGLES = 120_000;
    public static final int MAX_BLOB_BYTES = 16 * 1024 * 1024;
    private static final int TRIANGLE_BYTES = Short.BYTES + 3 * 8 * Float.BYTES;
    private static final int MAX_TRIANGLES_PER_READ = 64;

    public static final WorkbenchMeshData EMPTY = new WorkbenchMeshData(List.of(), List.of(), VERSION);

    public WorkbenchMeshData(List<MaterialGroup> materials, List<Tri> triangles) {
        this(materials, triangles, VERSION);
    }

    public record MaterialGroup(String textureHash, int argb, boolean translucent) {}

    public record Tri(
            int materialIndex,
            float ax, float ay, float az, float anx, float any, float anz, float au, float av,
            float bx, float by, float bz, float bnx, float bny, float bnz, float bu, float bv,
            float cx, float cy, float cz, float cnx, float cny, float cnz, float cu, float cv
    ) {}

    public WorkbenchMeshData {
        materials = materials == null ? List.of() : List.copyOf(materials);
        triangles = triangles == null ? List.of() : List.copyOf(triangles);
    }

    public boolean isEmpty() {
        return triangles.isEmpty();
    }

    public Set<String> referencedTextureHashes() {
        Set<String> out = new LinkedHashSet<>();
        for (MaterialGroup m : materials) {
            if (m.textureHash() != null && !m.textureHash().isEmpty()) {
                out.add(m.textureHash());
            }
        }
        return out;
    }

    /** Returns {@code [minX, minY, minZ, maxX, maxY, maxZ]} or {@code null} if empty. */
    public float[] bounds() {
        if (triangles.isEmpty()) return null;
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (Tri t : triangles) {
            if (t.ax < minX) minX = t.ax; if (t.ax > maxX) maxX = t.ax;
            if (t.ay < minY) minY = t.ay; if (t.ay > maxY) maxY = t.ay;
            if (t.az < minZ) minZ = t.az; if (t.az > maxZ) maxZ = t.az;
            if (t.bx < minX) minX = t.bx; if (t.bx > maxX) maxX = t.bx;
            if (t.by < minY) minY = t.by; if (t.by > maxY) maxY = t.by;
            if (t.bz < minZ) minZ = t.bz; if (t.bz > maxZ) maxZ = t.bz;
            if (t.cx < minX) minX = t.cx; if (t.cx > maxX) maxX = t.cx;
            if (t.cy < minY) minY = t.cy; if (t.cy > maxY) maxY = t.cy;
            if (t.cz < minZ) minZ = t.cz; if (t.cz > maxZ) maxZ = t.cz;
        }
        return new float[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    public static final WorkbenchMeshData BUILTIN_CUBE = buildUnitCube();

    private static WorkbenchMeshData buildUnitCube() {
        List<MaterialGroup> mats = List.of(new MaterialGroup("", 0xFFD2D8E0, false));
        List<Tri> tris = new ArrayList<>(12);
        addBoxQuads(tris, 0, -0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f);
        return new WorkbenchMeshData(mats, tris);
    }

    public static void addBoxQuads(List<Tri> out, int matIdx,
                                   float x0, float y0, float z0,
                                   float x1, float y1, float z1) {
        addQuad(out, matIdx, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0, 0, 1, 1, 0);
        addQuad(out, matIdx, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, 0, 1, 1, 0);
        addQuad(out, matIdx, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, 0, 1, 1, 0);
        addQuad(out, matIdx, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, 0, 1, 1, 0);
        addQuad(out, matIdx, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, 0, 1, 1, 0);
        addQuad(out, matIdx, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, 0, 1, 1, 0);
    }

    public static void addQuad(List<Tri> out, int matIdx,
                               float x0, float y0, float z0,
                               float x1, float y1, float z1,
                               float x2, float y2, float z2,
                               float x3, float y3, float z3,
                               float nx, float ny, float nz,
                               float u0, float v0, float u1, float v1) {
        out.add(new Tri(matIdx,
                x0, y0, z0, nx, ny, nz, u0, v0,
                x1, y1, z1, nx, ny, nz, u1, v0,
                x2, y2, z2, nx, ny, nz, u1, v1));
        out.add(new Tri(matIdx,
                x0, y0, z0, nx, ny, nz, u0, v0,
                x2, y2, z2, nx, ny, nz, u1, v1,
                x3, y3, z3, nx, ny, nz, u0, v1));
    }

    public byte[] encodeGzip() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(256, triangles.size() * 40));
        try (DataOutputStream dos = new DataOutputStream(new GZIPOutputStream(baos))) {
            dos.writeInt(MAGIC);
            dos.writeInt(VERSION);
            dos.writeInt(materials.size());
            for (MaterialGroup m : materials) {
                dos.writeUTF(m.textureHash() == null ? "" : m.textureHash());
                dos.writeInt(m.argb());
                dos.writeBoolean(m.translucent());
            }
            int triCount = Math.min(triangles.size(), MAX_TRIANGLES);
            dos.writeInt(triCount);
            for (int i = 0; i < triCount; i++) {
                Tri t = triangles.get(i);
                dos.writeShort(t.materialIndex);
                dos.writeFloat(t.ax); dos.writeFloat(t.ay); dos.writeFloat(t.az);
                dos.writeFloat(t.anx); dos.writeFloat(t.any); dos.writeFloat(t.anz);
                dos.writeFloat(t.au); dos.writeFloat(t.av);
                dos.writeFloat(t.bx); dos.writeFloat(t.by); dos.writeFloat(t.bz);
                dos.writeFloat(t.bnx); dos.writeFloat(t.bny); dos.writeFloat(t.bnz);
                dos.writeFloat(t.bu); dos.writeFloat(t.bv);
                dos.writeFloat(t.cx); dos.writeFloat(t.cy); dos.writeFloat(t.cz);
                dos.writeFloat(t.cnx); dos.writeFloat(t.cny); dos.writeFloat(t.cnz);
                dos.writeFloat(t.cu); dos.writeFloat(t.cv);
            }
        }
        return baos.toByteArray();
    }

    public static WorkbenchMeshData decodeGzip(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BLOB_BYTES) return EMPTY;
        // Leave room for the decoded record buffer on small meshes. Large inputs keep the usual 512 bytes.
        int inputBuffer = Math.max(128, Math.min(512, bytes.length / 8));
        try (DataInputStream dis = new DataInputStream(
                new GZIPInputStream(new ByteArrayInputStream(bytes), inputBuffer))) {
            int magic = dis.readInt();
            if (magic != MAGIC) throw new IOException("Invalid HXMB magic: " + Integer.toHexString(magic));
            int ver = dis.readInt();
            if (ver != 1 && ver != VERSION) throw new IOException("Unsupported HXMB version: " + ver);
            int matCount = Math.max(0, Math.min(1024, dis.readInt()));
            MaterialGroup[] mats = new MaterialGroup[matCount];
            for (int i = 0; i < matCount; i++) {
                mats[i] = new MaterialGroup(dis.readUTF(), dis.readInt(), dis.readBoolean());
            }
            int triCount = Math.max(0, Math.min(MAX_TRIANGLES, dis.readInt()));
            if (triCount == 0) return new WorkbenchMeshData(List.of(mats), List.of(), ver);
            Tri[] tris = new Tri[triCount];
            // Keep scratch space small for individual block models (one 98-byte record per 32 faces).
            int batch = Math.max(1, Math.min(MAX_TRIANGLES_PER_READ, triCount / 32));
            ByteBuffer block = ByteBuffer.allocate(batch * TRIANGLE_BYTES);
            for (int first = 0; first < triCount; first += batch) {
                int count = Math.min(triCount - first, batch);
                block.clear();
                dis.readFully(block.array(), 0, count * TRIANGLE_BYTES);
                for (int i = 0; i < count; i++) tris[first + i] = readTriangle(block, matCount);
            }
            return new WorkbenchMeshData(List.of(mats), List.of(tris), ver);
        }
    }

    // HXMB v1 and v2 use the same big-endian triangle records.
    private static Tri readTriangle(ByteBuffer block, int matCount) {
        int mi = Short.toUnsignedInt(block.getShort());
        if (mi >= matCount && matCount > 0) mi = 0;
        return new Tri(mi,
                block.getFloat(), block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat(), block.getFloat(),
                block.getFloat(), block.getFloat());
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
