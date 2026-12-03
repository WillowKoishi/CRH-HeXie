package willow.train.hexie.ui.events.inventory;

// split from willow/train/hexie/event/client/HXInventoryEvents.java

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.creative.BannerSection;
import willow.train.hexie.core.creative.CreativeCatalog;
import willow.train.hexie.core.creative.SectionedCreativeTab;
import willow.train.hexie.core.creative.SectionedGridLayout;
import willow.train.hexie.ui.flow.CarriageFlowClient;
import willow.train.hexie.ui.flow.CarriageFlowPaletteScreen;
import willow.train.hexie.ui.screens.widget.ItemIconButton;

@OnlyIn(Dist.CLIENT)
public class HXInventoryEvents {
    private static final int SIDEBAR_VISIBLE_ROWS = 5;
    private static final int SIDEBAR_SLOT_OFFSET_X = -22;
    private static final int SIDEBAR_GRID_OFFSET_Y = 17;
    private static final int FLOW_SWITCH_OFFSET_Y = -5;
    private static final float EXPAND_ROW_STAGGER_MS = 30.0F;
    private static final float EXPAND_ROW_DURATION_MS = 210.0F;
    private static final float COLLAPSE_ROW_STAGGER_MS = 16.0F;
    private static final float COLLAPSE_ROW_DURATION_MS = 185.0F;
    private static final float POP_START_OFFSET_X = -SIDEBAR_SLOT_OFFSET_X;
    private static final float POP_MIN_SCALE = 0.85F;
    private static final ResourceLocation CARRIAGE_FLOW_ICON =
            ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, "textures/gui/creative_sidebar/carriage_flow.png");

    private enum SidebarAnimMode { NONE, EXPANDING, COLLAPSING }

    private record SidebarEntry(
            Component label,
            @Nullable ResourceLocation iconTexture,
            ItemStack icon,
            int targetRow
    ) {}

    private final CarriageInventoryFilter filter = new CarriageInventoryFilter();
    private final InventorySchematics schematics = new InventorySchematics();
    private static CreativeModeTab currentCreativeTab = CreativeModeTabs.getDefaultTab();
    private static HXInventoryEvents instance;
    private static long showcaseSeed = ThreadLocalRandom.current().nextLong();
    private static WeakReference<CreativeModeInventoryScreen> lastShowcaseScreen = new WeakReference<>(null);
    @Nullable
    private static CreativeModeTab lastShowcaseTab;

    @Nullable
    private ItemIconButton flowSwitchBtn;
    private final ItemIconButton[] sidebarSlots = new ItemIconButton[SIDEBAR_VISIBLE_ROWS];
    private List<SidebarEntry> sidebarEntries = List.of();
    private int sidebarScrollOffset = 0;
    private int sidebarActiveIndex = -1;
    private int pinnedSectionIndex = -1;
    private float pinnedScrollOffs = Float.NaN;
    @Nullable
    private CreativeModeTab lastSidebarTab;
    private boolean lastCarriagePreviewValid = false;
    private boolean lastCarriagePreview = false;
    private SidebarAnimMode sidebarAnimMode = SidebarAnimMode.NONE;
    private long sidebarAnimStartMs = 0L;
    private List<SidebarEntry> collapseEntriesSnapshot = List.of();
    private int collapseScrollOffset = 0;
    private int collapseActiveIndex = -1;

    int guiLeft = 0, guiTop = 0;
    boolean onChanged = true;
    String playerName = "";

    public HXInventoryEvents() {
        instance = this;
    }

    public static void captureLegacyScroll(CreativeModeInventoryScreen screen) {
        if (instance == null || screen instanceof CarriageFlowPaletteScreen
                || CarriageFlowClient.previewMode()) {
            return;
        }
        if (isCarriageTab(CreativeModeInventoryScreen.selectedTab)
                && instance.filter.hasAppliedFilter(screen.getMenu())) {
            instance.filter.saveScroll(screen.scrollOffs);
        }
    }

    @Nullable
    private static SectionedCreativeTab activeSectionedTab(@Nullable CreativeModeInventoryScreen screen) {
        if (screen == null || screen instanceof CarriageFlowPaletteScreen || CarriageFlowClient.active(screen)) {
            return null;
        }
        CreativeModeTab selected = CreativeModeInventoryScreen.selectedTab;
        if (!(selected instanceof SectionedCreativeTab sectionedTab)
                || selected.getType() != CreativeModeTab.Type.CATEGORY
                || selected.hasSearchBar()) {
            return null;
        }
        return sectionedTab;
    }

    @Nullable
    private static SectionedGridLayout activeLayout(@Nullable CreativeModeInventoryScreen screen) {
        SectionedCreativeTab tab = activeSectionedTab(screen);
        if (tab != null) {
            return tab.getLayout();
        }
        if (instance != null && screen != null && !(screen instanceof CarriageFlowPaletteScreen)
                && !CarriageFlowClient.active(screen) && !CarriageFlowClient.previewMode()
                && isCarriageTab(CreativeModeInventoryScreen.selectedTab)
                && instance.filter.hasAppliedFilter(screen.getMenu())) {
            SectionedGridLayout layout = instance.filter.activeLayout();
            return layout.hasBanners() ? layout : null;
        }
        return null;
    }

    public static void applySectionedTabLayout(CreativeModeInventoryScreen screen, CreativeModeTab tab) {
        if (screen instanceof CarriageFlowPaletteScreen
                || !(tab instanceof SectionedCreativeTab sectionedTab)
                || tab.hasSearchBar()) {
            return;
        }
        if (lastShowcaseScreen.get() != screen || lastShowcaseTab != tab) {
            showcaseSeed = ThreadLocalRandom.current().nextLong();
            lastShowcaseScreen = new WeakReference<>(screen);
            lastShowcaseTab = tab;
        }
        if (instance != null) {
            instance.pinnedSectionIndex = -1;
            instance.pinnedScrollOffs = Float.NaN;
        }
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        menu.items.clear();
        menu.items.addAll(sectionedTab.getLayoutItems());
        if (tab == HexieBridges.modBootstrap().hexieMain().getId()) {
            appendSavedFreePaintPresets(menu);
        }
    }

    private static void appendSavedFreePaintPresets(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return;
        List<ItemStack> presets = client.buildPresetItemStacks();
        if (presets.isEmpty()) return;
        // Pad to the start of a fresh 9-column row so saved custom panels align cleanly at the bottom
        int rem = menu.items.size() % SectionedGridLayout.COLUMNS;
        if (rem != 0) {
            for (int i = rem; i < SectionedGridLayout.COLUMNS; i++) {
                menu.items.add(ItemStack.EMPTY);
            }
        }
        for (ItemStack preset : presets) {
            boolean dup = false;
            for (ItemStack existing : menu.items) {
                if (ItemStack.isSameItemSameComponents(existing, preset)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                menu.items.add(preset);
            }
        }
    }

    public static boolean isSectionBannerSlot(Screen screen, @Nullable Slot slot) {
        if (slot == null || !(screen instanceof CreativeModeInventoryScreen creative)) {
            return false;
        }
        SectionedGridLayout layout = activeLayout(creative);
        if (layout == null || !layout.hasBanners() || !creative.isCreativeSlot(slot)) {
            return false;
        }
        int slotIdx = slot.getSlotIndex();
        if (slotIdx < 0 || slotIdx >= 45) {
            return false;
        }
        int visibleRow = slotIdx / SectionedGridLayout.COLUMNS;
        int startRow = creative.getMenu().getRowIndexForScroll(creative.scrollOffs);
        return layout.isBannerRow(startRow + visibleRow);
    }

    public static void renderSectionBanners(CreativeModeInventoryScreen screen, GuiGraphics guiGraphics) {
        if (instance != null) {
            instance.renderSidebarDock(screen, guiGraphics);
        }

        SectionedGridLayout layout = activeLayout(screen);
        if (layout == null || !layout.hasBanners()) {
            return;
        }
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        if (menu.slots.size() < 45) {
            return;
        }

        int startRow = menu.getRowIndexForScroll(screen.scrollOffs);
        int leftPos = screen.getGuiLeft();
        int topPos = screen.getGuiTop();
        Font font = Minecraft.getInstance().font;
        double elapsedSeconds = Util.getMillis() / 1000.0;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        for (int row = 0; row < 5; row++) {
            int absoluteRow = startRow + row;
            BannerSection banner = layout.bannerAtRow(absoluteRow);
            if (banner == null) {
                continue;
            }
            Slot firstSlot = menu.slots.get(row * SectionedGridLayout.COLUMNS);
            if (!screen.isCreativeSlot(firstSlot)) {
                continue;
            }

            int x = leftPos + firstSlot.x - 1;
            int y = topPos + firstSlot.y - 1;
            List<ItemStack> sectionItems = banner.hasItemShowcase() ? layout.sectionItemsAtRow(absoluteRow) : List.of();
            boolean hasItems = banner.hasItemShowcase() && !sectionItems.isEmpty();

            if (banner.hasParallaxLayers() || hasItems) {
                renderParallaxBanner(guiGraphics, banner, absoluteRow, sectionItems, x, y, elapsedSeconds, screen.scrollOffs);
            } else {
                guiGraphics.blit(
                        banner.texture(),
                        x,
                        y,
                        0.0F,
                        0.0F,
                        BannerSection.BANNER_WIDTH,
                        BannerSection.BANNER_HEIGHT,
                        BannerSection.BANNER_WIDTH,
                        BannerSection.BANNER_HEIGHT
                );
            }

            // Render inner bevel + stationary title badge above scrolling 3D items (items sit around z=40).
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(0.0F, 0.0F, 80.0F);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

            if (banner.hasParallaxLayers() || hasItems) {
                int innerX = x + 1;
                int innerY = y + 1;
                int innerRight = innerX + BannerSection.INNER_WIDTH;
                int innerBottom = innerY + BannerSection.INNER_HEIGHT;
                guiGraphics.fill(innerX, innerY, innerRight, innerY + 1, 0x26FFFFFF);
                guiGraphics.fill(innerX, innerBottom - 1, innerRight, innerBottom, 0x36000000);
            }

            Component title = banner.title();
            int textWidth = font.width(title);
            int boxLeft = x + 2;
            int boxTop = y + 2;
            int boxBottom = y + BannerSection.BANNER_HEIGHT - 2;
            int maxBoxRight = x + BannerSection.BANNER_WIDTH - 2;
            int boxRight = Math.min(maxBoxRight, boxLeft + textWidth + 8);

            guiGraphics.fill(boxLeft, boxTop, boxRight, boxBottom, banner.overlayColor());

            int textX = boxLeft + 4;
            int textY = y + (BannerSection.BANNER_HEIGHT - font.lineHeight + 1) / 2;
            guiGraphics.enableScissor(boxLeft, boxTop, boxRight, boxBottom);
            guiGraphics.drawString(font, title, textX, textY, banner.textColor(), true);
            guiGraphics.disableScissor();
            guiGraphics.pose().popPose();
        }

        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.disableBlend();
    }

    private void renderSidebarDock(CreativeModeInventoryScreen screen, GuiGraphics gui) {
        if (screen instanceof CarriageFlowPaletteScreen) {
            return;
        }
        boolean collapsing = sidebarAnimMode == SidebarAnimMode.COLLAPSING;
        if (!collapsing && CarriageFlowClient.active(screen)) {
            return;
        }
        List<SidebarEntry> dockEntries = collapsing ? collapseEntriesSnapshot : sidebarEntries;
        int dockScroll = collapsing ? collapseScrollOffset : sidebarScrollOffset;
        if (dockEntries.size() <= SIDEBAR_VISIBLE_ROWS) {
            return;
        }
        int guiLeftPos = screen.getGuiLeft();
        int slotTop = screen.getGuiTop() + SIDEBAR_GRID_OFFSET_Y;
        // Place the slim scrollbar indicator on the main-panel side (between sidebar slots and guiLeft).
        int trackX = guiLeftPos - 3;
        int trackHeight = SIDEBAR_VISIBLE_ROWS * ItemIconButton.SLOT_SIZE;
        int total = dockEntries.size();

        float offsetX = 0.0F;
        float dockAlpha = 1.0F;
        boolean animated = sidebarAnimMode != SidebarAnimMode.NONE;
        if (animated) {
            int visibleCount = Math.min(SIDEBAR_VISIBLE_ROWS, Math.max(0, total - dockScroll));
            float elapsed = (float) (Util.getMillis() - sidebarAnimStartMs);
            float trackStartOffset = guiLeftPos - trackX;
            if (sidebarAnimMode == SidebarAnimMode.EXPANDING) {
                float totalMs = Math.max(0, visibleCount - 1) * EXPAND_ROW_STAGGER_MS + EXPAND_ROW_DURATION_MS;
                float t = Mth.clamp(elapsed / Math.max(1.0F, totalMs), 0.0F, 1.0F);
                offsetX = (1.0F - easeOutBack(t)) * trackStartOffset;
                dockAlpha = easeOutCubic(t);
            } else {
                float totalMs = Math.max(0, visibleCount - 1) * COLLAPSE_ROW_STAGGER_MS + COLLAPSE_ROW_DURATION_MS;
                float t = Mth.clamp(elapsed / Math.max(1.0F, totalMs), 0.0F, 1.0F);
                offsetX = easeInBack(t) * trackStartOffset;
                dockAlpha = 1.0F - easeInCubic(t);
            }
            if (dockAlpha <= 0.01F || guiLeftPos <= 0) {
                return;
            }
            gui.enableScissor(0, 0, guiLeftPos, screen.height);
            gui.pose().pushPose();
            gui.pose().translate(offsetX, 0.0F, 0.0F);
        }

        // Slim scrollbar indicator on the main-panel side when the sidebar has > 5 entries.
        gui.fill(trackX, slotTop, trackX + 2, slotTop + trackHeight, scaleArgbAlpha(0x991E242E, dockAlpha));
        int maxScroll = total - SIDEBAR_VISIBLE_ROWS;
        int thumbHeight = Math.max(14, (trackHeight * SIDEBAR_VISIBLE_ROWS) / total);
        int thumbOffset = maxScroll == 0 ? 0 : (trackHeight - thumbHeight) * dockScroll / maxScroll;
        gui.fill(trackX, slotTop + thumbOffset, trackX + 2, slotTop + thumbOffset + thumbHeight,
                scaleArgbAlpha(0xFF7CC8FF, dockAlpha));

        if (animated) {
            gui.flush();
            gui.pose().popPose();
            gui.disableScissor();
        }
    }

    private static void renderParallaxBanner(
            GuiGraphics guiGraphics,
            BannerSection banner,
            int absoluteRow,
            List<ItemStack> sectionItems,
            int x,
            int y,
            double elapsedSeconds,
            float scrollOffs
    ) {
        int innerX = x + 1;
        int innerY = y + 1;
        int innerRight = innerX + BannerSection.INNER_WIDTH;
        int innerBottom = innerY + BannerSection.INNER_HEIGHT;

        // Draw fixed 1px light outer frame and flush before immediate parallax blits.
        guiGraphics.fill(x, y, x + BannerSection.BANNER_WIDTH, y + BannerSection.BANNER_HEIGHT, banner.borderColor());
        guiGraphics.flush();

        guiGraphics.enableScissor(innerX, innerY, innerRight, innerBottom);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        if (banner.hasParallaxLayers()) {
            for (BannerSection.ParallaxLayer layer : banner.layers()) {
                renderSeamlessParallaxLayer(guiGraphics, layer, innerX, innerY, elapsedSeconds, scrollOffs);
            }
        } else {
            guiGraphics.blit(
                    banner.texture(),
                    x,
                    y,
                    0.0F,
                    0.0F,
                    BannerSection.BANNER_WIDTH,
                    BannerSection.BANNER_HEIGHT,
                    BannerSection.BANNER_WIDTH,
                    BannerSection.BANNER_HEIGHT
            );
        }

        if (banner.hasItemShowcase() && !sectionItems.isEmpty()) {
            renderShowcaseItems(guiGraphics, banner.itemShowcase(), absoluteRow, sectionItems, innerX, innerY, elapsedSeconds, scrollOffs);
        }

        guiGraphics.disableScissor();
    }

    private static void renderShowcaseItems(
            GuiGraphics guiGraphics,
            BannerSection.ItemShowcase showcase,
            int absoluteRow,
            List<ItemStack> sectionItems,
            int viewportX,
            int viewportY,
            double elapsedSeconds,
            float scrollOffs
    ) {
        int count = sectionItems.size();
        int pitch = showcase.itemPitch();
        float scale = showcase.itemScale();
        float itemDrawSize = 16.0F * scale;
        float drawY = viewportY + (BannerSection.INNER_HEIGHT - itemDrawSize) * 0.5F;
        // Center rendered 3D items at z = 40 regardless of scale (renderItem adds +150 internally).
        float zOffset = 40.0F - 150.0F * scale;

        double scrollPx = elapsedSeconds * showcase.speedPxPerSec() + scrollOffs * showcase.scrollParallax();
        long firstSlot = (long) Math.floor((scrollPx - itemDrawSize) / pitch);
        long lastSlot = (long) Math.ceil((scrollPx + BannerSection.INNER_WIDTH) / pitch);
        long bannerSeed = mix64(showcaseSeed ^ ((long) absoluteRow * 0x9E3779B97F4A7C15L));

        long cachedCycle = Long.MIN_VALUE;
        int[] cachedPerm = null;

        for (long slotIdx = firstSlot; slotIdx <= lastSlot; slotIdx++) {
            float drawX = viewportX + (float) (slotIdx * (double) pitch - scrollPx);
            if (drawX + itemDrawSize <= viewportX || drawX >= viewportX + BannerSection.INNER_WIDTH) {
                continue;
            }

            int itemIndex;
            if (count == 1) {
                itemIndex = 0;
            } else if (!showcase.randomize()) {
                itemIndex = Math.floorMod(slotIdx, count);
            } else {
                long cycle = Math.floorDiv(slotIdx, count);
                int posInCycle = Math.floorMod(slotIdx, count);
                if (cycle != cachedCycle || cachedPerm == null) {
                    cachedPerm = shuffledCycle(bannerSeed, cycle, count);
                    cachedCycle = cycle;
                }
                itemIndex = cachedPerm[posInCycle];
            }

            ItemStack stack = sectionItems.get(itemIndex);
            if (stack.isEmpty()) {
                continue;
            }

            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(drawX, drawY, zOffset);
            guiGraphics.pose().scale(scale, scale, scale);
            guiGraphics.renderFakeItem(stack, 0, 0);
            guiGraphics.pose().popPose();
        }
    }

    private static int[] shuffledCycle(long bannerSeed, long cycle, int count) {
        if (count == 2) {
            return (bannerSeed & 1L) == 0L ? new int[] {0, 1} : new int[] {1, 0};
        }
        int[] perm = rawShuffledCycle(bannerSeed, cycle, count);
        if (count >= 3) {
            int prevLast = rawShuffledCycle(bannerSeed, cycle - 1L, count)[count - 1];
            if (perm[0] == prevLast) {
                int tmp = perm[0];
                perm[0] = perm[1];
                perm[1] = tmp;
            }
        }
        return perm;
    }

    private static int[] rawShuffledCycle(long bannerSeed, long cycle, int count) {
        int[] perm = new int[count];
        for (int i = 0; i < count; i++) {
            perm[i] = i;
        }
        long state = mix64(bannerSeed ^ (cycle * 0xBF58476D1CE4E5B9L));
        for (int i = count - 1; i > 0; i--) {
            state = mix64(state + 0x9E3779B97F4A7C15L);
            int j = (int) Long.remainderUnsigned(state, i + 1);
            int tmp = perm[i];
            perm[i] = perm[j];
            perm[j] = tmp;
        }
        return perm;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static void renderSeamlessParallaxLayer(
            GuiGraphics guiGraphics,
            BannerSection.ParallaxLayer layer,
            int viewportX,
            int viewportY,
            double elapsedSeconds,
            float scrollOffs
    ) {
        int tw = layer.textureWidth();
        int th = layer.textureHeight();
        double rawOffset = elapsedSeconds * layer.speedPxPerSec() + scrollOffs * layer.scrollParallax();
        double wrapped = rawOffset % tw;
        if (wrapped < 0.0) {
            wrapped += tw;
        }
        if (wrapped >= tw) {
            wrapped = 0.0;
        }
        int intOffset = (int) wrapped;
        float frac = (float) (wrapped - intOffset);

        guiGraphics.pose().pushPose();
        if (frac != 0.0F) {
            guiGraphics.pose().translate(-frac, 0.0F, 0.0F);
        }

        int targetWidth = frac == 0.0F ? BannerSection.INNER_WIDTH : BannerSection.INNER_WIDTH + 1;
        int drawn = 0;
        int u = intOffset;
        while (drawn < targetWidth) {
            int slice = Math.min(tw - u, targetWidth - drawn);
            guiGraphics.blit(
                    layer.texture(),
                    viewportX + drawn,
                    viewportY,
                    slice,
                    BannerSection.INNER_HEIGHT,
                    (float) u,
                    0.0F,
                    slice,
                    th,
                    tw,
                    th
            );
            drawn += slice;
            u = 0;
        }

        guiGraphics.pose().popPose();
    }

    public static void restoreMode(CreativeModeInventoryScreen screen) {
        if (instance == null) {
            return;
        }
        instance.onChanged = true;
        instance.syncMenu(screen);
    }

    private void syncMenu(CreativeModeInventoryScreen screen) {
        currentCreativeTab = CreativeModeInventoryScreen.selectedTab;
        boolean carriageTab = isCarriageTab(currentCreativeTab);
        boolean preview = CarriageFlowClient.previewMode();
        if (carriageTab && !preview) {
            if (onChanged || !filter.hasAppliedFilter(screen.getMenu())) {
                updateMenuItem(screen.getMenu());
                float saved = filter.savedScroll();
                screen.scrollOffs = saved;
                screen.getMenu().scrollTo(saved);
                onChanged = false;
            } else {
                captureLegacyScroll(screen);
            }
        }
        refreshSidebar(screen);
    }

    private static boolean tabShowsSidebar(CreativeModeTab tab) {
        ResourceLocation id = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
        CreativeCatalog.TabSpec spec = CreativeCatalog.get().tab(id);
        return spec == null || spec.showSidebar();
    }

    private void refreshSidebar(CreativeModeInventoryScreen screen) {
        CreativeModeTab tab = CreativeModeInventoryScreen.selectedTab;
        boolean carriageTab = isCarriageTab(tab);
        boolean preview = CarriageFlowClient.previewMode();
        boolean tabChanged = tab != lastSidebarTab;
        if (tabChanged) {
            lastSidebarTab = tab;
            sidebarScrollOffset = 0;
            pinnedSectionIndex = -1;
            pinnedScrollOffs = Float.NaN;
            resetSidebarAnimation();
        } else if (carriageTab && lastCarriagePreviewValid && preview != lastCarriagePreview) {
            if (!preview) {
                // Expanded from Carriage Flow -> Parts list: pop out from behind guiLeft.
                sidebarAnimMode = SidebarAnimMode.EXPANDING;
                sidebarAnimStartMs = Util.getMillis();
                collapseEntriesSnapshot = List.of();
                collapseScrollOffset = 0;
                collapseActiveIndex = -1;
            } else if (!sidebarEntries.isEmpty()) {
                // Collapsed from Parts list -> Carriage Flow: keep snapshot and tuck back into guiLeft.
                collapseEntriesSnapshot = List.copyOf(sidebarEntries);
                collapseScrollOffset = sidebarScrollOffset;
                collapseActiveIndex = sidebarActiveIndex;
                sidebarAnimMode = SidebarAnimMode.COLLAPSING;
                sidebarAnimStartMs = Util.getMillis();
            } else {
                resetSidebarAnimation();
            }
        } else if (!carriageTab && sidebarAnimMode != SidebarAnimMode.NONE) {
            resetSidebarAnimation();
        }
        lastCarriagePreviewValid = carriageTab;
        lastCarriagePreview = preview;

        int guiLeftPos = screen.getGuiLeft();
        int guiTopPos = screen.getGuiTop();
        if (flowSwitchBtn != null) {
            flowSwitchBtn.visible = carriageTab && CarriageFlowClient.canSwitchMode(screen);
            flowSwitchBtn.setPosition(guiLeftPos + SIDEBAR_SLOT_OFFSET_X, guiTopPos + FLOW_SWITCH_OFFSET_Y);
            // Collapsed (preview == true, parts list & sidebar not expanded) -> raised & breathing;
            // Expanded (preview == false, parts list & sidebar expanded) -> sunken & steady.
            flowSwitchBtn.setToggled(!preview);
        }

        List<SidebarEntry> entries = new ArrayList<>();
        int nextActive = -1;

        SectionedGridLayout layout = tabShowsSidebar(tab) ? activeLayout(screen) : null;
        if (layout != null) {
            List<SectionedGridLayout.SectionAnchor> anchors = layout.sectionAnchors();
            if (anchors.size() >= 2) {
                for (SectionedGridLayout.SectionAnchor anchor : anchors) {
                    ItemStack icon = CreativeCatalog.stackFor(anchor.iconItemId());
                    if (icon.isEmpty()) {
                        List<ItemStack> rowItems = layout.sectionItemsAtRow(anchor.bannerRow());
                        if (!rowItems.isEmpty()) {
                            icon = rowItems.getFirst();
                        }
                    }
                    entries.add(new SidebarEntry(anchor.label(), anchor.iconTexture(), icon, anchor.bannerRow()));
                }
                if (pinnedSectionIndex >= 0 && pinnedSectionIndex < anchors.size()
                        && Math.abs(screen.scrollOffs - pinnedScrollOffs) < 1.0E-4F) {
                    nextActive = pinnedSectionIndex;
                } else {
                    pinnedSectionIndex = -1;
                    pinnedScrollOffs = Float.NaN;
                    int startRow = screen.getMenu().getRowIndexForScroll(screen.scrollOffs);
                    nextActive = layout.activeSectionIndexForStartRow(startRow);
                }
            }
        }

        int prevActive = sidebarActiveIndex;
        sidebarEntries = entries;
        sidebarActiveIndex = nextActive;

        int maxScroll = Math.max(0, sidebarEntries.size() - SIDEBAR_VISIBLE_ROWS);
        if (nextActive >= 0 && (nextActive != prevActive || tabChanged)) {
            if (nextActive < sidebarScrollOffset) {
                sidebarScrollOffset = nextActive;
            } else if (nextActive >= sidebarScrollOffset + SIDEBAR_VISIBLE_ROWS) {
                sidebarScrollOffset = nextActive - SIDEBAR_VISIBLE_ROWS + 1;
            }
        }
        sidebarScrollOffset = Mth.clamp(sidebarScrollOffset, 0, maxScroll);

        int slotX = guiLeftPos + SIDEBAR_SLOT_OFFSET_X;
        int slotTop = guiTopPos + SIDEBAR_GRID_OFFSET_Y;

        if (sidebarAnimMode == SidebarAnimMode.COLLAPSING) {
            int visibleCount = Math.min(SIDEBAR_VISIBLE_ROWS, Math.max(0, collapseEntriesSnapshot.size() - collapseScrollOffset));
            float totalMs = Math.max(0, visibleCount - 1) * COLLAPSE_ROW_STAGGER_MS + COLLAPSE_ROW_DURATION_MS;
            float elapsed = (float) (Util.getMillis() - sidebarAnimStartMs);
            if (visibleCount <= 0 || elapsed >= totalMs) {
                resetSidebarAnimation();
            } else {
                for (int r = 0; r < SIDEBAR_VISIBLE_ROWS; r++) {
                    ItemIconButton btn = sidebarSlots[r];
                    if (btn == null) {
                        continue;
                    }
                    int entryIdx = collapseScrollOffset + r;
                    if (r < visibleCount && entryIdx < collapseEntriesSnapshot.size()) {
                        SidebarEntry entry = collapseEntriesSnapshot.get(entryIdx);
                        int staggerRank = (visibleCount - 1) - r;
                        float rowT = Mth.clamp((elapsed - staggerRank * COLLAPSE_ROW_STAGGER_MS) / COLLAPSE_ROW_DURATION_MS, 0.0F, 1.0F);
                        float offsetX = easeInBack(rowT) * POP_START_OFFSET_X;
                        float easeIn = easeInCubic(rowT);
                        float scale = Mth.lerp(easeIn, 1.0F, POP_MIN_SCALE);
                        float alpha = 1.0F - easeIn;
                        btn.visible = true;
                        btn.active = false;
                        btn.setTooltipSuppressed(true);
                        btn.setPosition(slotX, slotTop + r * ItemIconButton.SLOT_SIZE);
                        btn.setEntry(entry.label(), entry.iconTexture(), entry.icon());
                        btn.setToggled(entryIdx == collapseActiveIndex);
                        btn.setAnimationState(offsetX, scale, alpha, guiLeftPos);
                    } else {
                        btn.visible = false;
                        btn.active = true;
                        btn.setTooltipSuppressed(false);
                        btn.clearAnimationState();
                        btn.setToggled(false);
                    }
                }
                return;
            }
        }

        boolean expanding = sidebarAnimMode == SidebarAnimMode.EXPANDING;
        float expandElapsed = 0.0F;
        if (expanding) {
            int visibleCount = Math.min(SIDEBAR_VISIBLE_ROWS, Math.max(0, sidebarEntries.size() - sidebarScrollOffset));
            float totalMs = Math.max(0, visibleCount - 1) * EXPAND_ROW_STAGGER_MS + EXPAND_ROW_DURATION_MS;
            expandElapsed = (float) (Util.getMillis() - sidebarAnimStartMs);
            if (visibleCount <= 0 || expandElapsed >= totalMs) {
                resetSidebarAnimation();
                expanding = false;
            }
        }

        for (int r = 0; r < SIDEBAR_VISIBLE_ROWS; r++) {
            ItemIconButton btn = sidebarSlots[r];
            if (btn == null) {
                continue;
            }
            int entryIdx = sidebarScrollOffset + r;
            if (entryIdx < sidebarEntries.size()) {
                SidebarEntry entry = sidebarEntries.get(entryIdx);
                btn.visible = true;
                btn.active = true;
                btn.setTooltipSuppressed(false);
                btn.setPosition(slotX, slotTop + r * ItemIconButton.SLOT_SIZE);
                btn.setEntry(entry.label(), entry.iconTexture(), entry.icon());
                btn.setToggled(entryIdx == sidebarActiveIndex);
                if (expanding) {
                    float rowT = Mth.clamp((expandElapsed - r * EXPAND_ROW_STAGGER_MS) / EXPAND_ROW_DURATION_MS, 0.0F, 1.0F);
                    float popE = easeOutBack(rowT);
                    float offsetX = (1.0F - popE) * POP_START_OFFSET_X;
                    float scale = POP_MIN_SCALE + (1.0F - POP_MIN_SCALE) * popE;
                    float alpha = easeOutCubic(Mth.clamp(rowT * 1.35F, 0.0F, 1.0F));
                    btn.setAnimationState(offsetX, scale, alpha, guiLeftPos);
                } else {
                    btn.clearAnimationState();
                }
            } else {
                btn.visible = false;
                btn.active = true;
                btn.setTooltipSuppressed(false);
                btn.clearAnimationState();
                btn.setToggled(false);
            }
        }
    }

    private void resetSidebarAnimation() {
        sidebarAnimMode = SidebarAnimMode.NONE;
        sidebarAnimStartMs = 0L;
        collapseEntriesSnapshot = List.of();
        collapseScrollOffset = 0;
        collapseActiveIndex = -1;
    }

    private static float easeOutBack(float t) {
        float c1 = 1.70158F;
        float c3 = c1 + 1.0F;
        float p = t - 1.0F;
        return 1.0F + c3 * p * p * p + c1 * p * p;
    }

    private static float easeInBack(float t) {
        float c1 = 1.15F;
        float c3 = c1 + 1.0F;
        return c3 * t * t * t - c1 * t * t;
    }

    private static float easeOutCubic(float t) {
        float inv = 1.0F - t;
        return 1.0F - inv * inv * inv;
    }

    private static float easeInCubic(float t) {
        return t * t * t;
    }

    private static int scaleArgbAlpha(int argb, float alphaFactor) {
        int a = Mth.clamp(Math.round(((argb >>> 24) & 0xFF) * alphaFactor), 0, 255);
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    private void onSidebarSlotClicked(CreativeModeInventoryScreen screen, int visibleSlotRow) {
        int entryIdx = sidebarScrollOffset + visibleSlotRow;
        if (entryIdx < 0 || entryIdx >= sidebarEntries.size()) {
            return;
        }
        SidebarEntry entry = sidebarEntries.get(entryIdx);
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        float targetScroll = menu.getScrollForRowIndex(entry.targetRow());
        screen.scrollOffs = targetScroll;
        menu.scrollTo(targetScroll);
        if (isCarriageTab(CreativeModeInventoryScreen.selectedTab)) {
            filter.saveScroll(targetScroll);
        }
        pinnedSectionIndex = entryIdx;
        pinnedScrollOffs = targetScroll;
        refreshSidebar(screen);
    }

    private static boolean isCarriageTab(CreativeModeTab tab) {
        return tab == HexieBridges.modBootstrap().hexieNormalSpeedPassageCarriageTab().getId();
    }

    @SubscribeEvent
    public void onPlayerLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        filter.resetSession();
        sidebarScrollOffset = 0;
        sidebarActiveIndex = -1;
        pinnedSectionIndex = -1;
        pinnedScrollOffs = Float.NaN;
        lastSidebarTab = null;
        lastCarriagePreviewValid = false;
        lastCarriagePreview = false;
        resetSidebarAnimation();
        HexieBridges.Client.clientSync().clear();
    }

    @SubscribeEvent
    public void onPlayerLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        playerName = event.getPlayer().getDisplayName().getString();
        generateSchematicTab();
    }

    @SubscribeEvent
    @SuppressWarnings({"resource"})
    public void onScreenInit(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof CarriageFlowPaletteScreen) {
            return;
        }
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) {
            return;
        }
        this.guiLeft = screen.getGuiLeft();
        this.guiTop = screen.getGuiTop();
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        CreativeModeTab tab = CreativeModeInventoryScreen.selectedTab;
        currentCreativeTab = tab;
        filter.ensureMapping();

        if (tab == HexieBridges.modBootstrap().hexieMain().getId()) {
            addSchematicToTab(menu);
        }

        Component switchLabel = Component.translatable("container." + HexieConstants.MOD_ID + ".inventory.button.switch_mode");
        ItemStack switchFallbackIcon = new ItemStack(HexieBridges.worldRegistry().blockInit().crLogo());
        flowSwitchBtn = new ItemIconButton(
                this.guiLeft + SIDEBAR_SLOT_OFFSET_X,
                this.guiTop + FLOW_SWITCH_OFFSET_Y,
                switchLabel,
                switchFallbackIcon,
                b -> {
                    b.setFocused(false);
                    Screen activeScreen = Minecraft.getInstance().screen;
                    if (activeScreen instanceof CreativeModeInventoryScreen creativeScreen) {
                        creativeScreen.setFocused(null);
                        CarriageFlowClient.toggleMode(creativeScreen);
                    }
                }
        );
        flowSwitchBtn.setEntry(switchLabel, CARRIAGE_FLOW_ICON, switchFallbackIcon);
        flowSwitchBtn.setSwitchStyle(true);
        event.addListener(flowSwitchBtn);

        for (int r = 0; r < SIDEBAR_VISIBLE_ROWS; r++) {
            final int row = r;
            sidebarSlots[r] = new ItemIconButton(
                    this.guiLeft + SIDEBAR_SLOT_OFFSET_X,
                    this.guiTop + SIDEBAR_GRID_OFFSET_Y + r * ItemIconButton.SLOT_SIZE,
                    Component.empty(),
                    ItemStack.EMPTY,
                    b -> {
                        b.setFocused(false);
                        Screen activeScreen = Minecraft.getInstance().screen;
                        if (activeScreen instanceof CreativeModeInventoryScreen creativeScreen) {
                            creativeScreen.setFocused(null);
                            onSidebarSlotClicked(creativeScreen, row);
                        }
                    }
            );
            sidebarSlots[r].visible = false;
            event.addListener(sidebarSlots[r]);
        }

        // Initialize straight into steady state on screen open / resize (never play a stray open/close animation).
        resetSidebarAnimation();
        lastSidebarTab = tab;
        lastCarriagePreviewValid = isCarriageTab(tab);
        lastCarriagePreview = CarriageFlowClient.previewMode();
        onChanged = true;
        syncMenu(screen);
    }

    @SubscribeEvent
    public void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        if (event.getScreen() instanceof CarriageFlowPaletteScreen) {
            return;
        }
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)
                || CarriageFlowClient.active(screen)
                || sidebarEntries.size() <= SIDEBAR_VISIBLE_ROWS) {
            return;
        }
        double mx = event.getMouseX();
        double my = event.getMouseY();
        int dockLeft = screen.getGuiLeft() + SIDEBAR_SLOT_OFFSET_X - 6;
        int dockRight = screen.getGuiLeft();
        int dockTop = screen.getGuiTop() + SIDEBAR_GRID_OFFSET_Y - 2;
        int dockBottom = dockTop + SIDEBAR_VISIBLE_ROWS * ItemIconButton.SLOT_SIZE + 4;
        if (mx < dockLeft || mx >= dockRight || my < dockTop || my >= dockBottom) {
            return;
        }
        double delta = event.getScrollDeltaY();
        if (delta == 0.0) {
            return;
        }
        int maxScroll = sidebarEntries.size() - SIDEBAR_VISIBLE_ROWS;
        int step = delta > 0.0 ? -1 : 1;
        sidebarScrollOffset = Mth.clamp(sidebarScrollOffset + step, 0, maxScroll);
        refreshSidebar(screen);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public void onRender(ScreenEvent.Render.Pre event) {
        if (event.getScreen() instanceof CarriageFlowPaletteScreen) {
            return;
        }
        if (event.getScreen() instanceof CreativeModeInventoryScreen screen) {
            syncMenu(screen);
            if (currentCreativeTab == HexieBridges.modBootstrap().hexieMain().getId()) {
                addSchematicToTab(screen.getMenu());
                syncFreePaintPresetsInMenu(screen);
            }
        }
    }

    private int lastPresetSyncHash = 0;

    private void syncFreePaintPresetsInMenu(CreativeModeInventoryScreen screen) {
        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return;
        List<ItemStack> presets = client.buildPresetItemStacks();
        int hash = presets.size() * 31 + Long.hashCode(client.textureCacheRevision());
        if (hash == lastPresetSyncHash) return;
        lastPresetSyncHash = hash;
        CreativeModeTab tab = CreativeModeInventoryScreen.selectedTab;
        if (tab instanceof SectionedCreativeTab) {
            applySectionedTabLayout(screen, tab);
            screen.getMenu().scrollTo(screen.scrollOffs);
        }
    }

    public void updateMenuItem(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        filter.updateMenuItem(menu);
    }

    public void initMapping() {
        filter.ensureMapping();
    }

    public void addSchematicToTab(CreativeModeInventoryScreen.ItemPickerMenu menu) {
        schematics.addSchematicToTab(menu);
    }

    public void generateSchematicTab() {
        schematics.generateSchematicTab();
    }
}
