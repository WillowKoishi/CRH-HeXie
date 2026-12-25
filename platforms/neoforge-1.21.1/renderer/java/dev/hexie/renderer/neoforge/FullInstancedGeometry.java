package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

import static dev.hexie.renderer.neoforge.InstanceCulling.*;
import static dev.hexie.renderer.neoforge.InstanceVisibility.*;
import static org.lwjgl.opengl.GL45C.*;

/**
 * FULL-Tier GL 4.5 GPU-Driven Compute-Culled True-Instanced MDI Renderer:
 * <ul>
 *   <li>Reuses {@link StandardGeometry}'s unified {@code fullArena} VBO + {@code fullIndexArena} IBO,
 *       {@code SharedGpuMesh} LOD pool, forward programs and VAO directly.</li>
 *   <li>Keeps base SSBO strides tight (48B transform, 64B group pose,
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
    private static final int RING_SLOTS = 8;                       // 8-deep ring prevents GPU read/write hazards

    static String cullSource(GeometryProgram.Kind kind) {
        return CULL_PROGRAMS[kind.ordinal()].source;
    }

    private record BucketKey(ResourceLocation texLoc, boolean mirrored,
                             boolean styled, boolean fixedBucket) {}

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

    static boolean isFixedWorldGroup(long groupId) {
        int prefix = (int) (groupId >>> 32);
        return prefix == 0x48585300   // StaticShellSections (Pose.IDENTITY)
                || prefix == 0x48584650 // WorldFreePaint chunks (Pose.IDENTITY)
                || prefix == 0x48584F80 // DoorGroups settled world chunks (Pose.IDENTITY)
                || prefix == 0x48585080 // CouplerGroups settled world chunks (Pose.IDENTITY)
                || prefix == 0x48584D00 // MarkingGroups world chunks (Pose.IDENTITY)
                || prefix == 0x4858434E // ConsoleGroups world chunks (Pose.IDENTITY)
                || prefix == 0x48584400 // DecalGroups world decals
                || prefix == 0x48584300 // CutGroups world cuts
                || prefix == 0x48584600 // FreePlaceGroups world items
                || prefix == 0x48585047;// PassengerPanelGlassOverlay static glass
    }

    private static final class CompiledGroup extends Group {
        private TexBucket bucket;
        private long deformedInPass;

        void markDeformed(long pass) {
            // A world host can keep the same transform while its vertices move.
            deformedInPass = bucket.deformedInPass = pass;
        }

        final boolean staticWorld;
        final boolean fixedWorld;
        final CompiledPart[] parts;
        final float boundCx, boundCy, boundCz, boundRadius;

        // Only the immutable local parts and their bounds are shared. World transforms,
        // visibility and bucket slots always belong to the individual moving group.
        CompiledGroup(GroupTransform transform, CompiledGroup source) {
            super(transform);
            staticWorld = false;
            fixedWorld = false;
            parts = source.parts;
            boundCx = source.boundCx;
            boundCy = source.boundCy;
            boundCz = source.boundCz;
            boundRadius = source.boundRadius;
        }

        CompiledGroup(GroupTransform transform, boolean staticWorld, boolean fixedWorldPose, CompiledPart[] parts) {
            super(transform);
            this.staticWorld = staticWorld;
            this.fixedWorld = fixedWorldPose || (staticWorld && isFixedWorldGroup(boxedGroupId));
            this.parts = parts;
            // Precompute conservative local bounding sphere across all parts for 2-level group frustum pre-culling!
            float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < parts.length; i++) {
                CompiledPart cp = parts[i];
                StandardGeometry.SharedGpuMesh sm = cp.mesh;
                Pose lp = cp.localPose;
                float cx = sm.centerX, cy = sm.centerY, cz = sm.centerZ, r = sm.radius;
                if (lp != Pose.IDENTITY) {
                    if (!lp.hasCustomLinear() && !lp.isRotated()) {
                        Vec t = lp.translation();
                        cx = (float) (t.x() + cx * lp.sx());
                        cy = (float) (t.y() + cy * lp.sy());
                        cz = (float) (t.z() + cz * lp.sz());
                    } else {
                        Vec c = lp.apply(new Vec(cx, cy, cz));
                        cx = (float) c.x();
                        cy = (float) c.y();
                        cz = (float) c.z();
                    }
                    r = (float) (r * Math.max(1.0, lp.maxAbsScale()));
                }
                if (cx - r < minX) minX = cx - r; if (cx + r > maxX) maxX = cx + r;
                if (cy - r < minY) minY = cy - r; if (cy + r > maxY) maxY = cy + r;
                if (cz - r < minZ) minZ = cz - r; if (cz + r > maxZ) maxZ = cz + r;
            }
            if (minX <= maxX) {
                this.boundCx = (minX + maxX) * 0.5f;
                this.boundCy = (minY + maxY) * 0.5f;
                this.boundCz = (minZ + maxZ) * 0.5f;
                float hx = (maxX - minX) * 0.5f, hy = (maxY - minY) * 0.5f, hz = (maxZ - minZ) * 0.5f;
                this.boundRadius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz) + 0.5f;
            } else {
                this.boundCx = this.boundCy = this.boundCz = 0f;
                this.boundRadius = 0f;
            }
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

    // All layers and variants of an address use the same texture manager entry.
    // Keep a direct reference on each bucket so steady-state draws need no map lookup.
    private static final class TextureBinding {
        int users;
        int id;
    }

    private static final Map<ResourceLocation, TextureBinding> TEXTURE_BINDINGS = new HashMap<>();

    static void invalidateTexture(ResourceLocation location) {
        if (location == null) return;
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(() -> invalidateTexture(location));
            return;
        }
        TextureBinding binding = TEXTURE_BINDINGS.get(location);
        if (binding != null) binding.id = 0;
    }

    private static final CullView CULL_VIEW = new CullView();

    // Multiple small paint jobs share an upload and a cull dispatch. Draw order and
    // texture bindings stay separate, including when paints use the same mesh.
    private static final class PaintBatch {
        static final int MAX_PARTS = 1024;
        // A texture may be edited while the geometry stays still. Cache only the visible indices.
        private long visible;
        final TexBucket[] sources;
        final int[] groups, commands, textures;
        final CmdModelInfo[] parts;

        PaintBatch(TexBucket target, TexBucket[] buckets, int first, int end) {
            sources = Arrays.copyOfRange(buckets, first, end);
            groups = new int[sources.length + 1];
            commands = new int[groups.length];
            textures = new int[sources.length];
            for (int i = 0; i < sources.length; i++) {
                TexBucket source = sources[i];
                if (source.partSsbo != 0) source.releaseBuffers();
                // Keep the authoritative bucketSlot on the original texture's group.
                target.groups.addAll(source.groups);
                target.livePartCount += source.livePartCount;
                target.liveGroupCount += source.liveGroupCount;
                groups[i + 1] = target.groups.size();
            }
            parts = new CmdModelInfo[target.livePartCount];
        }

        boolean unchanged(TexBucket[] buckets, int first, int end) {
            if (sources.length != end - first) return false;
            for (int i = 0; i < sources.length; i++) {
                var source = sources[i];
                if (source != buckets[first + i] || source.plannedEpoch != source.bucketPoseEpoch) return false;
            }
            return true;
        }

        void recordVisibility(float[] poses) {
            visible = 0;
            for (int i = 0; i < sources.length; i++) {
                for (int g = groups[i]; g < groups[i + 1]; g++) {
                    if (poses[g * GROUP_POSE_FLOATS + 15] != 0f) {
                        visible |= 1L << i;
                        break;
                    }
                }
            }
        }

        void resolveTextures(TextureManager manager) {
            for (int i = 0; i < sources.length; i++) {
                textures[i] = (visible & (1L << i)) == 0 ? -1 : sources[i].textureId(manager);
            }
        }
    }

    private static final class TexBucket {
        long deformedInPass;

        boolean hasDeformation(long pass) {
            if (batch == null) return deformedInPass == pass;
            for (var source : batch.sources) if (source.deformedInPass == pass) return true;
            return false;
        }

        final VisibleSlot previous = new VisibleSlot();
        final BucketPoses poses = new BucketPoses();
        final ResourceLocation texLoc;
        final GeometryProgram.Kind kind;
        final boolean mirrored;
        final boolean styled;
        final boolean fixedBucket;
        final ArrayList<CompiledGroup> groups = new ArrayList<>();
        final Map<StandardGeometry.SharedGpuMesh, CmdModelInfo> models = new IdentityHashMap<>();
        final ArrayList<CmdModelInfo> orderedModels = new ArrayList<>();
        int liveGroupCount;
        int fixedGroupCount;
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
        long bucketPoseEpoch = 1L;
        long staticPoseRevision = -1;
        int staticPoseSlot = -1;
        long staticPoseClearGen = Long.MIN_VALUE;
        boolean staticHasNormal;
        boolean staticHasFlipped;
        final StaticBucketBounds staticBounds = new StaticBucketBounds();
        int uploadedPartCount;
        int totalCmdCount;
        int totalInstSlots;
        final TextureBinding texture;

        PaintBatch batch;
        long plannedEpoch;

        boolean paintTexture() {
            String path = texLoc.getPath();
            return texLoc.getNamespace().equals("hexie")
                    && (path.startsWith("baked_paint/") || path.startsWith("dynamic/decal_"));
        }

        private boolean paintCandidate() {
            return !fixedBucket && !mirrored && !styled
                    && livePartCount > 0 && livePartCount <= 128 && paintTexture();
        }

        boolean smallPaint() {
            if (tombstoneCount != 0 || !paintCandidate()) return false;
            for (var cg : groups) if (cg.staticWorld || cg.fixedWorld) return false;
            return true;
        }

        int textureId(TextureManager manager) {
            if (texture.id <= 0) texture.id = manager.getTexture(texLoc).getId();
            return texture.id;
        }

        TexBucket(BucketKey key) {
            texLoc = key.texLoc();
            texture = TEXTURE_BINDINGS.computeIfAbsent(texLoc, ignored -> new TextureBinding());
            texture.users++;
            mirrored = key.mirrored();
            styled = key.styled();
            fixedBucket = key.fixedBucket();
            kind = styled ? GeometryProgram.Kind.STYLED : GeometryProgram.Kind.PLAIN;
        }

        void addGroup(CompiledGroup cg) {
            cg.bucket = this;
            cg.bucketSlot = groups.size();
            groups.add(cg);
            liveGroupCount++;
            if (cg.fixedWorld) fixedGroupCount++;
            livePartCount += cg.parts.length;
            layoutChanged();
        }

        void removeGroup(CompiledGroup cg) {
            int slot = cg.bucketSlot;
            if (slot >= 0 && slot < groups.size() && groups.get(slot) == cg) {
                groups.set(slot, null);
                cg.bucketSlot = -1;
                liveGroupCount--;
                if (cg.fixedWorld) fixedGroupCount--;
                tombstoneCount++;
                livePartCount -= cg.parts.length;
                layoutChanged();
            }
        }

        boolean shouldCompact() {
            if (tombstoneCount == 0) return false;
            // When a provisional decal is replaced by its final texture the group
            // can be reinserted under the same key. One dead slot would otherwise
            // prevent batching for the rest of the ride.
            return liveGroupCount == 0 || tombstoneCount > Math.max(64, liveGroupCount / 3)
                    || paintCandidate();
        }

        void compact() {
            Group.compact(groups);
            tombstoneCount = 0;
            compactEpoch++;
            layoutChanged();
        }

        private void layoutChanged() {
            bucketPoseEpoch++;
            poses.invalidate();
            previous.ring = staticPoseSlot = -1;
        }

        private static int growBuffer(int old, long capacity, long keepBytes) {
            int buffer = glCreateBuffers();
            glNamedBufferData(buffer, capacity, GL_DYNAMIC_DRAW);
            if (old != 0) {
                if (keepBytes > 0) glCopyNamedBufferSubData(old, buffer, 0L, 0L, keepBytes);
                glDeleteBuffers(old);
            }
            return buffer;
        }

        private int indexParts(boolean fullRebuild) {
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

            int deltaParts = 0, slice = 0;
            for (int g = startGroupIdx, gs = groups.size(); g < gs; g++) {
                CompiledGroup cg = groups.get(g);
                if (cg == null) continue;
                // Each paint gets its own command range, even for a shared mesh.
                if (batch != null && g == batch.groups[slice]) {
                    models.clear();
                    batch.commands[slice++] = totalCmdCount;
                }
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
                    if (batch != null) batch.parts[deltaParts] = info;
                    deltaParts++;
                }
            }

            if (batch != null) batch.commands[slice] = totalCmdCount;
            return deltaParts;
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
            previous.ring = -1;
            int startGroupIdx = fullRebuild ? 0 : syncedGroupCount;
            int deltaParts = indexParts(fullRebuild);
            int prevPartCount = uploadedPartCount;
            int nextPartTotal = prevPartCount + deltaParts;
            long partBytesTotal = (long) nextPartTotal * PART_BYTES;
            if (partBytesTotal > partCap) {
                long newCap = Math.max(partBytesTotal, Math.max(65536L, partCap * 2L));
                partSsbo = growBuffer(partSsbo, newCap, fullRebuild ? 0L : (long) prevPartCount * PART_BYTES);
                partCap = newCap;
            } else if (fullRebuild && partCap > 0L) {
                // Orphan before offset-0 rewrite so in-flight compute shaders never stall
                glNamedBufferData(partSsbo, partCap, GL_DYNAMIC_DRAW);
            }

            if (styled) {
                long partStyleBytesTotal = (long) nextPartTotal * STYLE_BYTES;
                if (partStyleBytesTotal > partStyleCap) {
                    long newCap = Math.max(partStyleBytesTotal, Math.max(4096L, partStyleCap * 2L));
                    partStyleSsbo = growBuffer(partStyleSsbo, newCap, fullRebuild ? 0L : (long) prevPartCount * STYLE_BYTES);
                    partStyleCap = newCap;
                } else if (fullRebuild && partStyleCap > 0L) {
                    glNamedBufferData(partStyleSsbo, partStyleCap, GL_DYNAMIC_DRAW);
                }
            }

            if (deltaParts > 0) {
                int partIndex = 0;
                int deltaBytes = deltaParts * PART_BYTES;
                ByteBuffer buf = UPLOAD.begin(deltaBytes);
                for (int g = startGroupIdx, gs = groups.size(); g < gs; g++) {
                    CompiledGroup cg = groups.get(g);
                    if (cg == null) continue;
                    for (int p = 0; p < cg.parts.length; p++) {
                        CompiledPart cp = cg.parts[p];
                    writeTransform(buf, cp.localPose, Vec.ZERO, Vec.ZERO, PART_ROT);
                        StandardGeometry.SharedGpuMesh sm = cp.mesh;
                        CmdModelInfo info = batch == null ? models.get(sm) : batch.parts[partIndex++];
                        buf.putFloat(sm.centerX).putFloat(sm.centerY).putFloat(sm.centerZ).putFloat(sm.radius);
                        buf.putInt(g).putInt(info.baseCmdSlot).putInt(info.lodCount).putInt(0);
                    }
                }
                buf.flip();
                glNamedBufferSubData(partSsbo, (long) prevPartCount * PART_BYTES, buf);

                if (styled) {
                    int deltaStyleBytes = deltaParts * STYLE_BYTES;
                    ByteBuffer sbuf = UPLOAD.begin(deltaStyleBytes);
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
            ByteBuffer cbuf = UPLOAD.begin(cmdBytesTotal);
            int baseInst = 0;
            for (int i = 0, ms = orderedModels.size(); i < ms; i++) {
                CmdModelInfo info = orderedModels.get(i);
                StandardGeometry.SharedGpuMesh sm = info.mesh;
                int cap = info.instanceCount;
                for (int lod = 0; lod < info.lodCount; lod++) {
                    int idxCount = sm.lodIndexCount[lod];
                    int firstIdx = sm.iboFirst + sm.lodIndexOffset[lod];
                    writeCommand(cbuf, idxCount, 0, firstIdx, sm.vboFirst, baseInst);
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

        private void releaseBuffers() {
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
            models.clear();
            orderedModels.clear();
            staticPoseSlot = -1;
            staticPoseClearGen = Long.MIN_VALUE;
            uploadedPartCount = totalCmdCount = totalInstSlots = 0;
            previous.ring = -1;
            syncedCompactEpoch = Long.MIN_VALUE;
            syncedGroupCount = 0;
            compactEpoch++;
        }

        void dispose() {
            releaseBuffers();
            groups.clear();
            liveGroupCount = fixedGroupCount = tombstoneCount = livePartCount = 0;
            if (--texture.users == 0) TEXTURE_BINDINGS.remove(texLoc, texture);
        }
    }

    private static final class GroupContrib extends InstanceLayer.Contribution {
        final CompiledGroup[] groups;
        final StandardGeometry.PassEntry[] entries;
        final StandardGeometry.PassEntry[] nonSharedEntries;

        GroupContrib(RendererBackend.Section section, CompiledGroup[] groups, StandardGeometry.PassEntry[] entries,
                     StandardGeometry.PassEntry[] nonSharedEntries, int totalEntries, boolean hasSticker) {
            super(section, totalEntries, hasSticker);
            this.groups = groups;
            this.entries = entries;
            this.nonSharedEntries = nonSharedEntries;
        }
    }

    private static final class LayerCache extends InstanceLayer<GroupContrib> {
        final Map<BucketKey, TexBucket> bucketMap = new LinkedHashMap<>();
        final Map<Long, StandardGeometry.PassEntry[]> nonSharedMap = new LinkedHashMap<>();
        // Moving the placement preview must not scan the entire scene to rebuild image order.
        final Map<Long, StandardGeometry.PassEntry[]> stickerGroups = new LinkedHashMap<>();
        final List<StandardGeometry.PassEntry> stickers = new ArrayList<>();
        TexBucket[] buckets = new TexBucket[0];
        boolean bucketsDirty;
        TexBucket[] packed;
        Long[] paintGroups;

        void attach(Long boxedGid, GroupContrib contrib) {
            if (contrib.hasDecal) stickerGroups.put(boxedGid, contrib.entries);
            if (contrib.nonSharedEntries != null) {
                nonSharedMap.put(boxedGid, contrib.nonSharedEntries);
            }
        }

        void rebuildStickers() {
            stickers.clear();
            for (var entries : stickerGroups.values()) {
                for (var entry : entries) if (entry.sticker) stickers.add(entry);
            }
            StandardGeometry.sortStickers(stickers);
        }

        TexBucket bucket(BucketKey key) {
            TexBucket bucket = bucketMap.get(key);
            if (bucket == null) {
                bucket = new TexBucket(key);
                bucketMap.put(key, bucket);
                bucketsDirty = true;
            }
            return bucket;
        }

        @Override
        void detach(Long boxedGid, GroupContrib contrib) {
            if (contrib.hasDecal) stickerGroups.remove(boxedGid);
            nonSharedMap.remove(boxedGid);
            for (var group : contrib.groups) group.bucket.removeGroup(group);
        }

        TexBucket[] renderBuckets(Map<Long, Pose> world) {
            if (packed == null) return buckets;
            // With mixed winding we need two consecutive draws per texture.
            for (Long id : paintGroups) {
                Pose pose = world.get(id);
                if (pose != null && pose.flipsWinding()) return buckets;
            }
            return packed;
        }

        void discardBatches() {
            if (packed == null) return;
            for (var b : packed) if (b.batch != null) b.dispose();
            packed = null;
            paintGroups = null;
        }

        void planPaint() {
            var reuse = new IdentityHashMap<TexBucket, TexBucket>();
            if (packed != null) {
                for (var b : packed) if (b.batch != null) reuse.put(b.batch.sources[0], b);
            }
            var result = new ArrayList<TexBucket>(buckets.length);
            var ids = new HashSet<Long>();
            for (int first = 0; first < buckets.length;) {
                TexBucket current = buckets[first];
                int end = first;
                int parts = 0;
                while (end < buckets.length && end - first < Long.SIZE && buckets[end].smallPaint()
                        && parts + buckets[end].livePartCount <= PaintBatch.MAX_PARTS) {
                    parts += buckets[end++].livePartCount;
                }
                if (end - first < 2) {
                    result.add(current);
                    first++;
                    continue;
                }
                TexBucket job = reuse.get(current);
                if (job != null && job.batch.unchanged(buckets, first, end)) {
                    reuse.remove(current);
                } else {
                    job = new TexBucket(new BucketKey(current.texLoc, false, false, false));
                    job.batch = new PaintBatch(job, buckets, first, end);
                }
                for (var g : job.groups) ids.add(g.boxedGroupId);
                result.add(job);
                first = end;
            }
            for (var old : reuse.values()) old.dispose();
            for (var b : buckets) b.plannedEpoch = b.bucketPoseEpoch;
            packed = ids.isEmpty() ? null : result.toArray(TexBucket[]::new);
            paintGroups = ids.isEmpty() ? null : ids.toArray(Long[]::new);
        }

        void dispose() {
            discardBatches();
            for (var b : bucketMap.values()) b.dispose();
            bucketMap.clear();
            resetLayer();
            nonSharedMap.clear();
            stickerGroups.clear();
            stickers.clear();
            buckets = new TexBucket[0];
            bucketsDirty = false;
        }
    }

    private static final LayerCache[] LAYER_CACHES = {
            new LayerCache(), new LayerCache(), new LayerCache()
    };

    private static final Pass[] ALL_PASSES = { Pass.SOLID, Pass.CUTOUT, Pass.TRANSLUCENT };

    private static final class PreparedLayerState {
        private static final TexBucket[] EMPTY = new TexBucket[0];
        TexBucket[] buckets = EMPTY;
        int[] activeBucketIdx = new int[16];
        int[] activeRingSlots = new int[16];
        int[] activeTexIds = new int[16];
        boolean[] activeMirrored = new boolean[16];
        int activeCount;
        int totalMdiCmds, totalMdiDraws;
        int totalSharedEntries;
        boolean supported = true;
        final List<StandardGeometry.PassEntry> fallbackEntries = new ArrayList<>(16);

        void ensureCapacity(int n) {
            if (activeBucketIdx.length < n) {
                int next = Math.max(n, activeBucketIdx.length * 2);
                activeBucketIdx = Arrays.copyOf(activeBucketIdx, next);
                activeRingSlots = Arrays.copyOf(activeRingSlots, next);
                activeTexIds = Arrays.copyOf(activeTexIds, next);
                activeMirrored = Arrays.copyOf(activeMirrored, next);
            }
        }

        void activate(int bucket, TextureManager texManager) {
            TexBucket b = buckets[bucket];
            VisibleSlot slot = b.previous;
            if (slot.ring == VisibleSlot.HIDDEN) return;
            int texId = 0;
            if (b.batch != null) b.batch.resolveTextures(texManager);
            else texId = b.textureId(texManager);
            add(bucket, slot.ring, texId, slot.mirrored);
            if (slot.reverseRing >= 0) add(bucket, slot.reverseRing, texId, !slot.mirrored);
        }

        private void add(int bucket, int slot, int texture, boolean mirrored) {
            ensureCapacity(activeCount + 1);
            activeBucketIdx[activeCount] = bucket;
            activeRingSlots[activeCount] = slot;
            activeTexIds[activeCount] = texture;
            activeMirrored[activeCount] = mirrored;
            activeCount++;
            PaintBatch batch = buckets[bucket].batch;
            if (batch == null) {
                totalMdiDraws++;
                totalMdiCmds += buckets[bucket].totalCmdCount;
            } else {
                for (int i = 0; i < batch.textures.length; i++) {
                    if (batch.textures[i] >= 0) {
                        totalMdiDraws++;
                        totalMdiCmds += batch.commands[i + 1] - batch.commands[i];
                    }
                }
            }
        }

        void reset() {
            buckets = EMPTY;
            activeCount = 0;
            totalMdiCmds = totalMdiDraws = totalSharedEntries = 0;
            supported = true;
            fallbackEntries.clear();
        }
    }

    private static final PreparedLayerState[] PREPARED_LAYERS = {
            new PreparedLayerState(), new PreparedLayerState(), new PreparedLayerState()
    };
    private static long preparedFrameId = Long.MIN_VALUE;
    private static Object preparedView;
    private static RendererBackend.Snapshot preparedScene;

    private static final CullProgram[] CULL_PROGRAMS = Arrays.stream(GeometryProgram.Kind.values())
            .map(kind -> new CullProgram(kind, false)).toArray(CullProgram[]::new);

    private static final InstanceUploadBuffer UPLOAD = new InstanceUploadBuffer();
    private static final float[] PART_ROT = new float[9];

    private FullInstancedGeometry() {}

    /**
     * Startup shader-binary prewarm ONLY: compiles and caches compute program binaries via
     * {@link ShaderBinaryCache} without allocating any VAO, SSBO, or GPU mesh arena.
     */
    static void prewarm() {
        if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL45) return;
        for (CullProgram cull : CULL_PROGRAMS) cull.ensure();
    }

    static boolean isSupported() {
        return CULL_PROGRAMS[GeometryProgram.Kind.PLAIN.ordinal()].ensure();
    }

    private static int layerIndex(Pass pass) {
        return switch (pass) {
            case CUTOUT -> 1;
            case TRANSLUCENT -> 2;
            default -> 0;
        };
    }

    private static void syncLayerCache(LayerCache cache, Pass pass, RendererBackend.Snapshot scene, float defaultSky) {
        var eng = ClientRenderState.engine();
        cache.materials.update(scene.groupStyles(), false);
        if (cache.current(eng)) return;
        int layerIdx = layerIndex(pass);
        Map<Long, StandardGeometry.GroupBucketCache> groupMap = StandardGeometry.groupBucketsView(scene);
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();

        // A consist can contain many identical layouts. Limit reuse to this synchronization,
        // so removed meshes, new textures and user edits cannot keep stale arena offsets.
        var layouts = new Int2ObjectOpenHashMap<GroupContrib>();
        boolean stickersChanged = cache.sync(eng, groupMap, false, group -> {
            var entries = group.entriesForLayer(layerIdx);
            if (entries.length == 0) return null;
            var style = groupStyles.get(group.boxedGroupId);
            boolean styled = style != null && !style.isDefault();
            var contribution = buildGroupContrib(cache, layouts, group, entries, pass, defaultSky, styled);
            cache.attach(group.boxedGroupId, contribution);
            return contribution;
        });
        if (stickersChanged) cache.rebuildStickers();
        compactAndRefreshBuckets(cache);
    }

    private static void compactAndRefreshBuckets(LayerCache cache) {
        boolean changedPaint = false;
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
            if (b.plannedEpoch != b.bucketPoseEpoch && b.paintTexture()) {
                changedPaint = true;
            }
        }
        if (cache.bucketsDirty) {
            changedPaint |= cache.packed != null;
            cache.buckets = cache.bucketMap.values().toArray(TexBucket[]::new);
            if (cache.buckets.length > 1) {
                final boolean transLayer = cache == LAYER_CACHES[2];
                // On translucent layer keep LED/VectorSurface buckets strictly BEFORE BLOCK_ATLAS cover glass;
                // within each category group consecutive draws using the same program.
                Arrays.sort(cache.buckets, (a, b) -> {
                    if (transLayer) {
                        boolean aAtlas = net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS.equals(a.texLoc);
                        boolean bAtlas = net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS.equals(b.texLoc);
                        int tc = Boolean.compare(aAtlas, bAtlas);
                        if (tc != 0) return tc;
                    }
                    int sc = a.kind.compareTo(b.kind);
                    if (sc != 0) return sc;
                    int mc = Boolean.compare(a.mirrored, b.mirrored);
                    if (mc != 0) return mc;
                    return Boolean.compare(b.fixedBucket, a.fixedBucket);
                });
            }
            cache.bucketsDirty = false;
        }
        if (changedPaint) cache.planPaint();
    }

    private static GroupContrib buildGroupContrib(LayerCache cache, Int2ObjectOpenHashMap<GroupContrib> layouts,
                                                   StandardGeometry.GroupBucketCache group,
                                                   StandardGeometry.PassEntry[] entries, Pass pass,
                                                   float defaultSky, boolean groupHasStyle) {
        var section = group.section;
        Map<BucketKey, ArrayList<CompiledPart>> byBucket = null;
        ArrayList<StandardGeometry.PassEntry> nonShared = null;
        int sharedCount = 0;
        boolean hasSticker = false;
        BucketKey lastKey = null;
        ArrayList<CompiledPart> current = null;
        boolean isStaticWorld = section.revision().host() instanceof dev.hexie.renderer.StructureRevision.SurfaceHostId.World;
        boolean fixedWorldPose = section.revision().fixedWorldPose();
        boolean fixedBucket = fixedWorldPose || (isStaticWorld && isFixedWorldGroup(group.groupId));
        var instances = section.sharedInstances();
        boolean reusable = !isStaticWorld && !fixedBucket && !groupHasStyle && !instances.isEmpty();
        // Never hash every pose and style for every pass. The size and first mesh
        // select a candidate only. Exact list equality also checks order and overrides.
        int key = reusable ? 31 * instances.size() + System.identityHashCode(instances.getFirst().mesh()) : 0;
        if (reusable) {
            var match = layouts.get(key);
            if (match != null && match.section.sharedInstances().equals(instances)) {
                var copies = new CompiledGroup[match.groups.length];
                for (int i = 0; i < copies.length; i++) {
                    var source = match.groups[i];
                    copies[i] = new CompiledGroup(group.transform(), source);
                    source.bucket.addGroup(copies[i]);
                }
                return new GroupContrib(section, copies, entries, null, match.entryCount, false);
            }
        }
        for (int i = 0; i < entries.length; i++) {
            StandardGeometry.PassEntry pe = entries[i];
            // Submit shared and dynamic stickers together in layer order. PixelDraws
            // still reuses shared GPU meshes when no vertex deformation is active.
            if (pe.sticker) {
                hasSticker = true;
                continue;
            }
            if (pe.sharedCompiled == null) {
                if (nonShared == null) nonShared = new ArrayList<>(4);
                nonShared.add(pe);
                continue;
            }
            StandardGeometry.SharedGpuMesh sm = StandardGeometry.getOrUploadSharedGpuMesh(pe.sharedCompiled, pe.mesh, defaultSky);
            if (sm.vboFirst < 0 || sm.lodCount <= 0) continue;
            Pose lp = pe.localPose;
            boolean localMirrored = lp != Pose.IDENTITY && lp.flipsWinding();
            InstanceStyle partStyle = pe.mesh.style();
            boolean partStyled = groupHasStyle || !partStyle.isDefault();
            ResourceLocation texLoc = StandardGeometry.resolveTexture(pe.mesh.material(), pass);
            // A carriage wall typically uses the block atlas for hundreds of consecutive parts.
            if (lastKey == null || lastKey.texLoc != texLoc
                    || lastKey.mirrored != localMirrored || lastKey.styled != partStyled) {
                lastKey = new BucketKey(texLoc, localMirrored, partStyled, fixedBucket);
                if (byBucket == null) byBucket = new LinkedHashMap<>(4);
                current = byBucket.get(lastKey);
                if (current == null) {
                    current = new ArrayList<>(Math.min(entries.length - i, 64));
                    byBucket.put(lastKey, current);
                }
            }
            current.add(new CompiledPart(sm, lp, partStyle));
            sharedCount++;
        }
        var groups = new CompiledGroup[byBucket == null ? 0 : byBucket.size()];
        if (byBucket != null) {
            int index = 0;
            for (var entry : byBucket.entrySet()) {
                var compiled = new CompiledGroup(group.transform(), isStaticWorld, fixedWorldPose,
                        entry.getValue().toArray(CompiledPart[]::new));
                cache.bucket(entry.getKey()).addGroup(compiled);
                groups[index++] = compiled;
            }
        }
        StandardGeometry.PassEntry[] nsArr = nonShared == null ? null : nonShared.toArray(StandardGeometry.PassEntry[]::new);
        var result = new GroupContrib(section, groups, entries, nsArr, sharedCount, hasSticker);
        if (reusable && nsArr == null && !hasSticker) layouts.put(key, result);
        return result;
    }

    /** Prepare all three layers before the first draw and share one memory barrier across them. */
    private static void prepareAllLayers(Object view, RendererBackend.Snapshot scene, Vec eye, float defaultSky,
                                         boolean hasFrustum, float[] frustumPlanes) {
        long frame = ClientRenderState.engine().route().frameId();
        if (preparedFrameId == frame && preparedScene == scene && Objects.equals(preparedView, view)) return;

        float[] planes = hasFrustum ? frustumPlanes : null;
        try (var cull = new CullPass(eye, planes, false, true)) {
            var preparation = new LayerPreparation(scene, eye, planes, cull);
            for (int layer = 0; layer < ALL_PASSES.length; layer++) preparation.prepare(layer, defaultSky);
        }
        preparedFrameId = frame;
        preparedView = view;
        preparedScene = scene;
    }

    private static final class LayerPreparation {
        private static long sequence;
        private final long passNumber = ++sequence;
        private final RendererBackend.Snapshot scene;
        private final Map<Long, Pose> poses;
        private final Map<Long, InstanceStyle> styles;
        private final Set<Long> deformed;
        private final Vec eye;
        private final float[] planes;
        private final CullPass cull;
        private final GroupInputs inputs = new GroupInputs();
        private final TextureManager textures = Minecraft.getInstance().getTextureManager();
        private final boolean current;
        private final long clearGen, poseVersion, viewRevision;

        LayerPreparation(RendererBackend.Snapshot scene, Vec eye, float[] planes, CullPass cull) {
            this.scene = scene;
            this.eye = eye;
            this.planes = planes;
            this.cull = cull;
            poses = scene.world();
            styles = scene.groupStyles();
            deformed = scene.deformed().keySet();
            var renderer = ClientRenderState.engine();
            current = renderer.snapshot() == scene;
            clearGen = renderer.clearGeneration();
            poseVersion = renderer.poseVersion();
            viewRevision = CULL_VIEW.update(eye, planes != null, planes);
        }

        void prepare(int layer, float defaultSky) {
            Pass pass = ALL_PASSES[layer];
            LayerCache cache = LAYER_CACHES[layer];
            PreparedLayerState state = PREPARED_LAYERS[layer];
            state.reset();
            syncLayerCache(cache, pass, scene, defaultSky);
            boolean opaque = pass != Pass.TRANSLUCENT;
            state.totalSharedEntries = cache.attachedSubmissions(scene, opaque);
            collectFallback(cache, state, opaque);
            state.buckets = cache.renderBuckets(poses);
            state.ensureCapacity(state.buckets.length);

            for (int index = 0; index < state.buckets.length; index++) {
                TexBucket bucket = state.buckets[index];
                if (bucket.livePartCount <= 0) continue;
                bucket.syncGpu();
                if (bucket.uploadedPartCount <= 0 || bucket.totalCmdCount <= 0) continue;
                CullProgram program = CULL_PROGRAMS[bucket.kind.ordinal()];
                if (!program.ensure()) {
                    state.supported = false;
                    state.activeCount = 0;
                    state.totalMdiCmds = state.totalMdiDraws = 0;
                    return;
                }
                prepareBucket(state, index, program, opaque);
            }
        }

        private boolean included(Long id, boolean opaque) {
            return poses.containsKey(id) && (!opaque || styles.isEmpty() || !scene.groupStyle(id).isTranslucentTint());
        }

        private void collectFallback(LayerCache cache, PreparedLayerState state, boolean opaque) {
            var entries = state.fallbackEntries;
            for (var entry : cache.nonSharedMap.entrySet()) {
                if (!deformed.contains(entry.getKey()) && included(entry.getKey(), opaque)) {
                    Collections.addAll(entries, entry.getValue());
                }
            }
            // Mark only the affected buckets. The paint batches refer to the same source groups.
            for (Long id : deformed) {
                var contribution = cache.liveGroups.get(id);
                if (contribution == null) continue;
                for (var group : contribution.groups) group.markDeformed(passNumber);
                if (included(id, opaque)) {
                    state.totalSharedEntries -= contribution.entryCount;
                    if (contribution.hasDecal) {
                        for (var entry : contribution.entries) if (!entry.sticker) entries.add(entry);
                    } else {
                        Collections.addAll(entries, contribution.entries);
                    }
                }
            }
            // Translucent tints move solid and cutout geometry into the translucent pass.
            if (!opaque && !cache.materials.translucent.isEmpty()) {
                var groups = StandardGeometry.groupBucketsView(scene);
                for (Long id : cache.materials.translucent) {
                    if (!poses.containsKey(id)) continue;
                    var group = groups.get(id);
                    if (group == null) continue;
                    Collections.addAll(entries, group.entriesForLayer(0));
                    Collections.addAll(entries, group.entriesForLayer(1));
                }
            }
            // PixelDraws resolves current poses and deformations for these entries.
            for (int i = 0; i < cache.stickers.size(); i++) entries.add(cache.stickers.get(i));
        }

        private void prepareBucket(PreparedLayerState state, int index, CullProgram program, boolean opaque) {
            TexBucket bucket = state.buckets[index];
            // A CPU deformation changes which instances are drawn without changing any poses.
            long revision = current && !bucket.hasDeformation(passNumber)
                    ? bucket.poses.update(poseVersion, scene, bucket.groups) : -1;
            if (!bucket.previous.matches(viewRevision, revision, clearGen)) {
                updateVisibility(bucket, program, opaque, revision);
            }
            state.activate(index, textures);
        }

        private void updateVisibility(TexBucket bucket, CullProgram program, boolean opaque, long revision) {
            boolean fixed = revision >= 0 && bucket.fixedBucket && !bucket.styled && bucket.liveGroupCount > 0
                    && bucket.fixedGroupCount == bucket.liveGroupCount;
            boolean resident = fixed && bucket.staticPoseSlot >= 0 && bucket.staticPoseClearGen == clearGen
                    && bucket.staticPoseRevision == revision;
            if (resident) {
                if (planes != null && bucket.staticBounds.outside(planes, eye.x(), eye.y(), eye.z(), false)) {
                    bucket.previous.hidden(viewRevision, revision, clearGen);
                    return;
                }
                inputs.normal = bucket.staticHasNormal;
                inputs.flipped = bucket.staticHasFlipped;
            } else {
                packGroups(bucket, opaque, revision >= 0);
                if (inputs.active == 0) {
                    bucket.previous.hidden(viewRevision, revision, clearGen);
                    return;
                }
                if (bucket.batch != null) bucket.batch.recordVisibility(inputs.poses);
            }
            dispatch(bucket, program, fixed, resident, revision);
        }

        private void packGroups(TexBucket bucket, boolean opaque, boolean resolved) {
            inputs.reset(UPLOAD, bucket.groups.size(), bucket.styled);
            for (int i = 0; i < bucket.groups.size(); i++) {
                CompiledGroup group = bucket.groups.get(i);
                if (group == null || group.deformedInPass == passNumber) {
                    inputs.hide(i);
                    continue;
                }
                GroupTransform source = group.source;
                if (current && !resolved) source.resolve(poseVersion, scene);
                Pose pose = current ? source.submittedPose : poses.get(group.boxedGroupId);
                InstanceStyle style = current ? source.submittedStyle : styles.get(group.boxedGroupId);
                if (pose == null || opaque && style != null && style.isTranslucentTint()) {
                    inputs.hide(i);
                    continue;
                }
                PackedPose transform = source.transform;
                transform.update(pose);
                if (planes != null && !group.fixedWorld && group.boundRadius > 0f && !transform.visible(
                        eye, planes, group.boundCx, group.boundCy, group.boundCz, group.boundRadius, 3f, false)) {
                    inputs.hide(i);
                    continue;
                }
                inputs.put(i, transform, style);
            }
        }

        private void dispatch(TexBucket bucket, CullProgram program, boolean fixed, boolean resident, long revision) {
            long cmdBytes = (long) bucket.totalCmdCount * CMD_BYTES;
            long instanceBytes = (long) bucket.totalInstSlots * INSTANCE_BYTES;
            long styleBytes = bucket.styled ? (long) bucket.totalInstSlots * STYLE_BYTES : 0;
            int ring = bucket.ensureRingSlot(resident ? 0 : (long) inputs.poseFloats * Float.BYTES,
                    resident ? 0 : (long) inputs.styleFloats * Float.BYTES, cmdBytes, instanceBytes, styleBytes);
            int poseSlot = resident ? bucket.staticPoseSlot : ring;
            if (!resident) upload(bucket, ring, fixed, revision);
            cull.inputs(program, bucket.uploadedPartCount, bucket.partSsbo, bucket.groupPoseSsbo[poseSlot],
                    bucket.partStyleSsbo, bucket.groupStyleSsbo[ring]);
            boolean both = inputs.normal && inputs.flipped;
            cull.dispatch(bucket.cmdTemplateSsbo, cmdBytes, bucket.cmdBuf[ring],
                    bucket.outInstBuf[ring], bucket.outStyleBuf[ring], both ? 1 : 0);
            int reverse = -1;
            if (both) {
                reverse = bucket.ensureRingSlot(0L, 0L, cmdBytes, instanceBytes, styleBytes);
                cull.dispatch(bucket.cmdTemplateSsbo, cmdBytes, bucket.cmdBuf[reverse],
                        bucket.outInstBuf[reverse], bucket.outStyleBuf[reverse], -1);
            }
            boolean mirrored = inputs.normal ? bucket.mirrored : !bucket.mirrored;
            bucket.previous.set(viewRevision, revision, clearGen, ring, reverse, mirrored);
        }

        private void upload(TexBucket bucket, int ring, boolean fixed, long revision) {
            glNamedBufferSubData(bucket.groupPoseSsbo[ring], 0L, UPLOAD.pack(inputs.poses, inputs.poseFloats));
            if (bucket.styled) {
                glNamedBufferSubData(bucket.groupStyleSsbo[ring], 0L, UPLOAD.pack(inputs.styles, inputs.styleFloats));
            }
            if (fixed && inputs.active == bucket.liveGroupCount) {
                bucket.staticPoseSlot = ring;
                bucket.staticPoseClearGen = clearGen;
                bucket.staticPoseRevision = revision;
                bucket.staticHasNormal = inputs.normal;
                bucket.staticHasFlipped = inputs.flipped;
                bucket.staticBounds.reset();
                for (var group : bucket.groups) {
                    if (group != null) group.source.transform.include(bucket.staticBounds, group.boundCx, group.boundCy,
                            group.boundCz, group.boundRadius);
                }
            } else if (bucket.staticPoseSlot == ring) {
                bucket.staticPoseSlot = -1;
            }
        }
    }

    /** Draw shared geometry. A null result asks the caller to handle the whole pass.
     * Otherwise consume the returned fallback entries before preparing another view. */
    static List<StandardGeometry.PassEntry> drawPass(Object view, Pass pass, RendererBackend.Snapshot scene,
                                                     Vec eye, float defaultSky, boolean hasFrustum, float[] frustumPlanes,
                                                     int volumeId, WorldLightVolume.Grid grid, Runnable enableLightmap,
                                                     float[] modelView, float[] projection,
                                                     float fogStart, float fogEnd, float[] fogColor) {
        if (!isSupported()) return null;
        prepareAllLayers(view, scene, eye, defaultSky, hasFrustum, frustumPlanes);
        PreparedLayerState state = PREPARED_LAYERS[layerIndex(pass)];
        if (!state.supported) return null;
        if (state.activeCount > 0) {
            drawBuckets(state, pass, eye, volumeId, grid, enableLightmap, modelView, projection, fogStart, fogEnd, fogColor);
        }
        ClientRenderState.engine().ownership().recordFastHexieSubmitted(state.totalSharedEntries);
        return state.fallbackEntries;
    }

    private static void drawBuckets(PreparedLayerState state, Pass pass, Vec eye,
                                    int volumeId, WorldLightVolume.Grid grid, Runnable enableLightmap,
                                    float[] modelView, float[] projection, float fogStart, float fogEnd, float[] fogColor) {

        ClientRenderState.timings.mdiCommands += state.totalMdiCmds;
        ClientRenderState.timings.mdiBuckets += state.totalMdiDraws;

        final TexBucket[] buckets = state.buckets;
        final int finalActiveCount = state.activeCount;
        final boolean isTransPass = pass == Pass.TRANSLUCENT;
        final int[] activeBucketIdx = state.activeBucketIdx;
        final int[] activeRingSlots = state.activeRingSlots;
        final int[] activeTexIds = state.activeTexIds;
        final boolean[] activeMirrored = state.activeMirrored;
        StandardGeometry.executeFullPassDraw(pass, eye, volumeId, grid, enableLightmap,
                modelView, projection, fogStart, fogEnd, fogColor, finalActiveCount,
                index -> buckets[activeBucketIdx[index]].kind, (program, first, limit) -> {
                    int vao = StandardGeometry.fullVaoId();
                    boolean lastMirrored = false;
                    try {
                        for (int a = first; a < limit; a++) {
                            TexBucket b = buckets[activeBucketIdx[a]];
                            int slot = activeRingSlots[a];
                            boolean mirrored = activeMirrored[a];
                            if (mirrored != lastMirrored) {
                                glFrontFace(mirrored ? GL_CW : GL_CCW);
                                lastMirrored = mirrored;
                            }
                            if (b.styled) {
                                StandardGeometry.bindStyleBuffer(b.outStyleBuf[slot], 0L);
                            }
                            boolean atlas = net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS.equals(b.texLoc);
                            program.selectTexture(isTransPass, atlas);
                            glVertexArrayVertexBuffer(vao, 1, b.outInstBuf[slot], 0L, INSTANCE_BYTES);
                            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, b.cmdBuf[slot]);
                            PaintBatch batch = b.batch;
                            if (batch == null) {
                                RenderSystem.bindTexture(activeTexIds[a]);
                                glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, b.totalCmdCount, CMD_BYTES);
                            } else {
                                for (int i = 0; i < batch.textures.length; i++) {
                                    int id = batch.textures[i];
                                    if (id < 0) continue;
                                    RenderSystem.bindTexture(id);
                                    int start = batch.commands[i];
                                    int count = batch.commands[i + 1] - start;
                                    glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT,
                                            (long) start * CMD_BYTES, count, CMD_BYTES);
                                }
                            }
                        }
                    } finally {
                        if (lastMirrored) {
                            glFrontFace(GL_CCW);
                        }
                        StandardGeometry.disableStyleBinding();
                    }
                });
    }

    static void clearScene() {
        for (var c : LAYER_CACHES) c.dispose();
        for (var p : PREPARED_LAYERS) p.reset();
        preparedFrameId = Long.MIN_VALUE;
        preparedView = null;
        preparedScene = null;
    }

    static void dispose() {
        clearScene();
        for (CullProgram cull : CULL_PROGRAMS) cull.dispose();
        UPLOAD.close();
    }
}
