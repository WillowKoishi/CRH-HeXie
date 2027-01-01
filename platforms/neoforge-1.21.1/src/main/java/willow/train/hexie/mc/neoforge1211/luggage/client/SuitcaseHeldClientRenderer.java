package willow.train.hexie.mc.neoforge1211.luggage.client;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.luggage.SuitcaseDragKinematics;
import willow.train.hexie.luggage.SuitcaseStyle;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/**
 * Pure HeXieRenderEngine client renderer for player-held rolling suitcases (main hand, offhand,
 * or both hands, with left-handed mirroring and carriage-relative velocity kinematics).
 *
 * <p>Submits dynamic {@link ActionGroupFrame}s directly to {@link HexieCore#renderer()} with zero
 * custom BER or vanilla buffer hooks, avoiding Sodium/Iris/Flywheel conflicts.</p>
 */
public final class SuitcaseHeldClientRenderer {
    private static final String SOURCE_ID = "hexie:held_luggage";
    private static final double MAX_RENDER_DIST_SQ = 48.0 * 48.0;
    private static final AtomicLong FRAME_SEQ = new AtomicLong(1L);

    private record HandKey(UUID playerId, boolean rightSide) {}

    private static final class TrackedHand {
        final SuitcaseDragKinematics kinematics = new SuitcaseDragKinematics();
        UUID lastCarriageId;
        Vec lastRefPos;
        long lastNanos;
        long lastSeenFrame;
        SuitcaseDragKinematics.PoseSample lastSample;
    }

    private static final Map<HandKey, TrackedHand> HANDS = new HashMap<>();
    private static boolean installed;
    private static boolean hadSubmittedGroups;

    private SuitcaseHeldClientRenderer() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(SuitcaseHeldClientRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(SuitcaseHeldClientRenderer::onRenderHand);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clear());
    }

    public static void clear() {
        HANDS.clear();
        if (hadSubmittedGroups) {
            hadSubmittedGroups = false;
            var renderer = HexieCore.renderer();
            if (renderer != null) {
                renderer.submit(RenderSubmission.builder(SOURCE_ID, FRAME_SEQ.incrementAndGet(), 0f).build());
            }
        }
    }

    /** Hide vanilla's miniature first-person held block cube for suitcases; the real grounded suitcase renders in world space. */
    private static void onRenderHand(RenderHandEvent event) {
        if (SuitcaseDataComponents.isSuitcase(event.getItemStack())) {
            event.setCanceled(true);
        }
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            clear();
            return;
        }
        var renderer = HexieCore.renderer();
        if (renderer == null) return;

        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camPos = event.getCamera().getPosition();
        long nowNanos = System.nanoTime();
        long frameId = FRAME_SEQ.incrementAndGet();

        RenderSubmission.Builder builder = RenderSubmission.builder(SOURCE_ID, frameId, partial);
        int groupCount = 0;

        for (AbstractClientPlayer player : mc.level.players()) {
            if (!player.isAlive() || player.isSpectator()) continue;
            Vec3 vanillaPos = new Vec3(
                    Mth.lerp(partial, player.xOld, player.getX()),
                    Mth.lerp(partial, player.yOld, player.getY()),
                    Mth.lerp(partial, player.zOld, player.getZ()));
            Vec3 carriageOffset = ClientCarriagePhysicsController.renderOffset(player, partial);
            Vec3 visualPos = vanillaPos.add(carriageOffset);
            if (visualPos.distanceToSqr(camPos) > MAX_RENDER_DIST_SQ) continue;

            ItemStack main = player.getMainHandItem();
            ItemStack off = player.getOffhandItem();
            boolean mainSuitcase = SuitcaseDataComponents.isSuitcase(main);
            boolean offSuitcase = SuitcaseDataComponents.isSuitcase(off);
            if (!mainSuitcase && !offSuitcase) continue;

            boolean mainIsRight = player.getMainArm() == HumanoidArm.RIGHT;
            UUID carriageId = ClientCarriagePhysicsController.mountedOrStandingCarriageId(player);
            RenderPose carriagePose = carriageId != null
                    ? NeoForgeConsistClientBridge.interpolatedRenderPose(carriageId, partial).orElse(null)
                    : null;

            double bodyYawDeg = Mth.lerp(partial, player.yBodyRotO, player.yBodyRot);
            boolean sitting = player.isPassenger();
            boolean airborne = !sitting && !player.onGround() && carriageId == null;
            boolean sprinting = !sitting && player.isSprinting();

            if (mainSuitcase) {
                emitHand(builder, player, main, mainIsRight, visualPos, carriageId, carriagePose,
                        bodyYawDeg, sprinting, airborne, sitting, nowNanos, frameId);
                groupCount++;
            }
            if (offSuitcase) {
                emitHand(builder, player, off, !mainIsRight, visualPos, carriageId, carriagePose,
                        bodyYawDeg, sprinting, airborne, sitting, nowNanos, frameId);
                groupCount++;
            }
        }

        // Prune stale tracked hands
        Iterator<Map.Entry<HandKey, TrackedHand>> it = HANDS.entrySet().iterator();
        while (it.hasNext()) {
            if (frameId - it.next().getValue().lastSeenFrame > 120L) {
                it.remove();
            }
        }

        if (groupCount > 0 || hadSubmittedGroups) {
            renderer.submit(builder.build());
            hadSubmittedGroups = groupCount > 0;
        }
    }

    private static void emitHand(RenderSubmission.Builder builder, AbstractClientPlayer player, ItemStack stack,
                                 boolean rightSide, Vec3 visualWorldPos, UUID carriageId, RenderPose carriagePose,
                                 double bodyYawDeg, boolean sprinting, boolean airborne, boolean sitting,
                                 long nowNanos, long frameId) {
        SuitcaseStyle style = SuitcaseDataComponents.style(stack);
        HandKey key = new HandKey(player.getUUID(), rightSide);
        TrackedHand tracked = HANDS.computeIfAbsent(key, k -> new TrackedHand());

        // Reference position in carriage-local space when aboard a moving train, else world space.
        Vec refPos;
        Quat frameRot;
        if (carriagePose != null) {
            Quat invCarRot = carriagePose.rotation().normalize().conjugate();
            Vec worldVec = new Vec(visualWorldPos.x, visualWorldPos.y, visualWorldPos.z);
            refPos = invCarRot.rotate(worldVec.subtract(carriagePose.translation()));
            frameRot = carriagePose.rotation().normalize();
        } else {
            refPos = new Vec(visualWorldPos.x, visualWorldPos.y, visualWorldPos.z);
            frameRot = Quat.IDENTITY;
        }

        double dt = tracked.lastNanos == 0L ? 0.016 : Math.max(0.001, Math.min(0.10, (nowNanos - tracked.lastNanos) * 1e-9));
        double fwdSpeed = 0.0;
        double latSpeed = 0.0;
        if (tracked.lastRefPos != null && java.util.Objects.equals(tracked.lastCarriageId, carriageId)) {
            double vx = (refPos.x() - tracked.lastRefPos.x()) / dt;
            double vz = (refPos.z() - tracked.lastRefPos.z()) / dt;
            // Minecraft yaw: 0 deg = +Z (south), 90 deg = -X (west) -> forward = (-sin(yaw), 0, cos(yaw))
            double yawRad = Math.toRadians(bodyYawDeg);
            double fwdX = -Math.sin(yawRad);
            double fwdZ = Math.cos(yawRad);
            double rightX = -Math.cos(yawRad);
            double rightZ = -Math.sin(yawRad);
            fwdSpeed = vx * fwdX + vz * fwdZ;
            latSpeed = vx * rightX + vz * rightZ;
        }
        tracked.lastRefPos = refPos;
        tracked.lastCarriageId = carriageId;
        tracked.lastNanos = nowNanos;
        tracked.lastSeenFrame = frameId;

        var sample = tracked.kinematics.step(
                new SuitcaseDragKinematics.Input(dt, fwdSpeed, latSpeed, bodyYawDeg, sprinting, airborne, sitting, rightSide),
                style);
        tracked.lastSample = sample;

        // Place suitcase relative to player feet in frame space (carriage-local or world)
        double yawRad = Math.toRadians(bodyYawDeg + sample.yawLagDeg());
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        Vec localAnchor = new Vec(
                refPos.x() + rightX * sample.sideOffset() - fwdX * sample.backOffset(),
                refPos.y() + sample.liftY(),
                refPos.z() + rightZ * sample.sideOffset() - fwdZ * sample.backOffset());

        // Suitcase upright model has wheels at Y=0, bottom center at (0.5, 0, 0.5), ribbed front at -Z (forward).
        // Rotate by bodyYaw + yawLag so ribbed front faces player travel direction, then tilt backward toward player.
        Quat faceYaw = Quat.rotationY(Math.toRadians(-(bodyYawDeg + sample.yawLagDeg()) + 180.0));
        Quat tiltBack = Quat.rotationX(Math.toRadians(-sample.tiltBackDeg()));
        Quat localRot = faceYaw.mul(tiltBack);

        Quat worldRot = frameRot.mul(localRot);
        Vec worldAnchor = carriagePose != null
                ? carriagePose.translation().add(frameRot.rotate(localAnchor))
                : localAnchor;

        Vec pivot = new Vec(0.5, 0.0, 0.5);
        Vec bodyTranslation = worldAnchor.subtract(worldRot.rotate(pivot));
        RenderPose bodyPose = RenderPose.rigid(bodyTranslation, worldRot);

        // Stable structure revision per style so HeXieRenderEngine uploads the GPU mesh once and
        // updates only the group transform each frame (zero per-frame VBO rebuilds).
        long bodyRev = (style.bodyModelPath().hashCode() & 0x7FFFFFFFL) | 1L;
        long bodyGid = ActionGroupId.forMovingPart(player.getUUID(), rightSide ? "luggage:r" : "luggage:l");
        builder.addGroup(new ActionGroupFrame(
                bodyGid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                bodyRev, bodyPose, Optional.empty(),
                List.of(ModelPartRef.of(style.bodyModelPath(), "cutout", RenderPose.IDENTITY)),
                InstanceParams.DEFAULT));

        if (style.hasRetractableHandle() && !style.handleModelPath().isEmpty() && sample.handleExtension() > 0.01) {
            double extY = sample.handleExtension() * style.handleMaxExtension();
            long handleRev = (style.handleModelPath().hashCode() & 0x7FFFFFFFL) | 1L;
            long handleGid = ActionGroupId.forMovingPart(player.getUUID(), rightSide ? "luggage:rh" : "luggage:lh");
            builder.addGroup(new ActionGroupFrame(
                    handleGid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                    handleRev, RenderPose.translated(0.0, extY, 0.0), Optional.empty(),
                    List.of(ModelPartRef.of(style.handleModelPath(), "cutout", RenderPose.IDENTITY)),
                    InstanceParams.DEFAULT));
        }
    }

    /** Query helper for third-person arm pose mixin. */
    public static float armReachTilt(AbstractClientPlayer player, boolean rightArm) {
        TrackedHand tracked = HANDS.get(new HandKey(player.getUUID(), rightArm));
        if (tracked == null || tracked.lastSample == null) return 0.18f;
        return (float) Mth.clamp(0.14 + tracked.lastSample.tiltBackDeg() * 0.010, 0.10, 0.52);
    }
}
