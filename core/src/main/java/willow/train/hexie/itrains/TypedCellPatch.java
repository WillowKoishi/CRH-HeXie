package willow.train.hexie.itrains;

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
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.SignageAttachmentPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java immutable patch targeting one cell inside a unified {@link BlockSpace} (static world
 * or running carriage), produced by iTrains facet planners and drag handlers.
 *
 * <p>Expresses all mutations exclusively via strong-typed Z0 {@link BlockStateData} property maps,
 * sealed {@link CellPayload}, and sealed {@link AttachmentData} ({@code StickerAttachmentPayload},
 * {@code SignageAttachmentPayload}, {@code BogeyAttachmentPayload}, {@code OpaqueAttachmentPayload}).
 */
public record TypedCellPatch(
        Cell cell,
        Map<String, String> propertyUpdates,
        Optional<CellPayload> updatedPayload,
        boolean clearNonStickerAttachments,
        List<AttachmentData> attachmentUpserts,
        Set<UUID> attachmentRemovals
) {
    /**
     * Exact mutation telemetry returned when applying one or more {@link TypedCellPatch}es to a
     * {@link BlockSpace} or {@link BlockSpaceOps.Transaction}.
     */
    public record ApplyOutcome(
            boolean blockMutated,
            boolean attachmentsMutated,
            int removedAttachments,
            int upsertedAttachments
    ) {
        public static final ApplyOutcome NOOP = new ApplyOutcome(false, false, 0, 0);

        public ApplyOutcome {
            removedAttachments = Math.max(0, removedAttachments);
            upsertedAttachments = Math.max(0, upsertedAttachments);
            if (!attachmentsMutated && (removedAttachments > 0 || upsertedAttachments > 0)) {
                attachmentsMutated = true;
            }
        }

        public boolean anyMutated() {
            return blockMutated || attachmentsMutated;
        }

        public ApplyOutcome combine(ApplyOutcome other) {
            if (other == null || !other.anyMutated()) {
                return this;
            }
            if (!this.anyMutated()) {
                return other;
            }
            return new ApplyOutcome(
                    this.blockMutated || other.blockMutated,
                    this.attachmentsMutated || other.attachmentsMutated,
                    this.removedAttachments + other.removedAttachments,
                    this.upsertedAttachments + other.upsertedAttachments
            );
        }
    }

    public TypedCellPatch {
        Objects.requireNonNull(cell, "cell");
        propertyUpdates = copyProperties(propertyUpdates);
        updatedPayload = updatedPayload == null ? Optional.empty() : updatedPayload;
        attachmentUpserts = copyUpserts(attachmentUpserts);
        attachmentRemovals = copyRemovals(attachmentRemovals);
    }

    /**
     * Convenience constructor matching the 4-field iTrains cell patch contract with nullable
     * {@link CellPayload} and no explicit attachment upserts/removals.
     */
    public TypedCellPatch(
            Cell cell,
            Map<String, String> propertyUpdates,
            CellPayload updatedPayload,
            boolean clearNonStickerAttachments
    ) {
        this(cell, propertyUpdates, Optional.ofNullable(updatedPayload),
                clearNonStickerAttachments, List.of(), Set.of());
    }

    /** Creates a blockstate-property-only patch preserving the cell's existing {@link CellPayload}. */
    public static TypedCellPatch properties(Cell cell, Map<String, String> propertyUpdates) {
        return new TypedCellPatch(cell, propertyUpdates, Optional.empty(), false, List.of(), Set.of());
    }

    /** Creates a single-property patch preserving the cell's existing {@link CellPayload}. */
    public static TypedCellPatch property(Cell cell, String key, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        return properties(cell, Map.of(key, value));
    }

    /** Creates a payload-replacement patch preserving blockstate properties and attachments. */
    public static TypedCellPatch payload(Cell cell, CellPayload updatedPayload) {
        return payload(cell, updatedPayload, false);
    }

    /** Creates a payload-replacement patch optionally clearing non-sticker attachments on {@code cell}. */
    public static TypedCellPatch payload(
            Cell cell, CellPayload updatedPayload, boolean clearNonStickerAttachments) {
        Objects.requireNonNull(updatedPayload, "updatedPayload");
        return new TypedCellPatch(cell, Map.of(), Optional.of(updatedPayload),
                clearNonStickerAttachments, List.of(), Set.of());
    }

    /** Creates a combined property + optional payload + non-sticker clear patch. */
    public static TypedCellPatch stateAndPayload(
            Cell cell,
            Map<String, String> propertyUpdates,
            CellPayload updatedPayload,
            boolean clearNonStickerAttachments
    ) {
        return new TypedCellPatch(cell, propertyUpdates, Optional.ofNullable(updatedPayload),
                clearNonStickerAttachments, List.of(), Set.of());
    }

    /** Clears panel attachments on {@code cell}, preserving stickers and bogey mounts. */
    public static TypedCellPatch clearNonStickers(Cell cell) {
        return new TypedCellPatch(cell, Map.of(), Optional.empty(), true, List.of(), Set.of());
    }

    /** Creates an attachment upsert patch for {@code cell}. */
    public static TypedCellPatch upsertAttachment(Cell cell, AttachmentData attachment) {
        Objects.requireNonNull(attachment, "attachment");
        return new TypedCellPatch(cell, Map.of(), Optional.empty(), false, List.of(attachment), Set.of());
    }

    /** Creates a strong-typed sticker upsert patch for {@code cell} (both {@code WINDOW} and {@code DECAL}). */
    public static TypedCellPatch upsertSticker(Cell cell, StickerAttachmentPayload sticker) {
        Objects.requireNonNull(sticker, "sticker");
        return upsertAttachment(cell, AttachmentData.sticker(sticker));
    }

    /** Creates a strong-typed surface signage attachment upsert patch for {@code cell}. */
    public static TypedCellPatch upsertSignage(
            Cell cell, UUID attachmentId, SignageAttachmentPayload signage) {
        return upsertAttachment(cell, AttachmentData.signage(attachmentId, signage));
    }

    /** Creates an attachment removal patch deleting the specified attachment UUIDs. */
    public static TypedCellPatch removeAttachments(Cell cell, Collection<UUID> attachmentIds) {
        return new TypedCellPatch(cell, Map.of(), Optional.empty(), false, List.of(), copyRemovals(attachmentIds));
    }

    public boolean hasPropertyUpdates() {
        return !propertyUpdates.isEmpty();
    }

    public boolean hasPayloadUpdate() {
        return updatedPayload.isPresent();
    }

    /** Returns the unwrapped replacement {@link CellPayload}, or {@code null} if payload is unchanged. */
    public CellPayload updatedPayloadOrNull() {
        return updatedPayload.orElse(null);
    }

    public <T extends CellPayload> Optional<T> updatedPayloadAs(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return updatedPayload.filter(type::isInstance).map(type::cast);
    }

    /** Implicit panel cleanup must preserve mechanical mounts as well as stickers. */
    static boolean clearedByPanelEdit(AttachmentData att) {
        return !(att.payload() instanceof StickerAttachmentPayload)
                && !(att.payload() instanceof BogeyAttachmentPayload);
    }

    public boolean hasAttachmentMutations() {
        return clearNonStickerAttachments || !attachmentUpserts.isEmpty() || !attachmentRemovals.isEmpty();
    }

    public boolean isEmpty() {
        return !hasPropertyUpdates() && !hasPayloadUpdate() && !hasAttachmentMutations();
    }

    /** Alias for {@link #isEmpty()}. */
    public boolean isNoOp() {
        return isEmpty();
    }

    /** Returns all content-addressed SHA-256 {@link AssetHash}es referenced by this patch's payload and upserts. */
    public Set<AssetHash> referencedAssets() {
        Set<AssetHash> payloadAssets = updatedPayload.map(CellPayload::referencedAssets).orElse(Set.of());
        if (attachmentUpserts.isEmpty()) {
            return payloadAssets;
        }
        Set<AssetHash> out = new LinkedHashSet<>(payloadAssets);
        for (AttachmentData att : attachmentUpserts) {
            out.addAll(att.referencedAssets());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    /**
     * Computes the next {@link BlockStateData} for {@code current} without mutating air cells.
     */
    public BlockStateData applyToBlockState(BlockStateData current) {
        Objects.requireNonNull(current, "current");
        if (current.isAir()) {
            return current;
        }
        BlockStateData next = current;
        if (!propertyUpdates.isEmpty()) {
            next = next.withProperties(propertyUpdates);
        }
        if (updatedPayload.isPresent()) {
            next = next.withPayload(updatedPayload);
        }
        return next;
    }

    /**
     * Applies this patch to {@code space} using {@link BlockSpace.WriteMode#NORMAL}.
     *
     * <p>Execution order on attachments is deterministic:
     * {@code clearNonStickerAttachments} (preserving stickers and bogey mounts),
     * then explicit {@code attachmentRemovals}, then {@code attachmentUpserts}.
     */
    public ApplyOutcome applyTo(BlockSpace space) {
        return applyTo(space, BlockSpace.WriteMode.NORMAL);
    }

    /**
     * Applies this patch to {@code space} using {@code mode}, returning exact block and attachment
     * mutation telemetry (so callers can broadcast running-carriage attachments whenever
     * {@link ApplyOutcome#attachmentsMutated()} is {@code true}).
     */
    public ApplyOutcome applyTo(BlockSpace space, BlockSpace.WriteMode mode) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(mode, "mode");
        if (isEmpty() || !space.inBounds(cell)) {
            return ApplyOutcome.NOOP;
        }

        boolean blockMutated = false;
        if (hasPropertyUpdates() || hasPayloadUpdate()) {
            BlockStateData current = space.getBlock(cell);
            if (current != null && !current.isAir()) {
                BlockStateData next = applyToBlockState(current);
                if (!next.equals(current)) {
                    blockMutated = space.setBlock(cell, next, mode);
                }
            }
        }

        int removed = 0;
        int upserted = 0;
        if (hasAttachmentMutations()) {
            Collection<AttachmentData> liveAttachments = space.attachmentsAt(cell);
            List<AttachmentData> existing = (liveAttachments == null || liveAttachments.isEmpty())
                    ? List.of() : List.copyOf(liveAttachments);
            Map<UUID, AttachmentData> existingById = existing.isEmpty()
                    ? Map.of() : indexById(existing);
            Set<UUID> attemptedRemovals = new LinkedHashSet<>();
            Set<UUID> actuallyRemovedIds = new LinkedHashSet<>();

            if (clearNonStickerAttachments) {
                for (AttachmentData att : existing) {
                    if (clearedByPanelEdit(att)) {
                        UUID id = att.attachmentId();
                        if (attemptedRemovals.add(id) && space.removeAttachment(id)) {
                            actuallyRemovedIds.add(id);
                            removed++;
                        }
                    }
                }
            }
            for (UUID id : attachmentRemovals) {
                if (existingById.containsKey(id) && attemptedRemovals.add(id) && space.removeAttachment(id)) {
                    actuallyRemovedIds.add(id);
                    removed++;
                }
            }
            for (AttachmentData att : attachmentUpserts) {
                UUID id = att.attachmentId();
                if (!actuallyRemovedIds.contains(id) && att.equals(existingById.get(id))) {
                    continue;
                }
                space.putAttachment(cell, att);
                upserted++;
            }
        }

        return new ApplyOutcome(blockMutated, removed > 0 || upserted > 0, removed, upserted);
    }

    /**
     * Applies this patch through an atomic rollback-capable {@link BlockSpaceOps.Transaction},
     * recording every mutated block and attachment for safe rollback on failure.
     */
    public ApplyOutcome applyTo(BlockSpaceOps.Transaction tx) {
        Objects.requireNonNull(tx, "tx");
        BlockSpace space = tx.space();
        if (isEmpty() || !space.inBounds(cell)) {
            return ApplyOutcome.NOOP;
        }

        boolean blockMutated = false;
        if (hasPropertyUpdates() || hasPayloadUpdate()) {
            BlockStateData current = space.getBlock(cell);
            if (current != null && !current.isAir()) {
                BlockStateData next = applyToBlockState(current);
                if (!next.equals(current)) {
                    blockMutated = tx.setBlock(cell, next);
                }
            }
        }

        int removed = 0;
        int upserted = 0;
        if (hasAttachmentMutations()) {
            Collection<AttachmentData> liveAttachments = space.attachmentsAt(cell);
            List<AttachmentData> existing = (liveAttachments == null || liveAttachments.isEmpty())
                    ? List.of() : List.copyOf(liveAttachments);
            Map<UUID, AttachmentData> existingById = existing.isEmpty()
                    ? Map.of() : indexById(existing);
            Set<UUID> attemptedRemovals = new LinkedHashSet<>();
            Set<UUID> actuallyRemovedIds = new LinkedHashSet<>();

            if (clearNonStickerAttachments) {
                for (AttachmentData att : existing) {
                    if (clearedByPanelEdit(att)) {
                        UUID id = att.attachmentId();
                        if (attemptedRemovals.add(id) && tx.removeAttachment(cell, id)) {
                            actuallyRemovedIds.add(id);
                            removed++;
                        }
                    }
                }
            }
            for (UUID id : attachmentRemovals) {
                if (existingById.containsKey(id) && attemptedRemovals.add(id) && tx.removeAttachment(cell, id)) {
                    actuallyRemovedIds.add(id);
                    removed++;
                }
            }
            for (AttachmentData att : attachmentUpserts) {
                UUID id = att.attachmentId();
                if (!actuallyRemovedIds.contains(id) && att.equals(existingById.get(id))) {
                    continue;
                }
                tx.putAttachment(cell, att);
                upserted++;
            }
        }

        return new ApplyOutcome(blockMutated, removed > 0 || upserted > 0, removed, upserted);
    }

    /** Applies an ordered batch of patches to {@code space} using {@link BlockSpace.WriteMode#NORMAL}. */
    public static ApplyOutcome applyAll(BlockSpace space, Collection<TypedCellPatch> patches) {
        return applyAll(space, patches, BlockSpace.WriteMode.NORMAL);
    }

    /** Applies an ordered batch of patches to {@code space} using {@code mode}. */
    public static ApplyOutcome applyAll(
            BlockSpace space, Collection<TypedCellPatch> patches, BlockSpace.WriteMode mode) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(mode, "mode");
        if (patches == null || patches.isEmpty()) {
            return ApplyOutcome.NOOP;
        }
        ApplyOutcome total = ApplyOutcome.NOOP;
        for (TypedCellPatch patch : patches) {
            if (patch != null) {
                total = total.combine(patch.applyTo(space, mode));
            }
        }
        return total;
    }

    /** Applies an ordered batch of patches through an atomic {@link BlockSpaceOps.Transaction}. */
    public static ApplyOutcome applyAll(BlockSpaceOps.Transaction tx, Collection<TypedCellPatch> patches) {
        Objects.requireNonNull(tx, "tx");
        if (patches == null || patches.isEmpty()) {
            return ApplyOutcome.NOOP;
        }
        ApplyOutcome total = ApplyOutcome.NOOP;
        for (TypedCellPatch patch : patches) {
            if (patch != null) {
                total = total.combine(patch.applyTo(tx));
            }
        }
        return total;
    }

    /**
     * Composes {@code this} patch followed sequentially by {@code later} on the same {@link #cell()}
     * such that applying the merged patch produces the same final cell state and attachments as
     * applying {@code this} then {@code later}.
     */
    public TypedCellPatch mergeWith(TypedCellPatch later) {
        Objects.requireNonNull(later, "later");
        if (!cell.equals(later.cell)) {
            throw new IllegalArgumentException(
                    "Cannot merge patches for different cells: " + cell + " vs " + later.cell);
        }
        if (later.isEmpty()) {
            return this;
        }
        if (this.isEmpty()) {
            return later;
        }

        Map<String, String> mergedProps;
        if (this.propertyUpdates.isEmpty()) {
            mergedProps = later.propertyUpdates;
        } else if (later.propertyUpdates.isEmpty()) {
            mergedProps = this.propertyUpdates;
        } else {
            mergedProps = new LinkedHashMap<>(this.propertyUpdates.size() + later.propertyUpdates.size());
            mergedProps.putAll(this.propertyUpdates);
            mergedProps.putAll(later.propertyUpdates);
        }

        Optional<CellPayload> mergedPayload = later.updatedPayload.isPresent()
                ? later.updatedPayload : this.updatedPayload;
        boolean mergedClear = this.clearNonStickerAttachments || later.clearNonStickerAttachments;

        Set<UUID> mergedRemovals = new LinkedHashSet<>(this.attachmentRemovals);
        mergedRemovals.addAll(later.attachmentRemovals);

        Map<UUID, AttachmentData> mergedUpserts = new LinkedHashMap<>();
        for (AttachmentData att : this.attachmentUpserts) {
            if (later.clearNonStickerAttachments && clearedByPanelEdit(att)) {
                continue;
            }
            if (later.attachmentRemovals.contains(att.attachmentId())) {
                continue;
            }
            mergedUpserts.put(att.attachmentId(), att);
        }
        for (AttachmentData att : later.attachmentUpserts) {
            mergedUpserts.put(att.attachmentId(), att);
        }

        return new TypedCellPatch(
                cell,
                mergedProps,
                mergedPayload,
                mergedClear,
                mergedUpserts.isEmpty() ? List.of() : List.copyOf(mergedUpserts.values()),
                mergedRemovals
        );
    }

    private static Map<UUID, AttachmentData> indexById(List<AttachmentData> list) {
        Map<UUID, AttachmentData> map = new LinkedHashMap<>(list.size());
        for (AttachmentData att : list) {
            map.put(att.attachmentId(), att);
        }
        return map;
    }

    private static Map<String, String> copyProperties(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>(raw.size());
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String k = Objects.requireNonNull(entry.getKey(), "property key");
            String v = Objects.requireNonNull(entry.getValue(), "property value");
            copy.put(k, v);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static List<AttachmentData> copyUpserts(List<AttachmentData> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<UUID, AttachmentData> deduped = new LinkedHashMap<>(raw.size());
        for (AttachmentData att : raw) {
            Objects.requireNonNull(att, "attachmentUpsert");
            deduped.put(att.attachmentId(), att);
        }
        return List.copyOf(deduped.values());
    }

    private static Set<UUID> copyRemovals(Collection<UUID> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<UUID> copy = new LinkedHashSet<>(raw.size());
        for (UUID id : raw) {
            copy.add(Objects.requireNonNull(id, "attachmentRemoval"));
        }
        return Collections.unmodifiableSet(copy);
    }
}
