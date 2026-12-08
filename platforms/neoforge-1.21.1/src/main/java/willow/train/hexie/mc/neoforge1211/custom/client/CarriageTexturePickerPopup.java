package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.HexieCore;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.custom.paint.ImageCropResampler;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/**
 * Thin NeoForge 1.21.1 modal popup allowing players to browse/search existing HeXie carriage panel
 * blocks and extract their primary face texture directly into the Free Paint canvas as a base livery.
 *
 * <p>Delegates catalog legacy carriage name resolution to {@code :core} {@link CreativeCatalog} and
 * ABGR-to-ARGB / nearest-neighbor resampling math to {@code :core} {@link ImageCropResampler}.</p>
 */
final class CarriageTexturePickerPopup {
    record PanelCandidate(ResourceLocation blockId, String displayName, ItemStack icon, Block block) {}

    private static final int COLS = 6;
    private static final int CELL = 34;

    private static volatile CreativeCatalog cachedCatalog;

    private final int x, y, width, height;
    private final int targetSize;
    private final Consumer<int[]> onExtracted;
    private final Runnable onClose;
    private final List<PanelCandidate> allCandidates;
    private final List<PanelCandidate> filtered = new ArrayList<>();
    private String searchQuery = "";
    private int scrollRow = 0;

    CarriageTexturePickerPopup(int screenW, int screenH, int targetSize,
                               Consumer<int[]> onExtracted, Runnable onClose) {
        this.width = 252;
        this.height = 218;
        this.x = Math.max(8, (screenW - width) / 2);
        this.y = Math.max(8, (screenH - height) / 2);
        this.targetSize = targetSize;
        this.onExtracted = onExtracted;
        this.onClose = onClose;
        this.allCandidates = scanCarriagePanels();
        applyFilter();
    }

    private static List<String> legacyCreativeNames() {
        try {
            CreativeCatalog catalog = cachedCatalog;
            if (catalog == null) {
                ModList modList = ModList.get();
                catalog = CreativeCatalog.loadFromClasspath(modList != null ? modList::isLoaded : id -> false);
                cachedCatalog = catalog;
            }
            return catalog.legacyCreativeNames();
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Failed to load :core CreativeCatalog legacy names", ex);
            return List.of();
        }
    }

    private static List<PanelCandidate> scanCarriagePanels() {
        Map<ResourceLocation, PanelCandidate> found = new LinkedHashMap<>();
        // Scan all registered HeXie panel/carbody blocks first (matching original CarriageTexturePickerPopup)
        for (ResourceLocation id : BuiltInRegistries.BLOCK.keySet()) {
            if (!HexieCore.MOD_ID.equals(id.getNamespace())) continue;
            String path = id.getPath();
            if (path.contains("free_paint") || path.contains("free_place") || path.contains("member")) continue;
            if (!(path.contains("panel") || path.contains("wall") || path.contains("carriage")
                    || path.contains("carport") || path.contains("door") || path.contains("skirt")
                    || path.contains("window") || path.contains("end_face") || path.contains("roof")
                    || path.contains("crh") || path.contains("cr200j") || path.contains("25")
                    || path.startsWith("yz_") || path.startsWith("yw_") || path.startsWith("ss7d_")
                    || path.startsWith("df11g_") || path.startsWith("qj_"))) {
                continue;
            }
            Block block = BuiltInRegistries.BLOCK.get(id);
            Item item = block.asItem();
            ItemStack stack = new ItemStack(item);
            if (stack.isEmpty()) continue;
            found.put(id, new PanelCandidate(id, stack.getHoverName().getString(), stack, block));
        }
        // Also ensure all legacy creative catalog BlockItems are included (yz_*, yw_*, ss7d_*, df11g_*, qj_*, etc.)
        for (String name : legacyCreativeNames()) {
            if (name == null || name.isBlank()) continue;
            if (name.contains("free_paint") || name.contains("free_place") || name.contains("member")) continue;
            ResourceLocation id = name.indexOf(':') >= 0
                    ? ResourceLocation.tryParse(name)
                    : ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, name);
            if (id == null || found.containsKey(id) || !BuiltInRegistries.ITEM.containsKey(id)) continue;
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item instanceof BlockItem bi) {
                ItemStack stack = new ItemStack(item);
                if (!stack.isEmpty()) {
                    found.put(id, new PanelCandidate(id, stack.getHoverName().getString(), stack, bi.getBlock()));
                }
            }
        }
        List<PanelCandidate> out = new ArrayList<>(found.values());
        out.sort(Comparator.comparing(PanelCandidate::displayName));
        return out;
    }

    private void applyFilter() {
        filtered.clear();
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        for (PanelCandidate c : allCandidates) {
            if (q.isEmpty()
                    || c.displayName.toLowerCase(Locale.ROOT).contains(q)
                    || c.blockId.getPath().toLowerCase(Locale.ROOT).contains(q)) {
                filtered.add(c);
            }
        }
        scrollRow = 0;
    }

    void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.flush();
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 600.0f);

        gui.fill(x - 4, y - 4, x + width + 4, y + height + 4, 0x88000000);
        gui.fill(x, y, x + width, y + height, AquaTheme.WINDOW_BG_A);
        gui.fillGradient(x, y, x + width, y + 20, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        gui.renderOutline(x, y, width, height, AquaTheme.BORDER_OUTER);

        AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.free_paint.extract_title"),
                x + 8, y + 6, AquaTheme.TEXT_PRIMARY);
        int cx = x + width - 18, cy = y + 3;
        boolean closeHover = mouseX >= cx && mouseX < cx + 14 && mouseY >= cy && mouseY < cy + 14;
        gui.fill(cx, cy, cx + 14, cy + 14, closeHover ? 0xFFE05A5A : 0xFFCBD2DC);
        gui.renderOutline(cx, cy, 14, 14, AquaTheme.BORDER_OUTER);
        AquaTheme.drawTextCentered(gui, font, "X", cx + 7, cy + 3, closeHover ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);

        int sx = x + 8, sy = y + 25, sw = width - 16, sh = 16;
        gui.fill(sx, sy, sx + sw, sy + sh, 0xFFFFFFFF);
        gui.renderOutline(sx, sy, sw, sh, AquaTheme.BORDER_INNER);
        String displaySearch = searchQuery.isEmpty()
                ? Component.translatable("gui.hexie.free_paint.search_hint").getString()
                : searchQuery + "_";
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, displaySearch, sw - 8), sx + 4, sy + 4,
                searchQuery.isEmpty() ? AquaTheme.TEXT_DISABLED : AquaTheme.TEXT_PRIMARY);

        int gx = x + 12, gy = y + 47;
        int visibleRows = 4;
        int startIdx = scrollRow * COLS;
        PanelCandidate hovered = null;
        for (int r = 0; r < visibleRows; r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = startIdx + r * COLS + c;
                if (idx >= filtered.size()) break;
                PanelCandidate cand = filtered.get(idx);
                int bx = gx + c * (CELL + 4);
                int by = gy + r * (CELL + 4);
                boolean hov = mouseX >= bx && mouseX < bx + CELL && mouseY >= by && mouseY < by + CELL;
                gui.fill(bx, by, bx + CELL, by + CELL, hov ? 0xFFD2E6FF : 0xFFF7F9FC);
                gui.renderOutline(bx, by, CELL, CELL, hov ? AquaTheme.AQUA_BLUE : AquaTheme.BORDER_INNER);
                gui.renderItem(cand.icon, bx + (CELL - 16) / 2, by + (CELL - 16) / 2);
                if (hov) hovered = cand;
            }
        }

        int fy = y + height - 18;
        gui.fill(x + 1, fy - 2, x + width - 1, y + height - 1, AquaTheme.FOOTER_TOP);
        String foot = hovered != null
                ? hovered.displayName + " (" + hovered.blockId.getPath() + ")"
                : Component.translatable("gui.hexie.free_paint.extract_count", filtered.size()).getString();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, foot, width - 16), x + 8, fy + 3, AquaTheme.TEXT_SECONDARY);
        gui.flush();
        gui.pose().popPose();
    }

    boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        int cx = x + width - 18, cy = y + 3;
        if ((mx >= cx && mx < cx + 14 && my >= cy && my < cy + 14)
                || mx < x || mx > x + width || my < y || my > y + height) {
            onClose.run();
            return true;
        }
        int gx = x + 12, gy = y + 47;
        int startIdx = scrollRow * COLS;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = startIdx + r * COLS + c;
                if (idx >= filtered.size()) break;
                int bx = gx + c * (CELL + 4);
                int by = gy + r * (CELL + 4);
                if (mx >= bx && mx < bx + CELL && my >= by && my < by + CELL) {
                    int[] extracted = extractPanelTexture(filtered.get(idx).block, targetSize);
                    if (extracted != null) onExtracted.accept(extracted);
                    onClose.run();
                    return true;
                }
            }
        }
        return true;
    }

    boolean mouseScrolled(double delta) {
        int totalRows = (filtered.size() + COLS - 1) / COLS;
        int maxScroll = Math.max(0, totalRows - 4);
        scrollRow = Math.max(0, Math.min(maxScroll, scrollRow + (delta < 0 ? 1 : -1)));
        return true;
    }

    boolean charTyped(char codePoint) {
        if (codePoint >= 32 && searchQuery.length() < 32) {
            searchQuery += codePoint;
            applyFilter();
        }
        return true;
    }

    boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            onClose.run();
            return true;
        }
        if (keyCode == 259 && !searchQuery.isEmpty()) {
            searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
            applyFilter();
            return true;
        }
        return true;
    }

    static int[] extractPanelTexture(Block block, int targetSize) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || block == null || targetSize <= 0) return null;
        BlockState state = block.defaultBlockState();
        BakedModel model = mc.getBlockRenderer().getBlockModel(state);
        if (model == null) return null;
        TextureAtlasSprite sprite = findPrimarySprite(model, state);
        if (sprite == null) return null;

        ResourceLocation spriteName = sprite.contents().name();
        ResourceLocation texLoc = ResourceLocation.fromNamespaceAndPath(
                spriteName.getNamespace(), "textures/" + spriteName.getPath() + ".png");
        try {
            Optional<net.minecraft.server.packs.resources.Resource> res = mc.getResourceManager().getResource(texLoc);
            if (res.isPresent()) {
                try (InputStream in = res.get().open(); NativeImage img = NativeImage.read(in)) {
                    int sw = img.getWidth(), sh = img.getHeight();
                    if (sw > 0 && sh > 0) {
                        int[] srcArgb = ImageCropResampler.abgrToArgb(readNativeImageAbgr(img, sw, sh));
                        return ImageCropResampler.resampleNearestSquare(srcArgb, sw, sh, targetSize);
                    }
                }
            }
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Failed to sample resource texture {}, trying atlas sprite fallback", texLoc, ex);
        }

        try {
            var contents = sprite.contents();
            NativeImage orig = contents.getOriginalImage();
            if (orig != null) {
                int sw = Math.min(contents.width(), orig.getWidth());
                int sh = Math.min(contents.height(), orig.getHeight());
                if (sw > 0 && sh > 0) {
                    int[] srcArgb = ImageCropResampler.abgrToArgb(readNativeImageAbgr(orig, sw, sh));
                    return ImageCropResampler.resampleNearest(srcArgb, sw, sh, targetSize, targetSize);
                }
            }
        } catch (Throwable ex) {
            HexieNeoForgeMod.LOGGER.debug("Failed to read atlas sprite pixels for {}", texLoc, ex);
        }
        return null;
    }

    private static int[] readNativeImageAbgr(NativeImage img, int width, int height) {
        int[] abgr = new int[width * height];
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                abgr[row + x] = img.getPixelRGBA(x, y);
            }
        }
        return abgr;
    }

    private static TextureAtlasSprite findPrimarySprite(BakedModel model, BlockState state) {
        RandomSource rand = RandomSource.create(42L);
        Direction[] order = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, null, Direction.UP, Direction.DOWN};
        for (var rt : model.getRenderTypes(state, rand, ModelData.EMPTY)) {
            for (Direction d : order) {
                rand.setSeed(42L);
                for (BakedQuad q : model.getQuads(state, d, rand, ModelData.EMPTY, rt)) {
                    if (q.getSprite() != null) return q.getSprite();
                }
            }
        }
        for (Direction d : order) {
            rand.setSeed(42L);
            for (BakedQuad q : model.getQuads(state, d, rand, ModelData.EMPTY, null)) {
                if (q.getSprite() != null) return q.getSprite();
            }
        }
        return model.getParticleIcon(ModelData.EMPTY);
    }
}
