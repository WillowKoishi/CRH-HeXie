package willow.train.hexie.custom.sticker;

import java.awt.image.BufferedImage;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.asset.ImageLimits;

/**
 * Pure-Java PNG validation for sticker decals usable on headless dedicated servers.
 * Validates PNG magic header, decoded dimensions, total pixel area, and full decode before persisting.
 */
public final class StickerImageValidation {
    public static final int MAX_DIMENSION = 8192;
    public static final long MAX_PIXELS = 16_777_216L; // 4096 x 4096
    private static final ImageLimits LIMITS = new ImageLimits(MAX_DIMENSION, MAX_PIXELS);
    public static final int MAX_BYTES = AssetKind.STICKER_PNG.maxBytes(); // 2 MiB

    private StickerImageValidation() {}

    public static boolean isValid(byte[] bytes) {
        return isValid(bytes, MAX_BYTES);
    }

    public static boolean isValid(byte[] bytes, int maxBytes) {
        return decodeAndValidate(bytes, maxBytes) != null;
    }

    /** Retain the pixels from the validation pass when the client also needs an RGBA texture. */
    public static BufferedImage decodeAndValidate(byte[] bytes, int maxBytes) {
        if (bytes == null || bytes.length < 24 || bytes.length > maxBytes) {
            return null;
        }
        if ((bytes[0] & 0xFF) != 137 || bytes[1] != 80 || bytes[2] != 78 || bytes[3] != 71) {
            return null;
        }
        return LIMITS.decode(bytes);
    }
}
