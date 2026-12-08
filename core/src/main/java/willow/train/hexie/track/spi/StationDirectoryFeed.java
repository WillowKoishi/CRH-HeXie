package willow.train.hexie.track.spi;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.track.engine.Direction;

/**
 * Station, platform, and transit line directory SPI (#5).
 * Feeds route navigation, L1 system maps, passenger information displays (PIS), and platform door side selection.
 */
public interface StationDirectoryFeed {

    enum DoorSide {
        NONE,
        LEFT,
        RIGHT,
        BOTH
    }

    record StationAnchor(
            String stationId,
            String displayName,
            String platformId,
            Set<String> lineIds,
            long edgeId,
            double startS,
            double endS,
            double stopMarkerS,
            Direction facing,
            DoorSide doorSide) {
        public StationAnchor {
            Objects.requireNonNull(stationId, "stationId");
            displayName = displayName == null ? "" : displayName;
            platformId = platformId == null ? "" : platformId;
            lineIds = lineIds == null ? Set.of() : Set.copyOf(lineIds);
            validateNonNegativeFinite("startS", startS);
            validateNonNegativeFinite("endS", endS);
            validateNonNegativeFinite("stopMarkerS", stopMarkerS);
            Objects.requireNonNull(facing, "facing");
            doorSide = doorSide == null ? DoorSide.NONE : doorSide;
        }

        private static void validateNonNegativeFinite(String name, double value) {
            if (!Double.isFinite(value) || value < 0.0) {
                throw new IllegalArgumentException(name + " must be finite and non-negative: " + value);
            }
        }
    }

    record LineMetadata(
            String lineId,
            String displayName,
            int colorArgb,
            List<String> orderedStationIds,
            boolean loop) {
        public LineMetadata {
            Objects.requireNonNull(lineId, "lineId");
            displayName = displayName == null ? "" : displayName;
            orderedStationIds = orderedStationIds == null ? List.of() : List.copyOf(orderedStationIds);
        }
    }

    void updateStations(Collection<StationAnchor> stations);

    void removeStations(Collection<String> stationIds);

    Collection<StationAnchor> allStations();

    List<StationAnchor> stationsOnEdge(long edgeId);

    void updateLines(Collection<LineMetadata> lines);

    void removeLines(Collection<String> lineIds);

    Collection<LineMetadata> allLines();
}
