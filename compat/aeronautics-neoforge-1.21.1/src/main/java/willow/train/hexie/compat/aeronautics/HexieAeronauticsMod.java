package willow.train.hexie.compat.aeronautics;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.compat.aeronautics.sable.SableCompatBootstrap;
import willow.train.hexie.compat.aeronautics.simulated.HeXieSimulatedClientCompat;
import willow.train.hexie.compat.aeronautics.simurail.SimurailCompatBootstrap;

/**
 * Bundled Create Aeronautics / Sable / Simulated / SimuRail compatibility mod for CRH HeXie.
 *
 * <p>Kept strictly free of top-level Create/Sable/Simulated/SimuRail references so the Jar-in-Jar
 * artifact cleanly no-ops when those optional mods are not installed.
 */
@Mod(HexieAeronauticsMod.MOD_ID)
public final class HexieAeronauticsMod {
    public static final String MOD_ID = "hexie_aeronautics";
    public static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Aeronautics-Compat");

    public HexieAeronauticsMod(IEventBus modBus) {
        ModList mods = ModList.get();
        boolean sable = mods.isLoaded("sable");
        boolean simulated = mods.isLoaded("simulated");
        boolean create = mods.isLoaded("create");
        boolean simurail = mods.isLoaded("simurail");

        if (!sable && !simulated && !simurail) {
            LOGGER.info("Sable/Simulated/SimuRail not installed; HeXie Aeronautics Compat standing by (inactive).");
            return;
        }

        if (sable) {
            SableCompatBootstrap.init(modBus, FMLEnvironment.dist == Dist.CLIENT);
        }
        if (simulated && FMLEnvironment.dist == Dist.CLIENT) {
            HeXieSimulatedClientCompat.register(modBus);
        }
        if (create && simurail) {
            SimurailCompatBootstrap.init(modBus, FMLEnvironment.dist == Dist.CLIENT);
        } else if (simurail) {
            LOGGER.warn("SimuRail is installed without Create; skipping SimuRail bogey/physical-head integration.");
        }
    }

    public static ResourceLocation hexieId(String path) {
        return ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, path);
    }
}
