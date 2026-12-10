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
    long allocatedBytes() { return (long) capacityVerts * strideBytes; }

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
            dev.hexie.renderer.mc.ClientRenderState.timings.gpuUploadBytes.addAndGet(byteLen);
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

    /** 6-deep fence-synchronized per-frame streaming GPU buffer ring (zero stalls across 3-4 frames-in-flight drivers & passes). */
    static final class StreamingRingBuffer {
        private final boolean dsa;
        private final int[] buffers = new int[6];
        private final int[] capacities = new int[6];
        private final long[] fences = new long[6];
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
                int chosen = -1;
                for (int step = 1; step <= buffers.length; step++) {
                    int candidate = (ring + step) % buffers.length;
                    long f = fences[candidate];
                    if (f == 0L) {
                        chosen = candidate;
                        break;
                    }
                    int status = glClientWaitSync(f, 0, 0L);
                    if (status == GL_ALREADY_SIGNALED || status == GL_CONDITION_SATISFIED) {
                        glDeleteSync(f);
                        fences[candidate] = 0L;
                        chosen = candidate;
                        break;
                    }
                }
                if (chosen < 0) {
                    chosen = (ring + 1) % buffers.length;
                    long f = fences[chosen];
                    if (f != 0L) {
                        glClientWaitSync(f, GL_SYNC_FLUSH_COMMANDS_BIT, 1_000_000_000L);
                        glDeleteSync(f);
                        fences[chosen] = 0L;
                    }
                }
                ring = chosen;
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

        /** Places a GPU completion fence on the current ring slot after draw submission. */
        void markConsumed() {
            if (buffers[ring] == 0) return;
            if (fences[ring] != 0L) {
                glDeleteSync(fences[ring]);
            }
            fences[ring] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        }

        int currentBuffer() { return buffers[ring]; }

        void dispose() {
            for (int i = 0; i < buffers.length; i++) {
                if (fences[i] != 0L) {
                    glDeleteSync(fences[i]);
                    fences[i] = 0L;
                }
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
                    int prev = glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING);
                    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
                    glBufferData(GL_ELEMENT_ARRAY_BUFFER, data, GL_STATIC_DRAW);
                    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, prev);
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

    /**
     * Append-only paged GPU mesh arena (each immutable page holds a paired VBO + IBO).
     * Expanding beyond the current page appends a brand-new page with ZERO {@code glCopyNamedBufferSubData}
     * relocation stalls — existing pages keep stable GL handles and vertex/index offsets forever.
     */
    static final class PagedMeshArena {
        static final class Allocation {
            final int pageIdx;
            final int vboFirst, vboCap;
            final int iboFirst, iboCap;

            Allocation(int pageIdx, int vboFirst, int vboCap, int iboFirst, int iboCap) {
                this.pageIdx = pageIdx;
                this.vboFirst = vboFirst;
                this.vboCap = vboCap;
                this.iboFirst = iboFirst;
                this.iboCap = iboCap;
            }
        }

        private static final class Page {
            final int vbo, ibo;
            final int vboCap, iboCap;
            final int vboStride;
            int[] vFreeStart = new int[32];
            int[] vFreeLen = new int[32];
            int vFreeCount;
            int[] iFreeStart = new int[32];
            int[] iFreeLen = new int[32];
            int iFreeCount;

            Page(int vboStride, int vboCap, int iboCap) {
                this.vboStride = vboStride;
                this.vboCap = vboCap;
                this.iboCap = iboCap;
                this.vbo = glCreateBuffers();
                glNamedBufferData(this.vbo, (long) vboCap * vboStride, GL_STATIC_DRAW);
                this.ibo = glCreateBuffers();
                glNamedBufferData(this.ibo, (long) iboCap * Integer.BYTES, GL_STATIC_DRAW);
                vFreeStart[0] = 0; vFreeLen[0] = vboCap; vFreeCount = 1;
                iFreeStart[0] = 0; iFreeLen[0] = iboCap; iFreeCount = 1;
            }

            long bytes() {
                return (long) vboCap * vboStride + (long) iboCap * Integer.BYTES;
            }

            int findV(int n) {
                for (int i = 0; i < vFreeCount; i++) if (vFreeLen[i] >= n) return i;
                return -1;
            }

            int findI(int n) {
                for (int i = 0; i < iFreeCount; i++) if (iFreeLen[i] >= n) return i;
                return -1;
            }

            int takeV(int idx, int n) {
                int start = vFreeStart[idx];
                if (vFreeLen[idx] == n) {
                    int tail = vFreeCount - idx - 1;
                    if (tail > 0) {
                        System.arraycopy(vFreeStart, idx + 1, vFreeStart, idx, tail);
                        System.arraycopy(vFreeLen, idx + 1, vFreeLen, idx, tail);
                    }
                    vFreeCount--;
                } else {
                    vFreeStart[idx] = start + n;
                    vFreeLen[idx] -= n;
                }
                return start;
            }

            int takeI(int idx, int n) {
                int start = iFreeStart[idx];
                if (iFreeLen[idx] == n) {
                    int tail = iFreeCount - idx - 1;
                    if (tail > 0) {
                        System.arraycopy(iFreeStart, idx + 1, iFreeStart, idx, tail);
                        System.arraycopy(iFreeLen, idx + 1, iFreeLen, idx, tail);
                    }
                    iFreeCount--;
                } else {
                    iFreeStart[idx] = start + n;
                    iFreeLen[idx] -= n;
                }
                return start;
            }

            void freeV(int first, int len) {
                if (first < 0 || len <= 0) return;
                int lo = 0, hi = vFreeCount;
                while (lo < hi) {
                    int mid = (lo + hi) >>> 1;
                    if (vFreeStart[mid] < first) lo = mid + 1;
                    else hi = mid;
                }
                int idx = lo;
                boolean mergePrev = idx > 0 && vFreeStart[idx - 1] + vFreeLen[idx - 1] == first;
                boolean mergeNext = idx < vFreeCount && first + len == vFreeStart[idx];
                if (mergePrev && mergeNext) {
                    vFreeLen[idx - 1] += len + vFreeLen[idx];
                    int tail = vFreeCount - idx - 1;
                    if (tail > 0) {
                        System.arraycopy(vFreeStart, idx + 1, vFreeStart, idx, tail);
                        System.arraycopy(vFreeLen, idx + 1, vFreeLen, idx, tail);
                    }
                    vFreeCount--;
                } else if (mergePrev) {
                    vFreeLen[idx - 1] += len;
                } else if (mergeNext) {
                    vFreeStart[idx] = first;
                    vFreeLen[idx] += len;
                } else {
                    if (vFreeCount == vFreeStart.length) {
                        int next = vFreeStart.length * 2;
                        vFreeStart = Arrays.copyOf(vFreeStart, next);
                        vFreeLen = Arrays.copyOf(vFreeLen, next);
                    }
                    if (idx < vFreeCount) {
                        System.arraycopy(vFreeStart, idx, vFreeStart, idx + 1, vFreeCount - idx);
                        System.arraycopy(vFreeLen, idx, vFreeLen, idx + 1, vFreeCount - idx);
                    }
                    vFreeStart[idx] = first;
                    vFreeLen[idx] = len;
                    vFreeCount++;
                }
            }

            void freeI(int first, int len) {
                if (first < 0 || len <= 0) return;
                int lo = 0, hi = iFreeCount;
                while (lo < hi) {
                    int mid = (lo + hi) >>> 1;
                    if (iFreeStart[mid] < first) lo = mid + 1;
                    else hi = mid;
                }
                int idx = lo;
                boolean mergePrev = idx > 0 && iFreeStart[idx - 1] + iFreeLen[idx - 1] == first;
                boolean mergeNext = idx < iFreeCount && first + len == iFreeStart[idx];
                if (mergePrev && mergeNext) {
                    iFreeLen[idx - 1] += len + iFreeLen[idx];
                    int tail = iFreeCount - idx - 1;
                    if (tail > 0) {
                        System.arraycopy(iFreeStart, idx + 1, iFreeStart, idx, tail);
                        System.arraycopy(iFreeLen, idx + 1, iFreeLen, idx, tail);
                    }
                    iFreeCount--;
                } else if (mergePrev) {
                    iFreeLen[idx - 1] += len;
                } else if (mergeNext) {
                    iFreeStart[idx] = first;
                    iFreeLen[idx] += len;
                } else {
                    if (iFreeCount == iFreeStart.length) {
                        int next = iFreeStart.length * 2;
                        iFreeStart = Arrays.copyOf(iFreeStart, next);
                        iFreeLen = Arrays.copyOf(iFreeLen, next);
                    }
                    if (idx < iFreeCount) {
                        System.arraycopy(iFreeStart, idx, iFreeStart, idx + 1, iFreeCount - idx);
                        System.arraycopy(iFreeLen, idx, iFreeLen, idx + 1, iFreeCount - idx);
                    }
                    iFreeStart[idx] = first;
                    iFreeLen[idx] = len;
                    iFreeCount++;
                }
            }

            void dispose() {
                glDeleteBuffers(vbo);
                glDeleteBuffers(ibo);
            }
        }

        private final int vertexStrideBytes;
        private final int pageVerts;
        private final int pageIndices;
        private final java.util.ArrayList<Page> pages = new java.util.ArrayList<>(4);
        private long totalAllocatedBytes;
        private ByteBuffer staging;

        PagedMeshArena(int vertexStrideBytes, int pageVerts, int pageIndices) {
            this.vertexStrideBytes = vertexStrideBytes;
            this.pageVerts = pageVerts;
            this.pageIndices = pageIndices;
        }

        long allocatedBytes() { return totalAllocatedBytes; }
        int pageCount() { return pages.size(); }

        Allocation allocate(int vertCount, int indexCount) {
            if (vertCount <= 0 || indexCount <= 0) return new Allocation(0, -1, 0, -1, 0);
            for (int p = 0, n = pages.size(); p < n; p++) {
                Page pg = pages.get(p);
                int vi = pg.findV(vertCount);
                if (vi < 0) continue;
                int ii = pg.findI(indexCount);
                if (ii < 0) continue;
                return new Allocation(p, pg.takeV(vi, vertCount), vertCount, pg.takeI(ii, indexCount), indexCount);
            }
            int vCap = Math.max(pageVerts, vertCount);
            int iCap = Math.max(pageIndices, indexCount);
            Page created = new Page(vertexStrideBytes, vCap, iCap);
            int pIdx = pages.size();
            pages.add(created);
            totalAllocatedBytes += created.bytes();
            return new Allocation(pIdx, created.takeV(0, vertCount), vertCount, created.takeI(0, indexCount), indexCount);
        }

        void free(int pageIdx, int vboFirst, int vboCap, int iboFirst, int iboCap) {
            if (pageIdx < 0 || pageIdx >= pages.size()) return;
            Page pg = pages.get(pageIdx);
            pg.freeV(vboFirst, vboCap);
            pg.freeI(iboFirst, iboCap);
        }

        void uploadVertices(int pageIdx, int vboFirst, float[] src, int floatCount) {
            if (pageIdx < 0 || pageIdx >= pages.size() || vboFirst < 0 || floatCount <= 0) return;
            int bytes = floatCount * Float.BYTES;
            ByteBuffer buf = ensureStaging(bytes);
            buf.clear();
            buf.asFloatBuffer().put(src, 0, floatCount);
            buf.position(0).limit(bytes);
            glNamedBufferSubData(pages.get(pageIdx).vbo, (long) vboFirst * vertexStrideBytes, buf);
            dev.hexie.renderer.mc.ClientRenderState.timings.gpuUploadBytes.addAndGet(bytes);
        }

        void uploadIndices(int pageIdx, int iboFirst, int[] src, int intCount) {
            if (pageIdx < 0 || pageIdx >= pages.size() || iboFirst < 0 || intCount <= 0) return;
            int bytes = intCount * Integer.BYTES;
            ByteBuffer buf = ensureStaging(bytes);
            buf.clear();
            buf.asIntBuffer().put(src, 0, intCount);
            buf.position(0).limit(bytes);
            glNamedBufferSubData(pages.get(pageIdx).ibo, (long) iboFirst * Integer.BYTES, buf);
            dev.hexie.renderer.mc.ClientRenderState.timings.gpuUploadBytes.addAndGet(bytes);
        }

        void bindPage(int vao, int pageIdx) {
            if (pageIdx < 0 || pageIdx >= pages.size()) return;
            Page pg = pages.get(pageIdx);
            glVertexArrayVertexBuffer(vao, 0, pg.vbo, 0L, vertexStrideBytes);
            glVertexArrayElementBuffer(vao, pg.ibo);
        }

        void dispose() {
            for (int i = 0; i < pages.size(); i++) {
                pages.get(i).dispose();
            }
            pages.clear();
            totalAllocatedBytes = 0L;
            if (staging != null) {
                MemoryUtil.memFree(staging);
                staging = null;
            }
        }

        private ByteBuffer ensureStaging(int bytes) {
            if (staging == null || staging.capacity() < bytes) {
                int nextCap = Math.max(bytes, staging == null ? 65536 : staging.capacity() * 2);
                staging = staging == null ? MemoryUtil.memAlloc(nextCap) : MemoryUtil.memRealloc(staging, nextCap);
            }
            return staging;
        }
    }
}
