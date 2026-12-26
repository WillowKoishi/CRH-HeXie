package willow.train.hexie.custom.freeplace;

import java.util.List;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.ClippedPoly3D;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;

/** Fits an upright octagonal vent to the exposed roof skin, leaving the roof intact. */
public final class RoofVentPlacement {
    private static final double EPSILON = StickerWindowPreviewClipper.CLIP_EPSILON;
    private static final double MAX_ADJUSTMENT = 4.0 / 16.0;

    private RoofVentPlacement() {}

    public static boolean isVent(FreePlaceModel model) {
        return model == FreePlaceModel.ROOF_VENT_A || model == FreePlaceModel.ROOF_VENT_B
                || model == FreePlaceModel.ROOF_VENT_C;
    }

    public static FreePlaceConfig fit(Cell cell, FreePlaceConfig cfg, List<SurfaceQuad> surfaces) {
        FreePlaceModel model = cfg.model();
        if (!isVent(model) || cfg.pitch() != 0 || cfg.roll() != 0 || surfaces.isEmpty()) return cfg;

        // One bevel per corner gives the same regular octagon as the stem.
        var probe = model.placementProbeBounds();
        float width = (float) (probe.maxX() - probe.minX());
        float bevel = (float) (width * (1 - Math.sqrt(0.5)));
        var footprint = new WindowParams(0, 0, 0, width / 2, bevel, width, width, cfg.offsetX(), -cfg.offsetZ());
        Vec center = new Vec(cell.x() + 0.5 + cfg.offsetX(), cell.y(), cell.z() + 0.5 + cfg.offsetZ());
        if (cfg.yaw() % 45 != 0) {
            var inverse = cfg.rotationQuat().conjugate();
            UnaryOperator<Vec> local = p -> center.add(inverse.rotate(p.sub(center)));
            surfaces = surfaces.stream().map(q -> new SurfaceQuad(
                    local.apply(q.p0()), local.apply(q.p1()), local.apply(q.p2()), local.apply(q.p3()),
                    inverse.rotate(q.normal()), q.outDist())).toList();
        }
        var patches = StickerWindowPreviewClipper.clipToSurfaceQuads(
                footprint, cell, Face.UP, surfaces, 0, 1).framePolys();
        double centerY = topAt(patches, center);
        if (!Double.isFinite(centerY)) return cfg;
        double bottom = centerY;
        for (var patch : patches) {
            for (Vec vertex : patch.vertices()) {
                if (vertex.y() >= bottom) continue;
                double y = topAt(patches, vertex);
                // Ceiling flanges can project beyond the outer skin at a roof edge.
                if (y >= centerY - MAX_ADJUSTMENT) bottom = Math.min(bottom, y);
            }
        }
        double offset = bottom - cell.y();
        // The stepped collision plane can lie either above or below the authored slope.
        double delta = Math.abs(cfg.offsetY() - offset);
        if (delta <= EPSILON || delta > MAX_ADJUSTMENT || Math.abs(offset) > FreePlaceConfig.MAX_OFFSET) return cfg;
        return cfg.withOffset(cfg.offsetX(), (float) offset, cfg.offsetZ());
    }

    /** The 25G shell and the recessed AC deck can both face up at the same point. */
    private static double topAt(List<ClippedPoly3D> patches, Vec point) {
        double top = Double.NEGATIVE_INFINITY;
        for (var patch : patches) {
            Vec n = patch.normal();
            if (n.y() <= EPSILON || !contains(patch.vertices(), point)) continue;
            Vec origin = patch.vertices().get(0);
            top = Math.max(top, point.y() + n.dot(origin.sub(point)) / n.y());
        }
        return top;
    }

    private static boolean contains(List<Vec> polygon, Vec point) {
        Vec a = polygon.get(polygon.size() - 1);
        for (Vec b : polygon) {
            double crossY = (b.z() - a.z()) * (point.x() - a.x()) - (b.x() - a.x()) * (point.z() - a.z());
            if (crossY < -EPSILON) return false;
            a = b;
        }
        return true;
    }
}
