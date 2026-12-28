package willow.train.hexie.traincontrol.cab;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.OmniHandleControl;

/**
 * Pure-Java 1:1 port of legacy HeXie {@code CabDeskControls} with authoritative
 * mounted-module ownership dispatch via {@link ControlSurface#owner(String)}.
 */
public final class CabDeskControls {
    private CabDeskControls() {}

    /** Result of a simple/shunting mode toggle attempt, carrying any blocked readiness notice. */
    public record ToggleResult(CabState state, boolean changed, TextSpec blockedNotice) {
        public ToggleResult {
            Objects.requireNonNull(state, "state");
        }

        /** Returns the blocked notice if rejected, or the mode-change notice if transitioned. */
        public Optional<TextSpec> notice() {
            if (blockedNotice != null) return Optional.of(blockedNotice);
            return changed ? CabModeNotifications.modeChangeNotice(!state.simple(), state.simple()) : Optional.empty();
        }
    }

    /**
     * Applies a {@link ControlInput} through a {@link CabControlHost} using exact {@link ControlSurface#owner(String)}
     * module ownership dispatch so mounted modules (e.g. {@code Ctcs2Panel.Button.DISPLAY_SWITCH}) receive their
     * own gestures without any hardcoded ID bypasses.
     *
     * @return updated {@link CabState}, or {@code null} if the control ID or gesture is rejected.
     */
    public static CabState applyControlInput(CabControlHost host, BlockStateData block,
                                             CabState current, ControlInput input, double speedMps) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(current, "current");
        if (input == null) return current;
        String cid = input.controlId();
        if (cid == null || cid.isEmpty() || input.kind() == ControlInput.Kind.NONE) {
            if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite cab speed");
            CabState updated = current.withApproach(hasApproachHeld(input.held()));
            return applyHeldUpdate(host, block, updated, input.held(), speedMps);
        }
        if (isToggleSimpleId(cid)) {
            if (input.kind() != ControlInput.Kind.PRESS || input.value() != 0) {
                return null;
            }
            if (!host.keyboardActions(block, current.simple()).contains(CabControlHost.KeyboardAction.TOGGLE_SIMPLE)) {
                if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite cab speed");
                return null;
            }
            ToggleResult toggle = tryToggleSimpleMode(host, block, current, speedMps);
            return toggle.changed() ? toggle.state().withApproach(hasApproachHeld(input.held())) : current;
        }
        ControlSurface surface = host.surfaceGeometry(block);
        if (surface.control(cid) == null) return null;
        ControlInput normalized = CabControlLayouts.normalizeInput(host, block, current, input);
        if (normalized == null) return null;
        CabState after = normalized.hasCommand()
                ? operateControls(host, block, cid, normalized.value(), current, speedMps) : current;
        if (after == null) return null;
        boolean modeChanged = current.simple() != after.simple() || current.automatic() != after.automatic();
        CabState updated = after.withApproach(!modeChanged && hasApproachHeld(input.held()));
        return applyHeldUpdate(host, block, updated, input.held(), speedMps);
    }

    static CabState applyHeldUpdate(CabControlHost host, BlockStateData block,
                                    CabState state, Set<String> held, double speedMps) {
        CabTrainControl desk = host.trainControl(block);
        if (desk == null || desk == CabTrainControl.NONE) return state;
        ControlState before = host.surfaceState(block, state);
        CabTrainRequest req = state.request();
        CabTrainControl.Result res = desk.updateHeld(held != null ? held : Set.of(), before, req, speedMps);
        if (res == null || (res.surface().equals(before) && res.request().equals(req))) {
            return state;
        }
        return accept(state, res.request(), res.surface().positions(), speedMps);
    }

    /**
     * Applies a {@link ControlInput} through a desk's {@link CabTrainControl} and declared control list.
     * Prefer {@link #applyControlInput(CabControlHost, BlockStateData, CabState, ControlInput, double)} whenever
     * a {@link ControlSurface} with mounted modules is available.
     */
    public static CabState applyControlInput(CabTrainControl desk, List<? extends BlockControl> controls,
                                             CabState current, ControlInput input, double speedMps) {
        Objects.requireNonNull(controls, "controls");
        Objects.requireNonNull(current, "current");
        if (input == null) return current;
        String cid = input.controlId();
        if (cid == null || cid.isEmpty() || input.kind() == ControlInput.Kind.NONE) {
            if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite cab speed");
            CabState updated = current.withApproach(hasApproachHeld(input.held()));
            return applyHeldUpdate(desk, updated, input.held(), speedMps);
        }
        if (isToggleSimpleId(cid)) {
            if (input.kind() != ControlInput.Kind.PRESS || input.value() != 0) {
                return null;
            }
            ToggleResult toggle = tryToggleSimpleMode(desk, CabControlLayouts.neutralPositionsFor(desk), current, speedMps);
            return toggle.changed() ? toggle.state().withApproach(hasApproachHeld(input.held())) : current;
        }
        BlockControl target = null;
        for (BlockControl c : controls) {
            if (c != null && cid.equals(c.id())) {
                target = c;
                break;
            }
        }
        if (target == null) return null;
        CabTrainControl effectiveDesk = desk != null ? desk : CabTrainControl.NONE;
        ControlState surface = current.surface(effectiveDesk);
        Integer value = resolveControlValue(target, surface, input);
        if (value == null) return null;
        boolean stationaryRelease = input.kind() == ControlInput.Kind.RELEASE_HANDLE
                && target instanceof OmniHandleControl handle && value == handle.notch(surface);
        CabState after = stationaryRelease ? current
                : operateControls(controls, effectiveDesk, cid, value, current, speedMps);
        if (after == null) return null;
        boolean modeChanged = current.simple() != after.simple() || current.automatic() != after.automatic();
        CabState updated = after.withApproach(!modeChanged && hasApproachHeld(input.held()));
        return applyHeldUpdate(effectiveDesk, updated, input.held(), speedMps);
    }

    private static CabState applyHeldUpdate(CabTrainControl desk, CabState state, Set<String> held, double speedMps) {
        if (desk == null || desk == CabTrainControl.NONE) return state;
        ControlState before = state.surface(desk);
        CabTrainRequest req = state.request();
        CabTrainControl.Result res = desk.updateHeld(held != null ? held : Set.of(), before, req, speedMps);
        if (res == null || (res.surface().equals(before) && res.request().equals(req))) {
            return state;
        }
        return accept(state, res.request(), res.surface().positions(), speedMps);
    }

    /**
     * Attempts to toggle detailed driving vs. simple shunting mode, validating declared {@code TOGGLE_SIMPLE}
     * keyboard action ownership and {@link SimpleCabControls.ShuntingReadiness} against the host's declared
     * {@link CabNeutralPositions} and {@link CabControlHost#surfaceState}.
     */
    public static ToggleResult tryToggleSimpleMode(CabControlHost host, BlockStateData block,
                                                   CabState current, double speedMps) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(current, "current");
        if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite cab speed");
        if (!host.keyboardActions(block, current.simple()).contains(CabControlHost.KeyboardAction.TOGGLE_SIMPLE)) {
            return new ToggleResult(current, false, null);
        }
        CabTrainControl desk = host.trainControl(block);
        if (desk == null || desk == CabTrainControl.NONE) {
            return new ToggleResult(current, false, null);
        }
        if (!current.simple()) {
            var readiness = SimpleCabControls.ShuntingReadiness.read(
                    host.neutralPositions(block), host.surfaceState(block, current), current.request());
            if (!readiness.ready()) {
                return new ToggleResult(current, false, CabModeNotifications.shuntingBlockedNotice(readiness));
            }
        }
        return new ToggleResult(current.withSimple(!current.simple()), true, null);
    }

    /** Attempts to toggle simple shunting mode using explicit desk control and neutral detent rules. */
    public static ToggleResult tryToggleSimpleMode(CabTrainControl desk, CabNeutralPositions neutralPositions,
                                                   CabState current, double speedMps) {
        Objects.requireNonNull(current, "current");
        if (!Double.isFinite(speedMps)) throw new IllegalArgumentException("Non-finite cab speed");
        if (desk == null || desk == CabTrainControl.NONE) {
            return new ToggleResult(current, false, null);
        }
        CabNeutralPositions positions = neutralPositions != null ? neutralPositions : CabNeutralPositions.FROM_REQUEST;
        if (!current.simple()) {
            var readiness = SimpleCabControls.ShuntingReadiness.read(
                    positions, current.surface(desk), current.request());
            if (!readiness.ready()) {
                return new ToggleResult(current, false, CabModeNotifications.shuntingBlockedNotice(readiness));
            }
        }
        return new ToggleResult(current.withSimple(!current.simple()), true, null);
    }

    /** Applies spring-return detent release on capture close/exit using the host's surface controls. */
    public static CabState releaseSpringHandles(CabControlHost host, BlockStateData block,
                                                CabState current, double speedMps) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(block, "block");
        if (current == null) return null;
        CabState state = current;
        for (BlockControl c : host.surfaceGeometry(block).controls()) {
            if (c instanceof BlockControl.Handle handle && handle.hasSpringReturn()) {
                ControlState surface = host.surfaceState(block, state);
                int curNotch = handle.notch(surface);
                int released = handle.releasedNotch(curNotch);
                if (released != curNotch) {
                    CabState next = operateControls(host, block, handle.id(), released, state, speedMps);
                    if (next != null) state = next;
                }
            }
        }
        return state;
    }

    /** Applies spring-return detent release on capture close/exit (e.g., CRH1A master controller). */
    public static CabState releaseSpringHandles(CabTrainControl desk, List<? extends BlockControl> controls,
                                                CabState current, double speedMps) {
        Objects.requireNonNull(controls, "controls");
        if (current == null) return null;
        CabTrainControl effectiveDesk = desk != null ? desk : CabTrainControl.NONE;
        CabState state = current;
        for (BlockControl c : controls) {
            if (c instanceof BlockControl.Handle handle && handle.hasSpringReturn()) {
                ControlState surface = state.surface(effectiveDesk);
                int curNotch = handle.notch(surface);
                int released = handle.releasedNotch(curNotch);
                if (released != curNotch) {
                    CabState next = operateControls(controls, effectiveDesk, handle.id(), released, state, speedMps);
                    if (next != null) state = next;
                }
            }
        }
        return state;
    }

    /**
     * Releases CRH1A spring-return handle detents ({@code DRIVE_UP}/{@code DRIVE_DOWN} -> {@code DRIVE}, preserving
     * active {@code TARGET_SPEED}) when capture ends on a running carriage or static bench console
     * (verbatim {@code EmuBlockInteract.ForCRH1DrivingConsoleBlock.endCapture}).
     */
    public static CabState releaseSpringReturnOnEndCapture(ConsoleKind kind, CabState state) {
        return releaseSpringReturnOnEndCapture(kind, state, 0.0);
    }

    public static CabState releaseSpringReturnOnEndCapture(ConsoleKind kind, CabState state, double speedMps) {
        if (state == null || kind != ConsoleKind.CRH1A) return state;
        return releaseSpringHandles(Crh1CabControls.INSTANCE, Crh1CabControls.CONTROLS, state, speedMps);
    }

    public static CabState synchronize(CabTrainControl desk, CabState previous, CabState source, int relativeDirection) {
        var next = normalize(desk, previous.withDemands(source.input().direction(relativeDirection), source.brakes()));
        next = next.withEnabled(desk.synchronizedEnabled(next.request()));
        var surface = desk.synchronize(new ControlState(previous.handlePositions()), synchronizedRequest(next));
        return withSurface(next, surface);
    }

    public static CabState synchronize(CabControlHost host, BlockStateData block, CabState previous, CabState source, int relativeDirection) {
        var next = synchronize(host.trainControl(block), previous, source, relativeDirection);
        var surface = new ControlState(next.handlePositions());
        var request = synchronizedRequest(next);
        for (var mount : host.surfaceGeometry(block).mounts()) {
            if (mount.module() instanceof CabTrainControl module) {
                surface = module.synchronize(surface, request);
            }
        }
        return withSurface(next, surface);
    }

    private static CabTrainRequest synchronizedRequest(CabState state) {
        return new CabTrainRequest(state.input().power(), state.input().brake(), state.input().reverser(),
                state.deskEnabled(), state.automatic(), state.brakes().parking(),
                state.brakes().emergencyHandle() || state.brakes().emergencyLatched(), false, state.approachHeld());
    }

    private static CabState withSurface(CabState state, ControlState surface) {
        return new CabState(state.input(), state.mode(), state.brakes(), state.approachHeld(),
                state.deskEnabled(), state.simple(), surface.positions());
    }

    public static CabState normalize(CabTrainControl desk, CabState state) {
        int direction = desk.normalizeDirection(state.request());
        if (direction == state.input().reverser()) return state;
        var input = new CabState.Input(state.input().power(), state.input().brake(), direction);
        var next = state.withDemands(input, state.brakes());
        next = next.withEnabled(desk.synchronizedEnabled(next.request()));
        return withSurface(next, desk.restore(new ControlState(next.handlePositions()), next.request()));
    }

    public static CabState operateControls(List<? extends BlockControl> declared, CabTrainControl desk,
                                           String id, int value, CabState previous, double speed) {
        previous = normalize(desk, previous);
        var byId = new LinkedHashMap<String, BlockControl>();
        for (var control : declared) byId.putIfAbsent(control.id(), control);
        return operateControls(byId.get(id), desk, value, previous.surface(desk), previous, speed);
    }

    /** Legacy HeXie {@code CabDeskControls.operateControls} module ownership dispatch via {@code surface.owner(id)}. */
    public static CabState operateControls(CabControlHost host, BlockStateData block, String id, int value, CabState previous, double speed) {
        previous = normalize(host.trainControl(block), previous);
        var surface = host.surfaceGeometry(block);
        ControlSurface.Module module = surface.owner(id);
        CabTrainControl owner = module == null ? host.trainControl(block)
                : module instanceof CabTrainControl mounted ? mounted : CabTrainControl.NONE;
        return operateControls(surface.control(id), owner, value, host.surfaceState(block, previous), previous, speed);
    }

    /** Resolve the same declared owner used by {@link #operateControls}, without inferring meaning from control IDs. */
    public static Set<CabTrainControl.Demand> operatedDemands(CabControlHost host, BlockStateData block, String id) {
        var surface = host.surfaceGeometry(block);
        var control = surface.control(id);
        if (control == null) return Set.of();
        ControlSurface.Module module = surface.owner(id);
        CabTrainControl owner = module == null ? host.trainControl(block)
                : module instanceof CabTrainControl mounted ? mounted : CabTrainControl.NONE;
        return Set.copyOf(owner.operatedDemands(control));
    }

    private static CabState operateControls(BlockControl target, CabTrainControl owner,
                                            int value, ControlState before, CabState previous, double speed) {
        if (target == null || !target.accepts(value)) return null;
        var after = before.after(target, value);
        var result = owner.operate(target, value, before, after, previous.request(), speed);
        return accept(previous, result.request(), result.surface().positions(), speed);
    }

    public static CabState accept(CabState previous, CabTrainRequest request, Map<String, Integer> positions, double speed) {
        var brakes = CabBrakeConversion.operate(previous.brakes(), request, speed);
        var mode = request.automatic() ? CabState.Mode.AUTOMATIC : CabState.Mode.MANUAL;
        return new CabState(new CabState.Input(request.power(), brakes.brake(), request.reverser()), mode,
                brakes.state(), request.approach(), request.enabled(), previous.simple(), positions);
    }

    private static boolean isToggleSimpleId(String cid) {
        return CabControlLayouts.InputAction.TOGGLE_SIMPLE.id().equals(cid) || "toggle_simple".equals(cid);
    }

    private static boolean hasApproachHeld(Set<String> held) {
        return held.contains(CabControlLayouts.InputAction.APPROACH.id()) || held.contains("approach");
    }

    /** Legacy HeXie {@code ControlInputPacket.normalize} rules for the list-backed overload. */
    private static Integer resolveControlValue(BlockControl target, ControlState surface, ControlInput input) {
        if (input.kind() == ControlInput.Kind.RELEASE_HANDLE) {
            if (!(target instanceof BlockControl.Handle handle) || !handle.hasSpringReturn() || input.value() != 0) {
                return null;
            }
            int released = handle.releasedNotch(handle.notch(surface));
            return handle.validNotches().contains(released) ? released : null;
        }
        if (input.kind() == ControlInput.Kind.STEP) {
            if (!(target instanceof BlockControl.Handle handle) || Math.abs((long) input.value()) != 1) {
                return null;
            }
            List<Integer> notches = handle.validNotches();
            if (notches.isEmpty()) return null;
            int idx = notches.indexOf(handle.notch(surface));
            if (idx < 0) return null;
            return notches.get(MathClamp.clamp(idx + input.value(), 0, notches.size() - 1));
        }
        if (input.kind() == ControlInput.Kind.PRESS && !(target instanceof BlockControl.Button)
                || input.kind() == ControlInput.Kind.SET && !(target instanceof BlockControl.Handle)
                || !target.accepts(input.value())) {
            return null;
        }
        if (input.kind() == ControlInput.Kind.SET && target instanceof BlockControl.Handle handle
                && !handle.validNotches().contains(input.value())) {
            return null;
        }
        return input.value();
    }
}
