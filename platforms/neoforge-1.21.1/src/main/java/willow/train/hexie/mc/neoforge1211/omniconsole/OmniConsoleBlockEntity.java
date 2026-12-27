package willow.train.hexie.mc.neoforge1211.omniconsole;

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
import willow.train.hexie.base.space.payload.OmniConsoleCellData;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.compat.OmniConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.traincontrol.DrivingConsoleBlockEntity;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleBinaryCodec;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.*;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime.CreateFreqKey;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime.RedstoneSnapshot;

/**
 * BlockEntity backing {@link OmniConsoleBlock}.
 *
 * <p>Persists {@link OmniConsoleCellData} (standard {@link ConsoleCellData} cab state + binary
 * {@link OmniConsoleConfig}). All cab synchronization and train outputs flow directly through HeXie's
 * existing {@link CabServerSessionManager} / {@code NeoForgeCabBridge}; whenever {@code cabState} or
 * {@code config} updates, this entity evaluates &amp; broadcasts live Create wireless redstone signals
 * and 16 SableWire analog channels ({@code CH 1..16}).</p>
 */
public final class OmniConsoleBlockEntity extends DrivingConsoleBlockEntity {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-OmniConsole");
    public static final String KEY_CONFIG_BYTES = "OmniConsoleConfig";
    public static final String LEGACY_KEY_CONFIG_BYTES = "CustomConsoleConfig";

    private OmniConsoleConfig config = OmniConsoleConfig.DEFAULT;
    private byte[] cachedConfigBytes = encodeSafe(OmniConsoleConfig.DEFAULT);
    private int[] sableChannels = new int[OmniConsoleConfig.SABLE_CHANNEL_COUNT];
    private Map<CreateFreqKey, Integer> createWireless = Map.of();

    public OmniConsoleBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.OMNI_CONSOLE_BE.get(), pos, state);
        cellData = ConsoleCellData.NEUTRAL.withControlValues(OmniConsoleRuntime.defaultControlValues(config));
    }

    public OmniConsoleConfig config() {
        return config;
    }

    public ConsoleCellData cabState() {
        return cellData;
    }

    public ControlState surfaceState() {
        BlockStateData bsd = currentBlockStateData();
        CabState st = CabServerSessionManager.fromConsoleCellData(cellData, ConsoleKind.OMNI, bsd);
        return OmniConsoleCabHost.INSTANCE.surfaceState(bsd, st);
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

    public OmniConsoleCellData toCellData() {
        return new OmniConsoleCellData(cellData, cachedConfigBytes, config.referencedAssets());
    }

    public BlockStateData currentBlockStateData() {
        BlockState state = getBlockState();
        Direction facing = state != null && state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING)
                : Direction.NORTH;
        return new BlockStateData(
                BlockId.hexie("omni_console"),
                Map.of("facing", facing.getSerializedName()),
                Optional.of(toCellData()));
    }

    public void applyCellData(OmniConsoleCellData data) {
        if (data == null) return;
        OmniConsoleConfig decoded;
        try {
            decoded = data.configBytes().length > 0
                    ? OmniConsoleBinaryCodec.decode(data.configBytes())
                    : OmniConsoleConfig.DEFAULT;
        } catch (IOException e) {
            LOGGER.warn("Failed to decode OmniConsoleConfig at {}: {}", worldPosition, e.getMessage());
            decoded = OmniConsoleConfig.DEFAULT;
        }
        this.config = decoded;
        this.cachedConfigBytes = encodeSafe(decoded);
        Map<String, Integer> norm = OmniConsoleRuntime.normalizeValues(decoded, data.cabState().controlValues());
        this.cellData = data.cabState().withControlValues(norm);
        recomputeRedstoneAndBroadcast();
        notifyUpdate();
    }

    /** Called by existing cab persistence ({@code NeoForgeCabBridge}) when cab controls change. */
    public void applyCabState(ConsoleCellData nextCab) {
        if (nextCab == null) return;
        Map<String, Integer> norm = OmniConsoleRuntime.normalizeValues(config, nextCab.controlValues());
        this.cellData = nextCab.withControlValues(norm);
        recomputeRedstoneAndBroadcast();
        notifyUpdate();
    }

    public void applyConfig(OmniConsoleConfig nextConfig) {
        OmniConsoleConfig effective = nextConfig != null ? nextConfig : OmniConsoleConfig.DEFAULT;
        this.config = effective;
        this.cachedConfigBytes = encodeSafe(effective);
        Map<String, Integer> norm = OmniConsoleRuntime.normalizeValues(effective, cellData.controlValues());
        this.cellData = cellData.withControlValues(norm);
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
        RedstoneSnapshot snap = OmniConsoleRuntime.evaluateRedstone(config, cellData.controlValues());
        int prevMax = maxRedstoneOutput();
        this.sableChannels = snap.sableChannelsCopy();
        this.createWireless = snap.createWireless();
        if (level instanceof ServerLevel sl) {
            OmniConsoleCompatHooks.pushSableChannels(sl, worldPosition, this.sableChannels);
            OmniConsoleCompatHooks.syncCreateWireless(sl, worldPosition, this.createWireless);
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
            OmniConsoleCompatHooks.removeCreateWireless(sl, worldPosition);
            OmniConsoleCompatHooks.clearSableChannels(sl, worldPosition);
        }
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        if (level instanceof ServerLevel sl) {
            OmniConsoleCompatHooks.removeCreateWireless(sl, worldPosition);
            OmniConsoleCompatHooks.clearSableChannels(sl, worldPosition);
        }
        super.onChunkUnloaded();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putByteArray(KEY_CONFIG_BYTES, cachedConfigBytes);
        tag.remove(LEGACY_KEY_CONFIG_BYTES);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.putByteArray(KEY_CONFIG_BYTES, cachedConfigBytes);
        tag.remove(LEGACY_KEY_CONFIG_BYTES);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        ConsoleCellData rawCab = BlockEntityPayloadCodec.readConsole(tag);
        byte[] rawCfg = readRawConfigBytes(tag);
        OmniConsoleConfig decoded;
        try {
            decoded = rawCfg.length > 0 ? OmniConsoleBinaryCodec.decode(rawCfg) : OmniConsoleConfig.DEFAULT;
        } catch (IOException e) {
            LOGGER.warn("Failed to decode OmniConsoleConfig NBT at {}: {}", worldPosition, e.getMessage());
            decoded = OmniConsoleConfig.DEFAULT;
        }
        this.config = decoded;
        this.cachedConfigBytes = encodeSafe(decoded);
        Map<String, Integer> norm = OmniConsoleRuntime.normalizeValues(decoded, rawCab.controlValues());
        this.cellData = rawCab.withControlValues(norm);
        RedstoneSnapshot snap = OmniConsoleRuntime.evaluateRedstone(decoded, norm);
        this.sableChannels = snap.sableChannelsCopy();
        this.createWireless = snap.createWireless();
        if (clientPacket && level != null && level.isClientSide) {
            OmniConsoleClientHooks.invalidateRender(worldPosition);
        }
    }

    private static byte[] encodeSafe(OmniConsoleConfig cfg) {
        try {
            return OmniConsoleBinaryCodec.encode(cfg);
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static byte[] readRawConfigBytes(CompoundTag tag) {
        if (tag == null) return new byte[0];
        if (tag.contains(KEY_CONFIG_BYTES)) return tag.getByteArray(KEY_CONFIG_BYTES);
        if (tag.contains(LEGACY_KEY_CONFIG_BYTES)) return tag.getByteArray(LEGACY_KEY_CONFIG_BYTES);
        return new byte[0];
    }

    public static OmniConsoleCellData readOmniConsoleTag(CompoundTag tag) {
        ConsoleCellData cab = BlockEntityPayloadCodec.readConsole(tag);
        byte[] cfgBytes = readRawConfigBytes(tag);
        OmniConsoleConfig cfg;
        try {
            cfg = cfgBytes.length > 0 ? OmniConsoleBinaryCodec.decode(cfgBytes) : OmniConsoleConfig.DEFAULT;
        } catch (IOException e) {
            cfg = OmniConsoleConfig.DEFAULT;
            cfgBytes = encodeSafe(cfg);
        }
        return new OmniConsoleCellData(cab, cfgBytes, cfg.referencedAssets());
    }

    public static void writeOmniConsoleTag(CompoundTag target, OmniConsoleCellData data) {
        if (target == null || data == null) return;
        BlockEntityPayloadCodec.writeConsole(target, data.cabState());
        target.putByteArray(KEY_CONFIG_BYTES, data.configBytes());
        target.remove(LEGACY_KEY_CONFIG_BYTES);
    }
}
