package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.math.Axis;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.itrains.ITrainsCutaway;
import willow.train.hexie.itrains.ITrainsRackLayout;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;

/** Modal editing on the same camera and geometry as Overview. No server writes during dragging. */
public final class ITrainsProStage {
    public enum View { OUTSIDE, NEAR, INSIDE, OPPOSITE, TOP, LEFT, RIGHT, RESET, FOCUS }
    public enum Layer { FAR_ROOF, WINDOWS, SEATS, RACKS, CARGO, IMAGES, INTERIOR }

    public interface Listener {
        void onPick(Hit hit);
        void onTransform(Edit edit);
        default boolean placing() { return false; }
        default void onArray(double along) {}
        default int arraySize() { return 1; }
        default boolean conflict(int i) { return false; }
        default boolean handlesEnabled() { return true; }
    }

    public record Hit(Cell cell, Face face, Vec point, @Nullable FreePlaceConfig seat, @Nullable StickerEntry sticker) {}

    record Draft(List<Edit> edits, boolean flipU, boolean flipV, Set<UUID> mirrored, Set<UUID> mirroredV) {
        static final Draft EMPTY = new Draft(List.of(), false, false, Set.of(), Set.of());
        Draft {
            edits = List.copyOf(edits);
            mirrored = Set.copyOf(mirrored);
            mirroredV = Set.copyOf(mirroredV);
        }

        boolean flipU(StickerEntry entry) { return flipU ^ mirrored.contains(entry.id()); }
        boolean flipV(StickerEntry entry) { return flipV ^ mirroredV.contains(entry.id()); }
    }

    private enum Tool { MOVE, CORNER, WIDTH, HEIGHT, ROTATE, ARRAY }
    private record Handle(Tool tool, Vec point) {}
    private record Drag(Edit edit, Tool tool, Vec origin, Vec along, Vec u, Vec v, double extent) {}

    private static final int ACCENT = 0xff5fe8ff;
    private static final int GOLD = 0xffffcf54;
    private static final int ERROR = 0xffff4859;
    private final ITrains3DStageState stage;
    private final EnumSet<Layer> hidden = EnumSet.noneOf(Layer.class);
    private View preferred = View.OUTSIDE;
    private List<Edit> highlighted = List.of();
    private ITrainsProImages images;
    private long imageRevision;
    private Listener listener;
    private Draft draft = Draft.EMPTY;
    private Draft projected;
    private long changedAt;
    private Drag drag;
    private boolean moved;
    private double lastExtension;
    private int x, y, width, height;

    ITrainsProStage(ITrains3DStageState stage) {
        this.stage = stage;
        loadView();
    }

    private static Path viewFile() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/hexie-itrains-preview.properties");
    }

    private void loadView() {
        if (Minecraft.getInstance() == null) return;
        try {
            Path file = viewFile();
            if (!Files.isRegularFile(file)) return;
            var data = new Properties();
            try (var input = Files.newInputStream(file)) { data.load(input); }
            preferred = switch (data.getProperty("mode", "")) {
                case "NEAR" -> View.NEAR;
                case "INSIDE" -> View.INSIDE;
                default -> View.OUTSIDE;
            };
            for (Layer layer : Layer.values()) if ("false".equals(data.getProperty(layer.name()))) hidden.add(layer);
        } catch (IOException | IllegalArgumentException | SecurityException ignored) {
            // A missing or invalid preference cannot block editing.
        }
    }

    private void saveView() {
        if (Minecraft.getInstance() == null) return;
        var data = new Properties();
        data.setProperty("mode", preferred.name());
        for (Layer layer : hidden) data.setProperty(layer.name(), "false");
        try {
            Path file = viewFile();
            Files.createDirectories(file.getParent());
            try (var output = Files.newOutputStream(file)) { data.store(output, "iTrains preview"); }
        } catch (IOException | SecurityException ignored) {
            // Read-only game directory: keep the preference for this screen.
        }
    }

    public boolean shown(Layer layer) { return !hidden.contains(layer); }
    public boolean near() { return stage.cutaway().near(); }
    public View mode() { return near() ? View.NEAR : stage.isShellHidden() ? View.INSIDE : View.OUTSIDE; }
    public void highlight(List<Edit> members) { highlighted = List.copyOf(members); }

    private void applyView(double now) {
        if (stage.isShellHidden() != (preferred == View.INSIDE)) stage.toggleShellCutaway(now);
        stage.setCutaway(preferred == View.NEAR, new ITrainsCutaway.Layers(shown(Layer.FAR_ROOF),
                shown(Layer.WINDOWS), shown(Layer.SEATS), shown(Layer.RACKS), shown(Layer.CARGO),
                shown(Layer.IMAGES), shown(Layer.INTERIOR)));
    }

    public void toggle(Layer layer) {
        if (!hidden.remove(layer)) hidden.add(layer);
        drag = null;
        applyView(System.nanoTime() * 1e-9);
        saveView();
    }

    void toggleShell(double now) {
        if (!enabled()) { stage.toggleShellCutaway(now); return; }
        preferred = stage.isShellHidden() ? View.OUTSIDE : View.INSIDE;
        drag = null;
        applyView(now);
        saveView();
    }

    public void configure(Listener listener, List<Edit> preview) {
        configure(listener, preview, false, false);
    }

    public void configure(Listener listener, List<Edit> preview, boolean flipU, boolean flipV) {
        configure(listener, preview, flipU, flipV, Set.of());
    }

    public void configure(Listener listener, List<Edit> preview, boolean flipU, boolean flipV, Set<UUID> mirrored) {
        configure(listener, preview, flipU, flipV, mirrored, Set.of());
    }

    public void configure(Listener listener, List<Edit> preview, boolean flipU, boolean flipV,
                          Set<UUID> mirrored, Set<UUID> mirroredV) {
        if (this.listener == null && listener != null) applyView(System.nanoTime() * 1e-9);
        this.listener = listener;
        Draft next = preview.isEmpty() ? Draft.EMPTY : new Draft(preview, flipU, flipV, mirrored, mirroredV);
        if (!next.equals(draft)) {
            draft = next;
            projected = null;
            changedAt = System.nanoTime();
        }
    }

    public void clear() {
        if (listener != null) stage.setCutaway(false, ITrainsCutaway.Layers.ALL);
        listener = null;
        highlighted = List.of();
        draft = Draft.EMPTY;
        projected = null;
        drag = null;
    }

    void sceneChanged() {
        if (enabled()) applyView(System.nanoTime() * 1e-9);
        highlighted = List.of();
        images = null;
        projected = null;
        drag = null;
    }

    void viewport(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        width = w;
        height = h;
    }

    /** Preserve intact meshes. For one edited decal, drape once after interaction settles. */
    Draft draft() {
        if (projected != null) return projected;
        if (draft.edits().size() != 1 || listener == null || listener.placing()) return draft;
        Edit edit = draft.edits().getFirst();
        var after = edit.afterSticker();
        if (after == null || after.mode() != StickerMode.DECAL) return draft;
        var before = edit.beforeSticker();
        boolean u = draft.flipU(after), v = draft.flipV(after);
        if (before != null && before.fragment() != null && after.equals(flatten(before))
                && u == flippedU(before) && v == flippedV(before)) {
            return projected = Draft.EMPTY;
        }
        if (dragging() || listener.conflict(0) || System.nanoTime() - changedAt < 200_000_000L) return draft;
        Edit mesh = project(stage.currentScene(), before, after, u, v);
        projected = mesh == null || mesh.projectionAfter() == null ? draft
                : new Draft(List.of(mesh), false, false, Set.of(), Set.of());
        return projected;
    }
    public boolean dragging() { return drag != null; }
    boolean enabled() { return listener != null; }
    boolean suppressHover() { return listener != null && (listener.placing() || drag != null || !draft.edits().isEmpty()); }

    private ITrainsProImages images() {
        if (images == null || imageRevision != stage.dynamicRevision()) {
            images = new ITrainsProImages(stage.currentScene());
            imageRevision = stage.dynamicRevision();
        }
        return images;
    }

    public StickerEntry flatten(StickerEntry e) {
        return e.fragment() == null ? e : images().flatten(e).entry();
    }

    public boolean flippedU(StickerEntry e) { return e != null && e.fragment() != null && images().flatten(e).flipU(); }
    public boolean flippedV(StickerEntry e) { return e != null && e.fragment() != null && images().flatten(e).flipV(); }

    public @Nullable Edit project(StickerEntry before, StickerEntry after) {
        return project(stage.currentScene(), before, after, false, false);
    }

    public @Nullable Edit project(StageScene scene, StickerEntry before, StickerEntry after, boolean flipU, boolean flipV) {
        if (scene == null) return null;
        var target = scene == stage.currentScene() ? images() : new ITrainsProImages(scene);
        return target.project(before, after, flipU, flipV);
    }

    public void view(View view) {
        StageScene scene = stage.currentScene();
        if (scene == null || stage.isSwitching()) return;
        drag = null;
        double now = System.nanoTime() * 1e-9;
        if (view == View.INSIDE || view == View.OUTSIDE || view == View.NEAR) {
            preferred = view;
            applyView(now);
            saveView();
        }
        double left = scene.alongX() ? 180 : 90;
        switch (view) {
            case LEFT -> stage.startCamera(now, left, 0, 1, null);
            case RIGHT -> stage.startCamera(now, left + 180, 0, 1, null);
            case TOP -> stage.startCamera(now, left, 90, 1, null);
            case OPPOSITE -> stage.reverseCamera(now);
            case RESET -> stage.startResetCamera(now);
            case NEAR, INSIDE, OUTSIDE -> { /* Change layers without moving the camera. */ }
            case FOCUS -> {
                if (draft.edits().isEmpty()) return;
                Edit item = draft.edits().getFirst();
                Vec focus = center(item);
                if (focus == null) return;
                Face face = facing(item);
                var part = item.afterSeat() != null ? stage.cutaway().furniture(item.cell(), item.afterSeat())
                        : stage.cutaway().sticker(item.afterSticker());
                // An explicit locate must reveal its target, even if the saved layer preset hides it.
                // Keep this local to the editor. Only an explicit view change saves preferences.
                if (item.afterSticker() != null) {
                    hidden.remove(ProLayout.window(item) ? Layer.WINDOWS : Layer.IMAGES);
                }
                if (part.rack()) {
                    hidden.remove(Layer.RACKS);
                    hidden.remove(Layer.CARGO);
                }
                if (part == ITrainsCutaway.Part.SEATS) hidden.remove(Layer.SEATS);
                if (part == ITrainsCutaway.Part.INTERIOR) hidden.remove(Layer.INTERIOR);
                if (part.roof()) preferred = View.OUTSIDE;
                else if (!part.exterior() && preferred == View.OUTSIDE) preferred = View.NEAR;
                else if (part.wall()) {
                    boolean interior = part.side() * (scene.alongX() ? face.dz() : face.dx()) < 0;
                    if (interior) preferred = View.NEAR;
                    else if (!ProLayout.window(item) || preferred == View.INSIDE) preferred = View.OUTSIDE;
                } else if (part.exterior() && preferred == View.INSIDE) preferred = View.OUTSIDE;
                applyView(now);
                if (near() && face.dy() == 0) {
                    int side = part.side();
                    if (side != 0) face = scene.alongX() ? (side > 0 ? Face.NORTH : Face.SOUTH)
                            : (side > 0 ? Face.WEST : Face.EAST);
                }
                if (scene.reversed() && face.dy() == 0) face = face.opposite();
                double yaw = face.dy() == 0 ? Math.toDegrees(Math.atan2(-face.dx(), face.dz())) : left;
                stage.startCamera(now, yaw, face.dy() * 90, ITrains3DStageState.MAX_ZOOM, focus);
            }
        }
    }

    public @Nullable Hit pick(double mouseX, double mouseY) {
        if (width < 2 || height < 2 || mouseX < x || mouseY < y || mouseX >= x + width || mouseY >= y + height
                || stage.currentScene() == null || stage.isSwitching() || !stage.isShellSettled()) return null;
        var centered = stage.screenToRay(mouseX - x, mouseY - y, width, height);
        var face = stage.surfaceHit(centered);
        if (listener == null || !listener.placing()) {
            var picked = stage.updateHover(centered.origin(), centered.dir());
            var ray = stage.sceneRay(mouseX - x, mouseY - y, width, height);
            double limit = face == null ? Double.POSITIVE_INFINITY : face.distance() + ITrains3DStageState.STICKER_PRIORITY_EPS;
            Hit sticker = null;
            if (picked.isDragTarget()) {
                var target = stage.dragTargets().get(picked.dragTargetIndex());
                if (target.isSticker()) {
                    StickerEntry entry = target.sticker();
                    Vec n = StickerPlaneMath.outward(entry.facing());
                    Vec plane = StickerPlaneMath.faceCenter(entry.anchorCell(), entry.facing())
                            .add(n.scale(stage.stickerSurfaceOut(entry.id())));
                    double distance = plane.subtract(ray.origin()).dot(n) / ray.dir().dot(n);
                    if (face != null && entry.mode() == StickerMode.WINDOW && ray.dir().dot(n) > 0
                            && distance > face.distance()) distance = face.distance();
                    if (Double.isFinite(distance) && distance > 0) {
                        sticker = new Hit(entry.anchorCell(), entry.facing(),
                                ray.origin().add(ray.dir().scale(distance)), null, entry);
                        limit = Math.min(limit, distance + .003);
                    }
                }
            }
            var image = images().pick(stage, ray, limit);
            if (image != null) {
                var entry = image.entry();
                return new Hit(entry.anchorCell(), entry.facing(), image.point(), null, entry);
            }
            if (sticker != null) return sticker;
        }
        if (face == null) return null;
        var cell = face.cell();
        var seat = cell.payload() instanceof FreePlaceCellData data
                ? FreePlaceConfig.fromCellData(cell.blockId(), data) : null;
        return new Hit(cell.localCell(), face.face(), face.point(), seat, null);
    }

    private Vec screen(Vec p) {
        Vec point = stage.screenPoint(p, width, height);
        return new Vec(point.x() + x, point.y() + y, 0);
    }

    private @Nullable Vec center(Edit edit) {
        if (ProLayout.rack(edit)) return ProLayout.point(edit);
        if (edit.afterSeat() != null) {
            var cell = edit.cell();
            var cfg = edit.afterSeat();
            return new Vec(cell.x() + .5 + cfg.offsetX(), cell.y() + .4 + cfg.offsetY(), cell.z() + .5 + cfg.offsetZ());
        }
        var e = edit.afterSticker();
        if (e == null) return null;
        boolean image = e.mode() == StickerMode.DECAL;
        return StickerPlaneMath.unproject(e.anchorCell(), e.facing(),
                image ? e.decal().offsetU() : e.window().offsetU(), image ? e.decal().offsetV() : e.window().offsetV(),
                stage.surfaceFor(e));
    }

    private Vec along() {
        return stage.currentScene().alongX() ? new Vec(1, 0, 0) : new Vec(0, 0, 1);
    }

    private static Face facing(Edit e) {
        if (ProLayout.rack(e)) return ITrainsRackLayout.front(e.afterSeat());
        return e.afterSticker() == null ? Face.UP : e.afterSticker().facing();
    }

    private Drag start(Edit edit, Tool tool, Vec mouse) {
        Vec point = center(edit);
        if (point == null) return null;
        Vec anchor = screen(point);
        Face face = facing(edit);
        int count = Math.min(listener.arraySize(), draft.edits().size());
        Vec last = tool == Tool.ARRAY && count > 1 ? center(draft.edits().get(count - 1)) : null;
        return new Drag(edit, tool, mouse, screen(point.add(along())).subtract(anchor),
                screen(point.add(StickerPlaneMath.axisU(face))).subtract(anchor),
                screen(point.add(StickerPlaneMath.axisV(face))).subtract(anchor),
                last == null ? 0 : last.subtract(point).dot(along()));
    }

    boolean press(double mx, double my) {
        if (listener == null) return false;
        drag = null;
        moved = false;
        lastExtension = 0;
        Vec mouse = new Vec(mx, my, 0);
        if (listener.handlesEnabled() && !listener.placing() && !draft.edits().isEmpty()
                && stage.isShellSettled() && !stage.isSwitching()) {
            Edit item = draft.edits().getFirst();
            Handle handle = handles(null, mouse);
            if (handle != null) {
                drag = start(item, handle.tool(), mouse);
                return true;
            }
        }
        Hit hit = pick(mx, my);
        if (listener.placing()) {
            if (hit != null) {
                listener.onPick(hit);
                if (listener != null && listener.handlesEnabled() && !listener.placing() && listener.arraySize() == 1) {
                    Vec track = screen(hit.point().add(along())).subtract(screen(hit.point()));
                    if (track.length() > 1) drag = new Drag(null, Tool.ARRAY, mouse, track, Vec.ZERO, Vec.ZERO, 0);
                }
            }
            return true;
        }
        if (hit == null || hit.seat() == null && hit.sticker() == null) return false;
        Edit selected = hit.sticker() == null ? Edit.seat(hit.cell(), hit.seat(), hit.seat())
                : Edit.sticker(hit.sticker(), flatten(hit.sticker()));
        drag = start(selected, Tool.MOVE, mouse);
        listener.onPick(hit);
        return true;
    }

    private static double snap(double v, double step) {
        return Math.round(v / step) * step;
    }

    void move(double mx, double my, boolean fine, boolean shift) {
        if (drag == null || listener == null) return;
        Vec mouse = new Vec(mx, my, 0);
        Vec d = mouse.subtract(drag.origin());
        if (!moved && d.length() < ITrains3DStageState.DRAG_START_SLOP_PX) return;
        double step = fine ? ITrains3DStageState.STEP_FINE_PX_M : ITrains3DStageState.STEP_COARSE_M;
        if (drag.tool() == Tool.ARRAY) {
            Vec axis = drag.along();
            if (axis.lengthSquared() <= .01) return;
            double projection = d.dot(axis);
            if (!moved && Math.abs(projection) < axis.length() * ITrains3DStageState.DRAG_START_SLOP_PX) return;
            double extension = snap(projection / axis.lengthSquared(), step);
            if (extension == lastExtension) return;
            moved = true;
            lastExtension = extension;
            listener.onArray(drag.extent() + extension);
            return;
        }
        moved = true;
        Edit edit = drag.edit();
        Vec u = drag.u(), v = drag.v();
        double det = u.x() * v.y() - u.y() * v.x();
        // With the camera parallel to the floor, horizontal seat movement has one visible axis.
        if (edit.afterSeat() != null && Math.abs(det) < .05 * Math.max(u.lengthSquared(), v.lengthSquared())) {
            var cfg = edit.afterSeat();
            Vec axis = drag.along();
            if (axis.lengthSquared() < .01) return;
            Vec offset = along().scale(snap(d.dot(axis) / axis.lengthSquared(), step));
            listener.onTransform(Edit.seat(edit.cell(), edit.beforeSeat(), cfg.withOffset(
                    (float)(cfg.offsetX() + offset.x()), cfg.offsetY(), (float)(cfg.offsetZ() + offset.z()))));
            return;
        }
        if (Math.abs(det) < 1e-5) return;
        double du = d.cross(v).z() / det;
        double dv = u.cross(d).z() / det;
        if (edit.afterSeat() != null) {
            var cfg = edit.afterSeat();
            Face plane = facing(edit);
            Vec offset = StickerPlaneMath.axisU(plane).scale(snap(du, step))
                    .add(StickerPlaneMath.axisV(plane).scale(snap(dv, step)));
            listener.onTransform(Edit.seat(edit.cell(), edit.beforeSeat(), cfg.withOffset(
                    (float) (cfg.offsetX() + offset.x()), (float) (cfg.offsetY() + offset.y()),
                    (float) (cfg.offsetZ() + offset.z()))));
            return;
        }
        var e = edit.afterSticker();
        if (drag.tool() == Tool.MOVE) {
            if (e.mode() == StickerMode.WINDOW) {
                var w = e.window();
                e = e.withWindow(w.withOffset((float)(w.offsetU() + snap(du,step)), (float)(w.offsetV() + snap(dv,step))));
            } else {
                var p = e.decal();
                e = e.withDecal(p.withOffset((float)(p.offsetU() + snap(du,step)), (float)(p.offsetV() + snap(dv,step))));
            }
        } else {
            Vec r = drag.origin().subtract(screen(center(edit)));
            double a = r.cross(v).z() / det;
            double b = u.cross(r).z() / det;
            var p = e.decal();
            double angle = Math.toRadians(p.rotationDegrees());
            double cos = Math.cos(angle), sin = Math.sin(angle);
            double ax = a * cos + b * sin, ay = b * cos - a * sin;
            double bx = ax + du * cos + dv * sin, by = ay + dv * cos - du * sin;
            double factor = Math.hypot(bx, by) / Math.max(.001, Math.hypot(ax, ay));
            double rotation = p.rotationDegrees() + Math.toDegrees(Math.atan2(by, bx) - Math.atan2(ay, ax));
            e = e.withDecal(switch (drag.tool()) {
                case ROTATE -> p.withRotation((float)(shift ? snap(rotation, 15) : rotation));
                case CORNER -> p.withScale((float)factor);
                case WIDTH -> sized(p, p.width() * Math.abs(bx) / Math.max(.001, Math.abs(ax)), p.height());
                case HEIGHT -> sized(p, p.width(), p.height() * Math.abs(by) / Math.max(.001, Math.abs(ay)));
                default -> p;
            });
        }
        listener.onTransform(Edit.sticker(edit.beforeSticker(), e));
    }

    private static DecalParams sized(DecalParams p, double width, double height) {
        return new DecalParams(p.imageHash(), (float)width, (float)height, p.rotationDegrees(), p.offsetU(), p.offsetV());
    }

    boolean release() {
        if (drag == null) return false;
        drag = null;
        return true;
    }

    boolean cancelDrag() {
        if (drag == null) return false;
        Drag canceled = drag;
        drag = null;
        if (moved && listener != null) {
            if (canceled.tool() == Tool.ARRAY) listener.onArray(canceled.extent());
            else listener.onTransform(canceled.edit());
        }
        return true;
    }

    void drawHandles(GuiGraphics gui, int mx, int my) {
        if (listener == null || draft.edits().isEmpty() && highlighted.isEmpty()
                || stage.isSwitching() || !stage.isShellSettled()) return;
        gui.enableScissor(x, y, x + width, y + height);
        try {
            for (Edit edit : highlighted) if (visible(edit)) outlineMember(gui, edit);
            if (!draft.edits().isEmpty()) handles(gui, new Vec(mx, my, 0));
        } finally {
            gui.disableScissor();
        }
    }

    private boolean visible(Edit item) {
        if (item.afterSeat() != null) return stage.visible(stage.cutaway().furniture(item.cell(), item.afterSeat()));
        return item.afterSticker() != null && stage.visible(item.afterSticker());
    }

    private void outlineMember(GuiGraphics gui, Edit item) {
        Vec p = center(item);
        if (p == null) return;
        var middle = screen(p);
        if (middle.x() < x-48 || middle.x() > x+width+48 || middle.y() < y-48 || middle.y() > y+height+48) return;
        int color = 0xa26edbff;
        if (item.afterSeat() != null) {
            var b = item.afterSeat().transformedModelBounds();
            var c = item.cell();
            var corners = new Vec[8];
            for (int i=0;i<8;i++) {
                corners[i] = screen(new Vec(c.x() + ((i&1)==0 ? b.minX() : b.maxX()),
                        c.y() + ((i&2)==0 ? b.minY() : b.maxY()), c.z() + ((i&4)==0 ? b.minZ() : b.maxZ())));
                for (int bit=1;bit<=4;bit*=2) if ((i&bit)!=0) line(gui,corners[i^bit],corners[i],color);
            }
        } else if (ProLayout.window(item)) {
            var s = item.afterSticker();
            var u = StickerPlaneMath.axisU(s.facing()).scale(s.window().width()*.5);
            var v = StickerPlaneMath.axisV(s.facing()).scale(s.window().height()*.5);
            Vec a = screen(p.add(u).add(v)), b = screen(p.subtract(u).add(v));
            Vec c = screen(p.subtract(u).subtract(v)), d = screen(p.add(u).subtract(v));
            line(gui,a,b,color); line(gui,b,c,color); line(gui,c,d,color); line(gui,d,a,color);
        }
    }

    /** Only the visual handle changes side. The original first item remains the source of all deltas. */
    private int handleOrigin(int count) {
        var edits = draft.edits();
        Edit first = edits.getFirst();
        if (visible(first)) return 0;
        if (!near() || count == 0 || !(ProLayout.window(first) || ProLayout.rack(first))) return -1;
        Vec start = center(first);
        for (int i = count; i+count <= edits.size(); ++i) {
            Edit candidate = edits.get(i);
            if (!visible(candidate) || facing(candidate) != facing(first).opposite()
                    || ProLayout.window(candidate) != ProLayout.window(first)
                    || ProLayout.rack(candidate) != ProLayout.rack(first)) continue;
            Vec p = center(candidate);
            if (p != null && Math.abs(p.subtract(start).dot(along())) < .001) return i;
        }
        return -1;
    }

    /** The same screen geometry drives both drawing and pointer tests. */
    private @Nullable Handle handles(@Nullable GuiGraphics gui, Vec mouse) {
        int count = Math.min(listener.arraySize(), draft.edits().size());
        int origin = handleOrigin(count);
        boolean placing = listener.placing();
        if (gui != null) {
            for (int i = 0; i < draft.edits().size(); ++i) {
                if (i == origin || !visible(draft.edits().get(i))) continue;
                Vec p = center(draft.edits().get(i));
                if (p != null) mark(gui, screen(p), listener.conflict(i), false, ACCENT);
            }
        }
        if (origin < 0) return null;
        Edit first = draft.edits().get(origin);
        Vec point = center(first);
        if (point == null) return null;
        Vec c = screen(point);
        if (!listener.handlesEnabled()) {
            if (gui != null) mark(gui, c, listener.conflict(origin), false, ACCENT);
            return null;
        }
        Vec track = screen(point.add(along())).subtract(c);
        Handle hit = null;
        var sticker = first.afterSticker();
        double reach = .5;
        if (first.afterSeat() != null) {
            var bounds = first.afterSeat().transformedModelBounds();
            var cell = first.cell();
            double left = c.x(), right = c.x(), top = c.y(), bottom = c.y();
            for (int j = 0; j < 8; j++) {
                Vec corner = screen(new Vec(
                        cell.x() + ((j & 1) == 0 ? bounds.minX() : bounds.maxX()),
                        cell.y() + ((j & 2) == 0 ? bounds.minY() : bounds.maxY()),
                        cell.z() + ((j & 4) == 0 ? bounds.minZ() : bounds.maxZ())));
                left = Math.min(left, corner.x());
                right = Math.max(right, corner.x());
                top = Math.min(top, corner.y());
                bottom = Math.max(bottom, corner.y());
            }
            if (gui != null) {
                int color = listener.conflict(origin) ? ERROR : placing || !highlighted.isEmpty() ? GOLD : ACCENT;
                gui.renderOutline((int) Math.floor(left) - 1, (int) Math.floor(top) - 1,
                        (int) Math.ceil(right - left) + 3, (int) Math.ceil(bottom - top) + 3, color);
            }
            if (!placing && mouse.x() >= left && mouse.x() <= right && mouse.y() >= top && mouse.y() <= bottom) {
                hit = new Handle(Tool.MOVE, c);
            }
        }
        if (sticker != null) {
            Face face = sticker.facing();
            Vec u = screen(point.add(StickerPlaneMath.axisU(face))).subtract(c);
            Vec v = screen(point.add(StickerPlaneMath.axisV(face))).subtract(c);
            boolean image = sticker.mode() == StickerMode.DECAL;
            double w = image ? sticker.decal().width() : sticker.window().width();
            double h = image ? sticker.decal().height() : sticker.window().height();
            double r = image ? Math.toRadians(sticker.decal().rotationDegrees()) : 0;
            double co = Math.cos(r), si = Math.sin(r);
            Vec right = u.scale(co).add(v.scale(si)).scale(.5 * w);
            Vec up = v.scale(co).subtract(u.scale(si)).scale(.5 * h);
            reach = .5 * (Math.abs(co)*w + Math.abs(si)*h);
            if (gui != null) {
                for (int sign : new int[]{-1,1}) {
                    var side = c.add(right.scale(sign));
                    var edge = c.add(up.scale(sign));
                    int tint = listener.conflict(origin) ? ERROR : highlighted.isEmpty() ? ACCENT : GOLD;
                    line(gui, side.add(up), side.subtract(up), tint);
                    line(gui, edge.add(right), edge.subtract(right), tint);
                }
            }
            if (image && !placing && Math.abs(right.cross(up).z()) > .5) {
                Vec top = c.add(up);
                Vec rot = top.add(up.scale(12 / up.length()));
                if (gui != null) line(gui, top, rot);
                hit = handle(gui, mouse, hit, rot, Tool.ROTATE);
                for (int sign : new int[]{-1,1}) {
                    Vec side = c.add(right.scale(sign));
                    if (right.length() >= 8) hit = handle(gui, mouse, hit, c.add(up.scale(sign)), Tool.HEIGHT);
                    if (up.length() >= 8) hit = handle(gui, mouse, hit, side, Tool.WIDTH);
                    hit = handle(gui, mouse, hit, side.add(up), Tool.CORNER);
                    hit = handle(gui, mouse, hit, side.subtract(up), Tool.CORNER);
                }
            }
            if (hit == null && !placing) {
                Vec d = mouse.subtract(c);
                double det = right.cross(up).z();
                if (Math.abs(det) > .1 && Math.abs(d.cross(up).z() / det) <= 1 && Math.abs(right.cross(d).z() / det) <= 1)
                    hit = new Handle(Tool.MOVE, c);
            }
        }
        if (hit == null && !placing) {
            for (int i = origin + 1; i < origin + count; i++) {
                if (!visible(draft.edits().get(i))) continue;
                Vec p = center(draft.edits().get(i));
                if (p != null && screen(p).subtract(mouse).length() <= 4) hit = new Handle(Tool.MOVE, c);
            }
        }
        if (!placing && count > 0 && track.length() > 1) {
            Edit endpoint = draft.edits().get(origin + count - 1);
            Vec last = visible(endpoint) ? center(endpoint) : null;
            if (last != null) {
                Vec lastPoint = screen(last);
                double sign = lastPoint.subtract(c).dot(track) < 0 ? -1 : 1;
                Vec end = lastPoint.add(track.scale(sign * (reach + 12 / track.length())));
                if (gui != null) line(gui, lastPoint.add(track.scale(sign * reach)), end);
                hit = handle(gui, mouse, hit, end, Tool.ARRAY);
            }
        }
        if (gui != null) mark(gui, c, listener.conflict(origin), true, placing || !highlighted.isEmpty() ? GOLD : ACCENT);
        // At overview zoom the four corner targets of a small image can overlap its centre.
        double distance = mouse.subtract(c).length();
        if (!placing && distance < 5 && (hit == null || distance < hit.point().subtract(mouse).length())) {
            hit = new Handle(Tool.MOVE, c);
        }
        return hit;
    }

    private static void mark(GuiGraphics gui, Vec p, boolean conflict, boolean primary, int color) {
        if (conflict) {
            dot(gui, p, 4, 0xff572535);
            dot(gui, p, 3, ERROR);
            for (int s = -2; s <= 2; s++) {
                dot(gui, p.add(new Vec(s, s, 0)), 0, 0xffffffff);
                dot(gui, p.add(new Vec(s, -s, 0)), 0, 0xffffffff);
            }
        } else {
            if (primary) dot(gui, p, 2, 0xff153548);
            dot(gui, p, 1, color);
        }
    }

    private static Handle handle(@Nullable GuiGraphics gui, Vec mouse, Handle best, Vec p, Tool tool) {
        double distance = p.subtract(mouse).length();
        boolean hovered = distance < 4.5;
        if (gui != null) {
            boolean array = tool == Tool.ARRAY;
            int radius = array ? 4 : 2;
            dot(gui, p, radius + 1, 0xff143147);
            dot(gui, p, radius, hovered ? 0xffffffff : array || tool == Tool.ROTATE ? GOLD : ACCENT);
            if (array) {
                int x = (int)Math.round(p.x()), y = (int)Math.round(p.y());
                gui.fill(x - 2, y, x + 3, y + 1, 0xff143147);
                gui.fill(x, y - 2, x + 1, y + 3, 0xff143147);
            }
        }
        return hovered && (best == null || distance < best.point().subtract(mouse).length()) ? new Handle(tool, p) : best;
    }

    private static void dot(GuiGraphics gui, Vec p, int radius, int color) {
        int x = (int)Math.round(p.x()), y = (int)Math.round(p.y());
        gui.fill(x - radius, y - radius, x + radius + 1, y + radius + 1, color);
    }

    private static void line(GuiGraphics gui, Vec a, Vec b) {
        line(gui, a, b, ACCENT);
    }

    private static void line(GuiGraphics gui, Vec a, Vec b, int color) {
        Vec d = b.subtract(a);
        var pose = gui.pose();
        pose.pushPose();
        pose.translate(a.x(), a.y(), 0);
        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(d.y(), d.x())));
        gui.fill(0, 0, (int)Math.round(d.length()), 1, color);
        pose.popPose();
    }
}
