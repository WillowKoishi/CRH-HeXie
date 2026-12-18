package dev.hexie.renderer.neoforge;

import net.minecraft.util.CubicSampler;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Scalar accumulation for the vanilla sky and fog color queries only. */
public final class AtmosphereColors {
    private static final double[] WEIGHTS = {0, 1, 4, 6, 4, 1, 0};

    private AtmosphereColors() {}

    private static double weight(int step, double fraction) {
        return Mth.lerp(fraction, WEIGHTS[step + 1], WEIGHTS[step]);
    }

    public static Vec3 sample(Vec3 point, CubicSampler.Vec3Fetcher colors) {
        int x = Mth.floor(point.x), y = Mth.floor(point.y), z = Mth.floor(point.z);
        double fx = point.x - x, fy = point.y - y, fz = point.z - z;
        double r = 0, g = 0, b = 0, total = 0;
        // Keep all 216 lookups and their original order, including zero weights.
        // The lighting callback may depend on live biome and dimension data.
        for (int i = 0; i < 6; i++) {
            double wx = weight(i, fx);
            for (int j = 0; j < 6; j++) {
                double wxy = wx * weight(j, fy);
                for (int k = 0; k < 6; k++) {
                    double w = wxy * weight(k, fz);
                    Vec3 color = colors.fetch(x + i - 2, y + j - 2, z + k - 2);
                    total += w;
                    r += color.x * w;
                    g += color.y * w;
                    b += color.z * w;
                }
            }
        }
        double inverse = 1.0 / total;
        return new Vec3(r * inverse, g * inverse, b * inverse);
    }
}
