package dev.hexie.renderer.neoforge;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.opengl.GL45C.*;

/**
 * Unified GPU vertex buffer arena with coalescing free-list suballocation, GPU-to-GPU resize,
 * triple-buffered streaming ring buffers for per-frame instance & indirect command uploads,
 * and a shared sequential quad index buffer.
 */
final class PooledMeshArena {
    private final int strideBytes;
    private final int initialVerts;
    private final boolean dsa;
    private int vbo;
    private int capacityVerts;
    private int generation;

    private int[] freeStart = new int[32];
    private int[] freeLen = new int[32];
    private int freeCount;

    private ByteBuffer staging;

    PooledMeshArena(int strideBytes, int initialVerts, boolean dsa) {
        if (strideBytes <= 0 || initialVerts <= 0) throw new IllegalArgumentException("arena layout");
        this.strideBytes = strideBytes;
        this.initialVerts = initialVerts;
        this.dsa = dsa;
    }

    int vbo() { return vbo; }
    int strideBytes() { return strideBytes; }
    int generation() { return generation; }
    int capacityVerts() { return capacityVerts; }

    int allocate(int vertexCount) {
        if (vertexCount <= 0) return -1;
        ensureInitialized(vertexCount);
        for (int i = 0; i < freeCount; i++) {
            int len = freeLen[i];
            if (len >= vertexCount) {
                int start = freeStart[i];
                if (len == vertexCount) {
                    removeFreeBlock(i);
                } else {
                    freeStart[i] = start + vertexCount;
                    freeLen[i] = len - vertexCount;
                }
                return start;
            }
        }
        int oldCap = capacityVerts;
        int newCap = Math.max(oldCap + vertexCount, Math.max(initialVerts, oldCap * 2));
        grow(newCap);
        // Append the newly grown tail as a free block, then allocate from the tail (coalescing if possible).
        free(oldCap, newCap - oldCap);
        return allocate(vertexCount);
    }

    void free(int firstVertex, int vertexCount) {
        if (firstVertex < 0 || vertexCount <= 0) return;
        // Binary search insertion position in sorted freeStart[0..freeCount)
        int lo = 0, hi = freeCount;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (freeStart[mid] < firstVertex) lo = mid + 1;
            else hi = mid;
        }
        int idx = lo;
        boolean mergePrev = idx > 0 && freeStart[idx - 1] + freeLen[idx - 1] == firstVertex;
        boolean mergeNext = idx < freeCount && firstVertex + vertexCount == freeStart[idx];
        if (mergePrev && mergeNext) {
            freeLen[idx - 1] += vertexCount + freeLen[idx];
            removeFreeBlock(idx);
        } else if (mergePrev) {
            freeLen[idx - 1] += vertexCount;
        } else if (mergeNext) {
            freeStart[idx] = firstVertex;
            freeLen[idx] += vertexCount;
        } else {
            if (freeCount == freeStart.length) {
                int nextLen = freeStart.length * 2;
                freeStart = Arrays.copyOf(freeStart, nextLen);
                freeLen = Arrays.copyOf(freeLen, nextLen);
            }
            if (idx < freeCount) {
                System.arraycopy(freeStart, idx, freeStart, idx + 1, freeCount - idx);
                System.arraycopy(freeLen, idx, freeLen, idx + 1, freeCount - idx);
            }
            freeStart[idx] = firstVertex;
            freeLen[idx] = vertexCount;
            freeCount++;
        }
    }

    void uploadFloats(int firstVertex, float[] src, int floatCount) {
        if (firstVertex < 0 || floatCount <= 0) return;
        int bytes = floatCount * Float.BYTES;
        ByteBuffer buf = ensureStaging(bytes);
        buf.clear();
        buf.asFloatBuffer().put(src, 0, floatCount);
        buf.limit(bytes);
        uploadBytes(firstVertex, buf, bytes);
    }

    void uploadInts(int firstVertex, int[] src, int intCount) {
        if (firstVertex < 0 || intCount <= 0) return;
        int bytes = intCount * Integer.BYTES;
        ByteBuffer buf = ensureStaging(bytes);
        buf.clear();
        buf.asIntBuffer().put(src, 0, intCount);
        buf.limit(bytes);
        uploadBytes(firstVertex, buf, bytes);
    }

    void uploadBytes(int firstVertex, ByteBuffer src, int byteLen) {
        if (vbo == 0 || firstVertex < 0 || byteLen <= 0) return;
        long offset = (long) firstVertex * strideBytes;
        int prevLimit = src.limit();
        int prevPos = src.position();
        src.limit(prevPos + byteLen);
        try {
            if (dsa) {
                glNamedBufferSubData(vbo, offset, src);
            } else {
                int prev = glGetInteger(GL_ARRAY_BUFFER_BINDING);
                glBindBuffer(GL_ARRAY_BUFFER, vbo);
                glBufferSubData(GL_ARRAY_BUFFER, offset, src);
                glBindBuffer(GL_ARRAY_BUFFER, prev);
            }
        } finally {
            src.limit(prevLimit);
            src.position(prevPos);
        }
    }

    void dispose() {
        if (vbo != 0) {
            glDeleteBuffers(vbo);
            vbo = 0;
        }
        capacityVerts = 0;
        freeCount = 0;
        generation++;
        if (staging != null) {
            MemoryUtil.memFree(staging);
            staging = null;
        }
    }

    private void ensureInitialized(int minVerts) {
        if (vbo != 0) return;
        int cap = Math.max(initialVerts, minVerts);
        long bytes = (long) cap * strideBytes;
        if (dsa) {
            vbo = glCreateBuffers();
            glNamedBufferData(vbo, bytes, GL_STATIC_DRAW);
        } else {
            int prev = glGetInteger(GL_ARRAY_BUFFER_BINDING);
            vbo = glGenBuffers();
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glBufferData(GL_ARRAY_BUFFER, bytes, GL_STATIC_DRAW);
            glBindBuffer(GL_ARRAY_BUFFER, prev);
        }
        capacityVerts = cap;
        freeStart[0] = 0;
        freeLen[0] = cap;
        freeCount = 1;
        generation++;
    }

    private void grow(int newCap) {
        long oldBytes = (long) capacityVerts * strideBytes;
        long newBytes = (long) newCap * strideBytes;
        int next;
        if (dsa) {
            next = glCreateBuffers();
            glNamedBufferData(next, newBytes, GL_STATIC_DRAW);
            if (vbo != 0 && oldBytes > 0) {
                glCopyNamedBufferSubData(vbo, next, 0L, 0L, oldBytes);
                glDeleteBuffers(vbo);
            }
        } else {
            int prevRead = glGetInteger(GL_COPY_READ_BUFFER_BINDING);
            int prevWrite = glGetInteger(GL_COPY_WRITE_BUFFER_BINDING);
            next = glGenBuffers();
            glBindBuffer(GL_COPY_WRITE_BUFFER, next);
            glBufferData(GL_COPY_WRITE_BUFFER, newBytes, GL_STATIC_DRAW);
            if (vbo != 0 && oldBytes > 0) {
                glBindBuffer(GL_COPY_READ_BUFFER, vbo);
                glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, 0L, 0L, oldBytes);
                glBindBuffer(GL_COPY_READ_BUFFER, prevRead);
                glDeleteBuffers(vbo);
            }
            glBindBuffer(GL_COPY_WRITE_BUFFER, prevWrite);
        }
        vbo = next;
        capacityVerts = newCap;
        generation++;
    }

    private void removeFreeBlock(int idx) {
        int tail = freeCount - idx - 1;
        if (tail > 0) {
            System.arraycopy(freeStart, idx + 1, freeStart, idx, tail);
            System.arraycopy(freeLen, idx + 1, freeLen, idx, tail);
        }
        freeCount--;
    }

    private ByteBuffer ensureStaging(int bytes) {
        if (staging == null || staging.capacity() < bytes) {
            int nextCap = Math.max(bytes, staging == null ? 65536 : staging.capacity() * 2);
            staging = staging == null ? MemoryUtil.memAlloc(nextCap) : MemoryUtil.memRealloc(staging, nextCap);
        }
        return staging;
    }

    /** Triple-buffered per-frame streaming GPU buffer (zero stalls across passes & frames). */
    static final class StreamingRingBuffer {
        private final boolean dsa;
        private final int[] buffers = new int[3];
        private final int[] capacities = new int[3];
        private int ring;
        private int cursorBytes;
        private long lastFrame = Long.MIN_VALUE;
        private ByteBuffer staging;

        StreamingRingBuffer(boolean dsa) {
            this.dsa = dsa;
        }

        ByteBuffer scratch(int bytes) {
            if (staging == null || staging.capacity() < bytes) {
                int nextCap = Math.max(bytes, staging == null ? 16384 : staging.capacity() * 2);
                staging = staging == null ? MemoryUtil.memAlloc(nextCap) : MemoryUtil.memRealloc(staging, nextCap);
            }
            staging.clear();
            return staging;
        }

        /** Uploads {@code byteLen} bytes from {@code data} (position 0..byteLen) and returns the GPU byte offset. */
        int upload(long frameId, ByteBuffer data, int byteLen, int alignBytes) {
            if (byteLen <= 0) return 0;
            if (lastFrame != frameId) {
                lastFrame = frameId;
                ring = (ring + 1) % buffers.length;
                cursorBytes = 0;
            }
            int aligned = alignBytes > 1 ? ((cursorBytes + alignBytes - 1) / alignBytes) * alignBytes : cursorBytes;
            if (aligned + byteLen > capacities[ring]) {
                int old = buffers[ring];
                int nextCap = Math.max(byteLen, Math.max(65536, capacities[ring] * 2));
                if (dsa) {
                    buffers[ring] = glCreateBuffers();
                    glNamedBufferData(buffers[ring], nextCap, GL_STREAM_DRAW);
                } else {
                    int prev = glGetInteger(GL_ARRAY_BUFFER_BINDING);
                    buffers[ring] = glGenBuffers();
                    glBindBuffer(GL_ARRAY_BUFFER, buffers[ring]);
                    glBufferData(GL_ARRAY_BUFFER, nextCap, GL_STREAM_DRAW);
                    glBindBuffer(GL_ARRAY_BUFFER, prev);
                }
                if (old != 0) glDeleteBuffers(old);
                capacities[ring] = nextCap;
                aligned = 0;
            }
            int prevPos = data.position();
            int prevLim = data.limit();
            data.position(0).limit(byteLen);
            try {
                if (dsa) {
                    glNamedBufferSubData(buffers[ring], aligned, data);
                } else {
                    int prev = glGetInteger(GL_ARRAY_BUFFER_BINDING);
                    glBindBuffer(GL_ARRAY_BUFFER, buffers[ring]);
                    glBufferSubData(GL_ARRAY_BUFFER, aligned, data);
                    glBindBuffer(GL_ARRAY_BUFFER, prev);
                }
            } finally {
                data.limit(prevLim).position(prevPos);
            }
            cursorBytes = aligned + byteLen;
            return aligned;
        }

        int currentBuffer() { return buffers[ring]; }

        void dispose() {
            for (int i = 0; i < buffers.length; i++) {
                if (buffers[i] != 0) {
                    glDeleteBuffers(buffers[i]);
                    buffers[i] = 0;
                }
                capacities[i] = 0;
            }
            ring = 0;
            cursorBytes = 0;
            lastFrame = Long.MIN_VALUE;
            if (staging != null) {
                MemoryUtil.memFree(staging);
                staging = null;
            }
        }
    }

    /** Shared sequential uint32 quad index buffer (0,1,2, 2,3,0, 4,5,6, 6,7,4, ...). */
    static final class SharedQuadIbo {
        private final boolean dsa;
        private int ibo;
        private int capacityQuads;
        private int generation;

        SharedQuadIbo(boolean dsa) {
            this.dsa = dsa;
        }

        int ibo() { return ibo; }
        int generation() { return generation; }

        void ensureQuads(int quads) {
            if (quads <= capacityQuads && ibo != 0) return;
            int nextQuads = Math.max(quads, Math.max(16384, capacityQuads * 2));
            int indexCount = Math.multiplyExact(nextQuads, 6);
            ByteBuffer data = MemoryUtil.memAlloc(Math.multiplyExact(indexCount, Integer.BYTES));
            try {
                var ints = data.asIntBuffer();
                for (int q = 0; q < nextQuads; q++) {
                    int v = q * 4;
                    ints.put(v).put(v + 1).put(v + 2).put(v + 2).put(v + 3).put(v);
                }
                if (ibo == 0) {
                    ibo = dsa ? glCreateBuffers() : glGenBuffers();
                }
                if (dsa) {
                    glNamedBufferData(ibo, data, GL_STATIC_DRAW);
                } else {
                    // This path also runs during resource loading with no VAO bound.
                    int prev = glGetInteger(GL_COPY_WRITE_BUFFER_BINDING);
                    glBindBuffer(GL_COPY_WRITE_BUFFER, ibo);
                    try {
                        glBufferData(GL_COPY_WRITE_BUFFER, data, GL_STATIC_DRAW);
                    } finally {
                        glBindBuffer(GL_COPY_WRITE_BUFFER, prev);
                    }
                }
                capacityQuads = nextQuads;
                generation++;
            } finally {
                MemoryUtil.memFree(data);
            }
        }

        void dispose() {
            if (ibo != 0) {
                glDeleteBuffers(ibo);
                ibo = 0;
            }
            capacityQuads = 0;
            generation++;
        }
    }
}
