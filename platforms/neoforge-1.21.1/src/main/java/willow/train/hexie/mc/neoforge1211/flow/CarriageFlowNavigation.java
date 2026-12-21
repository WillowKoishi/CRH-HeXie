package willow.train.hexie.mc.neoforge1211.flow;

import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import org.joml.Matrix4f;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.flow.CarriageFlowNavigationState;
import willow.train.hexie.flow.CarriageFlowNavigationState.ModelDims;
import willow.train.hexie.flow.CarriageFlowNavigationState.SavedState;

/** The core owns motion and gesture state. This adapter binds the live inventory and its preview meshes. */
final class CarriageFlowNavigation {
    final CarriageFlowNavigationState state = new CarriageFlowNavigationState(now());
    private final CarriageFlowView view;

    CarriageFlowNavigation(CarriageFlowView view) {
        this.view = view;
    }

    static double now() {
        return System.nanoTime() / 1_000_000_000.0;
    }

    void bind() {
        var dimensions = view.catalog.models().stream()
                .map(model -> new ModelDims(model.width(), model.height(), model.length())).toList();
        state.bindScene(view.layout, dimensions, Math.max(0, view.maxLength / 2 - 3),
                view.scene.sceneScale, view.scene.trackOriginY);
    }

    SavedState save() {
        var id = view.catalog.models().get(view.layout.model(state.selected())).id();
        return state.save(new BlockId(id.getNamespace(), id.getPath()));
    }

    void restore(SavedState saved) {
        double time = now();
        state.reset(time);
        if (view.layout == null || saved == null) return;
        var id = ResourceLocation.fromNamespaceAndPath(saved.modelId().namespace(), saved.modelId().path());
        var models = view.catalog.models();
        for (int i = 0; i < models.size(); i++) {
            if (!id.equals(models.get(i).id())) continue;
            long index = CarriageFlowNavigationState.resolveSavedIndex(view.layout, saved.index(), i);
            state.restore(saved, index, view.layout.center(index), time);
            return;
        }
    }

    void animate() {
        long previous = state.selected();
        state.animate(now(), view.gestures.stripPress != null, view.gestures.draggingStrip);
        if (state.selected() != previous) changedSelection();
    }

    void select(long index) {
        if (view.layout == null) return;
        state.select(index, view.layout, now(), view.gestures.stripPress != null, view.gestures.draggingStrip);
        changedSelection();
    }

    private void changedSelection() {
        view.gestures.carriagePress = null;
        view.scene.selectedTransform = null;
        view.scene.hovered = null;
        view.schematic.syncSchematicSlot();
    }

    void cycle(int delta) {
        state.cycle(delta, now(), view.gestures.stripPress != null, view.gestures.draggingStrip);
    }

    Matrix4f localCamera(double focusZ) {
        float scale = view.scene.sceneScale;
        return new Matrix4f().translate(CarriageFlowView.width / 2f, view.scene.trackOriginY, 200)
                .scale(scale, -scale, scale)
                .rotateX((float) Math.toRadians(CarriageFlowNavigationState.CAMERA_PITCH))
                .rotateY((float) Math.toRadians(state.yaw()))
                .translate(0, 0, (float) -focusZ);
    }

    void updatePanDrag(double x, double y) {
        long previous = state.selected();
        state.updatePanDrag(x, y, now());
        view.scene.hovered = null;
        if (state.selected() != previous) changedSelection();
    }

    void activateControl(int control) {
        long previous = state.selected();
        if (!state.activateControl(control, now())) return;
        if (state.selected() != previous) changedSelection();
        view.scene.hovered = null;
        view.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1));
    }
}
