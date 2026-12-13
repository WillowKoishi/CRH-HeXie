package willow.train.hexie.mc.neoforge1211.host;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.RenderPose;

import static org.junit.jupiter.api.Assertions.*;

class AssemblyBenchOverlayDecoratorTest {

    @Test
    void addsFourDimmerCyanDiagonalLocatorLinesToCaptureBoxBottomCorners() {
        Vec boxMin = new Vec(8.0, 67.0, 14.0);
        Vec boxMax = new Vec(13.0, 72.0, 38.0);
        int normalColor = 0xCC33CCFF;
        GizmoOverlaySubmission base = new GizmoOverlaySubmission(
                "bench_123",
                ActionGroupFrame.ROOT_PARENT,
                RenderPose.IDENTITY,
                List.of(GizmoPrimitive.wireframeBox(boxMin, boxMax, normalColor, 2.0f, true)));

        GizmoOverlaySubmission decorated = AssemblyBenchOverlayDecorator.withBenchLocatorLines(base, 10, 64, 25);

        assertEquals(5, decorated.primitives().size());
        List<GizmoPrimitive> lines = decorated.primitives().stream()
                .filter(p -> p.kind() == GizmoOverlaySubmission.Kind.LINE_SEGMENT)
                .toList();
        assertEquals(4, lines.size());

        Vec expectedAnchor = new Vec(10.5, 64.5, 25.5);
        int expectedColor = 0x5233CCFF; // round(0xCC * 0.40) = 0x52, identical cyan RGB
        for (GizmoPrimitive line : lines) {
            assertEquals(expectedAnchor, line.minOrStart());
            assertEquals(expectedColor, line.argbColor());
            assertEquals(normalColor & 0x00FFFFFF, line.argbColor() & 0x00FFFFFF);
            int lineAlpha = (line.argbColor() >>> 24) & 0xFF;
            int boxAlpha = (normalColor >>> 24) & 0xFF;
            double ratio = (double) lineAlpha / (double) boxAlpha;
            assertTrue(ratio >= 0.35 && ratio <= 0.45, "Expected locator alpha ratio in [0.35, 0.45], got " + ratio);
            assertTrue(line.depthTest());
        }

        Set<Vec> endpoints = lines.stream().map(GizmoPrimitive::maxOrEnd).collect(Collectors.toSet());
        assertEquals(Set.of(
                new Vec(8.0, 67.0, 14.0),
                new Vec(13.0, 67.0, 14.0),
                new Vec(13.0, 67.0, 38.0),
                new Vec(8.0, 67.0, 38.0)
        ), endpoints);

        // Original capture wireframe box preserved after locator lines.
        assertEquals(GizmoOverlaySubmission.Kind.WIREFRAME_BOX, decorated.primitives().get(4).kind());
    }

    @Test
    void matchesConflictRedColorWithDimmerAlphaAndPreservesConflictHighlights() {
        Vec boxMin = new Vec(0.0, 13.0, 0.0);
        Vec boxMax = new Vec(5.0, 18.0, 24.0);
        int conflictColor = 0xFFFF3333;
        GizmoOverlaySubmission base = new GizmoOverlaySubmission(
                "bench_conflict",
                ActionGroupFrame.ROOT_PARENT,
                RenderPose.IDENTITY,
                List.of(
                        GizmoPrimitive.wireframeBox(boxMin, boxMax, conflictColor, 2.0f, true),
                        GizmoPrimitive.filledBox(new Vec(2, 13, 10), new Vec(3, 14, 11), 0xAAFF2222, true),
                        GizmoPrimitive.wireframeBox(new Vec(2, 13, 10), new Vec(3, 14, 11), 0xFFFF0000, 2.5f, false)
                ));

        GizmoOverlaySubmission decorated = AssemblyBenchOverlayDecorator.withBenchLocatorLines(base, 2, 10, 12);

        assertEquals(7, decorated.primitives().size());
        List<GizmoPrimitive> lines = decorated.primitives().subList(0, 4);
        for (GizmoPrimitive line : lines) {
            assertEquals(GizmoOverlaySubmission.Kind.LINE_SEGMENT, line.kind());
            assertEquals(0x66FF3333, line.argbColor()); // round(0xFF * 0.40) = 0x66, identical red RGB
        }
        // All 3 original primitives preserved intact.
        assertEquals(base.primitives(), decorated.primitives().subList(4, 7));
    }
}
