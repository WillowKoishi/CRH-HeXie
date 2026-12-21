package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Vec;
import dev.hexie.renderer.ViewportScene;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.parse.CompiledMesh;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.system.MemoryUtil;

/** Static meshes and streamed deformations use the same material runs and vertex layout. */
final class ViewportVertices implements AutoCloseable {
    static final int STRIDE = 12; // position, normal, UV, RGBA

    record Run(int start, int end, String material, boolean translucent, boolean cutout) {
        int vertices() {
            return (end - start) * 3;
        }
    }

    static Run[] runs(CompiledMesh mesh) {
        List<CompiledMesh.Tri> tris = mesh.triangles();
        List<Run> runs = new ArrayList<>();
        if (mesh.submeshes().isEmpty()) {
            for (int start = 0; start < tris.size();) {
                var first = tris.get(start);
                String material = CompiledMesh.normalizeMaterialId(first.materialId());
                boolean glass = CompiledMesh.normalizeTranslucent(material, first.argb(), first.translucent());
                int end = start + 1;
                while (end < tris.size()) {
                    var next = tris.get(end);
                    if (!material.equals(CompiledMesh.normalizeMaterialId(next.materialId()))
                            || glass != CompiledMesh.normalizeTranslucent(material, next.argb(), next.translucent())) break;
                    ++end;
                }
                runs.add(run(start, end, material, glass));
                start = end;
            }
        } else {
            for (var sub : mesh.submeshes()) {
                int end = Math.min(sub.end(), tris.size());
                if (sub.start() < 0 || sub.start() >= end) continue;
                String material = CompiledMesh.normalizeMaterialId(sub.materialId());
                boolean glass = CompiledMesh.normalizeTranslucent(material, sub.argb(), sub.translucent());
                runs.add(run(sub.start(), end, material, glass));
            }
        }
        return runs.toArray(Run[]::new);
    }

    private static Run run(int start, int end, String material, boolean glass) {
        boolean cutout = "cutout".equals(material) || material.endsWith(":cutout");
        return new Run(start, end, RendererBackend.drawMaterial(material), glass, cutout);
    }

    /** Resolve offsets in submission order, including parts later omitted or drawn in another pass. */
    static final class Slices {
        private List<Vec> previous;
        private int next;

        int offset(ViewportScene.Part part) {
            List<Vec> points = part.deformedVertices();
            int start = part.deformedVertexOffset();
            int count = Math.multiplyExact(part.mesh().triangles().size(), 3);
            if (start == 0 && points == previous && points.size() > count) start = next;
            if (count > points.size() - start) {
                previous = null;
                return -1;
            }
            previous = points;
            next = start + count;
            return start;
        }
    }

    private FloatBuffer data;
    private float minX, minY, minZ, maxX, maxY, maxZ;
    private float nx, ny, nz;

    int vertexCount() {
        return data == null ? 0 : data.position() / STRIDE;
    }

    float centerX() { return (minX + maxX) * .5f; }
    float centerY() { return (minY + maxY) * .5f; }
    float centerZ() { return (minZ + maxZ) * .5f; }

    void append(Run run, ViewportScene.Part part, int base) {
        reserve(run.vertices());
        minX = minY = minZ = Float.POSITIVE_INFINITY;
        maxX = maxY = maxZ = Float.NEGATIVE_INFINITY;
        var faces = part.mesh().triangles();
        var points = part.deformedVertices();
        var normals = part.deformedNormals();
        boolean deformed = base >= 0;
        boolean supplied = deformed && normals.size() - base >= faces.size() * 3;
        for (int i = run.start(); i < run.end(); ++i) {
            var face = faces.get(i);
            int first = base + 3 * i;
            Vec a = deformed ? points.get(first) : face.a().pos();
            Vec b = deformed ? points.get(first + 1) : face.b().pos();
            Vec c = deformed ? points.get(first + 2) : face.c().pos();
            if (deformed && !supplied) faceNormal(a, b, c);
            int color = face.argb();
            vertex(face.a(), a, supplied ? normals.get(first) : deformed ? null : face.a().normal(), color);
            vertex(face.b(), b, supplied ? normals.get(first + 1) : deformed ? null : face.b().normal(), color);
            vertex(face.c(), c, supplied ? normals.get(first + 2) : deformed ? null : face.c().normal(), color);
        }
    }

    private void faceNormal(Vec a, Vec b, Vec c) {
        float ux = (float) b.x() - (float) a.x(), uy = (float) b.y() - (float) a.y(), uz = (float) b.z() - (float) a.z();
        float vx = (float) c.x() - (float) a.x(), vy = (float) c.y() - (float) a.y(), vz = (float) c.z() - (float) a.z();
        nx = uy * vz - uz * vy;
        ny = uz * vx - ux * vz;
        nz = ux * vy - uy * vx;
        float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length > 1e-6f) {
            float inv = 1f / length;
            nx *= inv;
            ny *= inv;
            nz *= inv;
        } else {
            nx = nz = 0;
            ny = 1;
        }
    }

    private void vertex(CompiledMesh.Vertex vertex, Vec position, Vec normal, int argb) {
        float x = (float) position.x(), y = (float) position.y(), z = (float) position.z();
        minX = Math.min(minX, x);
        minY = Math.min(minY, y);
        minZ = Math.min(minZ, z);
        maxX = Math.max(maxX, x);
        maxY = Math.max(maxY, y);
        maxZ = Math.max(maxZ, z);
        data.put(x).put(y).put(z);
        if (normal == null) data.put(nx).put(ny).put(nz);
        else data.put((float) normal.x()).put((float) normal.y()).put((float) normal.z());
        data.put((float) vertex.u()).put((float) vertex.v());
        data.put(((argb >>> 16) & 255) / 255f).put(((argb >>> 8) & 255) / 255f);
        data.put((argb & 255) / 255f).put((argb >>> 24) / 255f);
    }

    private void reserve(int vertices) {
        int floats = Math.multiplyExact(vertices, STRIDE);
        if (data != null && data.remaining() >= floats) return;
        int capacity = data == null ? Math.max(16384, floats)
                : Math.max(Math.addExact(data.position(), floats), Math.multiplyExact(data.capacity(), 2));
        FloatBuffer next = MemoryUtil.memAllocFloat(capacity);
        if (data != null) {
            next.put(data.flip());
            MemoryUtil.memFree(data);
        }
        data = next;
    }

    FloatBuffer forUpload() {
        return data.flip();
    }

    void clear() {
        if (data != null) data.clear();
    }

    @Override
    public void close() {
        if (data != null) MemoryUtil.memFree(data);
        data = null;
    }
}
