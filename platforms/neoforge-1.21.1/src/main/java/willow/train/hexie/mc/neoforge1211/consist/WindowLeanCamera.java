package willow.train.hexie.mc.neoforge1211.consist;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderArmEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.base.collision.CabViewRotation;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.collision.WindowLeanPath;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.SpatialPicker;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;

import static willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge.toVec;
import static willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge.toVec3;

/** Local passenger camera only. No body rotations, rider state, movement packets or collision changes. */
public final class WindowLeanCamera {
    public enum View { NONE, AGAINST, OUTSIDE }
    private static final double ENTER_MS = 410, EXIT_MS = 330;
    private static final double CLEARANCE = .085;
    private static Session session;
    private static final WindowExitKey EXIT_KEY = new WindowExitKey();

    private WindowLeanCamera() {}

    private static final class Session {
        final LocalPlayer player;
        final ClientLevel level;
        final Entity seat;
        final UUID carriage;
        final CabViewRotation look = new CabViewRotation();
        final long started = Util.getMillis();
        PassengerWindow window;
        WindowLeanPath path;
        int extensionSide;
        double previousDepth, depth;
        long exiting = -1;
        double exitPhase;
        Frame frame;

        Session(Minecraft mc, PassengerWindow window, Pose pose, WindowLeanPath path) {
            player = mc.player;
            level = mc.level;
            seat = player.getVehicle();
            carriage = window.carriage();
            this.window = window;
            this.path = path;
            previousDepth = depth = path.clampDepth(WindowLeanPath.DEFAULT_DEPTH);
            look.start(pose.rotation(), player.getYRot(), player.getXRot());
            extensionSide = path.extensionSide(look.localYaw(), 0);
        }

        void retract() {
            previousDepth = depth = path.minDepth();
        }

        double phase(long now) {
            return exiting < 0 ? Math.min(1, (now - started) / ENTER_MS)
                    : Math.max(0, exitPhase - (now - exiting) / EXIT_MS);
        }
    }

    /** Angles are computed before vanilla sets the eye. Apply the same frame to the corrected eye afterwards. */
    private record Frame(Pose pose, double phase, double depth) {}

    static void install() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, WindowLeanCamera::movement);
        NeoForge.EVENT_BUS.addListener(WindowLeanCamera::key);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (InputEvent.InteractionKeyMappingTriggered e) -> {
            if (!active()) return;
            e.setSwingHand(false);
            e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((RenderHandEvent e) -> { if (active()) e.setCanceled(true); });
        NeoForge.EVENT_BUS.addListener((RenderArmEvent e) -> { if (active()) e.setCanceled(true); });
        NeoForge.EVENT_BUS.addListener((RenderHighlightEvent.Block e) -> { if (active()) e.setCanceled(true); });
        NeoForge.EVENT_BUS.addListener((RenderGuiLayerEvent.Pre e) -> {
            if (active() && VanillaGuiLayers.CROSSHAIR.equals(e.getName())) e.setCanceled(true);
        });
    }

    private static boolean eligible(Minecraft mc, UUID carriage) {
        if (!NeoForgeRayPickClientHooks.isGameplayActive(mc) || NeoForgeRayPickClientHooks.isInputBlocked(mc)
                || NeoForgeRayPickClientHooks.captureSession().isCapturing()
                || !mc.options.getCameraType().isFirstPerson() || mc.getCameraEntity() != mc.player
                || mc.player.isSleeping()) return false;
        Entity vehicle = mc.player.getVehicle();
        // A driver remains a driver even with cursor capture disabled or in simplified mode.
        if (vehicle != null && (!(vehicle instanceof HexieSeatEntity seat) || seat.isCabSeat() || seat.isRemoved())) {
            return false;
        }
        return Objects.equals(carriage, ClientCarriagePhysicsController.mountedOrStandingCarriageId(mc.player));
    }

    /** A standalone driver chair without a bound console does not set HexieSeatEntity.isCabSeat(). */
    private static boolean driverChair(HexieSeatEntity seat, UUID carriage) {
        BlockStateData state;
        if (carriage == null) {
            state = BlockStateCodec.toData(seat.level().getBlockState(seat.seatAnchor()), Optional.empty());
        } else {
            var body = NeoForgeConsistClientBridge.clientBody(carriage).orElse(null);
            Vec local = seat.attachedLocalPos().orElse(null);
            if (body == null || local == null) return true;
            state = body.cells().get(new Cell(Mth.floor(local.x()), Mth.floor(local.y() + 1.0e-4), Mth.floor(local.z())));
        }
        return state != null && (SeatDismountSolver.isDrivingConsole(state)
                || SeatDismountSolver.BLOCK_CRH2A_DRIVER_SEAT.equals(state.blockId())
                || SeatDismountSolver.BLOCK_CRH2A_CAB_SEAT.equals(state.blockId()));
    }

    private static Pose pose(UUID carriage, float partial) {
        return carriage == null ? SpatialPicker.IDENTITY
                : NeoForgeConsistClientBridge.interpolatedSpatialPose(carriage, partial).orElse(null);
    }

    private static Vec local(Pose pose, Vec3 world) {
        Quat q = pose.rotation();
        return new Quat(-q.x(), -q.y(), -q.z(), q.w()).rotate(toVec(world).sub(pose.position()));
    }

    private static WindowLeanPath path(PassengerWindow window, Vec eye) {
        var pane = window.pane();
        boolean inward = window.inwardPositive(eye);
        var volume = NeoForgeConsistClientBridge.collisionVolume(window.carriage()).orElse(null);
        if (volume != null && volume.localEnvelope() != null) {
            double center = volume.localCenter().sub(pane.center()).dot(pane.normal());
            if (Math.abs(center) > .10) inward = center > 0;
        }
        var path = WindowLeanPath.solve(pane, eye, inward, true);
        if (path == null || !window.clear(path.inside(), CLEARANCE)) {
            path = WindowLeanPath.solve(pane, eye, inward, false);
            if (path == null || !window.clear(path.inside(), 0)) return null;
        }
        return window.clear(path.rest(), CLEARANCE) ? path : path.clearFrame();
    }

    /** Sweep the lens outside the window every frame, including through a bend or past another train. */
    private static boolean blocked(Minecraft mc, UUID carriage, PassengerWindow window, WindowLeanPath path,
                                   Pose pose, double depth, float partial) {
        if (!path.canExtend() || depth <= path.inside().sub(path.outside()).dot(path.outward())) return false;
        Vec3 end = toVec3(pose.transform(path.outside().add(path.outward().scale(depth))));
        AABB sweep = new AABB(toVec3(pose.transform(path.inside())), end).inflate(CLEARANCE);
        if (ClientCarriagePhysicsController.touchesOtherCarriage(carriage, sweep, partial)) return true;
        if (carriage == null) {
            // The static host cell is still solid. Test the exposed part beyond its exterior face.
            var cell = window.anchor();
            Vec edge = new Vec(cell.x() + .5, cell.y() + .5, cell.z() + .5).add(path.outward().scale(.5));
            double skip = Math.max(0, edge.sub(path.outside()).dot(path.outward())) + CLEARANCE + .001;
            if (depth <= skip) return false;
            sweep = new AABB(toVec3(path.outside().add(path.outward().scale(skip))), end).inflate(CLEARANCE);
        }
        return mc.level.getBlockCollisions(mc.player, sweep).iterator().hasNext();
    }

    private static Session prepare(PassengerWindow window) {
        Minecraft mc = Minecraft.getInstance();
        if (session != null || window == null || !eligible(mc, window.carriage())) {
            return null;
        }
        UUID carriage = window.carriage();
        if (mc.player.getVehicle() instanceof HexieSeatEntity seat && driverChair(seat, carriage)) return null;
        float partial = ClientRayPicker.partialTick(mc);
        Pose pose = pose(carriage, partial);
        if (pose == null) return null;
        var path = path(window, local(pose, ClientRayPicker.eye(mc, partial)));
        if (path == null) return null;
        var next = new Session(mc, window, pose, path);
        if (blocked(mc, carriage, window, path, pose, next.depth, partial)) next.retract();
        return next;
    }

    public static View available(PassengerWindow window) {
        var next = prepare(window);
        if (next == null) return View.NONE;
        return next.depth > 0 ? View.OUTSIDE : View.AGAINST;
    }

    /** Called on a short press only, after the ordinary input host resolved the nearest visible window. */
    public static boolean begin(PassengerWindow window) {
        if (session != null) return false;
        session = prepare(window);
        return session != null;
    }

    public static boolean active() { return session != null; }
    public static boolean canExtend() { return session != null && session.path.canExtend(); }
    public static boolean extendsLeft() { return session != null && session.extensionSide < 0; }
    public static void clear() { session = null; }

    public static void exit() {
        if (session == null || session.exiting >= 0) return;
        long now = Util.getMillis();
        session.exitPhase = session.phase(now);
        session.exiting = now;
    }

    private static boolean valid(Minecraft mc, Session s) {
        return mc.player == s.player && mc.level == s.level && s.player.getVehicle() == s.seat
                && eligible(mc, s.carriage) && (s.exiting < 0 || s.phase(Util.getMillis()) > 0);
    }

    public static void tick() {
        Session s = session;
        if (s == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (!valid(mc, s)) { clear(); return; }
        var current = s.window.refresh();
        if (current == null) {
            clear();
            return;
        }
        float partial = ClientRayPicker.partialTick(mc);
        Pose pose = pose(s.carriage, partial);
        if (pose == null) { clear(); return; }
        Vec eye = local(pose, ClientRayPicker.eye(mc, partial));
        if (current != s.window) {
            var next = path(current, eye);
            if (next == null || next.outward().dot(s.path.outward()) < 0) {
                clear();
                return;
            }
            // A closing sash must never leave the lens outside. Reopening only unlocks A/D.
            boolean retract = !next.canExtend() || s.depth <= s.path.minDepth()
                    || next.inside().sub(s.path.inside()).lengthSquared() > .16 * .16;
            s.path = next;
            if (retract) s.retract();
            else {
                s.previousDepth = next.clampDepth(s.previousDepth);
                s.depth = next.clampDepth(s.depth);
            }
            s.window = current;
        }
        if (!s.path.reachable(eye)) clear();
    }

    // Also catch taps shorter than one input tick. NeoForge delivers this after updating the mapping.
    private static void key(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.options.keyShift.matches(event.getKey(), event.getScanCode())) return;
        if (event.getAction() == GLFW.GLFW_RELEASE) {
            EXIT_KEY.release();
        } else if (event.getAction() == GLFW.GLFW_PRESS && EXIT_KEY.press(mc.screen == null && active())) {
            exitFromSneak(mc);
        }
    }

    private static void exitFromSneak(Minecraft mc) {
        if (mc.options.toggleCrouch().get() && mc.options.keyShift.isDown()) {
            mc.options.keyShift.setDown(true); // ToggleKeyMapping flips on a press, ignores false.
        }
        exit();
    }

    private static void movement(MovementInputUpdateEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getEntity() != mc.player) return;
        Session s = session;
        var input = event.getInput();
        // This flag feeds both vanilla dismount and the passenger input packet. A held key
        // must stay consumed even after the return animation has destroyed the session.
        if (EXIT_KEY.consume(s != null, input.shiftKeyDown)) {
            input.shiftKeyDown = false;
            exitFromSneak(mc);
        }
        if (s == null) return;
        if (!valid(mc, s)) { clear(); return; }
        int direction = (input.right ? 1 : 0) - (input.left ? 1 : 0);
        s.previousDepth = s.depth;
        if (s.exiting < 0) s.depth = s.path.clampDepth(s.depth + direction * s.extensionSide * .025);
        input.leftImpulse = 0;
        input.left = input.right = false;
    }

    public static boolean turn(double horizontal, double vertical) {
        Session s = session;
        if (s == null) return false;
        if (!valid(Minecraft.getInstance(), s)) { clear(); return false; }
        if (s.exiting < 0) {
            s.look.turn(horizontal, vertical);
            s.extensionSide = s.path.extensionSide(s.look.localYaw(), s.extensionSide);
        }
        return true;
    }

    static boolean angles(ViewportEvent.ComputeCameraAngles event) {
        Session s = session;
        if (s == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (!valid(mc, s) || event.getCamera().getEntity() != s.player) { clear(); return false; }
        float partial = (float) event.getPartialTick();
        Pose pose = pose(s.carriage, partial);
        double depth = Mth.lerp(partial, s.previousDepth, s.depth);
        if (pose == null) { clear(); return false; }
        if (blocked(mc, s.carriage, s.window, s.path, pose, depth, partial)) {
            s.retract();
            depth = s.depth;
        }
        double phase = s.phase(Util.getMillis());
        s.frame = new Frame(pose, phase, depth);
        var look = CabViewRotation.cameraAngles(s.look.world(pose.rotation()));
        float blend = s.exiting < 0 ? 1 : (float) WindowLeanPath.ease(phase / s.exitPhase);
        float tilt = (float) WindowLeanPath.ease(phase) * s.path.roll(s.look.localYaw(), depth);
        event.setYaw(Mth.rotLerp(blend, event.getYaw(), look.yawDeg()));
        event.setPitch(Mth.lerp(blend, event.getPitch(), look.pitchDeg()));
        event.setRoll(Mth.rotLerp(blend, event.getRoll(), look.rollDeg()) + tilt);
        return true;
    }

    static Vec3 position(Vec3 correctedEye) {
        Session s = session;
        if (s == null || s.frame == null) return correctedEye;
        Frame f = s.frame;
        s.frame = null;
        Vec eye = local(f.pose, correctedEye);
        return toVec3(f.pose.transform(s.path.position(eye, f.depth, f.phase)));
    }
}
