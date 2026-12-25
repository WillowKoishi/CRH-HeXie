package willow.train.hexie.base.space.payload;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Immutable indexed triangles of one physical owner. Positions are relative to the block origin
 * for static skins, or in authored model space for a moving part. UVs always reference the same
 * uncut PNG. Placement id and layer are shared across cells and spaces, the attachment id is unique.
 */
public record DecalFragment(UUID placementId, String partKey, Mesh mesh, long layer) {
    /** A projection made directly onto an already assembled, rigid hull has no block owner. */
    public static final String CARRIAGE_BODY = "@body";

    /** Legacy fragments have no recorded placement order. */
    public DecalFragment(UUID placementId, String partKey, Mesh mesh) {
        this(placementId, partKey, mesh, 0);
    }

    public DecalFragment {
        Objects.requireNonNull(placementId);
        Objects.requireNonNull(partKey);
        Objects.requireNonNull(mesh);
        if (layer == Long.MIN_VALUE || layer == Long.MAX_VALUE) {
            throw new IllegalArgumentException("Reserved decal layer");
        }
    }

    /** Legacy images sort below all new images, independently of chunk arrival or texture batching. */
    public long drawLayer() {
        if (layer != 0) return layer;
        long key = placementId.getMostSignificantBits() ^ Long.rotateLeft(placementId.getLeastSignificantBits(), 31);
        return -Math.max(1L, key & Long.MAX_VALUE);
    }

    public DecalFragment copy(UUID group) {
        // Remapping the placement id for a copy must not reshuffle legacy images.
        return new DecalFragment(group, partKey, mesh, drawLayer());
    }

    public boolean moving() {
        return !partKey.isEmpty() && !CARRIAGE_BODY.equals(partKey);
    }

    public boolean onCarriageBody() {
        return CARRIAGE_BODY.equals(partKey);
    }

    /** Moving parts get their orientation from the host's pose at draw time. */
    public DecalFragment transform(int turns, boolean mirrorX, boolean mirrorZ) {
        if (moving() || ((turns & 3) == 0 && !mirrorX && !mirrorZ)) return this;
        int[] vertices = mesh.vertices.clone();
        for (int i = 0; i < vertices.length; i += 4) {
            int x = vertices[i], z = vertices[i + 2];
            if (mirrorX) x = Mesh.UNIT - x;
            if (mirrorZ) z = Mesh.UNIT - z;
            for (int j = 0; j < (turns & 3); j++) {
                int next = Mesh.UNIT - z;
                z = x;
                x = next;
            }
            vertices[i] = x;
            vertices[i + 2] = z;
        }
        char[] indices = mesh.indices;
        if (mirrorX != mirrorZ) {
            indices = indices.clone();
            for (int i = 0; i < indices.length; i += 3) {
                char second = indices[i + 1];
                indices[i + 1] = indices[i + 2];
                indices[i + 2] = second;
            }
        }
        return new DecalFragment(placementId, partKey, new Mesh(vertices, indices), layer);
    }

    /** Fixed point in block units makes seams exact even across cell boundaries and quarter turns. */
    public static final class Mesh {
        private static final int UNIT = 65536;
        private static final int MAX_VERTICES = 65536;
        private static final int MAX_INDICES = 3 * 65536;

        private final int[] vertices; // xyz fixed point + two UNORM16 texture coordinates
        private final char[] indices;
        private final int hash;
        private final int minX, minY, minZ, maxX, maxY, maxZ;

        private Mesh(int[] vertices, char[] indices) {
            this.vertices = vertices;
            this.indices = indices;
            this.hash = 31 * Arrays.hashCode(vertices) + Arrays.hashCode(indices);
            int x0 = vertices[0], x1 = x0, y0 = vertices[1], y1 = y0, z0 = vertices[2], z1 = z0;
            for (int i = 4; i < vertices.length; i += 4) {
                x0 = Math.min(x0, vertices[i]);
                x1 = Math.max(x1, vertices[i]);
                y0 = Math.min(y0, vertices[i + 1]);
                y1 = Math.max(y1, vertices[i + 1]);
                z0 = Math.min(z0, vertices[i + 2]);
                z1 = Math.max(z1, vertices[i + 2]);
            }
            minX = x0; minY = y0; minZ = z0;
            maxX = x1; maxY = y1; maxZ = z1;
        }

        public Vec center() {
            return new Vec(((double) minX + maxX) / (2 * UNIT), ((double) minY + maxY) / (2 * UNIT),
                    ((double) minZ + maxZ) / (2 * UNIT));
        }

        public Vec halfSize() {
            return new Vec(((double) maxX - minX) / (2 * UNIT), ((double) maxY - minY) / (2 * UNIT),
                    ((double) maxZ - minZ) / (2 * UNIT));
        }

        public boolean intersectsSegment(Vec from, Vec to) {
            return mayOverlap(minX, maxX, from.x(), to.x()) && mayOverlap(minY, maxY, from.y(), to.y())
                    && mayOverlap(minZ, maxZ, from.z(), to.z());
        }

        private static boolean mayOverlap(int lo, int hi, double from, double to) {
            return Math.min(from, to) * UNIT <= hi + 1.0 && Math.max(from, to) * UNIT >= lo - 1.0;
        }

        public int vertexCount() { return vertices.length / 4; }
        public int indexCount() { return indices.length; }
        public int index(int i) { return indices[i]; }
        public double x(int i) { return vertices[4 * i] / (double) UNIT; }
        public double y(int i) { return vertices[4 * i + 1] / (double) UNIT; }
        public double z(int i) { return vertices[4 * i + 2] / (double) UNIT; }
        public double u(int i) { return (vertices[4 * i + 3] >>> 16) / 65535.0; }
        public double v(int i) { return (vertices[4 * i + 3] & 65535) / 65535.0; }
        public Vec position(int i) { return new Vec(x(i), y(i), z(i)); }
        public int encodedBytes() { return 8 + 4 * vertices.length + 2 * indices.length; }

        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            return this == other || other instanceof Mesh m && hash == m.hash
                    && Arrays.equals(vertices, m.vertices) && Arrays.equals(indices, m.indices);
        }

        public void write(DataOutput out) throws IOException {
            out.writeInt(vertexCount());
            out.writeInt(indices.length);
            for (int value : vertices) out.writeInt(value);
            for (char index : indices) out.writeShort(index);
        }

        public static Mesh read(DataInput in) throws IOException {
            int count = in.readInt(), size = in.readInt();
            if (count < 3 || count > MAX_VERTICES || size < 3 || size % 3 != 0 || size > MAX_INDICES) {
                throw new IOException("Invalid decal mesh dimensions");
            }
            int[] vertices = new int[count * 4];
            for (int i = 0; i < vertices.length; i++) vertices[i] = in.readInt();
            char[] indices = new char[size];
            for (int i = 0; i < size; i++) {
                int index = in.readUnsignedShort();
                if (index >= count) throw new IOException("Bad decal vertex index");
                indices[i] = (char) index;
            }
            return new Mesh(vertices, indices);
        }
    }

    /** Discard after one projection. No builder or per-vertex objects are retained in the save. */
    public static final class Builder {
        private record Vertex(int x, int y, int z, int uv) {}
        private final HashMap<Vertex, Integer> lookup = new HashMap<>();
        private int[] vertices = new int[4 * 8];
        private char[] indices = new char[12];
        private int size;

        /** Conservative bound before adding a convex polygon as a triangle fan. */
        public boolean fitsPolygon(int corners) {
            return lookup.size() + corners <= Mesh.MAX_VERTICES && size + 3L * (corners - 2) <= Mesh.MAX_INDICES;
        }

        public int vertex(Vec p, double u, double v) {
            Vertex key = new Vertex(fixed(p.x()), fixed(p.y()), fixed(p.z()), (uv(u) << 16) | uv(v));
            Integer known = lookup.get(key);
            if (known != null) return known;
            int index = lookup.size();
            if (index >= Mesh.MAX_VERTICES) throw new IllegalArgumentException("Too many decal vertices");
            lookup.put(key, index);
            int at = index * 4;
            if (at == vertices.length) vertices = Arrays.copyOf(vertices, vertices.length * 2);
            vertices[at] = key.x;
            vertices[at + 1] = key.y;
            vertices[at + 2] = key.z;
            vertices[at + 3] = key.uv;
            return index;
        }

        private static int fixed(double value) {
            return Math.toIntExact(Math.round(value * Mesh.UNIT));
        }

        private static int uv(double value) {
            return (int) Math.round(Math.min(1, Math.max(0, value)) * 65535);
        }

        public void triangle(int a, int b, int c) {
            if (a == b || b == c || c == a) return;
            if (size >= Mesh.MAX_INDICES) throw new IllegalArgumentException("Too many decal triangles");
            if (size == indices.length) indices = Arrays.copyOf(indices, size * 2);
            indices[size++] = (char) a;
            indices[size++] = (char) b;
            indices[size++] = (char) c;
        }

        public boolean isEmpty() { return size == 0; }

        public Mesh build() {
            if (size == 0) throw new IllegalStateException("Empty decal");
            return new Mesh(Arrays.copyOf(vertices, lookup.size() * 4), Arrays.copyOf(indices, size));
        }
    }
}
