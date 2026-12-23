package willow.train.hexie.compat.mtr.automation;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.mtr.signal.MtrSignalDispatchBridge;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;
import willow.train.hexie.mc.neoforge1211.traincontrol.TrainAutomation;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.traincontrol.cab.StationStopControl;

/** A siding belongs to one carriage, or to the train itself for legacy assignments. */
public final class MtrTrainBinding extends SavedData {
    public enum Side { LEFT, RIGHT, BOTH, NONE }
    /** trainId follows the carriage and is its last known consist while detached. */
    public record Binding(UUID trainId, String dimension, long depotId, long sidingId, Side side, UUID carriageId) {
        public Binding(UUID trainId, String dimension, long depotId, long sidingId, Side side) {
            this(trainId, dimension, depotId, sidingId, side, null);
        }

        private Owner owner() { return Owner.of(trainId, carriageId); }
        private Siding siding() { return new Siding(dimension, sidingId); }
    }
    public enum Phase { WAITING, MANUAL, RUNNING, SIGNAL, DWELLING, CLOSING, HELD }
    public record Status(Binding binding, Phase phase, String detail) {}
    public record SidingInfo(long depotId, long sidingId, String name, Optional<UUID> owner, String problem) {}
    public record TrainInfo(UUID trainId, String name, Optional<Vec3> center, boolean stopped) {}

    public enum Result {
        SUCCESS, NOT_READY, ALREADY_BOUND, NOT_BOUND, SIDING_TAKEN, SIDING_NOT_FOUND,
        SIDING_UNAVAILABLE, WRONG_SIDING, TRAIN_NOT_FOUND, OFF_TRACK, MOVING
    }

    private record Siding(String dimension, long id) {}
    private record Owner(UUID id, boolean carriage) {
        static Owner of(UUID train, UUID carriage) {
            return carriage == null ? new Owner(train, false) : new Owner(carriage, true);
        }
    }

    private static final Factory<MtrTrainBinding> FACTORY = new Factory<>(MtrTrainBinding::new, MtrTrainBinding::load);
    // The siding is stable across coupling, splitting and adoption of an old train-only assignment.
    private final Map<Siding, Binding> bindings = new LinkedHashMap<>();
    private final Collection<Binding> view = Collections.unmodifiableCollection(bindings.values());
    private final Map<Owner, Siding> sidings = new HashMap<>();
    private final Map<Siding, CompoundTag> progress = new HashMap<>();

    private MtrTrainBinding() {}

    private static String dimension(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("MTR automation requires the server thread");
        return level.dimension().location().toString();
    }

    private static MtrTrainBinding data(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "hexie_mtr_trains");
    }

    /** Follow the carriage across consist changes. An enabled MTR owner can adopt a train-only save once. */
    private static MtrTrainBinding current(MinecraftServer server) {
        var data = data(server);
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return data;
        for (var entry : data.bindings.entrySet()) {
            var b = entry.getValue();
            if (b.carriageId() == null) {
                var topo = sim.consists().consist(b.trainId()).orElse(null);
                if (topo == null || !b.dimension().equals(topo.dimensionId())) continue;
                var selection = TrainAutomation.get(server).selection(topo);
                UUID car = selection.owner();
                if (car == null || !selection.allowsSchedule(MtrSignalDispatchBridge.SOURCE)
                        || data.sidings.containsKey(new Owner(car, true))) continue;
                var adopted = new Binding(b.trainId(), b.dimension(), b.depotId(), b.sidingId(), b.side(), car);
                data.sidings.remove(b.owner());
                data.sidings.put(adopted.owner(), entry.getKey());
                entry.setValue(adopted);
            } else {
                var topo = sim.consists().consistOfCarriage(b.carriageId()).orElse(null);
                if (topo == null || topo.trainId().equals(b.trainId())) continue;
                entry.setValue(new Binding(topo.trainId(), b.dimension(), b.depotId(), b.sidingId(), b.side(), b.carriageId()));
            }
            data.setDirty();
        }
        return data;
    }

    static Collection<Binding> all(MinecraftServer server) { return current(server).view; }

    static CompoundTag progress(MinecraftServer server, Binding binding) {
        var tag = data(server).progress.get(binding.siding());
        return tag == null ? new CompoundTag() : tag.copy();
    }

    static void saveProgress(MinecraftServer server, Binding binding, CompoundTag tag) {
        var data = data(server);
        var key = binding.siding();
        if (!binding.equals(data.bindings.get(key)) || tag.equals(data.progress.get(key))) return;
        data.progress.put(key, tag.copy());
        data.setDirty();
    }

    private boolean add(Binding binding) {
        var key = binding.siding();
        if (sidings.containsKey(binding.owner()) || bindings.containsKey(key)) return false;
        bindings.put(key, binding);
        sidings.put(binding.owner(), key);
        return true;
    }

    private static MtrTrainBinding load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new MtrTrainBinding();
        for (Tag entry : root.getList("Bindings", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) entry;
            if (!tag.hasUUID("Train") || !tag.contains("Depot", Tag.TAG_LONG) || !tag.contains("Siding", Tag.TAG_LONG)) continue;
            var dimension = ResourceLocation.tryParse(tag.getString("Dimension"));
            if (dimension == null || dimension.getPath().isEmpty()) continue;
            var id = tag.getUUID("Train");
            Side side;
            try {
                side = Side.valueOf(tag.getString("Side"));
            } catch (IllegalArgumentException ignored) {
                side = Side.NONE;
            }
            if (tag.contains("Carriage") && !tag.hasUUID("Carriage")) continue;
            var binding = new Binding(id, dimension.toString(), tag.getLong("Depot"), tag.getLong("Siding"),
                    side, tag.hasUUID("Carriage") ? tag.getUUID("Carriage") : null);
            if (data.add(binding)) data.progress.put(binding.siding(), tag.getCompound("Progress").copy());
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        var list = new ListTag();
        for (Binding binding : bindings.values()) {
            var tag = new CompoundTag();
            tag.putUUID("Train", binding.trainId());
            if (binding.carriageId() != null) tag.putUUID("Carriage", binding.carriageId());
            tag.putString("Dimension", binding.dimension());
            tag.putLong("Depot", binding.depotId());
            tag.putLong("Siding", binding.sidingId());
            tag.putString("Side", binding.side().name());
            var state = progress.get(binding.siding());
            if (state != null) tag.put("Progress", state.copy());
            list.add(tag);
        }
        root.put("Bindings", list);
        return root;
    }

    /** A block can bind its train without obtaining or parsing any MTR identifier. */
    public static Result bind(ServerLevel level, UUID train, Side side) {
        return bind(level, train, null, OptionalLong.empty(), side);
    }

    /** An explicitly selected siding must still contain the train when the operation is applied. */
    public static Result bind(ServerLevel level, UUID train, long sidingId, Side side) {
        return bind(level, train, null, OptionalLong.of(sidingId), side);
    }

    /** A carriage may keep its timetable while another carriage has dispatch authority. */
    public static Result bindCarriage(ServerLevel level, UUID carriageId, Side side) {
        return bind(level, null, Objects.requireNonNull(carriageId), OptionalLong.empty(), side);
    }

    public static Result bindCarriage(ServerLevel level, UUID carriageId, long sidingId, Side side) {
        return bind(level, null, Objects.requireNonNull(carriageId), OptionalLong.of(sidingId), side);
    }

    private static Result bind(ServerLevel level, UUID train, UUID carriage, OptionalLong requested, Side side) {
        String dim = dimension(level);
        Objects.requireNonNull(side, "side");
        var server = level.getServer();
        var data = current(server);
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return Result.NOT_READY;
        if (carriage != null) {
            var current = sim.consists().consistOfCarriage(carriage).orElse(null);
            if (current == null) return Result.TRAIN_NOT_FOUND;
            train = current.trainId();
        } else {
            carriage = TrainAutomation.owner(Objects.requireNonNull(train));
        }
        if (data.sidings.containsKey(Owner.of(train, carriage))) return Result.ALREADY_BOUND;
        var frame = MtrDepotBridge.frame(dim);
        if (frame == null) return Result.NOT_READY;
        var state = sim.runtimeState(train).orElse(null);
        if (state == null || !dim.equals(state.dimensionId())) return Result.TRAIN_NOT_FOUND;
        var topology = sim.consists().consist(train).orElse(null);
        if (topology == null || topology.derailState().isDerailed() || state.routeBinding() == null) return Result.OFF_TRACK;
        if (!StationStopControl.stopped(topology.speedMps())) return Result.MOVING;
        var rail = MtrRoutePlanner.sidingRail(state);
        if (rail.isEmpty()) return Result.WRONG_SIDING;
        var service = requested.isPresent() ? frame.services().get(requested.getAsLong())
                : frame.services().values().stream().filter(s -> rail.get().equals(s.sidingRailHexId()))
                        .findFirst().orElse(null);
        if (service == null) return Result.SIDING_NOT_FOUND;
        if (!rail.get().equals(service.sidingRailHexId())) return Result.WRONG_SIDING;
        if (!service.problem().isBlank()) return Result.SIDING_UNAVAILABLE;
        var binding = new Binding(train, dim, service.depotId(), service.sidingId(), side, carriage);
        if (!data.add(binding)) return Result.SIDING_TAKEN;
        data.setDirty();
        MtrServiceController.bound(server, binding);
        return Result.SUCCESS;
    }

    /** A removed train or invalidated siding must remain releasable even without a simulator frame. */
    public static Result unbind(ServerLevel level, UUID train) {
        return unbind(level, train, null);
    }

    public static Result unbindCarriage(ServerLevel level, UUID carriageId) {
        return unbind(level, null, Objects.requireNonNull(carriageId));
    }

    private static Result unbind(ServerLevel level, UUID train, UUID carriage) {
        String dim = dimension(level);
        var data = current(level.getServer());
        var binding = carriage == null ? data.forTrain(train) : data.bindings.get(data.sidings.get(new Owner(carriage, true)));
        if (binding == null || !binding.dimension().equals(dim)) return Result.NOT_BOUND;
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return Result.NOT_READY;
        var topology = binding.carriageId() == null ? sim.consists().consist(binding.trainId()).orElse(null)
                : sim.consists().consistOfCarriage(binding.carriageId()).orElse(null);
        if (topology != null && !StationStopControl.stopped(topology.speedMps())) return Result.MOVING;
        MtrServiceController.unbound(binding);
        data.bindings.remove(binding.siding());
        data.sidings.remove(binding.owner());
        data.progress.remove(binding.siding());
        data.setDirty();
        return Result.SUCCESS;
    }

    private Binding forTrain(UUID train) {
        var active = bindings.get(sidings.get(Owner.of(train, TrainAutomation.owner(train))));
        if (active != null) return active;
        var legacy = bindings.get(sidings.get(new Owner(train, false)));
        if (legacy != null) return legacy;
        // The train API can clean up one disabled or detached assignment, never guess between two.
        Binding only = null;
        for (var b : bindings.values()) {
            if (!b.trainId().equals(train)) continue;
            if (only != null) return null;
            only = b;
        }
        return only;
    }

    public static Optional<Status> status(ServerLevel level, UUID train) {
        String dim = dimension(level);
        var binding = current(level.getServer()).forTrain(train);
        if (binding == null || !binding.dimension().equals(dim)) return Optional.empty();
        return Optional.of(MtrServiceController.status(binding));
    }

    public static List<Binding> bindings(ServerLevel level) {
        String dim = dimension(level);
        return all(level.getServer()).stream().filter(b -> b.dimension().equals(dim)).toList();
    }

    /** Empty Optional means no fresh simulator frame. An empty list means no train sidings. */
    public static Optional<List<SidingInfo>> sidings(ServerLevel level) {
        String dim = dimension(level);
        var frame = MtrDepotBridge.frame(dim);
        if (frame == null) return Optional.empty();
        var data = current(level.getServer());
        return Optional.of(frame.services().values().stream()
                .map(s -> new SidingInfo(s.depotId(), s.sidingId(), s.name(),
                        Optional.ofNullable(data.bindings.get(new Siding(dim, s.sidingId()))).map(Binding::trainId), s.problem()))
                .sorted(Comparator.comparing(SidingInfo::name).thenComparingLong(SidingInfo::sidingId))
                .toList());
    }

    /** Immutable train snapshots for a server-side block selector. */
    public static List<TrainInfo> trains(ServerLevel level) {
        String dim = dimension(level);
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return List.of();
        return sim.allRuntimeStates().stream().filter(s -> dim.equals(s.dimensionId()) && s.routeBinding() != null
                        && s.routeBinding().ownsSpan(s.headDistanceM(-1), s.headDistanceM(1), MtrTrackGraphBridge::isMtrEdge))
                .flatMap(s -> sim.consists().consist(s.trainId()).stream())
                .map(t -> new TrainInfo(t.trainId(), t.trainName(),
                        sim.trainCenter(t.trainId()).map(p -> new Vec3(p.x(), p.y(), p.z())),
                        StationStopControl.stopped(t.speedMps())))
                .sorted(Comparator.comparing(TrainInfo::trainId)).toList();
    }
}
