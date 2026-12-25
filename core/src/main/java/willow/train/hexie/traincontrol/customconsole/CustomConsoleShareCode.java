package willow.train.hexie.traincontrol.customconsole;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Compact share-code codec ({@code HXCB1:...}) for built-in driving console configurations.
 *
 * <p><b>Policy:</b> Custom-model desks are explicitly unsupported by share codes — both encoding
 * and decoding reject any configuration referencing a custom model.</p>
 */
public final class CustomConsoleShareCode {
    public static final String PREFIX = "HXCB1:";
    private static final int MAX_SHARE_STRING_LEN = 64 * 1024;
    private static final int MAX_DECOMPRESSED_BYTES = 256 * 1024;

    private CustomConsoleShareCode() {}

    public static String encode(CustomConsoleConfig config) throws IOException {
        Objects.requireNonNull(config, "config");
        if (config.hasCustomModel()) {
            throw new IllegalArgumentException("自定义模型不支持分享码");
        }
        byte[] raw = CustomConsoleBinaryCodec.encode(config);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(raw.length);
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(raw);
        }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(baos.toByteArray());
    }

    public static CustomConsoleConfig decode(String code) throws IOException {
        if (code == null) throw new IllegalArgumentException("分享码为空");
        String trimmed = code.trim();
        if (!trimmed.startsWith(PREFIX)) {
            throw new IllegalArgumentException("无效的分享码格式");
        }
        if (trimmed.length() > MAX_SHARE_STRING_LEN) {
            throw new IllegalArgumentException("分享码过长");
        }
        byte[] compressed;
        try {
            compressed = Base64.getUrlDecoder().decode(trimmed.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("分享码解码失败", e);
        }
        byte[] raw = gunzipBounded(compressed, MAX_DECOMPRESSED_BYTES);
        CustomConsoleConfig cfg = CustomConsoleBinaryCodec.decode(raw);
        if (cfg.hasCustomModel()) {
            throw new IllegalArgumentException("自定义模型不支持分享码");
        }
        return cfg;
    }

    private static byte[] gunzipBounded(byte[] compressed, int maxBytes) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = gz.read(buf)) >= 0) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("Share code exceeds maximum decompressed size");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
