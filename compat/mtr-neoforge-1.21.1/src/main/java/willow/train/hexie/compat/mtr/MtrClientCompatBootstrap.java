package willow.train.hexie.compat.mtr;

import net.neoforged.bus.api.IEventBus;
import willow.train.hexie.compat.mtr.client.MtrPsdClientBridge;

/**
 * Strictly client-only bootstrap for MTR 4.1 compatibility (PSD/APG platform screen door linkage).
 * Only invoked by {@link HexieMtrMod} when {@code FMLEnvironment.dist.isClient()} is true.
 */
public final class MtrClientCompatBootstrap {
    private static volatile boolean initialized = false;

    private MtrClientCompatBootstrap() {}

    public static void init(IEventBus modEventBus) {
        if (initialized) return;
        initialized = true;
        MtrPsdClientBridge.register();
    }
}
