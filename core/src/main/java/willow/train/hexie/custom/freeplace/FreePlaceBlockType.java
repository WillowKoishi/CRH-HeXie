package willow.train.hexie.custom.freeplace;

import java.util.Objects;
import willow.train.hexie.base.spatial.model.AABB;

/**
 * Pure-Java contract declaring a Free Place (随心放) block or item's default model, permitted models,
 * configuration normalization, and optional placement reference probe.
 *
 * <p>Migrated verbatim from {@code packs/carriage25/.../FreePlaceBlockType.java:8-26} (pure Java only;
 * Minecraft {@code fromItem(ItemStack)} lookup stays on the platform sub-interface in compat).
 */
public interface FreePlaceBlockType {
    String defaultModelId();

    default FreePlaceModel[] placementModels() {
        return new FreePlaceModel[]{FreePlaceModel.fromId(defaultModelId())};
    }

    default String resolveModelId(String requested) {
        if (requested != null) {
            for (FreePlaceModel model : placementModels()) {
                if (model != null && model.id().equals(requested)) {
                    return model.id();
                }
            }
        }
        return defaultModelId();
    }

    default FreePlaceConfig normalizeConfig(FreePlaceConfig config) {
        return config == null
                ? new FreePlaceConfig(defaultModelId(), 0f, 0f, 0f, 0f, 0f, 0f)
                : config.withModel(resolveModelId(config.modelId()));
    }

    /**
     * Placement reference only; model overlaps never reject free placement.
     *
     * <p>Returns {@code null} for models without a separate placement probe (e.g. seats) and the
     * centered {@code 0.5 x 0.5} probe for roof air-conditioner units.
     */
    default AABB placementBounds(FreePlaceConfig config) {
        FreePlaceConfig safe = normalizeConfig(config);
        return safe.placementProbeBounds();
    }

    /** Pure-Java factory for a fixed single-model {@link FreePlaceBlockType} (e.g. AC units or dedicated items). */
    static FreePlaceBlockType fixed(FreePlaceModel model) {
        Objects.requireNonNull(model, "model");
        return () -> model.id();
    }

    /** Pure-Java factory for a multi-model {@link FreePlaceBlockType} (e.g. default seat block). */
    static FreePlaceBlockType of(String defaultModelId, FreePlaceModel... allowedModels) {
        String safeDefault = FreePlaceModel.fromId(defaultModelId).id();
        FreePlaceModel[] snapshot = (allowedModels == null || allowedModels.length == 0)
                ? new FreePlaceModel[]{FreePlaceModel.fromId(safeDefault)}
                : allowedModels.clone();
        return new FreePlaceBlockType() {
            @Override
            public String defaultModelId() {
                return safeDefault;
            }

            @Override
            public FreePlaceModel[] placementModels() {
                return snapshot.clone();
            }
        };
    }
}
