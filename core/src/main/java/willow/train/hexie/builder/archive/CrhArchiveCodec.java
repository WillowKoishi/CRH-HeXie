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
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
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
import willow.train.hexie.base.asset.HxmbHeader;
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
 *   <li>{@link #FLAG_GZIP} ({@code 0x01}): payload is GZIP-compressed.</li>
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
 * <p>Only full decodes inspect every embedded asset and check for trailing body data.
 * Directory listings read just the framing and the leading metadata.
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
    /** Optional trailing train owner & native schedule state following embedded assets. */
    public static final int FLAG_TRAIN_STATE = 0x20;
    private static final int KNOWN_FLAGS_MASK = FLAG_GZIP | FLAG_CRC32 | FLAG_TYPED_V31 | FLAG_EXACT_COUPLERS
            | FLAG_TRAIN_NAME | FLAG_TRAIN_STATE;
    private static final int TRAIN_STATE_OWNER_ID = 0x01;
    private static final int TRAIN_STATE_OWNER_NAME = 0x02;
    private static final int TRAIN_STATE_NATIVE_SCHEDULE = 0x04;
    private static final int KNOWN_TRAIN_STATE_MASK = TRAIN_STATE_OWNER_ID | TRAIN_STATE_OWNER_NAME
            | TRAIN_STATE_NATIVE_SCHEDULE;

    /** Marker {@link OpaqueNbtFallback#blockEntityTypeId()} identifying legacy v3.0 UTF-8 block-entity bytes. */
    public static final String LEGACY_V30_BE_MARKER = "hexie:legacy_v3_be";
    /** Attachment kind used when wrapping opaque legacy v3.0 participant section blobs. */
    public static final BlockId LEGACY_V30_SECTION_KIND = BlockId.hexie("legacy_v3_section");

    public static final int MAX_ARCHIVE_BYTES = AssetKind.CRH_ARCHIVE.maxBytes();
    private static final int STREAM_BUFFER_BYTES = 64 * 1024;
    private static final int FRAME_BYTES = 10;
    private static final int METADATA_BUFFER_BYTES = 8192;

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

    /** Lightweight header metadata extracted without decompressing the full archive body. */
    public record HeaderSummary(CrhArchive.Kind kind, String title, String author, String trainName,
                                int carriageCount, int floorHeight) {
        public HeaderSummary(CrhArchive.Kind kind, String title, String author, int carriageCount, int floorHeight) {
            this(kind, title, author, "", carriageCount, floorHeight);
        }
    }

    /** Result of decoding an archive with {@link MissingBlockMigration.BlockCapabilities}, including how many missing block cells were skipped. */
    public record DecodedArchive(CrhArchive archive, int missingBlockCount) {
        public DecodedArchive {
            Objects.requireNonNull(archive, "archive");
            if (missingBlockCount < 0) {
                throw new IllegalArgumentException("missingBlockCount must be >= 0");
            }
        }

        public boolean hasMissingBlocks() {
            return missingBlockCount > 0;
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
        if (out == null) return;
        for (String texture : HxmbHeader.textureHashes(gzippedHxmb)) out.add(new AssetHash(texture));
    }

    /** Encodes {@code archive} into a GZIP + CRC32 framed {@code .crh} v3.1 strong-typed binary container. */
    public static byte[] encode(CrhArchive archive) throws IOException {
        if (archive == null) {
            throw new IllegalArgumentException("archive is null");
        }

        boolean exact = archive.couplings().stream().anyMatch(link -> link.frontEndpoint() >= 0)
                || archive.carriages().stream().anyMatch(car -> car.couplers().stream().anyMatch(ep -> ep.start() != null));
        int flags = FLAG_GZIP | FLAG_CRC32 | FLAG_TYPED_V31 | (exact ? FLAG_EXACT_COUPLERS : 0)
                | (archive.trainName().isEmpty() ? 0 : FLAG_TRAIN_NAME)
                | (archive.trainState().isEmpty() ? 0 : FLAG_TRAIN_STATE);
        ArchiveOutput frame = new ArchiveOutput();
        try (GZIPOutputStream gz = new GZIPOutputStream(frame, STREAM_BUFFER_BYTES);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(gz, STREAM_BUFFER_BYTES))) {
            writeArchiveBodyV31(out, archive, exact);
        }
        return frame.finish(flags);
    }

    /** Reserve the prefix before compression so only the final result needs a full-size copy. */
    private static final class ArchiveOutput extends ByteArrayOutputStream {
        ArchiveOutput() {
            super(STREAM_BUFFER_BYTES);
            count = FRAME_BYTES;
        }

        byte[] finish(int flags) throws IOException {
            if (count > MAX_ARCHIVE_BYTES - Integer.BYTES) throw new IOException("Archive is too large");
            ByteBuffer.wrap(buf).put(MAGIC).put((byte) FORMAT_VERSION).put((byte) flags).putInt(count - FRAME_BYTES);
            CRC32 crc = new CRC32();
            crc.update(buf, 0, count);
            byte[] result = Arrays.copyOf(buf, count + Integer.BYTES);
            ByteBuffer.wrap(result).putInt(count, (int) crc.getValue());
            return result;
        }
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
            CrhArchive.EmbeddedAsset asset = entry.getValue();
            checkAssetLength(asset.kind(), asset.byteLength());
            writeUtf(out, entry.getKey().hex(), MAX_HASH_BYTES);
            writeUtf(out, asset.kind().name(), MAX_ENUM_BYTES);
            out.writeInt(asset.byteLength());
            asset.writeTo(out);
        }

        if (!archive.trainState().isEmpty()) {
            writeTrainState(out, archive.trainState());
        }
    }

    private static void writeTrainState(DataOutputStream out, CrhArchive.TrainState state) throws IOException {
        int subFlags = 0;
        if (state.ownerId() != null) subFlags |= TRAIN_STATE_OWNER_ID;
        if (!state.ownerName().isEmpty()) subFlags |= TRAIN_STATE_OWNER_NAME;
        if (state.hasNativeSchedule()) subFlags |= TRAIN_STATE_NATIVE_SCHEDULE;
        out.writeByte(subFlags);
        if (state.ownerId() != null) {
            out.writeLong(state.ownerId().getMostSignificantBits());
            out.writeLong(state.ownerId().getLeastSignificantBits());
        }
        if (!state.ownerName().isEmpty()) {
            writeUtf(out, state.ownerName(), CrhArchive.TrainState.MAX_OWNER_NAME_BYTES);
        }
        if (state.hasNativeSchedule()) {
            writeUtf(out, state.nativeScheduleFormat(), CrhArchive.TrainState.MAX_SCHEDULE_FORMAT_BYTES);
            int len = state.nativeScheduleByteLength();
            if (len <= 0 || len > CrhArchive.TrainState.MAX_NATIVE_SCHEDULE_BYTES) {
                throw new IOException("Invalid native schedule payload length: " + len);
            }
            out.writeInt(len);
            state.writeNativeScheduleTo(out);
        }
    }

    private static CrhArchive.TrainState readTrainState(DataInputStream in) throws IOException {
        int subFlags = in.readUnsignedByte();
        if (subFlags == 0 || (subFlags & ~KNOWN_TRAIN_STATE_MASK) != 0) {
            throw new IOException("Invalid train state sub-flags: 0x" + Integer.toHexString(subFlags));
        }
        UUID ownerId = (subFlags & TRAIN_STATE_OWNER_ID) != 0
                ? new UUID(in.readLong(), in.readLong())
                : null;
        String ownerName = (subFlags & TRAIN_STATE_OWNER_NAME) != 0
                ? TrainName.normalize(readUtf(in, CrhArchive.TrainState.MAX_OWNER_NAME_BYTES))
                : "";
        String format = "";
        byte[] scheduleData = new byte[0];
        if ((subFlags & TRAIN_STATE_NATIVE_SCHEDULE) != 0) {
            format = readUtf(in, CrhArchive.TrainState.MAX_SCHEDULE_FORMAT_BYTES).trim();
            if (format.isEmpty()) {
                throw new IOException("Missing native schedule format in train state");
            }
            scheduleData = readBytes(in, CrhArchive.TrainState.MAX_NATIVE_SCHEDULE_BYTES, "native schedule payload");
            if (scheduleData.length == 0) {
                throw new IOException("Empty native schedule payload in train state");
            }
        }
        return new CrhArchive.TrainState(ownerId, ownerName, format, scheduleData);
    }

    private static void checkAssetLength(AssetKind kind, int length) throws IOException {
        if (length <= 0 || length > kind.maxBytes()) {
            throw new IOException("Invalid embedded asset length " + length + " for " + kind);
        }
    }

    /**
     * Quickly reads only the archive header metadata ({@code kind}, {@code title}, {@code author}, {@code carriageCount})
     * from a {@code .crh} file on disk without decompressing blocks or embedded assets.
     */
    public static HeaderSummary readHeader(Path file) throws IOException {
        return readHeader(file, null);
    }

    /** Check the file digest and optional frame CRC before publishing a download or preview. */
    public static HeaderSummary readVerifiedHeader(Path file, AssetHash expectedHash) throws IOException {
        return readHeader(file, Objects.requireNonNull(expectedHash, "expectedHash"));
    }

    private static HeaderSummary readHeader(Path file, AssetHash expectedHash) throws IOException {
        try (SeekableByteChannel source = Files.newByteChannel(file)) {
            FileFrame frame = readFrame(source, expectedHash != null, expectedHash);
            try (DataInputStream in = frame.body(Channels.newInputStream(source), METADATA_BUFFER_BYTES)) {
                return readMetadata(in, frame.flags()).summary();
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid .crh archive header: " + e.getMessage(), e);
        }
    }

    private record Metadata(HeaderSummary summary, long createdAt, String modVersion) {}

    private static Metadata readMetadata(DataInputStream in, int flags) throws IOException {
        CrhArchive.Kind kind = CrhArchive.Kind.fromWireId(in.readUnsignedByte());
        String title = readUtf(in, MAX_TITLE_BYTES);
        String author = readUtf(in, MAX_AUTHOR_BYTES);
        String trainName = readTrainName(in, flags);
        long createdAt = in.readLong();
        String modVersion = readUtf(in, MAX_MOD_VERSION_BYTES);
        int headerFloorHeight = in.readInt();
        if ((flags & FLAG_TYPED_V31) != 0 && !BogeyTuning.validHeight(headerFloorHeight)) {
            throw new IOException("Header floorHeight out of range [10, 30]: " + headerFloorHeight);
        }
        int carriageCount = readNonNegativeCount(in, "carriages");
        if (carriageCount < 1) {
            throw new IOException("Invalid carriage count in .crh archive: " + carriageCount);
        }
        HeaderSummary summary = new HeaderSummary(kind, title, author, trainName, carriageCount,
                CrhArchive.clampFloorHeight(headerFloorHeight));
        return new Metadata(summary, createdAt, modVersion);
    }

    /**
     * Strictly decodes a {@code .crh} v3.1 (or legacy v3.0) archive directly from disk without
     * materializing full compressed or decompressed {@code byte[]} copies in RAM.
     */
    public static CrhArchive decode(Path file) throws IOException {
        return decodeFileInternal(file, null, null, null);
    }

    /** Verify a content-addressed file in the same pass as the archive's own checksum. */
    public static CrhArchive decodeVerified(Path file, AssetHash expectedHash) throws IOException {
        return decodeFileInternal(file, null, Objects.requireNonNull(expectedHash, "expectedHash"), null);
    }

    public static CrhArchive decode(Path file, MissingBlockMigration.BlockCapabilities capabilities) throws IOException {
        Objects.requireNonNull(capabilities, "capabilities");
        return decodeFileInternal(file, capabilities, null, null);
    }

    public static DecodedArchive decodeWithReport(Path file, MissingBlockMigration.BlockCapabilities capabilities)
            throws IOException {
        Objects.requireNonNull(capabilities, "capabilities");
        int[] missingCount = new int[1];
        CrhArchive archive = decodeFileInternal(file, capabilities, null, missingCount);
        return new DecodedArchive(archive, missingCount[0]);
    }

    /**
     * Strictly decodes a {@code .crh} v3.1 (or legacy v3.0) archive container without mutating
     * block states, rejecting checksum mismatches, malformed payloads, SHA-256 asset mismatches,
     * and trailing bytes.
     */
    public static CrhArchive decode(byte[] raw) throws IOException {
        return decodeInternal(raw, null, null);
    }

    /**
     * Decodes a {@code .crh} v3.1 (or legacy v3.0) archive container while applying graceful
     * {@link MissingBlockMigration} rules across every carriage palette and section block map.
     */
    public static CrhArchive decode(byte[] raw, MissingBlockMigration.BlockCapabilities capabilities)
            throws IOException {
        Objects.requireNonNull(capabilities, "capabilities");
        return decodeInternal(raw, capabilities, null);
    }

    /**
     * Decodes a {@code .crh} archive with {@link MissingBlockMigration} rules and reports how many
     * non-air block cells had to be skipped because their block ID was missing from {@code capabilities}.
     */
    public static DecodedArchive decodeWithReport(byte[] raw, MissingBlockMigration.BlockCapabilities capabilities)
            throws IOException {
        Objects.requireNonNull(capabilities, "capabilities");
        int[] missingCount = new int[1];
        CrhArchive archive = decodeInternal(raw, capabilities, missingCount);
        return new DecodedArchive(archive, missingCount[0]);
    }

    private record FileFrame(int flags, int payloadLen) {
        boolean hasCrc() {
            return (flags & FLAG_CRC32) != 0;
        }

        DataInputStream body(InputStream payload, int bufferSize) throws IOException {
            InputStream limited = new BoundedInputStream(payload, payloadLen);
            InputStream body = (flags & FLAG_GZIP) != 0 ? new GZIPInputStream(limited, bufferSize) : limited;
            return new DataInputStream(new BufferedInputStream(body, bufferSize));
        }
    }

    private static FileFrame parseFrame(byte[] header, long size) throws IOException {
        if (header == null || header.length < FRAME_BYTES || size < FRAME_BYTES + Integer.BYTES) {
            throw new IOException("Truncated .crh archive");
        }
        if (size > MAX_ARCHIVE_BYTES) throw new IOException("Archive is too large");
        if (!Arrays.equals(header, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) {
            throw new IOException("Invalid .crh v3 magic header");
        }
        ByteBuffer in = ByteBuffer.wrap(header, MAGIC.length, FRAME_BYTES - MAGIC.length);
        int version = Byte.toUnsignedInt(in.get());
        if (version != FORMAT_VERSION) throw new IOException("Unsupported .crh version: " + version);
        int flags = Byte.toUnsignedInt(in.get());
        if ((flags & ~KNOWN_FLAGS_MASK) != 0) {
            throw new IOException("Unsupported .crh flags: 0x" + Integer.toHexString(flags));
        }
        FileFrame frame = new FileFrame(flags, in.getInt());
        long available = size - FRAME_BYTES - (frame.hasCrc() ? Integer.BYTES : 0);
        if (frame.payloadLen() < 0 || frame.payloadLen() != available) {
            throw new IOException("Invalid .crh payload length: " + frame.payloadLen() + " (available=" + available + ")");
        }
        return frame;
    }

    /** Keep the same file open between verification and decoding. The returned frame starts at the payload. */
    private static FileFrame readFrame(SeekableByteChannel source, boolean verify, AssetHash expectedHash)
            throws IOException {
        MessageDigest digest = expectedHash == null ? null : AssetHash.newSha256();
        InputStream input = Channels.newInputStream(source);
        if (digest != null) input = new DigestInputStream(input, digest);
        byte[] header = input.readNBytes(FRAME_BYTES);
        FileFrame frame = parseFrame(header, source.size());
        if (!verify || !frame.hasCrc() && digest == null) return frame;

        CRC32 crc = new CRC32();
        crc.update(header);
        byte[] buffer = new byte[STREAM_BUFFER_BYTES];
        int remaining = frame.payloadLen();
        while (remaining > 0) {
            int n = input.read(buffer, 0, Math.min(buffer.length, remaining));
            if (n < 0) throw new IOException("Truncated .crh archive payload");
            if (frame.hasCrc()) crc.update(buffer, 0, n);
            remaining -= n;
        }
        if (frame.hasCrc()) checkCrc(crc, input.readNBytes(Integer.BYTES), 0);
        if (digest != null && !AssetHash.ofDigest(digest).equals(expectedHash)) {
            throw new IOException("Archive hash mismatch");
        }
        source.position(FRAME_BYTES);
        return frame;
    }

    private static void checkCrc(CRC32 crc, byte[] data, int offset) throws IOException {
        if (data.length - offset < Integer.BYTES) throw new IOException("Truncated .crh CRC32 trailer");
        if (ByteBuffer.wrap(data).getInt(offset) != (int) crc.getValue()) {
            throw new IOException(".crh archive CRC32 checksum mismatch");
        }
    }

    private static CrhArchive decodeFileInternal(Path file,
            MissingBlockMigration.BlockCapabilities migrationCapabilities, AssetHash expectedHash,
            int[] missingBlockCounter) throws IOException {
        try (SeekableByteChannel source = Files.newByteChannel(file)) {
            FileFrame frame = readFrame(source, true, expectedHash);
            try (DataInputStream in = frame.body(Channels.newInputStream(source), STREAM_BUFFER_BYTES)) {
                return readArchiveBody(in, frame.flags(), migrationCapabilities, missingBlockCounter);
            }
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
        return copyWithMetadata(source, temporary, title, author, trainName, null);
    }

    public static CrhArchive copyWithMetadata(Path source, Path temporary, String title, String author,
                                              String trainName, AssetHash expectedHash) throws IOException {
        if (Files.exists(temporary) && Files.isSameFile(source, temporary)) {
            throw new IOException("Cannot overwrite a source archive");
        }
        try (SeekableByteChannel channel = Files.newByteChannel(source)) {
            FileFrame frame = readFrame(channel, true, expectedHash);
            try (DataInputStream in = frame.body(Channels.newInputStream(channel), STREAM_BUFFER_BYTES);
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
        }
        try (RandomAccessFile output = new RandomAccessFile(temporary.toFile(), "rw")) {
            if (output.length() > MAX_ARCHIVE_BYTES - 4L) throw new IOException("Archive is too large");
            output.seek(FRAME_BYTES - Integer.BYTES);
            output.writeInt((int) (output.length() - FRAME_BYTES));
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
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            int[] missingBlockCounter) throws IOException {
        FileFrame frame = parseFrame(raw, raw == null ? 0 : raw.length);
        if (frame.hasCrc()) {
            int bodyEnd = raw.length - Integer.BYTES;
            CRC32 crc = new CRC32();
            crc.update(raw, 0, bodyEnd);
            checkCrc(crc, raw, bodyEnd);
        }
        InputStream payload = new ByteArrayInputStream(raw, FRAME_BYTES, frame.payloadLen());
        try (DataInputStream in = frame.body(payload, STREAM_BUFFER_BYTES)) {
            return readArchiveBody(in, frame.flags(), migrationCapabilities, missingBlockCounter);
        }
    }

    private static CrhArchive readArchiveBody(
            DataInputStream in,
            int flags,
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            int[] missingBlockCounter) throws IOException {
        boolean isTypedV31 = (flags & FLAG_TYPED_V31) != 0;
        boolean exact = (flags & FLAG_EXACT_COUPLERS) != 0;
        try {
            Metadata metadata = readMetadata(in, flags);
            HeaderSummary summary = metadata.summary();
            int carriageCount = summary.carriageCount();
            List<CrhArchive.CarriageEntry> carriages = new ArrayList<>(Math.min(carriageCount, INITIAL_SMALL_CAP));
            for (int i = 0; i < carriageCount; i++) {
                carriages.add(readCarriage(in, isTypedV31, exact, summary.floorHeight(), migrationCapabilities, missingBlockCounter));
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
            checkAssetLength(assetKind, len);
            // A nested archive has no small per-asset limit. Never allocate from its declared size alone.
            byte[] blob;
            if (assetKind == AssetKind.CRH_ARCHIVE) {
                blob = in.readNBytes(len);
                if (blob.length != len) throw new IOException("Truncated embedded archive");
            } else {
                blob = new byte[len];
                in.readFully(blob);
            }
                AssetHash actual = AssetHash.ofBytes(blob);
                if (!actual.equals(expectedHash)) {
                    throw new IOException("Embedded asset SHA-256 mismatch: expected " + expectedHash + ", got " + actual);
                }
                assets.put(expectedHash, new CrhArchive.EmbeddedAsset(assetKind, blob));
            }

            CrhArchive.TrainState trainState = (flags & FLAG_TRAIN_STATE) != 0
                    ? readTrainState(in)
                    : CrhArchive.TrainState.EMPTY;

            if (in.read() != -1) {
                throw new IOException("Trailing bytes at end of .crh archive body");
            }

            return new CrhArchive(
                    summary.kind(), summary.title(), summary.author(), summary.trainName(),
                    metadata.createdAt(), metadata.modVersion(),
                    carriages.get(0).floorHeight(), carriages, couplings, assets, trainState);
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
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            int[] missingBlockCounter) throws IOException {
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

        Map<Cell, BlockStateData> blocks = readBlockMapWithPalette(in, isTypedV31, migrationCapabilities, missingBlockCounter);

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
                sectionData = readSectionData(in, migrationCapabilities, missingBlockCounter);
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
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            int[] missingBlockCounter) throws IOException {
        int paletteSize = readNonNegativeCount(in, "palette");
        List<BlockStateData> palette = new ArrayList<>(Math.min(paletteSize, INITIAL_COLLECTION_CAP));
        BitSet migratedToAir = migrationCapabilities == null ? null : new BitSet();
        BitSet missingPalette = (migrationCapabilities == null || missingBlockCounter == null) ? null : new BitSet();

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
                    if (missingPalette != null && !isRawAirId(rawBlockId)) {
                        missingPalette.set(i);
                    }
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
                if (missingPalette != null && missingPalette.get(pIdx)) {
                    missingBlockCounter[0]++;
                }
                continue;
            }
            if (blocks.putIfAbsent(cell, palette.get(pIdx)) != null) {
                throw new IOException("Duplicate cell position in carriage blocks: " + cell);
            }
        }
        return blocks;
    }

    private static boolean isRawAirId(String rawBlockId) {
        if (rawBlockId == null || rawBlockId.isBlank()) {
            return false;
        }
        try {
            return BlockId.parse(rawBlockId.trim()).isAir();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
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
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            int[] missingBlockCounter) throws IOException {
        Map<Cell, BlockStateData> blocks = readBlockMapWithPalette(in, true, migrationCapabilities, missingBlockCounter);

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
