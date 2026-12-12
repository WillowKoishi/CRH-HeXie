package dev.hexie.renderer.neoforge;

import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StaticBucketBoundsTest {
    private static final float[] PLANES = {
            1,0,0,10, -1,0,0,10, 0,1,0,10, 0,-1,0,10, 0,0,1,10, 0,0,-1,10
    };

    @Test void shadowRetainsNearPlaneCasters() {
        StaticBucketBounds bounds = new StaticBucketBounds();
        bounds.reset();
        bounds.include(0, 0, -50, 2);
        assertTrue(bounds.outside(PLANES, 0, 0, 0, false));
        assertFalse(bounds.outside(PLANES, 0, 0, 0, true));
        assertTrue(bounds.outside(PLANES, 0, 0, -100, true));
    }

    @Test void movingEyeAndPartialVisibility() {
        StaticBucketBounds bounds = new StaticBucketBounds();
        assertFalse(bounds.outside(PLANES, 1000, 0, 0, false));
        bounds.include(29_000_000, 0, 0, 2);
        assertTrue(bounds.outside(PLANES, 29_000_024, 0, 0, true));
        assertFalse(bounds.outside(PLANES, 29_000_020, 0, 0, true));
        assertFalse(bounds.outside(PLANES, 29_000_000, 0, 0, false));
        bounds.include(29_000_034, 0, 0, 5);
        assertFalse(bounds.outside(PLANES, 29_000_024, 0, 0, false));
        bounds.include(0, 0, 0, 0);
        assertFalse(bounds.outside(PLANES, 0, 0, 0, false));
    }

    @Test void visibleMemberKeepsTheBucketForRotatedFrusta() {
        Random random = new Random(473);
        StaticBucketBounds bounds = new StaticBucketBounds();
        float[] planes = PLANES.clone();
        for (int sample = 0; sample < 2000; sample++) {
            double angle = random.nextDouble() * Math.PI * 2;
            float c = (float) Math.cos(angle), s = (float) Math.sin(angle);
            planes[0] = c; planes[2] = s;
            planes[4] = -c; planes[6] = -s;
            planes[16] = -s; planes[18] = c;
            planes[20] = s; planes[22] = -c;
            double eyeX = random.nextDouble(-29_000_000, 29_000_000);
            double eyeZ = random.nextDouble(-29_000_000, 29_000_000);
            bounds.reset();
            float x = random.nextFloat(-24, 24), y = random.nextFloat(-15, 15);
            float z = random.nextFloat(-24, 24), radius = random.nextFloat(0.1f, 5);
            bounds.include(eyeX + x, y, eyeZ + z, radius);
            bounds.include(eyeX + 32, 4, eyeZ + 18, 1);
            for (boolean shadow : new boolean[]{false, true}) {
                boolean visible = true;
                for (int i = 0; i < 24; i += 4) {
                    if (shadow && i == 16) continue;
                    float d = planes[i] * x + planes[i + 1] * y + planes[i + 2] * z + planes[i + 3];
                    if (d < -radius - (shadow ? 4f : 2.5f)) visible = false;
                }
                if (visible) assertFalse(bounds.outside(planes, eyeX, 0, eyeZ, shadow));
            }
        }
    }
}
