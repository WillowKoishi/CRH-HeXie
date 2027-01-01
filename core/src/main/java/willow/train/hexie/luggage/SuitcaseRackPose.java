package willow.train.hexie.luggage;

import java.util.Random;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.render.RenderPose;

/**
 * Authoritative server-generated flat-lying pose for a suitcase placed onto a luggage rack slot.
 *
 * <p>Four equally-likely orientations (25% each):
 * <ul>
 *   <li>{@code 0}: wheels left, ribbed front facing up</li>
 *   <li>{@code 1}: wheels right, ribbed front facing up</li>
 *   <li>{@code 2}: wheels left, smooth back facing up (upside-down)</li>
 *   <li>{@code 3}: wheels right, smooth back facing up (upside-down)</li>
 * </ul>
 * Combined with tiny bounded position/yaw jitter so a full carriage of luggage never looks cloned.</p>
 */
public record SuitcaseRackPose(int orientation, float offsetX, float offsetZ, float yawJitterDeg) {
    public static final int ORIENTATION_COUNT = 4;
    public static final float MAX_JITTER_OFFSET = 0.016f;
    public static final float MAX_JITTER_YAW_DEG = 2.2f;

    public static final SuitcaseRackPose DEFAULT = new SuitcaseRackPose(0, 0f, 0f, 0f);

    public SuitcaseRackPose {
        orientation = Math.floorMod(orientation, ORIENTATION_COUNT);
        offsetX = (float) MathClamp.clamp(Float.isFinite(offsetX) ? offsetX : 0f, -MAX_JITTER_OFFSET, MAX_JITTER_OFFSET);
        offsetZ = (float) MathClamp.clamp(Float.isFinite(offsetZ) ? offsetZ : 0f, -MAX_JITTER_OFFSET, MAX_JITTER_OFFSET);
        yawJitterDeg = (float) MathClamp.clamp(Float.isFinite(yawJitterDeg) ? yawJitterDeg : 0f, -MAX_JITTER_YAW_DEG, MAX_JITTER_YAW_DEG);
    }

    public static SuitcaseRackPose random(Random rng) {
        int ori = rng.nextInt(ORIENTATION_COUNT);
        float ox = (rng.nextFloat() * 2f - 1f) * MAX_JITTER_OFFSET;
        float oz = (rng.nextFloat() * 2f - 1f) * MAX_JITTER_OFFSET;
        float dy = (rng.nextFloat() * 2f - 1f) * MAX_JITTER_YAW_DEG;
        return new SuitcaseRackPose(ori, ox, oz, dy);
    }

    public boolean wheelsRight() {
        return (orientation & 1) != 0;
    }

    public boolean backFaceUp() {
        return (orientation & 2) != 0;
    }

    /**
     * Computes the exact rack-local {@link RenderPose} to lay an upright-authored suitcase model
     * (centered at {@code (0.5, height/2, 0.5)}, wheels at {@code Y=0}, ribbed front at {@code -Z})
     * flat on the given luggage rack slot, flush with the shelf's tilt angle.
     */
    public RenderPose toRackPose(SuitcaseStyle style, RackProfile profile, boolean left) {
        // Compute flat scale that fits both longitudinal half-block (0.50m) and rack depth cleanly.
        double maxLen = 0.465;
        double maxDepth = Math.max(0.16, profile.depth() - 0.055);
        double scaleLen = maxLen / style.uprightHeight();
        double scaleDepth = maxDepth / style.uprightWidth();
        double scale = Math.min(scaleLen, scaleDepth);

        double flatDepth = style.uprightWidth() * scale;
        double flatThick = style.uprightDepth() * scale;

        // Compute rack slope bridging the flat suitcase depth cleanly (same math as LuggageRack.slot).
        double maxSine = Math.sin(Math.toRadians(profile.angle()));
        double dCenter = MathClamp.clamp((profile.depth() + maxSine * flatThick) * 0.5 + offsetZ,
                flatDepth * 0.5 + 0.015, Math.max(flatDepth * 0.5 + 0.015, profile.depth() - flatDepth * 0.5 - 0.01));
        double halfD = flatDepth * 0.5;
        double backRise = profile.rise(dCenter - halfD);
        double frontRise = profile.rise(dCenter + halfD);
        double tilt = Math.atan2(frontRise - backRise, Math.max(0.05, flatDepth));
        double surfaceY = LuggageRack.DECK + (backRise + frontRise) * 0.5 + 0.002;
        double surfaceZ = 1.0 - dCenter;
        double surfaceX = LuggageRack.centerX(left) + offsetX;

        // Base orientation transforms upright model (+Y = wheels->top, -Z = ribbed front, +X = width)
        // into flat lying on XZ plane with +Y thickness upward:
        // Step 1: Rotate around X by +90 deg -> old -Z (ribbed front) becomes +Y (up!), old +Y (top) becomes +Z.
        // Step 2: Rotate around Y by +90 deg (or -90 deg) -> old +Y (now +Z) aligns along +X (wheels right) or -X (wheels left).
        // Step 3: If backFaceUp, flip 180 deg around the suitcase's longitudinal axis (local X after step 2).
        Quat layFlat = Quat.rotationX(Math.PI * 0.5);
        Quat alignLongitudinal = Quat.rotationY(wheelsRight() ? -Math.PI * 0.5 : Math.PI * 0.5);
        Quat flatRot = alignLongitudinal.mul(layFlat);
        if (backFaceUp()) {
            flatRot = Quat.rotationX(Math.PI).mul(flatRot);
        }
        Quat jitter = Quat.rotationY(Math.toRadians(yawJitterDeg));
        Quat slope = Quat.rotationX(tilt);
        Quat totalRot = slope.mul(jitter).mul(flatRot);

        // Model origin is (0, 0, 0) while model center is (0.5, uprightHeight/2, 0.5).
        // Place the center at surface + slopeNormal * (flatThick / 2).
        Vec centerLocal = new Vec(0.5, style.uprightHeight() * 0.5, 0.5);
        Vec centerOnRack = new Vec(surfaceX, surfaceY, surfaceZ)
                .add(slope.rotate(new Vec(0.0, flatThick * 0.5, 0.0)));
        Vec translation = centerOnRack.subtract(totalRot.rotate(centerLocal.scale(scale)));
        return RenderPose.scaled(translation, totalRot, new Vec(scale, scale, scale));
    }
}
