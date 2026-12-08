package willow.train.hexie.base.picking;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import willow.train.hexie.base.picking.ControlInputLayout.Action;
import willow.train.hexie.base.picking.ControlInputLayout.Binding;
import willow.train.hexie.base.picking.ControlInputLayout.Device;

/**
 * Pure-Java capture session state machine faithfully matching original HeXie's {@code SurfaceInputClient}:
 * - Monotonic capture request sequence (skipping 0) with rejection cooldown (20 ticks) and explicit EXIT lock-out.
 * - Periodic 10-tick held-state heartbeat when unchanged.
 * - {@link ControlStepRepeater} (7-tick cadence + opposing-key cancellation).
 * - Spring-return {@link ControlInput.Kind#RELEASE_HANDLE} when releasing the last STEP_HOLD key on a handle.
 * - Pointer/crosshair mode switching and active drag lock-out.
 */
public final class CaptureSession {
    public static final int HEARTBEAT_INTERVAL_TICKS = 10;
    public static final long REJECT_RETRY_DELAY_TICKS = 20L;
    public static final long TIMEOUT_TICKS = 30L;

    public enum Phase { OPEN, OPERATE, CLOSE, EXIT }

    /** Server-side timeout predicate matching {@code ControlCaptureSessions} (30 ticks inclusive). */
    public static boolean isWithinTimeout(long nowTick, long lastInputTick) {
        return nowTick - lastInputTick <= TIMEOUT_TICKS;
    }

    /** Server-side capture permission check matching {@code ControlCaptureSessions.validCapture}. */
    public static boolean allowsCapture(ControlInputLayout layout, boolean seated, boolean mayBuild,
                                        boolean allowsWorldControl, int entryKey) {
        Objects.requireNonNull(layout, "layout");
        if (seated) return layout.seatedCapture();
        return mayBuild && allowsWorldControl
                && layout.pointedEntries().stream().anyMatch(entry -> entry.key() == entryKey);
    }

    /** Whether a released/rejected session must emit an {@code accepted=false} capture packet ({@code requestId != 0}). */
    public static boolean shouldSendReleaseRejection(long requestId) {
        return requestId != 0L;
    }

    public interface Target {
        Object identity();
        boolean seated();
        boolean valid();
        boolean canCapture();
        ControlInputLayout layout();
        BlockControl control(String id);
        void send(Phase phase, int entryKey, ControlInput input, long requestId);
    }

    public interface Callbacks {
        /**
         * Pre-hook invoked BEFORE capture/binding matching so active handle drags always receive
         * mouse button releases (single {@code HIGHEST}-priority mouse entrypoint).
         */
        default boolean onRawMouseButton(int button, boolean pressed) { return false; }
        default void onPointerModeChanged(boolean pointerMode) {}
        default void onInteract(Target target, int mouseButton, boolean pointerMode) {}
        default void onZoom(double delta) {}
        default void onCancelDrag(Object targetIdentity) {}
        default boolean isDragging() { return false; }
    }

    private final ControlStepRepeater stepRepeater = new ControlStepRepeater();
    private final Set<Long> capturedKeys = new HashSet<>();
    private Target active;
    private Object exitedSeatIdentity;
    private long seatRetryAt = 0L;
    private Set<String> lastHeld = Set.of();
    private boolean pointerMode;
    private int inputTicks;
    private long requestSequence;
    private long activeRequestId;

    public Target activeTarget() { return active; }
    public boolean isCapturing() { return active != null && active.valid(); }
    public boolean pointerMode() { return pointerMode; }
    public Set<String> heldControls() { return isCapturing() ? lastHeld : Set.of(); }

    public void activate(Target target, int entryKey, Callbacks callbacks) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(callbacks, "callbacks");
        close(Phase.CLOSE, callbacks);
        active = target;
        pointerMode = false;
        inputTicks = 0;
        if (++requestSequence == 0L) ++requestSequence;
        activeRequestId = requestSequence;
        active.send(Phase.OPEN, entryKey, ControlInput.RELEASE, activeRequestId);
        callbacks.onPointerModeChanged(false);
    }

    public void activate(Target target, int entryKey, int entryScanCode, Callbacks callbacks) {
        activate(target, entryKey, callbacks);
        if (ControlInputLayout.keyCode(entryKey)) {
            capturedKeys.add(physicalKeyId(entryKey, entryScanCode));
        }
    }

    public void onCaptureResult(Object targetIdentity, boolean seated, long requestId, boolean accepted,
                                long gameTime, Callbacks callbacks) {
        Objects.requireNonNull(callbacks, "callbacks");
        if (active == null || requestId == 0L || requestId != activeRequestId
                || !Objects.equals(active.identity(), targetIdentity)
                || active.seated() != seated) {
            return;
        }
        if (!accepted) {
            if (active.seated()) {
                exitedSeatIdentity = active.identity();
                seatRetryAt = gameTime + REJECT_RETRY_DELAY_TICKS;
            }
            close(Phase.CLOSE, callbacks);
        }
    }

    public boolean canAutoEnterSeated(Object seatIdentity, long gameTime) {
        if (Objects.equals(seatIdentity, exitedSeatIdentity)) {
            if (gameTime >= seatRetryAt) {
                exitedSeatIdentity = null;
            } else {
                return false;
            }
        }
        return active == null || !Objects.equals(active.identity(), seatIdentity);
    }

    public void clearExitedSeat() {
        exitedSeatIdentity = null;
    }

    public void tick(boolean gameplayActive, boolean blocked, long gameTime,
                     BiPredicate<Device, Integer> physicallyDown, Callbacks callbacks) {
        Objects.requireNonNull(callbacks, "callbacks");
        if (active != null && (!active.valid() || !active.canCapture() || blocked || !gameplayActive)) {
            close(Phase.CLOSE, callbacks);
            return;
        }
        if (active == null) {
            if (gameplayActive && !blocked && physicallyDown != null && !capturedKeys.isEmpty()) {
                capturedKeys.removeIf(id -> !physicallyDown.test(Device.KEY, keyCodeOf(id)));
            }
            return;
        }
        Objects.requireNonNull(physicallyDown, "physicallyDown");

        Set<String> holds = computeHeldBindings(physicallyDown);
        if (!holds.equals(lastHeld) || ++inputTicks % HEARTBEAT_INTERVAL_TICKS == 0) {
            sendOperate(new ControlInput("", 0, ControlInput.Kind.NONE, holds));
        }

        for (Binding step : stepRepeater.tick(active.layout().bindings(active.seated()),
                b -> b.device() != Device.SCROLL && physicallyDown.test(b.device(), b.code()))) {
            sendOperate(new ControlInput(step.controlId(), step.value(), ControlInput.Kind.STEP, holds));
        }
    }

    public boolean onKey(int keyCode, int scanCode, boolean pressed, boolean repeat,
                         BiPredicate<Device, Integer> physicallyDown, Callbacks callbacks) {
        Objects.requireNonNull(callbacks, "callbacks");
        long physicalId = physicalKeyId(keyCode, scanCode);
        if (!pressed && !repeat) {
            if (capturedKeys.remove(physicalId)) {
                if (isCapturing()) {
                    Objects.requireNonNull(physicallyDown, "physicallyDown");
                    Binding released = active.layout().binding(Device.KEY, keyCode, active.seated());
                    boolean anotherHeld = released != null && active.layout().bindings(active.seated()).stream()
                            .anyMatch(other -> other.action() == Action.STEP_HOLD && other.code() != keyCode
                                    && other.controlId().equals(released.controlId())
                                    && other.device() != Device.SCROLL
                                    && physicallyDown.test(other.device(), other.code()));
                    Set<String> holds = computeHeldBindings(physicallyDown);
                    if (!anotherHeld && released != null && released.action() == Action.STEP_HOLD
                            && active.control(released.controlId()) instanceof BlockControl.Handle handle
                            && handle.hasSpringReturn()) {
                        sendOperate(new ControlInput(handle.id(), 0, ControlInput.Kind.RELEASE_HANDLE, holds));
                    } else {
                        sendOperate(new ControlInput("", 0, ControlInput.Kind.NONE, holds));
                    }
                }
                return true;
            }
            return false;
        }
        if (repeat && capturedKeys.contains(physicalId)) return true;
        if (!isCapturing()) {
            if (pressed) capturedKeys.remove(physicalId);
            return false;
        }
        Binding binding = active.layout().binding(Device.KEY, keyCode, active.seated());
        if (binding == null) {
            if (pressed) capturedKeys.remove(physicalId);
            return false;
        }
        capturedKeys.add(physicalId);
        if (!repeat) dispatch(binding, true, 1.0, physicallyDown, callbacks);
        return true;
    }

    public boolean onMouseButton(int button, boolean pressed,
                                 BiPredicate<Device, Integer> physicallyDown, Callbacks callbacks) {
        Objects.requireNonNull(callbacks, "callbacks");
        if (callbacks.onRawMouseButton(button, pressed)) return true;
        if (!isCapturing()) return false;
        Binding binding = active.layout().binding(Device.MOUSE, button, active.seated());
        if (binding == null) return false;
        dispatch(binding, pressed, 1.0, physicallyDown, callbacks);
        return true;
    }

    public boolean onScroll(double scrollDeltaY,
                            BiPredicate<Device, Integer> physicallyDown, Callbacks callbacks) {
        Objects.requireNonNull(callbacks, "callbacks");
        if (!isCapturing() || scrollDeltaY == 0.0 || !Double.isFinite(scrollDeltaY)) return false;
        Binding binding = active.layout().binding(Device.SCROLL, scrollDeltaY > 0 ? 1 : -1, active.seated());
        if (binding == null) return false;
        dispatch(binding, true, Math.abs(scrollDeltaY), physicallyDown, callbacks);
        return true;
    }

    public void close(Phase reason, Callbacks callbacks) {
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(callbacks, "callbacks");
        Target closing = active;
        active = null;
        activeRequestId = 0L;
        lastHeld = Set.of();
        stepRepeater.reset();
        boolean resetPointer = pointerMode;
        pointerMode = false;
        try {
            if (closing != null) {
                try {
                    callbacks.onCancelDrag(closing.identity());
                } finally {
                    closing.send(reason, -1, ControlInput.RELEASE, 0L);
                }
            }
        } finally {
            if (resetPointer) {
                callbacks.onPointerModeChanged(false);
            }
        }
    }

    private void dispatch(Binding binding, boolean pressed, double amount,
                          BiPredicate<Device, Integer> physicallyDown, Callbacks callbacks) {
        if (binding.action() == Action.HOLD) {
            sendOperate(new ControlInput("", 0, ControlInput.Kind.NONE, computeHeldBindings(physicallyDown)));
            return;
        }
        if (!pressed) return;
        switch (binding.action()) {
            case PRESS -> sendOperate(new ControlInput(binding.controlId(), binding.value(),
                    ControlInput.Kind.PRESS, computeHeldBindings(physicallyDown)));
            case SET -> sendOperate(new ControlInput(binding.controlId(), binding.value(),
                    ControlInput.Kind.SET, computeHeldBindings(physicallyDown)));
            case STEP -> sendOperate(new ControlInput(binding.controlId(), binding.value(),
                    ControlInput.Kind.STEP, computeHeldBindings(physicallyDown)));
            case POINTER -> {
                if (callbacks.isDragging()) return;
                pointerMode = !pointerMode;
                callbacks.onPointerModeChanged(pointerMode);
            }
            case INTERACT -> {
                if (callbacks.isDragging()) return;
                callbacks.onInteract(active, binding.device() == Device.MOUSE ? binding.code() : -1, pointerMode);
            }
            case EXIT -> {
                if (active.seated()) {
                    exitedSeatIdentity = active.identity();
                    seatRetryAt = Long.MAX_VALUE;
                }
                close(Phase.EXIT, callbacks);
            }
            case ZOOM -> {
                if (active.layout().allowsZoom() && !callbacks.isDragging()) {
                    callbacks.onZoom(binding.value() * amount);
                }
            }
            default -> { }
        }
    }

    private Set<String> computeHeldBindings(BiPredicate<Device, Integer> physicallyDown) {
        if (active == null) return Set.of();
        Set<String> result = new HashSet<>();
        for (Binding b : active.layout().holdBindings(active.seated())) {
            if (b.device() != Device.SCROLL && physicallyDown.test(b.device(), b.code())) {
                result.add(b.controlId());
            }
        }
        return Set.copyOf(result);
    }

    private void sendOperate(ControlInput input) {
        if (active == null) return;
        active.send(Phase.OPERATE, -1, input, 0L);
        lastHeld = input.held();
    }

    private static long physicalKeyId(int keyCode, int scanCode) {
        return (((long) keyCode) << 32) | (scanCode & 0xFFFFFFFFL);
    }

    private static int keyCodeOf(long physicalId) {
        return (int) (physicalId >> 32);
    }
}
