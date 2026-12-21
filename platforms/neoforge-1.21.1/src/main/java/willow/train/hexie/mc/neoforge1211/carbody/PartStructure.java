package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** One item owns these occupied cells. Model and player-only collision bounds are separate. */
public interface PartStructure {
    default boolean isPartMember() { return false; }

    default boolean requiresLayoutMigration() { return false; }

    /** Optional custom outer bounds for coplanar panel extension (e.g. CRH2 multi-block panels). */
    default AABB placementBounds(BlockState state) { return null; }

    /** Optional CRH2 1/64 step tolerance opt-in for coplanar panel extension. */
    default boolean usesCrh2StepTolerance() { return false; }

    BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state);

    Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState rootState);

    /** The supplied state may be the old cell from a removal callback. */
    default boolean matchesCell(BlockPos root, BlockState rootState, BlockPos pos,
                                BlockState expected, BlockState actual) {
        return actual.equals(expected);
    }

    default boolean ownsCell(BlockGetter level, BlockPos root, BlockState rootState, BlockPos pos, BlockState expected) {
        return matchesCell(root, rootState, pos, expected, level.getBlockState(pos));
    }
}
