package willow.train.hexie.track.engine;

public record SignalAnchor(long signalId, Id systemId, long edgeId, double sM, Direction facing) {}
