package willow.train.hexie.itrains;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;

/** Runs directly on the core classpath without a Minecraft client. */
public final class ITrainsRackLayoutTest {
    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private static void walls() {
        Cell wall = new Cell(3, 2, -4);
        Vec center = new Vec(3.5, 2.5, -3.5);
        var full = List.of(new AABB(0, 0, 0, 1, 1, 1));
        for (var face : List.of(Face.WEST, Face.NORTH, Face.EAST, Face.SOUTH)) {
            var n = new Vec(face.dx(), 0, face.dz());
            var hit = center.add(n.scale(.5));
            var inside = center.sub(n.scale(2));
            var p = ITrainsRackLayout.place(wall, face, hit, full, inside, true, false).orElseThrow();
            check(p.surfaceFace() == face.opposite(), "inner face " + face);
            check(ITrainsRackLayout.front(p.config()) == face.opposite(), "orientation " + face);
            check(p.placeCell().equals(new Cell(3 - face.dx(), 2, -4 - face.dz())), "owner " + face);
            check(ITrainsRackLayout.hasWall(p.placeCell(), wall::equals), "wall " + face);
            check(p.config().seatLocalPositions().isEmpty(), "rack changed capacity");
            var direct = ITrainsRackLayout.place(wall, face.opposite(), center.sub(n.scale(.5)),
                    full, inside, true, false).orElseThrow();
            check(direct.config().equals(p.config()), "same inner and outer placement " + face);
        }
        check(ITrainsRackLayout.place(wall, Face.UP, center, full, center, true, false).isEmpty(), "floor");
        check(!ITrainsRackLayout.hasWall(new Cell(3, 3, -4), wall::equals), "floor support");
    }

    private static void recessedWall() {
        // The thin north panel occupies z = 0..1/8. Its rack occupies an adjacent air cell
        // even though the centre of the rack lies in the panel's own grid cell.
        var p = ITrainsRackLayout.place(new Cell(0, 2, 0), Face.NORTH,
                new Vec(.38, 2.74, 0), List.of(new AABB(0, 0, 0, 1, 1, .125)),
                new Vec(5, 2, 2.5), true, true).orElseThrow();
        var cfg = p.config();
        check(cfg.offsetX() == -.125f && cfg.offsetY() == .25f && cfg.offsetZ() == -.875f, "Ctrl snap");
        var original = new Vec(.375, 2.75, .625);
        check(ITrainsRackLayout.copyAnchor(original, cfg).equals(p.placeCell()), "thin panel owner");
        var mirror = cfg.transform(FreePlaceConfig.MirrorMode.LEFT_RIGHT, 0);
        check(ITrainsRackLayout.copyAnchor(new Vec(1.375, 2.75, 4.375), mirror)
                .equals(new Cell(1, 2, 3)), "mirrored row owner");
        check(ITrainsRackLayout.front(mirror) == Face.NORTH, "mirror facing");
    }

    private static void drag() {
        var cell = new Cell(4, 3, 1);
        var model = FreePlaceModel.LUGGAGE_RACK;
        var record = new FreePlaceCellData(model.id(), 180, 10, -7, 0, 0, 0).withCargo("YQ==", "Yg==");
        var rack = new BlockStateData(model.blockId()).withPayload(record);
        var scene = List.of(TypedCellSnapshot.fromBlockState(cell, rack));
        for (var op : List.of(ITrainsDragOp.MoveFreePlace.forStatic(new Cell(0,0,0), cell, 1, .5f, -.25f),
                ITrainsDragOp.MoveFreePlace.forRunning(new UUID(1, 2), cell, 1, .5f, -.25f))) {
            var patch = ITrainsService.planDrag(op, scene, null).orElseThrow();
            check(record.withOffset(1, .5f, -.25f).equals(patch.updatedPayload().orElseThrow()), "drag lost items");
        }
        var pose = FreePlaceConfig.fromCellData(model.blockId(), record);
        check(!pose.toCellData().hasCargo(), "copied pose retained cargo");
        check(ITrains3DStageState.inferFreePlacePlaneNormal(cell, pose, Map.of()) == Face.SOUTH, "drag plane");
    }

    private static void selectLuggage() {
        var model = FreePlaceModel.LUGGAGE_RACK;
        var cell = new Cell(0, 0, 0);
        var data = new FreePlaceCellData(model.id(), 0, 0, 0, 0, 0, 0).withCargo("YQ==", "");
        var item = new ITrains3DStageState.StageCell(cell, model.blockId(), Map.of(), cell, data,
                false, List.of(), List.of(), null, null);
        var stage = new ITrains3DStageState();
        stage.setScene(new ITrains3DStageState.StageScene(null, .5, .5, .5, true, List.of(item), List.of()), 0, 0);
        // Above the shelf itself, only the occupied left slot can select the rack.
        var ray = new Vec(0, 0, 1);
        check(stage.updateHover(new Vec(.25, .2, -2), ray).isDragTarget(), "visible item picks owner");
        check(!stage.updateHover(new Vec(-.25, .2, -2), ray).isDragTarget(), "empty slot occluded view");
        check(stage.dragTargets().size() == 1, "items are not independent parts");
    }

    public static void main(String[] args) {
        walls();
        recessedWall();
        drag();
        selectLuggage();
        ITrainsCutawayChecks.main(args);
    }
}
