package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.function.Function;
import net.minecraft.Util;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/** Depth separation for projected sticker images in the main view only. */
public final class DecalDepthBias {
    private DecalDepthBias() {}

    // Vector text and viewport surfaces also use decal: but do not use content hashes.
    static boolean isSticker(String material) {
        return material.length() == 70 && hasImageHash(material);
    }

    private static boolean hasImageHash(String material) {
        if (!material.startsWith("decal:")) return false;
        for (int i = 6; i < 70; i++) {
            char c = material.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }

    /** Legacy sticker materials have no layer suffix. Never interpret dynamic text as a sticker. */
    static long layer(String material) {
        if (material.length() == 70) return isSticker(material) ? 0 : Long.MIN_VALUE;
        if (material.length() < 72 || material.charAt(70) != '@' || !hasImageHash(material)) {
            return Long.MIN_VALUE;
        }
        try {
            return Long.parseLong(material, 71, material.length(), 10);
        } catch (NumberFormatException ignored) {
            return Long.MIN_VALUE;
        }
    }

    private static void enable() {
        // Half a pixel of depth slope plus two depth units. Keep the constant term
        // small so that distant stickers don't jump in front of nearby trim.
        RenderSystem.polygonOffset(-0.5f, -2f);
        RenderSystem.enablePolygonOffset();
    }

    static void disable() {
        RenderSystem.polygonOffset(0f, 0f);
        RenderSystem.disablePolygonOffset();
    }

    /** Switch once per run of image draws, without querying GL state per draw. */
    static boolean select(boolean active, boolean sticker) {
        if (active != sticker) {
            if (sticker) enable();
            else disable();
        }
        return sticker;
    }

    // Native batches (including iTrains) apply state when the buffer is drawn, not at capture.
    private static final RenderStateShard.LayeringStateShard LAYER = new RenderStateShard.LayeringStateShard(
            "hexie_sticker_offset", DecalDepthBias::enable, DecalDepthBias::disable);
    private static final Function<ResourceLocation, RenderType> TYPES = Util.memoize(DecalDepthBias::newImageType);

    /** A separate capture key prevents a later A in A/B/A being batched with the first A. */
    public static RenderType newImageType(ResourceLocation texture) {
        return RenderType.create(
            "hexie_sticker", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1536, true, true,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                    .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setLightmapState(RenderStateShard.LIGHTMAP)
                    .setOverlayState(RenderStateShard.OVERLAY)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setLayeringState(LAYER)
                    .createCompositeState(true));
    }

    public static RenderType imageType(ResourceLocation texture) {
        return TYPES.apply(texture);
    }
}
