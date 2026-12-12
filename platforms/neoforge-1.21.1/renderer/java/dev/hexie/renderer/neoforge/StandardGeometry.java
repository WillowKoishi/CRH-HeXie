package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.hexie.renderer.*;
import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.mc.ViewPassOwnership.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import dev.hexie.renderer.parse.MeshDiskCache;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;

import static dev.hexie.renderer.mc.ClientRenderState.engine;
import static org.lwjgl.opengl.GL45C.*;

final class StandardGeometry {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final ResourceLocation WHITE_BLOCK_SPRITE = ResourceLocation.fromNamespaceAndPath("hexie", "block/white_pixel");
    private static final ResourceLocation WINDOW_GLASS_ALPHA_SPRITE = ResourceLocation.fromNamespaceAndPath("hexie", "block/window_glass_alpha");
    private static final ResourceLocation GRATE = ResourceLocation.withDefaultNamespace("textures/block/iron_bars.png");
    private static float[] cachedWhiteBlockUv;
    private static float[] cachedWindowGlassAtlasBounds;
    private static final float[] IDENTITY_3X3 = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    static final int FLOATS_PER_VERTEX = 14;
    private static final int INSTANCE_BYTES = 48; // 3 x vec4 (mat3 linear + vec3 drawOffset)
    static final int STYLE_BYTES = InstanceStyle.STD430_BYTES; // 64B (4 x vec4 optional InstanceStyle)
    private static final int STATIC_REGION_SIZE = 128;
    private static final String FORWARD_PROGRAM_NAME = "standard_geometry_forward";

    static final String VERTEX_SHADER = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        layout(location = 1) in vec3 a_Normal;
        layout(location = 2) in vec2 a_Uv;
        layout(location = 3) in vec4 a_Color;
        layout(location = 4) in vec2 a_Light;
        layout(location = 5) in vec4 i_Col0;
        layout(location = 6) in vec4 i_Col1;
        layout(location = 7) in vec4 i_Col2;
        layout(location = 8) in vec4 i_Tint;
        layout(location = 9) in vec4 i_UvRect;
        layout(location = 10) in vec4 i_LightCutout;
        layout(location = 11) in vec4 i_ShaderParams;
        uniform mat4 u_ModelView;
        uniform mat4 u_Projection;
        out vec3 v_Pos;
        out vec3 v_Normal;
        out vec2 v_Uv;
        out vec4 v_Color;
        out vec2 v_Light;
        flat out vec4 v_StyleMeta;
        flat out vec4 v_ShaderParams;
        void main() {
            mat3 groupRot = mat3(i_Col0.xyz, i_Col1.xyz, i_Col2.xyz);
            vec3 drawOffset = vec3(i_Col0.w, i_Col1.w, i_Col2.w);
            vec3 relPos = groupRot * a_Pos + drawOffset;
            v_Pos = relPos;
            mat3 cof = mat3(
                cross(groupRot[1], groupRot[2]),
                cross(groupRot[2], groupRot[0]),
                cross(groupRot[0], groupRot[1])
            );
            float det = dot(groupRot[0], cof[0]);
            float nSign = det < 0.0 ? -1.0 : 1.0;
            vec3 wn = (cof * a_Normal) * nSign;
            float wnLen2 = dot(wn, wn);
            v_Normal = wnLen2 > 1e-12 ? wn * inversesqrt(wnLen2) : a_Normal;
            v_Uv = a_Uv * i_UvRect.zw + i_UvRect.xy;
            v_Color = a_Color * i_Tint;
            v_Light = a_Light;
            v_StyleMeta = i_LightCutout;
            v_ShaderParams = i_ShaderParams;
            gl_Position = u_Projection * (u_ModelView * vec4(relPos, 1.0));
        }
        """;

    static final String FRAGMENT_SHADER = """
        #version 450 core
        #ifdef GL_ARB_shader_storage_buffer_object
        #extension GL_ARB_shader_storage_buffer_object : enable
        #endif
        in vec3 v_Pos;
        in vec3 v_Normal;
        in vec2 v_Uv;
        in vec4 v_Color;
        in vec2 v_Light;
        flat in vec4 v_StyleMeta;
        flat in vec4 v_ShaderParams;
        uniform sampler2D u_Tex;
        layout(binding = 3) uniform sampler3D u_Volume;
        layout(binding = 2) uniform sampler2D u_Lightmap;
        uniform vec3 u_VolumeOrigin, u_VolumeSize;
        uniform int u_Cutout;
        uniform int u_Translucent;
        uniform float u_FogStart;
        uniform float u_FogEnd;
        uniform vec4 u_FogColor;
        layout(location = 0) out vec4 fragColor;
        """ + ForwardLight.FRAGMENT + """
        void main() {
            vec4 tex = texture(u_Tex, v_Uv);
            float baseAlpha = tex.a * v_Color.a;
            float cutoutThresh = v_StyleMeta.w >= 0.0 ? v_StyleMeta.w : 0.5;
            if ((u_Cutout != 0 || v_StyleMeta.w >= 0.0) && baseAlpha < cutoutThresh) discard;
            vec3 rawAlbedo = tex.rgb * v_Color.rgb;
            vec3 nrm = normalize(gl_FrontFacing ? v_Normal : -v_Normal);
            vec3 n2 = nrm * nrm;
            float mcShade = clamp(n2.x * 0.6 + n2.y * (nrm.y >= 0.0 ? 1.0 : 0.5) + n2.z * 0.8, 0.5, 1.0);
            vec3 albedo = rawAlbedo * mcShade;
            vec2 light = v_Light;
            if (u_VolumeSize.x > 0.0) {
                vec3 cell = v_Pos + nrm * 0.46 - u_VolumeOrigin;
                vec3 edge = min(cell, u_VolumeSize - cell);
                float weight = smoothstep(0.0, 16.0, min(edge.x, min(edge.y, edge.z)));
                light = mix(light, texture(u_Volume, clamp(cell / u_VolumeSize, vec3(0.002), vec3(0.998))).rg, weight);
            }
            bool hasBlockOverride = v_StyleMeta.y >= 0.0;
            bool hasSkyOverride = v_StyleMeta.z >= 0.0;
            if (hasBlockOverride) light.x = clamp(v_StyleMeta.y, 0.0, 1.0);
            if (hasSkyOverride) light.y = clamp(v_StyleMeta.z, 0.0, 1.0);
            float hexieLocal = smoothstep(124.0, 108.0, length(v_Pos));
            float blockScale = (hexieEnabled != 0 && !hasBlockOverride) ? mix(1.0, 0.0, hexieLocal) : 1.0;
            vec2 uv = (light * vec2(blockScale, 1.0) * 15.0 + 0.5) / 16.0;
            vec3 vanillaLight = texture(u_Lightmap, uv).rgb;
            if (u_Translucent == 2 && baseAlpha < 0.004) discard;
            float specStrength = v_ShaderParams.x != 0.0 ? clamp(0.30 + v_ShaderParams.x, 0.0, 1.0) : 0.30;
            vec4 shaded = u_Translucent == 1
                    ? hexieShadeGlass(v_Pos, albedo, baseAlpha, nrm, vanillaLight, light.y)
                    : vec4(hexieShadeSurface(v_Pos, albedo, nrm, vanillaLight, light.y, specStrength), baseAlpha);
            vec3 color = shaded.rgb;
            float emissive = max(0.0, v_StyleMeta.x);
            if (emissive > 0.0) {
                color = mix(color, rawAlbedo, min(emissive, 1.0));
                if (emissive > 1.0) {
                    color += rawAlbedo * (emissive - 1.0);
                }
            }
            if (v_ShaderParams.z != 0.0) {
                color = max(vec3(0.0), color * max(0.0, 1.0 + v_ShaderParams.z));
            }
            if (v_ShaderParams.w != 0.0) {
                float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
                color = max(vec3(0.0), mix(vec3(luma), color, max(0.0, 1.0 + v_ShaderParams.w)));
            }
            if (u_FogEnd > u_FogStart) {
                float dist = length(v_Pos);
                float fogFactor = v_ShaderParams.y > 0.0 ? clamp(1.0 - v_ShaderParams.y, 0.0, 1.0) : 1.0;
                float f = clamp((dist - u_FogStart) / (u_FogEnd - u_FogStart), 0.0, 1.0) * u_FogColor.a * fogFactor;
                color = mix(color, u_FogColor.rgb, f);
            }
            fragColor = vec4(color, shaded.a);
        }
        """;

    private static int program, vao;
    private static boolean styleBindingEnabled;
    private static int locTex, locVolume, locLightmap, locCutout, locTranslucent, locModelView, locProjection, locFogStart, locFogEnd, locFogColor;
    private static int locVolumeOrigin, locVolumeSize;
    private static final float[] MAT_MV = new float[16];
    private static final float[] MAT_PROJ = new float[16];
    private static final float[] MAT_GROUP_ROT = new float[9];
    private static final float[] MAT_GROUP_NORMAL = new float[9];
    private static final Set<Long> IRIS_DEFORMED_FALLBACK = new HashSet<>(16);
    private static final List<PassEntry> FULL_FALLBACK_SCRATCH = new ArrayList<>(32);
    private static float[] vertexScratch = new float[0];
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

    private record GpuContentKey(long h1, long h2, int uvMode) {}

    // Strong content-addressed resident GPU geometry pool + O(1) identity fast path (zero WeakHashMap eviction/leaks!)
    private static final Map<GpuContentKey, SharedGpuMesh> RESIDENT_GPU_BY_CONTENT = new HashMap<>(2048);
    private static final Map<CompiledMesh, Map<Integer, SharedGpuMesh>> SHARED_GPU_MESHES = new IdentityHashMap<>(2048);
    private static final ConcurrentLinkedQueue<CompiledMesh> GPU_PREWARM_QUEUE = new ConcurrentLinkedQueue<>();
    private static final Set<CompiledMesh> GPU_PREWARM_SEEN = java.util.Collections.newSetFromMap(new IdentityHashMap<>(2048));
    private static final long MAX_PREWARM_GPU_BYTES = 256L * 1024L * 1024L;
    private static long residentGpuBytes = 0L;
    private static int[] seqIndexScratch = new int[0];

    static {
        MeshDiskCache.setCompiledReadyListener(StandardGeometry::enqueueGpuPrewarm);
    }

    static void enqueueGpuPrewarm(CompiledMesh compiled) {
        if (compiled == null || compiled.isEmpty()) return;
        synchronized (GPU_PREWARM_SEEN) {
            if (!GPU_PREWARM_SEEN.add(compiled)) return;
        }
        IndexedLodMesh.prewarmAsync(compiled);
        GPU_PREWARM_QUEUE.add(compiled);
    }

    /**
     * Budgeted non-blocking GL-thread GPU pre-upload of compiled mod blocks &amp; persisted custom meshes:
     * runs on title screen &amp; world frames so blocks sit resident in {@code fullArena}/{@code fullIndexArena}
     * before first sight (0 CPU stall, 0 chunk-entry upload spike).
     */
    static void pumpGpuPrewarm(long budgetNs) {
        if (GPU_PREWARM_QUEUE.isEmpty() || residentGpuBytes >= MAX_PREWARM_GPU_BYTES) return;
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
                    anyDeferred = true;
                    continue;
                }
                uploadIndexedSharedGpuMesh(compiled, sub.start(), sub.materialId(), warm);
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
            arena.dispose();
        }
    }

    private static final Map<VertexFormat, VanillaArena> VANILLA_ARENAS = new java.util.IdentityHashMap<>();
    private static PooledMeshArena.SharedQuadIbo sharedQuadIbo;
    private static PooledMeshArena.StreamingRingBuffer vanillaIndirectRing;

    // Pre-bucketed per-pass submesh lists (incrementally cached per group; flat/vanilla lists built lazily on demand!)
    record PassEntry(long group, RendererBackend.Section section, RendererBackend.Submesh mesh,
                     CompiledMesh sharedCompiled, Pose localPose, int instanceIdx) {}
    static final class GroupBucketCache {
        private static final PassEntry[] EMPTY_ENTRIES = new PassEntry[0];
        final long groupId;
        final Long boxedGroupId;
        final RendererBackend.Section section;
        final PassEntry[] solid;
        final PassEntry[] cutout;
        final PassEntry[] translucent;

        GroupBucketCache(Long boxedGroupId, RendererBackend.Section section,
                         PassEntry[] solid, PassEntry[] cutout, PassEntry[] translucent) {
            this.groupId = boxedGroupId.longValue();
            this.boxedGroupId = boxedGroupId;
            this.section = section;
            this.solid = solid != null && solid.length > 0 ? solid : EMPTY_ENTRIES;
            this.cutout = cutout != null && cutout.length > 0 ? cutout : EMPTY_ENTRIES;
            this.translucent = translucent != null && translucent.length > 0 ? translucent : EMPTY_ENTRIES;
        }

        PassEntry[] entriesForLayer(int layerIdx) {
            return switch (layerIdx) {
                case 1 -> cutout;
                case 2 -> translucent;
                default -> solid;
            };
        }
    }
    private record VanillaMeshSlice(CompiledMesh compiled, RendererBackend.Submesh mesh, Pose localPose) {}
    private static final class VanillaPassEntry {
        final long group;
        final RendererBackend.Section section;
        final String material;
        final int instanceIdx;
        final int start;
        final RendererBackend.Submesh singleMesh;
        final CompiledMesh singleCompiled;
        final Pose singleLocalPose;
        final List<VanillaMeshSlice> mergedSlices;
        private VanillaBatchKey keyBlock0, keyBlock1, keyEnt0, keyEnt1;

        VanillaPassEntry(long group, RendererBackend.Section section, String material,
                         int instanceIdx, int start,
                         RendererBackend.Submesh singleMesh, CompiledMesh singleCompiled,
                         Pose singleLocalPose, List<VanillaMeshSlice> mergedSlices) {
            this.group = group;
            this.section = section;
            this.material = material;
            this.instanceIdx = instanceIdx;
            this.start = start;
            this.singleMesh = singleMesh;
            this.singleCompiled = singleCompiled;
            this.singleLocalPose = singleLocalPose;
            this.mergedSlices = mergedSlices;
        }

        VanillaBatchKey batchKey(boolean useBlockFormat, boolean useLod1) {
            if (useBlockFormat) {
                if (useLod1) {
                    VanillaBatchKey k = keyBlock1;
                    if (k == null) keyBlock1 = k = new VanillaBatchKey(group, instanceIdx, start, material, true, true);
                    return k;
                }
                VanillaBatchKey k = keyBlock0;
                if (k == null) keyBlock0 = k = new VanillaBatchKey(group, instanceIdx, start, material, true, false);
                return k;
            }
            if (useLod1) {
                VanillaBatchKey k = keyEnt1;
                if (k == null) keyEnt1 = k = new VanillaBatchKey(group, instanceIdx, start, material, false, true);
                return k;
            }
            VanillaBatchKey k = keyEnt0;
            if (k == null) keyEnt0 = k = new VanillaBatchKey(group, instanceIdx, start, material, false, false);
            return k;
        }
    }
    private static final VanillaPassEntry[] EMPTY_VANILLA_ENTRIES = new VanillaPassEntry[0];
    private static final class VanillaGroupBucketCache {
        final RendererBackend.Section section;
        final VanillaPassEntry[] solid;
        final VanillaPassEntry[] cutout;
        final VanillaPassEntry[] translucent;

        VanillaGroupBucketCache(RendererBackend.Section section,
                                VanillaPassEntry[] solid, VanillaPassEntry[] cutout, VanillaPassEntry[] translucent) {
            this.section = section;
            this.solid = solid != null && solid.length > 0 ? solid : EMPTY_VANILLA_ENTRIES;
            this.cutout = cutout != null && cutout.length > 0 ? cutout : EMPTY_VANILLA_ENTRIES;
            this.translucent = translucent != null && translucent.length > 0 ? translucent : EMPTY_VANILLA_ENTRIES;
        }
    }
    private static long bucketSectionsVersion = Long.MIN_VALUE;
    private static long bucketChangeSeq = -1L;
    private static long bucketClearGen = Long.MIN_VALUE;
    private static boolean allGroupArraysDirty = true;
    private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet bucketChangedScratch =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(64);
    private static long flatBucketsVersion = Long.MIN_VALUE;
    private static long vanillaBucketsVersion = Long.MIN_VALUE;
    private static long vanillaChangeSeq = -1L;
    private static long vanillaClearGen = Long.MIN_VALUE;
    private static final Map<Long, GroupBucketCache> GROUP_BUCKET_CACHE = new LinkedHashMap<>();
    private static final Map<Long, VanillaGroupBucketCache> VANILLA_GROUP_BUCKET_CACHE = new LinkedHashMap<>();
    private static final List<PassEntry> SOLID_ENTRIES = new ArrayList<>();
    private static final List<PassEntry> CUTOUT_ENTRIES = new ArrayList<>();
    private static final List<PassEntry> TRANSLUCENT_ENTRIES = new ArrayList<>();
    private static Long[] allGroupIds = new Long[0];
    private static int[] allGroupOpaqueCounts = new int[0], allGroupTransCounts = new int[0];
    private static Map<Long, Pose> lastExpectWorldRef;
    private static long lastExpectSectionsVer = Long.MIN_VALUE;
    private static int lastExpectOpaqueCount;
    private static int lastExpectTransCount;
    private static final List<VanillaPassEntry> VANILLA_SOLID_ENTRIES = new ArrayList<>();
    private static final List<VanillaPassEntry> VANILLA_CUTOUT_ENTRIES = new ArrayList<>();
    private static final List<VanillaPassEntry> VANILLA_TRANSLUCENT_ENTRIES = new ArrayList<>();
    private static final float[] MAT_SLICE_ROT = new float[9];
    private static final float[] MAT_SLICE_NORMAL = new float[9];
    private static long lastStaticEvictVersion = Long.MIN_VALUE;
    private static long lastVanillaEvictVersion = Long.MIN_VALUE;

    private record BatchKey(long group, int instanceIdx, int start, String material) {}

    private static final class StaticBatch {
        int arenaFirst = -1;
        int arenaCap;
        int iboFirst = -1;
        int iboCap;
        int vertexCount;
        RendererBackend.Section section;
        List<Triangle> bakedDeform;
        List<Vec> bakedDeformNormals;
        long volumeRevision = Long.MIN_VALUE;
        long bakedTick = Long.MIN_VALUE;
        boolean hadZeroLight;
        int zeroRetries;
        Vec localOrigin = Vec.ZERO;
        float centerX, centerY, centerZ, radius;
        boolean hasBounds;
    }

    private static final Map<BatchKey, StaticBatch> STATIC_BATCHES = new HashMap<>();

    record SubmeshTag(String material, int start) {}

    // Shared across main + shadow passes; useLod1 gives fallback shadow pass & distant (>48m) carriages seam-locked LOD1!
    private record VanillaBatchKey(long group, int instanceIdx, int start, String material, boolean blockFormat, boolean useLod1) {}
    private static final int VANILLA_LOD1_MIN_TRIS = 1500;
    private static final double VANILLA_LOD1_DIST_SQ = 48.0 * 48.0;
    private static final int MAX_VANILLA_RELIGHTS_PER_FRAME = 1;

    private static final class VanillaBatch {
        VanillaArena arena;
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
        int[] baseWords;
        float[] localPosNorm;
        long[] fixedLightQuadBits;
        boolean canFastUniformPatch;
        boolean hasBounds;
        boolean allZeroLight;
        int zeroRetries;
        boolean empty;
    }

    private record PreparedDraw(int baseVertex, int firstIndex, int indexCount, Vec localOrigin,
                                Pose pose, InstanceStyle style, boolean flipsWinding) {}
    private record IndirectSubgroup(int texId, boolean styled, boolean mirrored, int cmdFirst, int cmdCount) {}
    private record PreparedVanillaDraw(VanillaBatch batch, Pose pose) {}
    private record VanillaTypeArenaKey(RenderType type, VanillaArena arena) {}

    private static final class VanillaRenderGroup {
        final RenderType type;
        final VanillaArena arena;
        final boolean noCull;
        Map<Long, List<VanillaBatch>> staticByRegion;
        List<PreparedVanillaDraw> dynamicDraws;
        List<PreparedVanillaDraw> mirroredDynamicDraws;

        VanillaRenderGroup(RenderType type, VanillaArena arena, boolean noCull) {
            this.type = type;
            this.arena = arena;
            this.noCull = noCull;
        }

        void addStatic(VanillaBatch b) {
            if (staticByRegion == null) staticByRegion = new LinkedHashMap<>();
            staticByRegion.computeIfAbsent(b.regionKey, k -> new ArrayList<>()).add(b);
        }

        void addDynamic(VanillaBatch b, Pose pose, boolean flipsWinding) {
            if (flipsWinding) {
                if (mirroredDynamicDraws == null) mirroredDynamicDraws = new ArrayList<>();
                mirroredDynamicDraws.add(new PreparedVanillaDraw(b, pose));
            } else {
                if (dynamicDraws == null) dynamicDraws = new ArrayList<>();
                dynamicDraws.add(new PreparedVanillaDraw(b, pose));
            }
        }

        boolean isEmpty() {
            return (staticByRegion == null || staticByRegion.isEmpty())
                    && (dynamicDraws == null || dynamicDraws.isEmpty())
                    && (mirroredDynamicDraws == null || mirroredDynamicDraws.isEmpty());
        }
    }

    private static final Map<VanillaBatchKey, VanillaBatch> VANILLA_BATCHES = new HashMap<>();
    private static final Long2IntOpenHashMap VANILLA_LIGHT_CACHE = new Long2IntOpenHashMap(512);
    private static final BlockPos.MutableBlockPos VANILLA_PROBE = new BlockPos.MutableBlockPos();
    private static final float[] FRUSTUM_PLANES = new float[24];
    private static final Matrix4f SCRATCH_CLIP = new Matrix4f();
    private static final Matrix4f SCRATCH_MV = new Matrix4f();
    private static final Matrix4f SCRATCH_INV = new Matrix4f();
    private static final Matrix4f SCRATCH_LOCAL_MAT = new Matrix4f();
    private static final Matrix3f SCRATCH_NORMAL = new Matrix3f();
    private static final Matrix3f SCRATCH_BASE_NORMAL = new Matrix3f();
    private static final Matrix3f SCRATCH_LOCAL_NORMAL = new Matrix3f();
    private static final Quaternionf SCRATCH_QUAT = new Quaternionf();
    private static final org.joml.Vector3f SCRATCH_VEC3 = new org.joml.Vector3f();
    private static int[] lightGridScratch = new int[0];
    private static int lightGridX0, lightGridY0, lightGridZ0, lightGridSx, lightGridSy, lightGridSz;
    private static boolean lightGridValid;
    private static boolean lightGridUniform;
    private static int lightGridUniformVal;
    private static long vanillaLightCacheFrame = Long.MIN_VALUE;
    private static int vanillaRelightsThisFrame;
    private static String lastVanillaFormatKey = "";

    static {
        VANILLA_LIGHT_CACHE.defaultReturnValue(Integer.MIN_VALUE);
    }

    private static final class CachedImage {
        ImageSource source;
        Object immutablePixels;
        long revision = Long.MIN_VALUE;
        ResourceLocation location;
        DynamicTexture texture;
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
        if (imageUploadScratch == null || imageUploadScratch.capacity() < totalBytes) {
            int nextCap = Math.max(totalBytes, imageUploadScratch == null ? 65536 : imageUploadScratch.capacity() * 2);
            imageUploadScratch = imageUploadScratch == null
                    ? MemoryUtil.memAlloc(nextCap)
                    : MemoryUtil.memRealloc(imageUploadScratch, nextCap);
        }
        ByteBuffer dst = imageUploadScratch;
        dst.clear();
        ByteBuffer src = lease.pixels();
        boolean topDown = lease.rows() == ImageSource.RowOrder.TOP_DOWN;
        if (topDown && stride == rowBytes) {
            if (src.hasArray()) {
                dst.put(src.array(), src.arrayOffset() + src.position(), totalBytes);
            } else {
                int basePos = src.position();
                src.limit(basePos + totalBytes);
                dst.put(src);
            }
        } else if (src.hasArray()) {
            byte[] arr = src.array();
            int baseOff = src.arrayOffset() + src.position();
            for (int y = 0; y < h; y++) {
                int srcRow = topDown ? y : (h - 1 - y);
                dst.put(arr, baseOff + srcRow * stride, rowBytes);
            }
        } else {
            int basePos = src.position();
            for (int y = 0; y < h; y++) {
                int srcRow = topDown ? y : (h - 1 - y);
                int off = basePos + srcRow * stride;
                src.limit(off + rowBytes).position(off);
                dst.put(src);
            }
        }
        dst.flip();
        return dst;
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
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, upload);
    }

    /**
     * Synchronizes a single cached decal texture against its {@link ImageSource}.
     * Returns {@code false} iff the image source has been tombstoned with {@link ImageSource.Removed}
     * and the entry has been released and should be removed from {@link #IMAGE_CACHE}.
     */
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
                int prevActiveTex = GlStateManager._getActiveTexture();
                RenderSystem.activeTexture(GL_TEXTURE0);
                int prevTex2d = glGetInteger(GL_TEXTURE_BINDING_2D);
                try {
                    if (entry.texture != null && entry.location != null && entry.width == w && entry.height == h) {
                        // Fast zero-alloc in-place upload: preserves GL texture ID, ResourceLocation, and all buckets!
                        entry.texture.bind();
                        uploadRgbaSubImage(w, h, upload);
                        if (isDynamic) {
                            if (!entry.dynamicSurface) {
                                entry.dynamicSurface = true;
                                entry.mipLevels = 0;
                                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
                                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, 0);
                                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                            }
                        } else if (entry.dynamicSurface) {
                            int mipLevels = Math.min(5, 31 - Integer.numberOfLeadingZeros(Math.max(1, Math.min(w, h))));
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, mipLevels);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, mipLevels);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                                    mipLevels > 0 ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                            if (mipLevels > 0) {
                                glGenerateMipmap(GL_TEXTURE_2D);
                            }
                            applyAnisotropy();
                            entry.mipLevels = mipLevels;
                            entry.dynamicSurface = false;
                        } else if (entry.mipLevels > 0) {
                            glGenerateMipmap(GL_TEXTURE_2D);
                        }
                        entry.source = src;
                        entry.revision = lease.revision();
                        entry.lastUpdateFrame = curFrame;
                        entry.lastUpdateNanos = nowNs;
                    entry.immutablePixels = pixels;
                    } else {
                        if (entry.location != null || entry.texture != null) {
                            releaseCachedImage(entry, tm);
                        }
                        DynamicTexture tex = new DynamicTexture(w, h, false) {
                            @Override
                            public void close() {
                                super.close();
                                releaseId();
                            }
                        };
                        NativeImage unused = tex.getPixels();
                        if (unused != null) {
                            tex.setPixels(null);
                            unused.close();
                        }
                        tex.bind();
                        uploadRgbaSubImage(w, h, upload);
                        if (isDynamic) {
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, 0);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                            entry.mipLevels = 0;
                            entry.dynamicSurface = true;
                        } else {
                            int mipLevels = Math.min(5, 31 - Integer.numberOfLeadingZeros(Math.max(1, Math.min(w, h))));
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, mipLevels);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, mipLevels);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                                    mipLevels > 0 ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
                            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                            if (mipLevels > 0) {
                                glGenerateMipmap(GL_TEXTURE_2D);
                            }
                            applyAnisotropy();
                            entry.mipLevels = mipLevels;
                            entry.dynamicSurface = false;
                        }
                        String safe = id.replaceAll("[^a-z0-9_.-]", "_");
                        entry.source = src;
                        entry.location = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/decal_" + safe);
                        entry.texture = tex;
                        entry.width = w;
                        entry.height = h;
                        tm.register(entry.location, entry.texture);
                        entry.revision = lease.revision();
                        entry.lastUpdateFrame = curFrame;
                        entry.lastUpdateNanos = nowNs;
                    entry.immutablePixels = pixels;
                        dynamicTextureRevision++;
                    }
                } finally {
                    RenderSystem.activeTexture(GL_TEXTURE0);
                    RenderSystem.bindTexture(prevTex2d);
                    RenderSystem.activeTexture(prevActiveTex);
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

    static void dispose() {
        ForwardLight.invalidatePrograms();
        IrisInstancedGeometry.dispose();
        FullInstancedGeometry.dispose();
        if (program != 0) glDeleteProgram(program);
        if (vao != 0) glDeleteVertexArrays(vao);
        STATIC_BATCHES.clear();
        SHARED_GPU_MESHES.clear();
        RESIDENT_GPU_BY_CONTENT.clear();
        residentGpuBytes = 0L;
        synchronized (GPU_PREWARM_SEEN) {
            GPU_PREWARM_SEEN.clear();
        }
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
        GROUP_BUCKET_CACHE.clear();
        SOLID_ENTRIES.clear();
        CUTOUT_ENTRIES.clear();
        TRANSLUCENT_ENTRIES.clear();
        allGroupIds = new Long[0];
        allGroupOpaqueCounts = allGroupTransCounts = new int[0];
        lastExpectWorldRef = null;
        lastExpectSectionsVer = Long.MIN_VALUE;
        VANILLA_GROUP_BUCKET_CACHE.clear();
        VANILLA_SOLID_ENTRIES.clear();
        VANILLA_CUTOUT_ENTRIES.clear();
        VANILLA_TRANSLUCENT_ENTRIES.clear();
        bucketSectionsVersion = Long.MIN_VALUE;
        bucketChangeSeq = -1L;
        bucketClearGen = Long.MIN_VALUE;
        allGroupArraysDirty = true;
        flatBucketsVersion = Long.MIN_VALUE;
        vanillaBucketsVersion = Long.MIN_VALUE;
        vanillaChangeSeq = -1L;
        vanillaClearGen = Long.MIN_VALUE;
        lastStaticEvictVersion = Long.MIN_VALUE;
        lastVanillaEvictVersion = Long.MIN_VALUE;
        VANILLA_LIGHT_CACHE.clear();
        vanillaLightCacheFrame = Long.MIN_VALUE;
        lastVanillaFormatKey = "";
        cachedWhiteBlockUv = null;
        cachedWindowGlassAtlasBounds = null;
        program = 0;
        vao = 0;
        vertexScratch = new float[0];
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
                    GROUP_BUCKET_CACHE.remove(boxedGroup);
                } else {
                    GroupBucketCache cached = GROUP_BUCKET_CACHE.get(boxedGroup);
                    if (cached == null || cached.section != section) {
                        GROUP_BUCKET_CACHE.put(boxedGroup, buildGroupBucket(boxedGroup, section));
                    }
                }
            }
        } else {
            bucketClearGen = curClearGen;
            bucketChangeSeq = eng.currentChangeLogSeq();
            if (!GROUP_BUCKET_CACHE.isEmpty()) {
                GROUP_BUCKET_CACHE.keySet().removeIf(gid -> !sections.containsKey(gid));
            }
            for (var entry : sections.entrySet()) {
                Long boxedGroup = entry.getKey();
                var section = entry.getValue();
                GroupBucketCache cached = GROUP_BUCKET_CACHE.get(boxedGroup);
                if (cached == null || cached.section != section) {
                    GROUP_BUCKET_CACHE.put(boxedGroup, buildGroupBucket(boxedGroup, section));
                }
            }
        }

        allGroupArraysDirty = true;
        lastExpectWorldRef = null;
        lastExpectSectionsVer = Long.MIN_VALUE;
    }

    private static void ensureAllGroupArrays() {
        if (!allGroupArraysDirty) return;
        allGroupArraysDirty = false;
        int totalGroups = GROUP_BUCKET_CACHE.size();
        allGroupIds = new Long[totalGroups];
        allGroupOpaqueCounts = new int[totalGroups];
        allGroupTransCounts = new int[totalGroups];
        int gi = 0;
        for (var gc : GROUP_BUCKET_CACHE.values()) {
            allGroupIds[gi] = gc.boxedGroupId;
            allGroupOpaqueCounts[gi] = gc.solid.length + gc.cutout.length;
            allGroupTransCounts[gi] = gc.translucent.length;
            gi++;
        }
    }

    private static GroupBucketCache buildGroupBucket(Long boxedGroup, RendererBackend.Section section) {
        long group = boxedGroup.longValue();
        List<PassEntry> sList = null, cList = null, tList = null;
        var sharedInsts = section.sharedInstances();
        if (!sharedInsts.isEmpty()) {
            for (int idx = 0, isz = sharedInsts.size(); idx < isz; idx++) {
                var inst = sharedInsts.get(idx);
                CompiledMesh cm = inst.mesh();
                Pose lp = inst.localPose();
                InstanceStyle instStyle = inst.style();
                for (var sub : cm.submeshes()) {
                    if (sub.start() == sub.end()) continue;
                    var mesh = new RendererBackend.Submesh(
                            sub.materialId(), sub.start(), sub.end(), sub.argb(),
                            sub.translucent() || instStyle.isTranslucentTint(), instStyle);
                    var pe = new PassEntry(group, section, mesh, cm, lp, idx);
                    Pass base = layer(mesh, false);
                    if (base == Pass.TRANSLUCENT) {
                        if (tList == null) tList = new ArrayList<>(4);
                        tList.add(pe);
                    } else if (base == Pass.CUTOUT) {
                        if (cList == null) cList = new ArrayList<>(4);
                        cList.add(pe);
                    } else {
                        if (sList == null) sList = new ArrayList<>(8);
                        sList.add(pe);
                    }
                }
            }
        } else {
            CompiledMesh secCompiled = section.compiled();
            CompiledMesh shared = (secCompiled != null && !secCompiled.isEmpty()
                    && secCompiled.triangles().size() == section.triangles().size()) ? secCompiled : null;
            for (var mesh : section.submeshes()) {
                if (mesh.start() == mesh.end()) continue;
                var pe = new PassEntry(group, section, mesh, shared, Pose.IDENTITY, 0);
                Pass base = layer(mesh, false);
                if (base == Pass.TRANSLUCENT) {
                    if (tList == null) tList = new ArrayList<>(4);
                    tList.add(pe);
                } else if (base == Pass.CUTOUT) {
                    if (cList == null) cList = new ArrayList<>(4);
                    cList.add(pe);
                } else {
                    if (sList == null) sList = new ArrayList<>(8);
                    sList.add(pe);
                }
            }
        }
        return new GroupBucketCache(
                boxedGroup, section,
                sList == null ? null : sList.toArray(PassEntry[]::new),
                cList == null ? null : cList.toArray(PassEntry[]::new),
                tList == null ? null : tList.toArray(PassEntry[]::new));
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
    }

    private static VanillaGroupBucketCache buildVanillaGroupBucket(long group, RendererBackend.Section section) {
        List<VanillaPassEntry> sList = null, cList = null, tList = null;
        var sharedInsts = section.sharedInstances();
        if (!sharedInsts.isEmpty()) {
            int isz = sharedInsts.size();
            Map<String, List<VanillaMeshSlice>> vSolid = isz > 1 ? new LinkedHashMap<>() : null;
            Map<String, List<VanillaMeshSlice>> vCutout = isz > 1 ? new LinkedHashMap<>() : null;
            Map<String, List<VanillaMeshSlice>> vTrans = isz > 1 ? new LinkedHashMap<>() : null;
            for (int idx = 0; idx < isz; idx++) {
                var inst = sharedInsts.get(idx);
                CompiledMesh cm = inst.mesh();
                Pose lp = inst.localPose();
                InstanceStyle instStyle = inst.style();
                for (var sub : cm.submeshes()) {
                    if (sub.start() == sub.end()) continue;
                    var mesh = new RendererBackend.Submesh(
                            sub.materialId(), sub.start(), sub.end(), sub.argb(),
                            sub.translucent() || instStyle.isTranslucentTint(), instStyle);
                    Pass base = layer(mesh, false);
                    if (base == Pass.TRANSLUCENT) {
                        if (vTrans != null) vTrans.computeIfAbsent(mesh.material(), k -> new ArrayList<>()).add(new VanillaMeshSlice(cm, mesh, lp));
                        else {
                            if (tList == null) tList = new ArrayList<>(4);
                            tList.add(new VanillaPassEntry(group, section, mesh.material(), idx, mesh.start(), mesh, cm, lp, null));
                        }
                    } else if (base == Pass.CUTOUT) {
                        if (vCutout != null) vCutout.computeIfAbsent(mesh.material(), k -> new ArrayList<>()).add(new VanillaMeshSlice(cm, mesh, lp));
                        else {
                            if (cList == null) cList = new ArrayList<>(4);
                            cList.add(new VanillaPassEntry(group, section, mesh.material(), idx, mesh.start(), mesh, cm, lp, null));
                        }
                    } else {
                        if (vSolid != null) vSolid.computeIfAbsent(mesh.material(), k -> new ArrayList<>()).add(new VanillaMeshSlice(cm, mesh, lp));
                        else {
                            if (sList == null) sList = new ArrayList<>(8);
                            sList.add(new VanillaPassEntry(group, section, mesh.material(), idx, mesh.start(), mesh, cm, lp, null));
                        }
                    }
                }
            }
            if (vSolid != null) {
                if (!vSolid.isEmpty()) {
                    sList = new ArrayList<>(vSolid.size());
                    for (var ve : vSolid.entrySet()) {
                        sList.add(new VanillaPassEntry(group, section, ve.getKey(), -1, Pass.SOLID.ordinal(), null, null, Pose.IDENTITY, ve.getValue()));
                    }
                }
                if (!vCutout.isEmpty()) {
                    cList = new ArrayList<>(vCutout.size());
                    for (var ve : vCutout.entrySet()) {
                        cList.add(new VanillaPassEntry(group, section, ve.getKey(), -1, Pass.CUTOUT.ordinal(), null, null, Pose.IDENTITY, ve.getValue()));
                    }
                }
                if (!vTrans.isEmpty()) {
                    tList = new ArrayList<>(vTrans.size());
                    for (var ve : vTrans.entrySet()) {
                        tList.add(new VanillaPassEntry(group, section, ve.getKey(), -1, Pass.TRANSLUCENT.ordinal(), null, null, Pose.IDENTITY, ve.getValue()));
                    }
                }
            }
        } else {
            CompiledMesh secCompiled = section.compiled();
            CompiledMesh shared = (secCompiled != null && !secCompiled.isEmpty()
                    && secCompiled.triangles().size() == section.triangles().size()) ? secCompiled : null;
            for (var mesh : section.submeshes()) {
                if (mesh.start() == mesh.end()) continue;
                var vpe = new VanillaPassEntry(group, section, mesh.material(), 0, mesh.start(), mesh, shared, Pose.IDENTITY, null);
                Pass base = layer(mesh, false);
                if (base == Pass.TRANSLUCENT) {
                    if (tList == null) tList = new ArrayList<>(4);
                    tList.add(vpe);
                } else if (base == Pass.CUTOUT) {
                    if (cList == null) cList = new ArrayList<>(4);
                    cList.add(vpe);
                } else {
                    if (sList == null) sList = new ArrayList<>(8);
                    sList.add(vpe);
                }
            }
        }
        return new VanillaGroupBucketCache(
                section,
                sList == null ? null : sList.toArray(VanillaPassEntry[]::new),
                cList == null ? null : cList.toArray(VanillaPassEntry[]::new),
                tList == null ? null : tList.toArray(VanillaPassEntry[]::new));
    }

    private static void ensureVanillaBuckets(RendererBackend.Snapshot scene) {
        if (vanillaBucketsVersion == bucketSectionsVersion) return;
        vanillaBucketsVersion = bucketSectionsVersion;
        var eng = engine();
        var sections = scene.sections();
        long curClearGen = eng.clearGeneration();
        bucketChangedScratch.clear();
        long nextSeq = eng.copyChangedGroupsSince(vanillaChangeSeq, vanillaClearGen, bucketChangedScratch);
        if (nextSeq >= 0L) {
            vanillaChangeSeq = nextSeq;
            var it = bucketChangedScratch.iterator();
            while (it.hasNext()) {
                Long boxedGroup = Long.valueOf(it.nextLong());
                var section = sections.get(boxedGroup);
                if (section == null) {
                    VANILLA_GROUP_BUCKET_CACHE.remove(boxedGroup);
                } else {
                    VanillaGroupBucketCache cached = VANILLA_GROUP_BUCKET_CACHE.get(boxedGroup);
                    if (cached == null || cached.section != section) {
                        VANILLA_GROUP_BUCKET_CACHE.put(boxedGroup, buildVanillaGroupBucket(boxedGroup.longValue(), section));
                    }
                }
            }
        } else {
            vanillaClearGen = curClearGen;
            vanillaChangeSeq = eng.currentChangeLogSeq();
            if (!VANILLA_GROUP_BUCKET_CACHE.isEmpty()) {
                VANILLA_GROUP_BUCKET_CACHE.keySet().removeIf(gid -> !sections.containsKey(gid));
            }
            for (var entry : sections.entrySet()) {
                Long boxedGroup = entry.getKey();
                var section = entry.getValue();
                VanillaGroupBucketCache cached = VANILLA_GROUP_BUCKET_CACHE.get(boxedGroup);
                if (cached == null || cached.section != section) {
                    VANILLA_GROUP_BUCKET_CACHE.put(boxedGroup, buildVanillaGroupBucket(boxedGroup.longValue(), section));
                }
            }
        }
        VANILLA_SOLID_ENTRIES.clear();
        VANILLA_CUTOUT_ENTRIES.clear();
        VANILLA_TRANSLUCENT_ENTRIES.clear();
        for (var vc : VANILLA_GROUP_BUCKET_CACHE.values()) {
            for (int i = 0; i < vc.solid.length; i++) VANILLA_SOLID_ENTRIES.add(vc.solid[i]);
            for (int i = 0; i < vc.cutout.length; i++) VANILLA_CUTOUT_ENTRIES.add(vc.cutout[i]);
            for (int i = 0; i < vc.translucent.length; i++) VANILLA_TRANSLUCENT_ENTRIES.add(vc.translucent[i]);
        }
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
        var sections = scene.sections();
        Pass targetBase = switch (pass) {
            case CUTOUT, SHADOW_CUTOUT -> Pass.CUTOUT;
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> Pass.TRANSLUCENT;
            default -> Pass.SOLID;
        };
        boolean includeOpaqueForTint = pass == Pass.TRANSLUCENT && anyTranslucentTint;
        for (Long boxedGroup : onlyGroups) {
            var section = sections.get(boxedGroup);
            if (section == null) continue;
            long group = boxedGroup.longValue();
            boolean groupTransTint = includeOpaqueForTint && scene.groupStyle(group).isTranslucentTint();
            var sharedInsts = section.sharedInstances();
            if (!sharedInsts.isEmpty()) {
                int isz = sharedInsts.size();
                Map<String, List<VanillaMeshSlice>> byMat = isz > 1 ? new LinkedHashMap<>() : null;
                for (int idx = 0; idx < isz; idx++) {
                    var inst = sharedInsts.get(idx);
                    CompiledMesh cm = inst.mesh();
                    Pose lp = inst.localPose();
                    InstanceStyle instStyle = inst.style();
                    for (var sub : cm.submeshes()) {
                        if (sub.start() == sub.end()) continue;
                        var mesh = new RendererBackend.Submesh(
                                sub.materialId(), sub.start(), sub.end(), sub.argb(),
                                sub.translucent() || instStyle.isTranslucentTint(), instStyle);
                        Pass base = layer(mesh, false);
                        if (base != targetBase && !(groupTransTint && (base == Pass.SOLID || base == Pass.CUTOUT))) {
                            continue;
                        }
                        if (byMat != null) {
                            byMat.computeIfAbsent(mesh.material(), k -> new ArrayList<>()).add(new VanillaMeshSlice(cm, mesh, lp));
                        } else {
                            out.add(new VanillaPassEntry(group, section, mesh.material(), idx, mesh.start(), mesh, cm, lp, null));
                        }
                    }
                }
                if (byMat != null) {
                    for (var ve : byMat.entrySet()) {
                        out.add(new VanillaPassEntry(group, section, ve.getKey(), -1, targetBase.ordinal(), null, null, Pose.IDENTITY, ve.getValue()));
                    }
                }
                continue;
            }
            CompiledMesh secCompiled = section.compiled();
            CompiledMesh shared = (secCompiled != null && !secCompiled.isEmpty()
                    && secCompiled.triangles().size() == section.triangles().size()) ? secCompiled : null;
            for (var mesh : section.submeshes()) {
                if (mesh.start() == mesh.end()) continue;
                Pass base = layer(mesh, false);
                if (base != targetBase && !(groupTransTint && (base == Pass.SOLID || base == Pass.CUTOUT))) {
                    continue;
                }
                out.add(new VanillaPassEntry(group, section, mesh.material(), 0, mesh.start(), mesh, shared, Pose.IDENTITY, null));
            }
        }
        return out;
    }

    private static List<VanillaPassEntry> vanillaEntriesForPass(Pass pass, RendererBackend.Snapshot scene,
                                                               boolean anyTranslucentTint) {
        ensureVanillaBuckets(scene);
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

    static ResourceLocation resolveTexture(String material, Pass layer) {
        if (BakedPaintTextureCache.isPaintMaterial(material)) {
            ResourceLocation baked = BakedPaintTextureCache.resolve(BakedPaintTextureCache.extractPaintId(material));
            if (baked != null) return baked;
            return WHITE;
        }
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
            ResourceLocation parsed = ResourceLocation.tryParse(material.substring("tex:".length()));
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
            long ver = bucketSectionsVersion;
            if (lastExpectWorldRef != world || lastExpectSectionsVer != ver) {
                ensureAllGroupArrays();
                int op = 0, tr = 0;
                Long[] ids = allGroupIds;
                int[] opCounts = allGroupOpaqueCounts;
                int[] trCounts = allGroupTransCounts;
                for (int i = 0; i < ids.length; i++) {
                    if (world.containsKey(ids[i])) {
                        op += opCounts[i];
                        tr += trCounts[i];
                    }
                }
                lastExpectOpaqueCount = op;
                lastExpectTransCount = tr;
                lastExpectWorldRef = world;
                lastExpectSectionsVer = ver;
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

    private static int countPresentGroups(Long[] ids, int[] counts, Map<Long, Pose> world) {
        int n = 0;
        for (int i = 0; i < ids.length; i++) {
            if (world.containsKey(ids[i])) n += counts[i];
        }
        return n;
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
            ownership.assignDefault(new Key(view, targetPass, pe.group, new SubmeshTag(pe.mesh.material(), pe.mesh.start())), Owner.HEXIE);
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
                if (!IrisInstancedGeometry.draw(view, pass, scene, camera, modelView, projection, volume,
                        GROUP_BUCKET_CACHE, FRUSTUM_PLANES, hasFrustum, IRIS_DEFORMED_FALLBACK)) {
                    drawVanilla(view, pass, scene, camera, modelView, projection, null);
                } else if (!IRIS_DEFORMED_FALLBACK.isEmpty()) {
                    drawVanilla(view, pass, scene, camera, modelView, projection, IRIS_DEFORMED_FALLBACK);
                    IRIS_DEFORMED_FALLBACK.clear();
                }
            } else {
                drawVanilla(view, pass, scene, camera, modelView, projection, null);
            }
        } finally {
            ClientRenderState.timings.geomDrawNs += System.nanoTime() - start;
        }
    }

    /**
     * Pre-compiles and caches ONLY the FULL-tier forward shader binary on disk without creating
     * the VAO or allocating {@code fullArena}/{@code fullIndexArena} (~17 MB VRAM stays strictly lazy).
     */
    static void prewarmForwardProgram() {
        if (!ShaderBinaryCache.isBinaryCacheSupported() || !GL.getCapabilities().OpenGL45) return;
        ShaderBinaryCache.prewarmVertexFragment(FORWARD_PROGRAM_NAME, VERTEX_SHADER, FRAGMENT_SHADER);
    }

    static boolean ensureForwardProgram() {
        if (program != 0) return true;
        int p = ShaderBinaryCache.linkVertexFragment(FORWARD_PROGRAM_NAME, VERTEX_SHADER, FRAGMENT_SHADER);
        if (p == 0) return false;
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

        program = p;
        vao = array;
        locTex = glGetUniformLocation(p, "u_Tex");
        locVolume = glGetUniformLocation(p, "u_Volume");
        locLightmap = glGetUniformLocation(p, "u_Lightmap");
        locVolumeOrigin = glGetUniformLocation(p, "u_VolumeOrigin");
        locVolumeSize = glGetUniformLocation(p, "u_VolumeSize");
        locCutout = glGetUniformLocation(p, "u_Cutout");
        locTranslucent = glGetUniformLocation(p, "u_Translucent");
        locModelView = glGetUniformLocation(p, "u_ModelView");
        locProjection = glGetUniformLocation(p, "u_Projection");
        locFogStart = glGetUniformLocation(p, "u_FogStart");
        locFogEnd = glGetUniformLocation(p, "u_FogEnd");
        locFogColor = glGetUniformLocation(p, "u_FogColor");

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

    static void setDefaultStyleAttribs() {
        glVertexAttrib4f(8, 1.0f, 1.0f, 1.0f, 1.0f);
        glVertexAttrib4f(9, 0.0f, 0.0f, 1.0f, 1.0f);
        glVertexAttrib4f(10, 0.0f, -1.0f, -1.0f, -1.0f);
        glVertexAttrib4f(11, 0.0f, 0.0f, 0.0f, 0.0f);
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

    static void poseRotationMatrix(Pose pose, float[] out) {
        pose.writeLinear3x3(out);
    }

    static void poseNormalMatrix(Pose pose, float[] out) {
        pose.writeNormal3x3(out);
    }

    private static void evictStaleBatches(RendererBackend.Snapshot scene) {
        long ver = engine().sectionsVersion();
        if (ver == lastStaticEvictVersion) return;
        lastStaticEvictVersion = ver;
        if (STATIC_BATCHES.isEmpty()) return;
        var it = STATIC_BATCHES.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var sec = scene.sections().get(e.getKey().group());
            if (sec == null || sec != e.getValue().section) {
                StaticBatch b = e.getValue();
                if (fullArena != null && b.arenaFirst >= 0 && b.arenaCap > 0) {
                    fullArena.free(b.arenaFirst, b.arenaCap);
                }
                if (fullIndexArena != null && b.iboFirst >= 0 && b.iboCap > 0) {
                    fullIndexArena.free(b.iboFirst, b.iboCap);
                }
                it.remove();
            }
        }
    }

    static SharedGpuMesh getOrUploadSharedGpuMesh(CompiledMesh compiled, RendererBackend.Submesh mesh, float defaultSky) {
        Map<Integer, SharedGpuMesh> byStart = SHARED_GPU_MESHES.computeIfAbsent(compiled, k -> new HashMap<>(4));
        SharedGpuMesh existing = byStart.get(mesh.start());
        if (existing != null) return existing;

        IndexedLodMesh built = IndexedLodMesh.getOrBuild(compiled, mesh.start(), mesh.end());
        return uploadIndexedSharedGpuMesh(compiled, mesh.start(), mesh.material(), built);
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
        int uvMode = isParametricWindowMaterial(material)
                ? (isParametricWindowGlass(material) ? 2 : 1)
                : 0;
        GpuContentKey contentKey = built.contentKey != null
                ? new GpuContentKey(built.contentKey.h1(), built.contentKey.h2(), uvMode)
                : null;
        if (contentKey != null) {
            SharedGpuMesh contentHit = RESIDENT_GPU_BY_CONTENT.get(contentKey);
            if (contentHit != null) {
                byStart.put(subStart, contentHit);
                return contentHit;
            }
        }
        int vFirst = fullArena.allocate(built.vertexCount);
        if (uvMode != 0) {
            float[] glassBounds = uvMode == 2 ? windowGlassAlphaAtlasBounds() : null;
            float[] uv = glassBounds == null ? whiteBlockSpriteUv() : null;
            int totalFloats = built.vertexCount * FLOATS_PER_VERTEX;
            float[] remapped = Arrays.copyOf(built.vertices, totalFloats);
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
        if (contentKey != null) {
            RESIDENT_GPU_BY_CONTENT.put(contentKey, uploaded);
        }
        byStart.put(subStart, uploaded);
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

    private static StaticBatch buildOrGetStaticBatch(long group, int instanceIdx, RendererBackend.Section section,
                                                     RendererBackend.Submesh mesh, Pose pose,
                                                     RendererBackend.Snapshot scene, ClientLevel world,
                                                     WorldLightVolume volume) {
        var key = new BatchKey(group, instanceIdx, mesh.start(), mesh.material());
        StaticBatch batch = STATIC_BATCHES.get(key);
        long nowTick = world != null ? world.getGameTime() : 0L;
        List<Triangle> deformedTris = scene.deformed().get(group);
        List<Vec> deformedNormals = deformedTris != null ? scene.deformedNormals(group) : List.of();
        // Geometry is cached once in group-local space inside the unified PooledMeshArena;
        // ProceduralDeform updates the SAME Arena slot in-place when deformedTris changes.
        if (batch != null && batch.section == section && batch.bakedDeform == deformedTris
                && batch.bakedDeformNormals == deformedNormals
                && (!batch.hadZeroLight || batch.zeroRetries >= 20 || Math.abs(nowTick - batch.bakedTick) < 10L)) {
            return batch;
        }
        var tris = deformedTris != null ? deformedTris : section.triangles();
        CompiledMesh compiled = section.compiled();
        boolean useCompiled = compiled != null && !compiled.isEmpty() && compiled.triangles().size() == tris.size();
        boolean hasDeformNormals = deformedTris != null && deformedNormals.size() == 3 * tris.size();
        int triCount = mesh.end() - mesh.start();
        int needed = triCount * 3 * FLOATS_PER_VERTEX;
        if (vertexScratch.length < needed) {
            vertexScratch = new float[Math.max(needed, Math.max(4096, vertexScratch.length * 2))];
        }
        float[] verts = vertexScratch;
        int cursor = 0;
        Vec localOrigin = Vec.ZERO;
        if (triCount > 0) {
            Vec p0 = (deformedTris != null || !useCompiled) ? tris.get(mesh.start()).a() : compiled.triangles().get(mesh.start()).a().pos();
            localOrigin = new Vec(Math.floor(p0.x()), Math.floor(p0.y()), Math.floor(p0.z()));
        }
        double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        boolean zeroLight = false;
        int base = useCompiled ? (mesh.argb() & 0x00FFFFFF) : (group == 1 ? 0x337d96 : 0xa4a09a);
        float cr = ((base >> 16) & 255) / 255f;
        float cg = ((base >> 8) & 255) / 255f;
        float cb = (base & 255) / 255f;
        float ca = useCompiled ? (((mesh.argb() >>> 24) & 255) / 255f)
                : (mesh.material().equals("translucent") ? (100f / 255f) : 1f);
        boolean remapWhiteUv = isParametricWindowMaterial(mesh.material());
        float whiteU = 0f, whiteV = 0f;
        if (remapWhiteUv) {
            float[] uv = whiteBlockSpriteUv();
            whiteU = uv[0];
            whiteV = uv[1];
        }
        for (int i = mesh.start(); i < mesh.end(); i++) {
            if (useCompiled) {
                var lt = compiled.triangles().get(i);
                Vec pa, pb, pc, na, nb, nc;
                if (deformedTris != null) {
                    var dt = deformedTris.get(i);
                    pa = dt.a(); pb = dt.b(); pc = dt.c();
                    if (hasDeformNormals) {
                        int ni = 3 * i;
                        na = deformedNormals.get(ni);
                        nb = deformedNormals.get(ni + 1);
                        nc = deformedNormals.get(ni + 2);
                    } else {
                        Vec fn = pb.minus(pa).cross(pc.minus(pa));
                        double flen = Math.sqrt(fn.dot(fn));
                        Vec dn = flen > 1e-12 ? fn.times(1.0 / flen) : lt.a().normal();
                        na = nb = nc = dn;
                    }
                } else {
                    pa = lt.a().pos(); pb = lt.b().pos(); pc = lt.c().pos();
                    na = lt.a().normal(); nb = lt.b().normal(); nc = lt.c().normal();
                }
                Vec wpa = pose.apply(pa), wpb = pose.apply(pb), wpc = pose.apply(pc);
                Vec wna = pose.transformNormal(na), wnb = pose.transformNormal(nb), wnc = pose.transformNormal(nc);
                int la = volume.vertexLight(world, wpa, wna);
                int lb = volume.vertexLight(world, wpb, wnb);
                int lc = volume.vertexLight(world, wpc, wnc);
                if (la == 0 || lb == 0 || lc == 0) zeroLight = true;
                double ax = pa.x() - ox, ay = pa.y() - oy, az = pa.z() - oz;
                double bx = pb.x() - ox, by = pb.y() - oy, bz = pb.z() - oz;
                double cx = pc.x() - ox, cy = pc.y() - oy, cz = pc.z() - oz;
                if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                if (by < minY) minY = by; if (by > maxY) maxY = by;
                if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;
                cursor = pushVertex(verts, cursor, ax, ay, az, na,
                        remapWhiteUv ? whiteU : (float) lt.a().u(), remapWhiteUv ? whiteV : (float) lt.a().v(),
                        cr, cg, cb, ca, la);
                cursor = pushVertex(verts, cursor, bx, by, bz, nb,
                        remapWhiteUv ? whiteU : (float) lt.b().u(), remapWhiteUv ? whiteV : (float) lt.b().v(),
                        cr, cg, cb, ca, lb);
                cursor = pushVertex(verts, cursor, cx, cy, cz, nc,
                        remapWhiteUv ? whiteU : (float) lt.c().u(), remapWhiteUv ? whiteV : (float) lt.c().v(),
                        cr, cg, cb, ca, lc);
            } else {
                var lt = tris.get(i);
                var ln = lt.b().minus(lt.a()).cross(lt.c().minus(lt.a()));
                double length = Math.sqrt(ln.dot(ln));
                if (length <= 1e-12) continue;
                ln = ln.times(1.0 / length);
                var wt = lt.transform(pose);
                Vec wn = pose.transformNormal(ln);
                boolean even = ((i - mesh.start()) & 1) == 0;
                float u1 = 1f, v1 = even ? 0f : 1f;
                float u2 = even ? 1f : 0f, v2 = 1f;
                int la = volume.vertexLight(world, wt.a(), wn);
                int lb = volume.vertexLight(world, wt.b(), wn);
                int lc = volume.vertexLight(world, wt.c(), wn);
                if (la == 0 || lb == 0 || lc == 0) zeroLight = true;
                Vec pa = lt.a(), pb = lt.b(), pc = lt.c();
                double ax = pa.x() - ox, ay = pa.y() - oy, az = pa.z() - oz;
                double bx = pb.x() - ox, by = pb.y() - oy, bz = pb.z() - oz;
                double cx = pc.x() - ox, cy = pc.y() - oy, cz = pc.z() - oz;
                if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                if (by < minY) minY = by; if (by > maxY) maxY = by;
                if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;
                cursor = pushVertex(verts, cursor, ax, ay, az, ln, 0f, 0f, cr, cg, cb, ca, la);
                cursor = pushVertex(verts, cursor, bx, by, bz, ln, u1, v1, cr, cg, cb, ca, lb);
                cursor = pushVertex(verts, cursor, cx, cy, cz, ln, u2, v2, cr, cg, cb, ca, lc);
            }
        }
        if (batch == null) {
            batch = new StaticBatch();
            STATIC_BATCHES.put(key, batch);
        }
        boolean sameGeo = batch.section == section;
        batch.section = section;
        batch.bakedDeform = deformedTris;
        batch.bakedDeformNormals = deformedNormals;
        batch.volumeRevision = volume.contentRevision();
        batch.bakedTick = nowTick;
        batch.hadZeroLight = zeroLight;
        batch.zeroRetries = zeroLight ? (sameGeo ? batch.zeroRetries + 1 : 1) : 0;
        batch.localOrigin = localOrigin;
        int vertCount = cursor / FLOATS_PER_VERTEX;
        batch.vertexCount = vertCount;
        if (minX <= maxX) {
            batch.centerX = (float) ((minX + maxX) * 0.5);
            batch.centerY = (float) ((minY + maxY) * 0.5);
            batch.centerZ = (float) ((minZ + maxZ) * 0.5);
            double hx = (maxX - minX) * 0.5, hy = (maxY - minY) * 0.5, hz = (maxZ - minZ) * 0.5;
            batch.radius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
            batch.hasBounds = true;
        } else {
            batch.hasBounds = false;
        }
        if (vertCount > 0) {
            if (batch.arenaFirst < 0 || vertCount > batch.arenaCap) {
                if (batch.arenaFirst >= 0 && batch.arenaCap > 0) {
                    fullArena.free(batch.arenaFirst, batch.arenaCap);
                }
                batch.arenaFirst = fullArena.allocate(vertCount);
                batch.arenaCap = vertCount;
            }
            fullArena.uploadFloats(batch.arenaFirst, verts, cursor);
            if (batch.iboFirst < 0 || vertCount > batch.iboCap) {
                if (batch.iboFirst >= 0 && batch.iboCap > 0) {
                    fullIndexArena.free(batch.iboFirst, batch.iboCap);
                }
                batch.iboFirst = fullIndexArena.allocate(vertCount);
                batch.iboCap = vertCount;
                if (seqIndexScratch.length < vertCount) {
                    int nextLen = Math.max(vertCount, Math.max(4096, seqIndexScratch.length * 2));
                    seqIndexScratch = new int[nextLen];
                    for (int k = 0; k < nextLen; k++) seqIndexScratch[k] = k;
                }
                fullIndexArena.uploadInts(batch.iboFirst, seqIndexScratch, vertCount);
            }
        } else {
            if (batch.arenaFirst >= 0 && batch.arenaCap > 0) {
                fullArena.free(batch.arenaFirst, batch.arenaCap);
                batch.arenaFirst = -1;
                batch.arenaCap = 0;
            }
            if (batch.iboFirst >= 0 && batch.iboCap > 0) {
                fullIndexArena.free(batch.iboFirst, batch.iboCap);
                batch.iboFirst = -1;
                batch.iboCap = 0;
            }
        }
        return batch;
    }

    private static void drawPerPixel(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera, Matrix4f modelView,
                                     Matrix4f projection, WorldLightVolume volume) {
        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        ClientLevel world = Minecraft.getInstance().level;
        float defaultSky = (world != null && !world.dimensionType().hasSkyLight()) ? 0.0f : 1.0f;
        long start = System.nanoTime();
        int volumeId = volume.update(world, scene, eye);
        ClientRenderState.timings.volumeNs += System.nanoTime() - start;
        evictStaleBatches(scene);

        var mc = Minecraft.getInstance();
        var texManager = mc.getTextureManager();
        boolean hasFrustum = extractFrustumPlanes(projection, modelView, FRUSTUM_PLANES);
        var worldPoses = scene.world();
        var ownership = engine().ownership();
        boolean fastOwnership = !ownership.hasExternalAssignments();
        boolean anyTranslucentTint = hasAnyTranslucentGroupTint(scene);

        List<PassEntry> entries;
        if (fastOwnership && FullInstancedGeometry.isSupported()) {
            modelView.get(MAT_MV);
            projection.get(MAT_PROJ);
            float[] fogColor = RenderSystem.getShaderFogColor();
            float fogStart = RenderSystem.getShaderFogStart();
            float fogEnd = RenderSystem.getShaderFogEnd();
            float vpH = (mc.getMainRenderTarget() != null && mc.getMainRenderTarget().height > 0)
                    ? mc.getMainRenderTarget().height : 1080f;
            float projScalePixels = Math.max(120.0f, Math.abs(projection.m11()) * vpH * 0.5f);
            FULL_FALLBACK_SCRATCH.clear();
            int sharedSubmitted = FullInstancedGeometry.drawPass(
                    view, pass, scene, eye, defaultSky, hasFrustum, FRUSTUM_PLANES, projScalePixels,
                    volumeId, volume.grid(), mc.gameRenderer.lightTexture()::turnOnLightLayer,
                    MAT_MV, MAT_PROJ, fogStart, fogEnd, fogColor, FULL_FALLBACK_SCRATCH);
            if (sharedSubmitted >= 0) {
                if (sharedSubmitted > 0) {
                    ownership.recordFastHexieSubmitted(sharedSubmitted);
                }
                entries = FULL_FALLBACK_SCRATCH;
            } else {
                entries = entriesForPass(pass, scene, false);
            }
        } else {
            entries = entriesForPass(pass, scene, anyTranslucentTint);
        }

        Map<Integer, List<PreparedDraw>> drawsByTex = null;
        int totalDraws = 0;
        int submittedCount = 0;
        boolean skipOpaqueForTint = anyTranslucentTint && (pass == Pass.SOLID || pass == Pass.CUTOUT);

        for (int i = 0, sz = entries.size(); i < sz; i++) {
            PassEntry pe = entries.get(i);
            if (skipOpaqueForTint && scene.groupStyle(pe.group).isTranslucentTint()) continue;
            Pose groupPose = worldPoses.get(pe.group);
            if (groupPose == null) continue;
            Pose pose = pe.localPose == Pose.IDENTITY ? groupPose : groupPose.compose(pe.localPose);
            boolean useSharedIndexed = pe.sharedCompiled != null && !scene.deformed().containsKey(pe.group);
            InstanceStyle effectiveStyle = (scene.hasGroupStyles() ? scene.groupStyle(pe.group) : InstanceStyle.DEFAULT)
                    .compose(pe.mesh.style());
            boolean flipsWinding = pose != Pose.IDENTITY && pose.flipsWinding();

            if (!fastOwnership) {
                var key = new Key(view, pass, pe.group, new SubmeshTag(pe.mesh.material(), pe.mesh.start()));
                ownership.assignDefault(key, Owner.HEXIE);
                final Map<Integer, List<PreparedDraw>>[] box = new Map[]{drawsByTex};
                final int[] countBox = {totalDraws};
                ownership.submit(key, Owner.HEXIE, () -> {
                    PreparedDraw pd;
                    if (useSharedIndexed) {
                        SharedGpuMesh sm = getOrUploadSharedGpuMesh(pe.sharedCompiled, pe.mesh, defaultSky);
                        if (sm.vboFirst < 0 || sm.lodCount <= 0) return;
                        if (hasFrustum && !isBatchVisible(pose, Vec.ZERO, sm.centerX, sm.centerY, sm.centerZ, sm.radius, eye, false)) {
                            return;
                        }
                        int lod = selectLod(sm, pose, eye);
                        pd = new PreparedDraw(sm.vboFirst, sm.iboFirst + sm.lodIndexOffset[lod], sm.lodIndexCount[lod],
                                Vec.ZERO, pose, effectiveStyle, flipsWinding);
                    } else {
                        StaticBatch batch = buildOrGetStaticBatch(pe.group, pe.instanceIdx, pe.section, pe.mesh, pose, scene, world, volume);
                        if (batch.vertexCount <= 0 || batch.arenaFirst < 0 || batch.iboFirst < 0) return;
                        if (hasFrustum && batch.hasBounds && !isBatchVisible(pose, batch.localOrigin, batch.centerX, batch.centerY, batch.centerZ, batch.radius, eye, false)) {
                            return;
                        }
                        pd = new PreparedDraw(batch.arenaFirst, batch.iboFirst, batch.vertexCount,
                                batch.localOrigin, pose, effectiveStyle, flipsWinding);
                    }
                    ResourceLocation texLoc = resolveTexture(pe.mesh.material(), pass);
                    int texId = texManager.getTexture(texLoc).getId();
                    if (box[0] == null) box[0] = new LinkedHashMap<>();
                    box[0].computeIfAbsent(texId, k -> new ArrayList<>()).add(pd);
                    countBox[0]++;
                });
                drawsByTex = box[0];
                totalDraws = countBox[0];
            } else {
                submittedCount++;
                PreparedDraw pd;
                if (useSharedIndexed) {
                    if (hasFrustum) {
                        Map<Integer, SharedGpuMesh> byStart = SHARED_GPU_MESHES.get(pe.sharedCompiled);
                        SharedGpuMesh existing = byStart != null ? byStart.get(pe.mesh.start()) : null;
                        if (existing != null) {
                            if (existing.vboFirst < 0 || existing.lodCount <= 0) continue;
                            if (!isBatchVisible(pose, Vec.ZERO, existing.centerX, existing.centerY, existing.centerZ, existing.radius, eye, false)) {
                                continue;
                            }
                        } else if (!isUnbuiltWorldSectionVisible(pe.section, groupPose, eye, false)) {
                            continue;
                        }
                    }
                    SharedGpuMesh sm = getOrUploadSharedGpuMesh(pe.sharedCompiled, pe.mesh, defaultSky);
                    if (sm.vboFirst < 0 || sm.lodCount <= 0) continue;
                    if (hasFrustum && !isBatchVisible(pose, Vec.ZERO, sm.centerX, sm.centerY, sm.centerZ, sm.radius, eye, false)) {
                        continue;
                    }
                    int lod = selectLod(sm, pose, eye);
                    pd = new PreparedDraw(sm.vboFirst, sm.iboFirst + sm.lodIndexOffset[lod], sm.lodIndexCount[lod],
                            Vec.ZERO, pose, effectiveStyle, flipsWinding);
                } else {
                    if (hasFrustum && !scene.deformed().containsKey(pe.group)) {
                        var bKey = new BatchKey(pe.group, pe.instanceIdx, pe.mesh.start(), pe.mesh.material());
                        StaticBatch existing = STATIC_BATCHES.get(bKey);
                        if (existing != null && existing.section == pe.section && existing.hasBounds) {
                            if (!isBatchVisible(pose, existing.localOrigin, existing.centerX, existing.centerY, existing.centerZ, existing.radius, eye, false)) {
                                continue;
                            }
                        } else if (existing == null && !isUnbuiltWorldSectionVisible(pe.section, groupPose, eye, false)) {
                            continue;
                        }
                    }
                    StaticBatch batch = buildOrGetStaticBatch(pe.group, pe.instanceIdx, pe.section, pe.mesh, pose, scene, world, volume);
                    if (batch.vertexCount <= 0 || batch.arenaFirst < 0 || batch.iboFirst < 0) continue;
                    if (hasFrustum && batch.hasBounds && !isBatchVisible(pose, batch.localOrigin, batch.centerX, batch.centerY, batch.centerZ, batch.radius, eye, false)) {
                        continue;
                    }
                    pd = new PreparedDraw(batch.arenaFirst, batch.iboFirst, batch.vertexCount,
                            batch.localOrigin, pose, effectiveStyle, flipsWinding);
                }
                ResourceLocation texLoc = resolveTexture(pe.mesh.material(), pass);
                int texId = texManager.getTexture(texLoc).getId();
                if (drawsByTex == null) drawsByTex = new LinkedHashMap<>();
                drawsByTex.computeIfAbsent(texId, k -> new ArrayList<>()).add(pd);
                totalDraws++;
            }
        }
        if (fastOwnership && submittedCount > 0) {
            ownership.recordFastHexieSubmitted(submittedCount);
        }

        if (drawsByTex != null && totalDraws > 0) {
            modelView.get(MAT_MV);
            projection.get(MAT_PROJ);
            float[] fogColor = RenderSystem.getShaderFogColor();
            float fogStart = RenderSystem.getShaderFogStart();
            float fogEnd = RenderSystem.getShaderFogEnd();
            drawPassBatchesIndirect(pass, eye, drawsByTex, totalDraws, volumeId, volume.grid(),
                    mc.gameRenderer.lightTexture()::turnOnLightLayer,
                    MAT_MV, MAT_PROJ, fogStart, fogEnd, fogColor);
        }

        if (pass == Pass.SOLID && hasDemoLamps(scene)) {
            var matrix = RenderSystem.getModelViewStack();
            matrix.pushMatrix().set(modelView);
            RenderSystem.applyModelViewMatrix();
            try (var memory = new ByteBufferBuilder(4096)) {
                var buffers = MultiBufferSource.immediate(memory);
                lamps(view, pass, scene, eye, buffers);
            } finally {
                matrix.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    private static boolean isUnbuiltWorldSectionVisible(RendererBackend.Section section, Pose pose, Vec eye, boolean shadow) {
        if (!(section.revision().host() instanceof StructureRevision.SurfaceHostId.World w)) return true;
        if (pose != Pose.IDENTITY && (!pose.isLinearIdentity() || !pose.translation().equals(Vec.ZERO))) {
            return true;
        }
        var cell = w.cell();
        // World-baked groups using RenderPose.IDENTITY (e.g. world_decal, sticker previews) report cell (0,0,0)
        // regardless of where their vertices sit in the world; never cull them before their real AABB is built.
        if (cell.x() == 0 && cell.y() == 0 && cell.z() == 0) {
            return true;
        }
        float rcx = (float) ((cell.x() * 16.0 + 8.0) - eye.x());
        // Full-column world groups (e.g. chunk FreePaint at (baseX, 0, baseZ)) span [-64, 320] in Y while
        // reporting cell.y() == 0; clamp Y to the column range closest to the camera so superflat (y=-56)
        // and high-altitude builds are never falsely culled before their exact vertex AABB is built.
        double targetY = cell.y() == 0
                ? Math.max(-64.0, Math.min(320.0, eye.y()))
                : (cell.y() * 16.0 + 8.0);
        float rcy = (float) (targetY - eye.y());
        float rcz = (float) ((cell.z() * 16.0 + 8.0) - eye.z());
        // Conservative 32-block radius covers overhanging multi-block shells and cross-chunk cut clusters.
        return shadow
                ? sphereInShadowFrustum(FRUSTUM_PLANES, rcx, rcy, rcz, 32.0f)
                : sphereInFrustum(FRUSTUM_PLANES, rcx, rcy, rcz, 32.0f);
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

    /** Executes ALL draws in a FULL-tier render pass via unified Indexed Arena VBO+IBO + Instance Ring + glMultiDrawElementsIndirect. */
    private static void drawPassBatchesIndirect(Pass layer, Vec eye, Map<Integer, List<PreparedDraw>> drawsByTex,
                                                int totalDraws, int volumeId,
                                                WorldLightVolume.Grid grid, Runnable enableLightmap,
                                                float[] modelView, float[] projection,
                                                float fogStart, float fogEnd, float[] fogColor) {
        long frame = engine().route().frameId();
        int unstyledCount = 0;
        int styledCount = 0;
        for (var list : drawsByTex.values()) {
            for (int i = 0, sz = list.size(); i < sz; i++) {
                if (list.get(i).style.isDefault()) unstyledCount++;
                else styledCount++;
            }
        }
        int instBytes = totalDraws * INSTANCE_BYTES;
        int cmdBytes = totalDraws * 20; // DrawElementsIndirectCommand = 5 ints (20 bytes)
        ByteBuffer instScratch = fullInstanceRing.scratch(instBytes);
        ByteBuffer cmdScratch = fullIndirectRing.scratch(cmdBytes);
        ByteBuffer styleScratch = null;
        if (styledCount > 0) {
            if (fullStyleRing == null) fullStyleRing = new PooledMeshArena.StreamingRingBuffer(true);
            styleScratch = fullStyleRing.scratch(styledCount * STYLE_BYTES);
        }

        List<IndirectSubgroup> subgroups = new ArrayList<>(drawsByTex.size() * 2);
        int drawIdx = 0;
        int styledIdx = 0;

        for (int stylePass = 0; stylePass < 2; stylePass++) {
            boolean wantStyled = stylePass == 1;
            if (wantStyled && styledCount == 0) break;
            if (!wantStyled && unstyledCount == 0) continue;

            for (var e : drawsByTex.entrySet()) {
                int texId = e.getKey();
                List<PreparedDraw> list = e.getValue();
                for (int mirrorPass = 0; mirrorPass < 2; mirrorPass++) {
                    boolean wantMirrored = mirrorPass == 1;
                    int cmdFirst = drawIdx;
                    for (int i = 0, sz = list.size(); i < sz; i++) {
                        PreparedDraw d = list.get(i);
                        boolean isStyled = !d.style.isDefault();
                        if (isStyled != wantStyled || d.flipsWinding != wantMirrored) continue;
                        Pose p = d.pose;
                        boolean nonIdLinear = p != Pose.IDENTITY && !p.isLinearIdentity();
                        float r00, r10, r20, r01, r11, r21, r02, r12, r22;
                        double wox, woy, woz;
                        if (nonIdLinear) {
                            poseRotationMatrix(p, MAT_GROUP_ROT);
                            r00 = MAT_GROUP_ROT[0]; r10 = MAT_GROUP_ROT[1]; r20 = MAT_GROUP_ROT[2];
                            r01 = MAT_GROUP_ROT[3]; r11 = MAT_GROUP_ROT[4]; r21 = MAT_GROUP_ROT[5];
                            r02 = MAT_GROUP_ROT[6]; r12 = MAT_GROUP_ROT[7]; r22 = MAT_GROUP_ROT[8];
                            Vec wo = d.localOrigin == Vec.ZERO ? p.translation() : p.apply(d.localOrigin);
                            wox = wo.x(); woy = wo.y(); woz = wo.z();
                        } else {
                            r00 = 1f; r10 = 0f; r20 = 0f;
                            r01 = 0f; r11 = 1f; r21 = 0f;
                            r02 = 0f; r12 = 0f; r22 = 1f;
                            Vec t = p.translation();
                            wox = d.localOrigin.x() + t.x();
                            woy = d.localOrigin.y() + t.y();
                            woz = d.localOrigin.z() + t.z();
                        }
                        float dx = (float) (wox - eye.x());
                        float dy = (float) (woy - eye.y());
                        float dz = (float) (woz - eye.z());
                        // i_Col0 = (r00, r10, r20, dx), i_Col1 = (r01, r11, r21, dy), i_Col2 = (r02, r12, r22, dz)
                        instScratch.putFloat(r00).putFloat(r10).putFloat(r20).putFloat(dx);
                        instScratch.putFloat(r01).putFloat(r11).putFloat(r21).putFloat(dy);
                        instScratch.putFloat(r02).putFloat(r12).putFloat(r22).putFloat(dz);
                        int baseInst;
                        if (wantStyled) {
                            d.style.writeStd430(styleScratch);
                            baseInst = styledIdx++;
                        } else {
                            baseInst = drawIdx;
                        }
                        // DrawElementsIndirectCommand { count, instanceCount, firstIndex, baseVertex, baseInstance }
                        cmdScratch.putInt(d.indexCount).putInt(1).putInt(d.firstIndex).putInt(d.baseVertex).putInt(baseInst);
                        drawIdx++;
                    }
                    int cmdCount = drawIdx - cmdFirst;
                    if (cmdCount > 0) {
                        subgroups.add(new IndirectSubgroup(texId, wantStyled, wantMirrored, cmdFirst, cmdCount));
                    }
                }
            }
        }

        int instOffset = fullInstanceRing.upload(frame, instScratch, instBytes, INSTANCE_BYTES);
        int cmdOffset = fullIndirectRing.upload(frame, cmdScratch, cmdBytes, 20);
        int styleOffset = styledCount > 0
                ? fullStyleRing.upload(frame, styleScratch, styledCount * STYLE_BYTES, STYLE_BYTES)
                : 0;

        final int finalCmdOffset = cmdOffset;
        final long finalInstOffset = instOffset;
        final long finalStyledInstOffset = (long) instOffset + (long) unstyledCount * INSTANCE_BYTES;
        final long finalStyleOffset = styleOffset;
        final int finalStyleBuf = styledCount > 0 ? fullStyleRing.currentBuffer() : 0;
        final int blockAtlasId = Minecraft.getInstance().getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId();
        executeFullPassDraw(layer, eye, volumeId, grid, enableLightmap,
                modelView, projection, fogStart, fogEnd, fogColor, () -> {
                    int instBuf = fullInstanceRing.currentBuffer();
                    glBindBuffer(GL_DRAW_INDIRECT_BUFFER, fullIndirectRing.currentBuffer());
                    boolean boundStyled = false;
                    boolean boundInstInit = false;
                    boolean frontFaceCw = false;
                    int lastTrans = layer == Pass.TRANSLUCENT ? 1 : 0;
                    int lastTex = -1;
                    try {
                        for (int s = 0, ssz = subgroups.size(); s < ssz; s++) {
                            IndirectSubgroup sg = subgroups.get(s);
                            if (!boundInstInit || sg.styled != boundStyled) {
                                if (sg.styled) {
                                    glVertexArrayVertexBuffer(vao, 1, instBuf, finalStyledInstOffset, INSTANCE_BYTES);
                                    bindStyleBuffer(finalStyleBuf, finalStyleOffset);
                                } else {
                                    glVertexArrayVertexBuffer(vao, 1, instBuf, finalInstOffset, INSTANCE_BYTES);
                                    disableStyleBinding();
                                }
                                boundStyled = sg.styled;
                                boundInstInit = true;
                            }
                            if (sg.mirrored != frontFaceCw) {
                                glFrontFace(sg.mirrored ? GL_CW : GL_CCW);
                                frontFaceCw = sg.mirrored;
                            }
                            if (sg.texId != lastTex) {
                                if (layer == Pass.TRANSLUCENT) {
                                    int mode = (sg.texId == blockAtlasId) ? 1 : 2;
                                    if (mode != lastTrans) {
                                        setTranslucentMode(mode);
                                        lastTrans = mode;
                                    }
                                }
                                RenderSystem.bindTexture(sg.texId);
                                lastTex = sg.texId;
                            }
                            glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT,
                                    finalCmdOffset + (long) sg.cmdFirst * 20L, sg.cmdCount, 20);
                        }
                    } finally {
                        if (frontFaceCw) glFrontFace(GL_CCW);
                        if (boundStyled) disableStyleBinding();
                    }
                });
    }

    static void setTranslucentMode(int mode) {
        if (locTranslucent >= 0) glUniform1i(locTranslucent, mode);
    }

    static int fullVaoId() {
        return vao;
    }

    /** Shared zero-stall FULL-tier shader/VAO/ForwardLight pass wrapper used by both GPU-compute and fallback StaticBatch paths. */
    static void executeFullPassDraw(Pass layer, Vec eye, int volumeId,
                                    WorldLightVolume.Grid grid, Runnable enableLightmap,
                                    float[] modelView, float[] projection,
                                    float fogStart, float fogEnd, float[] fogColor,
                                    Runnable drawCallback) {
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
            GlStateManager._glUseProgram(program);
            GlStateManager._glBindVertexArray(vao);
            setDefaultStyleAttribs();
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
            if (volumeId != 0 && grid != null) {
                glUniform3f(locVolumeOrigin, (float) (grid.x() - eye.x()), (float) (grid.y() - eye.y()), (float) (grid.z() - eye.z()));
                glUniform3f(locVolumeSize, grid.width(), grid.height(), grid.depth());
            } else glUniform3f(locVolumeSize, 0, 0, 0);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glBindSampler(0, 0);
            glUniform1i(locTex, 0);
            if (locVolume >= 0) glUniform1i(locVolume, 3);
            if (locLightmap >= 0) glUniform1i(locLightmap, 2);
            glUniform1i(locCutout, layer == Pass.CUTOUT ? 1 : 0);
            if (locTranslucent >= 0) glUniform1i(locTranslucent, layer == Pass.TRANSLUCENT ? 1 : 0);
            glUniformMatrix4fv(locModelView, false, modelView);
            glUniformMatrix4fv(locProjection, false, projection);
            glUniform1f(locFogStart, fogStart);
            glUniform1f(locFogEnd, fogEnd);
            glUniform4f(locFogColor, fogColor[0], fogColor[1], fogColor[2], fogColor[3]);

            ForwardLight.drawWithProgram(program, eye, IDENTITY_3X3, false, ForwardLight.TARGET_GEOMETRY, drawCallback);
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

    private static int pushVertex(float[] out, int o, double x, double y, double z, Vec n,
                                  float u, float v, float r, float g, float b, float a, int light) {
        out[o++] = (float) x;
        out[o++] = (float) y;
        out[o++] = (float) z;
        out[o++] = (float) n.x();
        out[o++] = (float) n.y();
        out[o++] = (float) n.z();
        out[o++] = u;
        out[o++] = v;
        out[o++] = r;
        out[o++] = g;
        out[o++] = b;
        out[o++] = a;
        out[o++] = LightTexture.block(light) / 15f;
        out[o++] = LightTexture.sky(light) / 15f;
        return o;
    }

    private static VanillaArena getVanillaArena(VertexFormat actualFormat, boolean useBlockFormat) {
        boolean dsa = GL.getCapabilities().OpenGL45;
        if (sharedQuadIbo == null) sharedQuadIbo = new PooledMeshArena.SharedQuadIbo(dsa);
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
        VANILLA_BATCHES.clear();
        for (var va : VANILLA_ARENAS.values()) {
            va.dispose();
        }
        VANILLA_ARENAS.clear();
        lastVanillaEvictVersion = Long.MIN_VALUE;
    }

    private static void evictStaleVanillaBatches(RendererBackend.Snapshot scene) {
        long ver = engine().sectionsVersion();
        if (ver == lastVanillaEvictVersion) return;
        lastVanillaEvictVersion = ver;
        if (VANILLA_BATCHES.isEmpty()) return;
        var it = VANILLA_BATCHES.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var sec = scene.sections().get(e.getKey().group());
            if (sec == null || sec != e.getValue().section) {
                freeVanillaBatchSlot(e.getValue());
                it.remove();
            }
        }
    }

    private static void freeVanillaBatchSlot(VanillaBatch b) {
        if (b.arena != null && b.arenaFirst >= 0 && b.arenaCap > 0) {
            b.arena.arena.free(b.arenaFirst, b.arenaCap);
        }
        b.arenaFirst = -1;
        b.arenaCap = 0;
        b.arena = null;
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
                    int lv = LevelRenderer.getLightColor(world, VANILLA_PROBE.set(x, y, z));
                    if (idx == 0) firstLight = lv;
                    else if (lv != firstLight) uniform = false;
                    lightGridScratch[idx++] = lv;
                }
            }
        }
        lightGridUniform = uniform;
        lightGridUniformVal = firstLight;
        lightGridValid = true;
    }

    private static int trilinearLightFast(ClientLevel world, double x, double y, double z, double energy) {
        if (lightGridValid) {
            double gx = x - 0.5, gy = y - 0.5, gz = z - 0.5;
            int bx = (int) Math.floor(gx), by = (int) Math.floor(gy), bz = (int) Math.floor(gz);
            int ix = bx - lightGridX0, iy = by - lightGridY0, iz = bz - lightGridZ0;
            if (ix >= 0 && ix + 1 < lightGridSx && iy >= 0 && iy + 1 < lightGridSy && iz >= 0 && iz + 1 < lightGridSz) {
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

    private static int appendPosNorm(int cursor, Vec p, Vec n) {
        if (cursor + 6 > posNormScratch.length) {
            posNormScratch = Arrays.copyOf(posNormScratch, Math.max(cursor + 6, Math.max(2048, posNormScratch.length * 2)));
        }
        posNormScratch[cursor++] = (float) p.x();
        posNormScratch[cursor++] = (float) p.y();
        posNormScratch[cursor++] = (float) p.z();
        posNormScratch[cursor++] = (float) n.x();
        posNormScratch[cursor++] = (float) n.y();
        posNormScratch[cursor++] = (float) n.z();
        return cursor;
    }

    private static int emittedQuadCount;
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
        int[] words = batch.baseWords;
        if (words == null || words.length < wordCount || va.uv2IntOffset < 0 || batch.arenaFirst < 0 || quadCount <= 0) {
            return;
        }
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
        va.arena.uploadInts(batch.arenaFirst, words, wordCount);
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

    private static float resolveVanillaCutoutThreshold(VanillaPassEntry vpe, InstanceStyle groupStyle) {
        if (vpe.singleMesh != null) {
            return groupStyle.compose(vpe.singleMesh.style()).cutoutAlphaThreshold();
        }
        if (vpe.mergedSlices != null) {
            for (int i = 0, sz = vpe.mergedSlices.size(); i < sz; i++) {
                InstanceStyle st = groupStyle.compose(vpe.mergedSlices.get(i).mesh.style());
                if (st.hasCutoutOverride()) return st.cutoutAlphaThreshold();
            }
        }
        return groupStyle.cutoutAlphaThreshold();
    }

    private static boolean appendSubmeshQuads(BufferBuilder builder, long group, RendererBackend.Section section,
                                              CompiledMesh compiledOverride,
                                              RendererBackend.Submesh mesh, Pose pose,
                                              InstanceStyle groupStyle,
                                              RendererBackend.Snapshot scene, ClientLevel world,
                                              double originX, double originY, double originZ,
                                              boolean bakeWorldLight, boolean useBlockFormat,
                                              double[] bounds, boolean recordPosNorm, int[] posNormLenOut) {
        CompiledMesh compiled = compiledOverride != null ? compiledOverride : section.compiled();
        List<Triangle> deformedTris = scene.deformed().get(group);
        List<Vec> deformedNormals = deformedTris != null ? scene.deformedNormals(group) : List.of();
        var tris = deformedTris != null ? deformedTris : section.triangles();
        boolean useCompiled = compiled != null && !compiled.isEmpty()
                && (deformedTris == null || compiled.triangles().size() == tris.size());
        boolean hasDeformNormals = deformedTris != null && deformedNormals.size() == 3 * tris.size();
        int triCount = mesh.end() - mesh.start();
        if (triCount <= 0) return false;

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

        double minX = bounds[0], minY = bounds[1], minZ = bounds[2];
        double maxX = bounds[3], maxY = bounds[4], maxZ = bounds[5];
        boolean anyNonZeroLight = false;
        int pnCursor = 0;

        InstanceStyle style = groupStyle.compose(mesh.style());
        boolean emissiveFull = isStyleFullBright(style);
        boolean constLight = !bakeWorldLight || emissiveFull || isStyleLightConstant(style);
        int constLightVal = constLight ? applyStyleLight(LightTexture.FULL_BRIGHT, style) : 0;
        boolean hasLightStyle = style.isEmissive() || style.hasLightOverride();
        boolean hasUv = style.hasUvTransform();
        float uvOffU = style.uvOffU(), uvOffV = style.uvOffV();
        float uvScaleU = style.uvScaleU(), uvScaleV = style.uvScaleV();

        int rawArgb = useCompiled ? mesh.argb()
                : ((mesh.material().equals("translucent") ? 100 : 255) << 24) | (group == 1 ? 0x337d96 : 0xa4a09a);
        int argb = applyVanillaStyleColor(rawArgb, style, useBlockFormat, isTranslucent(mesh));
        boolean remapWhiteUv = isParametricWindowMaterial(mesh.material());
        float whiteU = 0f, whiteV = 0f;
        if (remapWhiteUv) {
            float[] uv = whiteBlockSpriteUv();
            whiteU = uv[0];
            whiteV = uv[1];
        }
        var lighting = engine().lighting();

        for (int i = mesh.start(); i < mesh.end(); i++) {
            double energy = (!bakeWorldLight || constLight) ? 0.0 : lighting.energy(group, i);
            int color = energy > 0.0
                    ? shade(argb & 0x00FFFFFF, energy, (argb >>> 24) & 255)
                    : argb;
            if (useCompiled) {
                var ct = compiled.triangles().get(i);
                var va = ct.a(); var vb = ct.b(); var vc = ct.c();
                CompiledMesh.Vertex vd = null;
                if (deformedTris == null && i + 1 < mesh.end()) {
                    var next = compiled.triangles().get(i + 1);
                    if (canMergeCompiledQuad(ct, next)) {
                        double nextEnergy = (!bakeWorldLight || constLight) ? 0.0 : lighting.energy(group, i + 1);
                        if (nextEnergy == energy) {
                            vd = next.c();
                            i++;
                        }
                    }
                }
                Vec pa, pb, pc, na, nb, nc;
                if (deformedTris != null) {
                    var dt = deformedTris.get(i);
                    pa = dt.a(); pb = dt.b(); pc = dt.c();
                    if (hasDeformNormals) {
                        int ni = 3 * i;
                        na = deformedNormals.get(ni);
                        nb = deformedNormals.get(ni + 1);
                        nc = deformedNormals.get(ni + 2);
                    } else {
                        Vec fn = pb.minus(pa).cross(pc.minus(pa));
                        double flen = Math.sqrt(fn.dot(fn));
                        Vec dn = flen > 1e-12 ? fn.times(1.0 / flen) : va.normal();
                        na = nb = nc = dn;
                    }
                } else {
                    pa = va.pos(); pb = vb.pos(); pc = vc.pos();
                    na = va.normal(); nb = vb.normal(); nc = vc.normal();
                }
                double ax = pa.x() - originX, ay = pa.y() - originY, az = pa.z() - originZ;
                double bx = pb.x() - originX, by = pb.y() - originY, bz = pb.z() - originZ;
                double cx = pc.x() - originX, cy = pc.y() - originY, cz = pc.z() - originZ;
                if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                if (by < minY) minY = by; if (by > maxY) maxY = by;
                if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;

                int lightA, lightB, lightC, lightD;
                if (constLight) {
                    lightA = lightB = lightC = lightD = constLightVal;
                    if (constLightVal != 0) anyNonZeroLight = true;
                } else if (linearIdentity) {
                    lightA = trilinearLightFast(world,
                            pa.x() + tx + na.x() * 0.12, pa.y() + ty + na.y() * 0.12, pa.z() + tz + na.z() * 0.12, energy);
                    lightB = trilinearLightFast(world,
                            pb.x() + tx + nb.x() * 0.12, pb.y() + ty + nb.y() * 0.12, pb.z() + tz + nb.z() * 0.12, energy);
                    lightC = trilinearLightFast(world,
                            pc.x() + tx + nc.x() * 0.12, pc.y() + ty + nc.y() * 0.12, pc.z() + tz + nc.z() * 0.12, energy);
                    if (vd != null) {
                        Vec pd = vd.pos(), nd = vd.normal();
                        lightD = trilinearLightFast(world,
                                pd.x() + tx + nd.x() * 0.12, pd.y() + ty + nd.y() * 0.12, pd.z() + tz + nd.z() * 0.12, energy);
                    } else {
                        lightD = lightC;
                    }
                    if (hasLightStyle) {
                        lightA = applyStyleLight(lightA, style);
                        lightB = applyStyleLight(lightB, style);
                        lightC = applyStyleLight(lightC, style);
                        lightD = applyStyleLight(lightD, style);
                    }
                    if ((lightA | lightB | lightC | lightD) != 0) anyNonZeroLight = true;
                } else {
                    lightA = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                            n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pa, na, energy);
                    lightB = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                            n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pb, nb, energy);
                    lightC = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                            n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pc, nc, energy);
                    if (vd != null) {
                        lightD = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                                n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, vd.pos(), vd.normal(), energy);
                    } else {
                        lightD = lightC;
                    }
                    if (hasLightStyle) {
                        lightA = applyStyleLight(lightA, style);
                        lightB = applyStyleLight(lightB, style);
                        lightC = applyStyleLight(lightC, style);
                        lightD = applyStyleLight(lightD, style);
                    }
                    if ((lightA | lightB | lightC | lightD) != 0) anyNonZeroLight = true;
                }
                float ua = remapWhiteUv ? whiteU : (hasUv ? (float) va.u() * uvScaleU + uvOffU : (float) va.u());
                float vaUv = remapWhiteUv ? whiteV : (hasUv ? (float) va.v() * uvScaleV + uvOffV : (float) va.v());
                float ub = remapWhiteUv ? whiteU : (hasUv ? (float) vb.u() * uvScaleU + uvOffU : (float) vb.u());
                float vbUv = remapWhiteUv ? whiteV : (hasUv ? (float) vb.v() * uvScaleV + uvOffV : (float) vb.v());
                float uc = remapWhiteUv ? whiteU : (hasUv ? (float) vc.u() * uvScaleU + uvOffU : (float) vc.u());
                float vcUv = remapWhiteUv ? whiteV : (hasUv ? (float) vc.v() * uvScaleV + uvOffV : (float) vc.v());
                int colA = applyBlockFaceShade(color, na, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                int colB = applyBlockFaceShade(color, nb, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                int colC = applyBlockFaceShade(color, nc, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, ua, vaUv, lightA, useBlockFormat);
                emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, ub, vbUv, lightB, useBlockFormat);
                emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                if (vd != null) {
                    Vec pd = vd.pos();
                    double dx = pd.x() - originX, dy = pd.y() - originY, dz = pd.z() - originZ;
                    if (dx < minX) minX = dx; if (dx > maxX) maxX = dx;
                    if (dy < minY) minY = dy; if (dy > maxY) maxY = dy;
                    if (dz < minZ) minZ = dz; if (dz > maxZ) maxZ = dz;
                    float ud = remapWhiteUv ? whiteU : (hasUv ? (float) vd.u() * uvScaleU + uvOffU : (float) vd.u());
                    float vdUv = remapWhiteUv ? whiteV : (hasUv ? (float) vd.v() * uvScaleV + uvOffV : (float) vd.v());
                    int colD = applyBlockFaceShade(color, vd.normal(), useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                    emitLocalVertex(builder, (float) dx, (float) dy, (float) dz, vd.normal(), colD, ud, vdUv, lightD, useBlockFormat);
                    if (recordPosNorm) {
                        pnCursor = appendPosNorm(pnCursor,
                                new Vec((pa.x() + pb.x() + pc.x() + pd.x()) * 0.25,
                                        (pa.y() + pb.y() + pc.y() + pd.y()) * 0.25,
                                        (pa.z() + pb.z() + pc.z() + pd.z()) * 0.25), na);
                    }
                } else {
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                    if (recordPosNorm) {
                        pnCursor = appendPosNorm(pnCursor,
                                new Vec((pa.x() + pb.x() + pc.x()) * (1.0 / 3.0),
                                        (pa.y() + pb.y() + pc.y()) * (1.0 / 3.0),
                                        (pa.z() + pb.z() + pc.z()) * (1.0 / 3.0)), na);
                    }
                }
            } else {
                var lt = tris.get(i);
                Vec pa = lt.a(), pb = lt.b(), pc = lt.c();
                Vec n = pb.minus(pa).cross(pc.minus(pa));
                double len = Math.sqrt(n.dot(n));
                if (len <= 1e-12) continue;
                n = n.times(1.0 / len);
                double ax = pa.x() - originX, ay = pa.y() - originY, az = pa.z() - originZ;
                double bx = pb.x() - originX, by = pb.y() - originY, bz = pb.z() - originZ;
                double cx = pc.x() - originX, cy = pc.y() - originY, cz = pc.z() - originZ;
                if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                if (by < minY) minY = by; if (by > maxY) maxY = by;
                if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;
                int light;
                if (constLight) {
                    light = constLightVal;
                } else if (linearIdentity) {
                    light = trilinearLightFast(world,
                            pa.x() + tx + n.x() * 0.12, pa.y() + ty + n.y() * 0.12, pa.z() + tz + n.z() * 0.12, energy);
                    if (hasLightStyle) light = applyStyleLight(light, style);
                } else {
                    light = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                            n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pa, n, energy);
                    if (hasLightStyle) light = applyStyleLight(light, style);
                }
                if (light != 0) anyNonZeroLight = true;
                float u0 = hasUv ? uvOffU : 0f;
                float v0 = hasUv ? uvOffV : 0f;
                float u1 = hasUv ? uvScaleU + uvOffU : 1f;
                float v1 = hasUv ? uvScaleV + uvOffV : 1f;
                int colFace = applyBlockFaceShade(color, n, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                emitLocalVertex(builder, (float) ax, (float) ay, (float) az, n, colFace, u0, v0, light, useBlockFormat);
                emitLocalVertex(builder, (float) bx, (float) by, (float) bz, n, colFace, u1, v0, light, useBlockFormat);
                emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, n, colFace, u1, v1, light, useBlockFormat);
                emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, n, colFace, u1, v1, light, useBlockFormat);
                if (recordPosNorm) {
                    pnCursor = appendPosNorm(pnCursor,
                            new Vec((pa.x() + pb.x() + pc.x()) * (1.0 / 3.0),
                                    (pa.y() + pb.y() + pc.y()) * (1.0 / 3.0),
                                    (pa.z() + pb.z() + pc.z()) * (1.0 / 3.0)), n);
                }
            }
        }
        bounds[0] = minX; bounds[1] = minY; bounds[2] = minZ;
        bounds[3] = maxX; bounds[4] = maxY; bounds[5] = maxZ;
        if (posNormLenOut != null) posNormLenOut[0] = pnCursor;
        return bakeWorldLight && !anyNonZeroLight;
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

    private static boolean isLod1Eligible(VanillaPassEntry vpe) {
        if (vpe.mergedSlices != null) {
            int sum = 0;
            for (int i = 0, sz = vpe.mergedSlices.size(); i < sz; i++) {
                var sl = vpe.mergedSlices.get(i);
                sum += Math.max(0, sl.mesh.end() - sl.mesh.start());
                if (sum >= VANILLA_LOD1_MIN_TRIS) return true;
            }
            return false;
        }
        if (vpe.singleMesh != null && (vpe.singleCompiled != null
                || (vpe.section.compiled() != null && !vpe.section.compiled().isEmpty()))) {
            return (vpe.singleMesh.end() - vpe.singleMesh.start()) >= VANILLA_LOD1_MIN_TRIS;
        }
        return false;
    }

    private static boolean isPoseFar(Pose pose, Vec eye, double distSq) {
        Vec t = pose.translation();
        if (t.x() == 0.0 && t.y() == 0.0 && t.z() == 0.0) return false;
        double dx = t.x() - eye.x(), dy = t.y() - eye.y(), dz = t.z() - eye.z();
        return dx * dx + dy * dy + dz * dz > distSq;
    }

    private static IndexedLodMesh getOrBuildVanillaLod(CompiledMesh compiled, RendererBackend.Submesh mesh) {
        return IndexedLodMesh.getOrBuild(compiled, mesh.start(), mesh.end());
    }

    private static boolean appendCompiledSliceQuads(BufferBuilder builder, CompiledMesh compiled,
                                                    RendererBackend.Submesh mesh, Pose localPose, Pose groupPose,
                                                    InstanceStyle groupStyle,
                                                    ClientLevel world,
                                                    double originX, double originY, double originZ,
                                                    boolean bakeWorldLight, boolean useBlockFormat,
                                                    boolean useLod1,
                                                    double[] bounds, boolean recordPosNorm, int[] posNormCursorBox) {
        int triCount = mesh.end() - mesh.start();
        if (triCount <= 0) return false;

        boolean linearIdentity = groupPose.isLinearIdentity();
        double r00 = 1, r10 = 0, r20 = 0, r01 = 0, r11 = 1, r21 = 0, r02 = 0, r12 = 0, r22 = 1;
        double n00 = 1, n10 = 0, n20 = 0, n01 = 0, n11 = 1, n21 = 0, n02 = 0, n12 = 0, n22 = 1;
        if (!linearIdentity) {
            groupPose.writeLinear3x3(MAT_GROUP_ROT);
            r00 = MAT_GROUP_ROT[0]; r10 = MAT_GROUP_ROT[1]; r20 = MAT_GROUP_ROT[2];
            r01 = MAT_GROUP_ROT[3]; r11 = MAT_GROUP_ROT[4]; r21 = MAT_GROUP_ROT[5];
            r02 = MAT_GROUP_ROT[6]; r12 = MAT_GROUP_ROT[7]; r22 = MAT_GROUP_ROT[8];
            groupPose.writeNormal3x3(MAT_GROUP_NORMAL);
            n00 = MAT_GROUP_NORMAL[0]; n10 = MAT_GROUP_NORMAL[1]; n20 = MAT_GROUP_NORMAL[2];
            n01 = MAT_GROUP_NORMAL[3]; n11 = MAT_GROUP_NORMAL[4]; n21 = MAT_GROUP_NORMAL[5];
            n02 = MAT_GROUP_NORMAL[6]; n12 = MAT_GROUP_NORMAL[7]; n22 = MAT_GROUP_NORMAL[8];
        }
        Vec pt = groupPose.translation();
        double tx = pt.x(), ty = pt.y(), tz = pt.z();

        boolean sliceIdentity = localPose == Pose.IDENTITY;
        boolean sliceLinearNonId = !sliceIdentity && !localPose.isLinearIdentity();
        boolean sliceFlipsWinding = sliceLinearNonId && localPose.flipsWinding();
        double sr00 = 1, sr10 = 0, sr20 = 0, sr01 = 0, sr11 = 1, sr21 = 0, sr02 = 0, sr12 = 0, sr22 = 1;
        double sn00 = 1, sn10 = 0, sn20 = 0, sn01 = 0, sn11 = 1, sn21 = 0, sn02 = 0, sn12 = 0, sn22 = 1;
        if (sliceLinearNonId) {
            localPose.writeLinear3x3(MAT_SLICE_ROT);
            sr00 = MAT_SLICE_ROT[0]; sr10 = MAT_SLICE_ROT[1]; sr20 = MAT_SLICE_ROT[2];
            sr01 = MAT_SLICE_ROT[3]; sr11 = MAT_SLICE_ROT[4]; sr21 = MAT_SLICE_ROT[5];
            sr02 = MAT_SLICE_ROT[6]; sr12 = MAT_SLICE_ROT[7]; sr22 = MAT_SLICE_ROT[8];
            localPose.writeNormal3x3(MAT_SLICE_NORMAL);
            sn00 = MAT_SLICE_NORMAL[0]; sn10 = MAT_SLICE_NORMAL[1]; sn20 = MAT_SLICE_NORMAL[2];
            sn01 = MAT_SLICE_NORMAL[3]; sn11 = MAT_SLICE_NORMAL[4]; sn21 = MAT_SLICE_NORMAL[5];
            sn02 = MAT_SLICE_NORMAL[6]; sn12 = MAT_SLICE_NORMAL[7]; sn22 = MAT_SLICE_NORMAL[8];
        }
        Vec spt = sliceIdentity ? Vec.ZERO : localPose.translation();
        double stx = spt.x(), sty = spt.y(), stz = spt.z();

        double minX = bounds[0], minY = bounds[1], minZ = bounds[2];
        double maxX = bounds[3], maxY = bounds[4], maxZ = bounds[5];
        boolean anyNonZeroLight = false;
        int pnCursor = posNormCursorBox != null ? posNormCursorBox[0] : 0;

        InstanceStyle style = groupStyle.compose(mesh.style());
        boolean emissiveFull = isStyleFullBright(style);
        boolean constLight = !bakeWorldLight || emissiveFull || isStyleLightConstant(style);
        int constLightVal = constLight ? applyStyleLight(LightTexture.FULL_BRIGHT, style) : 0;
        boolean hasLightStyle = style.isEmissive() || style.hasLightOverride();
        boolean hasUv = style.hasUvTransform();
        float uvOffU = style.uvOffU(), uvOffV = style.uvOffV();
        float uvScaleU = style.uvScaleU(), uvScaleV = style.uvScaleV();

        int color = applyVanillaStyleColor(mesh.argb(), style, useBlockFormat, isTranslucent(mesh));
        boolean remapWhiteUv = isParametricWindowMaterial(mesh.material());
        float whiteU = 0f, whiteV = 0f;
        if (remapWhiteUv) {
            float[] glassBounds = isParametricWindowGlass(mesh.material()) ? windowGlassAlphaAtlasBounds() : null;
            if (glassBounds != null) {
                float alpha01 = ((color >>> 24) & 0xFF) / 255f;
                whiteU = windowGlassAlphaU(glassBounds, alpha01);
                whiteV = glassBounds[2];
                color = (color & 0x00FFFFFF) | 0xFF000000;
            } else {
                float[] uv = whiteBlockSpriteUv();
                whiteU = uv[0];
                whiteV = uv[1];
            }
        }

        // Seam-locked LOD1 path for Iris shadow pass & distant (>48m) high-poly carriages: ~40-65% fewer triangles!
        if (useLod1 && triCount >= 384) {
            IndexedLodMesh lod = getOrBuildVanillaLod(compiled, mesh);
            if (lod.lodCount > 1) {
                int off = lod.lodIndexOffset[1];
                int endIdx = off + lod.lodIndexCount[1];
                float[] verts = lod.vertices;
                int[] inds = lod.indices;
                for (int idx = off; idx + 2 < endIdx; idx += 3) {
                    int b0 = inds[idx] * IndexedLodMesh.FLOATS_PER_VERTEX;
                    int b1 = inds[idx + 1] * IndexedLodMesh.FLOATS_PER_VERTEX;
                    int b2 = inds[idx + 2] * IndexedLodMesh.FLOATS_PER_VERTEX;
                    Vec pa = new Vec(verts[b0], verts[b0 + 1], verts[b0 + 2]);
                    Vec pb = new Vec(verts[b1], verts[b1 + 1], verts[b1 + 2]);
                    Vec pc = new Vec(verts[b2], verts[b2 + 1], verts[b2 + 2]);
                    Vec na = new Vec(verts[b0 + 3], verts[b0 + 4], verts[b0 + 5]);
                    Vec nb = new Vec(verts[b1 + 3], verts[b1 + 4], verts[b1 + 5]);
                    Vec nc = new Vec(verts[b2 + 3], verts[b2 + 4], verts[b2 + 5]);
                    if (!sliceIdentity) {
                        if (sliceLinearNonId) {
                            pa = new Vec(sr00 * pa.x() + sr01 * pa.y() + sr02 * pa.z() + stx,
                                    sr10 * pa.x() + sr11 * pa.y() + sr12 * pa.z() + sty,
                                    sr20 * pa.x() + sr21 * pa.y() + sr22 * pa.z() + stz);
                            pb = new Vec(sr00 * pb.x() + sr01 * pb.y() + sr02 * pb.z() + stx,
                                    sr10 * pb.x() + sr11 * pb.y() + sr12 * pb.z() + sty,
                                    sr20 * pb.x() + sr21 * pb.y() + sr22 * pb.z() + stz);
                            pc = new Vec(sr00 * pc.x() + sr01 * pc.y() + sr02 * pc.z() + stx,
                                    sr10 * pc.x() + sr11 * pc.y() + sr12 * pc.z() + sty,
                                    sr20 * pc.x() + sr21 * pc.y() + sr22 * pc.z() + stz);
                            na = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, na);
                            nb = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, nb);
                            nc = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, nc);
                        } else {
                            pa = new Vec(pa.x() + stx, pa.y() + sty, pa.z() + stz);
                            pb = new Vec(pb.x() + stx, pb.y() + sty, pb.z() + stz);
                            pc = new Vec(pc.x() + stx, pc.y() + sty, pc.z() + stz);
                        }
                    }
                    double ax = pa.x() - originX, ay = pa.y() - originY, az = pa.z() - originZ;
                    double bx = pb.x() - originX, by = pb.y() - originY, bz = pb.z() - originZ;
                    double cx = pc.x() - originX, cy = pc.y() - originY, cz = pc.z() - originZ;
                    if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                    if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                    if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                    if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                    if (by < minY) minY = by; if (by > maxY) maxY = by;
                    if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                    if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                    if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;

                    int light;
                    if (!bakeWorldLight || emissiveFull || constLight) {
                        light = constLightVal;
                        if (light != 0) anyNonZeroLight = true;
                    } else if (linearIdentity) {
                        light = trilinearLightFast(world, pa.x() + tx + na.x() * 0.12, pa.y() + ty + na.y() * 0.12, pa.z() + tz + na.z() * 0.12, 0.0);
                        if (hasLightStyle) light = applyStyleLight(light, style);
                        if (light != 0) anyNonZeroLight = true;
                    } else {
                        light = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                                n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pa, na, 0.0);
                        if (hasLightStyle) light = applyStyleLight(light, style);
                        if (light != 0) anyNonZeroLight = true;
                    }
                    float u0 = remapWhiteUv ? whiteU : (hasUv ? verts[b0 + 6] * uvScaleU + uvOffU : verts[b0 + 6]);
                    float v0 = remapWhiteUv ? whiteV : (hasUv ? verts[b0 + 7] * uvScaleV + uvOffV : verts[b0 + 7]);
                    float u1 = remapWhiteUv ? whiteU : (hasUv ? verts[b1 + 6] * uvScaleU + uvOffU : verts[b1 + 6]);
                    float v1 = remapWhiteUv ? whiteV : (hasUv ? verts[b1 + 7] * uvScaleV + uvOffV : verts[b1 + 7]);
                    float u2 = remapWhiteUv ? whiteU : (hasUv ? verts[b2 + 6] * uvScaleU + uvOffU : verts[b2 + 6]);
                    float v2 = remapWhiteUv ? whiteV : (hasUv ? verts[b2 + 7] * uvScaleV + uvOffV : verts[b2 + 7]);
                    int colA = applyBlockFaceShade(color, na, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                    int colB = applyBlockFaceShade(color, nb, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                    int colC = applyBlockFaceShade(color, nc, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                    if (!sliceFlipsWinding) {
                        emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, u0, v0, light, useBlockFormat);
                        emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, u1, v1, light, useBlockFormat);
                        emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, u2, v2, light, useBlockFormat);
                        emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, u2, v2, light, useBlockFormat);
                    } else {
                        emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, u0, v0, light, useBlockFormat);
                        emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, u2, v2, light, useBlockFormat);
                        emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, u1, v1, light, useBlockFormat);
                        emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, u1, v1, light, useBlockFormat);
                    }
                }
                bounds[0] = minX; bounds[1] = minY; bounds[2] = minZ;
                bounds[3] = maxX; bounds[4] = maxY; bounds[5] = maxZ;
                if (posNormCursorBox != null) posNormCursorBox[0] = pnCursor;
                return anyNonZeroLight;
            }
        }

        var tris = compiled.triangles();

        for (int i = mesh.start(); i < mesh.end(); i++) {
            var ct = tris.get(i);
            var va = ct.a(); var vb = ct.b(); var vc = ct.c();
            CompiledMesh.Vertex vd = null;
            if (i + 1 < mesh.end()) {
                var next = tris.get(i + 1);
                if (canMergeCompiledQuad(ct, next)) {
                    vd = next.c();
                    i++;
                }
            }
            Vec pa = va.pos(), pb = vb.pos(), pc = vc.pos();
            Vec na = va.normal(), nb = vb.normal(), nc = vc.normal();
            if (!sliceIdentity) {
                if (sliceLinearNonId) {
                    pa = new Vec(sr00 * pa.x() + sr01 * pa.y() + sr02 * pa.z() + stx,
                            sr10 * pa.x() + sr11 * pa.y() + sr12 * pa.z() + sty,
                            sr20 * pa.x() + sr21 * pa.y() + sr22 * pa.z() + stz);
                    pb = new Vec(sr00 * pb.x() + sr01 * pb.y() + sr02 * pb.z() + stx,
                            sr10 * pb.x() + sr11 * pb.y() + sr12 * pb.z() + sty,
                            sr20 * pb.x() + sr21 * pb.y() + sr22 * pb.z() + stz);
                    pc = new Vec(sr00 * pc.x() + sr01 * pc.y() + sr02 * pc.z() + stx,
                            sr10 * pc.x() + sr11 * pc.y() + sr12 * pc.z() + sty,
                            sr20 * pc.x() + sr21 * pc.y() + sr22 * pc.z() + stz);
                    na = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, na);
                    nb = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, nb);
                    nc = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, nc);
                } else {
                    pa = new Vec(pa.x() + stx, pa.y() + sty, pa.z() + stz);
                    pb = new Vec(pb.x() + stx, pb.y() + sty, pb.z() + stz);
                    pc = new Vec(pc.x() + stx, pc.y() + sty, pc.z() + stz);
                }
            }
            Vec pd = null, nd = null;
            if (vd != null) {
                pd = vd.pos(); nd = vd.normal();
                if (!sliceIdentity) {
                    if (sliceLinearNonId) {
                        pd = new Vec(sr00 * pd.x() + sr01 * pd.y() + sr02 * pd.z() + stx,
                                sr10 * pd.x() + sr11 * pd.y() + sr12 * pd.z() + sty,
                                sr20 * pd.x() + sr21 * pd.y() + sr22 * pd.z() + stz);
                        nd = transformAndNormalizeNormal(sn00, sn10, sn20, sn01, sn11, sn21, sn02, sn12, sn22, nd);
                    } else {
                        pd = new Vec(pd.x() + stx, pd.y() + sty, pd.z() + stz);
                    }
                }
            }

            double ax = pa.x() - originX, ay = pa.y() - originY, az = pa.z() - originZ;
            double bx = pb.x() - originX, by = pb.y() - originY, bz = pb.z() - originZ;
            double cx = pc.x() - originX, cy = pc.y() - originY, cz = pc.z() - originZ;
            if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
            if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
            if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
            if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
            if (by < minY) minY = by; if (by > maxY) maxY = by;
            if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
            if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
            if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
            if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;

            int lightA, lightB, lightC, lightD;
            if (!bakeWorldLight || emissiveFull || constLight) {
                lightA = lightB = lightC = lightD = constLightVal;
                if (constLightVal != 0) anyNonZeroLight = true;
            } else if (linearIdentity) {
                lightA = trilinearLightFast(world, pa.x() + tx + na.x() * 0.12, pa.y() + ty + na.y() * 0.12, pa.z() + tz + na.z() * 0.12, 0.0);
                lightB = trilinearLightFast(world, pb.x() + tx + nb.x() * 0.12, pb.y() + ty + nb.y() * 0.12, pb.z() + tz + nb.z() * 0.12, 0.0);
                lightC = trilinearLightFast(world, pc.x() + tx + nc.x() * 0.12, pc.y() + ty + nc.y() * 0.12, pc.z() + tz + nc.z() * 0.12, 0.0);
                lightD = pd != null
                        ? trilinearLightFast(world, pd.x() + tx + nd.x() * 0.12, pd.y() + ty + nd.y() * 0.12, pd.z() + tz + nd.z() * 0.12, 0.0)
                        : lightC;
                if (hasLightStyle) {
                    lightA = applyStyleLight(lightA, style);
                    lightB = applyStyleLight(lightB, style);
                    lightC = applyStyleLight(lightC, style);
                    lightD = applyStyleLight(lightD, style);
                }
                if ((lightA | lightB | lightC | lightD) != 0) anyNonZeroLight = true;
            } else {
                lightA = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                        n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pa, na, 0.0);
                lightB = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                        n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pb, nb, 0.0);
                lightC = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                        n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pc, nc, 0.0);
                lightD = pd != null
                        ? samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22,
                                n00, n10, n20, n01, n11, n21, n02, n12, n22, tx, ty, tz, pd, nd, 0.0)
                        : lightC;
                if (hasLightStyle) {
                    lightA = applyStyleLight(lightA, style);
                    lightB = applyStyleLight(lightB, style);
                    lightC = applyStyleLight(lightC, style);
                    lightD = applyStyleLight(lightD, style);
                }
                if ((lightA | lightB | lightC | lightD) != 0) anyNonZeroLight = true;
            }

            float ua = remapWhiteUv ? whiteU : (hasUv ? (float) va.u() * uvScaleU + uvOffU : (float) va.u());
            float vaUv = remapWhiteUv ? whiteV : (hasUv ? (float) va.v() * uvScaleV + uvOffV : (float) va.v());
            float ub = remapWhiteUv ? whiteU : (hasUv ? (float) vb.u() * uvScaleU + uvOffU : (float) vb.u());
            float vbUv = remapWhiteUv ? whiteV : (hasUv ? (float) vb.v() * uvScaleV + uvOffV : (float) vb.v());
            float uc = remapWhiteUv ? whiteU : (hasUv ? (float) vc.u() * uvScaleU + uvOffU : (float) vc.u());
            float vcUv = remapWhiteUv ? whiteV : (hasUv ? (float) vc.v() * uvScaleV + uvOffV : (float) vc.v());

            int colA = applyBlockFaceShade(color, na, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
            int colB = applyBlockFaceShade(color, nb, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
            int colC = applyBlockFaceShade(color, nc, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
            if (pd != null) {
                double dx = pd.x() - originX, dy = pd.y() - originY, dz = pd.z() - originZ;
                if (dx < minX) minX = dx; if (dx > maxX) maxX = dx;
                if (dy < minY) minY = dy; if (dy > maxY) maxY = dy;
                if (dz < minZ) minZ = dz; if (dz > maxZ) maxZ = dz;
                float ud = remapWhiteUv ? whiteU : (hasUv ? (float) vd.u() * uvScaleU + uvOffU : (float) vd.u());
                float vdUv = remapWhiteUv ? whiteV : (hasUv ? (float) vd.v() * uvScaleV + uvOffV : (float) vd.v());
                int colD = applyBlockFaceShade(color, nd, useBlockFormat && !emissiveFull, linearIdentity, n00, n10, n20, n01, n11, n21, n02, n12, n22);
                if (!sliceFlipsWinding) {
                    emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, ua, vaUv, lightA, useBlockFormat);
                    emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, ub, vbUv, lightB, useBlockFormat);
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                    emitLocalVertex(builder, (float) dx, (float) dy, (float) dz, nd, colD, ud, vdUv, lightD, useBlockFormat);
                } else {
                    emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, ua, vaUv, lightA, useBlockFormat);
                    emitLocalVertex(builder, (float) dx, (float) dy, (float) dz, nd, colD, ud, vdUv, lightD, useBlockFormat);
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                    emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, ub, vbUv, lightB, useBlockFormat);
                }
                emittedQuadCount++;
                if (recordPosNorm) {
                    pnCursor = appendPosNorm(pnCursor,
                            new Vec((pa.x() + pb.x() + pc.x() + pd.x()) * 0.25,
                                    (pa.y() + pb.y() + pc.y() + pd.y()) * 0.25,
                                    (pa.z() + pb.z() + pc.z() + pd.z()) * 0.25), na);
                }
            } else {
                if (!sliceFlipsWinding) {
                    emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, ua, vaUv, lightA, useBlockFormat);
                    emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, ub, vbUv, lightB, useBlockFormat);
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                } else {
                    emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, colA, ua, vaUv, lightA, useBlockFormat);
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, colC, uc, vcUv, lightC, useBlockFormat);
                    emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, ub, vbUv, lightB, useBlockFormat);
                    emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, colB, ub, vbUv, lightB, useBlockFormat);
                }
                emittedQuadCount++;
                if (recordPosNorm) {
                    pnCursor = appendPosNorm(pnCursor,
                            new Vec((pa.x() + pb.x() + pc.x()) * (1.0 / 3.0),
                                    (pa.y() + pb.y() + pc.y()) * (1.0 / 3.0),
                                    (pa.z() + pb.z() + pc.z()) * (1.0 / 3.0)), na);
                }
            }
        }
        bounds[0] = minX; bounds[1] = minY; bounds[2] = minZ;
        bounds[3] = maxX; bounds[4] = maxY; bounds[5] = maxZ;
        if (posNormCursorBox != null) posNormCursorBox[0] = pnCursor;
        return anyNonZeroLight;
    }

    /** Fast in-place UV2 light patching for moving carriages: 1 sample/quad + uniform-grid fast path! */
    private static boolean relightDynamicBatchInPlace(VanillaBatch batch, VanillaArena va, Pose pose, ClientLevel world) {
        if (batch.baseWords == null || batch.localPosNorm == null || va.uv2IntOffset < 0
                || batch.arenaFirst < 0 || batch.quadCount <= 0) {
            return false;
        }
        int quadCount = batch.quadCount;
        int vertCount = quadCount * 4;
        int strideInts = va.vertexStride / Integer.BYTES;
        int wordCount = vertCount * strideInts;
        if (batch.baseWords.length < wordCount || batch.localPosNorm.length < quadCount * 6) return false;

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
            if (lightPatchScratch.length < wordCount) {
                lightPatchScratch = new int[Math.max(wordCount, Math.max(4096, lightPatchScratch.length * 2))];
            }
            System.arraycopy(batch.baseWords, 0, lightPatchScratch, 0, wordCount);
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
                float[] pn = batch.localPosNorm;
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
            va.arena.uploadInts(batch.arenaFirst, lightPatchScratch, wordCount);
            batch.allZeroLight = !anyNonZero;
            batch.zeroRetries = batch.allZeroLight ? batch.zeroRetries + 1 : 0;
            return true;
        } finally {
            lightGridValid = false;
        }
    }

    private static VanillaBatch buildOrGetVanillaBatch(VanillaPassEntry vpe, VanillaBatchKey key,
                                                       VanillaBatch existingBatch, Pose pose,
                                                       InstanceStyle groupStyle,
                                                       RendererBackend.Snapshot scene, ClientLevel world,
                                                       boolean shadow, boolean useBlockFormat, boolean useLod1) {
        long group = vpe.group;
        RendererBackend.Section section = vpe.section;
        VanillaBatch batch = existingBatch != null ? existingBatch : VANILLA_BATCHES.get(key);
        long nowTick = world != null ? world.getGameTime() : 0L;
        List<Triangle> deformedTris = vpe.mergedSlices == null ? scene.deformed().get(group) : null;
        List<Vec> deformedNormals = deformedTris != null ? scene.deformedNormals(group) : List.of();
        boolean staticWorld = deformedTris == null
                && section.revision().host() instanceof StructureRevision.SurfaceHostId.World
                && pose.isLinearIdentity()
                && pose.translation().equals(Vec.ZERO);
        boolean sameStyle = batch != null && (batch.bakedStyle == groupStyle || groupStyle.equals(batch.bakedStyle));
        boolean sameGeoAndDeform = batch != null && batch.section == section
                && batch.bakedDeform == deformedTris
                && batch.bakedDeformNormals == deformedNormals
                && sameStyle;

        if (sameGeoAndDeform
                && (shadow || useLod1 || batch.constantLight)
                && (batch.empty || (batch.arena != null && batch.arenaFirst >= 0))) {
            // Shadow, distant LOD1, & constant-light (emissive/full-override) batches reuse the exact same pooled Arena slot without CPU relights!
            return batch;
        }

        // Fast zero-rebuild UV2 patch when ONLY (blockLightOverride, skyLightOverride) changed on a moving Tier.BASIC carriage!
        if (!sameStyle
                && batch != null && batch.section == section
                && batch.bakedDeform == deformedTris
                && batch.bakedDeformNormals == deformedNormals
                && !staticWorld && !useLod1 && deformedTris == null
                && batch.canFastUniformPatch
                && sameNonLightStyle(batch.bakedStyle, groupStyle)
                && isStyleLightConstant(groupStyle)
                && batch.baseWords != null
                && batch.arena != null && batch.arenaFirst >= 0 && batch.arena.uv2IntOffset >= 0) {
            InstanceStyle effLightStyle = vpe.mergedSlices != null
                    ? groupStyle
                    : groupStyle.compose(vpe.singleMesh.style());
            int packedLight = applyStyleLight(LightTexture.FULL_BRIGHT, effLightStyle);
            patchUniformLightInPlace(batch, batch.arena, packedLight);
            batch.bakedStyle = groupStyle;
            batch.relightStyle = batch.fixedLightQuadBits != null ? InstanceStyle.DEFAULT : effLightStyle;
            batch.constantLight = true;
            batch.bakedTick = nowTick;
            return batch;
        }

        long secRev;
        int bx = 0, by = 0, bz = 0, yawBucket = 0;
        if (staticWorld) {
            if (batch != null && batch.hasBounds) {
                int sx = ((int) Math.floor(batch.localOrigin.x() + batch.centerX)) >> 4;
                int sy = ((int) Math.floor(batch.localOrigin.y() + batch.centerY)) >> 4;
                int sz = ((int) Math.floor(batch.localOrigin.z() + batch.centerZ)) >> 4;
                secRev = ClientRenderState.sectionLightRevision(sx, sy, sz);
            } else {
                var cell = ((StructureRevision.SurfaceHostId.World) section.revision().host()).cell();
                secRev = ClientRenderState.sectionLightRevision(cell.x(), cell.y(), cell.z());
            }
        } else {
            Vec pt = pose.translation();
            bx = (int) Math.floor(pt.x());
            by = (int) Math.floor(pt.y());
            bz = (int) Math.floor(pt.z());
            yawBucket = quantizeRotation(pose);
            secRev = ClientRenderState.sectionLightRevision(bx >> 4, by >> 4, bz >> 4);
        }

        if (sameGeoAndDeform
                && (batch.empty || (batch.arena != null && batch.arenaFirst >= 0))) {
            boolean retryAllZero = batch.allZeroLight && batch.zeroRetries < 20 && nowTick != batch.bakedTick;
            if (staticWorld) {
                if (!retryAllZero && batch.bakedSectionRev == secRev) {
                    return batch;
                }
            } else {
                if (!retryAllZero
                        && batch.bakedSectionRev == secRev
                        && ((batch.bakedBlockX == bx && batch.bakedBlockY == by && batch.bakedBlockZ == bz
                        && batch.bakedYawBucket == yawBucket)
                        || Math.abs(nowTick - batch.bakedTick) < 8L)) {
                    return batch;
                }
                if (!retryAllZero && batch.hasBounds && world != null) {
                    double ox = batch.localOrigin.x(), oy = batch.localOrigin.y(), oz = batch.localOrigin.z();
                    int p0 = probeWorldLight(world, pose.apply(new Vec(ox + batch.minX, oy + batch.centerY, oz + batch.minZ)));
                    int p1 = probeWorldLight(world, pose.apply(new Vec(ox + batch.centerX, oy + batch.centerY, oz + batch.centerZ)));
                    int p2 = probeWorldLight(world, pose.apply(new Vec(ox + batch.maxX, oy + batch.centerY, oz + batch.maxZ)));
                    if (lightCloseEnough(p0, batch.probe0) && lightCloseEnough(p1, batch.probe1) && lightCloseEnough(p2, batch.probe2)) {
                        batch.bakedTick = nowTick;
                        batch.bakedBlockX = bx; batch.bakedBlockY = by; batch.bakedBlockZ = bz;
                        batch.bakedYawBucket = yawBucket;
                        batch.bakedSectionRev = secRev;
                        return batch;
                    }
                    // Amortize moving-carriage relights across frames (at most 1 batch/frame) to prevent burst frame spikes!
                    if (vanillaRelightsThisFrame >= MAX_VANILLA_RELIGHTS_PER_FRAME) {
                        return batch;
                    }
                    // Moving carriage light changed -> fast in-place UV2 patch into the SAME Arena slot!
                    if (batch.arena != null && engine().lighting() == RendererBackend.Lighting.OFF
                            && relightDynamicBatchInPlace(batch, batch.arena, pose, world)) {
                        vanillaRelightsThisFrame++;
                        batch.bakedTick = nowTick;
                        batch.bakedSectionRev = secRev;
                        batch.bakedBlockX = bx; batch.bakedBlockY = by; batch.bakedBlockZ = bz;
                        batch.bakedYawBucket = yawBucket;
                        batch.probe0 = p0; batch.probe1 = p1; batch.probe2 = p2;
                        return batch;
                    }
                }
            }
        }

        boolean merged = vpe.mergedSlices != null;
        CompiledMesh compiled = merged ? null : (vpe.singleCompiled != null ? vpe.singleCompiled : section.compiled());
        var tris = merged ? null : scene.triangles(group);
        boolean useCompiled = !merged && compiled != null && !compiled.isEmpty()
                && (deformedTris == null || compiled.triangles().size() == tris.size());
        int triCount = 0;
        boolean batchConstantLight;
        InstanceStyle batchRelightStyle;
        boolean mixedPerSliceLight = false;
        boolean hasPartialSliceLight = false;
        if (merged) {
            boolean allConst = !vpe.mergedSlices.isEmpty();
            for (int si = 0, ssz = vpe.mergedSlices.size(); si < ssz; si++) {
                var sl = vpe.mergedSlices.get(si);
                triCount += Math.max(0, sl.mesh.end() - sl.mesh.start());
                InstanceStyle partStyle = sl.mesh.style();
                if (partStyle.isEmissive() || partStyle.hasLightOverride()) {
                    mixedPerSliceLight = true;
                    if (!isStyleLightConstant(partStyle)) {
                        hasPartialSliceLight = true;
                    }
                }
                if (!isStyleLightConstant(groupStyle.compose(partStyle))) {
                    allConst = false;
                }
            }
            batchConstantLight = allConst;
            batchRelightStyle = mixedPerSliceLight ? InstanceStyle.DEFAULT : groupStyle;
        } else {
            triCount = vpe.singleMesh.end() - vpe.singleMesh.start();
            InstanceStyle partStyle = vpe.singleMesh.style();
            if ((partStyle.isEmissive() || partStyle.hasLightOverride()) && !isStyleLightConstant(partStyle)) {
                hasPartialSliceLight = true;
            }
            InstanceStyle eff = groupStyle.compose(partStyle);
            batchConstantLight = isStyleLightConstant(eff);
            batchRelightStyle = eff;
        }
        boolean canFastUniformPatch = !staticWorld && !useLod1 && deformedTris == null
                && !hasPartialSliceLight
                && engine().lighting() == RendererBackend.Lighting.OFF;
        if (batch == null) {
            batch = new VanillaBatch();
            batch.blockFormat = useBlockFormat;
            VANILLA_BATCHES.put(key, batch);
        }
        boolean sameGeo = batch.section == section;
        batch.section = section;
        batch.bakedDeform = deformedTris;
        batch.bakedDeformNormals = deformedNormals;
        batch.bakedStyle = groupStyle;
        batch.relightStyle = batchRelightStyle;
        batch.constantLight = batchConstantLight;
        batch.staticWorld = staticWorld;
        batch.blockFormat = useBlockFormat;
        batch.bakedTick = nowTick;
        batch.bakedSectionRev = secRev;
        batch.bakedBlockX = bx; batch.bakedBlockY = by; batch.bakedBlockZ = bz;
        batch.bakedYawBucket = yawBucket;

        if (triCount <= 0) {
            freeVanillaBatchSlot(batch);
            batch.quadCount = 0;
            batch.empty = true;
            return batch;
        }

        Vec pFirst;
        if (merged) {
            var sl0 = vpe.mergedSlices.getFirst();
            Vec mp = sl0.compiled.triangles().get(sl0.mesh.start()).a().pos();
            pFirst = sl0.localPose == Pose.IDENTITY ? mp : sl0.localPose.apply(mp);
        } else {
            pFirst = (deformedTris != null || !useCompiled)
                    ? tris.get(vpe.singleMesh.start()).a()
                    : compiled.triangles().get(vpe.singleMesh.start()).a().pos();
        }
        Vec localOrigin;
        if (staticWorld) {
            // Static world sections share a 128x128x128 region origin so ALL visible sections in a region draw in 1 MDI call!
            int rx = Math.floorDiv((int) Math.floor(pFirst.x()), STATIC_REGION_SIZE);
            int ry = Math.floorDiv((int) Math.floor(pFirst.y()), STATIC_REGION_SIZE);
            int rz = Math.floorDiv((int) Math.floor(pFirst.z()), STATIC_REGION_SIZE);
            localOrigin = new Vec(rx * (double) STATIC_REGION_SIZE, ry * (double) STATIC_REGION_SIZE, rz * (double) STATIC_REGION_SIZE);
            batch.regionKey = BlockPos.asLong(rx, ry, rz);
        } else {
            localOrigin = new Vec(Math.floor(pFirst.x()), Math.floor(pFirst.y()), Math.floor(pFirst.z()));
            batch.regionKey = 0L;
        }
        double[] bounds = {
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
        };
        boolean bakeWorldLight = world != null;
        if (bakeWorldLight && !batchConstantLight && batch.hasBounds) {
            double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
            double[] wb = transformAabb(pose,
                    ox + batch.minX, oy + batch.minY, oz + batch.minZ,
                    ox + batch.maxX, oy + batch.maxY, oz + batch.maxZ);
            sampleLightGrid(world, wb[0], wb[1], wb[2], wb[3], wb[4], wb[5]);
        } else {
            lightGridValid = false;
        }

        VertexFormat baseFormat = useBlockFormat ? DefaultVertexFormat.BLOCK : DefaultVertexFormat.NEW_ENTITY;
        boolean recordPosNorm = !batchConstantLight && !mixedPerSliceLight && !useLod1
                && deformedTris == null && !staticWorld && engine().lighting() == RendererBackend.Lighting.OFF;
        int[] pnLen = recordPosNorm ? new int[1] : null;
        boolean trackFixedSliceBits = merged && mixedPerSliceLight && canFastUniformPatch;
        if (trackFixedSliceBits) {
            emittedQuadCount = 0;
            Arrays.fill(fixedLightBitsScratch, 0L);
        }
        boolean allZeroLight;
        // Allocate enough initial capacity for Iris's 52-byte extended TERRAIN/ENTITY formats
        int estBytes = Math.max(4096, triCount * 2 * 56);
        try (var mem = new ByteBufferBuilder(estBytes)) {
            var builder = new BufferBuilder(mem, VertexFormat.Mode.QUADS, baseFormat);
            if (merged) {
                boolean anyNonZero = false;
                for (int si = 0, ssz = vpe.mergedSlices.size(); si < ssz; si++) {
                    var sl = vpe.mergedSlices.get(si);
                    int qBefore = emittedQuadCount;
                    anyNonZero |= appendCompiledSliceQuads(builder, sl.compiled, sl.mesh, sl.localPose, pose, groupStyle, world,
                            localOrigin.x(), localOrigin.y(), localOrigin.z(), bakeWorldLight, useBlockFormat,
                            useLod1, bounds, recordPosNorm, pnLen);
                    if (trackFixedSliceBits) {
                        InstanceStyle ps = sl.mesh.style();
                        if (ps.isEmissive() || ps.hasLightOverride()) {
                            markFixedLightQuadRange(qBefore, emittedQuadCount);
                        }
                    }
                }
                allZeroLight = bakeWorldLight && !anyNonZero;
            } else if (useLod1 && useCompiled && deformedTris == null) {
                boolean anyNonZero = appendCompiledSliceQuads(builder, compiled, vpe.singleMesh, Pose.IDENTITY, pose, groupStyle, world,
                        localOrigin.x(), localOrigin.y(), localOrigin.z(), bakeWorldLight, useBlockFormat,
                        true, bounds, false, null);
                allZeroLight = bakeWorldLight && !anyNonZero;
            } else {
                allZeroLight = appendSubmeshQuads(builder, group, section, compiled, vpe.singleMesh, pose, groupStyle, scene, world,
                        localOrigin.x(), localOrigin.y(), localOrigin.z(), bakeWorldLight, useBlockFormat,
                        bounds, recordPosNorm, pnLen);
            }
            try (MeshData meshData = builder.build()) {
                if (meshData == null) {
                    freeVanillaBatchSlot(batch);
                    batch.quadCount = 0;
                    batch.empty = true;
                    batch.baseWords = null;
                    batch.localPosNorm = null;
                } else {
                    // CRITICAL: Iris MixinBufferBuilder extends DefaultVertexFormat.BLOCK -> IrisVertexFormats.TERRAIN (52B)
                    // inside BufferBuilder.<init>, so always key VanillaArena by meshData.drawState().format()!
                    VertexFormat actualFormat = meshData.drawState().format();
                    VanillaArena va = getVanillaArena(actualFormat, useBlockFormat);
                    int vertCount = meshData.drawState().vertexCount();
                    int quadCount = vertCount / 4;
                    ByteBuffer vbuf = meshData.vertexBuffer();
                    int byteLen = vertCount * va.vertexStride;
                    if (quadCount <= 0 || vbuf == null || vbuf.remaining() < byteLen) {
                        freeVanillaBatchSlot(batch);
                        batch.quadCount = 0;
                        batch.empty = true;
                    } else {
                        sharedQuadIbo.ensureQuads(quadCount);
                        if (batch.arena != va || batch.arenaFirst < 0 || vertCount > batch.arenaCap) {
                            freeVanillaBatchSlot(batch);
                            batch.arena = va;
                            batch.arenaFirst = va.arena.allocate(vertCount);
                            batch.arenaCap = vertCount;
                        }
                        va.arena.uploadBytes(batch.arenaFirst, vbuf, byteLen);
                        batch.quadCount = quadCount;
                        batch.empty = false;
                        boolean needBaseWords = (recordPosNorm || canFastUniformPatch)
                                && va.uv2IntOffset >= 0 && (byteLen & 3) == 0;
                        if (needBaseWords) {
                            int wordCount = byteLen / Integer.BYTES;
                            int[] words = new int[wordCount];
                            int prevPos = vbuf.position();
                            int prevLim = vbuf.limit();
                            vbuf.limit(prevPos + byteLen);
                            vbuf.asIntBuffer().get(words);
                            vbuf.limit(prevLim).position(prevPos);
                            batch.baseWords = words;
                            batch.localPosNorm = (recordPosNorm && pnLen != null && pnLen[0] == quadCount * 6)
                                    ? Arrays.copyOf(posNormScratch, pnLen[0])
                                    : null;
                            if (trackFixedSliceBits && emittedQuadCount == quadCount) {
                                int bitWords = (quadCount + 63) >>> 6;
                                batch.fixedLightQuadBits = Arrays.copyOf(fixedLightBitsScratch, bitWords);
                                batch.canFastUniformPatch = true;
                            } else if (!trackFixedSliceBits && canFastUniformPatch) {
                                batch.fixedLightQuadBits = null;
                                batch.canFastUniformPatch = true;
                            } else {
                                batch.fixedLightQuadBits = null;
                                batch.canFastUniformPatch = false;
                            }
                        } else {
                            batch.baseWords = null;
                            batch.localPosNorm = null;
                            batch.fixedLightQuadBits = null;
                            batch.canFastUniformPatch = false;
                        }
                    }
                }
            }
        } finally {
            lightGridValid = false;
        }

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
            double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
            batch.probe0 = probeWorldLight(world, pose.apply(new Vec(ox + batch.minX, oy + batch.centerY, oz + batch.minZ)));
            batch.probe1 = probeWorldLight(world, pose.apply(new Vec(ox + batch.centerX, oy + batch.centerY, oz + batch.centerZ)));
            batch.probe2 = probeWorldLight(world, pose.apply(new Vec(ox + batch.maxX, oy + batch.centerY, oz + batch.maxZ)));
        }
        batch.allZeroLight = allZeroLight;
        batch.zeroRetries = allZeroLight ? (sameGeo ? batch.zeroRetries + 1 : 1) : 0;
        return batch;
    }

    private static final double[] SCRATCH_WORLD_AABB = new double[6];

    private static double[] transformAabb(Pose pose,
                                          double minX, double minY, double minZ,
                                          double maxX, double maxY, double maxZ) {
        poseRotationMatrix(pose, MAT_GROUP_ROT);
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

    private static int samplePoseLight(ClientLevel world,
                                       double r00, double r10, double r20,
                                       double r01, double r11, double r21,
                                       double r02, double r12, double r22,
                                       double n00, double n10, double n20,
                                       double n01, double n11, double n21,
                                       double n02, double n12, double n22,
                                       double tx, double ty, double tz,
                                       Vec p, Vec n, double energy) {
        double wx = r00 * p.x() + r01 * p.y() + r02 * p.z() + tx;
        double wy = r10 * p.x() + r11 * p.y() + r12 * p.z() + ty;
        double wz = r20 * p.x() + r21 * p.y() + r22 * p.z() + tz;
        double wnx = n00 * n.x() + n01 * n.y() + n02 * n.z();
        double wny = n10 * n.x() + n11 * n.y() + n12 * n.z();
        double wnz = n20 * n.x() + n21 * n.y() + n22 * n.z();
        double len2 = wnx * wnx + wny * wny + wnz * wnz;
        if (len2 > 1e-12) {
            double inv = 0.12 / Math.sqrt(len2);
            wnx *= inv; wny *= inv; wnz *= inv;
        } else {
            wnx = wny = wnz = 0.0;
        }
        return trilinearLightFast(world, wx + wnx, wy + wny, wz + wnz, energy);
    }

    private static int applyBlockFaceShade(int argb, Vec n, boolean apply, boolean linearIdentity,
                                           double n00, double n10, double n20,
                                           double n01, double n11, double n21,
                                           double n02, double n12, double n22) {
        if (!apply) return argb;
        double nx = n.x(), ny = n.y(), nz = n.z();
        if (!linearIdentity) {
            double wx = n00 * nx + n01 * ny + n02 * nz;
            double wy = n10 * nx + n11 * ny + n12 * nz;
            double wz = n20 * nx + n21 * ny + n22 * nz;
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

    private static void emitLocalVertex(BufferBuilder c, float x, float y, float z, Vec n,
                                        int color, float u, float v, int light, boolean blockFormat) {
        var vc = c.addVertex(x, y, z).setColor(color).setUv(u, v);
        if (!blockFormat) vc.setOverlay(OverlayTexture.NO_OVERLAY);
        vc.setLight(light).setNormal((float) n.x(), (float) n.y(), (float) n.z());
    }

    static RenderType renderTypeFor(Pass layer, ResourceLocation texLoc, boolean useBlockFormat) {
        if (useBlockFormat) {
            return switch (layer) {
                case CUTOUT, SHADOW_CUTOUT -> RenderType.cutoutMipped();
                case TRANSLUCENT, SHADOW_TRANSLUCENT -> RenderType.translucent();
                default -> RenderType.solid();
            };
        }
        return switch (layer) {
            case CUTOUT, SHADOW_CUTOUT -> RenderType.entityCutoutNoCull(texLoc);
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> RenderType.entityTranslucent(texLoc);
            default -> RenderType.entitySolid(texLoc);
        };
    }

    static RenderType renderTypeFor(Pass layer, ResourceLocation texLoc, boolean useBlockFormat, float cutoutAlphaThreshold) {
        if (cutoutAlphaThreshold < 0.0f) {
            return renderTypeFor(layer, texLoc, useBlockFormat);
        }
        boolean isTranslucentPass = layer == Pass.TRANSLUCENT || layer == Pass.SHADOW_TRANSLUCENT;
        if (isTranslucentPass) {
            return renderTypeFor(layer, texLoc, useBlockFormat);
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
        boolean shadow = pass.name().startsWith("SHADOW_");
        long frame = engine().route().frameId();
        String fmtKey = engine().route().tier().name() + ":" + ClientRenderState.pack;
        if (!fmtKey.equals(lastVanillaFormatKey)) {
            clearVanillaBatches();
            lastVanillaFormatKey = fmtKey;
        }
        if (vanillaLightCacheFrame != frame) {
            vanillaLightCacheFrame = frame;
            VANILLA_LIGHT_CACHE.clear();
            vanillaRelightsThisFrame = 0;
        }
        evictStaleVanillaBatches(scene);

        Matrix4f activeProj = projection != null ? projection : RenderSystem.getProjectionMatrix();
        boolean hasFrustum = extractFrustumPlanes(activeProj, modelView, FRUSTUM_PLANES);
        boolean anyTranslucentTint = hasAnyTranslucentGroupTint(scene);
        List<VanillaPassEntry> entries = onlyGroups != null
                ? vanillaEntriesForOnlyGroups(pass, scene, onlyGroups, anyTranslucentTint)
                : vanillaEntriesForPass(pass, scene, anyTranslucentTint);
        var worldPoses = scene.world();
        var ownership = engine().ownership();
        boolean fastOwnership = !ownership.hasExternalAssignments();

        Map<VanillaTypeArenaKey, VanillaRenderGroup> drawsByType = null;
        boolean needEntityLight = false;
        int submittedCount = 0;
        boolean skipOpaqueForTint = anyTranslucentTint && (pass == Pass.SOLID || pass == Pass.CUTOUT);

        for (int i = 0, sz = entries.size(); i < sz; i++) {
            VanillaPassEntry vpe = entries.get(i);
            if (onlyGroups != null && !onlyGroups.contains(vpe.group)) continue;
            if (skipOpaqueForTint && scene.groupStyle(vpe.group).isTranslucentTint()) continue;
            Pose groupPose = worldPoses.get(vpe.group);
            if (groupPose == null) continue;
            Pose pose = vpe.singleLocalPose == Pose.IDENTITY ? groupPose : groupPose.compose(vpe.singleLocalPose);
            InstanceStyle groupStyle = scene.hasGroupStyles() ? scene.groupStyle(vpe.group) : InstanceStyle.DEFAULT;
            float effectiveCutout = resolveVanillaCutoutThreshold(vpe, groupStyle);
            boolean flipsWinding = pose != Pose.IDENTITY && pose.flipsWinding();
            boolean canLod1 = isLod1Eligible(vpe);
            boolean useLod1 = canLod1 && (shadow || isPoseFar(pose, eye, VANILLA_LOD1_DIST_SQ));
            if (!fastOwnership) {
                var key = new Key(view, pass, vpe.group, new SubmeshTag(vpe.material, vpe.start));
                ownership.assignDefault(key, Owner.HEXIE);
                final Map<VanillaTypeArenaKey, VanillaRenderGroup>[] mapBox = new Map[]{drawsByType};
                final boolean[] entLightBox = {needEntityLight};
                ownership.submit(key, Owner.HEXIE, () -> {
                    ResourceLocation texLoc = resolveTexture(vpe.material, pass);
                    boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
                    VanillaBatchKey batchKey = vpe.batchKey(useBlockFormat, useLod1);
                    VanillaBatch existing = VANILLA_BATCHES.get(batchKey);
                    if (hasFrustum) {
                        if (existing != null && existing.section == vpe.section && existing.hasBounds) {
                            if (!isBatchVisible(pose, existing.localOrigin, existing.centerX, existing.centerY, existing.centerZ, existing.radius, eye, shadow)) {
                                return;
                            }
                        } else if (existing == null && !isUnbuiltWorldSectionVisible(vpe.section, groupPose, eye, shadow)) {
                            return;
                        }
                    }
                    VanillaBatch batch = buildOrGetVanillaBatch(vpe, batchKey, existing, pose, groupStyle, scene, world, shadow, useBlockFormat, useLod1);
                    if (batch.empty || batch.arena == null || batch.arenaFirst < 0 || batch.quadCount <= 0) return;
                    if (hasFrustum && batch.hasBounds && !isBatchVisible(pose, batch.localOrigin, batch.centerX, batch.centerY, batch.centerZ, batch.radius, eye, shadow)) {
                        return;
                    }
                    if (!useBlockFormat && !shadow && pass != Pass.TRANSLUCENT) entLightBox[0] = true;
                    RenderType type = renderTypeFor(pass, texLoc, useBlockFormat, effectiveCutout);
                    boolean groupNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT
                            || (effectiveCutout > 0.0f && pass != Pass.TRANSLUCENT && pass != Pass.SHADOW_TRANSLUCENT);
                    if (mapBox[0] == null) mapBox[0] = new LinkedHashMap<>();
                    var groupKey = new VanillaTypeArenaKey(type, batch.arena);
                    VanillaRenderGroup grp = mapBox[0].computeIfAbsent(groupKey, k -> new VanillaRenderGroup(type, batch.arena, groupNoCull));
                    if (batch.staticWorld) grp.addStatic(batch);
                    else grp.addDynamic(batch, pose, flipsWinding);
                });
                drawsByType = mapBox[0];
                needEntityLight = entLightBox[0];
            } else {
                submittedCount++;
                ResourceLocation texLoc = resolveTexture(vpe.material, pass);
                boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
                VanillaBatchKey batchKey = vpe.batchKey(useBlockFormat, useLod1);
                VanillaBatch existing = VANILLA_BATCHES.get(batchKey);
                if (hasFrustum && !scene.deformed().containsKey(vpe.group)) {
                    if (existing != null && existing.section == vpe.section && existing.hasBounds) {
                        if (!isBatchVisible(pose, existing.localOrigin, existing.centerX, existing.centerY, existing.centerZ, existing.radius, eye, shadow)) {
                            continue;
                        }
                    } else if (existing == null && !isUnbuiltWorldSectionVisible(vpe.section, groupPose, eye, shadow)) {
                        continue;
                    }
                }
                VanillaBatch batch = buildOrGetVanillaBatch(vpe, batchKey, existing, pose, groupStyle, scene, world, shadow, useBlockFormat, useLod1);
                if (batch.empty || batch.arena == null || batch.arenaFirst < 0 || batch.quadCount <= 0) continue;
                if (hasFrustum && batch.hasBounds && !isBatchVisible(pose, batch.localOrigin, batch.centerX, batch.centerY, batch.centerZ, batch.radius, eye, shadow)) {
                    continue;
                }
                if (!useBlockFormat && !shadow && pass != Pass.TRANSLUCENT) needEntityLight = true;
                RenderType type = renderTypeFor(pass, texLoc, useBlockFormat, effectiveCutout);
                boolean groupNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT
                        || (effectiveCutout > 0.0f && pass != Pass.TRANSLUCENT && pass != Pass.SHADOW_TRANSLUCENT);
                if (drawsByType == null) drawsByType = new LinkedHashMap<>();
                var groupKey = new VanillaTypeArenaKey(type, batch.arena);
                VanillaRenderGroup grp = drawsByType.computeIfAbsent(groupKey, k -> new VanillaRenderGroup(type, batch.arena, groupNoCull));
                if (batch.staticWorld) grp.addStatic(batch);
                else grp.addDynamic(batch, pose, flipsWinding);
            }
        }
        if (fastOwnership && submittedCount > 0) {
            ownership.recordFastHexieSubmitted(submittedCount);
        }

        if (drawsByType != null && !drawsByType.isEmpty()) {
            if (needEntityLight && world != null) {
                if (world.effects().constantAmbientLight()) Lighting.setupNetherLevel();
                else Lighting.setupLevel();
            }
            // Keep hardware backface culling ON for SOLID & SHADOW_SOLID (2x faster Iris shadow rasterization!)
            boolean forceNoCull = pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT;
            var window = Minecraft.getInstance().getWindow();
            boolean useMdi = vanillaIndirectRing != null && GL.getCapabilities().OpenGL43;

            for (var grp : drawsByType.values()) {
                if (grp.isEmpty()) continue;
                RenderType type = grp.type;
                VanillaArena va = grp.arena;
                if (va == null || va.arena.vbo() == 0 || sharedQuadIbo == null || sharedQuadIbo.ibo() == 0) continue;

                // Pre-pack all DrawElementsIndirectCommands for static regions before setting up RenderType state
                int staticCmdOffset = 0;
                int[] regionFirsts = null;
                int[] regionCounts = null;
                Vec[] regionOrigins = null;
                int regionCount = 0;
                if (useMdi && grp.staticByRegion != null && !grp.staticByRegion.isEmpty()) {
                    int totalStaticCmds = 0;
                    for (var list : grp.staticByRegion.values()) totalStaticCmds += list.size();
                    if (totalStaticCmds > 0) {
                        regionCount = grp.staticByRegion.size();
                        regionFirsts = new int[regionCount];
                        regionCounts = new int[regionCount];
                        regionOrigins = new Vec[regionCount];
                        ByteBuffer cmdBuf = vanillaIndirectRing.scratch(totalStaticCmds * 20);
                        int rIdx = 0;
                        int cmdIdx = 0;
                        for (var list : grp.staticByRegion.values()) {
                            regionFirsts[rIdx] = cmdIdx;
                            regionCounts[rIdx] = list.size();
                            regionOrigins[rIdx] = list.getFirst().localOrigin;
                            for (int k = 0, lsz = list.size(); k < lsz; k++) {
                                VanillaBatch b = list.get(k);
                                // DrawElementsIndirectCommand { count, instanceCount, firstIndex, baseVertex, baseInstance }
                                cmdBuf.putInt(b.quadCount * 6).putInt(1).putInt(0).putInt(b.arenaFirst).putInt(0);
                                cmdIdx++;
                            }
                            rIdx++;
                        }
                        staticCmdOffset = vanillaIndirectRing.upload(frame, cmdBuf, totalStaticCmds * 20, 20);
                    }
                }

                type.setupRenderState();
                boolean groupNoCull = forceNoCull || grp.noCull;
                if (groupNoCull) RenderSystem.disableCull();
                try {
                    ShaderInstance shader = RenderSystem.getShader();
                    if (shader != null) {
                        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, activeProj, window);
                        Uniform rawChunkOffset = shader.CHUNK_OFFSET;
                        Uniform uChunkOffset = (rawChunkOffset != null && rawChunkOffset.getLocation() >= 0) ? rawChunkOffset : null;
                        if (uChunkOffset != null) uChunkOffset.set(0f, 0f, 0f);
                        boolean chunkOffsetDirty = false;
                        shader.apply();
                        try {
                            Uniform rawMV = shader.MODEL_VIEW_MATRIX;
                            Uniform uModelView = (rawMV != null && rawMV.getLocation() >= 0) ? rawMV : null;
                            Uniform rawInv = shadow ? null : shader.getUniform("ModelViewMatInverse");
                            Uniform uModelViewInv = (rawInv != null && rawInv.getLocation() >= 0) ? rawInv : null;
                            Uniform rawNrm = shadow ? null : shader.getUniform("NormalMat");
                            Uniform uNormalMat = (rawNrm != null && rawNrm.getLocation() >= 0) ? rawNrm : null;

                            boolean modelViewDirty = false;
                            boolean normalMatDirty = false;
                            boolean baseNormalReady = false;
                            boolean baseInvReady = false;
                            Matrix4f baseInv = null;

                            // Bind unified Arena VAO + shared Quad IBO ONCE for ALL static + dynamic draws!
                            va.bindVao(sharedQuadIbo);

                            // 1. Static world sections: 1 uniform upload + 1 glMultiDrawElementsIndirect per 128x128x128 region!
                            // When ChunkOffset is available (vanilla block/chunk shaders), pass (regionOrigin - eye) via
                            // ChunkOffset and keep ModelViewMat at pure camera view so fog_distance(Position + ChunkOffset)
                            // computes exact camera-to-vertex fog distance instead of region-local distance!
                            if (grp.staticByRegion != null && !grp.staticByRegion.isEmpty()) {
                                if (uChunkOffset != null && uModelViewInv != null) {
                                    baseInv = new Matrix4f(modelView).invert();
                                    baseInvReady = true;
                                    uModelViewInv.set(baseInv);
                                    uModelViewInv.upload();
                                }
                                if (useMdi && regionCount > 0) {
                                    glBindBuffer(GL_DRAW_INDIRECT_BUFFER, vanillaIndirectRing.currentBuffer());
                                    for (int r = 0; r < regionCount; r++) {
                                        Vec ro = regionOrigins[r];
                                        float dx = (float) (ro.x() - eye.x());
                                        float dy = (float) (ro.y() - eye.y());
                                        float dz = (float) (ro.z() - eye.z());
                                        if (uChunkOffset != null) {
                                            uChunkOffset.set(dx, dy, dz);
                                            uChunkOffset.upload();
                                            chunkOffsetDirty = true;
                                        } else {
                                            SCRATCH_MV.set(modelView).translate(dx, dy, dz);
                                            if (uModelView != null) {
                                                uModelView.set(SCRATCH_MV);
                                                uModelView.upload();
                                                modelViewDirty = true;
                                            }
                                            if (uModelViewInv != null) {
                                                if (!baseInvReady) {
                                                    baseInv = new Matrix4f(modelView).invert();
                                                    baseInvReady = true;
                                                }
                                                SCRATCH_INV.translation(-dx, -dy, -dz).mul(baseInv);
                                                uModelViewInv.set(SCRATCH_INV);
                                                uModelViewInv.upload();
                                            }
                                        }
                                        glMultiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT,
                                                staticCmdOffset + (long) regionFirsts[r] * 20L, regionCounts[r], 20);
                                    }
                                } else {
                                    for (var list : grp.staticByRegion.values()) {
                                        Vec ro = list.getFirst().localOrigin;
                                        float dx = (float) (ro.x() - eye.x());
                                        float dy = (float) (ro.y() - eye.y());
                                        float dz = (float) (ro.z() - eye.z());
                                        if (uChunkOffset != null) {
                                            uChunkOffset.set(dx, dy, dz);
                                            uChunkOffset.upload();
                                            chunkOffsetDirty = true;
                                        } else {
                                            SCRATCH_MV.set(modelView).translate(dx, dy, dz);
                                            if (uModelView != null) {
                                                uModelView.set(SCRATCH_MV);
                                                uModelView.upload();
                                                modelViewDirty = true;
                                            }
                                            if (uModelViewInv != null) {
                                                if (!baseInvReady) {
                                                    baseInv = new Matrix4f(modelView).invert();
                                                    baseInvReady = true;
                                                }
                                                SCRATCH_INV.translation(-dx, -dy, -dz).mul(baseInv);
                                                uModelViewInv.set(SCRATCH_INV);
                                                uModelViewInv.upload();
                                            }
                                        }
                                        for (int k = 0, lsz = list.size(); k < lsz; k++) {
                                            VanillaBatch b = list.get(k);
                                            glDrawElementsBaseVertex(GL_TRIANGLES, b.quadCount * 6, GL_UNSIGNED_INT, 0L, b.arenaFirst);
                                        }
                                    }
                                }
                            }

                            // 2. Dynamic moving carriages: ZERO VAO/VBO/IBO switches! Direct glDrawElementsBaseVertex!
                            for (int mirrorPass = 0; mirrorPass < 2; mirrorPass++) {
                                List<PreparedVanillaDraw> drawList = mirrorPass == 0 ? grp.dynamicDraws : grp.mirroredDynamicDraws;
                                if (drawList == null || drawList.isEmpty()) continue;
                                if (mirrorPass == 1) glFrontFace(GL_CW);
                                try {
                                    for (int k = 0, dsz = drawList.size(); k < dsz; k++) {
                                        PreparedVanillaDraw d = drawList.get(k);
                                        Pose p = d.pose;
                                        boolean linearNonId = p != Pose.IDENTITY && !p.isLinearIdentity();
                                        boolean hasScaleOrCustom = linearNonId && (p.hasScale() || p.hasCustomLinear());
                                        Vec worldOrigin = p == Pose.IDENTITY ? d.batch.localOrigin : p.apply(d.batch.localOrigin);
                                        float dx = (float) (worldOrigin.x() - eye.x());
                                        float dy = (float) (worldOrigin.y() - eye.y());
                                        float dz = (float) (worldOrigin.z() - eye.z());

                                        if (uChunkOffset != null) {
                                            if (!linearNonId) {
                                                uChunkOffset.set(dx, dy, dz);
                                                uChunkOffset.upload();
                                                chunkOffsetDirty = true;
                                                if (modelViewDirty) {
                                                    if (uModelView != null) {
                                                        uModelView.set(modelView);
                                                        uModelView.upload();
                                                    }
                                                    if (uModelViewInv != null) {
                                                        if (!baseInvReady) {
                                                            baseInv = new Matrix4f(modelView).invertAffine();
                                                            baseInvReady = true;
                                                        }
                                                        uModelViewInv.set(baseInv);
                                                        uModelViewInv.upload();
                                                    }
                                                    modelViewDirty = false;
                                                }
                                            } else if (!hasScaleOrCustom) {
                                                // Pure rigid rotation R: M*R*(Position + R^-1*d) = M*(R*Position + d).
                                                // Preserves exact screen transform AND exact fog_distance(Position + ChunkOffset)!
                                                SCRATCH_QUAT.set((float) p.x(), (float) p.y(), (float) p.z(), (float) p.w());
                                                SCRATCH_MV.set(modelView).rotate(SCRATCH_QUAT);
                                                SCRATCH_QUAT.conjugate();
                                                SCRATCH_QUAT.transform(dx, dy, dz, SCRATCH_VEC3);
                                                uChunkOffset.set(SCRATCH_VEC3.x, SCRATCH_VEC3.y, SCRATCH_VEC3.z);
                                                uChunkOffset.upload();
                                                chunkOffsetDirty = true;
                                                if (uModelView != null) {
                                                    uModelView.set(SCRATCH_MV);
                                                    uModelView.upload();
                                                    modelViewDirty = true;
                                                }
                                                if (uModelViewInv != null) {
                                                    SCRATCH_MV.invertAffine(SCRATCH_INV);
                                                    uModelViewInv.set(SCRATCH_INV);
                                                    uModelViewInv.upload();
                                                }
                                            } else {
                                                p.writeLinear3x3(MAT_GROUP_ROT);
                                                SCRATCH_LOCAL_MAT.set(
                                                        MAT_GROUP_ROT[0], MAT_GROUP_ROT[1], MAT_GROUP_ROT[2], 0f,
                                                        MAT_GROUP_ROT[3], MAT_GROUP_ROT[4], MAT_GROUP_ROT[5], 0f,
                                                        MAT_GROUP_ROT[6], MAT_GROUP_ROT[7], MAT_GROUP_ROT[8], 0f,
                                                        0f, 0f, 0f, 1f);
                                                float det = SCRATCH_LOCAL_MAT.determinant3x3();
                                                if (Math.abs(det) > 1e-6f) {
                                                    SCRATCH_LOCAL_NORMAL.set(SCRATCH_LOCAL_MAT).invert();
                                                    float cox = SCRATCH_LOCAL_NORMAL.m00 * dx + SCRATCH_LOCAL_NORMAL.m10 * dy + SCRATCH_LOCAL_NORMAL.m20 * dz;
                                                    float coy = SCRATCH_LOCAL_NORMAL.m01 * dx + SCRATCH_LOCAL_NORMAL.m11 * dy + SCRATCH_LOCAL_NORMAL.m21 * dz;
                                                    float coz = SCRATCH_LOCAL_NORMAL.m02 * dx + SCRATCH_LOCAL_NORMAL.m12 * dy + SCRATCH_LOCAL_NORMAL.m22 * dz;
                                                    uChunkOffset.set(cox, coy, coz);
                                                    uChunkOffset.upload();
                                                    chunkOffsetDirty = true;
                                                    SCRATCH_MV.set(modelView).mul(SCRATCH_LOCAL_MAT);
                                                } else {
                                                    if (chunkOffsetDirty) {
                                                        uChunkOffset.set(0f, 0f, 0f);
                                                        uChunkOffset.upload();
                                                        chunkOffsetDirty = false;
                                                    }
                                                    SCRATCH_MV.set(modelView).translate(dx, dy, dz).mul(SCRATCH_LOCAL_MAT);
                                                }
                                                if (uModelView != null) {
                                                    uModelView.set(SCRATCH_MV);
                                                    uModelView.upload();
                                                    modelViewDirty = true;
                                                }
                                                if (uModelViewInv != null) {
                                                    SCRATCH_MV.invertAffine(SCRATCH_INV);
                                                    uModelViewInv.set(SCRATCH_INV);
                                                    uModelViewInv.upload();
                                                }
                                            }
                                        } else {
                                            SCRATCH_MV.set(modelView).translate(dx, dy, dz);
                                            if (hasScaleOrCustom) {
                                                p.writeLinear3x3(MAT_GROUP_ROT);
                                                SCRATCH_LOCAL_MAT.set(
                                                        MAT_GROUP_ROT[0], MAT_GROUP_ROT[1], MAT_GROUP_ROT[2], 0f,
                                                        MAT_GROUP_ROT[3], MAT_GROUP_ROT[4], MAT_GROUP_ROT[5], 0f,
                                                        MAT_GROUP_ROT[6], MAT_GROUP_ROT[7], MAT_GROUP_ROT[8], 0f,
                                                        0f, 0f, 0f, 1f);
                                                SCRATCH_MV.mul(SCRATCH_LOCAL_MAT);
                                            } else if (linearNonId) {
                                                SCRATCH_QUAT.set((float) p.x(), (float) p.y(), (float) p.z(), (float) p.w());
                                                SCRATCH_MV.rotate(SCRATCH_QUAT);
                                            }
                                            if (uModelView != null) {
                                                uModelView.set(SCRATCH_MV);
                                                uModelView.upload();
                                                modelViewDirty = true;
                                            }
                                            if (uModelViewInv != null) {
                                                if (linearNonId) {
                                                    SCRATCH_MV.invertAffine(SCRATCH_INV);
                                                } else {
                                                    if (!baseInvReady) {
                                                        baseInv = new Matrix4f(modelView).invertAffine();
                                                        baseInvReady = true;
                                                    }
                                                    SCRATCH_INV.translation(-dx, -dy, -dz).mul(baseInv);
                                                }
                                                uModelViewInv.set(SCRATCH_INV);
                                                uModelViewInv.upload();
                                            }
                                        }
                                        if (uNormalMat != null) {
                                            if (hasScaleOrCustom) {
                                                if (!baseNormalReady) {
                                                    SCRATCH_BASE_NORMAL.set(modelView);
                                                    baseNormalReady = true;
                                                }
                                                p.writeNormal3x3(MAT_GROUP_NORMAL);
                                                SCRATCH_LOCAL_NORMAL.set(MAT_GROUP_NORMAL);
                                                SCRATCH_BASE_NORMAL.mul(SCRATCH_LOCAL_NORMAL, SCRATCH_NORMAL);
                                                uNormalMat.set(SCRATCH_NORMAL);
                                                uNormalMat.upload();
                                                normalMatDirty = true;
                                            } else if (linearNonId) {
                                                // Pure rigid transform (scale = 1): upper-left 3x3 IS the exact normal matrix!
                                                SCRATCH_NORMAL.set(SCRATCH_MV);
                                                uNormalMat.set(SCRATCH_NORMAL);
                                                uNormalMat.upload();
                                                normalMatDirty = true;
                                            } else if (normalMatDirty) {
                                                if (!baseNormalReady) {
                                                    SCRATCH_BASE_NORMAL.set(modelView);
                                                    baseNormalReady = true;
                                                }
                                                uNormalMat.set(SCRATCH_BASE_NORMAL);
                                                uNormalMat.upload();
                                                normalMatDirty = false;
                                            }
                                        }
                                        glDrawElementsBaseVertex(GL_TRIANGLES, d.batch.quadCount * 6, GL_UNSIGNED_INT, 0L, d.batch.arenaFirst);
                                    }
                                } finally {
                                    if (mirrorPass == 1) glFrontFace(GL_CCW);
                                }
                            }
                        } finally {
                            if (uChunkOffset != null && chunkOffsetDirty) {
                                uChunkOffset.set(0f, 0f, 0f);
                                uChunkOffset.upload();
                            }
                            if (useMdi && regionCount > 0) glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
                            VertexBuffer.unbind();
                            shader.clear();
                        }
                    }
                } finally {
                    type.clearRenderState();
                    if (shadow) RenderSystem.disableCull();
                    else if (groupNoCull) RenderSystem.enableCull();
                }
            }
        }

        if ((pass == Pass.SOLID || pass == Pass.SHADOW_SOLID) && hasDemoLamps(scene)) {
            var matrix = RenderSystem.getModelViewStack();
            matrix.pushMatrix().set(modelView);
            RenderSystem.applyModelViewMatrix();
            try (var memory = new ByteBufferBuilder(4096)) {
                var buffers = MultiBufferSource.immediate(memory);
                lamps(view, pass, scene, eye, buffers);
                buffers.endBatch();
            } finally {
                matrix.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    private static void lamps(Object view, Pass pass, RendererBackend.Snapshot scene, Vec eye, MultiBufferSource.BufferSource buffers) {
        var key = new Key(view, pass, 0, "lamp markers");
        engine().ownership().assign(key, Owner.HEXIE);
        engine().ownership().submit(key, Owner.HEXIE, () -> {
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
        });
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
                    long key = BlockPos.asLong(gx, gy, gz);
                    int l = cache.get(key);
                    if (l == Integer.MIN_VALUE) {
                        l = LevelRenderer.getLightColor(world, probe.set(gx, gy, gz));
                        cache.put(key, l);
                    }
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
