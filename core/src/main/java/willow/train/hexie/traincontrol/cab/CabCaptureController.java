package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.CaptureSession;
import willow.train.hexie.base.picking.ControlInput;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.base.picking.ControlInputLayout.Binding;
import willow.train.hexie.base.picking.ControlInputLayout.Device;
import willow.train.hexie.base.picking.ControlInputLayout.View;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.SliderTrack;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.VisualTravelTracker;

/**
 * Pure-Java client-side cab capture, zoom, handle-drag, caption, and key-hint controller faithfully
 * reproducing original HeXie's {@code SurfaceInputClient}, {@code SurfaceInputView},
 * {@code SurfaceInteraction}, {@code SurfaceHandleDrag}, {@code SurfaceControlCaption},
 * {@code SurfacePointerQuery}, and {@code Crh2CabKeyHint}:
 * <ul>
 *   <li>Exact {@code LOWEST}-priority perspective zoom formula:
 *       {@code zoom = clamp(zoom * 1.12^steps, 0.5, 4.0)} and
 *       {@code fov = 2 * atan(tan(baseFov / 2) / zoom)} (detailed mode only).</li>
 *   <li>Authoritative server-driven {@code simple} mode synchronization from {@code CaptureResult} /
 *       {@code HandleState} updates (never optimistically flipping {@code simple} on {@code 'Q'}).</li>
 *   <li>Single {@code HIGHEST}-priority mouse button entrypoint via {@link CaptureSession#onMouseButton}
 *       with {@link CaptureSession.Callbacks#onRawMouseButton} releasing active handle drags first.</li>
 *   <li>All 3 original cab interactions (Directive 6): pointed {@code 'E'} entry capture + hint caption,
 *       held {@code STEP_HOLD} caption superseding hover tooltip, and unseated world-console hover +
 *       {@code directClick} (button {@code OPERATE} or handle drag {@code BEGIN}/{@code UPDATE}/{@code END}
 *       without activating full capture).</li>
 *   <li>Unified Z0 {@link SliderTrack} detent snapping (zero {@code CabSliderTrack}).</li>
 * </ul>
 */
public final class CabCaptureController {
    /** Default neutral camera zoom factor ({@code SurfaceInputView.java:18}). */
    public static final double DEFAULT_ZOOM = 1.0;
    /** Minimum allowed perspective zoom factor ({@code SurfaceInputView.java:26}). */
    public static final double MIN_ZOOM = 0.5;
    /** Maximum allowed perspective zoom factor ({@code SurfaceInputView.java:26}). */
    public static final double MAX_ZOOM = 4.0;
    /** Exponential per-scroll-step zoom multiplier ({@code SurfaceInputView.java:26}). */
    public static final double ZOOM_STEP_BASE = 1.12;
    /** Default camera vertical FOV in degrees ({@code SurfaceInputView.java:19}). */
    public static final double DEFAULT_FOV_DEGREES = 70.0;
    /** Drag update keepalive cadence in game ticks ({@code SurfaceHandleDrag.java:109}). */
    public static final long DRAG_HEARTBEAT_TICKS = 10L;
    /** Default 4-block interaction reach ({@code ControlSurface.DEFAULT_REACH}). */
    public static final double DEFAULT_REACH = ControlSurface.DEFAULT_REACH;
    /** Sentinel UUID matching no carriage (static world benches). */
    public static final UUID NO_CARRIAGE = new UUID(0L, 0L);

    private static final int MAX_MOUSE_BUTTON = 7;

    /** Full transport phase matching original {@code ControlInputPacketPhase} (capture + handle drag). */
    public enum DispatchPhase {
        OPEN, OPERATE, CLOSE, EXIT, BEGIN, UPDATE, END;

        public static DispatchPhase fromCapturePhase(CaptureSession.Phase phase) {
            Objects.requireNonNull(phase, "phase");
            return switch (phase) {
                case OPEN -> OPEN;
                case OPERATE -> OPERATE;
                case CLOSE -> CLOSE;
                case EXIT -> EXIT;
            };
        }

        /** Maps drag phases onto {@link CaptureSession.Phase#OPERATE} for 4-phase transports. */
        public CaptureSession.Phase toCapturePhase() {
            return switch (this) {
                case OPEN -> CaptureSession.Phase.OPEN;
                case CLOSE -> CaptureSession.Phase.CLOSE;
                case EXIT -> CaptureSession.Phase.EXIT;
                case OPERATE, BEGIN, UPDATE, END -> CaptureSession.Phase.OPERATE;
            };
        }
    }

    /** Result of an uncaptured {@link #directClick} attempt on a console surface control. */
    public enum DirectClickResult {
        IGNORED,
        CONSUMED_BUTTON,
        CONSUMED_DRAG_BEGIN;

        public boolean consumed() {
            return this != IGNORED;
        }
    }

    /** Stable identity key for a console (carriage UUID + local cell, or world/bench UUID + world cell). */
    public record CabTargetKey(UUID targetId, Cell cell) {
        public CabTargetKey {
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /** Seated-qualified capture/drag target identity matching original {@code SurfaceInputTarget.Identity}. */
    public record CaptureTargetIdentity(CabTargetKey key, boolean seated) {
        public CaptureTargetIdentity {
            Objects.requireNonNull(key, "key");
        }

        public static CaptureTargetIdentity of(ConsoleDescriptor descriptor) {
            Objects.requireNonNull(descriptor, "descriptor");
            return new CaptureTargetIdentity(descriptor.key(), descriptor.seated());
        }
    }

    /** Metadata identifying a static world or moving carriage driving console target. */
    public record ConsoleDescriptor(
            boolean inCarriage,
            UUID trainId,
            UUID targetId,
            Cell cell,
            Face facing,
            ConsoleKind kind,
            boolean seated
    ) {
        public ConsoleDescriptor {
            Objects.requireNonNull(targetId, "targetId");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(kind, "kind");
            trainId = trainId != null ? trainId : targetId;
            facing = normalizeHorizontal(facing);
        }

        public CabTargetKey key() {
            return new CabTargetKey(targetId, cell);
        }

        public CaptureTargetIdentity captureIdentity() {
            return new CaptureTargetIdentity(key(), seated);
        }

        public ConsoleDescriptor withSeated(boolean seated) {
            return new ConsoleDescriptor(inCarriage, trainId, targetId, cell, facing, kind, seated);
        }

        public ConsoleDescriptor withFacing(Face facing) {
            return new ConsoleDescriptor(inCarriage, trainId, targetId, cell, facing, kind, seated);
        }
    }

    /** Outbound control command emitted to the thin MC network adapter (or captured by unit tests). */
    public record DispatchedCommand(
            DispatchPhase phase,
            ConsoleDescriptor descriptor,
            int entryKey,
            ControlInput input,
            long requestId,
            Vec hitPoint
    ) {
        public DispatchedCommand {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(descriptor, "descriptor");
            Objects.requireNonNull(input, "input");
            hitPoint = hitPoint != null ? hitPoint : Vec.ZERO;
        }
    }

    /** Result of picking a physical control on a console surface, optionally carrying GUI drag anchors. */
    public record ControlPick(
            BlockControl control,
            Vec hitPoint,
            double anchorGuiCoord,
            int guiExtent,
            double originalNormX,
            double originalNormY
    ) {
        public ControlPick {
            Objects.requireNonNull(control, "control");
            hitPoint = hitPoint != null ? hitPoint : Vec.ZERO;
            guiExtent = Math.max(1, guiExtent);
            anchorGuiCoord = Double.isFinite(anchorGuiCoord) ? anchorGuiCoord : guiExtent / 2.0;
            originalNormX = Double.isFinite(originalNormX) ? MathClamp.clamp(originalNormX, 0.0, 1.0) : 0.5;
            originalNormY = Double.isFinite(originalNormY) ? MathClamp.clamp(originalNormY, 0.0, 1.0) : 0.5;
        }

        public ControlPick(BlockControl control, Vec hitPoint) {
            this(control, hitPoint, 120.0, 240, 0.5, 0.5);
        }

        public ControlPick(CabConsoleGeometry.ControlHit hit) {
            this(Objects.requireNonNull(hit, "hit").control(),
                    new Vec(hit.cell().x() + hit.blockLocalPoint().x(),
                            hit.cell().y() + hit.blockLocalPoint().y(),
                            hit.cell().z() + hit.blockLocalPoint().z()));
        }
    }

    /** Result of intersecting a player's interaction ray with a declared {@link ControlInputLayout.Entry}. */
    public record PointedEntryCandidate(
            ConsoleDescriptor descriptor,
            ControlInputLayout layout,
            boolean simple,
            ControlInputLayout.Entry entry,
            double distance,
            Vec hitPoint,
            Vec blockLocalPoint,
            BooleanSupplier validityCheck,
            BooleanSupplier canCaptureCheck
    ) {
        public PointedEntryCandidate {
            Objects.requireNonNull(descriptor, "descriptor");
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(entry, "entry");
            Objects.requireNonNull(hitPoint, "hitPoint");
            Objects.requireNonNull(blockLocalPoint, "blockLocalPoint");
            validityCheck = validityCheck != null ? validityCheck : () -> true;
            canCaptureCheck = canCaptureCheck != null ? canCaptureCheck : () -> true;
        }

        public boolean canCapture() {
            return canCaptureCheck.getAsBoolean();
        }
    }

    /** Pure-Java model describing which caption tooltip should be drawn by {@code SurfaceControlCaption}. */
    public sealed interface CaptionSpec permits CaptionSpec.Hover, CaptionSpec.Held, CaptionSpec.Entry, CaptionSpec.Drag {
        enum Kind { HOVER, HELD, ENTRY, DRAG }

        Kind kind();

        /** Formatted control name + value line verbatim to {@code SurfaceControlCaption.label}. */
        record ControlLine(BlockControl control, TextSpec name, TextSpec value) {
            public ControlLine {
                Objects.requireNonNull(control, "control");
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(value, "value");
            }

            /** Computes exact value text, hiding values on handles with no interactive detents ({@code SurfaceControlCaption.java:70-71}). */
            public static ControlLine of(BlockControl control, ControlState state) {
                Objects.requireNonNull(control, "control");
                ControlState effective = state != null ? state : ControlState.EMPTY;
                TextSpec val = (control instanceof BlockControl.Handle handle
                        && SliderTrack.interactiveNotches(handle).isEmpty())
                        ? TextSpec.empty()
                        : control.valueText(effective);
                return new ControlLine(control, control.nameText(), val != null ? val : TextSpec.empty());
            }
        }

        /** Hovered control tooltip (either while capturing or unseated world-console hover). */
        record Hover(ControlLine line, ControlState state, boolean pointerMode) implements CaptionSpec {
            public Hover {
                Objects.requireNonNull(line, "line");
                state = state != null ? state : ControlState.EMPTY;
            }

            @Override public Kind kind() { return Kind.HOVER; }
            public BlockControl control() { return line.control(); }
        }

        /** Physically held {@code STEP_HOLD} controls tooltip superseding hover while capturing. */
        record Held(List<ControlLine> lines, List<BlockControl> controls, ControlState state) implements CaptionSpec {
            public Held {
                lines = List.copyOf(lines);
                controls = List.copyOf(controls);
                state = state != null ? state : ControlState.EMPTY;
                if (lines.isEmpty()) {
                    throw new IllegalArgumentException("Held caption requires at least one control");
                }
            }

            @Override public Kind kind() { return Kind.HELD; }
        }

        /** Uncaptured pointed-entry prompt from {@link ControlInputLayout.Entry#hint()}. */
        record Entry(int entryKey, List<TextSpec> lines) implements CaptionSpec {
            public Entry {
                lines = List.copyOf(lines);
                if (lines.isEmpty()) {
                    throw new IllegalArgumentException("Entry caption requires at least one line");
                }
            }

            @Override public Kind kind() { return Kind.ENTRY; }
        }

        /** Live handle drag detent tooltip. */
        record Drag(BlockControl.Handle handle, int notch, TextSpec name, TextSpec value) implements CaptionSpec {
            public Drag {
                Objects.requireNonNull(handle, "handle");
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(value, "value");
            }

            @Override public Kind kind() { return Kind.DRAG; }
        }
    }

    /** Authentic {@code Crh2CabKeyHint} action-bar overlay specification (shown once per detailed-mode entry). */
    public record KeyHintSpec(
            String translationKey,
            KeyPair reverserKeys,
            KeyPair brakeKeys,
            KeyPair powerKeys,
            TextSpec plainText
    ) {
        public record KeyPair(String first, String second) {
            public KeyPair {
                Objects.requireNonNull(first, "first");
                Objects.requireNonNull(second, "second");
            }
        }

        public static final KeyHintSpec CRH2A_DETAILED = new KeyHintSpec(
                CabControlLayouts.KEY_CRH2_HANDLE_KEYS,
                new KeyPair("W", "S"),
                new KeyPair(";", "'"),
                new KeyPair("A", "D"),
                CabControlLayouts.detailedKeyboardHint(ConsoleKind.CRH2A_NONSTANDARD)
        );
    }

    /** Pure-Java active handle-drag session backed strictly by Z0 {@link SliderTrack}. */
    public static final class DragSession {
        private final ConsoleDescriptor descriptor;
        private final BlockControl.Handle handle;
        private final int mouseButton;
        private final boolean pointerMode;
        private final Vec hitPoint;
        private final double originalNormX;
        private final double originalNormY;
        private SliderTrack track;
        private int currentNotch;
        private long lastSentTick = Long.MIN_VALUE;
        private boolean ended;

        private DragSession(ConsoleDescriptor descriptor, BlockControl.Handle handle, SliderTrack track,
                            int initialNotch, int mouseButton, boolean pointerMode, Vec hitPoint,
                            double originalNormX, double originalNormY) {
            this.descriptor = descriptor;
            this.handle = handle;
            this.track = track;
            this.currentNotch = initialNotch;
            this.mouseButton = mouseButton;
            this.pointerMode = pointerMode;
            this.hitPoint = hitPoint;
            this.originalNormX = originalNormX;
            this.originalNormY = originalNormY;
        }

        public ConsoleDescriptor descriptor() { return descriptor; }
        public CabTargetKey targetIdentity() { return descriptor.key(); }
        public CaptureTargetIdentity captureIdentity() { return descriptor.captureIdentity(); }
        public BlockControl.Handle handle() { return handle; }
        public SliderTrack track() { return track; }
        public int mouseButton() { return mouseButton; }
        public boolean pointerMode() { return pointerMode; }
        public Vec hitPoint() { return hitPoint; }
        public int currentNotch() { return currentNotch; }
        public double originalNormX() { return originalNormX; }
        public double originalNormY() { return originalNormY; }
        public boolean ended() { return ended; }

        public double currentTrackCoordinate() {
            return track.coordinate(currentNotch);
        }

        public CaptionSpec.Drag caption() {
            TextSpec val = handle.notchText(currentNotch);
            return new CaptionSpec.Drag(handle, currentNotch, handle.nameText(), val != null ? val : TextSpec.empty());
        }

        /** Verbatim {@code SurfaceHandleDrag.fits} control/spec compatibility check. */
        public boolean fits(BlockControl currentControl) {
            return !ended
                    && currentControl instanceof BlockControl.Handle current
                    && current.accepts(currentNotch)
                    && current.dragSpec().equals(handle.dragSpec());
        }

        /**
         * Installs a font-measured caption-aligned {@link SliderTrack} computed by {@code SurfaceHandleDrag}
         * so cursor snapping and visual rail coordinates remain 100% identical with zero duplicated detent math.
         */
        public void reanchorTrack(SliderTrack reanchoredTrack) {
            Objects.requireNonNull(reanchoredTrack, "reanchoredTrack");
            if (!reanchoredTrack.handle().id().equals(handle.id())) {
                throw new IllegalArgumentException("Track handle mismatch: " + reanchoredTrack.handle().id());
            }
            this.track = reanchoredTrack;
            if (!reanchoredTrack.notches().contains(currentNotch)) {
                this.currentNotch = reanchoredTrack.notches().get(0);
            }
        }
    }

    /** Host integration callbacks supplied by the thin NeoForge client adapter (or unit test doubles). */
    public interface HostCallbacks {
        HostCallbacks NOOP = new HostCallbacks() {};

        default void sendCommand(DispatchedCommand command) {}
        default void onPointerModeChanged(boolean pointerMode) {}
        default void onSimpleModeChanged(CabTargetKey key, boolean simple) {}
        default void onDragStarted(DragSession drag) {}
        default void onDragEnded(DragSession drag, boolean restoreCursor) {}
        default Optional<ControlPick> resolveInteractPick(ConsoleDescriptor descriptor, boolean pointerMode, ControlState state) {
            return Optional.empty();
        }
        default Optional<Double> sampleDragGuiCoordinate(DragSession drag) {
            return Optional.empty();
        }
        default void onKeyHint(KeyHintSpec hint) {}
        default ControlInputLayout resolveCustomLayout(ConsoleDescriptor descriptor, boolean simple) {
            return null;
        }
        default BlockControl resolveCustomControl(ConsoleDescriptor descriptor, String controlId) {
            return null;
        }
    }

    /** Resolves an uncaptured pointed {@link ControlInputLayout.Entry} hit for {@code keyCode} (e.g. {@code 'E'}). */
    @FunctionalInterface
    public interface PointedEntrySupplier {
        PointedEntryCandidate findEntry(int keyCode);
    }

    private record SeatHintIdentity(UUID vehicleId, Cell seatCell, Cell consoleCell) {}

    private final CaptureSession session;
    private HostCallbacks hostCallbacks;

    // Per-train & per-cab authoritative server state caches
    private final Map<UUID, HandleState> trainHandles = new ConcurrentHashMap<>();
    private final Map<CabTargetKey, HandleState> cabHandles = new ConcurrentHashMap<>();
    private final Map<CabTargetKey, ControlState> cabControlStates = new ConcurrentHashMap<>();
    private final Map<CabTargetKey, Boolean> cabSimpleModes = new ConcurrentHashMap<>();
    private final Map<CabTargetKey, VisualTravelTracker> travelTrackers = new ConcurrentHashMap<>();
    private final Map<CabTargetKey, HandleState> prevVisualHandles = new ConcurrentHashMap<>();
    private final Map<CabTargetKey, HandleState> currVisualHandles = new ConcurrentHashMap<>();

    // Perspective zoom & FOV state (verbatim SurfaceInputView)
    private double zoom = DEFAULT_ZOOM;
    private double renderedFovDegrees = DEFAULT_FOV_DEGREES;

    // Active handle drag & momentary button hold state (works both captured and unseated via directClick)
    private DragSession activeDrag;
    private record HeldMomentaryButton(ConsoleDescriptor descriptor, String controlId,
                                       Device device, int code, Vec hitPoint) {}
    private HeldMomentaryButton heldMomentaryButton;
    private long lastGameTime;
    private BiPredicate<Device, Integer> currentPhysicallyDown = (device, code) -> false;
    private final Set<Long> capturedPhysicalKeys = new HashSet<>();

    // Authentic Crh2CabKeyHint one-shot tracker
    private SeatHintIdentity hintActive;
    private boolean hintDetailed;
    private boolean hintShown;

    private final CaptureSession.Callbacks sessionCallbacks = new CaptureSession.Callbacks() {
        @Override
        public boolean onRawMouseButton(int button, boolean pressed) {
            if (!pressed && heldMomentaryButton != null
                    && heldMomentaryButton.device() == Device.MOUSE
                    && heldMomentaryButton.code() == button) {
                releaseHeldMomentaryButton(true);
            }
            DragSession drag = activeDrag;
            if (drag == null || button != drag.mouseButton()) {
                return false;
            }
            if (!pressed) {
                // Verbatim SurfaceInteraction.handleMouseButton: sample final cursor position before ending drag.
                Optional<Double> finalCoord = hostCallbacks.sampleDragGuiCoordinate(drag);
                if (finalCoord.isPresent() && Double.isFinite(finalCoord.get())) {
                    updateDragAxis(finalCoord.get(), lastGameTime);
                }
                finishDrag(true);
            }
            return true;
        }

        @Override
        public void onPointerModeChanged(boolean pointerMode) {
            if (!session.isCapturing()) {
                zoom = DEFAULT_ZOOM;
            }
            hostCallbacks.onPointerModeChanged(pointerMode);
        }

        @Override
        public void onInteract(CaptureSession.Target target, int mouseButton, boolean pointerMode) {
            if (!(target instanceof ActiveCaptureTarget active) || activeDrag != null) {
                return;
            }
            ControlState state = controlStateFor(active.descriptor);
            Optional<ControlPick> picked = hostCallbacks.resolveInteractPick(active.descriptor, pointerMode, state);
            if (picked.isEmpty()) {
                return;
            }
            interactWithControl(active.descriptor, picked.get(), state, mouseButton, pointerMode,
                    lastGameTime, currentPhysicallyDown);
        }

        @Override
        public void onZoom(double delta) {
            if (!session.isCapturing() || activeDrag != null || !activeLayout().allowsZoom()) {
                return;
            }
            zoom = adjustZoomValue(zoom, delta);
        }

        @Override
        public void onCancelDrag(Object targetIdentity) {
            if (targetIdentity != null) {
                cancelDragFor(targetIdentity);
            }
            if (!session.isCapturing()) {
                zoom = DEFAULT_ZOOM;
            }
        }

        @Override
        public boolean isDragging() {
            return activeDrag != null;
        }
    };

    public CabCaptureController() {
        this(new CaptureSession(), HostCallbacks.NOOP);
    }

    public CabCaptureController(HostCallbacks hostCallbacks) {
        this(new CaptureSession(), hostCallbacks);
    }

    public CabCaptureController(CaptureSession session, HostCallbacks hostCallbacks) {
        this.session = Objects.requireNonNull(session, "session");
        this.hostCallbacks = hostCallbacks != null ? hostCallbacks : HostCallbacks.NOOP;
    }

    public void setHostCallbacks(HostCallbacks hostCallbacks) {
        this.hostCallbacks = hostCallbacks != null ? hostCallbacks : HostCallbacks.NOOP;
    }

    public CaptureSession session() {
        return session;
    }

    public CaptureSession.Callbacks sessionCallbacks() {
        return sessionCallbacks;
    }

    // =========================================================================
    // Perspective zoom and camera ray projection
    // =========================================================================

    /** Verbatim {@code SurfaceInputView.adjustZoom}: {@code clamp(zoom * 1.12^steps, 0.5, 4.0)}. */
    public static double adjustZoomValue(double currentZoom, double steps) {
        double safeZoom = Double.isFinite(currentZoom) && currentZoom > 0.0 ? currentZoom : DEFAULT_ZOOM;
        if (!Double.isFinite(steps) || steps == 0.0) {
            return MathClamp.clamp(safeZoom, MIN_ZOOM, MAX_ZOOM);
        }
        return MathClamp.clamp(safeZoom * Math.pow(ZOOM_STEP_BASE, steps), MIN_ZOOM, MAX_ZOOM);
    }

    /**
     * Verbatim {@code SurfaceInputView.fov} ({@code LOWEST} priority):
     * {@code Math.toDegrees(2.0 * Math.atan(Math.tan(Math.toRadians(baseFovDegrees) / 2.0) / zoomFactor))}.
     * NEVER linear {@code fov / zoom}.
     */
    public static double computeZoomedFovDegrees(double baseFovDegrees, double zoomFactor) {
        if (!Double.isFinite(baseFovDegrees) || baseFovDegrees <= 0.0 || baseFovDegrees >= 180.0) {
            return baseFovDegrees;
        }
        if (!Double.isFinite(zoomFactor) || zoomFactor <= 0.0 || zoomFactor == DEFAULT_ZOOM) {
            return baseFovDegrees;
        }
        return Math.toDegrees(2.0 * Math.atan(Math.tan(Math.toRadians(baseFovDegrees) / 2.0) / zoomFactor));
    }

    /** Effective active zoom factor ({@code 1.0} unless capturing a detailed layout that allows zoom). */
    public double zoom() {
        return isCapturing() && activeLayout().allowsZoom() ? zoom : DEFAULT_ZOOM;
    }

    /** Raw stored zoom factor in {@code [0.5, 4.0]}. */
    public double rawZoom() {
        return zoom;
    }

    /**
     * Evaluates the exact {@code LOWEST}-priority perspective zoomed vertical FOV in degrees and records
     * {@link #renderedFovDegrees()} for subsequent pointer-mode raycasting.
     */
    public double zoomedFovDegrees(double baseFovDegrees) {
        double factor = zoom();
        double fov = computeZoomedFovDegrees(baseFovDegrees, factor);
        if (Double.isFinite(fov) && fov > 0.0 && fov < 180.0) {
            renderedFovDegrees = fov;
        }
        return fov;
    }

    /** Alias of {@link #zoomedFovDegrees(double)}. */
    public double applyZoomFov(double baseFovDegrees) {
        return zoomedFovDegrees(baseFovDegrees);
    }

    public double renderedFovDegrees() {
        return renderedFovDegrees;
    }

    public void recordRenderedFovDegrees(double fovDegrees) {
        if (Double.isFinite(fovDegrees) && fovDegrees > 0.0 && fovDegrees < 180.0) {
            renderedFovDegrees = fovDegrees;
        }
    }

    public void resetZoom() {
        zoom = DEFAULT_ZOOM;
    }

    /**
     * Pure-Java projection matching {@code SurfaceInputView.ray(boolean pointer)} with zero JOML imports.
     */
    public static SurfaceRay pointerRay(
            Vec cameraPos,
            Quat cameraRotation,
            boolean pointerMode,
            double cursorScreenX,
            double cursorScreenY,
            int screenWidth,
            int screenHeight,
            int framebufferWidth,
            int framebufferHeight,
            double fovDegrees) {
        Objects.requireNonNull(cameraPos, "cameraPos");
        Objects.requireNonNull(cameraRotation, "cameraRotation");
        double ndcX = pointerMode ? (2.0 * cursorScreenX / Math.max(1, screenWidth) - 1.0) : 0.0;
        double ndcY = pointerMode ? (1.0 - 2.0 * cursorScreenY / Math.max(1, screenHeight)) : 0.0;
        double safeFov = Double.isFinite(fovDegrees) && fovDegrees > 0.0 && fovDegrees < 180.0
                ? fovDegrees : DEFAULT_FOV_DEGREES;
        double scale = Math.tan(Math.toRadians(safeFov) / 2.0);
        double aspect = (double) Math.max(1, framebufferWidth) / (double) Math.max(1, framebufferHeight);
        Vec localDir = new Vec(ndcX * scale * aspect, ndcY * scale, -1.0);
        Vec worldDir = cameraRotation.rotate(localDir);
        double len = worldDir.length();
        Vec unitDir = len > 1e-12 ? worldDir.scale(1.0 / len) : new Vec(0.0, 0.0, -1.0);
        return new SurfaceRay(cameraPos, unitDir);
    }

    // =========================================================================
    // 2. Capture State, View Flags & Bindings Queries
    // =========================================================================

    public boolean isCapturing() {
        return session.isCapturing();
    }

    public boolean isSeatedCapture() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target != null && target.seated();
    }

    public boolean pointerMode() {
        return session.isCapturing() && session.pointerMode();
    }

    public boolean isDragging() {
        return activeDrag != null;
    }

    public boolean isDragging(Object identity) {
        return activeDrag != null && matchesIdentity(activeDrag.descriptor(), identity);
    }

    public Optional<DragSession> activeDrag() {
        return Optional.ofNullable(activeDrag);
    }

    public Optional<ConsoleDescriptor> activeConsole() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target == null ? Optional.empty() : Optional.of(target.descriptor);
    }

    public Optional<CabTargetKey> activeKey() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target == null ? Optional.empty() : Optional.of(target.descriptor.key());
    }

    public boolean activeSimple() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target != null && target.simple;
    }

    public ControlInputLayout activeLayout() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target == null ? ControlInputLayout.EMPTY : target.layout();
    }

    public View activeView() {
        return activeLayout().view();
    }

    public List<Binding> activeBindings() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target == null ? List.of() : target.layout().bindings(target.seated());
    }

    public Set<String> heldControls() {
        return session.heldControls();
    }

    /** Verbatim {@code SurfaceInputClient.heldFor(identity)} accepting both {@link CabTargetKey} and {@link CaptureTargetIdentity}. */
    public Set<String> heldFor(Object identity) {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target != null && matchesIdentity(target.descriptor, identity) ? session.heldControls() : Set.of();
    }

    /** Descriptor-aware {@code heldFor} matching both console key and seated state. */
    public Set<String> heldFor(ConsoleDescriptor descriptor) {
        return descriptor == null ? Set.of() : heldFor(descriptor.captureIdentity());
    }

    /** Verbatim {@code DrivingConsoleBindings.cabKeyboardMask}. */
    public int activeKeyboardMask() {
        return isCapturing() ? CabControlLayouts.keyboardMaskFromHeld(session.heldControls()) : 0;
    }

    public ControlState activeControlState() {
        ActiveCaptureTarget target = activeCaptureTarget();
        return target == null ? ControlState.EMPTY : controlStateFor(target.descriptor);
    }

    /** Hide first-person arm via {@code RenderArmEvent} (NEVER {@code RenderHandEvent}; verbatim {@code SurfaceInputView.java:31}). */
    public boolean hideHands() {
        return isCapturing() && activeView().hideHands();
    }

    /** Hide ONLY {@code HOTBAR} and {@code SELECTED_ITEM_NAME} (NEVER XP bar; verbatim {@code SurfaceInputView.java:38-39}). */
    public boolean hideHotbar() {
        return isCapturing() && activeView().hideHotbar();
    }

    /** Hide crosshair only while dragging or in pointer mode ({@code SurfaceInputView.java:40} + {@code SurfaceInteraction.java:126}). */
    public boolean hideCrosshair() {
        return isDragging() || pointerMode();
    }

    /** Verbatim {@code SurfaceInputClient.cameraCab} view flag. */
    public boolean usesSeatedCameraView() {
        return isCapturing() && isSeatedCapture() && activeView().seatedView();
    }

    /** Verbatim {@code SurfaceInputClient.java:114}: release mouse grab while in pointer mode or dragging. */
    public boolean shouldReleaseCursor() {
        return isDragging() || pointerMode();
    }

    /** Suppress camera yaw/pitch turn while dragging a handle or operating in pointer mode. */
    public boolean shouldSuppressCameraTurn() {
        return isDragging() || pointerMode();
    }

    public boolean allowsZoom() {
        return isCapturing() && activeLayout().allowsZoom();
    }

    // =========================================================================
    // 3. Capture Activation, Seated Auto-Enter & Tick Lifecycle
    // =========================================================================

    /** Activates seated capture on {@code descriptor} ({@code OPEN(entryKey=-1)}). */
    public void activateSeated(ConsoleDescriptor descriptor, boolean initialSimple, Vec anchorPoint,
                               BooleanSupplier validityCheck, BooleanSupplier canCaptureCheck) {
        Objects.requireNonNull(descriptor, "descriptor");
        ConsoleDescriptor seatedDescriptor = descriptor.seated() ? descriptor : descriptor.withSeated(true);
        boolean effectiveSimple = resolveEffectiveSimple(seatedDescriptor.kind(), seatedDescriptor.key(), initialSimple);
        ControlInputLayout layout = resolveLayoutFor(seatedDescriptor, effectiveSimple);
        ActiveCaptureTarget target = new ActiveCaptureTarget(
                seatedDescriptor, layout, effectiveSimple, anchorPoint, validityCheck, canCaptureCheck);
        zoom = DEFAULT_ZOOM;
        session.activate(target, -1, sessionCallbacks);
    }

    /**
     * Activates pointed world-console capture ({@code OPEN(entryKey='E')}) and records the physical entry
     * key in {@link CaptureSession} so its key release is consumed cleanly ({@code SurfaceInputClient.java:196-198}).
     */
    public void activatePointed(ConsoleDescriptor descriptor, ControlInputLayout layoutOverride,
                                boolean initialSimple, int entryKey, int entryScanCode, Vec hitPoint,
                                BooleanSupplier validityCheck, BooleanSupplier canCaptureCheck) {
        Objects.requireNonNull(descriptor, "descriptor");
        ConsoleDescriptor worldDescriptor = descriptor.seated() ? descriptor.withSeated(false) : descriptor;
        boolean effectiveSimple = resolveEffectiveSimple(worldDescriptor.kind(), worldDescriptor.key(), initialSimple);
        ControlInputLayout layout;
        if (layoutOverride == null) {
            layout = resolveLayoutFor(worldDescriptor, effectiveSimple);
        } else if (effectiveSimple != initialSimple
                && layoutOverride.equals(resolveLayoutFor(worldDescriptor, initialSimple))) {
            layout = resolveLayoutFor(worldDescriptor, effectiveSimple);
        } else {
            layout = layoutOverride;
        }
        ActiveCaptureTarget target = new ActiveCaptureTarget(
                worldDescriptor, layout, effectiveSimple, hitPoint, validityCheck, canCaptureCheck);
        zoom = DEFAULT_ZOOM;
        session.activate(target, entryKey, entryScanCode, sessionCallbacks);
        if (ControlInputLayout.keyCode(entryKey)) {
            capturedPhysicalKeys.add(physicalKeyId(entryKey, entryScanCode));
        }
    }

    /**
     * Attempts automatic seated capture entry matching {@code SurfaceInputClient.java:76-92}, honoring
     * server rejection cooldown (20 ticks) and explicit {@code 'E'} exit lock-out until dismount.
     *
     * @return {@code true} if seated capture was newly activated on this call.
     */
    public boolean tryAutoEnterSeated(ConsoleDescriptor seatedCandidate, boolean initialSimple,
                                      boolean gameplayActive, boolean blocked, long gameTime, Vec anchorPoint,
                                      BooleanSupplier validityCheck, BooleanSupplier canCaptureCheck) {
        this.lastGameTime = gameTime;
        if (seatedCandidate == null) {
            session.clearExitedSeat();
            ActiveCaptureTarget active = activeCaptureTarget();
            if (active != null && active.seated()) {
                closeCapture(CaptureSession.Phase.CLOSE);
            }
            return false;
        }
        ConsoleDescriptor seated = seatedCandidate.seated() ? seatedCandidate : seatedCandidate.withSeated(true);
        boolean effectiveSimple = resolveEffectiveSimple(seated.kind(), seated.key(), initialSimple);
        ControlInputLayout layout = resolveLayoutFor(seated, effectiveSimple);
        if (!layout.seatedCapture()) {
            ActiveCaptureTarget active = activeCaptureTarget();
            if (active != null && active.seated()) {
                closeCapture(CaptureSession.Phase.CLOSE);
            }
            return false;
        }
        boolean canCapture = canCaptureCheck == null || canCaptureCheck.getAsBoolean();
        boolean valid = validityCheck == null || validityCheck.getAsBoolean();
        if (gameplayActive && !blocked && valid && canCapture
                && session.canAutoEnterSeated(seated.captureIdentity(), gameTime)) {
            activateSeated(seated, effectiveSimple, anchorPoint, validityCheck, canCaptureCheck);
            return true;
        }
        return false;
    }

    public void clearExitedSeat() {
        session.clearExitedSeat();
    }

    public void closeCapture(CaptureSession.Phase reason) {
        Objects.requireNonNull(reason, "reason");
        session.close(reason, sessionCallbacks);
        zoom = DEFAULT_ZOOM;
    }

    /**
     * Advances capture heartbeats, {@code STEP_HOLD} repeating, and active handle drag validity checks
     * ({@code SurfaceInputClient.tick} + {@code SurfaceInteraction.tick}).
     */
    public void tick(boolean gameplayActive, boolean blocked, long gameTime,
                     BiPredicate<Device, Integer> physicallyDown, BooleanSupplier dragValidCheck) {
        this.lastGameTime = gameTime;
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        this.currentPhysicallyDown = down;

        boolean hadActive = session.activeTarget() != null;
        session.tick(gameplayActive, blocked, gameTime, down, sessionCallbacks);
        if (!session.isCapturing()) {
            zoom = DEFAULT_ZOOM;
            if (!hadActive && session.activeTarget() == null
                    && gameplayActive && !blocked && !capturedPhysicalKeys.isEmpty()) {
                capturedPhysicalKeys.removeIf(id -> !down.test(Device.KEY, keyCodeOf(id)));
            }
        }

        HeldMomentaryButton heldBtn = heldMomentaryButton;
        if (heldBtn != null) {
            boolean stillDown = gameplayActive && !blocked && down.test(heldBtn.device(), heldBtn.code());
            if (!stillDown) {
                releaseHeldMomentaryButton(true);
            }
        }

        DragSession drag = activeDrag;
        if (drag != null) {
            boolean dragValid = dragValidCheck == null || dragValidCheck.getAsBoolean();
            boolean buttonHeld = drag.mouseButton() >= 0 && drag.mouseButton() <= MAX_MOUSE_BUTTON
                    && down.test(Device.MOUSE, drag.mouseButton());
            if (!gameplayActive || blocked || !dragValid || !buttonHeld) {
                finishDrag(gameplayActive && !blocked);
            } else {
                // Verbatim SurfaceInteraction.tick: sample cursor and emit UPDATE on notch change or 10-tick keepalive.
                Optional<Double> coord = hostCallbacks.sampleDragGuiCoordinate(drag);
                if (coord.isPresent() && Double.isFinite(coord.get())) {
                    updateDragAxis(coord.get(), gameTime);
                }
            }
        }
    }

    // =========================================================================
    // 4. Input Entrypoints (Single HIGHEST Mouse, Key + 'E' Entry, Scroll, directClick)
    // =========================================================================

    /**
     * Single {@code HIGHEST}-priority mouse button entrypoint:
     * routes strictly through {@link CaptureSession#onMouseButton}, whose
     * {@link CaptureSession.Callbacks#onRawMouseButton} finishes active handle drags (both captured AND
     * unseated {@code directClick} drags) BEFORE any {@code INTERACT} or vanilla cancellation runs.
     */
    public boolean onMouseButton(int button, boolean pressed, BiPredicate<Device, Integer> physicallyDown) {
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        this.currentPhysicallyDown = down;
        return session.onMouseButton(button, pressed, down, sessionCallbacks);
    }

    /**
     * Keyboard entrypoint matching {@code SurfaceInputClient.handleKey}:
     * <ul>
     *   <li>Always forwards key releases to {@link CaptureSession#onKey} so captured keys and spring-return
     *       {@code STEP_HOLD} handles release cleanly.</li>
     *   <li>When uncaptured and pressing a key (e.g. {@code 'E'}), queries {@code pointedEntrySupplier},
     *       validates via {@link CabControlLayouts#canEnter}, and activates capture with
     *       {@code OPEN(entryKey='E')} (Directive 6).</li>
     *   <li>When capturing, dispatches bound keys via {@link CaptureSession#onKey} without optimistically
     *       mutating {@code simple} on {@code 'Q'}.</li>
     * </ul>
     */
    public boolean onKey(int keyCode, int scanCode, boolean pressed, boolean repeat,
                         boolean gameplayActive, boolean blocked,
                         BiPredicate<Device, Integer> physicallyDown,
                         PointedEntrySupplier pointedEntrySupplier) {
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        this.currentPhysicallyDown = down;
        long physicalId = physicalKeyId(keyCode, scanCode);
        // Key releases MUST always pass straight to CaptureSession so captured keys and spring-return handles release.
        if (!pressed && !repeat) {
            capturedPhysicalKeys.remove(physicalId);
            return session.onKey(keyCode, scanCode, false, false, down, sessionCallbacks);
        }
        if (repeat) {
            // Verbatim SurfaceInputClient.java:190: already-captured key repeats are consumed even when blocked.
            if (capturedPhysicalKeys.contains(physicalId)) {
                return true;
            }
            if (!gameplayActive || blocked || !isCapturing()) {
                return false;
            }
            boolean consumed = session.onKey(keyCode, scanCode, false, true, down, sessionCallbacks);
            if (consumed) {
                capturedPhysicalKeys.add(physicalId);
            }
            return consumed;
        }
        if (!gameplayActive || blocked) {
            return false;
        }
        if (!isCapturing()) {
            if (isDragging() || pointedEntrySupplier == null) {
                capturedPhysicalKeys.remove(physicalId);
                return false;
            }
            PointedEntryCandidate selected = pointedEntrySupplier.findEntry(keyCode);
            if (selected == null || !selected.canCapture()) {
                capturedPhysicalKeys.remove(physicalId);
                return false;
            }
            if (!CabControlLayouts.canEnter(selected.layout(), keyCode, selected.blockLocalPoint())) {
                capturedPhysicalKeys.remove(physicalId);
                return false;
            }
            activatePointed(selected.descriptor(), selected.layout(), selected.simple(),
                    keyCode, scanCode, selected.hitPoint(),
                    selected.validityCheck(), selected.canCaptureCheck());
            return true;
        }
        boolean consumed = session.onKey(keyCode, scanCode, true, false, down, sessionCallbacks);
        if (consumed) {
            capturedPhysicalKeys.add(physicalId);
        } else {
            capturedPhysicalKeys.remove(physicalId);
        }
        return consumed;
    }

    /**
     * Scroll wheel entrypoint: zooms ONLY while capturing a layout whose {@link ControlInputLayout#allowsZoom()}
     * is {@code true} (detailed mode only; returns {@code false} in simple mode so vanilla hotbar scroll works).
     */
    public boolean onScroll(double scrollDeltaY, BiPredicate<Device, Integer> physicallyDown) {
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        this.currentPhysicallyDown = down;
        return session.onScroll(scrollDeltaY, down, sessionCallbacks);
    }

    /**
     * Unseated world-console {@code directClick} matching {@code SurfaceInputClient.java:300-316} (Directive 6):
     * operates a button ({@code OPERATE/PRESS}) or starts a handle drag ({@code BEGIN}/{@code UPDATE}/{@code END})
     * WITHOUT activating full capture.
     */
    public DirectClickResult directClick(
            boolean gameplayActive,
            boolean blocked,
            Device useDevice,
            int useCode,
            ConsoleDescriptor targetDescriptor,
            ControlPick hit,
            ControlState targetState,
            long gameTime,
            BiPredicate<Device, Integer> physicallyDown) {
        this.lastGameTime = gameTime;
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        this.currentPhysicallyDown = down;
        if (!gameplayActive || blocked || isDragging() || targetDescriptor == null || hit == null || useDevice == null) {
            return DirectClickResult.IGNORED;
        }
        if (isCapturing() && activeLayout().binding(useDevice, useCode, isSeatedCapture()) != null) {
            return DirectClickResult.IGNORED;
        }
        ConsoleDescriptor unseatedDescriptor = targetDescriptor.seated()
                ? targetDescriptor.withSeated(false) : targetDescriptor;
        ControlState state = targetState != null ? targetState : controlStateFor(unseatedDescriptor);
        int mouseButton = useDevice == Device.MOUSE ? useCode : -1;
        BlockControl resolved = resolvePhysicalControl(unseatedDescriptor.kind(), hit.control());
        if (resolved instanceof BlockControl.Handle handle) {
            if (!beginHandleDrag(unseatedDescriptor, handle, state, mouseButton, false, hit, gameTime, down)) {
                return DirectClickResult.IGNORED;
            }
            return DirectClickResult.CONSUMED_DRAG_BEGIN;
        }
        if (resolved instanceof BlockControl.Button btn && btn.accepts(0)) {
            if (btn.isMomentary()) {
                pressMomentaryButton(unseatedDescriptor, btn.id(), useDevice, useCode, hit.hitPoint());
            } else {
                Set<String> held = heldFor(unseatedDescriptor);
                sendCommand(DispatchPhase.OPERATE, unseatedDescriptor, -1,
                        new ControlInput(btn.id(), 0, ControlInput.Kind.PRESS, held), 0L, hit.hitPoint());
            }
            return DirectClickResult.CONSUMED_BUTTON;
        }
        return DirectClickResult.IGNORED;
    }

    /** Shared control interaction used by captured {@code INTERACT} (look-mode &amp; pointer-mode) and direct tests. */
    public boolean interactWithControl(
            ConsoleDescriptor descriptor,
            ControlPick hit,
            ControlState state,
            int mouseButton,
            boolean pointerMode,
            long gameTime,
            BiPredicate<Device, Integer> physicallyDown) {
        this.lastGameTime = gameTime;
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        this.currentPhysicallyDown = down;
        if (descriptor == null || hit == null || activeDrag != null) {
            return false;
        }
        ControlState effectiveState = state != null ? state : controlStateFor(descriptor);
        BlockControl resolved = resolvePhysicalControl(descriptor.kind(), hit.control());
        if (resolved instanceof BlockControl.Handle handle) {
            return beginHandleDrag(descriptor, handle, effectiveState, mouseButton, pointerMode, hit, gameTime, down);
        }
        if (resolved instanceof BlockControl.Button btn && btn.accepts(0)) {
            if (btn.isMomentary()) {
                Device dev = mouseButton >= 0 ? Device.MOUSE : Device.KEY;
                pressMomentaryButton(descriptor, btn.id(), dev, mouseButton, hit.hitPoint());
            } else {
                Set<String> held = heldFor(descriptor);
                sendCommand(DispatchPhase.OPERATE, descriptor, -1,
                        new ControlInput(btn.id(), 0, ControlInput.Kind.PRESS, held), 0L, hit.hitPoint());
            }
            return true;
        }
        return false;
    }

    /**
     * Samples the active handle drag against scaled GUI cursor coordinates using Z0 {@link SliderTrack#nearest}.
     * Emits {@link DispatchPhase#UPDATE} on notch change or every {@link #DRAG_HEARTBEAT_TICKS} ticks
     * (verbatim {@code SurfaceHandleDrag.java:101-113}).
     */
    public OptionalInt updateDrag(double cursorGuiX, double cursorGuiY, long gameTime) {
        DragSession drag = activeDrag;
        if (drag == null || drag.ended) {
            return OptionalInt.empty();
        }
        double coord = drag.track.axis() == BlockControl.Handle.DragAxis.HORIZONTAL ? cursorGuiX : cursorGuiY;
        return updateDragAxis(coord, gameTime);
    }

    /** Axis-projected variant of {@link #updateDrag(double, double, long)}. */
    public OptionalInt updateDragAxis(double axisGuiCoordinate, long gameTime) {
        this.lastGameTime = gameTime;
        DragSession drag = activeDrag;
        if (drag == null || drag.ended || !Double.isFinite(axisGuiCoordinate)) {
            return OptionalInt.empty();
        }
        int next = drag.track.nearest(axisGuiCoordinate);
        if (next == drag.currentNotch && drag.lastSentTick != Long.MIN_VALUE
                && gameTime - drag.lastSentTick < DRAG_HEARTBEAT_TICKS) {
            return OptionalInt.empty();
        }
        drag.currentNotch = next;
        drag.lastSentTick = gameTime;
        Set<String> held = heldFor(drag.descriptor);
        sendCommand(DispatchPhase.UPDATE, drag.descriptor, -1,
                new ControlInput(drag.handle.id(), next, ControlInput.Kind.SET, held), 0L, drag.hitPoint);
        return OptionalInt.of(next);
    }

    /** Finishes the active handle drag idempotently, sending {@link DispatchPhase#END} and restoring cursor state. */
    public void finishDrag(boolean restoreCursor) {
        DragSession drag = activeDrag;
        if (drag == null || drag.ended) {
            return;
        }
        drag.ended = true;
        activeDrag = null;
        try {
            hostCallbacks.onDragEnded(drag, restoreCursor);
        } finally {
            Set<String> held = heldFor(drag.descriptor);
            ControlInput endInput = drag.handle.hasSpringReturn()
                    ? new ControlInput(drag.handle.id(), 0, ControlInput.Kind.RELEASE_HANDLE, held)
                    : new ControlInput(drag.handle.id(), drag.currentNotch, ControlInput.Kind.SET, held);
            sendCommand(DispatchPhase.END, drag.descriptor, -1, endInput, 0L, drag.hitPoint);
        }
    }

    public void cancelDrag() {
        finishDrag(false);
    }

    public void cancelDragFor(Object identity) {
        if (isDragging(identity)) {
            finishDrag(false);
        }
    }

    /** Verbatim {@code SurfaceInteraction.openingScreen}: ends active drag cleanly without restoring pointer. */
    public void onScreenOpening() {
        finishDrag(false);
        releaseHeldMomentaryButton(true);
    }

    private void pressMomentaryButton(ConsoleDescriptor desc, String controlId, Device device, int code, Vec hitPoint) {
        releaseHeldMomentaryButton(true);
        java.util.LinkedHashSet<String> held = new java.util.LinkedHashSet<>(heldFor(desc));
        held.add(controlId);
        if (code >= 0) {
            heldMomentaryButton = new HeldMomentaryButton(desc, controlId, device, code, hitPoint);
        }
        sendCommand(DispatchPhase.OPERATE, desc, -1,
                new ControlInput(controlId, 0, ControlInput.Kind.PRESS, Set.copyOf(held)), 0L, hitPoint);
    }

    private void releaseHeldMomentaryButton(boolean sendRelease) {
        HeldMomentaryButton heldBtn = heldMomentaryButton;
        if (heldBtn == null) return;
        heldMomentaryButton = null;
        if (sendRelease) {
            java.util.LinkedHashSet<String> remaining = new java.util.LinkedHashSet<>(heldFor(heldBtn.descriptor()));
            remaining.remove(heldBtn.controlId());
            sendCommand(DispatchPhase.OPERATE, heldBtn.descriptor(), -1,
                    new ControlInput(heldBtn.controlId(), 1, ControlInput.Kind.PRESS, Set.copyOf(remaining)),
                    0L, heldBtn.hitPoint());
        }
    }

    // =========================================================================
    // 5. Authoritative Server Sync & Visual Handle Animation
    // =========================================================================

    /**
     * Applies an authoritative server {@code HandleState} update including authoritative {@code simple} mode.
     * Rebuilds the active {@link ControlInputLayout} and resets zoom whenever {@code simple} changes.
     */
    public void onServerHandleState(UUID trainId, UUID carriageId, Cell cell,
                                    HandleState handleState, boolean simple) {
        HandleState hs = handleState != null ? handleState : HandleState.NEUTRAL;
        if (trainId != null) {
            trainHandles.put(trainId, hs);
        }
        if (carriageId != null && cell != null) {
            CabTargetKey key = new CabTargetKey(carriageId, cell);
            boolean isExplicitCab = !NO_CARRIAGE.equals(carriageId)
                    || !(cell.x() == 0 && cell.y() == 0 && cell.z() == 0)
                    || (activeCaptureTarget() != null && activeCaptureTarget().descriptor.key().equals(key));
            if (isExplicitCab) {
                cabHandles.put(key, hs);
                prevVisualHandles.putIfAbsent(key, hs);
                currVisualHandles.putIfAbsent(key, hs);
                syncAuthoritativeSimpleMode(key, simple);
            }
        }
    }

    /** Authoritative static world bench {@code HandleState} update keyed cleanly at {@code (NO_CARRIAGE, cell)}. */
    public void onServerBenchHandleState(UUID trainId, Cell cell, HandleState handleState, boolean simple) {
        HandleState hs = handleState != null ? handleState : HandleState.NEUTRAL;
        if (trainId != null) {
            trainHandles.put(trainId, hs);
        }
        if (cell != null) {
            CabTargetKey key = new CabTargetKey(NO_CARRIAGE, cell);
            cabHandles.put(key, hs);
            prevVisualHandles.putIfAbsent(key, hs);
            currVisualHandles.putIfAbsent(key, hs);
            syncAuthoritativeSimpleMode(key, simple);
        }
    }

    /** Train-level handle state fallback update (without per-cab simple-mode change). */
    public void onServerHandleState(UUID trainId, HandleState handleState) {
        if (trainId == null) return;
        trainHandles.put(trainId, handleState != null ? handleState : HandleState.NEUTRAL);
    }

    /** Optional explicit {@link ControlState} sync (e.g. static bench BE state or mounted DMI panel state). */
    public void onServerControlState(CabTargetKey key, ControlState state) {
        if (key == null) return;
        if (state == null) {
            cabControlStates.remove(key);
        } else {
            cabControlStates.put(key, state);
        }
    }

    /**
     * Handles an authoritative server {@code CaptureResult} reply with authoritative {@code simple} mode.
     */
    public void onCaptureResult(UUID targetId, Cell cell, boolean seated, long requestId,
                                boolean accepted, boolean simple, long gameTime) {
        this.lastGameTime = gameTime;
        if (targetId == null || cell == null) return;
        CabTargetKey key = new CabTargetKey(targetId, cell);
        if (accepted) {
            syncAuthoritativeSimpleMode(key, simple);
        }
        session.onCaptureResult(new CaptureTargetIdentity(key, seated), seated, requestId, accepted, gameTime, sessionCallbacks);
        if (!session.isCapturing()) {
            zoom = DEFAULT_ZOOM;
        }
    }

    /** Overload preserving the currently known {@code simple} flag when a result carries no mode override. */
    public void onCaptureResult(UUID targetId, Cell cell, boolean seated, long requestId,
                                boolean accepted, long gameTime) {
        this.lastGameTime = gameTime;
        if (targetId == null || cell == null) return;
        CabTargetKey key = new CabTargetKey(targetId, cell);
        session.onCaptureResult(new CaptureTargetIdentity(key, seated), seated, requestId, accepted, gameTime, sessionCallbacks);
        if (!session.isCapturing()) {
            zoom = DEFAULT_ZOOM;
        }
    }

    /**
     * Synchronizes authoritative server {@code simple} mode for {@code key}.
     * When {@code key} is the currently captured console and {@code simple} changed, rebuilds the active
     * layout via {@link CabControlLayouts#forConsole(ConsoleKind, Face, boolean)} and resets zoom to {@code 1.0}.
     */
    public void syncAuthoritativeSimpleMode(CabTargetKey key, boolean simple) {
        Objects.requireNonNull(key, "key");
        ActiveCaptureTarget active = activeCaptureTarget();
        boolean effective = (active != null && active.descriptor.key().equals(key)
                && active.descriptor.kind() == ConsoleKind.CRH2A_STANDARD)
                ? true : simple;
        cabSimpleModes.put(key, effective);
        if (active != null && active.descriptor.key().equals(key) && active.simple != effective) {
            active.updateSimpleMode(effective);
            zoom = DEFAULT_ZOOM;
            if (activeDrag != null && activeDrag.targetIdentity().equals(key)
                    && active.descriptor.kind() == ConsoleKind.CRH2A_STANDARD) {
                finishDrag(false);
            }
            hostCallbacks.onSimpleModeChanged(key, effective);
        }
    }

    public boolean isSimpleMode(CabTargetKey key, boolean fallback) {
        if (key == null) return fallback;
        Boolean cached = cabSimpleModes.get(key);
        return cached != null ? cached : fallback;
    }

    public HandleState handleStateForTrain(UUID trainId) {
        return trainId == null ? HandleState.NEUTRAL : trainHandles.getOrDefault(trainId, HandleState.NEUTRAL);
    }

    /** Returns the exact server-synced handle state for {@code (carriageId, cell)}, or empty before first sync. */
    public Optional<HandleState> syncedHandleStateForCab(UUID carriageId, Cell cell) {
        if (carriageId == null || cell == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(cabHandles.get(new CabTargetKey(carriageId, cell)));
    }

    public HandleState handleStateForCab(UUID trainId, UUID carriageId, Cell cell) {
        if (carriageId != null && cell != null) {
            HandleState exact = cabHandles.get(new CabTargetKey(carriageId, cell));
            if (exact != null) {
                return exact;
            }
            if (!NO_CARRIAGE.equals(carriageId)) {
                return HandleState.NEUTRAL;
            }
        }
        return handleStateForTrain(trainId);
    }

    public ControlState controlStateFor(ConsoleDescriptor descriptor) {
        if (descriptor == null) return ControlState.EMPTY;
        ControlState explicit = cabControlStates.get(descriptor.key());
        if (explicit != null) {
            return explicit;
        }
        return handleStateForCab(descriptor.trainId(), descriptor.targetId(), descriptor.cell())
                .toControlState(descriptor.kind());
    }

    /** Per-console linear {@code 1.0 unit/game-tick} animation source shared by 3D rendering and 3D picking. */
    public ControlSurface.Animation animationFor(CabTargetKey key, double gameTime) {
        if (key == null) return ControlSurface.Animation.AT_TARGET;
        return travelTrackers.computeIfAbsent(key, ignored -> new VisualTravelTracker()).at(gameTime);
    }

    /** Steps smoothed visual handle poses linearly toward authoritative server target notches. */
    public void tickVisualHandles(double elapsedTicks) {
        double dt = Double.isFinite(elapsedTicks) ? Math.max(0.0, elapsedTicks) : 0.0;
        for (Map.Entry<CabTargetKey, HandleState> entry : cabHandles.entrySet()) {
            CabTargetKey key = entry.getKey();
            HandleState target = entry.getValue();
            HandleState curr = currVisualHandles.getOrDefault(key, target);
            prevVisualHandles.put(key, curr);
            currVisualHandles.put(key, curr.smoothToward(target, dt));
        }
    }

    /** Returns sub-tick interpolated visual handle state for both 3D rendering and 3D picking. */
    public HandleState visualHandleState(UUID trainId, UUID carriageId, Cell cell, float partialTick) {
        if (carriageId != null && cell != null) {
            CabTargetKey key = new CabTargetKey(carriageId, cell);
            HandleState curr = currVisualHandles.get(key);
            if (curr != null) {
                HandleState prev = prevVisualHandles.getOrDefault(key, curr);
                return prev.lerp(curr, partialTick);
            }
            if (!NO_CARRIAGE.equals(carriageId)) {
                return handleStateForCab(trainId, carriageId, cell);
            }
        }
        return handleStateForTrain(trainId);
    }

    // =========================================================================
    // 6. Directive 6 Captions & Pointed-Entry Ray-Pick Helpers
    // =========================================================================

    /**
     * Evaluates the active non-drag caption matching {@code SurfaceInputView.hover} verbatim:
     * <ol>
     *   <li>Returns empty if {@code !gameplayActive || blocked || hideGui || isDragging()}.</li>
     *   <li>When NOT capturing: if {@code unseatedHoverPick} hits a control, emits {@link CaptionSpec.Hover}
     *       when {@code showTooltip()} (and returns empty without falling through when {@code !showTooltip()});
     *       otherwise if {@code pointedEntry} has a non-empty {@code entry.hint()}, emits {@link CaptionSpec.Entry}.</li>
     *   <li>When capturing: collects physically held {@code Action.STEP_HOLD} controls with {@code showTooltip()}
     *       in layout order via {@link CabControlLayouts#heldStepControls}; when non-empty emits
     *       {@link CaptionSpec.Held} superseding hover; otherwise emits {@link CaptionSpec.Hover} if
     *       {@code capturedHoverPick} has {@code showTooltip()}.</li>
     * </ol>
     */
    public Optional<CaptionSpec> evaluateCaption(
            boolean gameplayActive,
            boolean blocked,
            boolean hideGui,
            BiPredicate<Device, Integer> physicallyDown,
            ControlPick capturedHoverPick,
            ControlPick unseatedHoverPick,
            ControlState unseatedHoverState,
            PointedEntryCandidate pointedEntry) {
        if (!gameplayActive || blocked || hideGui || isDragging()) {
            return Optional.empty();
        }
        if (!isCapturing()) {
            if (unseatedHoverPick != null) {
                BlockControl ctrl = unseatedHoverPick.control();
                if (!ctrl.showTooltip()) {
                    return Optional.empty();
                }
                ControlState state = unseatedHoverState != null ? unseatedHoverState : ControlState.EMPTY;
                return Optional.of(new CaptionSpec.Hover(CaptionSpec.ControlLine.of(ctrl, state), state, false));
            }
            if (pointedEntry != null && !pointedEntry.entry().hint().isEmpty()) {
                return Optional.of(new CaptionSpec.Entry(pointedEntry.entry().key(), pointedEntry.entry().hint()));
            }
            return Optional.empty();
        }

        ActiveCaptureTarget active = activeCaptureTarget();
        if (active == null) {
            return Optional.empty();
        }
        ControlState activeState = controlStateFor(active.descriptor);
        BiPredicate<Device, Integer> down = physicallyDown != null ? physicallyDown : (d, c) -> false;
        List<BlockControl> heldStep = CabControlLayouts.heldStepControls(
                active.layout(), active.seated(), down, active::control);
        if (!heldStep.isEmpty()) {
            List<CaptionSpec.ControlLine> lines = new ArrayList<>(heldStep.size());
            for (BlockControl control : heldStep) {
                lines.add(CaptionSpec.ControlLine.of(control, activeState));
            }
            return Optional.of(new CaptionSpec.Held(lines, heldStep, activeState));
        }

        if (capturedHoverPick != null && capturedHoverPick.control().showTooltip()) {
            return Optional.of(new CaptionSpec.Hover(
                    CaptionSpec.ControlLine.of(capturedHoverPick.control(), activeState),
                    activeState,
                    pointerMode()));
        }
        return Optional.empty();
    }

    /** Returns the live drag caption while dragging a handle whose {@code showTooltip()} is {@code true}. */
    public Optional<CaptionSpec.Drag> activeDragCaption() {
        DragSession drag = activeDrag;
        if (drag == null || drag.ended || !drag.handle.showTooltip()) {
            return Optional.empty();
        }
        return Optional.of(drag.caption());
    }

    /**
     * Tests a world-space ray against {@code descriptor}'s declared {@link ControlInputLayout.Entry} regions
     * (for both static world consoles and moving carriages via {@code carriagePoseOrNull}).
     * Passing {@code entryKey == null} queries presentation hints only (skipping empty hints, verbatim
     * {@code SurfacePointerQuery.java:83-84}); passing a key code (e.g. {@code 'E'}) matches that entry key.
     */
    public static Optional<PointedEntryCandidate> pickPointedEntry(
            ConsoleDescriptor descriptor,
            boolean simple,
            SurfaceRay worldRay,
            double reach,
            Pose carriagePoseOrNull,
            Integer entryKey,
            BooleanSupplier validityCheck,
            BooleanSupplier canCaptureCheck) {
        Objects.requireNonNull(descriptor, "descriptor");
        ControlInputLayout layout = CabControlLayouts.forConsole(descriptor.kind(), descriptor.facing(), simple);
        return pickPointedEntry(descriptor, layout, simple, worldRay, reach, carriagePoseOrNull,
                entryKey, validityCheck, canCaptureCheck);
    }

    /** Convenience overload accepting an API-6 {@link RenderPose} for moving carriages. */
    public static Optional<PointedEntryCandidate> pickPointedEntry(
            ConsoleDescriptor descriptor,
            boolean simple,
            SurfaceRay worldRay,
            double reach,
            RenderPose carriageRenderPoseOrNull,
            Integer entryKey,
            BooleanSupplier validityCheck,
            BooleanSupplier canCaptureCheck) {
        Pose pose = toRigidPose(carriageRenderPoseOrNull);
        return pickPointedEntry(descriptor, simple, worldRay, reach, pose, entryKey, validityCheck, canCaptureCheck);
    }

    /** Overload accepting an explicit {@link ControlInputLayout} (e.g. custom blocks or unit tests with hints). */
    public static Optional<PointedEntryCandidate> pickPointedEntry(
            ConsoleDescriptor descriptor,
            ControlInputLayout layout,
            boolean simple,
            SurfaceRay worldRay,
            double reach,
            Pose carriagePoseOrNull,
            Integer entryKey,
            BooleanSupplier validityCheck,
            BooleanSupplier canCaptureCheck) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(layout, "layout");
        if (worldRay == null || !Double.isFinite(reach) || reach <= 0.0 || layout.pointedEntries().isEmpty()) {
            return Optional.empty();
        }
        SurfaceRay hostRay = carriagePoseOrNull != null ? worldRay.local(carriagePoseOrNull) : worldRay;
        Cell cell = descriptor.cell();
        PointedEntryCandidate nearest = null;
        for (ControlInputLayout.Entry entry : layout.pointedEntries()) {
            if (entryKey != null && entry.key() != entryKey) {
                continue;
            }
            if (entryKey == null && entry.hint().isEmpty()) {
                continue;
            }
            RayHit clipped = clipEntryBounds(entry.bounds(), cell, hostRay, reach);
            if (clipped == null) {
                continue;
            }
            Vec blockLocal = new Vec(
                    clipped.point.x() - cell.x(),
                    clipped.point.y() - cell.y(),
                    clipped.point.z() - cell.z());
            if (!CabControlLayouts.canEnter(layout, entry.key(), blockLocal)) {
                continue;
            }
            if (layout == CabControlLayouts.forConsole(descriptor.kind(), descriptor.facing(), simple)
                    && !CabConsoleGeometry.canEnter(descriptor.kind(), descriptor.facing(), blockLocal)) {
                continue;
            }
            Vec worldHit = carriagePoseOrNull != null ? carriagePoseOrNull.transform(clipped.point) : clipped.point;
            double distance = worldHit.subtract(worldRay.origin()).length();
            if (distance <= reach + 1e-6 && (nearest == null || distance < nearest.distance())) {
                nearest = new PointedEntryCandidate(
                        descriptor.withSeated(false), layout, simple, entry, distance,
                        clipped.point, blockLocal, validityCheck, canCaptureCheck);
            }
        }
        return Optional.ofNullable(nearest);
    }

    // =========================================================================
    // 7. Authentic Crh2CabKeyHint One-Shot Tracker (Crh2CabKeyHint.java:17-55)
    // =========================================================================

    /**
     * Evaluates the one-shot CRH2A nonstandard detailed-mode handle key hint verbatim to
     * {@code Crh2CabKeyHint.afterClientTick}. Emits {@link KeyHintSpec#CRH2A_DETAILED} once upon entering
     * detailed mode on a CRH2A nonstandard console (and again only after switching seats or toggling out
     * and back into detailed mode), deferring while a screen/overlay is open or {@code hideGui} is active.
     */
    public Optional<KeyHintSpec> tickCrh2KeyHint(ConsoleDescriptor seatedConsole, Cell seatCell,
                                                 boolean simple, boolean blocked, boolean hideGui) {
        if (seatedConsole == null || !seatedConsole.seated()
                || seatedConsole.kind() != ConsoleKind.CRH2A_NONSTANDARD) {
            resetCrh2KeyHint();
            return Optional.empty();
        }
        Cell effectiveSeat = seatCell != null ? seatCell : seatedConsole.cell();
        SeatHintIdentity identity = new SeatHintIdentity(seatedConsole.targetId(), effectiveSeat, seatedConsole.cell());
        boolean nextDetailed = !simple;
        if (!identity.equals(hintActive) || hintDetailed != nextDetailed) {
            hintActive = identity;
            hintDetailed = nextDetailed;
            hintShown = false;
        }
        if (!hintDetailed || hintShown || blocked || hideGui) {
            return Optional.empty();
        }
        hintShown = true;
        hostCallbacks.onKeyHint(KeyHintSpec.CRH2A_DETAILED);
        return Optional.of(KeyHintSpec.CRH2A_DETAILED);
    }

    public void resetCrh2KeyHint() {
        hintActive = null;
        hintDetailed = false;
        hintShown = false;
    }

    // =========================================================================
    // 8. Lifecycle Cleanup (Disconnect / Level Unload)
    // =========================================================================

    /**
     * Resets all client-session capture, drag, zoom, key-hint, and handle-cache state cleanly on disconnect.
     * Call only at session teardown.
     */
    public void reset() {
        finishDrag(false);
        releaseHeldMomentaryButton(false);
        session.close(CaptureSession.Phase.CLOSE, sessionCallbacks);
        session.clearExitedSeat();
        zoom = DEFAULT_ZOOM;
        renderedFovDegrees = DEFAULT_FOV_DEGREES;
        lastGameTime = 0L;
        currentPhysicallyDown = (d, c) -> false;
        capturedPhysicalKeys.clear();
        trainHandles.clear();
        cabHandles.clear();
        cabControlStates.clear();
        cabSimpleModes.clear();
        travelTrackers.clear();
        prevVisualHandles.clear();
        currVisualHandles.clear();
        resetCrh2KeyHint();
    }

    /** Explicit removal hook for disassembled carriages (never called on chunk unload). */
    public void removeCarriage(UUID carriageId) {
        if (carriageId == null) return;
        cabHandles.keySet().removeIf(k -> carriageId.equals(k.targetId()));
        cabControlStates.keySet().removeIf(k -> carriageId.equals(k.targetId()));
        cabSimpleModes.keySet().removeIf(k -> carriageId.equals(k.targetId()));
        travelTrackers.keySet().removeIf(k -> carriageId.equals(k.targetId()));
        prevVisualHandles.keySet().removeIf(k -> carriageId.equals(k.targetId()));
        currVisualHandles.keySet().removeIf(k -> carriageId.equals(k.targetId()));
    }

    /** Explicit removal hook for disassembled trains (never called on chunk unload). */
    public void removeTrain(UUID trainId) {
        if (trainId == null) return;
        trainHandles.remove(trainId);
    }

    // =========================================================================
    // Internal Implementation
    // =========================================================================

    private ActiveCaptureTarget activeCaptureTarget() {
        return session.activeTarget() instanceof ActiveCaptureTarget target ? target : null;
    }

    private boolean resolveEffectiveSimple(ConsoleKind kind, CabTargetKey key, boolean fallbackSimple) {
        if (kind == ConsoleKind.CRH2A_STANDARD) {
            return true;
        }
        Boolean authoritative = cabSimpleModes.get(key);
        return authoritative != null ? authoritative : fallbackSimple;
    }

    private boolean beginHandleDrag(
            ConsoleDescriptor descriptor,
            BlockControl.Handle handle,
            ControlState state,
            int mouseButton,
            boolean pointerMode,
            ControlPick hit,
            long gameTime,
            BiPredicate<Device, Integer> physicallyDown) {
        if (activeDrag != null || handle == null || !CabConsoleGeometry.canDrag(handle)) {
            return false;
        }
        // Verbatim SurfaceInteraction.click: a handle drag requires the held physical mouse button.
        if (mouseButton < 0 || mouseButton > MAX_MOUSE_BUTTON || !physicallyDown.test(Device.MOUSE, mouseButton)) {
            return false;
        }
        int initialNotch = handle.notch(state != null ? state : ControlState.EMPTY);
        SliderTrack track = SliderTrack.at(handle, initialNotch, hit.anchorGuiCoord(), hit.guiExtent());
        if (!track.notches().contains(initialNotch)) {
            initialNotch = track.notches().get(0);
        }
        DragSession drag = new DragSession(
                descriptor, handle, track, initialNotch, mouseButton, pointerMode,
                hit.hitPoint(), hit.originalNormX(), hit.originalNormY());
        sendCommand(DispatchPhase.BEGIN, descriptor, -1,
                new ControlInput(handle.id(), initialNotch, ControlInput.Kind.SET, Set.of()),
                0L, hit.hitPoint());
        activeDrag = drag;
        try {
            hostCallbacks.onDragStarted(drag);
        } catch (RuntimeException ex) {
            // Verbatim SurfaceInteraction.click catch block: end drag cleanly if UI creation fails.
            finishDrag(false);
            throw ex;
        }
        return true;
    }

    private void sendCommand(DispatchPhase phase, ConsoleDescriptor descriptor, int entryKey,
                             ControlInput input, long requestId, Vec hitPoint) {
        ControlInput effectiveInput = input;
        HeldMomentaryButton heldBtn = heldMomentaryButton;
        if (phase == DispatchPhase.OPERATE && heldBtn != null && input != null
                && matchesIdentity(descriptor, heldBtn.descriptor().captureIdentity())
                && !input.held().contains(heldBtn.controlId())) {
            java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>(input.held());
            merged.add(heldBtn.controlId());
            effectiveInput = new ControlInput(input.controlId(), input.value(), input.kind(), Set.copyOf(merged));
        }
        hostCallbacks.sendCommand(new DispatchedCommand(phase, descriptor, entryKey, effectiveInput, requestId, hitPoint));
    }

    private static boolean matchesIdentity(ConsoleDescriptor descriptor, Object identity) {
        if (descriptor == null || identity == null) {
            return false;
        }
        if (identity instanceof CaptureTargetIdentity qualified) {
            return descriptor.key().equals(qualified.key()) && descriptor.seated() == qualified.seated();
        }
        if (identity instanceof ConsoleDescriptor other) {
            return descriptor.key().equals(other.key()) && descriptor.seated() == other.seated();
        }
        return descriptor.key().equals(identity);
    }

    private static long physicalKeyId(int keyCode, int scanCode) {
        return (((long) keyCode) << 32) | (scanCode & 0xFFFFFFFFL);
    }

    private static int keyCodeOf(long physicalId) {
        return (int) (physicalId >> 32);
    }

    private static BlockControl resolvePhysicalControl(ConsoleKind kind, BlockControl picked) {
        if (picked == null) return null;
        BlockControl canonical = CabControlLayouts.physicalControlForConsole(kind, picked.id());
        return canonical != null ? canonical : picked;
    }

    private static Face normalizeHorizontal(Face facing) {
        if (facing == null) return Face.NORTH;
        return switch (facing) {
            case NORTH, EAST, SOUTH, WEST -> facing;
            default -> Face.NORTH;
        };
    }

    private static Pose toRigidPose(RenderPose renderPose) {
        if (renderPose == null) return null;
        var q = renderPose.rotation();
        return new Pose(renderPose.translation(), new Quat(q.x(), q.y(), q.z(), q.w()));
    }

    private record RayHit(double distance, Vec point) {}

    /** Exact Kay-Kajiya slab intersection matching MC {@code AABB.clip(from, to)} (returning origin when inside). */
    private static RayHit clipEntryBounds(AABB blockLocalBounds, Cell cell, SurfaceRay hostRay, double reach) {
        Vec origin = hostRay.origin();
        Vec dir = hostRay.direction();
        double lenSq = dir.lengthSquared();
        if (!Double.isFinite(origin.lengthSquared()) || !Double.isFinite(lenSq) || lenSq <= 0.0) {
            return null;
        }
        double minX = blockLocalBounds.minX() + cell.x();
        double minY = blockLocalBounds.minY() + cell.y();
        double minZ = blockLocalBounds.minZ() + cell.z();
        double maxX = blockLocalBounds.maxX() + cell.x();
        double maxY = blockLocalBounds.maxY() + cell.y();
        double maxZ = blockLocalBounds.maxZ() + cell.z();

        if (origin.x() >= minX && origin.x() <= maxX
                && origin.y() >= minY && origin.y() <= maxY
                && origin.z() >= minZ && origin.z() <= maxZ) {
            return new RayHit(0.0, origin);
        }

        Vec unit = dir.scale(1.0 / Math.sqrt(lenSq));
        double[] mins = {minX, minY, minZ};
        double[] maxs = {maxX, maxY, maxZ};
        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] d = {unit.x(), unit.y(), unit.z()};

        double tMin = 0.0;
        double tMax = reach;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1e-12) {
                if (o[axis] < mins[axis] || o[axis] > maxs[axis]) {
                    return null;
                }
            } else {
                double inv = 1.0 / d[axis];
                double t1 = (mins[axis] - o[axis]) * inv;
                double t2 = (maxs[axis] - o[axis]) * inv;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                if (t1 > tMin) tMin = t1;
                if (t2 < tMax) tMax = t2;
                if (tMin > tMax) {
                    return null;
                }
            }
        }
        if (tMin < 0.0 || tMin > reach) {
            return null;
        }
        return new RayHit(tMin, origin.add(unit.scale(tMin)));
    }

    private ControlInputLayout resolveLayoutFor(ConsoleDescriptor descriptor, boolean simple) {
        if (descriptor != null && descriptor.kind() == ConsoleKind.CUSTOM && hostCallbacks != null) {
            ControlInputLayout custom = hostCallbacks.resolveCustomLayout(descriptor, simple);
            if (custom != null) return custom;
        }
        return CabControlLayouts.forConsole(descriptor.kind(), descriptor.facing(), simple);
    }

    private final class ActiveCaptureTarget implements CaptureSession.Target {
        private final ConsoleDescriptor descriptor;
        private final Vec anchorPoint;
        private final BooleanSupplier validityCheck;
        private final BooleanSupplier canCaptureCheck;
        private volatile boolean simple;
        private volatile ControlInputLayout layout;

        ActiveCaptureTarget(ConsoleDescriptor descriptor, ControlInputLayout layout, boolean simple,
                            Vec anchorPoint, BooleanSupplier validityCheck, BooleanSupplier canCaptureCheck) {
            this.descriptor = descriptor;
            this.layout = Objects.requireNonNull(layout, "layout");
            this.simple = simple;
            this.anchorPoint = anchorPoint != null
                    ? anchorPoint
                    : new Vec(descriptor.cell().x() + 0.5, descriptor.cell().y() + 0.5, descriptor.cell().z() + 0.5);
            this.validityCheck = validityCheck != null ? validityCheck : () -> true;
            this.canCaptureCheck = canCaptureCheck != null ? canCaptureCheck : () -> true;
        }

        void updateSimpleMode(boolean nextSimple) {
            this.simple = nextSimple;
            this.layout = resolveLayoutFor(descriptor, nextSimple);
        }

        @Override public Object identity() { return descriptor.captureIdentity(); }
        @Override public boolean seated() { return descriptor.seated(); }
        @Override public boolean valid() { return validityCheck.getAsBoolean(); }
        @Override public boolean canCapture() { return canCaptureCheck.getAsBoolean(); }
        @Override public ControlInputLayout layout() { return layout; }

        @Override
        public BlockControl control(String id) {
            if (descriptor.kind() == ConsoleKind.CUSTOM && hostCallbacks != null) {
                BlockControl custom = hostCallbacks.resolveCustomControl(descriptor, id);
                if (custom != null) return custom;
            }
            return CabControlLayouts.controlForConsole(descriptor.kind(), id);
        }

        @Override
        public void send(CaptureSession.Phase phase, int entryKey, ControlInput input, long requestId) {
            sendCommand(DispatchPhase.fromCapturePhase(phase), descriptor, entryKey, input, requestId, anchorPoint);
        }
    }
}
