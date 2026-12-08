package willow.train.hexie.consist.model;

import java.util.Objects;
import java.util.UUID;

/** Active rigid/articulated connection between two coupling endpoints belonging to different carriages. */
public record CouplingConnection(UUID first, UUID second) {
    public CouplingConnection {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
    }
}
