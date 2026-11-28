package willow.train.hexie.core.api.carriage;

import net.minecraft.world.level.block.state.BlockState;

/** State operations shared by placed and assembled 25G roofs. */
public interface Carriage25CarportView {
    BlockState toggleRoof(BlockState state);
    BlockState mirrorRoof(BlockState state);
}
