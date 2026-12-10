package willow.train.hexie.compat.aeronautics.simurail.client;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import willow.train.hexie.compat.aeronautics.bogey.AeronauticsBogeyClientRenderers;

/** Client-only SimuRail renderer/visual/PartialModel bootstrap (never loaded on {@code DEDICATED_SERVER}). */
public final class SimurailClientCompatBootstrap {
    private SimurailClientCompatBootstrap() {}

    public static void init(IEventBus modBus) {
        modBus.addListener(PhysicalHeadClient::registerRenderers);
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
            AeronauticsBogeyClientRenderers.initPartialModels();
            PhysicalHeadClient.registerVisuals();
        }));
    }
}
