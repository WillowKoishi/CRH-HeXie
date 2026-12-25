package willow.train.hexie.mc.neoforge1211.customconsole;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.CustomConsoleCellData;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleBinaryCodec;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCabHost;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.*;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime.CreateFreqKey;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime.RedstoneSnapshot;

/**
 * BlockEntity backing {@link CustomDrivingConsoleBlock}.
 *
 * <p>Persists {@link CustomConsoleCellData} (standard {@link ConsoleCellData} cab state + binary
 * {@link CustomConsoleConfig}). All cab synchronization and train outputs flow directly through HeXie's
 * existing {@link CabServerSessionManager} / {@code NeoForgeCabBridge}; whenever {@code cabState} or
 * {@code config} updates, this entity evaluates &amp; broadcasts live Create wireless redstone signals
 * and 16 SableWire analog channels ({@code CH 1..16}).</p>
 */
public final class CustomDrivingConsoleBlockEntity extends HexieBlockEntity {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-CustomConsole");
    public static final String KEY_CONFIG_BYTES = "CustomConsoleConfig";

    private CustomConsoleConfig config = CustomConsoleConfig.DEFAULT;
    private byte[] cachedConfigBytes = encodeSafe(CustomConsoleConfig.DEFAULT);
    private ConsoleCellData cabState = ConsoleCellData.NEUTRAL.withControlValues(
            CustomConsoleRuntime.defaultControlValues(CustomConsoleConfig.DEFAULT));
    private int[] sableChannels = new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
    private Map<CreateFreqKey, Integer> createWireless = Map.of();

    public CustomDrivingConsoleBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.CUSTOM_DRIVING_CONSOLE_BE.get(), pos, state);
    }

    public CustomConsoleConfig config() {
        return config;
    }

    public ConsoleCellData cabState() {
        return cabState;
    }

    public ControlState surfaceState() {
        BlockStateData bsd = currentBlockStateData();
        CabState st = CabServerSessionManager.fromConsoleCellData(cabState, ConsoleKind.CUSTOM, bsd);
        return CustomConsoleCabHost.INSTANCE.surfaceState(bsd, st);
    }

    public int[] sableChannels() {
        return sableChannels.clone();
    }

    public int maxRedstoneOutput() {
        int max = 0;
        for (int v : sableChannels) if (v > max) max = v;
        for (int v : createWireless.values()) if (v > max) max = v;
        return max;
    }

    public CustomConsoleCellData toCellData() {
        return new CustomConsoleCellData(cabState, cachedConfigBytes, config.referencedAssets());
    }

    public BlockStateData currentBlockStateData() {
        BlockState state = getBlockState();
        Direction facing = state != null && state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING)
                : Direction.NORTH;
        return new BlockStateData(
                BlockId.hexie("custom_driving_console"),
                Map.of("facing", facing.getSerializedName()),
                Optional.of(toCellData()));
    }

    public void applyCellData(CustomConsoleCellData data) {
        if (data == null) return;
        CustomConsoleConfig decoded;
        try {
            decoded = data.configBytes().length > 0
                    ? CustomConsoleBinaryCodec.decode(data.configBytes())
                    : CustomConsoleConfig.DEFAULT;
        } catch (IOException e) {
            LOGGER.warn("Failed to decode CustomConsoleConfig at {}: {}", worldPosition, e.getMessage());
            decoded = CustomConsoleConfig.DEFAULT;
        }
        this.config = decoded;
        this.cachedConfigBytes = encodeSafe(decoded);
        Map<String, Integer> norm = CustomConsoleRuntime.normalizeValues(decoded, data.cabState().controlValues());
        this.cabState = data.cabState().withControlValues(norm);
        recomputeRedstoneAndBroadcast();
        notifyUpdate();
    }

    /** Called by existing cab persistence ({@code NeoForgeCabBridge}) when cab controls change. */
    public void applyCabState(ConsoleCellData nextCab) {
        if (nextCab == null) return;
        Map<String, Integer> norm = CustomConsoleRuntime.normalizeValues(config, nextCab.controlValues());
        this.cabState = nextCab.withControlValues(norm);
        recomputeRedstoneAndBroadcast();
        notifyUpdate();
    }

    public void applyConfig(CustomConsoleConfig nextConfig) {
        CustomConsoleConfig effective = nextConfig != null ? nextConfig : CustomConsoleConfig.DEFAULT;
        this.config = effective;
        this.cachedConfigBytes = encodeSafe(effective);
        Map<String, Integer> norm = CustomConsoleRuntime.normalizeValues(effective, cabState.controlValues());
        this.cabState = cabState.withControlValues(norm);
        recomputeRedstoneAndBroadcast();
        notifyUpdate();
    }

    /** Updates one Create wireless redstone frequency pair (invoked by Create's native frequency picker). */
    public boolean updateCreateFrequencyBinding(String controlUid, int notchIndex, int bindingIndex,
                                                String item1, String item2) {
        PlacedControl ctrl = config.findControl(controlUid);
        if (ctrl == null) return false;
        if (ctrl.kind() == ControlKind.HANDLE) {
            if (notchIndex < 0 || notchIndex >= ctrl.notches().size()) return false;
            NotchSpec notch = ctrl.notches().get(notchIndex);
            List<RedstoneBinding> nextBinds = replaceCreateFreq(notch.bindings(), bindingIndex, item1, item2);
            if (nextBinds == null) return false;
            List<NotchSpec> nextNotches = new ArrayList<>(ctrl.notches());
            nextNotches.set(notchIndex, notch.withBindings(nextBinds));
            applyConfig(config.replaceControl(ctrl.withNotches(nextNotches, ctrl.defaultNotch())));
            return true;
        }
        if (ctrl.kind() == ControlKind.BUTTON) {
            List<RedstoneBinding> nextBinds = replaceCreateFreq(ctrl.buttonBindings(), bindingIndex, item1, item2);
            if (nextBinds == null) return false;
            applyConfig(config.replaceControl(ctrl.withButtonProps(
                    ctrl.buttonColor(), ctrl.pressMode(), ctrl.buttonAction(), nextBinds, ctrl.keyCode())));
            return true;
        }
        return false;
    }

    private static List<RedstoneBinding> replaceCreateFreq(
            List<RedstoneBinding> list, int index, String item1, String item2) {
        if (index < 0 || index >= list.size()) return null;
        if (!(list.get(index) instanceof CreateLinkBinding cl)) return null;
        List<RedstoneBinding> copy = new ArrayList<>(list);
        copy.set(index, new CreateLinkBinding(item1, item2, cl.strength()));
        return copy;
    }

    public void recomputeRedstoneAndBroadcast() {
        RedstoneSnapshot snap = CustomConsoleRuntime.evaluateRedstone(config, cabState.controlValues());
        int prevMax = maxRedstoneOutput();
        this.sableChannels = snap.sableChannelsCopy();
        this.createWireless = snap.createWireless();
        if (level instanceof ServerLevel sl) {
            CustomConsoleCompatHooks.pushSableChannels(sl, worldPosition, this.sableChannels);
            CustomConsoleCompatHooks.syncCreateWireless(sl, worldPosition, this.createWireless);
            if (prevMax != maxRedstoneOutput()) {
                sl.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            }
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel) {
            recomputeRedstoneAndBroadcast();
        }
    }

    @Override
    public void setRemoved() {
        if (level instanceof ServerLevel sl) {
            CustomConsoleCompatHooks.removeCreateWireless(sl, worldPosition);
            CustomConsoleCompatHooks.clearSableChannels(sl, worldPosition);
        }
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        if (level instanceof ServerLevel sl) {
            CustomConsoleCompatHooks.removeCreateWireless(sl, worldPosition);
            CustomConsoleCompatHooks.clearSableChannels(sl, worldPosition);
        }
        super.onChunkUnloaded();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        BlockEntityPayloadCodec.writeConsole(tag, cabState);
        tag.putByteArray(KEY_CONFIG_BYTES, cachedConfigBytes);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        BlockEntityPayloadCodec.writeConsole(tag, cabState);
        tag.putByteArray(KEY_CONFIG_BYTES, cachedConfigBytes);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        ConsoleCellData rawCab = BlockEntityPayloadCodec.readConsole(tag);
        byte[] rawCfg = tag.contains(KEY_CONFIG_BYTES) ? tag.getByteArray(KEY_CONFIG_BYTES) : new byte[0];
        CustomConsoleConfig decoded;
        try {
            decoded = rawCfg.length > 0 ? CustomConsoleBinaryCodec.decode(rawCfg) : CustomConsoleConfig.DEFAULT;
        } catch (IOException e) {
            LOGGER.warn("Failed to decode CustomConsoleConfig NBT at {}: {}", worldPosition, e.getMessage());
            decoded = CustomConsoleConfig.DEFAULT;
        }
        this.config = decoded;
        this.cachedConfigBytes = encodeSafe(decoded);
        Map<String, Integer> norm = CustomConsoleRuntime.normalizeValues(decoded, rawCab.controlValues());
        this.cabState = rawCab.withControlValues(norm);
        RedstoneSnapshot snap = CustomConsoleRuntime.evaluateRedstone(decoded, norm);
        this.sableChannels = snap.sableChannelsCopy();
        this.createWireless = snap.createWireless();
        if (clientPacket && level != null && level.isClientSide) {
            CustomConsoleClientHooks.invalidateRender(worldPosition);
        }
    }

    private static byte[] encodeSafe(CustomConsoleConfig cfg) {
        try {
            return CustomConsoleBinaryCodec.encode(cfg);
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public static CustomConsoleCellData readCustomConsoleTag(CompoundTag tag) {
        ConsoleCellData cab = BlockEntityPayloadCodec.readConsole(tag);
        byte[] cfgBytes = tag != null && tag.contains(KEY_CONFIG_BYTES)
                ? tag.getByteArray(KEY_CONFIG_BYTES) : new byte[0];
        CustomConsoleConfig cfg;
        try {
            cfg = cfgBytes.length > 0 ? CustomConsoleBinaryCodec.decode(cfgBytes) : CustomConsoleConfig.DEFAULT;
        } catch (IOException e) {
            cfg = CustomConsoleConfig.DEFAULT;
            cfgBytes = encodeSafe(cfg);
        }
        return new CustomConsoleCellData(cab, cfgBytes, cfg.referencedAssets());
    }

    public static void writeCustomConsoleTag(CompoundTag target, CustomConsoleCellData data) {
        if (target == null || data == null) return;
        BlockEntityPayloadCodec.writeConsole(target, data.cabState());
        target.putByteArray(KEY_CONFIG_BYTES, data.configBytes());
    }
}
