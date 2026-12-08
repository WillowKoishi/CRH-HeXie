package willow.train.hexie.mc.forge1201.custom;

import java.util.EnumMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Save-compatible MC 1.21.1 NBT &amp; network codecs for `:core` {@link PanelConfig} ({@code FreePaint})
 * and {@link RoofConfig} ({@code FreePaintRoof}), matching {@code H:\hexie} field keys verbatim.
 */
public final class FreePaintNbtCodec {
    public static final String PANEL_NBT_KEY = "FreePaint";
    public static final String ROOF_NBT_KEY = "FreePaintRoof";

    private FreePaintNbtCodec() {}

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
        tag.putInt("Thickness", c.thickness());
        tag.putInt("DepthOffset", c.depthOffset());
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
                PaintResolution.fromSize(src.contains("Res") ? src.getInt("Res") : 16),
                PaintBackMode.byName(src.getString("BackMode")),
                PaintSideMode.byName(src.getString("SideMode")),
                src.getString("TopHash"),
                src.getString("BottomHash"),
                src.getString("LeftHash"),
                src.getString("RightHash"),
                src.contains("Thickness") ? src.getInt("Thickness") : PaintLimits.DEFAULT_THICKNESS,
                src.contains("DepthOffset") ? src.getInt("DepthOffset") : PaintLimits.DEFAULT_DEPTH_OFFSET,
                src.contains("EdgeColor") ? src.getInt("EdgeColor") : PaintLimits.DEFAULT_EDGE_COLOR,
                src.getString("PresetId"),
                src.getString("PresetName")
        );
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
        buf.writeVarInt(c.thickness());
        buf.writeVarInt(c.depthOffset());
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
        int thick = buf.readVarInt();
        int offset = buf.readVarInt();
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
        tag.putInt("WallHeight", c.wallHeight());
        tag.putInt("VerticalOffset", c.verticalOffset());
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
                PaintResolution.fromSize(src.contains("Res") ? src.getInt("Res") : 16),
                src.contains("WallHeight") ? src.getInt("WallHeight") : RoofConfig.DEFAULT_WALL_HEIGHT,
                src.contains("VerticalOffset") ? src.getInt("VerticalOffset") : RoofConfig.DEFAULT_VERTICAL_OFFSET,
                !src.contains("GutterEnabled") || src.getBoolean("GutterEnabled"),
                src.contains("GutterColor") ? src.getInt("GutterColor") : RoofConfig.DEFAULT_GUTTER_COLOR,
                src.contains("EdgeColor") ? src.getInt("EdgeColor") : RoofConfig.DEFAULT_EDGE_COLOR,
                src.getString("PresetId"),
                src.getString("PresetName")
        );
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
        buf.writeVarInt(c.wallHeight());
        buf.writeVarInt(c.verticalOffset());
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
        int wh = buf.readVarInt();
        int vo = buf.readVarInt();
        boolean ge = buf.readBoolean();
        int gc = buf.readInt();
        int ec = buf.readInt();
        String pid = buf.readUtf(64);
        String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
        return new RoofConfig(map, PaintResolution.fromSize(res), wh, vo, ge, gc, ec, pid, pname);
    }
}
