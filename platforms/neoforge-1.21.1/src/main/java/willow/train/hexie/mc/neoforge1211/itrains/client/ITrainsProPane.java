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
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Command;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsProStage.Hit;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsProStage.Layer;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsProStage.View;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsCategoryPane;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsPaneContext;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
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
    private ProLayout planning;
    private ProGroup planningGroup;
    private Map<UUID, ProGroup> groups = Map.of();
    private boolean openGroupMenu, pendingChoice;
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
        groups = Map.of();
        planning = null;
        planningGroup = null;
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
        if (draft().saving != null) {
            var d = draft();
            var field = screen.addHintBox(x, y - 17, w - 107, 16, d.saving, 42, label("patternName").getString());
            field.setResponder(text -> d.saving = text);
            screen.setFocused(field);
            field.setHighlightPos(0);
            screen.addWidget(AquaButton.primary(x + w - 104, y - 17, 52, 16, label("save"), b -> savePattern()));
            screen.addWidget(AquaButton.silver(x + w - 50, y - 17, 50, 16, label("cancel"), b -> cancel()));
            return;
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
        if (busy() && !key.equals("view")) return;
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
                menu.add(name(rackTemplate()), () -> start(rackTemplate()));
                menu.add(label("window"), () -> windowTypes(left, choice -> {
                    start(windowTemplate(choice));
                    draft().windowChoice = choice;
                }));
                menu.add(label("picture"), () -> pictures(false));
                menu.add(label("loadPatterns"), this::presets);
                for (var item : recent) {
                    var title = name(item.sample().edit()).copy();
                    if (item.array().total() > 1) title.append("  × " + item.array().total());
                    menu.add(label("recent", title), () -> start(item.sample(), item.array()));
                }
            }
            case "view" -> {
                menu.add(label("layers"), () -> layers(left));
                for (View v : View.values()) {
                    menu.add(label("view." + v.name().toLowerCase(Locale.ROOT)).copy()
                            .append(stage.pro().mode() == v ? "  ✓" : ""), () -> stage.pro().view(v));
                }
            }
            case "objects", "inspect" -> objects();
            default -> tools();
        }
    }

    private void layers(int left) {
        menu = new ProMenu(screen, left, screen.contentY());
        for (Layer layer : Layer.values()) {
            menu.add(Component.literal(stage.pro().shown(layer) ? "✓  " : "    ")
                    .append(label("layer." + layer.name().toLowerCase(Locale.ROOT))), () -> {
                stage.pro().toggle(layer);
                layers(left);
            });
        }
        menu.add(label("showLayers"), () -> {
            for (var layer : Layer.values()) if (!stage.pro().shown(layer)) stage.pro().toggle(layer);
        });
        menu.add(Component.translatable("gui.back"), () -> tool("view", left));
    }

    private boolean alongX() { return layout != null && layout.scene.alongX(); }

    private boolean canArray() {
        Edit e = draft().selected;
        return e != null && !draft().fixed && !draft().windowBatch() && (!seat(e) || furniture(e));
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
        int index = 0;
        for (var g : groups.values()) {
            menu.add(label("groupTitle", ++index, name(g.members().getFirst()), g.members().size()),
                    () -> groupMenu(g, g.members().getFirst()));
        }
        for (var item : layout.objects) {
            Cell c = item.cell();
            var line = name(item).copy().append("  ·  " + c.x() + ", " + c.y() + ", " + c.z());
            menu.add(line, () -> {
                Edit selected = editable(item);
                if (selected == null) { warn("noProjection"); return; }
                var group = groupOf(selected);
                if (group != null) { groupMenu(group, selected); return; }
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
        var linked = d.group != null ? d.group : groupOf(d.selected);
        if (linked != null && !d.deleting && !d.dissolve) {
            menu.add(label("groupTools"), () -> groupMenu(linked, d.selected));
        }
        if (canArray() && !image(d.selected)) menu.add(label("savePattern"), this::beginSave);
        if (d.diff != null && d.diff.occupiedRack() != null)
            menu.add(label("locateRack"), () -> locate(d.diff.occupiedRack()));
        if (d.windowBatch()) {
            menu.add(label("changeWindow"), this::changeWindow);
            menu.add(label("fitExisting"), () -> { d.pattern = d.inspect = true; d.scroll = 0; changed(true); });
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
            if (window(d.selected) && existing(d.selected) && d.group == null)
                menu.add(label("fitExisting"), () -> fitExisting(List.of(d.selected)));
            menu.add(label("array"), () -> pattern(false));
            menu.add(label("mirror"), () -> pattern(true));
            menu.add(label("sample"), this::sample);
            if (seat(d.selected) && !rack(d.selected)) {
                menu.add(label("presets"), this::seating);
            } else if (image(d.selected)) {
                menu.add(label("replace"), () -> pictures(true));
            }
            if (existing(d.selected)) menu.add(label(d.group == null ? "delete" : "deleteGroup"), this::remove);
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
        list.add(label("fitCount", selected.size()), () -> fitExisting(windows.stream()
                .filter(e -> selected.contains(e.beforeSticker().id())).toList()));
        list.add(label("chooseWindowType", selected.size()), () -> {
            if (selected.isEmpty()) { warn("select"); return; }
            if (selected.size() > ITrainsLayout.MAX_EDITS) { warn("limit"); return; }
            windowTypes(screen.contentX(), choice -> {
                var d = draft();
                var group = windows.stream().filter(e -> selected.contains(e.beforeSticker().id()))
                        .map(e -> changeStyle(e, choice)).toList();
                d.select(group.getFirst());
                d.detachedEdit = group.stream().anyMatch(e -> groupOf(e) != null);
                if (group.size() > 1) {
                    d.pasted = group;
                    d.fixed = true;
                    d.array.linked = false;
                }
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

    private ProGroup groupOf(Edit item) {
        if (layout == null || item == null || !existing(item)) return null;
        var mark = ProGroup.tag(layout, item);
        return mark == null ? null : groups.get(mark.group());
    }

    private void fitExisting(List<Edit> windows) {
        if (windows.isEmpty()) { warn("select"); return; }
        if (windows.size() > ITrainsLayout.MAX_EDITS) { warn("limit"); return; }
        var d = draft();
        d.select(windows.getFirst());
        d.fixed = d.pattern = true;
        d.pasted = windows;
        d.array.syncSeats = true;
        d.detachedEdit = windows.stream().anyMatch(e -> groupOf(e) != null);
        changed(true);
    }

    private void groupMenu(ProGroup group, Edit selected) {
        menu = new ProMenu(screen, screen.contentX(), screen.contentY());
        menu.add(label("editGroup", group.members().size()), () -> openGroup(group, false, false));
        menu.add(label("editOne"), () -> {
            select(selected);
            draft().detachedEdit = true;
            notify(label("unlinkNote"), false);
            screen.requestRebuild();
        });
        if (!group.pattern().fixed()) {
            menu.add(label("copyGroup"), () -> start(new Sample(group.members().getFirst(), false, false),
                    group.restore(layout)));
            menu.add(label("savePattern"), () -> {
                openGroup(group, false, false);
                beginSave();
            });
        }
        if (screen.allDrafts().length > 1) menu.add(label("copySelection"), () -> {
            if (loadGroup(group, false, false)) destination(false);
        });
        menu.add(label("dissolve"), () -> openGroup(group, true, false));
        menu.add(label("deleteGroup"), () -> openGroup(group, false, true));
    }

    private void openGroup(ProGroup group, boolean dissolve, boolean deleting) {
        if (loadGroup(group, dissolve, deleting)) screen.requestRebuild();
    }

    private boolean loadGroup(ProGroup group, boolean dissolve, boolean deleting) {
        if (layout == null || !groups.containsKey(group.id())) { warn("server.stale"); return false; }
        var d = draft();
        d.select(group.members().getFirst());
        d.group = group;
        d.array = group.restore(layout);
        d.fixed = group.pattern().fixed();
        if (d.fixed) d.pasted = group.members().stream().filter(ProLayout::window).toList();
        d.pattern = d.inspect = !dissolve && !deleting;
        d.dissolve = dissolve;
        d.deleting = deleting;
        refreshPlan(d);
        return true;
    }

    private void locate(Edit rack) {
        if (rack == null) return;
        stage.pro().configure(this, List.of(rack));
        stage.pro().view(View.FOCUS);
        var p = rack.cell();
        notify(rackPosition(rack).copy().append(" · " + p.x() + ", " + p.y() + ", " + p.z()), true);
    }

    private boolean side(Edit e) {
        var p = point(e);
        return alongX() ? p.z() < layout.scene.centerZ() : p.x() < layout.scene.centerX();
    }

    private Component rackPosition(Edit target) {
        var g = draft().group;
        if (g == null || layout == null) {
            var p = target.cell();
            return label("rackHere", p.x(), p.y(), p.z());
        }
        boolean side = side(target);
        int index = 0;
        for (var e : g.members()) {
            if (rack(e) && side(e) == side) index++;
            if (e.cell().equals(target.cell()) && rack(e)) break;
        }
        return label("rackPosition", label(side == side(g.members().getFirst()) ? "sideA" : "sideB"), index);
    }

    private void beginSave() {
        var d = draft();
        if (!canArray() || image(d.selected) || !d.invalid.isEmpty() || !d.array.valid()) { warn("invalid"); return; }
        d.saving = name(d.selected).getString() + " × " + d.array.rows();
        screen.requestRebuild();
    }

    private void savePattern() {
        var d = draft();
        if (d.saving == null || d.saving.isBlank() || d.selected == null) { warn("invalid"); return; }
        try {
            ProPresets.save(d.saving, d.selected, d.array, alongX());
            d.saving = null;
            screen.requestRebuild();
            notify(label("savedPattern"), false);
        } catch (java.io.IOException ex) { warn("patternError"); }
    }

    private void presets() {
        try {
            var items = ProPresets.list();
            if (items.isEmpty()) { notify(label("noPattern"), false); return; }
            menu = new ProMenu(screen, screen.contentX(), screen.contentY());
            for (var saved : items) {
                menu.add(Component.literal(saved.title()), () -> {
                    menu = new ProMenu(screen, screen.contentX(), screen.contentY());
                    menu.add(label("placePattern"), () -> start(new Sample(saved.forAxis(alongX()), false, false),
                            saved.array()));
                    menu.add(label("forgetPattern"), () -> {
                        menu = new ProMenu(screen, screen.contentX(), screen.contentY());
                        menu.add(label("cancel"), this::presets);
                        menu.add(label("deleteNamed", saved.title()), () -> {
                            try { java.nio.file.Files.deleteIfExists(saved.file()); presets(); }
                            catch (java.io.IOException failure) { warn("patternError"); }
                        });
                    });
                    menu.add(Component.translatable("gui.back"), this::presets);
                });
            }
        } catch (java.io.IOException failure) { warn("patternError"); }
    }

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
        if (stage.pro().mode() == View.INSIDE && (!seat(d.brush) || rack(d.brush)))
            stage.pro().view(View.NEAR);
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
        if (d.group != null) {
            var full = d.group.reconcile(layout, List.of()).occupiedRack();
            if (full != null) { locate(full); return; }
        } else if (rack(d.selected)) {
            var cell = stage.stageState().currentCell(d.selected.cell());
            if (cell != null && cell.payload() instanceof FreePlaceCellData data && data.hasCargo()) {
                warn("server.rackFull");
                return;
            }
        }
        d.deleting = true;
        d.inspect = false;
        screen.requestRebuild();
    }

    private void cancel() {
        var d = draft();
        if (d.sentAt != 0) return;
        if (d.saving != null) d.saving = null;
        else if (d.deleting) { d.deleting = false; d.inspect = true; }
        else if (d.endPick) d.endPick = false;
        else d.reset();
        message = null;
        openGroupMenu = pendingChoice = false;
        screen.requestRebuild();
    }

    void changed(boolean rebuild) {
        var d = draft();
        d.reflow = true;
        refreshPlan(d);
        if (rebuild) screen.requestRebuild();
    }

    private void refreshPlan(ProDraft d) {
        if (layout == null) return;
        if (planning == null || planningGroup != d.group) {
            planningGroup = d.group;
            planning = d.group == null ? layout : layout.without(d.group.members());
        }
        if (d.group != null && !d.reflow) d.plan = planning.check(d.group.members(), false, Set.of());
        else if (d.fixed) d.plan = planning.planWindows(d.pasted, d.array);
        else if (!d.pasted.isEmpty()) d.plan = planning.check(d.pasted, d.array.skip, d.pastedFlipU);
        else d.plan = planning.plan(d.selected, d.array);
        d.diff = d.group == null || !d.reflow || d.plan.overLimit() ? null
                : d.group.reconcile(layout, d.plan.edits());
    }

    /** Copy into another draft and let the user inspect it in the target carriage before confirming. */
    private void destination(boolean whole) {
        if (layout == null) return;
        var d = draft();
        var source = layout.scene;
        var items = new ArrayList<Sample>();
        for (var e : whole ? layout.objects : d.plan.edits()) {
            if (seat(e) && !furniture(e)) continue;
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
                if (!whole && d.linkResult()) {
                    other.pastedRecipe = new ProPattern(d.array, d.fixed).encode();
                }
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
        var d = draft();
        var recipe = command != Command.APPLY ? "" : d.linkResult() ? new ProPattern(d.array, d.fixed).encode()
                : d.pastedRecipe != null && edits.size() > 1 && edits.size() == d.pasted.size() ? d.pastedRecipe : "";
        var previous = command == Command.APPLY && d.group != null ? d.group.id() : null;
        if (NeoForgeITrainsBridge.sendLayout(screen.sessionId(),
                new ITrainsLayout.Request(id(), command, edits, previous, recipe))) {
            draft().sentAt = Util.getMillis();
            screen.setFocused(null);
        } else warn("sendFailed");
    }

    private void confirm() {
        var d = draft();
        if (busy() || !editing() || layout == null || !Objects.equals(layout.scene.snapshot().carriageId(), id())) return;
        if (d.saving != null) { savePattern(); return; }
        if (d.group != null && !groups.containsKey(d.group.id())) { warn("server.stale"); return; }
        if (d.deleting || d.dissolve) {
            if (d.deleting && d.group != null) {
                var full = d.group.reconcile(layout, List.of()).occupiedRack();
                if (full != null) { locate(full); return; }
            }
            send(Command.APPLY, d.operations());
            return;
        }
        if (!d.invalid.isEmpty() || !d.array.valid()) { warn("invalid"); return; }
        if (d.operations().size() > ITrainsLayout.MAX_EDITS) { warn("limit"); return; }
        if (d.diff != null && d.diff.occupiedRack() != null) { locate(d.diff.occupiedRack()); return; }
        if (d.diff != null && d.diff.incompatible()) { warn("blocked"); return; }
        if (d.group != null && !d.reflow) { cancel(); return; }
        if (!d.plan.ready(d.array.skip)) { warn("blocked"); return; }
        List<Edit> changes = new ArrayList<>();
        Set<String> images = new HashSet<>();
        for (var e : d.operations()) {
            if (d.linkResult() || d.group != null) {
                changes.add(e);
                continue;
            }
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
        boolean unlinked = waiting && result.success() && (d.dissolve || d.detachedEdit);
        d.sentAt = 0;
        d.undo = result.canUndo();
        d.redo = result.canRedo();
        if (result.success() && waiting) {
            Edit item = d.selected;
            boolean again = continuous && item != null && !existing(item) && d.plan.edits().size() == 1;
            var sample = new Sample(item, d.flipU, d.flipV);
            if (item != null && !d.deleting && !d.fixed && !d.dissolve && (!seat(item) || furniture(item))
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
            if (again) {
                d.begin(item, null, sample.flipU(), sample.flipV());
            } else d.reset();
            stage.markDirty();
        }
        if (Objects.equals(id(), result.carriageId())) {
            notify(unlinked ? label("previewDetach") : Component.translatable(result.messageKey(), result.count()), !result.success());
            if (!result.success()) stage.markDirty();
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
            if (groupOf(target) != null) {
                d.detachedEdit = true;
                notify(label("unlinkNote"), false);
            }
        } else if (hit.seat() != null) {
            select(Edit.seat(hit.cell(), hit.seat(), hit.seat()));
            openGroupMenu = groupOf(d.selected) != null;
        } else if (hit.sticker() != null) {
            StickerEntry flat = stage.pro().flatten(hit.sticker());
            if (flat == null) { warn("noProjection"); return; }
            select(Edit.sticker(hit.sticker(), flat));
            openGroupMenu = groupOf(d.selected) != null;
        } else return;
        rebuildAfterDrag = true;
    }

    @Override
    public void onTransform(Edit edit) {
        if (busy() || !draft().pasted.isEmpty() || draft().deleting || draft().dissolve || openGroupMenu) return;
        var d = draft();
        d.selected = edit;
        d.clearInput();
        changed(false);
        if (inspector != null && !rebuildAfterDrag) inspector.refresh(null);
    }

    @Override public boolean handlesEnabled() {
        var d = draft();
        return d.pasted.isEmpty() && !d.deleting && !d.dissolve && !busy() && !openGroupMenu
                && !(d.array.skip && d.plan.conflicts() > 0);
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

    private static void addCost(Map<Item,Integer> cost, FreePlaceConfig config, int quantity) {
        if (config == null) return;
        var id = config.model().itemId();
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()));
        cost.merge(item, quantity, Integer::sum);
    }

    /** A preview only. The server applies its own inventory check at commit time. */
    private Component shortage(ProDraft d) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.getAbilities().instabuild) return null;
        Map<Item,Integer> cost = new java.util.LinkedHashMap<>();
        for (var e : d.operations()) {
            addCost(cost, e.beforeSeat(), -1);
            addCost(cost, e.afterSeat(), 1);
        }
        for (var entry : cost.entrySet()) {
            int shortfall = entry.getValue() - player.getInventory().countItem(entry.getKey());
            if (shortfall > 0) return label("needMaterial", entry.getKey().getDescription(), shortfall);
        }
        return null;
    }

    private Component status() {
        ProDraft d = draft();
        if (d.sentAt != 0) return label("sending");
        if (openGroupMenu || pendingChoice) return label("pendingGroup");
        if (message != null && Util.getMillis() < messageUntil) return message;
        if (d.deleting) return label(d.group != null ? "deletingGroup" : "deleting", d.operations().size());
        if (d.dissolve) return label("keepParts");
        if (d.group != null && !groups.containsKey(d.group.id())) return label("server.stale");
        if (!d.invalid.isEmpty()) return label("invalid");
        if (d.endPick) return label("pickEnd");
        if (d.brush != null) return label(rack(d.brush) ? "pickRack" : seat(d.brush) ? "pickFloor" : "pickFace",
                name(d.brush));
        if (d.array.total() > ITrainsLayout.MAX_EDITS || d.plan.overLimit()
                || d.operations().size() > ITrainsLayout.MAX_EDITS) return label("limit");
        if (d.diff != null && d.diff.occupiedRack() != null) {
            return rackPosition(d.diff.occupiedRack());
        }
        if (d.diff != null && d.diff.incompatible()) return label("blocked");
        if (d.plan.conflicts() > 0 && !d.plan.reason().isBlank())
            return label(d.array.skip ? "skippedWhy" : "blockedWhy", d.plan.conflicts(), label(d.plan.reason()));
        if (d.plan.conflicts() > 0) return label(d.array.skip ? "skipped" : "conflicts",
                d.plan.conflicts(), d.plan.firstBlocked() + 1);
        if (editing()) {
            int n = d.plan.edits().size();
            if (d.detachedEdit) return label("unlinkNote");
            var missing = shortage(d);
            if (missing != null) return missing;
            if (d.array.joint() || d.plan.rackCount() > 0) {
                var summary = label("summary", d.plan.windowCount(), d.plan.seatCount(), d.plan.seats(),
                        d.plan.rackCount(), d.plan.rackCount() * 2);
                if (!d.plan.warning().isEmpty()) return label(d.plan.warning()).copy().append(" · ").append(summary);
                return summary;
            }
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
                groups = ProGroup.scan(layout);
                planning = null;
                d.hover = null;
                refreshPlan(d);
            }
            var group = d.group != null ? d.group : groupOf(d.selected);
            if ((openGroupMenu || pendingChoice && menu == null) && !rebuildAfterDrag) {
                openGroupMenu = false;
                pendingChoice = group != null;
                if (pendingChoice) groupMenu(group, d.selected);
            }
            if (d.brush != null) {
                var at = stage.isInsideViewport(mx, my) ? placement(stage.pro().pick(mx,my)) : null;
                // Keep the same preview IDs while the pointer stays on a snapped position.
                if (!Objects.equals(d.hover, at)) {
                    d.hover = at;
                    d.plan = layout.plan(at, d.array);
                }
            }
            List<Edit> shown = d.operations();
            stage.pro().configure(this, shown, d.flipU, d.flipV, d.plan.flipped(), d.pastedFlipV);
            stage.pro().highlight(group != null && !d.deleting && !d.dissolve && !d.detachedEdit
                    ? (d.group != null && d.reflow ? d.plan.edits() : group.members()) : List.of());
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
        apply.active = ready && !busy() && !placing() && (d.group == null || groups.containsKey(d.group.id()))
                && (d.deleting || d.dissolve || d.invalid.isEmpty() && d.plan.ready(d.array.skip)
                && d.operations().size() <= ITrainsLayout.MAX_EDITS && (d.diff == null || !d.diff.incompatible()));
        cancel.active = d.sentAt == 0 && (editing() || placing());
        apply.setMessage(d.saving != null ? label("save") : d.deleting ? label("delete")
                : d.dissolve ? label("dissolveShort") : d.diff != null && d.diff.occupiedRack() != null
                ? label("locateRack") : editing() ? label("apply", d.plan.edits().size()) : label("confirm"));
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

    private void chooseMenuAction(Runnable action) {
        menu = null;
        boolean selecting = pendingChoice;
        pendingChoice = false;
        if (action != null) action.run();
        else if (selecting) cancel();
    }

    @Override
    public boolean mouseClicked(ITrainsPaneContext ctx, double x, double y, int button) {
        if (gallery != null) { gallery.mouseClicked(x,y,button); return true; }
        if (menu != null) {
            Runnable action = button == 0 ? menu.click(x,y) : null;
            chooseMenuAction(action);
            return true;
        }
        if (stage.isInsideViewport(x, y)) {
            if (screen.getFocused() instanceof EditBox) screen.setFocused(null);
            if (button == 0 && (busy() || !draft().pasted.isEmpty() || draft().deleting
                    || draft().dissolve || draft().saving != null)) return true;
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
        if (draft().saving != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) { cancel(); return true; }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { savePattern(); return true; }
            return false;
        }
        if (gallery != null) { gallery.keyPressed(key, scan, mods); return true; }
        if (menu != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) chooseMenuAction(null);
            else {
                Runnable action = menu.key(key);
                if (action != null) chooseMenuAction(action);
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
        if (d.selected == null || d.deleting || d.dissolve || d.windowBatch()) return false;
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
