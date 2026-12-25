package willow.train.hexie.base.archive;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * API-4: Zero-intrusion extension contract allowing {@code builder}'s {@code .crh} archive packer/unpacker
 * to extract, rotation-expand, and asset-harvest zone-owned carriage data (signage, free paint, custom
 * stickers, free place, model workbench) purely via strong-typed {@link BlockStateData} ({@link CellPayload}),
 * {@link AttachmentData} ({@code AttachmentPayload}), {@link AssetHash}, and horizontal clockwise quarter-turns
 * ({@code cwSteps} / {@link BlockRotation}) — with zero raw SNBT strings and zero opaque {@code byte[]} blobs.
 */
public interface ArchiveParticipant {

    /** Stable namespaced participant/section identifier stored in {@code .crh} archives (e.g. {@code "hexie:custom"}). */
    String id();

    /** Convenience alias for {@link #id()}. */
    default String sectionId() {
        return id();
    }

    /**
     * Collects all content-addressed SHA-256 {@link AssetHash}es owned or referenced by this participant
     * across the strong-typed blocks and attachments in {@code context}.
     */
    default Set<AssetHash> collectAssets(AssetContext context) {
        Objects.requireNonNull(context, "context");
        return Set.of();
    }

    /**
     * Extracts this participant's strong-typed canonical-North archive section (optional block overrides,
     * attachments anchored at canonical relative cells, and referenced {@link AssetHash}es) from {@code context}.
     * Return {@link SectionData#EMPTY} when this participant has nothing to contribute.
     */
    SectionData extract(ExtractContext context);

    /**
     * Expands previously extracted canonical-North {@link SectionData} into {@code context.targetSpace()},
     * rotating relative coordinates, block states, and attachment payloads CW by {@code context.cwSteps()}
     * around {@code context.origin()} and minting fresh attachment UUIDs when {@code context.mintNewAttachmentIds()} is true.
     */
    void expand(ExpandContext context, SectionData section);

    // =========================================================================
    // Orientation Helpers (Normalized CW Quarter-Turns <-> Face)
    // =========================================================================

    /** Normalizes any signed clockwise 90-degree step count into {@code [0, 3]}. */
    static int normalizeCwSteps(int cwSteps) {
        return CellPayload.normalizeQuarterTurns(cwSteps);
    }

    /** Returns the inverse clockwise 90-degree step count in {@code [0, 3]} undoing {@code cwSteps}. */
    static int inverseCwSteps(int cwSteps) {
        return CellPayload.normalizeQuarterTurns(-cwSteps);
    }

    /** Number of clockwise 90-degree steps from canonical {@link Face#NORTH} to {@code horizontalFacing}. */
    static int cwStepsFromFacing(Face horizontalFacing) {
        return BlockSpaceOps.cwStepsFromNorth(horizontalFacing);
    }

    /** Horizontal {@link Face} reached by rotating {@link Face#NORTH} clockwise by {@code cwSteps} quarter-turns. */
    static Face facingForCwSteps(int cwSteps) {
        return switch (normalizeCwSteps(cwSteps)) {
            case 1 -> Face.EAST;
            case 2 -> Face.SOUTH;
            case 3 -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    // =========================================================================
    // Immutable Strong-Typed Section & Hook Contexts
    // =========================================================================

    /**
     * Immutable strong-typed payload produced by {@link #extract(ExtractContext)} and consumed by
     * {@link #expand(ExpandContext, SectionData)} and {@code CrhArchiveCodec}.
     *
     * <p>All coordinates and orientations stored inside {@code SectionData} are canonical North
     * ({@code cwSteps == 0}) relative to {@code (0, 0, 0)}. Every {@link AssetHash} referenced by any
     * contained {@link BlockStateData} or {@link AttachmentData} is automatically merged into
     * {@link #referencedAssets()}.
     */
    record SectionData(
            Map<Cell, BlockStateData> blocks,
            Map<Cell, List<AttachmentData>> attachments,
            Set<AssetHash> referencedAssets
    ) {
        public static final SectionData EMPTY = new SectionData(Map.of(), Map.of(), Set.of());

        public SectionData {
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(attachments, "attachments");
            Objects.requireNonNull(referencedAssets, "referencedAssets");

            Set<AssetHash> assetCopy = new LinkedHashSet<>(referencedAssets.size());
            for (AssetHash hash : referencedAssets) {
                assetCopy.add(Objects.requireNonNull(hash, "referencedAsset"));
            }

            Map<Cell, BlockStateData> blockCopy = new LinkedHashMap<>(blocks.size());
            for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
                Cell cell = Objects.requireNonNull(entry.getKey(), "block cell");
                BlockStateData state = Objects.requireNonNull(entry.getValue(), "block state");
                blockCopy.put(cell, state);
                assetCopy.addAll(state.referencedAssets());
            }

            Map<Cell, List<AttachmentData>> attCopy = new LinkedHashMap<>(attachments.size());
            for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
                Cell cell = Objects.requireNonNull(entry.getKey(), "attachment cell");
                List<AttachmentData> list = Objects.requireNonNull(entry.getValue(), "attachment list");
                if (!list.isEmpty()) {
                    List<AttachmentData> immutableList = List.copyOf(list);
                    attCopy.put(cell, immutableList);
                    for (AttachmentData att : immutableList) {
                        assetCopy.addAll(att.referencedAssets());
                    }
                }
            }

            blocks = blockCopy.isEmpty() ? Map.of() : Collections.unmodifiableMap(blockCopy);
            attachments = attCopy.isEmpty() ? Map.of() : Collections.unmodifiableMap(attCopy);
            referencedAssets = assetCopy.isEmpty() ? Set.of() : Collections.unmodifiableSet(assetCopy);
        }

        public SectionData(Map<Cell, BlockStateData> blocks, Map<Cell, List<AttachmentData>> attachments) {
            this(blocks, attachments, Set.of());
        }

        public static SectionData ofBlocks(Map<Cell, BlockStateData> blocks) {
            Objects.requireNonNull(blocks, "blocks");
            return blocks.isEmpty() ? EMPTY : new SectionData(blocks, Map.of(), Set.of());
        }

        public static SectionData ofAttachments(Map<Cell, List<AttachmentData>> attachments) {
            Objects.requireNonNull(attachments, "attachments");
            return attachments.isEmpty() ? EMPTY : new SectionData(Map.of(), attachments, Set.of());
        }

        public static SectionData ofAssets(Set<AssetHash> referencedAssets) {
            Objects.requireNonNull(referencedAssets, "referencedAssets");
            return referencedAssets.isEmpty() ? EMPTY : new SectionData(Map.of(), Map.of(), referencedAssets);
        }

        /** True when this section contains no blocks, no attachments, and no referenced assets. */
        public boolean isEmpty() {
            return blocks.isEmpty() && attachments.isEmpty() && referencedAssets.isEmpty();
        }

        /** True when this section contains at least one block override or cell attachment to expand. */
        public boolean hasEntries() {
            return !blocks.isEmpty() || !attachments.isEmpty();
        }

        /** Total number of attachments across all cells in this section. */
        public int attachmentCount() {
            int total = 0;
            for (List<AttachmentData> list : attachments.values()) {
                total += list.size();
            }
            return total;
        }

        /** Returns a new {@code SectionData} rotated clockwise by {@code cwSteps} quarter-turns around {@code (0, 0, 0)}. */
        public SectionData rotateCW(int cwSteps) {
            int s = normalizeCwSteps(cwSteps);
            if (s == 0 || !hasEntries()) {
                return this;
            }
            Map<Cell, BlockStateData> rotBlocks = new LinkedHashMap<>(blocks.size());
            for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
                rotBlocks.put(BlockSpaceOps.rotateCellCW(entry.getKey(), s), entry.getValue().rotateCW(s));
            }
            Map<Cell, List<AttachmentData>> rotAtts = new LinkedHashMap<>(attachments.size());
            for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
                Cell dst = BlockSpaceOps.rotateCellCW(entry.getKey(), s);
                List<AttachmentData> rotatedList = new ArrayList<>(entry.getValue().size());
                for (AttachmentData att : entry.getValue()) {
                    rotatedList.add(att.rotateCW(s, dst));
                }
                rotAtts.put(dst, rotatedList);
            }
            return new SectionData(rotBlocks, rotAtts, referencedAssets);
        }

        /** Combines this section with {@code other} into a new immutable {@code SectionData}. */
        public SectionData mergedWith(SectionData other) {
            Objects.requireNonNull(other, "other");
            if (this.isEmpty()) return other;
            if (other.isEmpty()) return this;

            Map<Cell, BlockStateData> mergedBlocks = new LinkedHashMap<>(this.blocks);
            mergedBlocks.putAll(other.blocks);

            Map<Cell, List<AttachmentData>> mergedAtts = new LinkedHashMap<>();
            for (Map.Entry<Cell, List<AttachmentData>> entry : this.attachments.entrySet()) {
                mergedAtts.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
            for (Map.Entry<Cell, List<AttachmentData>> entry : other.attachments.entrySet()) {
                mergedAtts.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).addAll(entry.getValue());
            }

            Set<AssetHash> mergedAssets = new LinkedHashSet<>(this.referencedAssets);
            mergedAssets.addAll(other.referencedAssets);
            return new SectionData(mergedBlocks, mergedAtts, mergedAssets);
        }
    }

    /** Immutable strong-typed input to {@link #collectAssets(AssetContext)}. */
    record AssetContext(
            Map<Cell, BlockStateData> blocks,
            Map<Cell, List<AttachmentData>> attachments
    ) {
        public static final AssetContext EMPTY = new AssetContext(Map.of(), Map.of());

        public AssetContext {
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(attachments, "attachments");

            Map<Cell, BlockStateData> blockCopy = new LinkedHashMap<>(blocks.size());
            for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
                blockCopy.put(Objects.requireNonNull(entry.getKey(), "block cell"),
                        Objects.requireNonNull(entry.getValue(), "block state"));
            }

            Map<Cell, List<AttachmentData>> attCopy = new LinkedHashMap<>(attachments.size());
            for (Map.Entry<Cell, List<AttachmentData>> entry : attachments.entrySet()) {
                Cell cell = Objects.requireNonNull(entry.getKey(), "attachment cell");
                List<AttachmentData> list = Objects.requireNonNull(entry.getValue(), "attachment list");
                if (!list.isEmpty()) {
                    attCopy.put(cell, List.copyOf(list));
                }
            }

            blocks = blockCopy.isEmpty() ? Map.of() : Collections.unmodifiableMap(blockCopy);
            attachments = attCopy.isEmpty() ? Map.of() : Collections.unmodifiableMap(attCopy);
        }

        public static AssetContext of(Map<Cell, BlockStateData> blocks, Map<Cell, List<AttachmentData>> attachments) {
            return new AssetContext(blocks, attachments);
        }

        public static AssetContext ofBlocks(Map<Cell, BlockStateData> blocks) {
            return new AssetContext(blocks, Map.of());
        }

        public static AssetContext ofSection(SectionData section) {
            Objects.requireNonNull(section, "section");
            return new AssetContext(section.blocks(), section.attachments());
        }

        /** Captures strong-typed blocks and attachments (optionally including outside touching attachments) from {@code space}. */
        public static AssetContext capture(BlockSpace space, Collection<Cell> cells, boolean includeOutsideTouching) {
            Objects.requireNonNull(space, "space");
            Objects.requireNonNull(cells, "cells");
            if (cells.isEmpty()) {
                return EMPTY;
            }
            BlockSpaceOps.RegionSnapshot snap = BlockSpaceOps.capture(space, cells, includeOutsideTouching);
            if (snap.outsideAttachments().isEmpty()) {
                return new AssetContext(snap.blocks(), snap.attachments());
            }
            Map<Cell, List<AttachmentData>> mergedAtts = new LinkedHashMap<>();
            for (Map.Entry<Cell, List<AttachmentData>> entry : snap.attachments().entrySet()) {
                mergedAtts.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
            for (BlockSpace.TouchingAttachment ta : snap.outsideAttachments()) {
                mergedAtts.computeIfAbsent(ta.hostCell(), k -> new ArrayList<>()).add(ta.attachment());
            }
            return new AssetContext(snap.blocks(), mergedAtts);
        }

        /** All {@link AssetHash}es directly referenced by {@link #blocks()} and {@link #attachments()}. */
        public Set<AssetHash> directReferencedAssets() {
            Set<AssetHash> out = new LinkedHashSet<>();
            for (BlockStateData state : blocks.values()) {
                out.addAll(state.referencedAssets());
            }
            for (List<AttachmentData> list : attachments.values()) {
                for (AttachmentData att : list) {
                    out.addAll(att.referencedAssets());
                }
            }
            return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
        }
    }

    /**
     * Immutable input to {@link #extract(ExtractContext)} describing the source {@link BlockSpace},
     * world {@code origin}, clockwise orientation ({@code cwSteps} from canonical {@link Face#NORTH}),
     * canonical relative cells, pre-rotated canonical block states, and outside-anchored
     * {@link BlockSpace.TouchingAttachment}s whose footprint touches the captured region.
     */
    record ExtractContext(
            BlockSpace sourceSpace,
            Cell origin,
            int cwSteps,
            Set<Cell> relativeCells,
            Map<Cell, BlockStateData> canonicalBlocks,
            List<BlockSpace.TouchingAttachment> outsideTouchingAttachments
    ) {
        public ExtractContext {
            Objects.requireNonNull(sourceSpace, "sourceSpace");
            Objects.requireNonNull(origin, "origin");
            cwSteps = normalizeCwSteps(cwSteps);
            Objects.requireNonNull(relativeCells, "relativeCells");
            Objects.requireNonNull(canonicalBlocks, "canonicalBlocks");
            Objects.requireNonNull(outsideTouchingAttachments, "outsideTouchingAttachments");

            Set<Cell> relCopy = new LinkedHashSet<>(relativeCells.size());
            for (Cell cell : relativeCells) {
                relCopy.add(Objects.requireNonNull(cell, "relativeCell"));
            }
            relativeCells = relCopy.isEmpty() ? Set.of() : Collections.unmodifiableSet(relCopy);

            Map<Cell, BlockStateData> blockCopy = new LinkedHashMap<>(canonicalBlocks.size());
            for (Map.Entry<Cell, BlockStateData> entry : canonicalBlocks.entrySet()) {
                blockCopy.put(Objects.requireNonNull(entry.getKey(), "canonicalBlock cell"),
                        Objects.requireNonNull(entry.getValue(), "canonicalBlock state"));
            }
            canonicalBlocks = blockCopy.isEmpty() ? Map.of() : Collections.unmodifiableMap(blockCopy);
            outsideTouchingAttachments = List.copyOf(outsideTouchingAttachments);
        }

        public ExtractContext(
                BlockSpace sourceSpace,
                Cell origin,
                Face sourceFacing,
                Collection<Cell> relativeCells,
                Map<Cell, BlockStateData> canonicalBlocks,
                List<BlockSpace.TouchingAttachment> outsideTouchingAttachments) {
            this(sourceSpace, origin, cwStepsFromFacing(sourceFacing),
                    toOrderedSet(relativeCells), canonicalBlocks, outsideTouchingAttachments);
        }

        /** Convenience factory for extracting from an already canonical-North {@code CarriageBlockSpace}. */
        public static ExtractContext ofCanonical(
                BlockSpace space,
                Collection<Cell> relativeCells,
                Map<Cell, BlockStateData> canonicalBlocks) {
            return new ExtractContext(space, new Cell(0, 0, 0), 0,
                    toOrderedSet(relativeCells), canonicalBlocks, List.of());
        }

        /** Captures canonical non-air blocks and outside touching attachments directly from {@code sourceSpace}. */
        public static ExtractContext capture(
                BlockSpace sourceSpace,
                Cell origin,
                Face sourceFacing,
                Collection<Cell> relativeCells) {
            return capture(sourceSpace, origin, cwStepsFromFacing(sourceFacing), relativeCells, true);
        }

        /** Captures canonical non-air blocks and optionally outside touching attachments directly from {@code sourceSpace}. */
        public static ExtractContext capture(
                BlockSpace sourceSpace,
                Cell origin,
                int cwSteps,
                Collection<Cell> relativeCells,
                boolean includeOutsideTouching) {
            Objects.requireNonNull(sourceSpace, "sourceSpace");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(relativeCells, "relativeCells");
            int s = ArchiveParticipant.normalizeCwSteps(cwSteps);
            int inv = ArchiveParticipant.inverseCwSteps(s);

            Set<Cell> relSet = toOrderedSet(relativeCells);
            Set<Cell> worldCells = new LinkedHashSet<>(relSet.size());
            Map<Cell, BlockStateData> canonical = new LinkedHashMap<>();
            for (Cell rel : relSet) {
                Cell worldCell = BlockSpaceOps.toWorldCell(origin, rel, s);
                worldCells.add(worldCell);
                BlockStateData state = sourceSpace.getBlock(worldCell);
                if (!state.isAir()) {
                    canonical.put(rel, state.rotateCW(inv));
                }
            }
            List<BlockSpace.TouchingAttachment> outside = includeOutsideTouching && !worldCells.isEmpty()
                    ? sourceSpace.touchingAttachmentsOutside(worldCells)
                    : List.of();
            return new ExtractContext(sourceSpace, origin, s, relSet, canonical, outside == null ? List.of() : outside);
        }

        /** Horizontal facing of the source frame relative to canonical {@link Face#NORTH}. */
        public Face sourceFacing() {
            return facingForCwSteps(cwSteps);
        }

        /** Clockwise quarter-turns rotating from the source frame back into canonical {@link Face#NORTH}. */
        public int inverseCwSteps() {
            return ArchiveParticipant.inverseCwSteps(cwSteps);
        }

        /** Maps a canonical relative cell into the source {@link BlockSpace}'s coordinates. */
        public Cell toWorldCell(Cell relativeCell) {
            return BlockSpaceOps.toWorldCell(origin, relativeCell, cwSteps);
        }

        /** Inverse of {@link #toWorldCell(Cell)}: maps a source cell back into canonical relative coordinates. */
        public Cell toLocalCell(Cell worldCell) {
            return BlockSpaceOps.toLocalCell(origin, worldCell, cwSteps);
        }

        /** Rotates a block state from the source orientation back into canonical {@link Face#NORTH}. */
        public BlockStateData toCanonicalBlock(BlockStateData sourceState) {
            return Objects.requireNonNull(sourceState, "sourceState").rotateCW(inverseCwSteps());
        }

        /** Rotates an attachment from the source orientation back into canonical {@link Face#NORTH} anchored at {@code canonicalLocalCell}. */
        public AttachmentData toCanonicalAttachment(AttachmentData sourceAttachment, Cell canonicalLocalCell) {
            Objects.requireNonNull(sourceAttachment, "sourceAttachment");
            Objects.requireNonNull(canonicalLocalCell, "canonicalLocalCell");
            return sourceAttachment.rotateCW(inverseCwSteps(), canonicalLocalCell);
        }

        /** Rotates a sub-block point about {@code (0.5, y, 0.5)} from source orientation back to canonical {@link Face#NORTH}. */
        public Vec rotatePointToCanonical(Vec pointInBlock) {
            return BlockRotation.rotate(pointInBlock, facingForCwSteps(inverseCwSteps()));
        }

        /** Rotates a sub-block {@link AABB} about {@code (0.5, y, 0.5)} from source orientation back to canonical {@link Face#NORTH}. */
        public AABB rotateBoxToCanonical(AABB boxInBlock) {
            return BlockRotation.rotate(boxInBlock, facingForCwSteps(inverseCwSteps()));
        }

        private static Set<Cell> toOrderedSet(Collection<Cell> cells) {
            Objects.requireNonNull(cells, "relativeCells");
            Set<Cell> out = new LinkedHashSet<>(cells.size());
            for (Cell cell : cells) {
                out.add(Objects.requireNonNull(cell, "relativeCell"));
            }
            return out;
        }
    }

    /** Shared by all cars expanded together. Duplicate copies of the same source carriage
     * have repeated attachment ids, so each occurrence gets its own set of image ids. */
    final class AttachmentCopies {
        private final Map<UUID, Integer> occurrences = new LinkedHashMap<>();
        private final List<Map<UUID, UUID>> placements = new ArrayList<>();

        public AttachmentData copy(AttachmentData source) {
            if (!(source.payload() instanceof StickerAttachmentPayload sticker)
                    || sticker.fragment() == null) return source.withId(UUID.randomUUID());
            int copy = occurrences.merge(source.attachmentId(), 1, Integer::sum) - 1;
            if (copy == placements.size()) placements.add(new LinkedHashMap<>());
            return source.copy(placements.get(copy));
        }
    }

    /**
     * Immutable input to {@link #expand(ExpandContext, SectionData)} describing the destination
     * {@link BlockSpace}, target {@code origin}, clockwise orientation ({@code cwSteps} from canonical
     * {@link Face#NORTH}), {@link BlockSpace.WriteMode}, and attachment UUID minting policy.
     */
    record ExpandContext(
            BlockSpace targetSpace,
            Cell origin,
            int cwSteps,
            BlockSpace.WriteMode writeMode,
            boolean mintNewAttachmentIds,
            AttachmentCopies copies
    ) {
        public ExpandContext {
            Objects.requireNonNull(targetSpace, "targetSpace");
            Objects.requireNonNull(origin, "origin");
            cwSteps = normalizeCwSteps(cwSteps);
            Objects.requireNonNull(writeMode, "writeMode");
            Objects.requireNonNull(copies, "copies");
        }

        public ExpandContext(BlockSpace targetSpace, Cell origin, int cwSteps,
                             BlockSpace.WriteMode writeMode, boolean mintNewAttachmentIds) {
            this(targetSpace, origin, cwSteps, writeMode, mintNewAttachmentIds, new AttachmentCopies());
        }

        public ExpandContext(BlockSpace targetSpace, Cell origin, Face targetFacing) {
            this(targetSpace, origin, cwStepsFromFacing(targetFacing), BlockSpace.WriteMode.STRUCTURE_RAW, true);
        }

        public ExpandContext(BlockSpace targetSpace, Cell origin, int cwSteps) {
            this(targetSpace, origin, cwSteps, BlockSpace.WriteMode.STRUCTURE_RAW, true);
        }

        public ExpandContext(
                BlockSpace targetSpace,
                Cell origin,
                Face targetFacing,
                BlockSpace.WriteMode writeMode,
                boolean mintNewAttachmentIds) {
            this(targetSpace, origin, cwStepsFromFacing(targetFacing), writeMode, mintNewAttachmentIds);
        }

        /** Convenience factory for expanding into a freshly created canonical-North {@code CarriageBlockSpace}. */
        public static ExpandContext ofCanonical(BlockSpace targetSpace) {
            return ofCanonical(targetSpace, new AttachmentCopies());
        }

        public static ExpandContext ofCanonical(BlockSpace targetSpace, AttachmentCopies copies) {
            return new ExpandContext(targetSpace, new Cell(0, 0, 0), 0, BlockSpace.WriteMode.NORMAL, true, copies);
        }

        /** Horizontal facing of the target frame relative to canonical {@link Face#NORTH}. */
        public Face targetFacing() {
            return facingForCwSteps(cwSteps);
        }

        /** Maps a canonical relative cell into the target {@link BlockSpace}'s coordinates. */
        public Cell toWorldCell(Cell relativeCell) {
            return BlockSpaceOps.toWorldCell(origin, relativeCell, cwSteps);
        }

        /** Rotates a canonical-North block state into the target orientation. */
        public BlockStateData toTargetBlock(BlockStateData canonicalState) {
            return Objects.requireNonNull(canonicalState, "canonicalState").rotateCW(cwSteps);
        }

        /**
         * Rotates a canonical-North attachment into the target orientation anchored at {@code targetCell},
         * minting a brand-new UUID when {@link #mintNewAttachmentIds()} is true.
         */
        public AttachmentData toTargetAttachment(AttachmentData canonicalAttachment, Cell targetCell) {
            Objects.requireNonNull(canonicalAttachment, "canonicalAttachment");
            Objects.requireNonNull(targetCell, "targetCell");
            AttachmentData rotated = canonicalAttachment.rotateCW(cwSteps, targetCell);
            return mintNewAttachmentIds ? copies.copy(rotated) : rotated;
        }

        /** Rotates a sub-block point about {@code (0.5, y, 0.5)} from canonical {@link Face#NORTH} into target orientation. */
        public Vec rotatePointToTarget(Vec pointInBlock) {
            return BlockRotation.rotate(pointInBlock, targetFacing());
        }

        /** Rotates a sub-block {@link AABB} about {@code (0.5, y, 0.5)} from canonical {@link Face#NORTH} into target orientation. */
        public AABB rotateBoxToTarget(AABB boxInBlock) {
            return BlockRotation.rotate(boxInBlock, targetFacing());
        }
    }

    // =========================================================================
    // Participant Registry
    // =========================================================================

    final class Registry {
        private final Map<String, ArchiveParticipant> participants = new LinkedHashMap<>();

        public synchronized void register(ArchiveParticipant participant) {
            Objects.requireNonNull(participant, "participant");
            String id = Objects.requireNonNull(participant.id(), "id");
            if (id.isBlank() || !id.equals(id.trim())) {
                throw new IllegalArgumentException("Invalid ArchiveParticipant id: '" + id + "'");
            }
            if (participants.putIfAbsent(id, participant) != null) {
                throw new IllegalStateException("Duplicate ArchiveParticipant: " + id);
            }
        }

        public synchronized ArchiveParticipant get(String id) {
            return id == null ? null : participants.get(id);
        }

        public synchronized Optional<ArchiveParticipant> find(String id) {
            return Optional.ofNullable(get(id));
        }

        public synchronized Collection<ArchiveParticipant> all() {
            return List.copyOf(participants.values());
        }

        /** Runs {@link ArchiveParticipant#extract(ExtractContext)} across all registered participants, omitting empty sections. */
        public Map<String, SectionData> extractAll(ExtractContext context) {
            Objects.requireNonNull(context, "context");
            Map<String, SectionData> out = new LinkedHashMap<>();
            for (ArchiveParticipant participant : all()) {
                SectionData section = participant.extract(context);
                if (section != null && !section.isEmpty()) {
                    out.put(participant.id(), section);
                }
            }
            return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
        }

        /** Expands every non-empty section whose participant is registered into {@code context}. */
        public void expandAll(ExpandContext context, Map<String, SectionData> sections) {
            Objects.requireNonNull(context, "context");
            if (sections == null || sections.isEmpty()) {
                return;
            }
            for (Map.Entry<String, SectionData> entry : sections.entrySet()) {
                String id = entry.getKey();
                SectionData section = entry.getValue();
                if (id == null || section == null || section.isEmpty()) {
                    continue;
                }
                ArchiveParticipant participant = get(id);
                if (participant != null) {
                    participant.expand(context, section);
                }
            }
        }

        /** Unions all {@link AssetHash}es reported by registered participants for {@code context}. */
        public Set<AssetHash> collectAllAssets(AssetContext context) {
            Objects.requireNonNull(context, "context");
            Set<AssetHash> out = new LinkedHashSet<>();
            for (ArchiveParticipant participant : all()) {
                Set<AssetHash> refs = participant.collectAssets(context);
                if (refs != null) {
                    for (AssetHash hash : refs) {
                        if (hash != null) {
                            out.add(hash);
                        }
                    }
                }
            }
            return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
        }
    }
}
