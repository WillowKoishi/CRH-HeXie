package willow.train.hexie.base.collision;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/** Immutable rigid orthonormal frame. Standing and walking do not depend on a railway backend. */
public record SupportFrame(Vec origin, Vec x, Vec y, Vec z) {
    public SupportFrame {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(x, "x");
        Objects.requireNonNull(y, "y");
        Objects.requireNonNull(z, "z");
    }

    public static final SupportFrame IDENTITY = new SupportFrame(
            new Vec(0, 0, 0), new Vec(1, 0, 0), new Vec(0, 1, 0), new Vec(0, 0, 1));

    public Vec world(Vec local) {
        return origin.add(x.scale(local.x())).add(y.scale(local.y())).add(z.scale(local.z()));
    }

    public Vec local(Vec world) {
        Vec d = world.subtract(origin);
        return new Vec(dot(d, x), dot(d, y), dot(d, z));
    }

    public Vec rotateVectorToWorld(Vec localDir) {
        return x.scale(localDir.x()).add(y.scale(localDir.y())).add(z.scale(localDir.z()));
    }

    public Vec carryFrom(SupportFrame previous, Vec world) {
        return world(previous.local(world));
    }

    /** Turn horizontal momentum with the carriage; gravity stays on the world Y axis. */
    public Vec rotateHorizontalFrom(SupportFrame previous, Vec velocity) {
        if (velocity.x() == 0 && velocity.z() == 0) return velocity;
        double cosine = previous.z.x() * z.x() + previous.z.z() * z.z();
        double sine = previous.z.z() * z.x() - previous.z.x() * z.z();
        if (sine == 0 && cosine >= 0) return velocity;
        double lengthSquared = cosine * cosine + sine * sine;
        // Heading is undefined when the carriage's forward axis is vertical.
        if (lengthSquared < 1e-12) return velocity;
        double inverseLength = 1.0 / Math.sqrt(lengthSquared);
        cosine *= inverseLength;
        sine *= inverseLength;
        return new Vec(
                velocity.x() * cosine + velocity.z() * sine,
                velocity.y(),
                velocity.z() * cosine - velocity.x() * sine);
    }

    /** Horizontal heading angle of local +Z axis in radians (atan2(-z.x, z.z) matching Minecraft YRot convention). */
    public double yawRadians() {
        return Math.atan2(-z.x(), z.z());
    }

    /** Signed shortest horizontal turn delta from {@code previous} frame to this frame, in degrees. */
    public double deltaYawDegreesFrom(SupportFrame previous) {
        if (previous == null) return 0.0;
        double cos = previous.z.x() * z.x() + previous.z.z() * z.z();
        double sin = previous.z.z() * z.x() - previous.z.x() * z.z();
        if (cos * cos + sin * sin < 1.0e-12) return 0.0;
        // Positive clockwise rotation around +Y (Minecraft yRot increases clockwise looking down -Y)
        return Math.toDegrees(Math.atan2(-sin, cos));
    }

    private static double dot(Vec a, Vec b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }
}
