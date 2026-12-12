package dev.hexie.renderer.neoforge;

/** World-space bounds cached with an immutable pose buffer. Never store view visibility here. */
final class StaticBucketBounds {
    private double minX, minY, minZ, maxX, maxY, maxZ;

    StaticBucketBounds() {
        reset();
    }

    void reset() {
        minX = minY = minZ = Double.POSITIVE_INFINITY;
        maxX = maxY = maxZ = Double.NEGATIVE_INFINITY;
    }

    void include(double x, double y, double z, double radius) {
        if (!(radius > 0) || !Double.isFinite(x + y + z + radius)) {
            // Missing model bounds must not suppress the rest of the bucket.
            minX = Double.NaN;
            return;
        }
        // Group centers and mesh bounds use floats even near the world border.
        double magnitude = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
        radius += 2.0 * Math.ulp((float) magnitude);
        minX = Math.min(minX, x - radius);
        minY = Math.min(minY, y - radius);
        minZ = Math.min(minZ, z - radius);
        maxX = Math.max(maxX, x + radius);
        maxY = Math.max(maxY, y + radius);
        maxZ = Math.max(maxZ, z + radius);
    }

    boolean outside(float[] planes, double eyeX, double eyeY, double eyeZ, boolean shadow) {
        if (!(minX <= maxX)) return false;
        // Match the GPU's padded frustum, with extra slack for rounded float poses.
        double pad = shadow ? 5.0 : 3.5;
        for (int i = 0; i < 24; i += 4) {
            if (shadow && i == 16) continue; // Shadow casters in front of the near plane still matter.
            double nx = planes[i], ny = planes[i + 1], nz = planes[i + 2];
            double x = (nx < 0 ? minX : maxX) - eyeX;
            double y = (ny < 0 ? minY : maxY) - eyeY;
            double z = (nz < 0 ? minZ : maxZ) - eyeZ;
            if (nx * x + ny * y + nz * z + planes[i + 3] < -pad) return true;
        }
        return false;
    }
}
