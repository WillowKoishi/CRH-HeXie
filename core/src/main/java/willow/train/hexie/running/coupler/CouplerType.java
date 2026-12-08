package willow.train.hexie.running.coupler;

import java.util.Objects;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;

/** API-5 coupler type registration descriptor. */
public record CouplerType(BlockId id, String model, CouplingKind kind,
                          CouplingEndpoint.Axis axis, Point3 start, Point3 complete,
                          double maxExtension, boolean directOnly) {
    public CouplerType {
        Objects.requireNonNull(id, "id");
        if (model == null || model.isBlank()) throw new IllegalArgumentException("model");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(axis, "axis");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(complete, "complete");
        if (!Double.isFinite(maxExtension) || maxExtension < 0) {
            throw new IllegalArgumentException("Invalid coupler maxExtension");
        }
    }
}
