package willow.train.hexie.track.spi;

import willow.train.hexie.track.engine.RegionKey;

/**
 * Asynchronous region page loader SPI (#1): invoked when a logical train or route search encounters
 * a {@code NOT_FETCHED} region so the backend can supply geometry/topology from its own storage
 * without triggering Minecraft chunk loading.
 */
@FunctionalInterface
public interface RegionPageLoader {
    RegionPageLoader NOOP = region -> {};

    void requestRegionPage(RegionKey region);
}
