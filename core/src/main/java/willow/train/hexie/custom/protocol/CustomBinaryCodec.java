package willow.train.hexie.custom.protocol;

import static willow.train.hexie.base.network.PacketIO.readEnumUnchecked;
import static willow.train.hexie.base.network.PacketIO.readUuid;
import static willow.train.hexie.base.network.PacketIO.writeUuid;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.text.DisplayText;
import willow.train.hexie.base.util.GzipStreams;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkDownloadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageStickerRemoveMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageStickerUpsertMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageWorkbenchApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlacePlaceMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlaceUpdateMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.HandSlot;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchDataMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintManifestDeltaMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintManifestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintMissingMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetDeleteMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSaveOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSavePanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSaveRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintRestoreMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintSyncAckMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerChunkSyncMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageMissingMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageRestoreMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageSyncMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerRemoveMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerUpsertMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.WorkbenchApplyMsg;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorTag;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-Java deterministic big-endian {@link DataInput}/{@link DataOutput} binary codec for all
 * 4 HeXie Custom Authoring Systems (FreePaint Panel+Roof+Omni, FreePlace, FreeSticker, ModelWorkbench),
 * replacing all internal SNBT string serialization and delegating canonical cell/attachment layouts
 * to Z0 {@link CellPayloadBinaryCodec} with zero MC/NeoForge/JOML/LWJGL/Gson dependencies.
 *
 * <p>Security &amp; DoS invariants:
 * <ul>
 *   <li>Explicit recursion depth guard ({@code depth >= Node.MAX_DEPTH && childCount > 0} and
 *       {@code depth > Node.MAX_DEPTH}) throws {@link IllegalArgumentException} immediately before
 *       allocating child lists or recursing.</li>
 *   <li>Strict pre-allocation bounds on every variable list, map, string, and byte array (capped
 *       initial capacities and chunked reads above 64 KiB) prevent OOM from forged length headers.</li>
 *   <li>Header peek helpers ({@link #peekCell}, {@link #peekCarriageCell}, {@link #peekStickerHeader},
 *       {@link #peekCarriageStickerHeader}) let {@code CustomNetworkHandlers} ({@code Z9B-C19})
 *       enforce reach/permission/carriage/held-item pre-auth BEFORE decoding recursive scenes or blobs.</li>
 *   <li>All {@code decode*(byte[])} entrypoints reject null/empty/truncated/trailing-byte payloads
 *       with {@link IllegalArgumentException}.</li>
 * </ul>
 */
public final class CustomBinaryCodec {
    /** Binary format version replacing legacy v1 SNBT payloads. */
    public static final byte VERSION_BINARY = 2;

    /** Discriminant tag for {@link PaintPresetEntry} binary records (non-CellPayload catalog entry). */
    private static final int TAG_PAINT_PRESET = 0x50;

    /** Chunk size for guarded byte[] reads so forged multi-MiB headers on short streams cannot OOM. */
    private static final int STREAM_READ_CHUNK_BYTES = 65_536;

    /** Max initial collection pre-allocation cap before elements are actually read from stream. */
    private static final int MAX_PREALLOC_SMALL = 64;
    private static final int MAX_PREALLOC_MEDIUM = 256;

    // UTF-8 byte limits for packet fields outside the shared cell layouts.
    private static final int UTF_HASH_BYTES = 80;
    private static final int UTF_SHORT_TEXT_BYTES = 256;
    private static final int UTF_STICKER_HASH_BYTES = 512;

    private CustomBinaryCodec() {}

    // -------------------------------------------------------------------------
    // Pre-auth zero-recursion header peek records (for Z9B-C19)
    // -------------------------------------------------------------------------

    public record CarriageCellHeader(UUID carriageId, Cell localCell) {
        public CarriageCellHeader {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
        }
    }

    public record StickerHeader(UUID stickerId, Cell anchorCell, Face facing, StickerMode mode) {
        public StickerHeader {
            Objects.requireNonNull(stickerId, "stickerId");
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(mode, "mode");
        }
    }

    public record CarriageStickerHeader(
            UUID carriageId,
            UUID stickerId,
            Cell anchorCell,
            Face facing,
            StickerMode mode
    ) {
        public CarriageStickerHeader {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(stickerId, "stickerId");
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(mode, "mode");
        }
    }

    /** Peeks the leading 12-byte {@link Cell} header without decoding any subsequent payload body. */
    public static Cell peekCell(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return readCell(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated Cell header", e);
        }
    }

    /** Peeks the leading 16-byte {@link UUID} header without decoding any subsequent payload body. */
    public static UUID peekUuid(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return readUuid(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated UUID header", e);
        }
    }

    /** Peeks the leading 28-byte {@code (carriageId, localCell)} header before decoding scene/blobs. */
    public static CarriageCellHeader peekCarriageCell(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return new CarriageCellHeader(readUuid(in), readCell(in));
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated CarriageCell header", e);
        }
    }

    /** Peeks the leading 32-byte sticker metadata of a {@link StickerUpsertMsg} payload in O(1). */
    public static StickerHeader peekStickerHeader(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return readStickerHeader(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated StickerUpsert header", e);
        }
    }

    /** Peeks the leading 48-byte carriage + sticker metadata of a {@link CarriageStickerUpsertMsg} before any PNG bytes. */
    public static CarriageStickerHeader peekCarriageStickerHeader(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            UUID carriageId = readUuid(in);
            StickerHeader sh = readStickerHeader(in);
            return new CarriageStickerHeader(carriageId, sh.stickerId(), sh.anchorCell(), sh.facing(), sh.mode());
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated CarriageStickerUpsert header", e);
        }
    }

    // -------------------------------------------------------------------------
    // Optional 1-byte opcode framing helpers (for CHANNEL_C2S / CHANNEL_S2C)
    // -------------------------------------------------------------------------

    public static byte[] encodeFramed(byte opcode, byte[] body) {
        if (!CustomNetOps.isKnownOp(opcode)) {
            throw new IllegalArgumentException("Unknown CustomNetOps opcode: 0x" + Integer.toHexString(opcode & 0xFF));
        }
        byte[] safeBody = body == null ? new byte[0] : body;
        byte[] frame = new byte[1 + safeBody.length];
        frame[0] = opcode;
        if (safeBody.length > 0) {
            System.arraycopy(safeBody, 0, frame, 1, safeBody.length);
        }
        return frame;
    }

    public static byte decodeFramedOpcode(byte[] frame) {
        requireNonEmpty(frame, "frame");
        byte op = frame[0];
        if (!CustomNetOps.isKnownOp(op)) {
            throw new IllegalArgumentException("Unknown CustomNetOps opcode: 0x" + Integer.toHexString(op & 0xFF));
        }
        return op;
    }

    public static byte[] decodeFramedBody(byte[] frame) {
        requireNonEmpty(frame, "frame");
        byte[] body = new byte[frame.length - 1];
        if (body.length > 0) {
            System.arraycopy(frame, 1, body, 0, body.length);
        }
        return body;
    }

    // -------------------------------------------------------------------------
    // Lossless Z0 <-> Z9-B record conversions
    // -------------------------------------------------------------------------

    public static FreePaintPanelCellData toPanelCellData(PanelConfig cfg) {
        return (cfg != null ? cfg : PanelConfig.DEFAULT).toCellData();
    }

    public static PanelConfig fromPanelCellData(FreePaintPanelCellData cell) {
        return PanelConfig.fromCellData(cell);
    }

    public static FreePaintRoofCellData toRoofCellData(RoofConfig cfg) {
        return (cfg != null ? cfg : RoofConfig.DEFAULT).toCellData();
    }

    public static RoofConfig fromRoofCellData(FreePaintRoofCellData cell) {
        return RoofConfig.fromCellData(cell);
    }

    public static FreePaintOmniCellData toOmniCellData(OmniConfig cfg) {
        return (cfg != null ? cfg : OmniConfig.DEFAULT).toCellData();
    }

    public static OmniConfig fromOmniCellData(FreePaintOmniCellData cell) {
        return OmniConfig.fromCellData(cell);
    }

    public static FreePlaceCellData toFreePlaceCellData(FreePlaceConfig cfg) {
        return (cfg != null ? cfg : FreePlaceConfig.DEFAULT).toCellData();
    }

    public static FreePlaceConfig fromFreePlaceCellData(FreePlaceCellData cell) {
        return FreePlaceConfig.fromCellData(cell);
    }

    public static StickerAttachmentPayload toStickerAttachment(StickerEntry entry) {
        return Objects.requireNonNull(entry, "entry").toAttachmentPayload();
    }

    public static StickerEntry fromStickerAttachment(StickerAttachmentPayload att) {
        return StickerEntry.fromAttachmentPayload(att);
    }

    public static ModelWorkbenchCellData toWorkbenchCellData(SceneConfig cfg) {
        return WorkbenchModels.toCellData(cfg, false);
    }

    public static ModelWorkbenchCellData toWorkbenchCellData(
            SceneConfig cfg, boolean doorOpen, List<Cell> spawnedColliderOffsets) {
        return WorkbenchModels.toCellData(cfg, doorOpen, spawnedColliderOffsets);
    }

    public static SceneConfig fromWorkbenchCellData(ModelWorkbenchCellData cell) {
        return WorkbenchModels.fromCellData(cell, true);
    }

    public static ModelWorkbenchCellData.WorkbenchNode toWorkbenchNode(Node node) {
        return WorkbenchModels.toCellNode(node);
    }

    public static Node fromWorkbenchNode(ModelWorkbenchCellData.WorkbenchNode node) {
        return WorkbenchModels.fromCellNode(node, true);
    }

    // -------------------------------------------------------------------------
    // Core Domain Binary Codecs (byte[] + DataInput/DataOutput stream overloads)
    // -------------------------------------------------------------------------

    public static byte[] encodePanel(PanelConfig cfg) {
        return encodeWith(out -> writePanel(out, cfg));
    }

    public static PanelConfig decodePanel(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readPanel);
    }

    public static void writePanel(DataOutput out, PanelConfig cfg) throws IOException {
        writePanelCell(out, toPanelCellData(cfg));
    }

    public static PanelConfig readPanel(DataInput in) throws IOException {
        return fromPanelCellData(readPanelCell(in));
    }

    public static byte[] encodePanelCell(FreePaintPanelCellData cell) {
        return encodeWith(out -> writePanelCell(out, cell));
    }

    public static FreePaintPanelCellData decodePanelCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readPanelCell);
    }

    public static void writePanelCell(DataOutput out, FreePaintPanelCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePaintPanelCellData.DEFAULT);
    }

    public static FreePaintPanelCellData readPanelCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PAINT_PANEL, FreePaintPanelCellData.class);
    }

    public static byte[] encodeRoof(RoofConfig cfg) {
        return encodeWith(out -> writeRoof(out, cfg));
    }

    public static RoofConfig decodeRoof(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readRoof);
    }

    public static void writeRoof(DataOutput out, RoofConfig cfg) throws IOException {
        writeRoofCell(out, toRoofCellData(cfg));
    }

    public static RoofConfig readRoof(DataInput in) throws IOException {
        return fromRoofCellData(readRoofCell(in));
    }

    public static byte[] encodeRoofCell(FreePaintRoofCellData cell) {
        return encodeWith(out -> writeRoofCell(out, cell));
    }

    public static FreePaintRoofCellData decodeRoofCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readRoofCell);
    }

    public static void writeRoofCell(DataOutput out, FreePaintRoofCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePaintRoofCellData.DEFAULT);
    }

    public static FreePaintRoofCellData readRoofCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PAINT_ROOF, FreePaintRoofCellData.class);
    }

    public static byte[] encodeOmni(OmniConfig cfg) {
        return encodeWith(out -> writeOmni(out, cfg));
    }

    public static OmniConfig decodeOmni(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readOmni);
    }

    public static void writeOmni(DataOutput out, OmniConfig cfg) throws IOException {
        writeOmniCell(out, toOmniCellData(cfg));
    }

    public static OmniConfig readOmni(DataInput in) throws IOException {
        return fromOmniCellData(readOmniCell(in));
    }

    public static byte[] encodeOmniCell(FreePaintOmniCellData cell) {
        return encodeWith(out -> writeOmniCell(out, cell));
    }

    public static FreePaintOmniCellData decodeOmniCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readOmniCell);
    }

    public static void writeOmniCell(DataOutput out, FreePaintOmniCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePaintOmniCellData.DEFAULT);
    }

    public static FreePaintOmniCellData readOmniCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PAINT_OMNI, FreePaintOmniCellData.class);
    }

    public static byte[] encodePreset(PaintPresetEntry entry) {
        return encodeWith(out -> writePreset(out, entry));
    }

    public static PaintPresetEntry decodePreset(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readPreset);
    }

    public static void writePreset(DataOutput out, PaintPresetEntry entry) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(entry, "entry");
        out.writeByte(VERSION_BINARY);
        out.writeByte(TAG_PAINT_PRESET);
        writeUtf(out, clampChars(entry.id(), CustomNetOps.MAX_PRESET_ID_LENGTH), UTF_SHORT_TEXT_BYTES);
        writeUtf(out, clampChars(entry.name(), CustomNetOps.MAX_PRESET_NAME_LENGTH), UTF_SHORT_TEXT_BYTES);
        int kind = entry.isOmni() ? 2 : (entry.isRoof() ? 1 : 0);
        out.writeByte(kind);
        if (kind == 2) {
            CellPayloadBinaryCodec.write(out, toOmniCellData(entry.omniConfig()));
        } else if (kind == 1) {
            CellPayloadBinaryCodec.write(out, toRoofCellData(entry.roofConfig()));
        } else {
            CellPayloadBinaryCodec.write(out, toPanelCellData(entry.panelConfig()));
        }
        writeUtf(out, clampChars(entry.authorName(), CustomNetOps.MAX_AUTHOR_NAME_LENGTH), UTF_SHORT_TEXT_BYTES);
        out.writeLong(entry.updatedAtEpochMs());
    }

    public static PaintPresetEntry readPreset(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        CellPayloadBinaryCodec.expectTag(in, TAG_PAINT_PRESET, "PaintPresetEntry");
        String id = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId");
        String name = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName");
        int kind = in.readUnsignedByte();
        if (kind == 2) {
            OmniConfig oc = fromOmniCellData(
                    CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PAINT_OMNI, FreePaintOmniCellData.class));
            String author = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_AUTHOR_NAME_LENGTH, "authorName");
            long ts = in.readLong();
            return PaintPresetEntry.ofOmni(id, name, oc, author, ts);
        }
        if (kind == 1) {
            RoofConfig rc = fromRoofCellData(
                    CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PAINT_ROOF, FreePaintRoofCellData.class));
            String author = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_AUTHOR_NAME_LENGTH, "authorName");
            long ts = in.readLong();
            return PaintPresetEntry.ofRoof(id, name, rc, author, ts);
        }
        PanelConfig pc = fromPanelCellData(
                CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PAINT_PANEL, FreePaintPanelCellData.class));
        String author = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_AUTHOR_NAME_LENGTH, "authorName");
        long ts = in.readLong();
        return PaintPresetEntry.ofPanel(id, name, pc, author, ts);
    }

    public static byte[] encodeFreePlace(FreePlaceConfig cfg) {
        return encodeWith(out -> writeFreePlace(out, cfg));
    }

    public static FreePlaceConfig decodeFreePlace(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readFreePlace);
    }

    public static void writeFreePlace(DataOutput out, FreePlaceConfig cfg) throws IOException {
        writeFreePlaceCell(out, toFreePlaceCellData(cfg));
    }

    public static FreePlaceConfig readFreePlace(DataInput in) throws IOException {
        return fromFreePlaceCellData(readFreePlaceCell(in));
    }

    public static byte[] encodeFreePlaceCell(FreePlaceCellData cell) {
        return encodeWith(out -> writeFreePlaceCell(out, cell));
    }

    public static FreePlaceCellData decodeFreePlaceCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readFreePlaceCell);
    }

    public static void writeFreePlaceCell(DataOutput out, FreePlaceCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePlaceCellData.DEFAULT);
    }

    public static FreePlaceCellData readFreePlaceCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_FREE_PLACE, FreePlaceCellData.class);
    }

    public static byte[] encodeSticker(StickerEntry entry) {
        return encodeWith(out -> writeSticker(out, entry));
    }

    public static StickerEntry decodeSticker(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readSticker);
    }

    public static void writeSticker(DataOutput out, StickerEntry entry) throws IOException {
        writeStickerAttachment(out, toStickerAttachment(entry));
    }

    public static StickerEntry readSticker(DataInput in) throws IOException {
        return fromStickerAttachment(readStickerAttachment(in));
    }

    public static byte[] encodeStickerAttachment(StickerAttachmentPayload att) {
        return encodeWith(out -> writeStickerAttachment(out, att));
    }

    public static StickerAttachmentPayload decodeStickerAttachment(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readStickerAttachment);
    }

    public static void writeStickerAttachment(DataOutput out, StickerAttachmentPayload att) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(att, "att");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.writeAttachment(out, att);
    }

    public static StickerAttachmentPayload readStickerAttachment(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpectedSticker(in);
    }

    /** Switch large workbench scenes from verbose NBT to a compact binary stream. */
    public static final int COMPACT_WORKBENCH_NBT_THRESHOLD = 64;

    public static byte[] encodeWorkbench(SceneConfig cfg) {
        return encodeWith(out -> writeWorkbench(out, cfg));
    }

    public static SceneConfig decodeWorkbench(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readWorkbench);
    }

    /**
     * Encodes a {@link SceneConfig} using the lossless Z0 binary layout compressed with GZIP.
     * Shrinks multi-thousand-node workbench scenes by ~50x-100x compared to nested NBT compounds.
     */
    public static byte[] encodeWorkbenchGzip(SceneConfig cfg) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(GzipStreams.output(bytes, 8192))) {
            writeWorkbench(out, cfg);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to GZIP-encode workbench scene", e);
        }
        return bytes.toByteArray();
    }

    /** Parse one scene as it inflates. Never materialize or drain arbitrary trailing output. */
    public static SceneConfig decodeWorkbenchGzip(byte[] compressed) {
        requireNonEmpty(compressed, "compressed");
        try (var gzip = GzipStreams.input(new ByteArrayInputStream(compressed), 8192);
             var in = new DataInputStream(new BufferedInputStream(gzip))) {
            SceneConfig scene = readWorkbench(in);
            // Reaching EOF verifies the gzip CRC and detects truncated streams.
            if (in.read() != -1) throw new IOException("Trailing workbench data");
            return scene;
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed GZIP workbench payload: " + e.getMessage(), e);
        }
    }

    /**
     * Returns {@code true} when {@code cfg} has enough nodes, collision/interact boxes, or keyframes
     * that verbose NBT would be bloated and compact GZIP binary NBT ({@code wb_gz}) should be used.
     */
    public static boolean shouldUseCompactWorkbenchNbt(SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        int[] score = {0};
        accumulateNbtComplexity(cfg.roots(), 0, score, COMPACT_WORKBENCH_NBT_THRESHOLD);
        return score[0] >= COMPACT_WORKBENCH_NBT_THRESHOLD;
    }

    private static void accumulateNbtComplexity(List<Node> nodes, int depth, int[] score, int cap) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH || score[0] >= cap) return;
        for (Node n : nodes) {
            long weight = 1L + n.collisionBoxes().size() + n.doorInteractBoxes().size() + n.doorKeyframes().size();
            // Classic NBT strings are limited to 65,535 bytes of modified UTF-8. Prefer
            // the binary format whenever any field could exceed that representation.
            if (weight >= cap - score[0] || needsBinaryStrings(n)) {
                score[0] = cap;
                return;
            }
            score[0] += (int) weight;
            accumulateNbtComplexity(n.children(), depth + 1, score, cap);
            if (score[0] >= cap) return;
        }
    }

    private static boolean needsBinaryStrings(Node n) {
        if (!DisplayText.fitsModifiedUtf(n.id()) || !DisplayText.fitsModifiedUtf(n.name())
                || !DisplayText.fitsModifiedUtf(n.sourceFormat())
                || !DisplayText.fitsModifiedUtf(n.meshHash()) || !DisplayText.fitsModifiedUtf(n.textureHash())
                || n.couplerSpec() != null && !DisplayText.fitsModifiedUtf(n.couplerSpec().couplerModelId())) return true;
        for (var box : n.collisionBoxes()) {
            if (!DisplayText.fitsModifiedUtf(box.id()) || !DisplayText.fitsModifiedUtf(box.name())) return true;
        }
        for (var box : n.doorInteractBoxes()) {
            if (!DisplayText.fitsModifiedUtf(box.id()) || !DisplayText.fitsModifiedUtf(box.name())) return true;
        }
        return false;
    }

    public static void writeWorkbench(DataOutput out, SceneConfig cfg) throws IOException {
        writeWorkbenchCell(out, toWorkbenchCellData(cfg));
    }

    public static SceneConfig readWorkbench(DataInput in) throws IOException {
        return fromWorkbenchCellData(readWorkbenchCell(in));
    }

    public static byte[] encodeWorkbenchCell(ModelWorkbenchCellData cell) {
        return encodeWith(out -> writeWorkbenchCell(out, cell));
    }

    public static ModelWorkbenchCellData decodeWorkbenchCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readWorkbenchCell);
    }

    public static void writeWorkbenchCell(DataOutput out, ModelWorkbenchCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : ModelWorkbenchCellData.EMPTY);
    }

    public static ModelWorkbenchCellData readWorkbenchCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_MODEL_WORKBENCH, ModelWorkbenchCellData.class);
    }

    /**
     * Writes a single {@link Node} tree using the exact Z0 {@link CellPayloadBinaryCodec} layout,
     * rejecting subtrees that exceed the stack guard.
     */
    public static void writeNode(DataOutput out, Node node, int depth) throws IOException {
        Objects.requireNonNull(out, "out");
        CellPayloadBinaryCodec.writeWorkbenchNode(out, WorkbenchModels.toCellNode(node, depth), depth);
    }

    /**
     * Reads a single {@link Node} tree with strict recursion guard:
     * immediately throws {@link IllegalArgumentException} if {@code depth > Node.MAX_DEPTH}
     * or {@code depth >= Node.MAX_DEPTH && childCount > 0} before allocating or recursing.
     */
    public static Node readNode(DataInput in, int depth) throws IOException {
        Objects.requireNonNull(in, "in");
        return fromWorkbenchNode(CellPayloadBinaryCodec.readWorkbenchNode(in, depth));
    }

    public static byte[] encodeWorkbenchCollider(WorkbenchColliderCellData collider) {
        return encodeWith(out -> writeWorkbenchCollider(out, collider));
    }

    public static WorkbenchColliderCellData decodeWorkbenchCollider(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readWorkbenchCollider);
    }

    public static void writeWorkbenchCollider(DataOutput out, WorkbenchColliderCellData collider) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, collider != null ? collider : WorkbenchColliderCellData.EMPTY);
    }

    public static WorkbenchColliderCellData readWorkbenchCollider(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return CellPayloadBinaryCodec.readExpected(in, CellPayload.TAG_WORKBENCH_COLLIDER, WorkbenchColliderCellData.class);
    }

    // -------------------------------------------------------------------------
    // Direct Z0 CellPayload / AttachmentPayload pass-through (zero SNBT)
    // -------------------------------------------------------------------------

    public static void writeCellPayload(DataOutput out, CellPayload payload) throws IOException {
        CellPayloadBinaryCodec.write(out, payload);
    }

    public static CellPayload readCellPayload(DataInput in) throws IOException {
        return CellPayloadBinaryCodec.read(in);
    }

    public static void writeAttachmentPayload(DataOutput out, AttachmentPayload payload) throws IOException {
        CellPayloadBinaryCodec.writeAttachment(out, payload);
    }

    public static AttachmentPayload readAttachmentPayload(DataInput in) throws IOException {
        return CellPayloadBinaryCodec.readAttachment(in);
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 1: FreePaint (10 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodePaintApplyPanel(PaintApplyPanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writePanel(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintApplyPanelMsg decodePaintApplyPanel(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            PanelConfig cfg = readPanel(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintApplyPanelMsg(pos, cfg, blobs);
        });
    }

    public static byte[] encodePaintApplyRoof(PaintApplyRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writeRoof(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintApplyRoofMsg decodePaintApplyRoof(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            RoofConfig cfg = readRoof(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintApplyRoofMsg(pos, cfg, blobs);
        });
    }

    public static byte[] encodePaintPresetSavePanel(PaintPresetSavePanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES);
            writeUtf(out, msg.presetName(), UTF_SHORT_TEXT_BYTES);
            writePanel(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintPresetSavePanelMsg decodePaintPresetSavePanel(byte[] data) {
        return decodeWith(data, in -> {
            String pid = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId");
            String pname = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName");
            PanelConfig cfg = readPanel(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintPresetSavePanelMsg(pid, pname, cfg, blobs);
        });
    }

    public static byte[] encodePaintPresetSaveRoof(PaintPresetSaveRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES);
            writeUtf(out, msg.presetName(), UTF_SHORT_TEXT_BYTES);
            writeRoof(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintPresetSaveRoofMsg decodePaintPresetSaveRoof(byte[] data) {
        return decodeWith(data, in -> {
            String pid = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId");
            String pname = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName");
            RoofConfig cfg = readRoof(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintPresetSaveRoofMsg(pid, pname, cfg, blobs);
        });
    }

    public static byte[] encodePaintPresetDelete(PaintPresetDeleteMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES));
    }

    public static PaintPresetDeleteMsg decodePaintPresetDelete(byte[] data) {
        return decodeWith(data, in -> new PaintPresetDeleteMsg(
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId")));
    }

    /** A full hash list can exceed the 1 MiB frame limit. Send presets once, then hash-only deltas. */
    public static void encodePaintManifestPages(long version, List<String> hashes, List<PaintPresetEntry> presets,
                                                BiConsumer<PacketId, byte[]> sink) {
        int page = CustomNetOps.MAX_DELTA_HASHES;
        int first = Math.min(hashes.size(), page);
        sink.accept(CustomNetOps.PAINT_MANIFEST_S2C, encodePaintManifest(new PaintManifestMsg(
                version, Set.copyOf(hashes.subList(0, first)), presets)));
        for (int i = first; i < hashes.size(); i += page) {
            var delta = new PaintManifestDeltaMsg(version, hashes.subList(i, Math.min(i + page, hashes.size())),
                    List.of(), List.of(), List.of());
            sink.accept(CustomNetOps.PAINT_MANIFEST_DELTA_S2C, encodePaintManifestDelta(delta));
        }
    }

    public static byte[] encodePaintManifest(PaintManifestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeLong(msg.manifestVersion());
            int hc = Math.min(msg.activeHashes().size(), CustomNetOps.MAX_MANIFEST_HASHES);
            out.writeInt(hc);
            int hw = 0;
            for (String h : msg.activeHashes()) {
                if (hw++ >= hc) break;
                writeUtf(out, h, UTF_HASH_BYTES);
            }
            int pc = Math.min(msg.presets().size(), CustomNetOps.MAX_MANIFEST_PRESETS);
            out.writeInt(pc);
            for (int i = 0; i < pc; i++) {
                writePreset(out, msg.presets().get(i));
            }
        });
    }

    public static PaintManifestMsg decodePaintManifest(byte[] data) {
        return decodeWith(data, in -> {
            long ver = in.readLong();
            int hc = readCount(in, CustomNetOps.MAX_MANIFEST_HASHES, "PaintManifest activeHashes");
            Set<String> hashes = hc == 0 ? Set.of() : new LinkedHashSet<>(Math.min(hc, MAX_PREALLOC_MEDIUM));
            for (int i = 0; i < hc; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "manifestHash");
                if (AssetHash.isValidHex(h)) {
                    hashes.add(h);
                }
            }
            int pc = readCount(in, CustomNetOps.MAX_MANIFEST_PRESETS, "PaintManifest presets");
            List<PaintPresetEntry> presets = pc == 0 ? List.of() : new ArrayList<>(Math.min(pc, MAX_PREALLOC_SMALL));
            for (int i = 0; i < pc; i++) {
                presets.add(readPreset(in));
            }
            return new PaintManifestMsg(ver, hashes, presets);
        });
    }

    public static byte[] encodePaintManifestDelta(PaintManifestDeltaMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeLong(msg.manifestVersion());
            writeStringList(out, msg.addedHashes(), CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES);
            writeStringList(out, msg.removedHashes(), CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES);
            int pc = Math.min(msg.upsertedPresets().size(), CustomNetOps.MAX_DELTA_PRESETS);
            out.writeInt(pc);
            for (int i = 0; i < pc; i++) {
                writePreset(out, msg.upsertedPresets().get(i));
            }
            writeStringList(out, msg.removedPresetIds(), CustomNetOps.MAX_DELTA_PRESETS, UTF_SHORT_TEXT_BYTES);
        });
    }

    public static PaintManifestDeltaMsg decodePaintManifestDelta(byte[] data) {
        return decodeWith(data, in -> {
            long ver = in.readLong();
            List<String> added = readStringList(
                    in, CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "addedHashes");
            List<String> removed = readStringList(
                    in, CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "removedHashes");
            int pc = readCount(in, CustomNetOps.MAX_DELTA_PRESETS, "PaintManifestDelta upsertedPresets");
            List<PaintPresetEntry> upserted = pc == 0 ? List.of() : new ArrayList<>(Math.min(pc, MAX_PREALLOC_SMALL));
            for (int i = 0; i < pc; i++) {
                upserted.add(readPreset(in));
            }
            List<String> remIds = readStringList(
                    in, CustomNetOps.MAX_DELTA_PRESETS, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "removedPresetIds");
            return new PaintManifestDeltaMsg(ver, added, removed, upserted, remIds);
        });
    }

    public static byte[] encodePaintSyncAck(PaintSyncAckMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeLong(msg.manifestVersion());
            writeStringList(out, msg.missingHashes(), CustomNetOps.MAX_BATCH_REQUEST, UTF_HASH_BYTES);
        });
    }

    public static PaintSyncAckMsg decodePaintSyncAck(byte[] data) {
        return decodeWith(data, in -> {
            long ver = in.readLong();
            int count = readCount(in, CustomNetOps.MAX_BATCH_REQUEST, "PaintSyncAck missingHashes");
            List<String> list = count == 0 ? List.of() : new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "missingHash");
                if (AssetHash.isValidHex(h)) {
                    list.add(h);
                }
            }
            return new PaintSyncAckMsg(ver, list);
        });
    }

    public static byte[] encodePaintBatchRequest(PaintBatchRequestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeStringList(out, msg.hashes(), CustomNetOps.MAX_BATCH_REQUEST, UTF_HASH_BYTES));
    }

    public static PaintBatchRequestMsg decodePaintBatchRequest(byte[] data) {
        return decodeWith(data, in -> {
            int count = readCount(in, CustomNetOps.MAX_BATCH_REQUEST, "PaintBatchRequest hashes");
            List<String> list = count == 0 ? List.of() : new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "requestHash");
                if (AssetHash.isValidHex(h)) {
                    list.add(h);
                }
            }
            return new PaintBatchRequestMsg(list);
        });
    }

    public static byte[] encodePaintBatchData(PaintBatchDataMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeInlineBlobs(out, msg.blobs(), CustomNetOps.MAX_BATCH_REQUEST));
    }

    public static PaintBatchDataMsg decodePaintBatchData(byte[] data) {
        return decodeWith(data, in -> new PaintBatchDataMsg(readInlineBlobs(in, CustomNetOps.MAX_BATCH_REQUEST)));
    }

    public static byte[] encodePaintMissing(PaintMissingMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeBoolean(msg.requestRecovery());
            writeStringList(out, msg.missingHashes(), CustomNetOps.MAX_BATCH_REQUEST, UTF_HASH_BYTES);
        });
    }

    public static PaintMissingMsg decodePaintMissing(byte[] data) {
        return decodeWith(data, in -> {
            boolean requestRecovery = in.readBoolean();
            int count = readCount(in, CustomNetOps.MAX_BATCH_REQUEST, "PaintMissing hashes");
            List<String> list = count == 0 ? List.of() : new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "missingHash");
                if (AssetHash.isValidHex(h)) {
                    list.add(h);
                }
            }
            return new PaintMissingMsg(list, requestRecovery);
        });
    }

    public static byte[] encodePaintRestore(PaintRestoreMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidPaintBlobSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Paint restore PNG size out of bounds (1.." + CustomNetOps.MAX_PAINT_PNG_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_HASH_BYTES);
            writeBytes(out, bytes, CustomNetOps.MAX_PAINT_PNG_BYTES, "PaintRestore");
        });
    }

    public static PaintRestoreMsg decodePaintRestore(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "paintRestoreHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_PAINT_PNG_BYTES, "PaintRestore");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty PaintRestore payload");
            }
            return new PaintRestoreMsg(hash, png);
        });
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 2: FreeSticker (6 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodeStickerUpsert(StickerUpsertMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeSticker(out, msg.entry()));
    }

    public static StickerUpsertMsg decodeStickerUpsert(byte[] data) {
        return decodeWith(data, in -> new StickerUpsertMsg(readSticker(in)));
    }

    public static byte[] encodeStickerRemove(StickerRemoveMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            out.writeByte(msg.facing().ordinal());
        });
    }

    public static StickerRemoveMsg decodeStickerRemove(byte[] data) {
        return decodeWith(data, in -> new StickerRemoveMsg(readCell(in), readEnumUnchecked(in, Face.class, "Face")));
    }

    public static byte[] encodeStickerChunkSync(StickerChunkSyncMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.dimensionId(), UTF_SHORT_TEXT_BYTES);
            out.writeInt(msg.chunkX());
            out.writeInt(msg.chunkZ());
            out.writeLong(msg.revision());
            int count = msg.entries().size();
            out.writeInt(count);
            for (int i = 0; i < count; i++) {
                writeSticker(out, msg.entries().get(i));
            }
        });
    }

    public static StickerChunkSyncMsg decodeStickerChunkSync(byte[] data) {
        return decodeWith(data, in -> {
            String dim = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_DIMENSION_ID_LENGTH, "dimensionId");
            int cx = in.readInt();
            int cz = in.readInt();
            long revision = in.readLong();
            int count = in.readInt();
            if (count < 0) throw new IOException("Negative sticker chunk count: " + count);
            List<StickerEntry> entries = count == 0 ? List.of() : new ArrayList<>(Math.min(count, MAX_PREALLOC_SMALL));
            for (int i = 0; i < count; i++) {
                entries.add(readSticker(in));
            }
            return new StickerChunkSyncMsg(dim, cx, cz, revision, entries);
        });
    }

    public static byte[] encodeStickerImageUpload(StickerImageUploadMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Sticker image size out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> writeBytes(out, bytes, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageUpload"));
    }

    public static StickerImageUploadMsg decodeStickerImageUpload(byte[] data) {
        return decodeWith(data, in -> {
            byte[] png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageUpload");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty StickerImageUpload payload");
            }
            return new StickerImageUploadMsg(png);
        });
    }

    public static byte[] encodeStickerImageRequest(StickerImageRequestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.hash(), UTF_STICKER_HASH_BYTES));
    }

    public static StickerImageRequestMsg decodeStickerImageRequest(byte[] data) {
        return decodeWith(data, in -> new StickerImageRequestMsg(
                readUtf(in, UTF_STICKER_HASH_BYTES, CustomNetOps.MAX_STICKER_HASH_LENGTH, "stickerImageHash")));
    }

    public static byte[] encodeStickerImageSync(StickerImageSyncMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Sticker image size out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_STICKER_HASH_BYTES);
            writeBytes(out, bytes, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageSync");
        });
    }

    public static StickerImageSyncMsg decodeStickerImageSync(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_STICKER_HASH_BYTES, CustomNetOps.MAX_STICKER_HASH_LENGTH, "stickerImageHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageSync");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty StickerImageSync payload");
            }
            return new StickerImageSyncMsg(hash, png);
        });
    }

    public static byte[] encodeStickerImageMissing(StickerImageMissingMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.hash(), UTF_HASH_BYTES));
    }

    public static StickerImageMissingMsg decodeStickerImageMissing(byte[] data) {
        return decodeWith(data, in -> new StickerImageMissingMsg(
                readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "stickerMissingHash")));
    }

    public static byte[] encodeStickerImageRestore(StickerImageRestoreMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Sticker restore image size out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_HASH_BYTES);
            writeBytes(out, bytes, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageRestore");
        });
    }

    public static StickerImageRestoreMsg decodeStickerImageRestore(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "stickerRestoreHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageRestore");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty StickerImageRestore payload");
            }
            return new StickerImageRestoreMsg(hash, png);
        });
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 3: FreePlace (2 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodeFreePlacePlace(FreePlacePlaceMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.placePos());
            out.writeByte(msg.hand().ordinal());
            writeFreePlace(out, msg.config());
        });
    }

    public static FreePlacePlaceMsg decodeFreePlacePlace(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            HandSlot hand = HandSlot.fromOrdinal(in.readUnsignedByte());
            FreePlaceConfig cfg = readFreePlace(in);
            return new FreePlacePlaceMsg(pos, hand, cfg);
        });
    }

    public static byte[] encodeFreePlaceUpdate(FreePlaceUpdateMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writeFreePlace(out, msg.config());
        });
    }

    public static FreePlaceUpdateMsg decodeFreePlaceUpdate(byte[] data) {
        return decodeWith(data, in -> new FreePlaceUpdateMsg(readCell(in), readFreePlace(in)));
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 4: ModelWorkbench & Asset Chunks (4 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodeWorkbenchApply(WorkbenchApplyMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            SceneConfig cfg = msg.config() != null ? msg.config() : SceneConfig.EMPTY;
            writeWorkbench(out, cfg);
            // Keep the old save packet byte-for-byte when no extra placement settings are needed.
            // A complemented count also distinguishes an extended packet with zero roots.
            List<Node> roots = cfg.roots();
            boolean extended = msg.sourceOrientation() != null || roots.stream()
                    .anyMatch(r -> r.anchorTag().enabled() && r.anchorTag().orientation().flags() != 0);
            out.writeInt(extended ? ~roots.size() : roots.size());
            if (extended) {
                out.writeBoolean(msg.sourceOrientation() != null);
                if (msg.sourceOrientation() != null) writeOrientation(out, msg.sourceOrientation(), true);
            }
            for (Node r : roots) {
                AnchorTag tag = r.anchorTag();
                out.writeBoolean(tag.enabled());
                if (tag.enabled()) {
                    out.writeInt(tag.offsetX());
                    out.writeInt(tag.offsetY());
                    out.writeInt(tag.offsetZ());
                    writeOrientation(out, tag.orientation(), extended);
                }
            }
        });
    }

    public static WorkbenchApplyMsg decodeWorkbenchApply(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            SceneConfig cfg = readWorkbench(in);
            int count = in.readInt();
            boolean extended = count < 0;
            int tagCount = extended ? ~count : count;
            if (tagCount != cfg.roots().size() && (extended || tagCount != 0)) {
                throw new IllegalArgumentException("WorkbenchApply anchor count does not match roots");
            }
            AnchorOrientation source = extended && in.readBoolean() ? readOrientation(in, true) : null;
            List<Node> tagged = null;
            for (int i = 0; i < tagCount; i++) {
                if (!in.readBoolean()) continue;
                AnchorTag tag = new AnchorTag(true, in.readInt(), in.readInt(), in.readInt(), readOrientation(in, extended));
                if (tagged == null) tagged = new ArrayList<>(cfg.roots());
                tagged.set(i, tagged.get(i).withAnchorTag(tag));
            }
            return new WorkbenchApplyMsg(pos, tagged == null ? cfg : new SceneConfig(tagged, cfg.version()), source);
        });
    }

    private static void writeOrientation(DataOutput out, AnchorOrientation orientation, boolean extended) throws IOException {
        out.writeByte(orientation.facing().ordinal());
        out.writeBoolean(orientation.topHalf());
        if (extended) out.writeByte(orientation.flags());
    }

    private static AnchorOrientation readOrientation(DataInput in, boolean extended) throws IOException {
        int index = in.readUnsignedByte();
        Face[] faces = Face.values();
        Face facing = index < faces.length ? faces[index] : Face.NORTH;
        return AnchorOrientation.fromFlags(facing, in.readBoolean(), extended ? in.readUnsignedByte() : 0);
    }

    public static byte[] encodeAssetChunkUpload(AssetChunkUploadMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] chunk = msg.data();
        if (!CustomNetOps.isValidChunkHeader(msg.chunkIndex(), msg.totalChunks(), chunk.length)) {
            throw new IllegalArgumentException("Invalid AssetChunkUpload header: index=" + msg.chunkIndex()
                    + ", total=" + msg.totalChunks() + ", len=" + chunk.length);
        }
        return encodeWith(out -> {
            out.writeByte(msg.kind().ordinal());
            writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES);
            out.writeInt(msg.chunkIndex());
            out.writeInt(msg.totalChunks());
            writeBytes(out, chunk, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkUpload");
        });
    }

    public static AssetChunkUploadMsg decodeAssetChunkUpload(byte[] data) {
        return decodeWith(data, in -> {
            AssetKind kind = readEnumUnchecked(in, AssetKind.class, "AssetKind");
            String hash = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash");
            int idx = in.readInt();
            int total = in.readInt();
            if (total < 1 || total > CustomNetOps.MAX_CHUNKS || idx < 0 || idx >= total) {
                throw new IllegalArgumentException(
                        "AssetChunkUpload indices out of bounds: index=" + idx + ", total=" + total);
            }
            byte[] chunk = readBytes(in, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkUpload");
            if (chunk.length == 0) {
                throw new IllegalArgumentException("Empty AssetChunkUpload slice");
            }
            return new AssetChunkUploadMsg(kind, hash, idx, total, chunk);
        });
    }

    public static byte[] encodeAssetChunkDownload(AssetChunkDownloadMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] chunk = msg.data();
        if (!CustomNetOps.isValidChunkHeader(msg.chunkIndex(), msg.totalChunks(), chunk.length)) {
            throw new IllegalArgumentException("Invalid AssetChunkDownload header: index=" + msg.chunkIndex()
                    + ", total=" + msg.totalChunks() + ", len=" + chunk.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES);
            out.writeInt(msg.chunkIndex());
            out.writeInt(msg.totalChunks());
            writeBytes(out, chunk, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkDownload");
        });
    }

    public static AssetChunkDownloadMsg decodeAssetChunkDownload(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash");
            int idx = in.readInt();
            int total = in.readInt();
            if (total < 1 || total > CustomNetOps.MAX_CHUNKS || idx < 0 || idx >= total) {
                throw new IllegalArgumentException(
                        "AssetChunkDownload indices out of bounds: index=" + idx + ", total=" + total);
            }
            byte[] chunk = readBytes(in, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkDownload");
            if (chunk.length == 0) {
                throw new IllegalArgumentException("Empty AssetChunkDownload slice");
            }
            return new AssetChunkDownloadMsg(hash, idx, total, chunk);
        });
    }

    public static byte[] encodeAssetStored(CustomNetOps.AssetStoredMsg msg) {
        return encodeWith(out -> {
            out.writeByte(msg.kind().ordinal());
            writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES);
        });
    }

    public static CustomNetOps.AssetStoredMsg decodeAssetStored(byte[] data) {
        return decodeWith(data, in -> new CustomNetOps.AssetStoredMsg(
                readEnumUnchecked(in, AssetKind.class, "AssetKind"),
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash")));
    }

    public static byte[] encodeAssetRequest(AssetRequestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES));
    }

    public static AssetRequestMsg decodeAssetRequest(byte[] data) {
        return decodeWith(data, in -> new AssetRequestMsg(
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash")));
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 5: Moving-Carriage Custom Ops
    // -------------------------------------------------------------------------

    public static byte[] encodeCarriagePaintApply(CarriagePaintApplyMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            out.writeBoolean(msg.roof());
            if (msg.roof()) {
                writeRoof(out, msg.roofConfig());
            } else {
                writePanel(out, msg.panelConfig());
            }
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyMsg decodeCarriagePaintApply(byte[] data) {
        return decodeWith(data, in -> {
            UUID carriageId = readUuid(in);
            Cell cell = readCell(in);
            boolean roof = in.readBoolean();
            PanelConfig panel = roof ? null : readPanel(in);
            RoofConfig roofCfg = roof ? readRoof(in) : null;
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new CarriagePaintApplyMsg(carriageId, cell, roof, panel, roofCfg, blobs);
        });
    }

    public static byte[] encodeCarriagePaintApplyPanel(CarriagePaintApplyPanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writePanel(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyPanelMsg decodeCarriagePaintApplyPanel(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintApplyPanelMsg(
                readUuid(in), readCell(in), readPanel(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintApplyRoof(CarriagePaintApplyRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeRoof(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyRoofMsg decodeCarriagePaintApplyRoof(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintApplyRoofMsg(
                readUuid(in), readCell(in), readRoof(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintSyncPanel(CarriagePaintSyncPanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writePanel(out, msg.config());
        });
    }

    public static CarriagePaintSyncPanelMsg decodeCarriagePaintSyncPanel(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintSyncPanelMsg(readUuid(in), readCell(in), readPanel(in)));
    }

    public static byte[] encodeCarriagePaintSyncRoof(CarriagePaintSyncRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeRoof(out, msg.config());
        });
    }

    public static CarriagePaintSyncRoofMsg decodeCarriagePaintSyncRoof(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintSyncRoofMsg(readUuid(in), readCell(in), readRoof(in)));
    }

    public static byte[] encodePaintApplyOmni(PaintApplyOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writeOmni(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintApplyOmniMsg decodePaintApplyOmni(byte[] data) {
        return decodeWith(data, in -> new PaintApplyOmniMsg(
                readCell(in), readOmni(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodePaintPresetSaveOmni(PaintPresetSaveOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES);
            writeUtf(out, msg.presetName(), UTF_SHORT_TEXT_BYTES);
            writeOmni(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintPresetSaveOmniMsg decodePaintPresetSaveOmni(byte[] data) {
        return decodeWith(data, in -> new PaintPresetSaveOmniMsg(
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId"),
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName"),
                readOmni(in),
                readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintApplyOmni(CarriagePaintApplyOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeOmni(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyOmniMsg decodeCarriagePaintApplyOmni(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintApplyOmniMsg(
                readUuid(in), readCell(in), readOmni(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintSyncOmni(CarriagePaintSyncOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeOmni(out, msg.config());
        });
    }

    public static CarriagePaintSyncOmniMsg decodeCarriagePaintSyncOmni(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintSyncOmniMsg(readUuid(in), readCell(in), readOmni(in)));
    }

    public static byte[] encodeCarriageStickerUpsert(CarriageStickerUpsertMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] png = msg.optionalDecalPng();
        if (png != null && !CustomNetOps.isValidStickerWireSize(png.length)) {
            throw new IllegalArgumentException(
                    "Carriage sticker decal PNG out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + png.length);
        }
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeSticker(out, msg.entry());
            if (png != null && png.length > 0) {
                out.writeBoolean(true);
                writeBytes(out, png, CustomNetOps.MAX_STICKER_WIRE_BYTES, "CarriageStickerDecalPng");
            } else {
                out.writeBoolean(false);
            }
        });
    }

    public static CarriageStickerUpsertMsg decodeCarriageStickerUpsert(byte[] data) {
        return decodeWith(data, in -> {
            UUID carriageId = readUuid(in);
            StickerEntry entry = readSticker(in);
            boolean hasPng = in.readBoolean();
            byte[] png = null;
            if (hasPng) {
                png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "CarriageStickerDecalPng");
                if (png.length == 0) {
                    throw new IllegalArgumentException("Empty CarriageStickerUpsert decal PNG");
                }
            }
            return new CarriageStickerUpsertMsg(carriageId, entry, png);
        });
    }

    public static byte[] encodeCarriageStickerRemove(CarriageStickerRemoveMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            out.writeByte(msg.facing().ordinal());
        });
    }

    public static CarriageStickerRemoveMsg decodeCarriageStickerRemove(byte[] data) {
        return decodeWith(data, in -> new CarriageStickerRemoveMsg(
                readUuid(in), readCell(in), readEnumUnchecked(in, Face.class, "Face")));
    }

    public static byte[] encodeCarriageWorkbenchApply(CarriageWorkbenchApplyMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeWorkbench(out, msg.config());
        });
    }

    public static CarriageWorkbenchApplyMsg decodeCarriageWorkbenchApply(byte[] data) {
        return decodeWith(data, in -> new CarriageWorkbenchApplyMsg(readUuid(in), readCell(in), readWorkbench(in)));
    }

    /** Header-only validation avoids decoding image or scene data until the caller is authorized. */
    private static StickerHeader readStickerHeader(DataInput in) throws IOException {
        expectVersion(in);
        int tag = in.readUnsignedByte();
        if (tag != AttachmentPayload.TAG_STICKER && tag != AttachmentPayload.TAG_WINDOW_MOTION
                && tag != AttachmentPayload.TAG_LINKED_WINDOW) {
            throw new IOException("Expected a sticker tool payload");
        }
        UUID id = readUuid(in);
        StickerAttachmentPayload.Kind kind =
                readEnumUnchecked(in, StickerAttachmentPayload.Kind.class, "StickerAttachmentPayload.Kind");
        Face faceDir = readEnumUnchecked(in, Face.class, "Face");
        Cell anchorCell = readCell(in);
        StickerMode mode = kind == StickerAttachmentPayload.Kind.DECAL ? StickerMode.DECAL : StickerMode.WINDOW;
        return new StickerHeader(id, anchorCell, faceDir, mode);
    }

    // -------------------------------------------------------------------------
    // Shared inline-blob, list, enum, and bounded primitive I/O helpers
    // -------------------------------------------------------------------------

    public static void writeInlineBlobs(DataOutput out, Map<String, byte[]> blobs, int maxBlobs) throws IOException {
        Objects.requireNonNull(out, "out");
        int cap = Math.max(0, Math.min(maxBlobs, CustomNetOps.MAX_INLINE_BLOBS));
        if (blobs == null || blobs.isEmpty() || cap == 0) {
            out.writeInt(0);
            return;
        }
        int count = Math.min(blobs.size(), cap);
        out.writeInt(count);
        int written = 0;
        for (Map.Entry<String, byte[]> e : blobs.entrySet()) {
            if (written >= count) break;
            String hash = e.getKey() == null ? "" : e.getKey();
            if (hash.length() > CustomNetOps.MAX_SHA256_HEX_LENGTH) {
                throw new IllegalArgumentException(
                        "Inline paint blob hash exceeds max length " + CustomNetOps.MAX_SHA256_HEX_LENGTH + ": " + hash.length());
            }
            byte[] png = e.getValue() == null ? new byte[0] : e.getValue();
            if (png.length > CustomNetOps.MAX_PAINT_PNG_BYTES) {
                throw new IllegalArgumentException(
                        "Inline paint blob exceeds MAX_PNG_BYTES (" + CustomNetOps.MAX_PAINT_PNG_BYTES + "): " + png.length);
            }
            writeUtf(out, hash, UTF_HASH_BYTES);
            writeBytes(out, png, CustomNetOps.MAX_PAINT_PNG_BYTES, "inlinePaintBlob");
            written++;
        }
    }

    public static Map<String, byte[]> readInlineBlobs(DataInput in, int maxBlobs) throws IOException {
        Objects.requireNonNull(in, "in");
        int cap = Math.max(0, Math.min(maxBlobs, CustomNetOps.MAX_INLINE_BLOBS));
        int count = readCount(in, cap, "inlineBlobs");
        if (count == 0) {
            return Map.of();
        }
        Map<String, byte[]> out = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String hash = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "inlineBlobHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_PAINT_PNG_BYTES, "inlinePaintBlob");
            if (AssetHash.isValidHex(hash) && png.length > 0) {
                out.put(hash, png);
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    private static void writeStringList(DataOutput out, List<String> list, int maxCount, int maxUtfBytes)
            throws IOException {
        if (list == null || list.isEmpty()) {
            out.writeInt(0);
            return;
        }
        int n = Math.min(list.size(), maxCount);
        out.writeInt(n);
        for (int i = 0; i < n; i++) {
            writeUtf(out, list.get(i), maxUtfBytes);
        }
    }

    private static List<String> readStringList(
            DataInput in, int maxCount, int maxUtfBytes, int maxChars, String label) throws IOException {
        int count = readCount(in, maxCount, label);
        if (count == 0) {
            return List.of();
        }
        List<String> out = new ArrayList<>(Math.min(count, MAX_PREALLOC_MEDIUM));
        for (int i = 0; i < count; i++) {
            out.add(readUtf(in, maxUtfBytes, maxChars, label));
        }
        return List.copyOf(out);
    }

    private static void writeCell(DataOutput out, Cell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    private static Cell readCell(DataInput in) throws IOException {
        return new Cell(in.readInt(), in.readInt(), in.readInt());
    }

    private static void expectVersion(DataInput in) throws IOException {
        byte ver = in.readByte();
        if (ver != VERSION_BINARY) {
            throw new IllegalArgumentException(
                    "Unsupported CustomBinaryCodec version (expected " + VERSION_BINARY + "): " + ver);
        }
    }

    private static String clampChars(String s, int maxChars) {
        if (s == null) return "";
        return s.length() > maxChars ? s.substring(0, maxChars) : s;
    }

    private static void writeUtf(DataOutput out, String s, int maxUtfBytes) throws IOException {
        String safe = s == null ? "" : s;
        byte[] bytes = safe.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxUtfBytes) {
            throw new IllegalArgumentException("UTF-8 string exceeds max byte length " + maxUtfBytes + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        if (bytes.length > 0) {
            out.write(bytes);
        }
    }

    private static String readUtf(DataInput in, int maxUtfBytes) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxUtfBytes) {
            throw new IllegalArgumentException("UTF-8 string byte length out of bounds (max=" + maxUtfBytes + "): " + len);
        }
        if (len == 0) {
            return "";
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String readUtf(DataInput in, int maxUtfBytes, int maxChars, String label) throws IOException {
        String s = readUtf(in, maxUtfBytes);
        if (s.length() > maxChars) {
            throw new IllegalArgumentException(label + " length exceeds max chars " + maxChars + ": " + s.length());
        }
        return s;
    }

    private static void writeBytes(DataOutput out, byte[] data, int maxBytes, String label) throws IOException {
        int len = data == null ? 0 : data.length;
        if (len > maxBytes) {
            throw new IllegalArgumentException(label + " byte length exceeds max " + maxBytes + ": " + len);
        }
        out.writeInt(len);
        if (len > 0) {
            out.write(data);
        }
    }

    private static byte[] readBytes(DataInput in, int maxBytes, String label) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes) {
            throw new IllegalArgumentException(label + " byte length out of bounds (max=" + maxBytes + "): " + len);
        }
        if (len == 0) {
            return new byte[0];
        }
        if (len <= STREAM_READ_CHUNK_BYTES) {
            byte[] buf = new byte[len];
            in.readFully(buf);
            return buf;
        }
        // Guard against forged multi-MiB lengths on short streams by reading in 64 KiB chunks.
        ByteArrayOutputStream baos = new ByteArrayOutputStream(STREAM_READ_CHUNK_BYTES);
        byte[] chunk = new byte[STREAM_READ_CHUNK_BYTES];
        int remaining = len;
        while (remaining > 0) {
            int step = Math.min(remaining, chunk.length);
            in.readFully(chunk, 0, step);
            baos.write(chunk, 0, step);
            remaining -= step;
        }
        return baos.toByteArray();
    }

    private static int readCount(DataInput in, int max, String label) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(label + " count out of bounds (max=" + max + "): " + count);
        }
        return count;
    }

    // -------------------------------------------------------------------------
    // Byte-array framing harness (enforces non-empty + zero trailing bytes)
    // -------------------------------------------------------------------------

    @FunctionalInterface
    private interface StreamWriter {
        void write(DataOutput out) throws IOException;
    }

    @FunctionalInterface
    private interface StreamReader<T> {
        T read(DataInput in) throws IOException;
    }

    private static void requireNonEmpty(byte[] data, String label) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Empty binary " + label);
        }
    }

    private static byte[] encodeWith(StreamWriter writer) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writer.write(out);
            out.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to encode binary payload: " + e.getMessage(), e);
        }
    }

    private static <T> T decodeWith(byte[] data, StreamReader<T> reader) {
        requireNonEmpty(data, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            T result = reader.read(in);
            if (in.read() != -1) {
                throw new IllegalArgumentException("Trailing bytes in binary payload");
            }
            return result;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed or truncated binary payload: " + e.getMessage(), e);
        }
    }
}
