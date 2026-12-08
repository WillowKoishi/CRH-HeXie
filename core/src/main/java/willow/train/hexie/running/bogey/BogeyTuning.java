package willow.train.hexie.running.bogey;

import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java Harmony Wrench bogey parameter descriptors (floor height, longitudinal offset, reversal).
 * Preserves exact {@code BogeyFloorData} and {@code HeadBogey} ranges, units, default head-bogey offset,
 * and the exact {@code 0.4074} original floor offset, delegating canonical math to {@link BogeyCellData}.
 */
public final class BogeyTuning {
    public static final double RAIL_SURFACE_HEIGHT = BogeyCellData.RAIL_SURFACE_HEIGHT;
    public static final double RAIL_HEIGHT_INCREASE = BogeyCellData.RAIL_HEIGHT_INCREASE;

    public static final String KEY_BOGEY_DATA = "BogeyData";
    public static final String KEY_FLOOR_HEIGHT = "HexieFloorHeight";
    public static final String KEY_LONGITUDINAL = "HexieBogeyLongitudinal";
    public static final String KEY_REVERSED = "HexieBogeyReversed";
    public static final String KEY_LEGACY_FLOOR_MODE = "HexieFloorMode";
    public static final String KEY_HEAD_BOGEY_ENABLED = "HeadBogeyEnabled";

    /** Integer slider units; physical displacement and UI positions share the same descriptor. */
    public record Setting(int minimum, int maximum, int unitsPerBlock, int majorTick) {
        public Setting {
            if (minimum > maximum || unitsPerBlock <= 0 || majorTick <= 0) {
                throw new IllegalArgumentException("Invalid bogey setting range or units");
            }
        }

        public boolean valid(int value) { return value >= minimum && value <= maximum; }
        public int clamp(int value) { return MathClamp.clamp(value, minimum, maximum); }
        public int range() { return maximum - minimum; }
        public int coordinate(int value) { return clamp(value) - minimum; }
        public int value(int coordinate) { return clamp(coordinate + minimum); }
        public double blocks(int value) { return value / (double) unitsPerBlock; }
    }

    public static final Setting HEIGHT_SETTING = new Setting(
            BogeyCellData.MIN_HEIGHT, BogeyCellData.MAX_HEIGHT, 10, 5);
    public static final Setting LONGITUDINAL_SETTING = new Setting(
            BogeyCellData.MIN_LONGITUDINAL, BogeyCellData.MAX_LONGITUDINAL, 16, 4);

    public static final int MIN_HEIGHT = BogeyCellData.MIN_HEIGHT;
    public static final int DEFAULT_HEIGHT = BogeyCellData.DEFAULT_HEIGHT;
    public static final int ORIGINAL_HEIGHT = BogeyCellData.ORIGINAL_HEIGHT;
    public static final int MAX_HEIGHT = BogeyCellData.MAX_HEIGHT;

    public static final int MIN_LONGITUDINAL = BogeyCellData.MIN_LONGITUDINAL;
    public static final int MAX_LONGITUDINAL = BogeyCellData.MAX_LONGITUDINAL;

    private BogeyTuning() {}

    public static boolean isLocomotiveBogey(String bogeyIdOrPath) {
        return BogeyCellData.isLocomotiveBogey(bogeyIdOrPath);
    }

    /** Default/original floor height: {@code 24} for locomotives, {@code 20} ({@code 2.0}) for passenger/EMU bogeys. */
    public static int defaultFloorHeightFor(String bogeyIdOrPath) {
        return BogeyCellData.defaultFloorHeightFor(bogeyIdOrPath);
    }

    public static boolean validHeight(int height) { return BogeyCellData.validHeight(height); }
    public static boolean isValidHeight(int height) { return BogeyCellData.validHeight(height); }

    public static boolean validLongitudinal(int value) { return BogeyCellData.validLongitudinal(value); }
    public static boolean isValidLongitudinal(int value) { return BogeyCellData.validLongitudinal(value); }

    public static int clampHeight(int height) { return HEIGHT_SETTING.clamp(height); }
    public static int clampLongitudinal(int value) { return LONGITUDINAL_SETTING.clamp(value); }

    /** Exact {@code BogeyFloorData.offset(int)} formula: {@code h == 24 ? 0.4074 : (h - 20) / 10.0}. */
    public static double heightOffset(int height) {
        return BogeyCellData.heightOffset(height);
    }

    /** Alias for {@link #heightOffset(int)}. */
    public static double floorOffset(int height) {
        return BogeyCellData.heightOffset(height);
    }

    /** Exact inverse {@code BogeyFloorData.heightFromOffset(double)} conversion. */
    public static int heightFromOffset(double offset) {
        return BogeyCellData.heightFromOffset(offset);
    }

    /** Exact legacy {@code HexieFloorMode} conversion ({@code 1 -> 24, 2 -> 15, default -> 20}). */
    public static int heightFromLegacyMode(int legacyMode) {
        return BogeyCellData.legacyModeToHeight(legacyMode);
    }

    /** Longitudinal offset in blocks ({@code value / 16.0}) for {@code value in [-8, 8]}. */
    public static double longitudinalOffset(int longitudinal) {
        if (!validLongitudinal(longitudinal)) {
            throw new IllegalArgumentException("Bogey offset must be -8..8: " + longitudinal);
        }
        return LONGITUDINAL_SETTING.blocks(longitudinal);
    }

    /** Longitudinal displacement vector along horizontal X or Z axis ({@code value / 16.0}). */
    public static Point3 longitudinalDisplacement(boolean xAxis, int longitudinal) {
        return BogeyCellData.displacementAlongAxis(xAxis, longitudinal);
    }

    /** Longitudinal displacement vector along the horizontal axis of {@code facing}. */
    public static Point3 longitudinalDisplacement(Face facing, int longitudinal) {
        Objects.requireNonNull(facing, "facing");
        return longitudinalDisplacement(isXAxis(facing), longitudinal);
    }

    /** Matches Minecraft {@code Direction.AxisDirection.getStep()}: EAST/SOUTH/UP = +1, WEST/NORTH/DOWN = -1. */
    public static int axisDirectionStep(Face face) {
        Objects.requireNonNull(face, "face");
        return switch (face) {
            case EAST, SOUTH, UP -> 1;
            case WEST, NORTH, DOWN -> -1;
        };
    }

    /** True when {@code face} lies on the horizontal X axis ({@link Face#EAST} or {@link Face#WEST}). */
    public static boolean isXAxis(Face face) {
        Objects.requireNonNull(face, "face");
        return face == Face.EAST || face == Face.WEST;
    }

    /**
     * Exact default head-mounted longitudinal offset matching {@code HeadBogey.defaultData(facing)}:
     * {@code 3 * facing.getAxisDirection().getStep()}.
     */
    public static int defaultHeadLongitudinal(Face facing) {
        Objects.requireNonNull(facing, "facing");
        return 3 * axisDirectionStep(facing);
    }

    /**
     * Exact head-bogey longitudinal reorientation matching {@code CRH2HeadEntity.reorientBogey(before, after)}:
     * {@code longitudinal * before.step * after.step}.
     */
    public static int reorientLongitudinal(Face before, Face after, int longitudinal) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        if (!validLongitudinal(longitudinal)) {
            throw new IllegalArgumentException("Bogey offset must be -8..8: " + longitudinal);
        }
        int sign = axisDirectionStep(before) * axisDirectionStep(after);
        return sign < 0 ? -longitudinal : longitudinal;
    }
}
