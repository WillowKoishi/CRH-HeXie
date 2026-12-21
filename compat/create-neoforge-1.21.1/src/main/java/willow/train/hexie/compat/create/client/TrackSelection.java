package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import dev.engine_room.flywheel.lib.transform.TransformStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.blocks.StandardTrackBlock;
import willow.train.hexie.compat.create.track.TrackRailSurface.Section;

/** Places Create's selection box with its upper face on the rendered rails. */
public final class TrackSelection {
    private static final double BOX_HEIGHT = 4.0 / 16;

    private TrackSelection() {}

    public static void block(PoseStack pose, BlockGetter world, BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof StandardTrackBlock track)) return;
        Vec3 axis = state.getValue(TrackBlock.SHAPE).getAxes().getFirst();
        boolean slope = axis.y != 0;
        if (!slope && state.getValue(TrackBlock.HAS_BE)
                && world.getBlockEntity(pos) instanceof TrackBlockEntity be && be.isTilted()) {
            TrackOverlay.tilt(TransformStack.of(pose), axis, be.tilt.smoothingAngle.orElseThrow());
        }
        // walkShapes rotates the slope box after a (-3/16, +1/16) YZ shift.
        // Its top plane then crosses the low end at (4 - 3 + 1) / (16 * sqrt(2)).
        double top = slope ? Math.sqrt(2.0) / 16 : BOX_HEIGHT;
        pose.translate(0, TrackOverlay.lift(track.getMaterial(), top), 0);
    }

    public static Vec3 rayOrigin(Vec3 original, BezierConnection curve, int segment, Vec3 origin) {
        var frame = TrackOverlay.section(curve, segment);
        if (frame == null) return original;
        // The picking AABB is centered on the origin. The rendered shape starts at its lower corner.
        return local(frame, origin.subtract(frame.center())).add(0, BOX_HEIGHT / 2, 0);
    }

    public static Vec3 rayDirection(Vec3 original, BezierConnection curve, int segment, Vec3 origin, Vec3 target) {
        var frame = TrackOverlay.section(curve, segment);
        return frame == null ? original : local(frame, target.subtract(origin));
    }

    private static Vec3 local(Section frame, Vec3 delta) {
        Vec3 side = frame.side(), up = frame.heightAxis();
        return new Vec3(delta.dot(side), delta.dot(up), delta.dot(side.cross(up)));
    }

    public static void curve(PoseStack pose, Vec3 camera, BezierConnection curve, int segment, boolean alongX) {
        var frame = TrackOverlay.section(curve, segment);
        if (frame == null) return;
        Vec3 side = frame.side(), up = frame.heightAxis(), forward = side.cross(up);
        Vec3 origin = frame.center().subtract(camera);
        // Replace only the selection's pushed transform. Keep the caller's camera pose,
        // outline colour, tool hints and original pop. RailX's middle box runs along X.
        pose.popPose();
        pose.pushPose();
        pose.translate(origin.x, origin.y, origin.z);
        pose.mulPose(TrackOverlay.rotation(forward, up));
        if (alongX) pose.mulPose(Axis.YP.rotationDegrees(90));
        pose.translate(-0.5, -BOX_HEIGHT, -0.5);
    }
}
