package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerGallery;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Command;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsProStage.Hit;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsProStage.View;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsCategoryPane;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsPaneContext;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.custom.sticker.WindowPreset;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.sticker.StickerData.*;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.*;

/** Direct manipulation page sharing one stage with Overview. Only Confirm writes to the carriage. */
final class ITrainsProPane implements ITrainsCategoryPane, ITrainsProStage.Listener {
    private final ITrainsScreen screen;
    private final ITrainsOverview3DStageAdapter stage;
    private final Map<UUID, ProDraft> drafts = new HashMap<>();
    private record Sample(Edit edit, boolean flipU, boolean flipV) {}
    private record Recent(Sample sample, ProLayout.Array array) {}
    private final List<Recent> recent = new ArrayList<>();
    private ProLayout layout;
    private ProInspector inspector;
    private ProMenu menu;
    private StickerGallery gallery;
    private AquaButton apply, cancel, undo, redo;
    private int viewportWidth;
    private Component message;
    private long messageUntil;
    private boolean error;
    private boolean rebuildAfterDrag;

    ITrainsProPane(ITrainsScreen screen, ITrainsOverview3DStageAdapter stage) {
        this.screen = screen;
        this.stage = stage;
    }

    static Component label(String key, Object... args) {
        return Component.translatable("gui.hexie.itrains.pro." + key, args);
    }

    private UUID id() { return screen.draft().initial.carriageId(); }
    private ProDraft draft() { return drafts.computeIfAbsent(id(), unused -> new ProDraft()); }
    private boolean busy() { return draft().sentAt != 0 || !screen.canEditLayout(); }
    boolean awaitingResult() { return draft().sentAt != 0; }
    private boolean editing() { return draft().selected != null || !draft().pasted.isEmpty(); }
    private boolean showInspector() { return draft().selected != null && draft().inspect; }
    boolean usesSidebar() { return screen.contentW() < 370 && showInspector(); }

    @Override
    public void clearRefs() {
        inspector = null;
        apply = cancel = undo = redo = null;
        menu = null;
    }

    @Override
    public void onClose() {
        if (gallery != null) gallery.close();
        stage.pro().clear();
        drafts.clear();
        recent.clear();
        layout = null;
    }

    @Override public void onWindowMoved(int dx, int dy) { stage.onWindowMoved(dx, dy); }
    boolean modal() { return gallery != null || menu != null; }
    @Override public boolean hasActiveOverlay() { return modal() || stage.hasOpenPopup(); }

    private AquaButton button(int x, int y, int w, String key, Runnable action) {
        return screen.addWidget(AquaButton.silver(x, y, w, 16, label(key), b -> action.run())
                .withTooltip(Tooltip.create(label(key + "Tip"))));
    }

    @Override
    public void build(ITrainsPaneContext ctx, int x, int y, int w) {
        int dock = showInspector() && !usesSidebar() ? Math.min(175, w / 3) : 0;
        viewportWidth = w - (dock > 0 ? dock + 9 : 0);
        if (showInspector()) {
            var d = draft();
            d.scroll = Math.max(0, d.scroll);
            inspector = new ProInspector(screen, this, d, usesSidebar() ? screen.leftPos() + 6 : x + w - dock,
                    y + 1, usesSidebar() ? 116 : dock - 3, ctx.contentH() - 4);
        }
        int left = x;
        String[] keys = w >= 410 ? new String[]{"add","view","objects","tools","array","mirror","inspect"}
                : new String[]{"add","view","objects","tools","inspect"};
        int bw = Math.min(66, (w - (keys.length - 1) * 2) / keys.length);
        for (var key : keys) {
            int delta = left - screen.leftPos();
            var b = button(left, y - 17, bw, key, () -> tool(key, screen.leftPos() + delta));
            if (key.equals("inspect")) b.selected(showInspector());
            left += bw + 2;
        }
    }

    void buildFooter(int x, int y, int width) {
        undo = button(x + 5, y + 1, 39, "undo", () -> history(Command.UNDO));
        redo = button(x + 46, y + 1, 39, "redo", () -> history(Command.REDO));
        cancel = button(x + width - 126, y + 1, 47, "cancel", this::cancel);
        apply = screen.addWidget(AquaButton.primary(x + width - 76, y, 71, 18, label("confirm"), b -> confirm()));
    }

    private void tool(String key, int left) {
        if (busy()) return;
        var d = draft();
        if (key.equals("inspect") && d.selected != null) {
            d.inspect = !d.inspect;
            screen.requestRebuild();
            return;
        }
        if (key.equals("array") || key.equals("mirror")) {
            if (!canArray()) { warn("select"); return; }
            pattern(key.equals("mirror"));
            return;
        }
        menu = new ProMenu(screen, left, screen.contentY());
        switch (key) {
            case "add" -> {
                menu.add(label("hard"), () -> start(seatTemplate(false, alongX())));
                menu.add(label("soft"), () -> start(seatTemplate(true, alongX())));
                menu.add(label("window"), () -> windowTypes(left, choice -> {
                    start(windowTemplate(choice));
                    draft().windowChoice = choice;
                }));
                menu.add(label("picture"), () -> pictures(false));
                for (var item : recent) {
                    var title = name(item.sample().edit()).copy();
                    if (item.array().total() > 1) title.append("  × " + item.array().total());
                    menu.add(label("recent", title), () -> start(item.sample(), item.array()));
                }
            }
            case "view" -> {
                for (View v : View.values()) {
                    menu.add(label("view." + v.name().toLowerCase(Locale.ROOT)), () -> stage.pro().view(v));
                }
            }
            case "objects", "inspect" -> objects();
            default -> tools();
        }
    }

    private boolean alongX() { return layout != null && layout.scene.alongX(); }

    private boolean canArray() {
        Edit e = draft().selected;
        return e != null && !draft().windowBatch() && (!seat(e) || e.afterSeat().model().seat());
    }

    private void pattern(boolean mirror) {
        var d = draft();
        if (mirror) d.array.mirror = !d.array.mirror;
        d.inspect = d.pattern = true;
        d.scroll = 0;
        changed(true);
    }

    private Component name(Edit item) {
        if (seat(item)) {
            var model = item.afterSeat().model();
            if (!model.seat()) return Component.translatable("block.hexie." + model.blockId().path());
            return label(item.afterSeat().modelId().equals(FreePlaceConfig.MODEL_SOFT_SEAT) ? "soft" : "hard");
        }
        StickerEntry s = item.afterSticker() != null ? item.afterSticker() : item.beforeSticker();
        if (s.mode() == StickerMode.WINDOW) return label(windowKey(s.window().motion()));
        var hash = s.decal().imageHash();
        return label("image").copy().append(" " + hash.substring(0, Math.min(7, hash.length())));
    }

    private void objects() {
        if (layout == null || layout.objects.isEmpty()) {
            menu.add(label("none"), () -> tool("add", screen.contentX()));
            return;
        }
        for (var item : layout.objects) {
            Cell c = item.cell();
            var line = name(item).copy().append("  ·  " + c.x() + ", " + c.y() + ", " + c.z());
            menu.add(line, () -> {
                Edit selected = editable(item);
                if (selected == null) { warn("noProjection"); return; }
                select(selected);
                stage.pro().configure(this, draft().plan.edits());
                stage.pro().view(View.FOCUS);
                screen.requestRebuild();
            });
        }
    }

    private Edit editable(Edit e) {
        if (e.beforeSticker() == null || e.beforeSticker().fragment() == null) return e;
        var flat = stage.pro().flatten(e.beforeSticker());
        return flat == null ? null : Edit.sticker(e.beforeSticker(), flat);
    }

    private void tools() {
        var d = draft();
        if (d.windowBatch()) {
            menu.add(label("changeWindow"), this::changeWindow);
            return;
        }
        if (!editing() && !placing() && layout != null) {
            var windows = layout.objects.stream().filter(ProLayout::window).toList();
            if (!windows.isEmpty()) {
                menu.add(label("batchWindows"), () -> {
                    Set<UUID> selected = new HashSet<>();
                    windows.forEach(e -> selected.add(e.beforeSticker().id()));
                    chooseWindows(windows, selected, null);
                });
            }
        }
        if (canArray()) {
            if (window(d.selected)) menu.add(label("changeWindow"), this::changeWindow);
            menu.add(label("array"), () -> pattern(false));
            menu.add(label("mirror"), () -> pattern(true));
            menu.add(label("sample"), this::sample);
            if (seat(d.selected)) {
                menu.add(label("presets"), this::seating);
            } else if (image(d.selected)) {
                menu.add(label("replace"), () -> pictures(true));
            }
            if (existing(d.selected)) menu.add(label("delete"), this::remove);
        }
        if (screen.allDrafts().length > 1 && layout != null) {
            if (editing()) menu.add(label("copySelection"), () -> destination(false));
            menu.add(label("copyAll"), () -> destination(true));
        }
        if (!d.pasted.isEmpty()) {
            menu.add(label("skip"), () -> { d.array.skip = !d.array.skip; changed(true); });
        }
        if (d.selected == null && d.pasted.isEmpty()) menu.add(label("select"), this::showObjects);
        menu.add(label("repeat").copy().append(continuous ? " ✓" : ""), () -> continuous = !continuous);
    }

    private boolean continuous;

    private static String styleKey(Style style) { return "window." + style.name().toLowerCase(Locale.ROOT); }

    static String windowKey(WindowMotion m) {
        if (!m.reversed()) return styleKey(m.style());
        return m.style() == Style.INWARD_TILT ? "window.rescue" : "window.upper";
    }

    private void windowTypes(int left, Consumer<WindowChoice> pick) {
        menu = new ProMenu(screen, left, screen.contentY());
        for (var style : Style.values()) menu.add(label(styleKey(style)), () -> pick.accept(new WindowChoice(style, null)));
        menu.add(label("window.presets"), () -> windowPresets(left, pick));
    }

    private void windowPresets(int left, Consumer<WindowChoice> pick) {
        menu = new ProMenu(screen, left, screen.contentY());
        for (var p : WindowPreset.values()) {
            var name = Component.translatable(p.key()).append("  " + Math.round(1000 * p.width()) + "×"
                    + Math.round(1000 * p.height()) + " mm");
            menu.add(name, () -> pick.accept(new WindowChoice(p.style(), p)));
        }
        menu.add(Component.translatable("gui.back"), () -> windowTypes(left, pick));
    }

    void changeWindow() {
        windowTypes(screen.contentX() + viewportWidth - 75, this::applyChoice);
    }

    void changePreset() {
        windowPresets(screen.contentX() + viewportWidth - 75, this::applyChoice);
    }

    private void applyChoice(WindowChoice choice) {
        var d = draft();
        if (!existing(d.selected) && choice.preset() == null) {
            d.motion(m -> WindowMechanics.placementMotion(m, choice.style()).withReversed(false));
        } else {
            d.windows(choice::apply);
        }
        d.scroll = 0;
        d.clearInput();
        changed(true);
    }

    /** Select any subset. Preview and confirm as one history entry, like an array placement. */
    private void chooseWindows(List<Edit> windows, Set<UUID> selected, ProMenu previous) {
        var list = new ProMenu(screen, screen.contentX(), screen.contentY());
        menu = list;
        list.add(label("chooseWindowType", selected.size()), () -> {
            if (selected.isEmpty()) { warn("select"); return; }
            if (selected.size() > ITrainsLayout.MAX_EDITS) { warn("limit"); return; }
            windowTypes(screen.contentX(), choice -> {
                var d = draft();
                var group = windows.stream().filter(e -> selected.contains(e.beforeSticker().id()))
                        .map(e -> changeStyle(e, choice)).toList();
                d.select(group.getFirst());
                if (group.size() > 1) d.pasted = group;
                changed(true);
            });
        });
        list.add(label(selected.size() == windows.size() ? "clearWindows" : "allWindows"), () -> {
            if (selected.size() == windows.size()) selected.clear();
            else windows.forEach(e -> selected.add(e.beforeSticker().id()));
            chooseWindows(windows, selected, list);
        });
        for (var e : windows) {
            var cell = e.cell();
            var id = e.beforeSticker().id();
            var text = Component.literal(selected.contains(id) ? "✓  " : "    ").append(name(e))
                    .append("  ·  " + cell.x() + ", " + cell.y() + ", " + cell.z());
            list.add(text, () -> {
                if (!selected.add(id)) selected.remove(id);
                chooseWindows(windows, selected, list);
            });
        }
        if (previous != null) list.keepPosition(previous);
    }
    private void showObjects() { tool("objects", screen.contentX()); }

    private void seating() {
        menu = new ProMenu(screen, screen.contentX() + 30, screen.contentY());
        for (int[] cols : List.of(new int[]{1,1},new int[]{1,2},new int[]{2,2},new int[]{2,3})) {
            menu.add(label("layout", cols[0], cols[1]), () -> {
                var d = draft();
                d.array.columns = cols[0];
                d.array.oppositeColumns = cols[1];
                d.array.mirror = true;
                d.clearInput();
                pattern(false);
            });
        }
    }

    private void pictures(boolean replace) {
        gallery = new StickerGallery(picture -> {
            var d = draft();
            if (replace && image(d.selected)) {
                var current = d.selected.afterSticker();
                var old = current.decal();
                d.sticker(current.withDecal(new DecalParams(picture.imageHash(), old.width(), old.height(),
                        old.rotationDegrees(), old.offsetU(), old.offsetV())));
                changed(true);
            } else start(stickerTemplate(picture));
        }, () -> gallery = null);
    }

    private void sample() {
        var d = draft();
        start(new Sample(d.selected, d.flipU, d.flipV), null);
    }

    private void start(Edit template) { start(new Sample(template, false, false), null); }

    private void start(Sample sample, ProLayout.Array saved) {
        if (layout == null) { warn("empty"); return; }
        var d = draft();
        d.begin(sample.edit(), saved, sample.flipU(), sample.flipV());
        if (seat(d.brush)) stage.pro().view(View.INSIDE);
        else if (stage.stageState().isShellHidden()) stage.pro().view(View.OUTSIDE);
        screen.requestRebuild();
    }

    private void select(Edit e) {
        var d = draft();
        boolean u = d.brush != null && !existing(e) ? d.flipU : stage.pro().flippedU(e.beforeSticker());
        boolean v = d.brush != null && !existing(e) ? d.flipV : stage.pro().flippedV(e.beforeSticker());
        d.select(e);
        d.flipU = u;
        d.flipV = v;
        changed(false);
    }

    private void remove() {
        var d = draft();
        if (!existing(d.selected) || !canArray()) return;
        d.deleting = true;
        d.inspect = false;
        screen.requestRebuild();
    }

    private void cancel() {
        var d = draft();
        if (d.sentAt != 0) return;
        if (d.deleting) { d.deleting = false; d.inspect = true; }
        else if (d.endPick) d.endPick = false;
        else d.reset();
        message = null;
        screen.requestRebuild();
    }

    void changed(boolean rebuild) {
        var d = draft();
        if (layout != null) {
            d.plan = d.pasted.isEmpty() ? layout.plan(d.selected, d.array)
                    : layout.check(d.pasted, d.array.skip, d.pastedFlipU);
        }
        if (rebuild) screen.requestRebuild();
    }

    /** Copy into another draft and let the user inspect it in the target carriage before confirming. */
    private void destination(boolean whole) {
        if (layout == null) return;
        var d = draft();
        var source = layout.scene;
        var items = new ArrayList<Sample>();
        for (var e : whole ? layout.objects : d.plan.edits()) {
            if (seat(e) && !e.afterSeat().model().seat()) continue;
            Edit copy = whole ? editable(e) : e;
            if (copy == null) { warn("noProjection"); return; }
            boolean u = image(copy) && (whole ? stage.pro().flippedU(e.beforeSticker())
                    : d.flipU ^ d.plan.flipped().contains(copy.afterSticker().id()));
            boolean v = image(copy) && (whole ? stage.pro().flippedV(e.beforeSticker())
                    : d.flipV ^ d.pastedFlipV.contains(copy.afterSticker().id()));
            items.add(new Sample(copy, u, v));
        }
        if (items.isEmpty()) { warn("empty"); return; }
        if (items.size() > ITrainsLayout.MAX_EDITS) { warn("limit"); return; }
        menu = new ProMenu(screen, screen.contentX(), screen.contentY());
        for (int i = 0; i < screen.allDrafts().length; i++) {
            if (i == screen.activeCarriageIndex()) continue;
            int index = i;
            var snapshot = screen.allDrafts()[i].initial;
            menu.add(label("destination", i + 1, snapshot.structure().lengthBlocks()), () -> {
                var target = stage.snapshotFor(screen, index);
                if (target == null) { warn("empty"); return; }
                var other = drafts.computeIfAbsent(snapshot.carriageId(), unused -> new ProDraft());
                if (other.selected != null || other.brush != null || !other.pasted.isEmpty() || other.sentAt != 0) {
                    warn("occupiedDraft");
                    return;
                }
                var targetLayout = new ProLayout(target);
                other.reset();
                List<Edit> pasted = new ArrayList<>(items.size());
                for (var item : items) {
                    Edit transferred = targetLayout.transfer(source, item.edit());
                    if (item.flipU()) other.pastedFlipU.add(transferred.afterSticker().id());
                    if (item.flipV()) other.pastedFlipV.add(transferred.afterSticker().id());
                    pasted.add(transferred);
                }
                other.pasted = List.copyOf(pasted);
                other.plan = targetLayout.check(other.pasted, false, other.pastedFlipU);
                screen.switchCarriage(index);
            });
        }
    }

    private void warn(String key) { notify(label(key), true); }

    private void notify(Component text, boolean error) {
        this.message = text;
        this.error = error;
        messageUntil = Util.getMillis() + (error ? 4000 : 2300);
    }

    private void history(Command command) {
        var d = draft();
        if (busy() || editing() || placing() || !(command == Command.UNDO ? d.undo : d.redo)) return;
        send(command, List.of());
    }

    private void send(Command command, List<Edit> edits) {
        if (busy()) return;
        if (NeoForgeITrainsBridge.sendLayout(screen.sessionId(), new ITrainsLayout.Request(id(), command, edits))) {
            draft().sentAt = Util.getMillis();
            screen.setFocused(null);
        } else warn("sendFailed");
    }

    private void confirm() {
        var d = draft();
        if (busy() || !editing() || layout == null || !Objects.equals(layout.scene.snapshot().carriageId(), id())) return;
        if (d.deleting) {
            send(Command.APPLY, List.of(ProLayout.remove(d.selected)));
            return;
        }
        if (!d.invalid.isEmpty()) { warn("invalid"); return; }
        if (!d.plan.ready(d.array.skip)) { warn("blocked"); return; }
        List<Edit> changes = new ArrayList<>();
        Set<String> images = new HashSet<>();
        for (var e : d.plan.edits()) {
            if (seat(e) && e.afterSeat().equals(e.beforeSeat())) continue;
            var before = e.beforeSticker();
            if (before != null && stage.pro().flatten(before).equals(e.afterSticker())
                    && d.flipU == stage.pro().flippedU(before) && d.flipV == stage.pro().flippedV(before)) continue;
            if (image(e)) {
                String hash = e.afterSticker().decal().imageHash();
                if (hash.isBlank()) { warn("noProjection"); return; }
                if (e.beforeSticker() == null || !e.beforeSticker().decal().imageHash().equals(hash)) images.add(hash);
                Edit projected = stage.pro().project(layout.scene, e.beforeSticker(), e.afterSticker(),
                        d.flipU ^ d.plan.flipped().contains(e.afterSticker().id()),
                        d.flipV ^ d.pastedFlipV.contains(e.afterSticker().id()));
                if (projected == null) { warn("noProjection"); return; }
                changes.add(projected);
            } else changes.add(e);
        }
        if (changes.isEmpty()) { cancel(); return; }
        for (String hash : images) {
            if (StickerGallery.isMine(hash) && !StickerGallery.ensureUploaded(hash)) { warn("upload"); return; }
        }
        send(Command.APPLY, changes);
    }

    void accept(ITrainsLayout.Result result) {
        var d = drafts.get(result.carriageId());
        if (d == null) return;
        boolean waiting = d.sentAt != 0;
        d.sentAt = 0;
        d.undo = result.canUndo();
        d.redo = result.canRedo();
        if (result.success() && waiting) {
            Edit item = d.selected;
            boolean again = continuous && item != null && !existing(item) && d.array.total() == 1;
            var sample = new Sample(item, d.flipU, d.flipV);
            if (item != null && !d.deleting && (!seat(item) || item.afterSeat().model().seat())
                    && (!image(item) || StickerGallery.isMine(item.afterSticker().decal().imageHash()))) {
                recent.removeIf(old -> {
                    if (old.array().total() != d.array.total()) return false;
                    Edit e = old.sample().edit();
                    return seat(e) && seat(item) && e.afterSeat().modelId().equals(item.afterSeat().modelId())
                            || window(e) && window(item) && e.afterSticker().window().motion().style()
                            == item.afterSticker().window().motion().style() || image(e) && image(item)
                            && e.afterSticker().decal().imageHash().equals(item.afterSticker().decal().imageHash());
                });
                recent.addFirst(new Recent(sample, d.array.copy()));
                if (recent.size() > 5) recent.removeLast();
            }
            if (again) d.begin(item, null, sample.flipU(), sample.flipV());
            else d.reset();
            stage.markDirty();
        }
        if (Objects.equals(id(), result.carriageId())) {
            notify(Component.translatable(result.messageKey(), result.count()), !result.success());
            if (apply != null && result.success() && waiting) screen.requestRebuild();
        }
    }

    @Override public boolean placing() { return draft().brush != null || draft().endPick; }

    private Edit placement(Hit hit) {
        if (layout == null || hit == null) return null;
        return layout.place(draft().brush, hit.cell(), hit.face(), hit.point(), Screen.hasControlDown(),
                draft().windowChoice);
    }

    @Override
    public void onPick(Hit hit) {
        if (busy() || layout == null || hit == null || !draft().pasted.isEmpty()) return;
        var d = draft();
        if (d.endPick) {
            d.endpoints(along(layout.scene, hit.point()) - along(layout.scene, point(d.selected)));
            changed(false);
        } else if (d.brush != null) {
            var target = placement(hit);
            if (target == null) { warn("surface"); return; }
            select(target);
        } else if (hit.seat() != null) {
            select(Edit.seat(hit.cell(), hit.seat(), hit.seat()));
        } else if (hit.sticker() != null) {
            StickerEntry flat = stage.pro().flatten(hit.sticker());
            if (flat == null) { warn("noProjection"); return; }
            select(Edit.sticker(hit.sticker(), flat));
        } else return;
        rebuildAfterDrag = true;
    }

    @Override
    public void onTransform(Edit edit) {
        if (busy() || !draft().pasted.isEmpty() || draft().deleting) return;
        var d = draft();
        d.selected = edit;
        d.clearInput();
        changed(false);
        if (inspector != null && !rebuildAfterDrag) inspector.refresh(null);
    }

    @Override public boolean handlesEnabled() {
        var d = draft();
        return d.pasted.isEmpty() && !d.deleting && !busy() && !(d.array.skip && d.plan.conflicts() > 0);
    }

    @Override public boolean conflict(int index) { return draft().plan.blocked().contains(index); }

    @Override public int arraySize() {
        var d = draft();
        return canArray() && !placing() && !d.deleting && !busy() && d.plan.edits().size() >= d.array.rows()
                ? d.array.rows() : 0;
    }

    @Override public void onArray(double along) {
        if (!canArray() || busy() || !Double.isFinite(along)) return;
        var d = draft();
        d.array.reverse = along < 0;
        d.array.length = Double.NaN;
        d.array.count = Math.clamp(1L + Math.round(Math.abs(along) / d.array.pitch), 1, ITrainsLayout.MAX_EDITS);
        d.inspect = d.pattern = true;
        d.scroll = 0;
        d.clearInput();
        changed(false);
        rebuildAfterDrag = true;
    }

    private Component status() {
        ProDraft d = draft();
        if (d.sentAt != 0) return label("sending");
        if (message != null && Util.getMillis() < messageUntil) return message;
        if (d.deleting) return label("deleting");
        if (!d.invalid.isEmpty()) return label("invalid");
        if (d.endPick) return label("pickEnd");
        if (d.brush != null) return label(seat(d.brush) ? "pickFloor" : "pickFace", name(d.brush));
        if (d.array.total() > ITrainsLayout.MAX_EDITS) return label("limit");
        if (d.plan.conflicts() > 0) return label(d.array.skip ? "skipped" : "conflicts",
                d.plan.conflicts(), d.plan.firstBlocked() + 1);
        if (editing()) {
            int n = d.plan.edits().size();
            if (d.plan.seats() > 0) return label("capacity", n, d.plan.seats());
            return label("preview", n);
        }
        return layout == null ? label("empty") : label("ready", layout.capacity);
    }

    void renderFooter(GuiGraphics gui, int width, int y) {
        boolean alert = draft().plan.conflicts() > 0 || !draft().invalid.isEmpty() || draft().deleting ||
                error && message != null && Util.getMillis() < messageUntil;
        AquaTheme.drawText(gui, screen.font(), AquaTheme.trimText(screen.font(), status().getString(), width - 223),
                91, y, alert ? AquaTheme.AQUA_RED : AquaTheme.TEXT_HEADER_NAVY);
    }

    @Override
    public void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mx, int my) {
        var d = draft();
        if (d.sentAt != 0 && Util.getMillis() - d.sentAt > 15000) {
            d.sentAt = 0;
            stage.markDirty();
            warn("timeout");
        }
        int x = ctx.contentX(), y = ctx.contentY(), height = ctx.contentH() - 4;
        boolean ready = stage.ensureLoaded(ctx);
        if (ready) {
            var scene = stage.stageState().currentScene();
            if (layout == null || layout.scene != scene) {
                layout = new ProLayout(scene);
                d.hover = null;
                changed(false);
            }
            if (d.brush != null) {
                var at = stage.isInsideViewport(mx, my) ? placement(stage.pro().pick(mx,my)) : null;
                // Keep the same preview IDs while the pointer stays on a snapped position.
                if (!Objects.equals(d.hover, at)) {
                    d.hover = at;
                    d.plan = layout.plan(at, d.array);
                }
            }
            List<Edit> shown = d.plan.edits();
            if (d.deleting) shown = List.of(ProLayout.remove(d.selected));
            stage.pro().configure(this, shown, d.flipU, d.flipV, d.plan.flipped(), d.pastedFlipV);
            stage.render(gui, ctx, x, y, viewportWidth, height, mx, my);
        } else {
            layout = null;
            stage.clearFrameState();
            AquaTheme.drawTextCentered(gui, ctx.font(), label("empty").getString(), x + viewportWidth / 2,
                    y + height / 2, AquaTheme.TEXT_DISABLED);
        }
        if (inspector != null) inspector.draw(gui);
        boolean idle = !busy() && !editing() && !placing();
        undo.active = idle && d.undo;
        redo.active = idle && d.redo;
        apply.active = ready && !busy() && !placing() && (d.deleting || d.invalid.isEmpty() && d.plan.ready(d.array.skip));
        cancel.active = d.sentAt == 0 && (editing() || placing());
        apply.setMessage(d.deleting ? label("delete") : editing() ? label("apply", d.plan.edits().size()) : label("confirm"));
    }

    @Override
    public void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mx, int my) {
        if (gallery != null) gallery.render(gui, mx, my);
        else if (menu != null) menu.draw(gui, mx, my);
        else if (mx >= screen.leftPos() + 88 && mx < screen.leftPos() + screen.imageWidth() - 128
                && my >= ctx.contentY() + ctx.contentH()
                && my < ctx.contentY() + ctx.contentH() + 24) {
            gui.renderTooltip(screen.font(), status(), mx, my);
        } else stage.renderOverlay(gui, ctx, mx, my);
    }

    boolean routeScroll(double mx, double my, double sx, double sy) {
        if (gallery != null) { gallery.mouseScrolled(mx, my, sx, sy); return true; }
        if (menu != null) { menu.scroll(sy > 0 ? -1 : 1); return true; }
        if (inspector != null && inspector.contains(mx,my)) { inspector.scroll(sy > 0 ? -1 : 1); return true; }
        return false;
    }

    @Override
    public boolean mouseScrolled(ITrainsPaneContext ctx, double x, double y, double sy) {
        return stage.mouseScrolled(x, y, sy);
    }

    @Override
    public boolean mouseClicked(ITrainsPaneContext ctx, double x, double y, int button) {
        if (gallery != null) { gallery.mouseClicked(x,y,button); return true; }
        if (menu != null) {
            Runnable action = button == 0 ? menu.click(x,y) : null;
            menu = null;
            if (action != null) action.run();
            return true;
        }
        if (stage.isInsideViewport(x, y)) {
            if (screen.getFocused() instanceof EditBox) screen.setFocused(null);
            if (button == 0 && (busy() || !draft().pasted.isEmpty() || draft().deleting)) return true;
        }
        return stage.mouseClicked(ctx, x, y, button);
    }

    @Override
    public boolean mouseDragged(ITrainsPaneContext ctx, double x, double y, int button, double dx, double dy) {
        return modal() || stage.mouseDragged(x,y,button,dx,dy);
    }

    @Override
    public boolean mouseReleased(ITrainsPaneContext ctx, double x, double y, int button) {
        boolean handled = stage.mouseReleased(ctx, button);
        if (button == 0 && rebuildAfterDrag) {
            rebuildAfterDrag = false;
            screen.requestRebuild();
            return true;
        }
        return handled;
    }

    @Override
    public boolean keyPressed(ITrainsPaneContext ctx, int key, int scan, int mods) {
        if (gallery != null) { gallery.keyPressed(key, scan, mods); return true; }
        if (menu != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) menu = null;
            else {
                Runnable action = menu.key(key);
                if (action != null) { menu = null; action.run(); }
            }
            return true;
        }
        if (stage.keyPressed(key)) return true;
        if (screen.getFocused() instanceof EditBox) {
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                screen.setFocused(null);
                return true;
            }
            return false;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (!editing() && !placing()) return false;
            cancel();
            return true;
        }
        if (busy()) return false;
        if (Screen.hasControlDown() && (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_Y)) {
            if (editing() || placing()) cancel();
            else history(key == GLFW.GLFW_KEY_Y || Screen.hasShiftDown() ? Command.REDO : Command.UNDO);
            return true;
        }
        var d = draft();
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && editing() && !placing()) {
            confirm();
            return true;
        }
        if (d.selected == null || d.deleting || d.windowBatch()) return false;
        if (key == GLFW.GLFW_KEY_DELETE && existing(d.selected)) {
            remove();
            return true;
        }
        if (key == GLFW.GLFW_KEY_D && Screen.hasControlDown() && canArray()) {
            sample();
            return true;
        }
        int dx = key == GLFW.GLFW_KEY_RIGHT ? 1 : key == GLFW.GLFW_KEY_LEFT ? -1 : 0;
        int dy = key == GLFW.GLFW_KEY_UP ? 1 : key == GLFW.GLFW_KEY_DOWN ? -1 : 0;
        if (dx == 0 && dy == 0) return false;
        d.nudge(dx,dy,alongX());
        d.clearInput();
        changed(false);
        if (inspector != null) inspector.refresh(null);
        return true;
    }
}
