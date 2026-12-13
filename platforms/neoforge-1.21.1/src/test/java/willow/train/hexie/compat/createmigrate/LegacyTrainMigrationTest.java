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
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;
import willow.train.hexie.mc.neoforge1211.consist.ConsistSavedData;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.dynamics.DynamicsSolverRegistry;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;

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
        assertEquals(input, filtered);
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
        var restored = LegacyFormation.restoreEndpoints(link.runtimeCarriages().getLast(), new LegacyCarriageFrame(1, -1, false), List.of()).getFirst();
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

    private static CompoundTag legacyPoint(double x, double y, double z) {
        var point = new CompoundTag();
        point.putLong("X", Double.doubleToRawLongBits(x));
        point.putLong("Y", Double.doubleToRawLongBits(y));
        point.putLong("Z", Double.doubleToRawLongBits(z));
        return point;
    }

    // Legacy VehicleRuntimeNbt wrote route-oriented cells, with FloorOffset already applied to the hook.
    private static CompoundTag endFace(UUID hook, boolean reversed, double floorOffset) {
        var saved = endpoint(hook, reversed ? "NORTH" : "SOUTH", reversed ? -4 : 4);
        saved.putString("Model", "hexie:crh2_semiauto");
        saved.put("Axis", legacyPoint(0, 0, -.08125));
        saved.put("Start", legacyPoint(0, -.05 - floorOffset, -.875));
        saved.put("Complete", legacyPoint(0, -.05 - floorOffset, -.8125));
        saved.putDouble("MaxExtension", .125);
        return saved;
    }

    private static CompoundTag savedSupport(UUID id, double z) {
        var b = id(id);
        var profile = BuiltinBogeyProfile.DT206;
        var params = profile.operating();
        b.putString("Model", "hexie:dt206");
        b.putDouble("Offset", -z);
        b.put("BodyMount", legacyPoint(0, -.2, z));
        b.put("TrackPivot", legacyPoint(0, .75, 0));
        b.putString("MountType", profile.mountType().name());
        b.putDouble("LateralLimit", profile.lateralLimit());
        b.putDouble("GeometryWheelRadius", profile.geometry().wheelRadius());
        var axles = new ListTag();
        for (double pos : profile.geometry().axlePositions())
            axles.add(net.minecraft.nbt.LongTag.valueOf(Double.doubleToRawLongBits(pos)));
        b.put("Axles", axles);
        b.putDouble("LoadKg", params.loadKg());
        b.putDouble("TractionN", params.tractionForceN());
        b.putDouble("BrakeN", params.brakeForceN());
        b.putDouble("ResistanceN", params.rollingResistanceN());
        b.putDouble("WheelRadius", params.wheelRadiusM());
        b.putDouble("DriveRatio", params.driveRatio());
        b.putDouble("Throttle", 0);
        b.putDouble("Brake", .35);
        return b;
    }

    private static CompoundTag savedSupportPose(UUID id, double z) {
        var p = id(id);
        p.putLong("Distance", Double.doubleToRawLongBits(128 - z));
        p.putLong("MotionDistance", Double.doubleToRawLongBits(129 - z));
        p.put("TrackPosition", legacyPoint(0, 64, z));
        p.put("TrackTangent", legacyPoint(0, 0, -1));
        p.put("TrackNormal", legacyPoint(0, 1, 0));
        p.put("Pivot", legacyPoint(0, 64.75, z));
        p.put("Attachment", legacyPoint(0, 64.75, z));
        p.put("Position", legacyPoint(0, 64, z));
        p.put("OffRailOffset", legacyPoint(0, 0, 0));
        for (String key : List.of("Cant", "Lateral", "Vertical", "SuspensionLateral", "Speed")) p.putDouble(key, 0);
        return p;
    }

    private static CompoundTag bodyPose(UUID id, double z) {
        var p = id(id);
        p.put("Position", legacyPoint(0, 64.95, z));
        for (String key : List.of("Yaw", "Pitch", "Roll")) p.putDouble(key, 0);
        return p;
    }

    private static CompoundTag savedHookPose(UUID id, int sign) {
        var p = id(id);
        p.put("Pivot", legacyPoint(0, 64.70, 4.8125 - sign * (.8125 - .08125)));
        p.put("Start", legacyPoint(0, 64.70, 4.8125 + sign * .0625));
        p.put("Complete", legacyPoint(0, 64.70, 4.8125));
        return p;
    }

    private static CompoundTag routeNode(int z) {
        var node = new CompoundTag();
        node.putIntArray("Pos", new int[] {0, 128, z * 2});
        return node;
    }

    @Test void restoresSavedRuntimeByIdWithoutDeployingOrMovingOnFirstTick() throws IOException {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        UUID a1 = UUID.randomUUID(), a2 = UUID.randomUUID(), b1 = UUID.randomUUID(), b2 = UUID.randomUUID();
        var train = managed(UUID.randomUUID(), a, b);
        var lead = id(a);
        var tail = id(b);
        lead.put("Endpoints", list(endFace(first, false, .2)));
        tail.put("Endpoints", list(endFace(second, true, .2)));
        lead.put("Bogeys", list(savedSupport(a1, 0), savedSupport(a2, -15)));
        tail.put("Bogeys", list(savedSupport(b1, 0), savedSupport(b2, 15)));
        for (var car : List.of(lead, tail)) {
            car.putDouble("FloorOffset", .2);
            car.putDouble("Speed", 0);
        }
        lead.putLong("Distance", Double.doubleToRawLongBits(128));
        tail.putLong("Distance", Double.doubleToRawLongBits(118.375));
        var rt = runtime(train, lead, tail);
        var edge = new CompoundTag();
        edge.putUUID("First", first);
        edge.putUUID("Second", second);
        rt.put("Connections", list(edge));
        var placement = new CompoundTag();
        placement.put("Bodies", list(bodyPose(b, 9.625), bodyPose(a, 0)));
        placement.put("Bogeys", list(savedSupportPose(b2, 24.625), savedSupportPose(a1, 0),
                savedSupportPose(b1, 9.625), savedSupportPose(a2, -15)));
        placement.put("Endpoints", list(savedHookPose(second, -1), savedHookPose(first, 1)));
        rt.put("Placement", placement);
        var route = new CompoundTag();
        var dim = "minecraft:overworld";
        route.putString("Dimension", dim);
        route.putDouble("Origin", 128);
        route.put("Nodes", list(routeNode(128), routeNode(-128)));
        train.getCompound("HeXieMotion").put("Route", route);

        var link = LegacySnapshotReader.readTrain(train);
        var saved = link.placement();
        var frames = Map.of(a, new LegacyCarriageFrame(0, 8, false), b, new LegacyCarriageFrame(0, 8, true));
        var defs = new java.util.ArrayList<CarriageDefinition>();
        for (var car : link.runtimeCarriages()) {
            var frame = frames.get(car.carriageId());
            var detected = new CouplingEndpoint(UUID.randomUUID(), new Point3(.5, .5, 12.5), CouplingFacing.SOUTH,
                    new CouplingEndpoint.Axis(0, -.08125), new Point3(0, -.05, -.875), new Point3(0, -.05, -.8125),
                    CouplingKind.RIGID, .125, "hexie:crh2_semiauto");
            var hooks = LegacyFormation.restoreEndpoints(car, frame, List.of(detected));
            var id = car.carriageId();
            defs.add(new CarriageDefinition(id, saved.bogeys(id, frame), hooks, 13, 12, saved.floorHeight(id)));
        }
        var manager = new ConsistManager();
        var sim = new TrainSimulationWorld(manager, new DynamicsSolverRegistry(), new TrainMotionFeedbackSink.Registry());
        var formation = LegacyFormation.plan(link, List.of(link.carriageIds())).getFirst();
        assertEquals(List.of(a, b), formation.cars());
        var topo = manager.createConsist(UUID.randomUUID(), dim, defs, List.of(false, true), formation.connections(),
                Map.of(), VehicleKind.NATIVE);
        var net = new TrackNetwork(Id.parse(dim), 1);
        var nodes = link.savedRoute().locations(dim);
        long eid = CreateTrackGraphBridge.edgeId(dim, nodes.getFirst(), nodes.getLast());
        long start = CreateTrackGraphBridge.nodeId(nodes.getFirst()), end = CreateTrackGraphBridge.nodeId(nodes.getLast());
        net.addEdge(new RailwayGraph.TrackEdge(new EdgeGeometry(eid, end, start, 1,
                List.of(new Point3(0, 64, -128), new Point3(0, 64, 128))), Set.of(0L)));
        var edges = List.of(CreateTrackGraphBridge.directedEdge(dim, nodes.getFirst(), nodes.getLast()));
        assertEquals(List.of(new DirectedEdge(eid, Direction.BACKWARD)), edges);
        var checkpoint = saved.checkpoint(topo, frames);
        var path = TrackRoute.directed(List.of(new TrackRoute.DirectedSegment(net.arcLength(eid), true)));
        var state = sim.restoreConsistOnExplicitRoute(topo, new RouteBinding(dim, path, edges, net), checkpoint);
        assertEquals(checkpoint, state.runtime().checkpoint());
        assertEquals(104.375, state.runtime().checkpoint().motionDistances().get(b2));
        assertEquals(.35, state.runtime().checkpoint().carriages().getLast().controls().get(b1).brake());
        for (int stage = 0; stage <= 2; stage++) {
            if (stage == 1) state.runtime().tick(.05);
            if (stage == 2) {
                byte[] bytes = ConsistStateCodec.encodeAll(manager, id -> sim.currentTrackAnchor(id).orElseThrow());
                var next = new ConsistManager();
                var anchors = new java.util.HashMap<UUID, ConsistStateCodec.TrackAnchor>();
                ConsistStateCodec.decodeInto(bytes, next, anchors);
                var reloaded = new TrainSimulationWorld(next, new DynamicsSolverRegistry(), new TrainMotionFeedbackSink.Registry());
                var restored = next.consist(topo.trainId()).orElseThrow();
                state = reloaded.restoreConsistRuntime(restored, dim, net, anchors.get(restored.trainId()));
                assertNotNull(state.routeBinding());
            }
            assertTrue(state.runtime().constraintFailure().isEmpty());
            var solved = state.runtime().placement();
            for (var e : Map.of(a1, 0., a2, -15., b1, 9.625, b2, 24.625).entrySet()) {
                var p = solved.bogeyPositions().get(e.getKey());
                assertEquals(e.getValue(), p.track().position().z(), 1e-5);
                assertEquals(128 - e.getValue(), p.distance(), 1e-5);
            }
            for (var def : defs) {
                assertEquals(1, def.baseCouplings().size());
                assertEquals(-.25, def.couplings().getFirst().complete().y(), 1e-6);
                var pose = solved.bodyPoses().get(def.id());
                assertEquals(def.id().equals(a) ? -8.5 : 18.125, pose.position().z(), 1e-5);
                assertEquals(64.45, pose.position().y(), 1e-5);
            }
            assertEquals(4.8125, solved.endpointPoses().get(first).complete().z(), 1e-5);
            assertEquals(4.8125, solved.endpointPoses().get(second).complete().z(), 1e-5);
            assertEquals(link.connections(), state.runtime().checkpoint().connections());
        }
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
