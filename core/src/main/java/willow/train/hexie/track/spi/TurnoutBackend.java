package willow.train.hexie.track.spi;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.track.engine.DirectedEdge;

/**
 * Bidirectional turnout / crossover backend SPI (#2).
 */
public interface TurnoutBackend {

    enum TurnoutLockState {
        FREE,
        LOCKED_BY_ROUTE,
        MOVING,
        OCCUPIED
    }

    record TurnoutState(
            long nodeId,
            Map<DirectedEdge, DirectedEdge> activeBranchByIncoming,
            TurnoutLockState lockState) {
        public TurnoutState {
            activeBranchByIncoming = activeBranchByIncoming == null
                    ? Map.of()
                    : Map.copyOf(activeBranchByIncoming);
            Objects.requireNonNull(lockState, "lockState");
        }
    }

    Optional<TurnoutState> queryTurnout(long nodeId);

    boolean isTurnAllowed(long nodeId, DirectedEdge incoming, DirectedEdge outgoing);

    boolean requestSwitch(long nodeId, DirectedEdge incoming, DirectedEdge desiredOutgoing, UUID trainId);
}
