package willow.train.hexie.running.coupler;

import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/** The lower seat and upper plate meet at the centre of the same mounting layer. */
public final class ArticulatedCouplers {
    public static final CouplerType SEAT = half(BlockId.parse(CouplingRules.SEAT_MODEL), CouplingRules.SEAT_MODEL);
    // This key names the floor attachment, never a block placed in the world.
    public static final CouplerType PLATE = half(BuiltinBogeyModel.ARTICULATED_PLATE.id(), CouplingRules.PLATE_MODEL);

    private ArticulatedCouplers() {}

    /** Allow for lateral suspension travel on a bend. The solver closes the remaining gap exactly. */
    public static boolean aligned(double dx, double dy, double dz) {
        return Math.abs(dy) <= 1.0 / 16 && dx * dx + dz * dz <= 0.125 * 0.125;
    }

    private static CouplerType half(BlockId id, String model) {
        Point3 contact = new Point3(0, 0, 0);
        return new CouplerType(id, model, CouplingKind.ARTICULATED,
                new CouplingEndpoint.Axis(0, 0), contact, contact, 0, true);
    }
}
