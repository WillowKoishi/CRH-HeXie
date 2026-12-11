package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.Main;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor to MTR 4.1 TSC {@link Main#simulators} per-dimension simulators. */
@Mixin(value = Main.class, remap = false)
public interface MainSimulatorsAccessor {
    @Accessor("simulators")
    ObjectImmutableList<Simulator> hexie$getSimulators();
}
