package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.ViewPassOwnership.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

import static dev.hexie.renderer.mc.ClientRenderState.engine;
import static org.lwjgl.opengl.GL45C.*;

/**
 * Stage-3 Iris GPU-Driven Compute-Culled True-Instanced MDI Renderer:
 * <ul>
 *   <li>Uploads ONE shared indexed VBO + IBO per unique {@link CompiledMesh} across all carriages, doors, and
 *       world shells — ZERO per-carriage VBO copies and ZERO quad expansion bloat.</li>
 *   <li>Uploads persistent {@code PartRecord} (80B/part) and {@code DrawCmd} template (20B/unique-model) SSBOs
 *       ONCE per {@code sectionsVersion} change.</li>
 *   <li>Per-frame CPU work scales ONLY with the number of active groups ({@code G <= ~546}, ~26 KB upload),
 *       NOT the total part count ({@code ~46,584}): zero per-part CPU loop!</li>
 *   <li>Runs a GL 4.3 Compute Shader ({@code local_size_x = 64}) to compose {@code groupPose * localPose},
 *       perform exact per-part frustum + shadow-ortho culling, compact visible transforms into contiguous
 *       per-model slices via {@code atomicAdd(cmds[modelIdx].instanceCount, 1u)}, and issue ONE single
 *       hardware-instanced {@code glMultiDrawElementsIndirect} of only {@code M} (~60-100) unique model commands!</li>
 *   <li>Samples {@link WorldLightVolume} ({@code sampler3D}) directly on the GPU at each vertex's exact interpolated
 *       sub-tick world position — ZERO CPU UV2 relight patching ever.</li>
 * </ul>
 */
final class IrisInstancedGeometry {
    private static final int INSTANCE_BYTES = 48; // 3 x vec4 (mat3 rot + vec3 camRelOffset)
    private static final int PART_BYTES = 80;     // 4 x vec4 + 1 x uvec4 (std430)
    private static final int CMD_BYTES = 20;      // DrawElementsIndirectCommand (5 x uint32)
    private static final int RING_SLOTS = 8;      // 8-deep ring: 4 full frames in flight even with Shadow + Main passes!
    private static final int GPU_QUERY_SLOTS = 32;

    static final String CULL_COMPUTE_SHADER = """
            #version 430 core
            layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

            struct PartRecord {
                vec4 l0;     // local rot col0, localTx
                vec4 l1;     // local rot col1, localTy
                vec4 l2;     // local rot col2, localTz
                vec4 sphere; // model-space bounding sphere (cx, cy, cz, radius)
                uvec4 meta;  // x = groupIdx, y = modelIdx, z = 0, w = 0
            };

            struct GroupPoseData {
                vec4 g0;     // group rot col0, camRelTx (all 0 => absent/culled group)
                vec4 g1;     // group rot col1, camRelTy
                vec4 g2;     // group rot col2, camRelTz
            };

            struct DrawCmd {
                uint count;
                uint instanceCount;
                uint firstIndex;
                int  baseVertex;
                uint baseInstance;
            };

            struct InstanceData {
                vec4 c0;
                vec4 c1;
                vec4 c2;
            };

            layout(std430, binding = 0) readonly buffer PartsBuf {
                PartRecord parts[];
            };
            layout(std430, binding = 1) readonly buffer GroupPosesBuf {
                GroupPoseData groups[];
            };
            layout(std430, binding = 2) buffer CmdsBuf {
                DrawCmd cmds[];
            };
            layout(std430, binding = 3) writeonly buffer OutInstBuf {
                InstanceData outInst[];
            };

            uniform uint u_PartCount;
            uniform int  u_HasFrustum;
            uniform int  u_Shadow;
            uniform vec4 u_Planes[6];

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= u_PartCount) return;

                PartRecord p = parts[idx];
                GroupPoseData g = groups[p.meta.x];
                if (dot(g.g0.xyz, g.g0.xyz) < 0.5) return;

                mat3 G = mat3(g.g0.xyz, g.g1.xyz, g.g2.xyz);
                vec3 gt = vec3(g.g0.w, g.g1.w, g.g2.w);
                mat3 L = mat3(p.l0.xyz, p.l1.xyz, p.l2.xyz);
                vec3 lt = vec3(p.l0.w, p.l1.w, p.l2.w);

                mat3 R = G * L;
                vec3 o = G * lt + gt;

                if (u_HasFrustum != 0) {
                    vec3 center = R * p.sphere.xyz + o;
                    float radius = p.sphere.w + (u_Shadow != 0 ? 4.0 : 2.5);
                    if (dot(u_Planes[0].xyz, center) + u_Planes[0].w < -radius) return;
                    if (dot(u_Planes[1].xyz, center) + u_Planes[1].w < -radius) return;
                    if (dot(u_Planes[2].xyz, center) + u_Planes[2].w < -radius) return;
                    if (dot(u_Planes[3].xyz, center) + u_Planes[3].w < -radius) return;
                    if (u_Shadow == 0) {
                        if (dot(u_Planes[4].xyz, center) + u_Planes[4].w < -radius) return;
                    }
                    if (dot(u_Planes[5].xyz, center) + u_Planes[5].w < -radius) return;
                }

                uint modelIdx = p.meta.y;
                uint slot = cmds[modelIdx].baseInstance + atomicAdd(cmds[modelIdx].instanceCount, 1u);
                outInst[slot].c0 = vec4(R[0], o.x);
                outInst[slot].c1 = vec4(R[1], o.y);
                outInst[slot].c2 = vec4(R[2], o.z);
            }
            """;

    private static final class SharedSlot {
        final int vboFirst;
        final int iboFirst;
        final int lodCount;
        final int[] lodIndexOffset;
        final int[] lodIndexCount;
        final float minX, minY, minZ, maxX, maxY, maxZ;
        final float centerX, centerY, centerZ, radius;

        SharedSlot(int vboFirst, int iboFirst, int lodCount, int[] lodIndexOffset, int[] lodIndexCount,
                   float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                   float centerX, float centerY, float centerZ, float radius) {
            this.vboFirst = vboFirst;
            this.iboFirst = iboFirst;
            this.lodCount = lodCount;
            this.lodIndexOffset = lodIndexOffset;
            this.lodIndexCount = lodIndexCount;
            this.minX = minX; this.minY = minY; this.minZ = minZ;
            this.maxX = maxX; this.maxY = maxY; this.maxZ = maxZ;
            this.centerX = centerX; this.centerY = centerY; this.centerZ = centerZ;
            this.radius = radius;
        }
    }

    private static final class IrisArena {
        final VertexFormat format;
        final int stride;
        final int posOff, colOff, uv0Off, uv1Off, uv2Off, nrmOff;
        final int midTexOff, tanOff;
        final PooledMeshArena vboArena;
        final PooledMeshArena iboArena;
        final Map<CompiledMesh, Map<Integer, SharedSlot>> slots = new WeakHashMap<>();
        int vao;
        int boundVboGen = -1;
        int boundIboGen = -1;

        IrisArena(VertexFormat format, boolean dsa) {
            this.format = format;
            this.stride = format.getVertexSize();
            this.posOff = format.getOffset(VertexFormatElement.POSITION);
            this.colOff = format.getOffset(VertexFormatElement.COLOR);
            this.uv0Off = format.getOffset(VertexFormatElement.UV0);
            this.uv1Off = format.getOffset(VertexFormatElement.UV1);
            this.uv2Off = format.getOffset(VertexFormatElement.UV2);
            this.nrmOff = format.getOffset(VertexFormatElement.NORMAL);
            int mTex = -1, tan = -1;
            for (var el : format.getElements()) {
                String name = format.getElementName(el);
                if ("mc_midTexCoord".equals(name)) mTex = format.getOffset(el);
                else if ("at_tangent".equals(name)) tan = format.getOffset(el);
            }
            this.midTexOff = mTex;
            this.tanOff = tan;
            this.vboArena = new PooledMeshArena(stride, 262144, dsa);
            this.iboArena = new PooledMeshArena(Integer.BYTES, 524288, dsa);
        }

        SharedSlot getOrUpload(CompiledMesh compiled, RendererBackend.Submesh sub) {
            var byStart = slots.computeIfAbsent(compiled, k -> new HashMap<>());
            SharedSlot existing = byStart.get(sub.start());
            if (existing != null) return existing;

            IndexedLodMesh lod = IndexedLodMesh.getOrBuild(compiled, sub.start(), sub.end());
            if (lod.vertexCount <= 0 || lod.indices.length == 0) {
                SharedSlot empty = new SharedSlot(-1, -1, 0, new int[0], new int[0],
                        0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
                byStart.put(sub.start(), empty);
                return empty;
            }

            boolean remapWhiteUv = StandardGeometry.isParametricWindowMaterial(sub.material());
            float[] glassBounds = StandardGeometry.isParametricWindowGlass(sub.material())
                    ? StandardGeometry.windowGlassAlphaAtlasBounds() : null;
            float whiteU = 0f, whiteV = 0f;
            if (remapWhiteUv && glassBounds == null) {
                float[] uv = StandardGeometry.whiteBlockSpriteUv();
                whiteU = uv[0];
                whiteV = uv[1];
            }

            int byteLen = lod.vertexCount * stride;
            ByteBuffer buf = ensurePackBuf(byteLen);
            MemoryUtil.memSet(buf, 0);
            float[] src = lod.vertices;
            for (int v = 0, s = 0, base = 0; v < lod.vertexCount; v++, s += IndexedLodMesh.FLOATS_PER_VERTEX, base += stride) {
                float px = src[s], py = src[s + 1], pz = src[s + 2];
                float nx = src[s + 3], ny = src[s + 4], nz = src[s + 5];
                float cr = src[s + 8], cg = src[s + 9], cb = src[s + 10], ca = src[s + 11];
                float u, vv;
                if (glassBounds != null) {
                    // Encode parametric glass opacity in block-atlas texture alpha (identical to carriage & vanilla
                    // glass) so Iris terrain translucent shaders (which ignore vaColor.a) render true translucency!
                    u = StandardGeometry.windowGlassAlphaU(glassBounds, ca);
                    vv = glassBounds[2];
                    ca = 1.0f;
                } else if (remapWhiteUv) {
                    u = whiteU;
                    vv = whiteV;
                } else {
                    u = src[s + 6];
                    vv = src[s + 7];
                }

                if (posOff >= 0) {
                    buf.putFloat(base + posOff, px);
                    buf.putFloat(base + posOff + 4, py);
                    buf.putFloat(base + posOff + 8, pz);
                }
                if (colOff >= 0) {
                    buf.put(base + colOff, (byte) Math.clamp(Math.round(cr * 255f), 0, 255));
                    buf.put(base + colOff + 1, (byte) Math.clamp(Math.round(cg * 255f), 0, 255));
                    buf.put(base + colOff + 2, (byte) Math.clamp(Math.round(cb * 255f), 0, 255));
                    buf.put(base + colOff + 3, (byte) Math.clamp(Math.round(ca * 255f), 0, 255));
                }
                if (uv0Off >= 0) {
                    buf.putFloat(base + uv0Off, u);
                    buf.putFloat(base + uv0Off + 4, vv);
                }
                if (uv1Off >= 0) {
                    buf.putShort(base + uv1Off, (short) 0);
                    buf.putShort(base + uv1Off + 2, (short) 10);
                }
                if (uv2Off >= 0) {
                    buf.putShort(base + uv2Off, (short) 0);
                    buf.putShort(base + uv2Off + 2, (short) 240);
                }
                if (nrmOff >= 0) {
                    buf.put(base + nrmOff, packSignedByte(nx));
                    buf.put(base + nrmOff + 1, packSignedByte(ny));
                    buf.put(base + nrmOff + 2, packSignedByte(nz));
                }
                if (midTexOff >= 0) {
                    buf.putFloat(base + midTexOff, u);
                    buf.putFloat(base + midTexOff + 4, vv);
                }
                if (tanOff >= 0) {
                    float rx, ry, rz;
                    if (Math.abs(ny) < 0.99f) { rx = 0f; ry = 1f; rz = 0f; }
                    else { rx = 1f; ry = 0f; rz = 0f; }
                    float tx = ry * nz - rz * ny;
                    float ty = rz * nx - rx * nz;
                    float tz = rx * ny - ry * nx;
                    float tLen = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                    if (tLen > 1e-6f) {
                        float inv = 1f / tLen;
                        tx *= inv; ty *= inv; tz *= inv;
                    } else {
                        tx = 1f; ty = 0f; tz = 0f;
                    }
                    buf.put(base + tanOff, packSignedByte(tx));
                    buf.put(base + tanOff + 1, packSignedByte(ty));
                    buf.put(base + tanOff + 2, packSignedByte(tz));
                    buf.put(base + tanOff + 3, (byte) 127);
                }
            }

            int vboFirst = vboArena.allocate(lod.vertexCount);
            vboArena.uploadBytes(vboFirst, buf, byteLen);
            int iboFirst = iboArena.allocate(lod.indices.length);
            iboArena.uploadInts(iboFirst, lod.indices, lod.indices.length);

            SharedSlot slot = new SharedSlot(vboFirst, iboFirst, lod.lodCount,
                    lod.lodIndexOffset, lod.lodIndexCount,
                    lod.minX, lod.minY, lod.minZ, lod.maxX, lod.maxY, lod.maxZ,
                    lod.centerX, lod.centerY, lod.centerZ, lod.radius);
            byStart.put(sub.start(), slot);
            return slot;
        }

        void bindVao(int instVbo, int instByteOffset) {
            BufferUploader.reset();
            if (vao == 0) vao = glGenVertexArrays();
            GlStateManager._glBindVertexArray(vao);
            if (boundVboGen != vboArena.generation() || boundIboGen != iboArena.generation()) {
                glBindBuffer(GL_ARRAY_BUFFER, vboArena.vbo());
                format.setupBufferState();
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, iboArena.vbo());
                glEnableVertexAttribArray(12);
                glVertexAttribDivisor(12, 1);
                glEnableVertexAttribArray(13);
                glVertexAttribDivisor(13, 1);
                glEnableVertexAttribArray(14);
                glVertexAttribDivisor(14, 1);
                boundVboGen = vboArena.generation();
                boundIboGen = iboArena.generation();
            }
            glBindBuffer(GL_ARRAY_BUFFER, instVbo);
            glVertexAttribPointer(12, 4, GL_FLOAT, false, INSTANCE_BYTES, instByteOffset);
            glVertexAttribPointer(13, 4, GL_FLOAT, false, INSTANCE_BYTES, instByteOffset + 16L);
            glVertexAttribPointer(14, 4, GL_FLOAT, false, INSTANCE_BYTES, instByteOffset + 32L);
            glBindBuffer(GL_ARRAY_BUFFER, 0);
        }

        void dispose() {
            if (vao != 0) {
                glDeleteVertexArrays(vao);
                vao = 0;
            }
            boundVboGen = -1;
            boundIboGen = -1;
            slots.clear();
            vboArena.dispose();
            iboArena.dispose();
        }
    }

    /** Pre-compiled static group (e.g. 1 carriage's rigid parts in a single RenderType). */
    private static final class CompiledGroup {
        final long groupId;
        final Long boxedGroupId;
        final CompiledMesh[] compiled;
        final RendererBackend.Submesh[] submeshes;
        final Pose[] localPoses;
        final boolean[] localRotated;
        final float[] localTx, localTy, localTz;
        final int count;

        IrisArena resolvedArena;
        SharedSlot[] slots;
        float groupCenterX, groupCenterY, groupCenterZ, groupRadius;
        boolean hasGroupBounds;

        // Cached world rotation/translation keyed by Pose identity (shared across Shadow + Main + stationary frames!)
        Pose cachedPose;
        float r00 = 1f, r10, r20, r01, r11 = 1f, r21, r02, r12, r22 = 1f;
        double tx, ty, tz;
        int bucketSlot = -1;

        CompiledGroup(Long boxedGroupId, List<StandardGeometry.PassEntry> items, List<CompiledMesh> resolvedCompiled) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            int n = items.size();
            this.count = n;
            this.compiled = new CompiledMesh[n];
            this.submeshes = new RendererBackend.Submesh[n];
            this.localPoses = new Pose[n];
            this.localRotated = new boolean[n];
            this.localTx = new float[n];
            this.localTy = new float[n];
            this.localTz = new float[n];
            for (int i = 0; i < n; i++) {
                var pe = items.get(i);
                this.compiled[i] = resolvedCompiled.get(i);
                this.submeshes[i] = pe.mesh();
                Pose lp = pe.localPose();
                this.localPoses[i] = lp;
                this.localRotated[i] = lp != Pose.IDENTITY && (lp.x() != 0.0 || lp.y() != 0.0 || lp.z() != 0.0);
                Vec t = lp.translation();
                this.localTx[i] = (float) t.x();
                this.localTy[i] = (float) t.y();
                this.localTz[i] = (float) t.z();
            }
        }

        void ensureResolved(IrisArena arena) {
            if (resolvedArena == arena && slots != null) return;
            SharedSlot[] arr = new SharedSlot[count];
            float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                SharedSlot s = arena.getOrUpload(compiled[i], submeshes[i]);
                arr[i] = s;
                if (s.vboFirst < 0 || s.lodCount <= 0) continue;
                if (!localRotated[i]) {
                    float tx = localTx[i], ty = localTy[i], tz = localTz[i];
                    if (s.minX + tx < minX) minX = s.minX + tx;
                    if (s.minY + ty < minY) minY = s.minY + ty;
                    if (s.minZ + tz < minZ) minZ = s.minZ + tz;
                    if (s.maxX + tx > maxX) maxX = s.maxX + tx;
                    if (s.maxY + ty > maxY) maxY = s.maxY + ty;
                    if (s.maxZ + tz > maxZ) maxZ = s.maxZ + tz;
                } else {
                    Pose lp = localPoses[i];
                    Vec c = lp.apply(new Vec(s.centerX, s.centerY, s.centerZ));
                    float r = s.radius;
                    float cx = (float) c.x(), cy = (float) c.y(), cz = (float) c.z();
                    if (cx - r < minX) minX = cx - r;
                    if (cy - r < minY) minY = cy - r;
                    if (cz - r < minZ) minZ = cz - r;
                    if (cx + r > maxX) maxX = cx + r;
                    if (cy + r > maxY) maxY = cy + r;
                    if (cz + r > maxZ) maxZ = cz + r;
                }
            }
            if (minX <= maxX) {
                groupCenterX = (minX + maxX) * 0.5f;
                groupCenterY = (minY + maxY) * 0.5f;
                groupCenterZ = (minZ + maxZ) * 0.5f;
                float hx = (maxX - minX) * 0.5f, hy = (maxY - minY) * 0.5f, hz = (maxZ - minZ) * 0.5f;
                groupRadius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
                hasGroupBounds = true;
            } else {
                hasGroupBounds = false;
            }
            this.slots = arr;
            this.resolvedArena = arena;
        }
    }

    /** Reusable GL buffer set per (Pass, RenderType) so sectionsVersion updates NEVER delete/stall active ring buffers. */
    private static final class BucketGpuState {
        int partSsbo;
        long partCap;
        int templateCmdSsbo;
        long cmdCap;
        final int[] groupPoseSsbo = new int[RING_SLOTS];
        long groupPoseCap;
        final int[] activeCmdSsbo = new int[RING_SLOTS];
        long activeCmdCap;
        final int[] visibleInstVbo = new int[RING_SLOTS];
        long visibleInstCap;
        int ringCursor;

        void ensureStaticData(boolean dsa, boolean isPart, ByteBuffer data, int bytes) {
            int id = isPart ? partSsbo : templateCmdSsbo;
            long cap = isPart ? partCap : cmdCap;
            if (id != 0 && cap >= bytes) {
                uploadSubData(dsa, id, data, bytes);
                return;
            }
            long alloc = Math.max(bytes, (long) bytes + (bytes >>> 1));
            if (id == 0) {
                id = createEmptyBuffer(dsa, alloc, GL_DYNAMIC_DRAW);
            } else {
                reallocEmptyBuffer(dsa, id, alloc, GL_DYNAMIC_DRAW);
            }
            uploadSubData(dsa, id, data, bytes);
            if (isPart) {
                partSsbo = id;
                partCap = alloc;
            } else {
                templateCmdSsbo = id;
                cmdCap = alloc;
            }
        }

        void appendPartData(boolean dsa, long byteOffset, ByteBuffer data, int bytes) {
            long totalNeeded = byteOffset + bytes;
            if (partSsbo != 0 && partCap >= totalNeeded) {
                uploadSubDataAt(dsa, partSsbo, byteOffset, data, bytes);
                return;
            }
            long alloc = Math.max(totalNeeded, totalNeeded + (totalNeeded >>> 1));
            int nextId = createEmptyBuffer(dsa, alloc, GL_DYNAMIC_DRAW);
            if (partSsbo != 0 && byteOffset > 0L) {
                copyBuffer(dsa, partSsbo, nextId, byteOffset);
            }
            if (partSsbo != 0) {
                glDeleteBuffers(partSsbo);
            }
            partSsbo = nextId;
            partCap = alloc;
            uploadSubDataAt(dsa, partSsbo, byteOffset, data, bytes);
        }

        void ensureRingBuffers(boolean dsa, long groupPoseBytes, long cmdBytes, long visibleInstBytes) {
            if (groupPoseCap < groupPoseBytes || groupPoseSsbo[0] == 0) {
                long alloc = Math.max(groupPoseBytes, groupPoseBytes + (groupPoseBytes >>> 1));
                for (int r = 0; r < RING_SLOTS; r++) {
                    if (groupPoseSsbo[r] == 0) groupPoseSsbo[r] = createEmptyBuffer(dsa, alloc, GL_STREAM_DRAW);
                    else reallocEmptyBuffer(dsa, groupPoseSsbo[r], alloc, GL_STREAM_DRAW);
                }
                groupPoseCap = alloc;
            }
            if (activeCmdCap < cmdBytes || activeCmdSsbo[0] == 0) {
                long alloc = Math.max(cmdBytes, cmdBytes + (cmdBytes >>> 1));
                for (int r = 0; r < RING_SLOTS; r++) {
                    if (activeCmdSsbo[r] == 0) activeCmdSsbo[r] = createEmptyBuffer(dsa, alloc, GL_DYNAMIC_DRAW);
                    else reallocEmptyBuffer(dsa, activeCmdSsbo[r], alloc, GL_DYNAMIC_DRAW);
                }
                activeCmdCap = alloc;
            }
            if (visibleInstCap < visibleInstBytes || visibleInstVbo[0] == 0) {
                long alloc = Math.max(visibleInstBytes, visibleInstBytes + (visibleInstBytes >>> 1));
                for (int r = 0; r < RING_SLOTS; r++) {
                    if (visibleInstVbo[r] == 0) visibleInstVbo[r] = createEmptyBuffer(dsa, alloc, GL_DYNAMIC_DRAW);
                    else reallocEmptyBuffer(dsa, visibleInstVbo[r], alloc, GL_DYNAMIC_DRAW);
                }
                visibleInstCap = alloc;
            }
        }

        void dispose() {
            if (partSsbo != 0) { glDeleteBuffers(partSsbo); partSsbo = 0; }
            if (templateCmdSsbo != 0) { glDeleteBuffers(templateCmdSsbo); templateCmdSsbo = 0; }
            for (int r = 0; r < RING_SLOTS; r++) {
                if (groupPoseSsbo[r] != 0) { glDeleteBuffers(groupPoseSsbo[r]); groupPoseSsbo[r] = 0; }
                if (activeCmdSsbo[r] != 0) { glDeleteBuffers(activeCmdSsbo[r]); activeCmdSsbo[r] = 0; }
                if (visibleInstVbo[r] != 0) { glDeleteBuffers(visibleInstVbo[r]); visibleInstVbo[r] = 0; }
            }
            partCap = cmdCap = activeCmdCap = groupPoseCap = visibleInstCap = 0L;
            ringCursor = 0;
        }
    }

    /** Per-(RenderTypeBucket, IrisArena) incremental GPU upload state (shared by Main & Shadow when VertexFormat matches!). */
    private static final class ArenaUploadState {
        final BucketGpuState gpu = new BucketGpuState();
        final IdentityHashMap<SharedSlot, Integer> slotToModel = new IdentityHashMap<>(64);
        final ArrayList<SharedSlot> uniqueModels = new ArrayList<>(64);
        int[] modelCounts = new int[64];
        long syncedCompactEpoch = Long.MIN_VALUE;
        int syncedGroupCount;
        int uploadedPartCount;
        int modelCount;

        void sync(RenderTypeBucket bucket, IrisArena arena, boolean dsa) {
            if (bucket.shouldCompact()) {
                bucket.compact();
            }
            int curGroups = bucket.groups.size();
            if (syncedCompactEpoch == bucket.compactEpoch && syncedGroupCount == curGroups) {
                return;
            }
            if (syncedCompactEpoch != bucket.compactEpoch || syncedGroupCount > curGroups || syncedGroupCount == 0) {
                fullUpload(bucket, arena, dsa);
            } else {
                appendGroups(bucket, arena, dsa, syncedGroupCount, curGroups);
            }
        }

        private int registerModel(SharedSlot s) {
            Integer mIdx = slotToModel.get(s);
            if (mIdx != null) {
                int mi = mIdx;
                modelCounts[mi]++;
                return mi;
            }
            int mi = uniqueModels.size();
            slotToModel.put(s, mi);
            uniqueModels.add(s);
            if (mi >= modelCounts.length) {
                modelCounts = Arrays.copyOf(modelCounts, modelCounts.length * 2);
            }
            modelCounts[mi] = 1;
            return mi;
        }

        private void uploadTemplateCommands(boolean dsa) {
            int mCount = uniqueModels.size();
            this.modelCount = mCount;
            if (mCount <= 0) return;
            int cmdBytes = mCount * CMD_BYTES;
            ByteBuffer cmdBuf = ensurePackBuf(cmdBytes);
            long cmdAddr = MemoryUtil.memAddress(cmdBuf);
            int baseInst = 0;
            for (int mi = 0; mi < mCount; mi++) {
                SharedSlot s = uniqueModels.get(mi);
                long p = cmdAddr + (long) mi * CMD_BYTES;
                MemoryUtil.memPutInt(p, s.lodIndexCount[0]);
                MemoryUtil.memPutInt(p + 4L, 0);
                MemoryUtil.memPutInt(p + 8L, s.iboFirst + s.lodIndexOffset[0]);
                MemoryUtil.memPutInt(p + 12L, s.vboFirst);
                MemoryUtil.memPutInt(p + 16L, baseInst);
                baseInst += modelCounts[mi];
            }
            gpu.ensureStaticData(dsa, false, cmdBuf, cmdBytes);
        }

        private long packGroupParts(CompiledGroup cg, int gi, long wp) {
            SharedSlot[] slots = cg.slots;
            boolean[] localRot = cg.localRotated;
            float[] ltx = cg.localTx, lty = cg.localTy, ltz = cg.localTz;
            Pose[] localPoses = cg.localPoses;
            for (int pi = 0; pi < cg.count; pi++) {
                SharedSlot s = slots[pi];
                if (s.vboFirst < 0 || s.lodCount <= 0 || s.lodIndexCount[0] <= 0) continue;
                int mi = slotToModel.get(s);
                float r00, r10, r20, r01, r11, r21, r02, r12, r22;
                if (!localRot[pi]) {
                    r00 = 1f; r10 = 0f; r20 = 0f;
                    r01 = 0f; r11 = 1f; r21 = 0f;
                    r02 = 0f; r12 = 0f; r22 = 1f;
                } else {
                    StandardGeometry.poseRotationMatrix(localPoses[pi], PART_ROT);
                    r00 = PART_ROT[0]; r10 = PART_ROT[1]; r20 = PART_ROT[2];
                    r01 = PART_ROT[3]; r11 = PART_ROT[4]; r21 = PART_ROT[5];
                    r02 = PART_ROT[6]; r12 = PART_ROT[7]; r22 = PART_ROT[8];
                }
                MemoryUtil.memPutFloat(wp, r00);
                MemoryUtil.memPutFloat(wp + 4L, r10);
                MemoryUtil.memPutFloat(wp + 8L, r20);
                MemoryUtil.memPutFloat(wp + 12L, ltx[pi]);
                MemoryUtil.memPutFloat(wp + 16L, r01);
                MemoryUtil.memPutFloat(wp + 20L, r11);
                MemoryUtil.memPutFloat(wp + 24L, r21);
                MemoryUtil.memPutFloat(wp + 28L, lty[pi]);
                MemoryUtil.memPutFloat(wp + 32L, r02);
                MemoryUtil.memPutFloat(wp + 36L, r12);
                MemoryUtil.memPutFloat(wp + 40L, r22);
                MemoryUtil.memPutFloat(wp + 44L, ltz[pi]);
                MemoryUtil.memPutFloat(wp + 48L, s.centerX);
                MemoryUtil.memPutFloat(wp + 52L, s.centerY);
                MemoryUtil.memPutFloat(wp + 56L, s.centerZ);
                MemoryUtil.memPutFloat(wp + 60L, s.radius);
                MemoryUtil.memPutInt(wp + 64L, gi);
                MemoryUtil.memPutInt(wp + 68L, mi);
                MemoryUtil.memPutInt(wp + 72L, 0);
                MemoryUtil.memPutInt(wp + 76L, 0);
                wp += PART_BYTES;
            }
            return wp;
        }

        private void fullUpload(RenderTypeBucket bucket, IrisArena arena, boolean dsa) {
            slotToModel.clear();
            uniqueModels.clear();
            int valid = 0;
            var groups = bucket.groups;
            int gSize = groups.size();
            for (int gi = 0; gi < gSize; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg == null) continue;
                cg.ensureResolved(arena);
                SharedSlot[] slots = cg.slots;
                for (int pi = 0; pi < cg.count; pi++) {
                    SharedSlot s = slots[pi];
                    if (s.vboFirst < 0 || s.lodCount <= 0 || s.lodIndexCount[0] <= 0) continue;
                    registerModel(s);
                    valid++;
                }
            }
            this.uploadedPartCount = valid;
            this.syncedGroupCount = gSize;
            this.syncedCompactEpoch = bucket.compactEpoch;
            if (valid == 0 || uniqueModels.isEmpty()) {
                this.modelCount = 0;
                return;
            }
            uploadTemplateCommands(dsa);
            int partBytes = valid * PART_BYTES;
            ByteBuffer partBuf = ensurePackBuf(partBytes);
            long wp = MemoryUtil.memAddress(partBuf);
            for (int gi = 0; gi < gSize; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) wp = packGroupParts(cg, gi, wp);
            }
            gpu.ensureStaticData(dsa, true, partBuf, partBytes);
            long groupPoseBytes = (long) Math.max(1, gSize) * INSTANCE_BYTES;
            long visibleInstBytes = (long) valid * INSTANCE_BYTES;
            gpu.ensureRingBuffers(dsa, groupPoseBytes, (long) modelCount * CMD_BYTES, visibleInstBytes);
        }

        /** O(delta) append: uploads ONLY newly added groups' PartRecords to the tail of partSsbo! */
        private void appendGroups(RenderTypeBucket bucket, IrisArena arena, boolean dsa, int startGi, int endGi) {
            var groups = bucket.groups;
            int addedValid = 0;
            for (int gi = startGi; gi < endGi; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg == null) continue;
                cg.ensureResolved(arena);
                SharedSlot[] slots = cg.slots;
                for (int pi = 0; pi < cg.count; pi++) {
                    SharedSlot s = slots[pi];
                    if (s.vboFirst < 0 || s.lodCount <= 0 || s.lodIndexCount[0] <= 0) continue;
                    registerModel(s);
                    addedValid++;
                }
            }
            this.syncedGroupCount = endGi;
            if (addedValid <= 0) {
                if (uploadedPartCount > 0 && modelCount > 0) {
                    long groupPoseBytes = (long) Math.max(1, endGi) * INSTANCE_BYTES;
                    if (gpu.groupPoseCap < groupPoseBytes) {
                        gpu.ensureRingBuffers(dsa, groupPoseBytes, (long) modelCount * CMD_BYTES,
                                (long) uploadedPartCount * INSTANCE_BYTES);
                    }
                }
                return;
            }

            int addBytes = addedValid * PART_BYTES;
            ByteBuffer addBuf = ensurePackBuf(addBytes);
            long wp = MemoryUtil.memAddress(addBuf);
            for (int gi = startGi; gi < endGi; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) wp = packGroupParts(cg, gi, wp);
            }
            long byteOffset = (long) uploadedPartCount * PART_BYTES;
            gpu.appendPartData(dsa, byteOffset, addBuf, addBytes);
            uploadedPartCount += addedValid;
            uploadTemplateCommands(dsa);
            long groupPoseBytes = (long) Math.max(1, endGi) * INSTANCE_BYTES;
            long visibleInstBytes = (long) uploadedPartCount * INSTANCE_BYTES;
            gpu.ensureRingBuffers(dsa, groupPoseBytes, (long) modelCount * CMD_BYTES, visibleInstBytes);
        }

        void dispose() {
            gpu.dispose();
            slotToModel.clear();
            uniqueModels.clear();
            syncedCompactEpoch = Long.MIN_VALUE;
            syncedGroupCount = 0;
            uploadedPartCount = 0;
            modelCount = 0;
        }
    }

    /** Per-RenderType GPU-driven bucket with O(1) tombstone removal and O(delta) append-only SSBO updates. */
    private static final class RenderTypeBucket {
        final RenderType type;
        final ArrayList<CompiledGroup> groups = new ArrayList<>();
        final Map<IrisArena, ArenaUploadState> arenaStates = new IdentityHashMap<>(2);
        int liveGroupCount;
        int tombstoneCount;
        int livePartCount;
        long compactEpoch = 1L;

        RenderTypeBucket(RenderType type) {
            this.type = type;
        }

        void addGroup(CompiledGroup cg) {
            cg.bucketSlot = groups.size();
            groups.add(cg);
            liveGroupCount++;
            livePartCount += cg.count;
        }

        void removeGroup(CompiledGroup cg) {
            int slot = cg.bucketSlot;
            if (slot >= 0 && slot < groups.size() && groups.get(slot) == cg) {
                groups.set(slot, null);
                cg.bucketSlot = -1;
                liveGroupCount--;
                tombstoneCount++;
                livePartCount -= cg.count;
            }
        }

        boolean shouldCompact() {
            if (tombstoneCount == 0) return false;
            return liveGroupCount == 0 || tombstoneCount > Math.max(64, liveGroupCount / 3);
        }

        void compact() {
            int write = 0;
            for (int read = 0, sz = groups.size(); read < sz; read++) {
                CompiledGroup cg = groups.get(read);
                if (cg != null) {
                    cg.bucketSlot = write;
                    if (write != read) groups.set(write, cg);
                    write++;
                }
            }
            for (int i = groups.size() - 1; i >= write; i--) {
                groups.remove(i);
            }
            tombstoneCount = 0;
            compactEpoch++;
        }

        ArenaUploadState syncGpu(IrisArena arena, boolean dsa) {
            ArenaUploadState state = arenaStates.computeIfAbsent(arena, k -> new ArenaUploadState());
            state.sync(this, arena, dsa);
            return state;
        }

        void disposeGpu() {
            for (var s : arenaStates.values()) s.dispose();
            arenaStates.clear();
            groups.clear();
            liveGroupCount = tombstoneCount = livePartCount = 0;
            compactEpoch++;
        }
    }

    private record GroupContribution(RendererBackend.Section section,
                                     Map<RenderType, CompiledGroup> byType,
                                     int entryCount,
                                     boolean hasEntityLight,
                                     boolean hasDecal,
                                     boolean hasPaint) {}

    private static final class CompiledPassCache {
        long sectionsVersion = Long.MIN_VALUE;
        long dynamicTexRev = Long.MIN_VALUE;
        long paintTexRev = Long.MIN_VALUE;
        String[] dynamicDecalMaterials = new String[0];
        boolean eligible = true;
        int entityLightGroupCount;
        int totalEntries;
        final Map<Long, GroupContribution> liveGroups = new HashMap<>();
        final Map<RenderType, RenderTypeBucket> bucketMap = new LinkedHashMap<>();
        RenderTypeBucket[] buckets = new RenderTypeBucket[0];
        boolean bucketsArrayDirty;
        String verifiedMainPackKey = "";
        long verifiedMainPatchGen = Long.MIN_VALUE;
        boolean verifiedMainPatched;
        String verifiedShadowPackKey = "";
        long verifiedShadowPatchGen = Long.MIN_VALUE;
        boolean verifiedShadowPatched;

        void disposeBuckets() {
            for (var b : bucketMap.values()) b.disposeGpu();
            bucketMap.clear();
            liveGroups.clear();
            buckets = new RenderTypeBucket[0];
            dynamicDecalMaterials = new String[0];
            entityLightGroupCount = 0;
            totalEntries = 0;
            bucketsArrayDirty = false;
            invalidateVerification();
        }

        void invalidateVerification() {
            verifiedMainPackKey = "";
            verifiedMainPatchGen = Long.MIN_VALUE;
            verifiedMainPatched = false;
            verifiedShadowPackKey = "";
            verifiedShadowPatchGen = Long.MIN_VALUE;
            verifiedShadowPatched = false;
        }
    }

    private record ProgLocs(int locInstanced, int locLightVol, int locVolOrigin, int locVolSize) {}

    private static final Map<VertexFormat, IrisArena> ARENAS = new IdentityHashMap<>();
    private static final Map<RendererBackend.Section, CompiledMesh> RAW_SECTION_CACHE = new WeakHashMap<>();
    private static final Int2ObjectOpenHashMap<ProgLocs> PROG_LOCS = new Int2ObjectOpenHashMap<>();
    // 3 shared logical layer caches (0 = SOLID, 1 = CUTOUT, 2 = TRANSLUCENT) shared by BOTH Main & Shadow passes!
    private static final CompiledPassCache[] LAYER_CACHES = {
            new CompiledPassCache(), new CompiledPassCache(), new CompiledPassCache()
    };

    // Compute shader state
    private static int cullProgram;
    private static boolean cullCompileFailed;
    private static int locCullPartCount = -1, locCullHasFrustum = -1, locCullShadow = -1, locCullPlanes = -1;

    // Non-blocking GL_TIMESTAMP GPU timer ring (ZERO stalls, ZERO conflict with GL_TIME_ELAPSED)
    private static final int[] gpuStartQ = new int[GPU_QUERY_SLOTS];
    private static final int[] gpuEndQ = new int[GPU_QUERY_SLOTS];
    private static final boolean[] gpuPending = new boolean[GPU_QUERY_SLOTS];
    private static final long[] gpuFrameTag = new long[GPU_QUERY_SLOTS];
    private static int gpuQueryCursor;
    private static boolean gpuQueriesInit;
    private static long lastGpuPollFrame = Long.MIN_VALUE;
    private static long activeAccumFrame = Long.MIN_VALUE;
    private static long activeAccumNs;

    private static ByteBuffer packBuf;
    private static ByteBuffer groupPoseBuf;
    private static java.nio.FloatBuffer groupPoseFloatView;
    private static float[] groupPoseScratch = new float[0];
    private static RenderTypeBucket[] activeBucketsScratch = new RenderTypeBucket[8];
    private static ShaderInstance[] activeShadersScratch = new ShaderInstance[8];
    private static ProgLocs[] activeLocsScratch = new ProgLocs[8];
    private static IrisArena[] activeArenasScratch = new IrisArena[8];
    private static ArenaUploadState[] activeStatesScratch = new ArenaUploadState[8];
    private static int[] activeRingScratch = new int[8];
    private static String lastPackKey = "";
    private static long lastPatchGen = Long.MIN_VALUE;
    private static long lastVolUpdateFrame = Long.MIN_VALUE;
    private static int cachedVolTexId;
    private static int cachedVolUnit = -1;
    private static final float[] GROUP_ROT = new float[9];
    private static final float[] PART_ROT = new float[9];

    private IrisInstancedGeometry() {}

    static void dispose() {
        for (var c : LAYER_CACHES) {
            c.sectionsVersion = Long.MIN_VALUE;
            c.disposeBuckets();
        }
        for (var a : ARENAS.values()) a.dispose();
        ARENAS.clear();
        RAW_SECTION_CACHE.clear();
        PROG_LOCS.clear();
        if (cullProgram != 0) {
            glDeleteProgram(cullProgram);
            cullProgram = 0;
        }
        cullCompileFailed = false;
        disposeGpuQueries();
        if (packBuf != null) { MemoryUtil.memFree(packBuf); packBuf = null; }
        if (groupPoseBuf != null) { MemoryUtil.memFree(groupPoseBuf); groupPoseBuf = null; groupPoseFloatView = null; }
        lastPackKey = "";
        lastPatchGen = Long.MIN_VALUE;
        lastVolUpdateFrame = Long.MIN_VALUE;
        cachedVolTexId = 0;
    }

    private static boolean ensureCullProgram() {
        if (cullProgram != 0) return true;
        if (cullCompileFailed) return false;
        int cs = glCreateShader(GL_COMPUTE_SHADER);
        glShaderSource(cs, CULL_COMPUTE_SHADER);
        glCompileShader(cs);
        if (glGetShaderi(cs, GL_COMPILE_STATUS) != GL_TRUE) {
            glDeleteShader(cs);
            cullCompileFailed = true;
            return false;
        }
        int p = glCreateProgram();
        glAttachShader(p, cs);
        glLinkProgram(p);
        glDeleteShader(cs);
        if (glGetProgrami(p, GL_LINK_STATUS) != GL_TRUE) {
            glDeleteProgram(p);
            cullCompileFailed = true;
            return false;
        }
        cullProgram = p;
        locCullPartCount = glGetUniformLocation(p, "u_PartCount");
        locCullHasFrustum = glGetUniformLocation(p, "u_HasFrustum");
        locCullShadow = glGetUniformLocation(p, "u_Shadow");
        locCullPlanes = glGetUniformLocation(p, "u_Planes");
        return true;
    }

    private static void ensureGpuQueries() {
        if (gpuQueriesInit) return;
        for (int i = 0; i < GPU_QUERY_SLOTS; i++) {
            gpuStartQ[i] = glGenQueries();
            gpuEndQ[i] = glGenQueries();
            gpuPending[i] = false;
            gpuFrameTag[i] = Long.MIN_VALUE;
        }
        gpuQueriesInit = true;
        gpuQueryCursor = 0;
        activeAccumFrame = Long.MIN_VALUE;
        activeAccumNs = 0L;
    }

    private static void disposeGpuQueries() {
        if (!gpuQueriesInit) return;
        for (int i = 0; i < GPU_QUERY_SLOTS; i++) {
            if (gpuStartQ[i] != 0) { glDeleteQueries(gpuStartQ[i]); gpuStartQ[i] = 0; }
            if (gpuEndQ[i] != 0) { glDeleteQueries(gpuEndQ[i]); gpuEndQ[i] = 0; }
            gpuPending[i] = false;
            gpuFrameTag[i] = Long.MIN_VALUE;
        }
        gpuQueriesInit = false;
        lastGpuPollFrame = Long.MIN_VALUE;
        activeAccumFrame = Long.MIN_VALUE;
        activeAccumNs = 0L;
    }

    private static void pollCompletedGpuQueries() {
        if (!gpuQueriesInit) return;
        for (int i = 0; i < GPU_QUERY_SLOTS; i++) {
            if (!gpuPending[i]) continue;
            if (glGetQueryObjecti(gpuEndQ[i], GL_QUERY_RESULT_AVAILABLE) == 0) continue;
            long startNs = glGetQueryObjecti64(gpuStartQ[i], GL_QUERY_RESULT);
            long endNs = glGetQueryObjecti64(gpuEndQ[i], GL_QUERY_RESULT);
            long dur = Math.max(0L, endNs - startNs);
            long tag = gpuFrameTag[i];
            gpuPending[i] = false;
            if (tag != activeAccumFrame) {
                if (activeAccumFrame != Long.MIN_VALUE) {
                    ClientRenderState.timings.lastCompletedGpuNs = activeAccumNs;
                }
                activeAccumFrame = tag;
                activeAccumNs = dur;
            } else {
                activeAccumNs += dur;
            }
            // Also publish live running sum once a frame's queries finish
            ClientRenderState.timings.lastCompletedGpuNs = activeAccumNs;
        }
    }

    private static int acquireGpuQuerySlot(long frame) {
        ensureGpuQueries();
        for (int attempt = 0; attempt < GPU_QUERY_SLOTS; attempt++) {
            int idx = (gpuQueryCursor + attempt) % GPU_QUERY_SLOTS;
            if (!gpuPending[idx]) {
                gpuQueryCursor = (idx + 1) % GPU_QUERY_SLOTS;
                gpuFrameTag[idx] = frame;
                return idx;
            }
        }
        return -1;
    }

    private static CompiledMesh resolveCompiled(StandardGeometry.PassEntry pe) {
        if (pe.sharedCompiled() != null && !pe.sharedCompiled().isEmpty()) return pe.sharedCompiled();
        var sec = pe.section();
        if (sec.compiled() != null && !sec.compiled().isEmpty()) return sec.compiled();
        return RAW_SECTION_CACHE.computeIfAbsent(sec, s -> {
            var raw = s.triangles();
            if (raw.isEmpty()) return CompiledMesh.EMPTY;
            var out = new ArrayList<CompiledMesh.Tri>(raw.size());
            int subIdx = 0;
            var subs = s.submeshes();
            for (int i = 0, sz = raw.size(); i < sz; i++) {
                while (subIdx + 1 < subs.size() && i >= subs.get(subIdx).end()) subIdx++;
                RendererBackend.Submesh sm = subIdx < subs.size() ? subs.get(subIdx) : null;
                String mat = sm != null ? sm.material() : "solid";
                boolean translucent = sm != null && (sm.translucent() || mat.equals("translucent") || mat.endsWith(":translucent"));
                int argb = sm != null ? sm.argb() : 0xFFFFFFFF;
                var t = raw.get(i);
                Vec fn = t.b().minus(t.a()).cross(t.c().minus(t.a()));
                double len = Math.sqrt(fn.dot(fn));
                Vec n = len > 1e-12 ? fn.times(1.0 / len) : new Vec(0, 1, 0);
                out.add(new CompiledMesh.Tri(i,
                        new CompiledMesh.Vertex(t.a(), n, 0, 0),
                        new CompiledMesh.Vertex(t.b(), n, 1, 0),
                        new CompiledMesh.Vertex(t.c(), n, 1, 1),
                        mat, argb, translucent));
            }
            return CompiledMesh.of(out);
        });
    }

    private static int layerIndex(Pass pass) {
        return switch (pass) {
            case CUTOUT, SHADOW_CUTOUT -> 1;
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> 2;
            default -> 0;
        };
    }

    private static Pass basePassForLayer(int layerIdx) {
        return switch (layerIdx) {
            case 1 -> Pass.CUTOUT;
            case 2 -> Pass.TRANSLUCENT;
            default -> Pass.SOLID;
        };
    }

    private static void removeContribution(CompiledPassCache cache, GroupContribution gc) {
        cache.totalEntries -= gc.entryCount;
        if (gc.hasEntityLight) cache.entityLightGroupCount--;
        for (var e : gc.byType.entrySet()) {
            RenderTypeBucket bucket = cache.bucketMap.get(e.getKey());
            if (bucket != null) {
                bucket.removeGroup(e.getValue());
            }
        }
    }

    private static GroupContribution addContribution(CompiledPassCache cache, int layerIdx, Pass basePass,
                                                     StandardGeometry.GroupBucketCache gbc, Set<String> decalMatsOut) {
        StandardGeometry.PassEntry[] entries = gbc.entriesForLayer(layerIdx);
        if (entries.length == 0) return null;

        Map<RenderType, List<StandardGeometry.PassEntry>> byType = null;
        Map<RenderType, List<CompiledMesh>> compiledByType = null;
        boolean hasEntityLight = false;
        boolean hasDecal = false;
        boolean hasPaint = false;
        int validEntries = 0;

        for (int i = 0; i < entries.length; i++) {
            var pe = entries[i];
            CompiledMesh cm = resolveCompiled(pe);
            if (cm == null || cm.isEmpty()) continue;
            validEntries++;
            String mat = pe.mesh().material();
            if (mat.startsWith("decal:")) {
                hasDecal = true;
                if (decalMatsOut != null) decalMatsOut.add(mat);
            } else if (BakedPaintTextureCache.isPaintMaterial(mat)) {
                hasPaint = true;
            }
            ResourceLocation texLoc = StandardGeometry.resolveTexture(mat, basePass);
            boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
            if (!useBlockFormat && layerIdx != 2) hasEntityLight = true;
            RenderType rt = StandardGeometry.renderTypeFor(basePass, texLoc, useBlockFormat);
            if (byType == null) {
                byType = new LinkedHashMap<>(4);
                compiledByType = new LinkedHashMap<>(4);
            }
            byType.computeIfAbsent(rt, k -> new ArrayList<>(4)).add(pe);
            compiledByType.computeIfAbsent(rt, k -> new ArrayList<>(4)).add(cm);
        }
        if (byType == null || byType.isEmpty()) return null;

        Map<RenderType, CompiledGroup> groupByType = new LinkedHashMap<>(byType.size() * 2);
        for (var te : byType.entrySet()) {
            RenderType rt = te.getKey();
            CompiledGroup cg = new CompiledGroup(gbc.boxedGroupId, te.getValue(), compiledByType.get(rt));
            groupByType.put(rt, cg);
            RenderTypeBucket bucket = cache.bucketMap.get(rt);
            if (bucket == null) {
                bucket = new RenderTypeBucket(rt);
                cache.bucketMap.put(rt, bucket);
                cache.bucketsArrayDirty = true;
                cache.invalidateVerification();
            }
            bucket.addGroup(cg);
        }
        cache.totalEntries += validEntries;
        if (hasEntityLight) cache.entityLightGroupCount++;
        return new GroupContribution(gbc.section, groupByType, validEntries, hasEntityLight, hasDecal, hasPaint);
    }

    /**
     * Shared & incremental per-layer cache (SOLID/CUTOUT/TRANSLUCENT shared by Main & Shadow!):
     * - Unchanged groups NEVER reconstruct CompiledGroup, NEVER re-resolve SharedSlots, NEVER re-upload partSsbo!
     * - Removed groups are tombstoned in O(1) with 0 bytes uploaded until tombstone ratio > 33%.
     * - Added groups append ONLY their delta PartRecords to the tail of partSsbo!
     */
    private static CompiledPassCache ensurePassCache(Pass pass, Map<Long, StandardGeometry.GroupBucketCache> groupBuckets) {
        int layerIdx = layerIndex(pass);
        Pass basePass = basePassForLayer(layerIdx);
        CompiledPassCache cache = LAYER_CACHES[layerIdx];
        long ver = engine().sectionsVersion();
        long paintRev = BakedPaintTextureCache.revision();
        boolean paintRefreshed = cache.paintTexRev != paintRev;
        boolean decalRefreshed = cache.dynamicDecalMaterials.length > 0
                && (StandardGeometry.refreshDynamicDecals(cache.dynamicDecalMaterials, basePass)
                || cache.dynamicTexRev != StandardGeometry.dynamicTextureRevision());
        if (cache.sectionsVersion == ver && !decalRefreshed && !paintRefreshed) {
            return cache;
        }
        cache.sectionsVersion = ver;
        cache.paintTexRev = paintRev;
        cache.eligible = true;

        if (groupBuckets.isEmpty()) {
            if (!cache.liveGroups.isEmpty() || !cache.bucketMap.isEmpty()) {
                cache.disposeBuckets();
            }
            cache.dynamicTexRev = StandardGeometry.dynamicTextureRevision();
            return cache;
        }

        // 1. Remove departed, replaced, decal-invalidated, or paint-invalidated groups in O(liveGroups)
        if (!cache.liveGroups.isEmpty()) {
            var it = cache.liveGroups.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                StandardGeometry.GroupBucketCache gbc = groupBuckets.get(e.getKey());
                GroupContribution gc = e.getValue();
                if (gbc == null || gbc.section != gc.section || gbc.entriesForLayer(layerIdx).length == 0
                        || (decalRefreshed && gc.hasDecal)
                        || (paintRefreshed && gc.hasPaint)) {
                    removeContribution(cache, gc);
                    it.remove();
                }
            }
        }

        // 2. Add ONLY new or modified groups (O(delta)!)
        Set<String> newDecals = null;
        for (var e : groupBuckets.entrySet()) {
            Long boxedId = e.getKey();
            if (cache.liveGroups.containsKey(boxedId)) continue;
            StandardGeometry.GroupBucketCache gbc = e.getValue();
            if (gbc.entriesForLayer(layerIdx).length == 0) continue;
            if (newDecals == null) newDecals = new LinkedHashSet<>();
            GroupContribution gc = addContribution(cache, layerIdx, basePass, gbc, newDecals);
            if (gc != null) {
                cache.liveGroups.put(boxedId, gc);
            }
        }

        // 3. Prune completely empty buckets (rare, e.g. last decal unloaded)
        if (!cache.bucketMap.isEmpty()) {
            var bit = cache.bucketMap.entrySet().iterator();
            while (bit.hasNext()) {
                RenderTypeBucket b = bit.next().getValue();
                if (b.liveGroupCount <= 0) {
                    b.disposeGpu();
                    bit.remove();
                    cache.bucketsArrayDirty = true;
                }
            }
        }
        if (cache.bucketsArrayDirty) {
            cache.buckets = cache.bucketMap.values().toArray(RenderTypeBucket[]::new);
            cache.bucketsArrayDirty = false;
        }

        // 4. Maintain dynamic decal material list only when decal groups changed
        if (decalRefreshed || (newDecals != null && !newDecals.isEmpty())) {
            Set<String> allDecals = new LinkedHashSet<>();
            for (var e : cache.liveGroups.entrySet()) {
                if (!e.getValue().hasDecal) continue;
                var gbc = groupBuckets.get(e.getKey());
                if (gbc == null) continue;
                var arr = gbc.entriesForLayer(layerIdx);
                for (int i = 0; i < arr.length; i++) {
                    String m = arr[i].mesh().material();
                    if (m.startsWith("decal:")) allDecals.add(m);
                }
            }
            cache.dynamicDecalMaterials = allDecals.isEmpty() ? new String[0] : allDecals.toArray(String[]::new);
        }
        cache.dynamicTexRev = StandardGeometry.dynamicTextureRevision();
        return cache;
    }

    /**
     * Renders the entire pass via Stage-3 GPU Compute Frustum-Culled True-Instanced MDI + GPU 3D LightVolume.
     * Returns {@code false} to fall back cleanly to {@code drawVanilla} only if GL 4.3+ / compute shader or
     * patched Iris shader uniforms are unavailable, or if a group in this pass has CPU-deformed vertices.
     */
    static boolean draw(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera,
                        Matrix4f modelView, Matrix4f projection, WorldLightVolume volume,
                        Map<Long, StandardGeometry.GroupBucketCache> groupBuckets, float[] frustumPlanes, boolean hasFrustum) {
        if (!GL.getCapabilities().OpenGL43) return false;
        if (groupBuckets.isEmpty()) return true;
        if (engine().ownership().hasExternalAssignments()) return false;
        if (!ensureCullProgram()) return false;

        String packKey = ClientRenderState.pack;
        long patchGen = dev.hexie.renderer.iris.IrisInstancedPatcher.generation();
        if (!packKey.equals(lastPackKey) || patchGen != lastPatchGen) {
            PROG_LOCS.clear();
            lastPackKey = packKey;
            lastPatchGen = patchGen;
        }

        boolean shadow = pass.name().startsWith("SHADOW_");
        CompiledPassCache cache = ensurePassCache(pass, groupBuckets);
        if (!cache.eligible) return false;
        if (cache.buckets.length == 0) return true;

        var deformed = scene.deformed();
        int submittedEntries = cache.totalEntries;
        if (!deformed.isEmpty()) {
            for (Long defId : deformed.keySet()) {
                var contribution = cache.liveGroups.get(defId);
                if (contribution != null) submittedEntries -= contribution.entryCount;
            }
        }

        // Verify once per (new RenderType, shaderpack, patchGen) separately for Main vs Shadow Iris shaders
        boolean needVerify = shadow
                ? (!packKey.equals(cache.verifiedShadowPackKey) || patchGen != cache.verifiedShadowPatchGen)
                : (!packKey.equals(cache.verifiedMainPackKey) || patchGen != cache.verifiedMainPatchGen);
        if (needVerify) {
            boolean allPatched = true;
            for (int bi = 0; bi < cache.buckets.length; bi++) {
                RenderTypeBucket bucket = cache.buckets[bi];
                if (bucket.livePartCount <= 0) continue;
                bucket.type.setupRenderState();
                try {
                    ShaderInstance shader = RenderSystem.getShader();
                    if (shader != null && getProgLocs(shader.getId()).locInstanced < 0) {
                        allPatched = false;
                        break;
                    }
                } finally {
                    bucket.type.clearRenderState();
                }
            }
            if (shadow) {
                cache.verifiedShadowPackKey = packKey;
                cache.verifiedShadowPatchGen = patchGen;
                cache.verifiedShadowPatched = allPatched;
            } else {
                cache.verifiedMainPackKey = packKey;
                cache.verifiedMainPatchGen = patchGen;
                cache.verifiedMainPatched = allPatched;
            }
        }
        if (shadow ? !cache.verifiedShadowPatched : !cache.verifiedMainPatched) return false;

        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        double eyeX = eye.x(), eyeY = eye.y(), eyeZ = eye.z();
        ClientLevel world = Minecraft.getInstance().level;
        long frame = engine().route().frameId();

        if (lastGpuPollFrame != frame) {
            lastGpuPollFrame = frame;
            pollCompletedGpuQueries();
        }

        // Update GPU 3D LightVolume once per frame (incremental DataLayer sampling)
        if (lastVolUpdateFrame != frame && volume != null && world != null) {
            lastVolUpdateFrame = frame;
            long vStart = System.nanoTime();
            cachedVolTexId = volume.update(world, scene, eye);
            ClientRenderState.timings.volumeNs += System.nanoTime() - vStart;
        }

        boolean dsa = GL.getCapabilities().OpenGL45;
        if (cachedVolUnit < 0) {
            int maxUnits = glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS);
            cachedVolUnit = Math.max(8, Math.min(31, maxUnits - 1));
        }

        if (!shadow && cache.entityLightGroupCount > 0 && world != null) {
            if (world.effects().constantAmbientLight()) Lighting.setupNetherLevel();
            else Lighting.setupLevel();
        }

        var worldPoses = scene.world();
        Matrix4f activeProj = projection != null ? projection : RenderSystem.getProjectionMatrix();
        var window = Minecraft.getInstance().getWindow();
        boolean forceNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT;
        WorldLightVolume.Grid grid = volume != null ? volume.grid() : null;
        int volTexId = cachedVolTexId;

        int bucketLen = cache.buckets.length;
        if (activeBucketsScratch.length < bucketLen) {
            int n = Math.max(bucketLen, 16);
            activeBucketsScratch = new RenderTypeBucket[n];
            activeShadersScratch = new ShaderInstance[n];
            activeLocsScratch = new ProgLocs[n];
            activeArenasScratch = new IrisArena[n];
            activeStatesScratch = new ArenaUploadState[n];
            activeRingScratch = new int[n];
        }

        // Phase 1: Pack O(groups) poses into aligned float[] + bulk upload + dispatch ALL compute culling under ONE shader bind & ONE barrier!
        int activeCount = 0;
        boolean cullBound = false;
        int qSlot = -1;
        boolean qStarted = false;
        try {
            for (int bi = 0; bi < bucketLen; bi++) {
                RenderTypeBucket bucket = cache.buckets[bi];
                if (bucket.livePartCount <= 0) continue;
                if (bucket.shouldCompact()) {
                    bucket.compact();
                }

                ArrayList<CompiledGroup> groups = bucket.groups;
                int gCount = groups.size();
                if (gCount <= 0) continue;
                int groupFloats = gCount * 12;
                int groupBytes = gCount * INSTANCE_BYTES;
                float[] arr = ensureGroupPoseScratch(groupFloats);
                int activeGroups = 0;
                int off = 0;
                final float cullPad = shadow ? 4.0f : 2.5f;
                for (int gi = 0; gi < gCount; gi++) {
                    CompiledGroup cg = groups.get(gi);
                    if (cg == null) {
                        arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f;
                        off += 12;
                        continue;
                    }
                    Pose groupPose = worldPoses.get(cg.boxedGroupId);
                    if (groupPose == null || deformed.containsKey(cg.boxedGroupId)) {
                        arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f;
                        off += 12;
                        continue;
                    }
                    if (cg.cachedPose != groupPose) {
                        cg.cachedPose = groupPose;
                        double qx = groupPose.x(), qy = groupPose.y(), qz = groupPose.z();
                        if (qx != 0.0 || qy != 0.0 || qz != 0.0) {
                            double qw = groupPose.w();
                            double lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
                            if (lenSq > 1e-12 && Math.abs(lenSq - 1.0) > 1e-6) {
                                double inv = 1.0 / Math.sqrt(lenSq);
                                qx *= inv; qy *= inv; qz *= inv; qw *= inv;
                            }
                            double xx = qx * qx, yy = qy * qy, zz = qz * qz;
                            double xy = qx * qy, xz = qx * qz, yz = qy * qz;
                            double wx = qw * qx, wy = qw * qy, wz = qw * qz;
                            cg.r00 = (float) (1.0 - 2.0 * (yy + zz));
                            cg.r10 = (float) (2.0 * (xy + wz));
                            cg.r20 = (float) (2.0 * (xz - wy));
                            cg.r01 = (float) (2.0 * (xy - wz));
                            cg.r11 = (float) (1.0 - 2.0 * (xx + zz));
                            cg.r21 = (float) (2.0 * (yz + wx));
                            cg.r02 = (float) (2.0 * (xz + wy));
                            cg.r12 = (float) (2.0 * (yz - wx));
                            cg.r22 = (float) (1.0 - 2.0 * (xx + yy));
                        } else {
                            cg.r00 = 1f; cg.r10 = 0f; cg.r20 = 0f;
                            cg.r01 = 0f; cg.r11 = 1f; cg.r21 = 0f;
                            cg.r02 = 0f; cg.r12 = 0f; cg.r22 = 1f;
                        }
                        Vec gt = groupPose.translation();
                        cg.tx = gt.x();
                        cg.ty = gt.y();
                        cg.tz = gt.z();
                    }
                    float relX = (float) (cg.tx - eyeX);
                    float relY = (float) (cg.ty - eyeY);
                    float relZ = (float) (cg.tz - eyeZ);
                    if (cg.resolvedArena != null && hasFrustum && cg.hasGroupBounds) {
                        // Zero-allocation group sphere frustum check using already-cached rotation matrix!
                        float lx = cg.groupCenterX, ly = cg.groupCenterY, lz = cg.groupCenterZ;
                        float rcx = cg.r00 * lx + cg.r01 * ly + cg.r02 * lz + relX;
                        float rcy = cg.r10 * lx + cg.r11 * ly + cg.r12 * lz + relY;
                        float rcz = cg.r20 * lx + cg.r21 * ly + cg.r22 * lz + relZ;
                        boolean vis = shadow
                                ? StandardGeometry.sphereInShadowFrustum(frustumPlanes, rcx, rcy, rcz, cg.groupRadius + cullPad)
                                : StandardGeometry.sphereInFrustum(frustumPlanes, rcx, rcy, rcz, cg.groupRadius + cullPad);
                        if (!vis) {
                            arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f;
                            off += 12;
                            continue;
                        }
                    }
                    activeGroups++;
                    arr[off]      = cg.r00; arr[off + 1]  = cg.r10; arr[off + 2]  = cg.r20; arr[off + 3]  = relX;
                    arr[off + 4]  = cg.r01; arr[off + 5]  = cg.r11; arr[off + 6]  = cg.r21; arr[off + 7]  = relY;
                    arr[off + 8]  = cg.r02; arr[off + 9]  = cg.r12; arr[off + 10] = cg.r22; arr[off + 11] = relZ;
                    off += 12;
                }
                if (activeGroups == 0) continue;

                // Resolve shader & arena for this bucket (cheap RenderType setup/clear; cached in RenderType)
                ShaderInstance shader;
                ProgLocs locs;
                bucket.type.setupRenderState();
                try {
                    shader = RenderSystem.getShader();
                    if (shader == null) continue;
                    locs = getProgLocs(shader.getId());
                    if (locs.locInstanced < 0) continue;
                } finally {
                    bucket.type.clearRenderState();
                }

                VertexFormat fmt = shader.getVertexFormat();
                IrisArena arena = ARENAS.computeIfAbsent(fmt, f -> new IrisArena(f, dsa));
                ArenaUploadState state = bucket.syncGpu(arena, dsa);
                if (state.uploadedPartCount <= 0 || state.modelCount <= 0) continue;

                BucketGpuState gpu = state.gpu;
                int ring = gpu.ringCursor;
                gpu.ringCursor = (ring + 1) % RING_SLOTS;
                int gPoseBufId = gpu.groupPoseSsbo[ring];
                int cmdBufId = gpu.activeCmdSsbo[ring];
                int outInstBufId = gpu.visibleInstVbo[ring];
                int cmdBytes = state.modelCount * CMD_BYTES;

                if (!qStarted) {
                    qSlot = acquireGpuQuerySlot(frame);
                    if (qSlot >= 0) {
                        glQueryCounter(gpuStartQ[qSlot], GL_TIMESTAMP);
                        qStarted = true;
                    }
                }

                // Single bulk memcpy into direct ByteBuffer + DMA upload + GPU template copy
                ByteBuffer gBuf = ensureGroupPoseBuf(groupBytes);
                groupPoseFloatView.clear();
                groupPoseFloatView.put(arr, 0, groupFloats);
                gBuf.position(0).limit(groupBytes);
                uploadSubData(dsa, gPoseBufId, gBuf, groupBytes);
                copyBuffer(dsa, gpu.templateCmdSsbo, cmdBufId, cmdBytes);

                if (!cullBound) {
                    GlStateManager._glUseProgram(cullProgram);
                    if (locCullHasFrustum >= 0) glUniform1i(locCullHasFrustum, hasFrustum ? 1 : 0);
                    if (locCullShadow >= 0) glUniform1i(locCullShadow, shadow ? 1 : 0);
                    if (locCullPlanes >= 0 && hasFrustum) glUniform4fv(locCullPlanes, frustumPlanes);
                    cullBound = true;
                }
                if (locCullPartCount >= 0) glUniform1ui(locCullPartCount, state.uploadedPartCount);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, gpu.partSsbo);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, gPoseBufId);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, cmdBufId);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, outInstBufId);
                glDispatchCompute((state.uploadedPartCount + 63) >>> 6, 1, 1);

                activeBucketsScratch[activeCount] = bucket;
                activeShadersScratch[activeCount] = shader;
                activeLocsScratch[activeCount] = locs;
                activeArenasScratch[activeCount] = arena;
                activeStatesScratch[activeCount] = state;
                activeRingScratch[activeCount] = ring;
                activeCount++;
            }

            if (cullBound) {
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, 0);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, 0);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, 0);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, 0);
                GlStateManager._glUseProgram(0);
            }
            if (activeCount == 0) {
                engine().ownership().recordFastHexieSubmitted(submittedEntries);
                return true;
            }

            // ONE single barrier covers ALL compute dispatches across all buckets in this pass!
            glMemoryBarrier(GL_COMMAND_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);

            // Bind 3D LightVolume texture ONCE per pass instead of per bucket!
            boolean boundVol = false;
            int prevActiveTex = GlStateManager._getActiveTexture();
            if (volTexId != 0 && grid != null) {
                glActiveTexture(GL_TEXTURE0 + cachedVolUnit);
                glBindTexture(GL_TEXTURE_3D, volTexId);
                glBindSampler(cachedVolUnit, 0);
                glActiveTexture(prevActiveTex);
                boundVol = true;
            }

            // Phase 2: Execute all buckets' hardware-instanced MDI draws back-to-back with zero compute bubbles!
            try {
                float volOrigX = boundVol ? (float) (grid.x() - eyeX) : 0f;
                float volOrigY = boundVol ? (float) (grid.y() - eyeY) : 0f;
                float volOrigZ = boundVol ? (float) (grid.z() - eyeZ) : 0f;
                float volW = boundVol ? grid.width() : 0f;
                float volH = boundVol ? grid.height() : 0f;
                float volD = boundVol ? grid.depth() : 0f;

                for (int ai = 0; ai < activeCount; ai++) {
                    RenderTypeBucket bucket = activeBucketsScratch[ai];
                    ShaderInstance shader = activeShadersScratch[ai];
                    ProgLocs locs = activeLocsScratch[ai];
                    IrisArena arena = activeArenasScratch[ai];
                    ArenaUploadState state = activeStatesScratch[ai];
                    int ring = activeRingScratch[ai];
                    BucketGpuState gpu = state.gpu;

                    bucket.type.setupRenderState();
                    if (forceNoCull) RenderSystem.disableCull();
                    try {
                        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, activeProj, window);
                        Uniform rawChunkOffset = shader.CHUNK_OFFSET;
                        if (rawChunkOffset != null && rawChunkOffset.getLocation() >= 0) {
                            rawChunkOffset.set(0f, 0f, 0f);
                        }
                        shader.apply();
                        try {
                            glUniform1i(locs.locInstanced, 1);
                            if (locs.locLightVol >= 0 && boundVol) {
                                glUniform1i(locs.locLightVol, cachedVolUnit);
                                if (locs.locVolOrigin >= 0) glUniform3f(locs.locVolOrigin, volOrigX, volOrigY, volOrigZ);
                                if (locs.locVolSize >= 0) glUniform3f(locs.locVolSize, volW, volH, volD);
                            } else if (locs.locVolSize >= 0) {
                                glUniform3f(locs.locVolSize, 0f, 0f, 0f);
                            }

                            arena.bindVao(gpu.visibleInstVbo[ring], 0);
                            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, gpu.activeCmdSsbo[ring]);
                            glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, state.modelCount, CMD_BYTES);
                            ClientRenderState.timings.mdiCommands += state.modelCount;
                            ClientRenderState.timings.mdiBuckets++;
                        } finally {
                            glUniform1i(locs.locInstanced, 0);
                            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
                            VertexBuffer.unbind();
                            shader.clear();
                        }
                    } finally {
                        bucket.type.clearRenderState();
                        if (shadow) RenderSystem.disableCull();
                        else if (forceNoCull) RenderSystem.enableCull();
                    }
                }
            } finally {
                if (boundVol) {
                    glActiveTexture(GL_TEXTURE0 + cachedVolUnit);
                    glBindTexture(GL_TEXTURE_3D, 0);
                    glBindSampler(cachedVolUnit, 0);
                    glActiveTexture(prevActiveTex);
                }
            }
        } finally {
            for (int ai = 0; ai < activeCount; ai++) {
                activeBucketsScratch[ai] = null;
                activeShadersScratch[ai] = null;
                activeLocsScratch[ai] = null;
                activeArenasScratch[ai] = null;
                activeStatesScratch[ai] = null;
            }
            if (qStarted) {
                glQueryCounter(gpuEndQ[qSlot], GL_TIMESTAMP);
                gpuPending[qSlot] = true;
            }
        }

        engine().ownership().recordFastHexieSubmitted(submittedEntries);
        return true;
    }

    private static int createStaticBuffer(boolean dsa, ByteBuffer data, int bytes) {
        int prevLimit = data.limit();
        data.position(0).limit(bytes);
        int id;
        try {
            if (dsa) {
                id = glCreateBuffers();
                glNamedBufferData(id, data, GL_STATIC_DRAW);
            } else {
                int prev = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
                id = glGenBuffers();
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, id);
                glBufferData(GL_SHADER_STORAGE_BUFFER, data, GL_STATIC_DRAW);
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, prev);
            }
        } finally {
            data.limit(prevLimit);
        }
        return id;
    }

    private static int createEmptyBuffer(boolean dsa, long bytes, int usage) {
        int id;
        if (dsa) {
            id = glCreateBuffers();
            glNamedBufferData(id, bytes, usage);
        } else {
            int prev = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
            id = glGenBuffers();
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, id);
            glBufferData(GL_SHADER_STORAGE_BUFFER, bytes, usage);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, prev);
        }
        return id;
    }

    private static void reallocEmptyBuffer(boolean dsa, int id, long bytes, int usage) {
        if (dsa) {
            glNamedBufferData(id, bytes, usage);
        } else {
            int prev = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, id);
            glBufferData(GL_SHADER_STORAGE_BUFFER, bytes, usage);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, prev);
        }
    }

    private static void uploadSubData(boolean dsa, int bufId, ByteBuffer data, int bytes) {
        uploadSubDataAt(dsa, bufId, 0L, data, bytes);
    }

    private static void uploadSubDataAt(boolean dsa, int bufId, long byteOffset, ByteBuffer data, int bytes) {
        int prevLimit = data.limit();
        data.position(0).limit(bytes);
        try {
            if (dsa) {
                glNamedBufferSubData(bufId, byteOffset, data);
            } else {
                int prev = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, bufId);
                glBufferSubData(GL_SHADER_STORAGE_BUFFER, byteOffset, data);
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, prev);
            }
        } finally {
            data.limit(prevLimit);
        }
    }

    private static void copyBuffer(boolean dsa, int srcId, int dstId, long bytes) {
        if (dsa) {
            glCopyNamedBufferSubData(srcId, dstId, 0L, 0L, bytes);
        } else {
            int prevRead = glGetInteger(GL_COPY_READ_BUFFER_BINDING);
            int prevWrite = glGetInteger(GL_COPY_WRITE_BUFFER_BINDING);
            glBindBuffer(GL_COPY_READ_BUFFER, srcId);
            glBindBuffer(GL_COPY_WRITE_BUFFER, dstId);
            glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, 0L, 0L, bytes);
            glBindBuffer(GL_COPY_READ_BUFFER, prevRead);
            glBindBuffer(GL_COPY_WRITE_BUFFER, prevWrite);
        }
    }

    private static ProgLocs getProgLocs(int prog) {
        ProgLocs locs = PROG_LOCS.get(prog);
        if (locs == null) {
            int locInst = glGetUniformLocation(prog, "hexie_Instanced");
            int locVol = locInst >= 0 ? glGetUniformLocation(prog, "hexie_LightVol") : -1;
            int locOrg = locInst >= 0 ? glGetUniformLocation(prog, "hexie_VolOrigin") : -1;
            int locSz = locInst >= 0 ? glGetUniformLocation(prog, "hexie_VolSize") : -1;
            locs = new ProgLocs(locInst, locVol, locOrg, locSz);
            PROG_LOCS.put(prog, locs);
        }
        return locs;
    }

    private static byte packSignedByte(float v) {
        int i = Math.round(Math.clamp(v, -1f, 1f) * 127f);
        return (byte) i;
    }

    private static ByteBuffer ensurePackBuf(int bytes) {
        if (packBuf == null || packBuf.capacity() < bytes) {
            if (packBuf != null) MemoryUtil.memFree(packBuf);
            packBuf = MemoryUtil.memAlloc(Math.max(bytes, 65536)).order(ByteOrder.nativeOrder());
        }
        packBuf.clear().limit(bytes);
        return packBuf;
    }

    private static float[] ensureGroupPoseScratch(int floats) {
        if (groupPoseScratch.length < floats) {
            groupPoseScratch = new float[Math.max(floats, Math.max(8192, groupPoseScratch.length * 2))];
        }
        return groupPoseScratch;
    }

    private static ByteBuffer ensureGroupPoseBuf(int bytes) {
        if (groupPoseBuf == null || groupPoseBuf.capacity() < bytes) {
            if (groupPoseBuf != null) MemoryUtil.memFree(groupPoseBuf);
            groupPoseBuf = MemoryUtil.memAlloc(Math.max(bytes, 32768)).order(ByteOrder.nativeOrder());
            groupPoseFloatView = groupPoseBuf.asFloatBuffer();
        }
        groupPoseBuf.clear().limit(bytes);
        return groupPoseBuf;
    }
}
