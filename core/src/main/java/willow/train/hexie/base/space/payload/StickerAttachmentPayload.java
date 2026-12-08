package willow.train.hexie.base.space.payload;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java SSOT attachment payload for custom stickers (随心贴: parametric cutout windows and
 * planar projected image decals), verbatim to {@code StickerEntry}, {@code WindowStickerParams},
 * {@code DecalStickerParams}, and {@code TemplateStickers.transformEntry}.
 */
public record StickerAttachmentPayload(
        UUID id,
        Kind kind,
        Face faceDir,
        Cell anchorCell,
        WindowParams window,
        DecalParams decal,
        long revision
) implements AttachmentPayload {

    public enum Kind {
        WINDOW,
        DECAL;

        public Kind next() {
            return this == WINDOW ? DECAL : WINDOW;
        }

        public static Kind fromName(String name) {
            if (name == null) return WINDOW;
            for (Kind k : values()) {
                if (k.name().equalsIgnoreCase(name)) return k;
            }
            return WINDOW;
        }
    }

    /** Parametric cutout window parameters verbatim to {@code WindowStickerParams}. */
    public record WindowParams(
            int frameColorRgb,
            int glassColorRgb,
            float glassAlpha,
            float frameThickness,
            float cornerRadius,
            float width,
            float height,
            float offsetU,
            float offsetV
    ) {
        public static final float MIN_SIZE = 1f / 16f;
        public static final float MAX_SIZE = 16f;
        public static final float MAX_OFFSET = 16f;

        public static final WindowParams DEFAULT = new WindowParams(
                0x999999, 0x000000, 0.380f, 0.095f, 0.185f, 1.185f, 1.185f, -0.063f, -0.188f);

        public WindowParams {
            frameColorRgb &= 0x00FFFFFF;
            glassColorRgb &= 0x00FFFFFF;
            glassAlpha = PayloadUtil.clampFinite(glassAlpha, 0f, 1f, 0f);
            width = PayloadUtil.clampFinite(width, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            height = PayloadUtil.clampFinite(height, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            float maxHalf = Math.min(width, height) * 0.5f;
            frameThickness = PayloadUtil.clampFinite(frameThickness, 0f, maxHalf, 0f);
            cornerRadius = PayloadUtil.clampFinite(cornerRadius, 0f, maxHalf, 0f);
            offsetU = PayloadUtil.clampFinite(offsetU, -MAX_OFFSET, MAX_OFFSET, 0f);
            offsetV = PayloadUtil.clampFinite(offsetV, -MAX_OFFSET, MAX_OFFSET, 0f);
        }

        public int frameArgb() {
            return 0xFF000000 | frameColorRgb;
        }

        public int glassArgb() {
            int a = Math.max(0, Math.min(255, Math.round(glassAlpha * 255f)));
            return (a << 24) | glassColorRgb;
        }

        public WindowParams withOffset(float nextOffsetU, float nextOffsetV) {
            return new WindowParams(frameColorRgb, glassColorRgb, glassAlpha, frameThickness,
                    cornerRadius, width, height, nextOffsetU, nextOffsetV);
        }

        public WindowParams withSize(float nextWidth, float nextHeight) {
            return new WindowParams(frameColorRgb, glassColorRgb, glassAlpha, frameThickness,
                    cornerRadius, nextWidth, nextHeight, offsetU, offsetV);
        }
    }

    /** Planar image decal parameters verbatim to {@code DecalStickerParams}. */
    public record DecalParams(
            String imageHash,
            float width,
            float height,
            float rotationDegrees,
            float offsetU,
            float offsetV
    ) {
        public static final float MIN_SIZE = 1f / 16f;
        public static final float MAX_SIZE = 16f;
        public static final float MAX_OFFSET = 16f;
        public static final int MAX_HASH_LENGTH = 128;

        public static final DecalParams DEFAULT = new DecalParams("", 1.0f, 1.0f, 0f, 0f, 0f);

        public DecalParams {
            imageHash = imageHash == null ? "" : imageHash.trim();
            if (imageHash.length() > MAX_HASH_LENGTH) {
                imageHash = imageHash.substring(0, MAX_HASH_LENGTH);
            }
            width = PayloadUtil.clampFinite(width, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            height = PayloadUtil.clampFinite(height, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            rotationDegrees = PayloadUtil.normalizeAngle360(rotationDegrees);
            offsetU = PayloadUtil.clampFinite(offsetU, -MAX_OFFSET, MAX_OFFSET, 0f);
            offsetV = PayloadUtil.clampFinite(offsetV, -MAX_OFFSET, MAX_OFFSET, 0f);
        }

        public boolean hasImage() {
            return !imageHash.isEmpty();
        }

        public Optional<AssetHash> imageAssetHash() {
            return AssetHash.isValidHex(imageHash) ? Optional.of(new AssetHash(imageHash)) : Optional.empty();
        }

        public DecalParams withScale(float factor) {
            return new DecalParams(imageHash, width * factor, height * factor, rotationDegrees, offsetU, offsetV);
        }

        public DecalParams withRotation(float nextDegrees) {
            return new DecalParams(imageHash, width, height, nextDegrees, offsetU, offsetV);
        }

        public DecalParams withOffset(float nextOffsetU, float nextOffsetV) {
            return new DecalParams(imageHash, width, height, rotationDegrees, nextOffsetU, nextOffsetV);
        }
    }

    public StickerAttachmentPayload {
        Objects.requireNonNull(id, "id");
        kind = kind == null ? Kind.WINDOW : kind;
        faceDir = faceDir == null ? Face.NORTH : faceDir;
        anchorCell = anchorCell == null ? new Cell(0, 0, 0) : anchorCell;
        window = window == null ? WindowParams.DEFAULT : window;
        decal = decal == null ? DecalParams.DEFAULT : decal;
    }

    public StickerAttachmentPayload withWindow(WindowParams next) {
        return new StickerAttachmentPayload(id, Kind.WINDOW, faceDir, anchorCell, next, decal, revision + 1L);
    }

    public StickerAttachmentPayload withDecal(DecalParams next) {
        return new StickerAttachmentPayload(id, Kind.DECAL, faceDir, anchorCell, window, next, revision + 1L);
    }

    public StickerAttachmentPayload withAnchorCell(Cell nextAnchorCell) {
        return new StickerAttachmentPayload(id, kind, faceDir, nextAnchorCell, window, decal, revision);
    }

    public StickerAttachmentPayload withNewId(UUID nextId) {
        return new StickerAttachmentPayload(nextId, kind, faceDir, anchorCell, window, decal, revision);
    }

    /** Computes all coplanar block cells overlapped by this sticker's 2D footprint verbatim to {@code StickerEntry}. */
    public Set<Cell> affectedCells() {
        float offU;
        float offV;
        float hw;
        float hh;
        if (kind == Kind.WINDOW) {
            offU = window.offsetU();
            offV = window.offsetV();
            hw = window.width() * 0.5f;
            hh = window.height() * 0.5f;
        } else {
            offU = decal.offsetU();
            offV = decal.offsetV();
            double rad = Math.toRadians(decal.rotationDegrees());
            double c = Math.abs(Math.cos(rad));
            double s = Math.abs(Math.sin(rad));
            hw = (float) ((decal.width() * c + decal.height() * s) * 0.5);
            hh = (float) ((decal.width() * s + decal.height() * c) * 0.5);
        }
        Set<Cell> out = new LinkedHashSet<>();
        Vec u = PayloadUtil.stickerAxisU(faceDir);
        Vec v = PayloadUtil.stickerAxisV(faceDir);
        Vec center = new Vec(anchorCell.x() + 0.5, anchorCell.y() + 0.5, anchorCell.z() + 0.5);
        int uMin = (int) Math.floor(offU - hw + 0.5 - 1e-4);
        int uMax = (int) Math.floor(offU + hw + 0.5 - 1e-4);
        int vMin = (int) Math.floor(offV - hh + 0.5 - 1e-4);
        int vMax = (int) Math.floor(offV + hh + 0.5 - 1e-4);
        for (int du = uMin; du <= uMax; du++) {
            for (int dv = vMin; dv <= vMax; dv++) {
                Vec p = center.add(u.scale(du)).add(v.scale(dv));
                out.add(new Cell((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z())));
            }
        }
        return out;
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        if (kind == Kind.DECAL && AssetHash.isValidHex(decal.imageHash())) {
            return Set.of(new AssetHash(decal.imageHash()));
        }
        return Set.of();
    }

    /**
     * Exact 6-face CW 90-degree rotation verbatim to {@code TemplateStickers.transformEntry}:
     * rotates {@code faceDir}, planar offsets {@code (offsetU, offsetV)}, window {@code (width, height)} swap
     * on UP/DOWN faces, and decal planar {@code rotationDegrees}.
     */
    @Override
    public StickerAttachmentPayload rotateCW(int steps) {
        return rotateCW(steps, anchorCell);
    }

    /** Rotates orientation and geometry CW while placing onto {@code newAnchorCell}. */
    public StickerAttachmentPayload rotateCW(int steps, Cell newAnchorCell) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        Cell targetAnchor = newAnchorCell == null ? anchorCell : newAnchorCell;
        if (s == 0) {
            return targetAnchor.equals(anchorCell) ? this : withAnchorCell(targetAnchor);
        }
        Face newFacing = PayloadUtil.rotateFaceCW(faceDir, s);
        Vec oldU = PayloadUtil.stickerAxisU(faceDir);
        Vec oldV = PayloadUtil.stickerAxisV(faceDir);
        Vec tU = PayloadUtil.rotateVecHorizontalCW(oldU, s);
        Vec tV = PayloadUtil.rotateVecHorizontalCW(oldV, s);
        Vec newU = PayloadUtil.stickerAxisU(newFacing);
        Vec newV = PayloadUtil.stickerAxisV(newFacing);

        double uDotNewU = tU.dot(newU);
        double uDotNewV = tU.dot(newV);
        boolean swappedAxes = Math.abs(uDotNewV) > 0.5;

        if (kind == Kind.WINDOW) {
            Vec disp = tU.scale(window.offsetU()).add(tV.scale(window.offsetV()));
            float offU = (float) disp.dot(newU);
            float offV = (float) disp.dot(newV);
            float nextW = swappedAxes ? window.height() : window.width();
            float nextH = swappedAxes ? window.width() : window.height();
            WindowParams nextWin = new WindowParams(
                    window.frameColorRgb(), window.glassColorRgb(), window.glassAlpha(),
                    window.frameThickness(), window.cornerRadius(), nextW, nextH, offU, offV);
            return new StickerAttachmentPayload(id, Kind.WINDOW, newFacing, targetAnchor, nextWin, decal, revision);
        }

        Vec disp = tU.scale(decal.offsetU()).add(tV.scale(decal.offsetV()));
        float offU = (float) disp.dot(newU);
        float offV = (float) disp.dot(newV);
        double extraDeg = Math.toDegrees(Math.atan2(uDotNewV, uDotNewU));
        float nextRot = PayloadUtil.normalizeAngle360((float) (decal.rotationDegrees() + extraDeg));
        DecalParams nextDecal = new DecalParams(
                decal.imageHash(), decal.width(), decal.height(), nextRot, offU, offV);
        return new StickerAttachmentPayload(id, Kind.DECAL, newFacing, targetAnchor, window, nextDecal, revision);
    }

    @Override
    public int typeTag() {
        return TAG_STICKER;
    }
}
