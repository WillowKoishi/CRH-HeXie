package willow.train.hexie.render.rendererbridge;

import static org.junit.jupiter.api.Assertions.*;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.PresentationFrame;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.List;
import java.util.Optional;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import willow.train.hexie.render.bogey.BogeyLinkTransform;
import willow.train.hexie.render.bogey.SS7DTractionLink;

class BogeyPartDeformationTest {
    @Test void rigidFramesWheelsAndSleevesNeedNoDeformation() {
        var matrix = new Matrix4f().translation(3, -1.5f, 8).rotateY(1.2f).rotateX(.4f).rotateZ(-.03f);
        var part = BogeyPartTransform.capture(matrix);
        assertNull(part.deformation());
        assertTransform(matrix, part, new Vec(.2, .3, .4));
    }

    @Test void stretchingPreservesRodLengthAndThicknessThroughTheRigidPoseBoundary() {
        var matrix = BogeyLinkTransform.between(new Vector3f(), new Vector3f(0, 0, 1), new Vector3f(0, 0, 1.2f), true);
        var part = BogeyPartTransform.capture(matrix);
        assertNotNull(part.deformation());
        Vec a = transformed(part, Vec.ZERO), b = transformed(part, new Vec(0, 0, 1));
        assertEquals(1.2, distance(a, b), 1e-6);
        assertEquals(.05, distance(a, transformed(part, new Vec(.05, 0, 0))), 1e-6);
        // A rigid pose alone would have reproduced the reported constant-length failure.
        assertEquals(1, distance(part.pose().apply(Vec.ZERO), part.pose().apply(new Vec(0, 0, 1))), 1e-9);
    }

    @Test void obliqueRodAnchorsStayAttachedInEveryCapturedOrientation() {
        var frame = new Vector3f(1.35f, -.33f, -.0625f);
        var body = new Vector3f(1.35f, -.33f, -.6875f);
        var suspension = new Matrix4f().translation(.08f, .02f, -.03f).rotateY(.002f).rotateZ(.017f);
        var moved = suspension.transformPosition(body, new Vector3f());
        for (float axis : new float[]{0, (float) Math.PI / 2, (float) Math.PI, (float) -Math.PI / 2}) {
            var parent = new Matrix4f().translation(12, -1.5f, 5).rotateY(axis).rotateX(.12f).rotateZ(-.04f);
            var full = new Matrix4f(parent).mul(BogeyLinkTransform.between(frame, body, moved, true));
            var part = BogeyPartTransform.capture(full);
            assertTransform(full, part, vec(frame)); assertTransform(full, part, vec(body));
            assertVector(vec(parent.transformPosition(frame, new Vector3f())), transformed(part, vec(frame)));
            assertVector(vec(parent.transformPosition(moved, new Vector3f())), transformed(part, vec(body)));
            assertTransform(full, part, new Vec(-.3, .7, 1.2));
        }
    }

    @Test void telescopicPistonsExtendAndRetractWhileRetainingTheirTransverseSize() {
        float reach = .375f;
        for (float target : new float[]{.8f, 1.2f}) {
            var matrix = BogeyLinkTransform.telescopicPiston(new Vector3f(), new Vector3f(0, 0, 1), new Vector3f(.08f, 0, target), reach);
            var part = BogeyPartTransform.capture(matrix);
            Vec root = transformed(part, Vec.ZERO), tip = transformed(part, new Vec(0, 0, reach));
            assertEquals(reach + Math.hypot(.08, target) - 1, distance(root, tip), 1e-6);
            assertEquals(.04, distance(root, transformed(part, new Vec(.04, 0, 0))), 1e-6);
        }
    }

    @Test void mirroredMeshesKeepTheirAffineAnchors() {
        var matrix = new Matrix4f().translation(-3, .5f, 7).rotateY(.7f).scale(1, 1, -1.2f);
        var part = BogeyPartTransform.capture(matrix);
        assertNotNull(part.deformation());
        assertTransform(matrix, part, new Vec(.05, -.2, .8));
    }

    @Test void ss7dRodsKeepTheirLengthAndPivotThroughTheMovingGuide() {
        var body = new Matrix4f().translation(.08f, .01f, -.03f).rotateY(.003f).rotateZ(.01f);
        for (boolean left : new boolean[]{false, true}) {
            var frame = SS7DTractionLink.frameAnchor(left); var guide = SS7DTractionLink.bodyGuide(left);
            var full = SS7DTractionLink.transform(body, left);
            var part = BogeyPartTransform.capture(full);
            assertNull(part.deformation(), "A sliding rigid rod must not acquire a stretch deformation");
            Vec root = transformed(part, vec(frame)), end = transformed(part, vec(guide));
            assertVector(vec(frame), root);
            assertEquals(frame.distance(guide), distance(root, end), 1e-6);
            Vec direction = vec(body.transformPosition(guide, new Vector3f())).minus(root);
            assertTrue(direction.cross(end.minus(root)).dot(direction.cross(end.minus(root))) < 1e-10);
        }
    }

    @Test void unchangedDeformationReusesTheImmutableFrameAndRestClearsIt() {
        var cache = new BogeyPartDeformation(); var mesh = mesh(1);
        var linear = BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, 1.2f)).deformation();
        var first = cache.update(11, mesh, linear);
        assertSame(first, cache.update(11, mesh, linear));
        assertNull(cache.update(11, mesh, null));
        assertTrue(cache.update(11, mesh, linear).poseRevision() > first.poseRevision());
    }

    @Test void twoBogeysCanStretchOneSharedMeshIndependently() {
        var rest = mesh(1);
        var a = new BogeyPartDeformation().update(11, rest, BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, 1.2f)).deformation());
        var b = new BogeyPartDeformation().update(12, rest, BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, .8f)).deformation());
        assertEquals(1.2, a.frameVertices().get(1).z(), 1e-6);
        assertEquals(.8, b.frameVertices().get(1).z(), 1e-6);
        assertEquals(1, rest.triangles().getFirst().b().pos().z());
        assertEquals(11, a.instanceId()); assertEquals(12, b.instanceId());
    }

    @Test void reloadedGeometryInvalidatesThePerInstanceVertexCache() {
        var cache = new BogeyPartDeformation();
        var linear = BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, 1.2f)).deformation();
        var first = cache.update(11, mesh(1), linear);
        var second = cache.update(11, mesh(2), linear);
        assertNotSame(first, second);
        assertEquals(2.4, second.frameVertices().get(1).z(), 1e-6);
    }

    @Test void engineMaterializesOnlyTheDeformedSharedGroupAndReconstructsTheWorldAnchors() {
        var rest = mesh(1); var engine = engine(rest);
        var full = new Matrix4f().translation(3, 1, -2).rotateY(.4f).scale(1, 1, 1.2f);
        var part = BogeyPartTransform.capture(full);
        var deform = new BogeyPartDeformation().update(11, rest, part.deformation());
        var parent = new Pose(new Vec(100, 20, -30), 0, Math.sin(.2), 0, Math.cos(.2));
        var poses = List.of(new GroupPose(100, GroupPose.ROOT, parent, Optional.empty()),
                new GroupPose(11, 100, part.pose(), Optional.empty()), new GroupPose(12, 100, Pose.IDENTITY, Optional.empty()));
        engine.present(new PresentationFrame(1, 1, poses, List.of(deform), List.of()));
        var snapshot = engine.snapshot();
        assertSame(rest, snapshot.sections().get(11L).compiled());
        assertEquals(1, snapshot.sections().get(11L).triangles().size());
        assertTrue(snapshot.sections().get(11L).sharedInstances().isEmpty());
        assertTrue(snapshot.sections().get(12L).triangles().isEmpty());
        assertEquals(1, snapshot.sections().get(12L).sharedInstances().size());
        var actual = snapshot.world().get(11L).apply(snapshot.triangles(11).getFirst().b());
        var expected = parent.apply(vec(full.transformPosition(new Vector3f(0, 0, 1))));
        assertVector(expected, actual);
        assertEquals(rest.submeshes(), snapshot.sections().get(11L).compiled().submeshes());
        assertEquals(.75, snapshot.sections().get(11L).compiled().triangles().getFirst().b().u());
    }

    @Test void pausedFramesReuseTrianglesAndOmittingDeformationRestoresTheRestShape() {
        var rest = mesh(1); var engine = engine(rest);
        var deform = new BogeyPartDeformation().update(11, rest, BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, 1.2f)).deformation());
        present(engine, 1, List.of(deform));
        var first = engine.snapshot().triangles(11); long version = engine.sectionsVersion();
        present(engine, 2, List.of(deform));
        assertSame(first, engine.snapshot().triangles(11));
        assertEquals(version, engine.sectionsVersion());
        present(engine, 3, List.of());
        assertTrue(engine.snapshot().deformed().isEmpty());
        assertEquals(1, engine.snapshot().triangles(11).getFirst().b().z());
        present(engine, 4, List.of(deform));
        assertEquals(1.2, engine.snapshot().triangles(11).getFirst().b().z(), 1e-6);
    }

    @Test void engineRejectsMalformedDeformationBeforeChangingSharedTopology() {
        var engine = engine(mesh(1));
        present(engine, 1, List.of());
        var invalid = new ProceduralDeform(11, 11, 1, List.of(Vec.ZERO));
        assertThrows(IllegalArgumentException.class, () -> present(engine, 2, List.of(invalid)));
        assertTrue(engine.snapshot().sections().get(11L).triangles().isEmpty());
    }

    @Test void aRebuiltSectionCannotReuseStaleDeformedTriangles() {
        var rest = mesh(1); var engine = engine(rest);
        var cache = new BogeyPartDeformation();
        var linear = BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, 1.2f)).deformation();
        present(engine, 1, List.of(cache.update(11, rest, linear)));
        var first = engine.snapshot().triangles(11);
        var reloaded = mesh(2); engine.registerCompiledModel("rod", reloaded); engine.structure(revision(11, 2));
        present(engine, 2, List.of(cache.update(11, reloaded, linear)));
        assertNotSame(first, engine.snapshot().triangles(11));
        assertEquals(2.4, engine.snapshot().triangles(11).getFirst().b().z(), 1e-6);
        assertEquals(11L << 20, engine.snapshot().triangles(11).getFirst().id());
    }

    @Test void removingAndRecreatingAGroupCannotReuseItsOldDeformation() {
        var rest = mesh(1); var engine = engine(rest);
        var linear = BogeyPartTransform.capture(new Matrix4f().scaling(1, 1, 1.2f)).deformation();
        present(engine, 1, List.of(new BogeyPartDeformation().update(11, rest, linear)));
        var previous = engine.snapshot().triangles(11);
        engine.removeGroup(11);
        var reloaded = mesh(2); engine.registerCompiledModel("rod", reloaded); engine.structure(revision(11, 1));
        present(engine, 2, List.of(new BogeyPartDeformation().update(11, reloaded, linear)));
        assertNotSame(previous, engine.snapshot().triangles(11));
        assertEquals(2.4, engine.snapshot().triangles(11).getFirst().b().z(), 1e-6);
        assertSame(rest, engine.snapshot().sections().get(12L).compiled());
    }

    private static HexieRenderEngine engine(CompiledMesh rest) {
        var result = new HexieRenderEngine(ref -> List.of(), (scene, settings) -> RendererBackend.Lighting.OFF);
        result.registerCompiledModel("rod", rest);
        result.structure(revision(11, 1)); result.structure(revision(12, 1));
        return result;
    }

    private static StructureRevision revision(long group, long revision) {
        return new StructureRevision(group, revision, new StructureRevision.SurfaceHostId.World("test", new StructureRevision.Cell(0, 0, 0)),
                List.of(new StructureRevision.ModelRef("rod", "atlas:blocks", Pose.IDENTITY)), List.of());
    }

    private static void present(HexieRenderEngine engine, long frame, List<ProceduralDeform> deforms) {
        engine.present(new PresentationFrame(frame, 1, List.of(new GroupPose(11, GroupPose.ROOT, Pose.IDENTITY, Optional.empty()),
                new GroupPose(12, GroupPose.ROOT, Pose.IDENTITY, Optional.empty())), deforms, List.of()));
    }

    private static CompiledMesh mesh(double length) {
        return CompiledMesh.of(List.of(new CompiledMesh.Tri(0,
                new CompiledMesh.Vertex(Vec.ZERO, new Vec(0, 1, 0), 0, 0),
                new CompiledMesh.Vertex(new Vec(0, 0, length), new Vec(0, 1, 0), .75, 1),
                new CompiledMesh.Vertex(new Vec(.05, 0, 0), new Vec(0, 1, 0), 1, 0), "atlas:blocks", 0xFFCCAA88, false)));
    }

    private static Vec transformed(BogeyPartTransform part, Vec local) {
        return part.pose().apply(part.deformation() == null ? local : part.deformation().apply(local));
    }
    private static Vec vec(Vector3f v) { return new Vec(v.x, v.y, v.z); }
    private static double distance(Vec a, Vec b) { var d = a.minus(b); return Math.sqrt(d.dot(d)); }
    private static void assertTransform(Matrix4f full, BogeyPartTransform part, Vec point) {
        assertVector(vec(full.transformPosition(new Vector3f((float) point.x(), (float) point.y(), (float) point.z()))), transformed(part, point));
    }
    private static void assertVector(Vec expected, Vec actual) {
        assertEquals(expected.x(), actual.x(), 3e-6); assertEquals(expected.y(), actual.y(), 3e-6); assertEquals(expected.z(), actual.z(), 3e-6);
    }
}
