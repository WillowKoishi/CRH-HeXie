package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * Client-only render bootstrap for {@link McIntosh128KBlock}:
 * registers the HeXie Renderer screen-only emissive overlay ({@link McIntosh128KScreenGlowOverlay}),
 * world chunk/tick lifecycle hooks, and {@link McIntosh128KBlockEntityRenderer} for 3D floppy/MO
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
        NeoForge.EVENT_BUS.addListener(McIntosh128KClientRenderer::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(McIntosh128KClientRenderer::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(McIntosh128KClientRenderer::onClientTick);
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

    private static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel level && event.getChunk() instanceof LevelChunk chunk) {
            McIntosh128KScreenGlowOverlay.onChunkLoad(level, chunk);
        }
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel level) {
            McIntosh128KScreenGlowOverlay.onChunkUnload(level, event.getChunk().getPos());
        }
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        McIntosh128KScreenGlowOverlay.onClientTick();
    }
}
