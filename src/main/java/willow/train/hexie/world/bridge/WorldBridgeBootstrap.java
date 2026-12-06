package willow.train.hexie.world.bridge;

import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.world.sticker.StickerWorldStore;

/** Install before block, item and block entity suppliers are evaluated. */
public final class WorldBridgeBootstrap {
    private WorldBridgeBootstrap() {}

    public static void install() {
        HexieBridges.registerWorldRegistry(new WorldRegistryPorts());
        HexieBridges.registerWorldBlock(new WorldBlockPorts());
        HexieBridges.registerSticker(new StickerWorldStore());
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> {
                    willow.train.hexie.world.paint.PaintImageServerStore.clearCache();
                    willow.train.hexie.world.sticker.StickerImageStore.clearServerCache();
                });
        HexieBridges.registerFreePaint(new willow.train.hexie.world.paint.FreePaintWorldStore());
        HexieBridges.registerModelWorkbench(new willow.train.hexie.world.modelworkbench.ModelWorkbenchWorldStore());
    }

    public static void installClient() {
        WorldClientPorts.install();
    }
}
