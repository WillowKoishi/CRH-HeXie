package willow.train.hexie.core.freeplace;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

/** A free-place item/block declares its default and permitted models. */
public interface FreePlaceBlockType {
    String defaultModelId();

    default FreePlaceModel[] placementModels() {
        return new FreePlaceModel[] {FreePlaceModel.fromId(defaultModelId())};
    }

    default String resolveModelId(String requested) {
        for (var model : placementModels()) if (model.id().equals(requested)) return model.id();
        return defaultModelId();
    }

    default FreePlaceConfig normalizeConfig(FreePlaceConfig config) {
        return config == null ? new FreePlaceConfig(defaultModelId(), 0, 0, 0, 0, 0, 0)
                : config.withModel(resolveModelId(config.modelId()));
    }

    /** Placement reference only; model overlaps never reject free placement. */
    default AABB placementBounds(FreePlaceConfig config) { return null; }

    static FreePlaceBlockType fromItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        if (stack.getItem() instanceof FreePlaceBlockType type) return type;
        return stack.getItem() instanceof BlockItem item
                && item.getBlock() instanceof FreePlaceBlockType type ? type : null;
    }
}
