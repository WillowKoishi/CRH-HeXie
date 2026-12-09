package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.opengl.GL45C.*;

/**
 * FULL-Tier GL 4.5 GPU-Driven Compute-Culled True-Instanced MDI Renderer:
 * <ul>
 *   <li>Reuses {@link StandardGeometry}'s unified {@code fullArena} VBO + {@code fullIndexArena} IBO,
 *       {@code SharedGpuMesh} LOD pool, and {@code program}/{@code vao} directly — ZERO duplicate vertex VRAM.</li>
 *   <li>Keeps base SSBO strides tight ({@code INSTANCE_BYTES = 48B}, {@code GROUP_POSE_BYTES = 48B},
 *       {@code PART_BYTES = 80B}) and allocates/binds the compact 64B ({@link InstanceStyle#STD430_BYTES})
 *       auxiliary style SSBO + VAO binding 2 ({@code loc 8..11, divisor = 1}) ONLY on styled buckets so
 *       unstyled static world geometry retains full {@code fixedFast} speed and zero style bandwidth.</li>
 *   <li>Routes negative-determinant mirrored transforms ({@link Pose#flipsWinding()}) into dedicated
 *       mirrored-winding buckets rendered with {@code glFrontFace(GL_CW)} — NEVER disabling backface
 *       culling on {@code BLOCK_ATLAS}.</li>
 *   <li>Links and prewarms its GL 4.3 compute shaders via {@link ShaderBinaryCache} with zero VRAM
 *       allocation during startup {@link #prewarm()}.</li>
 * </ul>
 */
final class FullInstancedGeometry {
    private static final int INSTANCE_BYTES = 48;                  // 3 x vec4 (mat3 linear + vec3 camRelOffset)
    private static final int GROUP_POSE_BYTES = 48;                // 3 x vec4 (mat3 linear + vec3 camRelOffset)
    private static final int PART_BYTES = 80;                      // 4 x vec4 + 1 x uvec4 (std430)
    private static final int STYLE_BYTES = InstanceStyle.STD430_BYTES; // 64B: 4 x vec4 (std430), styled buckets ONLY
    private static final int STYLE_FLOATS = InstanceStyle.STD430_FLOATS; // 16 floats
    private static final int CMD_BYTES = 20;                       // DrawElementsIndirectCommand (5 x uint32)
    private static final int RING_SLOTS = 8;                       // 8-deep ring prevents GPU read/write hazards

    private static final String CULL_COMPUTE_SHADER = """
            #version 430 core
            layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

            struct PartRecord {
                vec4 l0;     // local linear col0, localTx
                vec4 l1;     // local linear col1, localTy
                vec4 l2;     // local linear col2, localTz
                vec4 sphere; // model-space bounding sphere (cx, cy, cz, radius)
                uvec4 meta;  // x = groupIdx, y = baseCmdIdx, z = lodCount (1..3), w = 0
            };

            struct GroupPoseData {
                vec4 g0;     // group linear col0, camRelTx (all 0 => absent/culled/deformed group)
                vec4 g1;     // group linear col1, camRelTy
                vec4 g2;     // group linear col2, camRelTz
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
            uniform int  u_WindingSign;
            uniform vec4 u_Planes[6];

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= u_PartCount) return;

                PartRecord p = parts[idx];
                GroupPoseData g = groups[p.meta.x];
                float gNorm2 = dot(g.g0.xyz, g.g0.xyz) + dot(g.g1.xyz, g.g1.xyz) + dot(g.g2.xyz, g.g2.xyz);
                if (gNorm2 < 1e-10) return;

                mat3 G = mat3(g.g0.xyz, g.g1.xyz, g.g2.xyz);
                if (u_WindingSign != 0) {
                    float gDet = dot(G[0], cross(G[1], G[2]));
                    if ((u_WindingSign > 0) ? (gDet < 0.0) : (gDet >= 0.0)) return;
                }
                vec3 gt = vec3(g.g0.w, g.g1.w, g.g2.w);
                mat3 L = mat3(p.l0.xyz, p.l1.xyz, p.l2.xyz);
                vec3 lt = vec3(p.l0.w, p.l1.w, p.l2.w);

                mat3 R = G * L;
                vec3 o = G * lt + gt;

                float r00 = dot(R[0], R[0]);
                float r11 = dot(R[1], R[1]);
                float r22 = dot(R[2], R[2]);
                float r01 = abs(dot(R[0], R[1]));
                float r02 = abs(dot(R[0], R[2]));
                float r12 = abs(dot(R[1], R[2]));
                float maxScale = sqrt(max(0.0, max(r00 + r01 + r02, max(r11 + r01 + r12, r22 + r02 + r12))));

                vec3 center = R * p.sphere.xyz + o;
                float radius = p.sphere.w * max(1.0, maxScale);
                if (u_HasFrustum != 0) {
                    float cullR = radius + 2.5;
                    if (dot(u_Planes[0].xyz, center) + u_Planes[0].w < -cullR) return;
                    if (dot(u_Planes[1].xyz, center) + u_Planes[1].w < -cullR) return;
                    if (dot(u_Planes[2].xyz, center) + u_Planes[2].w < -cullR) return;
                    if (dot(u_Planes[3].xyz, center) + u_Planes[3].w < -cullR) return;
                    if (dot(u_Planes[4].xyz, center) + u_Planes[4].w < -cullR) return;
                    if (dot(u_Planes[5].xyz, center) + u_Planes[5].w < -cullR) return;
                }

                uint lod = 0u;
                uint lodCount = p.meta.z;
                if (lodCount > 1u) {
                    float dist = max(1.0, length(center));
                    float proj = radius / dist;
                    if (lodCount >= 3u && proj < 0.04) lod = 2u;
                    else if (proj < 0.10) lod = 1u;
                }

                uint cmdIdx = p.meta.y + lod;
                uint slot = cmds[cmdIdx].baseInstance + atomicAdd(cmds[cmdIdx].instanceCount, 1u);
                outInst[slot].c0 = vec4(R[0], o.x);
                outInst[slot].c1 = vec4(R[1], o.y);
                outInst[slot].c2 = vec4(R[2], o.z);
            }
            """;

    private static final String CULL_STYLED_COMPUTE_SHADER = """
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
            uniform int  u_WindingSign;
            uniform vec4 u_Planes[6];

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= u_PartCount) return;

                PartRecord p = parts[idx];
                uint groupIdx = p.meta.x;
                GroupPoseData g = groups[groupIdx];
                float gNorm2 = dot(g.g0.xyz, g.g0.xyz) + dot(g.g1.xyz, g.g1.xyz) + dot(g.g2.xyz, g.g2.xyz);
                if (gNorm2 < 1e-10) return;

                mat3 G = mat3(g.g0.xyz, g.g1.xyz, g.g2.xyz);
                if (u_WindingSign != 0) {
                    float gDet = dot(G[0], cross(G[1], G[2]));
                    if ((u_WindingSign > 0) ? (gDet < 0.0) : (gDet >= 0.0)) return;
                }
                vec3 gt = vec3(g.g0.w, g.g1.w, g.g2.w);
                mat3 L = mat3(p.l0.xyz, p.l1.xyz, p.l2.xyz);
                vec3 lt = vec3(p.l0.w, p.l1.w, p.l2.w);

                mat3 R = G * L;
                vec3 o = G * lt + gt;

                float r00 = dot(R[0], R[0]);
                float r11 = dot(R[1], R[1]);
                float r22 = dot(R[2], R[2]);
                float r01 = abs(dot(R[0], R[1]));
                float r02 = abs(dot(R[0], R[2]));
                float r12 = abs(dot(R[1], R[2]));
                float maxScale = sqrt(max(0.0, max(r00 + r01 + r02, max(r11 + r01 + r12, r22 + r02 + r12))));

                vec3 center = R * p.sphere.xyz + o;
                float radius = p.sphere.w * max(1.0, maxScale);
                if (u_HasFrustum != 0) {
                    float cullR = radius + 2.5;
                    if (dot(u_Planes[0].xyz, center) + u_Planes[0].w < -cullR) return;
                    if (dot(u_Planes[1].xyz, center) + u_Planes[1].w < -cullR) return;
                    if (dot(u_Planes[2].xyz, center) + u_Planes[2].w < -cullR) return;
                    if (dot(u_Planes[3].xyz, center) + u_Planes[3].w < -cullR) return;
                    if (dot(u_Planes[4].xyz, center) + u_Planes[4].w < -cullR) return;
                    if (dot(u_Planes[5].xyz, center) + u_Planes[5].w < -cullR) return;
                }

                uint lod = 0u;
                uint lodCount = p.meta.z;
                if (lodCount > 1u) {
                    float dist = max(1.0, length(center));
                    float proj = radius / dist;
                    if (lodCount >= 3u && proj < 0.04) lod = 2u;
                    else if (proj < 0.10) lod = 1u;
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

                uint cmdIdx = p.meta.y + lod;
                uint slot = cmds[cmdIdx].baseInstance + atomicAdd(cmds[cmdIdx].instanceCount, 1u);
                outInst[slot].c0 = vec4(R[0], o.x);
                outInst[slot].c1 = vec4(R[1], o.y);
                outInst[slot].c2 = vec4(R[2], o.z);
                outStyle[slot].s0 = cs0;
                outStyle[slot].s1 = cs1;
                outStyle[slot].s2 = cs2;
                outStyle[slot].s3 = cs3;
            }
            """;

    private record BucketKey(ResourceLocation texLoc, boolean mirrored, boolean styled) {}

    private static final class CompiledPart {
        final StandardGeometry.SharedGpuMesh mesh;
        final Pose localPose;
        final InstanceStyle style;

        CompiledPart(StandardGeometry.SharedGpuMesh mesh, Pose localPose, InstanceStyle style) {
            this.mesh = mesh;
            this.localPose = localPose;
            this.style = style != null ? style : InstanceStyle.DEFAULT;
        }
    }

    private static boolean isFixedWorldGroup(long groupId) {
        int prefix = (int) (groupId >>> 32);
        return prefix == 0x48585300   // StaticShellSections (Pose.IDENTITY)
                || prefix == 0x48584F80 // DoorGroups settled world chunks (Pose.IDENTITY)
                || prefix == 0x48585080 // CouplerGroups settled world chunks (Pose.IDENTITY)
                || prefix == 0x48584D00 // MarkingGroups world chunks (Pose.IDENTITY)
                || prefix == 0x4858434E // ConsoleGroups world chunks (Pose.IDENTITY)
                || prefix == 0x48584400 // DecalGroups world decals
                || prefix == 0x48584300 // CutGroups world cuts
                || prefix == 0x48584600;// FreePlaceGroups world items
    }

    private static final class CompiledGroup {
        final long groupId;
        final Long boxedGroupId;
        final boolean staticWorld;
        final boolean fixedWorld;
        final CompiledPart[] parts;
        int bucketSlot = -1;
        Pose cachedPose;
        boolean cachedPresent;
        double qx = Double.NaN, qy, qz, qw;
        double sx = 1.0, sy = 1.0, sz = 1.0;
        Pose.Matrix3 cachedCustomLinear;
        float r0 = 1f, r1, r2, r3, r4 = 1f, r5, r6, r7, r8 = 1f;
        boolean cachedFlipsWinding;
        double px, py, pz;

        CompiledGroup(Long boxedGroupId, boolean staticWorld, boolean fixedWorldPose, CompiledPart[] parts) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.staticWorld = staticWorld;
            this.fixedWorld = fixedWorldPose || (staticWorld && isFixedWorldGroup(this.groupId));
            this.parts = parts;
        }
    }

    private static final class CmdModelInfo {
        final StandardGeometry.SharedGpuMesh mesh;
        final int baseCmdSlot;
        final int lodCount;
        int instanceCount;

        CmdModelInfo(StandardGeometry.SharedGpuMesh mesh, int baseCmdSlot, int lodCount) {
            this.mesh = mesh;
            this.baseCmdSlot = baseCmdSlot;
            this.lodCount = lodCount;
        }
    }

    private static final class TexBucket {
        final ResourceLocation texLoc;
        final boolean mirrored;
        final boolean styled;
        final ArrayList<CompiledGroup> groups = new ArrayList<>();
        final Map<StandardGeometry.SharedGpuMesh, CmdModelInfo> models = new IdentityHashMap<>();
        final ArrayList<CmdModelInfo> orderedModels = new ArrayList<>();
        int liveGroupCount;
        int tombstoneCount;
        int livePartCount;
        long compactEpoch = 1L;

        // Persistent GPU SSBOs + 8-deep ring for zero stalls (style buffers allocated ONLY when styled == true)
        int partSsbo;
        long partCap;
        int partStyleSsbo;
        long partStyleCap;
        int cmdTemplateSsbo;
        long cmdTemplateCap;
        final int[] groupPoseSsbo = new int[RING_SLOTS];
        final long[] groupPoseCap = new long[RING_SLOTS];
        final int[] groupStyleSsbo = new int[RING_SLOTS];
        final long[] groupStyleCap = new long[RING_SLOTS];
        final int[] cmdBuf = new int[RING_SLOTS];
        final long[] cmdCap = new long[RING_SLOTS];
        final int[] outInstBuf = new int[RING_SLOTS];
        final long[] outInstCap = new long[RING_SLOTS];
        final int[] outStyleBuf = new int[RING_SLOTS];
        final long[] outStyleCap = new long[RING_SLOTS];
        int ringCursor;

        long syncedCompactEpoch = Long.MIN_VALUE;
        int syncedGroupCount;
        long syncedWorldSecVer = Long.MIN_VALUE;
        int syncedWorldSize = -1;
        int uploadedPartCount;
        int totalCmdCount;
        int totalInstSlots;
        int cachedTexId;

        TexBucket(ResourceLocation texLoc, boolean mirrored, boolean styled) {
            this.texLoc = texLoc;
            this.mirrored = mirrored;
            this.styled = styled;
        }

        void addGroup(CompiledGroup cg) {
            cg.bucketSlot = groups.size();
            groups.add(cg);
            liveGroupCount++;
            livePartCount += cg.parts.length;
            syncedWorldSecVer = Long.MIN_VALUE;
        }

        void removeGroup(CompiledGroup cg) {
            int slot = cg.bucketSlot;
            if (slot >= 0 && slot < groups.size() && groups.get(slot) == cg) {
                groups.set(slot, null);
                cg.bucketSlot = -1;
                liveGroupCount--;
                tombstoneCount++;
                livePartCount -= cg.parts.length;
                syncedWorldSecVer = Long.MIN_VALUE;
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
            syncedWorldSecVer = Long.MIN_VALUE;
        }

        void syncGpu() {
            if (livePartCount <= 0) {
                uploadedPartCount = 0;
                totalCmdCount = 0;
                totalInstSlots = 0;
                syncedCompactEpoch = compactEpoch;
                syncedGroupCount = groups.size();
                return;
            }
            boolean fullRebuild = syncedCompactEpoch != compactEpoch || syncedGroupCount > groups.size();
            if (!fullRebuild && syncedGroupCount == groups.size()) return;

            int startGroupIdx;
            if (fullRebuild) {
                models.clear();
                orderedModels.clear();
                uploadedPartCount = 0;
                totalCmdCount = 0;
                startGroupIdx = 0;
            } else {
                startGroupIdx = syncedGroupCount;
            }

            int deltaParts = 0;
            for (int g = startGroupIdx, gs = groups.size(); g < gs; g++) {
                CompiledGroup cg = groups.get(g);
                if (cg == null) continue;
                deltaParts += cg.parts.length;
                for (int p = 0; p < cg.parts.length; p++) {
                    StandardGeometry.SharedGpuMesh sm = cg.parts[p].mesh;
                    CmdModelInfo info = models.get(sm);
                    if (info == null) {
                        int lc = Math.clamp(sm.lodCount, 1, 3);
                        info = new CmdModelInfo(sm, totalCmdCount, lc);
                        models.put(sm, info);
                        orderedModels.add(info);
                        totalCmdCount += lc;
                    }
                    info.instanceCount++;
                }
            }

            int prevPartCount = uploadedPartCount;
            int nextPartTotal = prevPartCount + deltaParts;
            long partBytesTotal = (long) nextPartTotal * PART_BYTES;
            if (partSsbo == 0) partSsbo = glCreateBuffers();
            if (partBytesTotal > partCap) {
                long newCap = Math.max(partBytesTotal, Math.max(65536L, partCap * 2L));
                int newBuf = glCreateBuffers();
                glNamedBufferData(newBuf, newCap, GL_DYNAMIC_DRAW);
                if (!fullRebuild && prevPartCount > 0) {
                    glCopyNamedBufferSubData(partSsbo, newBuf, 0L, 0L, (long) prevPartCount * PART_BYTES);
                }
                glDeleteBuffers(partSsbo);
                partSsbo = newBuf;
                partCap = newCap;
            } else if (fullRebuild && partCap > 0L) {
                // Orphan before offset-0 rewrite so in-flight compute shaders never stall
                glNamedBufferData(partSsbo, partCap, GL_DYNAMIC_DRAW);
            }

            if (styled) {
                long partStyleBytesTotal = (long) nextPartTotal * STYLE_BYTES;
                if (partStyleSsbo == 0) partStyleSsbo = glCreateBuffers();
                if (partStyleBytesTotal > partStyleCap) {
                    long newCap = Math.max(partStyleBytesTotal, Math.max(4096L, partStyleCap * 2L));
                    int newBuf = glCreateBuffers();
                    glNamedBufferData(newBuf, newCap, GL_DYNAMIC_DRAW);
                    if (!fullRebuild && prevPartCount > 0) {
                        glCopyNamedBufferSubData(partStyleSsbo, newBuf, 0L, 0L, (long) prevPartCount * STYLE_BYTES);
                    }
                    glDeleteBuffers(partStyleSsbo);
                    partStyleSsbo = newBuf;
                    partStyleCap = newCap;
                } else if (fullRebuild && partStyleCap > 0L) {
                    glNamedBufferData(partStyleSsbo, partStyleCap, GL_DYNAMIC_DRAW);
                }
            }

            if (deltaParts > 0) {
                int deltaBytes = deltaParts * PART_BYTES;
                ByteBuffer buf = ensurePackBuf(deltaBytes);
                buf.clear();
                for (int g = startGroupIdx, gs = groups.size(); g < gs; g++) {
                    CompiledGroup cg = groups.get(g);
                    if (cg == null) continue;
                    for (int p = 0; p < cg.parts.length; p++) {
                        CompiledPart cp = cg.parts[p];
                        Pose lp = cp.localPose;
                        if (lp == Pose.IDENTITY || lp.isLinearIdentity()) {
                            Vec t = lp.translation();
                            buf.putFloat(1f).putFloat(0f).putFloat(0f).putFloat((float) t.x());
                            buf.putFloat(0f).putFloat(1f).putFloat(0f).putFloat((float) t.y());
                            buf.putFloat(0f).putFloat(0f).putFloat(1f).putFloat((float) t.z());
                        } else {
                            lp.writeLinear3x3(PART_ROT);
                            Vec t = lp.translation();
                            buf.putFloat(PART_ROT[0]).putFloat(PART_ROT[1]).putFloat(PART_ROT[2]).putFloat((float) t.x());
                            buf.putFloat(PART_ROT[3]).putFloat(PART_ROT[4]).putFloat(PART_ROT[5]).putFloat((float) t.y());
                            buf.putFloat(PART_ROT[6]).putFloat(PART_ROT[7]).putFloat(PART_ROT[8]).putFloat((float) t.z());
                        }
                        StandardGeometry.SharedGpuMesh sm = cp.mesh;
                        CmdModelInfo info = models.get(sm);
                        buf.putFloat(sm.centerX).putFloat(sm.centerY).putFloat(sm.centerZ).putFloat(sm.radius);
                        buf.putInt(g).putInt(info.baseCmdSlot).putInt(info.lodCount).putInt(0);
                    }
                }
                buf.flip();
                glNamedBufferSubData(partSsbo, (long) prevPartCount * PART_BYTES, buf);

                if (styled) {
                    int deltaStyleBytes = deltaParts * STYLE_BYTES;
                    ByteBuffer sbuf = ensurePackBuf(deltaStyleBytes);
                    sbuf.clear();
                    for (int g = startGroupIdx, gs = groups.size(); g < gs; g++) {
                        CompiledGroup cg = groups.get(g);
                        if (cg == null) continue;
                        for (int p = 0; p < cg.parts.length; p++) {
                            cg.parts[p].style.writeStd430(sbuf);
                        }
                    }
                    sbuf.flip();
                    glNamedBufferSubData(partStyleSsbo, (long) prevPartCount * STYLE_BYTES, sbuf);
                }

                uploadedPartCount = nextPartTotal;
            }

            // Rebuild DrawCmd template SSBO (tiny: ~100..400 commands = 2..8 KB)
            int cmdBytesTotal = totalCmdCount * CMD_BYTES;
            ByteBuffer cbuf = ensurePackBuf(cmdBytesTotal);
            cbuf.clear();
            int baseInst = 0;
            for (int i = 0, ms = orderedModels.size(); i < ms; i++) {
                CmdModelInfo info = orderedModels.get(i);
                StandardGeometry.SharedGpuMesh sm = info.mesh;
                int cap = info.instanceCount;
                for (int lod = 0; lod < info.lodCount; lod++) {
                    int idxCount = sm.lodIndexCount[lod];
                    int firstIdx = sm.iboFirst + sm.lodIndexOffset[lod];
                    cbuf.putInt(idxCount).putInt(0).putInt(firstIdx).putInt(sm.vboFirst).putInt(baseInst);
                    baseInst += cap;
                }
            }
            cbuf.flip();
            totalInstSlots = baseInst;
            if (cmdTemplateSsbo == 0) cmdTemplateSsbo = glCreateBuffers();
            if (cmdBytesTotal > cmdTemplateCap) {
                long newCap = Math.max(cmdBytesTotal, Math.max(4096L, cmdTemplateCap * 2L));
                glNamedBufferData(cmdTemplateSsbo, newCap, GL_DYNAMIC_DRAW);
                cmdTemplateCap = newCap;
            } else if (cmdTemplateCap > 0L) {
                // Orphan before offset-0 rewrite so previous frames' glCopyNamedBufferSubData never stalls
                glNamedBufferData(cmdTemplateSsbo, cmdTemplateCap, GL_DYNAMIC_DRAW);
            }
            glNamedBufferSubData(cmdTemplateSsbo, 0L, cbuf);

            syncedCompactEpoch = compactEpoch;
            syncedGroupCount = groups.size();
        }

        int ensureRingSlot(long groupPoseBytes, long groupStyleBytes, long cmdBytes, long outInstBytes, long outStyleBytes) {
            int s = ringCursor;
            ringCursor = (ringCursor + 1) % RING_SLOTS;
            if (groupPoseBytes > 0L) {
                if (groupPoseSsbo[s] == 0) groupPoseSsbo[s] = glCreateBuffers();
                if (groupPoseBytes > groupPoseCap[s]) {
                    long cap = Math.max(groupPoseBytes, Math.max(4096L, groupPoseCap[s] * 2L));
                    glNamedBufferData(groupPoseSsbo[s], cap, GL_STREAM_DRAW);
                    groupPoseCap[s] = cap;
                }
            }
            if (styled && groupStyleBytes > 0L) {
                if (groupStyleSsbo[s] == 0) groupStyleSsbo[s] = glCreateBuffers();
                if (groupStyleBytes > groupStyleCap[s]) {
                    long cap = Math.max(groupStyleBytes, Math.max(4096L, groupStyleCap[s] * 2L));
                    glNamedBufferData(groupStyleSsbo[s], cap, GL_STREAM_DRAW);
                    groupStyleCap[s] = cap;
                }
            }
            if (cmdBuf[s] == 0) cmdBuf[s] = glCreateBuffers();
            if (cmdBytes > cmdCap[s]) {
                long cap = Math.max(cmdBytes, Math.max(4096L, cmdCap[s] * 2L));
                glNamedBufferData(cmdBuf[s], cap, GL_DYNAMIC_DRAW);
                cmdCap[s] = cap;
            }
            if (outInstBuf[s] == 0) outInstBuf[s] = glCreateBuffers();
            if (outInstBytes > outInstCap[s]) {
                long cap = Math.max(outInstBytes, Math.max(65536L, outInstCap[s] * 2L));
                glNamedBufferData(outInstBuf[s], cap, GL_DYNAMIC_DRAW);
                outInstCap[s] = cap;
            }
            if (styled && outStyleBytes > 0L) {
                if (outStyleBuf[s] == 0) outStyleBuf[s] = glCreateBuffers();
                if (outStyleBytes > outStyleCap[s]) {
                    long cap = Math.max(outStyleBytes, Math.max(8192L, outStyleCap[s] * 2L));
                    glNamedBufferData(outStyleBuf[s], cap, GL_DYNAMIC_DRAW);
                    outStyleCap[s] = cap;
                }
            }
            return s;
        }

        void dispose() {
            if (partSsbo != 0) { glDeleteBuffers(partSsbo); partSsbo = 0; partCap = 0; }
            if (partStyleSsbo != 0) { glDeleteBuffers(partStyleSsbo); partStyleSsbo = 0; partStyleCap = 0; }
            if (cmdTemplateSsbo != 0) { glDeleteBuffers(cmdTemplateSsbo); cmdTemplateSsbo = 0; cmdTemplateCap = 0; }
            for (int i = 0; i < RING_SLOTS; i++) {
                if (groupPoseSsbo[i] != 0) { glDeleteBuffers(groupPoseSsbo[i]); groupPoseSsbo[i] = 0; groupPoseCap[i] = 0; }
                if (groupStyleSsbo[i] != 0) { glDeleteBuffers(groupStyleSsbo[i]); groupStyleSsbo[i] = 0; groupStyleCap[i] = 0; }
                if (cmdBuf[i] != 0) { glDeleteBuffers(cmdBuf[i]); cmdBuf[i] = 0; cmdCap[i] = 0; }
                if (outInstBuf[i] != 0) { glDeleteBuffers(outInstBuf[i]); outInstBuf[i] = 0; outInstCap[i] = 0; }
                if (outStyleBuf[i] != 0) { glDeleteBuffers(outStyleBuf[i]); outStyleBuf[i] = 0; outStyleCap[i] = 0; }
            }
            groups.clear();
            models.clear();
            orderedModels.clear();
            liveGroupCount = tombstoneCount = livePartCount = 0;
            uploadedPartCount = totalCmdCount = totalInstSlots = 0;
            cachedTexId = 0;
            syncedCompactEpoch = Long.MIN_VALUE;
            syncedGroupCount = 0;
            compactEpoch++;
        }
    }

    private static final class GroupContrib {
        final RendererBackend.Section section;
        final Map<BucketKey, CompiledGroup> byBucket;
        final StandardGeometry.PassEntry[] nonSharedEntries;
        final int totalEntries;
        boolean hasUnstyledBucket;

        GroupContrib(RendererBackend.Section section,
                     Map<BucketKey, CompiledGroup> byBucket,
                     StandardGeometry.PassEntry[] nonSharedEntries,
                     int totalEntries,
                     boolean hasUnstyledBucket) {
            this.section = section;
            this.byBucket = byBucket;
            this.nonSharedEntries = nonSharedEntries;
            this.totalEntries = totalEntries;
            this.hasUnstyledBucket = hasUnstyledBucket;
        }
    }

    private static final class LayerCache {
        long sectionsVersion = Long.MIN_VALUE;
        long paintTexRevision = Long.MIN_VALUE;
        long dynamicTexRevision = Long.MIN_VALUE;
        int totalSharedEntries;
        final Map<Long, GroupContrib> liveGroups = new HashMap<>();
        final Map<BucketKey, TexBucket> bucketMap = new LinkedHashMap<>();
        final Map<Long, StandardGeometry.PassEntry[]> nonSharedMap = new LinkedHashMap<>();
        TexBucket[] buckets = new TexBucket[0];
        boolean bucketsDirty;

        void dispose() {
            for (var b : bucketMap.values()) b.dispose();
            bucketMap.clear();
            liveGroups.clear();
            nonSharedMap.clear();
            buckets = new TexBucket[0];
            totalSharedEntries = 0;
            sectionsVersion = Long.MIN_VALUE;
            paintTexRevision = Long.MIN_VALUE;
            dynamicTexRevision = Long.MIN_VALUE;
            bucketsDirty = false;
        }
    }

    private static final LayerCache[] LAYER_CACHES = {
            new LayerCache(), new LayerCache(), new LayerCache()
    };

    private static int cullProgram;
    private static boolean cullCompileFailed;
    private static int locCullPartCount = -1, locCullHasFrustum = -1, locCullWindingSign = -1, locCullPlanes = -1;

    private static int styledCullProgram;
    private static boolean styledCullCompileFailed;
    private static int locStyledPartCount = -1, locStyledHasFrustum = -1, locStyledWindingSign = -1, locStyledPlanes = -1;

    private static int configuredStyleVao;

    private static ByteBuffer packBuf;
    private static ByteBuffer groupPoseBuf;
    private static FloatBuffer groupPoseFloatView;
    private static float[] groupPoseScratch = new float[4096];
    private static ByteBuffer groupStyleBuf;
    private static FloatBuffer groupStyleFloatView;
    private static float[] groupStyleScratch = new float[0];
    private static int[] activeBucketIdxScratch = new int[16];
    private static int[] activeRingSlotsScratch = new int[16];
    private static int[] activeTexIdsScratch = new int[16];
    private static boolean[] activeMirroredScratch = new boolean[16];
    private static final float[] GROUP_ROT = new float[9];
    private static final float[] PART_ROT = new float[9];

    private FullInstancedGeometry() {}

    /**
     * Startup shader-binary prewarm ONLY: compiles and caches compute program binaries via
     * {@link ShaderBinaryCache} without allocating any VAO, SSBO, or GPU mesh arena.
     */
    static void prewarm() {
        ShaderBinaryCache.prewarmCompute("hexie_full_cull", CULL_COMPUTE_SHADER);
        ShaderBinaryCache.prewarmCompute("hexie_full_cull_styled", CULL_STYLED_COMPUTE_SHADER);
    }

    static boolean isSupported() {
        return !cullCompileFailed && ensureCullShader();
    }

    private static boolean ensureCullShader() {
        if (cullProgram != 0) return true;
        if (cullCompileFailed) return false;
        int p = ShaderBinaryCache.linkCompute("hexie_full_cull", CULL_COMPUTE_SHADER);
        if (p == 0) {
            cullCompileFailed = true;
            return false;
        }
        cullProgram = p;
        locCullPartCount = glGetUniformLocation(p, "u_PartCount");
        locCullHasFrustum = glGetUniformLocation(p, "u_HasFrustum");
        locCullWindingSign = glGetUniformLocation(p, "u_WindingSign");
        locCullPlanes = glGetUniformLocation(p, "u_Planes");
        return true;
    }

    private static boolean ensureStyledCullShader() {
        if (styledCullProgram != 0) return true;
        if (styledCullCompileFailed) return false;
        int p = ShaderBinaryCache.linkCompute("hexie_full_cull_styled", CULL_STYLED_COMPUTE_SHADER);
        if (p == 0) {
            styledCullCompileFailed = true;
            return false;
        }
        styledCullProgram = p;
        locStyledPartCount = glGetUniformLocation(p, "u_PartCount");
        locStyledHasFrustum = glGetUniformLocation(p, "u_HasFrustum");
        locStyledWindingSign = glGetUniformLocation(p, "u_WindingSign");
        locStyledPlanes = glGetUniformLocation(p, "u_Planes");
        return true;
    }

    private static void ensureStyleVaoFormat(int vao) {
        if (vao == 0 || vao == configuredStyleVao) return;
        glVertexArrayAttribFormat(vao, 8, 4, GL_FLOAT, false, 0);
        glVertexArrayAttribBinding(vao, 8, 2);
        glVertexArrayAttribFormat(vao, 9, 4, GL_FLOAT, false, 16);
        glVertexArrayAttribBinding(vao, 9, 2);
        glVertexArrayAttribFormat(vao, 10, 4, GL_FLOAT, false, 32);
        glVertexArrayAttribBinding(vao, 10, 2);
        glVertexArrayAttribFormat(vao, 11, 4, GL_FLOAT, false, 48);
        glVertexArrayAttribBinding(vao, 11, 2);
        glVertexArrayBindingDivisor(vao, 2, 1);
        configuredStyleVao = vao;
    }

    private static void resetDefaultStyleAttribs(int vao) {
        glDisableVertexArrayAttrib(vao, 8);
        glDisableVertexArrayAttrib(vao, 9);
        glDisableVertexArrayAttrib(vao, 10);
        glDisableVertexArrayAttrib(vao, 11);
        glVertexArrayVertexBuffer(vao, 2, 0, 0L, STYLE_BYTES);
        glVertexAttrib4f(8, 1f, 1f, 1f, 1f);
        glVertexAttrib4f(9, 0f, 0f, 1f, 1f);
        glVertexAttrib4f(10, 0f, -1f, -1f, -1f);
        glVertexAttrib4f(11, 0f, 0f, 0f, 0f);
    }

    private static ByteBuffer ensurePackBuf(int bytes) {
        if (packBuf == null || packBuf.capacity() < bytes) {
            if (packBuf != null) MemoryUtil.memFree(packBuf);
            packBuf = MemoryUtil.memAlloc(Math.max(bytes, 65536)).order(ByteOrder.nativeOrder());
        }
        return packBuf;
    }

    private static ByteBuffer ensureGroupPoseBuf(int bytes) {
        if (groupPoseBuf == null || groupPoseBuf.capacity() < bytes) {
            if (groupPoseBuf != null) MemoryUtil.memFree(groupPoseBuf);
            groupPoseBuf = MemoryUtil.memAlloc(Math.max(bytes, 16384)).order(ByteOrder.nativeOrder());
            groupPoseFloatView = groupPoseBuf.asFloatBuffer();
        }
        return groupPoseBuf;
    }

    private static float[] ensureGroupPoseScratch(int floats) {
        if (groupPoseScratch.length < floats) {
            groupPoseScratch = new float[Math.max(floats, groupPoseScratch.length * 2)];
        }
        return groupPoseScratch;
    }

    private static ByteBuffer ensureGroupStyleBuf(int bytes) {
        if (groupStyleBuf == null || groupStyleBuf.capacity() < bytes) {
            if (groupStyleBuf != null) MemoryUtil.memFree(groupStyleBuf);
            groupStyleBuf = MemoryUtil.memAlloc(Math.max(bytes, 4096)).order(ByteOrder.nativeOrder());
            groupStyleFloatView = groupStyleBuf.asFloatBuffer();
        }
        return groupStyleBuf;
    }

    private static float[] ensureGroupStyleScratch(int floats) {
        if (groupStyleScratch.length < floats) {
            groupStyleScratch = new float[Math.max(floats, Math.max(1024, groupStyleScratch.length * 2))];
        }
        return groupStyleScratch;
    }

    private static void ensureActiveScratch(int needed) {
        if (activeBucketIdxScratch.length >= needed) return;
        int n = Math.max(needed, activeBucketIdxScratch.length * 2);
        activeBucketIdxScratch = Arrays.copyOf(activeBucketIdxScratch, n);
        activeRingSlotsScratch = Arrays.copyOf(activeRingSlotsScratch, n);
        activeTexIdsScratch = Arrays.copyOf(activeTexIdsScratch, n);
        activeMirroredScratch = Arrays.copyOf(activeMirroredScratch, n);
    }

    private static int layerIndex(Pass pass) {
        return switch (pass) {
            case CUTOUT -> 1;
            case TRANSLUCENT -> 2;
            default -> 0;
        };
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

    private static void syncLayerCache(LayerCache cache, Pass pass, RendererBackend.Snapshot scene, float defaultSky) {
        long ver = ClientRenderState.engine().sectionsVersion();
        long paintRev = BakedPaintTextureCache.revision();
        long dynTexRev = StandardGeometry.dynamicTextureRevision();
        if (cache.dynamicTexRevision != dynTexRev) {
            cache.dynamicTexRevision = dynTexRev;
            for (var b : cache.bucketMap.values()) b.cachedTexId = 0;
        }
        boolean paintChanged = cache.paintTexRevision != paintRev;
        if (cache.sectionsVersion == ver && !paintChanged) return;
        cache.sectionsVersion = ver;
        cache.paintTexRevision = paintRev;
        int layerIdx = layerIndex(pass);
        Map<Long, StandardGeometry.GroupBucketCache> groupMap = StandardGeometry.groupBucketsView(scene);
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();

        // 1. Remove departed, modified, or paint-texture-invalidated groups
        if (!cache.liveGroups.isEmpty()) {
            var it = cache.liveGroups.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                StandardGeometry.GroupBucketCache cur = groupMap.get(e.getKey());
                GroupContrib prev = e.getValue();
                if (cur == null || cur.section != prev.section
                        || (paintChanged && hasPaintMaterial(cur.entriesForLayer(layerIdx)))) {
                    removeContrib(cache, e.getKey(), prev);
                    it.remove();
                }
            }
        }

        // 2. Add newly arrived or updated groups
        for (var e : groupMap.entrySet()) {
            Long boxedGid = e.getKey();
            StandardGeometry.GroupBucketCache gc = e.getValue();
            GroupContrib prev = cache.liveGroups.get(boxedGid);
            if (prev != null && prev.section == gc.section) continue;
            StandardGeometry.PassEntry[] entries = gc.entriesForLayer(layerIdx);
            if (entries.length == 0) {
                if (prev != null) {
                    removeContrib(cache, boxedGid, prev);
                    cache.liveGroups.remove(boxedGid);
                }
                continue;
            }
            if (prev != null) {
                removeContrib(cache, boxedGid, prev);
            }
            InstanceStyle gStyle = groupStyles.isEmpty() ? null : groupStyles.get(boxedGid);
            boolean groupHasStyle = gStyle != null && !gStyle.isDefault();
            GroupContrib next = buildGroupContrib(boxedGid, gc.section, entries, pass, defaultSky, groupHasStyle);
            addContrib(cache, boxedGid, next);
            cache.liveGroups.put(boxedGid, next);
        }

        // 3. Compact tombstoned buckets & refresh array
        compactAndRefreshBuckets(cache);
    }

    /**
     * Promotes ONLY groups that acquired a dynamic {@link InstanceStyle} in {@code scene.groupStyles()}
     * into styled buckets, isolating them completely so unstyled static world buckets never lose {@code fixedFast}.
     */
    private static void promoteDynamicStyledGroups(LayerCache cache, Map<Long, InstanceStyle> groupStyles) {
        if (groupStyles.isEmpty()) return;
        boolean promotedAny = false;
        for (var e : groupStyles.entrySet()) {
            InstanceStyle st = e.getValue();
            if (st == null || st.isDefault()) continue;
            GroupContrib contrib = cache.liveGroups.get(e.getKey());
            if (contrib == null || !contrib.hasUnstyledBucket) continue;

            List<BucketKey> toPromote = null;
            for (BucketKey key : contrib.byBucket.keySet()) {
                if (!key.styled()) {
                    if (toPromote == null) toPromote = new ArrayList<>(2);
                    toPromote.add(key);
                }
            }
            if (toPromote != null) {
                for (int i = 0; i < toPromote.size(); i++) {
                    BucketKey oldKey = toPromote.get(i);
                    CompiledGroup cg = contrib.byBucket.remove(oldKey);
                    if (cg == null) continue;
                    TexBucket oldBucket = cache.bucketMap.get(oldKey);
                    if (oldBucket != null) oldBucket.removeGroup(cg);

                    BucketKey newKey = new BucketKey(oldKey.texLoc(), oldKey.mirrored(), true);
                    TexBucket newBucket = cache.bucketMap.get(newKey);
                    if (newBucket == null) {
                        newBucket = new TexBucket(newKey.texLoc(), newKey.mirrored(), true);
                        cache.bucketMap.put(newKey, newBucket);
                        cache.bucketsDirty = true;
                    }
                    CompiledGroup existingStyled = contrib.byBucket.get(newKey);
                    if (existingStyled != null) {
                        newBucket.removeGroup(existingStyled);
                        CompiledPart[] mergedParts = new CompiledPart[existingStyled.parts.length + cg.parts.length];
                        System.arraycopy(existingStyled.parts, 0, mergedParts, 0, existingStyled.parts.length);
                        System.arraycopy(cg.parts, 0, mergedParts, existingStyled.parts.length, cg.parts.length);
                        CompiledGroup merged = new CompiledGroup(
                                cg.boxedGroupId, cg.staticWorld, cg.fixedWorld, mergedParts);
                        newBucket.addGroup(merged);
                        contrib.byBucket.put(newKey, merged);
                    } else {
                        newBucket.addGroup(cg);
                        contrib.byBucket.put(newKey, cg);
                    }
                    promotedAny = true;
                }
            }
            contrib.hasUnstyledBucket = false;
        }
        if (promotedAny) {
            compactAndRefreshBuckets(cache);
        }
    }

    private static void compactAndRefreshBuckets(LayerCache cache) {
        var bit = cache.bucketMap.values().iterator();
        while (bit.hasNext()) {
            TexBucket b = bit.next();
            if (b.livePartCount <= 0) {
                b.dispose();
                bit.remove();
                cache.bucketsDirty = true;
            } else if (b.shouldCompact()) {
                b.compact();
            }
        }
        if (cache.bucketsDirty) {
            cache.buckets = cache.bucketMap.values().toArray(TexBucket[]::new);
            cache.bucketsDirty = false;
        }
    }

    private static boolean hasPaintMaterial(StandardGeometry.PassEntry[] entries) {
        if (entries == null) return false;
        for (int i = 0; i < entries.length; i++) {
            if (BakedPaintTextureCache.isPaintMaterial(entries[i].mesh().material())) {
                return true;
            }
        }
        return false;
    }

    private static GroupContrib buildGroupContrib(Long boxedGid, RendererBackend.Section section,
                                                  StandardGeometry.PassEntry[] entries, Pass pass,
                                                  float defaultSky, boolean groupHasStyle) {
        Map<BucketKey, ArrayList<CompiledPart>> byBucketTmp = null;
        ArrayList<StandardGeometry.PassEntry> nonShared = null;
        int sharedCount = 0;
        boolean hasUnstyled = false;
        for (int i = 0; i < entries.length; i++) {
            StandardGeometry.PassEntry pe = entries[i];
            if (pe.sharedCompiled() == null) {
                if (nonShared == null) nonShared = new ArrayList<>(4);
                nonShared.add(pe);
                continue;
            }
            StandardGeometry.SharedGpuMesh sm = StandardGeometry.getOrUploadSharedGpuMesh(pe.sharedCompiled(), pe.mesh(), defaultSky);
            if (sm.vboFirst < 0 || sm.lodCount <= 0) continue;
            ResourceLocation texLoc = StandardGeometry.resolveTexture(pe.mesh().material(), pass);
            Pose lp = pe.localPose();
            boolean localMirrored = lp != Pose.IDENTITY && lp.flipsWinding();
            InstanceStyle partStyle = resolvePartStyle(pe);
            boolean partStyled = groupHasStyle || !partStyle.isDefault();
            if (!partStyled) hasUnstyled = true;
            BucketKey bk = new BucketKey(texLoc, localMirrored, partStyled);
            if (byBucketTmp == null) byBucketTmp = new LinkedHashMap<>(4);
            byBucketTmp.computeIfAbsent(bk, k -> new ArrayList<>(4)).add(new CompiledPart(sm, lp, partStyle));
            sharedCount++;
        }
        Map<BucketKey, CompiledGroup> byBucket;
        if (byBucketTmp == null) {
            byBucket = new LinkedHashMap<>(0);
        } else {
            boolean isStaticWorld = section.revision().host() instanceof dev.hexie.renderer.StructureRevision.SurfaceHostId.World;
            boolean fixedWorldPose = section.revision().fixedWorldPose();
            byBucket = new LinkedHashMap<>(byBucketTmp.size() * 2);
            for (var te : byBucketTmp.entrySet()) {
                byBucket.put(te.getKey(), new CompiledGroup(
                        boxedGid, isStaticWorld, fixedWorldPose, te.getValue().toArray(CompiledPart[]::new)));
            }
        }
        StandardGeometry.PassEntry[] nsArr = nonShared == null ? null : nonShared.toArray(StandardGeometry.PassEntry[]::new);
        return new GroupContrib(section, byBucket, nsArr, sharedCount, hasUnstyled);
    }

    private static void addContrib(LayerCache cache, Long boxedGid, GroupContrib contrib) {
        cache.totalSharedEntries += contrib.totalEntries;
        if (contrib.nonSharedEntries != null) {
            cache.nonSharedMap.put(boxedGid, contrib.nonSharedEntries);
        }
        for (var e : contrib.byBucket.entrySet()) {
            BucketKey bk = e.getKey();
            TexBucket b = cache.bucketMap.get(bk);
            if (b == null) {
                b = new TexBucket(bk.texLoc(), bk.mirrored(), bk.styled());
                cache.bucketMap.put(bk, b);
                cache.bucketsDirty = true;
            }
            b.addGroup(e.getValue());
        }
    }

    private static void removeContrib(LayerCache cache, Long boxedGid, GroupContrib contrib) {
        cache.totalSharedEntries -= contrib.totalEntries;
        cache.nonSharedMap.remove(boxedGid);
        for (var e : contrib.byBucket.entrySet()) {
            TexBucket b = cache.bucketMap.get(e.getKey());
            if (b != null) b.removeGroup(e.getValue());
        }
    }

    /**
     * Renders ALL non-deformed shared parts for the given {@link Pass} using GL 4.5 Compute Culling + True Instanced MDI.
     * Collects any non-shared or currently deformed {@link StandardGeometry.PassEntry}s into {@code outFallback}
     * (typically 0-4 entries) so the caller can draw them through the legacy {@code StaticBatch} path.
     *
     * @return number of shared entries submitted to ownership accounting, or {@code -1} on fallback.
     */
    static int drawPass(Pass pass, RendererBackend.Snapshot scene, Vec eye, float defaultSky,
                        boolean hasFrustum, float[] frustumPlanes,
                        int volumeId, WorldLightVolume.Grid grid, Runnable enableLightmap,
                        float[] modelView, float[] projection,
                        float fogStart, float fogEnd, float[] fogColor,
                        List<StandardGeometry.PassEntry> outFallback) {
        if (!isSupported()) return -1;
        LayerCache cache = LAYER_CACHES[layerIndex(pass)];
        syncLayerCache(cache, pass, scene, defaultSky);
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();
        promoteDynamicStyledGroups(cache, groupStyles);

        var worldPoses = scene.world();
        var deformed = scene.deformed();
        final boolean isOpaquePass = pass != Pass.TRANSLUCENT;

        // Collect rare non-shared entries + deformed groups for fallback StaticBatch rendering
        if (!cache.nonSharedMap.isEmpty()) {
            for (var e : cache.nonSharedMap.entrySet()) {
                Long gid = e.getKey();
                if (worldPoses.containsKey(gid)
                        && (!isOpaquePass || groupStyles.isEmpty() || !scene.groupStyle(gid).isTranslucentTint())) {
                    Collections.addAll(outFallback, e.getValue());
                }
            }
        }
        if (!deformed.isEmpty()) {
            int layerIdx = layerIndex(pass);
            var groupMap = StandardGeometry.groupBucketsView(scene);
            for (Long gid : deformed.keySet()) {
                if (cache.nonSharedMap.containsKey(gid)) continue;
                if (!worldPoses.containsKey(gid)) continue;
                if (isOpaquePass && !groupStyles.isEmpty() && scene.groupStyle(gid).isTranslucentTint()) continue;
                StandardGeometry.GroupBucketCache gc = groupMap.get(gid);
                if (gc != null) {
                    StandardGeometry.PassEntry[] arr = gc.entriesForLayer(layerIdx);
                    for (int i = 0; i < arr.length; i++) outFallback.add(arr[i]);
                }
            }
        }
        if (!isOpaquePass && !groupStyles.isEmpty()) {
            var groupMap = StandardGeometry.groupBucketsView(scene);
            for (var e : groupStyles.entrySet()) {
                InstanceStyle st = e.getValue();
                if (st == null || !st.isTranslucentTint()) continue;
                Long gid = e.getKey();
                if (!worldPoses.containsKey(gid)) continue;
                StandardGeometry.GroupBucketCache gc = groupMap.get(gid);
                if (gc != null) {
                    StandardGeometry.PassEntry[] solid = gc.entriesForLayer(0);
                    for (int i = 0; i < solid.length; i++) outFallback.add(solid[i]);
                    StandardGeometry.PassEntry[] cutout = gc.entriesForLayer(1);
                    for (int i = 0; i < cutout.length; i++) outFallback.add(cutout[i]);
                }
            }
        }

        TexBucket[] buckets = cache.buckets;
        if (buckets.length == 0) return 0;

        // 1. Sync persistent SSBOs & run GPU Compute Culling for every active texture bucket
        int activeCount = 0;
        ensureActiveScratch(buckets.length);
        var texManager = Minecraft.getInstance().getTextureManager();
        int totalMdiCmds = 0;
        final double eyeX = eye.x(), eyeY = eye.y(), eyeZ = eye.z();
        final boolean hasDeformed = !deformed.isEmpty();
        final long secVer = cache.sectionsVersion;
        final int worldSize = worldPoses.size();

        int boundCullProg = 0;
        boolean unstyledUniformsSet = false;
        boolean styledUniformsSet = false;
        boolean anyStyledDispatched = false;

        for (int bi = 0; bi < buckets.length; bi++) {
            TexBucket b = buckets[bi];
            if (b.livePartCount <= 0) continue;
            b.syncGpu();
            if (b.uploadedPartCount <= 0 || b.totalCmdCount <= 0) continue;

            final boolean styled = b.styled;
            if (styled && !ensureStyledCullShader()) {
                if (boundCullProg != 0) {
                    unbindComputeSsbos(anyStyledDispatched);
                    GlStateManager._glUseProgram(0);
                }
                return -1;
            }

            int gCount = b.groups.size();
            int groupPoseFloats = gCount * 12;
            int groupPoseBytes = gCount * GROUP_POSE_BYTES;
            int groupStyleFloats = styled ? gCount * STYLE_FLOATS : 0;
            int groupStyleBytes = styled ? gCount * STYLE_BYTES : 0;
            long cmdBytes = (long) b.totalCmdCount * CMD_BYTES;
            long outInstBytes = (long) b.totalInstSlots * INSTANCE_BYTES;
            long outStyleBytes = styled ? (long) b.totalInstSlots * STYLE_BYTES : 0L;

            // Pack O(groups) poses into aligned float[] + single bulk memcpy (unstyled static world runs 100% fixedFast!)
            final boolean fixedFast = b.syncedWorldSecVer == secVer && b.syncedWorldSize == worldSize;
            float[] arr = ensureGroupPoseScratch(groupPoseFloats);
            float[] styleArr = styled ? ensureGroupStyleScratch(groupStyleFloats) : null;
            int liveVisibleGroups = 0;
            boolean hasNormalGroup = false;
            boolean hasFlippedGroup = false;
            int off = 0;
            int styleOff = 0;
            for (int g = 0; g < gCount; g++) {
                CompiledGroup cg = b.groups.get(g);
                if (cg == null) {
                    arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f; arr[off + 3] = 0f;
                    arr[off + 4] = 0f; arr[off + 5] = 0f; arr[off + 6] = 0f; arr[off + 7] = 0f;
                    arr[off + 8] = 0f; arr[off + 9] = 0f; arr[off + 10] = 0f; arr[off + 11] = 0f;
                    off += 12;
                    styleOff += STYLE_FLOATS;
                    continue;
                }
                if (fixedFast && cg.fixedWorld && (!hasDeformed || cg.staticWorld)) {
                    InstanceStyle gs = (!groupStyles.isEmpty() && (isOpaquePass || styled))
                            ? groupStyles.get(cg.boxedGroupId) : null;
                    if (!cg.cachedPresent || (isOpaquePass && gs != null && gs.isTranslucentTint())) {
                        arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f; arr[off + 3] = 0f;
                        arr[off + 4] = 0f; arr[off + 5] = 0f; arr[off + 6] = 0f; arr[off + 7] = 0f;
                        arr[off + 8] = 0f; arr[off + 9] = 0f; arr[off + 10] = 0f; arr[off + 11] = 0f;
                    } else {
                        liveVisibleGroups++;
                        if (cg.cachedFlipsWinding) hasFlippedGroup = true;
                        else hasNormalGroup = true;
                        arr[off]     = cg.r0; arr[off + 1] = cg.r1; arr[off + 2]  = cg.r2; arr[off + 3]  = (float) (cg.px - eyeX);
                        arr[off + 4] = cg.r3; arr[off + 5] = cg.r4; arr[off + 6]  = cg.r5; arr[off + 7]  = (float) (cg.py - eyeY);
                        arr[off + 8] = cg.r6; arr[off + 9] = cg.r7; arr[off + 10] = cg.r8; arr[off + 11] = (float) (cg.pz - eyeZ);
                        if (styled) {
                            (gs != null ? gs : InstanceStyle.DEFAULT).writeFloats(styleArr, styleOff);
                        }
                    }
                    off += 12;
                    styleOff += STYLE_FLOATS;
                    continue;
                }
                Pose gp = (hasDeformed && !cg.staticWorld && deformed.containsKey(cg.boxedGroupId))
                        ? null : worldPoses.get(cg.boxedGroupId);
                if (gp == null) {
                    cg.cachedPresent = false;
                    arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f; arr[off + 3] = 0f;
                    arr[off + 4] = 0f; arr[off + 5] = 0f; arr[off + 6] = 0f; arr[off + 7] = 0f;
                    arr[off + 8] = 0f; arr[off + 9] = 0f; arr[off + 10] = 0f; arr[off + 11] = 0f;
                } else {
                    cg.cachedPresent = true;
                    if (gp != cg.cachedPose) {
                        Vec t = gp.translation();
                        cg.px = t.x(); cg.py = t.y(); cg.pz = t.z();
                        double gx = gp.x(), gy = gp.y(), gz = gp.z(), gw = gp.w();
                        double gsx = gp.sx(), gsy = gp.sy(), gsz = gp.sz();
                        Pose.Matrix3 cl = gp.customLinear();
                        if (gx != cg.qx || gy != cg.qy || gz != cg.qz || gw != cg.qw
                                || gsx != cg.sx || gsy != cg.sy || gsz != cg.sz
                                || !Objects.equals(cl, cg.cachedCustomLinear)) {
                            if (gp == Pose.IDENTITY || gp.isLinearIdentity()) {
                                cg.r0 = 1f; cg.r1 = 0f; cg.r2 = 0f;
                                cg.r3 = 0f; cg.r4 = 1f; cg.r5 = 0f;
                                cg.r6 = 0f; cg.r7 = 0f; cg.r8 = 1f;
                                cg.cachedFlipsWinding = false;
                            } else {
                                gp.writeLinear3x3(GROUP_ROT);
                                cg.r0 = GROUP_ROT[0]; cg.r1 = GROUP_ROT[1]; cg.r2 = GROUP_ROT[2];
                                cg.r3 = GROUP_ROT[3]; cg.r4 = GROUP_ROT[4]; cg.r5 = GROUP_ROT[5];
                                cg.r6 = GROUP_ROT[6]; cg.r7 = GROUP_ROT[7]; cg.r8 = GROUP_ROT[8];
                                cg.cachedFlipsWinding = gp.flipsWinding();
                            }
                            cg.qx = gx; cg.qy = gy; cg.qz = gz; cg.qw = gw;
                            cg.sx = gsx; cg.sy = gsy; cg.sz = gsz;
                            cg.cachedCustomLinear = cl;
                        }
                        cg.cachedPose = gp;
                    }
                    InstanceStyle gs = (!groupStyles.isEmpty() && (isOpaquePass || styled))
                            ? groupStyles.get(cg.boxedGroupId) : null;
                    if (isOpaquePass && gs != null && gs.isTranslucentTint()) {
                        arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f; arr[off + 3] = 0f;
                        arr[off + 4] = 0f; arr[off + 5] = 0f; arr[off + 6] = 0f; arr[off + 7] = 0f;
                        arr[off + 8] = 0f; arr[off + 9] = 0f; arr[off + 10] = 0f; arr[off + 11] = 0f;
                    } else {
                        liveVisibleGroups++;
                        if (cg.cachedFlipsWinding) hasFlippedGroup = true;
                        else hasNormalGroup = true;
                        arr[off]     = cg.r0; arr[off + 1] = cg.r1; arr[off + 2]  = cg.r2; arr[off + 3]  = (float) (cg.px - eyeX);
                        arr[off + 4] = cg.r3; arr[off + 5] = cg.r4; arr[off + 6]  = cg.r5; arr[off + 7]  = (float) (cg.py - eyeY);
                        arr[off + 8] = cg.r6; arr[off + 9] = cg.r7; arr[off + 10] = cg.r8; arr[off + 11] = (float) (cg.pz - eyeZ);
                        if (styled) {
                            (gs != null ? gs : InstanceStyle.DEFAULT).writeFloats(styleArr, styleOff);
                        }
                    }
                }
                off += 12;
                styleOff += STYLE_FLOATS;
            }
            if (!fixedFast) {
                b.syncedWorldSecVer = secVer;
                b.syncedWorldSize = worldSize;
            }
            if (liveVisibleGroups == 0) continue;

            int slotA = b.ensureRingSlot(groupPoseBytes, groupStyleBytes, cmdBytes, outInstBytes, outStyleBytes);
            ByteBuffer gpBuf = ensureGroupPoseBuf(groupPoseBytes);
            groupPoseFloatView.clear();
            groupPoseFloatView.put(arr, 0, groupPoseFloats);
            gpBuf.position(0).limit(groupPoseBytes);
            glNamedBufferSubData(b.groupPoseSsbo[slotA], 0L, gpBuf);

            if (styled) {
                ByteBuffer gsBuf = ensureGroupStyleBuf(groupStyleBytes);
                groupStyleFloatView.clear();
                groupStyleFloatView.put(styleArr, 0, groupStyleFloats);
                gsBuf.position(0).limit(groupStyleBytes);
                glNamedBufferSubData(b.groupStyleSsbo[slotA], 0L, gsBuf);
                anyStyledDispatched = true;
            }

            int wantProg = styled ? styledCullProgram : cullProgram;
            if (boundCullProg != wantProg) {
                GlStateManager._glUseProgram(wantProg);
                boundCullProg = wantProg;
                if (styled) {
                    if (!styledUniformsSet) {
                        glUniform1i(locStyledHasFrustum, hasFrustum ? 1 : 0);
                        if (hasFrustum) glUniform4fv(locStyledPlanes, frustumPlanes);
                        styledUniformsSet = true;
                    }
                } else {
                    if (!unstyledUniformsSet) {
                        glUniform1i(locCullHasFrustum, hasFrustum ? 1 : 0);
                        if (hasFrustum) glUniform4fv(locCullPlanes, frustumPlanes);
                        unstyledUniformsSet = true;
                    }
                }
            }

            int locPartCount = styled ? locStyledPartCount : locCullPartCount;
            int locWinding = styled ? locStyledWindingSign : locCullWindingSign;
            int workGroups = (b.uploadedPartCount + 63) / 64;
            int texId = b.cachedTexId;
            if (texId <= 0) {
                texId = texManager.getTexture(b.texLoc).getId();
                b.cachedTexId = texId;
            }

            if (hasNormalGroup && hasFlippedGroup) {
                // Rare mixed bucket: 1 pose/style upload, 2 winding-filtered dispatches so GL_CW/GL_CCW stays exact!
                glCopyNamedBufferSubData(b.cmdTemplateSsbo, b.cmdBuf[slotA], 0L, 0L, cmdBytes);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, b.partSsbo);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, b.groupPoseSsbo[slotA]);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, b.cmdBuf[slotA]);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, b.outInstBuf[slotA]);
                if (styled) {
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, b.partStyleSsbo);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, b.groupStyleSsbo[slotA]);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, b.outStyleBuf[slotA]);
                }
                glUniform1ui(locPartCount, b.uploadedPartCount);
                if (locWinding >= 0) glUniform1i(locWinding, 1);
                glDispatchCompute(workGroups, 1, 1);

                ensureActiveScratch(activeCount + 2);
                activeBucketIdxScratch[activeCount] = bi;
                activeRingSlotsScratch[activeCount] = slotA;
                activeTexIdsScratch[activeCount] = texId;
                activeMirroredScratch[activeCount] = b.mirrored;
                totalMdiCmds += b.totalCmdCount;
                activeCount++;

                int slotB = b.ensureRingSlot(0L, 0L, cmdBytes, outInstBytes, outStyleBytes);
                glCopyNamedBufferSubData(b.cmdTemplateSsbo, b.cmdBuf[slotB], 0L, 0L, cmdBytes);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, b.cmdBuf[slotB]);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, b.outInstBuf[slotB]);
                if (styled) {
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, b.outStyleBuf[slotB]);
                }
                if (locWinding >= 0) glUniform1i(locWinding, -1);
                glDispatchCompute(workGroups, 1, 1);

                activeBucketIdxScratch[activeCount] = bi;
                activeRingSlotsScratch[activeCount] = slotB;
                activeTexIdsScratch[activeCount] = texId;
                activeMirroredScratch[activeCount] = !b.mirrored;
                totalMdiCmds += b.totalCmdCount;
                activeCount++;
            } else {
                glCopyNamedBufferSubData(b.cmdTemplateSsbo, b.cmdBuf[slotA], 0L, 0L, cmdBytes);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, b.partSsbo);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, b.groupPoseSsbo[slotA]);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, b.cmdBuf[slotA]);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, b.outInstBuf[slotA]);
                if (styled) {
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, b.partStyleSsbo);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, b.groupStyleSsbo[slotA]);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, b.outStyleBuf[slotA]);
                }
                glUniform1ui(locPartCount, b.uploadedPartCount);
                if (locWinding >= 0) glUniform1i(locWinding, 0);
                glDispatchCompute(workGroups, 1, 1);

                ensureActiveScratch(activeCount + 1);
                activeBucketIdxScratch[activeCount] = bi;
                activeRingSlotsScratch[activeCount] = slotA;
                activeTexIdsScratch[activeCount] = texId;
                activeMirroredScratch[activeCount] = hasFlippedGroup ? !b.mirrored : b.mirrored;
                totalMdiCmds += b.totalCmdCount;
                activeCount++;
            }
        }

        // Unbind compute SSBO slots cleanly
        if (boundCullProg != 0) {
            unbindComputeSsbos(anyStyledDispatched);
        }

        if (activeCount == 0) {
            if (boundCullProg != 0) GlStateManager._glUseProgram(0);
            return cache.totalSharedEntries;
        }

        // Single barrier covers ALL compute dispatches across all buckets in this pass!
        glMemoryBarrier(GL_COMMAND_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);

        ClientRenderState.timings.mdiCommands += totalMdiCmds;
        ClientRenderState.timings.mdiBuckets += activeCount;

        final int finalActiveCount = activeCount;
        final boolean isTransPass = pass == Pass.TRANSLUCENT;
        final int[] activeBucketIdx = activeBucketIdxScratch;
        final int[] activeRingSlots = activeRingSlotsScratch;
        final int[] activeTexIds = activeTexIdsScratch;
        final boolean[] activeMirrored = activeMirroredScratch;
        StandardGeometry.executeFullPassDraw(pass, eye, volumeId, grid, enableLightmap,
                modelView, projection, fogStart, fogEnd, fogColor, () -> {
                    int vao = StandardGeometry.fullVaoId();
                    ensureStyleVaoFormat(vao);
                    resetDefaultStyleAttribs(vao);
                    boolean styleEnabled = false;
                    boolean lastMirrored = false;
                    int lastTrans = isTransPass ? 1 : 0;
                    try {
                        for (int a = 0; a < finalActiveCount; a++) {
                            TexBucket b = buckets[activeBucketIdx[a]];
                            int slot = activeRingSlots[a];
                            boolean mirrored = activeMirrored[a];
                            if (mirrored != lastMirrored) {
                                glFrontFace(mirrored ? GL_CW : GL_CCW);
                                lastMirrored = mirrored;
                            }
                            if (b.styled) {
                                glVertexArrayVertexBuffer(vao, 2, b.outStyleBuf[slot], 0L, STYLE_BYTES);
                                if (!styleEnabled) {
                                    glEnableVertexArrayAttrib(vao, 8);
                                    glEnableVertexArrayAttrib(vao, 9);
                                    glEnableVertexArrayAttrib(vao, 10);
                                    glEnableVertexArrayAttrib(vao, 11);
                                    styleEnabled = true;
                                }
                            } else if (styleEnabled) {
                                resetDefaultStyleAttribs(vao);
                                styleEnabled = false;
                            }
                            if (isTransPass) {
                                int mode = net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS.equals(b.texLoc) ? 1 : 2;
                                if (mode != lastTrans) {
                                    StandardGeometry.setTranslucentMode(mode);
                                    lastTrans = mode;
                                }
                            }
                            glVertexArrayVertexBuffer(vao, 1, b.outInstBuf[slot], 0L, INSTANCE_BYTES);
                            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, b.cmdBuf[slot]);
                            RenderSystem.bindTexture(activeTexIds[a]);
                            glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, b.totalCmdCount, CMD_BYTES);
                        }
                    } finally {
                        if (lastMirrored) {
                            glFrontFace(GL_CCW);
                        }
                        if (styleEnabled) {
                            resetDefaultStyleAttribs(vao);
                        }
                    }
                });

        return cache.totalSharedEntries;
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

    static void dispose() {
        for (var c : LAYER_CACHES) c.dispose();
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
        configuredStyleVao = 0;
        if (packBuf != null) { MemoryUtil.memFree(packBuf); packBuf = null; }
        if (groupPoseBuf != null) { MemoryUtil.memFree(groupPoseBuf); groupPoseBuf = null; groupPoseFloatView = null; }
        if (groupStyleBuf != null) { MemoryUtil.memFree(groupStyleBuf); groupStyleBuf = null; groupStyleFloatView = null; }
        groupStyleScratch = new float[0];
    }
}
