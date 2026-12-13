package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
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

    public record LegacyRouteNode(
            int x,
            int y,
            int z,
            int yOffsetPixels) {}

    public record LegacySavedRoute(
            String dimensionId,
            double originDistance,
            List<LegacyRouteNode> nodes) {}

    public record SavedBodyPose(
            double x,
            double y,
            double z,
            double yaw,
            double pitch,
            double roll) {}

    public record RuntimeCarriageEntry(
            UUID carriageId,
            double distance,
            double meanBogeyRouteOffset,
            double solvedBogeyMidDistance,
            boolean hasSolvedBogeyMidDistance,
            double minBogeyDistance,
            double maxBogeyDistance,
            double savedSpeedMps,
            SavedBodyPose savedBodyPose,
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
            Set<UUID> derailedCarriages,
            List<LegacyCabModule> cabModules) {}

    private LegacySnapshotReader() {}

    /** Only deserialize bodies referenced by a currently pending CompatibilityTrain. */
    static Map<String, DimensionSnapshots> readManagedSnapshots(MinecraftServer server, LegacyTrainInbox inbox) {
        Set<UUID> ids = new HashSet<>();
        Set<UUID> fallbackAssemblies = new HashSet<>();
        for (var group : inbox.groups().values()) {
            for (var train : group) {
                if (!train.contains("HeXieCarriages")) fallbackAssemblies.add(train.getUUID("HeXieAssembly"));
                for (Tag entry : train.getList("HeXieCarriages", Tag.TAG_COMPOUND)) {
                    if (((CompoundTag) entry).hasUUID("Id")) ids.add(((CompoundTag) entry).getUUID("Id"));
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

        if (root.contains("Assemblies", Tag.TAG_LIST)) {
            ListTag list = root.getList("Assemblies", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag tag = list.getCompound(i);
                if (!tag.hasUUID("Id")) {
                    continue;
                }
                UUID assemblyId = tag.getUUID("Id");
                UUID owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : new UUID(0L, 0L);
                BlockPos station = readIntArrayPos(tag, "Station");
                Direction forward = Direction.byName(tag.getString("Forward"));
                if (forward == null || forward.getAxis() == Direction.Axis.Y) {
                    forward = Direction.NORTH;
                }
                List<UUID> refs = new ArrayList<>();
                if (tag.contains("Carriages", Tag.TAG_LIST)) {
                    ListTag refList = tag.getList("Carriages", Tag.TAG_COMPOUND);
                    for (int j = 0; j < refList.size(); j++) {
                        CompoundTag ref = refList.getCompound(j);
                        if (ref.hasUUID("Id")) {
                            refs.add(ref.getUUID("Id"));
                        }
                    }
                }
                if (fallbackAssemblies.contains(assemblyId)) ids.addAll(refs);
                if (refs.stream().anyMatch(ids::contains)) {
                    assemblies.put(assemblyId, new SnapshotAssembly(assemblyId, owner, dimId, station, forward, List.copyOf(refs)));
                }
            }
        }

        if (root.contains("Carriages", Tag.TAG_LIST)) {
            ListTag list = root.getList("Carriages", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag tag = list.getCompound(i);
                if (!tag.hasUUID("Id") || !ids.contains(tag.getUUID("Id"))) continue;
                SnapshotCarriage parsed = parseSnapshotCarriage(tag, dimId);
                if (parsed != null) {
                    carriages.put(parsed.id(), parsed);
                }
            }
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

        List<RawBlock> blocks = new ArrayList<>();
        ListTag blockList = tag.getList("Blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < blockList.size(); i++) {
            CompoundTag bt = blockList.getCompound(i);
            BlockPos pos = readPosFlexible(bt, "Pos");
            CompoundTag stateTag = bt.getCompound("State");
            String name = stateTag.getString("Name");
            if (name.isBlank()) {
                continue;
            }
            Map<String, String> props = new LinkedHashMap<>();
            if (stateTag.contains("Properties", Tag.TAG_COMPOUND)) {
                CompoundTag propTag = stateTag.getCompound("Properties");
                for (String key : propTag.getAllKeys()) {
                    props.put(key, propTag.getString(key));
                }
            }
            CompoundTag beTag = bt.contains("BlockEntity", Tag.TAG_COMPOUND)
                    ? bt.getCompound("BlockEntity").copy()
                    : null;
            blocks.add(new RawBlock(pos, name, props, beTag));
        }

        List<BlockPos> supports = new ArrayList<>();
        if (tag.contains("Supports", Tag.TAG_LIST)) {
            ListTag supList = tag.getList("Supports", Tag.TAG_COMPOUND);
            for (int i = 0; i < supList.size(); i++) {
                supports.add(readPosFlexible(supList.getCompound(i), "Pos"));
            }
        }
        return new SnapshotCarriage(id, dimId, origin, List.copyOf(blocks), List.copyOf(supports));
    }

    public static CreateTrainLegacyLink readTrain(CompoundTag trainTag) {
        if (!LegacyTrainInbox.managed(trainTag)) throw new IllegalArgumentException("Not a managed train");
        boolean hasCarriages = trainTag.contains("HeXieCarriages", Tag.TAG_LIST);
        UUID trainId = trainTag.getUUID("Id");
        UUID assemblyId = trainTag.getUUID("HeXieAssembly");
        UUID motionOwnerId = trainTag.hasUUID("HeXieMotionOwner") ? trainTag.getUUID("HeXieMotionOwner") : trainId;
        String motionDim = trainTag.contains("HeXieMotionDimension", Tag.TAG_STRING)
                ? trainTag.getString("HeXieMotionDimension")
                : null;
        List<UUID> carriageIds = new ArrayList<>();
        if (hasCarriages) {
            ListTag carList = trainTag.getList("HeXieCarriages", Tag.TAG_COMPOUND);
            for (int j = 0; j < carList.size(); j++) {
                CompoundTag entry = carList.getCompound(j);
                if (entry.hasUUID("Id")) {
                    carriageIds.add(entry.getUUID("Id"));
                }
            }
        }
        Map<UUID, CarriageSourceInfo> sources = new LinkedHashMap<>();
        List<RuntimeCarriageEntry> runtimeCars = new ArrayList<>();
        List<CouplingConnection> connections = new ArrayList<>();
        boolean explicitConnections = false;
        LegacySavedRoute savedRoute = null;
        Set<UUID> derailedCarriages = new HashSet<>();
        List<LegacyCabModule> cabModules = new ArrayList<>();
        if (trainTag.contains("HeXieMotion", Tag.TAG_COMPOUND)) {
            CompoundTag motionTag = trainTag.getCompound("HeXieMotion");
            Direction fallbackForward = Direction.byName(motionTag.getString("Forward"));
            if (fallbackForward == null || fallbackForward.getAxis() == Direction.Axis.Y) {
                fallbackForward = Direction.NORTH;
            }
            if (motionTag.contains("Route", Tag.TAG_COMPOUND)) {
                CompoundTag routeTag = motionTag.getCompound("Route");
                String routeDim = routeTag.contains("Dimension", Tag.TAG_STRING)
                        ? routeTag.getString("Dimension")
                        : motionDim;
                double originDist = readRuntimeDouble(routeTag, "Origin");
                List<LegacyRouteNode> routeNodes = new ArrayList<>();
                if (routeTag.contains("Nodes", Tag.TAG_LIST)) {
                    ListTag nodeList = routeTag.getList("Nodes", Tag.TAG_COMPOUND);
                    for (int j = 0; j < nodeList.size(); j++) {
                        CompoundTag nt = nodeList.getCompound(j);
                        BlockPos np = nt.contains("Pos")
                                ? readPosFlexible(nt, "Pos")
                                : new BlockPos(nt.getInt("X"), nt.getInt("Y"), nt.getInt("Z"));
                        int yo = nt.getInt("YO");
                        routeNodes.add(new LegacyRouteNode(np.getX(), np.getY(), np.getZ(), yo));
                    }
                }
                if (routeNodes.size() >= 2) {
                    savedRoute = new LegacySavedRoute(routeDim, originDist, List.copyOf(routeNodes));
                }
            }
            if (motionTag.contains("CarriageSources", Tag.TAG_LIST)) {
                ListTag srcList = motionTag.getList("CarriageSources", Tag.TAG_COMPOUND);
                for (int j = 0; j < srcList.size(); j++) {
                    CompoundTag s = srcList.getCompound(j);
                    if (!s.hasUUID("Carriage")) {
                        continue;
                    }
                    UUID cid = s.getUUID("Carriage");
                    UUID srcAsm = s.hasUUID("Assembly") ? s.getUUID("Assembly") : assemblyId;
                    Direction fwd = Direction.byName(s.getString("Forward"));
                    if (fwd == null || fwd.getAxis() == Direction.Axis.Y) {
                        fwd = fallbackForward;
                    }
                    Direction modelFwd = Direction.byName(s.getString("ModelForward"));
                    if (modelFwd != null && modelFwd.getAxis() == Direction.Axis.Y) {
                        modelFwd = null;
                    }
                    sources.put(cid, new CarriageSourceInfo(cid, srcAsm, fwd, modelFwd));
                }
            }
            for (var value : motionTag.getList("DerailedCarriages", Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) value;
                if (!entry.hasUUID("Carriage")) throw new IllegalArgumentException("Missing derailed carriage ID");
                derailedCarriages.add(entry.getUUID("Carriage"));
            }
            if (motionTag.contains("Runtime", Tag.TAG_COMPOUND)) {
                CompoundTag rtTag = motionTag.getCompound("Runtime");
                Map<UUID, Double> solvedBogeyDist = new LinkedHashMap<>();
                Map<UUID, SavedBodyPose> savedBodies = new LinkedHashMap<>();
                if (rtTag.contains("Placement", Tag.TAG_COMPOUND)) {
                    CompoundTag placementTag = rtTag.getCompound("Placement");
                    if (placementTag.contains("Bodies", Tag.TAG_LIST)) {
                        ListTag bodyList = placementTag.getList("Bodies", Tag.TAG_COMPOUND);
                        for (int j = 0; j < bodyList.size(); j++) {
                            CompoundTag bd = bodyList.getCompound(j);
                            if (bd.hasUUID("Id") && bd.contains("Position", Tag.TAG_COMPOUND)) {
                                CompoundTag pt = bd.getCompound("Position");
                                double px = readRuntimeDouble(pt, "X");
                                double py = readRuntimeDouble(pt, "Y");
                                double pz = readRuntimeDouble(pt, "Z");
                                double yaw = readRuntimeDouble(bd, "Yaw");
                                double pitch = readRuntimeDouble(bd, "Pitch");
                                double roll = readRuntimeDouble(bd, "Roll");
                                if (Double.isFinite(px) && Double.isFinite(py) && Double.isFinite(pz)
                                        && Double.isFinite(yaw) && Double.isFinite(pitch) && Double.isFinite(roll)) {
                                    savedBodies.put(bd.getUUID("Id"), new SavedBodyPose(px, py, pz, yaw, pitch, roll));
                                }
                            }
                        }
                    }
                    if (placementTag.contains("Bogeys", Tag.TAG_LIST)) {
                        ListTag pbList = placementTag.getList("Bogeys", Tag.TAG_COMPOUND);
                        for (int j = 0; j < pbList.size(); j++) {
                            CompoundTag pb = pbList.getCompound(j);
                            if (pb.hasUUID("Id") && pb.contains("Distance")) {
                                double d = readRuntimeDouble(pb, "Distance");
                                if (Double.isFinite(d)) {
                                    solvedBogeyDist.put(pb.getUUID("Id"), d);
                                }
                            }
                        }
                    }
                }
                if (rtTag.contains("Carriages", Tag.TAG_LIST)) {
                    ListTag rcList = rtTag.getList("Carriages", Tag.TAG_COMPOUND);
                    for (int j = 0; j < rcList.size(); j++) {
                        CompoundTag rc = rcList.getCompound(j);
                        if (rc.hasUUID("Id")) {
                            UUID carUuid = rc.getUUID("Id");
                            double carDist = readRuntimeDouble(rc, "Distance");
                            double carSpeed = readRuntimeDouble(rc, "Speed");
                            if (!Double.isFinite(carSpeed)) carSpeed = 0.0;
                            double sumOff = 0.0;
                            int offCount = 0;
                            double sumSolved = 0.0;
                            int solvedCount = 0;
                            double minB = Double.POSITIVE_INFINITY;
                            double maxB = Double.NEGATIVE_INFINITY;
                            if (rc.contains("Bogeys", Tag.TAG_LIST)) {
                                ListTag bList = rc.getList("Bogeys", Tag.TAG_COMPOUND);
                                for (int k = 0; k < bList.size(); k++) {
                                    CompoundTag bt = bList.getCompound(k);
                                    double bOff = readRuntimeDouble(bt, "Offset");
                                    if (bt.contains("TrackPivot", Tag.TAG_COMPOUND)) {
                                        bOff += readRuntimeDouble(bt.getCompound("TrackPivot"), "Z");
                                    }
                                    if (Double.isFinite(bOff)) {
                                        sumOff += bOff;
                                        offCount++;
                                    }
                                    Double sd = bt.hasUUID("Id") ? solvedBogeyDist.get(bt.getUUID("Id")) : null;
                                    double effectiveDist = sd != null ? sd : (carDist + bOff);
                                    if (sd != null) {
                                        sumSolved += sd;
                                        solvedCount++;
                                    }
                                    if (Double.isFinite(effectiveDist)) {
                                        minB = Math.min(minB, effectiveDist);
                                        maxB = Math.max(maxB, effectiveDist);
                                    }
                                }
                            }
                            List<CouplingEndpoint> endpoints = new ArrayList<>();
                            for (Tag endpoint : rc.getList("Endpoints", Tag.TAG_COMPOUND)) {
                                endpoints.add(readEndpoint((CompoundTag) endpoint));
                            }
                            double meanOff = offCount > 0 ? (sumOff / offCount) : 0.0;
                            boolean hasSolved = solvedCount > 0;
                            double solvedMid = hasSolved ? (sumSolved / solvedCount) : (carDist + meanOff);
                            if (!Double.isFinite(minB)) minB = carDist;
                            if (!Double.isFinite(maxB)) maxB = carDist;
                            runtimeCars.add(new RuntimeCarriageEntry(
                                    carUuid, carDist, meanOff, solvedMid, hasSolved, minB, maxB,
                                    carSpeed, savedBodies.get(carUuid), List.copyOf(endpoints)));
                        }
                    }
                }
                explicitConnections = rtTag.contains("Connections", Tag.TAG_LIST);
                for (Tag entry : rtTag.getList("Connections", Tag.TAG_COMPOUND)) {
                    CompoundTag connection = (CompoundTag) entry;
                    connections.add(new CouplingConnection(connection.getUUID("First"), connection.getUUID("Second")));
                }
            }
            String cabKey = motionTag.contains("CabModules", Tag.TAG_LIST)
                    ? "CabModules"
                    : (motionTag.contains("AutomaticCabs", Tag.TAG_LIST) ? "AutomaticCabs" : null);
            if (cabKey != null) {
                ListTag cabList = motionTag.getList(cabKey, Tag.TAG_COMPOUND);
                for (int j = 0; j < cabList.size(); j++) {
                    CompoundTag cab = cabList.getCompound(j);
                    if (!cab.hasUUID("Carriage") || !cab.contains("Position")) {
                        continue;
                    }
                    UUID cabCarId = cab.getUUID("Carriage");
                    BlockPos cabPos = readPosFlexible(cab, "Position");
                    CompoundTag controls = cab.contains("Controls", Tag.TAG_COMPOUND)
                            ? cab.getCompound("Controls").copy()
                            : null;
                    CompoundTag timetableExec = cab.contains("TimetableExecution", Tag.TAG_COMPOUND)
                            ? cab.getCompound("TimetableExecution").copy()
                            : null;
                    long inputSeq = cab.contains("InputSequence", Tag.TAG_ANY_NUMERIC)
                            ? Math.max(0L, cab.getLong("InputSequence"))
                            : 0L;
                    cabModules.add(new LegacyCabModule(cabCarId, cabPos, controls, timetableExec, inputSeq));
                }
            }
        }
        return new CreateTrainLegacyLink(
                trainId, assemblyId, motionOwnerId, motionDim,
                List.copyOf(carriageIds), Map.copyOf(sources), List.copyOf(runtimeCars),
                List.copyOf(connections), explicitConnections, trainTag.getBoolean("HeXieNativeWheelOrder"),
                savedRoute, Set.copyOf(derailedCarriages),
                List.copyOf(cabModules));
    }

    // Legacy motion saves use canonical cell coordinates relative to the snapshot origin.
    // Re-centering belongs to the carriage, after its blocks have been rotated.
    private static CouplingEndpoint readEndpoint(CompoundTag tag) {
        String model = tag.getString("Model");
        CompoundTag axis = tag.getCompound("Axis");
        CouplerAdapter adapter = null;
        if (tag.contains("Adapter", Tag.TAG_COMPOUND)) {
            CompoundTag data = tag.getCompound("Adapter");
            ListTag layers = data.getList("Layers", Tag.TAG_COMPOUND);
            List<CouplerAdapter> parts = new ArrayList<>();
            if (layers.isEmpty()) parts.add(readAdapter(data));
            else for (Tag layer : layers) parts.add(readAdapter((CompoundTag) layer));
            adapter = CouplerAdapter.stack(model, parts);
        }
        Point3 cell = point(tag.getCompound("Block"));
        return new CouplingEndpoint(tag.getUUID("Id"), cell.plus(new Point3(.5, .5, .5)),
                CouplingFacing.valueOf(tag.getString("Facing")),
                new CouplingEndpoint.Axis(readRuntimeDouble(axis, "X"), readRuntimeDouble(axis, "Z")),
                point(tag.getCompound("Start")), point(tag.getCompound("Complete")),
                CouplingKind.valueOf(tag.getString("Kind")),
                tag.contains("MaxExtension") ? readRuntimeDouble(tag, "MaxExtension") : CouplingEndpoint.DEFAULT_MAX_EXTENSION,
                model, adapter);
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
    private static double readRuntimeDouble(CompoundTag tag, String key) {
        if (tag == null || !tag.contains(key)) {
            return 0.0;
        }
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
        for (RawBlock rb : baseBlocks) {
            byPos.put(rb.localPos(), rb);
        }
        if (workingState == null) {
            return byPos;
        }
        if (workingState.contains("ChangedBlocks", Tag.TAG_LIST)) {
            ListTag changed = workingState.getList("ChangedBlocks", Tag.TAG_COMPOUND);
            for (int i = 0; i < changed.size(); i++) {
                CompoundTag item = changed.getCompound(i);
                BlockPos pos = readPosFlexible(item, "Pos");
                CompoundTag stateTag = item.getCompound("State");
                String name = stateTag.getString("Name");
                if (name.isBlank()) {
                    continue;
                }
                Map<String, String> props = new LinkedHashMap<>();
                if (stateTag.contains("Properties", Tag.TAG_COMPOUND)) {
                    CompoundTag propTag = stateTag.getCompound("Properties");
                    for (String k : propTag.getAllKeys()) {
                        props.put(k, propTag.getString(k));
                    }
                }
                RawBlock prevBlock = byPos.get(pos);
                CompoundTag beTag = item.contains("BlockEntity", Tag.TAG_COMPOUND)
                        ? item.getCompound("BlockEntity").copy()
                        : (prevBlock != null && name.equals(prevBlock.blockName()) ? prevBlock.blockEntityTag() : null);
                byPos.put(pos, new RawBlock(pos, name, props, beTag));
            }
        }
        if (workingState.contains("Actors", Tag.TAG_LIST)) {
            ListTag actors = workingState.getList("Actors", Tag.TAG_COMPOUND);
            for (int i = 0; i < actors.size(); i++) {
                CompoundTag actor = actors.getCompound(i);
                if (!actor.contains("BlockEntity", Tag.TAG_COMPOUND)) {
                    continue;
                }
                BlockPos pos = readPosFlexible(actor, "Pos");
                RawBlock existing = byPos.get(pos);
                if (existing != null) {
                    byPos.put(pos, new RawBlock(
                            existing.localPos(),
                            existing.blockName(),
                            existing.properties(),
                            actor.getCompound("BlockEntity").copy()));
                }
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
        if (tag.contains(key, Tag.TAG_INT_ARRAY)) {
            int[] arr = tag.getIntArray(key);
            if (arr.length == 3) {
                return new BlockPos(arr[0], arr[1], arr[2]);
            }
        }
        return BlockPos.ZERO;
    }

    private static BlockPos readPosFlexible(CompoundTag tag, String key) {
        if (tag.contains(key, Tag.TAG_INT_ARRAY)) {
            int[] arr = tag.getIntArray(key);
            if (arr.length == 3) {
                return new BlockPos(arr[0], arr[1], arr[2]);
            }
        }
        if (tag.contains(key, Tag.TAG_COMPOUND)) {
            CompoundTag c = tag.getCompound(key);
            return new BlockPos(c.getInt("X"), c.getInt("Y"), c.getInt("Z"));
        }
        if (tag.contains(key, Tag.TAG_LONG)) {
            return BlockPos.of(tag.getLong(key));
        }
        return BlockPos.ZERO;
    }
}
