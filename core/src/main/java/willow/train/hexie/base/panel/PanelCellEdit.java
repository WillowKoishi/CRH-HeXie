package willow.train.hexie.base.panel;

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
import willow.train.hexie.base.panel.PanelFacet.ApplyOutcome;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;

/** Common semantics for extension mutations and the patches produced by the carriage editor. */
public interface PanelCellEdit {
    Cell cell();
    Map<String, String> propertyUpdates();
    Optional<CellPayload> updatedPayload();
    boolean clearNonStickerAttachments();
    List<AttachmentData> attachmentUpserts();
    Set<UUID> attachmentRemovals();

    default boolean hasPropertyUpdates() {
        return !propertyUpdates().isEmpty();
    }

    default boolean hasPayloadUpdate() {
        return updatedPayload().isPresent();
    }

    default boolean hasAttachmentMutations() {
        return clearNonStickerAttachments() || !attachmentUpserts().isEmpty() || !attachmentRemovals().isEmpty();
    }

    default boolean isEmpty() {
        return !hasPropertyUpdates() && !hasPayloadUpdate() && !hasAttachmentMutations();
    }

    default BlockStateData applyToBlockState(BlockStateData current) {
        Objects.requireNonNull(current, "current");
        if (current.isAir()) return current;
        BlockStateData next = hasPropertyUpdates() ? current.withProperties(propertyUpdates()) : current;
        return hasPayloadUpdate() ? next.withPayload(updatedPayload()) : next;
    }

    /** Implicit cleanup never detaches mechanical mounts or stickers. Explicit removals still apply. */
    static boolean clearedByPanelEdit(AttachmentData attachment) {
        return !(attachment.payload() instanceof StickerAttachmentPayload)
                && !(attachment.payload() instanceof BogeyAttachmentPayload);
    }

    static ApplyOutcome apply(PanelCellEdit edit, BlockSpace space, BlockSpace.WriteMode mode) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(mode, "mode");
        return edit.apply(space, mode, null);
    }

    static ApplyOutcome apply(PanelCellEdit edit, BlockSpaceOps.Transaction tx) {
        Objects.requireNonNull(tx, "tx");
        return edit.apply(tx.space(), tx.mode(), tx);
    }

    private ApplyOutcome apply(BlockSpace space, BlockSpace.WriteMode mode, BlockSpaceOps.Transaction tx) {
        Cell cell = cell();
        if (isEmpty() || !space.inBounds(cell)) return ApplyOutcome.NOOP;

        boolean blockChanged = false;
        if (hasPropertyUpdates() || hasPayloadUpdate()) {
            BlockStateData current = space.getBlock(cell);
            if (current != null && !current.isAir()) {
                BlockStateData next = applyToBlockState(current);
                if (!next.equals(current)) {
                    blockChanged = tx == null ? space.setBlock(cell, next, mode) : tx.setBlock(cell, next);
                }
            }
        }
        if (!hasAttachmentMutations()) {
            return blockChanged ? new ApplyOutcome(true, false, 0, 0) : ApplyOutcome.NOOP;
        }

        // Snapshot by id before writing. Some spaces expose a live collection.
        Collection<AttachmentData> live = space.attachmentsAt(cell);
        Map<UUID, AttachmentData> existing = new LinkedHashMap<>();
        if (live != null) {
            for (AttachmentData attachment : live) existing.put(attachment.attachmentId(), attachment);
        }

        Set<UUID> removals = attachmentRemovals();
        if (clearNonStickerAttachments() && !existing.isEmpty()) {
            removals = new LinkedHashSet<>();
            for (AttachmentData attachment : existing.values()) {
                if (clearedByPanelEdit(attachment)) removals.add(attachment.attachmentId());
            }
            removals.addAll(attachmentRemovals());
        }

        int removed = 0;
        for (UUID id : removals) {
            if (!existing.containsKey(id)) continue;
            if (tx == null ? space.removeAttachment(id) : tx.removeAttachment(cell, id)) {
                // A refused removal must still suppress an identical upsert.
                existing.remove(id);
                removed++;
            }
        }
        int upserted = 0;
        for (AttachmentData attachment : attachmentUpserts()) {
            if (attachment.equals(existing.get(attachment.attachmentId()))) continue;
            if (tx == null) space.putAttachment(cell, attachment);
            else tx.putAttachment(cell, attachment);
            upserted++;
        }
        return new ApplyOutcome(blockChanged, removed > 0 || upserted > 0, removed, upserted);
    }

    static Map<String, String> copyProperties(Map<String, String> raw) {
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

    static List<AttachmentData> copyUpserts(List<AttachmentData> raw) {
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

    static Set<UUID> copyRemovals(Collection<UUID> raw) {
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
