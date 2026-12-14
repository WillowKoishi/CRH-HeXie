package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.function.Function;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;

/** The transparent cover in front of the recessed passenger display. */
public final class PanelGlassRenderType {
    public static final String MATERIAL = "atlas:blocks:panel_glass:translucent";

    static final RenderType COVER = RenderType.create(
            "hexie_passenger_display_glass", DefaultVertexFormat.BLOCK, VertexFormat.Mode.QUADS,
            1536, false, true, RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_TRANSLUCENT_MOVING_BLOCK_SHADER)
                    .setTextureState(RenderStateShard.BLOCK_SHEET_MIPPED)
                    .setLightmapState(RenderStateShard.LIGHTMAP)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setOutputState(RenderStateShard.TRANSLUCENT_TARGET)
                    .createCompositeState(true));

    private PanelGlassRenderType() {}

    // Iris shares compiled buckets between the main view and shadow map. Keep shadow depth writes.
    static RenderType forPass(RenderType type, boolean shadow) {
        return shadow && type == COVER ? RenderType.translucent() : type;
    }

    static int translucentOrder(RenderType type) {
        if (type == COVER) return 2;
        return type == RenderType.translucent() ? 1 : 0;
    }

    // A window can open the atlas batch before the text is submitted. Move only the covers
    // after grouping so unrelated fallback draws keep their original order.
    static <T> Collection<T> coversLast(Collection<T> groups, Function<T, RenderType> type) {
        if (groups.size() < 2) return groups;
        for (T group : groups) {
            if (type.apply(group) != COVER) continue;
            var ordered = new ArrayList<>(groups);
            ordered.sort((a, b) -> Boolean.compare(type.apply(a) == COVER, type.apply(b) == COVER));
            return ordered;
        }
        return groups;
    }
}
