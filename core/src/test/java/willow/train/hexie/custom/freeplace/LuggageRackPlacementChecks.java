package willow.train.hexie.custom.freeplace;

import java.util.List;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController.PlacementPreview;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlacePlaceMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.HandSlot;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;

/** Static placement from the clicked surface through the ghost pose and placement packet. */
public final class LuggageRackPlacementChecks {
    private static final FreePlaceModel RACK = FreePlaceModel.LUGGAGE_RACK;
    private static final FreePlacePlacementController PLACER = new FreePlacePlacementController();
    private static final List<AABB> WALL = List.of(new AABB(0, 0, 0, 1, 1, 1));

    public static void main(String[] args) {
        check(FreePlaceModel.findByBlockId(RACK.blockId()).orElseThrow() == RACK, "block model");
        check(FreePlaceModel.findByItemId(RACK.itemId()).orElseThrow() == RACK, "item model");
        check(!RACK.seat(), "rack is not a seat");
        for (Face face : List.of(Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST)) {
            verifyWall(face);
            verifyModel(face);
        }
        System.out.println("Luggage rack placement checks passed");
    }

    private static void verifyModel(Face face) {
        Cell wall = new Cell(-6, 11, 98);
        Vec n = StickerPlaneMath.outward(face);
        Vec c = StickerPlaneMath.faceCenter(wall, face);
        Vec along = new Vec(n.z(), 0, -n.x());
        Vec bottom = c.add(new Vec(0, -.5, 0)).sub(n.scale(.25));
        Vec top = c.add(new Vec(0, .5, 0));
        var skin = new SurfaceQuad(bottom.sub(along.scale(.5)), bottom.add(along.scale(.5)),
                top.add(along.scale(.5)), top.sub(along.scale(.5)), n, -.125);
        var faces = List.of(skin);
        Vec hit = c.add(new Vec(0, .23, 0)).add(along.scale(.13)).sub(n.scale(.0675));
        var direct = RackMount.place(wall, face, hit, false, faces, true).orElseThrow();
        near(PLACER.buildGhostPreviewFrame(1, 1, direct).currentPose().transformPoint(new Vec(.5, .5, 1)),
                hit, "direct ray contact " + face);
        Vec grid = c.add(new Vec(0, .25, 0)).add(along.scale(.125)).sub(n.scale(.0625));
        var snap = RackMount.place(wall, face, hit, true, faces, false).orElseThrow();
        near(PLACER.buildGhostPreviewFrame(1, 1, snap).currentPose().transformPoint(new Vec(.5, .5, 1)),
                grid, "reproject Ctrl height on sloping skin " + face);
        var shifted = RackMount.belowRoof(snap, p -> true, p -> true).orElseThrow();
        check(shifted.gridV() == snap.gridV() && shifted.gridU() == snap.gridU(), "grid follows eave");
        near(PLACER.buildGhostPreviewFrame(1, 1, shifted).currentPose().transformPoint(new Vec(.5, .5, 1)),
                grid, "storage below eave moved the mount " + face);
        check(RackMount.belowRoof(snap, p -> false, p -> true).isEmpty(), "occupied anchor");
        var copied = direct.config().withOffset(0, .25f, 0).withRackProfile(RackProfile.DUPLEX);
        var refit = RackMount.fit(direct.placeCell(), face, copied, faces);
        near(new Vec(refit.offsetX(), refit.offsetY(), refit.offsetZ()),
                new Vec(0, .25, 0).sub(n.scale(.0625)), "adjoining section " + face);
        check(refit.rackProfile().equals(RackProfile.DUPLEX), "lost profile");
        check(RackMount.contact(wall, face, c.add(along), faces) == null, "no surface in gap");
    }

    private static void verifyWall(Face face) {
        var wall = new Cell(-6, 11, 98);
        Vec normal = new Vec(face.dx(), 0, face.dz());
        Vec mount = new Vec(-5.5, 11.5, 98.5).add(normal.scale(.5));
        Vec hit = mount.add(new Vec(0, .235, 0));
        var preview = PLACER.solvePreview(RACK.id(), wall, face, hit, WALL, Face.WEST, false).orElseThrow();
        near(PLACER.buildGhostPreviewFrame(1, 1, preview).currentPose().transformPoint(new Vec(.5, .5, 1)),
                mount, "mounting rail flush against " + face);
        var grid = PLACER.solvePreviewWithRay(RACK.id(), hit.add(normal.scale(3)), normal.scale(-1), 4.5,
                wall, face, hit, WALL, WALL, false, cell -> true, Face.WEST, true).orElseThrow();
        check(grid.config().offsetY() == .25f, "Ctrl grid");
        check(PLACER.snapToAdjacentRack(grid, cell -> {
            throw new AssertionError("Ctrl must bypass auto-alignment");
        }) == grid.config(), "grid pose");

        var pose = preview.config();
        var state = new BlockStateData(RACK.blockId()).withPayload(pose.toCellData());
        var collision = CarriageCollisionShapeCatalog.resolveBaseHexieCollision(state, preview.placeCell(), true);
        check(collision.orElseThrow().size() == 1, "single physical rack");
        var bounds = pose.collisionBounds();
        var standard = RackProfile.STANDARD.bounds();
        check(Math.abs(bounds.minY() - standard.minY()) < 1e-6
                && Math.abs(bounds.maxY() - standard.maxY()) < 1e-6, "no ceiling or wall collision");

        for (int side : new int[]{-1, 1}) {
            var target = preview.placeCell();
            var source = new Cell(target.x() + face.dz() * side, target.y(), target.z() - face.dx() * side);
            var aligned = pose.withOffset(.125f, .125f, .125f).withRackProfile(RackProfile.DUPLEX);
            var snap = PLACER.snapToAdjacentRack(preview, cell -> cell.equals(source) ? aligned : null);
            check(snap.equals(aligned), "match adjacent rack on " + face);
            verifyJoin(source, target, aligned, side);
            verifyJoin(source, target, pose.withRackProfile(new RackProfile(.67f, 11, .4f))
                    .withRotation(pose.yaw() + 17, 9, -6)
                    .withOffset(.0625f, .25f, -.875f), side);
        }
    }

    private static void verifyJoin(Cell source, Cell target, FreePlaceConfig pose, int side) {
        var step = pose.rotationQuat().rotate(new Vec(side, 0, 0));
        var center = new Vec(source.x() + .5 + pose.offsetX(), source.y() + .5 + pose.offsetY(),
                source.z() + .5 + pose.offsetZ());
        var hit = center.add(step.scale(.25));
        check(PLACER.extendRack(source, pose, Face.DOWN, hit, cell -> false).isEmpty(), "occupied destination");
        PlacementPreview next = PLACER.extendRack(source, pose, Face.DOWN, hit, target::equals).orElseThrow();
        check(next.placeCell().equals(target), "wrong owner");
        check(next.config().rackProfile().equals(pose.rackProfile()), "extension lost shelf profile");
        check(pose.selectionBounds().equals(pose.transformedBounds(pose.rackProfile().bounds())), "profile selection");
        var frame = PLACER.buildGhostPreviewFrame(1, 1, next);
        check(frame.parts().get(0).geometryId().equals("block:" + RACK.blockId()), "ghost geometry");
        near(frame.currentPose().transformPoint(new Vec(.5, .5, .5)), center.add(step), "gap at joint");

        var packet = new FreePlacePlaceMsg(next.placeCell(), HandSlot.MAIN_HAND, next.config());
        byte[] bytes = CustomBinaryCodec.encodeFreePlacePlace(packet);
        check(CustomBinaryCodec.peekCell(bytes).equals(target), "placement header");
        var decoded = CustomBinaryCodec.decodeFreePlacePlace(bytes);
        check(packet.equals(decoded), "placement packet round trip");
        var normalized = FreePlaceBlockType.fixed(RACK).normalizeConfig(decoded.config());
        check(normalized.equals(next.config()) && !normalized.toCellData().hasCargo(), "placed pose with empty slots");
    }

    private static void near(Vec actual, Vec expected, String message) {
        check(actual.sub(expected).length() < 1e-6, message);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
