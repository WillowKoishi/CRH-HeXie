package willow.train.hexie.mc.neoforge1211.consist;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.base.collision.CabViewRotation;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.*;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.base.VehicleConfig;
import willow.train.hexie.mc.neoforge1211.mixin.CameraAccessor;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
import willow.train.hexie.render.RenderPose;

/**
 * One carriage-local 3-axis quaternion look direction ({@link CabViewRotation}) for the local player,
 * whether standing, seated in a passenger seat, or driving in a cab.
 *
 * <p>Preserves legacy HeXie priorities: {@link RenderFrameEvent.Pre},
 * {@link ViewportEvent.ComputeCameraAngles} ({@code LOWEST}), and {@link ViewportEvent.ComputeFov}
 * ({@code HIGHEST} — strictly standing offset, 3D {@code cabEye}, panorama 90°, and fluid
 * {@code 0.85714287F} correction; NEVER applies cab zoom FOV, which runs at {@code LOWEST} priority
 * in {@code NeoForgeCabClientController}).
 */
public final class CarriageCamera {
    private record CabSeatKey(UUID carriageId, int seatEntityId, BlockPos consolePos) {}

    private static final CabViewRotation LOOK = new CabViewRotation();
    private static volatile boolean installed;
    private static Player rider;
    private static UUID vehicleCarriageId;
    private static CabSeatKey cab;
    private static Vec cabEye;
    private static boolean cabEyeResolvedFromBody;
    private static CabViewRotation.Angles facing;
    private static Quat lastRotation;
    private static Vec3 lastCabEye;
    private static Camera pendingCamera;
    private static Vec3 standingOffset = Vec3.ZERO;
    private static boolean panorama;

    private CarriageCamera() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        WindowLeanCamera.install();
        NeoForge.EVENT_BUS.addListener(CarriageCamera::beforeFrame);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, CarriageCamera::angles);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, CarriageCamera::afterCameraSetup);
    }

    public static void clear() {
        WindowLeanCamera.clear();
        clearTrack();
        pendingCamera = null;
        standingOffset = Vec3.ZERO;
        panorama = false;
    }

    public static boolean followsSeat(Player player) {
        return isViewer(player) && player.isPassenger()
                && player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent();
    }

    public static boolean isControlling(Player player) {
        return player != null && player == rider && vehicleCarriageId != null && facing != null;
    }

    private static boolean isViewer(Player player) {
        Minecraft mc = Minecraft.getInstance();
        return player != null && player == mc.player && player == mc.getCameraEntity()
                && player.isAlive() && !player.isSpectator();
    }

    private static Quat track(float partial) {
        Player player = Minecraft.getInstance().player;
        UUID nextCarId = isViewer(player) ? ClientCarriagePhysicsController.mountedOrStandingCarriageId(player) : null;
        if (nextCarId == null) { clearTrack(); return null; }
        Optional<RenderPose> presPoseOpt = NeoForgeConsistClientBridge.interpolatedRenderPose(nextCarId, partial);
        if (presPoseOpt.isEmpty()) {
            if (player == rider && nextCarId.equals(vehicleCarriageId)
                    && NeoForgeConsistClientBridge.isActiveMotionCarriage(nextCarId)) return lastRotation;
            clearTrack();
            return null;
        }

        willow.train.hexie.base.math.Quat presRot = presPoseOpt.get().rotation().normalize();
        willow.train.hexie.base.math.Quat baseRot = NeoForgeConsistClientBridge.interpolatedBaseRenderPose(nextCarId, partial)
                .map(rp -> rp.rotation().normalize()).orElse(presRot);
        double camIntensity = VehicleConfig.SPEC.isLoaded() ? VehicleConfig.HUNTING_CAMERA_INTENSITY.get() : 0.65;
        willow.train.hexie.base.math.Quat blended = baseRot.slerp(presRot, camIntensity);
        Quat rotation = new Quat(blended.x(), blended.y(), blended.z(), blended.w());
        if (player != rider || !nextCarId.equals(vehicleCarriageId) || facing == null
                || Math.abs(player.getYRot() - facing.yawDeg()) > 1e-4f
                || Math.abs(player.getXRot() - facing.pitchDeg()) > 1e-4f) {
            LOOK.start(rotation, player.getYRot(), player.getXRot());
        }

        HexieSeatEntity cabSeat = (player.getVehicle() instanceof HexieSeatEntity s
                && s.isCabSeat() && s.attachedCarriageId().isPresent()) ? s : null;
        CabSeatKey nextCab = cabSeat != null ? new CabSeatKey(nextCarId, cabSeat.getId(), cabSeat.cabConsolePos()) : null;
        if (nextCab == null) {
            cabEye = null;
            cabEyeResolvedFromBody = false;
        } else if (player != rider || !nextCab.equals(cab) || !cabEyeResolvedFromBody) {
            resolveCabEye(nextCarId, cabSeat, player, partial);
        }

        if (player != rider || !java.util.Objects.equals(cab, nextCab)) lastCabEye = null;
        lastRotation = rotation;
        rider = player;
        vehicleCarriageId = nextCarId;
        cab = nextCab;
        return rotation;
    }

    private static void clearTrack() {
        lastRotation = null;
        lastCabEye = null;
        rider = null; vehicleCarriageId = null; cab = null;
        cabEye = null; cabEyeResolvedFromBody = false; facing = null;
    }

    private static void resolveCabEye(UUID carriageId, HexieSeatEntity seat, Player player, float partial) {
        Optional<Vec> localSeatOpt = seat.attachedLocalPos();
        if (localSeatOpt.isPresent()) {
            Vec localSeat = localSeatOpt.get();
            Cell seatCell = new Cell((int) Math.floor(localSeat.x()), (int) Math.floor(localSeat.y() + 1.0e-4), (int) Math.floor(localSeat.z()));
            var bodyOpt = NeoForgeConsistClientBridge.clientBody(carriageId);
            if (bodyOpt.isPresent()) {
                cabEyeResolvedFromBody = true;
                BlockStateData state = bodyOpt.get().cells().get(seatCell);
                if (state != null && (SeatDismountSolver.BLOCK_CRH2A_DRIVER_SEAT.equals(state.blockId())
                        || SeatDismountSolver.BLOCK_CRH2A_CAB_SEAT.equals(state.blockId()))) {
                    boolean cabSeatKind = SeatDismountSolver.BLOCK_CRH2A_CAB_SEAT.equals(state.blockId());
                    Vec eyeOff = SeatDismountSolver.driverEyeOffset(cabSeatKind, parseFace(state.properties().get("facing")));
                    cabEye = new Vec(seatCell.x() + eyeOff.x(), seatCell.y() + eyeOff.y(), seatCell.z() + eyeOff.z());
                    return;
                }
            } else {
                cabEyeResolvedFromBody = false;
            }
            cabEye = new Vec(localSeat.x(), localSeat.y() + seat.eyeHeightOffset(), localSeat.z());
            return;
        }
        cabEyeResolvedFromBody = false;
        Optional<SupportFrame> frameOpt = NeoForgeConsistClientBridge.interpolatedSupportFrame(carriageId, partial);
        if (frameOpt.isPresent()) {
            Vec3 eye = player.getEyePosition(partial);
            cabEye = frameOpt.get().local(new Vec(eye.x, eye.y, eye.z));
        } else {
            cabEye = null;
        }
    }

    private static void applyLook(Quat rotation) {
        Player player = rider;
        if (player == null) return;
        CabViewRotation.Angles raw = CabViewRotation.cameraAngles(LOOK.world(rotation));
        float continuousYaw = player.getYRot() + Mth.wrapDegrees(raw.yawDeg() - player.getYRot());
        facing = new CabViewRotation.Angles(continuousYaw, raw.pitchDeg(), raw.rollDeg());
        player.setYRot(continuousYaw); player.yRotO = continuousYaw;
        player.setXRot(facing.pitchDeg()); player.xRotO = facing.pitchDeg();
        if (player.isPassenger()) { player.yHeadRot = continuousYaw; player.yHeadRotO = continuousYaw; }
    }

    private static void update(float partial) { Quat rot = track(partial); if (rot != null) applyLook(rot); }

    /** Match movement input to the body pose at this player's tick, regardless of entity order. */
    public static void beforePlayerTick() { update(1.0f); }

    private static void beforeFrame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.level != null && mc.player != null && mc.level.tickRateManager().isEntityFrozen(mc.player)
                ? 1.0f : event.getPartialTick().getGameTimeDeltaPartialTick(true);
        update(partial);
    }

    /** Called by {@code MixinDrivingConsoleLook} at {@code Entity.turn} HEAD for carriage-local mouse turning. */
    public static boolean turn(Entity entity, double horizontal, double vertical) {
        Minecraft mc = Minecraft.getInstance();
        if (entity != mc.player || !isViewer(mc.player)) return false;
        if (horizontal == 0.0 && vertical == 0.0) return rider == entity && vehicleCarriageId != null;
        Quat rotation = track(mc.getTimer().getGameTimeDeltaPartialTick(true));
        if (rotation == null) return false;
        if (!NeoForgeCabClientController.shouldSuppressCameraTurn()) LOOK.turn(horizontal, vertical);
        applyLook(rotation);
        return true;
    }

    private static void angles(ViewportEvent.ComputeCameraAngles event) {
        Camera camera = event.getCamera();
        Entity entity = camera.getEntity();
        float partial = (float) event.getPartialTick();
        if (rider != null && entity == rider && facing != null) {
            event.setYaw(facing.yawDeg()); event.setPitch(facing.pitchDeg()); event.setRoll(facing.rollDeg());
        }
        if (camera == event.getRenderer().getMainCamera()) {
            standingOffset = (entity instanceof Player player)
                    ? ClientCarriagePhysicsController.renderOffset(player, partial) : Vec3.ZERO;
            boolean leaning = WindowLeanCamera.angles(event);
            pendingCamera = (leaning || !standingOffset.equals(Vec3.ZERO)
                    || (entity == rider && cab != null && cabEye != null)) ? camera : null;
            panorama = pendingCamera != null && event.getRenderer().isPanoramicMode();
            if (panorama) event.getRenderer().setPanoramicMode(false);
        }
    }

    private static void afterCameraSetup(ViewportEvent.ComputeFov event) {
        Camera camera = event.getCamera();
        if (!event.usedConfiguredFov() || camera != pendingCamera) return;
        pendingCamera = null;
        if (panorama) event.getRenderer().setPanoramicMode(true);
        boolean wasSubmerged = hasFluidFov(camera);
        CameraAccessor accessor = (CameraAccessor) camera;
        if (!standingOffset.equals(Vec3.ZERO)) accessor.hexie$setPosition(camera.getPosition().add(standingOffset));
        Vec3 eye = position(camera.getEntity(), camera.isDetached(), camera.getPartialTickTime(), camera.getPosition());
        Vec3 adjusted = WindowLeanCamera.position(eye);
        if (!adjusted.equals(camera.getPosition())) accessor.hexie$setPosition(adjusted);
        if (panorama) {
            event.setFOV(90.0);
        } else if (wasSubmerged != hasFluidFov(camera)) {
            double multiplier = Mth.lerp(Minecraft.getInstance().options.fovEffectScale().get(), 1.0, 0.85714287F);
            event.setFOV(wasSubmerged ? event.getFOV() / multiplier : event.getFOV() * multiplier);
        }
    }

    public static Vec3 position(Entity entity, boolean detached, float partial, Vec3 original) {
        if (entity != rider || cab == null || cabEye == null || vehicleCarriageId == null) return original;
        Optional<Pose> poseOpt = NeoForgeConsistClientBridge.interpolatedSpatialPose(vehicleCarriageId, partial);
        if (poseOpt.isPresent()) {
            Vec eyeVec = poseOpt.get().transform(cabEye);
            lastCabEye = new Vec3(eyeVec.x(), eyeVec.y(), eyeVec.z());
        }
        Vec3 eye = lastCabEye;
        if (eye == null) return original;
        return detached ? original.add(eye.subtract(entity.getEyePosition(partial).add(standingOffset))) : eye;
    }

    private static boolean hasFluidFov(Camera camera) {
        FogType fluid = camera.getFluidInCamera();
        return fluid == FogType.WATER || fluid == FogType.LAVA;
    }

    private static Face parseFace(String raw) {
        if (raw == null) return Face.NORTH;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "south" -> Face.SOUTH; case "east" -> Face.EAST; case "west" -> Face.WEST; default -> Face.NORTH;
        };
    }
}
