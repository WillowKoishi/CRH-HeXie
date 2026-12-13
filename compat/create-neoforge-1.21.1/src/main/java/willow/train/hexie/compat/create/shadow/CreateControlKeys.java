package willow.train.hexie.compat.create.shadow;

import java.util.Collection;
import net.minecraft.core.Direction;
import willow.train.hexie.traincontrol.cab.SimpleCabControls;

/** Create's ControlsUtil indices, independent of the player's physical key bindings. */
final class CreateControlKeys {
    private CreateControlKeys() {}

    static int mask(Collection<Integer> held) {
        int result = 0;
        for (int key : held) {
            result |= switch (key) {
                case 0 -> SimpleCabControls.FORWARD;
                case 1 -> SimpleCabControls.BACKWARD;
                case 2 -> SimpleCabControls.LEFT;
                case 3 -> SimpleCabControls.RIGHT;
                case 4 -> SimpleCabControls.APPROACH;
                default -> 0;
            };
        }
        return result;
    }

    static int direction(Direction facing, boolean reversed) {
        // Controls face the operator. The canonical front of a HeXie carriage is local -Z.
        int direction = facing.getStepZ();
        return reversed ? -direction : direction;
    }
}
