package willow.train.hexie.compat.create.motion;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import willow.train.hexie.core.api.vehicle.HuntingFrame;
import willow.train.hexie.core.api.vehicle.Point3;

class SnapshotHuntingAnimationTest {
    @Test void modelAxisMetadataKeepsTheExistingEightValuePoseFormat() {
        var rotation = new Quaternionf().rotationY(1);
        var value = new SnapshotBogeyAnimation.Frame(BlockPos.ZERO, .5f, .5f, .5f,
                rotation.x, rotation.y, rotation.z, rotation.w, 30, .5f, (float) Math.PI / 2);
        var animation = new SnapshotBogeyAnimation(); animation.setFrames(List.of(value));
        var encoded = animation.write();
        assertEquals(8, encoded.getList("Supports", 10).getCompound(0).getIntArray("Pose").length);
        assertEquals(value, SnapshotBogeyAnimation.decode(encoded).getFirst());
        encoded.getList("Supports", 10).getCompound(0).remove("ModelYaw");
        assertEquals(0, SnapshotBogeyAnimation.decode(encoded).getFirst().modelYaw());
    }

    @Test void cancelsBodySwayForBogeysInEveryCapturedAxis() {
        for (float sourceYaw : new float[]{0, (float) Math.PI / 2, (float) Math.PI, (float) -Math.PI / 2}) {
            var railRotation = new Quaternionf().rotationY(.4f).rotateX(.08f).rotateZ(.03f);
            float modelYaw = sourceYaw + (float) Math.PI / 2;
            var model = new Quaternionf(railRotation).rotateY(modelYaw);
            var base = new SnapshotBogeyAnimation.Frame(BlockPos.ZERO, 3.5f, 1.5f, 8.5f,
                    model.x, model.y, model.z, model.w, 123, 1, modelYaw);
            var pose = new HuntingFrame.Pose(new Point3(.08, .002, .04), .002, -.005, .017);
            var sample = new HuntingFrame(pose, List.of(new HuntingFrame.Bogey(.007, .004, 0, 0, 0, 0)), 30, 1);
            var result = SnapshotHuntingAnimation.relativeBogey(base, sample, 0, sourceYaw);
            var bodyRotation = new Quaternionf().rotationY(-sourceYaw).rotateY((float) pose.yaw()).rotateX((float) pose.pitch()).rotateZ((float) pose.roll()).rotateY(sourceYaw);
            var shift = new Quaternionf().rotationY(-sourceYaw).transform(new Vector3f(.08f, .002f, .04f));
            var restored = bodyRotation.transform(new Vector3f(result.x() - .5f, result.y() - .5f, result.z() - .5f)).add(shift);
            var expected = railRotation.transform(new Vector3f(.007f, 0, 0)).add(3, 1, 8);
            assertEquals(expected.x, restored.x, 2e-6); assertEquals(expected.y, restored.y, 2e-6); assertEquals(expected.z, restored.z, 2e-6);
            var restoredRotation = bodyRotation.mul(result.rotation());
            var expectedRotation = new Quaternionf(model).rotateY(.004f);
            assertEquals(1, Math.abs(restoredRotation.dot(expectedRotation)), 1e-6);
            assertEquals(123, result.wheelAngle());
        }
    }
}
