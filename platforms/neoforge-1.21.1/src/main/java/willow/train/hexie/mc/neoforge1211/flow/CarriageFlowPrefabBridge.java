package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.flow.PrefabCarriageArchiveBuilder;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeBuilderRegistries;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeMediaItemCodec;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.coupler.CouplerRegistry;

/**
 * Dedicated-server-safe NeoForge 1.21.1 bridge converting whitelisted CarriageFlow prefab schematics
 * ({@code hexie:carriage_ui/*.nbt}) into lightweight {@code hexie:harmony_floppy} stacks and
 * materializing them into {@code .crh} v3 archives inside {@link ContentAssetStore}.
 *
 * <p><strong>Hard V3 Invariants:</strong>
 * <ul>
 *   <li>ZERO raw {@code .nbt} or {@code .crh} bytes ever touch item NBT (item carries only
 *       lightweight {@link #TAG_SCHEMATIC}/{@link #TAG_TITLE}/{@link #TAG_ICON} strings or a
 *       SHA-256 {@link StorageMediaRef});</li>
 *   <li>Strict resource whitelist ({@code namespace == "hexie"}, {@code startsWith("carriage_ui/")},
 *       {@code endsWith(".nbt")}, no {@code ".."}) loaded directly from classpath
 *       {@code /assets/<ns>/<path>} so dedicated servers work identically to integrated servers;</li>
 *   <li>ZERO client-only ({@code net.minecraft.client.*}) or Create/renderer imports.</li>
 * </ul>
 */
public final class CarriageFlowPrefabBridge {
    /** Exact compressed prefab byte limit matching original {@code PrefabSchematic.MAX_COMPRESSED_BYTES}. */
    public static final int MAX_COMPRESSED_BYTES = 512 * 1024;
    /** Exact decompressed NBT limit matching original {@code PrefabSchematic.MAX_NBT_BYTES}. */
    public static final long MAX_NBT_BYTES = 32L * 1024L * 1024L;

    public static final String TAG_SCHEMATIC = "HexiePrefabSchematic";
    public static final String TAG_ICON = "HexiePrefabSchematicIcon";
    public static final String TAG_TITLE = "HexiePrefabTitle";
    public static final String PREFAB_PATH_PREFIX = "carriage_ui/";

    private static final MapCodec<String> SCHEMATIC_CODEC = Codec.STRING.fieldOf(TAG_SCHEMATIC);
    private static final MapCodec<String> TITLE_CODEC = Codec.STRING.fieldOf(TAG_TITLE);
    private static final MapCodec<ResourceLocation> ICON_CODEC = ResourceLocation.CODEC.fieldOf(TAG_ICON);
    private static final AtomicBoolean WARNED_INVALID_DATA = new AtomicBoolean();

    private CarriageFlowPrefabBridge() {}

    // =========================================================================
    // Strict Prefab Resource Whitelist
    // =========================================================================

    /**
     * Validates that {@code resource} is a whitelisted bundled CarriageFlow prefab schematic:
     * {@code namespace == "hexie"}, path starts with {@code "carriage_ui/"}, ends with {@code ".nbt"},
     * and contains no {@code ".."} or backslash traversal.
     */
    public static boolean isWhitelistedPrefabResource(@Nullable ResourceLocation resource) {
        if (resource == null || !HexieCore.MOD_ID.equals(resource.getNamespace())) {
            return false;
        }
        String path = resource.getPath();
        return path.startsWith(PREFAB_PATH_PREFIX)
                && path.endsWith(".nbt")
                && !path.contains("..")
                && !path.contains("\\")
                && path.length() > PREFAB_PATH_PREFIX.length() + 4;
    }

    /** Parses {@code raw} as a {@link ResourceLocation} and returns it only if whitelisted. */
    public static @Nullable ResourceLocation parseWhitelistedPrefabResource(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(raw.trim());
        return isWhitelistedPrefabResource(parsed) ? parsed : null;
    }

    // =========================================================================
    // Lightweight Harmony Floppy Stack Creation & Inspection
    // =========================================================================

    /**
     * Creates a lightweight {@code hexie:harmony_floppy} stack referencing {@code schematicResource}
     * by whitelisted ID plus optional display title and custom icon — ZERO raw bytes in item NBT.
     */
    public static ItemStack createPrefabFloppy(
            ResourceLocation schematicResource,
            @Nullable ResourceLocation iconResource,
            @Nullable Component title) throws IOException {
        if (!isWhitelistedPrefabResource(schematicResource)) {
            throw new IOException("Prefab schematic outside whitelist: " + schematicResource);
        }
        if (iconResource != null) {
            String iconPath = iconResource.getPath();
            if (!iconPath.endsWith(".png") || iconPath.contains("..") || iconPath.contains("\\")) {
                throw new IOException("Schematic icon must be a relative .png resource: " + iconResource);
            }
        }

        ItemStack floppy = new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get());
        String plainTitle = "";
        if (title != null) {
            floppy.set(DataComponents.ITEM_NAME, title.copy());
            plainTitle = title.getString();
        }
        CompoundTag data = new CompoundTag();
        data.putString(TAG_SCHEMATIC, schematicResource.toString());
        if (!plainTitle.isEmpty()) {
            data.putString(TAG_TITLE, plainTitle);
        }
        if (iconResource != null) {
            data.putString(TAG_ICON, iconResource.toString());
        }
        floppy.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return floppy;
    }

    /** Updates the custom schematic icon resource ID on {@code stack} (or removes it if {@code null}). */
    public static void setIcon(ItemStack stack, @Nullable ResourceLocation icon) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> {
            if (icon == null) {
                data.remove(TAG_ICON);
            } else {
                data.putString(TAG_ICON, icon.toString());
            }
        });
    }

    /** Zero-copy decode of {@link #TAG_ICON} from {@code stack}'s {@link DataComponents#CUSTOM_DATA}. */
    public static @Nullable ResourceLocation icon(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : data.read(ICON_CODEC).result().orElse(null);
    }

    /** Returns {@code true} if {@code stack} references a valid whitelisted CarriageFlow prefab schematic. */
    public static boolean hasPrefabSchematic(@Nullable ItemStack stack) {
        return prefabSchematicId(stack) != null;
    }

    /**
     * Reads and whitelist-validates {@link #TAG_SCHEMATIC} from {@code stack} without copying the tag.
     * Returns {@code null} if absent or rejected by {@link #isWhitelistedPrefabResource}.
     */
    public static @Nullable ResourceLocation prefabSchematicId(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        String raw = data.read(SCHEMATIC_CODEC).result().orElse(null);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        ResourceLocation valid = parseWhitelistedPrefabResource(raw);
        if (valid == null && WARNED_INVALID_DATA.compareAndSet(false, true)) {
            HexieNeoForgeMod.LOGGER.warn(
                    "Rejected non-whitelisted prefab schematic '{}'; further invalid-data warnings are suppressed",
                    raw);
        }
        return valid;
    }

    /** Returns the prefab display title stored in {@link #TAG_TITLE} (falling back to {@link DataComponents#ITEM_NAME}). */
    public static String prefabTitle(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            String title = data.read(TITLE_CODEC).result().orElse("");
            if (!title.isBlank()) {
                return title;
            }
        }
        Component itemName = stack.get(DataComponents.ITEM_NAME);
        return itemName != null ? itemName.getString() : "";
    }

    // =========================================================================
    // Dedicated-Server-Safe Classpath Loading & .crh v3 Archive Materialization
    // =========================================================================

    /**
     * Validates compressed prefab schematic bytes (size within {@code 1..512 KiB}, valid gzipped NBT,
     * valid 3D {@code size} within {@code 1..256}) and returns the parsed root {@link CompoundTag}.
     */
    public static CompoundTag validateCompressedSchematic(ResourceLocation resource, byte[] compressed) throws IOException {
        if (!isWhitelistedPrefabResource(resource)) {
            throw new IOException("Prefab schematic outside whitelist: " + resource);
        }
        CompoundTag root = readStructureNbt(compressed);
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() != 3
                || size.getInt(0) < CarriageFlowCatalog.MIN_STRUCTURE_DIM
                || size.getInt(0) > CarriageFlowCatalog.MAX_STRUCTURE_DIM
                || size.getInt(1) < CarriageFlowCatalog.MIN_STRUCTURE_DIM
                || size.getInt(1) > CarriageFlowCatalog.MAX_STRUCTURE_DIM
                || size.getInt(2) < CarriageFlowCatalog.MIN_STRUCTURE_DIM
                || size.getInt(2) > CarriageFlowCatalog.MAX_STRUCTURE_DIM) {
            throw new IOException("Prefab schematic has no valid structure size: " + resource);
        }
        return root;
    }

    /**
     * Reads compressed prefab {@code .nbt} bytes directly from classpath {@code /assets/<ns>/<path>},
     * safe on both dedicated servers and integrated clients.
     */
    public static byte[] readBundledPrefabBytes(ResourceLocation schematicResource) throws IOException {
        if (!isWhitelistedPrefabResource(schematicResource)) {
            throw new IOException("Prefab schematic outside whitelist: " + schematicResource);
        }
        String cpPath = "/assets/" + schematicResource.getNamespace() + "/" + schematicResource.getPath();
        try (InputStream stream = openClasspathAsset(cpPath)) {
            if (stream == null) {
                throw new IOException("Bundled prefab schematic not found on classpath: " + cpPath);
            }
            byte[] compressed = stream.readNBytes(MAX_COMPRESSED_BYTES + 1);
            if (compressed.length == 0 || compressed.length > MAX_COMPRESSED_BYTES) {
                throw new IOException("Prefab schematic compressed size must be between 1 and "
                        + MAX_COMPRESSED_BYTES + " bytes");
            }
            return compressed;
        }
    }

    /** Decompresses a gzipped Minecraft structure {@code .nbt} byte array under {@link #MAX_NBT_BYTES}. */
    public static CompoundTag readStructureNbt(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length == 0 || compressed.length > MAX_COMPRESSED_BYTES) {
            throw new IOException("Prefab schematic compressed size must be between 1 and "
                    + MAX_COMPRESSED_BYTES + " bytes");
        }
        try (ByteArrayInputStream input = new ByteArrayInputStream(compressed)) {
            return NbtIo.readCompressed(input, NbtAccounter.create(MAX_NBT_BYTES));
        } catch (RuntimeException exception) {
            throw new IOException("Invalid prefab schematic NBT", exception);
        }
    }

    /**
     * Parses a Minecraft structure template {@link CompoundTag} into normalized {@code :core}
     * {@link BlockStateData} cells with strong-typed {@link CellPayload}s decoded via
     * {@link BlockEntityPayloadCodec} (skipping air, missing {@code create:*} fittings, and track blocks).
     */
    public static Map<Cell, BlockStateData> parseStructureCells(
            CompoundTag root, @Nullable ResourceLocation sourceId) throws IOException {
        Objects.requireNonNull(root, "root");
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() != 3) {
            throw new IOException("Missing structure size: " + sourceId);
        }
        int sx = size.getInt(0);
        int sy = size.getInt(1);
        int sz = size.getInt(2);
        if (sx < CarriageFlowCatalog.MIN_STRUCTURE_DIM || sx > CarriageFlowCatalog.MAX_STRUCTURE_DIM
                || sy < CarriageFlowCatalog.MIN_STRUCTURE_DIM || sy > CarriageFlowCatalog.MAX_STRUCTURE_DIM
                || sz < CarriageFlowCatalog.MIN_STRUCTURE_DIM || sz > CarriageFlowCatalog.MAX_STRUCTURE_DIM) {
            throw new IOException("Structure dimension outside 1..256: " + sourceId);
        }

        List<PaletteEntry> palette = parseStructurePalette(root.getList("palette", Tag.TAG_COMPOUND));
        ListTag blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        if (blocks.size() > CarriageFlowCatalog.MAX_CARRIAGE_BLOCKS) {
            throw new IOException("Carriage exceeds " + CarriageFlowCatalog.MAX_CARRIAGE_BLOCKS + " blocks");
        }

        Map<Cell, BlockStateData> cells = new LinkedHashMap<>(blocks.size());
        for (Tag tag : blocks) {
            CompoundTag block = (CompoundTag) tag;
            int index = block.getInt("state");
            if (index < 0 || index >= palette.size()) {
                throw new IOException("Invalid palette index");
            }
            PaletteEntry entry = palette.get(index);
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
            if (x < 0 || x >= sx || y < 0 || y >= sy || z < 0 || z >= sz) {
                throw new IOException("Block outside declared bounds");
            }
            BlockPos blockPos = new BlockPos(x, y, z);
            CompoundTag beNbt = block.contains("nbt", Tag.TAG_COMPOUND) ? block.getCompound("nbt") : null;
            Optional<CellPayload> payload = beNbt != null
                    ? BlockEntityPayloadCodec.fromCompoundTag(entry.blockId(), beNbt, entry.state(), blockPos)
                    : Optional.empty();
            cells.put(new Cell(x, y, z), new BlockStateData(entry.blockId(), entry.properties(), payload));
        }
        if (cells.isEmpty()) {
            throw new IOException("Empty prefab schematic: " + sourceId);
        }
        return cells;
    }

    /**
     * Loads a whitelisted bundled prefab {@code .nbt} from classpath {@code /assets/<ns>/<path>},
     * builds its canonical {@code .crh} v3 archive via {@link PrefabCarriageArchiveBuilder}, stores
     * and retains it in {@code assetStore}, and returns the lightweight {@link PrefabCarriageArchiveBuilder.BuiltPrefab}.
     */
    public static PrefabCarriageArchiveBuilder.BuiltPrefab buildPrefabArchive(
            ResourceLocation schematicResource,
            @Nullable String title,
            ContentAssetStore assetStore,
            BogeyRegistry bogeys,
            CouplerRegistry couplers) throws IOException {
        Objects.requireNonNull(assetStore, "assetStore");
        byte[] compressed = readBundledPrefabBytes(schematicResource);
        CompoundTag root = validateCompressedSchematic(schematicResource, compressed);
        Map<Cell, BlockStateData> cells = parseStructureCells(root, schematicResource);
        String effectiveTitle = (title != null && !title.isBlank()) ? title.trim() : fallbackTitle(schematicResource);
        return PrefabCarriageArchiveBuilder.buildAndStore(
                effectiveTitle, cells, BogeyTuning.ORIGINAL_HEIGHT, assetStore, bogeys, couplers);
    }

    /** Convenience overload delegating to {@link HexieCore#bogeys()} and {@link HexieCore#couplers()}. */
    public static PrefabCarriageArchiveBuilder.BuiltPrefab buildPrefabArchive(
            ResourceLocation schematicResource,
            @Nullable String title,
            ContentAssetStore assetStore) throws IOException {
        return buildPrefabArchive(schematicResource, title, assetStore, HexieCore.bogeys(), HexieCore.couplers());
    }

    /**
     * Resolves a lightweight {@link StorageMediaRef} for {@code stack}:
     * <ol>
     *   <li>If {@code stack} already carries a loaded {@code HexieMediaRef}, returns it directly;</li>
     *   <li>Else if {@code stack} carries a whitelisted {@link #TAG_SCHEMATIC}, builds and persists
     *       the {@code .crh} v3 archive in {@code assetStore} and returns its {@link StorageMediaRef};</li>
     *   <li>Otherwise returns {@link Optional#empty()}.</li>
     * </ol>
     */
    public static Optional<StorageMediaRef> resolveMediaRef(
            @Nullable ItemStack stack,
            ContentAssetStore assetStore,
            BogeyRegistry bogeys,
            CouplerRegistry couplers) throws IOException {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        StorageMediaRef existing = NeoForgeMediaItemCodec.read(stack, StorageMediaRef.MediaKind.FLOPPY);
        if (existing.isLoaded()) {
            return Optional.of(existing);
        }
        ResourceLocation schematicId = prefabSchematicId(stack);
        if (schematicId == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(assetStore, "assetStore");
        PrefabCarriageArchiveBuilder.BuiltPrefab built = buildPrefabArchive(
                schematicId, prefabTitle(stack), assetStore, bogeys, couplers);
        return Optional.of(built.mediaRef());
    }

    /** Phase-2 spec alias for {@link #resolveMediaRef(ItemStack, ContentAssetStore, BogeyRegistry, CouplerRegistry)}. */
    public static Optional<StorageMediaRef> resolveIfPrefab(
            @Nullable ItemStack stack,
            ContentAssetStore assetStore,
            BogeyRegistry bogeys,
            CouplerRegistry couplers) throws IOException {
        return resolveMediaRef(stack, assetStore, bogeys, couplers);
    }

    /** Convenience overload delegating to {@link HexieCore#bogeys()} and {@link HexieCore#couplers()}. */
    public static Optional<StorageMediaRef> resolveMediaRef(
            @Nullable ItemStack stack, ContentAssetStore assetStore) throws IOException {
        return resolveMediaRef(stack, assetStore, HexieCore.bogeys(), HexieCore.couplers());
    }

    /**
     * Server-side convenience overload resolving {@code stack} against the active world
     * {@link NeoForgeHexieServerState#assetStore()}.
     */
    public static Optional<StorageMediaRef> resolveMediaRef(@Nullable ItemStack stack) throws IOException {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        StorageMediaRef existing = NeoForgeMediaItemCodec.read(stack, StorageMediaRef.MediaKind.FLOPPY);
        if (existing.isLoaded()) {
            return Optional.of(existing);
        }
        if (prefabSchematicId(stack) == null) {
            return Optional.empty();
        }
        ContentAssetStore store = NeoForgeHexieServerState.assetStore()
                .orElseThrow(() -> new IOException("World ContentAssetStore is unavailable"));
        return resolveMediaRef(stack, store, HexieCore.bogeys(), HexieCore.couplers());
    }

    /**
     * Resolves {@code stack}'s prefab schematic into {@code assetStore} and writes ONLY the
     * lightweight {@link StorageMediaRef} ({@code HexieMediaRef}) onto {@code stack} (preserving
     * {@link #TAG_ICON} and never writing raw {@code .crh} bytes into item NBT).
     */
    public static Optional<StorageMediaRef> materializeIntoStack(
            @Nullable ItemStack stack, ContentAssetStore assetStore) throws IOException {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        boolean wasEmpty = NeoForgeMediaItemCodec.read(stack, StorageMediaRef.MediaKind.FLOPPY).isEmpty();
        Optional<StorageMediaRef> resolved = resolveMediaRef(stack, assetStore);
        if (wasEmpty && resolved.isPresent()) {
            NeoForgeMediaItemCodec.write(stack, resolved.get());
        }
        return resolved;
    }

    // =========================================================================
    // Shared Dedicated-Server-Safe Structure Palette & BlockState Helpers
    // =========================================================================

    record PaletteEntry(
            @Nullable BlockId blockId,
            @Nullable BlockState state,
            Map<String, String> properties) {
        static final PaletteEntry SKIPPED = new PaletteEntry(null, null, Map.of());

        boolean skipped() {
            return state == null || blockId == null;
        }
    }

    static List<PaletteEntry> parseStructurePalette(ListTag paletteTag) throws IOException {
        List<PaletteEntry> palette = new ArrayList<>(paletteTag.size());
        for (Tag tag : paletteTag) {
            CompoundTag entry = (CompoundTag) tag;
            String rawName = entry.getString("Name");
            ResourceLocation blockRl;
            try {
                blockRl = ResourceLocation.parse(rawName);
            } catch (RuntimeException e) {
                throw new IOException("Invalid structure block ID: " + rawName, e);
            }
            BlockId blockId = new BlockId(blockRl.getNamespace(), blockRl.getPath());
            if (CarriageFlowCatalog.isMissingCreateBlock(blockId, CarriageFlowPrefabBridge::blockExists)) {
                // Keep palette indices of every subsequent block intact when optional Create fittings are absent.
                palette.add(PaletteEntry.SKIPPED);
                continue;
            }
            if (!BuiltInRegistries.BLOCK.containsKey(blockRl)) {
                // Bundled Create-era track placeholders (e.g. hexie:create_standard_track) are skipped cleanly.
                if (CarriageFlowCatalog.isTrackBlock(blockId)) {
                    palette.add(PaletteEntry.SKIPPED);
                    continue;
                }
                throw new IOException("Unknown structure block " + blockRl);
            }
            BlockState state = BuiltInRegistries.BLOCK.get(blockRl).defaultBlockState();
            CompoundTag propsTag = entry.getCompound("Properties");
            for (String propName : propsTag.getAllKeys()) {
                Property<?> property = state.getBlock().getStateDefinition().getProperty(propName);
                if (property == null) {
                    throw new IOException("Unknown property " + blockRl + "/" + propName);
                }
                state = withPropertyValue(state, property, propsTag.getString(propName));
            }
            Map<String, String> propMap = extractBlockProperties(state);
            if (state.isAir() || isTrackState(state, blockId, propMap)) {
                palette.add(PaletteEntry.SKIPPED);
            } else {
                palette.add(new PaletteEntry(blockId, state, propMap));
            }
        }
        return palette;
    }

    static boolean isTrackState(@Nullable BlockState state, @Nullable BlockId blockId, Map<String, String> properties) {
        if (state != null && state.getBlock() instanceof BaseRailBlock) {
            return true;
        }
        if (blockId == null) {
            return false;
        }
        return CarriageFlowCatalog.isTrackBlock(new BlockStateData(blockId, properties));
    }

    static boolean blockExists(BlockId id) {
        if (id == null) {
            return false;
        }
        ResourceLocation rl = ResourceLocation.tryBuild(id.namespace(), id.path());
        return rl != null && BuiltInRegistries.BLOCK.containsKey(rl);
    }

    static Map<String, String> extractBlockProperties(BlockState state) {
        var props = state.getProperties();
        if (props.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>(props.size());
        for (Property<?> prop : props) {
            map.put(prop.getName(), propertyValueName(state, prop));
        }
        return Map.copyOf(map);
    }

    static <T extends Comparable<T>> String propertyValueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }

    static <T extends Comparable<T>> BlockState withPropertyValue(
            BlockState state, Property<T> property, String value) throws IOException {
        T parsed = property.getValue(value)
                .orElseThrow(() -> new IOException("Invalid property value: " + property.getName() + "=" + value));
        return state.setValue(property, parsed);
    }

    private static @Nullable InputStream openClasspathAsset(String classpathPath) {
        InputStream in = CarriageFlowPrefabBridge.class.getResourceAsStream(classpathPath);
        if (in != null) {
            return in;
        }
        String relative = classpathPath.startsWith("/") ? classpathPath.substring(1) : classpathPath;
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null) {
            in = ctx.getResourceAsStream(relative);
            if (in != null) {
                return in;
            }
        }
        return ClassLoader.getSystemResourceAsStream(relative);
    }

    private static String fallbackTitle(ResourceLocation resource) {
        String path = resource.getPath();
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        if (name.endsWith(".nbt")) {
            name = name.substring(0, name.length() - 4);
        }
        return name;
    }
}
