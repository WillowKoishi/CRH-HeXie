package willow.train.hexie.consist.player;

import java.util.UUID;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.ActiveAttachment;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.IdleProjection;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.WorldPoseSnapshot;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol.RelativeStateS2C;
import static willow.train.hexie.consist.player.ServerCarriagePlayerTracker.SYNC_UPDATE_INTERVAL_TICKS;
import static willow.train.hexie.consist.player.ServerCarriagePlayerTracker.isValidWorldPosition;
import static willow.train.hexie.consist.player.ServerCarriagePlayerTracker.wrapDegrees;

/** One standing player's world projection and observer samples. Confined to the tracker lock. */
final class StandingPlayerSync {
    private final UUID playerId;
    private SupportFrame projectedFrame;
    private IdleProjection projection;
    private RelativeStateS2C lastBroadcast;
    private boolean published;
    private boolean settling;

    StandingPlayerSync(UUID playerId) {
        this.playerId = playerId;
    }

    void moved(SupportFrame frame, UUID carriageId, Vec position, float yaw, float pitch) {
        projectedFrame = frame;
        projection = new IdleProjection(playerId, carriageId, position, yaw, pitch);
    }

    IdleProjection project(SupportFrame frame, ActiveAttachment standing) {
        // Every accepted client move (including a carriage switch) replaces the projection.
        if (!frame.equals(projectedFrame)) {
            Vec position = frame.world(standing.localPos());
            if (!isValidWorldPosition(position)) return null;
            float yaw = wrapDegrees((float) Math.toDegrees(frame.yawRadians()) + standing.localYaw());
            moved(frame, standing.carriageId(), position, yaw, standing.pitch());
        }
        return projection;
    }

    boolean published() {
        return published;
    }

    RelativeStateS2C direct(ActiveAttachment standing, long tick) {
        // A new observer may receive this before the first broadcast. It needs a detach too,
        // but its private snapshot must not delay the next sample for the other observers.
        if (lastBroadcast != null) {
            // The player may return to the previous pose before the next broadcast.
            if (!lastBroadcast.carriageId().equals(standing.carriageId())) lastBroadcast = null;
            else if (poseChanged(standing)) settling = true;
        }
        return sample(standing, tick);
    }

    private boolean poseChanged(ActiveAttachment standing) {
        return !lastBroadcast.position().equals(standing.localPos())
                || Float.compare(lastBroadcast.yaw(), standing.localYaw()) != 0
                || Float.compare(lastBroadcast.pitch(), standing.pitch()) != 0;
    }

    private RelativeStateS2C sample(ActiveAttachment standing, long tick) {
        published = true;
        return new RelativeStateS2C(playerId, true, standing.carriageId(), standing.localPos(),
                standing.localYaw(), standing.pitch(), false, tick, 0L);
    }

    RelativeStateS2C broadcast(ActiveAttachment standing, long tick) {
        boolean continuing = lastBroadcast != null && lastBroadcast.carriageId().equals(standing.carriageId());
        boolean moved = false;
        if (continuing) {
            long elapsed = tick - lastBroadcast.sampleTick();
            if (elapsed >= 0L && elapsed < SYNC_UPDATE_INTERVAL_TICKS) return null;
            moved = poseChanged(standing);
            if (!moved && !settling) return null;
        }
        settling = moved;
        lastBroadcast = sample(standing, tick);
        return lastBroadcast;
    }

    RelativeStateS2C detach(WorldPoseSnapshot pose, long tick) {
        Vec pos = pose == null ? projection.worldPos() : pose.worldPos();
        float yaw = pose == null ? projection.worldYaw() : pose.worldYaw();
        float pitch = pose == null ? projection.pitch() : pose.pitch();
        return new RelativeStateS2C(playerId, false, CarriagePlayerProtocol.NIL_UUID, pos,
                wrapDegrees(yaw), wrapDegrees(pitch), false, tick, 0L);
    }
}
