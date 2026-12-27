package willow.train.hexie.mc.forge1201.signage;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import willow.train.hexie.base.text.DisplayText;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;

/**
 * Root BlockEntity owning lower-body markings (EMU 3-field & Series 25 5-field),
 * custom {@link PanelText} labels, Harmony ("和谐号") emblems, and electronic passenger displays.
 * Save-compatible with legacy {@code hexie:crh2a_part}.
 */
public final class VehicleMarkingPartEntity extends HexieBlockEntity
        implements MenuProvider, VehicleMarkings, PassengerDisplayHost {
    private PassengerDisplaySource passengerSource = () -> SignDataModels.PassengerDisplayInfo.EMPTY;
    private String carriageNumber = "";

    private final String[] fields = {"", "", ""};
    private final String[] series25Fields = {"", "", "", "", ""};
    private PanelMarkingStyle markingStyle;
    private int markingColor;
    private boolean descriptionLeft;
    private int markingSlot;

    private final PanelText[] labels = {PanelText.EMPTY, PanelText.EMPTY};
    private final int[] harmony = {0, 0};

    private boolean overlayDirty = true;
    private boolean cachedHasVisualOverlay;
    private boolean cachedHasMarkingText;
    private int overlayVersion;
    private BlockState cachedOverlayState;

    public VehicleMarkingPartEntity(BlockPos pos, BlockState state) {
        super(ForgeSignageRegistries.CRH2A_PART_BE.get(), pos, state);
        this.markingStyle = defaultStyle(state);
        this.markingColor = defaultColor(state);
    }

    private static PanelMarkingStyle defaultStyle(BlockState state) {
        return state != null && state.getBlock() instanceof VehicleMarkingSurface surface
                ? surface.defaultMarkingStyle() : PanelMarkingStyle.EMU_3;
    }

    private static int defaultColor(BlockState state) {
        return state != null && state.getBlock() instanceof VehicleMarkingSurface surface
                ? surface.defaultMarkingColor() : SignTypography.EMU_DARK;
    }

    @Override
    public void passengerDisplaySource(PassengerDisplaySource source) {
        this.passengerSource = source == null ? () -> SignDataModels.PassengerDisplayInfo.EMPTY : source;
    }

    @Override
    public SignDataModels.PassengerDisplayInfo passengerDisplay() {
        return passengerSource.read();
    }

    @Override
    public String carriageNumber() {
        return carriageNumber;
    }

    @Override
    public void setCarriageNumber(String number) {
        if (!PassengerCarriageNumber.valid(number) || carriageNumber.equals(number)) return;
        carriageNumber = number;
        overlayVersion++;
        setChanged();
        sendData();
    }

    public int overlayVersion() {
        return overlayVersion;
    }

    private void markOverlayDirty() {
        this.overlayDirty = true;
        this.overlayVersion++;
    }

    @Override
    public int markingSlot() {
        return markingSlot;
    }

    @Override
    public void selectMarkingSlot(int slot) {
        int selected = Math.max(0, Math.min(1, slot));
        if (markingSlot == selected) return;
        markingSlot = selected;
        setChanged();
        sendData();
    }

    @Override
    public PanelText panelText(int slot) {
        return labels[Math.max(0, Math.min(1, slot))];
    }

    @Override
    public void setPanelText(int slot, PanelText text) {
        int clamped = Math.max(0, Math.min(1, slot));
        labels[clamped] = text == null ? PanelText.EMPTY : text;
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public int harmony(int slot) {
        return harmony[Math.max(0, Math.min(1, slot))];
    }

    @Override
    public void setHarmony(int slot, int direction) {
        if (slot < 0 || slot >= harmony.length || direction < 0 || direction > 2 || harmony[slot] == direction) return;
        harmony[slot] = direction;
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void attachHarmony(int slot) {
        setHarmony(slot, 1);
    }

    @Override
    public void toggleHarmony(int slot) {
        if (slot >= 0 && slot < harmony.length && harmony[slot] != 0) {
            setHarmony(slot, 3 - harmony[slot]);
        }
    }

    @Override
    public String[] fields() {
        return fields.clone();
    }

    @Override
    public String[] series25Fields() {
        return series25Fields.clone();
    }

    @Override
    public PanelMarkingStyle markingStyle() {
        return markingStyle == null ? defaultStyle(getBlockState()) : markingStyle;
    }

    @Override
    public int markingColor() {
        return markingColor;
    }

    @Override
    public boolean descriptionLeft() {
        return descriptionLeft;
    }

    @Override
    public boolean hasAnyMarkingText() {
        BlockState state = getBlockState();
        if (!overlayDirty && cachedOverlayState == state) {
            return cachedHasMarkingText;
        }
        hasVisualOverlay();
        return cachedHasMarkingText;
    }

    public boolean hasVisualOverlay() {
        BlockState state = getBlockState();
        if (!overlayDirty && cachedOverlayState == state) {
            return cachedHasVisualOverlay;
        }
        boolean hasText = false;
        String[] active = markingStyle() == PanelMarkingStyle.SERIES_25 ? series25Fields : fields;
        for (String v : active) {
            if (v != null && !v.isBlank()) {
                hasText = true;
                break;
            }
        }
        cachedHasMarkingText = hasText;
        boolean isRoot = true;
        if (state != null && state.getBlock() instanceof VehicleMarkingSurface surface) {
            isRoot = surface.markingRoot(level, worldPosition, state).equals(worldPosition);
        }
        boolean result = false;
        if (isRoot) {
            result = harmony[0] != 0 || harmony[1] != 0
                    || !labels[0].text().isEmpty() || !labels[1].text().isEmpty()
                    || hasText;
            if (!result && state != null && state.hasProperty(PanelDisplayMount.PROPERTY)
                    && state.getValue(PanelDisplayMount.PROPERTY) != PanelDisplayMount.NONE) {
                result = true;
            }
        }
        cachedOverlayState = state;
        cachedHasVisualOverlay = result;
        overlayDirty = false;
        return result;
    }

    @Override
    public void update(String[] values, boolean left) {
        if (values == null || values.length != fields.length) return;
        for (int i = 0; i < fields.length; i++) {
            fields[i] = DisplayText.clean(values[i]);
        }
        descriptionLeft = left;
        for (String f : fields) {
            if (!f.isBlank()) {
                markingStyle = PanelMarkingStyle.EMU_3;
                break;
            }
        }
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void updateFull(PanelMarkingStyle style, String[] values, int color, boolean left) {
        PanelMarkingStyle target = style == null ? defaultStyle(getBlockState()) : style;
        if (target == PanelMarkingStyle.SERIES_25) {
            if (values == null || values.length != series25Fields.length) return;
            for (int i = 0; i < series25Fields.length; i++) {
                series25Fields[i] = DisplayText.clean(values[i]);
            }
        } else {
            if (values == null || values.length != fields.length) return;
            for (int i = 0; i < fields.length; i++) {
                fields[i] = DisplayText.clean(values[i]);
            }
        }
        markingStyle = target;
        markingColor = color & 0xFFFFFF;
        descriptionLeft = left;
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void clearMarkingText() {
        Arrays.fill(fields, "");
        Arrays.fill(series25Fields, "");
        descriptionLeft = false;
        markingStyle = defaultStyle(getBlockState());
        markingColor = defaultColor(getBlockState());
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void toggleDescription() {
        descriptionLeft = !descriptionLeft;
        markOverlayDirty();
        setChanged();
        sendData();
    }

    public boolean hasMarkings() {
        for (String f : fields) if (!f.isBlank()) return true;
        for (String f : series25Fields) if (!f.isBlank()) return true;
        for (int h : harmony) if (h != 0) return true;
        for (PanelText label : labels) if (!label.text().isEmpty()) return true;
        return false;
    }

    public void clearMarkings() {
        Arrays.fill(fields, "");
        Arrays.fill(series25Fields, "");
        Arrays.fill(harmony, 0);
        Arrays.fill(labels, PanelText.EMPTY);
        descriptionLeft = false;
        markingSlot = 0;
        markingStyle = defaultStyle(getBlockState());
        markingColor = defaultColor(getBlockState());
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        writeAppearance(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag) {
        super.writeSafe(tag);
        writeAppearance(tag);
    }

    private void writeAppearance(CompoundTag tag) {
        if (!carriageNumber.isEmpty()) tag.putString(PassengerCarriageNumber.TAG, carriageNumber);
        for (int i = 0; i < fields.length; i++) writeMarking(tag, "CarriageMarking" + i, fields[i]);
        for (int i = 0; i < series25Fields.length; i++) writeMarking(tag, "CarriageMarking25_" + i, series25Fields[i]);
        tag.putString("CarriageMarkingStyle", markingStyle().serializedName());
        tag.putInt("CarriageMarkingColor", markingColor);
        tag.putBoolean("DescriptionLeft", descriptionLeft);
        tag.putInt("CarriageMarkingSlot", markingSlot);
        tag.putIntArray("HarmonyLogos", harmony);
        for (int i = 0; i < labels.length; i++) {
            if (!labels[i].text().isEmpty()) tag.put("PanelText" + i, labels[i].save());
        }
    }

    private static void writeMarking(CompoundTag tag, String key, String value) {
        if (DisplayText.fitsModifiedUtf(value)) tag.putString(key, value);
        else tag.putByteArray(key, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String readMarking(CompoundTag tag, String key) {
        return DisplayText.clean(tag.contains(key, Tag.TAG_BYTE_ARRAY)
                ? new String(tag.getByteArray(key), java.nio.charset.StandardCharsets.UTF_8) : tag.getString(key));
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        carriageNumber = PassengerCarriageNumber.sanitize(tag.getString(PassengerCarriageNumber.TAG));
        for (int i = 0; i < fields.length; i++) {
            fields[i] = readMarking(tag, "CarriageMarking" + i);
        }
        for (int i = 0; i < series25Fields.length; i++) {
            series25Fields[i] = readMarking(tag, "CarriageMarking25_" + i);
        }
        boolean hasLegacyText = Arrays.stream(fields).anyMatch(v -> !v.isBlank());
        boolean hasSeries25Text = Arrays.stream(series25Fields).anyMatch(v -> !v.isBlank());
        if (tag.contains("CarriageMarkingStyle", Tag.TAG_STRING)) {
            markingStyle = PanelMarkingStyle.fromName(tag.getString("CarriageMarkingStyle"), defaultStyle(getBlockState()));
        } else if (hasLegacyText) {
            markingStyle = PanelMarkingStyle.EMU_3;
        } else if (hasSeries25Text) {
            markingStyle = PanelMarkingStyle.SERIES_25;
        } else {
            markingStyle = defaultStyle(getBlockState());
        }
        if (tag.contains("CarriageMarkingColor", Tag.TAG_ANY_NUMERIC)) {
            markingColor = tag.getInt("CarriageMarkingColor") & 0xFFFFFF;
        } else {
            markingColor = hasLegacyText && !hasSeries25Text ? SignTypography.EMU_DARK : defaultColor(getBlockState());
        }
        descriptionLeft = tag.getBoolean("DescriptionLeft");
        markingSlot = Math.max(0, Math.min(1, tag.getInt("CarriageMarkingSlot")));
        for (int i = 0; i < labels.length; i++) {
            labels[i] = tag.contains("PanelText" + i) ? PanelText.load(tag.getCompound("PanelText" + i)) : PanelText.EMPTY;
        }
        boolean hadOverlay = !overlayDirty && cachedHasVisualOverlay;
        int[] logos = tag.getIntArray("HarmonyLogos");
        for (int i = 0; i < 2; i++) {
            harmony[i] = i < logos.length && logos[i] >= 1 && logos[i] <= 2 ? logos[i] : 0;
        }
        markOverlayDirty();
        if (clientPacket && level != null && level.isClientSide) {
            boolean nowOverlay = hasVisualOverlay();
            if (nowOverlay != hadOverlay) {
                BlockState st = getBlockState();
                level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_IMMEDIATE);
            }
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("gui.hexie.carriage_marking.title");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new CarriageMarkingMenu(id, inventory, this);
    }
}
