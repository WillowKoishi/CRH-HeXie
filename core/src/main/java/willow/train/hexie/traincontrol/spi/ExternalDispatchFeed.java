package willow.train.hexie.traincontrol.spi;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainDisplayReadings;
import willow.train.hexie.traincontrol.ctcs2.CtcsControl;

/**
 * API-2 Inbound Feed: optional route, signal block, station, timetable, and traction-power
 * observations supplied from native stations or external dispatch/signaling layers into Z5.
 */
public interface ExternalDispatchFeed {
    record RouteObservation(DmiState.Target stationTarget,
                            String stationLabel,
                            String status,
                            String trainNumber,
                            String clockTime,
                            String kilometerMarker,
                            List<CtcsControl.Section> sections,
                            List<CtcsProfile.SpeedTarget> speedRestrictions,
                            boolean navigating,
                            boolean waypointTransition,
                            boolean departurePermitted,
                            StationStopControl.StationObservation stationObservation,
                            boolean tractionPowerAvailable) {
        public static final RouteObservation UNAVAILABLE = new RouteObservation(
                null, "", "", "", "", "", List.of(), List.of(), false, false, false, null, true);

        public RouteObservation {
            Objects.requireNonNull(stationLabel, "stationLabel");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(trainNumber, "trainNumber");
            Objects.requireNonNull(clockTime, "clockTime");
            Objects.requireNonNull(kilometerMarker, "kilometerMarker");
            sections = List.copyOf(sections);
            speedRestrictions = List.copyOf(speedRestrictions);
        }

        public TrainDisplayReadings.Route toDisplayRoute(StationStopControl.State stationStop) {
            if (stationTarget == null && sections.isEmpty() && speedRestrictions.isEmpty() && !navigating) {
                return TrainDisplayReadings.Route.unavailable().withStationStop(stationStop);
            }
            return TrainDisplayReadings.Route.observed(stationTarget, stationLabel, status, sections, speedRestrictions)
                    .withStationStop(stationStop);
        }
    }

    RouteObservation observe(java.util.UUID trainId, int cabDirection);
}
