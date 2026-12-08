package willow.train.hexie.base.spatial.model;

public record AABB(Vec min, Vec max) {
    public AABB {
        if (!(min.x() <= max.x() && min.y() <= max.y() && min.z() <= max.z())) {
            throw new IllegalArgumentException("Unordered bounds");
        }
    }

    public AABB(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        this(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
    }

    public double minX() { return min.x(); }
    public double minY() { return min.y(); }
    public double minZ() { return min.z(); }
    public double maxX() { return max.x(); }
    public double maxY() { return max.y(); }
    public double maxZ() { return max.z(); }

    public boolean intersects(AABB other) {
        return min.x() < other.max.x() && max.x() > other.min.x()
                && min.y() < other.max.y() && max.y() > other.min.y()
                && min.z() < other.max.z() && max.z() > other.min.z();
    }
}
