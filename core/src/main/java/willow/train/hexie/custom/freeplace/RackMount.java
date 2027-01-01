package willow.train.hexie.custom.freeplace;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController.PlacementPreview;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;

/** The anchor is a storage cell. The back rail touches the visible skin, which may
 * be recessed, sloped or extend through either side of the anchor's grid plane. */
public final class RackMount {
    private RackMount() {}

    public static Face front(FreePlaceConfig pose) {
        return switch (Math.round(pose.yaw() / 90f) % 4) {
            case 1 -> Face.EAST;
            case 2 -> Face.SOUTH;
            case 3 -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    static Vec rear(Cell owner, FreePlaceConfig pose) {
        return new Vec(owner.x() + .5 + pose.offsetX(), owner.y() + .5 + pose.offsetY(),
                owner.z() + .5 + pose.offsetZ()).add(pose.rotationQuat().rotate(new Vec(0, 0, .5)));
    }

    /** Copying to the opposite wall mirrors across the aisle, just like a Pro array.
     * A half-turn would reverse the offset along the carriage as well. */
    public static FreePlaceConfig mirrorAcrossAisle(FreePlaceConfig source) {
        Face from = front(source);
        var mirror = from.dx() == 0 ? FreePlaceConfig.MirrorMode.LEFT_RIGHT : FreePlaceConfig.MirrorMode.FRONT_BACK;
        return source.transform(mirror, 0);
    }

    /** Cast from the aisle at the actual mounting height. A triangle's centroid or
     * the maximum depth of the whole side panel is wrong under a curved roof. */
    public static Vec contact(Cell wall, Face front, Vec at, List<SurfaceQuad> faces) {
        if (front.dy() != 0 || faces.isEmpty()) return null;
        Vec n = StickerPlaneMath.outward(front);
        Vec origin = at.add(n.scale(1.05 + StickerPlaneMath.faceCenter(wall, front).sub(at).dot(n)));
        SurfaceRay ray = new SurfaceRay(origin, n.scale(-1));
        double closest = 2.10;
        boolean found = false;
        for (var q : faces) {
            if (q.normal().dot(n) < .25) continue;
            var hit = ray.hit(q.p0(), q.p1(), q.p2(), closest);
            if (hit != null) {
                closest = hit.distance();
                found = true;
            }
            if (q.p2().equals(q.p3())) continue;
            hit = ray.hit(q.p0(), q.p2(), q.p3(), closest);
            if (hit != null) {
                closest = hit.distance();
                found = true;
            }
        }
        return found ? origin.sub(n.scale(closest)) : null;
    }

    /** With a direct ray hit, keep the chosen height. Snap only in the wall plane,
     * then project again so a 1/16 step on a slope never leaves the rack floating. */
    public static Optional<PlacementPreview> place(Cell wall, Face front, Vec hit, boolean fine,
                                                    List<SurfaceQuad> faces, boolean direct) {
        if (front.dy() != 0) return Optional.empty();
        Vec n = StickerPlaneMath.outward(front);
        Vec center = StickerPlaneMath.faceCenter(wall, front);
        Vec at = fine ? new Vec(snap(hit.x()), snap(hit.y()), snap(hit.z())) : hit;
        Vec point = direct && !fine ? hit : contact(wall, front, at, faces);
        if (point == null) {
            // A small face may not cover the snapped point. Never snap into a hole.
            point = direct ? hit : contact(wall, front, hit, faces);
            if (point == null) return Optional.empty();
        }
        var owner = new Cell(wall.x()+front.dx(), wall.y(), wall.z()+front.dz());
        Vec delta = point.sub(center);
        if (!Double.isFinite(delta.lengthSquared()) || Math.abs(delta.x()) > FreePlaceConfig.MAX_OFFSET
                || Math.abs(delta.y()) > FreePlaceConfig.MAX_OFFSET
                || Math.abs(delta.z()) > FreePlaceConfig.MAX_OFFSET) return Optional.empty();
        var pose = new FreePlaceConfig(FreePlaceModel.ID_LUGGAGE_RACK,
                FreePlaceConfig.initialYawForPlacement(front, null), 0, 0,
                (float) delta.x(), (float) delta.y(), (float) delta.z());
        Vec plane = center.add(n.scale(delta.dot(n)));
        Vec extent = new Vec(Math.abs(n.z())*.5, .5, Math.abs(n.x())*.5);
        return Optional.of(new PlacementPreview(owner, front, point,
                new AABB(plane.sub(extent), plane.add(extent)), pose, fine));
    }

    private static double snap(double v) { return Math.round(v * 16) / 16d; }

    /** At the eaves the adjacent cell is often the centre roof. Store the rack in
     * a free cell directly below the roof with a side-wall neighbour, keeping the
     * exact projected position. Never displace a previously installed rack. */
    public static Optional<PlacementPreview> belowRoof(PlacementPreview p, Predicate<Cell> free,
                                                       Predicate<Cell> support) {
        var owner = p.placeCell();
        var face = p.surfaceFace();
        for (int back = 1; back >= 0; back--) {
            var cell = new Cell(owner.x()-back*face.dx(), owner.y()-1, owner.z()-back*face.dz());
            if (!free.test(cell) || !support.test(new Cell(cell.x()-face.dx(), cell.y(), cell.z()-face.dz()))) continue;
            var cfg = p.config();
            float x = cfg.offsetX()+back*face.dx(), y = cfg.offsetY()+1, z = cfg.offsetZ()+back*face.dz();
            if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > FreePlaceConfig.MAX_OFFSET) continue;
            return Optional.of(new PlacementPreview(cell, face, p.hitPos(), p.surfacePatch(),
                    cfg.withOffset(x, y, z), p.fineGrid()));
        }
        return Optional.empty();
    }

    /** Project a loose placement onto the skin. Joined rails keep their own depth. */
    public static FreePlaceConfig fit(Cell owner, Face front, FreePlaceConfig pose, List<SurfaceQuad> faces) {
        if (faces.isEmpty() || front.dy() != 0 || pose.model() != FreePlaceModel.LUGGAGE_RACK) return pose;
        var wall = new Cell(owner.x()-front.dx(), owner.y(), owner.z()-front.dz());
        Vec offset = new Vec(pose.offsetX(), pose.offsetY(), pose.offsetZ());
        Vec rear = rear(owner, pose);
        Vec point = contact(wall, front, rear, faces);
        if (point == null) return pose;
        Vec adjusted = offset.add(point.sub(rear));
        return pose.withOffset((float) adjusted.x(), pose.offsetY(), (float) adjusted.z());
    }
}
