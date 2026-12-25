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
import dev.hexie.renderer.iris.IrisInstancing;
import dev.hexie.renderer.iris.mixin.IrisLayerAccess;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RendererBackend;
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
import static dev.hexie.renderer.neoforge.InstanceVisibility.*;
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

    private static final CullProgram PLAIN_CULL = new CullProgram(GeometryProgram.Kind.PLAIN, true);
    private static final CullProgram STYLED_CULL = new CullProgram(GeometryProgram.Kind.STYLED, true);
    static final String CULL_COMPUTE_SHADER = PLAIN_CULL.source;
    static final String CULL_STYLED_COMPUTE_SHADER = STYLED_CULL.source;

    // The main translucent pass also draws tinted solid/cutout parts. Shadows already
    // drew those parts, so keep them separate from the group's actual glass.
    private record BucketKey(RenderType type, boolean mirrored, boolean styled, boolean fixedBucket,
                             boolean mainOnly, long stickerLayer) {}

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

    private record ResolvedPart(StandardGeometry.PassEntry entry, CompiledMesh mesh, InstanceStyle style) {}

    private static final class CompiledGroup extends Group {
        RenderTypeBucket bucket;
        long deformedInPass;
        final boolean fixedWorld;
        final CompiledMesh[] compiled;
        final RendererBackend.Submesh[] submeshes;
        final Pose[] localPoses;
        final InstanceStyle[] partStyles;
        final int count;

        IrisArena resolvedArena;
        SharedSlot[] slots;
        float groupCenterX, groupCenterY, groupCenterZ, groupRadius;
        boolean hasGroupBounds;

        CompiledGroup(StandardGeometry.GroupBucketCache source, boolean fixedWorld, List<ResolvedPart> items) {
            super(source.transform());
            this.fixedWorld = fixedWorld;
            int n = items.size();
            this.count = n;
            this.compiled = new CompiledMesh[n];
            this.submeshes = new RendererBackend.Submesh[n];
            this.localPoses = new Pose[n];
            this.partStyles = new InstanceStyle[n];
            for (int i = 0; i < n; i++) {
                var part = items.get(i);
                var pe = part.entry;
                this.compiled[i] = part.mesh;
                this.submeshes[i] = pe.mesh;
                this.localPoses[i] = pe.localPose;
                this.partStyles[i] = part.style;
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
                Pose lp = localPoses[i];
                if (lp == Pose.IDENTITY || lp.isLinearIdentity()) {
                    Vec t = lp.translation();
                    float tx = (float) t.x(), ty = (float) t.y(), tz = (float) t.z();
                    if (s.minX + tx < minX) minX = s.minX + tx;
                    if (s.minY + ty < minY) minY = s.minY + ty;
                    if (s.minZ + tz < minZ) minZ = s.minZ + tz;
                    if (s.maxX + tx > maxX) maxX = s.maxX + tx;
                    if (s.maxY + ty > maxY) maxY = s.maxY + ty;
                    if (s.maxZ + tz > maxZ) maxZ = s.maxZ + tz;
                } else {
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

        int nextRing() {
            int ring = gpu.ringCursor;
            gpu.ringCursor = (ring + 1) % RING_SLOTS;
            if (main.ring == ring || main.reverseRing == ring) main.ring = -1;
            if (shadow.ring == ring || shadow.reverseRing == ring) shadow.ring = -1;
            return ring;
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
            int baseInst = 0;
            for (int mi = 0; mi < mCount; mi++) {
                SharedSlot s = uniqueModels.get(mi);
                writeCommand(cmdBuf, s.lodIndexCount[0], 0, s.iboFirst + s.lodIndexOffset[0], s.vboFirst, baseInst);
                baseInst += modelCounts[mi];
            }
            this.totalInstSlots = baseInst;
            gpu.ensureStaticData(dsa, 1, cmdBuf.flip(), cmdBytes);
        }

        private void packGroupParts(CompiledGroup cg, int groupIndex, ByteBuffer out) {
            for (int i = 0; i < cg.count; i++) {
                SharedSlot slot = cg.slots[i];
                if (slot.vboFirst < 0 || slot.lodCount <= 0 || slot.lodIndexCount[0] <= 0) continue;
                writeTransform(out, cg.localPoses[i], Vec.ZERO, Vec.ZERO, PART_ROT);
                out.putFloat(slot.centerX).putFloat(slot.centerY).putFloat(slot.centerZ).putFloat(slot.radius);
                out.putInt(groupIndex).putInt(slotToModel.get(slot)).putInt(0).putInt(0);
            }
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
            for (int gi = 0; gi < gSize; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) packGroupParts(cg, gi, partBuf);
            }
            gpu.ensureStaticData(dsa, 0, partBuf.flip(), partBytes);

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
            for (int gi = startGi; gi < endGi; gi++) {
                CompiledGroup cg = groups.get(gi);
                if (cg != null) packGroupParts(cg, gi, addBuf);
            }
            gpu.appendPartData(dsa, (long) prevPartCount * PART_BYTES, addBuf.flip(), addBytes);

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
        final boolean mainOnly;
        final long stickerLayer;
        final ArrayList<CompiledGroup> groups = new ArrayList<>();
        final Map<IrisArena, ArenaUploadState> arenaStates = new IdentityHashMap<>(2);
        int liveGroupCount;
        int fixedGroupCount;
        int tombstoneCount;
        int livePartCount;
        long compactEpoch = 1L;
        long deformedInPass;
        final BucketPoses poses = new BucketPoses();
        VertexFormat passFormat;

        RenderTypeBucket(BucketKey key) {
            type = key.type();
            mirrored = key.mirrored();
            styled = key.styled();
            fixedBucket = key.fixedBucket();
            mainOnly = key.mainOnly();
            stickerLayer = key.stickerLayer();
        }

        void addGroup(CompiledGroup cg) {
            cg.bucket = this;
            poses.invalidate();
            cg.bucketSlot = groups.size();
            groups.add(cg);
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
            Group.compact(groups);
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

    private static final class GroupContribution extends InstanceLayer.Contribution {
        final CompiledGroup[] groups;
        final boolean hasEntityLight;
        final int mainOnlyEntries;

        GroupContribution(RendererBackend.Section section,
                          CompiledGroup[] groups,
                          int entryCount,
                          boolean hasEntityLight,
                          boolean hasDecal,
                          int mainOnlyEntries) {
            super(section, entryCount, hasDecal);
            this.groups = groups;
            this.hasEntityLight = hasEntityLight;
            this.mainOnlyEntries = mainOnlyEntries;
        }
    }

    private static final class CompiledPassCache extends InstanceLayer<GroupContribution> {
        final CullView mainView = new CullView();
        final CullView shadowView = new CullView();
        long passNumber;
        long dynamicTexRev = Long.MIN_VALUE;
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
        boolean samplesVolume;

        int shadowGlassSubmissions(RendererBackend.Snapshot scene, Set<Long> fallback) {
            int count = submissions(scene, false, fallback);
            for (Long id : materials.translucent) {
                var part = liveGroups.get(id);
                if (part != null && part.mainOnlyEntries > 0 && !fallback.contains(id) && scene.world().containsKey(id)) {
                    count -= part.mainOnlyEntries;
                }
            }
            return count;
        }
        final Map<BucketKey, RenderTypeBucket> bucketMap = new LinkedHashMap<>();
        RenderTypeBucket[] buckets = new RenderTypeBucket[0];
        RenderTypeBucket[] mainBuckets = buckets;
        boolean bucketsArrayDirty;

        @Override
        void detach(Long id, GroupContribution gc) {
            if (gc.hasEntityLight) entityLightGroupCount--;
            for (var group : gc.groups) group.bucket.removeGroup(group);
        }

        void disposeBuckets() {
            for (var b : bucketMap.values()) b.disposeGpu();
            bucketMap.clear();
            resetLayer();
            streamCandidates.clear();
            mainBuckets = buckets = new RenderTypeBucket[0];
            dynamicDecalMaterials = new String[0];
            entityLightGroupCount = 0;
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
    private static final float[] PART_ROT = new float[9];

    private IrisInstancedGeometry() {}

    /**
     * Startup shader-binary prewarm ONLY: compiles and caches compute program binaries via
     * {@link ShaderBinaryCache} without allocating any VAO, SSBO, or GPU mesh arena.
     */
    static void prewarm() {
        if (IrisInstancing.lightUnit() < 0) return;
        ShaderBinaryCache.prewarmCompute(PLAIN_CULL.name, PLAIN_CULL.source);
        ShaderBinaryCache.prewarmCompute(STYLED_CULL.name, STYLED_CULL.source);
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
        for (var cache : LAYER_CACHES) cache.disposeBuckets();
    }

    static void dispose() {
        clearScene();
        for (var a : ARENAS.values()) a.dispose();
        ARENAS.clear();
        RAW_SECTION_CACHE.clear();
        PROG_LOCS.clear();
        PLAIN_CULL.dispose();
        STYLED_CULL.dispose();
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
        if (pe.sharedCompiled != null && !pe.sharedCompiled.isEmpty()) return pe.sharedCompiled;
        var sec = pe.section;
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

    private static GroupContribution addContribution(CompiledPassCache cache, int layerIdx, Pass basePass,
                                                     StandardGeometry.GroupBucketCache gbc,
                                                     Map<Long, InstanceStyle> groupStyles) {
        InstanceStyle gStyle = groupStyles.isEmpty() ? null : groupStyles.get(gbc.boxedGroupId);
        boolean includeOpaque = layerIdx == 2 && gStyle != null && gStyle.isTranslucentTint()
                && (gbc.entriesForLayer(0).length > 0 || gbc.entriesForLayer(1).length > 0);
        int firstLayer = includeOpaque ? 0 : layerIdx;
        int lastLayer = includeOpaque ? 2 : layerIdx;
        if (!includeOpaque && gbc.entriesForLayer(layerIdx).length == 0) return null;

        boolean groupHasStyle = gStyle != null && !gStyle.isDefault();

        Map<BucketKey, List<ResolvedPart>> byBucket = new LinkedHashMap<>(4);
        boolean hasEntityLight = false;
        boolean hasDecal = false;
        int validEntries = 0, mainOnlyEntries = 0;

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
                String mat = pe.textureMaterial;
                if (mat.startsWith("decal:")) {
                    hasDecal = true;
                }
                ResourceLocation texLoc = StandardGeometry.resolveTexture(mat, basePass);
                boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
                if (!useBlockFormat && layerIdx != 2) hasEntityLight = true;
                RenderType rt = StandardGeometry.renderTypeFor(basePass, texLoc, useBlockFormat, mat);

                Pose lp = pe.localPose;
                boolean localMirrored = lp != Pose.IDENTITY && lp.flipsWinding();
                InstanceStyle partStyle = pe.mesh.style();
                boolean partStyled = groupHasStyle || !partStyle.isDefault();
                boolean mainOnly = includeOpaque && l != 2;
                if (mainOnly) mainOnlyEntries++;
                // Reusing the same image between other layers must not merge its draws.
                BucketKey bk = new BucketKey(rt, localMirrored, partStyled, fixedWorld, mainOnly, pe.stickerLayer);

                byBucket.computeIfAbsent(bk, k -> new ArrayList<>(4)).add(new ResolvedPart(pe, cm, partStyle));
            }
        }
        if (byBucket.isEmpty()) return null;

        var groups = new CompiledGroup[byBucket.size()];
        int index = 0;
        for (var te : byBucket.entrySet()) {
            BucketKey bk = te.getKey();
            var cg = new CompiledGroup(gbc, fixedWorld, te.getValue());
            if (validEntries == 1 && cache.streamCandidates.contains(gbc.boxedGroupId)) {
                cg.enableStream(gbc.section);
            }
            groups[index++] = cg;
            RenderTypeBucket bucket = cache.bucketMap.get(bk);
            if (bucket == null) {
                bucket = new RenderTypeBucket(bk);
                cache.bucketMap.put(bk, bucket);
                cache.bucketsArrayDirty = true;
            }
            bucket.addGroup(cg);
        }
        if (hasEntityLight) cache.entityLightGroupCount++;
        return new GroupContribution(gbc.section, groups, validEntries, hasEntityLight, hasDecal, mainOnlyEntries);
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
            cache.mainBuckets = cache == LAYER_CACHES[2] ? orderStickers(arr) : arr;
            cache.bucketsArrayDirty = false;
        }
    }

    // Keep the shadow order and GPU resources shared. The main view only reorders
    // the non-atlas prefix, leaving block glass and panel covers in their own passes.
    private static RenderTypeBucket[] orderStickers(RenderTypeBucket[] buckets) {
        int end = 0;
        boolean ordered = true;
        while (end < buckets.length && PanelGlassRenderType.translucentOrder(buckets[end].type) == 0) {
            if (end > 0 && buckets[end].stickerLayer < buckets[end - 1].stickerLayer) ordered = false;
            end++;
        }
        if (ordered) return buckets;
        var main = buckets.clone();
        Arrays.sort(main, 0, end, Comparator.comparingLong(b -> b.stickerLayer));
        return main;
    }

    private static void collectDecals(StandardGeometry.GroupBucketCache gbc, int layerIdx,
                                      boolean includeOpaque, Set<String> out) {
        int firstLayer = includeOpaque ? 0 : layerIdx;
        int lastLayer = includeOpaque ? 2 : layerIdx;
        for (int l = firstLayer; l <= lastLayer; l++) {
            var arr = gbc.entriesForLayer(l);
            for (int i = 0; i < arr.length; i++) {
                String m = arr[i].textureMaterial;
                if (m.startsWith("decal:")) out.add(m);
            }
        }
    }

    private static CompiledPassCache ensurePassCache(Pass pass,
                                                     Map<Long, StandardGeometry.GroupBucketCache> groupBuckets,
                                                     Map<Long, InstanceStyle> groupStyles, Set<Long> streamCandidates) {
        int layerIdx = layerIndex(pass);
        Pass basePass = basePassForLayer(layerIdx);
        CompiledPassCache cache = LAYER_CACHES[layerIdx];
        var eng = engine();
        cache.materials.update(groupStyles, layerIdx == 2);
        cache.updateStreams(streamCandidates);
        boolean decalRefreshed = cache.dynamicDecalMaterials.length > 0
                && (StandardGeometry.refreshDynamicDecals(cache.dynamicDecalMaterials, basePass)
                || cache.dynamicTexRev != StandardGeometry.dynamicTextureRevision());
        if (!decalRefreshed && cache.current(eng)) return cache;

        boolean decalsChanged = cache.sync(eng, groupBuckets, decalRefreshed,
                group -> addContribution(cache, layerIdx, basePass, group, groupStyles));
        pruneEmptyBucketsAndRefresh(cache);
        if (decalsChanged) {
            Set<String> allDecals = new LinkedHashSet<>();
            for (var e : cache.liveGroups.entrySet()) {
                if (!e.getValue().hasDecal) continue;
                var gbc = groupBuckets.get(e.getKey());
                if (gbc == null) continue;
                collectDecals(gbc, layerIdx, e.getValue().mainOnlyEntries > 0, allDecals);
            }
            cache.dynamicDecalMaterials = allDecals.isEmpty() ? new String[0] : allDecals.toArray(String[]::new);
        }
        cache.dynamicTexRev = StandardGeometry.dynamicTextureRevision();
        return cache;
    }

    /** Preflight all layers before committing the first instanced draw to Iris' framebuffer. */
    private static boolean resolveFormats(CompiledPassCache cache, boolean shadow) {
        RenderType checkedType = null;
        Object checkedShader = null;
        VertexFormat format = null;
        cache.samplesVolume = false;
        for (RenderTypeBucket bucket : cache.buckets) {
            if (bucket.livePartCount <= 0 || (shadow && bucket.mainOnly)) continue;
            if (bucket.styled && !STYLED_CULL.ensure()) return false;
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
                        if (shader == null) return false;
                        ProgLocs locs = getProgLocs(shader);
                        if (locs.locInstanced < 0) return false;
                        cache.samplesVolume |= locs.locLightVol >= 0;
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
        return true;
    }

    private static void updateLighting(long frame, RendererBackend.Snapshot scene, Vec eye, WorldLightVolume volume,
                                       boolean entityLight) {
        ClientLevel world = Minecraft.getInstance().level;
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

        if (entityLight && world != null) {
            if (world.effects().constantAmbientLight()) Lighting.setupNetherLevel();
            else Lighting.setupLevel();
        }
    }

    /** Deformed groups that need CPU processing are appended to the fallback set, in pass order. */
    static boolean draw(Pass pass, RendererBackend.Snapshot scene, Camera camera,
                        Matrix4f modelView, Matrix4f projection, WorldLightVolume volume,
                        Map<Long, StandardGeometry.GroupBucketCache> groupBuckets, float[] frustumPlanes,
                        boolean hasFrustum, Set<Long> outDeformedFallback) {
        int lightUnit = IrisInstancing.lightUnit();
        if (lightUnit < 0) return false;
        if (groupBuckets.isEmpty()) return true;
        if (engine().ownership().hasExternalAssignments()) return false;
        if (!PLAIN_CULL.ensure()) return false;

        boolean shadow = pass.name().startsWith("SHADOW_");
        Map<Long, InstanceStyle> groupStyles = scene.groupStyles();
        CompiledPassCache cache = ensurePassCache(pass, groupBuckets, groupStyles, scene.deformedNormals().keySet());
        if (cache.buckets.length == 0) return true;
        if (!resolveFormats(cache, shadow)) return false;
        if (!cache.samplesVolume) volume = null;

        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        long frame = engine().route().frameId();
        updateLighting(frame, scene, eye, volume, !shadow && cache.entityLightGroupCount > 0);
        var work = new IrisPass(scene, eye, hasFrustum ? frustumPlanes : null, cache, shadow, pass, outDeformedFallback);
        try {
            work.prepare(cache, frame);
            if (work.activeCount > 0 && !work.drawLayers(modelView, projection, volume, lightUnit)) return false;
            int submitted = pass == Pass.SHADOW_TRANSLUCENT
                    ? cache.shadowGlassSubmissions(scene, outDeformedFallback)
                    : cache.submissions(scene, work.opaque, outDeformedFallback);
            engine().ownership().recordFastHexieSubmitted(submitted);
            return true;
        } finally {
            work.finish();
        }
    }

    /** GPU culling and submission share this short-lived state, never the next camera's visibility. */
    private static final class IrisPass {
        private final RendererBackend.Snapshot scene;
        private final Vec eye;
        private final float[] planes;
        private final boolean shadow, opaque, translucent, forceNoCull;
        private final Set<Long> fallback;
        private boolean deferStickers;
        private final boolean dsa = GL.getCapabilities().OpenGL45;
        private final boolean current;
        private final long clearGen, poseVersion, viewRevision, passNumber;
        private final GroupInputs inputs = new GroupInputs();
        private int activeCount;
        private boolean hasStyles;
        private int query = -1;

        IrisPass(RendererBackend.Snapshot scene, Vec eye, float[] planes, CompiledPassCache cache,
                 boolean shadow, Pass pass, Set<Long> fallback) {
            this.scene = scene;
            this.eye = eye;
            this.planes = planes;
            this.shadow = shadow;
            translucent = layerIndex(pass) == 2;
            opaque = !shadow && !translucent;
            forceNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT;
            this.fallback = fallback;
            var renderer = engine();
            current = renderer.snapshot() == scene;
            clearGen = renderer.clearGeneration();
            poseVersion = renderer.poseVersion();
            viewRevision = current ? (shadow ? cache.shadowView : cache.mainView).update(eye, planes != null, planes) : -1;
            passNumber = ++cache.passNumber;
        }

        void prepare(CompiledPassCache cache, long frame) {
            for (Long id : scene.deformed().keySet()) {
                var contribution = cache.liveGroups.get(id);
                if (contribution == null) continue;
                for (var group : contribution.groups) {
                    group.deformedInPass = group.bucket.deformedInPass = passNumber;
                }
            }
            ensureActiveScratch(cache.buckets.length);
            try (var cull = new CullPass(eye, planes, shadow, dsa)) {
                for (RenderTypeBucket bucket : shadow ? cache.buckets : cache.mainBuckets) {
                    if (bucket.livePartCount <= 0 || (shadow && bucket.mainOnly)) continue;
                    if (bucket.shouldCompact()) bucket.compact();
                    if (bucket.groups.isEmpty()) continue;
                    IrisArena arena = ARENAS.computeIfAbsent(bucket.passFormat, f -> new IrisArena(f, dsa));
                    ArenaUploadState state = bucket.syncGpu(arena, dsa);
                    if (state.uploadedPartCount <= 0 || state.modelCount <= 0) continue;
                    if (query < 0) {
                        query = acquireGpuQuerySlot(frame);
                        if (query >= 0) glQueryCounter(gpuStartQ[query], GL_TIMESTAMP);
                    }
                    prepareBucket(bucket, arena, state, cull);
                }
            }
        }

        private void prepareBucket(RenderTypeBucket bucket, IrisArena arena, ArenaUploadState state, CullPass cull) {
            boolean deformed = bucket.deformedInPass == passNumber;
            boolean cacheable = current && !deformed;
            long revision = current ? bucket.poses.update(poseVersion, scene, bucket.groups) : -1;
            VisibleSlot visible = shadow ? state.shadow : state.main;
            if (cacheable && visible.matches(viewRevision, revision, clearGen)) {
                if (visible.ring != VisibleSlot.HIDDEN) {
                    activate(bucket, arena, state, visible.ring, visible.reverseRing, visible.mirrored);
                }
                return;
            }

            boolean fixed = !deformed && !bucket.styled && bucket.fixedBucket && bucket.liveGroupCount > 0
                    && bucket.fixedGroupCount == bucket.liveGroupCount;
            // Pose buffers contain no camera data. Visibility and output buffers remain view-specific.
            boolean reuse = cacheable && state.inputSlot >= 0 && state.inputClearGen == clearGen
                    && state.inputRevision == revision;
            boolean share = false;
            if (reuse) {
                if (fixed && planes != null && state.staticBounds.outside(planes, eye.x(), eye.y(), eye.z(), shadow)) {
                    visible.hidden(viewRevision, revision, clearGen);
                    return;
                }
                inputs.normal = state.inputHasNormal;
                inputs.flipped = state.inputHasFlipped;
            } else {
                share = packGroups(bucket, arena, fixed) && cacheable;
                if (inputs.active == 0) {
                    if (cacheable) visible.hidden(viewRevision, revision, clearGen);
                    return;
                }
            }
            if (bucket.styled) ensureSeqStyleIdxVbo(dsa, state.totalInstSlots);
            int ring = state.nextRing();
            int input = reuse ? state.inputSlot : ring;
            if (!reuse) upload(bucket, state, input, revision, share, fixed);

            BucketGpuState gpu = state.gpu;
            cull.inputs(bucket.styled ? STYLED_CULL : PLAIN_CULL, state.uploadedPartCount,
                    gpu.partSsbo, gpu.groupPoseSsbo[input], gpu.partStyleSsbo, gpu.groupStyleSsbo[input]);
            boolean mixed = inputs.normal && inputs.flipped;
            int reverse = mixed ? state.nextRing() : -1;
            dispatch(cull, state, ring, mixed ? 1 : 0);
            if (mixed) dispatch(cull, state, reverse, -1);
            boolean mirrored = inputs.normal ? bucket.mirrored : !bucket.mirrored;
            activate(bucket, arena, state, ring, reverse, mirrored);
            if (cacheable) {
                visible.set(viewRevision, revision, clearGen, ring, reverse, mirrored);
            }
        }

        /** Only complete uploads with no view-dependent tint decisions can be shared. */
        private boolean packGroups(RenderTypeBucket bucket, IrisArena arena, boolean fixed) {
            inputs.reset(UPLOAD, bucket.groups.size(), bucket.styled);
            boolean share = true;
            for (int i = 0; i < bucket.groups.size(); i++) {
                CompiledGroup group = bucket.groups.get(i);
                if (group == null || !resolveGeometry(group, arena)) {
                    inputs.hide(i);
                    continue;
                }
                GroupTransform source = group.source;
                Pose pose = current ? source.submittedPose : scene.world().get(group.boxedGroupId);
                if (pose == null) {
                    inputs.hide(i);
                    continue;
                }
                InstanceStyle style = current ? source.submittedStyle
                        : (opaque || bucket.styled) ? scene.groupStyles().get(group.boxedGroupId) : null;
                if (!translucent && style != null && style.isTranslucentTint()) {
                    share = false;
                    if (opaque) {
                        inputs.hide(i);
                        continue;
                    }
                }
                PackedPose transform = source.transform;
                transform.update(pose);
                if (!fixed && group.resolvedArena != null && planes != null && group.hasGroupBounds
                        && !transform.visible(eye, planes, group.groupCenterX, group.groupCenterY, group.groupCenterZ,
                        group.groupRadius, shadow ? 4.0f : 2.5f, shadow)) {
                    inputs.hide(i);
                    continue;
                }
                inputs.put(i, transform, style);
            }
            return share && inputs.active == bucket.liveGroupCount;
        }

        private boolean resolveGeometry(CompiledGroup group, IrisArena arena) {
            Long id = group.boxedGroupId;
            if (group.streams != null) {
                group.streams.get(arena).update(group, scene.deformed().get(id), scene.deformedNormals().get(id));
            } else if (group.deformedInPass == passNumber) {
                fallback.add(id);
                if (!shadow && group.bucket.stickerLayer != Long.MIN_VALUE) deferStickers = true;
                return false;
            }
            return true;
        }

        private void upload(RenderTypeBucket bucket, ArenaUploadState state, int slot, long revision,
                            boolean share, boolean fixed) {
            uploadSubData(dsa, state.gpu.groupPoseSsbo[slot], UPLOAD.pack(inputs.poses, inputs.poseFloats),
                    inputs.poseFloats * Float.BYTES);
            if (bucket.styled) {
                uploadSubData(dsa, state.gpu.groupStyleSsbo[slot], UPLOAD.pack(inputs.styles, inputs.styleFloats),
                        inputs.styleFloats * Float.BYTES);
            }
            if (!share) {
                if (state.inputSlot == slot) state.inputSlot = -1;
                return;
            }
            state.inputSlot = slot;
            state.inputClearGen = clearGen;
            state.inputRevision = revision;
            state.inputHasNormal = inputs.normal;
            state.inputHasFlipped = inputs.flipped;
            if (!fixed) return;
            state.staticBounds.reset();
            for (var group : bucket.groups) {
                if (group == null) continue;
                group.source.transform.include(state.staticBounds, group.groupCenterX, group.groupCenterY,
                        group.groupCenterZ, group.hasGroupBounds ? group.groupRadius : 0);
            }
        }

        private void dispatch(CullPass cull, ArenaUploadState state, int ring, int winding) {
            BucketGpuState gpu = state.gpu;
            cull.dispatch(gpu.templateCmdSsbo, (long) state.modelCount * CMD_BYTES, gpu.activeCmdSsbo[ring],
                    gpu.visibleInstVbo[ring], gpu.visibleStyleSsbo[ring], winding);
        }

        private void activate(RenderTypeBucket bucket, IrisArena arena, ArenaUploadState state,
                              int ring, int reverse, boolean mirrored) {
            hasStyles |= bucket.styled;
            ensureActiveScratch(activeCount + (reverse >= 0 ? 2 : 1));
            enqueue(bucket, arena, state, ring, mirrored);
            if (reverse >= 0) enqueue(bucket, arena, state, reverse, !mirrored);
        }

        private void enqueue(RenderTypeBucket bucket, IrisArena arena, ArenaUploadState state, int ring, boolean mirrored) {
            activeBucketsScratch[activeCount] = bucket;
            activeArenasScratch[activeCount] = arena;
            activeStatesScratch[activeCount] = state;
            activeRingScratch[activeCount] = ring;
            activeMirroredScratch[activeCount++] = mirrored;
        }

        void finish() {
            Arrays.fill(activeBucketsScratch, 0, activeCount, null);
            Arrays.fill(activeArenasScratch, 0, activeCount, null);
            Arrays.fill(activeStatesScratch, 0, activeCount, null);
            if (query >= 0) {
                glQueryCounter(gpuEndQ[query], GL_TIMESTAMP);
                gpuPending[query] = true;
            }
        }

        private ShaderInstance prepared;
        private int boundStyleBuffer;

        boolean drawLayers(Matrix4f modelView, Matrix4f projection, WorldLightVolume volume, int lightUnit) {
            Matrix4f activeProjection = projection != null ? projection : RenderSystem.getProjectionMatrix();
            var grid = volume != null && cachedVolTexId != 0 ? volume.grid() : null;
            try (var bindings = new DrawBindings(grid != null, hasStyles, lightUnit)) {
                for (int start = 0; start < activeCount;) {
                    RenderType raw = activeBucketsScratch[start].type;
                    RenderType layer = PanelGlassRenderType.forPass(raw, shadow);
                    boolean sticker = !shadow && activeBucketsScratch[start].stickerLayer != Long.MIN_VALUE;
                    int end = start + 1;
                    while (end < activeCount && activeBucketsScratch[end].type == raw
                            && (shadow || (activeBucketsScratch[end].stickerLayer != Long.MIN_VALUE) == sticker)) end++;
                    // Fallback draws run last. Never draw an upper sticker before a deferred lower one.
                    // CPU text draws must also precede their glass covers.
                    if ((sticker && deferStickers) || (layer == PanelGlassRenderType.COVER && !fallback.isEmpty())) {
                        defer(start, end);
                    } else if (!drawLayer(layer, start, end, modelView, activeProjection, grid)) {
                        if (start == 0) return false;
                        if (sticker) deferStickers = true;
                        defer(start, end);
                    }
                    start = end;
                }
            }
            return true;
        }

        private void defer(int start, int end) {
            for (int i = start; i < end; i++) {
                for (var group : activeBucketsScratch[i].groups) {
                    if (group != null) fallback.add(group.boxedGroupId);
                }
            }
        }

        private boolean drawLayer(RenderType layer, int start, int end, Matrix4f modelView,
                                  Matrix4f projection, WorldLightVolume.Grid grid) {
            layer.setupRenderState();
            try {
                if (forceNoCull) RenderSystem.disableCull();
                // Iris owns the framebuffer. Verify the shader chosen by this setup.
                ShaderInstance shader = RenderSystem.getShader();
                ProgLocs locs = shader == null ? null : getProgLocs(shader);
                if (locs == null || locs.locInstanced < 0 || shader.getVertexFormat() != activeArenasScratch[start].format) {
                    prepared = null;
                    return false;
                }
                applyShader(shader, modelView, projection);
                try {
                    setUniforms(locs, layer, grid);
                    drawBuckets(locs, start, end);
                } finally {
                    glUniform1i(locs.locInstanced, 0);
                    if (locs.locStyled >= 0) glUniform1i(locs.locStyled, 0);
                    if (locs.locBlockShade >= 0) glUniform1i(locs.locBlockShade, 0);
                    if (locs.locTint >= 0) glUniform4f(locs.locTint, 1f, 1f, 1f, 1f);
                    glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
                    VertexBuffer.unbind();
                    shader.clear();
                }
                return true;
            } finally {
                layer.clearRenderState();
                if (shadow) RenderSystem.disableCull();
                else if (forceNoCull) RenderSystem.enableCull();
            }
        }

        private void applyShader(ShaderInstance shader, Matrix4f modelView, Matrix4f projection) {
            if (shader == prepared) {
                updateMaterialUniforms(shader);
            } else {
                shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, projection, Minecraft.getInstance().getWindow());
                prepared = shader.getClass().getName().equals("net.irisshaders.iris.pipeline.programs.ExtendedShader")
                        ? shader : null;
            }
            Uniform offset = shader.CHUNK_OFFSET;
            if (offset != null && offset.getLocation() >= 0) offset.set(0f, 0f, 0f);
            shader.apply();
        }

        private void setUniforms(ProgLocs locs, RenderType layer, WorldLightVolume.Grid grid) {
            glUniform1i(locs.locInstanced, 1);
            if (locs.locBlockShade >= 0) {
                boolean block = layer == RenderType.solid() || layer == RenderType.cutoutMipped()
                        || layer == RenderType.cutout() || layer == RenderType.translucent()
                        || layer == PanelGlassRenderType.COVER;
                glUniform1i(locs.locBlockShade, block ? 1 : 0);
            }
            if (locs.locTint >= 0) glUniform4f(locs.locTint, 1f, 1f, 1f, 1f);
            if (locs.locLightVol >= 0 && grid != null) {
                if (locs.locVolOrigin >= 0) {
                    glUniform3f(locs.locVolOrigin, (float) (grid.x() - eye.x()),
                            (float) (grid.y() - eye.y()), (float) (grid.z() - eye.z()));
                }
                if (locs.locVolSize >= 0) glUniform3f(locs.locVolSize, grid.width(), grid.height(), grid.depth());
            } else if (locs.locVolSize >= 0) {
                glUniform3f(locs.locVolSize, 0f, 0f, 0f);
            }
        }

        private void drawBuckets(ProgLocs locs, int start, int end) {
            boolean mirrored = false;
            boolean biased = false;
            int lastStyle = -1;
            try {
                for (int i = start; i < end; i++) {
                    ArenaUploadState state = activeStatesScratch[i];
                    BucketGpuState gpu = state.gpu;
                    int ring = activeRingScratch[i];
                    RenderTypeBucket bucket = activeBucketsScratch[i];
                    boolean styled = bucket.styled && locs.locStyled >= 0;
                    if (locs.locStyled >= 0) {
                        int style = styled ? 1 : 0;
                        if (lastStyle != style) {
                            glUniform1i(locs.locStyled, style);
                            lastStyle = style;
                        }
                        if (hasStyles) bindStyle(styled ? gpu.visibleStyleSsbo[ring] : ensureDefaultStyleSsbo(dsa));
                    }
                    if (mirrored != activeMirroredScratch[i]) {
                        mirrored = activeMirroredScratch[i];
                        glFrontFace(mirrored ? GL_CW : GL_CCW);
                    }
                    activeArenasScratch[i].bindVao(gpu.visibleInstVbo[ring], 0, styled, seqStyleIdxVbo, seqStyleIdxGen);
                    glBindBuffer(GL_DRAW_INDIRECT_BUFFER, gpu.activeCmdSsbo[ring]);
                    boolean sticker = !shadow && bucket.stickerLayer != Long.MIN_VALUE;
                    if (sticker != biased) {
                        biased = DecalDepthBias.select(biased, sticker);
                        // Test against the host, but never hide the next sticker layer.
                        RenderSystem.depthMask(!sticker);
                    }
                    glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, state.modelCount, CMD_BYTES);
                    ClientRenderState.timings.mdiCommands += state.modelCount;
                    ClientRenderState.timings.mdiBuckets++;
                }
            } finally {
                if (biased) {
                    RenderSystem.depthMask(true);
                    DecalDepthBias.disable();
                }
                if (mirrored) glFrontFace(GL_CCW);
            }
        }

        private void bindStyle(int buffer) {
            if (buffer == boundStyleBuffer) return;
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, IrisInstancedPatcher.STYLE_SSBO_BINDING, buffer);
            boundStyleBuffer = buffer;
        }
    }

    /** Keep the light volume and style binding local to the instanced draws. */
    private static final class DrawBindings implements AutoCloseable {
        private static final int STYLE = IrisInstancedPatcher.STYLE_SSBO_BINDING;
        private final int lightUnit;
        private final boolean light, styles;
        private final int activeTexture, previousTexture, previousSampler, previousStyle;
        private final long start, size;

        DrawBindings(boolean light, boolean styles, int lightUnit) {
            this.lightUnit = lightUnit;
            this.light = light;
            this.styles = styles;
            previousStyle = styles ? glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING, STYLE) : 0;
            start = styles ? glGetInteger64i(GL_SHADER_STORAGE_BUFFER_START, STYLE) : 0;
            size = styles ? glGetInteger64i(GL_SHADER_STORAGE_BUFFER_SIZE, STYLE) : 0;
            activeTexture = GlStateManager._getActiveTexture();
            if (light) {
                glActiveTexture(GL_TEXTURE0 + lightUnit);
                previousTexture = glGetInteger(GL_TEXTURE_BINDING_3D);
                previousSampler = glGetInteger(GL_SAMPLER_BINDING);
                glBindTexture(GL_TEXTURE_3D, cachedVolTexId);
                glBindSampler(lightUnit, 0);
                glActiveTexture(activeTexture);
            } else {
                previousTexture = previousSampler = 0;
            }
        }

        @Override
        public void close() {
            if (styles) {
                if (previousStyle != 0 && size > 0L) {
                    glBindBufferRange(GL_SHADER_STORAGE_BUFFER, STYLE, previousStyle, start, size);
                } else {
                    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, STYLE, previousStyle);
                }
            }
            if (light) {
                glActiveTexture(GL_TEXTURE0 + lightUnit);
                glBindTexture(GL_TEXTURE_3D, previousTexture);
                glBindSampler(lightUnit, previousSampler);
                glActiveTexture(activeTexture);
            }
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
