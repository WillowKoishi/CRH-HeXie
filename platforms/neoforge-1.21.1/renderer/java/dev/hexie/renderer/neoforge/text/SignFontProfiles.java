package dev.hexie.renderer.neoforge.text;

import com.google.gson.JsonParser;
import java.awt.Font;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Public extension point for sign typography profiles loaded from {@code assets/<ns>/sign_fonts/*.json}.
 * All IDs and font paths respect the contributor's namespace.
 */
public final class SignFontProfiles extends SimplePreparableReloadListener<Map<ResourceLocation, SignFontProfiles.Loaded>> {
    private static final Logger LOGGER = LoggerFactory.getLogger(SignFontProfiles.class);
    public static final SignFontProfiles INSTANCE = new SignFontProfiles();
    private static final Map<ResourceLocation, Profile> DEFAULTS = new ConcurrentHashMap<>();
    private static final List<Runnable> RELOAD_LISTENERS = new CopyOnWriteArrayList<>();
    private static final AtomicLong RELOAD_GENERATION = new AtomicLong(1L);
    private static volatile Map<ResourceLocation, Loaded> loaded = Map.of();

    public record Profile(ResourceLocation font, float trackingEm, float widthScale, boolean bold) {
        public Profile(ResourceLocation font, float trackingEm, float widthScale) {
            this(font, trackingEm, widthScale, false);
        }

        public Profile {
            if (font == null || !Float.isFinite(trackingEm) || trackingEm < -.1f || trackingEm > 2
                    || !Float.isFinite(widthScale) || widthScale < .25f || widthScale > 2) {
                throw new IllegalArgumentException("Invalid sign font profile");
            }
        }
    }

    public record Loaded(Font font, Profile profile) {}

    /** Single-source-of-truth resolved AWT face &amp; shaping params shared by {@link SignTextMetrics} and {@link VectorSurfaceManager}. */
    public record ResolvedFace(
            Font font,
            int style,
            float trackingEm,
            float widthScale,
            boolean knownProfile
    ) {}

    private record FallbackParams(float trackingEm, float widthScale, boolean bold) {}

    /** Exact bundled {@code assets/hexie/sign_fonts/*.json} shaping ratios used when {@code Hexie-Fonts} is not installed. */
    private static final Map<ResourceLocation, FallbackParams> BUNDLED_FALLBACK_PARAMS = Map.ofEntries(
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "carriage_marking_chinese"), new FallbackParams(0.16f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "carriage_number"), new FallbackParams(0.015f, 0.9f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "head_number"), new FallbackParams(0.025f, 1.1292074f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "route_name"), new FallbackParams(0.06f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "route_number"), new FallbackParams(0.0f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "route_pinyin"), new FallbackParams(0.14f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "route_service"), new FallbackParams(0.0f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "speed_mark"), new FallbackParams(0.015f, 0.9f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "ss7d_depot"), new FallbackParams(0.1f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "ss7d_number"), new FallbackParams(0.025f, 0.81f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_name"), new FallbackParams(0.65f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_name_heavy"), new FallbackParams(0.65f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_name_serif"), new FallbackParams(0.65f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_neighbor"), new FallbackParams(0.04f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_neighbor_heavy"), new FallbackParams(0.04f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_neighbor_serif"), new FallbackParams(0.04f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_pinyin"), new FallbackParams(0.18f, 0.8f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_pinyin_heavy"), new FallbackParams(0.18f, 0.8f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "station_pinyin_serif"), new FallbackParams(0.18f, 0.8f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "vehicle_chinese"), new FallbackParams(0.04f, 1.0f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "vehicle_code"), new FallbackParams(0.025f, 0.9f, false)),
            Map.entry(ResourceLocation.fromNamespaceAndPath("hexie", "vehicle_pinyin"), new FallbackParams(0.06f, 0.8f, false))
    );

    private SignFontProfiles() {}

    /** Register during client setup, before resource loading. Resource-pack JSON takes precedence. */
    public static void registerDefault(ResourceLocation id, Profile profile) {
        if (id != null && profile != null) {
            DEFAULTS.put(id, profile);
        }
    }

    public static Loaded get(ResourceLocation id) {
        return id == null ? null : loaded.get(id);
    }

    public static Loaded get(String id) {
        if (id == null || id.isEmpty()) return null;
        ResourceLocation parsed = ResourceLocation.tryParse(id);
        return parsed == null ? null : loaded.get(parsed);
    }

    /**
     * Resolves the exact AWT {@link Font}, style bitmask, {@code trackingEm}, and {@code widthScale}
     * for {@code (profileId, text, requestedStyle)}. When the profile is missing (e.g. {@code Hexie-Fonts}
     * is not installed) or cannot display every code point in {@code text}, both layout measurement
     * ({@link SignTextMetrics}) and 2D software rasterization ({@link VectorSurfaceManager}) receive
     * the exact same AWT fallback font and profile shaping ratios so metrics and rendered pixels never diverge.
     */
    public static ResolvedFace resolveFace(ResourceLocation profileId, String text, int requestedStyle) {
        int baseStyle = requestedStyle & 3;
        Loaded loadedProfile = profileId != null ? loaded.get(profileId) : null;
        if (loadedProfile != null && (text == null || text.isEmpty() || loadedProfile.font().canDisplayUpTo(text) == -1)) {
            int effStyle = (loadedProfile.profile().bold() ? Font.BOLD : 0) | baseStyle;
            return new ResolvedFace(
                    loadedProfile.font(),
                    effStyle,
                    loadedProfile.profile().trackingEm(),
                    loadedProfile.profile().widthScale(),
                    true);
        }

        float trackingEm = 0f;
        float widthScale = 1f;
        boolean profileBold = false;
        if (loadedProfile != null) {
            trackingEm = loadedProfile.profile().trackingEm();
            widthScale = loadedProfile.profile().widthScale();
            profileBold = loadedProfile.profile().bold();
        } else if (profileId != null) {
            Profile registeredDefault = DEFAULTS.get(profileId);
            if (registeredDefault != null) {
                trackingEm = registeredDefault.trackingEm();
                widthScale = registeredDefault.widthScale();
                profileBold = registeredDefault.bold();
            } else {
                FallbackParams bundled = BUNDLED_FALLBACK_PARAMS.get(profileId);
                if (bundled != null) {
                    trackingEm = bundled.trackingEm();
                    widthScale = bundled.widthScale();
                    profileBold = bundled.bold();
                }
            }
        }
        int effStyle = (profileBold ? Font.BOLD : 0) | baseStyle;
        Font fallbackFont = SignTextRasterizer.resolveFallbackFont(text, effStyle);
        return new ResolvedFace(fallbackFont, effStyle, trackingEm, widthScale, false);
    }

    /** Returns an immutable snapshot of all currently loaded sign font profiles. */
    public static Map<ResourceLocation, Loaded> allLoaded() {
        return loaded;
    }

    /** Monotonic generation incremented after each resource reload completes. */
    public static long reloadGeneration() {
        return RELOAD_GENERATION.get();
    }

    /** Registers a callback invoked on the client thread after sign font profiles reload. */
    public static void addReloadListener(Runnable listener) {
        if (listener != null && !RELOAD_LISTENERS.contains(listener)) {
            RELOAD_LISTENERS.add(listener);
        }
    }

    public static void removeReloadListener(Runnable listener) {
        if (listener != null) {
            RELOAD_LISTENERS.remove(listener);
        }
    }

    @Override
    protected Map<ResourceLocation, Loaded> prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, Profile> profiles = new HashMap<>(DEFAULTS);
        manager.listResources("sign_fonts", id -> id.getPath().endsWith(".json")).forEach((id, resource) -> {
            try (var reader = resource.openAsReader()) {
                var json = JsonParser.parseReader(reader).getAsJsonObject();
                String path = id.getPath();
                ResourceLocation key = ResourceLocation.fromNamespaceAndPath(
                        id.getNamespace(), path.substring(11, path.length() - 5));
                profiles.put(key, new Profile(
                        ResourceLocation.parse(json.get("font").getAsString()),
                        json.has("tracking_em") ? json.get("tracking_em").getAsFloat() : 0,
                        json.has("width_scale") ? json.get("width_scale").getAsFloat() : 1,
                        json.has("bold") && json.get("bold").getAsBoolean()));
            } catch (Exception ex) {
                LOGGER.warn("Cannot load sign font profile {}", id, ex);
            }
        });
        Map<ResourceLocation, Font> fonts = new HashMap<>();
        Map<ResourceLocation, Loaded> result = new HashMap<>();
        profiles.forEach((id, profile) -> {
            try {
                Font font = fonts.get(profile.font());
                if (font == null) {
                    try (var stream = manager.getResourceOrThrow(profile.font()).open()) {
                        font = Font.createFont(Font.TRUETYPE_FONT, stream);
                    }
                    fonts.put(profile.font(), font);
                }
                result.put(id, new Loaded(font.deriveFont(profile.bold() ? Font.BOLD : Font.PLAIN), profile));
            } catch (Exception ex) {
                LOGGER.warn("Cannot load font for sign profile {}", id, ex);
            }
        });
        // Initialize Java2D's native text pipeline on the resource worker, before the
        // render thread first needs a sign. Also cover installs without the font pack.
        try {
            String sample = "车A1";
            Font font = SignTextRasterizer.resolveFallbackFont(sample, Font.PLAIN);
            SignTextRasterizer.rasterize(font, sample, 0, 1);
            if (!result.isEmpty()) {
                SignTextRasterizer.rasterize(result.values().iterator().next().font(), sample, 0, 1);
            }
        } catch (RuntimeException | java.awt.AWTError ex) {
            LOGGER.debug("Could not prewarm sign text", ex);
        }
        return Map.copyOf(result);
    }

    @Override
    protected void apply(Map<ResourceLocation, Loaded> prepared, ResourceManager manager, ProfilerFiller profiler) {
        SignTextTextures.clear();
        VectorSurfaceManager.clearStaticCaches();
        SignTextMetrics.clearCache();
        loaded = prepared;
        RELOAD_GENERATION.incrementAndGet();
        for (Runnable listener : RELOAD_LISTENERS) {
            try {
                listener.run();
            } catch (Exception ex) {
                LOGGER.warn("Sign font reload listener failed", ex);
            }
        }
    }
}
