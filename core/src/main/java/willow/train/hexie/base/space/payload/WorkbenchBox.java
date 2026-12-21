package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;

/** Shared box geometry for workbench editor nodes and saved carriage nodes. */
public interface WorkbenchBox<B> {
    float MIN_COORD = -12f;
    float MAX_COORD = 13f;
    float MIN_SIZE = 0.03125f;
    int MAX_BOXES = 64;

    String id();
    boolean enabled();
    float minX();
    float minY();
    float minZ();
    float maxX();
    float maxY();
    float maxZ();
    B transformedByRootAnim(Mat4 pose);

    record Bounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {}

    /** Bounds are measured from the block corner. Horizontal turns pivot at (0.5, 0.5). */
    default Bounds rotatedBounds(int steps) {
        return switch (CellPayload.normalizeQuarterTurns(steps)) {
            case 1 -> new Bounds(1f - maxZ(), minY(), clean(minX()), 1f - minZ(), maxY(), clean(maxX()));
            case 2 -> new Bounds(1f - maxX(), minY(), 1f - maxZ(), 1f - minX(), maxY(), 1f - minZ());
            case 3 -> new Bounds(clean(minZ()), minY(), 1f - maxX(), clean(maxZ()), maxY(), 1f - minX());
            default -> new Bounds(minX(), minY(), minZ(), maxX(), maxY(), maxZ());
        };
    }

    default Bounds mirroredBounds(boolean mirrorX) {
        return mirrorX
                ? new Bounds(1f - maxX(), minY(), minZ(), 1f - minX(), maxY(), maxZ())
                : new Bounds(minX(), minY(), 1f - maxZ(), maxX(), maxY(), 1f - minZ());
    }

    private static float clean(float v) {
        return v == 0f ? 0f : v;
    }

    static Bounds normalized(float x0, float y0, float z0, float x1, float y1, float z1) {
        float x = clamp(Math.min(x0, x1));
        float y = clamp(Math.min(y0, y1));
        float z = clamp(Math.min(z0, z1));
        return new Bounds(x, y, z, upper(x, Math.max(x0, x1)), upper(y, Math.max(y0, y1)), upper(z, Math.max(z0, z1)));
    }

    private static float clamp(float value) {
        return PayloadUtil.clampFinite(value, MIN_COORD, MAX_COORD, 0f);
    }

    private static float upper(float lower, float value) {
        float upper = clamp(value);
        return upper - lower < MIN_SIZE ? Math.min(MAX_COORD, lower + MIN_SIZE) : upper;
    }

    /** Box coordinates are block-relative. Door pivots use the center of the block footprint. */
    default Bounds transformedBounds(Mat4 pose) {
        float x0 = Float.POSITIVE_INFINITY, y0 = Float.POSITIVE_INFINITY, z0 = Float.POSITIVE_INFINITY;
        float x1 = Float.NEGATIVE_INFINITY, y1 = Float.NEGATIVE_INFINITY, z1 = Float.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            Vec p = pose.transformPosition(new Vec(
                    ((corner & 4) == 0 ? minX() : maxX()) - 0.5,
                    (corner & 2) == 0 ? minY() : maxY(),
                    ((corner & 1) == 0 ? minZ() : maxZ()) - 0.5));
            float x = (float) (p.x() + 0.5), y = (float) p.y(), z = (float) (p.z() + 0.5);
            x0 = Math.min(x0, x);
            y0 = Math.min(y0, y);
            z0 = Math.min(z0, z);
            x1 = Math.max(x1, x);
            y1 = Math.max(y1, y);
            z1 = Math.max(z1, z);
        }
        return new Bounds(x0, y0, z0, x1, y1, z1);
    }

    /** Legacy door interaction boxes are appended only if no existing ID or bounds match. */
    static <B extends WorkbenchBox<?>> List<B> merge(List<B> boxes, List<B> legacy) {
        if ((boxes == null || boxes.isEmpty()) && (legacy == null || legacy.isEmpty())) return List.of();
        List<B> merged = new ArrayList<>();
        if (boxes != null) {
            for (B box : boxes) {
                if (merged.size() == MAX_BOXES) break;
                if (box != null) merged.add(box);
            }
        }
        if (legacy != null) {
            for (B box : legacy) {
                if (merged.size() == MAX_BOXES) break;
                if (box != null && !contains(merged, box)) merged.add(box);
            }
        }
        return List.copyOf(merged);
    }

    private static boolean contains(List<? extends WorkbenchBox<?>> boxes, WorkbenchBox<?> box) {
        for (WorkbenchBox<?> other : boxes) {
            if (box.id().equals(other.id()) || sameBounds(box, other)) return true;
        }
        return false;
    }

    private static boolean sameBounds(WorkbenchBox<?> a, WorkbenchBox<?> b) {
        return Math.abs(a.minX() - b.minX()) <= 1e-4f
                && Math.abs(a.minY() - b.minY()) <= 1e-4f
                && Math.abs(a.minZ() - b.minZ()) <= 1e-4f
                && Math.abs(a.maxX() - b.maxX()) <= 1e-4f
                && Math.abs(a.maxY() - b.maxY()) <= 1e-4f
                && Math.abs(a.maxZ() - b.maxZ()) <= 1e-4f;
    }
}
