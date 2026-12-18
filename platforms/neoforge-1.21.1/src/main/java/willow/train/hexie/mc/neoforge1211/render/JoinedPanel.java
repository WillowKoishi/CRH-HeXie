package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh;

import java.util.ArrayList;
import java.util.function.Consumer;

/**
 * Two consecutive opaque wall panels of the same cross section have
 * coincident end caps. Rasterizing those caps can expose the edge color at grazing
 * angles even though neither cap is visible. Keep the original model for isolated
 * panels and derive at most three shared, memory-only variants for a rigid carriage.
 */
final class JoinedPanel {
    record Part(String key, CompiledMesh mesh) {}

    private final boolean alongX;
    private final int center;
    private final int lowCap, highCap;
    private final Part[] parts = new Part[4];

    private JoinedPanel(boolean alongX, int center, int lowCap, int highCap, String key, CompiledMesh mesh) {
        this.alongX = alongX;
        this.center = center;
        this.lowCap = lowCap;
        this.highCap = highCap;
        parts[0] = new Part(key, mesh);
    }

    boolean alongX() { return alongX; }

    boolean joins(JoinedPanel other) {
        return other != null && alongX == other.alongX && center == other.center;
    }

    // Called by the client while publishing the static shell, never by a background scanner.
    Part part(int mask) {
        Part found = parts[mask];
        if (found != null) return found;
        Part original = parts[0];
        int omit = ((mask & 1) == 0 ? 0 : lowCap) | ((mask & 2) == 0 ? 0 : highCap);
        var tris = new ArrayList<CompiledMesh.Tri>(12 - Integer.bitCount(omit));
        for (int i = 0; i < 12; i++) {
            if ((omit & (1 << i)) == 0) tris.add(original.mesh.triangles().get(i));
        }
        CompiledMesh mesh = CompiledMesh.ofCanonical(tris).withoutDiskCache();
        return parts[mask] = new Part(original.key + "|joined=" + mask, mesh);
    }

    void release(Consumer<String> unregister) {
        for (int i = 1; i < parts.length; i++) {
            if (parts[i] == null) continue;
            unregister.accept(parts[i].key);
            parts[i] = null;
        }
    }

    // Check the baked geometry, including replacements from resource packs. Only accept
    // closed 16 x 16 x 2 boxes on a cell boundary. Never infer a solid from its name.
    static JoinedPanel inspect(String key, CompiledMesh mesh) {
        if (mesh == null || mesh.triangles().size() != 12 || !mesh.isCanonical()
                || !mesh.seamVertices().isEmpty() || mesh.submeshes().size() != 1) return null;
        var sub = mesh.submeshes().getFirst();
        if (sub.start() != 0 || sub.end() != 12 || sub.translucent() || sub.argb() >>> 24 != 255
                || !"atlas:blocks".equals(sub.materialId())) return null;
        Vec p = mesh.triangles().getFirst().a().pos();
        boolean alongX = near(p.x(), 0) || near(p.x(), 1);
        int center = (alongX ? p.z() : p.x()) > .5 ? 1 : 0;
        int axis = alongX ? 0 : 2;
        int low = 0, high = 0, complete = 0;
        int[] first = new int[6];
        for (int i = 0; i < 12; i++) {
            var t = mesh.triangles().get(i);
            int a = corner(t.a().pos(), alongX, center);
            int b = corner(t.b().pos(), alongX, center);
            int c = corner(t.c().pos(), alongX, center);
            if ((a | b | c) < 0 || a == b || a == c || b == c) return null;
            // Bits 0, 1, 2 encode the X, Y, Z corners. A face fixes exactly one bit.
            int fixed = 7 ^ ((a ^ b) | (a ^ c));
            if (Integer.bitCount(fixed) != 1) return null;
            int normal = Integer.numberOfTrailingZeros(fixed);
            boolean upper = (a & fixed) != 0;
            int side = 2 * normal + (upper ? 1 : 0);
            Vec n = t.geometricNormal();
            double component = normal == 0 ? n.x() : normal == 1 ? n.y() : n.z();
            if ((upper ? component : -component) < .99999) return null;
            int corners = (1 << a) | (1 << b) | (1 << c);
            if (first[side] == 0) {
                first[side] = corners;
            } else {
                // Two triangles must share the diagonal, not just an edge or an identical half.
                int common = first[side] & corners;
                if ((complete & (1 << side)) != 0 || Integer.bitCount(common) != 2) return null;
                int diagonal = Integer.numberOfTrailingZeros(common) ^ (31 - Integer.numberOfLeadingZeros(common));
                if (diagonal != (7 ^ fixed)) return null;
                complete |= 1 << side;
            }
            if (normal == axis) {
                if (upper) high |= 1 << i;
                else low |= 1 << i;
            }
        }
        return complete == 63 ? new JoinedPanel(alongX, center, low, high, key, mesh) : null;
    }

    private static int corner(Vec p, boolean alongX, int center) {
        int x = alongX ? unit(p.x()) : unit((p.x() - center) * 8 + .5);
        int z = alongX ? unit((p.z() - center) * 8 + .5) : unit(p.z());
        return x | (unit(p.y()) << 1) | (z << 2);
    }

    private static int unit(double v) {
        return near(v, 0) ? 0 : near(v, 1) ? 1 : -1;
    }

    private static boolean near(double a, int b) {
        return Math.abs(a - b) <= 0.000002;
    }
}
