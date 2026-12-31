package willow.train.hexie.custom.freeplace;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.AABB;

/**
 * Pure-Java catalog and registry of Free Place (随心放) models contributed by core and vehicle packs,
 * preserving exact stable saved IDs, physical bounds, and placement reference probes.
 *
 * <p>Migrated verbatim from {@code willow.train.hexie.core.freeplace.FreePlaceModel} and
 * {@code Carriage25Blocks} / {@code Carriage25AirConditionerBlock} with zero Minecraft/JOML dependencies.
 */
public record FreePlaceModel(
        String id,
        String displayName,
        BlockId blockId,
        BlockId itemId,
        boolean seat,
        AABB bounds,
        AABB placementProbeBounds
) {
    public static final int MAX_MODEL_ID_LENGTH = 64;
    public static final double AC_PROBE_WIDTH = 0.5;
    public static final double AC_PROBE_DEPTH = 0.5;

    public static final String ID_HARD_SEAT = "hard_seat";
    public static final String ID_SOFT_SEAT = "soft_seat";
    public static final String ID_LUGGAGE_RACK = "hexie:free_place_luggage_rack";
    public static final String ID_AC_KLD29 = "hexie:carriage25g_ac_kld29";
    public static final String ID_AC_KLD40 = "hexie:carriage25g_ac_kld40";

    /** Exact local bounds for hard/soft seats from {@code FreePlaceModel} (2..14 / 0..12 / 2..14 px). */
    public static final AABB SEAT_BOUNDS = new AABB(0.125, 0.0, 0.125, 0.875, 0.75, 0.875);

    /** Exact KLD29 roof air-conditioner bounds from {@code data/hexie/carriage25/carriage25g_ac_kld29.json}. */
    public static final AABB AC_KLD29_BOUNDS = new AABB(-0.5562499999999999, 0.0, -0.5, 1.55625, 0.7015625, 1.5);

    /** Exact KLD40 roof air-conditioner bounds from {@code data/hexie/carriage25/carriage25g_ac_kld40.json}. */
    public static final AABB AC_KLD40_BOUNDS = new AABB(-0.5562499999999999, 0.0, -1.0, 1.55625, 0.7015625, 2.0);

    private static final Map<String, FreePlaceModel> MODELS = new LinkedHashMap<>();
    private static final Map<BlockId, FreePlaceModel> BY_BLOCK = new LinkedHashMap<>();
    private static final Map<BlockId, FreePlaceModel> BY_ITEM = new LinkedHashMap<>();

    public static final FreePlaceModel HARD_SEAT = register(
            ID_HARD_SEAT,
            "硬座",
            BlockId.hexie("seat_yz"),
            BlockId.hexie("free_place"),
            true,
            SEAT_BOUNDS,
            null
    );

    public static final FreePlaceModel SOFT_SEAT = register(
            ID_SOFT_SEAT,
            "软座",
            BlockId.hexie("seat_rz"),
            BlockId.hexie("free_place_soft_seat"),
            true,
            SEAT_BOUNDS,
            null
    );

    public static final FreePlaceModel LUGGAGE_RACK = register(
            ID_LUGGAGE_RACK,
            "随心放 · 行李架",
            BlockId.parse(ID_LUGGAGE_RACK),
            false,
            CarriageCollisionShapeCatalog.LUGGAGE_RACK_BOUNDS
    );

    public static final FreePlaceModel AC_KLD29 = register(
            ID_AC_KLD29,
            "KLD29空调",
            BlockId.hexie("carriage25g_ac_kld29"),
            BlockId.hexie("carriage25g_ac_kld29"),
            false,
            AC_KLD29_BOUNDS,
            centerProbeBounds(AC_KLD29_BOUNDS, AC_PROBE_WIDTH, AC_PROBE_DEPTH)
    );

    public static final FreePlaceModel AC_KLD40 = register(
            ID_AC_KLD40,
            "KLD40空调",
            BlockId.hexie("carriage25g_ac_kld40"),
            BlockId.hexie("carriage25g_ac_kld40"),
            false,
            AC_KLD40_BOUNDS,
            centerProbeBounds(AC_KLD40_BOUNDS, AC_PROBE_WIDTH, AC_PROBE_DEPTH)
    );

    public static final FreePlaceModel ROOF_VENT_A = roofVent("carriage25b_roof_vent_a", "车顶通风管 A",
            CarriageCollisionShapeCatalog.ROOF_VENT_A_BOUNDS, 3);
    public static final FreePlaceModel ROOF_VENT_B = roofVent("carriage25b_roof_vent_b", "车顶通风管 B",
            CarriageCollisionShapeCatalog.ROOF_VENT_B_BOUNDS, 3);
    public static final FreePlaceModel ROOF_VENT_C = roofVent("carriage25b_roof_vent_c", "车顶通风管 C",
            CarriageCollisionShapeCatalog.ROOF_VENT_C_BOUNDS, 4);

    private static FreePlaceModel roofVent(String path, String name, AABB bounds, int stemWidthPx) {
        BlockId id = BlockId.hexie(path);
        double width = stemWidthPx / 16.0;
        return register(id.toString(), name, id, false, bounds, centerProbeBounds(bounds, width, width));
    }

    public FreePlaceModel {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(blockId, "blockId");
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(bounds, "bounds");
        if (id.isBlank() || id.length() > MAX_MODEL_ID_LENGTH) {
            throw new IllegalArgumentException("Invalid free-place model ID: " + id);
        }
    }

    /**
     * Registers a pack-contributed model whose item ID matches its {@code blockId} and has no placement probe.
     */
    public static synchronized FreePlaceModel register(String id, String displayName, BlockId blockId,
                                                       boolean seat, AABB bounds) {
        return register(id, displayName, blockId, blockId, seat, bounds, null);
    }

    /**
     * Registers a pack-contributed model whose item ID matches its {@code blockId} with an optional placement probe.
     */
    public static synchronized FreePlaceModel register(String id, String displayName, BlockId blockId,
                                                       boolean seat, AABB bounds, AABB placementProbeBounds) {
        return register(id, displayName, blockId, blockId, seat, bounds, placementProbeBounds);
    }

    /**
     * Registers a model during setup, before worlds or selectors are opened. Rejects duplicate IDs.
     */
    public static synchronized FreePlaceModel register(String id, String displayName, BlockId blockId,
                                                       BlockId itemId, boolean seat, AABB bounds,
                                                       AABB placementProbeBounds) {
        FreePlaceModel model = new FreePlaceModel(id, displayName, blockId, itemId, seat, bounds, placementProbeBounds);
        if (MODELS.putIfAbsent(id, model) != null) {
            throw new IllegalArgumentException("Duplicate free-place model: " + id);
        }
        // Multiple models can use one item. Retain the first registration, as in the ordered scan.
        BY_BLOCK.putIfAbsent(blockId, model);
        BY_ITEM.putIfAbsent(itemId, model);
        return model;
    }

    /** Builds a horizontally centered placement reference probe preserving the local vertical span. */
    public static AABB centerProbeBounds(AABB localBounds, double widthX, double depthZ) {
        Objects.requireNonNull(localBounds, "localBounds");
        if (!Double.isFinite(widthX) || widthX < 0.0 || !Double.isFinite(depthZ) || depthZ < 0.0) {
            throw new IllegalArgumentException("Invalid probe dimensions: " + widthX + " x " + depthZ);
        }
        double cx = (localBounds.minX() + localBounds.maxX()) * 0.5;
        double cz = (localBounds.minZ() + localBounds.maxZ()) * 0.5;
        double halfX = widthX * 0.5;
        double halfZ = depthZ * 0.5;
        return new AABB(cx - halfX, localBounds.minY(), cz - halfZ,
                cx + halfX, localBounds.maxY(), cz + halfZ);
    }

    /** Returns {@code true} if this model defines a separate placement reference probe (e.g. roof AC units). */
    public boolean hasPlacementProbe() {
        return placementProbeBounds != null;
    }

    /**
     * Computes the axis-aligned placement reference probe for the given pose, matching
     * {@code Carriage25AirConditionerBlock.placementBounds(FreePlaceConfig)} verbatim:
     * centered horizontally on {@code config.transformedBounds(bounds)} with the probe's
     * unrotated X/Z footprint ({@code 0.5 x 0.5} for AC units) and full rotated Y span.
     *
     * <p>Returns {@code null} when this model defines no placement probe (such as seats).
     */
    public AABB placementProbeBounds(FreePlaceConfig config) {
        if (placementProbeBounds == null) {
            return null;
        }
        FreePlaceConfig safe = config == null
                ? new FreePlaceConfig(id, 0f, 0f, 0f, 0f, 0f, 0f)
                : config;
        AABB rotated = safe.transformedBounds(bounds);
        double cx = (rotated.minX() + rotated.maxX()) * 0.5;
        double cz = (rotated.minZ() + rotated.maxZ()) * 0.5;
        double halfX = (placementProbeBounds.maxX() - placementProbeBounds.minX()) * 0.5;
        double halfZ = (placementProbeBounds.maxZ() - placementProbeBounds.minZ()) * 0.5;
        return new AABB(cx - halfX, rotated.minY(), cz - halfZ,
                cx + halfX, rotated.maxY(), cz + halfZ);
    }

    /** Localization key corresponding to this model's backing block ({@code block.<namespace>.<path>}). */
    public String translationKey() {
        return "block." + blockId.namespace() + "." + blockId.path();
    }

    public static synchronized FreePlaceModel[] values() {
        return MODELS.values().toArray(FreePlaceModel[]::new);
    }

    public static synchronized List<FreePlaceModel> all() {
        return List.copyOf(MODELS.values());
    }

    public static synchronized FreePlaceModel fromId(String id) {
        if (id == null) {
            return HARD_SEAT;
        }
        return MODELS.getOrDefault(id, HARD_SEAT);
    }

    public static synchronized Optional<FreePlaceModel> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(MODELS.get(id));
    }

    public static synchronized Optional<FreePlaceModel> findByBlockId(BlockId blockId) {
        return Optional.ofNullable(BY_BLOCK.get(blockId));
    }

    public static synchronized Optional<FreePlaceModel> findByItemId(BlockId itemId) {
        return Optional.ofNullable(BY_ITEM.get(itemId));
    }

    public static synchronized boolean isKnownId(String id) {
        return id != null && MODELS.containsKey(id);
    }
}
