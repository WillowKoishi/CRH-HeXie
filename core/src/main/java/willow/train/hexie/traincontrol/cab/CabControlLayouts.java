package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.base.picking.ControlInputLayout.Action;
import willow.train.hexie.base.picking.ControlInputLayout.Binding;
import willow.train.hexie.base.picking.ControlInputLayout.Device;
import willow.train.hexie.base.picking.ControlInputLayout.Entry;
import willow.train.hexie.base.picking.ControlInputLayout.View;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.traincontrol.cab.CabControlHost.KeyboardAction;
import willow.train.hexie.traincontrol.cab.CabControlHost.KeyboardBinding;
import willow.train.hexie.traincontrol.cab.CabControlHost.MouseAction;
import willow.train.hexie.traincontrol.cab.CabControlHost.MouseBinding;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;

/**
 * Pure-Java 1:1 port of original {@code CabBlockInteract.ForDrivingConsoleBlock},
 * {@code DrivingConsoleBlock.InputAction}, {@code EmuBlockInteract.ForCRH1/ForCRH2DrivingConsoleBlock},
 * {@code CRH1CabGeometry}/{@code CRH2CabGeometry} control bounds, and {@code ControlInputPacket}
 * input normalization and pointed-entry validation.
 */
public final class CabControlLayouts {
    /** Pointed capture entry key declared by interactive driving consoles ({@code 'E'}). */
    public static final int ENTRY_KEY = 'E';
    /** Inflation epsilon matching {@code ControlInputPacket.canEnter} ({@code bounds.inflate(1e-5).contains(point)}). */
    public static final double ENTRY_CONTAINS_EPSILON = 1e-5;
    /** Translation key for CRH2A nonstandard detailed-mode handle key hint. */
    public static final String KEY_CRH2_HANDLE_KEYS = "gui.hexie.cab.handle_keys";

    /** Verbatim north-facing control envelope from {@code EmuBlockInteract.ForCRH1CabGeometry} (including wing door buttons). */
    public static final AABB CRH1A_BOUNDS_NORTH = new AABB(-0.22, 0.63, 0.08, 1.22, 1.42, 0.96);
    /** Verbatim north-facing control envelope from {@code CRH2CabGeometry.createControlBounds}. */
    public static final AABB CRH2A_BOUNDS_NORTH = new AABB(-0.5, 0.75, 0.7, 0.9, 1.55, 1.6);

    /** Verbatim {@code CabBlockInteract.ForDrivingConsoleBlock.DETAILED_KEYS}. */
    public static final List<KeyboardBinding> DETAILED_KEYS = List.of(
            new KeyboardBinding('Q', KeyboardAction.TOGGLE_SIMPLE),
            new KeyboardBinding('E', KeyboardAction.EXIT),
            new KeyboardBinding(' ', KeyboardAction.APPROACH));

    /** Verbatim {@code CabBlockInteract.ForDrivingConsoleBlock.SIMPLE_KEYS}. */
    public static final List<KeyboardBinding> SIMPLE_KEYS = List.of(
            new KeyboardBinding('Q', KeyboardAction.TOGGLE_SIMPLE),
            new KeyboardBinding('E', KeyboardAction.EXIT),
            new KeyboardBinding('W', KeyboardAction.FORWARD),
            new KeyboardBinding('S', KeyboardAction.BACKWARD),
            new KeyboardBinding('A', KeyboardAction.LEFT),
            new KeyboardBinding('D', KeyboardAction.RIGHT),
            new KeyboardBinding(' ', KeyboardAction.APPROACH));

    /** Seated simple-only keys for standard CRH2A desks (no 3D surface, cannot toggle to detailed). */
    public static final List<KeyboardBinding> STANDARD_SIMPLE_KEYS = List.of(
            new KeyboardBinding('E', KeyboardAction.EXIT),
            new KeyboardBinding('W', KeyboardAction.FORWARD),
            new KeyboardBinding('S', KeyboardAction.BACKWARD),
            new KeyboardBinding('A', KeyboardAction.LEFT),
            new KeyboardBinding('D', KeyboardAction.RIGHT),
            new KeyboardBinding(' ', KeyboardAction.APPROACH));

    /** Verbatim {@code CabSurfaceHost.STANDARD_MOUSE}: LMB = POINTER, RMB = INTERACT. */
    public static final List<MouseBinding> STANDARD_MOUSE = CabControlHost.STANDARD_MOUSE;

    /** Logical keyboard actions owned by driving consoles (verbatim {@code DrivingConsoleBlock.InputAction}). */
    public enum InputAction implements BlockControl.Button {
        TOGGLE_SIMPLE, FORWARD, BACKWARD, LEFT, RIGHT, APPROACH;

        private final String id = "hexie:" + name().toLowerCase(Locale.ROOT);
        private static final Map<String, InputAction> BY_ID;

        static {
            var actions = new HashMap<String, InputAction>();
            for (var action : values()) {
                actions.put(action.id, action);
            }
            BY_ID = Map.copyOf(actions);
        }

        @Override public String id() { return id; }
        @Override public TextSpec nameText() { return TextSpec.literal(name()); }
        @Override public TextSpec valueText(ControlState state) { return TextSpec.empty(); }

        public int keyboardMaskBit() {
            return switch (this) {
                case FORWARD -> SimpleCabControls.FORWARD;
                case BACKWARD -> SimpleCabControls.BACKWARD;
                case LEFT -> SimpleCabControls.LEFT;
                case RIGHT -> SimpleCabControls.RIGHT;
                case APPROACH -> SimpleCabControls.APPROACH;
                case TOGGLE_SIMPLE -> 0;
            };
        }

        public static InputAction find(String id) {
            return id == null ? null : BY_ID.get(id);
        }
    }

    /** Callback sink for {@link #operateInput} and {@link #endCapture}. */
    public interface InputSink {
        /** Operates a validated physical control and returns the updated {@link CabState}, or {@code null} if rejected. */
        CabState operateControl(BlockControl control, int value);

        /** Updates keyboard state (mode toggle + held-key bitmask) after any physical control operation. */
        void updateKeyboard(boolean toggleSimple, int keyboardMask);
    }

    /** Conservative north-facing envelope fallback for custom driving consoles. */
    public static final AABB CUSTOM_BOUNDS_NORTH = new AABB(-0.95, 0.0, -0.15, 1.95, 1.55, 1.25);

    private static final ControlInputLayout CRH2A_STANDARD_LAYOUT = buildStandardLayout();
    private static final Map<Face, ControlInputLayout> CRH1A_DETAILED = buildFacingCache(ConsoleKind.CRH1A, false);
    private static final Map<Face, ControlInputLayout> CRH1A_SIMPLE = buildFacingCache(ConsoleKind.CRH1A, true);
    private static final Map<Face, ControlInputLayout> CRH2A_DETAILED = buildFacingCache(ConsoleKind.CRH2A_NONSTANDARD, false);
    private static final Map<Face, ControlInputLayout> CRH2A_SIMPLE = buildFacingCache(ConsoleKind.CRH2A_NONSTANDARD, true);
    private static final Map<Face, ControlInputLayout> CUSTOM_DETAILED = buildFacingCache(ConsoleKind.OMNI, false);
    private static final Map<Face, ControlInputLayout> CUSTOM_SIMPLE = buildFacingCache(ConsoleKind.OMNI, true);

    private static final Map<String, BlockControl> CRH1A_PHYSICAL = Map.of(
            Crh1CabHandle.INSTANCE.id(), Crh1CabHandle.INSTANCE,
            Crh1CabControls.DirectionButton.INSTANCE.id(), Crh1CabControls.DirectionButton.INSTANCE,
            Crh1CabControls.DoorButton.LEFT.id(), Crh1CabControls.DoorButton.LEFT,
            Crh1CabControls.DoorButton.RIGHT.id(), Crh1CabControls.DoorButton.RIGHT,
            Ctcs2Panel.Button.DISPLAY_SWITCH.id(), Ctcs2Panel.Button.DISPLAY_SWITCH);

    private static final Map<String, BlockControl> CRH2A_PHYSICAL = Map.of(
            Crh2CabHandle.POWER.id(), Crh2CabHandle.POWER,
            Crh2CabHandle.BRAKE.id(), Crh2CabHandle.BRAKE,
            Crh2CabHandle.REVERSER.id(), Crh2CabHandle.REVERSER,
            Ctcs2Panel.Button.DISPLAY_SWITCH.id(), Ctcs2Panel.Button.DISPLAY_SWITCH);

    private CabControlLayouts() {}

    /** Verbatim {@code CabBlockInteract.ForDrivingConsoleBlock.keyboardBindings}. */
    public static List<KeyboardBinding> keyboardBindings(boolean simple) {
        return simple ? SIMPLE_KEYS : DETAILED_KEYS;
    }

    public static List<KeyboardBinding> keyboardBindingsFor(ConsoleKind kind, boolean simple) {
        Objects.requireNonNull(kind, "kind");
        if (kind == ConsoleKind.CRH2A_STANDARD) {
            return STANDARD_SIMPLE_KEYS;
        }
        return keyboardBindings(simple);
    }

    /** Verbatim {@code CabBlockInteract.ForDrivingConsoleBlock.scrollControlsZoom}. */
    public static boolean scrollControlsZoom(boolean simple) {
        return !simple;
    }

    public static boolean scrollControlsZoom(ConsoleKind kind, boolean simple) {
        Objects.requireNonNull(kind, "kind");
        return kind != ConsoleKind.CRH2A_STANDARD && !simple;
    }

    /** Rotates a north-facing block-local bounding box into any horizontal facing (verbatim {@code CRH1/CRH2CabGeometry}). */
    public static AABB rotateBoundsFromNorth(AABB north, Face facing) {
        Objects.requireNonNull(north, "north");
        if (facing == null) return north;
        return switch (facing) {
            case EAST -> new AABB(1.0 - north.maxZ(), north.minY(), north.minX(),
                    1.0 - north.minZ(), north.maxY(), north.maxX());
            case SOUTH -> new AABB(1.0 - north.maxX(), north.minY(), 1.0 - north.maxZ(),
                    1.0 - north.minX(), north.maxY(), 1.0 - north.minZ());
            case WEST -> new AABB(north.minZ(), north.minY(), 1.0 - north.maxX(),
                    north.maxZ(), north.maxY(), 1.0 - north.minX());
            default -> north;
        };
    }

    /** Returns the rotated block-local control envelope, or {@code null} for {@link ConsoleKind#CRH2A_STANDARD}. */
    public static AABB controlBounds(ConsoleKind kind, Face facing) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case CRH1A -> rotateBoundsFromNorth(CRH1A_BOUNDS_NORTH, facing);
            case CRH2A_NONSTANDARD -> rotateBoundsFromNorth(CRH2A_BOUNDS_NORTH, facing);
            case OMNI -> rotateBoundsFromNorth(CUSTOM_BOUNDS_NORTH, facing);
            case CRH2A_STANDARD -> null;
        };
    }

    public static ControlInputLayout crh1a(boolean simple) {
        return crh1a(Face.NORTH, simple);
    }

    public static ControlInputLayout crh1a(Face facing, boolean simple) {
        Face f = normalizeHorizontal(facing);
        return (simple ? CRH1A_SIMPLE : CRH1A_DETAILED).get(f);
    }

    public static ControlInputLayout crh2aNonstandard(boolean simple) {
        return crh2aNonstandard(Face.NORTH, simple);
    }

    public static ControlInputLayout crh2aNonstandard(Face facing, boolean simple) {
        Face f = normalizeHorizontal(facing);
        return (simple ? CRH2A_SIMPLE : CRH2A_DETAILED).get(f);
    }

    public static ControlInputLayout crh2aStandard() {
        return CRH2A_STANDARD_LAYOUT;
    }

    public static ControlInputLayout forConsole(ConsoleKind kind, boolean simple) {
        return forConsole(kind, Face.NORTH, simple);
    }

    public static ControlInputLayout forConsole(ConsoleKind kind, Face facing, boolean simple) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case CRH1A -> crh1a(facing, simple);
            case CRH2A_NONSTANDARD -> crh2aNonstandard(facing, simple);
            case OMNI -> (simple ? CUSTOM_SIMPLE : CUSTOM_DETAILED).get(normalizeHorizontal(facing));
            case CRH2A_STANDARD -> crh2aStandard();
        };
    }

    /**
     * Builds the base driving-console layout verbatim from {@code CabBlockInteract.ForDrivingConsoleBlock.createInputLayout}.
     * Returns {@link ControlInputLayout#EMPTY} when {@code bounds == null} or the surface has no controls.
     */
    public static ControlInputLayout createBaseInputLayout(CabControlHost host, BlockStateData block, boolean simple) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        AABB bounds = host.controlBounds(block);
        if (bounds == null || host.surfaceGeometry(block).controls().isEmpty()) {
            return ControlInputLayout.EMPTY;
        }
        return buildBaseLayout(bounds, host.keyboardBindings(block, simple), host.mouseBindings(block, simple),
                host.scrollControlsZoom(block, simple), simple);
    }

    /**
     * Builds the complete driving-console layout for a {@link CabControlHost}, augmenting the base
     * {@code CabBlockInteract} layout with desk-specific handle keys for CRH1A and CRH2A nonstandard desks.
     */
    public static ControlInputLayout createInputLayout(CabControlHost host, BlockStateData block, boolean simple) {
        ControlInputLayout base = createBaseInputLayout(host, block, simple);
        if (base == ControlInputLayout.EMPTY) {
            if (host == OmniConsoleCabHost.INSTANCE) {
                return forConsole(ConsoleKind.OMNI, host.cabFacing(block), simple);
            }
            return base;
        }
        if (host == OmniConsoleCabHost.INSTANCE) {
            return OmniConsoleCabHost.augmentInputLayout(base, block, simple);
        }
        CabTrainControl desk = host.trainControl(block);
        if (desk == Crh1CabControls.INSTANCE) {
            return augmentCrh1a(base, simple);
        }
        if (desk == Crh2CabControls.INSTANCE && !simple) {
            return augmentCrh2aDetailed(base);
        }
        return base;
    }

    public static CabTrainControl trainControlFor(ConsoleKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case CRH1A -> Crh1CabControls.INSTANCE;
            case CRH2A_NONSTANDARD -> Crh2CabControls.INSTANCE;
            case CRH2A_STANDARD, OMNI -> CabTrainControl.NONE;
        };
    }

    public static CabNeutralPositions neutralPositionsFor(ConsoleKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case CRH1A -> Crh1CabControls.NEUTRAL_POSITIONS;
            case CRH2A_NONSTANDARD -> Crh2CabControls.NEUTRAL_POSITIONS;
            case CRH2A_STANDARD, OMNI -> CabNeutralPositions.FROM_REQUEST;
        };
    }

    public static CabNeutralPositions neutralPositionsFor(CabTrainControl desk) {
        if (desk == Crh1CabControls.INSTANCE) return Crh1CabControls.NEUTRAL_POSITIONS;
        if (desk == Crh2CabControls.INSTANCE) return Crh2CabControls.NEUTRAL_POSITIONS;
        return CabNeutralPositions.FROM_REQUEST;
    }

    /** Verbatim {@code CRH1DrivingConsoleBlock.operatesWhenDerailed}: CRH1A direction button remains operable when derailed. */
    public static boolean operatesWhenDerailed(ConsoleKind kind, String controlId) {
        return kind == ConsoleKind.CRH1A && Crh1CabControls.DirectionButton.INSTANCE.id().equals(controlId);
    }

    /** Looks up a physical surface control (including mounted {@link Ctcs2Panel.Button#DISPLAY_SWITCH}) by ID. */
    public static BlockControl physicalControlForConsole(ConsoleKind kind, String id) {
        Objects.requireNonNull(kind, "kind");
        if (id == null || id.isEmpty()) return null;
        return switch (kind) {
            case CRH1A -> CRH1A_PHYSICAL.get(id);
            case CRH2A_NONSTANDARD -> CRH2A_PHYSICAL.get(id);
            case CRH2A_STANDARD, OMNI -> null;
        };
    }

    public static BlockControl physicalControlForConsole(ConsoleKind kind, BlockStateData block, String id) {
        if (kind == ConsoleKind.OMNI && block != null && id != null && !id.isEmpty()) {
            return OmniConsoleCabHost.INSTANCE.control(block, id);
        }
        return physicalControlForConsole(kind, id);
    }

    /** Resolves both logical {@link InputAction}s and physical surface controls (verbatim {@code CabBlockInteract.inputControl}). */
    public static BlockControl controlForConsole(ConsoleKind kind, String id) {
        InputAction action = InputAction.find(id);
        return action != null ? action : physicalControlForConsole(kind, id);
    }

    /**
     * Constructs a canonical pure-Java {@link CabControlHost} for the given console kind backed by a
     * {@link ControlSurface} supplier (e.g. {@code CabConsoleGeometry::surface}), supporting mounted-module
     * ownership dispatch ({@code surface.owner(cid)}) for {@link Ctcs2Panel.Button#DISPLAY_SWITCH}.
     */
    public static CabControlHost hostFor(ConsoleKind kind, Supplier<ControlSurface> surfaceSupplier) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(surfaceSupplier, "surfaceSupplier");
        CabTrainControl control = trainControlFor(kind);
        CabNeutralPositions neutral = neutralPositionsFor(kind);
        return new CabControlHost() {
            @Override
            public ControlSurface surfaceGeometry(BlockStateData block) {
                if (kind == ConsoleKind.CRH2A_STANDARD) return ControlSurface.EMPTY;
                ControlSurface surface = surfaceSupplier.get();
                return surface != null ? surface : ControlSurface.EMPTY;
            }

            @Override
            public CabModule createCabModule() {
                CabModule module = new CabModule();
                if (kind == ConsoleKind.CRH1A) {
                    module.submit(CabModule.normalize(Crh1CabControls.INSTANCE, module.state()));
                }
                return module;
            }

            @Override public CabTrainControl trainControl(BlockStateData block) { return control; }
            @Override public CabNeutralPositions neutralPositions(BlockStateData block) { return neutral; }
            @Override public boolean operatesWhenDerailed(BlockStateData block, String controlId) {
                return CabControlLayouts.operatesWhenDerailed(kind, controlId);
            }

            @Override
            public List<KeyboardBinding> keyboardBindings(BlockStateData block, boolean simple) {
                return CabControlLayouts.keyboardBindingsFor(kind, simple);
            }

            @Override
            public List<MouseBinding> mouseBindings(BlockStateData block, boolean simple) {
                return kind == ConsoleKind.CRH2A_STANDARD || surfaceGeometry(block).controls().isEmpty()
                        ? List.of() : STANDARD_MOUSE;
            }

            @Override
            public boolean scrollControlsZoom(BlockStateData block, boolean simple) {
                return CabControlLayouts.scrollControlsZoom(kind, simple);
            }

            @Override
            public AABB controlBounds(BlockStateData block) {
                return CabControlLayouts.controlBounds(kind, cabFacing(block));
            }

            @Override
            public BlockControl inputControl(BlockStateData block, String id) {
                InputAction action = InputAction.find(id);
                return action != null ? action : control(block, id);
            }
        };
    }

    /** Converts held logical control IDs to a {@link SimpleCabControls} bitmask (verbatim {@code DrivingConsoleBindings.cabKeyboardMask}). */
    public static int keyboardMaskFromHeld(Collection<String> held) {
        if (held == null || held.isEmpty()) return 0;
        int mask = 0;
        for (String id : held) {
            InputAction action = InputAction.find(id);
            if (action != null) {
                mask |= action.keyboardMaskBit();
            }
        }
        return mask;
    }

    /** Returns the {@code STEP_HOLD} handle bound to {@code glfwKey} for this console/mode, or {@code null}. */
    public static BlockControl heldControlForKey(ConsoleKind kind, boolean simple, int glfwKey) {
        Objects.requireNonNull(kind, "kind");
        Binding binding = forConsole(kind, Face.NORTH, simple).binding(Device.KEY, glfwKey, true);
        if (binding == null || binding.action() != Action.STEP_HOLD) return null;
        return physicalControlForConsole(kind, binding.controlId());
    }

    /**
     * Collects currently held {@code STEP_HOLD} controls with tooltips enabled in declaration order
     * (verbatim {@code SurfaceInputView.hover} held-key caption check).
     */
    public static List<BlockControl> heldStepControls(ControlInputLayout layout, boolean seated,
                                                      IntPredicate keyDown,
                                                      Function<String, BlockControl> controlLookup) {
        Objects.requireNonNull(keyDown, "keyDown");
        return heldStepControls(layout, seated,
                (device, code) -> device == Device.KEY && keyDown.test(code), controlLookup);
    }

    public static List<BlockControl> heldStepControls(ControlInputLayout layout, boolean seated,
                                                      BiPredicate<Device, Integer> physicallyDown,
                                                      Function<String, BlockControl> controlLookup) {
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(physicallyDown, "physicallyDown");
        Objects.requireNonNull(controlLookup, "controlLookup");
        var pushed = new LinkedHashMap<String, BlockControl>();
        for (Binding binding : layout.bindings(seated)) {
            if (binding.action() != Action.STEP_HOLD || binding.device() == Device.SCROLL) continue;
            if (!physicallyDown.test(binding.device(), binding.code())) continue;
            BlockControl control = controlLookup.apply(binding.controlId());
            if (control != null && control.showTooltip()) {
                pushed.putIfAbsent(control.id(), control);
            }
        }
        return List.copyOf(pushed.values());
    }

    /** Returns the detailed-mode handle key hint ({@code gui.hexie.cab.handle_keys}) for CRH2A nonstandard desks. */
    public static TextSpec detailedKeyboardHint(ConsoleKind kind) {
        if (kind == ConsoleKind.CRH2A_NONSTANDARD) {
            return TextSpec.translatable(KEY_CRH2_HANDLE_KEYS, "[W]/[S]", "[;]/[']", "[A]/[D]");
        }
        return TextSpec.empty();
    }

    /**
     * Validates an unseated pointed capture entry against block-local coordinates
     * (verbatim {@code ControlInputPacket.canEnter}: {@code bounds.inflate(1e-5).contains(point)}).
     */
    public static boolean canEnter(ControlInputLayout layout, int entryKey, Vec blockLocalPoint) {
        Objects.requireNonNull(layout, "layout");
        if (blockLocalPoint == null
                || !Double.isFinite(blockLocalPoint.x())
                || !Double.isFinite(blockLocalPoint.y())
                || !Double.isFinite(blockLocalPoint.z())) {
            return false;
        }
        for (Entry entry : layout.pointedEntries()) {
            if (entry.key() == entryKey && containsInflated(entry.bounds(), blockLocalPoint, ENTRY_CONTAINS_EPSILON)) {
                return true;
            }
        }
        return false;
    }

    /** Validates an unseated pointed capture entry given the console cell and space-local hit point. */
    public static boolean canEnter(ControlInputLayout layout, int entryKey, Cell blockPos, Vec spacePoint) {
        Objects.requireNonNull(blockPos, "blockPos");
        if (spacePoint == null) return false;
        return canEnter(layout, entryKey,
                new Vec(spacePoint.x() - blockPos.x(), spacePoint.y() - blockPos.y(), spacePoint.z() - blockPos.z()));
    }

    /**
     * Server-side input normalization against authoritative {@link CabControlHost#surfaceState}
     * (verbatim {@code ControlInputPacket.normalize}).
     * Resolves {@code STEP} and {@code RELEASE_HANDLE} into legal {@code SET} detents.
     */
    public static ControlInput normalizeInput(CabControlHost host, BlockStateData block,
                                              CabState state, ControlInput input) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(input, "input");
        if (!input.hasCommand()) return input;
        BlockControl control = host.inputControl(block, input.controlId());
        if (control == null) return null;
        if (input.kind() == ControlInput.Kind.RELEASE_HANDLE) {
            if (!(control instanceof BlockControl.Handle handle) || !handle.hasSpringReturn() || input.value() != 0) {
                return null;
            }
            int notch = handle.notch(host.surfaceState(block, state));
            int value = handle.releasedNotch(notch);
            if (!handle.validNotches().contains(value)) return null;
            // Another desk may have synchronized a stable detent during this drag.
            // Releasing it must not submit its approximate value as a new driver command.
            if (value == notch && handle instanceof OmniConsoleCabHost.OmniHandleControl) {
                return new ControlInput("", 0, ControlInput.Kind.NONE, input.held());
            }
            return new ControlInput(input.controlId(), value, ControlInput.Kind.SET, input.held());
        }
        if (input.kind() == ControlInput.Kind.STEP) {
            if (!(control instanceof BlockControl.Handle handle) || Math.abs((long) input.value()) != 1) {
                return null;
            }
            List<Integer> notches = handle.validNotches();
            if (notches.isEmpty()) return null;
            int index = notches.indexOf(handle.notch(host.surfaceState(block, state)));
            if (index < 0) return null;
            int nextIndex = MathClamp.clamp(index + input.value(), 0, notches.size() - 1);
            return new ControlInput(input.controlId(), notches.get(nextIndex), ControlInput.Kind.SET, input.held());
        }
        if (input.kind() == ControlInput.Kind.PRESS && !(control instanceof BlockControl.Button)
                || input.kind() == ControlInput.Kind.SET && !(control instanceof BlockControl.Handle)
                || !control.accepts(input.value())) {
            return null;
        }
        if (input.kind() == ControlInput.Kind.SET && control instanceof BlockControl.Handle handle
                && !handle.validNotches().contains(input.value())) {
            return null;
        }
        return input;
    }

    /**
     * Executes a normalized {@link ControlInput} with exact {@code CabBlockInteract.ForDrivingConsoleBlock.operateInput}
     * rules:
     * <ul>
     *   <li>Logical actions and held keys require {@code occupied == true}.</li>
     *   <li>Every held ID must be a non-{@code TOGGLE_SIMPLE} {@link InputAction}.</li>
     *   <li>Mode toggle ({@code TOGGLE_SIMPLE}) strips {@code mask} down to {@link SimpleCabControls#APPROACH}.</li>
     *   <li>A physical mode change ({@code simple} or {@code automatic} flip) resets {@code mask} to {@code 0}.</li>
     * </ul>
     */
    public static boolean operateInput(CabControlHost host, BlockStateData block, CabState before,
                                       boolean occupied, ControlInput input, InputSink sink) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(sink, "sink");
        InputAction logical = InputAction.find(input.controlId());
        boolean toggle = logical == InputAction.TOGGLE_SIMPLE;
        if (logical != null && !occupied) {
            return false;
        }
        int mask = 0;
        for (String held : input.held()) {
            InputAction action = InputAction.find(held);
            if (action != null) {
                if (action == InputAction.TOGGLE_SIMPLE || !occupied) {
                    return false;
                }
                mask |= action.keyboardMaskBit();
                continue;
            }
            BlockControl heldControl = host.control(block, held);
            if (!(heldControl instanceof BlockControl.Button btn) || !btn.isMomentary()) {
                return false;
            }
        }
        // A mode toggle carries only the docking hold, just as the existing keyboard gesture did.
        if (toggle) {
            mask &= SimpleCabControls.APPROACH;
        }
        CabState after = before;
        if (input.hasCommand() && logical == null) {
            BlockControl control = host.control(block, input.controlId());
            if (control == null || !control.accepts(input.value())) {
                return false;
            }
            CabState operated = sink.operateControl(control, input.value());
            if (operated == null) {
                return false;
            }
            after = operated;
        }
        // A physical mode change already releases transient keys; do not restore its old input snapshot.
        if (before.simple() != after.simple() || before.automatic() != after.automatic()) {
            mask = 0;
        }
        sink.updateKeyboard(toggle, mask);
        return true;
    }

    /**
     * Releases any spring-return handles (e.g. CRH1A master controller) and transient held keys on capture close/exit
     * (verbatim {@code EmuBlockInteract.ForCRH1DrivingConsoleBlock.endCapture} + {@code CabBlockInteract.endCapture}).
     */
    public static void endCapture(CabControlHost host, BlockStateData block, CabState before,
                                  boolean occupied, InputSink sink) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(sink, "sink");
        CabState state = before;
        for (BlockControl control : host.controls(block)) {
            if (control instanceof BlockControl.Handle handle && handle.hasSpringReturn()) {
                int current = handle.notch(host.surfaceState(block, state));
                int released = handle.releasedNotch(current);
                if (released != current) {
                    CabState[] updated = {state};
                    InputSink tracking = new InputSink() {
                        @Override
                        public CabState operateControl(BlockControl c, int v) {
                            CabState next = sink.operateControl(c, v);
                            if (next != null) updated[0] = next;
                            return next;
                        }

                        @Override
                        public void updateKeyboard(boolean toggleSimple, int keyboardMask) {
                            sink.updateKeyboard(toggleSimple, keyboardMask);
                        }
                    };
                    operateInput(host, block, state, occupied,
                            new ControlInput(handle.id(), released, ControlInput.Kind.SET, Set.of()), tracking);
                    state = updated[0];
                }
            }
        }
        operateInput(host, block, state, occupied, ControlInput.RELEASE, sink);
    }

    private static Map<Face, ControlInputLayout> buildFacingCache(ConsoleKind kind, boolean simple) {
        var map = new EnumMap<Face, ControlInputLayout>(Face.class);
        for (Face facing : new Face[]{Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST}) {
            AABB bounds = controlBounds(kind, facing);
            ControlInputLayout base = buildBaseLayout(bounds, keyboardBindings(simple), STANDARD_MOUSE, !simple, simple);
            ControlInputLayout layout = switch (kind) {
                case CRH1A -> augmentCrh1a(base, simple);
                case CRH2A_NONSTANDARD -> simple ? base : augmentCrh2aDetailed(base);
                case OMNI -> base;
                case CRH2A_STANDARD -> CRH2A_STANDARD_LAYOUT;
            };
            map.put(facing, layout);
        }
        return Map.copyOf(map);
    }

    private static ControlInputLayout buildBaseLayout(AABB bounds, List<KeyboardBinding> keys,
                                                      List<MouseBinding> mouseBindings,
                                                      boolean zoom, boolean simple) {
        var bindings = new ArrayList<Binding>(keys.size() + mouseBindings.size() + (zoom ? 2 : 0));
        for (KeyboardBinding key : keys) {
            InputAction action = switch (key.action()) {
                case TOGGLE_SIMPLE -> InputAction.TOGGLE_SIMPLE;
                case FORWARD -> InputAction.FORWARD;
                case BACKWARD -> InputAction.BACKWARD;
                case LEFT -> InputAction.LEFT;
                case RIGHT -> InputAction.RIGHT;
                case APPROACH -> InputAction.APPROACH;
                case EXIT -> null;
            };
            if (action == null) {
                bindings.add(new Binding(Device.KEY, key.key(), Action.EXIT, "", 0));
            } else {
                bindings.add(new Binding(Device.KEY, key.key(),
                        action == InputAction.TOGGLE_SIMPLE ? Action.PRESS : Action.HOLD,
                        action.id(), 0).seated());
            }
        }
        for (MouseBinding mouse : mouseBindings) {
            bindings.add(new Binding(Device.MOUSE, mouse.button(),
                    mouse.action() == MouseAction.POINTER ? Action.POINTER : Action.INTERACT, "", 0));
        }
        if (zoom) {
            bindings.add(ControlInputLayout.scrollDown(-1));
            bindings.add(ControlInputLayout.scrollUp(1));
        }
        return new ControlInputLayout(true, List.of(new Entry(ENTRY_KEY, bounds)), bindings,
                new View(!simple, !simple, true, !simple));
    }

    private static ControlInputLayout augmentCrh1a(ControlInputLayout base, boolean simple) {
        var bindings = new ArrayList<>(base.bindings());
        if (!simple) {
            bindings.add(new Binding(Device.KEY, 'W', Action.STEP_HOLD, Crh1CabHandle.INSTANCE.id(), 1).seated());
            bindings.add(new Binding(Device.KEY, 'S', Action.STEP_HOLD, Crh1CabHandle.INSTANCE.id(), -1).seated());
        }
        bindings.add(new Binding(Device.KEY, 'R', Action.PRESS, Crh1CabControls.DirectionButton.INSTANCE.id(), 0).seated());
        return new ControlInputLayout(base.seatedCapture(), base.pointedEntries(), bindings, base.view());
    }

    private static ControlInputLayout augmentCrh2aDetailed(ControlInputLayout base) {
        var bindings = new ArrayList<>(base.bindings());
        bindings.add(handleKey('W', Crh2CabHandle.REVERSER, 1));
        bindings.add(handleKey('S', Crh2CabHandle.REVERSER, -1));
        bindings.add(handleKey(';', Crh2CabHandle.BRAKE, -1));
        bindings.add(handleKey('\'', Crh2CabHandle.BRAKE, 1));
        bindings.add(handleKey('D', Crh2CabHandle.POWER, -1));
        bindings.add(handleKey('A', Crh2CabHandle.POWER, 1));
        return new ControlInputLayout(base.seatedCapture(), base.pointedEntries(), bindings, base.view());
    }

    private static Binding handleKey(int key, BlockControl.Handle handle, int direction) {
        return new Binding(Device.KEY, key, Action.STEP_HOLD, handle.id(), direction).seated();
    }

    private static ControlInputLayout buildStandardLayout() {
        var bindings = new ArrayList<Binding>(STANDARD_SIMPLE_KEYS.size());
        for (KeyboardBinding key : STANDARD_SIMPLE_KEYS) {
            if (key.action() == KeyboardAction.EXIT) {
                bindings.add(new Binding(Device.KEY, key.key(), Action.EXIT, "", 0));
            } else {
                InputAction action = switch (key.action()) {
                    case FORWARD -> InputAction.FORWARD;
                    case BACKWARD -> InputAction.BACKWARD;
                    case LEFT -> InputAction.LEFT;
                    case RIGHT -> InputAction.RIGHT;
                    case APPROACH -> InputAction.APPROACH;
                    default -> throw new AssertionError("Unexpected standard simple key: " + key.action());
                };
                bindings.add(new Binding(Device.KEY, key.key(), Action.HOLD, action.id(), 0).seated());
            }
        }
        return new ControlInputLayout(true, List.of(), bindings, new View(false, false, true, false));
    }

    private static Face normalizeHorizontal(Face facing) {
        if (facing == null) return Face.NORTH;
        return switch (facing) {
            case NORTH, EAST, SOUTH, WEST -> facing;
            default -> Face.NORTH;
        };
    }

    private static boolean containsInflated(AABB box, Vec point, double eps) {
        return point.x() >= box.minX() - eps && point.x() < box.maxX() + eps
                && point.y() >= box.minY() - eps && point.y() < box.maxY() + eps
                && point.z() >= box.minZ() - eps && point.z() < box.maxZ() + eps;
    }
}
