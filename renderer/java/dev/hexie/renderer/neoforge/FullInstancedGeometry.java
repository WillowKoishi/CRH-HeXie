package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
 *   <li>Incrementally caches persistent {@code PartRecord} (80B/part) and per-LOD {@code DrawCmd} template (20B/cmd)
 *       SSBOs per texture bucket across {@code SOLID / CUTOUT / TRANSLUCENT} passes with O(1) tombstone deletion
 *       and O(delta) append-only uploads when chunks stream.</li>
 *   <li>Per-frame CPU work scales ONLY with active group count ({@code ~400..2300} groups, ~20-110 KB upload),
 *       eliminating the 38K-99K per-submesh CPU loop ({@code Pose.compose}, {@code WeakHashMap.get},
 *       {@code resolveTexture}, {@code PreparedDraw} allocation, and CPU indirect command packing).</li>
 *   <li>GL 4.3 Compute Shader ({@code local_size_x = 64}) composes {@code groupPose * localPose}, tests 6 frustum
 *       planes, selects LOD0/LOD1/LOD2 on GPU, and compacts visible instances via atomicAdd into true hardware
 *       instanced {@code glMultiDrawElementsIndirect} batches (~60-120 MDI commands total per pass).</li>
 * </ul>
 */
final class FullInstancedGeometry {
    private static final int INSTANCE_BYTES = 48; // 3 x vec4 (mat3 rot + vec3 camRelOffset)
    private static final int PART_BYTES = 80;     // 4 x vec4 + 1 x uvec4 (std430)
    private static final int CMD_BYTES = 20;      // DrawElementsIndirectCommand (5 x uint32)
    private static final int RING_SLOTS = 8;      // 8-deep ring prevents GPU read/write hazards at high FPS/speeds

    private static final String CULL_COMPUTE_SHADER = """
            #version 430 core
            layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

            struct PartRecord {
                vec4 l0;     // local rot col0, localTx
                vec4 l1;     // local rot col1, localTy
                vec4 l2;     // local rot col2, localTz
                vec4 sphere; // model-space bounding sphere (cx, cy, cz, radius)
                uvec4 meta;  // x = groupIdx, y = baseCmdIdx, z = lodCount (1..3), w = 0
            };

            struct GroupPoseData {
                vec4 g0;     // group rot col0, camRelTx (all 0 => absent/culled/deformed group)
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

                vec3 center = R * p.sphere.xyz + o;
                float radius = p.sphere.w;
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

    private static final class CompiledPart {
        final StandardGeometry.SharedGpuMesh mesh;
        final Pose localPose;

        CompiledPart(StandardGeometry.SharedGpuMesh mesh, Pose localPose) {
            this.mesh = mesh;
            this.localPose = localPose;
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
        float r0 = 1f, r1, r2, r3, r4 = 1f, r5, r6, r7, r8 = 1f;
        double px, py, pz;

        CompiledGroup(Long boxedGroupId, boolean staticWorld, CompiledPart[] parts) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.staticWorld = staticWorld;
            this.fixedWorld = staticWorld && isFixedWorldGroup(this.groupId);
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
        final ArrayList<CompiledGroup> groups = new ArrayList<>();
        final Map<StandardGeometry.SharedGpuMesh, CmdModelInfo> models = new IdentityHashMap<>();
        final ArrayList<CmdModelInfo> orderedModels = new ArrayList<>();
        int liveGroupCount;
        int tombstoneCount;
        int livePartCount;
        long compactEpoch = 1L;

        // Persistent GPU SSBOs + quad-buffered ring for zero stalls
        int partSsbo;
        long partCap;
        int cmdTemplateSsbo;
        long cmdTemplateCap;
        final int[] groupPoseSsbo = new int[RING_SLOTS];
        final long[] groupPoseCap = new long[RING_SLOTS];
        final int[] cmdBuf = new int[RING_SLOTS];
        final long[] cmdCap = new long[RING_SLOTS];
        final int[] outInstBuf = new int[RING_SLOTS];
        final long[] outInstCap = new long[RING_SLOTS];
        int ringCursor;

        long syncedCompactEpoch = Long.MIN_VALUE;
        int syncedGroupCount;
        long syncedWorldSecVer = Long.MIN_VALUE;
        int syncedWorldSize = -1;
        int uploadedPartCount;
        int totalCmdCount;
        int totalInstSlots;
        int cachedTexId;

        TexBucket(ResourceLocation texLoc) {
            this.texLoc = texLoc;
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

            int nextPartTotal = uploadedPartCount + deltaParts;
            long partBytesTotal = (long) nextPartTotal * PART_BYTES;
            if (partSsbo == 0) partSsbo = glCreateBuffers();
            if (partBytesTotal > partCap) {
                long newCap = Math.max(partBytesTotal, Math.max(65536L, partCap * 2L));
                int newBuf = glCreateBuffers();
                glNamedBufferData(newBuf, newCap, GL_DYNAMIC_DRAW);
                if (!fullRebuild && uploadedPartCount > 0) {
                    glCopyNamedBufferSubData(partSsbo, newBuf, 0L, 0L, (long) uploadedPartCount * PART_BYTES);
                }
                glDeleteBuffers(partSsbo);
                partSsbo = newBuf;
                partCap = newCap;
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
                        if (lp == Pose.IDENTITY || (lp.x() == 0.0 && lp.y() == 0.0 && lp.z() == 0.0)) {
                            Vec t = lp.translation();
                            buf.putFloat(1f).putFloat(0f).putFloat(0f).putFloat((float) t.x());
                            buf.putFloat(0f).putFloat(1f).putFloat(0f).putFloat((float) t.y());
                            buf.putFloat(0f).putFloat(0f).putFloat(1f).putFloat((float) t.z());
                        } else {
                            StandardGeometry.poseRotationMatrix(lp, PART_ROT);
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
                glNamedBufferSubData(partSsbo, (long) uploadedPartCount * PART_BYTES, buf);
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
            }
            glNamedBufferSubData(cmdTemplateSsbo, 0L, cbuf);

            syncedCompactEpoch = compactEpoch;
            syncedGroupCount = groups.size();
        }

        int ensureRingSlot(long groupPoseBytes, long cmdBytes, long outInstBytes) {
            int s = ringCursor;
            ringCursor = (ringCursor + 1) % RING_SLOTS;
            if (groupPoseSsbo[s] == 0) groupPoseSsbo[s] = glCreateBuffers();
            if (groupPoseBytes > groupPoseCap[s]) {
                long cap = Math.max(groupPoseBytes, Math.max(4096L, groupPoseCap[s] * 2L));
                glNamedBufferData(groupPoseSsbo[s], cap, GL_STREAM_DRAW);
                groupPoseCap[s] = cap;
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
            return s;
        }

        void dispose() {
            if (partSsbo != 0) { glDeleteBuffers(partSsbo); partSsbo = 0; partCap = 0; }
            if (cmdTemplateSsbo != 0) { glDeleteBuffers(cmdTemplateSsbo); cmdTemplateSsbo = 0; cmdTemplateCap = 0; }
            for (int i = 0; i < RING_SLOTS; i++) {
                if (groupPoseSsbo[i] != 0) { glDeleteBuffers(groupPoseSsbo[i]); groupPoseSsbo[i] = 0; groupPoseCap[i] = 0; }
                if (cmdBuf[i] != 0) { glDeleteBuffers(cmdBuf[i]); cmdBuf[i] = 0; cmdCap[i] = 0; }
                if (outInstBuf[i] != 0) { glDeleteBuffers(outInstBuf[i]); outInstBuf[i] = 0; outInstCap[i] = 0; }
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

    private record GroupContrib(RendererBackend.Section section,
                                Map<ResourceLocation, CompiledGroup> byTex,
                                StandardGeometry.PassEntry[] nonSharedEntries,
                                int totalEntries) {}

    private static final class LayerCache {
        long sectionsVersion = Long.MIN_VALUE;
        long paintTexRevision = Long.MIN_VALUE;
        int totalSharedEntries;
        final Map<Long, GroupContrib> liveGroups = new HashMap<>();
        final Map<ResourceLocation, TexBucket> bucketMap = new LinkedHashMap<>();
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
            bucketsDirty = false;
        }
    }

    private static final LayerCache[] LAYER_CACHES = {
            new LayerCache(), new LayerCache(), new LayerCache()
    };

    private static int cullProgram;
    private static boolean cullCompileFailed;
    private static int locCullPartCount = -1, locCullHasFrustum = -1, locCullPlanes = -1;

    private static ByteBuffer packBuf;
    private static ByteBuffer groupPoseBuf;
    private static java.nio.FloatBuffer groupPoseFloatView;
    private static float[] groupPoseScratch = new float[4096];
    private static int[] activeBucketIdxScratch = new int[16];
    private static int[] activeRingSlotsScratch = new int[16];
    private static int[] activeTexIdsScratch = new int[16];
    private static final float[] GROUP_ROT = new float[9];
    private static final float[] PART_ROT = new float[9];

    private FullInstancedGeometry() {}

    static boolean isSupported() {
        return !cullCompileFailed && ensureCullShader();
    }

    private static boolean ensureCullShader() {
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
        locCullPlanes = glGetUniformLocation(p, "u_Planes");
        return true;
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

    private static int layerIndex(Pass pass) {
        return switch (pass) {
            case CUTOUT -> 1;
            case TRANSLUCENT -> 2;
            default -> 0;
        };
    }

    private static void syncLayerCache(LayerCache cache, Pass pass, RendererBackend.Snapshot scene, float defaultSky) {
        long ver = ClientRenderState.engine().sectionsVersion();
        long paintRev = BakedPaintTextureCache.revision();
        boolean paintChanged = cache.paintTexRevision != paintRev;
        if (cache.sectionsVersion == ver && !paintChanged) return;
        cache.sectionsVersion = ver;
        cache.paintTexRevision = paintRev;
        int layerIdx = layerIndex(pass);
        Map<Long, StandardGeometry.GroupBucketCache> groupMap = StandardGeometry.groupBucketsView(scene);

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
            GroupContrib next = buildGroupContrib(boxedGid, gc.section, entries, pass, defaultSky);
            addContrib(cache, boxedGid, next);
            cache.liveGroups.put(boxedGid, next);
        }

        // 3. Compact tombstoned buckets & refresh array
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
                                                  StandardGeometry.PassEntry[] entries, Pass pass, float defaultSky) {
        Map<ResourceLocation, ArrayList<CompiledPart>> byTexTmp = null;
        ArrayList<StandardGeometry.PassEntry> nonShared = null;
        int sharedCount = 0;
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
            if (byTexTmp == null) byTexTmp = new LinkedHashMap<>(4);
            byTexTmp.computeIfAbsent(texLoc, k -> new ArrayList<>(4)).add(new CompiledPart(sm, pe.localPose()));
            sharedCount++;
        }
        Map<ResourceLocation, CompiledGroup> byTex;
        if (byTexTmp == null) {
            byTex = Map.of();
        } else {
            boolean isStaticWorld = section.revision().host() instanceof dev.hexie.renderer.StructureRevision.SurfaceHostId.World;
            byTex = new LinkedHashMap<>(byTexTmp.size());
            for (var te : byTexTmp.entrySet()) {
                byTex.put(te.getKey(), new CompiledGroup(boxedGid, isStaticWorld, te.getValue().toArray(CompiledPart[]::new)));
            }
        }
        StandardGeometry.PassEntry[] nsArr = nonShared == null ? null : nonShared.toArray(StandardGeometry.PassEntry[]::new);
        return new GroupContrib(section, byTex, nsArr, sharedCount);
    }

    private static void addContrib(LayerCache cache, Long boxedGid, GroupContrib contrib) {
        cache.totalSharedEntries += contrib.totalEntries;
        if (contrib.nonSharedEntries != null) {
            cache.nonSharedMap.put(boxedGid, contrib.nonSharedEntries);
        }
        for (var e : contrib.byTex.entrySet()) {
            TexBucket b = cache.bucketMap.get(e.getKey());
            if (b == null) {
                b = new TexBucket(e.getKey());
                cache.bucketMap.put(e.getKey(), b);
                cache.bucketsDirty = true;
            }
            b.addGroup(e.getValue());
        }
    }

    private static void removeContrib(LayerCache cache, Long boxedGid, GroupContrib contrib) {
        cache.totalSharedEntries -= contrib.totalEntries;
        cache.nonSharedMap.remove(boxedGid);
        for (var e : contrib.byTex.entrySet()) {
            TexBucket b = cache.bucketMap.get(e.getKey());
            if (b != null) b.removeGroup(e.getValue());
        }
    }

    /**
     * Renders ALL non-deformed shared parts for the given {@link Pass} using GL 4.5 Compute Culling + True Instanced MDI.
     * Collects any non-shared or currently deformed {@link StandardGeometry.PassEntry}s into {@code outFallback}
     * (typically 0-4 entries) so the caller can draw them through the legacy {@code StaticBatch} path.
     *
     * @return number of shared entries submitted to ownership accounting.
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

        var worldPoses = scene.world();
        var deformed = scene.deformed();

        // Collect rare non-shared entries + deformed groups for fallback StaticBatch rendering
        if (!cache.nonSharedMap.isEmpty()) {
            for (var e : cache.nonSharedMap.entrySet()) {
                if (worldPoses.containsKey(e.getKey())) {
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
                StandardGeometry.GroupBucketCache gc = groupMap.get(gid);
                if (gc != null) {
                    StandardGeometry.PassEntry[] arr = gc.entriesForLayer(layerIdx);
                    for (int i = 0; i < arr.length; i++) outFallback.add(arr[i]);
                }
            }
        }

        TexBucket[] buckets = cache.buckets;
        if (buckets.length == 0) return 0;

        // 1. Sync persistent SSBOs & run GPU Compute Culling for every active texture bucket
        int activeCount = 0;
        if (activeBucketIdxScratch.length < buckets.length) {
            int n = Math.max(buckets.length, 16);
            activeBucketIdxScratch = new int[n];
            activeRingSlotsScratch = new int[n];
            activeTexIdsScratch = new int[n];
        }
        int[] activeBucketIdx = activeBucketIdxScratch;
        int[] activeRingSlots = activeRingSlotsScratch;
        int[] activeTexIds = activeTexIdsScratch;
        var texManager = Minecraft.getInstance().getTextureManager();
        int totalMdiCmds = 0;
        final double eyeX = eye.x(), eyeY = eye.y(), eyeZ = eye.z();
        final boolean hasDeformed = !deformed.isEmpty();
        final long secVer = cache.sectionsVersion;
        final int worldSize = worldPoses.size();

        GlStateManager._glUseProgram(cullProgram);
        glUniform1i(locCullHasFrustum, hasFrustum ? 1 : 0);
        if (hasFrustum) {
            glUniform4fv(locCullPlanes, frustumPlanes);
        }

        for (int bi = 0; bi < buckets.length; bi++) {
            TexBucket b = buckets[bi];
            if (b.livePartCount <= 0) continue;
            b.syncGpu();
            if (b.uploadedPartCount <= 0 || b.totalCmdCount <= 0) continue;

            int gCount = b.groups.size();
            int groupPoseFloats = gCount * 12;
            int groupPoseBytes = gCount * INSTANCE_BYTES;
            long cmdBytes = (long) b.totalCmdCount * CMD_BYTES;
            long outInstBytes = (long) b.totalInstSlots * INSTANCE_BYTES;
            int slot = b.ensureRingSlot(groupPoseBytes, cmdBytes, outInstBytes);

            // Pack O(groups) poses into aligned float[] + single bulk memcpy (eliminates 30k/frame Unsafe.putIntUnaligned!)
            final boolean fixedFast = b.syncedWorldSecVer == secVer && b.syncedWorldSize == worldSize;
            float[] arr = ensureGroupPoseScratch(groupPoseFloats);
            int liveVisibleGroups = 0;
            int off = 0;
            for (int g = 0; g < gCount; g++) {
                CompiledGroup cg = b.groups.get(g);
                if (cg == null) {
                    arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f; arr[off + 3] = 0f;
                    arr[off + 4] = 0f; arr[off + 5] = 0f; arr[off + 6] = 0f; arr[off + 7] = 0f;
                    arr[off + 8] = 0f; arr[off + 9] = 0f; arr[off + 10] = 0f; arr[off + 11] = 0f;
                    off += 12;
                    continue;
                }
                if (fixedFast && cg.fixedWorld) {
                    if (!cg.cachedPresent) {
                        arr[off] = 0f; arr[off + 1] = 0f; arr[off + 2] = 0f; arr[off + 3] = 0f;
                        arr[off + 4] = 0f; arr[off + 5] = 0f; arr[off + 6] = 0f; arr[off + 7] = 0f;
                        arr[off + 8] = 0f; arr[off + 9] = 0f; arr[off + 10] = 0f; arr[off + 11] = 0f;
                    } else {
                        liveVisibleGroups++;
                        arr[off]     = cg.r0; arr[off + 1] = cg.r1; arr[off + 2]  = cg.r2; arr[off + 3]  = (float) (cg.px - eyeX);
                        arr[off + 4] = cg.r3; arr[off + 5] = cg.r4; arr[off + 6]  = cg.r5; arr[off + 7]  = (float) (cg.py - eyeY);
                        arr[off + 8] = cg.r6; arr[off + 9] = cg.r7; arr[off + 10] = cg.r8; arr[off + 11] = (float) (cg.pz - eyeZ);
                    }
                    off += 12;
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
                    liveVisibleGroups++;
                    if (gp != cg.cachedPose) {
                        Vec t = gp.translation();
                        cg.px = t.x(); cg.py = t.y(); cg.pz = t.z();
                        double gx = gp.x(), gy = gp.y(), gz = gp.z(), gw = gp.w();
                        if (gx != cg.qx || gy != cg.qy || gz != cg.qz || gw != cg.qw) {
                            if (gp == Pose.IDENTITY || (gx == 0.0 && gy == 0.0 && gz == 0.0)) {
                                cg.r0 = 1f; cg.r1 = 0f; cg.r2 = 0f;
                                cg.r3 = 0f; cg.r4 = 1f; cg.r5 = 0f;
                                cg.r6 = 0f; cg.r7 = 0f; cg.r8 = 1f;
                            } else {
                                StandardGeometry.poseRotationMatrix(gp, GROUP_ROT);
                                cg.r0 = GROUP_ROT[0]; cg.r1 = GROUP_ROT[1]; cg.r2 = GROUP_ROT[2];
                                cg.r3 = GROUP_ROT[3]; cg.r4 = GROUP_ROT[4]; cg.r5 = GROUP_ROT[5];
                                cg.r6 = GROUP_ROT[6]; cg.r7 = GROUP_ROT[7]; cg.r8 = GROUP_ROT[8];
                            }
                            cg.qx = gx; cg.qy = gy; cg.qz = gz; cg.qw = gw;
                        }
                        cg.cachedPose = gp;
                    }
                    arr[off]     = cg.r0; arr[off + 1] = cg.r1; arr[off + 2]  = cg.r2; arr[off + 3]  = (float) (cg.px - eyeX);
                    arr[off + 4] = cg.r3; arr[off + 5] = cg.r4; arr[off + 6]  = cg.r5; arr[off + 7]  = (float) (cg.py - eyeY);
                    arr[off + 8] = cg.r6; arr[off + 9] = cg.r7; arr[off + 10] = cg.r8; arr[off + 11] = (float) (cg.pz - eyeZ);
                }
                off += 12;
            }
            if (!fixedFast) {
                b.syncedWorldSecVer = secVer;
                b.syncedWorldSize = worldSize;
            }
            if (liveVisibleGroups == 0) continue;
            ByteBuffer gpBuf = ensureGroupPoseBuf(groupPoseBytes);
            groupPoseFloatView.clear();
            groupPoseFloatView.put(arr, 0, groupPoseFloats);
            gpBuf.position(0).limit(groupPoseBytes);
            glNamedBufferSubData(b.groupPoseSsbo[slot], 0L, gpBuf);
            glCopyNamedBufferSubData(b.cmdTemplateSsbo, b.cmdBuf[slot], 0L, 0L, cmdBytes);

            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, b.partSsbo);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, b.groupPoseSsbo[slot]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, b.cmdBuf[slot]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, b.outInstBuf[slot]);
            glUniform1ui(locCullPartCount, b.uploadedPartCount);
            glDispatchCompute((b.uploadedPartCount + 63) / 64, 1, 1);

            activeBucketIdx[activeCount] = bi;
            activeRingSlots[activeCount] = slot;
            int texId = b.cachedTexId;
            if (texId <= 0) {
                texId = texManager.getTexture(b.texLoc).getId();
                b.cachedTexId = texId;
            }
            activeTexIds[activeCount] = texId;
            totalMdiCmds += b.totalCmdCount;
            activeCount++;
        }

        // Unbind compute SSBO slots cleanly
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, 0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, 0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, 0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, 0);

        if (activeCount == 0) {
            GlStateManager._glUseProgram(0);
            return cache.totalSharedEntries;
        }

        // Single barrier covers ALL compute dispatches across all buckets in this pass!
        glMemoryBarrier(GL_COMMAND_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);

        ClientRenderState.timings.mdiCommands += totalMdiCmds;
        ClientRenderState.timings.mdiBuckets += activeCount;

        final int finalActiveCount = activeCount;
        final boolean isTransPass = pass == Pass.TRANSLUCENT;
        StandardGeometry.executeFullPassDraw(pass, eye, volumeId, grid, enableLightmap,
                modelView, projection, fogStart, fogEnd, fogColor, () -> {
                    int lastTrans = isTransPass ? 1 : 0;
                    for (int a = 0; a < finalActiveCount; a++) {
                        TexBucket b = buckets[activeBucketIdx[a]];
                        int slot = activeRingSlots[a];
                        if (isTransPass) {
                            int mode = net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS.equals(b.texLoc) ? 1 : 2;
                            if (mode != lastTrans) {
                                StandardGeometry.setTranslucentMode(mode);
                                lastTrans = mode;
                            }
                        }
                        glVertexArrayVertexBuffer(StandardGeometry.fullVaoId(), 1, b.outInstBuf[slot], 0L, INSTANCE_BYTES);
                        glBindBuffer(GL_DRAW_INDIRECT_BUFFER, b.cmdBuf[slot]);
                        RenderSystem.bindTexture(activeTexIds[a]);
                        glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, b.totalCmdCount, CMD_BYTES);
                    }
                });

        return cache.totalSharedEntries;
    }

    static void dispose() {
        for (var c : LAYER_CACHES) c.dispose();
        if (cullProgram != 0) {
            glDeleteProgram(cullProgram);
            cullProgram = 0;
        }
        cullCompileFailed = false;
        if (packBuf != null) { MemoryUtil.memFree(packBuf); packBuf = null; }
        if (groupPoseBuf != null) { MemoryUtil.memFree(groupPoseBuf); groupPoseBuf = null; }
    }
}
