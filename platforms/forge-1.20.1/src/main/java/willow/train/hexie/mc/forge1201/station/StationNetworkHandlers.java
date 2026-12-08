package willow.train.hexie.mc.forge1201.station;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.station.sign.GroundStationSignService;

/**
 * Pure-V3 Z10 Station C2S network handler over {@link HexieCore#network()}.
 * Replaces legacy {@code GroundStationSignUpdatePacket} (matching original {@code H:\hexie} scope).
 */
public final class StationNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Station-Net");

    public static final PacketId GROUND_STATION_SIGN_UPDATE =
            new PacketId(HexieCore.MOD_ID, "station/ground_station_sign_update");

    private static volatile boolean registered;

    private StationNetworkHandlers() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        HexieCore.network().register(PacketDirection.C2S, GROUND_STATION_SIGN_UPDATE, (ctx, payload) -> {
            UUID senderId = ctx.senderPlayerId().orElse(null);
            if (senderId == null) return;
            ServerPlayer player = resolvePlayer(senderId);
            if (player == null) return;
            handleGroundStationSignUpdate(player, payload);
        });
    }

    public static void sendGroundStationSignUpdate(BlockPos pos, String[] fields) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
            for (int i = 0; i < 4; i++) {
                String value = (fields != null && i < fields.length && fields[i] != null) ? fields[i] : "";
                out.writeUTF(GroundStationSignService.clean(value));
            }
            out.flush();
            HexieCore.network().sendToServer(GROUND_STATION_SIGN_UPDATE, baos.toByteArray());
        } catch (IOException ex) {
            LOGGER.error("Failed encoding ground station sign update", ex);
        }
    }

    private static void handleGroundStationSignUpdate(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            String[] fields = new String[4];
            for (int i = 0; i < 4; i++) fields[i] = GroundStationSignService.clean(in.readUTF());

            if (!(player.containerMenu instanceof GroundStationSignMenu menu)) return;
            if (!menu.pos.equals(pos) || !menu.stillValid(player)) return;
            if (player.level().getBlockEntity(pos) instanceof GroundStationSignEntity sign) {
                sign.update(fields);
            }
        } catch (IOException ex) {
            LOGGER.warn("Malformed ground station sign update packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static ServerPlayer resolvePlayer(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null ? server.getPlayerList().getPlayer(uuid) : null;
    }
}
