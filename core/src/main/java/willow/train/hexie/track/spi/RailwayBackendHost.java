package willow.train.hexie.track.spi;

import java.util.Objects;
import java.util.Optional;
import java.util.function.LongFunction;
import willow.train.hexie.track.engine.RegionKey;

/**
 * Immutable host container aggregating a railway backend's declared {@link BackendCapabilities}
 * and optional SPI implementations. Defaults to {@link #MINIMAL} for graceful degradation when
 * running without an external full-featured railway backend.
 */
public final class RailwayBackendHost {

    public static final RailwayBackendHost MINIMAL = builder().build();

    private final BackendCapabilities capabilities;
    private final LongFunction<RailwayBackendHost> edgeOwner;
    private final RegionPageLoader regionPageLoader;
    private final TurnoutBackend turnoutBackend;
    private final SignalStateBackend signalStateBackend;
    private final OccupancyReporter occupancyReporter;
    private final StationDirectoryFeed stationDirectoryFeed;
    private final AutomationBackend automationBackend;
    private final ExternalStationAssemblyPort stationAssemblyPort;

    private RailwayBackendHost(Builder builder) {
        this.capabilities = builder.capabilities == null ? BackendCapabilities.NONE : builder.capabilities;
        this.edgeOwner = builder.edgeOwner;
        this.regionPageLoader = builder.regionPageLoader;
        this.turnoutBackend = builder.turnoutBackend;
        this.signalStateBackend = builder.signalStateBackend;
        this.occupancyReporter = builder.occupancyReporter;
        this.stationDirectoryFeed = builder.stationDirectoryFeed;
        this.automationBackend = builder.automationBackend;
        this.stationAssemblyPort = builder.stationAssemblyPort;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Scoped services for one rail. A dimension-wide capabilities union is not a per-edge guarantee. */
    public RailwayBackendHost forEdge(long edgeId) {
        return edgeOwner == null ? this : edgeOwner.apply(edgeId);
    }

    public BackendCapabilities capabilities() {
        return capabilities;
    }

    public boolean supports(BackendCapabilities.BackendCapability capability) {
        return capabilities.supports(capability);
    }

    public Optional<RegionPageLoader> regionPageLoader() {
        return Optional.ofNullable(regionPageLoader);
    }

    public Optional<TurnoutBackend> turnoutBackend() {
        return Optional.ofNullable(turnoutBackend);
    }

    public Optional<SignalStateBackend> signalStateBackend() {
        return Optional.ofNullable(signalStateBackend);
    }

    public Optional<OccupancyReporter> occupancyReporter() {
        return Optional.ofNullable(occupancyReporter);
    }

    public Optional<StationDirectoryFeed> stationDirectoryFeed() {
        return Optional.ofNullable(stationDirectoryFeed);
    }

    public Optional<AutomationBackend> automationBackend() {
        return Optional.ofNullable(automationBackend);
    }

    public Optional<ExternalStationAssemblyPort> stationAssemblyPort() {
        return Optional.ofNullable(stationAssemblyPort);
    }

    /** Convenience graceful-degradation helper for requesting an unfetched region page. */
    public void requestRegionPage(RegionKey region) {
        if (region != null && regionPageLoader != null) {
            regionPageLoader.requestRegionPage(region);
        }
    }

    public static final class Builder {
        private BackendCapabilities capabilities = BackendCapabilities.NONE;
        private LongFunction<RailwayBackendHost> edgeOwner;
        private RegionPageLoader regionPageLoader;
        private TurnoutBackend turnoutBackend;
        private SignalStateBackend signalStateBackend;
        private OccupancyReporter occupancyReporter;
        private StationDirectoryFeed stationDirectoryFeed;
        private AutomationBackend automationBackend;
        private ExternalStationAssemblyPort stationAssemblyPort;

        private Builder() {}

        Builder edgeOwner(LongFunction<RailwayBackendHost> edgeOwner) {
            this.edgeOwner = edgeOwner;
            return this;
        }

        public Builder capabilities(BackendCapabilities capabilities) {
            this.capabilities = Objects.requireNonNull(capabilities, "capabilities");
            return this;
        }

        public Builder capabilities(BackendCapabilities.BackendCapability... capabilities) {
            this.capabilities = BackendCapabilities.of(capabilities);
            return this;
        }

        public Builder regionPageLoader(RegionPageLoader regionPageLoader) {
            this.regionPageLoader = regionPageLoader;
            return this;
        }

        public Builder turnoutBackend(TurnoutBackend turnoutBackend) {
            this.turnoutBackend = turnoutBackend;
            return this;
        }

        public Builder signalStateBackend(SignalStateBackend signalStateBackend) {
            this.signalStateBackend = signalStateBackend;
            return this;
        }

        public Builder occupancyReporter(OccupancyReporter occupancyReporter) {
            this.occupancyReporter = occupancyReporter;
            return this;
        }

        public Builder stationDirectoryFeed(StationDirectoryFeed stationDirectoryFeed) {
            this.stationDirectoryFeed = stationDirectoryFeed;
            return this;
        }

        public Builder automationBackend(AutomationBackend automationBackend) {
            this.automationBackend = automationBackend;
            return this;
        }

        public Builder stationAssemblyPort(ExternalStationAssemblyPort stationAssemblyPort) {
            this.stationAssemblyPort = stationAssemblyPort;
            return this;
        }

        public RailwayBackendHost build() {
            return new RailwayBackendHost(this);
        }
    }
}
