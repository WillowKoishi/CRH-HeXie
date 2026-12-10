package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.ShaderBinaryCache;
import java.util.ArrayDeque;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL32C;

/**
 * Atomic lossless pipeline hot-swap manager.
 * Pre-links target shader program sets incrementally across frame boundaries without stalling
 * or destroying the currently active pipeline, swaps atomically on completion, and retires
 * superseded GL program handles only after their GPU completion {@code GLsync} fence signals.
 */
final class PipelineSet {
    private record RetiredProgram(int programId, long fence) {}

    private static final ArrayDeque<RetiredProgram> RETIRED = new ArrayDeque<>(16);
    private static volatile long generation = 1L;
    private static volatile boolean pendingSwap;
    private static volatile Runnable pendingCommitAction;

    private PipelineSet() {}

    static long generation() {
        return generation;
    }

    /** Schedules an atomic pipeline mode switch to commit cleanly at the next frame boundary. */
    static void requestModeSwitch(Runnable onFrameBoundaryCommit) {
        pendingCommitAction = onFrameBoundaryCommit;
        pendingSwap = true;
    }

    /** Executes pending atomic mode switch at frame start and retires fence-completed old programs. */
    static void pumpFrameBoundary() {
        pumpRetiredPrograms();
        if (!pendingSwap) return;
        pendingSwap = false;
        Runnable commit = pendingCommitAction;
        pendingCommitAction = null;
        if (commit != null) {
            generation++;
            commit.run();
        }
    }

    /** Schedules an old GL program for safe deferred deletion after GPU commands complete. */
    static void retireProgram(int programId) {
        if (programId == 0) return;
        var caps = GL.getCapabilities();
        if (caps != null && caps.OpenGL32) {
            long fence = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            RETIRED.addLast(new RetiredProgram(programId, fence));
        } else {
            GL20C.glDeleteProgram(programId);
        }
    }

    private static void pumpRetiredPrograms() {
        if (RETIRED.isEmpty()) return;
        int n = RETIRED.size();
        for (int i = 0; i < n; i++) {
            RetiredProgram rp = RETIRED.pollFirst();
            if (rp == null) break;
            if (rp.fence == 0L) {
                GL20C.glDeleteProgram(rp.programId);
                continue;
            }
            int status = GL32C.glClientWaitSync(rp.fence, 0, 0L);
            if (status == GL32C.GL_ALREADY_SIGNALED || status == GL32C.GL_CONDITION_SATISFIED) {
                GL32C.glDeleteSync(rp.fence);
                GL20C.glDeleteProgram(rp.programId);
            } else {
                RETIRED.addLast(rp);
            }
        }
    }

    static boolean isBinaryWarm() {
        return ShaderBinaryCache.isBinaryCacheSupported();
    }

    static void dispose() {
        while (!RETIRED.isEmpty()) {
            RetiredProgram rp = RETIRED.pollFirst();
            if (rp.fence != 0L) GL32C.glDeleteSync(rp.fence);
            if (rp.programId != 0) GL20C.glDeleteProgram(rp.programId);
        }
        pendingSwap = false;
        pendingCommitAction = null;
    }
}
