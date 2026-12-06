package willow.train.hexie.ui.events.sync;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class CarriagePlayerRenderPoseTest {
    private static final float EPSILON = 2e-5f;

    @Test void carriageHeadingDoesNotTurnThePlayerTwice() {
        for (float heading : new float[]{0, .002f, .6f, (float) Math.PI / 2, (float) Math.PI, -2.9f}) {
            var presentation = new Quaternionf().rotationY(heading);
            var rotation = CarriagePlayerRenderPose.modelRotation(presentation);
            for (float look : new float[]{-.8f, 0, 1.7f}) {
                var playerForward = new Quaternionf().rotationY(heading + look).transform(new Vector3f(0, 0, 1));
                assertVector(playerForward, rotation.transform(new Vector3f(playerForward)));
            }
        }
    }

    @Test void fullCarriageTiltIsInheritedInEveryCapturedAxis() {
        for (float sourceYaw : new float[]{0, (float) Math.PI / 2, (float) Math.PI, (float) -Math.PI / 2}) {
            var presentation = new Quaternionf().rotationY(.4f).rotateX(.08f).rotateZ(.03f)
                    .rotateY(-sourceYaw).rotateY(.002f).rotateX(-.006f).rotateZ(.017f).rotateY(sourceYaw);
            var original = new Quaternionf(presentation);
            var rotation = CarriagePlayerRenderPose.modelRotation(presentation);
            assertVector(presentation.transform(new Vector3f(0, 1, 0)), rotation.transform(new Vector3f(0, 1, 0)));
            assertEquals(original, presentation, "Rendering must not mutate the shared carriage rotation");
        }
    }

    @Test void relativeWalkingAndHeadDirectionsRemainFree() {
        var presentation = new Quaternionf().rotationY(1.2f).rotateX(-.12f).rotateZ(.25f);
        var forward = presentation.transform(new Vector3f(0, 0, 1));
        float heading = (float) Math.atan2(forward.x, forward.z);
        var rotation = CarriagePlayerRenderPose.modelRotation(presentation);
        for (float bodyYaw : new float[]{-.8f, .2f, 2.5f}) {
            for (float headYaw : new float[]{-.7f, 0, .9f}) {
                var localLook = new Quaternionf().rotationY(bodyYaw + headYaw).rotateX(-.3f)
                        .transform(new Vector3f(0, 0, 1));
                var worldLook = new Quaternionf().rotationY(heading).transform(new Vector3f(localLook));
                assertVector(presentation.transform(new Vector3f(localLook)), rotation.transform(worldLook));
            }
        }
    }

    @Test void standingSeatedAndCrouchedModelsKeepTheirAttachmentPointAtAnyScale() {
        var presentation = new Quaternionf().rotationY(.7f).rotateX(-.08f).rotateZ(.17f);
        var rotation = CarriagePlayerRenderPose.modelRotation(presentation);
        for (float scale : new float[]{.5f, 1, 2}) {
            for (double height : new double[]{1.25, 2.4}) {
                for (Vec3 rendererOffset : new Vec3[]{Vec3.ZERO, new Vec3(0, -.125 * scale, 0)}) {
                    var oldFeet = new Vec3(10, height, -20);
                    var newFeet = oldFeet.add(.08, .01, -.04);
                    var stack = new PoseStack();
                    stack.translate(oldFeet.x + rendererOffset.x, oldFeet.y + rendererOffset.y,
                            oldFeet.z + rendererOffset.z);
                    CarriagePlayerRenderPose.withPosition(stack, newFeet.subtract(oldFeet), () -> {
                        stack.pushPose();
                        stack.scale(scale, scale, scale);
                        CarriagePlayerRenderPose.rotateModel(stack, presentation, rendererOffset, scale);
                        var expectedFeet = new Vector3f((float) newFeet.x, (float) newFeet.y, (float) newFeet.z)
                                .add(rotation.transform(new Vector3f((float) rendererOffset.x, (float) rendererOffset.y,
                                        (float) rendererOffset.z)));
                        assertVector(expectedFeet, stack.last().pose().transformPosition(new Vector3f()));
                        var expectedHead = new Vector3f(expectedFeet).add(rotation.transform(new Vector3f(0, 1.6f * scale, 0)));
                        assertVector(expectedHead, stack.last().pose().transformPosition(new Vector3f(0, 1.6f, 0)));
                        // Vanilla pops this inner model pose before drawing an upright name tag.
                        stack.popPose();
                        assertTrue(stack.last().normal().equals(new Matrix3f(), EPSILON));
                    });
                    assertTrue(stack.clear());
                }
            }
        }
    }

    @Test void verticalCarriageForwardStillProducesAFiniteTilt() {
        var presentation = new Quaternionf().rotationY(.6f).rotateX((float) Math.PI / 2);
        var rotation = CarriagePlayerRenderPose.modelRotation(presentation);
        assertTrue(Float.isFinite(rotation.x) && Float.isFinite(rotation.y)
                && Float.isFinite(rotation.z) && Float.isFinite(rotation.w));
        assertVector(presentation.transform(new Vector3f(0, 1, 0)), rotation.transform(new Vector3f(0, 1, 0)));
    }

    @Test void cancelledOrSequentialPlayerRendersLeaveThePoseStackUnchanged() {
        var stack = new PoseStack();
        stack.translate(3, 5, 9);
        stack.mulPose(new Quaternionf().rotationY(.4f).rotateX(.2f));
        var before = new Matrix4f(stack.last().pose());
        var normals = new Matrix3f(stack.last().normal());
        CarriagePlayerRenderPose.withPosition(stack, new Vec3(1, 2, 3), () -> {});
        assertRestored(stack, before, normals);
        CarriagePlayerRenderPose.withPosition(stack, new Vec3(-2, 1, 7), () ->
                stack.mulPose(new Quaternionf().rotationZ(.3f)));
        assertRestored(stack, before, normals);
    }

    @Test void failedPlayerRenderAlsoRestoresThePoseStack() {
        var stack = new PoseStack();
        var before = new Matrix4f(stack.last().pose());
        var normals = new Matrix3f(stack.last().normal());
        var failure = new IllegalStateException("render failed");
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
                CarriagePlayerRenderPose.withPosition(stack, new Vec3(1, 2, 3), () -> { throw failure; })));
        assertRestored(stack, before, normals);
    }

    private static void assertRestored(PoseStack stack, Matrix4f pose, Matrix3f normal) {
        assertTrue(stack.clear());
        assertTrue(stack.last().pose().equals(pose, EPSILON));
        assertTrue(stack.last().normal().equals(normal, EPSILON));
    }

    private static void assertVector(Vector3f expected, Vector3f actual) {
        assertEquals(expected.x, actual.x, EPSILON);
        assertEquals(expected.y, actual.y, EPSILON);
        assertEquals(expected.z, actual.z, EPSILON);
    }
}
