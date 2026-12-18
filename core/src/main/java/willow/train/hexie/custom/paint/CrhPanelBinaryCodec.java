package willow.train.hexie.custom.paint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.zip.CRC32;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/** Versioned .crhpanel files and clipboard codes for flat panels, roofs and omni blocks. */
public final class CrhPanelBinaryCodec {
    public static final String FILE_EXTENSION = ".crhpanel";
    public static final String SHARE_CODE_PREFIX = "CRHP1:";

    private static final byte[] MAGIC = {'C', 'R', 'H', 'P'};
    public static final int FORMAT_VERSION = 1;
    private static final int MIN_READER_VERSION = 1;
    private static final int FLAG_HAS_CRC32 = 0x0001;
    public static final int MAX_FILE_BYTES = 256 * 1024;

    private static final int CHUNK_END = 0x00;
    private static final int CHUNK_PTYP = 0x01;
    private static final int CHUNK_GEOM = 0x02;
    private static final int CHUNK_FMAP = 0x03;
    private static final int CHUNK_TEXS = 0x04;
    private static final int CHUNK_META = 0x81;

    private static final int FLAT_GEOM_SUBVER = 2;
    private static final int ROOF_GEOM_SUBVER = 2;
    private static final int OMNI_GEOM_SUBVER = 2;

    private static final int META_KEY_NAME = 1;
    private static final int META_KEY_AUTHOR = 2;
    private static final int META_KEY_CREATED_AT = 3;
    private static final int META_KEY_MOD_VERSION = 4;
    private static final int META_KEY_CUSTOM = 0xFF;

    public static final class UnsupportedPanelTypeException extends IOException {
        private final CrhPanelType panelType;

        public UnsupportedPanelTypeException(CrhPanelType panelType) {
            super("Unsupported panel type: " + panelType.wireLabel());
            this.panelType = panelType;
        }

        public CrhPanelType panelType() { return panelType; }
    }

    public sealed interface Design permits PanelData, RoofData, OmniData {
        CrhPanelType panelType();
        PaintResolution resolution();
        int edgeColorRgb();
        String name();
        String author();
        long createdAtMs();
        String modVersion();
    }

    private static <K extends Enum<K>> Map<K, int[]> copyPixels(Class<K> type, Map<K, int[]> pixels) {
        Map<K, int[]> copy = new EnumMap<>(type);
        if (pixels != null) copy.putAll(pixels);
        return copy;
    }

    public record PanelData(
            CrhPanelType panelType,
            PaintResolution resolution,
            float thickness,
            float depthOffset,
            PaintBackMode backMode,
            PaintSideMode sideMode,
            int edgeColorRgb,
            Map<PaintFace, int[]> facePixels,
            String name,
            String author,
            long createdAtMs,
            String modVersion
    ) implements Design {
        public PanelData {
            panelType = panelType != null ? panelType : CrhPanelType.FLAT_PANEL;
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            thickness = PaintLimits.clampThickness(thickness);
            depthOffset = PaintLimits.clampDepthOffset(depthOffset);
            backMode = backMode != null ? backMode : PaintBackMode.INDEPENDENT;
            sideMode = sideMode != null ? sideMode : PaintSideMode.AUTO_EDGE;
            edgeColorRgb &= 0xFFFFFF;
            facePixels = copyPixels(PaintFace.class, facePixels);
            name = PaintLimits.sanitizePresetName(name);
            author = author != null ? author.trim() : "";
            modVersion = modVersion != null ? modVersion.trim() : "";
        }

        public PanelData withName(String name) {
            return new PanelData(panelType, resolution, thickness, depthOffset, backMode, sideMode,
                    edgeColorRgb, facePixels, name, author, createdAtMs, modVersion);
        }
    }

    public record RoofData(
            CrhPanelType panelType,
            PaintResolution resolution,
            float wallHeight,
            float verticalOffset,
            boolean gutterEnabled,
            int gutterColorRgb,
            int edgeColorRgb,
            Map<RoofPaintSlot, int[]> slotPixels,
            String name,
            String author,
            long createdAtMs,
            String modVersion
    ) implements Design {
        public RoofData {
            panelType = panelType != null ? panelType : CrhPanelType.ROOF_PANEL;
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            wallHeight = FreePaintConfigs.RoofConfig.clampWallHeight(wallHeight);
            verticalOffset = FreePaintConfigs.RoofConfig.clampVerticalOffset(verticalOffset);
            gutterColorRgb &= 0xFFFFFF;
            edgeColorRgb &= 0xFFFFFF;
            slotPixels = copyPixels(RoofPaintSlot.class, slotPixels);
            name = PaintLimits.sanitizePresetName(name);
            author = author != null ? author.trim() : "";
            modVersion = modVersion != null ? modVersion.trim() : "";
        }
    }

    public record OmniData(
            CrhPanelType panelType,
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
            Map<PaintFace, int[]> facePixels,
            String name,
            String author,
            long createdAtMs,
            String modVersion
    ) implements Design {
        public OmniData {
            panelType = panelType != null ? panelType : CrhPanelType.OMNI_BLOCK;
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            sizeX = FreePaintConfigs.OmniConfig.clampSize(sizeX);
            sizeY = FreePaintConfigs.OmniConfig.clampSize(sizeY);
            sizeZ = FreePaintConfigs.OmniConfig.clampSize(sizeZ);
            offsetX = FreePaintConfigs.OmniConfig.clampOffset(offsetX);
            offsetY = FreePaintConfigs.OmniConfig.clampOffset(offsetY);
            offsetZ = FreePaintConfigs.OmniConfig.clampOffset(offsetZ);
            uvMode = uvMode != null ? uvMode : OmniUvMode.PIXEL_LOCK;
            faceMode = faceMode != null ? faceMode : OmniFaceMode.INDEPENDENT_6;
            edgeColorRgb &= 0xFFFFFF;
            facePixels = copyPixels(PaintFace.class, facePixels);
            name = PaintLimits.sanitizePresetName(name);
            author = author != null ? author.trim() : "";
            modVersion = modVersion != null ? modVersion.trim() : "";
        }
    }

    public record EncodeResult(byte[] bytes, int uniqueTextures, List<PanelTexturePacker.Codec> chosenCodecs) {}
    public record DecodeResult(PanelData panel, List<PanelTexturePacker.Codec> codecs, int rawBytes) {}
    public record RoofDecodeResult(RoofData roof, List<PanelTexturePacker.Codec> codecs, int rawBytes) {}
    public record OmniDecodeResult(OmniData omni, List<PanelTexturePacker.Codec> codecs, int rawBytes) {}

    private CrhPanelBinaryCodec() {}

    public static EncodeResult encode(PanelData panel) throws IOException {
        if (panel == null) throw new IllegalArgumentException("panel is null");
        if (!panel.panelType().isFlatPanel()) throw new UnsupportedPanelTypeException(panel.panelType());
        return encodeContainer(panel, panel.panelType(), encodeFlatGeom(panel), PaintFace.values(),
                face -> shouldStoreFace(panel, face) ? panel.facePixels().get(face) : null);
    }

    public static EncodeResult encodeRoof(RoofData roof) throws IOException {
        if (roof == null) throw new IllegalArgumentException("roof is null");
        return encodeContainer(roof, CrhPanelType.ROOF_PANEL, encodeRoofGeom(roof), RoofPaintSlot.values(),
                roof.slotPixels()::get);
    }

    public static EncodeResult encodeOmni(OmniData omni) throws IOException {
        if (omni == null) throw new IllegalArgumentException("omni is null");
        return encodeContainer(omni, CrhPanelType.OMNI_BLOCK, encodeOmniGeom(omni), PaintFace.values(),
                omni.facePixels()::get);
    }

    private static <K extends Enum<K>> EncodeResult encodeContainer(
            Design design, CrhPanelType type, byte[] geomChunk, K[] slots, Function<K, int[]> getPixels)
            throws IOException {
        int res = design.resolution().size();
        List<int[]> uniquePixels = new ArrayList<>();
        List<Integer> indices = new ArrayList<>();
        int mask = 0;
        for (K slot : slots) {
            int[] pixels = getPixels.apply(slot);
            if (pixels == null || pixels.length != res * res) continue;
            int index = findMatchingTexture(uniquePixels, pixels);
            if (index < 0) {
                index = uniquePixels.size();
                uniquePixels.add(pixels);
            }
            mask |= 1 << slot.ordinal();
            indices.add(index);
        }

        List<PanelTexturePacker.PackedTexture> packedList = new ArrayList<>(uniquePixels.size());
        List<PanelTexturePacker.Codec> chosenCodecs = new ArrayList<>(uniquePixels.size());
        for (int[] px : uniquePixels) {
            PanelTexturePacker.PackedTexture packed = PanelTexturePacker.packBest(res, res, px);
            packedList.add(packed);
            chosenCodecs.add(packed.codec());
        }
        ByteArrayOutputStream fileOut = new ByteArrayOutputStream(512);
        fileOut.write(MAGIC);
        fileOut.write(FORMAT_VERSION & 0xFF);
        fileOut.write(MIN_READER_VERSION & 0xFF);
        writeU16BE(fileOut, FLAG_HAS_CRC32);
        writeChunk(fileOut, CHUNK_PTYP, encodePtyp(type));
        writeChunk(fileOut, CHUNK_GEOM, geomChunk);
        writeChunk(fileOut, CHUNK_FMAP, encodeFmap(mask, indices));
        writeChunk(fileOut, CHUNK_TEXS, encodeTexPool(packedList, res, res));
        byte[] meta = encodeMetaFields(design.name(), design.author(), design.createdAtMs(), design.modVersion());
        if (meta.length > 0) writeChunk(fileOut, CHUNK_META, meta);
        fileOut.write(CHUNK_END);

        byte[] body = fileOut.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(body);
        long crcVal = crc.getValue();
        byte[] full = Arrays.copyOf(body, body.length + 4);
        full[body.length] = (byte) ((crcVal >>> 24) & 0xFF);
        full[body.length + 1] = (byte) ((crcVal >>> 16) & 0xFF);
        full[body.length + 2] = (byte) ((crcVal >>> 8) & 0xFF);
        full[body.length + 3] = (byte) (crcVal & 0xFF);
        if (full.length > MAX_FILE_BYTES) throw new IOException("Encoded .crhpanel exceeds max limit");
        return new EncodeResult(full, uniquePixels.size(), chosenCodecs);
    }

    public static DecodeResult decode(byte[] raw) throws IOException {
        var file = decodeContainer(raw, CrhPanelType.FLAT_PANEL, CrhPanelBinaryCodec::decodeFlatGeom);
        FlatGeom geom = file.geometry;
        MetaData meta = file.meta;
        return new DecodeResult(new PanelData(file.type, geom.resolution, geom.thickness, geom.depthOffset,
                geom.backMode, geom.sideMode, geom.edgeColorRgb, file.pixels(PaintFace.class),
                meta.name, meta.author, meta.createdAtMs, meta.modVersion), file.codecs, raw.length);
    }

    public static RoofDecodeResult decodeRoof(byte[] raw) throws IOException {
        var file = decodeContainer(raw, CrhPanelType.ROOF_PANEL, CrhPanelBinaryCodec::decodeRoofGeom);
        RoofGeom geom = file.geometry;
        MetaData meta = file.meta;
        return new RoofDecodeResult(new RoofData(file.type, geom.resolution, geom.wallHeight, geom.verticalOffset,
                geom.gutterEnabled, geom.gutterColorRgb, geom.edgeColorRgb, file.pixels(RoofPaintSlot.class),
                meta.name, meta.author, meta.createdAtMs, meta.modVersion), file.codecs, raw.length);
    }

    public static OmniDecodeResult decodeOmni(byte[] raw) throws IOException {
        var file = decodeContainer(raw, CrhPanelType.OMNI_BLOCK, CrhPanelBinaryCodec::decodeOmniGeom);
        OmniGeom geom = file.geometry;
        MetaData meta = file.meta;
        return new OmniDecodeResult(new OmniData(file.type, geom.resolution,
                geom.sizeX, geom.sizeY, geom.sizeZ, geom.offsetX, geom.offsetY, geom.offsetZ,
                geom.uvMode, geom.faceMode, geom.noCollision, geom.edgeColorRgb, file.pixels(PaintFace.class),
                meta.name, meta.author, meta.createdAtMs, meta.modVersion), file.codecs, raw.length);
    }

    private interface Geometry {
        PaintResolution resolution();
    }

    @FunctionalInterface
    private interface GeometryReader<G extends Geometry> {
        G read(Cursor chunk) throws IOException;
    }

    private record Container<G extends Geometry>(CrhPanelType type, G geometry, MetaData meta, FmapData mapping,
                                                  List<int[]> pool, List<PanelTexturePacker.Codec> codecs) {
        <K extends Enum<K>> Map<K, int[]> pixels(Class<K> slotType) throws IOException {
            Map<K, int[]> result = new EnumMap<>(slotType);
            if (mapping == null) return result;
            int cursor = 0;
            for (K slot : slotType.getEnumConstants()) {
                if ((mapping.slotMask & (1 << slot.ordinal())) == 0) continue;
                if (cursor >= mapping.texIndices.size()) throw new IOException("FMAP index list shorter than slotMask");
                int index = mapping.texIndices.get(cursor++);
                if (index < 0 || index >= pool.size()) throw new IOException("FMAP texture index out of range: " + index);
                // A single packed texture may back several independently editable faces.
                result.put(slot, pool.get(index).clone());
            }
            return result;
        }
    }

    private static <G extends Geometry> Container<G> decodeContainer(
            byte[] raw, CrhPanelType expected, GeometryReader<G> readGeometry) throws IOException {
        Cursor cur = new Cursor(raw, 8, verifyHeaderAndCrc(raw));
        CrhPanelType type = null;
        G geometry = null;
        FmapData mapping = null;
        Cursor textures = null;
        MetaData meta = new MetaData("", "", 0L, "");
        while (cur.hasRemaining()) {
            int id = cur.readU8();
            if (id == CHUNK_END) {
                if (type == null || geometry == null) break;
                if (type.typeId() != expected.typeId()) throw new UnsupportedPanelTypeException(type);
                List<int[]> pool = new ArrayList<>();
                List<PanelTexturePacker.Codec> codecs = new ArrayList<>();
                if (textures != null) {
                    int size = geometry.resolution().size();
                    decodeTexPool(textures, size, size, pool, codecs);
                }
                return new Container<>(type, geometry, meta, mapping, pool, codecs);
            }
            Cursor chunk = cur.readChunk();
            switch (id) {
                case CHUNK_PTYP -> type = decodePtyp(chunk);
                case CHUNK_GEOM -> {
                    if (type == null) throw new IOException("GEOM before PTYP");
                    if (type.typeId() != expected.typeId()) throw new UnsupportedPanelTypeException(type);
                    geometry = readGeometry.read(chunk);
                }
                case CHUNK_FMAP -> mapping = decodeFmap(chunk);
                case CHUNK_TEXS -> textures = chunk;
                case CHUNK_META -> meta = decodeMeta(chunk);
                default -> {
                    if ((id & 0x80) == 0) throw new IOException("Unsupported critical chunk 0x" + Integer.toHexString(id));
                }
            }
        }
        throw new IOException("Incomplete .crhpanel container");
    }

    /**
     * Validates container header + CRC32 and reads only the {@code PTYP} chunk to classify
     * a {@code .crhpanel} payload without decoding textures.
     */
    public static CrhPanelType peekPanelType(byte[] raw) throws IOException {
        Cursor cur = new Cursor(raw, 8, verifyHeaderAndCrc(raw));
        while (cur.hasRemaining()) {
            int id = cur.readU8();
            if (id == CHUNK_END) break;
            Cursor chunk = cur.readChunk();
            if (id == CHUNK_PTYP) return decodePtyp(chunk);
        }
        throw new IOException("Missing required PTYP chunk");
    }

    public static String encodeShareCode(byte[] binaryBytes) {
        return SHARE_CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(binaryBytes);
    }

    public static DecodeResult decodeShareCode(String rawText) throws IOException {
        return decode(decodeShareBytes(rawText));
    }

    public static RoofDecodeResult decodeRoofShareCode(String rawText) throws IOException {
        return decodeRoof(decodeShareBytes(rawText));
    }

    public static OmniDecodeResult decodeOmniShareCode(String rawText) throws IOException {
        return decodeOmni(decodeShareBytes(rawText));
    }

    private static byte[] decodeShareBytes(String rawText) throws IOException {
        if (rawText == null || rawText.isBlank()) throw new IOException("Empty share code");
        String cleaned = rawText.replaceAll("\\s+", "");
        if (cleaned.startsWith(SHARE_CODE_PREFIX) || cleaned.startsWith("crhp1:")) {
            cleaned = cleaned.substring(SHARE_CODE_PREFIX.length());
        }
        if (cleaned.length() > 4 * ((MAX_FILE_BYTES + 2) / 3)) {
            throw new IOException("Share code exceeds .crhpanel size limit");
        }
        try {
            return Base64.getUrlDecoder().decode(cleaned);
        } catch (IllegalArgumentException e1) {
            try {
                return Base64.getDecoder().decode(cleaned);
            } catch (IllegalArgumentException e2) {
                throw new IOException("Invalid Base64 share code", e2);
            }
        }
    }

    private static int verifyHeaderAndCrc(byte[] raw) throws IOException {
        if (raw == null || raw.length < 13 || raw.length > MAX_FILE_BYTES) throw new IOException("Invalid .crhpanel size");
        for (int i = 0; i < 4; i++) {
            if (raw[i] != MAGIC[i]) throw new IOException("Invalid .crhpanel magic header");
        }
        int minReaderVersion = raw[5] & 0xFF;
        if (minReaderVersion > FORMAT_VERSION) throw new IOException("Requires newer reader v" + minReaderVersion);
        int flags = ((raw[6] & 0xFF) << 8) | (raw[7] & 0xFF);
        int streamEnd = raw.length;
        if ((flags & FLAG_HAS_CRC32) != 0) {
            streamEnd = raw.length - 4;
            long expected = ((long) (raw[streamEnd] & 0xFF) << 24) | ((long) (raw[streamEnd + 1] & 0xFF) << 16)
                    | ((long) (raw[streamEnd + 2] & 0xFF) << 8) | ((long) (raw[streamEnd + 3] & 0xFF));
            CRC32 crc = new CRC32();
            crc.update(raw, 0, streamEnd);
            if (crc.getValue() != expected) throw new IOException("CRC32 checksum mismatch");
        }
        return streamEnd;
    }

    private static boolean shouldStoreFace(PanelData panel, PaintFace face) {
        return switch (face) {
            case FRONT -> true;
            case BACK -> panel.backMode() == PaintBackMode.INDEPENDENT;
            case TOP -> panel.sideMode() != PaintSideMode.AUTO_EDGE;
            case BOTTOM, LEFT, RIGHT -> panel.sideMode() == PaintSideMode.INDEPENDENT_SIDES;
        };
    }

    private static int findMatchingTexture(List<int[]> pool, int[] candidate) {
        for (int i = 0; i < pool.size(); i++) {
            if (Arrays.equals(pool.get(i), candidate)) return i;
        }
        return -1;
    }

    private static byte[] encodePtyp(CrhPanelType type) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8);
        writeVarInt(out, type.typeId());
        out.write(type.subVersion() & 0xFF);
        if (type.typeId() == CrhPanelType.ID_CUSTOM) {
            byte[] b = type.customId().getBytes(StandardCharsets.UTF_8);
            writeVarInt(out, b.length);
            out.writeBytes(b);
        }
        return out.toByteArray();
    }

    private static CrhPanelType decodePtyp(Cursor cur) throws IOException {
        int id = cur.readVarInt(), sub = cur.readU8();
        if (id == CrhPanelType.ID_CUSTOM) return CrhPanelType.ofCustom(cur.readUtf8(cur.readVarInt()), sub);
        return CrhPanelType.ofBuiltIn(id, sub);
    }

    private record FlatGeom(PaintResolution resolution, float thickness, float depthOffset,
                            PaintBackMode backMode, PaintSideMode sideMode, int edgeColorRgb) implements Geometry {}

    private static byte[] encodeFlatGeom(PanelData panel) {
        int resBits = panel.resolution() == PaintResolution.RES_32 ? 1 : 0;
        int backBits = panel.backMode().ordinal();
        int sideBits = panel.sideMode().ordinal();
        int packedFlags = (resBits & 0x03) | ((backBits & 0x03) << 2) | ((sideBits & 0x03) << 4);
        int rgb = panel.edgeColorRgb();
        int t10 = Math.round(panel.thickness() * 10.0f);
        int o10 = Math.round(panel.depthOffset() * 10.0f);
        return new byte[]{
                (byte) FLAT_GEOM_SUBVER, (byte) packedFlags,
                (byte) (Math.round(panel.thickness()) & 0xFF), (byte) Math.round(panel.depthOffset()),
                (byte) ((rgb >>> 16) & 0xFF), (byte) ((rgb >>> 8) & 0xFF), (byte) (rgb & 0xFF),
                (byte) ((t10 >>> 8) & 0xFF), (byte) (t10 & 0xFF),
                (byte) ((o10 >>> 8) & 0xFF), (byte) (o10 & 0xFF)
        };
    }

    private static FlatGeom decodeFlatGeom(Cursor cur) throws IOException {
        int subVer = cur.readU8();
        if (subVer < 1) throw new IOException("Invalid GEOM subVer: " + subVer);
        int pf = cur.readU8();
        int resBits = pf & 0x03;
        int backBits = (pf >>> 2) & 0x03;
        int sideBits = (pf >>> 4) & 0x03;
        PaintResolution res = switch (resBits) {
            case 0 -> PaintResolution.RES_16;
            case 1 -> PaintResolution.RES_32;
            default -> throw new IOException("Unsupported resolution code: " + resBits);
        };
        PaintBackMode bm = switch (backBits) {
            case 0 -> PaintBackMode.INDEPENDENT;
            case 1 -> PaintBackMode.MIRROR_FRONT;
            case 2 -> PaintBackMode.DEFAULT_25G_BACK;
            default -> PaintBackMode.INDEPENDENT;
        };
        PaintSideMode sm = switch (sideBits) {
            case 0 -> PaintSideMode.AUTO_EDGE;
            case 1 -> PaintSideMode.UNIFIED_SIDE;
            case 2 -> PaintSideMode.INDEPENDENT_SIDES;
            default -> PaintSideMode.AUTO_EDGE;
        };
        float thick = PaintLimits.clampThickness(cur.readU8());
        float off = PaintLimits.clampDepthOffset(cur.readS8());
        int rgb = (cur.readU8() << 16) | (cur.readU8() << 8) | cur.readU8();
        if (subVer >= 2 && cur.remaining() >= 4) {
            thick = PaintLimits.clampThickness(cur.readS16BE() / 10.0f);
            off = PaintLimits.clampDepthOffset(cur.readS16BE() / 10.0f);
        }
        return new FlatGeom(res, thick, off, bm, sm, rgb);
    }

    private record RoofGeom(PaintResolution resolution, float wallHeight, float verticalOffset,
                            boolean gutterEnabled, int gutterColorRgb, int edgeColorRgb) implements Geometry {}

    private static byte[] encodeRoofGeom(RoofData roof) {
        int pf = (roof.resolution() == PaintResolution.RES_32 ? 1 : 0) | (roof.gutterEnabled() ? 0x04 : 0);
        int g = roof.gutterColorRgb(), e = roof.edgeColorRgb();
        int wh10 = Math.round(roof.wallHeight() * 10.0f);
        int vo10 = Math.round(roof.verticalOffset() * 10.0f);
        return new byte[]{
                (byte) ROOF_GEOM_SUBVER, (byte) pf,
                (byte) (Math.round(roof.wallHeight()) & 0xFF), (byte) Math.round(roof.verticalOffset()),
                (byte) ((g >>> 16) & 0xFF), (byte) ((g >>> 8) & 0xFF), (byte) (g & 0xFF),
                (byte) ((e >>> 16) & 0xFF), (byte) ((e >>> 8) & 0xFF), (byte) (e & 0xFF),
                (byte) ((wh10 >>> 8) & 0xFF), (byte) (wh10 & 0xFF),
                (byte) ((vo10 >>> 8) & 0xFF), (byte) (vo10 & 0xFF)
        };
    }

    private static RoofGeom decodeRoofGeom(Cursor cur) throws IOException {
        int subVer = cur.readU8();
        if (subVer < 1) throw new IOException("Invalid roof GEOM subVer: " + subVer);
        int pf = cur.readU8();
        int resBits = pf & 0x03;
        PaintResolution res = switch (resBits) {
            case 0 -> PaintResolution.RES_16;
            case 1 -> PaintResolution.RES_32;
            default -> throw new IOException("Unsupported resolution code: " + resBits);
        };
        boolean ge = (pf & 0x04) != 0;
        float wh = FreePaintConfigs.RoofConfig.clampWallHeight(cur.readU8());
        float vo = FreePaintConfigs.RoofConfig.clampVerticalOffset(cur.readS8());
        int g = (cur.readU8() << 16) | (cur.readU8() << 8) | cur.readU8();
        int e = (cur.readU8() << 16) | (cur.readU8() << 8) | cur.readU8();
        if (subVer >= 2 && cur.remaining() >= 4) {
            wh = FreePaintConfigs.RoofConfig.clampWallHeight(cur.readS16BE() / 10.0f);
            vo = FreePaintConfigs.RoofConfig.clampVerticalOffset(cur.readS16BE() / 10.0f);
        }
        return new RoofGeom(res, wh, vo, ge, g, e);
    }

    private record OmniGeom(PaintResolution resolution, float sizeX, float sizeY, float sizeZ,
                            float offsetX, float offsetY, float offsetZ,
                            OmniUvMode uvMode, OmniFaceMode faceMode, boolean noCollision, int edgeColorRgb) implements Geometry {}

    private static byte[] encodeOmniGeom(OmniData omni) {
        int resBits = omni.resolution() == PaintResolution.RES_32 ? 1 : 0;
        int pf = (resBits & 0x03)
                | ((omni.uvMode().id() & 0x03) << 2)
                | ((omni.faceMode().id() & 0x03) << 4)
                | (omni.noCollision() ? 0x40 : 0);
        int e = omni.edgeColorRgb();
        int sx10 = Math.round(omni.sizeX() * 10.0f);
        int sy10 = Math.round(omni.sizeY() * 10.0f);
        int sz10 = Math.round(omni.sizeZ() * 10.0f);
        int ox10 = Math.round(omni.offsetX() * 10.0f);
        int oy10 = Math.round(omni.offsetY() * 10.0f);
        int oz10 = Math.round(omni.offsetZ() * 10.0f);
        return new byte[]{
                (byte) OMNI_GEOM_SUBVER, (byte) pf,
                (byte) (Math.round(omni.sizeX()) & 0xFF),
                (byte) (Math.round(omni.sizeY()) & 0xFF),
                (byte) (Math.round(omni.sizeZ()) & 0xFF),
                (byte) Math.round(omni.offsetX()),
                (byte) Math.round(omni.offsetY()),
                (byte) Math.round(omni.offsetZ()),
                (byte) ((e >>> 16) & 0xFF), (byte) ((e >>> 8) & 0xFF), (byte) (e & 0xFF),
                (byte) ((sx10 >>> 8) & 0xFF), (byte) (sx10 & 0xFF),
                (byte) ((sy10 >>> 8) & 0xFF), (byte) (sy10 & 0xFF),
                (byte) ((sz10 >>> 8) & 0xFF), (byte) (sz10 & 0xFF),
                (byte) ((ox10 >>> 8) & 0xFF), (byte) (ox10 & 0xFF),
                (byte) ((oy10 >>> 8) & 0xFF), (byte) (oy10 & 0xFF),
                (byte) ((oz10 >>> 8) & 0xFF), (byte) (oz10 & 0xFF)
        };
    }

    private static OmniGeom decodeOmniGeom(Cursor cur) throws IOException {
        int subVer = cur.readU8();
        if (subVer < 1) throw new IOException("Invalid omni GEOM subVer: " + subVer);
        int pf = cur.readU8();
        PaintResolution res = (pf & 0x03) == 1 ? PaintResolution.RES_32 : PaintResolution.RES_16;
        OmniUvMode uvMode = OmniUvMode.fromId((pf >>> 2) & 0x03);
        OmniFaceMode faceMode = OmniFaceMode.fromId((pf >>> 4) & 0x03);
        boolean noCol = (pf & 0x40) != 0;
        float sx = FreePaintConfigs.OmniConfig.clampSize(cur.readU8());
        float sy = FreePaintConfigs.OmniConfig.clampSize(cur.readU8());
        float sz = FreePaintConfigs.OmniConfig.clampSize(cur.readU8());
        float ox = FreePaintConfigs.OmniConfig.clampOffset(cur.readS8());
        float oy = FreePaintConfigs.OmniConfig.clampOffset(cur.readS8());
        float oz = FreePaintConfigs.OmniConfig.clampOffset(cur.readS8());
        int rgb = (cur.readU8() << 16) | (cur.readU8() << 8) | cur.readU8();
        if (subVer >= 2 && cur.remaining() >= 12) {
            sx = FreePaintConfigs.OmniConfig.clampSize(cur.readS16BE() / 10.0f);
            sy = FreePaintConfigs.OmniConfig.clampSize(cur.readS16BE() / 10.0f);
            sz = FreePaintConfigs.OmniConfig.clampSize(cur.readS16BE() / 10.0f);
            ox = FreePaintConfigs.OmniConfig.clampOffset(cur.readS16BE() / 10.0f);
            oy = FreePaintConfigs.OmniConfig.clampOffset(cur.readS16BE() / 10.0f);
            oz = FreePaintConfigs.OmniConfig.clampOffset(cur.readS16BE() / 10.0f);
        }
        return new OmniGeom(res, sx, sy, sz, ox, oy, oz, uvMode, faceMode, noCol, rgb);
    }

    private record FmapData(int slotMask, List<Integer> texIndices) {}

    private static byte[] encodeFmap(int slotMask, List<Integer> indices) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 + indices.size());
        writeVarInt(out, slotMask);
        for (int idx : indices) writeVarInt(out, idx);
        return out.toByteArray();
    }

    private static FmapData decodeFmap(Cursor cur) throws IOException {
        int mask = cur.readVarInt(), count = Integer.bitCount(mask);
        List<Integer> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) list.add(cur.readVarInt());
        return new FmapData(mask, list);
    }

    private static byte[] encodeTexPool(List<PanelTexturePacker.PackedTexture> list, int defaultW, int defaultH) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        writeVarInt(out, list.size());
        for (var pt : list) {
            boolean customDim = pt.width() != defaultW || pt.height() != defaultH;
            int flags = (pt.codec().id() & 0x0F) | (pt.opaqueOnly() ? 0x10 : 0) | (customDim ? 0x20 : 0);
            out.write(flags);
            if (customDim) { writeVarInt(out, pt.width()); writeVarInt(out, pt.height()); }
            writeVarInt(out, pt.payload().length);
            out.writeBytes(pt.payload());
        }
        return out.toByteArray();
    }

    private static void decodeTexPool(Cursor cur, int defaultW, int defaultH,
                                      List<int[]> outPixels, List<PanelTexturePacker.Codec> outCodecs) throws IOException {
        int count = cur.readVarInt();
        if (count < 0 || count > 64) throw new IOException("Invalid texture pool count: " + count);
        for (int i = 0; i < count; i++) {
            int flags = cur.readU8();
            var codec = PanelTexturePacker.Codec.byId(flags & 0x0F);
            boolean opaqueOnly = (flags & 0x10) != 0, customDim = (flags & 0x20) != 0;
            int w = customDim ? cur.readVarInt() : defaultW, h = customDim ? cur.readVarInt() : defaultH;
            byte[] payload = cur.readBytes(cur.readVarInt());
            outPixels.add(PanelTexturePacker.unpack(codec, opaqueOnly, w, h, payload));
            outCodecs.add(codec);
        }
    }

    private record MetaData(String name, String author, long createdAtMs, String modVersion) {}

    private static byte[] encodeMetaFields(String name, String author, long createdAtMs, String modVersion) {
        List<byte[]> entries = new ArrayList<>();
        if (name != null && !name.isEmpty()) entries.add(encodeMetaStr(META_KEY_NAME, name));
        if (author != null && !author.isEmpty()) entries.add(encodeMetaStr(META_KEY_AUTHOR, author));
        if (createdAtMs > 0L) {
            ByteArrayOutputStream e = new ByteArrayOutputStream(10);
            e.write(META_KEY_CREATED_AT);
            writeVarInt(e, 8);
            for (int i = 7; i >= 0; i--) e.write((int) ((createdAtMs >>> (i * 8)) & 0xFF));
            entries.add(e.toByteArray());
        }
        if (modVersion != null && !modVersion.isEmpty()) entries.add(encodeMetaStr(META_KEY_MOD_VERSION, modVersion));
        if (entries.isEmpty()) return new byte[0];

        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        writeVarInt(out, entries.size());
        for (byte[] entry : entries) {
            out.writeBytes(entry);
        }
        return out.toByteArray();
    }

    private static byte[] encodeMetaStr(int key, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(2 + b.length);
        out.write(key & 0xFF);
        writeVarInt(out, b.length);
        out.writeBytes(b);
        return out.toByteArray();
    }

    private static MetaData decodeMeta(Cursor cur) throws IOException {
        int count = cur.readVarInt();
        String name = "", author = "", modVer = "";
        long createdAt = 0L;
        for (int i = 0; i < count && cur.hasRemaining(); i++) {
            int key = cur.readU8();
            int len = cur.readVarInt();
            byte[] val = cur.readBytes(len);
            switch (key) {
                case META_KEY_NAME -> name = new String(val, StandardCharsets.UTF_8);
                case META_KEY_AUTHOR -> author = new String(val, StandardCharsets.UTF_8);
                case META_KEY_CREATED_AT -> {
                    if (val.length == 8) {
                        long v = 0L;
                        for (int b = 0; b < 8; b++) v = (v << 8) | (val[b] & 0xFFL);
                        createdAt = v;
                    }
                }
                case META_KEY_MOD_VERSION -> modVer = new String(val, StandardCharsets.UTF_8);
                case META_KEY_CUSTOM -> {
                    // Forward-compatible custom metadata entry: ignored by v1 core
                }
                default -> {}
            }
        }
        return new MetaData(name, author, createdAt, modVer);
    }

    private static void writeChunk(ByteArrayOutputStream out, int chunkId, byte[] payload) {
        out.write(chunkId & 0xFF);
        writeVarInt(out, payload.length);
        out.writeBytes(payload);
    }

    private static void writeU16BE(ByteArrayOutputStream out, int v) {
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeVarInt(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v & 0x7F);
    }

    private static final class Cursor {
        final byte[] buf;
        int pos;
        final int end;

        Cursor(byte[] buf, int start, int end) { this.buf = buf; this.pos = start; this.end = end; }
        boolean hasRemaining() { return pos < end; }
        int remaining() { return end - pos; }

        int readU8() throws IOException {
            if (pos >= end) throw new IOException("Unexpected EOF");
            return buf[pos++] & 0xFF;
        }

        int readS8() throws IOException {
            if (pos >= end) throw new IOException("Unexpected EOF");
            return buf[pos++];
        }

        int readS16BE() throws IOException {
            int hi = readS8();
            int lo = readU8();
            return (hi << 8) | lo;
        }

        int readVarInt() throws IOException {
            int result = 0, shift = 0;
            while (shift < 35) {
                int b = readU8();
                result |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
            throw new IOException("Malformed VarInt");
        }

        Cursor readChunk() throws IOException {
            int length = readVarInt();
            if (length < 0 || length > remaining()) throw new IOException("Chunk payload out of bounds");
            int start = pos;
            pos += length;
            return new Cursor(buf, start, pos);
        }

        byte[] readBytes(int len) throws IOException {
            if (len < 0 || len > remaining()) throw new IOException("Read out of bounds: " + len);
            byte[] out = Arrays.copyOfRange(buf, pos, pos + len);
            pos += len;
            return out;
        }

        String readUtf8(int len) throws IOException {
            return new String(readBytes(len), StandardCharsets.UTF_8);
        }
    }
}
