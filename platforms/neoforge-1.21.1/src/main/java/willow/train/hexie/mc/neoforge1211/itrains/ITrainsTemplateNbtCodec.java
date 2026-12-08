package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.itrains.ITrainsTemplateModel;
import willow.train.hexie.itrains.ITrainsTemplateModel.AppearanceData;
import willow.train.hexie.itrains.ITrainsTemplateModel.BogeyData;
import willow.train.hexie.itrains.ITrainsTemplateModel.BogeyEntryData;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageNoData;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageTypeData;
import willow.train.hexie.itrains.ITrainsTemplateModel.ElectronicNumberData;
import willow.train.hexie.itrains.ITrainsTemplateModel.EndFace25gData;
import willow.train.hexie.itrains.ITrainsTemplateModel.HeadNumberData;
import willow.train.hexie.itrains.ITrainsTemplateModel.LacqueredBoardData;
import willow.train.hexie.itrains.ITrainsTemplateModel.ModernMarkingData;
import willow.train.hexie.itrains.ITrainsTemplateModel.PanelTextData;
import willow.train.hexie.itrains.ITrainsTemplateModel.TrainSpeedData;
import willow.train.hexie.mc.neoforge1211.base.ItemData;

/**
 * Thin MC 1.21.1 NeoForge boundary codec for {@link ITrainsTemplateModel}:
 * <ul>
 *   <li>1:1 original {@code H:\hexie} nested {@code HexieiTrainsTemplate} NBT schema across all 11
 *       built-in categories and 12 data records (preserving exact legacy tag keys and defaults);</li>
 *   <li>Handheld {@link ItemStack} template storage backed by {@link ItemData}
 *       ({@code DataComponents.CUSTOM_DATA}) with read fallback to {@value #LEGACY_ITEM_TEMPLATE_KEY};</li>
 *   <li>Exact {@link FriendlyByteBuf} binary serialization matching original {@code iTrainsData}.</li>
 * </ul>
 */
public final class ITrainsTemplateNbtCodec {
    public static final String ITEM_TEMPLATE_KEY = ITrainsTemplateModel.ITEM_TEMPLATE_KEY;
    public static final String LEGACY_ITEM_TEMPLATE_KEY = ITrainsTemplateModel.LEGACY_ITEM_TEMPLATE_KEY;

    private ITrainsTemplateNbtCodec() {}

    // =========================================================================
    // Handheld ItemStack Template Storage (1:1 iTrainsTemplateStorage)
    // =========================================================================

    public static boolean hasItemTemplate(@Nullable ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && (ItemData.getTagElement(stack, ITEM_TEMPLATE_KEY) != null
                        || ItemData.getTagElement(stack, LEGACY_ITEM_TEMPLATE_KEY) != null);
    }

    public static @Nullable ITrainsTemplateModel readItemTemplate(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CompoundTag tag = ItemData.getTagElement(stack, ITEM_TEMPLATE_KEY);
        if (tag == null) tag = ItemData.getTagElement(stack, LEGACY_ITEM_TEMPLATE_KEY);
        if (tag == null || tag.isEmpty()) return null;
        return readNbt(tag);
    }

    public static void writeItemTemplate(@Nullable ItemStack stack, @Nullable ITrainsTemplateModel data) {
        if (stack == null || stack.isEmpty() || data == null) return;
        ItemData.setTagElement(stack, ITEM_TEMPLATE_KEY, writeNbt(data.sanitized()));
    }

    // =========================================================================
    // Root Template NBT Codec (1:1 iTrainsData nested CompoundTag schema)
    // =========================================================================

    public static CompoundTag writeNbt(@Nullable ITrainsTemplateModel data) {
        ITrainsTemplateModel clean = (data == null ? ITrainsTemplateModel.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.put("CarriageType", writeCarriageTypeNbt(clean.carriageType()));
        tag.put("LacqueredBoard", writeLacqueredBoardNbt(clean.lacqueredBoard()));
        tag.put("CarriageNo", writeCarriageNoNbt(clean.carriageNo()));
        tag.put("TrainSpeed", writeTrainSpeedNbt(clean.trainSpeed()));
        tag.put("ModernMarking", writeModernMarkingNbt(clean.modernMarking()));
        tag.put("PanelText", writePanelTextNbt(clean.panelText()));
        tag.put("ElectronicNumber", writeElectronicNumberNbt(clean.electronicNumber()));
        tag.put("HeadNumber", writeHeadNumberNbt(clean.headNumber()));
        tag.put("EndFace25g", writeEndFace25gNbt(clean.endFace25g()));
        tag.put("Appearance", writeAppearanceNbt(clean.appearance()));
        tag.put("Bogey", writeBogeyNbt(clean.bogey()));
        return tag;
    }

    public static ITrainsTemplateModel readNbt(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return ITrainsTemplateModel.DEFAULT;
        return new ITrainsTemplateModel(
                tag.contains("CarriageType", Tag.TAG_COMPOUND)
                        ? readCarriageTypeNbt(tag.getCompound("CarriageType")) : CarriageTypeData.DEFAULT,
                tag.contains("LacqueredBoard", Tag.TAG_COMPOUND)
                        ? readLacqueredBoardNbt(tag.getCompound("LacqueredBoard")) : LacqueredBoardData.DEFAULT,
                tag.contains("CarriageNo", Tag.TAG_COMPOUND)
                        ? readCarriageNoNbt(tag.getCompound("CarriageNo")) : CarriageNoData.DEFAULT,
                tag.contains("TrainSpeed", Tag.TAG_COMPOUND)
                        ? readTrainSpeedNbt(tag.getCompound("TrainSpeed")) : TrainSpeedData.DEFAULT,
                tag.contains("ModernMarking", Tag.TAG_COMPOUND)
                        ? readModernMarkingNbt(tag.getCompound("ModernMarking")) : ModernMarkingData.DEFAULT,
                tag.contains("PanelText", Tag.TAG_COMPOUND)
                        ? readPanelTextNbt(tag.getCompound("PanelText")) : PanelTextData.DEFAULT,
                tag.contains("ElectronicNumber", Tag.TAG_COMPOUND)
                        ? readElectronicNumberNbt(tag.getCompound("ElectronicNumber")) : ElectronicNumberData.DEFAULT,
                tag.contains("HeadNumber", Tag.TAG_COMPOUND)
                        ? readHeadNumberNbt(tag.getCompound("HeadNumber")) : HeadNumberData.DEFAULT,
                tag.contains("EndFace25g", Tag.TAG_COMPOUND)
                        ? readEndFace25gNbt(tag.getCompound("EndFace25g")) : EndFace25gData.DEFAULT,
                tag.contains("Appearance", Tag.TAG_COMPOUND)
                        ? readAppearanceNbt(tag.getCompound("Appearance")) : AppearanceData.DEFAULT,
                tag.contains("Bogey", Tag.TAG_COMPOUND)
                        ? readBogeyNbt(tag.getCompound("Bogey")) : BogeyData.DEFAULT
        );
    }

    // =========================================================================
    // Root Template Binary Wire Codec (1:1 iTrainsData FriendlyByteBuf)
    // =========================================================================

    public static void writeBuf(FriendlyByteBuf buf, @Nullable ITrainsTemplateModel data) {
        Objects.requireNonNull(buf, "buf");
        ITrainsTemplateModel clean = (data == null ? ITrainsTemplateModel.DEFAULT : data).sanitized();
        writeCarriageTypeBuf(buf, clean.carriageType());
        writeLacqueredBoardBuf(buf, clean.lacqueredBoard());
        writeCarriageNoBuf(buf, clean.carriageNo());
        writeTrainSpeedBuf(buf, clean.trainSpeed());
        writeModernMarkingBuf(buf, clean.modernMarking());
        writePanelTextBuf(buf, clean.panelText());
        writeElectronicNumberBuf(buf, clean.electronicNumber());
        writeHeadNumberBuf(buf, clean.headNumber());
        writeEndFace25gBuf(buf, clean.endFace25g());
        writeAppearanceBuf(buf, clean.appearance());
        writeBogeyBuf(buf, clean.bogey());
    }

    public static ITrainsTemplateModel readBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new ITrainsTemplateModel(
                readCarriageTypeBuf(buf),
                readLacqueredBoardBuf(buf),
                readCarriageNoBuf(buf),
                readTrainSpeedBuf(buf),
                readModernMarkingBuf(buf),
                readPanelTextBuf(buf),
                readElectronicNumberBuf(buf),
                readHeadNumberBuf(buf),
                readEndFace25gBuf(buf),
                readAppearanceBuf(buf),
                readBogeyBuf(buf)
        );
    }

    // =========================================================================
    // 1. CarriageTypeData
    // =========================================================================

    public static CompoundTag writeCarriageTypeNbt(@Nullable CarriageTypeData data) {
        CarriageTypeData clean = (data == null ? CarriageTypeData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("a", clean.typeChs());
        tag.putString("b", clean.typePinyin());
        tag.putString("c", clean.typeAbbr());
        tag.putString("d", clean.subType());
        tag.putString("e", clean.number());
        tag.putInt("Color", clean.color());
        tag.putBoolean("ApplyMirror", clean.applyMirror());
        tag.putBoolean("Mirror", clean.mirror());
        return tag;
    }

    public static CarriageTypeData readCarriageTypeNbt(@Nullable CompoundTag tag) {
        if (tag == null) return CarriageTypeData.DEFAULT;
        return new CarriageTypeData(
                tag.getString("a"),
                tag.getString("b"),
                tag.getString("c"),
                tag.getString("d"),
                tag.getString("e"),
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : ITrainsPresets.YELLOW,
                tag.getBoolean("ApplyMirror"),
                tag.getBoolean("Mirror")
        );
    }

    public static void writeCarriageTypeBuf(FriendlyByteBuf buf, @Nullable CarriageTypeData data) {
        Objects.requireNonNull(buf, "buf");
        CarriageTypeData clean = (data == null ? CarriageTypeData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.typeChs(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.typePinyin(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.typeAbbr(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.subType(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.number(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(clean.color());
        buf.writeBoolean(clean.applyMirror());
        buf.writeBoolean(clean.mirror());
    }

    public static CarriageTypeData readCarriageTypeBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new CarriageTypeData(
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readBoolean(),
                buf.readBoolean()
        );
    }

    // =========================================================================
    // 2. LacqueredBoardData
    // =========================================================================

    public static CompoundTag writeLacqueredBoardNbt(@Nullable LacqueredBoardData data) {
        LacqueredBoardData clean = (data == null ? LacqueredBoardData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("LeftChs", clean.leftChs());
        tag.putString("RightChs", clean.rightChs());
        tag.putString("LeftPinyin", clean.leftPinyin());
        tag.putString("RightPinyin", clean.rightPinyin());
        tag.putString("TrainType", clean.trainType());
        tag.putString("TrainNo", clean.trainNo());
        tag.putInt("BeltColor", clean.beltColor());
        tag.putInt("TextColor", clean.textColor());
        tag.putInt("PinyinColor", clean.pinyinColor());
        tag.putBoolean("ApplyXOffset", clean.applyXOffset());
        tag.putDouble("XOffset", clean.xOffset());
        return tag;
    }

    public static LacqueredBoardData readLacqueredBoardNbt(@Nullable CompoundTag tag) {
        if (tag == null) return LacqueredBoardData.DEFAULT;
        return new LacqueredBoardData(
                tag.getString("LeftChs"),
                tag.getString("RightChs"),
                tag.getString("LeftPinyin"),
                tag.getString("RightPinyin"),
                tag.getString("TrainType"),
                tag.getString("TrainNo"),
                tag.contains("BeltColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("BeltColor") : ITrainsPresets.RED,
                tag.contains("TextColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("TextColor") : 0x000000,
                tag.contains("PinyinColor", Tag.TAG_ANY_NUMERIC) ? tag.getInt("PinyinColor") : 0xFFFFFF,
                tag.getBoolean("ApplyXOffset"),
                tag.contains("XOffset", Tag.TAG_ANY_NUMERIC) ? tag.getDouble("XOffset") : 0.0
        );
    }

    public static void writeLacqueredBoardBuf(FriendlyByteBuf buf, @Nullable LacqueredBoardData data) {
        Objects.requireNonNull(buf, "buf");
        LacqueredBoardData clean = (data == null ? LacqueredBoardData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.leftChs(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.rightChs(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.leftPinyin(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.rightPinyin(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.trainType(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeUtf(clean.trainNo(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(clean.beltColor());
        buf.writeInt(clean.textColor());
        buf.writeInt(clean.pinyinColor());
        buf.writeBoolean(clean.applyXOffset());
        buf.writeDouble(clean.xOffset());
    }

    public static LacqueredBoardData readLacqueredBoardBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new LacqueredBoardData(
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readInt(),
                buf.readInt(),
                buf.readBoolean(),
                buf.readDouble()
        );
    }

    // =========================================================================
    // 3. CarriageNoData
    // =========================================================================

    public static CompoundTag writeCarriageNoNbt(@Nullable CarriageNoData data) {
        CarriageNoData clean = (data == null ? CarriageNoData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("Message", clean.message());
        tag.putInt("Color", clean.color());
        tag.putBoolean("ApplySide", clean.applySide());
        tag.putBoolean("LeftSide", clean.leftSide());
        return tag;
    }

    public static CarriageNoData readCarriageNoNbt(@Nullable CompoundTag tag) {
        if (tag == null) return CarriageNoData.DEFAULT;
        return new CarriageNoData(
                tag.contains("Message", Tag.TAG_STRING) ? tag.getString("Message") : "0",
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : ITrainsPresets.RED,
                tag.getBoolean("ApplySide"),
                !tag.contains("LeftSide", Tag.TAG_BYTE) || tag.getBoolean("LeftSide")
        );
    }

    public static void writeCarriageNoBuf(FriendlyByteBuf buf, @Nullable CarriageNoData data) {
        Objects.requireNonNull(buf, "buf");
        CarriageNoData clean = (data == null ? CarriageNoData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.message(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(clean.color());
        buf.writeBoolean(clean.applySide());
        buf.writeBoolean(clean.leftSide());
    }

    public static CarriageNoData readCarriageNoBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new CarriageNoData(
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readBoolean(),
                buf.readBoolean()
        );
    }

    // =========================================================================
    // 4. TrainSpeedData
    // =========================================================================

    public static CompoundTag writeTrainSpeedNbt(@Nullable TrainSpeedData data) {
        TrainSpeedData clean = (data == null ? TrainSpeedData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("Content", clean.content());
        tag.putInt("Color", clean.color());
        tag.putBoolean("ApplyLayout", clean.applyLayout());
        tag.putFloat("XOffset", clean.xOffset());
        tag.putFloat("YOffset", clean.yOffset());
        tag.putBoolean("XRevert", clean.xRevert());
        tag.putBoolean("YRevert", clean.yRevert());
        return tag;
    }

    public static TrainSpeedData readTrainSpeedNbt(@Nullable CompoundTag tag) {
        if (tag == null) return TrainSpeedData.DEFAULT;
        return new TrainSpeedData(
                tag.contains("Content", Tag.TAG_STRING) ? tag.getString("Content") : "120 km/h",
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : ITrainsPresets.RED,
                tag.getBoolean("ApplyLayout"),
                tag.contains("XOffset", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("XOffset") : 0.0f,
                tag.contains("YOffset", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("YOffset") : 0.0f,
                tag.getBoolean("XRevert"),
                tag.getBoolean("YRevert")
        );
    }

    public static void writeTrainSpeedBuf(FriendlyByteBuf buf, @Nullable TrainSpeedData data) {
        Objects.requireNonNull(buf, "buf");
        TrainSpeedData clean = (data == null ? TrainSpeedData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.content(), ITrainsPresets.MAX_SIGN_TEXT);
        buf.writeInt(clean.color());
        buf.writeBoolean(clean.applyLayout());
        buf.writeFloat(clean.xOffset());
        buf.writeFloat(clean.yOffset());
        buf.writeBoolean(clean.xRevert());
        buf.writeBoolean(clean.yRevert());
    }

    public static TrainSpeedData readTrainSpeedBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new TrainSpeedData(
                buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT),
                buf.readInt(),
                buf.readBoolean(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readBoolean(),
                buf.readBoolean()
        );
    }

    // =========================================================================
    // 5. ModernMarkingData
    // =========================================================================

    public static CompoundTag writeModernMarkingNbt(@Nullable ModernMarkingData data) {
        ModernMarkingData clean = (data == null ? ModernMarkingData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Type25ZMode", clean.type25zMode());
        tag.putString("TypeChs", clean.typeChs());
        tag.putString("TypePinyin", clean.typePinyin());
        tag.putString("TypeAbbr", clean.typeAbbr());
        tag.putString("SubType", clean.subType());
        tag.putString("Number", clean.number());
        tag.putString("LegacyNumber", clean.legacyNumber());
        tag.putString("LegacyChinese", clean.legacyChinese());
        tag.putString("LegacyEnglish", clean.legacyEnglish());
        tag.putInt("Color", clean.color());
        tag.putBoolean("DescriptionLeft", clean.descriptionLeft());
        return tag;
    }

    public static ModernMarkingData readModernMarkingNbt(@Nullable CompoundTag tag) {
        if (tag == null) return ModernMarkingData.DEFAULT;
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
                tag.contains("Color", Tag.TAG_ANY_NUMERIC) ? tag.getInt("Color") : ITrainsPresets.RED,
                tag.getBoolean("DescriptionLeft")
        );
    }

    public static void writeModernMarkingBuf(FriendlyByteBuf buf, @Nullable ModernMarkingData data) {
        Objects.requireNonNull(buf, "buf");
        ModernMarkingData clean = (data == null ? ModernMarkingData.DEFAULT : data).sanitized();
        buf.writeBoolean(clean.type25zMode());
        buf.writeUtf(clean.typeChs(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.typePinyin(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.typeAbbr(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.subType(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.number(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.legacyNumber(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.legacyChinese(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeUtf(clean.legacyEnglish(), ITrainsPresets.MAX_MARKING_TEXT);
        buf.writeInt(clean.color());
        buf.writeBoolean(clean.descriptionLeft());
    }

    public static ModernMarkingData readModernMarkingBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new ModernMarkingData(
                buf.readBoolean(),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readUtf(ITrainsPresets.MAX_MARKING_TEXT),
                buf.readInt(),
                buf.readBoolean()
        );
    }

    // =========================================================================
    // 6. PanelTextData
    // =========================================================================

    public static CompoundTag writePanelTextNbt(@Nullable PanelTextData data) {
        PanelTextData clean = (data == null ? PanelTextData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("Text", clean.text());
        tag.putFloat("FontSize", clean.fontSize());
        tag.putString("Font", clean.font());
        tag.putInt("Spacing", clean.spacing());
        return tag;
    }

    public static PanelTextData readPanelTextNbt(@Nullable CompoundTag tag) {
        if (tag == null) return PanelTextData.DEFAULT;
        return new PanelTextData(
                tag.getString("Text"),
                tag.contains("FontSize", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("FontSize") : PanelTextData.DEFAULT_FONT_SIZE,
                tag.getString("Font"),
                tag.getInt("Spacing")
        );
    }

    public static void writePanelTextBuf(FriendlyByteBuf buf, @Nullable PanelTextData data) {
        Objects.requireNonNull(buf, "buf");
        PanelTextData clean = (data == null ? PanelTextData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.text(), ITrainsPresets.MAX_PANEL_TEXT);
        buf.writeFloat(clean.fontSize());
        buf.writeUtf(clean.font(), ITrainsPresets.MAX_FONT_ID);
        buf.writeVarInt(clean.spacing());
    }

    public static PanelTextData readPanelTextBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new PanelTextData(
                buf.readUtf(ITrainsPresets.MAX_PANEL_TEXT),
                buf.readFloat(),
                buf.readUtf(ITrainsPresets.MAX_FONT_ID),
                buf.readVarInt()
        );
    }

    // =========================================================================
    // 7. ElectronicNumberData
    // =========================================================================

    public static CompoundTag writeElectronicNumberNbt(@Nullable ElectronicNumberData data) {
        ElectronicNumberData clean = (data == null ? ElectronicNumberData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("CarriageNumber", clean.carriageNumber());
        return tag;
    }

    public static ElectronicNumberData readElectronicNumberNbt(@Nullable CompoundTag tag) {
        if (tag == null) return ElectronicNumberData.DEFAULT;
        return new ElectronicNumberData(tag.getString("CarriageNumber"));
    }

    public static void writeElectronicNumberBuf(FriendlyByteBuf buf, @Nullable ElectronicNumberData data) {
        Objects.requireNonNull(buf, "buf");
        ElectronicNumberData clean = (data == null ? ElectronicNumberData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.carriageNumber(), ITrainsPresets.MAX_PASSENGER_CARRIAGE_DIGITS);
    }

    public static ElectronicNumberData readElectronicNumberBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new ElectronicNumberData(buf.readUtf(ITrainsPresets.MAX_PASSENGER_CARRIAGE_DIGITS));
    }

    // =========================================================================
    // 8. HeadNumberData
    // =========================================================================

    public static CompoundTag writeHeadNumberNbt(@Nullable HeadNumberData data) {
        HeadNumberData clean = (data == null ? HeadNumberData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("ApplyCrh2", clean.applyCrh2());
        tag.putString("Crh2Number", clean.crh2Number());
        tag.putBoolean("ApplySs7d", clean.applySs7d());
        tag.putString("Ss7dDigits", clean.ss7dDigits());
        tag.putString("Ss7dBureau", clean.ss7dBureau());
        tag.putString("Ss7dDepot", clean.ss7dDepot());
        tag.putBoolean("Ss7dDepotVisible", clean.ss7dDepotVisible());
        tag.putBoolean("Ss7dSecondEnd", clean.ss7dSecondEnd());
        return tag;
    }

    public static HeadNumberData readHeadNumberNbt(@Nullable CompoundTag tag) {
        if (tag == null) return HeadNumberData.DEFAULT;
        return new HeadNumberData(
                !tag.contains("ApplyCrh2", Tag.TAG_BYTE) || tag.getBoolean("ApplyCrh2"),
                tag.getString("Crh2Number"),
                !tag.contains("ApplySs7d", Tag.TAG_BYTE) || tag.getBoolean("ApplySs7d"),
                tag.contains("Ss7dDigits", Tag.TAG_STRING)
                        ? tag.getString("Ss7dDigits") : HeadNumberData.DEFAULT_SS7D_DIGITS,
                tag.getString("Ss7dBureau"),
                tag.getString("Ss7dDepot"),
                !tag.contains("Ss7dDepotVisible", Tag.TAG_BYTE) || tag.getBoolean("Ss7dDepotVisible"),
                tag.getBoolean("Ss7dSecondEnd")
        ).sanitized();
    }

    public static void writeHeadNumberBuf(FriendlyByteBuf buf, @Nullable HeadNumberData data) {
        Objects.requireNonNull(buf, "buf");
        HeadNumberData clean = (data == null ? HeadNumberData.DEFAULT : data).sanitized();
        buf.writeBoolean(clean.applyCrh2());
        buf.writeUtf(clean.crh2Number(), ITrainsPresets.MAX_HEAD_NUMBER);
        buf.writeBoolean(clean.applySs7d());
        buf.writeUtf(clean.ss7dDigits(), 4);
        buf.writeUtf(clean.ss7dBureau(), ITrainsPresets.MAX_SS7D_UNIT);
        buf.writeUtf(clean.ss7dDepot(), ITrainsPresets.MAX_SS7D_UNIT);
        buf.writeBoolean(clean.ss7dDepotVisible());
        buf.writeBoolean(clean.ss7dSecondEnd());
    }

    public static HeadNumberData readHeadNumberBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new HeadNumberData(
                buf.readBoolean(),
                buf.readUtf(ITrainsPresets.MAX_HEAD_NUMBER),
                buf.readBoolean(),
                buf.readUtf(4),
                buf.readUtf(ITrainsPresets.MAX_SS7D_UNIT),
                buf.readUtf(ITrainsPresets.MAX_SS7D_UNIT),
                buf.readBoolean(),
                buf.readBoolean()
        ).sanitized();
    }

    // =========================================================================
    // 9. EndFace25gData
    // =========================================================================

    public static CompoundTag writeEndFace25gNbt(@Nullable EndFace25gData data) {
        EndFace25gData clean = (data == null ? EndFace25gData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putString("Depot", clean.depot());
        tag.putString("Capacity", clean.capacity());
        tag.putString("TareWeight", clean.tareWeight());
        tag.putString("LoadWeight", clean.loadWeight());
        tag.putString("TotalLength", clean.totalLength());
        tag.putString("ConversionLength", clean.conversionLength());
        ListTag dates = new ListTag();
        for (String d : clean.repairDates()) dates.add(StringTag.valueOf(d));
        tag.put("RepairDates", dates);
        ListTag units = new ListTag();
        for (String u : clean.repairUnits()) units.add(StringTag.valueOf(u));
        tag.put("RepairUnits", units);
        tag.putInt("EmblemColor", clean.emblemColor());
        ListTag ends = new ListTag();
        for (String e : clean.endNumbers()) ends.add(StringTag.valueOf(e));
        tag.put("EndNumbers", ends);
        return tag;
    }

    public static EndFace25gData readEndFace25gNbt(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return EndFace25gData.DEFAULT;
        String[] dates = new String[EndFace25gData.REPAIR_ROWS];
        String[] units = new String[EndFace25gData.REPAIR_ROWS];
        Arrays.fill(dates, "");
        Arrays.fill(units, "");
        ListTag dateList = tag.getList("RepairDates", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(EndFace25gData.REPAIR_ROWS, dateList.size()); i++) {
            dates[i] = dateList.getString(i);
        }
        ListTag unitList = tag.getList("RepairUnits", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(EndFace25gData.REPAIR_ROWS, unitList.size()); i++) {
            units[i] = unitList.getString(i);
        }
        int color = tag.contains("EmblemColor", Tag.TAG_ANY_NUMERIC)
                ? tag.getInt("EmblemColor") : EndFace25gData.DEFAULT_RED;
        List<String> ends = new ArrayList<>();
        ListTag endList = tag.getList("EndNumbers", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(EndFace25gData.MAX_END_FACES, endList.size()); i++) {
            ends.add(endList.getString(i));
        }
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
                ends
        );
    }

    public static void writeEndFace25gBuf(FriendlyByteBuf buf, @Nullable EndFace25gData data) {
        Objects.requireNonNull(buf, "buf");
        EndFace25gData clean = (data == null ? EndFace25gData.DEFAULT : data).sanitized();
        buf.writeUtf(clean.depot(), EndFace25gData.MAX_FIELD_LEN);
        buf.writeUtf(clean.capacity(), EndFace25gData.MAX_FIELD_LEN);
        buf.writeUtf(clean.tareWeight(), EndFace25gData.MAX_FIELD_LEN);
        buf.writeUtf(clean.loadWeight(), EndFace25gData.MAX_FIELD_LEN);
        buf.writeUtf(clean.totalLength(), EndFace25gData.MAX_FIELD_LEN);
        buf.writeUtf(clean.conversionLength(), EndFace25gData.MAX_FIELD_LEN);
        for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
            buf.writeUtf(clean.repairDates().get(i), EndFace25gData.MAX_FIELD_LEN);
        }
        for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
            buf.writeUtf(clean.repairUnits().get(i), EndFace25gData.MAX_FIELD_LEN);
        }
        buf.writeInt(clean.emblemColor());
        buf.writeVarInt(clean.endNumbers().size());
        for (String e : clean.endNumbers()) {
            buf.writeUtf(e, EndFace25gData.MAX_FIELD_LEN);
        }
    }

    public static EndFace25gData readEndFace25gBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        String depot = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        String capacity = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        String tare = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        String load = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        String totalLen = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        String convLen = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        String[] dates = new String[EndFace25gData.REPAIR_ROWS];
        String[] units = new String[EndFace25gData.REPAIR_ROWS];
        for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
            dates[i] = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        }
        for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
            units[i] = buf.readUtf(EndFace25gData.MAX_FIELD_LEN);
        }
        int color = buf.readInt();
        int endCount = Math.max(0, Math.min(EndFace25gData.MAX_END_FACES, buf.readVarInt()));
        List<String> ends = new ArrayList<>(endCount);
        for (int i = 0; i < endCount; i++) {
            ends.add(buf.readUtf(EndFace25gData.MAX_FIELD_LEN));
        }
        return new EndFace25gData(
                depot, capacity, tare, load, totalLen, convLen,
                List.of(dates), List.of(units), color, ends
        );
    }

    // =========================================================================
    // 10. AppearanceData
    // =========================================================================

    public static CompoundTag writeAppearanceNbt(@Nullable AppearanceData data) {
        AppearanceData clean = (data == null ? AppearanceData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("ApplyMid25z", clean.applyMid25z());
        tag.putInt("Mid25zType", clean.mid25zType());
        tag.putBoolean("ApplyWindow25z", clean.applyWindow25z());
        tag.putInt("Window25zType", clean.window25zType());
        tag.putBoolean("ApplySs7dCarport", clean.applySs7dCarport());
        tag.putBoolean("Ss7dCarportAlternate", clean.ss7dCarportAlternate());
        return tag;
    }

    public static AppearanceData readAppearanceNbt(@Nullable CompoundTag tag) {
        if (tag == null) return AppearanceData.DEFAULT;
        return new AppearanceData(
                tag.getBoolean("ApplyMid25z"),
                tag.getInt("Mid25zType"),
                tag.getBoolean("ApplyWindow25z"),
                tag.getInt("Window25zType"),
                tag.getBoolean("ApplySs7dCarport"),
                tag.getBoolean("Ss7dCarportAlternate")
        );
    }

    public static void writeAppearanceBuf(FriendlyByteBuf buf, @Nullable AppearanceData data) {
        Objects.requireNonNull(buf, "buf");
        AppearanceData clean = (data == null ? AppearanceData.DEFAULT : data).sanitized();
        buf.writeBoolean(clean.applyMid25z());
        buf.writeVarInt(clean.mid25zType());
        buf.writeBoolean(clean.applyWindow25z());
        buf.writeVarInt(clean.window25zType());
        buf.writeBoolean(clean.applySs7dCarport());
        buf.writeBoolean(clean.ss7dCarportAlternate());
    }

    public static AppearanceData readAppearanceBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new AppearanceData(
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readBoolean()
        );
    }

    // =========================================================================
    // 11 & 12. BogeyEntryData & BogeyData
    // =========================================================================

    public static CompoundTag writeBogeyEntryNbt(@Nullable BogeyEntryData entry) {
        BogeyEntryData clean = (entry == null ? BogeyEntryData.DEFAULT : entry).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putInt("Longitudinal", clean.longitudinal());
        tag.putBoolean("Reversed", clean.reversed());
        if (!clean.sideKey().isEmpty()) tag.putString("SideKey", clean.sideKey());
        if (clean.nearest()) tag.putBoolean("Nearest", true);
        return tag;
    }

    public static BogeyEntryData readBogeyEntryNbt(@Nullable CompoundTag tag) {
        if (tag == null) return BogeyEntryData.DEFAULT;
        return new BogeyEntryData(
                tag.getInt("Longitudinal"),
                tag.getBoolean("Reversed"),
                tag.getString("SideKey"),
                tag.getBoolean("Nearest")
        );
    }

    public static void writeBogeyEntryBuf(FriendlyByteBuf buf, @Nullable BogeyEntryData entry) {
        Objects.requireNonNull(buf, "buf");
        BogeyEntryData clean = (entry == null ? BogeyEntryData.DEFAULT : entry).sanitized();
        buf.writeVarInt(clean.longitudinal());
        buf.writeBoolean(clean.reversed());
        buf.writeUtf(clean.sideKey(), 16);
        buf.writeBoolean(clean.nearest());
    }

    public static BogeyEntryData readBogeyEntryBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return new BogeyEntryData(
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readUtf(16),
                buf.readBoolean()
        );
    }

    public static CompoundTag writeBogeyNbt(@Nullable BogeyData data) {
        BogeyData clean = (data == null ? BogeyData.DEFAULT : data).sanitized();
        CompoundTag tag = new CompoundTag();
        tag.putInt("FloorHeight", clean.floorHeight());
        ListTag list = new ListTag();
        for (BogeyEntryData entry : clean.entries()) {
            list.add(writeBogeyEntryNbt(entry));
        }
        tag.put("Entries", list);
        return tag;
    }

    public static BogeyData readBogeyNbt(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return BogeyData.DEFAULT;
        int height = tag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)
                ? tag.getInt("FloorHeight") : BogeyData.DEFAULT_HEIGHT;
        List<BogeyEntryData> list = new ArrayList<>();
        if (tag.contains("Entries", Tag.TAG_LIST)) {
            ListTag raw = tag.getList("Entries", Tag.TAG_COMPOUND);
            int cap = Math.min(BogeyData.MAX_BOGEYS, raw.size());
            for (int i = 0; i < cap; i++) {
                list.add(readBogeyEntryNbt(raw.getCompound(i)));
            }
        }
        return new BogeyData(height, list);
    }

    public static void writeBogeyBuf(FriendlyByteBuf buf, @Nullable BogeyData data) {
        Objects.requireNonNull(buf, "buf");
        BogeyData clean = (data == null ? BogeyData.DEFAULT : data).sanitized();
        buf.writeVarInt(clean.floorHeight());
        buf.writeVarInt(clean.entries().size());
        for (BogeyEntryData entry : clean.entries()) {
            writeBogeyEntryBuf(buf, entry);
        }
    }

    public static BogeyData readBogeyBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        int height = buf.readVarInt();
        int count = Math.max(0, Math.min(BogeyData.MAX_BOGEYS, buf.readVarInt()));
        List<BogeyEntryData> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(readBogeyEntryBuf(buf));
        }
        return new BogeyData(height, list);
    }
}
