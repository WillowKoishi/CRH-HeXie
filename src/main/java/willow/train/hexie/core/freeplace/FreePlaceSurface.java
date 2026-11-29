package willow.train.hexie.core.freeplace;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.core.sticker.StickerPlaneMath;

/** The particular collision-box face under the cursor, including inset and stepped surfaces. */
public record FreePlaceSurface(AABB bounds, Direction face, Vec3 hit) {
    private static final double EPSILON = 1e-4;

    public static FreePlaceSurface find(VoxelShape shape, BlockPos pos, BlockHitResult hit) {
        if (shape == null || shape.isEmpty() || hit == null) return null;
        Direction face = hit.getDirection();
        Vec3 local = hit.getLocation().subtract(Vec3.atLowerCornerOf(pos));
        AABB selected = null;
        double largestArea = -1;
        List<AABB> boxes = shape.toAabbs();
        for (AABB box : boxes) {
            double edge = face.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? box.max(face.getAxis()) : box.min(face.getAxis());
            if (Math.abs(local.get(face.getAxis()) - edge) > EPSILON) continue;
            List<AABB> patches = List.of(slice(box, face.getAxis(), edge, edge));
            // Do not center the lower tread of a stair under its upper box.
            for (AABB other : boxes) {
                boolean covers = face.getAxisDirection() == Direction.AxisDirection.POSITIVE
                        ? other.min(face.getAxis()) <= edge + EPSILON && other.max(face.getAxis()) > edge + EPSILON
                        : other.max(face.getAxis()) >= edge - EPSILON && other.min(face.getAxis()) < edge - EPSILON;
                if (!covers) continue;
                var remaining = new ArrayList<AABB>();
                for (AABB patch : patches) remaining.addAll(subtract(patch, other, face.getAxis()));
                patches = remaining;
            }
            for (AABB patch : patches) {
                double area = 1;
                boolean inside = true;
                for (Direction.Axis axis : Direction.Axis.values()) {
                    if (axis == face.getAxis()) continue;
                    inside &= local.get(axis) >= patch.min(axis) - EPSILON && local.get(axis) <= patch.max(axis) + EPSILON;
                    area *= patch.max(axis) - patch.min(axis);
                }
                if (inside && area > largestArea) {
                    selected = patch;
                    largestArea = area;
                }
            }
        }
        if (selected == null) {
            // Fallback to the overall face plane when grazing a stepped edge or floating-point boundary.
            AABB b = shape.bounds();
            double edge = face.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? b.max(face.getAxis()) : b.min(face.getAxis());
            selected = slice(b, face.getAxis(), edge, edge);
        }
        return new FreePlaceSurface(selected.move(pos), face, hit.getLocation());
    }

    private static AABB slice(AABB box, Direction.Axis axis, double min, double max) {
        return new AABB(axis == Direction.Axis.X ? min : box.minX, axis == Direction.Axis.Y ? min : box.minY,
                axis == Direction.Axis.Z ? min : box.minZ, axis == Direction.Axis.X ? max : box.maxX,
                axis == Direction.Axis.Y ? max : box.maxY, axis == Direction.Axis.Z ? max : box.maxZ);
    }

    private static List<AABB> subtract(AABB patch, AABB cover, Direction.Axis normal) {
        Direction.Axis u = normal == Direction.Axis.X ? Direction.Axis.Y : Direction.Axis.X;
        Direction.Axis v = normal == Direction.Axis.Z ? Direction.Axis.Y : Direction.Axis.Z;
        double u0 = Math.max(patch.min(u), cover.min(u)), u1 = Math.min(patch.max(u), cover.max(u));
        double v0 = Math.max(patch.min(v), cover.min(v)), v1 = Math.min(patch.max(v), cover.max(v));
        if (u1 - u0 <= EPSILON || v1 - v0 <= EPSILON) return List.of(patch);
        var result = new ArrayList<AABB>(4);
        if (u0 - patch.min(u) > EPSILON) result.add(slice(patch, u, patch.min(u), u0));
        if (patch.max(u) - u1 > EPSILON) result.add(slice(patch, u, u1, patch.max(u)));
        AABB middle = slice(patch, u, u0, u1);
        if (v0 - patch.min(v) > EPSILON) result.add(slice(middle, v, patch.min(v), v0));
        if (patch.max(v) - v1 > EPSILON) result.add(slice(middle, v, v1, patch.max(v)));
        return result;
    }

    public Vec3 center() {
        Vec3 center = bounds.getCenter();
        double edge = face.getAxisDirection() == Direction.AxisDirection.POSITIVE
                ? bounds.max(face.getAxis()) : bounds.min(face.getAxis());
        return center.add(StickerPlaneMath.outward(face).scale(
                (edge - center.get(face.getAxis())) * face.getAxisDirection().getStep()));
    }

    /** Preserve the one-pixel grid spacing; clamp its point to the actual collision face. */
    public Vec3 placementPoint(boolean gridSnap) {
        if (!gridSnap) return center();
        return new Vec3(coordinate(Direction.Axis.X), coordinate(Direction.Axis.Y), coordinate(Direction.Axis.Z));
    }

    private double coordinate(Direction.Axis axis) {
        if (axis == face.getAxis()) return center().get(axis);
        double snapped = Math.round(hit.get(axis) * 16) / 16d;
        return Math.max(bounds.min(axis), Math.min(bounds.max(axis), snapped));
    }

    /** The owner stays in a replaceable cell; its model moves back onto the supporting face. */
    public Vec3 offset(BlockPos owner, boolean gridSnap) {
        Vec3 ownerFace = Vec3.atCenterOf(owner).subtract(StickerPlaneMath.outward(face).scale(.5));
        return placementPoint(gridSnap).subtract(ownerFace);
    }

    public Vec3 gridOrigin(BlockPos target) {
        Vec3 origin = StickerPlaneMath.faceCenter(target, face);
        double distance = center().subtract(origin).dot(StickerPlaneMath.outward(face));
        return origin.add(StickerPlaneMath.outward(face).scale(distance));
    }

    public StickerPlaneMath.UV project(BlockPos target, Vec3 point) {
        Vec3 delta = point.subtract(gridOrigin(target));
        return new StickerPlaneMath.UV(delta.dot(StickerPlaneMath.axisU(face)), delta.dot(StickerPlaneMath.axisV(face)));
    }

    public Vec3 unproject(BlockPos target, double u, double v, double bias) {
        return gridOrigin(target).add(StickerPlaneMath.axisU(face).scale(u))
                .add(StickerPlaneMath.axisV(face).scale(v)).add(StickerPlaneMath.outward(face).scale(bias));
    }
}
