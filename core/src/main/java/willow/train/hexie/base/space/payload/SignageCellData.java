package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import willow.train.hexie.base.text.DisplayText;
import willow.train.hexie.base.math.MathClamp;

/**
 * Pure-Java SSOT payload hierarchy covering all 7 signage and marking block entities:
 * {@link CarriageTypeSign}, {@link CarriageNoSign}, {@link LacqueredBoard}, {@link TrainSpeedSign},
 * {@link VehicleMarkingPanel} ({@code CRH2PartEntity}), {@link PassengerPanel}, and {@link GroundStationSign}.
 */
public sealed interface SignageCellData extends CellPayload permits
        SignageCellData.CarriageTypeSign,
        SignageCellData.CarriageNoSign,
        SignageCellData.LacqueredBoard,
        SignageCellData.TrainSpeedSign,
        SignageCellData.VehicleMarkingPanel,
        SignageCellData.PassengerPanel,
        SignageCellData.GroundStationSign {

    int SUB_CARRIAGE_TYPE = 0x01;
    int SUB_CARRIAGE_NO = 0x02;
    int SUB_LACQUERED_BOARD = 0x03;
    int SUB_TRAIN_SPEED = 0x04;
    int SUB_VEHICLE_MARKING = 0x05;
    int SUB_PASSENGER_PANEL = 0x06;
    int SUB_GROUND_STATION = 0x07;

    // Exact verified legacy RGB constants from CarriageTypeSignEntity & PanelMarkingColors
    int COLOR_YELLOW = 16776961;
    int COLOR_YELLOW2 = 16776960;
    int COLOR_RED = 15216648;
    int COLOR_BLUE = 22220;
    int COLOR_BLUE2 = 0x60A0B0;
    int COLOR_BLUE3 = 468326;
    int COLOR_BLACK = 789516;
    int COLOR_EMU_DARK = 0x171717;

    int PASSENGER_CARRIAGE_NUMBER_MAX_DIGITS = 2;

    int subTag();

    @Override
    default int typeTag() {
        return TAG_SIGNAGE;
    }

    /** Exact validation matching {@code PassengerCarriageNumber.valid} (leading zeroes preserved). */
    static boolean isValidPassengerCarriageNumber(String value) {
        return value != null
                && value.length() <= PASSENGER_CARRIAGE_NUMBER_MAX_DIGITS
                && value.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    static String cleanPassengerCarriageNumber(String value) {
        return isValidPassengerCarriageNumber(value) ? value : "";
    }

    /** Layout style matching {@code PanelMarkingStyle} verbatim. */
    enum MarkingStyle {
        EMU_3("emu3", 3),
        SERIES_25("series25", 5);

        private final String serializedName;
        private final int fieldCount;

        MarkingStyle(String serializedName, int fieldCount) {
            this.serializedName = serializedName;
            this.fieldCount = fieldCount;
        }

        public String serializedName() {
            return serializedName;
        }

        public int fieldCount() {
            return fieldCount;
        }

        public static MarkingStyle fromName(String name, MarkingStyle fallback) {
            if (name != null) {
                for (MarkingStyle style : values()) {
                    if (style.serializedName.equalsIgnoreCase(name)) {
                        return style;
                    }
                }
            }
            return fallback == null ? EMU_3 : fallback;
        }
    }

    /**
     * Pure-Z0 panel text record matching {@code PanelText} verbatim:
     * font size in model pixels, x/y in quarter model pixels, spacing in hundredths of an em.
     */
    record PanelTextRecord(String text, float size, int x, int y, String font, int spacing) {
        public static final String DEFAULT_FONT = "hexie:carriage_marking_chinese";
        public static final int MAX_FONT_LENGTH = 128;
        public static final PanelTextRecord EMPTY = new PanelTextRecord("", 2f, 0, 0, DEFAULT_FONT, 0);

        public PanelTextRecord {
            text = GroundStationSign.clean(text);
            if (!Float.isFinite(size) || size <= 0f) {
                size = 2f;
            }
            if (!PayloadUtil.isValidResourceLocation(font, MAX_FONT_LENGTH)) {
                font = DEFAULT_FONT;
            }
        }

        /** Converts legacy integer {@code "Size"} NBT field via exact {@code Size / 4f} formula. */
        public static float legacySizeFromInt(int legacySize) {
            return legacySize / 4f;
        }
    }

    /** Traditional 25-series 5-field carriage type sign ({@code CarriageTypeSignEntity}). */
    record CarriageTypeSign(List<String> fields, int color) implements SignageCellData {
        public static final int FIELD_COUNT = 5;
        public static final List<String> DEFAULT_FIELDS = List.of("XXX", "XXXXXX", "XX", "XXX", "XXXXXX");
        public static final CarriageTypeSign DEFAULT = new CarriageTypeSign(DEFAULT_FIELDS, COLOR_YELLOW);

        public CarriageTypeSign {
            String[] out = new String[FIELD_COUNT];
            Arrays.fill(out, "");
            if (fields != null) {
                int n = Math.min(FIELD_COUNT, fields.size());
                for (int i = 0; i < n; i++) {
                    String s = fields.get(i);
                    out[i] = s == null ? "" : s;
                }
            }
            fields = List.of(out);
        }

        @Override
        public int subTag() {
            return SUB_CARRIAGE_TYPE;
        }
    }

    /**
     * Traditional carriage number sign ({@code CarriageNoSignEntity}).
     * Canonicalizes {@code leftSide} (NBT {@code "left"}, default {@code true}), {@code message} (default {@code "0"}),
     * and {@code color} (default {@link #COLOR_RED}).
     */
    record CarriageNoSign(String message, boolean leftSide, int color) implements SignageCellData {
        public static final CarriageNoSign DEFAULT = new CarriageNoSign("0", true, COLOR_RED);

        public CarriageNoSign {
            message = message == null ? "0" : message;
        }

        public CarriageNoSign mirrored() {
            return new CarriageNoSign(message, !leftSide, color);
        }

        @Override
        public int subTag() {
            return SUB_CARRIAGE_NO;
        }
    }

    /** Traditional 16-slot lacquered route board ({@code LacqueredBoardEntity}). */
    record LacqueredBoard(
            int boardType,
            List<String> messages,
            double xOffset,
            int beltColor,
            int textColor,
            int pinyinColor
    ) implements SignageCellData {
        public static final int SLOT_COUNT = 16;
        public static final int DEFAULT_BELT_COLOR = 15216648;
        public static final int DEFAULT_TEXT_COLOR = 0x0;
        public static final int DEFAULT_PINYIN_COLOR = 0xFFFFFF;
        public static final double DEFAULT_X_OFFSET = 0.0;

        public static final LacqueredBoard DEFAULT = new LacqueredBoard(
                0, Collections.nCopies(SLOT_COUNT, ""), DEFAULT_X_OFFSET,
                DEFAULT_BELT_COLOR, DEFAULT_TEXT_COLOR, DEFAULT_PINYIN_COLOR);

        public LacqueredBoard {
            String[] out = new String[SLOT_COUNT];
            Arrays.fill(out, "");
            if (messages != null) {
                int n = Math.min(SLOT_COUNT, messages.size());
                for (int i = 0; i < n; i++) {
                    String s = messages.get(i);
                    out[i] = s == null ? "" : s;
                }
            }
            messages = List.of(out);
            xOffset = Double.isFinite(xOffset) ? xOffset : 0.0;
        }

        @Override
        public int subTag() {
            return SUB_LACQUERED_BOARD;
        }
    }

    /** Traditional train speed sign ({@code TrainSpeedSignEntity}). */
    record TrainSpeedSign(
            String content,
            int color,
            float xOffset,
            float yOffset,
            boolean xRevert,
            boolean yRevert
    ) implements SignageCellData {
        public static final String DEFAULT_CONTENT = "xx km/h";
        public static final TrainSpeedSign DEFAULT = new TrainSpeedSign(
                DEFAULT_CONTENT, COLOR_RED, 0f, 0f, false, false);

        public TrainSpeedSign {
            content = content == null ? DEFAULT_CONTENT : content;
            xOffset = Float.isFinite(xOffset) ? xOffset : 0f;
            yOffset = Float.isFinite(yOffset) ? yOffset : 0f;
        }

        @Override
        public int subTag() {
            return SUB_TRAIN_SPEED;
        }
    }

    /**
     * Modern EMU &amp; 25-series lower-body marking root payload verbatim to {@code CRH2PartEntity}.
     */
    record VehicleMarkingPanel(
            String carriageNumber,
            List<String> fields,
            List<String> series25Fields,
            MarkingStyle markingStyle,
            int markingColor,
            boolean descriptionLeft,
            int markingSlot,
            int harmony0,
            int harmony1,
            PanelTextRecord label0,
            PanelTextRecord label1
    ) implements SignageCellData {
        public static final int EMU_FIELD_COUNT = 3;
        public static final int SERIES25_FIELD_COUNT = 5;

        public static final VehicleMarkingPanel DEFAULT = new VehicleMarkingPanel(
                "",
                List.of("", "", ""),
                List.of("", "", "", "", ""),
                MarkingStyle.EMU_3,
                COLOR_EMU_DARK,
                false,
                0,
                0,
                0,
                PanelTextRecord.EMPTY,
                PanelTextRecord.EMPTY);

        public VehicleMarkingPanel {
            carriageNumber = cleanPassengerCarriageNumber(carriageNumber);
            fields = cleanFixedFields(fields, EMU_FIELD_COUNT);
            series25Fields = cleanFixedFields(series25Fields, SERIES25_FIELD_COUNT);
            markingStyle = markingStyle == null ? MarkingStyle.EMU_3 : markingStyle;
            markingColor = markingColor & 0xFFFFFF;
            markingSlot = MathClamp.clamp(markingSlot, 0, 1);
            harmony0 = (harmony0 >= 1 && harmony0 <= 2) ? harmony0 : 0;
            harmony1 = (harmony1 >= 1 && harmony1 <= 2) ? harmony1 : 0;
            label0 = label0 == null ? PanelTextRecord.EMPTY : label0;
            label1 = label1 == null ? PanelTextRecord.EMPTY : label1;
        }

        private static List<String> cleanFixedFields(List<String> source, int count) {
            String[] out = new String[count];
            Arrays.fill(out, "");
            if (source != null) {
                int n = Math.min(count, source.size());
                for (int i = 0; i < n; i++) {
                    out[i] = DisplayText.clean(source.get(i));
                }
            }
            return List.of(out);
        }

        public int harmony(int slot) {
            return slot == 0 ? harmony0 : (slot == 1 ? harmony1 : 0);
        }

        public PanelTextRecord label(int slot) {
            return slot == 0 ? label0 : (slot == 1 ? label1 : PanelTextRecord.EMPTY);
        }

        public boolean hasAnyMarkingText() {
            List<String> active = markingStyle == MarkingStyle.SERIES_25 ? series25Fields : fields;
            for (String v : active) {
                if (!v.isBlank()) return true;
            }
            return false;
        }

        public boolean hasMarkings() {
            for (String v : fields) if (!v.isBlank()) return true;
            for (String v : series25Fields) if (!v.isBlank()) return true;
            return harmony0 != 0 || harmony1 != 0
                    || !label0.text().isEmpty() || !label1.text().isEmpty();
        }

        @Override
        public int subTag() {
            return SUB_VEHICLE_MARKING;
        }
    }

    /** Electronic passenger panel payload verbatim to {@code PassengerPanelEntity}. */
    record PassengerPanel(String carriageNumber) implements SignageCellData {
        public static final PassengerPanel DEFAULT = new PassengerPanel("");

        public PassengerPanel {
            carriageNumber = cleanPassengerCarriageNumber(carriageNumber);
        }

        @Override
        public int subTag() {
            return SUB_PASSENGER_PANEL;
        }
    }

    /** Ground station sign payload verbatim to {@code GroundStationSignEntity}. */
    record GroundStationSign(int fontStyle, List<String> fields) implements SignageCellData {
        public static final int MAX_TEXT = 64;
        public static final int FONT_COUNT = 3;
        public static final int FIELD_COUNT = 4;
        public static final String DEFAULT_TEXT = "滚滚长江东逝水";

        public static final GroundStationSign DEFAULT = new GroundStationSign(
                0, List.of(DEFAULT_TEXT, DEFAULT_TEXT, DEFAULT_TEXT, DEFAULT_TEXT));

        public GroundStationSign {
            fontStyle = (fontStyle >= 0 && fontStyle < FONT_COUNT) ? fontStyle : 0;
            String[] out = new String[FIELD_COUNT];
            Arrays.fill(out, DEFAULT_TEXT);
            if (fields != null) {
                int n = Math.min(FIELD_COUNT, fields.size());
                for (int i = 0; i < n; i++) {
                    String s = fields.get(i);
                    out[i] = s == null ? DEFAULT_TEXT : clean(s);
                }
            }
            fields = List.of(out);
        }

        public static String clean(String value) {
            return PayloadUtil.cleanControlAndFormat(value, MAX_TEXT);
        }

        public GroundStationSign withCycledFont() {
            return new GroundStationSign((fontStyle + 1) % FONT_COUNT, fields);
        }

        @Override
        public int subTag() {
            return SUB_GROUND_STATION;
        }
    }
}
