package willow.train.hexie.mc.neoforge1211.base;

import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Button helper shared by HeXie custom GUI screens. */
public class HexieGuiButton extends Button {
    public HexieGuiButton(int x, int y, int width, int height, Component message, OnPress onPress) {
        super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
    }
}
