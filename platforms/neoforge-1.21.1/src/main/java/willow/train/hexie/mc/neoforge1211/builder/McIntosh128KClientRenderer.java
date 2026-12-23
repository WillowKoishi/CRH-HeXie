package willow.train.hexie.mc.neoforge1211.builder;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Client-only render bootstrap for {@link McIntosh128KBlock}:
 * registers the HeXie Renderer screen-only emissive overlay ({@link McIntosh128KScreenGlowOverlay}),
 * and {@link McIntosh128KBlockEntityRenderer} for 3D floppy/MO
 * disc drive animations.
 */
public final class McIntosh128KClientRenderer {
    private static boolean installed;

    private McIntosh128KClientRenderer() {}

    public static synchronized void install(IEventBus modBus) {
        if (installed) return;
        installed = true;
        McIntosh128KScreenGlowOverlay.register();
        modBus.addListener(McIntosh128KClientRenderer::registerBlockEntityRenderers);
    }

    public static void onResourceReload() {
        McIntosh128KScreenGlowOverlay.onResourceReload();
    }

    public static void clear() {
        McIntosh128KScreenGlowOverlay.clear();
    }

    private static void registerBlockEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(
                NeoForgeBuilderRegistries.MCINTOSH128K_BE.get(),
                McIntosh128KBlockEntityRenderer::new);
    }
}
