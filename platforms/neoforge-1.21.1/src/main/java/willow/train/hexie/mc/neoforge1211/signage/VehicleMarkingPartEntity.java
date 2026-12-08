package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.SignageNbtCodec;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PanelTextData;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;

/**
 * Thin MC 1.21.1 root BlockEntity owning lower-body markings (EMU 3-field &amp; Series 25 5-field),
 * custom {@link PanelText} labels, Harmony ("和谐号") emblems, and electronic passenger displays.
 * Save-compatible with legacy {@code hexie:crh2a_part} via {@link SignageNbtCodec}.
 */
public final class VehicleMarkingPartEntity extends HexieBlockEntity
        implements MenuProvider, VehicleMarkingSurface.VehicleMarkings, PassengerDisplayPanel.PassengerDisplayHost {
    private PassengerDisplayPanel.PassengerDisplaySource passengerSource = () -> SignDataModels.PassengerDisplayInfo.EMPTY;
    private SignDataModels.VehicleMarkingData data;

    private boolean overlayDirty = true;
    private boolean cachedHasVisualOverlay;
    private boolean cachedHasMarkingText;
    private int overlayVersion;
    private BlockState cachedOverlayState;

    public VehicleMarkingPartEntity(BlockPos pos, BlockState state) {
        super(NeoForgeSignageRegistries.CRH2A_PART_BE.get(), pos, state);
        this.data = defaultData(state);
    }

    private static PanelMarkingStyle defaultStyle(BlockState state) {
        return state != null && state.getBlock() instanceof VehicleMarkingSurface surface
                ? surface.defaultMarkingStyle() : PanelMarkingStyle.EMU_3;
    }

    private static int defaultColor(BlockState state) {
        return state != null && state.getBlock() instanceof VehicleMarkingSurface surface
                ? surface.defaultMarkingColor() : SignTypography.EMU_DARK;
    }

    private static SignDataModels.VehicleMarkingData defaultData(BlockState state) {
        return new SignDataModels.VehicleMarkingData(
                "", defaultStyle(state),
                List.of("", "", ""),
                List.of("", "", "", "", ""),
                defaultColor(state), false, 0,
                0, 0,
                PanelTextData.EMPTY, PanelTextData.EMPTY);
    }

    public SignDataModels.VehicleMarkingData data() {
        return data;
    }

    @Override
    public void passengerDisplaySource(PassengerDisplayPanel.PassengerDisplaySource source) {
        this.passengerSource = source == null ? () -> SignDataModels.PassengerDisplayInfo.EMPTY : source;
    }

    @Override
    public SignDataModels.PassengerDisplayInfo passengerDisplay() {
        return passengerSource.read();
    }

    @Override
    public String carriageNumber() {
        return data.carriageNumber();
    }

    @Override
    public void setCarriageNumber(String number) {
        if (!PassengerCarriageNumber.valid(number) || data.carriageNumber().equals(number)) return;
        data = data.withCarriageNumber(number);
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
        return data.markingSlot();
    }

    @Override
    public void selectMarkingSlot(int slot) {
        int selected = Math.clamp(slot, 0, 1);
        if (data.markingSlot() == selected) return;
        data = data.withMarkingSlot(selected);
        setChanged();
        sendData();
    }

    @Override
    public PanelText panelText(int slot) {
        return PanelTextMenu.toCompat(data.panelText(Math.clamp(slot, 0, 1)));
    }

    @Override
    public void setPanelText(int slot, PanelText text) {
        int clamped = Math.clamp(slot, 0, 1);
        data = data.withPanelText(clamped, PanelTextMenu.toCore(text));
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public int harmony(int slot) {
        return data.harmony(Math.clamp(slot, 0, 1));
    }

    @Override
    public void setHarmony(int slot, int direction) {
        if (slot < 0 || slot >= SignDataModels.VehicleMarkingData.MAX_SLOTS
                || direction < 0 || direction > 2 || data.harmony(slot) == direction) return;
        data = data.withHarmony(slot, direction);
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
        if (slot >= 0 && slot < SignDataModels.VehicleMarkingData.MAX_SLOTS && data.harmony(slot) != 0) {
            setHarmony(slot, 3 - data.harmony(slot));
        }
    }

    @Override
    public String[] fields() {
        return data.emuFieldsArray();
    }

    @Override
    public String[] series25Fields() {
        return data.series25FieldsArray();
    }

    @Override
    public PanelMarkingStyle markingStyle() {
        return data.markingStyle();
    }

    @Override
    public int markingColor() {
        return data.markingColorRgb();
    }

    @Override
    public boolean descriptionLeft() {
        return data.descriptionLeft();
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
        boolean hasText = data.hasAnyMarkingText();
        cachedHasMarkingText = hasText;
        boolean isRoot = true;
        if (state != null && state.getBlock() instanceof VehicleMarkingSurface surface) {
            isRoot = surface.markingRoot(level, worldPosition, state).equals(worldPosition);
        }
        boolean result = false;
        if (isRoot) {
            result = data.harmonySlot0() != 0 || data.harmonySlot1() != 0
                    || !data.panelText0().text().isEmpty() || !data.panelText1().text().isEmpty()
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
        if (values == null || values.length != SignDataModels.VehicleMarkingData.EMU_FIELD_COUNT) return;
        String[] cleaned = new String[SignDataModels.VehicleMarkingData.EMU_FIELD_COUNT];
        boolean anyNonBlank = false;
        for (int i = 0; i < cleaned.length; i++) {
            cleaned[i] = SignTypography.clean(values[i], SignageNbtCodec.MAX_MARKING_FIELD_LENGTH);
            if (!cleaned[i].isBlank()) anyNonBlank = true;
        }
        PanelMarkingStyle nextStyle = anyNonBlank ? PanelMarkingStyle.EMU_3 : data.markingStyle();
        data = new SignDataModels.VehicleMarkingData(
                data.carriageNumber(), nextStyle, List.of(cleaned), data.series25Fields(),
                data.markingColorRgb(), left, data.markingSlot(),
                data.harmonySlot0(), data.harmonySlot1(), data.panelText0(), data.panelText1());
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void updateFull(PanelMarkingStyle style, String[] values, int color, boolean left) {
        PanelMarkingStyle target = style == null ? defaultStyle(getBlockState()) : style;
        List<String> nextEmu = data.emuFields();
        List<String> nextS25 = data.series25Fields();
        if (target == PanelMarkingStyle.SERIES_25) {
            if (values == null || values.length != SignDataModels.VehicleMarkingData.SERIES25_FIELD_COUNT) return;
            String[] cleaned = new String[SignDataModels.VehicleMarkingData.SERIES25_FIELD_COUNT];
            for (int i = 0; i < cleaned.length; i++) {
                cleaned[i] = SignTypography.clean(values[i], SignageNbtCodec.MAX_MARKING_FIELD_LENGTH);
            }
            nextS25 = List.of(cleaned);
        } else {
            if (values == null || values.length != SignDataModels.VehicleMarkingData.EMU_FIELD_COUNT) return;
            String[] cleaned = new String[SignDataModels.VehicleMarkingData.EMU_FIELD_COUNT];
            for (int i = 0; i < cleaned.length; i++) {
                cleaned[i] = SignTypography.clean(values[i], SignageNbtCodec.MAX_MARKING_FIELD_LENGTH);
            }
            nextEmu = List.of(cleaned);
        }
        data = new SignDataModels.VehicleMarkingData(
                data.carriageNumber(), target, nextEmu, nextS25,
                color & 0xFFFFFF, left, data.markingSlot(),
                data.harmonySlot0(), data.harmonySlot1(), data.panelText0(), data.panelText1());
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void clearMarkingText() {
        BlockState state = getBlockState();
        data = new SignDataModels.VehicleMarkingData(
                data.carriageNumber(), defaultStyle(state),
                List.of("", "", ""), List.of("", "", "", "", ""),
                defaultColor(state), false, data.markingSlot(),
                data.harmonySlot0(), data.harmonySlot1(), data.panelText0(), data.panelText1());
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    public void toggleDescription() {
        data = data.toggleDescription();
        markOverlayDirty();
        setChanged();
        sendData();
    }

    public boolean hasMarkings() {
        return data.hasAnyMarkings();
    }

    public void clearMarkings() {
        BlockState state = getBlockState();
        data = new SignDataModels.VehicleMarkingData(
                data.carriageNumber(), defaultStyle(state),
                List.of("", "", ""), List.of("", "", "", "", ""),
                defaultColor(state), false, 0,
                0, 0, PanelTextData.EMPTY, PanelTextData.EMPTY);
        markOverlayDirty();
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        SignageNbtCodec.writeVehicleMarkingData(tag, data);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        SignageNbtCodec.writeVehicleMarkingData(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        boolean hadOverlay = !overlayDirty && cachedHasVisualOverlay;
        data = SignageNbtCodec.readVehicleMarkingData(tag, getBlockState());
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
