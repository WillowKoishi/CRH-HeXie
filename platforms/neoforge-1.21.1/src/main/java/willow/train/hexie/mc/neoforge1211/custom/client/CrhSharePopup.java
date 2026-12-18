package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec.Design;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec.UnsupportedPanelTypeException;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage.SaveOutcome;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage.StoredEntry;

/** Local library and clipboard actions shared by the three .crhpanel dialogs. */
abstract class CrhSharePopup<D extends Design, E extends StoredEntry<D>> implements AutoCloseable {
    static final int VISIBLE_ROWS = 5;
    static final int ROW_H = 26;
    static final int WIDTH = 336;
    static final int HEIGHT = 270;
    final int x, y;
    private final Supplier<D> current;
    private final Consumer<D> onImport;
    private final Runnable onClose;
    private final Supplier<List<E>> scan;
    private boolean closed;

    String exportName;
    List<E> entries;
    int scrollRow;
    String feedbackMsg = "";
    boolean feedbackError;

    CrhSharePopup(int screenW, int screenH, String initialName, Supplier<D> current,
                  Consumer<D> onImport, Runnable onClose, Supplier<List<E>> scan) {
        x = Math.max(4, (screenW - WIDTH) / 2);
        y = Math.max(4, (screenH - HEIGHT) / 2);
        exportName = initialName == null ? "" : initialName.trim();
        this.current = current;
        this.onImport = onImport;
        this.onClose = onClose;
        this.scan = scan;
        refreshLibrary();
    }

    abstract D readFile(Path path) throws IOException;
    abstract D readCode(String code) throws IOException;
    abstract String writeCode(D design) throws IOException;
    abstract SaveOutcome writeFile(D design) throws IOException;
    abstract void renderContents(GuiGraphics gui, Font font, int mouseX, int mouseY);

    public abstract boolean mouseClicked(double mx, double my, int button);

    public final void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.flush();
        gui.pose().pushPose();
        try {
            gui.pose().translate(0f, 0f, 600f);
            renderContents(gui, font, mouseX, mouseY);
            gui.flush();
        } finally {
            gui.pose().popPose();
        }
    }

    final void refreshLibrary() {
        entries = scan.get();
        scrollRow = Math.clamp(scrollRow, 0, Math.max(0, entries.size() - VISIBLE_ROWS));
    }

    final void setFeedback(String message, boolean error) {
        feedbackMsg = message != null ? message : "";
        feedbackError = error;
    }

    final void delete(E entry) {
        if (CrhPanelStorage.deleteFile(entry.file())) {
            refreshLibrary();
            setFeedback(tr("gui.hexie.free_paint.share_deleted", entry.fileName()), false);
        }
    }

    final void exportCurrent() {
        try {
            SaveOutcome outcome = writeFile(current.get());
            refreshLibrary();
            setFeedback(exportedMessage(outcome), false);
        } catch (IOException | RuntimeException ex) {
            setFeedback(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()), true);
        }
    }

    String exportedMessage(SaveOutcome out) {
        return tr("gui.hexie.free_paint_roof.share_exported", out.file().getFileName().toString(), out.byteSize());
    }

    String copiedMessage(String code) {
        return tr("gui.hexie.free_paint_roof.share_code_copied", code.length());
    }

    final void copyCode(Path savedFile) {
        try {
            String code = savedFile != null ? CrhPanelStorage.exportFileShareCode(savedFile) : writeCode(current.get());
            var mc = Minecraft.getInstance();
            if (mc == null || mc.keyboardHandler == null) return;
            mc.keyboardHandler.setClipboard(code);
            setFeedback(copiedMessage(code), false);
        } catch (IOException | RuntimeException ex) {
            setFeedback(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()), true);
        }
    }

    final void pickFile() {
        CrhPanelStorage.openExternalPanelPickerAsync(this::importFile,
                error -> setFeedback(tr("gui.hexie.free_paint.share_import_fail", error), true));
    }

    final void importFile(Path file) {
        load(() -> readFile(file));
    }

    final void pasteCode() {
        load(() -> {
            var mc = Minecraft.getInstance();
            return readCode(mc != null && mc.keyboardHandler != null ? mc.keyboardHandler.getClipboard() : "");
        });
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read() throws IOException;
    }

    private void load(Reader<D> reader) {
        // A native picker can complete after this dialog was dismissed or replaced.
        if (closed) return;
        try {
            accept(reader.read());
        } catch (UnsupportedPanelTypeException ex) {
            setFeedback(tr("gui.hexie.free_paint.share_unsupported_type", ex.panelType().wireLabel()), true);
        } catch (IOException | RuntimeException ex) {
            setFeedback(tr("gui.hexie.free_paint.share_import_fail", ex.getMessage()), true);
        }
    }

    final void accept(D data) {
        if (closed) return;
        if (onImport != null) onImport.accept(data);
        close();
    }

    public boolean mouseScrolled(double delta) {
        int max = Math.max(0, entries.size() - VISIBLE_ROWS);
        scrollRow = Math.clamp(scrollRow + (delta > 0 ? -1 : 1), 0, max);
        return true;
    }

    public boolean charTyped(char codePoint) {
        return true;
    }

    public boolean keyPressed(int keyCode) {
        if (keyCode == 256) dismiss();
        return true;
    }

    final void dismiss() {
        if (closed) return;
        close();
        if (onClose != null) onClose.run();
    }

    @Override
    public final void close() {
        closed = true;
    }

    static boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
