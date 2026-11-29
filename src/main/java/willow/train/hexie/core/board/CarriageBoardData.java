package willow.train.hexie.core.board;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.util.general.ItemData;

/**
 * Pure L0 snapshot of all carriage lettering, color, electronic number, head plate,
 * and brush-toggleable appearance settings managed by the Carriage Management Board.
 */
public record CarriageBoardData(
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
        BogeyData bogey) {

    public static final String ITEM_TEMPLATE_KEY = "HexieCarriageBoardTemplate";

    public static final CarriageBoardData DEFAULT = new CarriageBoardData(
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
            BogeyData.DEFAULT);

    public CarriageBoardData {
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

    public CarriageBoardData sanitized() {
        return new CarriageBoardData(
                carriageType.sanitized(),
                lacqueredBoard.sanitized(),
                carriageNo.sanitized(),
                trainSpeed.sanitized(),
                modernMarking.sanitized(),
                panelText.sanitized(),
                electronicNumber.sanitized(),
                headNumber.sanitized(),
                endFace25g.sanitized(),
                appearance.sanitized(),
                bogey.sanitized());
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.put("CarriageType", carriageType.writeNbt());
        tag.put("LacqueredBoard", lacqueredBoard.writeNbt());
        tag.put("CarriageNo", carriageNo.writeNbt());
        tag.put("TrainSpeed", trainSpeed.writeNbt());
        tag.put("ModernMarking", modernMarking.writeNbt());
        tag.put("PanelText", panelText.writeNbt());
        tag.put("ElectronicNumber", electronicNumber.writeNbt());
        tag.put("HeadNumber", headNumber.writeNbt());
        tag.put("EndFace25g", endFace25g.writeNbt());
        tag.put("Appearance", appearance.writeNbt());
        tag.put("Bogey", bogey.writeNbt());
        return tag;
    }

    public static CarriageBoardData readNbt(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        return new CarriageBoardData(
                tag.contains("CarriageType", Tag.TAG_COMPOUND) ? CarriageTypeData.readNbt(tag.getCompound("CarriageType")) : CarriageTypeData.DEFAULT,
                tag.contains("LacqueredBoard", Tag.TAG_COMPOUND) ? LacqueredBoardData.readNbt(tag.getCompound("LacqueredBoard")) : LacqueredBoardData.DEFAULT,
                tag.contains("CarriageNo", Tag.TAG_COMPOUND) ? CarriageNoData.readNbt(tag.getCompound("CarriageNo")) : CarriageNoData.DEFAULT,
                tag.contains("TrainSpeed", Tag.TAG_COMPOUND) ? TrainSpeedData.readNbt(tag.getCompound("TrainSpeed")) : TrainSpeedData.DEFAULT,
                tag.contains("ModernMarking", Tag.TAG_COMPOUND) ? ModernMarkingData.readNbt(tag.getCompound("ModernMarking")) : ModernMarkingData.DEFAULT,
                tag.contains("PanelText", Tag.TAG_COMPOUND) ? PanelTextData.readNbt(tag.getCompound("PanelText")) : PanelTextData.DEFAULT,
                tag.contains("ElectronicNumber", Tag.TAG_COMPOUND) ? ElectronicNumberData.readNbt(tag.getCompound("ElectronicNumber")) : ElectronicNumberData.DEFAULT,
                tag.contains("HeadNumber", Tag.TAG_COMPOUND) ? HeadNumberData.readNbt(tag.getCompound("HeadNumber")) : HeadNumberData.DEFAULT,
                tag.contains("EndFace25g", Tag.TAG_COMPOUND) ? EndFace25gData.readNbt(tag.getCompound("EndFace25g")) : EndFace25gData.DEFAULT,
                tag.contains("Appearance", Tag.TAG_COMPOUND) ? AppearanceData.readNbt(tag.getCompound("Appearance")) : AppearanceData.DEFAULT,
                tag.contains("Bogey", Tag.TAG_COMPOUND) ? BogeyData.readNbt(tag.getCompound("Bogey")) : BogeyData.DEFAULT);
    }

    public void writeBuf(FriendlyByteBuf buf) {
        carriageType.writeBuf(buf);
        lacqueredBoard.writeBuf(buf);
        carriageNo.writeBuf(buf);
        trainSpeed.writeBuf(buf);
        modernMarking.writeBuf(buf);
        panelText.writeBuf(buf);
        electronicNumber.writeBuf(buf);
        headNumber.writeBuf(buf);
        endFace25g.writeBuf(buf);
        appearance.writeBuf(buf);
        bogey.writeBuf(buf);
    }

    public static CarriageBoardData readBuf(FriendlyByteBuf buf) {
        return new CarriageBoardData(
                CarriageTypeData.readBuf(buf),
                LacqueredBoardData.readBuf(buf),
                CarriageNoData.readBuf(buf),
                TrainSpeedData.readBuf(buf),
                ModernMarkingData.readBuf(buf),
                PanelTextData.readBuf(buf),
                ElectronicNumberData.readBuf(buf),
                HeadNumberData.readBuf(buf),
                EndFace25gData.readBuf(buf),
                AppearanceData.readBuf(buf),
                BogeyData.readBuf(buf));
    }

    public static boolean hasItemTemplate(ItemStack stack) {
        return stack != null && !stack.isEmpty() && ItemData.getTagElement(stack, ITEM_TEMPLATE_KEY) != null;
    }

    public static @Nullable CarriageBoardData readItemTemplate(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CompoundTag tag = ItemData.getTagElement(stack, ITEM_TEMPLATE_KEY);
        return tag == null ? null : readNbt(tag);
    }

    public static void writeItemTemplate(ItemStack stack, CarriageBoardData data) {
        if (stack == null || stack.isEmpty() || data == null) return;
        ItemData.setTagElement(stack, ITEM_TEMPLATE_KEY, data.sanitized().writeNbt());
    }

    public record CarriageTypeData(
            String typeChs,
            String typePinyin,
            String typeAbbr,
            String subType,
            String number,
            int color,
            boolean applyMirror,
            boolean mirror) {

        public static final CarriageTypeData DEFAULT = new CarriageTypeData(
                "", "", "", "", "", CarriageBoardPresets.YELLOW, false, false);

        public CarriageTypeData sanitized() {
            return new CarriageTypeData(
                    CarriageBoardPresets.clean(typeChs, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(typePinyin, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(typeAbbr, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(subType, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(number, CarriageBoardPresets.MAX_SIGN_TEXT),
                    color & 0xFFFFFF,
                    applyMirror,
                    mirror);
        }

        public String[] toMessages() {
            return new String[] { typeChs, typePinyin, typeAbbr, subType, number };
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("a", typeChs);
            tag.putString("b", typePinyin);
            tag.putString("c", typeAbbr);
            tag.putString("d", subType);
            tag.putString("e", number);
            tag.putInt("Color", color);
            tag.putBoolean("ApplyMirror", applyMirror);
            tag.putBoolean("Mirror", mirror);
            return tag;
        }

        public static CarriageTypeData readNbt(CompoundTag tag) {
            return new CarriageTypeData(
                    tag.getString("a"),
                    tag.getString("b"),
                    tag.getString("c"),
                    tag.getString("d"),
                    tag.getString("e"),
                    tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : CarriageBoardPresets.YELLOW,
                    tag.getBoolean("ApplyMirror"),
                    tag.getBoolean("Mirror"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(typeChs, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(typePinyin, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(typeAbbr, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(subType, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(number, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeInt(color);
            buf.writeBoolean(applyMirror);
            buf.writeBoolean(mirror);
        }

        public static CarriageTypeData readBuf(FriendlyByteBuf buf) {
            return new CarriageTypeData(
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readInt(),
                    buf.readBoolean(),
                    buf.readBoolean());
        }
    }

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
            double xOffset) {

        public static final LacqueredBoardData DEFAULT = new LacqueredBoardData(
                "", "", "", "", "", "", CarriageBoardPresets.RED, 0x000000, 0xFFFFFF, false, 0.0);

        public LacqueredBoardData sanitized() {
            double safeOffset = Double.isFinite(xOffset) ? Math.max(-4.0, Math.min(4.0, xOffset)) : 0.0;
            return new LacqueredBoardData(
                    CarriageBoardPresets.clean(leftChs, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(rightChs, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(leftPinyin, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(rightPinyin, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(trainType, CarriageBoardPresets.MAX_SIGN_TEXT),
                    CarriageBoardPresets.clean(trainNo, CarriageBoardPresets.MAX_SIGN_TEXT),
                    beltColor & 0xFFFFFF,
                    textColor & 0xFFFFFF,
                    pinyinColor & 0xFFFFFF,
                    applyXOffset,
                    safeOffset);
        }

        public String[] toMessages() {
            return new String[] { leftChs, rightChs, leftPinyin, rightPinyin, trainType, trainNo };
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("LeftChs", leftChs);
            tag.putString("RightChs", rightChs);
            tag.putString("LeftPinyin", leftPinyin);
            tag.putString("RightPinyin", rightPinyin);
            tag.putString("TrainType", trainType);
            tag.putString("TrainNo", trainNo);
            tag.putInt("BeltColor", beltColor);
            tag.putInt("TextColor", textColor);
            tag.putInt("PinyinColor", pinyinColor);
            tag.putBoolean("ApplyXOffset", applyXOffset);
            tag.putDouble("XOffset", xOffset);
            return tag;
        }

        public static LacqueredBoardData readNbt(CompoundTag tag) {
            return new LacqueredBoardData(
                    tag.getString("LeftChs"),
                    tag.getString("RightChs"),
                    tag.getString("LeftPinyin"),
                    tag.getString("RightPinyin"),
                    tag.getString("TrainType"),
                    tag.getString("TrainNo"),
                    tag.contains("BeltColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("BeltColor") : CarriageBoardPresets.RED,
                    tag.contains("TextColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("TextColor") : 0x000000,
                    tag.contains("PinyinColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("PinyinColor") : 0xFFFFFF,
                    tag.getBoolean("ApplyXOffset"),
                    tag.contains("XOffset", Tag.TAG_ANY_NUMERIC) ? tag.getDouble("XOffset") : 0.0);
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(leftChs, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(rightChs, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(leftPinyin, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(rightPinyin, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(trainType, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeUtf(trainNo, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeInt(beltColor);
            buf.writeInt(textColor);
            buf.writeInt(pinyinColor);
            buf.writeBoolean(applyXOffset);
            buf.writeDouble(xOffset);
        }

        public static LacqueredBoardData readBuf(FriendlyByteBuf buf) {
            return new LacqueredBoardData(
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readBoolean(),
                    buf.readDouble());
        }
    }

    public record CarriageNoData(String message, int color, boolean applySide, boolean leftSide) {
        public static final CarriageNoData DEFAULT = new CarriageNoData("0", CarriageBoardPresets.RED, false, true);

        public CarriageNoData sanitized() {
            return new CarriageNoData(
                    CarriageBoardPresets.clean(message, CarriageBoardPresets.MAX_SIGN_TEXT),
                    color & 0xFFFFFF,
                    applySide,
                    leftSide);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Message", message);
            tag.putInt("Color", color);
            tag.putBoolean("ApplySide", applySide);
            tag.putBoolean("LeftSide", leftSide);
            return tag;
        }

        public static CarriageNoData readNbt(CompoundTag tag) {
            return new CarriageNoData(
                    tag.contains("Message", Tag.TAG_STRING) ? tag.getString("Message") : "0",
                    tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : CarriageBoardPresets.RED,
                    tag.getBoolean("ApplySide"),
                    !tag.contains("LeftSide", Tag.TAG_BYTE) || tag.getBoolean("LeftSide"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(message, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeInt(color);
            buf.writeBoolean(applySide);
            buf.writeBoolean(leftSide);
        }

        public static CarriageNoData readBuf(FriendlyByteBuf buf) {
            return new CarriageNoData(
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readInt(),
                    buf.readBoolean(),
                    buf.readBoolean());
        }
    }

    public record TrainSpeedData(
            String content,
            int color,
            boolean applyLayout,
            float xOffset,
            float yOffset,
            boolean xRevert,
            boolean yRevert) {

        public static final TrainSpeedData DEFAULT = new TrainSpeedData(
                "120 km/h", CarriageBoardPresets.RED, false, 0.0f, 0.0f, false, false);

        public TrainSpeedData sanitized() {
            float sx = Float.isFinite(xOffset) ? Math.max(-4.0f, Math.min(4.0f, xOffset)) : 0.0f;
            float sy = Float.isFinite(yOffset) ? Math.max(-4.0f, Math.min(4.0f, yOffset)) : 0.0f;
            return new TrainSpeedData(
                    CarriageBoardPresets.clean(content, CarriageBoardPresets.MAX_SIGN_TEXT),
                    color & 0xFFFFFF,
                    applyLayout,
                    sx,
                    sy,
                    xRevert,
                    yRevert);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Content", content);
            tag.putInt("Color", color);
            tag.putBoolean("ApplyLayout", applyLayout);
            tag.putFloat("XOffset", xOffset);
            tag.putFloat("YOffset", yOffset);
            tag.putBoolean("XRevert", xRevert);
            tag.putBoolean("YRevert", yRevert);
            return tag;
        }

        public static TrainSpeedData readNbt(CompoundTag tag) {
            return new TrainSpeedData(
                    tag.contains("Content", Tag.TAG_STRING) ? tag.getString("Content") : "120 km/h",
                    tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : CarriageBoardPresets.RED,
                    tag.getBoolean("ApplyLayout"),
                    tag.contains("XOffset", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("XOffset") : 0.0f,
                    tag.contains("YOffset", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("YOffset") : 0.0f,
                    tag.getBoolean("XRevert"),
                    tag.getBoolean("YRevert"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(content, CarriageBoardPresets.MAX_SIGN_TEXT);
            buf.writeInt(color);
            buf.writeBoolean(applyLayout);
            buf.writeFloat(xOffset);
            buf.writeFloat(yOffset);
            buf.writeBoolean(xRevert);
            buf.writeBoolean(yRevert);
        }

        public static TrainSpeedData readBuf(FriendlyByteBuf buf) {
            return new TrainSpeedData(
                    buf.readUtf(CarriageBoardPresets.MAX_SIGN_TEXT),
                    buf.readInt(),
                    buf.readBoolean(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readBoolean(),
                    buf.readBoolean());
        }
    }

    /**
     * Supports both 5-field 25Z-style carriage lettering (type25zMode=true) and
     * legacy 3-field EMU lettering (type25zMode=false) on VehicleMarkings panels.
     */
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
            boolean descriptionLeft) {

        public static final ModernMarkingData DEFAULT = new ModernMarkingData(
                true, "", "", "", "", "", "", "", "", CarriageBoardPresets.RED, false);

        public ModernMarkingData sanitized() {
            return new ModernMarkingData(
                    type25zMode,
                    CarriageBoardPresets.clean(typeChs, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(typePinyin, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(typeAbbr, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(subType, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(number, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(legacyNumber, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(legacyChinese, CarriageBoardPresets.MAX_MARKING_TEXT),
                    CarriageBoardPresets.clean(legacyEnglish, CarriageBoardPresets.MAX_MARKING_TEXT),
                    color & 0xFFFFFF,
                    descriptionLeft);
        }

        public String[] toLegacyFields() {
            return new String[] { legacyNumber, legacyChinese, legacyEnglish };
        }

        public String[] to25zFields() {
            return new String[] { typeChs, typePinyin, typeAbbr, subType, number };
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("Type25ZMode", type25zMode);
            tag.putString("TypeChs", typeChs);
            tag.putString("TypePinyin", typePinyin);
            tag.putString("TypeAbbr", typeAbbr);
            tag.putString("SubType", subType);
            tag.putString("Number", number);
            tag.putString("LegacyNumber", legacyNumber);
            tag.putString("LegacyChinese", legacyChinese);
            tag.putString("LegacyEnglish", legacyEnglish);
            tag.putInt("Color", color);
            tag.putBoolean("DescriptionLeft", descriptionLeft);
            return tag;
        }

        public static ModernMarkingData readNbt(CompoundTag tag) {
            return new ModernMarkingData(
                    !tag.contains("Type25ZMode", Tag.TAG_BYTE) || tag.getBoolean("Type25ZMode"),
                    tag.getString("TypeChs"),
                    tag.getString("TypePinyin"),
                    tag.getString("TypeAbbr"),
                    tag.getString("SubType"),
                    tag.getString("Number"),
                    tag.getString("LegacyNumber"),
                    tag.getString("LegacyChinese"),
                    tag.getString("LegacyEnglish"),
                    tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : CarriageBoardPresets.RED,
                    tag.getBoolean("DescriptionLeft"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeBoolean(type25zMode);
            buf.writeUtf(typeChs, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(typePinyin, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(typeAbbr, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(subType, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(number, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(legacyNumber, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(legacyChinese, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeUtf(legacyEnglish, CarriageBoardPresets.MAX_MARKING_TEXT);
            buf.writeInt(color);
            buf.writeBoolean(descriptionLeft);
        }

        public static ModernMarkingData readBuf(FriendlyByteBuf buf) {
            return new ModernMarkingData(
                    buf.readBoolean(),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readUtf(CarriageBoardPresets.MAX_MARKING_TEXT),
                    buf.readInt(),
                    buf.readBoolean());
        }
    }

    public record PanelTextData(String text, float fontSize, String font, int spacing) {
        public static final PanelTextData DEFAULT = new PanelTextData(
                "", 4.0f, CarriageBoardPresets.PANEL_TEXT_FONTS.getFirst(), 0);

        public PanelTextData sanitized() {
            float safeSize = Float.isFinite(fontSize) && fontSize > 0.0f ? Math.min(fontSize, 64.0f) : 4.0f;
            int safeSpacing = Math.max(-50, Math.min(200, spacing));
            return new PanelTextData(
                    CarriageBoardPresets.clean(text, 64),
                    safeSize,
                    CarriageBoardPresets.cleanFont(font),
                    safeSpacing);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Text", text);
            tag.putFloat("FontSize", fontSize);
            tag.putString("Font", font);
            tag.putInt("Spacing", spacing);
            return tag;
        }

        public static PanelTextData readNbt(CompoundTag tag) {
            return new PanelTextData(
                    tag.getString("Text"),
                    tag.contains("FontSize", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("FontSize") : 4.0f,
                    tag.getString("Font"),
                    tag.getInt("Spacing"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(text, 64);
            buf.writeFloat(fontSize);
            buf.writeUtf(font, 128);
            buf.writeVarInt(spacing);
        }

        public static PanelTextData readBuf(FriendlyByteBuf buf) {
            return new PanelTextData(
                    buf.readUtf(64),
                    buf.readFloat(),
                    buf.readUtf(128),
                    buf.readVarInt());
        }
    }

    public record ElectronicNumberData(String carriageNumber) {
        public static final ElectronicNumberData DEFAULT = new ElectronicNumberData("");

        public ElectronicNumberData sanitized() {
            return new ElectronicNumberData(PassengerCarriageNumber.clean(carriageNumber));
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("CarriageNumber", carriageNumber);
            return tag;
        }

        public static ElectronicNumberData readNbt(CompoundTag tag) {
            return new ElectronicNumberData(tag.getString("CarriageNumber"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(carriageNumber, PassengerCarriageNumber.MAX_DIGITS);
        }

        public static ElectronicNumberData readBuf(FriendlyByteBuf buf) {
            return new ElectronicNumberData(buf.readUtf(PassengerCarriageNumber.MAX_DIGITS));
        }
    }

    public record HeadNumberData(
            boolean applyCrh2,
            String crh2Number,
            boolean applySs7d,
            String ss7dDigits,
            String ss7dBureau,
            String ss7dDepot,
            boolean ss7dDepotVisible,
            boolean ss7dSecondEnd) {

        public static final HeadNumberData DEFAULT = new HeadNumberData(
                true, "", true, "0001", "", "", true, false);

        public HeadNumberData sanitized() {
            String digits = CarriageBoardPresets.validSs7dDigits(ss7dDigits) ? ss7dDigits : "0001";
            String bureau = CarriageBoardPresets.clean(ss7dBureau, CarriageBoardPresets.MAX_SS7D_UNIT).strip();
            String depot = CarriageBoardPresets.clean(ss7dDepot, CarriageBoardPresets.MAX_SS7D_UNIT).strip();
            return new HeadNumberData(
                    applyCrh2,
                    CarriageBoardPresets.clean(crh2Number, CarriageBoardPresets.MAX_HEAD_NUMBER),
                    applySs7d,
                    digits,
                    bureau,
                    depot,
                    ss7dDepotVisible,
                    ss7dSecondEnd);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("ApplyCrh2", applyCrh2);
            tag.putString("Crh2Number", crh2Number);
            tag.putBoolean("ApplySs7d", applySs7d);
            tag.putString("Ss7dDigits", ss7dDigits);
            tag.putString("Ss7dBureau", ss7dBureau);
            tag.putString("Ss7dDepot", ss7dDepot);
            tag.putBoolean("Ss7dDepotVisible", ss7dDepotVisible);
            tag.putBoolean("Ss7dSecondEnd", ss7dSecondEnd);
            return tag;
        }

        public static HeadNumberData readNbt(CompoundTag tag) {
            return new HeadNumberData(
                    !tag.contains("ApplyCrh2", Tag.TAG_BYTE) || tag.getBoolean("ApplyCrh2"),
                    tag.getString("Crh2Number"),
                    !tag.contains("ApplySs7d", Tag.TAG_BYTE) || tag.getBoolean("ApplySs7d"),
                    tag.contains("Ss7dDigits", Tag.TAG_STRING) ? tag.getString("Ss7dDigits") : "0001",
                    tag.getString("Ss7dBureau"),
                    tag.getString("Ss7dDepot"),
                    !tag.contains("Ss7dDepotVisible", Tag.TAG_BYTE) || tag.getBoolean("Ss7dDepotVisible"),
                    tag.getBoolean("Ss7dSecondEnd"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeBoolean(applyCrh2);
            buf.writeUtf(crh2Number, CarriageBoardPresets.MAX_HEAD_NUMBER);
            buf.writeBoolean(applySs7d);
            buf.writeUtf(ss7dDigits, 4);
            buf.writeUtf(ss7dBureau, CarriageBoardPresets.MAX_SS7D_UNIT);
            buf.writeUtf(ss7dDepot, CarriageBoardPresets.MAX_SS7D_UNIT);
            buf.writeBoolean(ss7dDepotVisible);
            buf.writeBoolean(ss7dSecondEnd);
        }

        public static HeadNumberData readBuf(FriendlyByteBuf buf) {
            return new HeadNumberData(
                    buf.readBoolean(),
                    buf.readUtf(CarriageBoardPresets.MAX_HEAD_NUMBER),
                    buf.readBoolean(),
                    buf.readUtf(4),
                    buf.readUtf(CarriageBoardPresets.MAX_SS7D_UNIT),
                    buf.readUtf(CarriageBoardPresets.MAX_SS7D_UNIT),
                    buf.readBoolean(),
                    buf.readBoolean());
        }
    }

    public record AppearanceData(
            boolean applyMid25z,
            int mid25zType,
            boolean applyWindow25z,
            int window25zType,
            boolean applySs7dCarport,
            boolean ss7dCarportAlternate) {

        public static final AppearanceData DEFAULT = new AppearanceData(
                false, 0, false, 0, false, false);

        public AppearanceData sanitized() {
            return new AppearanceData(
                    applyMid25z,
                    Math.max(0, Math.min(2, mid25zType)),
                    applyWindow25z,
                    Math.max(0, Math.min(1, window25zType)),
                    applySs7dCarport,
                    ss7dCarportAlternate);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("ApplyMid25z", applyMid25z);
            tag.putInt("Mid25zType", mid25zType);
            tag.putBoolean("ApplyWindow25z", applyWindow25z);
            tag.putInt("Window25zType", window25zType);
            tag.putBoolean("ApplySs7dCarport", applySs7dCarport);
            tag.putBoolean("Ss7dCarportAlternate", ss7dCarportAlternate);
            return tag;
        }

        public static AppearanceData readNbt(CompoundTag tag) {
            return new AppearanceData(
                    tag.getBoolean("ApplyMid25z"),
                    tag.getInt("Mid25zType"),
                    tag.getBoolean("ApplyWindow25z"),
                    tag.getInt("Window25zType"),
                    tag.getBoolean("ApplySs7dCarport"),
                    tag.getBoolean("Ss7dCarportAlternate"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeBoolean(applyMid25z);
            buf.writeVarInt(mid25zType);
            buf.writeBoolean(applyWindow25z);
            buf.writeVarInt(window25zType);
            buf.writeBoolean(applySs7dCarport);
            buf.writeBoolean(ss7dCarportAlternate);
        }

        public static AppearanceData readBuf(FriendlyByteBuf buf) {
            return new AppearanceData(
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readBoolean());
        }
    }

    /** Per-bogey independent Harmony Wrench settings (longitudinal offset & reverse direction). */
    public record BogeyEntryData(
            int longitudinal,
            boolean reversed,
            String sideKey,
            boolean nearest) {

        public static final int MIN_LONGITUDINAL = -8;
        public static final int MAX_LONGITUDINAL = 8;

        public static final BogeyEntryData DEFAULT = new BogeyEntryData(0, false, "", false);

        public BogeyEntryData {
            longitudinal = Math.max(MIN_LONGITUDINAL, Math.min(MAX_LONGITUDINAL, longitudinal));
            sideKey = sanitizeSideKey(sideKey);
        }

        public BogeyEntryData sanitized() {
            return new BogeyEntryData(
                    Math.max(MIN_LONGITUDINAL, Math.min(MAX_LONGITUDINAL, longitudinal)),
                    reversed,
                    sanitizeSideKey(sideKey),
                    nearest);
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

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("Longitudinal", longitudinal);
            tag.putBoolean("Reversed", reversed);
            if (!sideKey.isEmpty()) tag.putString("SideKey", sideKey);
            if (nearest) tag.putBoolean("Nearest", true);
            return tag;
        }

        public static BogeyEntryData readNbt(CompoundTag tag) {
            if (tag == null) return DEFAULT;
            return new BogeyEntryData(
                    tag.getInt("Longitudinal"),
                    tag.getBoolean("Reversed"),
                    tag.getString("SideKey"),
                    tag.getBoolean("Nearest"));
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeVarInt(longitudinal);
            buf.writeBoolean(reversed);
            buf.writeUtf(sideKey, 16);
            buf.writeBoolean(nearest);
        }

        public static BogeyEntryData readBuf(FriendlyByteBuf buf) {
            return new BogeyEntryData(
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readUtf(16),
                    buf.readBoolean());
        }
    }

    /**
     * Unified carriage floor height (10..30, tenths of a block; 24 = original rail height)
     * plus independent per-bogey longitudinal offset (-8..8) and reverse flags.
     */
    public record BogeyData(
            int floorHeight,
            List<BogeyEntryData> entries) {

        public static final int MIN_HEIGHT = 10;
        public static final int DEFAULT_HEIGHT = 20;
        public static final int ORIGINAL_HEIGHT = 24;
        public static final int MAX_HEIGHT = 30;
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
            return new BogeyData(floorHeight, entries);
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
                    merged.add(new BogeyEntryData(tpl.longitudinal(), tpl.reversed(), cur.sideKey(), cur.nearest()));
                } else {
                    merged.add(cur);
                }
            }
            return new BogeyData(template.floorHeight(), merged);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("FloorHeight", floorHeight);
            ListTag list = new ListTag();
            for (BogeyEntryData entry : entries) {
                list.add(entry.writeNbt());
            }
            tag.put("Entries", list);
            return tag;
        }

        public static BogeyData readNbt(CompoundTag tag) {
            if (tag == null || tag.isEmpty()) return DEFAULT;
            int height = tag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)
                    ? tag.getInt("FloorHeight") : DEFAULT_HEIGHT;
            List<BogeyEntryData> list = new ArrayList<>();
            if (tag.contains("Entries", Tag.TAG_LIST)) {
                ListTag raw = tag.getList("Entries", Tag.TAG_COMPOUND);
                int cap = Math.min(MAX_BOGEYS, raw.size());
                for (int i = 0; i < cap; i++) {
                    list.add(BogeyEntryData.readNbt(raw.getCompound(i)));
                }
            }
            return new BogeyData(height, list);
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeVarInt(floorHeight);
            buf.writeVarInt(entries.size());
            for (BogeyEntryData entry : entries) {
                entry.writeBuf(buf);
            }
        }

        public static BogeyData readBuf(FriendlyByteBuf buf) {
            int height = buf.readVarInt();
            int count = Math.max(0, Math.min(MAX_BOGEYS, buf.readVarInt()));
            List<BogeyEntryData> list = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                list.add(BogeyEntryData.readBuf(buf));
            }
            return new BogeyData(height, list);
        }
    }

    /**
     * 25G DC600V end-face markings managed across all 25G end faces on a carriage:
     * shared left basic parameters, A1-A5 repair record, custom railway emblem RGB color,
     * and per-end-face end numbers (位端号) so 1位端 and 2位端 can be edited independently.
     */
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
            List<String> endNumbers) {

        public static final int DEFAULT_RED = 0xB82820;
        public static final int REPAIR_ROWS = 5;
        public static final int MAX_FIELD_LEN = 24;
        public static final int MAX_END_FACES = 8;

        public static final EndFace25gData DEFAULT = new EndFace25gData(
                "", "", "", "", "", "",
                List.of("", "", "", "", ""),
                List.of("", "", "", "", ""),
                DEFAULT_RED,
                List.of());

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
            String cleaned = CarriageBoardPresets.clean(raw, MAX_FIELD_LEN).trim();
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
            return new EndFace25gData(
                    depot, capacity, tareWeight, loadWeight, totalLength, conversionLength,
                    repairDates, repairUnits, emblemColor, endNumbers);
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
                    template.repairDates, template.repairUnits, template.emblemColor, mergedEnds);
        }

        /** Builds the exact EndFaceMarkings NBT payload consumed by Carriage25EndFaceMarkings.fromTag. */
        public CompoundTag toMarkingsTag(int endIndex) {
            CompoundTag tag = new CompoundTag();
            tag.putString("Depot", depot);
            tag.putString("Capacity", capacity);
            tag.putString("TareWeight", tareWeight);
            tag.putString("LoadWeight", loadWeight);
            tag.putString("TotalLength", totalLength);
            tag.putString("ConversionLength", conversionLength);
            tag.putString("EndNumber", endNumberFor(endIndex));
            ListTag dates = new ListTag();
            for (String d : repairDates) dates.add(StringTag.valueOf(d));
            tag.put("RepairDates", dates);
            ListTag units = new ListTag();
            for (String u : repairUnits) units.add(StringTag.valueOf(u));
            tag.put("RepairUnits", units);
            tag.putInt("EmblemColor", emblemColor);
            return tag;
        }

        /** Reconstructs EndFace25gData from the ordered per-endface EndFaceMarkings NBT tags on a carriage. */
        public static EndFace25gData fromMarkingsTags(List<CompoundTag> tags) {
            if (tags == null || tags.isEmpty()) return DEFAULT;
            CompoundTag primary = null;
            List<String> ends = new ArrayList<>(Math.min(MAX_END_FACES, tags.size()));
            for (int i = 0; i < Math.min(MAX_END_FACES, tags.size()); i++) {
                CompoundTag t = tags.get(i);
                if (primary == null && t != null && !t.isEmpty()) {
                    primary = t;
                }
                ends.add(t != null ? t.getString("EndNumber") : "");
            }
            if (primary == null) {
                return new EndFace25gData(
                        "", "", "", "", "", "",
                        List.of("", "", "", "", ""),
                        List.of("", "", "", "", ""),
                        DEFAULT_RED, ends);
            }
            String[] dates = new String[REPAIR_ROWS];
            String[] units = new String[REPAIR_ROWS];
            Arrays.fill(dates, "");
            Arrays.fill(units, "");
            ListTag dateList = primary.getList("RepairDates", Tag.TAG_STRING);
            for (int i = 0; i < Math.min(REPAIR_ROWS, dateList.size()); i++) dates[i] = dateList.getString(i);
            ListTag unitList = primary.getList("RepairUnits", Tag.TAG_STRING);
            for (int i = 0; i < Math.min(REPAIR_ROWS, unitList.size()); i++) units[i] = unitList.getString(i);
            int color = primary.contains("EmblemColor", Tag.TAG_ANY_NUMERIC)
                    ? primary.getInt("EmblemColor") : DEFAULT_RED;
            return new EndFace25gData(
                    primary.getString("Depot"),
                    primary.getString("Capacity"),
                    primary.getString("TareWeight"),
                    primary.getString("LoadWeight"),
                    primary.getString("TotalLength"),
                    primary.getString("ConversionLength"),
                    List.of(dates),
                    List.of(units),
                    color,
                    ends);
        }

        public CompoundTag writeNbt() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Depot", depot);
            tag.putString("Capacity", capacity);
            tag.putString("TareWeight", tareWeight);
            tag.putString("LoadWeight", loadWeight);
            tag.putString("TotalLength", totalLength);
            tag.putString("ConversionLength", conversionLength);
            ListTag dates = new ListTag();
            for (String d : repairDates) dates.add(StringTag.valueOf(d));
            tag.put("RepairDates", dates);
            ListTag units = new ListTag();
            for (String u : repairUnits) units.add(StringTag.valueOf(u));
            tag.put("RepairUnits", units);
            tag.putInt("EmblemColor", emblemColor);
            ListTag ends = new ListTag();
            for (String e : endNumbers) ends.add(StringTag.valueOf(e));
            tag.put("EndNumbers", ends);
            return tag;
        }

        public static EndFace25gData readNbt(CompoundTag tag) {
            if (tag == null || tag.isEmpty()) return DEFAULT;
            String[] dates = new String[REPAIR_ROWS];
            String[] units = new String[REPAIR_ROWS];
            Arrays.fill(dates, "");
            Arrays.fill(units, "");
            ListTag dateList = tag.getList("RepairDates", Tag.TAG_STRING);
            for (int i = 0; i < Math.min(REPAIR_ROWS, dateList.size()); i++) dates[i] = dateList.getString(i);
            ListTag unitList = tag.getList("RepairUnits", Tag.TAG_STRING);
            for (int i = 0; i < Math.min(REPAIR_ROWS, unitList.size()); i++) units[i] = unitList.getString(i);
            int color = tag.contains("EmblemColor", Tag.TAG_ANY_NUMERIC)
                    ? tag.getInt("EmblemColor") : DEFAULT_RED;
            List<String> ends = new ArrayList<>();
            ListTag endList = tag.getList("EndNumbers", Tag.TAG_STRING);
            for (int i = 0; i < Math.min(MAX_END_FACES, endList.size()); i++) ends.add(endList.getString(i));
            return new EndFace25gData(
                    tag.getString("Depot"),
                    tag.getString("Capacity"),
                    tag.getString("TareWeight"),
                    tag.getString("LoadWeight"),
                    tag.getString("TotalLength"),
                    tag.getString("ConversionLength"),
                    List.of(dates),
                    List.of(units),
                    color,
                    ends);
        }

        public void writeBuf(FriendlyByteBuf buf) {
            buf.writeUtf(depot, MAX_FIELD_LEN);
            buf.writeUtf(capacity, MAX_FIELD_LEN);
            buf.writeUtf(tareWeight, MAX_FIELD_LEN);
            buf.writeUtf(loadWeight, MAX_FIELD_LEN);
            buf.writeUtf(totalLength, MAX_FIELD_LEN);
            buf.writeUtf(conversionLength, MAX_FIELD_LEN);
            for (int i = 0; i < REPAIR_ROWS; i++) buf.writeUtf(repairDates.get(i), MAX_FIELD_LEN);
            for (int i = 0; i < REPAIR_ROWS; i++) buf.writeUtf(repairUnits.get(i), MAX_FIELD_LEN);
            buf.writeInt(emblemColor);
            buf.writeVarInt(endNumbers.size());
            for (String e : endNumbers) buf.writeUtf(e, MAX_FIELD_LEN);
        }

        public static EndFace25gData readBuf(FriendlyByteBuf buf) {
            String depot = buf.readUtf(MAX_FIELD_LEN);
            String capacity = buf.readUtf(MAX_FIELD_LEN);
            String tare = buf.readUtf(MAX_FIELD_LEN);
            String load = buf.readUtf(MAX_FIELD_LEN);
            String totalLen = buf.readUtf(MAX_FIELD_LEN);
            String convLen = buf.readUtf(MAX_FIELD_LEN);
            String[] dates = new String[REPAIR_ROWS];
            String[] units = new String[REPAIR_ROWS];
            for (int i = 0; i < REPAIR_ROWS; i++) dates[i] = buf.readUtf(MAX_FIELD_LEN);
            for (int i = 0; i < REPAIR_ROWS; i++) units[i] = buf.readUtf(MAX_FIELD_LEN);
            int color = buf.readInt();
            int endCount = Math.max(0, Math.min(MAX_END_FACES, buf.readVarInt()));
            List<String> ends = new ArrayList<>(endCount);
            for (int i = 0; i < endCount; i++) ends.add(buf.readUtf(MAX_FIELD_LEN));
            return new EndFace25gData(
                    depot, capacity, tare, load, totalLen, convLen,
                    List.of(dates), List.of(units), color, ends);
        }
    }
}
