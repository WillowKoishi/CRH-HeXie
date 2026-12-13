package willow.train.hexie.mc.neoforge1211.traincontrol;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.host.WorldHost;
import willow.train.hexie.base.network.PacketContext;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;
import willow.train.hexie.mc.neoforge1211.itrains.StaticCarriageDiscovery;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.ActionPhase;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureActionMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.DmiSnapshotMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.HandleStateMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.KeyboardStateMsg;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ActionResult;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ActiveSessionView;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleKey;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleTarget;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.PlayerAuthContext;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ReleaseEffect;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.SessionTickCheck;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.Crh1CabControls;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2TrainControlSystem;
import willow.train.hexie.traincontrol.ctcs2.Z1SignalRouteObserver;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;
import willow.train.hexie.traincontrol.spi.TrainControlInput;
import willow.train.hexie.traincontrol.spi.TrainControlOutput;
import willow.train.hexie.traincontrol.spi.TrainControlSystem;

/**
 * Thin MC 1.21.1 NeoForge server cab-interaction bridge delegating session lifecycle, validation,
 * input normalization, mounted-module ownership dispatch ({@code CabControlHost}/{@code ControlSurface}),
 * spring-return releases, and multi-cab arbitration to {@link CabServerSessionManager}:
 * <ul>
 *   <li>Strict P0-6 chunk guard ({@code hasChunkAt} + {@code getChunkNow}) BEFORE any static bench block/BE read;</li>
 *   <li>Authoritative server auth ({@code alive}, {@code !spectator}, {@code mayBuild}, {@code mayInteract},
 *       exact dimension, authoritative console bounds reach, and seated {@link HexieSeatEntity} verification);</li>
 *   <li>Static bench consoles strictly {@code speed = 0} (ZERO fake bench physics) with spring-return release;</li>
 *   <li>10 Hz CTCS2-200H DMI &amp; authoritative {@code simple}-mode {@link HandleStateMsg} broadcasts;</li>
 *   <li>Auto/Manual mode switching strictly via 3D {@code Ctcs2Panel.Button.DISPLAY_SWITCH} through
 *       {@link CabInteractionProtocol#CAPTURE_ACTION_C2S} (ZERO {@code TOGGLE_MODE_C2S}).</li>
 * </ul>
 */
public final class NeoForgeCabBridge {
    private static final double BENCH_DMI_RADIUS_SQ = 64.0 * 64.0;
    private static final double TRAIN_CAB_AOI_RADIUS_SQ = 128.0 * 128.0;
    private static final int HANDLE_KEEPALIVE_TICKS = 20;
    private static final double STATIC_REACH_MARGIN = 1.0;
    private static final double CARRIAGE_REACH_MARGIN = 1.5;
    private static final double MAX_CARRIAGE_SPEED_REACH_BONUS = 8.0;

    private record SeedStamp(UUID trainId, long topoRevision, long spaceRevision) {}

    private static final CabServerSessionManager SESSIONS = new CabServerSessionManager();
    private static final Map<ConsoleKey, HandleStateMsg> LAST_BROADCAST_HANDLES = new ConcurrentHashMap<>();
    private static final Map<UUID, SeedStamp> LAST_SEEDED_CARRIAGES = new ConcurrentHashMap<>();
    private static final Map<UUID, DmiSnapshotMsg> LAST_BROADCAST_DMI = new ConcurrentHashMap<>();
    private static final List<ExternalDispatchFeed> EXTERNAL_DISPATCH_FEEDS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final List<ExternalPassengerDisplaySource> EXTERNAL_PASSENGER_DISPLAY_SOURCES =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile boolean lifecycleListenersRegistered = false;
    private static int telemetryTickCounter = 0;

    /** Read-only schedule endpoint projection supplied by an optional external dispatch layer. */
    public record PassengerDisplayEndpoints(String trainNumber, String origin, String destination) {
        public PassengerDisplayEndpoints {
            trainNumber = trainNumber == null ? "" : trainNumber;
            origin = origin == null ? "" : origin;
            destination = destination == null ? "" : destination;
        }
    }

    @FunctionalInterface
    public interface ExternalPassengerDisplaySource {
        Optional<PassengerDisplayEndpoints> read(UUID trainId);
    }

    private record ResolvedContext(ConsistTopology topology, ConsoleTarget target, PlayerAuthContext auth) {}

    private NeoForgeCabBridge() {}

    // Server-thread only. The physical cab retains priority, including during a handover.
    private static final Map<UUID, ManualCabInput> MANUAL_INPUTS = new HashMap<>();

    public static boolean claimManualInput(TrainSimulationWorld sim, ConsistTopology topo, ManualCabInput input) {
        if (topo.derailState().isDerailed() || MANUAL_INPUTS.containsKey(topo.trainId())
                || SESSIONS.activeSession(input.driver()).isPresent()
                || MANUAL_INPUTS.values().stream().anyMatch(active -> active.driver().equals(input.driver()))) return false;
        seedConsistDesks(sim, topo);
        if (!ManualCabInput.available(SESSIONS.deskInputsForTrain(topo.trainId()))) return false;
        MANUAL_INPUTS.put(topo.trainId(), input);
        return true;
    }

    public static ManualCabInput manualInput(UUID trainId) {
        return MANUAL_INPUTS.get(trainId);
    }

    public static void releaseManualInput(TrainSimulationWorld sim, UUID trainId, ManualCabInput input) {
        if (input == null || !MANUAL_INPUTS.remove(trainId, input) || sim == null) return;
        sim.setManualSteer(trainId, 0);
        // A consist without any desks would otherwise retain the last command indefinitely.
        sim.consists().consist(trainId).ifPresent(topo -> {
            if (SESSIONS.deskInputsForTrain(trainId).isEmpty()) {
                sim.consists().setCommand(trainId, TrainCommand.NEUTRAL);
            } else {
                evaluateAndBroadcast(ServerLifecycleHooks.getCurrentServer(), sim, topo, false);
            }
        });
    }

    public static CabServerSessionManager sessionManager() {
        return SESSIONS;
    }

    /** Adds an {@link ExternalDispatchFeed} without overwriting previously registered compat feeds. */
    public static void addExternalDispatchFeed(ExternalDispatchFeed feed) {
        if (feed != null && !EXTERNAL_DISPATCH_FEEDS.contains(feed)) {
            EXTERNAL_DISPATCH_FEEDS.add(feed);
        }
    }

    public static void setExternalDispatchFeed(ExternalDispatchFeed feed) {
        if (feed == null) {
            EXTERNAL_DISPATCH_FEEDS.clear();
        } else {
            addExternalDispatchFeed(feed);
        }
    }

    /** Adds an {@link ExternalPassengerDisplaySource} without overwriting previously registered compat sources. */
    public static void addExternalPassengerDisplaySource(ExternalPassengerDisplaySource source) {
        if (source != null && !EXTERNAL_PASSENGER_DISPLAY_SOURCES.contains(source)) {
            EXTERNAL_PASSENGER_DISPLAY_SOURCES.add(source);
        }
    }

    public static void setExternalPassengerDisplaySource(ExternalPassengerDisplaySource source) {
        if (source == null) {
            EXTERNAL_PASSENGER_DISPLAY_SOURCES.clear();
        } else {
            addExternalPassengerDisplaySource(source);
        }
    }

    /** Updates and persists opaque pending-timetable bytes on a running carriage console. */
    public static boolean persistCarriagePendingTimetable(
            TrainSimulationWorld sim, String dimensionId, UUID carriageId, Cell cell, byte[] opaqueBytes) {
        if (sim == null || carriageId == null || cell == null) return false;
        CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
        if (space == null) return false;
        BlockStateData existing = space.getBlock(cell);
        if (!CabServerSessionManager.isDrivingConsoleBlock(existing)) return false;
        ConsoleKey key = ConsoleKey.carriage(dimensionId, carriageId, cell);
        ConsoleCellData updated = SESSIONS.updatePendingTimetable(key, opaqueBytes)
                .orElseGet(() -> existing.payloadAs(ConsoleCellData.class)
                        .orElse(ConsoleCellData.NEUTRAL)
                        .withPendingTimetableOpaque(opaqueBytes));
        if (space.setBlock(cell, existing.withPayload(updated))) {
            NeoForgeHexieServerState.markSavedDirty();
        }
        return true;
    }

    /** Opens or closes all passenger doors across {@code topo} and broadcasts cell patches. */
    public static boolean setConsistPassengerDoorsOpen(
            TrainSimulationWorld sim, ConsistTopology topo, boolean open) {
        return setConsistPassengerDoorsOpen(sim, topo, open, null);
    }

    /**
     * Opens or closes passenger doors across {@code topo} filtered by an optional world-space
     * horizontal direction predicate (e.g. Create station {@code DoorControl::matches}).
     * When {@code open == false}, {@code worldFacingFilter} is ignored so all doors close cleanly.
     */
    public static boolean setConsistPassengerDoorsOpen(
            TrainSimulationWorld sim,
            ConsistTopology topo,
            boolean open,
            java.util.function.Predicate<Direction> worldFacingFilter) {
        if (sim == null || topo == null) return false;
        String openStr = Boolean.toString(open);
        boolean anyChanged = false;
        for (UUID carriageId : topo.orderedCarriages()) {
            CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
            if (space == null) continue;
            Quat carRot = space.worldPose().rotation();
            long baseRev = space.revision();
            for (var entry : List.copyOf(space.cells().entrySet())) {
                BlockStateData st = entry.getValue();
                if (st == null || !st.blockId().isHexie()) continue;
                String p = st.blockId().path();
                if (!p.contains("_psg_door") && !p.contains("_passenger_door")
                        && !p.contains("folding_door") && !"ss7d_door".equals(p)) continue;
                if (!st.properties().containsKey("open")) continue;
                if (open && worldFacingFilter != null) {
                    Face localFacing = BlockStateData.parseHorizontalFace(st.properties().get("facing"));
                    if (localFacing != null) {
                        Direction worldDir = rotateHorizontalFaceToWorld(carRot, localFacing);
                        if (worldDir != null && !worldFacingFilter.test(worldDir)) {
                            continue;
                        }
                    }
                }
                if (!openStr.equals(st.properties().get("open"))) {
                    space.setBlock(entry.getKey(), withDoorOpenState(st, open));
                    anyChanged = true;
                }
            }
            if (space.revision() > baseRev) {
                List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
                NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                        space.spaceId(), baseRev, space.revision(), changes);
            }
        }
        if (anyChanged) {
            NeoForgeHexieServerState.markSavedDirty();
        }
        return anyChanged;
    }

    private static Direction rotateHorizontalFaceToWorld(Quat rot, Face localFace) {
        if (rot == null || localFace == null) return null;
        Vec localVec = switch (localFace) {
            case NORTH -> new Vec(0, 0, -1);
            case SOUTH -> new Vec(0, 0, 1);
            case EAST -> new Vec(1, 0, 0);
            case WEST -> new Vec(-1, 0, 0);
            default -> null;
        };
        if (localVec == null) return null;
        Vec worldVec = rot.rotate(localVec);
        if (!Double.isFinite(worldVec.x()) || !Double.isFinite(worldVec.z())) return null;
        return Direction.getNearest(worldVec.x(), 0.0, worldVec.z());
    }

    public static void clearState() {
        SESSIONS.clearAll();
        MANUAL_INPUTS.clear();
        LAST_BROADCAST_HANDLES.clear();
        LAST_SEEDED_CARRIAGES.clear();
        LAST_BROADCAST_DMI.clear();
        telemetryTickCounter = 0;
    }

    public static void registerNetwork() {
        HexieCore.network().register(PacketDirection.C2S, CabInteractionProtocol.CAPTURE_ACTION_C2S,
                NeoForgeCabBridge::onCaptureAction);
        HexieCore.network().register(PacketDirection.C2S, CabInteractionProtocol.KEYBOARD_STATE_C2S,
                NeoForgeCabBridge::onKeyboardState);

        synchronized (NeoForgeCabBridge.class) {
            if (!lifecycleListenersRegistered) {
                lifecycleListenersRegistered = true;
                NeoForge.EVENT_BUS.addListener(NeoForgeCabBridge::onPlayerLoggedOut);
                NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, NeoForgeCabBridge::onServerStopping);
            }
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            for (var entry : List.copyOf(MANUAL_INPUTS.entrySet())) {
                if (entry.getValue().driver().equals(player.getUUID())) {
                    releaseManualInput(NeoForgeHexieServerState.simulationWorld(), entry.getKey(), entry.getValue());
                }
            }
            List<ReleaseEffect> effects = SESSIONS.onPlayerDisconnect(player.getUUID());
            applyReleaseEffects(NeoForgeHexieServerState.simulationWorld(), player.server, effects);
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        List<ReleaseEffect> effects = SESSIONS.onServerStopping();
        applyReleaseEffects(NeoForgeHexieServerState.simulationWorld(), event.getServer(), effects);
        for (var entry : List.copyOf(MANUAL_INPUTS.entrySet())) {
            releaseManualInput(NeoForgeHexieServerState.simulationWorld(), entry.getKey(), entry.getValue());
        }
        LAST_BROADCAST_HANDLES.clear();
        LAST_SEEDED_CARRIAGES.clear();
        LAST_BROADCAST_DMI.clear();
        telemetryTickCounter = 0;
    }

    private static void onCaptureAction(PacketContext ctx, byte[] payload) {
        if (ctx.senderPlayerId().isEmpty()) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        ServerPlayer player = server.getPlayerList().getPlayer(ctx.senderPlayerId().get());
        if (player == null) return;

        CaptureActionMsg msg = CabInteractionProtocol.CAPTURE_ACTION_CODEC.decode(payload);
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        long nowTick = currentServerTick(server);

        ResolvedContext resolved = resolveTargetAndAuth(
                player, sim, msg.inCarriage(), msg.targetId(), msg.cell());
        ActionPhase phase = msg.actionPhase();
        if (phase != ActionPhase.OPEN && phase != ActionPhase.CLOSE && phase != ActionPhase.EXIT
                && canSeedCarriageConsist(sim, resolved, msg.seated())) {
            seedConsistDesks(sim, resolved.topology());
        }
        ActionResult result = SESSIONS.handleCaptureAction(resolved.auth(), resolved.target(), msg, nowTick);
        if (result.accepted() && resolved.target() != null && phase == ActionPhase.OPERATE) {
            Crh1CabControls.DoorButton doorButton = Crh1CabControls.DoorButton.find(msg.input().controlId());
            if (doorButton != null) {
                toggleCrh1aCabDoors(player, sim, resolved.topology(), resolved.target(), doorButton);
            }
        }
        applyActionResult(ctx, player, server, sim, resolved.topology(), resolved.target(), result,
                phase != ActionPhase.BEGIN);
    }

    private static void onKeyboardState(PacketContext ctx, byte[] payload) {
        if (ctx.senderPlayerId().isEmpty()) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        ServerPlayer player = server.getPlayerList().getPlayer(ctx.senderPlayerId().get());
        if (player == null) return;

        KeyboardStateMsg msg = CabInteractionProtocol.KEYBOARD_STATE_CODEC.decode(payload);
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        long nowTick = currentServerTick(server);

        ResolvedContext resolved = resolveTargetAndAuth(
                player, sim, msg.inCarriage(), msg.targetId(), msg.cell());
        if (canSeedCarriageConsist(sim, resolved, true)) {
            seedConsistDesks(sim, resolved.topology());
        }
        ActionResult result = SESSIONS.handleKeyboardState(resolved.auth(), resolved.target(), msg, nowTick);
        applyActionResult(ctx, player, server, sim, resolved.topology(), resolved.target(), result,
                msg.toggleSimple());
    }

    /**
     * Driven each server tick by {@link willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge}:
     * sweeps timed-out/invalid sessions &amp; drags, evaluates CTCS2-200H multi-cab arbitration,
     * observes Z1 signals, and broadcasts 10 Hz DMI + handle snapshots for moving trains and static benches.
     */
    public static void tickActiveCabs(TrainSimulationWorld sim, boolean hasOnlinePlayers) {
        telemetryTickCounter++;
        boolean broadcast10Hz = hasOnlinePlayers && (telemetryTickCounter % 2 == 0);
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        long nowTick = currentServerTick(server);

        // 1. Validate active capture sessions (alive/spectator/dimension/chunk/seat/reach) & expire idle timeouts.
        List<ReleaseEffect> tickEffects = SESSIONS.tick(nowTick,
                view -> validateActiveSession(server, sim, view));
        applyReleaseEffects(sim, server, tickEffects);

        // 2. Prune disassembled consists from session registry, then evaluate/broadcast all live consists.
        if (sim != null) {
            if (!MANUAL_INPUTS.isEmpty()) {
                MANUAL_INPUTS.keySet().removeIf(id -> sim.consists().consist(id).isEmpty());
            }
            for (UUID trainId : SESSIONS.activeTrainIds()) {
                if (sim.consists().consist(trainId).isEmpty()) {
                    List<ReleaseEffect> removedEffects = SESSIONS.onConsistRemoved(trainId);
                    pruneTrainHandleCache(trainId);
                    applyReleaseEffects(sim, server, removedEffects);
                }
            }
            for (ConsistTopology topo : sim.consists().allConsists()) {
                seedConsistDesks(sim, topo);
            }
            Map<UUID, Double> couplingResets = sim.drainPendingCouplingCabResets();
            if (!couplingResets.isEmpty()) {
                for (Map.Entry<UUID, Double> resetEntry : couplingResets.entrySet()) {
                    UUID coupledTrainId = resetEntry.getKey();
                    MANUAL_INPUTS.remove(coupledTrainId);
                    double minBrake = resetEntry.getValue();
                    sim.consists().consist(coupledTrainId).ifPresent(coupledTopo -> {
                        seedConsistDesks(sim, coupledTopo);
                        List<HandleStateMsg> synced = SESSIONS.applyCouplingControlReset(coupledTrainId, minBrake);
                        if (!synced.isEmpty()) {
                            List<ServerPlayer> recipients = recipientsForTrain(server, sim, coupledTopo);
                            String dim = coupledTopo.dimensionId();
                            for (HandleStateMsg hs : synced) {
                                if (!hs.hasCabKey()) continue;
                                ConsoleKey key = ConsoleKey.carriage(dim, hs.carriageId(), hs.cell());
                                SESSIONS.currentCellData(key).ifPresent(cellData ->
                                        persistCarriageCellData(sim, hs.carriageId(), hs.cell(), cellData));
                                sendHandleStateToRecipients(key, hs, recipients);
                            }
                        }
                        evaluateAndBroadcast(server, sim, coupledTopo, true);
                    });
                }
            }
            for (ConsistTopology topo : sim.consists().allConsists()) {
                if (shouldTickConsistThisTick(topo)) {
                    evaluateAndBroadcast(server, sim, topo, broadcast10Hz);
                }
            }
        }

        // 3. Clean up removed/unloaded static world bench consoles & broadcast 10 Hz speed=0 DMI (ZERO fake physics).
        if (server != null) {
            for (ConsoleKey benchKey : SESSIONS.activeBenchKeys()) {
                ServerLevel lvl = levelForExactDimension(server, benchKey.dimensionId());
                BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(benchKey.cell());
                // P0-6: strictly verify chunk is loaded BEFORE any block/BE read!
                LevelChunk chunk = loadedChunk(lvl, pos);
                if (chunk == null) {
                    List<ReleaseEffect> removed = SESSIONS.onBenchRemoved(benchKey);
                    LAST_BROADCAST_HANDLES.remove(benchKey);
                    applyReleaseEffects(sim, server, removed);
                    continue;
                }
                BlockEntity be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
                if (be != null && be.isRemoved()) {
                    List<ReleaseEffect> removed = SESSIONS.onBenchRemoved(benchKey);
                    LAST_BROADCAST_HANDLES.remove(benchKey);
                    applyReleaseEffects(sim, server, removed);
                    continue;
                }
                BlockStateData stateData = new NeoForgeLevelBlockSpace(lvl).getBlock(benchKey.cell());
                if (!CabServerSessionManager.isDrivingConsoleBlock(stateData)) {
                    List<ReleaseEffect> removed = SESSIONS.onBenchRemoved(benchKey);
                    LAST_BROADCAST_HANDLES.remove(benchKey);
                    applyReleaseEffects(sim, server, removed);
                    continue;
                }
                if (broadcast10Hz) {
                    broadcastStaticBenchDmi(lvl, benchKey);
                }
            }
        }
    }

    private static SessionTickCheck validateActiveSession(
            MinecraftServer server, TrainSimulationWorld sim, ActiveSessionView view) {
        if (server == null || view == null) {
            return SessionTickCheck.invalid();
        }
        ServerPlayer player = server.getPlayerList().getPlayer(view.playerId());
        if (player == null || !player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return SessionTickCheck.invalid();
        }
        ConsoleKey key = view.key();
        String playerDim = player.serverLevel().dimension().location().toString();
        if (!playerDim.equals(key.dimensionId())) {
            return SessionTickCheck.invalid();
        }
        ResolvedContext resolved = resolveTargetAndAuth(
                player, sim, key.inCarriage(), key.targetId(), key.cell());
        if (resolved.target() == null) {
            return SessionTickCheck.invalid();
        }
        return SessionTickCheck.valid(resolved.auth(), resolved.target());
    }

    private static ResolvedContext resolveTargetAndAuth(
            ServerPlayer player,
            TrainSimulationWorld sim,
            boolean inCarriage,
            UUID targetId,
            Cell cell) {
        return inCarriage
                ? resolveCarriageContext(player, sim, targetId, cell)
                : resolveBenchContext(player, targetId, cell);
    }

    private static ResolvedContext resolveCarriageContext(
            ServerPlayer player,
            TrainSimulationWorld sim,
            UUID carriageId,
            Cell cell) {
        ServerLevel level = player.serverLevel();
        String playerDim = level.dimension().location().toString();
        ConsistTopology topo = sim == null ? null : sim.consists().consistOfCarriage(carriageId).orElse(null);
        CarriageBlockSpace space = (sim == null || topo == null)
                ? null : sim.consists().blockSpace(carriageId).orElse(null);
        String runtimeDim = (sim == null || topo == null)
                ? null
                : sim.runtimeState(topo.trainId())
                        .map(TrainSimulationWorld.ConsistState::dimensionId)
                        .orElse(topo.dimensionId());
        boolean sameDim = topo != null
                && playerDim.equals(topo.dimensionId())
                && playerDim.equals(runtimeDim);
        long token = space != null ? carriageInstanceToken(space) : 0L;
        ConsoleTarget target = (topo != null && space != null)
                ? ConsoleTarget.fromCarriage(topo, space, carriageId, cell, token).orElse(null)
                : null;

        boolean seatedOnTarget = false;
        UUID seatedTrainId = null;
        UUID seatedCarriageId = null;
        Cell seatedConsoleCell = null;
        Entity vehicle = player.getVehicle();
        if (vehicle instanceof HexieSeatEntity seat && !seat.isRemoved() && seat.isCabSeat()) {
            Optional<UUID> seatCar = seat.cabCarriageId();
            Cell seatConsole = NeoForgeLevelBlockSpace.toCell(seat.cabConsolePos());
            if (seatCar.isPresent() && seatCar.get().equals(carriageId) && seatConsole.equals(cell)) {
                seatedOnTarget = true;
                seatedCarriageId = seatCar.get();
                seatedTrainId = seat.cabTrainId().orElse(topo != null ? topo.trainId() : null);
                seatedConsoleCell = seatConsole;
            }
        }

        double maxReach = Math.max(player.blockInteractionRange(), ControlSurface.DEFAULT_REACH)
                + CARRIAGE_REACH_MARGIN
                + (topo != null ? Math.min(MAX_CARRIAGE_SPEED_REACH_BONUS, Math.abs(topo.speedMps()) * 0.1) : 0.0);
        double distSq = Double.POSITIVE_INFINITY;
        boolean mayInteract = false;
        if (space != null && target != null) {
            Pose pose = space.worldPose();
            Vec3 eye = player.getEyePosition();
            Quat q = pose.rotation();
            Vec localEye = new Quat(-q.x(), -q.y(), -q.z(), q.w())
                    .rotate(new Vec(eye.x, eye.y, eye.z).subtract(pose.position()));
            distSq = distanceSqToConsoleBounds(localEye, cell, target.kind(), target.facing());

            Vec consoleCenterLocal = new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
            Vec worldCenter = pose.position().add(pose.rotation().rotate(consoleCenterLocal));
            if (sameDim && isFiniteVec(worldCenter)) {
                BlockPos worldPos = BlockPos.containing(worldCenter.x(), worldCenter.y(), worldCenter.z());
                mayInteract = level.isInWorldBounds(worldPos)
                        && level.mayInteract(player, worldPos)
                        && (seatedOnTarget || !isAnotherPlayerSeatedOnCarriageConsole(level, carriageId, cell, player.getUUID()));
            }
        }

        PlayerAuthContext auth = new PlayerAuthContext(
                player.getUUID(),
                player.isAlive() && !player.isRemoved(),
                player.isSpectator(),
                player.mayBuild(),
                space != null,
                mayInteract,
                sameDim,
                playerDim,
                distSq,
                maxReach * maxReach,
                seatedOnTarget,
                seatedTrainId,
                seatedCarriageId,
                seatedConsoleCell,
                token);
        return new ResolvedContext(topo, target, auth);
    }

    private static ResolvedContext resolveBenchContext(
            ServerPlayer player,
            UUID targetId,
            Cell cell) {
        ServerLevel level = player.serverLevel();
        String playerDim = level.dimension().location().toString();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);

        // P0-6: validate chunk is loaded BEFORE any block state or block entity read!
        LevelChunk chunk = loadedChunk(level, pos);
        boolean chunkLoaded = chunk != null;

        boolean seatedOnTarget = false;
        UUID seatedTrainId = null;
        Cell seatedConsoleCell = null;
        UUID seatedSeatUuid = null;
        Entity vehicle = player.getVehicle();
        if (vehicle instanceof HexieSeatEntity seat
                && !seat.isRemoved()
                && seat.isCabSeat()
                && seat.cabCarriageId().isEmpty()
                && seat.attachedCarriageId().isEmpty()) {
            Cell seatConsole = NeoForgeLevelBlockSpace.toCell(seat.cabConsolePos());
            if (seatConsole.equals(cell) && isSeatDiscoveryLoaded(level, seat, pos)) {
                seatedOnTarget = true;
                seatedSeatUuid = seat.getUUID();
                seatedTrainId = ConsoleKey.benchTrainId(playerDim, seatConsole);
                seatedConsoleCell = seatConsole;
            }
        }

        ConsoleTarget target = null;
        long token = 0L;
        if (chunkLoaded) {
            BlockEntity be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
            if (be == null || !be.isRemoved()) {
                BlockSpace worldSpace = new NeoForgeLevelBlockSpace(level);
                UUID benchTrainId = ConsoleKey.benchTrainId(playerDim, cell);
                if (isValidBenchTargetId(player.getUUID(), targetId, worldSpace.spaceId(), benchTrainId, seatedSeatUuid)) {
                    BlockStateData stateData = worldSpace.getBlock(cell);
                    token = benchInstanceToken(chunk, be);
                    target = ConsoleTarget.fromBench(playerDim, targetId, cell, stateData, token).orElse(null);
                }
            }
        }

        double maxReach = Math.max(player.blockInteractionRange(), ControlSurface.DEFAULT_REACH) + STATIC_REACH_MARGIN;
        double distSq = Double.POSITIVE_INFINITY;
        boolean mayInteract = false;
        if (chunkLoaded && target != null) {
            Vec3 eye = player.getEyePosition();
            distSq = distanceSqToConsoleBounds(new Vec(eye.x, eye.y, eye.z), cell, target.kind(), target.facing());
            mayInteract = level.mayInteract(player, pos)
                    && (seatedOnTarget || !isAnotherPlayerSeatedOnStaticBench(level, pos, player.getUUID()));
        }

        PlayerAuthContext auth = new PlayerAuthContext(
                player.getUUID(),
                player.isAlive() && !player.isRemoved(),
                player.isSpectator(),
                player.mayBuild(),
                chunkLoaded,
                mayInteract,
                true,
                playerDim,
                distSq,
                maxReach * maxReach,
                seatedOnTarget,
                seatedTrainId,
                null,
                seatedConsoleCell,
                token);
        return new ResolvedContext(null, target, auth);
    }

    private static void applyActionResult(
            PacketContext ctx,
            ServerPlayer player,
            MinecraftServer server,
            TrainSimulationWorld sim,
            ConsistTopology topology,
            ConsoleTarget target,
            ActionResult result,
            boolean broadcastDmiNow) {
        if (result == null) return;

        // 1. Apply any side-effect releases (skipping packets already carried directly on result to prevent duplicates).
        Set<UUID> trainsToReevaluate = new HashSet<>();
        for (ReleaseEffect effect : result.releaseEffects()) {
            persistEffectCellData(sim, server, effect);
            if (effect.revocationPacket() != null && !effect.revocationPacket().equals(result.captureResult())) {
                HexieCore.network().sendToPlayer(effect.playerId(), CabInteractionProtocol.CAPTURE_RESULT_S2C,
                        CabInteractionProtocol.CAPTURE_RESULT_CODEC.encode(effect.revocationPacket()));
            }
            if (effect.handleStatePacket() != null && !result.handleStateBroadcasts().contains(effect.handleStatePacket())) {
                sendHandleStateToAoi(server, sim, effect.key(), effect.trainId(), effect.handleStatePacket());
            }
            propagateReleaseSiblingHandles(server, sim, effect);
            if (effect.shouldDismount() && !effect.playerId().equals(player.getUUID())) {
                dismountIfInCabSeat(server, effect.playerId());
            }
            if (effect.key().inCarriage()) {
                trainsToReevaluate.add(effect.trainId());
            }
        }

        // 2. Reply CaptureResultMsg (always non-null for OPEN, carrying authoritative server simple flag).
        if (result.captureResult() != null) {
            ctx.reply(CabInteractionProtocol.CAPTURE_RESULT_S2C,
                    CabInteractionProtocol.CAPTURE_RESULT_CODEC.encode(result.captureResult()));
        }

        // 3. Deliver localized mode-switch or shunting-blocked action-bar notice.
        if (result.actionBarNotice() != null) {
            player.displayClientMessage(toComponent(result.actionBarNotice()), true);
        }

        // 4. Persist updated ConsoleCellData on operated target.
        if (target != null && result.updatedCellData() != null) {
            if (target.key().inCarriage()) {
                persistCarriageCellData(sim, target.key().targetId(), target.key().cell(), result.updatedCellData());
            } else {
                persistBenchCellData(server, target.key().dimensionId(), target.key().cell(), result.updatedCellData());
            }
        }

        // 5. Broadcast authoritative HandleStateMsg (carrying authoritative server simple flag) & persist sibling cabs.
        if (!result.handleStateBroadcasts().isEmpty()) {
            List<ServerPlayer> cachedRecipients = null;
            boolean hasCachedRecipients = false;
            if (target != null) {
                if (target.key().inCarriage() && topology != null) {
                    cachedRecipients = recipientsForTrain(server, sim, topology);
                    hasCachedRecipients = true;
                } else if (!target.key().inCarriage()) {
                    cachedRecipients = recipientsForBench(
                            levelForExactDimension(server, target.key().dimensionId()), target.key());
                    hasCachedRecipients = true;
                }
            }
            for (HandleStateMsg hs : result.handleStateBroadcasts()) {
                if (hasCachedRecipients) {
                    ConsoleKey hsKey = (target.key().inCarriage() && hs.hasCabKey())
                            ? ConsoleKey.carriage(target.key().dimensionId(), hs.carriageId(), hs.cell())
                            : target.key();
                    sendHandleStateToRecipients(hsKey, hs, cachedRecipients);
                } else {
                    ConsoleKey fallbackKey = target != null
                            ? ((target.key().inCarriage() && hs.hasCabKey())
                                    ? ConsoleKey.carriage(target.key().dimensionId(), hs.carriageId(), hs.cell())
                                    : target.key())
                            : findEffectKeyForHandleState(result.releaseEffects(), hs);
                    if (fallbackKey != null) {
                        sendHandleStateToAoi(server, sim, fallbackKey, hs.trainId(), hs);
                    }
                }
                if (target != null && target.key().inCarriage() && hs.hasCabKey()
                        && (!hs.carriageId().equals(target.key().targetId()) || !hs.cell().equals(target.key().cell()))) {
                    ConsoleKey siblingKey = ConsoleKey.carriage(target.key().dimensionId(), hs.carriageId(), hs.cell());
                    SESSIONS.currentCellData(siblingKey).ifPresent(cellData ->
                            persistCarriageCellData(sim, hs.carriageId(), hs.cell(), cellData));
                }
            }
        }

        // 6. Explicit EXIT dismount (verbatim CabBlockInteract.endCapture).
        if (result.shouldDismount() && player.getVehicle() instanceof HexieSeatEntity) {
            player.stopRiding();
        }

        // 7. Re-evaluate affected moving consists or send speed=0 static bench DMI.
        if (target != null && target.key().inCarriage() && sim != null && topology != null) {
            if (result.accepted()) {
                seedConsistDesks(sim, topology);
                trainsToReevaluate.remove(topology.trainId());
                evaluateAndBroadcast(server, sim, topology, broadcastDmiNow);
            } else if (trainsToReevaluate.remove(topology.trainId())) {
                evaluateAndBroadcast(server, sim, topology, true);
            }
        } else if (target != null && !target.key().inCarriage() && result.accepted()) {
            sendStaticBenchDmi(player.getUUID(), target.trainId(), target.key());
        }

        if (sim != null && !trainsToReevaluate.isEmpty()) {
            for (UUID trainId : trainsToReevaluate) {
                sim.consists().consist(trainId).ifPresent(topo -> evaluateAndBroadcast(server, sim, topo, true));
            }
        }
    }

    private static void applyReleaseEffects(
            TrainSimulationWorld sim, MinecraftServer server, List<ReleaseEffect> effects) {
        if (effects == null || effects.isEmpty()) return;
        Set<UUID> affectedTrains = new HashSet<>();
        for (ReleaseEffect effect : effects) {
            persistEffectCellData(sim, server, effect);
            if (effect.revocationPacket() != null) {
                HexieCore.network().sendToPlayer(effect.playerId(), CabInteractionProtocol.CAPTURE_RESULT_S2C,
                        CabInteractionProtocol.CAPTURE_RESULT_CODEC.encode(effect.revocationPacket()));
            }
            if (effect.handleStatePacket() != null) {
                sendHandleStateToAoi(server, sim, effect.key(), effect.trainId(), effect.handleStatePacket());
            }
            propagateReleaseSiblingHandles(server, sim, effect);
            if (effect.shouldDismount()) {
                dismountIfInCabSeat(server, effect.playerId());
            }
            if (effect.key().inCarriage()) {
                affectedTrains.add(effect.trainId());
            }
        }
        if (sim != null && !affectedTrains.isEmpty()) {
            for (UUID trainId : affectedTrains) {
                sim.consists().consist(trainId).ifPresent(topo -> evaluateAndBroadcast(server, sim, topo, true));
            }
        }
    }

    private static void propagateReleaseSiblingHandles(
            MinecraftServer server, TrainSimulationWorld sim, ReleaseEffect effect) {
        if (effect == null || !effect.key().inCarriage() || effect.siblingHandleStates().isEmpty()) {
            return;
        }
        String dim = effect.key().dimensionId();
        for (HandleStateMsg siblingHs : effect.siblingHandleStates()) {
            if (!siblingHs.hasCabKey()) continue;
            ConsoleKey siblingKey = ConsoleKey.carriage(dim, siblingHs.carriageId(), siblingHs.cell());
            SESSIONS.currentCellData(siblingKey).ifPresent(cellData ->
                    persistCarriageCellData(sim, siblingHs.carriageId(), siblingHs.cell(), cellData));
            sendHandleStateToAoi(server, sim, siblingKey, siblingHs.trainId(), siblingHs);
        }
    }

    private static void persistEffectCellData(TrainSimulationWorld sim, MinecraftServer server, ReleaseEffect effect) {
        if (effect.updatedCellData() == null) return;
        if (effect.key().inCarriage()) {
            persistCarriageCellData(sim, effect.key().targetId(), effect.key().cell(), effect.updatedCellData());
        } else {
            persistBenchCellData(server, effect.key().dimensionId(), effect.key().cell(), effect.updatedCellData());
        }
    }

    private static void persistCarriageCellData(
            TrainSimulationWorld sim, UUID carriageId, Cell cell, ConsoleCellData cellData) {
        if (sim == null || carriageId == null || cell == null || cellData == null) return;
        sim.consists().blockSpace(carriageId).ifPresent(space -> {
            BlockStateData existing = space.getBlock(cell);
            if (CabServerSessionManager.isDrivingConsoleBlock(existing)) {
                if (space.setBlock(cell, existing.withPayload(cellData))) {
                    NeoForgeHexieServerState.markSavedDirty();
                }
            }
        });
    }

    private static void persistBenchCellData(
            MinecraftServer server, String dimensionId, Cell cell, ConsoleCellData cellData) {
        if (server == null || dimensionId == null || cell == null || cellData == null) return;
        ServerLevel level = levelForExactDimension(server, dimensionId);
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        // P0-6: strictly verify chunk is loaded BEFORE any block/BE read or write!
        LevelChunk chunk = loadedChunk(level, pos);
        if (chunk == null) return;
        BlockEntity be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        if (be != null && be.isRemoved()) return;
        BlockSpace worldSpace = new NeoForgeLevelBlockSpace(level);
        BlockStateData existing = worldSpace.getBlock(cell);
        if (CabServerSessionManager.isDrivingConsoleBlock(existing)) {
            BlockStateData updated = existing.withPayload(cellData);
            if (!updated.equals(existing)) {
                worldSpace.setBlock(cell, updated);
            }
        }
    }

    private static boolean canSeedCarriageConsist(
            TrainSimulationWorld sim, ResolvedContext resolved, boolean seatedRequest) {
        if (sim == null || resolved == null || resolved.topology() == null || resolved.target() == null) {
            return false;
        }
        PlayerAuthContext auth = resolved.auth();
        if (!auth.basicAuthorized()) {
            return false;
        }
        return seatedRequest
                ? auth.matchesSeatedTarget(resolved.target().key())
                : (auth.mayBuild() && auth.withinReachAndPermitted());
    }

    private static boolean shouldTickConsistThisTick(ConsistTopology topo) {
        if (MANUAL_INPUTS.containsKey(topo.trainId())) return true;
        if (Math.abs(topo.speedMps()) > 1e-5) {
            return true;
        }
        if (SESSIONS.stationStopState(topo.trainId()).waitingForDeparture()) {
            return true;
        }
        for (TrainControlInput.DeskInput di : SESSIONS.deskInputsForTrain(topo.trainId())) {
            if (di.state().enabled()) {
                return true;
            }
        }
        // Stationary, non-departing consist with no enabled driving desk: poll external dispatch at 2 Hz
        // (still wakes immediately on any player cab action via applyActionResult).
        return (telemetryTickCounter % 10) == 0;
    }

    private static void seedConsistDesks(TrainSimulationWorld sim, ConsistTopology topo) {
        if (sim == null || topo == null) return;
        UUID trainId = topo.trainId();
        long topoRev = topo.revision();
        for (UUID carriageId : topo.orderedCarriages()) {
            CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
            if (space == null) continue;
            long spaceRev = space.revision();
            SeedStamp prev = LAST_SEEDED_CARRIAGES.get(carriageId);
            if (prev != null && prev.topoRevision() == topoRev && prev.spaceRevision() == spaceRev && prev.trainId().equals(trainId)) {
                continue;
            }
            SeedStamp stamp = new SeedStamp(trainId, topoRev, spaceRev);
            long token = carriageInstanceToken(space);
            for (var entry : space.cells().entrySet()) {
                if (CabServerSessionManager.isDrivingConsoleBlock(entry.getValue())) {
                    ConsoleTarget.fromCarriage(topo, space, carriageId, entry.getKey(), token)
                            .ifPresent(t -> SESSIONS.seedCarriageDesk(t, null));
                }
            }
            LAST_SEEDED_CARRIAGES.put(carriageId, stamp);
        }
    }

    private static void evaluateAndBroadcast(
            MinecraftServer server, TrainSimulationWorld sim, ConsistTopology topo, boolean broadcastDmi) {
        List<TrainControlInput.DeskInput> deskInputs = SESSIONS.deskInputsForTrain(topo.trainId());
        ManualCabInput manual = MANUAL_INPUTS.get(topo.trainId());
        if (manual != null) {
            if (topo.derailState().isDerailed() || SESSIONS.activeSession(manual.driver()).isPresent()
                    || !ManualCabInput.available(deskInputs)) {
                MANUAL_INPUTS.remove(topo.trainId());
                if (deskInputs.isEmpty()) sim.consists().setCommand(topo.trainId(), TrainCommand.NEUTRAL);
                manual = null;
            } else {
                deskInputs = new ArrayList<>(deskInputs);
                deskInputs.add(manual.desk());
            }
        }
        StationStopControl.State stop = SESSIONS.stationStopState(topo.trainId());
        double liveSpeed = topo.speedMps();
        int activeDir = Math.abs(liveSpeed) > 1e-5
                ? (liveSpeed > 0.0 ? 1 : -1)
                : manual != null ? manual.travelDirection() : SESSIONS.activeTravelDirectionForTrain(topo.trainId());
        sim.setManualSteer(topo.trainId(), manual != null
                ? manual.steering() : SESSIONS.activeManualSteerForTrain(topo.trainId()));

        ExternalDispatchFeed.RouteObservation routeObs = observeRoute(sim, topo, activeDir);
        if (deskInputs.isEmpty()) {
            // Support unmanned / external-conductor automated consists (e.g. Create Blaze Burner schedule
            // on a consist with no HeXie driving console) via shared AutomaticTrainControl.
            if (routeObs != null && (routeObs.navigating() || routeObs.waypointTransition() || stop.waitingForDeparture())) {
                StationStopControl stopControl = new StationStopControl();
                stopControl.restore(stop);
                if (routeObs.stationObservation() != null) {
                    stopControl.observeStop(liveSpeed, routeObs.stationObservation());
                    stopControl.observeDistance(routeObs.stationObservation().distanceM());
                }
                stopControl.observeDeparture(routeObs.departurePermitted());
                StationStopControl.State nextStop = stopControl.state();
                SESSIONS.setStationStopState(topo.trainId(), nextStop);

                var displayRoute = routeObs.toDisplayRoute(nextStop);
                var limits = willow.train.hexie.traincontrol.cab.TrainControlLimits.fromCapabilities(
                        topo.readings().capabilities());
                double serviceDecel = willow.train.hexie.traincontrol.cab.TrainControl.serviceDeceleration(
                        topo.readings().capabilities(),
                        willow.train.hexie.traincontrol.cab.TrainControl.Source.CREATE_AUTOMATIC);
                int autoDir = Math.abs(routeObs.navigationDirection()) == 1 ? routeObs.navigationDirection() : activeDir;
                var target = willow.train.hexie.traincontrol.cab.AutomaticTrainControl.fromRoute(
                        displayRoute, autoDir, routeObs.navigating(), routeObs.waypointTransition(), liveSpeed, limits);
                var cmd = willow.train.hexie.traincontrol.cab.AutomaticTrainControl.update(
                        willow.train.hexie.traincontrol.cab.TrainControl.Source.CREATE_AUTOMATIC,
                        liveSpeed, target, serviceDecel, nextStop);
                if (topo.derailState().isDerailed() || (!routeObs.tractionPowerAvailable() && cmd.throttle() != 0.0)) {
                    cmd = new TrainCommand(0.0, cmd.brake());
                }
                sim.consists().setCommand(topo.trainId(), cmd);
            }
            return;
        }

        TrainControlSystem tcs = HexieCore.trainControls()
                .find(Ctcs2TrainControlSystem.ID)
                .orElse(Ctcs2TrainControlSystem.INSTANCE);
        TrainControlInput input = new TrainControlInput(
                topo.trainId(), topo, topo.readings(), deskInputs, routeObs, stop, 0.05);
        TrainControlOutput out = tcs.tick(input);
        SESSIONS.setStationStopState(topo.trainId(), out.nextStationStop());
        sim.consists().setCommand(topo.trainId(), out.command());

        if (broadcastDmi) {
            List<ServerPlayer> recipients = recipientsForTrain(server, sim, topo);
            if (!recipients.isEmpty()) {
                String originName = "";
                String destName = "";
                for (ExternalPassengerDisplaySource pisSrc : EXTERNAL_PASSENGER_DISPLAY_SOURCES) {
                    var ep = pisSrc.read(topo.trainId());
                    if (ep.isPresent()) {
                        originName = ep.get().origin();
                        destName = ep.get().destination();
                        break;
                    }
                }
                DmiSnapshotMsg snap = DmiSnapshotMsg.fromDisplayState(
                        topo.trainId(), out.displayState(), originName, destName);
                boolean keepalive = (telemetryTickCounter % HANDLE_KEEPALIVE_TICKS) == 0;
                DmiSnapshotMsg prevDmi = LAST_BROADCAST_DMI.get(topo.trainId());
                if (keepalive || !snap.equals(prevDmi)) {
                    LAST_BROADCAST_DMI.put(topo.trainId(), snap);
                    byte[] dmiBytes = CabInteractionProtocol.DMI_SNAPSHOT_CODEC.encode(snap);
                    for (ServerPlayer sp : recipients) {
                        HexieCore.network().sendToPlayer(sp.getUUID(), CabInteractionProtocol.DMI_STATE_S2C, dmiBytes);
                    }
                }

                String dim = topo.dimensionId();
                for (HandleStateMsg hsMsg : SESSIONS.handleStatesForTrain(topo.trainId())) {
                    ConsoleKey key = ConsoleKey.carriage(dim, hsMsg.carriageId(), hsMsg.cell());
                    HandleStateMsg prev = LAST_BROADCAST_HANDLES.get(key);
                    if (keepalive || !hsMsg.equals(prev)) {
                        sendHandleStateToRecipients(key, hsMsg, recipients);
                    }
                }
            }
        }
    }

    private static List<ServerPlayer> recipientsForTrain(
            MinecraftServer server, TrainSimulationWorld sim, ConsistTopology topo) {
        if (server == null || topo == null) return List.of();
        UUID trainId = topo.trainId();
        String trainDim = sim != null
                ? sim.runtimeState(trainId)
                        .map(TrainSimulationWorld.ConsistState::dimensionId)
                        .orElse(topo.dimensionId())
                : topo.dimensionId();
        List<Vec> carriagePositions = new ArrayList<>();
        if (sim != null) {
            for (UUID cid : topo.orderedCarriages()) {
                sim.consists().blockSpace(cid)
                        .map(CarriageBlockSpace::worldPose)
                        .map(Pose::position)
                        .filter(NeoForgeCabBridge::isFiniteVec)
                        .ifPresent(carriagePositions::add);
            }
        }

        List<ServerPlayer> recipients = new ArrayList<>();
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp == null) continue;
            boolean inSession = SESSIONS.activeSession(sp.getUUID())
                    .map(s -> trainId.equals(s.trainId()))
                    .orElse(false);
            if (inSession) {
                recipients.add(sp);
                continue;
            }
            boolean attachedToTrain = ServerCarriagePlayerManager.attachedCarriageId(sp.getUUID())
                    .map(topo::containsCarriage)
                    .orElse(false);
            if (attachedToTrain) {
                recipients.add(sp);
                continue;
            }
            if (sp.getVehicle() instanceof HexieSeatEntity seat && !seat.isRemoved()
                    && (seat.cabTrainId().map(trainId::equals).orElse(false)
                            || seat.attachedCarriageId().map(topo::containsCarriage).orElse(false))) {
                recipients.add(sp);
                continue;
            }
            if (!carriagePositions.isEmpty()
                    && sp.serverLevel().dimension().location().toString().equals(trainDim)) {
                Vec3 pPos = sp.position();
                for (Vec carPos : carriagePositions) {
                    if (pPos.distanceToSqr(carPos.x(), carPos.y(), carPos.z()) <= TRAIN_CAB_AOI_RADIUS_SQ) {
                        recipients.add(sp);
                        break;
                    }
                }
            }
        }
        return recipients;
    }

    private static List<ServerPlayer> recipientsForBench(ServerLevel level, ConsoleKey benchKey) {
        if (level == null || benchKey == null) return List.of();
        double cx = benchKey.cell().x() + 0.5;
        double cy = benchKey.cell().y() + 0.5;
        double cz = benchKey.cell().z() + 0.5;
        List<ServerPlayer> recipients = new ArrayList<>();
        for (ServerPlayer sp : level.players()) {
            boolean capturingBench = SESSIONS.activeSession(sp.getUUID())
                    .map(s -> benchKey.equals(s.key()))
                    .orElse(false);
            if (capturingBench || sp.position().distanceToSqr(cx, cy, cz) <= BENCH_DMI_RADIUS_SQ) {
                recipients.add(sp);
            }
        }
        return recipients;
    }

    private static void sendHandleStateToAoi(
            MinecraftServer server, TrainSimulationWorld sim, ConsoleKey key, UUID trainId, HandleStateMsg hs) {
        if (hs == null || key == null) return;
        List<ServerPlayer> recipients;
        if (key.inCarriage()) {
            ConsistTopology topo = (sim != null && trainId != null)
                    ? sim.consists().consist(trainId).orElse(null)
                    : null;
            recipients = topo != null ? recipientsForTrain(server, sim, topo) : List.of();
        } else {
            recipients = recipientsForBench(levelForExactDimension(server, key.dimensionId()), key);
        }
        sendHandleStateToRecipients(key, hs, recipients);
    }

    private static void sendHandleStateToRecipients(
            ConsoleKey key, HandleStateMsg hs, List<ServerPlayer> recipients) {
        if (hs == null) return;
        if (key != null) {
            LAST_BROADCAST_HANDLES.put(key, hs);
        }
        if (recipients == null || recipients.isEmpty()) return;
        byte[] encoded = CabInteractionProtocol.HANDLE_STATE_CODEC.encode(hs);
        for (ServerPlayer sp : recipients) {
            HexieCore.network().sendToPlayer(sp.getUUID(), CabInteractionProtocol.HANDLE_STATE_S2C, encoded);
        }
    }

    private static ConsoleKey findEffectKeyForHandleState(List<ReleaseEffect> effects, HandleStateMsg hs) {
        if (effects == null || hs == null) return null;
        for (ReleaseEffect effect : effects) {
            if (hs.equals(effect.handleStatePacket())) {
                return effect.key();
            }
        }
        return null;
    }

    private static void pruneTrainHandleCache(UUID trainId) {
        if (trainId == null) return;
        LAST_BROADCAST_HANDLES.entrySet().removeIf(
                e -> e.getKey().inCarriage() && trainId.equals(e.getValue().trainId()));
        LAST_SEEDED_CARRIAGES.entrySet().removeIf(e -> trainId.equals(e.getValue().trainId()));
        LAST_BROADCAST_DMI.remove(trainId);
    }

    private static void broadcastStaticBenchDmi(ServerLevel level, ConsoleKey benchKey) {
        List<ServerPlayer> recipients = recipientsForBench(level, benchKey);
        if (recipients.isEmpty()) return;
        UUID benchTrainId = ConsoleKey.benchTrainId(benchKey.dimensionId(), benchKey.cell());
        DmiSnapshotMsg snap = DmiSnapshotMsg.fromDisplayState(
                benchTrainId, SESSIONS.benchDisplayState(benchKey));
        byte[] encoded = CabInteractionProtocol.DMI_SNAPSHOT_CODEC.encode(snap);
        for (ServerPlayer sp : recipients) {
            HexieCore.network().sendToPlayer(sp.getUUID(), CabInteractionProtocol.DMI_STATE_S2C, encoded);
        }
    }

    private static void sendStaticBenchDmi(UUID playerId, UUID benchTrainId, ConsoleKey benchKey) {
        DmiSnapshotMsg snap = DmiSnapshotMsg.fromDisplayState(
                benchTrainId, SESSIONS.benchDisplayState(benchKey));
        HexieCore.network().sendToPlayer(playerId, CabInteractionProtocol.DMI_STATE_S2C,
                CabInteractionProtocol.DMI_SNAPSHOT_CODEC.encode(snap));
    }

    private static ExternalDispatchFeed.RouteObservation observeRoute(
            TrainSimulationWorld sim, ConsistTopology topo, int cabDir) {
        for (ExternalDispatchFeed override : EXTERNAL_DISPATCH_FEEDS) {
            ExternalDispatchFeed.RouteObservation ext = override.observe(topo.trainId(), cabDir);
            if (ext != null) return ext;
        }
        var stateOpt = sim.runtimeState(topo.trainId());
        if (stateOpt.isEmpty()) return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;
        TrainSimulationWorld.ConsistState st = stateOpt.get();
        RouteBinding binding = st.routeBinding();
        if (binding == null) return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;

        double headM = st.headDistanceM(cabDir);
        if (!Double.isFinite(headM)) return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;

        List<Z1SignalRouteObserver.OccupiedTrackPoint> occupied = new ArrayList<>();
        for (TrainSimulationWorld.ConsistState other : sim.allRuntimeStates()) {
            if (other.trainId().equals(topo.trainId())) continue;
            if (!other.dimensionId().equals(st.dimensionId()) || other.routeBinding() == null) continue;
            for (var bp : other.runtime().placement().bogeyPositions().values()) {
                var ep = other.routeBinding().locateEdge(bp.distance());
                occupied.add(new Z1SignalRouteObserver.OccupiedTrackPoint(ep.edgeId(), ep.edgeArcLengthM()));
            }
        }

        // Verbatim H:\hexie TrainDisplayReadings / Ctcs2DmiLayout: unsupplied trainNo & clock remain empty.
        return Z1SignalRouteObserver.observePrecise(
                binding.network(), binding.route(), binding.edges(),
                headM, st.lastSpeedMps(), cabDir, occupied, "", "");
    }

    private static void dismountIfInCabSeat(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return;
        ServerPlayer sp = server.getPlayerList().getPlayer(playerId);
        if (sp != null && sp.getVehicle() instanceof HexieSeatEntity) {
            sp.stopRiding();
        }
    }

    private static LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) {
            return null;
        }
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static boolean isSeatDiscoveryLoaded(ServerLevel level, HexieSeatEntity seat, BlockPos consolePos) {
        if (loadedChunk(level, consolePos) == null) {
            return false;
        }
        BlockPos seatPos = seat.blockPosition();
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if (loadedChunk(level, seatPos.relative(dir)) == null) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidBenchTargetId(
            UUID playerId, UUID targetId, UUID worldSpaceId, UUID benchTrainId, UUID seatedSeatUuid) {
        if (targetId == null) return false;
        if (CabCaptureController.NO_CARRIAGE.equals(targetId)
                || targetId.equals(worldSpaceId)
                || targetId.equals(benchTrainId)
                || (seatedSeatUuid != null && targetId.equals(seatedSeatUuid))) {
            return true;
        }
        return SESSIONS.activeSession(playerId)
                .map(s -> !s.key().inCarriage() && targetId.equals(s.key().targetId()))
                .orElse(false);
    }

    private static boolean isAnotherPlayerSeatedOnStaticBench(
            ServerLevel level, BlockPos consolePos, UUID actingPlayerId) {
        for (ServerPlayer other : level.players()) {
            if (other.getUUID().equals(actingPlayerId) || !other.isAlive() || other.isSpectator()) continue;
            if (other.getVehicle() instanceof HexieSeatEntity seat
                    && !seat.isRemoved()
                    && seat.isCabSeat()
                    && seat.cabCarriageId().isEmpty()
                    && seat.attachedCarriageId().isEmpty()
                    && consolePos.equals(seat.cabConsolePos())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAnotherPlayerSeatedOnCarriageConsole(
            ServerLevel level, UUID carriageId, Cell consoleCell, UUID actingPlayerId) {
        for (ServerPlayer other : level.players()) {
            if (other.getUUID().equals(actingPlayerId) || !other.isAlive() || other.isSpectator()) continue;
            if (other.getVehicle() instanceof HexieSeatEntity seat
                    && !seat.isRemoved()
                    && seat.isCabSeat()
                    && seat.cabCarriageId().map(carriageId::equals).orElse(false)
                    && consoleCell.equals(NeoForgeLevelBlockSpace.toCell(seat.cabConsolePos()))) {
                return true;
            }
        }
        return false;
    }

    private static double distanceSqToConsoleBounds(Vec eye, Cell cell, ConsoleKind kind, Face facing) {
        if (eye == null || cell == null || !isFiniteVec(eye)) {
            return Double.POSITIVE_INFINITY;
        }
        AABB local = kind != null ? CabControlLayouts.controlBounds(kind, facing) : null;
        double minX = cell.x() + (local != null ? local.minX() : 0.0);
        double minY = cell.y() + (local != null ? local.minY() : 0.0);
        double minZ = cell.z() + (local != null ? local.minZ() : 0.0);
        double maxX = cell.x() + (local != null ? local.maxX() : 1.0);
        double maxY = cell.y() + (local != null ? local.maxY() : 1.0);
        double maxZ = cell.z() + (local != null ? local.maxZ() : 1.0);
        double dx = eye.x() < minX ? minX - eye.x() : (eye.x() > maxX ? eye.x() - maxX : 0.0);
        double dy = eye.y() < minY ? minY - eye.y() : (eye.y() > maxY ? eye.y() - maxY : 0.0);
        double dz = eye.z() < minZ ? minZ - eye.z() : (eye.z() > maxZ ? eye.z() - maxZ : 0.0);
        return dx * dx + dy * dy + dz * dz;
    }

    private static long benchInstanceToken(LevelChunk chunk, BlockEntity be) {
        long chunkId = (long) System.identityHashCode(chunk) & 0xFFFFFFFFL;
        long beId = be == null ? 0L : ((long) System.identityHashCode(be) & 0xFFFFFFFFL);
        long token = (chunkId << 32) | beId;
        return token == 0L ? 1L : token;
    }

    private static long carriageInstanceToken(CarriageBlockSpace space) {
        long token = (long) System.identityHashCode(space) & 0xFFFFFFFFL;
        return token == 0L ? 1L : token;
    }

    private static ServerLevel levelForExactDimension(MinecraftServer server, String dimensionId) {
        if (server == null || dimensionId == null || dimensionId.isBlank()) return null;
        ResourceLocation loc = ResourceLocation.tryParse(dimensionId);
        if (loc == null) return null;
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, loc);
        return server.getLevel(key);
    }

    private static long currentServerTick(MinecraftServer server) {
        Optional<WorldHost> host = HexieCore.worldHost();
        if (host.isPresent()) {
            return host.get().serverGameTick();
        }
        if (server == null) return 0L;
        ServerLevel overworld = server.overworld();
        return overworld != null ? overworld.getGameTime() : server.getTickCount();
    }

    private static void toggleCrh1aCabDoors(
            ServerPlayer player,
            TrainSimulationWorld sim,
            ConsistTopology topology,
            ConsoleTarget target,
            Crh1CabControls.DoorButton button) {
        if (player == null || !player.isAlive() || player.isSpectator() || !player.mayBuild()
                || target == null || target.kind() != ConsoleKind.CRH1A) {
            return;
        }
        Face sourceSide = button.doorSideFacing(target.facing());
        if (target.key().inCarriage()) {
            if (sim == null || topology == null) return;
            toggleRunningCrh1aDoors(player, sim, topology, target, sourceSide);
        } else {
            toggleStaticCrh1aDoors(player, target, sourceSide);
        }
    }

    private static void toggleRunningCrh1aDoors(
            ServerPlayer player,
            TrainSimulationWorld sim,
            ConsistTopology topology,
            ConsoleTarget target,
            Face sourceSide) {
        record ConsistDoor(CarriageBlockSpace space, Cell lowerCell, BlockStateData lowerState,
                           Cell upperCell, BlockStateData upperState) {}

        boolean sourceReversed = topology.isCarriageReversed(target.key().targetId());
        List<ConsistDoor> doors = new ArrayList<>();
        for (UUID carriageId : topology.orderedCarriages()) {
            CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
            if (space == null) continue;
            Face targetSide = (topology.isCarriageReversed(carriageId) != sourceReversed)
                    ? sourceSide.opposite() : sourceSide;
            for (var entry : space.cells().entrySet()) {
                BlockStateData st = entry.getValue();
                if (st == null || !"hexie".equals(st.blockId().namespace())
                        || !"crh1a_psg_door".equals(st.blockId().path())) {
                    continue;
                }
                if (!"lower".equals(st.properties().get("half"))) continue;
                if (BlockStateData.parseHorizontalFace(st.properties().get("facing")) != targetSide) continue;
                Cell lowerCell = entry.getKey();
                Cell upperCell = new Cell(lowerCell.x(), lowerCell.y() + 1, lowerCell.z());
                BlockStateData upperState = space.getBlock(upperCell);
                if (upperState != null && st.blockId().equals(upperState.blockId())
                        && "upper".equals(upperState.properties().get("half"))) {
                    doors.add(new ConsistDoor(space, lowerCell, st, upperCell, upperState));
                }
            }
        }
        if (doors.isEmpty()) return;

        boolean open = false;
        for (ConsistDoor door : doors) {
            if (!door.lowerState().booleanProperty("open", false)) {
                open = true;
                break;
            }
        }
        String openStr = Boolean.toString(open);
        Map<CarriageBlockSpace, Long> baseRevs = new java.util.IdentityHashMap<>();
        boolean anyChanged = false;
        for (ConsistDoor door : doors) {
            baseRevs.putIfAbsent(door.space(), door.space().revision());
            if (!openStr.equals(door.lowerState().properties().get("open"))) {
                door.space().setBlock(door.lowerCell(), withDoorOpenState(door.lowerState(), open));
                anyChanged = true;
            }
            if (!openStr.equals(door.upperState().properties().get("open"))) {
                door.space().setBlock(door.upperCell(), withDoorOpenState(door.upperState(), open));
                anyChanged = true;
            }
        }
        if (!anyChanged) return;

        for (var e : baseRevs.entrySet()) {
            CarriageBlockSpace space = e.getKey();
            long baseRev = e.getValue();
            if (space.revision() > baseRev) {
                List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
                NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                        space.spaceId(), baseRev, space.revision(), changes);
            }
        }
        NeoForgeHexieServerState.markSavedDirty();
    }

    private static BlockStateData withDoorOpenState(BlockStateData state, boolean open) {
        BlockStateData updated = state.withProperty("open", Boolean.toString(open));
        if (updated.payload().orElse(null) instanceof DoorCellData door) {
            float target = open ? 1.0f : 0.0f;
            return updated.withPayload(door.withOpen(open).withAnimation(target, target));
        }
        return updated;
    }

    private static void toggleStaticCrh1aDoors(ServerPlayer player, ConsoleTarget target, Face sourceSide) {
        ServerLevel level = player.serverLevel();
        if (!level.dimension().location().toString().equals(target.key().dimensionId())) return;
        BlockPos consolePos = NeoForgeLevelBlockSpace.toBlockPos(target.key().cell());
        if (!level.hasChunkAt(consolePos)) return;
        Direction sideDir = NeoForgeLevelBlockSpace.toDirection(sourceSide);
        List<BlockPos> doors = new ArrayList<>();
        for (BlockPos p : StaticCarriageDiscovery.discover(level, consolePos).blocks()) {
            if (!level.hasChunkAt(p)) continue;
            BlockState st = level.getBlockState(p);
            if (st.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock
                    && st.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                    && st.getValue(DoorBlock.FACING) == sideDir) {
                if (!level.mayInteract(player, p)) return;
                doors.add(p);
            }
        }
        if (doors.isEmpty()) return;
        boolean open = false;
        for (BlockPos p : doors) {
            if (!level.getBlockState(p).getValue(DoorBlock.OPEN)) {
                open = true;
                break;
            }
        }
        for (BlockPos p : doors) {
            BlockState st = level.getBlockState(p);
            ((DoorBlock) st.getBlock()).setOpen(player, level, st, p, open);
        }
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null
                && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z())
                && Double.isFinite(v.lengthSquared());
    }

    private static Component toComponent(TextSpec spec) {
        if (spec == null) return Component.empty();
        if (spec instanceof TextSpec.Literal lit) {
            return Component.literal(lit.text());
        }
        if (spec instanceof TextSpec.Translatable tr) {
            List<Object> rawArgs = tr.args();
            if (rawArgs.isEmpty()) {
                return Component.translatable(tr.key());
            }
            Object[] converted = new Object[rawArgs.size()];
            for (int i = 0; i < rawArgs.size(); i++) {
                Object arg = rawArgs.get(i);
                converted[i] = arg instanceof TextSpec nested ? toComponent(nested) : arg;
            }
            return Component.translatable(tr.key(), converted);
        }
        if (spec instanceof TextSpec.Compound cmp) {
            MutableComponent out = Component.empty();
            for (TextSpec part : cmp.parts()) {
                out.append(toComponent(part));
            }
            return out;
        }
        return Component.empty();
    }
}
