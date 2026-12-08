package willow.train.hexie.base.asset;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Validated lowercase 64-char SHA-256 hex content digest.
 * Strict character validation guarantees path-traversal safety when mapped to disk filenames.
 */
public record AssetHash(String hex) {
    public AssetHash {
        Objects.requireNonNull(hex, "hex");
        if (!isValidHex(hex)) {
            throw new IllegalArgumentException("Invalid SHA-256 hex digest: " + hex);
        }
    }

    public static AssetHash ofBytes(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return new AssetHash(HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static boolean isValidHex(String raw) {
        if (raw == null || raw.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = raw.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    @Override
    public String toString() {
        return hex;
    }
}
