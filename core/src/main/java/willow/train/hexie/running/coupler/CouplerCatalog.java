package willow.train.hexie.running.coupler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.running.coupler.CouplerGeometryData.Axis;

/**
 * Pure-Java {@link MiniJson} hot-reloadable datapack coupler registry replacing MC-coupled
 * {@code CouplerDataRegistry}.
 * <ul>
 *     <li>Supports schema 1 ({@code pivot}) and schema 2 ({@code axis}) datapack coupler definitions.</li>
 *     <li>Atomically parses, validates, and publishes snapshots off the active table so invalid reloads
 *     never corrupt live definitions.</li>
 *     <li>Maintains a clean separation between server/local datapack definitions ({@link #reload})
 *     and client synced overlays ({@link #installSyncedJson} / {@link #clearSyncedOverlay}).</li>
 *     <li>Canonicalizes the legacy read-only alias {@code "railways:knuckle"} to V3's canonical
 *     {@code "hexie:knuckle"} model ID.</li>
 *     <li>Produces deterministic compact {@link #synchronizedJson()} for {@code OnDatapackSyncEvent}.</li>
 * </ul>
 */
public final class CouplerCatalog {
    public static final String CANONICAL_KNUCKLE_MODEL = "hexie:knuckle";
    public static final String LEGACY_KNUCKLE_MODEL = "railways:knuckle";

    private static final CouplerCatalog INSTANCE = new CouplerCatalog();

    private volatile Snapshot localSnapshot = Snapshot.EMPTY;
    private volatile Snapshot syncedOverlay = null;
    private volatile Predicate<String> defaultModLoaded = mod -> true;

    /** Foreign headstocks own their block entity data. Edit only the adapter key in the platform codec. */
    public interface AdapterCodec {
        CouplerCellData.AdapterRecord read(OpaqueNbtFallback payload);
        OpaqueNbtFallback write(OpaqueNbtFallback payload, CouplerCellData.AdapterRecord adapter);
    }

    private volatile AdapterCodec adapterCodec;

    public void setAdapterCodec(AdapterCodec codec) {
        adapterCodec = codec;
    }

    public CouplerCellData.AdapterRecord adapter(BlockStateData state) {
        var payload = state.payload().orElse(null);
        if (payload instanceof CouplerCellData nativeData) return nativeData.adapter().orElse(null);
        var codec = adapterCodec;
        return codec != null && payload instanceof OpaqueNbtFallback foreign && find(state).isPresent()
                ? codec.read(foreign) : null;
    }

    /** The same reversible stack rules apply to archived, native and add-on blocks. */
    public CouplerAdapter resolveMountedAdapter(
            BlockStateData couplerState,
            String baseModel,
            CouplerRegistry couplerRegistry) {
        if (couplerState == null || couplerState.isAir()) {
            return null;
        }
        var rec = adapter(couplerState);
        if (rec == null) return null;
        List<CouplerCellData.AdapterRecord> items = rec.items();
        List<CouplerAdapter> layers = new ArrayList<>(items.size());
        String exposed = CouplerAdapter.canonicalizeModel(baseModel);
        for (CouplerCellData.AdapterRecord item : items) {
            CouplerAdapter layer = null;
            if (couplerRegistry != null) {
                CouplerAdapter registered = couplerRegistry.findAdapter(item.itemId()).orElse(null);
                if (registered != null && registered.otherModel(exposed) != null) {
                    layer = registered;
                }
            }
            if (layer == null) {
                CouplerAdapter fromPayload = new CouplerAdapter(
                        item.itemId(), item.firstModel(), item.secondModel(), item.thickness(), item.offset());
                if (fromPayload.otherModel(exposed) != null) {
                    layer = fromPayload;
                }
            }
            if (layer == null) {
                return null;
            }
            exposed = layer.otherModel(exposed);
            layers.add(layer);
        }
        return CouplerAdapter.stack(baseModel, layers);
    }

    /** Keep the block's own payload intact when synchronizing the runtime stack. */
    public BlockStateData withMountedAdapter(BlockStateData state, String baseModel, CouplerAdapter mounted) {
        if (state.isAir()) return state;
        var next = toAdapterRecord(baseModel, mounted);
        if (Objects.equals(adapter(state), next)) return state;
        if (state.payload().isEmpty()) return state.withPayload(CouplerCellData.EMPTY.withAdapter(next));
        return withAdapter(state, next);
    }

    private static CouplerCellData.AdapterRecord toAdapterRecord(String baseModel, CouplerAdapter adapter) {
        if (adapter == null) return null;
        List<CouplerAdapter> items = adapter.items();
        List<CouplerCellData.AdapterRecord> converted = new ArrayList<>(items.size());
        for (CouplerAdapter item : items) {
            converted.add(new CouplerCellData.AdapterRecord(
                    item.itemId(), item.firstModel(), item.secondModel(), item.thickness(), item.offset()));
        }
        return CouplerCellData.AdapterRecord.stack(baseModel, converted);
    }

    public BlockStateData withAdapter(BlockStateData state, CouplerCellData.AdapterRecord next) {
        var payload = state.payload().orElse(null);
        if (payload instanceof CouplerCellData nativeData) return state.withPayload(nativeData.withAdapter(next));
        var codec = adapterCodec;
        if (payload instanceof OpaqueNbtFallback foreign && codec != null && find(state).isPresent()) {
            return state.withPayload(codec.write(foreign, next));
        }
        return state;
    }

    /** Block-state matcher parsed from a datapack entry's {@code "block"} object. */
    public record BlockSelector(BlockId blockId, Map<String, String> properties) {
        public BlockSelector {
            Objects.requireNonNull(blockId, "blockId");
            properties = copySortedMap(properties);
        }

        public boolean matches(BlockStateData state) {
            if (state == null || !blockId.equals(state.blockId())) return false;
            Map<String, String> stateProps = state.properties();
            for (Map.Entry<String, String> cond : properties.entrySet()) {
                if (!cond.getValue().equals(stateProps.get(cond.getKey()))) {
                    return false;
                }
            }
            return true;
        }

        /** Two selectors on the same block overlap iff no shared property key constrains different values. */
        public boolean overlaps(BlockSelector other) {
            if (other == null || !blockId.equals(other.blockId)) return false;
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                String otherVal = other.properties.get(entry.getKey());
                if (otherVal != null && !entry.getValue().equals(otherVal)) {
                    return false;
                }
            }
            return true;
        }
    }

    /** Facing rule parsed from a datapack entry's {@code "facing"} object (XOR {@code property} vs {@code value}). */
    public record FacingSpec(String property, Face fixedValue, boolean opposite) {
        public FacingSpec {
            if ((property == null) == (fixedValue == null)) {
                throw new IllegalArgumentException("Specify one facing property or value");
            }
            if (property != null && property.isEmpty()) {
                throw new IllegalArgumentException("Facing property name must not be empty");
            }
            if (fixedValue != null && !isHorizontal(fixedValue)) {
                throw new IllegalArgumentException("Expected horizontal facing");
            }
        }

        public Face resolve(BlockStateData state) {
            Face dir;
            if (fixedValue != null) {
                dir = fixedValue;
            } else {
                Objects.requireNonNull(state, "state");
                String raw = state.properties().get(property);
                if (raw == null) {
                    throw new IllegalArgumentException("Unknown property " + property);
                }
                dir = parseHorizontalFace(raw);
            }
            return opposite ? dir.opposite() : dir;
        }
    }

    /** Stationary or moving render-part descriptor ({@code block: "self"} or explicit block ID + property overrides). */
    public record RenderPartSpec(BlockId blockId, boolean selfBlock, Map<String, String> properties) {
        public RenderPartSpec {
            if (selfBlock) {
                if (blockId != null) {
                    throw new IllegalArgumentException("selfBlock render part must have null blockId");
                }
            } else {
                Objects.requireNonNull(blockId, "blockId");
            }
            properties = copySortedMap(properties);
        }

        public BlockStateData resolve(BlockStateData source) {
            if (selfBlock) {
                Objects.requireNonNull(source, "source");
                if (properties.isEmpty()) {
                    return new BlockStateData(source.blockId(), source.properties());
                }
                Map<String, String> merged = new LinkedHashMap<>(source.properties());
                merged.putAll(properties);
                return new BlockStateData(source.blockId(), merged);
            }
            return new BlockStateData(blockId, properties);
        }
    }

    /** Validated datapack coupler registration rule. */
    public record Definition(
            BlockId id,
            int schema,
            String requiredMod,
            String model,
            BlockSelector selector,
            FacingSpec facing,
            Axis axis,
            Point3 start,
            Point3 complete,
            double maxExtension,
            RenderPartSpec stationary,
            RenderPartSpec moving,
            Point3 movingOffset) {
        public Definition {
            Objects.requireNonNull(id, "id");
            if (schema != 1 && schema != 2) {
                throw new IllegalArgumentException("Unsupported schema");
            }
            model = canonicalizeModelId(model);
            Objects.requireNonNull(selector, "selector");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(complete, "complete");
            if (!Double.isFinite(maxExtension) || maxExtension < 0.0) {
                throw new IllegalArgumentException("Invalid maximum extension");
            }
            Objects.requireNonNull(moving, "moving");
            Objects.requireNonNull(movingOffset, "movingOffset");
        }

        public boolean matches(BlockStateData state) {
            return selector.matches(state);
        }

        public Face resolveFacing(BlockStateData state) {
            return facing.resolve(state);
        }

        public BlockStateData resolveStationary(BlockStateData state) {
            return stationary == null ? BlockStateData.AIR : stationary.resolve(state);
        }

        public BlockStateData resolveMoving(BlockStateData state) {
            return moving.resolve(state);
        }

        public ResolvedDefinition resolve(BlockStateData state) {
            return new ResolvedDefinition(
                    id, model, resolveFacing(state), axis, start, complete, maxExtension,
                    resolveStationary(state), resolveMoving(state), movingOffset);
        }
    }

    /** Concrete coupler definition evaluated against a specific {@link BlockStateData} (1:1 {@code CouplerDataRegistry.Definition}). */
    public record ResolvedDefinition(
            BlockId id,
            String model,
            Face direction,
            Axis axis,
            Point3 start,
            Point3 complete,
            double maxExtension,
            BlockStateData fixedState,
            BlockStateData movingState,
            Point3 movingOffset) {
        public CouplerType type() {
            return new CouplerType(id, model, CouplingKind.RIGID, new CouplingEndpoint.Axis(axis.x(), axis.z()),
                    start, complete, maxExtension, false);
        }
    }

    private record Snapshot(
            Map<BlockId, Definition> byId,
            Map<BlockId, List<Definition>> byBlock,
            Map<String, List<Definition>> byModel,
            String synchronizedJson) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), Map.of(), "{}");
    }

    public CouplerCatalog() {}

    /** Process-wide default datapack coupler catalog. */
    public static CouplerCatalog instance() {
        return INSTANCE;
    }

    /**
     * Canonicalizes legacy coupler model IDs on read: maps {@code "railways:knuckle"} to V3's
     * canonical {@code "hexie:knuckle"} while preserving all other valid namespaced IDs.
     */
    public static String canonicalizeModelId(String rawModelId) {
        String normalized = BlockId.parse(rawModelId).toString();
        return LEGACY_KNUCKLE_MODEL.equals(normalized) ? CANONICAL_KNUCKLE_MODEL : normalized;
    }

    public static boolean isKnuckleModel(String modelId) {
        if (modelId == null || modelId.isBlank()) return false;
        try {
            return CANONICAL_KNUCKLE_MODEL.equals(canonicalizeModelId(modelId));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    /** Configures the default mod-loaded predicate used by single-arg {@link #installSyncedJson(String)}. */
    public void setModLoadedPredicate(Predicate<String> predicate) {
        this.defaultModLoaded = predicate != null ? predicate : mod -> true;
    }

    /**
     * Hot-reloads server/local datapack definitions from per-file JSON strings keyed by resource ID.
     * Sorts keys deterministically, filters by {@code isModLoaded}, validates all active entries off the
     * live snapshot, and publishes atomically along with deterministic {@link #synchronizedJson()}.
     */
    public void reload(Map<String, String> sortedJsonByKey, Predicate<String> isModLoaded) {
        reload(sortedJsonByKey, isModLoaded, null);
    }

    /** Overload allowing platform adapters to run extra validation (e.g. MC block registry checks) before publication. */
    public void reload(Map<String, String> sortedJsonByKey, Predicate<String> isModLoaded, Consumer<Definition> validator) {
        Objects.requireNonNull(sortedJsonByKey, "sortedJsonByKey");
        Predicate<String> modCheck = isModLoaded != null ? isModLoaded : mod -> true;
        TreeMap<String, String> sorted = new TreeMap<>(sortedJsonByKey);
        Map<String, MiniJson.Obj> parsedEntries = new LinkedHashMap<>(sorted.size());
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            String key = entry.getKey();
            BlockId id = BlockId.parse(key);
            try {
                MiniJson.Obj obj = MiniJson.parseObject(entry.getValue());
                parsedEntries.put(id.toString(), obj);
            } catch (IOException | RuntimeException failure) {
                throw new IllegalArgumentException(
                        "Invalid coupler registration " + id + ": " + failure.getMessage(), failure);
            }
        }
        this.localSnapshot = buildSnapshot(parsedEntries, modCheck, validator);
    }

    /**
     * Atomically parses, validates, and installs a server-synced combined JSON document into the client
     * overlay (takes precedence over local definitions until {@link #clearSyncedOverlay()}).
     */
    public void installSyncedJson(String json) {
        installSyncedJson(json, defaultModLoaded, null);
    }

    public void installSyncedJson(String json, Predicate<String> isModLoaded) {
        installSyncedJson(json, isModLoaded, null);
    }

    public void installSyncedJson(String json, Predicate<String> isModLoaded, Consumer<Definition> validator) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Coupler definitions JSON must not be null or blank");
        }
        Predicate<String> modCheck = isModLoaded != null ? isModLoaded : defaultModLoaded;
        MiniJson.Obj root;
        try {
            root = MiniJson.parseObject(json);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Invalid coupler definitions JSON: " + failure.getMessage(), failure);
        }
        TreeMap<String, MiniJson.Obj> sorted = new TreeMap<>();
        for (Map.Entry<String, MiniJson.Value> entry : root.entries().entrySet()) {
            BlockId id = BlockId.parse(entry.getKey());
            if (!entry.getValue().isObj()) {
                throw new IllegalArgumentException("Invalid coupler registration " + id + ": Expected JSON object");
            }
            sorted.put(id.toString(), entry.getValue().asObj());
        }
        this.syncedOverlay = buildSnapshot(sorted, modCheck, validator);
    }

    /** Clears the client synced overlay (e.g. on server disconnect), reverting reads to local datapack state. */
    public void clearSyncedOverlay() {
        this.syncedOverlay = null;
    }

    /** Resets both local datapack state and client synced overlay to empty. */
    public void clearAll() {
        this.syncedOverlay = null;
        this.localSnapshot = Snapshot.EMPTY;
    }

    public boolean hasSyncedOverlay() {
        return syncedOverlay != null;
    }

    /** Deterministic server/local synchronized JSON payload for {@code OnDatapackSyncEvent}. */
    public String synchronizedJson() {
        return localSnapshot.synchronizedJson;
    }

    /** Deterministic JSON of the currently active view (synced overlay if installed, else server/local). */
    public String activeSynchronizedJson() {
        return active().synchronizedJson;
    }

    public Map<BlockId, Definition> definitions() {
        return active().byId;
    }

    public int size() {
        return active().byId.size();
    }

    public boolean isEmpty() {
        return active().byId.isEmpty();
    }

    public Optional<Definition> findById(BlockId id) {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(active().byId.get(id));
    }

    public Optional<Definition> find(BlockStateData state) {
        if (state == null) return Optional.empty();
        List<Definition> candidates = active().byBlock.get(state.blockId());
        if (candidates == null) return Optional.empty();
        for (Definition def : candidates) {
            if (def.matches(state)) {
                return Optional.of(def);
            }
        }
        return Optional.empty();
    }

    public Optional<ResolvedDefinition> resolve(BlockStateData state) {
        return find(state).map(def -> def.resolve(state));
    }

    /** Partial archive states can lack a direction. Keep their entire block visible in that case. */
    public Optional<ResolvedDefinition> resolveExternal(BlockStateData state) {
        if (state == null || state.blockId().isHexie()) return Optional.empty();
        var definition = find(state).orElse(null);
        if (definition == null) return Optional.empty();
        try {
            return Optional.of(definition.resolve(state));
        } catch (IllegalArgumentException missingFacing) {
            return Optional.empty();
        }
    }

    public List<Definition> definitionsForBlock(BlockId blockId) {
        if (blockId == null) return List.of();
        return active().byBlock.getOrDefault(blockId, List.of());
    }

    /** Looks up all active definitions matching {@code modelId}, honoring the {@code railways:knuckle} legacy alias. */
    public List<Definition> definitionsForModel(String modelId) {
        if (modelId == null || modelId.isBlank()) return List.of();
        String canonical = canonicalizeModelId(modelId);
        return active().byModel.getOrDefault(canonical, List.of());
    }

    private Snapshot active() {
        Snapshot overlay = syncedOverlay;
        return overlay != null ? overlay : localSnapshot;
    }

    private static Snapshot buildSnapshot(
            Map<String, MiniJson.Obj> sortedEntries,
            Predicate<String> isModLoaded,
            Consumer<Definition> validator) {
        Map<BlockId, Definition> byId = new LinkedHashMap<>();
        Map<BlockId, List<Definition>> byBlockMut = new HashMap<>();
        Map<String, List<Definition>> byModelMut = new HashMap<>();

        for (Map.Entry<String, MiniJson.Obj> entry : sortedEntries.entrySet()) {
            BlockId id = BlockId.parse(entry.getKey());
            try {
                Definition def = parseDefinition(id, entry.getValue(), isModLoaded);
                if (def == null) {
                    continue;
                }
                if (byId.containsKey(id)) {
                    throw new IllegalArgumentException("Duplicate coupler registration " + id);
                }
                List<Definition> sameBlock = byBlockMut.computeIfAbsent(def.selector().blockId(), k -> new ArrayList<>());
                for (Definition existing : sameBlock) {
                    if (existing.selector().overlaps(def.selector())) {
                        throw new IllegalArgumentException("Overlapping selectors for " + def.selector().blockId());
                    }
                }
                if (validator != null) {
                    validator.accept(def);
                }
                byId.put(id, def);
                sameBlock.add(def);
                byModelMut.computeIfAbsent(def.model(), k -> new ArrayList<>()).add(def);
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException(
                        "Invalid coupler registration " + id + ": " + failure.getMessage(), failure);
            }
        }

        Map<BlockId, Definition> immutableById = Collections.unmodifiableMap(byId);
        Map<BlockId, List<Definition>> immutableByBlock = new HashMap<>(byBlockMut.size());
        for (Map.Entry<BlockId, List<Definition>> e : byBlockMut.entrySet()) {
            immutableByBlock.put(e.getKey(), List.copyOf(e.getValue()));
        }
        Map<String, List<Definition>> immutableByModel = new HashMap<>(byModelMut.size());
        for (Map.Entry<String, List<Definition>> e : byModelMut.entrySet()) {
            immutableByModel.put(e.getKey(), List.copyOf(e.getValue()));
        }

        String syncedJson = serializeDeterministicJson(immutableById);
        return new Snapshot(
                immutableById,
                Collections.unmodifiableMap(immutableByBlock),
                Collections.unmodifiableMap(immutableByModel),
                syncedJson);
    }

    private static Definition parseDefinition(BlockId id, MiniJson.Obj data, Predicate<String> isModLoaded) {
        String requiredMod = null;
        if (data.has("required_mod") && !data.get("required_mod").isNull()) {
            requiredMod = requireString(data, "required_mod");
            if (!isModLoaded.test(requiredMod)) {
                return null;
            }
        }

        int schema = requireSchema(data);

        MiniJson.Obj selectorObj = requireObj(data, "block");
        BlockId blockId = BlockId.parse(requireString(selectorObj, "id"));
        Map<String, String> conditions = parseProperties(selectorObj);
        BlockSelector selector = new BlockSelector(blockId, conditions);

        String model = canonicalizeModelId(requireString(data, "type"));

        MiniJson.Obj facingObj = requireObj(data, "facing");
        String facingProp = facingObj.has("property") && !facingObj.get("property").isNull()
                ? requireString(facingObj, "property") : null;
        Face fixedFacing = facingObj.has("value") && !facingObj.get("value").isNull()
                ? parseHorizontalFace(requireString(facingObj, "value")) : null;
        if ((facingProp == null) == (fixedFacing == null)) {
            throw new IllegalArgumentException("Specify one facing property or value");
        }
        boolean opposite = facingObj.has("opposite") && !facingObj.get("opposite").isNull()
                && requireBoolean(facingObj, "opposite");
        FacingSpec facing = new FacingSpec(facingProp, fixedFacing, opposite);

        Axis axis = parseAxis(data, schema);
        Point3 start = parsePoint(data, "start", null);
        Point3 complete = parsePoint(data, "complete", null);
        double maxExtension = requireFiniteDouble(data.get("max_extension"), "max_extension");
        if (maxExtension < 0.0) {
            throw new IllegalArgumentException("Invalid maximum extension");
        }

        RenderPartSpec stationary = parsePartSpec(data.get("stationary"), true);
        MiniJson.Obj movingObj = requireObj(data, "moving");
        RenderPartSpec moving = parsePartSpec(movingObj, false);
        Point3 movingOffset = parsePoint(movingObj, "offset", new Point3(0.0, 0.0, 0.0));

        return new Definition(
                id, schema, requiredMod, model, selector, facing,
                axis, start, complete, maxExtension, stationary, moving, movingOffset);
    }

    private static int requireSchema(MiniJson.Obj data) {
        MiniJson.Value val = data.get("schema");
        if (!(val instanceof MiniJson.Num n) || !Double.isFinite(n.value()) || n.value() != Math.rint(n.value())) {
            throw new IllegalArgumentException("Unsupported schema");
        }
        int schema = (int) n.value();
        if (schema != 1 && schema != 2) {
            throw new IllegalArgumentException("Unsupported schema");
        }
        return schema;
    }

    private static Axis parseAxis(MiniJson.Obj data, int schema) {
        if (schema == 1) {
            // Legacy schema 1 definitions used a 3D pivot point for a vertical axis line; Y is unused.
            Point3 old = parsePoint(data, "pivot", null);
            return new Axis(old.x(), old.z());
        }
        MiniJson.Arr arr = data.getArr("axis");
        if (arr == null || arr.size() != 2) {
            throw new IllegalArgumentException("Expected X/Z coordinates for axis");
        }
        return new Axis(requireFiniteDouble(arr.get(0), "axis"), requireFiniteDouble(arr.get(1), "axis"));
    }

    private static Point3 parsePoint(MiniJson.Obj obj, String key, Point3 fallback) {
        if (!obj.has(key) && fallback != null) {
            return fallback;
        }
        MiniJson.Arr arr = obj.getArr(key);
        if (arr == null || arr.size() != 3) {
            throw new IllegalArgumentException("Expected three coordinates for " + key);
        }
        double x = requireFiniteDouble(arr.get(0), key);
        double y = requireFiniteDouble(arr.get(1), key);
        double z = requireFiniteDouble(arr.get(2), key);
        return new Point3(x, y, z);
    }

    private static RenderPartSpec parsePartSpec(MiniJson.Value value, boolean nullable) {
        if (value == null || value.isNull()) {
            if (nullable) return null;
            throw new IllegalArgumentException("Missing moving part definition");
        }
        if (!value.isObj()) {
            throw new IllegalArgumentException("Expected JSON object for render part");
        }
        MiniJson.Obj part = value.asObj();
        boolean selfBlock = true;
        BlockId blockId = null;
        if (part.has("block") && !part.get("block").isNull()) {
            String rawBlock = requireString(part, "block");
            if (!"self".equals(rawBlock)) {
                selfBlock = false;
                blockId = BlockId.parse(rawBlock);
            }
        }
        return new RenderPartSpec(blockId, selfBlock, parseProperties(part));
    }

    private static Map<String, String> parseProperties(MiniJson.Obj obj) {
        if (!obj.has("properties") || obj.get("properties").isNull()) {
            return Map.of();
        }
        MiniJson.Obj propsObj = obj.getObj("properties");
        if (propsObj == null) {
            throw new IllegalArgumentException("Expected JSON object for properties");
        }
        TreeMap<String, String> result = new TreeMap<>();
        for (Map.Entry<String, MiniJson.Value> e : propsObj.entries().entrySet()) {
            MiniJson.Value v = e.getValue();
            if (!v.isPrimitive()) {
                throw new IllegalArgumentException("Property value for '" + e.getKey() + "' must be primitive");
            }
            result.put(e.getKey(), v.asString());
        }
        return Collections.unmodifiableMap(result);
    }

    private static MiniJson.Obj requireObj(MiniJson.Obj parent, String key) {
        MiniJson.Obj child = parent.getObj(key);
        if (child == null) {
            throw new IllegalArgumentException("Missing object '" + key + "'");
        }
        return child;
    }

    private static String requireString(MiniJson.Obj parent, String key) {
        MiniJson.Value v = parent.get(key);
        if (!(v instanceof MiniJson.Str s)) {
            throw new IllegalArgumentException("Expected string for '" + key + "'");
        }
        return s.value();
    }

    private static boolean requireBoolean(MiniJson.Obj parent, String key) {
        MiniJson.Value v = parent.get(key);
        if (!(v instanceof MiniJson.Bool b)) {
            throw new IllegalArgumentException("Expected boolean for '" + key + "'");
        }
        return b.value();
    }

    private static double requireFiniteDouble(MiniJson.Value v, String label) {
        if (!(v instanceof MiniJson.Num n) || !Double.isFinite(n.value())) {
            throw new IllegalArgumentException("Non-finite or invalid number for " + label);
        }
        return n.value();
    }

    private static Face parseHorizontalFace(String value) {
        if (value == null) throw new IllegalArgumentException("Expected horizontal facing");
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "north" -> Face.NORTH;
            case "east" -> Face.EAST;
            case "south" -> Face.SOUTH;
            case "west" -> Face.WEST;
            default -> throw new IllegalArgumentException("Expected horizontal facing");
        };
    }

    private static boolean isHorizontal(Face face) {
        return face == Face.NORTH || face == Face.EAST || face == Face.SOUTH || face == Face.WEST;
    }

    private static Map<String, String> copySortedMap(Map<String, String> source) {
        if (source == null || source.isEmpty()) return Map.of();
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : source.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "property key");
            Objects.requireNonNull(entry.getValue(), "property value");
            sorted.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(sorted);
    }

    // -------------------------------------------------------------------------
    // Deterministic compact JSON serialization (zero Gson)
    // -------------------------------------------------------------------------

    private static String serializeDeterministicJson(Map<BlockId, Definition> definitions) {
        if (definitions.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder(definitions.size() * 256);
        sb.append('{');
        boolean firstEntry = true;
        for (Map.Entry<BlockId, Definition> entry : definitions.entrySet()) {
            if (!firstEntry) sb.append(',');
            firstEntry = false;
            appendJsonString(sb, entry.getKey().toString());
            sb.append(':');
            appendDefinition(sb, entry.getValue());
        }
        sb.append('}');
        return sb.toString();
    }

    private static void appendDefinition(StringBuilder sb, Definition d) {
        sb.append("{\"schema\":").append(d.schema());
        if (d.requiredMod() != null) {
            sb.append(",\"required_mod\":");
            appendJsonString(sb, d.requiredMod());
        }
        sb.append(",\"type\":");
        appendJsonString(sb, d.model());

        sb.append(",\"block\":{\"id\":");
        appendJsonString(sb, d.selector().blockId().toString());
        if (!d.selector().properties().isEmpty()) {
            sb.append(",\"properties\":");
            appendStringMap(sb, d.selector().properties());
        }
        sb.append('}');

        sb.append(",\"facing\":{");
        if (d.facing().property() != null) {
            sb.append("\"property\":");
            appendJsonString(sb, d.facing().property());
        } else {
            sb.append("\"value\":");
            appendJsonString(sb, d.facing().fixedValue().name().toLowerCase(Locale.ROOT));
        }
        if (d.facing().opposite()) {
            sb.append(",\"opposite\":true");
        }
        sb.append('}');

        if (d.schema() == 1) {
            sb.append(",\"pivot\":");
            appendPoint3(sb, d.axis().atHeight(0.0));
        } else {
            sb.append(",\"axis\":[");
            appendNumber(sb, d.axis().x());
            sb.append(',');
            appendNumber(sb, d.axis().z());
            sb.append(']');
        }

        sb.append(",\"start\":");
        appendPoint3(sb, d.start());
        sb.append(",\"complete\":");
        appendPoint3(sb, d.complete());
        sb.append(",\"max_extension\":");
        appendNumber(sb, d.maxExtension());

        sb.append(",\"stationary\":");
        if (d.stationary() == null) {
            sb.append("null");
        } else {
            appendPartSpec(sb, d.stationary(), null);
        }

        sb.append(",\"moving\":");
        appendPartSpec(sb, d.moving(), d.movingOffset());
        sb.append('}');
    }

    private static void appendPartSpec(StringBuilder sb, RenderPartSpec part, Point3 offset) {
        sb.append("{\"block\":");
        appendJsonString(sb, part.selfBlock() ? "self" : part.blockId().toString());
        if (!part.properties().isEmpty()) {
            sb.append(",\"properties\":");
            appendStringMap(sb, part.properties());
        }
        if (offset != null && (offset.x() != 0.0 || offset.y() != 0.0 || offset.z() != 0.0)) {
            sb.append(",\"offset\":");
            appendPoint3(sb, offset);
        }
        sb.append('}');
    }

    private static void appendStringMap(StringBuilder sb, Map<String, String> map) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            appendJsonString(sb, entry.getKey());
            sb.append(':');
            appendJsonString(sb, entry.getValue());
        }
        sb.append('}');
    }

    private static void appendPoint3(StringBuilder sb, Point3 p) {
        sb.append('[');
        appendNumber(sb, p.x());
        sb.append(',');
        appendNumber(sb, p.y());
        sb.append(',');
        appendNumber(sb, p.z());
        sb.append(']');
    }

    private static void appendNumber(StringBuilder sb, double value) {
        double v = value == 0.0 ? 0.0 : value; // normalize -0.0 -> 0.0
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            sb.append((long) v);
        } else {
            sb.append(v);
        }
    }

    private static void appendJsonString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
