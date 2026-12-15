package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.neoforge.OpeningCutoutController;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.IndexedLodMesh;
import dev.hexie.renderer.parse.MeshDiskCache;
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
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
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.part.DoorRenderEmitter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.running.BogeyTopModel;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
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

    private record SpecialCarriageCell(BlockPos pos, BlockStateData raw, BlockState state) {}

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
    private final Map<BlockState, List<CompiledMesh.Tri>> opaqueShadowCache = new ConcurrentHashMap<>();
    private final Map<BlockState, Double> ceilingEmitterCache = new ConcurrentHashMap<>();
    private final Map<Block, Boolean> hexieBlockCache = new ConcurrentHashMap<>();
    private final Set<Block> staticShellBlocks = ConcurrentHashMap.newKeySet();
    private final Set<BlockState> staticShellOwnerStates = ConcurrentHashMap.newKeySet();
    private final Map<BlockState, double[]> staticShellBoundsCache = new ConcurrentHashMap<>();
    private final Set<ResourceLocation> standaloneModelsToBake = ConcurrentHashMap.newKeySet();
    private final List<CustomBlockCompiler> customBlockCompilers = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final AtomicLong modelGeneration = new AtomicLong(1L);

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
        blockStateMeshCache.clear();
        blockStateTintIndicesCache.clear();
        canonicalMeshByContent.clear();
        canonicalModelKeyByMesh.clear();
        compiledByBlockFp.clear();
        modelOverridesModelDataCache.clear();
        sharedCarriageBatchCache.clear();
        opaqueShadowCache.clear();
        ceilingEmitterCache.clear();
        staticShellBoundsCache.clear();
        SPRITE_ALPHA_CACHE.clear();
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

    public void evictCarriageSpecialCache(long bodyGroupId) {
        // Content-addressable sharedCarriageBatchCache is globally shared across carriages and persistent until reload.
    }

    /** Session revisions and per-cell model names may recur with different content in the next world. */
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
        long fp = bakedBlockFingerprint(model, state, ModelData.EMPTY);
        CompiledMesh mesh = compiledByBlockFp.get(fp);
        if (mesh == null) {
            mesh = internCompiledMesh(compileBlockStateModel(model, state, ModelData.EMPTY));
            if (!mesh.isEmpty()) {
                CompiledMesh prevFp = compiledByBlockFp.putIfAbsent(fp, mesh);
                if (prevFp != null) mesh = prevFp;
            }
        } else {
            blockStateTintIndicesCache.putIfAbsent(state, collectBlockTintIndices(model, state, ModelData.EMPTY));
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
        if (state == null) return "";
        return canonicalBlockStateKeyCache.computeIfAbsent(state, st -> {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(st.getBlock());
            return canonicalBlockStateGeometryId(id, st);
        });
    }

    /** Resolve current baked resources only. Custom meshes are looked up by content on demand. */
    public void prewarmModelCaches(Map<ModelResourceLocation, BakedModel> bakedModels) {
        if (bakedModels == null || bakedModels.isEmpty()) return;
        int warmedStandalone = 0;
        int warmedBlockStates = 0;
        int uniqueBlockModels = 0;
        int diskHits = 0;

        for (ResourceLocation loc : standaloneModelsToBake) {
            BakedModel model = bakedModels.get(ModelResourceLocation.standalone(loc));
            if (model == null) continue;
            long baseFp = bakedStandaloneFingerprint(model, null);
            String baseId = loc.toString();
            String prefixedId = "model:" + loc;
            long[] baseDiskKey = MeshDiskCache.compiledKeyHash("standalone:" + baseId, baseFp);
            CompiledMesh mesh = MeshDiskCache.loadCompiled(baseDiskKey[0], baseDiskKey[1]);
            if (mesh != null) {
                mesh = internCompiledMesh(mesh);
                diskHits++;
            } else {
                mesh = internCompiledMesh(compileStandaloneModel(model, null));
                if (!mesh.isEmpty()) {
                    mesh = MeshDiskCache.saveCompiledAsync(baseDiskKey[0], baseDiskKey[1], mesh);
                }
            }
            if (!mesh.isEmpty()) {
                resolvedModelCache.put(baseId, mesh);
                resolvedModelCache.put(prefixedId, mesh);
                // Pre-populate layer-qualified keys used by resolvePartMesh(..., "cutout"|"solid"|"translucent")
                // so standalone models (bogeys, doors, couplers, wipers, plates) achieve 100% first-render cache hits.
                for (String hint : new String[]{"cutout", "solid", "translucent"}) {
                    long layerFp = bakedStandaloneFingerprint(model, hint);
                    long[] layerDiskKey = MeshDiskCache.compiledKeyHash("standalone:" + baseId + "|layer=" + hint, layerFp);
                    CompiledMesh layerMesh = MeshDiskCache.loadCompiled(layerDiskKey[0], layerDiskKey[1]);
                    if (layerMesh != null) {
                        layerMesh = internCompiledMesh(layerMesh);
                        diskHits++;
                    } else {
                        layerMesh = internCompiledMesh(compileStandaloneModel(model, hint));
                        if (!layerMesh.isEmpty()) {
                            layerMesh = MeshDiskCache.saveCompiledAsync(layerDiskKey[0], layerDiskKey[1], layerMesh);
                        }
                    }
                    CompiledMesh effective = layerMesh.isEmpty() ? mesh : layerMesh;
                    resolvedModelCache.put(baseId + "|layer=" + hint, effective);
                    resolvedModelCache.put(prefixedId + "|layer=" + hint, effective);
                    if (effective != mesh) {
                        IndexedLodMesh.prewarmAsync(effective);
                        MeshDiskCache.notifyCompiledReady(effective);
                    }
                }
                IndexedLodMesh.prewarmAsync(mesh);
                MeshDiskCache.notifyCompiledReady(mesh);
                warmedStandalone++;
            }
        }

        // Deduplicate ALL block states by BakedModel identity (for SimpleBakedModel) AND by actual
        // baked quad+sprite fingerprint + compiled content hash (works across SmoothedModel, StaticShellModel,
        // MultiPartBakedModel, and cross-block identical geometry!).
        Map<BakedModel, CompiledMesh> seenBaked = new IdentityHashMap<>(512);
        Map<BakedModel, int[]> seenTinted = new IdentityHashMap<>(512);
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
                String canonicalKey = canonicalBlockStateGeometryId(id, state);
                boolean canDedupe = model instanceof net.minecraft.client.resources.model.SimpleBakedModel;
                CompiledMesh mesh = canDedupe ? seenBaked.get(model) : null;
                if (mesh == null) {
                    long fp = bakedBlockFingerprint(model, state, ModelData.EMPTY);
                    mesh = compiledByBlockFp.get(fp);
                    if (mesh != null) {
                        blockStateTintIndicesCache.putIfAbsent(state, collectBlockTintIndices(model, state, ModelData.EMPTY));
                    } else {
                        // States with the same geometry and sprites share a single compiled cache entry.
                        long[] diskKey = MeshDiskCache.compiledKeyHash("blkfp:" + Long.toUnsignedString(fp, 16), fp);
                        mesh = MeshDiskCache.loadCompiled(diskKey[0], diskKey[1]);
                        if (mesh != null) {
                            mesh = internCompiledMesh(mesh);
                            diskHits++;
                            blockStateTintIndicesCache.putIfAbsent(state, collectBlockTintIndices(model, state, ModelData.EMPTY));
                        } else {
                            mesh = internCompiledMesh(compileBlockStateModel(model, state, ModelData.EMPTY));
                            if (!mesh.isEmpty()) {
                                mesh = MeshDiskCache.saveCompiledAsync(diskKey[0], diskKey[1], mesh);
                            }
                        }
                        if (!mesh.isEmpty()) {
                            CompiledMesh prevFp = compiledByBlockFp.putIfAbsent(fp, mesh);
                            if (prevFp != null) mesh = prevFp;
                            IndexedLodMesh.prewarmAsync(mesh);
                            MeshDiskCache.notifyCompiledReady(mesh);
                            uniqueBlockModels++;
                        }
                    }
                    if (canDedupe) {
                        seenBaked.put(model, mesh);
                        int[] ti = blockStateTintIndicesCache.getOrDefault(state, EMPTY_INT_ARRAY);
                        seenTinted.put(model, ti);
                    }
                } else {
                    blockStateTintIndicesCache.putIfAbsent(state, seenTinted.getOrDefault(model, EMPTY_INT_ARRAY));
                }
                if (!mesh.isEmpty()) {
                    blockStateMeshCache.put(state, mesh);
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
                        ModelData bolsterData = BogeyTopModel.bolsterOnlyModelData();
                        long bFp = bakedBlockFingerprint(model, state, bolsterData);
                        long[] bKey = MeshDiskCache.compiledKeyHash("modblock:" + canonicalKey + CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX, bFp);
                        CompiledMesh bolsterMesh = MeshDiskCache.loadCompiled(bKey[0], bKey[1]);
                        if (bolsterMesh != null) {
                            diskHits++;
                        } else {
                            bolsterMesh = compileBlockStateModel(model, state, bolsterData);
                            if (!bolsterMesh.isEmpty()) {
                                bolsterMesh = MeshDiskCache.saveCompiledAsync(bKey[0], bKey[1], bolsterMesh);
                            }
                        }
                        if (!bolsterMesh.isEmpty()) {
                            IndexedLodMesh.prewarmAsync(bolsterMesh);
                            MeshDiskCache.notifyCompiledReady(bolsterMesh);
                            resolvedModelCache.put(canonicalKey + CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX, bolsterMesh);
                            if (state == defaultState) {
                                resolvedModelCache.put("block:" + id + CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX, bolsterMesh);
                            }
                        }
                        ModelData floorData = BogeyTopModel.floorOnlyModelData();
                        long fFp = bakedBlockFingerprint(model, state, floorData);
                        long[] fKey = MeshDiskCache.compiledKeyHash("modblock:" + canonicalKey + CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX, fFp);
                        CompiledMesh floorMesh = MeshDiskCache.loadCompiled(fKey[0], fKey[1]);
                        if (floorMesh != null) {
                            diskHits++;
                        } else {
                            floorMesh = compileBlockStateModel(model, state, floorData);
                            if (!floorMesh.isEmpty()) {
                                floorMesh = MeshDiskCache.saveCompiledAsync(fKey[0], fKey[1], floorMesh);
                            }
                        }
                        if (!floorMesh.isEmpty()) {
                            IndexedLodMesh.prewarmAsync(floorMesh);
                            MeshDiskCache.notifyCompiledReady(floorMesh);
                            resolvedModelCache.put(canonicalKey + CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX, floorMesh);
                            if (state == defaultState) {
                                resolvedModelCache.put("block:" + id + CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX, floorMesh);
                            }
                        }
                    }
                    warmedBlockStates++;
                }
            }
        }

        HexieNeoForgeMod.LOGGER.info(
                "HeXie prewarmed {} standalone models and {} unique block models ({} states), with {} compiled cache hits",
                warmedStandalone, uniqueBlockModels, warmedBlockStates, diskHits);
    }

    /** Fast deterministic fingerprint of a baked standalone model (auto-invalidates if resource pack sprites or geometry change). */
    private static long bakedStandaloneFingerprint(BakedModel model, String layerHint) {
        if (model instanceof StaticShellModel ssm) model = ssm.originalModel();
        RenderType rt = null;
        if ("translucent".equals(layerHint)) rt = RenderType.translucent();
        else if ("solid".equals(layerHint)) rt = RenderType.solid();
        else if ("cutout".equals(layerHint)) rt = RenderType.cutoutMipped();
        long h = 0xCBF29CE484222325L;
        RandomSource rand = RandomSource.create(42L);
        for (int side = -1; side < 6; side++) {
            rand.setSeed(42L);
            Direction dir = side < 0 ? null : Direction.values()[side];
            List<BakedQuad> quads = model.getQuads(null, dir, rand, ModelData.EMPTY, rt);
            h = mixFp(h, quads.size() * 31L + (side + 2));
            for (int i = 0, n = quads.size(); i < n; i++) {
                h = mixQuadFp(h, quads.get(i));
            }
        }
        return h;
    }

    /** Fast deterministic fingerprint of a baked blockstate model (auto-invalidates if resource pack sprites or geometry change). */
    private static long bakedBlockFingerprint(BakedModel model, BlockState state, ModelData data) {
        if (model instanceof StaticShellModel ssm) model = ssm.originalModel();
        ModelData md = data != null ? data : ModelData.EMPTY;
        long h = 0x9E3779B97F4A7C15L;
        RandomSource rand = RandomSource.create(42L);
        var renderTypes = model.getRenderTypes(state, rand, md);
        int totalQuads = 0;
        for (RenderType layer : renderTypes) {
            h = mixFp(h, materialForRenderType(layer).hashCode());
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                List<BakedQuad> quads = model.getQuads(state, dir, rand, md, layer);
                totalQuads += quads.size();
                h = mixFp(h, quads.size() * 31L + (side + 2));
                for (int i = 0, n = quads.size(); i < n; i++) {
                    h = mixQuadFp(h, quads.get(i));
                }
            }
        }
        if (totalQuads == 0) {
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                List<BakedQuad> quads = model.getQuads(state, dir, rand, md, null);
                h = mixFp(h, quads.size() * 31L + (side + 2));
                for (int i = 0, n = quads.size(); i < n; i++) {
                    h = mixQuadFp(h, quads.get(i));
                }
            }
        }
        return h;
    }

    private static long mixQuadFp(long h, BakedQuad q) {
        int[] v = q.getVertices();
        h = mixFp(h, q.getTintIndex() * 131L + (q.getDirection() != null ? q.getDirection().ordinal() : 7));
        if (v.length >= 32) {
            h = mixFp(h, ((long) v[0] << 32) | (v[1] & 0xFFFFFFFFL));
            h = mixFp(h, ((long) v[2] << 32) | (v[3] & 0xFFFFFFFFL));
            h = mixFp(h, ((long) v[4] << 32) | (v[5] & 0xFFFFFFFFL));
            h = mixFp(h, ((long) v[16] << 32) | (v[17] & 0xFFFFFFFFL));
            h = mixFp(h, ((long) v[20] << 32) | (v[21] & 0xFFFFFFFFL));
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
        if (model instanceof StaticShellModel ssm) model = ssm.originalModel();
        ModelData md = data != null ? data : ModelData.EMPTY;
        RandomSource rand = RandomSource.create(42L);
        int[] found = null;
        int count = 0;
        for (RenderType layer : model.getRenderTypes(state, rand, md)) {
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                for (BakedQuad q : model.getQuads(state, dir, rand, md, layer)) {
                    if (!q.isTinted()) continue;
                    int tidx = q.getTintIndex();
                    boolean seen = false;
                    for (int k = 0; k < count; k++) {
                        if (found[k] == tidx) { seen = true; break; }
                    }
                    if (!seen) {
                        found = found == null ? new int[4] : (count == found.length ? java.util.Arrays.copyOf(found, found.length * 2) : found);
                        found[count++] = tidx;
                    }
                }
            }
        }
        if (count == 0) return EMPTY_INT_ARRAY;
        int[] res = java.util.Arrays.copyOf(found, count);
        if (res.length > 1) java.util.Arrays.sort(res);
        return res;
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

    /** Matches {@code CarriageRenderEmitter.blockStateGeometryId(BlockStateData)} character-for-character for prewarm hits. */
    private static String canonicalBlockStateGeometryId(ResourceLocation id, BlockState state) {
        var props = state.getProperties();
        if (props.isEmpty()) {
            return "block:" + id;
        }
        java.util.TreeMap<String, String> sorted = new java.util.TreeMap<>();
        for (net.minecraft.world.level.block.state.properties.Property<?> p : props) {
            sorted.put(p.getName(), propertyValueName(state, p));
        }
        StringBuilder sb = new StringBuilder("blockstate:").append(id).append('[');
        boolean first = true;
        for (var e : sorted.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        sb.append(']');
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propertyValueName(
            BlockState state, net.minecraft.world.level.block.state.properties.Property<T> prop) {
        return prop.getName(state.getValue(prop));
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
        CompiledMesh mesh = CompiledMesh.of(tris).canonicalize();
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
        if (model == null) return CompiledMesh.EMPTY;
        RandomSource rand = RandomSource.create(42L);
        List<CompiledMesh.Tri> tris = new ArrayList<>(64);
        int faceId = 0;
        RenderType forcedLayer = "translucent".equals(materialHint) ? RenderType.translucent()
                : ("cutout".equals(materialHint) ? RenderType.cutoutMipped()
                : ("solid".equals(materialHint) ? RenderType.solid() : null));
        if (forcedLayer != null) {
            String mat = materialForRenderType(forcedLayer);
            boolean translucent = forcedLayer == RenderType.translucent();
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                for (BakedQuad q : model.getQuads(null, dir, rand, ModelData.EMPTY, forcedLayer)) {
                    faceId = unpackQuad(q, 0.0, 0.0, 0.0, mat, translucent, 0, false, 0xFFFFFFFF, faceId, tris);
                }
            }
            if (tris.isEmpty()) {
                for (int side = -1; side < 6; side++) {
                    rand.setSeed(42L);
                    Direction dir = side < 0 ? null : Direction.values()[side];
                    for (BakedQuad q : model.getQuads(null, dir, rand, ModelData.EMPTY, null)) {
                        faceId = unpackQuad(q, 0.0, 0.0, 0.0, mat, translucent, 0, false, 0xFFFFFFFF, faceId, tris);
                    }
                }
            }
            return tris.isEmpty() ? CompiledMesh.EMPTY : internCompiledMesh(CompiledMesh.of(tris).canonicalize());
        }
        // Layer-agnostic standalone models (SimpleBakedModel or wrapped layer-agnostic models such as
        // SmoothShellNormals.SmoothedModel) return identical quads for every RenderType; deduplicate so
        // they never emit 4x geometry or an unwanted translucent pass.
        if (model instanceof net.minecraft.client.resources.model.SimpleBakedModel) {
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                for (BakedQuad q : model.getQuads(null, dir, rand, ModelData.EMPTY, null)) {
                    faceId = unpackQuad(q, 0.0, 0.0, 0.0, "atlas:blocks:cutout", false, 0, false, 0xFFFFFFFF, faceId, tris);
                }
            }
            return tris.isEmpty() ? CompiledMesh.EMPTY : internCompiledMesh(CompiledMesh.of(tris).canonicalize());
        }
        RenderType[] layers = { RenderType.solid(), RenderType.cutoutMipped(), RenderType.cutout(), RenderType.translucent() };
        Set<BakedQuad> seenQuads = Collections.newSetFromMap(new IdentityHashMap<>());
        List<List<BakedQuad>> perLayerQuads = new ArrayList<>(layers.length);
        boolean sharedAcrossLayers = false;
        boolean anyLayeredQuad = false;
        for (int li = 0; li < layers.length; li++) {
            RenderType layer = layers[li];
            List<BakedQuad> bucket = null;
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                List<BakedQuad> qs = model.getQuads(null, dir, rand, ModelData.EMPTY, layer);
                if (qs.isEmpty()) continue;
                for (int qi = 0, qn = qs.size(); qi < qn; qi++) {
                    BakedQuad q = qs.get(qi);
                    if (!seenQuads.add(q)) {
                        sharedAcrossLayers = true;
                        break;
                    }
                    if (bucket == null) bucket = new ArrayList<>(qs.size());
                    bucket.add(q);
                    anyLayeredQuad = true;
                }
                if (sharedAcrossLayers) break;
            }
            if (sharedAcrossLayers) break;
            perLayerQuads.add(bucket);
        }
        if (sharedAcrossLayers || !anyLayeredQuad) {
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                for (BakedQuad q : model.getQuads(null, dir, rand, ModelData.EMPTY, null)) {
                    faceId = unpackQuad(q, 0.0, 0.0, 0.0, "atlas:blocks:cutout", false, 0, false, 0xFFFFFFFF, faceId, tris);
                }
            }
        } else {
            for (int li = 0; li < perLayerQuads.size(); li++) {
                List<BakedQuad> bucket = perLayerQuads.get(li);
                if (bucket == null || bucket.isEmpty()) continue;
                String mat = materialForRenderType(layers[li]);
                boolean translucent = mat.endsWith(":translucent");
                for (int qi = 0, qn = bucket.size(); qi < qn; qi++) {
                    faceId = unpackQuad(bucket.get(qi), 0.0, 0.0, 0.0, mat, translucent, 0, false, 0xFFFFFFFF, faceId, tris);
                }
            }
        }
        return tris.isEmpty() ? CompiledMesh.EMPTY : internCompiledMesh(CompiledMesh.of(tris).canonicalize());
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

        List<SpecialCarriageCell> batchedCells = new ArrayList<>(cells.size());
        BiomeAnchorTintGetter biomeTintGetter = null;
        long batchH1 = 0xCBF29CE484222325L;
        long batchH2 = 0x9E3779B97F4A7C15L;
        int batchedCount = 0;

        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            BlockStateData raw = entry.getValue();
            if (raw == null || raw.isAir()) continue;
            if (CarriageDynamicVisualEmitter.isDynamicallyReplacedInBody(raw)) continue;

            boolean isHexie = raw.blockId().isHexie();
            BlockStateData effective = normalizeCarriageBodyState(raw);
            BlockState state = blockStateFromData(effective);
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

            Cell c = entry.getKey();
            BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
            batchedCells.add(new SpecialCarriageCell(pos, raw, state));
            batchedCount++;

            // Order-independent 128-bit structural + payload + biome-tint fingerprint so identical
            // fixed carriages on 8/16-car trains share ONE face-culled CompiledMesh & ONE GPU VBO/IBO!
            long ch = mixHash64(pos.asLong() ^ (Block.getId(state) * 0x9E3779B97F4A7C15L));
            if (raw.payload().isPresent()) {
                ch = mixHash64(ch ^ (raw.payload().get().hashCode() * 0xBF58476D1CE4E5B9L));
            }
            if (level != null && colors != null) {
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
        batchH2 = mixHash64(batchH2 ^ (batchedCount * 0x94D049BB133111EBL));
        String batchKey = "carriage_body:" + Long.toUnsignedString(batchH1, 16)
                + "_" + Long.toUnsignedString(batchH2, 16);

        CompiledMesh cachedBatch = sharedCarriageBatchCache.get(batchKey);
        if (cachedBatch != null) {
            return new CompiledCarriageBody(cachedBatch, cachedBatch.isEmpty() ? null : batchKey);
        }

        CompiledMesh builtBatch = compileCarriageSpecialCells(
                mc, colors, level, assembledAnchorPos, cells, batchedCells, extFilter, extTransform);
        if (level != null) {
            CompiledMesh prev = sharedCarriageBatchCache.putIfAbsent(batchKey, builtBatch);
            if (prev != null) {
                builtBatch = prev;
            }
        }
        return new CompiledCarriageBody(builtBatch, builtBatch.isEmpty() ? null : batchKey);
    }

    private static long mixHash64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private CompiledMesh compileCarriageSpecialCells(
            Minecraft mc,
            BlockColors colors,
            ClientLevel level,
            BlockPos assembledAnchorPos,
            Map<Cell, BlockStateData> allCells,
            List<SpecialCarriageCell> specialCells,
            java.util.function.Predicate<BlockState> extFilter,
            java.util.function.UnaryOperator<BlockState> extTransform) {
        Map<BlockPos, BlockState> allStates = new java.util.HashMap<>(allCells.size() * 2);
        Map<BlockPos, BlockState> staticEmitted = new java.util.HashMap<>(allCells.size() * 2);
        Map<BlockPos, BlockEntity> virtualBEs = new java.util.HashMap<>(specialCells.size() * 2);
        int minY = 0;
        int maxY = 16;

        for (Map.Entry<Cell, BlockStateData> entry : allCells.entrySet()) {
            BlockStateData raw = entry.getValue();
            if (raw == null || raw.isAir()) continue;
            Cell c = entry.getKey();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            boolean dynamicReplaced = CarriageDynamicVisualEmitter.isDynamicallyReplacedInBody(raw);
            BlockStateData effective = normalizeCarriageBodyState(raw);
            BlockState state = blockStateFromData(effective);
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
                        CompoundTag tag = BlockEntityPayloadCodec.toCompoundTag(
                                sc.raw().blockId(), sc.raw().payload().get(), sc.state(), sc.pos());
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

            List<RenderType> layers = new ArrayList<>(4);
            for (RenderType rt : model.getRenderTypes(state, rand, modelData)) {
                layers.add(rt);
            }
            if (layers.isEmpty()) {
                layers.add(ItemBlockRenderTypes.getChunkRenderType(state));
            }

            int untintedFaceMask = 0;
            for (int li = 0, ln = layers.size(); li < ln; li++) {
                RenderType layer = layers.get(li);
                for (Direction dir : Direction.values()) {
                    rand.setSeed(seed);
                    for (BakedQuad q : model.getQuads(state, dir, rand, modelData, layer)) {
                        if (!q.isTinted()) {
                            untintedFaceMask |= (1 << dir.ordinal());
                            break;
                        }
                    }
                }
            }

            int cellTriStart = tris.size();
            for (int li = 0, ln = layers.size(); li < ln; li++) {
                RenderType layer = layers.get(li);
                String mat = materialForRenderType(layer);
                boolean translucent = mat.endsWith(":translucent");

                for (Direction dir : Direction.values()) {
                    neighborPos.setWithOffset(pos, dir);
                    if (staticEmitted.containsKey(neighborPos)
                            && !Block.shouldRenderFace(state, virtualWorld, pos, dir, neighborPos)) {
                        continue;
                    }
                    boolean hasUntintedBase = (untintedFaceMask & (1 << dir.ordinal())) != 0;
                    rand.setSeed(seed);
                    for (BakedQuad q : model.getQuads(state, dir, rand, modelData, layer)) {
                        boolean tinted = q.isTinted();
                        int argb = quadArgb(colors, state, virtualWorld, pos, q);
                        double bias = (tinted && hasUntintedBase) ? 5e-4 : 0.0;
                        faceId = unpackQuad(
                                q,
                                ox + dir.getStepX() * bias,
                                oy + dir.getStepY() * bias,
                                oz + dir.getStepZ() * bias,
                                mat, translucent, 0, false, argb, faceId, tris);
                    }
                }
                rand.setSeed(seed);
                for (BakedQuad q : model.getQuads(state, null, rand, modelData, layer)) {
                    boolean tinted = q.isTinted();
                    int argb = quadArgb(colors, state, virtualWorld, pos, q);
                    Direction qDir = q.getDirection();
                    double bias = (tinted && qDir != null && (untintedFaceMask & (1 << qDir.ordinal())) != 0)
                            ? 5e-4 : 0.0;
                    faceId = unpackQuad(
                            q,
                            ox + (qDir != null ? qDir.getStepX() * bias : 0.0),
                            oy + (qDir != null ? qDir.getStepY() * bias : 0.0),
                            oz + (qDir != null ? qDir.getStepZ() * bias : 0.0),
                            mat, translucent, 0, false, argb, faceId, tris);
                }
            }
            if (tris.size() == cellTriStart) {
                String fallbackMat = materialForRenderType(ItemBlockRenderTypes.getChunkRenderType(state));
                boolean fallbackTrans = fallbackMat.endsWith(":translucent");
                for (int side = -1; side < 6; side++) {
                    Direction dir = side < 0 ? null : Direction.values()[side];
                    if (dir != null) {
                        neighborPos.setWithOffset(pos, dir);
                        if (staticEmitted.containsKey(neighborPos)
                                && !Block.shouldRenderFace(state, virtualWorld, pos, dir, neighborPos)) {
                            continue;
                        }
                    }
                    rand.setSeed(seed);
                    for (BakedQuad q : model.getQuads(state, dir, rand, modelData, null)) {
                        int argb = quadArgb(colors, state, virtualWorld, pos, q);
                        faceId = unpackQuad(q, ox, oy, oz, fallbackMat, fallbackTrans, 0, false, argb, faceId, tris);
                    }
                }
            }
        }

        CompiledMesh mesh = tris.isEmpty() ? CompiledMesh.EMPTY : CompiledMesh.of(tris).canonicalize();
        if (!mesh.isEmpty()) {
            IndexedLodMesh.prewarmAsync(mesh);
        }
        return mesh;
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

    private static BlockStateData normalizeCarriageBodyState(BlockStateData b) {
        var hook = willow.train.hexie.running.coupler.CouplerCatalog.instance().resolveExternal(b).orElse(null);
        if (hook != null) return hook.fixedState(); // Keep the original BE payload for copycat material lookup.
        if (b.properties().containsKey("assembled")
                || (b.blockId().isHexie() && EndFaceDeformEmitter.isSupportedEndFace(b.blockId().path()))) {
            return "true".equals(b.properties().get("assembled")) ? b : b.withProperty("assembled", "true");
        }
        return b;
    }

    private static BlockState blockStateFromData(BlockStateData b) {
        if (b == null || b.isAir()) return Blocks.AIR.defaultBlockState();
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
        CompiledMesh mesh = CompiledMesh.of(tris).canonicalize();
        IndexedLodMesh.prewarmAsync(mesh);
        return mesh;
    }

    public CompiledMesh compileBlockStateModel(BakedModel model, BlockState state, ModelData modelData) {
        return compileBlockStateModelInternal(model, state, modelData, null, null, modelData == null || modelData == ModelData.EMPTY);
    }

    private CompiledMesh compileBlockStateModelInternal(
            BakedModel model,
            BlockState state,
            ModelData modelData,
            int[] overrideTintIndices,
            int[] overrideTintArgbs,
            boolean recordTintIndices) {
        if (model == null || state == null) return CompiledMesh.EMPTY;
        if (model instanceof StaticShellModel ssm) {
            model = ssm.originalModel();
        }
        ModelData data = modelData != null ? modelData : ModelData.EMPTY;
        Minecraft mc = Minecraft.getInstance();
        BlockColors colors = mc != null ? mc.getBlockColors() : null;
        RandomSource rand = RandomSource.create(42L);
        List<CompiledMesh.Tri> tris = new ArrayList<>(64);
        int faceId = 0;
        var renderTypes = model.getRenderTypes(state, rand, data);
        int untintedFaceMask = 0;
        for (RenderType layer : renderTypes) {
            for (Direction dir : Direction.values()) {
                rand.setSeed(42L);
                for (BakedQuad q : model.getQuads(state, dir, rand, data, layer)) {
                    if (!q.isTinted()) {
                        untintedFaceMask |= (1 << dir.ordinal());
                        break;
                    }
                }
            }
        }
        int[] foundTints = null;
        int foundTintCount = 0;
        for (RenderType layer : renderTypes) {
            String mat = materialForRenderType(layer);
            boolean translucent = mat.endsWith(":translucent");
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                for (BakedQuad q : model.getQuads(state, dir, rand, data, layer)) {
                    if (recordTintIndices && q.isTinted()) {
                        int tidx = q.getTintIndex();
                        boolean seen = false;
                        for (int k = 0; k < foundTintCount; k++) {
                            if (foundTints[k] == tidx) {
                                seen = true;
                                break;
                            }
                        }
                        if (!seen) {
                            if (foundTints == null) {
                                foundTints = new int[4];
                            } else if (foundTintCount == foundTints.length) {
                                foundTints = java.util.Arrays.copyOf(foundTints, foundTints.length * 2);
                            }
                            foundTints[foundTintCount++] = tidx;
                        }
                    }
                    int argb = resolveBlockQuadArgb(colors, state, q, overrideTintIndices, overrideTintArgbs);
                    Direction qDir = dir != null ? dir : q.getDirection();
                    double bias = (q.isTinted() && qDir != null && (untintedFaceMask & (1 << qDir.ordinal())) != 0)
                            ? 5e-4 : 0.0;
                    faceId = unpackQuad(
                            q,
                            qDir != null ? qDir.getStepX() * bias : 0.0,
                            qDir != null ? qDir.getStepY() * bias : 0.0,
                            qDir != null ? qDir.getStepZ() * bias : 0.0,
                            mat, translucent, 0, false, argb, faceId, tris);
                }
            }
        }
        if (tris.isEmpty()) {
            for (int side = -1; side < 6; side++) {
                rand.setSeed(42L);
                Direction dir = side < 0 ? null : Direction.values()[side];
                for (BakedQuad q : model.getQuads(state, dir, rand, data, null)) {
                    if (recordTintIndices && q.isTinted()) {
                        int tidx = q.getTintIndex();
                        boolean seen = false;
                        for (int k = 0; k < foundTintCount; k++) {
                            if (foundTints[k] == tidx) {
                                seen = true;
                                break;
                            }
                        }
                        if (!seen) {
                            if (foundTints == null) {
                                foundTints = new int[4];
                            } else if (foundTintCount == foundTints.length) {
                                foundTints = java.util.Arrays.copyOf(foundTints, foundTints.length * 2);
                            }
                            foundTints[foundTintCount++] = tidx;
                        }
                    }
                    int argb = resolveBlockQuadArgb(colors, state, q, overrideTintIndices, overrideTintArgbs);
                    faceId = unpackQuad(q, 0.0, 0.0, 0.0, "atlas:blocks:cutout", false, 0, false, argb, faceId, tris);
                }
            }
        }
        if (recordTintIndices) {
            int[] recorded = foundTintCount == 0
                    ? EMPTY_INT_ARRAY
                    : java.util.Arrays.copyOf(foundTints, foundTintCount);
            if (recorded.length > 1) {
                java.util.Arrays.sort(recorded);
            }
            blockStateTintIndicesCache.putIfAbsent(state, recorded);
        }
        return tris.isEmpty() ? CompiledMesh.EMPTY : internCompiledMesh(CompiledMesh.of(tris).canonicalize());
    }

    private static int resolveBlockQuadArgb(
            BlockColors colors,
            BlockState state,
            BakedQuad q,
            int[] overrideTintIndices,
            int[] overrideTintArgbs) {
        if (!q.isTinted()) return 0xFFFFFFFF;
        if (overrideTintIndices != null && overrideTintArgbs != null) {
            int tidx = q.getTintIndex();
            for (int i = 0; i < overrideTintIndices.length; i++) {
                if (overrideTintIndices[i] == tidx) {
                    return overrideTintArgbs[i];
                }
            }
        }
        return quadArgb(colors, state, null, null, q);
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
        for (int side = -1; side < 6; side++) {
            Direction dir = side < 0 ? null : Direction.values()[side];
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
        return tris.isEmpty() ? CompiledMesh.EMPTY : internCompiledMesh(CompiledMesh.of(tris).canonicalize());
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
        if (openings != null) {
            for (int i = 0, n = openings.size(); i < n; i++) {
                Vec in = openings.get(i).inwardNormal();
                backProbeDirs.add(Direction.getNearest((float) in.x(), (float) in.y(), (float) in.z()));
            }
        }

        List<CompiledMesh.Tri> tris = new ArrayList<>(cells.size() * 24);
        int faceId = 0;
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
        boolean cacheable = true;

        for (BlockPos bp : cells) {
            BlockState state = level.getBlockState(bp);
            if (state.isAir()) continue;
            double ox = bp.getX() - origin.getX();
            double oy = bp.getY() - origin.getY();
            double oz = bp.getZ() - origin.getZ();

            // Custom procedural blocks (e.g. FreePaintPanelBlock with RenderShape.INVISIBLE)
            boolean emittedCustom = false;
            for (CustomBlockCompiler custom : customBlockCompilers) {
                CompiledMesh cm = custom.tryCompile(level, bp, state, RenderType.solid());
                if (cm == null || cm.isEmpty()) {
                    cm = custom.tryCompile(level, bp, state, RenderType.cutout());
                }
                if (cm != null && !cm.isEmpty()) {
                    cacheable &= cm.diskCacheable();
                    CompiledMesh local = cm.transform(new Pose(new Vec(ox, oy, oz), 0, 0, 0, 1));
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

            List<RenderType> layers = new ArrayList<>(4);
            for (RenderType rt : model.getRenderTypes(state, rand, modelData)) {
                layers.add(rt);
            }
            if (layers.isEmpty()) {
                layers.add(ItemBlockRenderTypes.getChunkRenderType(state));
            }

            int probedBackMask = 0;
            for (int li = 0, ln = layers.size(); li < ln; li++) {
                RenderType layer = layers.get(li);
                String mat = materialForRenderType(layer);
                boolean translucent = mat.endsWith(":translucent");
                int culledMask = 0;

                for (Direction dir : Direction.values()) {
                    neighborPos.setWithOffset(bp, dir);
                    if (!Block.shouldRenderFace(state, level, bp, dir, neighborPos)) {
                        culledMask |= (1 << dir.ordinal());
                        continue;
                    }
                    rand.setSeed(seed);
                    for (BakedQuad q : model.getQuads(state, dir, rand, modelData, layer)) {
                        int argb = quadArgb(colors, state, level, bp, q);
                        faceId = unpackQuad(q, ox, oy, oz, mat, translucent, 0, false, argb, faceId, tris);
                    }
                }
                rand.setSeed(seed);
                for (BakedQuad q : model.getQuads(state, null, rand, modelData, layer)) {
                    int argb = quadArgb(colors, state, level, bp, q);
                    faceId = unpackQuad(q, ox, oy, oz, mat, translucent, 0, false, argb, faceId, tris);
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
                        faceId = unpackQuad(q, ox, oy, oz, StickerModifiedModelCache.BACK_PROBE_MATERIAL,
                                false, 0, false, 0xFFFFFFFF, faceId, tris);
                    }
                }
            }
        }
        CompiledMesh result = CompiledMesh.of(tris).canonicalize();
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
                for (int side = -1; side < 6; side++) {
                    rand.setSeed(42L);
                    Direction dir = side < 0 ? null : Direction.values()[side];
                    for (BakedQuad q : model.getQuads(st, dir, rand, ModelData.EMPTY, layer)) {
                        faceId = unpackQuad(q, 0.0, 0.0, 0.0, "atlas:blocks", false, 224, true, 0xFFFFFFFF, faceId, raw);
                    }
                }
            }
            if (!anyLayer) {
                for (int side = -1; side < 6; side++) {
                    rand.setSeed(42L);
                    Direction dir = side < 0 ? null : Direction.values()[side];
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
        int[] vd = q.getVertices();
        if (vd.length < 32) return nextFaceId;
        var vs = new CompiledMesh.Vertex[4];
        Vec[] ps = new Vec[4];
        float[] us = new float[4], vts = new float[4];
        Vec[] ns = new Vec[4];
        int vc0 = vd[3], vc1 = vd[11], vc2 = vd[19], vc3 = vd[27];
        if ((vc0 & vc1 & vc2 & vc3) != -1 && (vc0 | vc1 | vc2 | vc3) != 0) {
            // Preserve baked per-vertex ABGR color (e.g. OBJ .mtl Kd / custom baked quad tint).
            int r = ((vc0 & 0xFF) + (vc1 & 0xFF) + (vc2 & 0xFF) + (vc3 & 0xFF) + 2) >> 2;
            int g = (((vc0 >> 8) & 0xFF) + ((vc1 >> 8) & 0xFF) + ((vc2 >> 8) & 0xFF) + ((vc3 >> 8) & 0xFF) + 2) >> 2;
            int b = (((vc0 >> 16) & 0xFF) + ((vc1 >> 16) & 0xFF) + ((vc2 >> 16) & 0xFF) + ((vc3 >> 16) & 0xFF) + 2) >> 2;
            int a = (((vc0 >>> 24) & 0xFF) + ((vc1 >>> 24) & 0xFF) + ((vc2 >>> 24) & 0xFF) + ((vc3 >>> 24) & 0xFF) + 2) >> 2;
            int ma = (((argb >>> 24) & 0xFF) * a + 127) / 255;
            int mr = (((argb >>> 16) & 0xFF) * r + 127) / 255;
            int mg = (((argb >>> 8) & 0xFF) * g + 127) / 255;
            int mb = ((argb & 0xFF) * b + 127) / 255;
            argb = (ma << 24) | (mr << 16) | (mg << 8) | mb;
        }
        for (int i = 0; i < 4; i++) {
            int o = i * 8;
            ps[i] = new Vec(
                    ox + Float.intBitsToFloat(vd[o]),
                    oy + Float.intBitsToFloat(vd[o + 1]),
                    oz + Float.intBitsToFloat(vd[o + 2]));
            us[i] = Float.intBitsToFloat(vd[o + 4]);
            vts[i] = Float.intBitsToFloat(vd[o + 5]);
            int np = vd[o + 7];
            double nx = ((byte) (np & 0xFF)) / 127.0;
            double ny = ((byte) ((np >> 8) & 0xFF)) / 127.0;
            double nz = ((byte) ((np >> 16) & 0xFF)) / 127.0;
            double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
            ns[i] = nl > 1e-4 ? new Vec(nx / nl, ny / nl, nz / nl) : null;
        }
        Vec fn = ps[1].minus(ps[0]).cross(ps[2].minus(ps[0]));
        double fl = Math.sqrt(fn.dot(fn));
        if (fl <= 1e-10) return nextFaceId;
        Vec fallbackN = fn.times(1.0 / fl);
        for (int i = 0; i < 4; i++) {
            vs[i] = new CompiledMesh.Vertex(ps[i], ns[i] != null ? ns[i] : fallbackN, us[i], vts[i]);
        }

        if (alphaThreshold > 0 && q.getSprite() != null) {
            int pruned = tryEmitAlphaPrunedCutout(q.getSprite(), vs, materialId, translucent, shadowOnly, argb, alphaThreshold, nextFaceId, out);
            if (pruned >= 0) return pruned;
        }

        if (translucent && !shadowOnly && alphaThreshold == 0 && q.getSprite() != null) {
            int splitId = tryEmitSeparatedTranslucentQuad(q.getSprite(), vs, materialId, argb, nextFaceId, out);
            if (splitId >= 0) return splitId;
        }

        CompiledMesh.Tri t0 = new CompiledMesh.Tri(nextFaceId, vs[0], vs[1], vs[2], materialId, argb, translucent);
        if (t0.area2() > 1e-10) out.add(t0);
        CompiledMesh.Tri t1 = new CompiledMesh.Tri(nextFaceId, vs[0], vs[2], vs[3], materialId, argb, translucent);
        if (t1.area2() > 1e-10) out.add(t1);
        return nextFaceId + 1;
    }

    private static final int ALPHA_TRANSPARENT_MAX = 4;
    private static final int ALPHA_OPAQUE_MIN = 250;
    private static final int MAX_SPLIT_GRID = 64;

    private static final class SpriteAlphaMap {
        static final SpriteAlphaMap UNKNOWN = new SpriteAlphaMap(0, 0, false, null);
        final int width;
        final int height;
        final boolean allOpaque;
        final byte[] alpha;

        SpriteAlphaMap(int width, int height, boolean allOpaque, byte[] alpha) {
            this.width = width;
            this.height = height;
            this.allOpaque = allOpaque;
            this.alpha = alpha;
        }

        int alphaAt(int px, int py) {
            if (allOpaque) return 255;
            if (alpha == null || width <= 0 || height <= 0) return 255;
            int cx = px < 0 ? 0 : (px >= width ? width - 1 : px);
            int cy = py < 0 ? 0 : (py >= height ? height - 1 : py);
            return alpha[cy * width + cx] & 0xFF;
        }
    }

    private static final Map<ResourceLocation, SpriteAlphaMap> SPRITE_ALPHA_CACHE = new ConcurrentHashMap<>(512);

    private static SpriteAlphaMap resolveSpriteAlpha(TextureAtlasSprite sprite) {
        if (sprite == null) return SpriteAlphaMap.UNKNOWN;
        SpriteContents contents = sprite.contents();
        if (contents == null) return SpriteAlphaMap.UNKNOWN;
        ResourceLocation name = contents.name();
        if (name == null) return SpriteAlphaMap.UNKNOWN;
        SpriteAlphaMap cached = SPRITE_ALPHA_CACHE.get(name);
        if (cached != null) return cached;

        SpriteAlphaMap computed = loadSpriteAlpha(contents, name);
        SpriteAlphaMap prev = SPRITE_ALPHA_CACHE.putIfAbsent(name, computed);
        return prev != null ? prev : computed;
    }

    private static SpriteAlphaMap loadSpriteAlpha(SpriteContents contents, ResourceLocation name) {
        int sw = contents.width();
        int sh = contents.height();
        if (sw <= 0 || sh <= 0) return SpriteAlphaMap.UNKNOWN;

        NativeImage live = readableImage(contents);
        if (live != null) {
            return extractAlphaMap(live, sw, sh);
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                ResourceLocation texLoc = ResourceLocation.fromNamespaceAndPath(
                        name.getNamespace(), "textures/" + name.getPath() + ".png");
                var resOpt = mc.getResourceManager().getResource(texLoc);
                if (resOpt.isPresent()) {
                    try (var in = resOpt.get().open(); NativeImage loaded = NativeImage.read(in)) {
                        return extractAlphaMap(loaded, sw, sh);
                    }
                }
            }
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Sprite PNG alpha read failed for {}", name, ex);
        }
        return SpriteAlphaMap.UNKNOWN;
    }

    private static SpriteAlphaMap extractAlphaMap(NativeImage img, int spriteW, int spriteH) {
        int w = Math.min(spriteW, img.getWidth());
        int h = Math.min(spriteH, img.getHeight());
        if (w <= 0 || h <= 0) return SpriteAlphaMap.UNKNOWN;
        boolean allOpaque = true;
        byte[] alpha = new byte[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int a = (img.getPixelRGBA(x, y) >>> 24) & 0xFF;
                alpha[row + x] = (byte) a;
                if (a < ALPHA_OPAQUE_MIN) {
                    allOpaque = false;
                }
            }
        }
        return allOpaque ? new SpriteAlphaMap(w, h, true, null) : new SpriteAlphaMap(w, h, false, alpha);
    }

    /**
     * Enforces the strict renderer ingest invariant: only pure opaque ({@code atlas:blocks} /
     * {@code atlas:blocks:cutout}) or pure semi-transparent ({@code atlas:blocks:translucent}) geometry
     * ever enters {@code HexieRenderEngine} — never mixed opaque+translucent quads.
     */
    private static int tryEmitSeparatedTranslucentQuad(TextureAtlasSprite sprite, CompiledMesh.Vertex[] vs,
                                                       String translucentMat, int argb,
                                                       int nextFaceId, List<CompiledMesh.Tri> out) {
        if (((argb >>> 24) & 0xFF) < ALPHA_OPAQUE_MIN) {
            return -1; // vertex/tint alpha makes the entire quad translucent
        }
        SpriteAlphaMap map = resolveSpriteAlpha(sprite);
        if (map == SpriteAlphaMap.UNKNOWN) {
            return -1;
        }
        String opaqueMat = stripTranslucentSuffix(translucentMat);
        String cutoutMat = opaqueMat + ":cutout";
        if (map.allOpaque) {
            return emitQuadTris(vs, opaqueMat, false, argb, nextFaceId, out);
        }

        float u0 = sprite.getU0(), u1 = sprite.getU1();
        float v0 = sprite.getV0(), v1 = sprite.getV1();
        float du = u1 - u0, dv = v1 - v0;
        if (Math.abs(du) < 1e-9f || Math.abs(dv) < 1e-9f) {
            return -1;
        }
        double[] su = new double[4], sv = new double[4];
        double minSu = Double.POSITIVE_INFINITY, maxSu = Double.NEGATIVE_INFINITY;
        double minSv = Double.POSITIVE_INFINITY, maxSv = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            su[i] = (vs[i].u() - u0) / du;
            sv[i] = (vs[i].v() - v0) / dv;
            if (su[i] < minSu) minSu = su[i];
            if (su[i] > maxSu) maxSu = su[i];
            if (sv[i] < minSv) minSv = sv[i];
            if (sv[i] > maxSv) maxSv = sv[i];
        }

        int sw = map.width, sh = map.height;
        boolean canSplitGrid = !isDegenerateQuad(vs) && isAxisAlignedUvRect(su, sv);
        if (!canSplitGrid) {
            boolean hasOpaque = false, hasSemi = false, hasEmpty = false;
            for (int i = 0; i < 4; i++) {
                int px = Math.max(0, Math.min(sw - 1, (int) Math.floor(su[i] * sw)));
                int py = Math.max(0, Math.min(sh - 1, (int) Math.floor(sv[i] * sh)));
                int a = map.alphaAt(px, py);
                if (a <= ALPHA_TRANSPARENT_MAX) hasEmpty = true;
                else if (a >= ALPHA_OPAQUE_MIN) hasOpaque = true;
                else hasSemi = true;
            }
            int stepsU = Math.max(2, Math.min(32, (int) Math.ceil((maxSu - minSu) * sw)));
            int stepsV = Math.max(2, Math.min(32, (int) Math.ceil((maxSv - minSv) * sh)));
            for (int gy = 0; gy < stepsV; gy++) {
                double t = (gy + 0.5) / stepsV;
                for (int gx = 0; gx < stepsU; gx++) {
                    double s = (gx + 0.5) / stepsU;
                    double lu = bilerp(su[0], su[1], su[2], su[3], s, t);
                    double lv = bilerp(sv[0], sv[1], sv[2], sv[3], s, t);
                    int px = Math.max(0, Math.min(sw - 1, (int) Math.floor(lu * sw)));
                    int py = Math.max(0, Math.min(sh - 1, (int) Math.floor(lv * sh)));
                    int a = map.alphaAt(px, py);
                    if (a <= ALPHA_TRANSPARENT_MAX) hasEmpty = true;
                    else if (a >= ALPHA_OPAQUE_MIN) hasOpaque = true;
                    else hasSemi = true;
                }
            }
            if (!hasOpaque && !hasSemi) return nextFaceId;
            if (!hasSemi) {
                return emitQuadTris(vs, hasEmpty ? cutoutMat : opaqueMat, false, argb, nextFaceId, out);
            }
            return -1;
        }

        // Exact texel grid along s (edge 0->3) and t (edge 0->1), preserving arbitrary UV rotation/mirror.
        double spanS = Math.abs(su[3] - su[0]) * sw + Math.abs(sv[3] - sv[0]) * sh;
        double spanT = Math.abs(su[1] - su[0]) * sw + Math.abs(sv[1] - sv[0]) * sh;
        int gsCount = Math.max(1, Math.min(MAX_SPLIT_GRID, (int) Math.ceil(spanS - 1e-4)));
        int gtCount = Math.max(1, Math.min(MAX_SPLIT_GRID, (int) Math.ceil(spanT - 1e-4)));

        byte[] cellKind = new byte[gsCount * gtCount]; // 0 = empty, 1 = opaque, 2 = translucent
        int opaqueCount = 0, transCount = 0, emptyCount = 0;
        for (int gt = 0; gt < gtCount; gt++) {
            double t0 = (double) gt / gtCount;
            double t1 = (double) (gt + 1) / gtCount;
            for (int gs = 0; gs < gsCount; gs++) {
                double s0 = (double) gs / gsCount;
                double s1 = (double) (gs + 1) / gsCount;
                double uA = bilerp(su[0], su[1], su[2], su[3], s0, t0);
                double uB = bilerp(su[0], su[1], su[2], su[3], s1, t1);
                double vA = bilerp(sv[0], sv[1], sv[2], sv[3], s0, t0);
                double vB = bilerp(sv[0], sv[1], sv[2], sv[3], s1, t1);
                int px0 = Math.max(0, Math.min(sw - 1, (int) Math.floor(Math.min(uA, uB) * sw + 1e-6)));
                int px1 = Math.max(0, Math.min(sw - 1, (int) Math.floor(Math.max(uA, uB) * sw - 1e-6)));
                int py0 = Math.max(0, Math.min(sh - 1, (int) Math.floor(Math.min(vA, vB) * sh + 1e-6)));
                int py1 = Math.max(0, Math.min(sh - 1, (int) Math.floor(Math.max(vA, vB) * sh - 1e-6)));
                if (px1 < px0) px1 = px0;
                if (py1 < py0) py1 = py0;
                boolean cOpaque = false, cSemi = false;
                for (int py = py0; py <= py1; py++) {
                    for (int px = px0; px <= px1; px++) {
                        int a = map.alphaAt(px, py);
                        if (a >= ALPHA_OPAQUE_MIN) cOpaque = true;
                        else if (a > ALPHA_TRANSPARENT_MAX) cSemi = true;
                    }
                }
                byte kind;
                if (cSemi) {
                    kind = 2;
                    transCount++;
                } else if (cOpaque) {
                    kind = 1;
                    opaqueCount++;
                } else {
                    kind = 0;
                    emptyCount++;
                }
                cellKind[gt * gsCount + gs] = kind;
            }
        }

        if (opaqueCount == 0 && transCount == 0) {
            return nextFaceId; // 100% transparent quad: drop
        }
        if (transCount == 0) {
            return emitQuadTris(vs, emptyCount > 0 ? cutoutMat : opaqueMat, false, argb, nextFaceId, out);
        }
        if (opaqueCount == 0) {
            return emitQuadTris(vs, translucentMat, true, argb, nextFaceId, out);
        }

        // Mixed single quad: greedy-merge opaque sub-rects into SOLID and semi-transparent sub-rects into TRANSLUCENT.
        int fid = emitGreedyRects(vs, cellKind, gsCount, gtCount, (byte) 1, opaqueMat, false, argb, nextFaceId, out);
        fid = emitGreedyRects(vs, cellKind, gsCount, gtCount, (byte) 2, translucentMat, true, argb, fid, out);
        return fid;
    }

    private static int emitGreedyRects(CompiledMesh.Vertex[] vs, byte[] cellKind,
                                       int gsCount, int gtCount, byte targetKind,
                                       String materialId, boolean translucent, int argb,
                                       int nextFaceId, List<CompiledMesh.Tri> out) {
        int fid = nextFaceId;
        for (int gt = 0; gt < gtCount; gt++) {
            for (int gs = 0; gs < gsCount; gs++) {
                if (cellKind[gt * gsCount + gs] != targetKind) continue;
                int rw = 1;
                while (gs + rw < gsCount && cellKind[gt * gsCount + gs + rw] == targetKind) rw++;
                int rh = 1;
                outerH:
                while (gt + rh < gtCount) {
                    int row = (gt + rh) * gsCount + gs;
                    for (int ds = 0; ds < rw; ds++) {
                        if (cellKind[row + ds] != targetKind) break outerH;
                    }
                    rh++;
                }
                for (int dt = 0; dt < rh; dt++) {
                    int row = (gt + dt) * gsCount + gs;
                    for (int ds = 0; ds < rw; ds++) cellKind[row + ds] = 0;
                }
                double s0 = (double) gs / gsCount, s1 = (double) (gs + rw) / gsCount;
                double t0 = (double) gt / gtCount, t1 = (double) (gt + rh) / gtCount;
                var c0 = bilerpVertex(vs, s0, t0);
                var c1 = bilerpVertex(vs, s0, t1);
                var c2 = bilerpVertex(vs, s1, t1);
                var c3 = bilerpVertex(vs, s1, t0);
                var tri0 = new CompiledMesh.Tri(fid, c0, c1, c2, materialId, argb, translucent);
                if (tri0.area2() > 1e-10) out.add(tri0);
                var tri1 = new CompiledMesh.Tri(fid, c0, c2, c3, materialId, argb, translucent);
                if (tri1.area2() > 1e-10) out.add(tri1);
                fid++;
            }
        }
        return fid;
    }

    private static int emitQuadTris(CompiledMesh.Vertex[] vs, String materialId, boolean translucent,
                                    int argb, int nextFaceId, List<CompiledMesh.Tri> out) {
        CompiledMesh.Tri t0 = new CompiledMesh.Tri(nextFaceId, vs[0], vs[1], vs[2], materialId, argb, translucent);
        if (t0.area2() > 1e-10) out.add(t0);
        CompiledMesh.Tri t1 = new CompiledMesh.Tri(nextFaceId, vs[0], vs[2], vs[3], materialId, argb, translucent);
        if (t1.area2() > 1e-10) out.add(t1);
        return nextFaceId + 1;
    }

    private static String stripTranslucentSuffix(String mat) {
        if (mat == null || mat.isBlank()) return "atlas:blocks";
        if (mat.endsWith(":translucent")) {
            return mat.substring(0, mat.length() - ":translucent".length());
        }
        return "translucent".equals(mat) ? "atlas:blocks" : mat;
    }

    private static int tryEmitAlphaPrunedCutout(TextureAtlasSprite sprite, CompiledMesh.Vertex[] vs,
                                                String materialId, boolean translucent, boolean shadowOnly,
                                                int argb, int alphaThreshold,
                                                int nextFaceId, List<CompiledMesh.Tri> out) {
        SpriteContents contents = sprite.contents();
        if (contents == null) return -1;
        int sw = contents.width(), sh = contents.height();
        if (sw <= 0 || sh <= 0) return -1;
        float u0 = sprite.getU0(), u1 = sprite.getU1();
        float v0 = sprite.getV0(), v1 = sprite.getV1();
        float du = u1 - u0, dv = v1 - v0;
        if (Math.abs(du) < 1e-9f || Math.abs(dv) < 1e-9f) return -1;

        double[] su = new double[4], sv = new double[4];
        double minSu = Double.POSITIVE_INFINITY, maxSu = Double.NEGATIVE_INFINITY;
        double minSv = Double.POSITIVE_INFINITY, maxSv = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            su[i] = (vs[i].u() - u0) / du;
            sv[i] = (vs[i].v() - v0) / dv;
            if (su[i] < minSu) minSu = su[i];
            if (su[i] > maxSu) maxSu = su[i];
            if (sv[i] < minSv) minSv = sv[i];
            if (sv[i] > maxSv) maxSv = sv[i];
        }
        NativeImage img = readableImage(contents);

        boolean canSubdivide = !translucent && !isDegenerateQuad(vs) && isAxisAlignedUvRect(su, sv);
        if (!canSubdivide) {
            return hasAnyOpaqueTexel(contents, img, sw, sh, su, sv, minSu, maxSu, minSv, maxSv, alphaThreshold)
                    ? -1 : nextFaceId;
        }

        int gxCount = Math.max(1, Math.min(32, (int) Math.ceil((maxSu - minSu) * sw)));
        int gyCount = Math.max(1, Math.min(32, (int) Math.ceil((maxSv - minSv) * sh)));

        boolean[] opaque = new boolean[gxCount * gyCount];
        int opaqueCount = 0;
        for (int gy = 0; gy < gyCount; gy++) {
            double t0 = (double) gy / gyCount;
            double t1 = (double) (gy + 1) / gyCount;
            double tm = (gy + 0.5) / gyCount;
            for (int gx = 0; gx < gxCount; gx++) {
                double s0 = (double) gx / gxCount;
                double s1 = (double) (gx + 1) / gxCount;
                double sm = (gx + 0.5) / gxCount;
                boolean isOpaque;
                if (shadowOnly) {
                    double lu = bilerp(su[0], su[1], su[2], su[3], sm, tm);
                    double lv = bilerp(sv[0], sv[1], sv[2], sv[3], sm, tm);
                    int px = Math.max(0, Math.min(sw - 1, (int) Math.floor(lu * sw)));
                    int py = Math.max(0, Math.min(sh - 1, (int) Math.floor(lv * sh)));
                    isOpaque = sampleOpaque(contents, img, px, py, alphaThreshold);
                } else {
                    double uA = bilerp(su[0], su[1], su[2], su[3], s0, t0);
                    double uB = bilerp(su[0], su[1], su[2], su[3], s1, t1);
                    double vA = bilerp(sv[0], sv[1], sv[2], sv[3], s0, t0);
                    double vB = bilerp(sv[0], sv[1], sv[2], sv[3], s1, t1);
                    int px0 = Math.max(0, Math.min(sw - 1, (int) Math.floor(Math.min(uA, uB) * sw)));
                    int px1 = Math.max(0, Math.min(sw - 1, (int) Math.floor(Math.max(uA, uB) * sw - 1e-6)));
                    int py0 = Math.max(0, Math.min(sh - 1, (int) Math.floor(Math.min(vA, vB) * sh)));
                    int py1 = Math.max(0, Math.min(sh - 1, (int) Math.floor(Math.max(vA, vB) * sh - 1e-6)));
                    if (px1 < px0) px1 = px0;
                    if (py1 < py0) py1 = py0;
                    isOpaque = false;
                    cellScan:
                    for (int py = py0; py <= py1; py++) {
                        for (int px = px0; px <= px1; px++) {
                            if (sampleOpaque(contents, img, px, py, alphaThreshold)) {
                                isOpaque = true;
                                break cellScan;
                            }
                        }
                    }
                }
                if (isOpaque) {
                    opaque[gy * gxCount + gx] = true;
                    opaqueCount++;
                }
            }
        }
        if (opaqueCount == 0) return nextFaceId;
        if (opaqueCount == opaque.length) return -1;

        int fid = nextFaceId;
        for (int y = 0; y < gyCount; y++) {
            for (int x = 0; x < gxCount; x++) {
                if (!opaque[y * gxCount + x]) continue;
                int rw = 1;
                while (x + rw < gxCount && opaque[y * gxCount + x + rw]) rw++;
                int rh = 1;
                outerH:
                while (y + rh < gyCount) {
                    int row = (y + rh) * gxCount + x;
                    for (int dx = 0; dx < rw; dx++) {
                        if (!opaque[row + dx]) break outerH;
                    }
                    rh++;
                }
                for (int dy = 0; dy < rh; dy++) {
                    int row = (y + dy) * gxCount + x;
                    for (int dx = 0; dx < rw; dx++) opaque[row + dx] = false;
                }
                double s0 = (double) x / gxCount, s1 = (double) (x + rw) / gxCount;
                double t0 = (double) y / gyCount, t1 = (double) (y + rh) / gyCount;
                var c0 = bilerpVertex(vs, s0, t0);
                var c1 = bilerpVertex(vs, s0, t1);
                var c2 = bilerpVertex(vs, s1, t1);
                var c3 = bilerpVertex(vs, s1, t0);
                var tri0 = new CompiledMesh.Tri(fid, c0, c1, c2, materialId, argb, translucent);
                if (tri0.area2() > 1e-10) out.add(tri0);
                var tri1 = new CompiledMesh.Tri(fid, c0, c2, c3, materialId, argb, translucent);
                if (tri1.area2() > 1e-10) out.add(tri1);
                fid++;
            }
        }
        return fid;
    }

    private static boolean isDegenerateQuad(CompiledMesh.Vertex[] vs) {
        for (int i = 0; i < 4; i++) {
            Vec a = vs[i].pos();
            for (int j = i + 1; j < 4; j++) {
                Vec d = a.minus(vs[j].pos());
                if (d.dot(d) < 1e-8) return true;
            }
        }
        return false;
    }

    private static boolean isAxisAlignedUvRect(double[] su, double[] sv) {
        double du01 = su[1] - su[0], dv01 = sv[1] - sv[0];
        double du03 = su[3] - su[0], dv03 = sv[3] - sv[0];
        double eps = 1e-4;
        boolean aligned = (Math.abs(du01) <= eps && Math.abs(dv03) <= eps)
                || (Math.abs(dv01) <= eps && Math.abs(du03) <= eps);
        if (!aligned) return false;
        return Math.abs((su[0] + du01 + du03) - su[2]) <= eps
                && Math.abs((sv[0] + dv01 + dv03) - sv[2]) <= eps;
    }

    private static boolean hasAnyOpaqueTexel(SpriteContents contents, NativeImage img, int sw, int sh,
                                             double[] su, double[] sv,
                                             double minSu, double maxSu, double minSv, double maxSv,
                                             int alphaThreshold) {
        for (int i = 0; i < 4; i++) {
            int px = Math.max(0, Math.min(sw - 1, (int) Math.floor(su[i] * sw)));
            int py = Math.max(0, Math.min(sh - 1, (int) Math.floor(sv[i] * sh)));
            if (sampleOpaque(contents, img, px, py, alphaThreshold)) return true;
        }
        int stepsU = Math.max(2, Math.min(32, (int) Math.ceil((maxSu - minSu) * sw)));
        int stepsV = Math.max(2, Math.min(32, (int) Math.ceil((maxSv - minSv) * sh)));
        for (int gy = 0; gy < stepsV; gy++) {
            double t = (gy + 0.5) / stepsV;
            for (int gx = 0; gx < stepsU; gx++) {
                double s = (gx + 0.5) / stepsU;
                double lu = bilerp(su[0], su[1], su[2], su[3], s, t);
                double lv = bilerp(sv[0], sv[1], sv[2], sv[3], s, t);
                int px = Math.max(0, Math.min(sw - 1, (int) Math.floor(lu * sw)));
                int py = Math.max(0, Math.min(sh - 1, (int) Math.floor(lv * sh)));
                if (sampleOpaque(contents, img, px, py, alphaThreshold)) return true;
            }
        }
        return false;
    }

    private static NativeImage readableImage(SpriteContents contents) {
        try {
            NativeImage orig = contents.getOriginalImage();
            if (orig != null && orig.getWidth() > 0 && orig.getHeight() > 0) {
                orig.getPixelRGBA(0, 0);
                return orig;
            }
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Sprite original image unreadable for {}", contents.name(), ex);
        }
        return null;
    }

    private static boolean sampleOpaque(SpriteContents contents, NativeImage img, int px, int py, int alphaThreshold) {
        if (img != null) {
            try {
                int alpha = (img.getPixelRGBA(px, py) >>> 24) & 0xFF;
                return alpha >= alphaThreshold;
            } catch (Throwable ex) {
                HexieNeoForgeMod.LOGGER.debug("Sprite pixel alpha read failed at ({}, {}) for {}", px, py, contents.name(), ex);
            }
        }
        ResourceLocation name = contents.name();
        if (name != null) {
            SpriteAlphaMap cached = SPRITE_ALPHA_CACHE.get(name);
            if (cached == null) {
                cached = loadSpriteAlpha(contents, name);
                SpriteAlphaMap prev = SPRITE_ALPHA_CACHE.putIfAbsent(name, cached);
                if (prev != null) cached = prev;
            }
            if (cached != SpriteAlphaMap.UNKNOWN) {
                return cached.alphaAt(px, py) >= alphaThreshold;
            }
        }
        try {
            return !contents.isTransparent(0, px, py);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static double bilerp(double v0, double v1, double v2, double v3, double s, double t) {
        double a = v0 + (v1 - v0) * t;
        double b = v3 + (v2 - v3) * t;
        return a + (b - a) * s;
    }

    private static CompiledMesh.Vertex bilerpVertex(CompiledMesh.Vertex[] vs, double s, double t) {
        double px = bilerp(vs[0].pos().x(), vs[1].pos().x(), vs[2].pos().x(), vs[3].pos().x(), s, t);
        double py = bilerp(vs[0].pos().y(), vs[1].pos().y(), vs[2].pos().y(), vs[3].pos().y(), s, t);
        double pz = bilerp(vs[0].pos().z(), vs[1].pos().z(), vs[2].pos().z(), vs[3].pos().z(), s, t);
        double nx = bilerp(vs[0].normal().x(), vs[1].normal().x(), vs[2].normal().x(), vs[3].normal().x(), s, t);
        double ny = bilerp(vs[0].normal().y(), vs[1].normal().y(), vs[2].normal().y(), vs[3].normal().y(), s, t);
        double nz = bilerp(vs[0].normal().z(), vs[1].normal().z(), vs[2].normal().z(), vs[3].normal().z(), s, t);
        double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
        Vec n = nl > 1e-6 ? new Vec(nx / nl, ny / nl, nz / nl) : vs[0].normal();
        double u = bilerp(vs[0].u(), vs[1].u(), vs[2].u(), vs[3].u(), s, t);
        double v = bilerp(vs[0].v(), vs[1].v(), vs[2].v(), vs[3].v(), s, t);
        return new CompiledMesh.Vertex(new Vec(px, py, pz), n, u, v);
    }
}
