package willow.train.hexie.running.bogey;

import java.util.Objects;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.BogeyParameters;
import willow.train.hexie.consist.model.MountType;

/** Immutable operating model of a registered bogey, free of Minecraft/Create types. */
public record BogeyModel(BlockId id, BogeyGeometry geometry, BogeyParameters operating,
                         Point3 pivot, MountType type, double lateralLimit, double blockCenterHeight) {
    public BogeyModel(BlockId id, BogeyGeometry geometry, BogeyParameters operating) {
        this(id, geometry, operating, new Point3(0, 0, 0));
    }

    public BogeyModel(BlockId id, BogeyGeometry geometry, BogeyParameters operating, Point3 pivot) {
        this(id, geometry, operating, pivot, MountType.BOLSTERED, 0);
    }

    public BogeyModel(BlockId id, BogeyGeometry geometry, BogeyParameters operating,
                      Point3 pivot, MountType type, double lateralLimit) {
        this(id, geometry, operating, pivot, type, lateralLimit, 0);
    }

    public BogeyModel {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(operating, "operating");
        Objects.requireNonNull(pivot, "pivot");
        Objects.requireNonNull(type, "type");
        if (!Double.isFinite(lateralLimit) || lateralLimit < 0) {
            throw new IllegalArgumentException("Lateral limit must be finite and non-negative");
        }
        if (!Double.isFinite(blockCenterHeight)) {
            throw new IllegalArgumentException("Block centre height must be finite");
        }
        if (Math.abs(geometry.wheelRadius() - operating.wheelRadiusM()) > 1e-9) {
            throw new IllegalArgumentException("Geometry and operating wheel radii disagree");
        }
    }
}
