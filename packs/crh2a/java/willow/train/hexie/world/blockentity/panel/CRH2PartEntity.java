package willow.train.hexie.world.blockentity.panel;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews;
import willow.train.hexie.bridge.world.PartBlockBridge;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.display.PassengerDisplaySource;
import willow.train.hexie.core.api.display.PassengerDisplayState;
import willow.train.hexie.core.api.panel.PanelMarkingColors;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.blockentity.sign.GroundStationSignEntity;
import willow.train.hexie.world.blocks.parts.PanelText;
import willow.train.hexie.world.blocks.parts.VehicleMarkingSurface;
import willow.train.hexie.world.blocks.parts.VehicleMarkings;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/** The panel root owns its lower-body markings; proxy cells resolve all editing to that root. */
public final class CRH2PartEntity extends HexieBlockEntity implements MenuProvider, VehicleMarkings,
        PassengerDisplayHost, BlockEntityViews.CRH2PartEntityView {
    private PassengerDisplaySource passengerSource =
            () -> PassengerDisplayState.EMPTY;
    @Override public void passengerDisplaySource(PassengerDisplaySource source) { passengerSource = source; }
    @Override public PassengerDisplayState passengerDisplay() { return passengerSource.read(); }
    private String carriageNumber = "";
    @Override public String carriageNumber() { return carriageNumber; }
    @Override public void setCarriageNumber(String number) {
        if (!PassengerCarriageNumber.valid(number) || carriageNumber.equals(number)) return;
        carriageNumber = number;
        overlayVersion++;
        setChanged();
        sendData();
    }
    private final String[] fields = {"", "", ""};
    private final String[] series25Fields = {"", "", "", "", ""};
    private PanelMarkingStyle markingStyle;
    private int markingColor;
    private boolean descriptionLeft;
    private int markingSlot;
    public int markingSlot() { return markingSlot; }
    public void selectMarkingSlot(int slot) {
        int selected=Math.clamp(slot,0,1);
        if(markingSlot==selected)return;
        markingSlot=selected; setChanged(); sendData();
    }
    private final PartBlockBridge.PanelTextView[] labels = {PanelText.EMPTY, PanelText.EMPTY};
    @Override public PartBlockBridge.PanelTextView panelText(int slot) { return labels[slot]; }
    @Override public void setPanelText(int slot, PartBlockBridge.PanelTextView text) {
        labels[slot] = text;
        markOverlayDirty();
        setChanged();
        sendData();
    }
    private final int[] harmony={0,0};
    public int harmony(int slot) { return harmony[slot]; }
    @Override public void setHarmony(int slot, int direction) {
        if (slot < 0 || slot >= harmony.length || direction < 0 || direction > 2 || harmony[slot] == direction) return;
        harmony[slot] = direction;
        markOverlayDirty();
        setChanged();
        sendData();
    }
    private boolean overlayDirty = true;
    private boolean cachedHasVisualOverlay;
    private boolean cachedHasMarkingText;
    private int overlayVersion;
    private BlockState cachedOverlayState;

    @Override public int overlayVersion() { return overlayVersion; }

    private void markOverlayDirty() {
        this.overlayDirty = true;
        this.overlayVersion++;
    }
    public void attachHarmony(int slot) { setHarmony(slot, 1); }
    public void toggleHarmony(int slot) { if(harmony[slot]!=0) setHarmony(slot, 3-harmony[slot]); }
    public CRH2PartEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.CRH2A_PART.get(), pos, state);
        this.markingStyle = defaultStyle(state);
        this.markingColor = defaultColor(state);
    }
    private static PanelMarkingStyle defaultStyle(BlockState state) {
        return state != null && state.getBlock() instanceof VehicleMarkingSurface surface
                ? surface.defaultMarkingStyle() : PanelMarkingStyle.EMU_3;
    }
    private static int defaultColor(BlockState state) {
        return state != null && state.getBlock() instanceof VehicleMarkingSurface surface
                ? surface.defaultMarkingColor() : PanelMarkingColors.EMU_DARK;
    }
    @Override public String[] fields() { return fields.clone(); }
    @Override public String[] series25Fields() { return series25Fields.clone(); }
    @Override public PanelMarkingStyle markingStyle() { return markingStyle == null ? defaultStyle(getBlockState()) : markingStyle; }
    @Override public int markingColor() { return markingColor; }
    @Override public boolean descriptionLeft() { return descriptionLeft; }
    @Override public boolean hasAnyMarkingText() {
        BlockState state = getBlockState();
        if (!overlayDirty && cachedOverlayState == state) {
            return cachedHasMarkingText;
        }
        hasVisualOverlay();
        return cachedHasMarkingText;
    }

    @Override public boolean hasVisualOverlay() {
        BlockState state = getBlockState();
        if (!overlayDirty && cachedOverlayState == state) {
            return cachedHasVisualOverlay;
        }
        boolean hasText = false;
        String[] active = markingStyle() == PanelMarkingStyle.SERIES_25 ? series25Fields : fields;
        for (int i = 0; i < active.length; i++) {
            String v = active[i];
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
            if (!result && state != null) {
                var mountProp = HexieBridges.signBlock().panelDisplayMount().property();
                if (state.hasProperty(mountProp)
                        && state.getValue(mountProp) != willow.train.hexie.bridge.world.SignBlockBridge.PanelDisplayMount.NONE) {
                    result = true;
                }
            }
        }
        cachedOverlayState = state;
        cachedHasVisualOverlay = result;
        overlayDirty = false;
        return result;
    }

    @Override public void update(String[] values, boolean left) {
        if (values == null || values.length != fields.length) return;
        for (int i=0; i<fields.length; i++) fields[i]=GroundStationSignEntity.clean(values[i]);
        descriptionLeft=left;
        for (int i = 0; i < fields.length; i++) {
            if (!fields[i].isBlank()) {
                markingStyle = PanelMarkingStyle.EMU_3;
                break;
            }
        }
        markOverlayDirty();
        setChanged(); sendData();
    }
    @Override public void updateFull(PanelMarkingStyle style, String[] values, int color, boolean left) {
        PanelMarkingStyle target = style == null ? defaultStyle(getBlockState()) : style;
        if (target == PanelMarkingStyle.SERIES_25) {
            if (values == null || values.length != series25Fields.length) return;
            for (int i = 0; i < series25Fields.length; i++) series25Fields[i] = GroundStationSignEntity.clean(values[i]);
        } else {
            if (values == null || values.length != fields.length) return;
            for (int i = 0; i < fields.length; i++) fields[i] = GroundStationSignEntity.clean(values[i]);
        }
        markingStyle = target;
        markingColor = color & 0xFFFFFF;
        descriptionLeft = left;
        markOverlayDirty();
        setChanged();
        sendData();
    }
    @Override public void clearMarkingText() {
        Arrays.fill(fields, "");
        Arrays.fill(series25Fields, "");
        descriptionLeft = false;
        markingStyle = defaultStyle(getBlockState());
        markingColor = defaultColor(getBlockState());
        markOverlayDirty();
        setChanged();
        sendData();
    }
    @Override public void toggleDescription() { descriptionLeft=!descriptionLeft; overlayDirty = true; setChanged(); sendData(); }
    public boolean hasMarkings() {
        for (int i = 0; i < fields.length; i++) if (!fields[i].isBlank()) return true;
        for (int i = 0; i < series25Fields.length; i++) if (!series25Fields[i].isBlank()) return true;
        for (int i = 0; i < harmony.length; i++) if (harmony[i] != 0) return true;
        for (int i = 0; i < labels.length; i++) if (!labels[i].text().isEmpty()) return true;
        return false;
    }
    /** Remove user-applied content while keeping the panel and its passenger data source. */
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
    @Override protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        writeAppearance(tag);
    }
    @Override public void writeSafe(CompoundTag tag,HolderLookup.Provider registries) {
        super.writeSafe(tag,registries);writeAppearance(tag);
    }
    private void writeAppearance(CompoundTag tag) {
        PassengerCarriageNumber.write(tag, carriageNumber);
        for (int i=0;i<fields.length;i++) tag.putString("CarriageMarking"+i, fields[i]);
        for (int i=0;i<series25Fields.length;i++) tag.putString("CarriageMarking25_"+i, series25Fields[i]);
        tag.putString("CarriageMarkingStyle", markingStyle().serializedName());
        tag.putInt("CarriageMarkingColor", markingColor);
        tag.putBoolean("DescriptionLeft", descriptionLeft);
        tag.putInt("CarriageMarkingSlot", markingSlot);
        tag.putIntArray("HarmonyLogos",harmony);
        for (int i = 0; i < labels.length; i++)
            if (!labels[i].text().isEmpty()) tag.put("PanelText" + i, labels[i].save());
    }
    @Override protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        carriageNumber = PassengerCarriageNumber.read(tag);
        for (int i=0;i<fields.length;i++) fields[i]=GroundStationSignEntity.clean(tag.getString("CarriageMarking"+i));
        for (int i=0;i<series25Fields.length;i++)
            series25Fields[i]=tag.contains("CarriageMarking25_"+i, Tag.TAG_STRING)
                    ? GroundStationSignEntity.clean(tag.getString("CarriageMarking25_"+i)) : "";
        boolean hasLegacyText = Arrays.stream(fields).anyMatch(value -> !value.isBlank());
        boolean hasSeries25Text = Arrays.stream(series25Fields).anyMatch(value -> !value.isBlank());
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
            markingColor = hasLegacyText && !hasSeries25Text ? PanelMarkingColors.EMU_DARK : defaultColor(getBlockState());
        }
        descriptionLeft=tag.getBoolean("DescriptionLeft");
        markingSlot=Math.clamp(tag.getInt("CarriageMarkingSlot"),0,1);
        for (int i = 0; i < labels.length; i++)
            labels[i] = tag.contains("PanelText" + i) ? PanelText.load(tag.getCompound("PanelText" + i)) : PanelText.EMPTY;
        boolean hadOverlay = !overlayDirty && cachedHasVisualOverlay;
        var logos=tag.getIntArray("HarmonyLogos");
        for(int i=0;i<2;i++) harmony[i]=i<logos.length && logos[i]>=1 && logos[i]<=2 ? logos[i] : 0;
        markOverlayDirty();
        if (clientPacket && level != null && level.isClientSide) {
            boolean nowOverlay = hasVisualOverlay();
            if (nowOverlay != hadOverlay) {
                BlockState st = getBlockState();
                level.sendBlockUpdated(worldPosition, st, st, net.minecraft.world.level.block.Block.UPDATE_IMMEDIATE);
            }
        }
    }
    @Override public Component getDisplayName() { return Component.translatable("gui.hexie.carriage_marking.title"); }
    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return HexieBridges.menu().carriageMarkingMenu().create(id, inventory, this);
    }
}
