package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;

/** Contract shared by FreePlaceBlock and pack-defined FreePlace blocks. */
public interface FreePlaceBlockType {
    String defaultModelId();

    default FreePlaceModel[] placementModels() {
        return new FreePlaceModel[]{FreePlaceModel.fromId(defaultModelId())};
    }

    default String resolveModelId(String requested) {
        for (FreePlaceModel m : placementModels()) {
            if (m.id().equals(requested)) return m.id();
        }
        return defaultModelId();
    }

    default FreePlaceConfig normalizeConfig(FreePlaceConfig config) {
        FreePlaceConfig safe = config == null ? FreePlaceConfig.DEFAULT : config;
        String resolved = resolveModelId(safe.modelId());
        return resolved.equals(safe.modelId())
                ? safe
                : new FreePlaceConfig(resolved, safe.yaw(), safe.pitch(), safe.roll(),
                safe.offsetX(), safe.offsetY(), safe.offsetZ());
    }

    static FreePlaceBlockType fromItem(ItemStack stack) {
        if (stack != null && stack.getItem() instanceof BlockItem bi && bi.getBlock() instanceof FreePlaceBlockType t) {
            return t;
        }
        return null;
    }
}
