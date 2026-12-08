package willow.train.hexie.consist.sync;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Authoritative ordered carriage membership snapshot for a single train consist. */
public record TrainComposition(
        UUID trainId,
        List<UUID> orderedCarriages,
        List<Boolean> reversed,
        List<Long> contentRevisions
) {
    public TrainComposition {
        Objects.requireNonNull(trainId, "trainId");
        orderedCarriages = List.copyOf(Objects.requireNonNull(orderedCarriages, "orderedCarriages"));
        reversed = List.copyOf(Objects.requireNonNull(reversed, "reversed"));
        contentRevisions = List.copyOf(Objects.requireNonNull(contentRevisions, "contentRevisions"));
        if (orderedCarriages.size() != reversed.size() || reversed.size() != contentRevisions.size()) {
            throw new IllegalArgumentException("Mismatched carriage columns");
        }
    }

    public int size() {
        return orderedCarriages.size();
    }
}
