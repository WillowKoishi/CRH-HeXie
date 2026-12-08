package willow.train.hexie.running.bogey;

import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.text.TextSpec;

/** API-5 bogey type registration descriptor consumed by packs and standalone bogey selection UI. */
public record BogeyType(BlockId id, BlockId blockId, String category, TextSpec displayName,
                        BlockId styleId, BlockId sizeId, BogeyModel model,
                        Set<String> compatibleTrackTypes) {
    public BogeyType {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(blockId, "blockId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(styleId, "styleId");
        Objects.requireNonNull(sizeId, "sizeId");
        Objects.requireNonNull(model, "model");
        compatibleTrackTypes = Set.copyOf(compatibleTrackTypes);
        if (!id.namespace().equals(blockId.namespace())) {
            throw new IllegalArgumentException("Bogey and block IDs must share their owning namespace");
        }
        if (!id.equals(model.id())) {
            throw new IllegalArgumentException("Bogey registration ID must equal its operating model ID");
        }
    }

    public TextSpec categoryName() {
        return BogeyRegistry.categoryDisplayName(category);
    }

    public boolean allowsTrackType(String trackTypeId) {
        return compatibleTrackTypes.isEmpty() || compatibleTrackTypes.contains(trackTypeId);
    }
}
