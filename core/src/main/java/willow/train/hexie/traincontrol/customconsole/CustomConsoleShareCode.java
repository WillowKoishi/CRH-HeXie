package willow.train.hexie.traincontrol.customconsole;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Objects;
import willow.train.hexie.base.util.GzipStreams;

/**
 * Compact share-code codec ({@code HXCB1:...}) for built-in driving console configurations.
 *
 * <p><b>Policy:</b> Custom-model desks are explicitly unsupported by share codes — both encoding
 * and decoding reject any configuration referencing a custom model.</p>
 */
public final class CustomConsoleShareCode {
    public static final String PREFIX = "HXCB1:";

    private CustomConsoleShareCode() {}

    public static String encode(CustomConsoleConfig config) throws IOException {
        Objects.requireNonNull(config, "config");
        if (config.hasCustomModel()) {
            throw new IllegalArgumentException("自定义模型不支持分享码");
        }
        byte[] raw = CustomConsoleBinaryCodec.encode(config);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(raw.length);
        try (var gz = GzipStreams.output(baos, 8192)) {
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
        byte[] compressed;
        try {
            compressed = Base64.getUrlDecoder().decode(trimmed.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("分享码解码失败", e);
        }
        // Parse directly from GZIP so malformed lengths never trigger a full-buffer inflation.
        try (var in = new DataInputStream(GzipStreams.input(new ByteArrayInputStream(compressed), 8192))) {
            CustomConsoleConfig cfg = CustomConsoleBinaryCodec.read(in);
            if (in.read() != -1) throw new IOException("Trailing bytes in console share code");
            if (cfg.hasCustomModel()) {
                throw new IllegalArgumentException("自定义模型不支持分享码");
            }
            return cfg;
        }
    }
}
