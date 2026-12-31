package willow.train.hexie.itrains;

import java.util.HashMap;
import java.util.Map;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.carbody.PartCatalog.Extension;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;

/** Classification is in the source carriage. Only the viewing direction changes when orbiting. */
public final class ITrainsCutaway {
    public enum Part {
        BASE, INTERIOR, SEATS, RACK_NEG, RACK_POS, END, SIDE_NEG, SIDE_POS, ROOF_NEG, ROOF_POS, ROOF_CENTER;
        public boolean exterior() { return this == END || wall() || roof(); }
        public boolean wall() { return this == SIDE_NEG || this == SIDE_POS; }
        public boolean roof() { return this == ROOF_NEG || this == ROOF_POS || this == ROOF_CENTER; }
        public boolean rack() { return this == RACK_NEG || this == RACK_POS; }
        public int side() {
            return switch (this) {
                case SIDE_NEG, RACK_NEG, ROOF_NEG -> -1;
                case SIDE_POS, RACK_POS, ROOF_POS -> 1;
                default -> 0;
            };
        }
    }

    public record Layers(boolean farRoof, boolean windows, boolean seats, boolean racks,
                         boolean cargo, boolean images, boolean interior) {
        public static final Layers ALL = new Layers(true, true, true, true, true, true, true);
    }

    private StageScene scene;
    private final Map<Cell, Part> parts = new HashMap<>();
    private Layers layers = Layers.ALL;
    private boolean near, top;
    private int side = 1;

    void load(StageScene next, Map<Cell, StageCell> lookup) {
        scene = next;
        parts.clear();
        if (next == null) return;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (var c : scene.cells()) {
            minY = Math.min(minY, c.localCell().y());
            maxY = Math.max(maxY, c.localCell().y());
        }
        int floor = scene.cells().isEmpty() ? 0 : minY + ITrains3DStageState.estimateFloorY(
                scene.cells(), c -> c.extension() == Extension.FLOOR);
        for (var c : scene.cells()) {
            var root = lookup.getOrDefault(c.rootCell(), c);
            parts.put(c.localCell(), classify(root, floor, maxY));
        }
    }

    private Part classify(StageCell root, int floor, int maxY) {
        Cell cell = root.localCell();
        String path = root.blockId().path();
        if (root.payload() instanceof FreePlaceCellData data) {
            return furniture(cell, FreePlaceConfig.fromCellData(root.blockId(), data));
        }
        boolean roof = root.extension() == Extension.ROOF || path.contains("roof") || path.contains("carport")
                || path.contains("ceiling") || path.contains("air_condition") || path.contains("pantograph")
                || path.contains("insulator") || path.contains("ventiduct");
        if (roof) return roofPart(sideAt(cell));
        if (root.isBogey() || root.extension() == Extension.FLOOR || root.extension() == Extension.SKIRT
                || path.contains("floor") || path.contains("underframe") || path.contains("chassis")
                || path.contains("skirt") || path.contains("coupler")) return Part.BASE;
        if (path.contains("seat") || path.contains("chair") || path.contains("bench")) return Part.SEATS;
        if (!root.shell()) return cell.y() <= floor ? Part.BASE : Part.INTERIOR;
        if (path.contains("end_face") || path.contains("endface")) return Part.END;
        double side = sideAt(cell);
        if (root.extension() != Extension.SIDE && Math.abs(side) < .4) {
            return cell.y() == maxY && maxY > floor + 1 ? Part.ROOF_CENTER : Part.END;
        }
        return side < 0 ? Part.SIDE_NEG : Part.SIDE_POS;
    }

    private static Part roofPart(double side) {
        return Math.abs(side) < .01 ? Part.ROOF_CENTER : side < 0 ? Part.ROOF_NEG : Part.ROOF_POS;
    }

    private double sideAt(Cell cell) {
        return scene.alongX() ? cell.z() + .5 - scene.centerZ() : cell.x() + .5 - scene.centerX();
    }

    public Part furniture(Cell cell, FreePlaceConfig config) {
        if (config.model().seat()) return Part.SEATS;
        double pos = sideAt(cell) + (scene.alongX() ? config.offsetZ() : config.offsetX());
        if (ITrainsRackLayout.isRack(config)) {
            var front = ITrainsRackLayout.front(config);
            int normal = scene.alongX() ? front.dz() : front.dx();
            if (Math.abs(pos) < .1) pos = -normal;
            return pos < 0 ? Part.RACK_NEG : Part.RACK_POS;
        }
        var model = config.model();
        return model == FreePlaceModel.AC_KLD29 || model == FreePlaceModel.AC_KLD40
                || model.id().contains("roof_vent") ? roofPart(pos) : Part.INTERIOR;
    }

    public Part part(Cell cell) { return parts.getOrDefault(cell, Part.BASE); }

    public Part sticker(StickerEntry entry) {
        Part host = parts.get(entry.anchorCell());
        if (host != null) return host;
        for (Cell cell : entry.footprint()) {
            host = parts.get(cell);
            if (host != null) return host;
        }
        if (entry.facing().dy() != 0) return entry.facing().dy() > 0 ? roofPart(sideAt(entry.anchorCell())) : Part.BASE;
        return sideAt(entry.anchorCell()) < 0 ? Part.SIDE_NEG : Part.SIDE_POS;
    }

    public boolean near() { return near; }
    public Layers layers() { return layers; }
    void set(boolean enabled, Layers options) {
        near = enabled;
        layers = options;
    }

    /** The orthographic camera looks down -Z. Use the unrotated eye vector, including train reversal. */
    void orbit(double yaw, double pitch) {
        if (scene == null) return;
        double r = Math.toRadians(yaw);
        double facing = scene.alongX() ? Math.cos(r) : -Math.sin(r);
        if (scene.reversed()) facing = -facing;
        // Keep the previous wall across a five-degree end-on dead band and through vertical orbit.
        top = pitch > (top ? 73 : 78);
        if (!top && Math.abs(facing) > .085) side = facing < 0 ? -1 : 1;
    }

    public boolean enabled(Part part) {
        if (part == Part.SEATS) return layers.seats();
        if (part == Part.INTERIOR) return layers.interior();
        if (part.rack() && !layers.racks()) return false;
        if (!near) return true;
        if (part.roof()) return !top && layers.farRoof() && part.side() == -side;
        if (part.wall() || part.rack()) return top || part.side() != side;
        return true;
    }

    public boolean showSticker(StickerEntry entry) {
        return entry.mode() == StickerMode.WINDOW ? layers.windows() : layers.images();
    }

    /** Native roof quads are cut at the same center plane. Clip even one-block, full-width hit shapes. */
    AABB clipRoof(AABB box) {
        if (!near) return box;
        if (top || !layers.farRoof()) return null;
        boolean keepNegative = scene.reversed() ? side < 0 : side > 0;
        double lo = scene.alongX() ? box.minZ() : box.minX();
        double hi = scene.alongX() ? box.maxZ() : box.maxX();
        if (keepNegative) hi = Math.min(hi, 0);
        else lo = Math.max(lo, 0);
        if (lo >= hi) return null;
        return scene.alongX() ? new AABB(box.minX(), box.minY(), lo, box.maxX(), box.maxY(), hi)
                : new AABB(lo, box.minY(), box.minZ(), hi, box.maxY(), box.maxZ());
    }
}
