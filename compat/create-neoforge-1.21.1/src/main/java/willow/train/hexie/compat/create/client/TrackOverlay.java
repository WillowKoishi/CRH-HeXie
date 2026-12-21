package willow.train.hexie.compat.create.client;

import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackMaterial;
import com.simibubi.create.content.trains.track.TrackTargetingBehaviour.RenderedTrackOverlayType;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import dev.engine_room.flywheel.lib.transform.Affine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.AxisDirection;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import willow.train.hexie.compat.create.track.TrackRailSurface;

/** Align Create's client markers to the railhead without moving track graph coordinates. */
public final class TrackOverlay {
    // Top faces of Create's block/track_overlay/station and assembling partials, respectively.
    public static final double MARKER_TOP = 3.0 / 16.0;
    public static final double ASSEMBLY_TOP = 2.24375 / 16.0;

    private TrackOverlay() {}

    public static double lift(TrackMaterial material, double modelTop) {
        return TrackRailSurface.surfaceHeight(material) - modelTop;
    }

    public static Vec3 rotatedOffset(Vec3 normal, double height) {
        // Flexible rails rotate around a pivot two pixels above the track block base.
        return normal.scale(height - 2.0 / 16.0).add(0, 2.0 / 16.0, 0);
    }

    static TrackRailSurface.Section section(BezierConnection curve, int segment) {
        if (curve == null || !CurveRailModel.applies(curve)) return null;
        // Create indexes the first of two half-block spans. Their shared section is the marker center.
        var surface = CurveRailModel.surface(curve);
        return segment >= 0 && segment < surface.count() - 1 ? surface.section(segment + 1) : null;
    }

    public static PartialModel curve(Affine<?> transform, BlockPos pos, BezierConnection curve, int segment,
                                     AxisDirection direction, RenderedTrackOverlayType type) {
        var section = section(curve, segment);
        if (section == null) return null;
        Vec3 center = section.center().subtract(Vec3.atLowerCornerOf(pos));
        return marker(transform, center, section.side().cross(section.heightAxis()), section.heightAxis(), direction, type);
    }

    /** Rotate a smoothed straight around the same low end and quarter-block pivot as Create's TrackModel. */
    public static void tilt(Affine<?> transform, Vec3 axis, double degrees) {
        float yaw = (float) Math.atan2(axis.x, axis.z);
        float halfSpan = (float) Math.copySign(axis.length() / 2, degrees);
        transform.translate(0.5, 0.25, 0.5).rotateY(yaw).translateZ(-halfSpan)
                .rotateXDegrees((float) -degrees).translateZ(halfSpan).rotateY(-yaw)
                .translate(-0.5, -0.25, -0.5);
    }

    static Quaternionf rotation(Vec3 forward, Vec3 up) {
        // JOML's lookAlong maps the viewing direction to -Z. The indicator points along local +Z.
        return new Quaternionf().lookAlong(forward.scale(-1).toVector3f(), up.toVector3f()).conjugate();
    }

    public static PartialModel marker(Affine<?> transform, Vec3 center, Vec3 forward, Vec3 up,
                                      AxisDirection direction, RenderedTrackOverlayType type) {
        transform.translate(center).rotate(rotation(forward.scale(direction.getStep()), up))
                .translate(-0.5, -MARKER_TOP, -0.5);
        return switch (type) {
            case STATION -> AllPartialModels.TRACK_STATION_OVERLAY;
            case SIGNAL -> AllPartialModels.TRACK_SIGNAL_OVERLAY;
            case DUAL_SIGNAL -> AllPartialModels.TRACK_SIGNAL_DUAL_OVERLAY;
            case OBSERVER -> AllPartialModels.TRACK_OBSERVER_OVERLAY;
        };
    }
}
