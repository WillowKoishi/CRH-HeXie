package willow.train.hexie.core.freeplace;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.core.HexieConstants;

/** Models contributed by core and vehicle packs, with stable saved IDs. */
public record FreePlaceModel(String id, String displayName, ResourceLocation blockId, boolean seat, AABB bounds) {
    private static final Map<String, FreePlaceModel> MODELS = new LinkedHashMap<>();
    public static final FreePlaceModel HARD_SEAT = register("hard_seat", "硬座", HexieConstants.asResource("seat_yz"),
            true, new AABB(.125, 0, .125, .875, .75, .875));
    public static final FreePlaceModel SOFT_SEAT = register("soft_seat", "软座", HexieConstants.asResource("seat_rz"),
            true, new AABB(.125, 0, .125, .875, .75, .875));

    public FreePlaceModel {
        Objects.requireNonNull(id);
        Objects.requireNonNull(displayName);
        Objects.requireNonNull(blockId);
        Objects.requireNonNull(bounds);
        if (id.isBlank() || id.length() > 64) throw new IllegalArgumentException("Invalid free-place model ID: " + id);
    }

    /** Register during common setup, before worlds or model selectors are opened. */
    public static synchronized FreePlaceModel register(String id, String displayName, ResourceLocation blockId,
                                                        boolean seat, AABB bounds) {
        var model = new FreePlaceModel(id, displayName, blockId, seat, bounds);
        if (MODELS.putIfAbsent(id, model) != null) throw new IllegalArgumentException("Duplicate free-place model: " + id);
        return model;
    }

    /** Dedicated seat tools share one block; pack models use their own registered block item. */
    public ResourceLocation itemId() {
        if (this == HARD_SEAT) return HexieConstants.asResource("free_place");
        if (this == SOFT_SEAT) return HexieConstants.asResource("free_place_soft_seat");
        return blockId;
    }

    public static synchronized FreePlaceModel[] values() { return MODELS.values().toArray(FreePlaceModel[]::new); }

    public static synchronized FreePlaceModel fromId(String id) { return MODELS.getOrDefault(id, HARD_SEAT); }
}
