package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;

/**
 * Client-side decorator for {@link willow.train.hexie.builder.bench.CarriageAssemblyBench}
 * {@link GizmoOverlaySubmission}s: adds 4 dimmer diagonal locator rays connecting the Carriage
 * Assembly Bench block center {@code (x + 0.5, y + 0.5, z + 0.5)} to the 4 bottom corners of the
 * elevated capture bounding box so players can immediately spot the bench from inside/around the
 * build volume.
 */
public final class AssemblyBenchOverlayDecorator {
    /** Alpha multiplier relative to the capture box wireframe alpha (~40% for subtle visual guidance). */
    public static final float LOCATOR_ALPHA_RATIO = 0.40f;
    /** Slightly finer line width than the 2.0f capture box wireframe so the bounding box remains dominant. */
    public static final float LOCATOR_LINE_WIDTH = 1.5f;

    private AssemblyBenchOverlayDecorator() {}

    public static GizmoOverlaySubmission withBenchLocatorLines(GizmoOverlaySubmission base, BlockPos benchPos) {
        if (base == null || benchPos == null) return base;
        return withBenchLocatorLines(base, benchPos.getX(), benchPos.getY(), benchPos.getZ());
    }

    public static GizmoOverlaySubmission withBenchLocatorLines(
            GizmoOverlaySubmission base, int benchX, int benchY, int benchZ) {
        if (base == null || base.primitives().isEmpty()) return base;

        GizmoPrimitive frameBox = null;
        for (GizmoPrimitive p : base.primitives()) {
            if (p.kind() == GizmoOverlaySubmission.Kind.WIREFRAME_BOX) {
                frameBox = p;
                break;
            }
        }
        if (frameBox == null) return base;

        Vec boxMin = frameBox.minOrStart();
        Vec boxMax = frameBox.maxOrEnd();
        int locatorColor = scaleAlpha(frameBox.argbColor(), LOCATOR_ALPHA_RATIO);
        Vec benchCenter = new Vec(benchX + 0.5, benchY + 0.5, benchZ + 0.5);
        double minY = boxMin.y();

        List<GizmoPrimitive> prims = new ArrayList<>(base.primitives().size() + 4);
        // Emit dimmer locator rays BEFORE the brighter wireframe box so box corners render cleanly on top.
        prims.add(GizmoPrimitive.line(benchCenter, new Vec(boxMin.x(), minY, boxMin.z()), locatorColor, LOCATOR_LINE_WIDTH, true));
        prims.add(GizmoPrimitive.line(benchCenter, new Vec(boxMax.x(), minY, boxMin.z()), locatorColor, LOCATOR_LINE_WIDTH, true));
        prims.add(GizmoPrimitive.line(benchCenter, new Vec(boxMax.x(), minY, boxMax.z()), locatorColor, LOCATOR_LINE_WIDTH, true));
        prims.add(GizmoPrimitive.line(benchCenter, new Vec(boxMin.x(), minY, boxMax.z()), locatorColor, LOCATOR_LINE_WIDTH, true));
        prims.addAll(base.primitives());

        return new GizmoOverlaySubmission(base.channelId(), base.ownerGroupId(), base.framePose(), prims);
    }

    public static int scaleAlpha(int argbColor, float ratio) {
        int baseAlpha = (argbColor >>> 24) & 0xFF;
        int scaledAlpha = Math.max(1, Math.min(255, Math.round(baseAlpha * ratio)));
        return (scaledAlpha << 24) | (argbColor & 0x00FFFFFF);
    }
}
