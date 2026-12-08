package willow.train.hexie.traincontrol.cab;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java client HUD telemetry, 20 Hz gauge chaser, console-facing heading compass, top ribbon
 * geometry, and {@code TAB} dock-bounce hint animation model for HeXie driving consoles.
 *
 * <p>Consolidates verbatim domain math from original HeXie's {@code DrivingConsoleTelemetry},
 * {@code SimpleCabTrainHud}, and {@code DrivingConsoleHud} so the platform adapter stays an
 * ultra-thin 2D drawer with zero duplicated state machines.
 */
public final class DrivingConsoleHudModel {

    // =========================================================================
    // Top Ribbon Geometry & Styling Constants (verbatim DrivingConsoleHud)
    // =========================================================================

    public static final int SCALE_REFERENCE_WIDTH = 600;
    public static final int RIBBON_HEIGHT = 40;
    public static final int COLUMN_PADDING = 7;
    public static final int ICON_GAP = 4;
    public static final int MAX_ROUTE_TEXT_WIDTH = 140;
    public static final float RIBBON_RADIUS = 7.5F;
    public static final float RIBBON_TOP_Y = 8.0F;
    public static final float RIBBON_WIDTH_RATIO = 0.6F;
    public static final float RIBBON_SCREEN_MARGIN_PX = 16.0F;
    public static final int CLOCK_ICON_WIDTH = 14;
    public static final int ROUTE_ICON_WIDTH = 16;
    public static final int TARGET_BADGE_DIAMETER = 25;
    public static final int LOAD_ICON_WIDTH = 14;
    public static final int ROUNDED_ARC_SEGMENTS = 10;

    public static final double BRAKE_ACTIVE_THRESHOLD = 0.01;
    public static final double OVERSPEED_WARNING_MARGIN_KMH = 5.0;

    public static final int COLOR_RIBBON_SHADOW_TOP = 0x38000000;
    public static final int COLOR_RIBBON_SHADOW_BOT = 0x52000000;
    public static final int COLOR_RIBBON_BG_TOP = 0xE7162029;
    public static final int COLOR_RIBBON_BG_BOT = 0xEA091018;
    public static final int COLOR_RIBBON_BORDER_TOP = 0xFF4AA7B6;
    public static final int COLOR_RIBBON_BORDER_BOT = 0xFF263B48;
    public static final int COLOR_RIBBON_HIGHLIGHT = 0x448CE8F5;
    public static final int COLOR_RIBBON_DIVIDER = 0x664D7C88;

    public static final int COLOR_CLOCK_ICON = 0xFFB9E4E8;
    public static final int COLOR_CLOCK_TEXT = 0xFFEEF4F5;
    public static final int COLOR_DAY_TEXT = 0xFFAAB9C0;
    public static final int COLOR_ROUTE_LABEL = 0xFFFFD94A;
    public static final int COLOR_ROUTE_NAME = 0xFFD8E0E3;
    public static final int COLOR_ROUTE_DISTANCE = 0xFF9EABB1;
    public static final int COLOR_TARGET_MARKER_ACTIVE = 0xFFFFD94A;
    public static final int COLOR_TARGET_MARKER_IDLE = 0xFF8DA7AF;
    public static final int COLOR_SECTION_LABEL = 0xFFAEBCC3;
    public static final int COLOR_SPEED_NORMAL = 0xFFF4F7F7;
    public static final int COLOR_SPEED_WARNING = 0xFFFFD94A;
    public static final int COLOR_SPEED_SEVERE = 0xFFFF4949;
    public static final int COLOR_SPEED_UNIT = 0xFFD8E0E3;
    public static final int COLOR_TARGET_RING = 0xFF8DA7AF;
    public static final int COLOR_TARGET_FILL = 0xFF17232B;
    public static final int COLOR_TARGET_TEXT = 0xFFF4F7F7;
    public static final int COLOR_LOAD_TRACTION = 0xFFB9E4E8;
    public static final int COLOR_LOAD_BRAKE = 0xFFFFC55C;
    public static final int COLOR_LOAD_CUTOUT = 0xFF26313A;

    // =========================================================================
    // Simple Cab Instrument & Approach Prompt Constants (verbatim SimpleCabTrainHud)
    // =========================================================================

    public static final int SPEED_SEGMENTS = 18;
    public static final float SPEED_SEGMENT_BIAS = 0.05F;
    public static final double SPEED_CHASE_RATE = 0.5;
    public static final double THROTTLE_CHASE_RATE = 0.75;
    public static final double PROMPT_CHASE_RATE = 0.5;
    public static final int PROMPT_WIDTH_PADDING = 17;
    public static final int PROMPT_MIN_VISIBLE_WIDTH = 1;
    public static final int PROMPT_TEXT_FIT_MARGIN = 10;
    public static final double DEFAULT_MANUAL_LIMIT_KMH = 250.0;
    public static final double APPROACH_PROMPT_MAX_DISTANCE_M = 120.0;

    public static final float COMPASS_DEADZONE_DEG = 60.0F;
    public static final float COMPASS_STEERING_OFFSET_DEG = 45.0F;
    public static final float COMPASS_QUANTIZATION_DEG = 22.5F;

    public static final int COLOR_SIMPLE_LOAD_TRACTION = 0xFF62E2FF;
    public static final int COLOR_SIMPLE_LOAD_BRAKE = 0xFFFFC55C;

    // =========================================================================
    // TAB Hint Pill Timeline & Layout Constants (verbatim DrivingConsoleHud)
    // =========================================================================

    public static final int HINT_HEIGHT = 16;
    public static final float HINT_RADIUS = 8.0F;
    public static final int HINT_HORIZONTAL_PADDING = 20;
    public static final float HINT_TEXT_OFFSET_X = 10.0F;
    public static final float HINT_TEXT_OFFSET_Y = 3.5F;
    public static final float HINT_BOTTOM_OFFSET_HIGH = 66.0F;
    public static final float HINT_BOTTOM_OFFSET_MEDIUM = 44.0F;
    public static final float HINT_BOTTOM_OFFSET_LOW = 22.0F;

    /** Hint timeline: 3.0s macOS Dock bounce + flash -> 2.0s calm hold -> 0.35s smooth fade-out. */
    public static final double HINT_ANIM_SECONDS = 3.0;
    public static final double HINT_HOLD_SECONDS = 2.0;
    public static final double HINT_FADE_SECONDS = 0.35;
    public static final double HINT_HIDE_START_SECONDS = HINT_ANIM_SECONDS + HINT_HOLD_SECONDS;
    public static final double HINT_TOTAL_SECONDS = HINT_HIDE_START_SECONDS + HINT_FADE_SECONDS;
    public static final float HINT_MIN_VISIBLE_ALPHA = 0.02F;

    public static final String HUD_KEY_PREFIX = "gui.hexie.driving_hud.";
    public static final String KEY_APPROACH_STATION = "gui.hexie.cab.approach_station";
    public static final String KEY_APPROACH_STATION_UNNAMED = "gui.hexie.cab.approach_station_unnamed";

    // =========================================================================
    // Data Records & Value Types
    // =========================================================================

    /** Stable identity of an occupied cab session (verbatim {@code DrivingConsoleHud.CabSession}). */
    public record CabSession(int playerId, UUID vehicleId, Cell consoleCell) {
        public CabSession {
            Objects.requireNonNull(vehicleId, "vehicleId");
            Objects.requireNonNull(consoleCell, "consoleCell");
        }
    }

    /** Resolved HUD telemetry snapshot (verbatim {@code DrivingConsoleTelemetry.Readings}). */
    public record Readings(
            double speedKmh,
            double targetKmh,
            double traction,
            double brake,
            DmiState.Target routeTarget
    ) {
        public static final Readings EMPTY = new Readings(0.0, -1.0, 0.0, 0.0, null);

        public Readings {
            speedKmh = finiteNonnegative(speedKmh);
            targetKmh = finiteNonnegativeOrUnknown(targetKmh);
            traction = MathClamp.clamp(finiteNonnegative(traction), 0.0, 1.0);
            brake = MathClamp.clamp(finiteNonnegative(brake), 0.0, 1.0);
        }

        public boolean hasTargetSpeed() {
            return targetKmh >= 0.0;
        }

        public boolean isBraking() {
            return brake > BRAKE_ACTIVE_THRESHOLD;
        }

        public double activeLoadFraction() {
            return isBraking() ? brake : traction;
        }
    }

    /** Overspeed severity buckets matching {@code DrivingConsoleHud.speedColor}. */
    public enum OverspeedSeverity {
        /** At or below target speed, or target speed unknown ({@code <= target}). */
        NORMAL(COLOR_SPEED_NORMAL),
        /** Mild overspeed ({@code 0 < speed - target <= 5 km/h}). */
        WARNING(COLOR_SPEED_WARNING),
        /** Severe overspeed ({@code speed - target > 5 km/h}). */
        SEVERE(COLOR_SPEED_SEVERE);

        private final int argb;

        OverspeedSeverity(int argb) {
            this.argb = argb;
        }

        public int argb() {
            return argb;
        }
    }

    /** Smoothed 20 Hz instrument chaser (verbatim {@code SimpleCabTrainHud.Gauge}). */
    public static final class Gauge {
        private static final double EQUAL_EPSILON = 1.0E-5;
        private float previous;
        private float value;

        public void reset(float target) {
            float safe = Float.isFinite(target) ? target : 0.0F;
            previous = value = safe;
        }

        public void chase(float target, double rate) {
            float safeTarget = Float.isFinite(target) ? target : 0.0F;
            double safeRate = Double.isFinite(rate) ? rate : 1.0;
            previous = value;
            value = Math.abs((double) safeTarget - (double) value) < EQUAL_EPSILON
                    ? safeTarget
                    : (float) lerp(safeRate, value, safeTarget);
        }

        public float getValue(float partialTick) {
            float pt = Float.isFinite(partialTick) ? partialTick : 1.0F;
            return (float) lerp(pt, previous, value);
        }

        public float previous() {
            return previous;
        }

        public float current() {
            return value;
        }
    }

    /** Pure-Java text & styling content for one top-ribbon frame. */
    public record RibbonContent(
            String clockText,
            TextSpec daySpec,
            boolean hasRouteTarget,
            TextSpec routeLabelSpec,
            TextSpec routeNameSpec,
            TextSpec routeDistanceSpec,
            TextSpec currentSpeedLabelSpec,
            String currentSpeedText,
            OverspeedSeverity overspeedSeverity,
            int currentSpeedColorArgb,
            TextSpec targetSpeedLabelSpec,
            String targetSpeedText,
            TextSpec speedUnitSpec,
            boolean braking,
            TextSpec loadLabelSpec,
            String loadPercentText,
            int loadColorArgb
    ) {}

    /** Measured pixel widths of rendered top-ribbon text strings supplied by the client font engine. */
    public record RibbonMeasurements(
            int clockWidthPx,
            int dayWidthPx,
            int routeLabelWidthPx,
            int routeNameWidthPx,
            int routeDistanceWidthPx,
            int currentLabelWidthPx,
            float currentValueExactWidthPx,
            float speedUnitExactWidthPx,
            int speedUnitWidthPx,
            int reservedSpeedValueWidthPx,
            int targetLabelWidthPx,
            int loadLabelWidthPx,
            int loadValueWidthPx,
            int reservedLoadValueWidthPx
    ) {}

    /** Computed top-ribbon geometry and scale at 40 px height / 600 px reference width. */
    public record RibbonLayout(
            int clockGroupWidth,
            int clockWidth,
            int routeTextWidth,
            int routeLeft,
            int routeWidth,
            float currentGroupWidth,
            int currentLeft,
            int currentWidth,
            int targetGroupWidth,
            int targetLeft,
            int targetWidth,
            int loadTextWidth,
            int loadLeft,
            int loadWidth,
            int totalWidth,
            int height,
            float scale,
            float originX,
            float originY,
            int clockX,
            int clockCenterX,
            int routeX,
            int routeTextCenterX,
            int currentCenterX,
            float currentValueX,
            int targetCenterX,
            int targetCircleX,
            int loadX,
            int loadTextCenterX
    ) {
        public boolean drawable() {
            return scale > 0.0F && totalWidth > 0 && height > 0;
        }
    }

    /** Evaluated frame for the dual-mode approach prompt and shunting-only instrument cluster. */
    public record SimpleInstrumentsFrame(
            boolean showApproachPrompt,
            int promptWidthPx,
            boolean promptTextFits,
            TextSpec approachPromptSpec,
            boolean showInstruments,
            float speedFraction,
            int litSpeedSegments,
            int speedColorArgb,
            float throttleFraction,
            boolean braking,
            double activeLoadFraction,
            int loadColorArgb,
            float compassAngleDeg
    ) {}

    /** Evaluated animation & color frame for the {@code TAB} dock-bounce hint pill. */
    public record HintFrame(
            boolean visible,
            double elapsedSeconds,
            int widthPx,
            int heightPx,
            float baseX,
            float baseY,
            float bottomOffsetPx,
            float pivotX,
            float pivotY,
            float bounceHeightPx,
            float fadeSinkYPx,
            float scaleX,
            float scaleY,
            float fadeAlpha,
            float flash,
            float shadowShrinkPx,
            int shadowTopArgb,
            int shadowBotArgb,
            boolean drawHalo,
            int haloTopArgb,
            int haloBotArgb,
            int bgTopArgb,
            int bgBotArgb,
            int borderTopArgb,
            int borderBotArgb,
            int textArgb,
            boolean drawText
    ) {
        public static final HintFrame HIDDEN = new HintFrame(
                false, -1.0, 0, HINT_HEIGHT, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F,
                0.0F, 0.0F, 1.0F, 1.0F, 0.0F, 0.0F, 0.0F,
                0, 0, false, 0, 0, 0, 0, 0, 0, 0, false);
    }

    // =========================================================================
    // Mutable Session & Gauge State
    // =========================================================================

    private boolean hudRibbonVisible = true;
    private boolean hotbarRendered = false;
    private CabSession activeSession;
    private long hintStartMs = -1L;

    private final Gauge speedGauge = new Gauge();
    private final Gauge throttleGauge = new Gauge();
    private final Gauge promptWidthGauge = new Gauge();
    private CabSession gaugeSession;

    public DrivingConsoleHudModel() {
        throttleGauge.reset(1.0F);
    }

    // =========================================================================
    // 1. Telemetry Resolution (verbatim DrivingConsoleTelemetry minus Create *72)
    // =========================================================================

    /**
     * Resolves HUD telemetry readings from the active train's {@link CabDmiClientState} cache,
     * falling back to the Z2 carriage speed when no DMI snapshot has been received yet.
     */
    public static Readings resolveReadings(UUID trainId, double fallbackSpeedKmh) {
        CabDisplayState display = CabDmiClientState.forTrain(trainId)
                .map(CabDmiClientState.Entry::displayState)
                .orElse(null);
        return resolveReadings(display, fallbackSpeedKmh, 0.0);
    }

    /**
     * Resolves HUD telemetry readings from {@code display} (or Z2 {@code fallbackSpeedKmh} when
     * {@code display == null}) with exact original priority order:
     * <ol>
     *   <li>{@code dmi.speedReadings().permittedKmh()} when {@code dmi.speedReadings() != null} and
     *       {@code hasPermittedSpeed()} (if {@code speedReadings != null && !hasPermittedSpeed()}, target stays unknown {@code -1});</li>
     *   <li>{@code DmiGuidance.resolve(display).guidance().speedKmh()} when {@code routeTarget != null} and {@code guidance.available()};</li>
     *   <li>{@code dmi.lineLimitKmh()} (if {@code >= 0}, otherwise {@code -1}).</li>
     * </ol>
     */
    public static Readings resolveReadings(CabDisplayState display, double fallbackSpeedKmh) {
        return resolveReadings(display, fallbackSpeedKmh, 0.0);
    }

    /** Full overload allowing a fallback traction fraction when {@code display == null}. */
    public static Readings resolveReadings(
            CabDisplayState display,
            double fallbackSpeedKmh,
            double fallbackTraction
    ) {
        double speed = display == null ? fallbackSpeedKmh : display.speedKmh();
        double target = -1.0;
        double traction = display == null ? fallbackTraction : display.dmi().traction();
        double brake = display == null ? 0.0 : display.dmi().brake();
        DmiState.Target routeTarget = display == null ? null : DmiGuidance.target(display);

        if (display != null) {
            DmiState dmi = display.dmi();
            if (dmi.speedReadings() != null) {
                if (dmi.speedReadings().hasPermittedSpeed()) {
                    target = dmi.speedReadings().permittedKmh();
                }
            } else if (routeTarget == null) {
                target = dmi.lineLimitKmh();
            } else {
                DmiGuidance guidance = DmiGuidance.resolve(display).guidance();
                if (guidance.available()) {
                    target = guidance.speedKmh();
                } else if (dmi.lineLimitKmh() >= 0.0) {
                    target = dmi.lineLimitKmh();
                }
            }
        }

        return new Readings(
                finiteNonnegative(speed),
                finiteNonnegativeOrUnknown(target),
                MathClamp.clamp(finiteNonnegative(traction), 0.0, 1.0),
                MathClamp.clamp(finiteNonnegative(brake), 0.0, 1.0),
                routeTarget);
    }

    public static double finiteNonnegative(double value) {
        return Double.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    public static double finiteNonnegativeOrUnknown(double value) {
        return Double.isFinite(value) && value >= 0.0 ? value : -1.0;
    }

    // =========================================================================
    // 2. Simple Cab Gauges & Console-Facing Compass (verbatim SimpleCabTrainHud)
    // =========================================================================

    /**
     * Quantizes speed into {@value #SPEED_SEGMENTS} segments relative to {@code maxSpeed}
     * (verbatim {@code SimpleCabTrainHud.tick}: {@code (int)(clamp(|v|/max + 0.05, 0, 1) * 18) / 18f}).
     */
    public static float computeSpeedGaugeTarget(double speed, double maxSpeed) {
        if (!Double.isFinite(speed) || !Double.isFinite(maxSpeed) || maxSpeed <= 0.0) {
            return 0.0F;
        }
        double clamped = MathClamp.clamp(Math.abs(speed) / maxSpeed + SPEED_SEGMENT_BIAS, 0.0, 1.0);
        return ((int) (clamped * SPEED_SEGMENTS)) / (float) SPEED_SEGMENTS;
    }

    /**
     * Advances 20 Hz HUD gauge chasers ({@code speed} @ 0.5, {@code throttle} @ 0.75,
     * {@code promptSize} @ 0.5). Resets speed &amp; throttle immediately on entering a new cab session,
     * and resets {@code promptSize} to {@code 0} when {@code session == null}.
     */
    public void tick(
            CabSession session,
            double speedKmh,
            double maxSpeedKmh,
            double throttleTarget,
            int approachPromptTextWidthPx
    ) {
        if (session == null) {
            gaugeSession = null;
            promptWidthGauge.reset(0.0F);
            return;
        }
        float speedTarget = computeSpeedGaugeTarget(speedKmh, maxSpeedKmh);
        float clampedThrottle = Double.isFinite(throttleTarget)
                ? (float) MathClamp.clamp(throttleTarget, 0.0, 1.0)
                : 1.0F;
        if (!session.equals(gaugeSession)) {
            gaugeSession = session;
            speedGauge.reset(speedTarget);
            throttleGauge.reset(clampedThrottle);
        }
        speedGauge.chase(speedTarget, SPEED_CHASE_RATE);
        throttleGauge.chase(clampedThrottle, THROTTLE_CHASE_RATE);
        float promptTarget = approachPromptTextWidthPx > 0
                ? (float) (approachPromptTextWidthPx + PROMPT_WIDTH_PADDING)
                : 0.0F;
        promptWidthGauge.chase(promptTarget, PROMPT_CHASE_RATE);
    }

    /**
     * Convenience 20 Hz tick driven directly by resolved {@link Readings}.
     * Uses {@code manualLimitKmh} when positive, otherwise {@code readings.targetKmh()} (if {@code > 1.0}),
     * otherwise {@value #DEFAULT_MANUAL_LIMIT_KMH}.
     */
    public void tick(
            CabSession session,
            Readings readings,
            double manualLimitKmh,
            int approachPromptTextWidthPx
    ) {
        if (session == null) {
            tick(null, 0.0, 0.0, 1.0, 0);
            return;
        }
        Readings r = readings == null ? Readings.EMPTY : readings;
        double maxSpeed = (Double.isFinite(manualLimitKmh) && manualLimitKmh > 0.0)
                ? manualLimitKmh
                : (r.targetKmh() > 1.0 ? r.targetKmh() : DEFAULT_MANUAL_LIMIT_KMH);
        double throttleTarget = readings == null
                ? 1.0
                : (r.isBraking() ? (1.0 - r.brake()) : r.traction());
        tick(session, r.speedKmh(), maxSpeed, throttleTarget, approachPromptTextWidthPx);
    }

    public float speedGaugeValue(float partialTick) {
        return MathClamp.clamp(speedGauge.getValue(partialTick), 0.0F, 1.0F);
    }

    public int litSpeedSegments(float partialTick) {
        return MathClamp.clamp(Math.round(speedGaugeValue(partialTick) * SPEED_SEGMENTS), 0, SPEED_SEGMENTS);
    }

    public float throttleGaugeValue(float partialTick) {
        return MathClamp.clamp(throttleGauge.getValue(partialTick), 0.0F, 1.0F);
    }

    public int promptWidthPx(float partialTick) {
        return Math.max(0, (int) promptWidthGauge.getValue(partialTick));
    }

    public boolean hasVisibleApproachPrompt(float partialTick) {
        return promptWidthPx(partialTick) > PROMPT_MIN_VISIBLE_WIDTH;
    }

    public boolean doesApproachPromptTextFit(int textWidthPx, float partialTick) {
        return textWidthPx >= 0 && textWidthPx < promptWidthPx(partialTick) - PROMPT_TEXT_FIT_MARGIN;
    }

    /**
     * Builds the station approach prompt {@link TextSpec} when approaching a station within
     * {@value #APPROACH_PROMPT_MAX_DISTANCE_M} m (shared across both simple and detailed modes).
     */
    public static Optional<TextSpec> approachPromptSpec(DmiState.Target routeTarget) {
        if (routeTarget == null
                || routeTarget.kind() != DmiState.TargetKind.STATION
                || routeTarget.distanceM() > APPROACH_PROMPT_MAX_DISTANCE_M) {
            return Optional.empty();
        }
        int distanceMeters = Math.max(0, (int) Math.round(routeTarget.distanceM()));
        if (routeTarget.name().isBlank()) {
            return Optional.of(TextSpec.translatable(KEY_APPROACH_STATION_UNNAMED, distanceMeters));
        }
        return Optional.of(TextSpec.translatable(KEY_APPROACH_STATION, routeTarget.name(), distanceMeters));
    }

    /** Returns the console-local horizontal forward vector for {@code consoleFacing} (defaults to {@link Face#NORTH}). */
    public static Vec consoleForwardLocal(Face consoleFacing) {
        if (consoleFacing == null) {
            return new Vec(0.0, 0.0, -1.0);
        }
        return switch (consoleFacing) {
            case NORTH, SOUTH, EAST, WEST -> new Vec(consoleFacing.dx(), 0.0, consoleFacing.dz());
            default -> new Vec(0.0, 0.0, -1.0);
        };
    }

    /** Returns the console-local forward offset {@code consoleCell - seatCell} (verbatim {@code SimpleCabTrainHud}). */
    public static Vec consoleForwardLocal(Cell consoleCell, Cell seatCell) {
        Objects.requireNonNull(consoleCell, "consoleCell");
        Objects.requireNonNull(seatCell, "seatCell");
        return new Vec(
                consoleCell.x() - seatCell.x(),
                consoleCell.y() - seatCell.y(),
                consoleCell.z() - seatCell.z());
    }

    /** Rotates the console-local forward vector into world space via {@code carriagePose} (identity when null). */
    public static Point3 rotateConsoleForward(Face consoleFacing, RenderPose carriagePose) {
        return rotateConsoleForward(consoleForwardLocal(consoleFacing),
                carriagePose == null ? Quat.IDENTITY : carriagePose.rotation());
    }

    /** Rotates {@code consoleCell - seatCell} into world space via {@code carriagePose} (identity when null). */
    public static Point3 rotateConsoleForward(Cell consoleCell, Cell seatCell, RenderPose carriagePose) {
        return rotateConsoleForward(consoleForwardLocal(consoleCell, seatCell),
                carriagePose == null ? Quat.IDENTITY : carriagePose.rotation());
    }

    /** Rotates a console-local forward vector by {@code carriageRotation} (identity when null). */
    public static Point3 rotateConsoleForward(Vec localForward, Quat carriageRotation) {
        Objects.requireNonNull(localForward, "localForward");
        Quat rot = carriageRotation == null ? Quat.IDENTITY : carriageRotation;
        Vec world = rot.rotate(localForward);
        double x = Double.isFinite(world.x()) ? world.x() : 0.0;
        double y = Double.isFinite(world.y()) ? world.y() : 0.0;
        double z = Double.isFinite(world.z()) ? world.z() : -1.0;
        return new Point3(x, y, z);
    }

    /**
     * Exact console-facing 16-direction compass angle (verbatim {@code SimpleCabTrainHud.directionAngle},
     * fixes {@code P2-4.8} rear-facing console inversion):
     * <ol>
     *   <li>{@code heading = toDegrees(atan2(-fwd.x, fwd.z))}</li>
     *   <li>{@code angle = wrapDegrees(heading + (reverse ? 180 : 0) - cameraYawDegrees)} into {@code [-180, 180)}</li>
     *   <li>Deadzone: {@code |angle| < 60 -> 0}</li>
     *   <li>Steering offset: {@code angle += steering * (reverse ? -45 : 45)}</li>
     *   <li>Quantize to 22.5° steps: {@code 22.5f * round(angle / 22.5f)}</li>
     * </ol>
     */
    public static float directionAngle(
            Point3 rotatedConsoleForward,
            boolean reverse,
            float cameraYawDegrees,
            int steering
    ) {
        Objects.requireNonNull(rotatedConsoleForward, "rotatedConsoleForward");
        float heading = (float) Math.toDegrees(
                Math.atan2(-rotatedConsoleForward.x(), rotatedConsoleForward.z()));
        float camYaw = Float.isFinite(cameraYawDegrees) ? cameraYawDegrees : 0.0F;
        float angle = wrapDegrees(heading + (reverse ? 180.0F : 0.0F) - camYaw);
        if (Math.abs(angle) < COMPASS_DEADZONE_DEG) {
            angle = 0.0F;
        }
        int steer = MathClamp.clamp(steering, -1, 1);
        angle += steer * (reverse ? -COMPASS_STEERING_OFFSET_DEG : COMPASS_STEERING_OFFSET_DEG);
        return COMPASS_QUANTIZATION_DEG * Math.round(angle / COMPASS_QUANTIZATION_DEG);
    }

    /** Convenience overload reading reverse and steering bits from a {@link SimpleCabControls} keyboard mask. */
    public static float directionAngle(
            Point3 rotatedConsoleForward,
            int keyboardMask,
            float cameraYawDegrees
    ) {
        boolean reverse = (keyboardMask & SimpleCabControls.BACKWARD) != 0;
        int steering = SimpleCabControls.steering(keyboardMask);
        return directionAngle(rotatedConsoleForward, reverse, cameraYawDegrees, steering);
    }

    /** Convenience overload computing console-facing direction angle from console {@link Face} and carriage {@link RenderPose}. */
    public static float directionAngle(
            Face consoleFacing,
            RenderPose carriagePose,
            int keyboardMask,
            float cameraYawDegrees
    ) {
        return directionAngle(rotateConsoleForward(consoleFacing, carriagePose), keyboardMask, cameraYawDegrees);
    }

    /** Convenience overload computing console-facing direction angle from {@code consoleCell - seatCell} and carriage {@link RenderPose}. */
    public static float directionAngle(
            Cell consoleCell,
            Cell seatCell,
            RenderPose carriagePose,
            int keyboardMask,
            float cameraYawDegrees
    ) {
        return directionAngle(rotateConsoleForward(consoleCell, seatCell, carriagePose), keyboardMask, cameraYawDegrees);
    }

    /**
     * Computes the world compass bearing in {@code [0, 360)} degrees of a console facing {@code consoleFacing}
     * mounted on a carriage at {@code carriagePose} (Minecraft yaw convention: {@code 0° = South, 90° = West,
     * 180° = North, 270° = East}; rear-facing consoles point exactly 180° opposite front-facing consoles).
     */
    public static double computeConsoleCompassDeg(Face consoleFacing, RenderPose carriagePose) {
        Point3 fwd = rotateConsoleForward(consoleFacing, carriagePose);
        double deg = Math.toDegrees(Math.atan2(-fwd.x(), fwd.z()));
        double norm = deg % 360.0;
        if (norm < 0.0) {
            norm += 360.0;
        }
        return (norm == 360.0 || norm == 0.0) ? 0.0 : norm;
    }

    /** Evaluates the dual-mode approach prompt and simple-mode instrument cluster for one render frame. */
    public SimpleInstrumentsFrame evaluateSimpleInstruments(
            Readings readings,
            boolean simpleMode,
            Face consoleFacing,
            RenderPose carriagePose,
            int keyboardMask,
            float cameraYawDegrees,
            int approachPromptTextWidthPx,
            float partialTick
    ) {
        Point3 rotatedForward = rotateConsoleForward(consoleFacing, carriagePose);
        return evaluateSimpleInstruments(readings, simpleMode, rotatedForward,
                keyboardMask, cameraYawDegrees, approachPromptTextWidthPx, partialTick);
    }

    /** Evaluates the dual-mode approach prompt and simple-mode instrument cluster from an explicit rotated console forward vector. */
    public SimpleInstrumentsFrame evaluateSimpleInstruments(
            Readings readings,
            boolean simpleMode,
            Point3 rotatedConsoleForward,
            int keyboardMask,
            float cameraYawDegrees,
            int approachPromptTextWidthPx,
            float partialTick
    ) {
        Readings r = readings == null ? Readings.EMPTY : readings;
        Optional<TextSpec> promptOpt = approachPromptSpec(r.routeTarget());
        int promptW = promptWidthPx(partialTick);
        boolean showPrompt = promptW > PROMPT_MIN_VISIBLE_WIDTH;
        boolean promptFits = showPrompt
                && promptOpt.isPresent()
                && approachPromptTextWidthPx >= 0
                && approachPromptTextWidthPx < promptW - PROMPT_TEXT_FIT_MARGIN;
        float speedFrac = speedGaugeValue(partialTick);
        int segs = litSpeedSegments(partialTick);
        int speedCol = speedColor(r.speedKmh(), r.targetKmh());
        float throttleFrac = throttleGaugeValue(partialTick);
        boolean braking = r.isBraking();
        int loadCol = braking ? COLOR_SIMPLE_LOAD_BRAKE : COLOR_SIMPLE_LOAD_TRACTION;
        float compassDeg = rotatedConsoleForward != null
                ? directionAngle(rotatedConsoleForward, keyboardMask, cameraYawDegrees)
                : 0.0F;
        return new SimpleInstrumentsFrame(
                showPrompt,
                promptW,
                promptFits,
                promptOpt.orElse(null),
                simpleMode,
                speedFrac,
                segs,
                speedCol,
                throttleFrac,
                braking,
                r.activeLoadFraction(),
                loadCol,
                compassDeg);
    }

    // =========================================================================
    // 3. Top Ribbon, TAB Toggle, TAB_LIST Suppression & Dock-Bounce Hint
    // =========================================================================

    /** Toggles top-ribbon visibility (invoke on {@code GLFW_KEY_TAB} press while driving and {@code screen == null}). */
    public boolean onTabPressed() {
        hudRibbonVisible = !hudRibbonVisible;
        return hudRibbonVisible;
    }

    /** Guarded {@code TAB} press handler returning {@code true} iff visibility was toggled. */
    public boolean onTabPressed(boolean driving, boolean screenOpen) {
        if (!driving || screenOpen) {
            return false;
        }
        hudRibbonVisible = !hudRibbonVisible;
        return true;
    }

    public boolean isHudRibbonVisible() {
        return hudRibbonVisible;
    }

    public void setHudRibbonVisible(boolean visible) {
        this.hudRibbonVisible = visible;
    }

    /**
     * Returns {@code true} when {@code VanillaGuiLayers.TAB_LIST} must be canceled at
     * {@code EventPriority.HIGHEST} so the player list does not obscure driving readouts.
     */
    public boolean shouldSuppressTabList(boolean driving) {
        return driving;
    }

    /** Overload checking both driving state and that no screen is currently open. */
    public boolean shouldSuppressTabList(boolean driving, boolean screenOpen) {
        return driving && !screenOpen;
    }

    /** Records start of GUI frame (verbatim {@code DrivingConsoleHud.beforeGui}). */
    public void onBeforeRenderGui() {
        hotbarRendered = false;
    }

    /** Records that {@code VanillaGuiLayers.HOTBAR} rendered this frame (verbatim {@code DrivingConsoleHud.afterLayer}). */
    public void onHotbarLayerRendered() {
        hotbarRendered = true;
    }

    public boolean isHotbarRendered() {
        return hotbarRendered;
    }

    /**
     * Tracks the occupied cab session and starts the {@code TAB} hint dock-bounce animation timer
     * whenever entering a new cab session; clears session state when {@code session == null}.
     */
    public void ensureSession(CabSession session, long nowMillis) {
        if (session == null) {
            resetSession();
            return;
        }
        if (!session.equals(activeSession)) {
            activeSession = session;
            hintStartMs = nowMillis;
        }
    }

    public CabSession activeSession() {
        return activeSession;
    }

    public long hintStartMs() {
        return hintStartMs;
    }

    /**
     * Clears transient cab session, hint animation timer, gauge state, and hotbar frame flag on
     * dismount or client logout (preserves the user's {@code TAB} ribbon visibility toggle across
     * dismount/remount, matching original {@code DrivingConsoleHud}).
     */
    public void resetSession() {
        activeSession = null;
        hintStartMs = -1L;
        gaugeSession = null;
        speedGauge.reset(0.0F);
        throttleGauge.reset(1.0F);
        promptWidthGauge.reset(0.0F);
        hotbarRendered = false;
    }

    /** Full client-logout reset restoring session state and default ribbon visibility ({@code true}). */
    public void resetOnLogout() {
        resetSession();
        hudRibbonVisible = true;
    }

    /** Classifies current speed vs target speed into exact overspeed buckets ({@code <= target}, {@code <= target + 5}, {@code > target + 5}). */
    public static OverspeedSeverity overspeedSeverity(double currentKmh, double targetKmh) {
        if (!Double.isFinite(targetKmh) || targetKmh < 0.0
                || !Double.isFinite(currentKmh) || currentKmh <= targetKmh) {
            return OverspeedSeverity.NORMAL;
        }
        return (currentKmh - targetKmh) <= OVERSPEED_WARNING_MARGIN_KMH
                ? OverspeedSeverity.WARNING
                : OverspeedSeverity.SEVERE;
    }

    /** Returns the ARGB text color for {@code currentKmh} against {@code targetKmh}. */
    public static int speedColor(double currentKmh, double targetKmh) {
        return overspeedSeverity(currentKmh, targetKmh).argb();
    }

    /** Formats Minecraft {@code dayTime} into {@code HH:MM:SS} (verbatim {@code DrivingConsoleHud.gameClock}). */
    public static String gameClock(long dayTime) {
        long ticks = Math.floorMod(dayTime, 24000L);
        long seconds = Math.floorMod(ticks + 6000L, 24000L) * 86400L / 24000L;
        long hour = seconds / 3600L;
        long minute = seconds / 60L % 60L;
        long second = seconds % 60L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hour, minute, second);
    }

    /** Returns 1-based world day count (verbatim {@code Math.floorDiv(dayTime, 24000L) + 1}). */
    public static long gameDay(long dayTime) {
        return Math.floorDiv(dayTime, 24000L) + 1L;
    }

    public static TextSpec localized(String suffix, Object... args) {
        Objects.requireNonNull(suffix, "suffix");
        return TextSpec.translatable(HUD_KEY_PREFIX + suffix, args);
    }

    public static TextSpec distanceSpec(double metres) {
        double m = finiteNonnegative(metres);
        return m >= 1000.0
                ? localized("distance_km", String.format(Locale.ROOT, "%.1f", m / 1000.0))
                : localized("distance_m", String.format(Locale.ROOT, "%.0f", m));
    }

    public static TextSpec targetKindSpec(DmiState.TargetKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case STATION -> localized("station");
            case SIGNAL -> localized("signal");
            case SPEED_RESTRICTION -> localized("speed_restriction");
        };
    }

    /** Builds all localized labels, formatted numbers, and colors for the top ribbon. */
    public static RibbonContent buildRibbonContent(Readings readings, long dayTime) {
        Readings r = readings == null ? Readings.EMPTY : readings;
        DmiState.Target target = r.routeTarget();
        boolean hasTarget = target != null;
        TextSpec routeLabel = !hasTarget
                ? localized("status")
                : (target.kind() == DmiState.TargetKind.STATION
                        ? localized("stop_position")
                        : localized("ahead_target"));
        TextSpec routeName = !hasTarget
                ? localized("train_running")
                : (target.name().isBlank() ? targetKindSpec(target.kind()) : TextSpec.literal(target.name()));
        TextSpec routeDistance = !hasTarget
                ? TextSpec.empty()
                : localized("distance", distanceSpec(target.distanceM()));

        String currentText = Integer.toString((int) Math.round(r.speedKmh()));
        OverspeedSeverity severity = overspeedSeverity(r.speedKmh(), r.targetKmh());
        String targetText = r.hasTargetSpeed()
                ? Integer.toString((int) Math.round(r.targetKmh()))
                : "--";
        boolean braking = r.isBraking();
        String loadPercent = String.format(Locale.ROOT, "%.0f%%", r.activeLoadFraction() * 100.0);
        int loadColor = braking ? COLOR_LOAD_BRAKE : COLOR_LOAD_TRACTION;

        return new RibbonContent(
                gameClock(dayTime),
                localized("day", gameDay(dayTime)),
                hasTarget,
                routeLabel,
                routeName,
                routeDistance,
                localized("current_speed"),
                currentText,
                severity,
                severity.argb(),
                localized("target_speed"),
                targetText,
                localized("unit_kmh"),
                braking,
                localized(braking ? "brake" : "traction"),
                loadPercent,
                loadColor);
    }

    /** Computes ribbon scale factor matching {@code Math.min(guiWidth * 0.6f / 600, (guiWidth - 16f) / ribbonWidth)}. */
    public static float computeRibbonScale(int guiWidth, int ribbonWidth) {
        if (guiWidth <= 0 || ribbonWidth <= 0) {
            return 0.0F;
        }
        float scale = Math.min(
                guiWidth * RIBBON_WIDTH_RATIO / SCALE_REFERENCE_WIDTH,
                (guiWidth - RIBBON_SCREEN_MARGIN_PX) / ribbonWidth);
        return Float.isFinite(scale) && scale > 0.0F ? scale : 0.0F;
    }

    /** Computes exact top-ribbon column widths, divider offsets, scale, and element anchors. */
    public static RibbonLayout computeRibbonLayout(int guiWidth, RibbonMeasurements m) {
        Objects.requireNonNull(m, "measurements");
        int clockGroupWidth = CLOCK_ICON_WIDTH + ICON_GAP + Math.max(0, m.clockWidthPx());
        int clockWidth = Math.max(clockGroupWidth, Math.max(0, m.dayWidthPx())) + COLUMN_PADDING * 2;

        int routeTextWidth = Math.max(Math.max(0, m.routeLabelWidthPx()),
                Math.max(Math.max(0, m.routeNameWidthPx()), Math.max(0, m.routeDistanceWidthPx())));
        int routeWidth = ROUTE_ICON_WIDTH + ICON_GAP + routeTextWidth + COLUMN_PADDING * 2;

        float currentExact = Float.isFinite(m.currentValueExactWidthPx()) ? Math.max(0.0F, m.currentValueExactWidthPx()) : 0.0F;
        float unitExact = Float.isFinite(m.speedUnitExactWidthPx()) ? Math.max(0.0F, m.speedUnitExactWidthPx()) : 0.0F;
        float currentGroupWidth = currentExact + ICON_GAP + unitExact;
        int reservedSpeedWidth = Math.max(0, m.reservedSpeedValueWidthPx()) + ICON_GAP + Math.max(0, m.speedUnitWidthPx());
        int currentWidth = Math.max(Math.max(0, m.currentLabelWidthPx()),
                Math.max((int) Math.ceil(currentGroupWidth), reservedSpeedWidth)) + COLUMN_PADDING * 2;

        int targetGroupWidth = TARGET_BADGE_DIAMETER + ICON_GAP + Math.max(0, m.speedUnitWidthPx());
        int targetWidth = Math.max(Math.max(0, m.targetLabelWidthPx()), targetGroupWidth) + COLUMN_PADDING * 2;

        int loadTextWidth = Math.max(Math.max(0, m.loadLabelWidthPx()),
                Math.max(Math.max(0, m.loadValueWidthPx()), Math.max(0, m.reservedLoadValueWidthPx())));
        int loadWidth = LOAD_ICON_WIDTH + ICON_GAP + loadTextWidth + COLUMN_PADDING * 2;

        int routeLeft = clockWidth;
        int currentLeft = routeLeft + routeWidth;
        int targetLeft = currentLeft + currentWidth;
        int loadLeft = targetLeft + targetWidth;
        int totalWidth = loadLeft + loadWidth;

        float scale = computeRibbonScale(guiWidth, totalWidth);
        float originX = (guiWidth - totalWidth * scale) / 2.0F;

        int clockX = (clockWidth - clockGroupWidth) / 2;
        int clockCenterX = clockWidth / 2;
        int routeX = routeLeft + (routeWidth - (ROUTE_ICON_WIDTH + ICON_GAP + routeTextWidth)) / 2;
        int routeTextCenterX = routeX + ROUTE_ICON_WIDTH + ICON_GAP + routeTextWidth / 2;
        int currentCenterX = currentLeft + currentWidth / 2;
        float currentValueX = currentLeft + (currentWidth - currentGroupWidth) / 2.0F;
        int targetCenterX = targetLeft + targetWidth / 2;
        int targetCircleX = targetLeft + (targetWidth - targetGroupWidth) / 2 + 12;
        int loadX = loadLeft + (loadWidth - (LOAD_ICON_WIDTH + ICON_GAP + loadTextWidth)) / 2;
        int loadTextCenterX = loadX + LOAD_ICON_WIDTH + ICON_GAP + loadTextWidth / 2;

        return new RibbonLayout(
                clockGroupWidth,
                clockWidth,
                routeTextWidth,
                routeLeft,
                routeWidth,
                currentGroupWidth,
                currentLeft,
                currentWidth,
                targetGroupWidth,
                targetLeft,
                targetWidth,
                loadTextWidth,
                loadLeft,
                loadWidth,
                totalWidth,
                RIBBON_HEIGHT,
                scale,
                originX,
                RIBBON_TOP_Y,
                clockX,
                clockCenterX,
                routeX,
                routeTextCenterX,
                currentCenterX,
                currentValueX,
                targetCenterX,
                targetCircleX,
                loadX,
                loadTextCenterX);
    }

    /**
     * Computes bottom vertical clearance for the {@code TAB} hint pill ({@code 66 / 44 / 22} px):
     * <ul>
     *   <li>{@code 66 px} when shunting instruments are shown ({@code simpleMode}), an approach prompt is active
     *       ({@code hasApproachPrompt}), or survival bars + XP bar are visible ({@code hotbarRendered && survivalBars},
     *       since XP bar is NEVER suppressed per {@code P1-12});</li>
     *   <li>{@code 44 px} when the creative hotbar is rendered without survival bars/instruments;</li>
     *   <li>{@code 22 px} when the hotbar is hidden in detailed mode with no approach prompt.</li>
     * </ul>
     */
    public static float hintBottomOffset(
            boolean simpleMode,
            boolean hotbarRendered,
            boolean survivalBars,
            boolean hasApproachPrompt
    ) {
        if (simpleMode || hasApproachPrompt || (hotbarRendered && survivalBars)) {
            return HINT_BOTTOM_OFFSET_HIGH;
        }
        if (hotbarRendered) {
            return HINT_BOTTOM_OFFSET_MEDIUM;
        }
        return HINT_BOTTOM_OFFSET_LOW;
    }

    /** Convenience overload matching original {@code DrivingConsoleHud} 3-flag rule. */
    public static float hintBottomOffset(boolean simpleMode, boolean hotbarRendered, boolean survivalBars) {
        return hintBottomOffset(simpleMode, hotbarRendered, survivalBars, false);
    }

    /** Convenience overload selecting {@code 66 / 44 / 22} strictly from {@code hotbarRendered} and {@code hasApproachPrompt}. */
    public static float hintBottomOffset(boolean hotbarRendered, boolean hasApproachPrompt) {
        return hintBottomOffset(false, hotbarRendered, false, hasApproachPrompt);
    }

    /** Evaluates the active session's {@code TAB} hint pill animation at {@code nowMillis}. */
    public HintFrame evaluateHint(
            long nowMillis,
            int guiWidth,
            int guiHeight,
            int hintTextWidthPx,
            boolean simpleMode,
            boolean survivalBars,
            boolean hasApproachPrompt
    ) {
        if (hintStartMs < 0L) {
            return HintFrame.HIDDEN;
        }
        double elapsed = (nowMillis - hintStartMs) / 1000.0;
        return evaluateHintAtElapsed(elapsed, guiWidth, guiHeight, hintTextWidthPx,
                simpleMode, hotbarRendered, survivalBars, hasApproachPrompt);
    }

    /**
     * Pure deterministic evaluator of the {@code TAB} hint pill animation at {@code elapsedSeconds}
     * (verbatim {@code DrivingConsoleHud.renderHint}: 3.0s macOS Dock multi-hop bounce + flash ->
     * 2.0s hold -> 0.35s quadratic ease-out fade &amp; 3.5px sink).
     */
    public static HintFrame evaluateHintAtElapsed(
            double elapsedSeconds,
            int guiWidth,
            int guiHeight,
            int hintTextWidthPx,
            boolean simpleMode,
            boolean hotbarRendered,
            boolean survivalBars,
            boolean hasApproachPrompt
    ) {
        if (!Double.isFinite(elapsedSeconds) || elapsedSeconds < 0.0 || elapsedSeconds >= HINT_TOTAL_SECONDS) {
            return HintFrame.HIDDEN;
        }

        float fadeAlpha = 1.0F;
        float fadeSinkY = 0.0F;
        if (elapsedSeconds >= HINT_HIDE_START_SECONDS) {
            float tFade = (float) MathClamp.clamp((elapsedSeconds - HINT_HIDE_START_SECONDS) / HINT_FADE_SECONDS, 0.0, 1.0);
            float easeOut = 1.0F - (1.0F - tFade) * (1.0F - tFade);
            fadeAlpha = 1.0F - easeOut;
            fadeSinkY = 3.5F * easeOut;
        }
        if (fadeAlpha <= HINT_MIN_VISIBLE_ALPHA) {
            return HintFrame.HIDDEN;
        }

        // 0.0s .. 3.0s: macOS Dock-style multi-hop bounce + smooth luminous flash.
        float bounceHeight = 0.0F;
        float scaleX = 1.0F;
        float scaleY = 1.0F;
        float flash = 0.0F;
        if (elapsedSeconds < HINT_ANIM_SECONDS) {
            double cycle = elapsedSeconds % 1.0;
            if (cycle < 0.56) {
                float p = (float) (cycle / 0.56);
                float arc = 4.0F * p * (1.0F - p);
                bounceHeight = 11.5F * arc;
                if (p < 0.12F) {
                    float sq = (float) Math.sin((p / 0.12F) * Math.PI);
                    scaleX = 1.0F + 0.04F * sq;
                    scaleY = 1.0F - 0.06F * sq;
                } else {
                    float st = (float) Math.sin(p * Math.PI);
                    scaleX = 1.0F - 0.02F * st;
                    scaleY = 1.0F + 0.03F * st;
                }
            } else if (cycle < 0.80) {
                float p = (float) ((cycle - 0.56) / 0.24);
                float arc = 4.0F * p * (1.0F - p);
                bounceHeight = 3.4F * arc;
                if (p < 0.22F) {
                    float sq = (float) Math.sin((p / 0.22F) * Math.PI);
                    scaleX = 1.0F + 0.03F * sq;
                    scaleY = 1.0F - 0.04F * sq;
                }
            }
            float rawFlash = (float) (0.5 - 0.5 * Math.cos(elapsedSeconds * Math.PI * 4.0));
            float flashEnvelope = elapsedSeconds < (HINT_ANIM_SECONDS - 0.25)
                    ? 1.0F
                    : (float) MathClamp.clamp((HINT_ANIM_SECONDS - elapsedSeconds) / 0.25, 0.0, 1.0);
            flash = rawFlash * flashEnvelope;
        }

        int width = Math.max(0, hintTextWidthPx) + HINT_HORIZONTAL_PADDING;
        float baseX = (guiWidth - width) * 0.5F;
        float bottomOffset = hintBottomOffset(simpleMode, hotbarRendered, survivalBars, hasApproachPrompt);
        float baseY = guiHeight - bottomOffset + fadeSinkY;
        float pivotX = baseX + width * 0.5F;
        float pivotY = baseY + HINT_HEIGHT;

        float heightFactor = MathClamp.clamp(bounceHeight / 11.5F, 0.0F, 1.0F);
        float shadowShrink = width * 0.07F * heightFactor;
        float shadowAlphaScale = fadeAlpha * (1.0F - 0.55F * heightFactor);
        int shadowTop = withAlphaScale(0x66000000, shadowAlphaScale);
        int shadowBot = withAlphaScale(0x28000000, shadowAlphaScale);

        boolean drawHalo = flash > 0.01F;
        int haloTop = drawHalo ? withAlphaScale(0xB862E2FF, fadeAlpha * flash) : 0;
        int haloBot = drawHalo ? withAlphaScale(0x9040C4F0, fadeAlpha * flash) : 0;

        int bgTop = withAlphaScale(lerpArgb(0xCC13202B, 0xE6224B60, flash), fadeAlpha);
        int bgBot = withAlphaScale(lerpArgb(0xD40A111A, 0xE6143040, flash), fadeAlpha);

        int borderTop = withAlphaScale(lerpArgb(0xB85B8790, 0xFFBDF7FF, flash), fadeAlpha);
        int borderBot = withAlphaScale(lerpArgb(0x90304B56, 0xEE5AD4F5, flash), fadeAlpha);

        int textColor = withAlphaScale(lerpArgb(0xFFE1E7E9, 0xFFFFFFFF, flash), fadeAlpha);
        boolean drawText = ((textColor >>> 24) & 0xFF) > 4;

        return new HintFrame(
                true,
                elapsedSeconds,
                width,
                HINT_HEIGHT,
                baseX,
                baseY,
                bottomOffset,
                pivotX,
                pivotY,
                bounceHeight,
                fadeSinkY,
                scaleX,
                scaleY,
                fadeAlpha,
                flash,
                shadowShrink,
                shadowTop,
                shadowBot,
                drawHalo,
                haloTop,
                haloBot,
                bgTop,
                bgBot,
                borderTop,
                borderBot,
                textColor,
                drawText);
    }

    // =========================================================================
    // 4. Shared Pure-Java Math & Color Helpers
    // =========================================================================

    /** Wraps an angle in degrees into {@code [-180, 180)} (verbatim {@code Mth.wrapDegrees}). */
    public static float wrapDegrees(float value) {
        if (!Float.isFinite(value)) {
            return 0.0F;
        }
        float f = value % 360.0F;
        if (f >= 180.0F) {
            f -= 360.0F;
        }
        if (f < -180.0F) {
            f += 360.0F;
        }
        return f == 0.0F ? 0.0F : f;
    }

    public static double lerp(double delta, double start, double end) {
        return start + delta * (end - start);
    }

    /** Linear ARGB channel interpolation (verbatim {@code DrivingConsoleHud.lerpArgb}). */
    public static int lerpArgb(int from, int to, float t) {
        float k = Float.isFinite(t) ? MathClamp.clamp(t, 0.0F, 1.0F) : 0.0F;
        int a = MathClamp.clamp(Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * k), 0, 255);
        int r = MathClamp.clamp(Math.round(((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * k), 0, 255);
        int g = MathClamp.clamp(Math.round(((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * k), 0, 255);
        int b = MathClamp.clamp(Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * k), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Scales only the alpha channel of an ARGB color (verbatim {@code DrivingConsoleHud.withAlphaScale}). */
    public static int withAlphaScale(int argb, float scale) {
        float s = Float.isFinite(scale) ? scale : 0.0F;
        int a = MathClamp.clamp(Math.round(((argb >>> 24) & 0xFF) * s), 0, 255);
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    /** Horizontal corner inset in sub-pixels for 4x supersampled rounded scanline drawing. */
    public static int roundedCornerInset(float rowCenter, int height, float radius) {
        if (radius <= 0.5F) {
            return 0;
        }
        float dy;
        if (rowCenter < radius) {
            dy = radius - rowCenter;
        } else if (rowCenter > height - radius) {
            dy = rowCenter - (height - radius);
        } else {
            return 0;
        }
        float dx = (float) Math.sqrt(Math.max(0.0F, radius * radius - dy * dy));
        return Math.max(0, Math.round(radius - dx));
    }
}
