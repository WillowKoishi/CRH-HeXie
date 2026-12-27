package willow.train.hexie.consist.sync;

import static willow.train.hexie.base.network.PacketIO.readString;
import static willow.train.hexie.base.network.PacketIO.writeString;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Lossless pure-Java binary codec ({@link #FORMAT_V2} and palette-compressed {@link #FORMAT_V3}) for
 * carriage cell maps, single {@link BlockStateData} records, and cell-anchored {@link AttachmentData} entries.
 *
 * <p>Delegates all typed {@link CellPayload} and {@link AttachmentPayload} serialization exclusively to
 * {@link CellPayloadBinaryCodec} with strict pre-allocation bounds so malformed wire or disk payloads
 * fail cleanly without OOM.
 */
public final class BodyCells {
    /** Binary envelope magic ({@code "HXBC"}) distinguishing typed cell payloads from legacy buffers. */
    public static final int MAGIC = 0x48584243;
    /** Binary envelope magic ({@code "HXBA"}) for standalone anchored attachment collections. */
    public static final int MAGIC_ATTACHMENTS = 0x48584241;
    /** Legacy v2 binary format version encoding strong-typed {@link CellPayload} per cell without palette. */
    public static final int FORMAT_V2 = 2;
    /** Palette-compressed v3 binary format version deduplicating repeated {@link BlockStateData} entries. */
    public static final int FORMAT_V3 = 3;

    private static final int INITIAL_MAP_CAP = 256;
    private static final int INITIAL_PROP_CAP = 16;
    /** Immutable pairing of a carriage-local anchor cell and its strong-typed {@link AttachmentData}. */
    public record AnchoredAttachment(Cell anchorCell, AttachmentData attachment) {
        public AnchoredAttachment {
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(attachment, "attachment");
        }
    }

    private BodyCells() {}

    // -------------------------------------------------------------------------
    // Envelope byte[] codecs (MAGIC + FORMAT_V3 / FORMAT_V2 + EOF check)
    // -------------------------------------------------------------------------

    /** Encodes a carriage cell map into a palette-compressed {@link #FORMAT_V3} binary envelope. */
    public static byte[] encode(Map<Cell, BlockStateData> cells) {
        Objects.requireNonNull(cells, "cells");
        var bytes = new ByteArrayOutputStream(Math.min(cells.size(), INITIAL_MAP_CAP) * 16 + 64);
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_V3);
            writeCellsPalette(out, cells);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /**
     * Decodes a {@link #FORMAT_V2} or palette-compressed {@link #FORMAT_V3} carriage cell envelope,
     * rejecting malformed headers, out-of-bounds palette indices, or trailing bytes.
     */
    public static Map<Cell, BlockStateData> decode(byte[] payload) {
        if (payload == null) {
            throw new IllegalArgumentException("Invalid carriage cells: null payload");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid BodyCells magic: 0x" + Integer.toHexString(magic));
            }
            int version = in.readInt();
            Map<Cell, BlockStateData> cells = switch (version) {
                case FORMAT_V2 -> readCells(in);
                case FORMAT_V3 -> readCellsPalette(in);
                default -> throw new IOException("Unsupported BodyCells format version: " + version);
            };
            if (in.read() != -1) {
                throw new IOException("Trailing cell data");
            }
            return cells;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid carriage cells", e);
        }
    }

    /** Encodes anchored carriage attachments into a self-describing {@link #FORMAT_V2} binary envelope. */
    public static byte[] encodeAttachments(Collection<AnchoredAttachment> attachments) {
        Objects.requireNonNull(attachments, "attachments");
        var bytes = new ByteArrayOutputStream(Math.min(attachments.size(), INITIAL_MAP_CAP) * 48 + 16);
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC_ATTACHMENTS);
            out.writeInt(FORMAT_V2);
            writeAnchoredAttachments(out, attachments);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Decodes a {@link #FORMAT_V2} anchored attachment envelope, rejecting malformed headers, bounds, or trailing bytes. */
    public static List<AnchoredAttachment> decodeAttachments(byte[] payload) {
        if (payload == null) {
            throw new IllegalArgumentException("Invalid carriage attachments: null payload");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int magic = in.readInt();
            if (magic != MAGIC_ATTACHMENTS) {
                throw new IOException("Invalid BodyCells attachment magic: 0x" + Integer.toHexString(magic));
            }
            int version = in.readInt();
            if (version != FORMAT_V2) {
                throw new IOException("Unsupported BodyCells attachment format version: " + version);
            }
            List<AnchoredAttachment> attachments = readAnchoredAttachments(in);
            if (in.read() != -1) {
                throw new IOException("Trailing attachment data");
            }
            return attachments;
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid carriage attachments", e);
        }
    }

    // -------------------------------------------------------------------------
    // Stream-level typed BlockStateData & cell-map codecs (for protocol/save codecs)
    // -------------------------------------------------------------------------

    /** Writes a single strong-typed {@link BlockStateData} (with optional {@link CellPayload}) to {@code out}. */
    public static void writeBlockState(DataOutput out, BlockStateData state) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(state, "state");
        writeString(out, state.blockId().namespace());
        writeString(out, state.blockId().path());
        Map<String, String> properties = state.properties();
        out.writeInt(properties.size());
        for (Map.Entry<String, String> property : properties.entrySet()) {
            writeString(out, property.getKey());
            writeString(out, property.getValue());
        }
        CellPayloadBinaryCodec.writeOptional(out, state.payload());
    }

    /** Reads a single strong-typed {@link BlockStateData} (with optional {@link CellPayload}) from {@code in}. */
    public static BlockStateData readBlockState(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        BlockId id = readBlockId(in);
        int propCount = readCount(in, "property count");
        Map<String, String> properties = propCount == 0
                ? Map.of()
                : new LinkedHashMap<>(Math.min(propCount, INITIAL_PROP_CAP));
        for (int j = 0; j < propCount; j++) {
            String key = readString(in);
            String value = readString(in);
            properties.put(key, value);
        }
        Optional<CellPayload> payload = CellPayloadBinaryCodec.readOptional(in);
        return new BlockStateData(id, properties, payload);
    }

    /** Writes a cell map into an already-versioned binary stream. */
    public static void writeCells(DataOutput out, Map<Cell, BlockStateData> cells) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(cells, "cells");
        out.writeInt(cells.size());
        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = Objects.requireNonNull(entry.getKey(), "cell");
            BlockStateData state = Objects.requireNonNull(entry.getValue(), "state");
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
            writeBlockState(out, state);
        }
    }

    /** Reads a cell map from an already-versioned binary stream. */
    public static Map<Cell, BlockStateData> readCells(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int count = readCount(in, "cell count");
        if (count == 0) {
            return Map.of();
        }
        Map<Cell, BlockStateData> cells = new LinkedHashMap<>(Math.min(count, INITIAL_MAP_CAP));
        for (int i = 0; i < count; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            BlockStateData state = readBlockState(in);
            cells.put(cell, state);
        }
        return Collections.unmodifiableMap(cells);
    }

    /** Writes a palette-compressed ({@link #FORMAT_V3}) cell map into an already-versioned stream. */
    public static void writeCellsPalette(DataOutput out, Map<Cell, BlockStateData> cells) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(cells, "cells");
        Map<BlockStateData, Integer> paletteIndex = new LinkedHashMap<>();
        List<BlockStateData> palette = new ArrayList<>();
        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "cell");
            BlockStateData state = Objects.requireNonNull(entry.getValue(), "state");
            if (!paletteIndex.containsKey(state)) {
                paletteIndex.put(state, palette.size());
                palette.add(state);
            }
        }
        out.writeInt(palette.size());
        for (BlockStateData state : palette) {
            writeBlockState(out, state);
        }
        out.writeInt(cells.size());
        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = entry.getKey();
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
            writeVarInt(out, paletteIndex.get(entry.getValue()));
        }
    }

    /** Reads a palette-compressed ({@link #FORMAT_V3}) cell map from an already-versioned stream. */
    public static Map<Cell, BlockStateData> readCellsPalette(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int paletteSize = readCount(in, "palette size");
        List<BlockStateData> palette = new ArrayList<>(Math.min(paletteSize, INITIAL_MAP_CAP));
        for (int i = 0; i < paletteSize; i++) {
            palette.add(readBlockState(in));
        }
        int count = readCount(in, "cell count");
        if (count == 0) {
            return Map.of();
        }
        if (paletteSize == 0) {
            throw new IOException("Non-empty cell map with empty palette");
        }
        Map<Cell, BlockStateData> cells = new LinkedHashMap<>(Math.min(count, INITIAL_MAP_CAP));
        for (int i = 0; i < count; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            int idx = readVarInt(in);
            if (idx < 0 || idx >= paletteSize) {
                throw new IOException("Palette index out of bounds: " + idx + " (paletteSize=" + paletteSize + ")");
            }
            cells.put(cell, palette.get(idx));
        }
        return Collections.unmodifiableMap(cells);
    }

    // -------------------------------------------------------------------------
    // Stream-level typed AttachmentData codecs (for protocol/save codecs)
    // -------------------------------------------------------------------------

    /** Writes a single strong-typed {@link AttachmentData} (via {@link CellPayloadBinaryCodec#writeAttachment}). */
    public static void writeAttachment(DataOutput out, AttachmentData attachment) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(attachment, "attachment");
        out.writeLong(attachment.attachmentId().getMostSignificantBits());
        out.writeLong(attachment.attachmentId().getLeastSignificantBits());
        writeString(out, attachment.kind().namespace());
        writeString(out, attachment.kind().path());
        CellPayloadBinaryCodec.writeAttachment(out, attachment.payload());
    }

    /** Reads a single strong-typed {@link AttachmentData} (via {@link CellPayloadBinaryCodec#readAttachment}). */
    public static AttachmentData readAttachment(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        UUID attachmentId = new UUID(in.readLong(), in.readLong());
        BlockId kind = readBlockId(in);
        AttachmentPayload payload = CellPayloadBinaryCodec.readAttachment(in);
        return new AttachmentData(attachmentId, kind, payload);
    }

    /** Writes a collection of cell-anchored {@link AttachmentData} entries into a binary stream. */
    public static void writeAnchoredAttachments(DataOutput out, Collection<AnchoredAttachment> attachments)
            throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(attachments, "attachments");
        out.writeInt(attachments.size());
        for (AnchoredAttachment entry : attachments) {
            Objects.requireNonNull(entry, "entry");
            Cell cell = entry.anchorCell();
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
            writeAttachment(out, entry.attachment());
        }
    }

    /** Reads a list of cell-anchored {@link AttachmentData} entries from a binary stream. */
    public static List<AnchoredAttachment> readAnchoredAttachments(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int count = readCount(in, "attachment count");
        if (count == 0) {
            return List.of();
        }
        List<AnchoredAttachment> list = new ArrayList<>(Math.min(count, INITIAL_MAP_CAP));
        for (int i = 0; i < count; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            AttachmentData attachment = readAttachment(in);
            list.add(new AnchoredAttachment(cell, attachment));
        }
        return List.copyOf(list);
    }

    // -------------------------------------------------------------------------
    // Internal bounded I/O helpers
    // -------------------------------------------------------------------------

    private static BlockId readBlockId(DataInput in) throws IOException {
        String namespace = readString(in);
        String path = readString(in);
        try {
            return new BlockId(namespace, path);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid BlockId: " + e.getMessage(), e);
        }
    }

    // DataInput may be streamed. Grow collections only as entries arrive, with a small initial capacity.
    private static int readCount(DataInput in, String label) throws IOException {
        int count = in.readInt();
        if (count < 0) {
            throw new IOException("Invalid " + label + ": " + count);
        }
        return count;
    }

    private static void writeVarInt(DataOutput out, int value) throws IOException {
        if (value < 0) {
            throw new IOException("Negative VarInt value: " + value);
        }
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    private static int readVarInt(DataInput in) throws IOException {
        int value = 0;
        int shift = 0;
        for (int i = 0; i < 5; i++) {
            int b = in.readUnsignedByte();
            if (i == 4 && (b & 0xF8) != 0) {
                throw new IOException("VarInt exceeds 31-bit non-negative range");
            }
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
        throw new IOException("VarInt too long");
    }
}
