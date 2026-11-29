package willow.train.hexie.core.api.carriage;

import net.minecraft.world.level.block.state.BlockState;

/** Door controls shared by placed blocks and captured carriages. */
public interface Carriage25DoorView {
    BlockState toggleDoor(BlockState state);
    BlockState mirrorDoor(BlockState state);
}
