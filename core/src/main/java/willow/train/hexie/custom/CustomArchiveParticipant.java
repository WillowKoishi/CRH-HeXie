package willow.train.hexie.custom;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.asset.HxmbHeader;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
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
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerTransform;
import willow.train.hexie.custom.workbench.WorkbenchTransform;

/**
 * Z9-B pure strong-typed API-4 {@link ArchiveParticipant} ({@code "hexie:custom"}) covering all 4
 * HeXie custom carriage systems: Free Paint (6-face panels &amp; 9-slot roofs), Free Place
 * (3-axis Euler furniture/equipment), Model Workbench (hierarchical scenes, keyframed doors, and
 * relative cross-block colliders), and Free Stickers (6-face parametric windows &amp; image decals).
 *
 * <p><strong>Architectural invariants (Z0-C01 + Z9B-C12):</strong>
 * <ul>
 *   <li>Operates 100% on Z0 strong-typed {@link BlockStateData} ({@link CellPayload}),
 *       {@link AttachmentData} ({@link StickerAttachmentPayload}), {@link AssetHash}, and
 *       {@link ArchiveParticipant.SectionData} — zero string serialization and zero regex mutation.</li>
 *   <li>Delegates all horizontal 90-degree rotations and mirrors directly to
 *       {@link WorkbenchTransform}, {@link FreePlaceCellData}, and {@link StickerTransform}, NEVER
 *       synthesizing a {@code STATIC} wrapper group around rotated workbench roots (preserving
 *       {@code DOOR} root types, multi-turn keyframes, anchor-space collision boxes, and relative
 *       collider offsets across full {@code [-12, +13]}).</li>
 *   <li>Collects direct paint, decal, mesh, and texture SHA-256 {@link AssetHash}es plus optional
 *       transitive material texture hashes embedded inside GZIP {@code HXMB} mesh blobs.</li>
 * </ul>
 */
public final class CustomArchiveParticipant implements ArchiveParticipant {

    public static final String SECTION_ID = "hexie:custom";

    public static final BlockId FREE_PAINT_PANEL_BLOCK_ID = BlockId.hexie("free_paint_panel");
    public static final BlockId FREE_PAINT_ROOF_BLOCK_ID = BlockId.hexie("free_paint_roof");
    public static final BlockId FREE_PAINT_OMNI_BLOCK_ID = BlockId.hexie("free_paint_omni");
    public static final BlockId FREE_PLACE_BLOCK_ID = BlockId.hexie("free_place");
    public static final BlockId MODEL_WORKBENCH_BLOCK_ID = BlockId.hexie("model_workbench");
    public static final BlockId MODEL_WORKBENCH_COLLIDER_BLOCK_ID = BlockId.hexie("model_workbench_collider");
    public static final BlockId STICKER_ATTACHMENT_KIND = AttachmentData.KIND_STICKER;

    /** Magic header ({@code "HXCS"}) and format version for optional binary section persistence. */
    public static final int SECTION_BINARY_MAGIC = 0x48584353;
    public static final int SECTION_BINARY_VERSION = 2;

    public static final int MAX_SECTION_BLOCKS = 65_536;
    public static final int MAX_SECTION_ATTACHMENT_CELLS = 65_536;
    public static final int MAX_ATTACHMENTS_PER_CELL = 256;
    public static final int MAX_SECTION_ASSETS = 65_536;
    public static final int MAX_PROPERTIES_PER_BLOCK = 64;
    private static final int MAX_ID_UTF_BYTES = 256;

    private final Function<AssetHash, Optional<byte[]>> meshBlobResolver;

    /** Default constructor used by {@code HexieCore} registry bootstrap (direct payload/attachment assets). */
    public CustomArchiveParticipant() {
        this((Function<AssetHash, Optional<byte[]>>) null);
    }

    /**
     * Creates a participant with an optional {@code HXMB} mesh blob resolver so {@link #collectAssets}
     * and {@link #extract} also harvest transitive material texture {@link AssetHash}es embedded inside
     * imported workbench meshes.
     */
    public CustomArchiveParticipant(Function<AssetHash, Optional<byte[]>> meshBlobResolver) {
        this.meshBlobResolver = meshBlobResolver;
    }

    /** Convenience constructor reading transitive workbench mesh blobs directly from a {@link ContentAssetStore}. */
    public CustomArchiveParticipant(ContentAssetStore assetStore) {
        this(assetStore == null ? null : hash -> readAssetBestEffort(assetStore, hash));
    }

    @Override
    public String id() {
        return SECTION_ID;
    }

    // =========================================================================
    // Ownership Predicates
    // =========================================================================

    public static boolean isCustomCellPayload(CellPayload payload) {
        return payload instanceof FreePaintPanelCellData
                || payload instanceof FreePaintRoofCellData
                || payload instanceof FreePaintOmniCellData
                || payload instanceof FreePlaceCellData
                || payload instanceof ModelWorkbenchCellData
                || payload instanceof WorkbenchColliderCellData;
    }

    public static boolean isCustomBlockId(BlockId blockId) {
        if (blockId == null) return false;
        return FREE_PAINT_PANEL_BLOCK_ID.equals(blockId)
                || FREE_PAINT_ROOF_BLOCK_ID.equals(blockId)
                || FREE_PAINT_OMNI_BLOCK_ID.equals(blockId)
                || FREE_PLACE_BLOCK_ID.equals(blockId)
                || MODEL_WORKBENCH_BLOCK_ID.equals(blockId)
                || MODEL_WORKBENCH_COLLIDER_BLOCK_ID.equals(blockId);
    }

    public static boolean isCustomBlockState(BlockStateData state) {
        if (state == null || state.isAir()) {
            return false;
        }
        return state.payload().filter(CustomArchiveParticipant::isCustomCellPayload).isPresent()
                || isCustomBlockId(state.blockId());
    }

    public static boolean isCustomAttachment(AttachmentData attachment) {
        return attachment != null
                && (STICKER_ATTACHMENT_KIND.equals(attachment.kind())
                || attachment.payload() instanceof StickerAttachmentPayload);
    }

    // =========================================================================
    // API-4: Asset Collection, Extraction, and Expansion
    // =========================================================================

    @Override
    public Set<AssetHash> collectAssets(AssetContext context) {
        return collectAssets(context, meshBlobResolver);
    }

    /** Collects all custom asset hashes from {@code context}, optionally harvesting transitive mesh textures. */
    public static Set<AssetHash> collectAssets(
            AssetContext context,
            Function<AssetHash, Optional<byte[]>> meshBlobResolver) {
        Objects.requireNonNull(context, "context");
        Set<AssetHash> out = new LinkedHashSet<>();

        for (BlockStateData state : context.blocks().values()) {
            if (!isCustomBlockState(state)) {
                continue;
            }
            out.addAll(state.referencedAssets());
            if (meshBlobResolver != null) {
                Optional<ModelWorkbenchCellData> wbOpt = state.payloadAs(ModelWorkbenchCellData.class);
                if (wbOpt.isPresent()) {
                    collectTransitiveWorkbenchTextures(wbOpt.get(), meshBlobResolver, out);
                }
            }
        }

        for (List<AttachmentData> list : context.attachments().values()) {
            for (AttachmentData att : list) {
                if (isCustomAttachment(att)) {
                    out.addAll(att.referencedAssets());
                }
            }
        }

        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    /** Convenience overload harvesting direct + transitive custom assets using {@link ContentAssetStore}. */
    public static Set<AssetHash> collectAssets(AssetContext context, ContentAssetStore assetStore) {
        return collectAssets(context, assetStore == null ? null : hash -> readAssetBestEffort(assetStore, hash));
    }

    /** Harvests valid SHA-256 material texture hashes referenced inside {@code HXMB} mesh blobs of {@code workbench}. */
    public static Set<AssetHash> collectTransitiveWorkbenchTextures(
            ModelWorkbenchCellData workbench,
            Function<AssetHash, Optional<byte[]>> meshBlobResolver) {
        if (workbench == null || meshBlobResolver == null || workbench.isEmpty()) {
            return Set.of();
        }
        Set<AssetHash> out = new LinkedHashSet<>();
        collectTransitiveWorkbenchTextures(workbench, meshBlobResolver, out);
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    @Override
    public SectionData extract(ExtractContext context) {
        Objects.requireNonNull(context, "context");

        int invSteps = context.inverseCwSteps();
        StickerTransform.Rotation90 invRot = StickerTransform.Rotation90.fromQuarterTurns(invSteps);

        Set<Cell> candidateCells = new LinkedHashSet<>(
                context.relativeCells().size() + context.canonicalBlocks().size());
        candidateCells.addAll(context.relativeCells());
        candidateCells.addAll(context.canonicalBlocks().keySet());

        Map<Cell, BlockStateData> customBlocks = new LinkedHashMap<>();
        Set<AssetHash> extraAssets = new LinkedHashSet<>();

        for (Cell rel : candidateCells) {
            Cell worldCell = context.toWorldCell(rel);
            BlockStateData sourceState = context.sourceSpace().getBlock(worldCell);
            BlockStateData canonicalState = null;

            if (sourceState != null && isCustomBlockState(sourceState)) {
                canonicalState = rotateCustomBlockCW(sourceState, invSteps);
            } else {
                BlockStateData preCanonical = context.canonicalBlocks().get(rel);
                if (preCanonical != null && isCustomBlockState(preCanonical)) {
                    canonicalState = preCanonical;
                }
            }

            if (canonicalState == null) {
                continue;
            }

            Optional<ModelWorkbenchCellData> wbOpt = canonicalState.payloadAs(ModelWorkbenchCellData.class);
            if (wbOpt.isPresent()) {
                ModelWorkbenchCellData wb = wbOpt.get();
                validateWorkbenchDepth(wb);
                if (meshBlobResolver != null) {
                    collectTransitiveWorkbenchTextures(wb, meshBlobResolver, extraAssets);
                }
            }

            customBlocks.put(rel, canonicalState);
        }

        Map<Cell, List<AttachmentData>> canonicalAtts = new LinkedHashMap<>();
        Set<UUID> seenAttachmentIds = new HashSet<>();

        for (Cell rel : context.relativeCells()) {
            Cell worldCell = context.toWorldCell(rel);
            Collection<AttachmentData> atts = context.sourceSpace().attachmentsAt(worldCell);
            if (atts == null || atts.isEmpty()) {
                continue;
            }
            for (AttachmentData att : atts) {
                if (!isCustomAttachment(att) || !seenAttachmentIds.add(att.attachmentId())) {
                    continue;
                }
                AttachmentData canonical = toCanonicalAttachment(att, worldCell, invRot, rel);
                canonicalAtts.computeIfAbsent(rel, k -> new ArrayList<>(2)).add(canonical);
            }
        }

        for (BlockSpace.TouchingAttachment ta : context.outsideTouchingAttachments()) {
            AttachmentData att = ta.attachment();
            if (!isCustomAttachment(att) || !seenAttachmentIds.add(att.attachmentId())) {
                continue;
            }
            Cell hostWorld = ta.hostCell();
            Cell canonicalHost = context.toLocalCell(hostWorld);
            AttachmentData canonical = toCanonicalAttachment(att, hostWorld, invRot, canonicalHost);
            canonicalAtts.computeIfAbsent(canonicalHost, k -> new ArrayList<>(2)).add(canonical);
        }

        if (customBlocks.isEmpty() && canonicalAtts.isEmpty() && extraAssets.isEmpty()) {
            return SectionData.EMPTY;
        }
        return new SectionData(customBlocks, canonicalAtts, extraAssets);
    }

    @Override
    public void expand(ExpandContext context, SectionData section) {
        Objects.requireNonNull(context, "context");
        if (section == null || !section.hasEntries()) {
            return;
        }

        BlockSpace targetSpace = context.targetSpace();
        int cwSteps = context.cwSteps();
        StickerTransform.Rotation90 targetRot = StickerTransform.Rotation90.fromQuarterTurns(cwSteps);
        BlockSpace.WriteMode writeMode = context.writeMode();
        boolean mintNewIds = context.mintNewAttachmentIds();
        // Layouts are local to one carriage. Expanding two copies in the same consist must
        // allocate different groups, while seats, racks and windows in one copy share the map.
        Map<UUID, UUID> layoutCopies = new LinkedHashMap<>();

        targetSpace.runBulkStructureEdit(() -> {
            for (Map.Entry<Cell, BlockStateData> entry : section.blocks().entrySet()) {
                BlockStateData canonicalState = entry.getValue();
                if (!isCustomBlockState(canonicalState)) {
                    continue;
                }
                Optional<ModelWorkbenchCellData> wbOpt = canonicalState.payloadAs(ModelWorkbenchCellData.class);
                if (wbOpt.isPresent()) {
                    validateWorkbenchDepth(wbOpt.get());
                }
                Cell dst = context.toWorldCell(entry.getKey());
                if (!targetSpace.inBounds(dst)) {
                    continue;
                }
                BlockStateData targetState = rotateCustomBlockCW(canonicalState, cwSteps);
                if (mintNewIds && targetState.payload().orElse(null) instanceof FreePlaceCellData f && f.member() != null) {
                    targetState = targetState.withPayload(f.withMember(f.member().copy(layoutCopies)));
                }
                if (!targetState.equals(targetSpace.getBlock(dst))) {
                    targetSpace.setBlock(dst, targetState, writeMode);
                }
            }

            for (Map.Entry<Cell, List<AttachmentData>> entry : section.attachments().entrySet()) {
                Cell dst = context.toWorldCell(entry.getKey());
                if (!targetSpace.inBounds(dst)) {
                    continue;
                }
                for (AttachmentData att : entry.getValue()) {
                    if (!isCustomAttachment(att)) {
                        continue;
                    }
                    AttachmentData targetAtt = transformCustomAttachment(
                            att, targetRot, StickerTransform.MirrorAxis.NONE, dst);
                    if (mintNewIds) {
                        targetAtt = targetAtt.payload() instanceof StickerAttachmentPayload s && s.member() != null
                                ? targetAtt.copy(layoutCopies) : context.copies().copy(targetAtt);
                    }
                    targetSpace.putAttachment(dst, targetAtt);
                }
            }
        });
    }

    // =========================================================================
    // Pure Strong-Typed Spatial Transforms (Rotate & Mirror — Zero SNBT)
    // =========================================================================

    /**
     * Rotates a custom block state and its strong-typed {@link CellPayload} clockwise by {@code cwSteps * 90°}
     * around block horizontal center {@code (0.5, y, 0.5)}.
     *
     * <p>Routes {@link ModelWorkbenchCellData} and {@link WorkbenchColliderCellData} directly through
     * {@link WorkbenchTransform#rotate} (preserving {@code DOOR} roots, multi-turn keyframes, anchor-space
     * collision boxes, and relative {@code anchorOffset} with zero synthetic wrapper group) and
     * {@link FreePlaceCellData} through {@link FreePlaceCellData#rotateCW(int)} (preserving arbitrary
     * pack {@code modelId}s losslessly).
     */
    public static BlockStateData rotateCustomBlockCW(BlockStateData state, int cwSteps) {
        Objects.requireNonNull(state, "state");
        int s = ArchiveParticipant.normalizeCwSteps(cwSteps);
        if (s == 0) {
            return state;
        }
        if (state.payload().isPresent()) {
            CellPayload raw = state.payload().get();
            if (raw instanceof ModelWorkbenchCellData wb) {
                BlockStateData propsRotated = state.withoutPayload().rotateCW(s);
                return propsRotated.withPayload(WorkbenchTransform.rotate(wb, s));
            }
            if (raw instanceof WorkbenchColliderCellData col) {
                BlockStateData propsRotated = state.withoutPayload().rotateCW(s);
                return propsRotated.withPayload(WorkbenchTransform.rotate(col, s));
            }
            if (raw instanceof FreePlaceCellData fp) {
                BlockStateData propsRotated = state.withoutPayload().rotateCW(s);
                return propsRotated.withPayload(fp.rotateCW(s));
            }
            if (raw instanceof FreePaintPanelCellData || raw instanceof FreePaintRoofCellData
                    || raw instanceof FreePaintOmniCellData) {
                // Panel, roof & omni payloads are stored in facing-local coordinates; rotating blockstate properties suffices.
                return state.rotateCW(s);
            }
        }
        return state.rotateCW(s);
    }

    /**
     * Mirrors a custom block state and its strong-typed {@link CellPayload} horizontally across
     * {@code mirror} ({@code LEFT_RIGHT} flips Z; {@code FRONT_BACK} flips X) around {@code (0.5, y, 0.5)}.
     */
    public static BlockStateData mirrorCustomBlock(BlockStateData state, StickerTransform.MirrorAxis mirror) {
        Objects.requireNonNull(state, "state");
        if (mirror == null || mirror == StickerTransform.MirrorAxis.NONE) {
            return state;
        }
        BlockStateData mirroredProps = mirrorBlockProperties(state, mirror);
        if (state.payload().isEmpty()) {
            return mirroredProps;
        }
        CellPayload raw = state.payload().get();
        if (raw instanceof ModelWorkbenchCellData wb) {
            return mirroredProps.withPayload(WorkbenchTransform.mirror(wb, toWorkbenchMirror(mirror)));
        }
        if (raw instanceof WorkbenchColliderCellData col) {
            return mirroredProps.withPayload(WorkbenchTransform.mirror(col, toWorkbenchMirror(mirror)));
        }
        if (raw instanceof FreePlaceCellData fp) {
            return mirroredProps.withPayload(fp.transform(toFreePlaceCellMirror(mirror), 0));
        }
        return mirroredProps;
    }

    /**
     * Applies horizontal {@code mirror} FIRST, then clockwise Y-rotation {@code rot} (matching Minecraft
     * {@code StructureTemplate}, {@link FreePlaceCellData}, {@link WorkbenchTransform}, and {@link StickerTransform}).
     */
    public static BlockStateData transformCustomBlock(
            BlockStateData state,
            StickerTransform.MirrorAxis mirror,
            StickerTransform.Rotation90 rot) {
        Objects.requireNonNull(state, "state");
        BlockStateData mirrored = mirrorCustomBlock(state, mirror);
        int steps = rot == null ? 0 : rot.quarterTurns();
        return rotateCustomBlockCW(mirrored, steps);
    }

    /**
     * Transforms a custom attachment (applying {@code mirror} FIRST, then CW {@code rot}) and anchors
     * the result at {@code targetAnchorCell}.
     */
    public static AttachmentData transformCustomAttachment(
            AttachmentData attachment,
            StickerTransform.Rotation90 rot,
            StickerTransform.MirrorAxis mirror,
            Cell targetAnchorCell) {
        Objects.requireNonNull(attachment, "attachment");
        StickerTransform.Rotation90 r = rot == null ? StickerTransform.Rotation90.NONE : rot;
        StickerTransform.MirrorAxis m = mirror == null ? StickerTransform.MirrorAxis.NONE : mirror;

        if (attachment.payload() instanceof StickerAttachmentPayload payload) {
            StickerEntry entry = StickerEntry.fromAttachmentPayload(payload);
            Cell anchor = targetAnchorCell == null ? entry.anchorCell() : targetAnchorCell;
            StickerEntry transformed = StickerTransform.transform(entry, r, m, anchor);
            StickerAttachmentPayload nextPayload = transformed.toAttachmentPayload();
            if (attachment.attachmentId().equals(nextPayload.id())
                    && STICKER_ATTACHMENT_KIND.equals(attachment.kind())) {
                return AttachmentData.sticker(nextPayload);
            }
            return new AttachmentData(attachment.attachmentId(), attachment.kind(), nextPayload);
        }
        return targetAnchorCell == null
                ? attachment.rotateCW(r.quarterTurns())
                : attachment.rotateCW(r.quarterTurns(), targetAnchorCell);
    }

    /**
     * Transforms an entire canonical {@link SectionData} by applying {@code mirror} FIRST, then CW {@code rot}
     * around origin {@code (0, 0, 0)}.
     */
    public static SectionData transformSection(
            SectionData section,
            StickerTransform.Rotation90 rot,
            StickerTransform.MirrorAxis mirror) {
        Objects.requireNonNull(section, "section");
        StickerTransform.Rotation90 r = rot == null ? StickerTransform.Rotation90.NONE : rot;
        StickerTransform.MirrorAxis m = mirror == null ? StickerTransform.MirrorAxis.NONE : mirror;
        if ((r == StickerTransform.Rotation90.NONE && m == StickerTransform.MirrorAxis.NONE) || !section.hasEntries()) {
            return section;
        }

        Map<Cell, BlockStateData> nextBlocks = new LinkedHashMap<>(section.blocks().size());
        for (Map.Entry<Cell, BlockStateData> entry : section.blocks().entrySet()) {
            Cell dstCell = StickerTransform.transformCell(entry.getKey(), r, m);
            nextBlocks.put(dstCell, transformCustomBlock(entry.getValue(), m, r));
        }

        Map<Cell, List<AttachmentData>> nextAtts = new LinkedHashMap<>(section.attachments().size());
        for (Map.Entry<Cell, List<AttachmentData>> entry : section.attachments().entrySet()) {
            Cell dstCell = StickerTransform.transformCell(entry.getKey(), r, m);
            List<AttachmentData> transformedList = new ArrayList<>(entry.getValue().size());
            for (AttachmentData att : entry.getValue()) {
                transformedList.add(transformCustomAttachment(att, r, m, dstCell));
            }
            nextAtts.put(dstCell, transformedList);
        }

        return new SectionData(nextBlocks, nextAtts, section.referencedAssets());
    }

    /** Enforces the exact {@link ModelWorkbenchCellData.WorkbenchNode#MAX_DEPTH} nesting cap (12). */
    public static void validateWorkbenchDepth(ModelWorkbenchCellData workbench) {
        if (workbench == null || workbench.isEmpty()) {
            return;
        }
        for (ModelWorkbenchCellData.WorkbenchNode root : workbench.roots()) {
            validateWorkbenchNodeDepth(root, 0);
        }
    }

    // =========================================================================
    // Pure Strong-Typed Binary Codec for SectionData (Zero SNBT)
    // =========================================================================

    /** Encodes a strong-typed {@link SectionData} into a deterministic, length-bounded binary stream. */
    public static byte[] encodeSection(SectionData section) throws IOException {
        Objects.requireNonNull(section, "section");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeSection(out, section);
        }
        return baos.toByteArray();
    }

    /** Decodes a binary stream produced by {@link #encodeSection(SectionData)} with strict pre-allocation guards. */
    public static SectionData decodeSection(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IOException("Empty CustomArchiveParticipant section buffer");
        }
        ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
        try (DataInputStream in = new DataInputStream(bais)) {
            SectionData section = readSection(in);
            int trailing = bais.available();
            if (trailing != 0) {
                throw new IOException("Unexpected trailing " + trailing
                        + " byte(s) in CustomArchiveParticipant section");
            }
            return section;
        }
    }

    public static void writeSection(DataOutput out, SectionData section) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(section, "section");
        out.writeInt(SECTION_BINARY_MAGIC);
        out.writeByte(SECTION_BINARY_VERSION);

        Map<Cell, BlockStateData> blocks = section.blocks();
        if (blocks.size() > MAX_SECTION_BLOCKS) {
            throw new IOException("Section block count exceeds cap " + MAX_SECTION_BLOCKS + ": " + blocks.size());
        }
        out.writeInt(blocks.size());
        for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
            writeUtf(out, state.blockId().namespace(), MAX_ID_UTF_BYTES);
            writeUtf(out, state.blockId().path(), MAX_ID_UTF_BYTES);
            Map<String, String> props = state.properties();
            if (props.size() > MAX_PROPERTIES_PER_BLOCK) {
                throw new IOException("Block property count exceeds cap " + MAX_PROPERTIES_PER_BLOCK + ": " + props.size());
            }
            out.writeInt(props.size());
            for (Map.Entry<String, String> pe : props.entrySet()) {
                writeUtf(out, pe.getKey(), MAX_ID_UTF_BYTES);
                writeUtf(out, pe.getValue(), MAX_ID_UTF_BYTES);
            }
            CellPayloadBinaryCodec.writeOptional(out, state.payload());
        }

        Map<Cell, List<AttachmentData>> attachments = section.attachments();
        if (attachments.size() > MAX_SECTION_ATTACHMENT_CELLS) {
            throw new IOException("Section attachment cell count exceeds cap "
                    + MAX_SECTION_ATTACHMENT_CELLS + ": " + attachments.size());
        }
        out.writeInt(attachments.size());
        for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
            Cell cell = entry.getKey();
            List<AttachmentData> list = entry.getValue();
            if (list.size() > MAX_ATTACHMENTS_PER_CELL) {
                throw new IOException("Attachments per cell exceed cap " + MAX_ATTACHMENTS_PER_CELL + ": " + list.size());
            }
            out.writeInt(cell.x());
            out.writeInt(cell.y());
            out.writeInt(cell.z());
            out.writeInt(list.size());
            for (AttachmentData att : list) {
                out.writeLong(att.attachmentId().getMostSignificantBits());
                out.writeLong(att.attachmentId().getLeastSignificantBits());
                writeUtf(out, att.kind().namespace(), MAX_ID_UTF_BYTES);
                writeUtf(out, att.kind().path(), MAX_ID_UTF_BYTES);
                CellPayloadBinaryCodec.writeAttachment(out, att.payload());
            }
        }

        Set<AssetHash> assets = section.referencedAssets();
        if (assets.size() > MAX_SECTION_ASSETS) {
            throw new IOException("Section referencedAssets count exceeds cap " + MAX_SECTION_ASSETS + ": " + assets.size());
        }
        out.writeInt(assets.size());
        for (AssetHash hash : assets) {
            writeUtf(out, hash.hex(), 80);
        }
    }

    public static SectionData readSection(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int magic = in.readInt();
        if (magic != SECTION_BINARY_MAGIC) {
            throw new IOException("Invalid CustomArchiveParticipant section magic: 0x" + Integer.toHexString(magic));
        }
        int version = in.readUnsignedByte();
        if (version != SECTION_BINARY_VERSION) {
            throw new IOException("Unsupported CustomArchiveParticipant section version: " + version
                    + " (expected " + SECTION_BINARY_VERSION + ")");
        }

        int blockCount = readBoundedCount(in, MAX_SECTION_BLOCKS, "section blocks");
        Map<Cell, BlockStateData> blocks = new LinkedHashMap<>(Math.min(blockCount, 256));
        for (int i = 0; i < blockCount; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            BlockId blockId = readBlockId(in);
            int propCount = readBoundedCount(in, MAX_PROPERTIES_PER_BLOCK, "block properties");
            Map<String, String> props = propCount == 0 ? Map.of() : new LinkedHashMap<>(Math.min(propCount, 16));
            for (int p = 0; p < propCount; p++) {
                String k = readUtf(in, MAX_ID_UTF_BYTES);
                String v = readUtf(in, MAX_ID_UTF_BYTES);
                props.put(k, v);
            }
            Optional<CellPayload> payload = CellPayloadBinaryCodec.readOptional(in);
            if (payload.isPresent() && payload.get() instanceof ModelWorkbenchCellData wb) {
                try {
                    validateWorkbenchDepth(wb);
                } catch (IllegalArgumentException e) {
                    throw new IOException(e.getMessage(), e);
                }
            }
            blocks.put(cell, new BlockStateData(blockId, props, payload));
        }

        int attCellCount = readBoundedCount(in, MAX_SECTION_ATTACHMENT_CELLS, "section attachment cells");
        Map<Cell, List<AttachmentData>> attachments = new LinkedHashMap<>(Math.min(attCellCount, 256));
        for (int i = 0; i < attCellCount; i++) {
            Cell cell = new Cell(in.readInt(), in.readInt(), in.readInt());
            int count = readBoundedCount(in, MAX_ATTACHMENTS_PER_CELL, "cell attachments");
            List<AttachmentData> list = new ArrayList<>(Math.min(count, 16));
            for (int a = 0; a < count; a++) {
                UUID id = new UUID(in.readLong(), in.readLong());
                BlockId kind = readBlockId(in);
                var payload = CellPayloadBinaryCodec.readAttachment(in);
                list.add(new AttachmentData(id, kind, payload));
            }
            if (!list.isEmpty()) {
                attachments.put(cell, list);
            }
        }

        int assetCount = readBoundedCount(in, MAX_SECTION_ASSETS, "section referenced assets");
        Set<AssetHash> assets = new LinkedHashSet<>(Math.min(assetCount, 256));
        for (int i = 0; i < assetCount; i++) {
            String hex = readUtf(in, 80);
            if (!AssetHash.isValidHex(hex)) {
                throw new IOException("Invalid AssetHash in section: " + hex);
            }
            assets.add(new AssetHash(hex));
        }

        if (blocks.isEmpty() && attachments.isEmpty() && assets.isEmpty()) {
            return SectionData.EMPTY;
        }
        try {
            return new SectionData(blocks, attachments, assets);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid CustomArchiveParticipant section data: " + e.getMessage(), e);
        }
    }

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    private static AttachmentData toCanonicalAttachment(
            AttachmentData sourceAtt,
            Cell alignedWorldCell,
            StickerTransform.Rotation90 invRot,
            Cell canonicalTargetCell) {
        if (sourceAtt.payload() instanceof StickerAttachmentPayload payload) {
            StickerEntry entry = StickerEntry.fromAttachmentPayload(payload);
            if (!entry.anchorCell().equals(alignedWorldCell)) {
                entry = StickerTransform.reanchor(entry, alignedWorldCell);
            }
            StickerEntry rotated = StickerTransform.transform(
                    entry, invRot, StickerTransform.MirrorAxis.NONE, canonicalTargetCell);
            StickerAttachmentPayload nextPayload = rotated.toAttachmentPayload();
            if (sourceAtt.attachmentId().equals(nextPayload.id())
                    && STICKER_ATTACHMENT_KIND.equals(sourceAtt.kind())) {
                return AttachmentData.sticker(nextPayload);
            }
            return new AttachmentData(sourceAtt.attachmentId(), sourceAtt.kind(), nextPayload);
        }
        return sourceAtt.rotateCW(invRot.quarterTurns(), canonicalTargetCell);
    }

    private static BlockStateData mirrorBlockProperties(BlockStateData state, StickerTransform.MirrorAxis mirror) {
        Map<String, String> props = state.properties();
        if (props.isEmpty()) {
            return state;
        }
        Map<String, String> next = new LinkedHashMap<>(props);
        boolean modified = false;

        String facing = props.get("facing");
        if (facing != null) {
            String mirrored = mirrorCardinal(facing, mirror);
            if (!mirrored.equals(facing)) {
                next.put("facing", mirrored);
                modified = true;
            }
        }

        String orientation = props.get("orientation");
        if (orientation != null) {
            String mirrored = mirrorOrientation(orientation, mirror);
            if (!mirrored.equals(orientation)) {
                next.put("orientation", mirrored);
                modified = true;
            }
        }

        String hinge = props.get("hinge");
        if ("left".equals(hinge)) {
            next.put("hinge", "right");
            modified = true;
        } else if ("right".equals(hinge)) {
            next.put("hinge", "left");
            modified = true;
        } else if (hinge != null) {
            String mirrored = mirrorCardinal(hinge, mirror);
            if (!mirrored.equals(hinge)) {
                next.put("hinge", mirrored);
                modified = true;
            }
        }

        String rotation = props.get("rotation");
        if (rotation != null) {
            try {
                int r = Integer.parseInt(rotation);
                if (r >= 0 && r < 16) {
                    int mr = mirror == StickerTransform.MirrorAxis.LEFT_RIGHT
                            ? ((8 - r) & 15)
                            : ((16 - r) & 15);
                    if (mr != r) {
                        next.put("rotation", Integer.toString(mr));
                        modified = true;
                    }
                }
            } catch (NumberFormatException ignored) {
                // Non-integer rotation property: leave unchanged.
            }
        }

        if (mirror == StickerTransform.MirrorAxis.LEFT_RIGHT
                && props.containsKey("north") && props.containsKey("south")) {
            String n = props.get("north");
            String s = props.get("south");
            if (!Objects.equals(n, s)) {
                next.put("north", s);
                next.put("south", n);
                modified = true;
            }
        } else if (mirror == StickerTransform.MirrorAxis.FRONT_BACK
                && props.containsKey("east") && props.containsKey("west")) {
            String e = props.get("east");
            String w = props.get("west");
            if (!Objects.equals(e, w)) {
                next.put("east", w);
                next.put("west", e);
                modified = true;
            }
        }

        String ownerXRaw = props.get("owner_x");
        String ownerZRaw = props.get("owner_z");
        if (ownerXRaw != null && ownerZRaw != null) {
            try {
                int ox = Integer.parseInt(ownerXRaw);
                int oz = Integer.parseInt(ownerZRaw);
                if (ox >= 0 && ox <= BlockStateData.MAX_OWNER_PROPERTY_VALUE
                        && oz >= 0 && oz <= BlockStateData.MAX_OWNER_PROPERTY_VALUE) {
                    int mx = mirror == StickerTransform.MirrorAxis.FRONT_BACK
                            ? (BlockStateData.MAX_OWNER_PROPERTY_VALUE - ox) : ox;
                    int mz = mirror == StickerTransform.MirrorAxis.LEFT_RIGHT
                            ? (BlockStateData.MAX_OWNER_PROPERTY_VALUE - oz) : oz;
                    if (mx != ox || mz != oz) {
                        next.put("owner_x", Integer.toString(mx));
                        next.put("owner_z", Integer.toString(mz));
                        modified = true;
                    }
                }
            } catch (NumberFormatException ignored) {
                // Non-integer owner offset: leave unchanged.
            }
        }

        return modified ? new BlockStateData(state.blockId(), next, state.payload()) : state;
    }

    private static String mirrorCardinal(String cardinal, StickerTransform.MirrorAxis mirror) {
        if (mirror == StickerTransform.MirrorAxis.LEFT_RIGHT) {
            if ("north".equals(cardinal)) return "south";
            if ("south".equals(cardinal)) return "north";
        } else if (mirror == StickerTransform.MirrorAxis.FRONT_BACK) {
            if ("east".equals(cardinal)) return "west";
            if ("west".equals(cardinal)) return "east";
        }
        return cardinal;
    }

    private static String mirrorOrientation(String orientation, StickerTransform.MirrorAxis mirror) {
        int sep = orientation.indexOf('_');
        if (sep <= 0 || sep >= orientation.length() - 1 || orientation.indexOf('_', sep + 1) >= 0) {
            return orientation;
        }
        String first = orientation.substring(0, sep);
        String second = orientation.substring(sep + 1);
        String mFirst = mirrorCardinal(first, mirror);
        String mSecond = mirrorCardinal(second, mirror);
        if (mFirst.equals(first) && mSecond.equals(second)) {
            return orientation;
        }
        return mFirst + "_" + mSecond;
    }

    private static WorkbenchTransform.MirrorAxis toWorkbenchMirror(StickerTransform.MirrorAxis mirror) {
        if (mirror == null) return WorkbenchTransform.MirrorAxis.NONE;
        return switch (mirror) {
            case LEFT_RIGHT -> WorkbenchTransform.MirrorAxis.LEFT_RIGHT;
            case FRONT_BACK -> WorkbenchTransform.MirrorAxis.FRONT_BACK;
            case NONE -> WorkbenchTransform.MirrorAxis.NONE;
        };
    }

    private static FreePlaceCellData.MirrorMode toFreePlaceCellMirror(StickerTransform.MirrorAxis mirror) {
        if (mirror == null) return FreePlaceCellData.MirrorMode.NONE;
        return switch (mirror) {
            case LEFT_RIGHT -> FreePlaceCellData.MirrorMode.LEFT_RIGHT;
            case FRONT_BACK -> FreePlaceCellData.MirrorMode.FRONT_BACK;
            case NONE -> FreePlaceCellData.MirrorMode.NONE;
        };
    }

    private static void validateWorkbenchNodeDepth(ModelWorkbenchCellData.WorkbenchNode node, int depth) {
        if (node == null) return;
        if (depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH
                || (depth == ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH && !node.children().isEmpty())) {
            throw new IllegalArgumentException(
                    "ModelWorkbench node hierarchy exceeds max depth "
                            + ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH);
        }
        for (ModelWorkbenchCellData.WorkbenchNode child : node.children()) {
            validateWorkbenchNodeDepth(child, depth + 1);
        }
    }

    private static void collectTransitiveWorkbenchTextures(
            ModelWorkbenchCellData workbench,
            Function<AssetHash, Optional<byte[]>> meshBlobResolver,
            Set<AssetHash> out) {
        Set<AssetHash> meshHashes = new LinkedHashSet<>();
        for (ModelWorkbenchCellData.WorkbenchNode root : workbench.roots()) {
            collectWorkbenchMeshHashes(root, 0, meshHashes);
        }
        for (AssetHash meshHash : meshHashes) {
            Optional<byte[]> blob = meshBlobResolver.apply(meshHash);
            if (blob == null || blob.isEmpty()) continue;
            for (String texture : HxmbHeader.textureHashes(blob.get())) out.add(new AssetHash(texture));
        }
    }

    private static void collectWorkbenchMeshHashes(
            ModelWorkbenchCellData.WorkbenchNode node,
            int depth,
            Set<AssetHash> out) {
        if (node == null) return;
        String mh = node.meshHash();
        if (!mh.isEmpty() && !mh.startsWith("builtin:") && AssetHash.isValidHex(mh)) {
            out.add(new AssetHash(mh));
        }
        if (depth >= ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) {
            return;
        }
        for (ModelWorkbenchCellData.WorkbenchNode child : node.children()) {
            collectWorkbenchMeshHashes(child, depth + 1, out);
        }
    }

    private static Optional<byte[]> readAssetBestEffort(ContentAssetStore store, AssetHash hash) {
        if (store == null || hash == null || store.isClosed()) {
            return Optional.empty();
        }
        try {
            return store.get(hash);
        } catch (IOException | IllegalStateException ignored) {
            return Optional.empty();
        }
    }

    private static BlockId readBlockId(DataInput in) throws IOException {
        String ns = readUtf(in, MAX_ID_UTF_BYTES);
        String path = readUtf(in, MAX_ID_UTF_BYTES);
        try {
            return new BlockId(ns, path);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid BlockId (" + ns + ":" + path + "): " + e.getMessage(), e);
        }
    }

    private static void writeUtf(DataOutput out, String value, int maxBytes) throws IOException {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxBytes) {
            throw new IOException("UTF-8 string exceeds cap " + maxBytes + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readUtf(DataInput in, int maxBytes) throws IOException {
        int len = readBoundedCount(in, maxBytes, "UTF-8 string bytes");
        if (len == 0) {
            return "";
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int readBoundedCount(DataInput in, int maxCount, String label) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > maxCount) {
            throw new IOException("Invalid " + label + " count: " + count + " (max " + maxCount + ")");
        }
        return count;
    }
}
