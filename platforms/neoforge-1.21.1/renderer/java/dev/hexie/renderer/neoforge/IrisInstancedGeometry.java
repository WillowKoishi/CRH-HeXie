package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.iris.IrisInstancedPatcher;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.ViewPassOwnership.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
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
 *   <li>Keeps base SSBO strides tight ({@code INSTANCE_BYTES = 48B}, {@code GROUP_POSE_BYTES = 48B},
 *       {@code PART_BYTES = 80B}) and allocates/binds the compact 64B ({@link InstanceStyle#STD430_BYTES})
 *       auxiliary style SSBO ({@link IrisInstancedPatcher#STYLE_SSBO_BINDING}) + MDI-safe {@code loc 15}
 *       sequential style-index attribute ONLY for styled buckets (supporting Iris PIS/marquee UV animation,
 *       per-instance tint, emissive, and block/sky light overrides).</li>
 *   <li>Eliminates per-frame {@code Long} boxing and caches {@code maxAbsScale()}, {@code flipsWinding()},
 *       and {@code customLinear} per group.</li>
 *   <li>Routes negative-determinant mirrored transforms into dedicated mirrored-winding buckets drawn with
 *       {@code glFrontFace(GL_CW)} so {@code gl_FrontFacing} and backface culling remain accurate without
 *       disabling culling for the whole atlas.</li>
 *   <li>Links and prewarms its GL 4.3 compute shaders via {@link ShaderBinaryCache} with zero VRAM
 *       allocation during startup {@link #prewarm()}.</li>
 * </ul>
 */
final class IrisInstancedGeometry {
    private static final int INSTANCE_BYTES = 48;                  // 3 x vec4 (mat3 linear + vec3 camRelOffset)
    private static final int GROUP_POSE_FLOATS = 16;               // 4 x vec4: 3x3 linear + localTx/y/z + (cellX,cellY,cellZ,activeFlag)
    private static final int GROUP_POSE_BYTES = 64;                // 64B GroupLinearPose (48B) + GroupCell (16B) camera-decoupled ABI
    private static final double CELL_SIZE = 256.0;
    private static final double INV_CELL_SIZE = 1.0 / CELL_SIZE;
    private static final int PART_BYTES = 80;                      // 4 x vec4 + 1 x uvec4 (std430)
    private static final int STYLE_BYTES = InstanceStyle.STD430_BYTES; // 64B: 4 x vec4 (std430), styled buckets ONLY
    private static final int STYLE_FLOATS = InstanceStyle.STD430_FLOATS; // 16 floats
    private static final int CMD_BYTES = 20;                       // DrawElementsIndirectCommand (5 x uint32)
    private static final int RING_SLOTS = 8;                       // 8-deep ring: 4 full frames in flight even with Shadow + Main!
    private static final int GPU_QUERY_SLOTS = 32;

    static final String CULL_COMPUTE_SHADER = """
            #version 430 core
            layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

            struct PartRecord {
                vec4 l0;     // local linear col0, localTx
                vec4 l1;     // local linear col1, localTy
                vec4 l2;     // local linear col2, localTz
                vec4 sphere; // model-space bounding sphere (cx, cy, cz, radius)
                uvec4 meta;  // x = groupIdx, y = modelIdx, z = 0, w = 0
            };

            struct GroupPoseData {
                vec4 g0;     // group linear col0, localTx (relative to cell * 256)
                vec4 g1;     // group linear col1, localTy
                vec4 g2;     // group linear col2, localTz
                vec4 g3;     // cellX, cellY, cellZ, activeFlag (0.0 => absent/culled group)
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
            uniform int  u_WindingSign;
            uniform vec4 u_Planes[6];
            uniform vec3 u_EyeCell;
            uniform vec3 u_EyeLocal;

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= u_PartCount) return;

                PartRecord p = parts[idx];
                GroupPoseData g = groups[p.meta.x];
                if (g.g3.w < 0.5) return;

                mat3 G = mat3(g.g0.xyz, g.g1.xyz, g.g2.xyz);
                if (u_WindingSign != 0) {
                    float gDet = dot(G[0], cross(G[1], G[2]));
                    if ((u_WindingSign > 0) ? (gDet < 0.0) : (gDet >= 0.0)) return;
                }
                vec3 gt = (g.g3.xyz - u_EyeCell) * 256.0 + (vec3(g.g0.w, g.g1.w, g.g2.w) - u_EyeLocal);
                mat3 L = mat3(p.l0.xyz, p.l1.xyz, p.l2.xyz);
                vec3 lt = vec3(p.l0.w, p.l1.w, p.l2.w);

                mat3 R = G * L;
                vec3 o = G * lt + gt;

                if (u_HasFrustum != 0) {
                    float r00 = dot(R[0], R[0]);
                    float r11 = dot(R[1], R[1]);
                    float r22 = dot(R[2], R[2]);
                    float r01 = abs(dot(R[0], R[1]));
                    float r02 = abs(dot(R[0], R[2]));
                    float r12 = abs(dot(R[1], R[2]));
                    float maxScale = sqrt(max(0.0, max(r00 + r01 + r02, max(r11 + r01 + r12, r22 + r02 + r12))));
                    vec3 center = R * p.sphere.xyz + o;
                    float radius = p.sphere.w * max(1.0, maxScale) + (u_Shadow != 0 ? 4.0 : 2.5);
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

    static final String CULL_STYLED_COMPUTE_SHADER = """
            #version 430 core
            layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

            struct PartRecord {
                vec4 l0;
                vec4 l1;
                vec4 l2;
                vec4 sphere;
                uvec4 meta;
            };

            struct GroupPoseData {
                vec4 g0;
                vec4 g1;
                vec4 g2;
                vec4 g3;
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

            struct InstanceStyleData {
                vec4 s0; // tintR, tintG, tintB, tintA
                vec4 s1; // uvOffU, uvOffV, uvScaleU, uvScaleV
                vec4 s2; // emissive, blockLightNormOrNeg1, skyLightNormOrNeg1, cutoutAlphaThresholdOrNeg1
                vec4 s3; // shaderParam0..3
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
            layout(std430, binding = 4) readonly buffer PartStylesBuf {
                InstanceStyleData partStyles[];
            };
            layout(std430, binding = 5) readonly buffer GroupStylesBuf {
                InstanceStyleData groupStyles[];
            };
            layout(std430, binding = 6) writeonly buffer OutStyleBuf {
                InstanceStyleData outStyle[];
            };

            uniform uint u_PartCount;
            uniform int  u_HasFrustum;
            uniform int  u_Shadow;
            uniform int  u_WindingSign;
            uniform vec4 u_Planes[6];
            uniform vec3 u_EyeCell;
            uniform vec3 u_EyeLocal;

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= u_PartCount) return;

                PartRecord p = parts[idx];
                uint groupIdx = p.meta.x;
                GroupPoseData g = groups[groupIdx];
                if (g.g3.w < 0.5) return;

                mat3 G = mat3(g.g0.xyz, g.g1.xyz, g.g2.xyz);
                if (u_WindingSign != 0) {
                    float gDet = dot(G[0], cross(G[1], G[2]));
                    if ((u_WindingSign > 0) ? (gDet < 0.0) : (gDet >= 0.0)) return;
                }
                vec3 gt = (g.g3.xyz - u_EyeCell) * 256.0 + (vec3(g.g0.w, g.g1.w, g.g2.w) - u_EyeLocal);
                mat3 L = mat3(p.l0.xyz, p.l1.xyz, p.l2.xyz);
                vec3 lt = vec3(p.l0.w, p.l1.w, p.l2.w);

                mat3 R = G * L;
                vec3 o = G * lt + gt;

                if (u_HasFrustum != 0) {
                    float r00 = dot(R[0], R[0]);
                    float r11 = dot(R[1], R[1]);
                    float r22 = dot(R[2], R[2]);
                    float r01 = abs(dot(R[0], R[1]));
                    float r02 = abs(dot(R[0], R[2]));
                    float r12 = abs(dot(R[1], R[2]));
                    float maxScale = sqrt(max(0.0, max(r00 + r01 + r02, max(r11 + r01 + r12, r22 + r02 + r12))));
                    vec3 center = R * p.sphere.xyz + o;
                    float radius = p.sphere.w * max(1.0, maxScale) + (u_Shadow != 0 ? 4.0 : 2.5);
                    if (dot(u_Planes[0].xyz, center) + u_Planes[0].w < -radius) return;
                    if (dot(u_Planes[1].xyz, center) + u_Planes[1].w < -radius) return;
                    if (dot(u_Planes[2].xyz, center) + u_Planes[2].w < -radius) return;
                    if (dot(u_Planes[3].xyz, center) + u_Planes[3].w < -radius) return;
                    if (u_Shadow == 0) {
                        if (dot(u_Planes[4].xyz, center) + u_Planes[4].w < -radius) return;
                    }
                    if (dot(u_Planes[5].xyz, center) + u_Planes[5].w < -radius) return;
                }

                InstanceStyleData gs = groupStyles[groupIdx];
                InstanceStyleData ps = partStyles[idx];

                vec4 cs0 = gs.s0 * ps.s0;
                vec4 cs1 = vec4(gs.s1.xy + ps.s1.xy * gs.s1.zw, gs.s1.zw * ps.s1.zw);
                vec4 cs2 = vec4(
                    max(gs.s2.x, ps.s2.x),
                    ps.s2.y >= 0.0 ? ps.s2.y : gs.s2.y,
                    ps.s2.z >= 0.0 ? ps.s2.z : gs.s2.z,
                    ps.s2.w >= 0.0 ? ps.s2.w : gs.s2.w
                );
                vec4 cs3 = vec4(
                    ps.s3.x != 0.0 ? ps.s3.x : gs.s3.x,
                    ps.s3.y != 0.0 ? ps.s3.y : gs.s3.y,
                    ps.s3.z != 0.0 ? ps.s3.z : gs.s3.z,
                    ps.s3.w != 0.0 ? ps.s3.w : gs.s3.w
                );

                uint modelIdx = p.meta.y;
                uint slot = cmds[modelIdx].baseInstance + atomicAdd(cmds[modelIdx].instanceCount, 1u);
                outInst[slot].c0 = vec4(R[0], o.x);
                outInst[slot].c1 = vec4(R[1], o.y);
                outInst[slot].c2 = vec4(R[2], o.z);
                outStyle[slot].s0 = cs0;
                outStyle[slot].s1 = cs1;
                outStyle[slot].s2 = cs2;
                outStyle[slot].s3 = cs3;
            }
            """;

    private record BucketKey(RenderType type, boolean mirrored, boolean styled, boolean fixedBucket) {}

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
        final Map<IrisSlotContentKey, SharedSlot> slotsByContent = new HashMap<>(1024);
        final Map<CompiledMesh, Map<Integer, SharedSlot>> slots = new IdentityHashMap<>(1024);
        int vao;
        int boundVboGen = -1;
        int boundIboGen = -1;
        int boundStyleIdxGen = -1;
        boolean styleIdxEnabled;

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
            int uvMode = remapWhiteUv ? (glassBounds != null ? 2 : 1) : 0;
            IrisSlotContentKey contentKey = lod.contentKey != null
                    ? new IrisSlotContentKey(lod.contentKey.h1(), lod.contentKey.h2(), uvMode)
                    : null;
            if (contentKey != null) {
                SharedSlot contentHit = slotsByContent.get(contentKey);
                if (contentHit != null) {
                    byStart.put(sub.start(), contentHit);
                    return contentHit;
                }
            }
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
            if (contentKey != null) {
                slotsByContent.put(contentKey, slot);
            }
            byStart.put(sub.start(), slot);
            return slot;
        }

        void bindVao(int instVbo, int instByteOffset, boolean enableStyleIdx, int styleIdxVbo, int styleIdxGen) {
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
            if (enableStyleIdx && styleIdxVbo != 0) {
                if (!styleIdxEnabled) {
                    glEnableVertexAttribArray(15);
                    glVertexAttribDivisor(15, 1);
                    styleIdxEnabled = true;
                }
                if (boundStyleIdxGen != styleIdxGen) {
                    glBindBuffer(GL_ARRAY_BUFFER, styleIdxVbo);
                    glVertexAttribIPointer(15, 1, GL_UNSIGNED_INT, Integer.BYTES, 0L);
                    boundStyleIdxGen = styleIdxGen;
                }
            } else if (styleIdxEnabled) {
                glDisableVertexAttribArray(15);
                styleIdxEnabled = false;
            }
            glBindBuffer(GL_ARRAY_BUFFER, 0);
        }

        void dispose() {
            if (vao != 0) {
                glDeleteVertexArrays(vao);
                vao = 0;
            }
            boundVboGen = -1;
            boundIboGen = -1;
            boundStyleIdxGen = -1;
            styleIdxEnabled = false;
            slots.clear();
            slotsByContent.clear();
            vboArena.dispose();
            iboArena.dispose();
        }
    }

    private record IrisSlotContentKey(long h1, long h2, int uvMode) {}

    /** Pre-compiled static group (e.g. 1 carriage's rigid parts in a single RenderType/winding/style bucket). */
    private static final class CompiledGroup {
        final long groupId;
        final Long boxedGroupId;
        final boolean fixedWorld;
        final CompiledMesh[] compiled;
        final RendererBackend.Submesh[] submeshes;
        final Pose[] localPoses;
        final InstanceStyle[] partStyles;
        final boolean[] localLinearNonIdentity;
        final float[] localTx, localTy, localTz;
        final int count;

        IrisArena resolvedArena;
        SharedSlot[] slots;
        float groupCenterX, groupCenterY, groupCenterZ, groupRadius;
        boolean hasGroupBounds;

        // Cached world affine transform keyed by Pose identity + linear fields (shared across Shadow + Main!)
        Pose cachedPose;
        double qx = Double.NaN, qy, qz, qw;
        double sx = 1.0, sy = 1.0, sz = 1.0;
        Pose.Matrix3 cachedCustomLinear;
        float r00 = 1f, r10, r20, r01, r11 = 1f, r21, r02, r12, r22 = 1f;
        float cachedMaxAbsScale = 1f;
        boolean cachedFlipsWinding;
        double tx, ty, tz;
        float groupCellX, groupCellY, groupCellZ;
        float groupLocalTx, groupLocalTy, groupLocalTz;
        int bucketSlot = -1;

        CompiledGroup(Long boxedGroupId, boolean fixedWorld, List<StandardGeometry.PassEntry> items,
                      List<CompiledMesh> resolvedCompiled, List<InstanceStyle> resolvedStyles) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.fixedWorld = fixedWorld;
            int n = items.size();
            this.count = n;
            this.compiled = new CompiledMesh[n];
            this.submeshes = new RendererBackend.Submesh[n];
            this.localPoses = new Pose[n];
            this.partStyles = new InstanceStyle[n];
            this.localLinearNonIdentity = new boolean[n];
            this.localTx = new float[n];
            this.localTy = new float[n];
            this.localTz = new float[n];
            for (int i = 0; i < n; i++) {
                var pe = items.get(i);
                this.compiled[i] = resolvedCompiled.get(i);
                this.submeshes[i] = pe.mesh();
                Pose lp = pe.localPose();
                this.localPoses[i] = lp;
                InstanceStyle st = resolvedStyles.get(i);
                this.partStyles[i] = st != null ? st : InstanceStyle.DEFAULT;
                this.localLinearNonIdentity[i] = lp != Pose.IDENTITY && !lp.isLinearIdentity();
                Vec t = lp.translation();
                this.localTx[i] = (float) t.x();
                this.localTy[i] = (float) t.y();
                this.localTz[i] = (float) t.z();
            }
        }

        private CompiledGroup(Long boxedGroupId, boolean fixedWorld, CompiledMesh[] compiled, RendererBackend.Submesh[] submeshes,
                              Pose[] localPoses, InstanceStyle[] partStyles, boolean[] localLinearNonIdentity,
                              float[] localTx, float[] localTy, float[] localTz) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.fixedWorld = fixedWorld;
            this.count = compiled.length;
            this.compiled = compiled;
            this.submeshes = submeshes;
            this.localPoses = localPoses;
            this.partStyles = partStyles;
            this.localLinearNonIdentity = localLinearNonIdentity;
            this.localTx = localTx;
            this.localTy = localTy;
            this.localTz = localTz;
        }

        static CompiledGroup merge(CompiledGroup a, CompiledGroup b) {
            int n = a.count + b.count;
            CompiledMesh[] c = new CompiledMesh[n];
            RendererBackend.Submesh[] s = new RendererBackend.Submesh[n];
            Pose[] lp = new Pose[n];
            InstanceStyle[] ps = new InstanceStyle[n];
            boolean[] lin = new boolean[n];
            float[] lx = new float[n], ly = new float[n], lz = new float[n];
            System.arraycopy(a.compiled, 0, c, 0, a.count);
            System.arraycopy(b.compiled, 0, c, a.count, b.count);
            System.arraycopy(a.submeshes, 0, s, 0, a.count);
            System.arraycopy(b.submeshes, 0, s, a.count, b.count);
            System.arraycopy(a.localPoses, 0, lp, 0, a.count);
            System.arraycopy(b.localPoses, 0, lp, a.count, b.count);
            System.arraycopy(a.partStyles, 0, ps, 0, a.count);
            System.arraycopy(b.partStyles, 0, ps, a.count, b.count);
            System.arraycopy(a.localLinearNonIdentity, 0, lin, 0, a.count);
            System.arraycopy(b.localLinearNonIdentity, 0, lin, a.count, b.count);
            System.arraycopy(a.localTx, 0, lx, 0, a.count);
            System.arraycopy(b.localTx, 0, lx, a.count, b.count);
            System.arraycopy(a.localTy, 0, ly, 0, a.count);
            System.arraycopy(b.localTy, 0, ly, a.count, b.count);
            System.arraycopy(a.localTz, 0, lz, 0, a.count);
            System.arraycopy(b.localTz, 0, lz, a.count, b.count);
            return new CompiledGroup(a.boxedGroupId, a.fixedWorld && b.fixedWorld, c, s, lp, ps, lin, lx, ly, lz);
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
                if (!localLinearNonIdentity[i]) {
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
                    float r = s.radius * (float) Math.max(1.0, lp.maxAbsScale());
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

    /** Reusable GL buffer set per (Pass, BucketKey) so sectionsVersion updates NEVER delete/stall active ring buffers. */
    private static final class BucketGpuState {
        int partSsbo;
        long partCap;
        int partStyleSsbo;
        long partStyleCap;
        int templateCmdSsbo;
        long cmdCap;
        final int[] groupPoseSsbo = new int[RING_SLOTS];
        long groupPoseCap;
        final int[] groupStyleSsbo = new int[RING_SLOTS];
        long groupStyleCap;
        final int[] activeCmdSsbo = new int[RING_SLOTS];
        long activeCmdCap;
        final int[] visibleInstVbo = new int[RING_SLOTS];
        long visibleInstCap;
        final int[] visibleStyleSsbo = new int[RING_SLOTS];
        long visibleStyleCap;
        int ringCursor;

        void ensureStaticData(boolean dsa, int kind, ByteBuffer data, int bytes) {
            // kind: 0 = partSsbo, 1 = templateCmdSsbo, 2 = partStyleSsbo
            int id = kind == 0 ? partSsbo : (kind == 1 ? templateCmdSsbo : partStyleSsbo);
            long cap = kind == 0 ? partCap : (kind == 1 ? cmdCap : partStyleCap);
            if (id != 0 && cap >= bytes) {
                // Orphan before offset-0 overwrite so in-flight GPU compute/copy reads never stall the driver
                reallocEmptyBuffer(dsa, id, cap, GL_DYNAMIC_DRAW);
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
            if (kind == 0) {
                partSsbo = id;
                partCap = alloc;
            } else if (kind == 1) {
                templateCmdSsbo = id;
                cmdCap = alloc;
            } else {
                partStyleSsbo = id;
                partStyleCap = alloc;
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

        void appendPartStyleData(boolean dsa, long byteOffset, ByteBuffer data, int bytes) {
            long totalNeeded = byteOffset + bytes;
            if (partStyleSsbo != 0 && partStyleCap >= totalNeeded) {
                uploadSubDataAt(dsa, partStyleSsbo, byteOffset, data, bytes);
                return;
            }
            long alloc = Math.max(totalNeeded, totalNeeded + (totalNeeded >>> 1));
            int nextId = createEmptyBuffer(dsa, alloc, GL_DYNAMIC_DRAW);
            if (partStyleSsbo != 0 && byteOffset > 0L) {
                copyBuffer(dsa, partStyleSsbo, nextId, byteOffset);
            }
            if (partStyleSsbo != 0) {
                glDeleteBuffers(partStyleSsbo);
            }
            partStyleSsbo = nextId;
            partStyleCap = alloc;
            uploadSubDataAt(dsa, partStyleSsbo, byteOffset, data, bytes);
        }

        void ensureRingBuffers(boolean dsa, boolean styled, long groupPoseBytes, long groupStyleBytes,
                               long cmdBytes, long visibleInstBytes, long visibleStyleBytes) {
            if (groupPoseCap < groupPoseBytes || groupPoseSsbo[0] == 0) {
                long alloc = Math.max(groupPoseBytes, groupPoseBytes + (groupPoseBytes >>> 1));
                for (int r = 0; r < RING_SLOTS; r++) {
                    if (groupPoseSsbo[r] == 0) groupPoseSsbo[r] = createEmptyBuffer(dsa, alloc, GL_STREAM_DRAW);
                    else reallocEmptyBuffer(dsa, groupPoseSsbo[r], alloc, GL_STREAM_DRAW);
                }
                groupPoseCap = alloc;
            }
            if (styled && (groupStyleCap < groupStyleBytes || groupStyleSsbo[0] == 0)) {
                long alloc = Math.max(groupStyleBytes, groupStyleBytes + (groupStyleBytes >>> 1));
                for (int r = 0; r < RING_SLOTS; r++) {
                    if (groupStyleSsbo[r] == 0) groupStyleSsbo[r] = createEmptyBuffer(dsa, alloc, GL_STREAM_DRAW);
                    else reallocEmptyBuffer(dsa, groupStyleSsbo[r], alloc, GL_STREAM_DRAW);
                }
                groupStyleCap = alloc;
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
            if (styled && (visibleStyleCap < visibleStyleBytes || visibleStyleSsbo[0] == 0)) {
                long alloc = Math.max(visibleStyleBytes, visibleStyleBytes + (visibleStyleBytes >>> 1));
                for (int r = 0; r < RING_SLOTS; r++) {
                    if (visibleStyleSsbo[r] == 0) visibleStyleSsbo[r] = createEmptyBuffer(dsa, alloc, GL_DYNAMIC_DRAW);
                    else reallocEmptyBuffer(dsa, visibleStyleSsbo[r], alloc, GL_DYNAMIC_DRAW);
                }
                visibleStyleCap = alloc;
            }
        }

        void dispose() {
            if (partSsbo != 0) { glDeleteBuffers(partSsbo); partSsbo = 0; }
            if (partStyleSsbo != 0) { glDeleteBuffers(partStyleSsbo); partStyleSsbo = 0; }
            if (templateCmdSsbo != 0) { glDeleteBuffers(templateCmdSsbo); templateCmdSsbo = 0; }
            for (int r = 0; r < RING_SLOTS; r++) {
                if (groupPoseSsbo[r] != 0) { glDeleteBuffers(groupPoseSsbo[r]); groupPoseSsbo[r] = 0; }
                if (groupStyleSsbo[r] != 0) { glDeleteBuffers(groupStyleSsbo[r]); groupStyleSsbo[r] = 0; }
                if (activeCmdSsbo[r] != 0) { glDeleteBuffers(activeCmdSsbo[r]); activeCmdSsbo[r] = 0; }
                if (visibleInstVbo[r] != 0) { glDeleteBuffers(visibleInstVbo[r]); visibleInstVbo[r] = 0; }
                if (visibleStyleSsbo[r] != 0) { glDeleteBuffers(visibleStyleSsbo[r]); visibleStyleSsbo[r] = 0; }
            }
            partCap = partStyleCap = cmdCap = activeCmdCap = groupPoseCap = groupStyleCap = visibleInstCap = visibleStyleCap = 0L;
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
        int totalInstSlots;
        int modelCount;
        int staticPoseSlot = -1;
        long staticPoseClearGen = Long.MIN_VALUE;
        boolean staticHasNormal;
        boolean staticHasFlipped;
        final StaticBucketBounds staticBounds = new StaticBucketBounds();

        void invalidateStaticPose() {
            staticPoseSlot = -1;
            staticPoseClearGen = Long.MIN_VALUE;
        }

        void sync(RenderTypeBucket bucket, IrisArena arena, boolean dsa) {
            if (bucket.shouldCompact()) {
                bucket.compact();
            }
            int curGroups = bucket.groups.size();
            if (syncedCompactEpoch == bucket.compactEpoch && syncedGroupCount == curGroups) {
                return;
            }
            invalidateStaticPose();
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
            if (mCount <= 0) {
                this.totalInstSlots = 0;
                return;
            }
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
            this.totalInstSlots = baseInst;
            gpu.ensureStaticData(dsa, 1, cmdBuf, cmdBytes);
        }

        private long packGroupParts(CompiledGroup cg, int gi, long wp) {
            SharedSlot[] slots = cg.slots;
            boolean[] localNonId = cg.localLinearNonIdentity;
            float[] ltx = cg.localTx, lty = cg.localTy, ltz = cg.localTz;
            Pose[] localPoses = cg.localPoses;
            for (int pi = 0; pi < cg.count; pi++) {
                SharedSlot s = slots[pi];
                if (s.vboFirst < 0 || s.lodCount <= 0 || s.lodIndexCount[0] <= 0) continue;
                int mi = slotToModel.get(s);
                float r00, r10, r20, r01, r11, r21, r02, r12, r22;
                if (!localNonId[pi]) {
                    r00 = 1f; r10 = 0f; r20 = 0f;
                    r01 = 0f; r11 = 1f; r21 = 0f;
                    r02 = 0f; r12 = 0f; r22 = 1f;
                } else {
                    localPoses[pi].writeLinear3x3(PART_ROT);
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

        private void packGroupPartStyles(CompiledGroup cg, ByteBuffer out) {
            SharedSlot[] slots = cg.slots;
            InstanceStyle[] styles = cg.partStyles;
            for (int pi = 0; pi < cg.count; pi++) {
                SharedSlot s = slots[pi];
                if (s.vboFirst < 0 || s.lodCount <= 0 || s.lodIndexCount[0] <= 0) continue;
                styles[pi].writeStd430(out);
            }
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
                this.totalInstSlots = 0;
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
            gpu.ensureStaticData(dsa, 0, partBuf, partBytes);

            if (bucket.styled) {
                int partStyleBytes = valid * STYLE_BYTES;
                ByteBuffer styleBuf = ensurePackBuf(partStyleBytes);
                styleBuf.clear();
                for (int gi = 0; gi < gSize; gi++) {
                    CompiledGroup cg = groups.get(gi);
                    if (cg != null) packGroupPartStyles(cg, styleBuf);
                }
                styleBuf.flip();
                gpu.ensureStaticData(dsa, 2, styleBuf, partStyleBytes);
            }

            long groupPoseBytes = (long) Math.max(1, gSize) * GROUP_POSE_BYTES;
            long groupStyleBytes = bucket.styled ? (long) Math.max(1, gSize) * STYLE_BYTES : 0L;
            long visibleInstBytes = (long) Math.max(1, totalInstSlots) * INSTANCE_BYTES;
            long visibleStyleBytes = bucket.styled ? (long) Math.max(1, totalInstSlots) * STYLE_BYTES : 0L;
            gpu.ensureRingBuffers(dsa, bucket.styled, groupPoseBytes, groupStyleBytes,
                    (long) modelCount * CMD_BYTES, visibleInstBytes, visibleStyleBytes);
        }

        /** O(delta) append: uploads ONLY newly added groups' PartRecords (+ PartStyles if styled) to the tail! */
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
                    long groupPoseBytes = (long) Math.max(1, endGi) * GROUP_POSE_BYTES;
                    long groupStyleBytes = bucket.styled ? (long) Math.max(1, endGi) * STYLE_BYTES : 0L;
                    if (gpu.groupPoseCap < groupPoseBytes || (bucket.styled && gpu.groupStyleCap < groupStyleBytes)) {
                        gpu.ensureRingBuffers(dsa, bucket.styled, groupPoseBytes, groupStyleBytes,
                                (long) modelCount * CMD_BYTES,
                                (long) Math.max(1, totalInstSlots) * INSTANCE_BYTES,
                                bucket.styled ? (long) Math.max(1, totalInstSlots) * STYLE_BYTES : 0L);
                    }
                }
                return;
            }

            int prevPartCount = uploadedPartCount;
            int addBytes = addedValid * PART_BYTES;
            ByteBuffer addBuf = ensurePackBuf(addBytes);
            long wp = MemoryUtil.memAddress(addBuf);
            for (int gi = startGi; gi < endGi; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) wp = packGroupParts(cg, gi, wp);
            }
            gpu.appendPartData(dsa, (long) prevPartCount * PART_BYTES, addBuf, addBytes);

            if (bucket.styled) {
                int addStyleBytes = addedValid * STYLE_BYTES;
                ByteBuffer addStyleBuf = ensurePackBuf(addStyleBytes);
                addStyleBuf.clear();
                for (int gi = startGi; gi < endGi; gi++) {
                    CompiledGroup cg = groups.get(gi);
                    if (cg != null) packGroupPartStyles(cg, addStyleBuf);
                }
                addStyleBuf.flip();
                gpu.appendPartStyleData(dsa, (long) prevPartCount * STYLE_BYTES, addStyleBuf, addStyleBytes);
            }

            uploadedPartCount = prevPartCount + addedValid;
            uploadTemplateCommands(dsa);
            long groupPoseBytes = (long) Math.max(1, endGi) * GROUP_POSE_BYTES;
            long groupStyleBytes = bucket.styled ? (long) Math.max(1, endGi) * STYLE_BYTES : 0L;
            long visibleInstBytes = (long) Math.max(1, totalInstSlots) * INSTANCE_BYTES;
            long visibleStyleBytes = bucket.styled ? (long) Math.max(1, totalInstSlots) * STYLE_BYTES : 0L;
            gpu.ensureRingBuffers(dsa, bucket.styled, groupPoseBytes, groupStyleBytes,
                    (long) modelCount * CMD_BYTES, visibleInstBytes, visibleStyleBytes);
        }

        void dispose() {
            gpu.dispose();
            slotToModel.clear();
            uniqueModels.clear();
            syncedCompactEpoch = Long.MIN_VALUE;
            syncedGroupCount = 0;
            uploadedPartCount = 0;
            totalInstSlots = 0;
            modelCount = 0;
            invalidateStaticPose();
        }
    }

    /** Per-(RenderType, mirrored, styled, fixedBucket) GPU-driven bucket with O(1) tombstone removal and O(delta) append-only SSBO updates. */
    private static final class RenderTypeBucket {
        final RenderType type;
        final boolean mirrored;
        final boolean styled;
        final boolean fixedBucket;
        final ArrayList<CompiledGroup> groups = new ArrayList<>();
        final Set<Long> groupIds = new HashSet<>(16);
        final Map<IrisArena, ArenaUploadState> arenaStates = new IdentityHashMap<>(2);
        int liveGroupCount;
        int fixedGroupCount;
        int tombstoneCount;
        int livePartCount;
        long compactEpoch = 1L;
        String cachedMainPackKey;
        long cachedMainPatchGen = Long.MIN_VALUE;
        ShaderInstance cachedMainShader;
        ProgLocs cachedMainLocs;
        IrisArena cachedMainArena;
        String cachedShadowPackKey;
        long cachedShadowPatchGen = Long.MIN_VALUE;
        ShaderInstance cachedShadowShader;
        ProgLocs cachedShadowLocs;
        IrisArena cachedShadowArena;

        RenderTypeBucket(RenderType type, boolean mirrored, boolean styled, boolean fixedBucket) {
            this.type = type;
            this.mirrored = mirrored;
            this.styled = styled;
            this.fixedBucket = fixedBucket;
        }

        void addGroup(CompiledGroup cg) {
            cg.bucketSlot = groups.size();
            groups.add(cg);
            groupIds.add(cg.boxedGroupId);
            liveGroupCount++;
            if (cg.fixedWorld) fixedGroupCount++;
            livePartCount += cg.count;
            for (var s : arenaStates.values()) s.invalidateStaticPose();
        }

        void removeGroup(CompiledGroup cg) {
            int slot = cg.bucketSlot;
            if (slot >= 0 && slot < groups.size() && groups.get(slot) == cg) {
                groups.set(slot, null);
                cg.bucketSlot = -1;
                groupIds.remove(cg.boxedGroupId);
                liveGroupCount--;
                if (cg.fixedWorld) fixedGroupCount--;
                tombstoneCount++;
                livePartCount -= cg.count;
                for (var s : arenaStates.values()) s.invalidateStaticPose();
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
            for (var s : arenaStates.values()) s.invalidateStaticPose();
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
            liveGroupCount = fixedGroupCount = tombstoneCount = livePartCount = 0;
            compactEpoch++;
            cachedMainPackKey = null;
            cachedMainPatchGen = Long.MIN_VALUE;
            cachedMainShader = null;
            cachedMainLocs = null;
            cachedMainArena = null;
            cachedShadowPackKey = null;
            cachedShadowPatchGen = Long.MIN_VALUE;
            cachedShadowShader = null;
            cachedShadowLocs = null;
            cachedShadowArena = null;
        }
    }

    private static final class GroupContribution {
        final RendererBackend.Section section;
        final Map<BucketKey, CompiledGroup> byBucket;
        final int entryCount;
        final boolean hasEntityLight;
        final boolean hasDecal;
        final boolean hasPaint;
        final boolean includesTranslucentTintOpaque;
        boolean hasUnstyledBucket;

        GroupContribution(RendererBackend.Section section,
                          Map<BucketKey, CompiledGroup> byBucket,
                          int entryCount,
                          boolean hasEntityLight,
                          boolean hasDecal,
                          boolean hasPaint,
                          boolean hasUnstyledBucket,
                          boolean includesTranslucentTintOpaque) {
            this.section = section;
            this.byBucket = byBucket;
            this.entryCount = entryCount;
            this.hasEntityLight = hasEntityLight;
            this.hasDecal = hasDecal;
            this.hasPaint = hasPaint;
            this.hasUnstyledBucket = hasUnstyledBucket;
            this.includesTranslucentTintOpaque = includesTranslucentTintOpaque;
        }
    }

    private static final class CompiledPassCache {
        long sectionsVersion = Long.MIN_VALUE;
        long changeSeq = -1L;
        long clearGen = Long.MIN_VALUE;
        long dynamicTexRev = Long.MIN_VALUE;
        long paintTexRev = Long.MIN_VALUE;
        long paintChangeSeq = -1L;
        long paintClearGen = Long.MIN_VALUE;
        String[] dynamicDecalMaterials = new String[0];
        boolean eligible = true;
        int entityLightGroupCount;
        int totalEntries;
        final Map<Long, GroupContribution> liveGroups = new HashMap<>();
        final Set<Long> translucentTintGroups = new HashSet<>();
        final Map<BucketKey, RenderTypeBucket> bucketMap = new LinkedHashMap<>();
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
            translucentTintGroups.clear();
            buckets = new RenderTypeBucket[0];
            dynamicDecalMaterials = new String[0];
            entityLightGroupCount = 0;
            totalEntries = 0;
            bucketsArrayDirty = false;
            paintChangeSeq = -1L;
            paintClearGen = Long.MIN_VALUE;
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

    private record ProgLocs(int locInstanced, int locStyled, int locBlockShade, int locTint,
                            int locLightVol, int locVolOrigin, int locVolSize) {}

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
    private static int locCullPartCount = -1, locCullHasFrustum = -1, locCullShadow = -1, locCullWindingSign = -1, locCullPlanes = -1;
    private static int locCullEyeCell = -1, locCullEyeLocal = -1;

    private static int styledCullProgram;
    private static boolean styledCullCompileFailed;
    private static int locStyledPartCount = -1, locStyledHasFrustum = -1, locStyledShadow = -1, locStyledWindingSign = -1, locStyledPlanes = -1;
    private static int locStyledEyeCell = -1, locStyledEyeLocal = -1;

    // Shared sequential uint VBO [0, 1, 2, ...] for MDI-safe loc 15 style indexing + 64B default style SSBO
    private static int seqStyleIdxVbo;
    private static int seqStyleIdxCap;
    private static int seqStyleIdxGen;
    private static int defaultStyleSsbo;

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
    private static FloatBuffer groupPoseFloatView;
    private static float[] groupPoseScratch = new float[0];
    private static ByteBuffer groupStyleBuf;
    private static FloatBuffer groupStyleFloatView;
    private static float[] groupStyleScratch = new float[0];
    private static RenderTypeBucket[] activeBucketsScratch = new RenderTypeBucket[8];
    private static ShaderInstance[] activeShadersScratch = new ShaderInstance[8];
    private static ProgLocs[] activeLocsScratch = new ProgLocs[8];
    private static IrisArena[] activeArenasScratch = new IrisArena[8];
    private static ArenaUploadState[] activeStatesScratch = new ArenaUploadState[8];
    private static int[] activeRingScratch = new int[8];
    private static boolean[] activeMirroredScratch = new boolean[8];
    private static String lastPackKey = "";
    private static long lastPatchGen = Long.MIN_VALUE;
    private static long lastVolUpdateFrame = Long.MIN_VALUE;
    private static int cachedVolTexId;
    private static int cachedVolUnit = -1;
    private static final float[] GROUP_ROT = new float[9];
    private static final float[] PART_ROT = new float[9];

    private IrisInstancedGeometry() {}

    /**
     * Startup shader-binary prewarm ONLY: compiles and caches compute program binaries via
     * {@link ShaderBinaryCache} without allocating any VAO, SSBO, or GPU mesh arena.
     */
    static void prewarm() {
        ShaderBinaryCache.prewarmCompute("hexie_iris_cull", CULL_COMPUTE_SHADER);
        ShaderBinaryCache.prewarmCompute("hexie_iris_cull_styled", CULL_STYLED_COMPUTE_SHADER);
    }

    static void dispose() {
        for (var c : LAYER_CACHES) {
            c.sectionsVersion = Long.MIN_VALUE;
            c.changeSeq = -1L;
            c.clearGen = Long.MIN_VALUE;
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
        if (styledCullProgram != 0) {
            glDeleteProgram(styledCullProgram);
            styledCullProgram = 0;
        }
        cullCompileFailed = false;
        styledCullCompileFailed = false;
        if (seqStyleIdxVbo != 0) {
            glDeleteBuffers(seqStyleIdxVbo);
            seqStyleIdxVbo = 0;
            seqStyleIdxCap = 0;
            seqStyleIdxGen++;
        }
        if (defaultStyleSsbo != 0) {
            glDeleteBuffers(defaultStyleSsbo);
            defaultStyleSsbo = 0;
        }
        disposeGpuQueries();
        if (packBuf != null) { MemoryUtil.memFree(packBuf); packBuf = null; }
        if (groupPoseBuf != null) { MemoryUtil.memFree(groupPoseBuf); groupPoseBuf = null; groupPoseFloatView = null; }
        if (groupStyleBuf != null) { MemoryUtil.memFree(groupStyleBuf); groupStyleBuf = null; groupStyleFloatView = null; }
        groupStyleScratch = new float[0];
        lastPackKey = "";
        lastPatchGen = Long.MIN_VALUE;
        lastVolUpdateFrame = Long.MIN_VALUE;
        cachedVolTexId = 0;
    }

    private static boolean ensureCullProgram() {
        if (cullProgram != 0) return true;
        if (cullCompileFailed) return false;
        int p = ShaderBinaryCache.linkCompute("hexie_iris_cull", CULL_COMPUTE_SHADER);
        if (p == 0) {
            cullCompileFailed = true;
            return false;
        }
        cullProgram = p;
        locCullPartCount = glGetUniformLocation(p, "u_PartCount");
        locCullHasFrustum = glGetUniformLocation(p, "u_HasFrustum");
        locCullShadow = glGetUniformLocation(p, "u_Shadow");
        locCullWindingSign = glGetUniformLocation(p, "u_WindingSign");
        locCullPlanes = glGetUniformLocation(p, "u_Planes");
        locCullEyeCell = glGetUniformLocation(p, "u_EyeCell");
        locCullEyeLocal = glGetUniformLocation(p, "u_EyeLocal");
        return true;
    }

    private static boolean ensureStyledCullProgram() {
        if (styledCullProgram != 0) return true;
        if (styledCullCompileFailed) return false;
        int p = ShaderBinaryCache.linkCompute("hexie_iris_cull_styled", CULL_STYLED_COMPUTE_SHADER);
        if (p == 0) {
            styledCullCompileFailed = true;
            return false;
        }
        styledCullProgram = p;
        locStyledPartCount = glGetUniformLocation(p, "u_PartCount");
        locStyledHasFrustum = glGetUniformLocation(p, "u_HasFrustum");
        locStyledShadow = glGetUniformLocation(p, "u_Shadow");
        locStyledWindingSign = glGetUniformLocation(p, "u_WindingSign");
        locStyledPlanes = glGetUniformLocation(p, "u_Planes");
        locStyledEyeCell = glGetUniformLocation(p, "u_EyeCell");
        locStyledEyeLocal = glGetUniformLocation(p, "u_EyeLocal");
        return true;
    }

    private static int ensureSeqStyleIdxVbo(boolean dsa, int minSlots) {
        int needed = Math.max(64, minSlots);
        if (seqStyleIdxVbo != 0 && seqStyleIdxCap >= needed) {
            return seqStyleIdxVbo;
        }
        int cap = Math.max(needed, Math.max(256, seqStyleIdxCap * 2));
        int bytes = cap * Integer.BYTES;
        ByteBuffer buf = ensurePackBuf(bytes);
        long addr = MemoryUtil.memAddress(buf);
        for (int i = 0; i < cap; i++) {
            MemoryUtil.memPutInt(addr + (long) i * Integer.BYTES, i);
        }
        if (seqStyleIdxVbo != 0) {
            glDeleteBuffers(seqStyleIdxVbo);
        }
        seqStyleIdxVbo = createStaticBuffer(dsa, buf, bytes);
        seqStyleIdxCap = cap;
        seqStyleIdxGen++;
        return seqStyleIdxVbo;
    }

    private static int ensureDefaultStyleSsbo(boolean dsa) {
        if (defaultStyleSsbo != 0) return defaultStyleSsbo;
        ByteBuffer buf = ensurePackBuf(STYLE_BYTES);
        buf.clear();
        InstanceStyle.DEFAULT.writeStd430(buf);
        buf.flip();
        defaultStyleSsbo = createStaticBuffer(dsa, buf, STYLE_BYTES);
        return defaultStyleSsbo;
    }

    private static void ensureActiveScratch(int needed) {
        if (activeBucketsScratch.length >= needed) return;
        int n = Math.max(needed, activeBucketsScratch.length * 2);
        activeBucketsScratch = Arrays.copyOf(activeBucketsScratch, n);
        activeShadersScratch = Arrays.copyOf(activeShadersScratch, n);
        activeLocsScratch = Arrays.copyOf(activeLocsScratch, n);
        activeArenasScratch = Arrays.copyOf(activeArenasScratch, n);
        activeStatesScratch = Arrays.copyOf(activeStatesScratch, n);
        activeRingScratch = Arrays.copyOf(activeRingScratch, n);
        activeMirroredScratch = Arrays.copyOf(activeMirroredScratch, n);
    }

    private static InstanceStyle resolvePartStyle(StandardGeometry.PassEntry pe) {
        InstanceStyle subStyle = pe.mesh().style();
        if (subStyle != null && !subStyle.isDefault()) {
            return subStyle;
        }
        var sharedInsts = pe.section().sharedInstances();
        int idx = pe.instanceIdx();
        if (!sharedInsts.isEmpty() && idx >= 0 && idx < sharedInsts.size()) {
            InstanceStyle instStyle = sharedInsts.get(idx).style();
            if (instStyle != null && !instStyle.isDefault()) {
                return instStyle;
            }
        }
        return InstanceStyle.DEFAULT;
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
        for (var e : gc.byBucket.entrySet()) {
            RenderTypeBucket bucket = cache.bucketMap.get(e.getKey());
            if (bucket != null) {
                bucket.removeGroup(e.getValue());
            }
        }
    }

    private static GroupContribution addContribution(CompiledPassCache cache, int layerIdx, Pass basePass,
                                                     StandardGeometry.GroupBucketCache gbc,
                                                     Map<Long, InstanceStyle> groupStyles,
                                                     Set<String> decalMatsOut) {
        InstanceStyle gStyle = groupStyles.isEmpty() ? null : groupStyles.get(gbc.boxedGroupId);
        boolean includeOpaque = layerIdx == 2 && gStyle != null && gStyle.isTranslucentTint()
                && (gbc.entriesForLayer(0).length > 0 || gbc.entriesForLayer(1).length > 0);
        int firstLayer = includeOpaque ? 0 : layerIdx;
        int lastLayer = includeOpaque ? 2 : layerIdx;
        boolean hasAny = false;
        for (int l = firstLayer; l <= lastLayer; l++) {
            if (gbc.entriesForLayer(l).length > 0) {
                hasAny = true;
                break;
            }
        }
        if (!hasAny) return null;

        boolean groupHasStyle = gStyle != null && !gStyle.isDefault();

        Map<BucketKey, List<StandardGeometry.PassEntry>> byBucket = null;
        Map<BucketKey, List<CompiledMesh>> compiledByBucket = null;
        Map<BucketKey, List<InstanceStyle>> stylesByBucket = null;
        boolean hasEntityLight = false;
        boolean hasDecal = false;
        boolean hasPaint = false;
        boolean hasUnstyled = false;
        int validEntries = 0;

        boolean isStaticWorld = gbc.section.revision().host() instanceof dev.hexie.renderer.StructureRevision.SurfaceHostId.World;
        boolean fixedWorld = gbc.section.revision().fixedWorldPose()
                || (isStaticWorld && FullInstancedGeometry.isFixedWorldGroup(gbc.boxedGroupId.longValue()));
        for (int l = firstLayer; l <= lastLayer; l++) {
            StandardGeometry.PassEntry[] entries = gbc.entriesForLayer(l);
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

                Pose lp = pe.localPose();
                boolean localMirrored = lp != Pose.IDENTITY && lp.flipsWinding();
                InstanceStyle partStyle = resolvePartStyle(pe);
                boolean partStyled = groupHasStyle || !partStyle.isDefault();
                if (!partStyled) hasUnstyled = true;
                BucketKey bk = new BucketKey(rt, localMirrored, partStyled, fixedWorld);

                if (byBucket == null) {
                    byBucket = new LinkedHashMap<>(4);
                    compiledByBucket = new LinkedHashMap<>(4);
                    stylesByBucket = new LinkedHashMap<>(4);
                }
                byBucket.computeIfAbsent(bk, k -> new ArrayList<>(4)).add(pe);
                compiledByBucket.computeIfAbsent(bk, k -> new ArrayList<>(4)).add(cm);
                stylesByBucket.computeIfAbsent(bk, k -> new ArrayList<>(4)).add(partStyle);
            }
        }
        if (byBucket == null || byBucket.isEmpty()) return null;

        Map<BucketKey, CompiledGroup> groupByBucket = new LinkedHashMap<>(byBucket.size() * 2);
        for (var te : byBucket.entrySet()) {
            BucketKey bk = te.getKey();
            CompiledGroup cg = new CompiledGroup(
                    gbc.boxedGroupId, fixedWorld, te.getValue(), compiledByBucket.get(bk), stylesByBucket.get(bk));
            groupByBucket.put(bk, cg);
            RenderTypeBucket bucket = cache.bucketMap.get(bk);
            if (bucket == null) {
                bucket = new RenderTypeBucket(bk.type(), bk.mirrored(), bk.styled(), bk.fixedBucket());
                cache.bucketMap.put(bk, bucket);
                cache.bucketsArrayDirty = true;
                cache.invalidateVerification();
            }
            bucket.addGroup(cg);
        }
        cache.totalEntries += validEntries;
        if (hasEntityLight) cache.entityLightGroupCount++;
        return new GroupContribution(gbc.section, groupByBucket, validEntries, hasEntityLight, hasDecal, hasPaint,
                hasUnstyled, includeOpaque);
    }

    /**
     * Promotes ONLY groups with a dynamic non-default {@link InstanceStyle} in {@code groupStyles}
     * from unstyled buckets to matching styled buckets, keeping unstyled buckets free of style overhead.
     */
    private static void promoteDynamicStyledGroups(CompiledPassCache cache, Map<Long, InstanceStyle> groupStyles) {
        if (groupStyles.isEmpty()) return;
        boolean promotedAny = false;
        for (var e : groupStyles.entrySet()) {
            InstanceStyle st = e.getValue();
            if (st == null || st.isDefault()) continue;
            GroupContribution gc = cache.liveGroups.get(e.getKey());
            if (gc == null || !gc.hasUnstyledBucket) continue;

            List<BucketKey> toPromote = null;
            for (BucketKey bk : gc.byBucket.keySet()) {
                if (!bk.styled()) {
                    if (toPromote == null) toPromote = new ArrayList<>(2);
                    toPromote.add(bk);
                }
            }
            if (toPromote != null) {
                for (int i = 0; i < toPromote.size(); i++) {
                    BucketKey oldKey = toPromote.get(i);
                    CompiledGroup cg = gc.byBucket.remove(oldKey);
                    if (cg == null) continue;
                    RenderTypeBucket oldBucket = cache.bucketMap.get(oldKey);
                    if (oldBucket != null) oldBucket.removeGroup(cg);

                    BucketKey newKey = new BucketKey(oldKey.type(), oldKey.mirrored(), true, oldKey.fixedBucket());
                    RenderTypeBucket newBucket = cache.bucketMap.get(newKey);
                    if (newBucket == null) {
                        newBucket = new RenderTypeBucket(newKey.type(), newKey.mirrored(), true, newKey.fixedBucket());
                        cache.bucketMap.put(newKey, newBucket);
                        cache.bucketsArrayDirty = true;
                    }
                    CompiledGroup existingStyled = gc.byBucket.get(newKey);
                    if (existingStyled != null) {
                        newBucket.removeGroup(existingStyled);
                        CompiledGroup merged = CompiledGroup.merge(existingStyled, cg);
                        newBucket.addGroup(merged);
                        gc.byBucket.put(newKey, merged);
                    } else {
                        newBucket.addGroup(cg);
                        gc.byBucket.put(newKey, cg);
                    }
                    promotedAny = true;
                }
            }
            gc.hasUnstyledBucket = false;
        }
        if (promotedAny) {
            pruneEmptyBucketsAndRefresh(cache);
        }
    }

    private static void pruneEmptyBucketsAndRefresh(CompiledPassCache cache) {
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
            RenderTypeBucket[] arr = cache.bucketMap.values().toArray(RenderTypeBucket[]::new);
            if (arr.length > 1) {
                // Group identical RenderTypes adjacent so Phase 2 shares ONE setupRenderState()/shader.apply()
                // across fixed/dynamic/mirrored/styled sub-buckets; on layer 2 keep RenderType.translucent() strictly LAST!
                final boolean transLayer = cache == LAYER_CACHES[2];
                final RenderType blockTranslucent = transLayer ? RenderType.translucent() : null;
                Arrays.sort(arr, (a, b) -> {
                    if (transLayer) {
                        int ka = a.type == blockTranslucent ? 1 : 0;
                        int kb = b.type == blockTranslucent ? 1 : 0;
                        if (ka != kb) return Integer.compare(ka, kb);
                    }
                    int cmp = Integer.compare(System.identityHashCode(a.type), System.identityHashCode(b.type));
                    if (cmp != 0) return cmp;
                    int sc = Boolean.compare(a.styled, b.styled);
                    if (sc != 0) return sc;
                    int mc = Boolean.compare(a.mirrored, b.mirrored);
                    if (mc != 0) return mc;
                    return Boolean.compare(b.fixedBucket, a.fixedBucket);
                });
            }
            cache.buckets = arr;
            cache.bucketsArrayDirty = false;
        }
    }

    private static void collectDecals(StandardGeometry.GroupBucketCache gbc, int layerIdx,
                                      boolean includeOpaque, Set<String> out) {
        int firstLayer = includeOpaque ? 0 : layerIdx;
        int lastLayer = includeOpaque ? 2 : layerIdx;
        for (int l = firstLayer; l <= lastLayer; l++) {
            var arr = gbc.entriesForLayer(l);
            for (int i = 0; i < arr.length; i++) {
                String m = arr[i].mesh().material();
                if (m.startsWith("decal:")) out.add(m);
            }
        }
    }

    /**
     * Routes groups with a dynamic translucent-alpha {@link InstanceStyle} into the translucent layer cache
     * (with their SOLID/CUTOUT entries compiled as translucent) and restores them when they become opaque again.
     */
    private static void syncTranslucentTintGroups(CompiledPassCache cache,
                                                  Map<Long, StandardGeometry.GroupBucketCache> groupBuckets,
                                                  Map<Long, InstanceStyle> groupStyles) {
        if (groupStyles.isEmpty() && cache.translucentTintGroups.isEmpty()) return;
        boolean changed = false;
        Set<String> newDecals = null;

        if (!cache.translucentTintGroups.isEmpty()) {
            var it = cache.translucentTintGroups.iterator();
            while (it.hasNext()) {
                Long boxedId = it.next();
                InstanceStyle st = groupStyles.isEmpty() ? null : groupStyles.get(boxedId);
                if (st != null && st.isTranslucentTint()) continue;
                it.remove();
                GroupContribution gc = cache.liveGroups.remove(boxedId);
                if (gc != null) {
                    removeContribution(cache, gc);
                    changed = true;
                }
                StandardGeometry.GroupBucketCache gbc = groupBuckets.get(boxedId);
                if (gbc != null && gbc.entriesForLayer(2).length > 0) {
                    if (newDecals == null) newDecals = new LinkedHashSet<>();
                    GroupContribution next = addContribution(cache, 2, Pass.TRANSLUCENT, gbc, groupStyles, newDecals);
                    if (next != null) {
                        cache.liveGroups.put(boxedId, next);
                    }
                    changed = true;
                }
            }
        }

        if (!groupStyles.isEmpty()) {
            for (var e : groupStyles.entrySet()) {
                InstanceStyle st = e.getValue();
                if (st == null || !st.isTranslucentTint()) continue;
                Long boxedId = e.getKey();
                if (cache.translucentTintGroups.contains(boxedId)) continue;
                StandardGeometry.GroupBucketCache gbc = groupBuckets.get(boxedId);
                if (gbc == null || (gbc.entriesForLayer(0).length == 0 && gbc.entriesForLayer(1).length == 0)) continue;

                GroupContribution prev = cache.liveGroups.remove(boxedId);
                if (prev != null) {
                    removeContribution(cache, prev);
                }
                if (newDecals == null) newDecals = new LinkedHashSet<>();
                GroupContribution next = addContribution(cache, 2, Pass.TRANSLUCENT, gbc, groupStyles, newDecals);
                if (next != null) {
                    cache.liveGroups.put(boxedId, next);
                    if (next.includesTranslucentTintOpaque) {
                        cache.translucentTintGroups.add(boxedId);
                    }
                }
                if (prev != null || next != null) {
                    changed = true;
                }
            }
        }

        if (changed) {
            pruneEmptyBucketsAndRefresh(cache);
            if ((newDecals != null && !newDecals.isEmpty()) || cache.dynamicDecalMaterials.length > 0) {
                Set<String> allDecals = new LinkedHashSet<>();
                for (var e : cache.liveGroups.entrySet()) {
                    if (!e.getValue().hasDecal) continue;
                    var gbc = groupBuckets.get(e.getKey());
                    if (gbc == null) continue;
                    collectDecals(gbc, 2, e.getValue().includesTranslucentTintOpaque, allDecals);
                }
                cache.dynamicDecalMaterials = allDecals.isEmpty() ? new String[0] : allDecals.toArray(String[]::new);
            }
        }
    }

    private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet irisChangedScratch =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(64);

    /**
     * Shared & incremental per-layer cache (SOLID/CUTOUT/TRANSLUCENT shared by Main & Shadow!):
     * - Unchanged groups NEVER reconstruct CompiledGroup, NEVER re-resolve SharedSlots, NEVER re-upload partSsbo!
     * - O(delta) group updates via HexieRenderEngine's change log instead of rescanning all liveGroups!
     * - Removed groups are tombstoned in O(1) with 0 bytes uploaded until tombstone ratio > 33%.
     * - Added groups append ONLY their delta PartRecords to the tail of partSsbo!
     */
    private static boolean irisMatchesAnyPaintId(StandardGeometry.PassEntry[] entries, Set<String> changedPaintIds) {
        if (entries == null || changedPaintIds == null || changedPaintIds.isEmpty()) return false;
        for (int i = 0; i < entries.length; i++) {
            String mat = entries[i].mesh().material();
            if (BakedPaintTextureCache.isPaintMaterial(mat)
                    && changedPaintIds.contains(BakedPaintTextureCache.extractPaintId(mat))) {
                return true;
            }
        }
        return false;
    }

    private static CompiledPassCache ensurePassCache(Pass pass,
                                                     Map<Long, StandardGeometry.GroupBucketCache> groupBuckets,
                                                     Map<Long, InstanceStyle> groupStyles) {
        int layerIdx = layerIndex(pass);
        Pass basePass = basePassForLayer(layerIdx);
        CompiledPassCache cache = LAYER_CACHES[layerIdx];
        var eng = engine();
        long ver = eng.sectionsVersion();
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
            cache.clearGen = eng.clearGeneration();
            cache.changeSeq = eng.currentChangeLogSeq();
            cache.dynamicTexRev = StandardGeometry.dynamicTextureRevision();
            return cache;
        }

        Set<String> newDecals = null;
        long curClearGen = eng.clearGeneration();
        boolean fullPaintRebuild = false;
        Set<String> changedPaintIds = null;
        if (paintRefreshed) {
            changedPaintIds = new HashSet<>(8);
            long nextPaintSeq = BakedPaintTextureCache.copyChangedPaintIdsSince(
                    cache.paintChangeSeq, cache.paintClearGen, changedPaintIds);
            if (nextPaintSeq >= 0L) {
                cache.paintChangeSeq = nextPaintSeq;
            } else {
                cache.paintClearGen = BakedPaintTextureCache.clearGeneration();
                cache.paintChangeSeq = BakedPaintTextureCache.currentChangeLogSeq();
                fullPaintRebuild = true;
            }
        }
        irisChangedScratch.clear();
        long nextSeq = (!decalRefreshed && !fullPaintRebuild)
                ? eng.copyChangedGroupsSince(cache.changeSeq, cache.clearGen, irisChangedScratch)
                : -1L;

        if (nextSeq >= 0L) {
            cache.changeSeq = nextSeq;
            if (changedPaintIds != null && !changedPaintIds.isEmpty() && !cache.liveGroups.isEmpty()) {
                for (var e : cache.liveGroups.entrySet()) {
                    if (!e.getValue().hasPaint) continue;
                    Long boxedId = e.getKey();
                    if (irisChangedScratch.contains(boxedId.longValue())) continue;
                    StandardGeometry.GroupBucketCache gbc = groupBuckets.get(boxedId);
                    if (gbc != null && irisMatchesAnyPaintId(gbc.entriesForLayer(layerIdx), changedPaintIds)) {
                        irisChangedScratch.add(boxedId.longValue());
                    }
                }
            }
            var it = irisChangedScratch.iterator();
            while (it.hasNext()) {
                Long boxedId = Long.valueOf(it.nextLong());
                StandardGeometry.GroupBucketCache gbc = groupBuckets.get(boxedId);
                GroupContribution prev = cache.liveGroups.get(boxedId);
                InstanceStyle gStyle = (layerIdx == 2 && !groupStyles.isEmpty()) ? groupStyles.get(boxedId) : null;
                boolean wantTranslucentOpaque = gStyle != null && gStyle.isTranslucentTint()
                        && gbc != null && (gbc.entriesForLayer(0).length > 0 || gbc.entriesForLayer(1).length > 0);
                boolean hasLayerEntries = gbc != null && (gbc.entriesForLayer(layerIdx).length > 0 || wantTranslucentOpaque);
                boolean paintHit = changedPaintIds != null && !changedPaintIds.isEmpty()
                        && gbc != null && irisMatchesAnyPaintId(gbc.entriesForLayer(layerIdx), changedPaintIds);

                if (prev != null) {
                    if (gbc != null && gbc.section == prev.section && hasLayerEntries && !paintHit
                            && prev.includesTranslucentTintOpaque == wantTranslucentOpaque) {
                        continue;
                    }
                    removeContribution(cache, prev);
                    if (prev.includesTranslucentTintOpaque) cache.translucentTintGroups.remove(boxedId);
                    cache.liveGroups.remove(boxedId);
                }
                if (!hasLayerEntries) continue;
                if (newDecals == null) newDecals = new LinkedHashSet<>();
                GroupContribution gc = addContribution(cache, layerIdx, basePass, gbc, groupStyles, newDecals);
                if (gc != null) {
                    cache.liveGroups.put(boxedId, gc);
                    if (gc.includesTranslucentTintOpaque) {
                        cache.translucentTintGroups.add(boxedId);
                    }
                }
            }
        } else {
            cache.clearGen = curClearGen;
            cache.changeSeq = eng.currentChangeLogSeq();
            // 1. Remove departed, replaced, decal-invalidated, or paint-invalidated groups
            if (!cache.liveGroups.isEmpty()) {
                var it = cache.liveGroups.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    StandardGeometry.GroupBucketCache gbc = groupBuckets.get(e.getKey());
                    GroupContribution gc = e.getValue();
                    InstanceStyle gStyle = (layerIdx == 2 && !groupStyles.isEmpty()) ? groupStyles.get(e.getKey()) : null;
                    boolean wantTranslucentOpaque = gStyle != null && gStyle.isTranslucentTint()
                            && gbc != null && (gbc.entriesForLayer(0).length > 0 || gbc.entriesForLayer(1).length > 0);
                    boolean hasLayerEntries = gbc != null && (gbc.entriesForLayer(layerIdx).length > 0 || wantTranslucentOpaque);
                    if (gbc == null || gbc.section != gc.section || !hasLayerEntries
                            || gc.includesTranslucentTintOpaque != wantTranslucentOpaque
                            || (decalRefreshed && gc.hasDecal)
                            || (paintRefreshed && gc.hasPaint)) {
                        removeContribution(cache, gc);
                        if (gc.includesTranslucentTintOpaque) cache.translucentTintGroups.remove(e.getKey());
                        it.remove();
                    }
                }
            }

            // 2. Add ONLY new or modified groups
            for (var e : groupBuckets.entrySet()) {
                Long boxedId = e.getKey();
                if (cache.liveGroups.containsKey(boxedId)) continue;
                StandardGeometry.GroupBucketCache gbc = e.getValue();
                InstanceStyle gStyle = (layerIdx == 2 && !groupStyles.isEmpty()) ? groupStyles.get(boxedId) : null;
                boolean wantTranslucentOpaque = gStyle != null && gStyle.isTranslucentTint()
                        && (gbc.entriesForLayer(0).length > 0 || gbc.entriesForLayer(1).length > 0);
                if (gbc.entriesForLayer(layerIdx).length == 0 && !wantTranslucentOpaque) continue;
                if (newDecals == null) newDecals = new LinkedHashSet<>();
                GroupContribution gc = addContribution(cache, layerIdx, basePass, gbc, groupStyles, newDecals);
                if (gc != null) {
                    cache.liveGroups.put(boxedId, gc);
                    if (gc.includesTranslucentTintOpaque) {
                        cache.translucentTintGroups.add(boxedId);
                    }
                }
            }
        }

        // 3. Prune completely empty buckets (rare, e.g. last decal unloaded)
        pruneEmptyBucketsAndRefresh(cache);

        // 4. Maintain dynamic decal material list only when decal groups changed
        if (decalRefreshed || (newDecals != null && !newDecals.isEmpty())) {
            Set<String> allDecals = new LinkedHashSet<>();
            for (var e : cache.liveGroups.entrySet()) {
                if (!e.getValue().hasDecal) continue;
                var gbc = groupBuckets.get(e.getKey());
                if (gbc == null) continue;
                collectDecals(gbc, layerIdx, e.getValue().includesTranslucentTintOpaque, allDecals);
            }
            cache.dynamicDecalMaterials = allDecals.isEmpty() ? new String[0] : allDecals.toArray(String[]::new);
        }
        cache.dynamicTexRev = StandardGeometry.dynamicTextureRevision();
        return cache;
    }

    /**
     * Renders the entire pass via Stage-3 GPU Compute Frustum-Culled True-Instanced MDI + GPU 3D LightVolume.
     * Any CPU-deformed groups in {@code scene.deformed()} are masked out of the instanced pass and appended to
     * {@code outDeformedFallback} (so 1 deformed group never drops the entire world to {@code drawVanilla}).
     */
    static boolean draw(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera,
                        Matrix4f modelView, Matrix4f projection, WorldLightVolume volume,
                        Map<Long, StandardGeometry.GroupBucketCache> groupBuckets, float[] frustumPlanes,
                        boolean hasFrustum, Set<Long> outDeformedFallback) {
        if (!GL.getCapabilities().OpenGL43) return false;
        if (groupBuckets.isEmpty()) return true;
        if (engine().ownership().hasExternalAssignments()) return false;
        if (!ensureCullProgram()) return false;

        String packKey = ClientRenderState.pack;
        long patchGen = IrisInstancedPatcher.generation();
        if (!packKey.equals(lastPackKey) || patchGen != lastPatchGen) {
            PROG_LOCS.clear();
            lastPackKey = packKey;
            lastPatchGen = patchGen;
        }

        boolean shadow = pass.name().startsWith("SHADOW_");
        boolean opaquePass = !shadow && layerIndex(pass) != 2;
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();
        CompiledPassCache cache = ensurePassCache(pass, groupBuckets, groupStyles);
        if (pass == Pass.TRANSLUCENT) {
            syncTranslucentTintGroups(cache, groupBuckets, groupStyles);
        }
        promoteDynamicStyledGroups(cache, groupStyles);
        if (!cache.eligible) return false;
        if (cache.buckets.length == 0) return true;

        var deformed = scene.deformed();
        boolean hasDeformed = !deformed.isEmpty();
        if (hasDeformed && outDeformedFallback == null) {
            for (Long defId : deformed.keySet()) {
                if (cache.liveGroups.containsKey(defId)) return false;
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
        long secVer = engine().sectionsVersion();
        int worldSize = worldPoses.size();
        double eyeCellXd = Math.floor(eyeX * INV_CELL_SIZE);
        double eyeCellYd = Math.floor(eyeY * INV_CELL_SIZE);
        double eyeCellZd = Math.floor(eyeZ * INV_CELL_SIZE);
        float eyeCellX = (float) eyeCellXd;
        float eyeCellY = (float) eyeCellYd;
        float eyeCellZ = (float) eyeCellZd;
        float eyeLocalX = (float) (eyeX - eyeCellXd * CELL_SIZE);
        float eyeLocalY = (float) (eyeY - eyeCellYd * CELL_SIZE);
        float eyeLocalZ = (float) (eyeZ - eyeCellZd * CELL_SIZE);
        Matrix4f activeProj = projection != null ? projection : RenderSystem.getProjectionMatrix();
        var window = Minecraft.getInstance().getWindow();
        boolean forceNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT;
        WorldLightVolume.Grid grid = volume != null ? volume.grid() : null;
        int volTexId = cachedVolTexId;

        int bucketLen = cache.buckets.length;
        ensureActiveScratch(bucketLen);

        // Phase 1: Pack O(groups) poses into aligned float[] + bulk upload + dispatch ALL compute culling under ONE barrier!
        int activeCount = 0;
        int boundCullProg = 0;
        boolean unstyledUniformsSet = false;
        boolean styledUniformsSet = false;
        boolean anyStyledDispatched = false;
        int qSlot = -1;
        boolean qStarted = false;
        try {
            for (int bi = 0; bi < bucketLen; bi++) {
                RenderTypeBucket bucket = cache.buckets[bi];
                if (bucket.livePartCount <= 0) continue;
                if (bucket.shouldCompact()) {
                    bucket.compact();
                }

                final boolean styled = bucket.styled;
                if (styled && !ensureStyledCullProgram()) {
                    if (boundCullProg != 0) {
                        unbindComputeSsbos(anyStyledDispatched);
                        GlStateManager._glUseProgram(0);
                    }
                    return false;
                }

                ArrayList<CompiledGroup> groups = bucket.groups;
                int gCount = groups.size();
                if (gCount <= 0) continue;

                // Resolve & cache shader + arena once per (RenderTypeBucket, packKey, patchGen, shadow)
                // so steady-state frames execute ZERO Phase 1 setupRenderState()/clearRenderState() calls!
                ShaderInstance shader;
                ProgLocs locs;
                IrisArena arena;
                boolean cacheHit = shadow
                        ? (packKey.equals(bucket.cachedShadowPackKey) && patchGen == bucket.cachedShadowPatchGen)
                        : (packKey.equals(bucket.cachedMainPackKey) && patchGen == bucket.cachedMainPatchGen);
                if (cacheHit) {
                    shader = shadow ? bucket.cachedShadowShader : bucket.cachedMainShader;
                    locs = shadow ? bucket.cachedShadowLocs : bucket.cachedMainLocs;
                    arena = shadow ? bucket.cachedShadowArena : bucket.cachedMainArena;
                    if (shader == null || locs == null || locs.locInstanced < 0 || arena == null) continue;
                } else {
                    bucket.type.setupRenderState();
                    try {
                        shader = RenderSystem.getShader();
                        locs = shader != null ? getProgLocs(shader.getId()) : null;
                    } finally {
                        bucket.type.clearRenderState();
                    }
                    arena = (shader != null && locs != null && locs.locInstanced >= 0)
                            ? ARENAS.computeIfAbsent(shader.getVertexFormat(), f -> new IrisArena(f, dsa))
                            : null;
                    if (shadow) {
                        bucket.cachedShadowPackKey = packKey;
                        bucket.cachedShadowPatchGen = patchGen;
                        bucket.cachedShadowShader = shader;
                        bucket.cachedShadowLocs = locs;
                        bucket.cachedShadowArena = arena;
                    } else {
                        bucket.cachedMainPackKey = packKey;
                        bucket.cachedMainPatchGen = patchGen;
                        bucket.cachedMainShader = shader;
                        bucket.cachedMainLocs = locs;
                        bucket.cachedMainArena = arena;
                    }
                    if (shader == null || locs == null || locs.locInstanced < 0 || arena == null) continue;
                }

                ArenaUploadState state = bucket.syncGpu(arena, dsa);
                if (state.uploadedPartCount <= 0 || state.modelCount <= 0) continue;

                boolean allFixed = bucket.fixedBucket && bucket.fixedGroupCount == bucket.liveGroupCount && bucket.liveGroupCount > 0;
                boolean bucketHasDeformed = false;
                if (hasDeformed && allFixed && !styled) {
                    for (Long dg : deformed.keySet()) {
                        if (bucket.groupIds.contains(dg)) {
                            bucketHasDeformed = true;
                            break;
                        }
                    }
                }
                boolean canUseStaticPose = allFixed && !styled && !bucketHasDeformed;
                long clearGen = ClientRenderState.engine().clearGeneration();
                boolean reuseStaticPose = canUseStaticPose
                        && state.staticPoseSlot >= 0
                        && state.staticPoseClearGen == clearGen;

                int groupFloats = gCount * GROUP_POSE_FLOATS;
                int groupBytes = gCount * GROUP_POSE_BYTES;
                int groupStyleFloats = styled ? gCount * STYLE_FLOATS : 0;
                int groupStyleBytes = styled ? gCount * STYLE_BYTES : 0;
                float[] arr = null;
                float[] styleArr = null;
                int activeGroups;
                boolean hasNormalGroup;
                boolean hasFlippedGroup;
                if (reuseStaticPose) {
                    if (hasFrustum && state.staticBounds.outside(frustumPlanes, eyeX, eyeY, eyeZ, shadow)) continue;
                    activeGroups = bucket.liveGroupCount;
                    hasNormalGroup = state.staticHasNormal;
                    hasFlippedGroup = state.staticHasFlipped;
                } else {
                    arr = ensureGroupPoseScratch(groupFloats);
                    styleArr = styled ? ensureGroupStyleScratch(groupStyleFloats) : null;
                    activeGroups = 0;
                    hasNormalGroup = false;
                    hasFlippedGroup = false;
                    int off = 0;
                    int styleOff = 0;
                    final float cullPad = shadow ? 4.0f : 2.5f;
                    for (int gi = 0; gi < gCount; gi++) {
                        CompiledGroup cg = groups.get(gi);
                        if (cg == null) {
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        if (hasDeformed && deformed.containsKey(cg.boxedGroupId)) {
                            if (outDeformedFallback != null) {
                                outDeformedFallback.add(cg.boxedGroupId);
                            }
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        Pose groupPose = worldPoses.get(cg.boxedGroupId);
                        if (groupPose == null) {
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        InstanceStyle gs = (!groupStyles.isEmpty() && (opaquePass || styled))
                                ? groupStyles.get(cg.boxedGroupId) : null;
                        if (opaquePass && gs != null && gs.isTranslucentTint()) {
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        if (cg.cachedPose != groupPose) {
                            cg.cachedPose = groupPose;
                            double gx = groupPose.x(), gy = groupPose.y(), gz = groupPose.z(), gw = groupPose.w();
                            double gsx = groupPose.sx(), gsy = groupPose.sy(), gsz = groupPose.sz();
                            Pose.Matrix3 cl = groupPose.customLinear();
                            if (gx != cg.qx || gy != cg.qy || gz != cg.qz || gw != cg.qw
                                    || gsx != cg.sx || gsy != cg.sy || gsz != cg.sz
                                    || !Objects.equals(cl, cg.cachedCustomLinear)) {
                                if (groupPose == Pose.IDENTITY || groupPose.isLinearIdentity()) {
                                    cg.r00 = 1f; cg.r10 = 0f; cg.r20 = 0f;
                                    cg.r01 = 0f; cg.r11 = 1f; cg.r21 = 0f;
                                    cg.r02 = 0f; cg.r12 = 0f; cg.r22 = 1f;
                                    cg.cachedMaxAbsScale = 1f;
                                    cg.cachedFlipsWinding = false;
                                } else {
                                    groupPose.writeLinear3x3(GROUP_ROT);
                                    cg.r00 = GROUP_ROT[0]; cg.r10 = GROUP_ROT[1]; cg.r20 = GROUP_ROT[2];
                                    cg.r01 = GROUP_ROT[3]; cg.r11 = GROUP_ROT[4]; cg.r21 = GROUP_ROT[5];
                                    cg.r02 = GROUP_ROT[6]; cg.r12 = GROUP_ROT[7]; cg.r22 = GROUP_ROT[8];
                                    cg.cachedMaxAbsScale = (float) Math.max(1.0, groupPose.maxAbsScale());
                                    cg.cachedFlipsWinding = groupPose.flipsWinding();
                                }
                                cg.qx = gx; cg.qy = gy; cg.qz = gz; cg.qw = gw;
                                cg.sx = gsx; cg.sy = gsy; cg.sz = gsz;
                                cg.cachedCustomLinear = cl;
                            }
                            Vec gt = groupPose.translation();
                            cg.tx = gt.x();
                            cg.ty = gt.y();
                            cg.tz = gt.z();
                            double cx = Math.floor(cg.tx * INV_CELL_SIZE);
                            double cy = Math.floor(cg.ty * INV_CELL_SIZE);
                            double cz = Math.floor(cg.tz * INV_CELL_SIZE);
                            cg.groupCellX = (float) cx;
                            cg.groupCellY = (float) cy;
                            cg.groupCellZ = (float) cz;
                            cg.groupLocalTx = (float) (cg.tx - cx * CELL_SIZE);
                            cg.groupLocalTy = (float) (cg.ty - cy * CELL_SIZE);
                            cg.groupLocalTz = (float) (cg.tz - cz * CELL_SIZE);
                        }
                        if (!canUseStaticPose && cg.resolvedArena != null && hasFrustum && cg.hasGroupBounds) {
                            // Zero-allocation group sphere frustum check for dynamic groups (static buckets stay camera-decoupled & GPU-culled!)
                            float relX = (float) (cg.tx - eyeX);
                            float relY = (float) (cg.ty - eyeY);
                            float relZ = (float) (cg.tz - eyeZ);
                            float lx = cg.groupCenterX, ly = cg.groupCenterY, lz = cg.groupCenterZ;
                            float rcx = cg.r00 * lx + cg.r01 * ly + cg.r02 * lz + relX;
                            float rcy = cg.r10 * lx + cg.r11 * ly + cg.r12 * lz + relY;
                            float rcz = cg.r20 * lx + cg.r21 * ly + cg.r22 * lz + relZ;
                            float groupR = cg.groupRadius * cg.cachedMaxAbsScale + cullPad;
                            boolean vis = shadow
                                    ? StandardGeometry.sphereInShadowFrustum(frustumPlanes, rcx, rcy, rcz, groupR)
                                    : StandardGeometry.sphereInFrustum(frustumPlanes, rcx, rcy, rcz, groupR);
                            if (!vis) {
                                arr[off + 15] = 0f;
                                off += GROUP_POSE_FLOATS;
                                styleOff += STYLE_FLOATS;
                                continue;
                            }
                        }
                        activeGroups++;
                        if (cg.cachedFlipsWinding) hasFlippedGroup = true;
                        else hasNormalGroup = true;
                        arr[off]      = cg.r00;        arr[off + 1]  = cg.r10;        arr[off + 2]  = cg.r20;        arr[off + 3]  = cg.groupLocalTx;
                        arr[off + 4]  = cg.r01;        arr[off + 5]  = cg.r11;        arr[off + 6]  = cg.r21;        arr[off + 7]  = cg.groupLocalTy;
                        arr[off + 8]  = cg.r02;        arr[off + 9]  = cg.r12;        arr[off + 10] = cg.r22;        arr[off + 11] = cg.groupLocalTz;
                        arr[off + 12] = cg.groupCellX; arr[off + 13] = cg.groupCellY; arr[off + 14] = cg.groupCellZ; arr[off + 15] = 1f;
                        if (styled) {
                            (gs != null ? gs : InstanceStyle.DEFAULT).writeFloats(styleArr, styleOff);
                        }
                        off += GROUP_POSE_FLOATS;
                        styleOff += STYLE_FLOATS;
                    }
                    if (activeGroups == 0) continue;
                }

                if (styled) {
                    ensureSeqStyleIdxVbo(dsa, state.totalInstSlots);
                }

                BucketGpuState gpu = state.gpu;
                int ringA = gpu.ringCursor;
                gpu.ringCursor = (ringA + 1) % RING_SLOTS;
                int gPoseBufId;
                int cmdBufId = gpu.activeCmdSsbo[ringA];
                int outInstBufId = gpu.visibleInstVbo[ringA];
                int cmdBytes = state.modelCount * CMD_BYTES;

                if (!qStarted) {
                    qSlot = acquireGpuQuerySlot(frame);
                    if (qSlot >= 0) {
                        glQueryCounter(gpuStartQ[qSlot], GL_TIMESTAMP);
                        qStarted = true;
                    }
                }

                if (reuseStaticPose) {
                    gPoseBufId = gpu.groupPoseSsbo[state.staticPoseSlot];
                } else {
                    gPoseBufId = gpu.groupPoseSsbo[ringA];
                    // Single bulk memcpy into direct ByteBuffer + DMA upload
                    ByteBuffer gBuf = ensureGroupPoseBuf(groupBytes);
                    groupPoseFloatView.clear();
                    groupPoseFloatView.put(arr, 0, groupFloats);
                    gBuf.position(0).limit(groupBytes);
                    uploadSubData(dsa, gPoseBufId, gBuf, groupBytes);
                    if (canUseStaticPose && activeGroups == bucket.liveGroupCount) {
                        state.staticPoseSlot = ringA;
                        state.staticPoseClearGen = clearGen;
                        state.staticHasNormal = hasNormalGroup;
                        state.staticHasFlipped = hasFlippedGroup;
                        state.staticBounds.reset();
                        for (var cg : groups) {
                            if (cg == null) continue;
                            float x = cg.groupCenterX, y = cg.groupCenterY, z = cg.groupCenterZ;
                            state.staticBounds.include(
                                    cg.tx + cg.r00 * x + cg.r01 * y + cg.r02 * z,
                                    cg.ty + cg.r10 * x + cg.r11 * y + cg.r12 * z,
                                    cg.tz + cg.r20 * x + cg.r21 * y + cg.r22 * z,
                                    cg.hasGroupBounds ? cg.groupRadius * cg.cachedMaxAbsScale : 0);
                        }
                    } else if (state.staticPoseSlot == ringA) {
                        state.invalidateStaticPose();
                    }
                }

                if (styled) {
                    ByteBuffer gsBuf = ensureGroupStyleBuf(groupStyleBytes);
                    groupStyleFloatView.clear();
                    groupStyleFloatView.put(styleArr, 0, groupStyleFloats);
                    gsBuf.position(0).limit(groupStyleBytes);
                    uploadSubData(dsa, gpu.groupStyleSsbo[ringA], gsBuf, groupStyleBytes);
                    anyStyledDispatched = true;
                }

                int wantProg = styled ? styledCullProgram : cullProgram;
                if (boundCullProg != wantProg) {
                    GlStateManager._glUseProgram(wantProg);
                    boundCullProg = wantProg;
                    if (styled) {
                        if (!styledUniformsSet) {
                            if (locStyledHasFrustum >= 0) glUniform1i(locStyledHasFrustum, hasFrustum ? 1 : 0);
                            if (locStyledShadow >= 0) glUniform1i(locStyledShadow, shadow ? 1 : 0);
                            if (locStyledPlanes >= 0 && hasFrustum) glUniform4fv(locStyledPlanes, frustumPlanes);
                            if (locStyledEyeCell >= 0) glUniform3f(locStyledEyeCell, eyeCellX, eyeCellY, eyeCellZ);
                            if (locStyledEyeLocal >= 0) glUniform3f(locStyledEyeLocal, eyeLocalX, eyeLocalY, eyeLocalZ);
                            styledUniformsSet = true;
                        }
                    } else {
                        if (!unstyledUniformsSet) {
                            if (locCullHasFrustum >= 0) glUniform1i(locCullHasFrustum, hasFrustum ? 1 : 0);
                            if (locCullShadow >= 0) glUniform1i(locCullShadow, shadow ? 1 : 0);
                            if (locCullPlanes >= 0 && hasFrustum) glUniform4fv(locCullPlanes, frustumPlanes);
                            if (locCullEyeCell >= 0) glUniform3f(locCullEyeCell, eyeCellX, eyeCellY, eyeCellZ);
                            if (locCullEyeLocal >= 0) glUniform3f(locCullEyeLocal, eyeLocalX, eyeLocalY, eyeLocalZ);
                            unstyledUniformsSet = true;
                        }
                    }
                }

                int locPartCount = styled ? locStyledPartCount : locCullPartCount;
                int locWinding = styled ? locStyledWindingSign : locCullWindingSign;
                int workGroups = (state.uploadedPartCount + 63) >>> 6;

                if (hasNormalGroup && hasFlippedGroup) {
                    // Rare mixed bucket: 1 pose/style upload, 2 winding-filtered dispatches so GL_CW/GL_CCW stays exact!
                    copyBuffer(dsa, gpu.templateCmdSsbo, cmdBufId, cmdBytes);
                    if (locPartCount >= 0) glUniform1ui(locPartCount, state.uploadedPartCount);
                    if (locWinding >= 0) glUniform1i(locWinding, 1);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, gpu.partSsbo);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, gPoseBufId);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, cmdBufId);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, outInstBufId);
                    if (styled) {
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, gpu.partStyleSsbo);
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, gpu.groupStyleSsbo[ringA]);
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, gpu.visibleStyleSsbo[ringA]);
                    }
                    glDispatchCompute(workGroups, 1, 1);

                    ensureActiveScratch(activeCount + 2);
                    activeBucketsScratch[activeCount] = bucket;
                    activeShadersScratch[activeCount] = shader;
                    activeLocsScratch[activeCount] = locs;
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = ringA;
                    activeMirroredScratch[activeCount] = bucket.mirrored;
                    activeCount++;

                    int ringB = gpu.ringCursor;
                    gpu.ringCursor = (ringB + 1) % RING_SLOTS;
                    copyBuffer(dsa, gpu.templateCmdSsbo, gpu.activeCmdSsbo[ringB], cmdBytes);
                    if (locWinding >= 0) glUniform1i(locWinding, -1);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, gpu.activeCmdSsbo[ringB]);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, gpu.visibleInstVbo[ringB]);
                    if (styled) {
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, gpu.visibleStyleSsbo[ringB]);
                    }
                    glDispatchCompute(workGroups, 1, 1);

                    activeBucketsScratch[activeCount] = bucket;
                    activeShadersScratch[activeCount] = shader;
                    activeLocsScratch[activeCount] = locs;
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = ringB;
                    activeMirroredScratch[activeCount] = !bucket.mirrored;
                    activeCount++;
                } else {
                    copyBuffer(dsa, gpu.templateCmdSsbo, cmdBufId, cmdBytes);
                    if (locPartCount >= 0) glUniform1ui(locPartCount, state.uploadedPartCount);
                    if (locWinding >= 0) glUniform1i(locWinding, 0);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, gpu.partSsbo);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, gPoseBufId);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, cmdBufId);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, outInstBufId);
                    if (styled) {
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, gpu.partStyleSsbo);
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, gpu.groupStyleSsbo[ringA]);
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, gpu.visibleStyleSsbo[ringA]);
                    }
                    glDispatchCompute(workGroups, 1, 1);

                    ensureActiveScratch(activeCount + 1);
                    activeBucketsScratch[activeCount] = bucket;
                    activeShadersScratch[activeCount] = shader;
                    activeLocsScratch[activeCount] = locs;
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = ringA;
                    activeMirroredScratch[activeCount] = hasFlippedGroup ? !bucket.mirrored : bucket.mirrored;
                    activeCount++;
                }
            }

            if (boundCullProg != 0) {
                unbindComputeSsbos(anyStyledDispatched);
                GlStateManager._glUseProgram(0);
            }
            if (activeCount == 0) {
                engine().ownership().recordFastHexieSubmitted(cache.totalEntries);
                return true;
            }

            // ONE single barrier covers ALL compute dispatches across all buckets in this pass!
            // Include GL_SHADER_STORAGE_BARRIER_BIT whenever any styled bucket wrote visibleStyleSsbo.
            int barrierBits = GL_COMMAND_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT;
            if (anyStyledDispatched) barrierBits |= GL_SHADER_STORAGE_BARRIER_BIT;
            glMemoryBarrier(barrierBits);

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
            boolean savedStyleSsbo = false;
            int prevStyleSsbo = 0;
            long prevStyleStart = 0L;
            long prevStyleSize = 0L;
            try {
                if (anyStyledDispatched) {
                    for (int ai = 0; ai < activeCount; ai++) {
                        if (activeLocsScratch[ai].locStyled >= 0) {
                            prevStyleSsbo = glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING, IrisInstancedPatcher.STYLE_SSBO_BINDING);
                            prevStyleStart = glGetInteger64i(GL_SHADER_STORAGE_BUFFER_START, IrisInstancedPatcher.STYLE_SSBO_BINDING);
                            prevStyleSize = glGetInteger64i(GL_SHADER_STORAGE_BUFFER_SIZE, IrisInstancedPatcher.STYLE_SSBO_BINDING);
                            savedStyleSsbo = true;
                            break;
                        }
                    }
                }
                float volOrigX = boundVol ? (float) (grid.x() - eyeX) : 0f;
                float volOrigY = boundVol ? (float) (grid.y() - eyeY) : 0f;
                float volOrigZ = boundVol ? (float) (grid.z() - eyeZ) : 0f;
                float volW = boundVol ? grid.width() : 0f;
                float volH = boundVol ? grid.height() : 0f;
                float volD = boundVol ? grid.depth() : 0f;

                int boundStyleSsboId = 0;
                int ai = 0;
                while (ai < activeCount) {
                    RenderTypeBucket firstBucket = activeBucketsScratch[ai];
                    RenderType groupType = firstBucket.type;
                    ShaderInstance shader = activeShadersScratch[ai];
                    ProgLocs locs = activeLocsScratch[ai];

                    int groupEnd = ai + 1;
                    while (groupEnd < activeCount
                            && activeBucketsScratch[groupEnd].type == groupType
                            && activeShadersScratch[groupEnd] == shader) {
                        groupEnd++;
                    }

                    groupType.setupRenderState();
                    if (forceNoCull) RenderSystem.disableCull();
                    try {
                        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, activeProj, window);
                        Uniform rawChunkOffset = shader.CHUNK_OFFSET;
                        if (rawChunkOffset != null && rawChunkOffset.getLocation() >= 0) {
                            rawChunkOffset.set(0f, 0f, 0f);
                        }
                        shader.apply();
                        boolean lastMirrored = false;
                        int lastStyledUniform = -1;
                        try {
                            glUniform1i(locs.locInstanced, 1);
                            if (locs.locBlockShade >= 0) {
                                boolean isBlockType = groupType == RenderType.solid()
                                        || groupType == RenderType.cutoutMipped()
                                        || groupType == RenderType.cutout()
                                        || groupType == RenderType.translucent();
                                glUniform1i(locs.locBlockShade, isBlockType ? 1 : 0);
                            }
                            if (locs.locTint >= 0) {
                                glUniform4f(locs.locTint, 1f, 1f, 1f, 1f);
                            }
                            if (locs.locLightVol >= 0 && boundVol) {
                                glUniform1i(locs.locLightVol, cachedVolUnit);
                                if (locs.locVolOrigin >= 0) glUniform3f(locs.locVolOrigin, volOrigX, volOrigY, volOrigZ);
                                if (locs.locVolSize >= 0) glUniform3f(locs.locVolSize, volW, volH, volD);
                            } else if (locs.locVolSize >= 0) {
                                glUniform3f(locs.locVolSize, 0f, 0f, 0f);
                            }

                            for (int bi = ai; bi < groupEnd; bi++) {
                                RenderTypeBucket bucket = activeBucketsScratch[bi];
                                IrisArena arena = activeArenasScratch[bi];
                                ArenaUploadState state = activeStatesScratch[bi];
                                int ring = activeRingScratch[bi];
                                boolean mirrored = activeMirroredScratch[bi];
                                BucketGpuState gpu = state.gpu;

                                boolean useStyleIdx = bucket.styled && locs.locStyled >= 0;
                                if (locs.locStyled >= 0) {
                                    int wantStyled = useStyleIdx ? 1 : 0;
                                    if (wantStyled != lastStyledUniform) {
                                        glUniform1i(locs.locStyled, wantStyled);
                                        lastStyledUniform = wantStyled;
                                    }
                                    if (anyStyledDispatched) {
                                        int styleBufId = useStyleIdx
                                                ? gpu.visibleStyleSsbo[ring]
                                                : ensureDefaultStyleSsbo(dsa);
                                        if (styleBufId != boundStyleSsboId) {
                                            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, IrisInstancedPatcher.STYLE_SSBO_BINDING, styleBufId);
                                            boundStyleSsboId = styleBufId;
                                        }
                                    }
                                }
                                if (mirrored != lastMirrored) {
                                    glFrontFace(mirrored ? GL_CW : GL_CCW);
                                    lastMirrored = mirrored;
                                }
                                arena.bindVao(gpu.visibleInstVbo[ring], 0, useStyleIdx, seqStyleIdxVbo, seqStyleIdxGen);
                                glBindBuffer(GL_DRAW_INDIRECT_BUFFER, gpu.activeCmdSsbo[ring]);
                                glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, state.modelCount, CMD_BYTES);
                                ClientRenderState.timings.mdiCommands += state.modelCount;
                                ClientRenderState.timings.mdiBuckets++;
                            }
                        } finally {
                            if (lastMirrored) glFrontFace(GL_CCW);
                            glUniform1i(locs.locInstanced, 0);
                            if (locs.locStyled >= 0) glUniform1i(locs.locStyled, 0);
                            if (locs.locBlockShade >= 0) glUniform1i(locs.locBlockShade, 0);
                            if (locs.locTint >= 0) glUniform4f(locs.locTint, 1f, 1f, 1f, 1f);
                            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
                            VertexBuffer.unbind();
                            shader.clear();
                        }
                    } finally {
                        groupType.clearRenderState();
                        if (shadow) RenderSystem.disableCull();
                        else if (forceNoCull) RenderSystem.enableCull();
                    }
                    ai = groupEnd;
                }
            } finally {
                if (savedStyleSsbo) {
                    if (prevStyleSsbo != 0 && prevStyleSize > 0L) {
                        glBindBufferRange(GL_SHADER_STORAGE_BUFFER, IrisInstancedPatcher.STYLE_SSBO_BINDING,
                                prevStyleSsbo, prevStyleStart, prevStyleSize);
                    } else {
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, IrisInstancedPatcher.STYLE_SSBO_BINDING,
                                prevStyleSsbo);
                    }
                }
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

        engine().ownership().recordFastHexieSubmitted(cache.totalEntries);
        return true;
    }

    private static void unbindComputeSsbos(boolean includeStyled) {
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, 0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, 0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, 0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, 0);
        if (includeStyled) {
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, 0);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, 0);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, 0);
        }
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
            int locStyled = locInst >= 0 ? glGetUniformLocation(prog, "hexie_Styled") : -1;
            int locBlockShade = locInst >= 0 ? glGetUniformLocation(prog, "hexie_BlockShade") : -1;
            int locTint = locInst >= 0 ? glGetUniformLocation(prog, "hexie_Tint") : -1;
            int locVol = locInst >= 0 ? glGetUniformLocation(prog, "hexie_LightVol") : -1;
            int locOrg = locInst >= 0 ? glGetUniformLocation(prog, "hexie_VolOrigin") : -1;
            int locSz = locInst >= 0 ? glGetUniformLocation(prog, "hexie_VolSize") : -1;
            locs = new ProgLocs(locInst, locStyled, locBlockShade, locTint, locVol, locOrg, locSz);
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

    private static float[] ensureGroupStyleScratch(int floats) {
        if (groupStyleScratch.length < floats) {
            groupStyleScratch = new float[Math.max(floats, Math.max(1024, groupStyleScratch.length * 2))];
        }
        return groupStyleScratch;
    }

    private static ByteBuffer ensureGroupStyleBuf(int bytes) {
        if (groupStyleBuf == null || groupStyleBuf.capacity() < bytes) {
            if (groupStyleBuf != null) MemoryUtil.memFree(groupStyleBuf);
            groupStyleBuf = MemoryUtil.memAlloc(Math.max(bytes, 4096)).order(ByteOrder.nativeOrder());
            groupStyleFloatView = groupStyleBuf.asFloatBuffer();
        }
        groupStyleBuf.clear().limit(bytes);
        return groupStyleBuf;
    }
}
