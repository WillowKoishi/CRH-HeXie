package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.WindowEditMerge;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;

/** Local coordinates belong to a running carriage. Do not start the static world editor for them. */
final class CarriageWindowScreen extends WindowPanelScreen {
    private static final int SYNC_TIMEOUT_TICKS = 80;
    private static final Component STALE = Component.translatable("gui.hexie.itrains.pro.server.stale");
    private static final Component SAVING = Component.translatable(StickerEditorController.KEY_APPLY_VALUES).append("…");
    private final UUID carriage;
    private final WindowParams previous;
    private StickerEntry original;
    private StickerEntry pending;
    private WindowParams queued;
    private int waiting;
    private boolean closeAfterSave;
    private Component failure;

    CarriageWindowScreen(UUID carriage, StickerEntry entry) {
        super(Component.translatable(StickerEditorController.KEY_EDITOR_TITLE), true, true);
        this.carriage = carriage;
        original = entry;
        var state = StickerClientController.toolState();
        previous = state.windowParams();
        state.setWindowParams(entry.window());
    }

    @Override protected void init() { buildWindowPanel(); }

    @Override protected void previewWindow() {
        failure = null;
        closeAfterSave = false;
    }

    @Override protected void applyWindow() {
        submit(StickerClientController.toolState().windowParams());
    }

    private void submit(WindowParams desired) {
        failure = null;
        if (pending != null) {
            queued = desired;
            return;
        }
        if (original.window().equals(desired)) {
            if (closeAfterSave) super.onClose();
            return;
        }
        var live = WindowInteractionClient.lookup(carriage, original);
        if (!WindowEditMerge.sameStructure(original, live)) {
            fail(STALE);
            return;
        }
        var player = minecraft.player;
        if (player == null || !player.mayBuild() || player.isSpectator()
                || StickerClientController.heldMode(player) != StickerMode.WINDOW) {
            fail(Component.translatable("gui.hexie.itrains.pro.server.denied"));
            return;
        }
        var tool = NeoForgeCustomRegistries.windowItem(desired.motion().style());
        if (!player.isCreative() && !player.getOffhandItem().is(tool)
                && player.getInventory().items.stream().noneMatch(stack -> stack.is(tool))) {
            fail(Component.translatable("gui.hexie.sticker.window.missing", tool.getDescription()));
            return;
        }
        // Remember the form values separately from concurrently moved sashes in the outgoing packet.
        pending = original.withWindow(desired);
        waiting = 0;
        CustomNetworkHandlers.sendCarriageStickerUpsert(carriage,
                WindowEditMerge.mergeOpenings(original, live, pending), null);
    }

    @Override public void tick() {
        super.tick();
        if (pending == null) return;
        // Upserts have no separate acknowledgement. The authoritative attachment snapshot
        // must contain our new revision and geometry before another edit can build on it.
        var live = WindowInteractionClient.lookup(carriage, original);
        if (WindowEditMerge.sameStructure(pending, live)) {
            original = pending;
            pending = null;
            if (queued != null) {
                var next = queued;
                queued = null;
                submit(next);
            } else if (closeAfterSave) {
                super.onClose();
            }
        } else if (live != null && !WindowEditMerge.sameStructure(original, live)) {
            fail(STALE);
        } else if (++waiting >= SYNC_TIMEOUT_TICKS) {
            fail(live == null ? STALE : Component.translatable("gui.hexie.itrains.pro.server.failed"));
        }
    }

    private void fail(Component message) {
        pending = null;
        queued = null;
        closeAfterSave = false;
        failure = message.copy().append("  ·  ").append(Component.translatable("gui.hexie.itrains.pro.cancelTip"));
    }

    @Override public void render(GuiGraphics gui, int mx, int my, float partialTick) {
        super.render(gui, mx, my, partialTick);
        if (pickingColor() || failure == null && (pending == null || waiting < 6)) return;
        var text = (failure != null ? failure : SAVING).getString();
        int w = Math.min(width - 12, AquaTheme.textWidth(font, text) + 16);
        int left = (width - w) / 2;
        AquaTheme.drawItunesLcd(gui, left, 2, w, 18);
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, text, w - 16), left + 8, 7,
                failure == null ? AquaTheme.TEXT_PRIMARY : AquaTheme.AQUA_RED);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (failure != null && key == GLFW.GLFW_KEY_ESCAPE && !pickingColor()) {
            super.onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public void onClose() {
        closeAfterSave = true;
        applyWindow();
    }

    @Override public void removed() {
        StickerClientController.toolState().setWindowParams(previous);
        super.removed();
    }

    @Override public boolean isPauseScreen() { return false; }
}
