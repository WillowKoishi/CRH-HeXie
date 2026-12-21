package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.RendererBackend.Submesh;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.List;
import net.minecraft.client.renderer.LightTexture;

/** Writes non-instanced FULL geometry, including moving bellows, into the shared vertex scratch space. */
final class FullMeshWriter {
    private final VertexLighting lighting;
    private Pose pose;
    private float r, g, b, a;
    private float[] whiteUv;
    private float[] out;
    private int cursor;
    private final GeometryBounds bounds = new GeometryBounds();
    private Vec origin;
    private boolean zeroLight;

    FullMeshWriter(VertexLighting lighting) {
        this.lighting = lighting;
    }

    void write(float[] target, StandardGeometry.PassEntry entry, Pose pose, List<Triangle> deformation,
               List<Vec> normals, float[] whiteUv) {
        var section = entry.section;
        Submesh mesh = entry.mesh;
        List<Triangle> tris = deformation != null ? deformation : section.triangles();
        CompiledMesh model = entry.sharedCompiled != null ? entry.sharedCompiled : section.compiled();
        boolean compiled = model != null && !model.isEmpty()
                && (entry.sharedCompiled != null || model.triangles().size() == tris.size());
        this.pose = pose;
        this.out = target;
        this.whiteUv = whiteUv;
        cursor = 0;
        zeroLight = false;
        bounds.clear();
        origin = Vec.ZERO;
        if (mesh.start() >= mesh.end()) return;
        Vec first = compiled && deformation == null
                ? model.triangles().get(mesh.start()).a().pos() : tris.get(entry.firstTriangle()).a();
        origin = new Vec(Math.floor(first.x()), Math.floor(first.y()), Math.floor(first.z()));
        int rgb = compiled ? mesh.argb() : (entry.group == 1 ? 0x337d96 : 0xa4a09a);
        r = ((rgb >> 16) & 255) / 255f;
        g = ((rgb >> 8) & 255) / 255f;
        b = (rgb & 255) / 255f;
        a = compiled ? (mesh.argb() >>> 24) / 255f : (mesh.material().equals("translucent") ? 100f / 255f : 1f);
        boolean smooth = normals.size() == 3 * tris.size();
        for (int i = mesh.start(); i < mesh.end(); i++) {
            if (!compiled) {
                raw(tris.get(i), ((i - mesh.start()) & 1) == 0);
                continue;
            }
            var tri = model.triangles().get(i);
            if (deformation == null) {
                compiled(tri.a(), tri.a().pos(), tri.a().normal());
                compiled(tri.b(), tri.b().pos(), tri.b().normal());
                compiled(tri.c(), tri.c().pos(), tri.c().normal());
            } else {
                int index = entry.triangleBase + i;
                var shape = tris.get(index);
                Vec face = smooth ? null : normal(shape, tri.a().normal());
                compiled(tri.a(), shape.a(), smooth ? normals.get(3 * index) : face);
                compiled(tri.b(), shape.b(), smooth ? normals.get(3 * index + 1) : face);
                compiled(tri.c(), shape.c(), smooth ? normals.get(3 * index + 2) : face);
            }
        }
    }

    private static Vec normal(Triangle t, Vec fallback) {
        Vec cross = t.b().minus(t.a()).cross(t.c().minus(t.a()));
        double length = Math.sqrt(cross.dot(cross));
        return length > 1e-12 ? cross.times(1.0 / length) : fallback;
    }

    private void raw(Triangle tri, boolean even) {
        Vec n = normal(tri, null);
        if (n == null) return;
        Vec worldNormal = pose.transformNormal(n);
        vertex(tri.a(), n, worldNormal, 0f, 0f);
        vertex(tri.b(), n, worldNormal, 1f, even ? 0f : 1f);
        vertex(tri.c(), n, worldNormal, even ? 1f : 0f, 1f);
    }

    private void compiled(CompiledMesh.Vertex source, Vec position, Vec normal) {
        vertex(position, normal, pose.transformNormal(normal),
                whiteUv == null ? (float) source.u() : whiteUv[0],
                whiteUv == null ? (float) source.v() : whiteUv[1]);
    }

    private void vertex(Vec p, Vec n, Vec worldNormal, float u, float v) {
        int light = lighting == null ? 0 : lighting.sample(pose.apply(p), worldNormal);
        if (light == 0) zeroLight = true;
        double x = p.x() - origin.x(), y = p.y() - origin.y(), z = p.z() - origin.z();
        bounds.include(x, y, z);
        int o = cursor;
        out[o++] = (float) x;
        out[o++] = (float) y;
        out[o++] = (float) z;
        out[o++] = (float) n.x();
        out[o++] = (float) n.y();
        out[o++] = (float) n.z();
        out[o++] = u;
        out[o++] = v;
        out[o++] = r;
        out[o++] = g;
        out[o++] = b;
        out[o++] = a;
        out[o++] = LightTexture.block(light) / 15f;
        out[o++] = LightTexture.sky(light) / 15f;
        cursor = o;
    }

    Vec origin() { return origin; }
    GeometryBounds bounds() { return bounds; }
    boolean hadZeroLight() { return zeroLight; }
    int floats() { return cursor; }
}
