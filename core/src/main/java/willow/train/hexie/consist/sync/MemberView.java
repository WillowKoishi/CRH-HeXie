package willow.train.hexie.consist.sync;

import java.util.Objects;
import java.util.UUID;

/** Immutable membership view of one carriage within a synchronized train consist. */
public record MemberView(
        UUID trainId,
        int index,
        boolean reversed,
        long contentRevision
) implements VehicleSyncTypes.Membership {
    public MemberView {
        Objects.requireNonNull(trainId, "trainId");
        if (index < 0) {
            throw new IllegalArgumentException("Negative member index: " + index);
        }
    }
}
