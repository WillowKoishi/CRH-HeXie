package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.parse.CoplanarLayerCutter;
import dev.hexie.renderer.parse.ParametricWindowSpec;
import dev.hexie.renderer.parse.PlaneFrame;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.WindowSashMesh;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.Viewport3DRequest;

/** One Channel D window card. The retained mesh is replaced only on a parameter change. */
public final class WindowStylePreview {
    private static final String ID = "hexie:window_settings";
    private static WindowParams cached;
    private static Viewport3DRequest request;
    private static long revision;

    private WindowStylePreview() {}

    public static void draw(GuiGraphics gui, int left, int top, int width, int height, WindowParams window) {
        if (width < 4 || height < 4 || window == null) return;
        if (!window.equals(cached) || request.pixelWidth() != width || request.pixelHeight() != height) {
            request = build(window, width, height);
            cached = window;
        }
        gui.flush();
        HexieCore.renderer().renderGuiViewport(request, left, top, width, height);
    }

    private static Viewport3DRequest build(WindowParams w, int width, int height) {
        var face = PlaneFrame.CardinalFace.SOUTH;
        var frame = face.frameAt(new dev.hexie.renderer.Vec(0, 0, 0));
        var spec = new ParametricWindowSpec(w.frameColorRgb(), w.glassColorRgb(), 0,
                w.frameThickness(), w.effectiveCornerRadius(), w.width(), w.height(), face, 0, 0, w.frameSide());
        var parts = CoplanarLayerCutter.buildParametricWindow(frame, spec, -.0325, .0325, false,
                ParametricWindowSpec.DEFAULT_CORNER_SEGMENTS);
        var tris = new ArrayList<ProceduralMeshSpec.Tri>();
        // The standalone card looks at the anchor face and has no opaque car body behind it.
        for (var mesh : spec.hasTrim(true) ? List.of(parts.frame(), parts.glass()) : List.of(parts.glass())) {
            for (var tri : mesh.triangles()) {
                var a = tri.a().pos();
                var b = tri.b().pos();
                var c = tri.c().pos();
                var n = tri.a().normal();
                tris.add(new ProceduralMeshSpec.Tri(tris.size(),
                        a.x(), a.y(), a.z(), n.x(), n.y(), n.z(), 0, 0,
                        b.x(), b.y(), b.z(), n.x(), n.y(), n.z(), 1, 0,
                        c.x(), c.y(), c.z(), n.x(), n.y(), n.z(), 1, 1,
                        "solid", tri.argb(), tri.translucent()));
            }
        }
        WindowSashMesh.append(tris, w, w.motion(), Vec.ZERO, new Vec(1, 0, 0), new Vec(0, 1, 0),
                new Vec(0, 0, 1), WindowSashMesh.aperture(w, null), false);
        var mesh = ProceduralMeshSpec.temporary(ID, ++revision, tris);
        var group = new ActionGroupFrame(1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, RenderPose.IDENTITY, Optional.empty(), List.of(ModelPartRef.of(ID, "solid")), InstanceParams.DEFAULT);
        double yaw = -26, pitch = 10;
        // Fit the actual open pane too. A reverse pivot can travel beyond the top of the frame.
        double x = w.width() * .5, yMin = -w.height() * .5, yMax = -yMin, zMin = -.0325, zMax = .0325;
        for (var t : tris) {
            yMin = Math.min(yMin, Math.min(t.ay(), Math.min(t.by(), t.cy())));
            yMax = Math.max(yMax, Math.max(t.ay(), Math.max(t.by(), t.cy())));
            zMin = Math.min(zMin, Math.min(t.az(), Math.min(t.bz(), t.cz())));
            zMax = Math.max(zMax, Math.max(t.az(), Math.max(t.bz(), t.cz())));
        }
        double y = (yMax - yMin) * .5, z = (zMax - zMin) * .5;
        var center = new Vec(0, (yMax + yMin) * .5, (zMax + zMin) * .5);
        double cy = Math.cos(Math.toRadians(yaw)), sy = Math.abs(Math.sin(Math.toRadians(yaw)));
        double sp = Math.sin(Math.toRadians(pitch)), cp = Math.cos(Math.toRadians(pitch));
        double fit = Math.max((x * cy + z * sy) * height / width, x * sy * sp + y * cp + z * cy * sp);
        return new Viewport3DRequest(ID, Viewport3DRequest.Target.GUI_VIEWPORT, width, height,
                Math.max(2, (x + y + z) * 2), yaw, pitch, 35, center, Viewport3DRequest.LightingPreset.STUDIO,
                List.of(group), List.of(), List.of(mesh), List.of(), List.of(), fit * 1.12);
    }
}
