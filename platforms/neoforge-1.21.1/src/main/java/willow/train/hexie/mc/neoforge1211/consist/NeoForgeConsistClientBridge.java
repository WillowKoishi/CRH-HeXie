package willow.train.hexie.mc.neoforge1211.consist;

import willow.train.hexie.mc.neoforge1211.custom.AttachmentSnapshots;
import static willow.train.hexie.custom.CustomArchiveParticipant.FREE_PAINT_OMNI_BLOCK_ID;
import static willow.train.hexie.custom.CustomArchiveParticipant.FREE_PAINT_PANEL_BLOCK_ID;
import static willow.train.hexie.custom.CustomArchiveParticipant.FREE_PAINT_ROOF_BLOCK_ID;

import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.HandleLookup;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.animation.graph.ActionGroupGraph;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.collision.CarriageCollisionBaker;
import willow.train.hexie.consist.hunting.ClientHuntingController;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.L1MapTransfer;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.VehicleConfig;
import willow.train.hexie.mc.neoforge1211.builder.HarmonyMediaItem;
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;
import willow.train.hexie.mc.neoforge1211.custom.CustomClientHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintBrushItem;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsItem;
import willow.train.hexie.mc.neoforge1211.render.ClientVisualQueries;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeBlockLightInspector;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelGlassOverlay;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.WrenchSessionController;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.sync.ClientTrackMotionSolver;
import willow.train.hexie.running.sync.TrainMotionProtocol;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;

/**
 * Thin MC 1.21.1 client consist driver delegating all body/bogey/dynamic/lighting visual emission to
 * {@code :core} {@link ConsistVisualOrchestrator}, collision baking to {@link CarriageCollisionBaker},
 * and dual-tier append-only sync caching to {@link SyncClientCache}.
 *
 * <p>Consumes typed carriage data through the shared render API.
 * Chunk unloads retain the shared model cache.
 */
public final class NeoForgeConsistClientBridge {
    private static final double TICK_DT = 0.05;
    private static final int MAX_PREFETCH_IN_FLIGHT = 4;
    private static final int PREFETCH_RETRY_TICKS = 40;

    private static final CarriageWorkQueue WORK = new CarriageWorkQueue();

    // ---- Tier 1: Strictly append-only persistent caches (NEVER overwritten or evicted on untrack/chunk unload/logout) ----
    private static final SyncClientCache<CarriageCollisionVolume> BODY_CACHE = new SyncClientCache<>();
    private static final Map<UUID, CarriageAttachmentsMsg> PERSISTENT_ATTACHMENTS = new ConcurrentHashMap<>();

    // ---- Tier 2: Temporary session state & motion interpolation (cleared ONLY on ClientPlayerNetworkEvent.LoggingOut) ----
    private static final AtomicLong SESSION_GENERATION = new AtomicLong(0L);
    private static final ClientTrackMotionSolver MOTION_SOLVER = new ClientTrackMotionSolver();
    private static final Object MOTION_SOLVER_LOCK = new Object();
    private static final L1MapTransfer.Receiver L1_MAP = new L1MapTransfer.Receiver();
    private static volatile boolean hasScalarMotionStream = false;

    private static final Map<UUID, CarriageAttachmentsMsg> SESSION_ATTACHMENTS = new ConcurrentHashMap<>();
    private static final Map<UUID, TrainComposition> COMPOSITIONS_BY_TRAIN = new ConcurrentHashMap<>();
    private static final Set<UUID> REQUESTED_INTEREST = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> PRIORITY_CARRIAGES = ConcurrentHashMap.newKeySet();
    private static final Deque<UUID> BACKGROUND_PREFETCH_QUEUE = new ConcurrentLinkedDeque<>();
    private static final Set<UUID> QUEUED_PREFETCH = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> PREFETCH_IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Set<UUID> DISK_SEED_CHECKED = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, ClientCarriagePose> PREV_POSES = new ConcurrentHashMap<>();
    private static final Map<UUID, ClientCarriagePose> CURR_POSES = new ConcurrentHashMap<>();
    private static final Map<UUID, SupportFrame> PREV_PLAYED_FRAMES = new ConcurrentHashMap<>();
    private static final Map<UUID, SupportFrame> CURR_PLAYED_FRAMES = new ConcurrentHashMap<>();
    private static final Map<UUID, ConsistVisualOrchestrator.Motion> PREV_MOTIONS = new ConcurrentHashMap<>();
    private static long lastLegacyPoseTick;
    private static final AtomicReference<Map<UUID, ClientCarriagePose>> PENDING_NET_POSES = new AtomicReference<>(null);
    private static CarriageRayScene pickScene = new CarriageRayScene();
    private record PreparedBody(ConsistVisualOrchestrator.PreparedCarriage visuals,
                                CarriageRayScene.Owners owners, boolean pending) {}
    // Protected by ORCHESTRATOR_LOCK. Keep only a small lookahead, even on maps with many parked trains.
    private static final LinkedHashMap<UUID, PreparedBody> PREPARED_BODIES = new LinkedHashMap<>();
    private static final int MAX_PREPARED_BODIES = 32;

    private static final Map<UUID, Double> WHEEL_ANGLES_DEG = new ConcurrentHashMap<>();
    private static final Map<UUID, Double> QJ_UNWRAPPED_DEG = new ConcurrentHashMap<>();
    private static final Map<Long, UUID> BODY_GROUP_TO_CARRIAGE = new ConcurrentHashMap<>();

    private static UUID findCarriageIdForBodyGroup(long bodyGroupId) {
        return BODY_GROUP_TO_CARRIAGE.get(bodyGroupId);
    }

    private static final HandleLookup HANDLE_LOOKUP = new HandleLookup() {
        @Override
        public HandleState forConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData state) {
            return NeoForgeCabClientController.syncedHandleStateForCab(carriageId, cell)
                    .orElseGet(() -> CarriageDynamicVisualEmitter.handleStateFromCellData(state));
        }

        @Override
        public boolean simple(UUID carriageId, Cell cell, BlockStateData state) {
            return NeoForgeCabClientController.simpleForCab(carriageId, cell, HandleLookup.super.simple(carriageId, cell, state));
        }

        @Override
        public HandleState forTrain(UUID trainId) {
            HandleState synced = NeoForgeCabClientController.handleStateForTrain(trainId);
            return synced != null ? synced : HandleState.NEUTRAL;
        }

        @Override
        public Map<String, Integer> forOmniConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData state) {
            if (cell != null) {
                Map<String, Integer> synced = NeoForgeCabClientController.syncedCustomControlValues(carriageId, cell);
                if (!synced.isEmpty()) return synced;
            }
            return HandleLookup.super.forOmniConsole(trainId, carriageId, cell, state);
        }
    };

    private static final AssetAvailability ASSET_AVAILABILITY = CustomClientAssetCache.renderAssets(() -> {});

    private static final Object ORCHESTRATOR_LOCK = new Object();
    private static final ClientHuntingController HUNTING = new ClientHuntingController(
            NeoForgeConsistClientBridge::resolveBogeySpec);
    private static volatile ConsistVisualOrchestrator orchestrator;
    private static long poseTickCounter = 0L;
    private static long frameCounter = 0L;
    private static long audioTickCounter = 0L;
    private static boolean hadActiveConsist = false;
    private static volatile long consistSnapshotVersion = 1L;
    private static long lastEmittedSnapshotVersion = Long.MIN_VALUE;
    private static long lastEmittedAudioTick = Long.MIN_VALUE;
    private static long lastEmittedAssetGen = Long.MIN_VALUE;
    private static boolean lastEmittedLights = false;
    private static long lastEmittedCamChunk = Long.MIN_VALUE;

    private static void markConsistSnapshotDirty() {
        consistSnapshotVersion++;
    }

    /** Invalidates cached assembled-carriage signage layouts on client resource/font reload. */
    public static void onResourceReload() {
        DISPLAY_GLASS_CACHE.clear();
        synchronized (ORCHESTRATOR_LOCK) {
            PREPARED_BODIES.clear();
            ConsistVisualOrchestrator orch = orchestrator;
            if (orch != null) {
                orch.onResourceReload();
            }
        }
        markConsistSnapshotDirty();
    }

    private NeoForgeConsistClientBridge() {}

    public static void install() {
        orchestrator = createOrchestrator();
        HexieCore.network().register(PacketDirection.S2C, TrainSimulationWorld.POSE_SYNC_S2C,
                (ctx, payload) -> acceptLegacyPoses(TrainSimulationWorld.decodePoseSyncPayload(payload)));
        listen(ConsistSyncProtocol.REGION, ConsistSyncProtocol.REGION_CODEC, NeoForgeConsistClientBridge::onRegion);
        listen(TrainMotionProtocol.TRAIN_META_S2C, TrainMotionProtocol.TRAIN_META_CODEC,
                NeoForgeConsistClientBridge::onTrainMeta);
        listen(TrainMotionProtocol.TRAIN_MOTION_S2C, TrainMotionProtocol.TRAIN_MOTION_CODEC,
                NeoForgeConsistClientBridge::onTrainMotion);
        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.L1_MAP_FRAME_S2C,
                (ctx, payload) -> L1_MAP.accept(payload));
        listen(ConsistSyncProtocol.L1_MAP_SNAPSHOT_S2C, ConsistSyncProtocol.L1_MAP_SNAPSHOT_CODEC, L1_MAP::snapshot);
        listen(ConsistSyncProtocol.L1_MAP_TRAINS_S2C, ConsistSyncProtocol.L1_MAP_TRAINS_CODEC, L1_MAP::markers);
        listen(ConsistSyncProtocol.COMPOSITION, ConsistSyncProtocol.COMPOSITION_CODEC,
                NeoForgeConsistClientBridge::onComposition);
        listen(ConsistSyncProtocol.INTEREST, ConsistSyncProtocol.INTEREST_CODEC, NeoForgeConsistClientBridge::onInterest);
        AttachmentSnapshots.listen(ConsistSyncProtocol.BODY,
                bytes -> onBody(ConsistSyncProtocol.BODY_CODEC.decode(bytes)));
        AttachmentSnapshots.listen(ConsistSyncProtocol.CELL_PATCH,
                bytes -> onPatch(ConsistSyncProtocol.CELL_PATCH_CODEC.decode(bytes)));
        AttachmentSnapshots.listen(CarriageInteractionProtocol.ATTACHMENTS_S2C,
                bytes -> onAttachments(CarriageInteractionProtocol.ATTACHMENTS_CODEC.decode(bytes)));

        NeoForge.EVENT_BUS.addListener(NeoForgeConsistClientBridge::onClientTick);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, NeoForgeConsistClientBridge::onUseItemInput);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clearTemporaryCaches());
        var rc = HexieNeoForgeClientInit.renderConsumer();
        if (rc != null) {
            rc.registerFrameCollector(NeoForgeConsistClientBridge::onRenderFrame);
            rc.setCarriageUuidResolver(NeoForgeConsistClientBridge::findCarriageIdForBodyGroup);
            rc.setInstancedCarriageBodyPartsProvider((bodyGroupId, structureRev, anchorWorldPos, instances, openings) -> {
                UUID carId = findCarriageIdForBodyGroup(bodyGroupId);
                if (carId == null) return null;
                var bodyOpt = BODY_CACHE.body(carId);
                if (bodyOpt.isEmpty()) return null;
                Minecraft mc = Minecraft.getInstance();
                ClientLevel level = mc != null ? mc.level : null;
                return rc.compiler().compileCarriageLayout(
                        bodyGroupId, structureRev, level, anchorWorldPos, bodyOpt.get().layout(), instances, openings);
            });
            orchestrator().setSkipBodyPartList(true);
        }
        PassengerPanelGlassOverlay.setMovingSupplier(NeoForgeConsistClientBridge::collectMovingDisplayGlass);
    }

    private static <T> void listen(PacketId id, PacketCodec<T> codec, Consumer<T> handler) {
        HexieCore.network().register(PacketDirection.S2C, id, (ctx, payload) -> handler.accept(codec.decode(payload)));
    }

    private static void prioritize(UUID carId) {
        PRIORITY_CARRIAGES.add(carId);
        if (!BODY_CACHE.hasPersistentBody(carId)) scheduleAsyncSeedAndBake(carId, true);
    }

    private static void acceptLegacyPoses(List<ClientCarriagePose> decoded) {
        Map<UUID, ClientCarriagePose> next = new LinkedHashMap<>(decoded.size());
        for (ClientCarriagePose pose : decoded) {
            UUID carId = pose.carriageId();
            next.put(carId, pose);
            prioritize(carId);
            if (BODY_CACHE.hasPersistentBody(carId) && BODY_CACHE.needsBodyDownload(carId)) {
                enqueuePrefetch(carId, true);
            }
        }
        PENDING_NET_POSES.set(next);
    }

    private static void onRegion(ConsistSyncProtocol.RegionMsg msg) {
        Optional<RegionKey> missing;
        synchronized (MOTION_SOLVER_LOCK) {
            missing = MOTION_SOLVER.onRegionMsg(msg);
        }
        missing.ifPresent(key -> HexieCore.network().sendToServer(
                ConsistSyncProtocol.GET_REGION,
                ConsistSyncProtocol.GET_REGION_CODEC.encode(key)));
    }

    private static void onTrainMeta(TrainMotionProtocol.TrainMetaMsg msg) {
        boolean activeTrain;
        synchronized (MOTION_SOLVER_LOCK) {
            MOTION_SOLVER.onTrainMeta(msg);
            activeTrain = MOTION_SOLVER.isTrainActive(msg.trainId());
        }
        if (activeTrain) {
            for (var carriage : msg.carriages()) prioritize(carriage.carriageId());
        }
    }

    private static void onTrainMotion(TrainMotionProtocol.TrainMotionBatchMsg batch) {
        Set<UUID> priorityCars = new HashSet<>();
        synchronized (MOTION_SOLVER_LOCK) {
            if (!MOTION_SOLVER.tryApplyTrainMotionBatch(batch)) return;
            for (TrainMotionProtocol.TrainMotionEntry entry : batch.updatedTrains()) {
                var meta = MOTION_SOLVER.trainMeta(entry.trainId()).orElse(null);
                if (meta != null) {
                    for (TrainMotionProtocol.CarriageMeta cm : meta.carriages()) {
                        priorityCars.add(cm.carriageId());
                    }
                }
                for (TrainMotionProtocol.FallbackCarriagePose fb : entry.fallbackPoses()) {
                    priorityCars.add(fb.carriageId());
                }
                TrainComposition comp = COMPOSITIONS_BY_TRAIN.get(entry.trainId());
                if (comp != null) {
                    priorityCars.addAll(comp.orderedCarriages());
                }
            }
        }
        // Retire departed carriages once, after solving the entire next tick.
        // A train ID can disappear while its cars move to another consist.
        hasScalarMotionStream = true;
        for (UUID carId : priorityCars) prioritize(carId);
    }

    private static void onComposition(SyncMessage.Composition msg) {
        List<SyncMessage.GetBody> requests;
        synchronized (ORCHESTRATOR_LOCK) {
            if (msg.compositionRevision() <= BODY_CACHE.latestCompositionRevision()) return;
            requests = BODY_CACHE.receive(msg);
            ConsistVisualOrchestrator orch = orchestrator();
            // Bind surviving cars before removing their previous consist.
            for (TrainComposition tc : msg.changed()) {
                discardOldGroups(COMPOSITIONS_BY_TRAIN.put(tc.trainId(), tc));
                for (UUID id : tc.orderedCarriages()) {
                    BODY_GROUP_TO_CARRIAGE.put(ActionGroupId.forMovingPart(id, "body"), id);
                }
                orch.setComposition(tc);
            }
            for (UUID removedTrain : msg.removed()) {
                discardOldGroups(COMPOSITIONS_BY_TRAIN.remove(removedTrain));
                orch.removeConsist(removedTrain);
            }
            markConsistSnapshotDirty();
        }
        for (var req : requests) sendGetBody(req);
        for (TrainComposition train : msg.changed()) {
            for (UUID carId : train.orderedCarriages()) scheduleAsyncSeedAndBake(carId);
        }
    }

    private static void discardOldGroups(TrainComposition previous) {
        if (previous == null) return;
        for (UUID id : previous.orderedCarriages()) {
            // BODY_CACHE already contains the entire new composition, including transferred cars.
            if (BODY_CACHE.member(id).isEmpty()) {
                BODY_GROUP_TO_CARRIAGE.remove(ActionGroupId.forMovingPart(id, "body"), id);
            }
        }
    }

    private static void onInterest(SyncMessage.Interest ack) {
        if (!BODY_CACHE.beginInterest(ack)) return;
        UUID id = ack.carriageId();
        if (!ack.tracking()) {
            synchronized (ORCHESTRATOR_LOCK) {
                PREPARED_BODIES.remove(id);
            }
            REQUESTED_INTEREST.remove(id);
            PREFETCH_IN_FLIGHT.remove(id);
            return;
        }

        REQUESTED_INTEREST.add(id);
        if (BODY_CACHE.hasPersistentBody(id) || DISK_SEED_CHECKED.contains(id)) {
            completeInterest(ack);
            return;
        }

        long gen = SESSION_GENERATION.get();
        PREFETCH_IN_FLIGHT.putIfAbsent(id, audioTickCounter);
        WORK.submit(new CarriageWorkQueue.Interest(id, ack.interestSeq()), true, () -> {
            try {
                seedFromDiskIfAbsent(id, gen);
                propagateAttachmentsToOrchestrator(id, gen);
            } finally {
                // Even a failed disk read must let the server supply the body.
                dispatchToClientThread(gen, () -> completeInterest(ack));
            }
        });
    }

    private static void completeInterest(SyncMessage.Interest ack) {
        UUID id = ack.carriageId();
        if (BODY_CACHE.trackedSequence(id) != ack.interestSeq()) return;
        var request = BODY_CACHE.completeInterest(ack);
        if (request.isPresent()) {
            sendGetBody(request.get());
        } else {
            PREFETCH_IN_FLIGHT.remove(id);
            scheduleAsyncBake(id, ack.interestSeq(), isPriorityCarriage(id));
        }
    }

    private static void onBody(SyncMessage.Body body) {
        UUID carId = body.carriageId();
        boolean first = !BODY_CACHE.hasPersistentBody(carId);
        if (!BODY_CACHE.receive(body)) return;
        PREFETCH_IN_FLIGHT.remove(carId);
        bodyChanged(carId, body.interestSeq(), null, true);
        if (first) {
            BODY_CACHE.persistentBody(carId).ifPresent(cached ->
                    PersistentCarriageBlockStore.appendNewCarriage(carId, cached.contentRevision(),
                            cached.cells(), Optional.ofNullable(PERSISTENT_ATTACHMENTS.get(carId))));
        }
    }

    private static void onPatch(SyncMessage.CellPatch patch) {
        UUID carId = patch.carriageId();
        var before = BODY_CACHE.body(carId).orElse(null);
        var impact = CarriageDynamicVisualEmitter.patchImpact(before, patch, externalActorDoor);
        var resync = BODY_CACHE.receive(patch, impact);
        if (resync.isPresent()) {
            sendGetBody(resync.get());
            return;
        }
        var after = BODY_CACHE.body(carId).orElse(null);
        if (after == null || before == null || before.contentRevision() == after.contentRevision()) return;
        boolean sameLayout = before.layout() == after.layout();
        boolean changedBlocks = !sameLayout && patch.changes().stream().anyMatch(change -> {
            var old = before.cells().get(change.cell());
            return old == null || change.block().isEmpty() || !old.blockId().equals(change.block().get().blockId());
        });
        bodyChanged(carId, patch.interestSeq(), sameLayout ? after.layout() : null, changedBlocks);
    }

    private static void bodyChanged(UUID carId, long seq, CarriageBody.Layout unchanged, boolean changedBlocks) {
        if (changedBlocks) pickScene.remove(carId);
        synchronized (ORCHESTRATOR_LOCK) {
            orchestrator().markCarriageDirty(carId);
        }
        ClientRayPicker.invalidate();
        markConsistSnapshotDirty();
        scheduleAsyncBake(carId, seq, isPriorityCarriage(carId), unchanged);
    }

    private static void onAttachments(CarriageAttachmentsMsg msg) {
        UUID carId = msg.carriageId();
        if (PERSISTENT_ATTACHMENTS.putIfAbsent(carId, msg) == null) {
            PersistentCarriageBlockStore.sealInitialAttachmentsIfMissing(carId, msg);
        }
        synchronized (ORCHESTRATOR_LOCK) {
            SESSION_ATTACHMENTS.put(carId, msg);
            orchestrator().setAttachments(carId, msg.attachments());
            markConsistSnapshotDirty();
        }
        // Attachments (stickers/signage/bogey metadata) contribute zero solid collision boxes,
        // so never trigger redundant CarriageCollisionBaker.bake() work on ATTACHMENTS_S2C.
    }

    private record CachedDisplayGlass(CarriageBody.Layout layout, PassengerPanelGlassOverlay.MovingCarriage group) {}

    private static final Map<UUID, CachedDisplayGlass> DISPLAY_GLASS_CACHE = new ConcurrentHashMap<>();

    private static List<PassengerPanelGlassOverlay.MovingCarriage> collectMovingDisplayGlass(float partialTick) {
        if (CURR_POSES.isEmpty()) return List.of();
        if (!(HexieNeoForgeClientInit.blockLightInspector() instanceof NeoForgeBlockLightInspector inspector)) {
            return List.of();
        }
        List<PassengerPanelGlassOverlay.MovingCarriage> result = null;
        for (UUID carId : CURR_POSES.keySet()) {
            var body = BODY_CACHE.body(carId).orElse(null);
            if (body == null) {
                DISPLAY_GLASS_CACHE.remove(carId);
                continue;
            }
            // Motion-only patches reuse the immutable layout. Replacing a body can reuse its revision.
            var cached = DISPLAY_GLASS_CACHE.get(carId);
            if (cached == null || cached.layout() != body.layout()) {
                cached = displayGlass(carId, body.layout(), inspector);
                DISPLAY_GLASS_CACHE.put(carId, cached);
            }
            if (cached.group().cells().isEmpty()) continue;
            if (result == null) result = new ArrayList<>();
            result.add(cached.group());
        }
        return result == null ? List.of() : result;
    }

    private static CachedDisplayGlass displayGlass(UUID carId, CarriageBody.Layout layout,
                                                   NeoForgeBlockLightInspector inspector) {
        List<PassengerPanelGlassOverlay.MovingCell> cells = new ArrayList<>();
        for (var entry : layout.cells().entrySet()) {
            BlockStateData b = entry.getValue();
            if (!PanelConversionCatalog.hasMountedPassengerDisplay(b)) continue;
            String part = b.properties().get("part");
            if (part != null && !"0".equals(part)) continue;
            BlockState mcState = inspector.resolveBlockState(b);
            if (mcState == null || mcState.isAir()) continue;
            if (!PassengerDisplayPanel.supports(mcState.getBlock())
                    || !PassengerDisplayPanel.isRoot(mcState)
                    || PanelDisplayMount.get(mcState) == PanelDisplayMount.NONE) continue;
            if (PassengerPanelModels.glass(mcState).isEmpty()) continue;
            cells.add(new PassengerPanelGlassOverlay.MovingCell(entry.getKey(), mcState));
        }
        long body = ActionGroupId.forMovingPart(carId, "body");
        return new CachedDisplayGlass(layout, new PassengerPanelGlassOverlay.MovingCarriage(carId, body, cells));
    }

    private static ConsistVisualOrchestrator createOrchestrator() {
        return new ConsistVisualOrchestrator(
                BODY_CACHE,
                HexieNeoForgeClientInit.blockLightInspector(),
                ClientVisualQueries::isRainingAt,
                HANDLE_LOOKUP,
                ASSET_AVAILABILITY,
                state -> ClientVisualQueries.mountedDisplay(HexieNeoForgeClientInit.blockLightInspector(), state),
                HexieNeoForgeClientInit.partTriangleSource());
    }

    private static ConsistVisualOrchestrator orchestrator() {
        ConsistVisualOrchestrator o = orchestrator;
        if (o == null) {
            o = createOrchestrator();
            orchestrator = o;
        }
        return o;
    }

    /**
     * Reclaims ONLY temporary session &amp; motion/interpolation caches on server disconnect.
     * Append-only persistent carriage block caches ({@code BODY_CACHE} persistent bodies,
     * {@code PERSISTENT_ATTACHMENTS}, and {@link PersistentCarriageBlockStore}) are NEVER removed or overwritten.
     */
    public static void clear() {
        clearTemporaryCaches();
    }

    public static void clearTemporaryCaches() {
        synchronized (BODY_CACHE) {
            SESSION_GENERATION.incrementAndGet();
            BODY_CACHE.resetSession();
            DISK_SEED_CHECKED.clear();
        }
        WORK.clear();
        synchronized (MOTION_SOLVER_LOCK) {
            MOTION_SOLVER.clearSession();
        }
        L1_MAP.disconnect();
        hasScalarMotionStream = false;
        SESSION_ATTACHMENTS.clear();
        COMPOSITIONS_BY_TRAIN.clear();
        REQUESTED_INTEREST.clear();
        PRIORITY_CARRIAGES.clear();
        BACKGROUND_PREFETCH_QUEUE.clear();
        QUEUED_PREFETCH.clear();
        PREFETCH_IN_FLIGHT.clear();
        PREV_POSES.clear();
        CURR_POSES.clear();
        PREV_PLAYED_FRAMES.clear();
        CURR_PLAYED_FRAMES.clear();
        PREV_MOTIONS.clear();
        lastLegacyPoseTick = 0;
        PENDING_NET_POSES.set(null);
        WHEEL_ANGLES_DEG.clear();
        QJ_UNWRAPPED_DEG.clear();
        pickScene = new CarriageRayScene();
        BODY_GROUP_TO_CARRIAGE.clear();
        DISPLAY_GLASS_CACHE.clear();
        ClientRayPicker.invalidate();
        synchronized (ORCHESTRATOR_LOCK) {
            PREPARED_BODIES.clear();
            HUNTING.clear();
            ConsistVisualOrchestrator o = orchestrator;
            if (o != null) {
                o.clear();
            }
        }
        hadActiveConsist = false;
        lastEmittedSnapshotVersion = Long.MIN_VALUE;
        lastEmittedAudioTick = Long.MIN_VALUE;
        lastEmittedAssetGen = Long.MIN_VALUE;
        lastEmittedCamChunk = Long.MIN_VALUE;
        markConsistSnapshotDirty();
        ClientCarriagePhysicsController.clear();
    }

    public static void setL1MapSubscribed(boolean subscribe, String dimensionId) {
        String dim = dimensionId == null ? "" : dimensionId.trim();
        if (subscribe && dim.isEmpty() && Minecraft.getInstance().level != null) {
            dim = Minecraft.getInstance().level.dimension().location().toString();
        }
        L1_MAP.subscribe(subscribe ? dim : null);
        HexieCore.network().sendToServer(
                ConsistSyncProtocol.L1_MAP_SUBSCRIBE_C2S,
                ConsistSyncProtocol.L1_MAP_SUBSCRIBE_CODEC.encode(
                        new ConsistSyncProtocol.L1MapSubscribeMsg(subscribe, dim, true, true)));
    }

    public static Optional<ConsistSyncProtocol.L1MapSnapshotMsg> latestL1MapSnapshot() {
        return Optional.ofNullable(L1_MAP.current());
    }

    public static ClientTrackMotionSolver motionSolver() {
        return MOTION_SOLVER;
    }

    private static void dispatchToClientThread(long expectedGen, Runnable action) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.execute(() -> {
                if (expectedGen == SESSION_GENERATION.get()) {
                    action.run();
                }
            });
        } else if (expectedGen == SESSION_GENERATION.get()) {
            action.run();
        }
    }

    private static void seedFromDiskIfAbsent(UUID id, long gen) {
        if (gen != SESSION_GENERATION.get() || BODY_CACHE.hasPersistentBody(id) || DISK_SEED_CHECKED.contains(id)) return;
        var record = PersistentCarriageBlockStore.load(id).orElse(null);
        boolean installed;
        synchronized (BODY_CACHE) {
            if (gen != SESSION_GENERATION.get()) return;
            DISK_SEED_CHECKED.add(id);
            if (record == null) return;
            record.attachments().ifPresent(att -> PERSISTENT_ATTACHMENTS.putIfAbsent(id, att));
            installed = (!record.cells().isEmpty() || record.contentRevision() > 0L)
                    && BODY_CACHE.seedPersistentBody(id, new CarriageBody<>(
                            record.contentRevision(), record.cells(), Optional.empty()));
        }
        if (installed) {
            synchronized (ORCHESTRATOR_LOCK) {
                if (gen != SESSION_GENERATION.get()) return;
                orchestrator().markCarriageDirty(id);
                markConsistSnapshotDirty();
            }
        }
    }

    private static void propagateAttachmentsToOrchestrator(UUID carriageId, long expectedGen) {
        synchronized (ORCHESTRATOR_LOCK) {
            if (expectedGen != SESSION_GENERATION.get()) return;
            if (restoreCachedAttachments(orchestrator(), carriageId)) markConsistSnapshotDirty();
        }
    }

    // Read and apply under ORCHESTRATOR_LOCK so a disk seed cannot overwrite a newer session packet.
    private static boolean restoreCachedAttachments(ConsistVisualOrchestrator orch, UUID carriageId) {
        CarriageAttachmentsMsg cached = attachmentsFor(carriageId).orElse(null);
        if (cached == null) return false;
        orch.setAttachments(carriageId, cached.attachments());
        return true;
    }

    private static boolean needsBake(CarriageBody<CarriageCollisionVolume> body) {
        return body != null && (body.baked().isEmpty()
                || body.baked().get().contentRevision() != body.collisionRevision());
    }

    private static void bakeBodyOffThread(UUID carriageId, long seq, long gen) {
        bakeBodyOffThread(carriageId, seq, gen, null);
    }

    private static void bakeBodyOffThread(UUID carriageId, long seq, long gen, CarriageBody.Layout unchanged) {
        if (gen != SESSION_GENERATION.get()) return;
        var body = BODY_CACHE.body(carriageId).orElse(null);
        if (!needsBake(body)) return;
        var attachments = attachmentsFor(carriageId);
        var baked = CarriageCollisionBaker.bake(body.collisionRevision(), body.cells(), attachments, true);
        synchronized (BODY_CACHE) {
            if (gen != SESSION_GENERATION.get()
                    || !BODY_CACHE.installCollision(carriageId, seq, body.collisionRevision(), baked)
                    || body.cells().isEmpty()) return;
        }
        // Animated doors need fresh collision, but their body, decals and outlines stay live.
        // Recheck identity here because a structural edit can overtake the queued task.
        if (body.layout() == unchanged && CURR_POSES.containsKey(carriageId)) return;
        if (BODY_CACHE.trackedSequence(carriageId) >= 0 || isPriorityCarriage(carriageId)) {
            prepareImages(body, attachments, gen);
        }
        if (CURR_POSES.containsKey(carriageId)) return;
        // Collision is usable immediately. Do the two immutable scans before the first
        // visible pose when the server sends the carriage in advance.
        var consumer = HexieNeoForgeClientInit.renderConsumer();
        if (consumer != null) consumer.compiler().prepareCarriageStates(body.layout().cells());
        var ready = new PreparedBody(new ConsistVisualOrchestrator.PreparedCarriage(carriageId, body.layout()),
                new CarriageRayScene.Owners(body.cells()), true);
        synchronized (ORCHESTRATOR_LOCK) {
            if (gen != SESSION_GENERATION.get() || CURR_POSES.containsKey(carriageId)
                    || (seq >= 0 && seq != BODY_CACHE.trackedSequence(carriageId))) return;
            rememberPrepared(carriageId, ready);
        }
    }

    // Start local reads while the server is sending the rest of the train. Requests for
    // absent images remain on the render path with its existing download limits.
    private static void prepareImages(CarriageBody<?> body, Optional<CarriageAttachmentsMsg> attachments, long gen) {
        var hashes = new java.util.HashSet<willow.train.hexie.base.asset.AssetHash>();
        for (var cell : body.layout().cells().values()) {
            var data = cell.payload().orElse(null);
            if (data instanceof FreePaintPanelCellData || data instanceof FreePaintRoofCellData
                    || data instanceof FreePaintOmniCellData) {
                hashes.addAll(data.referencedAssets());
            }
        }
        if (attachments.isPresent()) {
            for (var entry : attachments.get().attachments()) {
                if (entry.data().payload() instanceof StickerAttachmentPayload sticker) {
                    hashes.addAll(sticker.referencedAssets());
                }
            }
        }
        for (var hash : hashes) {
            if (gen != SESSION_GENERATION.get()) return;
            CustomClientAssetCache.manager().rgbaForHashNonBlocking(hash.hex(), null);
        }
    }

    // Called only under ORCHESTRATOR_LOCK. Prefetched and recently departed cars share one limit.
    private static void rememberPrepared(UUID id, PreparedBody ready) {
        PREPARED_BODIES.putLast(id, ready);
        if (PREPARED_BODIES.size() > MAX_PREPARED_BODIES) PREPARED_BODIES.pollFirstEntry();
    }

    private static void rememberDeparting(ConsistVisualOrchestrator orch, UUID id) {
        if (BODY_CACHE.trackedSequence(id) < 0) return;
        var body = BODY_CACHE.body(id).orElse(null);
        if (body == null || body.cells() != body.layout().cells() || body.cells().size() > 1024) return;
        var visuals = orch.preparedCarriage(id, body.layout());
        var bounds = pickScene.boundsOnly(id);
        if (visuals != null && bounds != null) {
            rememberPrepared(id, new PreparedBody(visuals, bounds, false));
        }
    }

    // Spread model-dependent preparation over ticks when tracking starts before the first pose.
    // No live scene entry is created. Earlier arrivals immediately use the regular assembly path.
    private static void prepareNextBody() {
        var consumer = HexieNeoForgeClientInit.renderConsumer();
        if (consumer == null) return;
        consumer.compiler().expireDepartedBodies();
        synchronized (ORCHESTRATOR_LOCK) {
            if (PREPARED_BODIES.isEmpty() || orchestrator == null) return;
            for (var entry : PREPARED_BODIES.entrySet()) {
                var ready = entry.getValue();
                if (!ready.pending()) continue;
                UUID id = entry.getKey();
                if (CURR_POSES.containsKey(id) || BODY_CACHE.trackedSequence(id) < 0) continue;
                var body = BODY_CACHE.body(id).orElse(null);
                if (body == null || !ready.visuals().matches(body.layout())
                        || body.layout().cells().size() > 1024) continue;
                consumer.compiler().prepareCarriageLayout(body.layout());
                var visuals = consumer.needsPointLights() ? orchestrator.prepareLamps(ready.visuals()) : ready.visuals();
                entry.setValue(new PreparedBody(visuals, ready.owners(), false));
                break;
            }
        }
    }

    private static void scheduleAsyncSeedAndBake(UUID carriageId) {
        scheduleAsyncSeedAndBake(carriageId, isPriorityCarriage(carriageId));
    }

    private static void scheduleAsyncSeedAndBake(UUID carriageId, boolean highPriority) {
        if (carriageId == null) return;
        if (DISK_SEED_CHECKED.contains(carriageId) && !BODY_CACHE.hasPersistentBody(carriageId)) {
            if (BODY_CACHE.needsBodyDownload(carriageId)) {
                enqueuePrefetch(carriageId, highPriority);
            }
            return;
        }
        long gen = SESSION_GENERATION.get();
        WORK.submit(new CarriageWorkQueue.Seed(carriageId), highPriority, () -> {
            seedFromDiskIfAbsent(carriageId, gen);
            bakeBodyOffThread(carriageId, -1L, gen);
            if (gen != SESSION_GENERATION.get()) return;
            propagateAttachmentsToOrchestrator(carriageId, gen);
            if (BODY_CACHE.needsBodyDownload(carriageId)) {
                dispatchToClientThread(gen, () -> enqueuePrefetch(carriageId, isPriorityCarriage(carriageId)));
            }
        });
    }

    private static void scheduleAsyncBake(UUID carriageId, long seq, boolean highPriority) {
        scheduleAsyncBake(carriageId, seq, highPriority, null);
    }

    private static void scheduleAsyncBake(UUID carriageId, long seq, boolean highPriority,
                                          CarriageBody.Layout unchanged) {
        var body = BODY_CACHE.body(carriageId).orElse(null);
        if (!needsBake(body)) return;
        long gen = SESSION_GENERATION.get();
        WORK.submit(new CarriageWorkQueue.Bake(carriageId, seq, body.collisionRevision()), highPriority,
                () -> bakeBodyOffThread(carriageId, seq, gen, unchanged));
    }

    private static void enqueuePrefetch(UUID carriageId, boolean priority) {
        if (carriageId == null) return;
        if (priority) {
            PRIORITY_CARRIAGES.add(carriageId);
            return;
        }
        if (!BODY_CACHE.needsBodyDownload(carriageId) || PREFETCH_IN_FLIGHT.containsKey(carriageId)) {
            return;
        }
        if (QUEUED_PREFETCH.add(carriageId)) {
            BACKGROUND_PREFETCH_QUEUE.addLast(carriageId);
        }
    }

    private static boolean isPriorityCarriage(UUID carriageId) {
        return carriageId != null && (CURR_POSES.containsKey(carriageId) || PRIORITY_CARRIAGES.contains(carriageId));
    }

    static boolean isActiveMotionCarriage(UUID carriageId) {
        return activeMotionTrain(carriageId) != null;
    }

    private static UUID activeMotionTrain(UUID carriageId) {
        if (carriageId == null) return null;
        var member = BODY_CACHE.member(carriageId).orElse(null);
        synchronized (MOTION_SOLVER_LOCK) {
            return MOTION_SOLVER.activeCarriageOwner(carriageId, member != null ? member.trainId() : null);
        }
    }

    private static void pumpPrefetchQueue() {
        long now = audioTickCounter;
        Iterator<Map.Entry<UUID, Long>> inFlightIt = PREFETCH_IN_FLIGHT.entrySet().iterator();
        while (inFlightIt.hasNext()) {
            Map.Entry<UUID, Long> entry = inFlightIt.next();
            UUID id = entry.getKey();
            boolean priority = isPriorityCarriage(id);
            if (!BODY_CACHE.needsBodyDownload(id) || (!priority && compositionForCarriage(id).isEmpty())) {
                inFlightIt.remove();
            } else if (now - entry.getValue() >= PREFETCH_RETRY_TICKS) {
                inFlightIt.remove();
                enqueuePrefetch(id, priority);
            }
        }

        // Priority carriages (in CURR_POSES / AOI) always pull ahead of the background cap
        Map<UUID, ClientCarriagePose> pendingLegacy = PENDING_NET_POSES.get();
        for (UUID id : PRIORITY_CARRIAGES) {
            boolean inCurrPoses = CURR_POSES.containsKey(id);
            boolean inPendingLegacy = pendingLegacy != null && pendingLegacy.containsKey(id);
            if (!inCurrPoses && !inPendingLegacy && !isActiveMotionCarriage(id)) {
                PRIORITY_CARRIAGES.remove(id);
                continue;
            }
            if (WORK.seeding(id)) {
                continue;
            }
            if (BODY_CACHE.needsBodyDownload(id)) {
                if (!PREFETCH_IN_FLIGHT.containsKey(id)) {
                    requestCarriagePrefetch(id, now);
                }
            } else if (inCurrPoses && BODY_CACHE.trackedSequence(id) < 0) {
                if (REQUESTED_INTEREST.add(id)) {
                    sendInterest(id, true);
                }
            }
        }

        // Paced background full-carriage prefetch capped at MAX_PREFETCH_IN_FLIGHT concurrent downloads
        while (PREFETCH_IN_FLIGHT.size() < MAX_PREFETCH_IN_FLIGHT) {
            UUID id = BACKGROUND_PREFETCH_QUEUE.pollFirst();
            if (id == null) break;
            QUEUED_PREFETCH.remove(id);
            if (!BODY_CACHE.needsBodyDownload(id)) continue;
            if (compositionForCarriage(id).isEmpty() && !isPriorityCarriage(id)) continue;
            if (PREFETCH_IN_FLIGHT.containsKey(id)) continue;
            requestCarriagePrefetch(id, now);
        }
    }

    private static void requestCarriagePrefetch(UUID id, long tick) {
        PREFETCH_IN_FLIGHT.put(id, tick);
        if (REQUESTED_INTEREST.add(id)) {
            sendInterest(id, true);
            return;
        }
        long trackedSeq = BODY_CACHE.trackedSequence(id);
        if (trackedSeq >= 0) {
            sendGetBody(new SyncMessage.GetBody(id, trackedSeq, BODY_CACHE.currentContentRevision(id)));
        } else {
            sendInterest(id, true);
        }
    }

    public static List<Cell> animatedCells(UUID id) {
        return pickScene.animatedCells(id);
    }

    public static double carriageRadius(UUID id) {
        return pickScene.radius(id);
    }

    public static void visitMovingParts(UUID id, Cell cell, CarriageDynamicVisualEmitter.PartVisitor visitor) {
        var body = BODY_CACHE.body(id).orElse(null);
        if (body == null) return;
        BlockStateData state = body.cells().get(cell);
        if (state == null) return;
        synchronized (ORCHESTRATOR_LOCK) {
            if (orchestrator != null) orchestrator.visitMovingParts(id, cell, state, visitor);
        }
    }

    public static Optional<CarriageBody<CarriageCollisionVolume>> clientBody(UUID carriageId) {
        return BODY_CACHE.body(carriageId);
    }

    public static CarriageRayScene.Hit pickCarriage(SurfaceRay ray, double reach, float partial, long tick) {
        return pickCarriage(ray, reach, partial, tick, null);
    }

    public static CarriageRayScene.Hit pickCarriage(SurfaceRay ray, double reach, float partial, long tick,
                                                    UUID wrenchCarriage) {
        synchronized (ORCHESTRATOR_LOCK) {
            return pickScene.pick(ray, reach, partial, tick, orchestrator, wrenchCarriage);
        }
    }

    /** Returns the pre-baked {@link CarriageCollisionVolume} cached directly inside {@code BODY_CACHE}. */
    public static Optional<CarriageCollisionVolume> collisionVolume(UUID carriageId) {
        if (carriageId == null) return Optional.empty();
        return BODY_CACHE.body(carriageId).flatMap(CarriageBody::baked);
    }

    public static Optional<CarriageAttachmentsMsg> attachmentsFor(UUID carriageId) {
        if (carriageId == null) return Optional.empty();
        CarriageAttachmentsMsg session = SESSION_ATTACHMENTS.get(carriageId);
        return Optional.ofNullable(session != null ? session : PERSISTENT_ATTACHMENTS.get(carriageId));
    }

    /**
     * Advances {@code PREV_POSES -> CURR_POSES} deterministically ONCE per client tick and feeds
     * {@link ConsistVisualOrchestrator} with carriage-local bogey poses and continuous wheel angles.
     */
    public static void advanceClientTickPoses() {
        poseTickCounter++;
        PREV_POSES.keySet().retainAll(CURR_POSES.keySet());
        PREV_POSES.putAll(CURR_POSES);
        boolean scalar = hasScalarMotionStream;
        long interval = advancePoseStream(scalar);
        for (UUID carId : CURR_POSES.keySet()) prioritize(carId);

        synchronized (ORCHESTRATOR_LOCK) {
            ConsistVisualOrchestrator orch = orchestrator();
            Minecraft mc = Minecraft.getInstance();
            Vec camera = ClientVisualQueries.cameraPosition(mc);
            prepareAndPublish(orch, interval, scalar);
            retireDepartures(orch);
            long time = mc != null && mc.level != null ? mc.level.getGameTime() : poseTickCounter;
            orch.tick(poseTickCounter, time, camera);
            if (orch.hasDirtyTrains()) markConsistSnapshotDirty();
            updateSupportFrames(orch);
        }
    }

    private static long advancePoseStream(boolean scalar) {
        if (!scalar) {
            Map<UUID, ClientCarriagePose> incoming = PENDING_NET_POSES.getAndSet(null);
            if (incoming == null) return 1L;
            long interval = lastLegacyPoseTick > 0 ? poseTickCounter - lastLegacyPoseTick : 1L;
            lastLegacyPoseTick = poseTickCounter;
            CURR_POSES.keySet().retainAll(incoming.keySet());
            CURR_POSES.putAll(incoming);
            return interval;
        }

        Map<UUID, ClientCarriagePose> solved;
        synchronized (MOTION_SOLVER_LOCK) {
            solved = MOTION_SOLVER.advanceAndSolve(TICK_DT);
        }
        CURR_POSES.putAll(solved);
        for (var old : PREV_POSES.values()) {
            UUID id = old.carriageId();
            if (solved.containsKey(id)) continue;
            // Retain a transferred car under its new owner while its first
            // solution is pending. Never recreate the departed train.
            UUID owner = activeMotionTrain(id);
            if (owner == null) CURR_POSES.remove(id);
            else if (!owner.equals(old.trainId())) {
                CURR_POSES.put(id, new ClientCarriagePose(owner, id, old.bodyPose(),
                        old.bogeys(), old.speedMps(), old.derailStatus()));
            }
        }
        return 1L;
    }

    private static void prepareAndPublish(ConsistVisualOrchestrator orch, long interval, boolean scalar) {
        // All members must participate in the same suspension step before any poses are published.
        var poses = new ArrayList<TickPose>(CURR_POSES.size());
        var inputs = new LinkedHashMap<UUID, ClientHuntingController.CarriageInput>(CURR_POSES.size() * 2);
        for (ClientCarriagePose current : CURR_POSES.values()) {
            UUID id = current.carriageId();
            ClientCarriagePose previous = PREV_POSES.get(id);
            if (previous == null) restoreCarriage(orch, id);
            TickPose pose = TickPose.between(previous, current, interval);
            poses.add(pose);
            inputs.put(id, pose.huntingInput(orch));
        }

        boolean loaded = VehicleConfig.SPEC.isLoaded();
        HUNTING.tick(TICK_DT, !loaded || VehicleConfig.HUNTING_ENABLED.get(),
                loaded ? VehicleConfig.HUNTING_INTENSITY.get() : 1.0,
                (loaded ? VehicleConfig.HUNTING_FALLBACK_SPEED_KMH.get() : 160.0) / 3.6,
                COMPOSITIONS_BY_TRAIN.values(), inputs);
        for (TickPose pose : poses) pose.publish(orch, scalar);
    }

    private static void restoreCarriage(ConsistVisualOrchestrator orch, UUID carId) {
        // Returning to view may deliver only a pose, with no further body or attachment packets.
        PreparedBody ready = PREPARED_BODIES.remove(carId);
        if (ready != null && orch.acceptPreparedCarriage(ready.visuals())) {
            pickScene.prepare(carId, ready.owners());
        }
        restoreCachedAttachments(orch, carId);
    }

    private record TickPose(ClientCarriagePose current, ClientCarriagePose previous, boolean snap,
                            Vec position, Quat rotation, Vec from, Quat fromRotation, Point3 velocity) {
        private static final Point3 ZERO = new Point3(0.0, 0.0, 0.0);

        static TickPose between(ClientCarriagePose previous, ClientCarriagePose current, long interval) {
            RenderPose to = ActionGroupGraph.toRenderPose(current.bodyPose());
            Vec position = to.translation();
            Quat rotation = to.rotation().normalize();
            if (previous == null || current == previous) {
                return new TickPose(current, previous, previous == null, position, rotation, position, rotation, ZERO);
            }
            RenderPose prior = ActionGroupGraph.toRenderPose(previous.bodyPose());
            Vec from = prior.translation();
            Quat start = prior.rotation().normalize();
            double dx = position.x() - from.x();
            double dy = position.y() - from.y();
            double dz = position.z() - from.z();
            double dot = Math.abs(rotation.x() * start.x() + rotation.y() * start.y()
                    + rotation.z() * start.z() + rotation.w() * start.w());
            double speed = Math.max(Math.abs(current.speedMps()), Math.abs(previous.speedMps()));
            boolean snap = dot < 0.5 || CarriagePoseInterpolation.discontinuous(dx * dx + dy * dy + dz * dz, speed, interval);
            Point3 velocity = snap ? ZERO : new Point3(dx / interval, dy / interval, dz / interval);
            return new TickPose(current, previous, snap, position, rotation, from, start, velocity);
        }

        ClientHuntingController.CarriageInput huntingInput(ConsistVisualOrchestrator orch) {
            UUID id = current.carriageId();
            var bogeys = new ArrayList<ClientHuntingController.BogeyInput>(current.bogeys().size());
            for (var b : current.bogeys().values()) {
                bogeys.add(new ClientHuntingController.BogeyInput(b.bogeyId(), b.modelId(), b.position(),
                        b.tangent(), b.bodyMount(), b.reversed(), b.routeDistanceM()));
            }
            var body = current.bodyPose();
            return new ClientHuntingController.CarriageInput(current.trainId(), id,
                    isCarriageReversed(current.trainId(), id), current.derailStatus() == DerailState.Status.DERAILED,
                    snap, current.speedMps(),
                    new VehicleHuntingMotion.BodyPose(body.position(), body.yaw(), body.pitch(), body.roll()),
                    bogeys, orch.huntingCouplers(id, HexieCore.couplers()));
        }

        private ConsistVisualOrchestrator.Motion motion(boolean scalar, ConsistVisualOrchestrator.Motion prior) {
            var hunting = HUNTING.frame(current.carriageId());
            // Reusing a scalar sample while waiting for route data must not spin the wheels.
            boolean held = scalar && current == previous;
            if (held && prior != null && prior.hunting().equals(hunting)) return prior;

            var bogeys = new LinkedHashMap<UUID, ConsistVisualOrchestrator.BogeySample>(current.bogeys().size());
            for (var b : current.bogeys().values()) {
                double delta = held ? 0 : b.wheelRpm() * 6.0 * TICK_DT;
                double angle = WHEEL_ANGLES_DEG.getOrDefault(b.bogeyId(), 0.0) - delta;
                WHEEL_ANGLES_DEG.put(b.bogeyId(), angle);
                bogeys.put(b.bogeyId(), ConsistVisualOrchestrator.visualBogeySample(b, position, rotation, angle));
            }
            return new ConsistVisualOrchestrator.Motion(current.speedMps(), bogeys, hunting);
        }

        void publish(ConsistVisualOrchestrator orch, boolean scalar) {
            UUID id = current.carriageId();
            var prior = PREV_MOTIONS.get(id);
            var motion = motion(scalar, prior);
            Point3 to = new Point3(position.x(), position.y(), position.z());
            if (scalar && !snap) {
                Point3 start = new Point3(from.x(), from.y(), from.z());
                orch.acceptDirectPose(current.trainId(), id,
                        poseTickCounter - 1L, start, velocity, fromRotation, prior != null ? prior : motion,
                        poseTickCounter, to, velocity, rotation, motion);
            } else {
                orch.acceptPose(current.trainId(), id, poseTickCounter, to, velocity, rotation, motion, snap);
            }
            if (snap || !position.equals(from) || !rotation.equals(fromRotation)
                    || Math.abs(current.speedMps()) > 1e-6 || !motion.equals(prior)) {
                orch.markTrainDirty(current.trainId());
            }
            PREV_MOTIONS.put(id, motion);
        }
    }

    private static void retireDepartures(ConsistVisualOrchestrator orch) {
        Set<UUID> departed = null;
        for (ClientCarriagePose old : PREV_POSES.values()) {
            UUID id = old.carriageId();
            ClientCarriagePose current = CURR_POSES.get(id);
            if (current != null && current.trainId().equals(old.trainId())) continue;
            if (departed == null) departed = new HashSet<>();
            departed.add(old.trainId());
            if (current == null) retireCarriage(orch, old);
        }
        if (departed == null) return;
        for (ClientCarriagePose current : CURR_POSES.values()) {
            departed.remove(current.trainId());
            if (departed.isEmpty()) return;
        }
        for (UUID id : departed) orch.hideConsist(id);
        markConsistSnapshotDirty();
    }

    private static void retireCarriage(ConsistVisualOrchestrator orch, ClientCarriagePose old) {
        UUID id = old.carriageId();
        PREV_MOTIONS.remove(id);
        PREV_PLAYED_FRAMES.remove(id);
        CURR_PLAYED_FRAMES.remove(id);
        PRIORITY_CARRIAGES.remove(id);
        rememberDeparting(orch, id);
        pickScene.remove(id);
        DISPLAY_GLASS_CACHE.remove(id);
        for (UUID bogeyId : old.bogeys().keySet()) {
            WHEEL_ANGLES_DEG.remove(bogeyId);
            QJ_UNWRAPPED_DEG.remove(bogeyId);
        }
        HUNTING.removeCarriage(id);
        PREFETCH_IN_FLIGHT.remove(id);
        orch.removeCarriage(id);
    }

    /** Collision, passenger movement and picking use the same swaying body as rendering. */
    private static void updateSupportFrames(ConsistVisualOrchestrator orch) {
        for (var pose : CURR_POSES.values()) {
            UUID carId = pose.carriageId();
            var from = orch.renderedPose(carId, 0.0f).orElse(null);
            var to = orch.renderedPose(carId, 1.0f).orElse(null);
            if (from != null) PREV_PLAYED_FRAMES.put(carId, supportFrameFromRenderPose(from));
            if (to != null) CURR_PLAYED_FRAMES.put(carId, supportFrameFromRenderPose(to));
            var current = CURR_PLAYED_FRAMES.get(carId);
            var previous = PREV_PLAYED_FRAMES.get(carId);
            Vec end = current != null ? current.origin() : pose.bodyPose().worldPosition();
            pickScene.update(carId, previous != null ? previous.origin() : end, end);
        }
    }

    public static Optional<ClientCarriagePose> latestCarriagePose(UUID carriageId) {
        return carriageId == null ? Optional.empty() : Optional.ofNullable(CURR_POSES.get(carriageId));
    }

    public static Collection<ClientCarriagePose> allCurrentPoses() {
        return CURR_POSES.values();
    }

    public static Optional<SupportFrame> currentSupportFrame(UUID carriageId) {
        if (carriageId == null) return Optional.empty();
        SupportFrame played = CURR_PLAYED_FRAMES.get(carriageId);
        if (played != null) return Optional.of(played);
        ClientCarriagePose p = CURR_POSES.get(carriageId);
        return p == null ? Optional.empty() : Optional.of(TrainSimulationWorld.supportFrameFromBodyPose(p.bodyPose()));
    }

    public static Optional<SupportFrame> previousSupportFrame(UUID carriageId) {
        if (carriageId == null) return Optional.empty();
        SupportFrame played = PREV_PLAYED_FRAMES.get(carriageId);
        if (played != null) return Optional.of(played);
        ClientCarriagePose p = PREV_POSES.get(carriageId);
        if (p == null) p = CURR_POSES.get(carriageId);
        return p == null ? Optional.empty() : Optional.of(TrainSimulationWorld.supportFrameFromBodyPose(p.bodyPose()));
    }

    /** Sub-tick interpolated authoritative (non-hunting) base {@link RenderPose}. */
    public static Optional<RenderPose> interpolatedBaseRenderPose(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        synchronized (ORCHESTRATOR_LOCK) {
            ConsistVisualOrchestrator orch = orchestrator;
            if (orch != null) {
                Optional<RenderPose> base = orch.basePose(carriageId, partialTick);
                if (base.isPresent()) return base;
            }
        }
        return fallbackBasePose(carriageId, Math.max(0.0, Math.min(1.0, partialTick)));
    }

    private static Optional<RenderPose> fallbackBasePose(UUID carriageId, double t) {
        ClientCarriagePose curr = CURR_POSES.get(carriageId);
        if (curr == null) return Optional.empty();
        ClientCarriagePose prev = PREV_POSES.getOrDefault(carriageId, curr);
        RenderPose p0 = ActionGroupGraph.toRenderPose(prev.bodyPose());
        RenderPose p1 = ActionGroupGraph.toRenderPose(curr.bodyPose());
        Vec pos = p0.translation().add(p1.translation().subtract(p0.translation()).scale(t));
        Quat rot = p0.rotation().slerp(p1.rotation(), t);
        return Optional.of(RenderPose.rigid(pos, rot));
    }

    /** Sub-tick interpolated {@link HuntingFrame} locked to the orchestrator's rendered playback frame. */
    public static HuntingFrame interpolatedHuntingFrame(UUID carriageId, float partialTick) {
        if (carriageId == null) return HuntingFrame.ZERO;
        double t = Math.max(0.0, Math.min(1.0, partialTick));
        synchronized (ORCHESTRATOR_LOCK) {
            ConsistVisualOrchestrator orch = orchestrator;
            if (orch != null) {
                Optional<HuntingFrame> hf = orch.huntingFrame(carriageId, partialTick);
                if (hf.isPresent()) return hf.get();
            }
            return HuntingFrame.interpolate(HUNTING.previousFrame(carriageId), HUNTING.frame(carriageId), t, TICK_DT);
        }
    }

    /** Sub-tick interpolated hunting-presented {@link RenderPose} locked to the orchestrator's rendered playback frame. */
    public static Optional<RenderPose> interpolatedRenderPose(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        double t = Math.max(0.0, Math.min(1.0, partialTick));
        HuntingFrame fallbackHf;
        synchronized (ORCHESTRATOR_LOCK) {
            ConsistVisualOrchestrator orch = orchestrator;
            if (orch != null) {
                Optional<RenderPose> played = orch.renderedPose(carriageId, partialTick);
                if (played.isPresent()) return played;
            }
            fallbackHf = HuntingFrame.interpolate(HUNTING.previousFrame(carriageId), HUNTING.frame(carriageId), t, TICK_DT);
        }
        return fallbackBasePose(carriageId, t)
                .map(base -> CarriageDynamicVisualEmitter.applyHuntingToBodyPose(base, fallbackHf));
    }

    /** Sub-tick interpolated spatial {@link Pose} for carriage interaction picking &amp; seated tracking. */
    public static Optional<Pose> interpolatedSpatialPose(UUID carriageId, float partialTick) {
        return interpolatedRenderPose(carriageId, partialTick).map(rp -> new Pose(
                rp.translation(),
                new willow.train.hexie.base.spatial.model.Quat(
                        rp.rotation().x(), rp.rotation().y(), rp.rotation().z(), rp.rotation().w())));
    }

    /** Sub-tick interpolated hunting-presented {@link SupportFrame} for smooth standing/seated player rendering. */
    public static Optional<SupportFrame> interpolatedSupportFrame(UUID carriageId, float partialTick) {
        return interpolatedRenderPose(carriageId, partialTick).map(NeoForgeConsistClientBridge::supportFrameFromRenderPose);
    }

    /** Sub-tick interpolated non-hunting base {@link SupportFrame} for local remote-player contact resolution. */
    public static Optional<SupportFrame> interpolatedBaseSupportFrame(UUID carriageId, float partialTick) {
        return interpolatedBaseRenderPose(carriageId, partialTick).map(NeoForgeConsistClientBridge::supportFrameFromRenderPose);
    }

    private static ClientHuntingController.BogeySpec resolveBogeySpec(String modelId) {
        if (modelId == null || modelId.isBlank()) return ClientHuntingController.BogeySpec.DEFAULT;
        try {
            BlockId id = BlockId.parse(modelId);
            return HexieCore.bogeys().find(id)
                    .map(t -> new ClientHuntingController.BogeySpec(
                            t.model().geometry(),
                            t.model().operating(),
                            t.model().type(),
                            t.model().lateralLimit()))
                    .orElse(ClientHuntingController.BogeySpec.DEFAULT);
        } catch (RuntimeException ignored) {
            return ClientHuntingController.BogeySpec.DEFAULT;
        }
    }

    public static boolean isCarriageReversed(UUID trainId, UUID carriageId) {
        if (carriageId == null || trainId == null) return false;
        var member = BODY_CACHE.member(carriageId).orElse(null);
        if (member != null && trainId.equals(member.trainId())) return member.reversed();
        synchronized (MOTION_SOLVER_LOCK) {
            var meta = MOTION_SOLVER.trainMeta(trainId).orElse(null);
            if (meta == null) return false;
            for (var car : meta.carriages()) {
                if (carriageId.equals(car.carriageId())) return car.reversed();
            }
            return false;
        }
    }

    private static SupportFrame supportFrameFromRenderPose(RenderPose rp) {
        var q = new willow.train.hexie.base.spatial.model.Quat(
                rp.rotation().x(), rp.rotation().y(), rp.rotation().z(), rp.rotation().w());
        return new SupportFrame(
                rp.translation(),
                q.rotate(new Vec(1, 0, 0)),
                q.rotate(new Vec(0, 1, 0)),
                q.rotate(new Vec(0, 0, 1)));
    }

    public static Optional<TrainComposition> compositionForCarriage(UUID carriageId) {
        return BODY_CACHE.member(carriageId).map(member -> COMPOSITIONS_BY_TRAIN.get(member.trainId()));
    }

    public static Optional<ClientCarriagePose> nearestCarriagePose(double wx, double wy, double wz, double maxDist) {
        double bestSq = maxDist * maxDist;
        ClientCarriagePose best = null;
        for (ClientCarriagePose pose : CURR_POSES.values()) {
            double dx = pose.bodyPose().position().x() - wx;
            double dy = pose.bodyPose().position().y() - wy;
            double dz = pose.bodyPose().position().z() - wz;
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq <= bestSq) {
                bestSq = dSq;
                best = pose;
            }
        }
        return Optional.ofNullable(best);
    }

    public static Pose toSpatialPose(VehicleConstraintSolver.BodyPose bp) {
        RenderPose rp = ActionGroupGraph.toRenderPose(bp);
        return new Pose(rp.translation(), new willow.train.hexie.base.spatial.model.Quat(
                rp.rotation().x(), rp.rotation().y(), rp.rotation().z(), rp.rotation().w()));
    }

    /** The empty main-hand event precedes the off-hand event and can cancel both hands. */
    public static boolean hasCarriageTool(Player player, InteractionHand hand) {
        if (player == null) return false;
        if (ITrainsItem.boardHand(player, hand) != null) return true;
        ItemStack stack = player.getItemInHand(hand);
        if (hand == InteractionHand.MAIN_HAND && stack.isEmpty()) stack = player.getOffhandItem();
        return stack.getItem() instanceof HarmonyWrenchItem
                || (stack.getItem() instanceof HarmonyMediaItem media && !media.isLoadedOrPrefab(stack));
    }

    static boolean isWrenchDecoration(UUID carriageId, Cell cell, BlockStateData state) {
        return state != null && CopycatPanels.isCladding(state.blockId()) && !hasExternalInteraction(state)
                && !isWrenchTarget(carriageId, cell, state);
    }

    private static boolean isWrenchTarget(UUID carriageId, Cell cell, BlockStateData state) {
        if (state == null) return false;
        if (CarriageDynamicVisualEmitter.isStandaloneBogeyBlock(state)
                || BogeySupportResolver.isCrh2aHeadBogeyFloor(state)
                || CarriageInteractionEngine.isWrenchPart(state)) return true;
        var attachments = attachmentsFor(carriageId).orElse(null);
        if (attachments != null) {
            for (var entry : attachments.attachments()) {
                if (cell.equals(entry.anchorCell()) && entry.data().payload() instanceof BogeyAttachmentPayload) return true;
            }
        }
        return false;
    }

    /** Use the held tool once, without also clicking a world block behind the train. */
    private static void useCarriageTool(Minecraft mc, InteractionHand hand, InputEvent.InteractionKeyMappingTriggered event) {
        if (mc.gameMode == null) return;
        event.setSwingHand(mc.gameMode.useItem(mc.player, hand).shouldSwing());
        event.setCanceled(true);
    }

    /** Unified Z0 client raycast forwarding player right-clicks on running carriages to server. */
    private static void onUseItemInput(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || CURR_POSES.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return;
        if (willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks.captureSession().isCapturing()
                && !willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController
                        .shouldBypassDirectClick(mc, event.getHand(), false)) {
            return;
        }

        InteractionHand hand = event.getHand();
        ItemStack held = mc.player.getItemInHand(hand);
        if (held.getItem() instanceof HarmonyMediaItem) return;

        var picker = ClientRayPicker.current(mc);
        var bestHit = picker.carriageHit();
        if (bestHit == null) return;
        if (picker.consoleHit() != null && picker.consoleHit().isPart()
                && !willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController
                        .shouldBypassDirectClick(mc, hand, mc.player.isShiftKeyDown())) return;

        var hitBody = BODY_CACHE.body(bestHit.carriageId()).orElse(null);
        BlockStateData hitCellData = hitBody != null ? hitBody.cells().get(bestHit.localCell()) : null;
        InteractionHand board = ITrainsItem.boardHand(mc.player, hand);
        if (board != null) {
            // ITrainsItem.use performs the authoritative carriage pick and permission check on the server.
            if (hitCellData != null && CopycatPanels.supports(hitCellData.blockId())) useCarriageTool(mc, board, event);
            return;
        }
        ItemStack offhandItem = mc.player.getOffhandItem();
        boolean sneaking = mc.player.isShiftKeyDown();
        if (hand == InteractionHand.MAIN_HAND && held.isEmpty() && offhandItem.getItem() instanceof HarmonyWrenchItem
                && hitCellData != null && CopycatPanels.isCladding(hitCellData.blockId())) {
            hand = InteractionHand.OFF_HAND;
            held = offhandItem;
        }
        if (held.getItem() instanceof HarmonyWrenchItem
                && isWrenchDecoration(bestHit.carriageId(), bestHit.localCell(), hitCellData)) {
            var target = sneaking ? null : picker.behindCopycat(bestHit.carriageId());
            var targetState = target == null ? null : hitBody.cells().get(target.localCell());
            if (target != null && isWrenchTarget(target.carriageId(), target.localCell(), targetState)) {
                bestHit = target;
                hitCellData = targetState;
            } else if (sneaking || HarmonyWrenchItem.mode(held) != WrenchSessionController.Mode.HEIGHT) {
                useCarriageTool(mc, hand, event);
                return;
            }
            // Height applies to the whole carriage. The visible panel itself is a valid target.
        }
        boolean emptyHandInteractive = isEmptyHandInteractiveTarget(bestHit, hitCellData, sneaking, offhandItem);

        // Do not let an empty MAIN_HAND swallow an OFF_HAND tool/brush/sticker on non-empty-hand-interactive cells.
        if (hand == InteractionHand.MAIN_HAND && held.isEmpty()
                && !offhandItem.isEmpty()
                && !emptyHandInteractive) {
            if (!(offhandItem.getItem() instanceof HarmonyWrenchItem)) return;
            hand = InteractionHand.OFF_HAND;
            held = offhandItem;
        }

        if (editCarriage(mc.player, hand, bestHit, hitCellData)) {
            event.setCanceled(true);
            event.setSwingHand(true);
            return;
        }

        // This event is cancelled below. Give client-side editors the same hit before
        // forwarding the single interaction to the server, without tracing the moving car again.
        var localUse = externalClientInteraction;
        if (localUse != null && hitCellData != null && !hitCellData.blockId().isHexie()) {
            hand = localUse.interact(mc.player, hand, bestHit, hitCellData);
        }
        InteractMsg msg = new InteractMsg(
                bestHit.trainId(), bestHit.carriageId(), bestHit.localCell(),
                bestHit.hitFace(), bestHit.localPoint(),
                NeoForgeRayPickBridge.couplerHand(mc.player, hand, bestHit.subPart()) == InteractionHand.OFF_HAND, sneaking,
                bestHit.subPart());
        HexieCore.network().sendToServer(
                CarriageInteractionProtocol.INTERACT_C2S,
                CarriageInteractionProtocol.INTERACT_CODEC.encode(msg));
        boolean bothHandsEmpty = held.isEmpty() && offhandItem.isEmpty();
        boolean plainNonInteractive = bestHit.subPart() == PickSubPart.DEFAULT && !emptyHandInteractive;
        event.setSwingHand(!(bothHandsEmpty && plainNonInteractive));
        event.setCanceled(true);
    }

    private static boolean editCarriage(Player player, InteractionHand hand,
                                        ConsistPickTarget.HitPayload hit, BlockStateData state) {
        if (player.isSpectator() || !player.mayBuild()) return false;
        ItemStack held = player.getItemInHand(hand);
        boolean sneaking = player.isShiftKeyDown();
        if (held.getItem() instanceof CustomStickerItem sticker) {
            if (sneaking) {
                CustomClientHooks.openStickerMode(sticker.mode());
                return true;
            }
            Face face = hit.hitFace() == null ? Face.NORTH : hit.hitFace();
            return StickerClientController.handleCarriagePlacement(
                    hit.carriageId(), hit.localCell(), face, hit.localPoint(), sticker.mode());
        }
        if (state == null || !isPaintBlock(state.blockId())) return false;

        boolean brush = held.getItem() instanceof FreePaintBrushItem;
        boolean edit = sneaking && (held.getItem() instanceof HarmonyWrenchItem
                || held.getItem() instanceof ColoredBrushItem
                || (hand == InteractionHand.MAIN_HAND && held.isEmpty()));
        if (!brush && !edit) return false;
        openPaintEditor(hit.carriageId(), hit.localCell(), state, brush && sneaking);
        return true;
    }

    private static boolean isPaintBlock(BlockId id) {
        return FREE_PAINT_PANEL_BLOCK_ID.equals(id) || FREE_PAINT_ROOF_BLOCK_ID.equals(id)
                || FREE_PAINT_OMNI_BLOCK_ID.equals(id);
    }

    private static void openPaintEditor(UUID carriageId, Cell cell, BlockStateData state, boolean sample) {
        if (FREE_PAINT_ROOF_BLOCK_ID.equals(state.blockId())) {
            var config = state.payloadAs(FreePaintRoofCellData.class).map(RoofConfig::fromCellData).orElse(RoofConfig.DEFAULT);
            CustomClientHooks.openCarriageFreePaintRoof(carriageId, cell, config, state.booleanProperty("open", false), sample);
        } else if (FREE_PAINT_OMNI_BLOCK_ID.equals(state.blockId())) {
            var config = state.payloadAs(FreePaintOmniCellData.class).map(OmniConfig::fromCellData).orElse(OmniConfig.DEFAULT);
            CustomClientHooks.openCarriageFreePaintOmni(carriageId, cell, config, sample);
        } else {
            var config = state.payloadAs(FreePaintPanelCellData.class).map(PanelConfig::fromCellData).orElse(PanelConfig.DEFAULT);
            CustomClientHooks.openCarriageFreePaintPanel(carriageId, cell, config, sample);
        }
    }

    @FunctionalInterface
    public interface ExternalClientInteraction {
        /** Return the hand used locally so the server receives the same hand. */
        InteractionHand interact(Player player, InteractionHand hand, ConsistPickTarget.HitPayload hit, BlockStateData state);
    }

    private static volatile ExternalClientInteraction externalClientInteraction;

    public static void setExternalClientInteraction(ExternalClientInteraction interaction) {
        externalClientInteraction = interaction;
    }

    private static volatile java.util.function.Predicate<BlockStateData> externalActorDoor;

    /** The same integration that hides the static door leaf must supply its moving actor. */
    public static void setExternalActorDoor(java.util.function.Predicate<BlockStateData> predicate) {
        externalActorDoor = predicate;
    }

    private static volatile java.util.function.Predicate<BlockStateData> externalInteractiveBlockPredicate;

    /** Registers an optional predicate marking non-HeXie carriage blocks interactive on empty-hand right-click. */
    public static void setExternalInteractiveBlockPredicate(java.util.function.Predicate<BlockStateData> predicate) {
        externalInteractiveBlockPredicate = predicate;
    }

    private static boolean hasExternalInteraction(BlockStateData state) {
        if (willow.train.hexie.running.coupler.CouplerCatalog.instance().resolveExternal(state).isPresent()) return true;
        var ext = externalInteractiveBlockPredicate;
        return ext != null && ext.test(state);
    }

    private static boolean isEmptyHandInteractiveTarget(
            ConsistPickTarget.HitPayload hit,
            BlockStateData cellData,
            boolean sneaking,
            ItemStack offhandItem) {
        PickSubPart part = hit.subPart();
        if (part.isCouplerTarget() || part == PickSubPart.COUPLER_COVER
                || part == PickSubPart.ENDFACE_DOOR
                || part == PickSubPart.DOOR_LEAF
                || part == PickSubPart.CONSOLE
                || part == PickSubPart.SEAT) {
            return true;
        }
        if (cellData == null) {
            return false;
        }
        if (!cellData.blockId().isHexie()) {
            return hasExternalInteraction(cellData) || MovingBlockInteractions.supports(cellData);
        }
        String path = cellData.blockId().path();
        if (path.contains("door")
                || path.contains("coupler")
                || path.contains("seat")
                || path.contains("console")
                || path.contains("ladder")
                || path.contains("endface")
                || path.contains("end_face")
                || "crh1a_head".equals(path)
                || "ss7d_head".equals(path)
                || "crh2a_head".equals(path)
                || "pantograph".equals(path)
                || "model_workbench".equals(path)
                || "model_workbench_collider".equals(path)
                || "free_place".equals(path)
                || "free_place_soft_seat".equals(path)
                || "original_color_window_25z_level".equals(path)) {
            return true;
        }
        if (sneaking && isPaintBlock(cellData.blockId())) {
            return !(offhandItem != null && offhandItem.getItem() instanceof FreePaintBrushItem);
        }
        return cellData.properties().containsKey("open")
                && !FREE_PAINT_ROOF_BLOCK_ID.equals(cellData.blockId())
                && !"carriage25g_carport_mid".equals(path)
                && !"carriage25g_carport_side".equals(path);
    }

    private static void sendInterest(UUID carriageId, boolean tracking) {
        HexieCore.network().sendToServer(ConsistSyncProtocol.INTEREST,
                ConsistSyncProtocol.INTEREST_CODEC.encode(new SyncMessage.Interest(carriageId, 0L, tracking)));
    }

    private static void sendGetBody(SyncMessage.GetBody req) {
        PREFETCH_IN_FLIGHT.put(req.carriageId(), audioTickCounter);
        HexieCore.network().sendToServer(ConsistSyncProtocol.GET_BODY,
                ConsistSyncProtocol.GET_BODY_CODEC.encode(req));
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.isPaused()) return;
        audioTickCounter++;
        ClientLevel level = mc != null ? mc.level : null;
        if (level != null) {
            pumpPrefetchQueue();
            prepareNextBody();
        }
        if (CURR_POSES.isEmpty() && !hadActiveConsist) return;

        if (level == null) return;
        Vec cam = ClientVisualQueries.cameraPosition(Minecraft.getInstance());
        for (ClientCarriagePose curr : CURR_POSES.values()) {
            if (hasScalarMotionStream && curr == PREV_POSES.get(curr.carriageId())) continue;
            double speedAbs = Math.abs(curr.speedMps());
            if (speedAbs <= 0.08) continue;
            var cPos = curr.bodyPose().position();
            double cdx = cPos.x() - cam.x();
            double cdy = cPos.y() - cam.y();
            double cdz = cPos.z() - cam.z();
            double carDistSq = cdx * cdx + cdy * cdy + cdz * cdz;
            if (carDistSq > 112.0 * 112.0) continue;
            boolean withinSparks = carDistSq <= 48.0 * 48.0;
            boolean withinChuff = carDistSq <= 96.0 * 96.0;
            for (ClientCarriagePose.BogeySample b : curr.bogeys().values()) {
                double deltaDeg = b.wheelRpm() * 6.0 * TICK_DT;
                // QJ 2-10-2 steam exhaust chuff trigger: 4 chuffs per driver revolution (every 90 degrees)
                if (withinChuff && b.modelId() != null && b.modelId().contains("qj") && speedAbs > 0.08) {
                    double prevUnwrapped = QJ_UNWRAPPED_DEG.getOrDefault(b.bogeyId(), 0.0);
                    double nextUnwrapped = prevUnwrapped + Math.abs(deltaDeg);
                    QJ_UNWRAPPED_DEG.put(b.bogeyId(), nextUnwrapped);
                    int chuffs = QjRunningGearKinematics.countChuffCrossings(prevUnwrapped, nextUnwrapped);
                    if (chuffs > 0) {
                        float speedRatio = (float) Math.min(1.0, speedAbs / 20.0);
                        float volume = 0.55f + 0.45f * speedRatio;
                        float pitch = 0.85f + 0.45f * speedRatio;
                        double cy = b.position().y() + BogeyTuning.RAIL_SURFACE_HEIGHT + 0.5;
                        for (int ci = 0; ci < Math.min(chuffs, 3); ci++) {
                            level.playLocalSound(
                                    b.position().x(), cy, b.position().z(),
                                    HexieSounds.CHUFF.get(), SoundSource.NEUTRAL, volume, pitch + ci * 0.04f, false);
                        }
                        level.addParticle(ParticleTypes.POOF,
                                b.position().x(), b.position().y() + 3.4, b.position().z(),
                                (level.random.nextDouble() - 0.5) * 0.08,
                                0.14 + speedRatio * 0.12,
                                (level.random.nextDouble() - 0.5) * 0.08);
                    }
                }
                if (withinSparks && speedAbs > 12.0 && (audioTickCounter & 7L) == 0L && level.random.nextFloat() < 0.25f) {
                    level.addParticle(ParticleTypes.CRIT,
                            b.position().x(), b.position().y() + 0.15, b.position().z(),
                            (level.random.nextDouble() - 0.5) * 0.15,
                            0.08,
                            (level.random.nextDouble() - 0.5) * 0.15);
                }
            }
        }
    }

    private static void onRenderFrame(long renderFrameId, float partialTick) {
        if (CURR_POSES.isEmpty() && !hadActiveConsist) return;
        emitConsistFrame(partialTick);
    }

    private static void emitConsistFrame(float partialTick) {
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        var rc = HexieNeoForgeClientInit.renderConsumer();
        boolean emitLights = rc == null || rc.needsPointLights();
        long curVer = consistSnapshotVersion;
        long curAssetGen = CustomClientAssetCache.generation();

        boolean assetChanged = curAssetGen != lastEmittedAssetGen;
        boolean needTrainEmit = curVer != lastEmittedSnapshotVersion || assetChanged;
        boolean lightsToggleChanged = emitLights != lastEmittedLights;

        Vec cam = null;
        long curCamChunk = lastEmittedCamChunk;
        boolean camChunkChanged = false;
        if (emitLights || needTrainEmit) {
            cam = ClientVisualQueries.cameraPosition(Minecraft.getInstance());
            if (emitLights) {
                curCamChunk = ((((long) ((int) Math.floor(cam.x()) >> 4)) & 0x3FFFFFL) << 42)
                        | ((((long) ((int) Math.floor(cam.z()) >> 4)) & 0x3FFFFFL) << 20)
                        | (((long) ((int) Math.floor(cam.y()) >> 4)) & 0xFFFFFL);
                camChunkChanged = (curCamChunk != lastEmittedCamChunk);
            }
        }

        ConsistVisualOrchestrator orch = orchestrator();
        boolean anyLightInputsChanged = false;
        if (needTrainEmit) {
            synchronized (ORCHESTRATOR_LOCK) {
                if (assetChanged) {
                    var changes = CustomClientAssetCache.changesSince(lastEmittedAssetGen);
                    orch.assetsPublished(changes.generation(), changes.full(), changes.hashes());
                    curAssetGen = changes.generation();
                }
                frameCounter++;
                anyLightInputsChanged = orch.emitDirtyTrainSnapshots(
                        frameCounter, cam, HexieCore.renderer()::submit);
                hadActiveConsist = orch.hasAnyActiveTrains() || !CURR_POSES.isEmpty();
            }
            lastEmittedSnapshotVersion = curVer;
            lastEmittedAssetGen = curAssetGen;
        }

        // Light-only update ("consist_lights"): NEVER rebuilds ANY train geometry when camera crosses chunk borders!
        boolean needLightsEmit = lightsToggleChanged
                || anyLightInputsChanged
                || (emitLights && camChunkChanged && orch.hasAnyCachedLights());
        if (needLightsEmit) {
            synchronized (ORCHESTRATOR_LOCK) {
                frameCounter++;
                orch.emitConsistLightsSnapshot(frameCounter, cam, emitLights)
                        .ifPresent(HexieCore.renderer()::submit);
            }
            lastEmittedLights = emitLights;
            lastEmittedCamChunk = curCamChunk;
        } else if (camChunkChanged) {
            lastEmittedCamChunk = curCamChunk;
        }

        // Sample running gear and continuous hunting waves at the same partial tick as the body.
        if (orch.hasFastSpinBogeys()) {
            synchronized (ORCHESTRATOR_LOCK) {
                if (!needTrainEmit) frameCounter++;
                orch.emitFastWheelOverrides(frameCounter, pt);
            }
        }
    }
}
