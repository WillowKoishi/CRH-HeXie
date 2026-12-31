package willow.train.hexie.mc.neoforge1211.consist;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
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
import willow.train.hexie.base.collision.CabViewRotation;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.SpatialPicker;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.WindowLeanPath;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;
import willow.train.hexie.mc.neoforge1211.render.WindowTrackDepth;

import static willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge.toVec;
import static willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge.toVec3;

/** Local passenger camera only. No body rotations, rider state, movement packets or collision changes. */
public final class WindowLeanCamera {
    private static final double ENTER_MS = 410, EXIT_MS = 330;
    private static final double CLEARANCE = .085;
    private static Session session;

    private WindowLeanCamera() {}

    private static final class Session {
        final LocalPlayer player;
        final ClientLevel level;
        final Entity seat;
        final UUID carriage;
        final CabViewRotation look = new CabViewRotation();
        final long started = Util.getMillis();
        StickerEntry entry;
        WindowTrackDepth track;
        WindowLeanPath path;
        double previousDepth = .25, depth = .25;
        long exiting = -1;
        double exitPhase;
        Frame frame;

        Session(Minecraft mc, UUID carriage, StickerEntry entry, Pose pose, WindowTrackDepth track, WindowLeanPath path) {
            player = mc.player;
            level = mc.level;
            seat = player.getVehicle();
            this.carriage = carriage;
            this.entry = entry;
            this.track = track;
            this.path = path;
            look.start(pose.rotation(), player.getYRot(), player.getXRot());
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

    private static WindowLeanPath path(UUID carriage, StickerEntry entry, Vec eye, WindowTrackDepth depth) {
        if (depth == null || depth.aperture() == null || depth.aperture().isEmpty()) return null;
        Vec normal = StickerPlaneMath.outward(entry.facing());
        Vec mid = StickerPlaneMath.faceCenter(entry.anchorCell(), entry.facing()).add(normal.scale(depth.center()));
        // A static build has no enclosing carriage. The side from which the player approached is the cabin.
        boolean inward = carriage == null ? eye.sub(mid).dot(normal) > 0 : entry.window().motion().inwardPositive();
        var volume = NeoForgeConsistClientBridge.collisionVolume(carriage).orElse(null);
        if (volume != null && volume.localEnvelope() != null) {
            double center = volume.localCenter().sub(mid).dot(normal);
            if (Math.abs(center) > .10) inward = center > 0;
        }
        WindowLeanPath path = WindowLeanPath.fit(entry, eye, depth.front(), depth.back(), inward);
        if (path == null) return null;
        // The wall may only cover a part of the authored rectangle. Keep the lens inside the actual cut.
        var uv = StickerPlaneMath.project(entry.anchorCell(), entry.facing(), path.inside());
        double u = uv.u() - entry.window().offsetU(), v = uv.v() - entry.window().offsetV();
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                if (!depth.contains(u + x * CLEARANCE, v + y * CLEARANCE)) return null;
            }
        }
        return path;
    }

    /** Sweep the lens outside the window every frame, including through a bend or past another train. */
    private static boolean blocked(Minecraft mc, UUID carriage, StickerEntry entry, WindowLeanPath path,
                                   Pose pose, double depth, float partial) {
        Vec3 end = toVec3(pose.transform(path.outside().add(path.outward().scale(depth))));
        AABB sweep = new AABB(toVec3(pose.transform(path.inside())), end).inflate(CLEARANCE);
        if (ClientCarriagePhysicsController.touchesOtherCarriage(carriage, sweep, partial)) return true;
        if (carriage == null) {
            // The static host cell is still solid. Test the exposed part beyond its exterior face.
            var cell = entry.anchorCell();
            Vec edge = new Vec(cell.x() + .5, cell.y() + .5, cell.z() + .5).add(path.outward().scale(.5));
            double skip = Math.max(0, edge.sub(path.outside()).dot(path.outward())) + CLEARANCE + .001;
            if (depth <= skip) return false;
            sweep = new AABB(toVec3(path.outside().add(path.outward().scale(skip))), end).inflate(CLEARANCE);
        }
        return mc.level.getBlockCollisions(mc.player, sweep).iterator().hasNext();
    }

    private static Session prepare(UUID carriage, StickerEntry entry) {
        Minecraft mc = Minecraft.getInstance();
        if (session != null || entry == null || !WindowMechanics.canLean(entry.window()) || !eligible(mc, carriage)) {
            return null;
        }
        if (mc.player.getVehicle() instanceof HexieSeatEntity seat && driverChair(seat, carriage)) return null;
        float partial = ClientRayPicker.partialTick(mc);
        Pose pose = pose(carriage, partial);
        if (pose == null) return null;
        var track = WindowTrackDepth.lookup(carriage, entry);
        var path = path(carriage, entry, local(pose, ClientRayPicker.eye(mc, partial)), track);
        if (path == null || blocked(mc, carriage, entry, path, pose, .25, partial)) return null;
        return new Session(mc, carriage, entry, pose, track, path);
    }

    public static boolean canBegin(UUID carriage, StickerEntry entry) {
        return prepare(carriage, entry) != null;
    }

    /** Called on a short press only, after the ordinary input host resolved the nearest visible window. */
    public static boolean begin(UUID carriage, StickerEntry entry) {
        if (session != null) return false;
        session = prepare(carriage, entry);
        return session != null;
    }

    public static boolean active() { return session != null; }
    public static boolean extendsLeft() { return session != null && session.path.side() < 0; }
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

    /** The sticker controller supplies live data. The camera never owns or mutates the attachment store. */
    public static void tick(BiFunction<UUID, StickerEntry, StickerEntry> lookup) {
        Session s = session;
        if (s == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (!valid(mc, s)) { clear(); return; }
        var current = lookup.apply(s.carriage, s.entry);
        if (current == null || !current.id().equals(s.entry.id()) || !current.anchorKey().equals(s.entry.anchorKey())
                || !WindowMechanics.canLean(current.window())) { clear(); return; }
        float partial = ClientRayPicker.partialTick(mc);
        Pose pose = pose(s.carriage, partial);
        if (pose == null) { clear(); return; }
        Vec eye = local(pose, ClientRayPicker.eye(mc, partial));
        var track = WindowTrackDepth.lookup(s.carriage, current);
        if (track != s.track || !current.window().equals(s.entry.window())) {
            var next = path(s.carriage, current, eye, track);
            // Slide with a closing sash, but never jump across a fixed panel when a lower opening
            // is replaced by an upper one, or follow a moved window to a different position.
            if (next == null || next.outward().dot(s.path.outward()) < 0
                    || next.inside().sub(s.path.inside()).lengthSquared() > .16 * .16) {
                clear();
                return;
            }
            s.path = next;
            s.track = track;
            s.entry = current;
        }
        if (!s.path.reachable(eye)) clear();
    }

    private static void movement(MovementInputUpdateEvent event) {
        Session s = session;
        if (s == null || event.getEntity() != s.player) return;
        if (!valid(Minecraft.getInstance(), s)) { clear(); return; }
        var input = event.getInput();
        int direction = (input.right ? 1 : 0) - (input.left ? 1 : 0);
        s.previousDepth = s.depth;
        if (s.exiting < 0) s.depth = Mth.clamp(s.depth + direction * s.path.side() * .025, .12, .45);
        input.leftImpulse = 0;
        input.left = input.right = false;
    }

    public static boolean turn(double horizontal, double vertical) {
        Session s = session;
        if (s == null) return false;
        if (!valid(Minecraft.getInstance(), s)) { clear(); return false; }
        if (s.exiting < 0) s.look.turn(horizontal, vertical);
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
        if (pose == null || blocked(mc, s.carriage, s.entry, s.path, pose, depth, partial)) {
            clear();
            return false;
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
