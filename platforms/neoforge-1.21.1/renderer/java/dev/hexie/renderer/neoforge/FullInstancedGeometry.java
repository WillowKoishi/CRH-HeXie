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
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

import static dev.hexie.renderer.neoforge.InstanceCulling.*;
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
        return InstanceCulling.source(kind, false);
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
        float cellX, cellY, cellZ;
        float localTx, localTy, localTz;
        final float boundCx, boundCy, boundCz, boundRadius;
        float cachedMaxScale = 1.0f;

        // Only the immutable local parts and their bounds are shared. World transforms,
        // visibility and bucket slots always belong to the individual moving group.
        CompiledGroup(Long groupId, CompiledGroup source) {
            this.groupId = groupId;
            this.boxedGroupId = groupId;
            staticWorld = false;
            fixedWorld = false;
            parts = source.parts;
            boundCx = source.boundCx;
            boundCy = source.boundCy;
            boundCz = source.boundCz;
            boundRadius = source.boundRadius;
        }

        CompiledGroup(Long boxedGroupId, boolean staticWorld, boolean fixedWorldPose, CompiledPart[] parts) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.staticWorld = staticWorld;
            this.fixedWorld = fixedWorldPose || (staticWorld && isFixedWorldGroup(this.groupId));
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

    // Reuse only the previous visibility result, never the shaded frame. The compute
    // shader reads the eye, planes, geometry, group poses, styles and winding sign.
    // Compare the actual inputs, including camera changes smaller than one block.
    static final class CullView {
        private final float[] planes = new float[24];
        private Vec eye;
        private boolean clipped;
        private long revision;

        long update(Vec next, boolean hasFrustum, float[] nextPlanes) {
            if (!next.equals(eye) || clipped != hasFrustum
                    || hasFrustum && !Arrays.equals(planes, 0, 24, nextPlanes, 0, 24)) {
                eye = next;
                clipped = hasFrustum;
                if (clipped) System.arraycopy(nextPlanes, 0, planes, 0, 24);
                revision++;
            }
            return revision;
        }
    }

    private static final CullView CULL_VIEW = new CullView();

    static final class CullResult {
        private static final int MAX_FLOATS = 16384;
        private long view, layout, clear;
        private float[] poses;
        private float[] styles;
        private boolean fixed;
        private int winding;
        int slot = -1;
        int mirroredSlot = -1;

        boolean matches(long view, long layout, long clear, boolean fixed, int winding,
                        float[] poses, int count, float[] styles, int styleCount) {
            if (slot >= 0 && this.view == view && this.layout == layout && this.clear == clear
                    && this.fixed == fixed && this.winding == winding && (fixed || same(this.poses, poses, count)
                    && same(this.styles, styles, styleCount))) return true;
            slot = mirroredSlot = -1;
            this.view = view;
            this.layout = layout;
            this.clear = clear;
            this.fixed = fixed;
            this.winding = winding;
            this.poses = fixed ? null : copy(this.poses, poses, count);
            this.styles = fixed ? null : copy(this.styles, styles, styleCount);
            return false;
        }

        private static boolean same(float[] previous, float[] values, int count) {
            return count == 0 ? previous == null : previous != null && previous.length == count
                    && Arrays.equals(previous, 0, count, values, 0, count);
        }

        private static float[] copy(float[] target, float[] values, int count) {
            // Larger changing batches remain on the normal streaming path.
            if (count == 0 || count > MAX_FLOATS) return null;
            if (target == null || target.length != count) return Arrays.copyOf(values, count);
            System.arraycopy(values, 0, target, 0, count);
            return target;
        }
    }

    // Multiple small paint jobs share an upload and a cull dispatch. Draw order and
    // texture bindings stay separate, including when paints use the same mesh.
    private static final class PaintBatch {
        // Every group must fit in the retained visibility snapshot, even at one part per group.
        static final int MAX_PARTS = CullResult.MAX_FLOATS / GROUP_POSE_FLOATS;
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

        void resolveTextures(TextureManager manager, float[] poses) {
            for (int i = 0; i < sources.length; i++) {
                textures[i] = -1;
                for (int g = groups[i]; g < groups[i + 1]; g++) {
                    if (poses[g * GROUP_POSE_FLOATS + 15] != 0f) {
                        textures[i] = sources[i].textureId(manager);
                        break;
                    }
                }
            }
        }
    }

    private static final class TexBucket {
        final CullResult previous = new CullResult();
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
        long syncedFixedEpoch = Long.MIN_VALUE;
        long syncedFixedClearGen = Long.MIN_VALUE;
        // Static-world zero-upload GPU pose cache (decoupled from unrelated dynamic sectionsVersion/worldSize churn!)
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
            cg.bucketSlot = groups.size();
            groups.add(cg);
            liveGroupCount++;
            if (cg.fixedWorld) fixedGroupCount++;
            livePartCount += cg.parts.length;
            bucketPoseEpoch++;
            syncedFixedEpoch = Long.MIN_VALUE;
            staticPoseSlot = -1;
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
                bucketPoseEpoch++;
                syncedFixedEpoch = Long.MIN_VALUE;
                staticPoseSlot = -1;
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
            bucketPoseEpoch++;
            syncedFixedEpoch = Long.MIN_VALUE;
            staticPoseSlot = -1;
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
            previous.slot = -1;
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
            syncedFixedEpoch = Long.MIN_VALUE;
            syncedFixedClearGen = Long.MIN_VALUE;
            uploadedPartCount = totalCmdCount = totalInstSlots = 0;
            previous.slot = -1;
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

    private static final class GroupContrib {
        final RendererBackend.Section section;
        final Map<BucketKey, CompiledGroup> byBucket;
        final StandardGeometry.PassEntry[] nonSharedEntries;
        final int totalEntries;

        GroupContrib(RendererBackend.Section section,
                     Map<BucketKey, CompiledGroup> byBucket,
                     StandardGeometry.PassEntry[] nonSharedEntries,
                     int totalEntries) {
            this.section = section;
            this.byBucket = byBucket;
            this.nonSharedEntries = nonSharedEntries;
            this.totalEntries = totalEntries;
        }
    }

    private static final class LayerCache {
        long sectionsVersion = Long.MIN_VALUE;
        long changeSeq = -1L;
        long clearGen = Long.MIN_VALUE;
        final MaterialChanges materials = new MaterialChanges();
        int totalSharedEntries;
        final Map<Long, GroupContrib> liveGroups = new HashMap<>();
        final Map<BucketKey, TexBucket> bucketMap = new LinkedHashMap<>();
        final Map<Long, StandardGeometry.PassEntry[]> nonSharedMap = new LinkedHashMap<>();
        TexBucket[] buckets = new TexBucket[0];
        boolean bucketsDirty;
        TexBucket[] packed;
        Long[] paintGroups;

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
                while (end < buckets.length && end - first < 64 && buckets[end].smallPaint()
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
            liveGroups.clear();
            nonSharedMap.clear();
            buckets = new TexBucket[0];
            totalSharedEntries = 0;
            sectionsVersion = Long.MIN_VALUE;
            changeSeq = -1L;
            materials.clear();
            clearGen = Long.MIN_VALUE;
            bucketsDirty = false;
        }
    }

    private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet layerChangedScratch =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(64);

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

        void activate(int bucket, boolean normal, TextureManager texManager) {
            TexBucket b = buckets[bucket];
            int texId = 0;
            if (b.batch != null) b.batch.resolveTextures(texManager, b.previous.poses);
            else texId = b.textureId(texManager);
            add(bucket, b.previous.slot, texId, normal ? b.mirrored : !b.mirrored);
            if (b.previous.mirroredSlot >= 0) add(bucket, b.previous.mirroredSlot, texId, !b.mirrored);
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
            totalMdiCmds = totalMdiDraws = 0;
            totalSharedEntries = 0;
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

    private static final class CullProgram {
        final GeometryProgram.Kind kind;
        int id, partCount, windingSign, hasFrustum, planes, eyeCell, eyeLocal;
        boolean failed;
        boolean uniformsSet;

        CullProgram(GeometryProgram.Kind kind) {
            this.kind = kind;
        }

        String name() {
            return "hexie_full_cull_" + kind.suffix;
        }

        boolean ensure() {
            if (id != 0) return true;
            if (failed) return false;
            id = ShaderBinaryCache.linkCompute(name(), cullSource(kind));
            if (id == 0) {
                failed = true;
                return false;
            }
            partCount = glGetUniformLocation(id, "u_PartCount");
            windingSign = glGetUniformLocation(id, "u_WindingSign");
            hasFrustum = glGetUniformLocation(id, "u_HasFrustum");
            planes = glGetUniformLocation(id, "u_Planes");
            eyeCell = glGetUniformLocation(id, "u_EyeCell");
            eyeLocal = glGetUniformLocation(id, "u_EyeLocal");
            return true;
        }
    }

    private static final CullProgram[] CULL_PROGRAMS = Arrays.stream(GeometryProgram.Kind.values())
            .map(CullProgram::new).toArray(CullProgram[]::new);

    private static final InstanceUploadBuffer UPLOAD = new InstanceUploadBuffer();
    private static final float[] GROUP_ROT = new float[9];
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
        long ver = eng.sectionsVersion();
        cache.materials.update(scene.groupStyles(), false);
        if (cache.sectionsVersion == ver && cache.materials.changed.isEmpty()) return;
        cache.sectionsVersion = ver;
        int layerIdx = layerIndex(pass);
        Map<Long, StandardGeometry.GroupBucketCache> groupMap = StandardGeometry.groupBucketsView(scene);
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();

        // A consist can contain many identical layouts. Limit reuse to this synchronization,
        // so removed meshes, new textures and user edits cannot keep stale arena offsets.
        var layouts = new Int2ObjectOpenHashMap<GroupContrib>();
        long curClearGen = eng.clearGeneration();
        layerChangedScratch.clear();
        long nextSeq = eng.copyChangedGroupsSince(cache.changeSeq, cache.clearGen, layerChangedScratch);

        if (nextSeq >= 0L) {
            cache.changeSeq = nextSeq;
            layerChangedScratch.addAll(cache.materials.changed);
            var it = layerChangedScratch.iterator();
            while (it.hasNext()) {
                Long boxedGid = Long.valueOf(it.nextLong());
                StandardGeometry.GroupBucketCache gc = groupMap.get(boxedGid);
                GroupContrib prev = cache.liveGroups.get(boxedGid);
                if (gc == null) {
                    if (prev != null) {
                        removeContrib(cache, boxedGid, prev);
                        cache.liveGroups.remove(boxedGid);
                    }
                    continue;
                }
                if (prev != null && prev.section == gc.section
                        && !cache.materials.changed.contains(boxedGid.longValue())) continue;
                StandardGeometry.PassEntry[] entries = gc.entriesForLayer(layerIdx);
                if (prev != null) {
                    removeContrib(cache, boxedGid, prev);
                }
                if (entries.length == 0) {
                    cache.liveGroups.remove(boxedGid);
                    continue;
                }
                InstanceStyle gStyle = groupStyles.isEmpty() ? null : groupStyles.get(boxedGid);
                boolean groupHasStyle = gStyle != null && !gStyle.isDefault();
                GroupContrib next = buildGroupContrib(layouts, boxedGid, gc.section, entries, pass, defaultSky, groupHasStyle);
                addContrib(cache, boxedGid, next);
                cache.liveGroups.put(boxedGid, next);
            }
        } else {
            cache.clearGen = curClearGen;
            cache.changeSeq = eng.currentChangeLogSeq();
            // 1. Remove departed or modified groups.
            if (!cache.liveGroups.isEmpty()) {
                var it = cache.liveGroups.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    StandardGeometry.GroupBucketCache cur = groupMap.get(e.getKey());
                    GroupContrib prev = e.getValue();
                    if (cur == null || cur.section != prev.section || cache.materials.changed.contains(e.getKey().longValue())) {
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
                GroupContrib next = buildGroupContrib(layouts, boxedGid, gc.section, entries, pass, defaultSky, groupHasStyle);
                addContrib(cache, boxedGid, next);
                cache.liveGroups.put(boxedGid, next);
            }
        }

        // 3. Compact tombstoned buckets & refresh array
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

    private static GroupContrib buildGroupContrib(Int2ObjectOpenHashMap<GroupContrib> layouts,
                                                  Long boxedGid, RendererBackend.Section section,
                                                  StandardGeometry.PassEntry[] entries, Pass pass,
                                                  float defaultSky, boolean groupHasStyle) {
        Map<BucketKey, ArrayList<CompiledPart>> byBucketTmp = null;
        ArrayList<StandardGeometry.PassEntry> nonShared = null;
        int sharedCount = 0;
        BucketKey lastKey = null;
        ArrayList<CompiledPart> current = null;
        boolean isStaticWorld = section.revision().host() instanceof dev.hexie.renderer.StructureRevision.SurfaceHostId.World;
        boolean fixedWorldPose = section.revision().fixedWorldPose();
        boolean fixedBucket = fixedWorldPose || (isStaticWorld && isFixedWorldGroup(boxedGid.longValue()));
        var instances = section.sharedInstances();
        boolean reusable = !isStaticWorld && !fixedBucket && !groupHasStyle && !instances.isEmpty();
        // Never hash every pose and style for every pass. The size and first mesh
        // select a candidate only. Exact list equality also checks order and overrides.
        int key = reusable ? 31 * instances.size() + System.identityHashCode(instances.getFirst().mesh()) : 0;
        if (reusable) {
            var match = layouts.get(key);
            if (match != null && match.section.sharedInstances().equals(instances)) {
                var copies = new LinkedHashMap<BucketKey, CompiledGroup>(match.byBucket.size() * 2);
                for (var entry : match.byBucket.entrySet()) {
                    copies.put(entry.getKey(), new CompiledGroup(boxedGid, entry.getValue()));
                }
                return new GroupContrib(section, copies, null, match.totalEntries);
            }
        }
        for (int i = 0; i < entries.length; i++) {
            StandardGeometry.PassEntry pe = entries[i];
            if (pe.sharedCompiled() == null) {
                if (nonShared == null) nonShared = new ArrayList<>(4);
                nonShared.add(pe);
                continue;
            }
            StandardGeometry.SharedGpuMesh sm = StandardGeometry.getOrUploadSharedGpuMesh(pe.sharedCompiled(), pe.mesh(), defaultSky);
            if (sm.vboFirst < 0 || sm.lodCount <= 0) continue;
            Pose lp = pe.localPose();
            boolean localMirrored = lp != Pose.IDENTITY && lp.flipsWinding();
            InstanceStyle partStyle = pe.partStyle();
            boolean partStyled = groupHasStyle || !partStyle.isDefault();
            ResourceLocation texLoc = StandardGeometry.resolveTexture(pe.mesh().material(), pass);
            // A carriage wall typically uses the block atlas for hundreds of consecutive parts.
            if (lastKey == null || lastKey.texLoc != texLoc
                    || lastKey.mirrored != localMirrored || lastKey.styled != partStyled) {
                lastKey = new BucketKey(texLoc, localMirrored, partStyled, fixedBucket);
                if (byBucketTmp == null) byBucketTmp = new LinkedHashMap<>(4);
                current = byBucketTmp.get(lastKey);
                if (current == null) {
                    current = new ArrayList<>(Math.min(entries.length - i, 64));
                    byBucketTmp.put(lastKey, current);
                }
            }
            current.add(new CompiledPart(sm, lp, partStyle));
            sharedCount++;
        }
        Map<BucketKey, CompiledGroup> byBucket;
        if (byBucketTmp == null) {
            byBucket = new LinkedHashMap<>(0);
        } else {
            byBucket = new LinkedHashMap<>(byBucketTmp.size() * 2);
            for (var te : byBucketTmp.entrySet()) {
                byBucket.put(te.getKey(), new CompiledGroup(
                        boxedGid, isStaticWorld, fixedWorldPose, te.getValue().toArray(CompiledPart[]::new)));
            }
        }
        StandardGeometry.PassEntry[] nsArr = nonShared == null ? null : nonShared.toArray(StandardGeometry.PassEntry[]::new);
        var result = new GroupContrib(section, byBucket, nsArr, sharedCount);
        if (reusable && nsArr == null) layouts.put(key, result);
        return result;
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
                b = new TexBucket(bk);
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
     * Unified single-barrier frame compute preparation across SOLID, CUTOUT, and TRANSLUCENT layers.
     * Dispatches all active texture buckets back-to-back and emits ONE {@code glMemoryBarrier} per frame
     * instead of 3 separate pass barriers.
     */
    private static int winding(boolean normal, boolean flipped) {
        return (normal ? 1 : 0) | (flipped ? 2 : 0);
    }

    private static void prepareAllLayers(Object view, RendererBackend.Snapshot scene, Vec eye, float defaultSky,
                                         boolean hasFrustum, float[] frustumPlanes) {
        long curFrame = ClientRenderState.engine().route().frameId();
        if (preparedFrameId == curFrame && preparedScene == scene
                && (preparedView == view || java.util.Objects.equals(preparedView, view))) {
            return;
        }
        preparedFrameId = curFrame;
        preparedView = view;
        preparedScene = scene;

        var worldPoses = scene.world();
        var deformed = scene.deformed();
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();

        var texManager = Minecraft.getInstance().getTextureManager();
        final double eyeX = eye.x(), eyeY = eye.y(), eyeZ = eye.z();
        final float eyeCellX = (float) Math.floor(eyeX * INV_CELL_SIZE);
        final float eyeCellY = (float) Math.floor(eyeY * INV_CELL_SIZE);
        final float eyeCellZ = (float) Math.floor(eyeZ * INV_CELL_SIZE);
        final float eyeLocalX = (float) (eyeX - eyeCellX * CELL_SIZE);
        final float eyeLocalY = (float) (eyeY - eyeCellY * CELL_SIZE);
        final float eyeLocalZ = (float) (eyeZ - eyeCellZ * CELL_SIZE);
        final boolean hasDeformed = !deformed.isEmpty();
        final long clearGen = ClientRenderState.engine().clearGeneration();

        long viewRevision = CULL_VIEW.update(eye, hasFrustum, frustumPlanes);
        int boundCullProg = 0;
        for (CullProgram cull : CULL_PROGRAMS) cull.uniformsSet = false;
        boolean anyStyledDispatched = false;
        boolean anyActiveDispatched = false;

        for (int layerIdx = 0; layerIdx < ALL_PASSES.length; layerIdx++) {
            Pass pass = ALL_PASSES[layerIdx];
            LayerCache cache = LAYER_CACHES[layerIdx];
            PreparedLayerState state = PREPARED_LAYERS[layerIdx];
            state.reset();

            syncLayerCache(cache, pass, scene, defaultSky);
            final boolean isOpaquePass = pass != Pass.TRANSLUCENT;

            if (!cache.nonSharedMap.isEmpty()) {
                for (var e : cache.nonSharedMap.entrySet()) {
                    Long gid = e.getKey();
                    if (worldPoses.containsKey(gid)
                            && (!isOpaquePass || groupStyles.isEmpty() || !scene.groupStyle(gid).isTranslucentTint())) {
                        Collections.addAll(state.fallbackEntries, e.getValue());
                    }
                }
            }
            if (hasDeformed) {
                var groupMap = StandardGeometry.groupBucketsView(scene);
                for (Long gid : deformed.keySet()) {
                    if (cache.nonSharedMap.containsKey(gid)) continue;
                    if (!worldPoses.containsKey(gid)) continue;
                    if (isOpaquePass && !groupStyles.isEmpty() && scene.groupStyle(gid).isTranslucentTint()) continue;
                    StandardGeometry.GroupBucketCache gc = groupMap.get(gid);
                    if (gc != null) {
                        StandardGeometry.PassEntry[] arr = gc.entriesForLayer(layerIdx);
                        for (int i = 0; i < arr.length; i++) state.fallbackEntries.add(arr[i]);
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
                        for (int i = 0; i < solid.length; i++) state.fallbackEntries.add(solid[i]);
                        StandardGeometry.PassEntry[] cutout = gc.entriesForLayer(1);
                        for (int i = 0; i < cutout.length; i++) state.fallbackEntries.add(cutout[i]);
                    }
                }
            }

            TexBucket[] buckets = cache.renderBuckets(worldPoses);
            state.buckets = buckets;
            state.totalSharedEntries = cache.totalSharedEntries;
            if (buckets.length == 0) continue;

            state.ensureCapacity(buckets.length);

            for (int bi = 0; bi < buckets.length; bi++) {
                TexBucket b = buckets[bi];
                if (b.livePartCount <= 0) continue;
                b.syncGpu();
                if (b.uploadedPartCount <= 0 || b.totalCmdCount <= 0) continue;

                final boolean styled = b.styled;
                CullProgram cull = CULL_PROGRAMS[b.kind.ordinal()];
                if (!cull.ensure()) {
                    state.supported = false;
                    state.activeCount = 0;
                    state.totalMdiCmds = state.totalMdiDraws = 0;
                    break;
                }

                int gCount = b.groups.size();
                int groupPoseFloats = gCount * GROUP_POSE_FLOATS;
                int groupPoseBytes = gCount * GROUP_POSE_BYTES;
                int groupStyleFloats = styled ? gCount * STYLE_FLOATS : 0;
                int groupStyleBytes = styled ? gCount * STYLE_BYTES : 0;
                long cmdBytes = (long) b.totalCmdCount * CMD_BYTES;
                long outInstBytes = (long) b.totalInstSlots * INSTANCE_BYTES;
                long outStyleBytes = styled ? (long) b.totalInstSlots * STYLE_BYTES : 0L;

                final boolean fixedFast = b.syncedFixedEpoch == b.bucketPoseEpoch && b.syncedFixedClearGen == clearGen;
                final boolean allFixed = b.fixedBucket && b.fixedGroupCount == b.liveGroupCount && b.liveGroupCount > 0;
                final boolean reuseStaticGpuPoses = allFixed && !styled
                        && b.staticPoseSlot >= 0
                        && b.staticPoseClearGen == clearGen;

                CullResult previous = b.previous;
                int poseBufId;
                int slotA;
                boolean hasNormalGroup;
                boolean hasFlippedGroup;

                if (reuseStaticGpuPoses) {
                    if (hasFrustum && b.staticBounds.outside(frustumPlanes, eyeX, eyeY, eyeZ, false)) continue;
                    // ZERO CPU loop, ZERO float[] packing, ZERO glNamedBufferSubData upload even at 350 km/h!
                    hasNormalGroup = b.staticHasNormal;
                    hasFlippedGroup = b.staticHasFlipped;
                    if (!hasNormalGroup && !hasFlippedGroup) continue;
                    if (previous.matches(viewRevision, b.bucketPoseEpoch, clearGen, true,
                            winding(hasNormalGroup, hasFlippedGroup), null, 0, null, 0)) {
                        state.activate(bi, hasNormalGroup, texManager);
                        continue;
                    }
                    slotA = b.ensureRingSlot(0L, 0L, cmdBytes, outInstBytes, 0L);
                    poseBufId = b.groupPoseSsbo[b.staticPoseSlot];
                } else {
                    float[] arr = UPLOAD.poses(groupPoseFloats);
                    float[] styleArr = styled ? UPLOAD.styles(groupStyleFloats) : null;
                    int liveVisibleGroups = 0;
                    hasNormalGroup = false;
                    hasFlippedGroup = false;
                    int off = 0;
                    int styleOff = 0;
                    for (int g = 0; g < gCount; g++) {
                        CompiledGroup cg = b.groups.get(g);
                        if (cg == null) {
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        if (fixedFast && cg.fixedWorld && (!hasDeformed || cg.staticWorld)) {
                            InstanceStyle gs = (!groupStyles.isEmpty() && (isOpaquePass || styled))
                                    ? groupStyles.get(cg.boxedGroupId) : null;
                            if (!cg.cachedPresent || (isOpaquePass && gs != null && gs.isTranslucentTint())) {
                                arr[off + 15] = 0f;
                            } else {
                                liveVisibleGroups++;
                                if (cg.cachedFlipsWinding) hasFlippedGroup = true;
                                else hasNormalGroup = true;
                                arr[off]      = cg.r0; arr[off + 1] = cg.r1; arr[off + 2]  = cg.r2; arr[off + 3]  = cg.localTx;
                                arr[off + 4]  = cg.r3; arr[off + 5] = cg.r4; arr[off + 6]  = cg.r5; arr[off + 7]  = cg.localTy;
                                arr[off + 8]  = cg.r6; arr[off + 9] = cg.r7; arr[off + 10] = cg.r8; arr[off + 11] = cg.localTz;
                                arr[off + 12] = cg.cellX; arr[off + 13] = cg.cellY; arr[off + 14] = cg.cellZ; arr[off + 15] = 1f;
                                if (styled) {
                                    (gs != null ? gs : InstanceStyle.DEFAULT).writeFloats(styleArr, styleOff);
                                }
                            }
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        Pose gp = (hasDeformed && !cg.staticWorld && deformed.containsKey(cg.boxedGroupId))
                                ? null : worldPoses.get(cg.boxedGroupId);
                        if (gp == null) {
                            cg.cachedPresent = false;
                            arr[off + 15] = 0f;
                        } else {
                            cg.cachedPresent = true;
                            if (gp != cg.cachedPose) {
                                Vec t = gp.translation();
                                cg.px = t.x(); cg.py = t.y(); cg.pz = t.z();
                                cg.cellX = (float) Math.floor(cg.px * INV_CELL_SIZE);
                                cg.cellY = (float) Math.floor(cg.py * INV_CELL_SIZE);
                                cg.cellZ = (float) Math.floor(cg.pz * INV_CELL_SIZE);
                                cg.localTx = (float) (cg.px - cg.cellX * CELL_SIZE);
                                cg.localTy = (float) (cg.py - cg.cellY * CELL_SIZE);
                                cg.localTz = (float) (cg.pz - cg.cellZ * CELL_SIZE);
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
                                        cg.cachedMaxScale = 1.0f;
                                    } else {
                                        gp.writeLinear3x3(GROUP_ROT);
                                        cg.r0 = GROUP_ROT[0]; cg.r1 = GROUP_ROT[1]; cg.r2 = GROUP_ROT[2];
                                        cg.r3 = GROUP_ROT[3]; cg.r4 = GROUP_ROT[4]; cg.r5 = GROUP_ROT[5];
                                        cg.r6 = GROUP_ROT[6]; cg.r7 = GROUP_ROT[7]; cg.r8 = GROUP_ROT[8];
                                        cg.cachedFlipsWinding = gp.flipsWinding();
                                        cg.cachedMaxScale = (float) Math.max(1.0, gp.maxAbsScale());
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
                                arr[off + 15] = 0f;
                            } else {
                                // Level-1 Group Frustum Pre-Cull for dynamic groups (skips entire off-screen carriages on GPU!)
                                boolean groupVisible = true;
                                if (hasFrustum && !cg.fixedWorld && cg.boundRadius > 0f) {
                                    float wcx = (float) ((cg.r0 * cg.boundCx + cg.r3 * cg.boundCy + cg.r6 * cg.boundCz + cg.px) - eyeX);
                                    float wcy = (float) ((cg.r1 * cg.boundCx + cg.r4 * cg.boundCy + cg.r7 * cg.boundCz + cg.py) - eyeY);
                                    float wcz = (float) ((cg.r2 * cg.boundCx + cg.r5 * cg.boundCy + cg.r8 * cg.boundCz + cg.pz) - eyeZ);
                                    float cullR = cg.boundRadius * cg.cachedMaxScale + 3.0f;
                                    for (int pi = 0; pi < 24; pi += 4) {
                                        if (frustumPlanes[pi] * wcx + frustumPlanes[pi + 1] * wcy
                                                + frustumPlanes[pi + 2] * wcz + frustumPlanes[pi + 3] < -cullR) {
                                            groupVisible = false;
                                            break;
                                        }
                                    }
                                }
                                if (!groupVisible) {
                                    arr[off + 15] = 0f;
                                } else {
                                    liveVisibleGroups++;
                                    if (cg.cachedFlipsWinding) hasFlippedGroup = true;
                                    else hasNormalGroup = true;
                                    arr[off]      = cg.r0; arr[off + 1] = cg.r1; arr[off + 2]  = cg.r2; arr[off + 3]  = cg.localTx;
                                    arr[off + 4]  = cg.r3; arr[off + 5] = cg.r4; arr[off + 6]  = cg.r5; arr[off + 7]  = cg.localTy;
                                    arr[off + 8]  = cg.r6; arr[off + 9] = cg.r7; arr[off + 10] = cg.r8; arr[off + 11] = cg.localTz;
                                    arr[off + 12] = cg.cellX; arr[off + 13] = cg.cellY; arr[off + 14] = cg.cellZ; arr[off + 15] = 1f;
                                    if (styled) {
                                        (gs != null ? gs : InstanceStyle.DEFAULT).writeFloats(styleArr, styleOff);
                                    }
                                }
                            }
                        }
                        off += GROUP_POSE_FLOATS;
                        styleOff += STYLE_FLOATS;
                    }
                    if (!fixedFast) {
                        b.syncedFixedEpoch = b.bucketPoseEpoch;
                        b.syncedFixedClearGen = clearGen;
                    }
                    if (liveVisibleGroups == 0) continue;

                    if (previous.matches(viewRevision, b.bucketPoseEpoch, clearGen, false,
                            winding(hasNormalGroup, hasFlippedGroup), arr, groupPoseFloats, styleArr, groupStyleFloats)) {
                        state.activate(bi, hasNormalGroup, texManager);
                        continue;
                    }
                    slotA = b.ensureRingSlot(groupPoseBytes, groupStyleBytes, cmdBytes, outInstBytes, outStyleBytes);
                    ByteBuffer gpBuf = UPLOAD.pack(arr, groupPoseFloats);
                    glNamedBufferSubData(b.groupPoseSsbo[slotA], 0L, gpBuf);
                    poseBufId = b.groupPoseSsbo[slotA];

                    if (allFixed && !styled && liveVisibleGroups == b.liveGroupCount) {
                        b.staticPoseSlot = slotA;
                        b.staticPoseClearGen = clearGen;
                        b.staticHasNormal = hasNormalGroup;
                        b.staticHasFlipped = hasFlippedGroup;
                        b.staticBounds.reset();
                        for (var cg : b.groups) {
                            if (cg == null) continue;
                            float x = cg.boundCx, y = cg.boundCy, z = cg.boundCz;
                            b.staticBounds.include(
                                    cg.px + cg.r0 * x + cg.r3 * y + cg.r6 * z,
                                    cg.py + cg.r1 * x + cg.r4 * y + cg.r7 * z,
                                    cg.pz + cg.r2 * x + cg.r5 * y + cg.r8 * z,
                                    cg.boundRadius * cg.cachedMaxScale);
                        }
                    } else if (b.staticPoseSlot == slotA) {
                        b.staticPoseSlot = -1;
                    }

                    if (styled) {
                        ByteBuffer gsBuf = UPLOAD.pack(styleArr, groupStyleFloats);
                        glNamedBufferSubData(b.groupStyleSsbo[slotA], 0L, gsBuf);
                        anyStyledDispatched = true;
                    }
                }

                if (boundCullProg != cull.id) {
                    GlStateManager._glUseProgram(cull.id);
                    boundCullProg = cull.id;
                    if (!cull.uniformsSet) {
                        glUniform1i(cull.hasFrustum, hasFrustum ? 1 : 0);
                        if (hasFrustum) glUniform4fv(cull.planes, frustumPlanes);
                        glUniform3f(cull.eyeCell, eyeCellX, eyeCellY, eyeCellZ);
                        glUniform3f(cull.eyeLocal, eyeLocalX, eyeLocalY, eyeLocalZ);
                        cull.uniformsSet = true;
                    }
                }

                int locPartCount = cull.partCount;
                int locWinding = cull.windingSign;
                int workGroups = (b.uploadedPartCount + 63) / 64;
                boolean both = hasNormalGroup && hasFlippedGroup;
                glCopyNamedBufferSubData(b.cmdTemplateSsbo, b.cmdBuf[slotA], 0L, 0L, cmdBytes);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, b.partSsbo);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, poseBufId);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, b.cmdBuf[slotA]);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, b.outInstBuf[slotA]);
                if (styled) {
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, b.partStyleSsbo);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, b.groupStyleSsbo[slotA]);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, b.outStyleBuf[slotA]);
                }
                glUniform1ui(locPartCount, b.uploadedPartCount);
                if (locWinding >= 0) glUniform1i(locWinding, both ? 1 : 0);
                glDispatchCompute(workGroups, 1, 1);
                anyActiveDispatched = true;

                if (both) {
                    int slotB = b.ensureRingSlot(0L, 0L, cmdBytes, outInstBytes, outStyleBytes);
                    glCopyNamedBufferSubData(b.cmdTemplateSsbo, b.cmdBuf[slotB], 0L, 0L, cmdBytes);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, b.cmdBuf[slotB]);
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, b.outInstBuf[slotB]);
                    if (styled) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, b.outStyleBuf[slotB]);
                    if (locWinding >= 0) glUniform1i(locWinding, -1);
                    glDispatchCompute(workGroups, 1, 1);
                    previous.mirroredSlot = slotB;
                }
                previous.slot = slotA;
                state.activate(bi, hasNormalGroup, texManager);
            }
        }

        if (boundCullProg != 0) {
            unbindComputeSsbos(anyStyledDispatched);
            GlStateManager._glUseProgram(0);
        }
        if (anyActiveDispatched) {
            // ONE SINGLE barrier covers ALL compute dispatches across SOLID, CUTOUT, and TRANSLUCENT!
            glMemoryBarrier(GL_COMMAND_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
        }
    }

    /**
     * Renders ALL non-deformed shared parts for the given {@link Pass} using GL 4.5 Compute Culling + True Instanced MDI.
     * Collects any non-shared or currently deformed {@link StandardGeometry.PassEntry}s into {@code outFallback}
     * (typically 0-4 entries) so the caller can draw them through the legacy {@code StaticBatch} path.
     *
     * @return number of shared entries submitted to ownership accounting, or {@code -1} on fallback.
     */
    static int drawPass(Object view, Pass pass, RendererBackend.Snapshot scene, Vec eye, float defaultSky,
                        boolean hasFrustum, float[] frustumPlanes,
                        int volumeId, WorldLightVolume.Grid grid, Runnable enableLightmap,
                        float[] modelView, float[] projection,
                        float fogStart, float fogEnd, float[] fogColor,
                        List<StandardGeometry.PassEntry> outFallback) {
        if (!isSupported()) return -1;
        prepareAllLayers(view, scene, eye, defaultSky, hasFrustum, frustumPlanes);

        PreparedLayerState state = PREPARED_LAYERS[layerIndex(pass)];
        if (!state.supported) return -1;
        if (!state.fallbackEntries.isEmpty()) {
            outFallback.addAll(state.fallbackEntries);
        }
        if (state.activeCount == 0) {
            return state.totalSharedEntries;
        }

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

        return state.totalSharedEntries;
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
        for (CullProgram cull : CULL_PROGRAMS) {
            if (cull.id != 0) glDeleteProgram(cull.id);
            cull.id = 0;
            cull.failed = false;
        }
        UPLOAD.close();
    }
}
