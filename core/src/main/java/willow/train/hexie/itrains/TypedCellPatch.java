package willow.train.hexie.itrains;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.panel.PanelCellEdit;
import willow.train.hexie.base.panel.PanelCellView;
import willow.train.hexie.base.panel.PanelFacet;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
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
) implements PanelCellEdit {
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
        propertyUpdates = PanelCellEdit.copyProperties(propertyUpdates);
        updatedPayload = updatedPayload == null ? Optional.empty() : updatedPayload;
        attachmentUpserts = PanelCellEdit.copyUpserts(attachmentUpserts);
        attachmentRemovals = PanelCellEdit.copyRemovals(attachmentRemovals);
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
        return new TypedCellPatch(cell, Map.of(), Optional.empty(), false, List.of(), PanelCellEdit.copyRemovals(attachmentIds));
    }

    /** Returns the unwrapped replacement {@link CellPayload}, or {@code null} if payload is unchanged. */
    public CellPayload updatedPayloadOrNull() {
        return updatedPayload.orElse(null);
    }

    public <T extends CellPayload> Optional<T> updatedPayloadAs(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return updatedPayload.filter(type::isInstance).map(type::cast);
    }

    public boolean isNoOp() {
        return isEmpty();
    }

    /** Returns all content-addressed SHA-256 {@link AssetHash}es referenced by this patch's payload and upserts. */
    public Set<AssetHash> referencedAssets() {
        return PanelCellView.referencedAssets(updatedPayload, attachmentUpserts);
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
        return outcome(PanelCellEdit.apply(this, space, mode));
    }

    /** Route every write through the transaction so the entire patch can be rolled back. */
    public ApplyOutcome applyTo(BlockSpaceOps.Transaction tx) {
        return outcome(PanelCellEdit.apply(this, tx));
    }

    private static ApplyOutcome outcome(PanelFacet.ApplyOutcome result) {
        return result.anyMutated()
                ? new ApplyOutcome(result.blockMutated(), result.attachmentsMutated(),
                        result.removedAttachments(), result.upsertedAttachments())
                : ApplyOutcome.NOOP;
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
            if (later.clearNonStickerAttachments && PanelCellEdit.clearedByPanelEdit(att)) {
                // The first upsert may have replaced a protected attachment with the same id.
                mergedRemovals.add(att.attachmentId());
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
}
