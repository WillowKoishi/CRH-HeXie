package willow.train.hexie.mc.neoforge1211.compat;

import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.fml.ModList;
import willow.train.hexie.mc.neoforge1211.customconsole.CustomDrivingConsoleBlockEntity;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime.CreateFreqKey;

/**
 * Zero-dependency compatibility SPI ports for the Customizable Driving Console:
 * <ul>
 *   <li><b>Create Wireless Redstone</b>: implemented inside {@code compat/create-neoforge-1.21.1}
 *       using Create's native {@code RedstoneLinkNetworkHandler}, {@code IRedstoneLinkable},
 *       and native ghost-item frequency + player inventory screen.</li>
 *   <li><b>SableWire (Drive-By-Wire-with-Sable, modId {@code drivebywire})</b>: 16 built-in console
 *       analog cable channels ({@code CH-01} to {@code CH-16}, strength {@code 0..15}).</li>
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
        default boolean isWiringTool(ItemStack stack) { return false; }
        void pushConsoleChannels(ServerLevel level, BlockPos pos, int[] channels16);
        void clearConsoleChannels(ServerLevel level, BlockPos pos);
    }

    private record LevelPos(ServerLevel level, BlockPos pos) {}

    private static volatile CreateWirelessBridge createBridge;
    private static volatile SableWireBridge sableWireBridge;
    private static final Map<LevelPos, int[]> SABLE_CHANNEL_STATE = new ConcurrentHashMap<>();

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
        return sableWireBridge != null;
    }

    public static boolean isWiringTool(ItemStack stack) {
        SableWireBridge bridge = sableWireBridge;
        return bridge != null && stack != null && !stack.isEmpty() && bridge.isWiringTool(stack);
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
        SABLE_CHANNEL_STATE.put(new LevelPos(level, pos.immutable()), copy);
        SableWireBridge b = sableWireBridge;
        if (b != null) {
            b.pushConsoleChannels(level, pos, copy);
        }
    }

    public static void clearSableChannels(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return;
        SABLE_CHANNEL_STATE.remove(new LevelPos(level, pos));
        SableWireBridge b = sableWireBridge;
        if (b != null) {
            b.clearConsoleChannels(level, pos);
        }
    }

    private static int[] channelSnapshot(Level level, BlockPos pos) {
        if (level == null || pos == null) return null;
        if (level instanceof ServerLevel server) {
            int[] cached = SABLE_CHANNEL_STATE.get(new LevelPos(server, pos));
            if (cached != null) return cached;
        } else if (!level.isClientSide()) {
            return null;
        }
        // Sable moves NBT before the new block entity's onLoad. Never load a chunk to seed a wire.
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null && chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK)
                instanceof CustomDrivingConsoleBlockEntity be && !be.isRemoved()) {
            return be.sableChannels();
        }
        return null;
    }

    /** Distinguish a console driving zero from another mod's source using a similar channel name. */
    public static OptionalInt findSableChannel(Level level, BlockPos pos, int channel1to16) {
        if (channel1to16 < 1 || channel1to16 > CustomConsoleConfig.SABLE_CHANNEL_COUNT) return OptionalInt.empty();
        int[] ch = channelSnapshot(level, pos);
        return ch == null ? OptionalInt.empty() : OptionalInt.of(ch[channel1to16 - 1]);
    }

    public static int readSableChannel(Level level, BlockPos pos, int channel1to16) {
        return findSableChannel(level, pos, channel1to16).orElse(0);
    }

    public static int[] readAllSableChannels(Level level, BlockPos pos) {
        int[] ch = channelSnapshot(level, pos);
        return ch != null ? ch.clone() : new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
    }

    public static void clearAll() {
        SABLE_CHANNEL_STATE.clear();
    }
}
