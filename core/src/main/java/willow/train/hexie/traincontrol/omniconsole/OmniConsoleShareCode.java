package willow.train.hexie.traincontrol.omniconsole;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import willow.train.hexie.base.util.GzipStreams;

/**
 * Share-code codec for built-in Omni Console configurations.
 *
 * <p>Primary format is the Kongyiji simplified-Chinese poetry share code
 * ({@link OmniConsoleClassicalCodec}, {@code 格致和谐，且听我言：...幸甚至哉，歌咏万象！}).
 * Legacy Base64URL ({@code HXCB1:...}) is retained as a secondary backup export option and is
 * automatically recognized during import.</p>
 *
 * <p><b>Policy:</b> Custom-model desks are explicitly unsupported by share codes — both encoding
 * and decoding reject any configuration referencing a custom model.</p>
 */
public final class OmniConsoleShareCode {
    public static final String PREFIX = "HXCB1:";

    public enum Format {
        CLASSICAL,
        BASE64_BACKUP
    }

    public record DecodedShareCode(OmniConsoleConfig config, Format format) {}

    private OmniConsoleShareCode() {}

    /**
     * Returns {@code true} for Simplified Chinese, Traditional Chinese, Classical Chinese ({@code lzh}),
     * and Cantonese ({@code yue_*}) language codes where the Chinese share code should be used by default.
     */
    public static boolean isChineseLanguageCode(String langCode) {
        if (langCode == null || langCode.isBlank()) return false;
        String lower = langCode.trim().toLowerCase(Locale.ROOT);
        return lower.equals("zh")
                || lower.startsWith("zh_")
                || lower.startsWith("zh-")
                || lower.equals("lzh")
                || lower.startsWith("lzh_")
                || lower.equals("yue")
                || lower.startsWith("yue_");
    }

    /** Encodes using the default primary format (Kongyiji Chinese share code). */
    public static String encode(OmniConsoleConfig config) throws IOException {
        return encodeClassical(config);
    }

    /** Encodes into the Kongyiji simplified-Chinese share code. */
    public static String encodeClassical(OmniConsoleConfig config) throws IOException {
        byte[] gzip = encodeGzipBytes(config);
        return OmniConsoleClassicalCodec.encodeBytes(gzip);
    }

    /** Encodes into the backup Base64URL share code ({@code HXCB1:...}). */
    public static String encodeBase64Backup(OmniConsoleConfig config) throws IOException {
        byte[] gzip = encodeGzipBytes(config);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(gzip);
    }

    /** Encodes using the requested share-code format. */
    public static String encode(OmniConsoleConfig config, Format format) throws IOException {
        Objects.requireNonNull(format, "format");
        return format == Format.BASE64_BACKUP ? encodeBase64Backup(config) : encodeClassical(config);
    }

    /** Automatically detects and decodes either a Chinese share code or a backup {@code HXCB1:} code. */
    public static OmniConsoleConfig decode(String code) throws IOException {
        return decodeWithFormat(code).config();
    }

    /** Automatically detects format and returns both the decoded configuration and detected format. */
    public static DecodedShareCode decodeWithFormat(String code) throws IOException {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("分享码为空");
        }
        if (OmniConsoleClassicalCodec.looksLikeClassicalCode(code)) {
            byte[] compressed = OmniConsoleClassicalCodec.decodeBytes(code);
            return new DecodedShareCode(decodeGzipBytes(compressed), Format.CLASSICAL);
        }
        String trimmed = code.trim();
        if (trimmed.startsWith(PREFIX)) {
            byte[] compressed;
            try {
                compressed = Base64.getUrlDecoder().decode(trimmed.substring(PREFIX.length()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("备用分享码解码失败", e);
            }
            return new DecodedShareCode(decodeGzipBytes(compressed), Format.BASE64_BACKUP);
        }
        throw new IllegalArgumentException("无效的分享码格式");
    }

    private static byte[] encodeGzipBytes(OmniConsoleConfig config) throws IOException {
        Objects.requireNonNull(config, "config");
        if (config.hasCustomModel()) {
            throw new IllegalArgumentException("自定义模型不支持分享码");
        }
        byte[] raw = OmniConsoleBinaryCodec.encode(config);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(raw.length);
        try (var gz = GzipStreams.output(baos, 8192)) {
            gz.write(raw);
        }
        byte[] gzip = baos.toByteArray();
        if (gzip.length > OmniConsoleClassicalCodec.MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("配置体积超过分享码上限");
        }
        return gzip;
    }

    private static OmniConsoleConfig decodeGzipBytes(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length < 18
                || compressed.length > OmniConsoleClassicalCodec.MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("分享码压缩数据无效或超出上限");
        }
        // Parse directly from GZIP so malformed lengths never trigger a full-buffer inflation.
        try (var in = new DataInputStream(GzipStreams.input(new ByteArrayInputStream(compressed), 8192))) {
            OmniConsoleConfig cfg = OmniConsoleBinaryCodec.read(in);
            if (in.read() != -1) {
                throw new IOException("Trailing bytes in console share code");
            }
            if (cfg.hasCustomModel()) {
                throw new IllegalArgumentException("自定义模型不支持分享码");
            }
            return cfg;
        }
    }
}
