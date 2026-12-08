package willow.train.hexie.carbody;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Z7 public carbody variant and {@code CarriageFlow} catalog registry.
 * Built-in Z11 rolling-stock packs and external vehicle packs register their carbody block families,
 * livery variants, and {@code CarriageFlow} blueprint directories here without coupling to MC internals.
 */
public final class CarbodyVariantRegistry {
    public record VariantFamily(String familyId, List<String> blockIds) {
        public VariantFamily {
            Objects.requireNonNull(familyId, "familyId");
            blockIds = List.copyOf(Objects.requireNonNull(blockIds, "blockIds"));
            if (familyId.isBlank() || blockIds.isEmpty()) {
                throw new IllegalArgumentException("VariantFamily requires non-empty id and blockIds");
            }
        }

        public String cycleNext(String currentBlockId, boolean reverse) {
            int idx = blockIds.indexOf(currentBlockId);
            if (idx < 0) return blockIds.get(0);
            int next = reverse ? (idx - 1 + blockIds.size()) % blockIds.size() : (idx + 1) % blockIds.size();
            return blockIds.get(next);
        }
    }

    public record CarriageFlowEntry(String modelId, String assetDirectory, String title) {
        public CarriageFlowEntry {
            Objects.requireNonNull(modelId, "modelId");
            Objects.requireNonNull(assetDirectory, "assetDirectory");
            title = title == null ? modelId : title;
            if (modelId.isBlank() || assetDirectory.isBlank()) {
                throw new IllegalArgumentException("Invalid CarriageFlowEntry");
            }
        }
    }

    private final Map<String, VariantFamily> families = new LinkedHashMap<>();
    private final Map<String, String> blockToFamily = new LinkedHashMap<>();
    private final Map<String, CarriageFlowEntry> carriageFlows = new LinkedHashMap<>();

    public synchronized void registerFamily(VariantFamily family) {
        Objects.requireNonNull(family, "family");
        if (families.putIfAbsent(family.familyId(), family) != null) {
            throw new IllegalStateException("Duplicate Carbody VariantFamily: " + family.familyId());
        }
        for (String blockId : family.blockIds()) {
            blockToFamily.put(blockId, family.familyId());
        }
    }

    public synchronized Optional<VariantFamily> familyForBlock(String blockId) {
        String fid = blockToFamily.get(blockId);
        return fid == null ? Optional.empty() : Optional.ofNullable(families.get(fid));
    }

    public synchronized Optional<String> cycleVariant(String currentBlockId, boolean reverse) {
        return familyForBlock(currentBlockId).map(f -> f.cycleNext(currentBlockId, reverse));
    }

    public synchronized void registerCarriageFlow(CarriageFlowEntry entry) {
        Objects.requireNonNull(entry, "entry");
        if (carriageFlows.putIfAbsent(entry.modelId(), entry) != null) {
            throw new IllegalStateException("Duplicate CarriageFlow modelId: " + entry.modelId());
        }
    }

    public synchronized Map<String, CarriageFlowEntry> carriageFlows() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(carriageFlows));
    }

    public synchronized Map<String, VariantFamily> families() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(families));
    }
}
