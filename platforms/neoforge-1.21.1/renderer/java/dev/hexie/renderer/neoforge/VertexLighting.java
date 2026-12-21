package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Vec;
import java.util.Arrays;
import net.minecraft.client.renderer.LightTexture;

/** Render-thread cache for the eight light cells around each fallback mesh vertex. */
final class VertexLighting {
    @FunctionalInterface
    interface Reader {
        /** RG8 light volume format. Red is block light and green is sky light. */
        int read(int x, int y, int z);
    }

    // A small mesh revisits nearby cells for its vertices and faces. Keep the full
    // coordinates so the cache also works beyond the range of a packed BlockPos.
    private static final int SIZE = 8 * 8 * 8;
    private final int[] xs = new int[SIZE], ys = new int[SIZE], zs = new int[SIZE];
    private final int[] values = new int[SIZE];
    private final Reader source;

    VertexLighting(Reader source) {
        this.source = source;
    }

    void beginPass() {
        Arrays.fill(values, -1);
    }

    private int read(int x, int y, int z) {
        int index = (x & 7) | (y & 7) << 3 | (z & 7) << 6;
        int value = values[index];
        if (value >= 0 && xs[index] == x && ys[index] == y && zs[index] == z) return value;
        int packed = source.read(x, y, z);
        int block = (packed & 255) / 17;
        int sky = (packed >>> 8) / 17;
        xs[index] = x;
        ys[index] = y;
        zs[index] = z;
        return values[index] = block | sky << 8;
    }

    int sample(Vec p, Vec n) {
        double ox = n != null ? n.x() * 0.45 : 0.0;
        double oy = n != null ? n.y() * 0.45 : 0.0;
        double oz = n != null ? n.z() * 0.45 : 0.0;
        double x = p.x() + ox - 0.5, y = p.y() + oy - 0.5, z = p.z() + oz - 0.5;
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        double fx = x - bx, fy = y - by, fz = z - bz;
        double block = 0.0, sky = 0.0;
        for (int dx = 0; dx < 2; dx++) {
            double wx = dx == 0 ? (1.0 - fx) : fx;
            int gx = bx + dx;
            for (int dy = 0; dy < 2; dy++) {
                double wxy = wx * (dy == 0 ? (1.0 - fy) : fy);
                int gy = by + dy;
                for (int dz = 0; dz < 2; dz++) {
                    double w = wxy * (dz == 0 ? (1.0 - fz) : fz);
                    int gz = bz + dz;
                    int light = read(gx, gy, gz);
                    block += (light & 255) * w;
                    sky += (light >>> 8) * w;
                }
            }
        }
        return LightTexture.pack((int) Math.round(block), (int) Math.round(sky));
    }
}
