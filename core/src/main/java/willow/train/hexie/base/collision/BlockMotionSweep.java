package willow.train.hexie.base.collision;

import java.util.Arrays;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Continuous player motion against stationary block boxes. All boxes are stored in displacement
 * space, so vanilla blocks and extended train shells can use different player dimensions in one
 * sweep. The scratch belongs to one caller and holds no references to levels or block states.
 */
public final class BlockMotionSweep {
    private static final double EPS = AabbCollisionSolver.EPSILON;
    private double[] bounds = new double[6 * 16];
    private int end;
    private AABB body;
    private double enter, exit;
    private int axis, entryFaces;

    public void reset(AABB player) {
        end = 0;
        body = player;
    }

    /** Change the player bounds used for subsequent obstacles, retaining previous candidates. */
    public void useBody(AABB player) {
        body = player;
    }

    public void add(double x0, double y0, double z0, double x1, double y1, double z1) {
        if (end == bounds.length) bounds = Arrays.copyOf(bounds, end * 2);
        bounds[end++] = x0 - body.maxX();
        bounds[end++] = x1 - body.minX();
        bounds[end++] = y0 - body.maxY();
        bounds[end++] = y1 - body.minY();
        bounds[end++] = z0 - body.maxZ();
        bounds[end++] = z1 - body.minZ();
    }

    /** Clip at the earliest face, retaining motion parallel to it. At most three axes can stop. */
    public Vec resolve(Vec request) {
        if (end == 0) return request;
        double x = 0, y = 0, z = 0;
        double dx = request.x(), dy = request.y(), dz = request.z();
        for (int pass = 0; pass < 3; pass++) {
            int hit = -1;
            int bestFaces = 4;
            double first = 1.0;
            for (int i = 0; i < end; i += 6) {
                enter = Double.NEGATIVE_INFINITY;
                exit = hit < 0 ? 1.0 : Math.nextUp(first);
                axis = -1;
                entryFaces = 0;
                // At a tile seam prefer the flush face to the adjoining box's corner. Otherwise
                // the order of voxel boxes can stop motion parallel to a continuous wall or floor.
                if (slab(i + 2, y, dy, 1) && slab(i, x, dx, 0) && slab(i + 4, z, dz, 2)
                        && enter >= 0.0 && (enter < first || entryFaces < bestFaces)) {
                    first = enter;
                    hit = axis;
                    bestFaces = entryFaces;
                    if (first == 0.0 && bestFaces == 1) break;
                }
            }
            if (hit < 0) return pass == 0 ? request : new Vec(x + dx, y + dy, z + dz);
            x += first * dx;
            y += first * dy;
            z += first * dz;
            dx = hit == 0 ? 0 : dx * (1 - first);
            dy = hit == 1 ? 0 : dy * (1 - first);
            dz = hit == 2 ? 0 : dz * (1 - first);
            if (dx == 0 && dy == 0 && dz == 0) break;
        }
        return new Vec(x, y, z);
    }

    private boolean slab(int index, double start, double delta, int component) {
        double lo = bounds[index] - start, hi = bounds[index + 1] - start;
        if (Math.abs(delta) < 1e-12) return lo < -EPS && hi > EPS;
        double near = delta > 0 ? lo : hi;
        double far = delta > 0 ? hi : lo;
        if (delta > 0 ? far <= EPS : far >= -EPS) return false;
        double time = Math.abs(near) <= EPS ? 0 : near / delta;
        if (time > enter) {
            enter = time;
            axis = component;
            entryFaces = 1;
        } else if (time == enter) {
            entryFaces++;
        }
        exit = Math.min(exit, far / delta);
        return enter < exit && exit > 0;
    }
}
