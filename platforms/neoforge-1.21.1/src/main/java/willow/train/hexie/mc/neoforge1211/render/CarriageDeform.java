package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.Vec;
import java.util.List;
import willow.train.hexie.render.DeformedMeshSubmission;

/** Consecutive local shapes of a carriage end. The renderer can retain a frozen earlier frame. */
record CarriageDeform(String model, DeformedMeshSubmission from, DeformedMeshSubmission to,
                      Corners vertices, Corners normals) {
    // A moving source may submit the same endpoint for several ticks. Keep its stream alive,
    // pin both endpoints to the latest shape, and never replay the preceding interpolation.
    static CarriageDeform moving(String model, DeformedMeshSubmission mesh, CarriageDeform previous) {
        if (previous != null && previous.from != null && mesh.poseRevision() != 1L
                && previous.to.poseRevision() == mesh.poseRevision()
                && previous.to.groupId() == mesh.groupId() && previous.model.equals(model)
                && previous.to.vertices().size() == mesh.vertices().size()
                && previous.to.normals().size() == mesh.normals().size()) {
            if (previous.from == mesh && previous.to == mesh) return previous;
            return new CarriageDeform(model, mesh, mesh,
                    new Corners(mesh.vertices(), mesh.vertices(), false, null),
                    new Corners(mesh.normals(), mesh.normals(), true, null));
        }
        return next(model, mesh, previous);
    }

    static CarriageDeform next(String model, DeformedMeshSubmission mesh, CarriageDeform previous) {
        boolean compatible = previous != null && model.equals(previous.model)
                && previous.to.groupId() == mesh.groupId()
                && previous.to.poseRevision() != mesh.poseRevision()
                && previous.to.vertices().size() == mesh.vertices().size()
                && previous.to.normals().size() == mesh.normals().size();
        if (!compatible) return new CarriageDeform(model, null, mesh, null, null);
        var start = previous.to;
        return new CarriageDeform(model, start, mesh,
                new Corners(start.vertices(), mesh.vertices(), false, previous.vertices),
                new Corners(start.normals(), mesh.normals(), true, previous.normals));
    }

    ProceduralDeform sample(float partialTick) {
        double t = Float.isFinite(partialTick) ? Math.clamp(partialTick, 0f, 1f) : 0;
        return new ProceduralDeform(to.groupId(), to.groupId(), to.poseRevision(),
                vertices.sample(t), normals.sample(t));
    }

    /** Compare both endpoints once per tick. Two edges meeting at one tick can split at the next.
     * Positions and normals are independent so a shared corner can still have a hard edge. */
    private static final class Corners {
        private final List<willow.train.hexie.base.spatial.model.Vec> from, to;
        private final boolean normal;
        private final ProceduralDeform.CornerLayout layout;
        private final Vec[] fixed;
        private final List<Vec> stationary;

        Corners(List<willow.train.hexie.base.spatial.model.Vec> from,
                List<willow.train.hexie.base.spatial.model.Vec> to, boolean normal, Corners priorLayout) {
            this.from = from;
            this.to = to;
            this.normal = normal;
            if (priorLayout != null && priorLayout.accepts(to)) {
                layout = priorLayout.layout;
                fixed = priorLayout.fixed;
                stationary = priorLayout.stationary;
                return;
            }
            int size = from.size();
            int[] first = new int[size];
            fixed = new Vec[size];
            // A small direct map is sufficient. A collision just costs another interpolation.
            int[] seen = new int[Integer.highestOneBit(size) << 1];
            boolean moving = false;
            for (int i = 0; i < size; i++) {
                var a = from.get(i);
                var b = to.get(i);
                int hash = 31 * a.hashCode() + b.hashCode();
                int slot = (hash ^ (hash >>> 16)) & (seen.length - 1);
                int prior = seen[slot] - 1;
                if (prior >= 0 && a.equals(from.get(prior)) && b.equals(to.get(prior))) {
                    first[i] = prior;
                    fixed[i] = fixed[prior];
                    continue;
                }
                seen[slot] = i + 1;
                first[i] = i;
                if (a.equals(b)) fixed[i] = mix(i, 0);
                else moving = true;
            }
            layout = moving ? new ProceduralDeform.CornerLayout(first) : null;
            stationary = moving ? null : List.of(fixed);
        }

        // This sample's end is the next sample's start. Sharing is valid only while
        // stationary corners stay fixed and every welded corner still has the same end.
        private boolean accepts(List<willow.train.hexie.base.spatial.model.Vec> next) {
            if (stationary != null) return to.equals(next);
            for (int i = 0; i < next.size(); i++) {
                if (fixed[i] != null) {
                    if (!to.get(i).equals(next.get(i))) return false;
                } else {
                    int first = layout.sourceCorner(i);
                    if (first != i && !next.get(first).equals(next.get(i))) return false;
                }
            }
            return true;
        }

        List<Vec> sample(double t) {
            if (stationary != null) return stationary;
            return layout.sample(i -> fixed[i] == null ? mix(i, t) : fixed[i]);
        }

        private Vec mix(int i, double t) {
            var p = from.get(i);
            var q = to.get(i);
            double x = p.x() + (q.x() - p.x()) * t;
            double y = p.y() + (q.y() - p.y()) * t;
            double z = p.z() + (q.z() - p.z()) * t;
            if (normal) {
                double len = Math.sqrt(x * x + y * y + z * z);
                if (len > 1e-12) {
                    x /= len;
                    y /= len;
                    z /= len;
                } else {
                    x = q.x();
                    y = q.y();
                    z = q.z();
                }
            }
            return new Vec(x, y, z);
        }
    }
}
