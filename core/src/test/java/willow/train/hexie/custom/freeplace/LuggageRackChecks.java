package willow.train.hexie.custom.freeplace;

import java.util.List;
import willow.train.hexie.base.space.payload.RackProfile;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.carrier.RackCargoChecks;
import willow.train.hexie.consist.CarriagePickVolumes;
import willow.train.hexie.consist.sync.BodyCells;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.SyncClientCache.PatchImpact;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.itrains.ITrainsRackLayoutTest;

public final class LuggageRackChecks {
    private static final Cell ORIGIN = new Cell(0, 0, 0);
    private static final Cell CELL = new Cell(-3, 6, 5);
    private static final UUID CAR = new UUID(1, 2);

    public static void main(String[] args) throws Exception {
        if (!LuggageRackChecks.class.desiredAssertionStatus()) throw new AssertionError("Enable assertions");
        LuggageRackPlacementChecks.main(args);
        LuggageRackMeshChecks.run();
        willow.train.hexie.animation.emitter.RackCargoEmitterChecks.run();
        ITrainsRackLayoutTest.main(args);
        willow.train.hexie.itrains.ITrainsCabinLayoutTest.main(args);
        willow.train.hexie.base.space.payload.LayoutMemberChecks.main(args);
        RackCargoChecks.main(args);
        for (int angle = 0; angle < 360; angle += 15) {
            for (var profile : List.of(RackProfile.STANDARD, RackProfile.DUPLEX, RackProfile.FLAT,
                    new RackProfile(.2f,18,0), new RackProfile(.8f,18,.8f))) {
                picking(new FreePlaceConfig(FreePlaceModel.ID_LUGGAGE_RACK, angle, -17, 8, 1.6f, -.82f, .25f, profile));
            }
        }
        liveSlots();
    }

    private static void picking(FreePlaceConfig pose) {
        var matrix = CustomSceneEmitter.computeFreePlacePose(ORIGIN, pose);
        for (boolean left : List.of(false, true)) {
            double x = LuggageRack.centerX(left);
            var one = LuggageRack.replace(pose.toCellData(), left, "YWJj");
            assert LuggageRack.contents(one, left).equals("YWJj");
            assert LuggageRack.contents(one, !left).isEmpty();
            var profile = pose.rackProfile();
            var slot = LuggageRack.slot(profile);
            var box = slot.box(left);
            assert box.minZ() > 1 - profile.depth() && box.maxZ() < 1 : slot;
            assert slot.size() > .1 && slot.size() <= LuggageRack.SIZE;
            for (int i = -10; i <= 10; i++) {
                double t = i * slot.size() / 20;
                double z = slot.z() - t * Math.cos(slot.tilt());
                assert slot.y() + t * Math.sin(slot.tilt()) >= .5 + profile.rise(1 - z);
            }
            for (Vec surface : List.of(box.min().add(box.max()).scale(.5),
                    new Vec(x, .5 + profile.rise(profile.depth()), 1 - profile.depth()), new Vec(x, .49, .99))) {
                var local = matrix.transformPoint(surface);
                assert LuggageRack.leftAt(pose, local) == left : surface;
                assert LuggageRack.canHit(pose, one, local);
            }
            assert !LuggageRack.canHit(pose, one, new Vec(Double.NaN, 0, 0));
            assert !LuggageRack.canHit(pose, one, new Vec(155, 0, 0));
            var state = new BlockStateData(pose.model().blockId()).withPayload(one);
            var boxes = CarriagePickVolumes.forOwner(Map.of(CELL, state), CELL, state);
            assert boxes.size() == 2 : boxes;
            assert boxes.stream().allMatch(v -> v.ownerCell().equals(CELL));
            var item = boxes.get(1).localBox();
            Vec center = item.min().add(item.max()).scale(.5).subtract(new Vec(CELL.x(), CELL.y(), CELL.z()));
            assert LuggageRack.leftAt(pose, center) == left;
            assert LuggageRack.replace(one, left, "").equals(pose.toCellData());
        }
    }

    private static void liveSlots() {
        var model = FreePlaceModel.LUGGAGE_RACK;
        var pose = FreePlaceConfig.DEFAULT.withModel(model.id()).toCellData();
        var empty = new BlockStateData(model.blockId()).withPayload(pose);
        var full = empty.withPayload(pose.withCargo("YWJj", "ZGVm"));
        var cache = new SyncClientCache<>();
        cache.receive(new SyncMessage.Interest(CAR, 1, true));
        assert cache.receive(new SyncMessage.Body(CAR, 1, 1, BodyCells.encode(Map.of(CELL, empty))));
        var first = cache.body(CAR).orElseThrow();
        long revision = 1;
        for (var current : List.of(full, empty)) {
            var patch = new SyncMessage.CellPatch(CAR, 1, revision, revision + 1,
                    List.of(new SyncMessage.CellChange(CELL, Optional.of(current))));
            var impact = CarriageDynamicVisualEmitter.patchImpact(cache.body(CAR).orElseThrow(), patch);
            assert impact == PatchImpact.ANIMATION;
            assert cache.receive(patch, impact).isEmpty();
            var updated = cache.body(CAR).orElseThrow();
            assert updated.layout() == first.layout();
            assert updated.collisionRevision() == first.collisionRevision();
            assert updated.cells().get(CELL).equals(current);
            revision++;
        }
        var moved = full.withPayload(pose.withOffset(.125f, 0, 0));
        var patch = new SyncMessage.CellPatch(CAR, 1, revision, revision + 1,
                List.of(new SyncMessage.CellChange(CELL, Optional.of(moved))));
        assert CarriageDynamicVisualEmitter.patchImpact(cache.body(CAR).orElseThrow(), patch) == PatchImpact.STRUCTURE;
    }
}
