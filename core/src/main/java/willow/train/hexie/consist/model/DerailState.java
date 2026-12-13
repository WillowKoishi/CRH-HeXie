package willow.train.hexie.consist.model;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;

/**
 * Authoritative on-track / track-end / derailed state of a consist.
 *
 * <p>V3 hard invariant: when {@link Status#DERAILED}, carriages remain alive with full interior
 * space and must never be auto-teleported, auto-reattached, or destroyed by external mods.
 * Recovery happens strictly via player Harmony Floppy (single carriage) or Harmony Magneto-Optical Disc
 * (whole consist) pickup and re-deployment.
 */
public record DerailState(Status status, Reason reason, String detail,
                          Map<UUID, DerailedPose> derailedCarriages) {
    public enum Status {
        ON_TRACK,
        AT_TRACK_END,
        DERAILED
    }

    public enum Reason {
        NONE,
        TRACK_END,
        MISSING_TRACK_EDGE,
        HIGH_STRESS,
        COLLISION,
        INCOMPATIBLE_TRACK,
        CONSTRAINT_FAILURE,
        LEGACY_DERAILMENT
    }

    /** World pose and residual coast-down velocity (m/s) of a derailed carriage. */
    public record DerailedPose(Point3 position, double yaw, double pitch, double roll, double residualSpeedMps) {
        public DerailedPose {
            Objects.requireNonNull(position, "position");
            if (!Double.isFinite(yaw) || !Double.isFinite(pitch) || !Double.isFinite(roll)
                    || !Double.isFinite(residualSpeedMps)) {
                throw new IllegalArgumentException("Non-finite derailed carriage pose");
            }
        }
    }

    public static final DerailState ON_TRACK = new DerailState(Status.ON_TRACK, Reason.NONE, "", Map.of());

    public DerailState {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(detail, "detail");
        derailedCarriages = Map.copyOf(derailedCarriages);
    }

    public boolean isDerailed() { return status == Status.DERAILED; }
    public boolean isAtTrackEnd() { return status == Status.AT_TRACK_END; }
    public boolean isOnTrack() { return status == Status.ON_TRACK; }

    /** Returns a derived state with {@code carriageId} omitted from {@link #derailedCarriages()}. */
    public DerailState withoutCarriage(UUID carriageId) {
        if (carriageId == null || !derailedCarriages.containsKey(carriageId)) {
            return this;
        }
        var remaining = new LinkedHashMap<>(derailedCarriages);
        remaining.remove(carriageId);
        return new DerailState(status, reason, detail, remaining);
    }

    /** Returns a derived state retaining only derailed poses belonging to {@code carriageIds} (e.g. after split). */
    public DerailState subsetForCarriages(Collection<UUID> carriageIds) {
        Objects.requireNonNull(carriageIds, "carriageIds");
        if (derailedCarriages.isEmpty()) {
            return this;
        }
        var subset = new LinkedHashMap<UUID, DerailedPose>();
        for (UUID id : carriageIds) {
            if (id == null) continue;
            DerailedPose pose = derailedCarriages.get(id);
            if (pose != null) {
                subset.put(id, pose);
            }
        }
        return new DerailState(status, reason, detail, subset);
    }

    public static DerailState atTrackEnd(String detail) {
        return new DerailState(Status.AT_TRACK_END, Reason.TRACK_END, detail == null ? "" : detail, Map.of());
    }

    public static DerailState derailed(Reason reason, String detail, Map<UUID, DerailedPose> poses) {
        Objects.requireNonNull(reason, "reason");
        if (reason == Reason.NONE || reason == Reason.TRACK_END) {
            throw new IllegalArgumentException("Derailment requires a derailment reason: " + reason);
        }
        return new DerailState(Status.DERAILED, reason, detail == null ? "" : detail, poses);
    }
}
