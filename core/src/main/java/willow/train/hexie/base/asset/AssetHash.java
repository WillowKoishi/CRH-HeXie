package willow.train.hexie.base.asset;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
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

    public static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static AssetHash ofDigest(MessageDigest digest) {
        Objects.requireNonNull(digest, "digest");
        return new AssetHash(HexFormat.of().formatHex(digest.digest()));
    }

    public static AssetHash ofBytes(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        return new AssetHash(HexFormat.of().formatHex(newSha256().digest(bytes)));
    }

    public static AssetHash ofFile(Path path) throws IOException {
        return ofFile(path, 64 * 1024);
    }

    static AssetHash ofFile(Path path, int sizeHint) throws IOException {
        Objects.requireNonNull(path, "path");
        MessageDigest md = newSha256();
        byte[] buf = new byte[Math.max(1, Math.min(sizeHint, 64 * 1024))];
        try (InputStream in = Files.newInputStream(path)) {
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) md.update(buf, 0, n);
            }
        }
        return ofDigest(md);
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
