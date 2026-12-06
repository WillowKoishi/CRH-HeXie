package willow.train.hexie.core.paint;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Proprietary ultra-compact, forward-extensible binary container codec for {@code .crhpanel} files
 * and clipboard Base64 share codes ({@code CRHP1:<Base64URL>}).
 *
 * <h3>Binary Container Layout (v1)</h3>
 * <pre>
 * Header (8 bytes):
 *   [0..3]  ASCII "CRHP"
 *   [4]     uint8  formatVersion    = 1
 *   [5]     uint8  minReaderVersion = 1
 *   [6..7]  uint16 headerFlags      (bit0 = HAS_CRC32)
 *
 * TLV Chunk Stream:
 *   Repeated: [uint8 chunkId] [varint payloadLen] [byte[payloadLen] payload]
 *   - 0x00        END marker (no length/payload; followed by 4-byte CRC32 if FLAG_HAS_CRC32)
 *   - 0x01..0x7F  Critical chunks (reader MUST understand; else throw incompatible error)
 *   - 0x80..0xFE  Ancillary optional chunks (unknown IDs safely skipped by payloadLen)
 *
 * Standard v1 Chunks:
 *   0x01 PTYP  Panel type identifier (built-in typeId or custom namespaced string + typeSubVer)
 *   0x02 GEOM  Panel-type-specific geometry payload (FLAT_PANEL: 7 bytes)
 *   0x03 FMAP  Deduplicated face-slot -> texture-pool index mapping (varint mask + indices)
 *   0x04 TEXS  Deduplicated texture pool (adaptive lossless codec per texture, pure binary)
 *   0x81 META  Ancillary metadata key-value table (name, author, createdAt, modVersion, custom)
 * </pre>
 */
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

        public CrhPanelType panelType() {
            return panelType;
        }
    }

    /** Complete in-memory representation of a {@code .crhpanel} shareable panel. */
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
    ) {
        public PanelData {
            panelType = panelType != null ? panelType : CrhPanelType.FLAT_PANEL;
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            thickness = PaintLimits.clampThickness(thickness);
            depthOffset = PaintLimits.clampDepthOffset(depthOffset);
            backMode = backMode != null ? backMode : PaintBackMode.INDEPENDENT;
            sideMode = sideMode != null ? sideMode : PaintSideMode.AUTO_EDGE;
            edgeColorRgb = edgeColorRgb & 0xFFFFFF;
            facePixels = facePixels != null ? new EnumMap<>(facePixels) : new EnumMap<>(PaintFace.class);
            name = PaintLimits.sanitizePresetName(name);
            author = author != null ? author.trim() : "";
            modVersion = modVersion != null ? modVersion.trim() : "";
        }
    }

    /** Complete in-memory representation of a {@code .crhpanel} shareable roof (随心涂·车棚). */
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
    ) {
        public RoofData {
            panelType = panelType != null ? panelType : CrhPanelType.ROOF_PANEL;
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            wallHeight = FreePaintRoofConfig.clampWallHeight(wallHeight);
            verticalOffset = FreePaintRoofConfig.clampVerticalOffset(verticalOffset);
            gutterColorRgb = gutterColorRgb & 0xFFFFFF;
            edgeColorRgb = edgeColorRgb & 0xFFFFFF;
            slotPixels = slotPixels != null ? new EnumMap<>(slotPixels) : new EnumMap<>(RoofPaintSlot.class);
            name = PaintLimits.sanitizePresetName(name);
            author = author != null ? author.trim() : "";
            modVersion = modVersion != null ? modVersion.trim() : "";
        }
    }

    /** Complete in-memory representation of a {@code .crhpanel} shareable omni cuboid block (随心涂·万象方块). */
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
    ) {
        public OmniData {
            panelType = panelType != null ? panelType : CrhPanelType.OMNI_BLOCK;
            resolution = resolution != null ? resolution : PaintResolution.RES_16;
            sizeX = FreePaintOmniConfig.clampSize(sizeX);
            sizeY = FreePaintOmniConfig.clampSize(sizeY);
            sizeZ = FreePaintOmniConfig.clampSize(sizeZ);
            offsetX = FreePaintOmniConfig.clampOffset(offsetX);
            offsetY = FreePaintOmniConfig.clampOffset(offsetY);
            offsetZ = FreePaintOmniConfig.clampOffset(offsetZ);
            uvMode = uvMode != null ? uvMode : OmniUvMode.PIXEL_LOCK;
            faceMode = faceMode != null ? faceMode : OmniFaceMode.INDEPENDENT_6;
            edgeColorRgb = edgeColorRgb & 0xFFFFFF;
            facePixels = facePixels != null ? new EnumMap<>(facePixels) : new EnumMap<>(PaintFace.class);
            name = PaintLimits.sanitizePresetName(name);
            author = author != null ? author.trim() : "";
            modVersion = modVersion != null ? modVersion.trim() : "";
        }
    }

    /** Result of binary decoding for an omni block ({@link CrhPanelType#OMNI_BLOCK}). */
    public record OmniDecodeResult(OmniData omni, List<PanelTexturePacker.Codec> observedCodecs, int totalBytes) {}

    /** Result of binary encoding including per-texture chosen optimal codecs for UI diagnostics. */
    public record EncodeResult(byte[] bytes, int uniqueTextures, List<PanelTexturePacker.Codec> chosenCodecs) {}

    /** Decoded flat panel + per-texture codecs observed in the file. */
    public record DecodeResult(PanelData panel, List<PanelTexturePacker.Codec> codecs, int rawBytes) {}

    /** Decoded roof + per-texture codecs observed in the file. */
    public record RoofDecodeResult(RoofData roof, List<PanelTexturePacker.Codec> codecs, int rawBytes) {}

    private CrhPanelBinaryCodec() {}

    /** Encodes a {@link PanelData} into a pure-binary {@code .crhpanel} payload with CRC32 integrity. */
    public static EncodeResult encode(PanelData panel) throws IOException {
        if (panel == null) throw new IllegalArgumentException("panel is null");
        if (!panel.panelType().isFlatPanel()) {
            throw new UnsupportedPanelTypeException(panel.panelType());
        }

        int res = panel.resolution().size();
        int expectedPixels = res * res;

        // 1. Deduplicate active faces into a compact texture pool
        List<int[]> uniquePixels = new ArrayList<>();
        int faceMask = 0;
        List<Integer> mappedTexIndices = new ArrayList<>();

        for (PaintFace face : PaintFace.values()) {
            if (!shouldStoreFace(panel, face)) continue;
            int[] px = panel.facePixels().get(face);
            if (px == null || px.length != expectedPixels) continue;

            int poolIdx = findMatchingTexture(uniquePixels, px);
            if (poolIdx < 0) {
                poolIdx = uniquePixels.size();
                uniquePixels.add(px);
            }
            faceMask |= (1 << face.ordinal());
            mappedTexIndices.add(poolIdx);
        }

        // 2. Pack each unique texture with the smallest lossless algorithm
        List<PanelTexturePacker.PackedTexture> packedList = new ArrayList<>(uniquePixels.size());
        List<PanelTexturePacker.Codec> chosenCodecs = new ArrayList<>(uniquePixels.size());
        for (int[] px : uniquePixels) {
            PanelTexturePacker.PackedTexture packed = PanelTexturePacker.packBest(res, res, px);
            packedList.add(packed);
            chosenCodecs.add(packed.codec());
        }

        // 3. Assemble binary TLV container
        ByteArrayOutputStream fileOut = new ByteArrayOutputStream(512);
        // Header (8 bytes)
        fileOut.write(MAGIC);
        fileOut.write(FORMAT_VERSION & 0xFF);
        fileOut.write(MIN_READER_VERSION & 0xFF);
        writeU16BE(fileOut, FLAG_HAS_CRC32);

        // Chunk 0x01: PTYP (panel type declaration)
        writeChunk(fileOut, CHUNK_PTYP, encodePtyp(panel.panelType()));

        // Chunk 0x02: GEOM (FLAT_PANEL geometry)
        writeChunk(fileOut, CHUNK_GEOM, encodeFlatGeom(panel));

        // Chunk 0x03: FMAP (deduplicated face-slot mapping)
        writeChunk(fileOut, CHUNK_FMAP, encodeFmap(faceMask, mappedTexIndices));

        // Chunk 0x04: TEXS (deduplicated compressed texture pool)
        writeChunk(fileOut, CHUNK_TEXS, encodeTexPool(packedList, res, res));

        // Chunk 0x81: META (ancillary metadata; omitted completely if all fields empty)
        byte[] metaBytes = encodeMeta(panel);
        if (metaBytes.length > 0) {
            writeChunk(fileOut, CHUNK_META, metaBytes);
        }

        // End marker + CRC32
        fileOut.write(CHUNK_END);
        byte[] body = fileOut.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(body);
        long crcVal = crc.getValue();

        byte[] full = new byte[body.length + 4];
        System.arraycopy(body, 0, full, 0, body.length);
        full[body.length] = (byte) ((crcVal >>> 24) & 0xFF);
        full[body.length + 1] = (byte) ((crcVal >>> 16) & 0xFF);
        full[body.length + 2] = (byte) ((crcVal >>> 8) & 0xFF);
        full[body.length + 3] = (byte) (crcVal & 0xFF);

        if (full.length > MAX_FILE_BYTES) {
            throw new IOException("Encoded .crhpanel exceeds max limit (" + full.length + " B)");
        }
        return new EncodeResult(full, uniquePixels.size(), chosenCodecs);
    }

    /** Encodes a {@link RoofData} into a pure-binary {@code .crhpanel} payload ({@code PTYP = ROOF_PANEL}). */
    public static EncodeResult encodeRoof(RoofData roof) throws IOException {
        if (roof == null) throw new IllegalArgumentException("roof is null");
        int res = roof.resolution().size();
        int expectedPixels = res * res;

        List<int[]> uniquePixels = new ArrayList<>();
        int slotMask = 0;
        List<Integer> mappedTexIndices = new ArrayList<>();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            int[] px = roof.slotPixels().get(slot);
            if (px == null || px.length != expectedPixels) continue;
            int poolIdx = findMatchingTexture(uniquePixels, px);
            if (poolIdx < 0) {
                poolIdx = uniquePixels.size();
                uniquePixels.add(px);
            }
            slotMask |= (1 << slot.ordinal());
            mappedTexIndices.add(poolIdx);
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

        writeChunk(fileOut, CHUNK_PTYP, encodePtyp(CrhPanelType.ROOF_PANEL));
        writeChunk(fileOut, CHUNK_GEOM, encodeRoofGeom(roof));
        writeChunk(fileOut, CHUNK_FMAP, encodeFmap(slotMask, mappedTexIndices));
        writeChunk(fileOut, CHUNK_TEXS, encodeTexPool(packedList, res, res));

        byte[] metaBytes = encodeMetaFields(roof.name(), roof.author(), roof.createdAtMs(), roof.modVersion());
        if (metaBytes.length > 0) {
            writeChunk(fileOut, CHUNK_META, metaBytes);
        }

        fileOut.write(CHUNK_END);
        byte[] body = fileOut.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(body);
        long crcVal = crc.getValue();

        byte[] full = new byte[body.length + 4];
        System.arraycopy(body, 0, full, 0, body.length);
        full[body.length] = (byte) ((crcVal >>> 24) & 0xFF);
        full[body.length + 1] = (byte) ((crcVal >>> 16) & 0xFF);
        full[body.length + 2] = (byte) ((crcVal >>> 8) & 0xFF);
        full[body.length + 3] = (byte) (crcVal & 0xFF);

        if (full.length > MAX_FILE_BYTES) {
            throw new IOException("Encoded .crhpanel exceeds max limit (" + full.length + " B)");
        }
        return new EncodeResult(full, uniquePixels.size(), chosenCodecs);
    }

    /** Decodes a pure-binary {@code .crhpanel} byte array containing a roof ({@code ROOF_PANEL}). */
    public static RoofDecodeResult decodeRoof(byte[] raw) throws IOException {
        if (raw == null || raw.length < 13) {
            throw new IOException("File is too short to be a valid .crhpanel");
        }
        if (raw.length > MAX_FILE_BYTES) {
            throw new IOException("File exceeds maximum allowed size (" + MAX_FILE_BYTES + " B)");
        }
        for (int i = 0; i < 4; i++) {
            if (raw[i] != MAGIC[i]) throw new IOException("Invalid .crhpanel magic header");
        }
        int formatVersion = raw[4] & 0xFF;
        int minReaderVersion = raw[5] & 0xFF;
        int flags = ((raw[6] & 0xFF) << 8) | (raw[7] & 0xFF);
        if (minReaderVersion > FORMAT_VERSION) {
            throw new IOException("File requires newer mod reader version v" + minReaderVersion
                    + " (current v" + FORMAT_VERSION + ", file v" + formatVersion + ")");
        }
        int streamEnd = raw.length;
        if ((flags & FLAG_HAS_CRC32) != 0) {
            streamEnd = raw.length - 4;
            long expectedCrc = ((long) (raw[streamEnd] & 0xFF) << 24)
                    | ((long) (raw[streamEnd + 1] & 0xFF) << 16)
                    | ((long) (raw[streamEnd + 2] & 0xFF) << 8)
                    | ((long) (raw[streamEnd + 3] & 0xFF));
            CRC32 crc = new CRC32();
            crc.update(raw, 0, streamEnd);
            if (crc.getValue() != expectedCrc) {
                throw new IOException("CRC32 checksum mismatch (file is corrupted or truncated)");
            }
        }

        Cursor cur = new Cursor(raw, 8, streamEnd);
        CrhPanelType panelType = null;
        RoofGeom geom = null;
        FmapData fmap = null;
        byte[] texsPayload = null;
        MetaData meta = new MetaData("", "", 0L, "");

        boolean sawEnd = false;
        while (cur.hasRemaining()) {
            int chunkId = cur.readU8();
            if (chunkId == CHUNK_END) {
                sawEnd = true;
                break;
            }
            int payloadLen = cur.readVarInt();
            if (payloadLen < 0 || payloadLen > cur.remaining()) {
                throw new IOException("Chunk 0x" + Integer.toHexString(chunkId) + " payload out of bounds");
            }
            int payloadStart = cur.pos;
            cur.pos += payloadLen;
            switch (chunkId) {
                case CHUNK_PTYP -> panelType = decodePtyp(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                case CHUNK_GEOM -> {
                    if (panelType == null) throw new IOException("GEOM chunk appeared before PTYP chunk");
                    if (!panelType.isRoofPanel()) throw new UnsupportedPanelTypeException(panelType);
                    geom = decodeRoofGeom(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                }
                case CHUNK_FMAP -> fmap = decodeFmap(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                case CHUNK_TEXS -> texsPayload = Arrays.copyOfRange(raw, payloadStart, payloadStart + payloadLen);
                case CHUNK_META -> meta = decodeMeta(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                default -> {
                    if ((chunkId & 0x80) == 0) {
                        throw new IOException("Unsupported critical chunk 0x" + Integer.toHexString(chunkId));
                    }
                }
            }
        }
        if (!sawEnd) throw new IOException("Missing END chunk marker");
        if (panelType == null) throw new IOException("Missing required PTYP chunk");
        if (!panelType.isRoofPanel()) throw new UnsupportedPanelTypeException(panelType);
        if (geom == null) throw new IOException("Missing required GEOM chunk");

        int defaultSize = geom.resolution.size();
        List<int[]> decodedPool = new ArrayList<>();
        List<PanelTexturePacker.Codec> observedCodecs = new ArrayList<>();
        if (texsPayload != null) {
            decodeTexPool(new Cursor(texsPayload, 0, texsPayload.length), defaultSize, defaultSize,
                    decodedPool, observedCodecs);
        }

        Map<RoofPaintSlot, int[]> slotMap = new EnumMap<>(RoofPaintSlot.class);
        if (fmap != null) {
            int idxCursor = 0;
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                if ((fmap.slotMask & (1 << slot.ordinal())) != 0) {
                    if (idxCursor >= fmap.texIndices.size()) {
                        throw new IOException("FMAP index list shorter than slotMask");
                    }
                    int poolIdx = fmap.texIndices.get(idxCursor++);
                    if (poolIdx < 0 || poolIdx >= decodedPool.size()) {
                        throw new IOException("FMAP texture index out of range: " + poolIdx);
                    }
                    slotMap.put(slot, decodedPool.get(poolIdx).clone());
                }
            }
        }

        RoofData data = new RoofData(
                panelType, geom.resolution, geom.wallHeight, geom.verticalOffset,
                geom.gutterEnabled, geom.gutterColorRgb, geom.edgeColorRgb,
                slotMap, meta.name, meta.author, meta.createdAtMs, meta.modVersion
        );
        return new RoofDecodeResult(data, observedCodecs, raw.length);
    }

    /** Decodes a clipboard share code ({@code CRHP1:...} or raw Base64) into {@link RoofDecodeResult}. */
    public static RoofDecodeResult decodeRoofShareCode(String rawText) throws IOException {
        if (rawText == null || rawText.isBlank()) throw new IOException("Clipboard is empty");
        String cleaned = rawText.replaceAll("\\s+", "");
        if (cleaned.startsWith(SHARE_CODE_PREFIX) || cleaned.startsWith("crhp1:")) {
            cleaned = cleaned.substring(SHARE_CODE_PREFIX.length());
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(cleaned);
        } catch (IllegalArgumentException e1) {
            try {
                bytes = Base64.getDecoder().decode(cleaned);
            } catch (IllegalArgumentException e2) {
                throw new IOException("Invalid Base64 share code", e2);
            }
        }
        return decodeRoof(bytes);
    }

    /** Encodes a Free Paint Omni Block ({@link OmniData}) into the compact binary {@code .crhpanel} format. */
    public static EncodeResult encodeOmni(OmniData omni) throws IOException {
        if (omni == null) throw new IllegalArgumentException("omni is null");
        int res = omni.resolution().size();
        int expectedLen = res * res;

        List<int[]> uniquePixels = new ArrayList<>();
        int slotMask = 0;
        List<Integer> mappedTexIndices = new ArrayList<>();

        for (PaintFace face : PaintFace.values()) {
            int[] px = omni.facePixels().get(face);
            if (px == null || px.length != expectedLen) continue;
            int poolIdx = findMatchingTexture(uniquePixels, px);
            if (poolIdx < 0) {
                poolIdx = uniquePixels.size();
                uniquePixels.add(px);
            }
            slotMask |= (1 << face.ordinal());
            mappedTexIndices.add(poolIdx);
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

        writeChunk(fileOut, CHUNK_PTYP, encodePtyp(CrhPanelType.OMNI_BLOCK));
        writeChunk(fileOut, CHUNK_GEOM, encodeOmniGeom(omni));
        writeChunk(fileOut, CHUNK_FMAP, encodeFmap(slotMask, mappedTexIndices));
        writeChunk(fileOut, CHUNK_TEXS, encodeTexPool(packedList, res, res));

        byte[] metaBytes = encodeMetaFields(omni.name(), omni.author(), omni.createdAtMs(), omni.modVersion());
        if (metaBytes.length > 0) {
            writeChunk(fileOut, CHUNK_META, metaBytes);
        }

        fileOut.write(CHUNK_END);
        byte[] body = fileOut.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(body);
        long crcVal = crc.getValue();

        byte[] full = new byte[body.length + 4];
        System.arraycopy(body, 0, full, 0, body.length);
        full[body.length] = (byte) ((crcVal >>> 24) & 0xFF);
        full[body.length + 1] = (byte) ((crcVal >>> 16) & 0xFF);
        full[body.length + 2] = (byte) ((crcVal >>> 8) & 0xFF);
        full[body.length + 3] = (byte) (crcVal & 0xFF);

        if (full.length > MAX_FILE_BYTES) {
            throw new IOException("Encoded .crhpanel exceeds max limit (" + full.length + " B)");
        }
        return new EncodeResult(full, uniquePixels.size(), chosenCodecs);
    }

    /** Decodes a pure-binary {@code .crhpanel} byte array containing an omni block ({@code OMNI_BLOCK}). */
    public static OmniDecodeResult decodeOmni(byte[] raw) throws IOException {
        if (raw == null || raw.length < 13) throw new IOException("File is too short to be a valid .crhpanel");
        if (raw.length > MAX_FILE_BYTES) throw new IOException("File exceeds maximum allowed size (" + MAX_FILE_BYTES + " B)");
        for (int i = 0; i < 4; i++) {
            if (raw[i] != MAGIC[i]) throw new IOException("Invalid .crhpanel magic header");
        }
        int formatVersion = raw[4] & 0xFF;
        int minReaderVersion = raw[5] & 0xFF;
        int flags = ((raw[6] & 0xFF) << 8) | (raw[7] & 0xFF);
        if (minReaderVersion > FORMAT_VERSION) {
            throw new IOException("File requires newer mod reader version v" + minReaderVersion
                    + " (current v" + FORMAT_VERSION + ", file v" + formatVersion + ")");
        }
        int streamEnd = raw.length;
        if ((flags & FLAG_HAS_CRC32) != 0) {
            streamEnd = raw.length - 4;
            long expectedCrc = ((long) (raw[streamEnd] & 0xFF) << 24)
                    | ((long) (raw[streamEnd + 1] & 0xFF) << 16)
                    | ((long) (raw[streamEnd + 2] & 0xFF) << 8)
                    | ((long) (raw[streamEnd + 3] & 0xFF));
            CRC32 crc = new CRC32();
            crc.update(raw, 0, streamEnd);
            if (crc.getValue() != expectedCrc) throw new IOException("CRC32 checksum mismatch");
        }

        Cursor cur = new Cursor(raw, 8, streamEnd);
        CrhPanelType panelType = null;
        OmniGeom geom = null;
        FmapData fmap = null;
        byte[] texsPayload = null;
        MetaData meta = new MetaData("", "", 0L, "");

        boolean sawEnd = false;
        while (cur.hasRemaining()) {
            int chunkId = cur.readU8();
            if (chunkId == CHUNK_END) { sawEnd = true; break; }
            int payloadLen = cur.readVarInt();
            if (payloadLen < 0 || payloadLen > cur.remaining()) {
                throw new IOException("Chunk 0x" + Integer.toHexString(chunkId) + " payload out of bounds");
            }
            int payloadStart = cur.pos;
            cur.pos += payloadLen;
            switch (chunkId) {
                case CHUNK_PTYP -> panelType = decodePtyp(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                case CHUNK_GEOM -> {
                    if (panelType == null) throw new IOException("GEOM chunk appeared before PTYP chunk");
                    if (!panelType.isOmniBlock()) throw new UnsupportedPanelTypeException(panelType);
                    geom = decodeOmniGeom(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                }
                case CHUNK_FMAP -> fmap = decodeFmap(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                case CHUNK_TEXS -> texsPayload = Arrays.copyOfRange(raw, payloadStart, payloadStart + payloadLen);
                case CHUNK_META -> meta = decodeMeta(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                default -> {
                    if ((chunkId & 0x80) == 0) {
                        throw new IOException("Unsupported critical chunk 0x" + Integer.toHexString(chunkId));
                    }
                }
            }
        }
        if (!sawEnd) throw new IOException("Missing END chunk marker");
        if (panelType == null) throw new IOException("Missing required PTYP chunk");
        if (!panelType.isOmniBlock()) throw new UnsupportedPanelTypeException(panelType);
        if (geom == null) throw new IOException("Missing required GEOM chunk");

        int defaultSize = geom.resolution.size();
        List<int[]> decodedPool = new ArrayList<>();
        List<PanelTexturePacker.Codec> observedCodecs = new ArrayList<>();
        if (texsPayload != null) {
            decodeTexPool(new Cursor(texsPayload, 0, texsPayload.length), defaultSize, defaultSize,
                    decodedPool, observedCodecs);
        }

        Map<PaintFace, int[]> faceMap = new EnumMap<>(PaintFace.class);
        if (fmap != null) {
            int idxCursor = 0;
            for (PaintFace face : PaintFace.values()) {
                if ((fmap.slotMask & (1 << face.ordinal())) != 0) {
                    if (idxCursor >= fmap.texIndices.size()) throw new IOException("FMAP index list shorter than slotMask");
                    int poolIdx = fmap.texIndices.get(idxCursor++);
                    if (poolIdx < 0 || poolIdx >= decodedPool.size()) throw new IOException("FMAP index out of range: " + poolIdx);
                    faceMap.put(face, decodedPool.get(poolIdx).clone());
                }
            }
        }

        OmniData data = new OmniData(
                panelType, geom.resolution, geom.sizeX, geom.sizeY, geom.sizeZ,
                geom.offsetX, geom.offsetY, geom.offsetZ,
                geom.uvMode, geom.faceMode, geom.noCollision, geom.edgeColorRgb,
                faceMap, meta.name, meta.author, meta.createdAtMs, meta.modVersion
        );
        return new OmniDecodeResult(data, observedCodecs, raw.length);
    }

    /** Decodes a clipboard share code ({@code CRHP1:...} or raw Base64) into {@link OmniDecodeResult}. */
    public static OmniDecodeResult decodeOmniShareCode(String rawText) throws IOException {
        if (rawText == null || rawText.isBlank()) throw new IOException("Clipboard is empty");
        String cleaned = rawText.replaceAll("\\s+", "");
        if (cleaned.startsWith(SHARE_CODE_PREFIX) || cleaned.startsWith("crhp1:")) {
            cleaned = cleaned.substring(SHARE_CODE_PREFIX.length());
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(cleaned);
        } catch (IllegalArgumentException e1) {
            try {
                bytes = Base64.getDecoder().decode(cleaned);
            } catch (IllegalArgumentException e2) {
                throw new IOException("Invalid Base64 share code", e2);
            }
        }
        return decodeOmni(bytes);
    }

    /** Decodes a pure-binary {@code .crhpanel} byte array into {@link DecodeResult}. */
    public static DecodeResult decode(byte[] raw) throws IOException {
        if (raw == null || raw.length < 13) {
            throw new IOException("File is too short to be a valid .crhpanel");
        }
        if (raw.length > MAX_FILE_BYTES) {
            throw new IOException("File exceeds maximum allowed size (" + MAX_FILE_BYTES + " B)");
        }
        for (int i = 0; i < 4; i++) {
            if (raw[i] != MAGIC[i]) {
                throw new IOException("Invalid .crhpanel magic header");
            }
        }
        int formatVersion = raw[4] & 0xFF;
        int minReaderVersion = raw[5] & 0xFF;
        int flags = ((raw[6] & 0xFF) << 8) | (raw[7] & 0xFF);
        if (minReaderVersion > FORMAT_VERSION) {
            throw new IOException("File requires newer mod reader version v" + minReaderVersion
                    + " (current v" + FORMAT_VERSION + ", file v" + formatVersion + ")");
        }

        int streamEnd = raw.length;
        if ((flags & FLAG_HAS_CRC32) != 0) {
            streamEnd = raw.length - 4;
            long expectedCrc = ((long) (raw[streamEnd] & 0xFF) << 24)
                    | ((long) (raw[streamEnd + 1] & 0xFF) << 16)
                    | ((long) (raw[streamEnd + 2] & 0xFF) << 8)
                    | ((long) (raw[streamEnd + 3] & 0xFF));
            CRC32 crc = new CRC32();
            crc.update(raw, 0, streamEnd);
            if (crc.getValue() != expectedCrc) {
                throw new IOException("CRC32 checksum mismatch (file is corrupted or truncated)");
            }
        }

        Cursor cur = new Cursor(raw, 8, streamEnd);
        CrhPanelType panelType = null;
        FlatGeom geom = null;
        FmapData fmap = null;
        byte[] texsPayload = null;
        MetaData meta = new MetaData("", "", 0L, "");

        boolean sawEnd = false;
        while (cur.hasRemaining()) {
            int chunkId = cur.readU8();
            if (chunkId == CHUNK_END) {
                sawEnd = true;
                break;
            }
            int payloadLen = cur.readVarInt();
            if (payloadLen < 0 || payloadLen > cur.remaining()) {
                throw new IOException("Chunk 0x" + Integer.toHexString(chunkId) + " payload out of bounds");
            }
            int payloadStart = cur.pos;
            cur.pos += payloadLen;

            switch (chunkId) {
                case CHUNK_PTYP -> panelType = decodePtyp(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                case CHUNK_GEOM -> {
                    if (panelType == null) {
                        throw new IOException("GEOM chunk appeared before PTYP chunk");
                    }
                    if (!panelType.isFlatPanel()) {
                        throw new UnsupportedPanelTypeException(panelType);
                    }
                    geom = decodeFlatGeom(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                }
                case CHUNK_FMAP -> fmap = decodeFmap(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                case CHUNK_TEXS -> texsPayload = Arrays.copyOfRange(raw, payloadStart, payloadStart + payloadLen);
                case CHUNK_META -> meta = decodeMeta(new Cursor(raw, payloadStart, payloadStart + payloadLen));
                default -> {
                    // Bit 7 (0x80) marks ancillary chunks: skip unknown ancillary chunks cleanly for forward compat.
                    if ((chunkId & 0x80) == 0) {
                        throw new IOException("Unsupported critical chunk 0x" + Integer.toHexString(chunkId));
                    }
                }
            }
        }

        if (!sawEnd) {
            throw new IOException("Missing END chunk marker");
        }
        if (panelType == null) {
            throw new IOException("Missing required PTYP chunk");
        }
        if (!panelType.isFlatPanel()) {
            throw new UnsupportedPanelTypeException(panelType);
        }
        if (geom == null) {
            throw new IOException("Missing required GEOM chunk");
        }

        int defaultSize = geom.resolution.size();
        List<int[]> decodedPool = new ArrayList<>();
        List<PanelTexturePacker.Codec> observedCodecs = new ArrayList<>();
        if (texsPayload != null) {
            decodeTexPool(new Cursor(texsPayload, 0, texsPayload.length), defaultSize, defaultSize,
                    decodedPool, observedCodecs);
        }

        Map<PaintFace, int[]> faceMap = new EnumMap<>(PaintFace.class);
        if (fmap != null) {
            int idxCursor = 0;
            for (PaintFace face : PaintFace.values()) {
                if ((fmap.slotMask & (1 << face.ordinal())) != 0) {
                    if (idxCursor >= fmap.texIndices.size()) {
                        throw new IOException("FMAP index list shorter than slotMask");
                    }
                    int poolIdx = fmap.texIndices.get(idxCursor++);
                    if (poolIdx < 0 || poolIdx >= decodedPool.size()) {
                        throw new IOException("FMAP texture index out of range: " + poolIdx);
                    }
                    faceMap.put(face, decodedPool.get(poolIdx).clone());
                }
            }
        }

        PanelData data = new PanelData(
                panelType,
                geom.resolution,
                geom.thickness,
                geom.depthOffset,
                geom.backMode,
                geom.sideMode,
                geom.edgeColorRgb,
                faceMap,
                meta.name,
                meta.author,
                meta.createdAtMs,
                meta.modVersion
        );
        return new DecodeResult(data, observedCodecs, raw.length);
    }

    /** Encodes binary {@code .crhpanel} bytes as a chat-safe single-line Base64URL share code ({@code CRHP1:...}). */
    public static String encodeShareCode(byte[] binaryBytes) {
        return SHARE_CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(binaryBytes);
    }

    /** Decodes a clipboard share code ({@code CRHP1:...} or raw Base64) into {@link DecodeResult}. */
    public static DecodeResult decodeShareCode(String rawText) throws IOException {
        if (rawText == null || rawText.isBlank()) {
            throw new IOException("Clipboard is empty");
        }
        String cleaned = rawText.replaceAll("\\s+", "");
        if (cleaned.startsWith(SHARE_CODE_PREFIX)) {
            cleaned = cleaned.substring(SHARE_CODE_PREFIX.length());
        } else if (cleaned.startsWith("crhp1:")) {
            cleaned = cleaned.substring(SHARE_CODE_PREFIX.length());
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(cleaned);
        } catch (IllegalArgumentException e1) {
            try {
                bytes = Base64.getDecoder().decode(cleaned);
            } catch (IllegalArgumentException e2) {
                throw new IOException("Invalid Base64 share code", e2);
            }
        }
        return decode(bytes);
    }

    // ---- Chunk encoders / decoders ----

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
            byte[] idBytes = type.customId().getBytes(StandardCharsets.UTF_8);
            writeVarInt(out, idBytes.length);
            out.writeBytes(idBytes);
        }
        return out.toByteArray();
    }

    private static CrhPanelType decodePtyp(Cursor cur) throws IOException {
        int typeId = cur.readVarInt();
        int subVer = cur.readU8();
        if (typeId == CrhPanelType.ID_CUSTOM) {
            int len = cur.readVarInt();
            String customId = cur.readUtf8(len);
            return CrhPanelType.ofCustom(customId, subVer);
        }
        return CrhPanelType.ofBuiltIn(typeId, subVer);
    }

    private record FlatGeom(PaintResolution resolution, float thickness, float depthOffset,
                            PaintBackMode backMode, PaintSideMode sideMode, int edgeColorRgb) {}

    private static byte[] encodeFlatGeom(PanelData panel) {
        int resBits = panel.resolution() == PaintResolution.RES_32 ? 1 : 0;
        int backBits = switch (panel.backMode()) {
            case INDEPENDENT -> 0;
            case MIRROR_FRONT -> 1;
            case DEFAULT_25G_BACK -> 2;
        };
        int sideBits = switch (panel.sideMode()) {
            case AUTO_EDGE -> 0;
            case UNIFIED_SIDE -> 1;
            case INDEPENDENT_SIDES -> 2;
        };
        int packedFlags = (resBits & 0x03) | ((backBits & 0x03) << 2) | ((sideBits & 0x03) << 4);
        int rgb = panel.edgeColorRgb();
        int t10 = Math.round(panel.thickness() * 10.0f);
        int o10 = Math.round(panel.depthOffset() * 10.0f);
        return new byte[]{
                (byte) FLAT_GEOM_SUBVER,
                (byte) packedFlags,
                (byte) (Math.round(panel.thickness()) & 0xFF),
                (byte) Math.round(panel.depthOffset()),
                (byte) ((rgb >>> 16) & 0xFF),
                (byte) ((rgb >>> 8) & 0xFF),
                (byte) (rgb & 0xFF),
                (byte) ((t10 >>> 8) & 0xFF),
                (byte) (t10 & 0xFF),
                (byte) ((o10 >>> 8) & 0xFF),
                (byte) (o10 & 0xFF)
        };
    }

    private static FlatGeom decodeFlatGeom(Cursor cur) throws IOException {
        int subVer = cur.readU8();
        if (subVer < 1) throw new IOException("Invalid GEOM subVer: " + subVer);
        int packedFlags = cur.readU8();
        int resBits = packedFlags & 0x03;
        int backBits = (packedFlags >>> 2) & 0x03;
        int sideBits = (packedFlags >>> 4) & 0x03;

        PaintResolution res = switch (resBits) {
            case 0 -> PaintResolution.RES_16;
            case 1 -> PaintResolution.RES_32;
            default -> throw new IOException("Unsupported resolution code: " + resBits);
        };
        PaintBackMode backMode = switch (backBits) {
            case 0 -> PaintBackMode.INDEPENDENT;
            case 1 -> PaintBackMode.MIRROR_FRONT;
            case 2 -> PaintBackMode.DEFAULT_25G_BACK;
            default -> PaintBackMode.INDEPENDENT;
        };
        PaintSideMode sideMode = switch (sideBits) {
            case 0 -> PaintSideMode.AUTO_EDGE;
            case 1 -> PaintSideMode.UNIFIED_SIDE;
            case 2 -> PaintSideMode.INDEPENDENT_SIDES;
            default -> PaintSideMode.AUTO_EDGE;
        };

        float thickness = PaintLimits.clampThickness(cur.readU8());
        float depthOffset = PaintLimits.clampDepthOffset(cur.readS8());
        int r = cur.readU8();
        int g = cur.readU8();
        int b = cur.readU8();
        if (subVer >= 2 && cur.remaining() >= 4) {
            thickness = PaintLimits.clampThickness(cur.readS16BE() / 10.0f);
            depthOffset = PaintLimits.clampDepthOffset(cur.readS16BE() / 10.0f);
        }
        return new FlatGeom(res, thickness, depthOffset, backMode, sideMode, (r << 16) | (g << 8) | b);
    }

    private record RoofGeom(PaintResolution resolution, float wallHeight, float verticalOffset,
                            boolean gutterEnabled, int gutterColorRgb, int edgeColorRgb) {}

    private static byte[] encodeRoofGeom(RoofData roof) {
        int resBits = roof.resolution() == PaintResolution.RES_32 ? 1 : 0;
        int packedFlags = (resBits & 0x03) | (roof.gutterEnabled() ? 0x04 : 0);
        int gRgb = roof.gutterColorRgb();
        int eRgb = roof.edgeColorRgb();
        int wh10 = Math.round(roof.wallHeight() * 10.0f);
        int vo10 = Math.round(roof.verticalOffset() * 10.0f);
        return new byte[]{
                (byte) ROOF_GEOM_SUBVER,
                (byte) packedFlags,
                (byte) (Math.round(roof.wallHeight()) & 0xFF),
                (byte) Math.round(roof.verticalOffset()),
                (byte) ((gRgb >>> 16) & 0xFF),
                (byte) ((gRgb >>> 8) & 0xFF),
                (byte) (gRgb & 0xFF),
                (byte) ((eRgb >>> 16) & 0xFF),
                (byte) ((eRgb >>> 8) & 0xFF),
                (byte) (eRgb & 0xFF),
                (byte) ((wh10 >>> 8) & 0xFF),
                (byte) (wh10 & 0xFF),
                (byte) ((vo10 >>> 8) & 0xFF),
                (byte) (vo10 & 0xFF)
        };
    }

    private static RoofGeom decodeRoofGeom(Cursor cur) throws IOException {
        int subVer = cur.readU8();
        if (subVer < 1) throw new IOException("Invalid roof GEOM subVer: " + subVer);
        int packedFlags = cur.readU8();
        int resBits = packedFlags & 0x03;
        PaintResolution res = switch (resBits) {
            case 0 -> PaintResolution.RES_16;
            case 1 -> PaintResolution.RES_32;
            default -> throw new IOException("Unsupported resolution code: " + resBits);
        };
        boolean gutterEnabled = (packedFlags & 0x04) != 0;
        float wallHeight = FreePaintRoofConfig.clampWallHeight(cur.readU8());
        float verticalOffset = FreePaintRoofConfig.clampVerticalOffset(cur.readS8());
        int gr = cur.readU8(), gg = cur.readU8(), gb = cur.readU8();
        int er = cur.readU8(), eg = cur.readU8(), eb = cur.readU8();
        if (subVer >= 2 && cur.remaining() >= 4) {
            wallHeight = FreePaintRoofConfig.clampWallHeight(cur.readS16BE() / 10.0f);
            verticalOffset = FreePaintRoofConfig.clampVerticalOffset(cur.readS16BE() / 10.0f);
        }
        return new RoofGeom(res, wallHeight, verticalOffset, gutterEnabled,
                (gr << 16) | (gg << 8) | gb, (er << 16) | (eg << 8) | eb);
    }

    private record OmniGeom(PaintResolution resolution, float sizeX, float sizeY, float sizeZ,
                            float offsetX, float offsetY, float offsetZ,
                            OmniUvMode uvMode, OmniFaceMode faceMode, boolean noCollision, int edgeColorRgb) {}

    private static byte[] encodeOmniGeom(OmniData omni) {
        int resBits = omni.resolution() == PaintResolution.RES_32 ? 1 : 0;
        int packedFlags = (resBits & 0x03)
                | ((omni.uvMode().id() & 0x03) << 2)
                | ((omni.faceMode().id() & 0x03) << 4)
                | (omni.noCollision() ? 0x40 : 0);
        int eRgb = omni.edgeColorRgb();
        int sx10 = Math.round(omni.sizeX() * 10.0f);
        int sy10 = Math.round(omni.sizeY() * 10.0f);
        int sz10 = Math.round(omni.sizeZ() * 10.0f);
        int ox10 = Math.round(omni.offsetX() * 10.0f);
        int oy10 = Math.round(omni.offsetY() * 10.0f);
        int oz10 = Math.round(omni.offsetZ() * 10.0f);
        return new byte[]{
                (byte) OMNI_GEOM_SUBVER,
                (byte) packedFlags,
                (byte) (Math.round(omni.sizeX()) & 0xFF),
                (byte) (Math.round(omni.sizeY()) & 0xFF),
                (byte) (Math.round(omni.sizeZ()) & 0xFF),
                (byte) Math.round(omni.offsetX()),
                (byte) Math.round(omni.offsetY()),
                (byte) Math.round(omni.offsetZ()),
                (byte) ((eRgb >>> 16) & 0xFF),
                (byte) ((eRgb >>> 8) & 0xFF),
                (byte) (eRgb & 0xFF),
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
        int packedFlags = cur.readU8();
        PaintResolution res = (packedFlags & 0x03) == 1 ? PaintResolution.RES_32 : PaintResolution.RES_16;
        OmniUvMode uvMode = OmniUvMode.fromId((packedFlags >>> 2) & 0x03);
        OmniFaceMode faceMode = OmniFaceMode.fromId((packedFlags >>> 4) & 0x03);
        boolean noCol = (packedFlags & 0x40) != 0;
        float sx = FreePaintOmniConfig.clampSize(cur.readU8());
        float sy = FreePaintOmniConfig.clampSize(cur.readU8());
        float sz = FreePaintOmniConfig.clampSize(cur.readU8());
        float ox = FreePaintOmniConfig.clampOffset(cur.readS8());
        float oy = FreePaintOmniConfig.clampOffset(cur.readS8());
        float oz = FreePaintOmniConfig.clampOffset(cur.readS8());
        int er = cur.readU8(), eg = cur.readU8(), eb = cur.readU8();
        if (subVer >= 2 && cur.remaining() >= 12) {
            sx = FreePaintOmniConfig.clampSize(cur.readS16BE() / 10.0f);
            sy = FreePaintOmniConfig.clampSize(cur.readS16BE() / 10.0f);
            sz = FreePaintOmniConfig.clampSize(cur.readS16BE() / 10.0f);
            ox = FreePaintOmniConfig.clampOffset(cur.readS16BE() / 10.0f);
            oy = FreePaintOmniConfig.clampOffset(cur.readS16BE() / 10.0f);
            oz = FreePaintOmniConfig.clampOffset(cur.readS16BE() / 10.0f);
        }
        return new OmniGeom(res, sx, sy, sz, ox, oy, oz, uvMode, faceMode, noCol, (er << 16) | (eg << 8) | eb);
    }

    private record FmapData(int slotMask, List<Integer> texIndices) {}

    private static byte[] encodeFmap(int slotMask, List<Integer> indices) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 + indices.size());
        writeVarInt(out, slotMask);
        for (int idx : indices) {
            writeVarInt(out, idx);
        }
        return out.toByteArray();
    }

    private static FmapData decodeFmap(Cursor cur) throws IOException {
        int mask = cur.readVarInt();
        int count = Integer.bitCount(mask);
        List<Integer> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(cur.readVarInt());
        }
        return new FmapData(mask, list);
    }

    private static byte[] encodeTexPool(List<PanelTexturePacker.PackedTexture> list, int defaultW, int defaultH) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        writeVarInt(out, list.size());
        for (PanelTexturePacker.PackedTexture pt : list) {
            boolean customDim = pt.width() != defaultW || pt.height() != defaultH;
            int texFlags = (pt.codec().id() & 0x0F)
                    | (pt.opaqueOnly() ? 0x10 : 0)
                    | (customDim ? 0x20 : 0);
            out.write(texFlags);
            if (customDim) {
                writeVarInt(out, pt.width());
                writeVarInt(out, pt.height());
            }
            writeVarInt(out, pt.payload().length);
            out.writeBytes(pt.payload());
        }
        return out.toByteArray();
    }

    private static void decodeTexPool(Cursor cur, int defaultW, int defaultH,
                                      List<int[]> outPixels,
                                      List<PanelTexturePacker.Codec> outCodecs) throws IOException {
        int count = cur.readVarInt();
        if (count < 0 || count > 64) {
            throw new IOException("Invalid texture pool count: " + count);
        }
        for (int i = 0; i < count; i++) {
            int texFlags = cur.readU8();
            int codecId = texFlags & 0x0F;
            boolean opaqueOnly = (texFlags & 0x10) != 0;
            boolean customDim = (texFlags & 0x20) != 0;
            int w = customDim ? cur.readVarInt() : defaultW;
            int h = customDim ? cur.readVarInt() : defaultH;
            int dataLen = cur.readVarInt();
            byte[] payload = cur.readBytes(dataLen);

            PanelTexturePacker.Codec codec = PanelTexturePacker.Codec.byId(codecId);
            int[] pixels = PanelTexturePacker.unpack(codec, opaqueOnly, w, h, payload);
            outPixels.add(pixels);
            outCodecs.add(codec);
        }
    }

    private record MetaData(String name, String author, long createdAtMs, String modVersion) {}

    private static byte[] encodeMeta(PanelData panel) {
        return encodeMetaFields(panel.name(), panel.author(), panel.createdAtMs(), panel.modVersion());
    }

    private static byte[] encodeMetaFields(String name, String author, long createdAtMs, String modVersion) {
        List<byte[]> entries = new ArrayList<>();
        if (!name.isEmpty()) {
            entries.add(encodeMetaString(META_KEY_NAME, name));
        }
        if (!author.isEmpty()) {
            entries.add(encodeMetaString(META_KEY_AUTHOR, author));
        }
        if (createdAtMs > 0L) {
            ByteArrayOutputStream e = new ByteArrayOutputStream(10);
            e.write(META_KEY_CREATED_AT);
            writeVarInt(e, 8);
            long t = createdAtMs;
            for (int shift = 56; shift >= 0; shift -= 8) {
                e.write((int) ((t >>> shift) & 0xFF));
            }
            entries.add(e.toByteArray());
        }
        if (!modVersion.isEmpty()) {
            entries.add(encodeMetaString(META_KEY_MOD_VERSION, modVersion));
        }
        if (entries.isEmpty()) return new byte[0];

        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        writeVarInt(out, entries.size());
        for (byte[] entry : entries) {
            out.writeBytes(entry);
        }
        return out.toByteArray();
    }

    private static byte[] encodeMetaString(int keyId, String val) {
        byte[] utf8 = val.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(2 + utf8.length);
        out.write(keyId & 0xFF);
        writeVarInt(out, utf8.length);
        out.writeBytes(utf8);
        return out.toByteArray();
    }

    private static MetaData decodeMeta(Cursor cur) throws IOException {
        int count = cur.readVarInt();
        String name = "";
        String author = "";
        long createdAt = 0L;
        String modVer = "";
        for (int i = 0; i < count && cur.hasRemaining(); i++) {
            int keyId = cur.readU8();
            int valLen = cur.readVarInt();
            byte[] val = cur.readBytes(valLen);
            switch (keyId) {
                case META_KEY_NAME -> name = new String(val, StandardCharsets.UTF_8);
                case META_KEY_AUTHOR -> author = new String(val, StandardCharsets.UTF_8);
                case META_KEY_CREATED_AT -> {
                    if (val.length == 8) {
                        long t = 0L;
                        for (int b = 0; b < 8; b++) {
                            t = (t << 8) | (val[b] & 0xFFL);
                        }
                        createdAt = t;
                    }
                }
                case META_KEY_MOD_VERSION -> modVer = new String(val, StandardCharsets.UTF_8);
                case META_KEY_CUSTOM -> {
                    // Forward-compatible custom metadata entry: ignored by v1 core
                }
                default -> {
                    // Unknown future metadata key: safely ignored
                }
            }
        }
        return new MetaData(name, author, createdAt, modVer);
    }

    // ---- Low-level binary helpers ----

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
        private final byte[] buf;
        private int pos;
        private final int end;

        Cursor(byte[] buf, int start, int end) {
            this.buf = buf;
            this.pos = start;
            this.end = end;
        }

        boolean hasRemaining() {
            return pos < end;
        }

        int remaining() {
            return end - pos;
        }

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
            int result = 0;
            int shift = 0;
            while (shift < 35) {
                int b = readU8();
                result |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
            throw new IOException("Malformed varint");
        }

        byte[] readBytes(int len) throws IOException {
            if (len < 0 || pos + len > end) throw new IOException("Truncated byte slice (" + len + ")");
            byte[] out = Arrays.copyOfRange(buf, pos, pos + len);
            pos += len;
            return out;
        }

        String readUtf8(int len) throws IOException {
            return new String(readBytes(len), StandardCharsets.UTF_8);
        }
    }
}
