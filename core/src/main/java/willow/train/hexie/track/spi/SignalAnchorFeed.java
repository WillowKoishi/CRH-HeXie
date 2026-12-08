package willow.train.hexie.track.spi;

import java.util.Collection;
import willow.train.hexie.track.engine.SignalAnchor;

/**
 * Inbound SPI (API-2) for external signal backends to publish raw (pre-transcoded) signal anchors on graph edges.
 */
public interface SignalAnchorFeed {
    void updateSignalAnchors(Collection<SignalAnchor> anchors);

    void removeSignalAnchors(Collection<Long> signalIds);

    Collection<SignalAnchor> allSignalAnchors();
}
