package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.GizmoOverlay;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.ImageSource;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.LightState;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.RenderKeys;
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
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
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
import willow.train.hexie.render.scene.PoseBatch;
import willow.train.hexie.render.scene.SceneTxnQueue;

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
    private static final Runnable NOOP = () -> {};

    private static final ThreadLocal<BlockPos.MutableBlockPos> CASTER_POS =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    private final NeoForgeModelMeshCompiler compiler = new NeoForgeModelMeshCompiler();
    private final NeoForgeBlockLightInspector blockLightInspector = new NeoForgeBlockLightInspector(compiler);

    private final Map<String, RenderSubmission> submissionsBySource = new ConcurrentHashMap<>();
    private volatile RenderSubmission latestSubmission;
    private volatile long lastEngineClearGen = Long.MIN_VALUE;

    // A new revision must exceed the previous revision of this group, even after
    // removal. One sequence avoids retaining every departed train and text ID.
    private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
    private final SubmittedSurfaces submittedSurfaces = new SubmittedSurfaces(revision::incrementAndGet);
    private final Map<String, GizmoOverlay> activeGizmosByChannel = new ConcurrentHashMap<>();
    private final GroupUploads uploads = new GroupUploads(compiler, revision::incrementAndGet, this::resolveCarriageHostUuid);
    private final Map<String, DynamicTextureSpec> dynamicTextures = new ConcurrentHashMap<>();
    // Adding a new ID cannot invalidate another carriage's already confirmed textures.
    private volatile Map<String, DynamicTextureSpec> retainedPaintTextures = Collections.unmodifiableMap(dynamicTextures);

    public Map<String, DynamicTextureSpec> retainedPaintTextures() {
        return retainedPaintTextures;
    }
    private final Map<String, SpecImageSource> registeredDynamicImages = new ConcurrentHashMap<>();
    private final Set<String> dirtyPaintTextures = ConcurrentHashMap.newKeySet();
    private final Map<String, Viewport3DRequest> viewport3DRequests = new ConcurrentHashMap<>();
    private final PreviewSurfaceCache previewSurfaces = new PreviewSurfaceCache();
    private final WorldCutClusters cutClusters = new WorldCutClusters(compiler, revision::incrementAndGet);
    private volatile long resourceReloadGeneration = 1L;
    private final Map<Long, DeformedMeshSubmission> frameDeformsByGroup = new HashMap<>(64);

    // Render-thread reusable scratch collections (zero per-frame heap allocation / zero Long boxing)
    private final LongOpenHashSet frameLiveGroups =
            new LongOpenHashSet(128);
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap batchIndexScratch =
            new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap(64);
    private final LongOpenHashSet frameLitOwnerGroups =
            new LongOpenHashSet(32);
    private final Map<Long, List<OpeningCutoutSubmission>> frameOpeningsByGroup = new HashMap<>(16);
    private final List<List<OpeningCutoutSubmission>> frameOpeningListPool = new ArrayList<>(16);
    private final List<String> dirtyTexScratch = new ArrayList<>(16);
    private final List<CeilingLampEntry> pendingCeilingLights = new ArrayList<>(32);
    private final IdentityHashMap<LightSubmission, CachedLightConv> cachedLightConvs = new IdentityHashMap<>(128);
    private final Object ceilingLightLock = new Object();
    // An unchanged source can reuse all converted poses, styles and lights.
    private final Map<String, CachedSourceOutput> cachedSourceOutputs = new HashMap<>(8);
    private final Set<String> pendingRemoveCachedSources = ConcurrentHashMap.newKeySet();

    private record SourceVersion(long scene, long models, boolean basic, boolean skipLights,
                                 InstancedCarriageBodyPartsProvider provider) {
        boolean sameResources(SourceVersion other) {
            return other != null && scene == other.scene && models == other.models;
        }
    }

    private static final class CachedSourceOutput {
        RenderSubmission lastSub;
        SourceVersion version;
        final SourcePoseCache poses = new SourcePoseCache();
        Map<Long, CarriageDeform> carriageDeforms = Map.of();
        final ArrayList<LightState> lights = new ArrayList<>(16);
        final ArrayList<CeilingLampEntry> ceilingLights = new ArrayList<>(16);

        boolean advanceTrain(RenderSubmission sub) {
            if (!sub.sourceId().startsWith(ConsistVisualOrchestrator.SOURCE_CONSIST_PREFIX)
                    || !sub.removedGroupIds().isEmpty() || !lastSub.openings().equals(sub.openings())
                    || (!version.skipLights && !lastSub.lights().equals(sub.lights()))
                    || !sameDeformLayout(sub)) return false;
            if (!poses.advance(lastSub.groups(), sub.groups())) return false;
            for (int i = 0; i < sub.deformedMeshes().size(); i++) {
                var mesh = sub.deformedMeshes().get(i);
                var track = carriageDeforms.get(mesh.groupId());
                if (track != null && track.from() != null) {
                    carriageDeforms.put(mesh.groupId(), CarriageDeform.moving(track.model(), mesh, track));
                }
            }
            lastSub = sub;
            return true;
        }

        // Entering or leaving a deform stream changes the uploaded base mesh. Stable
        // streams need new endpoints only, never a rebuild of all neighbouring groups.
        private boolean sameDeformLayout(RenderSubmission sub) {
            var next = sub.deformedMeshes();
            var prior = lastSub.deformedMeshes();
            if (next.size() != prior.size()) return false;
            if (next.isEmpty()) return true;
            boolean moving = hasMovingBody(sub);
            for (int i = 0; i < next.size(); i++) {
                var a = prior.get(i);
                var b = next.get(i);
                if (a.groupId() != b.groupId() || a.vertices().size() != b.vertices().size()
                        || a.normals().size() != b.normals().size()) return false;
                var track = carriageDeforms.get(b.groupId());
                boolean streaming = track != null && track.from() != null;
                if (streaming) {
                    if (!moving || b.poseRevision() == 1L) return false;
                } else if (a.poseRevision() != b.poseRevision()) return false;
            }
            return true;
        }
    }

    private record CachedLightConv(LightState state, CeilingLampEntry ceilingEntry) {}

    private record CeilingLampEntry(long attachId, LightState source) {}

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
            // An unresolved content-addressed sticker first binds transparent pixels.
            // Its eventual still image needs the same filtering as a warm cache hit.
            if (immutableDecal == null || spec.revision() != Long.MIN_VALUE) publishCount++;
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

    /** Read only the submitted hull and its cut shell. No reverse lookup of merged block ownership. */
    public void visitCarriageHull(UUID id, java.util.function.Consumer<dev.hexie.renderer.mc.RendererBackend.Section> sink) {
        if (ClientRenderState.demo == null) return;
        var snapshot = ClientRenderState.engine().snapshot();
        if (snapshot == null) return;
        long body = willow.train.hexie.animation.graph.ActionGroupId.forMovingPart(id, "body");
        var hull = snapshot.sections().get(body);
        if (hull != null) sink.accept(hull);
        var cut = snapshot.sections().get(GroupUploads.cutId(body));
        if (cut != null) sink.accept(cut);
        var panels = snapshot.sections().get(willow.train.hexie.animation.graph.ActionGroupId.forMovingPart(id, "stickered_paint"));
        if (panels != null) sink.accept(panels);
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

    public void onWorldBlockChangedForCutClusters(BlockPos pos) {
        if (pos != null) cutClusters.blockChanged(pos);
    }

    public void onWorldChunkChangedForCutClusters(long chunk) {
        cutClusters.chunkChanged(chunk);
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

    /** Runs after the carbody poses are known, before presentation. Optional integrations
     * can attach local geometry without sampling a second, independently interpolated pose. */
    @FunctionalInterface
    public interface CarriagePartCollector {
        void collect(HexieRenderEngine engine, float partialTick, java.util.function.LongPredicate hasPose,
                     List<GroupPose> poses);
    }

    private static volatile CarriagePartCollector externalCarriageParts;

    public static void setExternalCarriageParts(CarriagePartCollector parts) {
        externalCarriageParts = parts;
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
    @FunctionalInterface
    public interface InstancedCarriageBodyPartsProvider {
        NeoForgeModelMeshCompiler.CompiledCarriageBody resolve(
                long bodyGroupId, long structureRevision, BlockPos assembledAnchorPos,
                NeoForgeModelMeshCompiler.BodyInstanceSink instances, List<OpeningCutoutSubmission> openings);
    }

    private volatile InstancedCarriageBodyPartsProvider carriageBodyPartsProvider;
    private volatile java.util.function.Function<Long, UUID> carriageUuidResolver;

    public void registerFrameCollector(FrameCollector collector) {
        if (collector != null && !frameCollectors.contains(collector)) {
            frameCollectors.add(collector);
        }
    }

    public void setCarriageLightCollector(CarriageLightCollector collector) {
        this.carriageLightCollector = collector;
    }

    public void setCarriageBodyPartsProvider(CarriageBodyPartsProvider provider) {
        this.carriageBodyPartsProvider = provider == null ? null : (group, rev, pos, instances, openings) ->
                provider.resolve(group, rev, pos);
    }

    public void setInstancedCarriageBodyPartsProvider(InstancedCarriageBodyPartsProvider provider) {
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
        uploads.clear(ClientRenderState.demo == null ? null : ClientRenderState.engine(), true);
        cachedSourceOutputs.clear();
        clearPreviewSurfaces();
        EndFaceDeformEmitter.clearDeformCache();
        dirtyPaintTextures.addAll(dynamicTextures.keySet());
        for (SpecImageSource src : registeredDynamicImages.values()) {
            src.registeredClearGen = Long.MIN_VALUE;
        }
        resourceReloadGeneration++;
        var vsMgr = HexieClient.vectorSurfaces();
        if (vsMgr != null) {
            vsMgr.invalidateUploaded();
        }
    }

    @Override
    public void accept(RenderSubmission submission) {
        if (submission == null) return;
        latestSubmission = submission;
        trackSource(submission);
        for (var mesh : submission.proceduralMeshes()) compiler.registerProceduralMesh(mesh);
        for (var texture : submission.dynamicTextures()) acceptTexture(texture);

        var manager = HexieClient.vectorSurfaces();
        if (manager != null) {
            submittedSurfaces.replace(submission.sourceId(), submission.vectorTextSurfaces(), manager,
                    ClientRenderState.demo != null ? ClientRenderState.engine() : null);
        }
        for (var request : submission.viewport3DRequests()) viewport3DRequests.put(request.requestId(), request);
        for (var gizmo : submission.gizmoOverlays()) acceptGizmo(toGizmoOverlay(gizmo));
        if (!submission.openings().isEmpty()) {
            cutClusters.submit(HexieClient.cutoutController(), submission.openings(), Set.of(), false);
        }
        for (long removed : submission.removedGroupIds()) onGroupRemoved(removed);
    }

    private void trackSource(RenderSubmission submission) {
        String srcId = submission.sourceId();
        boolean isEmptyDynamic = submission.groups().isEmpty()
                && submission.lights().isEmpty()
                && submission.vectorTextSurfaces().isEmpty()
                && submission.gizmoOverlays().isEmpty()
                && submission.openings().isEmpty()
                && submission.deformedMeshes().isEmpty();
        RenderSubmission previous;
        if (isEmptyDynamic) {
            previous = submissionsBySource.remove(srcId);
            pendingRemoveCachedSources.add(srcId);
        } else {
            pendingRemoveCachedSources.remove(srcId);
            previous = submissionsBySource.put(srcId, submission);
        }
        if (previous != null) compiler.trackRemovedProjections(previous, submission);
    }

    private void acceptTexture(DynamicTextureSpec texture) {
        String id = texture.textureId();
        DynamicTextureSpec previous = dynamicTextures.get(id);
        if (previous != null && previous.revision() == texture.revision()) return;
        dynamicTextures.put(id, texture);
        if (previous != null && id.startsWith("paint:")) {
            retainedPaintTextures = Collections.unmodifiableMap(dynamicTextures);
        }
        dirtyPaintTextures.add(id);
    }

    private void acceptGizmo(GizmoOverlay overlay) {
        if (overlay.primitives().isEmpty()) activeGizmosByChannel.remove(overlay.channelId());
        else activeGizmosByChannel.put(overlay.channelId(), overlay);
        if (ClientRenderState.demo != null) ClientRenderState.engine().setGizmoOverlay(overlay);
    }

    @Override
    public void onGroupRemoved(long groupId) {
        uploads.remove(ClientRenderState.demo == null ? null : ClientRenderState.engine(), groupId);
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
        previewSurfaces.remove(surfaceId);
    }

    public void clearPreviewSurfaces() {
        previewSurfaces.clear();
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
        EndFaceDeformEmitter.clearDeformCache();

        cutClusters.clear(engine);
        uploads.clear(engine, false);
        cachedLightConvs.clear();

        synchronized (ceilingLightLock) {
            pendingCeilingLights.clear();
        }

        latestSubmission = null;
        submissionsBySource.clear();
        cachedSourceOutputs.clear();
        pendingRemoveCachedSources.clear();
        submittedSurfaces.clear();
        compiler.clearSessionProceduralMeshes(engine != null ? engine::unregisterModel : key -> {});
        activeGizmosByChannel.clear();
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
        cutClusters.submit(HexieClient.cutoutController(), openings, externallyRenderedCuts, true);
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
        compiler.prepareBlockShadows(activeTier == RenderSettings.Tier.FULL && !engine.settings().isDisabled());
        for (int i = 0, n = frameCollectors.size(); i < n; i++) {
            frameCollectors.get(i).onRenderFrame(frameId, partialTick);
        }
        long clearGen = engine.clearGeneration();
        if (clearGen != lastEngineClearGen) resetUploads(engine, clearGen);
        flushPendingTextures(engine);
        discardRemovedSources();
        var changed = uploads.invalidateParts(engine);
        if (!changed.isEmpty()) {
            for (var cache : cachedSourceOutputs.values()) {
                if (cache.poses.intersects(changed)) cache.lastSub = null;
            }
        }

        boolean basic = activeTier == RenderSettings.Tier.BASIC;
        boolean skipLights = activeTier == RenderSettings.Tier.IRIS || (!basic && engine.settings().isDisabled());
        var version = new SourceVersion(clearGen, modelGeneration(), basic, skipLights, carriageBodyPartsProvider);
        new SourceFrame(engine, version, partialTick, outPoses, outDeforms, outLights).collect();

        // All source replacements and removals have been applied, including shared train parts.
        if ((frameId & 15L) == 0L) compiler.retireUnusedMeshes(submissionsBySource.values(), engine::unregisterModel);
        syncWorldCutClusters(engine, outPoses, frameLiveGroups, clearGen);
        var parts = externalCarriageParts;
        if (parts != null) parts.collect(engine, partialTick, frameLiveGroups::contains, outPoses);
        var surfaces = HexieClient.vectorSurfaces();
        if (surfaces != null) surfaces.sync(engine, outPoses, frameLiveGroups);
    }

    private long modelGeneration() {
        return compiler.modelGeneration() ^ (resourceReloadGeneration * 0x9E3779B97F4A7C15L);
    }

    private void resetUploads(HexieRenderEngine engine, long clearGen) {
        lastEngineClearGen = clearGen;
        uploads.clear(engine, true);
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

    private void discardRemovedSources() {
        if (pendingRemoveCachedSources.isEmpty()) return;
        var pending = pendingRemoveCachedSources.iterator();
        while (pending.hasNext()) {
            String id = pending.next();
            pending.remove();
            if (!submissionsBySource.containsKey(id)) cachedSourceOutputs.remove(id);
        }
    }

    private static boolean hasMovingBody(RenderSubmission sub) {
        for (int i = 0; i < sub.groups().size(); i++) {
            var group = sub.groups().get(i);
            if (group.kind() == ActionGroupFrame.GroupKind.CARRIAGE_BODY && group.previousMotionPose().isPresent()) {
                return true;
            }
        }
        return false;
    }

    /** Merges all active sources. Only the first owner of a group may draw it. */
    private final class SourceFrame {
        private final HexieRenderEngine engine;
        private final SourceVersion version;
        private final float partialTick;
        private final List<GroupPose> outPoses;
        private final List<ProceduralDeform> outDeforms;
        private final List<LightState> outLights;
        private int claimedUploads;

        SourceFrame(HexieRenderEngine engine, SourceVersion version, float partialTick,
                    List<GroupPose> outPoses, List<ProceduralDeform> outDeforms, List<LightState> outLights) {
            this.engine = engine;
            this.version = version;
            this.partialTick = partialTick;
            this.outPoses = outPoses;
            this.outDeforms = outDeforms;
            this.outLights = outLights;
        }

        void collect() {
            frameLiveGroups.clear();
            frameLitOwnerGroups.clear();
            synchronized (ceilingLightLock) {
                pendingCeilingLights.clear();
            }
            if (!submissionsBySource.isEmpty()) {
                if (version.basic && Minecraft.getInstance() != null && Minecraft.getInstance().level != null) {
                    collectLitGroups();
                }
                collectSources();
            }
            SceneTxnQueue.forEachPoseBatch(this::standalone);
            if (claimedUploads < uploads.ids().size()) {
                var gone = uploads.evictAbsent(engine, frameLiveGroups);
                cachedSourceOutputs.values().removeIf(cache -> cache.poses.intersects(gone));
            }
        }

        private void collectLitGroups() {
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

        private void collectSources() {
            try (var batch = engine.new StructureBatch()) {
                for (RenderSubmission sub : submissionsBySource.values()) {
                    if (sub == null) continue;
                    var cache = cachedSourceOutputs.computeIfAbsent(sub.sourceId(), key -> new CachedSourceOutput());
                    if (!reuse(cache, sub)) rebuild(batch, sub, cache);
                    append(sub.sourceId(), cache);
                }
            } catch (RuntimeException | Error failure) {
                // A queued cut may have failed after its source was marked current.
                // On a retry, never treat unfinished groups as uploaded.
                lastEngineClearGen = Long.MIN_VALUE;
                throw failure;
            }
        }

        private boolean reuse(CachedSourceOutput cache, RenderSubmission sub) {
            if (cache.lastSub == null || !version.equals(cache.version)) return false;
            // A new static or animated source already needs a rebuild. Do not claim
            // every old group and then undo those claims before processing it.
            if (cache.lastSub != sub && !cache.advanceTrain(sub)) return false;
            return cache.poses.tryClaim(frameLiveGroups, uploads.ids());
        }

        private void append(String sourceId, CachedSourceOutput cache) {
            claimedUploads += cache.poses.size();
            cache.poses.appendTo(outPoses, SceneTxnQueue.poseBatchFor(sourceId), frameLitOwnerGroups, batchIndexScratch);
            if (!cache.carriageDeforms.isEmpty()) appendCarriageDeforms(cache.carriageDeforms, partialTick, outDeforms);
            if (!cache.lights.isEmpty()) outLights.addAll(cache.lights);
            if (!cache.ceilingLights.isEmpty()) {
                synchronized (ceilingLightLock) {
                    pendingCeilingLights.addAll(cache.ceilingLights);
                }
            }
        }

        private void standalone(PoseBatch batch) {
            if (submissionsBySource.containsKey(batch.sourceId())) return;
            long[] ids = batch.nodeIds();
            long[] parents = batch.parentIds();
            for (int i = 0, n = batch.count(); i < n; i++) {
                long gid = ids[i];
                if (!frameLiveGroups.add(gid)) continue;
                if (uploads.ids().contains(gid)) claimedUploads++;
                long pid = parents[i] == ActionGroupFrame.ROOT_PARENT ? GroupPose.ROOT : parents[i];
                outPoses.add(new GroupPose(gid, pid, SourcePoseCache.poseFromBatch(batch, i), Optional.empty(), InstanceStyle.DEFAULT));
            }
        }

        private void rebuild(HexieRenderEngine.StructureBatch batch, RenderSubmission sub, CachedSourceOutput cache) {
            String sourceId = sub.sourceId();
            boolean isPreviewSource = RenderSubmission.SOURCE_PREVIEW.equals(sourceId);
            boolean complete = true;
            boolean sameSubmission = cache.lastSub == sub;
            cache.lastSub = null;
            cache.poses.clear();
            cache.lights.clear();
            cache.ceilingLights.clear();

            var deforms = sub.deformedMeshes();
            // Plot roots and shells also use CARRIAGE_BODY to inherit a moving pose.
            // Only consist sources have a network body that can arrive later.
            boolean consist = sourceId.startsWith(ConsistVisualOrchestrator.SOURCE_CONSIST_PREFIX)
                    || RenderSubmission.SOURCE_CONSIST.equals(sourceId);
            var bodyProvider = consist ? version.provider : null;
            boolean train = consist && !deforms.isEmpty();
            boolean moving = train && hasMovingBody(sub);
            Map<Long, CarriageDeform> prior = train && version.sameResources(cache.version)
                    ? cache.carriageDeforms : Map.of();
            Map<Long, CarriageDeform> next = train ? new HashMap<>(deforms.size() * 2) : Map.of();
            try {
                indexOpenings(sub.openings());
                for (var deform : deforms) frameDeformsByGroup.put(deform.groupId(), deform);
                List<ActionGroupFrame> groups = sub.groups();
                for (int i = 0; i < groups.size(); i++) {
                    var group = groups.get(i);
                    long gid = group.groupId();
                    if (!frameLiveGroups.add(gid)) {
                        complete = false;
                        continue;
                    }
                    List<OpeningCutoutSubmission> openings = frameOpeningsByGroup.isEmpty()
                            ? List.of() : frameOpeningsByGroup.getOrDefault(gid, List.of());
                    var deformation = deforms.isEmpty() ? null : frameDeformsByGroup.get(gid);
                    boolean fixed = group.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD
                            && group.isRoot() && !isPreviewSource && openings.isEmpty();

                    // Moving coupled ends keep their mesh and stream the new positions and normals.
                    CarriageDeform track = null;
                    if (train && deformation != null && deformation.poseRevision() != 1L
                            && group.parts().size() == 1 && openings.isEmpty() && !group.isRoot()) {
                        var previous = prior.get(gid);
                        String model = group.parts().getFirst().geometryId();
                        track = previous != null && sameSubmission ? previous
                                : CarriageDeform.moving(model, deformation, moving ? previous : null);
                    }
                    boolean streaming = track != null && track.from() != null;
                    var uploaded = uploads.ensure(engine, batch, group, openings, streaming ? null : deformation,
                            fixed, bodyProvider);
                    if (track != null && uploaded.triangles() == deformation.triangleCount()) {
                        next.put(gid, track);
                    }
                    if (!uploaded.append(cache.poses, group, frameLiveGroups, version.basic)) complete = false;
                }
            } finally {
                if (!deforms.isEmpty()) frameDeformsByGroup.clear();
                if (!frameOpeningsByGroup.isEmpty()) releaseFrameOpeningLists();
            }

            if (!version.skipLights) cacheLights(sub.lights(), cache, version.basic);
            cache.carriageDeforms = next;
            cache.version = version;
            if (complete) cache.lastSub = sub;
        }
    }

    private void indexOpenings(List<OpeningCutoutSubmission> openings) {
        for (var opening : openings) {
            if (opening.ownerGroupId() == 0L) continue;
            var bucket = frameOpeningsByGroup.computeIfAbsent(opening.ownerGroupId(), id -> {
                int index = frameOpeningsByGroup.size();
                if (index == frameOpeningListPool.size()) frameOpeningListPool.add(new ArrayList<>(2));
                return frameOpeningListPool.get(index);
            });
            bucket.add(opening);
        }
    }

    private void cacheLights(List<LightSubmission> lights, CachedSourceOutput cache, boolean vanillaBasicTier) {
        if (lights.isEmpty()) return;
        if (cachedLightConvs.size() > 2048) cachedLightConvs.clear();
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
            if (conv.ceilingEntry != null) cache.ceilingLights.add(conv.ceilingEntry);
            if (conv.ceilingEntry == null || vanillaBasicTier) cache.lights.add(conv.state);
        }
    }

    private void releaseFrameOpeningLists() {
        for (List<OpeningCutoutSubmission> list : frameOpeningsByGroup.values()) {
            list.clear();
        }
        frameOpeningsByGroup.clear();
    }

    private void syncWorldCutClusters(HexieRenderEngine engine, List<GroupPose> outPoses,
                                      LongOpenHashSet liveGroups, long clearGen) {
        Minecraft mc = Minecraft.getInstance();
        cutClusters.sync(HexieClient.cutoutController(), mc == null ? null : mc.level, engine, clearGen,
                modelGeneration(), outPoses, liveGroups);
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
                CompiledMesh mesh = inlineMeshMap.get(pr.geometryId());
                if (mesh == null) mesh = compiler.resolvePartMesh(pr.geometryId(), pr.materialId());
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
        for (VectorTextSurface surf : req.inlineSurfaces()) {
            PreviewSurfaceCache.Surface cached = previewSurfaces.resolve(surf, engine);
            if (!cached.mesh().isEmpty()) {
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
                InstanceStyle baseSt = surf.emissive()
                        ? new InstanceStyle(0xFFFFFFFF, 0f, 0f, 1f, 1f, 1.0f) : InstanceStyle.DEFAULT;
                InstanceStyle st = parentStyle.compose(baseSt);
                parts.add(new ViewportScene.Part(cached.imageId(), cached.mesh(), toPose(surfPose), st,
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

    static VectorSurfaceSpec toVectorSurfaceSpec(VectorTextSurface s, long effectiveRevision) {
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
        // A surface has its own stable group. Mounted signs and LCDs attach to their owner.
        long surfaceGroupId = RenderKeys.surfaceGroup(s.surfaceId());
        long attachParentId = (s.ownerGroupId() != 0L && s.ownerGroupId() != ActionGroupFrame.ROOT_PARENT)
                ? s.ownerGroupId()
                : GroupPose.ROOT;
        return new VectorSurfaceSpec(
                s.surfaceId(), surfaceGroupId, attachParentId, effectiveRevision, toPose(s.localPose()),
                s.physicalWidthMeters(), s.physicalHeightMeters(), s.canvasWidthPx(), s.canvasHeightPx(),
                s.backgroundArgb(), s.doubleSided(), s.emissive(), s.opaque(),
                runs, rects, lines, images, quads, depthProfile, s.dynamicSurface());
    }

    private static GizmoOverlay toGizmoOverlay(GizmoOverlaySubmission sub) {
        long parent = sub.ownerGroupId() == 0 ? GroupPose.ROOT : sub.ownerGroupId();
        Pose pose = toPose(sub.framePose());
        // Fold a storage origin into the existing conversion, before the parent rotation uses floats.
        Vec offset = parent != GroupPose.ROOT && pose.isLinearIdentity() ? pose.translation() : null;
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
                    overlayPoint(p.minOrStart(), offset),
                    overlayPoint(p.maxOrEnd(), offset),
                    toVec(p.normalOrAxis()),
                    p.argbColor(),
                    p.lineWidth(),
                    p.depthTest()));
        }
        return new GizmoOverlay(sub.channelId(), offset == null ? pose : Pose.IDENTITY, prims, true, parent);
    }

    private static Vec overlayPoint(willow.train.hexie.base.spatial.model.Vec p, Vec offset) {
        return offset == null ? toVec(p) : new Vec(p.x() + offset.x(), p.y() + offset.y(), p.z() + offset.z());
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
