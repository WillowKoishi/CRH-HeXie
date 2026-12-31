package willow.train.hexie.builder.carrier;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;
import willow.train.hexie.consist.sync.BodyCells;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;

/** Standalone Java 17 test. The platform owns stack bytes, so core must treat them as opaque. */
public final class RackCargoChecks {
    private static final Cell CELL = new Cell(0, 0, 0);
    private static final BlockId ID = BlockId.hexie("free_place_luggage_rack");
    private static final FreePlaceCellData POSE = new FreePlaceCellData(ID.toString(), 90, 10, -15, .5f, .25f, -.5f);
    private static final FreePlaceCellData LOADED = POSE.withCargo("YWJj", "ZGVm");
    private static final BlockStateData RACK = new BlockStateData(ID).withPayload(LOADED);

    public static void main(String[] args) throws Exception {
        if (!RackCargoChecks.class.desiredAssertionStatus()) throw new AssertionError("Enable assertions");
        codecs();
        try (var store = new ContentAssetStore(null)) {
            transfer(store);
        }
    }

    private static void codecs() throws Exception {
        // Encode the original 0x09 payload independently of the new writer.
        byte[] id = POSE.modelId().getBytes(StandardCharsets.UTF_8);
        byte[] old = ByteBuffer.allocate(1 + 4 + id.length + 24).put((byte) 9).putInt(id.length).put(id)
                .putFloat(90).putFloat(10).putFloat(-15).putFloat(.5f).putFloat(.25f).putFloat(-.5f).array();
        assert Arrays.equals(old, CellPayloadBinaryCodec.encode(POSE));
        assert POSE.equals(CellPayloadBinaryCodec.decode(old));
        assert LOADED.typeTag() == CellPayload.TAG_LOADED_RACK;
        assert POSE.equals(LOADED.withCargo("", ""));
        assert LOADED.equals(CustomBinaryCodec.decodeFreePlaceCell(CustomBinaryCodec.encodeFreePlaceCell(LOADED)));
        var cells = Map.of(CELL, RACK);
        assert cells.equals(BodyCells.decode(BodyCells.encode(cells)));
        for (int steps = 0; steps < 4; steps++) {
            assert LOADED.rotateCW(steps).leftCargo().equals(LOADED.leftCargo());
            assert LOADED.rotateCW(steps).rightCargo().equals(LOADED.rightCargo());
            for (var mirror : FreePlaceCellData.MirrorMode.values()) {
                var moved = LOADED.transform(mirror, steps);
                assert moved.leftCargo().equals(mirror == FreePlaceCellData.MirrorMode.NONE
                        ? LOADED.leftCargo() : LOADED.rightCargo());
                assert moved.equals(CellPayloadBinaryCodec.decode(CellPayloadBinaryCodec.encode(moved)));
            }
        }
        byte[] truncated = CellPayloadBinaryCodec.encode(LOADED);
        try {
            CellPayloadBinaryCodec.decode(Arrays.copyOf(truncated, truncated.length - 1));
            throw new AssertionError("Truncated loaded rack accepted");
        } catch (IOException expected) {}
        try {
            POSE.withCargo("A".repeat(FreePlaceCellData.MAX_CARGO_LENGTH + 1), "");
            throw new AssertionError("Oversized slot accepted");
        } catch (IllegalArgumentException expected) {}
    }

    private static void transfer(ContentAssetStore store) throws Exception {
        var registry = new ArchiveParticipant.Registry();
        registry.register(new CustomArchiveParticipant());
        var world = new CarriageBlockSpace(UUID.randomUUID());
        var bench = new CarriageAssemblyBench(CELL, Face.NORTH);
        assert bench.insertEmptyFloppy(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY)).success();
        world.setBlock(bench.captureOrigin(), RACK);
        var neighbour = new Cell(1, 0, 0);
        world.setBlock(CarriageAssemblyBench.toWorldCell(bench.captureOrigin(), neighbour, 0), RACK.withPayload(POSE));
        var packed = bench.extractPackAndClear(world, store, registry, "test", 42, "test");
        assert packed.success() : packed.message();
        assert world.getBlock(bench.captureOrigin()).isAir();
        var cargo = RackCargo.capture(packed.archive());
        assert cargo.loads().size() == 1;
        byte[] blueprint = store.get(packed.floppyRef().archiveHash()).orElseThrow();
        var blank = CrhArchiveCodec.decode(blueprint);
        assert Arrays.equals(blueprint, CrhArchiveCodec.encode(blank));
        assert RackCargo.capture(blank).loads().isEmpty();
        var car = blank.carriages().get(0);
        assert car.blocks().get(CELL).equals(RACK.withPayload(POSE));
        assert car.blocks().get(neighbour).equals(RACK.withPayload(POSE));
        assert car.participantSections().get(CustomArchiveParticipant.SECTION_ID).blocks().get(CELL)
                .equals(RACK.withPayload(POSE));

        var manager = new ConsistManager();
        var hit = new DeployAndPickupService.RailHit(new DirectedEdge(1, Direction.FORWARD), 0, new Point3(0, 0, 0));
        var deployed = DeployAndPickupService.deployOntoRail(packed.floppyRef(), hit, manager, store, registry,
                new BogeyRegistry(), null, "minecraft:overworld", cargo);
        assert deployed.success() : deployed.message();
        UUID carId = deployed.spawnedConsist().orderedCarriages().get(0);
        assert manager.blockSpace(carId).orElseThrow().getBlock(CELL).equals(RACK);
        var restored = new ConsistManager();
        ConsistStateCodec.decodeInto(ConsistStateCodec.encodeAll(manager), restored);
        assert restored.blockSpace(carId).orElseThrow().getBlock(CELL).equals(RACK);
        var pickup = DeployAndPickupService.pickUpCarriageWithFloppy(carId, restored, store, registry,
                "test", "test", 43, "test");
        assert pickup.success() : pickup.message();
        assert RackCargo.capture(pickup.archive()).equals(cargo);
        assert restored.blockSpace(carId).isEmpty();

        // A failed overwrite must leave the original rack and the pending transfer untouched.
        bench.setBenchFacing(Face.EAST);
        world.setBlock(bench.captureOrigin(), RACK);
        var blocked = bench.insertAndExpand(pickup.populatedMedia(), world, store, registry, null, true, true, cargo);
        assert !blocked.success();
        assert world.getBlock(bench.captureOrigin()).equals(RACK);
        world.removeBlock(bench.captureOrigin());
        var expanded = bench.insertAndExpand(pickup.populatedMedia(), world, store, registry, null, false, true, cargo);
        assert expanded.success() : expanded.message();
        assert world.getBlock(bench.captureOrigin()).equals(RACK.rotateCW(1));
    }
}
