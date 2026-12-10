package dev.hexie.renderer.neoforge;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.opengl.GL45C.*;

/**
 * Persistent GPU SSBO ({@code binding = 7}, 32 bytes / slot) storing analytic bellows deformation
 * parameters {@code (baseZ, frontZ, maxThickness, deltaAtOrigin, slopeX, slopeY, lowerY, upperY)}
 * evaluated directly inside {@code StandardGeometry.VERTEX_SHADER}.
 * Eliminates CPU triangle loops, {@code DeformedMeshSubmission} churn, and {@code StaticBatch} re-uploads
 * for all coupled and free inter-car gangway bellows at 350 km/h!
 */
public final class GpuBellowsBuffer {
    public static final int SSBO_BINDING = 7;
    private static final int FLOATS_PER_SLOT = 8;
    private static final int BYTES_PER_SLOT = FLOATS_PER_SLOT * Float.BYTES; // 32B

    private static final Object LOCK = new Object();
    private static final Long2IntOpenHashMap GROUP_TO_SLOT = new Long2IntOpenHashMap(128);
    static { GROUP_TO_SLOT.defaultReturnValue(-1); }

    private static float[] hostData = new float[64 * FLOATS_PER_SLOT];
    private static int usedSlots;
    private static int dirtyMinSlot = Integer.MAX_VALUE;
    private static int dirtyMaxSlot = -1;

    private static int ssbo;
    private static int gpuCapacitySlots;
    private static ByteBuffer staging;

    private GpuBellowsBuffer() {}

    /**
     * Registers or updates a group's 8 analytic bellows deformation parameters and returns its
     * 1-based shader slot index (encoded into {@code InstanceStyle.shaderParam3}).
     */
    public static int upsert(long groupId,
                             float baseZ, float frontZ, float maxThickness, float deltaAtOrigin,
                             float slopeX, float slopeY, float lowerY, float upperY) {
        synchronized (LOCK) {
            int slot = GROUP_TO_SLOT.get(groupId);
            if (slot < 0) {
                slot = usedSlots++;
                GROUP_TO_SLOT.put(groupId, slot);
                if (usedSlots * FLOATS_PER_SLOT > hostData.length) {
                    hostData = Arrays.copyOf(hostData, Math.max(usedSlots * 2, 64) * FLOATS_PER_SLOT);
                }
            }
            int o = slot * FLOATS_PER_SLOT;
            if (hostData[o] != baseZ || hostData[o + 1] != frontZ || hostData[o + 2] != maxThickness
                    || hostData[o + 3] != deltaAtOrigin || hostData[o + 4] != slopeX || hostData[o + 5] != slopeY
                    || hostData[o + 6] != lowerY || hostData[o + 7] != upperY) {
                hostData[o]     = baseZ;
                hostData[o + 1] = frontZ;
                hostData[o + 2] = maxThickness;
                hostData[o + 3] = deltaAtOrigin;
                hostData[o + 4] = slopeX;
                hostData[o + 5] = slopeY;
                hostData[o + 6] = lowerY;
                hostData[o + 7] = upperY;
                if (slot < dirtyMinSlot) dirtyMinSlot = slot;
                if (slot > dirtyMaxSlot) dirtyMaxSlot = slot;
            }
            return slot + 1; // 1-based index (0 means no bellows deformation)
        }
    }

    /** Returns the 1-based shader slot index for {@code groupId}, or {@code 0} if not registered. */
    public static int slotFor(long groupId) {
        synchronized (LOCK) {
            int slot = GROUP_TO_SLOT.get(groupId);
            return slot >= 0 ? (slot + 1) : 0;
        }
    }

    /** Uploads only the dirty slice of bellows parameters and binds SSBO {@code binding = 7}. */
    static void bindForDraw() {
        var caps = GL.getCapabilities();
        if (caps == null || !caps.OpenGL45) return;
        synchronized (LOCK) {
            if (usedSlots == 0) {
                if (ssbo != 0) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, SSBO_BINDING, ssbo);
                return;
            }
            if (ssbo == 0 || usedSlots > gpuCapacitySlots) {
                int nextCap = Math.max(64, Integer.highestOneBit(usedSlots) << 1);
                if (ssbo != 0) glDeleteBuffers(ssbo);
                ssbo = glCreateBuffers();
                glNamedBufferData(ssbo, (long) nextCap * BYTES_PER_SLOT, GL_DYNAMIC_DRAW);
                gpuCapacitySlots = nextCap;
                dirtyMinSlot = 0;
                dirtyMaxSlot = usedSlots - 1;
            }
            if (dirtyMaxSlot >= dirtyMinSlot && dirtyMinSlot >= 0) {
                int count = dirtyMaxSlot - dirtyMinSlot + 1;
                int bytes = count * BYTES_PER_SLOT;
                if (staging == null || staging.capacity() < bytes) {
                    if (staging != null) MemoryUtil.memFree(staging);
                    staging = MemoryUtil.memAlloc(Math.max(bytes, 4096)).order(ByteOrder.nativeOrder());
                }
                staging.clear();
                staging.asFloatBuffer().put(hostData, dirtyMinSlot * FLOATS_PER_SLOT, count * FLOATS_PER_SLOT);
                staging.position(0).limit(bytes);
                glNamedBufferSubData(ssbo, (long) dirtyMinSlot * BYTES_PER_SLOT, staging);
                dirtyMinSlot = Integer.MAX_VALUE;
                dirtyMaxSlot = -1;
            }
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, SSBO_BINDING, ssbo);
        }
    }

    static void unbindAfterDraw() {
        if (ssbo != 0) {
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, SSBO_BINDING, 0);
        }
    }

    static void clearHost() {
        synchronized (LOCK) {
            GROUP_TO_SLOT.clear();
            usedSlots = 0;
            dirtyMinSlot = Integer.MAX_VALUE;
            dirtyMaxSlot = -1;
        }
    }

    static void dispose() {
        synchronized (LOCK) {
            if (ssbo != 0) {
                glDeleteBuffers(ssbo);
                ssbo = 0;
            }
            gpuCapacitySlots = 0;
            GROUP_TO_SLOT.clear();
            usedSlots = 0;
            dirtyMinSlot = Integer.MAX_VALUE;
            dirtyMaxSlot = -1;
            if (staging != null) {
                MemoryUtil.memFree(staging);
                staging = null;
            }
        }
    }
}
