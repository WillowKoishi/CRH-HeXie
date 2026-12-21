package willow.train.hexie.flow;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.signage.PreviewSignage;

/**
 * Pure-Java CarriageFlow catalog data model, {@link MiniJson} pack parser, structure validator,
 * and thread-safe runtime registry (replacing MC/Gson-coupled {@code CarriageFlowRegistry},
 * {@code CarriageFlowPages}, and {@code CarriageFlowAssets} domain logic).
 *
 * <p>All pack paths, bounds, gap checks, group/variant mappings, and track-block predicates match
 * legacy HeXie 1:1 while storing strong-typed Z0 {@link CellPayload} payloads and
 * real {@link VehicleMarkingGeo} exterior surface descriptors (zero raw SNBT or MC dependencies).
 */
public final class CarriageFlowCatalog {
    public static final int SUPPORTED_FORMAT = 1;
    public static final double DEFAULT_GAP = 0.5;
    public static final double MAX_GAP_ABS = 256.0;
    public static final double MIN_HALF_SPAN = 0.125;
    public static final int MIN_STRUCTURE_DIM = 1;
    public static final int MAX_STRUCTURE_DIM = 256;
    public static final int MAX_CARRIAGE_BLOCKS = 32768;

    public static final String PAGES_DIR = "carriage_ui/pages";
    public static final String TYPES_DIR = "carriage_ui/types";
    public static final String MODELS_DIR = "carriage_ui/models";
    public static final String CARRIAGE_JSON = "carriage.json";

    /** Decorative preview rail model resource used by the Create-free V3 CarriageFlow viewport. */
    public static final String DEFAULT_TRACK_GEOMETRY = "hexie:block/carriage_preview/standard_track";

    private static final Map<BlockId, BlockId> REGISTERED_DECLARATIONS = new LinkedHashMap<>();
    private static final Map<BlockId, PageSpec> REGISTERED_PAGES = new LinkedHashMap<>();
    private static final Map<BlockId, ModelSpec> REGISTERED_CUSTOM_MODELS = new LinkedHashMap<>();
    private static final List<Predicate<BlockStateData>> TRACK_PREDICATES = new ArrayList<>();

    private CarriageFlowCatalog() {}

    // =========================================================================
    // Locked Immutable Data Model Records
    // =========================================================================

    /** Resource-pack or registered creative-tab page binding ({@code carriage_ui/pages/*.json}). */
    public record PageSpec(
            BlockId tabId,
            List<BlockId> carriageIds,
            boolean defaultPreview,
            boolean switchable
    ) {
        public PageSpec {
            Objects.requireNonNull(tabId, "tabId");
            Objects.requireNonNull(carriageIds, "carriageIds");
            LinkedHashSet<BlockId> deduped = new LinkedHashSet<>();
            for (BlockId id : carriageIds) {
                deduped.add(Objects.requireNonNull(id, "carriageId"));
            }
            if (deduped.isEmpty()) {
                throw new IllegalArgumentException("Empty carriage UI model list");
            }
            carriageIds = List.copyOf(deduped);
        }
    }

    /** Parsed {@code "track"} block descriptor from {@code carriage.json}. */
    public record TrackSpec(
            BlockId blockId,
            Map<String, String> properties,
            String previewGeometryId
    ) {
        public TrackSpec {
            Objects.requireNonNull(blockId, "blockId");
            properties = copyOrderedStringMap(properties);
            previewGeometryId = (previewGeometryId == null || previewGeometryId.isBlank())
                    ? DEFAULT_TRACK_GEOMETRY
                    : previewGeometryId.trim();
        }
    }

    /** Parsed header metadata from one {@code carriage.json} descriptor prior to loading structures. */
    public record ModelHeader(
            BlockId directory,
            String titleKey,
            String titleLiteral,
            double frontGap,
            double rearGap,
            BlockId exteriorRes,
            BlockId interiorRes,
            TrackSpec track,
            Map<BlockId, List<BlockId>> groups,
            BlockId prefabSchematicRes,
            BlockId prefabIconRes
    ) {
        public ModelHeader {
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(exteriorRes, "exteriorRes");
            Objects.requireNonNull(interiorRes, "interiorRes");
            Objects.requireNonNull(track, "track");
            if ((titleKey == null || titleKey.isEmpty()) && titleLiteral == null) {
                throw new IllegalArgumentException("Carriage header requires title_key or title");
            }
            if (!Double.isFinite(frontGap) || Math.abs(frontGap) > MAX_GAP_ABS) {
                throw new IllegalArgumentException("Invalid front_gap: " + frontGap);
            }
            if (!Double.isFinite(rearGap) || Math.abs(rearGap) > MAX_GAP_ABS) {
                throw new IllegalArgumentException("Invalid rear_gap: " + rearGap);
            }
            groups = copyBlockIdListMap(groups);
        }

        public boolean hasTitleKey() {
            return titleKey != null && !titleKey.isEmpty();
        }
    }

    /**
     * Exact exterior vehicle-marking surface geometry captured at the MC adapter boundary from
     * {@code VehicleMarkingSurface} blocks, preserving real bounds, slot count, depth, Harmony
     * vertical offset, and horizontal facing.
     */
    public record VehicleMarkingGeo(
            AABB bounds,
            int slots,
            double depth,
            double harmonyOffsetY,
            Face facing
    ) implements PreviewSignage.PanelGeometry {
        public static final AABB DEFAULT_BOUNDS = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
        public static final double DEFAULT_DEPTH = 1.0 / 16.0;

        public VehicleMarkingGeo {
            bounds = bounds == null ? DEFAULT_BOUNDS : bounds;
            slots = Math.max(1, slots);
            depth = Double.isFinite(depth) ? depth : DEFAULT_DEPTH;
            harmonyOffsetY = Double.isFinite(harmonyOffsetY) ? harmonyOffsetY : 0.0;
            facing = normalizeHorizontal(facing);
        }
    }

    /** One resolved carriage preview cell with strong-typed payload, pick boxes, and optional marking geometry. */
    public record ModelCell(
            Cell pos,
            BlockId blockId,
            Map<String, String> properties,
            String geometryId,
            CellPayload payload,
            boolean shell,
            List<AABB> shapeBoxes,
            VehicleMarkingGeo markingGeo
    ) {
        public ModelCell {
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(blockId, "blockId");
            properties = copyOrderedStringMap(properties);
            geometryId = geometryId == null ? "" : geometryId.trim();
            shapeBoxes = shapeBoxes == null ? List.of() : List.copyOf(shapeBoxes);
        }

        /** Geometry resource ID used by API-6 emission, falling back to {@code blockId.toString()}. */
        public String effectiveGeometryId() {
            if (!geometryId.isEmpty()) {
                return geometryId;
            }
            return blockId.isAir() ? "" : blockId.toString();
        }
    }

    /** Complete validated carriage model ready for CarriageFlow preview, variant picking, and prefab export. */
    public record ModelSpec(
            BlockId id,
            String titleKey,
            String titleLiteral,
            double frontGap,
            double rearGap,
            int width,
            int height,
            int length,
            List<ModelCell> cells,
            Map<BlockId, List<BlockId>> assignments,
            Map<BlockId, List<BlockId>> groups,
            String trackGeometryId,
            BlockId prefabSchematicRes,
            BlockId prefabIconRes
    ) {
        public ModelSpec {
            Objects.requireNonNull(id, "id");
            if (!Double.isFinite(frontGap) || Math.abs(frontGap) > MAX_GAP_ABS) {
                throw new IllegalArgumentException("Invalid frontGap: " + frontGap);
            }
            if (!Double.isFinite(rearGap) || Math.abs(rearGap) > MAX_GAP_ABS) {
                throw new IllegalArgumentException("Invalid rearGap: " + rearGap);
            }
            if (width < 0 || height < 0 || length < 0) {
                throw new IllegalArgumentException("Negative carriage dimensions");
            }
            cells = cells == null ? List.of() : List.copyOf(cells);
            assignments = copyBlockIdListMap(assignments);
            groups = copyBlockIdListMap(groups);
            trackGeometryId = (trackGeometryId == null || trackGeometryId.isBlank())
                    ? DEFAULT_TRACK_GEOMETRY
                    : trackGeometryId.trim();
        }

        public boolean hasTitleKey() {
            return titleKey != null && !titleKey.isEmpty();
        }

        public CarriageFlowNavigationState.ModelDims dims() {
            return new CarriageFlowNavigationState.ModelDims(width, height, length);
        }

        /**
         * Resolves all creative palette variant block IDs for {@code block} by unioning all
         * declared {@link #groups()} containing {@code block}, matching {@code CarriageFlowAssets.Model.variantIds}.
         */
        public List<BlockId> variantIds(BlockId block) {
            if (block == null) {
                return List.of();
            }
            Set<BlockId> ids = new LinkedHashSet<>();
            for (BlockId group : assignments.getOrDefault(block, List.of())) {
                ids.addAll(groups.getOrDefault(group, List.of()));
            }
            if (ids.isEmpty()) {
                ids.add(block);
            }
            return List.copyOf(ids);
        }
    }

    /** Loaded catalog snapshot containing validated models plus non-fatal load diagnostics. */
    public record Catalog(List<ModelSpec> models, List<String> errors) {
        public Catalog {
            models = models == null ? List.of() : List.copyOf(models);
            errors = errors == null ? List.of() : List.copyOf(errors);
        }
    }

    // =========================================================================
    // Parse and validate the legacy CarriageFlow JSON format.
    // =========================================================================

    /**
     * Parses a {@code carriage_ui/pages/*.json} file via {@link MiniJson}, enforcing non-empty
     * deduplicated {@code carriages}, valid {@code default_mode} ({@code "preview"} or {@code "original"}),
     * and optional {@code allow_mode_switch} (default {@code true}).
     */
    public static PageSpec parsePageJson(String jsonText) throws IOException {
        MiniJson.Obj obj = MiniJson.parseObject(jsonText);
        BlockId tab = parseBlockId(requireString(obj, "tab"), "tab");

        MiniJson.Arr arr = obj.getArr("carriages");
        if (arr == null) {
            throw new IOException("Missing carriages array");
        }
        LinkedHashSet<BlockId> models = new LinkedHashSet<>();
        for (MiniJson.Value item : arr.items()) {
            if (!(item instanceof MiniJson.Str s)) {
                throw new IOException("Expected carriage ID string in carriages array");
            }
            models.add(parseBlockId(s.value(), "carriages"));
        }
        if (models.isEmpty()) {
            throw new IOException("Empty carriage UI model list");
        }

        String mode = "preview";
        if (obj.has("default_mode")) {
            mode = requireString(obj, "default_mode");
        }
        if (!"preview".equals(mode) && !"original".equals(mode)) {
            throw new IOException("Invalid default_mode " + mode);
        }

        boolean switchable = true;
        if (obj.has("allow_mode_switch")) {
            MiniJson.Value sw = obj.get("allow_mode_switch");
            if (!(sw instanceof MiniJson.Bool b)) {
                throw new IOException("Invalid allow_mode_switch");
            }
            switchable = b.value();
        }
        return new PageSpec(tab, List.copyOf(models), "preview".equals(mode), switchable);
    }

    /** Parses a {@code carriage_ui/types/*.json} declaration and returns its {@code "assets"} directory ID. */
    public static BlockId parseTypeDeclarationJson(String jsonText) throws IOException {
        MiniJson.Obj obj = MiniJson.parseObject(jsonText);
        return parseBlockId(requireString(obj, "assets"), "assets");
    }

    /**
     * Derives the canonical model {@link BlockId} from a resource path under {@code carriage_ui/types/*.json},
     * matching {@code CarriageFlowAssets.java:73-74}.
     */
    public static BlockId typeModelIdFromResourcePath(String namespace, String resourcePath) throws IOException {
        String prefix = TYPES_DIR + "/";
        if (namespace == null || resourcePath == null
                || !resourcePath.startsWith(prefix) || !resourcePath.endsWith(".json")
                || resourcePath.length() <= prefix.length() + 5) {
            throw new IOException("Invalid type declaration path: " + namespace + ":" + resourcePath);
        }
        String modelPath = resourcePath.substring(prefix.length(), resourcePath.length() - 5);
        try {
            return new BlockId(namespace, modelPath);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid carriage model ID: " + namespace + ":" + modelPath, e);
        }
    }

    /**
     * Parses a {@code carriage.json} model header via {@link MiniJson}, enforcing:
     * <ul>
     *   <li>{@code format == 1}</li>
     *   <li>finite {@code front_gap} / {@code rear_gap} within {@code [-256, 256]} (default {@code 0.5})</li>
     *   <li>strictly relative {@code exterior}, {@code interior}, optional {@code schematic} ({@code .nbt}),
     *       and optional {@code schematic_icon} ({@code .png}) paths (no leading {@code /}, {@code ..}, {@code :}, or {@code \})</li>
     *   <li>required {@code title_key} or {@code title}</li>
     *   <li>required {@code track} object referencing a valid track block</li>
     *   <li>optional {@code groups} block-variant map</li>
     * </ul>
     */
    public static ModelHeader parseCarriageJson(String jsonText, BlockId directory) throws IOException {
        if (directory == null) {
            throw new IOException("Missing carriage asset directory");
        }
        MiniJson.Obj obj = MiniJson.parseObject(jsonText);

        MiniJson.Value fmtVal = obj.get("format");
        if (!(fmtVal instanceof MiniJson.Num fmtNum)
                || fmtNum.value() != Math.rint(fmtNum.value())
                || (int) fmtNum.value() != SUPPORTED_FORMAT) {
            throw new IOException("Unsupported carriage format");
        }

        Map<BlockId, List<BlockId>> groups = new LinkedHashMap<>();
        if (obj.has("groups") && !obj.get("groups").isNull()) {
            MiniJson.Obj groupsObj = obj.getObj("groups");
            if (groupsObj == null) {
                throw new IOException("groups must be a JSON object");
            }
            for (Map.Entry<String, MiniJson.Value> entry : groupsObj.entries().entrySet()) {
                BlockId groupId = parseBlockId(entry.getKey(), "groups");
                if (!(entry.getValue() instanceof MiniJson.Arr memberArr)) {
                    throw new IOException("Group " + groupId + " must be a JSON array");
                }
                List<BlockId> members = new ArrayList<>(memberArr.size());
                for (MiniJson.Value v : memberArr.items()) {
                    if (!(v instanceof MiniJson.Str s)) {
                        throw new IOException("Expected block ID string in group " + groupId);
                    }
                    members.add(parseBlockId(s.value(), "groups." + groupId));
                }
                groups.put(groupId, List.copyOf(members));
            }
        }

        BlockId exteriorRes = resolveChild(directory, requireString(obj, "exterior"));
        BlockId interiorRes = resolveChild(directory, requireString(obj, "interior"));

        double frontGap = readGap(obj, "front_gap");
        double rearGap = readGap(obj, "rear_gap");

        String titleKey = null;
        String titleLiteral = null;
        if (obj.has("title_key") && !obj.get("title_key").isNull()) {
            titleKey = requireString(obj, "title_key");
            if (titleKey.isEmpty()) {
                throw new IOException("Empty title_key");
            }
        } else {
            titleLiteral = requireString(obj, "title");
        }

        TrackSpec track = parseTrackSpec(obj.get("track"));

        BlockId prefabSchematicRes = null;
        BlockId prefabIconRes = null;
        if (obj.has("schematic") && !obj.get("schematic").isNull()) {
            String schematicName = requireString(obj, "schematic");
            if (!schematicName.isBlank()) {
                if (!schematicName.endsWith(".nbt")) {
                    throw new IOException("Schematic must be a compressed .nbt file: " + schematicName);
                }
                prefabSchematicRes = resolveChild(directory, schematicName);
                if (obj.has("schematic_icon") && !obj.get("schematic_icon").isNull()) {
                    String iconName = requireString(obj, "schematic_icon");
                    if (!iconName.isBlank()) {
                        if (!iconName.endsWith(".png")) {
                            throw new IOException("Schematic icon must be a .png file: " + iconName);
                        }
                        prefabIconRes = resolveChild(directory, iconName);
                    }
                }
            }
        }

        return new ModelHeader(
                directory,
                titleKey,
                titleLiteral,
                frontGap,
                rearGap,
                exteriorRes,
                interiorRes,
                track,
                groups,
                prefabSchematicRes,
                prefabIconRes
        );
    }

    /** Resolves a strictly relative child asset path inside {@code directory}, rejecting traversal/absolute paths. */
    public static BlockId resolveChild(BlockId directory, String name) throws IOException {
        if (directory == null) {
            throw new IOException("Missing directory");
        }
        if (name == null || name.isBlank()
                || name.startsWith("/")
                || name.contains("..")
                || name.contains(":")
                || name.contains("\\")) {
            throw new IOException("Asset must be relative: " + name);
        }
        String basePath = directory.path();
        while (basePath.endsWith("/")) {
            basePath = basePath.substring(0, basePath.length() - 1);
        }
        String fullPath = basePath.isEmpty() ? name : (basePath + "/" + name);
        try {
            return new BlockId(directory.namespace(), fullPath);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid asset path: " + name, e);
        }
    }

    // =========================================================================
    // Track, Create-Optional & Structure Validation Helpers
    // =========================================================================

    /**
     * Recognizes track/rail block paths that should be filtered out of carriage structure blocks
     * and accepted in {@code carriage.json} {@code "track"} sections.
     */
    public static boolean isTrackBlockPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        String p = path.toLowerCase(Locale.ROOT);
        return p.equals("create_standard_track")
                || p.equals("create_ballastless_track")
                || p.equals("standard_track")
                || p.equals("ballastless_track")
                || p.equals("track")
                || p.startsWith("railx_")
                || p.equals("rail")
                || p.equals("powered_rail")
                || p.equals("detector_rail")
                || p.equals("activator_rail");
    }

    /** Returns {@code true} if {@code state} is a recognized built-in/vanilla track block or matches a registered track predicate. */
    public static boolean isTrackBlock(BlockStateData state) {
        return state != null && (isTrackBlockPath(state.blockId().path()) || isRegisteredTrack(state));
    }

    /** Returns {@code true} if {@code id} is a recognized built-in/vanilla track block or matches a registered track predicate. */
    public static boolean isTrackBlock(BlockId id) {
        return id != null && isTrackBlock(new BlockStateData(id));
    }

    /**
     * Optional Create fittings saved in bundled structures (e.g. {@code create:controls}) have no
     * block or item in a Create-free V3 registry and are skipped cleanly while preserving palette indices.
     */
    public static boolean isMissingCreateBlock(BlockId id, Predicate<BlockId> blockExists) {
        return id != null
                && "create".equals(id.namespace())
                && (blockExists == null || !blockExists.test(id));
    }

    /**
     * Validates and merges exterior/interior structure dimensions, enforcing {@code 1..256} and
     * exact layer bounding-box parity ({@code CarriageFlowAssets.java:210-215}).
     */
    public static int[] mergeLayerBounds(int[] currentBounds, int sx, int sy, int sz) throws IOException {
        int[] bounds = (currentBounds != null && currentBounds.length == 3)
                ? currentBounds.clone()
                : new int[]{0, 0, 0};
        int[] next = {sx, sy, sz};
        for (int i = 0; i < 3; i++) {
            if (next[i] < MIN_STRUCTURE_DIM || next[i] > MAX_STRUCTURE_DIM) {
                throw new IOException("Structure dimension outside 1..256");
            }
            if (bounds[i] != 0 && bounds[i] != next[i]) {
                throw new IOException("Layer sizes differ");
            }
            bounds[i] = next[i];
        }
        return bounds;
    }

    /**
     * Validates merged exterior+interior cells, gap overlap, and group memberships to construct a
     * canonical {@link ModelSpec} (1:1 parity with {@code CarriageFlowAssets.load}).
     *
     * @param blockExists optional predicate validating non-Create group block IDs (may be {@code null} in pure-core tests)
     */
    public static ModelSpec buildModel(
            BlockId id,
            ModelHeader header,
            int width,
            int height,
            int length,
            List<ModelCell> cells,
            Predicate<BlockId> blockExists
    ) throws IOException {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(header, "header");
        if (width < MIN_STRUCTURE_DIM || width > MAX_STRUCTURE_DIM
                || height < MIN_STRUCTURE_DIM || height > MAX_STRUCTURE_DIM
                || length < MIN_STRUCTURE_DIM || length > MAX_STRUCTURE_DIM) {
            throw new IOException("Structure dimension outside 1..256");
        }
        if (cells == null || cells.isEmpty()) {
            throw new IOException("Empty carriage");
        }
        if (cells.size() > MAX_CARRIAGE_BLOCKS) {
            throw new IOException("Carriage exceeds " + MAX_CARRIAGE_BLOCKS + " blocks");
        }

        Set<Cell> occupied = new HashSet<>(cells.size() * 2);
        for (ModelCell cell : cells) {
            if (cell == null) {
                throw new IOException("Null carriage cell");
            }
            Cell pos = cell.pos();
            if (pos.x() < 0 || pos.x() >= width
                    || pos.y() < 0 || pos.y() >= height
                    || pos.z() < 0 || pos.z() >= length) {
                throw new IOException("Block outside declared bounds: " + pos);
            }
            if (!occupied.add(pos)) {
                throw new IOException("Overlapping shell/interior at " + pos);
            }
        }

        if (header.frontGap() + length / 2.0 < MIN_HALF_SPAN
                || header.rearGap() + length / 2.0 < MIN_HALF_SPAN) {
            throw new IOException("Gap would overlap carriage centers");
        }

        Map<BlockId, List<BlockId>> assignments = new LinkedHashMap<>();
        Map<BlockId, List<BlockId>> filteredGroups = new LinkedHashMap<>();
        for (Map.Entry<BlockId, List<BlockId>> entry : header.groups().entrySet()) {
            BlockId groupId = entry.getKey();
            List<BlockId> members = new ArrayList<>(entry.getValue().size());
            for (BlockId block : entry.getValue()) {
                if (isMissingCreateBlock(block, blockExists)) {
                    continue;
                }
                if (blockExists != null && !blockExists.test(block)) {
                    throw new IOException("Unknown group block " + block);
                }
                members.add(block);
                assignments.computeIfAbsent(block, k -> new ArrayList<>()).add(groupId);
            }
            filteredGroups.put(groupId, List.copyOf(members));
        }

        Map<BlockId, List<BlockId>> immutableAssignments = new LinkedHashMap<>(assignments.size());
        for (Map.Entry<BlockId, List<BlockId>> e : assignments.entrySet()) {
            immutableAssignments.put(e.getKey(), List.copyOf(e.getValue()));
        }

        return new ModelSpec(
                id,
                header.titleKey(),
                header.titleLiteral(),
                header.frontGap(),
                header.rearGap(),
                width,
                height,
                length,
                cells,
                immutableAssignments,
                filteredGroups,
                header.track().previewGeometryId(),
                header.prefabSchematicRes(),
                header.prefabIconRes()
        );
    }

    // =========================================================================
    // Thread-Safe Static Registry (Replacing CarriageFlowRegistry & Pages)
    // =========================================================================

    /** Registers a code-declared carriage asset directory; resource packs in {@code carriage_ui/types/*.json} may override. */
    public static synchronized void register(BlockId modelId, BlockId assetDirectory) {
        Objects.requireNonNull(modelId, "modelId");
        Objects.requireNonNull(assetDirectory, "assetDirectory");
        if (REGISTERED_DECLARATIONS.putIfAbsent(modelId, assetDirectory) != null) {
            throw new IllegalArgumentException("Duplicate carriage model: " + modelId);
        }
    }

    /** Immutable snapshot of all code-registered carriage model -> asset directory declarations. */
    public static synchronized Map<BlockId, BlockId> entries() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(REGISTERED_DECLARATIONS));
    }

    /**
     * Merges code-registered declarations with resource-pack {@code carriage_ui/types/*.json}
     * declarations in deterministic key order (pack entries override code registrations).
     */
    public static synchronized Map<BlockId, BlockId> mergeDeclarations(Map<BlockId, BlockId> packDeclarations) {
        Map<BlockId, BlockId> merged = new TreeMap<>(Comparator.comparing(BlockId::toString));
        merged.putAll(REGISTERED_DECLARATIONS);
        if (packDeclarations != null) {
            for (Map.Entry<BlockId, BlockId> e : packDeclarations.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    merged.put(e.getKey(), e.getValue());
                }
            }
        }
        return Collections.unmodifiableMap(merged);
    }

    /** Registers an additional property-aware track-block predicate for addon track blocks. */
    public static synchronized void registerTrackStatePredicate(Predicate<BlockStateData> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        TRACK_PREDICATES.add(predicate);
    }

    /** Backward-compatible wrapper registering a {@link BlockId}-only track predicate. */
    public static synchronized void registerTrackPredicate(Predicate<BlockId> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        TRACK_PREDICATES.add(state -> predicate.test(state.blockId()));
    }

    /** Tests whether {@code state} matches any addon track predicate registered via {@link #registerTrackStatePredicate} or {@link #registerTrackPredicate}. */
    public static synchronized boolean isRegisteredTrack(BlockStateData state) {
        if (state == null) {
            return false;
        }
        for (Predicate<BlockStateData> predicate : TRACK_PREDICATES) {
            if (predicate.test(state)) {
                return true;
            }
        }
        return false;
    }

    /** Tests whether {@code id} matches any registered addon track predicate. */
    public static synchronized boolean isRegisteredTrack(BlockId id) {
        return id != null && isRegisteredTrack(new BlockStateData(id));
    }

    /** Registers a code-supplied CarriageFlow page binding for {@code page.tabId()}. */
    public static synchronized void registerPage(PageSpec page) {
        Objects.requireNonNull(page, "page");
        REGISTERED_PAGES.put(page.tabId(), page);
    }

    /** Immutable snapshot of all code-registered CarriageFlow page bindings. */
    public static synchronized Map<BlockId, PageSpec> registeredPages() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(REGISTERED_PAGES));
    }

    /**
     * Resolves the effective {@link PageSpec} for {@code tabId}: resource-pack pages take precedence
     * over code-registered pages, returning {@code null} if the tab has no CarriageFlow binding.
     */
    public static synchronized PageSpec resolvePage(BlockId tabId, Map<BlockId, PageSpec> packPages) {
        if (tabId == null) {
            return null;
        }
        if (packPages != null) {
            PageSpec packPage = packPages.get(tabId);
            if (packPage != null) {
                return packPage;
            }
        }
        return REGISTERED_PAGES.get(tabId);
    }

    /** Merges registered default pages with pack-loaded pages (pack entries take precedence). */
    public static synchronized Map<BlockId, PageSpec> mergePages(Map<BlockId, PageSpec> packPages) {
        Map<BlockId, PageSpec> merged = new LinkedHashMap<>(REGISTERED_PAGES);
        if (packPages != null) {
            for (Map.Entry<BlockId, PageSpec> e : packPages.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    merged.put(e.getKey(), e.getValue());
                }
            }
        }
        return Collections.unmodifiableMap(merged);
    }

    /** Registers a programmatic custom {@link ModelSpec} directly without requiring pack files. */
    public static synchronized void registerCustomModel(ModelSpec model) {
        Objects.requireNonNull(model, "model");
        REGISTERED_CUSTOM_MODELS.put(model.id(), model);
    }

    /** Looks up a programmatic custom {@link ModelSpec} by ID, or {@code null} if absent. */
    public static synchronized ModelSpec customModel(BlockId id) {
        return id == null ? null : REGISTERED_CUSTOM_MODELS.get(id);
    }

    /** Immutable snapshot of all registered programmatic custom models. */
    public static synchronized Map<BlockId, ModelSpec> customModels() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(REGISTERED_CUSTOM_MODELS));
    }

    /** Clears all static registrations (intended strictly for unit test isolation). */
    public static synchronized void clearRegisteredForTest() {
        REGISTERED_DECLARATIONS.clear();
        REGISTERED_PAGES.clear();
        REGISTERED_CUSTOM_MODELS.clear();
        TRACK_PREDICATES.clear();
    }

    // =========================================================================
    // Internal Parsing & Defensive Copy Helpers
    // =========================================================================

    private static TrackSpec parseTrackSpec(MiniJson.Value raw) throws IOException {
        if (!(raw instanceof MiniJson.Obj trackObj)) {
            throw new IOException("Missing registered track");
        }
        BlockId trackBlock = parseBlockId(requireString(trackObj, "block"), "track.block");
        Map<String, String> props = new LinkedHashMap<>();
        if (trackObj.has("properties") && !trackObj.get("properties").isNull()) {
            MiniJson.Obj propsObj = trackObj.getObj("properties");
            if (propsObj == null) {
                throw new IOException("track.properties must be a JSON object");
            }
            for (Map.Entry<String, MiniJson.Value> e : propsObj.entries().entrySet()) {
                MiniJson.Value v = e.getValue();
                if (v == null || v.isNull() || !v.isPrimitive()) {
                    throw new IOException("Invalid track property value for " + e.getKey());
                }
                props.put(e.getKey(), v.asString());
            }
        }
        BlockStateData trackState = new BlockStateData(trackBlock, props);
        if (!isTrackBlock(trackState)) {
            throw new IOException("Registered track must be a track block: " + trackBlock);
        }
        String previewGeom = resolveTrackPreviewGeometry(trackBlock);
        return new TrackSpec(trackBlock, props, previewGeom);
    }

    private static String resolveTrackPreviewGeometry(BlockId trackBlock) {
        if ("minecraft".equals(trackBlock.namespace()) && isVanillaRailPath(trackBlock.path())) {
            return trackBlock.toString();
        }
        return DEFAULT_TRACK_GEOMETRY;
    }

    private static boolean isVanillaRailPath(String path) {
        return "rail".equals(path)
                || "powered_rail".equals(path)
                || "detector_rail".equals(path)
                || "activator_rail".equals(path);
    }

    private static double readGap(MiniJson.Obj obj, String name) throws IOException {
        if (!obj.has(name) || obj.get(name).isNull()) {
            return DEFAULT_GAP;
        }
        MiniJson.Value v = obj.get(name);
        if (!(v instanceof MiniJson.Num num)) {
            throw new IOException("Invalid " + name);
        }
        double value = num.value();
        if (!Double.isFinite(value) || Math.abs(value) > MAX_GAP_ABS) {
            throw new IOException("Invalid " + name);
        }
        return value;
    }

    private static String requireString(MiniJson.Obj obj, String key) throws IOException {
        MiniJson.Value v = obj.get(key);
        if (!(v instanceof MiniJson.Str s)) {
            throw new IOException("Missing or non-string field: " + key);
        }
        return s.value();
    }

    private static BlockId parseBlockId(String raw, String field) throws IOException {
        if (raw == null || raw.isBlank()) {
            throw new IOException("Empty identifier in " + field);
        }
        try {
            return BlockId.parse(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid identifier in " + field + ": " + raw, e);
        }
    }

    private static Face normalizeHorizontal(Face face) {
        if (face == null || face == Face.UP || face == Face.DOWN) {
            return Face.NORTH;
        }
        return face;
    }

    private static Map<String, String> copyOrderedStringMap(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>(raw.size());
        for (Map.Entry<String, String> e : raw.entrySet()) {
            copy.put(Objects.requireNonNull(e.getKey(), "property key"),
                    Objects.requireNonNull(e.getValue(), "property value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<BlockId, List<BlockId>> copyBlockIdListMap(Map<BlockId, List<BlockId>> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<BlockId, List<BlockId>> copy = new LinkedHashMap<>(raw.size());
        for (Map.Entry<BlockId, List<BlockId>> e : raw.entrySet()) {
            BlockId k = Objects.requireNonNull(e.getKey(), "map key");
            List<BlockId> list = e.getValue();
            copy.put(k, list == null ? List.of() : List.copyOf(list));
        }
        return Collections.unmodifiableMap(copy);
    }
}
