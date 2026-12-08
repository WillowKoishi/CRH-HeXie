package willow.train.hexie.mc.neoforge1211.codec;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.mc.neoforge1211.signage.PanelText;
import willow.train.hexie.mc.neoforge1211.signage.PanelTypes;
import willow.train.hexie.mc.neoforge1211.signage.TrainPanelBlock;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PanelTextData;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageToolService;

/**
 * Outer-boundary MC 1.21.1 NBT &lt;-&gt; {@code :core} signage codec preserving 100% original
 * {@code H:\hexie} save keys verbatim across all 6 carriage signage BlockEntities,
 * {@code PassengerDisplayStateNbt}, CRH2A head number, SS7D number plate, and 25G DC600V end-face markings.
 */
public final class SignageNbtCodec {

    // ---- Exact legacy H:\hexie NBT keys ----

    public static final String[] CARRIAGE_TYPE_FIELD_KEYS = {"a", "b", "c", "d", "e"};
    public static final String KEY_CARRIAGE_TYPE_COLOR = "Color";

    public static final String KEY_CARRIAGE_NO_MESSAGE = "message";
    public static final String KEY_CARRIAGE_NO_LEFT = "left";
    public static final String KEY_CARRIAGE_NO_COLOR = "color";

    public static final String KEY_BOARD_TYPE = "type";
    public static final String KEY_BOARD_CONTENT_PREFIX = "content ";
    public static final String KEY_BOARD_BELT_COLOR = "beltColor";
    public static final String KEY_BOARD_TEXT_COLOR = "textColor";
    public static final String KEY_BOARD_PINYIN_COLOR = "pinyinColor";
    public static final String KEY_BOARD_X_OFFSET = "x_offset";

    public static final String KEY_SPEED_CONTENT = "content";
    public static final String KEY_SPEED_COLOR = "color";
    public static final String KEY_SPEED_X_OFFSET = "x_offset";
    public static final String KEY_SPEED_Y_OFFSET = "y_offset";
    public static final String KEY_SPEED_X_REVERT = "x_revert";
    public static final String KEY_SPEED_Y_REVERT = "y_revert";

    public static final String KEY_PASSENGER_CARRIAGE_NUMBER = PassengerCarriageNumber.TAG;

    public static final String KEY_MARKING_EMU_PREFIX = "CarriageMarking";
    public static final String KEY_MARKING_S25_PREFIX = "CarriageMarking25_";
    public static final String KEY_MARKING_STYLE = "CarriageMarkingStyle";
    public static final String KEY_MARKING_COLOR = "CarriageMarkingColor";
    public static final String KEY_DESCRIPTION_LEFT = "DescriptionLeft";
    public static final String KEY_MARKING_SLOT = "CarriageMarkingSlot";
    public static final String KEY_HARMONY_LOGOS = "HarmonyLogos";
    public static final String KEY_PANEL_TEXT_PREFIX = "PanelText";

    public static final String KEY_PANEL_TEXT_TEXT = "Text";
    public static final String KEY_PANEL_TEXT_FONT_SIZE = "FontSize";
    public static final String KEY_PANEL_TEXT_LEGACY_SIZE = "Size";
    public static final String KEY_PANEL_TEXT_X = "X";
    public static final String KEY_PANEL_TEXT_Y = "Y";
    public static final String KEY_PANEL_TEXT_FONT = "Font";
    public static final String KEY_PANEL_TEXT_SPACING = "Spacing";

    public static final String KEY_DISPLAY_TRAIN_NUMBER = "TrainNumber";
    public static final String KEY_DISPLAY_ORIGIN = "Origin";
    public static final String KEY_DISPLAY_DESTINATION = "Destination";
    public static final String KEY_DISPLAY_NEXT_STOP = "NextStop";

    public static final String KEY_HEAD_NUMBER = "HeadNumber";

    public static final String KEY_SS7D_NUMBER = "SS7DNumber";
    public static final String KEY_SS7D_BUREAU = "SS7DBureau";
    public static final String KEY_SS7D_DEPOT = "SS7DDepot";
    public static final String KEY_SS7D_DEPOT_VISIBLE = "SS7DDepotVisible";
    public static final String KEY_SS7D_SECOND_END = "SS7DSecondEnd";

    public static final String KEY_END_FACE_MARKINGS = SignDataModels.EndFace25gMarkings.NBT_KEY;
    public static final String KEY_ENDFACE_DEPOT = "Depot";
    public static final String KEY_ENDFACE_CAPACITY = "Capacity";
    public static final String KEY_ENDFACE_TARE_WEIGHT = "TareWeight";
    public static final String KEY_ENDFACE_LOAD_WEIGHT = "LoadWeight";
    public static final String KEY_ENDFACE_TOTAL_LENGTH = "TotalLength";
    public static final String KEY_ENDFACE_CONVERSION_LENGTH = "ConversionLength";
    public static final String KEY_ENDFACE_END_NUMBER = "EndNumber";
    public static final String KEY_ENDFACE_REPAIR_DATES = "RepairDates";
    public static final String KEY_ENDFACE_REPAIR_UNITS = "RepairUnits";
    public static final String KEY_ENDFACE_EMBLEM_COLOR = "EmblemColor";

    /** Legacy marking text limit matching {@code GroundStationSignEntity.clean} / {@code CRH2PartEntity}. */
    public static final int MAX_MARKING_FIELD_LENGTH = SignageCellData.GroundStationSign.MAX_TEXT;

    private static volatile boolean registeredWithPayloadCodec;

    private SignageNbtCodec() {}

    /**
     * Installs all 6 Z8 carriage signage sub-codecs onto {@link BlockEntityPayloadCodec} as the
     * authoritative MC NBT boundary codecs (leaving Z10 {@code ground_station_sign} to {@code StationNbtCodec}).
     */
    public static synchronized void registerWithPayloadCodec() {
        if (registeredWithPayloadCodec) return;
        registeredWithPayloadCodec = true;

        BlockEntityPayloadCodec.registerSubCodec(
                BlockEntityPayloadCodec.BE_CARRIAGE_TYPE_SIGN,
                SignageCellData.CarriageTypeSign.class,
                new BlockEntityPayloadCodec.PayloadSubCodec<>() {
                    @Override
                    public SignageCellData.CarriageTypeSign read(
                            CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                        return readCarriageTypeSignCellData(tag, state);
                    }

                    @Override
                    public void write(
                            CompoundTag target, SignageCellData.CarriageTypeSign payload,
                            @Nullable BlockState state, @Nullable BlockPos pos) {
                        writeCarriageTypeSign(target, payload);
                    }
                });

        BlockEntityPayloadCodec.registerSubCodec(
                BlockEntityPayloadCodec.BE_CARRIAGE_NO_SIGN,
                SignageCellData.CarriageNoSign.class,
                new BlockEntityPayloadCodec.PayloadSubCodec<>() {
                    @Override
                    public SignageCellData.CarriageNoSign read(
                            CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                        return readCarriageNoSignCellData(tag);
                    }

                    @Override
                    public void write(
                            CompoundTag target, SignageCellData.CarriageNoSign payload,
                            @Nullable BlockState state, @Nullable BlockPos pos) {
                        writeCarriageNoSign(target, payload);
                    }
                });

        BlockEntityPayloadCodec.registerSubCodec(
                BlockEntityPayloadCodec.BE_LAQUERED_BOARD,
                SignageCellData.LacqueredBoard.class,
                new BlockEntityPayloadCodec.PayloadSubCodec<>() {
                    @Override
                    public SignageCellData.LacqueredBoard read(
                            CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                        return readLacqueredBoardCellData(tag);
                    }

                    @Override
                    public void write(
                            CompoundTag target, SignageCellData.LacqueredBoard payload,
                            @Nullable BlockState state, @Nullable BlockPos pos) {
                        writeLacqueredBoard(target, payload);
                    }
                });

        BlockEntityPayloadCodec.registerSubCodec(
                BlockEntityPayloadCodec.BE_TRAIN_SPEED_SIGN,
                SignageCellData.TrainSpeedSign.class,
                new BlockEntityPayloadCodec.PayloadSubCodec<>() {
                    @Override
                    public SignageCellData.TrainSpeedSign read(
                            CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                        return readTrainSpeedSignCellData(tag);
                    }

                    @Override
                    public void write(
                            CompoundTag target, SignageCellData.TrainSpeedSign payload,
                            @Nullable BlockState state, @Nullable BlockPos pos) {
                        writeTrainSpeedSign(target, payload);
                    }
                });

        BlockEntityPayloadCodec.registerSubCodec(
                BlockEntityPayloadCodec.BE_CRH2A_PART,
                SignageCellData.VehicleMarkingPanel.class,
                new BlockEntityPayloadCodec.PayloadSubCodec<>() {
                    @Override
                    public SignageCellData.VehicleMarkingPanel read(
                            CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                        return readVehicleMarkingPanelCellData(tag, state);
                    }

                    @Override
                    public void write(
                            CompoundTag target, SignageCellData.VehicleMarkingPanel payload,
                            @Nullable BlockState state, @Nullable BlockPos pos) {
                        writeVehicleMarkingPanel(target, payload);
                    }
                });

        BlockEntityPayloadCodec.registerSubCodec(
                BlockEntityPayloadCodec.BE_PASSENGER_PANEL,
                SignageCellData.PassengerPanel.class,
                new BlockEntityPayloadCodec.PayloadSubCodec<>() {
                    @Override
                    public SignageCellData.PassengerPanel read(
                            CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                        return readPassengerPanelCellData(tag);
                    }

                    @Override
                    public void write(
                            CompoundTag target, SignageCellData.PassengerPanel payload,
                            @Nullable BlockState state, @Nullable BlockPos pos) {
                        writePassengerPanel(target, payload);
                    }
                });
    }

    // =========================================================================
    // 1. CarriageTypeSign (keys: "a".."e", "Color")
    // =========================================================================

    public static int defaultCarriageTypeColor(@Nullable BlockState state) {
        if (state == null) {
            return SignTypography.YELLOW;
        }
        if (state.hasProperty(TrainPanelBlock.TYPE)) {
            PanelTypes type = state.getValue(TrainPanelBlock.TYPE);
            return switch (type) {
                case P25B, P25BM -> SignTypography.YELLOW2;
                case P25G, P25GM -> SignTypography.RED;
                case P25ZA, P25ZB, P25ZC -> SignTypography.BLUE2;
                case P25TA, P25TB, P25TM -> SignTypography.BLUE3;
                case P25KA, P25KB, P25KC, P25KM -> SignTypography.BLUE;
                default -> SignTypography.YELLOW;
            };
        }
        String typeVal = stringPropertyByName(state, "type");
        if (typeVal == null) {
            return SignTypography.YELLOW;
        }
        return switch (typeVal.toUpperCase(Locale.ROOT)) {
            case "P25B", "P25BM" -> SignTypography.YELLOW2;
            case "P25G", "P25GM" -> SignTypography.RED;
            case "P25ZA", "P25ZB", "P25ZC" -> SignTypography.BLUE2;
            case "P25TA", "P25TB", "P25TM" -> SignTypography.BLUE3;
            case "P25KA", "P25KB", "P25KC", "P25KM" -> SignTypography.BLUE;
            default -> SignTypography.YELLOW;
        };
    }

    public static SignageCellData.CarriageTypeSign readCarriageTypeSignCellData(
            @Nullable CompoundTag tag, @Nullable BlockState state) {
        int defaultColor = defaultCarriageTypeColor(state);
        String[] fields = SignageCellData.CarriageTypeSign.DEFAULT_FIELDS.toArray(String[]::new);
        if (tag == null) {
            return new SignageCellData.CarriageTypeSign(List.of(fields), defaultColor);
        }
        int color = tag.contains(KEY_CARRIAGE_TYPE_COLOR)
                ? (tag.getInt(KEY_CARRIAGE_TYPE_COLOR) & 0xFFFFFF)
                : defaultColor;
        for (int i = 0; i < CARRIAGE_TYPE_FIELD_KEYS.length; i++) {
            String key = CARRIAGE_TYPE_FIELD_KEYS[i];
            if (tag.contains(key)) {
                fields[i] = tag.getString(key);
            }
        }
        return new SignageCellData.CarriageTypeSign(List.of(fields), color);
    }

    public static SignDataModels.CarriageTypeSign readCarriageTypeSign(
            @Nullable CompoundTag tag, @Nullable BlockState state) {
        boolean mirrored = state != null
                && state.hasProperty(TrainPanelBlock.MIRROR)
                && state.getValue(TrainPanelBlock.MIRROR);
        return SignageToolService.fromCellData(readCarriageTypeSignCellData(tag, state), mirrored);
    }

    public static void writeCarriageTypeSign(CompoundTag tag, SignageCellData.CarriageTypeSign data) {
        Objects.requireNonNull(tag, "tag");
        SignageCellData.CarriageTypeSign d = data != null ? data : SignageCellData.CarriageTypeSign.DEFAULT;
        for (int i = 0; i < CARRIAGE_TYPE_FIELD_KEYS.length; i++) {
            tag.putString(CARRIAGE_TYPE_FIELD_KEYS[i], d.fields().get(i));
        }
        tag.putInt(KEY_CARRIAGE_TYPE_COLOR, d.color() & 0xFFFFFF);
    }

    public static void writeCarriageTypeSign(CompoundTag tag, SignDataModels.CarriageTypeSign model) {
        writeCarriageTypeSign(tag, SignageToolService.toCellData(
                model != null ? model : SignDataModels.CarriageTypeSign.DEFAULT));
    }

    public static void writeCarriageTypeSign(CompoundTag tag, String[] fields, int color) {
        Objects.requireNonNull(tag, "tag");
        for (int i = 0; i < CARRIAGE_TYPE_FIELD_KEYS.length; i++) {
            String value = fields != null && i < fields.length && fields[i] != null ? fields[i] : "";
            tag.putString(CARRIAGE_TYPE_FIELD_KEYS[i], value);
        }
        tag.putInt(KEY_CARRIAGE_TYPE_COLOR, color & 0xFFFFFF);
    }

    // =========================================================================
    // 2. CarriageNoSign (keys: "message", "left", "color")
    // =========================================================================

    public static SignageCellData.CarriageNoSign readCarriageNoSignCellData(@Nullable CompoundTag tag) {
        if (tag == null) {
            return SignageCellData.CarriageNoSign.DEFAULT;
        }
        String message = tag.contains(KEY_CARRIAGE_NO_MESSAGE)
                ? tag.getString(KEY_CARRIAGE_NO_MESSAGE)
                : SignageCellData.CarriageNoSign.DEFAULT.message();
        // Exact H:\hexie key: "left" (NOT "open"), default true when absent
        boolean left = !tag.contains(KEY_CARRIAGE_NO_LEFT) || tag.getBoolean(KEY_CARRIAGE_NO_LEFT);
        int color = tag.contains(KEY_CARRIAGE_NO_COLOR)
                ? (tag.getInt(KEY_CARRIAGE_NO_COLOR) & 0xFFFFFF)
                : SignTypography.RED;
        return new SignageCellData.CarriageNoSign(message, left, color);
    }

    public static SignDataModels.CarriageNoSign readCarriageNoSign(@Nullable CompoundTag tag) {
        return SignageToolService.fromCellData(readCarriageNoSignCellData(tag));
    }

    public static void writeCarriageNoSign(CompoundTag tag, SignageCellData.CarriageNoSign data) {
        Objects.requireNonNull(tag, "tag");
        SignageCellData.CarriageNoSign d = data != null ? data : SignageCellData.CarriageNoSign.DEFAULT;
        tag.putString(KEY_CARRIAGE_NO_MESSAGE, d.message());
        tag.putBoolean(KEY_CARRIAGE_NO_LEFT, d.leftSide());
        tag.putInt(KEY_CARRIAGE_NO_COLOR, d.color() & 0xFFFFFF);
    }

    public static void writeCarriageNoSign(CompoundTag tag, SignDataModels.CarriageNoSign model) {
        writeCarriageNoSign(tag, SignageToolService.toCellData(
                model != null ? model : SignDataModels.CarriageNoSign.DEFAULT));
    }

    public static void writeCarriageNoSign(CompoundTag tag, String message, boolean leftSide, int color) {
        Objects.requireNonNull(tag, "tag");
        tag.putString(KEY_CARRIAGE_NO_MESSAGE, message == null ? "" : message);
        tag.putBoolean(KEY_CARRIAGE_NO_LEFT, leftSide);
        tag.putInt(KEY_CARRIAGE_NO_COLOR, color & 0xFFFFFF);
    }

    // =========================================================================
    // 3. LacqueredBoard (keys: "type", "content 0".."content 15", "beltColor", "textColor", "pinyinColor", "x_offset")
    // =========================================================================

    public static SignageCellData.LacqueredBoard readLacqueredBoardCellData(@Nullable CompoundTag tag) {
        if (tag == null) {
            return SignageCellData.LacqueredBoard.DEFAULT;
        }
        int type = tag.getInt(KEY_BOARD_TYPE);
        String[] messages = new String[SignageCellData.LacqueredBoard.SLOT_COUNT];
        Arrays.fill(messages, "");
        for (int i = 0; i < messages.length; i++) {
            String key = KEY_BOARD_CONTENT_PREFIX + i;
            if (tag.contains(key)) {
                messages[i] = tag.getString(key);
            }
        }
        int beltColor = tag.contains(KEY_BOARD_BELT_COLOR)
                ? (tag.getInt(KEY_BOARD_BELT_COLOR) & 0xFFFFFF)
                : SignageCellData.LacqueredBoard.DEFAULT_BELT_COLOR;
        int textColor = tag.contains(KEY_BOARD_TEXT_COLOR)
                ? (tag.getInt(KEY_BOARD_TEXT_COLOR) & 0xFFFFFF)
                : SignageCellData.LacqueredBoard.DEFAULT_TEXT_COLOR;
        int pinyinColor = tag.contains(KEY_BOARD_PINYIN_COLOR)
                ? (tag.getInt(KEY_BOARD_PINYIN_COLOR) & 0xFFFFFF)
                : SignageCellData.LacqueredBoard.DEFAULT_PINYIN_COLOR;
        double rawOffset = tag.contains(KEY_BOARD_X_OFFSET)
                ? tag.getDouble(KEY_BOARD_X_OFFSET)
                : SignageCellData.LacqueredBoard.DEFAULT_X_OFFSET;
        double xOffset = Double.isFinite(rawOffset) ? rawOffset : SignageCellData.LacqueredBoard.DEFAULT_X_OFFSET;
        return new SignageCellData.LacqueredBoard(
                type, List.of(messages), xOffset, beltColor, textColor, pinyinColor);
    }

    public static SignDataModels.LacqueredBoard readLacqueredBoard(@Nullable CompoundTag tag) {
        return SignageToolService.fromCellData(readLacqueredBoardCellData(tag));
    }

    public static void writeLacqueredBoard(CompoundTag tag, SignageCellData.LacqueredBoard data) {
        Objects.requireNonNull(tag, "tag");
        SignageCellData.LacqueredBoard d = data != null ? data : SignageCellData.LacqueredBoard.DEFAULT;
        tag.putInt(KEY_BOARD_TYPE, d.boardType());
        for (int i = 0; i < SignageCellData.LacqueredBoard.SLOT_COUNT; i++) {
            tag.putString(KEY_BOARD_CONTENT_PREFIX + i, d.messages().get(i));
        }
        tag.putInt(KEY_BOARD_BELT_COLOR, d.beltColor() & 0xFFFFFF);
        tag.putInt(KEY_BOARD_TEXT_COLOR, d.textColor() & 0xFFFFFF);
        tag.putInt(KEY_BOARD_PINYIN_COLOR, d.pinyinColor() & 0xFFFFFF);
        tag.putDouble(KEY_BOARD_X_OFFSET, Double.isFinite(d.xOffset()) ? d.xOffset() : 0.0);
    }

    public static void writeLacqueredBoard(CompoundTag tag, SignDataModels.LacqueredBoard model) {
        writeLacqueredBoard(tag, SignageToolService.toCellData(
                model != null ? model : SignDataModels.LacqueredBoard.DEFAULT));
    }

    // =========================================================================
    // 4. TrainSpeedSign (keys: "content", "color", "x_offset", "y_offset", "x_revert", "y_revert")
    // =========================================================================

    public static SignageCellData.TrainSpeedSign readTrainSpeedSignCellData(@Nullable CompoundTag tag) {
        if (tag == null) {
            return SignageCellData.TrainSpeedSign.DEFAULT;
        }
        String content = tag.contains(KEY_SPEED_CONTENT)
                ? tag.getString(KEY_SPEED_CONTENT)
                : SignageCellData.TrainSpeedSign.DEFAULT_CONTENT;
        int color = tag.contains(KEY_SPEED_COLOR)
                ? (tag.getInt(KEY_SPEED_COLOR) & 0xFFFFFF)
                : SignTypography.RED;
        float rawX = tag.contains(KEY_SPEED_X_OFFSET) ? tag.getFloat(KEY_SPEED_X_OFFSET) : 0f;
        float rawY = tag.contains(KEY_SPEED_Y_OFFSET) ? tag.getFloat(KEY_SPEED_Y_OFFSET) : 0f;
        boolean xRevert = tag.contains(KEY_SPEED_X_REVERT) && tag.getBoolean(KEY_SPEED_X_REVERT);
        boolean yRevert = tag.contains(KEY_SPEED_Y_REVERT) && tag.getBoolean(KEY_SPEED_Y_REVERT);
        return new SignageCellData.TrainSpeedSign(
                content, color, Float.isFinite(rawX) ? rawX : 0f, Float.isFinite(rawY) ? rawY : 0f, xRevert, yRevert);
    }

    public static SignDataModels.TrainSpeedSign readTrainSpeedSign(@Nullable CompoundTag tag) {
        return SignageToolService.fromCellData(readTrainSpeedSignCellData(tag));
    }

    public static void writeTrainSpeedSign(CompoundTag tag, SignageCellData.TrainSpeedSign data) {
        Objects.requireNonNull(tag, "tag");
        SignageCellData.TrainSpeedSign d = data != null ? data : SignageCellData.TrainSpeedSign.DEFAULT;
        tag.putString(KEY_SPEED_CONTENT, d.content());
        tag.putInt(KEY_SPEED_COLOR, d.color() & 0xFFFFFF);
        tag.putFloat(KEY_SPEED_X_OFFSET, Float.isFinite(d.xOffset()) ? d.xOffset() : 0f);
        tag.putFloat(KEY_SPEED_Y_OFFSET, Float.isFinite(d.yOffset()) ? d.yOffset() : 0f);
        tag.putBoolean(KEY_SPEED_X_REVERT, d.xRevert());
        tag.putBoolean(KEY_SPEED_Y_REVERT, d.yRevert());
    }

    public static void writeTrainSpeedSign(CompoundTag tag, SignDataModels.TrainSpeedSign model) {
        writeTrainSpeedSign(tag, SignageToolService.toCellData(
                model != null ? model : SignDataModels.TrainSpeedSign.DEFAULT));
    }

    // =========================================================================
    // 5. PassengerCarriageNumber & PassengerPanel (key: "PassengerCarriageNumber")
    // =========================================================================

    public static String readPassengerCarriageNumber(@Nullable CompoundTag tag) {
        return tag == null ? "" : PassengerCarriageNumber.clean(tag.getString(KEY_PASSENGER_CARRIAGE_NUMBER));
    }

    public static void writePassengerCarriageNumber(CompoundTag tag, @Nullable String value) {
        Objects.requireNonNull(tag, "tag");
        String clean = PassengerCarriageNumber.clean(value);
        if (clean.isEmpty()) {
            tag.remove(KEY_PASSENGER_CARRIAGE_NUMBER);
        } else {
            tag.putString(KEY_PASSENGER_CARRIAGE_NUMBER, clean);
        }
    }

    public static SignageCellData.PassengerPanel readPassengerPanelCellData(@Nullable CompoundTag tag) {
        return new SignageCellData.PassengerPanel(readPassengerCarriageNumber(tag));
    }

    public static void writePassengerPanel(CompoundTag tag, SignageCellData.PassengerPanel data) {
        writePassengerCarriageNumber(tag, data != null ? data.carriageNumber() : "");
    }

    // =========================================================================
    // 6. PanelText (keys: "Text", "FontSize" | legacy "Size"/4f, "X", "Y", "Font", "Spacing")
    // =========================================================================

    public static SignageCellData.PanelTextRecord readPanelTextRecord(@Nullable CompoundTag tag) {
        if (tag == null) {
            return SignageCellData.PanelTextRecord.EMPTY;
        }
        float size = PanelTextData.resolveFontSize(
                tag.contains(KEY_PANEL_TEXT_FONT_SIZE),
                tag.getFloat(KEY_PANEL_TEXT_FONT_SIZE),
                tag.getInt(KEY_PANEL_TEXT_LEGACY_SIZE));
        return new SignageCellData.PanelTextRecord(
                tag.getString(KEY_PANEL_TEXT_TEXT),
                size,
                tag.getInt(KEY_PANEL_TEXT_X),
                tag.getInt(KEY_PANEL_TEXT_Y),
                tag.getString(KEY_PANEL_TEXT_FONT),
                tag.getInt(KEY_PANEL_TEXT_SPACING));
    }

    public static PanelTextData readPanelTextData(@Nullable CompoundTag tag) {
        return SignageToolService.fromPanelTextRecord(readPanelTextRecord(tag));
    }

    public static PanelText readPanelText(@Nullable CompoundTag tag) {
        SignageCellData.PanelTextRecord rec = readPanelTextRecord(tag);
        return new PanelText(rec.text(), rec.size(), rec.x(), rec.y(), rec.font(), rec.spacing());
    }

    public static CompoundTag writePanelTextRecord(SignageCellData.PanelTextRecord rec) {
        SignageCellData.PanelTextRecord safe = rec != null ? rec : SignageCellData.PanelTextRecord.EMPTY;
        CompoundTag out = new CompoundTag();
        out.putString(KEY_PANEL_TEXT_TEXT, safe.text());
        out.putFloat(KEY_PANEL_TEXT_FONT_SIZE, safe.size());
        out.putInt(KEY_PANEL_TEXT_X, safe.x());
        out.putInt(KEY_PANEL_TEXT_Y, safe.y());
        out.putString(KEY_PANEL_TEXT_FONT, safe.font());
        out.putInt(KEY_PANEL_TEXT_SPACING, safe.spacing());
        return out;
    }

    public static CompoundTag writePanelTextData(PanelTextData data) {
        return writePanelTextRecord(SignageToolService.toPanelTextRecord(data));
    }

    public static CompoundTag writePanelText(PanelText label) {
        PanelText safe = label != null ? label : PanelText.EMPTY;
        return writePanelTextRecord(new SignageCellData.PanelTextRecord(
                safe.text(), safe.size(), safe.x(), safe.y(), safe.font(), safe.spacing()));
    }

    // =========================================================================
    // 7. VehicleMarkingPanel (CRH2PartEntity — all exact legacy keys & fallbacks)
    // =========================================================================

    public static SignageCellData.VehicleMarkingPanel readVehicleMarkingPanelCellData(
            @Nullable CompoundTag tag, @Nullable BlockState state) {
        SignageCellData.MarkingStyle defaultStyle = defaultMarkingStyle(state);
        int defaultColor = defaultMarkingColor(state);
        if (tag == null) {
            return new SignageCellData.VehicleMarkingPanel(
                    "", List.of("", "", ""), List.of("", "", "", "", ""),
                    defaultStyle, defaultColor, false, 0, 0, 0,
                    SignageCellData.PanelTextRecord.EMPTY, SignageCellData.PanelTextRecord.EMPTY);
        }

        String carriageNumber = readPassengerCarriageNumber(tag);

        String[] emuFields = new String[SignageCellData.VehicleMarkingPanel.EMU_FIELD_COUNT];
        boolean hasLegacyText = false;
        for (int i = 0; i < emuFields.length; i++) {
            emuFields[i] = SignTypography.clean(tag.getString(KEY_MARKING_EMU_PREFIX + i), MAX_MARKING_FIELD_LENGTH);
            if (!emuFields[i].isBlank()) hasLegacyText = true;
        }

        String[] series25Fields = new String[SignageCellData.VehicleMarkingPanel.SERIES25_FIELD_COUNT];
        boolean hasSeries25Text = false;
        for (int i = 0; i < series25Fields.length; i++) {
            String key = KEY_MARKING_S25_PREFIX + i;
            series25Fields[i] = tag.contains(key, Tag.TAG_STRING)
                    ? SignTypography.clean(tag.getString(key), MAX_MARKING_FIELD_LENGTH)
                    : "";
            if (!series25Fields[i].isBlank()) hasSeries25Text = true;
        }

        SignageCellData.MarkingStyle style;
        if (tag.contains(KEY_MARKING_STYLE, Tag.TAG_STRING)) {
            style = SignageCellData.MarkingStyle.fromName(tag.getString(KEY_MARKING_STYLE), defaultStyle);
        } else if (hasLegacyText) {
            style = SignageCellData.MarkingStyle.EMU_3;
        } else if (hasSeries25Text) {
            style = SignageCellData.MarkingStyle.SERIES_25;
        } else {
            style = defaultStyle;
        }

        int color;
        if (tag.contains(KEY_MARKING_COLOR, Tag.TAG_ANY_NUMERIC)) {
            color = tag.getInt(KEY_MARKING_COLOR) & 0xFFFFFF;
        } else {
            color = hasLegacyText && !hasSeries25Text ? SignTypography.EMU_DARK : defaultColor;
        }

        boolean descriptionLeft = tag.getBoolean(KEY_DESCRIPTION_LEFT);
        int markingSlot = Math.clamp(tag.getInt(KEY_MARKING_SLOT), 0, 1);

        int[] logos = tag.getIntArray(KEY_HARMONY_LOGOS);
        int h0 = logos.length > 0 && logos[0] >= 1 && logos[0] <= 2 ? logos[0] : 0;
        int h1 = logos.length > 1 && logos[1] >= 1 && logos[1] <= 2 ? logos[1] : 0;

        SignageCellData.PanelTextRecord label0 = tag.contains(KEY_PANEL_TEXT_PREFIX + 0, Tag.TAG_COMPOUND)
                ? readPanelTextRecord(tag.getCompound(KEY_PANEL_TEXT_PREFIX + 0))
                : SignageCellData.PanelTextRecord.EMPTY;
        SignageCellData.PanelTextRecord label1 = tag.contains(KEY_PANEL_TEXT_PREFIX + 1, Tag.TAG_COMPOUND)
                ? readPanelTextRecord(tag.getCompound(KEY_PANEL_TEXT_PREFIX + 1))
                : SignageCellData.PanelTextRecord.EMPTY;

        return new SignageCellData.VehicleMarkingPanel(
                carriageNumber, List.of(emuFields), List.of(series25Fields),
                style, color, descriptionLeft, markingSlot, h0, h1, label0, label1);
    }

    public static SignDataModels.VehicleMarkingData readVehicleMarkingData(
            @Nullable CompoundTag tag, @Nullable BlockState state) {
        return SignageToolService.fromCellData(readVehicleMarkingPanelCellData(tag, state));
    }

    public static void writeVehicleMarkingPanel(
            CompoundTag target, SignageCellData.VehicleMarkingPanel data) {
        Objects.requireNonNull(target, "target");
        SignageCellData.VehicleMarkingPanel d =
                data != null ? data : SignageCellData.VehicleMarkingPanel.DEFAULT;
        writePassengerCarriageNumber(target, d.carriageNumber());
        for (int i = 0; i < SignageCellData.VehicleMarkingPanel.EMU_FIELD_COUNT; i++) {
            target.putString(KEY_MARKING_EMU_PREFIX + i, d.fields().get(i));
        }
        for (int i = 0; i < SignageCellData.VehicleMarkingPanel.SERIES25_FIELD_COUNT; i++) {
            target.putString(KEY_MARKING_S25_PREFIX + i, d.series25Fields().get(i));
        }
        target.putString(KEY_MARKING_STYLE, d.markingStyle().serializedName());
        target.putInt(KEY_MARKING_COLOR, d.markingColor() & 0xFFFFFF);
        target.putBoolean(KEY_DESCRIPTION_LEFT, d.descriptionLeft());
        target.putInt(KEY_MARKING_SLOT, d.markingSlot());
        target.putIntArray(KEY_HARMONY_LOGOS, new int[]{d.harmony0(), d.harmony1()});
        writeOptionalPanelText(target, KEY_PANEL_TEXT_PREFIX + 0, d.label0());
        writeOptionalPanelText(target, KEY_PANEL_TEXT_PREFIX + 1, d.label1());
    }

    public static void writeVehicleMarkingData(CompoundTag target, SignDataModels.VehicleMarkingData model) {
        writeVehicleMarkingPanel(target, SignageToolService.toCellData(
                model != null ? model : SignDataModels.VehicleMarkingData.EMPTY));
    }

    // =========================================================================
    // 8. PassengerDisplayStateNbt (keys: "TrainNumber", "Origin", "Destination", "NextStop",
    //    plus optional "PassengerCarriageNumber" when non-empty for lossless V3 round-trip)
    // =========================================================================

    public static CompoundTag writePassengerDisplayState(SignDataModels.PassengerDisplayInfo state) {
        SignDataModels.PassengerDisplayInfo s =
                state != null ? state : SignDataModels.PassengerDisplayInfo.EMPTY;
        CompoundTag tag = new CompoundTag();
        tag.putString(KEY_DISPLAY_TRAIN_NUMBER, s.trainNumber());
        tag.putString(KEY_DISPLAY_ORIGIN, s.origin());
        tag.putString(KEY_DISPLAY_DESTINATION, s.destination());
        tag.putString(KEY_DISPLAY_NEXT_STOP, s.nextStop());
        if (!s.carriageNumber().isEmpty()) {
            tag.putString(KEY_PASSENGER_CARRIAGE_NUMBER, s.carriageNumber());
        }
        return tag;
    }

    public static SignDataModels.PassengerDisplayInfo readPassengerDisplayState(@Nullable CompoundTag tag) {
        if (tag == null) {
            return SignDataModels.PassengerDisplayInfo.EMPTY;
        }
        String carriageNo = tag.contains(KEY_PASSENGER_CARRIAGE_NUMBER)
                ? tag.getString(KEY_PASSENGER_CARRIAGE_NUMBER)
                : "";
        return new SignDataModels.PassengerDisplayInfo(
                tag.getString(KEY_DISPLAY_TRAIN_NUMBER),
                tag.getString(KEY_DISPLAY_ORIGIN),
                tag.getString(KEY_DISPLAY_DESTINATION),
                tag.getString(KEY_DISPLAY_NEXT_STOP),
                carriageNo);
    }

    // =========================================================================
    // 9. CRH2A Head Number, SS7D Number Plate & 25G DC600V End-Face Markings
    // =========================================================================

    public static String readCrh2HeadNumber(@Nullable CompoundTag tag) {
        return tag == null ? "" : SignTypography.clean(tag.getString(KEY_HEAD_NUMBER), SignTypography.MAX_HEAD_NUMBER);
    }

    public static void writeCrh2HeadNumber(CompoundTag tag, @Nullable String number) {
        Objects.requireNonNull(tag, "tag");
        tag.putString(KEY_HEAD_NUMBER, SignTypography.clean(number, SignTypography.MAX_HEAD_NUMBER));
    }

    public static HeadCellData.Ss7dHead readSs7dHeadCellData(@Nullable CompoundTag tag) {
        if (tag == null) {
            return HeadCellData.Ss7dHead.DEFAULT;
        }
        String digits = tag.getString(KEY_SS7D_NUMBER);
        String bureau = tag.getString(KEY_SS7D_BUREAU);
        String depot = tag.getString(KEY_SS7D_DEPOT);
        boolean depotVisible = !tag.contains(KEY_SS7D_DEPOT_VISIBLE, Tag.TAG_BYTE)
                || tag.getBoolean(KEY_SS7D_DEPOT_VISIBLE);
        boolean secondEnd = tag.getBoolean(KEY_SS7D_SECOND_END);
        return new HeadCellData.Ss7dHead(digits, bureau, depot, depotVisible, secondEnd);
    }

    public static SignDataModels.Ss7dNumberPlate readSs7dNumberPlate(@Nullable CompoundTag tag) {
        return SignageToolService.fromHeadCellData(readSs7dHeadCellData(tag));
    }

    public static void writeSs7dHeadCellData(CompoundTag target, HeadCellData.Ss7dHead data) {
        Objects.requireNonNull(target, "target");
        HeadCellData.Ss7dHead d = data != null ? data : HeadCellData.Ss7dHead.DEFAULT;
        target.putString(KEY_SS7D_NUMBER, d.digits());
        target.putString(KEY_SS7D_BUREAU, d.bureau());
        target.putString(KEY_SS7D_DEPOT, d.depot());
        target.putBoolean(KEY_SS7D_DEPOT_VISIBLE, d.depotVisible());
        target.putBoolean(KEY_SS7D_SECOND_END, d.secondEnd());
    }

    public static void writeSs7dNumberPlate(CompoundTag target, SignDataModels.Ss7dNumberPlate plate) {
        writeSs7dHeadCellData(target, SignageToolService.toHeadCellData(
                plate != null ? plate : SignDataModels.Ss7dNumberPlate.DEFAULT));
    }

    public static CouplerCellData.EndFace25gMarkingsData readEndFace25gCellData(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return CouplerCellData.EndFace25gMarkingsData.DEFAULT;
        }
        int rows = CouplerCellData.EndFace25gMarkingsData.REPAIR_ROWS;
        String[] dates = new String[rows];
        String[] units = new String[rows];
        Arrays.fill(dates, "");
        Arrays.fill(units, "");
        ListTag dateList = tag.getList(KEY_ENDFACE_REPAIR_DATES, Tag.TAG_STRING);
        for (int i = 0; i < Math.min(rows, dateList.size()); i++) {
            dates[i] = dateList.getString(i);
        }
        ListTag unitList = tag.getList(KEY_ENDFACE_REPAIR_UNITS, Tag.TAG_STRING);
        for (int i = 0; i < Math.min(rows, unitList.size()); i++) {
            units[i] = unitList.getString(i);
        }
        int color = tag.contains(KEY_ENDFACE_EMBLEM_COLOR, Tag.TAG_INT)
                ? tag.getInt(KEY_ENDFACE_EMBLEM_COLOR)
                : CouplerCellData.EndFace25gMarkingsData.DEFAULT_RED;
        return new CouplerCellData.EndFace25gMarkingsData(
                tag.getString(KEY_ENDFACE_DEPOT),
                tag.getString(KEY_ENDFACE_CAPACITY),
                tag.getString(KEY_ENDFACE_TARE_WEIGHT),
                tag.getString(KEY_ENDFACE_LOAD_WEIGHT),
                tag.getString(KEY_ENDFACE_TOTAL_LENGTH),
                tag.getString(KEY_ENDFACE_CONVERSION_LENGTH),
                tag.getString(KEY_ENDFACE_END_NUMBER),
                List.of(dates),
                List.of(units),
                color);
    }

    public static SignDataModels.EndFace25gMarkings readEndFace25g(@Nullable CompoundTag tag) {
        return SignageToolService.fromEndFaceCellData(readEndFace25gCellData(tag));
    }

    public static SignDataModels.EndFace25gMarkings readEndFace25gFromCoupler(@Nullable CompoundTag couplerTag) {
        if (couplerTag == null || !couplerTag.contains(KEY_END_FACE_MARKINGS, Tag.TAG_COMPOUND)) {
            return SignDataModels.EndFace25gMarkings.DEFAULT;
        }
        return readEndFace25g(couplerTag.getCompound(KEY_END_FACE_MARKINGS));
    }

    public static CompoundTag writeEndFace25g(CouplerCellData.EndFace25gMarkingsData data) {
        CouplerCellData.EndFace25gMarkingsData d =
                data != null ? data : CouplerCellData.EndFace25gMarkingsData.DEFAULT;
        CompoundTag tag = new CompoundTag();
        tag.putString(KEY_ENDFACE_DEPOT, d.depot());
        tag.putString(KEY_ENDFACE_CAPACITY, d.capacity());
        tag.putString(KEY_ENDFACE_TARE_WEIGHT, d.tareWeight());
        tag.putString(KEY_ENDFACE_LOAD_WEIGHT, d.loadWeight());
        tag.putString(KEY_ENDFACE_TOTAL_LENGTH, d.totalLength());
        tag.putString(KEY_ENDFACE_CONVERSION_LENGTH, d.conversionLength());
        tag.putString(KEY_ENDFACE_END_NUMBER, d.endNumber());
        ListTag dates = new ListTag();
        for (String s : d.repairDates()) dates.add(StringTag.valueOf(s));
        tag.put(KEY_ENDFACE_REPAIR_DATES, dates);
        ListTag units = new ListTag();
        for (String s : d.repairUnits()) units.add(StringTag.valueOf(s));
        tag.put(KEY_ENDFACE_REPAIR_UNITS, units);
        tag.putInt(KEY_ENDFACE_EMBLEM_COLOR, d.emblemColor() & 0xFFFFFF);
        return tag;
    }

    public static CompoundTag writeEndFace25g(SignDataModels.EndFace25gMarkings markings) {
        return writeEndFace25g(SignageToolService.toEndFaceCellData(
                markings != null ? markings : SignDataModels.EndFace25gMarkings.DEFAULT));
    }

    public static CompoundTag writeEndFace25g(Carriage25Pack.EndFaceMarkings markings) {
        return writeEndFace25g(markings != null
                ? markings.toPayload()
                : CouplerCellData.EndFace25gMarkingsData.DEFAULT);
    }

    public static void writeEndFace25gIntoCoupler(
            CompoundTag couplerTag, @Nullable SignDataModels.EndFace25gMarkings markings) {
        Objects.requireNonNull(couplerTag, "couplerTag");
        if (markings == null) {
            couplerTag.remove(KEY_END_FACE_MARKINGS);
        } else {
            couplerTag.put(KEY_END_FACE_MARKINGS, writeEndFace25g(markings));
        }
    }

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    private static void writeOptionalPanelText(
            CompoundTag target, String key, @Nullable SignageCellData.PanelTextRecord rec) {
        if (rec == null || rec.text().isEmpty()) {
            target.remove(key);
        } else {
            target.put(key, writePanelTextRecord(rec));
        }
    }

    private static SignageCellData.MarkingStyle defaultMarkingStyle(@Nullable BlockState state) {
        if (state != null && state.getBlock() instanceof VehicleMarkingSurface surface) {
            return surface.defaultMarkingStyle() == PanelMarkingStyle.SERIES_25
                    ? SignageCellData.MarkingStyle.SERIES_25
                    : SignageCellData.MarkingStyle.EMU_3;
        }
        return SignageCellData.MarkingStyle.EMU_3;
    }

    private static int defaultMarkingColor(@Nullable BlockState state) {
        if (state != null && state.getBlock() instanceof VehicleMarkingSurface surface) {
            return surface.defaultMarkingColor() & 0xFFFFFF;
        }
        return SignTypography.EMU_DARK;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static @Nullable String stringPropertyByName(BlockState state, String name) {
        for (Property prop : state.getProperties()) {
            if (name.equals(prop.getName())) {
                return prop.getName(state.getValue(prop));
            }
        }
        return null;
    }
}
