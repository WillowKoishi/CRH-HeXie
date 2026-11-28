package willow.train.hexie.core.freeplace;

import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.core.HexieConstants;

/**
 * Extensible catalog of models placeable by the Free Place (随心放) block.
 * Each entry reuses an existing registered block model so no custom textures/models are needed yet.
 */
public enum FreePlaceModel {
    HARD_SEAT("hard_seat", "硬座", HexieConstants.asResource("seat_yz")),
    SOFT_SEAT("soft_seat", "软座", HexieConstants.asResource("seat_rz"));

    private final String id;
    private final String displayName;
    private final ResourceLocation blockId;

    FreePlaceModel(String id, String displayName, ResourceLocation blockId) {
        this.id = id;
        this.displayName = displayName;
        this.blockId = blockId;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public ResourceLocation blockId() {
        return blockId;
    }

    public static FreePlaceModel fromId(String id) {
        if (id != null) {
            for (FreePlaceModel m : values()) {
                if (m.id.equals(id)) return m;
            }
        }
        return HARD_SEAT;
    }
}
