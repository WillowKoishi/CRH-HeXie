package willow.train.hexie.mc.neoforge1211.compat;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime.CreateFreqKey;

/**
 * Zero-dependency compatibility SPI ports for the Customizable Driving Console:
 * <ul>
 *   <li><b>Create Wireless Redstone</b>: implemented inside {@code compat/create-neoforge-1.21.1}
 *       using Create's native {@code RedstoneLinkNetworkHandler}, {@code IRedstoneLinkable},
 *       and native ghost-item frequency + player inventory screen.</li>
 *   <li><b>SableWire (Drive-By-Wire-with-Sable, modId {@code drivebywire})</b>: 16 built-in console
 *       analog cable channels ({@code CH 1..16}, {@code 0..15}) exposed cleanly to SableWire compat.</li>
 * </ul>
 */
public final class CustomConsoleCompatHooks {
    public interface CreateWirelessBridge {
        void syncTransmitters(ServerLevel level, BlockPos pos, Map<CreateFreqKey, Integer> strengths);
        void removeTransmitters(ServerLevel level, BlockPos pos);
        boolean openFrequencyPicker(ServerPlayer player, BlockPos consolePos,
                                    String controlUid, int notchIndex, int bindingIndex,
                                    String currentItem1, String currentItem2);
    }

    public interface SableWireBridge {
        void pushConsoleChannels(ServerLevel level, BlockPos pos, int[] channels16);
        void clearConsoleChannels(ServerLevel level, BlockPos pos);
    }

    private record DimPos(ResourceKey<Level> dimension, BlockPos pos) {}

    private static volatile CreateWirelessBridge createBridge;
    private static volatile SableWireBridge sableWireBridge;
    private static final Map<DimPos, int[]> SABLE_CHANNEL_STATE = new ConcurrentHashMap<>();

    private CustomConsoleCompatHooks() {}

    public static void setCreateWirelessBridge(CreateWirelessBridge bridge) {
        createBridge = bridge;
    }

    public static void setSableWireBridge(SableWireBridge bridge) {
        sableWireBridge = bridge;
    }

    public static boolean isCreateLoaded() {
        return createBridge != null || ModList.get().isLoaded("create");
    }

    public static boolean isSableWireLoaded() {
        return sableWireBridge != null
                || ModList.get().isLoaded("drivebywire")
                || ModList.get().isLoaded("sablewire")
                || ModList.get().isLoaded("sable");
    }

    public static void syncCreateWireless(ServerLevel level, BlockPos pos, Map<CreateFreqKey, Integer> strengths) {
        CreateWirelessBridge b = createBridge;
        if (b != null && level != null && pos != null) {
            b.syncTransmitters(level, pos, strengths != null ? strengths : Map.of());
        }
    }

    public static void removeCreateWireless(ServerLevel level, BlockPos pos) {
        CreateWirelessBridge b = createBridge;
        if (b != null && level != null && pos != null) {
            b.removeTransmitters(level, pos);
        }
    }

    public static boolean openCreateFrequencyPicker(ServerPlayer player, BlockPos consolePos,
                                                    String controlUid, int notchIndex, int bindingIndex,
                                                    String currentItem1, String currentItem2) {
        CreateWirelessBridge b = createBridge;
        if (b == null || player == null || consolePos == null) return false;
        return b.openFrequencyPicker(player, consolePos, controlUid, notchIndex, bindingIndex, currentItem1, currentItem2);
    }

    public static void pushSableChannels(ServerLevel level, BlockPos pos, int[] channels16) {
        if (level == null || pos == null) return;
        int[] copy = new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
        if (channels16 != null) {
            System.arraycopy(channels16, 0, copy, 0, Math.min(copy.length, channels16.length));
        }
        SABLE_CHANNEL_STATE.put(new DimPos(level.dimension(), pos.immutable()), copy);
        SableWireBridge b = sableWireBridge;
        if (b != null) {
            b.pushConsoleChannels(level, pos, copy);
        }
    }

    public static void clearSableChannels(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return;
        SABLE_CHANNEL_STATE.remove(new DimPos(level.dimension(), pos.immutable()));
        SableWireBridge b = sableWireBridge;
        if (b != null) {
            b.clearConsoleChannels(level, pos);
        }
    }

    /** Public zero-dep channel query for SableWire / Drive-By-Wire / external listeners (channels 1..16 -> 0..15). */
    public static int readSableChannel(Level level, BlockPos pos, int channel1to16) {
        if (level == null || pos == null || channel1to16 < 1 || channel1to16 > CustomConsoleConfig.SABLE_CHANNEL_COUNT) {
            return 0;
        }
        int[] ch = SABLE_CHANNEL_STATE.get(new DimPos(level.dimension(), pos.immutable()));
        return ch != null ? ch[channel1to16 - 1] : 0;
    }

    public static int[] readAllSableChannels(Level level, BlockPos pos) {
        if (level == null || pos == null) return new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
        int[] ch = SABLE_CHANNEL_STATE.get(new DimPos(level.dimension(), pos.immutable()));
        return ch != null ? ch.clone() : new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
    }

    public static void clearAll() {
        SABLE_CHANNEL_STATE.clear();
    }
}
