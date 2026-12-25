package willow.train.hexie.mc.neoforge1211.host;

import dev.hexie.renderer.parse.CompiledMesh;
import java.util.Arrays;
import java.util.WeakHashMap;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.DecalProjection;
import willow.train.hexie.custom.sticker.DecalProjection.Plane;

/**
 * Conservative bounds over consecutive runs of the immutable compiled triangle stream.
 * Meshes are already batched by section / material. Preserve their order for equal-depth
 * ties and retain neither the mesh nor any per-triangle owner or vertex data.
 */
final class ProjectionIndex {
    private static final int RUN = 16;
    private static final int PAGE = 16 * RUN;
    private final WeakHashMap<CompiledMesh, Ranges> cached = new WeakHashMap<>();

    void clear() { cached.clear(); }

    Ranges ranges(CompiledMesh mesh) {
        return mesh.triangles().size() < 128 ? null : cached.computeIfAbsent(mesh, Ranges::new);
    }

    interface Region {
        boolean outside(double x0, double y0, double z0, double x1, double y1, double z1);

        default boolean outside(CompiledMesh.Tri t) {
            var a = t.a().pos();
            var b = t.b().pos();
            var c = t.c().pos();
            return outside(Math.min(a.x(), Math.min(b.x(), c.x())), Math.min(a.y(), Math.min(b.y(), c.y())),
                    Math.min(a.z(), Math.min(b.z(), c.z())), Math.max(a.x(), Math.max(b.x(), c.x())),
                    Math.max(a.y(), Math.max(b.y(), c.y())), Math.max(a.z(), Math.max(b.z(), c.z())));
        }
    }

    /** Project local bounds onto the image axes so rotated boxes don't flood the visibility pass. */
    record Footprint(Axis u, Axis v, Axis depth) implements Region {
        Footprint(Plane plane, Mat4 world) {
            this(new Axis(plane.right(), plane.width(), plane.center(), world),
                    new Axis(plane.up(), plane.height(), plane.center(), world),
                    new Axis(plane.normal(), 2 * DecalProjection.MAX_DEPTH, plane.center(), world));
        }

        @Override
        public boolean outside(double x0, double y0, double z0, double x1, double y1, double z1) {
            return u.outside(x0, y0, z0, x1, y1, z1) || v.outside(x0, y0, z0, x1, y1, z1)
                    || depth.outside(x0, y0, z0, x1, y1, z1);
        }
    }

    private record Axis(double x, double y, double z, double offset, double half) {
        Axis(Vec axis, double size, Vec center, Mat4 world) {
            this(dot(axis, world, 0), dot(axis, world, 1), dot(axis, world, 2),
                    world.extractTranslation().subtract(center).dot(axis), size * .5 + 1e-7);
        }

        private static double dot(Vec a, Mat4 m, int column) {
            return a.x() * m.get(0, column) + a.y() * m.get(1, column) + a.z() * m.get(2, column);
        }

        boolean outside(double x0, double y0, double z0, double x1, double y1, double z1) {
            return offset + x * (x < 0 ? x1 : x0) + y * (y < 0 ? y1 : y0) + z * (z < 0 ? z1 : z0) > half
                    || offset + x * (x < 0 ? x0 : x1) + y * (y < 0 ? y0 : y1) + z * (z < 0 ? z0 : z1) < -half;
        }
    }

    static final class Ranges {
        private final double[] runs, pages;

        Ranges(CompiledMesh mesh) {
            var triangles = mesh.triangles();
            runs = bounds(Math.ceilDiv(triangles.size(), RUN));
            pages = bounds(Math.ceilDiv(triangles.size(), PAGE));
            for (int i = 0; i < triangles.size(); i++) {
                var t = triangles.get(i);
                int run = i / RUN * 6;
                include(runs, run, t.a().pos());
                include(runs, run, t.b().pos());
                include(runs, run, t.c().pos());
            }
            for (int i = 0; i < runs.length; i += 6) {
                int page = (i / (6 * (PAGE / RUN))) * 6;
                for (int k = 0; k < 3; k++) {
                    pages[page+k] = Math.min(pages[page+k], runs[i+k]);
                    pages[page+3+k] = Math.max(pages[page+3+k], runs[i+3+k]);
                }
            }
        }

        private static double[] bounds(int count) {
            double[] result = new double[count * 6];
            for (int i = 0; i < result.length; i += 6) {
                Arrays.fill(result, i, i + 3, Double.POSITIVE_INFINITY);
                Arrays.fill(result, i + 3, i + 6, Double.NEGATIVE_INFINITY);
            }
            return result;
        }

        private static void include(double[] bounds, int i, dev.hexie.renderer.Vec v) {
            bounds[i] = Math.min(bounds[i], v.x());
            bounds[i+1] = Math.min(bounds[i+1], v.y());
            bounds[i+2] = Math.min(bounds[i+2], v.z());
            bounds[i+3] = Math.max(bounds[i+3], v.x());
            bounds[i+4] = Math.max(bounds[i+4], v.y());
            bounds[i+5] = Math.max(bounds[i+5], v.z());
        }

        int skip(int i, Region region) {
            if (i % RUN != 0) return 0;
            if (i % PAGE == 0 && outside(pages, i / PAGE * 6, region)) return PAGE;
            return outside(runs, i / RUN * 6, region) ? RUN : 0;
        }

        private static boolean outside(double[] b, int i, Region region) {
            return region.outside(b[i], b[i+1], b[i+2], b[i+3], b[i+4], b[i+5]);
        }
    }
}
