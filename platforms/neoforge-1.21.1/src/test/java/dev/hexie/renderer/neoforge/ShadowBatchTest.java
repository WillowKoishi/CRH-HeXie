package dev.hexie.renderer.neoforge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShadowBatchTest {
    private static float[] vertices(int triangles, float value) {
        float[] data = new float[triangles * 3 * ShadowBatch.STRIDE];
        Arrays.fill(data, value);
        return data;
    }

    @Test void cameraReorderingAndSingleSectionEdit() {
        ShadowBatch batch = new ShadowBatch(1);
        float[] a = vertices(1, 1), b = vertices(2, 2), c = vertices(3, 3);
        batch.select(a, 18, 0, 0, 0);
        batch.select(b, 18, 16, 0, 0);
        batch.select(c, 18, 32, 0, 0);
        assertTrue(batch.finish(null));
        batch.uploaded();
        batch.select(c, 18, 32, 0, 0);
        batch.select(a, 18, 0, 0, 0);
        batch.select(b, 18, 16, 0, 0);
        assertFalse(batch.finish(null));
        assertEquals(0, batch.dirtyTo());

        float[] edit = b.clone();
        edit[4] = 0.125f;
        batch.select(c, 18, 32, 0, 0);
        batch.select(edit, 18, 16, 0, 0);
        batch.select(a, 18, 0, 0, 0);
        var bounds = new ArrayList<double[]>();
        assertTrue(batch.finish(bounds));
        assertEquals(1, bounds.size());
        assertArrayEquals(new double[]{15,-1,-1,33,17,17}, bounds.getFirst());
        assertEquals(a.length, batch.dirtyFrom());
        assertEquals(a.length + b.length, batch.dirtyTo());
        assertEquals(0.125f, batch.data()[a.length + 4]);
    }

    @Test void nearestFirstSelectionMatchesFullRebuild() {
        Random random = new Random(1211);
        for (int stride : new int[]{1, 3}) {
            ShadowBatch batch = new ShadowBatch(stride == 1 ? 0 : 1);
            var sections = new ArrayList<Integer>();
            float[][] input = new float[32][];
            for (int i = 0; i < input.length; i++) {
                sections.add(i);
                input[i] = vertices(i % 5 + 1, i + 1);
            }
            float[] gpu = new float[0];
            for (int frame = 0; frame < 600; frame++) {
                Collections.shuffle(sections, random);
                int edited = random.nextInt(input.length);
                input[edited] = vertices(random.nextInt(7), frame + 100);
                int cap = random.nextInt(90) * stride;
                int total = 0;
                var expected = new HashMap<Integer, Integer>();
                for (int i : sections.subList(0, random.nextInt(sections.size() + 1))) {
                    batch.select(input[i], cap, i * 16, -32, 48);
                    int take = Math.min(cap - total, input[i].length / ShadowBatch.STRIDE);
                    if (take > 0) expected.put(i, take);
                    total += take;
                }
                batch.finish(null);
                assertEquals(total, batch.count());
                if (frame % 7 == 0) continue; // A missed render cannot lose a pending dirty range.
                int needed = total * ShadowBatch.STRIDE;
                if (gpu.length < needed) gpu = Arrays.copyOf(batch.data(), needed);
                else System.arraycopy(batch.data(), batch.dirtyFrom(), gpu, batch.dirtyFrom(),
                        batch.dirtyTo() - batch.dirtyFrom());
                batch.uploaded();
                int first = 0;
                for (var gr : batch.ranges()) {
                    int index = ((int) gr.minX() + (stride == 1 ? 0 : 1)) / 16;
                    assertEquals(expected.remove(index).intValue(), gr.count());
                    assertEquals(first, gr.first());
                    assertEquals(0, gr.count() % stride);
                    for (int j = 0; j < gr.count() * ShadowBatch.STRIDE; j++) {
                        assertEquals(input[index][j], gpu[first * ShadowBatch.STRIDE + j]);
                    }
                    first += gr.count();
                }
                assertEquals(total, first);
                assertTrue(expected.isEmpty());
            }
        }
    }
}
