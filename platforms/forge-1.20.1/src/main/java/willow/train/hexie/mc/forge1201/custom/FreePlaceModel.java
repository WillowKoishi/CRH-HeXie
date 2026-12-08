package willow.train.hexie.mc.forge1201.custom;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.HexieCore;

/**
 * Extensible registry of Free Place (随心放) models contributed by core and rolling-stock packs.
 * Stable saved IDs matching {@code H:\hexie} verbatim.
 */
public record FreePlaceModel(String id, String displayName, ResourceLocation blockId, boolean seat, AABB bounds) {
    private static final Map<String, FreePlaceModel> MODELS = new LinkedHashMap<>();

    public static final FreePlaceModel HARD_SEAT = register(
            "hard_seat", "硬座",
            new ResourceLocation(HexieCore.MOD_ID, "seat_yz"),
            true, new AABB(0.125, 0, 0.125, 0.875, 0.75, 0.875));

    public static final FreePlaceModel SOFT_SEAT = register(
            "soft_seat", "软座",
            new ResourceLocation(HexieCore.MOD_ID, "seat_rz"),
            true, new AABB(0.125, 0, 0.125, 0.875, 0.75, 0.875));

    public FreePlaceModel {
        Objects.requireNonNull(id);
        Objects.requireNonNull(displayName);
        Objects.requireNonNull(blockId);
        Objects.requireNonNull(bounds);
        if (id.isBlank() || id.length() > 64) {
            throw new IllegalArgumentException("Invalid free-place model ID: " + id);
        }
    }

    public static synchronized FreePlaceModel register(String id, String displayName, ResourceLocation blockId,
                                                     boolean seat, AABB bounds) {
        FreePlaceModel existing = MODELS.get(id);
        if (existing != null) return existing;
        FreePlaceModel model = new FreePlaceModel(id, displayName, blockId, seat, bounds);
        MODELS.put(id, model);
        return model;
    }

    public ResourceLocation itemId() {
        if (this == HARD_SEAT) return new ResourceLocation(HexieCore.MOD_ID, "free_place");
        if (this == SOFT_SEAT) return new ResourceLocation(HexieCore.MOD_ID, "free_place_soft_seat");
        return blockId;
    }

    public willow.train.hexie.base.spatial.model.AABB coreBounds() {
        return new willow.train.hexie.base.spatial.model.AABB(
                bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ);
    }

    public static synchronized FreePlaceModel[] values() {
        return MODELS.values().toArray(FreePlaceModel[]::new);
    }

    public static synchronized FreePlaceModel fromId(String id) {
        return MODELS.getOrDefault(id, HARD_SEAT);
    }
}
