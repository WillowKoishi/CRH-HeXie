package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.hexie.renderer.*;
import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.mc.ViewPassOwnership.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import dev.hexie.renderer.parse.MeshDiskCache;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

import static dev.hexie.renderer.mc.ClientRenderState.engine;
import static dev.hexie.renderer.neoforge.InstanceCulling.CMD_BYTES;
import static dev.hexie.renderer.neoforge.InstanceCulling.INSTANCE_BYTES;
import static dev.hexie.renderer.neoforge.InstanceCulling.STYLE_BYTES;
import static org.lwjgl.opengl.GL45C.*;

final class StandardGeometry {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final ResourceLocation WHITE_BLOCK_SPRITE = ResourceLocation.fromNamespaceAndPath("hexie", "block/white_pixel");
    private static final ResourceLocation WINDOW_GLASS_ALPHA_SPRITE = ResourceLocation.fromNamespaceAndPath("hexie", "block/window_glass_alpha");
    private static final ResourceLocation GRATE = ResourceLocation.withDefaultNamespace("textures/block/iron_bars.png");
    private static float[] cachedWhiteBlockUv;
    private static float[] cachedWindowGlassAtlasBounds;
    static final int FLOATS_PER_VERTEX = 14;
    private static final int STATIC_REGION_SIZE = 128;
    private static int vao;
    private static boolean styleBindingEnabled;
    private static final float[] MAT_MV = new float[16];
    private static final float[] MAT_PROJ = new float[16];
    private static final float[] MAT_GROUP_ROT = new float[9];
    private static final float[] MAT_GROUP_NORMAL = new float[9];
    private static final Set<Long> IRIS_DEFORMED_FALLBACK = new HashSet<>(16);
    private static float[] vertexScratch = new float[0];
    private static byte[] atlasSides = new byte[0];
    private static int atlasWidth, atlasHeight;
    private static float[] posNormScratch = new float[0];
    private static int[] lightPatchScratch = new int[0];
    private static final ImageSource.ImageCapabilities CAPS = new ImageSource.ImageCapabilities(Set.of(ImageSource.Format.SRGB8_ALPHA8), 0L);

    // FULL tier unified indexed GPU arena (VBO + IBO) + triple-buffered instance, optional style & indirect draw rings
    private static PooledMeshArena fullArena;
    private static int fullArenaBoundGen = -1;
    private static PooledMeshArena fullIndexArena;
    private static int fullIndexBoundGen = -1;
    private static PooledMeshArena.StreamingRingBuffer fullInstanceRing;
    private static PooledMeshArena.StreamingRingBuffer fullStyleRing;
    private static PooledMeshArena.StreamingRingBuffer fullIndirectRing;

    static final class SharedGpuMesh {
        IndexedLodMesh.UploadKey temporaryKey;
        int references;
        final int vboFirst, vboCap;
        final int iboFirst, iboCap;
        final int lodCount;
        final int[] lodIndexOffset;
        final int[] lodIndexCount;
        final float centerX, centerY, centerZ, radius;

        SharedGpuMesh(int vboFirst, int vboCap, int iboFirst, int iboCap,
                      int lodCount, int[] lodIndexOffset, int[] lodIndexCount,
                      float centerX, float centerY, float centerZ, float radius) {
            this.vboFirst = vboFirst; this.vboCap = vboCap;
            this.iboFirst = iboFirst; this.iboCap = iboCap;
            this.lodCount = lodCount;
            this.lodIndexOffset = lodIndexOffset;
            this.lodIndexCount = lodIndexCount;
            this.centerX = centerX; this.centerY = centerY; this.centerZ = centerZ;
            this.radius = radius;
        }
    }

    private static final int UV_ORIGINAL = 0, UV_WHITE = 1, UV_WINDOW = 2, UV_ATLAS = 3;

    // Disk-backed assets can share resident ranges. Temporary models have private
    // ranges whose lifetime is tied to the sections using them, including hidden ones.
    private static final Map<CompiledMesh, Integer> TEMPORARY_USERS = new IdentityHashMap<>();
    private static final Map<IndexedLodMesh.UploadKey, SharedGpuMesh> RESIDENT_GPU_BY_CONTENT = new HashMap<>(2048);
    private static final Map<CompiledMesh, Map<Integer, SharedGpuMesh>> SHARED_GPU_MESHES = new IdentityHashMap<>(2048);
    // Models are baked before the renderer's reload listener disposes the previous GL resources.
    // Hand off the new generation only after disposal. Stay within the initial arena allocation.
    private static final LinkedHashSet<CompiledMesh> STAGED_MODELS = new LinkedHashSet<>();
    private static final ArrayDeque<CompiledMesh> GPU_PREWARM_QUEUE = new ArrayDeque<>();
    private static final long MAX_PREWARM_GPU_BYTES = 8L * 1024L * 1024L;
    private static long residentGpuBytes = 0L;
    private static int[] seqIndexScratch = new int[0];

    private static boolean preparedVanillaWriter;
    private static boolean vanillaFormat;

    static void beginModelBake(boolean full, boolean iris) {
        vanillaFormat = !iris && !full;
        STAGED_MODELS.clear();
        if (full) {
            MeshDiskCache.setCompiledReadyListener(STAGED_MODELS::add);
        } else if (!iris && !preparedVanillaWriter) {
            MeshDiskCache.setCompiledReadyListener(mesh -> {
                // The block writer only needs a small sample of the baked models.
                if (STAGED_MODELS.size() < 256) STAGED_MODELS.add(mesh);
            });
        } else {
            MeshDiskCache.setCompiledReadyListener(null);
        }
    }

    static void finishModelBake(boolean full) {
        MeshDiskCache.setCompiledReadyListener(null);
        try {
            if (full) GPU_PREWARM_QUEUE.addAll(STAGED_MODELS);
            else if (!STAGED_MODELS.isEmpty()) prepareVanillaWriter();
        } finally {
            STAGED_MODELS.clear();
        }
    }

    // Exercise the actual block writer once, during loading. Only its scratch storage, draw
    // ranges and shared quad indices survive. Never submit the warmup mesh to the world.
    private static void prepareVanillaWriter() {
        int remaining = 16_384;
        try (var memory = new ByteBufferBuilder(remaining * 4 * DefaultVertexFormat.BLOCK.getVertexSize())) {
            var builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            double[] bounds = new double[6];
            var writer = new VanillaWriter(builder, null, 0, Pose.IDENTITY, Vec.ZERO, InstanceStyle.DEFAULT,
                    true, true, bounds, RendererBackend.Lighting.OFF);
            for (var model : STAGED_MODELS) {
                for (var part : drawRanges(model, InstanceStyle.DEFAULT)) {
                    int count = part.end() - part.start();
                    if (count <= 0 || count > remaining || isParametricWindowMaterial(part.material())) continue;
                    writer.append(part, 0, Pose.IDENTITY, model, null, null);
                    remaining -= count;
                }
                if (remaining < 32) break;
            }
            try (var mesh = builder.build()) {
                if (mesh != null) {
                    prepareVanillaIndices(writer.quads);
                    // Initialize the arena and the immutable vertex cache while loading, not
                    // on the first visible model. No vertex buffers are allocated by the lookup.
                    getVanillaArena(mesh.drawState().format(), true);
                    RelightData.capture(mesh.vertexBuffer(), mesh.vertexBuffer().remaining(), posNormScratch, writer.centerSize);
                    RELIGHT_DATA.clear();
                    preparedVanillaWriter = true;
                }
            }
        }
    }

    // A snapshot can be consumed over several idle frames while the live map
    // takes new uploads and drops transient meshes.
    static List<CompiledMesh> shadowWarmupModels() {
        var models = new ArrayList<CompiledMesh>();
        int remaining = 16_384;
        for (var model : SHARED_GPU_MESHES.keySet()) {
            int count = model.triangles().size();
            if (count == 0 || count > remaining || !model.diskCacheable()) continue;
            models.add(model);
            remaining -= count;
            if (remaining < 32) break;
        }
        return models;
    }

    static void pumpGpuPrewarm(long budgetNs) {
        if (GPU_PREWARM_QUEUE.isEmpty()) return;
        if (residentGpuBytes >= MAX_PREWARM_GPU_BYTES) {
            GPU_PREWARM_QUEUE.clear();
            return;
        }
        if (!GL.getCapabilities().OpenGL45) return;
        if (!ensureForwardProgram() || fullArena == null || fullIndexArena == null) return;
        long deadline = System.nanoTime() + budgetNs;
        int checked = 0;
        int maxChecks = Math.min(256, GPU_PREWARM_QUEUE.size());
        while (checked < maxChecks && residentGpuBytes < MAX_PREWARM_GPU_BYTES) {
            CompiledMesh compiled = GPU_PREWARM_QUEUE.poll();
            if (compiled == null) break;
            checked++;
            var subs = compiled.submeshes();
            boolean anyDeferred = false;
            for (int i = 0, n = subs.size(); i < n; i++) {
                var sub = subs.get(i);
                if (sub.end() <= sub.start()) continue;
                Map<Integer, SharedGpuMesh> byStart = SHARED_GPU_MESHES.get(compiled);
                if (byStart != null && byStart.containsKey(sub.start())) continue;
                IndexedLodMesh warm = IndexedLodMesh.getIfWarm(compiled, sub.start(), sub.end());
                if (warm == null) {
                    anyDeferred |= !IndexedLodMesh.wasUploaded(compiled, sub.start(), sub.end());
                    continue;
                }
                long bytes = (long) warm.vertexCount * FLOATS_PER_VERTEX * Float.BYTES
                        + (long) warm.indices.length * Integer.BYTES;
                if (residentGpuBytes + bytes <= MAX_PREWARM_GPU_BYTES) {
                    uploadIndexedSharedGpuMesh(compiled, sub.start(), sub.materialId(), warm);
                }
                if (System.nanoTime() >= deadline) {
                    if (i + 1 < n) anyDeferred = true;
                    break;
                }
            }
            if (anyDeferred) {
                GPU_PREWARM_QUEUE.add(compiled);
            }
            if (System.nanoTime() >= deadline) break;
        }
    }

    // IRIS / BASIC tier unified GPU arenas keyed by ACTUAL runtime VertexFormat
    // (e.g. IrisVertexFormats.TERRAIN 52B when shaders active, DefaultVertexFormat.BLOCK 32B when vanilla!)
    private static final class VanillaArena {
        final VertexFormat format;
        final int vertexStride;
        final int uv2IntOffset;
        final PooledMeshArena arena;
        final Map<RelightData, SharedUpload> originals = new IdentityHashMap<>();
        int vao;
        int boundVboGen = -1;
        int boundIboGen = -1;

        VanillaArena(VertexFormat format, boolean dsa, int initialVerts) {
            this.format = format;
            this.vertexStride = format.getVertexSize();
            int off = format.getOffset(VertexFormatElement.UV2);
            this.uv2IntOffset = (off >= 0 && (off & 3) == 0 && (vertexStride & 3) == 0) ? (off / Integer.BYTES) : -1;
            this.arena = new PooledMeshArena(vertexStride, initialVerts, dsa);
        }

        void bindVao(PooledMeshArena.SharedQuadIbo sharedIbo) {
            BufferUploader.reset();
            if (vao == 0) vao = glGenVertexArrays();
            GlStateManager._glBindVertexArray(vao);
            if (boundVboGen != arena.generation() || boundIboGen != sharedIbo.generation()) {
                glBindBuffer(GL_ARRAY_BUFFER, arena.vbo());
                format.setupBufferState();
                glBindBuffer(GL_ARRAY_BUFFER, 0);
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, sharedIbo.ibo());
                boundVboGen = arena.generation();
                boundIboGen = sharedIbo.generation();
            }
        }

        void dispose() {
            if (vao != 0) {
                glDeleteVertexArrays(vao);
                vao = 0;
            }
            boundVboGen = -1;
            boundIboGen = -1;
            originals.clear();
            arena.dispose();
        }
    }

    private static final Map<VertexFormat, VanillaArena> VANILLA_ARENAS = new java.util.IdentityHashMap<>();
    private static PooledMeshArena.SharedQuadIbo sharedQuadIbo;
    private static PooledMeshArena.StreamingRingBuffer vanillaIndirectRing;

    // A draw range lives exactly as long as its section. Retiring it also frees any fallback GPU storage.
    static final class PassEntry {
        final long group;
        final RendererBackend.Section section;
        final RendererBackend.Submesh mesh;
        final boolean sticker;
        final long stickerLayer;
        final String textureMaterial;
        final CompiledMesh sharedCompiled;
        final Pose localPose;
        // Mesh ranges use model-local indices. Deformations and ownership span the entire section.
        final int triangleBase;
        private StaticBatch batch;

        PassEntry(long group, RendererBackend.Section section, RendererBackend.Submesh mesh,
                  CompiledMesh sharedCompiled, Pose localPose, int triangleBase) {
            this.group = group;
            this.section = section;
            String material = mesh.material();
            // The placement ghost is in front of the images it will cut. Keep its
            // tint and geometry, but draw it in the reserved preview layer.
            boolean windowPreview = mesh.translucent() && "solid".equals(material) && isWindowPreview(section);
            if (windowPreview && engine().route().tier() == RenderSettings.Tier.IRIS) {
                // Some shader packs discard low vertex alpha on entity draws. Reuse
                // the window atlas ramp to pass the original opacity as texture alpha.
                material = "hexie:window_glass";
                mesh = new RendererBackend.Submesh(material, mesh.start(), mesh.end(), mesh.argb(), true, mesh.style());
            }
            this.mesh = mesh;
            this.stickerLayer = windowPreview ? Long.MAX_VALUE : DecalDepthBias.layer(material);
            this.sticker = stickerLayer != Long.MIN_VALUE;
            this.textureMaterial = sticker && !windowPreview ? material.substring(0, 70) : material;
            this.sharedCompiled = sharedCompiled;
            this.localPose = localPose;
            this.triangleBase = triangleBase;
        }

        private static boolean isWindowPreview(RendererBackend.Section section) {
            var models = section.revision().models();
            if (models.size() != 1) return false;
            String id = models.getFirst().geometryId();
            return RendererBackend.WINDOW_PREVIEW.equals(id)
                    || (RendererBackend.WINDOW_PREVIEW + "|layer=solid").equals(id);
        }

        int firstTriangle() {
            return triangleBase + mesh.start();
        }

        Key key(Object view, Pass pass) {
            return new Key(view, pass, group, new SubmeshTag(mesh.material(), firstTriangle()));
        }
    }
    static final class GroupBucketCache {
        private static final PassEntry[] EMPTY_ENTRIES = new PassEntry[0];
        final long groupId;
        final Long boxedGroupId;
        final RendererBackend.Section section;
        final PassEntry[] solid;
        final PassEntry[] cutout;
        final PassEntry[] translucent;
        // Shared by all material buckets of this exact section, only on the instanced path.
        private InstanceVisibility.GroupTransform transform;

        InstanceVisibility.GroupTransform transform() {
            if (transform == null) transform = new InstanceVisibility.GroupTransform(boxedGroupId);
            return transform;
        }

        GroupBucketCache(Long boxedGroupId, RendererBackend.Section section,
                         PassEntry[] solid, PassEntry[] cutout, PassEntry[] translucent) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.section = section;
            this.solid = solid != null && solid.length > 0 ? solid : EMPTY_ENTRIES;
            this.cutout = cutout != null && cutout.length > 0 ? cutout : EMPTY_ENTRIES;
            this.translucent = translucent != null && translucent.length > 0 ? translucent : EMPTY_ENTRIES;
        }

        private VanillaGroupBucketCache vanilla;

        private VanillaGroupBucketCache vanilla() {
            if (vanilla == null) {
                vanilla = new VanillaGroupBucketCache(vanillaRanges(solid),
                        vanillaRanges(cutout), vanillaRanges(translucent));
            }
            return vanilla;
        }

        PassEntry[] entriesForLayer(int layerIdx) {
            return switch (layerIdx) {
                case 1 -> cutout;
                case 2 -> translucent;
                default -> solid;
            };
        }
    }

    private static final class VanillaPassEntry {
        final long group;
        final RendererBackend.Section section;
        final String material;
        final PassEntry first;
        final List<PassEntry> mergedSlices;
        private VanillaPassEntry[] separate;
        private final float firstCutout, laterCutout;
        private VanillaBatch block, entity;
        private int poseRow = -1;
        private Pose lastParent, lastPose;

        VanillaPassEntry(PassEntry first, List<PassEntry> mergedSlices) {
            this.first = first;
            group = first.group;
            section = first.section;
            material = first.textureMaterial;
            this.mergedSlices = mergedSlices;
            firstCutout = first.mesh.style().cutoutAlphaThreshold();
            laterCutout = firstCutout < 0 && mergedSlices != null ? nextCutout(mergedSlices) : -1;
        }

        // A different renderer can claim an individual slice. Split a batch only on that path.
        VanillaPassEntry[] separate() {
            if (separate == null) separate = separateRanges(mergedSlices);
            return separate;
        }

        private static float nextCutout(List<PassEntry> slices) {
            for (int i = 1; i < slices.size(); i++) {
                var style = slices.get(i).mesh.style();
                if (style.hasCutoutOverride()) return style.cutoutAlphaThreshold();
            }
            return -1f;
        }

        // The first slice inherits the group's threshold. Only if neither specifies
        // a threshold can a later slice supply one for the merged material.
        float cutout(InstanceStyle style) {
            if (firstCutout >= 0) return firstCutout;
            return style.hasCutoutOverride() ? style.cutoutAlphaThreshold() : laterCutout;
        }

        Pose pose(Map<Long, Pose> world, boolean deformed) {
            Pose parent;
            if (world instanceof WorldPoseTable table) {
                poseRow = table.row(group, poseRow);
                parent = table.poseAt(poseRow);
            } else {
                parent = world.get(group);
            }
            if (parent == null || deformed || mergedSlices != null || first.localPose == Pose.IDENTITY) return parent;
            if (parent != lastParent) {
                lastPose = parent.compose(first.localPose);
                lastParent = parent;
            }
            return lastPose;
        }

        // Shadow and normal passes use the same geometry. Only the vertex format can differ.
        VanillaBatch batch(boolean blockFormat) {
            return blockFormat ? block : entity;
        }

        VanillaBatch createBatch(boolean blockFormat) {
            VanillaBatch batch = new VanillaBatch();
            batch.blockFormat = blockFormat;
            if (blockFormat) block = batch;
            else entity = batch;
            return batch;
        }

        void release() {
            if (block != null) freeVanillaBatchSlot(block);
            if (entity != null) freeVanillaBatchSlot(entity);
            block = entity = null;
            if (separate != null) {
                for (var part : separate) part.release();
                separate = null;
            }
        }

        private Bounds bounds;
        private long firstHiddenFrame = Long.MIN_VALUE;

        // The local pose for a single slice is already included in its draw pose.
        Bounds localBounds() {
            if (bounds != null) return bounds;
            if (mergedSlices == null) return first.sharedCompiled == null ? null
                    : (bounds = first.sharedCompiled.bounds().orElse(null));
            var result = new GeometryBounds();
            for (PassEntry slice : mergedSlices) {
                Bounds local = slice.sharedCompiled.bounds().orElse(null);
                if (local == null) return null;
                result.include(local, slice.localPose);
            }
            return bounds = result.bounds();
        }

        int rangeCount() {
            return mergedSlices == null ? 1 : mergedSlices.size();
        }
    }
    private static final VanillaPassEntry[] EMPTY_VANILLA_ENTRIES = new VanillaPassEntry[0];
    private record VanillaGroupBucketCache(VanillaPassEntry[] solid, VanillaPassEntry[] cutout,
                                           VanillaPassEntry[] translucent) {
        void release() {
            for (var entry : solid) entry.release();
            for (var entry : cutout) entry.release();
            for (var entry : translucent) entry.release();
        }
    }

    private static long bucketSectionsVersion = Long.MIN_VALUE;
    private static long bucketChangeSeq = -1L;
    private static long bucketClearGen = Long.MIN_VALUE;
    private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet bucketChangedScratch =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(64);
    private static long flatBucketsVersion = Long.MIN_VALUE;
    private static long vanillaBucketsVersion = Long.MIN_VALUE;
    private static final Map<Long, GroupBucketCache> GROUP_BUCKET_CACHE = new LinkedHashMap<>();
    private static final List<PassEntry> SOLID_ENTRIES = new ArrayList<>();
    private static final List<PassEntry> CUTOUT_ENTRIES = new ArrayList<>();
    private static final List<PassEntry> TRANSLUCENT_ENTRIES = new ArrayList<>();
    private static Object expectedLayout;
    private static int lastExpectOpaqueCount;
    private static int lastExpectTransCount;
    private static final List<VanillaPassEntry> VANILLA_SOLID_ENTRIES = new ArrayList<>();
    private static final List<VanillaPassEntry> VANILLA_CUTOUT_ENTRIES = new ArrayList<>();
    private static final List<VanillaPassEntry> VANILLA_TRANSLUCENT_ENTRIES = new ArrayList<>();
    private static final float[] MAT_SLICE_ROT = new float[9];
    private static final float[] MAT_SLICE_NORMAL = new float[9];

    private static final class StaticBatch {
        int arenaFirst = -1;
        int arenaCap;
        int iboFirst = -1;
        int iboCap;
        int vertexCount;
        List<Triangle> bakedDeform;
        List<Vec> bakedDeformNormals;
        long bakedTick = Long.MIN_VALUE;
        boolean hadZeroLight;
        int zeroRetries;
        Vec localOrigin = Vec.ZERO;
        float centerX, centerY, centerZ, radius;
        boolean hasBounds;

        boolean reusable(List<Triangle> deformation, List<Vec> normals, long tick) {
            return bakedDeform == deformation && bakedDeformNormals == normals
                    && (!hadZeroLight || zeroRetries >= 20 || Math.abs(tick - bakedTick) < 10L);
        }

        void upload(FullMeshWriter writer, float[] verts) {
            localOrigin = writer.origin();
            hadZeroLight = writer.hadZeroLight();
            zeroRetries = hadZeroLight ? zeroRetries + 1 : 0;
            var bounds = writer.bounds();
            hasBounds = !bounds.isEmpty();
            if (hasBounds) {
                centerX = (float) bounds.centerX();
                centerY = (float) bounds.centerY();
                centerZ = (float) bounds.centerZ();
                radius = (float) bounds.radius();
            }
            vertexCount = writer.floats() / FLOATS_PER_VERTEX;
            if (vertexCount == 0) {
                release();
                return;
            }
            if (arenaFirst < 0 || vertexCount > arenaCap) {
                if (arenaFirst >= 0 && arenaCap > 0) {
                    fullArena.free(arenaFirst, arenaCap);
                }
                arenaFirst = fullArena.allocate(vertexCount);
                arenaCap = vertexCount;
            }
            fullArena.uploadFloats(arenaFirst, verts, writer.floats());
            if (iboFirst < 0 || vertexCount > iboCap) {
                if (iboFirst >= 0 && iboCap > 0) {
                    fullIndexArena.free(iboFirst, iboCap);
                }
                iboFirst = fullIndexArena.allocate(vertexCount);
                iboCap = vertexCount;
                if (seqIndexScratch.length < vertexCount) {
                    int nextLen = Math.max(vertexCount, Math.max(4096, seqIndexScratch.length * 2));
                    seqIndexScratch = new int[nextLen];
                    for (int k = 0; k < nextLen; k++) seqIndexScratch[k] = k;
                }
                fullIndexArena.uploadInts(iboFirst, seqIndexScratch, vertexCount);
            }
        }

        void release() {
            if (arenaFirst >= 0) fullArena.free(arenaFirst, arenaCap);
            if (iboFirst >= 0) fullIndexArena.free(iboFirst, iboCap);
            arenaFirst = iboFirst = -1;
            arenaCap = iboCap = 0;
        }
    }

    record SubmeshTag(String material, int start) {}

    private static final int MAX_VANILLA_RELIGHTS_PER_FRAME = 1;

    // The CPU originals are immutable. A changed light patch always writes to private storage.
    // Both the key and the value must release the arrays with their final batch.
    private static final Map<RelightData, WeakReference<RelightData>> RELIGHT_DATA = new WeakHashMap<>();

    private record RelightData(IntBuffer words, float[] centers, int centerCount) {
        static RelightData capture(ByteBuffer data, int length, float[] positions, int centerCount) {
            // Probe using the builder's live memory. Only the first match takes a copy,
            // and neither the native buffer nor the shared scratch array escapes this call.
            IntBuffer src = data.asIntBuffer().limit(length / Integer.BYTES);
            var reference = RELIGHT_DATA.get(new RelightData(src, positions, centerCount));
            var existing = reference == null ? null : reference.get();
            if (existing != null) return existing;

            int[] copy = new int[src.limit()];
            src.get(0, copy);
            var stored = new RelightData(IntBuffer.wrap(copy),
                    centerCount == 0 ? null : Arrays.copyOf(positions, centerCount), centerCount);
            RELIGHT_DATA.put(stored, new WeakReference<>(stored));
            return stored;
        }

        @Override public int hashCode() {
            // Probe across all vertex attributes, even for power-of-two strides.
            // Collisions always go through the complete equality check below.
            int n = words.limit();
            int step = (n / 64) | 1;
            int hash = n;
            for (int i = 0; i < n; i += step) hash = 31 * hash + words.get(i);
            return hash;
        }

        @Override public boolean equals(Object other) {
            return other == this || other instanceof RelightData d
                    && centerCount == d.centerCount && words.equals(d.words)
                    && (centerCount == 0 || Arrays.equals(centers, 0, centerCount, d.centers, 0, centerCount));
        }

        int[] copyForLighting(int count) {
            if (lightPatchScratch.length < count) {
                lightPatchScratch = new int[Math.max(count, Math.max(4096, lightPatchScratch.length * 2))];
            }
            words.get(0, lightPatchScratch, 0, count);
            return lightPatchScratch;
        }
    }

    // A train may come back before its immutable CPU vertices are collected. Neither a
    // section, the vertex arrays, nor a GPU allocation is kept alive by this lookup.
    private static final LinkedHashMap<Integer, UniformDraw> UNIFORM_DRAWS = new LinkedHashMap<>();

    private record UniformDraw(WeakReference<VanillaPassEntry> entry, WeakReference<RelightData> original,
                               InstanceStyle style, int light, double[] bounds, int quads, boolean dark) {
        boolean matches(VanillaPassEntry current, InstanceStyle groupStyle) {
            var previous = entry.get();
            if (previous == null || light != lightGridUniformVal || !style.equals(groupStyle)) return false;
            var a = previous.mergedSlices;
            var b = current.mergedSlices;
            if (a == null || b == null) {
                return a == b && previous.first.sharedCompiled == current.first.sharedCompiled
                        && previous.first.mesh.equals(current.first.mesh);
            }
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                PassEntry x = a.get(i), y = b.get(i);
                if (x.sharedCompiled != y.sharedCompiled || !x.mesh.equals(y.mesh)
                        || !x.localPose.equals(y.localPose)) return false;
            }
            return true;
        }
    }

    private static final class SharedUpload {
        final int first, capacity;
        int users = 1;

        SharedUpload(int first, int capacity) {
            this.first = first;
            this.capacity = capacity;
        }
    }

    private static final class VanillaBatch {
        VanillaArena arena;
        SharedUpload original;
        int arenaFirst = -1;
        int arenaCap;
        int quadCount;
        boolean blockFormat;
        boolean staticWorld;
        long regionKey;
        RendererBackend.Section section;
        List<Triangle> bakedDeform;
        List<Vec> bakedDeformNormals;
        InstanceStyle bakedStyle = InstanceStyle.DEFAULT;
        InstanceStyle relightStyle = InstanceStyle.DEFAULT;
        boolean constantLight;
        Vec localOrigin = Vec.ZERO;
        float minX, minY, minZ, maxX, maxY, maxZ;
        float centerX, centerY, centerZ, radius;
        long bakedTick = Long.MIN_VALUE;
        long bakedSectionRev = Long.MIN_VALUE;
        int bakedBlockX = Integer.MIN_VALUE, bakedBlockY = Integer.MIN_VALUE, bakedBlockZ = Integer.MIN_VALUE;
        int bakedYawBucket = Integer.MIN_VALUE;
        int probe0 = Integer.MIN_VALUE, probe1 = Integer.MIN_VALUE, probe2 = Integer.MIN_VALUE;
        RelightData relight;
        long[] fixedLightQuadBits;
        boolean canFastUniformPatch;
        boolean hasBounds;
        boolean allZeroLight;
        int zeroRetries;
        boolean empty;
        private PreparedVanillaDraw lastDraw;
        private VanillaTypeArenaKey typeKey;
        private Pass drawPass;
        private ResourceLocation drawTexture;
        private float drawCutout;

        PreparedVanillaDraw prepare(Pose pose) {
            if (lastDraw == null || lastDraw.pose != pose) lastDraw = new PreparedVanillaDraw(this, pose);
            return lastDraw;
        }

        VanillaTypeArenaKey typeKey(Pass pass, ResourceLocation texture, VanillaPassEntry part, float cutout) {
            if (typeKey == null || typeKey.arena != arena || drawPass != pass || drawTexture != texture
                    || drawCutout != cutout || !vanillaFormat) {
                RenderType type = pass == Pass.TRANSLUCENT && !blockFormat && part.first.sticker
                        ? DecalDepthBias.imageType(texture)
                        : renderTypeFor(pass, texture, blockFormat, part.material, cutout);
                typeKey = new VanillaTypeArenaKey(type, arena, pass == Pass.TRANSLUCENT
                        ? part.first.stickerLayer : Long.MIN_VALUE);
                drawPass = pass;
                drawTexture = texture;
                drawCutout = cutout;
            }
            return typeKey;
        }
    }

    private record PreparedVanillaDraw(VanillaBatch batch, Pose pose) {}
    private record VanillaTypeArenaKey(RenderType type, VanillaArena arena, long stickerLayer) {}

    private static final class VanillaRenderGroup {
        final RenderType type;
        final VanillaArena arena;
        final long stickerLayer;
        final boolean noCull;
        Map<Long, List<VanillaBatch>> staticByRegion;
        int staticDrawCount;
        List<PreparedVanillaDraw> dynamicDraws;
        List<PreparedVanillaDraw> mirroredDynamicDraws;

        VanillaRenderGroup(VanillaTypeArenaKey key, boolean noCull) {
            this.type = key.type;
            this.arena = key.arena;
            this.stickerLayer = key.stickerLayer;
            this.noCull = noCull;
        }

        void addStatic(VanillaBatch b) {
            if (staticByRegion == null) staticByRegion = new LinkedHashMap<>();
            staticByRegion.computeIfAbsent(b.regionKey, k -> new ArrayList<>()).add(b);
            staticDrawCount++;
        }

        /** DrawElementsIndirectCommand order must follow the same region iteration as the direct path. */
        void writeStaticCommands(ByteBuffer commands) {
            for (var region : staticByRegion.values()) {
                for (int i = 0; i < region.size(); i++) {
                    VanillaBatch batch = region.get(i);
                    commands.putInt(batch.quadCount * 6).putInt(1).putInt(0).putInt(batch.arenaFirst).putInt(0);
                }
            }
        }

        void addDynamic(VanillaBatch b, Pose pose, boolean flipsWinding) {
            if (flipsWinding) {
                if (mirroredDynamicDraws == null) mirroredDynamicDraws = new ArrayList<>();
                mirroredDynamicDraws.add(b.prepare(pose));
            } else {
                if (dynamicDraws == null) dynamicDraws = new ArrayList<>();
                dynamicDraws.add(b.prepare(pose));
            }
        }

        boolean isEmpty() {
            return (staticByRegion == null || staticByRegion.isEmpty())
                    && (dynamicDraws == null || dynamicDraws.isEmpty())
                    && (mirroredDynamicDraws == null || mirroredDynamicDraws.isEmpty());
        }
    }

    private static final Long2IntOpenHashMap VANILLA_LIGHT_CACHE = new Long2IntOpenHashMap(512);
    private static final BlockPos.MutableBlockPos VANILLA_PROBE = new BlockPos.MutableBlockPos();
    private static final float[] FRUSTUM_PLANES = new float[24];
    private static final Matrix4f SCRATCH_CLIP = new Matrix4f();
    private static final VanillaTransforms VANILLA_TRANSFORMS = new VanillaTransforms();
    private static int[] lightGridScratch = new int[0];
    private static int lightGridX0, lightGridY0, lightGridZ0, lightGridSx, lightGridSy, lightGridSz;
    private static boolean lightGridValid;
    private static boolean sampledThisPass;
    private static boolean lightGridUniform;
    private static int lightGridUniformVal;
    private static long vanillaLightCacheFrame = Long.MIN_VALUE;
    private static WeakReference<ClientLevel> lightWorld = new WeakReference<>(null);
    private static int vanillaRelightsThisFrame;
    private static RenderSettings.Tier lastVanillaTier;
    private static String lastVanillaPack;
    private static long warmupNanos;
    private static final long WARMUP_BUDGET_NS = 600_000L;

    static {
        VANILLA_LIGHT_CACHE.defaultReturnValue(Integer.MIN_VALUE);
    }

    // The image lease already owns the pixels. Avoid allocating and immediately
    // closing another full NativeImage merely to register a GL texture.
    private static final class DecalTexture extends AbstractTexture {
        @Override public void load(net.minecraft.server.packs.resources.ResourceManager resources) {}

        // Sampling belongs to the image. Avoid changing filters for every draw.
        @Override public void setFilter(boolean blur, boolean mipmap) { bind(); }

        void configure(int levels, boolean dynamic) {
            boolean mipped = levels > 0;
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, levels);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, levels);
            glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, mipped ? -0.35f : 0f);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            super.setFilter(true, mipped);
            if (!dynamic) applyAnisotropy();
        }

        @Override public void close() { releaseId(); }
    }

    private static final class CachedImage {
        ImageSource source;
        Object immutablePixels;
        long revision = Long.MIN_VALUE;
        ResourceLocation location;
        DecalTexture texture;
        int width;
        int height;
        int mipLevels;
        boolean dynamicSurface;
        long lastUpdateFrame = Long.MIN_VALUE;
        long lastUpdateNanos = Long.MIN_VALUE;
    }

    private static final Map<String, CachedImage> IMAGE_CACHE = new HashMap<>();
    // Detached decals retain only an immutable pixel identity and GPU object, never scene state.
    private static final LinkedHashMap<String, CachedImage> IDLE_DECALS = new LinkedHashMap<>();
    private static final long MAX_IDLE_DECAL_BYTES = 64L << 20;
    private static long idleDecalBytes;
    private static final List<String> IMAGE_ID_SCRATCH = new ArrayList<>();
    private static ByteBuffer imageUploadScratch;
    private static float cachedMaxAniso = -1f;
    private static long lastImagePumpFrame = Long.MIN_VALUE;
    private static long dynamicTextureRevision = 1L;
    private static final Map<String, ResourceLocation> STATIC_LOCATIONS = new HashMap<>();
    private static final Map<CompiledMesh, RendererBackend.Submesh[]> DRAW_RANGES = new WeakHashMap<>();

    static void textureReleased(ResourceLocation location) {
        STATIC_LOCATIONS.remove("tex:" + location);
        STATIC_LOCATIONS.remove("tex:" + location + ":cutout");
        FullInstancedGeometry.invalidateTexture(location);
    }

    static long dynamicTextureRevision() {
        return dynamicTextureRevision;
    }

    /**
     * Drains pending image removals (freeing GL textures &amp; NativeImage memory immediately) and
     * dirty image updates (uploading same-dimension updates in-place via {@code glTexSubImage2D}
     * with a reused off-heap buffer and ZERO {@code sectionsVersion++} churn).
     * Callable both once per frame at {@link #draw} entry and explicitly from {@link HexieClient}
     * on logout or dimension switch.
     */
    static void pumpImageUpdates() {
        if (ClientRenderState.demo == null) return;
        pumpImageUpdates(engine());
    }

    static void pumpImageUpdates(HexieRenderEngine eng) {
        if (eng == null || !eng.hasPendingImageUpdates()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !RenderSystem.isOnRenderThread()) return;
        TextureManager tm = mc.getTextureManager();
        if (tm == null) return;

        IMAGE_ID_SCRATCH.clear();
        if (eng.drainRemovedImageIds(IMAGE_ID_SCRATCH) > 0) {
            for (int i = 0, sz = IMAGE_ID_SCRATCH.size(); i < sz; i++) {
                String id = IMAGE_ID_SCRATCH.get(i);
                if (eng.imageSource(id).isPresent()) continue;
                detachImage(id, tm);
            }
            IMAGE_ID_SCRATCH.clear();
        }

        if (eng.drainDirtyImageIds(IMAGE_ID_SCRATCH) > 0) {
            long curFrame = eng.route().frameId();
            for (int i = 0, sz = IMAGE_ID_SCRATCH.size(); i < sz; i++) {
                String id = IMAGE_ID_SCRATCH.get(i);
                var srcOpt = eng.imageSource(id);
                if (srcOpt.isEmpty()) {
                    detachImage(id, tm);
                    continue;
                }
                CachedImage entry = IMAGE_CACHE.computeIfAbsent(id, StandardGeometry::attachImage);
                if (!syncImageEntry(id, srcOpt.get(), entry, tm, curFrame)) {
                    IMAGE_CACHE.remove(id, entry);
                }
            }
            IMAGE_ID_SCRATCH.clear();
        }
    }

    private static long textureBytes(CachedImage entry) {
        long size = 0L;
        for (int level = 0; level <= entry.mipLevels; level++) {
            size += 4L * Math.max(1, entry.width >> level) * Math.max(1, entry.height >> level);
        }
        return size;
    }

    private static void detachImage(String id, TextureManager tm) {
        CachedImage entry = IMAGE_CACHE.remove(id);
        if (entry == null) return;
        if (entry.immutablePixels == null || entry.texture == null || textureBytes(entry) > MAX_IDLE_DECAL_BYTES) {
            releaseCachedImage(entry, tm);
            return;
        }
        entry.source = null;
        IDLE_DECALS.put(id, entry);
        dynamicTextureRevision++;
        idleDecalBytes += textureBytes(entry);
        while (idleDecalBytes > MAX_IDLE_DECAL_BYTES || IDLE_DECALS.size() > 256) {
            CachedImage oldest = IDLE_DECALS.pollFirstEntry().getValue();
            idleDecalBytes -= textureBytes(oldest);
            releaseCachedImage(oldest, tm);
        }
    }

    private static CachedImage attachImage(String id) {
        CachedImage entry = IDLE_DECALS.remove(id);
        if (entry == null) return new CachedImage();
        idleDecalBytes -= textureBytes(entry);
        dynamicTextureRevision++;
        return entry;
    }

    private static void releaseCachedImage(CachedImage c, TextureManager tm) {
        if (c == null) return;
        boolean hadLocation = c.location != null;
        if (hadLocation) FullInstancedGeometry.invalidateTexture(c.location);
        if (tm != null && hadLocation) {
            tm.release(c.location);
        }
        if (c.texture != null) {
            c.texture.close();
        }
        c.source = null;
        c.immutablePixels = null;
        c.location = null;
        c.texture = null;
        c.width = 0;
        c.height = 0;
        c.mipLevels = 0;
        c.dynamicSurface = false;
        c.lastUpdateFrame = Long.MIN_VALUE;
        c.lastUpdateNanos = Long.MIN_VALUE;
        c.revision = Long.MIN_VALUE;
        if (hadLocation) {
            dynamicTextureRevision++;
        }
    }

    private static ByteBuffer copyLeaseToUploadScratch(ImageSource.PixelLease lease) {
        int w = lease.width();
        int h = lease.height();
        int stride = lease.stride();
        int rowBytes = w * 4;
        int totalBytes = rowBytes * h;
        ByteBuffer dst = uploadScratch(totalBytes);
        ByteBuffer src = lease.pixels();
        boolean topDown = lease.rows() == ImageSource.RowOrder.TOP_DOWN;
        if (topDown && stride == rowBytes) {
            dst.put(0, src, src.position(), totalBytes);
            return dst.limit(totalBytes);
        }
        for (int y = 0; y < h; y++) {
            int srcRow = topDown ? y : (h - 1 - y);
            dst.put(y * rowBytes, src, src.position() + srcRow * stride, rowBytes);
        }
        return dst.limit(totalBytes);
    }

    private static ByteBuffer uploadScratch(int totalBytes) {
        if (imageUploadScratch == null || imageUploadScratch.capacity() < totalBytes) {
            int nextCap = Math.max(totalBytes, imageUploadScratch == null ? 65536 : imageUploadScratch.capacity() * 2);
            imageUploadScratch = imageUploadScratch == null
                    ? MemoryUtil.memAlloc(nextCap)
                    : MemoryUtil.memRealloc(imageUploadScratch, nextCap);
        }
        return imageUploadScratch.clear();
    }

    static void uploadPaintRgba(int width, int height, ByteBuffer rgba) {
        int bytes = Math.multiplyExact(Math.multiplyExact(width, height), 4);
        if (rgba.isDirect()) {
            uploadRgbaSubImage(width, height, rgba);
        } else if (bytes <= 4 * 1024 * 1024) {
            var upload = uploadScratch(bytes).put(0, rgba, rgba.position(), bytes).limit(bytes);
            uploadRgbaSubImage(width, height, upload);
        } else {
            // Do not pin an entire high-resolution model texture in the staging buffer.
            ByteBuffer temp = MemoryUtil.memAlloc(bytes);
            try {
                temp.put(0, rgba, rgba.position(), bytes);
                uploadRgbaSubImage(width, height, temp);
            } finally {
                MemoryUtil.memFree(temp);
            }
        }
    }

    private static void applyAnisotropy() {
        if (GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
            if (cachedMaxAniso < 0f) {
                cachedMaxAniso = Math.min(8f, Math.max(1f, glGetFloat(0x84FF))); // GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT
            }
            glTexParameterf(GL_TEXTURE_2D, 0x84FE, cachedMaxAniso);
        }
    }

    private static void uploadRgbaSubImage(int w, int h, ByteBuffer upload) {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, upload);
    }

    /**
     * Synchronizes a single cached decal texture against its {@link ImageSource}.
     * Returns {@code false} iff the image source has been tombstoned with {@link ImageSource.Removed}
     * and the entry has been released and should be removed from {@link #IMAGE_CACHE}.
     */
    private static ResourceLocation decalLocation(String id) {
        // TextureManager keys must stay distinct even for IDs such as a:b and a_b.
        String path = id.matches("[a-z0-9_.-]+") ? "dynamic/decal_" + id
                : "dynamic/encoded_" + java.util.HexFormat.of().formatHex(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return ResourceLocation.fromNamespaceAndPath("hexie", path);
    }

    private static boolean syncImageEntry(String id, ImageSource src, CachedImage entry,
                                          TextureManager tm, long curFrame) {
        if (entry.source != src) {
            entry.source = src;
            entry.revision = Long.MIN_VALUE;
        }
        var res = src.tryAcquire(entry.revision, CAPS);
        if (res instanceof ImageSource.PixelLease lease) {
            try {
                int w = lease.width();
                int h = lease.height();
                Object pixels = src.immutablePixels();
                if (pixels != null && pixels == entry.immutablePixels && entry.texture != null
                        && entry.width == w && entry.height == h) {
                    entry.revision = lease.revision();
                    entry.lastUpdateFrame = curFrame;
                    return true;
                }
                entry.immutablePixels = null;
                ByteBuffer upload = copyLeaseToUploadScratch(lease);
                long nowNs = System.nanoTime();
                boolean isDynamic = src instanceof PixelImageSource pis && pis.isDynamicSurface();
                boolean fresh = entry.texture == null || entry.location == null || entry.width != w || entry.height != h;
                int levels = isDynamic ? 0 : Math.min(5, 31 - Integer.numberOfLeadingZeros(Math.min(w, h)));
                if (fresh && (entry.texture != null || entry.location != null)) releaseCachedImage(entry, tm);
                var texture = fresh ? new DecalTexture() : entry.texture;
                try (var ignored = new TextureUploadState()) {
                    if (fresh) TextureUtil.prepareImage(texture.getId(), w, h);
                    texture.bind();
                    uploadRgbaSubImage(w, h, upload);
                    if (fresh || entry.dynamicSurface != isDynamic) texture.configure(levels, isDynamic);
                    if (levels > 0) glGenerateMipmap(GL_TEXTURE_2D);
                    if (fresh) {
                        ResourceLocation location = decalLocation(id);
                        tm.register(location, texture);
                        entry.location = location;
                        entry.texture = texture;
                        entry.width = w;
                        entry.height = h;
                        FullInstancedGeometry.invalidateTexture(location);
                        dynamicTextureRevision++;
                    }
                    entry.mipLevels = levels;
                    entry.dynamicSurface = isDynamic;
                    entry.source = src;
                    entry.revision = lease.revision();
                    entry.lastUpdateFrame = curFrame;
                    entry.lastUpdateNanos = nowNs;
                    entry.immutablePixels = pixels;
                } finally {
                    if (fresh && entry.texture != texture) texture.close();
                }
            } finally {
                lease.release().run();
            }
            return true;
        } else if (res instanceof ImageSource.Removed) {
            releaseCachedImage(entry, tm);
            return false;
        } else if (res instanceof ImageSource.GlTextureLease glLease) {
            glLease.release().run();
        }
        return true;
    }

    static boolean refreshDynamicDecals(String[] decalMaterials, Pass pass) {
        if (decalMaterials == null || decalMaterials.length == 0) return false;
        long before = dynamicTextureRevision;
        for (int i = 0; i < decalMaterials.length; i++) {
            resolveTexture(decalMaterials[i], pass);
        }
        return dynamicTextureRevision != before;
    }

    /** Removing the final section stops all draw passes. Drain their references here
     * while keeping reusable shaders, atlas textures and ordinary model uploads. */
    static void releaseEmptyScene() {
        if (GROUP_BUCKET_CACHE.isEmpty()) return;
        FullInstancedGeometry.clearScene();
        IrisInstancedGeometry.clearScene();
        for (var group : GROUP_BUCKET_CACHE.values()) retireGroup(group);
        RELIGHT_DATA.clear();
        UNIFORM_DRAWS.clear();
        resetSceneBuckets();
    }

    private static void resetSceneBuckets() {
        GROUP_BUCKET_CACHE.clear();
        SOLID_ENTRIES.clear();
        CUTOUT_ENTRIES.clear();
        TRANSLUCENT_ENTRIES.clear();
        expectedLayout = null;
        VANILLA_SOLID_ENTRIES.clear();
        VANILLA_CUTOUT_ENTRIES.clear();
        VANILLA_TRANSLUCENT_ENTRIES.clear();
        bucketSectionsVersion = Long.MIN_VALUE;
        bucketChangeSeq = -1L;
        bucketClearGen = Long.MIN_VALUE;
        flatBucketsVersion = Long.MIN_VALUE;
        vanillaBucketsVersion = Long.MIN_VALUE;
        VANILLA_LIGHT_CACHE.clear();
        vanillaLightCacheFrame = Long.MIN_VALUE;
        lastVanillaTier = null;
        lastVanillaPack = null;
    }

    static void dispose() {
        ForwardLight.invalidatePrograms();
        IrisInstancedGeometry.dispose();
        FullInstancedGeometry.dispose();
        GeometryProgram.dispose();
        if (vao != 0) glDeleteVertexArrays(vao);
        TEMPORARY_USERS.clear();
        SHARED_GPU_MESHES.clear();
        RESIDENT_GPU_BY_CONTENT.clear();
        residentGpuBytes = 0L;
        GPU_PREWARM_QUEUE.clear();
        if (fullArena != null) { fullArena.dispose(); fullArena = null; }
        fullArenaBoundGen = -1;
        if (fullIndexArena != null) { fullIndexArena.dispose(); fullIndexArena = null; }
        fullIndexBoundGen = -1;
        seqIndexScratch = new int[0];
        if (fullInstanceRing != null) { fullInstanceRing.dispose(); fullInstanceRing = null; }
        if (fullStyleRing != null) { fullStyleRing.dispose(); fullStyleRing = null; }
        if (fullIndirectRing != null) { fullIndirectRing.dispose(); fullIndirectRing = null; }
        styleBindingEnabled = false;
        clearVanillaBatches();
        if (sharedQuadIbo != null) { sharedQuadIbo.dispose(); sharedQuadIbo = null; }
        if (vanillaIndirectRing != null) { vanillaIndirectRing.dispose(); vanillaIndirectRing = null; }
        resetSceneBuckets();
        cachedWhiteBlockUv = null;
        cachedWindowGlassAtlasBounds = null;
        vao = 0;
        vertexScratch = new float[0];
        atlasSides = new byte[0];
        atlasWidth = atlasHeight = 0;
        posNormScratch = new float[0];
        lightPatchScratch = new int[0];
        var tm = Minecraft.getInstance() != null ? Minecraft.getInstance().getTextureManager() : null;
        for (var c : IMAGE_CACHE.values()) {
            releaseCachedImage(c, tm);
        }
        IMAGE_CACHE.clear();
        for (var c : IDLE_DECALS.values()) releaseCachedImage(c, tm);
        IDLE_DECALS.clear();
        idleDecalBytes = 0L;
        IMAGE_ID_SCRATCH.clear();
        if (imageUploadScratch != null) {
            MemoryUtil.memFree(imageUploadScratch);
            imageUploadScratch = null;
        }
        cachedMaxAniso = -1f;
        lastImagePumpFrame = Long.MIN_VALUE;
        STATIC_LOCATIONS.clear();
        DRAW_RANGES.clear();
        BakedPaintTextureCache.disposeAll();
    }

    /** Incrementally syncs per-group pass buckets (O(changed groups) instead of rebuilding all 99k+ entries!). */
    static Map<Long, GroupBucketCache> groupBucketsView(RendererBackend.Snapshot scene) {
        ensurePassBuckets(scene);
        return GROUP_BUCKET_CACHE;
    }

    private static void ensurePassBuckets(RendererBackend.Snapshot scene) {
        var eng = engine();
        long ver = eng.sectionsVersion();
        if (bucketSectionsVersion == ver) return;
        bucketSectionsVersion = ver;
        var sections = scene.sections();
        long curClearGen = eng.clearGeneration();

        bucketChangedScratch.clear();
        long nextSeq = eng.copyChangedGroupsSince(bucketChangeSeq, bucketClearGen, bucketChangedScratch);
        if (nextSeq >= 0L) {
            bucketChangeSeq = nextSeq;
            var it = bucketChangedScratch.iterator();
            while (it.hasNext()) {
                Long boxedGroup = Long.valueOf(it.nextLong());
                var section = sections.get(boxedGroup);
                if (section == null) {
                    retireGroup(GROUP_BUCKET_CACHE.remove(boxedGroup));
                } else {
                    GroupBucketCache cached = GROUP_BUCKET_CACHE.get(boxedGroup);
                    if (cached == null || cached.section != section) {
                        replaceGroup(boxedGroup, section);
                    }
                }
            }
        } else {
            bucketClearGen = curClearGen;
            bucketChangeSeq = eng.currentChangeLogSeq();
            if (!GROUP_BUCKET_CACHE.isEmpty()) {
                GROUP_BUCKET_CACHE.values().removeIf(group -> {
                    if (sections.containsKey(group.boxedGroupId)) return false;
                    retireGroup(group);
                    return true;
                });
            }
            for (var entry : sections.entrySet()) {
                Long boxedGroup = entry.getKey();
                var section = entry.getValue();
                GroupBucketCache cached = GROUP_BUCKET_CACHE.get(boxedGroup);
                if (cached == null || cached.section != section) {
                    replaceGroup(boxedGroup, section);
                }
            }
        }

        expectedLayout = null;
    }

    private static void replaceGroup(Long key, RendererBackend.Section section) {
        GroupBucketCache next = buildGroupBucket(key, section);
        // Retain first. An edit can reuse a previous model with a different local pose.
        countTemporary(section.compiled(), 1);
        for (var instance : section.sharedInstances()) countTemporary(instance.mesh(), 1);
        retireGroup(GROUP_BUCKET_CACHE.put(key, next));
    }

    private static void retireGroup(GroupBucketCache old) {
        if (old == null) return;
        if (old.vanilla != null) old.vanilla.release();
        releaseBatches(old.solid);
        releaseBatches(old.cutout);
        releaseBatches(old.translucent);
        var section = old.section;
        countTemporary(section.compiled(), -1);
        for (var instance : section.sharedInstances()) countTemporary(instance.mesh(), -1);
        if (section.sharedInstances().isEmpty() && (section.compiled() == null || section.compiled().isEmpty())) {
            IrisInstancedGeometry.releaseRaw(section);
        }
    }

    private static void releaseBatches(PassEntry[] entries) {
        for (PassEntry entry : entries) {
            if (entry.batch != null) entry.batch.release();
        }
    }

    private static void countTemporary(CompiledMesh mesh, int delta) {
        if (mesh == null || mesh.diskCacheable()) return;
        int users = TEMPORARY_USERS.getOrDefault(mesh, 0) + delta;
        if (users > 0) {
            TEMPORARY_USERS.put(mesh, users);
            return;
        }
        TEMPORARY_USERS.remove(mesh);
        var ranges = SHARED_GPU_MESHES.remove(mesh);
        if (ranges != null) {
            for (var range : ranges.values()) {
                if (range.vboFirst < 0 || range.temporaryKey == null || --range.references > 0) continue;
                RESIDENT_GPU_BY_CONTENT.remove(range.temporaryKey, range);
                fullArena.free(range.vboFirst, range.vboCap);
                fullIndexArena.free(range.iboFirst, range.iboCap);
                residentGpuBytes -= (long) range.vboCap * FLOATS_PER_VERTEX * Float.BYTES
                        + (long) range.iboCap * Integer.BYTES;
            }
        }
        IrisInstancedGeometry.releaseTemporary(mesh);
    }

    // Resolve paint addresses once per model, even when thousands of instances share it.
    private static RendererBackend.Submesh[] drawRanges(CompiledMesh model, InstanceStyle style) {
        boolean plain = style == InstanceStyle.DEFAULT || style.isDefault();
        if (plain) {
            var cached = DRAW_RANGES.get(model);
            if (cached != null) return cached;
        }
        var source = model.submeshes();
        var ranges = new RendererBackend.Submesh[source.size()];
        for (int i = 0; i < ranges.length; i++) {
            var sub = source.get(i);
            ranges[i] = new RendererBackend.Submesh(sub.materialId(), sub.start(), sub.end(),
                    sub.argb(), sub.translucent() || style.isTranslucentTint(), style);
        }
        if (plain) DRAW_RANGES.put(model, ranges);
        return ranges;
    }

    private static GroupBucketCache buildGroupBucket(Long boxedGroup, RendererBackend.Section section) {
        var ranges = new GroupRanges(boxedGroup, section);
        if (section.sharedInstances().isEmpty()) {
            var compiled = section.compiled();
            if (compiled != null && (compiled.isEmpty() || compiled.triangles().size() != section.triangles().size())) {
                compiled = null;
            }
            for (var mesh : section.submeshes()) ranges.add(mesh, compiled, Pose.IDENTITY);
        } else {
            for (var part : section.sharedInstances()) {
                for (var mesh : drawRanges(part.mesh(), part.style())) ranges.add(mesh, part.mesh(), part.localPose());
                ranges.triangleBase += part.mesh().triangles().size();
            }
        }
        return new GroupBucketCache(boxedGroup, section, array(ranges.solid), array(ranges.cutout), array(ranges.translucent));
    }

    private static PassEntry[] array(List<PassEntry> entries) {
        return entries == null ? null : entries.toArray(PassEntry[]::new);
    }

    private static final class GroupRanges {
        private final long group;
        private final RendererBackend.Section section;
        private int triangleBase;
        private List<PassEntry> solid, cutout, translucent;

        GroupRanges(long group, RendererBackend.Section section) {
            this.group = group;
            this.section = section;
        }

        void add(RendererBackend.Submesh mesh, CompiledMesh compiled, Pose local) {
            if (mesh.start() >= mesh.end()) return;
            var part = new PassEntry(group, section, mesh, compiled, local, triangleBase);
            switch (layer(mesh, false)) {
                case TRANSLUCENT -> translucent = append(translucent, part);
                case CUTOUT -> cutout = append(cutout, part);
                default -> solid = append(solid, part);
            }
        }

        private static List<PassEntry> append(List<PassEntry> entries, PassEntry part) {
            if (entries == null) entries = new ArrayList<>(4);
            entries.add(part);
            return entries;
        }
    }

    private static void ensureFlatEntries() {
        if (flatBucketsVersion == bucketSectionsVersion) return;
        flatBucketsVersion = bucketSectionsVersion;
        SOLID_ENTRIES.clear();
        CUTOUT_ENTRIES.clear();
        TRANSLUCENT_ENTRIES.clear();
        for (var gc : GROUP_BUCKET_CACHE.values()) {
            for (int i = 0; i < gc.solid.length; i++) SOLID_ENTRIES.add(gc.solid[i]);
            for (int i = 0; i < gc.cutout.length; i++) CUTOUT_ENTRIES.add(gc.cutout[i]);
            for (int i = 0; i < gc.translucent.length; i++) TRANSLUCENT_ENTRIES.add(gc.translucent[i]);
        }
        sortStickers(TRANSLUCENT_ENTRIES);
    }

    static void sortStickers(List<PassEntry> entries) {
        // The list belongs to the section cache. Preserve non-image order and skip already sorted lists.
        sortLayers(entries, e -> e.stickerLayer);
    }

    private static <T> void sortLayers(List<T> entries, java.util.function.ToLongFunction<T> layer) {
        long previous = Long.MIN_VALUE;
        for (int i = 0; i < entries.size(); i++) {
            long next = layer.applyAsLong(entries.get(i));
            if (next < previous) {
                entries.sort(Comparator.comparingLong(layer));
                return;
            }
            previous = next;
        }
    }

    // The general pass has already resolved each range, layer, style and local transform.
    // Only group by material for multi-instance sections that actually use the vanilla path.
    private static VanillaPassEntry[] separateRanges(List<PassEntry> source) {
        var result = new VanillaPassEntry[source.size()];
        for (int i = 0; i < result.length; i++) result[i] = new VanillaPassEntry(source.get(i), null);
        return result;
    }

    private static VanillaPassEntry[] vanillaRanges(PassEntry[] source) {
        if (source.length == 0) return EMPTY_VANILLA_ENTRIES;
        if (source[0].section.sharedInstances().size() <= 1) return separateRanges(Arrays.asList(source));
        Map<String, List<PassEntry>> byMaterial = new LinkedHashMap<>();
        for (var p : source) byMaterial.computeIfAbsent(p.mesh.material(), k -> new ArrayList<>()).add(p);
        var result = new VanillaPassEntry[byMaterial.size()];
        int i = 0;
        for (var parts : byMaterial.values()) result[i++] = new VanillaPassEntry(parts.getFirst(), parts);
        return result;
    }

    private static void ensureVanillaBuckets() {
        if (vanillaBucketsVersion == bucketSectionsVersion) return;
        vanillaBucketsVersion = bucketSectionsVersion;
        VANILLA_SOLID_ENTRIES.clear();
        VANILLA_CUTOUT_ENTRIES.clear();
        VANILLA_TRANSLUCENT_ENTRIES.clear();
        for (var group : GROUP_BUCKET_CACHE.values()) {
            var vc = group.vanilla();
            Collections.addAll(VANILLA_SOLID_ENTRIES, vc.solid);
            Collections.addAll(VANILLA_CUTOUT_ENTRIES, vc.cutout);
            Collections.addAll(VANILLA_TRANSLUCENT_ENTRIES, vc.translucent);
        }
        sortLayers(VANILLA_TRANSLUCENT_ENTRIES, e -> e.first.stickerLayer);
    }

    private static boolean hasAnyTranslucentGroupTint(RendererBackend.Snapshot scene) {
        if (!scene.hasGroupStyles()) return false;
        for (var st : scene.groupStyles().values()) {
            if (st.isTranslucentTint()) return true;
        }
        return false;
    }

    private static List<PassEntry> entriesForPass(Pass pass, RendererBackend.Snapshot scene, boolean anyTranslucentTint) {
        ensureFlatEntries();
        if (pass == Pass.TRANSLUCENT && anyTranslucentTint) {
            var combined = new ArrayList<PassEntry>(TRANSLUCENT_ENTRIES.size() + 16);
            combined.addAll(TRANSLUCENT_ENTRIES);
            for (var e : scene.groupStyles().entrySet()) {
                if (!e.getValue().isTranslucentTint()) continue;
                GroupBucketCache gc = GROUP_BUCKET_CACHE.get(e.getKey());
                if (gc == null) continue;
                for (int i = 0; i < gc.solid.length; i++) combined.add(gc.solid[i]);
                for (int i = 0; i < gc.cutout.length; i++) combined.add(gc.cutout[i]);
            }
            return combined;
        }
        return switch (pass) {
            case SOLID, SHADOW_SOLID -> SOLID_ENTRIES;
            case CUTOUT, SHADOW_CUTOUT -> CUTOUT_ENTRIES;
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> TRANSLUCENT_ENTRIES;
        };
    }

    private static List<VanillaPassEntry> vanillaEntriesForOnlyGroups(Pass pass, RendererBackend.Snapshot scene,
                                                                      Set<Long> onlyGroups, boolean anyTranslucentTint) {
        List<VanillaPassEntry> out = new ArrayList<>(onlyGroups.size() * 2);
        boolean includeOpaqueForTint = pass == Pass.TRANSLUCENT && anyTranslucentTint;
        for (Long id : onlyGroups) {
            var group = GROUP_BUCKET_CACHE.get(id);
            if (group == null) continue;
            var vc = group.vanilla();
            Collections.addAll(out, switch (pass) {
                case SOLID, SHADOW_SOLID -> vc.solid;
                case CUTOUT, SHADOW_CUTOUT -> vc.cutout;
                case TRANSLUCENT, SHADOW_TRANSLUCENT -> vc.translucent;
            });
            if (includeOpaqueForTint && scene.groupStyle(id).isTranslucentTint()) {
                Collections.addAll(out, vc.solid);
                Collections.addAll(out, vc.cutout);
            }
        }
        if (pass == Pass.TRANSLUCENT) sortLayers(out, e -> e.first.stickerLayer);
        return out;
    }

    private static List<VanillaPassEntry> vanillaEntriesForPass(Pass pass, RendererBackend.Snapshot scene,
                                                               boolean anyTranslucentTint) {
        ensureVanillaBuckets();
        if (pass == Pass.TRANSLUCENT && anyTranslucentTint) {
            var combined = new ArrayList<VanillaPassEntry>(VANILLA_TRANSLUCENT_ENTRIES.size() + 16);
            combined.addAll(VANILLA_TRANSLUCENT_ENTRIES);
            appendTranslucentTintedVanillaEntries(VANILLA_SOLID_ENTRIES, scene, combined);
            appendTranslucentTintedVanillaEntries(VANILLA_CUTOUT_ENTRIES, scene, combined);
            return combined;
        }
        return switch (pass) {
            case SOLID, SHADOW_SOLID -> VANILLA_SOLID_ENTRIES;
            case CUTOUT, SHADOW_CUTOUT -> VANILLA_CUTOUT_ENTRIES;
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> VANILLA_TRANSLUCENT_ENTRIES;
        };
    }

    private static void appendTranslucentTintedVanillaEntries(List<VanillaPassEntry> src,
                                                              RendererBackend.Snapshot scene,
                                                              List<VanillaPassEntry> out) {
        for (int i = 0, sz = src.size(); i < sz; i++) {
            VanillaPassEntry vpe = src.get(i);
            if (scene.groupStyle(vpe.group).isTranslucentTint()) {
                out.add(vpe);
            }
        }
    }

    static boolean isParametricWindowMaterial(String material) {
        return "hexie:window_frame".equals(material) || "hexie:window_glass".equals(material);
    }

    static boolean isParametricWindowGlass(String material) {
        return "hexie:window_glass".equals(material);
    }

    /** Returns {u0, u1, vMid} for {@code hexie:block/window_glass_alpha} in the block atlas, or null if absent. */
    static float[] windowGlassAlphaAtlasBounds() {
        float[] b = cachedWindowGlassAtlasBounds;
        if (b != null) return b;
        try {
            var mc = Minecraft.getInstance();
            if (mc != null) {
                var atlas = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS);
                var sprite = atlas.apply(WINDOW_GLASS_ALPHA_SPRITE);
                var missing = atlas.apply(net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
                if (sprite != null && sprite != missing) {
                    b = new float[]{sprite.getU0(), sprite.getU1(), (sprite.getV0() + sprite.getV1()) * 0.5f};
                    cachedWindowGlassAtlasBounds = b;
                    return b;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Maps linear alpha [0..1] into the 256x16 ramp sprite (with 8px clamp guard bands at both ends). */
    static float windowGlassAlphaU(float[] bounds, float alpha01) {
        float t = (8.5f + Math.clamp(alpha01, 0f, 1f) * 239f) / 256f;
        return bounds[0] + (bounds[1] - bounds[0]) * t;
    }

    static float[] whiteBlockSpriteUv() {
        float[] uv = cachedWhiteBlockUv;
        if (uv != null) return uv;
        try {
            var mc = Minecraft.getInstance();
            if (mc != null) {
                var sprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(WHITE_BLOCK_SPRITE);
                if (sprite != null) {
                    uv = new float[]{
                            (sprite.getU0() + sprite.getU1()) * 0.5f,
                            (sprite.getV0() + sprite.getV1()) * 0.5f
                    };
                    cachedWhiteBlockUv = uv;
                    return uv;
                }
            }
        } catch (Throwable ignored) {}
        return new float[]{0.5f, 0.5f};
    }

    private static ResourceLocation staticTexture(String material) {
        int end = material.endsWith(":cutout") ? material.length() - ":cutout".length() : material.length();
        ResourceLocation location = ResourceLocation.tryParse(material.substring("tex:".length(), end));
        if (location != null && location.getNamespace().equals("hexie")
                && location.getPath().startsWith("baked_paint/")) {
            BakedPaintTextureCache.ensurePlaceholder(location);
        }
        return location;
    }

    static ResourceLocation resolveTexture(String material, Pass layer) {
        if (material.startsWith("decal:")) {
            String id = material.substring("decal:".length());
            var eng = engine();
            var srcOpt = eng.imageSource(id);
            if (srcOpt.isPresent()) {
                Minecraft mc = Minecraft.getInstance();
                TextureManager tm = mc != null ? mc.getTextureManager() : null;
                if (tm != null) {
                    var entry = IMAGE_CACHE.computeIfAbsent(id, StandardGeometry::attachImage);
                    if (!syncImageEntry(id, srcOpt.get(), entry, tm, eng.route().frameId())) {
                        IMAGE_CACHE.remove(id, entry);
                    } else if (entry.location != null) {
                        return entry.location;
                    }
                }
            } else {
                Minecraft mc = Minecraft.getInstance();
                detachImage(id, mc != null ? mc.getTextureManager() : null);
            }
        }
        if (material.equals("atlas:blocks") || material.startsWith("atlas:blocks:") || isParametricWindowMaterial(material)) {
            return InventoryMenu.BLOCK_ATLAS;
        }
        if (material.startsWith("tex:")) {
            ResourceLocation parsed = STATIC_LOCATIONS.computeIfAbsent(material, StandardGeometry::staticTexture);
            if (parsed != null) return parsed;
        }
        return layer == Pass.CUTOUT || layer == Pass.SHADOW_CUTOUT ? GRATE : WHITE;
    }

    static void expect(Object view, boolean shadow, boolean transparent) {
        var scene = engine().snapshot();
        if (scene == null || scene.sections().isEmpty()) return;
        ensurePassBuckets(scene);
        var ownership = engine().ownership();
        if (!ownership.hasExternalAssignments()) {
            var world = scene.world();
            // WorldPoseTable alternates two buffers. Their object identity says nothing about
            // which groups are still attached after a skipped view or another simulation tick.
            Object layout = world instanceof WorldPoseTable table ? table.layoutKey() : world;
            if (layout != expectedLayout) {
                int opaque = 0, translucent = 0;
                for (var group : GROUP_BUCKET_CACHE.values()) {
                    if (!world.containsKey(group.boxedGroupId)) continue;
                    opaque += group.solid.length + group.cutout.length;
                    translucent += group.translucent.length;
                }
                lastExpectOpaqueCount = opaque;
                lastExpectTransCount = translucent;
                expectedLayout = layout;
            }
            int count = lastExpectOpaqueCount + (transparent ? lastExpectTransCount : 0);
            if (!shadow && !transparent && hasAnyTranslucentGroupTint(scene)) {
                for (var e : scene.groupStyles().entrySet()) {
                    if (!e.getValue().isTranslucentTint() || !world.containsKey(e.getKey())) continue;
                    GroupBucketCache gc = GROUP_BUCKET_CACHE.get(e.getKey());
                    if (gc != null) count -= (gc.solid.length + gc.cutout.length);
                }
            }
            if (hasDemoLamps(scene)) count++;
            ownership.recordFastHexieExpected(count);
            return;
        }
        ensureFlatEntries();
        var world = scene.world();
        boolean routeTint = !shadow && hasAnyTranslucentGroupTint(scene);
        assignBucket(ownership, view, shadow ? Pass.SHADOW_SOLID : Pass.SOLID, SOLID_ENTRIES, world, scene, routeTint, transparent);
        assignBucket(ownership, view, shadow ? Pass.SHADOW_CUTOUT : Pass.CUTOUT, CUTOUT_ENTRIES, world, scene, routeTint, transparent);
        if (transparent) {
            assignBucket(ownership, view, shadow ? Pass.SHADOW_TRANSLUCENT : Pass.TRANSLUCENT, TRANSLUCENT_ENTRIES, world, scene, false, true);
        }
        if (hasDemoLamps(scene))
            ownership.assignDefault(new Key(view, shadow ? Pass.SHADOW_SOLID : Pass.SOLID, 0, "lamp markers"), Owner.HEXIE);
    }

    private static void assignBucket(ViewPassOwnership ownership, Object view, Pass pass,
                                     List<PassEntry> entries, Map<Long, Pose> world,
                                     RendererBackend.Snapshot scene, boolean routeTintToTranslucent,
                                     boolean transparent) {
        for (int i = 0, sz = entries.size(); i < sz; i++) {
            var pe = entries.get(i);
            if (!world.containsKey(pe.group)) continue;
            Pass targetPass = pass;
            if (routeTintToTranslucent && scene.groupStyle(pe.group).isTranslucentTint()) {
                if (!transparent) continue;
                targetPass = Pass.TRANSLUCENT;
            }
            ownership.assignDefault(pe.key(view, targetPass), Owner.HEXIE);
        }
    }

    private static boolean hasDemoLamps(RendererBackend.Snapshot scene) {
        if (ClientRenderState.demo == null || !ClientRenderState.demo.isActive()) return false;
        for (var l : scene.frame().lights()) {
            if (l.ownerGroup() == 0L || l.ownerGroup() == 1L) return true;
        }
        return false;
    }

    private static boolean isTranslucent(RendererBackend.Submesh mesh) {
        return mesh.translucent() || mesh.material().equals("translucent") || mesh.material().endsWith(":translucent");
    }

    private static Pass layer(RendererBackend.Submesh mesh, boolean shadow) {
        if (isTranslucent(mesh)) return shadow ? Pass.SHADOW_TRANSLUCENT : Pass.TRANSLUCENT;
        if (mesh.material().equals("cutout") || mesh.material().endsWith(":cutout"))
            return shadow ? Pass.SHADOW_CUTOUT : Pass.CUTOUT;
        return shadow ? Pass.SHADOW_SOLID : Pass.SOLID;
    }

    static void draw(Object view, Pass pass, Camera camera, Matrix4f modelView, Matrix4f projection, WorldLightVolume volume) {
        var eng = engine();
        long curFrame = eng.route().frameId();
        if (lastImagePumpFrame != curFrame) {
            lastImagePumpFrame = curFrame;
            pumpImageUpdates(eng);
        }
        var scene = eng.snapshot();
        if (scene == null || scene.sections().isEmpty()) return;
        long start = System.nanoTime();
        try {
            ensurePassBuckets(scene);
            boolean shadow = pass.name().startsWith("SHADOW_");
            var tier = eng.route().tier();
            if (!shadow && tier == RenderSettings.Tier.FULL && ensureForwardProgram()) {
                drawPerPixel(view, pass, scene, camera, modelView, projection, volume);
            } else if (tier == RenderSettings.Tier.IRIS && GL.getCapabilities().OpenGL43) {
                Matrix4f activeProj = projection != null ? projection : RenderSystem.getProjectionMatrix();
                boolean hasFrustum = extractFrustumPlanes(activeProj, modelView, FRUSTUM_PLANES);
                IRIS_DEFORMED_FALLBACK.clear();
                if (!IrisInstancedGeometry.draw(pass, scene, camera, modelView, projection, volume,
                        GROUP_BUCKET_CACHE, FRUSTUM_PLANES, hasFrustum, IRIS_DEFORMED_FALLBACK)) {
                    drawVanilla(view, pass, scene, camera, modelView, projection, null);
                } else if (!IRIS_DEFORMED_FALLBACK.isEmpty()) {
                    drawVanilla(view, pass, scene, camera, modelView, projection, IRIS_DEFORMED_FALLBACK);
                    IRIS_DEFORMED_FALLBACK.clear();
                }
            } else {
                drawVanilla(view, pass, scene, camera, modelView, projection, null);
            }
            if ((pass == Pass.SOLID || pass == Pass.SHADOW_SOLID) && hasDemoLamps(scene)) {
                var pos = camera.getPosition();
                drawDemoLamps(view, pass, scene, new Vec(pos.x, pos.y, pos.z), modelView);
            }
        } finally {
            ClientRenderState.timings.geomDrawNs += System.nanoTime() - start;
        }
    }

    /** Prewarm shader binaries without allocating the shared GPU arenas. */
    static void prewarmForwardProgram() {
        if (GL.getCapabilities().OpenGL45) GeometryProgram.prewarm();
    }

    static boolean ensureForwardProgram() {
        if (!GeometryProgram.ready(ForwardLight.isActive())) return false;
        if (vao != 0) return true;
        int array = glCreateVertexArrays();
        // Binding 0: per-vertex attributes from unified PooledMeshArena
        setupAttrib(array, 0, 3, 0, 0);
        setupAttrib(array, 1, 3, 3 * Float.BYTES, 0);
        setupAttrib(array, 2, 2, 6 * Float.BYTES, 0);
        setupAttrib(array, 3, 4, 8 * Float.BYTES, 0);
        setupAttrib(array, 4, 2, 12 * Float.BYTES, 0);
        // Binding 1: per-instance 48B 3x4 affine transform (divisor = 1, core GL 4.5, zero per-draw uniforms!)
        setupAttrib(array, 5, 4, 0, 1);
        setupAttrib(array, 6, 4, 4 * Float.BYTES, 1);
        setupAttrib(array, 7, 4, 8 * Float.BYTES, 1);
        glVertexArrayBindingDivisor(array, 1, 1);
        // Binding 2: optional per-instance 64B InstanceStyle (4 x vec4, loc 8..11, divisor = 1; disabled by default)
        setupStyleAttribFormat(array, 8, 4, 0, 2);
        setupStyleAttribFormat(array, 9, 4, 4 * Float.BYTES, 2);
        setupStyleAttribFormat(array, 10, 4, 8 * Float.BYTES, 2);
        setupStyleAttribFormat(array, 11, 4, 12 * Float.BYTES, 2);
        glVertexArrayBindingDivisor(array, 2, 1);
        styleBindingEnabled = false;

        vao = array;
        if (fullArena == null) {
            fullArena = new PooledMeshArena(FLOATS_PER_VERTEX * Float.BYTES, 262144, true);
            fullArenaBoundGen = -1;
        }
        if (fullIndexArena == null) {
            fullIndexArena = new PooledMeshArena(Integer.BYTES, 524288, true);
            fullIndexBoundGen = -1;
        }
        if (fullInstanceRing == null) fullInstanceRing = new PooledMeshArena.StreamingRingBuffer(true);
        if (fullIndirectRing == null) fullIndirectRing = new PooledMeshArena.StreamingRingBuffer(true);
        return true;
    }

    private static void setupAttrib(int array, int loc, int size, int offset, int binding) {
        glEnableVertexArrayAttrib(array, loc);
        glVertexArrayAttribFormat(array, loc, size, GL_FLOAT, false, offset);
        glVertexArrayAttribBinding(array, loc, binding);
    }

    private static void setupStyleAttribFormat(int array, int loc, int size, int offset, int binding) {
        glVertexArrayAttribFormat(array, loc, size, GL_FLOAT, false, offset);
        glVertexArrayAttribBinding(array, loc, binding);
    }

    static void bindStyleBuffer(int bufferId, long offset) {
        if (vao == 0) return;
        glVertexArrayVertexBuffer(vao, 2, bufferId, offset, STYLE_BYTES);
        if (!styleBindingEnabled) {
            glEnableVertexArrayAttrib(vao, 8);
            glEnableVertexArrayAttrib(vao, 9);
            glEnableVertexArrayAttrib(vao, 10);
            glEnableVertexArrayAttrib(vao, 11);
            styleBindingEnabled = true;
        }
    }

    static void disableStyleBinding() {
        if (vao == 0) return;
        if (styleBindingEnabled) {
            glDisableVertexArrayAttrib(vao, 8);
            glDisableVertexArrayAttrib(vao, 9);
            glDisableVertexArrayAttrib(vao, 10);
            glDisableVertexArrayAttrib(vao, 11);
            glVertexArrayVertexBuffer(vao, 2, 0, 0L, STYLE_BYTES);
            styleBindingEnabled = false;
        }
    }

    static SharedGpuMesh getOrUploadSharedGpuMesh(CompiledMesh compiled, RendererBackend.Submesh mesh, float defaultSky) {
        Map<Integer, SharedGpuMesh> byStart = SHARED_GPU_MESHES.computeIfAbsent(compiled, k -> new HashMap<>(4));
        SharedGpuMesh existing = byStart.get(mesh.start());
        if (existing != null) return existing;

        var key = IndexedLodMesh.persistentUploadKey(compiled, mesh.start(), mesh.end(), uvMode(mesh.material()));
        if (key != null) {
            SharedGpuMesh resident = RESIDENT_GPU_BY_CONTENT.get(key);
            if (resident != null) {
                byStart.put(mesh.start(), resident);
                return resident;
            }
        }
        IndexedLodMesh built = IndexedLodMesh.getOrBuild(compiled, mesh.start(), mesh.end());
        return uploadIndexedSharedGpuMesh(compiled, mesh.start(), mesh.material(), built);
    }

    private static float[] scratchVertices(int needed) {
        if (vertexScratch.length < needed) {
            vertexScratch = new float[Math.max(needed, Math.max(4096, vertexScratch.length * 2))];
        }
        return vertexScratch;
    }

    private static boolean atlasReady() {
        if (atlasWidth <= 0 || atlasHeight <= 0) {
            // The missing sprite always belongs to the block atlas, including with resource packs.
            var mc = Minecraft.getInstance();
            if (mc == null) return false;
            var sp = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(
                    net.minecraft.client.renderer.texture.MissingTextureAtlasSprite.getLocation());
            if (sp == null || sp.getU1() <= sp.getU0() || sp.getV1() <= sp.getV0()) return false;
            atlasWidth = Math.round(sp.contents().width() / (sp.getU1() - sp.getU0()));
            atlasHeight = Math.round(sp.contents().height() / (sp.getV1() - sp.getV0()));
        }
        return atlasWidth > 0 && atlasHeight > 0;
    }

    private static float[] atlasVertices(IndexedLodMesh mesh) {
        return atlasReady() ? insetAtlasEdges(mesh, atlasWidth, atlasHeight) : mesh.vertices;
    }

    // On a shared edge, rasterization can round the interpolated UV into the adjacent sprite.
    // Move exact texel boundaries inward only at local UV extrema. Never change the indexed
    // source (also used by the disk cache), interior vertices, or constant-coordinate samples.
    // Render-thread staging only. The returned array is reused on the next upload.
    static float[] insetAtlasEdges(IndexedLodMesh mesh, int width, int height) {
        int n = mesh.vertexCount;
        float du = 1f / (256f * width), dv = 1f / (256f * height);
        if (atlasSides.length < n) atlasSides = new byte[Math.max(n, atlasSides.length * 2)];
        else Arrays.fill(atlasSides, 0, n, (byte) 0);
        float[] src = mesh.vertices;
        int[] idx = mesh.indices;
        for (int i = 0; i < idx.length; i += 3) {
            markEdge(src, idx[i], idx[i + 1], du, dv);
            markEdge(src, idx[i + 1], idx[i + 2], du, dv);
            markEdge(src, idx[i + 2], idx[i], du, dv);
        }
        int size = n * FLOATS_PER_VERTEX;
        float[] dst = scratchVertices(size);
        System.arraycopy(src, 0, dst, 0, size);
        for (int i = 0, off = 6; i < n; i++, off += FLOATS_PER_VERTEX) {
            int mask = atlasSides[i];
            dst[off] = insetUv(src[off], mask & 3, width, du);
            dst[off + 1] = insetUv(src[off + 1], mask >>> 2, height, dv);
        }
        return dst;
    }

    // A lower and a higher neighbor set both bits, keeping shared interior UVs fixed.
    private static void markEdge(float[] src, int a, int b, float du, float dv) {
        int ia = a * FLOATS_PER_VERTEX + 6, ib = b * FLOATS_PER_VERTEX + 6;
        int sides = edgeSide(src[ib] - src[ia], du) | (edgeSide(src[ib + 1] - src[ia + 1], dv) << 2);
        atlasSides[a] |= sides;
        // Reverse the direction of each axis for the other end of the edge.
        atlasSides[b] |= ((sides & 0b0101) << 1) | ((sides & 0b1010) >> 1);
    }

    private static int edgeSide(float span, float margin) {
        if (span == 0) return 0;
        if (Math.abs(span) <= 2 * margin) return 3; // leave sub-texel slivers intact
        return span > 0 ? 1 : 2;
    }

    private static float insetUv(float uv, int mask, int size, float margin) {
        if (mask == 0 || mask == 3 || !(uv >= 0 && uv <= 1)) return uv;
        float px = uv * size;
        if (px != (int) px || (mask == 1 ? uv >= 1 : uv <= 0)) return uv;
        return mask == 1 ? uv + margin : uv - margin;
    }

    private static int uvMode(String material) {
        return isParametricWindowMaterial(material)
                ? (isParametricWindowGlass(material) ? UV_WINDOW : UV_WHITE)
                : material != null && material.startsWith("atlas:blocks") ? UV_ATLAS : UV_ORIGINAL;
    }

    private static SharedGpuMesh uploadIndexedSharedGpuMesh(CompiledMesh compiled, int subStart, String material, IndexedLodMesh built) {
        Map<Integer, SharedGpuMesh> byStart = SHARED_GPU_MESHES.computeIfAbsent(compiled, k -> new HashMap<>(4));
        SharedGpuMesh existing = byStart.get(subStart);
        if (existing != null) return existing;

        if (built == null || built.vertexCount <= 0 || built.indices.length <= 0) {
            SharedGpuMesh empty = new SharedGpuMesh(-1, 0, -1, 0, 0, new int[0], new int[0], 0f, 0f, 0f, 0f);
            byStart.put(subStart, empty);
            return empty;
        }
        int uvMode = uvMode(material);
        var contentKey = built.uploadKey(compiled.diskCacheable(), uvMode);
        SharedGpuMesh contentHit = RESIDENT_GPU_BY_CONTENT.get(contentKey);
        if (contentHit != null) {
            if (contentHit.temporaryKey != null) contentHit.references++;
            byStart.put(subStart, contentHit);
            built.uploaded(compiled, subStart);
            return contentHit;
        }
        int vFirst = fullArena.allocate(built.vertexCount);
        if (uvMode == UV_ATLAS) {
            fullArena.uploadFloats(vFirst, atlasVertices(built), built.vertexCount * FLOATS_PER_VERTEX);
        } else if (uvMode != UV_ORIGINAL) {
            float[] glassBounds = uvMode == UV_WINDOW ? windowGlassAlphaAtlasBounds() : null;
            float[] uv = glassBounds == null ? whiteBlockSpriteUv() : null;
            int totalFloats = built.vertexCount * FLOATS_PER_VERTEX;
            float[] remapped = scratchVertices(totalFloats);
            System.arraycopy(built.vertices, 0, remapped, 0, totalFloats);
            if (glassBounds != null) {
                float gv = glassBounds[2];
                for (int o = 0; o < totalFloats; o += FLOATS_PER_VERTEX) {
                    remapped[o + 6] = windowGlassAlphaU(glassBounds, remapped[o + 11]);
                    remapped[o + 7] = gv;
                    remapped[o + 11] = 1.0f;
                }
            } else {
                float wu = uv[0], wv = uv[1];
                for (int o = 0; o < totalFloats; o += FLOATS_PER_VERTEX) {
                    remapped[o + 6] = wu;
                    remapped[o + 7] = wv;
                }
            }
            fullArena.uploadFloats(vFirst, remapped, totalFloats);
        } else {
            fullArena.uploadFloats(vFirst, built.vertices, built.vertexCount * FLOATS_PER_VERTEX);
        }
        int iFirst = fullIndexArena.allocate(built.indices.length);
        fullIndexArena.uploadInts(iFirst, built.indices, built.indices.length);
        residentGpuBytes += (long) built.vertexCount * FLOATS_PER_VERTEX * Float.BYTES
                + (long) built.indices.length * Integer.BYTES;
        SharedGpuMesh uploaded = new SharedGpuMesh(
                vFirst, built.vertexCount,
                iFirst, built.indices.length,
                built.lodCount, built.lodIndexOffset, built.lodIndexCount,
                built.centerX, built.centerY, built.centerZ, built.radius);
        if (!compiled.diskCacheable()) {
            uploaded.temporaryKey = contentKey;
            uploaded.references = 1;
        }
        RESIDENT_GPU_BY_CONTENT.put(contentKey, uploaded);
        byStart.put(subStart, uploaded);
        built.uploaded(compiled, subStart);
        return uploaded;
    }

    private static int selectLod(SharedGpuMesh sm, Pose pose, Vec eye) {
        if (sm.lodCount <= 1) return 0;
        Vec c = (pose == Pose.IDENTITY)
                ? new Vec(sm.centerX, sm.centerY, sm.centerZ)
                : pose.apply(new Vec(sm.centerX, sm.centerY, sm.centerZ));
        double dx = c.x() - eye.x(), dy = c.y() - eye.y(), dz = c.z() - eye.z();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double scaledRadius = sm.radius * (pose == Pose.IDENTITY ? 1.0 : Math.max(1.0, pose.maxAbsScale()));
        double proj = scaledRadius / Math.max(1.0, dist);
        if (sm.lodCount >= 3 && proj < 0.04) return 2;
        if (proj < 0.10) return 1;
        return 0;
    }

    private static StaticBatch buildOrGetStaticBatch(PassEntry entry, Pose pose, FullMeshWriter writer,
                                                      List<Triangle> deformation, List<Vec> normals, long tick) {
        StaticBatch batch = entry.batch;
        if (batch != null && batch.reusable(deformation, normals, tick)) return batch;

        var mesh = entry.mesh;
        float[] verts = scratchVertices((mesh.end() - mesh.start()) * 3 * FLOATS_PER_VERTEX);
        float[] whiteUv = isParametricWindowMaterial(mesh.material()) ? whiteBlockSpriteUv() : null;
        writer.write(verts, entry, pose, deformation, normals, whiteUv);
        if (batch == null) entry.batch = batch = new StaticBatch();
        batch.upload(writer, verts);
        batch.bakedDeform = deformation;
        batch.bakedDeformNormals = normals;
        batch.bakedTick = tick;
        return batch;
    }

    private static void drawPerPixel(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera,
                                     Matrix4f modelView, Matrix4f projection, WorldLightVolume volume) {
        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        var mc = Minecraft.getInstance();
        ClientLevel world = mc.level;
        float defaultSky = world != null && !world.dimensionType().hasSkyLight() ? 0f : 1f;
        long start = System.nanoTime();
        int volumeId = volume.update(world, scene, eye);
        ClientRenderState.timings.volumeNs += System.nanoTime() - start;

        Matrix4f activeProj = projection == null ? RenderSystem.getProjectionMatrix() : projection;
        boolean hasFrustum = extractFrustumPlanes(activeProj, modelView, FRUSTUM_PLANES);
        modelView.get(MAT_MV);
        activeProj.get(MAT_PROJ);
        float[] fogColor = RenderSystem.getShaderFogColor();
        float fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();
        Runnable lightmap = mc.gameRenderer.lightTexture()::turnOnLightLayer;
        var ownership = engine().ownership();
        List<PassEntry> entries = null;
        if (!ownership.hasExternalAssignments()) {
            entries = FullInstancedGeometry.drawPass(view, pass, scene, eye, defaultSky, hasFrustum, FRUSTUM_PLANES,
                    volumeId, volume.grid(), lightmap, MAT_MV, MAT_PROJ, fogStart, fogEnd, fogColor);
        }
        if (entries != null && entries.isEmpty()) return;
        boolean tinted = hasAnyTranslucentGroupTint(scene);
        if (entries == null) entries = entriesForPass(pass, scene, tinted);
        if (entries.isEmpty()) return;

        var draws = new PixelDraws(scene, pass, eye, defaultSky, hasFrustum, volume, world);
        draws.collect(view, entries, ownership, tinted);
        if (draws.commands == null) return;
        var batch = uploadDraws(draws.commands, pass, eye);
        executeFullPassDraw(pass, eye, volumeId, volume.grid(), lightmap,
                MAT_MV, MAT_PROJ, fogStart, fogEnd, fogColor, batch.ranges.size(), batch::kind, batch::draw);
    }

    /** The FULL path for dynamic, individually owned and non-instanced meshes. */
    private static final class PixelDraws {
        private final RendererBackend.Snapshot scene;
        private final Pass pass;
        private final Vec eye;
        private final float defaultSky;
        private final boolean hasFrustum;
        private final WorldLightVolume volume;
        private final ClientLevel world;
        private final TextureManager textures = Minecraft.getInstance().getTextureManager();
        private final long tick;
        private FullDrawCommands commands;
        private FullMeshWriter writer;

        PixelDraws(RendererBackend.Snapshot scene, Pass pass, Vec eye, float defaultSky, boolean hasFrustum,
                   WorldLightVolume volume, ClientLevel world) {
            this.scene = scene;
            this.pass = pass;
            this.eye = eye;
            this.defaultSky = defaultSky;
            this.hasFrustum = hasFrustum;
            this.volume = volume;
            this.world = world;
            tick = world == null ? 0 : world.getGameTime();
        }

        void collect(Object view, List<PassEntry> entries, ViewPassOwnership ownership, boolean tinted) {
            boolean fast = !ownership.hasExternalAssignments();
            boolean skipTint = tinted && (pass == Pass.SOLID || pass == Pass.CUTOUT);
            int submitted = 0;
            for (int i = 0; i < entries.size(); i++) {
                PassEntry part = entries.get(i);
                if (skipTint && scene.groupStyle(part.group).isTranslucentTint()) continue;
                Pose parent = scene.world().get(part.group);
                if (parent == null) continue;
                if (fast) {
                    submitted++;
                    add(part, parent);
                } else {
                    var key = part.key(view, pass);
                    ownership.assignDefault(key, Owner.HEXIE);
                    ownership.submit(key, Owner.HEXIE, () -> add(part, parent));
                }
            }
            if (submitted > 0) ownership.recordFastHexieSubmitted(submitted);
        }

        private void add(PassEntry part, Pose parent) {
            var deformed = scene.deformed().isEmpty() ? null : scene.deformed().get(part.group);
            // A deformation already contains every instance's final group-local positions.
            Pose pose = deformed != null || part.localPose == Pose.IDENTITY ? parent : parent.compose(part.localPose);
            InstanceStyle style = scene.groupStyle(part.group).compose(part.mesh.style());
            FullDrawCommands.Draw draw = part.sharedCompiled != null && deformed == null
                    ? shared(part, pose, style) : dynamic(part, pose, style, deformed);
            if (draw == null) return;
            int texture = textures.getTexture(resolveTexture(part.textureMaterial, pass)).getId();
            if (commands == null) commands = new FullDrawCommands();
            commands.add(texture, part.sticker, draw);
        }

        private FullDrawCommands.Draw shared(PassEntry part, Pose pose, InstanceStyle style) {
            var model = part.sharedCompiled;
            var ranges = SHARED_GPU_MESHES.get(model);
            var mesh = ranges != null ? ranges.get(part.mesh.start()) : null;
            if (mesh == null) {
                if (hasFrustum && !isMeshVisible(pose, model.bounds().orElse(null), eye, false)) return null;
                mesh = getOrUploadSharedGpuMesh(model, part.mesh, defaultSky);
            }
            if (mesh.vboFirst < 0 || mesh.lodCount <= 0) return null;
            if (hasFrustum && !isBatchVisible(pose, Vec.ZERO, mesh.centerX, mesh.centerY, mesh.centerZ,
                    mesh.radius, eye, false)) return null;
            int lod = selectLod(mesh, pose, eye);
            return new FullDrawCommands.Draw(mesh.vboFirst, mesh.iboFirst + mesh.lodIndexOffset[lod],
                    mesh.lodIndexCount[lod], Vec.ZERO, pose, style);
        }

        private FullDrawCommands.Draw dynamic(PassEntry part, Pose pose, InstanceStyle style, List<Triangle> deformation) {
            if (hasFrustum) {
                if (deformation != null) {
                    if (!isMeshVisible(pose, GeometryBounds.triangles(deformation), eye, false)) return null;
                } else if (part.batch != null && part.batch.bakedDeform == null && !visible(part.batch, pose)) {
                    return null;
                }
            }
            if (writer == null) writer = new FullMeshWriter(world == null ? null : volume.beginVertexLighting());
            var normals = deformation == null ? List.<Vec>of() : scene.deformedNormals(part.group);
            StaticBatch batch = buildOrGetStaticBatch(part, pose, writer, deformation, normals, tick);
            if (batch.vertexCount <= 0 || batch.arenaFirst < 0 || batch.iboFirst < 0) return null;
            if (hasFrustum && !visible(batch, pose)) return null;
            return new FullDrawCommands.Draw(batch.arenaFirst, batch.iboFirst, batch.vertexCount,
                    batch.localOrigin, pose, style);
        }

        private boolean visible(StaticBatch batch, Pose pose) {
            return !batch.hasBounds || isBatchVisible(pose, batch.localOrigin,
                    batch.centerX, batch.centerY, batch.centerZ, batch.radius, eye, false);
        }
    }

    // A group's anchor can lie outside the model, even on the first frame.
    private static boolean isMeshVisible(Pose pose, Bounds box, Vec eye, boolean shadow) {
        return hiddenDistanceSquared(pose, box, eye, shadow) < 0;
    }

    // A negative result also includes unknown bounds, which must always be drawn.
    private static double hiddenDistanceSquared(Pose pose, Bounds box, Vec eye, boolean shadow) {
        if (box == null) return -1;
        Vec lo = box.low(), hi = box.high();
        double[] b = transformAabb(pose, lo.x(), lo.y(), lo.z(), hi.x(), hi.y(), hi.z());
        float x = (float) ((b[0] + b[3]) * 0.5 - eye.x());
        float y = (float) ((b[1] + b[4]) * 0.5 - eye.y());
        float z = (float) ((b[2] + b[5]) * 0.5 - eye.z());
        double dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
        float radius = (float) (0.5 * Math.sqrt(dx * dx + dy * dy + dz * dz));
        boolean visible = shadow
                ? sphereInShadowFrustum(FRUSTUM_PLANES, x, y, z, radius + 4f)
                : sphereInFrustum(FRUSTUM_PLANES, x, y, z, radius + 2.5f);
        if (visible) return -1;
        dx = Math.max(0, Math.abs(x) - dx * 0.5);
        dy = Math.max(0, Math.abs(y) - dy * 0.5);
        dz = Math.max(0, Math.abs(z) - dz * 0.5);
        return dx * dx + dy * dy + dz * dz;
    }

    static boolean isBatchVisible(Pose pose, Vec localOrigin,
                                  float cx, float cy, float cz, float radius,
                                  Vec eye, boolean shadow) {
        double lx = localOrigin.x() + cx;
        double ly = localOrigin.y() + cy;
        double lz = localOrigin.z() + cz;
        double wx, wy, wz;
        float scaledRadius;
        if (pose == Pose.IDENTITY || pose.isLinearIdentity()) {
            Vec t = pose.translation();
            wx = lx + t.x();
            wy = ly + t.y();
            wz = lz + t.z();
            scaledRadius = radius;
        } else {
            Vec w = pose.apply(new Vec(lx, ly, lz));
            wx = w.x();
            wy = w.y();
            wz = w.z();
            scaledRadius = (float) (radius * Math.max(1.0, pose.maxAbsScale()));
        }
        float rcx = (float) (wx - eye.x());
        float rcy = (float) (wy - eye.y());
        float rcz = (float) (wz - eye.z());
        return shadow
                ? sphereInShadowFrustum(FRUSTUM_PLANES, rcx, rcy, rcz, scaledRadius + 4.0f)
                : sphereInFrustum(FRUSTUM_PLANES, rcx, rcy, rcz, scaledRadius + 2.5f);
    }

    private static UploadedDraws uploadDraws(FullDrawCommands batch, Pass pass, Vec eye) {
        int instBytes = Math.multiplyExact(batch.size(), INSTANCE_BYTES);
        int cmdBytes = Math.multiplyExact(batch.size(), CMD_BYTES);
        int styleBytes = Math.multiplyExact(batch.styledCount(), STYLE_BYTES);
        ByteBuffer instances = fullInstanceRing.scratch(instBytes);
        ByteBuffer commands = fullIndirectRing.scratch(cmdBytes);
        ByteBuffer styles = null;
        if (styleBytes > 0) {
            if (fullStyleRing == null) fullStyleRing = new PooledMeshArena.StreamingRingBuffer(true);
            styles = fullStyleRing.scratch(styleBytes);
        }
        var ranges = batch.pack(instances, commands, styles, eye, MAT_GROUP_ROT);
        long frame = engine().route().frameId();
        long base = fullInstanceRing.upload(frame, instances, instBytes, INSTANCE_BYTES);
        long styledBase = base + (long) batch.plainCount() * INSTANCE_BYTES;
        int cmdOffset = fullIndirectRing.upload(frame, commands, cmdBytes, CMD_BYTES);
        int styleOffset = styles == null ? 0 : fullStyleRing.upload(frame, styles, styleBytes, STYLE_BYTES);
        int atlas = Minecraft.getInstance().getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId();
        return new UploadedDraws(ranges, base, styledBase, cmdOffset, styleOffset, atlas, pass == Pass.TRANSLUCENT);
    }

    private record UploadedDraws(List<FullDrawCommands.Range> ranges, long plainBase, long styledBase,
                                 int cmdOffset, int styleOffset, int atlas, boolean translucent) {
        GeometryProgram.Kind kind(int index) {
            return ranges.get(index).styled() ? GeometryProgram.Kind.STYLED : GeometryProgram.Kind.PLAIN;
        }

        void draw(GeometryProgram program, int first, int limit) {
            boolean styled = ranges.get(first).styled();
            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, fullIndirectRing.currentBuffer());
            glVertexArrayVertexBuffer(vao, 1, fullInstanceRing.currentBuffer(),
                    styled ? styledBase : plainBase, INSTANCE_BYTES);
            if (styled) bindStyleBuffer(fullStyleRing.currentBuffer(), styleOffset);
            boolean mirrored = false;
            boolean biased = false;
            int texture = -1;
            try {
                for (int i = first; i < limit; i++) {
                    var range = ranges.get(i);
                    if (range.mirrored() != mirrored) {
                        mirrored = range.mirrored();
                        glFrontFace(mirrored ? GL_CW : GL_CCW);
                    }
                    if (range.texture() != texture) {
                        texture = range.texture();
                        program.selectTexture(translucent, texture == atlas);
                        RenderSystem.bindTexture(texture);
                    }
                    biased = DecalDepthBias.select(biased, translucent && range.sticker());
                    glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT,
                            cmdOffset + (long) range.first() * CMD_BYTES, range.count(), CMD_BYTES);
                }
            } finally {
                if (biased) DecalDepthBias.disable();
                if (mirrored) glFrontFace(GL_CCW);
                disableStyleBinding();
            }
        }
    }

    @FunctionalInterface
    interface DrawRange {
        void draw(GeometryProgram program, int first, int limit);
    }

    static int fullVaoId() {
        return vao;
    }

    /** Shared zero-stall FULL-tier shader/VAO/ForwardLight pass wrapper used by both GPU-compute and fallback StaticBatch paths. */
    static void executeFullPassDraw(Pass layer, Vec eye, int volumeId,
                                    WorldLightVolume.Grid grid, Runnable enableLightmap,
                                    float[] modelView, float[] projection,
                                    float fogStart, float fogEnd, float[] fogColor,
                                    int count, java.util.function.IntFunction<GeometryProgram.Kind> kindAt,
                                    DrawRange drawRange) {
        if (fullArenaBoundGen != fullArena.generation()) {
            glVertexArrayVertexBuffer(vao, 0, fullArena.vbo(), 0L, FLOATS_PER_VERTEX * Float.BYTES);
            fullArenaBoundGen = fullArena.generation();
        }
        if (fullIndexBoundGen != fullIndexArena.generation()) {
            glVertexArrayElementBuffer(vao, fullIndexArena.vbo());
            fullIndexBoundGen = fullIndexArena.generation();
        }

        // Zero-stall GL state setup via RenderSystem/GlStateManager (eliminates ~24 synchronous glGet* driver flushes per pass!)
        int prevShaderTex2 = RenderSystem.getShaderTexture(2);
        try {
            GlStateManager._glBindVertexArray(vao);
            disableStyleBinding();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL_LEQUAL);
            RenderSystem.depthMask(layer != Pass.TRANSLUCENT);
            if (layer == Pass.SOLID) {
                RenderSystem.enableCull();
                glCullFace(GL_BACK);
                glFrontFace(GL_CCW);
                RenderSystem.disableBlend();
            } else if (layer == Pass.CUTOUT) {
                RenderSystem.disableCull();
                RenderSystem.disableBlend();
            } else {
                RenderSystem.enableCull();
                glCullFace(GL_BACK);
                glFrontFace(GL_CCW);
                RenderSystem.enableBlend();
                RenderSystem.blendEquation(GL_FUNC_ADD);
                RenderSystem.blendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            }
            RenderSystem.activeTexture(GL_TEXTURE2);
            enableLightmap.run();
            RenderSystem.bindTexture(RenderSystem.getShaderTexture(2));
            glBindSampler(2, 0);
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_3D, volumeId);
            glBindSampler(3, 0);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glBindSampler(0, 0);
            // Switch only between consecutive runs. Never reorder glass or decals by program.
            boolean lighting = ForwardLight.isActive();
            for (int i = 0; i < count; ) {
                int first = i;
                GeometryProgram.Kind kind = kindAt.apply(i++);
                while (i < count && kindAt.apply(i) == kind) i++;
                int limit = i;
                GeometryProgram program = kind.get(lighting);
                program.draw(layer, eye, volumeId != 0 ? grid : null, modelView, projection, fogStart, fogEnd, fogColor,
                        () -> drawRange.draw(program, first, limit));
            }
        } finally {
            glFrontFace(GL_CCW);
            disableStyleBinding();
            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
            GlStateManager._glUseProgram(0);
            GlStateManager._glBindVertexArray(0);
            VertexBuffer.unbind();
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_3D, 0);
            glBindSampler(3, 0);
            RenderSystem.activeTexture(GL_TEXTURE2);
            glBindSampler(2, 0);
            RenderSystem.setShaderTexture(2, prevShaderTex2);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glBindSampler(0, 0);
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL_LEQUAL);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    static void prepareVanillaIndices(int quadCount) {
        if (sharedQuadIbo == null) sharedQuadIbo = new PooledMeshArena.SharedQuadIbo(GL.getCapabilities().OpenGL45);
        sharedQuadIbo.ensureQuads(quadCount);
    }

    private static VanillaArena getVanillaArena(VertexFormat actualFormat, boolean useBlockFormat) {
        boolean dsa = GL.getCapabilities().OpenGL45;
        if (vanillaIndirectRing == null && GL.getCapabilities().OpenGL43) {
            vanillaIndirectRing = new PooledMeshArena.StreamingRingBuffer(dsa);
        }
        VanillaArena va = VANILLA_ARENAS.get(actualFormat);
        if (va == null || va.vertexStride != actualFormat.getVertexSize()) {
            if (va != null) va.dispose();
            va = new VanillaArena(actualFormat, dsa, useBlockFormat ? 524288 : 131072);
            VANILLA_ARENAS.put(actualFormat, va);
        }
        return va;
    }

    private static void clearVanillaBatches() {
        for (var group : GROUP_BUCKET_CACHE.values()) {
            if (group.vanilla != null) group.vanilla.release();
        }
        RELIGHT_DATA.clear();
        UNIFORM_DRAWS.clear();
        for (var va : VANILLA_ARENAS.values()) {
            va.dispose();
        }
        VANILLA_ARENAS.clear();
    }

    // The last user keeps the allocation, either to overwrite it or return it to the arena.
    private static void detachOriginal(VanillaBatch batch) {
        if (batch.original == null) return;
        if (--batch.original.users == 0) {
            batch.arena.originals.remove(batch.relight);
        } else {
            batch.arena = null;
            batch.arenaFirst = -1;
            batch.arenaCap = 0;
        }
        batch.original = null;
    }

    private static void freeVanillaBatchSlot(VanillaBatch batch) {
        detachOriginal(batch);
        if (batch.arena != null) batch.arena.arena.free(batch.arenaFirst, batch.arenaCap);
        batch.arenaFirst = -1;
        batch.arenaCap = 0;
        batch.arena = null;
        batch.relight = null;
    }

    private static void writableSlot(VanillaBatch batch, VanillaArena va, int vertices) {
        detachOriginal(batch);
        if (batch.arena == va && vertices <= batch.arenaCap) return;
        if (batch.arena != null) batch.arena.arena.free(batch.arenaFirst, batch.arenaCap);
        batch.arena = va;
        batch.arenaFirst = va.arena.allocate(vertices);
        batch.arenaCap = vertices;
    }

    // The vanilla BLOCK writer leaves the byte after each 3-byte normal uninitialized.
    // Recycled memory must not make otherwise identical vertices miss the shared upload.
    static void clearBlockPadding(ByteBuffer data, int length) {
        int start = data.position();
        for (int i = start + length - 1; i >= start; i -= 32) data.put(i, (byte) 0);
    }

    private static void uploadBatch(VanillaBatch batch, VanillaArena va, int vertices,
                                    ByteBuffer data, RelightData original) {
        // Only share byte-identical originals of the same runtime vertex format.
        SharedUpload hit = original == null ? null : va.originals.get(original);
        if (hit != null) {
            if (batch.original == hit) return;
            freeVanillaBatchSlot(batch);
            hit.users++;
            batch.arena = va;
            batch.arenaFirst = hit.first;
            batch.arenaCap = hit.capacity;
            batch.original = hit;
        } else {
            writableSlot(batch, va, vertices);
            if (data != null) va.arena.uploadBytes(batch.arenaFirst, data, vertices * va.vertexStride);
            else va.arena.uploadInts(batch.arenaFirst, original.words.array(), original.words.limit());
            if (original != null) {
                batch.original = new SharedUpload(batch.arenaFirst, batch.arenaCap);
                va.originals.put(original, batch.original);
            }
        }
        batch.relight = original;
    }

    private static void uploadLighting(VanillaBatch batch, VanillaArena va, int[] words, int count) {
        if (batch.original != null) {
            if (Arrays.equals(words, 0, count, batch.relight.words.array(), 0, count)) return;
            writableSlot(batch, va, batch.quadCount * 4);
        }
        va.arena.uploadInts(batch.arenaFirst, words, count);
    }

    private static boolean extractFrustumPlanes(Matrix4f projection, Matrix4f modelView, float[] out) {
        if (projection == null || modelView == null) return false;
        if (Math.abs(projection.m00()) < 1e-6f || Math.abs(projection.m11()) < 1e-6f) return false;
        projection.mul(modelView, SCRATCH_CLIP);
        float m00 = SCRATCH_CLIP.m00(), m01 = SCRATCH_CLIP.m01(), m02 = SCRATCH_CLIP.m02(), m03 = SCRATCH_CLIP.m03();
        float m10 = SCRATCH_CLIP.m10(), m11 = SCRATCH_CLIP.m11(), m12 = SCRATCH_CLIP.m12(), m13 = SCRATCH_CLIP.m13();
        float m20 = SCRATCH_CLIP.m20(), m21 = SCRATCH_CLIP.m21(), m22 = SCRATCH_CLIP.m22(), m23 = SCRATCH_CLIP.m23();
        float m30 = SCRATCH_CLIP.m30(), m31 = SCRATCH_CLIP.m31(), m32 = SCRATCH_CLIP.m32(), m33 = SCRATCH_CLIP.m33();
        // Left, Right, Bottom, Top, Near, Far
        storePlane(out, 0,  m03 + m00, m13 + m10, m23 + m20, m33 + m30);
        storePlane(out, 4,  m03 - m00, m13 - m10, m23 - m20, m33 - m30);
        storePlane(out, 8,  m03 + m01, m13 + m11, m23 + m21, m33 + m31);
        storePlane(out, 12, m03 - m01, m13 - m11, m23 - m21, m33 - m31);
        storePlane(out, 16, m03 + m02, m13 + m12, m23 + m22, m33 + m32);
        storePlane(out, 20, m03 - m02, m13 - m12, m23 - m22, m33 - m32);
        return true;
    }

    private static void storePlane(float[] out, int off, float a, float b, float c, float d) {
        float len = (float) Math.sqrt(a * a + b * b + c * c);
        if (len > 1e-6f) {
            float inv = 1f / len;
            out[off] = a * inv;
            out[off + 1] = b * inv;
            out[off + 2] = c * inv;
            out[off + 3] = d * inv;
        } else {
            out[off] = out[off + 1] = out[off + 2] = 0f;
            out[off + 3] = 1f;
        }
    }

    static boolean sphereInFrustum(float[] planes, float cx, float cy, float cz, float radius) {
        for (int i = 0; i < 24; i += 4) {
            if (planes[i] * cx + planes[i + 1] * cy + planes[i + 2] * cz + planes[i + 3] < -radius) {
                return false;
            }
        }
        return true;
    }

    /** Shadow ortho culling: tests Left/Right/Bottom/Top/Far while skipping Near (16) for GL_DEPTH_CLAMP casters. */
    static boolean sphereInShadowFrustum(float[] planes, float cx, float cy, float cz, float radius) {
        for (int i = 0; i < 16; i += 4) {
            if (planes[i] * cx + planes[i + 1] * cy + planes[i + 2] * cz + planes[i + 3] < -radius) {
                return false;
            }
        }
        return planes[20] * cx + planes[21] * cy + planes[22] * cz + planes[23] >= -radius;
    }

    private static int quantizeRotation(Pose p) {
        if (p.hasCustomLinear()) {
            Pose.Matrix3 m = p.customLinear();
            int h = 17;
            h = 31 * h + (int) Math.round(m.c00() * 12.0);
            h = 31 * h + (int) Math.round(m.c10() * 12.0);
            h = 31 * h + (int) Math.round(m.c20() * 12.0);
            h = 31 * h + (int) Math.round(m.c01() * 12.0);
            h = 31 * h + (int) Math.round(m.c11() * 12.0);
            h = 31 * h + (int) Math.round(m.c21() * 12.0);
            h = 31 * h + (int) Math.round(m.c02() * 12.0);
            h = 31 * h + (int) Math.round(m.c12() * 12.0);
            h = 31 * h + (int) Math.round(m.c22() * 12.0);
            return h ^ 0x5A5A5A5A;
        }
        int qx = (int) Math.round(p.x() * 12.0);
        int qy = (int) Math.round(p.y() * 12.0);
        int qz = (int) Math.round(p.z() * 12.0);
        int qw = (int) Math.round(p.w() * 12.0);
        if (qw < 0) { qx = -qx; qy = -qy; qz = -qz; qw = -qw; }
        int rotHash = ((qx & 0xFF) << 24) | ((qy & 0xFF) << 16) | ((qz & 0xFF) << 8) | (qw & 0xFF);
        if (!p.hasScale()) return rotHash;
        int h = rotHash;
        h = 31 * h + (int) Math.round(p.sx() * 12.0);
        h = 31 * h + (int) Math.round(p.sy() * 12.0);
        h = 31 * h + (int) Math.round(p.sz() * 12.0);
        return h;
    }

    private static void sampleLightGrid(ClientLevel world,
                                        double wMinX, double wMinY, double wMinZ,
                                        double wMaxX, double wMaxY, double wMaxZ) {
        lightGridValid = false;
        if (world == null) return;
        int x0 = (int) Math.floor(wMinX - 0.65);
        int y0 = (int) Math.floor(wMinY - 0.65);
        int z0 = (int) Math.floor(wMinZ - 0.65);
        int x1 = (int) Math.floor(wMaxX + 0.65) + 1;
        int y1 = (int) Math.floor(wMaxY + 0.65) + 1;
        int z1 = (int) Math.floor(wMaxZ + 0.65) + 1;
        int sx = x1 - x0 + 1, sy = y1 - y0 + 1, sz = z1 - z0 + 1;
        long total = (long) sx * sy * sz;
        if (sx <= 0 || sy <= 0 || sz <= 0 || total > 32768L) return;
        // Adjacent material ranges often share an entire light grid. Reuse the exact
        // same cells within this world pass, never across ticks or camera passes.
        if (sampledThisPass && lightGridX0 == x0 && lightGridY0 == y0 && lightGridZ0 == z0
                && lightGridSx == sx && lightGridSy == sy && lightGridSz == sz) {
            lightGridValid = true;
            return;
        }
        sampledThisPass = false;
        int size = (int) total;
        if (lightGridScratch.length < size) {
            lightGridScratch = new int[Math.max(size, lightGridScratch.length * 2)];
        }
        lightGridX0 = x0; lightGridY0 = y0; lightGridZ0 = z0;
        lightGridSx = sx; lightGridSy = sy; lightGridSz = sz;
        int idx = 0;
        boolean uniform = true;
        int firstLight = 0;
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    int lv = probeLight(world, VANILLA_LIGHT_CACHE, VANILLA_PROBE, x, y, z);
                    if (idx == 0) firstLight = lv;
                    else if (lv != firstLight) uniform = false;
                    lightGridScratch[idx++] = lv;
                }
            }
        }
        lightGridUniform = uniform;
        lightGridUniformVal = firstLight;
        sampledThisPass = true;
        lightGridValid = true;
    }

    private static int trilinearLightFast(ClientLevel world, double x, double y, double z, double energy) {
        if (lightGridValid) {
            double gx = x - 0.5, gy = y - 0.5, gz = z - 0.5;
            int bx = (int) Math.floor(gx), by = (int) Math.floor(gy), bz = (int) Math.floor(gz);
            int ix = bx - lightGridX0, iy = by - lightGridY0, iz = bz - lightGridZ0;
            if (ix >= 0 && ix + 1 < lightGridSx && iy >= 0 && iy + 1 < lightGridSy && iz >= 0 && iz + 1 < lightGridSz) {
                if (lightGridUniform && energy <= 0.0) return lightGridUniformVal;
                double fx = gx - bx, fy = gy - by, fz = gz - bz;
                int strideZ = lightGridSx;
                int strideY = lightGridSx * lightGridSz;
                int base = iy * strideY + iz * strideZ + ix;
                int l000 = lightGridScratch[base];
                int l100 = lightGridScratch[base + 1];
                int l001 = lightGridScratch[base + strideZ];
                int l101 = lightGridScratch[base + strideZ + 1];
                int l010 = lightGridScratch[base + strideY];
                int l110 = lightGridScratch[base + strideY + 1];
                int l011 = lightGridScratch[base + strideY + strideZ];
                int l111 = lightGridScratch[base + strideY + strideZ + 1];
                if (l000 == l100 && l000 == l001 && l000 == l101
                        && l000 == l010 && l000 == l110 && l000 == l011 && l000 == l111) {
                    if (energy <= 0.0) return l000;
                    return LightTexture.pack(Math.max(LightTexture.block(l000), (int) (15 * Math.min(1, energy))),
                            LightTexture.sky(l000));
                }
                double w0x = 1.0 - fx, w0y = 1.0 - fy, w0z = 1.0 - fz;
                double w000 = w0x * w0y * w0z, w100 = fx * w0y * w0z;
                double w001 = w0x * w0y * fz,  w101 = fx * w0y * fz;
                double w010 = w0x * fy  * w0z, w110 = fx * fy  * w0z;
                double w011 = w0x * fy  * fz,  w111 = fx * fy  * fz;
                double block = (l000 & 65535) * w000 + (l100 & 65535) * w100
                        + (l001 & 65535) * w001 + (l101 & 65535) * w101
                        + (l010 & 65535) * w010 + (l110 & 65535) * w110
                        + (l011 & 65535) * w011 + (l111 & 65535) * w111;
                double sky = (l000 >>> 16) * w000 + (l100 >>> 16) * w100
                        + (l001 >>> 16) * w001 + (l101 >>> 16) * w101
                        + (l010 >>> 16) * w010 + (l110 >>> 16) * w110
                        + (l011 >>> 16) * w011 + (l111 >>> 16) * w111;
                int light = (int) Math.round(block) | ((int) Math.round(sky) << 16);
                if (energy > 0.0) {
                    light = LightTexture.pack(Math.max(LightTexture.block(light), (int) (15 * Math.min(1, energy))),
                            LightTexture.sky(light));
                }
                return light;
            }
        }
        return trilinearLightAt(world, VANILLA_LIGHT_CACHE, VANILLA_PROBE, x, y, z, energy);
    }

    private static boolean sameVertex(CompiledMesh.Vertex a, CompiledMesh.Vertex b) {
        Vec pa = a.pos(), pb = b.pos();
        double dx = pa.x() - pb.x(), dy = pa.y() - pb.y(), dz = pa.z() - pb.z();
        if (dx * dx + dy * dy + dz * dz > 1e-8) return false;
        if (Math.abs(a.u() - b.u()) > 1e-5 || Math.abs(a.v() - b.v()) > 1e-5) return false;
        Vec na = a.normal(), nb = b.normal();
        return na.x() * nb.x() + na.y() * nb.y() + na.z() * nb.z() > 0.999;
    }

    private static boolean canMergeCompiledQuad(CompiledMesh.Tri t0, CompiledMesh.Tri t1) {
        return t0.argb() == t1.argb()
                && t0.translucent() == t1.translucent()
                && sameVertex(t0.a(), t1.a())
                && sameVertex(t0.c(), t1.b());
    }

    private static int appendPosNorm(int cursor, double x, double y, double z, Vec n) {
        if (cursor + 6 > posNormScratch.length) {
            posNormScratch = Arrays.copyOf(posNormScratch, Math.max(cursor + 6, Math.max(2048, posNormScratch.length * 2)));
        }
        posNormScratch[cursor++] = (float) x;
        posNormScratch[cursor++] = (float) y;
        posNormScratch[cursor++] = (float) z;
        posNormScratch[cursor++] = (float) n.x();
        posNormScratch[cursor++] = (float) n.y();
        posNormScratch[cursor++] = (float) n.z();
        return cursor;
    }

    private static long[] fixedLightBitsScratch = new long[0];

    private static void markFixedLightQuadRange(int qStart, int qEnd) {
        if (qEnd <= qStart) return;
        int needWords = (qEnd + 63) >>> 6;
        if (fixedLightBitsScratch.length < needWords) {
            fixedLightBitsScratch = Arrays.copyOf(fixedLightBitsScratch, Math.max(needWords, Math.max(16, fixedLightBitsScratch.length * 2)));
        }
        for (int q = qStart; q < qEnd; q++) {
            fixedLightBitsScratch[q >>> 6] |= (1L << (q & 63));
        }
    }

    private static boolean sameNonLightStyle(InstanceStyle a, InstanceStyle b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.argbTint() == b.argbTint()
                && Float.floatToRawIntBits(a.uvOffU()) == Float.floatToRawIntBits(b.uvOffU())
                && Float.floatToRawIntBits(a.uvOffV()) == Float.floatToRawIntBits(b.uvOffV())
                && Float.floatToRawIntBits(a.uvScaleU()) == Float.floatToRawIntBits(b.uvScaleU())
                && Float.floatToRawIntBits(a.uvScaleV()) == Float.floatToRawIntBits(b.uvScaleV())
                && Float.floatToRawIntBits(a.emissive()) == Float.floatToRawIntBits(b.emissive())
                && Float.floatToRawIntBits(a.cutoutAlphaThreshold()) == Float.floatToRawIntBits(b.cutoutAlphaThreshold())
                && Float.floatToRawIntBits(a.shaderParam0()) == Float.floatToRawIntBits(b.shaderParam0())
                && Float.floatToRawIntBits(a.shaderParam1()) == Float.floatToRawIntBits(b.shaderParam1())
                && Float.floatToRawIntBits(a.shaderParam2()) == Float.floatToRawIntBits(b.shaderParam2())
                && Float.floatToRawIntBits(a.shaderParam3()) == Float.floatToRawIntBits(b.shaderParam3());
    }

    /** Zero-rebuild in-place UV2 patch when ONLY uniform (blockLight, skyLight) changed on a dynamic Tier.BASIC batch. */
    private static void patchUniformLightInPlace(VanillaBatch batch, VanillaArena va, int packedLight) {
        int quadCount = batch.quadCount;
        int vertCount = quadCount * 4;
        int strideInts = va.vertexStride / Integer.BYTES;
        int wordCount = vertCount * strideInts;
        if (batch.relight == null || batch.relight.words.limit() < wordCount
                || va.uv2IntOffset < 0 || batch.arenaFirst < 0 || quadCount <= 0) {
            return;
        }
        int[] words = batch.relight.copyForLighting(wordCount);
        int uv2Off = va.uv2IntOffset;
        long[] fixedBits = batch.fixedLightQuadBits;
        if (fixedBits == null) {
            for (int v = 0, w = uv2Off; v < vertCount; v++, w += strideInts) {
                words[w] = packedLight;
            }
        } else {
            int s2 = strideInts * 2, s3 = strideInts * 3, quadStride = strideInts * 4;
            for (int q = 0, w = uv2Off; q < quadCount; q++, w += quadStride) {
                int wi = q >>> 6;
                if (wi < fixedBits.length && (fixedBits[wi] & (1L << (q & 63))) != 0L) {
                    continue;
                }
                words[w] = packedLight;
                words[w + strideInts] = packedLight;
                words[w + s2] = packedLight;
                words[w + s3] = packedLight;
            }
        }
        uploadLighting(batch, va, words, wordCount);
        batch.allZeroLight = (packedLight == 0 && fixedBits == null);
        batch.zeroRetries = batch.allZeroLight ? batch.zeroRetries + 1 : 0;
    }

    private static boolean isStyleFullBright(InstanceStyle style) {
        return style != null && (style.emissive() >= 0.999f
                || (style.blockLightOverride() == 15 && style.skyLightOverride() == 15));
    }

    private static boolean isStyleLightConstant(InstanceStyle style) {
        return style != null && (style.emissive() >= 0.999f
                || (style.blockLightOverride() >= 0 && style.skyLightOverride() >= 0));
    }

    private static int applyStyleLight(int packedLight, InstanceStyle style) {
        if (style == null || (!style.isEmissive() && !style.hasLightOverride())) return packedLight;
        if (style.emissive() >= 0.999f) return LightTexture.FULL_BRIGHT;
        int blk = LightTexture.block(packedLight);
        int sky = LightTexture.sky(packedLight);
        if (style.blockLightOverride() >= 0) blk = style.blockLightOverride();
        if (style.skyLightOverride() >= 0) sky = style.skyLightOverride();
        if (style.emissive() > 0.0f) {
            int em = Math.min(15, Math.round(style.emissive() * 15.0f));
            if (em > blk) blk = em;
            if (em > sky) sky = em;
        }
        return LightTexture.pack(blk, sky);
    }

    private static int applyVanillaStyleColor(int baseArgb, InstanceStyle style, boolean useBlockFormat, boolean translucent) {
        int c = style.hasTint() ? InstanceStyle.multiplyArgb(baseArgb, style.argbTint()) : baseArgb;
        if (style.shaderParam2() != 0.0f) {
            float scale = Math.max(0.0f, 1.0f + style.shaderParam2());
            int a = (c >>> 24) & 0xFF;
            int r = Math.min(255, Math.round(((c >>> 16) & 0xFF) * scale));
            int g = Math.min(255, Math.round(((c >>> 8) & 0xFF) * scale));
            int b = Math.min(255, Math.round((c & 0xFF) * scale));
            c = (a << 24) | (r << 16) | (g << 8) | b;
        }
        float thresh = style.cutoutAlphaThreshold();
        float shaderThresh = useBlockFormat ? (thresh < 0.30f ? 0.1f : 0.5f) : 0.1f;
        if (!translucent && thresh > shaderThresh) {
            int a = (c >>> 24) & 0xFF;
            int scaledA = Math.min(255, Math.max(0, Math.round(a * (shaderThresh / thresh))));
            c = (scaledA << 24) | (c & 0x00FFFFFF);
        }
        return c;
    }

    private static Vec transformAndNormalizeNormal(double n00, double n10, double n20,
                                                   double n01, double n11, double n21,
                                                   double n02, double n12, double n22,
                                                   Vec n) {
        double nx = n00 * n.x() + n01 * n.y() + n02 * n.z();
        double ny = n10 * n.x() + n11 * n.y() + n12 * n.z();
        double nz = n20 * n.x() + n21 * n.y() + n22 * n.z();
        double len2 = nx * nx + ny * ny + nz * nz;
        if (len2 > 1e-24 && Double.isFinite(len2)) {
            double inv = 1.0 / Math.sqrt(len2);
            return new Vec(nx * inv, ny * inv, nz * inv);
        }
        return n;
    }

    /** One writer per light/geometry batch. All slices, including translated carriage cells,
     * use the same vertex layout, cutout handling, light samples and winding convention. */
    private static final class VanillaWriter {
        final BufferBuilder builder;
        final ClientLevel world;
        final Vec origin, translation;
        final InstanceStyle groupStyle;
        final boolean block, recordCenters, linearIdentity;
        final double[] bounds;
        final long group;
        final RendererBackend.Lighting lighting;

        private InstanceStyle style;
        private Vec offset;
        private boolean rotated, reversed, fullBright, constantLight, lightOverride, remap, transformUv;
        private int uniformLight, argb;
        private float whiteU, whiteV;
        private boolean inset;
        private float baseU, baseV, u0, u1, v0, v1;
        private double sumX, sumY, sumZ;
        private Vec faceNormal;
        private Vec shadedNormal;
        private int unshadedColor, shadedColor;
        int quads, centerSize;
        boolean lit;

        VanillaWriter(BufferBuilder builder, ClientLevel world, long group, Pose pose, Vec origin,
                      InstanceStyle groupStyle, boolean block, boolean recordCenters, double[] bounds,
                      RendererBackend.Lighting lighting) {
            this.builder = builder;
            this.world = world;
            this.group = group;
            this.origin = origin;
            this.groupStyle = groupStyle;
            this.block = block;
            this.recordCenters = recordCenters;
            this.bounds = bounds;
            this.lighting = lighting;
            translation = pose.translation();
            linearIdentity = pose.isLinearIdentity();
            if (!linearIdentity) {
                pose.writeLinear3x3(MAT_GROUP_ROT);
                pose.writeNormal3x3(MAT_GROUP_NORMAL);
            }
        }

        void append(RendererBackend.Submesh mesh, int triangleBase, Pose local, CompiledMesh model,
                    List<Triangle> positions, List<Vec> normals) {
            if (mesh.end() <= mesh.start()) return;
            offset = local.translation();
            rotated = local != Pose.IDENTITY && !local.isLinearIdentity();
            reversed = rotated && local.flipsWinding();
            if (rotated) {
                local.writeLinear3x3(MAT_SLICE_ROT);
                local.writeNormal3x3(MAT_SLICE_NORMAL);
            }
            style = groupStyle.compose(mesh.style());
            fullBright = isStyleFullBright(style);
            constantLight = world == null || fullBright || isStyleLightConstant(style);
            if (constantLight) {
                uniformLight = applyStyleLight(LightTexture.FULL_BRIGHT, style);
            } else if (lightGridValid && lightGridUniform && lighting == RendererBackend.Lighting.OFF
                    && positions == null) {
                // An undeformed model fits in the sampled bounds including the normal offset.
                constantLight = true;
                uniformLight = applyStyleLight(lightGridUniformVal, style);
            }
            lightOverride = style.isEmissive() || style.hasLightOverride();
            transformUv = style.hasUvTransform();
            int color = model != null ? mesh.argb()
                    : ((mesh.material().equals("translucent") ? 100 : 255) << 24) | (group == 1 ? 0x337d96 : 0xa4a09a);
            argb = applyVanillaStyleColor(color, style, block, isTranslucent(mesh));
            remap = model != null && isParametricWindowMaterial(mesh.material());
            if (remap) {
                float[] glass = isParametricWindowGlass(mesh.material()) ? windowGlassAlphaAtlasBounds() : null;
                if (glass != null) {
                    whiteU = windowGlassAlphaU(glass, (argb >>> 24) / 255f);
                    whiteV = glass[2];
                    argb |= 0xff000000;
                } else {
                    float[] uv = whiteBlockSpriteUv();
                    whiteU = uv[0];
                    whiteV = uv[1];
                }
            }
            boolean atlas = block && !remap && !transformUv && positions == null
                    && mesh.material() != null && mesh.material().startsWith("atlas:blocks") && atlasReady();
            boolean perTriangle = !constantLight && lighting != RendererBackend.Lighting.OFF;
            boolean hasNormals = positions != null && normals != null && normals.size() == 3 * positions.size();
            for (int i = mesh.start(); i < mesh.end(); i++) {
                int index = triangleBase + i;
                double energy = perTriangle ? lighting.energy(group, index) : 0;
                int shaded = energy > 0 ? shade(argb & 0xffffff, energy, argb >>> 24) : argb;
                if (positions != null) {
                    triangle(positions.get(index), model != null ? model.triangles().get(i) : null,
                            hasNormals ? normals : null, index, shaded, energy);
                } else {
                    var tri = model.triangles().get(i);
                    CompiledMesh.Vertex fourth = null;
                    if (i + 1 < mesh.end()) {
                        var next = model.triangles().get(i + 1);
                        if (canMergeCompiledQuad(tri, next) && (!perTriangle || lighting.energy(group, index + 1) == energy)) {
                            fourth = next.c();
                            i++;
                        }
                    }
                    inset = atlas && fourth != null && insetQuad(tri.a(), tri.b(), tri.c(), fourth);
                    vertex(tri.a(), true, false, shaded, energy);
                    if (reversed) {
                        if (fourth != null) vertex(fourth, false, false, shaded, energy);
                        vertex(tri.c(), false, false, shaded, energy);
                        vertex(tri.b(), false, fourth == null, shaded, energy);
                    } else {
                        vertex(tri.b(), false, false, shaded, energy);
                        vertex(tri.c(), false, fourth == null, shaded, energy);
                        if (fourth != null) vertex(fourth, false, false, shaded, energy);
                    }
                    finishFace(fourth == null);
                }
            }
        }

        private void triangle(Triangle t, CompiledMesh.Tri attributes, List<Vec> normals, int i,
                              int color, double energy) {
            Vec n = null;
            if (normals == null || attributes == null) {
                n = t.b().minus(t.a()).cross(t.c().minus(t.a()));
                double length = Math.sqrt(n.dot(n));
                if (length <= 1e-12 && attributes == null) return;
                n = length > 1e-12 ? n.times(1 / length) : attributes.a().normal();
            }
            for (int j = 0; j < 3; j++) {
                Vec p = j == 0 ? t.a() : j == 1 ? t.b() : t.c();
                var a = attributes == null ? null : j == 0 ? attributes.a() : j == 1 ? attributes.b() : attributes.c();
                Vec normal = n == null ? normals.get(3 * i + j) : n;
                float u = a != null ? (float) a.u() : j == 0 ? 0 : 1;
                float v = a != null ? (float) a.v() : j == 2 ? 1 : 0;
                write(p.x(), p.y(), p.z(), normal, u, v, color, energy, j == 0, j == 2);
            }
            finishFace(true);
        }

        // The vanilla path emits quads directly. Only inset complete rectangles: a clipped
        // face can share interior UV coordinates with a different triangle.
        private boolean insetQuad(CompiledMesh.Vertex a, CompiledMesh.Vertex b,
                                  CompiledMesh.Vertex c, CompiledMesh.Vertex d) {
            if (!((a.u() == b.u() && a.v() == d.v() && c.u() == d.u() && c.v() == b.v())
                    || (a.u() == d.u() && a.v() == b.v() && c.u() == b.u() && c.v() == d.v()))) return false;
            baseU = (float) a.u();
            baseV = (float) a.v();
            float right = (float) c.u(), bottom = (float) c.v();
            float du = 1f / (256f * atlasWidth), dv = 1f / (256f * atlasHeight);
            u0 = insetUv(baseU, edgeSide(right - baseU, du), atlasWidth, du);
            v0 = insetUv(baseV, edgeSide(bottom - baseV, dv), atlasHeight, dv);
            u1 = insetUv(right, edgeSide(baseU - right, du), atlasWidth, du);
            v1 = insetUv(bottom, edgeSide(baseV - bottom, dv), atlasHeight, dv);
            return u0 != baseU || v0 != baseV || u1 != right || v1 != bottom;
        }

        private void vertex(CompiledMesh.Vertex vertex, boolean first, boolean repeat, int color, double energy) {
            Vec p = vertex.pos(), n = vertex.normal();
            double x = p.x(), y = p.y(), z = p.z();
            if (rotated) {
                float[] r = MAT_SLICE_ROT, m = MAT_SLICE_NORMAL;
                x = r[0] * p.x() + r[3] * p.y() + r[6] * p.z();
                y = r[1] * p.x() + r[4] * p.y() + r[7] * p.z();
                z = r[2] * p.x() + r[5] * p.y() + r[8] * p.z();
                n = transformAndNormalizeNormal(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8], n);
            }
            float u = (float) vertex.u(), v = (float) vertex.v();
            if (inset) {
                u = u == baseU ? u0 : u1;
                v = v == baseV ? v0 : v1;
            }
            write(x + offset.x(), y + offset.y(), z + offset.z(), n, u, v, color, energy, first, repeat);
        }

        private void write(double x, double y, double z, Vec n, float u, float v, int color, double energy,
                           boolean first, boolean repeat) {
            double px = x - origin.x(), py = y - origin.y(), pz = z - origin.z();
            if (px < bounds[0]) bounds[0] = px;
            if (py < bounds[1]) bounds[1] = py;
            if (pz < bounds[2]) bounds[2] = pz;
            if (px > bounds[3]) bounds[3] = px;
            if (py > bounds[4]) bounds[4] = py;
            if (pz > bounds[5]) bounds[5] = pz;
            if (recordCenters) {
                if (first) {
                    sumX = x; sumY = y; sumZ = z;
                    faceNormal = n;
                } else {
                    sumX += x; sumY += y; sumZ += z;
                }
            }
            if (remap) {
                u = whiteU; v = whiteV;
            } else if (transformUv) {
                u = u * style.uvScaleU() + style.uvOffU();
                v = v * style.uvScaleV() + style.uvOffV();
            }
            int light = constantLight ? uniformLight : lightAt(x, y, z, n, energy);
            lit |= light != 0;
            if (block && !fullBright) {
                if (n != shadedNormal || color != unshadedColor) {
                    shadedColor = applyBlockFaceShade(color, n, linearIdentity);
                    unshadedColor = color;
                    shadedNormal = n;
                }
                color = shadedColor;
            }
            builder.addVertex((float) px, (float) py, (float) pz, color, u, v, OverlayTexture.NO_OVERLAY,
                    light, (float) n.x(), (float) n.y(), (float) n.z());
            if (repeat) {
                builder.addVertex((float) px, (float) py, (float) pz, color, u, v, OverlayTexture.NO_OVERLAY,
                        light, (float) n.x(), (float) n.y(), (float) n.z());
            }
        }

        private int lightAt(double x, double y, double z, Vec n, double energy) {
            double nx = n.x(), ny = n.y(), nz = n.z();
            double bias = 0.12;
            if (!linearIdentity) {
                float[] r = MAT_GROUP_ROT, m = MAT_GROUP_NORMAL;
                double wx = r[0] * x + r[3] * y + r[6] * z;
                double wy = r[1] * x + r[4] * y + r[7] * z;
                z = r[2] * x + r[5] * y + r[8] * z;
                x = wx; y = wy;
                nx = m[0] * n.x() + m[3] * n.y() + m[6] * n.z();
                ny = m[1] * n.x() + m[4] * n.y() + m[7] * n.z();
                nz = m[2] * n.x() + m[5] * n.y() + m[8] * n.z();
                double length2 = nx * nx + ny * ny + nz * nz;
                bias = length2 > 1e-12 ? bias / Math.sqrt(length2) : 0;
            }
            int light = trilinearLightFast(world, x + translation.x() + nx * bias,
                    y + translation.y() + ny * bias, z + translation.z() + nz * bias, energy);
            return lightOverride ? applyStyleLight(light, style) : light;
        }

        private void finishFace(boolean triangle) {
            quads++;
            if (!recordCenters) return;
            double scale = triangle ? 1.0 / 3.0 : 0.25;
            centerSize = appendPosNorm(centerSize, sumX * scale, sumY * scale, sumZ * scale, faceNormal);
        }
    }

    private static int probeWorldLight(ClientLevel world, Vec w) {
        return LevelRenderer.getLightColor(world, VANILLA_PROBE.set(
                (int) Math.floor(w.x()), (int) Math.floor(w.y()), (int) Math.floor(w.z())));
    }

    private static boolean lightCloseEnough(int a, int b) {
        if (a == b) return true;
        int db = Math.abs(LightTexture.block(a) - LightTexture.block(b));
        int ds = Math.abs(LightTexture.sky(a) - LightTexture.sky(b));
        return db <= 1 && ds <= 1;
    }

    /** Fast in-place UV2 light patching for moving carriages: 1 sample/quad + uniform-grid fast path! */
    private static boolean relightDynamicBatchInPlace(VanillaBatch batch, VanillaArena va, Pose pose, ClientLevel world) {
        if (batch.relight == null || batch.relight.centers == null || va.uv2IntOffset < 0
                || batch.arenaFirst < 0 || batch.quadCount <= 0) {
            return false;
        }
        int quadCount = batch.quadCount;
        int vertCount = quadCount * 4;
        int strideInts = va.vertexStride / Integer.BYTES;
        int wordCount = vertCount * strideInts;
        if (batch.relight.words.limit() < wordCount || batch.relight.centers.length < quadCount * 6) return false;

        if (batch.hasBounds && world != null) {
            double ox = batch.localOrigin.x(), oy = batch.localOrigin.y(), oz = batch.localOrigin.z();
            double[] wb = transformAabb(pose,
                    ox + batch.minX, oy + batch.minY, oz + batch.minZ,
                    ox + batch.maxX, oy + batch.maxY, oz + batch.maxZ);
            sampleLightGrid(world, wb[0], wb[1], wb[2], wb[3], wb[4], wb[5]);
        } else {
            lightGridValid = false;
        }
        try {
            batch.relight.copyForLighting(wordCount);
            int uv2Off = va.uv2IntOffset;
            InstanceStyle lightStyle = batch.relightStyle;
            boolean hasLightStyle = lightStyle != null && (lightStyle.isEmissive() || lightStyle.hasLightOverride());
            boolean anyNonZero = false;
            if (lightGridValid && lightGridUniform) {
                // Uniform light across entire carriage AABB (e.g. open daylight sky): zero matrix math & zero trilinear lookups!
                int lv = hasLightStyle ? applyStyleLight(lightGridUniformVal, lightStyle) : lightGridUniformVal;
                anyNonZero = lv != 0;
                for (int v = 0, w = uv2Off; v < vertCount; v++, w += strideInts) {
                    lightPatchScratch[w] = lv;
                }
            } else {
                boolean linearIdentity = pose.isLinearIdentity();
                double r00 = 1, r10 = 0, r20 = 0, r01 = 0, r11 = 1, r21 = 0, r02 = 0, r12 = 0, r22 = 1;
                double n00 = 1, n10 = 0, n20 = 0, n01 = 0, n11 = 1, n21 = 0, n02 = 0, n12 = 0, n22 = 1;
                if (!linearIdentity) {
                    pose.writeLinear3x3(MAT_GROUP_ROT);
                    r00 = MAT_GROUP_ROT[0]; r10 = MAT_GROUP_ROT[1]; r20 = MAT_GROUP_ROT[2];
                    r01 = MAT_GROUP_ROT[3]; r11 = MAT_GROUP_ROT[4]; r21 = MAT_GROUP_ROT[5];
                    r02 = MAT_GROUP_ROT[6]; r12 = MAT_GROUP_ROT[7]; r22 = MAT_GROUP_ROT[8];
                    pose.writeNormal3x3(MAT_GROUP_NORMAL);
                    n00 = MAT_GROUP_NORMAL[0]; n10 = MAT_GROUP_NORMAL[1]; n20 = MAT_GROUP_NORMAL[2];
                    n01 = MAT_GROUP_NORMAL[3]; n11 = MAT_GROUP_NORMAL[4]; n21 = MAT_GROUP_NORMAL[5];
                    n02 = MAT_GROUP_NORMAL[6]; n12 = MAT_GROUP_NORMAL[7]; n22 = MAT_GROUP_NORMAL[8];
                }
                Vec pt = pose.translation();
                double tx = pt.x(), ty = pt.y(), tz = pt.z();
                float[] pn = batch.relight.centers;
                int s2 = strideInts * 2, s3 = strideInts * 3, quadStride = strideInts * 4;
                if (linearIdentity) {
                    for (int q = 0, b = 0, w = uv2Off; q < quadCount; q++, b += 6, w += quadStride) {
                        int light = trilinearLightFast(world,
                                pn[b] + tx + pn[b + 3] * 0.12,
                                pn[b + 1] + ty + pn[b + 4] * 0.12,
                                pn[b + 2] + tz + pn[b + 5] * 0.12, 0.0);
                        if (hasLightStyle) light = applyStyleLight(light, lightStyle);
                        if (light != 0) anyNonZero = true;
                        lightPatchScratch[w] = light;
                        lightPatchScratch[w + strideInts] = light;
                        lightPatchScratch[w + s2] = light;
                        lightPatchScratch[w + s3] = light;
                    }
                } else {
                    for (int q = 0, b = 0, w = uv2Off; q < quadCount; q++, b += 6, w += quadStride) {
                        double px = pn[b], py = pn[b + 1], pz = pn[b + 2];
                        double nx = pn[b + 3], ny = pn[b + 4], nz = pn[b + 5];
                        double wx = r00 * px + r01 * py + r02 * pz + tx;
                        double wy = r10 * px + r11 * py + r12 * pz + ty;
                        double wz = r20 * px + r21 * py + r22 * pz + tz;
                        double wnx = n00 * nx + n01 * ny + n02 * nz;
                        double wny = n10 * nx + n11 * ny + n12 * nz;
                        double wnz = n20 * nx + n21 * ny + n22 * nz;
                        double len2 = wnx * wnx + wny * wny + wnz * wnz;
                        if (len2 > 1e-12) {
                            double inv = 0.12 / Math.sqrt(len2);
                            wnx *= inv; wny *= inv; wnz *= inv;
                        } else {
                            wnx = wny = wnz = 0.0;
                        }
                        int light = trilinearLightFast(world, wx + wnx, wy + wny, wz + wnz, 0.0);
                        if (hasLightStyle) light = applyStyleLight(light, lightStyle);
                        if (light != 0) anyNonZero = true;
                        lightPatchScratch[w] = light;
                        lightPatchScratch[w + strideInts] = light;
                        lightPatchScratch[w + s2] = light;
                        lightPatchScratch[w + s3] = light;
                    }
                }
            }
            uploadLighting(batch, va, lightPatchScratch, wordCount);
            batch.allZeroLight = !anyNonZero;
            batch.zeroRetries = batch.allZeroLight ? batch.zeroRetries + 1 : 0;
            return true;
        } finally {
            lightGridValid = false;
        }
    }

    /** Reusable probe position and light revision for the batch currently being considered. */
    private static final class BatchLighting {
        private long revision;
        private int x, y, z, rotation;

        void sample(VanillaBatch batch, Pose pose) {
            if (batch.staticWorld) {
                x = y = z = rotation = 0;
                if (batch.hasBounds) {
                    int sx = (int) Math.floor(batch.localOrigin.x() + batch.centerX) >> 4;
                    int sy = (int) Math.floor(batch.localOrigin.y() + batch.centerY) >> 4;
                    int sz = (int) Math.floor(batch.localOrigin.z() + batch.centerZ) >> 4;
                    revision = ClientRenderState.sectionLightRevision(sx, sy, sz);
                } else {
                    var cell = ((StructureRevision.SurfaceHostId.World) batch.section.revision().host()).cell();
                    revision = ClientRenderState.sectionLightRevision(cell.x(), cell.y(), cell.z());
                }
                return;
            }
            Vec point = pose.translation();
            x = (int) Math.floor(point.x());
            y = (int) Math.floor(point.y());
            z = (int) Math.floor(point.z());
            rotation = quantizeRotation(pose);
            revision = ClientRenderState.sectionLightRevision(x >> 4, y >> 4, z >> 4);
        }

        void stamp(VanillaBatch batch, long tick) {
            batch.bakedTick = tick;
            batch.bakedSectionRev = revision;
            batch.bakedBlockX = x;
            batch.bakedBlockY = y;
            batch.bakedBlockZ = z;
            batch.bakedYawBucket = rotation;
        }

        boolean reuse(VanillaBatch batch, Pose pose, ClientLevel world, long tick) {
            if (batch.allZeroLight && batch.zeroRetries < 20 && tick != batch.bakedTick) return false;
            boolean sameLight = batch.bakedSectionRev == revision;
            if (batch.staticWorld) return sameLight;
            boolean sameLocation = batch.bakedBlockX == x && batch.bakedBlockY == y && batch.bakedBlockZ == z
                    && batch.bakedYawBucket == rotation;
            if (sameLight && (sameLocation || Math.abs(tick - batch.bakedTick) < 8L)) return true;
            if (!batch.hasBounds || world == null) return false;

            int p0 = probe(batch, pose, world, batch.minX, batch.minZ);
            int p1 = probe(batch, pose, world, batch.centerX, batch.centerZ);
            int p2 = probe(batch, pose, world, batch.maxX, batch.maxZ);
            if (lightCloseEnough(p0, batch.probe0) && lightCloseEnough(p1, batch.probe1) && lightCloseEnough(p2, batch.probe2)) {
                stamp(batch, tick);
                return true;
            }
            // Spread moving carriage uploads across frames. Leave the old stamp intact when deferring.
            if (vanillaRelightsThisFrame >= MAX_VANILLA_RELIGHTS_PER_FRAME) return true;
            if (batch.arena == null || engine().lighting() != RendererBackend.Lighting.OFF
                    || !relightDynamicBatchInPlace(batch, batch.arena, pose, world)) return false;
            vanillaRelightsThisFrame++;
            stamp(batch, tick);
            batch.probe0 = p0;
            batch.probe1 = p1;
            batch.probe2 = p2;
            return true;
        }

        static int probe(VanillaBatch batch, Pose pose, ClientLevel world, float x, float z) {
            Vec origin = batch.localOrigin;
            return probeWorldLight(world, pose.apply(new Vec(origin.x() + x, origin.y() + batch.centerY, origin.z() + z)));
        }
    }

    private static boolean patchLightStyle(VanillaBatch batch, VanillaPassEntry entry, InstanceStyle style, long tick) {
        if (!batch.canFastUniformPatch || batch.relight == null || batch.arena == null || batch.arenaFirst < 0
                || batch.arena.uv2IntOffset < 0 || !sameNonLightStyle(batch.bakedStyle, style)
                || !isStyleLightConstant(style)) return false;
        InstanceStyle effective = entry.mergedSlices != null ? style : style.compose(entry.first.mesh.style());
        patchUniformLightInPlace(batch, batch.arena, applyStyleLight(LightTexture.FULL_BRIGHT, effective));
        batch.bakedStyle = style;
        batch.relightStyle = batch.fixedLightQuadBits != null ? InstanceStyle.DEFAULT : effective;
        batch.constantLight = true;
        batch.bakedTick = tick;
        return true;
    }

    private static void markEmpty(VanillaBatch batch) {
        freeVanillaBatchSlot(batch);
        batch.quadCount = 0;
        batch.empty = true;
        batch.canFastUniformPatch = false;
        batch.fixedLightQuadBits = null;
    }

    /** Allocated only when reuse, uniform light patching and in-place relighting all miss. */
    private static final class VanillaBake {
        private final VanillaPassEntry entry;
        private final VanillaBatch batch;
        private final Pose pose;
        private final ClientLevel world;
        private final InstanceStyle style;
        private final VertexFormat format;
        private final CompiledMesh compiled;
        private final List<Triangle> triangles;
        private final boolean shadow, sameGeometry, merged, useCompiled;
        private int triangleCount;
        private boolean mixedLights, partialLights, recordCenters, trackFixed;
        private Vec origin;

        VanillaBake(VanillaPassEntry entry, VanillaBatch batch, Pose pose, RendererBackend.Snapshot scene,
                    ClientLevel world, boolean shadow, boolean sameGeometry) {
            this.entry = entry;
            this.batch = batch;
            this.pose = pose;
            this.world = world;
            this.shadow = shadow;
            this.sameGeometry = sameGeometry;
            style = batch.bakedStyle;
            format = batch.blockFormat ? DefaultVertexFormat.BLOCK : DefaultVertexFormat.NEW_ENTITY;
            merged = entry.mergedSlices != null;
            compiled = merged ? null : (entry.first.sharedCompiled != null ? entry.first.sharedCompiled : entry.section.compiled());
            triangles = merged ? null : scene.triangles(entry.group);
            useCompiled = compiled != null && !compiled.isEmpty()
                    && (entry.first.sharedCompiled != null || batch.bakedDeform == null || compiled.triangles().size() == triangles.size());
        }

        VanillaBatch build() {
            inspectSlices();
            if (triangleCount <= 0) {
                markEmpty(batch);
                return batch;
            }
            origin = localOrigin();
            try {
                prepareLightGrid();
                Integer key = uniformKey();
                if (key != null && reuseUniform(key)) return batch;
                writeVertices(key);
                return batch;
            } finally {
                lightGridValid = false;
            }
        }

        private void inspectSlices() {
            if (merged) {
                batch.constantLight = !entry.mergedSlices.isEmpty();
                for (var slice : entry.mergedSlices) {
                    triangleCount += Math.max(0, slice.mesh.end() - slice.mesh.start());
                    InstanceStyle part = slice.mesh.style();
                    if (part.isEmissive() || part.hasLightOverride()) {
                        mixedLights = true;
                        partialLights |= !isStyleLightConstant(part);
                    }
                    if (!isStyleLightConstant(style.compose(part))) batch.constantLight = false;
                }
                batch.relightStyle = mixedLights ? InstanceStyle.DEFAULT : style;
            } else {
                triangleCount = entry.first.mesh.end() - entry.first.mesh.start();
                InstanceStyle part = entry.first.mesh.style();
                partialLights = (part.isEmissive() || part.hasLightOverride()) && !isStyleLightConstant(part);
                batch.relightStyle = style.compose(part);
                batch.constantLight = isStyleLightConstant(batch.relightStyle);
            }
            boolean moving = !batch.staticWorld && batch.bakedDeform == null && engine().lighting() == RendererBackend.Lighting.OFF;
            batch.canFastUniformPatch = moving && !partialLights;
            recordCenters = moving && !batch.constantLight && !mixedLights;
            trackFixed = mixedLights && batch.canFastUniformPatch;
        }

        private Vec firstVertex() {
            int start = entry.first.firstTriangle();
            if (batch.bakedDeform != null) return batch.bakedDeform.get(start).a();
            if (!merged && !useCompiled) return triangles.get(start).a();
            CompiledMesh source = merged ? entry.first.sharedCompiled : compiled;
            var point = source.triangles().get(entry.first.mesh.start()).a().pos();
            return merged && entry.first.localPose != Pose.IDENTITY ? entry.first.localPose.apply(point) : point;
        }

        private Vec localOrigin() {
            Vec first = firstVertex();
            if (!batch.staticWorld) {
                batch.regionKey = 0L;
                return new Vec(Math.floor(first.x()), Math.floor(first.y()), Math.floor(first.z()));
            }
            // Static sections in a region can share the same draw offset.
            int rx = Math.floorDiv((int) Math.floor(first.x()), STATIC_REGION_SIZE);
            int ry = Math.floorDiv((int) Math.floor(first.y()), STATIC_REGION_SIZE);
            int rz = Math.floorDiv((int) Math.floor(first.z()), STATIC_REGION_SIZE);
            batch.regionKey = BlockPos.asLong(rx, ry, rz);
            return new Vec(rx * (double) STATIC_REGION_SIZE, ry * (double) STATIC_REGION_SIZE, rz * (double) STATIC_REGION_SIZE);
        }

        private void prepareLightGrid() {
            lightGridValid = false;
            if (world == null || batch.constantLight) return;
            Bounds initial = !sameGeometry && batch.bakedDeform == null && triangleCount >= 96 ? entry.localBounds() : null;
            double[] bounds;
            if (initial != null) {
                Vec lo = initial.low(), hi = initial.high();
                bounds = transformAabb(pose, lo.x(), lo.y(), lo.z(), hi.x(), hi.y(), hi.z());
            } else if (batch.hasBounds) {
                bounds = transformAabb(pose,
                        origin.x() + batch.minX, origin.y() + batch.minY, origin.z() + batch.minZ,
                        origin.x() + batch.maxX, origin.y() + batch.maxY, origin.z() + batch.maxZ);
            } else {
                return;
            }
            sampleLightGrid(world, bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);
        }

        private Integer uniformKey() {
            if (!vanillaFormat || !batch.blockFormat || shadow || !recordCenters || !batch.canFastUniformPatch
                    || !pose.isLinearIdentity() || !lightGridValid || !lightGridUniform || triangleCount < 96
                    || (!merged && (!useCompiled || entry.first.sharedCompiled == null))
                    || isParametricWindowMaterial(entry.material) || !atlasReady()) return null;
            CompiledMesh first = merged ? entry.mergedSlices.getFirst().sharedCompiled : compiled;
            return 31 * (31 * triangleCount + entry.material.hashCode()) + System.identityHashCode(first);
        }

        private boolean reuseUniform(Integer key) {
            UniformDraw cached = UNIFORM_DRAWS.get(key);
            RelightData saved = cached == null ? null : cached.original.get();
            if (saved == null || !cached.matches(entry, style)) return false;
            lightGridValid = false;
            VanillaArena arena = getVanillaArena(format, true);
            prepareVanillaIndices(cached.quads);
            uploadBatch(batch, arena, cached.quads * 4, null, saved);
            batch.empty = false;
            batch.quadCount = cached.quads;
            batch.fixedLightQuadBits = null;
            finishVanillaBatch(batch, origin, cached.bounds, pose, world, sameGeometry, cached.dark);
            return true;
        }

        private void writeVertices(Integer key) {
            if (trackFixed) Arrays.fill(fixedLightBitsScratch, 0L);
            double[] bounds = {
                    Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                    Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
            };
            // Leave space for Iris' extended terrain and entity formats.
            int bytes = Math.max(4096, triangleCount * 2 * 56);
            try (var memory = new ByteBufferBuilder(bytes)) {
                var builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
                var writer = new VanillaWriter(builder, world, entry.group, pose, origin, style, batch.blockFormat,
                        recordCenters, bounds, merged ? RendererBackend.Lighting.OFF : engine().lighting());
                append(writer);
                boolean dark = world != null && !writer.lit;
                try (MeshData data = builder.build()) {
                    upload(data, writer, key, bounds, dark);
                }
                finishVanillaBatch(batch, origin, bounds, pose, world, sameGeometry, dark);
            }
        }

        private void append(VanillaWriter writer) {
            if (!merged) {
                writer.append(entry.first.mesh, entry.first.triangleBase, Pose.IDENTITY, useCompiled ? compiled : null,
                        useCompiled ? batch.bakedDeform : triangles, batch.bakedDeformNormals);
                return;
            }
            for (var slice : entry.mergedSlices) {
                int first = writer.quads;
                Pose local = batch.bakedDeform == null ? slice.localPose : Pose.IDENTITY;
                writer.append(slice.mesh, slice.triangleBase, local, slice.sharedCompiled, batch.bakedDeform, batch.bakedDeformNormals);
                InstanceStyle part = slice.mesh.style();
                if (trackFixed && (part.isEmissive() || part.hasLightOverride())) markFixedLightQuadRange(first, writer.quads);
            }
        }

        private void upload(MeshData data, VanillaWriter writer, Integer key, double[] bounds, boolean dark) {
            if (data == null) {
                markEmpty(batch);
                return;
            }
            // Iris may have replaced the base vertex format during BufferBuilder construction.
            VertexFormat actual = data.drawState().format();
            VanillaArena arena = getVanillaArena(actual, batch.blockFormat);
            int vertices = data.drawState().vertexCount();
            int quads = vertices / 4;
            int length = vertices * arena.vertexStride;
            ByteBuffer buffer = data.vertexBuffer();
            if (quads <= 0 || buffer == null || buffer.remaining() < length) {
                markEmpty(batch);
                return;
            }
            prepareVanillaIndices(quads);
            batch.empty = false;
            batch.quadCount = quads;
            RelightData original = captureLighting(actual, arena, writer, buffer, length);
            uploadBatch(batch, arena, vertices, buffer, original);
            if (key != null && actual == format && original != null) {
                UNIFORM_DRAWS.putLast(key, new UniformDraw(new WeakReference<>(entry),
                        new WeakReference<>(original), style, lightGridUniformVal, bounds, quads, dark));
                if (UNIFORM_DRAWS.size() > 192) UNIFORM_DRAWS.pollFirstEntry();
            }
        }

        private RelightData captureLighting(VertexFormat actual, VanillaArena arena, VanillaWriter writer,
                                             ByteBuffer buffer, int length) {
            batch.fixedLightQuadBits = null;
            if ((!recordCenters && !batch.canFastUniformPatch) || arena.uv2IntOffset < 0 || (length & 3) != 0) {
                batch.canFastUniformPatch = false;
                return null;
            }
            if (vanillaFormat && actual == DefaultVertexFormat.BLOCK && arena.vertexStride == 32
                    && actual.getOffset(VertexFormatElement.NORMAL) == 28) clearBlockPadding(buffer, length);
            int centers = recordCenters && writer.centerSize == batch.quadCount * 6 ? writer.centerSize : 0;
            if (trackFixed && writer.quads == batch.quadCount) {
                batch.fixedLightQuadBits = Arrays.copyOf(fixedLightBitsScratch, (batch.quadCount + 63) >>> 6);
            } else if (trackFixed) {
                batch.canFastUniformPatch = false;
            }
            return RelightData.capture(buffer, length, posNormScratch, centers);
        }
    }

    private static void finishVanillaBatch(VanillaBatch batch, Vec localOrigin, double[] bounds,
                                                    Pose pose, ClientLevel world, boolean sameGeo, boolean allZeroLight) {
        boolean staticWorld = batch.staticWorld;
        batch.localOrigin = localOrigin;
        if (bounds[0] <= bounds[3]) {
            batch.minX = (float) bounds[0]; batch.minY = (float) bounds[1]; batch.minZ = (float) bounds[2];
            batch.maxX = (float) bounds[3]; batch.maxY = (float) bounds[4]; batch.maxZ = (float) bounds[5];
            batch.hasBounds = true;
            batch.centerX = (float) ((bounds[0] + bounds[3]) * 0.5);
            batch.centerY = (float) ((bounds[1] + bounds[4]) * 0.5);
            batch.centerZ = (float) ((bounds[2] + bounds[5]) * 0.5);
            double hx = (bounds[3] - bounds[0]) * 0.5, hy = (bounds[4] - bounds[1]) * 0.5, hz = (bounds[5] - bounds[2]) * 0.5;
            batch.radius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        } else {
            batch.hasBounds = false;
            batch.centerX = batch.centerY = batch.centerZ = 0f;
            batch.radius = 0f;
        }
        if (!staticWorld && batch.hasBounds && world != null) {
            batch.probe0 = BatchLighting.probe(batch, pose, world, batch.minX, batch.minZ);
            batch.probe1 = BatchLighting.probe(batch, pose, world, batch.centerX, batch.centerZ);
            batch.probe2 = BatchLighting.probe(batch, pose, world, batch.maxX, batch.maxZ);
        }
        batch.allZeroLight = allZeroLight;
        batch.zeroRetries = allZeroLight ? (sameGeo ? batch.zeroRetries + 1 : 1) : 0;
    }

    private static final double[] SCRATCH_WORLD_AABB = new double[6];

    private static double[] transformAabb(Pose pose,
                                          double minX, double minY, double minZ,
                                          double maxX, double maxY, double maxZ) {
        pose.writeLinear3x3(MAT_GROUP_ROT);
        double r00 = MAT_GROUP_ROT[0], r10 = MAT_GROUP_ROT[1], r20 = MAT_GROUP_ROT[2];
        double r01 = MAT_GROUP_ROT[3], r11 = MAT_GROUP_ROT[4], r21 = MAT_GROUP_ROT[5];
        double r02 = MAT_GROUP_ROT[6], r12 = MAT_GROUP_ROT[7], r22 = MAT_GROUP_ROT[8];
        Vec t = pose.translation();
        double wMinX = t.x(), wMaxX = t.x();
        double wMinY = t.y(), wMaxY = t.y();
        double wMinZ = t.z(), wMaxZ = t.z();
        double a, b;
        a = r00 * minX; b = r00 * maxX; if (a < b) { wMinX += a; wMaxX += b; } else { wMinX += b; wMaxX += a; }
        a = r01 * minY; b = r01 * maxY; if (a < b) { wMinX += a; wMaxX += b; } else { wMinX += b; wMaxX += a; }
        a = r02 * minZ; b = r02 * maxZ; if (a < b) { wMinX += a; wMaxX += b; } else { wMinX += b; wMaxX += a; }
        a = r10 * minX; b = r10 * maxX; if (a < b) { wMinY += a; wMaxY += b; } else { wMinY += b; wMaxY += a; }
        a = r11 * minY; b = r11 * maxY; if (a < b) { wMinY += a; wMaxY += b; } else { wMinY += b; wMaxY += a; }
        a = r12 * minZ; b = r12 * maxZ; if (a < b) { wMinY += a; wMaxY += b; } else { wMinY += b; wMaxY += a; }
        a = r20 * minX; b = r20 * maxX; if (a < b) { wMinZ += a; wMaxZ += b; } else { wMinZ += b; wMaxZ += a; }
        a = r21 * minY; b = r21 * maxY; if (a < b) { wMinZ += a; wMaxZ += b; } else { wMinZ += b; wMaxZ += a; }
        a = r22 * minZ; b = r22 * maxZ; if (a < b) { wMinZ += a; wMaxZ += b; } else { wMinZ += b; wMaxZ += a; }
        SCRATCH_WORLD_AABB[0] = wMinX; SCRATCH_WORLD_AABB[1] = wMinY; SCRATCH_WORLD_AABB[2] = wMinZ;
        SCRATCH_WORLD_AABB[3] = wMaxX; SCRATCH_WORLD_AABB[4] = wMaxY; SCRATCH_WORLD_AABB[5] = wMaxZ;
        return SCRATCH_WORLD_AABB;
    }

    private static int applyBlockFaceShade(int argb, Vec n, boolean linearIdentity) {
        double nx = n.x(), ny = n.y(), nz = n.z();
        if (!linearIdentity) {
            float[] m = MAT_GROUP_NORMAL;
            double wx = m[0] * nx + m[3] * ny + m[6] * nz;
            double wy = m[1] * nx + m[4] * ny + m[7] * nz;
            double wz = m[2] * nx + m[5] * ny + m[8] * nz;
            nx = wx; ny = wy; nz = wz;
        }
        double nx2 = nx * nx, ny2 = ny * ny, nz2 = nz * nz;
        double len2 = nx2 + ny2 + nz2;
        if (len2 > 1e-12) {
            double inv = 1.0 / len2;
            nx2 *= inv;
            ny2 *= inv;
            nz2 *= inv;
        }
        double s = nx2 * 0.6 + ny2 * (ny >= 0.0 ? 1.0 : 0.5) + nz2 * 0.8;
        if (s >= 0.999) return argb;
        float shade = (float) Math.clamp(s, 0.5, 1.0);
        int a = (argb >>> 24) & 0xFF;
        int r = Math.min(255, Math.max(0, Math.round(((argb >>> 16) & 0xFF) * shade)));
        int g = Math.min(255, Math.max(0, Math.round(((argb >>> 8) & 0xFF) * shade)));
        int b = Math.min(255, Math.max(0, Math.round((argb & 0xFF) * shade)));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    static RenderType renderTypeFor(Pass layer, ResourceLocation texLoc, boolean useBlockFormat, String material) {
        if (useBlockFormat) {
            return switch (layer) {
                case CUTOUT, SHADOW_CUTOUT -> RenderType.cutoutMipped();
                case TRANSLUCENT -> PanelGlassRenderType.MATERIAL.equals(material)
                        ? PanelGlassRenderType.COVER : RenderType.translucent();
                case SHADOW_TRANSLUCENT -> RenderType.translucent();
                default -> RenderType.solid();
            };
        }
        return switch (layer) {
            case CUTOUT, SHADOW_CUTOUT -> RenderType.entityCutoutNoCull(texLoc);
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> RenderType.entityTranslucent(texLoc);
            default -> RenderType.entitySolid(texLoc);
        };
    }

    static RenderType renderTypeFor(Pass layer, ResourceLocation texLoc, boolean useBlockFormat,
                                    String material, float cutoutAlphaThreshold) {
        if (layer == Pass.TRANSLUCENT && !useBlockFormat && DecalDepthBias.isSticker(material)) {
            return DecalDepthBias.imageType(texLoc);
        }
        if (cutoutAlphaThreshold < 0.0f || layer == Pass.TRANSLUCENT || layer == Pass.SHADOW_TRANSLUCENT) {
            return renderTypeFor(layer, texLoc, useBlockFormat, material);
        }
        if (useBlockFormat) {
            if (cutoutAlphaThreshold <= 0.0f) return RenderType.solid();
            return cutoutAlphaThreshold < 0.30f ? RenderType.cutout() : RenderType.cutoutMipped();
        }
        return cutoutAlphaThreshold <= 0.0f ? RenderType.entitySolid(texLoc) : RenderType.entityCutoutNoCull(texLoc);
    }

    private static void drawVanilla(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera,
                                    Matrix4f modelView, Matrix4f projection, Set<Long> onlyGroups) {
        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        var world = Minecraft.getInstance().level;
        sampledThisPass = false;
        long frame = engine().route().frameId();
        RenderSettings.Tier tier = engine().route().tier();
        if (tier != lastVanillaTier || !java.util.Objects.equals(ClientRenderState.pack, lastVanillaPack)) {
            clearVanillaBatches();
            lastVanillaTier = tier;
            lastVanillaPack = ClientRenderState.pack;
        }
        if (!lightWorld.refersTo(world)) {
            lightWorld = new WeakReference<>(world);
            VANILLA_LIGHT_CACHE.clear();
        }
        if (vanillaLightCacheFrame != frame) {
            vanillaLightCacheFrame = frame;
            warmupNanos = 0;
            VANILLA_LIGHT_CACHE.clear();
            vanillaRelightsThisFrame = 0;
        }

        Matrix4f activeProj = projection != null ? projection : RenderSystem.getProjectionMatrix();
        boolean hasFrustum = extractFrustumPlanes(activeProj, modelView, FRUSTUM_PLANES);
        VanillaDraws draws = new VanillaDraws(scene, pass, world, eye, hasFrustum, onlyGroups == null);
        draws.collect(view, onlyGroups);
        draws.render(modelView, activeProj);
    }

    private static final class VanillaDraws {
        private final RendererBackend.Snapshot scene;
        private final Pass pass;
        private final ClientLevel world;
        private final Vec eye;
        private final boolean shadow, hasFrustum, fastOwnership, allowWarmup;
        private final long frame = engine().route().frameId();
        private final RenderSettings.Tier tier = engine().route().tier();
        Map<VanillaTypeArenaKey, VanillaRenderGroup> byType;
        boolean needEntityLight;
        VanillaRenderGroup lastGroup;
        VanillaPassEntry nearby;
        Pose nearbyPose;
        boolean nearbyBlock;
        // A side view can expose the whole consist in a single turn.
        // Keep the shorter warmup range for stationary scenery.
        double nearest = 256.0 * 256.0;

        VanillaDraws(RendererBackend.Snapshot scene, Pass pass, ClientLevel world, Vec eye,
                     boolean hasFrustum, boolean fullPass) {
            this.scene = scene;
            this.pass = pass;
            this.world = world;
            this.eye = eye;
            this.hasFrustum = hasFrustum;
            shadow = pass.name().startsWith("SHADOW_");
            fastOwnership = !engine().ownership().hasExternalAssignments();
            allowWarmup = fullPass && !shadow && fastOwnership && tier == RenderSettings.Tier.BASIC;
        }

        void collect(Object view, Set<Long> onlyGroups) {
            boolean anyTranslucentTint = hasAnyTranslucentGroupTint(scene);
            List<VanillaPassEntry> entries = onlyGroups != null
                    ? vanillaEntriesForOnlyGroups(pass, scene, onlyGroups, anyTranslucentTint)
                    : vanillaEntriesForPass(pass, scene, anyTranslucentTint);
            var worldPoses = scene.world();
            var ownership = engine().ownership();
            int submittedCount = 0;
            boolean skipOpaqueForTint = anyTranslucentTint && (pass == Pass.SOLID || pass == Pass.CUTOUT);

            for (int i = 0, sz = entries.size(); i < sz; i++) {
                VanillaPassEntry vpe = entries.get(i);
                if (onlyGroups != null && !onlyGroups.contains(vpe.group)) continue;
                if (skipOpaqueForTint && scene.groupStyle(vpe.group).isTranslucentTint()) continue;
                if (!fastOwnership && vpe.mergedSlices != null) {
                    for (var part : vpe.separate()) submit(view, part, worldPoses, ownership);
                } else if (!fastOwnership) {
                    submit(view, vpe, worldPoses, ownership);
                } else {
                    Pose pose = vpe.pose(worldPoses, deformed(vpe));
                    if (pose == null) continue;
                    submittedCount += vpe.rangeCount();
                    add(vpe, pose);
                }
            }
            if (fastOwnership && submittedCount > 0) {
                ownership.recordFastHexieSubmitted(submittedCount);
            }
            warmNearby();
        }

        private boolean deformed(VanillaPassEntry entry) {
            return !scene.deformed().isEmpty() && scene.deformed().containsKey(entry.group);
        }

        private void submit(Object view, VanillaPassEntry part, Map<Long, Pose> poses, ViewPassOwnership ownership) {
            Pose pose = part.pose(poses, deformed(part));
            if (pose == null) return;
            var key = part.first.key(view, pass);
            ownership.assignDefault(key, Owner.HEXIE);
            ownership.submit(key, Owner.HEXIE, () -> add(part, pose));
        }

        // Only prepare a still-hidden, nearby batch after at least one frame.
        // The budget is shared across passes and never limits visible work.
        private void warmNearby() {
            if (nearby == null || warmupNanos >= WARMUP_BUDGET_NS) return;
            long start = System.nanoTime();
            resolveBatch(nearby, nearbyBlock, nearby.batch(nearbyBlock), nearbyPose, scene.groupStyle(nearby.group));
            warmupNanos += System.nanoTime() - start;
        }

        private void add(VanillaPassEntry vpe, Pose pose) {
            ResourceLocation texLoc = resolveTexture(vpe.material, pass);
            boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
            VanillaBatch existing = vpe.batch(useBlockFormat);
            boolean boundsChecked = false;
            var deformed = hasFrustum && !scene.deformed().isEmpty() ? scene.deformed().get(vpe.group) : null;
            if (hasFrustum && deformed == null) {
                if (existing != null && existing.section == vpe.section && existing.bakedDeform == null && existing.hasBounds) {
                    if (!visible(existing, pose)) {
                        return;
                    }
                    boundsChecked = true;
                } else if (existing == null) {
                    double distance = hiddenDistanceSquared(pose, vpe.localBounds(), eye, shadow);
                    if (distance >= 0) {
                        considerWarmup(vpe, pose, useBlockFormat, distance);
                        return;
                    }
                }
            } else if (deformed != null && vanillaFormat
                    && hiddenDistanceSquared(pose, GeometryBounds.triangles(deformed), eye, shadow) >= 0) {
                return;
            }
            InstanceStyle groupStyle = scene.hasGroupStyles() ? scene.groupStyle(vpe.group) : InstanceStyle.DEFAULT;
            VanillaBatch batch = resolveBatch(vpe, useBlockFormat, existing, pose, groupStyle);
            if (batch.empty || batch.arena == null || batch.arenaFirst < 0 || batch.quadCount <= 0) return;
            if (hasFrustum && !boundsChecked && batch.hasBounds && !visible(batch, pose)) {
                return;
            }
            enqueue(vpe, batch, pose, groupStyle, texLoc);
        }

        private boolean visible(VanillaBatch batch, Pose pose) {
            return isBatchVisible(pose, batch.localOrigin, batch.centerX, batch.centerY, batch.centerZ,
                    batch.radius, eye, shadow);
        }

        private final BatchLighting lighting = new BatchLighting();

        private VanillaBatch resolveBatch(VanillaPassEntry entry, boolean block, VanillaBatch batch,
                                          Pose pose, InstanceStyle style) {
            long tick = world != null ? world.getGameTime() : 0L;
            long group = entry.group;
            List<Triangle> deformed = scene.deformed().isEmpty() ? null : scene.deformed().get(group);
            List<Vec> normals = deformed != null ? scene.deformedNormals(group) : List.of();
            boolean staticWorld = deformed == null
                    && entry.section.revision().host() instanceof StructureRevision.SurfaceHostId.World
                    && pose.isLinearIdentity() && pose.translation().equals(Vec.ZERO);
            if (batch == null) batch = entry.createBatch(block);
            boolean sameGeometry = batch.section == entry.section;
            boolean sameInput = sameGeometry && batch.bakedDeform == deformed && batch.bakedDeformNormals == normals
                    && batch.staticWorld == staticWorld;
            boolean sameStyle = sameInput && (batch.bakedStyle == style || style.equals(batch.bakedStyle));
            boolean ready = sameStyle && (batch.empty || (batch.arena != null && batch.arenaFirst >= 0));
            if (ready && (shadow || batch.constantLight)) return batch;
            if (sameInput && !sameStyle && !staticWorld && deformed == null && patchLightStyle(batch, entry, style, tick)) {
                return batch;
            }

            batch.section = entry.section;
            batch.staticWorld = staticWorld;
            lighting.sample(batch, pose);
            if (ready && lighting.reuse(batch, pose, world, tick)) return batch;

            batch.bakedDeform = deformed;
            batch.bakedDeformNormals = normals;
            batch.bakedStyle = style;
            lighting.stamp(batch, tick);
            return new VanillaBake(entry, batch, pose, scene, world, shadow, sameGeometry).build();
        }

        private void considerWarmup(VanillaPassEntry entry, Pose pose, boolean block, double distance) {
            if (entry.firstHiddenFrame == Long.MIN_VALUE) entry.firstHiddenFrame = frame;
            if (!allowWarmup || frame == entry.firstHiddenFrame || distance >= nearest || warmupNanos >= WARMUP_BUDGET_NS) return;
            if (distance >= 64.0 * 64.0 && !(entry.section.revision().host() instanceof StructureRevision.SurfaceHostId.Carriage)) {
                return;
            }
            nearby = entry;
            nearbyPose = pose;
            nearbyBlock = block;
            nearest = distance;
        }

        private void enqueue(VanillaPassEntry vpe, VanillaBatch batch, Pose pose, InstanceStyle groupStyle,
                             ResourceLocation texLoc) {
            float effectiveCutout = vpe.cutout(groupStyle);
            boolean flipsWinding = pose != Pose.IDENTITY && pose.flipsWinding();
            if (!batch.blockFormat && !shadow && pass != Pass.TRANSLUCENT) needEntityLight = true;
            var groupKey = batch.typeKey(pass, texLoc, vpe, effectiveCutout);
            RenderType type = groupKey.type;
            boolean groupNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT
                    || (effectiveCutout > 0.0f && pass != Pass.TRANSLUCENT && pass != Pass.SHADOW_TRANSLUCENT);
            VanillaRenderGroup grp = lastGroup;
            if (grp == null || grp.type != type || grp.arena != batch.arena
                    || grp.stickerLayer != groupKey.stickerLayer) {
                if (byType == null) byType = new LinkedHashMap<>();
                grp = byType.get(groupKey);
                if (grp == null) {
                    grp = new VanillaRenderGroup(groupKey, groupNoCull);
                    byType.put(groupKey, grp);
                }
                lastGroup = grp;
            }
            if (batch.staticWorld) grp.addStatic(batch);
            else grp.addDynamic(batch, pose, flipsWinding);
        }

        void render(Matrix4f modelView, Matrix4f projection) {
            if (byType == null || byType.isEmpty()) return;
            if (needEntityLight && world != null) {
                if (world.effects().constantAmbientLight()) Lighting.setupNetherLevel();
                else Lighting.setupLevel();
            }
            boolean useMdi = vanillaIndirectRing != null && GL.getCapabilities().OpenGL43;
            var groups = byType.values();
            if (pass == Pass.TRANSLUCENT) {
                groups = PanelGlassRenderType.coversLast(groups, group -> group.type);
            }
            for (var group : groups) {
                if (group.isEmpty() || group.arena == null || group.arena.arena.vbo() == 0
                        || sharedQuadIbo == null || sharedQuadIbo.ibo() == 0) continue;
                renderGroup(group, useMdi && group.staticDrawCount > 0, modelView, projection);
            }
        }

        private void renderGroup(VanillaRenderGroup group, boolean indirect, Matrix4f modelView, Matrix4f projection) {
            long commands = indirect ? uploadCommands(group) : 0;
            RenderType type = group.type;
            // Atlas panes in separate batches must not occlude each other by submission order.
            boolean glass = tier == RenderSettings.Tier.BASIC && pass == Pass.TRANSLUCENT && type == RenderType.translucent();
            type.setupRenderState();
            try {
                if (glass) RenderSystem.depthMask(false);
                if (group.noCull) RenderSystem.disableCull();
                ShaderInstance shader = RenderSystem.getShader();
                if (shader == null) return;
                shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, projection, Minecraft.getInstance().getWindow());
                VANILLA_TRANSFORMS.begin(modelView, shader.CHUNK_OFFSET, shader.MODEL_VIEW_MATRIX,
                        shadow ? null : shader.getUniform("ModelViewMatInverse"),
                        shadow ? null : shader.getUniform("NormalMat"));
                try {
                    shader.apply();
                    group.arena.bindVao(sharedQuadIbo);
                    drawRegions(group, indirect, commands);
                    drawMoving(group.dynamicDraws, false);
                    drawMoving(group.mirroredDynamicDraws, true);
                } finally {
                    VANILLA_TRANSFORMS.end();
                    if (indirect) glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
                    VertexBuffer.unbind();
                    shader.clear();
                }
            } finally {
                if (glass) RenderSystem.depthMask(true);
                type.clearRenderState();
                if (shadow) RenderSystem.disableCull();
                else if (group.noCull) RenderSystem.enableCull();
            }
        }

        private long uploadCommands(VanillaRenderGroup group) {
            int bytes = Math.multiplyExact(group.staticDrawCount, CMD_BYTES);
            ByteBuffer commands = vanillaIndirectRing.scratch(bytes);
            group.writeStaticCommands(commands);
            return vanillaIndirectRing.upload(frame, commands, bytes, CMD_BYTES);
        }

        private void drawRegions(VanillaRenderGroup group, boolean indirect, long commandOffset) {
            if (group.staticByRegion == null) return;
            if (indirect) glBindBuffer(GL_DRAW_INDIRECT_BUFFER, vanillaIndirectRing.currentBuffer());
            for (var batches : group.staticByRegion.values()) {
                VANILLA_TRANSFORMS.place(Pose.IDENTITY, batches.getFirst().localOrigin, eye);
                if (indirect) {
                    glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT,
                            commandOffset, batches.size(), CMD_BYTES);
                    commandOffset += (long) batches.size() * CMD_BYTES;
                } else {
                    for (int i = 0; i < batches.size(); i++) drawBatch(batches.get(i));
                }
            }
        }

        private void drawMoving(List<PreparedVanillaDraw> draws, boolean mirrored) {
            if (draws == null || draws.isEmpty()) return;
            if (mirrored) glFrontFace(GL_CW);
            try {
                for (int i = 0; i < draws.size(); i++) {
                    PreparedVanillaDraw draw = draws.get(i);
                    VANILLA_TRANSFORMS.place(draw.pose, draw.batch.localOrigin, eye);
                    drawBatch(draw.batch);
                }
            } finally {
                if (mirrored) glFrontFace(GL_CCW);
            }
        }

        private static void drawBatch(VanillaBatch batch) {
            glDrawElementsBaseVertex(GL_TRIANGLES, batch.quadCount * 6, GL_UNSIGNED_INT, 0L, batch.arenaFirst);
        }
    }

    private static void drawDemoLamps(Object view, Pass pass, RendererBackend.Snapshot scene, Vec eye, Matrix4f modelView) {
        var ownership = engine().ownership();
        if (ownership.hasExternalAssignments()) {
            var key = new Key(view, pass, 0, "lamp markers");
            ownership.assignDefault(key, Owner.HEXIE);
            ownership.submit(key, Owner.HEXIE, () -> lamps(scene, eye, modelView));
        } else {
            lamps(scene, eye, modelView);
            ownership.recordFastHexieSubmitted(1);
        }
    }

    private static void lamps(RendererBackend.Snapshot scene, Vec eye, Matrix4f modelView) {
        var matrix = RenderSystem.getModelViewStack();
        matrix.pushMatrix().set(modelView);
        RenderSystem.applyModelViewMatrix();
        try (var memory = new ByteBufferBuilder(4096)) {
            var buffers = MultiBufferSource.immediate(memory);
            var type = RenderType.entityCutoutNoCull(WHITE);
            var consumer = buffers.getBuffer(type);
            for (var lamp : scene.frame().lights()) {
                if (lamp.ownerGroup() != 0L && lamp.ownerGroup() != 1L) continue;
                var ownerPose = scene.world().get(lamp.ownerGroup());
                if (ownerPose == null) continue;
                var p = ownerPose.apply(lamp.localPosition()).minus(eye);
                for (int axis = 0; axis < 3; axis++) {
                    var u = new Vec(axis == 0 ? .09 : 0, axis == 1 ? .09 : 0, axis == 2 ? .09 : 0);
                    var v = new Vec(u.z(), u.x(), u.y());
                    var normal = u.cross(v).times(1 / (.09 * .09));
                    for (var corner : new Vec[]{p.minus(u).minus(v), p.plus(u).minus(v), p.plus(u).plus(v), p.minus(u).plus(v)})
                        vertex(consumer, corner, normal, 0xffffbd52, 0, 0, LightTexture.FULL_BRIGHT);
                }
            }
            buffers.endBatch(type);
        } finally {
            matrix.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static int probeLight(ClientLevel world, Long2IntOpenHashMap cache, BlockPos.MutableBlockPos probe,
                                  int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        // Do not alias positions outside the range of Minecraft's packed coordinates.
        if (BlockPos.getX(key) != x || BlockPos.getY(key) != y || BlockPos.getZ(key) != z) {
            return LevelRenderer.getLightColor(world, probe.set(x, y, z));
        }
        int light = cache.get(key);
        if (light == Integer.MIN_VALUE) {
            light = LevelRenderer.getLightColor(world, probe.set(x, y, z));
            // Do not grow the map indefinitely when hundreds of cars enter at once.
            if (cache.size() < 6000) cache.put(key, light);
        }
        return light;
    }

    /** Continuous trilinear light field for macOS & non-Sodium BASIC-tier fallback (zero per-vertex BlockPos allocations). */
    private static int trilinearLightAt(ClientLevel world, Long2IntOpenHashMap cache, BlockPos.MutableBlockPos probe,
                                        double x, double y, double z, double energy) {
        if (world == null) return LightTexture.FULL_BRIGHT;
        x -= 0.5; y -= 0.5; z -= 0.5;
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        double fx = x - bx, fy = y - by, fz = z - bz, block = 0, sky = 0;
        for (int dx = 0; dx < 2; dx++) {
            double wx = dx == 0 ? 1 - fx : fx;
            int gx = bx + dx;
            for (int dy = 0; dy < 2; dy++) {
                double wxy = wx * (dy == 0 ? 1 - fy : fy);
                int gy = by + dy;
                for (int dz = 0; dz < 2; dz++) {
                    int gz = bz + dz;
                    int l = probeLight(world, cache, probe, gx, gy, gz);
                    double weight = wxy * (dz == 0 ? 1 - fz : fz);
                    block += (l & 65535) * weight;
                    sky += (l >>> 16) * weight;
                }
            }
        }
        int light = (int) Math.round(block) | ((int) Math.round(sky) << 16);
        if (energy > 0) {
            light = LightTexture.pack(Math.max(LightTexture.block(light), (int) (15 * Math.min(1, energy))),
                    LightTexture.sky(light));
        }
        return light;
    }

    private static int shade(int base, double energy, int alpha) {
        int r = Math.min(255, (int) ((base >> 16) + 125 * energy));
        int g = Math.min(255, (int) ((base >> 8 & 255) + 85 * energy));
        int b = Math.min(255, (int) ((base & 255) + 35 * energy));
        return alpha << 24 | r << 16 | g << 8 | b;
    }

    private static void vertex(VertexConsumer c, Vec p, Vec n, int color, float u, float v, int light) {
        var vc = c.addVertex((float) p.x(), (float) p.y(), (float) p.z()).setColor(color).setUv(u, v);
        vc.setOverlay(OverlayTexture.NO_OVERLAY);
        vc.setLight(light).setNormal((float) n.x(), (float) n.y(), (float) n.z());
    }
}
