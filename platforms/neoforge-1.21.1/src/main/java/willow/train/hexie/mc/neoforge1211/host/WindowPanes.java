package willow.train.hexie.mc.neoforge1211.host;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.multiplayer.ClientLevel;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.WindowPaneEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.custom.client.WindowInteractionClient;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;
import willow.train.hexie.mc.neoforge1211.render.WindowTrackDepth;

/**
 * One insert per attachment, even where the frame crosses terrain, shells or FreePaint.
 * Carriage children inherit their interpolated body transform. Opening a parked train's
 * window does not require invalidating its published train snapshot.
 */
final class WindowPanes {
    private final Scene world = new Scene(null);
    private final Map<UUID, Scene> cars = new HashMap<>();
    private boolean worldDirty;
    private long revision;

    void worldChanged() { worldDirty = true; }

    /** Revisit missing tracks when the structural openings are published. Reuse valid tracks. */
    void openingsPublished() { world.snapshot = null; }

    /** An existing opening gets its own ghost insert. New placements still use the held-tool preview. */
    boolean previewWorld(StickerEntry entry) {
        Pane pane = world.panes.get(entry.id());
        if (pane == null || pane.track == null) return false;
        world.hover = pane.entry.window().motion().style() == entry.window().motion().style() ? null : entry;
        return true;
    }

    WindowTrackDepth depth(UUID car, UUID sticker) {
        var scene = car == null ? world : cars.get(car);
        var pane = scene == null ? null : scene.panes.get(sticker);
        return pane == null ? null : pane.track;
    }

    void clear(long frame, boolean hide) {
        world.clear(frame, hide);
        if (hide) cars.values().forEach(scene -> scene.clear(frame, true));
        cars.clear();
        worldDirty = true;
    }

    void collect(ClientLevel level, NeoForgeModelMeshCompiler compiler, long frame) {
        var all = StickerClientController.allWindows();
        var edit = StickerClientController.controller().liveOverride();
        if (worldDirty || world.snapshot != all || world.edit != edit) {
            world.snapshot = all;
            world.edit = edit;
            for (var entry : StickerClientController.visibleWindows()) {
                world.add(level, compiler, entry, worldDirty, frame);
            }
            world.retire(frame);
            worldDirty = false;
        }
        world.draw(level, compiler, frame);
        world.hover = null;
        for (var pose : NeoForgeConsistClientBridge.allCurrentPoses()) {
            var id = pose.carriageId();
            var snapshot = NeoForgeConsistClientBridge.attachmentsFor(id).orElse(null);
            if (snapshot == null || snapshot.attachments().isEmpty()) continue;
            var body = NeoForgeConsistClientBridge.clientBody(id).orElse(null);
            if (body == null) continue;
            var scene = cars.computeIfAbsent(id, Scene::new);
            scene.seen = frame;
            scene.sync(level, compiler, snapshot, body.layout().cells(), frame);
            scene.hover = StickerClientController.hoveredCarriageWindow(id);
            scene.draw(level, compiler, frame);
        }
        cars.values().removeIf(scene -> {
            if (scene.seen == frame) return false;
            scene.clear(frame, true);
            return true;
        });
    }

    private final class Scene {
        final UUID car;
        final Map<UUID, Pane> panes = new HashMap<>();
        Object snapshot;
        StickerEntry edit;
        StickerEntry hover;
        Map<Cell, BlockStateData> cells;
        long seen;

        Scene(UUID car) { this.car = car; }

        void sync(ClientLevel level, NeoForgeModelMeshCompiler compiler, CarriageAttachmentsMsg next,
                  Map<Cell, BlockStateData> layout, long frame) {
            boolean moved = cells != layout;
            if (snapshot == next && !moved) return;
            snapshot = next;
            cells = layout;
            for (var item : next.attachments()) {
                if (!(item.data().payload() instanceof StickerAttachmentPayload payload)
                        || payload.kind() != StickerAttachmentPayload.Kind.WINDOW) continue;
                var entry = StickerEntry.fromAttachmentPayload(payload).withAnchorCell(item.anchorCell());
                add(level, compiler, entry, moved, frame);
            }
            retire(frame);
        }

        void add(ClientLevel level, NeoForgeModelMeshCompiler compiler, StickerEntry entry, boolean refresh, long frame) {
            var pane = panes.computeIfAbsent(entry.id(), id -> new Pane(car, id));
            pane.seen = frame;
            boolean reuse = !refresh && pane.track != null && entry.equals(pane.entry);
            pane.entry = entry;
            if (reuse) return;
            pane.motion = null;
            pane.alternate = null;
            pane.track = WindowTrackDepth.sample(compiler, level, cells, entry);
            // A sticker packet can precede the block update that installs its wall.
            // Retry a missing first sample once after the client has applied that batch.
            pane.retryAt = pane.track == null && car == null ? level.getGameTime() + 2 : Long.MAX_VALUE;
            if (pane.track == null) pane.hide(frame);
        }

        void draw(ClientLevel level, NeoForgeModelMeshCompiler compiler, long frame) {
            for (var pane : panes.values()) {
                if (pane.track == null && level.getGameTime() >= pane.retryAt) {
                    pane.retryAt = Long.MAX_VALUE;
                    pane.track = WindowTrackDepth.sample(compiler, level, cells, pane.entry);
                }
                if (pane.track == null) continue;
                boolean preview = hover != null && hover.id().equals(pane.entry.id());
                var display = preview ? hover : pane.entry;
                var next = display.window().motion();
                if (!preview && display != edit && next.style() != WindowMotion.Style.SEALED) {
                    next = WindowInteractionClient.motion(car, display);
                }
                if (next.equals(pane.motion) && Objects.equals(pane.preview, preview ? display : null)) continue;
                pane.motion = next;
                pane.preview = preview ? display : null;
                var track = pane.track;
                // A conversion preserves all dimensions. Only the square and rounded outlines differ.
                // Keep the installed aperture for picking, leaning and immediate restoration on exit.
                if (preview && display.window().effectiveCornerRadius() != pane.entry.window().effectiveCornerRadius()) {
                    if (pane.alternate == null) {
                        var sampled = WindowTrackDepth.sample(compiler, level, cells, display);
                        pane.alternate = sampled != null ? sampled : new WindowTrackDepth(track.front(), track.back(), List.of());
                    }
                    track = pane.alternate;
                }
                var submission = pane.emitter.draw(frame, ++revision, display, next, track.center(),
                        track.aperture(), preview, (track.front() - track.back()) * .5);
                if (car == null) {
                    var cell = pane.entry.anchorCell();
                    submission = NeoForgeWorldRenderBridge.blockFrame(
                            net.minecraft.world.level.ChunkPos.asLong(cell.x() >> 4, cell.z() >> 4)).attach(submission);
                }
                HexieCore.renderer().submit(submission);
                pane.drawn = !submission.groups().isEmpty();
            }
        }

        void retire(long frame) {
            panes.values().removeIf(pane -> {
                if (pane.seen == frame) return false;
                pane.hide(frame);
                return true;
            });
        }

        void clear(long frame, boolean hide) {
            if (hide) panes.values().forEach(pane -> pane.hide(frame));
            panes.clear();
            snapshot = null;
            edit = null;
            hover = null;
        }
    }

    private static final class Pane {
        final WindowPaneEmitter emitter;
        StickerEntry entry;
        WindowTrackDepth track;
        WindowTrackDepth alternate;
        WindowMotion motion;
        long retryAt;
        long seen;
        boolean drawn;
        StickerEntry preview;

        Pane(UUID car, UUID id) { emitter = new WindowPaneEmitter(car, id); }

        void hide(long frame) {
            if (drawn) HexieCore.renderer().submit(emitter.hide(frame));
            drawn = false;
        }
    }
}
