package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.sticker.StickerData.*;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.*;

/** A draft lives for the whole screen session and follows a carriage through consist reordering. */
final class ProDraft {
    Edit selected, brush, hover;
    WindowChoice windowChoice;
    List<Edit> pasted = List.of();
    final Set<UUID> pastedFlipU = new HashSet<>(), pastedFlipV = new HashSet<>();
    Array array = new Array();
    Plan plan = Plan.EMPTY;
    ProGroup group;
    ProGroup.Changes diff;
    boolean fixed, dissolve, detachedEdit, reflow;
    String saving, pastedRecipe;
    boolean inspect, pattern, endPick, flipU, flipV, lock = true, deleting;
    boolean undo, redo;
    long sentAt;
    int scroll;
    double baseWidth, baseHeight;
    final Map<String, String> typed = new HashMap<>();
    final Set<String> invalid = new HashSet<>();

    void clearInput() {
        typed.clear();
        invalid.clear();
    }

    void reset() {
        selected = brush = hover = null;
        windowChoice = null;
        pasted = List.of();
        pastedFlipU.clear();
        pastedFlipV.clear();
        array = new Array();
        plan = Plan.EMPTY;
        group = null;
        diff = null;
        saving = pastedRecipe = null;
        fixed = dissolve = detachedEdit = reflow = false;
        inspect = pattern = endPick = flipU = flipV = deleting = false;
        scroll = 0;
        clearInput();
    }

    void begin(Edit template, Array saved, boolean u, boolean v) {
        reset();
        brush = ProLayout.brush(template);
        if (saved != null) array = saved.copy();
        else if (seat(template)) array.pitch = rack(template) ? 1 : 1.25;
        flipU = u;
        flipV = v;
    }

    void select(Edit e) {
        Array restored = brush != null && !existing(e) ? array : null;
        reset();
        selected = e;
        inspect = true;
        if (restored != null) {
            array = restored;
            pattern = array.total() > 1 || array.joint();
        } else if (seat(e)) array.pitch = rack(e) ? 1 : 1.25;
        if (image(e)) {
            baseWidth = e.afterSticker().decal().width();
            baseHeight = e.afterSticker().decal().height();
        }
    }

    List<Edit> operations() {
        if (deleting) return group == null ? List.of(ProLayout.remove(selected))
                : group.members().stream().map(ProLayout::remove).toList();
        if (dissolve) return group.members();
        return diff == null ? plan.edits() : diff.edits();
    }

    boolean linkResult() {
        return !deleting && !dissolve && array.linked && plan.edits().size() > 1 && selected != null
                && !image(selected) && (pasted.isEmpty() || fixed);
    }

    void endpoints(double distance) {
        if (Math.abs(distance) < 1.0 / 16) return;
        array.reverse = distance < 0;
        array.length = Math.abs(distance);
        if (array.count < 2) array.count = Math.min(256, Math.max(2, (int) Math.round(array.length / array.pitch) + 1));
        endPick = false;
        clearInput();
    }

    void size(float w, float h) {
        var e = selected.afterSticker();
        if (window(selected)) {
            sticker(e.withWindow(e.window().withSize(w, h)));
        } else {
            var d = e.decal();
            sticker(e.withDecal(new DecalParams(d.imageHash(), w, h, d.rotationDegrees(), d.offsetU(), d.offsetV())));
        }
    }

    void rotate(float angle) {
        if (seat(selected)) {
            var cfg = selected.afterSeat();
            seatConfig(cfg.withRotation(angle, cfg.pitch(), cfg.roll()));
        } else if (image(selected)) {
            var e = selected.afterSticker();
            sticker(e.withDecal(e.decal().withRotation(angle)));
        }
    }

    void offset(float u, float v) {
        var e = selected.afterSticker();
        sticker(image(selected) ? e.withDecal(e.decal().withOffset(u,v)) : e.withWindow(e.window().withOffset(u,v)));
    }

    void nudge(int dx, int dy, boolean alongX) {
        float step = .0625f;
        if (rack(selected)) {
            var c = selected.afterSeat();
            seatConfig(c.withOffset(c.offsetX() + (alongX ? dx * step : 0),
                    c.offsetY() + dy * step, c.offsetZ() + (alongX ? 0 : dx * step)));
        } else if (seat(selected)) {
            var c = selected.afterSeat();
            seatConfig(c.withOffset(c.offsetX() + (alongX ? dy : dx) * step, c.offsetY(),
                    c.offsetZ() + (alongX ? dx : dy) * step));
        } else {
            var e = selected.afterSticker();
            offset((image(selected) ? e.decal().offsetU() : e.window().offsetU()) + dx * step,
                    (image(selected) ? e.decal().offsetV() : e.window().offsetV()) + dy * step);
        }
    }

    void seatConfig(FreePlaceConfig c) { selected = Edit.seat(selected.cell(), selected.beforeSeat(), c); }
    void sticker(StickerEntry s) { selected = Edit.sticker(selected.beforeSticker(), s); }

    // Only explicit presets resize the group. Switches keep each window's own frame, size and side.
    boolean windowBatch() { return selected != null && !pasted.isEmpty(); }

    void motion(UnaryOperator<WindowMotion> change) {
        windows(w -> w.withMotion(change.apply(w.motion())));
    }

    void windows(UnaryOperator<WindowParams> change) {
        if (windowBatch()) {
            pasted = pasted.stream().map(e -> updateWindow(e, change)).toList();
            selected = pasted.getFirst();
        } else selected = updateWindow(selected, change);
    }

    private static Edit updateWindow(Edit edit, UnaryOperator<WindowParams> change) {
        var e = edit.afterSticker();
        var w = e.window();
        var next = change.apply(w);
        return next.equals(w) ? edit : Edit.sticker(edit.beforeSticker(), e.withWindow(next));
    }

    void windowStyle(int frame, int glass, float alpha, float thickness, float radius) {
        var e = selected.afterSticker();
        var w = e.window();
        sticker(e.withWindow(new WindowParams(frame, glass, alpha, thickness, radius,
                w.width(), w.height(), w.offsetU(), w.offsetV(), w.motion())));
    }
}
