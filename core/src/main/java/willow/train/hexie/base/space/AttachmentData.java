package willow.train.hexie.base.space;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.OpaqueAttachmentPayload;
import willow.train.hexie.base.space.payload.SignageAttachmentPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java strong-typed attachment entry bound to a cell inside a {@link BlockSpace}
 * (e.g. custom stickers, surface signage attachments, or opaque third-party fallbacks).
 *
 * <p>Replaces raw opaque {@code byte[]} payloads with the sealed {@link AttachmentPayload} hierarchy.
 */
public record AttachmentData(UUID attachmentId, BlockId kind, AttachmentPayload payload) {
    public static final BlockId KIND_STICKER = BlockId.hexie("sticker");
    public static final BlockId KIND_SIGNAGE = BlockId.hexie("signage_attachment");
    public static final BlockId KIND_CUSTOM = BlockId.hexie("custom_attachment");
    public static final BlockId KIND_BOGEY = BlockId.hexie("bogey_attachment");

    public AttachmentData {
        Objects.requireNonNull(attachmentId, "attachmentId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(payload, "payload");
    }

    /** Creates a sticker attachment preserving the sticker's canonical UUID as {@link #attachmentId()}. */
    public static AttachmentData sticker(StickerAttachmentPayload sticker) {
        Objects.requireNonNull(sticker, "sticker");
        return new AttachmentData(sticker.id(), KIND_STICKER, sticker);
    }

    /** Creates a surface signage attachment. */
    public static AttachmentData signage(UUID attachmentId, SignageAttachmentPayload signage) {
        return new AttachmentData(attachmentId, KIND_SIGNAGE, signage);
    }

    /** Creates a bogey attachment bound to any arbitrary floor block cell. */
    public static AttachmentData bogey(BogeyAttachmentPayload bogey) {
        Objects.requireNonNull(bogey, "bogey");
        return new AttachmentData(bogey.id(), KIND_BOGEY, bogey);
    }

    /** Creates an opaque third-party fallback attachment. */
    public static AttachmentData opaque(UUID attachmentId, BlockId kind, byte[] data) {
        Objects.requireNonNull(kind, "kind");
        return new AttachmentData(attachmentId, kind, new OpaqueAttachmentPayload(kind.toString(), data));
    }

    /** Convenience alias for {@link #attachmentId()}. */
    public UUID id() {
        return attachmentId;
    }

    public <T extends AttachmentPayload> Optional<T> payloadAs(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return type.isInstance(payload) ? Optional.of(type.cast(payload)) : Optional.empty();
    }

    /** Returns the embedded anchor cell when carried by the payload (e.g. {@link StickerAttachmentPayload} or {@link BogeyAttachmentPayload}). */
    public Optional<Cell> anchorCell() {
        if (payload instanceof StickerAttachmentPayload sticker) {
            return Optional.of(sticker.anchorCell());
        }
        if (payload instanceof BogeyAttachmentPayload bogey) {
            return Optional.of(bogey.anchorCell());
        }
        return Optional.empty();
    }

    /** Returns a copy with a fresh attachment UUID (synchronizing embedded payload IDs). */
    public AttachmentData withId(UUID nextId) {
        Objects.requireNonNull(nextId, "nextId");
        if (nextId.equals(attachmentId)) {
            return this;
        }
        AttachmentPayload nextPayload = payload instanceof StickerAttachmentPayload sticker
                ? sticker.withNewId(nextId)
                : (payload instanceof BogeyAttachmentPayload bogey ? bogey.withNewId(nextId) : payload);
        return new AttachmentData(nextId, kind, nextPayload);
    }

    public AttachmentData withPayload(AttachmentPayload nextPayload) {
        Objects.requireNonNull(nextPayload, "nextPayload");
        return nextPayload.equals(payload) ? this : new AttachmentData(attachmentId, kind, nextPayload);
    }

    /** A copy gets fresh attachment ids and a single fresh id per original multi-owner decal. */
    public AttachmentData copy(java.util.Map<UUID, UUID> placements) {
        AttachmentData result = withId(UUID.randomUUID());
        if (payload instanceof StickerAttachmentPayload original && original.member() != null) {
            var sticker = (StickerAttachmentPayload) result.payload;
            return result.withPayload(sticker.withMember(original.member().copy(placements)));
        }
        if (result.payload instanceof StickerAttachmentPayload sticker && sticker.fragment() != null) {
            return result.withPayload(sticker.copyPlacement(placements));
        }
        return result;
    }

    /** Rotates this attachment CW in 90-degree increments in place. */
    public AttachmentData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) {
            return this;
        }
        AttachmentPayload rotated = payload.rotateCW(s);
        return rotated.equals(payload) ? this : new AttachmentData(attachmentId, kind, rotated);
    }

    /**
     * Rotates this attachment CW in 90-degree increments and updates any embedded anchor cell
     * (such as {@link StickerAttachmentPayload#anchorCell()}) to {@code newAnchorCell}.
     */
    public AttachmentData rotateCW(int steps, Cell newAnchorCell) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        AttachmentPayload rotated;
        if (payload instanceof StickerAttachmentPayload sticker) {
            rotated = sticker.rotateCW(s, newAnchorCell);
        } else if (payload instanceof BogeyAttachmentPayload bogey) {
            rotated = bogey.rotateCW(s, newAnchorCell);
        } else {
            rotated = s == 0 ? payload : payload.rotateCW(s);
        }
        return rotated.equals(payload) ? this : new AttachmentData(attachmentId, kind, rotated);
    }

    /** All content-addressed SHA-256 {@link AssetHash}es referenced by this attachment's {@link #payload()}. */
    public Set<AssetHash> referencedAssets() {
        return payload.referencedAssets();
    }
}
