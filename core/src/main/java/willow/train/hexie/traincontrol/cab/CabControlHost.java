package willow.train.hexie.traincontrol.cab;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;

/** Pure-Java contract connecting a physical cab console block to train control. */
public interface CabControlHost {
    enum KeyboardAction {
        TOGGLE_SIMPLE(0),
        EXIT(0),
        FORWARD(SimpleCabControls.FORWARD),
        BACKWARD(SimpleCabControls.BACKWARD),
        LEFT(SimpleCabControls.LEFT),
        RIGHT(SimpleCabControls.RIGHT),
        APPROACH(SimpleCabControls.APPROACH);

        private final int inputMask;

        KeyboardAction(int inputMask) { this.inputMask = inputMask; }

        public int inputMask() { return inputMask; }
    }

    /** A physical keyboard key code and the gesture assigned by this particular surface. */
    record KeyboardBinding(int key, KeyboardAction action) {
        public KeyboardBinding {
            Objects.requireNonNull(action, "action");
        }
    }

    enum MouseAction { INTERACT, POINTER }

    record MouseBinding(int button, MouseAction action) {
        public MouseBinding {
            Objects.requireNonNull(action, "action");
        }
    }

    /** Claimed only by the occupied/captured cab; LMB toggles pointer mode, RMB interacts. */
    List<MouseBinding> STANDARD_MOUSE = List.of(
            new MouseBinding(0, MouseAction.POINTER),
            new MouseBinding(1, MouseAction.INTERACT));

    ControlSurface surfaceGeometry(BlockStateData block);

    default CabModule createCabModule() { return new CabModule(); }

    default Face cabFacing(BlockStateData block) {
        if (block == null) return Face.NORTH;
        String raw = block.properties().get("facing");
        if (raw == null) return Face.NORTH;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "south" -> Face.SOUTH;
            case "west" -> Face.WEST;
            case "east" -> Face.EAST;
            default -> Face.NORTH;
        };
    }

    default List<? extends BlockControl> controls(BlockStateData block) {
        return surfaceGeometry(block).controls();
    }

    default BlockControl control(BlockStateData block, String id) {
        return surfaceGeometry(block).control(id);
    }

    /** Logical actions may be declared here without adding visible surface geometry. */
    default BlockControl inputControl(BlockStateData block, String id) {
        return control(block, id);
    }

    default CabTrainControl trainControl(BlockStateData block) { return CabTrainControl.NONE; }

    /** No key is owned unless the surface explicitly declares its binding for the selected mode. */
    default List<KeyboardBinding> keyboardBindings(BlockStateData block, boolean simple) { return List.of(); }

    default Set<KeyboardAction> keyboardActions(BlockStateData block, boolean simple) {
        return keyboardBindings(block, simple).stream()
                .map(KeyboardBinding::action)
                .collect(Collectors.toUnmodifiableSet());
    }

    default List<MouseBinding> mouseBindings(BlockStateData block, boolean simple) {
        return controls(block).isEmpty() ? List.of() : STANDARD_MOUSE;
    }

    default boolean scrollControlsZoom(BlockStateData block, boolean simple) { return false; }

    /** Conservative block-local envelope for all control poses and pointed entry regions. */
    default AABB controlBounds(BlockStateData block) { return new AABB(0, 0, 0, 1, 1, 1); }

    default boolean allowsWorldControl() { return true; }

    /** A physical setting may remain operable even while the carriage is derailed. */
    default boolean operatesWhenDerailed(BlockStateData block, String controlId) { return false; }

    default CabNeutralPositions neutralPositions(BlockStateData block) { return CabNeutralPositions.FROM_REQUEST; }

    default ControlState surfaceState(BlockStateData block, CabState state) {
        var surface = state.surface(trainControl(block));
        for (var mount : surfaceGeometry(block).mounts()) {
            if (mount.module() instanceof CabTrainControl module) {
                surface = module.restore(surface, state.request());
            }
        }
        return surface;
    }
}
