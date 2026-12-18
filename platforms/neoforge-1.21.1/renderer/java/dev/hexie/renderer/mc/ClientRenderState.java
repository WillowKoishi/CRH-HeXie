package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import it.unimi.dsi.fastutil.longs.Long2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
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
    public static volatile long sectionRevision;
    public static volatile long worldSectionChangeCounter;
    public static final FrameTimings timings = new FrameTimings();
    private static final Map<String, HostFrameProvider> HOST_PROVIDERS = new ConcurrentHashMap<>();
    private static final Map<String, BlockCasterOverride> CASTER_OVERRIDES = new LinkedHashMap<>();
    private static volatile BlockCasterOverride[] casterOverrides = new BlockCasterOverride[0];
    private static final Map<String, DynamicCasterProvider> DYNAMIC_CASTER_PROVIDERS = new ConcurrentHashMap<>();
    private static final Map<String, DynamicMeshProvider> DYNAMIC_MESH_PROVIDERS = new ConcurrentHashMap<>();
    private static volatile CeilingEmitterChecker CEILING_EMITTER_CHECKER;
    private static volatile java.util.function.BooleanSupplier IRIS_SHADER_PACK_CHECK;
    private static volatile java.util.function.BooleanSupplier IRIS_SHADOW_PASS_CHECK;
    private static volatile java.util.function.Predicate<Object> WORLD_BE_SKIP_CHECK;
    private static final IdentityHashMap<Object, Boolean> FAST_SKIP_WORLD_BES = new IdentityHashMap<>(2048);
    // Vanilla compilation and cutouts can arrive on workers. Guard the read set, both
    // windows and the publication counters with the same monitor, including drains.
    private static final DirtyWindow CASTER_SECTIONS = new DirtyWindow();
    private static final DirtyWindow VOLUME_SECTIONS = new DirtyWindow();
    private static final LongOpenHashSet DIRTY_WORLD_CHUNKS = new LongOpenHashSet(512);

    // Only vanilla light consumers need per-section stamps. Sodium can publish or
    // retire millions of sections without any of them ever having a light consumer.
    static final int MAX_LIGHT_READERS = 8192;
    private static Long2LongLinkedOpenHashMap lightReaders;
    private static long lightClock;

    private static final class DirtyWindow {
        private final LongOpenHashSet dirty = new LongOpenHashSet();
        private int minX, minY, minZ, maxX = -1, maxY, maxZ;

        void move(int x0, int y0, int z0, int x1, int y1, int z1) {
            minX = x0 >> 4;
            minY = y0 >> 4;
            minZ = z0 >> 4;
            maxX = x1 >> 4;
            maxY = y1 >> 4;
            maxZ = z1 >> 4;
            // The other consumer may be disabled for an entire trip. Never carry
            // the old window's pending work along with the camera.
            if (!dirty.isEmpty()) {
                dirty.removeIf((long key) -> !contains(unpackSectionX(key), unpackSectionY(key), unpackSectionZ(key)));
            }
        }

        private boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        boolean mark(int x, int y, int z, long key) {
            if (!contains(x, y, z)) return false;
            dirty.add(key);
            return true;
        }

        void clear() {
            minX = 0;
            maxX = -1;
            dirty.clear();
        }
    }

    public static void registerHostProvider(String id, HostFrameProvider provider) {
        if (provider == null) HOST_PROVIDERS.remove(id);
        else HOST_PROVIDERS.put(id, provider);
    }

    public static void unregisterHostProvider(String id) {
        HOST_PROVIDERS.remove(id);
    }

    public static synchronized void registerBlockCasterOverride(String id, BlockCasterOverride override) {
        if (override == null) CASTER_OVERRIDES.remove(id);
        else CASTER_OVERRIDES.put(id, override);
        casterOverrides = CASTER_OVERRIDES.values().toArray(BlockCasterOverride[]::new);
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
        for (var ov : casterOverrides) {
            if (ov.skipVoxelBox(level, x, y, z, blockState)) return true;
        }
        return false;
    }

    public static void appendExtraCasterTriangles(Object level, int x, int y, int z, Object blockState,
                                                  List<ForwardLight.CasterTri> out) {
        for (var ov : casterOverrides) {
            ov.appendExtraTriangles(level, x, y, z, blockState, out);
        }
    }

    public static RenderBridge bridge() {
        return demo != null ? demo.engine() : RenderBridge.ABSENT;
    }

    public static void presentAll(long frameId, float partialTick) {
        if (demo == null) return;
        var previous = demo.engine().snapshot();
        int poseCount = previous == null ? 0 : previous.frame().poses().size();
        // Keep the collector lists frame-local. Size the large one from the previous
        // frame so moving trains do not repeatedly grow and copy its backing array.
        var poses = poseCount == 0 ? new ArrayList<GroupPose>() : new ArrayList<GroupPose>(poseCount);
        var deforms = new ArrayList<ProceduralDeform>();
        var lights = new ArrayList<LightState>();
        demo.appendTo(poses, deforms, lights);
        for (var provider : HOST_PROVIDERS.values()) {
            provider.collect(frameId, partialTick, poses, deforms, lights);
        }
        // Most sources keep their immutable group records while a vehicle is at rest.
        // Preserve the snapshot's list only after comparing the complete, ordered input.
        List<GroupPose> submitted = previous != null && poses.equals(previous.frame().poses())
                ? previous.frame().poses() : poses;
        demo.engine().present(new PresentationFrame(frameId, partialTick, submitted, deforms, lights));
    }

    public static final class FrameTimings {
        private final long[] frameNanos = new long[120];
        private final long[] sorted = new long[frameNanos.length];
        private long lastFrameNs = Long.MIN_VALUE;
        private int next, count;
        public long presentNs, prepareNs, terrainDrawNs, geomDrawNs, volumeNs, lastCompletedGpuNs, terrainScans;
        public int mdiCommands, mdiBuckets, casterSections;
        public long shadowUploadBytes;
        private long presentUs, prepareUs, terrainDrawUs, geomDrawUs, volumeUs, gpuUs;
        private int lastMdiCommands, lastMdiBuckets, lastCasterSections;
        private long lastShadowUploadKiB;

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
            gpuUs = lastMdiCommands > 0 && demo != null && engine().route().tier() == RenderSettings.Tier.IRIS
                    && lastCompletedGpuNs > 0 ? lastCompletedGpuNs / 1000 : -1;
            lastCasterSections = casterSections;
            lastShadowUploadKiB = (shadowUploadBytes + 1023) / 1024;
            shadowUploadBytes = 0L;
            casterSections = 0;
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
                    "frame P50/P95/Max=%.1f/%.1f/%.1fms | hexie(us) pres=%d prep=%d terr=%d geom=%d gpu=%s vol=%d mdi=%d/%dbkt scans=%d sections=%d shadowUpload=%dKiB",
                    p50 / 1e6, p95 / 1e6, max / 1e6, presentUs, prepareUs, terrainDrawUs, geomDrawUs, gpuUs < 0 ? "n/a" : Long.toString(gpuUs), volumeUs,
                    lastMdiCommands, lastMdiBuckets, terrainScans, lastCasterSections, lastShadowUploadKiB);
        }
    }

    /** Both block corners are inclusive. Kept for clients that track a common window. */
    public static synchronized void setTrackedBlockBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        CASTER_SECTIONS.move(minX, minY, minZ, maxX, maxY, maxZ);
        VOLUME_SECTIONS.move(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static synchronized void setTrackedCasterBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        CASTER_SECTIONS.move(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static synchronized void setTrackedVolumeBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        VOLUME_SECTIONS.move(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public static synchronized void clearTrackedBounds() {
        CASTER_SECTIONS.clear();
        VOLUME_SECTIONS.clear();
        DIRTY_WORLD_CHUNKS.clear();
        lightReaders = null;
        // A batch may survive a resource reload or dimension change.
        ++lightClock;
        sectionRevision = 0;
    }

    public static long packSectionKey(int secX, int secY, int secZ) {
        return (((long) secX & 0x3FFFFFL) << 42) | (((long) secZ & 0x3FFFFFL) << 20) | ((long) secY & 0xFFFFFL);
    }

    public static int unpackSectionX(long key) { return (int) (key >> 42); }
    public static int unpackSectionZ(long key) { return (int) ((key << 22) >> 42); }
    public static int unpackSectionY(long key) { return (int) ((key << 44) >> 44); }

    private static void drain(LongOpenHashSet pending, Set<Long> out) {
        if (pending.isEmpty()) return;
        out.addAll(pending);
        pending.clear();
    }

    public static synchronized void drainDirtyCasterSections(Set<Long> out) {
        drain(CASTER_SECTIONS.dirty, out);
    }

    public static synchronized void drainDirtyVolumeSections(Set<Long> out) {
        drain(VOLUME_SECTIONS.dirty, out);
    }

    public static synchronized void drainDirtyWorldChunks(Set<Long> out) {
        drain(DIRTY_WORLD_CHUNKS, out);
    }

    public static long sectionLightRevision(int secX, int secY, int secZ) {
        return sectionLightRevision(packSectionKey(secX, secY, secZ));
    }

    /** Binary compatibility for renderers holding a boxed key. */
    public static long sectionLightRevision(Long key) {
        return sectionLightRevision(key.longValue());
    }

    /** Register on demand, even outside the shadow and volume windows (BASIC tier). */
    public static synchronized long sectionLightRevision(long key) {
        if (lightReaders == null) {
            lightReaders = new Long2LongLinkedOpenHashMap(256);
            lightReaders.defaultReturnValue(-1L);
        }
        long stamp = lightReaders.getAndMoveToLast(key);
        if (stamp < 0) {
            // Every publication, unload and reset advances the clock. A miss
            // after eviction therefore sees any intervening change. Reads alone
            // must not force relights, even when the working set exceeds the cap.
            if (lightReaders.size() >= MAX_LIGHT_READERS) lightReaders.removeFirstLong();
            stamp = lightClock;
            lightReaders.put(key, stamp);
        }
        return Math.max(sectionRevision, stamp);
    }

    /** Forget a retired or replaced client column. Section Y is half open. */
    public static synchronized void forgetChunkLight(int secX, int secZ, int minY, int maxYExclusive) {
        ++lightClock;
        if (lightReaders == null || lightReaders.isEmpty()) return;
        for (int y = minY; y < maxYExclusive; y++) {
            lightReaders.remove(packSectionKey(secX, y, secZ));
        }
    }

    public static void onSectionPublished(int secX, int secY, int secZ) {
        sectionChanged(secX, secY, secZ, false);
    }

    public static void markCutoutSectionDirty(int secX, int secY, int secZ) {
        sectionChanged(secX, secY, secZ, true);
    }

    private static synchronized void sectionChanged(int x, int y, int z, boolean cutout) {
        long key = packSectionKey(x, y, z);
        // Publishing (including Sodium's null-info removal) can only retire
        // entries. Repeated notifications before the next draw need no storage.
        if (lightReaders != null) lightReaders.remove(key);
        long stamp = ++lightClock;
        if (DIRTY_WORLD_CHUNKS.size() < 512) {
            DIRTY_WORLD_CHUNKS.add((x & 0xffffffffL) | ((long) z << 32));
        }
        boolean caster = CASTER_SECTIONS.mark(x, y, z, key);
        boolean volume = VOLUME_SECTIONS.mark(x, y, z, key);
        // V3's cutout clusters also observe this counter without an active window.
        if (cutout || caster || volume) sectionRevision = stamp;
        ++worldSectionChangeCounter;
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
