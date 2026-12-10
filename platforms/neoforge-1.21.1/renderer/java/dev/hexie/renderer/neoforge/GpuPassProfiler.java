package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.mc.ClientRenderState;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL33C.*;

/**
 * Non-blocking 6-frame ring {@code GL_TIMESTAMP} GPU per-pass profiler.
 * Measures exact GPU execution time for compute culling, SOLID/CUTOUT/TRANSLUCENT MDI,
 * sun shadows, dynamic point shadows, and post-processing without ever stalling the GL pipeline.
 */
final class GpuPassProfiler {
    static final int PASS_CULL = 0;
    static final int PASS_SOLID = 1;
    static final int PASS_CUTOUT = 2;
    static final int PASS_TRANSLUCENT = 3;
    static final int PASS_SHADOW_SUN = 4;
    static final int PASS_SHADOW_POINT = 5;
    static final int PASS_POST_OPAQUE = 6;
    static final int PASS_POST_FINAL = 7;
    static final int PASS_COUNT = 8;

    private static final int RING_DEPTH = 6;

    private static boolean initialized;
    private static boolean supported;
    private static final int[][] startQueries = new int[RING_DEPTH][PASS_COUNT];
    private static final int[][] endQueries = new int[RING_DEPTH][PASS_COUNT];
    private static final boolean[][] used = new boolean[RING_DEPTH][PASS_COUNT];
    private static final boolean[] slotActive = new boolean[RING_DEPTH];
    private static final long[] slotFrameId = new long[RING_DEPTH];
    private static int curSlot = -1;
    private static int activeMask;

    private GpuPassProfiler() {}

    static void beginFrame(long frameId) {
        if (!initialized) {
            initialized = true;
            var caps = GL.getCapabilities();
            supported = caps != null && caps.OpenGL33;
            if (supported) {
                for (int r = 0; r < RING_DEPTH; r++) {
                    glGenQueries(startQueries[r]);
                    glGenQueries(endQueries[r]);
                }
            }
        }
        if (!supported) return;

        // Harvest any completed older frame without blocking (read newest completed slot)
        long bestFrame = Long.MIN_VALUE;
        int bestSlot = -1;
        for (int r = 0; r < RING_DEPTH; r++) {
            if (!slotActive[r] || slotFrameId[r] == frameId) continue;
            boolean allReady = true;
            for (int p = 0; p < PASS_COUNT; p++) {
                if (!used[r][p]) continue;
                if (glGetQueryObjecti(endQueries[r][p], GL_QUERY_RESULT_AVAILABLE) == GL_FALSE) {
                    allReady = false;
                    break;
                }
            }
            if (allReady) {
                if (slotFrameId[r] > bestFrame) {
                    bestFrame = slotFrameId[r];
                    bestSlot = r;
                }
            }
        }
        if (bestSlot >= 0) {
            var t = ClientRenderState.timings;
            long[] passNs = new long[PASS_COUNT];
            long totalNs = 0L;
            for (int p = 0; p < PASS_COUNT; p++) {
                if (used[bestSlot][p]) {
                    long s = glGetQueryObjectui64(startQueries[bestSlot][p], GL_QUERY_RESULT);
                    long e = glGetQueryObjectui64(endQueries[bestSlot][p], GL_QUERY_RESULT);
                    long dt = e >= s ? (e - s) : 0L;
                    passNs[p] = dt;
                    totalNs += dt;
                    used[bestSlot][p] = false;
                }
            }
            slotActive[bestSlot] = false;
            t.recordGpuPassTimings(
                    passNs[PASS_CULL] / 1000L,
                    passNs[PASS_SOLID] / 1000L,
                    passNs[PASS_CUTOUT] / 1000L,
                    passNs[PASS_TRANSLUCENT] / 1000L,
                    passNs[PASS_SHADOW_SUN] / 1000L,
                    passNs[PASS_SHADOW_POINT] / 1000L,
                    (passNs[PASS_POST_OPAQUE] + passNs[PASS_POST_FINAL]) / 1000L,
                    totalNs);
        }

        // Release any other older completed slots so ring stays free
        for (int r = 0; r < RING_DEPTH; r++) {
            if (!slotActive[r] || slotFrameId[r] >= bestFrame) continue;
            boolean allReady = true;
            for (int p = 0; p < PASS_COUNT; p++) {
                if (used[r][p] && glGetQueryObjecti(endQueries[r][p], GL_QUERY_RESULT_AVAILABLE) == GL_FALSE) {
                    allReady = false;
                    break;
                }
            }
            if (allReady) {
                for (int p = 0; p < PASS_COUNT; p++) used[r][p] = false;
                slotActive[r] = false;
            }
        }

        int next = (curSlot + 1) % RING_DEPTH;
        if (slotActive[next]) {
            curSlot = -1; // All 6 slots still in-flight: skip profiling this frame rather than stalling!
            activeMask = 0;
            return;
        }
        curSlot = next;
        slotFrameId[curSlot] = frameId;
        slotActive[curSlot] = true;
        activeMask = 0;
        for (int p = 0; p < PASS_COUNT; p++) used[curSlot][p] = false;
    }

    static void begin(int pass) {
        if (!supported || curSlot < 0 || pass < 0 || pass >= PASS_COUNT) return;
        int bit = 1 << pass;
        if ((activeMask & bit) != 0 || used[curSlot][pass]) return;
        activeMask |= bit;
        glQueryCounter(startQueries[curSlot][pass], GL_TIMESTAMP);
    }

    static void end(int pass) {
        if (!supported || curSlot < 0 || pass < 0 || pass >= PASS_COUNT) return;
        int bit = 1 << pass;
        if ((activeMask & bit) == 0) return;
        activeMask &= ~bit;
        glQueryCounter(endQueries[curSlot][pass], GL_TIMESTAMP);
        used[curSlot][pass] = true;
    }

    static void dispose() {
        if (initialized && supported) {
            for (int r = 0; r < RING_DEPTH; r++) {
                glDeleteQueries(startQueries[r]);
                glDeleteQueries(endQueries[r]);
                for (int p = 0; p < PASS_COUNT; p++) {
                    startQueries[r][p] = 0;
                    endQueries[r][p] = 0;
                    used[r][p] = false;
                }
                slotActive[r] = false;
            }
        }
        initialized = false;
        supported = false;
        curSlot = -1;
        activeMask = 0;
    }
}
