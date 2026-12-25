package willow.train.hexie.compat.aeronautics.sable;

import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;

/**
 * SableWire ({@code Drive-By-Wire-with-Sable}, modId {@code drivebywire}) 16-channel bridge for
 * {@code hexie:custom_driving_console}.
 *
 * <p>Propagates the console's 16 built-in cable channels ({@code CH 1..16}, analog {@code 0..15})
 * into Drive-By-Wire's controller network when {@code drivebywire} is present on the runtime
 * classpath, while remaining safely zero-crash when only Sable is loaded.</p>
 */
public final class SableWireConsoleBridge implements CustomConsoleCompatHooks.SableWireBridge {
    private static final SableWireConsoleBridge INSTANCE = new SableWireConsoleBridge();
    private static volatile boolean reflectionInitialized;
    private static volatile Method driveByWireSetChannel;

    private SableWireConsoleBridge() {}

    public static void register() {
        CustomConsoleCompatHooks.setSableWireBridge(INSTANCE);
        if (ModList.get().isLoaded("drivebywire")) {
            initReflection();
        }
    }

    private static void initReflection() {
        if (reflectionInitialized) return;
        reflectionInitialized = true;
        // Soft-bind to Drive-By-Wire-with-Sable's channel hub if its API class is present at runtime
        String[] candidates = {
                "com.deltaswift.drivebywire.wire.WireNetworkManager",
                "org.valkyrienskies.drivebywire.wire.WireNetworkManager",
                "dev.ryanhcode.drivebywire.wire.WireNetworkManager"
        };
        for (String clsName : candidates) {
            try {
                Class<?> cls = Class.forName(clsName);
                for (Method m : cls.getMethods()) {
                    if ("setChannelSignal".equals(m.getName()) && m.getParameterCount() == 4) {
                        driveByWireSetChannel = m;
                        HexieAeronauticsMod.LOGGER.info("Bound SableWire 16-channel bridge to {}", clsName);
                        return;
                    }
                }
            } catch (ClassNotFoundException ignored) {
                // Try next known Drive-By-Wire package layout
            } catch (Throwable t) {
                HexieAeronauticsMod.LOGGER.debug("SableWire reflection probe skipped for {}: {}", clsName, t.toString());
            }
        }
    }

    @Override
    public void pushConsoleChannels(ServerLevel level, BlockPos pos, int[] channels16) {
        if (level == null || pos == null || channels16 == null) return;
        Method setter = driveByWireSetChannel;
        if (setter != null) {
            for (int ch = 0; ch < Math.min(16, channels16.length); ch++) {
                try {
                    setter.invoke(null, level, pos, ch + 1, channels16[ch]);
                } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public void clearConsoleChannels(ServerLevel level, BlockPos pos) {
        pushConsoleChannels(level, pos, new int[16]);
    }
}
