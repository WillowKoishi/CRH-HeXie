package willow.train.hexie.luggage;

import willow.train.hexie.base.math.MathClamp;

/**
 * Pure-Java hybrid trailing kinematics for a player-held rolling suitcase (Option C):
 * <ul>
 *   <li>Stationary / slow walk: upright 4-wheel stance tucked neatly beside the player's leg;</li>
 *   <li>Normal walk (~25 deg) &amp; sprint (~38 deg): smoothly tilts backward and trails behind;</li>
 *   <li>Walking backward: smoothly recovers upright and pushes cleanly;</li>
 *   <li>Turning &amp; sudden stops: spring-damper yaw swing lag + forward tilt follow-through;</li>
 *   <li>Sitting: retracts telescopic handle and tucks upright beside the legs;</li>
 *   <li>Jumping: gently lifts off the ground with the player's hand.</li>
 * </ul>
 */
public final class SuitcaseDragKinematics {
    public record Input(
            double dtSeconds,
            double forwardSpeedMps,
            double lateralSpeedMps,
            double bodyYawDeg,
            boolean sprinting,
            boolean airborne,
            boolean sitting,
            boolean rightSide
    ) {}

    public record PoseSample(
            double sideOffset,
            double backOffset,
            double liftY,
            double tiltBackDeg,
            double yawLagDeg,
            double handleExtension,
            double wheelAngleRad
    ) {}

    private double tiltDeg = 0.0;
    private double tiltVel = 0.0;
    private double backOffset = 0.16;
    private double sideOffset = 0.44;
    private double liftY = 0.0;
    private double handleExt = 0.85;
    private double yawLagDeg = 0.0;
    private double wheelAngleRad = 0.0;
    private double lastBodyYawDeg = Double.NaN;
    private double lastForwardSpeed = 0.0;

    public PoseSample step(Input in, SuitcaseStyle style) {
        double dt = MathClamp.clamp(in.dtSeconds(), 0.001, 0.10);
        double sideSign = in.rightSide() ? 1.0 : -1.0;

        double fwd = in.forwardSpeedMps();
        double lat = in.lateralSpeedMps();
        double horizSpeed = Math.hypot(fwd, lat);

        // Compute yaw delta (wrapped to [-180, 180]) for trailing swing inertia
        double yawDelta = 0.0;
        if (Double.isFinite(lastBodyYawDeg)) {
            yawDelta = wrapDegrees(in.bodyYawDeg() - lastBodyYawDeg);
        }
        lastBodyYawDeg = in.bodyYawDeg();

        // Target values based on hybrid Option C rules
        double targetTilt;
        double targetBack;
        double targetSide;
        double targetLift;
        double targetHandle;

        if (in.sitting()) {
            targetTilt = 0.0;
            targetBack = 0.02;
            targetSide = 0.36;
            targetLift = 0.0;
            targetHandle = 0.0;
        } else {
            targetSide = 0.44;
            targetLift = in.airborne() ? 0.16 : 0.0;
            targetHandle = style.hasRetractableHandle() ? 1.0 : 0.0;

            if (fwd < -0.25) {
                // Walking backward -> recover upright, gentle push
                targetTilt = 0.0;
                targetBack = 0.10;
            } else if (horizSpeed < 0.75) {
                // Stationary or very slow stroll -> upright 4-wheel follow beside player
                double t = MathClamp.clamp(horizSpeed / 0.75, 0.0, 1.0);
                targetTilt = t * 6.0;
                targetBack = 0.14 + t * 0.08;
                targetHandle = style.hasRetractableHandle() ? (0.85 + t * 0.15) : 0.0;
            } else if (in.sprinting() || fwd > 4.6) {
                targetTilt = 38.0;
                targetBack = 0.56;
            } else {
                // Normal walk (~4.3 m/s): ramp smoothly up to ~25 deg
                double walkFrac = MathClamp.clamp((fwd - 0.75) / 3.55, 0.0, 1.0);
                targetTilt = 6.0 + walkFrac * 19.0;
                targetBack = 0.22 + walkFrac * 0.20;
            }
        }

        // Sudden stop momentum kick (small forward rock when decelerating sharply)
        double decel = lastForwardSpeed - fwd;
        if (decel > 1.8 && !in.sitting()) {
            tiltVel -= Math.min(95.0, decel * 22.0);
        }
        lastForwardSpeed = fwd;

        // Critically-ish damped spring on tilt for natural settle & stop wobble
        double kTilt = 68.0;
        double cTilt = 13.5;
        double tiltAcc = kTilt * (targetTilt - tiltDeg) - cTilt * tiltVel;
        tiltVel += tiltAcc * dt;
        tiltDeg = MathClamp.clamp(tiltDeg + tiltVel * dt, -8.0, 46.0);

        // Smooth exponential follow for offsets, lift, and telescopic handle
        double posAlpha = 1.0 - Math.exp(-11.0 * dt);
        backOffset += (targetBack - backOffset) * posAlpha;
        sideOffset += (targetSide - sideOffset) * posAlpha;
        liftY += (targetLift - liftY) * (1.0 - Math.exp(-14.0 * dt));
        handleExt += (targetHandle - handleExt) * (1.0 - Math.exp(-10.0 * dt));

        // Turning inertia: body turns left/right -> suitcase lags slightly behind then catches up
        if (!in.sitting()) {
            yawLagDeg = MathClamp.clamp(yawLagDeg - yawDelta * 0.55, -20.0, 20.0);
        }
        yawLagDeg *= Math.exp(-8.5 * dt);

        // Integrate wheel rotation from ground/carriage-relative motion
        if (!in.airborne() && !in.sitting() && horizSpeed > 0.05) {
            double radius = Math.max(0.015, style.wheelRadius());
            double sign = fwd >= -0.05 ? 1.0 : -1.0;
            wheelAngleRad = (wheelAngleRad + sign * (horizSpeed * dt) / radius) % (Math.PI * 2.0);
        }

        return new PoseSample(
                sideOffset * sideSign,
                backOffset,
                liftY,
                tiltDeg,
                yawLagDeg,
                MathClamp.clamp(handleExt, 0.0, 1.0),
                wheelAngleRad
        );
    }

    private static double wrapDegrees(double deg) {
        double r = (deg + 180.0) % 360.0;
        if (r < 0.0) r += 360.0;
        return r - 180.0;
    }
}
