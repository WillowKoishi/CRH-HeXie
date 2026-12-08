package willow.train.hexie.signage;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.traincontrol.cab.CabDisplayState;

/**
 * Z8 immutable pure-Java data models for ALL 10 Chinese railway signage types plus read-only
 * electronic passenger information displays:
 * <ol>
 *   <li>{@link CarriageTypeSign} — traditional 5-field 25-series carriage type &amp; serial sign</li>
 *   <li>{@link CarriageNoSign} — traditional carriage number plaque</li>
 *   <li>{@link LacqueredBoard} — traditional 16-slot lacquered route board (水牌)</li>
 *   <li>{@link TrainSpeedSign} — slab-mounted speed-limit sign</li>
 *   <li>{@link ElectronicCarriageNumber} — 2-digit electronic LED carriage number</li>
 *   <li>{@link PanelTextData} — custom exterior panel text label (top-level record)</li>
 *   <li>{@link VehicleMarkingData} — modern EMU 3-field &amp; 25-series 5-field panel markings + Harmony + panel text slots
 *       (plus legacy {@link ModernMarking} payload record)</li>
 *   <li>{@link HeadNumberPlate} — CRH2A nose/head number plate</li>
 *   <li>{@link Ss7dNumberPlate} — SS7D locomotive number plates, bureau/depot &amp; I/II cab-end mark</li>
 *   <li>{@link EndFace25gMarkings} — 25G DC600V end-face parameters, A1-A5 repair table &amp; tinted emblem</li>
 * </ol>
 * Plus {@link PassengerDisplayInfo} (read-only Z5 -&gt; Z8 electronic PIS projection).
 */
public final class SignDataModels {
    private SignDataModels() {}

    /** Modern EMU / carriage exterior marking payload ({@code panel_text}, {@code crh_logo}, brand text). */
    public record ModernMarking(
            String kind,
            String text,
            String fontId,
            int colorRgb,
            float scale,
            float offsetU,
            float offsetV
    ) {
        public ModernMarking {
            kind = SignTypography.clean(kind, 64);
            text = SignTypography.clean(text, SignTypography.MAX_MARKING_TEXT);
            fontId = SignTypography.cleanFont(fontId);
            colorRgb &= 0xFFFFFF;
            scale = Float.isFinite(scale) ? Math.max(0.1f, Math.min(8.0f, scale)) : 1.0f;
            offsetU = Float.isFinite(offsetU) ? Math.max(-4.0f, Math.min(4.0f, offsetU)) : 0.0f;
            offsetV = Float.isFinite(offsetV) ? Math.max(-4.0f, Math.min(4.0f, offsetV)) : 0.0f;
        }
    }

    /**
     * Sign Type #1: Traditional 5-field 25-series carriage type &amp; serial sign
     * (verbatim to {@code CarriageTypeSignEntity} &amp; {@code CarriageTypeData}: fields {@code a..e}).
     */
    public record CarriageTypeSign(
            String typeChs,
            String typePinyin,
            String typeAbbr,
            String subType,
            String number,
            int colorRgb,
            boolean mirrored
    ) {
        /** Exact default placeholder messages from {@code CarriageTypeSignEntity.java:41-48}. */
        public static final CarriageTypeSign DEFAULT = new CarriageTypeSign(
                "XXX", "XXXXXX", "XX", "XXX", "XXXXXX", SignTypography.YELLOW, false);
        public static final CarriageTypeSign BLANK = new CarriageTypeSign(
                "", "", "", "", "", SignTypography.YELLOW, false);

        public CarriageTypeSign(String typeChs, String typePinyin, String typeAbbr,
                                String subType, String number, int colorRgb) {
            this(typeChs, typePinyin, typeAbbr, subType, number, colorRgb, false);
        }

        public CarriageTypeSign {
            typeChs = SignTypography.clean(typeChs, SignTypography.MAX_SIGN_TEXT);
            typePinyin = SignTypography.clean(typePinyin, SignTypography.MAX_SIGN_TEXT);
            typeAbbr = SignTypography.clean(typeAbbr, SignTypography.MAX_SIGN_TEXT);
            subType = SignTypography.clean(subType, SignTypography.MAX_SIGN_TEXT);
            number = SignTypography.clean(number, SignTypography.MAX_SIGN_TEXT);
            colorRgb &= 0xFFFFFF;
        }

        public String[] toFields() {
            return new String[]{typeChs, typePinyin, typeAbbr, subType, number};
        }

        public static CarriageTypeSign fromFields(String[] fields, int colorRgb, boolean mirrored) {
            String f0 = fields != null && fields.length > 0 ? fields[0] : "";
            String f1 = fields != null && fields.length > 1 ? fields[1] : "";
            String f2 = fields != null && fields.length > 2 ? fields[2] : "";
            String f3 = fields != null && fields.length > 3 ? fields[3] : "";
            String f4 = fields != null && fields.length > 4 ? fields[4] : "";
            return new CarriageTypeSign(f0, f1, f2, f3, f4, colorRgb, mirrored);
        }
    }

    /**
     * Sign Type #2: Traditional carriage number plaque (车厢号牌, verbatim to
     * {@code CarriageNoSignEntity} &amp; {@code CarriageNoData}).
     */
    public record CarriageNoSign(String carriageNumber, int colorRgb, boolean leftSide) {
        public static final CarriageNoSign DEFAULT = new CarriageNoSign("0", SignTypography.RED, true);

        public CarriageNoSign(String carriageNumber, int colorRgb) {
            this(carriageNumber, colorRgb, true);
        }

        public CarriageNoSign {
            carriageNumber = SignTypography.clean(carriageNumber, SignTypography.MAX_SIGN_TEXT);
            colorRgb &= 0xFFFFFF;
        }

        public String message() {
            return carriageNumber;
        }

        public CarriageNoSign mirrored() {
            return new CarriageNoSign(carriageNumber, colorRgb, !leftSide);
        }
    }

    /**
     * Sign Type #3: Traditional 16-slot lacquered route board (水牌, verbatim to
     * {@code LacqueredBoardEntity} &amp; {@code LacqueredBoardData}).
     * Slots {@code 0..5}: {@code leftChs, rightChs, leftPinyin, rightPinyin, trainType, trainNo}.
     */
    public record LacqueredBoard(
            int boardType,
            List<String> messages,
            int beltColorRgb,
            int textColorRgb,
            int pinyinColorRgb,
            double xOffset
    ) {
        public static final int SLOT_COUNT = 16;
        public static final int VISIBLE_SLOTS = 6;
        public static final int NUMBER_OF_TYPES = 1;
        public static final int DEFAULT_BELT_COLOR = SignTypography.RED;
        public static final int DEFAULT_TEXT_COLOR = 0x000000;
        public static final int DEFAULT_PINYIN_COLOR = 0xFFFFFF;

        public static final LacqueredBoard DEFAULT = new LacqueredBoard(
                0,
                List.of("", "", "", "", "", "", "", "", "", "", "", "", "", "", "", ""),
                DEFAULT_BELT_COLOR,
                DEFAULT_TEXT_COLOR,
                DEFAULT_PINYIN_COLOR,
                0.0
        );

        public LacqueredBoard {
            boardType = Math.max(0, boardType);
            messages = normalizeSlots(messages);
            beltColorRgb &= 0xFFFFFF;
            textColorRgb &= 0xFFFFFF;
            pinyinColorRgb &= 0xFFFFFF;
            xOffset = Double.isFinite(xOffset) ? Math.max(-4.0, Math.min(4.0, xOffset)) : 0.0;
        }

        /** Convenience constructor for the 6 visible route-board fields (slots {@code 6..15} empty). */
        public LacqueredBoard(String leftChs, String rightChs, String leftPinyin, String rightPinyin,
                              String trainType, String trainNo,
                              int beltColorRgb, int textColorRgb, int pinyinColorRgb, double xOffset) {
            this(0,
                    List.of(
                            leftChs == null ? "" : leftChs,
                            rightChs == null ? "" : rightChs,
                            leftPinyin == null ? "" : leftPinyin,
                            rightPinyin == null ? "" : rightPinyin,
                            trainType == null ? "" : trainType,
                            trainNo == null ? "" : trainNo),
                    beltColorRgb, textColorRgb, pinyinColorRgb, xOffset);
        }

        public static LacqueredBoard ofMessages(String[] rawMessages, int beltColorRgb,
                                                int textColorRgb, int pinyinColorRgb, double xOffset) {
            return ofMessages(0, rawMessages, beltColorRgb, textColorRgb, pinyinColorRgb, xOffset);
        }

        public static LacqueredBoard ofMessages(int boardType, String[] rawMessages, int beltColorRgb,
                                                int textColorRgb, int pinyinColorRgb, double xOffset) {
            String[] slots = new String[SLOT_COUNT];
            Arrays.fill(slots, "");
            if (rawMessages != null) {
                int len = Math.min(SLOT_COUNT, rawMessages.length);
                for (int i = 0; i < len; i++) {
                    slots[i] = SignTypography.clean(rawMessages[i], SignTypography.MAX_SIGN_TEXT);
                }
            }
            return new LacqueredBoard(boardType, List.of(slots), beltColorRgb, textColorRgb, pinyinColorRgb, xOffset);
        }

        private static List<String> normalizeSlots(List<String> raw) {
            String[] out = new String[SLOT_COUNT];
            Arrays.fill(out, "");
            if (raw != null) {
                int len = Math.min(SLOT_COUNT, raw.size());
                for (int i = 0; i < len; i++) {
                    out[i] = SignTypography.clean(raw.get(i), SignTypography.MAX_SIGN_TEXT);
                }
            }
            return List.of(out);
        }

        public String message(int index) {
            return index >= 0 && index < messages.size() ? messages.get(index) : "";
        }

        public String leftChs() { return messages.get(0); }
        public String rightChs() { return messages.get(1); }
        public String leftPinyin() { return messages.get(2); }
        public String rightPinyin() { return messages.get(3); }
        public String trainType() { return messages.get(4); }
        public String trainNo() { return messages.get(5); }

        public String origin() { return leftChs(); }
        public String destination() { return rightChs(); }
        public String originPinyin() { return leftPinyin(); }
        public String destinationPinyin() { return rightPinyin(); }
        public String serviceType() { return trainType(); }
        public String trainNumber() { return trainNo(); }

        public String[] toMessages6() {
            return new String[]{
                    messages.get(0), messages.get(1), messages.get(2),
                    messages.get(3), messages.get(4), messages.get(5)
            };
        }

        public String[] toMessages16() {
            return messages.toArray(new String[SLOT_COUNT]);
        }
    }

    /**
     * Sign Type #4: Speed-limit / technical parameter slab sign (限速标牌, verbatim to
     * {@code TrainSpeedSignEntity} &amp; {@code TrainSpeedData}).
     */
    public record TrainSpeedSign(
            String speedText,
            int colorRgb,
            float xOffset,
            float yOffset,
            boolean xRevert,
            boolean yRevert
    ) {
        /** Exact default from {@code TrainSpeedSignEntity.java:28-32}. */
        public static final TrainSpeedSign DEFAULT = new TrainSpeedSign(
                "xx km/h", SignTypography.RED, 0.0f, 0.0f, false, false);
        /** Exact default from {@code core/itrains/data/TrainSpeedData.java:18-19}. */
        public static final TrainSpeedSign ITRAINS_DEFAULT = new TrainSpeedSign(
                "120 km/h", SignTypography.RED, 0.0f, 0.0f, false, false);

        public TrainSpeedSign(String speedText, int colorRgb) {
            this(speedText, colorRgb, 0.0f, 0.0f, false, false);
        }

        public TrainSpeedSign {
            speedText = SignTypography.clean(speedText, SignTypography.MAX_SIGN_TEXT);
            colorRgb &= 0xFFFFFF;
            xOffset = Float.isFinite(xOffset) ? Math.max(-4.0f, Math.min(4.0f, xOffset)) : 0.0f;
            yOffset = Float.isFinite(yOffset) ? Math.max(-4.0f, Math.min(4.0f, yOffset)) : 0.0f;
        }

        public String content() {
            return speedText;
        }

        public float effectiveXOffset() {
            return xRevert ? -xOffset : xOffset;
        }

        public float effectiveYOffset() {
            return yRevert ? -yOffset : yOffset;
        }
    }

    /**
     * Sign Type #5: Electronic LED carriage number (0..2 digits preserving leading zeros, verbatim to
     * {@code PassengerCarriageNumber} &amp; {@code ElectronicNumberData}).
     */
    public record ElectronicCarriageNumber(String carriageNumber) {
        public static final ElectronicCarriageNumber EMPTY = new ElectronicCarriageNumber("");

        public ElectronicCarriageNumber {
            carriageNumber = PassengerCarriageNumber.sanitize(carriageNumber);
        }

        public boolean isEmpty() {
            return carriageNumber.isEmpty();
        }
    }

    /**
     * Sign Type #7 (also holding Sign Type #5 electronic carriage number &amp; Sign Type #6
     * {@link PanelTextData} slots): complete exterior marking state for a modular panel root
     * (verbatim to {@code CRH2PartEntity} &amp; {@code ModernMarkingData}).
     */
    public record VehicleMarkingData(
            String carriageNumber,
            PanelMarkingStyle markingStyle,
            List<String> emuFields,
            List<String> series25Fields,
            int markingColorRgb,
            boolean descriptionLeft,
            int markingSlot,
            int harmonySlot0,
            int harmonySlot1,
            PanelTextData panelText0,
            PanelTextData panelText1
    ) {
        public static final int EMU_FIELD_COUNT = 3;
        public static final int SERIES25_FIELD_COUNT = 5;
        public static final int MAX_SLOTS = 2;

        public static final VehicleMarkingData EMPTY = defaultFor(PanelMarkingProfile.CRH2A);

        public VehicleMarkingData {
            carriageNumber = PassengerCarriageNumber.sanitize(carriageNumber);
            markingStyle = markingStyle == null ? PanelMarkingStyle.EMU_3 : markingStyle;
            emuFields = normalizeFields(emuFields, EMU_FIELD_COUNT);
            series25Fields = normalizeFields(series25Fields, SERIES25_FIELD_COUNT);
            markingColorRgb &= 0xFFFFFF;
            markingSlot = Math.max(0, Math.min(1, markingSlot));
            harmonySlot0 = (harmonySlot0 >= 1 && harmonySlot0 <= 2) ? harmonySlot0 : 0;
            harmonySlot1 = (harmonySlot1 >= 1 && harmonySlot1 <= 2) ? harmonySlot1 : 0;
            panelText0 = panelText0 == null ? PanelTextData.EMPTY : panelText0;
            panelText1 = panelText1 == null ? PanelTextData.EMPTY : panelText1;
        }

        public static VehicleMarkingData defaultFor(PanelMarkingProfile profile) {
            PanelMarkingProfile p = profile == null ? PanelMarkingProfile.CRH2A : profile;
            return new VehicleMarkingData(
                    "", p.defaultStyle(),
                    List.of("", "", ""),
                    List.of("", "", "", "", ""),
                    p.defaultColor(), false, 0,
                    0, 0,
                    PanelTextData.EMPTY, PanelTextData.EMPTY
            );
        }

        private static List<String> normalizeFields(List<String> raw, int count) {
            String[] out = new String[count];
            Arrays.fill(out, "");
            if (raw != null) {
                int len = Math.min(count, raw.size());
                for (int i = 0; i < len; i++) {
                    out[i] = SignTypography.clean(raw.get(i), SignTypography.MAX_MARKING_TEXT);
                }
            }
            return List.of(out);
        }

        public int harmony(int slot) {
            return slot == 0 ? harmonySlot0 : (slot == 1 ? harmonySlot1 : 0);
        }

        public PanelTextData panelText(int slot) {
            return slot == 0 ? panelText0 : (slot == 1 ? panelText1 : PanelTextData.EMPTY);
        }

        public String[] emuFieldsArray() {
            return emuFields.toArray(new String[EMU_FIELD_COUNT]);
        }

        public String[] series25FieldsArray() {
            return series25Fields.toArray(new String[SERIES25_FIELD_COUNT]);
        }

        public int[] harmonyArray() {
            return new int[]{harmonySlot0, harmonySlot1};
        }

        public PanelTextData[] panelTextsArray() {
            return new PanelTextData[]{panelText0, panelText1};
        }

        /** Matches {@code CRH2PartEntity.hasAnyMarkingText()}: checks active style's fields only. */
        public boolean hasAnyMarkingText() {
            List<String> active = markingStyle == PanelMarkingStyle.SERIES_25 ? series25Fields : emuFields;
            for (String v : active) {
                if (!v.isBlank()) return true;
            }
            return false;
        }

        /** Matches {@code CRH2PartEntity.hasMarkings()}: checks any marking fields, Harmony emblems, or panel text. */
        public boolean hasAnyMarkings() {
            for (String v : emuFields) if (!v.isBlank()) return true;
            for (String v : series25Fields) if (!v.isBlank()) return true;
            return harmonySlot0 != 0 || harmonySlot1 != 0 || !panelText0.isEmpty() || !panelText1.isEmpty();
        }

        public VehicleMarkingData withCarriageNumber(String number) {
            if (!PassengerCarriageNumber.valid(number)) return this;
            return new VehicleMarkingData(number, markingStyle, emuFields, series25Fields,
                    markingColorRgb, descriptionLeft, markingSlot, harmonySlot0, harmonySlot1, panelText0, panelText1);
        }

        public VehicleMarkingData withPanelText(int slot, PanelTextData text) {
            PanelTextData safe = text == null ? PanelTextData.EMPTY : text;
            if (slot == 0) {
                return new VehicleMarkingData(carriageNumber, markingStyle, emuFields, series25Fields,
                        markingColorRgb, descriptionLeft, markingSlot, harmonySlot0, harmonySlot1, safe, panelText1);
            }
            if (slot == 1) {
                return new VehicleMarkingData(carriageNumber, markingStyle, emuFields, series25Fields,
                        markingColorRgb, descriptionLeft, markingSlot, harmonySlot0, harmonySlot1, panelText0, safe);
            }
            return this;
        }

        public VehicleMarkingData withHarmony(int slot, int direction) {
            if (direction < 0 || direction > 2) return this;
            if (slot == 0) {
                return new VehicleMarkingData(carriageNumber, markingStyle, emuFields, series25Fields,
                        markingColorRgb, descriptionLeft, markingSlot, direction, harmonySlot1, panelText0, panelText1);
            }
            if (slot == 1) {
                return new VehicleMarkingData(carriageNumber, markingStyle, emuFields, series25Fields,
                        markingColorRgb, descriptionLeft, markingSlot, harmonySlot0, direction, panelText0, panelText1);
            }
            return this;
        }

        public VehicleMarkingData toggleHarmony(int slot) {
            int cur = harmony(slot);
            return cur == 0 ? this : withHarmony(slot, 3 - cur);
        }

        public VehicleMarkingData withMarkingSlot(int slot) {
            return new VehicleMarkingData(carriageNumber, markingStyle, emuFields, series25Fields,
                    markingColorRgb, descriptionLeft, Math.max(0, Math.min(1, slot)),
                    harmonySlot0, harmonySlot1, panelText0, panelText1);
        }

        public VehicleMarkingData toggleDescription() {
            return new VehicleMarkingData(carriageNumber, markingStyle, emuFields, series25Fields,
                    markingColorRgb, !descriptionLeft, markingSlot, harmonySlot0, harmonySlot1, panelText0, panelText1);
        }

        /** Matches {@code CRH2PartEntity.updateFull}. */
        public VehicleMarkingData updateFull(PanelMarkingStyle targetStyle, String[] values,
                                             int colorRgb, boolean left, PanelMarkingProfile fallbackProfile) {
            PanelMarkingStyle resolved = targetStyle != null ? targetStyle
                    : (fallbackProfile != null ? fallbackProfile.defaultStyle() : PanelMarkingStyle.EMU_3);
            if (resolved == PanelMarkingStyle.SERIES_25) {
                if (values == null || values.length != SERIES25_FIELD_COUNT) return this;
                return new VehicleMarkingData(carriageNumber, resolved, emuFields, Arrays.asList(values),
                        colorRgb & 0xFFFFFF, left, markingSlot, harmonySlot0, harmonySlot1, panelText0, panelText1);
            }
            if (values == null || values.length != EMU_FIELD_COUNT) return this;
            return new VehicleMarkingData(carriageNumber, resolved, Arrays.asList(values), series25Fields,
                    colorRgb & 0xFFFFFF, left, markingSlot, harmonySlot0, harmonySlot1, panelText0, panelText1);
        }

        /** Matches {@code CRH2PartEntity.clearMarkingText()}: resets text/style/color while keeping Harmony &amp; labels. */
        public VehicleMarkingData clearMarkingText(PanelMarkingProfile profile) {
            PanelMarkingProfile p = profile == null ? PanelMarkingProfile.CRH2A : profile;
            return new VehicleMarkingData(carriageNumber, p.defaultStyle(),
                    List.of("", "", ""), List.of("", "", "", "", ""),
                    p.defaultColor(), false, markingSlot, harmonySlot0, harmonySlot1, panelText0, panelText1);
        }

        /** Matches {@code CRH2PartEntity.clearMarkings()}: removes all user markings while keeping carriageNumber. */
        public VehicleMarkingData clearAllMarkings(PanelMarkingProfile profile) {
            PanelMarkingProfile p = profile == null ? PanelMarkingProfile.CRH2A : profile;
            return new VehicleMarkingData(carriageNumber, p.defaultStyle(),
                    List.of("", "", ""), List.of("", "", "", "", ""),
                    p.defaultColor(), false, 0, 0, 0, PanelTextData.EMPTY, PanelTextData.EMPTY);
        }
    }

    /**
     * Sign Type #8: CRH2A EMU nose/head number plate (max 32 code points, verbatim to
     * {@code CRH2HeadEntity}).
     */
    public record HeadNumberPlate(String headNumber, String bureauUnit, boolean sidePlatesEnabled, int colorRgb) {
        public static final HeadNumberPlate EMPTY = new HeadNumberPlate("", "", false, SignTypography.EMU_DARK);

        public HeadNumberPlate(String headNumber) {
            this(headNumber, "", false, SignTypography.EMU_DARK);
        }

        public HeadNumberPlate {
            headNumber = SignTypography.clean(headNumber, SignTypography.MAX_HEAD_NUMBER);
            bureauUnit = SignTypography.clean(bureauUnit, SignTypography.MAX_SS7D_UNIT);
            colorRgb &= 0xFFFFFF;
        }

        public boolean isEmpty() {
            return headNumber.isBlank();
        }
    }

    /**
     * Sign Type #9: SS7D electric locomotive number plates, bureau/depot stencil, and cab-end mark
     * (verbatim to {@code SS7DHeadEntity.java:17-68}).
     */
    public record Ss7dNumberPlate(
            String digits,
            String bureau,
            String depot,
            boolean depotVisible,
            boolean secondEnd
    ) {
        public static final String DEFAULT_DIGITS = "0001";
        public static final int MAX_UNIT_LENGTH = SignTypography.MAX_SS7D_UNIT;
        public static final Ss7dNumberPlate DEFAULT = new Ss7dNumberPlate(DEFAULT_DIGITS, "", "", true, false);

        public Ss7dNumberPlate {
            digits = SignTypography.validSs7dDigits(digits) ? digits : DEFAULT_DIGITS;
            bureau = SignTypography.validSs7dUnit(bureau) ? bureau.strip() : "";
            depot = SignTypography.validSs7dUnit(depot) ? depot.strip() : "";
        }

        /** Side relief plates exist on SS7D 0001–0002; painted body lettering is used on 0003+. */
        public static boolean hasSidePlates(String value) {
            return !SignTypography.validSs7dDigits(value) || Integer.parseInt(value) <= 2;
        }

        public boolean hasSidePlates() {
            return hasSidePlates(digits);
        }

        public String endLabel() {
            return secondEnd ? "II" : "I";
        }

        public String depotLabel() {
            return (bureau.isBlank() ? "X" : bureau) + "局" + (depot.isBlank() ? "X" : depot) + "段";
        }

        public Ss7dNumberPlate withDigits(String nextDigits) {
            return SignTypography.validSs7dDigits(nextDigits)
                    ? new Ss7dNumberPlate(nextDigits, bureau, depot, depotVisible, secondEnd)
                    : this;
        }

        public Ss7dNumberPlate withDepot(String nextBureau, String nextDepot, boolean visible) {
            if (!SignTypography.validSs7dUnit(nextBureau) || !SignTypography.validSs7dUnit(nextDepot)) {
                return this;
            }
            return new Ss7dNumberPlate(digits, nextBureau.strip(), nextDepot.strip(), visible, secondEnd);
        }

        public Ss7dNumberPlate withSecondEnd(boolean nextSecondEnd) {
            return new Ss7dNumberPlate(digits, bureau, depot, depotVisible, nextSecondEnd);
        }
    }

    /**
     * Sign Type #10: Editable 25G DC600V end-face markings — left basic parameters, right A1-A5
     * overhaul record, end number, and custom RGB tint for the railway emblem. Any blank customizable
     * parameter renders as {@code "xxx"} (verbatim to {@code Carriage25EndFaceMarkings.java:15-83}).
     */
    public record EndFace25gMarkings(
            String depot,
            String capacity,
            String tareWeight,
            String loadWeight,
            String totalLength,
            String conversionLength,
            String endNumber,
            List<String> repairDates,
            List<String> repairUnits,
            int emblemColor
    ) {
        public static final String NBT_KEY = "EndFaceMarkings";
        public static final int DEFAULT_RED = 0xB82820;
        public static final int REPAIR_ROWS = 5;
        public static final int MAX_FIELD_LENGTH = 24;
        public static final String EMPTY_PLACEHOLDER = "xxx";

        public static final EndFace25gMarkings DEFAULT = new EndFace25gMarkings(
                "", "", "", "", "", "", "",
                List.of("", "", "", "", ""),
                List.of("", "", "", "", ""),
                DEFAULT_RED
        );

        public EndFace25gMarkings {
            depot = sanitize(depot);
            capacity = sanitize(capacity);
            tareWeight = sanitize(tareWeight);
            loadWeight = sanitize(loadWeight);
            totalLength = sanitize(totalLength);
            conversionLength = sanitize(conversionLength);
            endNumber = sanitize(endNumber);
            repairDates = normalizeRows(repairDates);
            repairUnits = normalizeRows(repairUnits);
            emblemColor = emblemColor & 0xFFFFFF;
        }

        public static String sanitize(String raw) {
            if (raw == null) return "";
            String cleaned = SignTypography.clean(raw.trim(), MAX_FIELD_LENGTH).trim();
            if (cleaned.length() > MAX_FIELD_LENGTH) {
                int end = MAX_FIELD_LENGTH;
                if (Character.isHighSurrogate(cleaned.charAt(end - 1))) {
                    end--;
                }
                cleaned = cleaned.substring(0, end);
            }
            return cleaned;
        }

        private static List<String> normalizeRows(List<String> rows) {
            String[] out = new String[REPAIR_ROWS];
            Arrays.fill(out, "");
            if (rows != null) {
                for (int i = 0; i < Math.min(REPAIR_ROWS, rows.size()); i++) {
                    out[i] = sanitize(rows.get(i));
                }
            }
            return List.of(out);
        }

        public static String displayValue(String raw) {
            return raw == null || raw.isBlank() ? EMPTY_PLACEHOLDER : raw;
        }

        public String displayDepot() { return displayValue(depot); }
        public String displayCapacity() { return displayValue(capacity); }
        public String displayTareWeight() { return displayValue(tareWeight); }
        public String displayLoadWeight() { return displayValue(loadWeight); }
        public String displayTotalLength() { return displayValue(totalLength); }
        public String displayConversionLength() { return displayValue(conversionLength); }
        public String displayEndNumber() { return displayValue(endNumber); }

        public String displayRepairDate(int row) {
            return row >= 0 && row < REPAIR_ROWS ? repairDates.get(row) : "";
        }

        public String displayRepairUnit(int row) {
            return row >= 0 && row < REPAIR_ROWS ? repairUnits.get(row) : "";
        }

        /** Alias for {@link #emblemColor()} matching emitter record naming conventions. */
        public int emblemColorRgb() {
            return emblemColor;
        }
    }

    /**
     * Read-only passenger display state subscribed from Z5 {@link CabDisplayState} / timetable.
     * Matches legacy {@code PassengerDisplayState} sanitization verbatim.
     */
    public record PassengerDisplayInfo(
            String trainNumber,
            String origin,
            String destination,
            String nextStop,
            String carriageNumber
    ) {
        public static final PassengerDisplayInfo EMPTY = new PassengerDisplayInfo("", "", "", "", "");

        public PassengerDisplayInfo {
            trainNumber = cleanDisplay(trainNumber);
            origin = cleanDisplay(origin);
            destination = cleanDisplay(destination);
            nextStop = cleanDisplay(nextStop);
            carriageNumber = cleanDisplay(carriageNumber);
        }

        /**
         * Resolves the lower-row route text shown on electronic destination displays:
         * {@code origin—destination}, falling back to standalone {@code destination} or standalone
         * {@code nextStop} (ensures {@code D3-15} scroll detection and rendering agree 100%).
         */
        public String resolvedRouteLine() {
            if (!origin.isBlank() && !destination.isBlank()) {
                return PanelDisplayGeometry.formatRouteLine(origin, destination,
                        PanelDisplayGeometry.MAX_PANEL_TEXT_CODE_POINTS);
            }
            if (!destination.isBlank()) {
                return PanelDisplayGeometry.limitCodePoints(destination,
                        PanelDisplayGeometry.MAX_PANEL_TEXT_CODE_POINTS);
            }
            if (!nextStop.isBlank()) {
                return PanelDisplayGeometry.limitCodePoints(nextStop,
                        PanelDisplayGeometry.MAX_PANEL_TEXT_CODE_POINTS);
            }
            return "";
        }

        public boolean isBlank() {
            return trainNumber.isEmpty() && origin.isEmpty() && destination.isEmpty()
                    && nextStop.isEmpty() && carriageNumber.isEmpty();
        }

        /** Projects read-only station/train information from Z5 cab display state (one-way Z5 -&gt; Z8). */
        public static PassengerDisplayInfo fromCabDisplay(CabDisplayState cabDisplay,
                                                          String origin, String destination, String carriageNumber) {
            Objects.requireNonNull(cabDisplay, "cabDisplay");
            String trainNo = cabDisplay.dmi().trainNumber() == null ? "" : cabDisplay.dmi().trainNumber();
            String nextStation = cabDisplay.dmi().stationName() == null ? "" : cabDisplay.dmi().stationName();
            return new PassengerDisplayInfo(trainNo, origin, destination, nextStation, carriageNumber);
        }

        private static String cleanDisplay(String value) {
            if (value == null) return "";
            return value.codePoints()
                    .filter(c -> !Character.isISOControl(c) && c != 0xA7)
                    .limit(128)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                    .toString().strip();
        }
    }
}
