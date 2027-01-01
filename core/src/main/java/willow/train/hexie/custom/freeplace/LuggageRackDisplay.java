package willow.train.hexie.custom.freeplace;

import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.luggage.SuitcaseRackPose;
import willow.train.hexie.luggage.SuitcaseStyle;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;

/**
 * Item display descriptor for a luggage rack slot.
 *
 * <p>Standard items compile into a {@link ProceduralMeshSpec} and fit via {@link Fit}; suitcases
 * bypass the 0.359m cube cap and emit their HeXieRenderEngine {@code modelPath} directly in a
 * flat-lying {@link SuitcaseRackPose} tailored to the shelf's {@link RackProfile}.</p>
 */
public record LuggageRackDisplay(
        ProceduralMeshSpec mesh,
        Fit fit,
        String modelPath,
        SuitcaseStyle suitcaseStyle,
        SuitcaseRackPose suitcasePose
) {
    private static final Quat LEAN = Quat.rotationX(Math.toRadians(55));

    /** Backward-compatible 2-arg constructor for procedural item meshes. */
    public LuggageRackDisplay(ProceduralMeshSpec mesh, Fit fit) {
        this(mesh, fit, null, null, null);
    }

    public record Fit(Quat rotation, Vec foot, double extent) {
        public RenderPose pose(LuggageRack.Slot slot, boolean left) {
            double scale = slot.size() / Math.max(1, extent);
            Quat slope = Quat.rotationX(slot.tilt());
            Vec at = new Vec(LuggageRack.centerX(left), slot.y(), slot.z());
            return RenderPose.scaled(at.subtract(slope.rotate(foot.scale(scale))),
                    slope.mul(rotation), new Vec(scale, scale, scale));
        }
    }

    public static final Fit CUBE = new Fit(Quat.IDENTITY, new Vec(0, -.5, 0), 1);
    public static final Fit SPRITE = new Fit(LEAN, new Vec(0, -LEAN.rotate(new Vec(0, .5, -.03125)).y(), 0), 1);

    public static LuggageRackDisplay of(ProceduralMeshSpec mesh, boolean flat) {
        var bounds = new Bounds(flat ? LEAN : Quat.IDENTITY);
        for (var tri : mesh.triangles()) {
            bounds.add(tri.ax(), tri.ay(), tri.az());
            bounds.add(tri.bx(), tri.by(), tri.bz());
            bounds.add(tri.cx(), tri.cy(), tri.cz());
        }
        return new LuggageRackDisplay(mesh, bounds.fit());
    }

    /** Creates a native HeXieRenderEngine model display for a flat-lying suitcase on a luggage rack. */
    public static LuggageRackDisplay forSuitcase(SuitcaseStyle style, SuitcaseRackPose pose) {
        return new LuggageRackDisplay(null, CUBE, style.rackFlatModelPath(), style, pose != null ? pose : SuitcaseRackPose.DEFAULT);
    }

    public boolean isSuitcaseModel() {
        return modelPath != null && suitcaseStyle != null && suitcasePose != null;
    }

    public RenderPose resolvePose(RackProfile profile, LuggageRack.Slot slot, boolean left) {
        if (isSuitcaseModel()) {
            return suitcasePose.toRackPose(suitcaseStyle, profile != null ? profile : RackProfile.STANDARD, left);
        }
        return fit.pose(slot, left);
    }

    private static final class Bounds {
        private final Quat rotation;
        private double x0 = Double.POSITIVE_INFINITY, y0 = x0, z0 = x0;
        private double x1 = -x0, y1 = -x0, z1 = -x0;

        Bounds(Quat rotation) { this.rotation = rotation; }

        void add(double x, double y, double z) {
            Vec p = rotation.rotate(new Vec(x, y, z));
            x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x());
            y0 = Math.min(y0, p.y()); y1 = Math.max(y1, p.y());
            z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
        }

        Fit fit() {
            double extent = Math.max(x1 - x0, Math.max(y1 - y0, z1 - z0));
            if (!(extent > 0) || !Double.isFinite(extent)) throw new IllegalArgumentException("Invalid display mesh");
            return new Fit(rotation, new Vec((x0 + x1) / 2, y0, (z0 + z1) / 2), extent);
        }
    }
}
