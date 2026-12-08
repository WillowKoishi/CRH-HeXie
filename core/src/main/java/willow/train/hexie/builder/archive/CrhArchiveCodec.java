package willow.train.hexie.builder.archive;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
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
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.MountType;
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
    private static final int KNOWN_FLAGS_MASK = FLAG_GZIP | FLAG_CRC32 | FLAG_TYPED_V31;

    /** Marker {@link OpaqueNbtFallback#blockEntityTypeId()} identifying legacy v3.0 UTF-8 block-entity bytes. */
    public static final String LEGACY_V30_BE_MARKER = "hexie:legacy_v3_be";
    /** Attachment kind used when wrapping opaque legacy v3.0 participant section blobs. */
    public static final BlockId LEGACY_V30_SECTION_KIND = BlockId.hexie("legacy_v3_section");

    public static final int MAX_ARCHIVE_BYTES = AssetKind.CRH_ARCHIVE.maxBytes();
    private static final int MAX_DECOMPRESSED_BYTES = 32 * 1024 * 1024;
    private static final int MAX_CARRIAGES = 64;
    private static final int MAX_BLOCKS_PER_CARRIAGE = 131_072;
    private static final int MAX_TOTAL_BLOCKS = 524_288;
    private static final int MAX_PROPERTIES_PER_STATE = 128;
    private static final int MAX_BOGEYS_PER_CARRIAGE = 32;
    private static final int MAX_COUPLERS_PER_CARRIAGE = 16;
    private static final int MAX_SECTIONS_PER_CARRIAGE = 128;
    private static final int MAX_ATTACHMENT_CELLS_PER_SECTION = 65_536;
    private static final int MAX_ATTACHMENTS_PER_CELL = 1_024;
    private static final int MAX_ATTACHMENTS_PER_SECTION = 65_536;
    private static final int MAX_EMBEDDED_ASSETS = 4_096;

    private static final int MAX_TITLE_BYTES = 256;
    private static final int MAX_AUTHOR_BYTES = 128;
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

    private static final int MAX_LEGACY_BE_BYTES = 1024 * 1024;
    private static final int MAX_LEGACY_SECTION_BYTES = OpaqueAttachmentPayload.MAX_BYTES;

    private static final int INITIAL_COLLECTION_CAP = 256;
    private static final int INITIAL_SMALL_CAP = 16;

    private CrhArchiveCodec() {}

    /** Encodes {@code archive} into a GZIP + CRC32 framed {@code .crh} v3.1 strong-typed binary container. */
    public static byte[] encode(CrhArchive archive) throws IOException {
        if (archive == null) {
            throw new IllegalArgumentException("archive is null");
        }
        if (archive.carriages().size() > MAX_CARRIAGES) {
            throw new IOException("Carriage count exceeds limit: " + archive.carriages().size());
        }
        if (archive.couplings().size() > MAX_CARRIAGES * 2) {
            throw new IOException("Coupling count exceeds limit: " + archive.couplings().size());
        }
        if (archive.embeddedAssets().size() > MAX_EMBEDDED_ASSETS) {
            throw new IOException("Embedded asset count exceeds limit: " + archive.embeddedAssets().size());
        }

        // Serialize uncompressed v3.1 typed body
        ByteArrayOutputStream rawBody = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(rawBody)) {
            out.writeByte(archive.kind().wireId());
            writeUtf(out, archive.title(), MAX_TITLE_BYTES);
            writeUtf(out, archive.author(), MAX_AUTHOR_BYTES);
            out.writeLong(archive.createdAtMs());
            writeUtf(out, archive.modVersion(), MAX_MOD_VERSION_BYTES);
            out.writeInt(archive.floorHeight());

            // Carriages
            int totalBlocks = 0;
            out.writeInt(archive.carriages().size());
            for (CrhArchive.CarriageEntry car : archive.carriages()) {
                totalBlocks += car.blocks().size();
                if (totalBlocks > MAX_TOTAL_BLOCKS) {
                    throw new IOException("Total archive block count exceeds limit: " + totalBlocks);
                }
                writeCarriageV31(out, car);
            }

            // Couplings
            out.writeInt(archive.couplings().size());
            for (CrhArchive.CouplingSpec c : archive.couplings()) {
                out.writeInt(c.frontCarriageIndex());
                out.writeInt(c.rearCarriageIndex());
                writeUtf(out, c.kind().name(), MAX_ENUM_BYTES);
            }

            // Embedded deduplicated assets
            long totalAssetBytes = 0L;
            out.writeInt(archive.embeddedAssets().size());
            for (Map.Entry<AssetHash, CrhArchive.EmbeddedAsset> entry : archive.embeddedAssets().entrySet()) {
                AssetKind assetKind = entry.getValue().kind();
                byte[] blob = entry.getValue().bytes();
                if (blob.length <= 0 || blob.length > assetKind.maxBytes()) {
                    throw new IOException("Invalid embedded asset length " + blob.length + " for " + assetKind);
                }
                totalAssetBytes += blob.length;
                if (totalAssetBytes > MAX_DECOMPRESSED_BYTES) {
                    throw new IOException("Total embedded asset bytes exceed limit: " + totalAssetBytes);
                }
                writeUtf(out, entry.getKey().hex(), MAX_HASH_BYTES);
                writeUtf(out, assetKind.name(), MAX_ENUM_BYTES);
                out.writeInt(blob.length);
                out.write(blob);
            }
        }

        byte[] uncompressed = rawBody.toByteArray();
        if (uncompressed.length > MAX_DECOMPRESSED_BYTES) {
            throw new IOException("Uncompressed .crh body exceeds safety bound: "
                    + uncompressed.length + " > " + MAX_DECOMPRESSED_BYTES);
        }

        // Gzip compress payload
        ByteArrayOutputStream gzOut = new ByteArrayOutputStream(Math.min(uncompressed.length, 65_536));
        try (GZIPOutputStream gz = new GZIPOutputStream(gzOut)) {
            gz.write(uncompressed);
        }
        byte[] compressed = gzOut.toByteArray();

        // Wrap with CRH3 header + v3.1 flag + CRC32 trailer
        ByteArrayOutputStream frame = new ByteArrayOutputStream(compressed.length + 14);
        frame.write(MAGIC);
        frame.write(FORMAT_VERSION);
        frame.write(FLAG_GZIP | FLAG_CRC32 | FLAG_TYPED_V31);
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

        if (full.length > MAX_ARCHIVE_BYTES) {
            throw new IOException("Encoded .crh archive exceeds limit: " + full.length + " > " + MAX_ARCHIVE_BYTES);
        }
        return full;
    }

    /**
     * Strictly decodes a {@code .crh} v3.1 (or legacy v3.0) archive container without mutating
     * block states, rejecting checksum mismatches, out-of-bounds counts, malformed payloads,
     * SHA-256 asset mismatches, and trailing bytes.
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

    private static CrhArchive decodeInternal(
            byte[] raw,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        if (raw == null || raw.length < 14) {
            throw new IOException("Truncated .crh archive");
        }
        if (raw.length > MAX_ARCHIVE_BYTES) {
            throw new IOException("Archive exceeds max allowed size: " + raw.length);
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
        boolean isTypedV31 = (flags & FLAG_TYPED_V31) != 0;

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

        int payloadLen;
        byte[] payload;
        try (DataInputStream headerIn = new DataInputStream(new ByteArrayInputStream(raw, 6, raw.length - 6))) {
            payloadLen = headerIn.readInt();
            int available = raw.length - 10 - (hasCrc32 ? 4 : 0);
            if (payloadLen < 0 || payloadLen != available) {
                throw new IOException("Invalid .crh payload length: " + payloadLen + " (available=" + available + ")");
            }
            payload = new byte[payloadLen];
            headerIn.readFully(payload);
        }

        byte[] bodyBytes = hasGzip ? gunzipBounded(payload) : payload;
        if (bodyBytes.length > MAX_DECOMPRESSED_BYTES) {
            throw new IOException("Decompressed .crh archive exceeds safety bound");
        }

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bodyBytes))) {
            CrhArchive.Kind kind = CrhArchive.Kind.fromWireId(in.readUnsignedByte());
            String title = readUtf(in, MAX_TITLE_BYTES);
            String author = readUtf(in, MAX_AUTHOR_BYTES);
            long createdAt = in.readLong();
            String modVersion = readUtf(in, MAX_MOD_VERSION_BYTES);
            int headerFloorHeight = in.readInt();
            if (isTypedV31 && !BogeyTuning.validHeight(headerFloorHeight)) {
                throw new IOException("Header floorHeight out of range [10, 30]: " + headerFloorHeight);
            }
            int normalizedHeaderFloorHeight = CrhArchive.clampFloorHeight(headerFloorHeight);

            int carriageCount = readBoundedCount(in, MAX_CARRIAGES, isTypedV31 ? 53 : 49, "carriages");
            if (carriageCount < 1) {
                throw new IOException("Invalid carriage count in .crh archive: " + carriageCount);
            }
            List<CrhArchive.CarriageEntry> carriages = new ArrayList<>(Math.min(carriageCount, INITIAL_SMALL_CAP));
            int totalBlocks = 0;
            for (int i = 0; i < carriageCount; i++) {
                CrhArchive.CarriageEntry car = readCarriage(
                        in, isTypedV31, normalizedHeaderFloorHeight, migrationCapabilities);
                totalBlocks += car.blocks().size();
                if (totalBlocks > MAX_TOTAL_BLOCKS) {
                    throw new IOException("Total archive block count exceeds limit: " + totalBlocks);
                }
                carriages.add(car);
            }

            int couplingCount = readBoundedCount(in, MAX_CARRIAGES * 2, 12, "couplings");
            List<CrhArchive.CouplingSpec> couplings = new ArrayList<>(Math.min(couplingCount, INITIAL_SMALL_CAP));
            for (int i = 0; i < couplingCount; i++) {
                int front = in.readInt();
                int rear = in.readInt();
                CouplingKind ck = CouplingKind.valueOf(readUtf(in, MAX_ENUM_BYTES));
                couplings.add(new CrhArchive.CouplingSpec(front, rear, ck));
            }

            int assetCount = readBoundedCount(in, MAX_EMBEDDED_ASSETS, 77, "embedded assets");
            Map<AssetHash, CrhArchive.EmbeddedAsset> assets = assetCount == 0
                    ? Map.of()
                    : new LinkedHashMap<>(Math.min(assetCount, INITIAL_COLLECTION_CAP));
            long totalAssetBytes = 0L;
            for (int i = 0; i < assetCount; i++) {
                AssetHash expectedHash = new AssetHash(readUtf(in, MAX_HASH_BYTES));
                if (assets.containsKey(expectedHash)) {
                    throw new IOException("Duplicate embedded asset hash: " + expectedHash);
                }
                AssetKind assetKind = AssetKind.valueOf(readUtf(in, MAX_ENUM_BYTES));
                int len = in.readInt();
                if (len <= 0 || len > assetKind.maxBytes() || len > in.available()) {
                    throw new IOException("Invalid embedded asset length " + len + " for " + assetKind);
                }
                totalAssetBytes += len;
                if (totalAssetBytes > MAX_DECOMPRESSED_BYTES) {
                    throw new IOException("Total embedded asset bytes exceed safety bound: " + totalAssetBytes);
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
                    kind, title, author, createdAt, modVersion,
                    carriages.get(0).floorHeight(), carriages, couplings, assets);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid .crh archive structure: " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Carriage & Palette Serialization (v3.1 Typed + Legacy v3.0 Read Compat)
    // -------------------------------------------------------------------------

    private static void writeCarriageV31(DataOutputStream out, CrhArchive.CarriageEntry car) throws IOException {
        if (car.blocks().size() > MAX_BLOCKS_PER_CARRIAGE) {
            throw new IOException("Carriage block count exceeds limit: " + car.blocks().size());
        }
        if (car.bogeys().size() > MAX_BOGEYS_PER_CARRIAGE) {
            throw new IOException("Carriage bogey count exceeds limit: " + car.bogeys().size());
        }
        if (car.couplers().size() > MAX_COUPLERS_PER_CARRIAGE) {
            throw new IOException("Carriage coupler count exceeds limit: " + car.couplers().size());
        }
        if (car.participantSections().size() > MAX_SECTIONS_PER_CARRIAGE) {
            throw new IOException("Carriage participant section count exceeds limit: "
                    + car.participantSections().size());
        }

        out.writeInt(car.sizeX());
        out.writeInt(car.sizeY());
        out.writeInt(car.sizeZ());
        out.writeDouble(car.halfLengthFront());
        out.writeDouble(car.halfLengthRear());
        out.writeBoolean(car.reversedInConsist());
        out.writeInt(car.floorHeight());

        writeBlockMapWithPalette(out, car.blocks());

        out.writeInt(car.bogeys().size());
        for (CrhArchive.BogeySnapshot b : car.bogeys()) {
            writeUtf(out, b.modelId(), MAX_MODEL_ID_BYTES);
            out.writeDouble(b.longitudinal());
            writeUtf(out, b.mountType().name(), MAX_ENUM_BYTES);
            out.writeDouble(b.localPosition().x());
            out.writeDouble(b.localPosition().y());
            out.writeDouble(b.localPosition().z());
            out.writeDouble(b.lateralLimit());
            out.writeBoolean(b.reversed());
        }

        out.writeInt(car.couplers().size());
        for (CrhArchive.CouplerSnapshot c : car.couplers()) {
            writeUtf(out, c.facing().name(), MAX_FACING_BYTES);
            out.writeDouble(c.pivotLocal().x());
            out.writeDouble(c.pivotLocal().y());
            out.writeDouble(c.pivotLocal().z());
            out.writeDouble(c.axisX());
            out.writeDouble(c.axisZ());
            writeUtf(out, c.couplingKind().name(), MAX_ENUM_BYTES);
            out.writeDouble(c.reachMeters());
            writeUtf(out, c.profileId(), MAX_PROFILE_ID_BYTES);
        }

        out.writeInt(car.participantSections().size());
        for (Map.Entry<String, ArchiveParticipant.SectionData> sec : car.participantSections().entrySet()) {
            writeUtf(out, sec.getKey(), MAX_SECTION_ID_BYTES);
            writeSectionData(out, sec.getValue());
        }
    }

    private static CrhArchive.CarriageEntry readCarriage(
            DataInputStream in,
            boolean isTypedV31,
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

        int bogeyCount = readBoundedCount(in, MAX_BOGEYS_PER_CARRIAGE, 49, "bogeys");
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

        int couplerCount = readBoundedCount(in, MAX_COUPLERS_PER_CARRIAGE, 60, "couplers");
        List<CrhArchive.CouplerSnapshot> couplers = new ArrayList<>(Math.min(couplerCount, INITIAL_SMALL_CAP));
        for (int i = 0; i < couplerCount; i++) {
            CouplingFacing facing = CouplingFacing.valueOf(readUtf(in, MAX_FACING_BYTES));
            Point3 pivot = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
            double axisX = in.readDouble();
            double axisZ = in.readDouble();
            CouplingKind ck = CouplingKind.valueOf(readUtf(in, MAX_ENUM_BYTES));
            double reach = in.readDouble();
            String profileId = readUtf(in, MAX_PROFILE_ID_BYTES);
            couplers.add(new CrhArchive.CouplerSnapshot(facing, pivot, axisX, axisZ, ck, reach, profileId));
        }

        int secCount = readBoundedCount(in, MAX_SECTIONS_PER_CARRIAGE, isTypedV31 ? 20 : 8, "participant sections");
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
                carFloorHeight, blocks, bogeys, couplers, sections);
    }

    private static void writeBlockMapWithPalette(DataOutputStream out, Map<Cell, BlockStateData> blocks)
            throws IOException {
        if (blocks.size() > MAX_BLOCKS_PER_CARRIAGE) {
            throw new IOException("Block count exceeds limit: " + blocks.size());
        }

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
            Map<String, String> props = s.properties();
            if (props.size() > MAX_PROPERTIES_PER_STATE) {
                throw new IOException("Blockstate property count exceeds limit: " + props.size());
            }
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
        int paletteSize = readBoundedCount(in, MAX_BLOCKS_PER_CARRIAGE, isTypedV31 ? 9 : 12, "palette");
        List<BlockStateData> palette = new ArrayList<>(Math.min(paletteSize, INITIAL_COLLECTION_CAP));
        boolean[] migratedToAir = migrationCapabilities == null ? null : new boolean[paletteSize];

        for (int i = 0; i < paletteSize; i++) {
            String rawBlockId = readUtf(in, MAX_BLOCK_ID_BYTES);
            int propCount = readBoundedCount(in, MAX_PROPERTIES_PER_STATE, 8, "blockstate properties");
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
                    migratedToAir[i] = true;
                }
            }
        }

        int blockCount = readBoundedCount(in, MAX_BLOCKS_PER_CARRIAGE, 16, "blocks");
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
            if (migratedToAir != null && migratedToAir[pIdx]) {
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
        if (attachments.size() > MAX_ATTACHMENT_CELLS_PER_SECTION) {
            throw new IOException("Section attachment cell count exceeds limit: " + attachments.size());
        }
        out.writeInt(attachments.size());
        int totalAttachments = 0;
        for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
            Cell cell = entry.getKey();
            List<AttachmentData> list = entry.getValue();
            if (list.size() > MAX_ATTACHMENTS_PER_CELL) {
                throw new IOException("Cell attachment count exceeds limit: " + list.size());
            }
            totalAttachments += list.size();
            if (totalAttachments > MAX_ATTACHMENTS_PER_SECTION) {
                throw new IOException("Section total attachment count exceeds limit: " + totalAttachments);
            }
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
        if (refs.size() > MAX_EMBEDDED_ASSETS) {
            throw new IOException("Section referenced asset count exceeds limit: " + refs.size());
        }
        out.writeInt(refs.size());
        for (AssetHash hash : refs) {
            writeUtf(out, hash.hex(), MAX_HASH_BYTES);
        }
    }

    private static ArchiveParticipant.SectionData readSectionData(
            DataInputStream in,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        Map<Cell, BlockStateData> blocks = readBlockMapWithPalette(in, true, migrationCapabilities);

        int attCellCount = readBoundedCount(in, MAX_ATTACHMENT_CELLS_PER_SECTION, 16, "section attachment cells");
        Map<Cell, List<AttachmentData>> attachments = attCellCount == 0
                ? Map.of()
                : new LinkedHashMap<>(Math.min(attCellCount, INITIAL_COLLECTION_CAP));
        Set<Cell> seenAttCells = attCellCount == 0
                ? Set.of()
                : new LinkedHashSet<>(Math.min(attCellCount, INITIAL_COLLECTION_CAP));
        int totalAttachments = 0;
        for (int i = 0; i < attCellCount; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            if (!seenAttCells.add(cell)) {
                throw new IOException("Duplicate attachment cell in section: " + cell);
            }
            int attCount = readBoundedCount(in, MAX_ATTACHMENTS_PER_CELL, 21, "cell attachments");
            totalAttachments += attCount;
            if (totalAttachments > MAX_ATTACHMENTS_PER_SECTION) {
                throw new IOException("Section total attachment count exceeds limit: " + totalAttachments);
            }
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

        int refCount = readBoundedCount(in, MAX_EMBEDDED_ASSETS, 68, "section referenced assets");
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
    // Bounded Decompression & Primitive I/O Helpers
    // -------------------------------------------------------------------------

    private static byte[] gunzipBounded(byte[] gzBytes) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(gzBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream(4096)) {
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = gz.read(buf)) >= 0) {
                total += n;
                if (total > MAX_DECOMPRESSED_BYTES) {
                    throw new IOException("Decompressed .crh archive exceeds safety bound");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static boolean readBooleanStrict(DataInputStream in, String field) throws IOException {
        int raw = in.readUnsignedByte();
        if (raw == 0) return false;
        if (raw == 1) return true;
        throw new IOException("Invalid boolean byte for " + field + ": 0x" + Integer.toHexString(raw));
    }

    private static int readBoundedCount(
            DataInputStream in, int maxCount, int minBytesPerEntry, String label) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > maxCount) {
            throw new IOException("Invalid " + label + " count: " + count + " (max=" + maxCount + ")");
        }
        long requiredBytes = (long) count * (long) minBytesPerEntry;
        if (requiredBytes > in.available()) {
            throw new IOException("Truncated .crh archive: " + label + " claims " + count
                    + " entries requiring at least " + requiredBytes
                    + " bytes, but only " + in.available() + " bytes remain");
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
        if (len < 0 || len > maxBytes || len > in.available()) {
            throw new IOException("String byte length out of range: " + len
                    + " (max=" + maxBytes + ", remaining=" + in.available() + ")");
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
        if (len < 0 || len > maxBytes || len > in.available()) {
            throw new IOException("Invalid " + label + " length: " + len
                    + " (max=" + maxBytes + ", remaining=" + in.available() + ")");
        }
        if (len == 0) {
            return new byte[0];
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return bytes;
    }
}
