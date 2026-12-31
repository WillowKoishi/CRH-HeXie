package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.custom.protocol.WindowProtocol;
import willow.train.hexie.custom.protocol.WindowProtocol.Target;
import willow.train.hexie.custom.sticker.StickerChunkIndex;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.consist.WindowLeanCamera;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Refines the host picker result. No additional mouse listener, body ray, or driving input session. */
public final class WindowInteractionClient implements NeoForgeRayPickClientHooks.AttachmentInput {
    record Hit(UUID carriage, StickerEntry entry, Vec point) {}
    private record CarIndex(CarriageAttachmentsMsg snapshot, StickerChunkIndex windows) {}
    private record Delta(Cell cell, long revision, WindowMotion motion) {}
    private static final Map<UUID, CarIndex> CARS = new HashMap<>();
    private static final Map<UUID, Delta> WORLD = new HashMap<>();
    private static final long HOLD_MS = 180;
    private static long sequence;
    private static Gesture gesture;

    private WindowInteractionClient() {}

    static void install() {
        NeoForgeRayPickClientHooks.setAttachmentInput(new WindowInteractionClient());
        CustomNetworkHandlers.setWindowReceiver(WindowInteractionClient::receive);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre e) -> tick(Minecraft.getInstance()));
    }

    static void clear() {
        CARS.clear();
        WORLD.clear();
        gesture = null;
        WindowLeanCamera.clear();
    }

    static void forgetChunk(ChunkPos pos) {
        WORLD.values().removeIf(d -> d.cell().x() >> 4 == pos.x && d.cell().z() >> 4 == pos.z);
    }

    private static StickerChunkIndex index(UUID car) {
        if (car == null) return StickerClientController.controller().index();
        var snapshot = NeoForgeConsistClientBridge.attachmentsFor(car).orElse(null);
        if (snapshot == null) return null;
        var cached = CARS.get(car);
        if (cached != null && cached.snapshot() == snapshot) return cached.windows();
        var windows = new StickerChunkIndex();
        for (var a : snapshot.attachments()) {
            if (a.data().payload() instanceof StickerAttachmentPayload p && p.kind() == StickerAttachmentPayload.Kind.WINDOW) {
                windows.put(StickerEntry.fromAttachmentPayload(p).withAnchorCell(a.anchorCell()));
            }
        }
        CARS.put(car, new CarIndex(snapshot, windows));
        return windows;
    }

    /** The renderer keeps its immutable frame snapshot while only these two travel values change. */
    public static WindowMotion motion(UUID car, StickerEntry entry) {
        var result = entry.window().motion();
        if (car == null) {
            var d = WORLD.get(entry.id());
            if (d != null && d.cell().equals(entry.anchorCell()) && d.revision() == entry.revision()) result = d.motion();
        } else {
            var idx = index(car);
            var e = idx == null ? null : idx.findExact(entry.anchorCell(), entry.facing()).orElse(null);
            if (e != null && e.id().equals(entry.id()) && e.revision() == entry.revision()) result = e.window().motion();
        }
        Gesture g = gesture;
        if (g != null && g.dragging && g.target.id().equals(entry.id()) && Objects.equals(car, g.target.carriage())
                && entry.revision() == g.target.revision()) result = result.withOpening(g.outer, g.value);
        return result;
    }

    public static StickerEntry lookup(UUID car, StickerEntry original) {
        var idx = index(car);
        var e = idx == null ? null : idx.findExact(original.anchorCell(), original.facing()).orElse(null);
        if (e == null || e.mode() != StickerMode.WINDOW || !original.id().equals(e.id())) return null;
        return WindowMechanics.withMotion(e, motion(car, e));
    }

    private static void receive(WindowProtocol.Opening update) {
        var mc = Minecraft.getInstance();
        Target t = update.target();
        if (mc.level == null || !mc.level.dimension().location().toString().equals(t.dimension())) return;
        var idx = index(t.carriage());
        var e = idx == null ? null : idx.findExact(t.cell(), t.face()).orElse(null);
        if (e == null || e.mode() != StickerMode.WINDOW || !e.id().equals(t.id()) || e.revision() != t.revision()) return;
        var m = e.window().motion().withOpening(false, update.inner()).withOpening(true, update.outer());
        if (t.carriage() == null) WORLD.put(t.id(), new Delta(t.cell(), t.revision(), m));
        else idx.put(WindowMechanics.withMotion(e, m));
        if (update.busy() && gesture != null && t.equals(gesture.target) && update.sequence() >= gesture.firstSequence) {
            gesture = null;
            if (mc.player != null) mc.player.displayClientMessage(label("busy"), true);
        }
    }

    static StickerEntry at(UUID car, Cell cell, Face face, Vec point) {
        var idx = index(car);
        if (idx == null || point == null || !idx.hasAnyWindows()) return null;
        // Oversize side panel models may belong to a neighbour below the struck point.
        Cell surface = new Cell(face.dx() != 0 ? cell.x() : Mth.floor(point.x()),
                face.dy() != 0 ? cell.y() : Mth.floor(point.y()), face.dz() != 0 ? cell.z() : Mth.floor(point.z()));
        var entry = matching(idx, surface, face, point);
        if (entry == null && !surface.equals(cell)) entry = matching(idx, cell, face, point);
        return entry == null ? null : WindowMechanics.withMotion(entry, motion(car, entry));
    }

    private static StickerEntry matching(StickerChunkIndex idx, Cell cell, Face face, Vec point) {
        StickerEntry otherSide = null;
        for (var entry : idx.entriesAffecting(cell)) {
            if (entry.mode() != StickerMode.WINDOW || !WindowMechanics.contains(entry, point)) continue;
            if (entry.facing() == face) return entry;
            if (entry.facing() == face.opposite()) otherSide = entry;
        }
        return otherSide;
    }

    static Hit pointed(Minecraft mc) {
        var picker = ClientRayPicker.current(mc);
        if (picker.consoleHit() != null) return null;
        var carHit = picker.carriageHit();
        if (carHit != null) {
            var entry = at(carHit.carriageId(), carHit.localCell(), carHit.hitFace(), carHit.localPoint());
            return entry == null ? null : new Hit(carHit.carriageId(), entry, carHit.localPoint());
        }
        var block = picker.worldBlock();
        if (block == null) return null;
        var p = block.getLocation();
        var point = new Vec(p.x, p.y, p.z);
        var entry = at(null, NeoForgeLevelBlockSpace.toCell(block.getBlockPos()),
                NeoForgeLevelBlockSpace.toFace(block.getDirection()), point);
        return entry == null ? null : new Hit(null, entry, point);
    }

    private static boolean ready(Minecraft mc) {
        return NeoForgeRayPickClientHooks.isGameplayActive(mc) && !NeoForgeRayPickClientHooks.isInputBlocked(mc)
                && !NeoForgeRayPickClientHooks.captureSession().isCapturing()
                && mc.player.getMainHandItem().isEmpty() && mc.player.getOffhandItem().isEmpty()
                && !mc.player.isSleeping() && mc.getCameraEntity() == mc.player;
    }

    @Override public boolean active() { return gesture != null || WindowLeanCamera.active(); }

    @Override public boolean button(Minecraft mc, int button, boolean pressed) {
        if (WindowLeanCamera.active() && mc.screen == null) {
            if (pressed && button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) WindowLeanCamera.exit();
            return button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    || button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_RIGHT) return false;
        if (!pressed && gesture != null) {
            var g = gesture;
            gesture = null;
            if (!ready(mc)) return true;
            var current = lookup(g.hit.carriage(), g.hit.entry());
            if (current == null || current.revision() != g.target.revision()) return true;
            if (g.dragging) g.send(true);
            else if (!g.held() && WindowMechanics.canLean(current.window())) {
                WindowLeanCamera.begin(g.hit.carriage(), current);
            }
            return true;
        }
        if (!pressed || !ready(mc)) return false;
        Hit hit = pointed(mc);
        if (hit == null || hit.entry().window().motion().style() == Style.SEALED) return false;
        gesture = new Gesture(mc, hit);
        return true;
    }

    @Override public boolean scroll(double delta) {
        var g = gesture;
        if (g == null) return WindowLeanCamera.active();
        if (g.hit.entry().window().motion().style() == Style.DOUBLE_LIFT && delta != 0) {
            long tick = Minecraft.getInstance().level.getGameTime();
            if (tick == g.wheelTick) return true;
            g.wheelTick = tick;
            // Read both leaves before retargeting the local drag prediction.
            var current = lookup(g.hit.carriage(), g.hit.entry());
            if (current == null || current.revision() != g.target.revision()) { gesture = null; return true; }
            if (g.dragging) g.send(true);
            g.outer = !g.outer;
            var m = current.window().motion();
            g.value = g.outer ? m.outer() : m.inner();
            g.dragging = true;
            g.send(false);
        }
        return true;
    }

    /** Minecraft has already applied sensitivity to this delta. Keep vanilla look untouched. */
    @Override public boolean dragLook(double horizontal, double vertical) {
        var g = gesture;
        if (g == null) return false;
        var mc = Minecraft.getInstance();
        if (mc.options.invertYMouse().get()) vertical = -vertical;
        if (!g.dragging) {
            g.pending += vertical;
            if (Math.abs(g.pending) < 4 && !g.held()) return true;
            g.dragging = true;
            vertical = g.pending;
        }
        g.value = Mth.clamp(g.value + (float) (vertical / 160 * (g.down ? 1 : -1)), 0, 1);
        return true;
    }

    private static void tick(Minecraft mc) {
        WindowLeanCamera.tick(WindowInteractionClient::lookup);
        if (mc.level == null || mc.player == null) return;
        StickerClientController.selectWindowTool(mc.player);
        if (!CARS.isEmpty() && mc.level.getGameTime() % 100 == 0) {
            CARS.keySet().removeIf(id -> NeoForgeConsistClientBridge.latestCarriagePose(id).isEmpty());
        }
        Gesture g = gesture;
        if (g == null) return;
        var live = lookup(g.hit.carriage(), g.hit.entry());
        if (!ready(mc) || live == null || live.revision() != g.target.revision() || !g.inReach(mc)
                || !g.target.dimension().equals(mc.level.dimension().location().toString())
                || GLFW.glfwGetMouseButton(mc.getWindow().getWindow(), GLFW.GLFW_MOUSE_BUTTON_RIGHT) != GLFW.GLFW_PRESS) {
            gesture = null;
            return;
        }
        if (g.held()) g.dragging = true;
        if (g.dragging && (g.value != g.sent || ++g.idle >= 8)) g.send(false);
    }

    private static final class Gesture {
        final Hit hit;
        final Target target;
        final boolean down;
        final long start = Util.getMillis(), firstSequence = sequence + 1;
        long wheelTick = Long.MIN_VALUE;
        boolean outer, dragging;
        double pending;
        float value, sent = -1;
        int idle;

        Gesture(Minecraft mc, Hit hit) {
            this.hit = hit;
            var e = hit.entry();
            var m = e.window().motion();
            target = new Target(mc.level.dimension().location().toString(), hit.carriage(), e.id(),
                    e.anchorCell(), e.facing(), e.revision());
            down = (m.style() == Style.INWARD_TILT) != m.reversed();
            outer = WindowMechanics.pickOuter(e, hit.point());
            value = outer ? m.outer() : m.inner();
        }

        boolean held() { return Util.getMillis() - start >= HOLD_MS; }

        boolean inReach(Minecraft mc) {
            float partial = ClientRayPicker.partialTick(mc);
            Vec point = hit.point();
            if (hit.carriage() != null) {
                var pose = NeoForgeConsistClientBridge.interpolatedSpatialPose(hit.carriage(), partial).orElse(null);
                if (pose == null) return false;
                point = pose.transform(point);
            }
            return ClientRayPicker.eye(mc, partial).distanceToSqr(point.x(), point.y(), point.z()) <= 36;
        }

        void send(boolean release) {
            sent = value;
            idle = 0;
            CustomNetworkHandlers.sendWindowDrag(new WindowProtocol.Drag(target, outer, value, hit.point(),
                    ++sequence, release));
        }
    }

    static Component label(String key) {
        return Component.translatable("hud.hexie.window." + key);
    }

    static boolean draw(Minecraft mc, GuiGraphics gui) {
        if (mc.options.hideGui || NeoForgeRayPickClientHooks.captureSession().isCapturing()) return false;
        if (WindowLeanCamera.active()) {
            WindowHud.lean(mc, gui, WindowLeanCamera.extendsLeft());
            return true;
        }
        Gesture g = gesture;
        if (g != null && g.dragging) {
            WindowHud.slider(mc, gui, g.hit.entry().window().motion(), g.outer, g.down, g.value);
            return true;
        }
        boolean tool = StickerClientController.heldMode(mc.player) == StickerMode.WINDOW;
        if (!tool && !ready(mc)) return false;
        Hit hit = g == null ? pointed(mc) : g.hit;
        if (hit == null) return false;
        if (tool) {
            if (StickerClientController.converted(hit.entry()) == hit.entry()) return false;
            WindowHud.hint(mc, gui, label("change"));
            return true;
        }
        var m = hit.entry().window().motion();
        if (m.style() == Style.SEALED) return false;
        WindowHud.hover(mc, gui, m, WindowLeanCamera.canBegin(hit.carriage(), hit.entry()));
        return true;
    }
}
