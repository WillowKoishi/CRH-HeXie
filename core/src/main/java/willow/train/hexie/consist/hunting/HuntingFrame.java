package willow.train.hexie.consist.hunting;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;

/**
 * Presentation-only carriage suspension &amp; bogey hunting offsets.
 * Authoritative rail/body kinematics and gameplay coordinates remain unchanged.
 */
public record HuntingFrame(Pose body, List<Bogey> bogeys, double referenceSpeedMps, double strength) {
    public static final HuntingFrame ZERO = new HuntingFrame(Pose.ZERO, List.of(), 0.0, 0.0);
    public static final HuntingFrame NONE = ZERO;
    private static final int BYTE_COUNT = 1;
    private static final int INT_COUNT = 2;

    public HuntingFrame {
        Objects.requireNonNull(body, "body");
        bogeys = List.copyOf(Objects.requireNonNull(bogeys, "bogeys"));
        if (!Double.isFinite(referenceSpeedMps) || referenceSpeedMps < 0.0
                || !Double.isFinite(strength) || strength < 0.0) {
            throw new IllegalArgumentException("Invalid HuntingFrame parameters");
        }
    }

    /** Offset in the normalized north-forward (-Z) body frame, including rotation-pivot correction. */
    public record Pose(Point3 offset, double yaw, double pitch, double roll) {
        public static final Pose ZERO = new Pose(new Point3(0.0, 0.0, 0.0), 0.0, 0.0, 0.0);

        public Pose(Point3 offset, double yaw, double roll) {
            this(offset, yaw, 0.0, roll);
        }

        public Pose {
            if (offset == null || !Double.isFinite(yaw) || !Double.isFinite(pitch) || !Double.isFinite(roll)) {
                throw new IllegalArgumentException("Invalid HuntingFrame.Pose");
            }
        }

        public boolean isZero() {
            return offset.x() == 0.0 && offset.y() == 0.0 && offset.z() == 0.0
                    && yaw == 0.0 && pitch == 0.0 && roll == 0.0;
        }

        public Pose interpolate(Pose next, double fraction) {
            return new Pose(
                    new Point3(
                            mix(offset.x(), next.offset.x(), fraction),
                            mix(offset.y(), next.offset.y(), fraction),
                            mix(offset.z(), next.offset.z(), fraction)),
                    mix(yaw, next.yaw, fraction),
                    mix(pitch, next.pitch, fraction),
                    mix(roll, next.roll, fraction));
        }

        /** Expresses this body offset in a 180-degree Y-reversed carriage coordinate frame. */
        public Pose reversed() {
            if (isZero()) return ZERO;
            return new Pose(new Point3(-offset.x(), offset.y(), -offset.z()), yaw, -pitch, -roll);
        }
    }

    /**
     * Per-bogey hunting wave. Phase and angular rate are transmitted instead of undersampling
     * the faster bogey oscillation across 5 Hz motion packets.
     */
    public record Bogey(
            double lateral,
            double yaw,
            double lateralAmplitude,
            double yawAmplitude,
            double phase,
            double radiansPerSecond,
            double baseLateralAmplitude,
            double baseYawAmplitude,
            double basePhase,
            double baseRadiansPerSecond) {
        public static final Bogey ZERO = new Bogey(0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

        public Bogey(double lateral, double yaw, double lateralAmplitude, double yawAmplitude,
                     double phase, double radiansPerSecond) {
            this(lateral, yaw, lateralAmplitude, yawAmplitude, phase, radiansPerSecond, 0.0, 0.0, 0.0, 0.0);
        }

        public Bogey {
            if (!Double.isFinite(lateral) || !Double.isFinite(yaw)
                    || !Double.isFinite(lateralAmplitude) || !Double.isFinite(yawAmplitude)
                    || !Double.isFinite(phase) || !Double.isFinite(radiansPerSecond)
                    || !Double.isFinite(baseLateralAmplitude) || !Double.isFinite(baseYawAmplitude)
                    || !Double.isFinite(basePhase) || !Double.isFinite(baseRadiansPerSecond)) {
                throw new IllegalArgumentException("Invalid HuntingFrame.Bogey");
            }
        }

        public boolean isZero() {
            return lateral == 0.0 && yaw == 0.0
                    && lateralAmplitude == 0.0 && yawAmplitude == 0.0
                    && baseLateralAmplitude == 0.0 && baseYawAmplitude == 0.0;
        }

        public Bogey sample(double seconds) {
            double angle = phase + radiansPerSecond * seconds;
            double baseAngle = basePhase + baseRadiansPerSecond * seconds;
            return new Bogey(
                    lateral + lateralAmplitude * Math.sin(angle) + baseLateralAmplitude * Math.sin(baseAngle),
                    yaw + yawAmplitude * Math.cos(angle) + baseYawAmplitude * Math.cos(baseAngle),
                    0.0, 0.0, 0.0, 0.0);
        }

        /** Advances the continuous wave phases by {@code seconds} while preserving amplitudes and rates. */
        public Bogey advance(double seconds) {
            if (seconds == 0.0) return this;
            return new Bogey(
                    lateral,
                    yaw,
                    lateralAmplitude,
                    yawAmplitude,
                    Math.IEEEremainder(phase + radiansPerSecond * seconds, 2.0 * Math.PI),
                    radiansPerSecond,
                    baseLateralAmplitude,
                    baseYawAmplitude,
                    Math.IEEEremainder(basePhase + baseRadiansPerSecond * seconds, 2.0 * Math.PI),
                    baseRadiansPerSecond);
        }

        public Bogey interpolate(Bogey next, double fraction) {
            return new Bogey(mix(lateral, next.lateral, fraction), mix(yaw, next.yaw, fraction), 0.0, 0.0, 0.0, 0.0);
        }

        /** Expresses this bogey oscillation in a 180-degree Y-reversed carriage/bogey frame. */
        public Bogey reversed() {
            if (isZero()) return ZERO;
            return new Bogey(
                    -lateral, yaw,
                    -lateralAmplitude, yawAmplitude, phase, radiansPerSecond,
                    -baseLateralAmplitude, baseYawAmplitude, basePhase, baseRadiansPerSecond);
        }
    }

    public double lateral() { return body.offset().x(); }
    public double vertical() { return body.offset().y(); }
    public double longitudinal() { return body.offset().z(); }
    public double yaw() { return body.yaw(); }
    public double pitch() { return body.pitch(); }
    public double roll() { return body.roll(); }

    public boolean isZero() {
        if (!body.isZero()) return false;
        for (Bogey b : bogeys) {
            if (!b.isZero()) return false;
        }
        return true;
    }

    public static HuntingFrame lerp(HuntingFrame from, HuntingFrame to, double fraction) {
        return interpolate(from, to, fraction, 0.0);
    }

    /** Evaluates both endpoints at the same playback instant before blending their parameters. */
    public static HuntingFrame interpolate(HuntingFrame from, HuntingFrame to, double fraction, double seconds) {
        HuntingFrame aFrame = from != null ? from : ZERO;
        HuntingFrame bFrame = to != null ? to : ZERO;
        if (aFrame.isZero() && bFrame.isZero()) return ZERO;
        double f = MathClamp.clamp(fraction, 0.0, 1.0);
        int count = Math.max(aFrame.bogeys.size(), bFrame.bogeys.size());
        var parts = new ArrayList<Bogey>(count);
        for (int i = 0; i < count; i++) {
            Bogey b = i < bFrame.bogeys.size() ? bFrame.bogeys.get(i).sample((f - 1.0) * seconds) : Bogey.ZERO;
            Bogey a = i < aFrame.bogeys.size() ? aFrame.bogeys.get(i).sample(f * seconds) : Bogey.ZERO;
            parts.add(a.interpolate(b, f));
        }
        return new HuntingFrame(
                aFrame.body.interpolate(bFrame.body, f),
                parts,
                mix(aFrame.referenceSpeedMps, bFrame.referenceSpeedMps, f),
                mix(aFrame.strength, bFrame.strength, f));
    }

    /**
     * Blends two packet frames at {@code fraction} over {@code spanSeconds} while retaining
     * phase-continuous wave rates on each bogey so a downstream sub-tick renderer can evaluate
     * smooth high-frequency bogey hunting without chord-shrinking.
     */
    public static HuntingFrame blendWave(HuntingFrame from, HuntingFrame to, double fraction, double spanSeconds) {
        HuntingFrame aFrame = from != null ? from : ZERO;
        HuntingFrame bFrame = to != null ? to : ZERO;
        if (aFrame.isZero() && bFrame.isZero()) return ZERO;
        double f = MathClamp.clamp(fraction, 0.0, 1.0);
        int count = Math.max(aFrame.bogeys.size(), bFrame.bogeys.size());
        var parts = new ArrayList<Bogey>(count);
        for (int i = 0; i < count; i++) {
            Bogey a = i < aFrame.bogeys.size() ? aFrame.bogeys.get(i) : Bogey.ZERO;
            Bogey b = i < bFrame.bogeys.size() ? bFrame.bogeys.get(i) : Bogey.ZERO;
            Bogey bAtInstant = b.advance((f - 1.0) * spanSeconds);
            Bogey aAtInstant = a.advance(f * spanSeconds);
            double phase = mixAngle(aAtInstant.phase, bAtInstant.phase, f);
            double basePhase = mixAngle(aAtInstant.basePhase, bAtInstant.basePhase, f);
            parts.add(new Bogey(
                    mix(a.lateral, b.lateral, f),
                    mix(a.yaw, b.yaw, f),
                    mix(a.lateralAmplitude, b.lateralAmplitude, f),
                    mix(a.yawAmplitude, b.yawAmplitude, f),
                    phase,
                    mix(a.radiansPerSecond, b.radiansPerSecond, f),
                    mix(a.baseLateralAmplitude, b.baseLateralAmplitude, f),
                    mix(a.baseYawAmplitude, b.baseYawAmplitude, f),
                    basePhase,
                    mix(a.baseRadiansPerSecond, b.baseRadiansPerSecond, f)));
        }
        return new HuntingFrame(
                aFrame.body.interpolate(bFrame.body, f),
                parts,
                mix(aFrame.referenceSpeedMps, bFrame.referenceSpeedMps, f),
                mix(aFrame.strength, bFrame.strength, f));
    }

    public HuntingFrame sample() {
        if (isZero()) return ZERO;
        var sampled = new ArrayList<Bogey>(bogeys.size());
        for (Bogey b : bogeys) {
            sampled.add(b.sample(0.0));
        }
        return new HuntingFrame(body, sampled, referenceSpeedMps, strength);
    }

    public HuntingFrame advance(double seconds) {
        if (isZero() || seconds == 0.0) return this;
        var advanced = new ArrayList<Bogey>(bogeys.size());
        for (Bogey b : bogeys) {
            advanced.add(b.advance(seconds));
        }
        return new HuntingFrame(body, advanced, referenceSpeedMps, strength);
    }

    /** Expresses this hunting frame in a 180-degree Y-reversed carriage coordinate frame. */
    public HuntingFrame reversed() {
        if (isZero()) return ZERO;
        var revBogeys = new ArrayList<Bogey>(bogeys.size());
        for (Bogey b : bogeys) {
            revBogeys.add(b.reversed());
        }
        return new HuntingFrame(body.reversed(), revBogeys, referenceSpeedMps, strength);
    }

    public Bogey bogey(int index) {
        return index >= 0 && index < bogeys.size() ? bogeys.get(index) : Bogey.ZERO;
    }

    /** Compact binary encoding (1 byte when zero; float32 fields when active). */
    public static void writeTo(DataOutputStream out, HuntingFrame frame) throws IOException {
        if (frame == null || frame.isZero()) {
            out.writeByte(0);
            return;
        }
        int count = frame.bogeys().size();
        boolean wide = count > 0xff;
        out.writeByte(wide ? INT_COUNT : BYTE_COUNT);
        Pose p = frame.body();
        out.writeFloat((float) p.offset().x());
        out.writeFloat((float) p.offset().y());
        out.writeFloat((float) p.offset().z());
        out.writeFloat((float) p.yaw());
        out.writeFloat((float) p.pitch());
        out.writeFloat((float) p.roll());
        out.writeFloat((float) frame.referenceSpeedMps());
        out.writeFloat((float) frame.strength());
        if (wide) out.writeInt(count);
        else out.writeByte(count);
        for (Bogey b : frame.bogeys()) {
            out.writeFloat((float) b.lateral());
            out.writeFloat((float) b.yaw());
            out.writeFloat((float) b.lateralAmplitude());
            out.writeFloat((float) b.yawAmplitude());
            out.writeFloat((float) b.phase());
            out.writeFloat((float) b.radiansPerSecond());
            out.writeFloat((float) b.baseLateralAmplitude());
            out.writeFloat((float) b.baseYawAmplitude());
            out.writeFloat((float) b.basePhase());
            out.writeFloat((float) b.baseRadiansPerSecond());
        }
    }

    public static HuntingFrame readFrom(DataInputStream in) throws IOException {
        int present = in.readUnsignedByte();
        if (present == 0) {
            return ZERO;
        }
        if (present != BYTE_COUNT && present != INT_COUNT) {
            throw new IOException("Invalid HuntingFrame flag byte: " + present);
        }
        float ox = readFiniteFloat(in, "huntingOffsetX");
        float oy = readFiniteFloat(in, "huntingOffsetY");
        float oz = readFiniteFloat(in, "huntingOffsetZ");
        float yaw = readFiniteFloat(in, "huntingYaw");
        float pitch = readFiniteFloat(in, "huntingPitch");
        float roll = readFiniteFloat(in, "huntingRoll");
        float ref = readFiniteFloat(in, "huntingRefSpeed");
        float strength = readFiniteFloat(in, "huntingStrength");
        if (ref < 0.0f || strength < 0.0f) {
            throw new IOException("Negative HuntingFrame speed/strength");
        }
        int count = present == INT_COUNT ? in.readInt() : in.readUnsignedByte();
        if (count < 0) throw new IOException("Negative HuntingFrame bogey count: " + count);
        List<Bogey> parts = new ArrayList<>(Math.min(count, 16));
        for (int i = 0; i < count; i++) {
            parts.add(new Bogey(
                    readFiniteFloat(in, "bogeyLat"),
                    readFiniteFloat(in, "bogeyYaw"),
                    readFiniteFloat(in, "bogeyLatAmp"),
                    readFiniteFloat(in, "bogeyYawAmp"),
                    readFiniteFloat(in, "bogeyPhase"),
                    readFiniteFloat(in, "bogeyRate"),
                    readFiniteFloat(in, "bogeyBaseLatAmp"),
                    readFiniteFloat(in, "bogeyBaseYawAmp"),
                    readFiniteFloat(in, "bogeyBasePhase"),
                    readFiniteFloat(in, "bogeyBaseRate")));
        }
        return new HuntingFrame(new Pose(new Point3(ox, oy, oz), yaw, pitch, roll), parts, ref, strength);
    }

    private static float readFiniteFloat(DataInputStream in, String label) throws IOException {
        float v = in.readFloat();
        if (!Float.isFinite(v)) {
            throw new IOException("Non-finite " + label + ": " + v);
        }
        return v;
    }

    private static double mix(double a, double b, double fraction) {
        return a + (b - a) * fraction;
    }

    private static double mixAngle(double a, double b, double fraction) {
        double delta = Math.IEEEremainder(b - a, 2.0 * Math.PI);
        return Math.IEEEremainder(a + delta * fraction, 2.0 * Math.PI);
    }
}
