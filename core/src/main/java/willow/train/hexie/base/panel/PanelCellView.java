package willow.train.hexie.base.panel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;

/** Typed cell data shared by the carriage editor and extension facets. */
public interface PanelCellView {
    Cell cell();
    Optional<CellPayload> payload();
    List<AttachmentData> attachments();
    List<AABB> localShapeBoxes();
    boolean markingSurface();
    boolean passengerDisplay();

    default <T extends CellPayload> Optional<T> payloadAs(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return payload().filter(type::isInstance).map(type::cast);
    }

    default boolean hasAttachments() {
        return !attachments().isEmpty();
    }

    default <T extends AttachmentPayload> List<AttachmentData> attachmentsOf(Class<T> payloadType) {
        Objects.requireNonNull(payloadType, "payloadType");
        if (!hasAttachments()) return List.of();
        return attachments().stream().filter(att -> payloadType.isInstance(att.payload())).toList();
    }

    /** Whether implicit panel cleanup would remove anything. */
    default boolean hasNonStickerAttachments() {
        for (AttachmentData attachment : attachments()) {
            if (PanelCellEdit.clearedByPanelEdit(attachment)) return true;
        }
        return false;
    }

    default Set<AssetHash> referencedAssets() {
        return referencedAssets(payload(), attachments());
    }

    static Set<AssetHash> referencedAssets(Optional<CellPayload> payload, List<AttachmentData> attachments) {
        Set<AssetHash> base = payload.map(CellPayload::referencedAssets).orElse(Set.of());
        if (attachments.isEmpty()) return base;
        Set<AssetHash> all = new LinkedHashSet<>(base);
        for (AttachmentData attachment : attachments) all.addAll(attachment.referencedAssets());
        return all.isEmpty() ? Set.of() : Collections.unmodifiableSet(all);
    }

    static List<AttachmentData> copyAttachments(Collection<AttachmentData> raw) {
        return raw == null || raw.isEmpty() ? List.of() : List.copyOf(raw);
    }

    static List<AABB> copyBoxes(List<AABB> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        List<AABB> boxes = List.copyOf(raw);
        for (AABB box : boxes) {
            if (!Double.isFinite(box.minX()) || !Double.isFinite(box.minY()) || !Double.isFinite(box.minZ())
                    || !Double.isFinite(box.maxX()) || !Double.isFinite(box.maxY()) || !Double.isFinite(box.maxZ())) {
                throw new IllegalArgumentException("Non-finite local shape AABB coordinate: " + box);
            }
        }
        return boxes;
    }

    @FunctionalInterface
    interface Factory<T extends PanelCellView> {
        T create(Cell cell, BlockStateData state, List<AttachmentData> attachments);
    }

    /** Read each in-bounds position once, in encounter order. */
    static <T extends PanelCellView> List<T> captureNonAir(
            BlockSpace space, Collection<Cell> cells, Factory<T> factory) {
        Objects.requireNonNull(space, "space");
        if (cells == null || cells.isEmpty()) return List.of();
        Set<Cell> seen = new LinkedHashSet<>(cells.size());
        List<T> out = new ArrayList<>(cells.size());
        for (Cell cell : cells) {
            if (cell == null || !seen.add(cell) || !space.inBounds(cell)) continue;
            BlockStateData state = space.getBlock(cell);
            if (state == null || state.isAir()) continue;
            out.add(factory.create(cell, state, copyAttachments(space.attachmentsAt(cell))));
        }
        return List.copyOf(out);
    }
}
