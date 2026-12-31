package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PartCatalog.Extension;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData.*;
import willow.train.hexie.itrains.ITrains3DStageState.*;
import willow.train.hexie.itrains.ITrainsCutaway.Layers;
import willow.train.hexie.itrains.ITrainsCutaway.Part;

/** Side-on, end-on and overhead visibility in the same raw coordinates used for placement. */
public final class ITrainsCutawayChecks {
    private static Cell at(boolean alongX, int side, int y) {
        return alongX ? new Cell(0, y, side) : new Cell(side, y, 0);
    }

    private static AABB shape(boolean alongX, double lo, double hi) {
        return alongX ? new AABB(0,0,lo,1,1,hi) : new AABB(lo,0,0,hi,1,1);
    }

    private static StageCell panel(Cell pos, AABB box, Extension extension) {
        return new StageCell(pos, BlockId.hexie("panel"), Map.of(), pos, null, true,
                List.of(box), List.of(), null, null, extension);
    }

    private static void exercise(boolean alongX, boolean reversed, double thickness) {
        var cells = new ArrayList<StageCell>();
        var stickers = new ArrayList<StageSticker>();
        for (int side : new int[]{-1,1}) {
            Cell wall = at(alongX, side*2, 0);
            var shape = side < 0 ? shape(alongX, 0, thickness) : shape(alongX, 1-thickness, 1);
            cells.add(panel(wall, shape, Extension.SIDE));
            Face face = alongX ? (side < 0 ? Face.NORTH : Face.SOUTH) : (side < 0 ? Face.WEST : Face.EAST);
            stickers.add(new StageSticker(new StickerEntry(UUID.randomUUID(), wall, face, StickerMode.WINDOW,
                    WindowParams.DEFAULT.withOffset(0,0), DecalParams.DEFAULT, 1), false));
            Cell rack = at(alongX, side, 1);
            var item = FreePlaceModel.LUGGAGE_RACK;
            var data = FreePlaceConfig.DEFAULT.withModel(item.id()).toCellData().withCargo("YQ==","Yg==");
            cells.add(new StageCell(rack, item.blockId(), Map.of(), rack, data, false, List.of(), List.of(), null, null));
        }
        cells.add(panel(at(alongX, 0, 3), shape(alongX, -2, 3), Extension.ROOF));
        var stage = new ITrains3DStageState();
        stage.setScene(new StageScene(null, .5, .5, .5, alongX, reversed, cells, stickers), 0, 0);
        stage.setCutaway(true, Layers.ALL);
        var cut = stage.cutaway();
        int t = 1;
        for (int orientation : new int[]{1, -1}) {
            int near = reversed ? -orientation : orientation;
            double yaw = (alongX ? 0 : -90) + (orientation == 1 ? 0 : 180);
            stage.startCamera(t++, yaw, 0, 1, null);
            stage.buildFrame(t++, 400, 240);
            long revision = stage.dynamicRevision();
            assert !cut.enabled(cut.part(at(alongX, near, 1))) : "near rack";
            assert cut.enabled(cut.part(at(alongX, -near, 1))) : "far rack";
            assert !stage.visible(stickers.get(near == 1 ? 1 : 0).entry());
            var ray = stage.screenToRay(200,120,400,240);
            var hit = stage.surfaceHit(ray);
            assert hit != null && hit.cell().localCell().equals(at(alongX,-near*2,0)) : "wall still blocks pointer";
            var pick = stage.updateHover(ray.origin(), ray.dir());
            assert pick.isDragTarget() && stage.dragTargets().get(pick.dragTargetIndex()).cell().equals(hit.cell().localCell())
                    : "window on back of panel must be pickable from inside";
            var clipped = cut.clipRoof(new AABB(-2,1,-2,2,2,2));
            assert clipped != null;
            assert (alongX ? clipped.minZ() : clipped.minX()) == (orientation == 1 ? -2 : 0);
            assert (alongX ? clipped.maxZ() : clipped.maxX()) == (orientation == 1 ? 0 : 2);
            stage.startCamera(t++, yaw+91, 0, 1, null);
            stage.buildFrame(t++,400,240);
            assert !cut.enabled(cut.part(at(alongX, near, 1))) : "end-on jitter";
            stage.startCamera(t++, yaw, 90, 1, null);
            stage.buildFrame(t++,400,240);
            assert cut.enabled(Part.SIDE_NEG) && cut.enabled(Part.SIDE_POS);
            assert cut.clipRoof(clipped) == null && !cut.enabled(Part.ROOF_POS) && !cut.enabled(Part.ROOF_NEG);
            assert revision == stage.dynamicRevision() : "orbit must not rebake dynamic models";
        }
        stage.setCutaway(false,new Layers(true,false,false,false,false,false,false));
        assert !stage.visible(stickers.get(0).entry()) && !cut.enabled(Part.RACK_POS);
        assert cut.enabled(Part.BASE) && !cut.enabled(Part.INTERIOR) && !cut.enabled(Part.SEATS);
        stage.setCutaway(false,Layers.ALL);
        assert stage.visible(stickers.get(0).entry()) && cut.enabled(Part.RACK_NEG);
        stage.toggleShellCutaway(t++);
        stage.buildFrame(t,400,240);
        assert !stage.visible(stickers.get(1).entry()) && stage.visible(Part.RACK_POS);
    }

    public static void main(String[] args) {
        if (!ITrainsCutawayChecks.class.desiredAssertionStatus()) throw new AssertionError("enable assertions");
        for (boolean alongX : List.of(false,true)) for (boolean reverse : List.of(false,true)) {
            exercise(alongX,reverse,1.0/16);
            exercise(alongX,reverse,.25);
            exercise(alongX,reverse,1);
        }
    }
}
