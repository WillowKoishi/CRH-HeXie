package willow.train.hexie.compat.create.motion;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import willow.train.hexie.bridge.compat.CreateCarriageBridge.SnapshotBogeyAnimationFrameView;
import willow.train.hexie.core.api.vehicle.HuntingFrame;

/** Applies the normalized suspension sample to presentation only, including inverse body motion for rail-centred bogeys. */
final class SnapshotHuntingAnimation {
    private final SnapshotCarriageEntity entity;
    SnapshotHuntingAnimation(SnapshotCarriageEntity entity) { this.entity = entity; }

    private HuntingFrame frame(float partial) {
        if (entity.level().isClientSide && entity.playback.poseInterpolation.initialized()) return entity.playback.huntingAt(partial);
        var owner = entity.motion();
        return owner == null ? HuntingFrame.NONE : owner.runtime().huntingFrame(entity.getUUID()).sample();
    }

    Quaternionf rotation(float partial) {
        var body = frame(partial).body();
        return new Quaternionf(entity.bodyRotation(partial)).rotateY((float) -entity.sourceYaw())
                .rotateY((float) body.yaw()).rotateX((float) body.pitch()).rotateZ((float) body.roll()).rotateY((float) entity.sourceYaw());
    }

    Vec3 position(float partial) {
        var offset = frame(partial).body().offset();
        var shift = new Quaternionf(entity.bodyRotation(partial)).rotateY((float) -entity.sourceYaw())
                .transform(new Vector3f((float) offset.x(), (float) offset.y(), (float) offset.z()));
        return entity.renderPosition(partial).add(shift.x, shift.y, shift.z);
    }

    SnapshotBogeyAnimationFrameView bogey(int index, float partial) {
        var base = entity.bogeyAnimation.frame(index, partial);
        var frame = frame(partial);
        return relativeBogey(base, frame, index, entity.sourceYaw());
    }

    static SnapshotBogeyAnimationFrameView relativeBogey(SnapshotBogeyAnimationFrameView base, HuntingFrame frame, int index, double sourceYaw) {
        var wave = frame.bogey(index);
        var body = frame.body();
        var offset = new Quaternionf().rotationY((float) -sourceYaw).transform(new Vector3f(
                (float) body.offset().x(), (float) body.offset().y(), (float) body.offset().z()));
        var inverse = new Quaternionf().rotationY((float) -sourceYaw)
                .rotateY((float) body.yaw()).rotateX((float) body.pitch()).rotateZ((float) body.roll()).rotateY((float) sourceYaw).conjugate();
        var lateral = base.rotation().rotateY(-base.modelYaw()).transform(new Vector3f((float) wave.lateral(), 0, 0));
        var position = inverse.transform(new Vector3f(base.x() - .5f, base.y() - .5f, base.z() - .5f)
                .add(lateral).sub(offset));
        var rotation = inverse.mul(base.rotation()).rotateY((float) wave.yaw());
        return new SnapshotBogeyAnimation.Frame(base.position(), position.x + .5f, position.y + .5f, position.z + .5f,
                rotation.x, rotation.y, rotation.z, rotation.w, base.wheelAngle(), base.speed(), base.modelYaw());
    }
}
