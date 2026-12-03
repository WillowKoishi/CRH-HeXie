package willow.train.hexie.core.paint;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Constants and SHA-256 content-addressing utilities for Free Paint (随心画 / 随心涂). */
public final class PaintLimits {
    public static final int MAX_PNG_BYTES = 16 * 1024; // 16 KiB per 16x16 or 32x32 RGBA PNG
    public static final int MIN_THICKNESS = 1;
    public static final int MAX_THICKNESS = 16;
    public static final int DEFAULT_THICKNESS = 2; // Matches 25G carriage panel (2/16 block)
    public static final int MIN_DEPTH_OFFSET = -8;
    public static final int MAX_DEPTH_OFFSET = 15;
    public static final int DEFAULT_DEPTH_OFFSET = 0;
    public static final int MAX_BATCH_REQUEST = 16;
    public static final int MAX_PRESET_NAME_LENGTH = 32;
    public static final int MAX_PRESETS = 256;
    public static final long GC_GRACE_PERIOD_MS = 5L * 60L * 1000L; // 5 minutes before unreferenced blob eviction
    public static final String DEFAULT_25G_PANEL_TEXTURE = "hexie:textures/block/carriage25/25g/carriage25g_panel_bottom.png";

    private static final Pattern HEX_SHA256 = Pattern.compile("^[0-9a-f]{64}$");

    private PaintLimits() {}

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static boolean isValidHash(String hash) {
        return hash != null && HEX_SHA256.matcher(hash).matches();
    }

    public static int clampThickness(int thickness) {
        return Math.max(MIN_THICKNESS, Math.min(MAX_THICKNESS, thickness));
    }

    public static int clampDepthOffset(int offset) {
        return Math.max(MIN_DEPTH_OFFSET, Math.min(MAX_DEPTH_OFFSET, offset));
    }

    public static String sanitizePresetName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_PRESET_NAME_LENGTH) {
            trimmed = trimmed.substring(0, MAX_PRESET_NAME_LENGTH);
        }
        return trimmed;
    }
}
