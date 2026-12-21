package willow.train.hexie.flow;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java navigation, camera orbit, shell cutaway, pan-inertia, and save/restore state machine
 * for CarriageFlow. All time-dependent transitions accept explicit {@code nowSec} timestamps for
 * deterministic simulation and unit testing.
 */
public final class CarriageFlowNavigationState {
    public static final int VIEW_WIDTH = 178;
    public static final int VIEW_HEIGHT = 146;

    public static final int PAN_DRAG_SLOP = 3;
    public static final float FRONT_YAW = 142f;
    public static final float CAMERA_PITCH = 44f;

    public static final double PAN_INERTIA_DAMPING = 6.5;
    public static final double PAN_MAX_SPEED = 18.0;
    public static final double PAN_STOP_SPEED = 0.08;
    public static final double PAN_RESTRICTED_SNAP_DISTANCE = 9.0;
    public static final double FOCUS_FADE_SECONDS = 0.35;
    public static final double VIEW_TRANSITION_SECONDS = 0.8;
    public static final float DEFAULT_SCENE_SCALE = 12f;
    public static final float DEFAULT_TRACK_ORIGIN_Y =
            CarriageFlowPanBounds.TOP + (CarriageFlowPanBounds.BOTTOM - CarriageFlowPanBounds.TOP) * 0.65f;

    /** Dimensions (in blocks) of a single carriage model in the flow catalog. */
    public record ModelDims(double width, double height, double length) {
        public ModelDims {
            if (!Double.isFinite(width) || width < 0.0
                    || !Double.isFinite(height) || height < 0.0
                    || !Double.isFinite(length) || length < 0.0) {
                throw new IllegalArgumentException("Invalid model dimensions");
            }
        }
    }

    /** Serializable per-tab view state preserved across creative-screen re-opens. */
    public record SavedState(BlockId modelId, long index, long phase, boolean open, double pan, double offset,
                             double velocity, double settlingOffset, double settlingVelocity) {}

    /** A finite blueprint has its own viewport and model alignment. The inventory repeats cyclically. */
    public interface PreviewProjection {
        Vec panDirection();
        double clampPan(double requested);
        double halfVisible(int model, double centerZ, int direction);
    }

    private PreviewProjection preview;
    private long selected;
    private double position, targetPosition, lastFrame, lastInput = Double.NEGATIVE_INFINITY;
    private final CarriageFlowMotion motion = new CarriageFlowMotion();
    private float neighborVisibility = 0.25f;

    private long phase;
    // Camera-only track offset; never applied to the train motion or the upper strip.
    private double panZ, panTarget, panVelocity, lastPanInputTime;
    private double panDragStartX, panDragStartY, panDragStartPosition, panDirectionY;
    private int panScreenDirection;
    private boolean panDraggedRight, manualPan;
    private CarriageFlowMotion settlingPan;
    private long previousFocus;
    private double focusStarted = Double.NEGATIVE_INFINITY;
    private boolean draggingPan, panSnapPending, panSnapCaptured;

    private double yaw = FRONT_YAW, fromYaw = FRONT_YAW, targetYaw = FRONT_YAW;
    private double viewStarted = Double.NEGATIVE_INFINITY;
    private float shell = 1f, fromShell = 1f, targetShell = 1f;

    // Scene geometry binding used by pan inertia & camera projection.
    private CarriageFlowLayout boundLayout;
    private List<ModelDims> boundDims = List.of();
    private double focusDistance;
    private boolean customFocusDistance;
    private float sceneScale = DEFAULT_SCENE_SCALE;
    private float trackOriginY = DEFAULT_TRACK_ORIGIN_Y;

    public CarriageFlowNavigationState() {
        this(0.0);
    }

    public CarriageFlowNavigationState(double initialNowSec) {
        this.lastFrame = initialNowSec;
    }

    /** Computes the standard close-up focus distance matching the CarriageFlow preview framing. */
    public static double computeFocusDistance(List<ModelDims> dims) {
        double maxLength = 19.0;
        if (dims != null && !dims.isEmpty()) {
            maxLength = Double.NEGATIVE_INFINITY;
            for (ModelDims d : dims) {
                if (d != null && d.length() > maxLength) {
                    maxLength = d.length();
                }
            }
            if (!Double.isFinite(maxLength)) {
                maxLength = 19.0;
            }
        }
        return Math.max(0.0, maxLength / 2.0 - 3.0);
    }

    /** Binds the active layout, model dimensions, and camera framing used by pan bounds and inertia. */
    public void bindScene(CarriageFlowLayout layout, List<ModelDims> dims,
                          double focusDistance, float sceneScale, float trackOriginY) {
        preview = null;
        this.boundLayout = layout;
        this.boundDims = dims != null ? List.copyOf(dims) : List.of();
        setFocusDistance(focusDistance);
        this.sceneScale = sceneScale;
        this.trackOriginY = trackOriginY;
    }

    /** Bind a newly baked blueprint. A negative index starts the entry animation. */
    public void bindPreview(CarriageFlowLayout layout, List<ModelDims> dims, PreviewProjection projection,
                            long restoreIndex, double nowSec) {
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(projection, "projection");
        if (dims.size() != layout.size()) throw new IllegalArgumentException("Missing preview dimensions");
        List<ModelDims> snapshot = List.copyOf(dims);
        boolean entering = restoreIndex < 0;
        if (entering) reset(nowSec);
        cancelInteractions();
        boundLayout = layout;
        boundDims = snapshot;
        preview = projection;
        customFocusDistance = true;
        selected = previousFocus = Math.max(0L, Math.min(restoreIndex, layout.size() - 1L));
        targetPosition = layout.center(selected);
        position = entering ? targetPosition - 1.2 : targetPosition;
        motion.restore(position, entering ? 6 : 0, targetPosition);
        focusDistance = previewFocus();
        focusStarted = Double.NEGATIVE_INFINITY;
        manualPan = false;
        if (panZ != 0) panZ = clampPan(panZ);
        holdPan();
        neighborVisibility = 1;
        lastInput = lastFrame = nowSec;
    }

    private double previewFocus() {
        return Math.max(0, boundDims.get((int) selected).length() / 2 - 3);
    }

    public void setFocusDistance(double focusDistance) {
        this.focusDistance = Double.isFinite(focusDistance) ? focusDistance : 0.0;
        this.customFocusDistance = true;
    }

    public double focusDistance() {
        return focusDistance;
    }

    public double focusZ() {
        // Orbit the current observation point instead of sliding the pivot with yaw.
        return -focusDistance;
    }

    private void updateBinding(CarriageFlowLayout layout, List<ModelDims> dims,
                               float sceneScale, float trackOriginY) {
        if (layout != null) useLayout(layout);
        if (preview != null && dims != null && dims.size() != boundLayout.size()) {
            throw new IllegalArgumentException("Missing preview dimensions");
        }
        if (dims != null) {
            this.boundDims = List.copyOf(dims);
            if (!customFocusDistance && !this.boundDims.isEmpty()) {
                this.focusDistance = computeFocusDistance(this.boundDims);
            }
        }
        this.sceneScale = sceneScale;
        this.trackOriginY = trackOriginY;
    }

    public void animate(double nowSec, boolean stripPressed, boolean draggingStrip,
                        CarriageFlowLayout layout, List<ModelDims> dims,
                        float sceneScale, float trackOriginY) {
        updateBinding(layout, dims, sceneScale, trackOriginY);
        animate(nowSec, stripPressed, draggingStrip);
    }

    public void animate(double nowSec, boolean stripPressed, boolean draggingStrip) {
        if (!Double.isFinite(nowSec)) {
            return;
        }
        double elapsed = Math.min(0.1, Math.max(0.0, nowSec - lastFrame));
        lastFrame = nowSec;
        if (!stripPressed) {
            double previousPosition = position;
            motion.advance(elapsed);
            position = motion.position();
            if (manualPan) {
                // Keep a manually positioned preview steady while the strip finishes moving.
                double shift = previousPosition - position;
                panZ += shift;
                panTarget += shift;
            }
        }
        double t = CarriageFlowLayout.ease((nowSec - viewStarted) / VIEW_TRANSITION_SECONDS);
        yaw = fromYaw + (targetYaw - fromYaw) * t;
        shell = (float) (fromShell + (targetShell - fromShell) * t);
        if (preview != null) {
            double target = previewFocus();
            focusDistance += (target - focusDistance) * (1 - Math.exp(-elapsed * 10));
            if (Math.abs(target - focusDistance) < 0.0005) focusDistance = target;
        }
        if (settlingPan != null) {
            settlingPan.target(panTarget);
            settlingPan.advance(elapsed);
            panZ = settlingPan.position();
            if (panZ == panTarget && settlingPan.velocity() == 0.0) {
                settlingPan = null;
            }
        } else if (panSnapPending && Math.abs(panVelocity) >= PAN_STOP_SPEED) {
            double decay = Math.exp(-PAN_INERTIA_DAMPING * elapsed);
            double requested = panZ + panVelocity * (1.0 - decay) / PAN_INERTIA_DAMPING;
            panVelocity *= decay;
            if (Math.abs(panVelocity) < PAN_STOP_SPEED) {
                panVelocity = 0.0;
            }
            movePan(requested, nowSec, draggingStrip);
        } else if (!draggingPan) {
            panVelocity = 0.0;
            panZ += (panTarget - panZ) * (1.0 - Math.exp(-elapsed * 12.0));
            if (Math.abs(panTarget - panZ) < 0.0001) {
                panZ = panTarget;
            }
        }
        if (panSnapPending && !draggingPan && panVelocity == 0.0) {
            panSnapPending = false;
        }
        boolean scrolling = draggingStrip || nowSec - lastInput < 0.16;
        float opacity = scrolling
                ? 1.0f
                : 0.25f + 0.75f * (float) Math.min(1.0, Math.abs(motion.velocity()) / 12.0);
        neighborVisibility += (opacity - neighborVisibility) * (float) (1.0 - Math.exp(-elapsed * 12.0));
    }

    private void useLayout(CarriageFlowLayout layout) {
        if (preview != null && layout != boundLayout) {
            throw new IllegalArgumentException("Bind the matching projection before changing preview layouts");
        }
        boundLayout = layout;
    }

    public void select(long index, CarriageFlowLayout layout, double nowSec) {
        select(index, layout, nowSec, false, false);
    }

    public void select(long index, CarriageFlowLayout layout, double nowSec,
                       boolean stripPressed, boolean draggingStrip) {
        if (layout == null) {
            return;
        }
        useLayout(layout);
        panSnapPending = false;
        animate(nowSec, stripPressed, draggingStrip);
        draggingPan = false;
        if (preview != null) index = Math.max(0L, Math.min(index, layout.size() - 1L));
        focusCarriage(index, layout, nowSec, draggingStrip);
    }

    private void focusCarriage(long index, CarriageFlowLayout layout, double nowSec, boolean draggingStrip) {
        if (index != selected) {
            manualPan = false;
            previousFocus = selected;
            focusStarted = draggingStrip ? Double.NEGATIVE_INFINITY : lastFrame;
            // Both the strip and the camera offset start their approach at the displayed pose and velocity.
            if (settlingPan == null && (panZ != 0.0 || panVelocity != 0.0)) {
                settlingPan = new CarriageFlowMotion();
                settlingPan.restore(panZ, panVelocity, 0.0);
            }
            panTarget = 0.0;
            selected = index;
        }
        panVelocity = 0.0;
        targetPosition = layout.center(index);
        motion.target(targetPosition);
        lastInput = nowSec;
    }

    public void cycle(int delta, double nowSec) {
        cycle(delta, nowSec, false, false);
    }

    public void cycle(int delta, double nowSec, boolean stripPressed, boolean draggingStrip) {
        panSnapPending = false;
        animate(nowSec, stripPressed, draggingStrip);
        panVelocity = 0.0;
        boolean toggle = delta < 0 ? targetShell > 0.5f : targetShell < 0.5f;
        changeView(toggle ? 0 : (delta < 0 ? -1 : 1), nowSec);
    }

    private void changeView(int quarterTurns, double nowSec) {
        fromYaw = yaw;
        fromShell = shell;
        if (quarterTurns == 0) targetShell = targetShell > 0.5f ? 0f : 1f;
        else phase += quarterTurns;
        targetYaw = FRONT_YAW + phase * 90.0;
        viewStarted = nowSec;
    }

    public Mat4 localCamera(double pan, float sceneScale, float trackOriginY) {
        return Mat4.translation(VIEW_WIDTH / 2.0, trackOriginY, 200.0)
                .mul(Mat4.scale(sceneScale, -sceneScale, sceneScale))
                .mul(Mat4.rotationX(Math.toRadians(CAMERA_PITCH)))
                .mul(Mat4.rotationY(Math.toRadians(yaw)))
                .mul(Mat4.translation(0.0, 0.0, -(focusZ() + pan)));
    }

    public Mat4 localCamera(double pan) {
        return localCamera(pan, sceneScale, trackOriginY);
    }

    public double clampPan(double requested) {
        if (preview != null) return preview.clampPan(requested);
        return clampPan(requested, boundLayout, boundDims, sceneScale, trackOriginY);
    }

    public double clampPan(double requested, CarriageFlowLayout layout, List<ModelDims> dims,
                           float sceneScale, float trackOriginY) {
        if (layout == null || dims == null || dims.size() < layout.size()) {
            return 0.0;
        }
        ModelDims model = dims.get(layout.model(selected));
        Mat4 camera = localCamera(0.0, sceneScale, trackOriginY);
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                for (int z = 0; z < 2; z++) {
                    Vec corner = camera.transformPosition(new Vec(
                            (x - 0.5) * model.width(), y * model.height(), (z - 0.5) * model.length()));
                    minX = Math.min(minX, corner.x());
                    maxX = Math.max(maxX, corner.x());
                    minY = Math.min(minY, corner.y());
                    maxY = Math.max(maxY, corner.y());
                }
            }
        }
        Vec direction = camera.transformDirection(new Vec(0.0, 0.0, -1.0));
        return CarriageFlowPanBounds.clamp(requested, minX, maxX, minY, maxY, direction.x(), direction.y());
    }

    private double panSnapPosition(int direction) {
        CarriageFlowLayout layout = boundLayout;
        if (panScreenDirection < 0) {
            if (direction < 0 && panDraggedRight
                    && Math.abs(Math.IEEEremainder(yaw - FRONT_YAW, 360.0)) < 1e-4) {
                // Pull the carriage at the lower left into the front view.
                return halfVisiblePanPosition(direction);
            }
            double length = boundDims.get(layout.model(selected)).length();
            return panDragStartPosition + direction * length;
        }

        if (panScreenDirection == 0) {
            double center = layout.center(selected);
            double midpoint = center + (layout.center(selected + direction) - center) / 2.0;
            double bound = position + clampPan(direction < 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY);
            if (direction * (bound - midpoint) >= 0.0) {
                return midpoint;
            }
        }
        return halfVisiblePanPosition(direction);
    }

    private double halfVisiblePanPosition(int direction) {
        double center = boundLayout.center(selected);
        double neighborCenter = boundLayout.center(selected + direction);
        int neighbor = boundLayout.model(selected + direction);
        ModelDims model = boundDims.get(neighbor);
        double pan = preview == null
                ? CarriageFlowPanBounds.panForHalfVisible(localCamera(0), neighborCenter - position,
                        model.width(), model.height(), model.length(), direction)
                : preview.halfVisible(neighbor, neighborCenter - position, direction);
        if (Double.isFinite(pan)) {
            double visiblePosition = position + pan;
            return direction < 0 ? Math.min(center, visiblePosition) : Math.max(center, visiblePosition);
        }
        return center + direction * Math.min(PAN_RESTRICTED_SNAP_DISTANCE, Math.abs(neighborCenter - center) / 2.0);
    }

    private void movePan(double requested, double nowSec, boolean draggingStrip) {
        if (boundLayout == null || boundDims.size() < boundLayout.size()
                || !Double.isFinite(requested) || requested == panZ) return;
        int direction = requested < panZ ? -1 : 1;
        long neighbor = selected + direction;
        if (preview != null && (neighbor < 0 || neighbor >= boundLayout.size())) {
            panZ = panTarget = clampPan(requested);
            if (panZ != requested) panVelocity = 0;
            return;
        }
        double threshold = panSnapPosition(direction) - position;
        if (direction * (requested - threshold) < 0.0) {
            panZ = panTarget = requested;
            return;
        }

        // Stop this input at the crossing even if a single mouse event spans several carriages.
        panZ = MathClamp.clamp(threshold, Math.min(panZ, requested), Math.max(panZ, requested));
        if (draggingPan) {
            draggingPan = false;
            panSnapCaptured = true;
        }
        panSnapPending = false;
        focusCarriage(neighbor, boundLayout, nowSec, draggingStrip);
    }

    public void holdPan() {
        settlingPan = null;
        panTarget = panZ;
        panVelocity = 0.0;
    }

    public void startPan(double x, double y, double nowSec) {
        startPan(x, y, nowSec, nowSec);
    }

    public void startPan(double x, double y, double startedAt, double nowSec) {
        panSnapPending = false;
        animate(nowSec, false, false);
        holdPan();
        panDragStartX = x;
        panDragStartY = panDirectionY = y;
        panScreenDirection = 0;
        panDraggedRight = false;
        panDragStartPosition = position + panZ;
        manualPan = true;
        lastPanInputTime = startedAt;
        draggingPan = true;
    }

    public void updatePanDrag(double x, double y, CarriageFlowLayout layout, List<ModelDims> dims,
                              double nowSec, float sceneScale, float trackOriginY) {
        updateBinding(layout, dims, sceneScale, trackOriginY);
        updatePanDrag(x, y, nowSec);
    }

    public void updatePanDrag(double x, double y, double nowSec) {
        animate(nowSec, false, false);
        // Remember the mouse's vertical direction in GUI pixels, including for the subsequent fling.
        double dy = y - panDirectionY;
        panDraggedRight = x - panDragStartX > PAN_DRAG_SLOP;
        if (Math.abs(dy) >= 1.0 || (panScreenDirection == 0 && dy != 0.0)) {
            panScreenDirection = dy < 0.0 ? -1 : 1;
            panDirectionY = y;
        }
        Vec direction = panDirection();
        double lengthSquared = direction.x() * direction.x() + direction.y() * direction.y();
        double delta = lengthSquared > 1e-8
                ? ((x - panDragStartX) * direction.x() + (y - panDragStartY) * direction.y()) / lengthSquared
                : 0.0;
        double requested = panDragStartPosition + delta - position;
        double elapsed = nowSec - lastPanInputTime;
        if (elapsed > 1e-4) {
            double sampledVelocity = MathClamp.clamp((requested - panZ) / elapsed, -PAN_MAX_SPEED, PAN_MAX_SPEED);
            panVelocity += (sampledVelocity - panVelocity) * (1.0 - Math.exp(-elapsed * 18.0));
        }
        lastPanInputTime = nowSec;
        movePan(requested, nowSec, false);
    }

    /** Ends an active pointer pan drag and arms inertia fling settling. */
    public void releasePan() {
        draggingPan = false;
        panSnapPending = true;
    }

    /** Applies a scroll-wheel pan nudge when scrolling over empty background space. */
    public void scrollPan(int step, CarriageFlowLayout layout, List<ModelDims> dims,
                          float sceneScale, float trackOriginY) {
        if (layout == null || dims == null || dims.size() < layout.size()) {
            return;
        }
        updateBinding(layout, dims, sceneScale, trackOriginY);
        scrollPan(step);
    }

    public void scrollPan(int step) {
        if (boundLayout == null) return;
        panSnapPending = false;
        panVelocity = 0.0;
        panTarget = clampPan(panTarget + step * 0.5);
    }

    /** Prepares navigation state when the user begins pressing the top consist strip. */
    public void beginStripPress(double nowSec) {
        panSnapPending = false;
        animate(nowSec, false, false);
        holdPan();
        manualPan = false;
        draggingPan = false;
    }

    /** Directly updates unwrapped strip position during a strip drag gesture. */
    public void setStripDragPosition(double nextPosition) {
        position = nextPosition;
        motion.restore(position, 0.0, targetPosition);
    }

    /** Clears transient drag/snap flags (e.g. on view close) without altering saved pose targets. */
    public void cancelInteractions() {
        draggingPan = false;
        panSnapPending = false;
        panSnapCaptured = false;
    }

    /**
     * Activates one of the 5 D-pad controls:
     * 0 = shell cutaway toggle, 1 = rotate CW (phase - 1), 2 = rotate CCW (phase + 1),
     * 3 = screen-left pan step, 4 = screen-right pan step.
     *
     * @return {@code true} if the control was applied (caller should play the UI click sound)
     */
    public boolean activateControl(int control, CarriageFlowLayout layout, List<ModelDims> dims,
                                   double nowSec, float sceneScale, float trackOriginY) {
        if (layout == null || control < 0 || control > 4) {
            return false;
        }
        updateBinding(layout, dims, sceneScale, trackOriginY);
        return activateControl(control, nowSec);
    }

    private Vec panDirection() {
        return preview == null
                ? localCamera(0.0).transformDirection(new Vec(0.0, 0.0, -1.0))
                : preview.panDirection();
    }

    public boolean activateControl(int control, double nowSec) {
        if (boundLayout == null || control < 0 || control > 4) return false;
        animate(nowSec, false, false);
        if (control >= 3) {
            // Project the camera pan into screen space: arrow direction describes the visible train,
            // not the camera or the model's north/south axis.
            double screenX = panDirection().x();
            if (Math.abs(screenX) < 0.0001) {
                screenX = -Math.sin(Math.toRadians(targetYaw));
            }
            double step = (control == 3 ? -1.0 : 1.0) * (screenX >= 0.0 ? 1.0 : -1.0);
            // A direction reversal should not first finish a queued movement the other way.
            if ((panTarget - panZ) * step < 0.0) {
                panTarget = panZ;
            }
            panTarget = clampPan(panTarget + step);
        } else {
            changeView(control == 0 ? 0 : (control == 1 ? -1 : 1), nowSec);
        }
        return true;
    }

    public SavedState save(BlockId currentModelId) {
        return new SavedState(
                currentModelId,
                selected,
                phase,
                targetShell < 0.5f,
                panTarget,
                position - targetPosition,
                motion.velocity(),
                settlingPan == null ? 0.0 : panZ - panTarget,
                settlingPan == null ? 0.0 : settlingPan.velocity()
        );
    }

    public static long resolveSavedIndex(CarriageFlowLayout layout, long savedIndex, int matchedModelIndex) {
        Objects.requireNonNull(layout, "layout");
        return layout.model(savedIndex) == matchedModelIndex ? savedIndex : matchedModelIndex;
    }

    public void restore(SavedState saved, long resolvedIndex, double targetCenter, double nowSec) {
        Objects.requireNonNull(saved, "saved");
        if (preview != null && (resolvedIndex < 0 || resolvedIndex >= boundLayout.size())) {
            throw new IllegalArgumentException("Saved model outside preview");
        }
        selected = resolvedIndex;
        previousFocus = resolvedIndex;
        targetPosition = targetCenter;
        double offset = saved.offset();
        double velocity = saved.velocity();
        // Re-enter a short approach even when the previous train was fully stopped.
        if (Math.abs(offset) < 0.02 && Math.abs(velocity) < 0.1) {
            offset = -1.2;
            velocity = 6.0;
        }
        position = targetPosition + offset;
        motion.restore(position, velocity, targetPosition);
        phase = saved.phase();
        yaw = fromYaw = targetYaw = FRONT_YAW + phase * 90.0;
        shell = fromShell = targetShell = saved.open() ? 0f : 1f;
        viewStarted = Double.NEGATIVE_INFINITY;
        panTarget = saved.pan();
        panZ = panTarget + saved.settlingOffset();
        panVelocity = 0.0;
        lastPanInputTime = 0.0;
        if (saved.settlingOffset() != 0.0 || saved.settlingVelocity() != 0.0) {
            settlingPan = new CarriageFlowMotion();
            settlingPan.restore(panZ, saved.settlingVelocity(), panTarget);
        } else {
            settlingPan = null;
        }
        focusStarted = Double.NEGATIVE_INFINITY;
        manualPan = false;
        draggingPan = false;
        panSnapPending = false;
        panSnapCaptured = false;
        neighborVisibility = 1.0f;
        lastInput = nowSec;
        lastFrame = nowSec;
    }

    public void reset(double nowSec) {
        selected = 0;
        previousFocus = 0;
        position = targetPosition = 0.0;
        motion.reset();
        neighborVisibility = 0.25f;
        phase = 0;
        panZ = panTarget = panVelocity = lastPanInputTime = 0.0;
        panDragStartX = panDragStartY = panDragStartPosition = panDirectionY = 0.0;
        panScreenDirection = 0;
        panDraggedRight = false;
        manualPan = false;
        settlingPan = null;
        focusStarted = Double.NEGATIVE_INFINITY;
        draggingPan = false;
        panSnapPending = false;
        panSnapCaptured = false;
        yaw = fromYaw = targetYaw = FRONT_YAW;
        viewStarted = Double.NEGATIVE_INFINITY;
        shell = fromShell = targetShell = 1f;
        lastInput = Double.NEGATIVE_INFINITY;
        lastFrame = nowSec;
    }

    // --- State accessors for thin UI shells and tests ---

    public long selected() { return selected; }
    public long previousFocus() { return previousFocus; }
    public double position() { return position; }
    public double targetPosition() { return targetPosition; }
    public double velocity() { return motion.velocity(); }
    public double lastFrame() { return lastFrame; }
    public double lastInput() { return lastInput; }
    public double focusStarted() { return focusStarted; }
    public float neighborVisibility() { return neighborVisibility; }
    public long phase() { return phase; }
    public double yaw() { return yaw; }
    public double targetYaw() { return targetYaw; }
    public float shell() { return shell; }
    public float targetShell() { return targetShell; }
    public double panZ() { return panZ; }
    public double panTarget() { return panTarget; }
    public double panVelocity() { return panVelocity; }
    public boolean hasSettlingPan() { return settlingPan != null; }
    public boolean manualPan() { return manualPan; }
    public boolean draggingPan() { return draggingPan; }
    public boolean panSnapPending() { return panSnapPending; }
    public boolean panSnapCaptured() { return panSnapCaptured; }

    public void clearPanSnapCaptured() {
        panSnapCaptured = false;
    }

    public void setPanSnapPending(boolean pending) {
        panSnapPending = pending;
    }

    public void setDraggingPan(boolean dragging) {
        draggingPan = dragging;
    }

    public float focusBlend(boolean draggingStrip) {
        return draggingStrip
                ? 1.0f
                : (float) CarriageFlowLayout.ease((lastFrame - focusStarted) / FOCUS_FADE_SECONDS);
    }

    public boolean isHoverPickReady() {
        return Math.abs(position - targetPosition) < 0.02 && (shell > 0.995f || shell < 0.005f);
    }
}
