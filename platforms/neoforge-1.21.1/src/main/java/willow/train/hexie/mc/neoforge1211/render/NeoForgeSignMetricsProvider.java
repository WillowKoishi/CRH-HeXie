package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.neoforge.text.SignTextMetrics;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.signage.SignMetricsProvider;
import willow.train.hexie.signage.SignTypography;

/**
 * NeoForge client implementation of {@link SignMetricsProvider} ({@code D3-17}) backed by the
 * standalone renderer's {@link SignTextMetrics} (AWT {@code TextLayout} ink bounds and digit
 * centers for loaded {@code SignFontProfiles}, with {@code Minecraft.font} fallback).
 */
public final class NeoForgeSignMetricsProvider implements SignMetricsProvider {
    public static final NeoForgeSignMetricsProvider INSTANCE = new NeoForgeSignMetricsProvider();

    public NeoForgeSignMetricsProvider() {}

    public static void install() {
        SignTypography.installMetricsProvider(INSTANCE);
    }

    @Override
    public InkMetrics inkMetrics(String profileId, String text, float height, float maxWidth, float extraTracking) {
        if (text == null || text.isBlank() || !Float.isFinite(height) || height <= 0.0f) {
            return InkMetrics.EMPTY;
        }
        ResourceLocation profile = (profileId == null || profileId.isBlank())
                ? null
                : ResourceLocation.tryParse(profileId);
        SignTextMetrics.Measured measured = SignTextMetrics.measure(profile, text, height, maxWidth, extraTracking);
        if (measured.width() <= 0.0f || measured.height() <= 0.0f) {
            return InkMetrics.EMPTY;
        }
        return new InkMetrics(
                measured.width(),
                measured.height(),
                measured.firstDigitCenter(),
                measured.lastDigitCenter(),
                measured.knownProfile()
        );
    }
}
