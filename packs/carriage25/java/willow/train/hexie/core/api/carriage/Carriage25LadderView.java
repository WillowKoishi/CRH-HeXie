package willow.train.hexie.core.api.carriage;

import net.minecraft.world.level.block.state.BlockState;

/** Operations shared by placed boarding steps and captured carriages. */
public interface Carriage25LadderView {
    BlockState toggleCover(BlockState state);
    BlockState mirrorLadder(BlockState state);
}
