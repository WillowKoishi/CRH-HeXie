package willow.train.hexie.custom.paint;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Configurations for six-face panels, parametric roofs and omnidirectional painted blocks.
 */
public final class FreePaintConfigs {
    private FreePaintConfigs() {}

    /** Shared operations for world blocks, carriage cells and saved presets. */
    public sealed interface PaintConfig permits PanelConfig, RoofConfig, OmniConfig {
        PaintResolution resolution();
        String presetId();
        String presetName();
        int edgeColorRgb();
        Set<String> allReferencedHashes();
        CellPayload toCellData();
        PaintConfig withPreset(String id, String name);
    }

    public record PanelConfig(
            String frontHash,
            String backHash,
            PaintResolution resolution,
            PaintBackMode backMode,
            PaintSideMode sideMode,
            String topHash,
            String bottomHash,
            String leftHash,
            String rightHash,
            float thickness,
            float depthOffset,
            int edgeColorRgb,
            String presetId,
            String presetName
    ) implements PaintConfig {
        public static final String NBT_KEY = "FreePaint";
        public static final int DEFAULT_EDGE_COLOR = PaintLimits.DEFAULT_EDGE_COLOR;

        public static final PanelConfig DEFAULT = new PanelConfig(
                "", "", PaintResolution.RES_16, PaintBackMode.INDEPENDENT, PaintSideMode.AUTO_EDGE,
                "", "", "", "", PaintLimits.DEFAULT_THICKNESS, PaintLimits.DEFAULT_DEPTH_OFFSET,
                DEFAULT_EDGE_COLOR, "", "");

        public PanelConfig {
            frontHash = validOrEmpty(frontHash);
            backHash = validOrEmpty(backHash);
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            backMode = backMode != null ? backMode : PaintBackMode.INDEPENDENT;
            sideMode = sideMode != null ? sideMode : PaintSideMode.AUTO_EDGE;
            topHash = validOrEmpty(topHash);
            bottomHash = validOrEmpty(bottomHash);
            leftHash = validOrEmpty(leftHash);
            rightHash = validOrEmpty(rightHash);
            thickness = PaintLimits.clampThickness(thickness);
            depthOffset = PaintLimits.clampDepthOffset(depthOffset);
            edgeColorRgb &= 0xFFFFFF;
            presetId = presetId != null ? presetId.trim() : "";
            presetName = PaintLimits.sanitizePresetName(presetName);
        }

        /** Backwards-compatible 9-arg constructor (defaults sideMode to AUTO_EDGE). */
        public PanelConfig(
                String frontHash,
                String backHash,
                PaintResolution resolution,
                PaintBackMode backMode,
                float thickness,
                float depthOffset,
                int edgeColorRgb,
                String presetId,
                String presetName
        ) {
            this(frontHash, backHash, resolution, backMode, PaintSideMode.AUTO_EDGE,
                    "", "", "", "", thickness, depthOffset, edgeColorRgb, presetId, presetName);
        }

        private static String validOrEmpty(String hash) {
            return hash != null && PaintLimits.isValidHash(hash) ? hash : "";
        }

        public boolean hasFrontTexture() {
            return !frontHash.isEmpty();
        }

        public boolean hasBackTexture() {
            return !backHash.isEmpty();
        }

        public String rawHash(PaintFace face) {
            if (face == null) return "";
            return switch (face) {
                case FRONT -> frontHash;
                case BACK -> backHash;
                case TOP -> topHash;
                case BOTTOM -> bottomHash;
                case LEFT -> leftHash;
                case RIGHT -> rightHash;
            };
        }

        public String effectiveBackHash() {
            return switch (backMode) {
                case INDEPENDENT -> backHash;
                case MIRROR_FRONT -> frontHash;
                case DEFAULT_25G_BACK -> "";
            };
        }

        public String effectiveHash(PaintFace face) {
            if (face == null) return "";
            return switch (face) {
                case FRONT -> frontHash;
                case BACK -> effectiveBackHash();
                case TOP -> sideMode == PaintSideMode.AUTO_EDGE ? "" : topHash;
                case BOTTOM -> switch (sideMode) {
                    case AUTO_EDGE -> "";
                    case UNIFIED_SIDE -> topHash;
                    case INDEPENDENT_SIDES -> bottomHash;
                };
                case LEFT -> switch (sideMode) {
                    case AUTO_EDGE -> "";
                    case UNIFIED_SIDE -> topHash;
                    case INDEPENDENT_SIDES -> leftHash;
                };
                case RIGHT -> switch (sideMode) {
                    case AUTO_EDGE -> "";
                    case UNIFIED_SIDE -> topHash;
                    case INDEPENDENT_SIDES -> rightHash;
                };
            };
        }

        public Set<String> allReferencedHashes() {
            Set<String> set = new LinkedHashSet<>(6);
            if (!frontHash.isEmpty()) set.add(frontHash);
            if (!backHash.isEmpty()) set.add(backHash);
            if (!topHash.isEmpty()) set.add(topHash);
            if (!bottomHash.isEmpty()) set.add(bottomHash);
            if (!leftHash.isEmpty()) set.add(leftHash);
            if (!rightHash.isEmpty()) set.add(rightHash);
            return set;
        }

        public float minAlongNormal() {
            float thick = thickness / 16.0f;
            float offset = depthOffset / 16.0f;
            float maxAllowedMin = Math.max(0.0f, 1.0f - thick);
            return Math.min(offset, maxAllowedMin);
        }

        public float maxAlongNormal() {
            return minAlongNormal() + thickness / 16.0f;
        }

        public boolean hasAnyTexture() {
            return !frontHash.isEmpty() || !backHash.isEmpty()
                    || !topHash.isEmpty() || !bottomHash.isEmpty()
                    || !leftHash.isEmpty() || !rightHash.isEmpty();
        }

        public PanelConfig withFrontHash(String hash) {
            return new PanelConfig(hash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    edgeColorRgb, presetId, presetName);
        }

        public PanelConfig withBackHash(String hash) {
            return new PanelConfig(frontHash, hash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    edgeColorRgb, presetId, presetName);
        }

        public PanelConfig withFaceHash(PaintFace face, String hash) {
            if (face == null) return this;
            return switch (face) {
                case FRONT -> withFrontHash(hash);
                case BACK -> withBackHash(hash);
                case TOP -> new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                        hash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                        edgeColorRgb, presetId, presetName);
                case BOTTOM -> new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                        topHash, hash, leftHash, rightHash, thickness, depthOffset,
                        edgeColorRgb, presetId, presetName);
                case LEFT -> new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                        topHash, bottomHash, hash, rightHash, thickness, depthOffset,
                        edgeColorRgb, presetId, presetName);
                case RIGHT -> new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                        topHash, bottomHash, leftHash, hash, thickness, depthOffset,
                        edgeColorRgb, presetId, presetName);
            };
        }

        public PanelConfig withResolution(PaintResolution res) {
            return new PanelConfig(frontHash, backHash, res, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    edgeColorRgb, presetId, presetName);
        }

        public PanelConfig withBackMode(PaintBackMode mode) {
            return new PanelConfig(frontHash, backHash, resolution, mode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    edgeColorRgb, presetId, presetName);
        }

        public PanelConfig withSideMode(PaintSideMode mode) {
            return new PanelConfig(frontHash, backHash, resolution, backMode, mode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    edgeColorRgb, presetId, presetName);
        }

        public PanelConfig withEdgeColor(int rgb) {
            return new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    rgb, presetId, presetName);
        }

        public PanelConfig withPreset(String nextId, String nextName) {
            return new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, thickness, depthOffset,
                    edgeColorRgb, nextId, nextName);
        }

        public PanelConfig withGeometry(float nextThickness, float nextDepthOffset) {
            return new PanelConfig(frontHash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash, nextThickness, nextDepthOffset,
                    edgeColorRgb, presetId, presetName);
        }

        /** Converts this panel config losslessly into the Z0 {@link FreePaintPanelCellData} SSOT payload. */
        public FreePaintPanelCellData toCellData() {
            return new FreePaintPanelCellData(
                    frontHash, backHash,
                    resolution.toCellResolution(),
                    backMode.toCellBackMode(),
                    sideMode.toCellSideMode(),
                    topHash, bottomHash, leftHash, rightHash,
                    thickness, depthOffset, edgeColorRgb, presetId, presetName);
        }

        /** Reconstructs a {@link PanelConfig} losslessly from a Z0 {@link FreePaintPanelCellData} payload. */
        public static PanelConfig fromCellData(FreePaintPanelCellData cell) {
            if (cell == null) return DEFAULT;
            return new PanelConfig(
                    cell.frontHash(), cell.backHash(),
                    PaintResolution.fromCellResolution(cell.resolution()),
                    PaintBackMode.fromCellBackMode(cell.backMode()),
                    PaintSideMode.fromCellSideMode(cell.sideMode()),
                    cell.topHash(), cell.bottomHash(), cell.leftHash(), cell.rightHash(),
                    cell.thickness(), cell.depthOffset(), cell.edgeColorRgb(),
                    cell.presetId(), cell.presetName());
        }

        public long renderSignature() {
            long h = 17L;
            h = h * 31L + Objects.hashCode(frontHash);
            h = h * 31L + Objects.hashCode(backHash);
            h = h * 31L + resolution.ordinal();
            h = h * 31L + backMode.ordinal();
            h = h * 31L + sideMode.ordinal();
            h = h * 31L + Objects.hashCode(topHash);
            h = h * 31L + Objects.hashCode(bottomHash);
            h = h * 31L + Objects.hashCode(leftHash);
            h = h * 31L + Objects.hashCode(rightHash);
            h = h * 31L + Math.round(thickness * 10.0f);
            h = h * 31L + Math.round(depthOffset * 10.0f);
            h = h * 31L + edgeColorRgb;
            return h;
        }
    }

    public record RoofConfig(
            Map<RoofPaintSlot, String> slotHashes,
            PaintResolution resolution,
            float wallHeight,
            float verticalOffset,
            boolean gutterEnabled,
            int gutterColorRgb,
            int edgeColorRgb,
            String presetId,
            String presetName
    ) implements PaintConfig {
        public static final String NBT_KEY = "FreePaintRoof";
        public static final float MIN_WALL_HEIGHT = 0.0f;
        public static final float MAX_WALL_HEIGHT = 16.0f;
        public static final float DEFAULT_WALL_HEIGHT = 5.0f;
        public static final float MIN_VERTICAL_OFFSET = -8.0f;
        public static final float MAX_VERTICAL_OFFSET = 8.0f;
        public static final float DEFAULT_VERTICAL_OFFSET = 0.0f;
        public static final int DEFAULT_GUTTER_COLOR = 0xE27920;
        public static final int DEFAULT_EDGE_COLOR = 0x7A7E86;

        public static final RoofConfig DEFAULT = new RoofConfig(
                Map.of(), PaintResolution.RES_16, DEFAULT_WALL_HEIGHT, DEFAULT_VERTICAL_OFFSET,
                true, DEFAULT_GUTTER_COLOR, DEFAULT_EDGE_COLOR, "", "");

        public RoofConfig {
            EnumMap<RoofPaintSlot, String> clean = new EnumMap<>(RoofPaintSlot.class);
            if (slotHashes != null) {
                for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                    String h = slotHashes.get(slot);
                    if (h != null && PaintLimits.isValidHash(h)) clean.put(slot, h);
                }
            }
            slotHashes = Collections.unmodifiableMap(clean);
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            wallHeight = clampWallHeight(wallHeight);
            verticalOffset = clampVerticalOffset(verticalOffset);
            gutterColorRgb &= 0xFFFFFF;
            edgeColorRgb &= 0xFFFFFF;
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
            return slot == null ? "" : slotHashes.getOrDefault(slot, "");
        }

        public boolean hasTexture(RoofPaintSlot slot) {
            return !hash(slot).isEmpty();
        }

        public boolean hasAnyTexture() {
            return !slotHashes.isEmpty();
        }

        public RoofConfig withSlotHash(RoofPaintSlot slot, String hash) {
            if (slot == null) return this;
            EnumMap<RoofPaintSlot, String> next = new EnumMap<>(RoofPaintSlot.class);
            next.putAll(slotHashes);
            if (hash != null && PaintLimits.isValidHash(hash)) {
                next.put(slot, hash);
            } else {
                next.remove(slot);
            }
            return new RoofConfig(next, resolution, wallHeight, verticalOffset,
                    gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
        }

        public RoofConfig withSlotHashes(Map<RoofPaintSlot, String> hashes) {
            return new RoofConfig(hashes, resolution, wallHeight, verticalOffset,
                    gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
        }

        public RoofConfig withGeometry(float newWallHeight, float newVerticalOffset) {
            return new RoofConfig(slotHashes, resolution, newWallHeight, newVerticalOffset,
                    gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
        }

        public RoofConfig withGutter(boolean enabled, int rgb) {
            return new RoofConfig(slotHashes, resolution, wallHeight, verticalOffset,
                    enabled, rgb, edgeColorRgb, presetId, presetName);
        }

        public RoofConfig withEdgeColor(int rgb) {
            return new RoofConfig(slotHashes, resolution, wallHeight, verticalOffset,
                    gutterEnabled, gutterColorRgb, rgb, presetId, presetName);
        }

        public RoofConfig withPreset(String nextId, String nextName) {
            return new RoofConfig(slotHashes, resolution, wallHeight, verticalOffset,
                    gutterEnabled, gutterColorRgb, edgeColorRgb, nextId, nextName);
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

        /** Fast deterministic signature for chunk/contraption mesh rebuild checks. */
        public long renderSignature() {
            long h = 17L;
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                h = h * 31L + Objects.hashCode(slotHashes.getOrDefault(slot, ""));
            }
            h = h * 31L + resolution.ordinal();
            h = h * 31L + Math.round(wallHeight * 10.0f);
            h = h * 31L + (Math.round(verticalOffset * 10.0f) + 160);
            h = h * 31L + (gutterEnabled ? 1 : 0);
            h = h * 31L + gutterColorRgb;
            h = h * 31L + edgeColorRgb;
            return h;
        }

        /** Converts this roof config losslessly into the Z0 {@link FreePaintRoofCellData} SSOT payload. */
        public FreePaintRoofCellData toCellData() {
            EnumMap<FreePaintRoofCellData.RoofSlot, String> mapped = new EnumMap<>(FreePaintRoofCellData.RoofSlot.class);
            for (Map.Entry<RoofPaintSlot, String> e : slotHashes.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                    mapped.put(e.getKey().toCellSlot(), e.getValue());
                }
            }
            return new FreePaintRoofCellData(
                    mapped, resolution.toCellResolution(), wallHeight, verticalOffset,
                    gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
        }

        /** Reconstructs a {@link RoofConfig} losslessly from a Z0 {@link FreePaintRoofCellData} payload. */
        public static RoofConfig fromCellData(FreePaintRoofCellData cell) {
            if (cell == null) return DEFAULT;
            EnumMap<RoofPaintSlot, String> mapped = new EnumMap<>(RoofPaintSlot.class);
            for (Map.Entry<FreePaintRoofCellData.RoofSlot, String> e : cell.slotHashes().entrySet()) {
                RoofPaintSlot slot = RoofPaintSlot.fromCellSlot(e.getKey());
                if (slot != null && e.getValue() != null && !e.getValue().isEmpty()) {
                    mapped.put(slot, e.getValue());
                }
            }
            return new RoofConfig(
                    mapped, PaintResolution.fromCellResolution(cell.resolution()),
                    cell.wallHeight(), cell.verticalOffset(),
                    cell.gutterEnabled(), cell.gutterColorRgb(), cell.edgeColorRgb(),
                    cell.presetId(), cell.presetName());
        }
    }

    /**
     * Pure-Java immutable configuration for a Free Paint Omni Block (随心涂·万象方块):
     * 6-face customizable cuboid with arbitrary size (1..32 sixteenths, 0.1 fine steps),
     * 3-axis offset (-16..+16 sixteenths, 0.1 fine steps), dual UV modes, face linking, and no-collision mode.
     */
    public record OmniConfig(
            String frontHash,
            String backHash,
            String topHash,
            String bottomHash,
            String leftHash,
            String rightHash,
            PaintResolution resolution,
            float sizeX,
            float sizeY,
            float sizeZ,
            float offsetX,
            float offsetY,
            float offsetZ,
            OmniUvMode uvMode,
            OmniFaceMode faceMode,
            boolean noCollision,
            int edgeColorRgb,
            String presetId,
            String presetName
    ) implements PaintConfig {
        public static final String NBT_KEY = "FreePaintOmni";
        public static final float MIN_SIZE = FreePaintOmniCellData.MIN_SIZE;
        public static final float MAX_SIZE = FreePaintOmniCellData.MAX_SIZE;
        public static final float DEFAULT_SIZE = FreePaintOmniCellData.DEFAULT_SIZE;
        public static final float MIN_OFFSET = FreePaintOmniCellData.MIN_OFFSET;
        public static final float MAX_OFFSET = FreePaintOmniCellData.MAX_OFFSET;
        public static final float DEFAULT_OFFSET = FreePaintOmniCellData.DEFAULT_OFFSET;
        public static final int DEFAULT_EDGE_COLOR = FreePaintOmniCellData.DEFAULT_EDGE_COLOR;

        public static final OmniConfig DEFAULT = new OmniConfig(
                "", "", "", "", "", "",
                PaintResolution.RES_16,
                DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_SIZE,
                DEFAULT_OFFSET, DEFAULT_OFFSET, DEFAULT_OFFSET,
                OmniUvMode.PIXEL_LOCK, OmniFaceMode.INDEPENDENT_6, false,
                DEFAULT_EDGE_COLOR, "", "");

        public OmniConfig {
            frontHash = validOrEmpty(frontHash);
            backHash = validOrEmpty(backHash);
            topHash = validOrEmpty(topHash);
            bottomHash = validOrEmpty(bottomHash);
            leftHash = validOrEmpty(leftHash);
            rightHash = validOrEmpty(rightHash);
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            sizeX = clampSize(sizeX);
            sizeY = clampSize(sizeY);
            sizeZ = clampSize(sizeZ);
            offsetX = clampOffset(offsetX);
            offsetY = clampOffset(offsetY);
            offsetZ = clampOffset(offsetZ);
            uvMode = uvMode != null ? uvMode : OmniUvMode.PIXEL_LOCK;
            faceMode = faceMode != null ? faceMode : OmniFaceMode.INDEPENDENT_6;
            edgeColorRgb &= 0xFFFFFF;
            presetId = presetId != null ? presetId.trim() : "";
            presetName = PaintLimits.sanitizePresetName(presetName);
        }

        private static String validOrEmpty(String hash) {
            return hash != null && PaintLimits.isValidHash(hash) ? hash : "";
        }

        public static float clampSize(float v) {
            return PaintLimits.quantizeTenth(Math.max(MIN_SIZE, Math.min(MAX_SIZE, v)));
        }

        public static float clampOffset(float v) {
            return PaintLimits.quantizeTenth(Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, v)));
        }

        public String rawHash(PaintFace face) {
            if (face == null) return "";
            return switch (face) {
                case FRONT -> frontHash;
                case BACK -> backHash;
                case TOP -> topHash;
                case BOTTOM -> bottomHash;
                case LEFT -> leftHash;
                case RIGHT -> rightHash;
            };
        }

        public String effectiveHash(PaintFace face) {
            return rawHash(faceMode.storageFace(face));
        }

        public Map<PaintFace, String> faceHashesMap() {
            EnumMap<PaintFace, String> map = new EnumMap<>(PaintFace.class);
            for (PaintFace f : PaintFace.values()) {
                String h = rawHash(f);
                if (!h.isEmpty()) map.put(f, h);
            }
            return map;
        }

        public Set<String> allReferencedHashes() {
            Set<String> set = new LinkedHashSet<>(6);
            for (PaintFace f : PaintFace.values()) {
                String h = effectiveHash(f);
                if (!h.isEmpty()) set.add(h);
            }
            return set;
        }

        public boolean hasAnyTexture() {
            return !allReferencedHashes().isEmpty();
        }

        public OmniConfig withPreset(String nextId, String nextName) {
            return new OmniConfig(
                    frontHash, backHash, topHash, bottomHash, leftHash, rightHash,
                    resolution, sizeX, sizeY, sizeZ, offsetX, offsetY, offsetZ,
                    uvMode, faceMode, noCollision, edgeColorRgb, nextId, nextName);
        }

        public OmniConfig withGeometry(float sx, float sy, float sz, float ox, float oy, float oz) {
            return new OmniConfig(
                    frontHash, backHash, topHash, bottomHash, leftHash, rightHash,
                    resolution, sx, sy, sz, ox, oy, oz,
                    uvMode, faceMode, noCollision, edgeColorRgb, presetId, presetName);
        }

        public OmniConfig presetCube() { return withGeometry(16f, 16f, 16f, offsetX, offsetY, offsetZ); }
        public OmniConfig presetPillar() { return withGeometry(4f, 16f, 4f, offsetX, offsetY, offsetZ); }
        public OmniConfig presetBox() { return withGeometry(8f, 8f, 8f, offsetX, offsetY, offsetZ); }
        public OmniConfig alignCenter() { return withGeometry(sizeX, sizeY, sizeZ, 0f, 0f, 0f); }
        public OmniConfig alignBottom() { return withGeometry(sizeX, sizeY, sizeZ, offsetX, clampOffset((sizeY - 16.0f) * 0.5f), offsetZ); }
        public OmniConfig alignBack() { return withGeometry(sizeX, sizeY, sizeZ, offsetX, offsetY, clampOffset((sizeZ - 16.0f) * 0.5f)); }

        public long renderSignature() {
            long h = 17L;
            for (PaintFace f : PaintFace.values()) {
                h = h * 31L + effectiveHash(f).hashCode();
            }
            h = h * 31L + resolution.size();
            h = h * 31L + Math.round(sizeX * 10.0f);
            h = h * 31L + Math.round(sizeY * 10.0f);
            h = h * 31L + Math.round(sizeZ * 10.0f);
            h = h * 31L + (Math.round(offsetX * 10.0f) + 320);
            h = h * 31L + (Math.round(offsetY * 10.0f) + 320);
            h = h * 31L + (Math.round(offsetZ * 10.0f) + 320);
            h = h * 31L + uvMode.id();
            h = h * 31L + faceMode.id();
            h = h * 31L + (noCollision ? 1 : 0);
            h = h * 31L + edgeColorRgb;
            return h;
        }

        public FreePaintOmniCellData toCellData() {
            return new FreePaintOmniCellData(
                    frontHash, backHash, topHash, bottomHash, leftHash, rightHash,
                    resolution.toCellResolution(),
                    sizeX, sizeY, sizeZ, offsetX, offsetY, offsetZ,
                    uvMode.toCellUvMode(), faceMode.toCellFaceMode(),
                    noCollision, edgeColorRgb, presetId, presetName);
        }

        public static OmniConfig fromCellData(FreePaintOmniCellData cell) {
            if (cell == null) return DEFAULT;
            return new OmniConfig(
                    cell.frontHash(), cell.backHash(), cell.topHash(), cell.bottomHash(),
                    cell.leftHash(), cell.rightHash(),
                    PaintResolution.fromCellResolution(cell.resolution()),
                    cell.sizeX(), cell.sizeY(), cell.sizeZ(),
                    cell.offsetX(), cell.offsetY(), cell.offsetZ(),
                    OmniUvMode.fromCellUvMode(cell.uvMode()),
                    OmniFaceMode.fromCellFaceMode(cell.faceMode()),
                    cell.noCollision(), cell.edgeColorRgb(),
                    cell.presetId(), cell.presetName());
        }

        public static int[] generateDefaultPixels(PaintFace face, int resSize) {
            int[] out = new int[resSize * resSize];
            int step = Math.max(1, resSize / 16);
            int base = switch (face == null ? PaintFace.FRONT : face) {
                case TOP -> 0xFFE4E7EC;
                case BOTTOM -> 0xFFC5CBD4;
                case FRONT -> 0xFFDDE2E8;
                case BACK -> 0xFFD4DAE2;
                case LEFT, RIGHT -> 0xFFD8DEE6;
            };
            int border = 0xFFB8C1CE;
            int grid = 0xFFCED5DF;
            for (int y = 0; y < resSize; y++) {
                for (int x = 0; x < resSize; x++) {
                    boolean isEdge = x < step || y < step || x >= resSize - step || y >= resSize - step;
                    boolean isGrid = ((x / step) + (y / step)) % 2 == 0;
                    out[y * resSize + x] = isEdge ? border : (isGrid ? base : grid);
                }
            }
            return out;
        }

        public static int computeAverageEdgeColor(int[] argbPixels) {
            if (argbPixels == null || argbPixels.length == 0) return DEFAULT_EDGE_COLOR;
            long r = 0, g = 0, b = 0, count = 0;
            for (int c : argbPixels) {
                if (((c >>> 24) & 0xFF) < 32) continue;
                r += (c >>> 16) & 0xFF;
                g += (c >>> 8) & 0xFF;
                b += c & 0xFF;
                count++;
            }
            if (count == 0) return DEFAULT_EDGE_COLOR;
            return (((int) (r / count) & 0xFF) << 16)
                    | (((int) (g / count) & 0xFF) << 8)
                    | ((int) (b / count) & 0xFF);
        }
    }

    /**
     * Pure-Java server-synced FreePaint preset record covering flat 6-face panels, 9-slot roofs, and omni blocks.
     */
    public record PaintPresetEntry(
            String id,
            String name,
            PanelConfig panelConfig,
            RoofConfig roofConfig,
            OmniConfig omniConfig,
            String authorName,
            long updatedAtEpochMs
    ) {
        public PaintPresetEntry {
            id = id != null ? id.trim() : "";
            name = PaintLimits.sanitizePresetName(name);
            panelConfig = panelConfig != null ? panelConfig : PanelConfig.DEFAULT;
            authorName = authorName != null ? authorName.trim() : "";
        }

        /** Backwards-compatible 5-arg constructor for flat panel presets. */
        public PaintPresetEntry(String id, String name, PanelConfig panelConfig,
                                String authorName, long updatedAtEpochMs) {
            this(id, name, panelConfig, null, null, authorName, updatedAtEpochMs);
        }

        /** Backwards-compatible 6-arg constructor for flat panel or roof presets. */
        public PaintPresetEntry(String id, String name, PanelConfig panelConfig, RoofConfig roofConfig,
                                String authorName, long updatedAtEpochMs) {
            this(id, name, panelConfig, roofConfig, null, authorName, updatedAtEpochMs);
        }

        public static PaintPresetEntry ofPanel(String id, String name, PanelConfig cfg,
                                               String authorName, long updatedAtEpochMs) {
            PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
            return new PaintPresetEntry(id, name, safe.withPreset(id, name), null, null, authorName, updatedAtEpochMs);
        }

        public static PaintPresetEntry ofRoof(String id, String name, RoofConfig cfg,
                                              String authorName, long updatedAtEpochMs) {
            RoofConfig safe = cfg != null ? cfg : RoofConfig.DEFAULT;
            return new PaintPresetEntry(id, name, PanelConfig.DEFAULT, safe.withPreset(id, name), null, authorName, updatedAtEpochMs);
        }

        public static PaintPresetEntry ofOmni(String id, String name, OmniConfig cfg,
                                              String authorName, long updatedAtEpochMs) {
            OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
            return new PaintPresetEntry(id, name, PanelConfig.DEFAULT, null, safe.withPreset(id, name), authorName, updatedAtEpochMs);
        }

        public boolean isFlatPanel() {
            return roofConfig == null && omniConfig == null;
        }

        public boolean isRoof() {
            return roofConfig != null;
        }

        public boolean isOmni() {
            return omniConfig != null;
        }

        public Set<String> allReferencedHashes() {
            if (roofConfig != null) return roofConfig.allReferencedHashes();
            if (omniConfig != null) return omniConfig.allReferencedHashes();
            return panelConfig.allReferencedHashes();
        }
    }
}
