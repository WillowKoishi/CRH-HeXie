package willow.train.hexie.track.spi;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable capability advertisement for a connected railway backend (SPI #6).
 * Missing capabilities trigger automatic graceful degradation in {@code :core}.
 */
public final class BackendCapabilities {

    public enum BackendCapability {
        CANT_SUPERELEVATION,
        OVERHEAD_WIRE,
        PORTAL_LINKS,
        ASYNC_REGION_LOADING,
        TURNOUT_STATE,
        TURNOUT_CONTROL,
        SIGNALS,
        MOVEMENT_AUTHORITY,
        POINT_EVENTS,
        OCCUPANCY_FEEDBACK,
        ROUTE_RESERVATION,
        STATIONS_AND_LINES,
        BACKEND_AUTOMATION,
        SCHEDULE_EDITING,
        ROUTE_PREVIEW,
        STATION_ASSEMBLY
    }

    public static final BackendCapabilities NONE =
            new BackendCapabilities(EnumSet.noneOf(BackendCapability.class));

    private final EnumSet<BackendCapability> capabilities;
    private final Set<BackendCapability> unmodifiableView;

    private BackendCapabilities(EnumSet<BackendCapability> capabilities) {
        this.capabilities = capabilities;
        this.unmodifiableView = Collections.unmodifiableSet(capabilities);
    }

    public static BackendCapabilities of(BackendCapability... capabilities) {
        if (capabilities == null || capabilities.length == 0) {
            return NONE;
        }
        EnumSet<BackendCapability> set = EnumSet.noneOf(BackendCapability.class);
        for (BackendCapability capability : capabilities) {
            set.add(Objects.requireNonNull(capability, "capability"));
        }
        return new BackendCapabilities(set);
    }

    public static BackendCapabilities of(Collection<BackendCapability> capabilities) {
        if (capabilities == null || capabilities.isEmpty()) {
            return NONE;
        }
        EnumSet<BackendCapability> set = EnumSet.noneOf(BackendCapability.class);
        for (BackendCapability capability : capabilities) {
            set.add(Objects.requireNonNull(capability, "capability"));
        }
        return new BackendCapabilities(set);
    }

    public boolean supports(BackendCapability capability) {
        return capability != null && capabilities.contains(capability);
    }

    public boolean isEmpty() {
        return capabilities.isEmpty();
    }

    public Set<BackendCapability> asSet() {
        return unmodifiableView;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BackendCapabilities other)) return false;
        return capabilities.equals(other.capabilities);
    }

    @Override
    public int hashCode() {
        return capabilities.hashCode();
    }

    @Override
    public String toString() {
        return "BackendCapabilities" + capabilities;
    }
}
