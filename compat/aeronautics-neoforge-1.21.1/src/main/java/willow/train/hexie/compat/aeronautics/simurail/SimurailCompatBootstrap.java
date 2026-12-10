package willow.train.hexie.compat.aeronautics.simurail;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import willow.train.hexie.builder.archive.MissingBlockMigration;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.compat.aeronautics.bogey.AeronauticsBogeyStyles;
import willow.train.hexie.compat.aeronautics.simurail.client.SimurailClientCompatBootstrap;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlockEntity;

/**
 * Dist-safe common SimuRail bootstrap (ZERO client-only imports).
 * Client renderers/visuals/PartialModels are registered strictly by {@link SimurailClientCompatBootstrap}.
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
            SimurailClientCompatBootstrap.init(modBus);
        }
    }
}
