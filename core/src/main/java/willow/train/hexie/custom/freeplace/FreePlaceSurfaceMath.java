package willow.train.hexie.custom.freeplace;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerPlaneMath;

/**
 * Pure-Java surface patch solver for Free Place stepped/inset collision boxes,
 * migrated verbatim from {@code FreePlaceSurface}.
 */
public record FreePlaceSurfaceMath(AABB bounds, Face face, Vec hit) {
    public static final double EPSILON = 1e-4;

    public FreePlaceSurfaceMath {
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(hit, "hit");
    }

    /** Convenience overload deriving overall union bounds directly from {@code localBoxes}. */
    public static FreePlaceSurfaceMath find(List<AABB> localBoxes, Cell pos, Face face, Vec hitWorld) {
        if (localBoxes == null || localBoxes.isEmpty() || pos == null || face == null || hitWorld == null) {
            return null;
        }
        AABB overall = unionBounds(localBoxes);
        if (overall == null) {
            return null;
        }
        return find(localBoxes, overall, pos, face, hitWorld);
    }

    public static FreePlaceSurfaceMath find(List<AABB> localBoxes, AABB overallBounds, Cell pos, Face face, Vec hitWorld) {
        if (localBoxes == null || localBoxes.isEmpty() || overallBounds == null || pos == null || face == null || hitWorld == null) {
            return null;
        }
        Vec local = new Vec(hitWorld.x() - pos.x(), hitWorld.y() - pos.y(), hitWorld.z() - pos.z());
        int normalAxis = axisOf(face);
        boolean positive = isPositive(face);
        AABB selected = null;
        double largestArea = -1d;

        for (AABB box : localBoxes) {
            double edge = positive ? maxAxis(box, normalAxis) : minAxis(box, normalAxis);
            if (Math.abs(coord(local, normalAxis) - edge) > EPSILON) continue;
            List<AABB> patches = List.of(slice(box, normalAxis, edge, edge));
            for (AABB other : localBoxes) {
                boolean covers = positive
                        ? minAxis(other, normalAxis) <= edge + EPSILON && maxAxis(other, normalAxis) > edge + EPSILON
                        : maxAxis(other, normalAxis) >= edge - EPSILON && minAxis(other, normalAxis) < edge - EPSILON;
                if (!covers) continue;
                List<AABB> remaining = new ArrayList<>();
                for (AABB patch : patches) remaining.addAll(subtract(patch, other, normalAxis));
                patches = remaining;
            }
            for (AABB patch : patches) {
                double area = 1d;
                boolean inside = true;
                for (int axis = 0; axis < 3; axis++) {
                    if (axis == normalAxis) continue;
                    double c = coord(local, axis);
                    inside &= c >= minAxis(patch, axis) - EPSILON && c <= maxAxis(patch, axis) + EPSILON;
                    area *= maxAxis(patch, axis) - minAxis(patch, axis);
                }
                if (inside && area > largestArea) {
                    selected = patch;
                    largestArea = area;
                }
            }
        }
        if (selected == null) {
            double edge = positive ? maxAxis(overallBounds, normalAxis) : minAxis(overallBounds, normalAxis);
            selected = slice(overallBounds, normalAxis, edge, edge);
        }
        AABB worldBounds = new AABB(
                selected.minX() + pos.x(), selected.minY() + pos.y(), selected.minZ() + pos.z(),
                selected.maxX() + pos.x(), selected.maxY() + pos.y(), selected.maxZ() + pos.z());
        return new FreePlaceSurfaceMath(worldBounds, face, hitWorld);
    }

    public Vec center() {
        Vec c = new Vec((bounds.minX() + bounds.maxX()) * 0.5,
                (bounds.minY() + bounds.maxY()) * 0.5,
                (bounds.minZ() + bounds.maxZ()) * 0.5);
        int axis = axisOf(face);
        double edge = isPositive(face) ? maxAxis(bounds, axis) : minAxis(bounds, axis);
        int step = isPositive(face) ? 1 : -1;
        return c.add(StickerPlaneMath.outward(face).scale((edge - coord(c, axis)) * step));
    }

    public Vec placementPoint(boolean gridSnap) {
        if (!gridSnap) return center();
        return new Vec(coordinate(0), coordinate(1), coordinate(2));
    }

    private double coordinate(int axis) {
        if (axis == axisOf(face)) return coord(center(), axis);
        double snapped = Math.round(coord(hit, axis) * 16d) / 16d;
        return Math.max(minAxis(bounds, axis), Math.min(maxAxis(bounds, axis), snapped));
    }

    public Vec offset(Cell owner, boolean gridSnap) {
        Vec ownerCenter = new Vec(owner.x() + 0.5, owner.y() + 0.5, owner.z() + 0.5);
        Vec ownerFace = ownerCenter.sub(StickerPlaneMath.outward(face).scale(0.5));
        return placementPoint(gridSnap).sub(ownerFace);
    }

    /** Exact origin of the actual stepped/inset collision plane for 16x16 grid projection (1:1 Ref FreePlaceSurface). */
    public Vec gridOrigin(Cell target) {
        Vec origin = StickerPlaneMath.faceCenter(target, face);
        Vec out = StickerPlaneMath.outward(face);
        double distance = center().sub(origin).dot(out);
        return origin.add(out.scale(distance));
    }

    public StickerPlaneMath.UV project(Cell target, Vec point) {
        Vec delta = point.sub(gridOrigin(target));
        return new StickerPlaneMath.UV(
                delta.dot(StickerPlaneMath.axisU(face)),
                delta.dot(StickerPlaneMath.axisV(face)));
    }

    public Vec unproject(Cell target, double u, double v, double bias) {
        return gridOrigin(target)
                .add(StickerPlaneMath.axisU(face).scale(u))
                .add(StickerPlaneMath.axisV(face).scale(v))
                .add(StickerPlaneMath.outward(face).scale(bias));
    }

    private static AABB slice(AABB box, int axis, double min, double max) {
        return new AABB(
                axis == 0 ? min : box.minX(), axis == 1 ? min : box.minY(), axis == 2 ? min : box.minZ(),
                axis == 0 ? max : box.maxX(), axis == 1 ? max : box.maxY(), axis == 2 ? max : box.maxZ());
    }

    private static List<AABB> subtract(AABB patch, AABB cover, int normalAxis) {
        int u = normalAxis == 0 ? 1 : 0;
        int v = normalAxis == 2 ? 1 : 2;
        double u0 = Math.max(minAxis(patch, u), minAxis(cover, u));
        double u1 = Math.min(maxAxis(patch, u), maxAxis(cover, u));
        double v0 = Math.max(minAxis(patch, v), minAxis(cover, v));
        double v1 = Math.min(maxAxis(patch, v), maxAxis(cover, v));
        if (u1 - u0 <= EPSILON || v1 - v0 <= EPSILON) return List.of(patch);
        List<AABB> result = new ArrayList<>(4);
        if (u0 - minAxis(patch, u) > EPSILON) result.add(slice(patch, u, minAxis(patch, u), u0));
        if (maxAxis(patch, u) - u1 > EPSILON) result.add(slice(patch, u, u1, maxAxis(patch, u)));
        AABB middle = slice(patch, u, u0, u1);
        if (v0 - minAxis(middle, v) > EPSILON) result.add(slice(middle, v, minAxis(middle, v), v0));
        if (maxAxis(middle, v) - v1 > EPSILON) result.add(slice(middle, v, v1, maxAxis(middle, v)));
        return result;
    }

    private static int axisOf(Face f) {
        return switch (f) {
            case EAST, WEST -> 0;
            case UP, DOWN -> 1;
            case NORTH, SOUTH -> 2;
        };
    }

    private static boolean isPositive(Face f) {
        return f == Face.EAST || f == Face.UP || f == Face.SOUTH;
    }

    private static double coord(Vec v, int axis) {
        return axis == 0 ? v.x() : axis == 1 ? v.y() : v.z();
    }

    private static double minAxis(AABB b, int axis) {
        return axis == 0 ? b.minX() : axis == 1 ? b.minY() : b.minZ();
    }

    private static double maxAxis(AABB b, int axis) {
        return axis == 0 ? b.maxX() : axis == 1 ? b.maxY() : b.maxZ();
    }

    private static AABB unionBounds(List<AABB> boxes) {
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        boolean any = false;
        for (AABB b : boxes) {
            if (b == null) continue;
            any = true;
            minX = Math.min(minX, b.minX());
            minY = Math.min(minY, b.minY());
            minZ = Math.min(minZ, b.minZ());
            maxX = Math.max(maxX, b.maxX());
            maxY = Math.max(maxY, b.maxY());
            maxZ = Math.max(maxZ, b.maxZ());
        }
        return any ? new AABB(minX, minY, minZ, maxX, maxY, maxZ) : null;
    }
}
