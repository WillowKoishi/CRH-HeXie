package willow.train.hexie.track.spi;

import java.util.Objects;
import willow.train.hexie.track.engine.Id;

/** Cross-dimension portal link between two track graph nodes (SPI #1). */
public record PortalLink(
        long portalId,
        Id fromDim,
        long fromNode,
        Id toDim,
        long toNode,
        boolean bidirectional) {

    public PortalLink {
        Objects.requireNonNull(fromDim, "fromDim");
        Objects.requireNonNull(toDim, "toDim");
    }
}
