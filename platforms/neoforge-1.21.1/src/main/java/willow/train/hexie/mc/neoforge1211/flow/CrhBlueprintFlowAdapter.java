package willow.train.hexie.mc.neoforge1211.flow;

import com.google.common.collect.MapMaker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.asset.CustomClientAssetManager;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.custom.WorkbenchNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Converts {@code .crh} blueprint archives and files into {@link CarriageFlowAssets.Model}s and
 * shares baked {@link CarriageFlowPreview}s across files with identical visual inputs
 * with bounded LRU eviction and lease-based GPU VBO lifetime management.
 */
public final class CrhBlueprintFlowAdapter {
    /** Maximum number of baked {@link CarriageFlowPreview} GPU meshes kept warm in the LRU cache. */
    public static final int MAX_CACHED_PREVIEWS = 16;
    private static final int MAX_CACHED_FILE_MODELS = 64;
    /** Default front/rear coupling gap in blocks between carriages in CarriageFlow layout. */
    public static final double DEFAULT_GAP = 0.5;

    private record FileCacheKey(Path normalizedPath, FileTime modified, long size, @Nullable Object fileKey) {
        static FileCacheKey read(Path path) throws IOException {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class);
            return new FileCacheKey(path, attributes.lastModifiedTime(), attributes.size(), attributes.fileKey());
        }
    }

    // A carriage's archive name, position in the consist and attachment UUIDs do not affect
    // baking. Keep those on the caller's model. Only share when every input to the preview
    // matches, including ordered cells, block-entity tags, shell flags and bogey offsets.
    record PreviewBogey(Cell anchor, BogeyCellData tuning, boolean xAxis) {}

    record PreviewCacheKey(int width, int height, int length,
            List<CarriageFlowAssets.Cell> cells, List<PreviewBogey> bogeys, BlockState track,
            @Nullable ModelResourceLocation trackModel) {
        static PreviewCacheKey of(CarriageFlowAssets.Model model, List<BogeyAttachmentPayload> attached) {
            List<PreviewBogey> gears = attached.stream()
                    .map(b -> new PreviewBogey(b.anchorCell(), b.bogey(), b.xAxis())).toList();
            return new PreviewCacheKey(model.width(), model.height(), model.length(), model.cells(),
                    gears, model.track(), model.trackModel());
        }
    }

    private record ModelInfo(CarriagePlacementMetrics metrics, List<BogeyAttachmentPayload> attachments,
            @Nullable PreviewCacheKey key) {}

    private static final Object CACHE_LOCK = new Object();
    private static final Map<FileCacheKey, List<CarriageFlowAssets.Model>> FILE_MODEL_CACHE =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<FileCacheKey, List<CarriageFlowAssets.Model>> eldest) {
                    return size() > MAX_CACHED_FILE_MODELS;
                }
            };
    // Weak identity keys keep equal IDs decoded before and after a reload independent.
    // No ModelInfo refers back to its ID, so dropping the file and its leases releases the cells.
    private static final Map<ResourceLocation, ModelInfo> MODEL_INFO = new MapMaker().weakKeys().makeMap();
    private static final CarriageFlowPreview.PickGeometryPool GEOMETRY = new CarriageFlowPreview.PickGeometryPool();
    private static final LruPreviewCache<PreviewCacheKey, CarriageFlowPreview> PREVIEW_CACHE =
            new LruPreviewCache<>(MAX_CACHED_PREVIEWS);
    private static int cachedResourceGeneration = -1;
    private static @Nullable ClientLevel cachedLevel;

    /**
     * True visual bounding box and track/bogey alignment offsets for a normalized CarriageFlow model.
     *
     * <p>When a carriage is translated by {@code (-alignX, alignY, centerZ - alignZ)}:
     * <ul>
     *   <li>Its front-to-rear bogey centerline sits directly on the track centerline {@code X = 0}.</li>
     *   <li>Its bogey wheel treads rest directly on the railhead top ({@code Y = 0.75}).</li>
     *   <li>Its true rendered 3D visual span (including ModelWorkbench / FreePaint overhang) is
     *       centered longitudinally at {@code centerZ} with length {@link #visualLength()}.</li>
     * </ul>
     */
    public record CarriagePlacementMetrics(
            double visualMinX,
            double visualMaxX,
            double visualMinY,
            double visualMaxY,
            double visualMinZ,
            double visualMaxZ,
            double alignX,
            double alignY,
            double alignZ,
            boolean hasBogeys
    ) {
        public double visualWidth() {
            return Math.max(1.0, visualMaxX - visualMinX);
        }

        public double visualHeight() {
            return Math.max(1.0, visualMaxY - visualMinY);
        }

        public double visualLength() {
            return Math.max(1.0, visualMaxZ - visualMinZ);
        }

        /** Highest rendered Y coordinate above the track bottom ({@code y = 0}) after {@code alignY} lift. */
        public double visualTopY() {
            return Math.max(BogeyTuning.RAIL_SURFACE_HEIGHT + 1.0, visualMaxY + alignY);
        }

        /** Lowest rendered Y coordinate above the track bottom ({@code y = 0}) after {@code alignY} lift. */
        public double visualBottomY() {
            return visualMinY + alignY;
        }

        /** Default metrics for non-{@code .crh} models (e.g. Creative Inventory structures). */
        public static CarriagePlacementMetrics forDefaultModel(CarriageFlowAssets.Model model) {
            double w = Math.max(1, model.width());
            double h = Math.max(1, model.height());
            double l = Math.max(1, model.length());
            return new CarriagePlacementMetrics(0.0, w, 0.0, h, 0.0, l, w / 2.0, 0.0, l / 2.0, false);
        }
    }

    /** Returns the computed placement/visual-bounds metrics for {@code model}, or integer-cell defaults. */
    public static CarriagePlacementMetrics metricsFor(CarriageFlowAssets.Model model) {
        Objects.requireNonNull(model, "model");
        synchronized (CACHE_LOCK) {
            ModelInfo info = MODEL_INFO.get(model.id());
            if (info != null) return info.metrics();
        }
        return CarriagePlacementMetrics.forDefaultModel(model);
    }

    /** Returns normalized arbitrary-block bogey attachments for a {@code .crh} model, or empty list. */
    static List<BogeyAttachmentPayload> attachedBogeysFor(@Nullable ResourceLocation modelId) {
        if (modelId == null) {
            return List.of();
        }
        synchronized (CACHE_LOCK) {
            ModelInfo info = MODEL_INFO.get(modelId);
            return info != null ? info.attachments() : List.of();
        }
    }

    private CrhBlueprintFlowAdapter() {}

    /**
     * Scoped handle to a {@link CarriageFlowPreview} acquired from {@link #acquirePreview}.
     * Closing a lease unpins a shared cached preview (keeping it warm until LRU eviction or
     * {@link #clearCache()}) and immediately disposes any uncached/evicted preview's GPU buffers.
     */
    public static final class PreviewLease implements AutoCloseable {
        private final CarriageFlowAssets.Model model;
        private final CarriageFlowPreview preview;
        private final Runnable releaseAction;
        private boolean closed;

        PreviewLease(CarriageFlowAssets.Model model, CarriageFlowPreview preview, Runnable releaseAction) {
            this.model = Objects.requireNonNull(model, "model");
            this.preview = Objects.requireNonNull(preview, "preview");
            this.releaseAction = Objects.requireNonNull(releaseAction, "releaseAction");
        }

        public CarriageFlowAssets.Model model() {
            return model;
        }

        public CarriageFlowPreview preview() {
            return preview;
        }

        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                releaseAction.run();
            }
        }
    }

    /** Converts an in-memory {@link CrhArchive} into CarriageFlow models ready for preview rendering. */
    public static List<CarriageFlowAssets.Model> fromArchive(CrhArchive archive) {
        return fromArchive(archive, null);
    }

    /**
     * Converts an in-memory {@link CrhArchive} into CarriageFlow models using {@code sourceName}
     * as a fallback display label and ID discriminator when the archive title is blank.
     */
    public static List<CarriageFlowAssets.Model> fromArchive(CrhArchive archive, @Nullable String sourceName) {
        Objects.requireNonNull(archive, "archive");
        return fromArchiveInternal(archive, sourceName, null, 0L);
    }

    /**
     * Caches decoded file models by file identity and metadata. GPU reuse is checked separately
     * against the content of each carriage.
     */
    public static List<CarriageFlowAssets.Model> loadFile(Path crhFile) throws IOException {
        Objects.requireNonNull(crhFile, "crhFile");
        Path normalized = crhFile.toAbsolutePath().normalize();
        FileCacheKey fileKey = FileCacheKey.read(normalized);

        var cached = cachedModels(fileKey);
        return cached != null ? cached : storeModels(fileKey, CrhArchiveCodec.decode(normalized));
    }

    private static @Nullable List<CarriageFlowAssets.Model> cachedModels(FileCacheKey key) {
        synchronized (CACHE_LOCK) {
            return FILE_MODEL_CACHE.get(key);
        }
    }

    private static List<CarriageFlowAssets.Model> storeModels(FileCacheKey key, CrhArchive archive) {
        Path file = key.normalizedPath();
        var models = fromArchiveInternal(archive, stripCrhExtension(file), file, key.modified().toMillis());
        synchronized (CACHE_LOCK) {
            FILE_MODEL_CACHE.keySet().removeIf(old -> old.normalizedPath().equals(file));
            FILE_MODEL_CACHE.put(key, models);
        }
        return models;
    }

    /** At most one unconsumed archive. Only stream parsing runs off the render thread.
     * Navigating away cancels queued work without publishing stale models. */
    static final class FileLoad implements AutoCloseable {
        private final Iterator<Path> files;
        private final List<CarriageFlowAssets.Model> models = new ArrayList<>();
        private FileCacheKey current;
        private CompletableFuture<CrhArchive> reading;

        FileLoad(Collection<Path> paths) {
            files = paths.stream().filter(Objects::nonNull).toList().iterator();
        }

        @Nullable List<CarriageFlowAssets.Model> poll(long deadline) {
            do {
                if (reading != null) {
                    if (!reading.isDone()) return null;
                    try {
                        CrhArchive archive = reading.join();
                        var cached = cachedModels(current);
                        models.addAll(cached != null ? cached : storeModels(current, archive));
                    } catch (RuntimeException ex) {
                        HexieNeoForgeMod.LOGGER.warn("Skipping unreadable blueprint {}", current.normalizedPath(), ex);
                    } finally {
                        reading = null;
                    }
                }
                if (!files.hasNext()) return List.copyOf(models);
                Path path = files.next().toAbsolutePath().normalize();
                try {
                    current = FileCacheKey.read(path);
                    var cached = cachedModels(current);
                    if (cached != null) {
                        models.addAll(cached);
                    } else {
                        reading = CompletableFuture.supplyAsync(() -> {
                            try {
                                return CrhArchiveCodec.decode(path);
                            } catch (IOException ex) {
                                throw new CompletionException(ex);
                            }
                        });
                    }
                } catch (IOException | RuntimeException ex) {
                    HexieNeoForgeMod.LOGGER.warn("Skipping unreadable blueprint {}", path, ex);
                }
            } while (System.nanoTime() < deadline);
            return null;
        }

        @Override public void close() {
            if (reading != null) reading.cancel(false);
            models.clear();
        }
    }

    /**
     * Loads a collection of {@code .crh} files (e.g. for an "All Blueprints" view) into a single
     * ordered list of CarriageFlow models, skipping unreadable or empty files gracefully.
     */
    public static List<CarriageFlowAssets.Model> loadFiles(@Nullable Collection<Path> crhFiles) {
        if (crhFiles == null || crhFiles.isEmpty()) {
            return List.of();
        }
        List<CarriageFlowAssets.Model> combined = new ArrayList<>();
        for (Path file : crhFiles) {
            if (file == null || !Files.isRegularFile(file)) {
                continue;
            }
            try {
                combined.addAll(loadFile(file));
            } catch (IOException | RuntimeException ex) {
                HexieNeoForgeMod.LOGGER.warn("Skipping unreadable .crh blueprint for CarriageFlow: {}", file, ex);
            }
        }
        return combined.isEmpty() ? List.of() : List.copyOf(combined);
    }

    /**
     * Scans a folder of {@code .crh} blueprint files in deterministic filename order and loads
     * every valid carriage into a combined list of CarriageFlow models.
     */
    public static List<CarriageFlowAssets.Model> loadDirectory(@Nullable Path directory) {
        return loadFiles(blueprintFiles(directory));
    }

    static List<Path> blueprintFiles(@Nullable Path directory) {
        if (directory == null || !Files.isDirectory(directory)) {
            return List.of();
        }
        List<Path> crhFiles = new ArrayList<>();
        try (Stream<Path> stream = Files.list(directory)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        Path fn = p.getFileName();
                        return fn != null && fn.toString().toLowerCase(Locale.ROOT).endsWith(CrhArchiveCodec.FILE_EXTENSION);
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(crhFiles::add);
        } catch (IOException ex) {
            HexieNeoForgeMod.LOGGER.warn("Failed to list blueprint directory {}", directory, ex);
            return List.of();
        }
        return crhFiles;
    }

    /**
     * Acquires a baked {@link CarriageFlowPreview} lease for {@code model}.
     *
     * <p>Models loaded via {@link #loadFile}/{@link #loadFiles}/{@link #loadDirectory} share the
     * bounded {@value #MAX_CACHED_PREVIEWS}-entry LRU cache keyed by the actual inputs to the preview renderer.
     * Ad-hoc in-memory models return an owned lease whose GPU VBOs are closed when the lease is closed.
     *
     * @return a live {@link PreviewLease}, or {@code null} if no client level is loaded or baking fails.
     */
    public static @Nullable PreviewLease acquirePreview(CarriageFlowAssets.Model model) {
        Objects.requireNonNull(model, "model");
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return null;
        }
        ensureCacheContext(mc.level);

        return acquire(model, () -> bakeSafely(model, GEOMETRY));
    }

    private static @Nullable PreviewLease acquire(CarriageFlowAssets.Model model,
            Supplier<@Nullable CarriageFlowPreview> factory) {
        ModelInfo info = MODEL_INFO.get(model.id());
        PreviewCacheKey key = info == null ? null : info.key();
        if (key != null && key.cells() == model.cells()) {
            var lease = PREVIEW_CACHE.acquire(key, factory);
            return lease == null ? null : new PreviewLease(model, lease.value(), lease::close);
        }
        CarriageFlowPreview preview = factory.get();
        return preview == null ? null : new PreviewLease(model, preview, preview::close);
    }

    /** Pins a whole selection as a single operation. Only misses allocate staging buffers. */
    static final class PreviewLoad implements AutoCloseable {
        private final List<CarriageFlowAssets.Model> models;
        private final List<PreviewLease> ready;
        private final CarriageFlowRenderLayer.Staging staging = new CarriageFlowRenderLayer.Staging();
        private int probe;
        private int index;
        private CarriageFlowPreview.Bake building;

        PreviewLoad(List<CarriageFlowAssets.Model> models) {
            this.models = models;
            ready = new ArrayList<>(models.size());
            if (models.size() <= 1 || PREVIEW_CACHE.size() == 0) probe = models.size();
        }

        int completed() {
            return index;
        }

        @Nullable List<PreviewLease> poll(long deadline) {
            // Pin hits before inserting any misses. Otherwise reopening a long selection
            // can evict the whole cached tail before the loader even reaches it.
            while (probe < models.size()) {
                var model = models.get(probe);
                try {
                    ready.add(acquire(model, () -> null));
                } catch (RuntimeException ex) {
                    // Retry on the normal per-model path, which reports failed bakes.
                    ready.add(null);
                }
                probe++;
                if (System.nanoTime() >= deadline) return null;
            }
            while (index < models.size()) {
                if (ready.size() == index) ready.add(null);
                if (ready.get(index) != null) {
                    index++;
                    continue;
                }
                var model = models.get(index);
                try {
                    if (building == null) {
                        var cached = acquire(model, () -> null);
                        if (cached != null) {
                            ready.set(index, cached);
                            index++;
                            continue;
                        }
                        building = new CarriageFlowPreview.Bake(model, GEOMETRY, staging);
                    }
                    if (!building.advance(deadline)) return null;
                    // A second widget might have completed this exact model in the meantime.
                    var lease = acquire(model, building::take);
                    ready.set(index, lease);
                } catch (RuntimeException ex) {
                    HexieNeoForgeMod.LOGGER.warn("Could not bake .crh CarriageFlow preview {}", model.id(), ex);
                }
                if (building != null) building.close();
                building = null;
                index++;
                if (index < models.size() && System.nanoTime() >= deadline) return null;
            }
            ready.removeIf(Objects::isNull);
            var result = List.copyOf(ready);
            ready.clear();
            return result;
        }

        @Override public void close() {
            if (building != null) building.close();
            building = null;
            staging.close();
            for (var lease : ready) if (lease != null) lease.close();
            ready.clear();
        }
    }

    /**
     * Disposes all unpinned cached GPU preview VBOs, marks any currently pinned previews for disposal
     * upon release, and clears cached file-to-model decode mappings.
     */
    public static void clearCache() {
        synchronized (CACHE_LOCK) {
            FILE_MODEL_CACHE.clear();
            cachedResourceGeneration = CarriageFlowClient.resourceGeneration;
            Minecraft mc = Minecraft.getInstance();
            cachedLevel = mc != null ? mc.level : null;
        }
        PREVIEW_CACHE.clear();
        GEOMETRY.clear();
        CarriageFlowPreview.clearDynamicTextures();
    }

    /** Returns the number of {@link CarriageFlowPreview} entries currently resident in the LRU cache. */
    public static int cachedPreviewCount() {
        return PREVIEW_CACHE.size();
    }

    /** Monotonic counter incremented whenever {@link #clearCache()} invalidates cached previews. */
    static int cacheEpoch() {
        return PREVIEW_CACHE.epoch();
    }

    /**
     * Resolves selectable item variants for a picked {@link CarriageFlowAssets.Cell}, preserving
     * native {@code DataComponents.CUSTOM_DATA} NBT for {@code hexie:model_workbench} ("忘了")
     * and FreePaint panel/roof/omni blocks verbatim to each block's {@code getCloneItemStack}.
     */
    public static List<ItemStack> resolveBlockVariants(@Nullable CarriageFlowAssets.Cell cell) {
        if (cell == null || cell.state() == null || cell.state().isAir()) {
            return List.of();
        }
        ItemStack enriched = buildCustomItemStack(cell.state(), cell.data());
        if (enriched != null && !enriched.isEmpty()) {
            return List.of(enriched);
        }
        return resolveBlockVariants(cell.state());
    }

    /**
     * Builds an NBT-enriched {@link ItemStack} matching the block's native {@code getCloneItemStack}
     * format when {@code state}/{@code cellData} carries a custom model or FreePaint config, or
     * returns {@code null} for regular blocks.
     */
    static @Nullable ItemStack buildCustomItemStack(BlockState state, @Nullable CompoundTag cellData) {
        Block block = state.getBlock();
        if (block instanceof ModelWorkbenchBlock) {
            SceneConfig cfg = cellData != null ? WorkbenchNbtCodec.readScene(cellData) : SceneConfig.EMPTY;
            if (!cfg.isEmpty()) {
                Direction facing = state.hasProperty(ModelWorkbenchBlock.FACING)
                        ? state.getValue(ModelWorkbenchBlock.FACING)
                        : Direction.NORTH;
                Half half = state.hasProperty(ModelWorkbenchBlock.HALF)
                        ? state.getValue(ModelWorkbenchBlock.HALF)
                        : Half.BOTTOM;
                return ModelWorkbenchItem.withConfig(block.asItem(), cfg, facing, half);
            }
            return new ItemStack(block.asItem());
        }
        if (block instanceof ModelWorkbenchColliderBlock) {
            return new ItemStack(NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get());
        }
        if (block instanceof FreePaintPanelBlock && cellData != null && !cellData.isEmpty()) {
            PanelConfig cfg = FreePaintNbtCodec.readPanel(cellData);
            return FreePaintPanelBlockItem.withConfig(block.asItem(), cfg);
        }
        if (block instanceof FreePaintRoofBlock && cellData != null && !cellData.isEmpty()) {
            RoofConfig cfg = FreePaintNbtCodec.readRoof(cellData);
            return FreePaintRoofBlockItem.withConfig(block.asItem(), cfg);
        }
        if (block instanceof FreePaintOmniBlock && cellData != null && !cellData.isEmpty()) {
            OmniConfig cfg = FreePaintNbtCodec.readOmni(cellData);
            return FreePaintOmniBlockItem.withConfig(block.asItem(), cfg);
        }
        return null;
    }

    /**
     * Resolves selectable item variants for {@code state} by checking every loaded CarriageFlow
     * catalog model's variant groups (matching Creative Inventory {@link CarriageFlowAssets.Catalog#variants}),
     * always keeping the clicked block first, filtering by enabled feature flags, and falling back
     * to {@code [new ItemStack(state.getBlock())]} when not assigned to any variant group.
     */
    public static List<ItemStack> resolveBlockVariants(@Nullable BlockState state) {
        if (state == null || state.isAir()) {
            return List.of();
        }
        ResourceLocation clickedId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        CarriageFlowAssets.Catalog catalog = CarriageFlowPreviewCache.loadedAssets();
        List<CarriageFlowAssets.Model> catalogModels = catalog != null ? catalog.models() : List.of();
        List<ResourceLocation> variantIds = collectVariantIds(clickedId, catalogModels);

        Minecraft mc = Minecraft.getInstance();
        FeatureFlagSet enabledFeatures = (mc != null && mc.player != null && mc.player.connection != null)
                ? mc.player.connection.enabledFeatures()
                : null;

        List<ItemStack> result = new ArrayList<>();
        Set<Item> seenItems = new LinkedHashSet<>();
        for (ResourceLocation id : variantIds) {
            Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(id);
            if (blockOpt.isEmpty()) {
                continue;
            }
            ItemStack stack = new ItemStack(blockOpt.get());
            if (stack.isEmpty()) {
                continue;
            }
            if (enabledFeatures != null && !stack.isItemEnabled(enabledFeatures)) {
                continue;
            }
            if (seenItems.add(stack.getItem())) {
                result.add(stack);
            }
        }
        if (result.isEmpty()) {
            ItemStack fallback = new ItemStack(state.getBlock());
            if (!fallback.isEmpty() && (enabledFeatures == null || fallback.isItemEnabled(enabledFeatures))) {
                return List.of(fallback);
            }
            return List.of();
        }
        return List.copyOf(result);
    }

    /**
     * Collects deduplicated variant block IDs for {@code clickedId} across {@code catalogModels},
     * preserving {@code clickedId} first and appending every member of all matching variant groups.
     */
    static List<ResourceLocation> collectVariantIds(
            @Nullable ResourceLocation clickedId,
            @Nullable List<CarriageFlowAssets.Model> catalogModels) {
        if (clickedId == null) {
            return List.of();
        }
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        ids.add(clickedId);
        if (catalogModels != null) {
            for (CarriageFlowAssets.Model model : catalogModels) {
                if (model != null && model.assignments().containsKey(clickedId)) {
                    ids.addAll(model.variantIds(clickedId));
                }
            }
        }
        return List.copyOf(ids);
    }

    /**
     * Classifies whether a normalized carriage block at {@code (normX, normY, normZ)} inside a
     * {@code width × height × length} bounding box belongs to the liftable outer shell/roof layer.
     */
    public static boolean isShellCell(int normX, int normY, int normZ, int width, int height, int length) {
        boolean topRoof = normY >= height - 2;
        boolean outerSideWall = width >= 3 && normY >= 1 && (normX == 0 || normX == width - 1);
        return topRoof || outerSideWall;
    }

    /**
     * Pure bounding-box normalization and shell/interior classification helper (also used by unit tests).
     */
    static NormalizedBounds normalizeAndClassify(List<Cell> cells) {
        if (cells == null || cells.isEmpty()) {
            return NormalizedBounds.EMPTY;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : cells) {
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minY = Math.min(minY, c.y());
            maxY = Math.max(maxY, c.y());
            minZ = Math.min(minZ, c.z());
            maxZ = Math.max(maxZ, c.z());
        }
        int width = maxX - minX + 1;
        int height = maxY - minY + 1;
        int length = maxZ - minZ + 1;

        boolean[] shellFlags = new boolean[cells.size()];
        boolean anyInterior = false;
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            boolean shell = isShellCell(c.x() - minX, c.y() - minY, c.z() - minZ, width, height, length);
            shellFlags[i] = shell;
            if (!shell) {
                anyInterior = true;
            }
        }
        if (!anyInterior) {
            Arrays.fill(shellFlags, false);
        }
        return new NormalizedBounds(minX, minY, minZ, width, height, length, shellFlags);
    }

    record NormalizedBounds(int minX, int minY, int minZ, int width, int height, int length, boolean[] shellFlags) {
        static final NormalizedBounds EMPTY = new NormalizedBounds(0, 0, 0, 0, 0, 0, new boolean[0]);

        boolean isEmpty() {
            return shellFlags.length == 0;
        }
    }

    private record BogeySample(double normX, double normY, double normZ, double floorOffset, boolean xAxis) {}

    /**
     * Computes true 3D visual bounds and bogey/track alignment metrics for {@code car} in
     * normalized carriage-local coordinates (after subtracting {@code (bounds.minX(), bounds.minY(), bounds.minZ())}).
     * Pure-Java + {@link CustomClientAssetCache} so unit tests can verify real {@code .crh} blueprints headlessly.
     */
    static CarriagePlacementMetrics computePlacementMetrics(
            CrhArchive.CarriageEntry car,
            NormalizedBounds bounds) {
        return computePlacementMetrics(car, bounds, null);
    }

    static CarriagePlacementMetrics computePlacementMetrics(
            CrhArchive.CarriageEntry car,
            NormalizedBounds bounds,
            @Nullable Set<Cell> includedCells) {
        int minX = bounds.minX();
        int minY = bounds.minY();
        int minZ = bounds.minZ();

        // 1. Collect bogey cell sources (for per-bogey floorHeight/xAxis matching and fallback)
        List<BogeySample> detectedFromBlocksAndAttachments = collectBogeysFromBlocksAndAttachments(car, minX, minY, minZ);
        List<BogeySample> bogeys = new ArrayList<>();
        if (!car.bogeys().isEmpty()) {
            for (CrhArchive.BogeySnapshot snap : car.bogeys()) {
                double nx = snap.localPosition().x() - minX;
                double ny = snap.localPosition().y() - minY;
                double nz = snap.localPosition().z() - minZ;
                double floorOffset = car.floorOffset();
                boolean xAxis = false;
                BogeySample matched = findMatchingBogeySample(detectedFromBlocksAndAttachments, nx, ny, nz);
                if (matched != null) {
                    floorOffset = matched.floorOffset();
                    xAxis = matched.xAxis();
                }
                bogeys.add(new BogeySample(nx, ny, nz, floorOffset, xAxis));
            }
        } else {
            bogeys.addAll(detectedFromBlocksAndAttachments);
        }

        // 2. Compute true rendered 3D visual AABB over visible blocks, ModelWorkbench meshes, FreePaint meshes, and bogeys
        double[] aabb = {
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
        };
        CustomClientAssetManager assets = CustomClientAssetCache.manager();
        for (Map.Entry<Cell, BlockStateData> entry : car.blocks().entrySet()) {
            Cell origCell = entry.getKey();
            BlockStateData stateData = entry.getValue();
            if (origCell == null || stateData == null || stateData.isAir()) {
                continue;
            }
            if (includedCells != null && !includedCells.contains(origCell)) {
                continue;
            }
            if (isInvisibleColliderBlock(stateData.blockId()) || isHeadlessTrackBlock(stateData.blockId())) {
                continue;
            }
            int nx = origCell.x() - minX;
            int ny = origCell.y() - minY;
            int nz = origCell.z() - minZ;
            CellPayload payload = stateData.payload().orElse(null);

            if (payload instanceof ModelWorkbenchCellData wbData) {
                // Placement uses the closed pose. Only the actual preview needs normals, UVs and textures.
                SceneConfig scene = WorkbenchModels.fromCellData(wbData);
                if (scene.roots().isEmpty()) {
                    expandByMesh(aabb, nx, ny, nz, CustomSceneEmitter.buildEmptyWorkbenchAnchorMesh("flow_bounds_wb", 1L));
                    continue;
                }
                var local = CustomSceneEmitter.computeWorkbenchSceneBounds(scene, assets::meshForHash).orElse(null);
                if (local != null) {
                    expandByBox(aabb, nx + local.minX(), ny + local.minY(), nz + local.minZ(),
                            nx + local.maxX(), ny + local.maxY(), nz + local.maxZ());
                } else {
                    expandByBox(aabb, nx, ny, nz, nx + 1.0, ny + 1.0, nz + 1.0);
                }
            } else if (payload instanceof FreePaintPanelCellData fpData) {
                Face facing = safeHorizontalFace(stateData);
                ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintPanelMesh(
                        "flow_bounds_fp_" + nx + "_" + ny + "_" + nz,
                        1L,
                        0.0, 0.0, 0.0,
                        facing,
                        fpData,
                        h -> assets.rgbaForHash(h) != null);
                if (!expandByMesh(aabb, nx, ny, nz, mesh)) {
                    expandByBox(aabb, nx, ny, nz, nx + 1.0, ny + 1.0, nz + 1.0);
                }
            } else if (payload instanceof FreePaintRoofCellData frData) {
                Face facing = safeHorizontalFace(stateData);
                boolean open = "true".equalsIgnoreCase(stateData.propertyOrDefault("open", "false"));
                ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintRoofMesh(
                        "flow_bounds_fr_" + nx + "_" + ny + "_" + nz,
                        1L,
                        facing,
                        frData,
                        open,
                        h -> assets.rgbaForHash(h) != null);
                if (!expandByMesh(aabb, nx, ny, nz, mesh)) {
                    expandByBox(aabb, nx, ny, nz, nx + 1.0, ny + 1.0, nz + 1.0);
                }
            } else if (payload instanceof FreePaintOmniCellData foData) {
                Face facing = safeHorizontalFace(stateData);
                ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintOmniMesh(
                        "flow_bounds_fo_" + nx + "_" + ny + "_" + nz,
                        1L,
                        facing,
                        foData,
                        h -> assets.rgbaForHash(h) != null);
                if (!expandByMesh(aabb, nx, ny, nz, mesh)) {
                    expandByBox(aabb, nx, ny, nz, nx + 1.0, ny + 1.0, nz + 1.0);
                }
            } else if (isBogeyBlockId(stateData.blockId()) || payload instanceof BogeyCellData) {
                // Standalone bogeys render via BogeyRenderEmitter at wheelTreadY..wheelTreadY+1.05 (expanded below).
            } else {
                expandByBox(aabb, nx, ny, nz, nx + 1.0, ny + 1.0, nz + 1.0);
            }
        }

        for (BogeySample b : bogeys) {
            double wheelTreadY = b.normY() - 0.75 - b.floorOffset();
            double halfX = b.xAxis() ? 1.65 : 1.05;
            double halfZ = b.xAxis() ? 1.05 : 1.65;
            expandByBox(aabb,
                    b.normX() - halfX, wheelTreadY, b.normZ() - halfZ,
                    b.normX() + halfX, wheelTreadY + 1.05, b.normZ() + halfZ);
        }

        if (!Double.isFinite(aabb[0])) {
            aabb[0] = 0.0;
            aabb[1] = 0.0;
            aabb[2] = 0.0;
            aabb[3] = Math.max(1.0, bounds.width());
            aabb[4] = Math.max(1.0, bounds.height());
            aabb[5] = Math.max(1.0, bounds.length());
        }

        double vMinX = aabb[0], vMinY = aabb[1], vMinZ = aabb[2];
        double vMaxX = Math.max(aabb[3], vMinX + 1e-3);
        double vMaxY = Math.max(aabb[4], vMinY + 1e-3);
        double vMaxZ = Math.max(aabb[5], vMinZ + 1e-3);

        // 3. Compute lateral (X), vertical (Y), and longitudinal (Z) alignment offsets
        boolean hasBogeys = !bogeys.isEmpty();
        double alignX;
        double alignY;
        double alignZ = (vMinZ + vMaxZ) * 0.5;

        if (hasBogeys) {
            Comparator<BogeySample> byZ = Comparator
                    .comparingDouble(BogeySample::normZ)
                    .thenComparingDouble(BogeySample::normX)
                    .thenComparingDouble(BogeySample::normY);
            BogeySample front = bogeys.stream().min(byZ).orElseThrow();
            BogeySample rear = bogeys.stream().max(byZ).orElseThrow();
            alignX = (front.normX() + rear.normX()) * 0.5;

            double minWheelTreadY = Double.POSITIVE_INFINITY;
            for (BogeySample b : bogeys) {
                double treadY = b.normY() - 0.75 - b.floorOffset();
                if (treadY < minWheelTreadY) {
                    minWheelTreadY = treadY;
                }
            }
            alignY = BogeyTuning.RAIL_SURFACE_HEIGHT - minWheelTreadY;
        } else {
            alignX = (vMinX + vMaxX) * 0.5;
            alignY = BogeyTuning.RAIL_SURFACE_HEIGHT - vMinY;
        }

        return new CarriagePlacementMetrics(
                vMinX, vMaxX, vMinY, vMaxY, vMinZ, vMaxZ,
                alignX, alignY, alignZ, hasBogeys);
    }

    private static List<BogeySample> collectBogeysFromBlocksAndAttachments(
            CrhArchive.CarriageEntry car, int minX, int minY, int minZ) {
        List<BogeySample> result = new ArrayList<>();
        Set<Cell> seenMountCells = new LinkedHashSet<>();

        ArchiveParticipant.SectionData bogeySec = car.participantSections().get(BogeyArchiveParticipant.SECTION_ID);
        if (bogeySec != null && !bogeySec.attachments().isEmpty()) {
            for (Map.Entry<Cell, List<AttachmentData>> entry : bogeySec.attachments().entrySet()) {
                Cell cell = entry.getKey();
                if (cell == null || entry.getValue() == null) {
                    continue;
                }
                for (AttachmentData att : entry.getValue()) {
                    if (att != null && att.payload() instanceof BogeyAttachmentPayload bp && seenMountCells.add(cell)) {
                        BogeyCellData bd = bp.bogey();
                        Point3 disp = BogeyTuning.longitudinalDisplacement(bp.xAxis(), bd.longitudinal());
                        result.add(new BogeySample(
                                cell.x() + 0.5 + disp.x() - minX,
                                cell.y() + 0.5 - minY,
                                cell.z() + 0.5 + disp.z() - minZ,
                                bd.floorHeightOffset(),
                                bp.xAxis()));
                    }
                }
            }
        }

        for (Map.Entry<Cell, BlockStateData> entry : car.blocks().entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData stateData = entry.getValue();
            if (cell == null || stateData == null || stateData.isAir()) {
                continue;
            }
            Optional<BogeyCellData> bogeyOpt = stateData.payloadAs(BogeyCellData.class);
            if (isBogeyBlockId(stateData.blockId()) || bogeyOpt.isPresent()) {
                if (seenMountCells.add(cell)) {
                    BogeyCellData bd = bogeyOpt.orElse(null);
                    boolean xAxis = "x".equalsIgnoreCase(stateData.propertyOrDefault("axis", "z"));
                    int longTicks = bd != null ? BogeyTuning.clampLongitudinal(bd.longitudinal()) : 0;
                    double floorOffset = bd != null ? bd.floorHeightOffset() : car.floorOffset();
                    Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, longTicks);
                    result.add(new BogeySample(
                            cell.x() + 0.5 + disp.x() - minX,
                            cell.y() + 0.5 - minY,
                            cell.z() + 0.5 + disp.z() - minZ,
                            floorOffset,
                            xAxis));
                }
                continue;
            }
            if (stateData.blockId().isHexie() && "crh2a_head".equals(stateData.blockId().path())) {
                Optional<HeadCellData.Crh2Head> headOpt = stateData.payloadAs(HeadCellData.Crh2Head.class);
                if (headOpt.isPresent() && headOpt.get().bogeyEnabled()) {
                    HeadCellData.Crh2Head hp = headOpt.get();
                    Face headFacing = HeadLayoutMath.normalizeHorizontal(
                            BlockStateData.parseHorizontalFace(stateData.properties().get("facing")));
                    Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, headFacing);
                    Cell mountCell = new Cell(cell.x() + off.x(), cell.y() + off.y(), cell.z() + off.z());
                    if (seenMountCells.add(mountCell)) {
                        boolean xAxis = BogeyTuning.isXAxis(headFacing);
                        Point3 disp = BogeyTuning.longitudinalDisplacement(
                                xAxis, BogeyTuning.clampLongitudinal(hp.bogey().longitudinal()));
                        result.add(new BogeySample(
                                mountCell.x() + 0.5 + disp.x() - minX,
                                mountCell.y() + 0.5 - minY,
                                mountCell.z() + 0.5 + disp.z() - minZ,
                                hp.bogey().floorHeightOffset(),
                                xAxis));
                    }
                }
            }
        }
        return result;
    }

    private static @Nullable BogeySample findMatchingBogeySample(
            List<BogeySample> samples, double nx, double ny, double nz) {
        BogeySample best = null;
        double bestDistSq = 0.25; // within 0.5 blocks
        for (BogeySample s : samples) {
            if (Math.abs(s.normY() - ny) > 0.25) {
                continue;
            }
            double dx = s.normX() - nx;
            double dz = s.normZ() - nz;
            double dSq = dx * dx + dz * dz;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = s;
            }
        }
        return best;
    }

    private static List<BogeyAttachmentPayload> extractNormalizedAttachedBogeys(
            CrhArchive.CarriageEntry car, int minX, int minY, int minZ) {
        ArchiveParticipant.SectionData bogeySec = car.participantSections().get(BogeyArchiveParticipant.SECTION_ID);
        if (bogeySec == null || bogeySec.attachments().isEmpty()) {
            return List.of();
        }
        List<BogeyAttachmentPayload> out = new ArrayList<>();
        for (Map.Entry<Cell, List<AttachmentData>> entry : bogeySec.attachments().entrySet()) {
            Cell origCell = entry.getKey();
            if (origCell == null || entry.getValue() == null) {
                continue;
            }
            Cell normCell = new Cell(origCell.x() - minX, origCell.y() - minY, origCell.z() - minZ);
            for (AttachmentData att : entry.getValue()) {
                if (att != null && att.payload() instanceof BogeyAttachmentPayload bp) {
                    out.add(bp.withAnchorCell(normCell));
                }
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static boolean expandByMesh(double[] aabb, int ox, int oy, int oz, @Nullable ProceduralMeshSpec mesh) {
        if (mesh == null || mesh.isEmpty()) {
            return false;
        }
        boolean any = false;
        for (ProceduralMeshSpec.Tri tri : mesh.triangles()) {
            expandByPoint(aabb, ox + tri.ax(), oy + tri.ay(), oz + tri.az());
            expandByPoint(aabb, ox + tri.bx(), oy + tri.by(), oz + tri.bz());
            expandByPoint(aabb, ox + tri.cx(), oy + tri.cy(), oz + tri.cz());
            any = true;
        }
        return any;
    }

    private static void expandByBox(
            double[] aabb, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        expandByPoint(aabb, minX, minY, minZ);
        expandByPoint(aabb, maxX, maxY, maxZ);
    }

    private static void expandByPoint(double[] aabb, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return;
        }
        if (x < aabb[0]) aabb[0] = x;
        if (y < aabb[1]) aabb[1] = y;
        if (z < aabb[2]) aabb[2] = z;
        if (x > aabb[3]) aabb[3] = x;
        if (y > aabb[4]) aabb[4] = y;
        if (z > aabb[5]) aabb[5] = z;
    }

    private static boolean isInvisibleColliderBlock(BlockId blockId) {
        return blockId.isHexie() && "model_workbench_collider".equals(blockId.path());
    }

    private static boolean isBogeyBlockId(BlockId blockId) {
        return BuiltinBogeyModel.forBlock(blockId) != null || (blockId.isHexie()
                && ("cw2_bogey".equals(blockId.path()) || "bogey".equals(blockId.path())));
    }

    private static boolean isHeadlessTrackBlock(BlockId blockId) {
        String ns = blockId.namespace();
        String path = blockId.path();
        if ("minecraft".equals(ns)) {
            return "rail".equals(path) || "powered_rail".equals(path)
                    || "detector_rail".equals(path) || "activator_rail".equals(path);
        }
        return ("hexie".equals(ns) || "create".equals(ns))
                && ("track".equals(path) || path.endsWith("_track"));
    }

    private static Face safeHorizontalFace(BlockStateData stateData) {
        Face f = BlockStateData.parseHorizontalFace(stateData.properties().get("facing"));
        return HeadLayoutMath.normalizeHorizontal(f);
    }

    // -------------------------------------------------------------------------
    // Internal Conversion
    // -------------------------------------------------------------------------

    private record ResolvedBlock(Cell origCell, BlockState state, BlockStateData data) {}

    private static List<CarriageFlowAssets.Model> fromArchiveInternal(
            CrhArchive archive,
            @Nullable String sourceName,
            @Nullable Path normalizedPath,
            long lastModifiedMillis) {
        seedEmbeddedAssets(archive);
        List<CrhArchive.CarriageEntry> carriages = archive.carriages();
        if (carriages.isEmpty()) {
            return List.of();
        }
        String baseTitle = !archive.title().isBlank()
                ? archive.title()
                : (sourceName != null && !sourceName.isBlank() ? sourceName : "Blueprint");
        String idSeed = normalizedPath != null
                ? (normalizedPath + "|" + lastModifiedMillis)
                : (baseTitle + "|" + archive.createdAtMs() + "|" + System.identityHashCode(archive));
        String seedHash = shortSha256Hex(idSeed);

        List<CarriageFlowAssets.Model> models = new ArrayList<>(carriages.size());
        for (int carIndex = 0; carIndex < carriages.size(); carIndex++) {
            CrhArchive.CarriageEntry car = carriages.get(carIndex);
            CarriageFlowAssets.Model model = convertCarriage(
                    car, carIndex, carriages.size(), baseTitle, seedHash, lastModifiedMillis, normalizedPath != null);
            if (model == null) {
                continue;
            }
            models.add(model);
        }
        return models.isEmpty() ? List.of() : List.copyOf(models);
    }

    /**
     * Seeds all embedded {@code .crh} assets (ModelWorkbench {@code .hxmb} meshes and {@code .png}
     * textures, FreePaint/Sticker PNGs) into {@link CustomClientAssetCache} so {@link CarriageFlowPreview}
     * and {@link willow.train.hexie.mc.neoforge1211.custom.client.ModelWorkbenchItemRenderer} can
     * immediately bake and render custom models without missing-asset flashes.
     */
    public static void seedEmbeddedAssets(@Nullable CrhArchive archive) {
        if (archive == null || archive.embeddedAssets().isEmpty()) {
            return;
        }
        for (Map.Entry<AssetHash, CrhArchive.EmbeddedAsset> entry : archive.embeddedAssets().entrySet()) {
            AssetHash hash = entry.getKey();
            CrhArchive.EmbeddedAsset asset = entry.getValue();
            if (hash == null || asset == null) {
                continue;
            }
            byte[] bytes = asset.bytes();
            if (bytes.length == 0) {
                continue;
            }
            try {
                CustomClientAssetCache.putLocalBlob(asset.kind(), hash.hex(), bytes);
            } catch (RuntimeException ex) {
                HexieNeoForgeMod.LOGGER.debug("Skipping embedded .crh asset {}: {}", hash.hex(), ex.getMessage());
            }
        }
    }

    private static @Nullable CarriageFlowAssets.Model convertCarriage(
            CrhArchive.CarriageEntry car,
            int carIndex,
            int totalCarriages,
            String baseTitle,
            String seedHash,
            long lastModifiedMillis,
            boolean fromFile) {
        Map<Cell, BlockStateData> rawBlocks = car.blocks();
        if (rawBlocks.isEmpty()) {
            return null;
        }

        List<ResolvedBlock> resolved = new ArrayList<>(rawBlocks.size());
        List<Cell> resolvedCoords = new ArrayList<>(rawBlocks.size());
        // The decoder shares palette entries. Resolve their properties once, keeping BE data per position.
        Map<BlockStateData, BlockState> palette = new IdentityHashMap<>();
        for (Map.Entry<Cell, BlockStateData> entry : rawBlocks.entrySet()) {
            Cell origCell = entry.getKey();
            BlockStateData stateData = entry.getValue();
            if (origCell == null || stateData == null || stateData.isAir()) {
                continue;
            }
            BlockState state = palette.get(stateData);
            if (state == null) {
                if (palette.containsKey(stateData)) continue; // Missing or excluded palette entry.
                state = resolveBlockState(stateData);
                palette.put(stateData, state);
                if (state == null) continue;
            }
            resolved.add(new ResolvedBlock(origCell, state, stateData));
            resolvedCoords.add(origCell);
        }
        if (resolved.isEmpty()) {
            return null;
        }

        NormalizedBounds bounds = normalizeAndClassify(resolvedCoords);
        Set<Cell> includedCells = resolved.size() == rawBlocks.size() ? null : new LinkedHashSet<>(resolvedCoords);
        // Only opaque tags have a position-independent decoder that strips coordinate
        // keys. The lookup lasts for this carriage. Every model cell still owns its tag.
        Map<OpaqueNbtFallback, CompoundTag> decoded = new HashMap<>();
        List<CarriageFlowAssets.Cell> flowCells = new ArrayList<>(resolved.size());
        for (int i = 0; i < resolved.size(); i++) {
            ResolvedBlock item = resolved.get(i);
            BlockPos normPos = new BlockPos(
                    item.origCell().x() - bounds.minX(),
                    item.origCell().y() - bounds.minY(),
                    item.origCell().z() - bounds.minZ());
            CompoundTag dataTag = toPayloadTag(item.data(), item.state(), normPos, decoded);
            boolean isBogeyBlock = isBogeyBlockId(item.data().blockId())
                    || item.data().payload().orElse(null) instanceof BogeyCellData;
            boolean shell = !isBogeyBlock && bounds.shellFlags()[i];
            flowCells.add(new CarriageFlowAssets.Cell(normPos, item.state(), dataTag, shell));
        }

        String displayTitle = totalCarriages > 1
                ? baseTitle + " #" + (carIndex + 1)
                : baseTitle;
        ResourceLocation modelId = ResourceLocation.fromNamespaceAndPath(
                HexieCore.MOD_ID,
                "crh_flow/" + seedHash + "_" + Long.toUnsignedString(lastModifiedMillis, 36) + "_" + carIndex);

        CarriagePlacementMetrics metrics = computePlacementMetrics(car, bounds, includedCells);
        List<BogeyAttachmentPayload> attachedBogeys =
                extractNormalizedAttachedBogeys(car, bounds.minX(), bounds.minY(), bounds.minZ());
        var model = new CarriageFlowAssets.Model(
                modelId,
                Component.literal(displayTitle),
                DEFAULT_GAP,
                DEFAULT_GAP,
                bounds.width(),
                bounds.height(),
                bounds.length(),
                List.copyOf(flowCells),
                Map.of(),
                Map.of(),
                Blocks.RAIL.defaultBlockState(),
                ItemStack.EMPTY,
                CarriageFlowModels.STANDARD_TRACK
        );
        PreviewCacheKey key = fromFile ? PreviewCacheKey.of(model, attachedBogeys) : null;
        synchronized (CACHE_LOCK) {
            MODEL_INFO.put(modelId, new ModelInfo(metrics, attachedBogeys, key));
        }
        return model;
    }

    private static @Nullable BlockState resolveBlockState(BlockStateData stateData) {
        ResourceLocation rl = ResourceLocation.tryBuild(
                stateData.blockId().namespace(),
                stateData.blockId().path());
        if (rl == null) {
            return null;
        }
        Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(rl);
        if (blockOpt.isEmpty()) {
            return null;
        }
        Block block = blockOpt.get();
        BlockState state = block.defaultBlockState();
        if (state.isAir() || CarriageFlowAssets.isTrack(state)) {
            return null;
        }
        for (Map.Entry<String, String> propEntry : stateData.properties().entrySet()) {
            Property<?> property = block.getStateDefinition().getProperty(propEntry.getKey());
            if (property != null) {
                state = applyPropertySafely(state, property, propEntry.getValue());
            }
        }
        if (state.isAir() || CarriageFlowAssets.isTrack(state)) {
            return null;
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyPropertySafely(
            BlockState state, Property<T> property, String rawValue) {
        if (rawValue == null) {
            return state;
        }
        return property.getValue(rawValue).map(v -> state.setValue(property, v)).orElse(state);
    }

    private static @Nullable CompoundTag toPayloadTag(
            BlockStateData stateData, BlockState state, BlockPos normPos,
            Map<OpaqueNbtFallback, CompoundTag> decoded) {
        if (stateData.payload().isEmpty()) {
            return null;
        }
        try {
            var payload = stateData.payload().get();
            CompoundTag tag = BlockEntityPayloadCodec.carriageTag(
                    stateData.blockId(), payload, state, normPos, decoded);
            return tag.isEmpty() ? null : tag;
        } catch (RuntimeException ex) {
            HexieNeoForgeMod.LOGGER.debug("Ignoring preview BE payload for {} at {}: {}",
                    stateData.blockId(), normPos, ex.getMessage());
            return null;
        }
    }

    private static @Nullable CarriageFlowPreview bakeSafely(
            CarriageFlowAssets.Model model, CarriageFlowPreview.PickGeometryPool geometry) {
        try {
            return new CarriageFlowPreview(model, geometry);
        } catch (RuntimeException ex) {
            HexieNeoForgeMod.LOGGER.warn("Could not bake .crh CarriageFlow preview {}", model.id(), ex);
            return null;
        }
    }

    static void ensureCacheContext(ClientLevel currentLevel) {
        int currentGen = CarriageFlowClient.resourceGeneration;
        boolean invalid;
        synchronized (CACHE_LOCK) {
            invalid = cachedResourceGeneration != currentGen || cachedLevel != currentLevel;
        }
        if (invalid) {
            clearCache();
        }
    }

    private static String stripCrhExtension(Path path) {
        Path fn = path.getFileName();
        if (fn == null) {
            return "Blueprint";
        }
        String name = fn.toString();
        if (name.toLowerCase(Locale.ROOT).endsWith(CrhArchiveCodec.FILE_EXTENSION)) {
            return name.substring(0, name.length() - CrhArchiveCodec.FILE_EXTENSION.length());
        }
        return name;
    }

    private static String shortSha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(Character.forDigit((digest[i] >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    // -------------------------------------------------------------------------
    // Generic Pin-Safe LRU Cache (Package-Private for Direct Unit Testing)
    // -------------------------------------------------------------------------

    static final class LruPreviewCache<K, V extends AutoCloseable> {
        private final int maxEntries;
        private final LinkedHashMap<K, Slot<V>> map;
        private int epoch;

        LruPreviewCache(int maxEntries) {
            if (maxEntries < 1) {
                throw new IllegalArgumentException("maxEntries must be >= 1");
            }
            this.maxEntries = maxEntries;
            this.map = new LinkedHashMap<>(maxEntries + 2, 0.75f, true);
        }

        static final class Lease<V> implements AutoCloseable {
            private final V value;
            private final Runnable onRelease;
            private boolean closed;

            Lease(V value, Runnable onRelease) {
                this.value = value;
                this.onRelease = onRelease;
            }

            V value() {
                return value;
            }

            @Override
            public void close() {
                if (!closed) {
                    closed = true;
                    onRelease.run();
                }
            }
        }

        private static final class Slot<V extends AutoCloseable> {
            final V value;
            int pinCount;
            boolean evicted;
            boolean closed;

            Slot(V value) {
                this.value = value;
            }
        }

        synchronized @Nullable Lease<V> acquire(K key, Supplier<@Nullable V> factory) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(factory, "factory");
            Slot<V> existing = map.get(key);
            if (existing != null) {
                existing.pinCount++;
                return new Lease<>(existing.value, () -> release(existing));
            }

            V created = factory.get();
            if (created == null) {
                return null;
            }
            Slot<V> slot = new Slot<>(created);
            slot.pinCount = 1;
            map.put(key, slot);
            evictOverflow(key);
            return new Lease<>(created, () -> release(slot));
        }

        synchronized void clear() {
            epoch++;
            for (Slot<V> slot : map.values()) {
                slot.evicted = true;
                if (slot.pinCount <= 0) {
                    closeSlot(slot);
                }
            }
            map.clear();
        }

        synchronized int size() {
            return map.size();
        }

        synchronized int epoch() {
            return epoch;
        }

        private synchronized void release(Slot<V> slot) {
            slot.pinCount = Math.max(0, slot.pinCount - 1);
            if (slot.evicted && slot.pinCount == 0) {
                closeSlot(slot);
            }
        }

        private void evictOverflow(K protectedKey) {
            while (map.size() > maxEntries) {
                // First pass: prefer evicting the least-recently-used UNPINNED entry.
                K victimKey = null;
                Slot<V> victimSlot = null;
                for (Iterator<Map.Entry<K, Slot<V>>> it = map.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<K, Slot<V>> entry = it.next();
                    if (entry.getKey().equals(protectedKey)) {
                        continue;
                    }
                    if (entry.getValue().pinCount == 0) {
                        victimKey = entry.getKey();
                        victimSlot = entry.getValue();
                        it.remove();
                        break;
                    }
                }
                // Second pass: if all other entries are pinned, detach the oldest non-protected entry;
                // it will close automatically once its last active lease releases.
                if (victimSlot == null) {
                    for (Iterator<Map.Entry<K, Slot<V>>> it = map.entrySet().iterator(); it.hasNext(); ) {
                        Map.Entry<K, Slot<V>> entry = it.next();
                        if (entry.getKey().equals(protectedKey)) {
                            continue;
                        }
                        victimKey = entry.getKey();
                        victimSlot = entry.getValue();
                        it.remove();
                        break;
                    }
                }
                if (victimSlot == null || victimKey == null) {
                    break;
                }
                victimSlot.evicted = true;
                if (victimSlot.pinCount == 0) {
                    closeSlot(victimSlot);
                }
            }
        }

        private static <V extends AutoCloseable> void closeSlot(Slot<V> slot) {
            if (slot.closed) {
                return;
            }
            slot.closed = true;
            try {
                slot.value.close();
            } catch (Exception ex) {
                HexieNeoForgeMod.LOGGER.debug("Error closing cached CarriageFlow preview", ex);
            }
        }
    }
}
