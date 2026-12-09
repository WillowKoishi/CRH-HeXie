package willow.train.hexie.compat.create;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;

/**
 * Bundled Create 6 compatibility mod for CRH HeXie on NeoForge 1.21.1.
 *
 * <p>Kept free of top-level Create/Registrate/Flywheel references so the Jar-in-Jar
 * artifact safely no-ops when Create is not installed.</p>
 */
@Mod(HexieCreateCompatMod.MOD_ID)
public final class HexieCreateCompatMod {
    public static final String MOD_ID = "hexie_create";
    public static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Create-Compat");

    public HexieCreateCompatMod(IEventBus modBus) {
        if (!ModList.get().isLoaded("create")) {
            LOGGER.info("Create not installed; HeXie Create Compat standing by (inactive).");
            return;
        }
        HexieCreateCompatBootstrap.init(modBus);
    }

    public static ResourceLocation hexieId(String path) {
        return ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, path);
    }
}
