package willow.train.hexie.base.space.payload;

import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.luggage.SuitcaseCatalog;
import willow.train.hexie.luggage.SuitcaseStyle;

/**
 * Pure-Java SSOT cell payload for a standing suitcase placed on the floor of the static world or
 * an assembled carriage ({@code hexie:suitcase}).
 *
 * <p>Stores its extensible {@code styleId}, horizontal yaw, sub-block floor offset, and the full
 * serialized {@code ItemStack} (including its 18-slot container contents) as Base64. Stripped from
 * reusable blueprints while preserved across real physical media (floppy/MO disc) via
 * {@code RackCargo}.</p>
 */
public record SuitcaseCellData(
        String styleId,
        float yawDeg,
        float offsetX,
        float offsetZ,
        String itemBase64
) implements CellPayload {

    public static final float MAX_OFFSET = 0.32f;
    public static final int MAX_STYLE_ID_LENGTH = 64;
    public static final int MAX_ITEM_LENGTH = FreePlaceCellData.MAX_CARGO_LENGTH;

    public static final SuitcaseCellData DEFAULT =
            new SuitcaseCellData(SuitcaseCatalog.STANDARD_NAVY_ID, 0f, 0f, 0f, "");

    public SuitcaseCellData {
        styleId = (styleId == null || styleId.isBlank()) ? SuitcaseCatalog.STANDARD_NAVY_ID : styleId.trim();
        if (styleId.length() > MAX_STYLE_ID_LENGTH) {
            styleId = styleId.substring(0, MAX_STYLE_ID_LENGTH);
        }
        yawDeg = PayloadUtil.normalizeAngle360(yawDeg);
        offsetX = PayloadUtil.clampFinite(offsetX, -MAX_OFFSET, MAX_OFFSET, 0f);
        offsetZ = PayloadUtil.clampFinite(offsetZ, -MAX_OFFSET, MAX_OFFSET, 0f);
        if (itemBase64 == null) itemBase64 = "";
        if (itemBase64.length() > MAX_ITEM_LENGTH) {
            throw new IllegalArgumentException("Oversized suitcase payload length: " + itemBase64.length());
        }
    }

    public SuitcaseStyle style() {
        return SuitcaseCatalog.resolve(styleId);
    }

    public AABB selectionBounds() {
        return style().standingSelectionBounds(yawDeg, offsetX, offsetZ);
    }

    public SuitcaseCellData withItemBase64(String nextItemBase64) {
        return new SuitcaseCellData(styleId, yawDeg, offsetX, offsetZ, nextItemBase64);
    }

    @Override
    public SuitcaseCellData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) return this;
        float nextYaw = yawDeg + 90f * s;
        float ox = offsetX;
        float oz = offsetZ;
        switch (s) {
            case 1 -> { float t = ox; ox = -oz; oz = t; }
            case 2 -> { ox = -ox; oz = -oz; }
            case 3 -> { float t = ox; ox = oz; oz = -t; }
            default -> {}
        }
        return new SuitcaseCellData(styleId, nextYaw, ox, oz, itemBase64);
    }

    @Override
    public int typeTag() {
        return TAG_SUITCASE;
    }
}
