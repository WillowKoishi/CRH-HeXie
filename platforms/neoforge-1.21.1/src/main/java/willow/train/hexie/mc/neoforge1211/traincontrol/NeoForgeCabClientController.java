package willow.train.hexie.mc.neoforge1211.traincontrol;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderArmEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlInputLayout.Binding;
import willow.train.hexie.base.picking.ControlInputLayout.Device;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;
import willow.train.hexie.mc.neoforge1211.host.StaticWorldGeometricPickTarget;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabCaptureController.CabTargetKey;
import willow.train.hexie.traincontrol.cab.CabCaptureController.CaptionSpec;
import willow.train.hexie.traincontrol.cab.CabCaptureController.ConsoleDescriptor;
import willow.train.hexie.traincontrol.cab.CabCaptureController.ControlPick;
import willow.train.hexie.traincontrol.cab.CabCaptureController.DirectClickResult;
import willow.train.hexie.traincontrol.cab.CabCaptureController.DispatchPhase;
import willow.train.hexie.traincontrol.cab.CabCaptureController.DispatchedCommand;
import willow.train.hexie.traincontrol.cab.CabCaptureController.DragSession;
import willow.train.hexie.traincontrol.cab.CabCaptureController.KeyHintSpec;
import willow.train.hexie.traincontrol.cab.CabCaptureController.PointedEntryCandidate;
import willow.train.hexie.traincontrol.cab.CabConsoleGeometry;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CabDmiClientState;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.ActionPhase;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureActionMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureResultMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.HandleStateMsg;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;

/**
 * Thin NeoForge 1.21.1 client cab controller delegating ALL capture, authoritative {@code simple} mode,
 * perspective zoom FOV, handle-drag, caption selection, and {@code Crh2CabKeyHint} domain state strictly
 * to {@code :core} {@link CabCaptureController}:
 * <ul>
 *   <li>Single {@code HIGHEST} {@code MouseButton.Pre} entry owned exclusively by {@link NeoForgeRayPickClientHooks} ({@code P1-10});</li>
 *   <li>{@code LOWEST}-priority {@link ViewportEvent.ComputeFov} applying exact
 *       {@code 2 * atan(tan(fov / 2) / zoom)} with {@code zoom = clamp(zoom * 1.12^steps, 0.5, 4.0)} (Override #5);</li>
 *   <li>{@link RenderArmEvent} ({@code P1-12}, never {@code RenderHandEvent}) and hiding ONLY
 *       {@code HOTBAR}, {@code SELECTED_ITEM_NAME}, and {@code CROSSHAIR} (never XP bar);</li>
 *   <li>All 3 original cab interactions (Directive 6): pointed {@code 'E'} capture entry + entry prompt,
 *       held {@code STEP_HOLD} caption superseding hover, and unseated hover + {@code directClick}
 *       (suppressing arm swing without activating full capture).</li>
 * </ul>
 */
public final class NeoForgeCabClientController {
    public record ActiveCab(
            UUID trainId,
            UUID carriageId,
            BlockPos consolePos,
            boolean inCarriage,
            boolean simple,
            CabDisplayState displayState,
            double fallbackSpeedKmh
    ) {}

    private record PointedControlHit(
            ConsoleDescriptor descriptor,
            ControlPick controlPick,
            ControlState state,
            double distance
    ) {}

    private static final double CARRIAGE_BROADPHASE_RADIUS_SQ = 64.0 * 64.0;
    private static final double OBSTRUCTION_EPS = 1e-4;

    private static final CabCaptureController CONTROLLER =
            new CabCaptureController(NeoForgeRayPickClientHooks.captureSession(), new CabHostCallbacks());

    private static final Set<InputConstants.Key> SUPPRESSED_KEYS = new HashSet<>();
    private static final Set<CabTargetKey> SYNCED_CAB_KEYS = ConcurrentHashMap.newKeySet();

    private static SurfaceHandleDrag activeDragView;
    private static boolean activeDragOffhand;
    private static boolean directClickActive;
    private static boolean directClickOffhand;
    private static boolean mouseReleasedByCab;

    // Per-frame unseated pointer pick cache (invalidated on RenderFrameEvent.Pre & directClick)
    private static long pointerFrameId;
    private static long cachedControlFrame = -1L;
    private static Object cachedControlNativeHit;
    private static Vec3 cachedControlEye;
    private static Vec3 cachedControlLook;
    private static PointedControlHit cachedControlHit;
    private static long cachedEntryFrame = -1L;
    private static Vec3 cachedEntryEye;
    private static Vec3 cachedEntryLook;
    private static PointedEntryCandidate cachedEntryHit;
    private static long cachedHudHoverGameTick = Long.MIN_VALUE;
    private static PointedControlHit cachedHudControlHit;
    private static PointedEntryCandidate cachedHudEntryHit;

    private record CachedConsoleCell(Cell cell, Face face, ConsoleKind kind) {}
    private record CachedCarriageConsoles(long contentRevision, List<CachedConsoleCell> consoles) {}
    private static final Map<UUID, CachedCarriageConsoles> CONSOLE_CELLS_CACHE = new ConcurrentHashMap<>();

    private static List<CachedConsoleCell> consolesForCarriage(UUID carId, willow.train.hexie.consist.sync.CarriageBody<?> body) {
        if (carId == null || body == null || body.cells().isEmpty()) return List.of();
        long rev = body.contentRevision();
        CachedCarriageConsoles cached = CONSOLE_CELLS_CACHE.get(carId);
        if (cached != null && cached.contentRevision() == rev) {
            return cached.consoles();
        }
        List<CachedConsoleCell> list = null;
        for (var entry : body.cells().entrySet()) {
            BlockStateData cellState = entry.getValue();
            if (cellState == null || !cellState.blockId().path().endsWith("_driving_console")) continue;
            ConsoleKind kind = ConsoleKind.fromBlockPath(cellState.blockId().path());
            if (kind == ConsoleKind.CRH2A_STANDARD) continue;
            if (list == null) list = new ArrayList<>(2);
            list.add(new CachedConsoleCell(entry.getKey(), parseFace(cellState.properties().get("facing")), kind));
        }
        List<CachedConsoleCell> immutable = list == null ? List.of() : List.copyOf(list);
        CONSOLE_CELLS_CACHE.put(carId, new CachedCarriageConsoles(rev, immutable));
        return immutable;
    }

    private static boolean isPickableConsoleState(BlockState state) {
        if (state == null || state.isAir()) return false;
        ConsoleKind kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
        return kind != null && kind != ConsoleKind.CRH2A_STANDARD;
    }

    private static long cachedWorldConsoleFrame = -1L;
    private static AABB cachedWorldConsoleSweep;
    private static List<BlockPos> cachedWorldConsoleList = List.of();

    /**
     * Collects candidate static world console positions inside {@code sweep} using 16x16x16
     * {@code LevelChunkSection.hasOnlyAir() / maybeHas(...)} palette rejection (matching original
     * {@code H:\hexie} {@code WorldInteractionTargets}) — O(1) skip for 99.9% of world chunks!
     * Shared across {@code pickPointedConsoleControl} and {@code findPointedEntry} within the same frame.
     */
    private static List<BlockPos> collectWorldConsolePositions(ClientLevel level, AABB sweep) {
        if (cachedWorldConsoleFrame == pointerFrameId && cachedWorldConsoleSweep != null
                && cachedWorldConsoleSweep.minX <= sweep.minX && cachedWorldConsoleSweep.maxX >= sweep.maxX
                && cachedWorldConsoleSweep.minY <= sweep.minY && cachedWorldConsoleSweep.maxY >= sweep.maxY
                && cachedWorldConsoleSweep.minZ <= sweep.minZ && cachedWorldConsoleSweep.maxZ >= sweep.maxZ) {
            return cachedWorldConsoleList;
        }
        int minX = (int) Math.floor(sweep.minX);
        int maxX = (int) Math.floor(sweep.maxX);
        int minY = Math.max(level.getMinBuildHeight(), (int) Math.floor(sweep.minY));
        int maxY = Math.min(level.getMaxBuildHeight() - 1, (int) Math.floor(sweep.maxY));
        int minZ = (int) Math.floor(sweep.minZ);
        int maxZ = (int) Math.floor(sweep.maxZ);
        if (minY > maxY) return List.of();

        int minCx = minX >> 4, maxCx = maxX >> 4;
        int minCz = minZ >> 4, maxCz = maxZ >> 4;
        int minSy = level.getSectionIndex(minY);
        int maxSy = level.getSectionIndex(maxY);
        List<BlockPos> out = null;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                var sections = chunk.getSections();
                int x0 = Math.max(minX, cx << 4), x1 = Math.min(maxX, (cx << 4) + 15);
                int z0 = Math.max(minZ, cz << 4), z1 = Math.min(maxZ, (cz << 4) + 15);
                for (int sy = minSy; sy <= maxSy; sy++) {
                    if (sy < 0 || sy >= sections.length) continue;
                    var sec = sections[sy];
                    if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(NeoForgeCabClientController::isPickableConsoleState)) {
                        continue;
                    }
                    int secMinY = level.getSectionYFromSectionIndex(sy) << 4;
                    int y0 = Math.max(minY, secMinY), y1 = Math.min(maxY, secMinY + 15);
                    for (int y = y0; y <= y1; y++) {
                        int ly = y & 15;
                        for (int z = z0; z <= z1; z++) {
                            int lz = z & 15;
                            for (int x = x0; x <= x1; x++) {
                                BlockState st = sec.getBlockState(x & 15, ly, lz);
                                if (isPickableConsoleState(st)) {
                                    if (out == null) out = new ArrayList<>(4);
                                    out.add(new BlockPos(x, y, z));
                                }
                            }
                        }
                    }
                }
            }
        }
        List<BlockPos> result = out == null ? List.of() : out;
        cachedWorldConsoleFrame = pointerFrameId;
        cachedWorldConsoleSweep = sweep;
        cachedWorldConsoleList = result;
        return result;
    }

    private static volatile boolean installed;

    private static final NeoForgeRayPickClientHooks.InputBridge INPUT_BRIDGE =
            new NeoForgeRayPickClientHooks.InputBridge() {
                @Override
                public void onClientTickPre(Minecraft mc) {
                    handleClientTickPre(mc);
                }

                @Override
                public boolean onKeyPress(Minecraft mc, int key, int scanCode, int action) {
                    return handleKeyPress(mc, key, scanCode, action);
                }

                @Override
                public boolean onMouseButton(Minecraft mc, int button, boolean pressed) {
                    return handleMouseButton(mc, button, pressed);
                }

                @Override
                public boolean onMouseScroll(Minecraft mc, double scrollDeltaY) {
                    return handleMouseScroll(mc, scrollDeltaY);
                }

                @Override
                public void onLoggingOut() {
                    handleLoggingOut();
                }
            };

    private NeoForgeCabClientController() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;

        NeoForgeRayPickClientHooks.setCallbacks(CONTROLLER.sessionCallbacks());
        NeoForgeRayPickClientHooks.setInputBridge(INPUT_BRIDGE);
        StaticWorldGeometricPickTarget.setConsoleStateProvider(NeoForgeCabClientController::resolveStaticConsolePose);
        CabDmiClientState.installClientHandler(HexieCore.network());

        HexieCore.network().register(PacketDirection.S2C, CabInteractionProtocol.CAPTURE_RESULT_S2C, (ctx, payload) -> {
            CaptureResultMsg msg = CabInteractionProtocol.CAPTURE_RESULT_CODEC.decode(payload);
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                long gameTime = mc.level != null ? mc.level.getGameTime() : 0L;
                CONTROLLER.onCaptureResult(
                        msg.targetId(),
                        msg.cell(),
                        msg.seated(),
                        msg.requestId(),
                        msg.accepted(),
                        msg.simple(),
                        gameTime);
            });
        });

        HexieCore.network().register(PacketDirection.S2C, CabInteractionProtocol.HANDLE_STATE_S2C, (ctx, payload) -> {
            HandleStateMsg msg = CabInteractionProtocol.HANDLE_STATE_CODEC.decode(payload);
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (msg.hasCabKey()) {
                    CabTargetKey key = new CabTargetKey(msg.carriageId(), msg.cell());
                    SYNCED_CAB_KEYS.add(key);
                    if (!msg.controlValues().isEmpty()) {
                        CONTROLLER.onServerControlState(key, new ControlState(msg.controlValues()));
                    } else {
                        CONTROLLER.onServerControlState(key, null);
                    }
                    CONTROLLER.onServerHandleState(
                            msg.trainId(),
                            msg.carriageId(),
                            msg.cell(),
                            msg.toHandleState(),
                            msg.simple());
                } else {
                    if (!msg.controlValues().isEmpty()) {
                        CabTargetKey benchKey = new CabTargetKey(CabCaptureController.NO_CARRIAGE, msg.cell());
                        SYNCED_CAB_KEYS.add(benchKey);
                        CONTROLLER.onServerControlState(benchKey, new ControlState(msg.controlValues()));
                        CONTROLLER.onServerHandleState(
                                msg.trainId(),
                                CabCaptureController.NO_CARRIAGE,
                                msg.cell(),
                                msg.toHandleState(),
                                msg.simple());
                    } else {
                        CONTROLLER.onServerHandleState(msg.trainId(), msg.toHandleState());
                    }
                }
            });
        });

        NeoForge.EVENT_BUS.addListener(NeoForgeCabClientController::onRenderFramePre);
        NeoForge.EVENT_BUS.addListener(NeoForgeCabClientController::onClientTickPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeCabClientController::onInteractionTriggered);
        // Override #5: LOWEST ComputeFov applies exact 2*atan(tan(fov/2)/zoom) perspective zoom.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, NeoForgeCabClientController::onComputeFov);
        // P1-12: RenderArmEvent (NEVER RenderHandEvent) honors View#hideHands().
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeCabClientController::onRenderArm);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeCabClientController::onRenderGuiLayerPre);
        NeoForge.EVENT_BUS.addListener(NeoForgeCabClientController::onRenderGuiPost);
        NeoForge.EVENT_BUS.addListener(NeoForgeCabClientController::onScreenOpening);
    }

    public static CabCaptureController controller() {
        return CONTROLLER;
    }

    /** Called by {@code MixinCabMouseCapture}, {@code MixinDrivingConsoleLook}, and {@code CarriageCamera}. */
    public static boolean shouldSuppressCameraTurn() {
        return CONTROLLER.shouldSuppressCameraTurn();
    }

    /**
     * Legacy {@code CarriageCamera} compatibility shim returning neutral {@code 1.0} so {@code HIGHEST}
     * camera setup never applies linear {@code fov * zoom}; real perspective zoom runs exclusively in
     * {@link #onComputeFov} at {@code EventPriority.LOWEST} (Override #5).
     */
    public static double cabZoomFactor() {
        return 1.0;
    }

    /** Effective perspective zoom factor in {@code [0.5, 4.0]} from {@code :core} {@link CabCaptureController}. */
    public static double cabZoom() {
        return CONTROLLER.zoom();
    }

    public static int cabKeyboardMask() {
        return CONTROLLER.activeKeyboardMask();
    }

    /** Returns the latest server-synced 3D handle state for a live train (neutral if unknown). */
    public static HandleState handleStateForTrain(UUID trainId) {
        return CONTROLLER.handleStateForTrain(trainId);
    }

    /** Returns the per-cab server-synced 3D handle state if received, or empty to fall back to cell data. */
    public static Optional<HandleState> syncedHandleStateForCab(UUID carriageId, Cell cell) {
        return CONTROLLER.syncedHandleStateForCab(carriageId, cell);
    }

    /** Returns the per-cab server-synced 3D handle state for an exact console (inactive rear cabs stay neutral). */
    public static boolean simpleForCab(UUID carriageId, Cell cell, boolean fallback) {
        return CONTROLLER.isSimpleMode(new CabTargetKey(carriageId, cell), fallback);
    }

    public static HandleState handleStateForCab(UUID trainId, UUID carriageId, Cell cell) {
        return CONTROLLER.handleStateForCab(trainId, carriageId, cell);
    }

    /** Returns sub-tick interpolated visual handle state for 3D rendering and picking. */
    public static HandleState visualHandleState(UUID trainId, UUID carriageId, Cell cell, float partialTick) {
        return CONTROLLER.visualHandleState(trainId, carriageId, cell, partialTick);
    }

    /** Programmatically activates capture on a carriage or static driving console block. */
    public static void activateCab(boolean inCarriage, UUID trainId, UUID targetId,
                                   BlockPos consolePos, boolean seated, boolean simple, int entryKey) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || consolePos == null || targetId == null) return;
        Cell cell = NeoForgeLevelBlockSpace.toCell(consolePos);
        ConsoleKind kind = resolveConsoleKindOrNull(mc, inCarriage, targetId, cell);
        if (kind == null) return;
        Face facing = resolveConsoleFace(mc, inCarriage, targetId, cell);
        UUID effectiveTrainId = trainId != null ? trainId : targetId;
        ConsoleDescriptor desc = new ConsoleDescriptor(inCarriage, effectiveTrainId, targetId, cell, facing, kind, seated);
        Vec anchor = new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        ClientLevel capturedLevel = mc.level;
        if (seated) {
            Entity seat = mc.player != null ? mc.player.getVehicle() : null;
            CONTROLLER.activateSeated(desc, simple, anchor,
                    seatedValidity(capturedLevel, seat, inCarriage, targetId, consolePos, kind),
                    () -> NeoForgeRayPickClientHooks.isGameplayActive(Minecraft.getInstance())
                            && !NeoForgeRayPickClientHooks.isInputBlocked(Minecraft.getInstance()));
        } else {
            CONTROLLER.activatePointed(desc, null, simple, entryKey, 0, anchor,
                    unseatedValidity(capturedLevel, inCarriage, targetId, cell, consolePos, kind, anchor),
                    () -> isUnseatedCaptureAllowed(Minecraft.getInstance()));
        }
    }

    /** Returns the active seated cab context for {@link DrivingConsoleHud}, or {@code null} when not seated-capturing. */
    public static ActiveCab activeCabContext() {
        Minecraft mc = Minecraft.getInstance();
        if (!NeoForgeRayPickClientHooks.isGameplayActive(mc) || !CONTROLLER.isSeatedCapture()) {
            return null;
        }
        Optional<ConsoleDescriptor> activeOpt = CONTROLLER.activeConsole();
        if (activeOpt.isEmpty()) {
            return null;
        }
        ConsoleDescriptor cab = activeOpt.get();
        return buildContext(cab.trainId(), cab.targetId(), NeoForgeLevelBlockSpace.toBlockPos(cab.cell()),
                cab.inCarriage(), CONTROLLER.activeSimple());
    }

    private static ActiveCab buildContext(UUID trainId, UUID carriageId, BlockPos consolePos,
                                          boolean inCarriage, boolean simple) {
        double fallbackKmh = 0.0;
        if (inCarriage) {
            var poseOpt = NeoForgeConsistClientBridge.latestCarriagePose(carriageId);
            if (poseOpt.isPresent()) {
                fallbackKmh = Math.abs(poseOpt.get().speedMps()) * 3.6;
            }
        }
        CabDisplayState effective = CabDmiClientState.forTrain(trainId)
                .map(CabDmiClientState.Entry::displayState).orElseGet(() -> CabDisplayState.speedOnly(0));
        if (inCarriage) {
            Cell cell = NeoForgeLevelBlockSpace.toCell(consolePos);
            boolean automatic = !simple && syncedHandleStateForCab(carriageId, cell).map(HandleState::automatic)
                    .orElseGet(() -> NeoForgeConsistClientBridge.clientBody(carriageId)
                            .map(body -> body.cells().get(cell)).flatMap(st -> st.payloadAs(ConsoleCellData.class))
                            .map(ConsoleCellData::automatic).orElse(false));
            effective = effective.forDesk(fallbackKmh, automatic);
        }
        return new ActiveCab(trainId, carriageId, consolePos, inCarriage, simple, effective, fallbackKmh);
    }

    // =========================================================================
    // Event Hooks & Single-Funnel InputBridge Implementations
    // =========================================================================

    private static void onRenderFramePre(RenderFrameEvent.Pre event) {
        invalidatePointerCache();
    }

    private static void invalidatePointerCache() {
        pointerFrameId++;
        cachedControlFrame = -1L;
        cachedControlNativeHit = null;
        cachedControlEye = null;
        cachedControlLook = null;
        cachedControlHit = null;
    }

    private static void handleClientTickPre(Minecraft mc) {
        if (mc == null) return;
        boolean gameplay = NeoForgeRayPickClientHooks.isGameplayActive(mc);
        boolean blocked = NeoForgeRayPickClientHooks.isInputBlocked(mc);
        long gameTime = mc.level != null ? mc.level.getGameTime() : 0L;
        BiPredicate<Device, Integer> down = NeoForgeRayPickClientHooks.physicallyDown(mc);

        // Seated auto-enter / dismount detection matching SurfaceInputClient.tick
        Entity vehicle = mc.player != null ? mc.player.getVehicle() : null;
        if (gameplay && !blocked && vehicle instanceof HexieSeatEntity seat && seat.isCabSeat()) {
            boolean inCarriage = seat.cabCarriageId().isPresent();
            BlockPos consolePos = seat.cabConsolePos();
            Cell cell = NeoForgeLevelBlockSpace.toCell(consolePos);
            UUID targetId = inCarriage ? seat.cabCarriageId().get() : seat.getUUID();
            String dimId = mc.level.dimension().location().toString();
            UUID trainId = seat.cabTrainId().orElseGet(
                    () -> inCarriage ? targetId : CabServerSessionManager.ConsoleKey.benchTrainId(dimId, cell));
            ConsoleKind kind = resolveConsoleKindOrNull(mc, inCarriage, targetId, cell);
            if (kind != null) {
                Face facing = resolveConsoleFace(mc, inCarriage, targetId, cell);
                ConsoleDescriptor desc = new ConsoleDescriptor(inCarriage, trainId, targetId, cell, facing, kind, true);
                Vec anchor = new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
                CONTROLLER.tryAutoEnterSeated(
                        desc,
                        seat.isSimpleCab(),
                        true,
                        false,
                        gameTime,
                        anchor,
                        seatedValidity(mc.level, seat, inCarriage, targetId, consolePos, kind),
                        () -> NeoForgeRayPickClientHooks.isGameplayActive(Minecraft.getInstance())
                                && !NeoForgeRayPickClientHooks.isInputBlocked(Minecraft.getInstance()));
            }
        } else if (!blocked) {
            CONTROLLER.tryAutoEnterSeated(null, false, gameplay, false, gameTime, Vec.ZERO, () -> false, () -> false);
        }

        // Single tick call driving CaptureSession heartbeats, STEP_HOLD repeater, and active handle drag
        CONTROLLER.tick(gameplay, blocked, gameTime, down, () -> activeDragFits(mc));
        CONTROLLER.tickVisualHandles(1.0);

        // Claimed KeyMapping suppression & cursor grab synchronization (verbatim SurfaceInputClient.java:103-116)
        if (CONTROLLER.isCapturing() && gameplay && !blocked) {
            Set<InputConstants.Key> claimed = new HashSet<>();
            for (Binding binding : CONTROLLER.activeBindings()) {
                InputConstants.Key k = toInputKey(binding);
                if (k != null) claimed.add(k);
            }
            for (InputConstants.Key old : Set.copyOf(SUPPRESSED_KEYS)) {
                if (!claimed.contains(old)) {
                    KeyMapping.set(old, isInputKeyDown(mc, old));
                }
            }
            for (InputConstants.Key key : claimed) {
                KeyMapping.set(key, false);
            }
            SUPPRESSED_KEYS.clear();
            SUPPRESSED_KEYS.addAll(claimed);

            boolean releaseCursor = CONTROLLER.shouldReleaseCursor();
            if (releaseCursor && mc.mouseHandler.isMouseGrabbed()) {
                mc.mouseHandler.releaseMouse();
                mouseReleasedByCab = true;
            } else if (!releaseCursor && !mc.mouseHandler.isMouseGrabbed()) {
                mc.mouseHandler.handleAccumulatedMovement();
                mc.mouseHandler.grabMouse();
                mouseReleasedByCab = false;
            }
        } else {
            releaseSuppressedMappings(mc, gameplay && !blocked);
            if (!CONTROLLER.isDragging() && mouseReleasedByCab) {
                regrabMouseIfNeeded(mc);
            }
        }
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            CONTROLLER.resetCrh2KeyHint();
            return;
        }
        if (CONTROLLER.isSeatedCapture()
                && CONTROLLER.activeConsole().isPresent()
                && mc.player.getVehicle() instanceof HexieSeatEntity seat
                && seat.isCabSeat()) {
            ConsoleDescriptor desc = CONTROLLER.activeConsole().get();
            Cell seatCell = NeoForgeLevelBlockSpace.toCell(seat.blockPosition());
            boolean blocked = NeoForgeRayPickClientHooks.isInputBlocked(mc);
            CONTROLLER.tickCrh2KeyHint(desc, seatCell, CONTROLLER.activeSimple(), blocked, mc.options.hideGui);
        } else {
            CONTROLLER.resetCrh2KeyHint();
        }
    }

    private static boolean handleKeyPress(Minecraft mc, int key, int scanCode, int action) {
        boolean pressed = action == GLFW.GLFW_PRESS;
        boolean repeat = action == GLFW.GLFW_REPEAT;
        boolean gameplay = NeoForgeRayPickClientHooks.isGameplayActive(mc);
        boolean blocked = NeoForgeRayPickClientHooks.isInputBlocked(mc);
        return CONTROLLER.onKey(
                key,
                scanCode,
                pressed,
                repeat,
                gameplay,
                blocked,
                NeoForgeRayPickClientHooks.physicallyDown(mc),
                keyCode -> findPointedEntry(mc, keyCode));
    }

    private static boolean handleMouseButton(Minecraft mc, int button, boolean pressed) {
        if (!CONTROLLER.isDragging()
                && (!NeoForgeRayPickClientHooks.isGameplayActive(mc) || NeoForgeRayPickClientHooks.isInputBlocked(mc))) {
            return false;
        }
        return CONTROLLER.onMouseButton(button, pressed, NeoForgeRayPickClientHooks.physicallyDown(mc));
    }

    private static boolean handleMouseScroll(Minecraft mc, double scrollDeltaY) {
        if (!NeoForgeRayPickClientHooks.isGameplayActive(mc) || NeoForgeRayPickClientHooks.isInputBlocked(mc)) {
            return false;
        }
        return CONTROLLER.onScroll(scrollDeltaY, NeoForgeRayPickClientHooks.physicallyDown(mc));
    }

    /** Optional external predicate allowing compat layers to bypass console direct-click (e.g. Create ScheduleItem). */
    @FunctionalInterface
    public interface ExternalDirectClickBypassPredicate {
        boolean shouldBypass(Minecraft mc, InteractionHand hand, boolean sneaking);
    }

    private static volatile ExternalDirectClickBypassPredicate externalDirectClickBypass;

    public static void setExternalDirectClickBypassPredicate(ExternalDirectClickBypassPredicate predicate) {
        externalDirectClickBypass = predicate;
    }

    public static boolean shouldBypassDirectClick(Minecraft mc, InteractionHand hand, boolean sneaking) {
        ExternalDirectClickBypassPredicate pred = externalDirectClickBypass;
        return pred != null && pred.shouldBypass(mc, hand, sneaking);
    }

    /**
     * HIGHEST-priority interaction hook:
     * <ul>
     *   <li>Suppresses vanilla use/attack while dragging a handle (verbatim {@code SurfaceInteraction.interaction});</li>
     *   <li>Executes unseated {@code directClick} on console controls (button {@code OPERATE} or handle drag
     *       {@code BEGIN}/{@code UPDATE}/{@code END} without activating full capture), canceling the event
     *       and suppressing arm swing (Directive 6).</li>
     * </ul>
     */
    private static void onInteractionTriggered(InputEvent.InteractionKeyMappingTriggered event) {
        if (CONTROLLER.isDragging()) {
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        if (!event.isUseItem()) return;
        Minecraft mc = Minecraft.getInstance();
        boolean gameplay = NeoForgeRayPickClientHooks.isGameplayActive(mc);
        boolean blocked = NeoForgeRayPickClientHooks.isInputBlocked(mc);
        if (!gameplay || blocked) return;

        boolean sneaking = mc.player != null && mc.player.isShiftKeyDown();
        if (shouldBypassDirectClick(mc, event.getHand(), sneaking)) {
            return;
        }

        invalidatePointerCache();
        PointedControlHit hit = pickPointedConsoleControl(mc);
        if (hit == null) return;

        InputConstants.Key useKey = mc.options.keyUse.getKey();
        Device useDevice = useKey.getType() == InputConstants.Type.MOUSE ? Device.MOUSE : Device.KEY;
        long gameTime = mc.level != null ? mc.level.getGameTime() : 0L;
        boolean offhand = event.getHand() == InteractionHand.OFF_HAND;

        directClickActive = true;
        directClickOffhand = offhand;
        DirectClickResult result;
        try {
            result = CONTROLLER.directClick(
                    true,
                    false,
                    useDevice,
                    useKey.getValue(),
                    hit.descriptor(),
                    hit.controlPick(),
                    hit.state(),
                    gameTime,
                    NeoForgeRayPickClientHooks.physicallyDown(mc));
        } finally {
            directClickActive = false;
            directClickOffhand = false;
        }
        if (result.consumed()) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    /** Override #5: exact {@code LOWEST}-priority perspective zoom ({@code 2 * atan(tan(fov / 2) / zoom)}). */
    private static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov() || event.getRenderer().isPanoramicMode()) return;
        double zoomed = CONTROLLER.zoomedFovDegrees(event.getFOV());
        if (CONTROLLER.zoom() != CabCaptureController.DEFAULT_ZOOM) {
            event.setFOV(zoomed);
        }
    }

    /** P1-12: honors {@link willow.train.hexie.base.picking.ControlInputLayout.View#hideHands()} via {@link RenderArmEvent}. */
    private static void onRenderArm(RenderArmEvent event) {
        if (CONTROLLER.hideHands() && event.getPlayer() == Minecraft.getInstance().player) {
            event.setCanceled(true);
        }
    }

    /** Hides ONLY {@code HOTBAR}, {@code SELECTED_ITEM_NAME}, and {@code CROSSHAIR} (never XP bar). */
    private static void onRenderGuiLayerPre(RenderGuiLayerEvent.Pre event) {
        var name = event.getName();
        if (CONTROLLER.hideHotbar() && (name.equals(VanillaGuiLayers.HOTBAR)
                || name.equals(VanillaGuiLayers.SELECTED_ITEM_NAME))) {
            event.setCanceled(true);
            return;
        }
        if (CONTROLLER.hideCrosshair() && name.equals(VanillaGuiLayers.CROSSHAIR)) {
            event.setCanceled(true);
        }
    }

    /** Renders active {@link SurfaceHandleDrag} OR delegates caption selection to {@code :core} {@link CabCaptureController#evaluateCaption}. */
    private static void onRenderGuiPost(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean gameplay = NeoForgeRayPickClientHooks.isGameplayActive(mc);
        boolean blocked = NeoForgeRayPickClientHooks.isInputBlocked(mc);
        if (!gameplay || blocked || mc.options.hideGui) return;

        if (CONTROLLER.isDragging()) {
            SurfaceHandleDrag view = activeDragView;
            if (view == null || !view.fits(mc.getWindow())) {
                CONTROLLER.finishDrag(true);
                return;
            }
            view.render(mc, event.getGuiGraphics());
            return;
        }

        ControlPick capturedHover = null;
        ControlPick unseatedHover = null;
        ControlState unseatedState = null;
        PointedEntryCandidate pointedEntry = null;

        if (CONTROLLER.isCapturing()) {
            Optional<ConsoleDescriptor> activeOpt = CONTROLLER.activeConsole();
            if (activeOpt.isPresent()) {
                ConsoleDescriptor active = activeOpt.get();
                ControlState activeState = controlStateForConsole(mc, active);
                if (!active.inCarriage() && !SYNCED_CAB_KEYS.contains(active.key())) {
                    CONTROLLER.onServerControlState(active.key(), activeState);
                }
                capturedHover = pickActiveConsoleControl(mc, active, CONTROLLER.pointerMode(), activeState).orElse(null);
            }
        } else {
            long gameTick = mc.level != null ? mc.level.getGameTime() : Long.MIN_VALUE;
            if (gameTick != cachedHudHoverGameTick) {
                cachedHudHoverGameTick = gameTick;
                PointedControlHit hit = pickPointedConsoleControl(mc);
                cachedHudControlHit = hit;
                cachedHudEntryHit = hit == null ? findPointedEntry(mc, null) : null;
            }
            if (cachedHudControlHit != null) {
                unseatedHover = cachedHudControlHit.controlPick();
                unseatedState = cachedHudControlHit.state();
            } else {
                pointedEntry = cachedHudEntryHit;
            }
        }

        Optional<CaptionSpec> caption = CONTROLLER.evaluateCaption(
                true,
                false,
                false,
                NeoForgeRayPickClientHooks.physicallyDown(mc),
                capturedHover,
                unseatedHover,
                unseatedState,
                pointedEntry);
        caption.ifPresent(spec -> SurfaceControlCaption.render(mc, event.getGuiGraphics(), spec));
    }

    private static void onScreenOpening(ScreenEvent.Opening event) {
        if (event.getNewScreen() != null) {
            CONTROLLER.onScreenOpening();
        }
    }

    private static void handleLoggingOut() {
        CONTROLLER.reset();
        CabDmiClientState.clearSession();
        SYNCED_CAB_KEYS.clear();
        activeDragView = null;
        activeDragOffhand = false;
        directClickActive = false;
        directClickOffhand = false;
        mouseReleasedByCab = false;
        SUPPRESSED_KEYS.clear();
        CONSOLE_CELLS_CACHE.clear();
        cachedEntryFrame = -1L;
        cachedEntryHit = null;
        cachedHudHoverGameTick = Long.MIN_VALUE;
        cachedHudControlHit = null;
        cachedHudEntryHit = null;
        invalidatePointerCache();
    }

    // =========================================================================
    // Ray Picking (Captured Pointer/Look, Unseated Hover/directClick, Pointed 'E' Entry)
    // =========================================================================

    private static Optional<ControlPick> pickActiveConsoleControl(
            Minecraft mc, ConsoleDescriptor desc, boolean pointerMode, ControlState state) {
        if (mc == null || mc.player == null || mc.level == null || desc == null
                || desc.kind() == ConsoleKind.CRH2A_STANDARD) {
            return Optional.empty();
        }
        SurfaceRay worldRay = buildCameraPointerRay(mc, pointerMode);
        double reach = mc.player.blockInteractionRange();
        float partial = partialTick(mc);
        double animTime = mc.level.getGameTime() + partial;
        ControlSurface.Animation anim = CONTROLLER.animationFor(desc.key(), animTime);

        if (desc.inCarriage()) {
            Optional<RenderPose> poseOpt = NeoForgeConsistClientBridge.interpolatedRenderPose(desc.targetId(), partial);
            if (poseOpt.isEmpty()) return Optional.empty();
            return CabConsoleGeometry.pickCarriage(
                    desc.kind(), desc.facing(), desc.cell(), poseOpt.get(), worldRay, reach, state, anim)
                    .map(hit -> toControlPick(mc, hit, pointerMode));
        }
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(desc.cell());
        if (!NeoForgeRayPickBridge.isChunkLoaded(mc.level, pos)) {
            return Optional.empty();
        }
        return CabConsoleGeometry.pickWorld(
                desc.kind(), desc.facing(), desc.cell(), worldRay, reach, state, anim)
                .map(hit -> toControlPick(mc, hit, pointerMode));
    }

    private static PointedControlHit pickPointedConsoleControl(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null) return null;
        float partial = partialTick(mc);
        Vec3 eye = playerRenderEye(mc, partial);
        Vec3 look = mc.player.getViewVector(partial);
        if (cachedControlFrame == pointerFrameId
                && cachedControlNativeHit == mc.hitResult
                && eye.equals(cachedControlEye)
                && look.equals(cachedControlLook)) {
            return cachedControlHit;
        }
        cachedControlFrame = pointerFrameId;
        cachedControlNativeHit = mc.hitResult;
        cachedControlEye = eye;
        cachedControlLook = look;
        cachedControlHit = computePointedConsoleControl(mc, eye, look, partial);
        return cachedControlHit;
    }

    private static PointedControlHit computePointedConsoleControl(Minecraft mc, Vec3 eye, Vec3 look, float partial) {
        SurfaceRay worldRay = NeoForgeRayPickBridge.toSurfaceRay(eye, look);
        if (worldRay == null) return null;
        double reach = mc.player.blockInteractionRange();
        if (!Double.isFinite(reach) || reach <= 0.0) return null;

        BlockPos vanillaBlockPos = null;
        double vanillaDist = Double.POSITIVE_INFINITY;
        if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            vanillaBlockPos = bhr.getBlockPos();
            vanillaDist = bhr.getLocation().distanceTo(eye);
        }

        double bestDist = reach;
        PointedControlHit best = null;
        double animTime = mc.level.getGameTime() + partial;
        Vec eyeVec = NeoForgeRayPickBridge.toVec(eye);
        Vec dirVec = worldRay.direction();

        // 1. Moving carriage driving consoles (cached console cell index per carriage revision!)
        for (ClientCarriagePose pose : NeoForgeConsistClientBridge.allCurrentPoses()) {
            Vec posVec = pose.bodyPose().worldPosition();
            double dx = posVec.x() - eye.x;
            double dy = posVec.y() - eye.y;
            double dz = posVec.z() - eye.z;
            if (dx * dx + dy * dy + dz * dz > CARRIAGE_BROADPHASE_RADIUS_SQ) continue;

            var bodyOpt = NeoForgeConsistClientBridge.clientBody(pose.carriageId());
            if (bodyOpt.isEmpty()) continue;
            List<CachedConsoleCell> consoles = consolesForCarriage(pose.carriageId(), bodyOpt.get());
            if (consoles.isEmpty()) continue;

            var renderPoseOpt = NeoForgeConsistClientBridge.interpolatedRenderPose(pose.carriageId(), partial);
            if (renderPoseOpt.isEmpty()) continue;
            RenderPose renderPose = renderPoseOpt.get();
            Pose spatialPose = NeoForgeConsistClientBridge.interpolatedSpatialPose(pose.carriageId(), partial)
                    .orElse(null);
            if (spatialPose == null) continue;
            Optional<ConsistPickTarget.HitPayload> carriageBlockHit = null;

            for (int ci = 0, cn = consoles.size(); ci < cn; ci++) {
                CachedConsoleCell cc = consoles.get(ci);
                Cell cell = cc.cell();
                Face face = cc.face();
                ConsoleKind kind = cc.kind();
                ConsoleDescriptor desc = new ConsoleDescriptor(
                        true, pose.trainId(), pose.carriageId(), cell, face, kind, false);
                ControlState state = CONTROLLER.controlStateFor(desc);
                ControlSurface.Animation anim = CONTROLLER.animationFor(desc.key(), animTime);

                Optional<CabConsoleGeometry.ControlHit> hitOpt = CabConsoleGeometry.pickCarriage(
                        kind, face, cell, renderPose, worldRay, bestDist, state, anim);
                if (hitOpt.isEmpty()) continue;

                CabConsoleGeometry.ControlHit hit = hitOpt.get();
                if (vanillaDist + OBSTRUCTION_EPS < hit.distance()) continue;

                if (carriageBlockHit == null) {
                    carriageBlockHit = ConsistPickTarget.raycastVolumes(
                            pose.trainId(), pose.carriageId(), spatialPose,
                            NeoForgeConsistClientBridge.pickVolumes(pose.carriageId(), bodyOpt.get()),
                            eyeVec, dirVec, reach);
                }
                if (carriageBlockHit.isPresent()) {
                    ConsistPickTarget.HitPayload blockHit = carriageBlockHit.get();
                    if (!blockHit.localCell().equals(cell)
                            && blockHit.subPart() != PickSubPart.CONSOLE
                            && blockHit.subPart() != PickSubPart.SEAT) {
                        double obstructDist = ConsistPickTarget.distanceToLocalHit(
                                spatialPose, blockHit.localPoint(), eyeVec);
                        if (obstructDist + OBSTRUCTION_EPS < hit.distance()) continue;
                    }
                }
                if (hit.distance() < bestDist) {
                    bestDist = hit.distance();
                    best = new PointedControlHit(desc, toControlPick(mc, hit, false), state, hit.distance());
                }
            }
        }

        // 2. Static world driving consoles (LevelChunkSection palette-culled: O(1) skip for 99.9% of chunks!)
        ClientLevel level = mc.level;
        Vec3 end = eye.add(look.normalize().scale(bestDist));
        List<BlockPos> worldConsoles = collectWorldConsolePositions(level, new AABB(eye, end).inflate(2.0));
        if (!worldConsoles.isEmpty()) {
            String dimId = level.dimension().location().toString();
            for (int wi = 0, wn = worldConsoles.size(); wi < wn; wi++) {
                BlockPos pos = worldConsoles.get(wi);
                BlockState state = level.getBlockState(pos);
                ConsoleKind kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
                if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) continue;

                Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
                Face face = horizontalFacing(state);
                UUID benchTrainId = CabServerSessionManager.ConsoleKey.benchTrainId(dimId, cell);
                ConsoleDescriptor desc = new ConsoleDescriptor(
                        false, benchTrainId, CabCaptureController.NO_CARRIAGE, cell, face, kind, false);
                ControlState cs = resolveStaticWorldControlState(level, pos, cell, kind, desc);
                ControlSurface.Animation anim = CONTROLLER.animationFor(desc.key(), animTime);

                Optional<CabConsoleGeometry.ControlHit> hitOpt = CabConsoleGeometry.pickWorld(
                        kind, face, cell, worldRay, bestDist, cs, anim);
                if (hitOpt.isEmpty()) continue;

                CabConsoleGeometry.ControlHit hit = hitOpt.get();
                if (vanillaBlockPos != null && !vanillaBlockPos.equals(pos)
                        && vanillaDist + OBSTRUCTION_EPS < hit.distance()) {
                    continue;
                }
                if (hit.distance() < bestDist) {
                    bestDist = hit.distance();
                    best = new PointedControlHit(desc, toControlPick(mc, hit, false), cs, hit.distance());
                }
            }
        }
        return best;
    }

    /**
     * Resolves nearest uncaptured {@link willow.train.hexie.base.picking.ControlInputLayout.Entry}
     * (Directive 6 Item 1): passing {@code entryKey == 'E'} searches capture entry bounds; passing
     * {@code entryKey == null} searches entry presentation hints only.
     */
    private static PointedEntryCandidate findPointedEntry(Minecraft mc, Integer entryKey) {
        if (mc == null || mc.player == null || mc.level == null) return null;
        if (entryKey != null && entryKey != CabControlLayouts.ENTRY_KEY) return null;
        float partial = partialTick(mc);
        Vec3 eye = playerRenderEye(mc, partial);
        Vec3 look = mc.player.getViewVector(partial);
        if (entryKey == null && cachedEntryFrame == pointerFrameId
                && eye.equals(cachedEntryEye) && look.equals(cachedEntryLook)) {
            return cachedEntryHit;
        }
        SurfaceRay worldRay = NeoForgeRayPickBridge.toSurfaceRay(eye, look);
        if (worldRay == null) return null;
        double reach = mc.player.blockInteractionRange();
        if (!Double.isFinite(reach) || reach <= 0.0) return null;

        BlockPos vanillaBlockPos = null;
        double vanillaDist = Double.POSITIVE_INFINITY;
        if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            vanillaBlockPos = bhr.getBlockPos();
            vanillaDist = bhr.getLocation().distanceTo(eye);
        }

        PointedControlHit controlSelection = pickPointedConsoleControl(mc);
        PointedEntryCandidate nearest = null;
        ClientLevel capturedLevel = mc.level;
        Vec eyeVec = NeoForgeRayPickBridge.toVec(eye);
        Vec dirVec = worldRay.direction();

        // 1. Moving carriage driving consoles (cached console cell index per carriage revision!)
        for (ClientCarriagePose pose : NeoForgeConsistClientBridge.allCurrentPoses()) {
            Vec posVec = pose.bodyPose().worldPosition();
            double dx = posVec.x() - eye.x;
            double dy = posVec.y() - eye.y;
            double dz = posVec.z() - eye.z;
            if (dx * dx + dy * dy + dz * dz > CARRIAGE_BROADPHASE_RADIUS_SQ) continue;

            var bodyOpt = NeoForgeConsistClientBridge.clientBody(pose.carriageId());
            if (bodyOpt.isEmpty()) continue;
            List<CachedConsoleCell> consoles = consolesForCarriage(pose.carriageId(), bodyOpt.get());
            if (consoles.isEmpty()) continue;

            Pose spatialPose = NeoForgeConsistClientBridge.interpolatedSpatialPose(pose.carriageId(), partial)
                    .orElse(null);
            if (spatialPose == null) continue;
            Optional<ConsistPickTarget.HitPayload> carriageBlockHit = null;

            for (int ci = 0, cn = consoles.size(); ci < cn; ci++) {
                CachedConsoleCell cc = consoles.get(ci);
                Cell cell = cc.cell();
                Face face = cc.face();
                ConsoleKind kind = cc.kind();
                ConsoleDescriptor desc = new ConsoleDescriptor(
                        true, pose.trainId(), pose.carriageId(), cell, face, kind, false);
                boolean simple = CONTROLLER.isSimpleMode(desc.key(), false);

                Optional<PointedEntryCandidate> pickedOpt = CabCaptureController.pickPointedEntry(
                        desc, simple, worldRay, reach, spatialPose, entryKey, null, null);
                if (pickedOpt.isEmpty()) continue;

                PointedEntryCandidate raw = pickedOpt.get();
                if (vanillaDist + OBSTRUCTION_EPS < raw.distance()) continue;
                if (controlSelection != null && !controlSelection.descriptor().key().equals(desc.key())
                        && controlSelection.distance() < raw.distance()) {
                    continue;
                }
                if (carriageBlockHit == null) {
                    carriageBlockHit = ConsistPickTarget.raycastVolumes(
                            pose.trainId(), pose.carriageId(), spatialPose,
                            NeoForgeConsistClientBridge.pickVolumes(pose.carriageId(), bodyOpt.get()),
                            eyeVec, dirVec, reach);
                }
                if (carriageBlockHit.isPresent()) {
                    ConsistPickTarget.HitPayload blockHit = carriageBlockHit.get();
                    if (!blockHit.localCell().equals(cell)
                            && blockHit.subPart() != PickSubPart.CONSOLE
                            && blockHit.subPart() != PickSubPart.SEAT) {
                        double obstructDist = ConsistPickTarget.distanceToLocalHit(
                                spatialPose, blockHit.localPoint(), eyeVec);
                        if (obstructDist + OBSTRUCTION_EPS < raw.distance()) continue;
                    }
                }
                if (nearest == null || raw.distance() < nearest.distance()) {
                    nearest = new PointedEntryCandidate(
                            raw.descriptor(),
                            raw.layout(),
                            raw.simple(),
                            raw.entry(),
                            raw.distance(),
                            raw.hitPoint(),
                            raw.blockLocalPoint(),
                            unseatedValidity(capturedLevel, true, pose.carriageId(), cell,
                                    NeoForgeLevelBlockSpace.toBlockPos(cell), kind, raw.hitPoint()),
                            () -> isUnseatedCaptureAllowed(Minecraft.getInstance()));
                }
            }
        }

        // 2. Static world driving consoles (LevelChunkSection palette-culled!)
        Vec3 end = eye.add(look.normalize().scale(reach));
        List<BlockPos> worldConsoles = collectWorldConsolePositions(capturedLevel, new AABB(eye, end).inflate(2.0));
        if (!worldConsoles.isEmpty()) {
            String dimId = capturedLevel.dimension().location().toString();
            for (int wi = 0, wn = worldConsoles.size(); wi < wn; wi++) {
                BlockPos pos = worldConsoles.get(wi);
                BlockState state = capturedLevel.getBlockState(pos);
                ConsoleKind kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
                if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) continue;

                Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
                Face face = horizontalFacing(state);
                UUID benchTrainId = CabServerSessionManager.ConsoleKey.benchTrainId(dimId, cell);
                ConsoleDescriptor desc = new ConsoleDescriptor(
                        false, benchTrainId, CabCaptureController.NO_CARRIAGE, cell, face, kind, false);
                boolean simple = CONTROLLER.isSimpleMode(desc.key(), false);

                Optional<PointedEntryCandidate> pickedOpt = CabCaptureController.pickPointedEntry(
                        desc, simple, worldRay, reach, (Pose) null, entryKey, null, null);
                if (pickedOpt.isEmpty()) continue;

                PointedEntryCandidate raw = pickedOpt.get();
                if (vanillaBlockPos != null && !vanillaBlockPos.equals(pos)
                        && vanillaDist + OBSTRUCTION_EPS < raw.distance()) {
                    continue;
                }
                if (controlSelection != null && !controlSelection.descriptor().key().equals(desc.key())
                        && controlSelection.distance() < raw.distance()) {
                    continue;
                }
                if (nearest == null || raw.distance() < nearest.distance()) {
                    nearest = new PointedEntryCandidate(
                            raw.descriptor(),
                            raw.layout(),
                            raw.simple(),
                            raw.entry(),
                            raw.distance(),
                            raw.hitPoint(),
                            raw.blockLocalPoint(),
                            unseatedValidity(capturedLevel, false, CabCaptureController.NO_CARRIAGE,
                                    cell, pos, kind, raw.hitPoint()),
                            () -> isUnseatedCaptureAllowed(Minecraft.getInstance()));
                }
            }
        }
        if (entryKey == null) {
            cachedEntryFrame = pointerFrameId;
            cachedEntryEye = eye;
            cachedEntryLook = look;
            cachedEntryHit = nearest;
        }
        return nearest;
    }

    private static SurfaceRay buildCameraPointerRay(Minecraft mc, boolean pointerMode) {
        var camera = mc.gameRenderer.getMainCamera();
        Window window = mc.getWindow();
        Vec3 camPos = camera.getPosition();
        var q = camera.rotation();
        return CabCaptureController.pointerRay(
                new Vec(camPos.x, camPos.y, camPos.z),
                new Quat(q.x, q.y, q.z, q.w),
                pointerMode,
                mc.mouseHandler.xpos(),
                mc.mouseHandler.ypos(),
                window.getScreenWidth(),
                window.getScreenHeight(),
                window.getWidth(),
                window.getHeight(),
                CONTROLLER.renderedFovDegrees());
    }

    private static ControlPick toControlPick(Minecraft mc, CabConsoleGeometry.ControlHit hit, boolean pointerMode) {
        Vec hostSpacePoint = new Vec(
                hit.cell().x() + hit.blockLocalPoint().x(),
                hit.cell().y() + hit.blockLocalPoint().y(),
                hit.cell().z() + hit.blockLocalPoint().z());
        Window window = mc.getWindow();
        int guiW = Math.max(1, window.getGuiScaledWidth());
        int guiH = Math.max(1, window.getGuiScaledHeight());
        double normX = pointerMode ? mc.mouseHandler.xpos() / Math.max(1, window.getScreenWidth()) : 0.5;
        double normY = pointerMode ? mc.mouseHandler.ypos() / Math.max(1, window.getScreenHeight()) : 0.5;
        boolean horizontal = hit.control() instanceof BlockControl.Handle h
                && h.dragSpec().axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        double anchor = horizontal ? normX * guiW : normY * guiH;
        int extent = horizontal ? guiW : guiH;
        return new ControlPick(hit.control(), hostSpacePoint, anchor, extent, normX, normY);
    }

    // =========================================================================
    // Validity, State Resolution & Mouse/Key Helpers
    // =========================================================================

    private static StaticWorldGeometricPickTarget.ConsolePoseState resolveStaticConsolePose(
            ClientLevel level, BlockPos pos, BlockState state, ConsoleKind kind, float partialTick) {
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        String dimId = level.dimension().location().toString();
        UUID benchTrainId = CabServerSessionManager.ConsoleKey.benchTrainId(dimId, cell);
        Face face = horizontalFacing(state);
        ConsoleDescriptor desc = new ConsoleDescriptor(
                false, benchTrainId, CabCaptureController.NO_CARRIAGE, cell, face, kind, false);
        ControlState cs = resolveStaticWorldControlState(level, pos, cell, kind, desc);
        ControlSurface.Animation anim = CONTROLLER.animationFor(desc.key(), level.getGameTime() + partialTick);
        return new StaticWorldGeometricPickTarget.ConsolePoseState(cs, anim);
    }

    private static ControlState controlStateForConsole(Minecraft mc, ConsoleDescriptor desc) {
        if (desc == null) return ControlState.EMPTY;
        if (!desc.inCarriage() && mc != null && mc.level != null) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(desc.cell());
            return resolveStaticWorldControlState(mc.level, pos, desc.cell(), desc.kind(), desc);
        }
        if (desc.inCarriage() && !SYNCED_CAB_KEYS.contains(desc.key())) {
            Optional<ControlState> fromBody = NeoForgeConsistClientBridge.clientBody(desc.targetId())
                    .map(body -> body.cells().get(desc.cell()))
                    .flatMap(st -> st.payloadAs(ConsoleCellData.class))
                    .map(data -> CabConsoleGeometry.surfaceState(desc.kind(),
                            CabServerSessionManager.fromConsoleCellData(data, desc.kind())));
            if (fromBody.isPresent()) {
                return fromBody.get();
            }
        }
        return CONTROLLER.controlStateFor(desc);
    }

    private static ControlState resolveStaticWorldControlState(
            ClientLevel level, BlockPos pos, Cell cell, ConsoleKind kind, ConsoleDescriptor desc) {
        if (SYNCED_CAB_KEYS.contains(desc.key())) {
            return CONTROLLER.controlStateFor(desc);
        }
        if (NeoForgeRayPickBridge.blockEntityIfLoaded(level, pos)
                instanceof willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlockEntity be) {
            ControlState surface = be.surfaceState();
            if (surface != null && !surface.positions().isEmpty()) {
                return surface;
            }
            HandleState hs = be.handleState();
            return (hs != null ? hs : HandleState.NEUTRAL).toControlState(kind);
        }
        return CONTROLLER.controlStateFor(desc);
    }

    private static BlockControl currentControlForDrag(Minecraft mc, DragSession drag) {
        if (mc == null || mc.player == null || mc.level == null || drag == null) return null;
        if (!NeoForgeRayPickClientHooks.isGameplayActive(mc)) return null;
        ConsoleDescriptor desc = drag.descriptor();
        if (desc.seated() && !(mc.player.getVehicle() instanceof HexieSeatEntity)) {
            return null;
        }
        if (desc.inCarriage()) {
            var bodyOpt = NeoForgeConsistClientBridge.clientBody(desc.targetId());
            var poseOpt = NeoForgeConsistClientBridge.interpolatedSpatialPose(desc.targetId(), partialTick(mc));
            if (bodyOpt.isEmpty() || poseOpt.isEmpty()) return null;
            BlockStateData cellState = bodyOpt.get().cells().get(desc.cell());
            if (cellState == null || !cellState.blockId().path().endsWith("_driving_console")) return null;
            ConsoleKind liveKind = ConsoleKind.fromBlockPath(cellState.blockId().path());
            if (liveKind != desc.kind()) return null;
            if (!desc.seated()) {
                Vec worldHit = poseOpt.get().transform(drag.hitPoint());
                Vec3 eye = playerRenderEye(mc, partialTick(mc));
                double reach = mc.player.blockInteractionRange();
                if (eye.distanceToSqr(worldHit.x(), worldHit.y(), worldHit.z()) > reach * reach) {
                    return null;
                }
            }
            return CabControlLayouts.physicalControlForConsole(liveKind, drag.handle().id());
        }
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(desc.cell());
        if (!NeoForgeRayPickBridge.isChunkLoaded(mc.level, pos)) return null;
        ConsoleKind liveKind = NeoForgeRayPickBridge.resolveConsoleKind(mc.level.getBlockState(pos));
        if (liveKind != desc.kind()) return null;
        if (!desc.seated()) {
            Vec hit = drag.hitPoint();
            Vec3 eye = playerRenderEye(mc, partialTick(mc));
            double reach = mc.player.blockInteractionRange();
            if (eye.distanceToSqr(hit.x(), hit.y(), hit.z()) > reach * reach) {
                return null;
            }
        }
        return CabControlLayouts.physicalControlForConsole(liveKind, drag.handle().id());
    }

    private static boolean activeDragFits(Minecraft mc) {
        return mc != null
                && mc.getWindow() != null
                && activeDragView != null
                && activeDragView.fits(mc.getWindow());
    }

    private static boolean isUnseatedCaptureAllowed(Minecraft mc) {
        return NeoForgeRayPickClientHooks.isGameplayActive(mc)
                && !NeoForgeRayPickClientHooks.isInputBlocked(mc)
                && mc.player.mayBuild();
    }

    private static BooleanSupplier seatedValidity(
            ClientLevel capturedLevel, Entity capturedSeat, boolean inCarriage,
            UUID targetId, BlockPos consolePos, ConsoleKind kind) {
        return () -> {
            Minecraft m = Minecraft.getInstance();
            if (!NeoForgeRayPickClientHooks.isGameplayActive(m) || m.level != capturedLevel) return false;
            if (m.player.getVehicle() != capturedSeat || !(capturedSeat instanceof HexieSeatEntity seat) || !seat.isCabSeat()) {
                return false;
            }
            if (inCarriage) {
                return NeoForgeConsistClientBridge.latestCarriagePose(targetId).isPresent();
            }
            return NeoForgeRayPickBridge.isChunkLoaded(m.level, consolePos)
                    && NeoForgeRayPickBridge.resolveConsoleKind(m.level.getBlockState(consolePos)) == kind;
        };
    }

    private static BooleanSupplier unseatedValidity(
            ClientLevel capturedLevel, boolean inCarriage, UUID targetId,
            Cell cell, BlockPos consolePos, ConsoleKind kind, Vec hostSpaceHitPoint) {
        return () -> {
            Minecraft m = Minecraft.getInstance();
            if (!NeoForgeRayPickClientHooks.isGameplayActive(m) || m.level != capturedLevel) return false;
            if (!m.player.mayBuild()) return false;
            float pt = partialTick(m);
            Vec3 eye = playerRenderEye(m, pt);
            double reach = m.player.blockInteractionRange();
            if (inCarriage) {
                var poseOpt = NeoForgeConsistClientBridge.interpolatedSpatialPose(targetId, pt);
                var bodyOpt = NeoForgeConsistClientBridge.clientBody(targetId);
                if (poseOpt.isEmpty() || bodyOpt.isEmpty()) return false;
                BlockStateData cellState = bodyOpt.get().cells().get(cell);
                if (cellState == null || !cellState.blockId().path().endsWith("_driving_console")) return false;
                if (ConsoleKind.fromBlockPath(cellState.blockId().path()) != kind) return false;
                Vec worldPt = poseOpt.get().transform(hostSpaceHitPoint);
                return eye.distanceToSqr(worldPt.x(), worldPt.y(), worldPt.z()) <= reach * reach;
            }
            if (!NeoForgeRayPickBridge.isChunkLoaded(m.level, consolePos)) return false;
            if (NeoForgeRayPickBridge.resolveConsoleKind(m.level.getBlockState(consolePos)) != kind) return false;
            return eye.distanceToSqr(hostSpaceHitPoint.x(), hostSpaceHitPoint.y(), hostSpaceHitPoint.z()) <= reach * reach;
        };
    }

    private static ConsoleKind resolveConsoleKindOrNull(Minecraft mc, boolean inCarriage, UUID targetId, Cell cell) {
        if (inCarriage) {
            var bodyOpt = NeoForgeConsistClientBridge.clientBody(targetId);
            if (bodyOpt.isPresent()) {
                BlockStateData direct = bodyOpt.get().cells().get(cell);
                if (direct != null && direct.blockId().path().endsWith("_driving_console")) {
                    return ConsoleKind.fromBlockPath(direct.blockId().path());
                }
            }
            return null;
        }
        if (mc != null && mc.level != null) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            if (!NeoForgeRayPickBridge.isChunkLoaded(mc.level, pos)) return null;
            return NeoForgeRayPickBridge.resolveConsoleKind(mc.level.getBlockState(pos));
        }
        return null;
    }

    private static Face resolveConsoleFace(Minecraft mc, boolean inCarriage, UUID targetId, Cell cell) {
        if (inCarriage) {
            var bodyOpt = NeoForgeConsistClientBridge.clientBody(targetId);
            if (bodyOpt.isPresent()) {
                BlockStateData direct = bodyOpt.get().cells().get(cell);
                if (direct != null) {
                    return parseFace(direct.properties().get("facing"));
                }
            }
            return Face.NORTH;
        }
        if (mc != null && mc.level != null) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            if (NeoForgeRayPickBridge.isChunkLoaded(mc.level, pos)) {
                return horizontalFacing(mc.level.getBlockState(pos));
            }
        }
        return Face.NORTH;
    }

    private static Face horizontalFacing(BlockState state) {
        return NeoForgeLevelBlockSpace.toFace(
                state.hasProperty(HorizontalDirectionalBlock.FACING)
                        ? state.getValue(HorizontalDirectionalBlock.FACING)
                        : Direction.NORTH);
    }

    private static Face parseFace(String raw) {
        if (raw == null) return Face.NORTH;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "south" -> Face.SOUTH;
            case "east" -> Face.EAST;
            case "west" -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    private static float partialTick(Minecraft mc) {
        var camera = mc.gameRenderer.getMainCamera();
        return camera.getEntity() == null
                ? mc.getTimer().getGameTimeDeltaPartialTick(true)
                : camera.getPartialTickTime();
    }

    private static Vec3 playerRenderEye(Minecraft mc, float partial) {
        Vec3 base = mc.player.getEyePosition(partial);
        Vec3 offset = ClientCarriagePhysicsController.renderOffset(mc.player, partial);
        return offset.equals(Vec3.ZERO) ? base : base.add(offset);
    }

    private static InputConstants.Key toInputKey(Binding binding) {
        return switch (binding.device()) {
            case KEY -> InputConstants.Type.KEYSYM.getOrCreate(binding.code());
            case MOUSE -> InputConstants.Type.MOUSE.getOrCreate(binding.code());
            case SCROLL -> null;
        };
    }

    private static boolean isInputKeyDown(Minecraft mc, InputConstants.Key key) {
        if (mc == null || mc.getWindow() == null || key == null) return false;
        long window = mc.getWindow().getWindow();
        if (key.getType() == InputConstants.Type.MOUSE) {
            int btn = key.getValue();
            return btn >= 0 && btn <= GLFW.GLFW_MOUSE_BUTTON_LAST
                    && GLFW.glfwGetMouseButton(window, btn) == GLFW.GLFW_PRESS;
        }
        return key.getValue() >= 0 && InputConstants.isKeyDown(window, key.getValue());
    }

    private static void releaseSuppressedMappings(Minecraft mc, boolean restorePhysical) {
        if (SUPPRESSED_KEYS.isEmpty()) return;
        for (InputConstants.Key key : SUPPRESSED_KEYS) {
            KeyMapping.set(key, restorePhysical && isInputKeyDown(mc, key));
        }
        SUPPRESSED_KEYS.clear();
    }

    private static void regrabMouseIfNeeded(Minecraft mc) {
        if (!mouseReleasedByCab) return;
        mouseReleasedByCab = false;
        if (mc != null && mc.screen == null && mc.mouseHandler != null && !mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.handleAccumulatedMovement();
            mc.mouseHandler.grabMouse();
        }
    }

    private static Component hintKeys(KeyHintSpec.KeyPair pair) {
        return Component.empty()
                .append(Component.literal("[" + pair.first() + "]").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                .append(Component.literal("/").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("[" + pair.second() + "]").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
    }

    private static ActionPhase toActionPhase(DispatchPhase phase) {
        return switch (phase) {
            case OPEN -> ActionPhase.OPEN;
            case OPERATE -> ActionPhase.OPERATE;
            case CLOSE -> ActionPhase.CLOSE;
            case EXIT -> ActionPhase.EXIT;
            case BEGIN -> ActionPhase.BEGIN;
            case UPDATE -> ActionPhase.UPDATE;
            case END -> ActionPhase.END;
        };
    }

    private static final class CabHostCallbacks implements CabCaptureController.HostCallbacks {
        @Override
        public void sendCommand(DispatchedCommand command) {
            DispatchPhase phase = command.phase();
            boolean offhand;
            if (phase == DispatchPhase.BEGIN) {
                activeDragOffhand = directClickActive && directClickOffhand;
                offhand = activeDragOffhand;
            } else if (phase == DispatchPhase.UPDATE) {
                offhand = activeDragOffhand;
            } else if (phase == DispatchPhase.END) {
                offhand = activeDragOffhand;
                activeDragOffhand = false;
            } else {
                offhand = directClickActive && directClickOffhand;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getConnection() == null || !mc.getConnection().getConnection().isConnected()) {
                return;
            }
            ConsoleDescriptor desc = command.descriptor();
            CaptureActionMsg msg = new CaptureActionMsg(
                    desc.inCarriage(),
                    desc.targetId(),
                    desc.cell(),
                    desc.seated(),
                    toActionPhase(phase),
                    command.entryKey(),
                    command.requestId(),
                    command.input(),
                    command.hitPoint(),
                    offhand);
            HexieCore.network().sendToServer(
                    CabInteractionProtocol.CAPTURE_ACTION_C2S,
                    CabInteractionProtocol.CAPTURE_ACTION_CODEC.encode(msg));
        }

        @Override
        public void onPointerModeChanged(boolean pointerMode) {
            Minecraft mc = Minecraft.getInstance();
            if (pointerMode) {
                if (mc != null && mc.mouseHandler != null && mc.mouseHandler.isMouseGrabbed()) {
                    mc.mouseHandler.releaseMouse();
                }
                mouseReleasedByCab = true;
            } else if (!CONTROLLER.isDragging()) {
                regrabMouseIfNeeded(mc);
            }
        }

        @Override
        public void onDragStarted(DragSession drag) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getWindow() == null) return;
            activeDragView = new SurfaceHandleDrag(mc, CONTROLLER, drag, () -> currentControlForDrag(mc, drag));
            mouseReleasedByCab = true;
            if (drag.mouseButton() >= 0 && drag.mouseButton() <= GLFW.GLFW_MOUSE_BUTTON_LAST) {
                KeyMapping.set(InputConstants.Type.MOUSE.getOrCreate(drag.mouseButton()), false);
            }
        }

        @Override
        public void onDragEnded(DragSession drag, boolean restoreCursor) {
            SurfaceHandleDrag view = activeDragView;
            activeDragView = null;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getWindow() == null) return;
            if (!NeoForgeRayPickClientHooks.isGameplayActive(mc) || NeoForgeRayPickClientHooks.isInputBlocked(mc)) {
                return;
            }
            if (drag.pointerMode()) {
                if (restoreCursor && view != null) {
                    view.restorePointer(mc.getWindow());
                }
            } else if (mc.mouseHandler != null) {
                mc.mouseHandler.handleAccumulatedMovement();
                mc.mouseHandler.grabMouse();
                mouseReleasedByCab = false;
            }
        }

        @Override
        public Optional<ControlPick> resolveInteractPick(ConsoleDescriptor descriptor, boolean pointerMode, ControlState state) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return Optional.empty();
            ControlState effectiveState = controlStateForConsole(mc, descriptor);
            return pickActiveConsoleControl(mc, descriptor, pointerMode, effectiveState);
        }

        @Override
        public Optional<Double> sampleDragGuiCoordinate(DragSession drag) {
            Minecraft mc = Minecraft.getInstance();
            SurfaceHandleDrag view = activeDragView;
            if (mc == null || mc.getWindow() == null || view == null || !view.matchesSession(drag)) {
                return Optional.empty();
            }
            return Optional.of(view.sampleAxisGuiCoordinate(mc.getWindow()));
        }

        @Override
        public void onKeyHint(KeyHintSpec hint) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gui != null && hint != null) {
                mc.gui.setOverlayMessage(Component.translatable(
                        hint.translationKey(),
                        hintKeys(hint.reverserKeys()),
                        hintKeys(hint.brakeKeys()),
                        hintKeys(hint.powerKeys())), false);
            }
        }
    }
}
