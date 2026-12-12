package willow.train.hexie.mc.neoforge1211.consist;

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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.HandleLookup;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.MountedDisplayLayout;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.animation.graph.ActionGroupGraph;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.CarriagePickVolumes;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.collision.CarriageCollisionBaker;
import willow.train.hexie.consist.hunting.ClientHuntingController;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.VehicleConfig;
import willow.train.hexie.mc.neoforge1211.builder.HarmonyMediaItem;
import willow.train.hexie.mc.neoforge1211.custom.CustomClientHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintBrushItem;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsItem;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeBlockLightInspector;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelGlassOverlay;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.running.sync.ClientTrackMotionSolver;
import willow.train.hexie.running.sync.TrainMotionProtocol;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;

/**
 * Thin MC 1.21.1 client consist driver delegating all body/bogey/dynamic/lighting visual emission to
 * {@code :core} {@link ConsistVisualOrchestrator}, collision baking to {@link CarriageCollisionBaker},
 * and dual-tier append-only sync caching to {@link SyncClientCache}.
 *
 * <p>ZERO {@code dev.hexie.renderer.*}, ZERO {@code BakedCarriageCache}, ZERO {@code TagParser},
 * ZERO {@code ChunkEvent.Unload} cache eviction (Override #3).
 */
public final class NeoForgeConsistClientBridge {
    private static final double TICK_DT = 0.05;
    private static final double CLIENT_INTERACT_REACH_M = 6.0;
    private static final double SNAP_JUMP_DISTANCE_SQ = 16.0 * 16.0;
    private static final int MAX_PREFETCH_IN_FLIGHT = 4;
    private static final int PREFETCH_RETRY_TICKS = 40;

    private record PrioritizedWorkerTask(int priority, long seq, Runnable task)
            implements Runnable, Comparable<PrioritizedWorkerTask> {
        @Override
        public void run() {
            task.run();
        }

        @Override
        public int compareTo(PrioritizedWorkerTask other) {
            int cmp = Integer.compare(this.priority, other.priority);
            return cmp != 0 ? cmp : Long.compare(this.seq, other.seq);
        }
    }

    private static final AtomicLong WORKER_TASK_SEQ = new AtomicLong(0L);
    private static final ExecutorService PREFETCH_BAKE_EXECUTOR = new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new PriorityBlockingQueue<>(),
            r -> {
                Thread t = new Thread(r, "HeXie-CarriagePrefetchBake");
                t.setDaemon(true);
                return t;
            });

    // ---- Tier 1: Strictly append-only persistent caches (NEVER overwritten or evicted on untrack/chunk unload/logout) ----
    private static final SyncClientCache<CarriageCollisionVolume> BODY_CACHE = new SyncClientCache<>();
    private static final Map<UUID, CarriageAttachmentsMsg> PERSISTENT_ATTACHMENTS = new ConcurrentHashMap<>();

    // ---- Tier 2: Temporary session state & motion interpolation (cleared ONLY on ClientPlayerNetworkEvent.LoggingOut) ----
    private static final AtomicLong SESSION_GENERATION = new AtomicLong(0L);
    private static final ClientTrackMotionSolver MOTION_SOLVER = new ClientTrackMotionSolver();
    private static final Object MOTION_SOLVER_LOCK = new Object();
    private static final AtomicReference<ConsistSyncProtocol.L1MapSnapshotMsg> LATEST_L1_MAP = new AtomicReference<>(null);
    private static volatile boolean hasScalarMotionStream = false;

    private static final Map<UUID, CarriageAttachmentsMsg> SESSION_ATTACHMENTS = new ConcurrentHashMap<>();
    private static final Map<UUID, TrainComposition> COMPOSITIONS_BY_TRAIN = new ConcurrentHashMap<>();
    private static final Set<UUID> REQUESTED_INTEREST = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> TRACKED_INTEREST_SEQ = new ConcurrentHashMap<>();
    private static final Set<UUID> PRIORITY_CARRIAGES = ConcurrentHashMap.newKeySet();
    private static final Deque<UUID> BACKGROUND_PREFETCH_QUEUE = new ConcurrentLinkedDeque<>();
    private static final Set<UUID> QUEUED_PREFETCH = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> PREFETCH_IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Set<UUID> SEED_IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> DISK_SEED_CHECKED = ConcurrentHashMap.newKeySet();
    private static final Set<String> BAKE_IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> PRIORITY_SEED_IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, ClientCarriagePose> PREV_POSES = new ConcurrentHashMap<>();
    private static final Map<UUID, ClientCarriagePose> CURR_POSES = new ConcurrentHashMap<>();
    private static final Map<UUID, SupportFrame> PREV_PLAYED_FRAMES = new ConcurrentHashMap<>();
    private static final Map<UUID, SupportFrame> CURR_PLAYED_FRAMES = new ConcurrentHashMap<>();
    private static final Map<UUID, ConsistVisualOrchestrator.Motion> PREV_MOTIONS = new ConcurrentHashMap<>();
    private record FallbackSampleRecord(long serverTick, Point3 pos) {}
    private static final Map<UUID, FallbackSampleRecord> LAST_FALLBACK_SAMPLES = new ConcurrentHashMap<>();
    private static final AtomicReference<Map<UUID, ClientCarriagePose>> PENDING_NET_POSES = new AtomicReference<>(null);
    private record CachedPickVolumes(long contentRevision, List<CarriagePickVolume> volumes) {}

    private static final Map<UUID, Double> WHEEL_ANGLES_DEG = new ConcurrentHashMap<>();
    private static final Map<UUID, Double> QJ_UNWRAPPED_DEG = new ConcurrentHashMap<>();
    private static final Map<UUID, CachedPickVolumes> PICK_VOLUME_CACHE = new ConcurrentHashMap<>();
    private static final Map<Long, UUID> BODY_GROUP_TO_CARRIAGE = new ConcurrentHashMap<>();

    private static UUID findCarriageIdForBodyGroup(long bodyGroupId) {
        UUID cached = BODY_GROUP_TO_CARRIAGE.get(bodyGroupId);
        if (cached != null) return cached;
        for (var comp : COMPOSITIONS_BY_TRAIN.values()) {
            for (UUID carId : comp.orderedCarriages()) {
                long gid = willow.train.hexie.animation.graph.ActionGroupId.forMovingPart(carId, "body");
                BODY_GROUP_TO_CARRIAGE.put(gid, carId);
                if (gid == bodyGroupId) return carId;
            }
        }
        return null;
    }

    private static final HandleLookup HANDLE_LOOKUP = new HandleLookup() {
        @Override
        public HandleState forConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData state) {
            return NeoForgeCabClientController.syncedHandleStateForCab(carriageId, cell)
                    .orElseGet(() -> CarriageDynamicVisualEmitter.handleStateFromCellData(state));
        }

        @Override
        public HandleState forTrain(UUID trainId) {
            HandleState synced = NeoForgeCabClientController.handleStateForTrain(trainId);
            return synced != null ? synced : HandleState.NEUTRAL;
        }
    };

    private static final AssetAvailability ASSET_AVAILABILITY = new AssetAvailability() {
        @Override
        public boolean hasTexture(String hash) {
            return CustomClientAssetCache.rgbaForHash(hash) != null;
        }

        @Override
        public WorkbenchMeshData meshForHash(String hash) {
            return CustomClientAssetCache.meshForHash(hash);
        }

        @Override
        public long assetGeneration() {
            return CustomClientAssetCache.generation();
        }

        @Override
        public DynamicTextureSpec textureSpec(String textureId, String hash) {
            CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
            if (rgba == null) return null;
            if (textureId != null && textureId.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX)) {
                return CustomClientAssetCache.toWorkbenchSmoothTextureSpec(textureId, hash, rgba, true);
            }
            if (textureId != null && textureId.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX)) {
                return CustomClientAssetCache.toWorkbenchSmoothTextureSpec(textureId, hash, rgba, false);
            }
            return CustomClientAssetCache.toTextureSpec(textureId, rgba);
        }

        @Override
        public Map<String, DynamicTextureSpec> builtinDefaultTextures() {
            return CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs();
        }

        @Override
        public boolean hasCompiledGeometry(String geometryId, long revision) {
            willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer rc =
                    willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit.renderConsumer();
            return rc != null && rc.compiler().tryRestoreProceduralFromCache(geometryId, revision);
        }
    };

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

    private NeoForgeConsistClientBridge() {}

    public static void install() {
        orchestrator = createOrchestrator();

        // Legacy pose stream fallback (no synchronous disk I/O or unbounded sendInterest storms)
        HexieCore.network().register(PacketDirection.S2C, TrainSimulationWorld.POSE_SYNC_S2C, (ctx, payload) -> {
            List<ClientCarriagePose> decoded = TrainSimulationWorld.decodePoseSyncPayload(payload);
            Map<UUID, ClientCarriagePose> next = new LinkedHashMap<>(decoded.size());
            for (ClientCarriagePose p : decoded) {
                UUID carId = p.carriageId();
                next.put(carId, p);
                PRIORITY_CARRIAGES.add(carId);
                if (!BODY_CACHE.hasPersistentBody(carId)) {
                    scheduleAsyncSeedAndBake(carId, true);
                } else if (BODY_CACHE.needsBodyDownload(carId)) {
                    enqueuePrefetch(carId, true);
                }
            }
            PENDING_NET_POSES.set(next);
        });

        // Channel 1 L0 track region sync feeding ClientTrackMotionSolver with automatic GET_REGION gap recovery
        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.REGION, (ctx, payload) -> {
            ConsistSyncProtocol.RegionMsg msg = ConsistSyncProtocol.REGION_CODEC.decode(payload);
            Optional<RegionKey> missing;
            synchronized (MOTION_SOLVER_LOCK) {
                missing = MOTION_SOLVER.onRegionMsg(msg);
            }
            missing.ifPresent(key -> HexieCore.network().sendToServer(
                    ConsistSyncProtocol.GET_REGION,
                    ConsistSyncProtocol.GET_REGION_CODEC.encode(key)));
        });

        // Channel 2 static train metadata for scalar on-track pose reconstruction
        HexieCore.network().register(PacketDirection.S2C, TrainMotionProtocol.TRAIN_META_S2C, (ctx, payload) -> {
            TrainMotionProtocol.TrainMetaMsg msg = TrainMotionProtocol.TRAIN_META_CODEC.decode(payload);
            boolean activeTrain;
            synchronized (MOTION_SOLVER_LOCK) {
                MOTION_SOLVER.onTrainMeta(msg);
                activeTrain = MOTION_SOLVER.activeTrainIds().contains(msg.trainId());
            }
            if (activeTrain) {
                for (TrainMotionProtocol.CarriageMeta cm : msg.carriages()) {
                    UUID carId = cm.carriageId();
                    PRIORITY_CARRIAGES.add(carId);
                    if (!BODY_CACHE.hasPersistentBody(carId)) {
                        scheduleAsyncSeedAndBake(carId, true);
                    }
                }
            }
        });

        // Channel 2 compact 5 Hz scalar motion heartbeats + AOI removals
        HexieCore.network().register(PacketDirection.S2C, TrainMotionProtocol.TRAIN_MOTION_S2C, (ctx, payload) -> {
            TrainMotionProtocol.TrainMotionBatchMsg batch = TrainMotionProtocol.TRAIN_MOTION_CODEC.decode(payload);
            List<UUID> priorityCars = new ArrayList<>();
            synchronized (MOTION_SOLVER_LOCK) {
                MOTION_SOLVER.onTrainMotionBatch(batch);
                for (TrainMotionProtocol.TrainMotionEntry entry : batch.updatedTrains()) {
                    MOTION_SOLVER.trainMeta(entry.trainId()).ifPresent(meta -> {
                        for (TrainMotionProtocol.CarriageMeta cm : meta.carriages()) {
                            priorityCars.add(cm.carriageId());
                        }
                    });
                    for (TrainMotionProtocol.FallbackCarriagePose fb : entry.fallbackPoses()) {
                        priorityCars.add(fb.carriageId());
                    }
                    TrainComposition comp = COMPOSITIONS_BY_TRAIN.get(entry.trainId());
                    if (comp != null) {
                        priorityCars.addAll(comp.orderedCarriages());
                    }
                }
            }
            if (!batch.removedTrainIds().isEmpty()) {
                synchronized (ORCHESTRATOR_LOCK) {
                    ConsistVisualOrchestrator orch = orchestrator();
                    for (UUID removedTrain : batch.removedTrainIds()) {
                        TrainComposition comp = COMPOSITIONS_BY_TRAIN.get(removedTrain);
                        if (comp != null) {
                            for (UUID carId : comp.orderedCarriages()) {
                                CURR_POSES.remove(carId);
                                PREV_POSES.remove(carId);
                                PREV_MOTIONS.remove(carId);
                                LAST_FALLBACK_SAMPLES.remove(carId);
                                PREV_PLAYED_FRAMES.remove(carId);
                                CURR_PLAYED_FRAMES.remove(carId);
                                PRIORITY_CARRIAGES.remove(carId);
                                PICK_VOLUME_CACHE.remove(carId);
                            }
                        }
                        orch.hideConsist(removedTrain);
                    }
                    markConsistSnapshotDirty();
                }
            }
            hasScalarMotionStream = true;
            for (UUID carId : priorityCars) {
                PRIORITY_CARRIAGES.add(carId);
                if (!BODY_CACHE.hasPersistentBody(carId)) {
                    scheduleAsyncSeedAndBake(carId, true);
                }
            }
        });

        // Channel 3 macro L1 network map snapshot for dispatcher/map screens
        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.L1_MAP_SNAPSHOT_S2C, (ctx, payload) -> {
            ConsistSyncProtocol.L1MapSnapshotMsg msg = ConsistSyncProtocol.L1_MAP_SNAPSHOT_CODEC.decode(payload);
            LATEST_L1_MAP.set(msg);
        });

        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.COMPOSITION, (ctx, payload) -> {
            SyncMessage.Composition msg = ConsistSyncProtocol.COMPOSITION_CODEC.decode(payload);
            synchronized (ORCHESTRATOR_LOCK) {
                ConsistVisualOrchestrator orch = orchestrator();
                for (UUID removedTrain : msg.removed()) {
                    TrainComposition removedComp = COMPOSITIONS_BY_TRAIN.remove(removedTrain);
                    if (removedComp != null) {
                        for (UUID removedCar : removedComp.orderedCarriages()) {
                            PICK_VOLUME_CACHE.remove(removedCar);
                            PRIORITY_CARRIAGES.remove(removedCar);
                            PREFETCH_IN_FLIGHT.remove(removedCar);
                            PREV_MOTIONS.remove(removedCar);
                            PREV_PLAYED_FRAMES.remove(removedCar);
                            CURR_PLAYED_FRAMES.remove(removedCar);
                        }
                    }
                    orch.removeConsist(removedTrain);
                    markConsistSnapshotDirty();
                }
                for (TrainComposition tc : msg.changed()) {
                    COMPOSITIONS_BY_TRAIN.put(tc.trainId(), tc);
                    orch.setComposition(tc);
                    markConsistSnapshotDirty();
                }
            }
            for (SyncMessage.GetBody req : BODY_CACHE.receive(msg)) {
                PREFETCH_IN_FLIGHT.put(req.carriageId(), audioTickCounter);
                sendGetBody(req);
            }
            // Offload disk checks & collision baking for all carriages; missing/stale ones enqueue into paced prefetch
            for (TrainComposition tc : msg.changed()) {
                for (UUID carId : tc.orderedCarriages()) {
                    scheduleAsyncSeedAndBake(carId);
                }
            }
        });

        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.INTEREST, (ctx, payload) -> {
            SyncMessage.Interest ack = ConsistSyncProtocol.INTEREST_CODEC.decode(payload);
            UUID carId = ack.carriageId();
            if (!ack.tracking()) {
                BODY_CACHE.receive(ack);
                TRACKED_INTEREST_SEQ.remove(carId);
                REQUESTED_INTEREST.remove(carId);
                PREFETCH_IN_FLIGHT.remove(carId);
                return;
            }
            TRACKED_INTEREST_SEQ.put(carId, ack.interestSeq());
            REQUESTED_INTEREST.add(carId);
            if (BODY_CACHE.hasPersistentBody(carId)) {
                Optional<SyncMessage.GetBody> req = BODY_CACHE.receive(ack);
                if (req.isPresent()) {
                    PREFETCH_IN_FLIGHT.put(carId, audioTickCounter);
                    sendGetBody(req.get());
                } else {
                    PREFETCH_IN_FLIGHT.remove(carId);
                    scheduleAsyncBake(carId, ack.interestSeq(), BODY_CACHE.currentContentRevision(carId),
                            isPriorityCarriage(carId));
                }
            } else {
                long gen = SESSION_GENERATION.get();
                PREFETCH_IN_FLIGHT.putIfAbsent(carId, audioTickCounter);
                submitWorkerTask(true, () -> {
                    seedFromDiskIfAbsent(carId);
                    if (gen != SESSION_GENERATION.get()) return;
                    propagateAttachmentsToOrchestrator(carId, gen);
                    Optional<SyncMessage.GetBody> req = BODY_CACHE.receive(ack);
                    if (req.isPresent()) {
                        SyncMessage.GetBody getBody = req.get();
                        dispatchToClientThread(gen, () -> {
                            PREFETCH_IN_FLIGHT.put(carId, audioTickCounter);
                            sendGetBody(getBody);
                        });
                    } else {
                        PREFETCH_IN_FLIGHT.remove(carId);
                        bakeBodyOffThread(carId, ack.interestSeq());
                    }
                });
            }
        });

        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.BODY, (ctx, payload) -> {
            SyncMessage.Body body = ConsistSyncProtocol.BODY_CODEC.decode(payload);
            UUID carId = body.carriageId();
            PREFETCH_IN_FLIGHT.remove(carId);
            boolean isNewVehicle = !BODY_CACHE.hasPersistentBody(carId);
            if (BODY_CACHE.receive(body)) {
                synchronized (ORCHESTRATOR_LOCK) {
                    orchestrator().markCarriageDirty(carId);
                }
                markConsistSnapshotDirty();
                PICK_VOLUME_CACHE.remove(carId);
                scheduleAsyncBake(carId, body.interestSeq(), body.contentRevision(), isPriorityCarriage(carId));
                if (isNewVehicle) {
                    BODY_CACHE.persistentBody(carId).ifPresent(cached ->
                            PersistentCarriageBlockStore.appendNewCarriage(
                                    carId,
                                    cached.contentRevision(),
                                    cached.cells(),
                                    Optional.ofNullable(PERSISTENT_ATTACHMENTS.get(carId))));
                }
            }
        });

        HexieCore.network().register(PacketDirection.S2C, ConsistSyncProtocol.CELL_PATCH, (ctx, payload) -> {
            SyncMessage.CellPatch patch = ConsistSyncProtocol.CELL_PATCH_CODEC.decode(payload);
            Optional<CarriageBody<CarriageCollisionVolume>> beforeBody = BODY_CACHE.body(patch.carriageId());
            boolean consolePayloadOnly = isConsolePayloadOnlyPatch(beforeBody.orElse(null), patch);
            Optional<SyncMessage.GetBody> resync = BODY_CACHE.receive(patch);
            synchronized (ORCHESTRATOR_LOCK) {
                orchestrator().markCarriageDirty(patch.carriageId());
            }
            markConsistSnapshotDirty();
            if (resync.isPresent()) {
                PREFETCH_IN_FLIGHT.put(patch.carriageId(), audioTickCounter);
                sendGetBody(resync.get());
            } else if (!consolePayloadOnly || beforeBody.isEmpty() || beforeBody.get().baked().isEmpty()) {
                if (!consolePayloadOnly) {
                    PICK_VOLUME_CACHE.remove(patch.carriageId());
                }
                scheduleAsyncBake(patch.carriageId(), patch.interestSeq(), patch.newRevision(),
                        isPriorityCarriage(patch.carriageId()));
            }
        });

        HexieCore.network().register(PacketDirection.S2C, CarriageInteractionProtocol.ATTACHMENTS_S2C, (ctx, payload) -> {
            CarriageAttachmentsMsg msg = CarriageInteractionProtocol.ATTACHMENTS_CODEC.decode(payload);
            UUID carId = msg.carriageId();
            if (PERSISTENT_ATTACHMENTS.putIfAbsent(carId, msg) == null) {
                PersistentCarriageBlockStore.sealInitialAttachmentsIfMissing(carId, msg);
            }
            SESSION_ATTACHMENTS.put(carId, msg);
            synchronized (ORCHESTRATOR_LOCK) {
                orchestrator().setAttachments(carId, msg.attachments());
                markConsistSnapshotDirty();
            }
            // Attachments (stickers/signage/bogey metadata) contribute zero solid collision boxes,
            // so never trigger redundant CarriageCollisionBaker.bake() work on ATTACHMENTS_S2C.
        });

        NeoForge.EVENT_BUS.addListener(NeoForgeConsistClientBridge::onClientTick);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, NeoForgeConsistClientBridge::onUseItemInput);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clearTemporaryCaches());
        var rc = HexieNeoForgeClientInit.renderConsumer();
        if (rc != null) {
            rc.registerFrameCollector(NeoForgeConsistClientBridge::onRenderFrame);
            rc.setCarriageUuidResolver(NeoForgeConsistClientBridge::findCarriageIdForBodyGroup);
            rc.setCarriageBodyPartsProvider((bodyGroupId, structureRev, anchorWorldPos) -> {
                UUID carId = findCarriageIdForBodyGroup(bodyGroupId);
                if (carId == null) return null;
                var bodyOpt = BODY_CACHE.body(carId);
                if (bodyOpt.isEmpty()) return null;
                Minecraft mc = Minecraft.getInstance();
                ClientLevel level = mc != null ? mc.level : null;
                return rc.compiler().compileCarriageBodyParts(
                        bodyGroupId, structureRev, level, anchorWorldPos, bodyOpt.get().cells());
            });
            orchestrator().setSkipBodyPartList(true);
        }
        PassengerPanelGlassOverlay.setMovingSupplier(NeoForgeConsistClientBridge::collectMovingDisplayGlass);
    }

    private record CachedDisplayGlass(long contentRevision, List<PassengerPanelGlassOverlay.MovingCell> cells) {}

    private static final Map<UUID, CachedDisplayGlass> DISPLAY_GLASS_CACHE = new ConcurrentHashMap<>();

    private static List<PassengerPanelGlassOverlay.MovingCarriage> collectMovingDisplayGlass(float partialTick) {
        if (CURR_POSES.isEmpty()) return List.of();
        BlockLightInspector inspector = HexieNeoForgeClientInit.blockLightInspector();
        if (!(inspector instanceof NeoForgeBlockLightInspector neoInspector)) return List.of();
        List<PassengerPanelGlassOverlay.MovingCarriage> result = null;
        for (UUID carId : CURR_POSES.keySet()) {
            var bodyOpt = BODY_CACHE.body(carId);
            if (bodyOpt.isEmpty()) continue;
            var body = bodyOpt.get();
            long rev = body.contentRevision();
            CachedDisplayGlass cached = DISPLAY_GLASS_CACHE.get(carId);
            if (cached == null || cached.contentRevision() != rev) {
                List<PassengerPanelGlassOverlay.MovingCell> cells = new ArrayList<>();
                for (var entry : body.cells().entrySet()) {
                    BlockStateData b = entry.getValue();
                    String displays = b.properties().get("displays");
                    if (displays == null || displays.isEmpty() || "none".equals(displays)) continue;
                    String part = b.properties().get("part");
                    if (part != null && !"0".equals(part)) continue;
                    BlockState mcState = neoInspector.resolveBlockState(b);
                    if (mcState == null || mcState.isAir()) continue;
                    if (!PassengerDisplayPanel.supports(mcState.getBlock())
                            || !PassengerDisplayPanel.isRoot(mcState)
                            || PanelDisplayMount.get(mcState) == PanelDisplayMount.NONE) continue;
                    if (PassengerPanelModels.glass(mcState).isEmpty()) continue;
                    cells.add(new PassengerPanelGlassOverlay.MovingCell(entry.getKey(), mcState));
                }
                cached = new CachedDisplayGlass(rev, cells.isEmpty() ? List.of() : List.copyOf(cells));
                DISPLAY_GLASS_CACHE.put(carId, cached);
            }
            if (cached.cells().isEmpty()) continue;
            if (result == null) result = new ArrayList<>();
            long bodyGid = willow.train.hexie.animation.graph.ActionGroupId.forMovingPart(carId, "body");
            result.add(new PassengerPanelGlassOverlay.MovingCarriage(carId, bodyGid, cached.cells()));
        }
        return result == null ? List.of() : result;
    }

    private static ConsistVisualOrchestrator createOrchestrator() {
        return new ConsistVisualOrchestrator(
                BODY_CACHE,
                HexieNeoForgeClientInit.blockLightInspector(),
                NeoForgeConsistClientBridge::isRainingAt,
                HANDLE_LOOKUP,
                ASSET_AVAILABILITY,
                NeoForgeConsistClientBridge::resolveMountedDisplayLayout,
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
        SESSION_GENERATION.incrementAndGet();
        BODY_CACHE.resetSession();
        synchronized (MOTION_SOLVER_LOCK) {
            MOTION_SOLVER.clearSession();
        }
        LATEST_L1_MAP.set(null);
        hasScalarMotionStream = false;
        SESSION_ATTACHMENTS.clear();
        COMPOSITIONS_BY_TRAIN.clear();
        REQUESTED_INTEREST.clear();
        TRACKED_INTEREST_SEQ.clear();
        PRIORITY_CARRIAGES.clear();
        BACKGROUND_PREFETCH_QUEUE.clear();
        QUEUED_PREFETCH.clear();
        PREFETCH_IN_FLIGHT.clear();
        SEED_IN_FLIGHT.clear();
        DISK_SEED_CHECKED.clear();
        BAKE_IN_FLIGHT.clear();
        PRIORITY_SEED_IN_FLIGHT.clear();
        PREV_POSES.clear();
        CURR_POSES.clear();
        PREV_PLAYED_FRAMES.clear();
        CURR_PLAYED_FRAMES.clear();
        PREV_MOTIONS.clear();
        LAST_FALLBACK_SAMPLES.clear();
        PENDING_NET_POSES.set(null);
        WHEEL_ANGLES_DEG.clear();
        QJ_UNWRAPPED_DEG.clear();
        PICK_VOLUME_CACHE.clear();
        BODY_GROUP_TO_CARRIAGE.clear();
        DISPLAY_GLASS_CACHE.clear();
        synchronized (ORCHESTRATOR_LOCK) {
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
        String dim = dimensionId != null ? dimensionId : "";
        HexieCore.network().sendToServer(
                ConsistSyncProtocol.L1_MAP_SUBSCRIBE_C2S,
                ConsistSyncProtocol.L1_MAP_SUBSCRIBE_CODEC.encode(
                        new ConsistSyncProtocol.L1MapSubscribeMsg(subscribe, dim)));
    }

    public static Optional<ConsistSyncProtocol.L1MapSnapshotMsg> latestL1MapSnapshot() {
        return Optional.ofNullable(LATEST_L1_MAP.get());
    }

    public static ClientTrackMotionSolver motionSolver() {
        return MOTION_SOLVER;
    }

    private static void submitWorkerTask(boolean highPriority, Runnable task) {
        PREFETCH_BAKE_EXECUTOR.execute(new PrioritizedWorkerTask(
                highPriority ? 0 : 1,
                WORKER_TASK_SEQ.incrementAndGet(),
                () -> {
                    try {
                        task.run();
                    } catch (RuntimeException ignored) {
                        // Guard dedicated single-thread prefetch/bake worker against uncaught task failures
                    }
                }));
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

    private static void seedFromDiskIfAbsent(UUID carriageId) {
        if (carriageId == null || BODY_CACHE.hasPersistentBody(carriageId)) return;
        PersistentCarriageBlockStore.load(carriageId).ifPresent(rec -> {
            if (!rec.cells().isEmpty() || rec.contentRevision() > 0L) {
                BODY_CACHE.seedPersistentBody(carriageId,
                        new CarriageBody<>(rec.contentRevision(), rec.cells(), Optional.empty()));
                synchronized (ORCHESTRATOR_LOCK) {
                    orchestrator().markCarriageDirty(carriageId);
                }
                markConsistSnapshotDirty();
            }
            rec.attachments().ifPresent(att -> PERSISTENT_ATTACHMENTS.putIfAbsent(carriageId, att));
        });
    }

    private static void propagateAttachmentsToOrchestrator(UUID carriageId, long expectedGen) {
        attachmentsFor(carriageId).ifPresent(att -> {
            synchronized (ORCHESTRATOR_LOCK) {
                if (expectedGen == SESSION_GENERATION.get()) {
                    orchestrator().setAttachments(carriageId, att.attachments());
                    markConsistSnapshotDirty();
                }
            }
        });
    }

    private static void bakeBodyOffThread(UUID carriageId, long seq) {
        BODY_CACHE.body(carriageId).ifPresent(body -> {
            if (body.baked().isPresent()) return;
            CarriageCollisionVolume baked = CarriageCollisionBaker.bake(body, attachmentsFor(carriageId));
            if (seq >= 0L) {
                BODY_CACHE.installBaked(carriageId, seq, body.contentRevision(), baked);
            } else {
                BODY_CACHE.installBaked(carriageId, body.contentRevision(), baked);
            }
        });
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
        if (highPriority) {
            SEED_IN_FLIGHT.add(carriageId);
            if (!PRIORITY_SEED_IN_FLIGHT.add(carriageId)) return;
        } else {
            if (!SEED_IN_FLIGHT.add(carriageId)) return;
        }
        long gen = SESSION_GENERATION.get();
        submitWorkerTask(highPriority, () -> {
            try {
                seedFromDiskIfAbsent(carriageId);
                DISK_SEED_CHECKED.add(carriageId);
                bakeBodyOffThread(carriageId, -1L);
                if (gen != SESSION_GENERATION.get()) return;
                propagateAttachmentsToOrchestrator(carriageId, gen);
                if (BODY_CACHE.needsBodyDownload(carriageId)) {
                    enqueuePrefetch(carriageId, isPriorityCarriage(carriageId));
                }
            } finally {
                if (highPriority) {
                    PRIORITY_SEED_IN_FLIGHT.remove(carriageId);
                }
                SEED_IN_FLIGHT.remove(carriageId);
            }
        });
    }

    private static void scheduleAsyncBake(UUID carriageId, long seq, long contentRevision, boolean highPriority) {
        if (carriageId == null) return;
        String bakeKey = carriageId + ":" + contentRevision;
        if (!BAKE_IN_FLIGHT.add(bakeKey)) return;
        long gen = SESSION_GENERATION.get();
        submitWorkerTask(highPriority, () -> {
            try {
                if (gen != SESSION_GENERATION.get()) return;
                BODY_CACHE.body(carriageId).ifPresent(body -> {
                    if (body.contentRevision() != contentRevision) return;
                    if (body.baked().isPresent() && body.baked().get().contentRevision() == contentRevision) return;
                    CarriageCollisionVolume baked = CarriageCollisionBaker.bake(body, attachmentsFor(carriageId));
                    if (seq >= 0L) {
                        BODY_CACHE.installBaked(carriageId, seq, contentRevision, baked);
                    } else {
                        BODY_CACHE.installBaked(carriageId, contentRevision, baked);
                    }
                });
            } finally {
                BAKE_IN_FLIGHT.remove(bakeKey);
            }
        });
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

    private static boolean isActiveMotionCarriage(UUID carriageId) {
        if (carriageId == null) return false;
        synchronized (MOTION_SOLVER_LOCK) {
            for (UUID trainId : MOTION_SOLVER.activeTrainIds()) {
                var metaOpt = MOTION_SOLVER.trainMeta(trainId);
                if (metaOpt.isPresent()) {
                    for (TrainMotionProtocol.CarriageMeta cm : metaOpt.get().carriages()) {
                        if (carriageId.equals(cm.carriageId())) return true;
                    }
                }
                TrainComposition comp = COMPOSITIONS_BY_TRAIN.get(trainId);
                if (comp != null && comp.orderedCarriages().contains(carriageId)) {
                    return true;
                }
            }
        }
        return false;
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
            if (SEED_IN_FLIGHT.contains(id)) {
                continue;
            }
            if (BODY_CACHE.needsBodyDownload(id)) {
                if (!PREFETCH_IN_FLIGHT.containsKey(id)) {
                    requestCarriagePrefetch(id, now);
                }
            } else if (inCurrPoses && !TRACKED_INTEREST_SEQ.containsKey(id)) {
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
        Long trackedSeq = TRACKED_INTEREST_SEQ.get(id);
        if (trackedSeq != null) {
            sendGetBody(new SyncMessage.GetBody(id, trackedSeq, BODY_CACHE.currentContentRevision(id)));
        } else {
            sendInterest(id, true);
        }
    }

    public static Optional<CarriageBody<CarriageCollisionVolume>> clientBody(UUID carriageId) {
        return BODY_CACHE.body(carriageId);
    }

    /**
     * Returns cached carriage-local {@link CarriagePickVolume} ranges for {@code (carriageId, contentRevision)},
     * rebuilding only when the body's content revision advances so per-frame cab &amp; click picking
     * incur zero rebuild allocation.
     */
    public static List<CarriagePickVolume> pickVolumes(UUID carriageId, CarriageBody<?> body) {
        if (carriageId == null || body == null || body.cells().isEmpty()) {
            return List.of();
        }
        long rev = body.contentRevision();
        CachedPickVolumes cached = PICK_VOLUME_CACHE.get(carriageId);
        if (cached != null && cached.contentRevision() == rev) {
            return cached.volumes();
        }
        List<CarriagePickVolume> built = CarriagePickVolumes.build(body.cells());
        PICK_VOLUME_CACHE.put(carriageId, new CachedPickVolumes(rev, built));
        return built;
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
        PREV_POSES.clear();
        PREV_POSES.putAll(CURR_POSES);
        if (hasScalarMotionStream) {
            Map<UUID, ClientCarriagePose> solved;
            synchronized (MOTION_SOLVER_LOCK) {
                solved = MOTION_SOLVER.advanceAndSolve(TICK_DT);
            }
            CURR_POSES.clear();
            CURR_POSES.putAll(solved);
            for (UUID carId : CURR_POSES.keySet()) {
                PRIORITY_CARRIAGES.add(carId);
                if (!BODY_CACHE.hasPersistentBody(carId)) {
                    scheduleAsyncSeedAndBake(carId, true);
                }
            }
        } else {
            Map<UUID, ClientCarriagePose> incoming = PENDING_NET_POSES.getAndSet(null);
            if (incoming != null) {
                CURR_POSES.clear();
                CURR_POSES.putAll(incoming);
                for (UUID carId : CURR_POSES.keySet()) {
                    PRIORITY_CARRIAGES.add(carId);
                    if (!BODY_CACHE.hasPersistentBody(carId)) {
                        scheduleAsyncSeedAndBake(carId, true);
                    }
                }
            }
        }

        synchronized (ORCHESTRATOR_LOCK) {
            ConsistVisualOrchestrator orch = orchestrator();
            record PreparedTickCarriage(
                    ClientCarriagePose curr,
                    ClientCarriagePose prev,
                    boolean snap,
                    Vec currPos,
                    Quat currRot,
                    Vec prevPos,
                    Quat prevRot,
                    Point3 velBpt) {}

            List<PreparedTickCarriage> prepared = new ArrayList<>(CURR_POSES.size());
            Map<UUID, ClientHuntingController.CarriageInput> huntingInputs = new LinkedHashMap<>(CURR_POSES.size() * 2);

            Vec camForHunting = cameraVec();
            double huntingMaxDistSq = 112.0 * 112.0;
            for (ClientCarriagePose curr : CURR_POSES.values()) {
                UUID carId = curr.carriageId();
                ClientCarriagePose prev = PREV_POSES.get(carId);
                RenderPose currBodyPose = ActionGroupGraph.toRenderPose(curr.bodyPose());
                Vec currPos = currBodyPose.translation();
                Quat currRot = currBodyPose.rotation().normalize();

                boolean snap = (prev == null);
                Point3 velBpt = new Point3(0.0, 0.0, 0.0);
                Vec prevPos = currPos;
                Quat prevRot = currRot;
                if (prev != null) {
                    RenderPose prevBodyPose = ActionGroupGraph.toRenderPose(prev.bodyPose());
                    prevPos = prevBodyPose.translation();
                    prevRot = prevBodyPose.rotation().normalize();
                    double dx = currPos.x() - prevPos.x();
                    double dy = currPos.y() - prevPos.y();
                    double dz = currPos.z() - prevPos.z();
                    double rotDot = Math.abs(currRot.x() * prevRot.x() + currRot.y() * prevRot.y()
                            + currRot.z() * prevRot.z() + currRot.w() * prevRot.w());
                    if (dx * dx + dy * dy + dz * dz > SNAP_JUMP_DISTANCE_SQ || rotDot < 0.5) {
                        snap = true;
                    } else {
                        velBpt = new Point3(dx, dy, dz);
                    }
                }

                prepared.add(new PreparedTickCarriage(curr, prev, snap, currPos, currRot, prevPos, prevRot, velBpt));

                double hdx = currPos.x() - camForHunting.x();
                double hdy = currPos.y() - camForHunting.y();
                double hdz = currPos.z() - camForHunting.z();
                if (hdx * hdx + hdy * hdy + hdz * hdz <= huntingMaxDistSq) {
                    List<ClientHuntingController.BogeyInput> huntingBogeys = new ArrayList<>(curr.bogeys().size());
                    for (ClientCarriagePose.BogeySample b : curr.bogeys().values()) {
                        huntingBogeys.add(new ClientHuntingController.BogeyInput(
                                b.bogeyId(), b.modelId(), b.position(), b.tangent(), b.bodyMount(), b.reversed()));
                    }
                    VehicleConstraintSolver.BodyPose bp = curr.bodyPose();
                    huntingInputs.put(carId, new ClientHuntingController.CarriageInput(
                            curr.trainId(),
                            carId,
                            isCarriageReversed(curr.trainId(), carId),
                            curr.derailStatus() == DerailState.Status.DERAILED,
                            snap,
                            curr.speedMps(),
                            new VehicleHuntingMotion.BodyPose(bp.position(), bp.yaw(), bp.pitch(), bp.roll()),
                            huntingBogeys));
                }
            }

            boolean huntingEnabled = !VehicleConfig.SPEC.isLoaded() || VehicleConfig.HUNTING_ENABLED.get();
            double huntingIntensity = VehicleConfig.SPEC.isLoaded() ? VehicleConfig.HUNTING_INTENSITY.get() : 1.0;
            double huntingFallbackMps = (VehicleConfig.SPEC.isLoaded()
                    ? VehicleConfig.HUNTING_FALLBACK_SPEED_KMH.get() : 160.0) / 3.6;
            HUNTING.tick(
                    TICK_DT,
                    huntingEnabled,
                    huntingIntensity,
                    huntingFallbackMps,
                    COMPOSITIONS_BY_TRAIN.values(),
                    huntingInputs);

            for (PreparedTickCarriage pc : prepared) {
                ClientCarriagePose curr = pc.curr();
                ClientCarriagePose prev = pc.prev();
                UUID carId = curr.carriageId();
                Vec currPos = pc.currPos();
                Quat currRot = pc.currRot();
                Quat bodyRotInv = currRot.conjugate();
                Map<UUID, ConsistVisualOrchestrator.BogeySample> bogeySamples = new LinkedHashMap<>(curr.bogeys().size());
                for (ClientCarriagePose.BogeySample b : curr.bogeys().values()) {
                    double deltaDeg = b.wheelRpm() * 6.0 * TICK_DT;
                    double nextAngle = WHEEL_ANGLES_DEG.getOrDefault(b.bogeyId(), 0.0) - deltaDeg;
                    WHEEL_ANGLES_DEG.put(b.bogeyId(), nextAngle);

                    RenderPose worldModel = bogeyModelPose(b);
                    RenderPose supportInBody = relativeRigid(currPos, bodyRotInv, worldModel);
                    RenderPose bodyMountInBody = RenderPose.translated(
                            b.bodyMount().x(),
                            b.bodyMount().y() + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y,
                            b.bodyMount().z());
                    bogeySamples.put(b.bogeyId(), new ConsistVisualOrchestrator.BogeySample(
                            b.modelId(), b.reversed(), supportInBody, bodyMountInBody, nextAngle));
                }

                Point3 currPt = new Point3(currPos.x(), currPos.y(), currPos.z());
                ConsistVisualOrchestrator.Motion currMotion = new ConsistVisualOrchestrator.Motion(
                        curr.speedMps(), bogeySamples, HUNTING.frame(carId));
                ConsistVisualOrchestrator.Motion prevMotion = PREV_MOTIONS.get(carId);
                boolean poseOrMotionChanged = pc.snap()
                        || prev == null
                        || !currPos.equals(pc.prevPos())
                        || !currRot.equals(pc.prevRot())
                        || Math.abs(curr.speedMps()) > 1e-6
                        || !java.util.Objects.equals(prevMotion, currMotion);
                boolean isFallbackTrain = false;
                long fallbackServerTick = Long.MIN_VALUE;
                if (hasScalarMotionStream) {
                    synchronized (MOTION_SOLVER_LOCK) {
                        isFallbackTrain = MOTION_SOLVER.isTrainUsingFallback(curr.trainId());
                        if (isFallbackTrain) {
                            fallbackServerTick = MOTION_SOLVER.trainServerSampleTick(curr.trainId());
                        }
                    }
                }
                if (hasScalarMotionStream && !isFallbackTrain && !pc.snap() && prev != null) {
                    LAST_FALLBACK_SAMPLES.remove(carId);
                    Point3 prevPt = new Point3(pc.prevPos().x(), pc.prevPos().y(), pc.prevPos().z());
                    ConsistVisualOrchestrator.Motion effPrevMotion = prevMotion != null ? prevMotion : currMotion;
                    orch.acceptDirectPose(
                            curr.trainId(),
                            carId,
                            poseTickCounter - 1L,
                            prevPt,
                            pc.velBpt(),
                            pc.prevRot(),
                            effPrevMotion,
                            poseTickCounter,
                            currPt,
                            pc.velBpt(),
                            currRot,
                            currMotion);
                } else if (isFallbackTrain && fallbackServerTick != Long.MIN_VALUE) {
                    FallbackSampleRecord lastFb = LAST_FALLBACK_SAMPLES.get(carId);
                    boolean newFallbackSample = lastFb == null || fallbackServerTick > lastFb.serverTick() || pc.snap();
                    if (newFallbackSample) {
                        Point3 fbVel = new Point3(0.0, 0.0, 0.0);
                        boolean fbSnap = pc.snap() || lastFb == null;
                        if (!fbSnap) {
                            long dtTicks = fallbackServerTick - lastFb.serverTick();
                            if (dtTicks > 0L && dtTicks <= 40L) {
                                double inv = 1.0 / dtTicks;
                                double fdx = currPt.x() - lastFb.pos().x();
                                double fdy = currPt.y() - lastFb.pos().y();
                                double fdz = currPt.z() - lastFb.pos().z();
                                if (fdx * fdx + fdy * fdy + fdz * fdz > SNAP_JUMP_DISTANCE_SQ * Math.max(1.0, dtTicks * dtTicks)) {
                                    fbSnap = true;
                                } else {
                                    fbVel = new Point3(fdx * inv, fdy * inv, fdz * inv);
                                }
                            } else {
                                fbSnap = true;
                            }
                        }
                        orch.acceptPose(
                                curr.trainId(),
                                carId,
                                fallbackServerTick,
                                currPt,
                                fbVel,
                                currRot,
                                currMotion,
                                fbSnap);
                        LAST_FALLBACK_SAMPLES.put(carId, new FallbackSampleRecord(fallbackServerTick, currPt));
                    }
                    poseOrMotionChanged = true;
                } else {
                    LAST_FALLBACK_SAMPLES.remove(carId);
                    orch.acceptPose(
                            curr.trainId(),
                            carId,
                            poseTickCounter,
                            currPt,
                            pc.velBpt(),
                            currRot,
                            currMotion,
                            pc.snap());
                }
                if (poseOrMotionChanged) {
                    orch.markTrainDirty(curr.trainId());
                }
                PREV_MOTIONS.put(carId, currMotion);
            }

            // Prune temporary playback/render state for carriages absent from live pose sync (including AOI exit!)
            if (!PREV_POSES.isEmpty()) {
                Set<UUID> touchedDepartedTrains = null;
                for (UUID oldCar : PREV_POSES.keySet()) {
                    if (!CURR_POSES.containsKey(oldCar)) {
                        PREV_MOTIONS.remove(oldCar);
                        LAST_FALLBACK_SAMPLES.remove(oldCar);
                        PREV_PLAYED_FRAMES.remove(oldCar);
                        CURR_PLAYED_FRAMES.remove(oldCar);
                        PRIORITY_CARRIAGES.remove(oldCar);
                        PICK_VOLUME_CACHE.remove(oldCar);
                        ClientCarriagePose oldPose = PREV_POSES.get(oldCar);
                        if (oldPose != null) {
                            for (UUID bogeyId : oldPose.bogeys().keySet()) {
                                WHEEL_ANGLES_DEG.remove(bogeyId);
                                QJ_UNWRAPPED_DEG.remove(bogeyId);
                            }
                            if (oldPose.trainId() != null) {
                                if (touchedDepartedTrains == null) touchedDepartedTrains = new HashSet<>(4);
                                touchedDepartedTrains.add(oldPose.trainId());
                            }
                        }
                        orch.removeCarriage(oldCar);
                    }
                }
                if (touchedDepartedTrains != null) {
                    for (UUID departedTrain : touchedDepartedTrains) {
                        boolean anyStillPresent = false;
                        for (ClientCarriagePose livePose : CURR_POSES.values()) {
                            if (departedTrain.equals(livePose.trainId())) {
                                anyStillPresent = true;
                                break;
                            }
                        }
                        if (!anyStillPresent) {
                            orch.hideConsist(departedTrain);
                            markConsistSnapshotDirty();
                        }
                    }
                }
            }
            Minecraft mcClock = Minecraft.getInstance();
            long worldGameTime = (mcClock != null && mcClock.level != null)
                    ? mcClock.level.getGameTime()
                    : poseTickCounter;
            orch.tick(poseTickCounter, worldGameTime, camForHunting);
            if (orch.hasDirtyTrains()) {
                markConsistSnapshotDirty();
            }
            PREV_PLAYED_FRAMES.clear();
            CURR_PLAYED_FRAMES.clear();
            for (UUID carId : CURR_POSES.keySet()) {
                // Physics collision and passenger carry MUST share the carbody's true rigid-body renderedPose
                // (including hunting sway, roll/cant, and any future physical carbody motion).
                orch.renderedPose(carId, 0.0f).ifPresent(rp -> PREV_PLAYED_FRAMES.put(carId, supportFrameFromRenderPose(rp)));
                orch.renderedPose(carId, 1.0f).ifPresent(rp -> CURR_PLAYED_FRAMES.put(carId, supportFrameFromRenderPose(rp)));
            }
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
        ClientCarriagePose curr = CURR_POSES.get(carriageId);
        if (curr == null) return Optional.empty();
        ClientCarriagePose prev = PREV_POSES.getOrDefault(carriageId, curr);
        RenderPose p0 = ActionGroupGraph.toRenderPose(prev.bodyPose());
        RenderPose p1 = ActionGroupGraph.toRenderPose(curr.bodyPose());
        double t = Math.max(0.0, Math.min(1.0, partialTick));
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
        ClientCarriagePose curr = CURR_POSES.get(carriageId);
        if (curr == null) return Optional.empty();
        ClientCarriagePose prev = PREV_POSES.getOrDefault(carriageId, curr);
        RenderPose p0 = ActionGroupGraph.toRenderPose(prev.bodyPose());
        RenderPose p1 = ActionGroupGraph.toRenderPose(curr.bodyPose());
        Vec pos = p0.translation().add(p1.translation().subtract(p0.translation()).scale(t));
        Quat rot = p0.rotation().slerp(p1.rotation(), t);
        return Optional.of(CarriageDynamicVisualEmitter.applyHuntingToBodyPose(RenderPose.rigid(pos, rot), fallbackHf));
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
        if (carriageId == null) return false;
        TrainComposition comp = trainId != null ? COMPOSITIONS_BY_TRAIN.get(trainId) : null;
        if (comp != null) {
            int idx = comp.orderedCarriages().indexOf(carriageId);
            if (idx >= 0) return comp.reversed().get(idx);
        }
        if (trainId != null) {
            synchronized (MOTION_SOLVER_LOCK) {
                var metaOpt = MOTION_SOLVER.trainMeta(trainId);
                if (metaOpt.isPresent()) {
                    for (TrainMotionProtocol.CarriageMeta cm : metaOpt.get().carriages()) {
                        if (carriageId.equals(cm.carriageId())) return cm.reversed();
                    }
                }
            }
        }
        return false;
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
        if (carriageId == null) return Optional.empty();
        for (TrainComposition tc : COMPOSITIONS_BY_TRAIN.values()) {
            if (tc.orderedCarriages().contains(carriageId)) return Optional.of(tc);
        }
        return Optional.empty();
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
        if (held.getItem() instanceof HarmonyMediaItem || held.getItem() instanceof ITrainsItem) {
            return;
        }

        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        Vec3 baseEye = mc.player.getEyePosition(partial);
        Vec3 renderOff = ClientCarriagePhysicsController.renderOffset(mc.player, partial);
        Vec3 eyeMc = renderOff.equals(Vec3.ZERO) ? baseEye : baseEye.add(renderOff);
        Vec3 lookMc = mc.player.getViewVector(partial);
        Vec worldEye = new Vec(eyeMc.x, eyeMc.y, eyeMc.z);
        Vec worldDir = new Vec(lookMc.x, lookMc.y, lookMc.z);

        double maxDist = Math.max(CLIENT_INTERACT_REACH_M, mc.player.blockInteractionRange());
        if (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            double blockDist = mc.hitResult.getLocation().distanceTo(eyeMc);
            maxDist = Math.min(maxDist, blockDist);
        }

        ConsistPickTarget.HitPayload bestHit = null;
        double bestDist = maxDist;
        long gameTick = mc.level.getGameTime();
        ConsistVisualOrchestrator orch = orchestrator;
        for (ClientCarriagePose pose : CURR_POSES.values()) {
            var bodyOpt = BODY_CACHE.body(pose.carriageId());
            if (bodyOpt.isEmpty() || bodyOpt.get().cells().isEmpty()) continue;
            Pose worldPose = interpolatedSpatialPose(pose.carriageId(), partial)
                    .orElseGet(() -> toSpatialPose(pose.bodyPose()));
            UUID carId = pose.carriageId();
            ConsistPickTarget.CouplerPoseLookup couplerLookup = orch == null ? null : (cell, cellState) -> {
                CarriageDynamicVisualEmitter.CouplerLivePose lp;
                synchronized (ORCHESTRATOR_LOCK) {
                    lp = orch.liveCouplerPose(carId, cell, cellState, partial, gameTick);
                }
                return new ConsistPickTarget.LiveCouplerPose(
                        lp.floorOffset(), lp.coverProgress(), lp.armYawRadians(), lp.rescueKnuckleProgress());
            };
            var hitOpt = ConsistPickTarget.raycastVolumes(
                    pose.trainId(), carId, worldPose,
                    pickVolumes(carId, bodyOpt.get()), bodyOpt.get().cells(), couplerLookup,
                    worldEye, worldDir, bestDist);
            if (hitOpt.isPresent()) {
                double d = ConsistPickTarget.distanceToLocalHit(worldPose, hitOpt.get().localPoint(), worldEye);
                if (d < bestDist) {
                    bestDist = d;
                    bestHit = hitOpt.get();
                }
            }
        }

        if (bestHit == null) return;

        var hitBody = BODY_CACHE.body(bestHit.carriageId()).orElse(null);
        BlockStateData hitCellData = hitBody != null ? hitBody.cells().get(bestHit.localCell()) : null;
        ItemStack offhandItem = mc.player.getOffhandItem();
        boolean sneaking = mc.player.isShiftKeyDown();
        boolean emptyHandInteractive = isEmptyHandInteractiveTarget(bestHit, hitCellData, sneaking, offhandItem);

        // Do not let an empty MAIN_HAND swallow an OFF_HAND tool/brush/sticker on non-empty-hand-interactive cells.
        if (hand == InteractionHand.MAIN_HAND && held.isEmpty()
                && !offhandItem.isEmpty()
                && !emptyHandInteractive) {
            return;
        }

        // Running-carriage CustomStickerItem placement (1:1 params + Ctrl 16x16 snap + deferred PNG upload)
        if (held.getItem() instanceof CustomStickerItem stickerItem
                && !mc.player.isSpectator() && mc.player.mayBuild()) {
            StickerMode mode = stickerItem.mode();
            if (sneaking) {
                CustomClientHooks.openStickerMode(mode);
            } else {
                Cell cell = bestHit.localCell();
                Face face = bestHit.hitFace() != null ? bestHit.hitFace() : Face.NORTH;
                boolean ctrl = Screen.hasControlDown();
                if (mode == StickerMode.WINDOW) {
                    WindowParams base = StickerClientController.toolState().windowParams();
                    WindowParams placed = ctrl
                            ? snapWindow(cell, face, bestHit.localPoint(), base)
                            : base;
                    StickerEntry entry = new StickerEntry(
                            UUID.randomUUID(), cell, face, mode, placed,
                            DecalParams.DEFAULT, System.currentTimeMillis());
                    CustomNetworkHandlers.sendCarriageStickerUpsert(bestHit.carriageId(), entry, null);
                } else if (!StickerClientController.toolState().hasLocalImage()) {
                    mc.player.displayClientMessage(
                            Component.translatable("gui.hexie.sticker.select_image_first"), true);
                } else {
                    DecalParams base = StickerClientController.toolState().decalParams();
                    DecalParams placed = ctrl
                            ? snapDecal(cell, face, bestHit.localPoint(), base)
                            : base.withOffset(0f, 0f);
                    StickerEntry entry = new StickerEntry(
                            UUID.randomUUID(), cell, face, mode,
                            WindowParams.DEFAULT, placed, System.currentTimeMillis());
                    CustomNetworkHandlers.sendCarriageStickerUpsert(
                            bestHit.carriageId(), entry, StickerClientController.toolState().localImageBytes());
                }
            }
            event.setCanceled(true);
            event.setSwingHand(true);
            return;
        }

        // Running-carriage in-place FreePaint editing via typed Z0 CellPayload (ZERO TagParser / SNBT!)
        if (hitCellData != null && !mc.player.isSpectator() && mc.player.mayBuild()) {
            String cPath = hitCellData.blockId().path();
            boolean isFpPanel = "free_paint_panel".equals(cPath);
            boolean isFpRoof = "free_paint_roof".equals(cPath);
            boolean isFpOmni = "free_paint_omni".equals(cPath);
            if (isFpPanel || isFpRoof || isFpOmni) {
                boolean isBrush = held.getItem() instanceof FreePaintBrushItem;
                boolean isEditTool = isBrush
                        || (hand == InteractionHand.MAIN_HAND && held.isEmpty() && sneaking)
                        || (sneaking
                                && (held.getItem() instanceof HarmonyWrenchItem
                                        || held.getItem() instanceof ColoredBrushItem));
                if (isEditTool) {
                    if (isFpRoof) {
                        boolean acOpen = "true".equalsIgnoreCase(hitCellData.properties().get("open"));
                        RoofConfig roofCfg = hitCellData.payloadAs(FreePaintRoofCellData.class)
                                .map(RoofConfig::fromCellData)
                                .orElse(RoofConfig.DEFAULT);
                        CustomClientHooks.openCarriageFreePaintRoof(
                                bestHit.carriageId(), bestHit.localCell(),
                                roofCfg, acOpen, isBrush && sneaking);
                    } else if (isFpOmni) {
                        OmniConfig omniCfg = hitCellData.payloadAs(FreePaintOmniCellData.class)
                                .map(OmniConfig::fromCellData)
                                .orElse(OmniConfig.DEFAULT);
                        CustomClientHooks.openCarriageFreePaintOmni(
                                bestHit.carriageId(), bestHit.localCell(),
                                omniCfg, isBrush && sneaking);
                    } else {
                        PanelConfig panelCfg = hitCellData.payloadAs(FreePaintPanelCellData.class)
                                .map(PanelConfig::fromCellData)
                                .orElse(PanelConfig.DEFAULT);
                        CustomClientHooks.openCarriageFreePaintPanel(
                                bestHit.carriageId(), bestHit.localCell(),
                                panelCfg, isBrush && sneaking);
                    }
                    event.setCanceled(true);
                    event.setSwingHand(true);
                    return;
                }
            }
        }

        InteractMsg msg = new InteractMsg(
                bestHit.trainId(), bestHit.carriageId(), bestHit.localCell(),
                bestHit.hitFace(), bestHit.localPoint(),
                hand == InteractionHand.OFF_HAND, sneaking,
                bestHit.subPart());
        HexieCore.network().sendToServer(
                CarriageInteractionProtocol.INTERACT_C2S,
                CarriageInteractionProtocol.INTERACT_CODEC.encode(msg));
        boolean bothHandsEmpty = held.isEmpty() && offhandItem.isEmpty();
        boolean plainNonInteractive = bestHit.subPart() == PickSubPart.DEFAULT && !emptyHandInteractive;
        event.setSwingHand(!(bothHandsEmpty && plainNonInteractive));
        event.setCanceled(true);
    }

    private static volatile java.util.function.Predicate<BlockStateData> externalInteractiveBlockPredicate;

    /** Registers an optional predicate marking non-HeXie carriage blocks interactive on empty-hand right-click. */
    public static void setExternalInteractiveBlockPredicate(java.util.function.Predicate<BlockStateData> predicate) {
        externalInteractiveBlockPredicate = predicate;
    }

    private static boolean isEmptyHandInteractiveTarget(
            ConsistPickTarget.HitPayload hit,
            BlockStateData cellData,
            boolean sneaking,
            ItemStack offhandItem) {
        PickSubPart part = hit.subPart();
        if (part == PickSubPart.COUPLER_HEAD
                || part == PickSubPart.COUPLER_COVER
                || part == PickSubPart.COUPLER_ADAPTER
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
            var ext = externalInteractiveBlockPredicate;
            return ext != null && ext.test(cellData);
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
        if (sneaking && ("free_paint_panel".equals(path) || "free_paint_roof".equals(path) || "free_paint_omni".equals(path))) {
            return !(offhandItem != null && offhandItem.getItem() instanceof FreePaintBrushItem);
        }
        return cellData.properties().containsKey("open")
                && !"free_paint_roof".equals(path)
                && !"carriage25g_carport_mid".equals(path)
                && !"carriage25g_carport_side".equals(path);
    }

    private static WindowParams snapWindow(Cell cell, Face face, Vec localPt, WindowParams base) {
        var snap = StickerPlaneMath.snap16(cell, face, localPt, base.width(), base.height());
        return base.withOffset(snap.snappedOffsetU(), snap.snappedOffsetV());
    }

    private static DecalParams snapDecal(Cell cell, Face face, Vec localPt, DecalParams base) {
        var snap = StickerPlaneMath.snap16(cell, face, localPt, base.width(), base.height());
        return base.withOffset(snap.snappedOffsetU(), snap.snappedOffsetV());
    }

    private static void sendInterest(UUID carriageId, boolean tracking) {
        HexieCore.network().sendToServer(ConsistSyncProtocol.INTEREST,
                ConsistSyncProtocol.INTEREST_CODEC.encode(new SyncMessage.Interest(carriageId, 0L, tracking)));
    }

    private static boolean isConsolePayloadOnlyPatch(CarriageBody<?> beforeBody, SyncMessage.CellPatch patch) {
        if (beforeBody == null || patch == null || patch.changes().isEmpty()) {
            return false;
        }
        Map<Cell, BlockStateData> prevCells = beforeBody.cells();
        for (SyncMessage.CellChange ch : patch.changes()) {
            BlockStateData prev = prevCells.get(ch.cell());
            BlockStateData next = ch.block().orElse(null);
            if (prev == null || next == null) {
                return false;
            }
            if (!prev.blockId().equals(next.blockId()) || !prev.properties().equals(next.properties())) {
                return false;
            }
            if (next.payloadAs(ConsoleCellData.class).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static void sendGetBody(SyncMessage.GetBody req) {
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
        }
        if (CURR_POSES.isEmpty() && !hadActiveConsist) return;

        if (level == null) return;
        Vec cam = cameraVec();
        for (ClientCarriagePose curr : CURR_POSES.values()) {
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
            cam = cameraVec();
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
                    orch.markAllTrainsDirty();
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

        // Fast-wheel sub-tick override ONLY for trains whose wheels spin > ~45 deg/tick (ZERO work when parked!)
        if (orch.hasFastSpinBogeys()) {
            synchronized (ORCHESTRATOR_LOCK) {
                if (!needTrainEmit) frameCounter++;
                orch.emitFastWheelOverrides(frameCounter, pt);
            }
        }
    }

    private static Vec cameraVec() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            Vec3 pos = mc.gameRenderer.getMainCamera().getPosition();
            return new Vec(pos.x, pos.y, pos.z);
        }
        if (mc != null && mc.player != null) {
            Vec3 pos = mc.player.position();
            return new Vec(pos.x, pos.y, pos.z);
        }
        return Vec.ZERO;
    }

    private static boolean isRainingAt(Vec worldPos) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (level == null || worldPos == null) return false;
        return level.isRainingAt(BlockPos.containing(worldPos.x(), worldPos.y(), worldPos.z()));
    }

    private static Optional<MountedDisplayLayout> resolveMountedDisplayLayout(BlockStateData stateData) {
        if (stateData == null || stateData.isAir()) return Optional.empty();
        BlockLightInspector inspector = HexieNeoForgeClientInit.blockLightInspector();
        if (!(inspector instanceof NeoForgeBlockLightInspector neoInspector)) return Optional.empty();
        BlockState mcState = neoInspector.resolveBlockState(stateData);
        if (mcState == null || mcState.isAir()) return Optional.empty();
        PassengerPanelModels.Layout layout = PassengerPanelModels.layout(mcState);
        if (layout == null) return Optional.empty();
        return Optional.of(new MountedDisplayLayout(
                layout.signOrigin() != null ? toVec(layout.signOrigin()) : null,
                layout.numberOrigin() != null ? toVec(layout.numberOrigin()) : null,
                toVec(layout.right()),
                toVec(layout.up()),
                toVec(layout.normal())));
    }

    private static Vec toVec(Vec3 v) {
        return new Vec(v.x, v.y, v.z);
    }

    private static RenderPose relativeRigid(Vec bodyPos, Quat bodyRotInv, RenderPose worldPose) {
        Vec relTrans = bodyRotInv.rotate(worldPose.translation().subtract(bodyPos));
        Quat relRot = bodyRotInv.mul(worldPose.rotation()).normalize();
        return RenderPose.rigid(relTrans, relRot);
    }

    /** Mechanical block-center pose of a running bogey ({@code trackPos + up * RAIL_SURFACE_HEIGHT}). */
    private static RenderPose bogeyMechanicalPose(ClientCarriagePose.BogeySample b) {
        Vec pos = new Vec(b.position().x(), b.position().y(), b.position().z());
        Vec tan = new Vec(b.tangent().x(), b.tangent().y(), b.tangent().z());
        Vec up = new Vec(b.up().x(), b.up().y(), b.up().z());
        double tLen = tan.length();
        Vec back = tLen > 1e-9 ? tan.scale(-1.0 / tLen) : new Vec(0, 0, 1);
        double uLen = up.length();
        Vec uNorm = uLen > 1e-9 ? up.scale(1.0 / uLen) : new Vec(0, 1, 0);
        Vec rRaw = uNorm.cross(back);
        double rLen = rRaw.length();
        Vec right = rLen > 1e-9 ? rRaw.scale(1.0 / rLen) : new Vec(1, 0, 0);
        Vec orthoUp = back.cross(right);
        Vec mechPos = pos.add(orthoUp.scale(BogeyTuning.RAIL_SURFACE_HEIGHT));
        return RenderPose.rigid(mechPos, Quat.fromBasis(right, orthoUp, back));
    }

    /** Model-origin pose of a running bogey ({@code bogeyMechanicalPose + up * WORLD_BOGEY_MODEL_Y}). */
    private static RenderPose bogeyModelPose(ClientCarriagePose.BogeySample b) {
        RenderPose mech = bogeyMechanicalPose(b);
        Vec up = mech.rotation().rotate(new Vec(0.0, 1.0, 0.0));
        return RenderPose.rigid(mech.translation().add(up.scale(BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y)), mech.rotation());
    }
}
