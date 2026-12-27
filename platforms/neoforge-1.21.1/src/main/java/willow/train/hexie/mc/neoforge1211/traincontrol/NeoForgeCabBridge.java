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
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;
import willow.train.hexie.mc.neoforge1211.customconsole.CustomDrivingConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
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
import willow.train.hexie.traincontrol.cab.Crh1CabControls;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCabHost;
import willow.train.hexie.traincontrol.spi.DispatchSources;
import willow.train.hexie.traincontrol.spi.RouteLimits;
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
 *   <li>Strict chunk guard ({@code hasChunkAt} + {@code getChunkNow}) BEFORE any static bench block/BE read;</li>
 *   <li>Authoritative server auth ({@code alive}, {@code !spectator}, {@code mayBuild}, {@code mayInteract},
 *       exact dimension, and seated {@link HexieSeatEntity} verification);</li>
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

    private static final CabServerSessionManager SESSIONS = new CabServerSessionManager();
    private static final Map<ConsoleKey, HandleStateMsg> LAST_BROADCAST_HANDLES = new ConcurrentHashMap<>();
    private static final Map<UUID, ConsistCabLayout> CAB_LAYOUTS = new ConcurrentHashMap<>();
    private static final Map<UUID, DmiSnapshotMsg> LAST_BROADCAST_DMI = new ConcurrentHashMap<>();
    private static final Map<UUID, TrainCommand> UNATTENDED_COMMANDS = new HashMap<>();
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
        if (SESSIONS.deskActivity(topo.trainId()).selection().hasEnabledCab()) return false;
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

    public static List<DispatchSources.Available> availableSources(UUID trainId, int direction) {
        return DispatchSources.available(EXTERNAL_DISPATCH_FEEDS, trainId, direction);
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
        // Timetable progress must not persist a keyboard-only desk's runtime mode over a saved choice.
        var live = SESSIONS.updatePendingTimetable(key, opaqueBytes);
        ConsoleCellData updated = CabServerSessionManager.extractConsoleCellData(existing)
                .or(() -> live)
                .orElse(ConsoleCellData.NEUTRAL)
                .withPendingTimetableOpaque(opaqueBytes);
        if (space.setBlock(cell, CabServerSessionManager.mergeConsolePayload(existing, updated))) {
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
            NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev);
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
        CustomConsoleCompatHooks.clearAll();
        UNATTENDED_COMMANDS.clear();
        MANUAL_INPUTS.clear();
        LAST_BROADCAST_HANDLES.clear();
        CAB_LAYOUTS.clear();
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
        UNATTENDED_COMMANDS.clear();
        List<ReleaseEffect> effects = SESSIONS.onServerStopping();
        applyReleaseEffects(NeoForgeHexieServerState.simulationWorld(), event.getServer(), effects);
        for (var entry : List.copyOf(MANUAL_INPUTS.entrySet())) {
            releaseManualInput(NeoForgeHexieServerState.simulationWorld(), entry.getKey(), entry.getValue());
        }
        LAST_BROADCAST_HANDLES.clear();
        CAB_LAYOUTS.clear();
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
            if (doorButton == null && resolved.target().kind() == ConsoleKind.CUSTOM) {
                var afterState = result.updatedCellData() != null
                        ? new willow.train.hexie.base.picking.ControlState(result.updatedCellData().controlValues())
                        : willow.train.hexie.base.picking.ControlState.EMPTY;
                doorButton = CustomConsoleCabHost.doorButtonForOperation(
                        resolved.target().blockState(), msg.input().controlId(), afterState);
            }
            if (doorButton != null) {
                toggleCrh1aCabDoors(player, sim, resolved.topology(), resolved.target(), doorButton);
            }
        }
        applyActionResult(ctx, player, sim, resolved, result, phase != ActionPhase.BEGIN);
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
        applyActionResult(ctx, player, sim, resolved, result, msg.toggleSimple());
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

        // Reconcile edits before expiring captures. A removed desk must never write into its successor.
        if (sim != null) refreshConsists(sim, server);
        applyReleaseEffects(sim, server, SESSIONS.tick(nowTick, view -> validateActiveSession(server, sim, view)));

        if (sim != null) {
            resetCoupledConsists(sim, server);
            if (server != null) TrainAutomation.get(server).forgetRemovedTrains();
            UNATTENDED_COMMANDS.keySet().removeIf(id -> sim.consists().consist(id).isEmpty());
            for (ConsistTopology topo : sim.consists().allConsists()) {
                if (shouldTickConsistThisTick(topo)) {
                    evaluateAndBroadcast(server, sim, topo, broadcast10Hz);
                }
            }
        }
        if (server != null) tickStaticBenches(sim, server, broadcast10Hz);
    }

    private static void refreshConsists(TrainSimulationWorld sim, MinecraftServer server) {
        MANUAL_INPUTS.keySet().removeIf(id -> sim.consists().consist(id).isEmpty());
        for (UUID trainId : SESSIONS.activeTrainIds()) {
            if (sim.consists().consist(trainId).isPresent()) continue;
            applyReleaseEffects(sim, server, SESSIONS.onConsistRemoved(trainId));
            pruneTrainHandleCache(trainId);
        }
        for (var topo : sim.consists().allConsists()) seedConsistDesks(sim, topo);
    }

    private static void resetCoupledConsists(TrainSimulationWorld sim, MinecraftServer server) {
        for (var reset : sim.drainPendingCouplingCabResets().entrySet()) {
            UUID trainId = reset.getKey();
            MANUAL_INPUTS.remove(trainId);
            var topo = sim.consists().consist(trainId).orElse(null);
            if (topo == null) continue;
            var handles = SESSIONS.applyCouplingControlReset(trainId, reset.getValue());
            if (!handles.isEmpty()) {
                var recipients = recipientsForTrain(server, sim, topo);
                for (var handle : handles) {
                    if (!handle.hasCabKey()) continue;
                    var key = ConsoleKey.carriage(topo.dimensionId(), handle.carriageId(), handle.cell());
                    persistSibling(sim, key);
                    sendHandleStateToRecipients(key, handle, recipients);
                }
            }
            evaluateAndBroadcast(server, sim, topo, true);
        }
    }

    private static void tickStaticBenches(TrainSimulationWorld sim, MinecraftServer server, boolean broadcast) {
        for (ConsoleKey key : SESSIONS.activeBenchKeys()) {
            ServerLevel level = levelForExactDimension(server, key.dimensionId());
            if (!hasLoadedBench(level, key.cell())) {
                applyReleaseEffects(sim, server, SESSIONS.onBenchRemoved(key));
                LAST_BROADCAST_HANDLES.remove(key);
            } else if (broadcast) {
                broadcastStaticBenchDmi(level, key);
            }
        }
    }

    private static boolean hasLoadedBench(ServerLevel level, Cell cell) {
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        LevelChunk chunk = loadedChunk(level, pos);
        if (chunk == null) return false;
        BlockEntity be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        return (be == null || !be.isRemoved())
                && CabServerSessionManager.isDrivingConsoleBlock(new NeoForgeLevelBlockSpace(level).getBlock(cell));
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

        boolean mayInteract = false;
        if (space != null && target != null) {
            Pose pose = space.worldPose();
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

        // validate chunk is loaded BEFORE any block state or block entity read!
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

        boolean mayInteract = false;
        if (chunkLoaded && target != null) {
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
                seatedOnTarget,
                seatedTrainId,
                null,
                seatedConsoleCell,
                token);
        return new ResolvedContext(null, target, auth);
    }

    private static void applyActionResult(PacketContext ctx, ServerPlayer player, TrainSimulationWorld sim,
                                          ResolvedContext resolved, ActionResult result, boolean broadcastDmi) {
        MinecraftServer server = player.server;
        ConsoleTarget target = resolved.target();
        ConsistTopology topology = resolved.topology();
        var affected = applyReleases(sim, server, result.releaseEffects(), result, player.getUUID());
        if (result.captureResult() != null) {
            ctx.reply(CabInteractionProtocol.CAPTURE_RESULT_S2C,
                    CabInteractionProtocol.CAPTURE_RESULT_CODEC.encode(result.captureResult()));
        }
        if (result.actionBarNotice() != null) {
            player.displayClientMessage(toComponent(result.actionBarNotice()), true);
        }
        if (target != null && result.updatedCellData() != null) {
            persistConsole(sim, server, target.key(), result.updatedCellData());
        }
        broadcastHandles(server, sim, resolved, result);
        if (result.shouldDismount() && player.getVehicle() instanceof HexieSeatEntity seat && seat.isCabSeat()) {
            player.stopRiding();
        }

        if (target != null && target.key().inCarriage() && sim != null && topology != null) {
            boolean released = !affected.isEmpty() && affected.remove(topology.trainId());
            if (result.accepted()) {
                seedConsistDesks(sim, topology);
                evaluateAndBroadcast(server, sim, topology, broadcastDmi);
            } else if (released) {
                evaluateAndBroadcast(server, sim, topology, true);
            }
        } else if (target != null && !target.key().inCarriage() && result.accepted()) {
            sendStaticBenchDmi(player.getUUID(), target.trainId(), target.key());
        }
        refreshReleasedTrains(sim, server, affected);
    }

    private static void broadcastHandles(MinecraftServer server, TrainSimulationWorld sim,
                                         ResolvedContext resolved, ActionResult result) {
        if (result.handleStateBroadcasts().isEmpty()) return;
        ConsoleKey operated = resolved.target() == null ? null : resolved.target().key();
        List<ServerPlayer> recipients = null;
        if (operated != null && !operated.inCarriage()) {
            recipients = recipientsForBench(levelForExactDimension(server, operated.dimensionId()), operated);
        } else if (operated != null && resolved.topology() != null) {
            recipients = recipientsForTrain(server, sim, resolved.topology());
        }
        for (var handle : result.handleStateBroadcasts()) {
            ConsoleKey key = operated;
            if (key == null) {
                key = findEffectKeyForHandleState(result.releaseEffects(), handle);
            } else if (key.inCarriage() && handle.hasCabKey()) {
                key = ConsoleKey.carriage(key.dimensionId(), handle.carriageId(), handle.cell());
            }
            if (key == null) continue;
            if (recipients == null) sendHandleStateToAoi(server, sim, key, handle.trainId(), handle);
            else sendHandleStateToRecipients(key, handle, recipients);
            if (operated != null && !key.equals(operated)) persistSibling(sim, key);
        }
    }

    private static void applyReleaseEffects(
            TrainSimulationWorld sim, MinecraftServer server, List<ReleaseEffect> effects) {
        if (effects.isEmpty()) return;
        refreshReleasedTrains(sim, server, applyReleases(sim, server, effects, null, null));
    }

    /** An explicit close can carry the same release both as a direct reply and as a side effect. */
    private static Set<UUID> applyReleases(TrainSimulationWorld sim, MinecraftServer server,
                                           List<ReleaseEffect> effects, ActionResult direct, UUID caller) {
        if (effects.isEmpty()) return Set.of();
        Set<UUID> affected = new HashSet<>();
        for (var effect : effects) {
            if (effect.updatedCellData() != null) {
                persistConsole(sim, server, effect.key(), effect.updatedCellData());
            }
            if (direct == null || !java.util.Objects.equals(effect.revocationPacket(), direct.captureResult())) {
                sendRevocation(effect);
            }
            var handle = effect.handleStatePacket();
            if (handle != null && (direct == null || !direct.handleStateBroadcasts().contains(handle))) {
                sendHandleStateToAoi(server, sim, effect.key(), effect.trainId(), handle);
            }
            if (effect.shouldDismount() && !effect.playerId().equals(caller)) {
                dismountIfInCabSeat(server, effect.playerId());
            }
            if (!effect.key().inCarriage()) continue;
            for (var sibling : effect.siblingHandleStates()) {
                if (!sibling.hasCabKey()) continue;
                var key = ConsoleKey.carriage(effect.key().dimensionId(), sibling.carriageId(), sibling.cell());
                persistSibling(sim, key);
                sendHandleStateToAoi(server, sim, key, sibling.trainId(), sibling);
            }
            affected.add(effect.trainId());
        }
        return affected;
    }

    private static void sendRevocation(ReleaseEffect effect) {
        if (effect.revocationPacket() == null) return;
        HexieCore.network().sendToPlayer(effect.playerId(), CabInteractionProtocol.CAPTURE_RESULT_S2C,
                CabInteractionProtocol.CAPTURE_RESULT_CODEC.encode(effect.revocationPacket()));
    }

    private static void refreshReleasedTrains(TrainSimulationWorld sim, MinecraftServer server, Set<UUID> affected) {
        if (sim == null) return;
        for (UUID trainId : affected) {
            sim.consists().consist(trainId).ifPresent(topo -> evaluateAndBroadcast(server, sim, topo, true));
        }
    }

    private static void persistSibling(TrainSimulationWorld sim, ConsoleKey key) {
        SESSIONS.currentCellData(key).ifPresent(data -> persistCarriageCellData(sim, key.targetId(), key.cell(), data));
    }

    private static void persistConsole(TrainSimulationWorld sim, MinecraftServer server,
                                       ConsoleKey key, ConsoleCellData data) {
        if (key.inCarriage()) persistCarriageCellData(sim, key.targetId(), key.cell(), data);
        else persistBenchCellData(server, key.dimensionId(), key.cell(), data);
    }

    private static void persistCarriageCellData(
            TrainSimulationWorld sim, UUID carriageId, Cell cell, ConsoleCellData cellData) {
        if (sim == null || carriageId == null || cell == null || cellData == null) return;
        sim.consists().blockSpace(carriageId).ifPresent(space -> {
            BlockStateData existing = space.getBlock(cell);
            if (CabServerSessionManager.isDrivingConsoleBlock(existing)) {
                if (space.setBlock(cell, CabServerSessionManager.mergeConsolePayload(existing, cellData))) {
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
        // strictly verify chunk is loaded BEFORE any block/BE read or write!
        LevelChunk chunk = loadedChunk(level, pos);
        if (chunk == null) return;
        BlockEntity be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        if (be != null && be.isRemoved()) return;
        if (be instanceof CustomDrivingConsoleBlockEntity customBe) {
            // Preserves CustomConsoleConfig + immediately broadcasts live Create wireless & 16 SableWire channels!
            customBe.applyCabState(cellData);
            return;
        }
        BlockSpace worldSpace = new NeoForgeLevelBlockSpace(level);
        BlockStateData existing = worldSpace.getBlock(cell);
        if (CabServerSessionManager.isDrivingConsoleBlock(existing)) {
            BlockStateData updated = CabServerSessionManager.mergeConsolePayload(existing, cellData);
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
                : (auth.mayBuild() && auth.interactionPermitted());
    }

    /** Stationary unattended trains still poll external dispatch twice per second. */
    private static boolean shouldTickConsistThisTick(ConsistTopology topo) {
        UUID id = topo.trainId();
        return telemetryTickCounter % 10 == 0 || MANUAL_INPUTS.containsKey(id)
                || Math.abs(topo.speedMps()) > 1e-5
                || SESSIONS.stationStopState(id).waitingForDeparture()
                || SESSIONS.deskActivity(id).selection().hasEnabledCab();
    }

    private static void seedConsistDesks(TrainSimulationWorld sim, ConsistTopology topo) {
        if (sim == null || topo == null) return;
        UUID trainId = topo.trainId();
        var layout = CAB_LAYOUTS.computeIfAbsent(trainId, id -> new ConsistCabLayout());
        if (!layout.refresh(sim.consists(), topo)) return;
        var update = SESSIONS.refreshCarriageDesks(trainId, layout.targets(topo));
        update.invalidated().forEach(LAST_BROADCAST_HANDLES::remove);
        if (update.lostLastDesk() && !MANUAL_INPUTS.containsKey(trainId)) {
            sim.setManualSteer(trainId, 0);
            sim.consists().setCommand(trainId, TrainCommand.NEUTRAL);
        }
        // Invalidated sessions only revoke capture. Never write their saved controls into a replacement.
        for (var effect : update.releases()) sendRevocation(effect);
    }

    private static boolean hasPassengerSign(ConsistTopology topo) {
        var layout = CAB_LAYOUTS.get(topo.trainId());
        return layout != null && layout.hasPassengerSign();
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
        var desk = SESSIONS.deskActivity(topo.trainId());
        int activeDir = Math.abs(liveSpeed) > 1e-5
                ? (liveSpeed > 0.0 ? 1 : -1)
                : manual != null ? manual.travelDirection() : desk.travelDirection();
        sim.setManualSteer(topo.trainId(), manual != null
                ? manual.steering() : desk.manualSteer());

        var settings = server == null ? null : TrainAutomation.get(server);
        var config = settings == null ? null : settings.selection(topo).config();
        var routeObs = observeRoute(sim, topo, activeDir, config);
        TrainControlSystem tcs = settings == null ? HexieCore.trainControls().defaultSystem()
                : settings.control(topo, desk.key() == null ? null : desk.key().targetId());
        TrainControlInput input = new TrainControlInput(
                topo.trainId(), topo, topo.readings(), deskInputs, routeObs, stop, 0.05);
        TrainControlOutput out = tcs.tick(input);
        SESSIONS.setStationStopState(topo.trainId(), out.nextStationStop());
        var previous = UNATTENDED_COMMANDS.remove(topo.trainId());
        if (out.hasCommand()) {
            sim.consists().setCommand(topo.trainId(), out.command());
            if (deskInputs.isEmpty()) UNATTENDED_COMMANDS.put(topo.trainId(), out.command());
        } else if (previous != null && topo.orderedCarriages().stream()
                .allMatch(car -> sim.consists().commandForCarriage(car) == previous)) {
            // Only release a command that this bridge still owns. Do not cancel another driver's input.
            sim.consists().setCommand(topo.trainId(), TrainCommand.NEUTRAL);
        }
        if (broadcastDmi && (!deskInputs.isEmpty() || hasPassengerSign(topo))) {
            String selected = config == null ? "" : config.signalSource();
            broadcastDisplays(server, sim, topo, out.displayState().withSelectedSignalSource(selected));
        }
    }

    private static DmiSnapshotMsg passengerSnapshot(ConsistTopology topo, CabDisplayState display) {
        String title = display.dmi().trainNumber();
        String origin = "";
        String destination = "";
        for (ExternalPassengerDisplaySource source : EXTERNAL_PASSENGER_DISPLAY_SOURCES) {
            var ep = source.read(topo.trainId()).orElse(null);
            if (ep == null) continue;
            if (!ep.trainNumber().isBlank()) title = ep.trainNumber();
            origin = ep.origin();
            destination = ep.destination();
            break;
        }
        if (title.isBlank()) title = topo.trainName();
        if (title.isBlank() && hasPassengerSign(topo)) {
            title = Component.translatable("gui.hexie.media.unnamed_train").getString();
        }
        return DmiSnapshotMsg.fromDisplayState(topo.trainId(), display.withTrainNumber(title), origin, destination);
    }

    private static void broadcastDisplays(MinecraftServer server, TrainSimulationWorld sim,
                                          ConsistTopology topo, CabDisplayState display) {
        List<ServerPlayer> recipients = recipientsForTrain(server, sim, topo);
        if (recipients.isEmpty()) return;
        DmiSnapshotMsg snap = passengerSnapshot(topo, display);
        boolean keepalive = (telemetryTickCounter % HANDLE_KEEPALIVE_TICKS) == 0;
        DmiSnapshotMsg prevDmi = LAST_BROADCAST_DMI.get(topo.trainId());
        if (keepalive || !snap.equals(prevDmi)) {
            LAST_BROADCAST_DMI.put(topo.trainId(), snap);
            byte[] dmiBytes = CabInteractionProtocol.DMI_SNAPSHOT_CODEC.encode(snap);
            for (ServerPlayer sp : recipients) {
                HexieCore.network().sendToPlayer(sp.getUUID(), CabInteractionProtocol.DMI_STATE_S2C, dmiBytes);
            }
        }
        for (HandleStateMsg hsMsg : SESSIONS.handleStatesForTrain(topo.trainId())) {
            ConsoleKey key = ConsoleKey.carriage(topo.dimensionId(), hsMsg.carriageId(), hsMsg.cell());
            HandleStateMsg prev = LAST_BROADCAST_HANDLES.get(key);
            if (keepalive || !hsMsg.equals(prev)) {
                sendHandleStateToRecipients(key, hsMsg, recipients);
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
        CAB_LAYOUTS.remove(trainId);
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
            TrainSimulationWorld sim, ConsistTopology topo, int cabDir,
            willow.train.hexie.traincontrol.spi.AutomationConfig config) {
        // Derailed poses can retain the last route binding even after its rail edges were removed.
        if (topo.derailState().isDerailed()) return ExternalDispatchFeed.RouteObservation.UNAVAILABLE;
        var external = DispatchSources.observe(EXTERNAL_DISPATCH_FEEDS, topo.trainId(), cabDir, config);
        var st = sim.runtimeState(topo.trainId()).orElse(null);
        if (st == null || st.routeBinding() == null)
            return external == null ? ExternalDispatchFeed.RouteObservation.UNAVAILABLE : external;
        RouteBinding binding = st.routeBinding();
        int direction = external != null && Math.abs(external.navigationDirection()) == 1
                ? external.navigationDirection() : cabDir;
        double headM = st.headDistanceM(direction);
        if (!Double.isFinite(headM))
            return external == null ? ExternalDispatchFeed.RouteObservation.UNAVAILABLE : external;
        var observation = external == null ? observeNative(sim, st, binding, headM, direction) : external;
        return RouteLimits.apply(observation, binding.network(), binding.route(), binding.edges(), headM, direction);
    }

    private static ExternalDispatchFeed.RouteObservation observeNative(TrainSimulationWorld sim,
            TrainSimulationWorld.ConsistState st, RouteBinding binding, double headM, int cabDir) {
        List<Z1SignalRouteObserver.OccupiedTrackPoint> occupied = new ArrayList<>();
        for (TrainSimulationWorld.ConsistState other : sim.allRuntimeStates()) {
            if (other.trainId().equals(st.trainId())) continue;
            if (!other.dimensionId().equals(st.dimensionId()) || other.routeBinding() == null) continue;
            for (var bp : other.runtime().placement().bogeyPositions().values()) {
                if (bp.seatDriven()) continue;
                var ep = other.routeBinding().locateEdge(bp.distance());
                occupied.add(new Z1SignalRouteObserver.OccupiedTrackPoint(ep.edgeId(), ep.edgeArcLengthM()));
            }
        }

        // The display leaves an unavailable train number or clock blank.
        return Z1SignalRouteObserver.observePrecise(
                binding.network(), binding.route(), binding.edges(),
                headM, st.lastSpeedMps(), cabDir, occupied, "", "");
    }

    private static void dismountIfInCabSeat(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return;
        ServerPlayer sp = server.getPlayerList().getPlayer(playerId);
        if (sp != null && sp.getVehicle() instanceof HexieSeatEntity seat && seat.isCabSeat()) {
            sp.stopRiding();
        }
    }

    private static LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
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

    private static long benchInstanceToken(LevelChunk chunk, BlockEntity be) {
        long chunkId = (long) System.identityHashCode(chunk) & 0xFFFFFFFFL;
        long beId = be == null ? 0L : ((long) System.identityHashCode(be) & 0xFFFFFFFFL);
        long token = (chunkId << 32) | beId;
        return token == 0L ? 1L : token;
    }

    static long carriageInstanceToken(CarriageBlockSpace space) {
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
                || target == null || (target.kind() != ConsoleKind.CRH1A && target.kind() != ConsoleKind.CUSTOM)) {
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
            NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev);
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
        if (!level.isLoaded(consolePos)) return;
        Direction sideDir = NeoForgeLevelBlockSpace.toDirection(sourceSide);
        List<BlockPos> doors = new ArrayList<>();
        for (BlockPos p : StaticCabDoorDiscovery.discover(level, consolePos)) {
            if (!level.isLoaded(p)) continue;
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
