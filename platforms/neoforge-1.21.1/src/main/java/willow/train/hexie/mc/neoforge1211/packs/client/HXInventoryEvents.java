package willow.train.hexie.mc.neoforge1211.packs.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackLinkedSet;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.HexieCore;
import willow.train.hexie.creative.BannerSpec;
import willow.train.hexie.creative.CreativeCatalog;
import willow.train.hexie.creative.SectionedGridPlanner;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowClient;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPaletteScreen;
import willow.train.hexie.mc.neoforge1211.mixin.CreativeModeInventoryScreenAccessor;
import willow.train.hexie.mc.neoforge1211.mixin.ItemPickerMenuAccessor;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgeCreativeTabs;
import willow.train.hexie.mc.neoforge1211.packs.creative.NeoForgeCreativeCatalogAdapter;
import willow.train.hexie.mc.neoforge1211.packs.creative.SectionedCreativeTab;
import willow.train.hexie.mc.neoforge1211.station.NeoForgeStationRegistries;

/** Creative inventory sections, animated navigation and the carriage preview switch. */
public final class HXInventoryEvents {
    private static final int SIDEBAR_VISIBLE_ROWS = 5;
    private static final int SIDEBAR_SLOT_OFFSET_X = -22;
    private static final int SIDEBAR_GRID_OFFSET_Y = 17;
    private static final int FLOW_SWITCH_OFFSET_Y = -5;
    private static final float POP_START_OFFSET_X = -SIDEBAR_SLOT_OFFSET_X;
    private static final float POP_MIN_SCALE = 0.85F;
    private static final ResourceLocation CARRIAGE_FLOW_ICON =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/creative_sidebar/carriage_flow.png");

    private enum SidebarAnimMode {
        NONE(0, 0), EXPANDING(30, 210), COLLAPSING(16, 185);

        private final int stagger, duration;

        SidebarAnimMode(int stagger, int duration) {
            this.stagger = stagger;
            this.duration = duration;
        }

        int total(int rows) { return Math.max(0, rows - 1) * stagger + duration; }

        float progress(float elapsed, int index, int rows) {
            int rank = this == COLLAPSING ? rows - 1 - index : index;
            return Mth.clamp((elapsed - rank * stagger) / duration, 0.0F, 1.0F);
        }
    }

    private record SidebarEntry(
            Component label,
            @Nullable ResourceLocation iconTexture,
            ItemStack icon,
            int targetRow
    ) {}

    private static final HXInventoryEvents INSTANCE = new HXInventoryEvents();
    private static boolean installed;

    private final CarriageInventoryFilter filter = new CarriageInventoryFilter();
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
    private boolean lastCarriagePreview = false;
    private SidebarAnimMode sidebarAnimMode = SidebarAnimMode.NONE;
    private long sidebarAnimStartMs = 0L;
    private SectionedGridPlanner.PlannedGrid<ItemStack> sidebarLayout;
    private boolean restoreCarriageScroll = true;

    private HXInventoryEvents() {}

    public static void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(INSTANCE::onPlayerLogout);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onScreenInit);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onMouseScrolled);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onRender);
    }

    public static void captureLegacyScroll(CreativeModeInventoryScreen screen) {
        if (screen instanceof CarriageFlowPaletteScreen || CarriageFlowClient.previewMode(screen)) {
            return;
        }
        CreativeModeTab selected = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        if (isCarriageTab(selected) && INSTANCE.filter.hasAppliedFilter(screen.getMenu())) {
            INSTANCE.filter.saveScroll(((CreativeModeInventoryScreenAccessor) screen).hexie$getScrollOffs());
        }
    }

    @Nullable
    private static SectionedGridPlanner.PlannedGrid<ItemStack> activeLayout(@Nullable CreativeModeInventoryScreen screen) {
        if (screen == null || screen instanceof CarriageFlowPaletteScreen || CarriageFlowClient.active(screen)) {
            return null;
        }
        CreativeModeTab selected = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        if (selected instanceof SectionedCreativeTab tab && tab.getType() == CreativeModeTab.Type.CATEGORY
                && !tab.hasSearchBar()) return tab.getLayout();
        if (isCarriageTab(selected) && INSTANCE.filter.hasAppliedFilter(screen.getMenu())) {
            SectionedGridPlanner.PlannedGrid<ItemStack> layout = INSTANCE.filter.activeLayout();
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
        INSTANCE.clearPin();
        if (isMainTab(tab)) {
            updateMainTab(screen, sectionedTab, true);
        } else {
            var items = screen.getMenu().items;
            items.clear();
            items.addAll(sectionedTab.getLayoutItems());
        }
    }

    private static long lastPresetRevision;
    private static CrhPanelStorage.CreativeStacks lastLocalStacks;
    private static SectionedGridPlanner.PlannedGrid<ItemStack> lastMainLayout;

    private static boolean isMainTab(CreativeModeTab tab) {
        return NeoForgeCreativeTabs.HEXIE_MAIN.isBound() && tab == NeoForgeCreativeTabs.HEXIE_MAIN.get();
    }

    private static void updateMainTab(CreativeModeInventoryScreen screen, SectionedCreativeTab tab, boolean entering) {
        var layout = tab.getLayout();
        var local = CrhPanelStorage.creativeStacks(entering);
        long revision = CustomClientAssetCache.presetRevision();
        if (!entering && revision == lastPresetRevision && local == lastLocalStacks && layout == lastMainLayout) return;

        var menu = screen.getMenu();
        List<ItemStack> presets = new ArrayList<>(CustomClientAssetCache.buildSyncedPresetStacks());
        presets.addAll(local.copies());
        menu.items.clear();
        menu.items.addAll(layout.layoutItems());
        appendSavedFreePaintPresets(menu.items, presets);
        lastPresetRevision = revision;
        lastLocalStacks = local;
        lastMainLayout = layout;
        // Vanilla selects the initial row on entry. Live manifest updates retain the user's scroll.
        if (!entering) menu.scrollTo(((CreativeModeInventoryScreenAccessor) screen).hexie$getScrollOffs());
    }

    private static void appendSavedFreePaintPresets(List<ItemStack> items, List<ItemStack> presets) {
        if (presets.isEmpty()) {
            return;
        }
        Set<ItemStack> seen = ItemStackLinkedSet.createTypeAndComponentsSet();
        for (ItemStack existing : items) {
            if (!existing.isEmpty()) {
                seen.add(existing);
            }
        }
        List<ItemStack> unique = new ArrayList<>(presets.size());
        for (ItemStack preset : presets) {
            if (!preset.isEmpty() && seen.add(preset)) {
                unique.add(preset);
            }
        }
        if (unique.isEmpty()) {
            return;
        }
        // Pad to the start of a fresh 9-column row so saved custom panels align cleanly at the bottom.
        int rem = items.size() % SectionedGridPlanner.COLUMNS;
        if (rem != 0) {
            for (int i = rem; i < SectionedGridPlanner.COLUMNS; i++) {
                items.add(ItemStack.EMPTY);
            }
        }
        items.addAll(unique);
    }

    public static boolean isSectionBannerSlot(Screen screen, @Nullable Slot slot) {
        if (slot == null || !(screen instanceof CreativeModeInventoryScreen creative)) {
            return false;
        }
        SectionedGridPlanner.PlannedGrid<ItemStack> layout = activeLayout(creative);
        if (layout == null || !layout.hasBanners()
                || !((CreativeModeInventoryScreenAccessor) creative).hexie$isCreativeSlot(slot)) {
            return false;
        }
        int slotIdx = slot.getSlotIndex();
        if (slotIdx < 0 || slotIdx >= 45) {
            return false;
        }
        int visibleRow = slotIdx / SectionedGridPlanner.COLUMNS;
        float scrollOffs = ((CreativeModeInventoryScreenAccessor) creative).hexie$getScrollOffs();
        int startRow = ((ItemPickerMenuAccessor) creative.getMenu()).hexie$getRowIndexForScroll(scrollOffs);
        return layout.isBannerRow(startRow + visibleRow);
    }

    public static void renderSectionBanners(CreativeModeInventoryScreen screen, GuiGraphics guiGraphics) {
        INSTANCE.renderSidebarDock(screen, guiGraphics);

        SectionedGridPlanner.PlannedGrid<ItemStack> layout = activeLayout(screen);
        if (layout == null || !layout.hasBanners()) {
            return;
        }
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        if (menu.slots.size() < 45) {
            return;
        }

        float scrollOffs = ((CreativeModeInventoryScreenAccessor) screen).hexie$getScrollOffs();
        int startRow = ((ItemPickerMenuAccessor) menu).hexie$getRowIndexForScroll(scrollOffs);
        int leftPos = screen.getGuiLeft();
        int topPos = screen.getGuiTop();
        Font font = Minecraft.getInstance().font;
        double elapsedSeconds = Util.getMillis() / 1000.0;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        for (int row = 0; row < 5; row++) {
            int absoluteRow = startRow + row;
            BannerSpec banner = layout.bannerAtRow(absoluteRow);
            if (banner == null) {
                continue;
            }
            Slot firstSlot = menu.slots.get(row * SectionedGridPlanner.COLUMNS);
            if (!((CreativeModeInventoryScreenAccessor) screen).hexie$isCreativeSlot(firstSlot)) {
                continue;
            }

            int x = leftPos + firstSlot.x - 1;
            int y = topPos + firstSlot.y - 1;
            List<ItemStack> sectionItems = banner.hasItemShowcase() ? layout.sectionItemsAtRow(absoluteRow) : List.of();
            boolean hasItems = banner.hasItemShowcase() && !sectionItems.isEmpty();

            if (banner.hasParallaxLayers() || hasItems) {
                renderParallaxBanner(guiGraphics, banner, absoluteRow, sectionItems, x, y, elapsedSeconds, scrollOffs);
            } else {
                ResourceLocation bannerTex = NeoForgeCreativeCatalogAdapter.toResourceLocation(banner.texture());
                if (bannerTex != null) {
                    guiGraphics.blit(
                            bannerTex, x, y, 0.0F, 0.0F,
                            BannerSpec.BANNER_WIDTH, BannerSpec.BANNER_HEIGHT,
                            BannerSpec.BANNER_WIDTH, BannerSpec.BANNER_HEIGHT);
                }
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
                int innerRight = innerX + BannerSpec.INNER_WIDTH;
                int innerBottom = innerY + BannerSpec.INNER_HEIGHT;
                guiGraphics.fill(innerX, innerY, innerRight, innerY + 1, 0x26FFFFFF);
                guiGraphics.fill(innerX, innerBottom - 1, innerRight, innerBottom, 0x36000000);
            }

            Component title = Component.translatable(banner.titleKey());
            int textWidth = font.width(title);
            int boxLeft = x + 2;
            int boxTop = y + 2;
            int boxBottom = y + BannerSpec.BANNER_HEIGHT - 2;
            int maxBoxRight = x + BannerSpec.BANNER_WIDTH - 2;
            int boxRight = Math.min(maxBoxRight, boxLeft + textWidth + 8);

            guiGraphics.fill(boxLeft, boxTop, boxRight, boxBottom, banner.overlayColor());

            int textX = boxLeft + 4;
            int textY = y + (BannerSpec.BANNER_HEIGHT - font.lineHeight + 1) / 2;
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
        if (sidebarAnimMode != SidebarAnimMode.COLLAPSING && CarriageFlowClient.active(screen)) return;
        int total = sidebarEntries.size();
        if (total <= SIDEBAR_VISIBLE_ROWS) return;
        int guiLeftPos = screen.getGuiLeft();
        int slotTop = screen.getGuiTop() + SIDEBAR_GRID_OFFSET_Y;
        int trackX = guiLeftPos - 3;
        int trackHeight = SIDEBAR_VISIBLE_ROWS * ItemIconButton.SLOT_SIZE;

        float offsetX = 0.0F;
        float dockAlpha = 1.0F;
        boolean animated = sidebarAnimMode != SidebarAnimMode.NONE;
        if (animated) {
            float elapsed = Util.getMillis() - sidebarAnimStartMs;
            float t = Mth.clamp(elapsed / sidebarAnimMode.total(visibleRows()), 0.0F, 1.0F);
            float distance = guiLeftPos - trackX;
            if (sidebarAnimMode == SidebarAnimMode.EXPANDING) {
                offsetX = (1.0F - easeOutBack(t)) * distance;
                dockAlpha = easeOutCubic(t);
            } else {
                offsetX = easeInBack(t) * distance;
                dockAlpha = 1.0F - easeInCubic(t);
            }
            if (dockAlpha <= 0.01F || guiLeftPos <= 0) {
                return;
            }
            gui.enableScissor(0, 0, guiLeftPos, screen.height);
            gui.pose().pushPose();
            gui.pose().translate(offsetX, 0.0F, 0.0F);
        }

        try {
            gui.fill(trackX, slotTop, trackX + 2, slotTop + trackHeight, scaleArgbAlpha(0x991E242E, dockAlpha));
            int maxScroll = total - SIDEBAR_VISIBLE_ROWS;
            int thumbHeight = Math.max(14, (trackHeight * SIDEBAR_VISIBLE_ROWS) / total);
            int thumbOffset = (trackHeight - thumbHeight) * sidebarScrollOffset / maxScroll;
            gui.fill(trackX, slotTop + thumbOffset, trackX + 2, slotTop + thumbOffset + thumbHeight,
                    scaleArgbAlpha(0xFF7CC8FF, dockAlpha));
            if (animated) gui.flush();
        } finally {
            if (animated) {
                gui.pose().popPose();
                gui.disableScissor();
            }
        }
    }

    private static void renderParallaxBanner(
            GuiGraphics guiGraphics,
            BannerSpec banner,
            int absoluteRow,
            List<ItemStack> sectionItems,
            int x,
            int y,
            double elapsedSeconds,
            float scrollOffs
    ) {
        int innerX = x + 1;
        int innerY = y + 1;
        int innerRight = innerX + BannerSpec.INNER_WIDTH;
        int innerBottom = innerY + BannerSpec.INNER_HEIGHT;

        guiGraphics.fill(x, y, x + BannerSpec.BANNER_WIDTH, y + BannerSpec.BANNER_HEIGHT, banner.borderColor());
        guiGraphics.flush();

        guiGraphics.enableScissor(innerX, innerY, innerRight, innerBottom);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        if (banner.hasParallaxLayers()) {
            for (BannerSpec.ParallaxLayer layer : banner.layers()) {
                renderSeamlessParallaxLayer(guiGraphics, layer, innerX, innerY, elapsedSeconds, scrollOffs);
            }
        } else {
            ResourceLocation bannerTex = NeoForgeCreativeCatalogAdapter.toResourceLocation(banner.texture());
            if (bannerTex != null) {
                guiGraphics.blit(
                        bannerTex, x, y, 0.0F, 0.0F,
                        BannerSpec.BANNER_WIDTH, BannerSpec.BANNER_HEIGHT,
                        BannerSpec.BANNER_WIDTH, BannerSpec.BANNER_HEIGHT);
            }
        }

        if (banner.hasItemShowcase() && !sectionItems.isEmpty()) {
            renderShowcaseItems(guiGraphics, banner.itemShowcase(), absoluteRow, sectionItems,
                    innerX, innerY, elapsedSeconds, scrollOffs);
        }

        guiGraphics.disableScissor();
    }

    private static void renderShowcaseItems(
            GuiGraphics guiGraphics,
            BannerSpec.ItemShowcase showcase,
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
        float drawY = viewportY + (BannerSpec.INNER_HEIGHT - itemDrawSize) * 0.5F;
        // Center rendered 3D items at z = 40 regardless of scale (renderItem adds +150 internally).
        float zOffset = 40.0F - 150.0F * scale;

        double scrollPx = elapsedSeconds * showcase.speedPxPerSec() + scrollOffs * showcase.scrollParallax();
        long firstSlot = (long) Math.floor((scrollPx - itemDrawSize) / pitch);
        long lastSlot = (long) Math.ceil((scrollPx + BannerSpec.INNER_WIDTH) / pitch);
        long bannerSeed = BannerSpec.bannerSeed(showcaseSeed, absoluteRow);

        long cachedCycle = Long.MIN_VALUE;
        int[] cachedPerm = null;

        for (long slotIdx = firstSlot; slotIdx <= lastSlot; slotIdx++) {
            float drawX = viewportX + (float) (slotIdx * (double) pitch - scrollPx);
            if (drawX + itemDrawSize <= viewportX || drawX >= viewportX + BannerSpec.INNER_WIDTH) {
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
                    cachedPerm = BannerSpec.shuffledCycle(bannerSeed, cycle, count);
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

    private static void renderSeamlessParallaxLayer(
            GuiGraphics guiGraphics,
            BannerSpec.ParallaxLayer layer,
            int viewportX,
            int viewportY,
            double elapsedSeconds,
            float scrollOffs
    ) {
        ResourceLocation layerTex = NeoForgeCreativeCatalogAdapter.toResourceLocation(layer.texture());
        if (layerTex == null) {
            return;
        }
        int tw = layer.textureWidth();
        int th = layer.textureHeight();
        double wrapped = BannerSpec.wrappedParallaxOffset(layer, elapsedSeconds, scrollOffs);
        int intOffset = (int) wrapped;
        float frac = (float) (wrapped - intOffset);

        guiGraphics.pose().pushPose();
        if (frac != 0.0F) {
            guiGraphics.pose().translate(-frac, 0.0F, 0.0F);
        }

        int targetWidth = frac == 0.0F ? BannerSpec.INNER_WIDTH : BannerSpec.INNER_WIDTH + 1;
        int drawn = 0;
        int u = intOffset;
        while (drawn < targetWidth) {
            int slice = Math.min(tw - u, targetWidth - drawn);
            guiGraphics.blit(
                    layerTex, viewportX + drawn, viewportY,
                    slice, BannerSpec.INNER_HEIGHT,
                    (float) u, 0.0F, slice, th, tw, th);
            drawn += slice;
            u = 0;
        }

        guiGraphics.pose().popPose();
    }

    public static void restoreMode(CreativeModeInventoryScreen screen) {
        INSTANCE.restoreCarriageScroll = true;
        INSTANCE.syncMenu(screen);
    }

    private void syncMenu(CreativeModeInventoryScreen screen) {
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        boolean carriageTab = isCarriageTab(tab);
        boolean preview = CarriageFlowClient.previewMode(screen);
        if (carriageTab && !preview) {
            if (restoreCarriageScroll || !filter.hasAppliedFilter(screen.getMenu())) {
                filter.updateMenuItem(screen.getMenu());
                float saved = filter.savedScroll();
                ((CreativeModeInventoryScreenAccessor) screen).hexie$setScrollOffs(saved);
                screen.getMenu().scrollTo(saved);
                restoreCarriageScroll = false;
            } else {
                filter.saveScroll(((CreativeModeInventoryScreenAccessor) screen).hexie$getScrollOffs());
            }
        }
        refreshSidebar(screen);
    }

    private static boolean tabShowsSidebar(@Nullable CreativeModeTab tab) {
        if (tab == null) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
        CreativeCatalog.TabSpec spec = NeoForgeCreativeCatalogAdapter.tab(id);
        return spec == null || spec.showSidebar();
    }

    private void refreshSidebar(CreativeModeInventoryScreen screen) {
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        boolean carriageTab = isCarriageTab(tab);
        boolean preview = CarriageFlowClient.previewMode(screen);
        long now = Util.getMillis();
        boolean changed = tab != lastSidebarTab;
        if (changed) {
            sidebarScrollOffset = 0;
            clearPin();
            sidebarAnimMode = SidebarAnimMode.NONE;
        } else if (carriageTab && preview != lastCarriagePreview) {
            sidebarAnimMode = preview ? SidebarAnimMode.COLLAPSING : SidebarAnimMode.EXPANDING;
            sidebarAnimStartMs = now;
        }
        lastSidebarTab = tab;
        lastCarriagePreview = preview;

        int left = screen.getGuiLeft(), top = screen.getGuiTop();
        if (flowSwitchBtn != null) {
            flowSwitchBtn.visible = carriageTab && CarriageFlowClient.canSwitchMode(screen);
            flowSwitchBtn.setPosition(left + SIDEBAR_SLOT_OFFSET_X, top + FLOW_SWITCH_OFFSET_Y);
            flowSwitchBtn.setToggled(!preview);
        }

        // While folding, keep displaying the previous immutable rows and their selection.
        float elapsed = now - sidebarAnimStartMs;
        if (sidebarAnimMode == SidebarAnimMode.COLLAPSING && !finished(elapsed)) {
            updateRows(left, top, elapsed);
            return;
        }
        if (sidebarAnimMode == SidebarAnimMode.COLLAPSING) sidebarAnimMode = SidebarAnimMode.NONE;
        var layout = tabShowsSidebar(tab) ? activeLayout(screen) : null;
        if (layout != sidebarLayout) {
            sidebarLayout = layout;
            sidebarEntries = entriesFor(layout);
            changed = true;
        }
        updateSelection(screen, changed);
        if (sidebarAnimMode == SidebarAnimMode.EXPANDING && finished(elapsed)) sidebarAnimMode = SidebarAnimMode.NONE;
        updateRows(left, top, elapsed);
    }

    private static List<SidebarEntry> entriesFor(@Nullable SectionedGridPlanner.PlannedGrid<ItemStack> layout) {
        if (layout == null || layout.sectionAnchors().size() < 2) return List.of();
        var entries = new ArrayList<SidebarEntry>(layout.sectionAnchors().size());
        for (var anchor : layout.sectionAnchors()) {
            ItemStack icon = NeoForgeCreativeCatalogAdapter.stackFor(anchor.iconItemId());
            if (icon.isEmpty()) {
                List<ItemStack> rowItems = layout.sectionItemsAtRow(anchor.bannerRow());
                if (!rowItems.isEmpty()) {
                    icon = rowItems.getFirst();
                }
            }
            entries.add(new SidebarEntry(
                    Component.translatable(anchor.labelKey()),
                    NeoForgeCreativeCatalogAdapter.toResourceLocation(anchor.iconTexture()),
                    icon,
                    anchor.bannerRow()));
        }
        return List.copyOf(entries);
    }

    private void clearPin() {
        pinnedSectionIndex = -1;
        pinnedScrollOffs = Float.NaN;
    }

    private int activeSection(CreativeModeInventoryScreen screen) {
        if (sidebarEntries.isEmpty()) return -1;
        float scroll = ((CreativeModeInventoryScreenAccessor) screen).hexie$getScrollOffs();
        if (pinnedSectionIndex >= 0 && pinnedSectionIndex < sidebarEntries.size()
                && Math.abs(scroll - pinnedScrollOffs) < 1.0E-4F) return pinnedSectionIndex;
        clearPin();
        int firstRow = ((ItemPickerMenuAccessor) screen.getMenu()).hexie$getRowIndexForScroll(scroll);
        return sidebarLayout.activeSectionIndexForStartRow(firstRow);
    }

    private void updateSelection(CreativeModeInventoryScreen screen, boolean changed) {
        int next = activeSection(screen);
        if (next >= 0 && (changed || next != sidebarActiveIndex)) {
            sidebarScrollOffset = Mth.clamp(sidebarScrollOffset, next - SIDEBAR_VISIBLE_ROWS + 1, next);
        }
        sidebarActiveIndex = next;
        int max = Math.max(0, sidebarEntries.size() - SIDEBAR_VISIBLE_ROWS);
        sidebarScrollOffset = Mth.clamp(sidebarScrollOffset, 0, max);
    }

    private int visibleRows() {
        return Math.min(SIDEBAR_VISIBLE_ROWS, sidebarEntries.size() - sidebarScrollOffset);
    }

    private boolean finished(float elapsed) {
        return sidebarEntries.isEmpty() || elapsed >= sidebarAnimMode.total(visibleRows());
    }

    private void updateRows(int left, int top, float elapsed) {
        int visible = visibleRows();
        for (int row = 0; row < sidebarSlots.length; row++) {
            ItemIconButton button = sidebarSlots[row];
            if (button == null) continue;
            button.visible = row < visible;
            if (!button.visible) {
                button.active = false;
                button.clearAnimationState();
                button.setToggled(false);
                button.setTooltipSuppressed(true);
                continue;
            }
            int index = sidebarScrollOffset + row;
            SidebarEntry entry = sidebarEntries.get(index);
            button.setPosition(left + SIDEBAR_SLOT_OFFSET_X, top + SIDEBAR_GRID_OFFSET_Y + row * ItemIconButton.SLOT_SIZE);
            button.setEntry(entry.label(), entry.iconTexture(), entry.icon());
            button.setToggled(index == sidebarActiveIndex);
            button.active = animate(button, left, elapsed, row, visible);
            button.setTooltipSuppressed(!button.active);
        }
    }

    private boolean animate(ItemIconButton button, int left, float elapsed, int row, int visible) {
        if (sidebarAnimMode == SidebarAnimMode.NONE) {
            button.clearAnimationState();
            return true;
        }
        float t = sidebarAnimMode.progress(elapsed, row, visible);
        if (sidebarAnimMode == SidebarAnimMode.COLLAPSING) {
            float ease = easeInCubic(t);
            button.setAnimationState(easeInBack(t) * POP_START_OFFSET_X, Mth.lerp(ease, 1, POP_MIN_SCALE),
                    1 - ease, left);
            return false;
        }
        float pop = easeOutBack(t);
        float alpha = easeOutCubic(Mth.clamp(t * 1.35F, 0.0F, 1.0F));
        button.setAnimationState((1 - pop) * POP_START_OFFSET_X, Mth.lerp(pop, POP_MIN_SCALE, 1), alpha, left);
        return alpha > 0.01F && left > 0;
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
        if (visibleSlotRow < 0 || visibleSlotRow >= visibleRows()) return;
        ItemIconButton button = sidebarSlots[visibleSlotRow];
        if (button == null || !button.visible || !button.active) return;
        int entryIdx = sidebarScrollOffset + visibleSlotRow;
        SidebarEntry entry = sidebarEntries.get(entryIdx);
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        float targetScroll = ((ItemPickerMenuAccessor) menu).hexie$getScrollForRowIndex(entry.targetRow());
        ((CreativeModeInventoryScreenAccessor) screen).hexie$setScrollOffs(targetScroll);
        menu.scrollTo(targetScroll);
        if (isCarriageTab(CreativeModeInventoryScreenAccessor.hexie$getSelectedTab())) {
            filter.saveScroll(targetScroll);
        }
        pinnedSectionIndex = entryIdx;
        pinnedScrollOffs = targetScroll;
        refreshSidebar(screen);
    }

    private static boolean isCarriageTab(@Nullable CreativeModeTab tab) {
        return tab != null && NeoForgeCreativeTabs.HEXIE_NORMAL_SPEED.isBound()
                && tab == NeoForgeCreativeTabs.HEXIE_NORMAL_SPEED.get();
    }

    private void onPlayerLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        filter.resetSession();
        lastLocalStacks = null;
        lastMainLayout = null;
        sidebarLayout = null;
        sidebarEntries = List.of();
        sidebarScrollOffset = 0;
        sidebarActiveIndex = -1;
        clearPin();
        lastSidebarTab = null;
        lastCarriagePreview = false;
        sidebarAnimMode = SidebarAnimMode.NONE;
        flowSwitchBtn = null;
        java.util.Arrays.fill(sidebarSlots, null);
    }

    private void onScreenInit(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof CarriageFlowPaletteScreen) return;
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) return;
        int guiLeft = screen.getGuiLeft();
        int guiTop = screen.getGuiTop();
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        filter.ensureMapping();

        Component switchLabel = Component.translatable("container." + HexieCore.MOD_ID + ".inventory.button.switch_mode");
        ItemStack switchFallbackIcon = new ItemStack(NeoForgeStationRegistries.CR_LOGO.get());
        flowSwitchBtn = new ItemIconButton(
                guiLeft + SIDEBAR_SLOT_OFFSET_X,
                guiTop + FLOW_SWITCH_OFFSET_Y,
                switchLabel,
                switchFallbackIcon,
                b -> {
                    b.setFocused(false);
                    Screen activeScreen = Minecraft.getInstance().screen;
                    if (activeScreen instanceof CreativeModeInventoryScreen creativeScreen) {
                        creativeScreen.setFocused(null);
                        CarriageFlowClient.toggleMode(creativeScreen);
                    }
                });
        flowSwitchBtn.setEntry(switchLabel, CARRIAGE_FLOW_ICON, switchFallbackIcon);
        flowSwitchBtn.setSwitchStyle(true);
        event.addListener(flowSwitchBtn);

        for (int r = 0; r < SIDEBAR_VISIBLE_ROWS; r++) {
            final int row = r;
            sidebarSlots[r] = new ItemIconButton(
                    guiLeft + SIDEBAR_SLOT_OFFSET_X,
                    guiTop + SIDEBAR_GRID_OFFSET_Y + r * ItemIconButton.SLOT_SIZE,
                    Component.empty(),
                    ItemStack.EMPTY,
                    b -> {
                        b.setFocused(false);
                        Screen activeScreen = Minecraft.getInstance().screen;
                        if (activeScreen instanceof CreativeModeInventoryScreen creativeScreen) {
                            creativeScreen.setFocused(null);
                            onSidebarSlotClicked(creativeScreen, row);
                        }
                    });
            sidebarSlots[r].visible = false;
            event.addListener(sidebarSlots[r]);
        }

        sidebarAnimMode = SidebarAnimMode.NONE;
        if (tab != lastSidebarTab) {
            sidebarScrollOffset = 0;
            clearPin();
        }
        lastSidebarTab = tab;
        lastCarriagePreview = CarriageFlowClient.previewMode(screen);
        restoreCarriageScroll = true;
        syncMenu(screen);
    }

    private void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        if (event.getScreen() instanceof CarriageFlowPaletteScreen) return;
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
        if (mx < dockLeft || mx >= dockRight || my < dockTop || my >= dockBottom) return;
        double delta = event.getScrollDeltaY();
        if (delta == 0.0) return;
        int maxScroll = sidebarEntries.size() - SIDEBAR_VISIBLE_ROWS;
        int step = delta > 0.0 ? -1 : 1;
        sidebarScrollOffset = Mth.clamp(sidebarScrollOffset + step, 0, maxScroll);
        refreshSidebar(screen);
        event.setCanceled(true);
    }

    private void onRender(ScreenEvent.Render.Pre event) {
        if (event.getScreen() instanceof CarriageFlowPaletteScreen) return;
        if (event.getScreen() instanceof CreativeModeInventoryScreen screen) {
            syncMenu(screen);
            CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
            if (tab instanceof SectionedCreativeTab sectioned && isMainTab(tab) && !tab.hasSearchBar()) {
                updateMainTab(screen, sectioned, false);
            }
        }
    }
}
