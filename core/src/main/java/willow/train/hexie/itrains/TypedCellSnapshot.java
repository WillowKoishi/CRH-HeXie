package willow.train.hexie.itrains;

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
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.SignageAttachmentPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java immutable snapshot of one discovered static or running carriage cell for iTrains
 * scanning, facet editing, and 3D stage extraction.
 *
 * <p>Wraps Z0's canonical {@link BlockStateData} ({@link BlockId}, blockstate properties, optional
 * strong-typed {@link CellPayload}) together with strong-typed cell {@link AttachmentData}
 * ({@link AttachmentPayload}s including stickers and surface signage), surface-role flags, and
 * exact cell-local picking shape boxes ({@link AABB}).
 */
public record TypedCellSnapshot(
        Cell cell,
        BlockId blockId,
        Map<String, String> properties,
        Optional<CellPayload> payload,
        List<AttachmentData> attachments,
        boolean markingSurface,
        boolean passengerDisplay,
        List<AABB> localShapeBoxes
) {
    public TypedCellSnapshot {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(blockId, "blockId");
        properties = copyProperties(properties);
        payload = payload == null ? Optional.empty() : payload;
        attachments = copyAttachments(attachments);
        localShapeBoxes = copyBoxes(localShapeBoxes);
    }

    /**
     * Convenience constructor matching the 7-field iTrains cell snapshot contract with nullable
     * {@link CellPayload} and no cell attachments.
     */
    public TypedCellSnapshot(
            Cell cell,
            BlockId blockId,
            Map<String, String> properties,
            CellPayload payload,
            boolean markingSurface,
            boolean passengerDisplay,
            List<AABB> localShapeBoxes
    ) {
        this(cell, blockId, properties, Optional.ofNullable(payload), List.of(),
                markingSurface, passengerDisplay, localShapeBoxes);
    }

    /** Wraps a Z0 {@link BlockStateData} at {@code cell} with no attachments or extra surface metadata. */
    public static TypedCellSnapshot fromBlockState(Cell cell, BlockStateData state) {
        return fromBlockState(cell, state, List.of(), false, false, List.of());
    }

    /** Wraps a Z0 {@link BlockStateData} together with typed cell attachments and surface/shape metadata. */
    public static TypedCellSnapshot fromBlockState(
            Cell cell,
            BlockStateData state,
            Collection<AttachmentData> attachments,
            boolean markingSurface,
            boolean passengerDisplay,
            List<AABB> localShapeBoxes
    ) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(state, "state");
        List<AttachmentData> copiedAttachments = copyAttachmentCollection(attachments);
        return new TypedCellSnapshot(
                cell,
                state.blockId(),
                state.properties(),
                state.payload(),
                copiedAttachments,
                markingSurface,
                passengerDisplay,
                localShapeBoxes
        );
    }

    /** Captures a single cell's block state and typed attachments directly from a unified {@link BlockSpace}. */
    public static TypedCellSnapshot capture(BlockSpace space, Cell cell) {
        return capture(space, cell, false, false, List.of());
    }

    /**
     * Captures a single cell's block state and typed attachments from a unified {@link BlockSpace}
     * alongside surface capability flags and cell-local picking shape boxes.
     */
    public static TypedCellSnapshot capture(
            BlockSpace space,
            Cell cell,
            boolean markingSurface,
            boolean passengerDisplay,
            List<AABB> localShapeBoxes
    ) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        BlockStateData state = Objects.requireNonNull(space.getBlock(cell), "space.getBlock(cell)");
        return fromBlockState(cell, state, space.attachmentsAt(cell),
                markingSurface, passengerDisplay, localShapeBoxes);
    }

    /**
     * Captures all unique non-air cells from {@code cells} in encounter order using {@code space}.
     */
    public static List<TypedCellSnapshot> captureNonAir(BlockSpace space, Collection<Cell> cells) {
        Objects.requireNonNull(space, "space");
        if (cells == null || cells.isEmpty()) {
            return List.of();
        }
        Set<Cell> seen = new LinkedHashSet<>(cells.size());
        List<TypedCellSnapshot> out = new ArrayList<>(cells.size());
        for (Cell cell : cells) {
            if (cell == null || !seen.add(cell)) continue;
            BlockStateData state = space.getBlock(cell);
            if (state == null || state.isAir()) continue;
            out.add(fromBlockState(cell, state, space.attachmentsAt(cell), false, false, List.of()));
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** Captures all non-air cells enumerated by {@code space} (e.g. a carriage space or {@code ScopedBlockSpace}). */
    public static List<TypedCellSnapshot> captureSpace(BlockSpace space) {
        Objects.requireNonNull(space, "space");
        return captureNonAir(space, space.enumeratedCells());
    }

    /** Converts this snapshot's block state and typed {@link CellPayload} back into a Z0 {@link BlockStateData}. */
    public BlockStateData toBlockStateData() {
        return new BlockStateData(blockId, properties, payload);
    }

    public boolean isAir() {
        return blockId.isAir();
    }

    public boolean isWaterlogged() {
        return "true".equals(properties.get("waterlogged"));
    }

    public boolean hasProperty(String name) {
        return properties.containsKey(Objects.requireNonNull(name, "name"));
    }

    public Optional<String> property(String name) {
        return Optional.ofNullable(properties.get(Objects.requireNonNull(name, "name")));
    }

    public String propertyOrDefault(String name, String fallback) {
        return properties.getOrDefault(Objects.requireNonNull(name, "name"), fallback);
    }

    public boolean booleanProperty(String name, boolean fallback) {
        String raw = properties.get(Objects.requireNonNull(name, "name"));
        if ("true".equals(raw)) return true;
        if ("false".equals(raw)) return false;
        return fallback;
    }

    public int intProperty(String name, int fallback) {
        String raw = properties.get(Objects.requireNonNull(name, "name"));
        if (raw == null) return fallback;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /** Parses the horizontal {@code facing} property ({@code north/east/south/west}), or {@code null}. */
    public Face horizontalFacing() {
        return BlockStateData.parseHorizontalFace(properties.get("facing"));
    }

    public boolean isAxisX() {
        return "x".equals(properties.get("axis"));
    }

    public boolean isAxisZ() {
        return "z".equals(properties.get("axis"));
    }

    /**
     * Resolves a {@code PartMemberBlock}'s owner cell from biased integer properties
     * {@code owner_x}, {@code owner_y}, {@code owner_z} in {@code [0, 6]} using
     * {@link BlockStateData#OWNER_OFFSET_BIAS} ({@code 3}).
     */
    public Optional<Cell> partOwnerCell() {
        String oxRaw = properties.get("owner_x");
        String oyRaw = properties.get("owner_y");
        String ozRaw = properties.get("owner_z");
        if (oxRaw == null || oyRaw == null || ozRaw == null) {
            return Optional.empty();
        }
        try {
            int ox = Integer.parseInt(oxRaw);
            int oy = Integer.parseInt(oyRaw);
            int oz = Integer.parseInt(ozRaw);
            int max = BlockStateData.MAX_OWNER_PROPERTY_VALUE;
            if (ox < 0 || ox > max || oy < 0 || oy > max || oz < 0 || oz > max) {
                return Optional.empty();
            }
            int bias = BlockStateData.OWNER_OFFSET_BIAS;
            return Optional.of(new Cell(
                    cell.x() + (ox - bias),
                    cell.y() + (oy - bias),
                    cell.z() + (oz - bias)
            ));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    public boolean hasPayload() {
        return payload.isPresent();
    }

    /** Returns the unwrapped {@link CellPayload} or {@code null} when absent. */
    public CellPayload payloadOrNull() {
        return payload.orElse(null);
    }

    public <T extends CellPayload> Optional<T> payloadAs(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return payload.filter(type::isInstance).map(type::cast);
    }

    public boolean hasAttachments() {
        return !attachments.isEmpty();
    }

    /** Returns all typed attachments at this cell whose payload is an instance of {@code payloadType}. */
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

    /** Returns all strong-typed sticker payloads ({@code WINDOW} and {@code DECAL}) anchored at this cell. */
    public List<StickerAttachmentPayload> stickers() {
        if (attachments.isEmpty()) {
            return List.of();
        }
        List<StickerAttachmentPayload> out = null;
        for (AttachmentData att : attachments) {
            if (att.payload() instanceof StickerAttachmentPayload sticker) {
                if (out == null) {
                    out = new ArrayList<>();
                }
                out.add(sticker);
            }
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    /** Returns all strong-typed surface signage attachment payloads anchored at this cell. */
    public List<SignageAttachmentPayload> signageAttachments() {
        if (attachments.isEmpty()) {
            return List.of();
        }
        List<SignageAttachmentPayload> out = null;
        for (AttachmentData att : attachments) {
            if (att.payload() instanceof SignageAttachmentPayload signage) {
                if (out == null) {
                    out = new ArrayList<>();
                }
                out.add(signage);
            }
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    public boolean hasStickers() {
        for (AttachmentData att : attachments) {
            if (att.payload() instanceof StickerAttachmentPayload) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns {@code true} iff this cell carries any non-sticker attachment (such as surface signage
     * or third-party attachments) that {@link TypedCellPatch#clearNonStickerAttachments()} would remove.
     */
    public boolean hasNonStickerAttachments() {
        for (AttachmentData att : attachments) {
            if (!(att.payload() instanceof StickerAttachmentPayload)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasLocalShapeBoxes() {
        return !localShapeBoxes.isEmpty();
    }

    /** Returns all content-addressed SHA-256 {@link AssetHash}es referenced by this cell's payload and attachments. */
    public Set<AssetHash> referencedAssets() {
        Set<AssetHash> payloadAssets = payload.map(CellPayload::referencedAssets).orElse(Set.of());
        if (attachments.isEmpty()) {
            return payloadAssets;
        }
        Set<AssetHash> out = new LinkedHashSet<>(payloadAssets);
        for (AttachmentData att : attachments) {
            out.addAll(att.referencedAssets());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    public TypedCellSnapshot withProperty(String key, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        if (value.equals(properties.get(key))) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(properties);
        next.put(key, value);
        return new TypedCellSnapshot(cell, blockId, next, payload, attachments,
                markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withProperties(Map<String, String> additions) {
        Objects.requireNonNull(additions, "additions");
        if (additions.isEmpty()) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(properties);
        for (Map.Entry<String, String> e : additions.entrySet()) {
            String k = Objects.requireNonNull(e.getKey(), "property key");
            String v = Objects.requireNonNull(e.getValue(), "property value");
            next.put(k, v);
        }
        return next.equals(properties)
                ? this
                : new TypedCellSnapshot(cell, blockId, next, payload, attachments,
                        markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withoutProperty(String key) {
        Objects.requireNonNull(key, "key");
        if (!properties.containsKey(key)) {
            return this;
        }
        Map<String, String> next = new LinkedHashMap<>(properties);
        next.remove(key);
        return new TypedCellSnapshot(cell, blockId, next, payload, attachments,
                markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withPayload(CellPayload nextPayload) {
        Optional<CellPayload> wrapped = Optional.ofNullable(nextPayload);
        return wrapped.equals(payload)
                ? this
                : new TypedCellSnapshot(cell, blockId, properties, wrapped, attachments,
                        markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withPayload(Optional<CellPayload> nextPayload) {
        Objects.requireNonNull(nextPayload, "nextPayload");
        return nextPayload.equals(payload)
                ? this
                : new TypedCellSnapshot(cell, blockId, properties, nextPayload, attachments,
                        markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withoutPayload() {
        return payload.isEmpty()
                ? this
                : new TypedCellSnapshot(cell, blockId, properties, Optional.empty(), attachments,
                        markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withAttachments(Collection<AttachmentData> nextAttachments) {
        List<AttachmentData> copied = copyAttachmentCollection(nextAttachments);
        return copied.equals(attachments)
                ? this
                : new TypedCellSnapshot(cell, blockId, properties, payload, copied,
                        markingSurface, passengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withFlags(boolean nextMarkingSurface, boolean nextPassengerDisplay) {
        if (nextMarkingSurface == markingSurface && nextPassengerDisplay == passengerDisplay) {
            return this;
        }
        return new TypedCellSnapshot(cell, blockId, properties, payload, attachments,
                nextMarkingSurface, nextPassengerDisplay, localShapeBoxes);
    }

    public TypedCellSnapshot withLocalShapeBoxes(List<AABB> nextBoxes) {
        List<AABB> copied = copyBoxes(nextBoxes);
        return copied.equals(localShapeBoxes)
                ? this
                : new TypedCellSnapshot(cell, blockId, properties, payload, attachments,
                        markingSurface, passengerDisplay, copied);
    }

    /**
     * Applies {@code patch} (which must target {@link #cell()}) in memory, mirroring
     * {@link TypedCellPatch#applyTo(BlockSpace)} semantics for live 3D stage updates and tests.
     */
    public TypedCellSnapshot withPatch(TypedCellPatch patch) {
        Objects.requireNonNull(patch, "patch");
        if (!cell.equals(patch.cell())) {
            throw new IllegalArgumentException(
                    "Patch target cell " + patch.cell() + " does not match snapshot cell " + cell);
        }
        if (patch.isEmpty()) {
            return this;
        }

        Map<String, String> nextProps = properties;
        Optional<CellPayload> nextPayload = payload;
        if (!isAir()) {
            if (patch.hasPropertyUpdates()) {
                Map<String, String> merged = new LinkedHashMap<>(properties);
                merged.putAll(patch.propertyUpdates());
                if (!merged.equals(properties)) {
                    nextProps = merged;
                }
            }
            if (patch.hasPayloadUpdate()) {
                nextPayload = patch.updatedPayload();
            }
        }

        List<AttachmentData> nextAttachments = attachments;
        if (patch.hasAttachmentMutations()) {
            Map<UUID, AttachmentData> byId = new LinkedHashMap<>(attachments.size() + patch.attachmentUpserts().size());
            for (AttachmentData att : attachments) {
                if (patch.clearNonStickerAttachments()
                        && !(att.payload() instanceof StickerAttachmentPayload)) {
                    continue;
                }
                byId.put(att.attachmentId(), att);
            }
            for (UUID removedId : patch.attachmentRemovals()) {
                byId.remove(removedId);
            }
            for (AttachmentData upsert : patch.attachmentUpserts()) {
                byId.put(upsert.attachmentId(), upsert);
            }
            List<AttachmentData> candidate = byId.isEmpty() ? List.of() : List.copyOf(byId.values());
            if (!candidate.equals(attachments)) {
                nextAttachments = candidate;
            }
        }

        if (nextProps == properties && nextPayload.equals(payload) && nextAttachments == attachments) {
            return this;
        }
        return new TypedCellSnapshot(cell, blockId, nextProps, nextPayload, nextAttachments,
                markingSurface, passengerDisplay, localShapeBoxes);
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

    private static List<AttachmentData> copyAttachments(List<AttachmentData> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return List.copyOf(raw);
    }

    private static List<AttachmentData> copyAttachmentCollection(Collection<AttachmentData> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return List.copyOf(raw);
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
