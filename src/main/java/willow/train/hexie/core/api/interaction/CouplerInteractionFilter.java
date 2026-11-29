package willow.train.hexie.core.api.interaction;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Allows a coupler block (such as an end face with wrench variants and a swingable door)
 * to yield assembled-carriage clicks to its own MovingInteractionBehaviour.
 */
public interface CouplerInteractionFilter {
    boolean bypassCouplerInteraction(BlockState state, boolean holdingHarmonyWrench, boolean holdingBrush,
                                     boolean holdingAdapter, float coverProgress,
                                     Vec3 localFrom, Vec3 localTo, BlockPos pos);

    default boolean showHarmonyWrenchTooltip() { return false; }
}
