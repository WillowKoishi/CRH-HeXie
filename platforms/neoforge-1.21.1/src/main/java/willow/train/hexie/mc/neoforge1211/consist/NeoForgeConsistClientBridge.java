package willow.train.hexie.mc.neoforge1211.consist;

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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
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
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.HandleLookup;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.animation.graph.ActionGroupGraph;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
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
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.VehicleConfig;
import willow.train.hexie.mc.neoforge1211.builder.HarmonyMediaItem;
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;
import willow.train.hexie.mc.neoforge1211.custom.CustomClientHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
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
 * <p>ZERO {@code dev.hexie.renderer.*}, ZERO {@code BakedCarriageCache}, ZERO {@code TagParser},
 * ZERO {@code ChunkEvent.Unload} cache eviction (Override #3).
 */
public final class NeoForgeConsistClientBridge {
    private static final double TICK_DT = 0.05;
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
        public boolean simple(UUID carriageId, Cell cell, BlockStateData state) {
            return NeoForgeCabClientController.simpleForCab(carriageId, cell, HandleLookup.super.simple(carriageId, cell, state));
        }

        @Override
        public HandleState forTrain(UUID trainId) {
            HandleState synced = NeoForgeCabClientController.handleStateForTrain(trainId);
            return synced != null ? synced : HandleState.NEUTRAL;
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
            List<SyncMessage.GetBody> requests;
            synchronized (ORCHESTRATOR_LOCK) {
                if (msg.compositionRevision() <= BODY_CACHE.latestCompositionRevision()) return;
                requests = BODY_CACHE.receive(msg);
                ConsistVisualOrchestrator orch = orchestrator();
                // Bind surviving cars before removing their previous consist.
                for (TrainComposition tc : msg.changed()) {
                    COMPOSITIONS_BY_TRAIN.put(tc.trainId(), tc);
                    orch.setComposition(tc);
                }
                for (UUID removedTrain : msg.removed()) {
                    COMPOSITIONS_BY_TRAIN.remove(removedTrain);
                    orch.removeConsist(removedTrain);
                }
                markConsistSnapshotDirty();
            }
            for (SyncMessage.GetBody req : requests) {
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
                synchronized (ORCHESTRATOR_LOCK) {
                    PREPARED_BODIES.remove(carId);
                }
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
                    scheduleAsyncBake(carId, ack.interestSeq(), isPriorityCarriage(carId));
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
                        bakeBodyOffThread(carId, ack.interestSeq(), gen);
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
                pickScene.remove(carId);
                ClientRayPicker.invalidate();
                scheduleAsyncBake(carId, body.interestSeq(), isPriorityCarriage(carId));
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
            UUID carId = patch.carriageId();
            var before = BODY_CACHE.body(carId).orElse(null);
            var impact = CarriageDynamicVisualEmitter.patchImpact(before, patch, externalActorDoor);
            var resync = BODY_CACHE.receive(patch, impact);
            if (resync.isPresent()) {
                PREFETCH_IN_FLIGHT.put(carId, audioTickCounter);
                sendGetBody(resync.get());
                return;
            }
            var after = BODY_CACHE.body(carId).orElse(null);
            if (after == null || before == null || before.contentRevision() == after.contentRevision()) return;
            if (before.layout() != after.layout() && patch.changes().stream().anyMatch(change -> {
                var old = before.cells().get(change.cell());
                return old == null || change.block().isEmpty() || !old.blockId().equals(change.block().get().blockId());
            })) {
                pickScene.remove(carId);
            }
            synchronized (ORCHESTRATOR_LOCK) {
                orchestrator().markCarriageDirty(carId);
            }
            ClientRayPicker.invalidate();
            markConsistSnapshotDirty();
            scheduleAsyncBake(carId, patch.interestSeq(), isPriorityCarriage(carId),
                    before.layout() == after.layout() ? after.layout() : null);
        });

        HexieCore.network().register(PacketDirection.S2C, CarriageInteractionProtocol.ATTACHMENTS_S2C, (ctx, payload) -> {
            CarriageAttachmentsMsg msg = CarriageInteractionProtocol.ATTACHMENTS_CODEC.decode(payload);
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
        });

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

    private record CachedDisplayGlass(long layoutRevision, List<PassengerPanelGlassOverlay.MovingCell> cells) {}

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
            long rev = body.layout().revision();
            CachedDisplayGlass cached = DISPLAY_GLASS_CACHE.get(carId);
            if (cached == null || cached.layoutRevision() != rev) {
                List<PassengerPanelGlassOverlay.MovingCell> cells = new ArrayList<>();
                for (var entry : body.layout().cells().entrySet()) {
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
        if (gen != SESSION_GENERATION.get()
                || !BODY_CACHE.installCollision(carriageId, seq, body.collisionRevision(), baked)
                || body.cells().isEmpty()) return;
        // Animated doors need fresh collision, but their body, decals and outlines stay live.
        // Recheck identity here because a structural edit can overtake the queued task.
        if (body.layout() == unchanged && CURR_POSES.containsKey(carriageId)) return;
        if (TRACKED_INTEREST_SEQ.containsKey(carriageId) || isPriorityCarriage(carriageId)) {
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
                    || (seq >= 0 && !java.util.Objects.equals(seq, TRACKED_INTEREST_SEQ.get(carriageId)))) return;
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
        if (!TRACKED_INTEREST_SEQ.containsKey(id)) return;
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
                if (CURR_POSES.containsKey(id) || !TRACKED_INTEREST_SEQ.containsKey(id)) continue;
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
                bakeBodyOffThread(carriageId, -1L, gen);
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

    private static void scheduleAsyncBake(UUID carriageId, long seq, boolean highPriority) {
        scheduleAsyncBake(carriageId, seq, highPriority, null);
    }

    private static void scheduleAsyncBake(UUID carriageId, long seq, boolean highPriority,
                                          CarriageBody.Layout unchanged) {
        var body = BODY_CACHE.body(carriageId).orElse(null);
        if (!needsBake(body)) return;
        long gen = SESSION_GENERATION.get();
        String bakeKey = gen + ":" + carriageId + ":" + seq + ":" + body.collisionRevision();
        if (!BAKE_IN_FLIGHT.add(bakeKey)) return;
        submitWorkerTask(highPriority, () -> {
            try {
                bakeBodyOffThread(carriageId, seq, gen, unchanged);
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

    static boolean isActiveMotionCarriage(UUID carriageId) {
        return activeMotionTrain(carriageId) != null;
    }

    private static UUID activeMotionTrain(UUID carriageId) {
        if (carriageId == null) return null;
        synchronized (MOTION_SOLVER_LOCK) {
            for (UUID trainId : MOTION_SOLVER.activeTrainIds()) {
                var meta = MOTION_SOLVER.trainMeta(trainId);
                if (meta.isPresent()) {
                    for (var car : meta.get().carriages()) {
                        if (carriageId.equals(car.carriageId())) return trainId;
                    }
                } else {
                    TrainComposition comp = COMPOSITIONS_BY_TRAIN.get(trainId);
                    if (comp != null && comp.orderedCarriages().contains(carriageId)) return trainId;
                }
            }
        }
        return null;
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

    public static List<CarriageRayScene.Console> consoles(SurfaceRay ray, double reach, float partial) {
        return pickScene.consoles(ray, reach, partial);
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
        long interval = 1L;
        PREV_POSES.keySet().retainAll(CURR_POSES.keySet());
        PREV_POSES.putAll(CURR_POSES);
        if (hasScalarMotionStream) {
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
        } else {
            Map<UUID, ClientCarriagePose> incoming = PENDING_NET_POSES.getAndSet(null);
            if (incoming != null) {
                if (lastLegacyPoseTick > 0) interval = poseTickCounter - lastLegacyPoseTick;
                lastLegacyPoseTick = poseTickCounter;
                CURR_POSES.keySet().retainAll(incoming.keySet());
                CURR_POSES.putAll(incoming);
            }
        }
        for (UUID carId : CURR_POSES.keySet()) {
            PRIORITY_CARRIAGES.add(carId);
            if (!BODY_CACHE.hasPersistentBody(carId)) scheduleAsyncSeedAndBake(carId, true);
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

            Vec tickCamera = ClientVisualQueries.cameraPosition(Minecraft.getInstance());
            for (ClientCarriagePose curr : CURR_POSES.values()) {
                UUID carId = curr.carriageId();
                ClientCarriagePose prev = PREV_POSES.get(carId);
                // AOI exit drops the render car but may leave server tracking active.
                // The first pose back can be the only update, with no new body or attachments.
                if (prev == null) {
                    PreparedBody ready = PREPARED_BODIES.remove(carId);
                    if (ready != null && orch.acceptPreparedCarriage(ready.visuals())) {
                        pickScene.prepare(carId, ready.owners());
                    }
                    restoreCachedAttachments(orch, carId);
                }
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
                    double speed = Math.max(Math.abs(curr.speedMps()), Math.abs(prev.speedMps()));
                    if (CarriagePoseInterpolation.discontinuous(dx * dx + dy * dy + dz * dz, speed, interval)
                            || rotDot < 0.5) {
                        snap = true;
                    } else {
                        velBpt = new Point3(dx / interval, dy / interval, dz / interval);
                    }
                }

                prepared.add(new PreparedTickCarriage(curr, prev, snap, currPos, currRot, prevPos, prevRot, velBpt));

                // Every live member contributes to the same coupled suspension simulation.
                List<ClientHuntingController.BogeyInput> huntingBogeys = new ArrayList<>(curr.bogeys().size());
                for (ClientCarriagePose.BogeySample b : curr.bogeys().values()) {
                    huntingBogeys.add(new ClientHuntingController.BogeyInput(
                            b.bogeyId(), b.modelId(), b.position(), b.tangent(), b.bodyMount(), b.reversed(), b.routeDistanceM()));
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
                        huntingBogeys, orch.huntingCouplers(carId, HexieCore.couplers())));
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
                Map<UUID, ConsistVisualOrchestrator.BogeySample> bogeySamples = new LinkedHashMap<>(curr.bogeys().size());
                for (ClientCarriagePose.BogeySample b : curr.bogeys().values()) {
                    // A held pose must not accumulate wheel angle on every tick of a missing route.
                    double deltaDeg = hasScalarMotionStream && curr == prev ? 0 : b.wheelRpm() * 6.0 * TICK_DT;
                    double nextAngle = WHEEL_ANGLES_DEG.getOrDefault(b.bogeyId(), 0.0) - deltaDeg;
                    WHEEL_ANGLES_DEG.put(b.bogeyId(), nextAngle);

                    bogeySamples.put(b.bogeyId(), ConsistVisualOrchestrator.visualBogeySample(
                            b, currPos, currRot, nextAngle));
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
                // Track and absolute motion now both publish one pose per client tick.
                if (hasScalarMotionStream && !pc.snap() && prev != null) {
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
                } else {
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
                    ClientCarriagePose transferred = CURR_POSES.get(oldCar);
                    if (transferred != null && !java.util.Objects.equals(
                            transferred.trainId(), PREV_POSES.get(oldCar).trainId())) {
                        if (touchedDepartedTrains == null) touchedDepartedTrains = new HashSet<>(4);
                        touchedDepartedTrains.add(PREV_POSES.get(oldCar).trainId());
                    }
                    if (transferred == null) {
                        PREV_MOTIONS.remove(oldCar);
                        PREV_PLAYED_FRAMES.remove(oldCar);
                        CURR_PLAYED_FRAMES.remove(oldCar);
                        PRIORITY_CARRIAGES.remove(oldCar);
                        rememberDeparting(orch, oldCar);
                        pickScene.remove(oldCar);
                        DISPLAY_GLASS_CACHE.remove(oldCar);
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
                        HUNTING.removeCarriage(oldCar);
                        PREFETCH_IN_FLIGHT.remove(oldCar);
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
            orch.tick(poseTickCounter, worldGameTime, tickCamera);
            if (orch.hasDirtyTrains()) {
                markConsistSnapshotDirty();
            }
            for (UUID carId : CURR_POSES.keySet()) {
                // Physics collision and passenger carry MUST share the carbody's true rigid-body renderedPose
                // (including hunting sway, roll/cant, and any future physical carbody motion).
                var from = orch.renderedPose(carId, 0.0f).orElse(null);
                var to = orch.renderedPose(carId, 1.0f).orElse(null);
                if (from != null) PREV_PLAYED_FRAMES.put(carId, supportFrameFromRenderPose(from));
                if (to != null) CURR_PLAYED_FRAMES.put(carId, supportFrameFromRenderPose(to));
                var current = CURR_PLAYED_FRAMES.get(carId);
                var previous = PREV_PLAYED_FRAMES.get(carId);
                Vec end = current != null ? current.origin() : CURR_POSES.get(carId).bodyPose().worldPosition();
                pickScene.update(carId, previous != null ? previous.origin() : end, end);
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
