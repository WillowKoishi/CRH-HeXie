package willow.train.hexie.track.spi;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.track.engine.DirectedEdge;

/**
 * Outbound SPI (#4): HeXie reports train track occupancy, route reservations, and lightweight
 * train summaries back to external railway backends (e.g., Create ShadowTrain, MTR block occupancy).
 */
public interface OccupancyReporter {

    record EdgeSpan(long edgeId, double startS, double endS) {
        public EdgeSpan {
            if (!Double.isFinite(startS) || startS < 0.0) {
                throw new IllegalArgumentException("startS must be finite and non-negative: " + startS);
            }
            if (!Double.isFinite(endS) || endS < 0.0) {
                throw new IllegalArgumentException("endS must be finite and non-negative: " + endS);
            }
        }
    }

    record TrainSummary(
            UUID trainId,
            String displayName,
            int carriageCount,
            String dockedStationId,
            double speedMps,
            boolean derailed) {
        public TrainSummary {
            Objects.requireNonNull(trainId, "trainId");
            displayName = displayName == null ? "" : displayName;
            if (carriageCount < 0) {
                throw new IllegalArgumentException("carriageCount must be non-negative: " + carriageCount);
            }
            dockedStationId = dockedStationId == null ? "" : dockedStationId;
            if (!Double.isFinite(speedMps)) {
                throw new IllegalArgumentException("speedMps must be finite: " + speedMps);
            }
        }
    }

    void reportOccupancy(TrainSummary train, List<EdgeSpan> occupiedSpans);

    void reportTrainRemoved(UUID trainId);

    default boolean reserveRoute(UUID trainId, List<DirectedEdge> edges) {
        return true;
    }

    default void releaseReservation(UUID trainId) {}
}
