package willow.train.hexie.compat.mtr.track;

import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.spi.TurnoutBackend;

/** MTR selects a path by rail angle, without a persistent switch position. */
public record MtrTurnoutBackend(String dimension) implements TurnoutBackend {
    @Override
    public boolean isConnected(long nodeId, DirectedEdge incoming, DirectedEdge outgoing) {
        if (!MtrTrackGraphBridge.isMtrNode(nodeId)) {
            return TurnoutBackend.super.isConnected(nodeId, incoming, outgoing);
        }
        var in = MtrTrackGraphBridge.rail(dimension, incoming.edgeId());
        var out = MtrTrackGraphBridge.rail(dimension, outgoing.edgeId());
        if (in == null || out == null) return false;
        // SidingPathFinder tests the next rail's turnback flag at this end.
        var arrival = incoming.direction() == Direction.FORWARD ? in.angle2() : in.angle1();
        var departure = outgoing.direction() == Direction.FORWARD ? out.angle1() : out.angle2();
        return out.canTurnBack() || arrival.getOpposite() == departure;
    }

    @Override
    public boolean isTurnAllowed(long nodeId, DirectedEdge incoming, DirectedEdge outgoing) {
        return isConnected(nodeId, incoming, outgoing);
    }

    @Override public Optional<TurnoutState> queryTurnout(long nodeId) { return Optional.empty(); }

    @Override
    public boolean requestSwitch(long nodeId, DirectedEdge incoming, DirectedEdge outgoing, UUID trainId) {
        return false;
    }
}
