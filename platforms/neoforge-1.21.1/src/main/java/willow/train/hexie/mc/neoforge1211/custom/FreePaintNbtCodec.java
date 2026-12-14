package willow.train.hexie.mc.neoforge1211.custom;

import java.util.EnumMap;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Outer-boundary save-compatible MC 1.21.1 NBT &amp; buffer codecs for `:core` {@link PanelConfig} /
 * {@link FreePaintPanelCellData} ({@code FreePaint}), {@link RoofConfig} / {@link FreePaintRoofCellData}
 * ({@code FreePaintRoof}), and {@link PaintPresetEntry}, preserving all {@code H:\hexie} NBT keys verbatim.
 */
public final class FreePaintNbtCodec {
    public static final String PANEL_NBT_KEY = PanelConfig.NBT_KEY;
    public static final String ROOF_NBT_KEY = RoofConfig.NBT_KEY;
    public static final String OMNI_NBT_KEY = OmniConfig.NBT_KEY;

    private FreePaintNbtCodec() {}

    private static PaintResolution readResolution(CompoundTag tag) {
        // Older Omni blocks and presets stored the full key. Current saves use Res.
        return PaintResolution.fromSize(tag.contains("Res", Tag.TAG_ANY_NUMERIC)
                ? tag.getInt("Res") : tag.getInt("Resolution"));
    }

    public static CompoundTag writePanel(PanelConfig cfg) {
        PanelConfig c = cfg != null ? cfg : PanelConfig.DEFAULT;
        CompoundTag tag = new CompoundTag();
        if (!c.frontHash().isEmpty()) tag.putString("FrontHash", c.frontHash());
        if (!c.backHash().isEmpty()) tag.putString("BackHash", c.backHash());
        tag.putInt("Res", c.resolution().size());
        tag.putString("BackMode", c.backMode().name());
        if (c.sideMode() != PaintSideMode.AUTO_EDGE) tag.putString("SideMode", c.sideMode().name());
        if (!c.topHash().isEmpty()) tag.putString("TopHash", c.topHash());
        if (!c.bottomHash().isEmpty()) tag.putString("BottomHash", c.bottomHash());
        if (!c.leftHash().isEmpty()) tag.putString("LeftHash", c.leftHash());
        if (!c.rightHash().isEmpty()) tag.putString("RightHash", c.rightHash());
        tag.putFloat("Thickness", c.thickness());
        tag.putFloat("DepthOffset", c.depthOffset());
        tag.putInt("EdgeColor", c.edgeColorRgb());
        if (!c.presetId().isEmpty()) tag.putString("PresetId", c.presetId());
        if (!c.presetName().isEmpty()) tag.putString("PresetName", c.presetName());
        return tag;
    }

    public static PanelConfig readPanel(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return PanelConfig.DEFAULT;
        CompoundTag src = tag.contains(PANEL_NBT_KEY, Tag.TAG_COMPOUND) ? tag.getCompound(PANEL_NBT_KEY) : tag;
        if (src.isEmpty()) return PanelConfig.DEFAULT;
        return new PanelConfig(
                src.getString("FrontHash"),
                src.getString("BackHash"),
                readResolution(src),
                PaintBackMode.byName(src.getString("BackMode")),
                PaintSideMode.byName(src.getString("SideMode")),
                src.getString("TopHash"),
                src.getString("BottomHash"),
                src.getString("LeftHash"),
                src.getString("RightHash"),
                src.contains("Thickness") ? src.getFloat("Thickness") : PaintLimits.DEFAULT_THICKNESS,
                src.contains("DepthOffset") ? src.getFloat("DepthOffset") : PaintLimits.DEFAULT_DEPTH_OFFSET,
                src.contains("EdgeColor") ? src.getInt("EdgeColor") : PanelConfig.DEFAULT_EDGE_COLOR,
                src.getString("PresetId"),
                src.getString("PresetName")
        );
    }

    /** Encodes a Z0 SSOT {@link FreePaintPanelCellData} into the exact inner {@code FreePaint} compound tag. */
    public static CompoundTag writePanelCellData(FreePaintPanelCellData data) {
        return writePanel(PanelConfig.fromCellData(data));
    }

    /** Writes a Z0 SSOT {@link FreePaintPanelCellData} into a world BlockEntity root tag under {@code "FreePaint"}. */
    public static void writePanelBlockEntityTag(CompoundTag beTag, FreePaintPanelCellData data) {
        Objects.requireNonNull(beTag, "beTag");
        beTag.put(PANEL_NBT_KEY, writePanelCellData(data));
    }

    /** Decodes a world BlockEntity root tag (or bare {@code FreePaint} inner tag) into Z0 {@link FreePaintPanelCellData}. */
    public static FreePaintPanelCellData readPanelCellData(CompoundTag tag) {
        return readPanel(tag).toCellData();
    }

    public static void writePanelBuf(FriendlyByteBuf buf, PanelConfig cfg) {
        PanelConfig c = cfg != null ? cfg : PanelConfig.DEFAULT;
        buf.writeUtf(c.frontHash(), 64);
        buf.writeUtf(c.backHash(), 64);
        buf.writeVarInt(c.resolution().size());
        buf.writeEnum(c.backMode());
        buf.writeEnum(c.sideMode());
        buf.writeUtf(c.topHash(), 64);
        buf.writeUtf(c.bottomHash(), 64);
        buf.writeUtf(c.leftHash(), 64);
        buf.writeUtf(c.rightHash(), 64);
        buf.writeFloat(c.thickness());
        buf.writeFloat(c.depthOffset());
        buf.writeInt(c.edgeColorRgb());
        buf.writeUtf(c.presetId(), 64);
        buf.writeUtf(c.presetName(), PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static PanelConfig readPanelBuf(FriendlyByteBuf buf) {
        String front = buf.readUtf(64);
        String back = buf.readUtf(64);
        int res = buf.readVarInt();
        PaintBackMode backMode = buf.readEnum(PaintBackMode.class);
        PaintSideMode sideMode = buf.readEnum(PaintSideMode.class);
        String top = buf.readUtf(64);
        String bottom = buf.readUtf(64);
        String left = buf.readUtf(64);
        String right = buf.readUtf(64);
        float thick = buf.readFloat();
        float offset = buf.readFloat();
        int edge = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new PanelConfig(front, back, PaintResolution.fromSize(res), backMode, sideMode,
                top, bottom, left, right, thick, offset, edge, pid, pname);
    }

    public static CompoundTag writeRoof(RoofConfig cfg) {
        RoofConfig c = cfg != null ? cfg : RoofConfig.DEFAULT;
        CompoundTag tag = new CompoundTag();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = c.hash(slot);
            if (!h.isEmpty()) tag.putString(slot.nbtKey(), h);
        }
        tag.putInt("Res", c.resolution().size());
        tag.putFloat("WallHeight", c.wallHeight());
        tag.putFloat("VerticalOffset", c.verticalOffset());
        tag.putBoolean("GutterEnabled", c.gutterEnabled());
        tag.putInt("GutterColor", c.gutterColorRgb());
        tag.putInt("EdgeColor", c.edgeColorRgb());
        if (!c.presetId().isEmpty()) tag.putString("PresetId", c.presetId());
        if (!c.presetName().isEmpty()) tag.putString("PresetName", c.presetName());
        return tag;
    }

    public static RoofConfig readRoof(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return RoofConfig.DEFAULT;
        CompoundTag src = tag.contains(ROOF_NBT_KEY, Tag.TAG_COMPOUND) ? tag.getCompound(ROOF_NBT_KEY) : tag;
        if (src.isEmpty()) return RoofConfig.DEFAULT;
        EnumMap<RoofPaintSlot, String> map = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = src.getString(slot.nbtKey());
            if (PaintLimits.isValidHash(h)) map.put(slot, h);
        }
        return new RoofConfig(
                map,
                readResolution(src),
                src.contains("WallHeight") ? src.getFloat("WallHeight") : RoofConfig.DEFAULT_WALL_HEIGHT,
                src.contains("VerticalOffset") ? src.getFloat("VerticalOffset") : RoofConfig.DEFAULT_VERTICAL_OFFSET,
                !src.contains("GutterEnabled") || src.getBoolean("GutterEnabled"),
                src.contains("GutterColor") ? src.getInt("GutterColor") : RoofConfig.DEFAULT_GUTTER_COLOR,
                src.contains("EdgeColor") ? src.getInt("EdgeColor") : RoofConfig.DEFAULT_EDGE_COLOR,
                src.getString("PresetId"),
                src.getString("PresetName")
        );
    }

    /** Encodes a Z0 SSOT {@link FreePaintRoofCellData} into the exact inner {@code FreePaintRoof} compound tag. */
    public static CompoundTag writeRoofCellData(FreePaintRoofCellData data) {
        return writeRoof(RoofConfig.fromCellData(data));
    }

    /** Writes a Z0 SSOT {@link FreePaintRoofCellData} into a world BlockEntity root tag under {@code "FreePaintRoof"}. */
    public static void writeRoofBlockEntityTag(CompoundTag beTag, FreePaintRoofCellData data) {
        Objects.requireNonNull(beTag, "beTag");
        beTag.put(ROOF_NBT_KEY, writeRoofCellData(data));
    }

    /** Decodes a world BlockEntity root tag (or bare {@code FreePaintRoof} inner tag) into Z0 {@link FreePaintRoofCellData}. */
    public static FreePaintRoofCellData readRoofCellData(CompoundTag tag) {
        return readRoof(tag).toCellData();
    }

    public static void writeRoofBuf(FriendlyByteBuf buf, RoofConfig cfg) {
        RoofConfig c = cfg != null ? cfg : RoofConfig.DEFAULT;
        int mask = 0;
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if (!c.hash(slot).isEmpty()) mask |= (1 << slot.ordinal());
        }
        buf.writeVarInt(mask);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if ((mask & (1 << slot.ordinal())) != 0) buf.writeUtf(c.hash(slot), 64);
        }
        buf.writeVarInt(c.resolution().size());
        buf.writeFloat(c.wallHeight());
        buf.writeFloat(c.verticalOffset());
        buf.writeBoolean(c.gutterEnabled());
        buf.writeInt(c.gutterColorRgb());
        buf.writeInt(c.edgeColorRgb());
        buf.writeUtf(c.presetId(), 64);
        buf.writeUtf(c.presetName(), PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static RoofConfig readRoofBuf(FriendlyByteBuf buf) {
        int mask = buf.readVarInt();
        EnumMap<RoofPaintSlot, String> map = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if ((mask & (1 << slot.ordinal())) != 0) {
                String h = buf.readUtf(64);
                if (PaintLimits.isValidHash(h)) map.put(slot, h);
            }
        }
        int res = buf.readVarInt();
        float wh = buf.readFloat();
        float vo = buf.readFloat();
        boolean ge = buf.readBoolean();
        int gc = buf.readInt();
        int ec = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new RoofConfig(map, PaintResolution.fromSize(res), wh, vo, ge, gc, ec, pid, pname);
    }

    public static CompoundTag writeOmni(OmniConfig cfg) {
        OmniConfig c = cfg != null ? cfg : OmniConfig.DEFAULT;
        CompoundTag tag = new CompoundTag();
        if (!c.frontHash().isEmpty()) tag.putString("FrontHash", c.frontHash());
        if (!c.backHash().isEmpty()) tag.putString("BackHash", c.backHash());
        if (!c.topHash().isEmpty()) tag.putString("TopHash", c.topHash());
        if (!c.bottomHash().isEmpty()) tag.putString("BottomHash", c.bottomHash());
        if (!c.leftHash().isEmpty()) tag.putString("LeftHash", c.leftHash());
        if (!c.rightHash().isEmpty()) tag.putString("RightHash", c.rightHash());
        tag.putInt("Res", c.resolution().size());
        tag.putFloat("SizeX", c.sizeX());
        tag.putFloat("SizeY", c.sizeY());
        tag.putFloat("SizeZ", c.sizeZ());
        tag.putFloat("OffsetX", c.offsetX());
        tag.putFloat("OffsetY", c.offsetY());
        tag.putFloat("OffsetZ", c.offsetZ());
        tag.putString("UvMode", c.uvMode().serializedName());
        tag.putString("FaceMode", c.faceMode().serializedName());
        tag.putBoolean("NoCollision", c.noCollision());
        tag.putInt("EdgeColor", c.edgeColorRgb());
        if (!c.presetId().isEmpty()) tag.putString("PresetId", c.presetId());
        if (!c.presetName().isEmpty()) tag.putString("PresetName", c.presetName());
        return tag;
    }

    public static OmniConfig readOmni(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return OmniConfig.DEFAULT;
        CompoundTag src = tag.contains(OMNI_NBT_KEY, Tag.TAG_COMPOUND) ? tag.getCompound(OMNI_NBT_KEY) : tag;
        if (src.isEmpty()) return OmniConfig.DEFAULT;
        return new OmniConfig(
                src.getString("FrontHash"),
                src.getString("BackHash"),
                src.getString("TopHash"),
                src.getString("BottomHash"),
                src.getString("LeftHash"),
                src.getString("RightHash"),
                readResolution(src),
                src.contains("SizeX") ? src.getFloat("SizeX") : OmniConfig.DEFAULT_SIZE,
                src.contains("SizeY") ? src.getFloat("SizeY") : OmniConfig.DEFAULT_SIZE,
                src.contains("SizeZ") ? src.getFloat("SizeZ") : OmniConfig.DEFAULT_SIZE,
                src.contains("OffsetX") ? src.getFloat("OffsetX") : OmniConfig.DEFAULT_OFFSET,
                src.contains("OffsetY") ? src.getFloat("OffsetY") : OmniConfig.DEFAULT_OFFSET,
                src.contains("OffsetZ") ? src.getFloat("OffsetZ") : OmniConfig.DEFAULT_OFFSET,
                OmniUvMode.fromName(src.getString("UvMode")),
                OmniFaceMode.fromName(src.getString("FaceMode")),
                src.getBoolean("NoCollision"),
                src.contains("EdgeColor") ? src.getInt("EdgeColor") : OmniConfig.DEFAULT_EDGE_COLOR,
                src.getString("PresetId"),
                src.getString("PresetName")
        );
    }

    public static CompoundTag writeOmniCellData(FreePaintOmniCellData data) {
        return writeOmni(OmniConfig.fromCellData(data));
    }

    public static void writeOmniBlockEntityTag(CompoundTag beTag, FreePaintOmniCellData data) {
        Objects.requireNonNull(beTag, "beTag");
        beTag.put(OMNI_NBT_KEY, writeOmniCellData(data));
    }

    public static FreePaintOmniCellData readOmniCellData(CompoundTag tag) {
        return readOmni(tag).toCellData();
    }

    public static void writeOmniBuf(FriendlyByteBuf buf, OmniConfig cfg) {
        OmniConfig c = cfg != null ? cfg : OmniConfig.DEFAULT;
        buf.writeUtf(c.frontHash(), 64);
        buf.writeUtf(c.backHash(), 64);
        buf.writeUtf(c.topHash(), 64);
        buf.writeUtf(c.bottomHash(), 64);
        buf.writeUtf(c.leftHash(), 64);
        buf.writeUtf(c.rightHash(), 64);
        buf.writeVarInt(c.resolution().size());
        buf.writeFloat(c.sizeX());
        buf.writeFloat(c.sizeY());
        buf.writeFloat(c.sizeZ());
        buf.writeFloat(c.offsetX());
        buf.writeFloat(c.offsetY());
        buf.writeFloat(c.offsetZ());
        buf.writeEnum(c.uvMode());
        buf.writeEnum(c.faceMode());
        buf.writeBoolean(c.noCollision());
        buf.writeInt(c.edgeColorRgb());
        buf.writeUtf(c.presetId(), 64);
        buf.writeUtf(c.presetName(), PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static OmniConfig readOmniBuf(FriendlyByteBuf buf) {
        String front = buf.readUtf(64);
        String back = buf.readUtf(64);
        String top = buf.readUtf(64);
        String bottom = buf.readUtf(64);
        String left = buf.readUtf(64);
        String right = buf.readUtf(64);
        int res = buf.readVarInt();
        float sx = buf.readFloat(), sy = buf.readFloat(), sz = buf.readFloat();
        float ox = buf.readFloat(), oy = buf.readFloat(), oz = buf.readFloat();
        OmniUvMode uvMode = buf.readEnum(OmniUvMode.class);
        OmniFaceMode faceMode = buf.readEnum(OmniFaceMode.class);
        boolean noCollision = buf.readBoolean();
        int edge = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new OmniConfig(front, back, top, bottom, left, right,
                PaintResolution.fromSize(res), sx, sy, sz, ox, oy, oz,
                uvMode, faceMode, noCollision, edge, pid, pname);
    }

    public static CompoundTag writePreset(PaintPresetEntry entry) {
        Objects.requireNonNull(entry, "entry");
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", entry.id());
        tag.putString("Name", entry.name());
        if (entry.isOmni()) {
            tag.putString("PresetKind", "omni");
            tag.put(OMNI_NBT_KEY, writeOmni(entry.omniConfig()));
        } else if (entry.isRoof()) {
            tag.putString("PresetKind", "roof");
            tag.put(ROOF_NBT_KEY, writeRoof(entry.roofConfig()));
        } else {
            tag.put(PANEL_NBT_KEY, writePanel(entry.panelConfig()));
        }
        tag.putString("Author", entry.authorName());
        tag.putLong("UpdatedAt", entry.updatedAtEpochMs());
        return tag;
    }

    public static PaintPresetEntry readPreset(CompoundTag tag) {
        if (tag == null) return null;
        String id = tag.getString("Id");
        if (id.isEmpty()) return null;
        String name = tag.getString("Name");
        String author = tag.getString("Author");
        long ts = tag.getLong("UpdatedAt");
        String kind = tag.getString("PresetKind");
        if ("omni".equals(kind) || tag.contains(OMNI_NBT_KEY, Tag.TAG_COMPOUND)) {
            return PaintPresetEntry.ofOmni(id, name, readOmni(tag), author, ts);
        }
        if ("roof".equals(kind) || tag.contains(ROOF_NBT_KEY, Tag.TAG_COMPOUND)) {
            return PaintPresetEntry.ofRoof(id, name, readRoof(tag), author, ts);
        }
        return PaintPresetEntry.ofPanel(id, name, readPanel(tag), author, ts);
    }

    public static void writePresetBuf(FriendlyByteBuf buf, PaintPresetEntry entry) {
        Objects.requireNonNull(entry, "entry");
        buf.writeUtf(entry.id(), 64);
        buf.writeUtf(entry.name(), PaintLimits.MAX_PRESET_NAME_LENGTH);
        int kind = entry.isOmni() ? 2 : (entry.isRoof() ? 1 : 0);
        buf.writeByte(kind);
        if (kind == 2) {
            writeOmniBuf(buf, entry.omniConfig());
        } else if (kind == 1) {
            writeRoofBuf(buf, entry.roofConfig());
        } else {
            writePanelBuf(buf, entry.panelConfig());
        }
        buf.writeUtf(entry.authorName(), 64);
        buf.writeLong(entry.updatedAtEpochMs());
    }

    public static PaintPresetEntry readPresetBuf(FriendlyByteBuf buf) {
        String id = buf.readUtf(64);
        String name = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        int kind = buf.readByte() & 0xFF;
        if (kind == 2) {
            OmniConfig oc = readOmniBuf(buf);
            String author = buf.readUtf(64);
            long ts = buf.readLong();
            return PaintPresetEntry.ofOmni(id, name, oc, author, ts);
        }
        if (kind == 1) {
            RoofConfig rc = readRoofBuf(buf);
            String author = buf.readUtf(64);
            long ts = buf.readLong();
            return PaintPresetEntry.ofRoof(id, name, rc, author, ts);
        }
        PanelConfig pc = readPanelBuf(buf);
        String author = buf.readUtf(64);
        long ts = buf.readLong();
        return PaintPresetEntry.ofPanel(id, name, pc, author, ts);
    }
}
