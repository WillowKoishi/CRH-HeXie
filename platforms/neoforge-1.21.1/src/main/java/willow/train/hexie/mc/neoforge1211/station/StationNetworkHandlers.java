package willow.train.hexie.mc.neoforge1211.station;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.station.sign.GroundStationSignProtocol;
import willow.train.hexie.station.sign.GroundStationSignService;

/**
 * Pure-V3 Z10 Station C2S network handler over {@link HexieCore#network()},
 * delegating wire encode/decode strictly to {@link GroundStationSignProtocol} and enforcing
 * {@link GroundStationSignMenu#stillValid}.
 */
public final class StationNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Station-Net");

    private static final PacketId LIFT = PacketId.hexie("station/noodle_lift");
    public static final PacketId GROUND_STATION_SIGN_UPDATE = GroundStationSignProtocol.UPDATE_C2S;

    private static volatile boolean registered;

    private StationNetworkHandlers() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        HexieCore.network().register(PacketDirection.C2S, LIFT, (ctx, payload) -> {
            if (payload.length == 1) ctx.senderPlayerId().ifPresent(id -> NoodleDining.lift(id, Byte.toUnsignedInt(payload[0])));
        });
        HexieCore.network().register(PacketDirection.C2S, GROUND_STATION_SIGN_UPDATE, (ctx, payload) -> {
            UUID senderId = ctx.senderPlayerId().orElse(null);
            if (senderId == null) return;
            ServerPlayer player = resolvePlayer(senderId);
            if (player == null) return;
            handleGroundStationSignUpdate(player, payload);
        });
    }

    public static void lift(int steps) {
        HexieCore.network().sendToServer(LIFT, new byte[]{(byte) steps});
    }

    public static void sendGroundStationSignUpdate(BlockPos pos, String[] fields) {
        String[] safe = new String[GroundStationSignProtocol.FIELD_COUNT];
        for (int i = 0; i < GroundStationSignProtocol.FIELD_COUNT; i++) {
            String value = (fields != null && i < fields.length && fields[i] != null) ? fields[i] : "";
            safe[i] = GroundStationSignService.clean(value);
        }
        GroundStationSignProtocol.sendUpdate(
                HexieCore.network(),
                new GroundStationSignProtocol.UpdateSubmit(pos.getX(), pos.getY(), pos.getZ(), safe));
    }

    private static void handleGroundStationSignUpdate(ServerPlayer player, byte[] payload) {
        GroundStationSignProtocol.UpdateSubmit submit;
        try {
            submit = GroundStationSignProtocol.decodeUpdate(payload);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Malformed ground station sign update packet from {}", player.getGameProfile().getName(), ex);
            return;
        }
        BlockPos pos = new BlockPos(submit.x(), submit.y(), submit.z());
        if (!(player.containerMenu instanceof GroundStationSignMenu menu)) return;
        if (!menu.pos.equals(pos) || !menu.stillValid(player)) return;
        if (player.level().getBlockEntity(pos) instanceof GroundStationSignEntity sign) {
            sign.update(submit.applyTo(sign.content()));
        }
    }

    private static ServerPlayer resolvePlayer(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null ? server.getPlayerList().getPlayer(uuid) : null;
    }
}
