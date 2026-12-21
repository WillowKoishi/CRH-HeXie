package willow.train.hexie.mc.neoforge1211.flow;

import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.Slot;
import willow.train.hexie.flow.CarriageFlowLayout;
import willow.train.hexie.flow.CarriageFlowNavigationState;
import willow.train.hexie.flow.CarriageFlowNavigationState.SavedState;

public final class CarriageFlowView implements AutoCloseable {
    final CarriageFlowNavigation navigation = new CarriageFlowNavigation(this);
    final CarriageFlowGestures gestures = new CarriageFlowGestures(this);
    final CarriageFlowScene scene = new CarriageFlowScene(this);
    final CarriageFlowSchematicSlot schematic = new CarriageFlowSchematicSlot(this);

    final CreativeModeInventoryScreen host;
    final net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
    static final int width = CarriageFlowNavigationState.VIEW_WIDTH;
    static final int height = CarriageFlowNavigationState.VIEW_HEIGHT;
    CarriageFlowAssets.Catalog catalog;
    final List<CarriageFlowPreview> previews = new ArrayList<>();
    CarriageFlowLayout layout;
    private int generation = -1;
    float maxLength, visibleRadius;
    boolean openingPalette;
    private static final Map<ResourceLocation, SavedState> SAVED = new HashMap<>();
    final ResourceLocation tab;

    public CarriageFlowView(CreativeModeInventoryScreen host) { this.host = host; this.tab = CarriageFlowClient.tabId(host); init(); }

    private void init() {
        if (catalog == null || generation != CarriageFlowClient.resourceGeneration || previews.isEmpty()) load();
        maxLength = catalog.models().stream().map(m -> (float) m.length()).max(Float::compare).orElse(19f);
        float maxWidth = catalog.models().stream().map(m -> (float) m.width()).max(Float::compare).orElse(5f);
        float maxHeight = catalog.models().stream().map(m -> (float) m.height()).max(Float::compare).orElse(6f);
        // Fixed close-up: six blocks occupy 72 GUI pixels, regardless of carriage length.
        scene.sceneScale = CarriageFlowNavigationState.DEFAULT_SCENE_SCALE;
        visibleRadius = width / scene.sceneScale + maxWidth + maxHeight;
        scene.stripScale = CarriageFlowScene.STRIP_HEIGHT / 9f;
        scene.trackOriginY = CarriageFlowNavigationState.DEFAULT_TRACK_ORIGIN_Y;
        navigation.bind();
    }

    private void load() {
        // During a resource reload the current view can be newer than the tab snapshot.
        SavedState saved = layout != null ? navigation.save() : SAVED.get(tab);
        releasePreviews();
        generation = CarriageFlowClient.resourceGeneration;
        CarriageFlowPreviewCache.warmPreviews();
        catalog = CarriageFlowPreviewCache.catalog(CarriageFlowClient.page(host));
        List<CarriageFlowAssets.Model> usable = catalog.models();
        for (var model : usable) previews.add(CarriageFlowPreviewCache.preview(model.id()));
        if (!usable.isEmpty()) {
            layout = new CarriageFlowLayout(usable.stream().mapToDouble(CarriageFlowAssets.Model::length).toArray(),
                    usable.stream().mapToDouble(CarriageFlowAssets.Model::frontGap).toArray(),
                    usable.stream().mapToDouble(CarriageFlowAssets.Model::rearGap).toArray());
        } else layout = null;
        navigation.restore(saved);
    }

    public void render(GuiGraphics gui, int mouseX, int mouseY) {
        if (generation != CarriageFlowClient.resourceGeneration) init();
        schematic.syncSchematicSlot();
        gui.flush();
        gui.pose().pushPose();
        gui.pose().translate(host.getGuiLeft(), host.getGuiTop(), 0);
        try { scene.renderScene(gui, mouseX - host.getGuiLeft(), mouseY - host.getGuiTop()); }
        finally { gui.pose().popPose(); }
    }

    private void releasePreviews() {
        gestures.cancel();
        scene.clearHits();
        previews.clear();
    }

    @Override public void close() {
        schematic.restoreSchematicSlot();
        if (tab != null && layout != null) SAVED.put(tab, navigation.save());
        releasePreviews();
    }

    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return gestures.mouseScrolled(x, y, horizontal, vertical);
    }

    public boolean mouseClicked(double x, double y, int button) {
        return gestures.mouseClicked(x, y, button);
    }

    public boolean mouseDragged(double x, double y, int button, double dragX, double dragY) {
        return gestures.mouseDragged(x, y, button, dragX, dragY);
    }

    public boolean mouseReleased(double x, double y, int button) {
        return gestures.mouseReleased(x, y, button);
    }

    public boolean keyPressed(int key, int scan, int modifiers) {
        return gestures.keyPressed(key, scan, modifiers);
    }

    public boolean contains(double x, double y) {
        return gestures.contains(x, y);
    }

    boolean isSchematicSlot(Slot slot) {
        return schematic.isSchematicSlot(slot);
    }

    void restoreSchematicSlot() {
        schematic.restoreSchematicSlot();
    }
}
