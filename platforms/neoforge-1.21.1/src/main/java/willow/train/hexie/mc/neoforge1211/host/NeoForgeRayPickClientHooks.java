package willow.train.hexie.mc.neoforge1211.host;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.BiPredicate;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInputLayout.Device;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/**
 * Thin MC 1.21.1 client input &amp; Z0 ray-picking funnel:
 * <ul>
 *   <li>Owns the SINGLE {@code HIGHEST}-priority {@link InputEvent.MouseButton.Pre} entry ({@code P1-10})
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

    private static final String SOURCE_PICK_OUTLINE = "hexie:world_pick_outline";
    private static final CaptureSession SESSION = new CaptureSession();
    private static final StaticWorldGeometricPickTarget STATIC_GEOM_TARGET = new StaticWorldGeometricPickTarget();
    private static volatile CaptureSession.Callbacks activeCallbacks = new CaptureSession.Callbacks() {};
    private static volatile InputBridge inputBridge;
    private static volatile boolean installed;
    private static volatile boolean outlineVisible;
    private static long outlineSeq;
    private static GizmoOverlaySubmission lastOutlineOverlay;
    private static long cachedPickGameTime = Long.MIN_VALUE;
    private static String cachedPickDim;
    private static double cachedEyeX, cachedEyeY, cachedEyeZ;
    private static double cachedLookX, cachedLookY, cachedLookZ;
    private static double cachedReach = -1.0;
    private static StaticWorldGeometricPickTarget.StaticHitPayload cachedPickResult;

    private NeoForgeRayPickClientHooks() {}

    public static CaptureSession captureSession() { return SESSION; }

    public static void setCallbacks(CaptureSession.Callbacks callbacks) {
        activeCallbacks = callbacks != null ? callbacks : new CaptureSession.Callbacks() {};
    }

    public static void setInputBridge(InputBridge bridge) {
        inputBridge = bridge;
    }

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        HexieCore.rayPicker().registerTarget(STATIC_GEOM_TARGET);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onClientTickPre);
        // SINGLE HIGHEST MouseButton.Pre entrypoint (P1-10): releases active drags BEFORE INTERACT/vanilla.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeRayPickClientHooks::onMouseButton);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, NeoForgeRayPickClientHooks::onMouseScroll);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onUseItemOversizedPick);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onRenderBlockHighlight);
        NeoForge.EVENT_BUS.addListener(NeoForgeRayPickClientHooks::onClientTickOutline);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> {
            cachedPickGameTime = Long.MIN_VALUE;
            cachedPickResult = null;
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
        boolean consumed;
        if (bridge != null) {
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
     * When vanilla block raycast misses (or hits farther behind), consults Z0 {@code HexieCore.rayPicker()}
     * for oversized static geometric targets (CRH2A/CRH1A/SS7D upper nose shells, protruding couplers,
     * tall doors, display panels). Interactive driving console controls are handled at {@code HIGHEST}
     * priority by {@code NeoForgeCabClientController}'s unseated {@code directClick} hook.
     */
    private static void onUseItemOversizedPick(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || SESSION.isCapturing() || activeCallbacks.isDragging()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.screen != null) return;

        InteractionHand hand = event.getHand();
        if (StaticWorldGeometricPickTarget.isClientDrivenPlacementTool(mc.player.getItemInHand(hand))) {
            return;
        }

        Vec3 eye = SableCompatHooks.renderEye(mc.player, 1.0f);
        Vec3 look = mc.player.getViewVector(1.0f);
        double reach = mc.player.blockInteractionRange();
        String dim = mc.level.dimension().location().toString();
        var hitOpt = HexieCore.rayPicker().pick(
                new Vec(eye.x, eye.y, eye.z),
                new Vec(look.x, look.y, look.z),
                reach,
                PickableTarget.Query.maskOf(PickableTarget.Category.CARBODY_OPENING),
                dim);
        if (hitOpt.isEmpty() || !(hitOpt.get().payload() instanceof StaticWorldGeometricPickTarget.StaticHitPayload sp)) {
            return;
        }
        // Console control hits are handled strictly by unseated directClick (suppressing arm swing).
        if (sp.hasControlHit()) {
            return;
        }
        if (!StaticWorldGeometricPickTarget.shouldRerouteUse(mc.player, hand, eye, sp, mc.hitResult)) {
            return;
        }
        // Pure client-picked direct C2S interact (L15945: zero server raycast/collision rejection for out-of-cell leaves).
        NeoForgeRayPickBridge.sendWorldPickInteract(sp.targetPos(), sp.face(), sp.hitLocation(), hand);
        event.setSwingHand(true);
        event.setCanceled(true);
    }

    private static void onRenderBlockHighlight(RenderHighlightEvent.Block event) {
        if (SESSION.isCapturing() || activeCallbacks.isDragging()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui) return;
        if (StaticWorldGeometricPickTarget.isClientDrivenPlacementTool(mc.player.getMainHandItem())) return;
        // Reuse the 20 Hz tick-cached geometric pick instead of scanning thousands of blocks on every
        // render frame while turning the camera (right-click still performs an exact live raycast).
        StaticWorldGeometricPickTarget.StaticHitPayload sp = cachedPickResult;
        if (sp == null || sp.hasControlHit()) return;
        if (Math.abs(mc.level.getGameTime() - cachedPickGameTime) > 2L) return;
        Vec3 eye = SableCompatHooks.renderEye(mc.player, 1.0f);
        if (StaticWorldGeometricPickTarget.winsOrOwnsHit(eye, sp, mc.hitResult)) {
            event.setCanceled(true);
        }
    }

    private static void onClientTickOutline(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || mc.options.hideGui
                || SESSION.isCapturing() || activeCallbacks.isDragging()
                || StaticWorldGeometricPickTarget.isClientDrivenPlacementTool(mc.player.getMainHandItem())) {
            clearPickOutline();
            return;
        }
        Vec3 eye = SableCompatHooks.renderEye(mc.player, 1.0f);
        StaticWorldGeometricPickTarget.StaticHitPayload sp = pickWorldGeometric(mc, eye);
        if (sp == null || sp.hasControlHit()) {
            clearPickOutline();
            return;
        }
        var outlineOpt = StaticWorldGeometricPickTarget.buildOutlineSubmission(mc.level, sp, mc.hitResult, eye);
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

    private static StaticWorldGeometricPickTarget.StaticHitPayload pickWorldGeometric(Minecraft mc, Vec3 eye) {
        Vec3 look = mc.player.getViewVector(1.0f);
        double reach = mc.player.blockInteractionRange();
        String dim = mc.level.dimension().location().toString();
        long gameTime = mc.level.getGameTime();
        if (gameTime == cachedPickGameTime
                && dim.equals(cachedPickDim)
                && reach == cachedReach
                && eye.x == cachedEyeX && eye.y == cachedEyeY && eye.z == cachedEyeZ
                && look.x == cachedLookX && look.y == cachedLookY && look.z == cachedLookZ) {
            return cachedPickResult;
        }
        var hitOpt = HexieCore.rayPicker().pick(
                new Vec(eye.x, eye.y, eye.z),
                new Vec(look.x, look.y, look.z),
                reach,
                PickableTarget.Query.maskOf(PickableTarget.Category.CARBODY_OPENING),
                dim);
        StaticWorldGeometricPickTarget.StaticHitPayload result =
                (hitOpt.isPresent() && hitOpt.get().payload() instanceof StaticWorldGeometricPickTarget.StaticHitPayload sp)
                        ? sp : null;
        cachedPickGameTime = gameTime;
        cachedPickDim = dim;
        cachedEyeX = eye.x; cachedEyeY = eye.y; cachedEyeZ = eye.z;
        cachedLookX = look.x; cachedLookY = look.y; cachedLookZ = look.z;
        cachedReach = reach;
        cachedPickResult = result;
        return result;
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
