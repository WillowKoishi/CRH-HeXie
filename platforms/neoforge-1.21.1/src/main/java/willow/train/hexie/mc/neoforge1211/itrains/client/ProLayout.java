package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.custom.sticker.StickerData.*;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerTransform;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.custom.sticker.WindowPreset;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;

/** All coordinates here are in the source carriage, never in the rotated preview. */
final class ProLayout {
    static final class Array {
        int count = 1, columns = 1, oppositeColumns = 1;
        double pitch = 1.8, spacing = 1;
        boolean mirror, skip, alignWindows, alternate, reverse, flipMirror;
        // When present, distance is measured from the first centre to the last centre.
        double length = Double.NaN;
        boolean fill;

        int rows() {
            if (!Double.isFinite(length) || !fill) return count;
            return Math.min(ITrainsLayout.MAX_EDITS, 1 + (int) Math.floor(length / pitch + 1e-6));
        }

        double step() {
            double s = Double.isFinite(length) && rows() > 1 ? length / (rows() - 1) : pitch;
            return reverse ? -s : s;
        }

        int total() { return rows() * (columns + (mirror ? oppositeColumns : 0)); }

        Array copy() {
            Array next = new Array();
            next.count = count;
            next.columns = columns;
            next.oppositeColumns = oppositeColumns;
            next.pitch = pitch;
            next.spacing = spacing;
            next.mirror = mirror;
            next.skip = skip;
            next.alignWindows = alignWindows;
            next.alternate = alternate;
            next.reverse = reverse;
            next.flipMirror = flipMirror;
            next.length = length;
            next.fill = fill;
            return next;
        }
    }

    record Plan(List<Edit> edits, int conflicts, int seats, int firstBlocked, Set<UUID> flipped,
                Set<Integer> blocked) {
        static final Plan EMPTY = new Plan(List.of(), 0, 0, -1, Set.of(), Set.of());
        boolean ready(boolean skip) {
            return !edits.isEmpty() && (conflicts == 0 || skip) && edits.size() <= ITrainsLayout.MAX_EDITS;
        }
    }

    private static final FreePlacePlacementController PLACER = new FreePlacePlacementController();
    final StageScene scene;
    final Map<Cell, StageCell> cells = new HashMap<>();
    private final Map<AnchorKey, StickerEntry> occupied = new HashMap<>();
    private final List<StickerEntry> windows = new ArrayList<>();
    final List<Edit> objects = new ArrayList<>();
    final int capacity;
    private int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
    private int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

    ProLayout(StageScene scene) {
        this.scene = scene;
        int seats = 0;
        for (var c : scene.cells()) {
            Cell cell = c.localCell();
            cells.put(cell, c);
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
            if (c.payload() instanceof FreePlaceCellData data) {
                FreePlaceConfig item = FreePlaceConfig.fromCellData(c.blockId(), data);
                if (item.model().seat()) seats += item.seatLocalPositions().size();
                objects.add(Edit.seat(c.localCell(), item, item));
            }
        }
        capacity = seats;
        Set<UUID> handled = new HashSet<>();
        for (var s : scene.stickers()) {
            StickerEntry e = s.entry();
            if (e.fragment() != null) {
                if (!handled.add(e.fragment().placementId())) continue;
            } else {
                occupied.put(e.anchorKey(), e);
                if (e.mode() == StickerMode.WINDOW) windows.add(e);
            }
            objects.add(Edit.sticker(e, e.fragment() == null ? e : null));
        }
    }

    static boolean seat(Edit e) { return e != null && e.afterSeat() != null; }
    static boolean image(Edit e) { return e != null && e.afterSticker() != null && e.afterSticker().mode() == StickerMode.DECAL; }
    static boolean existing(Edit e) { return e != null && (e.beforeSeat() != null || e.beforeSticker() != null); }
    static boolean window(Edit e) { return e != null && e.afterSticker() != null && e.afterSticker().mode() == StickerMode.WINDOW; }

    static Edit remove(Edit e) {
        return e.beforeSeat() != null ? Edit.seat(e.cell(), e.beforeSeat(), null) : Edit.sticker(e.beforeSticker(), null);
    }

    static Edit seatTemplate(boolean soft, boolean alongX) {
        FreePlaceConfig config = FreePlaceConfig.DEFAULT.withModel(soft ? FreePlaceConfig.MODEL_SOFT_SEAT
                : FreePlaceConfig.MODEL_HARD_SEAT).withRotation(alongX ? 90 : 0, 0, 0);
        return Edit.seat(new Cell(0,0,0), null, config);
    }

    static Edit stickerTemplate(DecalParams picture) {
        return Edit.sticker(null, new StickerEntry(UUID.randomUUID(), new Cell(0,0,0), Face.NORTH,
                StickerMode.DECAL, WindowParams.DEFAULT, picture, 1));
    }

    record WindowChoice(Style style, WindowPreset preset) {
        WindowParams apply(WindowParams w) {
            return preset != null ? preset.apply(w)
                    : w.withMotion(WindowMechanics.convert(w.motion(), style).withReversed(false));
        }
    }

    static Edit windowTemplate(WindowChoice choice) {
        return Edit.sticker(null, new StickerEntry(UUID.randomUUID(), new Cell(0,0,0), Face.NORTH,
                StickerMode.WINDOW, choice.apply(WindowMechanics.defaults(choice.style())), DecalParams.DEFAULT, 1));
    }

    static Edit changeStyle(Edit edit, WindowChoice choice) {
        var e = edit.afterSticker();
        var w = choice.apply(e.window());
        return w.equals(e.window()) ? edit : Edit.sticker(edit.beforeSticker(), e.withWindow(w));
    }

    static Edit brush(Edit template) {
        return seat(template) ? Edit.seat(template.cell(), null, template.afterSeat())
                : Edit.sticker(null, template.afterSticker().withNewId(UUID.randomUUID()));
    }

    Edit place(Edit template, Cell target, Face face, Vec hit, boolean fine, WindowChoice choice) {
        StageCell support = cells.get(target);
        if (support == null) return null;
        if (seat(template)) {
            if (face != Face.UP || !template.afterSeat().model().seat()) return null;
            var cfg = template.afterSeat();
            var solved = PLACER.solvePreview(cfg.modelId(), target, face, hit, support.localShapeBoxes(),
                    Face.NORTH, fine);
            if (solved.isEmpty()) return null;
            var p = solved.get();
            return Edit.seat(p.placeCell(), null, p.config().withRotation(cfg.yaw(), cfg.pitch(), cfg.roll()));
        }
        if (window(template) && face.dy() != 0) return null;
        var uv = StickerPlaneMath.project(target, face, hit);
        double grid = fine ? 16 : 2;
        float u = (float) (Math.round(uv.u() * grid) / grid);
        float v = (float) (Math.round(uv.v() * grid) / grid);
        StickerEntry s = template.afterSticker();
        var params = s.window().withOffset(u, v);
        if (window(template)) {
            for (var old : windows) {
                if ((old.facing() == face || old.facing() == face.opposite())
                        && old.inAnchorLayer(target.x(), target.y(), target.z())
                        && WindowMechanics.contains(old, hit)) {
                    if (choice != null) return changeStyle(Edit.sticker(old, old), choice);
                    var motion = WindowMechanics.convert(old.window().motion(), params.motion().style())
                            .withReversed(params.motion().reversed());
                    return Edit.sticker(old, old.withWindow(old.window().withMotion(motion)));
                }
            }
            var centre = new Vec(scene.centerX(), scene.centerY(), scene.centerZ());
            boolean inside = centre.sub(StickerPlaneMath.faceCenter(target, face)).dot(StickerPlaneMath.outward(face)) > 0;
            params = params.withMotion(params.motion().withInwardPositive(inside));
        }
        return Edit.sticker(null, new StickerEntry(s.id(), target, face, s.mode(),
                params, s.decal().withOffset(u, v), 1));
    }

    static Vec point(Edit e) {
        if (seat(e)) {
            Cell p = e.cell();
            var cfg = e.afterSeat();
            return new Vec(p.x() + .5 + cfg.offsetX(), p.y() + cfg.offsetY(), p.z() + .5 + cfg.offsetZ());
        }
        var s = e.afterSticker();
        return StickerPlaneMath.unproject(s.anchorCell(), s.facing(),
                image(e) ? s.decal().offsetU() : s.window().offsetU(),
                image(e) ? s.decal().offsetV() : s.window().offsetV(), 0);
    }

    static double along(StageScene scene, Vec p) { return scene.alongX() ? p.x() : p.z(); }
    private double transverse(Vec p) { return scene.alongX() ? p.z() : p.x(); }
    private Vec vector(double along, double vertical, double across) {
        return scene.alongX() ? new Vec(along, vertical, across) : new Vec(across, vertical, along);
    }
    private double middle() { return scene.alongX() ? scene.centerZ() : scene.centerX(); }
    private static Cell at(Vec p) {
        return new Cell((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
    }
    static Cell below(Cell c) { return new Cell(c.x(), c.y() - 1, c.z()); }

    private static Edit newSeat(Cell anchor, Vec p, FreePlaceConfig cfg) {
        return Edit.seat(anchor, null, cfg.withOffset((float)(p.x() - anchor.x() - .5),
                (float)(p.y() - anchor.y()), (float)(p.z() - anchor.z() - .5)));
    }

    private static Edit newSticker(StickerEntry s, Cell anchor, Face face, Vec p) {
        var uv = StickerPlaneMath.project(anchor, face, p);
        float u = (float)uv.u(), v = (float)uv.v();
        return Edit.sticker(null, new StickerEntry(UUID.randomUUID(), anchor, face, s.mode(),
                s.window().withOffset(u, v), s.decal().withOffset(u, v), 1));
    }

    private static boolean door(StageCell cell) {
        return cell != null && cell.blockId().path().contains("door");
    }

    private Edit copy(Edit item, double delta, double across, boolean mirror, boolean turn, boolean flip) {
        Vec start = point(item);
        double side = transverse(start) + across;
        if (mirror) side = 2 * middle() - side;
        Vec pos = vector(along(scene, start) + delta, start.y(), side);
        if (seat(item)) {
            var cfg = item.afterSeat();
            if (mirror) cfg = cfg.transform(scene.alongX() ? FreePlaceConfig.MirrorMode.LEFT_RIGHT
                    : FreePlaceConfig.MirrorMode.FRONT_BACK, 0);
            if (turn) cfg = cfg.rotateCW(2);
            Cell cell = at(new Vec(pos.x(), item.cell().y(), pos.z()));
            return newSeat(cell, pos, cfg);
        }
        var s = item.afterSticker();
        Face face = s.facing();
        if (mirror) {
            face = StickerTransform.mirrorFace(face, scene.alongX() ? StickerTransform.MirrorAxis.LEFT_RIGHT
                    : StickerTransform.MirrorAxis.FRONT_BACK);
            // Normal outward reading direction by default. Mirroring the artwork also reverses its angle.
            if (flip && image(item)) s = s.withDecal(s.decal().withRotation(-s.decal().rotationDegrees()));
        }
        Cell anchor = at(pos.sub(StickerPlaneMath.outward(face).scale(.5)));
        // A vertical offset at the top edge still belongs to the original row of wall blocks.
        if (face.dy() == 0) anchor = new Cell(anchor.x(), item.cell().y(), anchor.z());
        return newSticker(s, anchor, face, pos);
    }

    private static boolean clash(StickerEntry a, StickerEntry b) {
        if (a.facing() != b.facing() || a.id().equals(b.id())) return false;
        Vec delta = StickerPlaneMath.faceCenter(b.anchorCell(), b.facing())
                .sub(StickerPlaneMath.faceCenter(a.anchorCell(), a.facing()));
        if (Math.abs(delta.dot(StickerPlaneMath.outward(a.facing()))) > .01) return false;
        double du = delta.dot(StickerPlaneMath.axisU(a.facing())) + b.window().offsetU() - a.window().offsetU();
        double dv = delta.dot(StickerPlaneMath.axisV(a.facing())) + b.window().offsetV() - a.window().offsetV();
        return Math.abs(du) < (a.window().width() + b.window().width()) * .5 - 1e-5
                && Math.abs(dv) < (a.window().height() + b.window().height()) * .5 - 1e-5;
    }

    private boolean blocked(Edit e, Set<Cell> anchors, Set<AnchorKey> faces, List<StickerEntry> added) {
        if (seat(e)) {
            if (e.beforeSeat() != null) return !anchors.add(e.cell());
            StageCell support = cells.get(below(e.cell()));
            if (support == null || support.isFreePlace() || door(support) || cells.containsKey(e.cell())) return true;
            // Do not fill the aisle immediately adjacent to a door.
            if (e.afterSeat().model().seat()) {
                for (int j : new int[]{-1, 1}) {
                    Cell c = e.cell();
                    if (door(cells.get(scene.alongX() ? new Cell(c.x(), c.y(), c.z()+j)
                            : new Cell(c.x()+j, c.y(), c.z())))) return true;
                }
            }
            return !anchors.add(e.cell());
        }
        if (image(e)) {
            // Projected images may span empty space. Their hit mesh is checked at commit.
            return e.beforeSticker() == null && !cells.containsKey(e.cell());
        }
        StickerEntry s = e.afterSticker();
        if (!cells.containsKey(e.cell()) || door(cells.get(e.cell()))) return true;
        for (var c : s.footprint()) {
            if (c.x() < minX || c.y() < minY || c.z() < minZ
                    || c.x() > maxX || c.y() > maxY || c.z() > maxZ || door(cells.get(c))) return true;
        }
        var prior = occupied.get(s.anchorKey());
        if (prior != null && !s.id().equals(prior.id())) return true;
        for (var w : windows) if (clash(w, s)) return true;
        for (var w : added) if (clash(w, s)) return true;
        if (!faces.add(s.anchorKey())) return true;
        added.add(s);
        return false;
    }

    private double aligned(double target, double tolerance) {
        double best = target;
        for (var window : windows) {
            Vec center = StickerPlaneMath.unproject(window.anchorCell(), window.facing(),
                    window.window().offsetU(), window.window().offsetV(), 0);
            double delta = Math.abs(along(scene, center) - target);
            if (delta < tolerance) {
                best = along(scene, center);
                tolerance = delta;
            }
        }
        return best;
    }

    Plan plan(Edit first, Array array) {
        if (first == null) return Plan.EMPTY;
        if (array.total() > ITrainsLayout.MAX_EDITS) return Plan.EMPTY;
        List<Edit> edits = new ArrayList<>();
        Set<UUID> flipped = new HashSet<>();
        int rows = array.rows();
        double pitch = array.step();
        double start = along(scene, point(first));
        double across = Math.copySign(array.spacing, middle() - transverse(point(first)));
        // Primary column always goes first so the drag handle follows its last item.
        for (int side = 0; side <= (array.mirror ? 1 : 0); side++) {
            int columns = side == 0 ? array.columns : array.oppositeColumns;
            for (int col = 0; col < columns; col++) {
                for (int row = 0; row < rows; row++) {
                    double delta = row * pitch;
                    if (array.alignWindows && seat(first) && row != 0) {
                        delta = aligned(start + delta, Math.abs(pitch) * .49) - start;
                    }
                    Edit e = edits.isEmpty() ? first : copy(first, delta, across * col, side == 1,
                            array.alternate && (row & 1) != 0, array.flipMirror);
                    if (side == 1 && array.flipMirror && image(e)) flipped.add(e.afterSticker().id());
                    edits.add(e);
                }
            }
        }
        return check(edits, array.skip, flipped);
    }

    Plan check(List<Edit> edits, boolean skip, Set<UUID> flipped) {
        Set<Cell> anchors = new HashSet<>();
        Set<AnchorKey> faces = new HashSet<>();
        List<StickerEntry> added = new ArrayList<>();
        List<Edit> valid = new ArrayList<>();
        Set<Integer> blocked = new HashSet<>();
        int conflicts = 0, seats = 0, firstBlocked = -1;
        for (int i = 0; i < edits.size(); i++) {
            Edit e = edits.get(i);
            if (blocked(e, anchors, faces, added)) {
                if (firstBlocked < 0) firstBlocked = i;
                conflicts++;
                if (skip) continue;
                blocked.add(i);
            }
            valid.add(e);
            if (seat(e)) seats += e.afterSeat().seatLocalPositions().size();
        }
        return new Plan(List.copyOf(valid), conflicts, seats, firstBlocked, Set.copyOf(flipped), Set.copyOf(blocked));
    }

    // Copy in carriage coordinates, including reversal in a consist. Never paste world coordinates.
    Edit transfer(StageScene from, Edit e) {
        Vec center = new Vec(from.centerX(), from.centerY(), from.centerZ());
        int turns = (from.alongX() ? 1 : 0) - (scene.alongX() ? 1 : 0);
        if (scene.reversed() != from.reversed()) turns += 2;
        var rotation = StickerTransform.Rotation90.fromQuarterTurns(turns);
        var noMirror = StickerTransform.MirrorAxis.NONE;
        Vec p = StickerTransform.transformVec(point(e).sub(center), rotation, noMirror)
                .add(new Vec(scene.centerX(), scene.centerY(), scene.centerZ()));
        if (seat(e)) {
            Cell c = at(new Vec(p.x(), e.cell().y() + scene.centerY() - from.centerY() + .5, p.z()));
            return newSeat(c, p, e.afterSeat().rotateCW(turns));
        }
        var item = StickerTransform.transform(e.afterSticker(), rotation, noMirror);
        var face = item.facing();
        return newSticker(item, at(p.sub(StickerPlaneMath.outward(face).scale(.5))), face, p);
    }
}
