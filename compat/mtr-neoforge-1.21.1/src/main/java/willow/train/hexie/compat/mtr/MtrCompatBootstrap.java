package willow.train.hexie.compat.mtr;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import org.slf4j.Logger;
import willow.train.hexie.compat.mtr.automation.MtrServiceController;
import willow.train.hexie.compat.mtr.signal.MtrOccupancyBridge;
import willow.train.hexie.compat.mtr.signal.MtrSignalDispatchBridge;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;

/**
 * Common/server bootstrap for MTR 4.1 compatibility.
 *
 * <p>Strictly references ZERO client-only Minecraft or MTR classes so it is 100% safe on
 * {@code DEDICATED_SERVER}.</p>
 */
public final class MtrCompatBootstrap {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile boolean initialized = false;

    private MtrCompatBootstrap() {}

    public static void init(IEventBus modEventBus) {
        if (initialized) return;
        initialized = true;
        MtrTrackGraphBridge.register(MtrSignalDispatchBridge::syncDimensionDirectoryAndSignals);
        MtrOccupancyBridge.register();
        MtrSignalDispatchBridge.register();
        MtrServiceController.register();
        LOGGER.info("HeXie MTR 4.1 compat initialized (track graph, signals, occupancy, stations, PIDS, depot services)");
    }
}
