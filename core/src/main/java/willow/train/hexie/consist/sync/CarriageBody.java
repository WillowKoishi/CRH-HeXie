package willow.train.hexie.consist.sync;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Immutable carriage body snapshot at a specific content revision.
 *
 * <p>{@code B} is the consumer's compiled mesh, collision, and control indexes for this exact revision.
 */
public record CarriageBody<B>(
        long contentRevision,
        Map<Cell, BlockStateData> cells,
        Optional<B> baked
) implements VehicleSyncTypes.CarriageContent {
    public CarriageBody {
        cells = Map.copyOf(Objects.requireNonNull(cells, "cells"));
        Objects.requireNonNull(baked, "baked");
    }

    /** Returns a copy of this body carrying {@code nextBaked} at the same revision and cell map. */
    public CarriageBody<B> withBaked(B nextBaked) {
        return new CarriageBody<>(contentRevision, cells, Optional.ofNullable(nextBaked));
    }
}
