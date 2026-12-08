package willow.train.hexie.running.dynamics;

/**
 * API-5 Pluggable Dynamics Solver SPI.
 *
 * <p>Default implementation is {@link DefaultRailDynamicsSolver} (HeXie 1D + rigid constraints +
 * Create-faithful end-of-track stop & derailment). Add-on mods may supply alternative solvers
 * (e.g. detailed longitudinal brake-pipe dynamics or full 3D multibody physics) through
 * {@link DynamicsSolverRegistry}.
 */
public interface DynamicsSolver {
    String id();

    DynamicsOutput solve(DynamicsInput input);
}
