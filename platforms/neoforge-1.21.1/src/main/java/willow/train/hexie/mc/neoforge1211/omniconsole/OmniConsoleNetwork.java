package willow.train.hexie.mc.neoforge1211.omniconsole;

import java.io.IOException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketContext;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.compat.OmniConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.CarriageSeats;
import willow.train.hexie.mc.neoforge1211.network.PacketBuffers;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleBinaryCodec;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime;

/**
 * Editor-only networking for saving Custom Driving Console configurations and opening Create's native
 * wireless frequency picker menu.
 *
 * <p>All live driving interactions, handle dragging, button presses, spring-return releases, keyboard
 * inputs, and cab synchronization reuse HeXie's existing {@code CabInteractionProtocol} exclusively.</p>
 */
public final class OmniConsoleNetwork {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-OmniConsole-Net");

    public static final PacketId SAVE_CONFIG_C2S = PacketId.hexie("omni_console_save");
    public static final PacketId OPEN_CREATE_FREQ_C2S = PacketId.hexie("omni_console_open_create_freq");
    public static final PacketId REOPEN_EDITOR_S2C = PacketId.hexie("omni_console_reopen_editor");
    public static final PacketId SIT_SEAT_C2S = PacketId.hexie("omni_console_sit_seat");
    public static final PacketId SIT_CARRIAGE_SEAT_C2S = PacketId.hexie("omni_console_sit_carriage_seat");

    private static final double MAX_INTERACT_DIST_SQ = 12.0 * 12.0;

    private OmniConsoleNetwork() {}

    public static void register() {
        HexieCore.network().register(PacketDirection.C2S, SAVE_CONFIG_C2S, (ctx, payload) -> {
            ServerPlayer player = resolveSender(ctx);
            if (player == null) return;
            var msg = PacketBuffers.decode(payload, buf -> {
                BlockPos pos = buf.readBlockPos();
                int length = buf.readVarInt();
                if (length != buf.readableBytes()) throw new IllegalArgumentException("Invalid console payload length");
                byte[] config = new byte[length];
                buf.readBytes(config);
                return new SaveMsg(pos, config);
            });
            player.server.execute(() -> handleSave(player, msg));
        });

        HexieCore.network().register(PacketDirection.C2S, OPEN_CREATE_FREQ_C2S, (ctx, payload) -> {
            ServerPlayer player = resolveSender(ctx);
            if (player == null) return;
            var msg = PacketBuffers.decode(payload, buf -> new OpenCreateFreqMsg(
                    buf.readBlockPos(),
                    buf.readUtf(64),
                    buf.readInt(),
                    buf.readInt(),
                    buf.readUtf(128),
                    buf.readUtf(128)));
            player.server.execute(() -> handleOpenCreateFreq(player, msg));
        });

        HexieCore.network().register(PacketDirection.S2C, REOPEN_EDITOR_S2C, (ctx, payload) -> {
            var msg = PacketBuffers.decode(payload, buf -> new ReopenMsg(buf.readBlockPos(), buf.readUtf(64)));
            OmniConsoleClientHooks.openEditor(msg.pos(), msg.selectedUid().isEmpty() ? null : msg.selectedUid());
        });

        HexieCore.network().register(PacketDirection.C2S, SIT_SEAT_C2S, (ctx, payload) -> {
            ServerPlayer player = resolveSender(ctx);
            if (player == null) return;
            var msg = PacketBuffers.decode(payload, buf -> new SitSeatMsg(buf.readBlockPos(), buf.readUtf(64)));
            player.server.execute(() -> handleSitSeat(player, msg));
        });

        HexieCore.network().register(PacketDirection.C2S, SIT_CARRIAGE_SEAT_C2S, (ctx, payload) -> {
            ServerPlayer player = resolveSender(ctx);
            if (player == null) return;
            var msg = PacketBuffers.decode(payload, buf -> new SitCarriageSeatMsg(
                    buf.readUUID(), new Cell(buf.readInt(), buf.readInt(), buf.readInt()), buf.readUtf(64)));
            player.server.execute(() -> handleSitCarriageSeat(player, msg));
        });
    }

    public static void sendSaveConfig(BlockPos pos, OmniConsoleConfig config) {
        try {
            byte[] encoded = OmniConsoleBinaryCodec.encode(config);
            byte[] payload = PacketBuffers.encode(buf -> {
                buf.writeBlockPos(pos);
                buf.writeByteArray(encoded);
            });
            HexieCore.network().sendToServer(SAVE_CONFIG_C2S, payload);
        } catch (IOException e) {
            LOGGER.warn("Failed to encode OmniConsoleConfig for send: {}", e.getMessage());
        }
    }

    public static void sendOpenCreateFreq(BlockPos pos, String controlUid, int notchIndex, int bindingIndex,
                                          String item1, String item2) {
        byte[] payload = PacketBuffers.encode(buf -> {
            buf.writeBlockPos(pos);
            buf.writeUtf(controlUid != null ? controlUid : "", 64);
            buf.writeInt(notchIndex);
            buf.writeInt(bindingIndex);
            buf.writeUtf(item1 != null ? item1 : "", 128);
            buf.writeUtf(item2 != null ? item2 : "", 128);
        });
        HexieCore.network().sendToServer(OPEN_CREATE_FREQ_C2S, payload);
    }

    public static void sendReopenEditor(ServerPlayer player, BlockPos pos, String selectedUid) {
        if (player == null || pos == null) return;
        byte[] payload = PacketBuffers.encode(buf -> {
            buf.writeBlockPos(pos);
            buf.writeUtf(selectedUid != null ? selectedUid : "", 64);
        });
        HexieCore.network().sendToPlayer(player.getUUID(), REOPEN_EDITOR_S2C, payload);
    }

    public static void sendSitSeat(BlockPos consolePos, String seatUid) {
        if (consolePos == null || seatUid == null || seatUid.isEmpty()) return;
        byte[] payload = PacketBuffers.encode(buf -> {
            buf.writeBlockPos(consolePos);
            buf.writeUtf(seatUid, 64);
        });
        HexieCore.network().sendToServer(SIT_SEAT_C2S, payload);
    }

    public static void sendSitCarriageSeat(UUID carriageId, Cell consoleCell, String seatUid) {
        if (carriageId == null || consoleCell == null || seatUid == null || seatUid.isEmpty()) return;
        byte[] payload = PacketBuffers.encode(buf -> {
            buf.writeUUID(carriageId);
            buf.writeInt(consoleCell.x());
            buf.writeInt(consoleCell.y());
            buf.writeInt(consoleCell.z());
            buf.writeUtf(seatUid, 64);
        });
        HexieCore.network().sendToServer(SIT_CARRIAGE_SEAT_C2S, payload);
    }

    private static ServerPlayer resolveSender(PacketContext ctx) {
        if (ctx == null || ctx.senderPlayerId().isEmpty()) return null;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        return server.getPlayerList().getPlayer(ctx.senderPlayerId().get());
    }

    private static void handleSave(ServerPlayer player, SaveMsg msg) {
        if (!canInteract(player, msg.pos())) return;
        ServerLevel level = player.serverLevel();
        if (!(level.getBlockEntity(msg.pos()) instanceof OmniConsoleBlockEntity be)) return;
        try {
            OmniConsoleConfig decoded = OmniConsoleBinaryCodec.decode(msg.configBytes());
            be.applyConfig(decoded);
        } catch (IOException e) {
            LOGGER.warn("Rejected invalid OmniConsoleConfig from {}: {}", player.getName().getString(), e.getMessage());
        }
    }

    private static void handleOpenCreateFreq(ServerPlayer player, OpenCreateFreqMsg msg) {
        if (!canInteract(player, msg.pos())) return;
        ServerLevel level = player.serverLevel();
        if (!(level.getBlockEntity(msg.pos()) instanceof OmniConsoleBlockEntity)) return;
        boolean opened = OmniConsoleCompatHooks.openCreateFrequencyPicker(
                player, msg.pos(), msg.controlUid(), msg.notchIndex(), msg.bindingIndex(),
                msg.item1(), msg.item2());
        if (!opened) {
            player.displayClientMessage(Component.literal("未安装机械动力 (Create)"), true);
        }
    }

    private static void handleSitSeat(ServerPlayer player, SitSeatMsg msg) {
        if (!canInteract(player, msg.pos())) return;
        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(msg.pos());
        if (!(level.getBlockEntity(msg.pos()) instanceof OmniConsoleBlockEntity be)) return;
        Direction facing = state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING) : Direction.NORTH;
        OmniConsoleBlock.sitPlayerOnPlacedSeat(level, msg.pos(), facing, be.config(), msg.seatUid(), player);
    }

    private static void handleSitCarriageSeat(ServerPlayer player, SitCarriageSeatMsg msg) {
        if (player == null || player.isSpectator() || msg.carriageId() == null) return;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        CarriageBlockSpace space = sim.consists().blockSpace(msg.carriageId()).orElse(null);
        if (space == null) return;
        BlockStateData st = space.getBlock(msg.consoleCell());
        if (!OmniConsoleCabHost.isOmniConsolePath(st.blockId().path())) return;
        OmniConsoleConfig cfg = OmniConsoleCabHost.extractConfig(st);
        OmniConsoleConfig.PlacedSeat seat = cfg.findSeat(msg.seatUid());
        int slot = cfg.seatIndex(msg.seatUid());
        if (seat == null || slot < 0) return;
        Face facing = OmniConsoleCabHost.INSTANCE.cabFacing(st);
        Vec worldSeat = space.worldPose().transform(OmniConsoleRuntime.seatWorldPosition(facing, msg.consoleCell(), seat));
        if (player.position().distanceToSqr(worldSeat.x(), worldSeat.y(), worldSeat.z()) > MAX_INTERACT_DIST_SQ) return;
        UUID trainId = sim.consists().consistOfCarriage(msg.carriageId()).map(t -> t.trainId()).orElse(null);
        CarriageSeats.interactOmniConsoleSeat(player, trainId, space, msg.consoleCell(), facing, seat, slot);
    }

    private static boolean canInteract(ServerPlayer player, BlockPos pos) {
        if (player == null || pos == null || player.isSpectator()) return false;
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos)) return false;
        return SableCompatHooks.logicalDistanceSquared(level, player.position(), pos, Vec3.atCenterOf(pos))
                <= MAX_INTERACT_DIST_SQ;
    }

    private record SaveMsg(BlockPos pos, byte[] configBytes) {}
    private record OpenCreateFreqMsg(BlockPos pos, String controlUid, int notchIndex, int bindingIndex, String item1, String item2) {}
    private record ReopenMsg(BlockPos pos, String selectedUid) {}
    private record SitSeatMsg(BlockPos pos, String seatUid) {}
    private record SitCarriageSeatMsg(UUID carriageId, Cell consoleCell, String seatUid) {}
}
