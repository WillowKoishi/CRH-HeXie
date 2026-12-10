package willow.train.hexie.compat.aeronautics.simurail;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import willow.train.hexie.builder.archive.MissingBlockMigration;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.compat.aeronautics.bogey.AeronauticsBogeyStyles;
import willow.train.hexie.compat.aeronautics.bogey.CoreBackedCreateBogeyRenderer;
import willow.train.hexie.compat.aeronautics.simurail.client.PhysicalHeadClient;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlockEntity;

/**
 * Orchestrates Create BogeyStyles + SimuRail track/bogey/coupler/physical-head integration.
 * Loaded strictly after both {@code create} and {@code simurail} are confirmed present.
 */
public final class SimurailCompatBootstrap {
    private SimurailCompatBootstrap() {}

    public static void init(IEventBus modBus, boolean isClient) {
        CreativeCatalog.setSimurailCompatEnabled(true);
        MissingBlockMigration.setSimurailCompatEnabled(true);
        UniversalCouplerBlockEntity.setEntityFactory(PhysicalCouplerBlockEntity::createForBlock, true);

        AeronauticsBogeyStyles.register(modBus);
        SimurailHeadRegistration.register(modBus);

        modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            HeXieSimurailCompat.register();
            if (ModList.get().isLoaded("simulated")) {
                PhysicalHeadAssembly.register();
            }
            HexieAeronauticsMod.LOGGER.info("Activated HeXie SimuRail compatibility (track, 16 bogeys, physical couplers, CRH2A physical head).");
        }));

        if (isClient) {
            modBus.addListener(PhysicalHeadClient::registerRenderers);
            modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
                CoreBackedCreateBogeyRenderer.initPartialModels();
                PhysicalHeadClient.registerVisuals();
            }));
        }
    }
}
