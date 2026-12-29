package willow.train.hexie.render;

import java.util.Optional;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;

/** Measures visible vertices in GUI space, with the same XYZ rotation and half-block pivot as ItemRenderer. */
public final class InventoryModelFit {
    private static final double SLOT_SPAN = 15.0 / 16.0;
    private static final Vec BLOCK_VIEW = new Vec(30, 225, 0);

    public record Transform(Vec degrees, Vec translation, double scale) {}

    private final Vec degrees;
    private final Mat4 rotation;
    private double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
    private double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;

    public InventoryModelFit(double pitch, double yaw, double roll) {
        degrees = pitch == 0 && yaw == 0 && roll == 0 ? BLOCK_VIEW : new Vec(pitch, yaw, roll);
        rotation = Mat4.rotationX(Math.toRadians(degrees.x()))
                .mul(Mat4.rotationY(Math.toRadians(degrees.y())))
                .mul(Mat4.rotationZ(Math.toRadians(degrees.z())));
    }

    public void include(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return;
        Vec p = rotation.transformPosition(new Vec(x - 0.5, y - 0.5, z - 0.5));
        minX = Math.min(minX, p.x());
        minY = Math.min(minY, p.y());
        minZ = Math.min(minZ, p.z());
        maxX = Math.max(maxX, p.x());
        maxY = Math.max(maxY, p.y());
        maxZ = Math.max(maxZ, p.z());
    }

    /** Each baked vertex starts with three packed position floats. */
    public void includeQuad(int[] vertices) {
        int stride = vertices.length / 4;
        if (stride < 3 || vertices.length % 4 != 0) return;
        for (int i = 0; i < vertices.length; i += stride) {
            include(Float.intBitsToFloat(vertices[i]), Float.intBitsToFloat(vertices[i + 1]),
                    Float.intBitsToFloat(vertices[i + 2]));
        }
    }

    public void include(ProceduralMeshSpec mesh) {
        for (var tri : mesh.triangles()) {
            include(tri.ax(), tri.ay(), tri.az());
            include(tri.bx(), tri.by(), tri.bz());
            include(tri.cx(), tri.cy(), tri.cz());
        }
    }

    public Optional<Transform> finish() {
        return finish(SLOT_SPAN);
    }

    /** Target span is the fraction of the slot occupied by the longer projected side. */
    public Optional<Transform> finish(double slotSpan) {
        if (!(slotSpan > 0 && slotSpan <= 1)) throw new IllegalArgumentException("Invalid slot span");
        double span = Math.max(maxX - minX, maxY - minY);
        if (!(span > 1e-7) || !Double.isFinite(span)) return Optional.empty();
        double scale = slotSpan / span;
        Vec translation = new Vec(minX + maxX, minY + maxY, minZ + maxZ).scale(-0.5 * scale);
        return Optional.of(new Transform(degrees, translation, scale));
    }
}
