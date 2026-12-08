package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;

/**
 * Pure-Java immutable model of all 11 built-in carriage setting categories managed by iTrains,
 * containing all 12 strong-typed data records mirrored 1:1 from original {@code H:\hexie}
 * {@code core/itrains/data/*} (zero Minecraft/NBT/SNBT types).
 */
public record ITrainsTemplateModel(
        CarriageTypeData carriageType,
        LacqueredBoardData lacqueredBoard,
        CarriageNoData carriageNo,
        TrainSpeedData trainSpeed,
        ModernMarkingData modernMarking,
        PanelTextData panelText,
        ElectronicNumberData electronicNumber,
        HeadNumberData headNumber,
        EndFace25gData endFace25g,
        AppearanceData appearance,
        BogeyData bogey
) {
    public static final String ITEM_TEMPLATE_KEY = "HexieiTrainsTemplate";
    public static final String LEGACY_ITEM_TEMPLATE_KEY = "HexieCarriageBoardTemplate";

    public static final ITrainsTemplateModel DEFAULT = new ITrainsTemplateModel(
            CarriageTypeData.DEFAULT,
            LacqueredBoardData.DEFAULT,
            CarriageNoData.DEFAULT,
            TrainSpeedData.DEFAULT,
            ModernMarkingData.DEFAULT,
            PanelTextData.DEFAULT,
            ElectronicNumberData.DEFAULT,
            HeadNumberData.DEFAULT,
            EndFace25gData.DEFAULT,
            AppearanceData.DEFAULT,
            BogeyData.DEFAULT
    );

    public static final ITrainsTemplateModel EMPTY = DEFAULT;

    public ITrainsTemplateModel {
        carriageType = carriageType == null ? CarriageTypeData.DEFAULT : carriageType.sanitized();
        lacqueredBoard = lacqueredBoard == null ? LacqueredBoardData.DEFAULT : lacqueredBoard.sanitized();
        carriageNo = carriageNo == null ? CarriageNoData.DEFAULT : carriageNo.sanitized();
        trainSpeed = trainSpeed == null ? TrainSpeedData.DEFAULT : trainSpeed.sanitized();
        modernMarking = modernMarking == null ? ModernMarkingData.DEFAULT : modernMarking.sanitized();
        panelText = panelText == null ? PanelTextData.DEFAULT : panelText.sanitized();
        electronicNumber = electronicNumber == null ? ElectronicNumberData.DEFAULT : electronicNumber.sanitized();
        headNumber = headNumber == null ? HeadNumberData.DEFAULT : headNumber.sanitized();
        endFace25g = endFace25g == null ? EndFace25gData.DEFAULT : endFace25g.sanitized();
        appearance = appearance == null ? AppearanceData.DEFAULT : appearance.sanitized();
        bogey = bogey == null ? BogeyData.DEFAULT : bogey.sanitized();
    }

    public ITrainsTemplateModel sanitized() {
        return this;
    }

    /**
     * Merges a saved template onto {@code this} carriage's current slot structure
     * (preserving discovered 25G end-face slot counts and bogey slot metadata).
     */
    public ITrainsTemplateModel mergeTemplateOntoCurrent(ITrainsTemplateModel template) {
        if (template == null) return this;
        ITrainsTemplateModel clean = template.sanitized();
        return new ITrainsTemplateModel(
                clean.carriageType(),
                clean.lacqueredBoard(),
                clean.carriageNo(),
                clean.trainSpeed(),
                clean.modernMarking(),
                clean.panelText(),
                clean.electronicNumber(),
                clean.headNumber(),
                this.endFace25g.mergeTemplateOntoCurrent(clean.endFace25g()),
                clean.appearance(),
                this.bogey.mergeTemplateOntoCurrent(clean.bogey())
        );
    }

    public ITrainsTemplateModel withCarriageType(CarriageTypeData next) {
        return new ITrainsTemplateModel(next, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withLacqueredBoard(LacqueredBoardData next) {
        return new ITrainsTemplateModel(carriageType, next, carriageNo, trainSpeed, modernMarking,
                panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withCarriageNo(CarriageNoData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, next, trainSpeed, modernMarking,
                panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withTrainSpeed(TrainSpeedData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, next, modernMarking,
                panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withModernMarking(ModernMarkingData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, next,
                panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withPanelText(PanelTextData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                next, electronicNumber, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withElectronicNumber(ElectronicNumberData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                panelText, next, headNumber, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withHeadNumber(HeadNumberData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                panelText, electronicNumber, next, endFace25g, appearance, bogey);
    }

    public ITrainsTemplateModel withEndFace25g(EndFace25gData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                panelText, electronicNumber, headNumber, next, appearance, bogey);
    }

    public ITrainsTemplateModel withAppearance(AppearanceData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                panelText, electronicNumber, headNumber, endFace25g, next, bogey);
    }

    public ITrainsTemplateModel withBogey(BogeyData next) {
        return new ITrainsTemplateModel(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking,
                panelText, electronicNumber, headNumber, endFace25g, appearance, next);
    }

    // ---- 1. Legacy carriage type/number sign data (CarriageTypeSignEntity) ----

    public record CarriageTypeData(
            String typeChs,
            String typePinyin,
            String typeAbbr,
            String subType,
            String number,
            int color,
            boolean applyMirror,
            boolean mirror
    ) {
        public static final CarriageTypeData DEFAULT = new CarriageTypeData(
                "", "", "", "", "", ITrainsPresets.YELLOW, false, false);

        public CarriageTypeData {
            typeChs = ITrainsPresets.clean(typeChs, ITrainsPresets.MAX_SIGN_TEXT);
            typePinyin = ITrainsPresets.clean(typePinyin, ITrainsPresets.MAX_SIGN_TEXT);
            typeAbbr = ITrainsPresets.clean(typeAbbr, ITrainsPresets.MAX_SIGN_TEXT);
            subType = ITrainsPresets.clean(subType, ITrainsPresets.MAX_SIGN_TEXT);
            number = ITrainsPresets.clean(number, ITrainsPresets.MAX_SIGN_TEXT);
            color = color & 0xFFFFFF;
        }

        public CarriageTypeData sanitized() {
            return this;
        }

        public String[] toMessages() {
            return new String[] { typeChs, typePinyin, typeAbbr, subType, number };
        }

        public List<String> toFieldsList() {
            return List.of(typeChs, typePinyin, typeAbbr, subType, number);
        }
    }

    // ---- 2. Route / destination board data (LacqueredBoardEntity) ----

    public record LacqueredBoardData(
            String leftChs,
            String rightChs,
            String leftPinyin,
            String rightPinyin,
            String trainType,
            String trainNo,
            int beltColor,
            int textColor,
            int pinyinColor,
            boolean applyXOffset,
            double xOffset
    ) {
        public static final double MIN_X_OFFSET = -4.0;
        public static final double MAX_X_OFFSET = 4.0;

        public static final LacqueredBoardData DEFAULT = new LacqueredBoardData(
                "", "", "", "", "", "", ITrainsPresets.RED, 0x000000, 0xFFFFFF, false, 0.0);

        public LacqueredBoardData {
            leftChs = ITrainsPresets.clean(leftChs, ITrainsPresets.MAX_SIGN_TEXT);
            rightChs = ITrainsPresets.clean(rightChs, ITrainsPresets.MAX_SIGN_TEXT);
            leftPinyin = ITrainsPresets.clean(leftPinyin, ITrainsPresets.MAX_SIGN_TEXT);
            rightPinyin = ITrainsPresets.clean(rightPinyin, ITrainsPresets.MAX_SIGN_TEXT);
            trainType = ITrainsPresets.clean(trainType, ITrainsPresets.MAX_SIGN_TEXT);
            trainNo = ITrainsPresets.clean(trainNo, ITrainsPresets.MAX_SIGN_TEXT);
            beltColor = beltColor & 0xFFFFFF;
            textColor = textColor & 0xFFFFFF;
            pinyinColor = pinyinColor & 0xFFFFFF;
            xOffset = Double.isFinite(xOffset) ? Math.max(MIN_X_OFFSET, Math.min(MAX_X_OFFSET, xOffset)) : 0.0;
        }

        public LacqueredBoardData sanitized() {
            return this;
        }

        public String[] toMessages() {
            return new String[] { leftChs, rightChs, leftPinyin, rightPinyin, trainType, trainNo };
        }

        public List<String> toFieldsList() {
            return List.of(leftChs, rightChs, leftPinyin, rightPinyin, trainType, trainNo);
        }
    }

    // ---- 3. Coach number plaque data (CarriageNoSignEntity, authoritative BE leftSide) ----

    public record CarriageNoData(
            String message,
            int color,
            boolean applySide,
            boolean leftSide
    ) {
        public static final CarriageNoData DEFAULT = new CarriageNoData("0", ITrainsPresets.RED, false, true);

        public CarriageNoData {
            message = ITrainsPresets.clean(message, ITrainsPresets.MAX_SIGN_TEXT);
            color = color & 0xFFFFFF;
        }

        public CarriageNoData sanitized() {
            return this;
        }
    }

    // ---- 4. Speed limit sign data (TrainSpeedSignEntity) ----

    public record TrainSpeedData(
            String content,
            int color,
            boolean applyLayout,
            float xOffset,
            float yOffset,
            boolean xRevert,
            boolean yRevert
    ) {
        public static final float MIN_OFFSET = -4.0f;
        public static final float MAX_OFFSET = 4.0f;

        public static final TrainSpeedData DEFAULT = new TrainSpeedData(
                "120 km/h", ITrainsPresets.RED, false, 0.0f, 0.0f, false, false);

        public TrainSpeedData {
            content = ITrainsPresets.clean(content, ITrainsPresets.MAX_SIGN_TEXT);
            color = color & 0xFFFFFF;
            xOffset = Float.isFinite(xOffset) ? Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, xOffset)) : 0.0f;
            yOffset = Float.isFinite(yOffset) ? Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, yOffset)) : 0.0f;
        }

        public TrainSpeedData sanitized() {
            return this;
        }
    }

    // ---- 5. Modern VehicleMarkings (5-field 25Z / 3-field EMU) ----

    public record ModernMarkingData(
            boolean type25zMode,
            String typeChs,
            String typePinyin,
            String typeAbbr,
            String subType,
            String number,
            String legacyNumber,
            String legacyChinese,
            String legacyEnglish,
            int color,
            boolean descriptionLeft
    ) {
        public static final ModernMarkingData DEFAULT = new ModernMarkingData(
                true, "", "", "", "", "", "", "", "", ITrainsPresets.RED, false);

        public ModernMarkingData {
            typeChs = ITrainsPresets.clean(typeChs, ITrainsPresets.MAX_MARKING_TEXT);
            typePinyin = ITrainsPresets.clean(typePinyin, ITrainsPresets.MAX_MARKING_TEXT);
            typeAbbr = ITrainsPresets.clean(typeAbbr, ITrainsPresets.MAX_MARKING_TEXT);
            subType = ITrainsPresets.clean(subType, ITrainsPresets.MAX_MARKING_TEXT);
            number = ITrainsPresets.clean(number, ITrainsPresets.MAX_MARKING_TEXT);
            legacyNumber = ITrainsPresets.clean(legacyNumber, ITrainsPresets.MAX_MARKING_TEXT);
            legacyChinese = ITrainsPresets.clean(legacyChinese, ITrainsPresets.MAX_MARKING_TEXT);
            legacyEnglish = ITrainsPresets.clean(legacyEnglish, ITrainsPresets.MAX_MARKING_TEXT);
            color = color & 0xFFFFFF;
        }

        public ModernMarkingData sanitized() {
            return this;
        }

        public String[] toLegacyFields() {
            return new String[] { legacyNumber, legacyChinese, legacyEnglish };
        }

        public List<String> toLegacyFieldsList() {
            return List.of(legacyNumber, legacyChinese, legacyEnglish);
        }

        public String[] to25zFields() {
            return new String[] { typeChs, typePinyin, typeAbbr, subType, number };
        }

        public List<String> to25zFieldsList() {
            return List.of(typeChs, typePinyin, typeAbbr, subType, number);
        }
    }

    // ---- 6. Existing panel-text slot styling and content (int spacing -50..200) ----

    public record PanelTextData(
            String text,
            float fontSize,
            String font,
            int spacing
    ) {
        public static final float DEFAULT_FONT_SIZE = 4.0f;
        public static final float MAX_FONT_SIZE = 64.0f;
        public static final int MIN_SPACING = -50;
        public static final int MAX_SPACING = 200;

        public static final PanelTextData DEFAULT = new PanelTextData(
                "", DEFAULT_FONT_SIZE, ITrainsPresets.PANEL_TEXT_FONTS.get(0), 0);

        public PanelTextData {
            text = ITrainsPresets.clean(text, ITrainsPresets.MAX_PANEL_TEXT);
            fontSize = Float.isFinite(fontSize) && fontSize > 0.0f
                    ? Math.min(fontSize, MAX_FONT_SIZE) : DEFAULT_FONT_SIZE;
            font = ITrainsPresets.cleanFont(font);
            spacing = Math.max(MIN_SPACING, Math.min(MAX_SPACING, spacing));
        }

        public PanelTextData sanitized() {
            return this;
        }
    }

    // ---- 7. LED / electronic coach number data (PassengerDisplayHost) ----

    public record ElectronicNumberData(String carriageNumber) {
        public static final ElectronicNumberData DEFAULT = new ElectronicNumberData("");

        public ElectronicNumberData {
            carriageNumber = ITrainsPresets.cleanPassengerCarriageNumber(carriageNumber);
        }

        public ElectronicNumberData sanitized() {
            return this;
        }
    }

    // ---- 8. Head / locomotive plate numbers (CRH2A & SS7D) ----

    public record HeadNumberData(
            boolean applyCrh2,
            String crh2Number,
            boolean applySs7d,
            String ss7dDigits,
            String ss7dBureau,
            String ss7dDepot,
            boolean ss7dDepotVisible,
            boolean ss7dSecondEnd
    ) {
        public static final String DEFAULT_SS7D_DIGITS = "0001";

        public static final HeadNumberData DEFAULT = new HeadNumberData(
                true, "", true, DEFAULT_SS7D_DIGITS, "", "", true, false);

        public HeadNumberData {
            crh2Number = ITrainsPresets.clean(crh2Number, ITrainsPresets.MAX_HEAD_NUMBER);
            ss7dDigits = ss7dDigits == null ? "" : ss7dDigits;
            ss7dBureau = ITrainsPresets.clean(ss7dBureau, ITrainsPresets.MAX_SS7D_UNIT);
            ss7dDepot = ITrainsPresets.clean(ss7dDepot, ITrainsPresets.MAX_SS7D_UNIT);
        }

        /** Enforces canonical 4-digit SS7D number fallback and stripped bureau/depot verbatim to original {@code HeadNumberData}. */
        public HeadNumberData sanitized() {
            String digits = ITrainsPresets.validSs7dDigits(ss7dDigits) ? ss7dDigits : DEFAULT_SS7D_DIGITS;
            String bureau = ss7dBureau.strip();
            String depot = ss7dDepot.strip();
            return new HeadNumberData(
                    applyCrh2,
                    crh2Number,
                    applySs7d,
                    digits,
                    bureau,
                    depot,
                    ss7dDepotVisible,
                    ss7dSecondEnd
            );
        }
    }

    // ---- 9. 25G DC600V end-face markings ----

    public record EndFace25gData(
            String depot,
            String capacity,
            String tareWeight,
            String loadWeight,
            String totalLength,
            String conversionLength,
            List<String> repairDates,
            List<String> repairUnits,
            int emblemColor,
            List<String> endNumbers
    ) {
        public static final int DEFAULT_RED = CouplerCellData.EndFace25gMarkingsData.DEFAULT_RED;
        public static final int REPAIR_ROWS = CouplerCellData.EndFace25gMarkingsData.REPAIR_ROWS;
        public static final int MAX_FIELD_LEN = CouplerCellData.EndFace25gMarkingsData.MAX_FIELD_LENGTH;
        public static final int MAX_END_FACES = 8;

        public static final EndFace25gData DEFAULT = new EndFace25gData(
                "", "", "", "", "", "",
                List.of("", "", "", "", ""),
                List.of("", "", "", "", ""),
                DEFAULT_RED,
                List.of()
        );

        public EndFace25gData {
            depot = cleanField(depot);
            capacity = cleanField(capacity);
            tareWeight = cleanField(tareWeight);
            loadWeight = cleanField(loadWeight);
            totalLength = cleanField(totalLength);
            conversionLength = cleanField(conversionLength);
            repairDates = normalizeRepairRows(repairDates);
            repairUnits = normalizeRepairRows(repairUnits);
            emblemColor = emblemColor & 0xFFFFFF;
            endNumbers = normalizeEndNumbers(endNumbers);
        }

        private static String cleanField(String raw) {
            if (raw == null) return "";
            String cleaned = ITrainsPresets.clean(raw, MAX_FIELD_LEN).trim();
            return cleaned.length() > MAX_FIELD_LEN ? cleaned.substring(0, MAX_FIELD_LEN) : cleaned;
        }

        private static List<String> normalizeRepairRows(List<String> rows) {
            String[] out = new String[REPAIR_ROWS];
            Arrays.fill(out, "");
            if (rows != null) {
                for (int i = 0; i < Math.min(REPAIR_ROWS, rows.size()); i++) {
                    out[i] = cleanField(rows.get(i));
                }
            }
            return List.of(out);
        }

        private static List<String> normalizeEndNumbers(List<String> nums) {
            if (nums == null || nums.isEmpty()) return List.of();
            int cap = Math.min(MAX_END_FACES, nums.size());
            List<String> copy = new ArrayList<>(cap);
            for (int i = 0; i < cap; i++) {
                copy.add(cleanField(nums.get(i)));
            }
            return List.copyOf(copy);
        }

        public EndFace25gData sanitized() {
            return this;
        }

        public String endNumberFor(int index) {
            return index >= 0 && index < endNumbers.size() ? endNumbers.get(index) : "";
        }

        /** Merges a saved template onto the current carriage's discovered end-face count. */
        public EndFace25gData mergeTemplateOntoCurrent(EndFace25gData template) {
            if (template == null) return this;
            List<String> mergedEnds;
            if (this.endNumbers.isEmpty()) {
                mergedEnds = template.endNumbers;
            } else {
                List<String> next = new ArrayList<>(this.endNumbers.size());
                for (int i = 0; i < this.endNumbers.size(); i++) {
                    next.add(i < template.endNumbers.size() ? template.endNumbers.get(i) : this.endNumbers.get(i));
                }
                mergedEnds = next;
            }
            return new EndFace25gData(
                    template.depot, template.capacity, template.tareWeight, template.loadWeight,
                    template.totalLength, template.conversionLength,
                    template.repairDates, template.repairUnits, template.emblemColor, mergedEnds
            );
        }

        /** Builds the Z0 {@link CouplerCellData.EndFace25gMarkingsData} payload for the given end-face slot. */
        public CouplerCellData.EndFace25gMarkingsData toMarkingsData(int endIndex) {
            return new CouplerCellData.EndFace25gMarkingsData(
                    depot,
                    capacity,
                    tareWeight,
                    loadWeight,
                    totalLength,
                    conversionLength,
                    endNumberFor(endIndex),
                    repairDates,
                    repairUnits,
                    emblemColor
            );
        }

        /**
         * Reconstructs {@link EndFace25gData} from ordered per-endface Z0 payloads on a carriage
         * (null elements indicate end-faces without authored markings yet).
         */
        public static EndFace25gData fromMarkingsData(List<CouplerCellData.EndFace25gMarkingsData> markingsList) {
            if (markingsList == null || markingsList.isEmpty()) return DEFAULT;
            CouplerCellData.EndFace25gMarkingsData primary = null;
            int cap = Math.min(MAX_END_FACES, markingsList.size());
            List<String> ends = new ArrayList<>(cap);
            for (int i = 0; i < cap; i++) {
                CouplerCellData.EndFace25gMarkingsData m = markingsList.get(i);
                if (primary == null && m != null) {
                    primary = m;
                }
                ends.add(m != null ? m.endNumber() : "");
            }
            if (primary == null) {
                return new EndFace25gData(
                        "", "", "", "", "", "",
                        List.of("", "", "", "", ""),
                        List.of("", "", "", "", ""),
                        DEFAULT_RED, ends
                );
            }
            return new EndFace25gData(
                    primary.depot(),
                    primary.capacity(),
                    primary.tareWeight(),
                    primary.loadWeight(),
                    primary.totalLength(),
                    primary.conversionLength(),
                    primary.repairDates(),
                    primary.repairUnits(),
                    primary.emblemColor(),
                    ends
            );
        }
    }

    // ---- 10. Brush-toggleable carriage appearance variants (int mid25zType 0..2, int window25zType 0..1) ----

    public record AppearanceData(
            boolean applyMid25z,
            int mid25zType,
            boolean applyWindow25z,
            int window25zType,
            boolean applySs7dCarport,
            boolean ss7dCarportAlternate
    ) {
        public static final int MIN_MID_25Z_TYPE = 0;
        public static final int MAX_MID_25Z_TYPE = 2;
        public static final int MIN_WINDOW_25Z_TYPE = 0;
        public static final int MAX_WINDOW_25Z_TYPE = 1;

        public static final AppearanceData DEFAULT = new AppearanceData(
                false, 0, false, 0, false, false);

        public AppearanceData {
            mid25zType = Math.max(MIN_MID_25Z_TYPE, Math.min(MAX_MID_25Z_TYPE, mid25zType));
            window25zType = Math.max(MIN_WINDOW_25Z_TYPE, Math.min(MAX_WINDOW_25Z_TYPE, window25zType));
        }

        public AppearanceData sanitized() {
            return this;
        }
    }

    // ---- 11. Per-bogey independent settings (longitudinal -8..8 & reverse) ----

    public record BogeyEntryData(
            int longitudinal,
            boolean reversed,
            String sideKey,
            boolean nearest
    ) {
        public static final int MIN_LONGITUDINAL = BogeyCellData.MIN_LONGITUDINAL;
        public static final int MAX_LONGITUDINAL = BogeyCellData.MAX_LONGITUDINAL;

        public static final BogeyEntryData DEFAULT = new BogeyEntryData(0, false, "", false);

        public BogeyEntryData {
            longitudinal = Math.max(MIN_LONGITUDINAL, Math.min(MAX_LONGITUDINAL, longitudinal));
            sideKey = sanitizeSideKey(sideKey);
        }

        public BogeyEntryData sanitized() {
            return this;
        }

        public BogeyEntryData withLongitudinal(int value) {
            return new BogeyEntryData(value, reversed, sideKey, nearest);
        }

        public BogeyEntryData withReversed(boolean value) {
            return new BogeyEntryData(longitudinal, value, sideKey, nearest);
        }

        private static String sanitizeSideKey(String raw) {
            if (raw == null || raw.isEmpty()) return "";
            return switch (raw) {
                case "north", "south", "east", "west", "center" -> raw;
                default -> "";
            };
        }
    }

    // ---- 12. Unified carriage floor height (10..30) + per-bogey entries ----

    public record BogeyData(
            int floorHeight,
            List<BogeyEntryData> entries
    ) {
        public static final int MIN_HEIGHT = BogeyCellData.MIN_HEIGHT;
        public static final int DEFAULT_HEIGHT = BogeyCellData.DEFAULT_HEIGHT;
        public static final int ORIGINAL_HEIGHT = BogeyCellData.ORIGINAL_HEIGHT;
        public static final int MAX_HEIGHT = BogeyCellData.MAX_HEIGHT;
        public static final int MAX_BOGEYS = 16;

        public static final BogeyData DEFAULT = new BogeyData(DEFAULT_HEIGHT, List.of());

        public BogeyData {
            floorHeight = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, floorHeight));
            if (entries == null || entries.isEmpty()) {
                entries = List.of();
            } else {
                int cap = Math.min(MAX_BOGEYS, entries.size());
                List<BogeyEntryData> copy = new ArrayList<>(cap);
                for (int i = 0; i < cap; i++) {
                    BogeyEntryData entry = entries.get(i);
                    copy.add(entry == null ? BogeyEntryData.DEFAULT : entry.sanitized());
                }
                entries = List.copyOf(copy);
            }
        }

        public BogeyData sanitized() {
            return this;
        }

        public BogeyData withFloorHeight(int height) {
            return new BogeyData(height, entries);
        }

        public BogeyData withEntry(int index, BogeyEntryData updated) {
            if (index < 0 || index >= entries.size()) return this;
            List<BogeyEntryData> next = new ArrayList<>(entries);
            next.set(index, updated == null ? BogeyEntryData.DEFAULT : updated.sanitized());
            return new BogeyData(floorHeight, next);
        }

        /** Merges saved template bogey settings onto the current carriage's actual bogey slots. */
        public BogeyData mergeTemplateOntoCurrent(BogeyData template) {
            if (template == null) return this;
            List<BogeyEntryData> merged = new ArrayList<>(entries.size());
            for (int i = 0; i < entries.size(); i++) {
                BogeyEntryData cur = entries.get(i);
                if (i < template.entries.size()) {
                    BogeyEntryData tpl = template.entries.get(i);
                    merged.add(new BogeyEntryData(
                            tpl.longitudinal(),
                            tpl.reversed(),
                            cur.sideKey(),
                            cur.nearest()
                    ));
                } else {
                    merged.add(cur);
                }
            }
            return new BogeyData(template.floorHeight(), merged);
        }
    }
}
