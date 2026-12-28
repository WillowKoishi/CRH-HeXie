package willow.train.hexie.mc.neoforge1211.traincontrol;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import java.util.HashSet;
import java.util.Locale;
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
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderArmEvent;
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
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.compat.OmniConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker.ConsoleHit;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleNetwork;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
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
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabConsoleGeometry;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CabDmiClientState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.ActionPhase;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureActionMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.CaptureResultMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.HandleStateMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;

/**
 * Thin NeoForge 1.21.1 client cab controller delegating ALL capture, authoritative {@code simple} mode,
 * perspective zoom FOV, handle-drag, caption selection, and {@code Crh2CabKeyHint} domain state strictly
 * to {@code :core} {@link CabCaptureController}:
 * <ul>
 *   <li>Single {@code HIGHEST} {@code MouseButton.Pre} entry owned exclusively by {@link NeoForgeRayPickClientHooks};</li>
 *   <li>{@code LOWEST}-priority {@link ViewportEvent.ComputeFov} applying exact
 *       {@code 2 * atan(tan(fov / 2) / zoom)} with {@code zoom = clamp(zoom * 1.12^steps, 0.5, 4.0)};</li>
 *   <li>{@link RenderArmEvent} (independent of {@code RenderHandEvent}) and hiding ONLY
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

    private static final CabCaptureController CONTROLLER =
            new CabCaptureController(NeoForgeRayPickClientHooks.captureSession(), new CabHostCallbacks());

    private static final Set<InputConstants.Key> SUPPRESSED_KEYS = new HashSet<>();
    private static final Set<CabTargetKey> SYNCED_CAB_KEYS = ConcurrentHashMap.newKeySet();

    private static SurfaceHandleDrag activeDragView;
    private static boolean activeDragOffhand;
    private static boolean directClickActive;
    private static boolean directClickOffhand;
    private static boolean mouseReleasedByCab;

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
                boolean isBench = mc.level != null && msg.trainId().equals(
                        CabServerSessionManager.ConsoleKey.benchTrainId(
                                mc.level.dimension().location().toString(), msg.cell()));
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
                    if (isBench) {
                        CabTargetKey benchKey = new CabTargetKey(CabCaptureController.NO_CARRIAGE, msg.cell());
                        SYNCED_CAB_KEYS.add(benchKey);
                        CONTROLLER.onServerControlState(benchKey,
                                msg.controlValues().isEmpty() ? null : new ControlState(msg.controlValues()));
                        CONTROLLER.onServerBenchHandleState(
                                msg.trainId(), msg.cell(), msg.toHandleState(), msg.simple());
                    }
                } else if (isBench || !msg.controlValues().isEmpty()) {
                    CabTargetKey benchKey = new CabTargetKey(CabCaptureController.NO_CARRIAGE, msg.cell());
                    SYNCED_CAB_KEYS.add(benchKey);
                    CONTROLLER.onServerControlState(benchKey,
                            msg.controlValues().isEmpty() ? null : new ControlState(msg.controlValues()));
                    CONTROLLER.onServerBenchHandleState(
                            msg.trainId(),
                            msg.cell(),
                            msg.toHandleState(),
                            msg.simple());
                } else {
                    CONTROLLER.onServerHandleState(msg.trainId(), msg.toHandleState());
                }
            });
        });

        NeoForge.EVENT_BUS.addListener(NeoForgeCabClientController::onClientTickPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeCabClientController::onInteractionTriggered);
        // LOWEST ComputeFov applies exact 2*atan(tan(fov/2)/zoom) perspective zoom.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, NeoForgeCabClientController::onComputeFov);
        // RenderArmEvent (NEVER RenderHandEvent) honors View#hideHands().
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
     * {@link #onComputeFov} at {@code EventPriority.LOWEST}.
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
                            .map(body -> body.cells().get(cell)).flatMap(CabServerSessionManager::extractConsoleCellData)
                            .map(ConsoleCellData::automatic).orElse(false));
            effective = effective.forDesk(fallbackKmh, automatic, simple);
        }
        return new ActiveCab(trainId, carriageId, consolePos, inCarriage, simple, effective, fallbackKmh);
    }

    // =========================================================================
    // Event Hooks & Single-Funnel InputBridge Implementations
    // =========================================================================

    private static void handleClientTickPre(Minecraft mc) {
        if (mc == null) return;
        boolean gameplay = NeoForgeRayPickClientHooks.isGameplayActive(mc);
        boolean blocked = NeoForgeRayPickClientHooks.isInputBlocked(mc);
        long gameTime = mc.level != null ? mc.level.getGameTime() : 0L;
        BiPredicate<Device, Integer> down = NeoForgeRayPickClientHooks.physicallyDown(mc);

        // Seated auto-enter / dismount detection matching SurfaceInputClient.tick
        Entity vehicle = mc.player != null ? mc.player.getVehicle() : null;
        if (gameplay && !blocked && vehicle instanceof HexieSeatEntity seat && seat.isCabSeat()
                && seat.consolePosOptional().isPresent()) {
            boolean inCarriage = seat.cabCarriageId().isPresent();
            BlockPos consolePos = seat.consolePosOptional().get();
            Cell cell = NeoForgeLevelBlockSpace.toCell(consolePos);
            UUID targetId = inCarriage ? seat.cabCarriageId().get() : CabCaptureController.NO_CARRIAGE;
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
                keyCode -> keyCode == CabControlLayouts.ENTRY_KEY && gameplay && !blocked
                        ? entryForHit(mc, ClientRayPicker.current(mc).consoleHit(), keyCode) : null);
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
        if (mc.player != null && OmniConsoleCompatHooks.isWiringTool(mc.player.getMainHandItem())) return false;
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
        if (mc != null && mc.player != null) {
            if (OmniConsoleCompatHooks.isWiringTool(mc.player.getMainHandItem())) return true;
            var consoleItem = willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries.OMNI_CONSOLE_ITEM.get();
            if (mc.player.getItemInHand(hand).is(consoleItem)) {
                return true;
            }
        }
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

        boolean sneaking = mc.player.isShiftKeyDown();
        ConsoleHit hit = ClientRayPicker.current(mc).consoleHit();
        if (hit == null) return;
        var desc = hit.descriptor();
        if (shouldBypassDirectClick(mc, event.getHand(), sneaking)) {
            if (!sneaking && !desc.inCarriage() && desc.kind() == ConsoleKind.OMNI
                    && mc.player.getItemInHand(event.getHand()).is(
                            willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries.OMNI_CONSOLE_ITEM.get())) {
                willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleClientHooks.openEditor(
                        NeoForgeLevelBlockSpace.toBlockPos(desc.cell()));
                event.setCanceled(true);
                event.setSwingHand(true);
            }
            return;
        }
        if (hit.seatUid() != null) {
            if (sneaking || mc.player.isSpectator() || CONTROLLER.isCapturing()) return;
            if (desc.inCarriage()) {
                OmniConsoleNetwork.sendSitCarriageSeat(desc.targetId(), desc.cell(), hit.seatUid());
            } else {
                OmniConsoleNetwork.sendSitSeat(NeoForgeLevelBlockSpace.toBlockPos(desc.cell()), hit.seatUid());
            }
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        if (hit.control() == null) return;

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
                    toControlPick(mc, hit, false),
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

    /** exact {@code LOWEST}-priority perspective zoom ({@code 2 * atan(tan(fov / 2) / zoom)}). */
    private static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov() || event.getRenderer().isPanoramicMode()) return;
        double zoomed = CONTROLLER.zoomedFovDegrees(event.getFOV());
        if (CONTROLLER.zoom() != CabCaptureController.DEFAULT_ZOOM) {
            event.setFOV(zoomed);
        }
    }

    /** Honors {@link willow.train.hexie.base.picking.ControlInputLayout.View#hideHands()} via {@link RenderArmEvent}. */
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
                capturedHover = activeControl(mc, active, CONTROLLER.pointerMode()).orElse(null);
            }
        } else {
            ConsoleHit hit = ClientRayPicker.current(mc).consoleHit();
            if (hit != null && hit.control() != null) {
                unseatedHover = toControlPick(mc, hit, false);
                unseatedState = hit.state();
            } else {
                pointedEntry = entryForHit(mc, hit, null);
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
        ClientRayPicker.invalidate();
    }

    /** Capture restricts input to its owner, without making intervening objects transparent. */
    private static Optional<ControlPick> activeControl(Minecraft mc, ConsoleDescriptor desc, boolean pointerMode) {
        if (mc.player == null || mc.level == null || desc == null) return Optional.empty();
        ConsoleHit hit = ClientRayPicker.current(mc).consoleHit();
        if (hit == null || hit.control() == null || !desc.key().equals(hit.descriptor().key())) return Optional.empty();
        return Optional.of(toControlPick(mc, hit, pointerMode));
    }

    private static BlockStateData resolveStaticCustomBlockData(ClientLevel level, BlockPos pos) {
        if (level != null && NeoForgeRayPickBridge.blockEntityIfLoaded(level, pos) instanceof OmniConsoleBlockEntity cbe) {
            return cbe.currentBlockStateData();
        }
        return null;
    }

    /** Returns live server-synced control positions for a custom driving console, or empty if not yet synced. */
    public static java.util.Map<String, Integer> syncedCustomControlValues(UUID carriageId, Cell cell) {
        if (cell == null) return java.util.Map.of();
        UUID keyId = carriageId != null ? carriageId : CabCaptureController.NO_CARRIAGE;
        ConsoleDescriptor dummy = new ConsoleDescriptor(
                !CabCaptureController.NO_CARRIAGE.equals(keyId), keyId, keyId, cell, Face.NORTH, ConsoleKind.OMNI, false);
        if (!SYNCED_CAB_KEYS.contains(dummy.key())) return java.util.Map.of();
        ControlState cs = CONTROLLER.controlStateFor(dummy);
        return cs != null ? cs.positions() : java.util.Map.of();
    }

    private static PointedEntryCandidate entryForHit(Minecraft mc, ConsoleHit hit, Integer entryKey) {
        if (hit == null || hit.seatUid() != null) return null;
        var desc = hit.descriptor();
        return CONTROLLER.entryAtHit(desc, hit.point(), hit.distance(), entryKey,
                unseatedValidity(mc.level, desc.inCarriage(), desc.targetId(), desc.cell(),
                        NeoForgeLevelBlockSpace.toBlockPos(desc.cell()), desc.kind(), hit.point()),
                () -> isUnseatedCaptureAllowed(Minecraft.getInstance()));
    }

    private static ControlPick toControlPick(Minecraft mc, ConsoleHit hit, boolean pointerMode) {
        Window window = mc.getWindow();
        int guiW = Math.max(1, window.getGuiScaledWidth());
        int guiH = Math.max(1, window.getGuiScaledHeight());
        double normX = pointerMode ? mc.mouseHandler.xpos() / Math.max(1, window.getScreenWidth()) : 0.5;
        double normY = pointerMode ? mc.mouseHandler.ypos() / Math.max(1, window.getScreenHeight()) : 0.5;
        boolean horizontal = hit.control() instanceof BlockControl.Handle h
                && h.dragSpec().axis() == BlockControl.Handle.DragAxis.HORIZONTAL;
        double anchor = horizontal ? normX * guiW : normY * guiH;
        int extent = horizontal ? guiW : guiH;
        return new ControlPick(hit.control(), hit.point(), anchor, extent, normX, normY);
    }

    // =========================================================================
    // Validity, State Resolution & Mouse/Key Helpers
    // =========================================================================

    public static ControlState controlStateForConsole(Minecraft mc, ConsoleDescriptor desc) {
        if (desc == null) return ControlState.EMPTY;
        if (!desc.inCarriage() && mc != null && mc.level != null) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(desc.cell());
            return resolveStaticWorldControlState(mc.level, pos, desc.cell(), desc.kind(), desc);
        }
        if (desc.inCarriage() && !SYNCED_CAB_KEYS.contains(desc.key())) {
            Optional<ControlState> fromBody = NeoForgeConsistClientBridge.clientBody(desc.targetId())
                    .map(body -> body.cells().get(desc.cell()))
                    .flatMap(st -> CabServerSessionManager.extractConsoleCellData(st).map(data -> {
                        var cab = CabServerSessionManager.fromConsoleCellData(data, desc.kind(), st);
                        return desc.kind() == ConsoleKind.OMNI
                                ? OmniConsoleCabHost.INSTANCE.surfaceState(st, cab)
                                : CabConsoleGeometry.surfaceState(desc.kind(), cab);
                    }));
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
        var loadedBe = NeoForgeRayPickBridge.blockEntityIfLoaded(level, pos);
        if (loadedBe instanceof OmniConsoleBlockEntity cbe) {
            return cbe.surfaceState();
        }
        if (loadedBe instanceof willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlockEntity be) {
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
            if (cellState == null || !DrivingConsoleVisualEmitter.isConsoleBlockPath(cellState.blockId().path())) return null;
            ConsoleKind liveKind = ConsoleKind.fromBlockPath(cellState.blockId().path());
            if (liveKind != desc.kind()) return null;
            if (!desc.seated()) {
                Vec worldHit = poseOpt.get().transform(drag.hitPoint());
                Vec3 eye = playerRenderEye(mc, partialTick(mc));
                double reach = ClientRayPicker.REACH;
                if (eye.distanceToSqr(worldHit.x(), worldHit.y(), worldHit.z()) > reach * reach) {
                    return null;
                }
            }
            return CabControlLayouts.physicalControlForConsole(liveKind, cellState, drag.handle().id());
        }
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(desc.cell());
        if (!NeoForgeRayPickBridge.isChunkLoaded(mc.level, pos)) return null;
        ConsoleKind liveKind = NeoForgeRayPickBridge.resolveConsoleKind(mc.level.getBlockState(pos));
        if (liveKind != desc.kind()) return null;
        if (!desc.seated()) {
            Vec hit = drag.hitPoint();
            Vec3 eye = playerRenderEye(mc, partialTick(mc));
            double reach = ClientRayPicker.REACH;
            if (eye.distanceToSqr(hit.x(), hit.y(), hit.z()) > reach * reach) {
                return null;
            }
        }
        BlockStateData staticBsd = liveKind == ConsoleKind.OMNI ? resolveStaticCustomBlockData(mc.level, pos) : null;
        return CabControlLayouts.physicalControlForConsole(liveKind, staticBsd, drag.handle().id());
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
            double reach = ClientRayPicker.REACH;
            if (inCarriage) {
                var poseOpt = NeoForgeConsistClientBridge.interpolatedSpatialPose(targetId, pt);
                var bodyOpt = NeoForgeConsistClientBridge.clientBody(targetId);
                if (poseOpt.isEmpty() || bodyOpt.isEmpty()) return false;
                BlockStateData cellState = bodyOpt.get().cells().get(cell);
                if (cellState == null || !DrivingConsoleVisualEmitter.isConsoleBlockPath(cellState.blockId().path())) return false;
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
                if (direct != null && DrivingConsoleVisualEmitter.isConsoleBlockPath(direct.blockId().path())) {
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
        return ClientRayPicker.partialTick(mc);
    }

    private static Vec3 playerRenderEye(Minecraft mc, float partial) {
        return ClientRayPicker.eye(mc, partial);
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
            double placementRotDeg = (drag.handle() instanceof OmniConsoleCabHost.OmniHandleControl customHandle)
                    ? customHandle.spec().rotDeg()
                    : 0.0;
            activeDragView = new SurfaceHandleDrag(mc, CONTROLLER, drag, () -> currentControlForDrag(mc, drag), placementRotDeg);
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
            return activeControl(mc, descriptor, pointerMode);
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

        @Override
        public willow.train.hexie.base.picking.ControlInputLayout resolveCustomLayout(ConsoleDescriptor descriptor, boolean simple) {
            BlockStateData bsd = resolveDescriptorBlockData(descriptor);
            if (bsd == null) return null;
            return CabControlLayouts.createInputLayout(OmniConsoleCabHost.INSTANCE, bsd, simple);
        }

        @Override
        public BlockControl resolveCustomControl(ConsoleDescriptor descriptor, String controlId) {
            BlockStateData bsd = resolveDescriptorBlockData(descriptor);
            if (bsd == null) return null;
            return OmniConsoleCabHost.INSTANCE.inputControl(bsd, controlId);
        }

        private BlockStateData resolveDescriptorBlockData(ConsoleDescriptor desc) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || desc == null) return null;
            if (desc.inCarriage()) {
                return NeoForgeConsistClientBridge.clientBody(desc.targetId())
                        .map(body -> body.cells().get(desc.cell())).orElse(null);
            }
            return resolveStaticCustomBlockData(mc.level, NeoForgeLevelBlockSpace.toBlockPos(desc.cell()));
        }
    }
}
