package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Bundled legacy Create world migration module ({@code hexie_create_migrate}).
 *
 * <p>Kept free of top-level Create references so the Jar-in-Jar artifact safely
 * no-ops when Create is not installed.</p>
 */
@Mod(HexieCreateMigrateMod.MOD_ID)
public final class HexieCreateMigrateMod {
    public static final String MOD_ID = "hexie_create_migrate";
    private static final Logger LOGGER = LogUtils.getLogger();

    public HexieCreateMigrateMod(IEventBus modEventBus) {
        if (!ModList.get().isLoaded("create")) {
            LOGGER.info("[HeXie Create Migrate] Create not installed; legacy migration standing by (inactive).");
            return;
        }
        HexieCreateMigrateBootstrap.init(modEventBus);
    }

    static boolean initialPassCompleted() {
        return HexieCreateMigrateBootstrap.initialPassCompleted();
    }
}
