package willow.train.hexie.custom.sticker;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.RenderPose;

/**
 * Z9 Free Sticker (随心贴) pure-Java data models: parametric cutout windows (万象车窗)
 * and planar projected image decals, emitting directly to API-6 Channel F ({@link OpeningCutoutSubmission})
 * and converting losslessly to/from Z0 {@link StickerAttachmentPayload}.
 */
public final class StickerData {
    /** Maximum planar offset magnitude in blocks (shared by windows and decals). */
    public static final float MAX_OFFSET = 16f;

    /**
     * Maximum block distance any sticker footprint can reach from its anchor cell:
     * {@code ceil(max(MAX_OFFSET + MAX_SIZE * 0.5, MAX_OFFSET + MAX_SIZE / sqrt(2))) = 28}.
     */
    public static final int MAX_STICKER_REACH = 28;

    /** Maximum byte size for a single decal image blob carried in templates/storage (2 MiB). */
    public static final int MAX_SINGLE_IMAGE_BYTES = 2 * 1024 * 1024;

    private StickerData() {}

    public enum StickerMode {
        WINDOW,
        DECAL;

        public StickerMode next() {
            return this == WINDOW ? DECAL : WINDOW;
        }

        public static StickerMode fromName(String name) {
            if (name == null) return WINDOW;
            for (StickerMode m : values()) {
                if (m.name().equalsIgnoreCase(name)) return m;
            }
            return WINDOW;
        }

        /** Resolves sticker mode from a {@code hexie:} item identifier or bare path ({@code "window_sticker"} / {@code "custom_sticker"}). */
        public static StickerMode fromItemId(String itemId) {
            if (itemId == null || itemId.isEmpty()) return null;
            int colon = itemId.indexOf(':');
            if (colon >= 0 && !"hexie".equals(itemId.substring(0, colon))) {
                return null;
            }
            String path = colon >= 0 ? itemId.substring(colon + 1) : itemId;
            if ("window_sticker".equals(path)) return WINDOW;
            if ("custom_sticker".equals(path)) return DECAL;
            return null;
        }

        public StickerAttachmentPayload.Kind toPayloadKind() {
            return this == DECAL ? StickerAttachmentPayload.Kind.DECAL : StickerAttachmentPayload.Kind.WINDOW;
        }

        public static StickerMode fromPayloadKind(StickerAttachmentPayload.Kind kind) {
            return kind == StickerAttachmentPayload.Kind.DECAL ? DECAL : WINDOW;
        }
    }

    /** Primary spatial key identifying a sticker slot on a specific block cell and face. */
    public record AnchorKey(Cell anchorCell, Face facing) {
        public AnchorKey {
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(facing, "facing");
        }

        /** Alias matching legacy {@code StickerEntry.AnchorKey.pos()}. */
        public Cell pos() {
            return anchorCell;
        }
    }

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
        public static final float MAX_OFFSET = StickerData.MAX_OFFSET;

        public static final WindowParams DEFAULT = new WindowParams(
                0x999999, 0x000000, 0.380f, 0.095f, 0.185f, 1.185f, 1.185f, -0.063f, -0.188f);

        public WindowParams {
            frameColorRgb &= 0x00FFFFFF;
            glassColorRgb &= 0x00FFFFFF;
            glassAlpha = clampFinite(glassAlpha, 0f, 1f, 0f);
            width = clampFinite(width, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            height = clampFinite(height, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            float maxHalf = Math.min(width, height) * 0.5f;
            frameThickness = clampFinite(frameThickness, 0f, maxHalf, 0f);
            cornerRadius = clampFinite(cornerRadius, 0f, maxHalf, 0f);
            offsetU = clampFinite(offsetU, -MAX_OFFSET, MAX_OFFSET, 0f);
            offsetV = clampFinite(offsetV, -MAX_OFFSET, MAX_OFFSET, 0f);
        }

        public int frameArgb() { return 0xFF000000 | frameColorRgb; }

        public int glassArgb() {
            return (Math.max(0, Math.min(255, Math.round(glassAlpha * 255f))) << 24) | glassColorRgb;
        }

        public WindowParams withSize(float nextWidth, float nextHeight) {
            return new WindowParams(frameColorRgb, glassColorRgb, glassAlpha, frameThickness, cornerRadius,
                    nextWidth, nextHeight, offsetU, offsetV);
        }

        public WindowParams withOffset(float nextOffsetU, float nextOffsetV) {
            return new WindowParams(frameColorRgb, glassColorRgb, glassAlpha, frameThickness, cornerRadius,
                    width, height, nextOffsetU, nextOffsetV);
        }

        public StickerAttachmentPayload.WindowParams toPayload() {
            return new StickerAttachmentPayload.WindowParams(
                    frameColorRgb, glassColorRgb, glassAlpha, frameThickness, cornerRadius,
                    width, height, offsetU, offsetV);
        }

        public static WindowParams fromPayload(StickerAttachmentPayload.WindowParams payload) {
            if (payload == null) return DEFAULT;
            return new WindowParams(
                    payload.frameColorRgb(), payload.glassColorRgb(), payload.glassAlpha(),
                    payload.frameThickness(), payload.cornerRadius(),
                    payload.width(), payload.height(), payload.offsetU(), payload.offsetV());
        }
    }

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
        public static final float MAX_OFFSET = StickerData.MAX_OFFSET;
        public static final int MAX_HASH_LENGTH = 128;

        public static final DecalParams DEFAULT = new DecalParams("", 1.0f, 1.0f, 0f, 0f, 0f);

        public DecalParams {
            imageHash = imageHash == null ? "" : imageHash.trim();
            if (imageHash.length() > MAX_HASH_LENGTH) {
                imageHash = imageHash.substring(0, MAX_HASH_LENGTH);
            }
            width = clampFinite(width, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            height = clampFinite(height, MIN_SIZE, MAX_SIZE, MIN_SIZE);
            rotationDegrees = normalizeAngle(rotationDegrees);
            offsetU = clampFinite(offsetU, -MAX_OFFSET, MAX_OFFSET, 0f);
            offsetV = clampFinite(offsetV, -MAX_OFFSET, MAX_OFFSET, 0f);
        }

        public boolean hasImage() { return !imageHash.isEmpty(); }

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

        public StickerAttachmentPayload.DecalParams toPayload() {
            return new StickerAttachmentPayload.DecalParams(
                    imageHash, width, height, rotationDegrees, offsetU, offsetV);
        }

        public static DecalParams fromPayload(StickerAttachmentPayload.DecalParams payload) {
            if (payload == null) return DEFAULT;
            return new DecalParams(
                    payload.imageHash(), payload.width(), payload.height(),
                    payload.rotationDegrees(), payload.offsetU(), payload.offsetV());
        }
    }

    public record StickerEntry(
            UUID id,
            Cell anchorCell,
            Face facing,
            StickerMode mode,
            WindowParams window,
            DecalParams decal,
            long revision
    ) {
        public StickerEntry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(mode, "mode");
            window = window == null ? WindowParams.DEFAULT : window;
            decal = decal == null ? DecalParams.DEFAULT : decal;
        }

        public AnchorKey anchorKey() {
            return new AnchorKey(anchorCell, facing);
        }

        public StickerEntry withWindow(WindowParams next) {
            return new StickerEntry(id, anchorCell, facing, StickerMode.WINDOW, next, decal, revision + 1L);
        }

        public StickerEntry withDecal(DecalParams next) {
            return new StickerEntry(id, anchorCell, facing, StickerMode.DECAL, window, next, revision + 1L);
        }

        public StickerEntry withAnchorCell(Cell nextAnchorCell) {
            return new StickerEntry(id, nextAnchorCell, facing, mode, window, decal, revision);
        }

        public StickerEntry withNewId(UUID nextId) {
            return new StickerEntry(nextId, anchorCell, facing, mode, window, decal, revision);
        }

        public StickerEntry withRevision(long nextRevision) {
            return new StickerEntry(id, anchorCell, facing, mode, window, decal, nextRevision);
        }

        /** Returns the decal image hash referenced by this entry when in {@link StickerMode#DECAL} mode. */
        public Set<String> referencedImageHashes() {
            if (mode == StickerMode.DECAL && decal.hasImage()) {
                return Set.of(decal.imageHash());
            }
            return Set.of();
        }

        /** Returns all valid SHA-256 {@link AssetHash}es referenced by this entry. */
        public Set<AssetHash> referencedAssets() {
            if (mode == StickerMode.DECAL && AssetHash.isValidHex(decal.imageHash())) {
                return Set.of(new AssetHash(decal.imageHash()));
            }
            return Set.of();
        }

        /** Alias matching legacy {@code StickerEntry.affectedPositions()}. */
        public Set<Cell> affectedPositions() {
            return affectedCells();
        }

        /** An overhanging model is owned by its root block, even if its skin crosses a cell boundary. */
        public boolean inAnchorLayer(int x, int y, int z) {
            return switch (facing) {
                case EAST, WEST -> x == anchorCell.x();
                case UP, DOWN -> y == anchorCell.y();
                case NORTH, SOUTH -> z == anchorCell.z();
            };
        }

        /** Computes all coplanar block cells overlapped by this sticker's 2D footprint verbatim to legacy StickerEntry. */
        public Set<Cell> affectedCells() {
            float offU, offV, hw, hh;
            if (mode == StickerMode.WINDOW) {
                offU = window.offsetU();
                offV = window.offsetV();
                hw = window.width() * 0.5f;
                hh = window.height() * 0.5f;
            } else {
                offU = decal.offsetU();
                offV = decal.offsetV();
                double rad = Math.toRadians(decal.rotationDegrees());
                double c = Math.abs(Math.cos(rad)), s = Math.abs(Math.sin(rad));
                hw = (float) ((decal.width() * c + decal.height() * s) * 0.5);
                hh = (float) ((decal.width() * s + decal.height() * c) * 0.5);
            }
            Set<Cell> out = new LinkedHashSet<>();
            Vec u = axisU(facing);
            Vec v = axisV(facing);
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

        /** Lossless conversion to Z0 {@link StickerAttachmentPayload}. */
        public StickerAttachmentPayload toAttachmentPayload() {
            return new StickerAttachmentPayload(
                    id,
                    mode.toPayloadKind(),
                    facing,
                    anchorCell,
                    window.toPayload(),
                    decal.toPayload(),
                    revision);
        }

        /** Lossless conversion from Z0 {@link StickerAttachmentPayload}. */
        public static StickerEntry fromAttachmentPayload(StickerAttachmentPayload payload) {
            Objects.requireNonNull(payload, "payload");
            return new StickerEntry(
                    payload.id(),
                    payload.anchorCell(),
                    payload.faceDir(),
                    StickerMode.fromPayloadKind(payload.kind()),
                    WindowParams.fromPayload(payload.window()),
                    DecalParams.fromPayload(payload.decal()),
                    payload.revision());
        }

        /** Maps this sticker directly into API-6 Channel F ({@link OpeningCutoutSubmission}). */
        public OpeningCutoutSubmission toChannelFSubmission(long ownerGroupId, long openingId) {
            return toChannelFSubmission(ownerGroupId, openingId, true);
        }

        /** Maps this sticker into Channel F; {@code decalOverlayOnly=false} keeps host mesh for carriage bodies. */
        public OpeningCutoutSubmission toChannelFSubmission(long ownerGroupId, long openingId, boolean decalOverlayOnly) {
            Vec outward = faceNormal(facing);
            Vec inward = outward.scale(-1.0);
            Vec faceCenter = new Vec(
                    anchorCell.x() + 0.5 + outward.x() * 0.5,
                    anchorCell.y() + 0.5 + outward.y() * 0.5,
                    anchorCell.z() + 0.5 + outward.z() * 0.5
            );
            RenderPose placement = RenderPose.translated(faceCenter.x(), faceCenter.y(), faceCenter.z());
            Map<String, Double> params = new LinkedHashMap<>();
            if (mode == StickerMode.WINDOW) {
                params.put("frameColor", (double) window.frameColorRgb());
                params.put("glassColor", (double) window.glassColorRgb());
                params.put("glassAlpha", (double) window.glassAlpha());
                params.put("frameThickness", (double) window.frameThickness());
                params.put("cornerRadius", (double) window.cornerRadius());
                params.put("width", (double) window.width());
                params.put("height", (double) window.height());
                params.put("offsetU", (double) window.offsetU());
                params.put("offsetV", (double) window.offsetV());
                return new OpeningCutoutSubmission(ownerGroupId, openingId,
                        OpeningCutoutSubmission.CutoutKind.PARAMETRIC_WINDOW, placement, inward, "", params);
            }
            params.put("width", (double) decal.width());
            params.put("height", (double) decal.height());
            params.put("rotation", (double) decal.rotationDegrees());
            params.put("offsetU", (double) decal.offsetU());
            params.put("offsetV", (double) decal.offsetV());
            return new OpeningCutoutSubmission(ownerGroupId, openingId,
                    decalOverlayOnly
                            ? OpeningCutoutSubmission.CutoutKind.DECAL_OVERLAY
                            : OpeningCutoutSubmission.CutoutKind.DECAL,
                    placement, inward, decal.imageHash(), params);
        }
    }

    public static Vec faceNormal(Face f) {
        Objects.requireNonNull(f, "facing");
        return switch (f) {
            case UP -> new Vec(0, 1, 0);
            case DOWN -> new Vec(0, -1, 0);
            case NORTH -> new Vec(0, 0, -1);
            case SOUTH -> new Vec(0, 0, 1);
            case WEST -> new Vec(-1, 0, 0);
            case EAST -> new Vec(1, 0, 0);
        };
    }

    public static Vec axisU(Face f) {
        Objects.requireNonNull(f, "facing");
        return switch (f) {
            case NORTH -> new Vec(-1, 0, 0);
            case SOUTH -> new Vec(1, 0, 0);
            case EAST -> new Vec(0, 0, -1);
            case WEST -> new Vec(0, 0, 1);
            case UP, DOWN -> new Vec(1, 0, 0);
        };
    }

    public static Vec axisV(Face f) {
        Objects.requireNonNull(f, "facing");
        return switch (f) {
            case UP -> new Vec(0, 0, -1);
            case DOWN -> new Vec(0, 0, 1);
            default -> new Vec(0, 1, 0);
        };
    }

    private static float clampFinite(float v, float lo, float hi, float fallback) {
        if (!Float.isFinite(v)) return fallback;
        float clamped = Math.max(lo, Math.min(hi, v));
        return clamped == 0f ? 0f : clamped;
    }

    private static float normalizeAngle(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float r = deg % 360f;
        if (r < 0f) r += 360f;
        return (r == 0f || r >= 360f) ? 0f : r;
    }
}
