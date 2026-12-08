package willow.train.hexie.mc.forge1201.signage;

import willow.train.hexie.signage.PanelMarkingStyle;

/** Content view shared by exterior marking renderers, attachment pick/remove handlers, and editors. */
public interface VehicleMarkings {
    String[] fields();

    String[] series25Fields();

    PanelMarkingStyle markingStyle();

    int markingColor();

    boolean descriptionLeft();

    boolean hasAnyMarkingText();

    int markingSlot();

    int harmony(int slot);

    PanelText panelText(int slot);

    void setPanelText(int slot, PanelText text);

    void setHarmony(int slot, int direction);

    void update(String[] fields, boolean descriptionLeft);

    void updateFull(PanelMarkingStyle style, String[] fields, int color, boolean descriptionLeft);

    void clearMarkingText();

    void selectMarkingSlot(int slot);

    void attachHarmony(int slot);

    void toggleHarmony(int slot);

    void toggleDescription();
}
