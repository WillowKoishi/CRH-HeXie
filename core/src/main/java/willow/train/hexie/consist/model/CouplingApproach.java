package willow.train.hexie.consist.model;

import java.util.Objects;
import java.util.UUID;

/** Explicit shunting approach request from {@code first} endpoint toward {@code second}. */
public record CouplingApproach(UUID first, UUID second, double speedMps) {
    public CouplingApproach {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (!Double.isFinite(speedMps) || speedMps <= 0) {
            throw new IllegalArgumentException("Approach speed");
        }
    }
}
