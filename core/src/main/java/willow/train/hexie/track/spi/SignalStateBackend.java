package willow.train.hexie.track.spi;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Signal state and point-event backend SPI (#3).
 * Pairs with {@code SignalPathIndex.Window} for incremental per-train signal subscriptions.
 */
public interface SignalStateBackend {
    void updateSubscriptions(UUID trainId, Set<Long> subscribeSignalIds, Set<Long> unsubscribeSignalIds);

    Optional<SignalState> currentSignalState(long signalId);

    List<TrackPointEvent> pointEventsOnEdge(long edgeId);
}
