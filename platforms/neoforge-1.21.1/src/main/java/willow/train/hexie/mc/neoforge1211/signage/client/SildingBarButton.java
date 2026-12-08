package willow.train.hexie.mc.neoforge1211.signage.client;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractOptionSliderButton;
import net.minecraft.network.chat.Component;

/** Horizontal offset slider used by {@link TrainSpeedSignEditScreen}. */
public class SildingBarButton extends AbstractOptionSliderButton {
    private final Component label;
    private boolean clicked;

    public SildingBarButton(Minecraft minecraft, int x, int y, int width, int height, double value, Component label) {
        super(minecraft.options, x, y, width, height, value);
        this.value = value;
        this.label = label;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        this.setMessage(label.copy().append(Component.literal(" = " + String.format(Locale.ROOT, "%.3f", value - 0.5))));
    }

    @Override
    protected void applyValue() {}

    public void setValue(double value) {
        this.value = Math.max(0.0, Math.min(1.0, value));
        updateMessage();
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        super.onClick(mouseX, mouseY);
        this.clicked = true;
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        super.onRelease(mouseX, mouseY);
        this.clicked = false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!clicked) return false;
        this.setValue((mouseX - this.getX()) / (double) this.width);
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    public double getValue() {
        return value;
    }
}
