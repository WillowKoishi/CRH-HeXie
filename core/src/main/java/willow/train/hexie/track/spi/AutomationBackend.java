package willow.train.hexie.track.spi;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.RouteCursor;

/**
 * Backend automation, schedule access, route preview, and control-authority arbitration SPI (#7).
 */
public interface AutomationBackend {

    /**
     * Control authority arbitration order:
     * {@code SAFETY_OVERRIDE > MANUAL_PLAYER > BACKEND_ATO}.
     */
    enum ControlAuthority {
        BACKEND_ATO(100),
        MANUAL_PLAYER(200),
        SAFETY_OVERRIDE(300);

        private final int priority;

        ControlAuthority(int priority) {
            this.priority = priority;
        }

        public int priority() {
            return priority;
        }

        public boolean overrides(ControlAuthority other) {
            Objects.requireNonNull(other, "other");
            return this.priority > other.priority;
        }

        public static ControlAuthority highest(ControlAuthority a, ControlAuthority b) {
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            return a.priority >= b.priority ? a : b;
        }
    }

    /** Optional direct throttle/brake command alternative to high-level physical ATO intent. */
    record DirectCommand(double throttle, double brake) {
        public DirectCommand {
            if (!Double.isFinite(throttle) || !Double.isFinite(brake)) {
                throw new IllegalArgumentException("throttle and brake must be finite");
            }
        }
    }

    /**
     * High-level automation intent consumed by HeXie's physical ATO, with optional {@code directCommand}
     * passthrough when a backend supplies direct throttle/brake commands.
     */
    record AutomationIntent(
            double targetSpeedMps,
            long stopTargetEdgeId,
            double stopTargetS,
            StationDirectoryFeed.DoorSide desiredDoorSide,
            int dwellTicks,
            boolean horn,
            Boolean pantograph,
            boolean reverseCab,
            List<DirectedEdge> desiredRoutePlan,
            DirectCommand directCommand) {

        public AutomationIntent {
            if (!Double.isNaN(targetSpeedMps) && (!Double.isFinite(targetSpeedMps) || targetSpeedMps < 0.0)) {
                throw new IllegalArgumentException("targetSpeedMps must be NaN or non-negative finite");
            }
            if (!Double.isNaN(stopTargetS) && (!Double.isFinite(stopTargetS) || stopTargetS < 0.0)) {
                throw new IllegalArgumentException("stopTargetS must be NaN or non-negative finite");
            }
            desiredDoorSide = desiredDoorSide == null ? StationDirectoryFeed.DoorSide.NONE : desiredDoorSide;
            if (dwellTicks < 0) {
                throw new IllegalArgumentException("dwellTicks must be non-negative: " + dwellTicks);
            }
            desiredRoutePlan = desiredRoutePlan == null ? List.of() : List.copyOf(desiredRoutePlan);
        }

        /** High-level ATO intent constructor without direct throttle/brake override. */
        public AutomationIntent(
                double targetSpeedMps,
                long stopTargetEdgeId,
                double stopTargetS,
                StationDirectoryFeed.DoorSide desiredDoorSide,
                int dwellTicks,
                boolean horn,
                Boolean pantograph,
                boolean reverseCab,
                List<DirectedEdge> desiredRoutePlan) {
            this(targetSpeedMps, stopTargetEdgeId, stopTargetS, desiredDoorSide, dwellTicks,
                    horn, pantograph, reverseCab, desiredRoutePlan, null);
        }

        /** Direct throttle/brake command factory. */
        public static AutomationIntent direct(double throttle, double brake) {
            return new AutomationIntent(
                    Double.NaN, 0L, Double.NaN, StationDirectoryFeed.DoorSide.NONE,
                    0, false, null, false, List.of(), new DirectCommand(throttle, brake));
        }

        public boolean hasDirectCommand() {
            return directCommand != null;
        }

        public boolean hasStopTarget() {
            return Double.isFinite(stopTargetS);
        }
    }

    record Waypoint(
            String stationId,
            String platformId,
            int minDwellTicks,
            Map<String, String> rules) {
        public Waypoint {
            Objects.requireNonNull(stationId, "stationId");
            platformId = platformId == null ? "" : platformId;
            if (minDwellTicks < 0) {
                throw new IllegalArgumentException("minDwellTicks must be non-negative");
            }
            rules = rules == null ? Map.of() : Map.copyOf(rules);
        }
    }

    record ScheduleSnapshot(
            UUID trainId,
            String scheduleName,
            int currentIndex,
            boolean looping,
            List<Waypoint> waypoints) {
        public ScheduleSnapshot {
            Objects.requireNonNull(trainId, "trainId");
            scheduleName = scheduleName == null ? "" : scheduleName;
            if (currentIndex < 0) {
                throw new IllegalArgumentException("currentIndex must be non-negative");
            }
            waypoints = waypoints == null ? List.of() : List.copyOf(waypoints);
        }
    }

    interface SchedulePort {
        Optional<ScheduleSnapshot> readSchedule(UUID trainId);

        boolean writeSchedule(UUID trainId, ScheduleSnapshot schedule);
    }

    record RoutePreview(
            List<DirectedEdge> plannedEdges,
            List<SignalState> upcomingSignals,
            String nextStationId,
            double distanceToNextStationM) {
        public RoutePreview {
            plannedEdges = plannedEdges == null ? List.of() : List.copyOf(plannedEdges);
            upcomingSignals = upcomingSignals == null ? List.of() : List.copyOf(upcomingSignals);
            nextStationId = nextStationId == null ? "" : nextStationId;
            if (!Double.isNaN(distanceToNextStationM)
                    && (!Double.isFinite(distanceToNextStationM) || distanceToNextStationM < 0.0)) {
                throw new IllegalArgumentException("distanceToNextStationM must be NaN or non-negative finite");
            }
        }
    }

    interface RoutePreviewQuery {
        Optional<RoutePreview> previewRoute(UUID trainId, double lookaheadMeters);
    }

    interface TrainOperationListener {
        TrainOperationListener NOOP = new TrainOperationListener() {};

        default void onStationStopped(UUID trainId, String stationId, String platformId) {}

        default void onDoorsStateChanged(UUID trainId, StationDirectoryFeed.DoorSide openSide) {}

        default void onControlModeChanged(UUID trainId, ControlAuthority activeAuthority) {}

        default void onConsistTopologyChanged(UUID trainId, int carriageCount) {}

        default void onDerailed(UUID trainId, String reason) {}
    }

    Optional<AutomationIntent> pollIntent(
            UUID trainId,
            RouteCursor headCursor,
            double currentSpeedMps,
            ControlAuthority activeAuthority);

    /**
     * First non-passable point on a swept directed edge. Distances are measured from the entrance
     * in the direction of travel. A backend reports track constraints only; physics applies the stop.
     */
    default double firstStopOnEdge(UUID trainId, String dimension, DirectedEdge edge,
                                    double length, double from, double to) {
        return Double.NaN;
    }

    default Optional<SchedulePort> schedulePort() {
        return Optional.empty();
    }

    default Optional<RoutePreviewQuery> routePreview() {
        return Optional.empty();
    }

    default TrainOperationListener operationListener() {
        return TrainOperationListener.NOOP;
    }
}
