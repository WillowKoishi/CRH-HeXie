package willow.train.hexie.mc.neoforge1211.consist;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.RestorePlan;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.SavedAnchor;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import static willow.train.hexie.mc.neoforge1211.consist.PlayerCarriageSavedData.PLAYER_BACKUP_NBT_KEY;

/** Minecraft-side persistence, chunk tickets and placement for a passenger reconnecting to a train. */
final class CarriageLoginRestore {
    private record Ticket(ServerLevel level, ChunkPos chunk, int entityId) {
        void release() {
            level.getChunkSource().removeRegionTicket(TicketType.POST_TELEPORT, chunk, 3, entityId);
        }
    }

    private final Map<UUID, Ticket> tickets = new ConcurrentHashMap<>();

    private static PlayerCarriageSavedData data(ServerPlayer player) {
        ServerLevel level = player.server == null ? null : player.server.overworld();
        return level == null ? null : PlayerCarriageSavedData.getOrCreate(level);
    }

    void save(ServerPlayer player, SavedAnchor anchor) {
        PlayerCarriageSavedData data = data(player);
        if (data != null) data.putCore(anchor);
        player.getPersistentData().put(PLAYER_BACKUP_NBT_KEY, PlayerCarriageSavedData.writeAnchor(anchor));
    }

    Optional<SavedAnchor> load(ServerPlayer player) {
        PlayerCarriageSavedData data = data(player);
        UUID id = player.getUUID();
        Optional<SavedAnchor> primary = data == null ? Optional.empty() : data.getCore(id);
        if (primary.isPresent() || !player.getPersistentData().contains(PLAYER_BACKUP_NBT_KEY)) return primary;
        return PlayerCarriageSavedData.readAnchor(id, player.getPersistentData().getCompound(PLAYER_BACKUP_NBT_KEY))
                .filter(anchor -> id.equals(anchor.playerId()));
    }

    void clear(ServerPlayer player) {
        PlayerCarriageSavedData data = data(player);
        if (data != null) data.remove(player.getUUID());
        player.getPersistentData().remove(PLAYER_BACKUP_NBT_KEY);
        release(player.getUUID());
    }

    void release(UUID playerId) {
        Ticket ticket = tickets.remove(playerId);
        if (ticket != null) ticket.release();
    }

    void close() {
        tickets.values().forEach(Ticket::release);
        tickets.clear();
    }

    private void keep(ServerPlayer player, ServerLevel level, ChunkPos chunk) {
        Ticket next = new Ticket(level, chunk, player.getId());
        Ticket previous = tickets.put(player.getUUID(), next);
        if (previous != null && !previous.equals(next)) previous.release();
        // POST_TELEPORT expires. Renew even when the player and carriage remain in the same chunk.
        level.getChunkSource().addRegionTicket(TicketType.POST_TELEPORT, chunk, 3, player.getId());
    }

    boolean prepare(ServerPlayer player, TrainSimulationWorld sim, UUID carriageId) {
        Vec origin = sim.currentSupportFrame(carriageId).map(SupportFrame::origin)
                .or(() -> sim.consists().blockSpace(carriageId).map(space -> space.worldPose().position()))
                .orElse(null);
        if (origin == null) return false;
        String dimension = sim.consists().consistOfCarriage(carriageId).map(ConsistTopology::dimensionId)
                .orElseGet(() -> player.serverLevel().dimension().location().toString());
        ServerLevel level = NeoForgeHexieServerState.levelByDimension(dimension);
        if (level == null) return false;
        ChunkPos chunk = chunkOf(origin);
        keep(player, level, chunk);
        return level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null;
    }

    void teleportToCarriage(ServerPlayer player, RestorePlan.TeleportToCarriage plan) {
        ServerLevel level = NeoForgeHexieServerState.levelByDimension(plan.dimensionId());
        if (level == null) return;
        keep(player, level, chunkOf(plan.worldPos()));
        teleport(player, level, plan.worldPos(), plan.worldYaw(), plan.pitch());
        NeoForgeConsistRuntimeBridge.syncPlayerAfterRestore(player);
    }

    void fallback(ServerPlayer player, RestorePlan.FallbackWorld plan) {
        clear(player);
        ServerLevel level = NeoForgeHexieServerState.levelByDimension(plan.dimensionId());
        Vec pos = plan.worldPos();
        if (level != null && (player.serverLevel() != level
                || player.position().distanceToSqr(pos.x(), pos.y(), pos.z()) > 1e-8)) {
            teleport(player, level, pos, player.getYRot(), plan.pitch());
        }
    }

    private static void teleport(ServerPlayer player, ServerLevel level, Vec pos, float yaw, float pitch) {
        var connection = player.connection instanceof CarriagePlayerConnectionAccess access ? access : null;
        if (connection != null) connection.hexie$setRestoreTeleporting(true);
        try {
            player.teleportTo(level, pos.x(), pos.y(), pos.z(), yaw, pitch);
            player.resetFallDistance();
        } finally {
            if (connection != null) connection.hexie$setRestoreTeleporting(false);
        }
    }

    boolean mount(ServerPlayer player, RestorePlan.RestoreSeated plan, CarriageBlockSpace space) {
        ServerLevel level = NeoForgeHexieServerState.levelByDimension(plan.dimensionId());
        ChunkPos chunk = chunkOf(plan.worldPos());
        if (level == null || player.serverLevel() != level
                || level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) return false;

        if (!CarriageSeats.restore(player, space, plan)) return false;
        clear(player);
        return true;
    }

    void stand(ServerPlayer player, RestorePlan.RestoreStanding plan) {
        clear(player);
        Vec pos = plan.worldPos();
        player.setPos(pos.x(), pos.y(), pos.z());
        player.serverLevel().getChunkSource().move(player);
        player.connection.resetPosition();
        if (player.connection instanceof CarriagePlayerConnectionAccess access) access.hexie$grounded();
        NeoForgeConsistRuntimeBridge.syncPlayerAfterRestore(player);
    }

    private static ChunkPos chunkOf(Vec position) {
        return new ChunkPos(BlockPos.containing(position.x(), position.y(), position.z()));
    }
}
