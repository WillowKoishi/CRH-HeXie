package willow.train.hexie.animation.part;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java verbatim port of legacy {@code SS7DWipers} / {@code SS7DWiperParts}
 * and {@code PantographMounting} / scissor-arm pantograph kinematics.
 */
public final class WiperAndPartKinematics {
    public static final int WIPER_SAMPLE_INTERVAL_TICKS = 20;
    public static final float WIPER_END_DWELL_TICKS = 2.0f;
    public static final float SS7D_WIPER_LEFT_STROKE_TICKS = 9.0f;
    public static final float SS7D_WIPER_RIGHT_STROKE_TICKS = 11.0f;
    /** Exact windshield rain-probe offset in north-facing block space ({@code SS7DHeadEntity.RAIN_PROBE}). */
    public static final Vec SS7D_RAIN_PROBE = new Vec(0.5, 3.25, -0.73);

    // Exact authored SS7D wiper geometry from /data/hexie/ss7d_head_geometry.json
    public static final String SS7D_WIPER_LEFT_MODEL = "hexie:block/locos/ss7d/head/wiper_left";
    public static final String SS7D_WIPER_RIGHT_MODEL = "hexie:block/locos/ss7d/head/wiper_right";
    public static final Vec SS7D_WIPER_LEFT_PIVOT = new Vec(-0.0625, 3.051684375, -0.59088625);
    public static final Vec SS7D_WIPER_RIGHT_PIVOT = new Vec(1.0625, 3.051684375, -0.59088625);
    public static final Vec SS7D_WIPER_AXIS = new Vec(0.0, 0.4848096202463371, -0.8746197071393957);
    public static final float SS7D_WIPER_LEFT_LIMIT_DEG = 72.88473701361251f;
    public static final float SS7D_WIPER_RIGHT_LIMIT_DEG = -72.8847370136125f;

    /** Rotates {@link #SS7D_RAIN_PROBE} into block-local space for {@code facing} verbatim to {@code SS7DHeadEntity.rainProbe}. */
    public static Vec ss7dRainProbeLocal(Face facing) {
        if (facing == null) return SS7D_RAIN_PROBE;
        return switch (facing) {
            case EAST -> new Vec(1.0 - SS7D_RAIN_PROBE.z(), SS7D_RAIN_PROBE.y(), SS7D_RAIN_PROBE.x());
            case SOUTH -> new Vec(1.0 - SS7D_RAIN_PROBE.x(), SS7D_RAIN_PROBE.y(), 1.0 - SS7D_RAIN_PROBE.z());
            case WEST -> new Vec(SS7D_RAIN_PROBE.z(), SS7D_RAIN_PROBE.y(), 1.0 - SS7D_RAIN_PROBE.x());
            default -> SS7D_RAIN_PROBE;
        };
    }

    /**
     * Stateful dual-blade SS7D rain-sensing wiper controller verbatim to {@code SS7DWipers} &amp; {@code SS7DHeadMovement}:
     * 9-tick left stroke, 11-tick right stroke, 2-tick end dwell, 20-tick rain probe sampling interval,
     * same-tick deduplication, and full-cycle completion before parking.
     */
    public static final class Ss7dWiperController {
        private final WiperSweep left = new WiperSweep(SS7D_WIPER_LEFT_STROKE_TICKS, SS7D_WIPER_LEFT_LIMIT_DEG);
        private final WiperSweep right = new WiperSweep(SS7D_WIPER_RIGHT_STROKE_TICKS, SS7D_WIPER_RIGHT_LIMIT_DEG);
        private long nextSample = Long.MIN_VALUE;
        private long lastTick = Long.MIN_VALUE;
        private boolean raining;

        public void tick(long nowTick, BooleanSupplier rainProbe) {
            Objects.requireNonNull(rainProbe, "rainProbe");
            if (nowTick == lastTick) return;
            lastTick = nowTick;
            if (nowTick >= nextSample) {
                raining = rainProbe.getAsBoolean();
                nextSample = nowTick + WIPER_SAMPLE_INTERVAL_TICKS;
            }
            left.tick(raining);
            right.tick(raining);
        }

        public float leftAngleDegrees(float partialTick) {
            return left.angleDegrees(partialTick);
        }

        public float rightAngleDegrees(float partialTick) {
            return right.angleDegrees(partialTick);
        }

        public float angleDegrees(int side, float partialTick) {
            return side == 0 ? left.angleDegrees(partialTick) : right.angleDegrees(partialTick);
        }

        public boolean isRaining() { return raining; }
        public boolean parked() { return left.parked() && right.parked(); }
    }

    /**
     * Pure-Java 20Hz CR200J oscillating windshield wiper state machine matching {@code CR200jFrontRenderer.advanceAnimation}
     * ({@code STEP2 = 0.0125f} at 60Hz -> {@code 0.0375f} per 20Hz logic tick, overshoot limit {@code 0.85} around {@code 0.5}).
     */
    public static final class Cr200jWiperChaser {
        private static final float STEP_PER_TICK = 0.0375f;
        private static final double LIMIT = 0.85;

        private float prevCounter = 0.5f;
        private float counter = 0.5f;
        private boolean negativeDirection;

        public void tick(boolean active) {
            prevCounter = counter;
            if (active || (counter >= 0.0f && counter <= 1.0f)) {
                if (counter > 0.5 + LIMIT || counter < 0.5 - LIMIT) {
                    counter = (float) MathClamp.clamp(counter, 0.5 - LIMIT, 0.5 + LIMIT);
                    negativeDirection = !negativeDirection;
                }
                counter += negativeDirection ? -STEP_PER_TICK : STEP_PER_TICK;
            }
        }

        public float value(float partialTick) {
            double pt = MathClamp.clamp(partialTick, 0.0, 1.0);
            return (float) (prevCounter + pt * ((double) counter - prevCounter));
        }

        public float counter() { return counter; }
        public boolean negativeDirection() { return negativeDirection; }
    }

    private WiperAndPartKinematics() {}

    /** Single oscillating wiper sweep cycle verbatim from {@code SS7DWipers.Sweep}. */
    public static final class WiperSweep {
        private final float strokeTicks;
        private final float limitDegrees;
        private float phase;
        private float previous;
        private float current;

        public WiperSweep(float strokeTicks, float limitDegrees) {
            if (!Float.isFinite(strokeTicks) || strokeTicks <= 0.0f) {
                throw new IllegalArgumentException("strokeTicks must be positive");
            }
            this.strokeTicks = strokeTicks;
            this.limitDegrees = limitDegrees;
        }

        /** Advances one 20Hz tick. Always finishes the current cycle before parking at rest (0 deg). */
        public void tick(boolean active) {
            previous = current;
            float period = 2.0f * (strokeTicks + WIPER_END_DWELL_TICKS);
            if (active || phase != 0.0f) {
                phase += 1.0f;
                if (phase >= period) phase = 0.0f;
            }
            if (phase <= strokeTicks) {
                current = ease(phase);
            } else if (phase <= strokeTicks + WIPER_END_DWELL_TICKS) {
                current = limitDegrees;
            } else {
                current = ease(Math.max(0.0f, 2.0f * strokeTicks + WIPER_END_DWELL_TICKS - phase));
            }
        }

        private float ease(float progress) {
            return (float) (limitDegrees * (1.0 - Math.cos(Math.PI * progress / strokeTicks)) * 0.5);
        }

        public float angleDegrees(float partialTick) {
            double pt = MathClamp.clamp(partialTick, 0.0, 1.0);
            return (float) (previous + pt * (current - previous));
        }

        public float phase() { return phase; }
        public boolean parked() { return phase == 0.0f && current == 0.0f && previous == 0.0f; }
    }

    /** Wiper blade transform pivoting around {@code pivot} along {@code axis} by {@code angleDeg}. */
    public static Mat4 wiperBladeTransform(Vec pivot, Vec axis, double angleDeg) {
        return Mat4.translation(pivot)
                .mul(Mat4.rotationAxis(Math.toRadians(angleDeg), axis))
                .mul(Mat4.translation(-pivot.x(), -pivot.y(), -pivot.z()));
    }

    /** Verbatim Z4 emitter for both SS7D 3D wiper blades oriented by head {@code facing}. */
    public static List<ModelPartRef> emitSs7dWiperParts(Face facing, float leftAngleDeg, float rightAngleDeg) {
        double yawDeg = switch (facing) {
            case EAST -> -90.0;
            case SOUTH -> 180.0;
            case WEST -> 90.0;
            default -> 0.0;
        };
        Mat4 orient = Mat4.translation(0.5, 0.0, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(-0.5, 0.0, -0.5));
        Mat4 leftMat = orient.mul(wiperBladeTransform(SS7D_WIPER_LEFT_PIVOT, SS7D_WIPER_AXIS, leftAngleDeg));
        Mat4 rightMat = orient.mul(wiperBladeTransform(SS7D_WIPER_RIGHT_PIVOT, SS7D_WIPER_AXIS, rightAngleDeg));
        return List.of(
                new ModelPartRef(SS7D_WIPER_LEFT_MODEL, "cutout", RenderPose.fromMat4(leftMat), InstanceParams.DEFAULT),
                new ModelPartRef(SS7D_WIPER_RIGHT_MODEL, "cutout", RenderPose.fromMat4(rightMat), InstanceParams.DEFAULT)
        );
    }

    /**
     * Exact support-block height offset from {@code PantographMounting.offset}:
     * snaps a roof-mounted pantograph down onto a partial-height HeXie roof block {@code top in (0, 1)}.
     */
    public static double pantographSupportOffsetY(double supportBlockTopY) {
        return supportBlockTopY > 0.0 && supportBlockTopY < 1.0 ? supportBlockTopY - 1.0 : 0.0;
    }

    /**
     * Evaluates single-arm pantograph lower-arm pitch, upper-arm counter-pitch, and collector head height
     * for normalized extension {@code progress} in [0, 1].
     */
    public record PantographPose(double lowerArmDeg, double upperArmDeg, double collectorHeightMeters) {}

    public static PantographPose evaluatePantograph(double progress, double minDeg, double maxDeg,
                                                    double lowerArmLength, double upperArmLength) {
        double p = MathClamp.clamp(progress, 0.0, 1.0);
        double s = p * p * (3.0 - 2.0 * p);
        double lowerDeg = minDeg + (maxDeg - minDeg) * s;
        double lowerRad = Math.toRadians(lowerDeg);
        // Single-arm pantograph keeps the upper arm mirrored to raise the collector head vertically.
        double upperDeg = -2.0 * lowerDeg;
        double height = (lowerArmLength + upperArmLength) * Math.sin(lowerRad);
        return new PantographPose(lowerDeg, upperDeg, Math.max(0.0, height));
    }
}
