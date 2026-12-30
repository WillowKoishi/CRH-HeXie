package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper;
import willow.train.hexie.custom.sticker.WindowSashMesh;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/** Sashes and seals own only their Channel C source. No new Channel F structure on a drag. */
public final class WindowPaneEmitter {
    private final long id;
    private final long parent;
    private final String source;

    public WindowPaneEmitter(UUID car, UUID window) {
        id = car == null ? ActionGroupId.forWorldGroup("window/" + window)
                : ActionGroupId.forMovingPart(car, "window/" + window);
        parent = car == null ? ActionGroupFrame.ROOT_PARENT : ActionGroupId.forMovingPart(car, "body");
        source = "hexie:sash/" + Long.toHexString(id);
    }

    public RenderSubmission hide(long frame) {
        return RenderSubmission.builder(source, frame, 1f).build();
    }

    public RenderSubmission draw(long frame, long revision, StickerEntry entry, WindowMotion motion,
                                 double depth, List<List<StickerPlaneMath.UV>> aperture, boolean preview) {
        return draw(frame, revision, entry, motion, depth, aperture, preview, 0);
    }

    public RenderSubmission draw(long frame, long revision, StickerEntry entry, WindowMotion motion,
                                 double depth, List<List<StickerPlaneMath.UV>> aperture, boolean preview,
                                 double halfWall) {
        var w = entry.window();
        var face = entry.facing();
        var center = StickerPlaneMath.unproject(entry.anchorCell(), face, w.offsetU(), w.offsetV(), depth);
        var triangles = new ArrayList<ProceduralMeshSpec.Tri>();
        Vec u = StickerPlaneMath.axisU(face), v = StickerPlaneMath.axisV(face), normal = StickerPlaneMath.outward(face);
        if (!preview && motion.style() == WindowMotion.Style.SEALED) {
            WindowSashMesh.appendFixedSeal(triangles, w, Vec.ZERO, u, v, normal, aperture);
        } else {
            WindowSashMesh.append(triangles, w, motion, Vec.ZERO, u, v, normal, aperture, preview);
        }
        if (preview) outline(triangles, w, u, v, normal, halfWall);
        if (triangles.isEmpty()) return hide(frame);
        return RenderSubmission.builder(source, frame, 1f)
                .addProceduralMesh(ProceduralMeshSpec.temporary(source, revision, triangles))
                .addGroup(new ActionGroupFrame(id, parent, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                        revision, RenderPose.translated(center.x(), center.y(), center.z()), Optional.empty(),
                        List.of(ModelPartRef.of(source, "solid")), InstanceParams.DEFAULT))
                .build();
    }

    /** The committed cut stays in place while hovering. Trace its proposed replacement on both
     * wall faces, in the same transient mesh so leaving the window also removes the outline. */
    private static void outline(List<ProceduralMeshSpec.Tri> out, WindowParams w, Vec u, Vec v, Vec normal,
                                double halfWall) {
        float x = w.width() * .5f, y = w.height() * .5f;
        var bounds = new StickerWindowPreviewClipper.Rect2D(-x, -y, x, y);
        var rim = new WindowParams(0, 0, 0, Math.min(.012f, Math.min(x, y) * .15f),
                w.effectiveCornerRadius(), w.width(), w.height(), 0, 0, w.motion());
        double bias = halfWall + StickerWindowPreviewClipper.DEFAULT_OUTLINE_BIAS;
        for (var poly : StickerWindowPreviewClipper.clipFrameRing(rim, List.of(bounds))) {
            for (int side = -1; side <= 1; side += 2) {
                Vec n = normal.scale(side), base = n.scale(bias);
                Vec first = base.add(u.scale(poly.u(0))).add(v.scale(poly.v(0)));
                Vec previous = base.add(u.scale(poly.u(1))).add(v.scale(poly.v(1)));
                for (int i = 2; i < poly.vertexCount(); i++) {
                    Vec point = base.add(u.scale(poly.u(i))).add(v.scale(poly.v(i)));
                    Vec b = side > 0 ? previous : point, c = side > 0 ? point : previous;
                    out.add(new ProceduralMeshSpec.Tri(out.size(),
                            first.x(), first.y(), first.z(), n.x(), n.y(), n.z(), 0, 0,
                            b.x(), b.y(), b.z(), n.x(), n.y(), n.z(), 1, 0,
                            c.x(), c.y(), c.z(), n.x(), n.y(), n.z(), 1, 1,
                            "hexie:window_frame", StickerWindowPreviewClipper.OUTLINE_PREVIEW_ARGB, true));
                    previous = point;
                }
            }
        }
    }
}
