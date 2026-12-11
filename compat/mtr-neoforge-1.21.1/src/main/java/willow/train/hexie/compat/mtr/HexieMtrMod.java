package willow.train.hexie.compat.mtr;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * Optional Jar-in-Jar compatibility entry point for Minecraft Transit Railway (MTR 4.1 / TSC).
 *
 * <p>Strictly imports ZERO MTR or client-only classes so it loads safely on both clients and
 * dedicated servers whether or not {@code mtr} is installed.</p>
 */
@Mod(HexieMtrMod.MOD_ID)
public final class HexieMtrMod {
    public static final String MOD_ID = "hexie_mtr";

    public HexieMtrMod(IEventBus modEventBus) {
        if (!ModList.get().isLoaded("mtr")) {
            return;
        }
        MtrCompatBootstrap.init(modEventBus);
        if (FMLEnvironment.dist.isClient()) {
            MtrClientCompatBootstrap.init(modEventBus);
        }
    }
}
