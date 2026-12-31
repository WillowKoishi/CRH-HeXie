package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.ParametricWindowSpec;
import dev.hexie.renderer.parse.PlaneFrame;
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * Standalone renderer Channel F world-block opening cutout controller.
 *
 * <ul>
 *   <li>Intercepts vanilla ({@code SectionCompiler}) and Sodium ({@code BlockRenderer}) chunk meshing
 *       through {@link OpeningCutoutHost}, cutting parametric windows with {@link StickerModifiedModelCache}.</li>
 *   <li>Pre-tests cached model local AABBs against opening AABBs BEFORE compiling halo neighbors
 *       in the 3x4x3 multi-block neighborhood (eliminating the 35/36 halo compile storm).</li>
 *   <li>Restores {@link Block#shouldRenderFace} face culling, unculled back-depth slab probing,
 *       unconditional {@code region.getShade(faceDir, true)} directional shading, merged 4-vertex quad
 *       emission, multi-block connected cut clustering, {@code externallyRenderedCuts}, {@link #forLevel}
 *       preview isolation, and 6-neighbor + {@code below(2)} + {@link ClientRenderState#sectionRevision}
 *       shadow dirtying.</li>
 *   <li>Detects {@code "transient" > 0.5} during Gizmo dragging and passes {@code persistToCache = !anyTransient}
 *       into {@link StickerModifiedModelCache} so live drags never pollute persistent caches.</li>
 *   <li>All static model/cutout lookup caches are strictly append-only persistent-tier (zero LRU eviction,
 *       zero size-cap eviction, zero chunk-unload eviction). {@link #clear()} clears ONLY active runtime
 *       world opening registrations on disconnect / dimension switch.</li>
 * </ul>
 */
public final class OpeningCutoutController {
    private static final ResourceLocation WHITE_SPRITE_ID =
            ResourceLocation.fromNamespaceAndPath("hexie", "block/white_pixel");
    private static final double WINDOW_ENTRY_MIN_W = -0.85;
    private static final double WINDOW_ENTRY_MAX_W = 1.05;
    private static final double WINDOW_MAX_LAYER_THICKNESS = 1.35;

    /** One world-anchored parametric window opening submitted via Channel F. */
    public record WindowOpening(
            long openingId,
            Pose placement,
            Vec inwardNormal,
            Map<String, Double> parameters
    ) {
        public WindowOpening {
            placement = placement == null ? Pose.IDENTITY : placement;
            inwardNormal = inwardNormal == null ? new Vec(0, 0, 1) : inwardNormal;
            parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        }

        /** True when marked as a transient mid-drag Gizmo edit ({@code "transient" > 0.5}). */
        public boolean isTransient() {
            return StickerModifiedModelCache.isTransientParameters(parameters);
        }
    }

    /** Fallback compiler returning block-local geometry when the baked model emits no quads. */
    @FunctionalInterface
    public interface BlockMeshProvider {
        CompiledMesh compile(BlockAndTintGetter region, BlockPos pos, BlockState state,
                             BakedModel model, ModelData modelData, RenderType layer);
    }

    /** Connected component of co-cut world blocks &amp; windows for unified seamless cluster rendering. */
    public record CutCluster(
            long clusterKey,
            Set<BlockPos> cells,
            List<WindowOpening> openings,
            Set<Direction.Axis> cutAxes
    ) {
        public CutCluster {
            cells = cells == null ? Set.of() : Set.copyOf(cells);
            openings = openings == null ? List.of() : List.copyOf(openings);
            cutAxes = cutAxes == null ? Set.of() : Set.copyOf(cutAxes);
        }
    }

    private record ModelAabbKey(BakedModel model, BlockState state, RenderType renderType) {}

    private record LocalAabb(float minX, float minY, float minZ, float maxX, float maxY, float maxZ, boolean empty) {
        static final LocalAabb EMPTY = new LocalAabb(0f, 0f, 0f, 0f, 0f, 0f, true);

        boolean extendsOutsideUnitCell() {
            return !empty && (minX < -0.02f || maxX > 1.02f
                    || minY < -0.02f || maxY > 1.02f
                    || minZ < -0.02f || maxZ > 1.02f);
        }
    }

    private static final class IndexedWindow {
        final WindowOpening source;
        final PlaneFrame worldFrame;
        final ParametricWindowSpec spec;
        final Direction facing;
        final BlockPos anchorPos;
        final Set<BlockPos> affectedPositions;
        final double minX, minY, minZ, maxX, maxY, maxZ;
        final boolean isTransient;

        IndexedWindow(WindowOpening source, PlaneFrame worldFrame, ParametricWindowSpec spec,
                      Direction facing, BlockPos anchorPos, Set<BlockPos> affectedPositions,
                      double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                      boolean isTransient) {
            this.source = source;
            this.worldFrame = worldFrame;
            this.spec = spec;
            this.facing = facing;
            this.anchorPos = anchorPos;
            this.affectedPositions = affectedPositions;
            this.minX = minX; this.minY = minY; this.minZ = minZ;
            this.maxX = maxX; this.maxY = maxY; this.maxZ = maxZ;
            this.isTransient = isTransient;
        }

        boolean overlapsWorldAabb(double bMinX, double bMinY, double bMinZ,
                                  double bMaxX, double bMaxY, double bMaxZ) {
            return bMaxX >= minX && bMinX <= maxX
                    && bMaxY >= minY && bMinY <= maxY
                    && bMaxZ >= minZ && bMinZ <= maxZ;
        }

        boolean overlapsAnyAffectedCell(double bMinX, double bMinY, double bMinZ,
                                        double bMaxX, double bMaxY, double bMaxZ) {
            boolean flatX = (bMaxX - bMinX) < 1e-4;
            boolean flatY = (bMaxY - bMinY) < 1e-4;
            boolean flatZ = (bMaxZ - bMinZ) < 1e-4;
            for (BlockPos bp : affectedPositions) {
                double cx0 = bp.getX(), cy0 = bp.getY(), cz0 = bp.getZ();
                double cx1 = cx0 + 1.0, cy1 = cy0 + 1.0, cz1 = cz0 + 1.0;
                boolean ox = flatX ? (bMinX >= cx0 - 0.01 && bMaxX <= cx1 + 0.01) : (bMaxX > cx0 + 1e-4 && bMinX < cx1 - 1e-4);
                if (!ox) continue;
                boolean oy = flatY ? (bMinY >= cy0 - 0.01 && bMaxY <= cy1 + 0.01) : (bMaxY > cy0 + 1e-4 && bMinY < cy1 - 1e-4);
                if (!oy) continue;
                boolean oz = flatZ ? (bMinZ >= cz0 - 0.01 && bMaxZ <= cz1 + 0.01) : (bMaxZ > cz0 + 1e-4 && bMinZ < cz1 - 1e-4);
                if (oz) return true;
            }
            return false;
        }

        StickerModifiedModelCache.WindowOp toLocalOp(BlockPos blockPos) {
            Vec orig = worldFrame.origin();
            Vec localOrig = new Vec(
                    orig.x() - blockPos.getX(),
                    orig.y() - blockPos.getY(),
                    orig.z() - blockPos.getZ());
            PlaneFrame localFrame = new PlaneFrame(localOrig, worldFrame.u(), worldFrame.v(), worldFrame.w());
            return new StickerModifiedModelCache.WindowOp(localFrame, spec);
        }
    }

    /** Strictly append-only persistent-tier model local-AABB lookup (zero LRU, zero eviction). */
    private static final ConcurrentHashMap<ModelAabbKey, LocalAabb> MODEL_AABB_CACHE = new ConcurrentHashMap<>();

    private volatile BlockMeshProvider blockMeshProvider;
    private volatile List<IndexedWindow> activeWindows = List.of();
    private volatile List<WindowOpening> activeOpeningsSnapshot = List.of();
    private volatile Map<BlockPos, List<IndexedWindow>> blockWindows = Map.of();
    private volatile Map<BlockPos, List<IndexedWindow>> nearBlockWindows = Map.of();
    private volatile Set<BlockPos> externallyRenderedCuts = Set.of();
    private volatile it.unimi.dsi.fastutil.longs.LongOpenHashSet affectedExposeSections =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet(0);

    /** Runtime-only shadow cache for active cut blocks in the current world (block-local opaque triangles). */
    private final ConcurrentHashMap<BlockPos, Map<RenderType, List<CompiledMesh.Tri>>> activeCutShadowTris =
            new ConcurrentHashMap<>();
    private final Object shadowLock = new Object();
    private volatile long indexGeneration;

    private final List<Consumer<Set<BlockPos>>> cutChangedListeners = new CopyOnWriteArrayList<>();
    private final Map<BlockGetter, OpeningCutoutController> previewControllers =
            Collections.synchronizedMap(new WeakHashMap<>());
    private volatile boolean hasPreviewControllers;

    public OpeningCutoutController() {}

    public void setBlockMeshProvider(BlockMeshProvider provider) {
        this.blockMeshProvider = provider;
    }

    public void addCutChangedListener(Consumer<Set<BlockPos>> listener) {
        if (listener != null && !cutChangedListeners.contains(listener)) {
            cutChangedListeners.add(listener);
        }
    }

    public void removeCutChangedListener(Consumer<Set<BlockPos>> listener) {
        if (listener != null) cutChangedListeners.remove(listener);
    }

    /** Returns an isolated controller for a virtual preview level if registered, otherwise {@code this}. */
    public OpeningCutoutController forLevel(BlockGetter level) {
        if (level == null || !hasPreviewControllers) return this;
        OpeningCutoutController preview = previewControllers.get(level);
        return preview != null ? preview : this;
    }

    /**
     * Registers an isolated cutout index for a virtual preview level (e.g. schematic / blueprint preview).
     * Automatically removed when the returned handle is closed or when {@code previewLevel} is GC'd.
     */
    public AutoCloseable registerPreviewLevel(BlockGetter previewLevel, List<WindowOpening> openings) {
        Objects.requireNonNull(previewLevel, "previewLevel");
        OpeningCutoutController isolated = new OpeningCutoutController();
        isolated.setBlockMeshProvider(this.blockMeshProvider);
        isolated.updateWorldOpeningsInternal(openings, Set.of(), false);
        previewControllers.put(previewLevel, isolated);
        hasPreviewControllers = true;
        return () -> {
            previewControllers.remove(previewLevel, isolated);
            hasPreviewControllers = !previewControllers.isEmpty();
        };
    }

    public void unregisterPreviewLevel(BlockGetter previewLevel) {
        if (previewLevel != null) {
            previewControllers.remove(previewLevel);
            hasPreviewControllers = !previewControllers.isEmpty();
        }
    }

    /**
     * Atomically replaces all active world parametric window openings and externally-rendered cut cells,
     * dirtying only genuinely changed blocks, their 6-neighbors + {@code below(2)}, and shadow/light sections.
     */
    public synchronized void updateWorldOpenings(List<WindowOpening> openings, Set<BlockPos> externalCuts) {
        updateWorldOpeningsInternal(openings, externalCuts, true);
    }

    private void updateWorldOpeningsInternal(List<WindowOpening> openings, Set<BlockPos> externalCuts,
                                             boolean notifyWorld) {
        List<WindowOpening> nextOpenings = (openings == null || openings.isEmpty())
                ? List.of() : List.copyOf(openings);
        Set<BlockPos> nextExternal = toImmutablePosSet(externalCuts);

        if (nextOpenings.equals(activeOpeningsSnapshot) && nextExternal.equals(externallyRenderedCuts)) {
            return;
        }

        List<IndexedWindow> prevIndexed = activeWindows;
        Set<BlockPos> prevExternal = externallyRenderedCuts;

        List<IndexedWindow> nextIndexed = new ArrayList<>(nextOpenings.size());
        for (int i = 0; i < nextOpenings.size(); i++) {
            IndexedWindow iw = indexWindow(nextOpenings.get(i));
            if (iw != null) nextIndexed.add(iw);
        }

        Set<BlockPos> dirty = new HashSet<>();
        Set<WindowOpening> prevSet = new HashSet<>(prevIndexed.size() * 2 + 1);
        for (IndexedWindow w : prevIndexed) prevSet.add(w.source);
        Set<WindowOpening> nextSet = new HashSet<>(nextIndexed.size() * 2 + 1);
        for (IndexedWindow w : nextIndexed) nextSet.add(w.source);

        for (IndexedWindow w : prevIndexed) {
            if (!nextSet.contains(w.source)) collectDirty(w, dirty);
        }
        for (IndexedWindow w : nextIndexed) {
            if (!prevSet.contains(w.source)) collectDirty(w, dirty);
        }
        for (BlockPos bp : prevExternal) {
            if (!nextExternal.contains(bp)) collectDirtyPos(bp, dirty);
        }
        for (BlockPos bp : nextExternal) {
            if (!prevExternal.contains(bp)) collectDirtyPos(bp, dirty);
        }

        rebuildSpatialIndex(nextIndexed, nextOpenings, nextExternal);
        synchronized (shadowLock) {
            indexGeneration++;
            activeCutShadowTris.clear();
        }

        if (!dirty.isEmpty()) {
            if (notifyWorld) {
                notifyCutListeners(dirty);
                markShadowSectionsDirty(dirty);
                markTerrainSectionsDirty(dirty, prevExternal, nextExternal);
            }
        }
    }

    /**
     * Atomically swaps the set of cut blocks rendered externally by HeXie's renderer (and thus omitted
     * from terrain chunk meshes), dirtying only blocks entering or leaving the set + their neighbors.
     */
    public synchronized void setExternallyRenderedCuts(Set<BlockPos> nextCuts) {
        Set<BlockPos> prev = externallyRenderedCuts;
        Set<BlockPos> next = toImmutablePosSet(nextCuts);
        if (prev.equals(next)) return;

        Set<BlockPos> changed = new HashSet<>();
        for (BlockPos p : prev) {
            if (!next.contains(p)) collectDirtyPos(p, changed);
        }
        for (BlockPos p : next) {
            if (!prev.contains(p)) collectDirtyPos(p, changed);
        }
        externallyRenderedCuts = next;
        affectedExposeSections = buildExposeSections(blockWindows.keySet(), next);
        synchronized (shadowLock) {
            indexGeneration++;
            activeCutShadowTris.clear();
        }
        if (!changed.isEmpty()) {
            markShadowSectionsDirty(changed);
            markTerrainSectionsDirty(changed, prev, next);
        }
    }

    /**
     * Clears ONLY active runtime world opening registrations (call strictly on server disconnect /
     * logout — NEVER on {@code ChunkEvent.Unload}).
     * NEVER evicts persistent {@link StickerModifiedModelCache} or {@code MODEL_AABB_CACHE} entries.
     */
    public synchronized void clear() {
        if (activeWindows.isEmpty() && externallyRenderedCuts.isEmpty()
                && activeCutShadowTris.isEmpty() && previewControllers.isEmpty()) {
            return;
        }
        Set<BlockPos> dirty = new HashSet<>();
        for (IndexedWindow w : activeWindows) {
            collectDirty(w, dirty);
        }
        for (BlockPos bp : externallyRenderedCuts) {
            collectDirtyPos(bp, dirty);
        }
        activeWindows = List.of();
        activeOpeningsSnapshot = List.of();
        blockWindows = Map.of();
        nearBlockWindows = Map.of();
        externallyRenderedCuts = Set.of();
        affectedExposeSections = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(0);
        synchronized (shadowLock) {
            indexGeneration++;
            activeCutShadowTris.clear();
        }
        previewControllers.clear();

        if (!dirty.isEmpty()) {
            notifyCutListeners(dirty);
            markShadowSectionsDirty(dirty);
            markTerrainSectionsDirty(dirty, Set.of(), Set.of());
        }
    }

    /**
     * Clears ONLY active world openings, cuts, and cached shadows on dimension switch without
     * touching {@code previewControllers} or dirtying newly-entered terrain sections.
     */
    public synchronized void clearWorldOpeningsOnly() {
        activeWindows = List.of();
        activeOpeningsSnapshot = List.of();
        blockWindows = Map.of();
        nearBlockWindows = Map.of();
        externallyRenderedCuts = Set.of();
        affectedExposeSections = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(0);
        synchronized (shadowLock) {
            indexGeneration++;
            activeCutShadowTris.clear();
        }
    }

    public List<WindowOpening> snapshotActiveOpenings() {
        return activeOpeningsSnapshot;
    }

    /** Immutable footprint, including air and positions in chunks that have not arrived yet. */
    public Set<BlockPos> snapshotCutPositions() {
        return blockWindows.keySet();
    }

    /**
     * Partitions all active world window openings and their affected cells into connected components
     * (connected via shared {@link WindowOpening} OR 6-neighbor adjacency) so multi-block / cross-chunk
     * cutouts can be compiled as one seamless unified mesh.
     */
    public List<CutCluster> connectedCutClusters() {
        return computeConnectedCutClusters(null, null);
    }

    /**
     * Connected cut clustering with optional world root-resolution (for invisible multi-block member cells
     * up to 2 blocks above a non-air root) and optional cell exclusion filter (e.g. StaticShell blocks).
     */
    public List<CutCluster> computeConnectedCutClusters(BlockGetter level, Predicate<BlockPos> excludeCell) {
        List<IndexedWindow> windows = activeWindows;
        if (windows.isEmpty()) return List.of();

        Map<BlockPos, List<IndexedWindow>> blockToWins = new LinkedHashMap<>();
        for (int i = 0; i < windows.size(); i++) {
            IndexedWindow iw = windows.get(i);
            for (BlockPos raw : iw.affectedPositions) {
                BlockPos target = resolveClusterTarget(level, raw, excludeCell);
                if (target == null || !iw.worldFrame.inAnchorLayer(target.getX(), target.getY(), target.getZ())) continue;
                blockToWins.computeIfAbsent(target, k -> new ArrayList<>(2)).add(iw);
            }
        }
        if (blockToWins.isEmpty()) return List.of();

        Map<IndexedWindow, List<BlockPos>> winToBlocks = new HashMap<>(windows.size() * 2);
        for (Map.Entry<BlockPos, List<IndexedWindow>> entry : blockToWins.entrySet()) {
            for (IndexedWindow iw : entry.getValue()) {
                winToBlocks.computeIfAbsent(iw, k -> new ArrayList<>(4)).add(entry.getKey());
            }
        }

        Set<BlockPos> visited = new HashSet<>(blockToWins.size() * 2);
        List<CutCluster> clusters = new ArrayList<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();

        for (BlockPos seed : blockToWins.keySet()) {
            if (!visited.add(seed)) continue;
            Set<BlockPos> clusterCells = new LinkedHashSet<>();
            Set<IndexedWindow> clusterWins = new LinkedHashSet<>();
            queue.add(seed);
            while (!queue.isEmpty()) {
                BlockPos cur = queue.poll();
                clusterCells.add(cur);
                List<IndexedWindow> wins = blockToWins.get(cur);
                if (wins != null) {
                    for (IndexedWindow w : wins) {
                        if (clusterWins.add(w)) {
                            for (BlockPos other : winToBlocks.getOrDefault(w, List.of())) {
                                if (visited.add(other)) queue.add(other);
                            }
                        }
                    }
                }
                for (Direction d : Direction.values()) {
                    BlockPos nb = cur.relative(d);
                    if (blockToWins.containsKey(nb) && visited.add(nb)) {
                        queue.add(nb);
                    }
                }
            }

            long minKey = Long.MAX_VALUE;
            for (BlockPos bp : clusterCells) {
                long k = bp.asLong();
                if (k < minKey) minKey = k;
            }
            EnumSet<Direction.Axis> axes = EnumSet.noneOf(Direction.Axis.class);
            List<WindowOpening> openings = new ArrayList<>(clusterWins.size());
            for (IndexedWindow w : clusterWins) {
                axes.add(w.facing.getAxis());
                openings.add(w.source);
            }
            clusters.add(new CutCluster(minKey, clusterCells, openings, axes));
        }
        return clusters;
    }

    private static BlockPos resolveClusterTarget(BlockGetter level, BlockPos raw, Predicate<BlockPos> excludeCell) {
        if (excludeCell != null && excludeCell.test(raw)) return null;
        if (level == null) return raw.immutable();
        BlockState state = level.getBlockState(raw);
        if (state.isAir()) return null;
        if (state.getRenderShape() != RenderShape.INVISIBLE) return raw.immutable();
        // Invisible multi-block member cell: locate non-air visible root up to 2 blocks below
        for (int dy = 1; dy <= 2; dy++) {
            BlockPos below = raw.below(dy);
            if (excludeCell != null && excludeCell.test(below)) continue;
            BlockState bs = level.getBlockState(below);
            if (!bs.isAir() && bs.getRenderShape() != RenderShape.INVISIBLE) {
                return below.immutable();
            }
        }
        return raw.immutable();
    }

    // ---- Fast Lock-Free Spatial Queries (safe on chunk-builder worker threads) ----

    public boolean hasAnyOpenings() {
        return !activeOpeningsSnapshot.isEmpty() || !externallyRenderedCuts.isEmpty();
    }

    /** Zero-allocation O(1) section fast-reject for chunk-meshing occlusion hooks. */
    public boolean mayExposeFaceInSection(BlockPos pos) {
        var secs = affectedExposeSections;
        if (secs.isEmpty() || pos == null) return false;
        return secs.contains(net.minecraft.core.SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
    }

    public boolean hasWindowCutAt(BlockPos pos) {
        return pos != null && !blockWindows.isEmpty() && blockWindows.containsKey(pos);
    }

    public boolean hasCandidateCutAt(BlockPos pos) {
        return pos != null && !nearBlockWindows.isEmpty() && nearBlockWindows.containsKey(pos);
    }

    public boolean isExternallyRenderedCut(BlockPos pos) {
        return pos != null && !externallyRenderedCuts.isEmpty() && externallyRenderedCuts.contains(pos);
    }

    /** True when VisGraph must skip marking {@code pos} opaque so rooms behind custom windows stay visible. */
    public boolean shouldSkipVisGraphOpaque(BlockPos pos) {
        return hasWindowCutAt(pos) || isExternallyRenderedCut(pos);
    }

    /** True when {@code pos} has cut shadow geometry (direct window cut OR actually-cut multi-block root). */
    public boolean hasCutShadowAt(BlockPos pos) {
        return pos != null && (hasWindowCutAt(pos) || activeCutShadowTris.containsKey(pos));
    }

    /** Expose faces across window layers, including independently cut neighbours. Cull coplanar seams. */
    public boolean shouldExposeFaceIntoCut(BlockPos pos, Direction side, BlockPos neighborPos) {
        if (blockWindows.isEmpty() && externallyRenderedCuts.isEmpty()) return false;
        List<IndexedWindow> neighborWins = blockWindows.get(neighborPos);
        if (neighborWins != null) {
            // Two windows on adjacent layers can have different footprints. Keep the face
            // visible through the other opening, even when this block also has a cut.
            for (int i = 0; i < neighborWins.size(); i++) {
                if (neighborWins.get(i).facing.getAxis() == side.getAxis()) return true;
            }
        }
        return externallyRenderedCuts.contains(neighborPos)
                && !externallyRenderedCuts.contains(pos) && !blockWindows.containsKey(pos);
    }

    /**
     * Returns block-local opaque shadow triangles (cut host + window frame) for {@code pos}.
     * Externally-rendered cuts already cast exact shadows from {@code HexieRenderEngine} sections.
     */
    public List<CompiledMesh.Tri> cachedCutShadowTris(BlockPos pos) {
        if (pos == null || isExternallyRenderedCut(pos)) return List.of();
        Map<RenderType, List<CompiledMesh.Tri>> byLayer = activeCutShadowTris.get(pos);
        if (byLayer != null && !byLayer.isEmpty()) {
            return flattenShadowLayers(byLayer);
        }
        if (!hasWindowCutAt(pos)) return List.of();

        // Lazy fallback if WorldCasters probes before chunk meshing has tessellated this block
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.getBlockRenderer() == null) return List.of();
        BlockPos imm = pos.immutable();
        BlockState state = mc.level.getBlockState(imm);
        if (state.isAir() || state.getRenderShape() == RenderShape.INVISIBLE) return List.of();

        long gen = this.indexGeneration;
        List<IndexedWindow> exactWins = blockWindows.get(imm);
        if (exactWins == null || exactWins.isEmpty()) return List.of();

        BakedModel model = mc.getBlockRenderer().getBlockModel(state);
        RandomSource rand = RandomSource.create(state.getSeed(imm));
        ModelData modelData = model.getModelData(mc.level, imm, state, mc.level.getModelData(imm));
        var renderTypes = BlockModelLayers.resolve(model, state, rand, modelData);
        List<CompiledMesh.Tri> combined = new ArrayList<>();
        boolean anyTransient = isAnyTransient(exactWins);
        List<StickerModifiedModelCache.WindowOp> localOps = toLocalOps(exactWins, imm);
        boolean frameIncluded = false;

        for (RenderType rt : renderTypes) {
            if (rt == RenderType.translucent() || rt == RenderType.tripwire()) continue;
            CompiledMesh localHost = buildBlockLocalMesh(mc.level, imm, state, model, rand, modelData, rt, exactWins);
            if (localHost.isEmpty()) continue;
            StickerModifiedModelCache.WorldCutResult cut =
                    StickerModifiedModelCache.getOrCutWorldBlock(localHost, localOps, !anyTransient);
            if (!cut.modified()) continue;
            List<CompiledMesh.Tri> layerOpaque = extractOpaqueShadowTris(cut, !frameIncluded);
            frameIncluded = true;
            recordCutShadowTris(imm, rt, layerOpaque, gen);
            combined.addAll(layerOpaque);
        }
        return combined;
    }

    // ---- Chunk-Meshing Cutout Tessellation (Vanilla SectionCompiler & Sodium BlockRenderer) ----

    /**
     * Replaces vanilla/Sodium block tessellation for blocks overlapped by active parametric window cutouts.
     * Pre-tests cached model AABB against window AABBs BEFORE compiling any neighbor block in the 3x4x3 halo.
     */
    public boolean tesselateCutBlock(BlockRenderDispatcher dispatcher, BlockState state, BlockPos pos,
                                     BlockAndTintGetter region, PoseStack pose, VertexConsumer layerConsumer,
                                     Function<RenderType, VertexConsumer> layerSupplier, RandomSource random,
                                     ModelData modelData, RenderType renderType) {
        return tesselateCutBlock(dispatcher, state, pos, region, pose, layerConsumer, layerSupplier,
                random, modelData, renderType, true);
    }

    public boolean tesselateCutBlock(BlockRenderDispatcher dispatcher, BlockState state, BlockPos pos,
                                     BlockAndTintGetter region, PoseStack pose, VertexConsumer layerConsumer,
                                     Function<RenderType, VertexConsumer> layerSupplier, RandomSource random,
                                     ModelData modelData, RenderType renderType, boolean emitWindowAttachments) {
        long gen = this.indexGeneration;
        List<IndexedWindow> exactWins = blockWindows.get(pos);
        List<IndexedWindow> nearWins = nearBlockWindows.get(pos);
        if ((exactWins == null || exactWins.isEmpty()) && (nearWins == null || nearWins.isEmpty())) {
            return false;
        }
        if (state.isAir()) return false;

        BakedModel model = dispatcher.getBlockModel(state);
        ModelData safeModelData = modelData != null ? modelData : ModelData.EMPTY;

        // Step 1 (P1 #4): Fast AABB pre-test BEFORE compiling any block mesh or calling canonicalize().
        // Ordinary neighbors in the plane need no mesh compilation.
        LocalAabb localAabb = getOrComputeModelAabb(model, state, safeModelData, renderType, pos);
        boolean hasExact = exactWins != null && !exactWins.isEmpty();

        List<IndexedWindow> applicable;
        if (localAabb.empty) {
            // Custom procedural block (e.g. FreePaint panel with RenderShape.INVISIBLE) or empty layer
            if (!hasExact || blockMeshProvider == null || state.getRenderShape() != RenderShape.INVISIBLE) {
                return false;
            }
            applicable = exactWins;
        } else {
            boolean extendsOutside = localAabb.extendsOutsideUnitCell();
            if (!hasExact && !extendsOutside) {
                // Ordinary 1x1x1 halo neighbor outside exact blockWindows: zero compile, immediate skip!
                return false;
            }
            double bMinX = pos.getX() + localAabb.minX;
            double bMinY = pos.getY() + localAabb.minY;
            double bMinZ = pos.getZ() + localAabb.minZ;
            double bMaxX = pos.getX() + localAabb.maxX;
            double bMaxY = pos.getY() + localAabb.maxY;
            double bMaxZ = pos.getZ() + localAabb.maxZ;

            applicable = selectOverlappingWindows(exactWins, nearWins, extendsOutside,
                    bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ);
            if (applicable.isEmpty()) {
                return false;
            }
        }

        // Step 2: Compile block-local geometry with Block.shouldRenderFace culling + unculled back-depth probe
        CompiledMesh localHost = localAabb.empty
                ? compileCustomFallbackLocal(region, pos, state, model, safeModelData, renderType)
                : buildBlockLocalMesh(region, pos, state, model, random, safeModelData, renderType, applicable);
        if (localHost.isEmpty()) {
            return false;
        }

        // Step 3 (CP1 F-03): Check Gizmo-drag "transient" > 0.5 flag -> skip persistent RAM/disk writes
        boolean anyTransient = isAnyTransient(applicable);
        boolean persistToCache = !anyTransient;
        List<StickerModifiedModelCache.WindowOp> localOps = toLocalOps(applicable, pos);

        StickerModifiedModelCache.WorldCutResult cut =
                StickerModifiedModelCache.getOrCutWorldBlock(localHost, localOps, persistToCache);
        if (!cut.modified()) {
            return false;
        }

        // Record block-local opaque shadow triangles for WorldCasters (skipping translucent layers)
        if (renderType != RenderType.translucent() && renderType != RenderType.tripwire()) {
            recordCutShadowTris(pos.immutable(), renderType, extractOpaqueShadowTris(cut, true), gen);
        }

        // Step 4: Emit merged 4-vertex quads with unconditional region.getShade(faceDir, true) (P0 #8 fix!)
        Direction primaryFacing = applicable.getFirst().facing;
        int frontLight = LevelRenderer.getLightColor(region, pos.relative(primaryFacing));
        int backLight = LevelRenderer.getLightColor(region, pos.relative(primaryFacing.getOpposite()));
        int centerLight = LevelRenderer.getLightColor(region, pos);
        int midLight = maxLight(maxLight(frontLight, backLight), centerLight);
        if (frontLight == 0) frontLight = midLight;
        if (backLight == 0) backLight = midLight;

        PoseStack.Pose mat = pose.last();
        if (!cut.cutHost().isEmpty()) {
            emitMergedHostMesh(layerConsumer, mat, cut.cutHost(), pos, region, midLight);
        }

        if (emitWindowAttachments && (!cut.windowFrame().isEmpty() || !cut.windowGlass().isEmpty())) {
            float uMid = 0f, vMid = 0f;
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                TextureAtlasSprite white = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(WHITE_SPRITE_ID);
                if (white != null) {
                    uMid = (white.getU0() + white.getU1()) * 0.5f;
                    vMid = (white.getV0() + white.getV1()) * 0.5f;
                }
            }
            Vec outward = new Vec(primaryFacing.getStepX(), primaryFacing.getStepY(), primaryFacing.getStepZ());
            if (!cut.windowFrame().isEmpty()) {
                VertexConsumer solidBuf = layerSupplier.apply(RenderType.solid());
                emitMergedColoredMesh(solidBuf, mat, cut.windowFrame(), region, outward,
                        frontLight, backLight, midLight, uMid, vMid);
            }
            if (!cut.windowGlass().isEmpty()) {
                VertexConsumer transBuf = layerSupplier.apply(RenderType.translucent());
                emitMergedColoredMesh(transBuf, mat, cut.windowGlass(), region, outward,
                        midLight, midLight, midLight, uMid, vMid);
            }
        }
        return true;
    }

    // ---- Model Local AABB Pre-Test (Strictly Append-Only Persistent Lookup) ----

    private static LocalAabb getOrComputeModelAabb(BakedModel model, BlockState state,
                                                   ModelData modelData, RenderType renderType, BlockPos pos) {
        if (model == null) return LocalAabb.EMPTY;
        if (modelData == ModelData.EMPTY) {
            ModelAabbKey key = new ModelAabbKey(model, state, renderType);
            LocalAabb cached = MODEL_AABB_CACHE.get(key);
            if (cached != null) return cached;
            LocalAabb computed = scanModelAabb(model, state, ModelData.EMPTY, renderType, 42L);
            LocalAabb prev = MODEL_AABB_CACHE.putIfAbsent(key, computed);
            return prev != null ? prev : computed;
        }
        return scanModelAabb(model, state, modelData, renderType, state.getSeed(pos));
    }

    private static LocalAabb scanModelAabb(BakedModel model, BlockState state, ModelData modelData,
                                           RenderType renderType, long seed) {
        RandomSource rand = RandomSource.create(seed);
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        boolean any = false;

        for (int side = -1; side < 6; side++) {
            rand.setSeed(seed);
            Direction dir = side < 0 ? null : Direction.values()[side];
            List<BakedQuad> quads = model.getQuads(state, dir, rand, modelData, renderType);
            for (int qIdx = 0, qLen = quads.size(); qIdx < qLen; qIdx++) {
                int[] vd = quads.get(qIdx).getVertices();
                if (vd.length < 32) continue;
                for (int i = 0; i < 4; i++) {
                    int o = i * 8;
                    float x = Float.intBitsToFloat(vd[o]);
                    float y = Float.intBitsToFloat(vd[o + 1]);
                    float z = Float.intBitsToFloat(vd[o + 2]);
                    if (x < minX) minX = x; if (x > maxX) maxX = x;
                    if (y < minY) minY = y; if (y > maxY) maxY = y;
                    if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
                    any = true;
                }
            }
        }
        return any ? new LocalAabb(minX, minY, minZ, maxX, maxY, maxZ, false) : LocalAabb.EMPTY;
    }

    private static List<IndexedWindow> selectOverlappingWindows(
            List<IndexedWindow> exactWins, List<IndexedWindow> nearWins, boolean extendsOutside,
            double bMinX, double bMinY, double bMinZ, double bMaxX, double bMaxY, double bMaxZ) {
        List<IndexedWindow> out = null;
        if (exactWins != null) {
            for (int i = 0, n = exactWins.size(); i < n; i++) {
                IndexedWindow w = exactWins.get(i);
                if (w.overlapsWorldAabb(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)) {
                    if (out == null) out = new ArrayList<>(Math.max(2, n));
                    out.add(w);
                }
            }
        }
        if (extendsOutside && nearWins != null) {
            for (int i = 0, n = nearWins.size(); i < n; i++) {
                IndexedWindow w = nearWins.get(i);
                if (out != null && out.contains(w)) continue;
                if (w.overlapsWorldAabb(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)
                        && w.overlapsAnyAffectedCell(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ)) {
                    if (out == null) out = new ArrayList<>(Math.max(2, n));
                    out.add(w);
                }
            }
        }
        return out == null ? List.of() : out;
    }

    // ---- Block-Local Compilation with Block.shouldRenderFace + Unculled Back-Depth Probe ----

    private CompiledMesh buildBlockLocalMesh(BlockAndTintGetter region, BlockPos pos, BlockState state,
                                             BakedModel model, RandomSource random, ModelData modelData,
                                             RenderType renderType, List<IndexedWindow> applicable) {
        Minecraft mc = Minecraft.getInstance();
        BlockColors colors = mc != null ? mc.getBlockColors() : null;
        String mat = materialForRenderType(renderType);
        boolean translucent = mat.endsWith(":translucent");
        long seed = state.getSeed(pos);

        List<CompiledMesh.Tri> tris = new ArrayList<>(24);
        int faceId = 0;
        int culledMask = 0;

        for (Direction side : Direction.values()) {
            if (!Block.shouldRenderFace(state, region, pos, side, pos.relative(side))) {
                culledMask |= (1 << side.ordinal());
                continue;
            }
            random.setSeed(seed);
            List<BakedQuad> quads = model.getQuads(state, side, random, modelData, renderType);
            for (int i = 0, n = quads.size(); i < n; i++) {
                BakedQuad q = quads.get(i);
                int tintArgb = resolveTintArgb(colors, state, region, pos, q);
                faceId = unpackLocalQuad(q, mat, translucent, tintArgb, faceId, tris);
            }
        }

        random.setSeed(seed);
        List<BakedQuad> generalQuads = model.getQuads(state, null, random, modelData, renderType);
        for (int i = 0, n = generalQuads.size(); i < n; i++) {
            BakedQuad q = generalQuads.get(i);
            int tintArgb = resolveTintArgb(colors, state, region, pos, q);
            faceId = unpackLocalQuad(q, mat, translucent, tintArgb, faceId, tris);
        }

        if (tris.isEmpty()) {
            return CompiledMesh.EMPTY;
        }

        // Unculled back-depth slab probe: when Block.shouldRenderFace culled the opposite face of a solid
        // block/slab backed by another solid block, inject a temporary BACK_PROBE_MATERIAL face so
        // CoplanarLayerCutter computes exact wExit depth, cavity walls, and mid-depth glass, then strips it.
        int probedBackMask = 0;
        for (int i = 0, n = applicable.size(); i < n; i++) {
            Direction backDir = applicable.get(i).facing.getOpposite();
            int bit = 1 << backDir.ordinal();
            if ((culledMask & bit) == 0 || (probedBackMask & bit) != 0) continue;
            probedBackMask |= bit;

            random.setSeed(seed);
            List<BakedQuad> backQuads = model.getQuads(state, backDir, random, modelData, renderType);
            if (backQuads.isEmpty() && renderType != RenderType.solid()) {
                random.setSeed(seed);
                backQuads = model.getQuads(state, backDir, random, modelData, RenderType.solid());
            }
            for (int j = 0, m = backQuads.size(); j < m; j++) {
                faceId = unpackLocalQuad(backQuads.get(j), StickerModifiedModelCache.BACK_PROBE_MATERIAL,
                        false, 0xFFFFFFFF, faceId, tris);
            }
        }

        return CompiledMesh.of(tris);
    }

    private CompiledMesh compileCustomFallbackLocal(BlockAndTintGetter region, BlockPos pos, BlockState state,
                                                    BakedModel model, ModelData modelData, RenderType renderType) {
        BlockMeshProvider provider = blockMeshProvider;
        if (provider == null) return CompiledMesh.EMPTY;
        CompiledMesh local = provider.compile(region, pos, state, model, modelData, renderType);
        return local == null ? CompiledMesh.EMPTY : local;
    }

    private static int resolveTintArgb(BlockColors colors, BlockState state, BlockAndTintGetter region,
                                       BlockPos pos, BakedQuad q) {
        if (!q.isTinted() || colors == null) return 0xFFFFFFFF;
        int rgb = colors.getColor(state, region, pos, q.getTintIndex());
        return rgb == -1 ? 0xFFFFFFFF : (0xFF000000 | (rgb & 0x00FFFFFF));
    }

    private static int unpackLocalQuad(BakedQuad quad, String materialId, boolean translucent,
                                       int tintArgb, int nextFaceId, List<CompiledMesh.Tri> out) {
        int[] data = quad.getVertices();
        if (data.length < 32) return nextFaceId;

        Vec[] ps = new Vec[4];
        Vec[] ns = new Vec[4];
        float[] us = new float[4];
        float[] vs = new float[4];
        int vertArgb = 0xFFFFFFFF;

        for (int i = 0; i < 4; i++) {
            int o = i * 8;
            ps[i] = new Vec(
                    Float.intBitsToFloat(data[o]),
                    Float.intBitsToFloat(data[o + 1]),
                    Float.intBitsToFloat(data[o + 2]));
            if (i == 0) {
                int abgr = data[o + 3];
                int r = abgr & 0xFF;
                int g = (abgr >>> 8) & 0xFF;
                int b = (abgr >>> 16) & 0xFF;
                int a = (abgr >>> 24) & 0xFF;
                vertArgb = (a == 0 && (r | g | b) == 0)
                        ? 0xFFFFFFFF
                        : ((a << 24) | (r << 16) | (g << 8) | b);
            }
            us[i] = Float.intBitsToFloat(data[o + 4]);
            vs[i] = Float.intBitsToFloat(data[o + 5]);
            int np = data[o + 7];
            double nx = ((byte) (np & 0xFF)) / 127.0;
            double ny = ((byte) ((np >> 8) & 0xFF)) / 127.0;
            double nz = ((byte) ((np >> 16) & 0xFF)) / 127.0;
            double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
            ns[i] = nl > 1e-4 ? new Vec(nx / nl, ny / nl, nz / nl) : null;
        }

        Vec fn = ps[1].minus(ps[0]).cross(ps[2].minus(ps[0]));
        double fl = Math.sqrt(fn.dot(fn));
        if (fl <= 1e-10) {
            fn = ps[2].minus(ps[0]).cross(ps[3].minus(ps[0]));
            fl = Math.sqrt(fn.dot(fn));
            if (fl <= 1e-10) return nextFaceId;
        }
        Vec fallbackN = fn.times(1.0 / fl);
        int finalArgb = InstanceStyle.multiplyArgb(vertArgb, tintArgb);

        CompiledMesh.Vertex[] verts = new CompiledMesh.Vertex[4];
        for (int i = 0; i < 4; i++) {
            verts[i] = new CompiledMesh.Vertex(ps[i], ns[i] != null ? ns[i] : fallbackN, us[i], vs[i]);
        }
        CompiledMesh.Tri t0 = new CompiledMesh.Tri(nextFaceId, verts[0], verts[1], verts[2], materialId, finalArgb, translucent);
        if (t0.area2() > 1e-10) out.add(t0);
        CompiledMesh.Tri t1 = new CompiledMesh.Tri(nextFaceId, verts[0], verts[2], verts[3], materialId, finalArgb, translucent);
        if (t1.area2() > 1e-10) out.add(t1);
        return nextFaceId + 1;
    }

    // ---- Merged 4-Vertex Quad Emission with Unconditional region.getShade(faceDir, true) ----

    private static void emitMergedHostMesh(VertexConsumer buf, PoseStack.Pose mat, CompiledMesh mesh,
                                           BlockPos pos, BlockAndTintGetter region, int cavityFallbackLight) {
        List<CompiledMesh.Tri> tris = mesh.triangles();
        int n = tris.size();
        int i = 0;
        while (i < n) {
            CompiledMesh.Tri t0 = tris.get(i);
            Vec geoN = t0.geometricNormal();
            Direction faceDir = nearestDirection(geoN);
            float shade = region.getShade(faceDir, true);
            int light = sampleHostTriLight(region, pos, faceDir, cavityFallbackLight);
            int shadedArgb = applyShade(t0.argb(), shade);

            if (i + 1 < n) {
                CompiledMesh.Vertex[] quad = tryMergeQuad(t0, tris.get(i + 1), geoN, true);
                if (quad != null) {
                    emitQuadVerts(buf, mat, quad[0], quad[1], quad[2], quad[3], shadedArgb, light);
                    i += 2;
                    continue;
                }
            }
            emitQuadVerts(buf, mat, t0.a(), t0.b(), t0.c(), t0.c(), shadedArgb, light);
            i++;
        }
    }

    private static void emitMergedColoredMesh(VertexConsumer buf, PoseStack.Pose mat, CompiledMesh mesh,
                                              BlockAndTintGetter region, Vec outward,
                                              int frontLight, int backLight, int midLight,
                                              float uMid, float vMid) {
        List<CompiledMesh.Tri> tris = mesh.triangles();
        int n = tris.size();
        int i = 0;
        while (i < n) {
            CompiledMesh.Tri t0 = tris.get(i);
            Vec geoN = t0.geometricNormal();
            Direction faceDir = nearestDirection(geoN);
            float shade = region.getShade(faceDir, true);
            double dot = geoN.dot(outward);
            int light = dot > 0.5 ? frontLight : (dot < -0.5 ? backLight : midLight);
            int shadedArgb = applyShade(t0.argb(), shade);

            if (i + 1 < n) {
                CompiledMesh.Vertex[] quad = tryMergeQuad(t0, tris.get(i + 1), geoN, false);
                if (quad != null) {
                    emitColoredQuadVerts(buf, mat, quad[0], quad[1], quad[2], quad[3], shadedArgb, light, uMid, vMid);
                    i += 2;
                    continue;
                }
            }
            emitColoredQuadVerts(buf, mat, t0.a(), t0.b(), t0.c(), t0.c(), shadedArgb, light, uMid, vMid);
            i++;
        }
    }

    /**
     * Merges a consecutive coplanar convex triangle pair sharing an internal diagonal into a single
     * 4-vertex quad rotated so diagonal {@code (q0, q2)} matches the original shared edge.
     */
    private static CompiledMesh.Vertex[] tryMergeQuad(CompiledMesh.Tri t0, CompiledMesh.Tri t1,
                                                      Vec n0, boolean matchUv) {
        if (t0.argb() != t1.argb()
                || t0.translucent() != t1.translucent()
                || !Objects.equals(t0.materialId(), t1.materialId())) {
            return null;
        }
        Vec n1 = t1.geometricNormal();
        if (n0.dot(n1) < 0.9998) return null;

        for (int i = 0; i < 3; i++) {
            CompiledMesh.Vertex a0 = triVert(t0, i);
            CompiledMesh.Vertex b0 = triVert(t0, (i + 1) % 3);
            for (int j = 0; j < 3; j++) {
                CompiledMesh.Vertex a1 = triVert(t1, (j + 1) % 3);
                CompiledMesh.Vertex b1 = triVert(t1, j);
                if (!sameVertex(a0, a1, matchUv) || !sameVertex(b0, b1, matchUv)) continue;

                CompiledMesh.Vertex q0 = a0;
                CompiledMesh.Vertex q1 = triVert(t1, (j + 2) % 3);
                CompiledMesh.Vertex q2 = b0;
                CompiledMesh.Vertex q3 = triVert(t0, (i + 2) % 3);

                if (isStrictlyConvexQuad(q0.pos(), q1.pos(), q2.pos(), q3.pos(), n0)) {
                    return new CompiledMesh.Vertex[]{q0, q1, q2, q3};
                }
            }
        }
        return null;
    }

    private static CompiledMesh.Vertex triVert(CompiledMesh.Tri t, int idx) {
        return idx == 0 ? t.a() : (idx == 1 ? t.b() : t.c());
    }

    private static boolean sameVertex(CompiledMesh.Vertex x, CompiledMesh.Vertex y, boolean matchUv) {
        Vec px = x.pos(), py = y.pos();
        double dx = px.x() - py.x(), dy = px.y() - py.y(), dz = px.z() - py.z();
        if (dx * dx + dy * dy + dz * dz > 1e-10) return false;
        if (x.normal().dot(y.normal()) < 0.999) return false;
        if (matchUv) {
            double du = x.u() - y.u(), dv = x.v() - y.v();
            if (du * du + dv * dv > 1e-10) return false;
        }
        return true;
    }

    private static boolean isStrictlyConvexQuad(Vec p0, Vec p1, Vec p2, Vec p3, Vec n) {
        Vec e0 = p1.minus(p0);
        Vec e1 = p2.minus(p1);
        Vec e2 = p3.minus(p2);
        Vec e3 = p0.minus(p3);
        return e0.cross(e1).dot(n) > 1e-8
                && e1.cross(e2).dot(n) > 1e-8
                && e2.cross(e3).dot(n) > 1e-8
                && e3.cross(e0).dot(n) > 1e-8;
    }

    private static void emitQuadVerts(VertexConsumer buf, PoseStack.Pose mat,
                                      CompiledMesh.Vertex v0, CompiledMesh.Vertex v1,
                                      CompiledMesh.Vertex v2, CompiledMesh.Vertex v3,
                                      int argb, int light) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        putHostVert(buf, mat, v0, r, g, b, a, light);
        putHostVert(buf, mat, v1, r, g, b, a, light);
        putHostVert(buf, mat, v2, r, g, b, a, light);
        putHostVert(buf, mat, v3, r, g, b, a, light);
    }

    private static void putHostVert(VertexConsumer buf, PoseStack.Pose mat, CompiledMesh.Vertex v,
                                    int r, int g, int b, int a, int light) {
        Vec p = v.pos();
        Vec n = v.normal();
        buf.addVertex(mat, (float) p.x(), (float) p.y(), (float) p.z())
                .setColor(r, g, b, a)
                .setUv((float) v.u(), (float) v.v())
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(mat, (float) n.x(), (float) n.y(), (float) n.z());
    }

    private static void emitColoredQuadVerts(VertexConsumer buf, PoseStack.Pose mat,
                                             CompiledMesh.Vertex v0, CompiledMesh.Vertex v1,
                                             CompiledMesh.Vertex v2, CompiledMesh.Vertex v3,
                                             int argb, int light, float uMid, float vMid) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        putColoredVert(buf, mat, v0, r, g, b, a, light, uMid, vMid);
        putColoredVert(buf, mat, v1, r, g, b, a, light, uMid, vMid);
        putColoredVert(buf, mat, v2, r, g, b, a, light, uMid, vMid);
        putColoredVert(buf, mat, v3, r, g, b, a, light, uMid, vMid);
    }

    private static void putColoredVert(VertexConsumer buf, PoseStack.Pose mat, CompiledMesh.Vertex v,
                                       int r, int g, int b, int a, int light, float uMid, float vMid) {
        Vec p = v.pos();
        Vec n = v.normal();
        buf.addVertex(mat, (float) p.x(), (float) p.y(), (float) p.z())
                .setColor(r, g, b, a)
                .setUv(uMid, vMid)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(mat, (float) n.x(), (float) n.y(), (float) n.z());
    }

    private static int sampleHostTriLight(BlockAndTintGetter region, BlockPos pos, Direction faceDir,
                                          int cavityFallbackLight) {
        int packed = LevelRenderer.getLightColor(region, pos.relative(faceDir));
        if (packed == 0) {
            packed = LevelRenderer.getLightColor(region, pos);
        }
        return packed == 0 ? cavityFallbackLight : packed;
    }

    private static int applyShade(int argb, float shade) {
        int a = (argb >>> 24) & 0xFF;
        int r = Math.min(255, Math.max(0, Math.round(((argb >>> 16) & 0xFF) * shade)));
        int g = Math.min(255, Math.max(0, Math.round(((argb >>> 8) & 0xFF) * shade)));
        int b = Math.min(255, Math.max(0, Math.round((argb & 0xFF) * shade)));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int maxLight(int l1, int l2) {
        return LightTexture.pack(
                Math.max(LightTexture.block(l1), LightTexture.block(l2)),
                Math.max(LightTexture.sky(l1), LightTexture.sky(l2)));
    }

    private static Direction nearestDirection(Vec n) {
        double ax = Math.abs(n.x()), ay = Math.abs(n.y()), az = Math.abs(n.z());
        if (ay >= ax && ay >= az) return n.y() >= 0.0 ? Direction.UP : Direction.DOWN;
        if (az >= ax) return n.z() >= 0.0 ? Direction.SOUTH : Direction.NORTH;
        return n.x() >= 0.0 ? Direction.EAST : Direction.WEST;
    }

    // ---- Shadow Helpers ----

    private void recordCutShadowTris(BlockPos pos, RenderType renderType, List<CompiledMesh.Tri> opaqueTris, long gen) {
        List<CompiledMesh.Tri> prev;
        synchronized (shadowLock) {
            if (this.indexGeneration != gen) return;
            Map<RenderType, List<CompiledMesh.Tri>> byLayer =
                    activeCutShadowTris.computeIfAbsent(pos, k -> new ConcurrentHashMap<>(2));
            prev = byLayer.put(renderType, opaqueTris);
        }
        if (this == OpeningCutoutHost.active() && !hasWindowCutAt(pos)
                && (prev == null || !prev.equals(opaqueTris))) {
            ClientRenderState.markCutoutSectionDirty(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        }
    }

    private static List<CompiledMesh.Tri> extractOpaqueShadowTris(
            StickerModifiedModelCache.WorldCutResult cut, boolean includeWindowFrame) {
        List<CompiledMesh.Tri> hostTris = cut.cutHost().triangles();
        List<CompiledMesh.Tri> frameTris = includeWindowFrame ? cut.windowFrame().triangles() : List.of();
        List<CompiledMesh.Tri> out = new ArrayList<>(hostTris.size() + frameTris.size());
        for (int i = 0, n = hostTris.size(); i < n; i++) {
            CompiledMesh.Tri t = hostTris.get(i);
            if (!t.translucent()) out.add(t);
        }
        for (int i = 0, n = frameTris.size(); i < n; i++) {
            CompiledMesh.Tri t = frameTris.get(i);
            if (!t.translucent()) out.add(t);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static List<CompiledMesh.Tri> flattenShadowLayers(Map<RenderType, List<CompiledMesh.Tri>> byLayer) {
        if (byLayer.size() == 1) {
            return byLayer.values().iterator().next();
        }
        List<CompiledMesh.Tri> out = new ArrayList<>();
        for (List<CompiledMesh.Tri> list : byLayer.values()) {
            out.addAll(list);
        }
        return out;
    }

    // ---- Indexing & Dirtying Helpers ----

    private void rebuildSpatialIndex(List<IndexedWindow> nextIndexed, List<WindowOpening> nextOpenings,
                                     Set<BlockPos> nextExternal) {
        Map<BlockPos, List<IndexedWindow>> exact = new HashMap<>(nextIndexed.size() * 4);
        Map<BlockPos, Set<IndexedWindow>> near = new HashMap<>(nextIndexed.size() * 12);

        for (int i = 0; i < nextIndexed.size(); i++) {
            IndexedWindow iw = nextIndexed.get(i);
            // Search for overhanging OBJ/JSON roots only along the two in-plane axes.
            Direction.Axis axis = iw.facing.getAxis();
            int rx = axis == Direction.Axis.X ? 0 : 1;
            int ry = axis == Direction.Axis.Y ? 0 : 1;
            int rz = axis == Direction.Axis.Z ? 0 : 1;
            for (BlockPos bp : iw.affectedPositions) {
                BlockPos imm = bp.immutable();
                exact.computeIfAbsent(imm, k -> new ArrayList<>(2)).add(iw);
                for (int dx = -rx; dx <= rx; dx++) {
                    for (int dz = -rz; dz <= rz; dz++) {
                        for (int dy = -2 * ry; dy <= ry; dy++) {
                            near.computeIfAbsent(imm.offset(dx, dy, dz), k -> new LinkedHashSet<>()).add(iw);
                        }
                    }
                }
            }
        }

        Map<BlockPos, List<IndexedWindow>> nextBlock = new HashMap<>(exact.size());
        exact.forEach((p, l) -> nextBlock.put(p, List.copyOf(l)));
        Map<BlockPos, List<IndexedWindow>> nextNear = new HashMap<>(near.size());
        near.forEach((p, s) -> nextNear.put(p, List.copyOf(s)));

        this.activeWindows = nextIndexed.isEmpty() ? List.of() : List.copyOf(nextIndexed);
        this.activeOpeningsSnapshot = nextOpenings;
        this.blockWindows = nextBlock.isEmpty() ? Map.of() : Collections.unmodifiableMap(nextBlock);
        this.nearBlockWindows = nextNear.isEmpty() ? Map.of() : Collections.unmodifiableMap(nextNear);
        this.externallyRenderedCuts = nextExternal;
        this.affectedExposeSections = buildExposeSections(nextBlock.keySet(), nextExternal);
    }

    private static it.unimi.dsi.fastutil.longs.LongOpenHashSet buildExposeSections(
            Set<BlockPos> cutBlocks, Set<BlockPos> externalCuts) {
        if (cutBlocks.isEmpty() && externalCuts.isEmpty()) {
            return new it.unimi.dsi.fastutil.longs.LongOpenHashSet(0);
        }
        var secs = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(16);
        addPosAndNeighborSections(cutBlocks, secs);
        addPosAndNeighborSections(externalCuts, secs);
        return secs;
    }

    private static void addPosAndNeighborSections(
            Set<BlockPos> positions, it.unimi.dsi.fastutil.longs.LongOpenHashSet out) {
        for (BlockPos p : positions) {
            int x = p.getX(), y = p.getY(), z = p.getZ();
            out.add(net.minecraft.core.SectionPos.asLong(x >> 4, y >> 4, z >> 4));
            out.add(net.minecraft.core.SectionPos.asLong((x + 1) >> 4, y >> 4, z >> 4));
            out.add(net.minecraft.core.SectionPos.asLong((x - 1) >> 4, y >> 4, z >> 4));
            out.add(net.minecraft.core.SectionPos.asLong(x >> 4, (y + 1) >> 4, z >> 4));
            out.add(net.minecraft.core.SectionPos.asLong(x >> 4, (y - 1) >> 4, z >> 4));
            out.add(net.minecraft.core.SectionPos.asLong(x >> 4, y >> 4, (z + 1) >> 4));
            out.add(net.minecraft.core.SectionPos.asLong(x >> 4, y >> 4, (z - 1) >> 4));
        }
    }

    private static IndexedWindow indexWindow(WindowOpening opening) {
        if (opening == null) return null;
        try {
            PlaneFrame frame = PlaneFrame.fromInward(opening.placement().translation(), opening.inwardNormal());
            PlaneFrame.CardinalFace cf = PlaneFrame.CardinalFace.fromNormal(frame.outward());
            ParametricWindowSpec spec = parseWindowSpec(cf, opening.parameters());
            Direction facing = toDirection(cf);

            Vec anchorCenter = frame.origin().plus(frame.w().times(0.5));
            BlockPos anchorPos = BlockPos.containing(anchorCenter.x(), anchorCenter.y(), anchorCenter.z());
            Set<BlockPos> affected = computeAffectedPositions(anchorCenter, frame.u(), frame.v(), spec);

            double hw = spec.width() * 0.5 + 0.02;
            double hh = spec.height() * 0.5 + 0.02;
            double u0 = spec.offsetU() - hw, u1 = spec.offsetU() + hw;
            double v0 = spec.offsetV() - hh, v1 = spec.offsetV() + hh;
            double w0 = WINDOW_ENTRY_MIN_W;
            double w1 = WINDOW_ENTRY_MAX_W + WINDOW_MAX_LAYER_THICKNESS;

            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (int iu = 0; iu < 2; iu++) {
                double cu = iu == 0 ? u0 : u1;
                for (int iv = 0; iv < 2; iv++) {
                    double cv = iv == 0 ? v0 : v1;
                    for (int iw = 0; iw < 2; iw++) {
                        double cw = iw == 0 ? w0 : w1;
                        Vec corner = frame.unproject(cu, cv, cw);
                        if (corner.x() < minX) minX = corner.x(); if (corner.x() > maxX) maxX = corner.x();
                        if (corner.y() < minY) minY = corner.y(); if (corner.y() > maxY) maxY = corner.y();
                        if (corner.z() < minZ) minZ = corner.z(); if (corner.z() > maxZ) maxZ = corner.z();
                    }
                }
            }

            return new IndexedWindow(
                    opening, frame, spec, facing, anchorPos, Set.copyOf(affected),
                    minX, minY, minZ, maxX, maxY, maxZ, opening.isTransient());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** Coplanar block faces with positive-area overlap, as in StickerFootprint. */
    public static Set<BlockPos> affectedPositionsFor(WindowOpening opening) {
        IndexedWindow iw = indexWindow(opening);
        return iw == null ? Set.of() : iw.affectedPositions;
    }

    private record CellRange(int first, int last) {
        static CellRange covering(double offset, double size) {
            double first = Math.floor(offset - size * 0.5 + 0.5 + 1e-10);
            double last = Math.ceil(offset + size * 0.5 - 0.5 - 1e-10);
            // Keep both loop counters in range, even for an arbitrary external opening.
            if (first < -30_000_000 || last > 30_000_000 || first > last) {
                throw new IllegalArgumentException("Window offset outside the world");
            }
            return new CellRange((int) first, (int) last);
        }

        long count() { return (long) last - first + 1; }
    }

    private static Set<BlockPos> computeAffectedPositions(Vec anchorCenter, Vec u, Vec v, ParametricWindowSpec spec) {
        CellRange columns = CellRange.covering(spec.offsetU(), spec.width());
        CellRange rows = CellRange.covering(spec.offsetV(), spec.height());
        if (columns.count() * rows.count() > 65_536) {
            throw new IllegalArgumentException("Window covers too many blocks");
        }
        Set<BlockPos> out = new LinkedHashSet<>();
        for (int du = columns.first; du <= columns.last; du++) {
            for (int dv = rows.first; dv <= rows.last; dv++) {
                double px = anchorCenter.x() + u.x() * du + v.x() * dv;
                double py = anchorCenter.y() + u.y() * du + v.y() * dv;
                double pz = anchorCenter.z() + u.z() * du + v.z() * dv;
                out.add(BlockPos.containing(px, py, pz));
            }
        }
        return out;
    }

    private static ParametricWindowSpec parseWindowSpec(PlaneFrame.CardinalFace face, Map<String, Double> p) {
        double w = Math.max(ParametricWindowSpec.MIN_SIZE, p.getOrDefault("width", 0.875));
        double h = Math.max(ParametricWindowSpec.MIN_SIZE, p.getOrDefault("height", 0.875));
        double alpha = Math.max(0.0, Math.min(1.0, p.getOrDefault("glassAlpha", 0.38)));
        double thick = Math.max(0.0, p.getOrDefault("frameThickness", 0.0625));
        double radius = Math.max(0.0, p.getOrDefault("cornerRadius", 0.125));
        return new ParametricWindowSpec(
                p.getOrDefault("frameColor", (double) 0x2B2F36).intValue(),
                p.getOrDefault("glassColor", (double) 0x8EC5E8).intValue(),
                alpha, thick, radius, w, h, face,
                p.getOrDefault("offsetU", 0.0),
                p.getOrDefault("offsetV", 0.0),
                p.getOrDefault("frameSide", 0.0).intValue());
    }

    private static Direction toDirection(PlaneFrame.CardinalFace cf) {
        return switch (cf) {
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case EAST -> Direction.EAST;
            case WEST -> Direction.WEST;
            case UP -> Direction.UP;
            case DOWN -> Direction.DOWN;
        };
    }

    private static String materialForRenderType(RenderType layer) {
        if (layer == RenderType.translucent() || layer == RenderType.tripwire()) return "atlas:blocks:translucent";
        if (layer == RenderType.cutout() || layer == RenderType.cutoutMipped()) return "atlas:blocks:cutout";
        return "atlas:blocks";
    }

    private static boolean isAnyTransient(List<IndexedWindow> windows) {
        for (int i = 0, n = windows.size(); i < n; i++) {
            if (windows.get(i).isTransient) return true;
        }
        return false;
    }

    private static List<StickerModifiedModelCache.WindowOp> toLocalOps(List<IndexedWindow> windows, BlockPos pos) {
        List<StickerModifiedModelCache.WindowOp> ops = new ArrayList<>(windows.size());
        for (int i = 0, n = windows.size(); i < n; i++) {
            ops.add(windows.get(i).toLocalOp(pos));
        }
        return ops;
    }

    private static void collectDirty(IndexedWindow w, Set<BlockPos> out) {
        out.add(w.anchorPos);
        for (BlockPos bp : w.affectedPositions) {
            collectDirtyPos(bp, out);
        }
    }

    /** Includes immediate 6 neighbors + {@code below(2)} so multi-block OBJ roots &amp; shadows rebuild too. */
    private static void collectDirtyPos(BlockPos bp, Set<BlockPos> out) {
        BlockPos imm = bp.immutable();
        out.add(imm);
        out.add(imm.below());
        out.add(imm.below(2));
        out.add(imm.above());
        out.add(imm.north());
        out.add(imm.south());
        out.add(imm.east());
        out.add(imm.west());
    }

    private static Set<BlockPos> toImmutablePosSet(Set<BlockPos> raw) {
        if (raw == null || raw.isEmpty()) return Set.of();
        Set<BlockPos> out = new HashSet<>(raw.size() * 2);
        for (BlockPos p : raw) {
            if (p != null) out.add(p.immutable());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    private void notifyCutListeners(Set<BlockPos> dirty) {
        if (dirty.isEmpty() || cutChangedListeners.isEmpty()) return;
        Set<BlockPos> snapshot = Set.copyOf(dirty);
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.execute(() -> {
                for (Consumer<Set<BlockPos>> listener : cutChangedListeners) {
                    listener.accept(snapshot);
                }
            });
        }
    }

    private static void markShadowSectionsDirty(Set<BlockPos> positions) {
        if (positions.isEmpty()) return;
        Set<Long> seenSections = new HashSet<>();
        for (BlockPos p : positions) {
            int sx = p.getX() >> 4;
            int sy = p.getY() >> 4;
            int sz = p.getZ() >> 4;
            long key = ClientRenderState.packSectionKey(sx, sy, sz);
            if (seenSections.add(key)) {
                ClientRenderState.markCutoutSectionDirty(sx, sy, sz);
            }
        }
    }

    private static void markTerrainSectionsDirty(Set<BlockPos> dirty, Set<BlockPos> prevExternal,
                                                 Set<BlockPos> nextExternal) {
        if (dirty.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.levelRenderer == null) return;

        List<BlockPos> toRebuild = new ArrayList<>(dirty.size());
        for (BlockPos bp : dirty) {
            boolean wasExt = prevExternal.contains(bp);
            boolean isExt = nextExternal.contains(bp);
            // Skip terrain section rebuild ONLY if this block remained externally rendered across the change
            if (wasExt && isExt) continue;
            toRebuild.add(bp);
        }
        if (toRebuild.isEmpty()) return;

        mc.execute(() -> {
            if (mc.level == null || mc.levelRenderer == null) return;
            Set<Long> sections = new HashSet<>();
            for (int i = 0, n = toRebuild.size(); i < n; i++) {
                BlockPos p = toRebuild.get(i);
                int sx = p.getX() >> 4;
                int sy = p.getY() >> 4;
                int sz = p.getZ() >> 4;
                long sk = ClientRenderState.packSectionKey(sx, sy, sz);
                if (sections.add(sk)) {
                    mc.levelRenderer.setSectionDirtyWithNeighbors(sx, sy, sz);
                }
            }
        });
    }
}
