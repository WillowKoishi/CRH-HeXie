package willow.train.hexie.compat.create.blocks;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Implemented on Create's {@code TrackBlockEntity} via {@code MixinTrackBallastData}. */
public interface BallastData {
    BlockState hexie$getBallast(BlockPos target);

    void hexie$setBallast(BlockPos target, BlockState state);
}
