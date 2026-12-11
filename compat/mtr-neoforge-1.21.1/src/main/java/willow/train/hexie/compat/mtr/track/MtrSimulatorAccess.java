package willow.train.hexie.compat.mtr.track;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.mtr.core.Main;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import willow.train.hexie.compat.mtr.mixin.MainSimulatorsAccessor;
import willow.train.hexie.compat.mtr.mixin.MtrMainAccessor;

/**
 * Thread-safe dimension mapping and task submission helpers for MTR 4.1's {@link Simulator}s.
 *
 * <p>MTR encodes Minecraft dimension IDs as {@code namespace/path} (e.g. {@code minecraft/overworld}),
 * whereas HeXie / NeoForge uses {@code namespace:path} (e.g. {@code minecraft:overworld}).</p>
 */
public final class MtrSimulatorAccess {

    private MtrSimulatorAccess() {}

    /** Converts a HeXie/MC dimension ID ({@code minecraft:overworld}) to MTR world ID ({@code minecraft/overworld}). */
    public static String toMtrWorldId(String mcDimensionId) {
        String norm = normalizeMcDimension(mcDimensionId);
        int colon = norm.indexOf(':');
        if (colon < 0) return norm;
        return norm.substring(0, colon) + '/' + norm.substring(colon + 1);
    }

    /** Converts an MTR world ID ({@code minecraft/overworld}) to HeXie/MC dimension ID ({@code minecraft:overworld}). */
    public static String toMcDimensionId(String mtrWorldId) {
        if (mtrWorldId == null || mtrWorldId.isBlank()) {
            return "minecraft:overworld";
        }
        int slash = mtrWorldId.indexOf('/');
        if (slash < 0) {
            return mtrWorldId.contains(":") ? mtrWorldId : ("minecraft:" + mtrWorldId);
        }
        return mtrWorldId.substring(0, slash) + ':' + mtrWorldId.substring(slash + 1);
    }

    public static String normalizeMcDimension(String mcDimensionId) {
        return (mcDimensionId == null || mcDimensionId.isBlank()) ? "minecraft:overworld" : mcDimensionId;
    }

    /** Returns a snapshot of all currently active MTR {@link Simulator} instances across dimensions. */
    public static List<Simulator> activeSimulators() {
        Main main = MtrMainAccessor.hexie$getMain();
        if (main == null) {
            return List.of();
        }
        ObjectImmutableList<Simulator> sims = ((MainSimulatorsAccessor) main).hexie$getSimulators();
        if (sims == null || sims.isEmpty()) {
            return List.of();
        }
        return new ArrayList<>(sims);
    }

    /** Finds the active MTR {@link Simulator} for the given Minecraft dimension ID. */
    public static Optional<Simulator> findSimulator(String mcDimensionId) {
        String target = toMtrWorldId(mcDimensionId);
        for (Simulator sim : activeSimulators()) {
            if (sim != null && target.equals(sim.dimension)) {
                return Optional.of(sim);
            }
        }
        return Optional.empty();
    }

    /** Schedules {@code task} asynchronously onto the dimension's TSC {@link Simulator} thread. */
    public static boolean runOnSimulator(String mcDimensionId, Consumer<Simulator> task) {
        if (task == null) return false;
        Optional<Simulator> simOpt = findSimulator(mcDimensionId);
        if (simOpt.isEmpty()) return false;
        Simulator sim = simOpt.get();
        sim.run(() -> task.accept(sim));
        return true;
    }
}
