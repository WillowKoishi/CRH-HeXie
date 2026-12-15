package willow.train.hexie.animation.bogey;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Pure-Java Z4 bogey animation and part-assembly emitter reproducing EVERY built-in HeXie bogey
 * (CW2, PK209P / No-Motor / Backward, SW160, SW220K / Backward, DT206, SKTB200, CRH1A Motor/Trailer,
 * DF11G / Backward, SS7D Front, QJ / Backward) verbatim from original {@code SimpleBogeyRenderer},
 * {@code HXStandardBogeyRenderer}, {@code PK209PBogeyRenderers}, {@code SW160BogeyRenderers},
 * {@code SW220KBogeyRenderers}, {@code CRHTwoAxleBogeyRenderers}, {@code DF11GBogeyRenderer},
 * {@code SS7DBogeyRenderer}, {@code SS7DTractionLink}, {@code BogeySuspensionModels}, and {@code QJRunningGear}.
 *
 * <p>Uses authentic authored {@code hexie:block/bogey/...} partial models exclusively — ZERO placeholder geometry.
 * Reversed bogeys use native API-6 Channel A mirror transforms ({@link RenderPose#mirrorZ()}) with GPU cofactor normals.
 */
public final class BogeyRenderEmitter {
    /** Exact rail height increase from original {@code TrackMaterialInit.RAIL_HEIGHT_INCREASE} via {@link BogeyTuning}. */
    public static final double RAIL_HEIGHT_INCREASE = BogeyTuning.RAIL_HEIGHT_INCREASE;
    private static final Mat4 LIFT = Mat4.translation(0.0, RAIL_HEIGHT_INCREASE, 0.0);
    private static final Mat4 REVERSED_LIFT = Mat4.scale(1.0, 1.0, -1.0).mul(LIFT);
    /** Exact base Y offset of bogey model origin relative to bogey block center ({@code -1.5 - 1/128}). */
    public static final double WORLD_BOGEY_MODEL_Y = -1.5 - 1.0 / 128.0;

    // Authored partial model locations matching PartialModelInit.java verbatim
    public static final String HX_STANDARD_FRAME = "hexie:block/bogey/hx_standard/bogey_cw2_temple";
    public static final String HX_STANDARD_WHEEL = "hexie:block/bogey/hx_standard/cw2_wheel";

    public static final String PK209P_MAIN = "hexie:block/bogey/pk209p/pk209p_main";
    public static final String PK209P_WHEEL = "hexie:block/bogey/pk209p/pk209p_wheel";
    public static final String PK209P_WHEEL2 = "hexie:block/bogey/pk209p/pk209p_wheel2";
    public static final String PK209P_MOTORWHEEL = "hexie:block/bogey/pk209p/pk209_motorwheel";
    public static final String PK209P_NO_MOTOR = "hexie:block/bogey/pk209p/pk209_nomotor";

    public static final String SW160_FRAME = "hexie:block/bogey/sw160/sw160_frame";
    public static final String SW160_WHEEL = "hexie:block/bogey/sw160/sw160_wheel";

    public static final String SW220K_FRAME = "hexie:block/bogey/sw220k/sw220k";

    public static final String DT206_FRAME = "hexie:block/bogey/dt206/frame";
    public static final String DT206_WHEEL = "hexie:block/bogey/dt206/wheel";
    public static final String SKTB200_FRAME = "hexie:block/bogey/sktb200/frame";
    public static final String SKTB200_WHEEL = "hexie:block/bogey/sktb200/wheel";

    public static final String CRH1A_MOTOR_FRAME = "hexie:block/bogey/crh1a_motor/frame";
    public static final String CRH1A_MOTOR_WHEEL = "hexie:block/bogey/crh1a_motor/wheel";
    public static final String CRH1A_TRAILER_FRAME = "hexie:block/bogey/crh1a_trailer/frame";
    public static final String CRH1A_TRAILER_WHEEL = "hexie:block/bogey/crh1a_trailer/wheel";

    public static final String DF11G_FRAME = "hexie:block/bogey/df11g/df11g_bogey_temple";
    public static final String DF11G_WHEEL = "hexie:block/bogey/df11g/df11g_wheel";

    public static final String SS7D_FRONT_FRAME = "hexie:block/bogey/ss7d_front/frame";
    public static final String SS7D_FRONT_WHEEL_FRONT = "hexie:block/bogey/ss7d_front/wheel_front";
    public static final String SS7D_FRONT_WHEEL_REAR = "hexie:block/bogey/ss7d_front/wheel_rear";
    public static final String SS7D_FRONT_TRACTION_LEFT = "hexie:block/bogey/ss7d_front/traction_left";
    public static final String SS7D_FRONT_TRACTION_RIGHT = "hexie:block/bogey/ss7d_front/traction_right";

    private static final double SS7D_AXLE_HEIGHT = 0.3426 + 9.5 / 16.0;
    private static final double SS7D_FRAME_OFFSET = SS7D_AXLE_HEIGHT - 15.0 / 16.0;
    private static final double SS7D_AXLE_HALF_SPACING = 23.05 / 16.0;

    private static final Map<String, String> QJ_PART_MODELS = Map.ofEntries(
            Map.entry("frame", "hexie:block/bogey/qj/qj_bogey_frame"),
            Map.entry("main_drive_wheel", "hexie:block/bogey/qj/main_drive_wheel"),
            Map.entry("drive_wheel_2", "hexie:block/bogey/qj/drive_wheel_2_4"),
            Map.entry("drive_wheel_4", "hexie:block/bogey/qj/drive_wheel_2_4"),
            Map.entry("drive_wheel_1", "hexie:block/bogey/qj/drive_wheel_1_5"),
            Map.entry("drive_wheel_5", "hexie:block/bogey/qj/drive_wheel_1_5"),
            Map.entry("crank", "hexie:block/bogey/qj/crank"),
            Map.entry("crank_otherside", "hexie:block/bogey/qj/crank_otherside"),
            Map.entry("expansion_link", "hexie:block/bogey/qj/expansion_link"),
            Map.entry("expansion_link_otherside", "hexie:block/bogey/qj/expansion_link_otherside"),
            Map.entry("connecting_rod", "hexie:block/bogey/qj/connecting_rod"),
            Map.entry("connecting_rod_otherside", "hexie:block/bogey/qj/connecting_rod_otherside"),
            Map.entry("eccentric_rod", "hexie:block/bogey/qj/eccentric_rod"),
            Map.entry("eccentric_rod_otherside", "hexie:block/bogey/qj/eccentric_rod_otherside"),
            Map.entry("crosshead", "hexie:block/bogey/qj/crosshead"),
            Map.entry("crosshead_otherside", "hexie:block/bogey/qj/crosshead_otherside"),
            Map.entry("anchor_link", "hexie:block/bogey/qj/anchor_link"),
            Map.entry("anchor_link_otherside", "hexie:block/bogey/qj/anchor_link_otherside"),
            Map.entry("combination_lever", "hexie:block/bogey/qj/combination_lever"),
            Map.entry("combination_lever_otherside", "hexie:block/bogey/qj/combination_lever_otherside"),
            Map.entry("steam_valve", "hexie:block/bogey/qj/steam_valve"),
            Map.entry("steam_valve_otherside", "hexie:block/bogey/qj/steam_valve_otherside"),
            Map.entry("radius_rod", "hexie:block/bogey/qj/radius_rod"),
            Map.entry("radius_rod_otherside", "hexie:block/bogey/qj/radius_rod_otherside"),
            Map.entry("oil_press", "hexie:block/bogey/qj/oil_press"),
            Map.entry("oil_press_otherside", "hexie:block/bogey/qj/oil_press_otherside"),
            Map.entry("oil_press_rod", "hexie:block/bogey/qj/oil_press_rod"),
            Map.entry("oil_press_rod_otherside", "hexie:block/bogey/qj/oil_press_rod_otherside"),
            Map.entry("reversing", "hexie:block/bogey/qj/reversing"),
            Map.entry("reversing_boom", "hexie:block/bogey/qj/reversing_boom"),
            Map.entry("reversing_boom_otherside", "hexie:block/bogey/qj/reversing_boom_otherside")
    );

    private static final List<String> ALL_REQUIRED_MODELS;
    static {
        Set<String> all = new LinkedHashSet<>();
        all.add(HX_STANDARD_FRAME);
        all.add(HX_STANDARD_WHEEL);
        all.add(PK209P_MAIN);
        all.add(PK209P_WHEEL);
        all.add(PK209P_WHEEL2);
        all.add(PK209P_MOTORWHEEL);
        all.add(PK209P_NO_MOTOR);
        all.add(SW160_FRAME);
        all.add(SW160_WHEEL);
        all.add(SW220K_FRAME);
        all.add(DT206_FRAME);
        all.add(DT206_WHEEL);
        all.add(SKTB200_FRAME);
        all.add(SKTB200_WHEEL);
        all.add(CRH1A_MOTOR_FRAME);
        all.add(CRH1A_MOTOR_WHEEL);
        all.add(CRH1A_TRAILER_FRAME);
        all.add(CRH1A_TRAILER_WHEEL);
        all.add(DF11G_FRAME);
        all.add(DF11G_WHEEL);
        all.add(SS7D_FRONT_FRAME);
        all.add(SS7D_FRONT_WHEEL_FRONT);
        all.add(SS7D_FRONT_WHEEL_REAR);
        all.add(SS7D_FRONT_TRACTION_LEFT);
        all.add(SS7D_FRONT_TRACTION_RIGHT);
        all.addAll(QJ_PART_MODELS.values());
        for (BogeySuspensionCatalog.SuspensionModel sm : BogeySuspensionCatalog.all().values()) {
            for (BogeySuspensionCatalog.PartSpec ps : sm.parts()) {
                all.add(ps.geometryId());
            }
        }
        ALL_REQUIRED_MODELS = List.copyOf(all);
    }

    /** Addon bogey animation extension hook (API-5). */
    @FunctionalInterface
    public interface BogeyAnimator {
        void emit(List<ModelPartRef> out, double wheelAngleDeg, boolean reversed,
                  Mat4 bodyInBogey, boolean inConsist, double signedSpeedBpt, double maxSpeedBpt,
                  boolean isSouthOrEast);
    }

    /** Pure-Java top/bolster &amp; EMU floor placement verbatim from {@code BogeyTopModel}. */
    public record BogeyTopPlacement(
            boolean hasSeparateFloor,
            boolean showFloor,
            Vec bolsterOffset,
            Vec floorOffset,
            boolean mirrorAlongAxis
    ) {}

    private static final ConcurrentHashMap<String, BogeyAnimator> CUSTOM_ANIMATORS =
            new ConcurrentHashMap<>();

    public static void registerCustomAnimator(String bogeyIdOrPath, BogeyAnimator animator) {
        if (bogeyIdOrPath != null && animator != null) {
            CUSTOM_ANIMATORS.put(normalizeKey(bogeyIdOrPath), animator);
        }
    }

    /**
     * Converts train speed in m/s to QJ running-gear signed speed in blocks/tick ({@code speedBpt}),
     * flipping sign when the carriage is reversed in consist topology ({@code D3-13}).
     * Matches original {@code SnapshotBogeyAnimation}: {@code (speedMps / 20.0) * (carReversed ? -1.0 : 1.0)}.
     */
    public static double signedSpeedBpt(double speedMps, boolean carReversed) {
        double safeSpeed = Double.isFinite(speedMps) ? speedMps : 0.0;
        return (safeSpeed / 20.0) * (carReversed ? -1.0 : 1.0);
    }

    /**
     * Converts train speed in m/s to QJ running-gear signed speed in blocks/tick ({@code speedBpt})
     * using an explicit {@code modelDirection} polarity ({@code -1.0} if negative, else {@code +1.0}).
     */
    public static double signedSpeedBpt(double speedMps, double modelDirection) {
        double safeSpeed = Double.isFinite(speedMps) ? speedMps : 0.0;
        double dir = Double.isFinite(modelDirection) && modelDirection < 0.0 ? -1.0 : 1.0;
        return (safeSpeed / 20.0) * dir;
    }

    /** Computes exact {@code BogeyTopModel} bolster &amp; floor offsets from typed Z0 {@link BogeyCellData}. */
    public static BogeyTopPlacement computeTopPlacement(
            BogeyCellData data, boolean xAxis, boolean carriageView) {
        Objects.requireNonNull(data, "data");
        return computeTopPlacement(
                data.bogeyTypeId(),
                data.floorHeight(),
                data.longitudinal(),
                data.headMounted(),
                xAxis,
                carriageView,
                data.reversed());
    }

    /** Computes exact {@code BogeyTopModel} bolster &amp; floor offsets in block-local coordinates. */
    public static BogeyTopPlacement computeTopPlacement(
            String bogeyIdOrPath, int floorHeight, int longitudinalTicks,
            boolean headMounted, boolean xAxis, boolean carriageView, boolean reversed) {
        String key = normalizeKey(bogeyIdOrPath);
        boolean separateFloor = key.equals("dt206") || key.equals("sktb200")
                || key.equals("crh1a_motor") || key.equals("crh1a_trailer")
                || CUSTOM_ANIMATORS.containsKey(key);
        double restY = separateFloor ? 0.0 : RAIL_HEIGHT_INCREASE;
        int safeHeight = BogeyTuning.validHeight(floorHeight) ? floorHeight : BogeyTuning.defaultFloorHeightFor(bogeyIdOrPath);
        int safeLongitudinal = BogeyTuning.validLongitudinal(longitudinalTicks) ? longitudinalTicks : 0;
        Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, safeLongitudinal);
        double heightOffset = BogeyTuning.heightOffset(safeHeight);
        // Floor stays fixed at the host block cell (0,0,0) in BOTH building and running views;
        // the bogey and bolster beneath it shift vertically by -heightOffset to match the set floor height.
        double by = restY - heightOffset;
        Vec floorOff = new Vec(0.0, 0.0, 0.0);
        return new BogeyTopPlacement(separateFloor, separateFloor && !headMounted,
                new Vec(disp.x(), by, disp.z()), floorOff, reversed);
    }

    private BogeyRenderEmitter() {}

    /** Model origin relative to the floor cell, shared by static rendering and tool picking. */
    public static Vec modelOrigin(BogeyCellData data, boolean xAxis) {
        Point3 shift = BogeyTuning.longitudinalDisplacement(xAxis, data.longitudinal());
        return new Vec(0.5 + shift.x(), 0.5 + WORLD_BOGEY_MODEL_Y - data.floorHeightOffset(), 0.5 + shift.z());
    }

    /** Every standalone bogey partial model path that platform model baking must register. */
    public static List<String> allRequiredModelPaths() {
        return ALL_REQUIRED_MODELS;
    }

    /**
     * Emits all authored multi-part {@link ModelPartRef}s for one bogey in bogey-local coordinates
     * (identical across static world blocks, moving trains, and the 3D Bogey Selection viewport).
     *
     * @param bogeyIdOrPath   bogey ID (e.g. {@code "hexie:cw2"}, {@code "pk209p"}, {@code "hexie:dt206"})
     * @param wheelAngleDeg   wheel rotation angle in degrees
     * @param reversed        true when bogey is mirrored along Z ({@code HexieBogeyReversed})
     * @param bodyInBogey     carriage-body transform expressed in bogey-local coordinates (use {@link Mat4#IDENTITY} when static)
     * @param inConsist       true when running in an assembled consist; false for static world / GUI preview
     * @param signedSpeedBpt  signed train speed in blocks/tick, signed by {@code carReversed} / {@code modelDirection}
     *                        (use {@link #signedSpeedBpt(double, boolean)}; drives QJ steam cutoff valve gear)
     * @param maxSpeedBpt     reference max speed in blocks/tick for QJ valve gear (typically {@link QjRunningGearKinematics#MAX_SPEED_BPT} = {@code 1.4})
     * @param speedTracker    optional lazy speed tracker for QJ steam valve gear
     * @param isSouthOrEast   true for static world south/east orientation parity on directional bogeys (PK209P / DF11G / QJ);
     *                        rotates statically placed directional bogeys cleanly by 180 degrees around Y without mirroring handedness
     */
    public static List<ModelPartRef> emitParts(
            String bogeyIdOrPath,
            double wheelAngleDeg,
            boolean reversed,
            Mat4 bodyInBogey,
            boolean inConsist,
            double signedSpeedBpt,
            double maxSpeedBpt,
            QjRunningGearKinematics.SpeedTracker speedTracker,
            boolean isSouthOrEast) {

        String key = normalizeKey(bogeyIdOrPath);
        double effectiveWheelAngle = reversed ? -wheelAngleDeg : wheelAngleDeg;
        Mat4 bodyMat = bodyInBogey != null ? bodyInBogey : Mat4.IDENTITY;
        List<ModelPartRef> out = new ArrayList<>(16);

        BogeyAnimator custom = CUSTOM_ANIMATORS.get(key);
        if (custom != null) {
            custom.emit(out, effectiveWheelAngle, reversed, bodyMat, inConsist, signedSpeedBpt, maxSpeedBpt, isSouthOrEast);
            return out;
        }

        switch (key) {
            case "pk209p" -> emitPk209p(out, effectiveWheelAngle, reversed, bodyMat, inConsist, isSouthOrEast, false);
            case "pk209p_backward" -> emitPk209p(out, effectiveWheelAngle, reversed, bodyMat, inConsist, isSouthOrEast, true);
            case "pk209p_no_motor" -> {
                addPart(out, PK209P_NO_MOTOR, Mat4.translation(0, 0.91, 0), reversed);
                emitSuspension(out, BogeySuspensionCatalog.PK209P, bodyMat, reversed, 0.0);
                addWheelPart(out, PK209P_WHEEL2, 0.0, 0.8, -1.2, Math.toRadians(effectiveWheelAngle), false, reversed);
                addWheelPart(out, PK209P_WHEEL2, 0.0, 0.8, 1.2, Math.toRadians(effectiveWheelAngle), false, reversed);
            }
            case "sw160" -> {
                addPart(out, SW160_FRAME, Mat4.translation(0, 0.264, 0), reversed);
                emitSuspension(out, BogeySuspensionCatalog.SW160, bodyMat, reversed, 0.0);
                addWheelPart(out, SW160_WHEEL, 0.0, 0.805, -1.28, Math.toRadians(effectiveWheelAngle), false, reversed);
                addWheelPart(out, SW160_WHEEL, 0.0, 0.805, 1.28, Math.toRadians(effectiveWheelAngle), false, reversed);
            }
            case "sw220k", "sw220k_backward" -> {
                addPart(out, SW220K_FRAME, Mat4.translation(0, 0.635, 0), reversed);
                emitSuspension(out, BogeySuspensionCatalog.SW220K, bodyMat, reversed, 0.0);
                addWheelPart(out, PK209P_WHEEL2, 0.0, 0.805, -1.25, Math.toRadians(effectiveWheelAngle), false, reversed);
                addWheelPart(out, PK209P_WHEEL2, 0.0, 0.805, 1.25, Math.toRadians(effectiveWheelAngle), false, reversed);
            }
            case "dt206" -> emitCrhTwoAxle(out, DT206_FRAME, DT206_WHEEL, 0.7726, 5.0 / 16.0, 1.25,
                    BogeySuspensionCatalog.DT206, effectiveWheelAngle, reversed, bodyMat);
            case "sktb200" -> emitCrhTwoAxle(out, SKTB200_FRAME, SKTB200_WHEEL, 0.7726, 5.0 / 16.0, 1.25,
                    BogeySuspensionCatalog.SKTB200, effectiveWheelAngle, reversed, bodyMat);
            case "crh1a_motor" -> emitCrhTwoAxle(out, CRH1A_MOTOR_FRAME, CRH1A_MOTOR_WHEEL, 0.8006, 0.0, 1.35,
                    BogeySuspensionCatalog.CRH1A_MOTOR, effectiveWheelAngle, reversed, bodyMat);
            case "crh1a_trailer" -> emitCrhTwoAxle(out, CRH1A_TRAILER_FRAME, CRH1A_TRAILER_WHEEL, 0.8006, 0.0, 1.35,
                    BogeySuspensionCatalog.CRH1A_TRAILER, effectiveWheelAngle, reversed, bodyMat);
            case "df11g" -> emitDf11g(out, effectiveWheelAngle, reversed, bodyMat, inConsist, isSouthOrEast, false);
            case "df11g_backward" -> emitDf11g(out, effectiveWheelAngle, reversed, bodyMat, inConsist, isSouthOrEast, true);
            case "ss7d_front" -> emitSs7dFront(out, effectiveWheelAngle, reversed, bodyMat);
            case "qj" -> emitQj(out, wheelAngleDeg, reversed, false, inConsist, signedSpeedBpt, maxSpeedBpt, speedTracker, isSouthOrEast);
            case "qj_backward" -> emitQj(out, wheelAngleDeg, reversed, true, inConsist, signedSpeedBpt, maxSpeedBpt, speedTracker, isSouthOrEast);
            default -> {
                // CW2 / hx_standard_bogey
                addPart(out, HX_STANDARD_FRAME, Mat4.IDENTITY, reversed);
                emitSuspension(out, BogeySuspensionCatalog.CW2, bodyMat, reversed, 0.0);
                addWheelPart(out, HX_STANDARD_WHEEL, 0.0, 0.805, -1.2, Math.toRadians(effectiveWheelAngle), false, reversed);
                addWheelPart(out, HX_STANDARD_WHEEL, 0.0, 0.805, 1.2, Math.toRadians(effectiveWheelAngle), false, reversed);
            }
        }
        return out;
    }

    private static void emitPk209p(List<ModelPartRef> out, double wheelAngle, boolean reversed,
                                   Mat4 bodyMat, boolean inConsist, boolean isSouthOrEast, boolean backward) {
        boolean flip = backward ? (!isSouthOrEast || inConsist) : (isSouthOrEast && !inConsist);
        double suspYaw = flip ? 180.0 : 0.0;

        if (flip) {
            addPart(out, PK209P_MAIN, Mat4.rotationY(Math.PI).mul(Mat4.translation(0, 0.91, 0)), reversed);
            emitSuspension(out, BogeySuspensionCatalog.PK209P, bodyMat, reversed, suspYaw);
            addWheelPart(out, PK209P_WHEEL, 0.0, 0.8, -1.2, Math.toRadians(-wheelAngle), true, reversed);
            addWheelPart(out, PK209P_WHEEL2, 0.0, 0.8, 1.2, Math.toRadians(-wheelAngle), true, reversed);
            addWheelPart(out, PK209P_MOTORWHEEL, -1.117, 0.82, -2.165, Math.toRadians(-wheelAngle * 3.256), true, reversed);
        } else {
            addPart(out, PK209P_MAIN, Mat4.translation(0, 0.91, 0), reversed);
            emitSuspension(out, BogeySuspensionCatalog.PK209P, bodyMat, reversed, suspYaw);
            addWheelPart(out, PK209P_WHEEL, 0.0, 0.8, 1.2, Math.toRadians(wheelAngle), false, reversed);
            addWheelPart(out, PK209P_WHEEL2, 0.0, 0.8, -1.2, Math.toRadians(wheelAngle), false, reversed);
            addWheelPart(out, PK209P_MOTORWHEEL, 1.117, 0.82, 2.165, Math.toRadians(wheelAngle * 3.256), false, reversed);
        }
    }

    private static void emitCrhTwoAxle(List<ModelPartRef> out, String frameModel, String wheelModel,
                                       double axleHeight, double frameOffset, double axleHalfSpacing,
                                       BogeySuspensionCatalog.SuspensionModel suspension,
                                       double wheelAngle, boolean reversed, Mat4 bodyMat) {
        addPart(out, frameModel, Mat4.translation(0, axleHeight + frameOffset, 0), reversed);
        emitSuspension(out, suspension, bodyMat, reversed, 0.0);
        double rad = Math.toRadians(wheelAngle);
        addWheelPart(out, wheelModel, 0.0, axleHeight, -axleHalfSpacing, rad, false, reversed);
        addWheelPart(out, wheelModel, 0.0, axleHeight, axleHalfSpacing, rad, false, reversed);
    }

    private static void emitDf11g(List<ModelPartRef> out, double wheelAngle, boolean reversed,
                                  Mat4 bodyMat, boolean inConsist, boolean isSouthOrEast, boolean backward) {
        double effAngle = backward ? -wheelAngle : wheelAngle;
        boolean flipFrame = backward ? (!isSouthOrEast || inConsist) : (isSouthOrEast && !inConsist);
        double wAngle = (backward && flipFrame) ? -effAngle : effAngle;

        Mat4 frameMat = flipFrame
                ? Mat4.rotationY(Math.PI).mul(Mat4.translation(0, 0.375, 0))
                : Mat4.translation(0, 0.375, 0);
        addPart(out, DF11G_FRAME, frameMat, reversed);
        emitSuspension(out, BogeySuspensionCatalog.DF11G, bodyMat, reversed, 0.0);
        double rad = Math.toRadians(wAngle);
        addWheelPart(out, DF11G_WHEEL, 0.0, 0.88, -2.0, rad, false, reversed);
        addWheelPart(out, DF11G_WHEEL, 0.0, 0.88, 0.0, rad, false, reversed);
        addWheelPart(out, DF11G_WHEEL, 0.0, 0.88, 2.0, rad, false, reversed);
    }

    private static void emitSs7dFront(List<ModelPartRef> out, double wheelAngle, boolean reversed, Mat4 bodyMat) {
        addPart(out, SS7D_FRONT_FRAME, Mat4.translation(0, SS7D_FRAME_OFFSET, 0), reversed);
        Mat4 bodyInFrame = BogeyLinkMath.inModelSpace(bodyMat, reversed, SS7D_FRAME_OFFSET);
        addPart(out, SS7D_FRONT_TRACTION_LEFT,
                Mat4.translation(0, SS7D_FRAME_OFFSET, 0).mul(BogeyLinkMath.ss7dTractionLinkTransform(bodyInFrame, true)), reversed);
        addPart(out, SS7D_FRONT_TRACTION_RIGHT,
                Mat4.translation(0, SS7D_FRAME_OFFSET, 0).mul(BogeyLinkMath.ss7dTractionLinkTransform(bodyInFrame, false)), reversed);
        double rad = Math.toRadians(wheelAngle);
        addWheelPart(out, SS7D_FRONT_WHEEL_FRONT, 0.0, SS7D_AXLE_HEIGHT, -SS7D_AXLE_HALF_SPACING, rad, false, reversed);
        addWheelPart(out, SS7D_FRONT_WHEEL_REAR, 0.0, SS7D_AXLE_HEIGHT, SS7D_AXLE_HALF_SPACING, rad, false, reversed);
    }

    /**
     * Emits all 31 QJ 2-10-2 running-gear and Walschaerts valve-gear parts with exact {@code QJRunningGear}
     * station orientation ({@code D3-19}: {@code (!inConsist && isSouthOrEast) ^ backward} proper 180-degree Y rotation)
     * and carriage-direction-signed {@code signedSpeedBpt} cutoff kinematics ({@code D3-13}).
     */
    public static void emitQj(List<ModelPartRef> out, double wheelAngleDeg, boolean reversed, boolean backward,
                              boolean inConsist, double signedSpeedBpt, double maxSpeedBpt,
                              QjRunningGearKinematics.SpeedTracker tracker, boolean isSouthOrEast) {
        Objects.requireNonNull(out, "out");
        double effectiveWheelAngle = reversed ? -wheelAngleDeg : wheelAngleDeg;
        QjRunningGearKinematics.GearPose gear = QjRunningGearKinematics.evaluate(
                effectiveWheelAngle, backward, inConsist, signedSpeedBpt, maxSpeedBpt, tracker, isSouthOrEast);
        for (Map.Entry<String, Mat4> entry : gear.partTransforms().entrySet()) {
            String model = QJ_PART_MODELS.get(entry.getKey());
            if (model != null) {
                addPart(out, model, entry.getValue(), reversed);
            }
        }
    }

    private static void emitSuspension(List<ModelPartRef> out, BogeySuspensionCatalog.SuspensionModel model,
                                       Mat4 bodyInBogey, boolean reversed, double modelYawDeg) {
        if (model == null) return;
        for (BogeySuspensionCatalog.EvaluatedPart part : model.evaluate(bodyInBogey, reversed, modelYawDeg)) {
            addPart(out, part.geometryId(), part.localTransform(), reversed);
        }
    }

    private static final willow.train.hexie.base.math.Quat ROT_Y_PI =
            willow.train.hexie.base.math.Quat.rotationY(Math.PI);

    /**
     * Direct zero-SVD wheel pose constructor matching {@link #addPart} exactly:
     * {@code S_z * T(x, y + lift, z) * R_y(flip) * R_x(angle) == T(x, y + lift, -z) * R_y(flip) * R_x(-angle) * S_z}.
     */
    private static ModelPartRef buildWheelPart(String geometryId, double x, double y, double z,
                                               double angleRad, boolean flipY, boolean reversed) {
        double effRad = reversed ? -angleRad : angleRad;
        willow.train.hexie.base.math.Quat rx = willow.train.hexie.base.math.Quat.rotationX(effRad);
        willow.train.hexie.base.math.Quat q = flipY ? ROT_Y_PI.mul(rx) : rx;
        willow.train.hexie.base.spatial.model.Vec t = new willow.train.hexie.base.spatial.model.Vec(
                x, y + RAIL_HEIGHT_INCREASE, reversed ? -z : z);
        RenderPose pose = reversed ? RenderPose.mirrored(t, q, false, false, true) : RenderPose.rigid(t, q);
        return new ModelPartRef(geometryId, "cutout", pose, InstanceParams.DEFAULT);
    }

    private static void addWheelPart(List<ModelPartRef> out, String geometryId, double x, double y, double z,
                                     double angleRad, boolean flipY, boolean reversed) {
        out.add(buildWheelPart(geometryId, x, y, z, angleRad, flipY, reversed));
    }

    /**
     * Returns the number of trailing spinning wheelset parts emitted by {@link #emitParts} for the given bogey,
     * or {@code 0} for bogeys whose parts are all animated / custom-emitted (e.g. QJ steam running gear or
     * registered custom animators). The leading parts include articulated suspension links
     * and must retain their own poses even during fast wheel rotation.
     */
    public static int trailingWheelPartCount(String bogeyIdOrPath) {
        String key = normalizeKey(bogeyIdOrPath);
        if (CUSTOM_ANIMATORS.containsKey(key) || "qj".equals(key) || "qj_backward".equals(key)) {
            return 0;
        }
        return switch (key) {
            case "pk209p", "pk209p_backward", "df11g", "df11g_backward" -> 3;
            default -> 2;
        };
    }

    /**
     * Fast-path in-place update of ONLY the trailing spinning wheel parts when {@code bodyInBogey}
     * has not changed, skipping suspension evaluation and Mat4/SVD decomposition.
     *
     * @return number of trailing wheel parts updated, or {@code -1} if full {@link #emitParts} is required
     */
    public static int updateWheelPartsInPlace(
            String bogeyIdOrPath,
            List<ModelPartRef> existingParts,
            double wheelAngleDeg,
            boolean reversed,
            boolean inConsist,
            boolean isSouthOrEast) {
        if (existingParts == null || existingParts.isEmpty()) return -1;
        String key = normalizeKey(bogeyIdOrPath);
        if (CUSTOM_ANIMATORS.containsKey(key) || "qj".equals(key) || "qj_backward".equals(key)) {
            return -1;
        }
        double effectiveWheelAngle = reversed ? -wheelAngleDeg : wheelAngleDeg;
        int n = existingParts.size();
        switch (key) {
            case "pk209p", "pk209p_backward" -> {
                if (n < 3) return -1;
                boolean backward = "pk209p_backward".equals(key);
                boolean flip = backward ? (!isSouthOrEast || inConsist) : (isSouthOrEast && !inConsist);
                if (flip) {
                    existingParts.set(n - 3, buildWheelPart(PK209P_WHEEL, 0.0, 0.8, -1.2, Math.toRadians(-effectiveWheelAngle), true, reversed));
                    existingParts.set(n - 2, buildWheelPart(PK209P_WHEEL2, 0.0, 0.8, 1.2, Math.toRadians(-effectiveWheelAngle), true, reversed));
                    existingParts.set(n - 1, buildWheelPart(PK209P_MOTORWHEEL, -1.117, 0.82, -2.165, Math.toRadians(-effectiveWheelAngle * 3.256), true, reversed));
                } else {
                    existingParts.set(n - 3, buildWheelPart(PK209P_WHEEL, 0.0, 0.8, 1.2, Math.toRadians(effectiveWheelAngle), false, reversed));
                    existingParts.set(n - 2, buildWheelPart(PK209P_WHEEL2, 0.0, 0.8, -1.2, Math.toRadians(effectiveWheelAngle), false, reversed));
                    existingParts.set(n - 1, buildWheelPart(PK209P_MOTORWHEEL, 1.117, 0.82, 2.165, Math.toRadians(effectiveWheelAngle * 3.256), false, reversed));
                }
                return 3;
            }
            case "pk209p_no_motor" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(PK209P_WHEEL2, 0.0, 0.8, -1.2, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(PK209P_WHEEL2, 0.0, 0.8, 1.2, rad, false, reversed));
                return 2;
            }
            case "sw160" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(SW160_WHEEL, 0.0, 0.805, -1.28, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(SW160_WHEEL, 0.0, 0.805, 1.28, rad, false, reversed));
                return 2;
            }
            case "sw220k", "sw220k_backward" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(PK209P_WHEEL2, 0.0, 0.805, -1.25, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(PK209P_WHEEL2, 0.0, 0.805, 1.25, rad, false, reversed));
                return 2;
            }
            case "dt206" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(DT206_WHEEL, 0.0, 0.7726, -1.25, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(DT206_WHEEL, 0.0, 0.7726, 1.25, rad, false, reversed));
                return 2;
            }
            case "sktb200" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(SKTB200_WHEEL, 0.0, 0.7726, -1.25, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(SKTB200_WHEEL, 0.0, 0.7726, 1.25, rad, false, reversed));
                return 2;
            }
            case "crh1a_motor" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(CRH1A_MOTOR_WHEEL, 0.0, 0.8006, -1.35, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(CRH1A_MOTOR_WHEEL, 0.0, 0.8006, 1.35, rad, false, reversed));
                return 2;
            }
            case "crh1a_trailer" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(CRH1A_TRAILER_WHEEL, 0.0, 0.8006, -1.35, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(CRH1A_TRAILER_WHEEL, 0.0, 0.8006, 1.35, rad, false, reversed));
                return 2;
            }
            case "df11g", "df11g_backward" -> {
                if (n < 3) return -1;
                boolean backward = "df11g_backward".equals(key);
                double effAngle = backward ? -effectiveWheelAngle : effectiveWheelAngle;
                boolean flipFrame = backward ? (!isSouthOrEast || inConsist) : (isSouthOrEast && !inConsist);
                double rad = Math.toRadians((backward && flipFrame) ? -effAngle : effAngle);
                existingParts.set(n - 3, buildWheelPart(DF11G_WHEEL, 0.0, 0.88, -2.0, rad, false, reversed));
                existingParts.set(n - 2, buildWheelPart(DF11G_WHEEL, 0.0, 0.88, 0.0, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(DF11G_WHEEL, 0.0, 0.88, 2.0, rad, false, reversed));
                return 3;
            }
            case "ss7d_front" -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(SS7D_FRONT_WHEEL_FRONT, 0.0, SS7D_AXLE_HEIGHT, -SS7D_AXLE_HALF_SPACING, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(SS7D_FRONT_WHEEL_REAR, 0.0, SS7D_AXLE_HEIGHT, SS7D_AXLE_HALF_SPACING, rad, false, reversed));
                return 2;
            }
            default -> {
                if (n < 2) return -1;
                double rad = Math.toRadians(effectiveWheelAngle);
                existingParts.set(n - 2, buildWheelPart(HX_STANDARD_WHEEL, 0.0, 0.805, -1.2, rad, false, reversed));
                existingParts.set(n - 1, buildWheelPart(HX_STANDARD_WHEEL, 0.0, 0.805, 1.2, rad, false, reversed));
                return 2;
            }
        }
    }

    /**
     * Applies the exact {@code SimpleBogeyRenderer} rail-height lift ({@link #RAIL_HEIGHT_INCREASE})
     * and native Z-mirror ({@code S_z * raised} when reversed) over un-mirrored meshes so GPU
     * winding flip and cofactor normals match {@code SimpleBogeyRenderer} + {@code BogeyMirror} identically.
     */
    private static void addPart(List<ModelPartRef> out, String geometryId, Mat4 localTransform, boolean reversed) {
        Mat4 effective = (reversed ? REVERSED_LIFT : LIFT).mul(localTransform);
        out.add(new ModelPartRef(geometryId, "cutout", RenderPose.ofAffine(effective), InstanceParams.DEFAULT));
    }

    public static String normalizeKey(String bogeyIdOrPath) {
        if (bogeyIdOrPath == null || bogeyIdOrPath.isBlank()) return "cw2";
        String s = bogeyIdOrPath.trim().toLowerCase(Locale.ROOT);
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(colon + 1);
        if (s.endsWith("_bogey")) s = s.substring(0, s.length() - "_bogey".length());
        return switch (s) {
            case "hx_standard", "hxstandardbogey", "standard" -> "cw2";
            case "crhbogey", "crh" -> "dt206";
            case "df11gbogey", "loco" -> "df11g";
            case "steambogey" -> "qj";
            default -> s;
        };
    }
}
