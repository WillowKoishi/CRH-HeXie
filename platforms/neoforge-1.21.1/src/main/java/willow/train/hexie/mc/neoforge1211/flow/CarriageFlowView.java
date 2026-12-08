package willow.train.hexie.mc.neoforge1211.flow;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.flow.CarriageFlowLayout;
import willow.train.hexie.flow.CarriageFlowNavigationState;
import willow.train.hexie.flow.CarriageFlowPreviewEmitter;

import static willow.train.hexie.flow.CarriageFlowPanBounds.BOTTOM;
import static willow.train.hexie.flow.CarriageFlowPanBounds.TOP;

/**
 * Thin NeoForge 1.21.1 active CarriageFlow view bound to an open {@link CreativeModeInventoryScreen},
 * delegating all consist layout, orbit/pan/inertia state, and save/restore math to {@code :core}
 * ({@link CarriageFlowLayout}, {@link CarriageFlowNavigationState}).
 */
public final class CarriageFlowView implements AutoCloseable {
    static final int WIDTH = CarriageFlowNavigationState.VIEW_WIDTH;
    static final int HEIGHT = CarriageFlowNavigationState.VIEW_HEIGHT;

    private static final Map<ResourceLocation, CarriageFlowNavigationState.SavedState> SAVED = new HashMap<>();

    final CarriageFlowNavigationState navigation = new CarriageFlowNavigationState(nowSeconds());
    final CarriageFlowGestures gestures = new CarriageFlowGestures(this);
    final CarriageFlowScene scene = new CarriageFlowScene(this);
    final CarriageFlowSchematicSlot schematicSlot = new CarriageFlowSchematicSlot(this);

    final CreativeModeInventoryScreen host;
    final Minecraft minecraft = Minecraft.getInstance();
    final @Nullable ResourceLocation tab;

    CarriageFlowAssetsAdapter.LoadedCatalog catalog = CarriageFlowAssetsAdapter.LoadedCatalog.EMPTY;
    final List<CarriageFlowPreviewEmitter> previews = new ArrayList<>();
    List<CarriageFlowNavigationState.ModelDims> modelDims = List.of();
    @Nullable CarriageFlowLayout layout;

    private int generation = -1;
    float maxLength, focusDistance, visibleRadius;
    boolean openingPalette;

    public CarriageFlowView(CreativeModeInventoryScreen host) {
        this.host = host;
        this.tab = CarriageFlowClient.tabId(host);
        init();
    }

    static double nowSeconds() {
        return System.nanoTime() / 1_000_000_000.0;
    }

    private void init() {
        if (generation != CarriageFlowClient.resourceGeneration || previews.isEmpty()) {
            load();
        }
        maxLength = catalog.models().stream().map(m -> (float) m.length()).max(Float::compare).orElse(19f);
        float maxWidth = catalog.models().stream().map(m -> (float) m.width()).max(Float::compare).orElse(5f);
        float maxHeight = catalog.models().stream().map(m -> (float) m.height()).max(Float::compare).orElse(6f);
        // Fixed close-up: six blocks occupy 72 GUI pixels, regardless of carriage length.
        scene.sceneScale = CarriageFlowNavigationState.DEFAULT_SCENE_SCALE;
        focusDistance = Math.max(0f, maxLength / 2f - 3f);
        visibleRadius = WIDTH / scene.sceneScale + maxWidth + maxHeight;
        scene.stripScale = CarriageFlowScene.STRIP_HEIGHT / 9f;
        // Leave room for the near end below the track focus with the steeper roof view.
        scene.trackOriginY = TOP + (BOTTOM - TOP) * 0.65f;
        navigation.bindScene(layout, modelDims, focusDistance, scene.sceneScale, scene.trackOriginY);
    }

    private void load() {
        previews.clear();
        generation = CarriageFlowClient.resourceGeneration;
        CarriageFlowPreviewCache.warmPreviews();
        CarriageFlowAssetsAdapter.LoadedCatalog loaded =
                CarriageFlowPreviewCache.catalog(CarriageFlowClient.page(host));

        List<CarriageFlowCatalog.ModelSpec> usable = new ArrayList<>(loaded.models().size());
        List<CarriageFlowNavigationState.ModelDims> dims = new ArrayList<>(loaded.models().size());
        for (CarriageFlowCatalog.ModelSpec model : loaded.models()) {
            CarriageFlowPreviewEmitter preview = CarriageFlowPreviewCache.preview(model.id());
            if (preview != null) {
                usable.add(model);
                previews.add(preview);
                dims.add(model.dims());
            }
        }
        catalog = new CarriageFlowAssetsAdapter.LoadedCatalog(
                new CarriageFlowCatalog.Catalog(usable, loaded.errors()),
                loaded.schematics());
        modelDims = List.copyOf(dims);

        if (!usable.isEmpty()) {
            layout = new CarriageFlowLayout(
                    usable.stream().mapToDouble(CarriageFlowCatalog.ModelSpec::length).toArray(),
                    usable.stream().mapToDouble(CarriageFlowCatalog.ModelSpec::frontGap).toArray(),
                    usable.stream().mapToDouble(CarriageFlowCatalog.ModelSpec::rearGap).toArray());
        } else {
            layout = null;
        }

        double now = nowSeconds();
        navigation.reset(now);
        gestures.resetPresses();
        scene.clearPickState();

        CarriageFlowNavigationState.SavedState saved = tab != null ? SAVED.get(tab) : null;
        if (layout != null && saved != null) {
            int match = -1;
            for (int i = 0; i < usable.size(); i++) {
                if (usable.get(i).id().equals(saved.modelId())) {
                    match = i;
                    break;
                }
            }
            if (match >= 0) {
                long resolvedIndex = CarriageFlowNavigationState.resolveSavedIndex(layout, saved.index(), match);
                navigation.restore(saved, resolvedIndex, layout.center(resolvedIndex), now);
            }
        }
    }

    void animateNavigation() {
        long prevSelected = navigation.selected();
        navigation.animate(nowSeconds(), gestures.stripPress != null, gestures.draggingStrip,
                layout, modelDims, scene.sceneScale, scene.trackOriginY);
        if (navigation.selected() != prevSelected) {
            onSelectionChanged();
        }
    }

    void selectCarriage(long index) {
        if (layout == null) {
            return;
        }
        gestures.carriagePress = null;
        navigation.select(index, layout, nowSeconds(),
                gestures.stripPress != null, gestures.draggingStrip);
        onSelectionChanged();
    }

    void cycleView(int delta) {
        long prevSelected = navigation.selected();
        navigation.cycle(delta, nowSeconds(), gestures.stripPress != null, gestures.draggingStrip);
        if (navigation.selected() != prevSelected) {
            onSelectionChanged();
        }
    }

    void scrollPan(int step) {
        navigation.scrollPan(step, layout, modelDims, scene.sceneScale, scene.trackOriginY);
    }

    void beginStripPress() {
        long prevSelected = navigation.selected();
        navigation.beginStripPress(nowSeconds());
        if (navigation.selected() != prevSelected) {
            onSelectionChanged();
        }
    }

    void startPan(double x, double y, double startedAt) {
        long prevSelected = navigation.selected();
        navigation.startPan(x, y, startedAt, nowSeconds());
        if (navigation.selected() != prevSelected) {
            onSelectionChanged();
        }
    }

    void updatePanDrag(double x, double y) {
        long prevSelected = navigation.selected();
        scene.hovered = null;
        navigation.updatePanDrag(x, y, layout, modelDims, nowSeconds(), scene.sceneScale, scene.trackOriginY);
        if (navigation.panSnapCaptured()) {
            gestures.carriagePress = null;
        }
        if (navigation.selected() != prevSelected) {
            onSelectionChanged();
        }
    }

    void activateControl(int control) {
        long prevSelected = navigation.selected();
        if (navigation.activateControl(control, layout, modelDims, nowSeconds(),
                scene.sceneScale, scene.trackOriginY)) {
            scene.hovered = null;
            if (navigation.selected() != prevSelected) {
                onSelectionChanged();
            }
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        }
    }

    private void onSelectionChanged() {
        scene.clearPickState();
        schematicSlot.syncSchematicSlot();
    }

    /** Returns the currently selected carriage model specification, or {@code null} when empty. */
    public @Nullable CarriageFlowCatalog.ModelSpec selectedModel() {
        if (layout == null || catalog.models().isEmpty()) {
            return null;
        }
        return catalog.models().get(layout.model(navigation.selected()));
    }

    /** Returns the prototype prefab floppy stack for the currently selected carriage, or {@link ItemStack#EMPTY}. */
    public ItemStack selectedSchematic() {
        CarriageFlowCatalog.ModelSpec model = selectedModel();
        return model == null ? ItemStack.EMPTY : catalog.schematicFor(model.id());
    }

    public void render(GuiGraphics gui, int mouseX, int mouseY) {
        if (generation != CarriageFlowClient.resourceGeneration) {
            init();
        }
        schematicSlot.syncSchematicSlot();
        gui.flush();
        gui.pose().pushPose();
        gui.pose().translate(host.getGuiLeft(), host.getGuiTop(), 0);
        try {
            scene.renderScene(gui, mouseX - host.getGuiLeft(), mouseY - host.getGuiTop());
        } finally {
            gui.pose().popPose();
        }
    }

    boolean isSchematicSlot(Slot slot) {
        return schematicSlot.isSchematicSlot(slot);
    }

    void restoreSchematicSlot() {
        schematicSlot.restoreSchematicSlot();
    }

    @Override
    public void close() {
        navigation.cancelInteractions();
        gestures.resetPresses();
        schematicSlot.restoreSchematicSlot();
        if (tab != null && layout != null && !catalog.models().isEmpty()) {
            BlockId currentId = catalog.models().get(layout.model(navigation.selected())).id();
            SAVED.put(tab, navigation.save(currentId));
        }
        previews.clear();
    }

    public boolean mouseScrolled(double x, double y, double h, double v) { return gestures.mouseScrolled(x, y, h, v); }
    public boolean mouseClicked(double x, double y, int btn) { return gestures.mouseClicked(x, y, btn); }
    public boolean mouseDragged(double x, double y, int btn, double dx, double dy) { return gestures.mouseDragged(x, y, btn, dx, dy); }
    public boolean mouseReleased(double x, double y, int btn) { return gestures.mouseReleased(x, y, btn); }
    public boolean keyPressed(int key, int scan, int mods) { return gestures.keyPressed(key, scan, mods); }
    public boolean contains(double x, double y) { return gestures.contains(x, y); }
}
