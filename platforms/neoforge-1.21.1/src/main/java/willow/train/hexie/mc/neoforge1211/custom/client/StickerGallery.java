package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.asset.CustomClientAssetManager.RgbaImage;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerToolState;
import willow.train.hexie.custom.sticker.StickerToolState.ImageLoadResult;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;

/** Modal shared by the sticker tool and iTrains. The host screen and its server session stay open. */
public final class StickerGallery implements AutoCloseable {
    private static final int HEADER = 26, FOOTER = 30, GAP = 8;
    private static final int IMPORT_W = 80, ARROW_W = 26;
    private static final String PREFIX = "gui.hexie.sticker.gallery.";
    private final Minecraft mc = Minecraft.getInstance();
    private final Screen owner = mc.screen;
    private final Consumer<DecalParams> onPick;
    private final Runnable onClose;
    private final Map<String, Thumb> thumbnails = new HashMap<>();
    private List<String> hashes = List.of();
    private int left, top, width, height, columns, cellW, cellH, perPage;
    private int page, selected = -1;
    private boolean loading, closed;
    private long waitingUntil;
    private String failure = "";

    private record Thumb(ResourceLocation texture, int width, int height) {}

    public StickerGallery(Consumer<DecalParams> onPick, Runnable onClose) {
        this.onPick = onPick;
        this.onClose = onClose;
        layout();
    }

    /** Imported files are local until confirmation. The server's list contains only stored images. */
    public static boolean isMine(String hash) {
        return CustomNetworkHandlers.isLocalSticker(hash);
    }

    public static boolean ensureUploaded(String hash) {
        if (!isMine(hash)) return false;
        if (CustomNetworkHandlers.uploadedStickers().contains(hash)
                || StickerClientController.toolState().isHashUploaded(hash)) return true;
        byte[] png = CustomClientAssetCache.getCachedBlob(hash);
        return png != null && CustomNetworkHandlers.sendAssetUpload(AssetKind.STICKER_PNG, hash, png);
    }

    private void layout() {
        int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
        width = Math.min(480, w - 20);
        height = Math.min(328, h - 20);
        left = (w - width) / 2;
        top = (h - height) / 2;
        columns = Math.max(1, (width - 2 * GAP) / 78);
        int rows = Math.max(1, (height - HEADER - FOOTER - 2 * GAP) / 66);
        cellW = (width - 2 * GAP) / columns;
        cellH = (height - HEADER - FOOTER - 2 * GAP) / rows;
        List<String> uploaded = CustomNetworkHandlers.uploadedStickers();
        if (perPage != rows * columns || hashes != uploaded) {
            perPage = rows * columns;
            hashes = uploaded;
            turnTo(page);
        }
    }

    private int pages() {
        return Math.max(1, Math.ceilDiv(hashes.size(), perPage));
    }

    private void turnTo(int target) {
        releaseThumbnails();
        page = Math.clamp(target, 0, pages() - 1);
        selected = -1;
        waitingUntil = 0;
        failure = "";
    }

    public void render(GuiGraphics gui, int mouseX, int mouseY) {
        if (closed) return;
        layout();
        Font font = mc.font;
        int right = left + width, bottom = top + height;
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 370);
        gui.fill(0, 0, gui.guiWidth(), gui.guiHeight(), 0x77304355);
        AquaTheme.drawWindowFrame(gui, left, top, width, height, HEADER, 0, FOOTER);
        AquaTheme.drawCloseOrb(gui, left + 9, top + 9, over(mouseX, mouseY, left + 6, top + 6, 14, 14));
        AquaTheme.drawTextCentered(gui, font, text("title") + "  (" + hashes.size() + ")",
                left + width / 2, top + 8, AquaTheme.TEXT_PRIMARY);
        if (hashes.isEmpty()) {
            int mid = top + height / 2;
            AquaTheme.drawTextCentered(gui, font, text("empty"), left + width / 2, mid - 14, AquaTheme.TEXT_HEADER_NAVY);
            AquaTheme.drawTextCentered(gui, font, text("hint"), left + width / 2, mid + 3, AquaTheme.TEXT_SECONDARY);
        }
        int hovered = indexAt(mouseX, mouseY);
        for (int j = 0; j < perPage && page * perPage + j < hashes.size(); j++) {
            int index = page * perPage + j;
            int x = left + GAP + (j % columns) * cellW;
            int y = top + HEADER + GAP + (j / columns) * cellH;
            drawThumb(gui, font, hashes.get(index), x, y, index == hovered || index == selected);
        }
        int y = bottom - FOOTER + 6;
        int prev = right - GAP - 100;
        int next = right - GAP - ARROW_W;
        AquaTheme.drawAquaPill(gui, font, left + GAP, y, IMPORT_W, 18, text("import"),
                over(mouseX, mouseY, left + GAP, y, IMPORT_W, 18), false, true);
        if (pages() > 1) {
            pill(gui, prev, y, "<", page > 0, mouseX, mouseY);
            pill(gui, next, y, ">", page + 1 < pages(), mouseX, mouseY);
            AquaTheme.drawTextCentered(gui, font, (page + 1) + "/" + pages(), prev + 50, y + 4, AquaTheme.TEXT_PRIMARY);
        }
        String status = loading || waitingUntil != 0 ? text("loading")
                : !failure.isEmpty() ? failure : text(hashes.isEmpty() ? "source" : "use");
        int x = left + GAP + IMPORT_W + 8;
        int space = (pages() > 1 ? prev : right) - x - 8;
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, status, space), x, y + 4,
                failure.isEmpty() ? AquaTheme.TEXT_SECONDARY : AquaTheme.AQUA_RED);
        gui.pose().popPose();
        // A click on a thumbnail that is still arriving should work without a second click.
        if (waitingUntil != 0) {
            if (thumbnails.containsKey(hashes.get(selected))) choose(selected);
            else if (Util.getMillis() >= waitingUntil) {
                waitingUntil = 0;
                failure = text("failure");
            }
        }
    }

    private void pill(GuiGraphics gui, int x, int y, String label, boolean enabled, int mx, int my) {
        AquaTheme.drawAquaPill(gui, mc.font, x, y, ARROW_W, 18, label,
                enabled && over(mx, my, x, y, ARROW_W, 18), false, false);
        if (!enabled) gui.fill(x, y, x + ARROW_W, y + 18, 0x99D7DFE8);
    }

    private void drawThumb(GuiGraphics gui, Font font, String hash, int x, int y, boolean highlight) {
        int w = cellW - 4, h = cellH - 4;
        gui.fill(x, y, x + w, y + h, highlight ? 0xFFE0EDFF : 0xFFFAFBFD);
        gui.renderOutline(x, y, w, h, highlight ? AquaTheme.AQUA_BLUE : 0xFFB8C6D8);
        Thumb thumb = thumbnails.get(hash);
        if (thumb == null) {
            // File I/O, decoding and missing-asset requests go through the existing asynchronous cache.
            RgbaImage image = CustomClientAssetCache.manager().stickerForRender(hash);
            if (image == null) {
                AquaTheme.drawTextCentered(gui, font, "…", x + w / 2, y + h / 2 - 4, AquaTheme.TEXT_SECONDARY);
                return;
            }
            thumb = thumbnail(hash, image);
            thumbnails.put(hash, thumb);
        }
        float fit = Math.min((w - 10f) / thumb.width, (h - 21f) / thumb.height);
        int drawW = Math.max(1, Math.round(fit * thumb.width));
        int drawH = Math.max(1, Math.round(fit * thumb.height));
        int tx = x + (w - drawW) / 2, ty = y + (h - 13 - drawH) / 2;
        gui.fill(tx, ty, tx + drawW, ty + drawH, 0xFFADB6C3);
        RenderSystem.enableBlend();
        gui.blit(thumb.texture(), tx, ty, 0, 0, drawW, drawH, drawW, drawH);
        RenderSystem.disableBlend();
        AquaTheme.drawTextCentered(gui, font, thumb.width + " × " + thumb.height,
                x + w / 2, y + h - 13, highlight ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_SECONDARY);
    }

    // Keep only one page of small previews in GPU memory, even for very large source textures.
    private static Thumb thumbnail(String hash, RgbaImage image) {
        double scale = Math.min(1, 144.0 / Math.max(image.width(), image.height()));
        int w = Math.max(1, (int) Math.round(image.width() * scale));
        int h = Math.max(1, (int) Math.round(image.height() * scale));
        byte[] rgba = new byte[4 * w * h];
        for (int y = 0; y < h; y++) {
            int row = (int) ((y + .5) * image.height() / h) * image.width();
            for (int x = 0; x < w; x++) {
                int col = (int) ((x + .5) * image.width() / w);
                System.arraycopy(image.rgba(), (row + col) * 4, rgba, (y * w + x) * 4, 4);
            }
        }
        var texture = CarriageFlowPreview.registerRgbaTexture("my_sticker_" + hash, w, h, rgba);
        return new Thumb(texture, image.width(), image.height());
    }

    private static boolean over(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    private int indexAt(double mx, double my) {
        int x = left + GAP, y = top + HEADER + GAP;
        if (!over(mx, my, x, y, cellW * columns, cellH * (perPage / columns))) return -1;
        int index = page * perPage + (int) ((my - y) / cellH) * columns + (int) ((mx - x) / cellW);
        return index < hashes.size() ? index : -1;
    }

    public boolean mouseClicked(double x, double y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return true;
        int barY = top + height - FOOTER + 6;
        if (over(x, y, left + 6, top + 6, 14, 14)) close();
        else if (over(x, y, left + GAP, barY, IMPORT_W, 18)) browse();
        else if (pages() > 1 && over(x, y, left + width - GAP - 100, barY, ARROW_W, 18)) turnTo(page - 1);
        else if (pages() > 1 && over(x, y, left + width - GAP - ARROW_W, barY, ARROW_W, 18)) turnTo(page + 1);
        else choose(indexAt(x, y));
        return true;
    }

    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical != 0 && pages() > 1) turnTo(page + (vertical < 0 ? 1 : -1));
        return true;
    }

    public boolean keyPressed(int key, int scan, int mods) {
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> close();
            case GLFW.GLFW_KEY_PAGE_UP -> turnTo(page - 1);
            case GLFW.GLFW_KEY_PAGE_DOWN -> turnTo(page + 1);
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (selected < 0) browse();
                else choose(selected);
            }
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> {
                if (hashes.isEmpty()) break;
                int delta = switch (key) {
                    case GLFW.GLFW_KEY_LEFT -> -1;
                    case GLFW.GLFW_KEY_RIGHT -> 1;
                    case GLFW.GLFW_KEY_UP -> -columns;
                    default -> columns;
                };
                int target = selected < 0 ? page * perPage : Math.clamp(selected + delta, 0, hashes.size() - 1);
                if (target / perPage != page) turnTo(target / perPage);
                waitingUntil = 0;
                selected = target;
            }
        }
        return true;
    }

    private void browse() {
        if (closed || loading) return;
        waitingUntil = 0;
        loading = true;
        failure = "";
        StickerModeScreen.pickFile(path -> {
            if (path == null || closed) {
                loading = false;
                return;
            }
            load(() -> new StickerToolState().loadLocalImagePath(path,
                    (hash, png) -> CustomClientAssetCache.putLocalBlob(AssetKind.STICKER_PNG, hash, png)));
        }, () -> {
            loading = false;
            failure = Component.translatable("gui.hexie.sticker.file_dialog_failed").getString();
        });
    }

    private void choose(int index) {
        if (closed || loading || index < 0 || index >= hashes.size()) return;
        selected = index;
        String hash = hashes.get(index);
        Thumb thumb = thumbnails.get(hash);
        failure = "";
        waitingUntil = thumb == null ? Util.getMillis() + 15_000 : 0;
        if (thumb == null) return;
        loading = true;
        load(() -> {
            byte[] bytes = CustomClientAssetCache.manager().getVerifiedStickerBlob(hash);
            if (bytes == null) return ImageLoadResult.error(PREFIX + "failure");
            String label = hash.substring(0, 8) + " (" + thumb.width + "×" + thumb.height + ")";
            return ImageLoadResult.ok(hash, bytes, thumb.width, thumb.height, label);
        });
    }

    private void load(Supplier<ImageLoadResult> task) {
        CompletableFuture.supplyAsync(task, Util.ioPool()).whenCompleteAsync((result, error) -> {
            if (closed || mc.screen != owner) return;
            loading = false;
            if (error != null || result == null || result.failed()) {
                failure = result == null ? text("failure")
                        : Component.translatable(result.messageKey(), result.messageArg()).getString();
                return;
            }
            CustomNetworkHandlers.rememberLocalSticker(result.hash());
            var state = StickerClientController.toolState();
            state.selectLoadedImage(result);
            DecalParams image = state.localDecalParams();
            close();
            onPick.accept(image);
        }, mc);
    }

    private static String text(String key) {
        return Component.translatable(PREFIX + key).getString();
    }

    private void releaseThumbnails() {
        for (var thumb : thumbnails.values()) mc.getTextureManager().release(thumb.texture());
        thumbnails.clear();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        releaseThumbnails();
        onClose.run();
    }
}
