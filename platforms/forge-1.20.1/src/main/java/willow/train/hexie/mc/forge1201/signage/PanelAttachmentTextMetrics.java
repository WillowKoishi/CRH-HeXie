package willow.train.hexie.mc.forge1201.signage;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;
import willow.train.hexie.signage.SignTypography;

/** Headless outline measurements of packaged marking fonts; no client classes, pixels, or GPU resources. */
final class PanelAttachmentTextMetrics {
    record Size(double width, double height) {}

    private record Profile(Font font, float tracking, float widthScale) {}

    private record Key(String profile, String text, float tracking) {}

    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);
    private static final Map<String, Profile> PROFILES = new HashMap<>();
    private static final Map<Key, Double> RATIOS = new LinkedHashMap<>(32, 0.75f, true);
    private static final Size EMPTY = new Size(0d, 0d);

    private PanelAttachmentTextMetrics() {}

    static synchronized Size measure(String profile, String value, double height, double maxWidth, float tracking) {
        if (value == null || value.isBlank() || height <= 0d) return EMPTY;
        String text = SignTypography.clean(value, 128);
        if (text.isBlank()) return EMPTY;
        Key key = new Key(profile, text, tracking);
        double ratio = RATIOS.computeIfAbsent(key, ignored -> ratio(profile, text, tracking));
        if (RATIOS.size() > 256) RATIOS.remove(RATIOS.keySet().iterator().next());
        if (!(ratio > 0d) || !Double.isFinite(ratio)) return EMPTY;
        double actualHeight = Math.min(height, maxWidth / ratio);
        if (PROFILES.get(profile) == null) {
            actualHeight = Math.min(actualHeight, Math.min(0.25d, 0.5d / ratio));
        }
        return new Size(actualHeight * ratio, actualHeight);
    }

    private static double ratio(String id, String text, float tracking) {
        if (!PROFILES.containsKey(id)) {
            if (PROFILES.size() >= 64) PROFILES.clear();
            PROFILES.put(id, load(id));
        }
        Profile profile = PROFILES.get(id);
        if (profile != null) {
            Font font = profile.font.deriveFont(72f)
                    .deriveFont(Map.of(TextAttribute.TRACKING, profile.tracking + tracking));
            var bounds = new TextLayout(text, font, CONTEXT).getBounds();
            if (bounds.isEmpty()) return 0d;
            double scale = Math.min(1d, 2044d / Math.max(1d, bounds.getWidth() * profile.widthScale));
            return Math.max(1d, Math.ceil(bounds.getWidth() * profile.widthScale * scale))
                    / Math.max(1d, Math.ceil(bounds.getHeight() * scale));
        }
        double advance = text.codePoints().mapToDouble(c -> c == ' ' ? 4 : c < 128 ? 6 : 9).sum();
        return Math.max(1d, advance + tracking * 9d * (text.codePointCount(0, text.length()) - 1)) / 9d;
    }

    private static Profile load(String id) {
        ResourceLocation resource = ResourceLocation.tryParse(id);
        if (resource == null) return null;
        String path = "/assets/" + resource.getNamespace() + "/sign_fonts/" + resource.getPath() + ".json";
        try (InputStream stream = resource(path)) {
            if (stream == null) return null;
            JsonObject json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            ResourceLocation fontId = new ResourceLocation(json.get("font").getAsString());
            try (InputStream fontStream = resource("/assets/" + fontId.getNamespace() + "/" + fontId.getPath())) {
                if (fontStream == null) return null;
                Font font = Font.createFont(Font.TRUETYPE_FONT, fontStream)
                        .deriveFont(json.has("bold") && json.get("bold").getAsBoolean() ? Font.BOLD : Font.PLAIN);
                return new Profile(font,
                        json.has("tracking_em") ? json.get("tracking_em").getAsFloat() : 0f,
                        json.has("width_scale") ? json.get("width_scale").getAsFloat() : 1f);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private static InputStream resource(String path) throws IOException {
        InputStream own = PanelAttachmentTextMetrics.class.getResourceAsStream(path);
        if (own != null) return own;
        var mods = ModList.get();
        var fonts = mods == null ? null : mods.getModFileById("hexie_fonts");
        if (fonts == null) return null;
        var file = fonts.getFile().findResource(path.substring(1).split("/"));
        return Files.isRegularFile(file) ? Files.newInputStream(file) : null;
    }
}
