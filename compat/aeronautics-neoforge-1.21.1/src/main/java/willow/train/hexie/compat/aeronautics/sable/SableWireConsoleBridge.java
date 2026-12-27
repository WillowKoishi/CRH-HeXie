package willow.train.hexie.compat.aeronautics.sable;

import edn.stratodonut.drivebywire.WireItems;
import edn.stratodonut.drivebywire.wire.MultiChannelWireSource;
import edn.stratodonut.drivebywire.wire.WireNetworkManager;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.customconsole.CustomDrivingConsoleBlock;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;

/** Drive-By-Wire uses the exact channel string selected by the cable on the source block. */
public final class SableWireConsoleBridge implements CustomConsoleCompatHooks.SableWireBridge {
    public static final List<String> CHANNELS = CustomConsoleConfig.SABLE_CHANNEL_NAMES;

    private SableWireConsoleBridge() {}

    public static void register() {
        if (!MultiChannelWireSource.class.isAssignableFrom(CustomDrivingConsoleBlock.class)) {
            HexieAeronauticsMod.LOGGER.error("Custom console is missing its Drive-By-Wire source interface");
            return;
        }
        CustomConsoleCompatHooks.setSableWireBridge(new SableWireConsoleBridge());
        HexieAeronauticsMod.LOGGER.info("Registered {} custom console channels with Drive-By-Wire", CHANNELS.size());
    }

    public static String nextChannel(String current, boolean forward) {
        int index = current == null ? -1 : CHANNELS.indexOf(current);
        if (index < 0) return CHANNELS.getFirst();
        return CHANNELS.get(Math.floorMod(index + (forward ? 1 : -1), CHANNELS.size()));
    }

    @Override
    public boolean isWiringTool(ItemStack stack) {
        return stack.is(WireItems.WIRE.get()) || stack.is(WireItems.WIRE_CUTTER.get());
    }

    @Override
    public void pushConsoleChannels(ServerLevel level, BlockPos pos, int[] strengths) {
        WireNetworkManager network = WireNetworkManager.get(level);
        for (int i = 0; i < CHANNELS.size(); i++) {
            network.setSource(level, pos, CHANNELS.get(i), strengths[i]);
        }
    }

    @Override
    public void clearConsoleChannels(ServerLevel level, BlockPos pos) {
        pushConsoleChannels(level, pos, new int[CHANNELS.size()]);
    }
}
