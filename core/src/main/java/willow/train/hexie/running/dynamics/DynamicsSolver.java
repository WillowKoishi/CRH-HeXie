package willow.train.hexie.running.dynamics;

import java.util.List;
import willow.train.hexie.consist.model.CarriageDefinition;

/**
 * API-5 Pluggable Dynamics Solver SPI.
 *
 * <p>Default implementation is {@link DefaultRailDynamicsSolver} (HeXie 1D + rigid constraints +
 * Create-faithful end-of-track stop &amp; derailment). Add-on mods may supply alternative solvers
 * (e.g. detailed longitudinal brake-pipe dynamics or full 3D multibody physics) through
 * {@link DynamicsSolverRegistry}.</p>
 */
public interface DynamicsSolver {
    String id();

    DynamicsOutput solve(DynamicsInput input);

    /**
     * Resolves the steady-state balancing speed limit (m/s) achievable under a power-percentage
     * cap {@code powerFraction} in {@code (0, 1]}, clamped to {@code lineLimitMps}.
     * Dispatch speed limits are independent of this physical estimate.
     */
    default double resolvePowerFractionSpeedLimitMps(
            List<CarriageDefinition> definitions,
            double powerFraction,
            double lineLimitMps) {
        if (!Double.isFinite(lineLimitMps) || lineLimitMps <= 0.0) return 0.0;
        if (!Double.isFinite(powerFraction) || powerFraction <= 0.0) return 0.0;
        if (powerFraction >= 1.0) return lineLimitMps;
        return lineLimitMps * powerFraction;
    }
}
