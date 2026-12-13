package willow.train.hexie.compat.createmigrate;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;
import willow.train.hexie.mc.neoforge1211.consist.ConsistSavedData;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.dynamics.DynamicsSolverRegistry;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.graph.TrackNetwork;

class LegacyTrainMigrationTest {
    private static CompoundTag id(UUID id) {
        var tag = new CompoundTag();
        tag.putUUID("Id", id);
        return tag;
    }

    private static ListTag list(CompoundTag... entries) {
        var tags = new ListTag();
        tags.addAll(List.of(entries));
        return tags;
    }

    private static CompoundTag managed(UUID train, UUID... cars) {
        var tag = id(train);
        tag.putUUID("HeXieAssembly", UUID.randomUUID());
        tag.put("HeXieCarriages", list(Arrays.stream(cars).map(LegacyTrainMigrationTest::id).toArray(CompoundTag[]::new)));
        return tag;
    }

    private static CompoundTag trains(CompoundTag... entries) {
        var root = new CompoundTag();
        root.put("Trains", list(entries));
        var dim = new CompoundTag();
        dim.putString("Id", "minecraft:the_nether");
        root.put("DimensionPalette", list(dim));
        return root;
    }

    @Test void ownershipRequiresTheHistoricalAssemblyUuid() {
        var nativeTrain = id(UUID.randomUUID());
        var bogey = new CompoundTag();
        bogey.putString("Type", "hexie:hx_standard_bogey");
        var car = new CompoundTag();
        car.put("FirstBogey", bogey);
        car.put("HexieStructure", new CompoundTag());
        nativeTrain.put("Carriages", list(car));
        nativeTrain.put("HeXieCarriages", list(id(UUID.randomUUID())));
        nativeTrain.putString("HeXieAssembly", "invalid");
        nativeTrain.putUUID("HeXieMotionOwner", UUID.randomUUID());
        var source = trains(nativeTrain);
        var inbox = new LegacyTrainInbox();
        assertSame(source, inbox.separate(source));
        assertTrue(inbox.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> LegacySnapshotReader.readTrain(nativeTrain));
    }

    @Test void saveRetainsOnlyPendingGroupsAndDoesNotMutateNativeTrains(@TempDir Path world) throws IOException {
        UUID owner = UUID.randomUUID();
        var first = managed(owner, UUID.randomUUID());
        var second = managed(UUID.randomUUID(), UUID.randomUUID());
        second.putUUID("HeXieMotionOwner", owner);
        second.putInt("UnknownModField", 27);
        var normal = id(UUID.randomUUID());
        var done = managed(UUID.randomUUID(), UUID.randomUUID());
        var input = trains(first, normal, second, done);
        var original = input.copy();
        var inbox = new LegacyTrainInbox();
        var filtered = inbox.separate(input);
        assertEquals(list(normal), filtered.get("Trains"));
        assertEquals(3, inbox.pending());
        inbox.complete(done.getUUID("Id"));
        assertEquals(2, inbox.pending());
        inbox.backup(world, owner, inbox.groups().get(owner));
        inbox.backup(world, owner, inbox.groups().get(owner));
        var dir = world.resolve("hexie-backups/managed-trains");
        try (var backups = Files.list(dir)) {
            assertEquals(1, backups.count());
        }
        var backup = NbtIo.readCompressed(dir.resolve(owner + ".dat"), NbtAccounter.unlimitedHeap());
        assertEquals(list(first, second), backup.get("Trains"));
        assertEquals(input.get("DimensionPalette"), backup.get("DimensionPalette"));
        var saved = inbox.palette();
        saved.put("Trains", list(normal));
        inbox.appendTo(saved);
        assertEquals(list(normal, first, second), saved.get("Trains"));
        var retry = new LegacyTrainInbox();
        retry.separate(saved);
        assertEquals(List.of(first, second), retry.groups().get(owner));
        retry.complete(owner);
        assertTrue(retry.isEmpty());
        assertEquals(original, input);
    }

    @Test void unrelatedSnapshotHistoryIsNeverAPoolOfVehicles(@TempDir Path dir) throws IOException {
        var active = id(UUID.randomUUID());
        var discarded = id(UUID.randomUUID());
        active.put("Blocks", list());
        discarded.put("Blocks", list());
        var root = new CompoundTag();
        root.put("Carriages", list(active, discarded));
        Path file = dir.resolve("hexie_carriage_snapshots.dat");
        NbtIo.writeCompressed(root, file);
        var requested = Set.of(active.getUUID("Id"));
        var snapshot = LegacySnapshotReader.readSnapshotFile(file, "minecraft:overworld", requested, Set.of());
        assertEquals(requested, snapshot.carriages().keySet());
        assertTrue(LegacySnapshotReader.readSnapshotFile(file, "minecraft:overworld", Set.of(), Set.of()).isEmpty());
    }

    @Test void malformedClaimIsRetainedButNeverPassedToCreate() {
        var invalid = new CompoundTag();
        invalid.putUUID("HeXieAssembly", UUID.randomUUID());
        var inbox = new LegacyTrainInbox();
        var filtered = inbox.separate(trains(invalid));
        assertEquals(list(), filtered.get("Trains"));
        assertEquals(1, inbox.pending());
        inbox.appendTo(filtered);
        assertEquals(list(invalid), filtered.get("Trains"));
    }

    private static CompoundTag endpoint(UUID eid, String facing, int z) {
        var ep = id(eid);
        ep.putString("Facing", facing);
        ep.putString("Model", "railways:knuckle");
        ep.putString("Kind", "RIGID");
        var block = new CompoundTag();
        block.putLong("Z", Double.doubleToLongBits(z));
        ep.put("Block", block);
        var axis = new CompoundTag();
        axis.putDouble("Z", .375);
        ep.put("Axis", axis);
        ep.put("Start", new CompoundTag());
        ep.put("Complete", new CompoundTag());
        return ep;
    }

    private static CompoundTag runtime(CompoundTag train, CompoundTag... cars) {
        var runtime = new CompoundTag();
        runtime.put("Carriages", list(cars));
        var motion = new CompoundTag();
        motion.put("Runtime", runtime);
        train.put("HeXieMotion", motion);
        return runtime;
    }

    @Test void explicitEmptyConnectionsKeepCarsSeparateAndMissingCarsPreventCommit() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var tag = managed(UUID.randomUUID(), a, b);
        var rt = runtime(tag, id(a), id(b));
        var sources = List.of(List.of(a, b));
        assertEquals(1, LegacyFormation.plan(LegacySnapshotReader.readTrain(tag), sources).size());
        rt.put("Connections", list());
        var link = LegacySnapshotReader.readTrain(tag);
        assertEquals(2, LegacyFormation.plan(link, sources).size());
        assertThrows(IllegalArgumentException.class, () -> LegacyFormation.plan(link, List.of(List.of(a))));
        assertThrows(IllegalArgumentException.class, () -> LegacyFormation.plan(link, List.of(List.of(a, b, a))));
    }

    @Test void restoresEndpointIdentityAndLayeredAdapterEvenWhenTheBlockIsAir() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), rear = UUID.randomUUID(), front = UUID.randomUUID();
        var tag = managed(UUID.randomUUID(), b, a);
        var carA = id(a);
        var carB = id(b);
        carA.putLong("Distance", Double.doubleToRawLongBits(10));
        var hook = endpoint(rear, "SOUTH", 2);
        var adapter = new CompoundTag();
        var layer = new CompoundTag();
        layer.putString("Item", "hexie:crh2a_rescue_coupler");
        layer.putString("FirstModel", "railways:knuckle");
        layer.putString("SecondModel", "hexie:crh2_auto");
        layer.putLong("Thickness", Double.doubleToRawLongBits(.25));
        adapter.put("Layers", list(layer, layer.copy()));
        hook.put("Adapter", adapter);
        carA.put("Endpoints", list(hook));
        carB.put("Endpoints", list(endpoint(front, "NORTH", -2)));
        var rt = runtime(tag, carB, carA);
        var edge = new CompoundTag();
        edge.putUUID("First", rear);
        edge.putUUID("Second", front);
        rt.put("Connections", list(edge));
        var link = LegacySnapshotReader.readTrain(tag);
        var formation = LegacyFormation.plan(link, List.of(link.carriageIds())).getFirst();
        assertEquals(List.of(a, b), formation.cars());
        assertEquals(front, formation.connections().getFirst().second());
        var restored = LegacyFormation.restoreEndpoints(link.runtimeCarriages().getLast(), 1, -1, List.of()).getFirst();
        assertEquals(rear, restored.id());
        assertEquals(new Point3(1.5, .5, 1.5), restored.blockCenter());
        assertEquals(.375, restored.axis().z());
        assertEquals("hexie:knuckle", restored.model());
        assertEquals(2, restored.adapter().items().size());
        assertEquals(.5, restored.adapter().thickness());
        edge.putUUID("Second", UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,
                () -> LegacyFormation.plan(LegacySnapshotReader.readTrain(tag), List.of(link.carriageIds())));
    }

    @Test void nativeWheelOrderIsRespectedWhenThereIsNoRuntime() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var tag = managed(UUID.randomUUID(), a, b);
        var sources = List.of(List.of(a, b));
        assertEquals(List.of(b, a), LegacyFormation.plan(LegacySnapshotReader.readTrain(tag), sources).getFirst().cars());
        tag.putBoolean("HeXieNativeWheelOrder", true);
        assertEquals(List.of(a, b), LegacyFormation.plan(LegacySnapshotReader.readTrain(tag), sources).getFirst().cars());
    }

    @Test void failedNativeReadKeepsOriginalBlobEvenIfShutdownSaves() throws IOException {
        byte[] good = ConsistStateCodec.encodeAll(new ConsistManager(), null);
        byte[] broken = Arrays.copyOf(good, good.length - 1);
        var nbt = new CompoundTag();
        nbt.putByteArray("ConsistBlob", broken);
        var saved = ConsistSavedData.FACTORY.deserializer().apply(nbt, null);
        assertThrows(IllegalStateException.class, () -> saved.bindAndRestore(new ConsistManager(), null));
        saved.setDirty();
        assertArrayEquals(broken, saved.save(new CompoundTag(), null).getByteArray("ConsistBlob"));
    }

    @Test void derailedCarriageIdsDoNotSpreadToUncoupledParts() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var train = managed(UUID.randomUUID(), a, b);
        var motion = new CompoundTag();
        var derailed = new CompoundTag();
        derailed.putUUID("Carriage", b);
        motion.put("DerailedCarriages", list(derailed));
        train.put("HeXieMotion", motion);
        assertEquals(Set.of(b), LegacySnapshotReader.readTrain(train).derailedCarriages());
        derailed.remove("Carriage");
        assertThrows(IllegalArgumentException.class, () -> LegacySnapshotReader.readTrain(train));
    }

    @Test void nearbyTrackAndOldAnchorCannotRerailASavedWreck() {
        UUID id = UUID.randomUUID(), car = UUID.randomUUID();
        String dim = "minecraft:overworld";
        var manager = new ConsistManager();
        var sim = new TrainSimulationWorld(manager, new DynamicsSolverRegistry(), new TrainMotionFeedbackSink.Registry());
        var profile = BuiltinBogeyProfile.CW2;
        var bogey = new BogeyDefinition(UUID.randomUUID(), "hexie:cw2", 0, profile.geometry(), profile.operating());
        var def = new CarriageDefinition(car, List.of(bogey), List.of(), 6, 6);
        var topo = manager.createConsist(id, dim, List.of(def), List.of(false), List.of(), Map.of(), VehicleKind.NATIVE);
        var net = new TrackNetwork(Id.parse(dim), 1);
        var edge = new EdgeGeometry(17, 1, 2, 1, List.of(new Point3(0, 64, 128), new Point3(0, 64, -128)));
        net.addEdge(new RailwayGraph.TrackEdge(edge, Set.of(0L)));
        var anchor = new ConsistStateCodec.TrackAnchor(dim, 17, false, 128);
        assertNotNull(sim.restoreConsistRuntime(topo, dim, net, anchor).routeBinding());
        var pose = new DerailState.DerailedPose(new Point3(1, 64, 0), 0.3, 0.2, 0.1, 0);
        var wreck = DerailState.derailed(DerailState.Reason.LEGACY_DERAILMENT, "test", Map.of(car, pose));
        topo = manager.updateMotionState(id, 0, 1, wreck);
        assertNull(sim.restoreConsistRuntime(topo, dim, net, anchor).routeBinding());
        assertNull(sim.restoreConsistRuntime(topo, dim, net, null).routeBinding());
        assertEquals(pose, manager.consist(id).orElseThrow().derailState().derailedCarriages().get(car));
    }

    @Test void oldRuntimeCanCarryTheScheduleButSharedMarkersAloneAreNotItems() {
        var execution = new CompoundTag();
        execution.putBoolean("SharedTimetableCopy", true);
        var runtime = new CompoundTag();
        runtime.putInt("CurrentEntry", 2);
        execution.put("Runtime", runtime);
        var wrapper = new CompoundTag();
        wrapper.put("CabTimetableExecution", execution);
        var cab = new LegacySnapshotReader.LegacyCabModule(UUID.randomUUID(),
                net.minecraft.core.BlockPos.ZERO, null, wrapper, 0);
        assertTrue(cab.pendingTimetable().isEmpty());
        var definition = new CompoundTag();
        definition.putBoolean("Cyclic", true);
        runtime.put("Schedule", definition);
        var item = cab.pendingTimetable();
        assertTrue(item.getBoolean("Cyclic"));
        var progress = item.getCompound("CabTimetableExecution").getCompound("Runtime");
        assertEquals(2, progress.getInt("CurrentEntry"));
        assertFalse(progress.contains("Schedule"));
        assertEquals(definition, runtime.getCompound("Schedule"));
        wrapper.put("PendingTimetable", item);
        assertEquals(item, cab.pendingTimetable());
    }
}
