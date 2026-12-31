package willow.train.hexie.mc.neoforge1211.host;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.BiPredicate;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInputLayout.Device;
import willow.train.hexie.mc.neoforge1211.custom.client.FreePlaceClientController;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/**
 * Thin MC 1.21.1 client input &amp; Z0 ray-picking funnel:
 * <ul>
 *   <li>Owns the SINGLE {@code HIGHEST}-priority {@link InputEvent.MouseButton.Pre} entry
 *       and {@code HIGHEST}-priority {@link InputEvent.MouseScrollingEvent} entry so active handle drags
 *       (both captured and unseated {@code directClick}) always consume mouse releases BEFORE any
 *       {@code INTERACT} or vanilla click runs;</li>
 *   <li>Routes {@code MixinCabKeyboardCapture} ({@link #interceptKeyPress}) and {@link ClientTickEvent.Pre}
 *       into the installed {@link InputBridge} (or directly into Z0 {@link CaptureSession}) with full
 *       {@link KeyMapping} release suppression and always-forward key-release cleanup;</li>
 *   <li>Registers {@link StaticWorldGeometricPickTarget} into Z0 {@code HexieCore.rayPicker()} and routes
 *       oversized static geometric hits cleanly while protecting Sticker/FreePlace placement tools.</li>
 * </ul>
 */
public final class NeoForgeRayPickClientHooks {
    /** Optional domain input bridge installed by {@code NeoForgeCabClientController} to avoid duplicate listeners. */
    public interface InputBridge {
        void onClientTickPre(Minecraft mc);
        boolean onKeyPress(Minecraft mc, int key, int scanCode, int action);
        boolean onMouseButton(Minecraft mc, int button, boolean pressed);
        boolean onMouseScroll(Minecraft mc, double scrollDeltaY);
        void onLoggingOut();
    }

    /** Attachment gestures share the primary input funnel and yield to cab capture. */
    public interface AttachmentInput {
        boolean button(Minecraft mc, int button, boolean pressed);
        boolean scroll(double delta);
        boolean dragLook(double horizontal, double vertical);
        boolean active();
    }

    private static final String SOURCE_PICK_OUTLINE = "hexie:world_pick_outline";
    private static final CaptureSession SESSION = new CaptureSession();
    private static final StaticWorldGeometricPickTarget STATIC_GEOM_TARGET = new StaticWorldGeometricPickTarget();
    private static volatile CaptureSession.Callbacks activeCallbacks = new CaptureSession.Callbacks() {};
    private static volatile InputBridge inputBridge;
    private static volatile AttachmentInput attachmentInput;
    private static volatile boolean installed;
    private static volatile boolean outlineVisible;
    private static long outlineSeq;
    private static GizmoOverlaySubmission lastOutlineOverlay;

    private NeoForgeRayPickClientHooks() {}

    public static CaptureSession captureSession() { return SESSION; }

    public static void setCallbacks(CaptureSession.Callbacks callbacks) {
        activeCallbacks = callbacks != null ? callbacks : new CaptureSession.Callbacks() {};
    }

    public static void setInputBridge(InputBridge bridge) {
        inputBridge = bridge;
    }

    public static void setAttachmentInput(AttachmentInput input) { attachmentInput = input; }

    /** Mouse deltas follow the same capture priority as the press that started a drag. */
    public static boolean attachmentLook(double horizontal, double vertical) {
        AttachmentInput input = attachmentInput;
        return input != null && !SESSION.isCapturing() && !activeCallbacks.isDragging()
                && input.dragLook(horizontal, vertical);
    }

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        HexieCore.rayPicker().registerTarget(STATIC_GEOM_TARGET);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onClientTickPre);
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre event) -> ClientRayPicker.invalidate());
        // SINGLE HIGHEST MouseButton.Pre entrypoint: releases active drags BEFORE INTERACT/vanilla.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeRayPickClientHooks::onMouseButton);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeRayPickClientHooks::onMouseScroll);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onUseItemOversizedPick);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onRenderBlockHighlight);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onClientTickOutline);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> {
            ClientRayPicker.invalidate();
            clearPickOutline();
            InputBridge bridge = inputBridge;
            if (bridge != null) {
                bridge.onLoggingOut();
            } else {
                SESSION.close(CaptureSession.Phase.CLOSE, activeCallbacks);
            }
        });
    }

    /** Verbatim gameplay eligibility predicate matching original {@code SurfaceInputClient.gameplay()}. */
    public static boolean isGameplayActive(Minecraft mc) {
        return mc != null
                && mc.level != null
                && mc.player != null
                && mc.getConnection() != null
                && mc.player.isAlive()
                && !mc.player.isSpectator()
                && (mc.gameMode == null || mc.gameMode.getPlayerMode() != GameType.SPECTATOR);
    }

    /** Returns {@code true} when a screen, overlay, pause, or unfocused window blocks surface input. */
    public static boolean isInputBlocked(Minecraft mc) {
        return mc == null
                || mc.screen != null
                || mc.getOverlay() != null
                || mc.isPaused()
                || !mc.isWindowActive();
    }

    /** Polls physical GLFW key/mouse state for Z0 {@link CaptureSession} and {@code :core} {@code CabCaptureController}. */
    public static BiPredicate<Device, Integer> physicallyDown(Minecraft mc) {
        if (mc == null || mc.getWindow() == null) {
            return (device, code) -> false;
        }
        long window = mc.getWindow().getWindow();
        return (device, code) -> switch (device) {
            case KEY -> code >= 0 && InputConstants.isKeyDown(window, code);
            case MOUSE -> code >= 0 && code <= GLFW.GLFW_MOUSE_BUTTON_LAST
                    && GLFW.glfwGetMouseButton(window, code) == GLFW.GLFW_PRESS;
            case SCROLL -> false;
        };
    }

    /**
     * Called directly from {@code MixinCabKeyboardCapture} at {@code KeyboardHandler#keyPress} HEAD.
     * Always passes key releases through so captured keys and spring-return handles release cleanly,
     * and supports uncaptured pointed {@code 'E'} entry capture via the installed {@link InputBridge}.
     */
    public static boolean interceptKeyPress(int key, int scanCode, int action) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return false;
        InputBridge bridge = inputBridge;
        boolean consumed;
        if (bridge != null) {
            consumed = bridge.onKeyPress(mc, key, scanCode, action);
        } else {
            boolean pressed = action == GLFW.GLFW_PRESS;
            boolean repeat = action == GLFW.GLFW_REPEAT;
            if ((pressed || repeat) && isInputBlocked(mc)) return false;
            if (pressed && !SESSION.isCapturing()) return false;
            consumed = SESSION.onKey(key, scanCode, pressed, repeat, physicallyDown(mc), activeCallbacks);
        }
        if (consumed) {
            KeyMapping.set(InputConstants.getKey(key, scanCode), false);
        }
        return consumed;
    }

    private static void onClientTickPre(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        InputBridge bridge = inputBridge;
        if (bridge != null) {
            bridge.onClientTickPre(mc);
            return;
        }
        long time = mc != null && mc.level != null ? mc.level.getGameTime() : 0L;
        SESSION.tick(isGameplayActive(mc), isInputBlocked(mc), time, physicallyDown(mc), activeCallbacks);
    }

    private static void onMouseButton(InputEvent.MouseButton.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        boolean pressed = event.getAction() == GLFW.GLFW_PRESS;
        InputBridge bridge = inputBridge;
        AttachmentInput attachment = attachmentInput;
        boolean consumed;
        if (attachment != null && !SESSION.isCapturing() && !activeCallbacks.isDragging()
                && attachment.button(mc, event.getButton(), pressed)) {
            consumed = true;
        } else if (bridge != null) {
            consumed = bridge.onMouseButton(mc, event.getButton(), pressed);
        } else {
            if (!activeCallbacks.isDragging() && (isInputBlocked(mc) || !SESSION.isCapturing())) {
                return;
            }
            consumed = SESSION.onMouseButton(event.getButton(), pressed, physicallyDown(mc), activeCallbacks);
        }
        if (consumed) {
            KeyMapping.set(InputConstants.Type.MOUSE.getOrCreate(event.getButton()), false);
            event.setCanceled(true);
        }
    }

    private static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || event.getScrollDeltaY() == 0.0) return;
        if (attachmentInput != null && attachmentInput.active() && attachmentInput.scroll(event.getScrollDeltaY())) {
            event.setCanceled(true);
            return;
        }
        InputBridge bridge = inputBridge;
        boolean consumed;
        if (bridge != null) {
            consumed = bridge.onMouseScroll(mc, event.getScrollDeltaY());
        } else {
            if (isInputBlocked(mc) || !SESSION.isCapturing()) return;
            consumed = SESSION.onScroll(event.getScrollDeltaY(), physicallyDown(mc), activeCallbacks);
        }
        if (consumed) {
            event.setCanceled(true);
        }
    }

    /**
     * Reroute the selected static geometric hit to its owning block. The cab controller
     * handles controls and configured seats separately.
     */
    private static void onUseItemOversizedPick(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || SESSION.isCapturing() || activeCallbacks.isDragging()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.screen != null) return;

        InteractionHand hand = event.getHand();
        if (StaticWorldGeometricPickTarget.isClientDrivenPlacementTool(mc.player.getItemInHand(hand))) {
            InteractionResult rack = FreePlaceClientController.usePickedRack(mc, hand);
            if (rack != InteractionResult.PASS) {
                event.setSwingHand(rack.shouldSwing());
                event.setCanceled(true);
            }
            return;
        }

        var picker = ClientRayPicker.current(mc);
        var sp = picker.worldHit();
        if (picker.missedVanillaConsole()) {
            picker.restoreNativeTarget(mc);
            return;
        }
        if (sp == null) return;
        if (sp.console() != null) {
            if (sp.console().isPart() && !NeoForgeCabClientController.shouldBypassDirectClick(
                    mc, hand, mc.player.isShiftKeyDown())) return;
            if (picker.vanillaOwnsDesk()) return;
        }
        if ("bogey".equals(sp.kind()) && mc.player.getMainHandItem().isEmpty()) {
            hand = InteractionHand.OFF_HAND;
        }
        // Pure client-picked direct C2S interact (L15945: zero server raycast/collision rejection for out-of-cell leaves).
        NeoForgeRayPickBridge.sendWorldPickInteract(sp.targetPos(), sp.face(), sp.hitLocation(),
                NeoForgeRayPickBridge.couplerHand(mc.player, hand, sp.part()),
                sp.part(), sp.surface(), sp.adapterIndex());
        event.setSwingHand(true);
        event.setCanceled(true);
    }

    private static void onRenderBlockHighlight(RenderHighlightEvent.Block event) {
        if (SESSION.isCapturing() || activeCallbacks.isDragging()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui) return;
        if (StaticWorldGeometricPickTarget.isClientDrivenPlacementTool(mc.player.getMainHandItem())) return;
        var picker = ClientRayPicker.current(mc);
        if (picker.vanillaOwnsDesk() && !picker.consoleHit().isPart()) return;
        if (picker.missedVanillaConsole() || picker.carriageHit() != null || picker.worldHit() != null) {
            event.setCanceled(true);
        }
    }

    private static void onClientTickOutline(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui
                || (attachmentInput != null && attachmentInput.active())
                || SESSION.isCapturing() || activeCallbacks.isDragging()
                || StaticWorldGeometricPickTarget.isClientDrivenPlacementTool(mc.player.getMainHandItem())) {
            clearPickOutline();
            return;
        }
        var sp = ClientRayPicker.current(mc).worldHit();
        if (sp == null || sp.console() != null) {
            clearPickOutline();
            return;
        }
        var outlineOpt = StaticWorldGeometricPickTarget.outlineForSelection(mc.level, sp);
        if (outlineOpt.isEmpty()) {
            clearPickOutline();
            return;
        }
        GizmoOverlaySubmission nextOverlay = outlineOpt.get();
        if (outlineVisible && nextOverlay.equals(lastOutlineOverlay)) {
            return;
        }
        lastOutlineOverlay = nextOverlay;
        var builder = RenderSubmission.builder(SOURCE_PICK_OUTLINE, ++outlineSeq, 1.0f);
        builder.addGizmoOverlay(nextOverlay);
        HexieCore.renderer().submit(builder.build());
        outlineVisible = true;
    }

    private static void clearPickOutline() {
        lastOutlineOverlay = null;
        if (!outlineVisible) return;
        outlineVisible = false;
        var builder = RenderSubmission.builder(SOURCE_PICK_OUTLINE, ++outlineSeq, 1.0f);
        builder.addGizmoOverlay(new GizmoOverlaySubmission(
                StaticWorldGeometricPickTarget.OUTLINE_CHANNEL_ID,
                ActionGroupFrame.ROOT_PARENT,
                RenderPose.IDENTITY,
                java.util.List.of()));
        HexieCore.renderer().submit(builder.build());
    }
}
