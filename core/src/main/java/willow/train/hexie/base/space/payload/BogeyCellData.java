package willow.train.hexie.base.space.payload;

import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java SSOT payload for standalone and head-integrated bogeys.
 * Preserves all exact constants, clamping ranges, legacy height conversion,
 * and longitudinal sign-flip math from original {@code BogeyFloorData} and {@code HeadBogey}.
 */
public record BogeyCellData(
        String bogeyTypeId,
        int floorHeight,
        int longitudinal,
        boolean reversed,
        boolean headMounted,
        boolean upsideDown
) implements CellPayload {

    /** Integer slider units descriptor matching original {@code BogeyFloorData.Setting}. */
    public record Setting(int minimum, int maximum, int unitsPerBlock, int majorTick) {
        public Setting {
            if (minimum > maximum || unitsPerBlock <= 0 || majorTick <= 0) {
                throw new IllegalArgumentException("Invalid bogey setting range or units");
            }
        }

        public boolean valid(int value) {
            return value >= minimum && value <= maximum;
        }

        public int clamp(int value) {
            return MathClamp.clamp(value, minimum, maximum);
        }

        public int range() {
            return maximum - minimum;
        }

        public int coordinate(int value) {
            return clamp(value) - minimum;
        }

        public int value(int coordinate) {
            return clamp(coordinate + minimum);
        }

        public double blocks(int value) {
            return value / (double) unitsPerBlock;
        }
    }

    public static final int MIN_HEIGHT = 10;
    public static final int DEFAULT_HEIGHT = 20;
    public static final int ORIGINAL_HEIGHT = 24;
    public static final int MAX_HEIGHT = 30;
    public static final double RAIL_SURFACE_HEIGHT = 0.75;
    public static final double RAIL_HEIGHT_INCREASE = 0.4074;
    public static final int MIN_LONGITUDINAL = -8;
    public static final int MAX_LONGITUDINAL = 8;
    public static final String DEFAULT_HEAD_BOGEY_STYLE = "hexie:crhbogey";
    public static final int MAX_TYPE_ID_LENGTH = 128;

    public static final Setting HEIGHT_SETTING = new Setting(MIN_HEIGHT, MAX_HEIGHT, 10, 5);
    public static final Setting LONGITUDINAL_SETTING = new Setting(MIN_LONGITUDINAL, MAX_LONGITUDINAL, 16, 4);

    public static final BogeyCellData DEFAULT = new BogeyCellData("", DEFAULT_HEIGHT, 0, false, false, false);

    public BogeyCellData {
        bogeyTypeId = bogeyTypeId == null ? "" : bogeyTypeId.trim();
        if (bogeyTypeId.length() > MAX_TYPE_ID_LENGTH) {
            bogeyTypeId = bogeyTypeId.substring(0, MAX_TYPE_ID_LENGTH);
        }
        floorHeight = HEIGHT_SETTING.clamp(floorHeight);
        longitudinal = LONGITUDINAL_SETTING.clamp(longitudinal);
    }

    public BogeyCellData(String bogeyTypeId, int floorHeight, int longitudinal, boolean reversed) {
        this(bogeyTypeId, floorHeight, longitudinal, reversed, false, false);
    }

    public BogeyCellData(int floorHeight, int longitudinal, boolean reversed) {
        this("", floorHeight, longitudinal, reversed, false, false);
    }

    /** Exact default head-mounted bogey data matching {@code HeadBogey.defaultData(facing)}. */
    public static BogeyCellData defaultHeadBogey(Face facing) {
        int defaultLong = 3 * PayloadUtil.axisDirectionStep(facing);
        return new BogeyCellData(DEFAULT_HEAD_BOGEY_STYLE, DEFAULT_HEIGHT, defaultLong, false, true, false);
    }

    /**
     * Returns {@code true} for locomotive bogey models ({@code df11g}, {@code df11g_backward},
     * {@code ss7d_front}, {@code qj}, {@code qj_backward}) whose original floor height is {@code 24}
     * ({@code 0.4074}) rather than {@code 20} ({@code 2.0}).
     */
    public static boolean isLocomotiveBogey(String bogeyIdOrPath) {
        if (bogeyIdOrPath == null || bogeyIdOrPath.isBlank()) return false;
        String s = bogeyIdOrPath.trim().toLowerCase(java.util.Locale.ROOT);
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(colon + 1);
        if (s.endsWith("_bogey")) s = s.substring(0, s.length() - "_bogey".length());
        return s.equals("df11g")
                || s.equals("df11g_backward")
                || s.equals("df11gbogey")
                || s.equals("loco")
                || s.equals("ss7d_front")
                || s.equals("ss7d")
                || s.equals("qj")
                || s.equals("qj_backward")
                || s.equals("steambogey");
    }

    /** Original default floor height for a bogey model: {@code 24} for locomotives, {@code 20} ({@code 2.0}) for all others. */
    public static int defaultFloorHeightFor(String bogeyIdOrPath) {
        return isLocomotiveBogey(bogeyIdOrPath) ? ORIGINAL_HEIGHT : DEFAULT_HEIGHT;
    }

    public static boolean validHeight(int height) {
        return HEIGHT_SETTING.valid(height);
    }

    public static boolean validLongitudinal(int value) {
        return LONGITUDINAL_SETTING.valid(value);
    }

    /** Exact height offset formula verbatim from {@code BogeyFloorData.offset(int)}. */
    public static double heightOffset(int height) {
        if (!validHeight(height)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + height);
        }
        return height == ORIGINAL_HEIGHT
                ? RAIL_HEIGHT_INCREASE
                : HEIGHT_SETTING.blocks(height - DEFAULT_HEIGHT);
    }

    /** Exact inverse offset formula verbatim from {@code BogeyFloorData.heightFromOffset(double)}. */
    public static int heightFromOffset(double offset) {
        if (!Double.isFinite(offset)) {
            throw new IllegalArgumentException("Non-finite floor offset");
        }
        if (Math.abs(offset - RAIL_HEIGHT_INCREASE) < 1e-6) {
            return ORIGINAL_HEIGHT;
        }
        return HEIGHT_SETTING.clamp((int) Math.round(DEFAULT_HEIGHT + offset * HEIGHT_SETTING.unitsPerBlock()));
    }

    /** Exact legacy {@code HexieFloorMode} migration verbatim from {@code BogeyFloorData}. */
    public static int legacyModeToHeight(int legacyMode) {
        return switch (legacyMode) {
            case 1 -> ORIGINAL_HEIGHT;
            case 2 -> 15;
            default -> DEFAULT_HEIGHT;
        };
    }

    /** Longitudinal displacement vector along horizontal X or Z axis ({@code value / 16.0}). */
    public static Point3 displacementAlongAxis(boolean xAxis, int longitudinal) {
        if (!validLongitudinal(longitudinal)) {
            throw new IllegalArgumentException("Bogey offset must be -8..8");
        }
        double blocks = LONGITUDINAL_SETTING.blocks(longitudinal);
        return xAxis ? new Point3(blocks, 0.0, 0.0) : new Point3(0.0, 0.0, blocks);
    }

    public double floorHeightOffset() {
        return heightOffset(floorHeight);
    }

    public BogeyCellData withBogeyTypeId(String nextTypeId) {
        return new BogeyCellData(nextTypeId, floorHeight, longitudinal, reversed, headMounted, upsideDown);
    }

    public BogeyCellData withFloorHeight(int nextHeight) {
        return new BogeyCellData(bogeyTypeId, nextHeight, longitudinal, reversed, headMounted, upsideDown);
    }

    public BogeyCellData withLongitudinal(int nextLongitudinal) {
        return new BogeyCellData(bogeyTypeId, floorHeight, nextLongitudinal, reversed, headMounted, upsideDown);
    }

    public BogeyCellData withReversed(boolean nextReversed) {
        return new BogeyCellData(bogeyTypeId, floorHeight, longitudinal, nextReversed, headMounted, upsideDown);
    }

    public BogeyCellData withHeadMounted(boolean nextHeadMounted) {
        return new BogeyCellData(bogeyTypeId, floorHeight, longitudinal, reversed, nextHeadMounted, upsideDown);
    }

    public BogeyCellData withUpsideDown(boolean nextUpsideDown) {
        return new BogeyCellData(bogeyTypeId, floorHeight, longitudinal, reversed, headMounted, nextUpsideDown);
    }

    @Override
    public int typeTag() {
        return TAG_BOGEY;
    }

    /**
     * Axis-agnostic CW rotation: flips longitudinal sign on 180-degree turns.
     * Callers with access to the block's horizontal {@code axis} property should call
     * {@link #rotateCW(int, boolean)} for exact 90/270-degree longitudinal sign preservation.
     */
    @Override
    public BogeyCellData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 2 && longitudinal != 0) {
            return withLongitudinal(-longitudinal);
        }
        return this;
    }

    /**
     * Exact axis-aware CW 90-degree rotation matching {@code HexieBogeyBlockEntity.transform}:
     * rotates the positive axis vector ({@code +X} or {@code +Z}) CW around Y and dots with the
     * target positive axis to determine whether {@code longitudinal} flips sign.
     */
    public BogeyCellData rotateCW(int steps, boolean sourceAxisIsX) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0 || longitudinal == 0) return this;
        boolean flip = switch (s) {
            case 1 -> !sourceAxisIsX; // +Z -> -X flips; +X -> +Z keeps sign
            case 2 -> true;           // 180 deg always flips
            case 3 -> sourceAxisIsX;  // +X -> -Z flips; +Z -> +X keeps sign
            default -> false;
        };
        return flip ? withLongitudinal(-longitudinal) : this;
    }

    /**
     * Exact head-bogey reorientation matching {@code CRH2HeadEntity.reorientBogey(before, after)}:
     * multiplies {@code longitudinal} by {@code before.step * after.step}.
     */
    public BogeyCellData reorient(Face before, Face after) {
        int sign = PayloadUtil.axisDirectionStep(before) * PayloadUtil.axisDirectionStep(after);
        return sign < 0 ? withLongitudinal(-longitudinal) : this;
    }
}
