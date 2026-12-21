package willow.train.hexie.base.space.payload;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.Resolution;

/**
 * Pure-Java SSOT payload for {@code free_paint_roof} ({@code FreePaintRoofBlockEntity} / {@code FreePaintRoofConfig}):
 * 9 split roof surface slots across 3 zones (Wall, Eave, Crown), wall height (0..16, default 5),
 * vertical offset (-8..8, default 0), gutter settings, edge trim color, and preset metadata.
 */
public record FreePaintRoofCellData(
        Map<RoofSlot, String> slotHashes,
        Resolution resolution,
        float wallHeight,
        float verticalOffset,
        boolean gutterEnabled,
        int gutterColorRgb,
        int edgeColorRgb,
        String presetId,
        String presetName
) implements CellPayload {

    public static final float MIN_WALL_HEIGHT = 0.0f;
    public static final float MAX_WALL_HEIGHT = 16.0f;
    public static final float DEFAULT_WALL_HEIGHT = 5.0f;
    public static final float MIN_VERTICAL_OFFSET = -8.0f;
    public static final float MAX_VERTICAL_OFFSET = 8.0f;
    public static final float DEFAULT_VERTICAL_OFFSET = 0.0f;
    public static final int DEFAULT_GUTTER_COLOR = 0xE27920;
    public static final int DEFAULT_EDGE_COLOR = 0x7A7E86;

    public static final FreePaintRoofCellData DEFAULT = new FreePaintRoofCellData(
            Map.of(), Resolution.RES_16, DEFAULT_WALL_HEIGHT, DEFAULT_VERTICAL_OFFSET,
            true, DEFAULT_GUTTER_COLOR, DEFAULT_EDGE_COLOR, "", "");

    /** The 9 paintable surface slots verbatim to {@code RoofPaintSlot}. */
    public enum RoofSlot {
        WALL_OUTER(Zone.WALL, "WallOuter", 16.0f, true, false),
        WALL_INNER(Zone.WALL, "WallInner", 16.0f, true, false),
        EAVE_OUTER(Zone.EAVE, "EaveOuter", 7.0f, false, false),
        CEILING_SIDE(Zone.EAVE, "CeilingSide", 15.0f, false, false),
        CEILING_MID(Zone.EAVE, "CeilingMid", 8.0f, false, true),
        AC_DECK_SIDE(Zone.EAVE, "AcDeckSide", 14.0f, false, false),
        AC_DECK_MID(Zone.EAVE, "AcDeckMid", 8.0f, false, true),
        CROWN_SIDE(Zone.CROWN, "CrownSide", 16.0f, false, false),
        CROWN_MID(Zone.CROWN, "CrownMid", 8.0f, false, true);

        public enum Zone { WALL, EAVE, CROWN }

        private static final RoofSlot[] ALL = values();
        private final Zone zone;
        private final String nbtKey;
        private final float baseArcPixels;
        private final boolean wallHeightSliced;
        private final boolean midHalf;

        RoofSlot(Zone zone, String nbtKey, float baseArcPixels, boolean wallHeightSliced, boolean midHalf) {
            this.zone = zone;
            this.nbtKey = nbtKey;
            this.baseArcPixels = baseArcPixels;
            this.wallHeightSliced = wallHeightSliced;
            this.midHalf = midHalf;
        }

        public Zone zone() { return zone; }
        public String nbtKey() { return nbtKey; }
        public float baseArcPixels() { return baseArcPixels; }
        public boolean isWallHeightSliced() { return wallHeightSliced; }
        public boolean isMidHalf() { return midHalf; }

        public static RoofSlot byName(String name) {
            if (name == null || name.isEmpty()) return null;
            for (RoofSlot slot : ALL) {
                if (slot.name().equalsIgnoreCase(name) || slot.nbtKey.equalsIgnoreCase(name)) {
                    return slot;
                }
            }
            return null;
        }
    }

    public static float clampWallHeight(float value) {
        return FreePaintPanelCellData.dimension(value, MIN_WALL_HEIGHT, MAX_WALL_HEIGHT, DEFAULT_WALL_HEIGHT);
    }

    public static float clampVerticalOffset(float value) {
        return FreePaintPanelCellData.dimension(value, MIN_VERTICAL_OFFSET, MAX_VERTICAL_OFFSET, DEFAULT_VERTICAL_OFFSET);
    }

    public FreePaintRoofCellData {
        EnumMap<RoofSlot, String> clean = new EnumMap<>(RoofSlot.class);
        if (slotHashes != null) {
            for (RoofSlot slot : RoofSlot.ALL) {
                String h = slotHashes.get(slot);
                if (h != null && AssetHash.isValidHex(h)) {
                    clean.put(slot, h);
                }
            }
        }
        slotHashes = Collections.unmodifiableMap(clean);
        resolution = resolution == null ? Resolution.RES_16 : resolution;
        wallHeight = clampWallHeight(wallHeight);
        verticalOffset = clampVerticalOffset(verticalOffset);
        gutterColorRgb = gutterColorRgb & 0xFFFFFF;
        edgeColorRgb = edgeColorRgb & 0xFFFFFF;
        presetId = FreePaintPanelCellData.sanitizePresetId(presetId);
        presetName = FreePaintPanelCellData.sanitizePresetName(presetName);
    }

    public String hash(RoofSlot slot) {
        return slot == null ? "" : slotHashes.getOrDefault(slot, "");
    }

    public boolean hasTexture(RoofSlot slot) {
        return !hash(slot).isEmpty();
    }

    public boolean hasAnyTexture() {
        return !slotHashes.isEmpty();
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        if (slotHashes.isEmpty()) return Set.of();
        Set<AssetHash> out = new LinkedHashSet<>(slotHashes.size());
        for (RoofSlot slot : RoofSlot.ALL) {
            String h = slotHashes.get(slot);
            if (h != null && AssetHash.isValidHex(h)) {
                out.add(new AssetHash(h));
            }
        }
        return Collections.unmodifiableSet(out);
    }

    @Override
    public int typeTag() {
        return TAG_FREE_PAINT_ROOF;
    }
}
