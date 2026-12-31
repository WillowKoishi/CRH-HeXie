package willow.train.hexie.base.space.payload;

import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;

/**
 * Pure-Java sealed Single Source of Truth (SSOT) for typed {@code BlockSpace} attachments
 * (custom stickers, surface signage attachments, and opaque third-party fallbacks).
 */
public sealed interface AttachmentPayload permits
        StickerAttachmentPayload,
        SignageAttachmentPayload,
        OpaqueAttachmentPayload,
        BogeyAttachmentPayload {

    int TAG_STICKER = 0x01;
    int TAG_SIGNAGE = 0x02;
    int TAG_OPAQUE = 0x03;
    int TAG_BOGEY = 0x04;
    int TAG_DECAL_FRAGMENT = 0x05;
    int TAG_LAYERED_DECAL_FRAGMENT = 0x06;
    int TAG_WINDOW_MOTION = 0x07;
    int TAG_LINKED_WINDOW = 0x08;

    /** Binary discriminant tag for {@link CellPayloadBinaryCodec}. */
    int typeTag();

    /**
     * Pure-Java horizontal clockwise 90-degree rotation ({@code steps} normalized mod 4 into {@code 0..3}).
     */
    default AttachmentPayload rotateCW(int steps) {
        return this;
    }

    /** All content-addressed SHA-256 {@link AssetHash}es referenced by this attachment payload. */
    default Set<AssetHash> referencedAssets() {
        return Set.of();
    }
}
