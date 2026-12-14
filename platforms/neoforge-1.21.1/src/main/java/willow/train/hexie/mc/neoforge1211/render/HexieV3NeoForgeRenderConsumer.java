package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.GizmoOverlay;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.ImageSource;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.LightState;
import dev.hexie.renderer.PixelImageSource;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.VectorSurfaceSpec;
import dev.hexie.renderer.ViewportScene;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.mc.RenderSettings;
import dev.hexie.renderer.neoforge.BakedPaintTextureCache;
import dev.hexie.renderer.neoforge.HexieClient;
import dev.hexie.renderer.neoforge.OpeningCutoutController;
import dev.hexie.renderer.neoforge.Viewport3DRenderer;
import dev.hexie.renderer.neoforge.text.VectorSurfaceManager;
import dev.hexie.renderer.parse.CompiledMesh;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderConsumer;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Pure, thin API-6 ({@link RenderConsumer}) translator forwarding pure-Java {@link RenderSubmission}
 * payloads directly into the standalone renderer ({@link HexieRenderEngine} / {@link HexieClient}).
 *
 * <p>SOLE bridge package in {@code platforms/neoforge-1.21.1/src/main/java} importing
 * {@code dev.hexie.renderer.*}. Contains ZERO {@code BlockEntityRenderer}, ZERO {@code VertexConsumer},
 * ZERO {@code MultiBufferSource}, ZERO {@code DynamicTexture}, ZERO {@code ChunkEvent.Unload} cache
 * eviction, and ZERO CPU variant rebaking: all six channels A–F execute natively inside
 * {@code dev.hexie.renderer.*}.
 */
public final class HexieV3NeoForgeRenderConsumer implements RenderConsumer, PartTriangleSource {
    public static final String HOST_PROVIDER_ID = "hexie_v3_core";
    private static final long CUT_CLUSTER_GROUP_PREFIX = 0x48584300_00000000L;
    private static final Runnable NOOP = () -> {};

    private static final ThreadLocal<BlockPos.MutableBlockPos> CASTER_POS =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    private final NeoForgeModelMeshCompiler compiler = new NeoForgeModelMeshCompiler();
    private final NeoForgeBlockLightInspector blockLightInspector = new NeoForgeBlockLightInspector(compiler);

    private final Map<String, RenderSubmission> submissionsBySource = new ConcurrentHashMap<>();
    private final Map<String, CachedSurfaceList> vectorSurfacesBySource = new ConcurrentHashMap<>();
    private volatile RenderSubmission latestSubmission;
    private volatile long lastEngineClearGen = Long.MIN_VALUE;

    private final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap uploadedContentSigs =
            new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap(256);
    { uploadedContentSigs.defaultReturnValue(Long.MIN_VALUE); }
    private final Map<Long, Long> uploadedMonotonicRevs = new ConcurrentHashMap<>();
    private final Map<String, Long> surfaceContentSigs = new ConcurrentHashMap<>();
    private final Map<String, Long> surfaceMonotonicRevs = new ConcurrentHashMap<>();
    private final Map<String, GizmoOverlay> activeGizmosByChannel = new ConcurrentHashMap<>();
    private final Map<Long, Integer> uploadedTriCounts = new ConcurrentHashMap<>();
    private final Map<String, DynamicTextureSpec> dynamicTextures = new ConcurrentHashMap<>();
    // Adding a new ID cannot invalidate another carriage's already confirmed textures.
    private volatile Map<String, DynamicTextureSpec> retainedPaintTextures = Collections.unmodifiableMap(dynamicTextures);

    public Map<String, DynamicTextureSpec> retainedPaintTextures() {
        return retainedPaintTextures;
    }
    private final Map<String, SpecImageSource> registeredDynamicImages = new ConcurrentHashMap<>();
    private final Set<String> dirtyPaintTextures = ConcurrentHashMap.newKeySet();
    private final Map<String, Viewport3DRequest> viewport3DRequests = new ConcurrentHashMap<>();
    private final Map<String, CachedPreviewSurface> previewSurfaceCache = new ConcurrentHashMap<>();

    // Channel F unified multi-cell world cut clusters (D3-10)
    private volatile List<OpeningCutoutController.WindowOpening> lastSubmittedWorldWins = List.of();
    private volatile Set<BlockPos> callerExternallyRenderedCuts = Set.of();
    private volatile long worldOpeningsGeneration = 0L;
    private volatile long resourceReloadGeneration = 1L;
    private long syncedCutClustersGeneration = Long.MIN_VALUE;
    private long syncedCutClustersModelGen = Long.MIN_VALUE;
    private long cutClusterEngineClearGen = Long.MIN_VALUE;
    private long lastCutClusterSectionRev = Long.MIN_VALUE;
    private long lastCutClusterCheckTick = Long.MIN_VALUE;
    private long lastCutClusterRetryTick = Long.MIN_VALUE;
    private boolean worldCutClustersNeedRetry = false;
    private final Map<Long, WorldCutClusterGroup> activeWorldCutClusters = new ConcurrentHashMap<>();
    private final Map<Long, CachedGroupPose> cachedGroupPoses = new HashMap<>(256);
    private final Map<Long, CachedBasicLight> cachedBasicLights = new HashMap<>(64);
    private final Map<Long, Long> carriageBodyCutChildren = new HashMap<>(16);
    private static final int MAX_SHARED_DEFORMED_MESHES = 256;
    private final Map<Long, DeformedMeshSubmission> frameDeformsByGroup = new HashMap<>(64);
    private final LinkedHashMap<String, CompiledMesh> sharedDeformedMeshes = new LinkedHashMap<>(64, 0.75f, true);
    private long sharedDeformModelGen = Long.MIN_VALUE;

    // Render-thread reusable scratch collections (zero per-frame heap allocation / zero Long boxing)
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet frameLiveGroups =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(128);
    private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Pose> framePoseOverrides =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>(64);
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap batchIndexScratch =
            new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap(64);
    { batchIndexScratch.defaultReturnValue(-1); }
    private final Map<Long, Integer> frameBasicLightByGroup = new HashMap<>(32);
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet frameLitOwnerGroups =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(32);
    private final BlockPos.MutableBlockPos basicLightProbe = new BlockPos.MutableBlockPos();
    private final Map<Long, List<OpeningCutoutSubmission>> frameOpeningsByGroup = new HashMap<>(16);
    private final List<List<OpeningCutoutSubmission>> frameOpeningListPool = new ArrayList<>(16);
    private final List<String> dirtyTexScratch = new ArrayList<>(16);
    private final List<CeilingLampEntry> pendingCeilingLights = new ArrayList<>(32);
    private final List<CeilingLampEntry> frameCeilingLightsScratch = new ArrayList<>(32);
    private final IdentityHashMap<LightSubmission, CachedLightConv> cachedLightConvs = new IdentityHashMap<>(128);
    private final Object ceilingLightLock = new Object();
    // Per-source immutable submission fast-path cache: unchanged sources (e.g. world/decals/preview while trains run at 350 km/h)
    // bypass ActionGroupFrame re-walking, contentSig hashing, style conversion & LightSubmission translation completely!
    private final Map<String, CachedSourceOutput> cachedSourceOutputs = new HashMap<>(8);
    private final Set<String> pendingRemoveCachedSources = ConcurrentHashMap.newKeySet();
    private final Object cutClusterWatchLock = new Object();
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet cutClusterWatchedCells =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private volatile boolean cutClusterWatchedDirty = false;

    private static final class CachedSourceOutput {
        RenderSubmission lastSub;
        long lastClearGen;
        long lastModelGen;
        boolean lastSkipLights;
        boolean lastVanillaBasic;
        boolean hasDynamicGroups;
        long[] groupIds = new long[0];
        boolean[] poseIsDynamic = new boolean[0];
        final ArrayList<GroupPose> poses = new ArrayList<>(32);
        Map<Long, CarriageDeform> carriageDeforms = Map.of();
        final ArrayList<InstanceStyle> baseStyles = new ArrayList<>(32);
        final ArrayList<LightState> lights = new ArrayList<>(16);
        final ArrayList<CeilingLampEntry> ceilingLights = new ArrayList<>(16);
    }

    private record CachedSurfaceList(String[] ids, long[] revs, Set<String> idSet) {}

    private record CachedLightConv(LightState state, CeilingLampEntry ceilingEntry) {}

    private record CachedPreviewSurface(long revision, long clearGen, CompiledMesh quadMesh,
                                        PixelImageSource imageSource) {}

    private record CeilingLampEntry(long attachId, LightState source) {}

    private record WorldCutClusterGroup(long groupId, BlockPos origin, GroupPose cachedGroupPose, String geomKey,
                                        Set<BlockPos> cells, long stateSig, long contentSig) {}

    private static final class CachedGroupPose {
        RenderPose srcCurr;
        RenderPose srcPrev;
        long parentId;
        boolean bakedIdentity;
        InstanceStyle style;
        Pose currPose;
        GroupPose groupPose;
    }

    private static final class CachedBasicLight {
        int qx, qy, qz;
        boolean hasLamp;
        long tick;
        int packedBs;
    }

    /**
     * Zero-extra-copy {@link ImageSource} backed directly by {@link DynamicTextureSpec#asReadOnlyByteBuffer()}
     * with explicit atomic {@link ImageSource.Removed} tombstoning ({@code D3-11}).
     */
    private static final class SpecImageSource implements ImageSource {
        private final AtomicReference<AcquireResult> current = new AtomicReference<>(Status.PENDING);
        private volatile long registeredClearGen = Long.MIN_VALUE;
        private volatile int publishCount = 0;
        private volatile DynamicTextureSpec immutableDecal;

        @Override public Object immutablePixels() { return immutableDecal; }

        long publish(DynamicTextureSpec spec) {
            // Only retain a texture for content-addressed decals. Actual reuse also requires
            // the same immutable spec instance, never just a matching ID or revision.
            String id = spec.textureId();
            immutableDecal = id.length() == 70 && id.startsWith("decal:")
                    && willow.train.hexie.base.asset.AssetHash.isValidHex(id.substring(6)) ? spec : null;
            publishCount++;
            RowOrder rows = spec.rowOrder() == DynamicTextureSpec.RowOrder.BOTTOM_UP
                    ? RowOrder.BOTTOM_UP : RowOrder.TOP_DOWN;
            ByteBuffer ro = spec.asReadOnlyByteBuffer();
            AcquireResult updated = current.updateAndGet(old -> {
                long prevRev = revisionOf(old);
                long nextRev = Math.max(prevRev + 1L, Math.max(1L, spec.revision()));
                return new PixelLease(nextRev, spec.width(), spec.height(), spec.strideBytes(),
                        rows, Format.SRGB8_ALPHA8, ro, NOOP);
            });
            return revisionOf(updated);
        }

        @Override
        public boolean isDynamicSurface() {
            return publishCount > 1;
        }

        void removeNext() {
            current.updateAndGet(old -> new Removed(Math.max(1L, revisionOf(old) + 1L)));
        }

        boolean isRemoved() {
            return current.get() instanceof Removed;
        }

        private static long revisionOf(AcquireResult state) {
            if (state instanceof PixelLease lease) return lease.revision();
            if (state instanceof Removed removed) return removed.revision();
            return -1L;
        }

        @Override
        public AcquireResult tryAcquire(long knownRevision, ImageCapabilities capabilities) {
            AcquireResult snapshot = current.get();
            if (snapshot == Status.PENDING) return snapshot;
            if (revisionOf(snapshot) == knownRevision) return Status.UNCHANGED;
            if (snapshot instanceof PixelLease lease && !capabilities.formats().contains(lease.format())) {
                return Status.PENDING;
            }
            return snapshot;
        }
    }

    public record CutoutModel(String geometryId, java.util.function.Supplier<ProceduralMeshSpec> build) {}

    @FunctionalInterface
    public interface ProceduralCutoutBlockProvider {
        CutoutModel tryBuild(BlockAndTintGetter region, BlockPos pos, BlockState state, RenderType layer);
    }

    public void registerProceduralBlockCutout(ProceduralCutoutBlockProvider provider) {
        if (provider == null) return;
        compiler.registerCustomBlockCompiler((region, pos, state, layer) -> {
            CutoutModel model = provider.tryBuild(region, pos, state, layer);
            if (model == null) return null;
            if (compiler.tryRestoreProceduralFromCache(model.geometryId(), 1L)) {
                return compiler.resolvePartMesh(model.geometryId(), "solid");
            }
            return compiler.registerProceduralMesh(model.build().get());
        });
    }

    public String registerBlockStateGeometry(BlockState state) {
        return compiler.registerBlockStateGeometry(state);
    }

    /**
     * Unified single geometry-entry surface sampler for sticker/window placement previews:
     * reads exclusively from {@link NeoForgeModelMeshCompiler#resolveWorldBlockMesh} so FreePaint,
     * unwrapped {@link StaticShellModel}s, and normal blocks share ONE canonical compiled mesh source.
     */
    public List<willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad> collectBlockOutwardSurfaceQuads(
            BlockAndTintGetter level, BlockPos pos, BlockState state,
            willow.train.hexie.base.spatial.model.Vec outN,
            willow.train.hexie.base.spatial.model.Vec planeOrigin) {
        CompiledMesh mesh = compiler.resolveWorldBlockMesh(level, pos, state);
        if (mesh == null || mesh.isEmpty()) return List.of();
        double ox = pos.getX();
        double oy = pos.getY();
        double oz = pos.getZ();
        List<CompiledMesh.Tri> tris = mesh.triangles();
        List<willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad> blockOutward = new ArrayList<>();
        double maxOutDist = Double.NEGATIVE_INFINITY;
        for (int i = 0, n = tris.size(); i < n; i++) {
            CompiledMesh.Tri t = tris.get(i);
            Vec a = t.a().pos(), b = t.b().pos(), c = t.c().pos();
            var p0 = new willow.train.hexie.base.spatial.model.Vec(ox + a.x(), oy + a.y(), oz + a.z());
            var p1 = new willow.train.hexie.base.spatial.model.Vec(ox + b.x(), oy + b.y(), oz + b.z());
            var p2 = new willow.train.hexie.base.spatial.model.Vec(ox + c.x(), oy + c.y(), oz + c.z());
            var qn = p1.sub(p0).cross(p2.sub(p0));
            double len = qn.length();
            if (len <= 1e-8) continue;
            qn = qn.scale(1.0 / len);
            if (qn.dot(outN) < 0.25) continue;
            var centroid = new willow.train.hexie.base.spatial.model.Vec(
                    (p0.x() + p1.x() + p2.x()) / 3.0,
                    (p0.y() + p1.y() + p2.y()) / 3.0,
                    (p0.z() + p1.z() + p2.z()) / 3.0);
            double dOut = centroid.sub(planeOrigin).dot(outN);
            if (dOut < -1.05 || dOut > 0.85) continue;
            maxOutDist = Math.max(maxOutDist, dOut);
            blockOutward.add(new willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad(
                    p0, p1, p2, p2, qn, dOut));
        }
        if (blockOutward.isEmpty()) return List.of();
        List<willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad> out = new ArrayList<>(blockOutward.size());
        for (int i = 0, n = blockOutward.size(); i < n; i++) {
            var sq = blockOutward.get(i);
            if (sq.outDist() >= maxOutDist - 0.35) {
                out.add(sq);
            }
        }
        return out;
    }

    public NeoForgeModelMeshCompiler compiler() {
        return compiler;
    }

    public PartTriangleSource partTriangleSource() {
        return compiler;
    }

    @Override
    public List<PartTriangleSource.TriangleVertex> trianglesFor(String modelId, String materialId) {
        return compiler.trianglesFor(modelId, materialId);
    }

    public BlockLightInspector blockLightInspector() {
        return blockLightInspector;
    }

    public OpeningCutoutController cutoutController() {
        return HexieClient.cutoutController();
    }

    public long sectionRevision() {
        return ClientRenderState.worldSectionChangeCounter;
    }

    public void drainDirtyWorldChunks(Set<Long> out) {
        ClientRenderState.drainDirtyWorldChunks(out);
    }

    /** Event-driven single-block notification so cutout clusters re-verify ONLY when a watched cell/neighbor changes. */
    public void onWorldBlockChangedForCutClusters(BlockPos pos) {
        if (pos == null || activeWorldCutClusters.isEmpty()) return;
        long packed = pos.asLong();
        synchronized (cutClusterWatchLock) {
            if (cutClusterWatchedCells.contains(packed)) {
                cutClusterWatchedDirty = true;
            }
        }
    }

    private static final Map<net.minecraft.world.level.block.entity.BlockEntityType<?>, Boolean> SKIP_WORLD_BE_CACHE =
            new ConcurrentHashMap<>();

    private static boolean shouldSkipWorldBlockEntity(Object beObj) {
        if (!(beObj instanceof net.minecraft.world.level.block.entity.BlockEntity be)) {
            return false;
        }
        Boolean cached = SKIP_WORLD_BE_CACHE.get(be.getType());
        if (cached != null) return cached;
        net.minecraft.resources.ResourceLocation key =
                net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
        boolean skip = false;
        if (key != null && willow.train.hexie.HexieCore.MOD_ID.equals(key.getNamespace())) {
            String path = key.getPath();
            // Keep BlockEntities that genuinely register BlockEntityRenderers!
            skip = !"create_hx_semaphore".equals(path)
                    && !"create_adjustable_semaphore".equals(path)
                    && !"crh2a_physical_head_bogey".equals(path)
                    && !"mcintosh128k".equals(path);
        }
        SKIP_WORLD_BE_CACHE.put(be.getType(), skip);
        return skip;
    }

    @FunctionalInterface
    public interface FrameCollector {
        void onRenderFrame(long frameId, float partialTick);
    }

    @FunctionalInterface
    public interface CarriageLightCollector {
        void collectCarriageLamps(Object level, Vec focus, float partialTick, List<ForwardLight.Lamp> outLamps);
    }

    @FunctionalInterface
    public interface CarriageBodyPartsProvider {
        NeoForgeModelMeshCompiler.CompiledCarriageBody resolve(
                long bodyGroupId, long structureRevision, BlockPos assembledAnchorPos);
    }

    private final List<FrameCollector> frameCollectors = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile CarriageLightCollector carriageLightCollector;
    private volatile CarriageBodyPartsProvider carriageBodyPartsProvider;
    private volatile java.util.function.Function<Long, UUID> carriageUuidResolver;
    private final Map<Long, BlockPos> carriageBodyAnchorPos = new ConcurrentHashMap<>();
    private final Map<Long, String> uploadedCarriageSpecialModelKeys = new ConcurrentHashMap<>();

    public void registerFrameCollector(FrameCollector collector) {
        if (collector != null && !frameCollectors.contains(collector)) {
            frameCollectors.add(collector);
        }
    }

    public void setCarriageLightCollector(CarriageLightCollector collector) {
        this.carriageLightCollector = collector;
    }

    public void setCarriageBodyPartsProvider(CarriageBodyPartsProvider provider) {
        this.carriageBodyPartsProvider = provider;
    }

    public void setCarriageUuidResolver(java.util.function.Function<Long, UUID> resolver) {
        this.carriageUuidResolver = resolver;
    }

    private UUID resolveCarriageHostUuid(long rootBodyGroupId) {
        var resolver = this.carriageUuidResolver;
        if (resolver != null) {
            UUID resolved = resolver.apply(rootBodyGroupId);
            if (resolved != null) return resolved;
        }
        return new UUID(0L, rootBodyGroupId);
    }

    /**
     * Wires host frame provider (taking exclusive deterministic ownership of post-frame
     * {@link VectorSurfaceManager#sync} by unregistering {@link HexieClient#VECTOR_SURFACE_PROVIDER_ID}),
     * dynamic ceiling-down lamp delivery, cut-aware shadow caster override, ceiling emitter check,
     * and Channel F block mesh callback.
     */
    public void attachToRenderer() {
        OpeningCutoutController cutouts = HexieClient.cutoutController();
        if (cutouts != null) {
            cutouts.setBlockMeshProvider(compiler::compileSingleWorldBlock);
        }
        // Wire Sodium BlockEntity fast-skip for all HeXie world BEs (rendered exclusively by HexieRenderEngine),
        // restoring ~5.5% CPU savings lost when v3 omitted setWorldBlockEntitySkipCheck.
        ClientRenderState.setWorldBlockEntitySkipCheck(HexieV3NeoForgeRenderConsumer::shouldSkipWorldBlockEntity);
        // Unregister HexieClient's unordered vector-surface provider so collectHostFrame runs
        // vectorSurfaces().sync(engine, outPoses, liveGroups) deterministically AFTER all parent groups exist.
        ClientRenderState.unregisterHostProvider(HexieClient.VECTOR_SURFACE_PROVIDER_ID);
        ClientRenderState.registerHostProvider(HOST_PROVIDER_ID, this::collectHostFrame);
        ClientRenderState.registerDynamicMeshProvider(HOST_PROVIDER_ID, (level, focus, partialTick, outMeshes, outLamps) -> {
            emitPendingCeilingLights(outLamps);
            CarriageLightCollector lc = this.carriageLightCollector;
            if (lc != null) {
                lc.collectCarriageLamps(level, focus, partialTick, outLamps);
            }
        });
        ClientRenderState.registerBlockCasterOverride(HOST_PROVIDER_ID, new ClientRenderState.BlockCasterOverride() {
            @Override
            public boolean skipVoxelBox(Object levelObj, int x, int y, int z, Object stateObj) {
                if (!(stateObj instanceof BlockState state)) return false;
                if (compiler.isShellBlock(state.getBlock())) return true;
                OpeningCutoutController cc = HexieClient.cutoutController();
                if (cc != null) {
                    BlockPos.MutableBlockPos probe = CASTER_POS.get().set(x, y, z);
                    if (cc.isExternallyRenderedCut(probe) || cc.hasCutShadowAt(probe)) {
                        return true;
                    }
                }
                return compiler.usesCachedModelShadow(state);
            }

            @Override
            public void appendExtraTriangles(Object levelObj, int x, int y, int z, Object stateObj,
                                             List<ForwardLight.CasterTri> out) {
                if (!(stateObj instanceof BlockState state)) return;
                if (compiler.isShellBlock(state.getBlock())) return;
                OpeningCutoutController cc = HexieClient.cutoutController();
                if (cc != null) {
                    BlockPos.MutableBlockPos probe = CASTER_POS.get().set(x, y, z);
                    if (cc.isExternallyRenderedCut(probe)) {
                        // Unified multi-cell cut cluster already casts exact shadows via HexieRenderEngine sections.
                        return;
                    }
                    if (cc.hasCutShadowAt(probe)) {
                        List<CompiledMesh.Tri> cutTris = cc.cachedCutShadowTris(probe);
                        if (!cutTris.isEmpty()) {
                            appendLocalShadowTris(x, y, z, cutTris, out);
                        }
                        return;
                    }
                }
                if (!compiler.usesCachedModelShadow(state)) return;
                List<CompiledMesh.Tri> localTris = compiler.compileOpaqueShadowTris(state);
                if (!localTris.isEmpty()) {
                    appendLocalShadowTris(x, y, z, localTris, out);
                }
            }
        });
        ClientRenderState.setCeilingEmitterChecker(stateObj ->
                stateObj instanceof BlockState state ? compiler.ceilingEmitterOffsetY(state) : Double.NaN);
    }

    private static void appendLocalShadowTris(int x, int y, int z,
                                              List<CompiledMesh.Tri> localTris,
                                              List<ForwardLight.CasterTri> out) {
        long triIdx = 0L;
        for (int i = 0, n = localTris.size(); i < n; i++) {
            CompiledMesh.Tri tri = localTris.get(i);
            Vec a = tri.a().pos();
            Vec b = tri.b().pos();
            Vec c = tri.c().pos();
            out.add(new ForwardLight.CasterTri(
                    new Triangle(
                            triIdx++,
                            new Vec(x + a.x(), y + a.y(), z + a.z()),
                            new Vec(x + b.x(), y + b.y(), z + b.z()),
                            new Vec(x + c.x(), y + c.y(), z + c.z())),
                    0));
        }
    }

    public void onResourceReload() {
        // Model caches are invalidated & re-prewarmed inside ModelEvent.BakingCompleted (which precedes
        // ResourceManagerReloadListener in SimpleReloadInstance), so do NOT wipe freshly prewarmed meshes here!
        uploadedContentSigs.clear();
        uploadedTriCounts.clear();
        clearPreviewSurfaces();
        dirtyPaintTextures.addAll(dynamicTextures.keySet());
        for (SpecImageSource src : registeredDynamicImages.values()) {
            src.registeredClearGen = Long.MIN_VALUE;
        }
        resourceReloadGeneration++;
        worldOpeningsGeneration++;
        var vsMgr = HexieClient.vectorSurfaces();
        if (vsMgr != null) {
            vsMgr.clearResourceCache();
            vsMgr.invalidateUploaded();
        }
    }

    @Override
    public void accept(RenderSubmission submission) {
        if (submission == null) return;
        this.latestSubmission = submission;
        String srcId = submission.sourceId();
        boolean isEmptyDynamic = submission.groups().isEmpty()
                && submission.lights().isEmpty()
                && submission.vectorTextSurfaces().isEmpty()
                && submission.gizmoOverlays().isEmpty()
                && submission.openings().isEmpty()
                && submission.deformedMeshes().isEmpty();
        if (isEmptyDynamic) {
            this.submissionsBySource.remove(srcId);
            this.pendingRemoveCachedSources.add(srcId);
        } else {
            this.pendingRemoveCachedSources.remove(srcId);
            this.submissionsBySource.put(srcId, submission);
        }

        // Channel C: pure-Java procedural meshes generated in :core -> revision-keyed CompiledMesh cache
        for (ProceduralMeshSpec pm : submission.proceduralMeshes()) {
            compiler.registerProceduralMesh(pm);
        }

        // Channel B: dynamic textures (single-copy: retains immutable DynamicTextureSpec directly)
        for (DynamicTextureSpec tex : submission.dynamicTextures()) {
            DynamicTextureSpec prev = dynamicTextures.get(tex.textureId());
            if (prev == null || prev.revision() != tex.revision()) {
                dynamicTextures.put(tex.textureId(), tex);
                if (prev != null && tex.textureId().startsWith("paint:")) {
                    retainedPaintTextures = Collections.unmodifiableMap(dynamicTextures);
                }
                dirtyPaintTextures.add(tex.textureId());
            }
        }

        // Channel B: 2D vector & typography surfaces -> standalone renderer VectorSurfaceManager
        // Track active surfaces per sourceId so broken/removed signs are cleanly evicted; fast-path
        // unchanged ordered (surfaceId, revision) lists with ZERO HashSet allocations on moving frames!
        var vsMgr = HexieClient.vectorSurfaces();
        if (vsMgr != null) {
            List<VectorTextSurface> surfaces = submission.vectorTextSurfaces();
            CachedSurfaceList prev = vectorSurfacesBySource.get(srcId);
            int n = surfaces.size();
            boolean unchanged = false;
            if (n == 0) {
                unchanged = (prev == null || prev.ids.length == 0);
            } else if (prev != null && prev.ids.length == n) {
                unchanged = true;
                for (int i = 0; i < n; i++) {
                    VectorTextSurface s = surfaces.get(i);
                    if (prev.revs[i] != s.revision() || !prev.ids[i].equals(s.surfaceId())) {
                        unchanged = false;
                        break;
                    }
                }
            }
            if (!unchanged) {
                Set<String> currSurfaces;
                if (n == 0) {
                    currSurfaces = Set.of();
                    vectorSurfacesBySource.remove(srcId);
                } else {
                    String[] nextIds = new String[n];
                    long[] nextRevs = new long[n];
                    currSurfaces = new HashSet<>(n * 2);
                    for (int i = 0; i < n; i++) {
                        VectorTextSurface surface = surfaces.get(i);
                        String sid = surface.surfaceId();
                        long nextSig = surface.revision();
                        nextIds[i] = sid;
                        nextRevs[i] = nextSig;
                        currSurfaces.add(sid);
                        long prevSig = surfaceContentSigs.getOrDefault(sid, Long.MIN_VALUE);
                        if (prevSig != nextSig) {
                            long monoSurfaceRev = nextMonotonicSurfaceRev(sid, nextSig);
                            vsMgr.submit(toVectorSurfaceSpec(surface, monoSurfaceRev));
                        }
                    }
                    vectorSurfacesBySource.put(srcId, new CachedSurfaceList(nextIds, nextRevs, currSurfaces));
                }
                if (prev != null && !prev.idSet.isEmpty()) {
                    HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
                    for (String staleId : prev.idSet) {
                        if (!currSurfaces.contains(staleId)) {
                            vsMgr.remove(staleId, engine);
                            surfaceContentSigs.remove(staleId);
                        }
                    }
                }
            }
        }

        // Channel D: 3D GUI / item viewports
        for (Viewport3DRequest req : submission.viewport3DRequests()) {
            viewport3DRequests.put(req.requestId(), req);
        }

        // Channel E: world/local gizmos -> standalone renderer GizmoOverlayRenderer (retained across engine.clear())
        for (GizmoOverlaySubmission gizmo : submission.gizmoOverlays()) {
            GizmoOverlay overlay = toGizmoOverlay(gizmo);
            if (overlay.primitives().isEmpty()) {
                activeGizmosByChannel.remove(overlay.channelId());
            } else {
                activeGizmosByChannel.put(overlay.channelId(), overlay);
            }
            if (ClientRenderState.demo != null) {
                ClientRenderState.engine().setGizmoOverlay(overlay);
            }
        }

        // Channel F: world-anchored parametric window cutouts -> standalone renderer OpeningCutoutController
        OpeningCutoutController cc = HexieClient.cutoutController();
        if (cc != null && !submission.openings().isEmpty()) {
            List<OpeningCutoutController.WindowOpening> worldWins = null;
            Set<BlockPos> externalCuts = null;
            for (OpeningCutoutSubmission op : submission.openings()) {
                if (op.ownerGroupId() == 0L && op.kind() == OpeningCutoutSubmission.CutoutKind.PARAMETRIC_WINDOW) {
                    if (worldWins == null) worldWins = new ArrayList<>();
                    worldWins.add(new OpeningCutoutController.WindowOpening(
                            op.openingId(), toPose(op.placement()), toVec(op.inwardNormal()), op.parameters()));
                    if (!op.externallyRenderedCuts().isEmpty()) {
                        if (externalCuts == null) externalCuts = new HashSet<>();
                        for (Cell c : op.externallyRenderedCuts()) {
                            externalCuts.add(new BlockPos(c.x(), c.y(), c.z()));
                        }
                    }
                }
            }
            if (worldWins != null) {
                Set<BlockPos> immutableExt = externalCuts == null ? Set.of() : Set.copyOf(externalCuts);
                // Only update OpeningCutoutController when world openings actually change; avoids the
                // 40 Hz ping-pong wiping syncWorldCutClusters' externallyRenderedCuts & remeshing chunks!
                if (!worldWins.equals(lastSubmittedWorldWins) || !immutableExt.equals(callerExternallyRenderedCuts)) {
                    this.lastSubmittedWorldWins = List.copyOf(worldWins);
                    this.callerExternallyRenderedCuts = immutableExt;
                    cc.updateWorldOpenings(worldWins, immutableExt);
                    this.worldOpeningsGeneration++;
                }
            }
        }

        for (Long removed : submission.removedGroupIds()) {
            onGroupRemoved(removed);
        }
    }

    @Override
    public void onGroupRemoved(long groupId) {
        uploadedContentSigs.remove(groupId);
        uploadedTriCounts.remove(groupId);
        cachedGroupPoses.remove(groupId);
        cachedBasicLights.remove(groupId);
        carriageBodyAnchorPos.remove(groupId);
        uploadedCarriageSpecialModelKeys.remove(groupId);
        Long cutChild = carriageBodyCutChildren.remove(groupId);
        if (ClientRenderState.demo != null) {
            HexieRenderEngine engine = ClientRenderState.engine();
            engine.removeGroup(groupId);
            if (cutChild != null) {
                cachedGroupPoses.remove(cutChild);
                uploadedContentSigs.remove(cutChild.longValue());
                engine.removeGroup(cutChild);
            }
        }
    }

    /** Explicitly removes a dynamic texture and publishes {@link ImageSource.Removed} ({@code D3-11}). */
    public void removeDynamicTexture(String textureId) {
        if (textureId == null || textureId.isBlank()) return;
        dynamicTextures.remove(textureId);
        dirtyPaintTextures.remove(textureId);
        if (textureId.startsWith("paint:")) {
            retainedPaintTextures = Collections.unmodifiableMap(dynamicTextures);
            BakedPaintTextureCache.evict(BakedPaintTextureCache.extractPaintId(textureId));
            return;
        }
        String imgId = textureId.startsWith("decal:") ? textureId.substring("decal:".length()) : textureId;
        SpecImageSource src = registeredDynamicImages.remove(imgId);
        if (src != null) {
            src.removeNext();
        }
        if (ClientRenderState.demo != null) {
            ClientRenderState.engine().registerImageSource(imgId, null);
        }
    }

    /** Explicitly releases a GUI viewport inline preview surface and publishes {@link ImageSource.Removed} ({@code D3-11}). */
    public void removePreviewSurface(String surfaceId) {
        if (surfaceId == null || surfaceId.isBlank()) return;
        String imgId = previewImageId(surfaceId);
        CachedPreviewSurface removed = previewSurfaceCache.remove(imgId);
        if (removed != null) {
            HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
            releasePreviewSurface(imgId, removed, engine);
        }
    }

    /**
     * Explicitly releases all temporary GUI viewport preview surface VRAM via {@link ImageSource.Removed}
     * (invoke on screen close, resource reload, or disconnect/logout — NEVER on chunk unload).
     */
    public void clearPreviewSurfaces() {
        if (previewSurfaceCache.isEmpty()) return;
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        for (var entry : previewSurfaceCache.entrySet()) {
            releasePreviewSurface(entry.getKey(), entry.getValue(), engine);
        }
        previewSurfaceCache.clear();
    }

    private static void releasePreviewSurface(String imgId, CachedPreviewSurface cached, HexieRenderEngine engine) {
        if (cached != null && cached.imageSource() != null) {
            cached.imageSource().removeNext();
        }
        if (engine != null && imgId != null) {
            engine.registerImageSource(imgId, null);
        }
    }

    @Override
    public void clear() {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;

        // D3-11: publish ImageSource.Removed on every tracked dynamic & preview surface image before teardown.
        for (var entry : registeredDynamicImages.entrySet()) {
            entry.getValue().removeNext();
            if (engine != null) {
                engine.registerImageSource(entry.getKey(), null);
            }
        }
        registeredDynamicImages.clear();
        clearPreviewSurfaces();

        for (WorldCutClusterGroup cluster : activeWorldCutClusters.values()) {
            if (engine != null) {
                engine.removeGroup(cluster.groupId);
                engine.unregisterModel(cluster.geomKey);
            }
        }
        activeWorldCutClusters.clear();
        lastSubmittedWorldWins = List.of();
        callerExternallyRenderedCuts = Set.of();
        worldOpeningsGeneration++;
        syncedCutClustersGeneration = Long.MIN_VALUE;
        syncedCutClustersModelGen = Long.MIN_VALUE;
        cutClusterEngineClearGen = Long.MIN_VALUE;
        lastCutClusterSectionRev = Long.MIN_VALUE;
        lastCutClusterCheckTick = Long.MIN_VALUE;
        lastCutClusterRetryTick = Long.MIN_VALUE;
        worldCutClustersNeedRetry = false;
        cachedGroupPoses.clear();
        cachedBasicLights.clear();
        carriageBodyCutChildren.clear();
        if (engine != null && !sharedDeformedMeshes.isEmpty()) {
            for (String defKey : sharedDeformedMeshes.keySet()) {
                engine.unregisterModel(defKey);
            }
        }
        sharedDeformedMeshes.clear();
        cachedLightConvs.clear();

        synchronized (ceilingLightLock) {
            pendingCeilingLights.clear();
        }

        latestSubmission = null;
        submissionsBySource.clear();
        vectorSurfacesBySource.clear();
        uploadedContentSigs.clear();
        uploadedMonotonicRevs.clear();
        carriageBodyAnchorPos.clear();
        uploadedCarriageSpecialModelKeys.clear();
        compiler.clearSessionProceduralMeshes(engine != null ? engine::unregisterModel : key -> {});
        surfaceContentSigs.clear();
        surfaceMonotonicRevs.clear();
        activeGizmosByChannel.clear();
        uploadedTriCounts.clear();
        dynamicTextures.clear();
        retainedPaintTextures = Collections.unmodifiableMap(dynamicTextures);
        dirtyPaintTextures.clear();
        viewport3DRequests.clear();

        if (engine != null) {
            var vsMgr = HexieClient.vectorSurfaces();
            if (vsMgr != null) vsMgr.clear(engine);
            engine.clear();
        }
        OpeningCutoutController cc = HexieClient.cutoutController();
        if (cc != null) cc.clear();
    }

    @Override
    public void replaceWorldOpenings(List<OpeningCutoutSubmission> openings) {
        replaceWorldOpenings(openings, Set.of());
    }

    @Override
    public void replaceWorldOpenings(List<OpeningCutoutSubmission> openings, Set<Cell> externallyRenderedCuts) {
        OpeningCutoutController cc = HexieClient.cutoutController();
        if (cc == null) return;

        Set<BlockPos> callerExt = null;
        if (externallyRenderedCuts != null && !externallyRenderedCuts.isEmpty()) {
            callerExt = new HashSet<>(externallyRenderedCuts.size() * 2);
            for (Cell c : externallyRenderedCuts) {
                if (c != null) callerExt.add(new BlockPos(c.x(), c.y(), c.z()));
            }
        }

        List<OpeningCutoutController.WindowOpening> worldWins;
        if (openings == null || openings.isEmpty()) {
            worldWins = List.of();
        } else {
            worldWins = new ArrayList<>(openings.size());
            for (int i = 0, n = openings.size(); i < n; i++) {
                OpeningCutoutSubmission op = openings.get(i);
                if (op.kind() == OpeningCutoutSubmission.CutoutKind.PARAMETRIC_WINDOW) {
                    worldWins.add(new OpeningCutoutController.WindowOpening(
                            op.openingId(), toPose(op.placement()), toVec(op.inwardNormal()), op.parameters()));
                    if (!op.externallyRenderedCuts().isEmpty()) {
                        if (callerExt == null) callerExt = new HashSet<>();
                        for (Cell c : op.externallyRenderedCuts()) {
                            callerExt.add(new BlockPos(c.x(), c.y(), c.z()));
                        }
                    }
                }
            }
        }

        Set<BlockPos> immutableExt = callerExt == null ? Set.of() : Set.copyOf(callerExt);
        this.lastSubmittedWorldWins = List.copyOf(worldWins);
        this.callerExternallyRenderedCuts = immutableExt;
        // Preserve currently active world cut-cluster cells so OpeningCutoutController never flickers/remeshes.
        Set<BlockPos> effectiveExt = immutableExt;
        if (!activeWorldCutClusters.isEmpty()) {
            Set<BlockPos> merged = new HashSet<>(immutableExt);
            for (WorldCutClusterGroup g : activeWorldCutClusters.values()) {
                merged.addAll(g.cells);
            }
            effectiveExt = merged;
        }
        cc.updateWorldOpenings(worldWins, effectiveExt);
        this.worldOpeningsGeneration++;
    }

    @Override
    public boolean isWorldCellCutout(int x, int y, int z) {
        OpeningCutoutController cc = HexieClient.cutoutController();
        if (cc == null) return false;
        BlockPos.MutableBlockPos pos = CASTER_POS.get().set(x, y, z);
        return cc.hasWindowCutAt(pos) || cc.hasCandidateCutAt(pos) || cc.isExternallyRenderedCut(pos);
    }

    /** Channel D entrypoint for GUI screens (pure API-6 -> native standalone Viewport3DRenderer). */
    @Override
    public void renderGuiViewport(Viewport3DRequest request, int screenX, int screenY, int width, int height) {
        if (request == null) return;
        flushPendingTextures(ClientRenderState.demo != null ? ClientRenderState.engine() : null);
        Viewport3DRenderer.renderGuiViewport(toViewportScene(request), screenX, screenY, width, height);
    }

    /** Channel D convenience entrypoint for held-item / matrix rendering (API-6 float[16] overload). */
    @Override
    public void renderViewportWithMatrices(Viewport3DRequest request, float[] modelView16, float[] projection16) {
        if (request == null || modelView16 == null || projection16 == null
                || modelView16.length < 16 || projection16.length < 16) {
            return;
        }
        renderViewportWithMatrices(request, new Matrix4f().set(modelView16), new Matrix4f().set(projection16));
    }

    /** Channel D convenience entrypoint for held-item / matrix rendering. */
    public void renderViewportWithMatrices(Viewport3DRequest request, Matrix4f modelView, Matrix4f projection) {
        if (request == null) return;
        flushPendingTextures(ClientRenderState.demo != null ? ClientRenderState.engine() : null);
        Viewport3DRenderer.renderWithMatrices(toViewportScene(request), modelView, projection);
    }

    public RenderSubmission latestSubmission() { return latestSubmission; }
    public Map<String, Viewport3DRequest> viewport3DRequests() { return Map.copyOf(viewport3DRequests); }

    private void emitPendingCeilingLights(List<ForwardLight.Lamp> outLamps) {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        var snap = engine != null ? engine.snapshot() : null;
        Map<Long, Pose> worldPoses = snap != null ? snap.world() : Map.of();
        synchronized (ceilingLightLock) {
            for (int i = 0, n = pendingCeilingLights.size(); i < n; i++) {
                CeilingLampEntry entry = pendingCeilingLights.get(i);
                LightState ls = entry.source;
                if (!ls.enabled() || ls.intensity() <= 0.0 || ls.support(64.0) != LightState.Support.SUPPORTED) {
                    continue;
                }
                Vec pos;
                if (entry.attachId == GroupPose.ROOT) {
                    pos = ls.localPosition();
                } else {
                    Pose ownerPose = worldPoses.get(entry.attachId);
                    if (ownerPose == null) continue;
                    pos = ownerPose.apply(ls.localPosition());
                }
                outLamps.add(new ForwardLight.Lamp(pos, ls, ForwardLight.TARGET_ALL | ForwardLight.TARGET_CEILING_DOWN));
            }
        }
    }

    private void collectHostFrame(long frameId, float partialTick,
                                  List<GroupPose> outPoses,
                                  List<ProceduralDeform> outDeforms,
                                  List<LightState> outLights) {
        if (ClientRenderState.demo == null) return;
        HexieRenderEngine engine = ClientRenderState.engine();
        RenderSettings.Tier activeTier = engine.route().tier();
        for (int i = 0, n = frameCollectors.size(); i < n; i++) {
            frameCollectors.get(i).onRenderFrame(frameId, partialTick);
        }
        long clearGen = engine.clearGeneration();
        if (clearGen != lastEngineClearGen) {
            lastEngineClearGen = clearGen;
            uploadedContentSigs.clear();
            uploadedTriCounts.clear();
            cachedGroupPoses.clear();
            cachedBasicLights.clear();
            carriageBodyCutChildren.clear();
            sharedDeformedMeshes.clear();
            sharedDeformModelGen = Long.MIN_VALUE;
            cachedLightConvs.clear();
            cachedSourceOutputs.clear();
            dirtyPaintTextures.addAll(dynamicTextures.keySet());
            for (SpecImageSource src : registeredDynamicImages.values()) {
                src.registeredClearGen = Long.MIN_VALUE;
            }
            var vsMgr = HexieClient.vectorSurfaces();
            if (vsMgr != null) {
                vsMgr.invalidateUploaded();
            }
            for (GizmoOverlay overlay : activeGizmosByChannel.values()) {
                engine.setGizmoOverlay(overlay);
            }
        }

        flushPendingTextures(engine);

        frameLiveGroups.clear();
        frameBasicLightByGroup.clear();
        frameLitOwnerGroups.clear();
        synchronized (ceilingLightLock) {
            pendingCeilingLights.clear();
        }
        boolean vanillaBasicTier = activeTier == RenderSettings.Tier.BASIC;
        boolean irisTier = activeTier == RenderSettings.Tier.IRIS;
        boolean skipLights = irisTier || (!vanillaBasicTier && engine.settings().isDisabled());
        long curModelGen = compiler.modelGeneration() ^ (resourceReloadGeneration * 0x9E3779B97F4A7C15L);
        ClientLevel basicLevel = vanillaBasicTier ? Minecraft.getInstance().level : null;
        long basicGameTick = basicLevel != null ? basicLevel.getGameTime() : 0L;

        int uploadedBeforeCount = uploadedContentSigs.size();
        int matchedExistingUploaded = 0;

        if (!pendingRemoveCachedSources.isEmpty()) {
            var pit = pendingRemoveCachedSources.iterator();
            while (pit.hasNext()) {
                String rmSrc = pit.next();
                pit.remove();
                if (!submissionsBySource.containsKey(rmSrc)) {
                    cachedSourceOutputs.remove(rmSrc);
                }
            }
        }
        // Merge ALL active render streams ("world:<chunk>", "consist:<train>", "preview", ...) without overwriting each other.
        if (!submissionsBySource.isEmpty()) {
            if (basicLevel != null) {
                for (RenderSubmission sub : submissionsBySource.values()) {
                    if (sub == null) continue;
                    List<LightSubmission> lights = sub.lights();
                    for (int i = 0, n = lights.size(); i < n; i++) {
                        LightSubmission ls = lights.get(i);
                        if (ls.enabled() && ls.intensity() > 0.05) {
                            frameLitOwnerGroups.add(ls.ownerGroupId());
                            if (ls.attachmentId() != ActionGroupFrame.ROOT_PARENT) {
                                frameLitOwnerGroups.add(ls.attachmentId());
                            }
                        }
                    }
                }
            }
            for (RenderSubmission sub : submissionsBySource.values()) {
                if (sub == null) continue;
                String sourceId = sub.sourceId();
                willow.train.hexie.render.scene.PoseBatch poseBatch =
                        willow.train.hexie.render.scene.SceneTxnQueue.poseBatchFor(sourceId);
                boolean hasPoseBatch = poseBatch != null && poseBatch.count() > 0;
                boolean isPreviewSource = RenderSubmission.SOURCE_PREVIEW.equals(sourceId);
                boolean canCacheSource = true;
                if (canCacheSource) {
                    CachedSourceOutput cso = cachedSourceOutputs.get(sourceId);
                    if (cso != null && cso.lastSub == sub && cso.lastClearGen == clearGen
                            && cso.lastModelGen == curModelGen && cso.lastSkipLights == skipLights
                            && cso.lastVanillaBasic == vanillaBasicTier) {
                        boolean anyDup = false;
                        for (long gid : cso.groupIds) {
                            if (frameLiveGroups.contains(gid)) {
                                anyDup = true;
                                break;
                            }
                        }
                        if (!anyDup) {
                            for (long gid : cso.groupIds) {
                                if (frameLiveGroups.add(gid) && uploadedBeforeCount > 0 && uploadedContentSigs.containsKey(gid)) {
                                    matchedExistingUploaded++;
                                }
                            }
                            if (!cso.carriageDeforms.isEmpty()) {
                                appendCarriageDeforms(cso.carriageDeforms, partialTick, outDeforms);
                            }
                            if (!cso.poses.isEmpty()) {
                                if (vanillaBasicTier && cso.hasDynamicGroups && basicLevel != null) {
                                    emitCachedPosesBasicTier(cso, hasPoseBatch ? poseBatch : null,
                                            basicLevel, basicGameTick, outPoses);
                                } else if (!hasPoseBatch) {
                                    outPoses.addAll(cso.poses);
                                } else {
                                    emitCachedPosesWithBatchOverride(cso.poses, poseBatch, outPoses);
                                }
                            }
                            if (!skipLights) {
                                if (!cso.lights.isEmpty()) outLights.addAll(cso.lights);
                                if (!cso.ceilingLights.isEmpty()) {
                                    synchronized (ceilingLightLock) {
                                        pendingCeilingLights.addAll(cso.ceilingLights);
                                    }
                                }
                            }
                            continue;
                        }
                    }
                }
                if (hasPoseBatch) {
                    framePoseOverrides.clear();
                    long[] bIds = poseBatch.nodeIds();
                    for (int bi = 0, bn = poseBatch.count(); bi < bn; bi++) {
                        framePoseOverrides.put(bIds[bi], poseFromBatch(poseBatch, bi));
                    }
                }
                int poseStartIdx = outPoses.size();
                int lightStartIdx = outLights.size();
                long[] capturedIds = new long[Math.max(4, sub.groups().size() * 2)];
                int capturedCount = 0;
                boolean sourceHasDynamic = false;
                ArrayList<InstanceStyle> capturedBaseStyles = vanillaBasicTier ? new ArrayList<>(Math.max(4, sub.groups().size())) : null;
                boolean[] capturedIsDynamic = vanillaBasicTier ? new boolean[Math.max(4, sub.groups().size() * 2)] : null;
                int capturedPoseCount = 0;

                List<OpeningCutoutSubmission> subOpenings = sub.openings();
                boolean hasGroupOpenings = false;
                if (!subOpenings.isEmpty()) {
                    releaseFrameOpeningLists();
                    int poolIdx = 0;
                    for (int i = 0, n = subOpenings.size(); i < n; i++) {
                        OpeningCutoutSubmission op = subOpenings.get(i);
                        if (op.ownerGroupId() != 0L) {
                            List<OpeningCutoutSubmission> bucket = frameOpeningsByGroup.get(op.ownerGroupId());
                            if (bucket == null) {
                                if (poolIdx < frameOpeningListPool.size()) {
                                    bucket = frameOpeningListPool.get(poolIdx++);
                                } else {
                                    bucket = new ArrayList<>(2);
                                    frameOpeningListPool.add(bucket);
                                    poolIdx++;
                                }
                                frameOpeningsByGroup.put(op.ownerGroupId(), bucket);
                            }
                            bucket.add(op);
                            hasGroupOpenings = true;
                        }
                    }
                }

                // Moving coupled ends keep their original mesh. Submit positions and normals
                // through the renderer's deformation channel, including on source-cache hits.
                List<DeformedMeshSubmission> deforms = sub.deformedMeshes();
                boolean hasDeforms = !deforms.isEmpty();
                boolean trainDeforms = hasDeforms && (sourceId.startsWith(ConsistVisualOrchestrator.SOURCE_CONSIST_PREFIX)
                        || RenderSubmission.SOURCE_CONSIST.equals(sourceId));
                CachedSourceOutput old = trainDeforms ? cachedSourceOutputs.get(sourceId) : null;
                Map<Long, CarriageDeform> prior = old != null && old.lastModelGen == curModelGen
                        && old.lastClearGen == clearGen ? old.carriageDeforms : Map.of();
                Map<Long, CarriageDeform> next = trainDeforms ? new HashMap<>(deforms.size() * 2) : Map.of();
                boolean movingBody = trainDeforms && sub.groups().stream().anyMatch(g ->
                        g.kind() == ActionGroupFrame.GroupKind.CARRIAGE_BODY && g.previousMotionPose().isPresent());
                if (hasDeforms) {
                    frameDeformsByGroup.clear();
                    for (int i = 0, n = deforms.size(); i < n; i++) {
                        DeformedMeshSubmission dm = deforms.get(i);
                        frameDeformsByGroup.put(dm.groupId(), dm);
                    }
                }

                List<ActionGroupFrame> groups = sub.groups();
                for (int i = 0, n = groups.size(); i < n; i++) {
                    ActionGroupFrame group = groups.get(i);
                    long gid = group.groupId();
                    if (!frameLiveGroups.add(gid)) continue;
                    if (capturedIds != null) {
                        if (capturedCount == capturedIds.length) capturedIds = java.util.Arrays.copyOf(capturedIds, capturedIds.length * 2);
                        capturedIds[capturedCount++] = gid;
                    }
                    if (uploadedBeforeCount > 0 && uploadedContentSigs.containsKey(gid)) {
                        matchedExistingUploaded++;
                    }

                    List<OpeningCutoutSubmission> groupOpenings = hasGroupOpenings
                            ? frameOpeningsByGroup.getOrDefault(gid, List.of())
                            : List.of();
                    DeformedMeshSubmission groupDeform = hasDeforms ? frameDeformsByGroup.get(gid) : null;
                    boolean bakeFixedWorldPose = group.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD
                            && group.isRoot()
                            && !isPreviewSource
                            && groupOpenings.isEmpty();

                    CarriageDeform track = null;
                    if (trainDeforms && groupDeform != null && groupDeform.poseRevision() != 1L
                            && group.parts().size() == 1 && groupOpenings.isEmpty() && !group.isRoot()) {
                        CarriageDeform previous = prior.get(gid);
                        String model = group.parts().getFirst().geometryId();
                        track = previous != null && old.lastSub == sub ? previous
                                : CarriageDeform.next(model, groupDeform, movingBody ? previous : null);
                    }
                    boolean streaming = track != null && track.from() != null;
                    ensureGroupUploaded(engine, group, groupOpenings, streaming ? null : groupDeform, bakeFixedWorldPose, clearGen);
                    if (track != null && uploadedTriCounts.getOrDefault(gid, -1) == groupDeform.triangleCount()) {
                        next.put(gid, track);
                    }

                    long parentId = group.isRoot() ? GroupPose.ROOT : group.parentGroupId();
                    Pose batchOverridePose = hasPoseBatch ? framePoseOverrides.get(gid) : null;
                    InstanceStyle baseGroupStyle = toStyle(gid, group.groupParams());
                    InstanceStyle runtimeGroupStyle = baseGroupStyle;
                    boolean isDynamicGroup = group.kind() != ActionGroupFrame.GroupKind.STATIC_WORLD;
                    if (isDynamicGroup) sourceHasDynamic = true;
                    if (basicLevel != null
                            && isDynamicGroup
                            && !runtimeGroupStyle.isEmissive()
                            && !runtimeGroupStyle.hasLightOverride()) {
                        boolean hasInteriorLamp = frameLitOwnerGroups.contains(gid)
                                || (!group.isRoot() && frameLitOwnerGroups.contains(group.parentGroupId()));
                        if (hasInteriorLamp) {
                            // Keep skyLightOverride = -1 so per-vertex sky light still darkens smoothly inside tunnels
                            // while active carriage interior lamps provide block light 14 on vanilla Tier.BASIC.
                            runtimeGroupStyle = runtimeGroupStyle.withLightOverrides(14, -1);
                        }
                    }

                    GroupPose gp = batchOverridePose != null
                            ? new GroupPose(gid, parentId, bakeFixedWorldPose ? Pose.IDENTITY : batchOverridePose,
                                    Optional.empty(), runtimeGroupStyle)
                            : resolveCachedGroupPose(gid, parentId, group, bakeFixedWorldPose, runtimeGroupStyle);
                    outPoses.add(gp);
                    if (capturedBaseStyles != null) {
                        capturedBaseStyles.add(baseGroupStyle);
                        if (capturedPoseCount == capturedIsDynamic.length) {
                            capturedIsDynamic = java.util.Arrays.copyOf(capturedIsDynamic, capturedIsDynamic.length * 2);
                        }
                        capturedIsDynamic[capturedPoseCount++] = isDynamicGroup;
                    }

                    // Emit companion cut-cell child group for stickered/decaled CARRIAGE_BODY (preserving
                    // zero-copy SharedInstance GPU instancing on all uncut high-poly carriage parts).
                    Long cutChildGid = carriageBodyCutChildren.get(gid);
                    if (cutChildGid != null && frameLiveGroups.add(cutChildGid.longValue())) {
                        if (capturedIds != null) {
                            if (capturedCount == capturedIds.length) capturedIds = java.util.Arrays.copyOf(capturedIds, capturedIds.length * 2);
                            capturedIds[capturedCount++] = cutChildGid.longValue();
                        }
                        if (uploadedBeforeCount > 0 && uploadedContentSigs.containsKey(cutChildGid)) {
                            matchedExistingUploaded++;
                        }
                        outPoses.add(resolveCachedIdentityChildPose(cutChildGid, gid, runtimeGroupStyle));
                        if (capturedBaseStyles != null) {
                            capturedBaseStyles.add(baseGroupStyle);
                            if (capturedPoseCount == capturedIsDynamic.length) {
                                capturedIsDynamic = java.util.Arrays.copyOf(capturedIsDynamic, capturedIsDynamic.length * 2);
                            }
                            capturedIsDynamic[capturedPoseCount++] = isDynamicGroup;
                        }
                    }
                }

                frameCeilingLightsScratch.clear();
                // Skip ForwardLight allocations on IRIS tier AND on FULL Preset.OFF (when dynamic lighting is disabled).
                if (!skipLights) {
                    List<LightSubmission> lights = sub.lights();
                    if (!lights.isEmpty()) {
                        if (cachedLightConvs.size() > 2048) {
                            cachedLightConvs.clear();
                        }
                        for (int i = 0, n = lights.size(); i < n; i++) {
                            LightSubmission ls = lights.get(i);
                            CachedLightConv conv = cachedLightConvs.get(ls);
                            if (conv == null) {
                                long attachId = ls.attachmentId() == ActionGroupFrame.ROOT_PARENT
                                        ? GroupPose.ROOT : ls.attachmentId();
                                LightState state = new LightState(
                                        ls.lightId(),
                                        ls.ownerGroupId(),
                                        attachId,
                                        toVec(ls.localPosition()),
                                        toVec(ls.linearRgb()),
                                        ls.intensity(),
                                        ls.radius(),
                                        ls.enabled(),
                                        ls.kind() == LightSubmission.LightKind.SPOT ? LightState.LightKind.SPOT : LightState.LightKind.POINT,
                                        ls.innerConeRad(),
                                        ls.outerConeRad());
                                CeilingLampEntry ce = ls.ceilingDown() ? new CeilingLampEntry(attachId, state) : null;
                                conv = new CachedLightConv(state, ce);
                                cachedLightConvs.put(ls, conv);
                            }
                            if (conv.ceilingEntry != null) {
                                frameCeilingLightsScratch.add(conv.ceilingEntry);
                                if (vanillaBasicTier) {
                                    outLights.add(conv.state);
                                }
                            } else {
                                outLights.add(conv.state);
                            }
                        }
                        if (!frameCeilingLightsScratch.isEmpty()) {
                            synchronized (ceilingLightLock) {
                                pendingCeilingLights.addAll(frameCeilingLightsScratch);
                            }
                        }
                    }
                }

                if (canCacheSource) {
                    CachedSourceOutput cso = cachedSourceOutputs.computeIfAbsent(sourceId, k -> new CachedSourceOutput());
                    cso.carriageDeforms = next;
                    if (!next.isEmpty()) appendCarriageDeforms(next, partialTick, outDeforms);
                    cso.lastSub = sub;
                    cso.lastClearGen = clearGen;
                    cso.lastModelGen = curModelGen;
                    cso.lastSkipLights = skipLights;
                    cso.lastVanillaBasic = vanillaBasicTier;
                    cso.hasDynamicGroups = sourceHasDynamic;
                    cso.groupIds = capturedCount == 0 ? new long[0]
                            : (capturedCount == capturedIds.length ? capturedIds : java.util.Arrays.copyOf(capturedIds, capturedCount));
                    cso.poses.clear();
                    for (int pi = poseStartIdx, pe = outPoses.size(); pi < pe; pi++) {
                        cso.poses.add(outPoses.get(pi));
                    }
                    cso.baseStyles.clear();
                    if (vanillaBasicTier && sourceHasDynamic && capturedBaseStyles != null) {
                        cso.baseStyles.addAll(capturedBaseStyles);
                        cso.poseIsDynamic = capturedPoseCount == capturedIsDynamic.length
                                ? capturedIsDynamic
                                : java.util.Arrays.copyOf(capturedIsDynamic, capturedPoseCount);
                    } else {
                        cso.poseIsDynamic = new boolean[0];
                    }
                    cso.lights.clear();
                    for (int li = lightStartIdx, le = outLights.size(); li < le; li++) {
                        cso.lights.add(outLights.get(li));
                    }
                    cso.ceilingLights.clear();
                    if (!frameCeilingLightsScratch.isEmpty()) {
                        cso.ceilingLights.addAll(frameCeilingLightsScratch);
                    }
                }
            }
        }

        // Emit any standalone PoseBatches whose sourceId is not backed by submissionsBySource
        final int[] standaloneMatched = {0};
        willow.train.hexie.render.scene.SceneTxnQueue.forEachPoseBatch(batch -> {
            if (submissionsBySource.containsKey(batch.sourceId())) return;
            long[] ids = batch.nodeIds();
            long[] parents = batch.parentIds();
            for (int i = 0, n = batch.count(); i < n; i++) {
                long gid = ids[i];
                if (!frameLiveGroups.add(gid)) continue;
                long pid = parents[i] == ActionGroupFrame.ROOT_PARENT ? GroupPose.ROOT : parents[i];
                if (uploadedBeforeCount > 0 && uploadedContentSigs.containsKey(gid)) {
                    standaloneMatched[0]++;
                }
                outPoses.add(new GroupPose(gid, pid, poseFromBatch(batch, i), Optional.empty(), InstanceStyle.DEFAULT));
            }
        });
        matchedExistingUploaded += standaloneMatched[0];

        // Evict only groups absent from ALL active sources (O(1) skip when every previously uploaded group is still live!)
        if (uploadedBeforeCount > 0 && matchedExistingUploaded < uploadedBeforeCount) {
            it.unimi.dsi.fastutil.longs.LongOpenHashSet evictedIds = null;
            var it = uploadedContentSigs.keySet().iterator();
            while (it.hasNext()) {
                long gid = it.nextLong();
                if (!frameLiveGroups.contains(gid)) {
                    it.remove();
                    uploadedTriCounts.remove(gid);
                    cachedGroupPoses.remove(gid);
                    cachedBasicLights.remove(gid);
                    carriageBodyAnchorPos.remove(gid);
                    uploadedCarriageSpecialModelKeys.remove(gid);
                    carriageBodyCutChildren.remove(gid);
                    engine.removeGroup(gid);
                    if (evictedIds == null) evictedIds = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(8);
                    evictedIds.add(gid);
                }
            }
            if (evictedIds != null && !cachedSourceOutputs.isEmpty()) {
                final var ev = evictedIds;
                cachedSourceOutputs.values().removeIf(cso -> {
                    if (cso == null || cso.groupIds == null) return false;
                    for (long id : cso.groupIds) {
                        if (ev.contains(id)) return true;
                    }
                    return false;
                });
            }
        }

        // D3-10: Synchronize multi-cell connected world cut clusters under fixed-world CutGroups (0x48584300)
        syncWorldCutClusters(engine, outPoses, frameLiveGroups, clearGen);

        // Deterministic post-collectHostFrame vector-surface sync (HexieClient.VECTOR_SURFACE_PROVIDER_ID unregistered)
        VectorSurfaceManager vsMgr = HexieClient.vectorSurfaces();
        if (vsMgr != null) {
            vsMgr.sync(engine, outPoses, frameLiveGroups);
        }
    }

    private void releaseFrameOpeningLists() {
        for (List<OpeningCutoutSubmission> list : frameOpeningsByGroup.values()) {
            list.clear();
        }
        frameOpeningsByGroup.clear();
    }

    private void syncWorldCutClusters(HexieRenderEngine engine, List<GroupPose> outPoses,
                                      it.unimi.dsi.fastutil.longs.LongOpenHashSet liveGroups, long clearGen) {
        OpeningCutoutController cc = HexieClient.cutoutController();
        if (cc == null) return;

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        long modelGen = compiler.modelGeneration() ^ (resourceReloadGeneration * 0x9E3779B97F4A7C15L);
        boolean needsSync = (worldOpeningsGeneration != syncedCutClustersGeneration)
                || (cutClusterEngineClearGen != clearGen)
                || (syncedCutClustersModelGen != modelGen);
        if (!needsSync && worldCutClustersNeedRetry && level != null) {
            long gameTick = level.getGameTime();
            if (lastCutClusterSectionRev != ClientRenderState.sectionRevision
                    || Math.abs(gameTick - lastCutClusterRetryTick) >= 20L) {
                lastCutClusterRetryTick = gameTick;
                needsSync = true;
            }
        }

        if (!needsSync && !activeWorldCutClusters.isEmpty() && level != null && cutClusterWatchedDirty) {
            cutClusterWatchedDirty = false;
            lastCutClusterSectionRev = ClientRenderState.sectionRevision;
            for (WorldCutClusterGroup g : activeWorldCutClusters.values()) {
                if (computeCellsStateSig(level, g.cells) != g.stateSig) {
                    needsSync = true;
                    break;
                }
            }
        }

        if (needsSync) {
            if (level == null) {
                if (!activeWorldCutClusters.isEmpty()) {
                    for (WorldCutClusterGroup g : activeWorldCutClusters.values()) {
                        engine.removeGroup(g.groupId);
                        engine.unregisterModel(g.geomKey);
                    }
                    activeWorldCutClusters.clear();
                }
                syncedCutClustersGeneration = worldOpeningsGeneration;
                syncedCutClustersModelGen = modelGen;
                cutClusterEngineClearGen = clearGen;
                worldCutClustersNeedRetry = false;
                return;
            }

            long targetGen = worldOpeningsGeneration;
            Set<BlockPos> callerExt = callerExternallyRenderedCuts;
            List<OpeningCutoutController.CutCluster> clusters = cc.computeConnectedCutClusters(level, callerExt::contains);
            Set<BlockPos> combinedExternal = callerExt.isEmpty() ? new HashSet<>() : new HashSet<>(callerExt);
            Set<Long> keptClusterIds = new HashSet<>();
            boolean anyUnloaded = false;
            String dimId = level.dimension().location().toString();

            for (int i = 0, n = clusters.size(); i < n; i++) {
                OpeningCutoutController.CutCluster cluster = clusters.get(i);
                // Single-cell, single-window cuts are handled directly in chunk meshing via tesselateCutBlock.
                // Multi-cell or multi-opening clusters compile as one unified seamless CutGroup mesh.
                if (cluster.cells().size() <= 1 && cluster.openings().size() <= 1) {
                    continue;
                }
                boolean allLoaded = true;
                for (BlockPos bp : cluster.cells()) {
                    if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) {
                        allLoaded = false;
                        break;
                    }
                }
                if (!allLoaded) {
                    anyUnloaded = true;
                    continue;
                }

                long gid = CUT_CLUSTER_GROUP_PREFIX | (fnv1a64("cut:" + cluster.clusterKey()) & 0xFFFFFFFFL);
                while (!keptClusterIds.add(gid)) {
                    gid = CUT_CLUSTER_GROUP_PREFIX | ((gid + 1L) & 0xFFFFFFFFL);
                }

                long stateSig = computeCellsStateSig(level, cluster.cells());
                long contentSig = ((stateSig * 31L ^ (cluster.openings().hashCode() * 1315423911L)
                        ^ (cluster.cells().size() * 17L)) * 31L) ^ modelGen;
                WorldCutClusterGroup existing = activeWorldCutClusters.get(gid);
                if (existing != null && existing.contentSig == contentSig
                        && existing.cells.equals(cluster.cells()) && engine.hasGroup(gid)) {
                    combinedExternal.addAll(cluster.cells());
                    continue;
                }

                BlockPos origin = BlockPos.of(cluster.clusterKey());
                CompiledMesh hostMesh = compiler.compileWorldClusterHost(level, origin, cluster.cells(), cluster.openings());
                if (hostMesh.isEmpty()) {
                    keptClusterIds.remove(gid);
                    continue;
                }

                String geomKey = "hexie:cut_cluster:" + Long.toHexString(gid);
                engine.registerCompiledModel(geomKey, hostMesh);

                Pose originPose = new Pose(new Vec(origin.getX(), origin.getY(), origin.getZ()), 0, 0, 0, 1);
                InstanceStyle cutTerrainStyle = InstanceStyle.DEFAULT.withShaderParams(-0.18f, 0.0f, 0.0f, 0.0f);
                StructureRevision.ModelRef ref = new StructureRevision.ModelRef(
                        geomKey, "atlas:blocks", originPose, cutTerrainStyle);
                List<StructureRevision.OpeningRequest> reqs = new ArrayList<>(cluster.openings().size());
                long monoRev = uploadedMonotonicRevs.merge(gid, 1L, (prev, inc) -> prev + 1L);
                for (int oi = 0, on = cluster.openings().size(); oi < on; oi++) {
                    OpeningCutoutController.WindowOpening wo = cluster.openings().get(oi);
                    reqs.add(new StructureRevision.OpeningRequest(
                            ref,
                            wo.placement(),
                            wo.inwardNormal(),
                            new StructureRevision.AnchorHit(monoRev, wo.openingId(), 0.5, 0.5),
                            StructureRevision.CutMode.ANCHORED_LAYER,
                            Optional.of(""),
                            new StructureRevision.ModelRef("", "", Pose.IDENTITY),
                            wo.parameters()));
                }

                // Section coordinates + Pose.IDENTITY unlock WorldCasters static shadow partitioning
                // and StandardGeometry 128^3 static region MDI batching.
                StructureRevision.SurfaceHostId hostId = new StructureRevision.SurfaceHostId.World(
                        dimId, new StructureRevision.Cell(origin.getX() >> 4, origin.getY() >> 4, origin.getZ() >> 4));
                engine.structure(new StructureRevision(gid, monoRev, hostId, List.of(ref), reqs, true));

                GroupPose cachedGp = new GroupPose(gid, GroupPose.ROOT, Pose.IDENTITY, Optional.empty(), InstanceStyle.DEFAULT);
                activeWorldCutClusters.put(gid, new WorldCutClusterGroup(
                        gid, origin, cachedGp, geomKey, cluster.cells(), stateSig, contentSig));
                combinedExternal.addAll(cluster.cells());
            }

            if (!activeWorldCutClusters.isEmpty()) {
                var it = activeWorldCutClusters.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    if (!keptClusterIds.contains(e.getKey())) {
                        engine.removeGroup(e.getKey());
                        engine.unregisterModel(e.getValue().geomKey);
                        it.remove();
                    }
                }
            }

            cc.setExternallyRenderedCuts(combinedExternal);
            synchronized (cutClusterWatchLock) {
                cutClusterWatchedCells.clear();
                BlockPos.MutableBlockPos nb = new BlockPos.MutableBlockPos();
                Direction[] dirs = Direction.values();
                for (WorldCutClusterGroup g : activeWorldCutClusters.values()) {
                    for (BlockPos bp : g.cells) {
                        cutClusterWatchedCells.add(bp.asLong());
                        for (int d = 0; d < dirs.length; d++) {
                            nb.setWithOffset(bp, dirs[d]);
                            cutClusterWatchedCells.add(nb.asLong());
                        }
                    }
                }
                cutClusterWatchedDirty = false;
            }
            syncedCutClustersGeneration = targetGen;
            syncedCutClustersModelGen = modelGen;
            cutClusterEngineClearGen = clearGen;
            worldCutClustersNeedRetry = anyUnloaded;
            lastCutClusterSectionRev = ClientRenderState.sectionRevision;
        }

        if (!activeWorldCutClusters.isEmpty()) {
            for (WorldCutClusterGroup g : activeWorldCutClusters.values()) {
                if (liveGroups.add(g.groupId)) {
                    outPoses.add(g.cachedGroupPose);
                }
            }
        }
    }

    private static long computeCellsStateSig(ClientLevel level, Set<BlockPos> cells) {
        long h = cells.size() * 0x9E3779B97F4A7C15L;
        BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
        Direction[] dirs = Direction.values();
        for (BlockPos bp : cells) {
            BlockState st = level.getBlockState(bp);
            long cellH = bp.asLong() * 31L + System.identityHashCode(st);
            // Include the 6 exterior neighbor BlockStates so placing/breaking adjacent blocks invalidates
            // Block.shouldRenderFace face culling and BACK_PROBE_MATERIAL depth probes on cut clusters.
            for (int d = 0; d < dirs.length; d++) {
                neighbor.setWithOffset(bp, dirs[d]);
                if (cells.contains(neighbor)) continue;
                BlockState ns = level.getBlockState(neighbor);
                cellH = cellH * 31L + (d + 1L);
                cellH = cellH * 31L + System.identityHashCode(ns);
            }
            cellH ^= (cellH >>> 33);
            cellH *= 0xff51afd7ed558ccdL;
            cellH ^= (cellH >>> 33);
            h += cellH;
        }
        return h;
    }

    private long nextMonotonicGroupRev(long groupId, long contentSig, boolean engineHasGroup) {
        long safeSig = contentSig == Long.MIN_VALUE ? Long.MIN_VALUE + 1L : contentSig;
        long prevSig = uploadedContentSigs.get(groupId);
        if (prevSig != Long.MIN_VALUE && prevSig == safeSig && engineHasGroup) {
            return -1L;
        }
        uploadedContentSigs.put(groupId, safeSig);
        return uploadedMonotonicRevs.merge(groupId, 1L, (prev, inc) -> prev + 1L);
    }

    private long nextMonotonicSurfaceRev(String surfaceId, long contentSig) {
        Long prevSig = surfaceContentSigs.get(surfaceId);
        Long prevRev = surfaceMonotonicRevs.get(surfaceId);
        if (prevSig != null && prevSig == contentSig && prevRev != null) {
            return prevRev;
        }
        surfaceContentSigs.put(surfaceId, contentSig);
        return surfaceMonotonicRevs.merge(surfaceId, 1L, (prev, inc) -> prev + 1L);
    }

    private GroupPose resolveCachedGroupPose(long gid, long parentId, ActionGroupFrame group,
                                             boolean bakeFixedWorldPose, InstanceStyle style) {
        RenderPose srcCurr = bakeFixedWorldPose ? RenderPose.IDENTITY : group.currentPose();
        RenderPose srcPrev = (group.kind().allowsMotionInterpolation() && group.previousMotionPose().isPresent())
                ? group.previousMotionPose().get() : null;
        CachedGroupPose c = cachedGroupPoses.get(gid);
        if (c != null
                && c.parentId == parentId
                && c.bakedIdentity == bakeFixedWorldPose
                && (c.srcCurr == srcCurr || c.srcCurr.equals(srcCurr))
                && (c.srcPrev == srcPrev || java.util.Objects.equals(c.srcPrev, srcPrev))
                && c.style.equals(style)) {
            return c.groupPose;
        }
        Pose currPose = bakeFixedWorldPose ? Pose.IDENTITY : toPose(srcCurr);
        Optional<Pose> prevPose = srcPrev != null ? Optional.of(toPose(srcPrev)) : Optional.empty();
        GroupPose gp = new GroupPose(gid, parentId, currPose, prevPose, style);
        if (c == null) {
            c = new CachedGroupPose();
            cachedGroupPoses.put(gid, c);
        }
        c.srcCurr = srcCurr;
        c.srcPrev = srcPrev;
        c.parentId = parentId;
        c.bakedIdentity = bakeFixedWorldPose;
        c.style = style;
        c.currPose = currPose;
        c.groupPose = gp;
        return gp;
    }

    private GroupPose resolveCachedIdentityChildPose(long gid, long parentId, InstanceStyle style) {
        CachedGroupPose c = cachedGroupPoses.get(gid);
        if (c != null && c.parentId == parentId && c.bakedIdentity && c.style.equals(style)) {
            return c.groupPose;
        }
        GroupPose gp = new GroupPose(gid, parentId, Pose.IDENTITY, Optional.empty(), style);
        if (c == null) {
            c = new CachedGroupPose();
            cachedGroupPoses.put(gid, c);
        }
        c.srcCurr = RenderPose.IDENTITY;
        c.srcPrev = null;
        c.parentId = parentId;
        c.bakedIdentity = true;
        c.style = style;
        c.currPose = Pose.IDENTITY;
        c.groupPose = gp;
        return gp;
    }

    private int sampleThrottledBasicLight(ClientLevel level, long gid, double wx, double wy, double wz,
                                          boolean hasInteriorLamp, long gameTick) {
        int qx = (int) Math.floor(wx * 0.5);
        int qy = (int) Math.floor(wy * 0.5);
        int qz = (int) Math.floor(wz * 0.5);
        CachedBasicLight c = cachedBasicLights.get(gid);
        if (c != null
                && c.qx == qx && c.qy == qy && c.qz == qz
                && c.hasLamp == hasInteriorLamp
                && Math.abs(gameTick - c.tick) < 10L) {
            return c.packedBs;
        }
        int next = sampleSafeBasicCarriageLight(level, wx, wy, wz, hasInteriorLamp);
        if (c != null) {
            // +/-1 hysteresis avoids triggering StandardGeometry full VBO rebuild on tiny light flicker.
            int prevB = c.packedBs & 0xF, prevS = (c.packedBs >>> 4) & 0xF;
            int nextB = next & 0xF, nextS = (next >>> 4) & 0xF;
            boolean bClose = Math.abs(nextB - prevB) <= 1 && nextB != 0 && nextB != 15;
            boolean sClose = Math.abs(nextS - prevS) <= 1 && nextS != 0 && nextS != 15;
            if (bClose && sClose && c.hasLamp == hasInteriorLamp) {
                c.qx = qx; c.qy = qy; c.qz = qz; c.tick = gameTick;
                return c.packedBs;
            }
        } else {
            c = new CachedBasicLight();
            cachedBasicLights.put(gid, c);
        }
        c.qx = qx; c.qy = qy; c.qz = qz; c.hasLamp = hasInteriorLamp; c.tick = gameTick; c.packedBs = next;
        return next;
    }

    private void ensureGroupUploaded(HexieRenderEngine engine, ActionGroupFrame group,
                                     List<OpeningCutoutSubmission> openings,
                                     DeformedMeshSubmission deform,
                                     boolean bakeFixedWorldPose, long clearGen) {
        long openingsSig = openings.isEmpty() ? 0L : openings.hashCode();
        long deformSig = deform != null ? (deform.poseRevision() * 0x9E3779B97F4A7C15L ^ deform.vertices().size()) : 0L;
        long poseSig = bakeFixedWorldPose ? (group.currentPose().hashCode() * 0x517CC1B727220A95L) : 0L;
        boolean isCarriageBody = group.kind() == ActionGroupFrame.GroupKind.CARRIAGE_BODY;
        long rawSig = group.structureRevision() * 31L
                ^ (openingsSig * 1315423911L)
                ^ (openings.size() * 17L)
                ^ deformSig
                ^ poseSig
                ^ (compiler.modelGeneration() * 0x517CC1B727220A95L);
        long contentSig = rawSig == Long.MIN_VALUE ? Long.MIN_VALUE + 1L : rawSig;
        long prevSig = uploadedContentSigs.get(group.groupId());
        if (prevSig != Long.MIN_VALUE && prevSig == contentSig) {
            return;
        }
        long monoRev = nextMonotonicGroupRev(group.groupId(), contentSig, engine.hasGroup(group.groupId()));
        if (monoRev < 0L) {
            return;
        }
        List<ModelPartRef> groupParts = group.parts();
        List<StructureRevision.ModelRef> refs = new ArrayList<>(groupParts.size());
        int totalTris = 0;

        boolean usedCachedCarriageBody = false;
        boolean splitCarriageOpenings = false;
        if (isCarriageBody && carriageBodyPartsProvider != null) {
            BlockPos assembledAnchor = carriageBodyAnchorPos.computeIfAbsent(group.groupId(), ignored -> {
                var tr = group.currentPose().translation();
                return BlockPos.containing(tr.x(), tr.y(), tr.z());
            });
            NeoForgeModelMeshCompiler.CompiledCarriageBody body = carriageBodyPartsProvider.resolve(
                    group.groupId(), group.structureRevision(), assembledAnchor);
            if (body != null) {
                String nextBodyKey = (body.bodyModelKey() != null
                        && body.bodyMesh() != null
                        && !body.bodyMesh().isEmpty())
                        ? body.bodyModelKey()
                        : null;
                if (nextBodyKey != null) {
                    uploadedCarriageSpecialModelKeys.put(group.groupId(), nextBodyKey);
                    engine.registerCompiledModel(nextBodyKey, body.bodyMesh());
                } else {
                    uploadedCarriageSpecialModelKeys.remove(group.groupId());
                }

                if (openings.isEmpty()) {
                    // Fixed carriage body: ONE single face-culled, content-hash-shared ModelRef!
                    Long oldCutChild = carriageBodyCutChildren.remove(group.groupId());
                    if (oldCutChild != null) {
                        cachedGroupPoses.remove(oldCutChild);
                        uploadedContentSigs.remove(oldCutChild.longValue());
                        engine.removeGroup(oldCutChild);
                    }
                    if (nextBodyKey != null) {
                        totalTris += body.bodyMesh().triangles().size();
                        refs.add(new StructureRevision.ModelRef(
                                nextBodyKey, "solid", Pose.IDENTITY, InstanceStyle.DEFAULT));
                    }
                } else {
                    // Carriage has window/sticker openings: route unified body mesh to cutChildGid (cached via
                    // StickerModifiedModelCache) while uncut rigid attachments remain directly on bodyGid.
                    if (nextBodyKey != null) {
                        totalTris += body.bodyMesh().triangles().size();
                        StructureRevision.ModelRef childTarget = new StructureRevision.ModelRef(
                                nextBodyKey, "solid", Pose.IDENTITY, InstanceStyle.DEFAULT);
                        long cutChildGid = group.groupId() ^ 0x517CC1B727220A95L;
                        long childMonoRev = uploadedMonotonicRevs.merge(cutChildGid, 1L, (prev, inc) -> prev + 1L);
                        List<StructureRevision.OpeningRequest> childReqs = new ArrayList<>(openings.size());
                        for (int oi = 0, on = openings.size(); oi < on; oi++) {
                            OpeningCutoutSubmission op = openings.get(oi);
                            childReqs.add(new StructureRevision.OpeningRequest(
                                    childTarget,
                                    toPose(op.placement()),
                                    toVec(op.inwardNormal()),
                                    new StructureRevision.AnchorHit(childMonoRev, op.openingId(), 0.5, 0.5),
                                    StructureRevision.CutMode.ANCHORED_LAYER,
                                    Optional.of(op.formattedCutMask()),
                                    new StructureRevision.ModelRef("", "", Pose.IDENTITY),
                                    op.parameters()));
                        }
                        StructureRevision.SurfaceHostId childHost = new StructureRevision.SurfaceHostId.Carriage(
                                resolveCarriageHostUuid(group.groupId()), new StructureRevision.Cell(0, 0, 0));
                        engine.structure(new StructureRevision(
                                cutChildGid, childMonoRev, childHost, List.of(childTarget), childReqs, false));
                        uploadedContentSigs.put(cutChildGid, contentSig);
                        carriageBodyCutChildren.put(group.groupId(), cutChildGid);
                        splitCarriageOpenings = true;
                    } else {
                        Long oldCutChild = carriageBodyCutChildren.remove(group.groupId());
                        if (oldCutChild != null) {
                            cachedGroupPoses.remove(oldCutChild);
                            uploadedContentSigs.remove(oldCutChild.longValue());
                            engine.removeGroup(oldCutChild);
                        }
                    }
                }
                // Append all static rigid carriage attachments (FreePaint, workbench static roots, static door frames,
                // SS7D side plates, coupler static bases, bogey bolsters/EMU floors, FreePlace) directly into bodyGid!
                for (int i = 0, n = groupParts.size(); i < n; i++) {
                    ModelPartRef part = groupParts.get(i);
                    String pGeom = part.geometryId();
                    CompiledMesh mesh = compiler.resolvePartMesh(pGeom, part.materialId());
                    if (mesh.isEmpty()) continue;
                    boolean ignoreLayer = pGeom.startsWith("block:") || pGeom.startsWith("blockstate:");
                    String modelKey = (!ignoreLayer && ("translucent".equals(part.materialId())
                            || "cutout".equals(part.materialId()) || "solid".equals(part.materialId())))
                            ? (pGeom + "|layer=" + part.materialId())
                            : pGeom;
                    engine.registerCompiledModel(modelKey, mesh);
                    totalTris += mesh.triangles().size();
                    refs.add(new StructureRevision.ModelRef(
                            modelKey,
                            part.materialId(),
                            toPose(part.localPose()),
                            toStyle(part.params())));
                }
                usedCachedCarriageBody = true;
            }
        }

        if (!usedCachedCarriageBody) {
            RenderPose fixedBake = bakeFixedWorldPose ? group.currentPose() : null;
            for (int i = 0, n = groupParts.size(); i < n; i++) {
                ModelPartRef part = groupParts.get(i);
                CompiledMesh mesh = compiler.resolvePartMesh(part.geometryId(), part.materialId());
                if (mesh.isEmpty()) continue;
                boolean ignoreLayer = part.geometryId().startsWith("block:") || part.geometryId().startsWith("blockstate:");
                String modelKey = (!ignoreLayer && ("translucent".equals(part.materialId())
                        || "cutout".equals(part.materialId()) || "solid".equals(part.materialId())))
                        ? (part.geometryId() + "|layer=" + part.materialId())
                        : part.geometryId();
                if (deform != null && i == 0 && mesh.triangles().size() * 3 == deform.vertices().size()) {
                    // Content-addressed immutable CompiledMesh cache keyed by (modelKey, deform.poseRevision()).
                    // Identical straight/curve couplings and repeated route passes reuse the EXACT same
                    // CompiledMesh object identity (preventing GPU arena churn and duplicate LOD builds).
                    long curModelGen = compiler.modelGeneration();
                    if (sharedDeformModelGen != curModelGen) {
                        if (!sharedDeformedMeshes.isEmpty()) {
                            for (String oldKey : sharedDeformedMeshes.keySet()) {
                                engine.unregisterModel(oldKey);
                            }
                            sharedDeformedMeshes.clear();
                        }
                        sharedDeformModelGen = curModelGen;
                    }
                    boolean isRestFree = deform.poseRevision() == 1L;
                    String defModelKey = isRestFree
                            ? ("hexie:deformed_rest:" + modelKey)
                            : ("hexie:deform_q:" + modelKey + ":" + Long.toHexString(deform.poseRevision()));
                    CompiledMesh sharedMesh = sharedDeformedMeshes.get(defModelKey);
                    if (sharedMesh == null) {
                        if (sharedDeformedMeshes.size() >= MAX_SHARED_DEFORMED_MESHES) {
                            var eldest = sharedDeformedMeshes.entrySet().iterator();
                            if (eldest.hasNext()) {
                                String evictedKey = eldest.next().getKey();
                                eldest.remove();
                                engine.unregisterModel(evictedKey);
                            }
                        }
                        sharedMesh = applyDeformToCompiledMesh(mesh, deform);
                        sharedDeformedMeshes.put(defModelKey, sharedMesh);
                        engine.registerCompiledModel(defModelKey, sharedMesh);
                    }
                    modelKey = defModelKey;
                } else {
                    engine.registerCompiledModel(modelKey, mesh);
                }
                totalTris += mesh.triangles().size();
                RenderPose partPose = fixedBake != null ? fixedBake.compose(part.localPose()) : part.localPose();
                refs.add(new StructureRevision.ModelRef(
                        modelKey,
                        part.materialId(),
                        toPose(partPose),
                        toStyle(part.params())));
            }
        }

        StructureRevision.ModelRef primaryTarget = refs.isEmpty()
                ? new StructureRevision.ModelRef("", "", Pose.IDENTITY)
                : refs.get(0);
        List<StructureRevision.OpeningRequest> reqs = (openings.isEmpty() || splitCarriageOpenings)
                ? List.of()
                : new ArrayList<>(openings.size());
        if (!splitCarriageOpenings) {
            for (int i = 0, n = openings.size(); i < n; i++) {
                OpeningCutoutSubmission op = openings.get(i);
                reqs.add(new StructureRevision.OpeningRequest(
                        primaryTarget,
                        toPose(op.placement()),
                        toVec(op.inwardNormal()),
                        new StructureRevision.AnchorHit(monoRev, op.openingId(), 0.5, 0.5),
                        StructureRevision.CutMode.ANCHORED_LAYER,
                        Optional.of(op.formattedCutMask()),
                        new StructureRevision.ModelRef("", "", Pose.IDENTITY),
                        op.parameters()));
            }
        }

        boolean isFixedWorld = group.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD && group.isRoot();
        StructureRevision.SurfaceHostId host;
        if (group.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD) {
            var tr = group.currentPose().translation();
            int secX = ((int) Math.floor(tr.x())) >> 4;
            int secY = ((int) Math.floor(tr.y())) >> 4;
            int secZ = ((int) Math.floor(tr.z())) >> 4;
            Minecraft mcInst = Minecraft.getInstance();
            String dim = (mcInst != null && mcInst.level != null)
                    ? mcInst.level.dimension().location().toString()
                    : "minecraft:overworld";
            host = new StructureRevision.SurfaceHostId.World(dim,
                    new StructureRevision.Cell(secX, secY, secZ));
        } else {
            long carriageRootGid = group.isRoot() ? group.groupId() : group.parentGroupId();
            var tr = group.currentPose().translation();
            StructureRevision.Cell localCell = group.isRoot()
                    ? new StructureRevision.Cell(0, 0, 0)
                    : new StructureRevision.Cell(
                            (int) Math.floor(tr.x()), (int) Math.floor(tr.y()), (int) Math.floor(tr.z()));
            host = new StructureRevision.SurfaceHostId.Carriage(
                    resolveCarriageHostUuid(carriageRootGid), localCell);
        }

        engine.structure(new StructureRevision(
                group.groupId(), monoRev, host, refs, reqs, isFixedWorld));
        uploadedTriCounts.put(group.groupId(), totalTris);
    }

    /** Returns {@code false} when the active renderer tier/preset (IRIS or FULL Preset.OFF) does not consume ForwardLight point lights. */
    public boolean needsPointLights() {
        HexieRenderEngine engine = ClientRenderState.engine();
        if (engine == null) return true;
        RenderSettings.Tier tier = engine.route().tier();
        if (tier == RenderSettings.Tier.IRIS) return false;
        return tier == RenderSettings.Tier.BASIC || !engine.settings().isDisabled();
    }

    private static void appendCarriageDeforms(Map<Long, CarriageDeform> tracks, float pt,
                                               List<ProceduralDeform> out) {
        for (CarriageDeform track : tracks.values()) {
            if (track.from() != null) out.add(track.sample(pt));
        }
    }

    private static CompiledMesh applyDeformToCompiledMesh(CompiledMesh baseMesh, DeformedMeshSubmission dm) {
        List<CompiledMesh.Tri> baseTris = baseMesh.triangles();
        List<willow.train.hexie.base.spatial.model.Vec> verts = dm.vertices();
        List<willow.train.hexie.base.spatial.model.Vec> norms = dm.normals();
        boolean hasNorms = norms != null && norms.size() == verts.size();
        List<CompiledMesh.Tri> outTris = new ArrayList<>(baseTris.size());
        for (int ti = 0, tn = baseTris.size(); ti < tn; ti++) {
            CompiledMesh.Tri t = baseTris.get(ti);
            int vi = ti * 3;
            CompiledMesh.Vertex va = new CompiledMesh.Vertex(
                    toVec(verts.get(vi)), hasNorms ? toVec(norms.get(vi)) : t.a().normal(), t.a().u(), t.a().v());
            CompiledMesh.Vertex vb = new CompiledMesh.Vertex(
                    toVec(verts.get(vi + 1)), hasNorms ? toVec(norms.get(vi + 1)) : t.b().normal(), t.b().u(), t.b().v());
            CompiledMesh.Vertex vc = new CompiledMesh.Vertex(
                    toVec(verts.get(vi + 2)), hasNorms ? toVec(norms.get(vi + 2)) : t.c().normal(), t.c().u(), t.c().v());
            outTris.add(new CompiledMesh.Tri(t.originalFaceId(), va, vb, vc, t.materialId(), t.argb(), t.translucent()));
        }
        return CompiledMesh.of(outTris);
    }

    private void flushPendingTextures(HexieRenderEngine engine) {
        if (dirtyPaintTextures.isEmpty()) return;
        dirtyTexScratch.clear();
        dirtyTexScratch.addAll(dirtyPaintTextures);
        long clearGen = engine != null ? engine.clearGeneration() : Long.MIN_VALUE;

        for (int i = 0, n = dirtyTexScratch.size(); i < n; i++) {
            String id = dirtyTexScratch.get(i);
            // Claim before reading. A new submission during upload can requeue the same ID
            // without a trailing removal swallowing its update.
            if (!dirtyPaintTextures.remove(id)) continue;
            DynamicTextureSpec spec = dynamicTextures.get(id);
            if (spec == null) continue;
            if (id.startsWith("paint:")) {
                String paintId = id.substring("paint:".length());
                var buffer = spec.asReadOnlyByteBuffer();
                var uploaded = paintId.startsWith("sm_")
                        ? BakedPaintTextureCache.putOrUpdateSmooth(paintId, spec.width(), spec.height(), buffer, spec.revision())
                        : BakedPaintTextureCache.putOrUpdate(paintId, spec.width(), spec.height(), buffer, spec.revision());
                if (uploaded == null) dirtyPaintTextures.add(id);
            } else if (engine != null) {
                String imgId = id.startsWith("decal:") ? id.substring("decal:".length()) : id;
                SpecImageSource src = registeredDynamicImages.compute(imgId, (k, existing) ->
                        (existing == null || existing.isRemoved()) ? new SpecImageSource() : existing);
                src.publish(spec);
                if (src.registeredClearGen == clearGen && engine.imageSource(imgId).isPresent()) {
                    engine.markImageDirty(imgId);
                } else {
                    engine.registerImageSource(imgId, src);
                    src.registeredClearGen = clearGen;
                }
            } else {
                // Keep queued until the GL render engine initializes so non-paint dynamic textures are never dropped.
                dirtyPaintTextures.add(id);
            }
        }
        dirtyTexScratch.clear();
    }

    private ViewportScene toViewportScene(Viewport3DRequest req) {
        Map<Long, ActionGroupFrame> byId = new HashMap<>(req.groups().size() * 2 + 1);
        for (ActionGroupFrame g : req.groups()) byId.put(g.groupId(), g);
        Map<Long, DeformedMeshSubmission> deformById = req.deforms().isEmpty()
                ? Map.of() : new HashMap<>(req.deforms().size() * 2 + 1);
        for (DeformedMeshSubmission dm : req.deforms()) deformById.put(dm.groupId(), dm);

        Map<String, CompiledMesh> inlineMeshMap = req.inlineMeshes().isEmpty() ? Map.of() : new HashMap<>();
        for (ProceduralMeshSpec pm : req.inlineMeshes()) {
            inlineMeshMap.put(pm.geometryId(), compiler.registerProceduralMesh(pm));
        }

        Map<Long, RenderPose> resolvedPoses = new HashMap<>(req.groups().size() * 2 + 1);
        Map<Long, InstanceStyle> resolvedStyles = new HashMap<>(req.groups().size() * 2 + 1);
        List<ViewportScene.Part> parts = new ArrayList<>();

        for (ActionGroupFrame g : req.groups()) {
            RenderPose groupWorld = resolveGroupPose(g, byId, resolvedPoses, 0);
            InstanceStyle groupStyle = resolveGroupStyle(g, byId, resolvedStyles, 0);
            DeformedMeshSubmission deform = deformById.get(g.groupId());

            List<ModelPartRef> gParts = g.parts();
            List<CompiledMesh> resolvedPartMeshes = new ArrayList<>(gParts.size());
            int totalDeformableVerts = 0;
            for (int pi = 0, pn = gParts.size(); pi < pn; pi++) {
                ModelPartRef pr = gParts.get(pi);
                CompiledMesh mesh = inlineMeshMap.getOrDefault(
                        pr.geometryId(), compiler.resolvePartMesh(pr.geometryId(), pr.materialId()));
                resolvedPartMeshes.add(mesh);
                if (mesh != null && !mesh.isEmpty()) {
                    totalDeformableVerts += mesh.triangles().size() * 3;
                }
            }

            List<Vec> deformVerts = List.of();
            List<Vec> deformNorms = List.of();
            boolean validDeform = deform != null && !deform.vertices().isEmpty()
                    && deform.vertices().size() == totalDeformableVerts;
            if (validDeform) {
                List<willow.train.hexie.base.spatial.model.Vec> sv = deform.vertices();
                List<Vec> dv = new ArrayList<>(sv.size());
                for (int vi = 0, vn = sv.size(); vi < vn; vi++) dv.add(toVec(sv.get(vi)));
                deformVerts = dv;
                List<willow.train.hexie.base.spatial.model.Vec> sn = deform.normals();
                if (sn != null && sn.size() == sv.size()) {
                    List<Vec> dn = new ArrayList<>(sn.size());
                    for (int ni = 0, nn = sn.size(); ni < nn; ni++) dn.add(toVec(sn.get(ni)));
                    deformNorms = dn;
                }
            }

            int deformCursor = 0;
            for (int pi = 0, pn = gParts.size(); pi < pn; pi++) {
                CompiledMesh mesh = resolvedPartMeshes.get(pi);
                if (mesh == null || mesh.isEmpty()) continue;
                ModelPartRef pr = gParts.get(pi);
                InstanceStyle style = groupStyle.compose(toStyle(pr.params()));
                if (validDeform) {
                    int partVerts = mesh.triangles().size() * 3;
                    parts.add(new ViewportScene.Part(
                            pr.geometryId(), mesh, toPose(groupWorld), style,
                            deformVerts, deformCursor, deformNorms, g.groupId()));
                    deformCursor += partVerts;
                } else {
                    RenderPose worldPose = groupWorld.compose(pr.localPose());
                    parts.add(new ViewportScene.Part(
                            pr.geometryId(), mesh, toPose(worldPose), style,
                            List.of(), 0, List.of(), g.groupId()));
                }
            }
        }

        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        long clearGen = engine != null ? engine.clearGeneration() : Long.MIN_VALUE;
        for (VectorTextSurface surf : req.inlineSurfaces()) {
            VectorSurfaceSpec spec = toVectorSurfaceSpec(surf);
            String imgId = previewImageId(spec.surfaceId());
            CachedPreviewSurface cached = previewSurfaceCache.get(imgId);
            boolean needRebuild = cached == null
                    || cached.revision() != spec.revision()
                    || (engine != null && cached.clearGen() != clearGen);
            if (needRebuild) {
                byte[] rgba = VectorSurfaceManager.rasterizeRgba(spec);
                CompiledMesh quad = VectorSurfaceManager.buildSurfaceQuad(spec, "decal:" + imgId).canonicalize();
                boolean reusedSrc = cached != null && cached.imageSource() != null && !cached.imageSource().isRemoved();
                long prevClearGen = cached != null ? cached.clearGen() : Long.MIN_VALUE;
                PixelImageSource src = reusedSrc
                        ? cached.imageSource()
                        : new PixelImageSource(spec.dynamicSurface());
                src.publishOwned(spec.pixelWidth(), spec.pixelHeight(), rgba);
                cached = new CachedPreviewSurface(spec.revision(), clearGen, quad, src);
                if (engine != null) {
                    if (reusedSrc && prevClearGen == clearGen && engine.imageSource(imgId).isPresent()) {
                        engine.markImageDirty(imgId);
                    } else {
                        engine.registerImageSource(imgId, src);
                    }
                    previewSurfaceCache.put(imgId, cached);
                }
            }
            if (!cached.quadMesh().isEmpty()) {
                RenderPose surfPose = surf.localPose();
                InstanceStyle parentStyle = InstanceStyle.DEFAULT;
                long surfLayerId = 0L;
                if (surf.ownerGroupId() != 0L && surf.ownerGroupId() != ActionGroupFrame.ROOT_PARENT) {
                    ActionGroupFrame parent = byId.get(surf.ownerGroupId());
                    if (parent != null) {
                        surfPose = resolveGroupPose(parent, byId, resolvedPoses, 0).compose(surf.localPose());
                        parentStyle = resolveGroupStyle(parent, byId, resolvedStyles, 0);
                        surfLayerId = parent.groupId();
                    }
                }
                InstanceStyle baseSt = spec.emissive()
                        ? new InstanceStyle(0xFFFFFFFF, 0f, 0f, 1f, 1f, 1.0f) : InstanceStyle.DEFAULT;
                InstanceStyle st = parentStyle.compose(baseSt);
                parts.add(new ViewportScene.Part(imgId, cached.quadMesh(), toPose(surfPose), st,
                        List.of(), 0, List.of(), surfLayerId));
            }
        }

        ViewportScene.LightingPreset lighting = switch (req.lighting()) {
            case STUDIO -> ViewportScene.LightingPreset.STUDIO_SOFT;
            case DAYLIGHT -> ViewportScene.LightingPreset.DAYLIGHT;
            case NIGHT_CAB -> ViewportScene.LightingPreset.NIGHT_CAB;
            case FLAT_UI -> ViewportScene.LightingPreset.FLAT_UI;
            case MC_GUI -> ViewportScene.LightingPreset.MC_GUI;
        };
        List<GizmoOverlay> gizmos = List.of();
        if (!req.inlineGizmos().isEmpty()) {
            gizmos = new ArrayList<>(req.inlineGizmos().size());
            for (GizmoOverlaySubmission g : req.inlineGizmos()) {
                gizmos.add(toGizmoOverlay(g));
            }
        }
        return new ViewportScene(
                req.requestId(), toVec(req.lookAt()), (float) req.yawDeg(), (float) req.pitchDeg(),
                (float) req.cameraDistance(), (float) req.fovDeg(), 0x00000000, lighting, parts, gizmos,
                (float) req.orthoHalfHeight());
    }

    private static String previewImageId(String surfaceId) {
        return "vp_vtext_" + surfaceId.replaceAll("[^a-zA-Z0-9_.-]", "_");
    }

    private static RenderPose resolveGroupPose(ActionGroupFrame g, Map<Long, ActionGroupFrame> byId,
                                               Map<Long, RenderPose> cache, int depth) {
        RenderPose hit = cache.get(g.groupId());
        if (hit != null) return hit;
        if (depth > 32 || g.isRoot()) {
            cache.put(g.groupId(), g.currentPose());
            return g.currentPose();
        }
        ActionGroupFrame parent = byId.get(g.parentGroupId());
        RenderPose res = parent == null ? g.currentPose()
                : resolveGroupPose(parent, byId, cache, depth + 1).compose(g.currentPose());
        cache.put(g.groupId(), res);
        return res;
    }

    private static InstanceStyle resolveGroupStyle(ActionGroupFrame g, Map<Long, ActionGroupFrame> byId,
                                                   Map<Long, InstanceStyle> cache, int depth) {
        InstanceStyle hit = cache.get(g.groupId());
        if (hit != null) return hit;
        InstanceStyle own = toStyle(g.groupParams());
        if (depth > 32 || g.isRoot()) {
            cache.put(g.groupId(), own);
            return own;
        }
        ActionGroupFrame parent = byId.get(g.parentGroupId());
        InstanceStyle res = parent == null ? own
                : resolveGroupStyle(parent, byId, cache, depth + 1).compose(own);
        cache.put(g.groupId(), res);
        return res;
    }

    public static VectorSurfaceSpec toVectorSurfaceSpec(VectorTextSurface s) {
        return toVectorSurfaceSpec(s, Math.max(1L, s.revision()));
    }

    private static VectorSurfaceSpec toVectorSurfaceSpec(VectorTextSurface s, long effectiveRevision) {
        List<VectorSurfaceSpec.TextRun> runs = s.textRuns().isEmpty()
                ? List.of() : new ArrayList<>(s.textRuns().size());
        for (var r : s.textRuns()) {
            VectorSurfaceSpec.Align align = switch (r.align()) {
                case LEFT -> VectorSurfaceSpec.Align.LEFT;
                case CENTER -> VectorSurfaceSpec.Align.CENTER;
                case RIGHT -> VectorSurfaceSpec.Align.RIGHT;
            };
            VectorSurfaceSpec.ClipRect clip = r.clipRect() == null ? null
                    : new VectorSurfaceSpec.ClipRect(
                            r.clipRect().x(), r.clipRect().y(), r.clipRect().width(), r.clipRect().height());
            runs.add(new VectorSurfaceSpec.TextRun(
                    r.text(), r.fontId(), r.x(), r.y(), r.pixelHeight(), r.letterSpacingPx(),
                    r.argbColor(), align, r.bold(), r.italic(), r.maxWidthPx(), r.widthScale(),
                    r.tightInkBounds(), r.shrinkUniform(), clip));
        }
        List<VectorSurfaceSpec.RectPrim> rects = s.rects().isEmpty()
                ? List.of() : new ArrayList<>(s.rects().size());
        for (var rc : s.rects()) {
            if (((rc.argbFill() >>> 24) & 0xFF) != 0) {
                rects.add(new VectorSurfaceSpec.RectPrim(rc.x(), rc.y(), rc.width(), rc.height(), rc.argbFill(), true, 1f));
            }
            if (((rc.argbStroke() >>> 24) & 0xFF) != 0 && rc.strokeWidth() > 0f) {
                rects.add(new VectorSurfaceSpec.RectPrim(rc.x(), rc.y(), rc.width(), rc.height(), rc.argbStroke(), false, rc.strokeWidth()));
            }
        }
        List<VectorSurfaceSpec.LinePrim> lines = s.lines().isEmpty()
                ? List.of() : new ArrayList<>(s.lines().size());
        for (var l : s.lines()) {
            lines.add(new VectorSurfaceSpec.LinePrim(l.x1(), l.y1(), l.x2(), l.y2(), l.argbColor(), l.width()));
        }
        List<VectorSurfaceSpec.ImagePrim> images = s.images().isEmpty()
                ? List.of() : new ArrayList<>(s.images().size());
        for (var im : s.images()) {
            images.add(new VectorSurfaceSpec.ImagePrim(im.resourceId(), im.x(), im.y(), im.width(), im.height(),
                    im.argbTint(), im.srcU0(), im.srcV0(), im.srcU1(), im.srcV1()));
        }
        List<VectorSurfaceSpec.QuadPrim> quads = s.quads().isEmpty()
                ? List.of() : new ArrayList<>(s.quads().size());
        for (var q : s.quads()) {
            quads.add(new VectorSurfaceSpec.QuadPrim(q.x1(), q.y1(), q.x2(), q.y2(), q.x3(), q.y3(), q.x4(), q.y4(), q.argbColor()));
        }
        List<VectorSurfaceSpec.DepthSample> depthProfile;
        if (s.verticalDepthProfile().isEmpty()) {
            depthProfile = List.of();
        } else {
            depthProfile = new ArrayList<>(s.verticalDepthProfile().size());
            for (var ds : s.verticalDepthProfile()) {
                depthProfile.add(new VectorSurfaceSpec.DepthSample(ds.vFrac(), ds.localDepthZ()));
            }
        }
        // Every vector surface gets a 56-bit FNV-1a groupId (zero 32-bit hashCode collision risk),
        // while ownerGroupId acts strictly as attachParentId for carriage-mounted signs & cab LCDs.
        long surfaceGroupId = 0x56000000_00000000L | (fnv1a64(s.surfaceId()) & 0x00FFFFFFFFFFFFFFL);
        long attachParentId = (s.ownerGroupId() != 0L && s.ownerGroupId() != ActionGroupFrame.ROOT_PARENT)
                ? s.ownerGroupId()
                : GroupPose.ROOT;
        return new VectorSurfaceSpec(
                s.surfaceId(), surfaceGroupId, attachParentId, effectiveRevision, toPose(s.localPose()),
                s.physicalWidthMeters(), s.physicalHeightMeters(), s.canvasWidthPx(), s.canvasHeightPx(),
                s.backgroundArgb(), s.doubleSided(), s.emissive(), s.opaque(),
                runs, rects, lines, images, quads, depthProfile, s.dynamicSurface());
    }

    private static long fnv1a64(String s) {
        long h = 0xcbf29ce484222325L;
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                h ^= s.charAt(i);
                h *= 0x100000001b3L;
            }
        }
        return h;
    }

    private static GizmoOverlay toGizmoOverlay(GizmoOverlaySubmission sub) {
        List<GizmoOverlay.Primitive> prims = new ArrayList<>(sub.primitives().size());
        for (var p : sub.primitives()) {
            GizmoOverlay.Kind kind = switch (p.kind()) {
                case WIREFRAME_BOX -> GizmoOverlay.Kind.WIREFRAME_BOX;
                case FILLED_BOX -> GizmoOverlay.Kind.FILLED_BOX;
                case SELECTION_FACE -> GizmoOverlay.Kind.SELECTION_FACE;
                case LINE_SEGMENT -> GizmoOverlay.Kind.LINE_SEGMENT;
                case ARROW -> GizmoOverlay.Kind.ARROW;
                case AXIS_GIZMO -> GizmoOverlay.Kind.AXIS_GIZMO;
            };
            prims.add(new GizmoOverlay.Primitive(
                    kind,
                    toVec(p.minOrStart()),
                    toVec(p.maxOrEnd()),
                    toVec(p.normalOrAxis()),
                    p.argbColor(),
                    p.lineWidth(),
                    p.depthTest()));
        }
        return new GizmoOverlay(sub.channelId(), toPose(sub.framePose()), prims, true);
    }

    private static final int[][] BASIC_LIGHT_OFFSETS = {
            {0, 1, 0}, {0, 2, 0}, {0, 3, 0}, {0, 4, 0},
            {2, 2, 0}, {-2, 2, 0}, {0, 2, 2}, {0, 2, -2}
    };

    /**
     * Samples safe open-air {@code (blockLight, skyLight)} around a carriage on vanilla BASIC tier
     * (without Sodium) so moving carriages never turn pitch-black from solid-block probes, LOD1
     * zero-light caching, or per-frame relight throttling. Returns {@code (sky << 4) | block}.
     */
    private int sampleSafeBasicCarriageLight(ClientLevel level, double wx, double wy, double wz, boolean hasInteriorLamp) {
        int bx = (int) Math.floor(wx);
        int by = (int) Math.floor(wy);
        int bz = (int) Math.floor(wz);
        int bestBlock = 0;
        int bestSky = 0;
        boolean anyOpen = false;
        for (int i = 0; i < BASIC_LIGHT_OFFSETS.length; i++) {
            int[] off = BASIC_LIGHT_OFFSETS[i];
            basicLightProbe.set(bx + off[0], by + off[1], bz + off[2]);
            if (!level.hasChunkAt(basicLightProbe)) continue;
            BlockState st = level.getBlockState(basicLightProbe);
            boolean occluding = st.isSolidRender(level, basicLightProbe);
            if (!occluding) {
                anyOpen = true;
                int bl = level.getBrightness(LightLayer.BLOCK, basicLightProbe);
                int sl = level.getBrightness(LightLayer.SKY, basicLightProbe);
                if (bl > bestBlock) bestBlock = bl;
                if (sl > bestSky) bestSky = sl;
            }
        }
        if (!anyOpen) {
            basicLightProbe.set(bx, by + 2, bz);
            if (level.hasChunkAt(basicLightProbe)) {
                bestBlock = Math.max(bestBlock, level.getBrightness(LightLayer.BLOCK, basicLightProbe));
                bestSky = Math.max(bestSky, level.getBrightness(LightLayer.SKY, basicLightProbe));
            } else {
                bestSky = 15;
            }
        }
        return ((bestSky & 0xF) << 4) | (bestBlock & 0xF);
    }

    public static Pose toPose(RenderPose pose) {
        if (pose == null || pose == RenderPose.IDENTITY) return Pose.IDENTITY;
        var t = pose.translation();
        if (pose.hasShear()) {
            var m = pose.affineMatrix();
            Pose.Matrix3 lin = new Pose.Matrix3(
                    m.get(0, 0), m.get(1, 0), m.get(2, 0),
                    m.get(0, 1), m.get(1, 1), m.get(2, 1),
                    m.get(0, 2), m.get(1, 2), m.get(2, 2));
            return new Pose(new Vec(t.x(), t.y(), t.z()), 0, 0, 0, 1, 1, 1, 1, lin);
        }
        var q = pose.rotation().normalize();
        var s = pose.effectiveScale();
        return new Pose(new Vec(t.x(), t.y(), t.z()), q.x(), q.y(), q.z(), q.w(), s.x(), s.y(), s.z());
    }

    /**
     * Zero-allocation O(N) PoseBatch overlay onto a cached resident source's {@link GroupPose} list.
     * Matches in lockstep order (preserving cut-child groups and pre-resolved {@link InstanceStyle}s)
     * with automatic fallback to {@link #batchIndexScratch} if group order ever diverges.
     */
    private void emitCachedPosesBasicTier(CachedSourceOutput cso,
                                          willow.train.hexie.render.scene.PoseBatch batch,
                                          ClientLevel basicLevel,
                                          long basicGameTick,
                                          List<GroupPose> outPoses) {
        List<GroupPose> cachedPoses = cso.poses;
        List<InstanceStyle> baseStyles = cso.baseStyles;
        boolean[] isDynamicArr = cso.poseIsDynamic;
        long[] bIds = batch != null ? batch.nodeIds() : null;
        int bn = batch != null ? batch.count() : 0;
        int bi = 0;
        boolean fallbackIndexed = false;
        for (int pi = 0, pn = cachedPoses.size(); pi < pn; pi++) {
            GroupPose gp = cachedPoses.get(pi);
            long gid = gp.groupId();
            long parentId = gp.attachParentId();
            Pose effectivePose = gp.evaluatedOrCurr();
            boolean poseChanged = false;
            if (batch != null) {
                int matchIdx = -1;
                if (bi < bn && bIds[bi] == gid) {
                    matchIdx = bi++;
                } else {
                    if (!fallbackIndexed) {
                        batchIndexScratch.clear();
                        for (int k = 0; k < bn; k++) {
                            batchIndexScratch.put(bIds[k], k);
                        }
                        fallbackIndexed = true;
                    }
                    matchIdx = batchIndexScratch.get(gid);
                }
                if (matchIdx >= 0) {
                    effectivePose = poseFromBatch(batch, matchIdx);
                    poseChanged = true;
                }
            }
            InstanceStyle effectiveStyle = gp.style();
            if (pi < isDynamicArr.length && isDynamicArr[pi] && pi < baseStyles.size()) {
                InstanceStyle baseStyle = baseStyles.get(pi);
                if (!baseStyle.isEmissive() && !baseStyle.hasLightOverride()) {
                    boolean hasInteriorLamp = frameLitOwnerGroups.contains(gid)
                            || (parentId != GroupPose.ROOT && frameLitOwnerGroups.contains(parentId));
                    int targetBlk = hasInteriorLamp ? 14 : -1;
                    if (effectiveStyle.blockLightOverride() != targetBlk || effectiveStyle.skyLightOverride() != -1) {
                        effectiveStyle = hasInteriorLamp ? baseStyle.withLightOverrides(14, -1) : baseStyle;
                    }
                }
            }
            if (!poseChanged && effectiveStyle == gp.style()) {
                outPoses.add(gp);
            } else {
                GroupPose updated = new GroupPose(
                        gid, parentId, effectivePose,
                        poseChanged ? Optional.empty() : gp.prevForInterp(),
                        effectiveStyle);
                if (!poseChanged) {
                    cachedPoses.set(pi, updated);
                }
                outPoses.add(updated);
            }
        }
    }

    private void emitCachedPosesWithBatchOverride(List<GroupPose> cachedPoses,
                                                  willow.train.hexie.render.scene.PoseBatch batch,
                                                  List<GroupPose> outPoses) {
        long[] bIds = batch.nodeIds();
        int bn = batch.count();
        int bi = 0;
        boolean fallbackIndexed = false;
        for (int pi = 0, pn = cachedPoses.size(); pi < pn; pi++) {
            GroupPose gp = cachedPoses.get(pi);
            long gid = gp.groupId();
            int matchIdx = -1;
            if (bi < bn && bIds[bi] == gid) {
                matchIdx = bi++;
            } else {
                if (!fallbackIndexed) {
                    batchIndexScratch.clear();
                    for (int k = 0; k < bn; k++) {
                        batchIndexScratch.put(bIds[k], k);
                    }
                    fallbackIndexed = true;
                }
                matchIdx = batchIndexScratch.get(gid);
            }
            if (matchIdx >= 0) {
                Pose updated = poseFromBatch(batch, matchIdx);
                outPoses.add(new GroupPose(gid, gp.attachParentId(), updated, Optional.empty(), gp.style()));
            } else {
                outPoses.add(gp);
            }
        }
    }

    private static Pose poseFromBatch(willow.train.hexie.render.scene.PoseBatch batch, int idx) {
        byte f = batch.flags()[idx];
        if ((f & willow.train.hexie.render.scene.PoseBatch.FLAG_IDENTITY) != 0) {
            return Pose.IDENTITY;
        }
        double[] tr = batch.currTrans();
        int to = idx * willow.train.hexie.render.scene.PoseBatch.TRANS_DOUBLES;
        Vec translation = new Vec(tr[to], tr[to + 1], tr[to + 2]);
        if ((f & willow.train.hexie.render.scene.PoseBatch.FLAG_HAS_SHEAR) != 0) {
            float[] sh = batch.shearLinear();
            int so = idx * willow.train.hexie.render.scene.PoseBatch.SHEAR_FLOATS;
            Pose.Matrix3 lin = new Pose.Matrix3(
                    sh[so],     sh[so + 1], sh[so + 2],
                    sh[so + 3], sh[so + 4], sh[so + 5],
                    sh[so + 6], sh[so + 7], sh[so + 8]);
            return new Pose(translation, 0, 0, 0, 1, 1, 1, 1, lin);
        }
        float[] rs = batch.currRotScale();
        int ro = idx * willow.train.hexie.render.scene.PoseBatch.ROT_SCALE_FLOATS;
        return new Pose(translation, rs[ro], rs[ro + 1], rs[ro + 2], rs[ro + 3], rs[ro + 4], rs[ro + 5], rs[ro + 6]);
    }

    public static InstanceStyle toStyle(InstanceParams p) {
        return toStyle(0L, p);
    }

    public static InstanceStyle toStyle(long groupId, InstanceParams p) {
        if (p == null || p == InstanceParams.DEFAULT) return InstanceStyle.DEFAULT;
        float emissive = p.emissive() ? 1.0f : 0.0f;
        // Preserve InstanceStyle's -1.0f "no override" sentinel when cutoutAlphaThreshold equals core default (0.5f)
        // so unstyled fixedFast buckets and translucent alpha-blended passes are never inadvertently alpha-discarded.
        float cutout = (p.cutoutAlphaThreshold() == InstanceParams.DEFAULT.cutoutAlphaThreshold())
                ? -1.0f : p.cutoutAlphaThreshold();
        float s0 = 0.0f, s1 = 0.0f, s2 = 0.0f, s3 = 0.0f;
        Map<String, Float> params = p.shaderParams();
        if (!params.isEmpty()) {
            for (var e : params.entrySet()) {
                float val = e.getValue();
                switch (e.getKey()) {
                    case "emissive" -> { if (val > emissive) emissive = val; }
                    case "specular", "spec", "p0", "param0", "shaderParam0" -> s0 = val;
                    case "fogSkip", "fogSuppress", "fog", "p1", "param1", "shaderParam1" -> s1 = val;
                    case "brightness", "exposure", "p2", "param2", "shaderParam2" -> s2 = val;
                    case "saturation", "p3", "param3", "shaderParam3" -> s3 = val;
                    default -> {}
                }
            }
        }
        if (p.argbTint() == 0xFFFFFFFF
                && p.uvOffsetU() == 0.0f && p.uvOffsetV() == 0.0f
                && p.uvScaleU() == 1.0f && p.uvScaleV() == 1.0f
                && emissive == 0.0f
                && p.blockLightOverride() < 0 && p.skyLightOverride() < 0
                && cutout < 0.0f
                && s0 == 0.0f && s1 == 0.0f && s2 == 0.0f && s3 == 0.0f) {
            return InstanceStyle.DEFAULT;
        }
        return new InstanceStyle(
                p.argbTint(),
                p.uvOffsetU(), p.uvOffsetV(), p.uvScaleU(), p.uvScaleV(),
                emissive,
                p.blockLightOverride(), p.skyLightOverride(),
                cutout,
                s0, s1, s2, s3);
    }

    public static Vec toVec(willow.train.hexie.base.spatial.model.Vec v) {
        if (v == null || (v.x() == 0.0 && v.y() == 0.0 && v.z() == 0.0)) return Vec.ZERO;
        return new Vec(v.x(), v.y(), v.z());
    }
}
