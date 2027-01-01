package willow.train.hexie.animation.emitter;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.CarriageEmitContext;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.custom.freeplace.LuggageRackDisplay;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

public final class RackCargoEmitterChecks {
    private static final UUID CAR = new UUID(7, 21);
    private static final Cell CELL = new Cell(-4, 3, 17);
    private static final FreePlaceConfig CFG = FreePlaceConfig.DEFAULT.withModel(FreePlaceModel.ID_LUGGAGE_RACK)
            .withOffset(.25f, -.125f, .125f).withRotation(90, 4, 6).withRackProfile(RackProfile.DUPLEX);
    private static final BlockStateData EMPTY = new BlockStateData(CFG.model().blockId()).withPayload(CFG.toCellData());
    private static final Map<Cell, BlockStateData> LAYOUT = Map.of(CELL, EMPTY);

    private static LuggageRackDisplay item(String id, boolean flat) {
        var face = new ProceduralMeshSpec.Tri(0, -.5,-.5,0, 0,0,1, 0,0,
                .5,-.5,0, 0,0,1, 1,0, .5,.5,0, 0,0,1, 1,1, "atlas:blocks:cutout", -1, false);
        return LuggageRackDisplay.of(ProceduralMeshSpec.temporary(id, 1, List.of(face)), flat);
    }

    private static final class Assets implements AssetAvailability {
        LuggageRackDisplay display = item("first", false);
        int lookups;
        long generation;
        @Override public LuggageRackDisplay rackItem(String cargo) {
            lookups++;
            return "YWJj".equals(cargo) ? display : null;
        }
        @Override public long itemModelGeneration() { return generation; }
        @Override public boolean hasTexture(String hash) { return false; }
        @Override public WorkbenchMeshData meshForHash(String hash) { return null; }
        @Override public long assetGeneration() { return 1; }
        @Override public DynamicTextureSpec textureSpec(String id, String hash) { return null; }
    }

    private static RenderSubmission moving(CarriageDynamicVisualEmitter emitter, BlockStateData state, Assets assets) {
        var out = RenderSubmission.builder("train", 1, 1);
        var ctx = new CarriageEmitContext(CAR, CAR, 99, RenderPose.translated(200, 0, 0), Vec.ZERO,
                Map.of(CELL, state), List.of(), 0, null, Map.of(), null, 1, 1, Vec.ZERO, null, null, assets, null);
        emitter.emitCarriageDynamics(ctx, out, null, LAYOUT);
        return out.build();
    }

    private static RenderSubmission world(WorldVisualEmitter emitter, BlockStateData state) {
        return emitter.emitStaticChunk(0, 1, List.of(new WorldVisualEmitter.WorldCell(CELL, state)),
                List.of(), List.of(), Vec.ZERO);
    }

    public static void run() {
        var assets = new Assets();
        var world = new WorldVisualEmitter(null, null, assets, null, null);
        var train = new CarriageDynamicVisualEmitter();
        var mixed = EMPTY.withPayload(CFG.toCellData().withCargo("YWJj", "ZGVm"));
        var both = EMPTY.withPayload(CFG.toCellData().withCargo("YWJj", "YWJj"));
        var rigid = train.resolveCarriageRigidParts(CAR, 99, LAYOUT, List.of(), assets, RenderSubmission.builder(1, 1));
        assert rigid.parts().size() == 1;
        assert moving(train, EMPTY, assets).groups().isEmpty();
        var cargo = moving(train, mixed, assets).groups().get(0);
        assert cargo.kind() == ActionGroupFrame.GroupKind.ATTACHMENT && cargo.parentGroupId() == 99;
        assert cargo.parts().size() == 1 && cargo.currentPose().equals(RenderPose.IDENTITY);
        var firstWorld = world(world, mixed);
        assert firstWorld.groups().size() == 2;
        var group = firstWorld.groups().stream().filter(g -> g.parts().get(0).geometryId().equals("first")).findFirst().orElseThrow();
        assert group.isRoot() && group.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD;
        assert group.currentPose().equals(CustomSceneEmitter.computeFreePlacePose(CELL, CFG));
        assert group.currentPose().compose(group.parts().get(0).localPose()).equals(cargo.parts().get(0).localPose());
        var full = moving(train, both, assets);
        assert full.groups().get(0).parts().size() == 2;
        assert full.proceduralMeshes().stream().filter(m -> m.geometryId().equals("first")).count() == 1;
        assert train.resolveCarriageRigidParts(CAR, 99, LAYOUT, List.of(), assets, RenderSubmission.builder(1, 1)) == rigid;
        assets.display = item("reload", true);
        assets.generation++;
        var refreshed = moving(train, mixed, assets).groups().get(0);
        assert refreshed.groupId() == cargo.groupId() && refreshed.structureRevision() != cargo.structureRevision();
        assert refreshed.parts().get(0).geometryId().equals("reload");
        assert world(world, mixed).groups().stream().anyMatch(g -> g.parts().get(0).geometryId().equals("reload"));
        var slot = LuggageRack.slot(CFG.rackProfile());
        var pose = assets.display.fit().pose(slot, true);
        var foot = pose.transformPoint(new Vec(0, -.5, 0));
        var top = pose.transformPoint(new Vec(0, .5, 0));
        assert Math.abs((top.y() - foot.y()) / slot.size() - Math.cos(Math.toRadians(55) + slot.tilt())) < 1e-8;
        assert Math.abs((foot.y() - slot.y()) * Math.cos(slot.tilt())
                + (foot.z() - slot.z()) * Math.sin(slot.tilt())) < 1e-8;
        assert moving(train, EMPTY, assets).removedGroupIds().contains(cargo.groupId());
        var emptyWorld = world(world, EMPTY);
        assert emptyWorld.groups().size() == 1 && emptyWorld.removedGroupIds().contains(group.groupId());
        sharedGeometry(both);
        System.out.println("Rack cargo world and carriage checks passed");
    }

    private static void sharedGeometry(BlockStateData both) {
        var assets = new Assets();
        var cells = new java.util.LinkedHashMap<Cell, BlockStateData>();
        for (int i = 0; i < 40; i++) cells.put(new Cell(i % 2, 2, i / 2), both);
        var snapshot = Map.copyOf(cells);
        var cars = new RackCargoEmitter[16];
        var frame = RenderSubmission.builder("full", 1, 1);
        for (int i = 0; i < cars.length; i++) {
            cars[i] = new RackCargoEmitter(List.copyOf(snapshot.keySet()));
            assert cars[i].carriage(snapshot, assets, frame).size() == 80;
        }
        assert frame.proceduralMeshes().size() == 1 && assets.lookups == 1280;
        var previous = cars[0].carriage(snapshot, assets, frame);
        for (int tick = 2; tick <= 201; tick++) {
            frame.reset(tick, 1);
            for (var car : cars) assert car.carriage(snapshot, assets, frame).size() == 80;
            assert frame.proceduralMeshes().size() == 1;
        }
        assert previous == cars[0].carriage(snapshot, assets, frame) && assets.lookups == 1280;
        assets.generation++;
        assets.display = item("new-atlas", false);
        frame.reset(202, 1);
        var next = cars[0].carriage(snapshot, assets, frame);
        assert previous != next && next.get(0).geometryId().equals("new-atlas");
        assert frame.proceduralMeshes().size() == 1 && assets.lookups == 1360;
        System.out.println("1,280 cargo instances shared one mesh for 200 motion updates");
    }
}
