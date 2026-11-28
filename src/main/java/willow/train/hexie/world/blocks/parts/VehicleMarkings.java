package willow.train.hexie.world.blocks.parts;

import willow.train.hexie.bridge.world.PartBlockBridge;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;

/** Content view shared by surface renderers and editing adapters. */
public interface VehicleMarkings extends PartBlockBridge.VehicleMarkingsView {
    @Override String[] fields();
    @Override String[] series25Fields();
    @Override PanelMarkingStyle markingStyle();
    @Override int markingColor();
    @Override boolean descriptionLeft();
    @Override boolean hasAnyMarkingText();
    @Override int markingSlot();
    @Override int harmony(int slot);
    @Override PartBlockBridge.PanelTextView panelText(int slot);
    @Override void setPanelText(int slot, PartBlockBridge.PanelTextView text);
    @Override void setHarmony(int slot, int direction);
    @Override void update(String[] fields, boolean descriptionLeft);
    @Override void updateFull(PanelMarkingStyle style, String[] fields, int color, boolean descriptionLeft);
    @Override void clearMarkingText();
    @Override void selectMarkingSlot(int slot);
    @Override void attachHarmony(int slot);
    @Override void toggleHarmony(int slot);
    @Override void toggleDescription();
}
