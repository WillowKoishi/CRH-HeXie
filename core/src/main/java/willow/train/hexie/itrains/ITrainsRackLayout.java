package willow.train.hexie.itrains;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController.PlacementPreview;
import willow.train.hexie.custom.freeplace.RackMount;
import willow.train.hexie.custom.sticker.StickerPlaneMath;

/** Wall placement in the carriage's own coordinates, independent of the preview camera. */
public final class ITrainsRackLayout {
    private static final FreePlacePlacementController PLACER = new FreePlacePlacementController();
    private static final List<Face> HORIZONTAL = List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST);

    private ITrainsRackLayout() {}

    public static boolean isRack(FreePlaceConfig cfg) {
        return cfg != null && cfg.modelId().equals(FreePlaceModel.LUGGAGE_RACK.id());
    }

    public static Face front(FreePlaceConfig cfg) {
        return RackMount.front(cfg);
    }

    public static boolean support(BlockId id, boolean freePlace) {
        return !freePlace && !id.isAir() && !id.isWater() && !id.path().contains("door");
    }

    public static boolean hasWall(Cell owner, Predicate<Cell> support) {
        for (Face face : HORIZONTAL) {
            if (support.test(new Cell(owner.x() + face.dx(), owner.y(), owner.z() + face.dz()))) return true;
        }
        return false;
    }

    public static Optional<PlacementPreview> place(Cell wall, Face face, Vec hit, List<AABB> boxes,
                                                    Vec carriageCenter, boolean exterior, boolean fine) {
        if (face.dy() != 0) return Optional.empty();
        // An intact shell hides the inside. Project the visible point back onto the actual
        // inner surface, including thin panels and stepped shapes, before snapping.
        Vec outward = StickerPlaneMath.outward(face);
        if (exterior && hit.sub(carriageCenter).dot(outward) > 0) {
            var inner = FreePlacePlacementController.clipBoxes(hit.sub(outward.scale(4)), hit, wall, boxes);
            if (inner.isEmpty() || inner.get().face() != face.opposite()) return Optional.empty();
            hit = inner.get().hitPos();
            face = face.opposite();
        }
        return PLACER.solvePreview(FreePlaceModel.LUGGAGE_RACK.id(), wall, face, hit, boxes, Face.NORTH, fine);
    }

    /** A recessed wall can put the visible centre inside its block. Copy the owning grid cell
     * independently of that sub-block offset, including when mirroring to the other side. */
    public static Cell copyAnchor(Vec center, FreePlaceConfig transformed) {
        return new Cell((int) Math.floor(center.x() - transformed.offsetX()),
                (int) Math.floor(center.y() - transformed.offsetY()),
                (int) Math.floor(center.z() - transformed.offsetZ()));
    }
}
