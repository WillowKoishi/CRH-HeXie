package willow.train.hexie.consist.sync;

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

    public static final int MAX_CELLS = 65_536;
    public static final int MAX_PROPERTIES_PER_CELL = 256;
    public static final int MAX_ATTACHMENTS = 65_536;
    public static final int MAX_ID_BYTES = 512;
    public static final int MAX_PROPERTY_STRING_BYTES = 1_024;

    private static final int INITIAL_MAP_CAP = 256;
    private static final int INITIAL_PROP_CAP = 16;
    private static final BlockStateLimits BODY_LIMITS = new BlockStateLimits(MAX_ID_BYTES, MAX_PROPERTY_STRING_BYTES);

    /** The patch and full-body layouts are identical, but old peers enforce different UTF-8 limits. */
    record BlockStateLimits(int idBytes, int propertyBytes) {
        boolean fits(BlockStateData state) {
            if (!fitsUtf(state.blockId().namespace(), idBytes) || !fitsUtf(state.blockId().path(), idBytes)
                    || state.properties().size() > MAX_PROPERTIES_PER_CELL) return false;
            for (var entry : state.properties().entrySet()) {
                if (!fitsUtf(entry.getKey(), propertyBytes) || !fitsUtf(entry.getValue(), propertyBytes)) return false;
            }
            return true;
        }

        private static boolean fitsUtf(String value, int limit) {
            // Each UTF-16 code unit takes at most three UTF-8 bytes. Ordinary properties need no encoding here.
            return value.length() <= limit / 3
                    || (value.length() <= limit && value.getBytes(StandardCharsets.UTF_8).length <= limit);
        }
    }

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
        if (cells.size() > MAX_CELLS) {
            throw new IllegalArgumentException("Cell count exceeds maximum " + MAX_CELLS + ": " + cells.size());
        }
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
        if (attachments.size() > MAX_ATTACHMENTS) {
            throw new IllegalArgumentException(
                    "Attachment count exceeds maximum " + MAX_ATTACHMENTS + ": " + attachments.size());
        }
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
        writeBlockState(out, state, BODY_LIMITS);
    }

    static void writeBlockState(DataOutput out, BlockStateData state, BlockStateLimits limits) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(state, "state");
        writeUtf(out, state.blockId().namespace(), limits.idBytes());
        writeUtf(out, state.blockId().path(), limits.idBytes());
        Map<String, String> properties = state.properties();
        if (properties.size() > MAX_PROPERTIES_PER_CELL) {
            throw new IOException(
                    "Property count exceeds max " + MAX_PROPERTIES_PER_CELL + ": " + properties.size());
        }
        out.writeInt(properties.size());
        for (Map.Entry<String, String> property : properties.entrySet()) {
            writeUtf(out, property.getKey(), limits.propertyBytes());
            writeUtf(out, property.getValue(), limits.propertyBytes());
        }
        CellPayloadBinaryCodec.writeOptional(out, state.payload());
    }

    /** Reads a single strong-typed {@link BlockStateData} (with optional {@link CellPayload}) from {@code in}. */
    public static BlockStateData readBlockState(DataInput in) throws IOException {
        return readBlockState(in, BODY_LIMITS);
    }

    static BlockStateData readBlockState(DataInput in, BlockStateLimits limits) throws IOException {
        Objects.requireNonNull(in, "in");
        BlockId id = readBlockId(in, limits.idBytes());
        int propCount = readBoundedCount(in, MAX_PROPERTIES_PER_CELL, "property count");
        Map<String, String> properties = propCount == 0
                ? Map.of()
                : new LinkedHashMap<>(Math.min(propCount, INITIAL_PROP_CAP));
        for (int j = 0; j < propCount; j++) {
            String key = readUtf(in, limits.propertyBytes());
            String value = readUtf(in, limits.propertyBytes());
            properties.put(key, value);
        }
        Optional<CellPayload> payload = CellPayloadBinaryCodec.readOptional(in);
        return new BlockStateData(id, properties, payload);
    }

    /** Writes a bounded cell map into an already-versioned binary stream. */
    public static void writeCells(DataOutput out, Map<Cell, BlockStateData> cells) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(cells, "cells");
        if (cells.size() > MAX_CELLS) {
            throw new IOException("Cell count exceeds max " + MAX_CELLS + ": " + cells.size());
        }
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

    /** Reads a bounded cell map from an already-versioned binary stream. */
    public static Map<Cell, BlockStateData> readCells(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int count = readBoundedCount(in, MAX_CELLS, "cell count");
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

    /** Writes a bounded palette-compressed ({@link #FORMAT_V3}) cell map into an already-versioned stream. */
    public static void writeCellsPalette(DataOutput out, Map<Cell, BlockStateData> cells) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(cells, "cells");
        if (cells.size() > MAX_CELLS) {
            throw new IOException("Cell count exceeds max " + MAX_CELLS + ": " + cells.size());
        }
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

    /** Reads a bounded palette-compressed ({@link #FORMAT_V3}) cell map from an already-versioned stream. */
    public static Map<Cell, BlockStateData> readCellsPalette(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int paletteSize = readBoundedCount(in, MAX_CELLS, "palette size");
        List<BlockStateData> palette = new ArrayList<>(Math.min(paletteSize, INITIAL_MAP_CAP));
        for (int i = 0; i < paletteSize; i++) {
            palette.add(readBlockState(in));
        }
        int count = readBoundedCount(in, MAX_CELLS, "cell count");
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
        writeUtf(out, attachment.kind().namespace(), MAX_ID_BYTES);
        writeUtf(out, attachment.kind().path(), MAX_ID_BYTES);
        CellPayloadBinaryCodec.writeAttachment(out, attachment.payload());
    }

    /** Reads a single strong-typed {@link AttachmentData} (via {@link CellPayloadBinaryCodec#readAttachment}). */
    public static AttachmentData readAttachment(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        UUID attachmentId = new UUID(in.readLong(), in.readLong());
        BlockId kind = readBlockId(in, MAX_ID_BYTES);
        AttachmentPayload payload = CellPayloadBinaryCodec.readAttachment(in);
        return new AttachmentData(attachmentId, kind, payload);
    }

    /** Writes a bounded collection of cell-anchored {@link AttachmentData} entries into a binary stream. */
    public static void writeAnchoredAttachments(DataOutput out, Collection<AnchoredAttachment> attachments)
            throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(attachments, "attachments");
        if (attachments.size() > MAX_ATTACHMENTS) {
            throw new IOException("Attachment count exceeds max " + MAX_ATTACHMENTS + ": " + attachments.size());
        }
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

    /** Reads a bounded list of cell-anchored {@link AttachmentData} entries from a binary stream. */
    public static List<AnchoredAttachment> readAnchoredAttachments(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int count = readBoundedCount(in, MAX_ATTACHMENTS, "attachment count");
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

    private static BlockId readBlockId(DataInput in, int maxBytes) throws IOException {
        String namespace = readUtf(in, maxBytes);
        String path = readUtf(in, maxBytes);
        try {
            return new BlockId(namespace, path);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid BlockId: " + e.getMessage(), e);
        }
    }

    private static void writeUtf(DataOutput out, String text, int maxBytes) throws IOException {
        String safe = Objects.requireNonNull(text, "text");
        byte[] bytes = safe.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new IOException("UTF-8 string exceeds max length " + maxBytes + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        if (bytes.length > 0) {
            out.write(bytes);
        }
    }

    private static String readUtf(DataInput in, int maxBytes) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > maxBytes) {
            throw new IOException("UTF-8 string length out of bounds (max=" + maxBytes + "): " + size);
        }
        if (size == 0) {
            return "";
        }
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int readBoundedCount(DataInput in, int max, String label) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IOException("Invalid " + label + " (max=" + max + "): " + count);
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
