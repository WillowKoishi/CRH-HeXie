package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Vec;

/** Smoothed motion in blocks per second. Each render pass samples at its own cadence. */
final class CameraMotion {
    private static final double TELEPORT_DISTANCE = 128.0;
    private static final double MAX_GAP_SECONDS = 0.5;

    static CameraMotion terrain() { return new CameraMotion(10.0, 0.55, 48.0, false); }
    static CameraMotion shadows() { return new CameraMotion(10.0, 0.40, 32.0, false); }
    static CameraMotion lightVolume() { return new CameraMotion(8.0, 0.55, 44.0, true); }

    private final double threshold;
    private final double leadSeconds;
    private final double maxLead;
    private final boolean vertical;
    private Vec previous;
    private long previousNanos;
    private double vx, vy, vz, speed, scale;

    private CameraMotion(double threshold, double leadSeconds, double maxLead, boolean vertical) {
        this.threshold = threshold;
        this.leadSeconds = leadSeconds;
        this.maxLead = maxLead;
        this.vertical = vertical;
    }

    void reset() {
        previous = null;
        vx = vy = vz = speed = scale = 0.0;
    }

    void update(Vec focus, long nowNanos) {
        if (previous != null) {
            double dt = Math.max(0.001, (nowNanos - previousNanos) * 1e-9);
            double dx = focus.x() - previous.x();
            double dy = vertical ? focus.y() - previous.y() : 0.0;
            double dz = focus.z() - previous.z();
            if (dt >= MAX_GAP_SECONDS || dx * dx + dy * dy + dz * dz >= TELEPORT_DISTANCE * TELEPORT_DISTANCE) {
                reset();
            } else {
                double alpha = Math.min(1.0, dt * 8.0);
                vx += (dx / dt - vx) * alpha;
                vy += (dy / dt - vy) * alpha;
                vz += (dz / dt - vz) * alpha;
                speed = vertical ? Math.sqrt(vx * vx + vy * vy + vz * vz) : Math.hypot(vx, vz);
                scale = fastMoving() ? Math.min(maxLead, speed * leadSeconds) / speed : 0.0;
            }
        }
        previous = focus;
        previousNanos = nowNanos;
    }

    double speed() { return speed; }
    boolean fastMoving() { return speed > threshold; }
    double leadX() { return vx * scale; }
    double leadY() { return Math.clamp(vy * scale, -10.0, 10.0); }
    double leadZ() { return vz * scale; }

    // Include one section behind the camera so nearby geometry stays covered.
    boolean inForwardCone(int offsetX, int offsetZ) {
        return offsetX * vx + offsetZ * vz >= -speed;
    }
}
