package dev.hexie.renderer.neoforge;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorldLightVolumeCopyTest {
    @Test
    void matchesVoxelReferenceAcrossAxesAndTeleports() {
        int w = 64, h = 48, d = 80, n = 2 * w * h * d;
        byte[] src = new byte[n];
        new Random(152).nextBytes(src);
        ByteBuffer a = ByteBuffer.allocateDirect(n).put(0, src);
        ByteBuffer b = ByteBuffer.allocateDirect(n);
        byte[] expected = new byte[n], actual = new byte[n];
        for (int dx : new int[] {-64, -16, 0, 16, 48})
            for (int dy : new int[] {-32, -16, 0, 16, 48})
                for (int dz : new int[] {-96, -16, 0, 16, 80}) {
                    Arrays.fill(expected, (byte) 93);
                    b.put(0, expected);
                    for (int z = 0; z < d; z++) for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                        int sx = x + dx, sy = y + dy, sz = z + dz;
                        if (sx < 0 || sx >= w || sy < 0 || sy >= h || sz < 0 || sz >= d) continue;
                        int to = 2 * ((z * h + y) * w + x), from = 2 * ((sz * h + sy) * w + sx);
                        expected[to] = src[from];
                        expected[to + 1] = src[from + 1];
                    }
                    LightVolumeOverlap.copyOverlap(a, b, w, h, d, dx, dy, dz);
                    b.get(0, actual);
                    assertArrayEquals(expected, actual, dx + "/" + dy + "/" + dz);
                    assertEquals(0, a.position());
                    assertEquals(0, b.position());
                }
    }
}
