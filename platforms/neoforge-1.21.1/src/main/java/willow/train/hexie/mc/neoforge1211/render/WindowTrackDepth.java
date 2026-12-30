package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.CoplanarLayerCutter;
import dev.hexie.renderer.parse.ParametricWindowSpec;
import dev.hexie.renderer.parse.PlaneFrame;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerPlaneMath.UV;
import willow.train.hexie.custom.sticker.WindowSashMesh;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/** Outward distances from the anchor face. A full cube spans [-1, 0]. */
public record WindowTrackDepth(double front, double back, List<List<UV>> aperture) {
    public double center() { return (front + back) * .5; }

    /** Coordinates relative to the middle of the window, as used by the movable insert. */
    public boolean contains(double relativeU, double relativeV) {
        if (!Double.isFinite(relativeU) || !Double.isFinite(relativeV)) return false;
        outer: for (var polygon : aperture) {
            var a = polygon.getLast();
            for (var b : polygon) {
                double side = (b.u() - a.u()) * (relativeV - a.v()) - (b.v() - a.v()) * (relativeU - a.u());
                if (side < -1e-7) continue outer;
                a = b;
            }
            return true;
        }
        return false;
    }

    /** Client-thread lookup. Picking and the camera share the exact track used by the last draw. */
    public static WindowTrackDepth lookup(UUID carriageId, StickerEntry entry) {
        return NeoForgeWorldRenderBridge.windowTrackDepth(carriageId, entry.id());
    }

    /** Sample the same first shell as F, once per structural change. Null cells means world space. */
    public static WindowTrackDepth sample(NeoForgeModelMeshCompiler compiler, ClientLevel level,
                                          Map<Cell, BlockStateData> cells, StickerEntry entry) {
        var window = entry.window();
        var facing = PlaneFrame.CardinalFace.valueOf(entry.facing().name());
        var anchor = entry.anchorCell();
        var origin = StickerPlaneMath.faceCenter(new Cell(0, 0, 0), entry.facing());
        var frame = facing.frameAt(new Vec(origin.x(), origin.y(), origin.z()));
        var spec = new ParametricWindowSpec(window.frameColorRgb(), window.glassColorRgb(),
                window.glassAlpha(), window.frameThickness(), window.effectiveCornerRadius(), window.width(),
                window.height(), facing, window.offsetU(), window.offsetV(), window.frameSide());

        // The upper cells of a two- or three-block side wall are commonly invisible members.
        var candidates = new LinkedHashSet<Cell>();
        for (Cell cell : entry.footprint()) {
            candidates.add(cell);
            if (entry.facing().dy() == 0) {
                for (int dy = -2; dy <= 2; dy++) {
                    if (dy != 0) candidates.add(new Cell(cell.x(), cell.y() + dy, cell.z()));
                }
            }
        }
        var host = new ArrayList<CompiledMesh.Tri>();
        for (var cell : candidates) {
            CompiledMesh mesh;
            if (cells != null) {
                var state = cells.get(cell);
                if (state == null || state.isAir()) continue;
                mesh = carriageMesh(compiler, state);
            } else {
                if (!level.hasChunk(cell.x() >> 4, cell.z() >> 4)) continue;
                var pos = new BlockPos(cell.x(), cell.y(), cell.z());
                mesh = compiler.resolveWorldBlockMesh(level, pos, level.getBlockState(pos));
            }
            if (mesh.isEmpty()) continue;
            // Stay anchor-local even at very large storage coordinates.
            var delta = new Vec(cell.x() - anchor.x(), cell.y() - anchor.y(), cell.z() - anchor.z());
            var shift = new Pose(delta, 0, 0, 0, 1);
            for (var triangle : mesh.triangles()) host.add(triangle.transform(shift));
        }
        return fromSurface(window, CoplanarLayerCutter.sampleWindowSurface(host, frame, spec));
    }

    public static WindowTrackDepth fromSurface(WindowParams window, CoplanarLayerCutter.WindowSurface surface) {
        if (surface == null) return null;
        var mask = new ArrayList<List<UV>>();
        for (var patch : surface.patches()) {
            var poly = new ArrayList<UV>(patch.size());
            for (var point : patch) poly.add(new UV(point.u() - window.offsetU(), point.v() - window.offsetV()));
            mask.add(poly);
        }
        return new WindowTrackDepth(-surface.entry(), -surface.exit(), WindowSashMesh.aperture(window, mask));
    }

    private static CompiledMesh carriageMesh(NeoForgeModelMeshCompiler compiler, BlockStateData state) {
        var key = CarriageDynamicVisualEmitter.paintKey(state);
        if (key != null) {
            // Paint availability only affects UVs. No texture fetch or model registration for depth probes.
            return NeoForgeModelMeshCompiler.fromProceduralMesh(key.build("hexie:window_probe", 1L, hash -> false));
        }
        return compiler.resolveBaseMesh(CarriageRenderEmitter.blockStateGeometryId(state));
    }
}
