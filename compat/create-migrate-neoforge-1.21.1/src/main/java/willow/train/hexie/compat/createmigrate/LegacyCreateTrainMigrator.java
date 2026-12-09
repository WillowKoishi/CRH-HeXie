package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.MissingBlockMigration;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.CarriageSourceInfo;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.CreateTrainLegacyLink;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.DimensionSnapshots;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.LegacyCabModule;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.RawBlock;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.RuntimeCarriageEntry;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.SnapshotAssembly;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.SnapshotCarriage;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.bogey.BogeyModel;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeyStyleMigration;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Converts legacy {@code <= 1.1.3} Create-based HeXie trains ({@code Create.RAILWAYS.trains},
 * {@code data/hexie_carriage_snapshots.dat}, and chunk-loaded {@code hexie:create_assembled_carriage}
 * entities) into native HeXie {@link ConsistTopology} instances attached onto live
 * {@link CreateTrackGraphBridge}-synced {@link TrackNetwork} edges.
 */
public final class LegacyCreateTrainMigrator {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final double DEFAULT_TRACK_PIVOT_Y = 1.5 - BogeyTuning.RAIL_SURFACE_HEIGHT;

    private static final Map<String, String> COUPLER_BLOCK_DEFAULTS = Map.of(
            "general_janney_coupler", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "scharfenberg_coupler", "hexie:scharfenberg",
            "crh2a_auto_coupler", "hexie:crh2_auto",
            "crh2a_endface", "hexie:crh2_semiauto",
            "crh1a_endface", "hexie:crh1a_semipermanent",
            "carriage25g_endface_dc600", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "crh1a_head", "hexie:scharfenberg",
            "ss7d_head", CouplerCellData.CANONICAL_KNUCKLE_MODEL
    );

    public record MigrationResult(int trainsMigrated, int assetsMigrated) {}

    private record ExtractedCarriage(
            Map<Cell, BlockStateData> canonicalBlocks,
            List<StickerAttachmentPayload> canonicalStickers,
            List<BogeyDefinition> fallbackCreateBogeys,
            int floorHeight,
            double halfLengthRear,
            double halfLengthFront,
            boolean reversedInConsist) {}

    private record TrackPlacement(
            String dimensionId,
            DirectedEdge edge,
            double arcOffsetMeters,
            Point3 fallbackWorldPos) {}

    private record LinkedCreateCarriage(
            Train ownerTrain,
            Carriage carriage,
            CompoundTag serializedEntity) {}

    private LegacyCreateTrainMigrator() {}

    /** Executes an idempotent full migration pass (assets + Create trains + orphaned snapshot assemblies). */
    public static MigrationResult migrateServer(MinecraftServer server, boolean forceRescanAssets) {
        if (server == null) {
            return new MigrationResult(0, 0);
        }
        LegacyMigrationSavedData state = LegacyMigrationSavedData.getOrCreate(server);
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) {
            return new MigrationResult(0, 0);
        }

        // 1. Legacy world asset stores (paints, stickers, workbench, crh archives).
        int assetsImported = 0;
        if (!state.assetsMigrated() || forceRescanAssets) {
            LegacyAssetMigrator.Report report = LegacyAssetMigrator.migrateAll(server);
            assetsImported = report.total();
            state.markAssetsMigrated(assetsImported);
        }

        // 2. Read legacy snapshot store + create_tracks.dat HeXie links once.
        Map<String, DimensionSnapshots> snapshotsByDim = LegacySnapshotReader.readAllDimensionSnapshots(server);
        Map<UUID, SnapshotCarriage> allSnapshots = new LinkedHashMap<>();
        Map<UUID, SnapshotAssembly> allAssemblies = new LinkedHashMap<>();
        Map<UUID, SnapshotAssembly> assemblyByCarriageId = new HashMap<>();
        for (DimensionSnapshots ds : snapshotsByDim.values()) {
            allSnapshots.putAll(ds.carriages());
            allAssemblies.putAll(ds.assemblies());
            for (SnapshotAssembly asm : ds.assemblies().values()) {
                for (UUID cid : asm.carriageIds()) {
                    assemblyByCarriageId.put(cid, asm);
                }
            }
        }
        Map<UUID, CreateTrainLegacyLink> trainLinks = LegacySnapshotReader.readCreateTrainLinks(server);

        int trainsConverted = 0;

        GlobalRailwayManager railways = Create.RAILWAYS;
        int graphCount = (railways != null && railways.trackNetworks != null) ? railways.trackNetworks.size() : 0;
        int createTrainCount = (railways != null && railways.trains != null) ? railways.trains.size() : 0;
        LOGGER.info("[HeXie Create Migrate] Starting pass: {} Create graph(s), {} Create train(s), {} legacy train link(s), {} snapshot assembly(s).",
                graphCount, createTrainCount, trainLinks.size(), allAssemblies.size());

        // 3. Pass A: Group coupled legacy Create trains by HeXieMotionOwner so multi-train coupled consists
        //    migrate into ONE unified native consist preserving exact carriage order & per-car orientation.
        if (railways != null && railways.trains != null && !railways.trains.isEmpty()) {
            Map<UUID, List<Train>> groups = new LinkedHashMap<>();
            for (Train train : new ArrayList<>(railways.trains.values())) {
                if (train == null || train.id == null
                        || train instanceof HexieShadowTrain
                        || state.isCreateTrainMigrated(train.id)) {
                    continue;
                }
                CreateTrainLegacyLink link = trainLinks.get(train.id);
                if (!isHexieCreateTrain(server, train, link)) {
                    continue;
                }
                UUID groupKey = (link != null && link.motionOwnerId() != null) ? link.motionOwnerId() : train.id;
                groups.computeIfAbsent(groupKey, ignored -> new ArrayList<>()).add(train);
            }

            boolean removedAnyCreateTrain = false;
            for (Map.Entry<UUID, List<Train>> entry : groups.entrySet()) {
                UUID ownerId = entry.getKey();
                List<Train> groupTrains = entry.getValue();
                try {
                    if (migrateCreateTrainGroup(
                            server, sim, state, ownerId, groupTrains,
                            trainLinks, allSnapshots, allAssemblies, assemblyByCarriageId)) {
                        trainsConverted++;
                        removedAnyCreateTrain = true;
                    }
                } catch (Exception ex) {
                    LOGGER.error("[HeXie Create Migrate] Failed migrating legacy Create train group {}", ownerId, ex);
                }
            }
            if (removedAnyCreateTrain) {
                railways.markTracksDirty();
            }
        }

        // 4. Mark all remaining historical/disassembled snapshot assemblies in hexie_carriage_snapshots.dat
        //    as migrated without spawning them — Create.RAILWAYS.trains (Pass A) is the sole authoritative
        //    source of live trains, whereas hexie_carriage_snapshots.dat retains historical records that would
        //    otherwise spawn duplicate phantom consists on top of active trains.
        for (SnapshotAssembly assembly : allAssemblies.values()) {
            if (!state.isAssemblyMigrated(assembly.id())) {
                state.markAssemblyMigrated(assembly.id());
            }
            for (UUID cid : assembly.carriageIds()) {
                if (!state.isSnapshotMigrated(cid)) {
                    state.markSnapshotMigrated(cid);
                }
            }
        }

        if (trainsConverted > 0) {
            state.recordSessionTrains(trainsConverted);
            NeoForgeHexieServerState.markSavedDirty();
            LOGGER.info("[HeXie Create Migrate] Converted {} legacy Create train(s) into native HeXie consists.", trainsConverted);
        }

        return new MigrationResult(trainsConverted, assetsImported);
    }

    /** Handles a lingering chunk-saved {@code hexie:create_assembled_carriage} collector entity. */
    public static void handleLegacyEntity(ServerLevel level, LegacyAssembledCarriageEntity entity) {
        if (level == null || entity == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        LegacyMigrationSavedData state = LegacyMigrationSavedData.getOrCreate(server);
        if (state.isEntityMigrated(entity.getUUID())
                || entity.legacyTrainId() != null) {
            // Chunk-saved hexie:create_assembled_carriage entities belong to a Create train handled by Pass A
            // (or already deleted/disassembled); never respawn them as duplicate standalone carriages.
            state.markEntityMigrated(entity.getUUID());
            return;
        }

        CompoundTag raw = entity.capturedTag();
        if (raw == null) {
            state.markEntityMigrated(entity.getUUID());
            return;
        }

        String dimId = level.dimension().location().toString();
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) {
            return;
        }

        ExtractedCarriage extracted = null;
        if (raw.contains("HexieStructure", Tag.TAG_COMPOUND)) {
            SnapshotCarriage sc = LegacySnapshotReader.parseSnapshotCarriage(raw.getCompound("HexieStructure"), dimId);
            if (sc != null) {
                if (state.isSnapshotMigrated(sc.id())) {
                    state.markEntityMigrated(entity.getUUID());
                    return;
                }
                CompoundTag working = raw.contains("WorkingState", Tag.TAG_COMPOUND)
                        ? raw.getCompound("WorkingState")
                        : null;
                extracted = extractFromSnapshot(
                        sc, Direction.NORTH, false, working, null, level, null, server.registryAccess());
                state.markSnapshotMigrated(sc.id());
            }
        }
        if (extracted == null && raw.contains("Contraption", Tag.TAG_COMPOUND)) {
            extracted = extractFromContraptionTag(level, raw.getCompound("Contraption"), raw, null);
        }

        state.markEntityMigrated(entity.getUUID());
        if (extracted == null || extracted.canonicalBlocks().isEmpty()) {
            return;
        }

        Point3 worldPos = new Point3(entity.getX(), entity.getY(), entity.getZ());
        TrackPlacement placement = resolveNearestTrackPlacement(dimId, worldPos);
        if (spawnNativeConsist(sim, placement, List.of(extracted)) != null) {
            state.recordSessionTrains(1);
            NeoForgeHexieServerState.markSavedDirty();
            LOGGER.info("[HeXie Create Migrate] Migrated standalone legacy carriage entity {} at ({}, {}, {}).",
                    entity.getUUID(), Math.round(worldPos.x()), Math.round(worldPos.y()), Math.round(worldPos.z()));
        }
    }

    /**
     * Converts legacy world-placed {@link StandaloneBogeyBlock}s within {@code radius} into
     * {@link BogeyAttachmentPayload}s hosted on neutral floor blocks at the exact same Y cell.
     */
    public static int convertWorldStandaloneBogeys(ServerLevel level, BlockPos center, int radius) {
        if (level == null || center == null) {
            return 0;
        }
        int r = Math.max(1, Math.min(256, radius));
        int converted = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int minY = Math.max(level.getMinBuildHeight(), center.getY() - r);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, center.getY() + r);

        for (int x = center.getX() - r; x <= center.getX() + r; x++) {
            for (int z = center.getZ() - r; z <= center.getZ() + r; z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    cursor.set(x, y, z);
                    BlockState state = level.getBlockState(cursor);
                    if (!(state.getBlock() instanceof StandaloneBogeyBlock bogeyBlock)) {
                        continue;
                    }
                    BlockPos pos = cursor.immutable();
                    BogeyCellData data = null;
                    if (level.getBlockEntity(pos) instanceof StandaloneBogeyBlockEntity sbe) {
                        data = sbe.bogeyData();
                    }
                    if (data == null) {
                        String id = bogeyBlock.defaultBogeyTypeId();
                        data = new BogeyCellData(id, BogeyTuning.defaultFloorHeightFor(id), 0, false, false, false);
                    }
                    boolean xAxis = state.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)
                            && state.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) == Direction.Axis.X;

                    BlockState replacementFloor = pickReplacementFloorBlock(level, pos);
                    level.removeBlockEntity(pos);
                    level.setBlock(pos, replacementFloor, Block.UPDATE_ALL);
                    BogeyAttachmentPayload attachment = new BogeyAttachmentPayload(
                            UUID.randomUUID(),
                            NeoForgeLevelBlockSpace.toCell(pos),
                            data.withHeadMounted(false),
                            xAxis);
                    BogeyAttachmentStore.upsert(level, attachment);
                    converted++;
                }
            }
        }
        return converted;
    }

    // -------------------------------------------------------------------------
    // Create Train Group Migration
    // -------------------------------------------------------------------------

    private static boolean isHexieCreateTrain(MinecraftServer server, Train train, CreateTrainLegacyLink link) {
        if (train instanceof HexieShadowTrain) {
            return false;
        }
        if (link != null) {
            return true;
        }
        if (train.carriages == null || train.carriages.isEmpty()) {
            return false;
        }
        for (Carriage carriage : train.carriages) {
            if (carriage == null) {
                continue;
            }
            if (hasHexieBogey(carriage.leadingBogey()) || hasHexieBogey(carriage.trailingBogey())) {
                return true;
            }
            CarriageContraptionEntity live = carriage.anyAvailableEntity();
            if (live != null && live.getContraption() != null) {
                for (StructureBlockInfo info : live.getContraption().getBlocks().values()) {
                    if (isHexieBlockState(info.state())) {
                        return true;
                    }
                }
                continue;
            }
            CompoundTag carTag = carriage.write(new DimensionPalette(), server.registryAccess());
            if (carTag.contains("Entity", Tag.TAG_COMPOUND)) {
                CompoundTag entityTag = carTag.getCompound("Entity");
                if (entityTag.contains("HexieStructure", Tag.TAG_COMPOUND)) {
                    return true;
                }
                if (entityTag.contains("Contraption", Tag.TAG_COMPOUND)
                        && contraptionNbtContainsHexie(entityTag.getCompound("Contraption"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean migrateCreateTrainGroup(
            MinecraftServer server,
            TrainSimulationWorld sim,
            LegacyMigrationSavedData state,
            UUID ownerId,
            List<Train> groupTrains,
            Map<UUID, CreateTrainLegacyLink> trainLinks,
            Map<UUID, SnapshotCarriage> allSnapshots,
            Map<UUID, SnapshotAssembly> allAssemblies,
            Map<UUID, SnapshotAssembly> assemblyByCarriageId) {
        CreateTrainLegacyLink ownerLink = trainLinks.get(ownerId);
        if (ownerLink == null) {
            for (Train t : groupTrains) {
                CreateTrainLegacyLink l = trainLinks.get(t.id);
                if (l != null && (!l.runtimeCarriages().isEmpty() || !l.carriageSources().isEmpty())) {
                    ownerLink = l;
                    break;
                }
            }
            if (ownerLink == null) {
                ownerLink = trainLinks.get(groupTrains.get(0).id);
            }
        }

        // Index every Create Carriage in this group by its linked legacy snapshot UUID (when available).
        Map<UUID, LinkedCreateCarriage> createCarBySnapshotId = new LinkedHashMap<>();
        List<LinkedCreateCarriage> allGroupCreateCars = new ArrayList<>();
        for (Train t : groupTrains) {
            if (t.carriages == null) {
                continue;
            }
            CreateTrainLegacyLink tLink = trainLinks.get(t.id);
            SnapshotAssembly tAsm = (tLink != null && tLink.assemblyId() != null)
                    ? allAssemblies.get(tLink.assemblyId())
                    : null;
            for (int i = 0; i < t.carriages.size(); i++) {
                Carriage car = t.carriages.get(i);
                CompoundTag serCar = car.write(new DimensionPalette(), server.registryAccess());
                CompoundTag serEntity = serCar.contains("Entity", Tag.TAG_COMPOUND)
                        ? serCar.getCompound("Entity")
                        : null;
                LinkedCreateCarriage linked = new LinkedCreateCarriage(t, car, serEntity);
                allGroupCreateCars.add(linked);

                UUID carSnapId = (tLink != null && i < tLink.carriageIds().size()) ? tLink.carriageIds().get(i) : null;
                if (carSnapId == null && tAsm != null && i < tAsm.carriageIds().size()) {
                    carSnapId = tAsm.carriageIds().get(i);
                }
                if (carSnapId != null) {
                    createCarBySnapshotId.putIfAbsent(carSnapId, linked);
                }
            }
        }

        Train primaryTrain = groupTrains.get(0);
        for (Train t : groupTrains) {
            if (t.id.equals(ownerId)) {
                primaryTrain = t;
                break;
            }
        }
        ServerLevel fallbackLevel = resolveTrainLevel(server, primaryTrain, ownerLink);
        String fallbackDim = fallbackLevel != null
                ? fallbackLevel.dimension().location().toString()
                : ConsistTopology.DEFAULT_DIMENSION_ID;

        // Collect per-carriage CabModules (controls + TimetableExecution) across all trains in this group.
        Map<UUID, Map<BlockPos, LegacyCabModule>> cabModulesByCarriage = new HashMap<>();
        if (ownerLink != null) {
            for (LegacyCabModule m : ownerLink.cabModules()) {
                cabModulesByCarriage.computeIfAbsent(m.carriageId(), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(m.localPos(), m);
            }
        }
        for (Train t : groupTrains) {
            CreateTrainLegacyLink tl = trainLinks.get(t.id);
            if (tl != null) {
                for (LegacyCabModule m : tl.cabModules()) {
                    cabModulesByCarriage.computeIfAbsent(m.carriageId(), ignored -> new LinkedHashMap<>())
                            .putIfAbsent(m.localPos(), m);
                }
            }
        }

        List<ExtractedCarriage> extractedList = new ArrayList<>();
        Set<UUID> usedSnapshots = new HashSet<>();
        Set<UUID> usedAssemblies = new HashSet<>();
        LinkedCreateCarriage frontAnchorCarriage = null;
        SnapshotCarriage firstSnapshot = null;
        SnapshotAssembly firstAssembly = null;

        // Path 1: Authoritative HeXieMotion.Runtime.Carriages order (sorted DESCENDING by Distance:
        //         highest distance = index 0 = front of consist, lowest distance = index N-1 = rear!).
        if (ownerLink != null && !ownerLink.runtimeCarriages().isEmpty()) {
            List<RuntimeCarriageEntry> sorted = new ArrayList<>(ownerLink.runtimeCarriages());
            sorted.sort(Comparator.comparingDouble(RuntimeCarriageEntry::distance).reversed());
            Map<UUID, CarriageSourceInfo> sources = ownerLink.carriageSources();

            for (RuntimeCarriageEntry rc : sorted) {
                UUID cid = rc.carriageId();
                SnapshotCarriage snap = allSnapshots.get(cid);
                LinkedCreateCarriage linked = createCarBySnapshotId.get(cid);
                CompoundTag workingState = (linked != null && linked.serializedEntity() != null
                        && linked.serializedEntity().contains("WorkingState", Tag.TAG_COMPOUND))
                        ? linked.serializedEntity().getCompound("WorkingState")
                        : null;

                CarriageSourceInfo src = sources.get(cid);
                SnapshotAssembly owningAsm = (src != null && src.assemblyId() != null)
                        ? allAssemblies.get(src.assemblyId())
                        : assemblyByCarriageId.get(cid);
                Direction blockForward = (src != null && src.forward() != null)
                        ? src.forward()
                        : (owningAsm != null ? owningAsm.forward() : Direction.NORTH);
                boolean reversed = src != null && src.reversedOnRoute();

                ExtractedCarriage extracted = null;
                if (snap != null) {
                    if (firstSnapshot == null) firstSnapshot = snap;
                    if (firstAssembly == null && owningAsm != null) firstAssembly = owningAsm;
                    extracted = extractFromSnapshot(
                            snap, blockForward, reversed, workingState,
                            cabModulesByCarriage.get(cid),
                            fallbackLevel,
                            linked != null ? linked.carriage() : null,
                            server.registryAccess());
                    usedSnapshots.add(cid);
                    if (owningAsm != null) {
                        usedAssemblies.add(owningAsm.id());
                    }
                } else if (linked != null) {
                    extracted = extractFromLinkedCreateCarriage(
                            linked, fallbackLevel, fallbackDim, blockForward, reversed,
                            cabModulesByCarriage.get(cid), server.registryAccess());
                }

                if (extracted != null && !extracted.canonicalBlocks().isEmpty()) {
                    extractedList.add(extracted);
                    if (frontAnchorCarriage == null && linked != null) {
                        frontAnchorCarriage = linked;
                    }
                }
            }
        } else {
            // Path 2: Legacy Create train without HeXieMotion (or pure Create train with HeXie blocks).
            // In H:\hexie CompatibilityTrain without HeXieMotion, reverse Create's carriage list only when
            // linked to a HeXie snapshot assembly (where Create's index 0 was placed at lowest route distance).
            boolean isHexieSnapshotLinked = !createCarBySnapshotId.isEmpty();
            List<LinkedCreateCarriage> orderedCars = new ArrayList<>(allGroupCreateCars);
            if (isHexieSnapshotLinked && orderedCars.size() > 1) {
                java.util.Collections.reverse(orderedCars);
            }

            // Build reverse map from Carriage -> SnapshotId for lookup.
            Map<Carriage, UUID> snapByCar = new HashMap<>();
            for (Map.Entry<UUID, LinkedCreateCarriage> e : createCarBySnapshotId.entrySet()) {
                snapByCar.put(e.getValue().carriage(), e.getKey());
            }

            for (LinkedCreateCarriage linked : orderedCars) {
                UUID snapId = snapByCar.get(linked.carriage());
                SnapshotCarriage snap = snapId != null ? allSnapshots.get(snapId) : null;
                SnapshotAssembly owningAsm = snapId != null ? assemblyByCarriageId.get(snapId) : null;
                Direction blockForward = owningAsm != null ? owningAsm.forward() : Direction.NORTH;
                CompoundTag workingState = (linked.serializedEntity() != null
                        && linked.serializedEntity().contains("WorkingState", Tag.TAG_COMPOUND))
                        ? linked.serializedEntity().getCompound("WorkingState")
                        : null;

                ExtractedCarriage extracted = null;
                if (snap != null) {
                    if (firstSnapshot == null) firstSnapshot = snap;
                    if (firstAssembly == null && owningAsm != null) firstAssembly = owningAsm;
                    extracted = extractFromSnapshot(
                            snap, blockForward, false, workingState,
                            cabModulesByCarriage.get(snapId),
                            fallbackLevel,
                            linked.carriage(),
                            server.registryAccess());
                    usedSnapshots.add(snapId);
                    if (owningAsm != null) {
                        usedAssemblies.add(owningAsm.id());
                    }
                } else {
                    extracted = extractFromLinkedCreateCarriage(
                            linked, fallbackLevel, fallbackDim, blockForward, false,
                            snapId != null ? cabModulesByCarriage.get(snapId) : null,
                            server.registryAccess());
                }

                if (extracted != null && !extracted.canonicalBlocks().isEmpty()) {
                    extractedList.add(extracted);
                    if (frontAnchorCarriage == null) {
                        frontAnchorCarriage = linked;
                    }
                }
            }
        }

        if (extractedList.isEmpty()) {
            LOGGER.warn("[HeXie Create Migrate] Legacy Create train group {} had no extractable blocks; skipping.", ownerId);
            for (Train t : groupTrains) {
                state.markCreateTrainMigrated(t.id);
            }
            return false;
        }

        Train anchorTrain = frontAnchorCarriage != null ? frontAnchorCarriage.ownerTrain() : primaryTrain;
        Carriage anchorCar = frontAnchorCarriage != null
                ? frontAnchorCarriage.carriage()
                : (anchorTrain.carriages != null && !anchorTrain.carriages.isEmpty() ? anchorTrain.carriages.get(0) : null);

        // Identify the trailing carriage in world space (if multi-car) to disambiguate forward heading geometrically.
        Carriage rearReferenceCar = null;
        if (extractedList.size() > 1) {
            if (ownerLink != null && !ownerLink.runtimeCarriages().isEmpty()) {
                List<RuntimeCarriageEntry> sorted = new ArrayList<>(ownerLink.runtimeCarriages());
                sorted.sort(Comparator.comparingDouble(RuntimeCarriageEntry::distance).reversed());
                LinkedCreateCarriage lastLinked = createCarBySnapshotId.get(sorted.get(sorted.size() - 1).carriageId());
                if (lastLinked != null && lastLinked.carriage() != anchorCar) {
                    rearReferenceCar = lastLinked.carriage();
                }
            } else if (allGroupCreateCars.size() > 1) {
                for (LinkedCreateCarriage lcc : allGroupCreateCars) {
                    if (lcc.carriage() != anchorCar) {
                        rearReferenceCar = lcc.carriage();
                        break;
                    }
                }
            }
        }

        boolean flipCreatePointDirection = (ownerLink != null);
        TrackPlacement placement = resolveCreateTrainTrackPlacement(
                anchorTrain, anchorCar, rearReferenceCar, fallbackDim, flipCreatePointDirection);
        // Derailed / graph-null legacy train fallback: recover world location from snapshot origin or assembly station.
        if (placement.edge() == null && placement.fallbackWorldPos() == null) {
            BlockPos fallbackBlockPos = null;
            if (firstSnapshot != null && !firstSnapshot.origin().equals(BlockPos.ZERO)) {
                fallbackBlockPos = firstSnapshot.origin();
            } else if (firstAssembly != null && !firstAssembly.station().equals(BlockPos.ZERO)) {
                fallbackBlockPos = firstAssembly.station();
            }
            if (fallbackBlockPos != null) {
                placement = resolveNearestTrackPlacement(fallbackDim, new Point3(
                        fallbackBlockPos.getX() + 0.5,
                        fallbackBlockPos.getY() + 0.5,
                        fallbackBlockPos.getZ() + 0.5));
            }
        }
        if (placement.edge() == null && placement.fallbackWorldPos() == null) {
            LOGGER.warn("[HeXie Create Migrate] Skipping orphaned Create train group {} (no valid track edge or world position).", ownerId);
            for (Train t : groupTrains) {
                if (t.carriages != null) {
                    for (Carriage carriage : t.carriages) {
                        carriage.forEachPresentEntity(Entity::discard);
                    }
                }
                t.invalid = true;
                Create.RAILWAYS.removeTrain(t.id);
                state.markCreateTrainMigrated(t.id);
            }
            return false;
        }
        ConsistTopology spawned = spawnNativeConsist(sim, placement, extractedList);
        if (spawned == null) {
            return false;
        }

        // Preserve Create train name, throttle, Blaze Burner / conductor ScheduleRuntime, and station stop wait.
        CompoundTag migratedRuntime = null;
        if (primaryTrain.runtime != null && primaryTrain.runtime.getSchedule() != null) {
            try {
                migratedRuntime = primaryTrain.runtime.write(server.registryAccess());
            } catch (RuntimeException ignored) {
            }
        }
        StationStopControl.State migratedStop = StationStopControl.State.RUNNING;
        if (ownerLink != null && ownerLink.waitingStationId() != null && !ownerLink.waitingStationId().isEmpty()) {
            migratedStop = new StationStopControl.State(
                    true, ownerLink.waitingStationId(),
                    ownerLink.waitingStationName() != null ? ownerLink.waitingStationName() : "");
        }
        CreateShadowTrainManager.stageMigratedTrainState(
                spawned.trainId(),
                primaryTrain.name,
                primaryTrain.throttle,
                migratedRuntime,
                migratedStop);

        // Remove all legacy Create trains in this coupled group cleanly.
        for (Train t : groupTrains) {
            if (t.carriages != null) {
                for (Carriage carriage : t.carriages) {
                    carriage.forEachPresentEntity(Entity::discard);
                }
            }
            t.invalid = true;
            Create.RAILWAYS.removeTrain(t.id);
            state.markCreateTrainMigrated(t.id);
            CreateTrainLegacyLink tLink = trainLinks.get(t.id);
            if (tLink != null && tLink.assemblyId() != null) {
                usedAssemblies.add(tLink.assemblyId());
            }
        }
        for (UUID asmId : usedAssemblies) {
            state.markAssemblyMigrated(asmId);
        }
        for (UUID snapId : usedSnapshots) {
            state.markSnapshotMigrated(snapId);
        }
        return true;
    }

    private static ExtractedCarriage extractFromLinkedCreateCarriage(
            LinkedCreateCarriage linked,
            ServerLevel fallbackLevel,
            String fallbackDim,
            Direction blockForward,
            boolean reversed,
            Map<BlockPos, LegacyCabModule> cabModules,
            RegistryAccess registries) {
        CompoundTag serEntity = linked.serializedEntity();
        CompoundTag workingState = (serEntity != null && serEntity.contains("WorkingState", Tag.TAG_COMPOUND))
                ? serEntity.getCompound("WorkingState")
                : null;
        if (serEntity != null && serEntity.contains("HexieStructure", Tag.TAG_COMPOUND)) {
            SnapshotCarriage snap = LegacySnapshotReader.parseSnapshotCarriage(
                    serEntity.getCompound("HexieStructure"), fallbackDim);
            if (snap != null) {
                return extractFromSnapshot(
                        snap, blockForward, reversed, workingState, cabModules,
                        fallbackLevel, linked.carriage(), registries);
            }
        }
        CarriageContraptionEntity liveEntity = linked.carriage().anyAvailableEntity();
        if (liveEntity != null && liveEntity.getContraption() instanceof CarriageContraption cc) {
            return extractFromLiveContraption(cc, linked.carriage(), serEntity, fallbackLevel, registries);
        }
        if (serEntity != null && serEntity.contains("Contraption", Tag.TAG_COMPOUND) && fallbackLevel != null) {
            return extractFromContraptionTag(fallbackLevel, serEntity.getCompound("Contraption"), serEntity, linked.carriage());
        }
        return null;
    }

    private static boolean migrateSnapshotAssembly(
            MinecraftServer server,
            TrainSimulationWorld sim,
            LegacyMigrationSavedData state,
            SnapshotAssembly assembly,
            Map<UUID, SnapshotCarriage> allSnapshots) {
        List<ExtractedCarriage> extractedList = new ArrayList<>(assembly.carriageIds().size());
        SnapshotCarriage firstSnap = null;
        for (UUID cid : assembly.carriageIds()) {
            SnapshotCarriage snap = allSnapshots.get(cid);
            if (snap == null) {
                continue;
            }
            if (firstSnap == null) {
                firstSnap = snap;
            }
            ExtractedCarriage extracted = extractFromSnapshot(
                    snap, assembly.forward(), false, null, null, null, null, server.registryAccess());
            if (extracted != null && !extracted.canonicalBlocks().isEmpty()) {
                extractedList.add(extracted);
            }
        }
        if (extractedList.isEmpty()) {
            state.markAssemblyMigrated(assembly.id());
            return false;
        }

        Point3 stationCenter = new Point3(
                assembly.station().getX() + 0.5,
                assembly.station().getY() + 0.5,
                assembly.station().getZ() + 0.5);
        TrackPlacement placement = resolveNearestTrackPlacement(assembly.dimensionId(), stationCenter);
        if (placement.edge() == null && firstSnap != null && !firstSnap.origin().equals(BlockPos.ZERO)) {
            Point3 originCenter = new Point3(
                    firstSnap.origin().getX() + 0.5,
                    firstSnap.origin().getY() + 0.5,
                    firstSnap.origin().getZ() + 0.5);
            TrackPlacement byOrigin = resolveNearestTrackPlacement(assembly.dimensionId(), originCenter);
            if (byOrigin.edge() != null || assembly.station().equals(BlockPos.ZERO)) {
                placement = byOrigin;
            }
        }
        if (spawnNativeConsist(sim, placement, extractedList) == null) {
            return false;
        }

        state.markAssemblyMigrated(assembly.id());
        for (UUID cid : assembly.carriageIds()) {
            state.markSnapshotMigrated(cid);
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Native Consist Assembly & Track Placement
    // -------------------------------------------------------------------------

    private static ConsistTopology spawnNativeConsist(
            TrainSimulationWorld sim,
            TrackPlacement placement,
            List<ExtractedCarriage> carriages) {
        if (carriages == null || carriages.isEmpty()) {
            return null;
        }
        BogeyRegistry bogeyRegistry = HexieCore.bogeys();
        CouplerRegistry couplerRegistry = HexieCore.couplers();

        UUID freshTrainId = UUID.randomUUID();
        List<UUID> orderedIds = new ArrayList<>(carriages.size());
        List<Boolean> reversedList = new ArrayList<>(carriages.size());
        Map<UUID, CarriageDefinition> definitions = new LinkedHashMap<>();
        Map<UUID, CarriageBlockSpace> spaces = new LinkedHashMap<>();
        List<List<CouplingEndpoint>> endpointsPerCar = new ArrayList<>(carriages.size());

        for (ExtractedCarriage car : carriages) {
            UUID cid = UUID.randomUUID();
            orderedIds.add(cid);
            reversedList.add(car.reversedInConsist());

            CarriageBlockSpace space = new CarriageBlockSpace(cid, 1L, markAssembledBlocks(car.canonicalBlocks()));
            if (!car.canonicalStickers().isEmpty()) {
                space.runBulkStructureEdit(() -> {
                    for (StickerAttachmentPayload sticker : car.canonicalStickers()) {
                        StickerAttachmentPayload fresh = sticker.withNewId(UUID.randomUUID());
                        space.putAttachment(fresh.anchorCell(), AttachmentData.sticker(fresh));
                    }
                });
            }

            int floorHeight = Math.max(CarriageDefinition.MIN_FLOOR_HEIGHT,
                    Math.min(CarriageDefinition.MAX_FLOOR_HEIGHT, car.floorHeight()));
            space.runBulkStructureEdit(() ->
                    BogeySupportResolver.writeCarriageFloorHeight(space, floorHeight, bogeyRegistry));

            List<BogeyDefinition> bogeys = buildBogeys(space, car, bogeyRegistry);
            List<CouplingEndpoint> endpoints = buildCouplers(space, couplerRegistry);
            endpointsPerCar.add(endpoints);

            CarriageDefinition def = new CarriageDefinition(
                    cid,
                    bogeys,
                    endpoints,
                    Math.max(1.0, car.halfLengthRear()),
                    Math.max(1.0, car.halfLengthFront()),
                    floorHeight);
            definitions.put(cid, def);
            if (orderedIds.size() == 1 && placement.fallbackWorldPos() != null) {
                Point3 p = placement.fallbackWorldPos();
                space.updateWorldPose(new Pose(new Vec(p.x(), p.y(), p.z()), Quat.IDENTITY));
            }
            registerMigratedCarriageAssetLeases(cid, space);
            spaces.put(cid, space);
        }

        // Connect adjacent carriages honoring each carriage's reversedInConsist flag and coupler compatibility.
        List<CouplingConnection> connections = new ArrayList<>();
        Set<UUID> usedEndpoints = new HashSet<>();
        for (int i = 0; i < carriages.size() - 1; i++) {
            boolean frontRev = reversedList.get(i);
            boolean rearRev = reversedList.get(i + 1);
            CouplingFacing frontPref = frontRev ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
            CouplingFacing rearPref = rearRev ? CouplingFacing.SOUTH : CouplingFacing.NORTH;
            CouplingEndpoint rearOfFront = pickExtremeEndpoint(endpointsPerCar.get(i), frontPref, usedEndpoints);
            CouplingEndpoint frontOfRear = pickExtremeEndpoint(endpointsPerCar.get(i + 1), rearPref, usedEndpoints);
            if (rearOfFront == null || frontOfRear == null || !rearOfFront.matches(frontOfRear)) {
                // Fallback: search any compatible unused pair facing toward the inter-car gap.
                CouplingEndpoint bestA = null;
                CouplingEndpoint bestB = null;
                for (CouplingEndpoint a : endpointsPerCar.get(i)) {
                    if (usedEndpoints.contains(a.id()) || a.facing() != frontPref) continue;
                    for (CouplingEndpoint b : endpointsPerCar.get(i + 1)) {
                        if (usedEndpoints.contains(b.id()) || b.facing() != rearPref) continue;
                        if (a.matches(b)) {
                            bestA = a;
                            bestB = b;
                            break;
                        }
                    }
                    if (bestA != null) break;
                }
                if (bestA != null && bestB != null) {
                    rearOfFront = bestA;
                    frontOfRear = bestB;
                }
            }
            if (rearOfFront != null && frontOfRear != null && rearOfFront.matches(frontOfRear)) {
                usedEndpoints.add(rearOfFront.id());
                usedEndpoints.add(frontOfRear.id());
                connections.add(new CouplingConnection(rearOfFront.id(), frontOfRear.id()));
            }
        }

        if (placement.edge() == null && placement.fallbackWorldPos() == null) {
            LOGGER.warn("[HeXie Create Migrate] Refusing to spawn consist {} without track edge or world position.", freshTrainId);
            return null;
        }

        ConsistTopology topology = sim.consists().createConsist(
                freshTrainId,
                placement.dimensionId(),
                orderedIds,
                reversedList,
                definitions,
                spaces,
                connections,
                VehicleKind.NATIVE);

        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(placement.dimensionId());
        if (net != null && placement.edge() != null && net.hasEdge(placement.edge().edgeId())) {
            sim.attachConsistToTrack(topology, placement.dimensionId(), net, placement.edge(), placement.arcOffsetMeters());
            LOGGER.info("[HeXie Create Migrate] Spawned consist {} ({} car(s), {} coupling(s)) on edge {} ({}) @ {}m in {}",
                    freshTrainId, orderedIds.size(), connections.size(),
                    Long.toHexString(placement.edge().edgeId()), placement.edge().direction(),
                    String.format(Locale.ROOT, "%.2f", placement.arcOffsetMeters()), placement.dimensionId());
        } else {
            sim.attachConsistToTrack(topology, placement.dimensionId(), null, null, 0.0);
            LOGGER.info("[HeXie Create Migrate] Spawned consist {} ({} car(s)) at fallback pose {} in {} (no nearby track edge)",
                    freshTrainId, orderedIds.size(), placement.fallbackWorldPos(), placement.dimensionId());
        }
        return topology;
    }

    private static TrackPlacement resolveCreateTrainTrackPlacement(
            Train train,
            Carriage anchorCar,
            Carriage rearReferenceCar,
            String fallbackDim,
            boolean flipCreatePointDirection) {
        if (anchorCar == null) {
            return new TrackPlacement(fallbackDim, null, 0.0, null);
        }
        String dimId = fallbackDim;
        if (anchorCar.leadingBogey() != null && anchorCar.leadingBogey().getDimension() != null) {
            dimId = anchorCar.leadingBogey().getDimension().location().toString();
        } else if (anchorCar.getLeadingPoint() != null
                && anchorCar.getLeadingPoint().node1 != null
                && anchorCar.getLeadingPoint().node1.getLocation() != null
                && anchorCar.getLeadingPoint().node1.getLocation().dimension != null) {
            dimId = anchorCar.getLeadingPoint().node1.getLocation().dimension.location().toString();
        }

        // 1. Compute exact world center of the lead carriage (midpoint of its two bogeys when present)
        //    and its unambiguous 3D world forward vector so we never shift onto a bogey tip or invert heading.
        Point3 leadBogeyPos = resolveBogeyWorldPos(train, anchorCar.leadingBogey(), anchorCar);
        Point3 trailBogeyPos = anchorCar.isOnTwoBogeys() ? resolveBogeyWorldPos(train, anchorCar.trailingBogey(), anchorCar) : null;
        Point3 carCenter;
        if (leadBogeyPos != null && trailBogeyPos != null) {
            carCenter = new Point3(
                    (leadBogeyPos.x() + trailBogeyPos.x()) * 0.5,
                    (leadBogeyPos.y() + trailBogeyPos.y()) * 0.5,
                    (leadBogeyPos.z() + trailBogeyPos.z()) * 0.5);
        } else {
            carCenter = leadBogeyPos != null ? leadBogeyPos : trailBogeyPos;
        }
        if (carCenter == null) {
            CarriageContraptionEntity entity = anchorCar.anyAvailableEntity();
            if (entity != null) {
                carCenter = new Point3(entity.getX(), entity.getY(), entity.getZ());
            }
        }

        // Compute true 3D forward vector:
        // - For multi-car trains: rearCarCenter -> frontCarCenter is 100% invariant to Create bogey order!
        // - For 2-bogey single-car trains: trailingBogey - leadingBogey when HeXie CompatibilityTrain (flipped),
        //   or leadingBogey - trailingBogey for pure Create trains.
        Point3 worldForward = null;
        if (carCenter != null && rearReferenceCar != null) {
            Point3 rearLead = resolveBogeyWorldPos(train, rearReferenceCar.leadingBogey(), rearReferenceCar);
            Point3 rearTrail = rearReferenceCar.isOnTwoBogeys() ? resolveBogeyWorldPos(train, rearReferenceCar.trailingBogey(), rearReferenceCar) : null;
            Point3 rearCenter = (rearLead != null && rearTrail != null)
                    ? new Point3((rearLead.x() + rearTrail.x()) * 0.5, (rearLead.y() + rearTrail.y()) * 0.5, (rearLead.z() + rearTrail.z()) * 0.5)
                    : (rearLead != null ? rearLead : rearTrail);
            if (rearCenter != null) {
                double fx = carCenter.x() - rearCenter.x();
                double fy = carCenter.y() - rearCenter.y();
                double fz = carCenter.z() - rearCenter.z();
                if (fx * fx + fy * fy + fz * fz > 0.25) {
                    worldForward = new Point3(fx, fy, fz);
                }
            }
        }
        if (worldForward == null && leadBogeyPos != null && trailBogeyPos != null) {
            Point3 frontBog = flipCreatePointDirection ? trailBogeyPos : leadBogeyPos;
            Point3 backBog = flipCreatePointDirection ? leadBogeyPos : trailBogeyPos;
            double fx = frontBog.x() - backBog.x();
            double fy = frontBog.y() - backBog.y();
            double fz = frontBog.z() - backBog.z();
            if (fx * fx + fy * fy + fz * fz > 0.04) {
                worldForward = new Point3(fx, fy, fz);
            }
        }

        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dimId);
        if (net != null && carCenter != null) {
            Optional<TrackNetwork.NearestEdge> nearest = net.findNearestEdge(carCenter, 6.0);
            if (nearest.isPresent()) {
                DirectedEdge edge = nearest.get().edge();
                double arcOff = nearest.get().arcOffsetMeters();
                if (worldForward != null) {
                    var curve = net.arcLength(edge.edgeId());
                    double len = curve.length();
                    double u = len > 1e-6 ? Math.max(0.0, Math.min(1.0,
                            (edge.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? arcOff : (len - arcOff)) / len)) : 0.5;
                    var rawTan = curve.sample(u).tangent();
                    double tx = edge.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? rawTan.x() : -rawTan.x();
                    double ty = edge.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? rawTan.y() : -rawTan.y();
                    double tz = edge.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? rawTan.z() : -rawTan.z();
                    double dot = tx * worldForward.x() + ty * worldForward.y() + tz * worldForward.z();
                    if (dot < 0.0) {
                        edge = edge.reverse();
                        arcOff = Math.max(0.0, len - arcOff);
                    }
                }
                return new TrackPlacement(dimId, edge, arcOff, carCenter);
            }
        }

        // Secondary fallback: exact TravellingPoint edge lookup (single-bogey or far from sampled node).
        TravellingPoint tp = null;
        if (flipCreatePointDirection) {
            if (anchorCar.trailingBogey() != null && anchorCar.trailingBogey().trailing() != null) {
                tp = anchorCar.trailingBogey().trailing();
            } else if (anchorCar.leadingBogey() != null && anchorCar.leadingBogey().trailing() != null) {
                tp = anchorCar.leadingBogey().trailing();
            }
        }
        if (tp == null) {
            tp = anchorCar.getLeadingPoint();
        }
        if (tp == null && anchorCar.leadingBogey() != null) {
            tp = anchorCar.leadingBogey().leading();
        }
        if (tp != null && tp.node1 != null && tp.node2 != null && net != null) {
            Optional<Long> hexieEdgeIdOpt = CreateTrackGraphBridge.lookupHexieEdgeId(dimId, tp.node1, tp.node2);
            if (hexieEdgeIdOpt.isPresent()) {
                long hexieEdgeId = hexieEdgeIdOpt.get();
                Optional<CreateTrackGraphBridge.CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dimId, hexieEdgeId);
                if (refOpt.isPresent() && net.hasEdge(hexieEdgeId)) {
                    CreateTrackGraphBridge.CreateEdgeRef ref = refOpt.get();
                    boolean matchesRefDir = tp.node1.equals(ref.from()) && tp.node2.equals(ref.to());
                    boolean rawForward = matchesRefDir ^ ref.edgeInverted();
                    boolean forwardOnHexie = flipCreatePointDirection ? !rawForward : rawForward;
                    double edgeLen = net.arcLength(hexieEdgeId).length();
                    double rawPos = Math.max(0.0, Math.min(edgeLen, tp.position));
                    double arcOffset = flipCreatePointDirection ? Math.max(0.0, edgeLen - rawPos) : rawPos;
                    DirectedEdge directed = new DirectedEdge(
                            hexieEdgeId,
                            forwardOnHexie
                                    ? willow.train.hexie.track.engine.Direction.FORWARD
                                    : willow.train.hexie.track.engine.Direction.BACKWARD);
                    return new TrackPlacement(dimId, directed, arcOffset, carCenter);
                }
            }
        }

        return resolveNearestTrackPlacement(dimId, carCenter);
    }

    private static Point3 resolveBogeyWorldPos(Train train, CarriageBogey bogey, Carriage carriage) {
        if (bogey == null) return null;
        if (bogey.getAnchorPosition() != null) {
            Vec3 v = bogey.getAnchorPosition();
            return new Point3(v.x, v.y, v.z);
        }
        if (train != null && train.graph != null) {
            TravellingPoint p = bogey.leading() != null ? bogey.leading() : bogey.trailing();
            if (p != null && p.node1 != null && p.node2 != null) {
                try {
                    Vec3 v = p.getPosition(train.graph);
                    if (v != null) return new Point3(v.x, v.y, v.z);
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    private static TrackPlacement resolveNearestTrackPlacement(String dimId, Point3 worldPos) {
        String normalizedDim = (dimId == null || dimId.isBlank()) ? ConsistTopology.DEFAULT_DIMENSION_ID : dimId;
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(normalizedDim);
        if (net != null && worldPos != null) {
            Optional<TrackNetwork.NearestEdge> nearest = net.findNearestEdge(worldPos, 16.0);
            if (nearest.isPresent()) {
                return new TrackPlacement(normalizedDim, nearest.get().edge(), nearest.get().arcOffsetMeters(), worldPos);
            }
        }
        return new TrackPlacement(normalizedDim, null, 0.0, worldPos);
    }

    // -------------------------------------------------------------------------
    // Block, Bogey, Coupler & Sticker Extraction
    // -------------------------------------------------------------------------

    private static ExtractedCarriage extractFromSnapshot(
            SnapshotCarriage snapshot,
            Direction forward,
            boolean reversedInConsist,
            CompoundTag workingState,
            Map<BlockPos, LegacyCabModule> cabModules,
            ServerLevel cargoLevel,
            Carriage legacyCarriage,
            RegistryAccess registries) {
        Map<BlockPos, RawBlock> effective = LegacySnapshotReader.applyWorkingStateChanges(snapshot.blocks(), workingState);
        applyLegacyCabModules(effective, cabModules);
        unmountLegacyCargoIntoRawBlocks(effective, cargoLevel, legacyCarriage, workingState, registries);
        Face sourceFace = NeoForgeLevelBlockSpace.toFace(forward != null && forward.getAxis() != Direction.Axis.Y ? forward : Direction.NORTH);
        int cwStepsToNorth = BlockStateRotator.cwStepsToNorth(sourceFace);

        Map<Cell, BlockStateData> rotatedBlocks = new LinkedHashMap<>();
        int detectedFloorHeight = BogeyTuning.DEFAULT_HEIGHT;
        boolean floorHeightFound = false;

        for (RawBlock rb : effective.values()) {
            BlockStateData migrated = toMigratedBlockStateData(rb, snapshot.origin());
            if (migrated == null || migrated.isAir()) {
                continue;
            }
            Cell rawCell = NeoForgeLevelBlockSpace.toCell(rb.localPos());
            Cell rotatedCell = BlockStateRotator.rotateCell(rawCell, cwStepsToNorth);
            BlockStateData canonicalState = BlockStateRotator.packToCanonicalNorth(migrated, sourceFace);
            rotatedBlocks.put(rotatedCell, canonicalState);

            if (!floorHeightFound) {
                Optional<BogeyCellData> bcd = canonicalState.payloadAs(BogeyCellData.class);
                if (bcd.isPresent()) {
                    detectedFloorHeight = BogeyTuning.clampHeight(bcd.get().floorHeight());
                    floorHeightFound = true;
                }
            }
        }

        List<StickerAttachmentPayload> rotatedStickers = new ArrayList<>();
        if (workingState != null) {
            for (StickerAttachmentPayload s : LegacySnapshotReader.readStickers(workingState)) {
                Cell rotAnchor = BlockStateRotator.rotateCell(s.anchorCell(), cwStepsToNorth);
                AttachmentData rotAtt = BlockStateRotator.rotateAttachment(AttachmentData.sticker(s), cwStepsToNorth, rotAnchor);
                rotAtt.payloadAs(StickerAttachmentPayload.class).ifPresent(rotatedStickers::add);
            }
        }

        return centerAndPackage(rotatedBlocks, rotatedStickers, List.of(), detectedFloorHeight, reversedInConsist);
    }

    private static ExtractedCarriage extractFromLiveContraption(
            CarriageContraption contraption,
            Carriage carriage,
            CompoundTag serializedEntity,
            ServerLevel cargoLevel,
            RegistryAccess registries) {
        Direction assemblyDir = contraption.getAssemblyDirection();
        if (assemblyDir == null || assemblyDir.getAxis() == Direction.Axis.Y) {
            assemblyDir = Direction.NORTH;
        }
        Face sourceFace = NeoForgeLevelBlockSpace.toFace(assemblyDir);
        int cwStepsToNorth = BlockStateRotator.cwStepsToNorth(sourceFace);

        Map<Cell, BlockStateData> rotatedBlocks = new LinkedHashMap<>();
        int detectedFloorHeight = BogeyTuning.DEFAULT_HEIGHT;
        boolean floorHeightFound = false;
        TrainCargoManager cargo = carriage != null ? carriage.storage : null;

        for (StructureBlockInfo info : contraption.getBlocks().values()) {
            if (info == null || info.state() == null || info.state().isAir()) {
                continue;
            }
            CompoundTag effectiveNbt = unmountSingleBlockCargo(
                    cargoLevel, cargo, info.pos(), info.state(), info.nbt(), registries);
            BlockStateData migrated = toMigratedBlockStateData(info.state(), effectiveNbt, info.pos());
            if (migrated == null || migrated.isAir()) {
                continue;
            }
            Cell rotatedCell = BlockStateRotator.rotateCell(NeoForgeLevelBlockSpace.toCell(info.pos()), cwStepsToNorth);
            BlockStateData canonicalState = BlockStateRotator.packToCanonicalNorth(migrated, sourceFace);
            rotatedBlocks.put(rotatedCell, canonicalState);

            if (!floorHeightFound) {
                Optional<BogeyCellData> bcd = canonicalState.payloadAs(BogeyCellData.class);
                if (bcd.isPresent()) {
                    detectedFloorHeight = BogeyTuning.clampHeight(bcd.get().floorHeight());
                    floorHeightFound = true;
                }
            }
        }

        List<StickerAttachmentPayload> stickers = extractStickersFromEntityTag(serializedEntity, cwStepsToNorth);
        List<BogeyDefinition> createBogeys = extractFallbackCreateBogeys(carriage);
        if (!floorHeightFound && carriage != null && carriage.leadingBogey() != null) {
            detectedFloorHeight = readBogeyFloorHeight(carriage.leadingBogey().bogeyData, detectedFloorHeight);
        }
        return centerAndPackage(rotatedBlocks, stickers, createBogeys, detectedFloorHeight, false);
    }

    private static ExtractedCarriage extractFromContraptionTag(
            ServerLevel level,
            CompoundTag contraptionTag,
            CompoundTag entityTag,
            Carriage carriage) {
        try {
            Contraption contraption = Contraption.fromNBT(level, contraptionTag, false);
            if (contraption instanceof CarriageContraption cc) {
                return extractFromLiveContraption(cc, carriage, entityTag, level, level.registryAccess());
            }
            if (contraption != null) {
                Map<Cell, BlockStateData> blocks = new LinkedHashMap<>();
                TrainCargoManager cargo = carriage != null ? carriage.storage : null;
                for (StructureBlockInfo info : contraption.getBlocks().values()) {
                    if (info == null || info.state() == null || info.state().isAir()) {
                        continue;
                    }
                    CompoundTag effectiveNbt = unmountSingleBlockCargo(
                            level, cargo, info.pos(), info.state(), info.nbt(), level.registryAccess());
                    BlockStateData migrated = toMigratedBlockStateData(info.state(), effectiveNbt, info.pos());
                    if (migrated != null && !migrated.isAir()) {
                        blocks.put(NeoForgeLevelBlockSpace.toCell(info.pos()), migrated);
                    }
                }
                List<StickerAttachmentPayload> stickers = extractStickersFromEntityTag(entityTag, 0);
                List<BogeyDefinition> createBogeys = extractFallbackCreateBogeys(carriage);
                int floorHeight = carriage != null && carriage.leadingBogey() != null
                        ? readBogeyFloorHeight(carriage.leadingBogey().bogeyData, BogeyTuning.DEFAULT_HEIGHT)
                        : BogeyTuning.DEFAULT_HEIGHT;
                return centerAndPackage(blocks, stickers, createBogeys, floorHeight, false);
            }
        } catch (Exception ex) {
            LOGGER.warn("[HeXie Create Migrate] Failed deserializing Create Contraption NBT", ex);
        }
        return null;
    }

    /**
     * Re-centers blocks and stickers horizontally around {@code (0, y, 0)} (matching {@code CarriageAssemblyBench})
     * so bogey coordinates, coupler {@code routeOffset}, and front/rear extents are strictly symmetric and positive.
     */
    private static ExtractedCarriage centerAndPackage(
            Map<Cell, BlockStateData> blocks,
            List<StickerAttachmentPayload> stickers,
            List<BogeyDefinition> fallbackCreateBogeys,
            int floorHeight,
            boolean reversedInConsist) {
        if (blocks.isEmpty()) {
            return new ExtractedCarriage(Map.of(), List.of(), fallbackCreateBogeys, floorHeight, 4.0, 4.0, reversedInConsist);
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : blocks.keySet()) {
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
        }
        int shiftX = -Math.floorDiv(minX + maxX, 2);
        int shiftZ = -Math.floorDiv(minZ + maxZ, 2);

        Map<Cell, BlockStateData> centeredBlocks;
        List<StickerAttachmentPayload> centeredStickers;
        if (shiftX == 0 && shiftZ == 0) {
            centeredBlocks = blocks;
            centeredStickers = stickers;
        } else {
            centeredBlocks = new LinkedHashMap<>(blocks.size());
            for (Map.Entry<Cell, BlockStateData> e : blocks.entrySet()) {
                Cell c = e.getKey();
                centeredBlocks.put(new Cell(c.x() + shiftX, c.y(), c.z() + shiftZ), e.getValue());
            }
            if (stickers.isEmpty()) {
                centeredStickers = List.of();
            } else {
                centeredStickers = new ArrayList<>(stickers.size());
                for (StickerAttachmentPayload s : stickers) {
                    Cell a = s.anchorCell();
                    Cell shifted = new Cell(a.x() + shiftX, a.y(), a.z() + shiftZ);
                    centeredStickers.add(new StickerAttachmentPayload(
                            s.id(), s.kind(), s.faceDir(), shifted, s.window(), s.decal(), s.revision()));
                }
            }
        }

        int cMinZ = minZ + shiftZ;
        int cMaxZ = maxZ + shiftZ;
        double frontExtent = Math.max(1.0, -cMinZ + 0.5);
        double rearExtent = Math.max(1.0, cMaxZ + 0.5);
        return new ExtractedCarriage(
                centeredBlocks, centeredStickers, fallbackCreateBogeys, floorHeight,
                rearExtent, frontExtent, reversedInConsist);
    }

    private static List<StickerAttachmentPayload> extractStickersFromEntityTag(CompoundTag entityTag, int cwStepsToNorth) {
        if (entityTag == null) {
            return List.of();
        }
        List<StickerAttachmentPayload> raw = new ArrayList<>();
        raw.addAll(LegacySnapshotReader.readStickers(entityTag));
        if (entityTag.contains("WorkingState", Tag.TAG_COMPOUND)) {
            raw.addAll(LegacySnapshotReader.readStickers(entityTag.getCompound("WorkingState")));
        }
        if (entityTag.contains("Contraption", Tag.TAG_COMPOUND)) {
            raw.addAll(LegacySnapshotReader.readStickers(entityTag.getCompound("Contraption")));
        }
        if (raw.isEmpty()) {
            return List.of();
        }
        List<StickerAttachmentPayload> out = new ArrayList<>(raw.size());
        Set<UUID> seen = new HashSet<>();
        for (StickerAttachmentPayload s : raw) {
            if (!seen.add(s.id())) {
                continue;
            }
            Cell rotAnchor = BlockStateRotator.rotateCell(s.anchorCell(), cwStepsToNorth);
            AttachmentData rotAtt = BlockStateRotator.rotateAttachment(AttachmentData.sticker(s), cwStepsToNorth, rotAnchor);
            rotAtt.payloadAs(StickerAttachmentPayload.class).ifPresent(out::add);
        }
        return out;
    }

    private static List<BogeyDefinition> extractFallbackCreateBogeys(Carriage carriage) {
        if (carriage == null) {
            return List.of();
        }
        List<BogeyDefinition> out = new ArrayList<>(2);
        CarriageBogey lead = carriage.leadingBogey();
        CarriageBogey trail = carriage.isOnTwoBogeys() ? carriage.trailingBogey() : null;
        double halfSpacing = trail != null ? Math.max(1.0, carriage.bogeySpacing) * 0.5 : 0.0;
        if (lead != null) {
            out.add(createBogeyToDefinition(lead, -halfSpacing));
        }
        if (trail != null) {
            out.add(createBogeyToDefinition(trail, +halfSpacing));
        }
        return out;
    }

    private static BogeyDefinition createBogeyToDefinition(CarriageBogey bogey, double localZ) {
        String modelId = resolveCreateBogeyModelId(bogey);
        BogeyModel model = findBogeyModel(HexieCore.bogeys(), modelId);
        BuiltinBogeyProfile profile = resolveProfile(modelId);
        Point3 trackPivot = resolveTrackPivot(model);
        boolean reversed = bogey.bogeyData != null && bogey.bogeyData.getBoolean(BogeyTuning.KEY_REVERSED);
        int longTicks = bogey.bogeyData != null
                ? BogeyTuning.clampLongitudinal(bogey.bogeyData.getInt(BogeyTuning.KEY_LONGITUDINAL))
                : 0;
        double z = localZ + longTicks / 16.0;
        Point3 bodyPoint = new Point3(0.5, 0.5, z);
        return new BogeyDefinition(
                UUID.randomUUID(),
                modelId,
                -bodyPoint.z(),
                model != null ? model.geometry() : profile.geometry(),
                model != null ? model.operating() : profile.operating(),
                new BogeyMount(
                        bodyPoint,
                        trackPivot,
                        model != null ? model.type() : profile.mountType(),
                        model != null ? model.lateralLimit() : profile.lateralLimit()),
                reversed);
    }

    private static String resolveCreateBogeyModelId(CarriageBogey bogey) {
        if (bogey == null) {
            return BuiltinBogeyModel.CW2.id().toString();
        }
        CompoundTag data = bogey.bogeyData;
        if (data != null) {
            if (data.contains(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID, Tag.TAG_STRING)) {
                String explicit = data.getString(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID).trim();
                if (!explicit.isBlank()) {
                    return explicit;
                }
            }
            if (data.contains(BlockEntityPayloadCodec.KEY_BOGEY_DATA, Tag.TAG_COMPOUND)) {
                CompoundTag nested = data.getCompound(BlockEntityPayloadCodec.KEY_BOGEY_DATA);
                if (nested.contains(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID, Tag.TAG_STRING)) {
                    String explicit = nested.getString(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID).trim();
                    if (!explicit.isBlank()) {
                        return explicit;
                    }
                }
            }
            if (data.contains("HexieLegacyBogeyBlock", Tag.TAG_STRING)) {
                String legacyBlock = data.getString("HexieLegacyBogeyBlock").trim();
                if (legacyBlock.startsWith("hexie:")) {
                    String path = legacyBlock.substring("hexie:".length());
                    if ("hx_standard_bogey".equals(path)) {
                        return BuiltinBogeyModel.CW2.id().toString();
                    }
                    if (path.endsWith("_bogey")) {
                        String stem = path.substring(0, path.length() - "_bogey".length());
                        for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                            if (m.id().path().equalsIgnoreCase(stem)) {
                                return m.id().toString();
                            }
                        }
                    }
                }
            }
        }
        BogeyStyle style = bogey.getStyle();
        String styleId = (data != null && data.contains(BlockEntityPayloadCodec.KEY_BOGEY_STYLE, Tag.TAG_STRING))
                ? data.getString(BlockEntityPayloadCodec.KEY_BOGEY_STYLE)
                : ((style != null && style.id != null) ? style.id.toString() : "");
        String sizeId = (bogey.getSize() != null && bogey.getSize().id() != null)
                ? bogey.getSize().id().toString()
                : "";
        String normalizedStyle = BogeyStyleMigration.normalizeStyleId(styleId, sizeId);
        if (sizeId.startsWith("hexie:")) {
            String sizePath = sizeId.substring("hexie:".length());
            for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                if (m.id().path().equalsIgnoreCase(sizePath)) {
                    return m.id().toString();
                }
            }
        }
        if ("hexie:loco".equals(normalizedStyle) || "hexie:df11gbogey".equals(normalizedStyle)) {
            return BuiltinBogeyModel.DF11G.id().toString();
        }
        if ("hexie:steambogey".equals(normalizedStyle)) {
            return BuiltinBogeyModel.QJ.id().toString();
        }
        if ("hexie:crhbogey".equals(normalizedStyle)) {
            return BuiltinBogeyModel.DT206.id().toString();
        }
        return BuiltinBogeyModel.CW2.id().toString();
    }

    private static List<BogeyDefinition> buildBogeys(
            CarriageBlockSpace space,
            ExtractedCarriage car,
            BogeyRegistry bogeyRegistry) {
        List<BogeyDefinition> bogeys = new ArrayList<>();
        for (BogeySupportResolver.ResolvedSupport support : BogeySupportResolver.enumerateSupports(space, bogeyRegistry)) {
            String modelId = resolveSupportModelId(support);
            BogeyModel model = findBogeyModel(bogeyRegistry, modelId);
            BuiltinBogeyProfile profile = resolveProfile(modelId);
            Point3 trackPivot = resolveTrackPivot(model);
            Cell mount = support.mountCell();
            Point3 disp = BogeyTuning.longitudinalDisplacement(support.xAxis(), support.bogeyData().longitudinal());
            Point3 bodyPoint = new Point3(mount.x() + 0.5 + disp.x(), mount.y() + 0.5, mount.z() + 0.5 + disp.z());
            bogeys.add(new BogeyDefinition(
                    UUID.randomUUID(),
                    modelId,
                    -bodyPoint.z(),
                    model != null ? model.geometry() : profile.geometry(),
                    model != null ? model.operating() : profile.operating(),
                    new BogeyMount(
                            bodyPoint,
                            trackPivot,
                            model != null ? model.type() : profile.mountType(),
                            model != null ? model.lateralLimit() : profile.lateralLimit()),
                    support.bogeyData().reversed()));
        }
        if (!bogeys.isEmpty()) {
            return bogeys;
        }
        if (!car.fallbackCreateBogeys().isEmpty()) {
            return car.fallbackCreateBogeys();
        }

        BuiltinBogeyProfile fallback = BuiltinBogeyProfile.CW2;
        double halfWheelbase = Math.max(2.0, (car.halfLengthFront() + car.halfLengthRear()) * 0.35);
        Point3 trackPivot = new Point3(0.0, DEFAULT_TRACK_PIVOT_Y, 0.0);
        bogeys.add(new BogeyDefinition(UUID.randomUUID(), "hexie:cw2", -halfWheelbase,
                fallback.geometry(), fallback.operating(),
                new BogeyMount(new Point3(0.5, 0.5, halfWheelbase), trackPivot,
                        fallback.mountType(), fallback.lateralLimit())));
        bogeys.add(new BogeyDefinition(UUID.randomUUID(), "hexie:cw2", +halfWheelbase,
                fallback.geometry(), fallback.operating(),
                new BogeyMount(new Point3(0.5, 0.5, -halfWheelbase), trackPivot,
                        fallback.mountType(), fallback.lateralLimit())));
        return bogeys;
    }

    private static List<CouplingEndpoint> buildCouplers(CarriageBlockSpace space, CouplerRegistry couplerRegistry) {
        List<CouplingEndpoint> endpoints = new ArrayList<>();
        for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (state == null || state.isAir()) {
                continue;
            }
            // Prefer the block's actual facing property (NORTH/SOUTH) in canonical carriage space;
            // fall back to cell.z() <= 0 -> NORTH, cell.z() > 0 -> SOUTH only if facing is absent or lateral.
            String rawFacing = state.properties().get("facing");
            CouplingFacing outwardFacing;
            if ("north".equalsIgnoreCase(rawFacing)) {
                outwardFacing = CouplingFacing.NORTH;
            } else if ("south".equalsIgnoreCase(rawFacing)) {
                outwardFacing = CouplingFacing.SOUTH;
            } else {
                outwardFacing = cell.z() <= 0 ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
            }
            CouplerType regType = couplerRegistry != null ? couplerRegistry.findType(state.blockId()).orElse(null) : null;
            if (regType != null) {
                String modelName = CouplerAdapter.canonicalizeModel(regType.model());
                endpoints.add(new CouplingEndpoint(
                        UUID.randomUUID(),
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                        outwardFacing,
                        regType.axis(),
                        regType.start(),
                        regType.complete(),
                        regType.kind(),
                        regType.maxExtension(),
                        modelName,
                        null));
                continue;
            }
            Optional<CouplerCatalog.ResolvedDefinition> dp = Optional.empty();
            try {
                dp = CouplerCatalog.instance().resolve(state);
            } catch (IllegalArgumentException ignored) {}
            if (dp.isPresent()) {
                CouplerCatalog.ResolvedDefinition def = dp.get();
                CouplingFacing dpFacing = switch (def.direction()) {
                    case NORTH -> CouplingFacing.NORTH;
                    case EAST -> CouplingFacing.EAST;
                    case SOUTH -> CouplingFacing.SOUTH;
                    case WEST -> CouplingFacing.WEST;
                    default -> outwardFacing;
                };
                endpoints.add(new CouplingEndpoint(
                        UUID.randomUUID(),
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                        dpFacing,
                        new CouplingEndpoint.Axis(def.axis().x(), def.axis().z()),
                        def.start(),
                        def.complete(),
                        CouplingKind.RIGID,
                        def.maxExtension(),
                        CouplerAdapter.canonicalizeModel(def.model()),
                        null));
                continue;
            }
            String defaultModel = state.blockId().isHexie() ? COUPLER_BLOCK_DEFAULTS.get(state.blockId().path()) : null;
            if (defaultModel != null) {
                double reach = CouplingEndpoint.DEFAULT_MAX_EXTENSION;
                endpoints.add(new CouplingEndpoint(
                        UUID.randomUUID(),
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                        outwardFacing,
                        new CouplingEndpoint.Axis(0.0, 0.0),
                        new Point3(0.0, 0.5, -reach * 0.4),
                        new Point3(0.0, 0.5, -reach),
                        CouplingKind.RIGID,
                        reach,
                        CouplerAdapter.canonicalizeModel(defaultModel),
                        null));
            }
        }
        return endpoints;
    }

    /** Matches {@code DeployAndPickupService.findOrSyntheticEndpoint}: extreme routeOffset for NORTH/SOUTH. */
    private static CouplingEndpoint pickExtremeEndpoint(
            List<CouplingEndpoint> endpoints,
            CouplingFacing preferredFacing,
            Set<UUID> used) {
        if (endpoints == null || endpoints.isEmpty()) {
            return null;
        }
        CouplingEndpoint best = null;
        for (CouplingEndpoint ep : endpoints) {
            if (used.contains(ep.id()) || ep.facing() != preferredFacing) {
                continue;
            }
            if (best == null) {
                best = ep;
            } else if (preferredFacing == CouplingFacing.NORTH) {
                if (ep.routeOffset() > best.routeOffset()) {
                    best = ep;
                }
            } else if (preferredFacing == CouplingFacing.SOUTH) {
                if (ep.routeOffset() < best.routeOffset()) {
                    best = ep;
                }
            }
        }
        return best;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static BlockStateData toMigratedBlockStateData(RawBlock raw, BlockPos snapshotOrigin) {
        String effectiveName = raw.blockName();
        Map<String, String> effectiveProps = new LinkedHashMap<>(raw.properties());
        CompoundTag effectiveBeTag = raw.blockEntityTag() != null ? raw.blockEntityTag().copy() : null;

        // Remap retired legacy Simurail physical head/bogey block IDs directly to native equivalents.
        if ("hexie:crh2a_physical_head".equals(effectiveName)) {
            effectiveName = "hexie:crh2a_head";
        } else if ("hexie:crh2a_physical_head_bogey".equals(effectiveName)) {
            effectiveName = "hexie:crh_bogey";
            if (effectiveBeTag == null) {
                effectiveBeTag = new CompoundTag();
            }
            effectiveBeTag.putString(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID, BuiltinBogeyModel.DT206.id().toString());
        }

        BlockId blockId;
        try {
            blockId = BlockId.parse(effectiveName);
        } catch (IllegalArgumentException ex) {
            return BlockStateData.AIR;
        }
        upgradeLegacyBlockProperties(blockId, effectiveProps);
        BlockState mcState = resolveMinecraftBlockState(blockId, effectiveProps);
        if (mcState != null) {
            // Backfill any newly added block-state properties missing from older snapshots.
            for (Property<?> prop : mcState.getProperties()) {
                effectiveProps.putIfAbsent(prop.getName(), propertyValueName(mcState, prop));
            }
        }
        // Use world-space BlockPos (from BE x/y/z or snapshotOrigin + localPos) so WorkbenchNbtCodec
        // converts absolute wb_anchor / wb_colliders into exact relative offsets without shifting by -origin.
        BlockPos decodePos = resolveWorldDecodePos(effectiveBeTag, snapshotOrigin, raw.localPos());
        Optional<CellPayload> payload = (effectiveBeTag != null && !effectiveBeTag.isEmpty())
                ? BlockEntityPayloadCodec.read(mcState, effectiveBeTag, decodePos)
                : Optional.empty();
        BlockStateData data = new BlockStateData(blockId, effectiveProps, payload);
        return MissingBlockMigration.migrate(
                data,
                MissingBlockMigration.BlockCapabilities.ofKnownBlocks(LegacyCreateTrainMigrator::isKnownBlockId))
                .migrated();
    }

    private static BlockStateData toMigratedBlockStateData(BlockState state, CompoundTag beTag, BlockPos pos) {
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockId id = new BlockId(rl.getNamespace(), rl.getPath());
        Map<String, String> props = new LinkedHashMap<>();
        for (Property<?> prop : state.getProperties()) {
            props.put(prop.getName(), propertyValueName(state, prop));
        }
        BlockPos decodePos = resolveWorldDecodePos(beTag, null, pos);
        Optional<CellPayload> payload = (beTag != null && !beTag.isEmpty())
                ? BlockEntityPayloadCodec.read(state, beTag, decodePos)
                : Optional.empty();
        BlockStateData data = new BlockStateData(id, props, payload);
        return MissingBlockMigration.migrate(
                data,
                MissingBlockMigration.BlockCapabilities.ofKnownBlocks(LegacyCreateTrainMigrator::isKnownBlockId))
                .migrated();
    }

    private static BlockPos resolveWorldDecodePos(CompoundTag beTag, BlockPos snapshotOrigin, BlockPos localPos) {
        if (beTag != null && beTag.contains("x", Tag.TAG_INT)
                && beTag.contains("y", Tag.TAG_INT)
                && beTag.contains("z", Tag.TAG_INT)) {
            return new BlockPos(beTag.getInt("x"), beTag.getInt("y"), beTag.getInt("z"));
        }
        if (snapshotOrigin != null && localPos != null) {
            return snapshotOrigin.offset(localPos);
        }
        return localPos;
    }

    /** Applies H:\hexie CarriageSnapshotNbt additive property upgrades for older <= 1.1.3 snapshots. */
    private static void upgradeLegacyBlockProperties(BlockId blockId, Map<String, String> props) {
        if (blockId == null || !blockId.isHexie() || props == null) {
            return;
        }
        String path = blockId.path();
        if ("ss7d_carport_mid".equals(path)) {
            props.putIfAbsent("appearance", "plain");
            props.putIfAbsent("hinge", "left");
        } else if ("ss7d_floor".equals(path)) {
            props.putIfAbsent("equipment", "0");
        } else if ("crh2a_endface".equals(path)) {
            props.putIfAbsent("variant", "original");
        }
        if (path.endsWith("_bogey")) {
            props.putIfAbsent("head_mounted", "false");
        }
    }

    /** Merges HeXieMotion.CabModules live controls & TimetableExecution into matching console blocks. */
    private static void applyLegacyCabModules(
            Map<BlockPos, RawBlock> effective, Map<BlockPos, LegacyCabModule> cabModules) {
        if (effective == null || cabModules == null || cabModules.isEmpty()) {
            return;
        }
        for (Map.Entry<BlockPos, LegacyCabModule> entry : cabModules.entrySet()) {
            RawBlock existing = effective.get(entry.getKey());
            if (existing == null) {
                continue;
            }
            LegacyCabModule mod = entry.getValue();
            CompoundTag merged = existing.blockEntityTag() != null
                    ? existing.blockEntityTag().copy()
                    : new CompoundTag();
            if (mod.controlsTag() != null && !mod.controlsTag().isEmpty()) {
                merged.put(BlockEntityPayloadCodec.KEY_CAB_CONTROLS, mod.controlsTag().copy());
            }
            if (mod.timetableExecutionTag() != null && !mod.timetableExecutionTag().isEmpty()) {
                CompoundTag ttExec = mod.timetableExecutionTag();
                if (ttExec.contains(BlockEntityPayloadCodec.KEY_PENDING_TIMETABLE, Tag.TAG_COMPOUND)) {
                    CompoundTag pending = ttExec.getCompound(BlockEntityPayloadCodec.KEY_PENDING_TIMETABLE).copy();
                    if (!pending.isEmpty()) {
                        merged.put(BlockEntityPayloadCodec.KEY_PENDING_TIMETABLE, pending);
                    }
                } else if (ttExec.contains("Schedule", Tag.TAG_COMPOUND)) {
                    CompoundTag pending = ttExec.getCompound("Schedule").copy();
                    pending.put("CabTimetableExecution", ttExec.copy());
                    merged.put(BlockEntityPayloadCodec.KEY_PENDING_TIMETABLE, pending);
                }
            }
            effective.put(entry.getKey(), new RawBlock(
                    existing.localPos(), existing.blockName(), existing.properties(), merged));
        }
    }

    /**
     * Unmounts legacy Create {@link TrainCargoManager} (or {@code WorkingState} item/fluid storage)
     * back into each mounted container BlockEntity tag so chests/vaults/tanks keep all items and fluids.
     */
    private static void unmountLegacyCargoIntoRawBlocks(
            Map<BlockPos, RawBlock> effective,
            ServerLevel level,
            Carriage legacyCarriage,
            CompoundTag workingState,
            RegistryAccess registries) {
        if (effective == null || effective.isEmpty() || level == null || registries == null) {
            return;
        }
        TrainCargoManager cargo = legacyCarriage != null ? legacyCarriage.storage : null;
        if (cargo == null && workingState != null
                && !workingState.getBoolean("CargoInCarriage")
                && (workingState.contains("items") || workingState.contains("fluids"))) {
            try {
                TrainCargoManager parsed = new TrainCargoManager();
                parsed.read(workingState, registries, false, null);
                cargo = parsed;
            } catch (Throwable ignored) {
                cargo = null;
            }
        }
        if (cargo == null) {
            return;
        }
        for (Map.Entry<BlockPos, RawBlock> entry : new ArrayList<>(effective.entrySet())) {
            RawBlock rb = entry.getValue();
            BlockId id;
            try {
                id = BlockId.parse(rb.blockName());
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (id.isHexie()) {
                continue;
            }
            BlockState mcState = resolveMinecraftBlockState(id, rb.properties());
            if (mcState == null || mcState.isAir()) {
                continue;
            }
            CompoundTag updated = unmountSingleBlockCargo(
                    level, cargo, rb.localPos(), mcState, rb.blockEntityTag(), registries);
            if (updated != rb.blockEntityTag()) {
                effective.put(entry.getKey(), new RawBlock(
                        rb.localPos(), rb.blockName(), rb.properties(), updated));
            }
        }
    }

    private static CompoundTag unmountSingleBlockCargo(
            ServerLevel level,
            TrainCargoManager cargo,
            BlockPos localPos,
            BlockState mcState,
            CompoundTag prevTag,
            RegistryAccess registries) {
        if (level == null || cargo == null || mcState == null || registries == null) {
            return prevTag;
        }
        Block block = mcState.getBlock();
        if (MountedItemStorageType.REGISTRY.get(block) == null
                && MountedFluidStorageType.REGISTRY.get(block) == null) {
            return prevTag;
        }
        if (!(block instanceof EntityBlock eb)) {
            return prevTag;
        }
        try {
            BlockEntity tempBe = eb.newBlockEntity(localPos, mcState);
            if (tempBe == null) {
                return prevTag;
            }
            tempBe.setLevel(level);
            if (prevTag != null && !prevTag.isEmpty()) {
                tempBe.loadWithComponents(prevTag, registries);
            }
            cargo.unmount(level, new StructureBlockInfo(localPos, mcState, prevTag), localPos, tempBe);
            CompoundTag out = tempBe.saveWithoutMetadata(registries);
            if (prevTag != null) {
                if (prevTag.contains("id", Tag.TAG_STRING)) out.putString("id", prevTag.getString("id"));
                if (prevTag.contains("x", Tag.TAG_INT)) out.putInt("x", prevTag.getInt("x"));
                if (prevTag.contains("y", Tag.TAG_INT)) out.putInt("y", prevTag.getInt("y"));
                if (prevTag.contains("z", Tag.TAG_INT)) out.putInt("z", prevTag.getInt("z"));
            }
            return out;
        } catch (Throwable ignored) {
            return prevTag;
        }
    }

    /** Registers owner-keyed asset leases for all paints, stickers, and workbench blobs on a migrated carriage. */
    private static void registerMigratedCarriageAssetLeases(UUID carriageId, CarriageBlockSpace space) {
        if (carriageId == null || space == null) {
            return;
        }
        Set<String> hashes = new java.util.LinkedHashSet<>();
        for (BlockStateData state : space.cells().values()) {
            if (state == null || state.payload().isEmpty()) {
                continue;
            }
            CellPayload payload = state.payload().get();
            for (AssetHash h : payload.referencedAssets()) {
                hashes.add(h.hex());
            }
            if (payload instanceof willow.train.hexie.base.space.payload.ModelWorkbenchCellData wb) {
                for (AssetHash h : CustomArchiveParticipant.collectTransitiveWorkbenchTextures(
                        wb, ah -> FreePaintServerStore.getAsset(ah.hex()))) {
                    hashes.add(h.hex());
                }
            }
        }
        for (AttachmentData att : space.allAttachments()) {
            for (AssetHash h : att.referencedAssets()) {
                hashes.add(h.hex());
            }
        }
        if (!hashes.isEmpty()) {
            FreePaintServerStore.upsertCarriageHashes(carriageId, hashes);
        }
    }

    private static boolean isKnownBlockId(BlockId id) {
        if (id == null) {
            return false;
        }
        ResourceLocation rl = ResourceLocation.tryParse(id.toString());
        return rl != null && BuiltInRegistries.BLOCK.containsKey(rl);
    }

    private static BlockState resolveMinecraftBlockState(BlockId id, Map<String, String> props) {
        ResourceLocation rl = ResourceLocation.tryParse(id.toString());
        if (rl == null || !BuiltInRegistries.BLOCK.containsKey(rl)) {
            return null;
        }
        Block block = BuiltInRegistries.BLOCK.get(rl);
        BlockState state = block.defaultBlockState();
        if (props != null && !props.isEmpty()) {
            for (Map.Entry<String, String> e : props.entrySet()) {
                Property<?> prop = block.getStateDefinition().getProperty(e.getKey());
                if (prop != null) {
                    state = applyProperty(state, prop, e.getValue());
                }
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> prop, String value) {
        return prop.getValue(value).map(v -> state.setValue(prop, v)).orElse(state);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propertyValueName(BlockState state, Property<T> prop) {
        return prop.getName((T) state.getValue(prop));
    }

    private static Map<Cell, BlockStateData> markAssembledBlocks(Map<Cell, BlockStateData> blocks) {
        Map<Cell, BlockStateData> out = new LinkedHashMap<>(blocks.size());
        for (Map.Entry<Cell, BlockStateData> e : blocks.entrySet()) {
            BlockStateData st = e.getValue();
            if (st != null && st.properties().containsKey("assembled") && !"true".equals(st.properties().get("assembled"))) {
                st = st.withProperty("assembled", "true");
            }
            out.put(e.getKey(), st);
        }
        return out;
    }

    private static boolean hasHexieBogey(CarriageBogey bogey) {
        if (bogey == null) {
            return false;
        }
        BogeyStyle style = bogey.getStyle();
        if (style != null && style.id != null && "hexie".equals(style.id.getNamespace())) {
            return true;
        }
        if (bogey.bogeyData == null) {
            return false;
        }
        if (bogey.bogeyData.contains("HexieLegacyBogeyBlock", Tag.TAG_STRING)
                && bogey.bogeyData.getString("HexieLegacyBogeyBlock").startsWith("hexie:")) {
            return true;
        }
        if (bogey.bogeyData.contains(BlockEntityPayloadCodec.KEY_BOGEY_STYLE, Tag.TAG_STRING)
                && bogey.bogeyData.getString(BlockEntityPayloadCodec.KEY_BOGEY_STYLE).startsWith("hexie:")) {
            return true;
        }
        return bogey.bogeyData.contains(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID)
                || bogey.bogeyData.contains(BogeyTuning.KEY_FLOOR_HEIGHT);
    }

    private static boolean isHexieBlockState(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && "hexie".equals(id.getNamespace());
    }

    private static boolean contraptionNbtContainsHexie(CompoundTag contraptionTag) {
        if (contraptionTag == null) {
            return false;
        }
        if (contraptionTag.contains("Blocks", Tag.TAG_COMPOUND)) {
            CompoundTag blocks = contraptionTag.getCompound("Blocks");
            if (blocks.contains("Palette", Tag.TAG_LIST)) {
                var palette = blocks.getList("Palette", Tag.TAG_COMPOUND);
                for (int i = 0; i < palette.size(); i++) {
                    String name = palette.getCompound(i).getString("Name");
                    if (name.startsWith("hexie:")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static ServerLevel resolveTrainLevel(MinecraftServer server, Train train, CreateTrainLegacyLink link) {
        if (link != null && link.motionDimension() != null && !link.motionDimension().isBlank()) {
            ResourceLocation dimRl = ResourceLocation.tryParse(link.motionDimension());
            if (dimRl != null) {
                for (ServerLevel sl : server.getAllLevels()) {
                    if (sl.dimension().location().equals(dimRl)) {
                        return sl;
                    }
                }
            }
        }
        if (train != null && train.carriages != null && !train.carriages.isEmpty()) {
            List<ResourceKey<Level>> dims = train.getPresentDimensions();
            if (dims != null && !dims.isEmpty()) {
                ServerLevel sl = server.getLevel(dims.get(0));
                if (sl != null) {
                    return sl;
                }
            }
            CarriageBogey lead = train.carriages.get(0).leadingBogey();
            if (lead != null && lead.getDimension() != null) {
                ServerLevel sl = server.getLevel(lead.getDimension());
                if (sl != null) {
                    return sl;
                }
            }
        }
        return server.overworld();
    }

    private static int readBogeyFloorHeight(CompoundTag bogeyData, int fallback) {
        if (bogeyData == null) {
            return fallback;
        }
        if (bogeyData.contains(BogeyTuning.KEY_FLOOR_HEIGHT)) {
            return BogeyTuning.clampHeight(bogeyData.getInt(BogeyTuning.KEY_FLOOR_HEIGHT));
        }
        if (bogeyData.contains(BlockEntityPayloadCodec.KEY_BOGEY_DATA, Tag.TAG_COMPOUND)) {
            CompoundTag nested = bogeyData.getCompound(BlockEntityPayloadCodec.KEY_BOGEY_DATA);
            if (nested.contains(BogeyTuning.KEY_FLOOR_HEIGHT)) {
                return BogeyTuning.clampHeight(nested.getInt(BogeyTuning.KEY_FLOOR_HEIGHT));
            }
        }
        return fallback;
    }

    private static String resolveSupportModelId(BogeySupportResolver.ResolvedSupport support) {
        String id = support.bogeyData().bogeyTypeId();
        if (id != null && !id.isBlank()) {
            return id.trim();
        }
        return BuiltinBogeyModel.CW2.id().toString();
    }

    private static BogeyModel findBogeyModel(BogeyRegistry registry, String modelId) {
        if (registry == null || modelId == null || modelId.isBlank()) {
            return null;
        }
        try {
            return registry.find(BlockId.parse(modelId)).map(BogeyType::model).orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Point3 resolveTrackPivot(BogeyModel model) {
        if (model == null) {
            return new Point3(0.0, DEFAULT_TRACK_PIVOT_Y, 0.0);
        }
        return model.pivot().plus(new Point3(0.0, model.blockCenterHeight(), 0.0));
    }

    private static BuiltinBogeyProfile resolveProfile(String modelId) {
        if (modelId != null) {
            for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                if (m.id().toString().equals(modelId) || m.id().path().equals(modelId)) {
                    return m.profile();
                }
            }
        }
        return BuiltinBogeyProfile.CW2;
    }

    private static BlockState pickReplacementFloorBlock(ServerLevel level, BlockPos pos) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockState neighbor = level.getBlockState(pos.relative(dir));
            if (!neighbor.isAir()
                    && !(neighbor.getBlock() instanceof StandaloneBogeyBlock)
                    && neighbor.isCollisionShapeFullBlock(level, pos.relative(dir))) {
                return neighbor;
            }
        }
        return Blocks.IRON_BLOCK.defaultBlockState();
    }
}
