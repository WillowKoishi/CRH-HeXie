package willow.train.hexie.mc.neoforge1211.flow;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.mc.neoforge1211.mixin.CreativeModeInventoryScreenAccessor;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgeCreativeTabs;
import willow.train.hexie.mc.neoforge1211.packs.client.HXInventoryEvents;

/**
 * Thin NeoForge 1.21.1 CarriageFlow visual vehicle catalog controller mounted into
 * {@link CreativeModeInventoryScreen}. Delegates page lookup to {@code :core}
 * {@link CarriageFlowCatalog} via {@link CarriageFlowAssetsAdapter}, manages per-tab
 * preview-mode toggle ({@code ↔}), reload/disconnect cache lifecycle, prefab slot
 * visibility, input routing, and non-conflicting scroll preservation with {@link HXInventoryEvents}.
 */
public final class CarriageFlowClient {
    public static volatile int resourceGeneration = 0;

    private static final Map<BlockId, Boolean> MODES = new HashMap<>();
    private static final Map<ResourceLocation, Float> ORIGINAL_SCROLL = new HashMap<>();
    private static final Map<CreativeModeInventoryScreen, ResourceLocation> OBSERVED = new WeakHashMap<>();
    private static final Map<CreativeModeInventoryScreen, Button> SWITCHES = new WeakHashMap<>();
    private static final Map<CreativeModeInventoryScreen, CarriageFlowView> VIEWS = new IdentityHashMap<>();

    private CarriageFlowClient() {}

    public static void register(IEventBus modBus) {
        CarriageFlowSchematicIcons.register(modBus);
        modBus.addListener(CarriageFlowPreviewCache::reloads);
        NeoForge.EVENT_BUS.addListener(CarriageFlowPreviewCache::onLoggingOut);
        NeoForge.EVENT_BUS.addListener(CarriageFlowPreviewCache::tickCache);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::initScreen);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::beforeRender);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::key);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::click);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::drag);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::releaseMouse);
        NeoForge.EVENT_BUS.addListener(CarriageFlowClient::scroll);
    }

    public static @Nullable ResourceLocation tabId(CreativeModeInventoryScreen screen) {
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        if (tab == null) {
            return null;
        }
        return BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
    }

    public static @Nullable CarriageFlowCatalog.PageSpec page(CreativeModeInventoryScreen screen) {
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        if (tab == null || tab.getType() != CreativeModeTab.Type.CATEGORY) {
            return null;
        }
        return CarriageFlowAssetsAdapter.page(tabId(screen));
    }

    private static boolean hexieTab(CreativeModeInventoryScreen screen) {
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        return tab != null && NeoForgeCreativeTabs.HEXIE_NORMAL_SPEED.isBound()
                && tab == NeoForgeCreativeTabs.HEXIE_NORMAL_SPEED.get();
    }

    public static boolean canSwitchMode(CreativeModeInventoryScreen screen) {
        CarriageFlowCatalog.PageSpec page = page(screen);
        return page != null && page.switchable();
    }

    public static boolean previewMode() {
        return Minecraft.getInstance().screen instanceof CreativeModeInventoryScreen screen && previewMode(screen);
    }

    public static boolean previewMode(CreativeModeInventoryScreen screen) {
        CarriageFlowCatalog.PageSpec page = page(screen);
        return page != null && MODES.getOrDefault(page.tabId(), page.defaultPreview());
    }

    public static boolean active(Screen screen) {
        return screen instanceof CreativeModeInventoryScreen creative
                && !(screen instanceof CarriageFlowPaletteScreen)
                && previewMode(creative);
    }

    public static boolean hiddenSlot(Screen screen, Slot slot) {
        if (slot == null || slot.index >= 45 || !active(screen)) {
            return false;
        }
        CarriageFlowView view = VIEWS.get(screen);
        return view == null || !view.isSchematicSlot(slot);
    }

    public static void restoreSlots(CreativeModeInventoryScreen screen) {
        CarriageFlowView view = VIEWS.get(screen);
        if (view != null) {
            view.restoreSchematicSlot();
        }
    }

    public static void captureOriginal(CreativeModeInventoryScreen screen) {
        if (screen instanceof CarriageFlowPaletteScreen || hexieTab(screen) || previewMode(screen)) {
            return;
        }
        ResourceLocation id = tabId(screen);
        if (id != null && id.equals(OBSERVED.get(screen))) {
            ORIGINAL_SCROLL.put(id, ((CreativeModeInventoryScreenAccessor) screen).hexie$getScrollOffs());
        }
    }

    public static void toggleMode(CreativeModeInventoryScreen screen) {
        CarriageFlowCatalog.PageSpec page = page(screen);
        if (page == null || !page.switchable()) {
            return;
        }
        boolean preview = previewMode(screen);
        removed(screen);
        MODES.put(page.tabId(), !preview);
        OBSERVED.remove(screen);
        CreativeModeTab tab = CreativeModeInventoryScreenAccessor.hexie$getSelectedTab();
        if (tab != null) {
            ((CreativeModeInventoryScreenAccessor) screen).hexie$selectTab(tab);
        }
        if (hexieTab(screen)) {
            HXInventoryEvents.restoreMode(screen);
        }
        syncOriginal(screen);
    }

    private static void initScreen(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)
                || screen instanceof CarriageFlowPaletteScreen) {
            return;
        }
        Button button = Button.builder(Component.literal("↔"), b -> toggleMode(screen))
                .bounds(screen.getGuiLeft() - 22, screen.getGuiTop() + 14, 20, 20)
                .tooltip(Tooltip.create(Component.translatable("container.hexie.inventory.button.switch_mode")))
                .build();
        button.visible = !hexieTab(screen) && canSwitchMode(screen);
        SWITCHES.put(screen, button);
        event.addListener(button);
        OBSERVED.remove(screen);
    }

    private static void syncOriginal(CreativeModeInventoryScreen screen) {
        Button button = SWITCHES.get(screen);
        if (button != null) {
            button.visible = !hexieTab(screen) && canSwitchMode(screen);
        }
        if (hexieTab(screen) || page(screen) == null || previewMode(screen)) {
            OBSERVED.remove(screen);
            return;
        }
        ResourceLocation id = tabId(screen);
        if (id != null && !id.equals(OBSERVED.get(screen))) {
            float scroll = ORIGINAL_SCROLL.getOrDefault(id, 0f);
            ((CreativeModeInventoryScreenAccessor) screen).hexie$setScrollOffs(scroll);
            screen.getMenu().scrollTo(scroll);
            OBSERVED.put(screen, id);
        } else {
            captureOriginal(screen);
        }
    }

    private static void beforeRender(ScreenEvent.Render.Pre event) {
        if (event.getScreen() instanceof CreativeModeInventoryScreen screen
                && !(screen instanceof CarriageFlowPaletteScreen)) {
            syncOriginal(screen);
        }
    }

    static void closeViews() {
        VIEWS.values().forEach(CarriageFlowView::close);
        VIEWS.clear();
    }

    public static void render(CreativeModeInventoryScreen screen, GuiGraphics gui, int x, int y) {
        if (!active(screen)) {
            removed(screen);
            return;
        }
        CarriageFlowView previous = VIEWS.get(screen);
        ResourceLocation curTab = tabId(screen);
        if (previous != null && !Objects.equals(previous.tab, curTab)) {
            removed(screen);
        }
        VIEWS.computeIfAbsent(screen, CarriageFlowView::new).render(gui, x, y);
    }

    public static void removed(CreativeModeInventoryScreen screen) {
        captureOriginal(screen);
        HXInventoryEvents.captureLegacyScroll(screen);
        CarriageFlowView view = VIEWS.get(screen);
        if (view != null && !view.openingPalette) {
            VIEWS.remove(screen);
            view.close();
        }
    }

    static void release(CarriageFlowView view) {
        VIEWS.remove(view.host);
        view.close();
    }

    private static void click(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!active(event.getScreen())) {
            return;
        }
        CreativeModeInventoryScreen screen = (CreativeModeInventoryScreen) event.getScreen();
        CarriageFlowView view = VIEWS.get(screen);
        double x = event.getMouseX() - screen.getGuiLeft();
        double y = event.getMouseY() - screen.getGuiTop();
        if (view != null && view.contains(x, y)) {
            view.mouseClicked(x, y, event.getButton());
            event.setCanceled(true);
        }
    }

    private static void drag(ScreenEvent.MouseDragged.Pre event) {
        if (!active(event.getScreen())) {
            return;
        }
        CarriageFlowView view = VIEWS.get(event.getScreen());
        if (view != null && view.mouseDragged(
                event.getMouseX() - view.host.getGuiLeft(),
                event.getMouseY() - view.host.getGuiTop(),
                event.getMouseButton(), event.getDragX(), event.getDragY())) {
            event.setCanceled(true);
        }
    }

    private static void releaseMouse(ScreenEvent.MouseButtonReleased.Pre event) {
        CarriageFlowView view = VIEWS.get(event.getScreen());
        if (view != null && view.mouseReleased(
                event.getMouseX() - view.host.getGuiLeft(),
                event.getMouseY() - view.host.getGuiTop(),
                event.getButton())) {
            event.setCanceled(true);
        }
    }

    private static void scroll(ScreenEvent.MouseScrolled.Pre event) {
        if (!active(event.getScreen())) {
            return;
        }
        CreativeModeInventoryScreen screen = (CreativeModeInventoryScreen) event.getScreen();
        CarriageFlowView view = VIEWS.get(screen);
        double x = event.getMouseX() - screen.getGuiLeft();
        double y = event.getMouseY() - screen.getGuiTop();
        if (view != null && view.contains(x, y)) {
            view.mouseScrolled(x, y, event.getScrollDeltaX(), event.getScrollDeltaY());
            event.setCanceled(true);
        }
    }

    private static void key(ScreenEvent.KeyPressed.Pre event) {
        if (!active(event.getScreen())) {
            return;
        }
        CarriageFlowView view = VIEWS.get(event.getScreen());
        if (view != null && view.keyPressed(event.getKeyCode(), event.getScanCode(), event.getModifiers())) {
            event.setCanceled(true);
        }
    }
}
