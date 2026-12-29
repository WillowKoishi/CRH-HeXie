package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.protocol.DecalPlacement;
import willow.train.hexie.custom.sticker.DecalMeshes;
import willow.train.hexie.custom.sticker.DecalProjection;
import willow.train.hexie.custom.sticker.DecalWindows;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrains3DStageState.Ray;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.mc.neoforge1211.host.DecalScene;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.ProjectionTextures;

/** Image selection follows visible triangles, while editing works on a placement, never a single fragment. */
final class ITrainsProImages {
    private record Piece(StickerEntry entry, Mat4 pose, Mat4 inverse, List<DecalFragment.Mesh> visible) {}
    private final List<Piece> pieces = new ArrayList<>();
    private final Map<Cell, ITrains3DStageState.StageCell> cells = new HashMap<>();
    private final Map<UUID, Flat> flattened = new HashMap<>();
    private final StageScene scene;
    private DecalScene.CarriageProjector projector;

    ITrainsProImages(StageScene scene) {
        this.scene = scene;
        var poses = new ITrainsDynamicLayer.FragmentPoses(scene);
        var openings = new DecalWindows(scene.stickers().stream().map(s -> s.entry()).toList());
        for (var c : scene.cells()) cells.put(c.localCell(), c);
        for (var s : scene.stickers()) {
            var e = s.entry();
            if (e.fragment() == null) continue;
            var pose = poses.at(e);
            if (pose == null || Math.abs(pose.determinant3x3()) < 1e-10) continue;
            pieces.add(new Piece(e, pose, pose.invertAffine(), openings.visible(e.fragment().mesh(), pose)));
        }
    }

    record Pick(StickerEntry entry, Vec point) {}

    @Nullable Pick pick(ITrains3DStageState state, Ray ray, double limit) {
        Pick best = null;
        double nearest = limit;
        for (var p : pieces) {
            StickerEntry e = p.entry;
            if (state.isShellHidden() && state.isStickerShell(e.id())) continue;
            var local = new SurfaceRay(p.inverse.transformPosition(ray.origin()), p.inverse.transformDirection(ray.dir()));
            for (var visible : p.visible) {
                double d = DecalMeshes.hit(local, visible, Math.min(limit, nearest + .004),
                        (u, v) -> ProjectionTextures.visiblePixel(e.decal().imageHash(), u, v));
                if (!Double.isFinite(d)) continue;
                nearest = Math.min(nearest, d);
                if (best == null || best.point.subtract(ray.origin()).dot(ray.dir()) > nearest + .004
                        || e.fragment().drawLayer() > best.entry.fragment().drawLayer()) {
                    best = new Pick(e, ray.origin().add(ray.dir().scale(d)));
                }
            }
        }
        return best;
    }

    /** The old save stores clipped triangles and their UVs, not the original projector centre.
     * Invert the UV displacement on the largest surviving triangle and choose the nearest supporting cell.
     * This remains stable when a window or an opening cuts the centre out of the image. */
    record Flat(StickerEntry entry, boolean flipU, boolean flipV) {}

    Flat flatten(StickerEntry original) {
        if (original.fragment() == null) return new Flat(original, false, false);
        return flattened.computeIfAbsent(original.id(), ignored -> recover(original));
    }

    private Flat recover(StickerEntry original) {
        var decal = original.decal();
        Face face = original.facing();
        Vec u = StickerPlaneMath.axisU(face), v = StickerPlaneMath.axisV(face);
        Vec n = StickerPlaneMath.outward(face);
        double r = Math.toRadians(decal.rotationDegrees());
        Vec right = u.scale(Math.cos(r)).add(v.scale(Math.sin(r)));
        Vec up = v.scale(Math.cos(r)).subtract(u.scale(Math.sin(r)));
        double best = 0;
        Vec center = null;
        boolean flipU = false, flipV = false;
        for (Piece p : pieces) {
            if (!p.entry.fragment().placementId().equals(original.fragment().placementId())) continue;
            var mesh = p.entry.fragment().mesh();
            for (int t = 0; t < mesh.indexCount(); t += 3) {
                int a = mesh.index(t), b = mesh.index(t+1), c = mesh.index(t+2);
                double abU = mesh.u(b) - mesh.u(a), acU = mesh.u(c) - mesh.u(a);
                double abV = mesh.v(a) - mesh.v(b), acV = mesh.v(a) - mesh.v(c);
                double det = abU * acV - acU * abV;
                if (Math.abs(det) <= best) continue;
                best = Math.abs(det);
                Vec A = p.pose.transformPosition(mesh.position(a));
                Vec ab = p.pose.transformPosition(mesh.position(b)).subtract(A);
                Vec ac = p.pose.transformPosition(mesh.position(c)).subtract(A);
                double du = ab.scale(acV).subtract(ac.scale(abV)).dot(right) / det;
                double dv = ac.scale(abU).subtract(ab.scale(acU)).dot(up) / det;
                flipU = du < 0;
                flipV = dv < 0;
                center = A.add(right.scale((.5 - mesh.u(a)) * Math.copySign(decal.width(), du)))
                        .add(up.scale((mesh.v(a) - .5) * Math.copySign(decal.height(), dv)))
                        .subtract(n.scale(DecalProjection.BIAS));
            }
        }
        Cell anchor = original.anchorCell();
        if (center != null) {
            double score = Double.POSITIVE_INFINITY;
            for (var cell : cells.values()) {
                if (cell.isFreePlace()) continue;
                Vec d = StickerPlaneMath.faceCenter(cell.localCell(), face).subtract(center);
                double candidate = d.lengthSquared() + 4 * Math.pow(d.dot(n), 2);
                if (candidate < score) {
                    score = candidate;
                    anchor = cell.localCell();
                }
            }
            var uv = StickerPlaneMath.project(anchor, face, center);
            decal = decal.withOffset((float) uv.u(), (float) uv.v());
        }
        return new Flat(new StickerEntry(original.id(), anchor, face, original.mode(), original.window(), decal,
                original.revision()), flipU, flipV);
    }

    @Nullable Edit project(StickerEntry before, StickerEntry after, boolean flipU, boolean flipV) {
        if (after == null || after.mode() == StickerMode.WINDOW
                || before != null && before.fragment() == null && !flipU && !flipV) return Edit.sticker(before, after);
        if (!after.decal().hasImage()) return null;
        if (projector == null) {
            var client = Minecraft.getInstance();
            var renderer = HexieNeoForgeClientInit.renderConsumer();
            if (client == null || client.level == null || renderer == null) return null;
            UUID carriage = scene.snapshot().running() ? scene.snapshot().carriageId() : null;
            projector = new DecalScene.CarriageProjector(client.level, renderer, carriage, cells.keySet());
        }
        Face face = after.facing();
        Vec n = StickerPlaneMath.outward(face);
        var image = after.decal();
        Vec p = StickerPlaneMath.unproject(after.anchorCell(), face, image.offsetU(), image.offsetV(), 0);
        // Limit penetration to this side of the carriage; do not paint the far wall through openings.
        var plane = DecalProjection.Plane.at(p, n, StickerPlaneMath.axisV(face), StickerPlaneMath.axisV(face), null,
                image.width(), image.height(), image.rotationDegrees(), new DecalProjection.Range(1, 1.25));
        try {
            var pieces = projector.project(plane);
            if (pieces.isEmpty()) return null;
            if (flipU || flipV) pieces = pieces.stream().map(piece -> flip(piece, flipU, flipV)).toList();
            return Edit.projection(before, new DecalPlacement(UUID.randomUUID(), image, pieces));
        } catch (IllegalArgumentException | ArithmeticException tooComplex) {
            return null;
        }
    }

    private static DecalPlacement.Piece flip(DecalPlacement.Piece p, boolean flipU, boolean flipV) {
        var mesh = p.mesh();
        var out = new DecalFragment.Builder();
        int[] next = new int[mesh.vertexCount()];
        for (int i = 0; i < next.length; i++) {
            next[i] = out.vertex(mesh.position(i), flipU ? 1 - mesh.u(i) : mesh.u(i), flipV ? 1 - mesh.v(i) : mesh.v(i));
        }
        for (int i = 0; i < mesh.indexCount(); i += 3) {
            out.triangle(next[mesh.index(i)], next[mesh.index(i+1)], next[mesh.index(i+2)]);
        }
        return new DecalPlacement.Piece(p.carriage(), p.owner(), p.face(), p.part(), out.build());
    }
}
