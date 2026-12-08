package willow.train.hexie.base.spatial.model;

public record Vec(double x, double y, double z) {
    public static final Vec ZERO = new Vec(0.0, 0.0, 0.0);

    public Vec add(Vec other) {
        return new Vec(x + other.x, y + other.y, z + other.z);
    }

    public Vec subtract(Vec other) {
        return new Vec(x - other.x, y - other.y, z - other.z);
    }

    public Vec sub(Vec other) {
        return subtract(other);
    }

    public double dot(Vec other) {
        return x * other.x + y * other.y + z * other.z;
    }

    public Vec scale(double factor) {
        return new Vec(x * factor, y * factor, z * factor);
    }

    public double lengthSquared() {
        return x * x + y * y + z * z;
    }

    public double length() {
        return Math.hypot(Math.hypot(x, y), z);
    }

    public Vec cross(Vec other) {
        return new Vec(y * other.z - z * other.y,
                       z * other.x - x * other.z,
                       x * other.y - y * other.x);
    }
}
