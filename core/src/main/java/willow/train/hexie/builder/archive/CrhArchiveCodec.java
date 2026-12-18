package willow.train.hexie.builder.archive;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.OpaqueAttachmentPayload;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.ConsistStateCodec;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Pure-Java binary container codec for self-contained {@code .crh} v3.1 archives (single carriage &amp; full consist).
 *
 * <h3>Wire Container Layout</h3>
 * {@code "CRH3" (4B) + formatVersion (1B=3) + flags (1B) + payloadLen (4B) + payload + [CRC32 (4B)]}.
 * <ul>
 *   <li>{@link #FLAG_GZIP} ({@code 0x01}): payload is GZIP-compressed (bounded gunzip &le; 32 MiB).</li>
 *   <li>{@link #FLAG_CRC32} ({@code 0x02}): 4-byte big-endian CRC32 trailer covers all preceding bytes.</li>
 *   <li>{@link #FLAG_TYPED_V31} ({@code 0x04}): v3.1 strong-typed binary body encoding per-carriage
 *       {@code floorHeight}, Z0 {@link CellPayload} records via {@link CellPayloadBinaryCodec}, and
 *       strong-typed API-4 {@link ArchiveParticipant.SectionData} (blocks, typed {@link AttachmentPayload}s,
 *       and referenced {@link AssetHash}es) with zero raw string BE payloads for known HeXie blocks.</li>
 * </ul>
 *
 * <p>Legacy v3.0 archives (where {@link #FLAG_TYPED_V31} is unset) remain readable: each carriage
 * defaults its {@code floorHeight} to the archive header {@code floorHeight}, legacy UTF-8 block-entity
 * blobs wrap into {@link OpaqueNbtFallback} tagged with {@link #LEGACY_V30_BE_MARKER}, and legacy
 * participant section blobs wrap into {@link OpaqueAttachmentPayload} anchored at {@code (0, 0, 0)}.
 *
 * <p>Enforces crash-safe pre-allocation bounds against remaining stream bytes, cumulative count/size
 * caps, SHA-256 verification on every embedded asset, CRC32 verification, and strict trailing-byte rejection.
 */
public final class CrhArchiveCodec {
    public static final String FILE_EXTENSION = ".crh";
    private static final byte[] MAGIC = {'C', 'R', 'H', '3'};
    public static final int FORMAT_VERSION = 3;
    public static final int MINOR_VERSION = 1;

    public static final int FLAG_GZIP = 0x01;
    public static final int FLAG_CRC32 = 0x02;
    public static final int FLAG_TYPED_V31 = 0x04;
    /** Picked-up consists carry exact endpoint geometry and the indices of each connected pair. */
    public static final int FLAG_EXACT_COUPLERS = 0x08;
    /** Optional name following the two credits. Unnamed archives keep the old layout. */
    public static final int FLAG_TRAIN_NAME = 0x10;
    private static final int KNOWN_FLAGS_MASK = FLAG_GZIP | FLAG_CRC32 | FLAG_TYPED_V31 | FLAG_EXACT_COUPLERS
            | FLAG_TRAIN_NAME;

    /** Marker {@link OpaqueNbtFallback#blockEntityTypeId()} identifying legacy v3.0 UTF-8 block-entity bytes. */
    public static final String LEGACY_V30_BE_MARKER = "hexie:legacy_v3_be";
    /** Attachment kind used when wrapping opaque legacy v3.0 participant section blobs. */
    public static final BlockId LEGACY_V30_SECTION_KIND = BlockId.hexie("legacy_v3_section");

    public static final int MAX_ARCHIVE_BYTES = AssetKind.CRH_ARCHIVE.maxBytes();
    private static final int STREAM_BUFFER_BYTES = 64 * 1024;

    public static final int MAX_TITLE_BYTES = 256;
    public static final int MAX_AUTHOR_BYTES = 128;
    private static final int MAX_MOD_VERSION_BYTES = 64;
    private static final int MAX_BLOCK_ID_BYTES = 256;
    private static final int MAX_PROP_KEY_BYTES = 128;
    private static final int MAX_PROP_VALUE_BYTES = 256;
    private static final int MAX_MODEL_ID_BYTES = 256;
    private static final int MAX_ENUM_BYTES = 64;
    private static final int MAX_FACING_BYTES = 32;
    private static final int MAX_PROFILE_ID_BYTES = 256;
    private static final int MAX_SECTION_ID_BYTES = 128;
    private static final int MAX_HASH_BYTES = 64;

    private static final int MAX_LEGACY_BE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_LEGACY_SECTION_BYTES = OpaqueAttachmentPayload.MAX_BYTES;

    private static final int INITIAL_COLLECTION_CAP = 256;
    private static final int INITIAL_SMALL_CAP = 16;
    private static final int HXMB_MAGIC = 0x48584D42;
    private static final int HXMB_MAX_MATERIALS = 1024;
    private static final int HXMB_MAX_BLOB_BYTES = AssetKind.WORKBENCH_MESH.maxBytes();

    /** Lightweight header metadata extracted without decompressing the full archive body. */
    public record HeaderSummary(CrhArchive.Kind kind, String title, String author, String trainName,
                                int carriageCount, int floorHeight) {
        public HeaderSummary(CrhArchive.Kind kind, String title, String author, int carriageCount, int floorHeight) {
            this(kind, title, author, "", carriageCount, floorHeight);
        }
    }

    private CrhArchiveCodec() {}

    /**
     * Resolves all {@code directRefs} from {@code assetStore} into embedded {@code .crh} assets AND
     * transitively harvests any {@link AssetKind#WORKBENCH_PNG} material texture hashes referenced
     * inside gzipped {@code HXMB} ({@link AssetKind#WORKBENCH_MESH}) blobs so imported workbench
     * models remain self-contained across worlds and servers.
     */
    public static Map<AssetHash, CrhArchive.EmbeddedAsset> collectEmbeddedAssets(
            Set<AssetHash> directRefs,
            ContentAssetStore assetStore) throws IOException {
        Objects.requireNonNull(assetStore, "assetStore");
        if (directRefs == null || directRefs.isEmpty()) {
            return Map.of();
        }
        Map<AssetHash, CrhArchive.EmbeddedAsset> embedded = new LinkedHashMap<>();
        List<AssetHash> transitiveQueue = new ArrayList<>();
        for (AssetHash hash : directRefs) {
            if (hash == null || embedded.containsKey(hash)) {
                continue;
            }
            var meta = assetStore.meta(hash)
                    .orElseThrow(() -> new IOException("Referenced asset metadata missing: " + hash));
            byte[] bytes = assetStore.get(hash)
                    .orElseThrow(() -> new IOException("Referenced asset bytes missing: " + hash));
            embedded.put(hash, new CrhArchive.EmbeddedAsset(meta.kind(), bytes));
            if (meta.kind() == AssetKind.WORKBENCH_MESH) {
                extractHxmbTextureHashes(bytes, transitiveQueue);
            }
        }
        for (AssetHash texHash : transitiveQueue) {
            if (texHash == null || embedded.containsKey(texHash)) {
                continue;
            }
            var metaOpt = assetStore.meta(texHash);
            var bytesOpt = assetStore.get(texHash);
            if (metaOpt.isPresent() && bytesOpt.isPresent() && bytesOpt.get().length > 0) {
                embedded.put(texHash, new CrhArchive.EmbeddedAsset(metaOpt.get().kind(), bytesOpt.get()));
            }
        }
        return embedded;
    }

    /**
     * Reads only the material-group header of a GZIP {@code HXMB} mesh blob (zero triangle allocation)
     * and appends every valid SHA-256 material {@code textureHash} into {@code out}.
     */
    public static void extractHxmbTextureHashes(byte[] gzippedHxmb, Collection<AssetHash> out) {
        if (gzippedHxmb == null || gzippedHxmb.length < 2 || gzippedHxmb.length > HXMB_MAX_BLOB_BYTES || out == null) {
            return;
        }
        if ((gzippedHxmb[0] & 0xFF) != 0x1F || (gzippedHxmb[1] & 0xFF) != 0x8B) {
            return;
        }
        try (DataInputStream dis = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(gzippedHxmb)))) {
            int magic = dis.readInt();
            if (magic != HXMB_MAGIC) return;
            int ver = dis.readInt();
            if (ver != 1 && ver != 2) return;
            int matCount = dis.readInt();
            if (matCount <= 0 || matCount > HXMB_MAX_MATERIALS) return;
            for (int i = 0; i < matCount; i++) {
                String texHex = dis.readUTF();
                dis.readInt();     // argb
                dis.readBoolean(); // translucent
                if (texHex != null && !texHex.isEmpty() && AssetHash.isValidHex(texHex)) {
                    out.add(new AssetHash(texHex));
                }
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // Skip non-HXMB or malformed mesh blob without aborting archive packing.
        }
    }

    /** Encodes {@code archive} into a GZIP + CRC32 framed {@code .crh} v3.1 strong-typed binary container. */
    public static byte[] encode(CrhArchive archive) throws IOException {
        if (archive == null) {
            throw new IllegalArgumentException("archive is null");
        }

        // Stream-compress directly into GZIPOutputStream without materializing an uncompressed body byte[].
        boolean exact = archive.couplings().stream().anyMatch(link -> link.frontEndpoint() >= 0)
                || archive.carriages().stream().anyMatch(car -> car.couplers().stream().anyMatch(ep -> ep.start() != null));
        ByteArrayOutputStream gzOut = new ByteArrayOutputStream(65_536);
        try (GZIPOutputStream gz = new GZIPOutputStream(gzOut, STREAM_BUFFER_BYTES);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(gz, STREAM_BUFFER_BYTES))) {
            writeArchiveBodyV31(out, archive, exact);
            out.flush();
        }
        byte[] compressed = gzOut.toByteArray();

        // Wrap with CRH3 header + v3.1 flag + CRC32 trailer
        ByteArrayOutputStream frame = new ByteArrayOutputStream(compressed.length + 14);
        frame.write(MAGIC);
        frame.write(FORMAT_VERSION);
        frame.write(FLAG_GZIP | FLAG_CRC32 | FLAG_TYPED_V31 | (exact ? FLAG_EXACT_COUPLERS : 0)
                | (archive.trainName().isEmpty() ? 0 : FLAG_TRAIN_NAME));
        try (DataOutputStream headerOut = new DataOutputStream(frame)) {
            headerOut.writeInt(compressed.length);
            headerOut.write(compressed);
        }
        byte[] beforeCrc = frame.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(beforeCrc);
        long crcVal = crc.getValue();

        byte[] full = new byte[beforeCrc.length + 4];
        System.arraycopy(beforeCrc, 0, full, 0, beforeCrc.length);
        full[beforeCrc.length] = (byte) ((crcVal >>> 24) & 0xFF);
        full[beforeCrc.length + 1] = (byte) ((crcVal >>> 16) & 0xFF);
        full[beforeCrc.length + 2] = (byte) ((crcVal >>> 8) & 0xFF);
        full[beforeCrc.length + 3] = (byte) (crcVal & 0xFF);
        return full;
    }

    private static void writeArchiveBodyV31(DataOutputStream out, CrhArchive archive, boolean exact) throws IOException {
        out.writeByte(archive.kind().wireId());
        writeUtf(out, archive.title(), MAX_TITLE_BYTES);
        writeUtf(out, archive.author(), MAX_AUTHOR_BYTES);
        if (!archive.trainName().isEmpty()) writeUtf(out, archive.trainName(), TrainName.MAX_UTF8_BYTES);
        out.writeLong(archive.createdAtMs());
        writeUtf(out, archive.modVersion(), MAX_MOD_VERSION_BYTES);
        out.writeInt(archive.floorHeight());

        // Carriages
        out.writeInt(archive.carriages().size());
        for (CrhArchive.CarriageEntry car : archive.carriages()) {
            writeCarriageV31(out, car, exact);
        }

        // Couplings
        out.writeInt(archive.couplings().size());
        for (CrhArchive.CouplingSpec c : archive.couplings()) {
            out.writeInt(c.frontCarriageIndex());
            out.writeInt(c.rearCarriageIndex());
            writeUtf(out, c.kind().name(), MAX_ENUM_BYTES);
            if (exact) {
                out.writeInt(c.frontEndpoint());
                out.writeInt(c.rearEndpoint());
            }
        }

        // Embedded deduplicated assets
        out.writeInt(archive.embeddedAssets().size());
        for (Map.Entry<AssetHash, CrhArchive.EmbeddedAsset> entry : archive.embeddedAssets().entrySet()) {
            AssetKind assetKind = entry.getValue().kind();
            byte[] blob = entry.getValue().bytes();
            if (blob.length <= 0) {
                throw new IOException("Invalid embedded asset length " + blob.length + " for " + assetKind);
            }
            writeUtf(out, entry.getKey().hex(), MAX_HASH_BYTES);
            writeUtf(out, assetKind.name(), MAX_ENUM_BYTES);
            out.writeInt(blob.length);
            out.write(blob);
        }
    }

    /**
     * Quickly reads only the archive header metadata ({@code kind}, {@code title}, {@code author}, {@code carriageCount})
     * from a {@code .crh} file on disk without decompressing blocks or embedded assets.
     */
    public static HeaderSummary readHeader(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        long fileSize = Files.size(file);
        if (fileSize < 14L) {
            throw new IOException("Truncated .crh archive");
        }
        try (InputStream rawIn = new BufferedInputStream(Files.newInputStream(file), 8192);
             DataInputStream headerIn = new DataInputStream(rawIn)) {
            byte[] magic = new byte[4];
            headerIn.readFully(magic);
            for (int i = 0; i < 4; i++) {
                if (magic[i] != MAGIC[i]) {
                    throw new IOException("Invalid .crh v3 magic header");
                }
            }
            int version = headerIn.readUnsignedByte();
            if (version != FORMAT_VERSION) {
                throw new IOException("Unsupported .crh version: " + version);
            }
            int flags = headerIn.readUnsignedByte();
            if ((flags & ~KNOWN_FLAGS_MASK) != 0) {
                throw new IOException("Unsupported .crh flags: 0x" + Integer.toHexString(flags));
            }
            boolean hasGzip = (flags & FLAG_GZIP) != 0;
            boolean hasCrc32 = (flags & FLAG_CRC32) != 0;
            boolean isTypedV31 = (flags & FLAG_TYPED_V31) != 0;
            int payloadLen = headerIn.readInt();
            long expectedPayloadLen = fileSize - 10L - (hasCrc32 ? 4L : 0L);
            if (payloadLen < 0 || payloadLen != expectedPayloadLen) {
                throw new IOException("Invalid .crh payload length: " + payloadLen + " (available=" + expectedPayloadLen + ")");
            }
            InputStream limited = new BoundedInputStream(rawIn, payloadLen);
            InputStream bodyStream = hasGzip ? new GZIPInputStream(limited, 8192) : limited;
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(bodyStream, 8192))) {
                CrhArchive.Kind kind = CrhArchive.Kind.fromWireId(in.readUnsignedByte());
                String title = readUtf(in, MAX_TITLE_BYTES);
                String author = readUtf(in, MAX_AUTHOR_BYTES);
                String trainName = readTrainName(in, flags);
                in.readLong();
                readUtf(in, MAX_MOD_VERSION_BYTES);
                int headerFloorHeight = in.readInt();
                if (isTypedV31 && !BogeyTuning.validHeight(headerFloorHeight)) {
                    throw new IOException("Header floorHeight out of range [10, 30]: " + headerFloorHeight);
                }
                int carriageCount = in.readInt();
                if (carriageCount < 1) {
                    throw new IOException("Invalid carriage count in .crh archive: " + carriageCount);
                }
                return new HeaderSummary(kind, title, author, trainName, carriageCount, CrhArchive.clampFloorHeight(headerFloorHeight));
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid .crh archive header: " + e.getMessage(), e);
        }
    }

    /**
     * Strictly decodes a {@code .crh} v3.1 (or legacy v3.0) archive directly from disk without
     * materializing full compressed or decompressed {@code byte[]} copies in RAM.
     */
    public static CrhArchive decode(Path file) throws IOException {
        return decodeFileInternal(file, null);
    }

    public static CrhArchive decode(Path file, MissingBlockMigration.BlockCapabilities capabilities) throws IOException {
        Objects.requireNonNull(capabilities, "capabilities");
        return decodeFileInternal(file, capabilities);
    }

    /**
     * Strictly decodes a {@code .crh} v3.1 (or legacy v3.0) archive container without mutating
     * block states, rejecting checksum mismatches, malformed payloads, SHA-256 asset mismatches,
     * and trailing bytes.
     */
    public static CrhArchive decode(byte[] raw) throws IOException {
        return decodeInternal(raw, null);
    }

    /**
     * Decodes a {@code .crh} v3.1 (or legacy v3.0) archive container while applying graceful
     * {@link MissingBlockMigration} rules across every carriage palette and section block map.
     */
    public static CrhArchive decode(byte[] raw, MissingBlockMigration.BlockCapabilities capabilities)
            throws IOException {
        Objects.requireNonNull(capabilities, "capabilities");
        return decodeInternal(raw, capabilities);
    }

    private record FileFrame(int flags, int payloadLen) {}

    private static FileFrame verifyFrame(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        long fileSize = Files.size(file);
        if (fileSize < 14L) {
            throw new IOException("Truncated .crh archive");
        }
        int flags;
        int payloadLen;
        try (InputStream rawIn = new BufferedInputStream(Files.newInputStream(file), STREAM_BUFFER_BYTES)) {
            byte[] hdr = rawIn.readNBytes(10);
            if (hdr.length < 10) {
                throw new IOException("Truncated .crh archive");
            }
            for (int i = 0; i < 4; i++) {
                if (hdr[i] != MAGIC[i]) {
                    throw new IOException("Invalid .crh v3 magic header");
                }
            }
            int version = hdr[4] & 0xFF;
            if (version != FORMAT_VERSION) {
                throw new IOException("Unsupported .crh version: " + version);
            }
            flags = hdr[5] & 0xFF;
            if ((flags & ~KNOWN_FLAGS_MASK) != 0) {
                throw new IOException("Unsupported .crh flags: 0x" + Integer.toHexString(flags));
            }
            payloadLen = ((hdr[6] & 0xFF) << 24) | ((hdr[7] & 0xFF) << 16)
                    | ((hdr[8] & 0xFF) << 8) | (hdr[9] & 0xFF);
            boolean hasCrc32 = (flags & FLAG_CRC32) != 0;
            long expectedPayloadLen = fileSize - 10L - (hasCrc32 ? 4L : 0L);
            if (payloadLen < 0 || payloadLen != expectedPayloadLen) {
                throw new IOException("Invalid .crh payload length: " + payloadLen + " (available=" + expectedPayloadLen + ")");
            }
            if (hasCrc32) {
                CRC32 crc = new CRC32();
                crc.update(hdr, 0, 10);
                byte[] buf = new byte[STREAM_BUFFER_BYTES];
                long remaining = payloadLen;
                while (remaining > 0L) {
                    int toRead = (int) Math.min(buf.length, remaining);
                    int n = rawIn.read(buf, 0, toRead);
                    if (n < 0) throw new IOException("Truncated .crh archive payload");
                    crc.update(buf, 0, n);
                    remaining -= n;
                }
                byte[] trailer = rawIn.readNBytes(4);
                if (trailer.length < 4) throw new IOException("Truncated .crh CRC32 trailer");
                long expected = ((long) (trailer[0] & 0xFF) << 24)
                        | ((long) (trailer[1] & 0xFF) << 16)
                        | ((long) (trailer[2] & 0xFF) << 8)
                        | ((long) (trailer[3] & 0xFF));
                if (crc.getValue() != expected) {
                    throw new IOException(".crh archive CRC32 checksum mismatch");
                }
            }
        }
        return new FileFrame(flags, payloadLen);
    }

    private static DataInputStream openBody(InputStream raw, FileFrame frame) throws IOException {
        skipFully(raw, 10L);
        InputStream limited = new BoundedInputStream(raw, frame.payloadLen());
        InputStream body = (frame.flags() & FLAG_GZIP) != 0
                ? new GZIPInputStream(limited, STREAM_BUFFER_BYTES) : limited;
        return new DataInputStream(new BufferedInputStream(body, STREAM_BUFFER_BYTES));
    }

    private static CrhArchive decodeFileInternal(
            Path file,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        FileFrame frame = verifyFrame(file);
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file), STREAM_BUFFER_BYTES);
             DataInputStream in = openBody(raw, frame)) {
            return readArchiveBody(in, frame.flags(), migrationCapabilities);
        }
    }

    /**
     * Replace only the two credit strings in a separate temporary file. All remaining body bytes
     * (including the original V3.0/V3.1 layout and embedded assets) pass through unchanged.
     * The caller publishes the result only after the normal full decoder accepts it.
     */
    public static CrhArchive copyWithCredits(Path source, Path temporary, String title, String author) throws IOException {
        return copyWithMetadata(source, temporary, title, author, null);
    }

    private static String readTrainName(DataInputStream in, int flags) throws IOException {
        return (flags & FLAG_TRAIN_NAME) == 0 ? "" : TrainName.normalize(readUtf(in, TrainName.MAX_UTF8_BYTES));
    }

    /** A null name preserves the existing value, while an empty one explicitly clears it. */
    public static CrhArchive copyWithMetadata(Path source, Path temporary, String title, String author,
                                               String trainName) throws IOException {
        if (Files.isSameFile(source, temporary)) throw new IOException("Cannot overwrite a source archive");
        FileFrame frame = verifyFrame(source);
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(source), STREAM_BUFFER_BYTES);
             DataInputStream in = openBody(raw, frame);
             DataOutputStream header = new DataOutputStream(Files.newOutputStream(temporary))) {
            int kind = in.readUnsignedByte();
            readUtf(in, MAX_TITLE_BYTES);
            readUtf(in, MAX_AUTHOR_BYTES);
            String originalName = readTrainName(in, frame.flags());
            String name = trainName == null ? originalName : TrainName.normalize(trainName);
            int flags = (frame.flags() & ~FLAG_TRAIN_NAME) | (name.isEmpty() ? 0 : FLAG_TRAIN_NAME);
            header.write(MAGIC);
            header.writeByte(FORMAT_VERSION);
            header.writeByte(flags | FLAG_GZIP | FLAG_CRC32);
            header.writeInt(0); // Backfill the compressed length once the gzip footer is complete.
            try (DataOutputStream body = new DataOutputStream(new GZIPOutputStream(header, STREAM_BUFFER_BYTES))) {
                body.writeByte(kind);
                writeUtf(body, title, MAX_TITLE_BYTES);
                writeUtf(body, author, MAX_AUTHOR_BYTES);
                if (!name.isEmpty()) writeUtf(body, name, TrainName.MAX_UTF8_BYTES);
                in.transferTo(body);
            }
        }
        try (RandomAccessFile output = new RandomAccessFile(temporary.toFile(), "rw")) {
            if (output.length() > MAX_ARCHIVE_BYTES - 4L) throw new IOException("Archive is too large");
            output.seek(6L);
            output.writeInt((int) (output.length() - 10L));
            output.seek(0L);
            CRC32 crc = new CRC32();
            byte[] buffer = new byte[STREAM_BUFFER_BYTES];
            for (int n; (n = output.read(buffer)) != -1;) crc.update(buffer, 0, n);
            output.writeInt((int) crc.getValue());
        }
        return decode(temporary);
    }

    private static CrhArchive decodeInternal(
            byte[] raw,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        if (raw == null || raw.length < 14) {
            throw new IOException("Truncated .crh archive");
        }
        for (int i = 0; i < 4; i++) {
            if (raw[i] != MAGIC[i]) {
                throw new IOException("Invalid .crh v3 magic header");
            }
        }
        int version = raw[4] & 0xFF;
        if (version != FORMAT_VERSION) {
            throw new IOException("Unsupported .crh version: " + version);
        }
        int flags = raw[5] & 0xFF;
        if ((flags & ~KNOWN_FLAGS_MASK) != 0) {
            throw new IOException("Unsupported .crh flags: 0x" + Integer.toHexString(flags));
        }
        boolean hasGzip = (flags & FLAG_GZIP) != 0;
        boolean hasCrc32 = (flags & FLAG_CRC32) != 0;
        if (hasCrc32) {
            int bodyEnd = raw.length - 4;
            long expected = ((long) (raw[bodyEnd] & 0xFF) << 24)
                    | ((long) (raw[bodyEnd + 1] & 0xFF) << 16)
                    | ((long) (raw[bodyEnd + 2] & 0xFF) << 8)
                    | ((long) (raw[bodyEnd + 3] & 0xFF));
            CRC32 crc = new CRC32();
            crc.update(raw, 0, bodyEnd);
            if (crc.getValue() != expected) {
                throw new IOException(".crh archive CRC32 checksum mismatch");
            }
        }

        int payloadLen = ((raw[6] & 0xFF) << 24) | ((raw[7] & 0xFF) << 16)
                | ((raw[8] & 0xFF) << 8) | (raw[9] & 0xFF);
        int available = raw.length - 10 - (hasCrc32 ? 4 : 0);
        if (payloadLen < 0 || payloadLen != available) {
            throw new IOException("Invalid .crh payload length: " + payloadLen + " (available=" + available + ")");
        }

        InputStream payloadStream = new ByteArrayInputStream(raw, 10, payloadLen);
        InputStream bodyStream = hasGzip ? new GZIPInputStream(payloadStream, STREAM_BUFFER_BYTES) : payloadStream;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(bodyStream, STREAM_BUFFER_BYTES))) {
            return readArchiveBody(in, flags, migrationCapabilities);
        }
    }

    private static CrhArchive readArchiveBody(
            DataInputStream in,
            int flags,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        boolean isTypedV31 = (flags & FLAG_TYPED_V31) != 0;
        boolean exact = (flags & FLAG_EXACT_COUPLERS) != 0;
        try {
            CrhArchive.Kind kind = CrhArchive.Kind.fromWireId(in.readUnsignedByte());
            String title = readUtf(in, MAX_TITLE_BYTES);
            String author = readUtf(in, MAX_AUTHOR_BYTES);
            String trainName = readTrainName(in, flags);
            long createdAt = in.readLong();
            String modVersion = readUtf(in, MAX_MOD_VERSION_BYTES);
            int headerFloorHeight = in.readInt();
            if (isTypedV31 && !BogeyTuning.validHeight(headerFloorHeight)) {
                throw new IOException("Header floorHeight out of range [10, 30]: " + headerFloorHeight);
            }
            int normalizedHeaderFloorHeight = CrhArchive.clampFloorHeight(headerFloorHeight);

            int carriageCount = readNonNegativeCount(in, "carriages");
            if (carriageCount < 1) {
                throw new IOException("Invalid carriage count in .crh archive: " + carriageCount);
            }
            List<CrhArchive.CarriageEntry> carriages = new ArrayList<>(Math.min(carriageCount, INITIAL_SMALL_CAP));
            for (int i = 0; i < carriageCount; i++) {
                carriages.add(readCarriage(in, isTypedV31, exact, normalizedHeaderFloorHeight, migrationCapabilities));
            }

            int couplingCount = readNonNegativeCount(in, "couplings");
            List<CrhArchive.CouplingSpec> couplings = new ArrayList<>(Math.min(couplingCount, INITIAL_SMALL_CAP));
            for (int i = 0; i < couplingCount; i++) {
                int front = in.readInt();
                int rear = in.readInt();
                CouplingKind ck = CouplingKind.valueOf(readUtf(in, MAX_ENUM_BYTES));
                couplings.add(exact ? new CrhArchive.CouplingSpec(front, rear, ck, in.readInt(), in.readInt())
                        : new CrhArchive.CouplingSpec(front, rear, ck));
            }

            int assetCount = readNonNegativeCount(in, "embedded assets");
            Map<AssetHash, CrhArchive.EmbeddedAsset> assets = assetCount == 0
                    ? Map.of()
                    : new LinkedHashMap<>(Math.min(assetCount, INITIAL_COLLECTION_CAP));
            for (int i = 0; i < assetCount; i++) {
                AssetHash expectedHash = new AssetHash(readUtf(in, MAX_HASH_BYTES));
                if (assets.containsKey(expectedHash)) {
                    throw new IOException("Duplicate embedded asset hash: " + expectedHash);
                }
                AssetKind assetKind = AssetKind.valueOf(readUtf(in, MAX_ENUM_BYTES));
                int len = in.readInt();
                if (len <= 0) {
                    throw new IOException("Invalid embedded asset length " + len + " for " + assetKind);
                }
                byte[] blob = new byte[len];
                in.readFully(blob);
                AssetHash actual = AssetHash.ofBytes(blob);
                if (!actual.equals(expectedHash)) {
                    throw new IOException("Embedded asset SHA-256 mismatch: expected " + expectedHash + ", got " + actual);
                }
                assets.put(expectedHash, new CrhArchive.EmbeddedAsset(assetKind, blob));
            }

            if (in.read() != -1) {
                throw new IOException("Trailing bytes at end of .crh archive body");
            }

            return new CrhArchive(
                    kind, title, author, trainName, createdAt, modVersion,
                    carriages.get(0).floorHeight(), carriages, couplings, assets);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid .crh archive structure: " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Carriage & Palette Serialization (v3.1 Typed + Legacy v3.0 Read Compat)
    // -------------------------------------------------------------------------

    private static void writeCarriageV31(DataOutputStream out, CrhArchive.CarriageEntry car, boolean exact) throws IOException {
        out.writeInt(car.sizeX());
        out.writeInt(car.sizeY());
        out.writeInt(car.sizeZ());
        out.writeDouble(car.halfLengthFront());
        out.writeDouble(car.halfLengthRear());
        out.writeBoolean(car.reversedInConsist());
        out.writeInt(car.floorHeight());

        writeBlockMapWithPalette(out, car.blocks());

        writeRunningGear(out, car.bogeys(), car.couplers(), exact);

        out.writeInt(car.participantSections().size());
        for (Map.Entry<String, ArchiveParticipant.SectionData> sec : car.participantSections().entrySet()) {
            writeUtf(out, sec.getKey(), MAX_SECTION_ID_BYTES);
            writeSectionData(out, sec.getValue());
        }
    }

    private static CrhArchive.CarriageEntry readCarriage(
            DataInputStream in,
            boolean isTypedV31,
            boolean exact,
            int headerFloorHeight,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        int sx = in.readInt();
        int sy = in.readInt();
        int sz = in.readInt();
        double halfFront = in.readDouble();
        double halfRear = in.readDouble();
        boolean reversedInConsist = readBooleanStrict(in, "reversedInConsist");

        int carFloorHeight;
        if (isTypedV31) {
            carFloorHeight = in.readInt();
            if (!BogeyTuning.validHeight(carFloorHeight)) {
                throw new IOException("Carriage floorHeight out of range [10, 30]: " + carFloorHeight);
            }
        } else {
            carFloorHeight = headerFloorHeight;
        }

        Map<Cell, BlockStateData> blocks = readBlockMapWithPalette(in, isTypedV31, migrationCapabilities);

        CrhArchive.RunningGear gear = readRunningGear(in, exact);

        int secCount = readNonNegativeCount(in, "participant sections");
        Map<String, ArchiveParticipant.SectionData> sections = secCount == 0
                ? Map.of()
                : new LinkedHashMap<>(Math.min(secCount, INITIAL_SMALL_CAP));
        Set<String> seenSectionIds = secCount == 0
                ? Set.of()
                : new LinkedHashSet<>(Math.min(secCount, INITIAL_SMALL_CAP));
        for (int i = 0; i < secCount; i++) {
            String sectionId = readUtf(in, MAX_SECTION_ID_BYTES);
            if (sectionId.isBlank() || !sectionId.equals(sectionId.trim())) {
                throw new IOException("Invalid participant sectionId in .crh archive: '" + sectionId + "'");
            }
            if (!seenSectionIds.add(sectionId)) {
                throw new IOException("Duplicate participant sectionId in carriage: " + sectionId);
            }
            ArchiveParticipant.SectionData sectionData;
            if (isTypedV31) {
                sectionData = readSectionData(in, migrationCapabilities);
            } else {
                byte[] legacyBlob = readBytes(in, MAX_LEGACY_SECTION_BYTES, "legacy section payload");
                if (legacyBlob.length == 0) {
                    sectionData = ArchiveParticipant.SectionData.EMPTY;
                } else {
                    UUID detId = UUID.nameUUIDFromBytes(
                            ("legacy_v3_section:" + sectionId).getBytes(StandardCharsets.UTF_8));
                    AttachmentData wrapped = new AttachmentData(
                            detId,
                            LEGACY_V30_SECTION_KIND,
                            new OpaqueAttachmentPayload(sectionId, legacyBlob));
                    sectionData = ArchiveParticipant.SectionData.ofAttachments(
                            Map.of(new Cell(0, 0, 0), List.of(wrapped)));
                }
            }
            if (!sectionData.isEmpty()) {
                sections.put(sectionId, sectionData);
            }
        }

        return new CrhArchive.CarriageEntry(
                sx, sy, sz, halfFront, halfRear, reversedInConsist,
                carFloorHeight, blocks, gear.bogeys(), gear.couplers(), sections);
    }

    /** Exact v3.1 running-gear section for the optional assembly bench save tag. */
    public static byte[] encodeRunningGear(CrhArchive.RunningGear gear) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            writeRunningGear(out, gear.bogeys(), gear.couplers(), true);
        }
        return buffer.toByteArray();
    }

    public static CrhArchive.RunningGear decodeRunningGear(byte[] bytes) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CrhArchive.RunningGear gear = readRunningGear(in, true);
            if (in.read() != -1) throw new IOException("Trailing bytes in running gear");
            return gear;
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid running gear", ex);
        }
    }

    private static void writeRunningGear(DataOutputStream out, List<CrhArchive.BogeySnapshot> bogeys,
                                         List<CrhArchive.CouplerSnapshot> couplers, boolean exact) throws IOException {
        out.writeInt(bogeys.size());
        for (CrhArchive.BogeySnapshot b : bogeys) {
            writeUtf(out, b.modelId(), MAX_MODEL_ID_BYTES);
            out.writeDouble(b.longitudinal());
            writeUtf(out, b.mountType().name(), MAX_ENUM_BYTES);
            out.writeDouble(b.localPosition().x());
            out.writeDouble(b.localPosition().y());
            out.writeDouble(b.localPosition().z());
            out.writeDouble(b.lateralLimit());
            out.writeBoolean(b.reversed());
        }

        out.writeInt(couplers.size());
        for (CrhArchive.CouplerSnapshot c : couplers) {
            writeUtf(out, c.facing().name(), MAX_FACING_BYTES);
            out.writeDouble(c.pivotLocal().x());
            out.writeDouble(c.pivotLocal().y());
            out.writeDouble(c.pivotLocal().z());
            out.writeDouble(c.axisX());
            out.writeDouble(c.axisZ());
            writeUtf(out, c.couplingKind().name(), MAX_ENUM_BYTES);
            out.writeDouble(c.reachMeters());
            writeUtf(out, c.profileId(), MAX_PROFILE_ID_BYTES);
            if (exact) {
                out.writeBoolean(c.start() != null);
                if (c.start() != null) {
                    for (Point3 point : List.of(c.start(), c.complete())) {
                        out.writeDouble(point.x());
                        out.writeDouble(point.y());
                        out.writeDouble(point.z());
                    }
                    ConsistStateCodec.writeCouplerAdapter(out, c.adapter());
                    ConsistStateCodec.writeCouplerVisual(out, c.visual());
                }
            }
        }
    }

    private static CrhArchive.RunningGear readRunningGear(DataInputStream in, boolean exact) throws IOException {
        int bogeyCount = readNonNegativeCount(in, "bogeys");
        List<CrhArchive.BogeySnapshot> bogeys = new ArrayList<>(Math.min(bogeyCount, INITIAL_SMALL_CAP));
        for (int i = 0; i < bogeyCount; i++) {
            String modelId = readUtf(in, MAX_MODEL_ID_BYTES);
            double longitudinal = in.readDouble();
            MountType mountType = MountType.valueOf(readUtf(in, MAX_ENUM_BYTES));
            Point3 localPos = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
            double lateralLimit = in.readDouble();
            boolean rev = readBooleanStrict(in, "bogey.reversed");
            bogeys.add(new CrhArchive.BogeySnapshot(modelId, longitudinal, mountType, localPos, lateralLimit, rev));
        }

        int couplerCount = readNonNegativeCount(in, "couplers");
        List<CrhArchive.CouplerSnapshot> couplers = new ArrayList<>(Math.min(couplerCount, INITIAL_SMALL_CAP));
        for (int i = 0; i < couplerCount; i++) {
            CouplingFacing facing = CouplingFacing.valueOf(readUtf(in, MAX_FACING_BYTES));
            Point3 pivot = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
            double axisX = in.readDouble();
            double axisZ = in.readDouble();
            CouplingKind ck = CouplingKind.valueOf(readUtf(in, MAX_ENUM_BYTES));
            double reach = in.readDouble();
            String profileId = readUtf(in, MAX_PROFILE_ID_BYTES);
            if (exact && in.readBoolean()) {
                var start = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
                var complete = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
                couplers.add(new CrhArchive.CouplerSnapshot(facing, pivot, axisX, axisZ, ck, reach, profileId,
                        start, complete, ConsistStateCodec.readCouplerAdapter(in), ConsistStateCodec.readCouplerVisual(in)));
            } else {
                couplers.add(new CrhArchive.CouplerSnapshot(facing, pivot, axisX, axisZ, ck, reach, profileId));
            }
        }
        return new CrhArchive.RunningGear(bogeys, couplers);
    }

    private static void writeBlockMapWithPalette(DataOutputStream out, Map<Cell, BlockStateData> blocks)
            throws IOException {
        List<BlockStateData> palette = new ArrayList<>(Math.min(blocks.size(), INITIAL_COLLECTION_CAP));
        Map<BlockStateData, Integer> paletteIndex = new LinkedHashMap<>(Math.min(blocks.size(), INITIAL_COLLECTION_CAP));
        for (BlockStateData state : blocks.values()) {
            paletteIndex.computeIfAbsent(state, s -> {
                int idx = palette.size();
                palette.add(s);
                return idx;
            });
        }

        out.writeInt(palette.size());
        for (BlockStateData s : palette) {
            writeUtf(out, s.blockId().toString(), MAX_BLOCK_ID_BYTES);
            // Immutable block-state maps can iterate in a different order on every JVM start.
            // Sort each palette entry once so identical prefabs retain the same content hash.
            Map<String, String> props = s.properties();
            if (props.size() > 1) props = new TreeMap<>(props);
            out.writeInt(props.size());
            for (Map.Entry<String, String> prop : props.entrySet()) {
                writeUtf(out, prop.getKey(), MAX_PROP_KEY_BYTES);
                writeUtf(out, prop.getValue(), MAX_PROP_VALUE_BYTES);
            }
            CellPayloadBinaryCodec.writeOptional(out, s.payload());
        }

        out.writeInt(blocks.size());
        for (Map.Entry<Cell, BlockStateData> e : blocks.entrySet()) {
            Cell c = e.getKey();
            out.writeInt(c.x());
            out.writeInt(c.y());
            out.writeInt(c.z());
            out.writeInt(paletteIndex.get(e.getValue()));
        }
    }

    private static Map<Cell, BlockStateData> readBlockMapWithPalette(
            DataInputStream in,
            boolean isTypedV31,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        int paletteSize = readNonNegativeCount(in, "palette");
        List<BlockStateData> palette = new ArrayList<>(Math.min(paletteSize, INITIAL_COLLECTION_CAP));
        BitSet migratedToAir = migrationCapabilities == null ? null : new BitSet();

        for (int i = 0; i < paletteSize; i++) {
            String rawBlockId = readUtf(in, MAX_BLOCK_ID_BYTES);
            int propCount = readNonNegativeCount(in, "blockstate properties");
            Map<String, String> props = propCount == 0
                    ? Map.of()
                    : new LinkedHashMap<>(Math.min(propCount, INITIAL_SMALL_CAP));
            for (int p = 0; p < propCount; p++) {
                String propKey = readUtf(in, MAX_PROP_KEY_BYTES);
                String propVal = readUtf(in, MAX_PROP_VALUE_BYTES);
                if (props.put(propKey, propVal) != null) {
                    throw new IOException("Duplicate blockstate property key: " + propKey);
                }
            }

            Optional<CellPayload> payload;
            if (isTypedV31) {
                payload = readOptionalCellPayloadStrict(in);
            } else {
                byte[] legacyBeBytes = readBytes(in, MAX_LEGACY_BE_BYTES, "legacy block entity payload");
                payload = legacyBeBytes.length == 0
                        ? Optional.empty()
                        : Optional.of(new OpaqueNbtFallback(LEGACY_V30_BE_MARKER, legacyBeBytes));
            }

            if (migrationCapabilities == null) {
                BlockId id = BlockId.parse(rawBlockId);
                palette.add(new BlockStateData(id, props, payload));
            } else {
                MissingBlockMigration.MigrationReport report = MissingBlockMigration.migrateRaw(
                        rawBlockId, props, payload, migrationCapabilities);
                palette.add(report.migrated());
                if (report.changed() && report.migrated().isAir()) {
                    migratedToAir.set(i);
                }
            }
        }

        int blockCount = readNonNegativeCount(in, "blocks");
        if (blockCount == 0) {
            return Map.of();
        }
        Map<Cell, BlockStateData> blocks = new LinkedHashMap<>(Math.min(blockCount, INITIAL_COLLECTION_CAP));
        Set<Cell> seenCells = migrationCapabilities == null
                ? null
                : new LinkedHashSet<>(Math.min(blockCount, INITIAL_COLLECTION_CAP));
        for (int i = 0; i < blockCount; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            int pIdx = in.readInt();
            if (pIdx < 0 || pIdx >= palette.size()) {
                throw new IOException("Palette index out of range: " + pIdx);
            }
            if (seenCells != null && !seenCells.add(cell)) {
                throw new IOException("Duplicate cell position in carriage blocks: " + cell);
            }
            if (migratedToAir != null && migratedToAir.get(pIdx)) {
                continue;
            }
            if (blocks.putIfAbsent(cell, palette.get(pIdx)) != null) {
                throw new IOException("Duplicate cell position in carriage blocks: " + cell);
            }
        }
        return blocks;
    }

    private static Optional<CellPayload> readOptionalCellPayloadStrict(DataInputStream in) throws IOException {
        boolean present = readBooleanStrict(in, "CellPayload.present");
        return present ? Optional.of(CellPayloadBinaryCodec.read(in)) : Optional.empty();
    }

    // -------------------------------------------------------------------------
    // Typed API-4 ArchiveParticipant.SectionData Codec (v3.1)
    // -------------------------------------------------------------------------

    private static void writeSectionData(DataOutputStream out, ArchiveParticipant.SectionData section)
            throws IOException {
        writeBlockMapWithPalette(out, section.blocks());

        Map<Cell, List<AttachmentData>> attachments = section.attachments();
        out.writeInt(attachments.size());
        for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
            Cell cell = entry.getKey();
            List<AttachmentData> list = entry.getValue();
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
            out.writeInt(list.size());
            for (AttachmentData att : list) {
                out.writeLong(att.attachmentId().getMostSignificantBits());
                out.writeLong(att.attachmentId().getLeastSignificantBits());
                writeUtf(out, att.kind().toString(), MAX_BLOCK_ID_BYTES);
                CellPayloadBinaryCodec.writeAttachment(out, att.payload());
            }
        }

        Set<AssetHash> refs = section.referencedAssets();
        out.writeInt(refs.size());
        for (AssetHash hash : refs) {
            writeUtf(out, hash.hex(), MAX_HASH_BYTES);
        }
    }

    private static ArchiveParticipant.SectionData readSectionData(
            DataInputStream in,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        Map<Cell, BlockStateData> blocks = readBlockMapWithPalette(in, true, migrationCapabilities);

        int attCellCount = readNonNegativeCount(in, "section attachment cells");
        Map<Cell, List<AttachmentData>> attachments = attCellCount == 0
                ? Map.of()
                : new LinkedHashMap<>(Math.min(attCellCount, INITIAL_COLLECTION_CAP));
        Set<Cell> seenAttCells = attCellCount == 0
                ? Set.of()
                : new LinkedHashSet<>(Math.min(attCellCount, INITIAL_COLLECTION_CAP));
        for (int i = 0; i < attCellCount; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            if (!seenAttCells.add(cell)) {
                throw new IOException("Duplicate attachment cell in section: " + cell);
            }
            int attCount = readNonNegativeCount(in, "cell attachments");
            List<AttachmentData> list = new ArrayList<>(Math.min(attCount, INITIAL_SMALL_CAP));
            for (int j = 0; j < attCount; j++) {
                UUID attId = new UUID(in.readLong(), in.readLong());
                BlockId kind = BlockId.parse(readUtf(in, MAX_BLOCK_ID_BYTES));
                AttachmentPayload payload = CellPayloadBinaryCodec.readAttachment(in);
                list.add(new AttachmentData(attId, kind, payload));
            }
            if (!list.isEmpty()) {
                attachments.put(cell, list);
            }
        }

        int refCount = readNonNegativeCount(in, "section referenced assets");
        Set<AssetHash> refs = refCount == 0
                ? Set.of()
                : new LinkedHashSet<>(Math.min(refCount, INITIAL_COLLECTION_CAP));
        for (int i = 0; i < refCount; i++) {
            AssetHash hash = new AssetHash(readUtf(in, MAX_HASH_BYTES));
            if (!refs.add(hash)) {
                throw new IOException("Duplicate section referenced asset hash: " + hash);
            }
        }

        return new ArchiveParticipant.SectionData(blocks, attachments, refs);
    }

    // -------------------------------------------------------------------------
    // Streaming Primitive I/O Helpers
    // -------------------------------------------------------------------------

    private static void skipFully(InputStream in, long bytes) throws IOException {
        long remaining = bytes;
        while (remaining > 0L) {
            long skipped = in.skip(remaining);
            if (skipped > 0L) {
                remaining -= skipped;
            } else {
                if (in.read() < 0) {
                    throw new IOException("Truncated .crh archive");
                }
                remaining--;
            }
        }
    }

    private static final class BoundedInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        BoundedInputStream(InputStream delegate, long limit) {
            this.delegate = delegate;
            this.remaining = limit;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0L) return -1;
            int b = delegate.read();
            if (b >= 0) remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0L) return -1;
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(b, off, toRead);
            if (n > 0) remaining -= n;
            return n;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(delegate.available(), remaining);
        }
    }

    private static boolean readBooleanStrict(DataInputStream in, String field) throws IOException {
        int raw = in.readUnsignedByte();
        if (raw == 0) return false;
        if (raw == 1) return true;
        throw new IOException("Invalid boolean byte for " + field + ": 0x" + Integer.toHexString(raw));
    }

    private static int readNonNegativeCount(DataInputStream in, String label) throws IOException {
        int count = in.readInt();
        if (count < 0) {
            throw new IOException("Invalid " + label + " count: " + count);
        }
        return count;
    }

    private static void writeUtf(DataOutputStream out, String s, int maxBytes) throws IOException {
        byte[] bytes = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new IOException("UTF-8 string exceeds max length " + maxBytes + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        if (bytes.length > 0) {
            out.write(bytes);
        }
    }

    private static String readUtf(DataInputStream in, int maxBytes) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes) {
            throw new IOException("String byte length out of range: " + len + " (max=" + maxBytes + ")");
        }
        if (len == 0) {
            return "";
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(DataInputStream in, int maxBytes, String label) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes) {
            throw new IOException("Invalid " + label + " length: " + len + " (max=" + maxBytes + ")");
        }
        if (len == 0) {
            return new byte[0];
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return bytes;
    }
}
