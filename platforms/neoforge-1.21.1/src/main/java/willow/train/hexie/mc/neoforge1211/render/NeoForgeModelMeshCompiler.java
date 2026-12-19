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
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.part.DoorRenderEmitter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.mc.neoforge1211.running.BogeyTopModel;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.ProceduralMeshSpec;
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
        long sum;
        long xor;
        int shared;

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
                                 JoinedPanel panel) {}

    private final Map<String, CompiledMesh> explicitMeshes = new ConcurrentHashMap<>();
    private final Map<String, Long> explicitMeshRevisions = new ConcurrentHashMap<>();
    private static final String[] MODEL_LAYERS = {"", "|layer=cutout", "|layer=solid", "|layer=translucent"};
    private final Set<String> sessionProceduralIds = ConcurrentHashMap.newKeySet();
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
    private final Map<BlockState, int[]> blockStateTintIndicesCache = new ConcurrentHashMap<>();
    private final Map<BlockState, String> canonicalBlockStateKeyCache = new ConcurrentHashMap<>();
    /** Global geometry+UV+material content-hash deduplication across ALL blocks/states/models. */
    private final Map<MeshDiskCache.MeshKey, CompiledMesh> canonicalMeshByContent = new ConcurrentHashMap<>(1024);
    private final Map<CompiledMesh, String> canonicalModelKeyByMesh = Collections.synchronizedMap(new IdentityHashMap<>(1024));
    private final Map<Long, CompiledMesh> compiledByBlockFp = new ConcurrentHashMap<>(1024);
    private final Map<Class<?>, Boolean> modelOverridesModelDataCache = new ConcurrentHashMap<>();
    /** Content-addressable shared face-culled low-poly/special carriage batches (deduplicated across identical cars). */
    private final Map<String, CompiledMesh> sharedCarriageBatchCache = new ConcurrentHashMap<>();
    private final Map<Long, String> carriageKeys = new java.util.HashMap<>();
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
        explicitMeshRevisions.remove(geometryId);
        sessionProceduralIds.remove(geometryId);
        if (mesh == null || mesh.isEmpty()) {
            explicitMeshes.remove(geometryId);
        } else {
            explicitMeshes.put(geometryId, mesh);
            IndexedLodMesh.prewarmAsync(mesh);
        }
        resolvedModelCache.remove(geometryId);
        for (String suffix : MODEL_LAYERS) invalidatePart(geometryId + suffix);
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
        Long prevRev = explicitMeshRevisions.get(geometryId);
        if (prevRev != null && prevRev.longValue() == revision) {
            CompiledMesh existing = explicitMeshes.get(geometryId);
            if (existing != null && !existing.isEmpty()) {
                return true;
            }
        }
        if (!isPersistableProceduralGeomId(geometryId)) return false;
        long[] key = MeshDiskCache.compiledKeyHash(geometryId, revision);
        CompiledMesh restored = MeshDiskCache.loadCompiled(key[0], key[1]);
        if (restored == null || restored.isEmpty()) return false;
        IndexedLodMesh.prewarmAsync(restored);
        explicitMeshes.put(geometryId, restored);
        explicitMeshRevisions.put(geometryId, revision);
        resolvedModelCache.remove(geometryId);
        for (String suffix : MODEL_LAYERS) invalidatePart(geometryId + suffix);
        return true;
    }

    /**
     * Authoritative revision-keyed registration for {@code :core} {@link ProceduralMeshSpec}s
     * (FreePaint panels/roofs/omni/section/carriage batches, ModelWorkbench, world decals, electric fence doors):
     * skips recompilation and preserves {@link CompiledMesh} identity (keeping {@code SHARED_GPU_MESHES}
     * and {@link IndexedLodMesh} / {@code MeshDiskCache} 100% warm) whenever {@code revision()} is unchanged,
     * and persists content-addressed custom meshes in the shared model cache.
     */
    public CompiledMesh registerProceduralMesh(ProceduralMeshSpec spec) {
        if (spec == null || spec.geometryId() == null || spec.geometryId().isBlank()) return CompiledMesh.EMPTY;
        String gid = spec.geometryId();
        boolean cacheable = canCacheIndexedGeometry(spec);
        long rev = spec.revision();
        Long prevRev = explicitMeshRevisions.get(gid);
        if (prevRev != null && prevRev.longValue() == rev) {
            CompiledMesh existing = explicitMeshes.get(gid);
            if (existing != null && existing.diskCacheable() == cacheable) {
                return existing;
            }
        }
        boolean persistable = cacheable && isPersistableProceduralGeomId(gid);
        long[] diskKey = persistable ? MeshDiskCache.compiledKeyHash(gid, rev) : null;
        CompiledMesh mesh = diskKey != null ? MeshDiskCache.loadCompiled(diskKey[0], diskKey[1]) : null;
        boolean restoredFromDisk = mesh != null && !mesh.isEmpty();
        if (!restoredFromDisk) {
            mesh = fromProceduralMesh(spec);
        }
        if (persistable) sessionProceduralIds.remove(gid);
        else if (!mesh.isEmpty()) sessionProceduralIds.add(gid);
        if (mesh == null || mesh.isEmpty()) {
            explicitMeshes.remove(gid);
            explicitMeshRevisions.remove(gid);
            mesh = CompiledMesh.EMPTY;
        } else {
            if (diskKey != null && !restoredFromDisk) {
                mesh = MeshDiskCache.saveCompiledAsync(diskKey[0], diskKey[1], mesh);
            }
            explicitMeshes.put(gid, mesh);
            explicitMeshRevisions.put(gid, rev);
            IndexedLodMesh.prewarmAsync(mesh);
        }
        resolvedModelCache.remove(gid);
        for (String suffix : MODEL_LAYERS) invalidatePart(gid + suffix);
        return mesh;
    }

    public void invalidateModelCaches() {
        explicitMeshRevisions.clear();
        resolvedModelCache.clear();
        partTriangleCache.clear();
        pickSurfaces.clear();
        carriageStates = null;
        panelModels = Map.of();
        instancedStates.clear();
        blockStateMeshCache.clear();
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
    private void retire(String key) {
        if (key == null || carriageKeys.containsValue(key)) return;
        CompiledMesh previous = sharedCarriageBatchCache.remove(key);
        if (previous == null || previous.retainedTriangleCount() > MAX_DEPARTED_FACES) return;
        departed.putLast(key, new Departed(new SoftReference<>(previous), System.nanoTime()));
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
        String old = carriageKeys.put(groupId, key);
        if (!key.equals(old)) retire(old);
        departed.remove(key);
        CompiledMesh previous = sharedCarriageBatchCache.putIfAbsent(key, mesh);
        return previous == null ? mesh : previous;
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

    public void clearSessionProceduralMeshes(java.util.function.Consumer<String> unregister) {
        for (String id : sessionProceduralIds) {
            explicitMeshRevisions.remove(id);
            explicitMeshes.remove(id);
            resolvedModelCache.remove(id);
            for (String suffix : MODEL_LAYERS) {
                String key = id + suffix;
                invalidatePart(key);
                unregister.accept(key);
            }
        }
        sessionProceduralIds.clear();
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
            if (source != null) th = mixFp(th, BlockPos.asLong(source.x(), source.y(), source.z()));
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
        private final RandomSource random = RandomSource.create(42L);
        private final List<FaceBatch> batches = new ArrayList<>(7);
        private String fallbackMaterial;
        private int untintedFaces;
        private int[] tints = EMPTY_INT_ARRAY;
        private int[] palette;

        private ModelFaces(BakedModel model, BlockState state, ModelData data) {
            this.model = model;
            this.state = state;
            this.data = data;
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
            for (int i = -1; i < SIDES.length; i++) {
                random.setSeed(42L);
                Direction side = i < 0 ? null : SIDES[i];
                var quads = model.getQuads(state, side, random, data, layer);
                if (quads.isEmpty()) continue;
                for (BakedQuad quad : quads) {
                    if (seen != null && !seen.add(quad)) return false;
                    if (state == null) continue;
                    if (quad.isTinted()) {
                        recordTint(quad.getTintIndex());
                    } else if (layer != null && side != null) {
                        untintedFaces |= 1 << i;
                    }
                }
                batches.add(new FaceBatch(side, material, List.copyOf(quads)));
            }
            return true;
        }

        private boolean useFallback() {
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

        int emit(List<CompiledMesh.Tri> triangles, int faceId) {
            for (FaceBatch batch : batches) {
                boolean translucent = batch.translucent();
                for (BakedQuad quad : batch.quads()) {
                    Direction dir = batch.side() == null ? quad.getDirection() : batch.side();
                    boolean overlay = quad.isTinted() && dir != null && (untintedFaces & (1 << dir.ordinal())) != 0;
                    faceId = unpackQuad(quad,
                            overlay ? dir.getStepX() * 5e-4 : 0,
                            overlay ? dir.getStepY() * 5e-4 : 0,
                            overlay ? dir.getStepZ() * 5e-4 : 0,
                            batch.material(), translucent, 0, false, color(quad), faceId, triangles);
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
        int faceId = faces.emit(triangles, 0);
        if (triangles.isEmpty() && faces.useFallback()) faces.emit(triangles, faceId);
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

    private String resolvedCacheKey(String geometryId, String materialHint) {
        boolean ignoreLayerHint = geometryId.startsWith("block:")
                || geometryId.startsWith("blockstate:")
                || keyedBlockStates.containsKey(geometryId);
        String layerSuffix = (!ignoreLayerHint
                && ("translucent".equals(materialHint) || "cutout".equals(materialHint) || "solid".equals(materialHint)))
                ? ("|layer=" + materialHint) : "";
        return geometryId + layerSuffix;
    }

    /**
     * Resolves a {@code geometryId} with an optional material/layer hint ({@code "cutout"},
     * {@code "translucent"}, {@code "solid"}) so co-located partial models such as door body/glass
     * preserve their exact render layer.
     */
    public CompiledMesh resolvePartMesh(String geometryId, String materialHint) {
        if (geometryId == null || geometryId.isBlank()) return CompiledMesh.EMPTY;
        CompiledMesh explicit = explicitMeshes.get(geometryId);
        if (explicit != null) return explicit;
        // Block-state / default-block meshes compile all model render layers independent of materialHint,
        // so share the exact pre-warmed key without appending "|layer=..." to avoid 100% first-render misses.
        boolean ignoreLayerHint = geometryId.startsWith("block:")
                || geometryId.startsWith("blockstate:")
                || keyedBlockStates.containsKey(geometryId);
        String cacheKey = resolvedCacheKey(geometryId, materialHint);
        CompiledMesh cached = resolvedModelCache.get(cacheKey);
        if (cached != null) return cached;
        CompiledMesh compiled = compileByGeometryId(geometryId, ignoreLayerHint ? null : materialHint);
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
                    Property<?> prop = block.getStateDefinition().getProperty(key);
                    if (prop != null) {
                        state = applyProp(state, prop, val);
                    }
                }
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProp(BlockState state, Property<T> prop, String val) {
        return prop.getValue(val).map(v -> state.setValue(prop, v)).orElse(state);
    }

    public CompiledMesh compileStandaloneModel(BakedModel model) {
        return compileStandaloneModel(model, null);
    }

    public CompiledMesh compileStandaloneModel(BakedModel model, String materialHint) {
        return model == null ? CompiledMesh.EMPTY : compile(ModelFaces.standalone(model, materialHint));
    }

    /**
     * Compiles all static body blocks of a moving carriage inside a full virtual {@link BlockAndTintGetter}
     * with reconstructed client-side {@link BlockEntity} instances (for Create Copycat, FramedBlocks, etc.),
     * real neighbor-aware {@link ModelData} (for CTM / connected textures / Copycat appearance),
     * {@link Block#shouldRenderFace} internal-face culling against static neighbors, and biome tinting
     * locked to the carriage's assembled anchor coordinate {@code assembledAnchorPos}.
     */
    private static volatile java.util.function.Predicate<BlockState> externalDynamicBlockFilter;
    private static volatile java.util.function.UnaryOperator<BlockState> externalBlockStateTransform;

    /** Registers an optional predicate excluding externally-rendered dynamic blocks from static carriage meshes. */
    public static void setExternalDynamicBlockFilter(java.util.function.Predicate<BlockState> filter) {
        externalDynamicBlockFilter = filter;
    }

    /** Registers an optional state transform (e.g. hiding Create sliding door leaves rendered by actors). */
    public static void setExternalBlockStateTransform(java.util.function.UnaryOperator<BlockState> transform) {
        externalBlockStateTransform = transform;
    }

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
        if (next.shared > 0) {
            if (layouts.size() == 16) layouts.removeFirst();
            layouts.add(next);
        }
    }

    private CompiledCarriageBody assembleBody(long bodyGroupId, ClientLevel level, BlockPos assembledAnchorPos,
            Map<Cell, BlockStateData> cells, BodyInstanceSink instances, LayoutPlan plan, LayoutPlan building,
            Map<BlockPos, Integer> windowAxes) {
        if (cells == null || cells.isEmpty()) {
            return new CompiledCarriageBody(CompiledMesh.EMPTY, null);
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getBlockRenderer() == null) {
            return new CompiledCarriageBody(CompiledMesh.EMPTY, null);
        }
        BlockColors colors = mc.getBlockColors();
        var extFilter = externalDynamicBlockFilter;
        var extTransform = externalBlockStateTransform;

        boolean preparing = building != null && instances == null;
        List<SpecialCarriageCell> batchedCells = preparing ? List.of()
                : new ArrayList<>(instances == null ? cells.size() : 8);
        BiomeAnchorTintGetter biomeTintGetter = null;
        long batchH1 = 0xCBF29CE484222325L;
        long batchH2 = 0x9E3779B97F4A7C15L;
        int batchedCount = 0;

        if (plan != null) {
            batchH1 += plan.sum;
            batchH2 ^= plan.xor;
            batchedCount = plan.shared;
        }
        var scan = plan == null ? cells.entrySet().iterator() : null;
        for (int i = 0; scan != null ? scan.hasNext() : i < plan.order.size(); i++) {
            Cell c;
            BlockStateData raw;
            if (plan == null) {
                var entry = scan.next();
                c = entry.getKey();
                raw = entry.getValue();
            } else {
                Placement part = plan.order.get(i);
                if (part.deferred() == null) {
                    instances.add(part.model(), part.mesh());
                    continue;
                }
                c = part.deferred();
                raw = cells.get(c);
            }
            if (raw == null || raw.isAir()) continue;
            boolean isHexie = raw.blockId().isHexie();
            if (building != null && !isHexie) {
                building.order.add(new Placement(c));
                if (preparing) continue;
            }
            CarriageState cell = carriageState(raw);
            if (cell.dynamic()) continue;
            BlockState state = cell.state();
            if (state == null || state.isAir()) continue;

            if (!isHexie) {
                if (extTransform != null) {
                    BlockState transformed = extTransform.apply(state);
                    if (transformed != null) state = transformed;
                }
                if (extFilter != null && extFilter.test(state)) {
                    continue;
                }
            }
            if (state.getRenderShape() == RenderShape.INVISIBLE) continue;

            BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
            batchedCount++;

            // Order-independent 128-bit structural + payload + biome-tint fingerprint so identical
            // fixed carriages on 8/16-car trains share ONE face-culled CompiledMesh & ONE GPU VBO/IBO!
            long ch = mixHash64(pos.asLong() ^ (Block.getId(state) * 0x9E3779B97F4A7C15L));
            if (raw.payload().isPresent()) {
                ch = mixHash64(ch ^ (raw.payload().get().hashCode() * 0xBF58476D1CE4E5B9L));
            }
            // The uncut host depends only on which cells need their hidden faces retained.
            if (!windowAxes.isEmpty()) {
                int axes = windowAxes.getOrDefault(pos, 0);
                if (axes != 0) ch = mixFp(ch, axes);
            }
            // Keep all neighbours in the key even if their geometry is already resident.
            CompiledMesh resident = instances != null || preparing ? cell.resident() : null;
            if (instances != null && state != cell.state()) {
                resident = instancedStates.contains(state) ? blockStateMeshCache.get(state) : null;
            }
            if (resident != null) {
                String key = state == cell.state() ? cell.key() : canonicalBlockStateKey(state);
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
                if (building != null && isHexie) {
                    building.order.add(new Placement(null, ref, resident));
                    building.sum += ch;
                    building.xor ^= Long.rotateLeft(ch, 27);
                    building.shared++;
                }
            } else {
                if (building != null && isHexie) building.order.add(new Placement(c));
                if (preparing) continue;
                batchedCells.add(new SpecialCarriageCell(pos, raw, state));
            }
            if (resident == null && level != null && colors != null) {
                int[] tintIndices = blockStateTintIndicesCache.get(state);
                if (tintIndices == null && !isHexie) {
                    BakedModel m = mc.getBlockRenderer().getBlockModel(state);
                    tintIndices = collectBlockTintIndices(m, state, ModelData.EMPTY);
                    blockStateTintIndicesCache.putIfAbsent(state, tintIndices);
                }
                if (tintIndices != null && tintIndices.length > 0) {
                    if (biomeTintGetter == null) {
                        biomeTintGetter = new BiomeAnchorTintGetter(level, assembledAnchorPos);
                    }
                    for (int ti = 0; ti < tintIndices.length; ti++) {
                        ch = mixHash64(ch ^ colors.getColor(state, biomeTintGetter, pos, tintIndices[ti]));
                    }
                } else if (!isHexie && raw.payload().isPresent() && state.getBlock() instanceof EntityBlock) {
                    if (biomeTintGetter == null) {
                        biomeTintGetter = new BiomeAnchorTintGetter(level, assembledAnchorPos);
                    }
                    ch = mixHash64(ch ^ colors.getColor(state, biomeTintGetter, pos, 0));
                }
            }
            batchH1 += ch;
            batchH2 ^= Long.rotateLeft(ch, 27);
        }

        if (batchedCells.isEmpty()) {
            return new CompiledCarriageBody(CompiledMesh.EMPTY, null);
        }

        batchH1 = mixHash64(batchH1 ^ ((long) batchedCount << 32) ^ modelGeneration.get());
        batchH2 = mixHash64(batchH2 ^ (batchedCount * 0x94D049BB133111EBL) ^ batchedCells.size());
        String batchKey = "carriage_body:" + Long.toUnsignedString(batchH1, 16)
                + "_" + Long.toUnsignedString(batchH2, 16);

        CompiledMesh mesh = sharedCarriageBatchCache.get(batchKey);
        // The last live owner releases this mesh and all GPU slots. If its CPU triangles still
        // exist, reuse them only after checking the current hooks, neighborhood and biome tint.
        if (mesh == null && level != null) mesh = recentCarriageBatch(batchKey);
        if (mesh == null) {
            mesh = compileCarriageSpecialCells(
                    mc, colors, level, assembledAnchorPos, cells, batchedCells, extFilter, extTransform, windowAxes);
        }
        if (level != null && !mesh.isEmpty()) {
            mesh = retainCarriageBatch(bodyGroupId, batchKey, mesh);
        }
        // A null sink requests a complete shell for cutting. Only the finished
        // cut is drawn, and the engine schedules its indices. A later uncut user
        // can still request the original shell from either cache.
        if (instances != null && dev.hexie.renderer.neoforge.HexieClient.usesIndexedMeshes()) {
            IndexedLodMesh.prewarmAsync(mesh);
        }
        return new CompiledCarriageBody(mesh, mesh.isEmpty() ? null : batchKey);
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

    // A window needs its own back face for thickness and the adjacent solid's face to close the hole.
    private static boolean exposeWindowFace(Map<BlockPos, Integer> windowAxes, BlockPos pos,
                                            Direction side, BlockPos neighbor) {
        if (windowAxes.isEmpty()) return false;
        int axes = windowAxes.getOrDefault(pos, 0) | windowAxes.getOrDefault(neighbor, 0);
        return (axes & (1 << side.getAxis().ordinal())) != 0;
    }

    private CompiledMesh compileCarriageSpecialCells(
            Minecraft mc,
            BlockColors colors,
            ClientLevel level,
            BlockPos assembledAnchorPos,
            Map<Cell, BlockStateData> allCells,
            List<SpecialCarriageCell> specialCells,
            java.util.function.Predicate<BlockState> extFilter,
            java.util.function.UnaryOperator<BlockState> extTransform,
            Map<BlockPos, Integer> windowAxes) {
        Map<BlockPos, BlockState> allStates = new HashMap<>(allCells.size() * 2);
        Map<BlockPos, BlockState> staticEmitted = new HashMap<>(allCells.size() * 2);
        Map<BlockPos, BlockEntity> virtualBEs = new HashMap<>(specialCells.size() * 2);
        int minY = 0;
        int maxY = 16;

        for (Map.Entry<Cell, BlockStateData> entry : allCells.entrySet()) {
            BlockStateData raw = entry.getValue();
            if (raw == null || raw.isAir()) continue;
            Cell c = entry.getKey();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            CarriageState cell = carriageState(raw);
            boolean dynamicReplaced = cell.dynamic();
            BlockState state = cell.state();
            if (state == null || state.isAir()) continue;
            if (!raw.blockId().isHexie() && extTransform != null) {
                BlockState transformed = extTransform.apply(state);
                if (transformed != null) state = transformed;
            }
            if (!dynamicReplaced && !raw.blockId().isHexie() && extFilter != null && extFilter.test(state)) {
                dynamicReplaced = true;
            }
            BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
            allStates.put(pos, state);
            if (!dynamicReplaced) {
                staticEmitted.put(pos, state);
            }
        }

        if (level != null) {
            var templates = new HashMap<OpaqueNbtFallback, CompoundTag>();
            for (int i = 0, n = specialCells.size(); i < n; i++) {
                SpecialCarriageCell sc = specialCells.get(i);
                if (sc.raw().blockId().isHexie() || !(sc.state().getBlock() instanceof EntityBlock eb)) continue;
                boolean copycat = CopycatPanels.supports(sc.raw().blockId());
                // Even an unfilled Copycat needs its default material slots to emit geometry.
                if (!copycat && sc.raw().payload().isEmpty()) continue;
                try {
                    BlockEntity be = eb.newBlockEntity(sc.pos(), sc.state());
                    if (be == null) continue;
                    if (sc.raw().payload().isPresent()) {
                        CompoundTag tag = BlockEntityPayloadCodec.carriageTag(
                                sc.raw().blockId(), sc.raw().payload().get(), sc.state(), sc.pos(), templates);
                        if (copycat) {
                            // Create's disk-load path validates the consumed item and can clear a valid
                            // material from a visual snapshot. Read as client data while still detached.
                            try {
                                be.handleUpdateTag(tag, level.registryAccess());
                            } catch (RuntimeException ex) {
                                HexieNeoForgeMod.LOGGER.warn("Using default copycat material for {} at {}",
                                        sc.raw().blockId(), sc.pos(), ex);
                                be = eb.newBlockEntity(sc.pos(), sc.state());
                                if (be == null) continue;
                            }
                        } else {
                            be.loadWithComponents(tag, level.registryAccess());
                        }
                    }
                    be.setLevel(level);
                    virtualBEs.put(sc.pos(), be);
                } catch (Throwable ex) {
                    HexieNeoForgeMod.LOGGER.debug("Could not restore carriage block entity {} at {}",
                            sc.raw().blockId(), sc.pos(), ex);
                }
            }
        }

        CarriageBlockAndTintGetter virtualWorld = new CarriageBlockAndTintGetter(
                level, assembledAnchorPos, allStates, virtualBEs, minY, maxY);

        List<CompiledMesh.Tri> tris = new ArrayList<>(specialCells.size() * 24);
        var batches = new ArrayList<FaceBatch>(12);
        int faceId = 0;
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();

        for (int i = 0, n = specialCells.size(); i < n; i++) {
            SpecialCarriageCell sc = specialCells.get(i);
            BlockPos pos = sc.pos();
            BlockState state = sc.state();
            double ox = pos.getX();
            double oy = pos.getY();
            double oz = pos.getZ();

            BakedModel model = mc.getBlockRenderer().getBlockModel(state);
            if (model instanceof StaticShellModel ssm) {
                model = ssm.originalModel();
            }
            if (model == null) continue;
            long seed = state.getSeed(pos);
            RandomSource rand = RandomSource.create(seed);

            ModelData beData = virtualWorld.getModelData(pos);
            ModelData modelData = beData;
            if (!sc.raw().blockId().isHexie() && (beData != ModelData.EMPTY || modelOverridesGetModelData(model))) {
                try {
                    ModelData resolved = model.getModelData(virtualWorld, pos, state, beData);
                    if (resolved != null) modelData = resolved;
                } catch (Throwable ignored) {
                    modelData = beData != null ? beData : ModelData.EMPTY;
                }
            }
            if (modelData == null) modelData = ModelData.EMPTY;

            // Copycats and other neighbour-sensitive models can rebuild an entire layer in
            // getQuads. Determine tint bias and emit geometry from the very same quads.
            batches.clear();
            int untintedFaces = 0;
            for (RenderType layer : BlockModelLayers.resolve(model, state, rand, modelData)) {
                String material = materialForRenderType(layer);
                for (int iSide = 0; iSide <= SIDES.length; iSide++) {
                    Direction side = iSide == SIDES.length ? null : SIDES[iSide];
                    rand.setSeed(seed);
                    var quads = model.getQuads(state, side, rand, modelData, layer);
                    if (quads.isEmpty()) continue;
                    if (side != null) {
                        for (BakedQuad quad : quads) {
                            if (!quad.isTinted()) {
                                untintedFaces |= 1 << side.ordinal();
                                break;
                            }
                        }
                    }
                    batches.add(new FaceBatch(side, material, List.copyOf(quads)));
                }
            }

            int cellTriStart = tris.size();
            var sourceCell = new StructureRevision.Cell(pos.getX(), pos.getY(), pos.getZ());
            for (FaceBatch batch : batches) {
                Direction side = batch.side();
                if (side != null) {
                    neighborPos.setWithOffset(pos, side);
                    if (staticEmitted.containsKey(neighborPos)
                            && !exposeWindowFace(windowAxes, pos, side, neighborPos)
                            && !Block.shouldRenderFace(state, virtualWorld, pos, side, neighborPos)) continue;
                }
                boolean translucent = batch.translucent();
                for (BakedQuad quad : batch.quads()) {
                    Direction dir = side != null ? side : quad.getDirection();
                    boolean overlay = quad.isTinted() && dir != null && (untintedFaces & (1 << dir.ordinal())) != 0;
                    int argb = quadArgb(colors, state, virtualWorld, pos, quad);
                    faceId = BakedQuadCompiler.unpackQuad(quad,
                            ox + (overlay ? dir.getStepX() * 5e-4 : 0),
                            oy + (overlay ? dir.getStepY() * 5e-4 : 0),
                            oz + (overlay ? dir.getStepZ() * 5e-4 : 0),
                            batch.material(), translucent, 0, false, argb, faceId, tris, sourceCell);
                }
            }
            if (tris.size() == cellTriStart) {
                String fallbackMat = materialForRenderType(BlockModelLayers.legacyLayer(state));
                boolean fallbackTrans = fallbackMat.endsWith(":translucent");
                for (int side = -1; side < SIDES.length; side++) {
                    Direction dir = side < 0 ? null : SIDES[side];
                    if (dir != null) {
                        neighborPos.setWithOffset(pos, dir);
                        if (staticEmitted.containsKey(neighborPos)
                                && !exposeWindowFace(windowAxes, pos, dir, neighborPos)
                                && !Block.shouldRenderFace(state, virtualWorld, pos, dir, neighborPos)) {
                            continue;
                        }
                    }
                    rand.setSeed(seed);
                    for (BakedQuad q : model.getQuads(state, dir, rand, modelData, null)) {
                        int argb = quadArgb(colors, state, virtualWorld, pos, q);
                        faceId = BakedQuadCompiler.unpackQuad(q, ox, oy, oz, fallbackMat, fallbackTrans,
                                0, false, argb, faceId, tris, sourceCell);
                    }
                }
            }
        }

        // Layout, tint and enumeration order can change on every join. Only source models belong on disk.
        if (tris.isEmpty()) return CompiledMesh.EMPTY;
        return CompiledMesh.bake(tris).withoutDiskCache();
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

    /** Ultra-lightweight anchor-locked biome tint getter (zero maps/allocations per cell). */
    private static final class BiomeAnchorTintGetter implements BlockAndTintGetter {
        private final ClientLevel level;
        private final BlockPos anchorWorldPos;

        BiomeAnchorTintGetter(ClientLevel level, BlockPos anchorWorldPos) {
            this.level = level;
            this.anchorWorldPos = anchorWorldPos != null ? anchorWorldPos : BlockPos.ZERO;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState().getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return level != null ? level.getShade(direction, shade) : 1.0f;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return level != null ? level.getLightEngine() : null;
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
            if (level == null || colorResolver == null) return -1;
            return level.getBlockTint(anchorWorldPos.offset(pos), colorResolver);
        }

        @Override
        public int getMinBuildHeight() {
            return level != null ? level.getMinBuildHeight() : -64;
        }

        @Override
        public int getHeight() {
            return level != null ? level.getHeight() : 384;
        }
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
        CompiledMesh mesh = !dynamic && instancedStates.contains(state) ? blockStateMeshCache.get(state) : null;
        String key = mesh == null ? null : canonicalBlockStateKey(state);
        CarriageState resolved = new CarriageState(state, dynamic, key, mesh,
                mesh == null || !raw.blockId().isHexie() ? null : panelModels.get(mesh));
        if (reusable && table.size() < BlockStates.MAX_ENTRIES) table.putIfAbsent(raw, resolved);
        return resolved;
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
            BlockState resolved = blockStateFromData(key);
            if (resolved == null) return Blocks.AIR.defaultBlockState();
            if (states.size() < MAX_ENTRIES) states.putIfAbsent(key, resolved);
            return resolved;
        }
    }

    private static BlockState blockStateFromData(BlockStateData b) {
        ResourceLocation rl = ResourceLocation.tryBuild(b.blockId().namespace(), b.blockId().path());
        if (rl == null || !BuiltInRegistries.BLOCK.containsKey(rl)) return null;
        Block block = BuiltInRegistries.BLOCK.get(rl);
        BlockState state = block.defaultBlockState();
        for (Map.Entry<String, String> propEntry : b.properties().entrySet()) {
            Property<?> prop = block.getStateDefinition().getProperty(propEntry.getKey());
            if (prop != null) {
                state = applyProp(state, prop, propEntry.getValue());
            }
        }
        return state;
    }

    /**
     * Lightweight carriage-local {@link BlockAndTintGetter} preserving full neighbor states,
     * reconstructed virtual {@link BlockEntity} instances, NeoForge {@link ModelData}, and real
     * world biome tinting at the carriage's live anchor coordinate.
     */
    private static final class CarriageBlockAndTintGetter implements BlockAndTintGetter {
        private final ClientLevel level;
        private final BlockPos anchorWorldPos;
        private final Map<BlockPos, BlockState> states;
        private final Map<BlockPos, BlockEntity> blockEntities;
        private final int minBuildHeight;
        private final int height;

        CarriageBlockAndTintGetter(
                ClientLevel level,
                BlockPos anchorWorldPos,
                Map<BlockPos, BlockState> states,
                Map<BlockPos, BlockEntity> blockEntities,
                int minY,
                int maxY) {
            this.level = level;
            this.anchorWorldPos = anchorWorldPos != null ? anchorWorldPos : BlockPos.ZERO;
            this.states = states;
            this.blockEntities = blockEntities;
            int minH = level != null ? Math.min(level.getMinBuildHeight(), minY - 16) : (minY - 16);
            int maxH = level != null ? Math.max(level.getMaxBuildHeight(), maxY + 16) : (maxY + 16);
            this.minBuildHeight = minH;
            this.height = Math.max(32, maxH - minH);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return blockEntities.get(pos);
        }

        @Override
        public ModelData getModelData(BlockPos pos) {
            BlockEntity be = blockEntities.get(pos);
            return be != null ? be.getModelData() : ModelData.EMPTY;
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return level != null ? level.getShade(direction, shade) : 1.0f;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return level != null ? level.getLightEngine() : null;
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
            if (level == null || colorResolver == null) return -1;
            BlockPos worldSample = anchorWorldPos.offset(pos);
            return level.getBlockTint(worldSample, colorResolver);
        }

        @Override
        public int getMinBuildHeight() {
            return minBuildHeight;
        }

        @Override
        public int getHeight() {
            return height;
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
                            && !(cells.contains(neighborPos) && exposeWindowFace(windowAxes, bp, dir, neighborPos))) {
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
