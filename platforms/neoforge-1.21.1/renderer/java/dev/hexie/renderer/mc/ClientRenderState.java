package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;

public final class ClientRenderState {
    private ClientRenderState() {}

    @FunctionalInterface
    public interface HostFrameProvider {
        void collect(long frameId, float partialTick,
                     List<GroupPose> poses,
                     List<ProceduralDeform> deforms,
                     List<LightState> lights);
    }

    public interface BlockCasterOverride {
        /** Return true to omit this block from coarse VoxelShape box occlusion (e.g. StaticShell, glass, cut window). */
        boolean skipVoxelBox(Object level, int x, int y, int z, Object blockState);
        /** Optionally append exact world-space opaque caster triangles for a skipped block (e.g. custom-cut window). */
        default void appendExtraTriangles(Object level, int x, int y, int z, Object blockState,
                                          List<ForwardLight.CasterTri> out) {}
    }

    @FunctionalInterface
    public interface DynamicCasterProvider {
        /** Appends world-space opaque shadow triangles and moving lamps for dynamic assemblies (e.g. Create trains)
         * and returns a pose/content signature. */
        long collect(Object level, Vec focus, float partialTick, int maxTriangles,
                     List<ForwardLight.CasterTri> outTris, List<ForwardLight.Lamp> outLamps);
    }

    /** Persistent GPU shadow mesh descriptor for a dynamic assembly or shared high-poly model:
     * localVertexPositions is uploaded ONCE per (meshKey, contentRev); strideFloats is 3 (pos) or 6 (pos+uv+cutout).
     * When strideFloats == 6, vertices [0..opaqueVertexCount) are pure opaque (fast Z-only shader, no discard) and
     * [opaqueVertexCount..totalVerts) are atlas alpha-tested cutout triangles! */
    public record DynamicShadowMesh(long meshKey, long contentRev, float[] localVertexPositions,
                                    float[] modelMatrix, int strideFloats, int opaqueVertexCount) {
        public DynamicShadowMesh(long meshKey, long contentRev, float[] localVertexPositions, float[] modelMatrix) {
            this(meshKey, contentRev, localVertexPositions, modelMatrix, 3,
                    localVertexPositions == null ? 0 : localVertexPositions.length / 3);
        }
        public DynamicShadowMesh(long meshKey, long contentRev, float[] localVertexPositions,
                                 float[] modelMatrix, int strideFloats) {
            this(meshKey, contentRev, localVertexPositions, modelMatrix, strideFloats,
                    localVertexPositions == null ? 0 : localVertexPositions.length / Math.max(1, strideFloats));
        }
    }

    @FunctionalInterface
    public interface DynamicMeshProvider {
        void collect(Object level, Vec focus, float partialTick,
                     List<DynamicShadowMesh> outMeshes, List<ForwardLight.Lamp> outLamps);
    }

    /** Pure-geometry check returning the safe local Y offset strictly beneath an opaque upper ceiling lamp plate
     * (or Double.NaN if the block is not an opaque ceiling-mounted emitter). */
    @FunctionalInterface
    public interface CeilingEmitterChecker {
        double ceilingEmitterOffsetY(Object blockState);
    }

    public static DemoSceneController demo;
    public static Path config;
    public static String pack="off", reason="waiting for frame", volumeDebug="none";
    public static int terrainBatches,shipBatches,wrapperMismatches;
    public static int maxTextureSize=4096;
    private static final java.util.concurrent.atomic.AtomicLong SECTION_REVISION_COUNTER =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong WORLD_SECTION_COUNTER =
            new java.util.concurrent.atomic.AtomicLong();
    public static volatile long sectionRevision;
    public static volatile long worldSectionChangeCounter;
    public static final FrameTimings timings = new FrameTimings();
    private static final Map<String, HostFrameProvider> HOST_PROVIDERS = new ConcurrentHashMap<>();
    private static final Map<String, BlockCasterOverride> CASTER_OVERRIDES = new ConcurrentHashMap<>();
    private static final Map<String, DynamicCasterProvider> DYNAMIC_CASTER_PROVIDERS = new ConcurrentHashMap<>();
    private static final Map<String, DynamicMeshProvider> DYNAMIC_MESH_PROVIDERS = new ConcurrentHashMap<>();
    private static volatile CeilingEmitterChecker CEILING_EMITTER_CHECKER;
    private static volatile java.util.function.BooleanSupplier IRIS_SHADER_PACK_CHECK;
    private static volatile java.util.function.BooleanSupplier IRIS_SHADOW_PASS_CHECK;
    private static volatile java.util.function.Predicate<Object> WORLD_BE_SKIP_CHECK;
    private static final IdentityHashMap<Object, Boolean> FAST_SKIP_WORLD_BES = new IdentityHashMap<>(2048);
    private static final Set<Long> DIRTY_CASTER_SECTIONS = ConcurrentHashMap.newKeySet();
    private static final Set<Long> DIRTY_VOLUME_SECTIONS = ConcurrentHashMap.newKeySet();
    private static final Set<Long> DIRTY_WORLD_CHUNKS = ConcurrentHashMap.newKeySet();
    private static final Map<Long, Long> REGION_REVISIONS = new ConcurrentHashMap<>();
    private static boolean trackingActive;
    private static int minSectionX, minSectionY, minSectionZ, maxSectionX, maxSectionY, maxSectionZ;

    public static void registerHostProvider(String id, HostFrameProvider provider) {
        if (provider == null) HOST_PROVIDERS.remove(id);
        else HOST_PROVIDERS.put(id, provider);
    }

    public static void unregisterHostProvider(String id) {
        HOST_PROVIDERS.remove(id);
    }

    public static void registerBlockCasterOverride(String id, BlockCasterOverride override) {
        if (override == null) CASTER_OVERRIDES.remove(id);
        else CASTER_OVERRIDES.put(id, override);
    }

    public static void registerDynamicCasterProvider(String id, DynamicCasterProvider provider) {
        if (provider == null) DYNAMIC_CASTER_PROVIDERS.remove(id);
        else DYNAMIC_CASTER_PROVIDERS.put(id, provider);
    }

    public static void registerDynamicMeshProvider(String id, DynamicMeshProvider provider) {
        if (provider == null) DYNAMIC_MESH_PROVIDERS.remove(id);
        else DYNAMIC_MESH_PROVIDERS.put(id, provider);
    }

    public static void collectDynamicShadowMeshes(Object level, Vec focus, float partialTick,
                                                  List<DynamicShadowMesh> outMeshes, List<ForwardLight.Lamp> outLamps) {
        for (var p : DYNAMIC_MESH_PROVIDERS.values()) {
            p.collect(level, focus, partialTick, outMeshes, outLamps);
        }
    }

    public static void setCeilingEmitterChecker(CeilingEmitterChecker checker) {
        CEILING_EMITTER_CHECKER = checker;
    }

    public static double ceilingEmitterOffsetY(Object blockState) {
        CeilingEmitterChecker c = CEILING_EMITTER_CHECKER;
        return c != null ? c.ceilingEmitterOffsetY(blockState) : Double.NaN;
    }

    public static void setIrisShaderPackCheck(java.util.function.BooleanSupplier check) {
        IRIS_SHADER_PACK_CHECK = check;
    }

    public static void setIrisShadowPassCheck(java.util.function.BooleanSupplier check) {
        IRIS_SHADOW_PASS_CHECK = check;
    }

    public static void setWorldBlockEntitySkipCheck(java.util.function.Predicate<Object> check) {
        WORLD_BE_SKIP_CHECK = check;
    }

    public static void markFastSkipWorldBe(Object be) {
        if (be != null) FAST_SKIP_WORLD_BES.put(be, Boolean.TRUE);
    }

    public static void unmarkFastSkipWorldBe(Object be) {
        if (be != null) FAST_SKIP_WORLD_BES.remove(be);
    }

    public static void clearFastSkipWorldBes() {
        FAST_SKIP_WORLD_BES.clear();
    }

    public static boolean shouldSkipWorldBlockEntity(Object be) {
        if (be == null) return true;
        if (!FAST_SKIP_WORLD_BES.isEmpty() && FAST_SKIP_WORLD_BES.containsKey(be)) {
            return true;
        }
        var c = WORLD_BE_SKIP_CHECK;
        return c != null && c.test(be);
    }

    public static boolean isIrisShadowPass() {
        var c = IRIS_SHADOW_PASS_CHECK;
        return c != null && c.getAsBoolean();
    }

    public static boolean isIrisShaderPackActive() {
        var c = IRIS_SHADER_PACK_CHECK;
        if (c != null) return c.getAsBoolean();
        return demo != null && engine().route().tier() == RenderSettings.Tier.IRIS;
    }

    public static long collectDynamicCasterTriangles(Object level, Vec focus, float partialTick,
                                                     int maxTriangles, List<ForwardLight.CasterTri> outTris,
                                                     List<ForwardLight.Lamp> outLamps) {
        long sig = 17L;
        for (var p : DYNAMIC_CASTER_PROVIDERS.values()) {
            sig = sig * 31L + p.collect(level, focus, partialTick, maxTriangles, outTris, outLamps);
        }
        return sig;
    }

    public static boolean skipVoxelBox(Object level, int x, int y, int z, Object blockState) {
        for (var ov : CASTER_OVERRIDES.values()) {
            if (ov.skipVoxelBox(level, x, y, z, blockState)) return true;
        }
        return false;
    }

    public static void appendExtraCasterTriangles(Object level, int x, int y, int z, Object blockState,
                                                  List<ForwardLight.CasterTri> out) {
        for (var ov : CASTER_OVERRIDES.values()) {
            ov.appendExtraTriangles(level, x, y, z, blockState, out);
        }
    }

    public static RenderBridge bridge() {
        return demo != null ? demo.engine() : RenderBridge.ABSENT;
    }

    public static void presentAll(long frameId, float partialTick) {
        if (demo == null) return;
        var poses = new ArrayList<GroupPose>();
        var deforms = new ArrayList<ProceduralDeform>();
        var lights = new ArrayList<LightState>();
        demo.appendTo(poses, deforms, lights);
        for (var provider : HOST_PROVIDERS.values()) {
            provider.collect(frameId, partialTick, poses, deforms, lights);
        }
        demo.engine().present(new PresentationFrame(frameId, partialTick, poses, deforms, lights));
    }

    public static final class FrameTimings {
        private final long[] frameNanos = new long[120];
        private final long[] sorted = new long[frameNanos.length];
        private long lastFrameNs = Long.MIN_VALUE;
        private int next, count;
        public long presentNs, prepareNs, terrainDrawNs, geomDrawNs, volumeNs, lastCompletedGpuNs, terrainScans;
        public int mdiCommands, mdiBuckets;
        public final java.util.concurrent.atomic.AtomicInteger csgBuilds = new java.util.concurrent.atomic.AtomicInteger();
        public final java.util.concurrent.atomic.AtomicInteger meshBuilds = new java.util.concurrent.atomic.AtomicInteger();
        public final java.util.concurrent.atomic.AtomicInteger shaderLinks = new java.util.concurrent.atomic.AtomicInteger();
        public final java.util.concurrent.atomic.AtomicLong gpuUploadBytes = new java.util.concurrent.atomic.AtomicLong();
        private long presentUs, prepareUs, terrainDrawUs, geomDrawUs, volumeUs, gpuUs;
        private long gpuCullUs, gpuSolidUs, gpuCutoutUs, gpuTransUs, gpuShadowSunUs, gpuShadowPointUs, gpuPostUs;
        private int lastMdiCommands, lastMdiBuckets, lastCsgBuilds, lastMeshBuilds, lastShaderLinks;
        private long lastGpuUploadBytes;

        public void recordGpuPassTimings(long cullUs, long solidUs, long cutoutUs, long transUs,
                                         long shadowSunUs, long shadowPointUs, long postUs, long totalNs) {
            this.gpuCullUs = cullUs;
            this.gpuSolidUs = solidUs;
            this.gpuCutoutUs = cutoutUs;
            this.gpuTransUs = transUs;
            this.gpuShadowSunUs = shadowSunUs;
            this.gpuShadowPointUs = shadowPointUs;
            this.gpuPostUs = postUs;
            this.lastCompletedGpuNs = totalNs;
        }

        public void begin(long now) {
            if (lastFrameNs != Long.MIN_VALUE) {
                frameNanos[next] = now - lastFrameNs;
                next = (next + 1) % frameNanos.length;
                if (count < frameNanos.length) count++;
            }
            lastFrameNs = now;
            // Commands can arrive before terrain draws. Report the last completed frame.
            presentUs = presentNs / 1000;
            prepareUs = prepareNs / 1000;
            terrainDrawUs = terrainDrawNs / 1000;
            geomDrawUs = geomDrawNs / 1000;
            volumeUs = volumeNs / 1000;
            lastMdiCommands = mdiCommands;
            lastMdiBuckets = mdiBuckets;
            lastCsgBuilds = csgBuilds.getAndSet(0);
            lastMeshBuilds = meshBuilds.getAndSet(0);
            lastShaderLinks = shaderLinks.getAndSet(0);
            lastGpuUploadBytes = gpuUploadBytes.getAndSet(0L);
            gpuUs = lastCompletedGpuNs / 1000;
            presentNs = prepareNs = terrainDrawNs = geomDrawNs = volumeNs = 0;
            mdiCommands = 0;
            mdiBuckets = 0;
        }

        String stats() {
            System.arraycopy(frameNanos, 0, sorted, 0, count);
            Arrays.sort(sorted, 0, count);
            // Nearest-rank percentiles over the populated samples, including during warm-up.
            long p50 = count == 0 ? 0 : sorted[(count * 50 - 1) / 100];
            long p95 = count == 0 ? 0 : sorted[(count * 95 - 1) / 100];
            long max = count == 0 ? 0 : sorted[count - 1];
            return String.format(Locale.ROOT,
                    "frame P50/P95/Max=%.1f/%.1f/%.1fms | cpu(us) pres=%d prep=%d terr=%d geom=%d vol=%d | gpu(us) tot=%d cull=%d s/c/t=%d/%d/%d shd=%d+%d post=%d | mdi=%d/%dbkt csg=%d mesh=%d link=%d up=%dB scans=%d",
                    p50 / 1e6, p95 / 1e6, max / 1e6,
                    presentUs, prepareUs, terrainDrawUs, geomDrawUs, volumeUs,
                    gpuUs, gpuCullUs, gpuSolidUs, gpuCutoutUs, gpuTransUs, gpuShadowSunUs, gpuShadowPointUs, gpuPostUs,
                    lastMdiCommands, lastMdiBuckets, lastCsgBuilds, lastMeshBuilds, lastShaderLinks, lastGpuUploadBytes, terrainScans);
        }
    }

    /** Both block corners are inclusive. Sodium publishes section coordinates on the render thread. */
    public static void setTrackedBlockBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        minSectionX = minX >> 4;
        minSectionY = minY >> 4;
        minSectionZ = minZ >> 4;
        maxSectionX = maxX >> 4;
        maxSectionY = maxY >> 4;
        maxSectionZ = maxZ >> 4;
        trackingActive = true;
    }

    public static void clearTrackedBounds() {
        trackingActive = false;
        sectionRevision = 0;
        DIRTY_CASTER_SECTIONS.clear();
        DIRTY_VOLUME_SECTIONS.clear();
        REGION_REVISIONS.clear();
    }

    public static long packSectionKey(int secX, int secY, int secZ) {
        return (((long) secX & 0x3FFFFFL) << 42) | (((long) secZ & 0x3FFFFFL) << 20) | ((long) secY & 0xFFFFFL);
    }

    public static int unpackSectionX(long key) { return (int) (key >> 42); }
    public static int unpackSectionZ(long key) { return (int) ((key << 22) >> 42); }
    public static int unpackSectionY(long key) { return (int) ((key << 44) >> 44); }

    public static void drainDirtyCasterSections(Set<Long> out) {
        if (DIRTY_CASTER_SECTIONS.isEmpty()) return;
        var it = DIRTY_CASTER_SECTIONS.iterator();
        while (it.hasNext()) {
            out.add(it.next());
            it.remove();
        }
    }

    public static void drainDirtyVolumeSections(Set<Long> out) {
        if (DIRTY_VOLUME_SECTIONS.isEmpty()) return;
        var it = DIRTY_VOLUME_SECTIONS.iterator();
        while (it.hasNext()) {
            out.add(it.next());
            it.remove();
        }
    }

    public static void drainDirtyWorldChunks(Set<Long> out) {
        if (DIRTY_WORLD_CHUNKS.isEmpty()) return;
        var it = DIRTY_WORLD_CHUNKS.iterator();
        while (it.hasNext()) {
            out.add(it.next());
            it.remove();
        }
    }

    private static void markDirtyWorldChunk(int secX, int secZ) {
        worldSectionChangeCounter = WORLD_SECTION_COUNTER.incrementAndGet();
        if (DIRTY_WORLD_CHUNKS.size() < 512) {
            DIRTY_WORLD_CHUNKS.add((((long) secX) & 0xFFFFFFFFL) | ((((long) secZ) & 0xFFFFFFFFL) << 32));
        }
    }

    public static long sectionLightRevision(int secX, int secY, int secZ) {
        return sectionRevision + REGION_REVISIONS.getOrDefault(packSectionKey(secX, secY, secZ), 0L);
    }

    private static void bumpSectionLight(int secX, int secY, int secZ) {
        REGION_REVISIONS.merge(packSectionKey(secX, secY, secZ), 1L, Long::sum);
    }

    /**
     * Pure sky/block light update notification (from {@code ClientChunkCache.onLightUpdate}):
     * updates {@code WorldLightVolume} and section light revisions ONLY — never invalidates
     * world BlockEntity content scans, decal host projections, or shadow caster block geometry!
     */
    public static void onLightUpdated(int secX, int secY, int secZ) {
        bumpSectionLight(secX, secY, secZ);
        if (trackingActive && secX >= minSectionX && secX <= maxSectionX
                && secY >= minSectionY && secY <= maxSectionY && secZ >= minSectionZ && secZ <= maxSectionZ) {
            synchronized (SECTION_REVISION_COUNTER) {
                sectionRevision = SECTION_REVISION_COUNTER.incrementAndGet();
            }
            DIRTY_VOLUME_SECTIONS.add(packSectionKey(secX, secY, secZ));
        }
    }

    public static void onSectionPublished(int secX, int secY, int secZ) {
        bumpSectionLight(secX, secY, secZ);
        if (trackingActive && secX >= minSectionX && secX <= maxSectionX
                && secY >= minSectionY && secY <= maxSectionY && secZ >= minSectionZ && secZ <= maxSectionZ) {
            markDirtyWorldChunk(secX, secZ);
            synchronized (SECTION_REVISION_COUNTER) {
                sectionRevision = SECTION_REVISION_COUNTER.incrementAndGet();
            }
            long key = packSectionKey(secX, secY, secZ);
            DIRTY_CASTER_SECTIONS.add(key);
            DIRTY_VOLUME_SECTIONS.add(key);
        }
    }

    /** Marks a chunk section dirty for shadow casters and light volume after a Channel F cutout update. */
    public static void markCutoutSectionDirty(int secX, int secY, int secZ) {
        bumpSectionLight(secX, secY, secZ);
        markDirtyWorldChunk(secX, secZ);
        long key = packSectionKey(secX, secY, secZ);
        DIRTY_CASTER_SECTIONS.add(key);
        DIRTY_VOLUME_SECTIONS.add(key);
        synchronized (SECTION_REVISION_COUNTER) {
            sectionRevision = SECTION_REVISION_COUNTER.incrementAndGet();
        }
    }

    public static HexieRenderEngine engine() { return demo.engine(); }
    public static RendererBackend.Lighting lighting() {
        return demo==null?RendererBackend.Lighting.OFF:engine().lighting();
    }
    public static void save() {
        try { engine().settings().save(config); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public static String stats() {
        var e=engine();
        var l=e.lighting();
        var o=e.ownership();
        String lightingOwner=switch(e.route().tier()) {
            case IRIS -> "shader pack";
            case BASIC -> "vanilla";
            case FULL -> e.settings().isDisabled() ? "vanilla (OFF)" : "HeXie";
        };
        return e.route().tier()+" / "+e.settings().preset()+" / "+reason+" / "+pack+
                " | lighting owner="+lightingOwner+
                " | hosts="+HOST_PROVIDERS.size()+" groups="+e.sectionCount()+
                " | lights="+l.lights()+"/"+demo.lights()+" faces="+l.faces()+" rays="+l.rays()+
                " | geometry="+o.submissionsByOwner()+" missing="+o.missing()+" repeats prevented="+o.duplicatesPrevented()+
                " | terrain="+terrainBatches+" ships="+shipBatches+" sections rev="+sectionRevision+
                " MRT changes="+wrapperMismatches+" | vol="+volumeDebug+" | "+timings.stats();
    }
}
