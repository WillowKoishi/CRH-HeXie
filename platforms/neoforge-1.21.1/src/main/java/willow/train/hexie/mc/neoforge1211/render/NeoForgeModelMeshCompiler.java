package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.neoforge.BlockModelLayers;
import dev.hexie.renderer.neoforge.OpeningCutoutController;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import dev.hexie.renderer.parse.MeshDiskCache;
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.part.DoorRenderEmitter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.custom.sticker.DecalProjection;
import willow.train.hexie.mc.neoforge1211.running.BogeyTopModel;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;

/**
 * Pure MC 1.21.1 model compiler converting Minecraft {@link BakedModel}s (standard JSON, NeoForge OBJ,
 * standalone partial models, and world block clusters) into {@link CompiledMesh} instances for the
 * standalone renderer ({@code HexieRenderEngine}).
 *
 * <p>All non-uniform scale, mirror, per-instance tint, UV rect, and emissive transforms are executed
 * natively on the GPU inside {@code dev.hexie.renderer.*} — zero CPU variant baking occurs here.
 */
public final class NeoForgeModelMeshCompiler implements PartTriangleSource {
    private static final double MIN_SHADOW_AREA2 = 2.5e-4;
    private static final int MAX_SHADOW_TRIS_PER_STATE = 128;

    @FunctionalInterface
    public interface CustomBlockCompiler {
        /** Coordinates in the returned mesh are relative to the block. */
        CompiledMesh tryCompile(BlockAndTintGetter region, BlockPos pos, BlockState state, RenderType renderType);
    }

    private static final int[] EMPTY_INT_ARRAY = new int[0];
    private static final Direction[] SIDES = Direction.values();
    private static final Class<?> BASE_GET_MODEL_DATA_DECLARING_CLASS = resolveBaseGetModelDataDeclaringClass();

    private static Class<?> resolveBaseGetModelDataDeclaringClass() {
        try {
            return BakedModel.class.getMethod(
                    "getModelData",
                    BlockAndTintGetter.class,
                    BlockPos.class,
                    BlockState.class,
                    ModelData.class).getDeclaringClass();
        } catch (NoSuchMethodException e) {
            return BakedModel.class;
        }
    }

    public record CompiledCarriageBody(
            CompiledMesh bodyMesh,
            String bodyModelKey) {}

    // Repeated carriage shells share immutable group-local model references, never world poses.
    // Deferred cells still go through the regular biome, neighbor and mod hooks.
    private record Placement(Cell deferred, StructureRevision.ModelRef model, CompiledMesh mesh) {
        Placement(Cell cell) {
            this(cell, null, null);
        }
    }

    private static final class LayoutPlan {
        WeakReference<Map<Cell, BlockStateData>> source;
        final List<Placement> order;
        final BodyFingerprint fixed = new BodyFingerprint();

        LayoutPlan(Map<Cell, BlockStateData> cells) {
            source = new WeakReference<>(cells);
            order = new ArrayList<>(cells.size());
        }

        boolean matches(Map<Cell, BlockStateData> cells) {
            if (source.refersTo(cells)) return true;
            var previous = source.get();
            if (previous == null || previous.size() != cells.size()) return false;
            // Preserve the exact order of translucent parts even across equal, colliding maps.
            var before = previous.entrySet().iterator();
            for (var next : cells.entrySet()) if (!next.equals(before.next())) return false;
            // A matching train can outlive the one that first populated the plan.
            source = new WeakReference<>(cells);
            return true;
        }
    }

    private final List<LayoutPlan> layouts = new ArrayList<>();
    private record SpecialCarriageCell(BlockPos pos, BlockStateData raw, BlockState state) {}
    private record CarriageState(BlockState state, boolean dynamic, String key, CompiledMesh resident,
                                 JoinedPanel panel) implements CarriageModelView.Neighbor {}

    // The mesh and its revision must become visible together to pick, preview and render callers.
    private record ExplicitMesh(CompiledMesh mesh, Long revision, long generation, boolean session) {
        boolean matches(long expected, long models) {
            return revision != null && revision == expected && generation == models;
        }
    }

    private final Map<String, ExplicitMesh> explicitMeshes = new ConcurrentHashMap<>();
    private final Set<String> retirementCandidates = ConcurrentHashMap.newKeySet();
    private static final String[] MODEL_LAYERS = {"", "|layer=cutout", "|layer=solid", "|layer=translucent"};
    private final Set<String> replacedParts = new HashSet<>();
    private final Map<String, CompiledMesh> resolvedModelCache = new ConcurrentHashMap<>();
    private final Map<String, List<PartTriangleSource.TriangleVertex>> partTriangleCache = new ConcurrentHashMap<>();
    private final Map<String, PartTriangleSource.Surface> pickSurfaces = new ConcurrentHashMap<>();

    @Override
    public PartTriangleSource.Surface surface(String modelId, String materialId) {
        String key = resolvedCacheKey(modelId, materialId);
        var surface = pickSurfaces.get(key);
        if (surface != null) return surface;
        var vertices = trianglesFor(modelId, materialId);
        if (vertices.isEmpty()) return null;
        return pickSurfaces.computeIfAbsent(key, k -> new PartTriangleSource.Surface(vertices));
    }

    private void invalidatePart(String key) {
        partTriangleCache.remove(key);
        pickSurfaces.remove(key);
    }
    private final Map<String, BlockState> keyedBlockStates = new ConcurrentHashMap<>();
    // Only plain, untinted models without culled faces are invariant under carriage placement.
    private final Set<BlockState> instancedStates = ConcurrentHashMap.newKeySet();
    private final Map<BlockState, CompiledMesh> blockStateMeshCache = new ConcurrentHashMap<>();
    private final Map<BlockState, WindowModelParts.Pair> windowParts = new ConcurrentHashMap<>();
    private final Map<BlockState, int[]> blockStateTintIndicesCache = new ConcurrentHashMap<>();
    private final Map<BlockState, String> canonicalBlockStateKeyCache = new ConcurrentHashMap<>();
    /** Global geometry+UV+material content-hash deduplication across ALL blocks/states/models. */
    private final Map<MeshDiskCache.MeshKey, CompiledMesh> canonicalMeshByContent = new ConcurrentHashMap<>(1024);
    private final Map<CompiledMesh, String> canonicalModelKeyByMesh = Collections.synchronizedMap(new IdentityHashMap<>(1024));
    private final Map<Long, CompiledMesh> compiledByBlockFp = new ConcurrentHashMap<>(1024);
    private final Map<Class<?>, Boolean> modelOverridesModelDataCache = new ConcurrentHashMap<>();
    // Mutate owner counts only under the compiler lock. A bake can read the immutable mesh concurrently.
    private static final class SharedBatch {
        final String key;
        final CompiledMesh mesh;
        int owners;

        SharedBatch(String key, CompiledMesh mesh) {
            this.key = key;
            this.mesh = mesh;
        }
    }

    private final Map<String, SharedBatch> sharedCarriageBatchCache = new ConcurrentHashMap<>();
    private final Map<Long, SharedBatch> carriageKeys = new HashMap<>();
    private static final int MAX_DEPARTED_FACES = 65_536;
    private static final long RETURN_GRACE_NS = 12_000_000_000L;
    private record Departed(SoftReference<CompiledMesh> mesh, long time) {}
    private final java.util.LinkedHashMap<String, Departed> departed = new java.util.LinkedHashMap<>();
    private volatile Map<CompiledMesh, JoinedPanel> panelModels = Map.of();
    private final Set<JoinedPanel> activePanels = Collections.newSetFromMap(new IdentityHashMap<>());
    private final LinkedHashSet<BlockState> pendingShadows = new LinkedHashSet<>();
    private boolean prepareShadows;
    private final Map<BlockState, List<CompiledMesh.Tri>> opaqueShadowCache = new ConcurrentHashMap<>();
    private final Map<BlockState, Double> ceilingEmitterCache = new ConcurrentHashMap<>();
    private final Map<Block, Boolean> hexieBlockCache = new ConcurrentHashMap<>();
    private final Set<Block> staticShellBlocks = ConcurrentHashMap.newKeySet();
    private final Set<BlockState> staticShellOwnerStates = ConcurrentHashMap.newKeySet();
    private final Map<BlockState, double[]> staticShellBoundsCache = new ConcurrentHashMap<>();
    private final Set<ResourceLocation> standaloneModelsToBake = ConcurrentHashMap.newKeySet();
    private final List<CustomBlockCompiler> customBlockCompilers = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final AtomicLong modelGeneration = new AtomicLong(1L);
    final BlockStates blockStates = new BlockStates();
    // One table per model bake. Background readers can finish on a retired
    // table without republishing old geometry after resource reload.
    private volatile ConcurrentHashMap<BlockStateData, CarriageState> carriageStates = new ConcurrentHashMap<>(256);

    public NeoForgeModelMeshCompiler() {
        registerAllRequiredModels(BogeyRenderEmitter.allRequiredModelPaths());
        registerAllRequiredModels(DoorRenderEmitter.allRequiredModelPaths());
        registerAllRequiredModels(CouplerRenderEmitter.allRequiredModelPaths());
        registerAllRequiredModels(DrivingConsoleVisualEmitter.allRequiredModelPaths());
    }

    private void registerAllRequiredModels(List<String> modelPaths) {
        for (String path : modelPaths) {
            ResourceLocation loc = ResourceLocation.tryParse(path);
            if (loc != null) standaloneModelsToBake.add(loc);
        }
    }

    public void registerCustomBlockCompiler(CustomBlockCompiler compiler) {
        if (compiler != null) customBlockCompilers.add(compiler);
    }

    public void registerStandaloneModel(ResourceLocation modelLocation) {
        if (modelLocation != null) {
            standaloneModelsToBake.add(modelLocation);
        }
    }

    public Set<ResourceLocation> standaloneModels() {
        return Set.copyOf(standaloneModelsToBake);
    }

    public void registerExplicitMesh(String geometryId, CompiledMesh mesh) {
        if (geometryId == null || geometryId.isBlank()) return;
        publish(geometryId, mesh, null, false);
    }

    private void publish(String id, CompiledMesh mesh, Long revision, boolean session) {
        ExplicitMesh old;
        if (mesh == null || mesh.isEmpty()) {
            old = explicitMeshes.remove(id);
        } else {
            old = explicitMeshes.put(id, new ExplicitMesh(mesh, revision, modelGeneration(), session));
            if (old != null && old.mesh == mesh) return;
            IndexedLodMesh.prewarmAsync(mesh);
        }
        if (id.startsWith("hexie:wb_") && id.contains("~pending")) {
            if (mesh == null || mesh.isEmpty()) retirementCandidates.remove(id);
            else retirementCandidates.add(id);
        }
        // Initial registration needs no scene walk unless this name was previously resolved (even to EMPTY).
        boolean replaced = invalidateLayers(id, null) || old != null;
        if (replaced) {
            synchronized (replacedParts) {
                replacedParts.add(id);
            }
        }
    }

    private boolean invalidateLayers(String id, java.util.function.Consumer<String> unregister) {
        boolean known = false;
        for (String suffix : MODEL_LAYERS) {
            String key = suffix.isEmpty() ? id : id + suffix;
            known |= resolvedModelCache.remove(key) != null;
            invalidatePart(key);
            if (unregister != null) unregister.accept(key);
        }
        return known;
    }

    Set<String> takeReplacedParts(java.util.function.Consumer<String> unregister) {
        Set<String> changed;
        synchronized (replacedParts) {
            if (replacedParts.isEmpty()) return Set.of();
            changed = Set.copyOf(replacedParts);
            replacedParts.clear();
        }
        for (String id : changed) {
            for (String suffix : MODEL_LAYERS) unregister.accept(id + suffix);
        }
        return changed;
    }

    private static boolean isPersistableProceduralGeomId(String gid) {
        return gid != null && !gid.contains("~pending") && (gid.startsWith("hexie:fpp_cfg:")
                || gid.startsWith("hexie:fpr_cfg:")
                || gid.startsWith("hexie:fpo_cfg:")
                || gid.startsWith("hexie:wb_cfg:")
                || gid.startsWith("hexie:wb_st:")
                || gid.startsWith("hexie:wb_dr:")
                || gid.startsWith("hexie:wb_cp:")
                || gid.equals("hexie:electric_fence_door_leaf_model"));
    }

    /**
     * Checks in-memory explicit meshes and the persistent {@link MeshDiskCache} for a
     * content-addressed procedural mesh (FreePaint sections/batches/cells, ModelWorkbench scenes).
     * When found, restores the already-canonicalized {@link CompiledMesh} directly into memory so
     * {@code :core} can skip rebuilding {@link ProceduralMeshSpec} triangles completely.
     */
    public boolean tryRestoreProceduralFromCache(String geometryId, long revision) {
        if (geometryId == null || geometryId.isBlank()) return false;
        ExplicitMesh entry = explicitMeshes.get(geometryId);
        if (entry != null && entry.matches(revision, modelGeneration())) return true;
        if (!isPersistableProceduralGeomId(geometryId)) return false;
        long[] key = MeshDiskCache.compiledKeyHash(geometryId, revision);
        CompiledMesh restored = MeshDiskCache.loadCompiled(key[0], key[1]);
        if (restored == null || restored.isEmpty()) return false;
        publish(geometryId, restored, revision, false);
        return true;
    }

    /** Reuse a matching published instance. Only content-addressed IDs can be restored across sessions. */
    public CompiledMesh registerProceduralMesh(ProceduralMeshSpec spec) {
        if (spec == null || spec.geometryId() == null || spec.geometryId().isBlank()) return CompiledMesh.EMPTY;
        String gid = spec.geometryId();
        if (!retirementCandidates.isEmpty() && transientAttachment(gid)) retirementCandidates.remove(gid);
        boolean cacheable = canCacheIndexedGeometry(spec);
        long rev = spec.revision();
        ExplicitMesh entry = explicitMeshes.get(gid);
        if (entry != null && entry.matches(rev, modelGeneration()) && entry.mesh.diskCacheable() == cacheable) {
            return entry.mesh;
        }
        boolean persistable = cacheable && isPersistableProceduralGeomId(gid);
        long[] diskKey = persistable ? MeshDiskCache.compiledKeyHash(gid, rev) : null;
        CompiledMesh mesh = diskKey != null ? MeshDiskCache.loadCompiled(diskKey[0], diskKey[1]) : null;
        if (mesh == null || mesh.isEmpty()) {
            mesh = fromProceduralMesh(spec);
            if (persistable && !mesh.isEmpty()) {
                mesh = MeshDiskCache.saveCompiledAsync(diskKey[0], diskKey[1], mesh);
            }
        }
        publish(gid, mesh, rev, !persistable);
        return mesh;
    }

    public void invalidateModelCaches() {
        resolvedModelCache.clear();
        partTriangleCache.clear();
        pickSurfaces.clear();
        carriageStates = null;
        panelModels = Map.of();
        instancedStates.clear();
        blockStateMeshCache.clear();
        windowParts.clear();
        blockStateTintIndicesCache.clear();
        canonicalMeshByContent.clear();
        canonicalModelKeyByMesh.clear();
        compiledByBlockFp.clear();
        modelOverridesModelDataCache.clear();
        clearCarriageBatches();
        pendingShadows.clear();
        opaqueShadowCache.clear();
        ceilingEmitterCache.clear();
        staticShellBoundsCache.clear();
        BakedQuadCompiler.clear();
        modelGeneration.incrementAndGet();
    }

    /**
     * Wraps world static vehicle shell blocks (heads, end-faces, and {@code Part16Block} panels/carports/skirts/floors)
     * in {@link StaticShellModel} during {@code ModelEvent.ModifyBakingResult} ({@code EventPriority.LOW}, after
     * {@link SmoothShellNormals}) so MC/Sodium terrain meshing skips them while item/virtual rendering and
     * {@link #prewarmModelCaches} read the original smoothed quads under ONE unified canonical model cache.
     */
    public void wrapStaticShellModels(net.neoforged.neoforge.client.event.ModelEvent.ModifyBakingResult event) {
        Map<ModelResourceLocation, BakedModel> models = event.getModels();
        staticShellBlocks.clear();
        staticShellOwnerStates.clear();
        staticShellBoundsCache.clear();

        int wrappedStates = 0;
        for (Block block : BuiltInRegistries.BLOCK) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) continue;
            if (!isTargetShellBlock(block, id.getPath())) continue;
            staticShellBlocks.add(block);
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (!isTargetShellOwnerState(block, state)) continue;
                ModelResourceLocation mrl = net.minecraft.client.renderer.block.BlockModelShaper.stateToModelLocation(state);
                BakedModel raw = models.get(mrl);
                if (raw == null) continue;
                BakedModel unwrapped = raw instanceof StaticShellModel ssm ? ssm.originalModel() : raw;
                models.put(mrl, new StaticShellModel(unwrapped));
                staticShellOwnerStates.add(state);
                wrappedStates++;
            }
        }
        HexieNeoForgeMod.LOGGER.info(
                "Wrapped {} static shell owner states ({} blocks) for unified HexieRenderEngine routing",
                wrappedStates, staticShellBlocks.size());
    }

    private static boolean isTargetShellBlock(Block block, String path) {
        if (block instanceof willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks.Part16Block) {
            return true;
        }
        return switch (path) {
            case "crh1a_head", "crh2a_head", "crh2a_physical_head", "cr200j_front", "ss7d_head", "df11g_front2", "hxd3d_front",
                 "crh1a_endface", "crh2a_endface", "carriage25g_endface_dc600" -> true;
            default -> false;
        };
    }

    private static boolean isTargetShellOwnerState(Block block, BlockState state) {
        if (state.getRenderShape() != RenderShape.MODEL) {
            return false;
        }
        if (block instanceof willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks.Part16Block) {
            return !state.hasProperty(willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks.Part16Block.PART)
                    || state.getValue(willow.train.hexie.mc.neoforge1211.packs.blocks.Part16Blocks.Part16Block.PART) == 0;
        }
        return true;
    }

    public boolean isShellBlock(Block block) {
        return block != null && staticShellBlocks.contains(block);
    }

    public boolean isShellOwnerState(BlockState state) {
        return state != null && staticShellOwnerStates.contains(state);
    }

    public boolean isCellCoveredByShell(BlockPos root, BlockState state, int cx, int cy, int cz) {
        if (root == null || state == null) return false;
        double[] bounds = shellBounds(state);
        if (bounds == null) return false;
        double x0 = cx - 0.15, y0 = cy - 0.15, z0 = cz - 0.15;
        double x1 = cx + 1.15, y1 = cy + 1.15, z1 = cz + 1.15;
        return root.getX() + bounds[3] >= x0 && root.getX() + bounds[0] <= x1
                && root.getY() + bounds[4] >= y0 && root.getY() + bounds[1] <= y1
                && root.getZ() + bounds[5] >= z0 && root.getZ() + bounds[2] <= z1;
    }

    private double[] shellBounds(BlockState state) {
        double[] cached = staticShellBoundsCache.get(state);
        if (cached != null) return cached;
        CompiledMesh mesh = compileBlockState(state);
        if (mesh == null || mesh.isEmpty()) return null;
        double[] b = computeMeshBounds(mesh);
        staticShellBoundsCache.putIfAbsent(state, b);
        return b;
    }

    private static double[] computeMeshBounds(CompiledMesh mesh) {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        List<CompiledMesh.Tri> tris = mesh.triangles();
        for (int i = 0, n = tris.size(); i < n; i++) {
            CompiledMesh.Tri t = tris.get(i);
            Vec a = t.a().pos(), b = t.b().pos(), c = t.c().pos();
            minX = Math.min(minX, Math.min(a.x(), Math.min(b.x(), c.x())));
            minY = Math.min(minY, Math.min(a.y(), Math.min(b.y(), c.y())));
            minZ = Math.min(minZ, Math.min(a.z(), Math.min(b.z(), c.z())));
            maxX = Math.max(maxX, Math.max(a.x(), Math.max(b.x(), c.x())));
            maxY = Math.max(maxY, Math.max(a.y(), Math.max(b.y(), c.y())));
            maxZ = Math.max(maxZ, Math.max(a.z(), Math.max(b.z(), c.z())));
        }
        if (!Double.isFinite(minX)) {
            return new double[]{0, 0, 0, 1, 1, 1};
        }
        return new double[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    /**
     * Unified single geometry entry point for inspecting any world block's compiled triangles
     * (FreePaint procedural blocks via {@code customBlockCompilers}, unwrapped {@link StaticShellModel}s,
     * and standard {@link BakedModel}s via canonical {@link #compileBlockState}).
     */
    public CompiledMesh resolveWorldBlockMesh(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        if (state == null || state.isAir()) {
            return CompiledMesh.EMPTY;
        }
        if (level != null && pos != null) {
            for (CustomBlockCompiler custom : customBlockCompilers) {
                CompiledMesh cm = custom.tryCompile(level, pos, state, RenderType.solid());
                if (cm == null || cm.isEmpty()) {
                    cm = custom.tryCompile(level, pos, state, RenderType.cutout());
                }
                if (cm != null && !cm.isEmpty()) {
                    return cm;
                }
            }
        }
        if (state.getRenderShape() == RenderShape.INVISIBLE) {
            return CompiledMesh.EMPTY;
        }
        return compileBlockState(state);
    }

    /** Keep a shared body while it has a live owner, including repeated cars of the same type. */
    public synchronized void evictCarriageSpecialCache(long bodyGroupId) {
        retire(carriageKeys.remove(bodyGroupId));
    }

    // A departing train immediately releases all GPU ownership. Keep only a small,
    // pressure-sensitive set of completed CPU shells through a short tracking interruption.
    private void retire(SharedBatch batch) {
        if (batch == null || --batch.owners != 0) return;
        sharedCarriageBatchCache.remove(batch.key);
        CompiledMesh previous = batch.mesh;
        if (previous.retainedTriangleCount() > MAX_DEPARTED_FACES) return;
        departed.putLast(batch.key, new Departed(new SoftReference<>(previous), System.nanoTime()));
        long remaining = MAX_DEPARTED_FACES;
        var it = departed.reversed().values().iterator();
        int count = 0;
        while (it.hasNext()) {
            var mesh = it.next().mesh().get();
            if (mesh == null || ++count > 16 || (remaining -= mesh.retainedTriangleCount()) < 0) it.remove();
        }
    }

    public synchronized void expireDepartedBodies() {
        if (departed.isEmpty()) return;
        long now = System.nanoTime();
        while (!departed.isEmpty()) {
            var entry = departed.firstEntry().getValue();
            if (now - entry.time() < RETURN_GRACE_NS && !entry.mesh().refersTo(null)) break;
            departed.pollFirstEntry();
        }
    }

    private synchronized CompiledMesh recentCarriageBatch(String key) {
        expireDepartedBodies();
        var entry = departed.get(key);
        return entry == null ? null : entry.mesh().get();
    }

    private synchronized CompiledMesh retainCarriageBatch(long groupId, String key, CompiledMesh mesh) {
        var next = sharedCarriageBatchCache.computeIfAbsent(key, k -> new SharedBatch(k, mesh));
        var old = carriageKeys.put(groupId, next);
        if (old != next) {
            next.owners++;
            retire(old);
        }
        departed.remove(key);
        return next.mesh;
    }

    synchronized void clearCarriageBatches() {
        layouts.clear();
        carriageKeys.clear();
        sharedCarriageBatchCache.clear();
        departed.clear();
    }

    void clearPanelParts(java.util.function.Consumer<String> unregister) {
        for (JoinedPanel panel : activePanels) panel.release(unregister);
        activePanels.clear();
    }

    private static boolean transientAttachment(String id) {
        return id.startsWith("hexie:projected/") || id.startsWith("hexie:sash/")
                || id.startsWith(NeoForgeItemMeshCompiler.PREFIX)
                || id.startsWith(willow.train.hexie.custom.freeplace.LuggageRackMesh.PREFIX);
    }

    /** Stable attachments never require a scene walk. Reordered IDs are unmarked when registered below. */
    void trackRemovedProjections(RenderSubmission previous, RenderSubmission next) {
        var before = previous.proceduralMeshes();
        var after = next.proceduralMeshes();
        for (int i = 0; i < before.size(); i++) {
            var old = before.get(i);
            if (i < after.size() && (old == after.get(i) || old.geometryId().equals(after.get(i).geometryId()))) continue;
            if (transientAttachment(old.geometryId())) retirementCandidates.add(old.geometryId());
        }
    }

    /** Only legacy / preview producers can still submit partial scenes. Never evict a shared complete part. */
    void retireUnusedMeshes(Iterable<RenderSubmission> sources, java.util.function.Consumer<String> unregister) {
        if (retirementCandidates.isEmpty()) return;
        Set<String> unused = new HashSet<>(retirementCandidates);
        for (var source : sources) {
            for (var group : source.groups()) {
                for (var part : group.parts()) unused.remove(part.geometryId());
                if (unused.isEmpty()) return;
            }
        }
        for (String id : unused) {
            ExplicitMesh entry = explicitMeshes.get(id);
            if (entry == null) {
                retirementCandidates.remove(id);
            } else if (entry.session && explicitMeshes.remove(id, entry)) {
                retirementCandidates.remove(id);
                invalidateLayers(id, unregister);
            }
        }
    }

    public void clearSessionProceduralMeshes(java.util.function.Consumer<String> unregister) {
        retirementCandidates.clear();
        explicitMeshes.forEach((id, entry) -> {
            if (entry.session && explicitMeshes.remove(id, entry)) invalidateLayers(id, unregister);
        });
    }

    public long modelGeneration() {
        return modelGeneration.get();
    }

    /**
     * Interns a {@link CompiledMesh} by its 128-bit geometry + normal + UV + material + tint content hash
     * so identical blocks/states/models ALWAYS share ONE canonical {@link CompiledMesh} instance, ONE
     * canonical {@code modelKey}, ONE {@link IndexedLodMesh}, and ONE GPU arena allocation.
     */
    private CompiledMesh internCompiledMesh(CompiledMesh mesh) {
        if (mesh == null || mesh.isEmpty()) return CompiledMesh.EMPTY;
        String existingKey = canonicalModelKeyByMesh.get(mesh);
        if (existingKey != null) return mesh;
        MeshDiskCache.MeshKey ck = compiledMeshContentKey(mesh);
        // IDs and hash codes are candidate selectors only. Preserve exact material, UV, pose and
        // face metadata on collisions (including String.hashCode collisions in resource names).
        for (int salt = 1; ; salt++) {
            CompiledMesh canonical = canonicalMeshByContent.putIfAbsent(ck, mesh);
            if (canonical == null) break;
            if (canonical == mesh || (canonical.triangles().equals(mesh.triangles())
                    && canonical.seamVertices().equals(mesh.seamVertices())
                    && canonical.submeshes().equals(mesh.submeshes())
                    && canonical.diskCacheable() == mesh.diskCacheable())) return canonical;
            ck = new MeshDiskCache.MeshKey(mixHash64(ck.h1() + salt), mixHash64(ck.h2() - salt));
        }
        String key = "hxm:" + Long.toUnsignedString(ck.h1(), 16) + "_" + Long.toUnsignedString(ck.h2(), 16);
        canonicalModelKeyByMesh.put(mesh, key);
        return mesh;
    }

    public String canonicalModelKey(CompiledMesh mesh, String fallbackKey) {
        if (mesh == null || mesh.isEmpty()) return fallbackKey;
        String k = canonicalModelKeyByMesh.get(mesh);
        if (k != null) return k;
        CompiledMesh interned = internCompiledMesh(mesh);
        String ik = canonicalModelKeyByMesh.get(interned);
        return ik != null ? ik : fallbackKey;
    }

    private static MeshDiskCache.MeshKey compiledMeshContentKey(CompiledMesh mesh) {
        List<CompiledMesh.Tri> tris = mesh.triangles();
        long h1 = 0xCBF29CE484222325L ^ (tris.size() * 0x9E3779B97F4A7C15L);
        long h2 = 0x100000001B3L ^ (tris.size() * 0xBF58476D1CE4E5B9L);
        for (int i = 0, n = tris.size(); i < n; i++) {
            CompiledMesh.Tri t = tris.get(i);
            long th = mixHash64((long) t.materialId().hashCode() * 31L
                    + (t.translucent() ? 1L : 0L)
                    + ((long) t.argb() << 1));
            var source = t.sourceCell();
            if (source != null) th = mixFp(th, localPosition(source.x(), source.y(), source.z()));
            th = mixVertexHash(th, t.a());
            th = mixVertexHash(th, t.b());
            th = mixVertexHash(th, t.c());
            h1 = mixFp(h1, th);
            h2 = mixFp(h2, Long.rotateLeft(th, 29) ^ i);
        }
        return new MeshDiskCache.MeshKey(h1, h2);
    }

    private static long mixVertexHash(long h, CompiledMesh.Vertex v) {
        Vec p = v.pos(), n = v.normal();
        h = mixFp(h, Double.doubleToLongBits(p.x()));
        h = mixFp(h, Double.doubleToLongBits(p.y()));
        h = mixFp(h, Double.doubleToLongBits(p.z()));
        h = mixFp(h, Double.doubleToLongBits(n.x()));
        h = mixFp(h, Double.doubleToLongBits(n.y()));
        h = mixFp(h, Double.doubleToLongBits(n.z()));
        h = mixFp(h, Double.doubleToLongBits(v.u()));
        return mixFp(h, Double.doubleToLongBits(v.v()));
    }

    public WindowModelParts windowParts(BlockState state) {
        if (!WindowModelParts.supports(state)) return WindowModelParts.EMPTY;
        var open = net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN;
        var pair = windowParts.computeIfAbsent(state.setValue(open, false), WindowModelParts::pair);
        return state.getValue(open) ? pair.open() : pair.closed();
    }

    /** Compiles (and caches) a specific {@link BlockState} into a {@link CompiledMesh} for Channel D previews. */
    public CompiledMesh compileBlockState(BlockState state) {
        if (state == null) return CompiledMesh.EMPTY;
        CompiledMesh cached = blockStateMeshCache.get(state);
        if (cached != null) return cached;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return CompiledMesh.EMPTY;
        BakedModel model = mc.getBlockRenderer().getBlockModel(state);
        ModelFaces faces = ModelFaces.block(model, state, ModelData.EMPTY);
        long fp = faces.fingerprint();
        CompiledMesh mesh = compiledByBlockFp.get(fp);
        if (mesh == null) {
            mesh = shareBlockMesh(fp, compile(faces));
        } else {
            blockStateTintIndicesCache.putIfAbsent(state, faces.tints);
        }
        CompiledMesh prev = blockStateMeshCache.putIfAbsent(state, mesh);
        CompiledMesh resolved = prev != null ? prev : mesh;
        if (!resolved.isEmpty()) {
            IndexedLodMesh.prewarmAsync(resolved);
            resolvedModelCache.putIfAbsent(canonicalBlockStateKey(state), resolved);
        }
        return resolved;
    }

    public String canonicalBlockStateKey(BlockState state) {
        return state == null ? "" : canonicalBlockStateKeyCache.computeIfAbsent(state, BlockStateCodec::geometryId);
    }

    private boolean initialBakeComplete;

    /** Resolve current baked resources only. Custom meshes are looked up by content on demand. */
    public void prewarmModelCaches(Map<ModelResourceLocation, BakedModel> bakedModels) {
        if (bakedModels == null || bakedModels.isEmpty()) return;
        int warmedStandalone = 0;
        int warmedBlockStates = 0;
        int uniqueBlockModels = 0;
        ModelPrewarm prewarm = new ModelPrewarm();
        for (ResourceLocation loc : standaloneModelsToBake) {
            BakedModel model = bakedModels.get(ModelResourceLocation.standalone(loc));
            if (model != null && prewarm.standalone(loc.toString(), model)) warmedStandalone++;
        }

        // Simple models with no tint are independent of state. Others share by actual face data.
        Map<BakedModel, CompiledMesh> seenBaked = new IdentityHashMap<>(512);
        Set<BakedModel> plainModels = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<CompiledMesh, JoinedPanel> panels = new IdentityHashMap<>();
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!HexieCore.MOD_ID.equals(id.getNamespace())) continue;
            Block block = BuiltInRegistries.BLOCK.get(id);
            BlockState defaultState = block.defaultBlockState();
            boolean forcePrewarmModel = block instanceof willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockType
                    && !"free_place".equals(id.getPath());
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (state.getRenderShape() == RenderShape.INVISIBLE && !forcePrewarmModel) continue;
                ModelResourceLocation mrl = net.minecraft.client.renderer.block.BlockModelShaper.stateToModelLocation(state);
                BakedModel model = bakedModels.get(mrl);
                if (model == null) continue;
                String canonicalKey = BlockStateCodec.geometryId(id, state);
                CompiledMesh mesh = seenBaked.get(model);
                if (mesh == null) {
                    ModelFaces faces = ModelFaces.block(model, state, ModelData.EMPTY);
                    long fp = faces.fingerprint();
                    mesh = compiledByBlockFp.get(fp);
                    if (mesh == null) {
                        mesh = prewarm.load("blkfp:" + Long.toUnsignedString(fp, 16), faces, fp);
                        if (!mesh.isEmpty()) {
                            mesh = shareBlockMesh(fp, mesh);
                            prewarm.ready(mesh);
                            uniqueBlockModels++;
                        }
                    }
                    blockStateTintIndicesCache.putIfAbsent(state, faces.tints);
                    if (model instanceof SimpleBakedModel && faces.tints.length == 0) seenBaked.put(model, mesh);
                    if ((faces.model.getClass() == SimpleBakedModel.class || SmoothShellNormals.isSmoothedSimple(faces.model))
                            && faces.tints.length == 0
                            && faces.untintedFaces == 0 && faces.fallbackMaterial != null) {
                        plainModels.add(model);
                    }
                } else {
                    blockStateTintIndicesCache.putIfAbsent(state, EMPTY_INT_ARRAY);
                }
                if (!mesh.isEmpty()) {
                    blockStateMeshCache.put(state, mesh);
                    if (plainModels.contains(model)) {
                        instancedStates.add(state);
                        // Inspect each distinct mesh once, including unmodified carriage number plates.
                        if (mesh.triangles().size() == 12 && !panels.containsKey(mesh)) {
                            panels.put(mesh, JoinedPanel.inspect(canonicalKey, mesh));
                        }
                    }
                    if (staticShellOwnerStates.contains(state)) {
                        staticShellBoundsCache.put(state, computeMeshBounds(mesh));
                    }
                    if (state == defaultState) {
                        resolvedModelCache.put("block:" + id, mesh);
                    }
                    // Also pre-populate the canonical "blockstate:..." key emitted by CarriageRenderEmitter
                    canonicalBlockStateKeyCache.put(state, canonicalKey);
                    resolvedModelCache.put(canonicalKey, mesh);
                    if (block instanceof StandaloneBogeyBlock) {
                        String alias = state == defaultState ? "block:" + id : null;
                        prewarm.bogey(canonicalKey, alias, CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX,
                                ModelFaces.block(model, state, BogeyTopModel.bolsterOnlyModelData()));
                        prewarm.bogey(canonicalKey, alias, CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX,
                                ModelFaces.block(model, state, BogeyTopModel.floorOnlyModelData()));
                    }
                    warmedBlockStates++;
                }
            }
        }

        HexieNeoForgeMod.LOGGER.info(
                "HeXie prewarmed {} standalone models and {} unique block models ({} states), with {} compiled cache hits",
                warmedStandalone, uniqueBlockModels, warmedBlockStates, prewarm.diskHits);
        panels.values().removeIf(java.util.Objects::isNull);
        panelModels = panels;
        carriageStates = new ConcurrentHashMap<>(256);
        initialBakeComplete = true;
    }

    private CompiledMesh shareBlockMesh(long fingerprint, CompiledMesh mesh) {
        if (mesh.isEmpty()) return mesh;
        CompiledMesh existing = compiledByBlockFp.putIfAbsent(fingerprint, mesh);
        return existing == null ? mesh : existing;
    }

    private final class ModelPrewarm {
        private final CompiledMesh.VertexPool vertices = new CompiledMesh.VertexPool();
        private final boolean indexed = dev.hexie.renderer.neoforge.HexieClient.usesIndexedMeshes();
        int diskHits;

        CompiledMesh load(String key, ModelFaces faces, long fingerprint) {
            long[] diskKey = MeshDiskCache.compiledKeyHash(key, fingerprint);
            CompiledMesh cached = MeshDiskCache.loadCompiled(diskKey[0], diskKey[1], vertices);
            if (cached != null) {
                diskHits++;
                return internCompiledMesh(cached);
            }
            // Reload-only variants (for example Create track wrappers) must not grow the append-only
            // pack. Keep their current geometry and indices with this bake. A pack selected at the
            // next launch will get the usual persistent cache then.
            CompiledMesh mesh = compile(faces, vertices, !initialBakeComplete);
            if (mesh.isEmpty() || initialBakeComplete) return mesh;
            return MeshDiskCache.saveCompiledAsync(diskKey[0], diskKey[1], mesh);
        }

        void ready(CompiledMesh mesh) {
            // Both the vanilla frustum check and the shadow pass need this
            // extent. Compute it once while the baked vertices are still hot.
            mesh.bounds();
            if (indexed) IndexedLodMesh.prewarmAsync(mesh);
            if (mesh.diskCacheable()) MeshDiskCache.notifyCompiledReady(mesh);
        }

        boolean standalone(String id, BakedModel model) {
            ModelFaces base = ModelFaces.standalone(model, null);
            CompiledMesh mesh = load("standalone:" + id, base, base.fingerprint());
            if (mesh.isEmpty()) return false;
            resolvedModelCache.put(id, mesh);
            resolvedModelCache.put("model:" + id, mesh);
            for (String hint : List.of("cutout", "solid", "translucent")) {
                ModelFaces faces = ModelFaces.standalone(model, hint);
                String key = id + "|layer=" + hint;
                CompiledMesh layer = load("standalone:" + key, faces, faces.fingerprint());
                if (layer.isEmpty()) layer = mesh;
                resolvedModelCache.put(key, layer);
                resolvedModelCache.put("model:" + key, layer);
                if (layer != mesh) ready(layer);
            }
            ready(mesh);
            return true;
        }

        void bogey(String key, String alias, String suffix, ModelFaces faces) {
            CompiledMesh mesh = load("modblock:" + key + suffix, faces, faces.fingerprint());
            if (mesh.isEmpty()) return;
            ready(mesh);
            resolvedModelCache.put(key + suffix, mesh);
            if (alias != null) resolvedModelCache.put(alias + suffix, mesh);
        }
    }

    private record FaceBatch(Direction side, String material, List<BakedQuad> quads) {
        boolean translucent() {
            return material.endsWith(":translucent");
        }
    }

    /** Read each face once, so the cache key, tint list and actual geometry see the same quads. */
    private static final class ModelFaces {
        private static final String CUTOUT = "atlas:blocks:cutout";
        private final BakedModel model;
        private final BlockState state;
        private final ModelData data;
        private final RandomSource random;
        private final long seed;
        private final CarriageModelView world;
        private final BlockPos pos;
        private final StructureRevision.Cell source;
        private int testedSides;
        private int hiddenSides;
        private final List<FaceBatch> batches = new ArrayList<>(7);
        private String fallbackMaterial;
        private int untintedFaces;
        private int[] tints = EMPTY_INT_ARRAY;
        private int[] palette;

        private ModelFaces(BakedModel model, BlockState state, ModelData data) {
            this(model, state, data, null, BlockPos.ZERO);
        }

        private ModelFaces(BakedModel model, BlockState state, ModelData data, CarriageModelView world, BlockPos pos) {
            this.model = model;
            this.state = state;
            this.data = data;
            this.world = world;
            this.pos = pos;
            source = world == null ? null : new StructureRevision.Cell(pos.getX(), pos.getY(), pos.getZ());
            seed = world == null ? 42L : state.getSeed(pos);
            random = RandomSource.create(seed);
        }

        static ModelFaces carriage(BakedModel model, BlockState state, ModelData data, CarriageModelView world, BlockPos pos) {
            ModelFaces faces = new ModelFaces(model, state, data, world, pos);
            for (RenderType layer : BlockModelLayers.resolve(model, state, faces.random, data)) {
                faces.readLayer(layer, materialForRenderType(layer), null);
            }
            return faces;
        }

        static ModelFaces block(BakedModel model, BlockState state, ModelData data) {
            if (model instanceof StaticShellModel shell) model = shell.originalModel();
            ModelFaces faces = new ModelFaces(model, state, data == null ? ModelData.EMPTY : data);
            for (RenderType layer : model.getRenderTypes(state, faces.random, faces.data)) {
                faces.readLayer(layer, materialForRenderType(layer), null);
            }
            faces.fallbackMaterial = CUTOUT;
            if (faces.batches.isEmpty()) faces.useFallback();
            return faces;
        }

        static ModelFaces standalone(BakedModel model, String hint) {
            ModelFaces faces = new ModelFaces(model, null, ModelData.EMPTY);
            RenderType forced = switch (hint == null ? "" : hint) {
                case "solid" -> RenderType.solid();
                case "translucent" -> RenderType.translucent();
                case "cutout" -> RenderType.cutoutMipped();
                default -> null;
            };
            if (forced != null) {
                faces.fallbackMaterial = materialForRenderType(forced);
                faces.readLayer(forced, faces.fallbackMaterial, null);
                if (faces.batches.isEmpty()) faces.useFallback();
                return faces;
            }

            // Layer-agnostic wrappers return the same faces for every layer. Draw them only once.
            if (!(model instanceof SimpleBakedModel)) {
                Set<BakedQuad> seen = Collections.newSetFromMap(new IdentityHashMap<>());
                for (RenderType layer : List.of(RenderType.solid(), RenderType.cutoutMipped(),
                        RenderType.cutout(), RenderType.translucent())) {
                    if (!faces.readLayer(layer, materialForRenderType(layer), seen)) {
                        faces.batches.clear();
                        break;
                    }
                }
            }
            if (faces.batches.isEmpty()) faces.readLayer(null, CUTOUT, null);
            return faces;
        }

        private boolean readLayer(RenderType layer, String material, Set<BakedQuad> seen) {
            // Preserve face numbering: carriage layers visit the unculled quads last.
            int start = world != null && layer != null ? 0 : -1;
            for (int i = start; i <= SIDES.length + start; i++) {
                Direction side = i < 0 || i == SIDES.length ? null : SIDES[i];
                if (layer == null && hidden(side)) continue;
                random.setSeed(seed);
                var quads = model.getQuads(state, side, random, data, layer);
                if (quads.isEmpty()) continue;
                for (BakedQuad quad : quads) {
                    if (seen != null && !seen.add(quad)) return false;
                    if (state == null) continue;
                    if (quad.isTinted()) {
                        if (world == null) recordTint(quad.getTintIndex());
                    } else if (layer != null && side != null) {
                        untintedFaces |= 1 << i;
                    }
                }
                batches.add(new FaceBatch(side, material, List.copyOf(quads)));
            }
            return true;
        }

        private boolean hidden(Direction side) {
            if (world == null || side == null) return false;
            int bit = 1 << side.ordinal();
            if ((testedSides & bit) == 0) {
                testedSides |= bit;
                if (!world.visible(pos, state, side)) hiddenSides |= bit;
            }
            return (hiddenSides & bit) != 0;
        }

        private boolean useFallback() {
            if (world != null) fallbackMaterial = materialForRenderType(BlockModelLayers.legacyLayer(state));
            if (fallbackMaterial == null) return false;
            batches.clear();
            untintedFaces = 0;
            readLayer(null, fallbackMaterial, null);
            fallbackMaterial = null;
            return !batches.isEmpty();
        }

        private void recordTint(int index) {
            int found = Arrays.binarySearch(tints, index);
            if (found >= 0) return;
            int pos = -1 - found;
            int[] next = Arrays.copyOf(tints, tints.length + 1);
            System.arraycopy(tints, pos, next, pos + 1, tints.length - pos);
            next[pos] = index;
            tints = next;
            palette = null;
        }

        private int color(BakedQuad quad) {
            if (state == null || !quad.isTinted()) return 0xFFFFFFFF;
            if (world != null) return quadArgb(world.colors, state, world, pos, quad);
            if (palette == null) {
                Minecraft mc = Minecraft.getInstance();
                BlockColors colors = mc == null ? null : mc.getBlockColors();
                palette = new int[tints.length];
                for (int i = 0; i < tints.length; i++) {
                    int rgb = colors == null ? -1 : colors.getColor(state, null, null, tints[i]);
                    palette[i] = 0xFF000000 | rgb;
                }
            }
            return palette[Arrays.binarySearch(tints, quad.getTintIndex())];
        }

        long fingerprint() {
            long hash = mixFp(0x9E3779B97F4A7C15L, untintedFaces);
            for (FaceBatch batch : batches) {
                hash = mixFp(hash, batch.material().hashCode());
                hash = mixFp(hash, batch.side() == null ? -1 : batch.side().ordinal());
                hash = mixFp(hash, batch.quads().size());
                boolean translucent = batch.translucent();
                for (BakedQuad quad : batch.quads()) {
                    hash = mixQuadFp(hash, quad);
                    if (quad.isTinted()) hash = mixFp(hash, color(quad));
                    if (translucent) hash = mixFp(hash, BakedQuadCompiler.alphaFingerprint(quad.getSprite()));
                }
            }
            return hash;
        }

        int emitWithFallback(List<CompiledMesh.Tri> triangles, int faceId) {
            int before = triangles.size();
            faceId = emit(triangles, faceId);
            if (triangles.size() == before && useFallback()) return emit(triangles, faceId);
            return faceId;
        }

        private int emit(List<CompiledMesh.Tri> triangles, int faceId) {
            for (FaceBatch batch : batches) {
                if (hidden(batch.side())) continue;
                boolean translucent = batch.translucent();
                for (BakedQuad quad : batch.quads()) {
                    Direction dir = batch.side() == null ? quad.getDirection() : batch.side();
                    boolean overlay = quad.isTinted() && dir != null && (untintedFaces & (1 << dir.ordinal())) != 0;
                    faceId = BakedQuadCompiler.unpackQuad(quad,
                            pos.getX() + (overlay ? dir.getStepX() * DecalProjection.TINT_LAYER_OFFSET : 0),
                            pos.getY() + (overlay ? dir.getStepY() * DecalProjection.TINT_LAYER_OFFSET : 0),
                            pos.getZ() + (overlay ? dir.getStepZ() * DecalProjection.TINT_LAYER_OFFSET : 0),
                            batch.material(), translucent, 0, false, color(quad), faceId, triangles, source);
                }
            }
            return faceId;
        }
    }

    private CompiledMesh compile(ModelFaces faces) {
        return compile(faces, null, true);
    }

    private CompiledMesh compile(ModelFaces faces, CompiledMesh.VertexPool vertices, boolean persistent) {
        List<CompiledMesh.Tri> triangles = new ArrayList<>(64);
        faces.emitWithFallback(triangles, 0);
        if (faces.state != null && faces.data == ModelData.EMPTY) {
            blockStateTintIndicesCache.putIfAbsent(faces.state, faces.tints);
        }
        if (triangles.isEmpty()) return CompiledMesh.EMPTY;
        CompiledMesh mesh = CompiledMesh.bake(triangles, vertices);
        return internCompiledMesh(persistent ? mesh : mesh.withoutDiskCache());
    }

    private static long mixQuadFp(long h, BakedQuad q) {
        int[] v = q.getVertices();
        h = mixFp(h, q.getTintIndex() * 131L + (q.getDirection() != null ? q.getDirection().ordinal() : 7));
        // Quads can share a diagonal and still differ in their other corners, normals or colors.
        for (int i = 0; i + 1 < v.length; i += 2) {
            h = mixFp(h, ((long) v[i] << 32) | (v[i + 1] & 0xFFFFFFFFL));
        }
        var sp = q.getSprite();
        if (sp != null) {
            h = mixFp(h, ((long) Float.floatToRawIntBits(sp.getU0()) << 32) | (Float.floatToRawIntBits(sp.getV0()) & 0xFFFFFFFFL));
            h = mixFp(h, ((long) Float.floatToRawIntBits(sp.getU1()) << 32) | (Float.floatToRawIntBits(sp.getV1()) & 0xFFFFFFFFL));
        }
        return h;
    }

    private static long mixFp(long h, long v) {
        h ^= v;
        h *= 0x100000001B3L;
        return h ^ (h >>> 32);
    }

    private static int[] collectBlockTintIndices(BakedModel model, BlockState state, ModelData data) {
        return ModelFaces.block(model, state, data).tints;
    }

    /**
     * Resolves a {@code geometryId} to a {@link CompiledMesh}:
     * <ol>
     *   <li>Explicitly registered meshes (FreePaint, ModelWorkbench, signage, procedural/vector quads);</li>
     *   <li>{@code "block:<ns>:<path>"} -> default block state BakedModel;</li>
     *   <li>{@code "model:<ns>:<path>"} or plain {@code "<ns>:<path>"} -> standalone BakedModel or block model fallback.</li>
     * </ol>
     */
    public CompiledMesh resolveBaseMesh(String geometryId) {
        return resolvePartMesh(geometryId, null);
    }

    public PartTriangleSource partTriangleSource() {
        return this;
    }

    @Override
    public List<PartTriangleSource.TriangleVertex> trianglesFor(String modelId, String materialId) {
        if (modelId == null || modelId.isBlank()) return List.of();
        String cacheKey = resolvedCacheKey(modelId, materialId);
        List<PartTriangleSource.TriangleVertex> cached = partTriangleCache.get(cacheKey);
        if (cached != null) return cached;
        CompiledMesh mesh = resolvePartMesh(modelId, materialId);
        if (mesh == null || mesh.isEmpty()) return List.of();
        List<CompiledMesh.Tri> tris = mesh.triangles();
        List<PartTriangleSource.TriangleVertex> verts = new ArrayList<>(tris.size() * 3);
        for (int i = 0, n = tris.size(); i < n; i++) {
            CompiledMesh.Tri t = tris.get(i);
            verts.add(toPartTriangleVertex(t.a()));
            verts.add(toPartTriangleVertex(t.b()));
            verts.add(toPartTriangleVertex(t.c()));
        }
        List<PartTriangleSource.TriangleVertex> immutable = List.copyOf(verts);
        List<PartTriangleSource.TriangleVertex> prev = partTriangleCache.putIfAbsent(cacheKey, immutable);
        return prev != null ? prev : immutable;
    }

    private static PartTriangleSource.TriangleVertex toPartTriangleVertex(CompiledMesh.Vertex v) {
        Vec p = v.pos();
        Vec n = v.normal();
        return new PartTriangleSource.TriangleVertex(
                new willow.train.hexie.base.spatial.model.Vec(p.x(), p.y(), p.z()),
                new willow.train.hexie.base.spatial.model.Vec(n.x(), n.y(), n.z()));
    }

    String resolvedCacheKey(String geometryId, String materialHint) {
        return layerKey(geometryId, layerHint(geometryId, materialHint));
    }

    private String layerHint(String geometryId, String materialHint) {
        // Blocks compile all layers. Their key must match the entry built during prewarming.
        if (geometryId.startsWith("block:") || geometryId.startsWith("blockstate:")
                || keyedBlockStates.containsKey(geometryId)) return null;
        return materialHint;
    }

    private static String layerKey(String geometryId, String hint) {
        return "translucent".equals(hint) || "cutout".equals(hint) || "solid".equals(hint)
                ? geometryId + "|layer=" + hint : geometryId;
    }

    /**
     * Resolves a {@code geometryId} with an optional material/layer hint ({@code "cutout"},
     * {@code "translucent"}, {@code "solid"}) so co-located partial models such as door body/glass
     * preserve their exact render layer.
     */
    public CompiledMesh resolvePartMesh(String geometryId, String materialHint) {
        if (geometryId == null || geometryId.isBlank()) return CompiledMesh.EMPTY;
        var explicit = explicitMeshes.get(geometryId);
        if (explicit != null) return explicit.mesh;
        String hint = layerHint(geometryId, materialHint);
        String cacheKey = layerKey(geometryId, hint);
        CompiledMesh cached = resolvedModelCache.get(cacheKey);
        if (cached != null) return cached;
        CompiledMesh compiled = compileByGeometryId(geometryId, hint);
        CompiledMesh prev = resolvedModelCache.putIfAbsent(cacheKey, compiled);
        CompiledMesh resolved = prev != null ? prev : compiled;
        if (!resolved.isEmpty()) {
            IndexedLodMesh.prewarmAsync(resolved);
        }
        return resolved;
    }

    /** Registers a specific {@link BlockState} under its canonical API-6 geometryId (100% prewarm cache hit). */
    public String registerBlockStateGeometry(BlockState state) {
        if (state == null) return "";
        String key = canonicalBlockStateKey(state);
        if (!key.isEmpty()) {
            keyedBlockStates.putIfAbsent(key, state);
        }
        return key;
    }

    // Session-local names cannot authenticate a compiled model on restart. The indexed cache
    // uses the actual vertex content, so stable geometry from any producer is safe to share.
    private static boolean canCacheIndexedGeometry(ProceduralMeshSpec spec) {
        String gid = spec.geometryId();
        return spec.diskCacheable() && !gid.contains("~pending") && !gid.startsWith("hexie:ghost_");
    }

    /** Converts a pure-Java API-6 {@link ProceduralMeshSpec} into a standalone renderer {@link CompiledMesh}. */
    public static CompiledMesh fromProceduralMesh(ProceduralMeshSpec spec) {
        if (spec == null || spec.isEmpty()) return CompiledMesh.EMPTY;
        List<CompiledMesh.Tri> tris = new ArrayList<>(spec.triangles().size());
        for (ProceduralMeshSpec.Tri t : spec.triangles()) {
            var va = new CompiledMesh.Vertex(new Vec(t.ax(), t.ay(), t.az()), new Vec(t.anx(), t.any(), t.anz()), t.au(), t.av());
            var vb = new CompiledMesh.Vertex(new Vec(t.bx(), t.by(), t.bz()), new Vec(t.bnx(), t.bny(), t.bnz()), t.bu(), t.bv());
            var vc = new CompiledMesh.Vertex(new Vec(t.cx(), t.cy(), t.cz()), new Vec(t.cnx(), t.cny(), t.cnz()), t.cu(), t.cv());
            tris.add(new CompiledMesh.Tri(t.faceId(), va, vb, vc, t.materialId(), t.argb(), t.translucent()));
        }
        CompiledMesh mesh = CompiledMesh.bake(tris);
        return canCacheIndexedGeometry(spec) ? mesh : mesh.withoutDiskCache();
    }

    private CompiledMesh compileByGeometryId(String geometryId, String materialHint) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return CompiledMesh.EMPTY;

        BlockState keyed = keyedBlockStates.get(geometryId);
        if (keyed != null) {
            return compileBlockState(keyed);
        }

        if (geometryId.endsWith(CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX)
                || geometryId.endsWith(CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX)) {
            boolean isBolster = geometryId.endsWith(CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX);
            String baseId = geometryId.substring(0, geometryId.length()
                    - (isBolster
                            ? CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX.length()
                            : CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX.length()));
            BlockState baseState = resolveBlockStateByGeometryId(baseId);
            if (baseState != null) {
                BakedModel model = mc.getBlockRenderer().getBlockModel(baseState);
                ModelData partData = isBolster ? BogeyTopModel.bolsterOnlyModelData() : BogeyTopModel.floorOnlyModelData();
                return compileBlockStateModel(model, baseState, partData);
            }
            return CompiledMesh.EMPTY;
        }

        if (geometryId.startsWith("blockstate:")) {
            BlockState parsed = parseBlockStateKey(geometryId.substring("blockstate:".length()));
            if (parsed != null) {
                return compileBlockState(parsed);
            }
            return CompiledMesh.EMPTY;
        }

        if (geometryId.startsWith("block:")) {
            ResourceLocation id = ResourceLocation.tryParse(geometryId.substring("block:".length()));
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
                BlockState state = BuiltInRegistries.BLOCK.get(id).defaultBlockState();
                BakedModel model = mc.getBlockRenderer().getBlockModel(state);
                return compileBlockStateModel(model, state, ModelData.EMPTY);
            }
            return CompiledMesh.EMPTY;
        }

        String rawLoc = geometryId.startsWith("model:") ? geometryId.substring("model:".length()) : geometryId;
        ResourceLocation loc = ResourceLocation.tryParse(rawLoc);
        if (loc == null) return CompiledMesh.EMPTY;

        BakedModel standalone = mc.getModelManager().getModel(ModelResourceLocation.standalone(loc));
        BakedModel missing = mc.getModelManager().getMissingModel();
        if (standalone != null && standalone != missing) {
            return compileStandaloneModel(standalone, materialHint);
        }
        if (BuiltInRegistries.BLOCK.containsKey(loc)) {
            BlockState state = BuiltInRegistries.BLOCK.get(loc).defaultBlockState();
            BakedModel blockModel = mc.getBlockRenderer().getBlockModel(state);
            if (blockModel != null && blockModel != missing) {
                return compileBlockStateModel(blockModel, state, ModelData.EMPTY);
            }
        }
        return CompiledMesh.EMPTY;
    }

    private BlockState resolveBlockStateByGeometryId(String baseId) {
        if (baseId == null || baseId.isBlank()) return null;
        BlockState keyed = keyedBlockStates.get(baseId);
        if (keyed != null) return keyed;
        if (baseId.startsWith("blockstate:")) {
            return parseBlockStateKey(baseId.substring("blockstate:".length()));
        }
        if (baseId.startsWith("block:")) {
            ResourceLocation id = ResourceLocation.tryParse(baseId.substring("block:".length()));
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
                return BuiltInRegistries.BLOCK.get(id).defaultBlockState();
            }
        }
        return null;
    }

    private static BlockState parseBlockStateKey(String spec) {
        if (spec == null || spec.isBlank()) return null;
        int br = spec.indexOf('[');
        String idStr = br >= 0 ? spec.substring(0, br) : spec;
        ResourceLocation id = ResourceLocation.tryParse(idStr);
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) return null;
        Block block = BuiltInRegistries.BLOCK.get(id);
        BlockState state = block.defaultBlockState();
        if (br >= 0 && spec.endsWith("]")) {
            String body = spec.substring(br + 1, spec.length() - 1);
            if (!body.isEmpty()) {
                for (String pair : body.split(",")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    String key = pair.substring(0, eq).trim();
                    String val = pair.substring(eq + 1).trim();
                    state = BlockStateCodec.applyIfKnown(state, key, val);
                }
            }
        }
        return state;
    }

    public CompiledMesh compileStandaloneModel(BakedModel model) {
        return compileStandaloneModel(model, null);
    }

    public CompiledMesh compileStandaloneModel(BakedModel model, String materialHint) {
        return model == null ? CompiledMesh.EMPTY : compile(ModelFaces.standalone(model, materialHint));
    }

    private static volatile Predicate<BlockState> externalDynamicBlockFilter;
    private static volatile UnaryOperator<BlockState> externalBlockStateTransform;

    /** Registers an optional predicate excluding externally-rendered dynamic blocks from static carriage meshes. */
    public static void setExternalDynamicBlockFilter(Predicate<BlockState> filter) {
        externalDynamicBlockFilter = filter;
    }

    /** Registers an optional state transform (e.g. hiding Create sliding door leaves rendered by actors). */
    public static void setExternalBlockStateTransform(UnaryOperator<BlockState> transform) {
        externalBlockStateTransform = transform;
    }

    /** Compile the static shell in a detached, neighbor-aware world, tinted at the assembly anchor. */
    public CompiledCarriageBody compileCarriageBodyParts(
            long bodyGroupId,
            long structureRevision,
            ClientLevel level,
            BlockPos assembledAnchorPos,
            Map<Cell, BlockStateData> cells) {
        return compileCarriageBodyParts(bodyGroupId, structureRevision, level, assembledAnchorPos, cells, null);
    }

    @FunctionalInterface
    public interface BodyInstanceSink {
        void add(StructureRevision.ModelRef model, CompiledMesh mesh);
    }

    public CompiledCarriageBody compileCarriageBodyParts(
            long bodyGroupId,
            long structureRevision,
            ClientLevel level,
            BlockPos assembledAnchorPos,
            Map<Cell, BlockStateData> cells,
            BodyInstanceSink instances) {
        return assembleBody(bodyGroupId, level, assembledAnchorPos, cells, instances, null, null, Map.of());
    }

    /** Only published, immutable layouts are eligible. Cutouts and mutable callers use the full scan. */
    public CompiledCarriageBody compileCarriageLayout(long group, long revision, ClientLevel level,
            BlockPos anchor, CarriageBody.Layout layout, BodyInstanceSink instances,
            List<OpeningCutoutSubmission> openings) {
        Map<Cell, BlockStateData> cells = layout.cells();
        if (!openings.isEmpty()) {
            Map<BlockPos, Integer> windowAxes = new HashMap<>();
            for (var op : openings) {
                if (op.kind() != OpeningCutoutSubmission.CutoutKind.PARAMETRIC_WINDOW) continue;
                indexWindowAxis(windowAxes, cells, new OpeningCutoutController.WindowOpening(op.openingId(),
                        HexieV3NeoForgeRenderConsumer.toPose(op.placement()),
                        HexieV3NeoForgeRenderConsumer.toVec(op.inwardNormal()), op.parameters()));
            }
            return assembleBody(group, level, anchor, cells, instances, null, null, windowAxes);
        }
        if (instances == null || level == null || !canPlan(cells)) {
            return compileCarriageBodyParts(group, revision, level, anchor, cells, instances);
        }
        LayoutPlan plan = findPlan(cells);
        if (plan != null) return assembleBody(group, level, anchor, cells, instances, plan, null, Map.of());
        LayoutPlan next = new LayoutPlan(cells);
        var result = assembleBody(group, level, anchor, cells, instances, null, next, Map.of());
        rememberPlan(next);
        return result;
    }

    // Client thread only. Do not evaluate foreign models, bake tint or acquire any group
    // ownership until the real level and anchor are known.
    public void prepareCarriageLayout(CarriageBody.Layout layout) {
        var cells = layout.cells();
        if (!canPlan(cells) || findPlan(cells) != null) return;
        LayoutPlan next = new LayoutPlan(cells);
        assembleBody(0, null, null, cells, null, null, next, Map.of());
        rememberPlan(next);
    }

    private static boolean canPlan(Map<Cell, BlockStateData> cells) {
        return cells.size() >= 32 && cells.size() <= 1024;
    }

    private LayoutPlan findPlan(Map<Cell, BlockStateData> cells) {
        for (int i = layouts.size() - 1; i >= 0; i--) {
            LayoutPlan plan = layouts.get(i);
            if (plan.source.refersTo(null)) {
                layouts.remove(i);
            } else if (plan.matches(cells)) {
                if (i != layouts.size() - 1) layouts.add(layouts.remove(i));
                return plan;
            }
        }
        return null;
    }

    private void rememberPlan(LayoutPlan next) {
        if (next.fixed.count > 0) {
            if (layouts.size() == 16) layouts.removeFirst();
            layouts.add(next);
        }
    }

    private CompiledCarriageBody assembleBody(long bodyGroupId, ClientLevel level, BlockPos assembledAnchorPos,
            Map<Cell, BlockStateData> cells, BodyInstanceSink instances, LayoutPlan plan, LayoutPlan building,
            Map<BlockPos, Integer> windowAxes) {
        if (cells == null || cells.isEmpty()) return emptyBody(bodyGroupId, level);
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getBlockRenderer() == null) return new CompiledCarriageBody(CompiledMesh.EMPTY, null);
        var body = new BodyAssembly(mc, level, assembledAnchorPos, cells, instances, building, windowAxes);
        if (plan == null) cells.forEach(body::visit);
        else body.replay(plan);
        return body.finish(bodyGroupId);
    }

    private CompiledCarriageBody emptyBody(long groupId, ClientLevel level) {
        if (level != null) evictCarriageSpecialCache(groupId);
        return new CompiledCarriageBody(CompiledMesh.EMPTY, null);
    }

    // An order-independent key for the whole neighborhood, including non-emitted cells
    // that can affect connected textures, face culling or the model data of another cell.
    private static final class BodyFingerprint {
        private long sum;
        private long xor;
        private int count;

        void add(long value) {
            sum += value;
            xor ^= Long.rotateLeft(value, 27);
            count++;
        }

        void include(BodyFingerprint other) {
            sum += other.sum;
            xor ^= other.xor;
            count += other.count;
        }

        String key(long generation, int specialCells) {
            long first = mixHash64((0xCBF29CE484222325L + sum) ^ ((long) count << 32) ^ generation);
            long second = mixHash64(0x9E3779B97F4A7C15L ^ xor ^ (count * 0x94D049BB133111EBL) ^ specialCells);
            return "carriage_body:" + Long.toUnsignedString(first, 16) + "_" + Long.toUnsignedString(second, 16);
        }
    }

    // BlockPos packing is only lossless inside the vanilla world. Imported models use full local ints.
    private static long localPosition(int x, int y, int z) {
        long packed = BlockPos.asLong(x, y, z);
        if (x == BlockPos.getX(packed) && y == BlockPos.getY(packed) && z == BlockPos.getZ(packed)) return packed;
        return mixFp(mixHash64(((long) x << 32) | Integer.toUnsignedLong(z)), y);
    }

    private final class BodyAssembly {
        private final Minecraft mc;
        private final ClientLevel level;
        private final Map<Cell, BlockStateData> cells;
        private final BodyInstanceSink instances;
        private final LayoutPlan building;
        private final boolean preparing;
        private final Map<BlockPos, Integer> windowAxes;
        private final Predicate<BlockState> filter = externalDynamicBlockFilter;
        private final UnaryOperator<BlockState> transform = externalBlockStateTransform;
        private final BodyFingerprint fingerprint = new BodyFingerprint();
        private final List<SpecialCarriageCell> special;
        private final CarriageModelView world;
        private Map<BlockPos, CarriageState> external;

        BodyAssembly(Minecraft mc, ClientLevel level, BlockPos anchor, Map<Cell, BlockStateData> cells,
                     BodyInstanceSink instances, LayoutPlan building, Map<BlockPos, Integer> windowAxes) {
            this.mc = mc;
            this.level = level;
            this.cells = cells;
            this.instances = instances;
            this.building = building;
            this.windowAxes = windowAxes;
            preparing = building != null && instances == null;
            special = preparing ? List.of() : new ArrayList<>(instances == null ? cells.size() : 8);
            world = new CarriageModelView(level, anchor, mc.getBlockColors());
        }

        void replay(LayoutPlan plan) {
            fingerprint.include(plan.fixed);
            for (Placement part : plan.order) {
                if (part.deferred() == null) instances.add(part.model(), part.mesh());
                else visit(part.deferred(), cells.get(part.deferred()));
            }
        }

        void visit(Cell c, BlockStateData raw) {
            if (raw == null || raw.isAir()) return;
            boolean local = raw.blockId().isHexie();
            if (building != null && !local) {
                building.order.add(new Placement(c));
                if (preparing) return;
            }
            BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
            CarriageState cell = local ? carriageState(raw) : resolveExternal(pos, raw);
            BlockState state = cell.state();
            if (state.isAir()) return;

            boolean visible = !cell.dynamic() && state.getRenderShape() != RenderShape.INVISIBLE;
            boolean resident = cell.resident() != null && (instances != null || preparing);
            if (visible && !resident) {
                if (local && building != null) building.order.add(new Placement(c));
                if (preparing) return;
                special.add(new SpecialCarriageCell(pos, raw, state));
                fingerprint.add(withTint(cellHash(pos, cell, raw), pos, state, raw));
                return;
            }
            if (visible) emitInstance(c, cell, local);
            long value = cellHash(pos, cell, raw);
            fingerprint.add(value);
            if (local && building != null) building.fixed.add(value);
        }

        // A foreign hook may be stateful. Reuse its exact result in the virtual world for this bake only.
        private CarriageState resolveExternal(BlockPos pos, BlockStateData raw) {
            BlockState state = blockStates.resolve(normalizeCarriageBodyState(raw));
            boolean dynamic = CarriageDynamicVisualEmitter.isDynamicallyReplacedInBody(raw);
            if (!state.isAir() && transform != null) {
                BlockState next = transform.apply(state);
                if (next != null) state = next;
            }
            if (!dynamic && !state.isAir() && filter != null) dynamic = filter.test(state);
            CarriageState cell = modelState(state, dynamic, false);
            if (!state.isAir()) {
                if (external == null) external = new HashMap<>();
                external.put(pos, cell);
            }
            return cell;
        }

        private long cellHash(BlockPos pos, CarriageState cell, BlockStateData raw) {
            long position = localPosition(pos.getX(), pos.getY(), pos.getZ());
            long hash = mixHash64(position ^ (Block.getId(cell.state()) * 0x9E3779B97F4A7C15L));
            // Dynamic neighbors supply their state to connected models but never a static block entity.
            if (cell.dynamic()) return mixFp(hash, -1);
            if (raw.payload().isPresent()) {
                hash = mixHash64(hash ^ (raw.payload().get().hashCode() * 0xBF58476D1CE4E5B9L));
            }
            // Only the axes that expose hidden faces affect the uncut host mesh.
            int axes = windowAxes.getOrDefault(pos, 0);
            return axes == 0 ? hash : mixFp(hash, axes);
        }

        private void emitInstance(Cell c, CarriageState cell, boolean local) {
            String key = cell.key();
            CompiledMesh resident = cell.resident();
            JoinedPanel panel = cell.panel();
            if (panel != null) {
                int dx = panel.alongX() ? 1 : 0, dz = 1 - dx;
                int mask = 0;
                if (joins(panel, cells.get(new Cell(c.x() - dx, c.y(), c.z() - dz)))) mask |= 1;
                if (joins(panel, cells.get(new Cell(c.x() + dx, c.y(), c.z() + dz)))) mask |= 2;
                if (mask != 0) {
                    activePanels.add(panel);
                    JoinedPanel.Part part = panel.part(mask);
                    key = part.key();
                    resident = part.mesh();
                }
            }
            var placement = new Pose(new Vec(c.x(), c.y(), c.z()), 0, 0, 0, 1);
            var ref = new StructureRevision.ModelRef(key, "solid", placement);
            if (!preparing) instances.add(ref, resident);
            if (local && building != null) building.order.add(new Placement(null, ref, resident));
        }

        private long withTint(long hash, BlockPos pos, BlockState state, BlockStateData raw) {
            if (level == null || world.colors == null) return hash;
            boolean foreign = !raw.blockId().isHexie();
            int[] indices = blockStateTintIndicesCache.get(state);
            if (indices == null && foreign) {
                var model = mc.getBlockRenderer().getBlockModel(state);
                indices = collectBlockTintIndices(model, state, ModelData.EMPTY);
                blockStateTintIndicesCache.putIfAbsent(state, indices);
            }
            if (indices != null && indices.length > 0) {
                for (int tint : indices) hash = mixHash64(hash ^ world.colors.getColor(state, world, pos, tint));
            } else if (foreign && raw.payload().isPresent() && state.getBlock() instanceof EntityBlock) {
                hash = mixHash64(hash ^ world.colors.getColor(state, world, pos, 0));
            }
            return hash;
        }

        CompiledCarriageBody finish(long groupId) {
            if (special.isEmpty()) return emptyBody(groupId, level);
            String key = fingerprint.key(modelGeneration.get(), special.size());
            SharedBatch active = sharedCarriageBatchCache.get(key);
            CompiledMesh mesh = active == null ? null : active.mesh;
            if (mesh == null && level != null) mesh = recentCarriageBatch(key);
            if (mesh == null) mesh = bake();
            if (mesh.isEmpty()) return emptyBody(groupId, level);
            if (level != null) mesh = retainCarriageBatch(groupId, key, mesh);
            if (instances != null && dev.hexie.renderer.neoforge.HexieClient.usesIndexedMeshes()) {
                IndexedLodMesh.prewarmAsync(mesh);
            }
            return new CompiledCarriageBody(mesh, key);
        }

        private CompiledMesh bake() {
            Map<BlockPos, CarriageState> neighbors = external == null ? HashMap.newHashMap(cells.size()) : external;
            int minY = 0, maxY = 16;
            for (var entry : cells.entrySet()) {
                BlockStateData raw = entry.getValue();
                if (raw == null || raw.isAir()) continue;
                Cell c = entry.getKey();
                minY = Math.min(minY, c.y());
                maxY = Math.max(maxY, c.y());
                if (!raw.blockId().isHexie()) continue;
                var cell = carriageState(raw);
                if (!cell.state().isAir()) neighbors.put(new BlockPos(c.x(), c.y(), c.z()), cell);
            }
            world.populate(neighbors, windowAxes, minY, maxY);
            for (var cell : special) world.restore(cell.pos(), cell.raw(), cell.state());

            var triangles = new ArrayList<CompiledMesh.Tri>(special.size() * 24);
            int faceId = 0;
            for (SpecialCarriageCell cell : special) {
                BakedModel model = mc.getBlockRenderer().getBlockModel(cell.state());
                if (model instanceof StaticShellModel shell) model = shell.originalModel();
                if (model == null) continue;
                ModelData data = carriageData(cell, model);
                var faces = ModelFaces.carriage(model, cell.state(), data, world, cell.pos());
                faceId = faces.emitWithFallback(triangles, faceId);
            }
            // Only source models belong on disk. Layout, tints and cell order can change on every join.
            return triangles.isEmpty() ? CompiledMesh.EMPTY : CompiledMesh.bake(triangles).withoutDiskCache();
        }

        private ModelData carriageData(SpecialCarriageCell cell, BakedModel model) {
            ModelData base = ModelData.EMPTY;
            try {
                ModelData entity = world.getModelData(cell.pos());
                if (entity != null) base = entity;
                if (!cell.raw().blockId().isHexie() && (base != ModelData.EMPTY || modelOverridesGetModelData(model))) {
                    ModelData resolved = model.getModelData(world, cell.pos(), cell.state(), base);
                    if (resolved != null) return resolved;
                }
            } catch (RuntimeException | LinkageError ex) {
                HexieNeoForgeMod.LOGGER.debug("Using base carriage model data for {}", cell.raw().blockId(), ex);
            }
            return base;
        }
    }

    private static long mixHash64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static Direction indexWindowAxis(Map<BlockPos, Integer> windowAxes,
                                             Map<Cell, BlockStateData> carriage,
                                             OpeningCutoutController.WindowOpening opening) {
        Vec in = opening.inwardNormal();
        Direction dir = Direction.getNearest((float) in.x(), (float) in.y(), (float) in.z());
        int bit = 1 << dir.getAxis().ordinal();
        for (BlockPos cell : OpeningCutoutController.affectedPositionsFor(opening)) {
            // Single-layer shells have no internal face to restore. Keep their body cache key independent
            // of window positions so editing a window can reuse the already compiled shell.
            if (carriage != null) {
                int x = cell.getX(), y = cell.getY(), z = cell.getZ();
                int dx = dir.getStepX(), dy = dir.getStepY(), dz = dir.getStepZ();
                if (!carriage.containsKey(new Cell(x + dx, y + dy, z + dz))
                        && !carriage.containsKey(new Cell(x - dx, y - dy, z - dz))) continue;
            }
            windowAxes.merge(cell, bit, (a, b) -> a | b);
        }
        return dir;
    }

    private boolean modelOverridesGetModelData(BakedModel model) {
        if (model == null) return false;
        return modelOverridesModelDataCache.computeIfAbsent(model.getClass(), cls -> {
            if (cls == net.minecraft.client.resources.model.SimpleBakedModel.class
                    || cls == net.minecraft.client.resources.model.MultiPartBakedModel.class
                    || cls == net.minecraft.client.resources.model.WeightedBakedModel.class) {
                return false;
            }
            try {
                var m = cls.getMethod(
                        "getModelData",
                        BlockAndTintGetter.class,
                        BlockPos.class,
                        BlockState.class,
                        ModelData.class);
                return m.getDeclaringClass() != BASE_GET_MODEL_DATA_DECLARING_CLASS;
            } catch (NoSuchMethodException e) {
                return false;
            }
        });
    }

    // Both body passes see the same immutable block states. Do not retain per-carriage
    // payloads or cache results of external hooks, which may change independently.
    public void prepareCarriageStates(Map<Cell, BlockStateData> cells) {
        var table = carriageStates;
        if (table == null || table.size() >= BlockStates.MAX_ENTRIES) return;
        for (var raw : cells.values()) {
            if (raw != null && raw.blockId().isHexie() && raw.payload().isEmpty()) {
                carriageState(raw, table);
            }
        }
    }

    private boolean joins(JoinedPanel panel, BlockStateData neighbor) {
        if (neighbor == null || neighbor.isAir() || !neighbor.blockId().isHexie()) return false;
        CarriageState next = carriageState(neighbor);
        return panel.joins(next.panel()) && !next.state().isAir() && next.state().getRenderShape() != RenderShape.INVISIBLE;
    }

    private CarriageState carriageState(BlockStateData raw) {
        return carriageState(raw, carriageStates);
    }

    private CarriageState carriageState(BlockStateData raw, ConcurrentHashMap<BlockStateData, CarriageState> table) {
        boolean reusable = table != null && raw.blockId().isHexie() && raw.payload().isEmpty();
        if (reusable) {
            CarriageState known = table.get(raw);
            if (known != null) return known;
        }
        BlockState state = blockStates.resolve(normalizeCarriageBodyState(raw));
        boolean dynamic = CarriageDynamicVisualEmitter.isDynamicallyReplacedInBody(raw);
        CarriageState resolved = modelState(state, dynamic, raw.blockId().isHexie());
        if (reusable && table.size() < BlockStates.MAX_ENTRIES) table.putIfAbsent(raw, resolved);
        return resolved;
    }

    private CarriageState modelState(BlockState state, boolean dynamic, boolean local) {
        CompiledMesh mesh = !dynamic && instancedStates.contains(state) ? blockStateMeshCache.get(state) : null;
        String key = mesh == null ? null : canonicalBlockStateKey(state);
        return new CarriageState(state, dynamic, key, mesh,
                mesh == null || !local ? null : panelModels.get(mesh));
    }

    private static BlockStateData normalizeCarriageBodyState(BlockStateData b) {
        if (!b.blockId().isHexie()) {
            var hook = willow.train.hexie.running.coupler.CouplerCatalog.instance().resolveExternal(b).orElse(null);
            if (hook != null) return hook.fixedState(); // Preserve BE payloads for copycat materials.
        }
        if (b.properties().containsKey("assembled")
                || (b.blockId().isHexie() && EndFaceDeformEmitter.isSupportedEndFace(b.blockId().path()))) {
            return "true".equals(b.properties().get("assembled")) ? b : b.withProperty("assembled", "true");
        }
        return b;
    }

    /** Lighting and mesh assembly see the same properties. Never retain entity payloads or a level here. */
    static final class BlockStates {
        private static final int MAX_ENTRIES = 8192;
        private final ConcurrentHashMap<BlockStateData, BlockState> states = new ConcurrentHashMap<>(256);

        BlockState resolve(BlockStateData data) {
            if (data == null || data.isAir()) return Blocks.AIR.defaultBlockState();
            var key = data.withoutPayload();
            BlockState known = states.get(key);
            if (known != null) return known;
            BlockState resolved = BlockStateCodec.resolve(key);
            if (resolved == null) return Blocks.AIR.defaultBlockState();
            if (states.size() < MAX_ENTRIES) states.putIfAbsent(key, resolved);
            return resolved;
        }
    }

    /** Compiles a pre-baked list of {@link BakedQuad}s into a canonical {@link CompiledMesh} for unified MDI rendering. */
    public static CompiledMesh compileBakedQuads(List<BakedQuad> quads, String materialId, boolean translucent) {
        if (quads == null || quads.isEmpty()) return CompiledMesh.EMPTY;
        List<CompiledMesh.Tri> tris = new ArrayList<>(quads.size() * 2);
        int faceId = 0;
        for (int i = 0, n = quads.size(); i < n; i++) {
            BakedQuad q = quads.get(i);
            if (q == null) continue;
            faceId = unpackQuad(q, 0.0, 0.0, 0.0, materialId, translucent, 0, false, 0xFFFFFFFF, faceId, tris);
        }
        if (tris.isEmpty()) return CompiledMesh.EMPTY;
        CompiledMesh mesh = CompiledMesh.bake(tris);
        IndexedLodMesh.prewarmAsync(mesh);
        return mesh;
    }

    public CompiledMesh compileBlockStateModel(BakedModel model, BlockState state, ModelData modelData) {
        if (model == null || state == null) return CompiledMesh.EMPTY;
        return compile(ModelFaces.block(model, state, modelData));
    }

    public CompiledMesh compileSingleWorldBlock(BlockAndTintGetter region, BlockPos pos, BlockState state,
                                                BakedModel model, ModelData modelData, RenderType layer) {
        if (state == null) return CompiledMesh.EMPTY;
        for (CustomBlockCompiler custom : customBlockCompilers) {
            CompiledMesh cm = custom.tryCompile(region, pos, state, layer);
            if (cm != null && !cm.isEmpty()) return cm.canonicalize();
        }
        if (model == null) return CompiledMesh.EMPTY;
        if (model instanceof StaticShellModel ssm) {
            model = ssm.originalModel();
        }
        Minecraft mc = Minecraft.getInstance();
        BlockColors colors = mc != null ? mc.getBlockColors() : null;
        RandomSource rand = RandomSource.create(state.getSeed(pos));
        String mat = materialForRenderType(layer);
        boolean translucent = mat.endsWith(":translucent");
        List<CompiledMesh.Tri> tris = new ArrayList<>(24);
        int faceId = 0;
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
        for (int side = -1; side < SIDES.length; side++) {
            Direction dir = side < 0 ? null : SIDES[side];
            // D3-04: cull hidden internal faces adjacent to opaque neighbors verbatim to Minecraft chunk meshing.
            if (dir != null && region != null
                    && !Block.shouldRenderFace(state, region, pos, dir, neighborPos.setWithOffset(pos, dir))) {
                continue;
            }
            rand.setSeed(state.getSeed(pos));
            for (BakedQuad q : model.getQuads(state, dir, rand, modelData, layer)) {
                int argb = quadArgb(colors, state, region, pos, q);
                faceId = unpackQuad(q, 0, 0, 0, mat, translucent, 0, false, argb, faceId, tris);
            }
        }
        return tris.isEmpty() ? CompiledMesh.EMPTY : internCompiledMesh(CompiledMesh.bake(tris));
    }

    /**
     * Compiles a connected multi-cell world cutout cluster into a single cluster-origin-relative
     * {@link CompiledMesh} ({@code D3-10}) with {@link Block#shouldRenderFace} face culling ({@code D3-04})
     * and unculled {@link StickerModifiedModelCache#BACK_PROBE_MATERIAL} depth probes for solid-backed walls.
     */
    public CompiledMesh compileWorldClusterHost(
            ClientLevel level,
            BlockPos origin,
            Set<BlockPos> cells,
            List<OpeningCutoutController.WindowOpening> openings) {
        if (level == null || origin == null || cells == null || cells.isEmpty()) {
            return CompiledMesh.EMPTY;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getBlockRenderer() == null) return CompiledMesh.EMPTY;
        BlockColors colors = mc.getBlockColors();

        EnumSet<Direction> backProbeDirs = EnumSet.noneOf(Direction.class);
        Map<BlockPos, Integer> windowAxes = new HashMap<>();
        if (openings != null) {
            for (int i = 0, n = openings.size(); i < n; i++) {
                backProbeDirs.add(indexWindowAxis(windowAxes, null, openings.get(i)));
            }
        }

        List<CompiledMesh.Tri> tris = new ArrayList<>(cells.size() * 24);
        int faceId = 0;
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
        boolean cacheable = true;

        for (BlockPos bp : cells) {
            BlockState state = level.getBlockState(bp);
            if (state.isAir()) continue;
            int ox = bp.getX() - origin.getX();
            int oy = bp.getY() - origin.getY();
            int oz = bp.getZ() - origin.getZ();
            var sourceCell = new StructureRevision.Cell(ox, oy, oz);

            // Custom procedural blocks (e.g. FreePaintPanelBlock with RenderShape.INVISIBLE)
            boolean emittedCustom = false;
            for (CustomBlockCompiler custom : customBlockCompilers) {
                CompiledMesh cm = custom.tryCompile(level, bp, state, RenderType.solid());
                if (cm == null || cm.isEmpty()) {
                    cm = custom.tryCompile(level, bp, state, RenderType.cutout());
                }
                if (cm != null && !cm.isEmpty()) {
                    cacheable &= cm.diskCacheable();
                    CompiledMesh local = cm.transform(new Pose(new Vec(ox, oy, oz), 0, 0, 0, 1), sourceCell);
                    tris.addAll(local.triangles());
                    emittedCustom = true;
                    break;
                }
            }
            if (emittedCustom || state.getRenderShape() == RenderShape.INVISIBLE) continue;

            BakedModel model = mc.getBlockRenderer().getBlockModel(state);
            if (model instanceof StaticShellModel ssm) {
                model = ssm.originalModel();
            }
            if (model == null) continue;
            long seed = state.getSeed(bp);
            RandomSource rand = RandomSource.create(seed);
            ModelData modelData = model.getModelData(level, bp, state, level.getModelData(bp));
            if (modelData == null) modelData = ModelData.EMPTY;

            var layers = BlockModelLayers.resolve(model, state, rand, modelData);

            int probedBackMask = 0;
            for (RenderType layer : layers) {
                String mat = materialForRenderType(layer);
                boolean translucent = mat.endsWith(":translucent");
                int culledMask = 0;

                for (Direction dir : SIDES) {
                    neighborPos.setWithOffset(bp, dir);
                    if (!Block.shouldRenderFace(state, level, bp, dir, neighborPos)
                            && !(cells.contains(neighborPos) && CarriageModelView.exposeWindowFace(windowAxes, bp, dir, neighborPos))) {
                        culledMask |= (1 << dir.ordinal());
                        continue;
                    }
                    rand.setSeed(seed);
                    for (BakedQuad q : model.getQuads(state, dir, rand, modelData, layer)) {
                        int argb = quadArgb(colors, state, level, bp, q);
                        faceId = BakedQuadCompiler.unpackQuad(q, ox, oy, oz, mat, translucent,
                                0, false, argb, faceId, tris, sourceCell);
                    }
                }
                rand.setSeed(seed);
                for (BakedQuad q : model.getQuads(state, null, rand, modelData, layer)) {
                    int argb = quadArgb(colors, state, level, bp, q);
                    faceId = BakedQuadCompiler.unpackQuad(q, ox, oy, oz, mat, translucent,
                            0, false, argb, faceId, tris, sourceCell);
                }

                // Inject unculled back-depth slab probes ONLY on exterior cluster back faces backed by non-cluster solids
                for (Direction backDir : backProbeDirs) {
                    int bit = 1 << backDir.ordinal();
                    if ((culledMask & bit) == 0 || (probedBackMask & bit) != 0) continue;
                    neighborPos.setWithOffset(bp, backDir);
                    if (cells.contains(neighborPos)) continue;
                    probedBackMask |= bit;
                    rand.setSeed(seed);
                    List<BakedQuad> backQuads = model.getQuads(state, backDir, rand, modelData, layer);
                    if (backQuads.isEmpty() && layer != RenderType.solid()) {
                        rand.setSeed(seed);
                        backQuads = model.getQuads(state, backDir, rand, modelData, RenderType.solid());
                    }
                    for (BakedQuad q : backQuads) {
                        faceId = BakedQuadCompiler.unpackQuad(q, ox, oy, oz, StickerModifiedModelCache.BACK_PROBE_MATERIAL,
                                false, 0, false, 0xFFFFFFFF, faceId, tris, sourceCell);
                    }
                }
            }
        }
        CompiledMesh result = CompiledMesh.bake(tris);
        return cacheable ? internCompiledMesh(result) : result.withoutDiskCache();
    }

    public boolean isHeXieBlock(Block block) {
        Boolean known = hexieBlockCache.get(block);
        if (known != null) return known;
        return hexieBlockCache.computeIfAbsent(block, b -> {
            ResourceLocation key = BuiltInRegistries.BLOCK.getKey(b);
            return key != null && HexieCore.MOD_ID.equals(key.getNamespace());
        });
    }

    /** Queue only states already encountered on the client thread. Visible sections
     * still call compileOpaqueShadowTris directly, including on the very first frame. */
    public void queueBlockShadow(BlockState state) {
        if (prepareShadows && pendingShadows.size() < 512 && !state.isAir()
                && !isShellBlock(state.getBlock()) && isHeXieBlock(state.getBlock())
                && !opaqueShadowCache.containsKey(state)) {
            pendingShadows.add(state);
        }
    }

    void prepareBlockShadows(boolean enabled) {
        prepareShadows = enabled;
        if (!enabled) {
            if (!pendingShadows.isEmpty()) pendingShadows.clear();
            return;
        }
        if (pendingShadows.isEmpty()) return;
        long start = System.nanoTime();
        do {
            BlockState state = pendingShadows.removeFirst();
            if (!opaqueShadowCache.containsKey(state) && usesCachedModelShadow(state)) {
                compileOpaqueShadowTris(state);
            }
        } while (!pendingShadows.isEmpty() && System.nanoTime() - start < 400_000L);
    }

    public boolean usesCachedModelShadow(BlockState state) {
        // Most terrain belongs to other namespaces. Do not query its model on every voxel.
        if (state == null || !isHeXieBlock(state.getBlock())) return false;
        if (state.isAir() || state.getRenderShape() == RenderShape.INVISIBLE) return false;
        if (state.canOcclude() && Block.isShapeFullBlock(state.getOcclusionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO))) {
            return false;
        }
        return true;
    }

    public double ceilingEmitterOffsetY(BlockState state) {
        if (state == null || state.isAir() || !isHeXieBlock(state.getBlock())) return Double.NaN;
        return ceilingEmitterCache.computeIfAbsent(state, st -> {
            if (st.getLightEmission(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) <= 0) {
                return Double.NaN;
            }
            List<CompiledMesh.Tri> tris = compileOpaqueShadowTris(st);
            double areaY = 0.0, maxY = 0.0, minUpperY = 1.0;
            for (var t : tris) {
                Vec e1 = t.b().pos().minus(t.a().pos());
                Vec e2 = t.c().pos().minus(t.a().pos());
                Vec cr = e1.cross(e2);
                areaY += Math.abs(cr.y()) * 0.5;
                double tMinY = Math.min(t.a().pos().y(), Math.min(t.b().pos().y(), t.c().pos().y()));
                double tMaxY = Math.max(t.a().pos().y(), Math.max(t.b().pos().y(), t.c().pos().y()));
                maxY = Math.max(maxY, tMaxY);
                if ((tMinY + tMaxY) * 0.5 >= 0.45) {
                    minUpperY = Math.min(minUpperY, tMinY);
                }
            }
            if (maxY >= 0.72 && (areaY * 0.5) >= 0.42) {
                return Math.clamp(minUpperY - 0.28, 0.20, 0.72);
            }
            return Double.NaN;
        });
    }

    public List<CompiledMesh.Tri> compileOpaqueShadowTris(BlockState state) {
        if (state == null) return List.of();
        return opaqueShadowCache.computeIfAbsent(state, st -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getBlockRenderer() == null) return List.of();
            BakedModel model = mc.getBlockRenderer().getBlockModel(st);
            if (model == null) return List.of();
            RandomSource rand = RandomSource.create(42L);
            List<CompiledMesh.Tri> raw = new ArrayList<>(32);
            int faceId = 0;
            var renderTypes = model.getRenderTypes(st, rand, ModelData.EMPTY);
            boolean anyLayer = false;
            for (RenderType layer : renderTypes) {
                anyLayer = true;
                for (int side = -1; side < SIDES.length; side++) {
                    rand.setSeed(42L);
                    Direction dir = side < 0 ? null : SIDES[side];
                    for (BakedQuad q : model.getQuads(st, dir, rand, ModelData.EMPTY, layer)) {
                        faceId = unpackQuad(q, 0.0, 0.0, 0.0, "atlas:blocks", false, 224, true, 0xFFFFFFFF, faceId, raw);
                    }
                }
            }
            if (!anyLayer) {
                for (int side = -1; side < SIDES.length; side++) {
                    rand.setSeed(42L);
                    Direction dir = side < 0 ? null : SIDES[side];
                    for (BakedQuad q : model.getQuads(st, dir, rand, ModelData.EMPTY, null)) {
                        faceId = unpackQuad(q, 0.0, 0.0, 0.0, "atlas:blocks", false, 224, true, 0xFFFFFFFF, faceId, raw);
                    }
                }
            }
            if (raw.isEmpty()) return List.of();
            Set<TriKey> seen = new HashSet<>(raw.size());
            List<CompiledMesh.Tri> dedup = new ArrayList<>(raw.size());
            for (var t : raw) {
                if (t.area2() < MIN_SHADOW_AREA2) continue;
                if (seen.add(TriKey.of(t))) dedup.add(t);
            }
            if (dedup.size() > MAX_SHADOW_TRIS_PER_STATE) {
                dedup.sort(Comparator.comparingDouble(CompiledMesh.Tri::area2).reversed());
                return List.copyOf(dedup.subList(0, MAX_SHADOW_TRIS_PER_STATE));
            }
            return dedup.isEmpty() ? List.of() : List.copyOf(dedup);
        });
    }

    private record TriKey(long v0, long v1, long v2) {
        static TriKey of(CompiledMesh.Tri t) {
            long a = quant(t.a().pos());
            long b = quant(t.b().pos());
            long c = quant(t.c().pos());
            if (a > b) { long tmp = a; a = b; b = tmp; }
            if (b > c) { long tmp = b; b = c; c = tmp; }
            if (a > b) { long tmp = a; a = b; b = tmp; }
            return new TriKey(a, b, c);
        }

        private static long quant(Vec v) {
            long x = Math.round(v.x() * 256.0) & 0x1FFFFFL;
            long y = Math.round(v.y() * 256.0) & 0x1FFFFFL;
            long z = Math.round(v.z() * 256.0) & 0x1FFFFFL;
            return (x << 42) | (y << 21) | z;
        }
    }

    private static int quadArgb(BlockColors colors, BlockState state, BlockAndTintGetter region, BlockPos pos, BakedQuad q) {
        if (!q.isTinted() || colors == null) return 0xFFFFFFFF;
        int rgb = colors.getColor(state, region, pos, q.getTintIndex());
        return rgb == -1 ? 0xFFFFFFFF : (0xFF000000 | (rgb & 0x00FFFFFF));
    }

    public static String materialForRenderType(RenderType layer) {
        if (layer == RenderType.translucent() || layer == RenderType.tripwire()) return "atlas:blocks:translucent";
        if (layer == RenderType.cutout() || layer == RenderType.cutoutMipped()) return "atlas:blocks:cutout";
        return "atlas:blocks";
    }

    public static int unpackQuad(BakedQuad q, double ox, double oy, double oz,
                                 String materialId, boolean translucent, int alphaThreshold,
                                 boolean shadowOnly, int argb,
                                 int nextFaceId, List<CompiledMesh.Tri> out) {
        return BakedQuadCompiler.unpackQuad(q, ox, oy, oz, materialId, translucent, alphaThreshold,
                shadowOnly, argb, nextFaceId, out, null);
    }
}
