package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.trains.RailwaySavedData;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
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
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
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
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.CreateTrainLegacyLink;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.DimensionSnapshots;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.LegacyCabModule;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.LegacyRouteNode;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.LegacySavedRoute;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.RawBlock;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.RuntimeCarriageEntry;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.SavedBodyPose;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.SnapshotAssembly;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.SnapshotCarriage;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;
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
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackNetwork;

/** Converts only legacy CompatibilityTrain records isolated from Create during deserialization. */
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
            boolean reversedInConsist,
            int centerShiftX,
            int centerShiftZ,
            DerailState.DerailedPose preservedDerailedPose) {
        ExtractedCarriage withPreservedDerailedPose(DerailState.DerailedPose pose) {
            return new ExtractedCarriage(
                    canonicalBlocks, canonicalStickers, fallbackCreateBogeys, floorHeight,
                    halfLengthRear, halfLengthFront, reversedInConsist, centerShiftX, centerShiftZ, pose);
        }
    }

    private record TrackPlacement(
            String dimensionId,
            List<DirectedEdge> explicitEdges,
            DirectedEdge edge,
            double bogeyMidpointDistanceMeters,
            Point3 fallbackWorldPos) {}

    private record LinkedCreateCarriage(
            Train ownerTrain,
            Carriage carriage,
            CompoundTag serializedEntity) {}

    private LegacyCreateTrainMigrator() {}

    public static int pending(MinecraftServer server) {
        LegacyTrainInbox inbox = inbox(RailwaySavedData.load(server));
        return inbox == null ? 0 : inbox.pending();
    }

    private static LegacyTrainInbox inbox(RailwaySavedData data) {
        return ((LegacyTrainInbox.Holder) (Object) data).hexie$inbox();
    }

    /** The only source of candidates is the tagged subset separated during Create's own load. */
    public static MigrationResult migrateServer(MinecraftServer server) {
        RailwaySavedData data = RailwaySavedData.load(server);
        LegacyTrainInbox inbox = inbox(data);
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (inbox == null || inbox.isEmpty() || sim == null) return new MigrationResult(0, 0);

        LegacyMigrationSavedData state = LegacyMigrationSavedData.getOrCreate(server);
        LegacyAssetMigrator assets = new LegacyAssetMigrator(server);
        Map<UUID, SnapshotCarriage> snapshots = new HashMap<>();
        Map<UUID, SnapshotAssembly> assemblies = new HashMap<>();
        for (DimensionSnapshots dim : LegacySnapshotReader.readManagedSnapshots(server, inbox).values()) {
            snapshots.putAll(dim.carriages());
            assemblies.putAll(dim.assemblies());
        }

        int migrated = 0;
        for (var group : inbox.groups().entrySet()) {
            UUID owner = group.getKey();
            try {
                migrateGroup(server, sim, state, data, inbox, owner, group.getValue(), snapshots, assemblies, assets);
                inbox.complete(owner);
                data.setDirty();
                migrated += group.getValue().size();
            } catch (Exception ex) {
                LOGGER.warn("[HeXie Create Migrate] Retained managed group {} for retry: {}", owner, ex.getMessage(), ex);
            }
        }
        if (migrated > 0) {
            state.recordSessionTrains(migrated);
            NeoForgeHexieServerState.markSavedDirty();
        }
        LOGGER.info("[HeXie Create Migrate] Migrated {} managed train(s), {} pending.", migrated, inbox.pending());
        state.recordAssets(assets.imported(), inbox.isEmpty());
        return new MigrationResult(migrated, assets.imported());
    }

    private record Plan(UUID id, LegacyFormation formation, List<ExtractedCarriage> cars,
                        TrackPlacement placement, boolean derailed, double speed, CompoundTag source,
                        boolean hasNativeSchedule) {}

    private static void migrateGroup(
            MinecraftServer server, TrainSimulationWorld sim, LegacyMigrationSavedData state,
            RailwaySavedData data, LegacyTrainInbox inbox, UUID ownerId, List<CompoundTag> tags,
            Map<UUID, SnapshotCarriage> snapshots, Map<UUID, SnapshotAssembly> assemblies, LegacyAssetMigrator assets) throws IOException {
        var links = new LinkedHashMap<UUID, CreateTrainLegacyLink>();
        var cars = new LinkedHashMap<UUID, LinkedCreateCarriage>();
        var sourceIds = new ArrayList<List<UUID>>();
        var rawTrains = new HashMap<UUID, CompoundTag>();
        var scheduleHolders = new HashMap<UUID, CompoundTag>();
        var derailedCars = new HashSet<UUID>();
        Map<UUID, Map<BlockPos, LegacyCabModule>> cabs = new HashMap<>();
        DimensionPalette dimensions = DimensionPalette.read(inbox.palette());
        for (CompoundTag raw : tags) {
            var link = LegacySnapshotReader.readTrain(raw);
            if (links.put(link.createTrainId(), link) != null || data.getTrains().containsKey(link.createTrainId()))
                throw new IllegalArgumentException("Duplicate train ID " + link.createTrainId());
            List<UUID> ids = link.carriageIds();
            SnapshotAssembly assembly = assemblies.get(link.assemblyId());
            if (ids.isEmpty() && !raw.contains("HeXieCarriages") && assembly != null) ids = assembly.carriageIds();
            ListTag savedCars = raw.getList("Carriages", Tag.TAG_COMPOUND);
            if (ids.isEmpty() || ids.size() != savedCars.size())
                throw new IllegalArgumentException("Incomplete carriage references for " + link.createTrainId());

            rawTrains.put(link.createTrainId(), raw);
            if (raw.getBoolean("Derailed")) derailedCars.addAll(ids);
            derailedCars.addAll(link.derailedCarriages());
            if (raw.getCompound("Runtime").contains("Schedule", Tag.TAG_COMPOUND)) {
                int holder = Math.clamp(raw.getInt("ScheduleHolderIndex"), 0, ids.size() - 1);
                scheduleHolders.put(ids.get(holder), raw);
            }
            // Train.read reserves Station as a side effect. Only the live shadow may do that.
            CompoundTag offline = raw.copy();
            offline.remove("Station");
            offline.remove("Navigation");
            Train train = Train.read(offline, server.registryAccess(), data.getTrackNetworks(), dimensions);
            sourceIds.add(ids);
            for (int i = 0; i < ids.size(); i++) {
                UUID id = ids.get(i);
                if (sim.consists().definition(id).isPresent())
                    throw new IllegalStateException("Existing HeXie carriage " + id);
                cars.put(id, new LinkedCreateCarriage(train, train.carriages.get(i),
                        savedCars.getCompound(i).getCompound("Entity")));
            }
            for (var cab : link.cabModules()) {
                cabs.computeIfAbsent(cab.carriageId(), ignored -> new LinkedHashMap<>()).put(cab.localPos(), cab);
            }
        }
        if (!cars.keySet().containsAll(derailedCars))
            throw new IllegalArgumentException("Unknown derailed carriage in group " + ownerId);
        var owner = links.get(ownerId);
        if (owner == null) throw new IllegalArgumentException("Missing motion owner " + ownerId);
        var formations = LegacyFormation.plan(owner, sourceIds);
        Map<UUID, RuntimeCarriageEntry> runtime = new HashMap<>();
        for (var car : owner.runtimeCarriages()) runtime.put(car.carriageId(), car);
        List<Plan> plans = new ArrayList<>();
        Set<UUID> plannedIds = new HashSet<>();
        for (var formation : formations) {
            var lead = cars.get(formation.cars().getFirst());
            Train train = lead.ownerTrain();
            var link = links.get(train.id);
            var level = resolveTrainLevel(server, train, owner);
            String dim = level.dimension().location().toString();
            boolean flip = !link.nativeWheels();
            List<ExtractedCarriage> extracted = new ArrayList<>();
            List<RuntimeCarriageEntry> orderedRuntime = new ArrayList<>();
            for (UUID id : formation.cars()) {
                var linked = cars.get(id);
                var src = owner.carriageSources().get(id);
                var asm = assemblies.get(src != null && src.assemblyId() != null
                        ? src.assemblyId() : links.get(linked.ownerTrain().id).assemblyId());
                Direction forward = src != null && src.modelForward() != null ? src.modelForward()
                        : asm != null ? asm.forward() : src != null ? src.forward() : Direction.NORTH;
                boolean reversed = src != null && src.forward() != null && forward == src.forward().getOpposite();
                var snapshot = snapshots.get(id);
                var entity = linked.serializedEntity();
                var working = entity.contains("WorkingState", Tag.TAG_COMPOUND) ? entity.getCompound("WorkingState") : null;
                var car = snapshot != null
                        ? extractFromSnapshot(snapshot, forward, reversed, working, cabs.get(id), level,
                                linked.carriage(), server.registryAccess())
                        : extractFromLinkedCreateCarriage(linked, level, dim, forward, reversed,
                                cabs.get(id), server.registryAccess());
                if (car == null || car.canonicalBlocks().isEmpty())
                    throw new IllegalStateException("Missing carriage structure " + id);
                if (cabs.containsKey(id)) verifyConsoleSchedules(id, car, cabs.get(id));
                var rc = runtime.get(id);
                if (rc != null) orderedRuntime.add(rc);
                var pose = resolveSavedDerailedPose(rc == null ? null : rc.savedBodyPose(), linked,
                        linked.ownerTrain(), car.centerShiftX(), car.centerShiftZ(), car.reversedInConsist(), flip);
                extracted.add(car.withPreservedDerailedPose(pose));
            }
            boolean derailed = formation.cars().stream().anyMatch(derailedCars::contains);
            CompoundTag scheduleSource = null;
            for (UUID id : formation.cars()) {
                if (!scheduleHolders.containsKey(id)) continue;
                if (scheduleSource != null) throw new IllegalStateException("Multiple native schedules in one consist");
                scheduleSource = scheduleHolders.get(id);
            }
            TrackPlacement placement = null;
            if (!derailed && owner.savedRoute() != null && !orderedRuntime.isEmpty())
                placement = resolveSavedRoutePlacement(owner.savedRoute(), orderedRuntime.getFirst(), orderedRuntime, dim);
            boolean onSavedRoute = placement != null && (!placement.explicitEdges().isEmpty() || placement.edge() != null);
            if (!derailed && !onSavedRoute) {
                var rear = formation.cars().size() > 1 ? cars.get(formation.cars().get(1)).carriage() : null;
                placement = resolveCreateTrainTrackPlacement(train, lead.carriage(), rear, dim, flip);
            }
            if (placement == null) placement = new TrackPlacement(dim, List.of(), null, 0, null);
            double speed = onSavedRoute ? orderedRuntime.getFirst().savedSpeedMps() : train.speed * (flip ? -20 : 20);
            if (derailed || !Double.isFinite(speed) || Math.abs(speed) > 250) speed = 0;
            UUID id = train.id;
            if (!plannedIds.add(id)) {
                id = UUID.nameUUIDFromBytes(("hexie:split:" + formation.cars().getFirst()).getBytes(StandardCharsets.UTF_8));
                if (!plannedIds.add(id)) throw new IllegalStateException("Duplicate migration target " + id);
            }
            if (sim.consists().consist(id).isPresent()) throw new IllegalStateException("Train ID already in use " + id);
            plans.add(new Plan(id, formation, extracted, placement, derailed, speed,
                    scheduleSource != null ? scheduleSource : rawTrains.get(train.id), scheduleSource != null));
        }

        // Back up the scoped, untouched input before the first change. Failed groups also remain in create_tracks.
        inbox.backup(server.getWorldPath(LevelResource.ROOT), ownerId, tags);
        Map<UUID, Set<String>> leases = new HashMap<>();
        try {
            for (Plan plan : plans) {
                ConsistTopology result = spawnNativeConsist(sim, plan, runtime);
                if (result == null || !result.orderedCarriages().equals(plan.formation().cars()))
                    throw new IllegalStateException("Could not place all carriages for " + plan.id());
                for (UUID cid : result.orderedCarriages()) {
                    Set<String> hashes = assets.prepare(sim.consists().blockSpace(cid).orElseThrow());
                    if (!hashes.isEmpty()) leases.put(cid, hashes);
                }
            }
            for (Plan plan : plans) {
                CreateShadowTrainManager.stageMigratedTrainState(
                        server, plan.id(), plan.source(), plan.hasNativeSchedule(), plan.derailed());
            }
            leases.forEach(FreePaintServerStore::upsertCarriageHashes);
        } catch (IOException | RuntimeException failure) {
            leases.keySet().forEach(FreePaintServerStore::releaseCarriage);
            for (Plan plan : plans) {
                CreateShadowTrainManager.cancelStagedMigration(server, plan.id());
                if (sim.consists().consist(plan.id()).isPresent())
                    sim.consists().pickUpConsistWithMagnetoOpticalDisc(plan.id());
            }
            throw failure;
        }
        for (UUID cid : cars.keySet()) {
            if (snapshots.containsKey(cid)) state.markSnapshotMigrated(cid);
        }
        for (var link : links.values()) {
            state.markCreateTrainMigrated(link.createTrainId());
            state.markAssemblyMigrated(link.assemblyId());
        }
    }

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
        if (serEntity != null && serEntity.contains("Contraption", Tag.TAG_COMPOUND) && fallbackLevel != null) {
            return extractFromContraptionTag(fallbackLevel, serEntity.getCompound("Contraption"), serEntity, linked.carriage(), cabModules);
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Native Consist Assembly & Track Placement
    // -------------------------------------------------------------------------

    private static ConsistTopology spawnNativeConsist(
            TrainSimulationWorld sim, Plan plan, Map<UUID, RuntimeCarriageEntry> runtime) {
        List<ExtractedCarriage> carriages = plan.cars();
        TrackPlacement placement = plan.placement();
        boolean forceDerailed = plan.derailed();
        double savedSpeedMps = plan.speed();
        BogeyRegistry bogeyRegistry = HexieCore.bogeys();
        CouplerRegistry couplerRegistry = HexieCore.couplers();

        UUID freshTrainId = plan.id();
        List<UUID> orderedIds = new ArrayList<>(carriages.size());
        List<Boolean> reversedList = new ArrayList<>(carriages.size());
        Map<UUID, CarriageDefinition> definitions = new LinkedHashMap<>();
        Map<UUID, CarriageBlockSpace> spaces = new LinkedHashMap<>();
        List<List<BogeyDefinition>> bogeysPerCar = new ArrayList<>(carriages.size());
        List<List<CouplingEndpoint>> endpointsPerCar = new ArrayList<>(carriages.size());
        int[] floorHeights = new int[carriages.size()];

        for (int i = 0; i < carriages.size(); i++) {
            ExtractedCarriage car = carriages.get(i);
            UUID cid = plan.formation().cars().get(i);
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
            floorHeights[i] = floorHeight;
            space.runBulkStructureEdit(() ->
                    BogeySupportResolver.writeCarriageFloorHeight(space, floorHeight, bogeyRegistry));

            bogeysPerCar.add(buildBogeys(space, car, bogeyRegistry));
            endpointsPerCar.add(LegacyFormation.restoreEndpoints(runtime.get(cid), car.centerShiftX(),
                    car.centerShiftZ(), buildCouplers(space, couplerRegistry)));

            if (orderedIds.size() == 1 && placement.fallbackWorldPos() != null) {
                Point3 p = placement.fallbackWorldPos();
                space.updateWorldPose(new Pose(new Vec(p.x(), p.y(), p.z()), Quat.IDENTITY));
            }
            spaces.put(cid, space);
        }

        List<CouplingConnection> connections = new ArrayList<>(plan.formation().connections());
        if (!plan.formation().explicit()) {
            Set<UUID> used = new HashSet<>();
            for (int i = 1; i < carriages.size(); i++) {
                CouplingEndpoint a = pickExtremeEndpoint(endpointsPerCar.get(i - 1),
                        reversedList.get(i - 1) ? CouplingFacing.NORTH : CouplingFacing.SOUTH, used);
                CouplingEndpoint b = pickExtremeEndpoint(endpointsPerCar.get(i),
                        reversedList.get(i) ? CouplingFacing.SOUTH : CouplingFacing.NORTH, used);
                if (a == null || !a.matches(b)) throw new IllegalStateException("Cannot infer legacy coupling " + i);
                connections.add(new CouplingConnection(a.id(), b.id()));
                used.add(a.id());
                used.add(b.id());
            }
        }

        for (int i = 0; i < carriages.size(); i++) {
            UUID cid = orderedIds.get(i);
            ExtractedCarriage car = carriages.get(i);
            CarriageDefinition def = new CarriageDefinition(
                    cid,
                    bogeysPerCar.get(i),
                    endpointsPerCar.get(i),
                    Math.max(1.0, car.halfLengthRear()),
                    Math.max(1.0, car.halfLengthFront()),
                    floorHeights[i]);
            definitions.put(cid, def);
        }

        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(placement.dimensionId());
        boolean hasExplicit = !forceDerailed && placement.explicitEdges() != null && !placement.explicitEdges().isEmpty();
        boolean hasSingle = !forceDerailed && placement.edge() != null && net != null && net.hasEdge(placement.edge().edgeId());

        if (forceDerailed) {
            Map<UUID, DerailState.DerailedPose> derailedPoses = new LinkedHashMap<>();
            for (int i = 0; i < carriages.size(); i++) {
                var pose = carriages.get(i).preservedDerailedPose();
                if (pose == null) throw new IllegalStateException("Missing saved derail pose for " + orderedIds.get(i));
                derailedPoses.put(orderedIds.get(i), pose);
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
            DerailState derail = DerailState.derailed(
                    DerailState.Reason.LEGACY_DERAILMENT,
                    "Derailed in legacy save",
                    derailedPoses);
            topology = sim.consists().updateMotionState(freshTrainId, 0.0, 1.0, derail);
            sim.attachConsistToTrack(topology, placement.dimensionId(), null, null, 0.0);
            LOGGER.info("[HeXie Create Migrate] Preserved derailed/off-track consist {} ({} car(s)) at exact saved pose in {}",
                    freshTrainId, orderedIds.size(), placement.dimensionId());
            return topology;
        }

        // A missing graph during startup must leave the original group pending, never create a wreck.
        if (net == null || (!hasExplicit && !hasSingle)) return null;

        // Compensate for the oriented lead carriage's bogey-midpoint offset relative to its centered block origin
        // so bogeys land at the EXACT millimeter of their original rail coordinates (even for asymmetric head cars).
        double leadMeanBogeyRel = 0.0;
        if (!orderedIds.isEmpty()) {
            CarriageDefinition leadDef = definitions.get(orderedIds.get(0));
            boolean leadRev = !reversedList.isEmpty() && Boolean.TRUE.equals(reversedList.get(0));
            if (leadDef != null && !leadDef.bogeys().isEmpty()) {
                double sum = 0.0;
                for (BogeyDefinition b : leadDef.bogeys()) {
                    double rawOff = b.offset() + b.mount().trackPivot().z();
                    sum += leadRev ? -rawOff : rawOff;
                }
                leadMeanBogeyRel = sum / leadDef.bogeys().size();
            }
        }
        double exactLeadAnchorDist = placement.bogeyMidpointDistanceMeters() - leadMeanBogeyRel;

        ConsistTopology topology = sim.consists().createConsist(
                freshTrainId,
                placement.dimensionId(),
                orderedIds,
                reversedList,
                definitions,
                spaces,
                connections,
                VehicleKind.NATIVE);
        if (Double.isFinite(savedSpeedMps) && Math.abs(savedSpeedMps) > 1e-4) {
            topology = sim.consists().updateMotionState(freshTrainId, savedSpeedMps, 1.0, DerailState.ON_TRACK);
        }

        boolean attached = false;
        if (hasExplicit) {
            try {
                sim.attachConsistToExplicitRoute(
                        topology, placement.dimensionId(), net,
                        placement.explicitEdges(), exactLeadAnchorDist, false);
                attached = sim.isBoundToTrack(freshTrainId);
            } catch (RuntimeException ex) {
                LOGGER.warn("[HeXie Create Migrate] Explicit route attach failed for consist {} ({}); trying anchor edge.",
                        freshTrainId, ex.getMessage());
            }
        }
        if (!attached && hasSingle) {
            try {
                // Connected-graph fallback: walk backward/forward from placement.edge() across TrackNetwork
                // so multi-edge legacy consists whose bogeys cross an edge boundary attach cleanly on track.
                double edgeDist = hasExplicit ? computeEdgeLocalDist(net, placement.explicitEdges(), placement.edge(), exactLeadAnchorDist) : exactLeadAnchorDist;
                sim.attachConsistToTrack(topology, placement.dimensionId(), net, placement.edge(), edgeDist);
                attached = sim.isBoundToTrack(freshTrainId);
            } catch (RuntimeException ex) {
                LOGGER.warn("[HeXie Create Migrate] Connected-edge attach failed for consist {}: {}",
                        freshTrainId, ex.getMessage());
            }
        }
        if (!attached) return null;
        LOGGER.info("[HeXie Create Migrate] Spawned consist {} ({} car(s), {} coupling(s), {} explicit edge(s)) @ {}m in {}",
                freshTrainId, orderedIds.size(), connections.size(),
                hasExplicit ? placement.explicitEdges().size() : 1,
                String.format(Locale.ROOT, "%.2f", exactLeadAnchorDist), placement.dimensionId());
        return topology;
    }

    private static DerailState.DerailedPose resolveSavedDerailedPose(
            SavedBodyPose savedBody,
            LinkedCreateCarriage linked,
            Train ownerTrain,
            int shiftX,
            int shiftZ,
            boolean reversedInConsist,
            boolean flipCreatePointDirection) {
        if (savedBody != null) {
            VehicleConstraintSolver.BodyPose bp = new VehicleConstraintSolver.BodyPose(
                    new TrackGeometry.Vector(savedBody.x(), savedBody.y(), savedBody.z()),
                    savedBody.yaw(), savedBody.pitch(), savedBody.roll());
            double ox = reversedInConsist ? shiftX : -shiftX;
            double oz = reversedInConsist ? shiftZ : -shiftZ;
            TrackGeometry.Vector worldOrigin = bp.transform(new Point3(ox, 0.0, oz));
            if (Double.isFinite(worldOrigin.x()) && Double.isFinite(worldOrigin.y()) && Double.isFinite(worldOrigin.z())) {
                return new DerailState.DerailedPose(
                        new Point3(worldOrigin.x(), worldOrigin.y(), worldOrigin.z()),
                        savedBody.yaw(), savedBody.pitch(), savedBody.roll(), 0.0);
            }
        }
        if (linked != null && linked.carriage() != null) {
            Carriage car = linked.carriage();
            Point3 leadPos = resolveBogeyWorldPos(ownerTrain, car.leadingBogey(), car);
            Point3 trailPos = car.isOnTwoBogeys() ? resolveBogeyWorldPos(ownerTrain, car.trailingBogey(), car) : null;
            Point3 center = (leadPos != null && trailPos != null)
                    ? new Point3((leadPos.x() + trailPos.x()) * 0.5, (leadPos.y() + trailPos.y()) * 0.5, (leadPos.z() + trailPos.z()) * 0.5)
                    : (leadPos != null ? leadPos : trailPos);
            double yaw = 0.0;
            if (leadPos != null && trailPos != null) {
                Point3 f = flipCreatePointDirection ? trailPos : leadPos;
                Point3 b = flipCreatePointDirection ? leadPos : trailPos;
                double dx = f.x() - b.x();
                double dz = f.z() - b.z();
                if (dx * dx + dz * dz > 1e-4) {
                    yaw = Math.atan2(-dx, -dz);
                }
            }
            if (center == null) {
                CarriageContraptionEntity ent = car.anyAvailableEntity();
                if (ent != null) {
                    center = new Point3(ent.getX(), ent.getY(), ent.getZ());
                    yaw = Math.toRadians(-ent.yaw);
                }
            }
            if (center != null && Math.abs(center.x()) + Math.abs(center.y()) + Math.abs(center.z()) > 1e-4) {
                return new DerailState.DerailedPose(center, yaw, 0.0, 0.0, 0.0);
            }
        }
        return null;
    }

    private static double computeEdgeLocalDist(
            TrackNetwork net, List<DirectedEdge> explicitEdges, DirectedEdge targetEdge, double routeDist) {
        if (explicitEdges == null || targetEdge == null) {
            return routeDist;
        }
        double acc = 0.0;
        for (DirectedEdge de : explicitEdges) {
            if (de.equals(targetEdge)) {
                return routeDist - acc;
            }
            if (net.hasEdge(de.edgeId())) {
                acc += net.arcLength(de.edgeId()).length();
            }
        }
        return routeDist;
    }

    /**
     * Reconstructs the EXACT multi-edge track corridor and bogey-midpoint distance from legacy
     * {@code HeXieMotion.Route.Nodes} + {@code HeXieMotion.Runtime}, preserving every turnout branch,
     * direction, and millimeter of original position even when {@code train.graph == null} or chunks
     * are unloaded.
     */
    private static TrackPlacement resolveSavedRoutePlacement(
            LegacySavedRoute savedRoute,
            RuntimeCarriageEntry leadRuntimeCar,
            List<RuntimeCarriageEntry> allRuntimeCars,
            String fallbackDim) {
        if (savedRoute == null || savedRoute.nodes().size() < 2 || leadRuntimeCar == null) {
            return null;
        }
        String dimId = (savedRoute.dimensionId() != null && !savedRoute.dimensionId().isBlank())
                ? savedRoute.dimensionId()
                : fallbackDim;
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dimId);
        if (net == null) {
            return null;
        }
        ResourceLocation dimRl = ResourceLocation.tryParse(dimId);
        ResourceKey<Level> dimKey = dimRl != null
                ? ResourceKey.create(Registries.DIMENSION, dimRl)
                : Level.OVERWORLD;

        List<LegacyRouteNode> rawNodes = savedRoute.nodes();
        int nNodes = rawNodes.size();
        TrackNodeLocation[] locs = new TrackNodeLocation[nNodes];
        long[] nodeIds = new long[nNodes];
        for (int i = 0; i < nNodes; i++) {
            LegacyRouteNode rn = rawNodes.get(i);
            CompoundTag nt = new CompoundTag();
            nt.put("Pos", NbtUtils.writeBlockPos(new BlockPos(rn.x(), rn.y(), rn.z())));
            if (rn.yOffsetPixels() != 0) {
                nt.putInt("YO", rn.yOffsetPixels());
            }
            TrackNodeLocation loc = TrackNodeLocation.read(nt, null).in(dimKey);
            locs[i] = loc;
            nodeIds[i] = CreateTrackGraphBridge.nodeId(loc);
        }

        int nSegs = nNodes - 1;
        DirectedEdge[] segEdges = new DirectedEdge[nSegs];
        double[] segStarts = new double[nSegs + 1];
        // In H:\hexie CreateRouteBinding, Route.Nodes[0] ALWAYS starts at 0.0 (Route.Origin is only
        // the initial assembly seed inside [0, routeLength], NEVER the coordinate of Nodes[0]!).
        segStarts[0] = 0.0;
        for (int k = 0; k < nSegs; k++) {
            long eid = CreateTrackGraphBridge.edgeId(dimId, locs[k], locs[k + 1]);
            DirectedEdge matched = null;
            double len;
            if (net.hasEdge(eid)) {
                EdgeGeometry geom = net.graph().geometry(eid);
                if (geom.fromNode() == nodeIds[k] && geom.toNode() == nodeIds[k + 1]) {
                    matched = new DirectedEdge(eid, willow.train.hexie.track.engine.Direction.FORWARD);
                } else if (geom.fromNode() == nodeIds[k + 1] && geom.toNode() == nodeIds[k]) {
                    matched = new DirectedEdge(eid, willow.train.hexie.track.engine.Direction.BACKWARD);
                }
                len = net.arcLength(eid).length();
            } else {
                Vec3 a = locs[k].getLocation();
                Vec3 b = locs[k + 1].getLocation();
                len = a.distanceTo(b);
            }
            segEdges[k] = matched;
            segStarts[k + 1] = segStarts[k] + Math.max(0.0, len);
        }

        double leadBogeyMid = leadRuntimeCar.hasSolvedBogeyMidDistance()
                ? leadRuntimeCar.solvedBogeyMidDistance()
                : (leadRuntimeCar.distance() + leadRuntimeCar.meanBogeyRouteOffset());
        if (!Double.isFinite(leadBogeyMid)) {
            return null;
        }
        double minOccupied = leadBogeyMid;
        double maxOccupied = leadBogeyMid;
        for (RuntimeCarriageEntry rc : allRuntimeCars) {
            if (Double.isFinite(rc.minBogeyDistance())) minOccupied = Math.min(minOccupied, rc.minBogeyDistance());
            if (Double.isFinite(rc.maxBogeyDistance())) maxOccupied = Math.max(maxOccupied, rc.maxBogeyDistance());
        }

        // Locate the segment holding leadBogeyMid and expand to the maximal contiguous valid edge run.
        int leadSeg = -1;
        for (int k = 0; k < nSegs; k++) {
            if (leadBogeyMid >= segStarts[k] - 1.0e-3 && leadBogeyMid <= segStarts[k + 1] + 1.0e-3) {
                leadSeg = k;
                break;
            }
        }
        if (leadSeg < 0) {
            // Clamp to nearest valid segment if slightly beyond endpoint due to discretization.
            double bestErr = Double.POSITIVE_INFINITY;
            for (int k = 0; k < nSegs; k++) {
                if (segEdges[k] == null) continue;
                double err = leadBogeyMid < segStarts[k] ? (segStarts[k] - leadBogeyMid)
                        : (leadBogeyMid > segStarts[k + 1] ? (leadBogeyMid - segStarts[k + 1]) : 0.0);
                if (err < bestErr) {
                    bestErr = err;
                    leadSeg = k;
                }
            }
            if (leadSeg < 0 || bestErr > 4.0) {
                return null;
            }
        }
        if (segEdges[leadSeg] == null) {
            return null;
        }

        // Expand outward from leadSeg while preventing duplicate edgeIds (e.g. legacy loop routes),
        // so attachConsistToExplicitRoute NEVER truncates the route before reaching the train!
        Set<Long> seenEdgeIds = new HashSet<>(nSegs * 2 + 8);
        seenEdgeIds.add(segEdges[leadSeg].edgeId());
        int runStart = leadSeg;
        int runEnd = leadSeg;
        boolean expanded = true;
        while (expanded) {
            expanded = false;
            if (runStart > 0 && segEdges[runStart - 1] != null
                    && seenEdgeIds.add(segEdges[runStart - 1].edgeId())) {
                runStart--;
                expanded = true;
            }
            if (runEnd + 1 < nSegs && segEdges[runEnd + 1] != null
                    && seenEdgeIds.add(segEdges[runEnd + 1].edgeId())) {
                runEnd++;
                expanded = true;
            }
        }

        List<DirectedEdge> explicit = new ArrayList<>(runEnd - runStart + 1);
        for (int k = runStart; k <= runEnd; k++) {
            explicit.add(segEdges[k]);
        }
        double droppedPrefix = segStarts[runStart];
        double adjustedMid = leadBogeyMid - droppedPrefix;
        DirectedEdge primary = segEdges[leadSeg];

        // Also check that the contiguous run isn't hopelessly truncated inside the train's occupied bogey span.
        double runSpanStart = segStarts[runStart];
        double runSpanEnd = segStarts[runEnd + 1];
        if (minOccupied < runSpanStart - 2.0 || maxOccupied > runSpanEnd + 2.0) {
            LOGGER.debug("[HeXie Create Migrate] Saved route run [{}..{}] partially truncated vs occupied [{}..{}]; extending via TrackNetwork.",
                    runSpanStart, runSpanEnd, minOccupied, maxOccupied);
        }
        return new TrackPlacement(dimId, List.copyOf(explicit), primary, adjustedMid, null);
    }

    private static TrackPlacement resolveCreateTrainTrackPlacement(
            Train train,
            Carriage anchorCar,
            Carriage adjacentRearCar,
            String fallbackDim,
            boolean flipCreatePointDirection) {
        if (anchorCar == null) {
            return new TrackPlacement(fallbackDim, List.of(), null, 0.0, null);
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

        // 1. Compute exact world bogey centers (using leading/trailing wheel midpoint when anchorPosition is null)
        //    and unambiguous 3D world forward vector (from anchorCar's own bogeys first, then adjacent rear car).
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

        // Prefer anchorCar's own two bogeys for heading (100% immune to horseshoe/U-turn curves!),
        // falling back to adjacent rear car (car 1 -> car 0, never tail car N-1 -> car 0).
        Point3 worldForward = null;
        if (leadBogeyPos != null && trailBogeyPos != null) {
            Point3 frontBog = flipCreatePointDirection ? trailBogeyPos : leadBogeyPos;
            Point3 backBog = flipCreatePointDirection ? leadBogeyPos : trailBogeyPos;
            double fx = frontBog.x() - backBog.x();
            double fy = frontBog.y() - backBog.y();
            double fz = frontBog.z() - backBog.z();
            if (fx * fx + fy * fy + fz * fz > 0.04) {
                worldForward = new Point3(fx, fy, fz);
            }
        }
        if (worldForward == null && carCenter != null && adjacentRearCar != null) {
            Point3 rearLead = resolveBogeyWorldPos(train, adjacentRearCar.leadingBogey(), adjacentRearCar);
            Point3 rearTrail = adjacentRearCar.isOnTwoBogeys() ? resolveBogeyWorldPos(train, adjacentRearCar.trailingBogey(), adjacentRearCar) : null;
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

        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dimId);
        // Priority 2A: Exact Create TravellingPoint (node1, node2) edge lookup — NEVER snaps to parallel/adjacent tracks!
        if (net != null) {
            TravellingPoint tp = anchorCar.getLeadingPoint();
            if (tp == null && anchorCar.leadingBogey() != null) {
                tp = anchorCar.leadingBogey().leading() != null
                        ? anchorCar.leadingBogey().leading()
                        : anchorCar.leadingBogey().trailing();
            }
            if (tp != null && tp.node1 != null && tp.node2 != null) {
                long hexieEdgeId = CreateTrackGraphBridge.edgeId(dimId, tp.node1.getLocation(), tp.node2.getLocation());
                if (net.hasEdge(hexieEdgeId)) {
                    EdgeGeometry geom = net.graph().geometry(hexieEdgeId);
                    long id1 = CreateTrackGraphBridge.nodeId(tp.node1.getLocation());
                    long id2 = CreateTrackGraphBridge.nodeId(tp.node2.getLocation());
                    boolean tpIsForward = (geom.fromNode() == id1 && geom.toNode() == id2);
                    boolean tpIsBackward = (geom.fromNode() == id2 && geom.toNode() == id1);
                    if (tpIsForward || tpIsBackward) {
                        double edgeLen = net.arcLength(hexieEdgeId).length();
                        double tpDistAlongEdge = Math.max(0.0, Math.min(edgeLen, tp.position));
                        // Compute exact bogey-midpoint offset along the tp direction (node1 -> node2):
                        // tp is leadingBogey.leading(); shift to bogey center using trailing wheel point,
                        // then back by bogeySpacing/2 if 2-bogey.
                        double bogeyCenterAlongTp = tpDistAlongEdge;
                        CarriageBogey lb = anchorCar.leadingBogey();
                        if (lb != null && lb.trailing() != null && lb.trailing() != tp) {
                            TravellingPoint tpt = lb.trailing();
                            if (tp.node1.equals(tpt.node1) && tp.node2.equals(tpt.node2)) {
                                bogeyCenterAlongTp = (tpDistAlongEdge + Math.max(0.0, Math.min(edgeLen, tpt.position))) * 0.5;
                            } else if (train != null && train.graph != null) {
                                try {
                                    Vec3 pLead = tp.getPosition(train.graph);
                                    Vec3 pTrail = tpt.getPosition(train.graph);
                                    if (pLead != null && pTrail != null) {
                                        bogeyCenterAlongTp = tpDistAlongEdge - pLead.distanceTo(pTrail) * 0.5;
                                    }
                                } catch (Exception ignored) {}
                            }
                        }
                        double halfBogeySpan = anchorCar.isOnTwoBogeys() ? anchorCar.bogeySpacing * 0.5 : 0.0;
                        double bogeyMidAlongTp = bogeyCenterAlongTp - halfBogeySpan;

                        DirectedEdge directed = new DirectedEdge(
                                hexieEdgeId,
                                tpIsForward
                                        ? willow.train.hexie.track.engine.Direction.FORWARD
                                        : willow.train.hexie.track.engine.Direction.BACKWARD);
                        double arcOffset = bogeyMidAlongTp;
                        boolean needFlip = false;
                        if (worldForward != null) {
                            var curve = net.arcLength(hexieEdgeId);
                            double clampedForTan = Math.max(0.0, Math.min(edgeLen, tpDistAlongEdge));
                            double u = edgeLen > 1e-6 ? Math.max(0.0, Math.min(1.0,
                                    (directed.direction() == willow.train.hexie.track.engine.Direction.FORWARD
                                            ? clampedForTan : (edgeLen - clampedForTan)) / edgeLen)) : 0.5;
                            var rawTan = curve.sample(u).tangent();
                            double tx = directed.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? rawTan.x() : -rawTan.x();
                            double ty = directed.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? rawTan.y() : -rawTan.y();
                            double tz = directed.direction() == willow.train.hexie.track.engine.Direction.FORWARD ? rawTan.z() : -rawTan.z();
                            if (tx * worldForward.x() + ty * worldForward.y() + tz * worldForward.z() < 0.0) {
                                needFlip = true;
                            }
                        } else if (flipCreatePointDirection) {
                            needFlip = true;
                        }
                        if (needFlip) {
                            directed = directed.reverse();
                            arcOffset = edgeLen - bogeyMidAlongTp;
                        }
                        return new TrackPlacement(dimId, List.of(), directed, arcOffset, carCenter);
                    }
                }
            }
        }

        // Priority 2B: Tight heading-aware nearest-edge lookup (4.0m max) using an actual rail bogey position.
        Point3 probePos = leadBogeyPos != null ? leadBogeyPos : carCenter;
        if (net != null && probePos != null) {
            Optional<TrackNetwork.NearestEdge> nearest = worldForward != null
                    ? net.findNearestEdge(probePos, 4.0, worldForward)
                    : net.findNearestEdge(probePos, 4.0);
            if (nearest.isPresent()) {
                DirectedEdge edge = nearest.get().edge();
                double arcOff = nearest.get().arcOffsetMeters();
                if (leadBogeyPos != null && trailBogeyPos != null && anchorCar.isOnTwoBogeys()) {
                    // leadBogeyPos is front/rear bogey depending on flip; shift by half bogeySpacing to bogey midpoint.
                    double halfSpan = anchorCar.bogeySpacing * 0.5;
                    arcOff += flipCreatePointDirection ? +halfSpan : -halfSpan;
                }
                return new TrackPlacement(dimId, List.of(), edge, arcOff, carCenter);
            }
        }

        return new TrackPlacement(dimId, List.of(), null, 0.0, carCenter);
    }

    private static Point3 resolveBogeyWorldPos(Train train, CarriageBogey bogey, Carriage carriage) {
        if (bogey == null) return null;
        if (bogey.getAnchorPosition() != null) {
            Vec3 v = bogey.getAnchorPosition();
            return new Point3(v.x, v.y, v.z);
        }
        if (train != null && train.graph != null) {
            Vec3 leadPos = null;
            Vec3 trailPos = null;
            TravellingPoint lp = bogey.leading();
            if (lp != null && lp.node1 != null && lp.node2 != null) {
                try { leadPos = lp.getPosition(train.graph); } catch (Exception ignored) {}
            }
            TravellingPoint tp = bogey.trailing();
            if (tp != null && tp.node1 != null && tp.node2 != null) {
                try { trailPos = tp.getPosition(train.graph); } catch (Exception ignored) {}
            }
            if (leadPos != null && trailPos != null) {
                return new Point3(
                        (leadPos.x + trailPos.x) * 0.5,
                        (leadPos.y + trailPos.y) * 0.5,
                        (leadPos.z + trailPos.z) * 0.5);
            }
            Vec3 single = leadPos != null ? leadPos : trailPos;
            if (single != null) {
                return new Point3(single.x, single.y, single.z);
            }
        }
        return null;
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

        return centerAndPackage(rotatedBlocks, rotatedStickers, extractFallbackCreateBogeys(legacyCarriage),
                detectedFloorHeight, reversedInConsist);
    }

    private static ExtractedCarriage extractFromLiveContraption(
            CarriageContraption contraption,
            Carriage carriage,
            CompoundTag serializedEntity,
            Map<BlockPos, LegacyCabModule> cabModules,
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
            if (cabModules != null && !cabModules.isEmpty()) {
                LegacyCabModule cabMod = cabModules.get(info.pos());
                if (cabMod != null) {
                    effectiveNbt = mergeLegacyCabModuleTag(effectiveNbt, cabMod);
                }
            }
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
            Carriage carriage,
            Map<BlockPos, LegacyCabModule> cabModules) {
        try {
            Contraption contraption = Contraption.fromNBT(level, contraptionTag, false);
            if (contraption instanceof CarriageContraption cc) {
                return extractFromLiveContraption(cc, carriage, entityTag, cabModules, level, level.registryAccess());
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
                    if (cabModules != null && !cabModules.isEmpty()) {
                        LegacyCabModule cabMod = cabModules.get(info.pos());
                        if (cabMod != null) {
                            effectiveNbt = mergeLegacyCabModuleTag(effectiveNbt, cabMod);
                        }
                    }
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
            return new ExtractedCarriage(Map.of(), List.of(), fallbackCreateBogeys, floorHeight, 4.0, 4.0, reversedInConsist, 0, 0, null);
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

        List<BogeyDefinition> shiftedFallbackBogeys = fallbackCreateBogeys;
        if ((shiftX != 0 || shiftZ != 0) && fallbackCreateBogeys != null && !fallbackCreateBogeys.isEmpty()) {
            shiftedFallbackBogeys = new ArrayList<>(fallbackCreateBogeys.size());
            for (BogeyDefinition bd : fallbackCreateBogeys) {
                Point3 bp = bd.mount().bodyPoint();
                Point3 shiftedBp = new Point3(bp.x() + shiftX, bp.y(), bp.z() + shiftZ);
                shiftedFallbackBogeys.add(new BogeyDefinition(
                        bd.id(), bd.modelId(), -shiftedBp.z(),
                        bd.geometry(), bd.parameters(),
                        new BogeyMount(shiftedBp, bd.mount().trackPivot(), bd.mount().type(), bd.mount().lateralLimit()),
                        bd.reversed()));
            }
        }
        int cMinZ = minZ + shiftZ;
        int cMaxZ = maxZ + shiftZ;
        double frontExtent = Math.max(1.0, -cMinZ + 0.5);
        double rearExtent = Math.max(1.0, cMaxZ + 0.5);
        return new ExtractedCarriage(
                centeredBlocks, centeredStickers, shiftedFallbackBogeys, floorHeight,
                rearExtent, frontExtent, reversedInConsist, shiftX, shiftZ, null);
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

        throw new IllegalStateException("Missing legacy bogey data");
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
            var catalog = CouplerCatalog.instance();
            var custom = catalog.resolveExternal(state).orElse(null);
            CouplerType type = custom != null ? custom.type() : couplerRegistry.findType(state.blockId()).orElse(null);
            if (type != null) {
                var facing = custom == null ? outwardFacing : BlockStateRotator.toCouplingFacing(custom.direction());
                endpoints.add(new CouplingEndpoint(UUID.randomUUID(),
                        new Point3(cell.x() + .5, cell.y() + .5, cell.z() + .5),
                        facing, type.axis(), type.start(), type.complete(), type.kind(), type.maxExtension(),
                        type.model(), catalog.resolveMountedAdapter(state, type.model(), couplerRegistry)));
                continue;
            }
            String defaultModel = state.blockId().isHexie() ? COUPLER_BLOCK_DEFAULTS.get(state.blockId().path()) : null;
            if (defaultModel != null) {
                String modelName = CouplerAdapter.canonicalizeModel(defaultModel);
                CouplerAdapter adapter = catalog.resolveMountedAdapter(state, modelName, couplerRegistry);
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
                        modelName,
                        adapter));
            }
        }
        return endpoints;
    }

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
            throw new IllegalArgumentException("Invalid legacy block " + effectiveName, ex);
        }
        BlockId resolved = MissingBlockMigration.remapLegacyBlockId(blockId).orElse(blockId);
        if (!isKnownBlockId(resolved) && !MissingBlockMigration.isRetiredToAir(blockId))
            throw new IllegalStateException("Missing block " + resolved);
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

    private static void verifyConsoleSchedules(
            UUID id, ExtractedCarriage carriage, Map<BlockPos, LegacyCabModule> modules) {
        List<CompoundTag> expected = new ArrayList<>();
        for (var module : modules.values()) {
            CompoundTag timetable = module.pendingTimetable();
            if (!timetable.isEmpty()) expected.add(timetable);
        }
        if (expected.isEmpty()) return;
        for (var block : carriage.canonicalBlocks().values()) {
            var console = block.payloadAs(ConsoleCellData.class);
            if (console.isEmpty()) continue;
            expected.remove(BlockEntityPayloadCodec.decodeTagGzip(console.get().pendingTimetableOpaque()));
            if (expected.isEmpty()) return;
        }
        throw new IllegalStateException("Missing migrated console timetable on carriage " + id);
    }

    /** Merges HeXieMotion.CabModules live controls, InputSequence & TimetableExecution into matching console blocks. */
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
            CompoundTag merged = mergeLegacyCabModuleTag(existing.blockEntityTag(), entry.getValue());
            effective.put(entry.getKey(), new RawBlock(
                    existing.localPos(), existing.blockName(), existing.properties(), merged));
        }
    }

    private static CompoundTag mergeLegacyCabModuleTag(CompoundTag baseTag, LegacyCabModule mod) {
        CompoundTag merged = baseTag != null ? baseTag.copy() : new CompoundTag();
        if (mod == null) {
            return merged;
        }
        if (mod.controlsTag() != null && !mod.controlsTag().isEmpty()) {
            CompoundTag controls = mod.controlsTag().copy();
            if (mod.inputSequence() > 0L) {
                CompoundTag positions = controls.contains("HandlePositions", Tag.TAG_COMPOUND)
                        ? controls.getCompound("HandlePositions").copy()
                        : new CompoundTag();
                positions.putInt(
                        ConsoleCellData.INPUT_SEQUENCE_KEY,
                        (int) Math.min(Integer.MAX_VALUE, mod.inputSequence()));
                controls.put("HandlePositions", positions);
            }
            merged.put(BlockEntityPayloadCodec.KEY_CAB_CONTROLS, controls);
        }
        CompoundTag pending = mod.pendingTimetable();
        if (!pending.isEmpty()) merged.put(BlockEntityPayloadCodec.KEY_PENDING_TIMETABLE, pending);
        return merged;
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
        if (workingState != null
                && !workingState.getBoolean("CargoInCarriage")
                && (workingState.contains("items") || workingState.contains("fluids"))) {
            cargo = new TrainCargoManager();
            cargo.read(workingState, registries, false, null);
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
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Could not restore mounted cargo at " + localPos, ex);
        }
    }

    /** Registers owner-keyed asset leases for all paints, stickers, and workbench blobs on a migrated carriage. */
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
