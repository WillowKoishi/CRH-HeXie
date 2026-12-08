package willow.train.hexie.mc.neoforge1211.flow;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Thin NeoForge 1.21.1 resource-pack adapter for CarriageFlow pages, model declarations,
 * exterior/interior structure {@code .nbt} assets, creative variant stacks, and lightweight
 * {@code hexie:harmony_floppy} prefab prototypes.
 *
 * <p>Delegates 100% of JSON parsing, schema/bounds validation, gap overlap checks, group/variant
 * resolution, and registry merging to pure-Java {@code :core} {@link CarriageFlowCatalog},
 * converting Minecraft BE tags strictly through {@link BlockEntityPayloadCodec} and preserving
 * optional {@link #BOGEY_ASSEMBLY_DIRECTION_KEY} ({@code "AssemblyDirection"}) in
 * {@link CarriageFlowCatalog.ModelCell#properties()} for {@code pk209p_bogey} 180° orientation parity.
 */
public final class CarriageFlowAssetsAdapter {
    /** Standalone decorative standard-gauge preview track model resource ID. */
    public static final ResourceLocation STANDARD_TRACK_MODEL =
            ResourceLocation.parse(CarriageFlowCatalog.DEFAULT_TRACK_GEOMETRY);
    /** Decompressed structure NBT cap matching original {@code CarriageFlowAssets.readStructure}. */
    public static final long MAX_STRUCTURE_NBT_BYTES = 32L * 1024L * 1024L;
    /** Preserved bogey orientation key read by {@code CarriageFlowPreviewEmitter} for {@code pk209p_bogey}. */
    public static final String BOGEY_ASSEMBLY_DIRECTION_KEY = "AssemblyDirection";

    private static volatile Map<BlockId, CarriageFlowCatalog.PageSpec> packPages = Map.of();

    private CarriageFlowAssetsAdapter() {}

    /**
     * Loaded resource-pack catalog pairing {@code :core}'s validated {@link CarriageFlowCatalog.Catalog}
     * with cached lightweight {@code hexie:harmony_floppy} prototype stacks per model ID.
     */
    public record LoadedCatalog(
            CarriageFlowCatalog.Catalog catalog,
            Map<BlockId, ItemStack> schematics
    ) {
        public static final LoadedCatalog EMPTY = new LoadedCatalog(
                new CarriageFlowCatalog.Catalog(List.of(), List.of()), Map.of());

        public LoadedCatalog {
            catalog = catalog == null
                    ? new CarriageFlowCatalog.Catalog(List.of(), List.of())
                    : catalog;
            if (schematics == null || schematics.isEmpty()) {
                schematics = Map.of();
            } else {
                Map<BlockId, ItemStack> copy = new LinkedHashMap<>(schematics.size());
                for (Map.Entry<BlockId, ItemStack> e : schematics.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                        copy.put(e.getKey(), e.getValue());
                    }
                }
                schematics = Collections.unmodifiableMap(copy);
            }
        }

        public List<CarriageFlowCatalog.ModelSpec> models() {
            return catalog.models();
        }

        public List<String> errors() {
            return catalog.errors();
        }

        /** Returns the cached lightweight prefab floppy prototype for {@code id}, or {@link ItemStack#EMPTY}. */
        public ItemStack schematicFor(@Nullable BlockId id) {
            return id == null ? ItemStack.EMPTY : schematics.getOrDefault(id, ItemStack.EMPTY);
        }

        /** Returns the cached lightweight prefab floppy prototype for {@code id}, or {@link ItemStack#EMPTY}. */
        public ItemStack schematicFor(@Nullable ResourceLocation id) {
            return id == null ? ItemStack.EMPTY : schematicFor(toBlockId(id));
        }

        public Component titleFor(CarriageFlowCatalog.ModelSpec model) {
            return CarriageFlowAssetsAdapter.title(model);
        }

        public List<ItemStack> variants(CarriageFlowCatalog.ModelSpec model, CarriageFlowCatalog.ModelCell cell) {
            return CarriageFlowAssetsAdapter.variants(model, cell);
        }

        public List<ItemStack> variants(CarriageFlowCatalog.ModelSpec model, BlockId blockId) {
            return CarriageFlowAssetsAdapter.variants(model, blockId);
        }
    }

    // =========================================================================
    // Page Binding Reload & Resolution (Delegating to :core CarriageFlowCatalog)
    // =========================================================================

    /**
     * Reloads all {@code carriage_ui/pages/*.json} bindings from {@code resources} in deterministic
     * resource-ID order, rejecting duplicate target tabs cleanly (1:1 parity with {@code CarriageFlowPages}).
     */
    public static void reloadPages(ResourceManager resources) {
        Objects.requireNonNull(resources, "resources");
        Map<BlockId, CarriageFlowCatalog.PageSpec> loaded = new LinkedHashMap<>();
        var files = resources.listResources(CarriageFlowCatalog.PAGES_DIR, id -> id.getPath().endsWith(".json"));
        files.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)))
                .forEach(entry -> {
                    try {
                        CarriageFlowCatalog.PageSpec page = CarriageFlowCatalog.parsePageJson(readUtf8(entry.getValue()));
                        if (loaded.putIfAbsent(page.tabId(), page) != null) {
                            throw new IllegalArgumentException("Duplicate carriage UI target tab " + page.tabId());
                        }
                    } catch (Exception e) {
                        HexieNeoForgeMod.LOGGER.warn("Invalid carriage UI page {}", entry.getKey(), e);
                    }
                });
        packPages = Collections.unmodifiableMap(loaded);
    }

    /** Resolves the effective {@link CarriageFlowCatalog.PageSpec} for {@code tabId} (pack overrides code). */
    public static @Nullable CarriageFlowCatalog.PageSpec page(@Nullable ResourceLocation tabId) {
        return tabId == null ? null : CarriageFlowCatalog.resolvePage(toBlockId(tabId), packPages);
    }

    /** Resolves the effective {@link CarriageFlowCatalog.PageSpec} for {@code tabId} (pack overrides code). */
    public static @Nullable CarriageFlowCatalog.PageSpec page(@Nullable BlockId tabId) {
        return CarriageFlowCatalog.resolvePage(tabId, packPages);
    }

    /** Returns all merged resource-pack and code-registered CarriageFlow page bindings. */
    public static Collection<CarriageFlowCatalog.PageSpec> allPages() {
        return CarriageFlowCatalog.mergePages(packPages).values();
    }

    /** Returns an immutable snapshot of resource-pack-loaded page bindings. */
    public static Map<BlockId, CarriageFlowCatalog.PageSpec> packPages() {
        return packPages;
    }

    /** Returns the ordered deduplicated union of all carriage IDs referenced across all active pages. */
    public static List<BlockId> allRequestedCarriageIds() {
        Set<BlockId> requested = new LinkedHashSet<>();
        for (CarriageFlowCatalog.PageSpec p : allPages()) {
            requested.addAll(p.carriageIds());
        }
        return List.copyOf(requested);
    }

    // =========================================================================
    // Model Catalog Loading (Delegating Validation to :core CarriageFlowCatalog)
    // =========================================================================

    /** Reloads {@code carriage_ui/pages/*.json} and loads every model referenced by active pages. */
    public static LoadedCatalog reloadAll(ResourceManager resources) {
        reloadPages(resources);
        return load(resources, allRequestedCarriageIds());
    }

    /** Convenience overload accepting Minecraft {@link ResourceLocation} carriage IDs. */
    public static LoadedCatalog loadByResourceLocations(
            ResourceManager resources, Collection<ResourceLocation> requested) {
        if (requested == null || requested.isEmpty()) {
            return LoadedCatalog.EMPTY;
        }
        List<BlockId> ids = new ArrayList<>(requested.size());
        for (ResourceLocation rl : requested) {
            if (rl != null) {
                ids.add(toBlockId(rl));
            }
        }
        return load(resources, ids);
    }

    /**
     * Loads and validates all requested carriage models from {@code resources}, returning
     * {@code :core}'s immutable {@link CarriageFlowCatalog.Catalog} paired with lightweight
     * {@code hexie:harmony_floppy} prototypes (1:1 parity with original {@code CarriageFlowAssets.load}).
     */
    public static LoadedCatalog load(ResourceManager resources, Collection<BlockId> requested) {
        Objects.requireNonNull(resources, "resources");
        Map<BlockId, BlockId> packDeclarations = new TreeMap<>(Comparator.comparing(BlockId::toString));
        List<String> errors = new ArrayList<>();

        var typeFiles = resources.listResources(CarriageFlowCatalog.TYPES_DIR, id -> id.getPath().endsWith(".json"));
        typeFiles.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)))
                .forEach(entry -> {
                    ResourceLocation id = entry.getKey();
                    try {
                        BlockId modelId = CarriageFlowCatalog.typeModelIdFromResourcePath(
                                id.getNamespace(), id.getPath());
                        BlockId assetsDir = CarriageFlowCatalog.parseTypeDeclarationJson(readUtf8(entry.getValue()));
                        packDeclarations.put(modelId, assetsDir);
                    } catch (Exception e) {
                        report(errors, id, e);
                    }
                });

        Map<BlockId, BlockId> declarations = CarriageFlowCatalog.mergeDeclarations(packDeclarations);
        List<CarriageFlowCatalog.ModelSpec> models = new ArrayList<>();
        Map<BlockId, ItemStack> schematics = new LinkedHashMap<>();

        if (requested != null) {
            for (BlockId id : requested) {
                if (id == null) {
                    continue;
                }
                BlockId directory = declarations.get(id);
                if (directory == null) {
                    if (CarriageFlowCatalog.customModel(id) == null) {
                        errors.add("Missing carriage declaration: " + id);
                        HexieNeoForgeMod.LOGGER.warn("Missing carriage declaration: {}", id);
                    }
                    continue;
                }
                try {
                    BlockId carriageJsonId = CarriageFlowCatalog.resolveChild(
                            directory, CarriageFlowCatalog.CARRIAGE_JSON);
                    String carriageJsonText = readUtf8(resources.getResourceOrThrow(toResourceLocation(carriageJsonId)));
                    CarriageFlowCatalog.ModelHeader header =
                            CarriageFlowCatalog.parseCarriageJson(carriageJsonText, directory);

                    validateTrack(header.track());

                    List<RawStructureCell> rawCells = new ArrayList<>();
                    Map<BlockPos, BlockState> stateMap = new HashMap<>();
                    int[] bounds = {0, 0, 0};
                    readStructureLayer(resources, toResourceLocation(header.exteriorRes()), true, rawCells, stateMap, bounds);
                    readStructureLayer(resources, toResourceLocation(header.interiorRes()), false, rawCells, stateMap, bounds);

                    StructureBlockGetter blockGetter = new StructureBlockGetter(stateMap, bounds[1]);
                    List<CarriageFlowCatalog.ModelCell> modelCells = new ArrayList<>(rawCells.size());
                    for (RawStructureCell raw : rawCells) {
                        modelCells.add(toModelCell(raw, blockGetter));
                    }

                    CarriageFlowCatalog.ModelSpec model = CarriageFlowCatalog.buildModel(
                            id, header, bounds[0], bounds[1], bounds[2], modelCells,
                            CarriageFlowPrefabBridge::blockExists);

                    Component modelTitle = title(model);
                    ItemStack schematic = readSchematic(resources, header, modelTitle, errors);
                    models.add(model);
                    if (!schematic.isEmpty()) {
                        schematics.put(id, schematic);
                    }
                } catch (Exception e) {
                    report(errors, toResourceLocation(id), e);
                }
            }
        }

        return new LoadedCatalog(new CarriageFlowCatalog.Catalog(models, errors), schematics);
    }

    // =========================================================================
    // MC <-> :core Adaptation Helpers (Track, Title, Variants, GeometryId)
    // =========================================================================

    /** Tests whether {@code state} is a vanilla rail or recognized/registered CarriageFlow track block. */
    public static boolean isTrack(@Nullable BlockState state) {
        if (state == null) {
            return false;
        }
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockId blockId = rl != null ? toBlockId(rl) : null;
        return CarriageFlowPrefabBridge.isTrackState(
                state, blockId, CarriageFlowPrefabBridge.extractBlockProperties(state));
    }

    /** Resolves a model's localized or literal Minecraft {@link Component} title. */
    public static Component title(CarriageFlowCatalog.ModelSpec model) {
        if (model == null) {
            return Component.empty();
        }
        if (model.hasTitleKey()) {
            return Component.translatable(model.titleKey());
        }
        return Component.literal(model.titleLiteral() != null ? model.titleLiteral() : "");
    }

    /** Resolves creative palette variant stacks for {@code cell} filtered by enabled feature flags. */
    public static List<ItemStack> variants(
            CarriageFlowCatalog.ModelSpec model, @Nullable CarriageFlowCatalog.ModelCell cell) {
        return cell == null ? List.of() : variants(model, cell.blockId());
    }

    /** Resolves creative palette variant stacks for {@code blockId} filtered by enabled feature flags. */
    public static List<ItemStack> variants(CarriageFlowCatalog.ModelSpec model, @Nullable BlockId blockId) {
        if (model == null || blockId == null) {
            return List.of();
        }
        Minecraft mc = Minecraft.getInstance();
        FeatureFlagSet enabledFeatures = (mc != null && mc.player != null && mc.player.connection != null)
                ? mc.player.connection.enabledFeatures()
                : null;
        List<ItemStack> result = new ArrayList<>();
        for (BlockId variantId : model.variantIds(blockId)) {
            ResourceLocation rl = toResourceLocation(variantId);
            if (!BuiltInRegistries.BLOCK.containsKey(rl)) {
                continue;
            }
            ItemStack stack = new ItemStack(BuiltInRegistries.BLOCK.get(rl));
            if (!stack.isEmpty() && (enabledFeatures == null || stack.isItemEnabled(enabledFeatures))) {
                result.add(stack);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Produces the exact canonical geometry key matched by {@code NeoForgeModelMeshCompiler}'s
     * pre-warmed blockstate cache ({@code "block:<id>"} or {@code "blockstate:<id>[k1=v1,...]"}).
     */
    public static String canonicalBlockStateGeometryId(ResourceLocation id, BlockState state) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(state, "state");
        var props = state.getProperties();
        if (props.isEmpty()) {
            return "block:" + id;
        }
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Property<?> p : props) {
            sorted.put(p.getName(), CarriageFlowPrefabBridge.propertyValueName(state, p));
        }
        StringBuilder sb = new StringBuilder("blockstate:").append(id).append('[');
        boolean first = true;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        sb.append(']');
        return sb.toString();
    }

    /** Convenience overload accepting a {@code :core} {@link BlockId}. */
    public static String canonicalBlockStateGeometryId(BlockId id, BlockState state) {
        return canonicalBlockStateGeometryId(toResourceLocation(id), state);
    }

    /** Converts a Minecraft {@link BlockState} + optional {@link CellPayload} into {@code :core} {@link BlockStateData}. */
    public static BlockStateData toBlockStateData(BlockState state, Optional<CellPayload> payload) {
        Objects.requireNonNull(state, "state");
        if (state.isAir()) {
            return BlockStateData.AIR;
        }
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockId id = toBlockId(rl);
        return new BlockStateData(
                id,
                CarriageFlowPrefabBridge.extractBlockProperties(state),
                payload == null ? Optional.empty() : payload);
    }

    public static BlockId toBlockId(ResourceLocation id) {
        Objects.requireNonNull(id, "id");
        return new BlockId(id.getNamespace(), id.getPath());
    }

    public static ResourceLocation toResourceLocation(BlockId id) {
        Objects.requireNonNull(id, "id");
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    // =========================================================================
    // Internal Structure & Cell Conversion Helpers
    // =========================================================================

    private record RawStructureCell(
            BlockPos pos,
            BlockId blockId,
            BlockState state,
            Map<String, String> blockProperties,
            @Nullable CompoundTag nbt,
            boolean shell
    ) {}

    private static void validateTrack(CarriageFlowCatalog.TrackSpec track) throws IOException {
        ResourceLocation trackRl = toResourceLocation(track.blockId());
        if (!BuiltInRegistries.BLOCK.containsKey(trackRl)) {
            // Recognized decorative/Create track IDs (e.g. hexie:create_standard_track) were already
            // validated by CarriageFlowCatalog.parseTrackSpec and resolve to DEFAULT_TRACK_GEOMETRY.
            return;
        }
        BlockState state = BuiltInRegistries.BLOCK.get(trackRl).defaultBlockState();
        if (!isTrack(state)) {
            throw new IOException("Registered track must be a track block: " + trackRl);
        }
        for (Map.Entry<String, String> entry : track.properties().entrySet()) {
            Property<?> property = state.getBlock().getStateDefinition().getProperty(entry.getKey());
            if (property == null) {
                throw new IOException("Unknown track property " + entry.getKey());
            }
            state = CarriageFlowPrefabBridge.withPropertyValue(state, property, entry.getValue());
        }
    }

    private static void readStructureLayer(
            ResourceManager resources,
            ResourceLocation id,
            boolean shell,
            List<RawStructureCell> outCells,
            Map<BlockPos, BlockState> stateMap,
            int[] bounds) throws IOException {
        CompoundTag root;
        try (InputStream stream = resources.getResourceOrThrow(id).open()) {
            root = NbtIo.readCompressed(stream, NbtAccounter.create(MAX_STRUCTURE_NBT_BYTES));
        }
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() != 3) {
            throw new IOException("Missing structure size: " + id);
        }
        int[] merged = CarriageFlowCatalog.mergeLayerBounds(bounds, size.getInt(0), size.getInt(1), size.getInt(2));
        System.arraycopy(merged, 0, bounds, 0, 3);

        List<CarriageFlowPrefabBridge.PaletteEntry> palette =
                CarriageFlowPrefabBridge.parseStructurePalette(root.getList("palette", Tag.TAG_COMPOUND));
        ListTag blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        if (blocks.size() + outCells.size() > CarriageFlowCatalog.MAX_CARRIAGE_BLOCKS) {
            throw new IOException("Carriage exceeds " + CarriageFlowCatalog.MAX_CARRIAGE_BLOCKS + " blocks");
        }
        for (Tag tag : blocks) {
            CompoundTag block = (CompoundTag) tag;
            int index = block.getInt("state");
            if (index < 0 || index >= palette.size()) {
                throw new IOException("Invalid palette index");
            }
            CarriageFlowPrefabBridge.PaletteEntry entry = palette.get(index);
            if (entry.skipped()) {
                continue;
            }
            ListTag posTag = block.getList("pos", Tag.TAG_INT);
            if (posTag.size() != 3) {
                throw new IOException("Invalid block position");
            }
            int x = posTag.getInt(0);
            int y = posTag.getInt(1);
            int z = posTag.getInt(2);
            if (x < 0 || x >= bounds[0] || y < 0 || y >= bounds[1] || z < 0 || z >= bounds[2]) {
                throw new IOException("Block outside declared bounds");
            }
            BlockPos pos = new BlockPos(x, y, z);
            CompoundTag beNbt = block.contains("nbt", Tag.TAG_COMPOUND) ? block.getCompound("nbt") : null;
            outCells.add(new RawStructureCell(pos, entry.blockId(), entry.state(), entry.properties(), beNbt, shell));
            stateMap.putIfAbsent(pos, entry.state());
        }
    }

    private static CarriageFlowCatalog.ModelCell toModelCell(
            RawStructureCell raw, StructureBlockGetter blockGetter) {
        Cell corePos = new Cell(raw.pos().getX(), raw.pos().getY(), raw.pos().getZ());
        String geometryId = canonicalBlockStateGeometryId(raw.blockId(), raw.state());

        Map<String, String> props = raw.blockProperties();
        String assemblyDir = extractAssemblyDirection(raw.nbt());
        if (assemblyDir != null) {
            // HANDOFF LOCK: Preserve optional "AssemblyDirection" for pk209p_bogey 180-deg orientation.
            Map<String, String> enriched = new LinkedHashMap<>(props);
            enriched.put(BOGEY_ASSEMBLY_DIRECTION_KEY, assemblyDir);
            props = enriched;
        }

        CellPayload payload = raw.nbt() != null
                ? BlockEntityPayloadCodec.fromCompoundTag(raw.blockId(), raw.nbt(), raw.state(), raw.pos()).orElse(null)
                : null;
        List<AABB> shapeBoxes = extractShapeBoxes(raw.state(), blockGetter, raw.pos());
        CarriageFlowCatalog.VehicleMarkingGeo markingGeo = extractMarkingGeo(raw.state());

        return new CarriageFlowCatalog.ModelCell(
                corePos,
                raw.blockId(),
                props,
                geometryId,
                payload,
                raw.shell(),
                shapeBoxes,
                markingGeo
        );
    }

    private static @Nullable String extractAssemblyDirection(@Nullable CompoundTag beNbt) {
        if (beNbt == null) {
            return null;
        }
        if (beNbt.contains(BogeyTuning.KEY_BOGEY_DATA, Tag.TAG_COMPOUND)) {
            CompoundTag bogeyData = beNbt.getCompound(BogeyTuning.KEY_BOGEY_DATA);
            if (bogeyData.contains(BOGEY_ASSEMBLY_DIRECTION_KEY, Tag.TAG_STRING)) {
                String dir = bogeyData.getString(BOGEY_ASSEMBLY_DIRECTION_KEY);
                if (!dir.isBlank()) {
                    return dir.trim();
                }
            }
        }
        if (beNbt.contains(BOGEY_ASSEMBLY_DIRECTION_KEY, Tag.TAG_STRING)) {
            String dir = beNbt.getString(BOGEY_ASSEMBLY_DIRECTION_KEY);
            if (!dir.isBlank()) {
                return dir.trim();
            }
        }
        return null;
    }

    private static List<AABB> extractShapeBoxes(BlockState state, BlockGetter getter, BlockPos pos) {
        VoxelShape shape;
        try {
            shape = state.getShape(getter, pos);
        } catch (RuntimeException ignored) {
            shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        }
        if (shape == null || shape.isEmpty()) {
            return List.of();
        }
        List<net.minecraft.world.phys.AABB> mcBoxes = shape.toAabbs();
        if (mcBoxes.isEmpty()) {
            return List.of();
        }
        List<AABB> out = new ArrayList<>(mcBoxes.size());
        for (net.minecraft.world.phys.AABB b : mcBoxes) {
            out.add(new AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        return List.copyOf(out);
    }

    private static @Nullable CarriageFlowCatalog.VehicleMarkingGeo extractMarkingGeo(BlockState state) {
        if (!(state.getBlock() instanceof VehicleMarkingSurface surface)) {
            return null;
        }
        net.minecraft.world.phys.AABB mcBounds = surface.markingBounds(state);
        AABB bounds = mcBounds != null
                ? new AABB(mcBounds.minX, mcBounds.minY, mcBounds.minZ, mcBounds.maxX, mcBounds.maxY, mcBounds.maxZ)
                : CarriageFlowCatalog.VehicleMarkingGeo.DEFAULT_BOUNDS;
        int slots = surface.markingSlots(state);
        double midY = (bounds.minY() + bounds.maxY()) * 0.5;
        double depth = surface.markingDepth(midY);
        double harmonyOffsetY = surface.harmonyMarkingOffsetY();
        Face facing = extractMarkingFacing(surface, state);
        return new CarriageFlowCatalog.VehicleMarkingGeo(bounds, slots, depth, harmonyOffsetY, facing);
    }

    private static Face extractMarkingFacing(VehicleMarkingSurface surface, BlockState state) {
        try {
            Direction dir = surface.markingFacing(state);
            if (dir != null && dir.getAxis().isHorizontal()) {
                return NeoForgeLevelBlockSpace.toFace(dir);
            }
        } catch (IllegalArgumentException ignored) {
            // Fall back cleanly if the block omits HORIZONTAL_FACING
        }
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        }
        return Face.NORTH;
    }

    private static ItemStack readSchematic(
            ResourceManager resources,
            CarriageFlowCatalog.ModelHeader header,
            Component title,
            List<String> errors) {
        if (header.prefabSchematicRes() == null) {
            return ItemStack.EMPTY;
        }
        try {
            ResourceLocation schematicRl = toResourceLocation(header.prefabSchematicRes());
            ResourceLocation iconRl = header.prefabIconRes() != null
                    ? toResourceLocation(header.prefabIconRes())
                    : null;
            if (iconRl != null) {
                resources.getResourceOrThrow(iconRl);
            }
            try (InputStream stream = resources.getResourceOrThrow(schematicRl).open()) {
                byte[] compressed = stream.readNBytes(CarriageFlowPrefabBridge.MAX_COMPRESSED_BYTES + 1);
                CarriageFlowPrefabBridge.validateCompressedSchematic(schematicRl, compressed);
            }
            return CarriageFlowPrefabBridge.createPrefabFloppy(schematicRl, iconRl, title);
        } catch (Exception e) {
            // An optional blueprint must not prevent the carriage itself from being browsed.
            report(errors, toResourceLocation(header.directory()), e);
            return ItemStack.EMPTY;
        }
    }

    private static String readUtf8(Resource resource) throws IOException {
        try (InputStream in = resource.open()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void report(List<String> errors, ResourceLocation id, Exception error) {
        errors.add(id + ": " + error.getMessage());
        HexieNeoForgeMod.LOGGER.warn("Could not load carriage {}", id, error);
    }

    /** Minimal read-only {@link BlockGetter} over parsed structure blocks for exact {@link VoxelShape} extraction. */
    private record StructureBlockGetter(Map<BlockPos, BlockState> blocks, int height) implements BlockGetter {
        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return Math.max(1, height);
        }

        @Override
        public int getMinBuildHeight() {
            return 0;
        }
    }
}
