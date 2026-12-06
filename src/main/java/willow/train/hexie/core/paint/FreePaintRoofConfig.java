package willow.train.hexie.core.paint;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Immutable configuration for a placed or saved Free Paint Roof (随心涂·车棚).
 * <p>
 * Stores SHA-256 content hashes for all 9 split surface slots across the 3 customizable zones
 * (Wall, Eave/Ceiling/AC Deck, Crown), plus parametric geometry parameters:
 * <ul>
 *   <li>{@code wallHeight} (0..16, default 5): height of the red wall panel in 1/16 block units;
 *       bottom stays anchored at Y=0 (+ verticalOffset) while eave and crown lift smoothly with wallHeight.</li>
 *   <li>{@code verticalOffset} (-8..+8, default 0): fine vertical shift of the entire roof in 1/16 block units.</li>
 *   <li>{@code gutterEnabled} &amp; {@code gutterColorRgb}: rain gutter toggle and color.</li>
 *   <li>{@code edgeColorRgb}: cross-section end-cap trim color.</li>
 * </ul>
 */
public record FreePaintRoofConfig(
        Map<RoofPaintSlot, String> slotHashes,
        PaintResolution resolution,
        float wallHeight,
        float verticalOffset,
        boolean gutterEnabled,
        int gutterColorRgb,
        int edgeColorRgb,
        String presetId,
        String presetName
) {
    public static final String NBT_KEY = "FreePaintRoof";
    public static final float MIN_WALL_HEIGHT = 0.0f;
    public static final float MAX_WALL_HEIGHT = 16.0f;
    public static final float DEFAULT_WALL_HEIGHT = 5.0f;
    public static final float MIN_VERTICAL_OFFSET = -8.0f;
    public static final float MAX_VERTICAL_OFFSET = 8.0f;
    public static final float DEFAULT_VERTICAL_OFFSET = 0.0f;
    public static final int DEFAULT_GUTTER_COLOR = 0xE27920; // 25G rain gutter orange
    public static final int DEFAULT_EDGE_COLOR = 0x7A7E86;   // 25G carriage roof grey

    public static final FreePaintRoofConfig DEFAULT = new FreePaintRoofConfig(
            Map.of(),
            PaintResolution.RES_16,
            DEFAULT_WALL_HEIGHT,
            DEFAULT_VERTICAL_OFFSET,
            true,
            DEFAULT_GUTTER_COLOR,
            DEFAULT_EDGE_COLOR,
            "",
            ""
    );

    public FreePaintRoofConfig {
        EnumMap<RoofPaintSlot, String> clean = new EnumMap<>(RoofPaintSlot.class);
        if (slotHashes != null) {
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                String h = slotHashes.get(slot);
                if (h != null && PaintLimits.isValidHash(h)) {
                    clean.put(slot, h);
                }
            }
        }
        slotHashes = Collections.unmodifiableMap(clean);
        resolution = resolution != null ? resolution : PaintResolution.RES_16;
        wallHeight = clampWallHeight(wallHeight);
        verticalOffset = clampVerticalOffset(verticalOffset);
        gutterColorRgb = gutterColorRgb & 0xFFFFFF;
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = presetId != null ? presetId.trim() : "";
        presetName = PaintLimits.sanitizePresetName(presetName);
    }

    public static float clampWallHeight(float h) {
        return PaintLimits.quantizeTenth(Math.max(MIN_WALL_HEIGHT, Math.min(MAX_WALL_HEIGHT, h)));
    }

    public static float clampVerticalOffset(float offset) {
        return PaintLimits.quantizeTenth(Math.max(MIN_VERTICAL_OFFSET, Math.min(MAX_VERTICAL_OFFSET, offset)));
    }

    public String hash(RoofPaintSlot slot) {
        if (slot == null) return "";
        return slotHashes.getOrDefault(slot, "");
    }

    public boolean hasTexture(RoofPaintSlot slot) {
        return !hash(slot).isEmpty();
    }

    public boolean hasAnyTexture() {
        return !slotHashes.isEmpty();
    }

    public Set<String> allReferencedHashes() {
        if (slotHashes.isEmpty()) return Set.of();
        Set<String> set = new LinkedHashSet<>(slotHashes.size());
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = slotHashes.get(slot);
            if (h != null && !h.isEmpty()) set.add(h);
        }
        return set;
    }

    public FreePaintRoofConfig withSlotHash(RoofPaintSlot slot, String hash) {
        EnumMap<RoofPaintSlot, String> next = new EnumMap<>(RoofPaintSlot.class);
        next.putAll(slotHashes);
        if (hash != null && PaintLimits.isValidHash(hash)) {
            next.put(slot, hash);
        } else {
            next.remove(slot);
        }
        return new FreePaintRoofConfig(next, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
    }

    public FreePaintRoofConfig withSlotHashes(Map<RoofPaintSlot, String> hashes) {
        return new FreePaintRoofConfig(hashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
    }

    public FreePaintRoofConfig withGeometry(float newWallHeight, float newVerticalOffset) {
        return new FreePaintRoofConfig(slotHashes, resolution, newWallHeight, newVerticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
    }

    public FreePaintRoofConfig withGutter(boolean enabled, int rgb) {
        return new FreePaintRoofConfig(slotHashes, resolution, wallHeight, verticalOffset,
                enabled, rgb, edgeColorRgb, presetId, presetName);
    }

    public FreePaintRoofConfig withEdgeColor(int rgb) {
        return new FreePaintRoofConfig(slotHashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, rgb, presetId, presetName);
    }

    public FreePaintRoofConfig withPreset(String id, String name) {
        return new FreePaintRoofConfig(slotHashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, id, name);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = slotHashes.get(slot);
            if (h != null && !h.isEmpty()) {
                tag.putString(slot.nbtKey(), h);
            }
        }
        tag.putInt("Res", resolution.size());
        tag.putFloat("WallHeight", wallHeight);
        tag.putFloat("VerticalOffset", verticalOffset);
        tag.putBoolean("GutterEnabled", gutterEnabled);
        tag.putInt("GutterColor", gutterColorRgb);
        tag.putInt("EdgeColor", edgeColorRgb);
        if (!presetId.isEmpty()) tag.putString("PresetId", presetId);
        if (!presetName.isEmpty()) tag.putString("PresetName", presetName);
        return tag;
    }

    public static FreePaintRoofConfig readNbt(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        CompoundTag src = tag.contains(NBT_KEY, CompoundTag.TAG_COMPOUND) ? tag.getCompound(NBT_KEY) : tag;
        if (src.isEmpty()) return DEFAULT;
        EnumMap<RoofPaintSlot, String> map = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = src.getString(slot.nbtKey());
            if (PaintLimits.isValidHash(h)) {
                map.put(slot, h);
            }
        }
        int res = src.contains("Res") ? src.getInt("Res") : 16;
        float wh = src.contains("WallHeight") ? src.getFloat("WallHeight") : DEFAULT_WALL_HEIGHT;
        float vo = src.contains("VerticalOffset") ? src.getFloat("VerticalOffset") : DEFAULT_VERTICAL_OFFSET;
        boolean ge = !src.contains("GutterEnabled") || src.getBoolean("GutterEnabled");
        int gc = src.contains("GutterColor") ? src.getInt("GutterColor") : DEFAULT_GUTTER_COLOR;
        int ec = src.contains("EdgeColor") ? src.getInt("EdgeColor") : DEFAULT_EDGE_COLOR;
        String pid = src.getString("PresetId");
        String pname = src.getString("PresetName");
        return new FreePaintRoofConfig(map, PaintResolution.fromSize(res), wh, vo, ge, gc, ec, pid, pname);
    }

    public void encode(FriendlyByteBuf buf) {
        int mask = 0;
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if (hasTexture(slot)) mask |= (1 << slot.ordinal());
        }
        buf.writeVarInt(mask);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if ((mask & (1 << slot.ordinal())) != 0) {
                buf.writeUtf(hash(slot), 64);
            }
        }
        buf.writeVarInt(resolution.size());
        buf.writeFloat(wallHeight);
        buf.writeFloat(verticalOffset);
        buf.writeBoolean(gutterEnabled);
        buf.writeInt(gutterColorRgb);
        buf.writeInt(edgeColorRgb);
        buf.writeUtf(presetId, 64);
        buf.writeUtf(presetName, PaintLimits.MAX_PRESET_NAME_LENGTH);
    }

    public static FreePaintRoofConfig decode(FriendlyByteBuf buf) {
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
        return new FreePaintRoofConfig(map, PaintResolution.fromSize(res), wh, vo, ge, gc, ec, pid, pname);
    }

    /** Fast deterministic signature for chunk/contraption mesh rebuild checks. */
    public long renderSignature() {
        long h = 17L;
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            h = h * 31L + Objects.hashCode(slotHashes.getOrDefault(slot, ""));
        }
        h = h * 31L + resolution.ordinal();
        h = h * 31L + Math.round(wallHeight * 10.0f);
        h = h * 31L + Math.round(verticalOffset * 10.0f);
        h = h * 31L + (gutterEnabled ? 1 : 0);
        h = h * 31L + gutterColorRgb;
        h = h * 31L + edgeColorRgb;
        return h;
    }
}
