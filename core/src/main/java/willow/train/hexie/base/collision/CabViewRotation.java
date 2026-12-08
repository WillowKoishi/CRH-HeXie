package willow.train.hexie.base.collision;

import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Quat;

/**
 * Pure-Java carriage-local mouse look math faithfully matching original HeXie's {@code CabViewRotation}.
 * Minecraft's camera looks along local -Z. Preserves the horizontal < 1e-6 gimbal-lock recovery branch.
 */
public final class CabViewRotation {
    public record Angles(float yawDeg, float pitchDeg, float rollDeg) {}

    private double yaw;
    private double pitch;

    public double localYaw() { return yaw; }
    public double localPitch() { return pitch; }

    public void start(Quat frameRotation, float worldYawDeg, float worldPitchDeg) {
        Quat local = multiply(conjugate(frameRotation), viewRotation(worldYawDeg, worldPitchDeg));
        Angles angles = cameraAngles(local);
        this.yaw = angles.yawDeg();
        this.pitch = angles.pitchDeg();
    }

    public void turn(double horizontal, double vertical) {
        this.yaw = Math.IEEEremainder(this.yaw + horizontal * 0.15, 360.0);
        this.pitch = MathClamp.clamp(this.pitch + vertical * 0.15, -90.0, 90.0);
    }

    public Quat world(Quat cabRotation) {
        return multiply(cabRotation, viewRotation(this.yaw, this.pitch));
    }

    /** Exact JOML {@code rotationYXZ(toRadians(180 - yaw), toRadians(-pitch), 0)} quaternion construction. */
    public static Quat viewRotation(double yawDeg, double pitchDeg) {
        double halfY = Math.toRadians(180.0 - yawDeg) * 0.5;
        double halfX = Math.toRadians(-pitchDeg) * 0.5;
        double sy = Math.sin(halfY), cy = Math.cos(halfY);
        double sx = Math.sin(halfX), cx = Math.cos(halfX);
        // R_y(y) * R_x(x) with z = 0:
        // x = cy * sx, y = sy * cx, z = -sy * sx, w = cy * cx
        return new Quat(cy * sx, sy * cx, -sy * sx, cy * cx);
    }

    /** Exact inverse of Minecraft's {@code Camera.setRotation(yaw, pitch, roll)}. */
    public static Angles cameraAngles(Quat rotation) {
        double x = rotation.x(), y = rotation.y(), z = rotation.z(), w = rotation.w();
        double backX = 2.0 * (x * z + w * y);
        double backZ = w * w - x * x - y * y + z * z;
        double horizontal = Math.hypot(backX, backZ);
        double pitchRad = Math.atan2(2.0 * (w * x - y * z), horizontal);
        double yawRad;
        double rollRad;
        if (horizontal < 1e-6) {
            // Looking straight up or down leaves one combined yaw/roll angle. The camera's
            // right axis still gives that heading even when its forward axis is vertical.
            yawRad = Math.atan2(2.0 * (w * y - x * z), w * w + x * x - y * y - z * z);
            rollRad = 0.0;
        } else {
            yawRad = Math.atan2(backX, backZ);
            rollRad = Math.atan2(2.0 * (x * y + w * z), w * w - x * x + y * y - z * z);
        }
        return new Angles(
                180.0f - (float) Math.toDegrees(yawRad),
                -(float) Math.toDegrees(pitchRad),
                -(float) Math.toDegrees(rollRad));
    }

    private static Quat conjugate(Quat q) {
        return new Quat(-q.x(), -q.y(), -q.z(), q.w());
    }

    private static Quat multiply(Quat a, Quat b) {
        return new Quat(
                a.w() * b.x() + a.x() * b.w() + a.y() * b.z() - a.z() * b.y(),
                a.w() * b.y() - a.x() * b.z() + a.y() * b.w() + a.z() * b.x(),
                a.w() * b.z() + a.x() * b.y() - a.y() * b.x() + a.z() * b.w(),
                a.w() * b.w() - a.x() * b.x() - a.y() * b.y() - a.z() * b.z());
    }
}
