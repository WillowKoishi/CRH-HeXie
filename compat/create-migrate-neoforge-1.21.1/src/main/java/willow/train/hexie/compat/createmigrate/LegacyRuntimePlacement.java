package willow.train.hexie.compat.createmigrate;

import static willow.train.hexie.compat.createmigrate.LegacySnapshotReader.readRuntimeDouble;
import static willow.train.hexie.compat.createmigrate.LegacySnapshotReader.records;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.BogeyParameters;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.EndpointPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.VehicleRuntime;
import willow.train.hexie.track.graph.TrackGeometry.Sample;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/** Reads VehicleRuntimeNbt's checkpoint by UUID. NBT list order is independent for each field. */
final class LegacyRuntimePlacement {
    private final Map<UUID, CompoundTag> cars, bodies, bogeys, endpoints;
    private final List<CouplingApproach> approaches = new ArrayList<>();

    LegacyRuntimePlacement(CompoundTag runtime) {
        if (!runtime.contains("Placement", Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid legacy placement");
        var placement = runtime.getCompound("Placement");
        cars = index(runtime, "Carriages");
        bodies = index(placement, "Bodies");
        bogeys = index(placement, "Bogeys");
        endpoints = index(placement, "Endpoints");
        if (!cars.keySet().equals(bodies.keySet()) || !runtime.contains("Connections", Tag.TAG_LIST))
            throw new IllegalArgumentException("Incomplete legacy runtime");
        for (Tag entry : records(runtime, "Approaches")) {
            CompoundTag a = (CompoundTag) entry;
            approaches.add(new CouplingApproach(a.getUUID("First"), a.getUUID("Second"), number(a, "Speed")));
        }
    }

    private static Map<UUID, CompoundTag> index(CompoundTag parent, String key) {
        var entries = new LinkedHashMap<UUID, CompoundTag>();
        for (Tag entry : records(parent, key)) {
            var tag = (CompoundTag) entry;
            if (entries.put(tag.getUUID("Id"), tag.copy()) != null)
                throw new IllegalArgumentException("Duplicate legacy " + key + " ID");
        }
        return entries;
    }

    private static CompoundTag required(Map<UUID, CompoundTag> entries, UUID id) {
        var tag = entries.get(id);
        if (tag == null) throw new IllegalArgumentException("Missing legacy placement for " + id);
        return tag;
    }

    private static double number(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_ANY_NUMERIC)) throw new IllegalArgumentException("Missing legacy " + key);
        return readRuntimeDouble(tag, key);
    }

    private static Point3 point(CompoundTag tag, String key) {
        var p = tag.getCompound(key);
        return new Point3(number(p, "X"), number(p, "Y"), number(p, "Z"));
    }

    private static Vector vector(CompoundTag tag, String key) {
        var p = point(tag, key);
        return new Vector(p.x(), p.y(), p.z());
    }

    BodyPose body(UUID id, LegacyCarriageFrame frame) {
        var bd = required(bodies, id);
        return frame.body(new BodyPose(vector(bd, "Position"), number(bd, "Yaw"),
                number(bd, "Pitch"), number(bd, "Roll")));
    }

    int floorHeight(UUID id) {
        return CarriageDefinition.floorHeightFromOffset(readRuntimeDouble(required(cars, id), "FloorOffset"));
    }

    double extent(UUID id, LegacyCarriageFrame frame, boolean front, double fallback) {
        var car = required(cars, id);
        String key = front != frame.reversed() ? "FrontExtent" : "RearExtent";
        if (!car.contains(key, Tag.TAG_ANY_NUMERIC)) return fallback;
        // Shift the two boundaries by the same change of origin as the saved bogey mounts.
        double dz = frame.shiftZ() + .5;
        return Math.max(0, number(car, key) + (front ? -dz : dz));
    }

    List<BogeyDefinition> bogeys(UUID id, LegacyCarriageFrame frame) {
        var car = required(cars, id);
        var up = new Point3(0, readRuntimeDouble(car, "FloorOffset"), 0);
        var result = new ArrayList<BogeyDefinition>();
        for (Tag entry : records(car, "Bogeys")) {
            var b = (CompoundTag) entry;
            var mount = frame.canonical(point(b, "BodyMount")).plus(up);
            var pivot = frame.orient(point(b, "TrackPivot"));
            var geometry = new BogeyGeometry(number(b, "GeometryWheelRadius"),
                    b.getList("Axles", Tag.TAG_LONG).stream()
                            .map(t -> Double.longBitsToDouble(((LongTag) t).getAsLong())).toList());
            var params = new BogeyParameters(number(b, "LoadKg"), number(b, "TractionN"), number(b, "BrakeN"),
                    number(b, "ResistanceN"), number(b, "WheelRadius"), number(b, "DriveRatio"),
                    readRuntimeDouble(b, "ResistanceLinearNsPerM"), readRuntimeDouble(b, "ResistanceQuadraticNs2PerM2"),
                    b.contains("TractionPowerW") ? number(b, "TractionPowerW") : Double.MAX_VALUE);
            result.add(new BogeyDefinition(b.getUUID("Id"), b.getString("Model"), -mount.z(), geometry, params,
                    new BogeyMount(mount, pivot, MountType.valueOf(b.getString("MountType")), number(b, "LateralLimit")),
                    b.getBoolean("Reversed") != frame.reversed()));
        }
        return List.copyOf(result);
    }

    VehicleRuntime.Checkpoint checkpoint(ConsistTopology topology, Map<UUID, LegacyCarriageFrame> frames) {
        var savedCars = new ArrayList<VehicleRuntime.SavedCarriage>();
        var bodyPoses = new LinkedHashMap<UUID, BodyPose>();
        var positions = new LinkedHashMap<UUID, BogeyPosition>();
        var endpointPoses = new LinkedHashMap<UUID, EndpointPose>();
        var speeds = new LinkedHashMap<UUID, Double>();
        var cursors = new LinkedHashMap<UUID, Double>();
        for (int i = 0; i < topology.orderedCarriages().size(); i++) {
            var def = TrainSimulationWorld.runtimeDefinition(topology, i);
            UUID id = def.id();
            var car = required(cars, id);
            var frame = frames.get(id);
            var body = body(id, frame);
            bodyPoses.put(id, body);
            var controls = new LinkedHashMap<UUID, TrainCommand>();
            for (Tag entry : records(car, "Bogeys")) {
                var b = (CompoundTag) entry;
                UUID bid = b.getUUID("Id");
                controls.put(bid, new TrainCommand(number(b, "Throttle"), number(b, "Brake")));
                var p = required(bogeys, bid);
                var track = Sample.restoreNormalized(vector(p, "TrackPosition"), vector(p, "TrackTangent"),
                        vector(p, "TrackNormal"), number(p, "Cant"));
                double d = number(p, "Distance");
                positions.put(bid, new BogeyPosition(d, number(p, "Lateral"), number(p, "Vertical"), track,
                        vector(p, "Pivot"), vector(p, "Attachment"), vector(p, "Position"),
                        number(p, "SuspensionLateral"), vector(p, "OffRailOffset")));
                speeds.put(bid, number(p, "Speed"));
                cursors.put(bid, p.contains("MotionDistance") ? number(p, "MotionDistance") : d);
            }
            for (var ep : def.couplings()) {
                var p = required(endpoints, ep.id());
                endpointPoses.put(ep.id(), new EndpointPose(vector(p, "Pivot"), vector(p, "Start"), vector(p, "Complete")));
            }
            // Car.distance is relative to the body origin. Bogey route coordinates stay unchanged.
            double origin = number(car, "Distance") + (frame.reversed() ? -1 : 1) * (frame.shiftZ() + .5);
            savedCars.add(new VehicleRuntime.SavedCarriage(def, origin, number(car, "Speed"), controls));
        }
        var localApproaches = approaches.stream().filter(a -> endpointPoses.containsKey(a.first())
                && endpointPoses.containsKey(a.second())).toList();
        return new VehicleRuntime.Checkpoint(savedCars, topology.connections(), localApproaches,
                new Solution(bodyPoses, positions, endpointPoses), speeds, cursors);
    }
}
