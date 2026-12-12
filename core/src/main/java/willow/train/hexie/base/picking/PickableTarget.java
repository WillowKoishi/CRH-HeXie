package willow.train.hexie.base.picking;

import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * API-3: Domain extension contract for Z0's unified ray-picking hub.
 * Every interactive subsystem (static worlds, running carriages, driving consoles, panel attachment regions,
 * couplers/doors/seats, custom gizmos, floppy/magneto-optical-disc track and carriage selection) participates through
 * this interface instead of implementing ad-hoc raycasts.
 */
public interface PickableTarget {
    enum Category {
        WORLD_OCCLUDER,
        CARRIAGE_OCCLUDER,
        CONTROL_SURFACE,
        PANEL_ATTACHMENT,
        CARBODY_OPENING,
        COUPLER_OR_BOGEY,
        CUSTOM_GIZMO,
        CARRIAGE_BODY,
        TRACK_PLACEMENT
    }

    record Query(Vec eye, Vec unitDirection, double reach, int categoryMask, String dimensionId) {
        public Query(Vec eye, Vec unitDirection, double reach, int categoryMask) {
            this(eye, unitDirection, reach, categoryMask, "");
        }

        public Query {
            double len = unitDirection.length();
            if (!(len > 0) || !Double.isFinite(len) || Math.abs(len - 1.0) > 1e-6) {
                throw new IllegalArgumentException("Direction must be normalized");
            }
            if (!(reach >= 0) || !Double.isFinite(reach)) {
                throw new IllegalArgumentException("Reach must be finite and non-negative");
            }
            dimensionId = dimensionId == null ? "" : dimensionId;
        }

        public boolean includes(Category category) {
            return (categoryMask & (1 << category.ordinal())) != 0;
        }

        public static int allCategoriesMask() {
            return ~0;
        }

        public static int maskOf(Category... categories) {
            int m = 0;
            for (Category c : categories) m |= (1 << c.ordinal());
            return m;
        }
    }

    /** Distance is measured in world blocks along the normalized ray. */
    record Hit(Category category, UUID targetId, String partId, double distance, Vec worldPoint,
               boolean occludes, Object payload) {}

    Category category();

    /** Return the nearest hit strictly within [0, maxDistance] (inclusive at boundary), or empty. */
    Optional<Hit> raycast(Query query, double maxDistance);
}
