package willow.train.hexie.consist.model;

import java.util.Collection;
import java.util.Objects;

/** Aggregated operating capability totals of a connected consist, independent of driver handles. */
public record ConsistCapabilities(double massKg, double maximumTractionN, double maximumPowerW,
                                  double maximumBrakeForceN, double resistanceA, double resistanceB,
                                  double resistanceC, double brakingMultiplier) {
    public ConsistCapabilities {
        if (!Double.isFinite(massKg) || massKg <= 0
                || !Double.isFinite(maximumTractionN) || maximumTractionN < 0
                || !Double.isFinite(maximumPowerW) || maximumPowerW < 0
                || !Double.isFinite(maximumBrakeForceN) || maximumBrakeForceN < 0
                || !Double.isFinite(resistanceA) || resistanceA < 0
                || !Double.isFinite(resistanceB) || resistanceB < 0
                || !Double.isFinite(resistanceC) || resistanceC < 0
                || !Double.isFinite(brakingMultiplier) || brakingMultiplier <= 0) {
            throw new IllegalArgumentException("Invalid consist capabilities");
        }
    }

    public static ConsistCapabilities fromCarriages(Collection<CarriageDefinition> carriages, double brakingMultiplier) {
        Objects.requireNonNull(carriages, "carriages");
        double mass = 0, traction = 0, power = 0, brake = 0, a = 0, b = 0, c = 0;
        for (CarriageDefinition car : carriages) {
            Objects.requireNonNull(car, "carriage");
            mass += car.massKg();
            for (BogeyDefinition bogey : car.baseBogeys()) {
                BogeyParameters p = bogey.parameters();
                double available = p.availableTractionN(0);
                traction += available;
                if (available > 0) power = Math.min(Double.MAX_VALUE, power + p.tractionPowerW());
                brake += p.brakeForceN();
                a += p.rollingResistanceN();
                b += p.resistanceLinearNsPerM();
                c += p.resistanceQuadraticNs2PerM2();
            }
        }
        return new ConsistCapabilities(mass, traction, power, brake, a, b, c, brakingMultiplier);
    }
}
