package willow.train.hexie.base.picking;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.text.TextSpec;

/** Input ownership belongs to the block. Key codes use GLFW/ASCII; scroll codes are -1 or +1. */
public final class ControlInputLayout {
    public enum Device { KEY, MOUSE, SCROLL }
    public enum Action { PRESS, SET, STEP, STEP_HOLD, HOLD, INTERACT, POINTER, EXIT, ZOOM }

    /**
     * Bounds are block-local, already oriented for the current state, and contained by the host's controlBounds.
     * Hint lines are entirely block-defined, including key names; an empty list displays no hint.
     */
    public record Entry(int key, AABB bounds, List<TextSpec> hint) {
        public Entry(int key, AABB bounds) { this(key, bounds, List.of()); }
        public Entry {
            Objects.requireNonNull(bounds, "bounds");
            hint = List.copyOf(hint);
            double minX = bounds.min().x(), minY = bounds.min().y(), minZ = bounds.min().z();
            double maxX = bounds.max().x(), maxY = bounds.max().y(), maxZ = bounds.max().z();
            if (!keyCode(key)
                    || !Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                    || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)
                    || (maxX - minX) <= 0 || (maxY - minY) <= 0 || (maxZ - minZ) <= 0) {
                throw new IllegalArgumentException("Invalid input entry region");
            }
        }
    }

    public record Binding(Device device, int code, Action action, String controlId, int value, boolean seatedOnly) {
        public Binding(Device device, int code, Action action, String controlId, int value) {
            this(device, code, action, controlId, value, false);
        }
        public Binding {
            Objects.requireNonNull(device, "device");
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(controlId, "controlId");
            boolean command = action == Action.PRESS || action == Action.SET || action == Action.STEP
                    || action == Action.STEP_HOLD || action == Action.HOLD;
            if (command == controlId.isEmpty() || controlId.length() > 256)
                throw new IllegalArgumentException("Invalid input binding");
            if (device == Device.KEY && !keyCode(code)
                    || device == Device.MOUSE && (code < 0 || code > 7)
                    || device == Device.SCROLL && (Math.abs((long) code) != 1 || action == Action.HOLD || action == Action.STEP_HOLD)
                    || (action == Action.STEP || action == Action.STEP_HOLD) && Math.abs((long) value) != 1)
                throw new IllegalArgumentException("Unsupported input binding");
        }
        public Binding seated() { return new Binding(device, code, action, controlId, value, true); }

        /** Scroll-up ({@code code = +1}) zoom binding preserving the {@code abs(code) == 1} invariant. */
        public static Binding scrollUp(int step) {
            return new Binding(Device.SCROLL, 1, Action.ZOOM, "", step);
        }

        /** Scroll-down ({@code code = -1}) zoom binding preserving the {@code abs(code) == 1} invariant. */
        public static Binding scrollDown(int step) {
            return new Binding(Device.SCROLL, -1, Action.ZOOM, "", step);
        }

        /** Scroll-up ({@code code = +1}) binding for any scroll-compatible action. */
        public static Binding scrollUp(Action action, String controlId, int value) {
            return new Binding(Device.SCROLL, 1, action, controlId, value);
        }

        /** Scroll-down ({@code code = -1}) binding for any scroll-compatible action. */
        public static Binding scrollDown(Action action, String controlId, int value) {
            return new Binding(Device.SCROLL, -1, action, controlId, value);
        }
    }

    public record View(boolean hideHands, boolean hideHotbar, boolean seatedView, boolean zoom) {
        public static final View NONE = new View(false, false, false, false);
    }

    private record Physical(Device device, int code) {}
    private record Command(Action action, String controlId, int value) {}

    private final boolean seatedCapture;
    private final List<Entry> pointedEntries;
    private final List<Binding> bindings;
    private final View view;
    private final List<Binding> worldBindings;
    private final List<Binding> holdBindings, worldHoldBindings;
    private final Map<Physical, Binding> bindingsByInput;
    private final Set<String> heldControls, worldHeldControls;
    private final Set<Command> commands, worldCommands;
    private final boolean hasZoomBinding;

    public static final ControlInputLayout EMPTY = new ControlInputLayout(false, List.of(), List.of(), View.NONE);

    public ControlInputLayout(boolean seatedCapture, List<Entry> pointedEntries, List<Binding> bindings, View view) {
        this.seatedCapture = seatedCapture;
        this.pointedEntries = List.copyOf(pointedEntries);
        this.bindings = List.copyOf(bindings);
        this.view = Objects.requireNonNull(view, "view");
        var world = new ArrayList<Binding>();
        var holds = new ArrayList<Binding>();
        var worldHolds = new ArrayList<Binding>();
        var byInput = new HashMap<Physical, Binding>();
        var held = new HashSet<String>();
        var worldHeld = new HashSet<String>();
        var cmds = new HashSet<Command>();
        var worldCmds = new HashSet<Command>();
        boolean zoomBinding = false;
        for (var binding : this.bindings) {
            if (byInput.putIfAbsent(new Physical(binding.device(), binding.code()), binding) != null)
                throw new IllegalArgumentException("Conflicting input binding: " + binding.device() + "/" + binding.code());
            if (!binding.seatedOnly()) world.add(binding);
            if (binding.action() == Action.ZOOM) {
                zoomBinding = true;
            }
            if (binding.action() == Action.HOLD) {
                holds.add(binding);
                held.add(binding.controlId());
                if (!binding.seatedOnly()) {
                    worldHolds.add(binding);
                    worldHeld.add(binding.controlId());
                }
            } else if (binding.action() == Action.PRESS || binding.action() == Action.SET
                    || binding.action() == Action.STEP || binding.action() == Action.STEP_HOLD) {
                var action = binding.action() == Action.STEP_HOLD ? Action.STEP : binding.action();
                var command = new Command(action, binding.controlId(), binding.value());
                cmds.add(command);
                if (!binding.seatedOnly()) worldCmds.add(command);
            }
        }
        worldBindings = List.copyOf(world);
        holdBindings = List.copyOf(holds);
        worldHoldBindings = List.copyOf(worldHolds);
        bindingsByInput = Map.copyOf(byInput);
        heldControls = Set.copyOf(held);
        worldHeldControls = Set.copyOf(worldHeld);
        commands = Set.copyOf(cmds);
        worldCommands = Set.copyOf(worldCmds);
        hasZoomBinding = zoomBinding;
    }

    public boolean seatedCapture() { return seatedCapture; }
    public List<Entry> pointedEntries() { return pointedEntries; }
    public List<Binding> bindings() { return bindings; }
    public View view() { return view; }
    public boolean allowsZoom() { return view.zoom() && hasZoomBinding; }

    public static Binding scrollUp(int step) { return Binding.scrollUp(step); }
    public static Binding scrollDown(int step) { return Binding.scrollDown(step); }
    public static Binding scrollUp(Action action, String controlId, int value) { return Binding.scrollUp(action, controlId, value); }
    public static Binding scrollDown(Action action, String controlId, int value) { return Binding.scrollDown(action, controlId, value); }

    public static boolean keyCode(int code) { return code >= 32 && code <= 348; }

    public List<Binding> bindings(boolean seated) {
        return seated ? bindings : worldBindings;
    }

    public List<Binding> holdBindings(boolean seated) {
        return seated ? holdBindings : worldHoldBindings;
    }

    public Binding binding(Device device, int code, boolean seated) {
        var binding = bindingsByInput.get(new Physical(device, code));
        return binding != null && (seated || !binding.seatedOnly()) ? binding : null;
    }

    /** Capture-bound operations must be explicitly declared. Direct mouse picking is validated separately. */
    public boolean accepts(ControlInput input, boolean seated) {
        if (!(seated ? heldControls : worldHeldControls).containsAll(input.held())) return false;
        if (!input.hasCommand()) return true;
        if (input.kind() == ControlInput.Kind.RELEASE_HANDLE)
            return input.value() == 0 && bindings(seated).stream().anyMatch(binding ->
                    binding.action() == Action.STEP_HOLD && binding.controlId().equals(input.controlId()));
        Action action = switch (input.kind()) {
            case PRESS -> Action.PRESS;
            case SET -> Action.SET;
            case STEP -> Action.STEP;
            case NONE, RELEASE_HANDLE -> throw new AssertionError();
        };
        return (seated ? commands : worldCommands).contains(new Command(action, input.controlId(), input.value()));
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof ControlInputLayout layout && seatedCapture == layout.seatedCapture
                && pointedEntries.equals(layout.pointedEntries) && bindings.equals(layout.bindings) && view.equals(layout.view);
    }

    @Override
    public int hashCode() {
        int result = Boolean.hashCode(seatedCapture);
        result = 31 * result + pointedEntries.hashCode();
        result = 31 * result + bindings.hashCode();
        return 31 * result + view.hashCode();
    }

    @Override
    public String toString() {
        return "ControlInputLayout[seatedCapture=" + seatedCapture + ", pointedEntries=" + pointedEntries
                + ", bindings=" + bindings + ", view=" + view + "]";
    }
}
