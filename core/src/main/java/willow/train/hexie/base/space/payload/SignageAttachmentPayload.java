package willow.train.hexie.base.space.payload;

import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java SSOT attachment payload for surface-mounted signage and modern EMU markings
 * (replacing raw opaque byte blobs in {@code AttachmentData} and {@code SignageToolService}).
 */
public record SignageAttachmentPayload(
        String kind,
        Face facing,
        boolean leftSide,
        int slot,
        String text,
        String fontId,
        int colorRgb,
        float scale,
        float offsetU,
        float offsetV,
        Optional<SignageCellData> signageData
) implements AttachmentPayload {

    public static final int MAX_KIND_LENGTH = 64;
    public static final int MAX_TEXT_LENGTH = 128;
    public static final int MAX_FONT_LENGTH = 128;
    public static final String DEFAULT_FONT = SignageCellData.PanelTextRecord.DEFAULT_FONT;

    public SignageAttachmentPayload {
        kind = PayloadUtil.cleanControlAndFormat(kind, MAX_KIND_LENGTH);
        facing = facing == null ? Face.NORTH : facing;
        slot = MathClamp.clamp(slot, 0, 15);
        text = PayloadUtil.cleanControlAndFormat(text, MAX_TEXT_LENGTH);
        fontId = PayloadUtil.isValidResourceLocation(fontId, MAX_FONT_LENGTH) ? fontId : DEFAULT_FONT;
        colorRgb &= 0xFFFFFF;
        scale = PayloadUtil.clampFinite(scale, 0.1f, 8.0f, 1.0f);
        offsetU = PayloadUtil.clampFinite(offsetU, -4.0f, 4.0f, 0.0f);
        offsetV = PayloadUtil.clampFinite(offsetV, -4.0f, 4.0f, 0.0f);
        Objects.requireNonNull(signageData, "signageData");
    }

    public static SignageAttachmentPayload modernMarking(
            String kind, Face facing, boolean leftSide,
            String text, String fontId, int colorRgb,
            float scale, float offsetU, float offsetV) {
        return new SignageAttachmentPayload(
                kind, facing, leftSide, 0, text, fontId, colorRgb, scale, offsetU, offsetV, Optional.empty());
    }

    public static SignageAttachmentPayload ofSignage(
            String kind, Face facing, boolean leftSide, SignageCellData data) {
        Objects.requireNonNull(data, "data");
        return new SignageAttachmentPayload(
                kind, facing, leftSide, 0, "", DEFAULT_FONT, 0xFFFFFF, 1.0f, 0.0f, 0.0f, Optional.of(data));
    }

    @Override
    public SignageAttachmentPayload rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) return this;
        Face nextFacing = PayloadUtil.rotateFaceCW(facing, s);
        float nextU = offsetU;
        float nextV = offsetV;
        if (facing == Face.UP || facing == Face.DOWN) {
            Vec oldU = PayloadUtil.stickerAxisU(facing);
            Vec oldV = PayloadUtil.stickerAxisV(facing);
            Vec tU = PayloadUtil.rotateVecHorizontalCW(oldU, s);
            Vec tV = PayloadUtil.rotateVecHorizontalCW(oldV, s);
            Vec disp = tU.scale(offsetU).add(tV.scale(offsetV));
            nextU = (float) disp.dot(oldU);
            nextV = (float) disp.dot(oldV);
        }
        Optional<SignageCellData> nextSignage = signageData.map(sd -> (SignageCellData) sd.rotateCW(s));
        return new SignageAttachmentPayload(
                kind, nextFacing, leftSide, slot, text, fontId, colorRgb, scale, nextU, nextV, nextSignage);
    }

    @Override
    public int typeTag() {
        return TAG_SIGNAGE;
    }
}
