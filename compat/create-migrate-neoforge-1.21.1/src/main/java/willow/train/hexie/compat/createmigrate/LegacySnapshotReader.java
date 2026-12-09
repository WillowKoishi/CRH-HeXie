package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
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
    public static final String CREATE_TRACKS_FILE_NAME = "create_tracks.dat";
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

    public record RuntimeCarriageEntry(
            UUID carriageId,
            double distance) {}

    public record LegacyCabModule(
            UUID carriageId,
            BlockPos localPos,
            CompoundTag controlsTag,
            CompoundTag timetableExecutionTag) {}

    public record CreateTrainLegacyLink(
            UUID createTrainId,
            UUID assemblyId,
            UUID motionOwnerId,
            String motionDimension,
            List<UUID> carriageIds,
            Map<UUID, CarriageSourceInfo> carriageSources,
            List<RuntimeCarriageEntry> runtimeCarriages,
            List<LegacyCabModule> cabModules,
            String waitingStationId,
            String waitingStationName) {}

    private LegacySnapshotReader() {}

    /** Reads {@code hexie_carriage_snapshots.dat} for every loaded server dimension. */
    public static Map<String, DimensionSnapshots> readAllDimensionSnapshots(MinecraftServer server) {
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
            DimensionSnapshots parsed = readSnapshotFile(snapshotFile, dimId);
            if (!parsed.isEmpty()) {
                result.put(dimId, parsed);
            }
        }
        return result;
    }

    /** Reads a single {@code hexie_carriage_snapshots.dat} file. */
    public static DimensionSnapshots readSnapshotFile(Path file, String fallbackDimensionId) {
        Map<UUID, SnapshotCarriage> carriages = new LinkedHashMap<>();
        Map<UUID, SnapshotAssembly> assemblies = new LinkedHashMap<>();
        CompoundTag root = readSavedDataTag(file);
        if (root == null) {
            return new DimensionSnapshots(fallbackDimensionId, carriages, assemblies);
        }

        String dimId = root.contains("Dimension", Tag.TAG_STRING)
                ? root.getString("Dimension")
                : fallbackDimensionId;

        if (root.contains("Carriages", Tag.TAG_LIST)) {
            ListTag list = root.getList("Carriages", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                SnapshotCarriage parsed = parseSnapshotCarriage(list.getCompound(i), dimId);
                if (parsed != null) {
                    carriages.put(parsed.id(), parsed);
                }
            }
        }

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
                if (!refs.isEmpty()) {
                    assemblies.put(assemblyId, new SnapshotAssembly(assemblyId, owner, dimId, station, forward, List.copyOf(refs)));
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

    /**
     * Reads legacy {@code CompatibilityTrain} metadata ({@code HeXieAssembly}, {@code HeXieCarriages})
     * directly from {@code <world>/data/create_tracks.dat} (read-only), since Create's stock
     * {@code Train.read()} strips unknown custom keys in memory.
     */
    public static Map<UUID, CreateTrainLegacyLink> readCreateTrainLinks(MinecraftServer server) {
        Map<UUID, CreateTrainLegacyLink> links = new LinkedHashMap<>();
        if (server == null) {
            return links;
        }
        Path tracksFile = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(CREATE_TRACKS_FILE_NAME);
        if (!Files.isRegularFile(tracksFile)) {
            return links;
        }
        CompoundTag root = readSavedDataTag(tracksFile);
        if (root == null || !root.contains("Trains", Tag.TAG_LIST)) {
            return links;
        }
        ListTag trains = root.getList("Trains", Tag.TAG_COMPOUND);
        for (int i = 0; i < trains.size(); i++) {
            CompoundTag trainTag = trains.getCompound(i);
            if (!trainTag.hasUUID("Id")) {
                continue;
            }
            boolean hasAssembly = trainTag.hasUUID("HeXieAssembly");
            boolean hasCarriages = trainTag.contains("HeXieCarriages", Tag.TAG_LIST);
            if (!hasAssembly && !hasCarriages) {
                continue;
            }
            UUID trainId = trainTag.getUUID("Id");
            UUID assemblyId = hasAssembly ? trainTag.getUUID("HeXieAssembly") : null;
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
            List<LegacyCabModule> cabModules = new ArrayList<>();
            String waitingStationId = trainTag.hasUUID("HeXieAwaitingDeparture")
                    ? trainTag.getUUID("HeXieAwaitingDeparture").toString()
                    : "";
            String waitingStationName = trainTag.contains("HeXieWaitingStationName", Tag.TAG_STRING)
                    ? trainTag.getString("HeXieWaitingStationName")
                    : "";
            if (trainTag.contains("HeXieMotion", Tag.TAG_COMPOUND)) {
                CompoundTag motionTag = trainTag.getCompound("HeXieMotion");
                Direction fallbackForward = Direction.byName(motionTag.getString("Forward"));
                if (fallbackForward == null || fallbackForward.getAxis() == Direction.Axis.Y) {
                    fallbackForward = Direction.NORTH;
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
                        if (modelFwd == null || modelFwd.getAxis() == Direction.Axis.Y) {
                            modelFwd = fwd;
                        }
                        sources.put(cid, new CarriageSourceInfo(cid, srcAsm, fwd, modelFwd));
                    }
                }
                if (motionTag.contains("Runtime", Tag.TAG_COMPOUND)) {
                    CompoundTag rtTag = motionTag.getCompound("Runtime");
                    if (rtTag.contains("Carriages", Tag.TAG_LIST)) {
                        ListTag rcList = rtTag.getList("Carriages", Tag.TAG_COMPOUND);
                        for (int j = 0; j < rcList.size(); j++) {
                            CompoundTag rc = rcList.getCompound(j);
                            if (rc.hasUUID("Id")) {
                                runtimeCars.add(new RuntimeCarriageEntry(rc.getUUID("Id"), rc.getDouble("Distance")));
                            }
                        }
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
                        cabModules.add(new LegacyCabModule(cabCarId, cabPos, controls, timetableExec));
                    }
                }
            }
            links.put(trainId, new CreateTrainLegacyLink(
                    trainId, assemblyId, motionOwnerId, motionDim,
                    List.copyOf(carriageIds), Map.copyOf(sources), List.copyOf(runtimeCars),
                    List.copyOf(cabModules), waitingStationId, waitingStationName));
        }
        return links;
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
                CompoundTag beTag = item.contains("BlockEntity", Tag.TAG_COMPOUND)
                        ? item.getCompound("BlockEntity").copy()
                        : (byPos.containsKey(pos) ? byPos.get(pos).blockEntityTag() : null);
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
