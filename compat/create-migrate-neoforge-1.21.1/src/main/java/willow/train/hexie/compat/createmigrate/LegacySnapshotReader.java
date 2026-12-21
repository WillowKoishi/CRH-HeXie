package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.mc.neoforge1211.custom.StickerNbtCodec;

/**
 * Read-only NBT parser for legacy {@code <= 1.1.3} Create-based HeXie save files:
 * <ul>
 *   <li>{@code data/hexie_carriage_snapshots.dat} (Schema 1 &amp; 2 carriage snapshots + active assemblies);</li>
 *   <li>{@code data/create_tracks.dat} ({@code HeXieAssembly}/{@code HeXieCarriages} links saved by legacy
 *       {@code CompatibilityTrain});</li>
 *   <li>Legacy {@code HexieStickers} NBT lists on assembled carriages.</li>
 * </ul>
 */
public final class LegacySnapshotReader {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String SNAPSHOT_FILE_NAME = "hexie_carriage_snapshots.dat";
    public static final String HEXIE_STICKERS_KEY = "HexieStickers";

    public record RawBlock(
            BlockPos localPos,
            String blockName,
            Map<String, String> properties,
            CompoundTag blockEntityTag) {}

    public record SnapshotCarriage(
            UUID id,
            String dimensionId,
            BlockPos origin,
            List<RawBlock> blocks,
            List<BlockPos> supports) {}

    public record SnapshotAssembly(
            UUID id,
            UUID owner,
            String dimensionId,
            BlockPos station,
            Direction forward,
            List<UUID> carriageIds) {}

    public record DimensionSnapshots(
            String dimensionId,
            Map<UUID, SnapshotCarriage> carriages,
            Map<UUID, SnapshotAssembly> assemblies) {
        public boolean isEmpty() {
            return carriages.isEmpty() && assemblies.isEmpty();
        }
    }

    public record CarriageSourceInfo(
            UUID carriageId,
            UUID assemblyId,
            Direction forward,
            Direction modelForward) {
        public boolean reversedOnRoute() {
            return forward != null && modelForward != null && modelForward == forward.getOpposite();
        }
    }

    public record LegacySavedRoute(String dimensionId, List<UUID> graphIds, List<CompoundTag> nodes) {
        List<TrackNodeLocation> locations(String dim) {
            var key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dim));
            return nodes.stream().map(n -> TrackNodeLocation.read(n, null).in(key)).toList();
        }
    }

    public record RuntimeCarriageEntry(
            UUID carriageId,
            double distance,
            double bogeyMidpoint,
            double savedSpeedMps,
            List<CouplingEndpoint> endpoints) {}

    public record LegacyCabModule(
            UUID carriageId,
            BlockPos localPos,
            CompoundTag controlsTag,
            CompoundTag timetableExecutionTag,
            long inputSequence) {
        CompoundTag pendingTimetable() {
            if (timetableExecutionTag == null) return new CompoundTag();
            var pending = timetableExecutionTag.getCompound("PendingTimetable");
            if (!pending.isEmpty()) return pending.copy();
            var execution = timetableExecutionTag.contains("CabTimetableExecution", Tag.TAG_COMPOUND)
                    ? timetableExecutionTag.getCompound("CabTimetableExecution").copy() : timetableExecutionTag.copy();
            var runtime = execution.getCompound("Runtime");
            var definition = execution.getCompound("Schedule");
            if (definition.isEmpty()) definition = runtime.getCompound("Schedule");
            // A shared execution marker without a schedule is not another schedule item.
            if (definition.isEmpty()) return new CompoundTag();
            execution.remove("Schedule");
            runtime.remove("Schedule");
            definition.put("CabTimetableExecution", execution);
            return definition;
        }
    }

    public record CreateTrainLegacyLink(
            UUID createTrainId,
            UUID assemblyId,
            UUID motionOwnerId,
            String motionDimension,
            List<UUID> carriageIds,
            Map<UUID, CarriageSourceInfo> carriageSources,
            List<RuntimeCarriageEntry> runtimeCarriages,
            List<CouplingConnection> connections,
            boolean explicitConnections,
            boolean nativeWheels,
            LegacySavedRoute savedRoute,
            LegacyRuntimePlacement placement,
            Set<UUID> derailedCarriages,
            List<LegacyCabModule> cabModules) {}

    private LegacySnapshotReader() {}

    /** Only deserialize bodies referenced by a currently pending CompatibilityTrain. */
    static Map<String, DimensionSnapshots> readManagedSnapshots(MinecraftServer server, LegacyTrainInbox inbox) {
        Set<UUID> ids = new HashSet<>();
        Set<UUID> fallbackAssemblies = new HashSet<>();
        for (var group : inbox.groups().values()) {
            for (var train : group) {
                var refs = train.getList("HeXieCarriages", Tag.TAG_COMPOUND);
                if (refs.isEmpty()) fallbackAssemblies.add(train.getUUID("HeXieAssembly"));
                for (Tag entry : refs) {
                    var car = (CompoundTag) entry;
                    if (car.hasUUID("Id")) ids.add(car.getUUID("Id"));
                }
            }
        }
        Map<String, DimensionSnapshots> result = new LinkedHashMap<>();
        if (server == null) {
            return result;
        }
        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        for (ServerLevel level : server.getAllLevels()) {
            String dimId = level.dimension().location().toString();
            Path storageDir = DimensionType.getStorageFolder(level.dimension(), worldRoot);
            Path snapshotFile = storageDir.resolve("data").resolve(SNAPSHOT_FILE_NAME);
            if (!Files.isRegularFile(snapshotFile)) {
                continue;
            }
            DimensionSnapshots parsed = readSnapshotFile(snapshotFile, dimId, ids, fallbackAssemblies);
            if (!parsed.isEmpty()) {
                result.put(dimId, parsed);
            }
        }
        return result;
    }

    /** Reads a single {@code hexie_carriage_snapshots.dat} file. */
    static DimensionSnapshots readSnapshotFile(Path file, String fallbackDimensionId,
                                               Set<UUID> requested, Set<UUID> fallbackAssemblies) {
        Set<UUID> ids = new HashSet<>(requested);
        Map<UUID, SnapshotCarriage> carriages = new LinkedHashMap<>();
        Map<UUID, SnapshotAssembly> assemblies = new LinkedHashMap<>();
        CompoundTag root = readSavedDataTag(file);
        if (root == null) {
            return new DimensionSnapshots(fallbackDimensionId, carriages, assemblies);
        }

        String dimId = root.contains("Dimension", Tag.TAG_STRING)
                ? root.getString("Dimension")
                : fallbackDimensionId;

        for (Tag value : root.getList("Assemblies", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) value;
            if (!tag.hasUUID("Id")) continue;
            UUID id = tag.getUUID("Id");
            var refs = new ArrayList<UUID>();
            for (Tag ref : tag.getList("Carriages", Tag.TAG_COMPOUND)) {
                var car = (CompoundTag) ref;
                if (car.hasUUID("Id")) refs.add(car.getUUID("Id"));
            }
            if (fallbackAssemblies.contains(id)) ids.addAll(refs);
            if (refs.stream().noneMatch(ids::contains)) continue;
            UUID owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : new UUID(0L, 0L);
            assemblies.put(id, new SnapshotAssembly(id, owner, dimId, readIntArrayPos(tag, "Station"),
                    horizontal(tag, "Forward", Direction.NORTH), List.copyOf(refs)));
        }
        for (Tag value : root.getList("Carriages", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) value;
            if (!tag.hasUUID("Id") || !ids.contains(tag.getUUID("Id"))) continue;
            SnapshotCarriage parsed = parseSnapshotCarriage(tag, dimId);
            if (parsed != null) carriages.put(parsed.id(), parsed);
        }

        return new DimensionSnapshots(dimId, carriages, assemblies);
    }

    /** Parses a single {@code CarriageSnapshot} tag (from {@code hexie_carriage_snapshots.dat} or {@code HexieStructure}). */
    public static SnapshotCarriage parseSnapshotCarriage(CompoundTag tag, String fallbackDimensionId) {
        if (tag == null || !tag.contains("Blocks", Tag.TAG_LIST)) {
            return null;
        }
        UUID id = tag.hasUUID("Id") ? tag.getUUID("Id") : UUID.randomUUID();
        String dimId = tag.contains("Dimension", Tag.TAG_STRING)
                ? tag.getString("Dimension")
                : fallbackDimensionId;
        BlockPos origin = readIntArrayPos(tag, "Origin");

        var blocks = new ArrayList<RawBlock>();
        for (var value : tag.getList("Blocks", Tag.TAG_COMPOUND)) {
            var block = (CompoundTag) value;
            RawBlock raw = readBlock(block, readPosFlexible(block, "Pos", BlockPos.ZERO), null);
            if (raw != null) blocks.add(raw);
        }
        var supports = new ArrayList<BlockPos>();
        for (var value : tag.getList("Supports", Tag.TAG_COMPOUND)) {
            supports.add(readPosFlexible((CompoundTag) value, "Pos", BlockPos.ZERO));
        }
        return new SnapshotCarriage(id, dimId, origin, List.copyOf(blocks), List.copyOf(supports));
    }

    /** Missing optional sections are common. A malformed one must keep the group pending for retry. */
    public static CreateTrainLegacyLink readTrain(CompoundTag trainTag) {
        if (!LegacyTrainInbox.managed(trainTag)) throw new IllegalArgumentException("Not a managed train");
        UUID train = requiredId(trainTag, "Id");
        UUID assembly = trainTag.getUUID("HeXieAssembly");
        UUID owner = trainTag.hasUUID("HeXieMotionOwner") ? trainTag.getUUID("HeXieMotionOwner") : train;
        String dimension = trainTag.contains("HeXieMotionDimension", Tag.TAG_STRING)
                ? trainTag.getString("HeXieMotionDimension") : null;
        var motion = compound(trainTag, "HeXieMotion");
        var runtime = compound(motion, "Runtime");
        var saved = runtime.contains("Placement") ? new LegacyRuntimePlacement(runtime) : null;
        var cars = readRuntimeCars(runtime, saved == null);
        var connections = records(runtime, "Connections");
        return new CreateTrainLegacyLink(train, assembly, owner, dimension,
                readIds(records(trainTag, "HeXieCarriages")), readSources(motion, assembly, cars), cars,
                readConnections(connections), runtime.contains("Connections"), trainTag.getBoolean("HeXieNativeWheelOrder"),
                readRoute(motion, dimension), saved, readDerailed(motion), readCabs(motion));
    }

    private static LegacySavedRoute readRoute(CompoundTag motion, String dimension) {
        var route = compound(motion, "Route");
        var nodes = records(route, "Nodes");
        if (nodes.size() < 2) return null;
        var graphs = readIds(records(route, "Graphs"));
        if (graphs.isEmpty() && route.hasUUID("Graph")) graphs = List.of(route.getUUID("Graph"));
        String dim = route.contains("Dimension", Tag.TAG_STRING) ? route.getString("Dimension") : dimension;
        return new LegacySavedRoute(dim, graphs, nodes.stream().map(node -> ((CompoundTag) node).copy()).toList());
    }

    private static Map<UUID, CarriageSourceInfo> readSources(CompoundTag motion, UUID assembly,
                                                             List<RuntimeCarriageEntry> cars) {
        var result = new LinkedHashMap<UUID, CarriageSourceInfo>();
        Direction forward = horizontal(motion, "Forward", Direction.NORTH);
        for (var tag : records(motion, "CarriageSources")) {
            var source = (CompoundTag) tag;
            UUID id = requiredId(source, "Carriage");
            UUID origin = source.hasUUID("Assembly") ? source.getUUID("Assembly") : assembly;
            var info = new CarriageSourceInfo(id, origin, horizontal(source, "Forward", forward),
                    horizontal(source, "ModelForward", null));
            if (result.putIfAbsent(id, info) != null) throw new IllegalArgumentException("Duplicate carriage source " + id);
        }
        // Version 1 used the motion owner's assembly and direction for every car.
        if (motion.getInt("Version") == 1 && !cars.isEmpty()) {
            UUID origin = requiredId(motion, "Assembly");
            for (var car : cars) {
                UUID id = car.carriageId();
                result.put(id, new CarriageSourceInfo(id, origin, forward, null));
            }
        }
        return Map.copyOf(result);
    }

    private static Direction horizontal(CompoundTag tag, String key, Direction fallback) {
        Direction direction = Direction.byName(tag.getString(key));
        return direction != null && direction.getAxis().isHorizontal() ? direction : fallback;
    }

    private static List<RuntimeCarriageEntry> readRuntimeCars(CompoundTag runtime, boolean inferMidpoint) {
        var cars = records(runtime, "Carriages");
        var result = new ArrayList<RuntimeCarriageEntry>(cars.size());
        int version = runtime.getInt("Version");
        for (var tag : cars) {
            var car = (CompoundTag) tag;
            UUID id = requiredId(car, "Id");
            double distance = readRuntimeDouble(car, "Distance");
            double speed = readRuntimeDouble(car, "Speed");
            double midpoint = inferMidpoint ? bogeyMidpoint(car, distance) : distance;
            double floor = readRuntimeDouble(car, "FloorOffset");
            var endpoints = new ArrayList<CouplingEndpoint>(2);
            for (var endpoint : records(car, "Endpoints")) {
                endpoints.add(readEndpoint((CompoundTag) endpoint, floor, version));
            }
            result.add(new RuntimeCarriageEntry(id, distance, midpoint, speed, List.copyOf(endpoints)));
        }
        return List.copyOf(result);
    }

    private static double bogeyMidpoint(CompoundTag car, double distance) {
        var bogeys = records(car, "Bogeys");
        if (bogeys.isEmpty()) return distance;
        double sum = 0;
        for (var tag : bogeys) {
            var bogey = (CompoundTag) tag;
            sum += readRuntimeDouble(bogey, "Offset") + readRuntimeDouble(compound(bogey, "TrackPivot"), "Z");
        }
        double midpoint = distance + sum / bogeys.size();
        if (!Double.isFinite(midpoint)) throw new IllegalArgumentException("Non-finite legacy bogey midpoint");
        return midpoint;
    }

    private static List<CouplingConnection> readConnections(ListTag entries) {
        var result = new ArrayList<CouplingConnection>(entries.size());
        for (var tag : entries) {
            var edge = (CompoundTag) tag;
            result.add(new CouplingConnection(requiredId(edge, "First"), requiredId(edge, "Second")));
        }
        return List.copyOf(result);
    }

    private static Set<UUID> readDerailed(CompoundTag motion) {
        Set<UUID> ids = new HashSet<>();
        for (var tag : records(motion, "DerailedCarriages")) {
            UUID id = requiredId((CompoundTag) tag, "Carriage");
            if (!ids.add(id)) throw new IllegalArgumentException("Duplicate derailed carriage " + id);
        }
        return Set.copyOf(ids);
    }

    private static List<LegacyCabModule> readCabs(CompoundTag motion) {
        String key = motion.contains("CabModules") ? "CabModules" : "AutomaticCabs";
        var entries = records(motion, key);
        if (entries.isEmpty()) return List.of();
        record Location(UUID car, BlockPos pos) {}
        var loaded = new HashSet<Location>();
        var result = new ArrayList<LegacyCabModule>(entries.size());
        for (var tag : entries) {
            var cab = (CompoundTag) tag;
            UUID id = requiredId(cab, "Carriage");
            BlockPos pos = requiredPosition(cab, "Position");
            if (!loaded.add(new Location(id, pos))) throw new IllegalArgumentException("Duplicate cab in " + id + " at " + pos);
            result.add(new LegacyCabModule(id, pos, copyOptional(cab, "Controls"), copyOptional(cab, "TimetableExecution"),
                    Math.max(0L, cab.getLong("InputSequence"))));
        }
        return List.copyOf(result);
    }

    private static List<UUID> readIds(ListTag entries) {
        var ids = new ArrayList<UUID>(entries.size());
        for (var tag : entries) ids.add(requiredId((CompoundTag) tag, "Id"));
        return List.copyOf(ids);
    }

    private static UUID requiredId(CompoundTag tag, String key) {
        if (!tag.hasUUID(key)) throw new IllegalArgumentException("Missing legacy UUID " + key);
        return tag.getUUID(key);
    }

    static ListTag records(CompoundTag tag, String key) {
        Tag value = tag.get(key);
        if (value == null) return new ListTag();
        if (value instanceof ListTag list && (list.isEmpty() || list.get(0) instanceof CompoundTag)) return list;
        throw new IllegalArgumentException("Invalid legacy list " + key);
    }

    private static CompoundTag compound(CompoundTag tag, String key) {
        Tag value = tag.get(key);
        if (value == null) return new CompoundTag();
        if (value instanceof CompoundTag nested) return nested;
        throw new IllegalArgumentException("Invalid legacy compound " + key);
    }

    private static CompoundTag copyOptional(CompoundTag tag, String key) {
        return tag.contains(key) ? compound(tag, key).copy() : null;
    }

    private static CouplingEndpoint readEndpoint(CompoundTag tag, double floorOffset, int version) {
        String model = tag.contains("Model") ? tag.getString("Model") : CouplingEndpoint.DEFAULT_MODEL;
        CompoundTag axis = tag.getCompound(tag.contains("Axis", Tag.TAG_COMPOUND) ? "Axis" : "Pivot");
        CouplerAdapter adapter = null;
        if (tag.contains("Adapter", Tag.TAG_COMPOUND)) {
            CompoundTag data = tag.getCompound("Adapter");
            ListTag layers = records(data, "Layers");
            List<CouplerAdapter> parts = new ArrayList<>();
            if (layers.isEmpty()) parts.add(readAdapter(data));
            else for (Tag layer : layers) parts.add(readAdapter((CompoundTag) layer));
            adapter = CouplerAdapter.stack(model, parts);
        }
        Point3 cell = point(tag.getCompound("Block"));
        Point3 up = new Point3(0, floorOffset, 0);
        var centerAxis = new CouplingEndpoint.Axis(readRuntimeDouble(axis, "X"), readRuntimeDouble(axis, "Z"));
        var complete = point(tag.getCompound("Complete")).plus(up);
        CouplingEndpoint.Visual visual = null;
        if (tag.contains("Visual", Tag.TAG_COMPOUND)) {
            var v = tag.getCompound("Visual");
            var origin = version < 11 ? centerAxis.atHeight(complete.y()) : point(v.getCompound("Origin"));
            visual = new CouplingEndpoint.Visual(CouplingFacing.valueOf(v.getString("Facing")),
                    renderState(v.getCompound("Fixed")), renderState(v.getCompound("ShiftedFixed")),
                    v.contains("Moving") ? renderState(v.getCompound("Moving")) : null, origin,
                    point(v.getCompound("Offset")));
        }
        return new CouplingEndpoint(requiredId(tag, "Id"), cell,
                CouplingFacing.valueOf(tag.getString("Facing")),
                centerAxis, point(tag.getCompound("Start")).plus(up), complete,
                CouplingKind.valueOf(tag.getString("Kind")),
                tag.contains("MaxExtension") ? readRuntimeDouble(tag, "MaxExtension") : CouplingEndpoint.DEFAULT_MAX_EXTENSION,
                model, adapter, visual);
    }

    private static CouplingEndpoint.RenderState renderState(CompoundTag tag) {
        return new CouplingEndpoint.RenderState(tag.getString("Block"), properties(tag));
    }

    private static Map<String, String> properties(CompoundTag state) {
        var props = state.getCompound("Properties");
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : props.getAllKeys()) values.put(key, props.getString(key));
        return values;
    }

    private static RawBlock readBlock(CompoundTag tag, BlockPos pos, RawBlock previous) {
        var state = tag.getCompound("State");
        String name = state.getString("Name");
        if (name.isBlank()) return null;
        CompoundTag entity = tag.contains("BlockEntity", Tag.TAG_COMPOUND) ? tag.getCompound("BlockEntity").copy()
                : previous != null && name.equals(previous.blockName()) ? previous.blockEntityTag() : null;
        return new RawBlock(pos, name, properties(state), entity);
    }

    private static CouplerAdapter readAdapter(CompoundTag tag) {
        double thickness = readRuntimeDouble(tag, "Thickness");
        return new CouplerAdapter(tag.getString("Item"), tag.getString("FirstModel"), tag.getString("SecondModel"),
                thickness, tag.contains("Offset", Tag.TAG_COMPOUND)
                        ? point(tag.getCompound("Offset")) : new Point3(0, 0, -thickness));
    }

    private static Point3 point(CompoundTag tag) {
        return new Point3(readRuntimeDouble(tag, "X"), readRuntimeDouble(tag, "Y"), readRuntimeDouble(tag, "Z"));
    }

    /**
     * Reads legacy {@code HeXieMotion.Runtime} doubles: Version 2+ stores exact IEEE-754 bits as
     * {@code TAG_LONG} ({@code Double.doubleToRawLongBits}), whereas V1 / {@code Route.Origin} may use
     * standard {@code TAG_DOUBLE}. Calling {@code CompoundTag.getDouble()} on a {@code TAG_LONG} casts
     * the raw 64-bit pattern to {@code ±4.6e18}!
     */
    static double readRuntimeDouble(CompoundTag tag, String key) {
        if (tag == null || !tag.contains(key)) return 0.0;
        if (!tag.contains(key, Tag.TAG_ANY_NUMERIC)) throw new IllegalArgumentException("Invalid legacy motion number " + key);
        double val = tag.contains(key, Tag.TAG_LONG) ? Double.longBitsToDouble(tag.getLong(key)) : tag.getDouble(key);
        if (!Double.isFinite(val)) throw new IllegalArgumentException("Non-finite legacy motion field " + key);
        return val;
    }

    /** Parses legacy {@code HexieStickers} list tags into native {@link StickerAttachmentPayload}s. */
    public static List<StickerAttachmentPayload> readStickers(CompoundTag parent) {
        if (parent == null || !parent.contains(HEXIE_STICKERS_KEY, Tag.TAG_LIST)) {
            return List.of();
        }
        ListTag list = parent.getList(HEXIE_STICKERS_KEY, Tag.TAG_COMPOUND);
        if (list.isEmpty()) {
            return List.of();
        }
        List<StickerAttachmentPayload> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            try {
                out.add(StickerNbtCodec.loadAttachmentPayload(list.getCompound(i)));
            } catch (Exception ex) {
                LOGGER.debug("[HeXie Create Migrate] Skipped malformed legacy sticker entry", ex);
            }
        }
        return out;
    }

    /** Applies legacy {@code WorkingState.ChangedBlocks} overrides onto snapshot blocks. */
    public static Map<BlockPos, RawBlock> applyWorkingStateChanges(List<RawBlock> baseBlocks, CompoundTag workingState) {
        Map<BlockPos, RawBlock> byPos = new LinkedHashMap<>();
        for (var block : baseBlocks) byPos.put(block.localPos(), block);
        if (workingState == null) return byPos;
        for (var value : records(workingState, "ChangedBlocks")) {
            var item = (CompoundTag) value;
            BlockPos pos = requiredPosition(item, "Pos");
            RawBlock changed = readBlock(item, pos, byPos.get(pos));
            if (changed != null) byPos.put(pos, changed);
        }
        for (var value : records(workingState, "Actors")) {
            var actor = (CompoundTag) value;
            if (!actor.contains("BlockEntity", Tag.TAG_COMPOUND)) continue;
            BlockPos pos = requiredPosition(actor, "Pos");
            var current = byPos.get(pos);
            if (current != null) {
                byPos.put(pos, new RawBlock(pos, current.blockName(), current.properties(), actor.getCompound("BlockEntity").copy()));
            }
        }
        return byPos;
    }

    private static CompoundTag readSavedDataTag(Path file) {
        try {
            CompoundTag wrapper = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            if (wrapper.contains("data", Tag.TAG_COMPOUND)) {
                return wrapper.getCompound("data");
            }
            return wrapper;
        } catch (IOException ex) {
            LOGGER.warn("[HeXie Create Migrate] Could not read legacy NBT file {}", file, ex);
            return null;
        }
    }

    private static BlockPos readIntArrayPos(CompoundTag tag, String key) {
        return position(tag.getIntArray(key), BlockPos.ZERO);
    }

    private static BlockPos position(int[] pos, BlockPos fallback) {
        return pos.length == 3 ? new BlockPos(pos[0], pos[1], pos[2]) : fallback;
    }

    private static BlockPos readPosFlexible(CompoundTag tag, String key, BlockPos fallback) {
        if (tag.contains(key, Tag.TAG_LONG)) return BlockPos.of(tag.getLong(key));
        if (tag.get(key) instanceof CompoundTag pos) {
            if (fallback == null && (!pos.contains("X", Tag.TAG_ANY_NUMERIC)
                    || !pos.contains("Y", Tag.TAG_ANY_NUMERIC) || !pos.contains("Z", Tag.TAG_ANY_NUMERIC))) return null;
            return new BlockPos(pos.getInt("X"), pos.getInt("Y"), pos.getInt("Z"));
        }
        return position(tag.getIntArray(key), fallback);
    }

    private static BlockPos requiredPosition(CompoundTag tag, String key) {
        BlockPos pos = readPosFlexible(tag, key, null);
        if (pos == null) throw new IllegalArgumentException("Invalid legacy position " + key);
        return pos;
    }
}
