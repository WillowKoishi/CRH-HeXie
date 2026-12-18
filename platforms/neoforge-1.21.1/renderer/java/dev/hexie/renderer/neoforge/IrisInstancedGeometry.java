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
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.iris.IrisInstancedPatcher;
import dev.hexie.renderer.iris.mixin.IrisLayerAccess;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.WorldPoseTable;
import dev.hexie.renderer.mc.ViewPassOwnership.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import java.nio.ByteBuffer;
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
import static dev.hexie.renderer.neoforge.InstanceCulling.*;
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
    private static final int RING_SLOTS = 8;                       // 8-deep ring: 4 full frames in flight even with Shadow + Main!
    private static final int GPU_QUERY_SLOTS = 32;

    static final String CULL_COMPUTE_SHADER = InstanceCulling.source(GeometryProgram.Kind.PLAIN, true);
    static final String CULL_STYLED_COMPUTE_SHADER = InstanceCulling.source(GeometryProgram.Kind.STYLED, true);

    private record BucketKey(RenderType type, boolean mirrored, boolean styled, boolean fixedBucket) {}

    private static final class SharedSlot {
        IndexedLodMesh.UploadKey temporaryKey;
        int references;
        final int vboFirst, vertexCount;
        final int iboFirst, indexCount;
        final int lodCount;
        final int[] lodIndexOffset;
        final int[] lodIndexCount;
        final float minX, minY, minZ, maxX, maxY, maxZ;
        final float centerX, centerY, centerZ, radius;

        SharedSlot(int vboFirst, int iboFirst, int vertexCount, int indexCount,
                   int lodCount, int[] lodIndexOffset, int[] lodIndexCount,
                   float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                   float centerX, float centerY, float centerZ, float radius) {
            this.vboFirst = vboFirst;
            this.iboFirst = iboFirst;
            this.vertexCount = vertexCount;
            this.indexCount = indexCount;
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
        final Map<IndexedLodMesh.UploadKey, SharedSlot> slotsByContent = new HashMap<>(1024);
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

            boolean remapWhiteUv = StandardGeometry.isParametricWindowMaterial(sub.material());
            float[] glassBounds = StandardGeometry.isParametricWindowGlass(sub.material())
                    ? StandardGeometry.windowGlassAlphaAtlasBounds() : null;
            int uvMode = remapWhiteUv ? (glassBounds != null ? 2 : 1) : 0;
            var residentKey = IndexedLodMesh.persistentUploadKey(compiled, sub.start(), sub.end(), uvMode);
            if (residentKey != null) {
                SharedSlot resident = slotsByContent.get(residentKey);
                if (resident != null) {
                    byStart.put(sub.start(), resident);
                    return resident;
                }
            }
            IndexedLodMesh lod = IndexedLodMesh.getOrBuild(compiled, sub.start(), sub.end());
            if (lod.vertexCount <= 0 || lod.indices.length == 0) {
                SharedSlot empty = new SharedSlot(-1, -1, 0, 0, 0, new int[0], new int[0],
                        0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
                byStart.put(sub.start(), empty);
                return empty;
            }

            var contentKey = residentKey != null ? residentKey : lod.uploadKey(false, uvMode);
            SharedSlot contentHit = residentKey == null ? slotsByContent.get(contentKey) : null;
            if (contentHit != null) {
                if (contentHit.temporaryKey != null) contentHit.references++;
                byStart.put(sub.start(), contentHit);
                return contentHit;
            }
            float whiteU = 0f, whiteV = 0f;
            if (remapWhiteUv && glassBounds == null) {
                float[] uv = StandardGeometry.whiteBlockSpriteUv();
                whiteU = uv[0];
                whiteV = uv[1];
            }

            int byteLen = lod.vertexCount * stride;
            ByteBuffer buf = UPLOAD.begin(byteLen);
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

                writeVertex(buf, base, px, py, pz, nx, ny, nz, u, vv, cr, cg, cb, ca);
            }

            int vboFirst = vboArena.allocate(lod.vertexCount);
            vboArena.uploadBytes(vboFirst, buf, byteLen);
            int iboFirst = iboArena.allocate(lod.indices.length);
            iboArena.uploadInts(iboFirst, lod.indices, lod.indices.length);

            SharedSlot slot = new SharedSlot(vboFirst, iboFirst, lod.vertexCount, lod.indices.length, lod.lodCount,
                    lod.lodIndexOffset, lod.lodIndexCount,
                    lod.minX, lod.minY, lod.minZ, lod.maxX, lod.maxY, lod.maxZ,
                    lod.centerX, lod.centerY, lod.centerZ, lod.radius);
            if (!compiled.diskCacheable()) {
                slot.temporaryKey = contentKey;
                slot.references = 1;
            }
            slotsByContent.put(contentKey, slot);
            byStart.put(sub.start(), slot);
            lod.uploaded(compiled, sub.start());
            return slot;
        }

        private void writeVertex(ByteBuffer buf, int base, float px, float py, float pz, float nx, float ny, float nz,
                                 float u, float vv, float cr, float cg, float cb, float ca) {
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


    // Texture changes in one Iris pass can select the same shader hundreds of times.
    // Never hold a program, matrix, texture ID or uniform between passes.
    private static final String[] SAMPLERS = {
            "Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5",
            "Sampler6", "Sampler7", "Sampler8", "Sampler9", "Sampler10", "Sampler11"
    };

    private static void updateMaterialUniforms(ShaderInstance shader) {
        for (int i = 0; i < SAMPLERS.length; i++) {
            shader.setSampler(SAMPLERS[i], RenderSystem.getShaderTexture(i));
        }
        if (shader.COLOR_MODULATOR != null) shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
        if (shader.TEXTURE_MATRIX != null) shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
        if (shader.GLINT_ALPHA != null) shader.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
        RenderSystem.setupShaderLights(shader);
    }

    /** The same group can contribute to many materials. Only the bounds depend on
     * that material. Resolve its pose, style and GPU matrix once for all of them. */
    static final class GroupTransform {
        final Long boxedGroupId;
        final float[] packed = new float[GROUP_POSE_FLOATS];
        private Pose packedPose;
        private boolean flipped;
        private float scale;

        GroupTransform(Long id) {
            this.boxedGroupId = id;
        }

        private long resolvedVersion = Long.MIN_VALUE;
        private int row = -1;
        private long localVersion;
        Pose submittedPose;
        InstanceStyle submittedStyle;

        long resolve(long version, Map<Long, Pose> poses, Map<Long, InstanceStyle> styles) {
            if (resolvedVersion != version) {
                Pose nextPose;
                InstanceStyle nextStyle;
                if (poses instanceof WorldPoseTable table) {
                    row = table.row(boxedGroupId, row);
                    nextPose = table.poseAt(row);
                    nextStyle = table.styleAt(row);
                } else {
                    nextPose = poses.get(boxedGroupId);
                    nextStyle = styles.isEmpty() ? null : styles.get(boxedGroupId);
                }
                if (submittedPose != nextPose || submittedStyle != nextStyle) {
                    submittedPose = nextPose;
                    submittedStyle = nextStyle;
                    localVersion++;
                }
                resolvedVersion = version;
            }
            return localVersion;
        }

        void update(Pose pose) {
            if (packedPose == pose) return;
            if (!pose.linearEquals(packedPose)) {
                pose.writeLinear3x3(GROUP_ROT);
                for (int i = 0; i < 3; i++) {
                    packed[i] = GROUP_ROT[i];
                    packed[i + 4] = GROUP_ROT[i + 3];
                    packed[i + 8] = GROUP_ROT[i + 6];
                }
                scale = (float) Math.max(1.0, pose.maxAbsScale());
                flipped = pose.flipsWinding();
            }
            Vec t = pose.translation();
            double cx = Math.floor(t.x() * INV_CELL_SIZE);
            double cy = Math.floor(t.y() * INV_CELL_SIZE);
            double cz = Math.floor(t.z() * INV_CELL_SIZE);
            packed[3] = (float) (t.x() - cx * CELL_SIZE);
            packed[7] = (float) (t.y() - cy * CELL_SIZE);
            packed[11] = (float) (t.z() - cz * CELL_SIZE);
            packed[12] = (float) cx;
            packed[13] = (float) cy;
            packed[14] = (float) cz;
            packed[15] = 1f;
            packedPose = pose;
        }
    }

    /** Pre-compiled static group (e.g. 1 carriage's rigid parts in a single RenderType/winding/style bucket). */
    // One live, unsplit triangle stream per mesh and vertex format. Static instances keep
    // their shared indexed model. A changing corner must never rewrite that shared data.
    private static final class StreamSlot {
        final IrisArena arena;
        final SharedSlot slot;
        List<Triangle> lastTriangles;
        List<Vec> lastNormals;

        StreamSlot(IrisArena arena, int triangles) {
            this.arena = arena;
            int vertices = Math.multiplyExact(3, triangles);
            int first = arena.vboArena.allocate(vertices);
            int index = arena.iboArena.allocate(vertices);
            int[] indices = new int[vertices];
            for (int i = 0; i < vertices; i++) indices[i] = i;
            arena.iboArena.uploadInts(index, indices, vertices);
            // A negative rest radius selects the CPU bounds of the current sample.
            slot = new SharedSlot(first, index, vertices, vertices, 1, new int[]{0}, new int[]{vertices},
                    0, 0, 0, 0, 0, 0, 0, 0, 0, -1);
        }

        void update(CompiledGroup group, List<Triangle> triangles, List<Vec> normals) {
            if (triangles == lastTriangles && normals == lastNormals) return;
            int size = Math.multiplyExact(slot.vertexCount, arena.stride);
            ByteBuffer dst = UPLOAD.begin(size);
            MemoryUtil.memSet(dst, 0);
            var source = group.compiled[0].triangles();
            float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
            float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
            for (int t = 0, vertex = 0; t < source.size(); t++) {
                var base = source.get(t);
                var points = triangles.get(t);
                int color = base.argb();
                for (int i = 0; i < 3; i++, vertex++) {
                    var uv = i == 0 ? base.a() : i == 1 ? base.b() : base.c();
                    Vec p = i == 0 ? points.a() : i == 1 ? points.b() : points.c();
                    Vec n = normals.get(vertex);
                    float x = (float) p.x(), y = (float) p.y(), z = (float) p.z();
                    minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
                    maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
                    arena.writeVertex(dst, vertex * arena.stride, x, y, z,
                            (float) n.x(), (float) n.y(), (float) n.z(), (float) uv.u(), (float) uv.v(),
                            ((color >>> 16) & 255) / 255f, ((color >>> 8) & 255) / 255f,
                            (color & 255) / 255f, (color >>> 24) / 255f);
                }
            }
            arena.vboArena.uploadBytes(slot.vboFirst, dst, size);
            group.groupCenterX = (minX + maxX) * .5f;
            group.groupCenterY = (minY + maxY) * .5f;
            group.groupCenterZ = (minZ + maxZ) * .5f;
            float dx = maxX - minX, dy = maxY - minY, dz = maxZ - minZ;
            group.groupRadius = .5f * (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            group.hasGroupBounds = true;
            lastTriangles = triangles;
            lastNormals = normals;
        }

        void release() {
            arena.vboArena.free(slot.vboFirst, slot.vertexCount);
            arena.iboArena.free(slot.iboFirst, slot.indexCount);
        }
    }

    private static final class CompiledGroup {
        final GroupTransform source;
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

        long submittedVersion = Long.MIN_VALUE;
        int bucketSlot = -1;

        CompiledGroup(StandardGeometry.GroupBucketCache source, boolean fixedWorld, List<StandardGeometry.PassEntry> items,
                      List<CompiledMesh> resolvedCompiled, List<InstanceStyle> resolvedStyles) {
            if (source.irisTransform == null) source.irisTransform = new GroupTransform(source.boxedGroupId);
            this.source = source.irisTransform;
            this.boxedGroupId = source.boxedGroupId;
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

        IdentityHashMap<IrisArena, StreamSlot> streams;

        void enableStream(RendererBackend.Section section) {
            // Only a single unremapped LOD0 range has the same corner order as a frame sample.
            // Other layouts keep the general deformation renderer.
            if (fixedWorld || count != 1 || section.sharedInstances().size() > 1
                    || !Pose.IDENTITY.equals(localPoses[0]) || submeshes[0].start() != 0
                    || submeshes[0].end() != compiled[0].triangles().size()
                    || compiled[0].submeshes().size() != 1
                    || StandardGeometry.isParametricWindowMaterial(submeshes[0].material())) return;
            streams = new IdentityHashMap<>(2);
        }

        void releaseStreams() {
            if (streams == null) return;
            for (StreamSlot stream : streams.values()) stream.release();
            streams.clear();
        }

        void ensureResolved(IrisArena arena) {
            if (resolvedArena == arena && slots != null) return;
            if (streams != null) {
                var live = streams.computeIfAbsent(arena, key -> new StreamSlot(key, compiled[0].triangles().size()));
                slots = new SharedSlot[]{live.slot};
                resolvedArena = arena;
                return;
            }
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
        int inputSlot = -1;
        long inputClearGen = Long.MIN_VALUE;
        long inputRevision;
        boolean inputHasNormal;
        boolean inputHasFlipped;
        final StaticBucketBounds staticBounds = new StaticBucketBounds();
        final VisibleSlot main = new VisibleSlot();
        final VisibleSlot shadow = new VisibleSlot();

        void writing(int ring) {
            if (main.ring == ring || main.reverseRing == ring) main.ring = -1;
            if (shadow.ring == ring || shadow.reverseRing == ring) shadow.ring = -1;
        }

        void invalidateInputs() {
            main.ring = shadow.ring = -1;
            inputSlot = -1;
            inputClearGen = Long.MIN_VALUE;
        }

        void sync(RenderTypeBucket bucket, IrisArena arena, boolean dsa) {
            if (bucket.shouldCompact()) {
                bucket.compact();
            }
            int curGroups = bucket.groups.size();
            if (syncedCompactEpoch == bucket.compactEpoch && syncedGroupCount == curGroups) {
                return;
            }
            invalidateInputs();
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
            ByteBuffer cmdBuf = UPLOAD.begin(cmdBytes);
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
            ByteBuffer partBuf = UPLOAD.begin(partBytes);
            long wp = MemoryUtil.memAddress(partBuf);
            for (int gi = 0; gi < gSize; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) wp = packGroupParts(cg, gi, wp);
            }
            gpu.ensureStaticData(dsa, 0, partBuf, partBytes);

            if (bucket.styled) {
                int partStyleBytes = valid * STYLE_BYTES;
                ByteBuffer styleBuf = UPLOAD.begin(partStyleBytes);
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
            ByteBuffer addBuf = UPLOAD.begin(addBytes);
            long wp = MemoryUtil.memAddress(addBuf);
            for (int gi = startGi; gi < endGi; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) wp = packGroupParts(cg, gi, wp);
            }
            gpu.appendPartData(dsa, (long) prevPartCount * PART_BYTES, addBuf, addBytes);

            if (bucket.styled) {
                int addStyleBytes = addedValid * STYLE_BYTES;
                ByteBuffer addStyleBuf = UPLOAD.begin(addStyleBytes);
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
            invalidateInputs();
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
        long deformedInPass;
        long checkedPoses = Long.MIN_VALUE;
        long localPoses;
        VertexFormat passFormat;

        // One moving consist must not invalidate unrelated trains in the same scene.
        // The immutable pose/style references are shared by the main and shadow passes.
        long poseRevision(long version, Map<Long, Pose> poses, Map<Long, InstanceStyle> styles) {
            if (checkedPoses == version) return localPoses;
            boolean changed = false;
            for (int i = 0; i < groups.size(); i++) {
                CompiledGroup group = groups.get(i);
                if (group == null) continue;
                long local = group.source.resolve(version, poses, styles);
                if (local != group.submittedVersion) {
                    group.submittedVersion = local;
                    changed = true;
                }
            }
            checkedPoses = version;
            if (changed) localPoses++;
            return localPoses;
        }

        RenderTypeBucket(RenderType type, boolean mirrored, boolean styled, boolean fixedBucket) {
            this.type = type;
            this.mirrored = mirrored;
            this.styled = styled;
            this.fixedBucket = fixedBucket;
        }

        void addGroup(CompiledGroup cg) {
            checkedPoses = Long.MIN_VALUE;
            cg.bucketSlot = groups.size();
            groups.add(cg);
            groupIds.add(cg.boxedGroupId);
            liveGroupCount++;
            if (cg.fixedWorld) fixedGroupCount++;
            livePartCount += cg.count;
            for (var s : arenaStates.values()) s.invalidateInputs();
        }

        void removeGroup(CompiledGroup cg) {
            int slot = cg.bucketSlot;
            if (slot >= 0 && slot < groups.size() && groups.get(slot) == cg) {
                groups.set(slot, null);
                cg.releaseStreams();
                cg.bucketSlot = -1;
                groupIds.remove(cg.boxedGroupId);
                liveGroupCount--;
                if (cg.fixedWorld) fixedGroupCount--;
                tombstoneCount++;
                livePartCount -= cg.count;
                for (var s : arenaStates.values()) s.invalidateInputs();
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
            for (var s : arenaStates.values()) s.invalidateInputs();
        }

        ArenaUploadState syncGpu(IrisArena arena, boolean dsa) {
            ArenaUploadState state = arenaStates.computeIfAbsent(arena, k -> new ArenaUploadState());
            state.sync(this, arena, dsa);
            return state;
        }

        void disposeGpu() {
            for (var s : arenaStates.values()) s.dispose();
            arenaStates.clear();
            for (CompiledGroup group : groups) if (group != null) group.releaseStreams();
            groups.clear();
            liveGroupCount = fixedGroupCount = tombstoneCount = livePartCount = 0;
            compactEpoch++;
            passFormat = null;
        }
    }

    private static final class GroupContribution {
        final RendererBackend.Section section;
        final Map<BucketKey, CompiledGroup> byBucket;
        final int entryCount;
        final boolean hasEntityLight;
        final boolean hasDecal;
        final boolean includesTranslucentTintOpaque;

        GroupContribution(RendererBackend.Section section,
                          Map<BucketKey, CompiledGroup> byBucket,
                          int entryCount,
                          boolean hasEntityLight,
                          boolean hasDecal,
                          boolean includesTranslucentTintOpaque) {
            this.section = section;
            this.byBucket = byBucket;
            this.entryCount = entryCount;
            this.hasEntityLight = hasEntityLight;
            this.hasDecal = hasDecal;
            this.includesTranslucentTintOpaque = includesTranslucentTintOpaque;
        }
    }

    // Transforms are relative to the eye. Both the exact view and the poses must match.
    private static final class VisibleSlot {
        static final int HIDDEN = -2;
        long revision;
        long poses;
        int ring = -1;
        int reverseRing = -1;
        boolean mirrored;

        void hidden(long viewRevision, long poseRevision) {
            revision = viewRevision;
            poses = poseRevision;
            ring = HIDDEN;
            reverseRing = -1;
        }
    }

    private static final class CompiledPassCache {
        final FullInstancedGeometry.CullView mainView = new FullInstancedGeometry.CullView();
        final FullInstancedGeometry.CullView shadowView = new FullInstancedGeometry.CullView();
        long passNumber;
        long sectionsVersion = Long.MIN_VALUE;
        long changeSeq = -1L;
        long clearGen = Long.MIN_VALUE;
        long dynamicTexRev = Long.MIN_VALUE;
        final MaterialChanges materials = new MaterialChanges();
        final Set<Long> streamCandidates = new HashSet<>();

        void updateStreams(Set<Long> candidates) {
            if (!streamCandidates.isEmpty()) {
                var it = streamCandidates.iterator();
                while (it.hasNext()) {
                    Long id = it.next();
                    if (candidates.contains(id)) continue;
                    materials.changed.add(id.longValue());
                    it.remove();
                }
            }
            for (Long id : candidates) if (streamCandidates.add(id)) materials.changed.add(id.longValue());
        }
        String[] dynamicDecalMaterials = new String[0];
        int entityLightGroupCount;
        int totalEntries;
        final Map<Long, GroupContribution> liveGroups = new HashMap<>();
        final Map<BucketKey, RenderTypeBucket> bucketMap = new LinkedHashMap<>();
        RenderTypeBucket[] buckets = new RenderTypeBucket[0];
        boolean bucketsArrayDirty;

        void disposeBuckets() {
            for (var b : bucketMap.values()) b.disposeGpu();
            bucketMap.clear();
            liveGroups.clear();
            materials.clear();
            streamCandidates.clear();
            buckets = new RenderTypeBucket[0];
            dynamicDecalMaterials = new String[0];
            entityLightGroupCount = 0;
            totalEntries = 0;
            bucketsArrayDirty = false;
        }
    }

    private record ProgLocs(int locInstanced, int locStyled, int locBlockShade, int locTint,
                            int locLightVol, int locVolOrigin, int locVolSize) {}

    private static final Map<VertexFormat, IrisArena> ARENAS = new IdentityHashMap<>();
    private static final Map<RendererBackend.Section, CompiledMesh> RAW_SECTION_CACHE = new WeakHashMap<>();
    // GL can reuse a numeric program ID after a pipeline is destroyed.
    private static final Map<ShaderInstance, ProgLocs> PROG_LOCS = new WeakHashMap<>();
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

    private static final InstanceUploadBuffer UPLOAD = new InstanceUploadBuffer();
    private static RenderTypeBucket[] activeBucketsScratch = new RenderTypeBucket[8];
    private static IrisArena[] activeArenasScratch = new IrisArena[8];
    private static ArenaUploadState[] activeStatesScratch = new ArenaUploadState[8];
    private static int[] activeRingScratch = new int[8];
    private static boolean[] activeMirroredScratch = new boolean[8];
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

    static void releaseRaw(RendererBackend.Section section) {
        if (RAW_SECTION_CACHE.isEmpty()) return;
        CompiledMesh raw = RAW_SECTION_CACHE.remove(section);
        if (raw != null && !raw.isEmpty()) releaseTemporary(raw);
    }

    static void releaseTemporary(CompiledMesh mesh) {
        if (ARENAS.isEmpty()) return;
        for (var arena : ARENAS.values()) {
            var slots = arena.slots.remove(mesh);
            if (slots == null) continue;
            for (var slot : slots.values()) {
                if (slot.vboFirst < 0 || slot.temporaryKey == null || --slot.references > 0) continue;
                arena.slotsByContent.remove(slot.temporaryKey, slot);
                arena.vboArena.free(slot.vboFirst, slot.vertexCount);
                arena.iboArena.free(slot.iboFirst, slot.indexCount);
            }
        }
    }

    static void clearScene() {
        for (var c : LAYER_CACHES) {
            c.sectionsVersion = Long.MIN_VALUE;
            c.changeSeq = -1L;
            c.clearGen = Long.MIN_VALUE;
            c.disposeBuckets();
        }
    }

    static void dispose() {
        clearScene();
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
        UPLOAD.close();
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
        ByteBuffer buf = UPLOAD.begin(bytes);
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
        ByteBuffer buf = UPLOAD.begin(STYLE_BYTES);
        InstanceStyle.DEFAULT.writeStd430(buf);
        buf.flip();
        defaultStyleSsbo = createStaticBuffer(dsa, buf, STYLE_BYTES);
        return defaultStyleSsbo;
    }

    private static void ensureActiveScratch(int needed) {
        if (activeBucketsScratch.length >= needed) return;
        int n = Math.max(needed, activeBucketsScratch.length * 2);
        activeBucketsScratch = Arrays.copyOf(activeBucketsScratch, n);
        activeArenasScratch = Arrays.copyOf(activeArenasScratch, n);
        activeStatesScratch = Arrays.copyOf(activeStatesScratch, n);
        activeRingScratch = Arrays.copyOf(activeRingScratch, n);
        activeMirroredScratch = Arrays.copyOf(activeMirroredScratch, n);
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
            return CompiledMesh.of(out).withoutDiskCache();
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
                                                     Map<Long, InstanceStyle> groupStyles) {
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
                }
                ResourceLocation texLoc = StandardGeometry.resolveTexture(mat, basePass);
                boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
                if (!useBlockFormat && layerIdx != 2) hasEntityLight = true;
                RenderType rt = StandardGeometry.renderTypeFor(basePass, texLoc, useBlockFormat, mat);

                Pose lp = pe.localPose();
                boolean localMirrored = lp != Pose.IDENTITY && lp.flipsWinding();
                InstanceStyle partStyle = pe.partStyle();
                boolean partStyled = groupHasStyle || !partStyle.isDefault();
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
                    gbc, fixedWorld, te.getValue(), compiledByBucket.get(bk), stylesByBucket.get(bk));
            if (validEntries == 1 && cache.streamCandidates.contains(gbc.boxedGroupId)) {
                cg.enableStream(gbc.section);
            }
            groupByBucket.put(bk, cg);
            RenderTypeBucket bucket = cache.bucketMap.get(bk);
            if (bucket == null) {
                bucket = new RenderTypeBucket(bk.type(), bk.mirrored(), bk.styled(), bk.fixedBucket());
                cache.bucketMap.put(bk, bucket);
                cache.bucketsArrayDirty = true;
            }
            bucket.addGroup(cg);
        }
        cache.totalEntries += validEntries;
        if (hasEntityLight) cache.entityLightGroupCount++;
        return new GroupContribution(gbc.section, groupByBucket, validEntries, hasEntityLight, hasDecal, includeOpaque);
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
                // across sub-buckets. Draw translucent text, then block glass, then display covers.
                final boolean transLayer = cache == LAYER_CACHES[2];
                Arrays.sort(arr, (a, b) -> {
                    if (transLayer) {
                        int ka = PanelGlassRenderType.translucentOrder(a.type);
                        int kb = PanelGlassRenderType.translucentOrder(b.type);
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

    private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet irisChangedScratch =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(64);

    /**
     * Shared & incremental per-layer cache (SOLID/CUTOUT/TRANSLUCENT shared by Main & Shadow!):
     * - Unchanged groups NEVER reconstruct CompiledGroup, NEVER re-resolve SharedSlots, NEVER re-upload partSsbo!
     * - O(delta) group updates via HexieRenderEngine's change log instead of rescanning all liveGroups!
     * - Removed groups are tombstoned in O(1) with 0 bytes uploaded until tombstone ratio > 33%.
     * - Added groups append ONLY their delta PartRecords to the tail of partSsbo!
     */
    private static CompiledPassCache ensurePassCache(Pass pass,
                                                     Map<Long, StandardGeometry.GroupBucketCache> groupBuckets,
                                                     Map<Long, InstanceStyle> groupStyles, Set<Long> streamCandidates) {
        int layerIdx = layerIndex(pass);
        Pass basePass = basePassForLayer(layerIdx);
        CompiledPassCache cache = LAYER_CACHES[layerIdx];
        var eng = engine();
        long ver = eng.sectionsVersion();
        cache.materials.update(groupStyles, layerIdx == 2);
        cache.updateStreams(streamCandidates);
        boolean decalRefreshed = cache.dynamicDecalMaterials.length > 0
                && (StandardGeometry.refreshDynamicDecals(cache.dynamicDecalMaterials, basePass)
                || cache.dynamicTexRev != StandardGeometry.dynamicTextureRevision());
        if (cache.sectionsVersion == ver && !decalRefreshed && cache.materials.changed.isEmpty()) {
            return cache;
        }
        cache.sectionsVersion = ver;

        if (groupBuckets.isEmpty()) {
            if (!cache.liveGroups.isEmpty() || !cache.bucketMap.isEmpty()) {
                cache.disposeBuckets();
            }
            cache.clearGen = eng.clearGeneration();
            cache.changeSeq = eng.currentChangeLogSeq();
            cache.dynamicTexRev = StandardGeometry.dynamicTextureRevision();
            return cache;
        }

        boolean decalsChanged = decalRefreshed;
        long curClearGen = eng.clearGeneration();
        irisChangedScratch.clear();
        long nextSeq = !decalRefreshed
                ? eng.copyChangedGroupsSince(cache.changeSeq, cache.clearGen, irisChangedScratch)
                : -1L;

        if (nextSeq >= 0L) {
            cache.changeSeq = nextSeq;
            irisChangedScratch.addAll(cache.materials.changed);
            var it = irisChangedScratch.iterator();
            while (it.hasNext()) {
                Long boxedId = Long.valueOf(it.nextLong());
                StandardGeometry.GroupBucketCache gbc = groupBuckets.get(boxedId);
                GroupContribution prev = cache.liveGroups.get(boxedId);
                InstanceStyle gStyle = (layerIdx == 2 && !groupStyles.isEmpty()) ? groupStyles.get(boxedId) : null;
                boolean wantTranslucentOpaque = gStyle != null && gStyle.isTranslucentTint()
                        && gbc != null && (gbc.entriesForLayer(0).length > 0 || gbc.entriesForLayer(1).length > 0);
                boolean hasLayerEntries = gbc != null && (gbc.entriesForLayer(layerIdx).length > 0 || wantTranslucentOpaque);

                if (prev != null) {
                    if (gbc != null && gbc.section == prev.section && hasLayerEntries
                            && !cache.materials.changed.contains(boxedId.longValue())
                            && prev.includesTranslucentTintOpaque == wantTranslucentOpaque) {
                        continue;
                    }
                    removeContribution(cache, prev);
                    decalsChanged |= prev.hasDecal;
                    cache.liveGroups.remove(boxedId);
                }
                if (!hasLayerEntries) continue;
                GroupContribution gc = addContribution(cache, layerIdx, basePass, gbc, groupStyles);
                if (gc != null) {
                    cache.liveGroups.put(boxedId, gc);
                    decalsChanged |= gc.hasDecal;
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
                            || cache.materials.changed.contains(e.getKey().longValue())) {
                        removeContribution(cache, gc);
                        decalsChanged |= gc.hasDecal;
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
                GroupContribution gc = addContribution(cache, layerIdx, basePass, gbc, groupStyles);
                if (gc != null) {
                    cache.liveGroups.put(boxedId, gc);
                    decalsChanged |= gc.hasDecal;
                }
            }
        }

        // 3. Prune completely empty buckets (rare, e.g. last decal unloaded)
        pruneEmptyBucketsAndRefresh(cache);

        // 4. Maintain dynamic decal material list only when decal groups changed
        if (decalsChanged) {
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

        boolean shadow = pass.name().startsWith("SHADOW_");
        boolean opaquePass = !shadow && layerIndex(pass) != 2;
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();
        CompiledPassCache cache = ensurePassCache(pass, groupBuckets, groupStyles, scene.deformedNormals().keySet());
        if (cache.buckets.length == 0) return true;

        var deformed = scene.deformed();
        boolean hasDeformed = !deformed.isEmpty();

        // The same shader pack can have multiple pipelines (and distinct shadow targets).
        // Check support before submitting any draws. Only the vertex layout is needed for upload.
        RenderType checkedType = null;
        Object checkedShader = null;
        VertexFormat format = null;
        for (RenderTypeBucket bucket : cache.buckets) {
            if (bucket.livePartCount <= 0) continue;
            RenderType type = PanelGlassRenderType.forPass(bucket.type, shadow);
            if (type != checkedType) {
                // Texture changes do not change the shader supplier. This check lasts
                // only for this pass. Each real draw still binds and verifies its layer.
                Object shaderState = type instanceof IrisLayerAccess layer
                        && (Object) layer.hexie$irisState() instanceof IrisLayerAccess.State state
                        ? state.hexie$irisShader() : null;
                if (shaderState == null || checkedShader != shaderState || checkedType == null
                        || checkedType.format() != type.format() || checkedType.mode() != type.mode()) {
                    type.setupRenderState();
                    try {
                        ShaderInstance shader = RenderSystem.getShader();
                        if (shader == null || getProgLocs(shader).locInstanced < 0) return false;
                        format = shader.getVertexFormat();
                    } finally {
                        type.clearRenderState();
                    }
                }
                checkedType = type;
                checkedShader = shaderState;
            }
            bucket.passFormat = format;
        }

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
        final var renderEngine = engine();
        final boolean current = renderEngine.snapshot() == scene;
        final long viewRevision = current ? (shadow ? cache.shadowView : cache.mainView)
                .update(eye, hasFrustum, frustumPlanes) : -1;
        final long passNumber = ++cache.passNumber;
        if (hasDeformed) {
            for (Long id : deformed.keySet()) {
                var contribution = cache.liveGroups.get(id);
                if (contribution == null) continue;
                for (var key : contribution.byBucket.keySet()) {
                    var target = cache.bucketMap.get(key);
                    if (target != null) target.deformedInPass = passNumber;
                }
            }
        }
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

                IrisArena arena = ARENAS.computeIfAbsent(bucket.passFormat, f -> new IrisArena(f, dsa));

                ArenaUploadState state = bucket.syncGpu(arena, dsa);
                if (state.uploadedPartCount <= 0 || state.modelCount <= 0) continue;

                if (!qStarted) {
                    qSlot = acquireGpuQuerySlot(frame);
                    if (qSlot >= 0) {
                        glQueryCounter(gpuStartQ[qSlot], GL_TIMESTAMP);
                        qStarted = true;
                    }
                }
                VisibleSlot visible = shadow ? state.shadow : state.main;
                boolean bucketHasDeformed = bucket.deformedInPass == passNumber;
                boolean cacheVisibility = current && !bucketHasDeformed;
                // Deformed groups still share the lookups, never the visibility result.
                long poseRevision = current
                        ? bucket.poseRevision(renderEngine.poseVersion(), worldPoses, groupStyles) : -1;
                if (cacheVisibility && visible.ring != -1 && visible.revision == viewRevision
                        && visible.poses == poseRevision) {
                    if (visible.ring == VisibleSlot.HIDDEN) continue;
                    anyStyledDispatched |= styled;
                    ensureActiveScratch(activeCount + 2);
                    activeBucketsScratch[activeCount] = bucket;
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = visible.ring;
                    activeMirroredScratch[activeCount++] = visible.mirrored;
                    if (visible.reverseRing >= 0) {
                        activeBucketsScratch[activeCount] = bucket;
                        activeArenasScratch[activeCount] = arena;
                        activeStatesScratch[activeCount] = state;
                        activeRingScratch[activeCount] = visible.reverseRing;
                        activeMirroredScratch[activeCount++] = !visible.mirrored;
                    }
                    continue;
                }

                boolean allFixed = bucket.fixedBucket && bucket.fixedGroupCount == bucket.liveGroupCount && bucket.liveGroupCount > 0;
                boolean canUseStaticPose = allFixed && !styled && !bucketHasDeformed;
                // The camera never enters the input SSBO. A complete pose/style upload
                // may feed another pass, but the compute shader still culls for that view.
                long clearGen = renderEngine.clearGeneration();
                boolean shareInputs = cacheVisibility;
                boolean reuseInputs = shareInputs && state.inputSlot >= 0
                        && state.inputClearGen == clearGen && state.inputRevision == poseRevision;

                int groupFloats = gCount * GROUP_POSE_FLOATS;
                int groupBytes = gCount * GROUP_POSE_BYTES;
                int groupStyleFloats = styled ? gCount * STYLE_FLOATS : 0;
                int groupStyleBytes = styled ? gCount * STYLE_BYTES : 0;
                float[] arr = null;
                float[] styleArr = null;
                int activeGroups;
                boolean hasNormalGroup;
                boolean hasFlippedGroup;
                if (reuseInputs) {
                    if (canUseStaticPose && hasFrustum
                            && state.staticBounds.outside(frustumPlanes, eyeX, eyeY, eyeZ, shadow)) {
                        visible.hidden(viewRevision, poseRevision);
                        continue;
                    }
                    activeGroups = bucket.liveGroupCount;
                    hasNormalGroup = state.inputHasNormal;
                    hasFlippedGroup = state.inputHasFlipped;
                } else {
                    arr = UPLOAD.poses(groupFloats);
                    styleArr = styled ? UPLOAD.styles(groupStyleFloats) : null;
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
                        if (cg.streams != null) {
                            cg.streams.get(arena).update(cg, deformed.get(cg.boxedGroupId),
                                    scene.deformedNormals().get(cg.boxedGroupId));
                        } else if (bucketHasDeformed && deformed.containsKey(cg.boxedGroupId)) {
                            outDeformedFallback.add(cg.boxedGroupId);
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        Pose groupPose = current ? cg.source.submittedPose : worldPoses.get(cg.boxedGroupId);
                        if (groupPose == null) {
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        InstanceStyle gs = current ? cg.source.submittedStyle
                                : (!groupStyles.isEmpty() && (opaquePass || styled)) ? groupStyles.get(cg.boxedGroupId) : null;
                        boolean tinted = gs != null && gs.isTranslucentTint();
                        if (tinted) shareInputs = false; // opaque and shadow passes can disagree
                        if (opaquePass && tinted) {
                            arr[off + 15] = 0f;
                            off += GROUP_POSE_FLOATS;
                            styleOff += STYLE_FLOATS;
                            continue;
                        }
                        GroupTransform transform = cg.source;
                        transform.update(groupPose);
                        float[] m = transform.packed;
                        if (!canUseStaticPose && cg.resolvedArena != null && hasFrustum && cg.hasGroupBounds) {
                            Vec origin = groupPose.translation();
                            float lx = cg.groupCenterX, ly = cg.groupCenterY, lz = cg.groupCenterZ;
                            float rcx = m[0] * lx + m[4] * ly + m[8] * lz + (float) (origin.x() - eyeX);
                            float rcy = m[1] * lx + m[5] * ly + m[9] * lz + (float) (origin.y() - eyeY);
                            float rcz = m[2] * lx + m[6] * ly + m[10] * lz + (float) (origin.z() - eyeZ);
                            float groupR = cg.groupRadius * transform.scale + cullPad;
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
                        if (transform.flipped) hasFlippedGroup = true;
                        else hasNormalGroup = true;
                        System.arraycopy(m, 0, arr, off, GROUP_POSE_FLOATS);
                        if (styled) {
                            (gs != null ? gs : InstanceStyle.DEFAULT).writeFloats(styleArr, styleOff);
                        }
                        off += GROUP_POSE_FLOATS;
                        styleOff += STYLE_FLOATS;
                    }
                    if (activeGroups == 0) {
                        if (cacheVisibility) visible.hidden(viewRevision, poseRevision);
                        continue;
                    }
                }

                if (styled) {
                    ensureSeqStyleIdxVbo(dsa, state.totalInstSlots);
                }

                BucketGpuState gpu = state.gpu;
                int ringA = gpu.ringCursor;
                state.writing(ringA);
                gpu.ringCursor = (ringA + 1) % RING_SLOTS;
                int cmdBufId = gpu.activeCmdSsbo[ringA];
                int outInstBufId = gpu.visibleInstVbo[ringA];
                int cmdBytes = state.modelCount * CMD_BYTES;

                int input = reuseInputs ? state.inputSlot : ringA;
                int gPoseBufId = gpu.groupPoseSsbo[input];
                if (!reuseInputs) {
                    uploadSubData(dsa, gPoseBufId, UPLOAD.pack(arr, groupFloats), groupBytes);
                    if (styled) {
                        uploadSubData(dsa, gpu.groupStyleSsbo[input], UPLOAD.pack(styleArr, groupStyleFloats), groupStyleBytes);
                    }
                    // Culled, missing, or CPU-deformed groups must be reconsidered by the next view.
                    if (shareInputs && activeGroups == bucket.liveGroupCount) {
                        state.inputSlot = input;
                        state.inputClearGen = clearGen;
                        state.inputRevision = poseRevision;
                        state.inputHasNormal = hasNormalGroup;
                        state.inputHasFlipped = hasFlippedGroup;
                        if (canUseStaticPose) {
                            state.staticBounds.reset();
                            for (var cg : groups) {
                                if (cg == null) continue;
                                float x = cg.groupCenterX, y = cg.groupCenterY, z = cg.groupCenterZ;
                                Vec t = cg.source.packedPose.translation();
                                float[] m = cg.source.packed;
                                state.staticBounds.include(
                                        t.x() + m[0] * x + m[4] * y + m[8] * z,
                                        t.y() + m[1] * x + m[5] * y + m[9] * z,
                                        t.z() + m[2] * x + m[6] * y + m[10] * z,
                                        cg.hasGroupBounds ? cg.groupRadius * cg.source.scale : 0);
                            }
                        }
                    } else if (state.inputSlot == input) {
                        state.inputSlot = -1;
                    }
                }
                anyStyledDispatched |= styled;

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
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, gpu.groupStyleSsbo[input]);
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, gpu.visibleStyleSsbo[ringA]);
                    }
                    glDispatchCompute(workGroups, 1, 1);

                    ensureActiveScratch(activeCount + 2);
                    activeBucketsScratch[activeCount] = bucket;
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = ringA;
                    activeMirroredScratch[activeCount] = bucket.mirrored;
                    activeCount++;

                    int ringB = gpu.ringCursor;
                    state.writing(ringB);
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
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = ringB;
                    activeMirroredScratch[activeCount] = !bucket.mirrored;
                    if (cacheVisibility) {
                        visible.revision = viewRevision;
                        visible.poses = poseRevision;
                        visible.ring = ringA;
                        visible.reverseRing = ringB;
                        visible.mirrored = bucket.mirrored;
                    }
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
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, gpu.groupStyleSsbo[input]);
                        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, gpu.visibleStyleSsbo[ringA]);
                    }
                    glDispatchCompute(workGroups, 1, 1);

                    ensureActiveScratch(activeCount + 1);
                    activeBucketsScratch[activeCount] = bucket;
                    activeArenasScratch[activeCount] = arena;
                    activeStatesScratch[activeCount] = state;
                    activeRingScratch[activeCount] = ringA;
                    activeMirroredScratch[activeCount] = hasFlippedGroup ? !bucket.mirrored : bucket.mirrored;
                    if (cacheVisibility) {
                        visible.revision = viewRevision;
                        visible.poses = poseRevision;
                        visible.ring = ringA;
                        visible.reverseRing = -1;
                        visible.mirrored = activeMirroredScratch[activeCount];
                    }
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
                    prevStyleSsbo = glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING, IrisInstancedPatcher.STYLE_SSBO_BINDING);
                    prevStyleStart = glGetInteger64i(GL_SHADER_STORAGE_BUFFER_START, IrisInstancedPatcher.STYLE_SSBO_BINDING);
                    prevStyleSize = glGetInteger64i(GL_SHADER_STORAGE_BUFFER_SIZE, IrisInstancedPatcher.STYLE_SSBO_BINDING);
                    savedStyleSsbo = true;
                }
                float volOrigX = boundVol ? (float) (grid.x() - eyeX) : 0f;
                float volOrigY = boundVol ? (float) (grid.y() - eyeY) : 0f;
                float volOrigZ = boundVol ? (float) (grid.z() - eyeZ) : 0f;
                float volW = boundVol ? grid.width() : 0f;
                float volH = boundVol ? grid.height() : 0f;
                float volD = boundVol ? grid.depth() : 0f;

                int boundStyleSsboId = 0;
                ShaderInstance prepared = null;
                int ai = 0;
                while (ai < activeCount) {
                    RenderTypeBucket firstBucket = activeBucketsScratch[ai];
                    RenderType groupType = PanelGlassRenderType.forPass(firstBucket.type, shadow);

                    int groupEnd = ai + 1;
                    while (groupEnd < activeCount && activeBucketsScratch[groupEnd].type == firstBucket.type) {
                        groupEnd++;
                    }

                    // The CPU fallback runs after MDI. Defer covers with any pending text draws.
                    if (groupType == PanelGlassRenderType.COVER && !outDeformedFallback.isEmpty()) {
                        for (int i = ai; i < groupEnd; i++) outDeformedFallback.addAll(activeBucketsScratch[i].groupIds);
                        ai = groupEnd;
                        continue;
                    }

                    groupType.setupRenderState();
                    if (forceNoCull) RenderSystem.disableCull();
                    try {
                        // Iris owns the framebuffer. Only apply the shader selected by THIS setup.
                        ShaderInstance shader = RenderSystem.getShader();
                        ProgLocs locs = shader == null ? null : getProgLocs(shader);
                        if (locs == null || locs.locInstanced < 0 || shader.getVertexFormat() != activeArenasScratch[ai].format) {
                            prepared = null;
                            if (ai == 0) return false;
                            for (int i = ai; i < groupEnd; i++) outDeformedFallback.addAll(activeBucketsScratch[i].groupIds);
                            ai = groupEnd;
                            continue;
                        }
                        if (shader == prepared) {
                            // Same view, projection, frame time, fog and viewport. Refresh all
                            // texture slots and material state before Iris applies this paint.
                            updateMaterialUniforms(shader);
                        } else {
                            shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, activeProj, window);
                            prepared = shader.getClass().getName().equals("net.irisshaders.iris.pipeline.programs.ExtendedShader")
                                    ? shader : null;
                        }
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
                                        || groupType == RenderType.translucent()
                                        || groupType == PanelGlassRenderType.COVER;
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

    private static ProgLocs getProgLocs(ShaderInstance shader) {
        ProgLocs locs = PROG_LOCS.get(shader);
        if (locs == null) {
            int prog = shader.getId();
            int locInst = glGetUniformLocation(prog, "hexie_Instanced");
            int locStyled = locInst >= 0 ? glGetUniformLocation(prog, "hexie_Styled") : -1;
            int locBlockShade = locInst >= 0 ? glGetUniformLocation(prog, "hexie_BlockShade") : -1;
            int locTint = locInst >= 0 ? glGetUniformLocation(prog, "hexie_Tint") : -1;
            int locVol = locInst >= 0 ? glGetUniformLocation(prog, "hexie_LightVol") : -1;
            int locOrg = locInst >= 0 ? glGetUniformLocation(prog, "hexie_VolOrigin") : -1;
            int locSz = locInst >= 0 ? glGetUniformLocation(prog, "hexie_VolSize") : -1;
            locs = new ProgLocs(locInst, locStyled, locBlockShade, locTint, locVol, locOrg, locSz);
            PROG_LOCS.put(shader, locs);
        }
        return locs;
    }

    private static byte packSignedByte(float v) {
        int i = Math.round(Math.clamp(v, -1f, 1f) * 127f);
        return (byte) i;
    }

}
