package willow.train.hexie.base.panel;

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
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * API-4: Pure-Z0 ({@code base}) strong-typed extension facet contract allowing external modules
 * and content packs to participate in iTrains carriage scanning and editing without raw SNBT or
 * opaque {@code byte[]} blobs.
 *
 * <p>Operates strictly on strong-typed Z0 {@link BlockStateData} ({@link CellPayload}),
 * {@link AttachmentData} ({@link AttachmentPayload}), {@link Cell}, and {@link BlockSpace}.
 */
public interface PanelFacet {
    int MAX_FACET_ID_LEN = 128;
    int MAX_KEY_LEN = 128;

    /** Stable unique namespaced identifier for this facet (e.g. {@code "addon:route_led"}). */
    String facetId();

    /** Localization key displayed in the iTrains Extra Facets editor (defaults to {@link #facetId()}). */
    default String displayKey() {
        return facetId();
    }

    /**
     * Counts editable target cells matching this facet within {@code cells}.
     * Returning {@code <= 0} hides this facet for the carriage.
     */
    int scanCount(List<CellView> cells);

    /**
     * Extracts initial editable key-value fields from {@code cells} for the iTrains Extra Facets UI.
     */
    Map<String, String> scanExtra(List<CellView> cells);

    /**
     * Computes strong-typed {@link CellMutation}s applying {@code draftValues} onto {@code cells}
     * without mutating any {@link BlockSpace} directly.
     */
    List<CellMutation> applyExtra(List<CellView> cells, Map<String, String> draftValues);

    // =========================================================================
    // Pure-Z0 Strong-Typed Cell View & Mutation DTOs
    // =========================================================================

    /**
     * Immutable pure-Z0 snapshot of one discovered carriage cell passed to {@link PanelFacet}s.
     */
    record CellView(
            Cell cell,
            BlockStateData state,
            List<AttachmentData> attachments,
            boolean markingSurface,
            boolean passengerDisplay,
            List<AABB> localShapeBoxes
    ) {
        public CellView {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(state, "state");
            attachments = (attachments == null || attachments.isEmpty())
                    ? List.of()
                    : List.copyOf(attachments);
            localShapeBoxes = copyBoxes(localShapeBoxes);
        }

        public CellView(Cell cell, BlockStateData state, List<AttachmentData> attachments) {
            this(cell, state, attachments, false, false, List.of());
        }

        public CellView(Cell cell, BlockStateData state) {
            this(cell, state, List.of(), false, false, List.of());
        }

        /** Captures one cell's state and typed attachments directly from a unified {@link BlockSpace}. */
        public static CellView capture(BlockSpace space, Cell cell) {
            Objects.requireNonNull(space, "space");
            Objects.requireNonNull(cell, "cell");
            BlockStateData state = Objects.requireNonNull(space.getBlock(cell), "space.getBlock(cell)");
            Collection<AttachmentData> atts = space.attachmentsAt(cell);
            List<AttachmentData> copied = (atts == null || atts.isEmpty()) ? List.of() : List.copyOf(atts);
            return new CellView(cell, state, copied, false, false, List.of());
        }

        /** Captures all unique non-air cells from {@code cells} in encounter order using {@code space}. */
        public static List<CellView> captureNonAir(BlockSpace space, Collection<Cell> cells) {
            Objects.requireNonNull(space, "space");
            if (cells == null || cells.isEmpty()) {
                return List.of();
            }
            Set<Cell> seen = new LinkedHashSet<>(cells.size());
            List<CellView> out = new ArrayList<>(cells.size());
            for (Cell c : cells) {
                if (c == null || !seen.add(c) || !space.inBounds(c)) {
                    continue;
                }
                BlockStateData st = space.getBlock(c);
                if (st == null || st.isAir()) {
                    continue;
                }
                Collection<AttachmentData> atts = space.attachmentsAt(c);
                List<AttachmentData> copied = (atts == null || atts.isEmpty()) ? List.of() : List.copyOf(atts);
                out.add(new CellView(c, st, copied, false, false, List.of()));
            }
            return out.isEmpty() ? List.of() : List.copyOf(out);
        }

        /** Captures all non-air cells enumerated by {@code space}. */
        public static List<CellView> captureSpace(BlockSpace space) {
            Objects.requireNonNull(space, "space");
            return captureNonAir(space, space.enumeratedCells());
        }

        public BlockId blockId() {
            return state.blockId();
        }

        public Map<String, String> properties() {
            return state.properties();
        }

        public Optional<CellPayload> payload() {
            return state.payload();
        }

        public <T extends CellPayload> Optional<T> payloadAs(Class<T> type) {
            return state.payloadAs(type);
        }

        public boolean isAir() {
            return state.isAir();
        }

        public Optional<String> property(String name) {
            return state.property(name);
        }

        public String propertyOrDefault(String name, String fallback) {
            return state.propertyOrDefault(name, fallback);
        }

        public boolean booleanProperty(String name, boolean fallback) {
            return state.booleanProperty(name, fallback);
        }

        public int intProperty(String name, int fallback) {
            return state.intProperty(name, fallback);
        }

        public boolean hasAttachments() {
            return !attachments.isEmpty();
        }

        public <T extends AttachmentPayload> List<AttachmentData> attachmentsOf(Class<T> payloadType) {
            Objects.requireNonNull(payloadType, "payloadType");
            if (attachments.isEmpty()) {
                return List.of();
            }
            List<AttachmentData> out = null;
            for (AttachmentData att : attachments) {
                if (payloadType.isInstance(att.payload())) {
                    if (out == null) {
                        out = new ArrayList<>();
                    }
                    out.add(att);
                }
            }
            return out == null ? List.of() : List.copyOf(out);
        }

        public boolean hasNonStickerAttachments() {
            for (AttachmentData att : attachments) {
                if (!(att.payload() instanceof StickerAttachmentPayload)) {
                    return true;
                }
            }
            return false;
        }

        public Set<AssetHash> referencedAssets() {
            Set<AssetHash> base = state.referencedAssets();
            if (attachments.isEmpty()) {
                return base;
            }
            Set<AssetHash> out = new LinkedHashSet<>(base);
            for (AttachmentData att : attachments) {
                out.addAll(att.referencedAssets());
            }
            return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
        }

        private static List<AABB> copyBoxes(List<AABB> raw) {
            if (raw == null || raw.isEmpty()) {
                return List.of();
            }
            List<AABB> out = new ArrayList<>(raw.size());
            for (AABB box : raw) {
                Objects.requireNonNull(box, "localShapeBox");
                if (!Double.isFinite(box.minX()) || !Double.isFinite(box.minY()) || !Double.isFinite(box.minZ())
                        || !Double.isFinite(box.maxX()) || !Double.isFinite(box.maxY()) || !Double.isFinite(box.maxZ())) {
                    throw new IllegalArgumentException("Non-finite local shape AABB coordinate: " + box);
                }
                out.add(box);
            }
            return List.copyOf(out);
        }
    }

    /**
     * Exact block and attachment mutation telemetry returned when applying {@link CellMutation}s
     * to a {@link BlockSpace} or {@link BlockSpaceOps.Transaction}.
     */
    record ApplyOutcome(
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

    /**
     * Strong-typed cell mutation planned by a {@link PanelFacet} (mirroring {@code TypedCellPatch}
     * strictly inside Z0 {@code base}).
     */
    record CellMutation(
            Cell cell,
            Map<String, String> propertyUpdates,
            Optional<CellPayload> updatedPayload,
            boolean clearNonStickerAttachments,
            List<AttachmentData> attachmentUpserts,
            Set<UUID> attachmentRemovals
    ) {
        public CellMutation {
            Objects.requireNonNull(cell, "cell");
            propertyUpdates = copyProperties(propertyUpdates);
            updatedPayload = updatedPayload == null ? Optional.empty() : updatedPayload;
            attachmentUpserts = copyUpserts(attachmentUpserts);
            attachmentRemovals = copyRemovals(attachmentRemovals);
        }

        public CellMutation(
                Cell cell,
                Map<String, String> propertyUpdates,
                CellPayload updatedPayload,
                boolean clearNonStickerAttachments
        ) {
            this(cell, propertyUpdates, Optional.ofNullable(updatedPayload),
                    clearNonStickerAttachments, List.of(), Set.of());
        }

        public static CellMutation properties(Cell cell, Map<String, String> propertyUpdates) {
            return new CellMutation(cell, propertyUpdates, Optional.empty(), false, List.of(), Set.of());
        }

        public static CellMutation property(Cell cell, String key, String value) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(value, "value");
            return properties(cell, Map.of(key, value));
        }

        public static CellMutation payload(Cell cell, CellPayload updatedPayload) {
            return payload(cell, updatedPayload, false);
        }

        public static CellMutation payload(
                Cell cell, CellPayload updatedPayload, boolean clearNonStickerAttachments) {
            Objects.requireNonNull(updatedPayload, "updatedPayload");
            return new CellMutation(cell, Map.of(), Optional.of(updatedPayload),
                    clearNonStickerAttachments, List.of(), Set.of());
        }

        public static CellMutation stateAndPayload(
                Cell cell,
                Map<String, String> propertyUpdates,
                CellPayload updatedPayload,
                boolean clearNonStickerAttachments
        ) {
            return new CellMutation(cell, propertyUpdates, Optional.ofNullable(updatedPayload),
                    clearNonStickerAttachments, List.of(), Set.of());
        }

        public static CellMutation clearNonStickers(Cell cell) {
            return new CellMutation(cell, Map.of(), Optional.empty(), true, List.of(), Set.of());
        }

        public static CellMutation upsertAttachment(Cell cell, AttachmentData attachment) {
            Objects.requireNonNull(attachment, "attachment");
            return new CellMutation(cell, Map.of(), Optional.empty(), false, List.of(attachment), Set.of());
        }

        public static CellMutation removeAttachments(Cell cell, Collection<UUID> attachmentIds) {
            return new CellMutation(cell, Map.of(), Optional.empty(), false, List.of(), copyRemovals(attachmentIds));
        }

        public boolean hasPropertyUpdates() {
            return !propertyUpdates.isEmpty();
        }

        public boolean hasPayloadUpdate() {
            return updatedPayload.isPresent();
        }

        public boolean hasAttachmentMutations() {
            return clearNonStickerAttachments || !attachmentUpserts.isEmpty() || !attachmentRemovals.isEmpty();
        }

        public boolean isEmpty() {
            return !hasPropertyUpdates() && !hasPayloadUpdate() && !hasAttachmentMutations();
        }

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

        public ApplyOutcome applyTo(BlockSpace space) {
            return applyTo(space, BlockSpace.WriteMode.NORMAL);
        }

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
                Collection<AttachmentData> live = space.attachmentsAt(cell);
                List<AttachmentData> existing = (live == null || live.isEmpty())
                        ? List.of() : List.copyOf(live);
                Map<UUID, AttachmentData> existingById = indexById(existing);
                Set<UUID> removedIds = new LinkedHashSet<>();

                if (clearNonStickerAttachments) {
                    for (AttachmentData att : existing) {
                        if (!(att.payload() instanceof StickerAttachmentPayload)) {
                            UUID id = att.attachmentId();
                            if (removedIds.add(id) && space.removeAttachment(id)) {
                                removed++;
                            }
                        }
                    }
                }
                for (UUID id : attachmentRemovals) {
                    if (existingById.containsKey(id) && removedIds.add(id) && space.removeAttachment(id)) {
                        removed++;
                    }
                }
                for (AttachmentData att : attachmentUpserts) {
                    UUID id = att.attachmentId();
                    if (!removedIds.contains(id) && att.equals(existingById.get(id))) {
                        continue;
                    }
                    space.putAttachment(cell, att);
                    upserted++;
                }
            }

            return new ApplyOutcome(blockMutated, removed > 0 || upserted > 0, removed, upserted);
        }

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
                Collection<AttachmentData> live = space.attachmentsAt(cell);
                List<AttachmentData> existing = (live == null || live.isEmpty())
                        ? List.of() : List.copyOf(live);
                Map<UUID, AttachmentData> existingById = indexById(existing);
                Set<UUID> removedIds = new LinkedHashSet<>();

                if (clearNonStickerAttachments) {
                    for (AttachmentData att : existing) {
                        if (!(att.payload() instanceof StickerAttachmentPayload)) {
                            UUID id = att.attachmentId();
                            if (removedIds.add(id) && tx.removeAttachment(cell, id)) {
                                removed++;
                            }
                        }
                    }
                }
                for (UUID id : attachmentRemovals) {
                    if (existingById.containsKey(id) && removedIds.add(id) && tx.removeAttachment(cell, id)) {
                        removed++;
                    }
                }
                for (AttachmentData att : attachmentUpserts) {
                    UUID id = att.attachmentId();
                    if (!removedIds.contains(id) && att.equals(existingById.get(id))) {
                        continue;
                    }
                    tx.putAttachment(cell, att);
                    upserted++;
                }
            }

            return new ApplyOutcome(blockMutated, removed > 0 || upserted > 0, removed, upserted);
        }

        private static Map<UUID, AttachmentData> indexById(List<AttachmentData> list) {
            if (list.isEmpty()) {
                return Map.of();
            }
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

    /** Immutable pure-Z0 scan output produced by one registered {@link PanelFacet}. */
    record FacetScan(
            String facetId,
            String displayKey,
            int hitCount,
            Map<String, String> values
    ) {
        public FacetScan {
            facetId = ITrainsPresets.clean(facetId, MAX_FACET_ID_LEN).trim();
            if (facetId.isEmpty()) {
                throw new IllegalArgumentException("FacetScan facetId must be non-blank");
            }
            displayKey = ITrainsPresets.clean(displayKey, MAX_FACET_ID_LEN).trim();
            if (displayKey.isEmpty()) {
                displayKey = facetId;
            }
            hitCount = Math.max(0, hitCount);
            values = sanitizeValues(values);
        }

        static Map<String, String> sanitizeValues(Map<String, String> raw) {
            if (raw == null || raw.isEmpty()) {
                return Map.of();
            }
            Map<String, String> copy = new LinkedHashMap<>(raw.size());
            for (Map.Entry<String, String> e : raw.entrySet()) {
                if (e.getKey() == null) continue;
                String k = ITrainsPresets.clean(e.getKey(), MAX_KEY_LEN).trim();
                if (k.isEmpty()) continue;
                String v = ITrainsPresets.clean(e.getValue(), ITrainsPresets.MAX_SIGN_TEXT);
                copy.put(k, v);
            }
            return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
        }
    }

    // =========================================================================
    // Thread-Safe Insertion-Ordered Registry
    // =========================================================================

    final class Registry {
        private final Map<String, PanelFacet> facets = new LinkedHashMap<>();

        public Registry() {}

        public synchronized void register(PanelFacet facet) {
            Objects.requireNonNull(facet, "facet");
            String id = Objects.requireNonNull(facet.facetId(), "facetId");
            if (id.isBlank() || !id.equals(id.trim()) || id.length() > MAX_FACET_ID_LEN) {
                throw new IllegalArgumentException("Invalid PanelFacet id: '" + id + "'");
            }
            if (facets.putIfAbsent(id, facet) != null) {
                throw new IllegalStateException("Duplicate PanelFacet: " + id);
            }
        }

        public synchronized boolean unregister(String facetId) {
            return facetId != null && facets.remove(facetId) != null;
        }

        public synchronized PanelFacet get(String facetId) {
            return facetId == null ? null : facets.get(facetId);
        }

        public synchronized Optional<PanelFacet> find(String facetId) {
            return Optional.ofNullable(get(facetId));
        }

        public synchronized List<PanelFacet> all() {
            return facets.isEmpty() ? List.of() : List.copyOf(facets.values());
        }

        public synchronized boolean isEmpty() {
            return facets.isEmpty();
        }

        public synchronized int size() {
            return facets.size();
        }

        public synchronized void clear() {
            facets.clear();
        }
    }
}
