package willow.train.hexie.ui.screens.itrains.aqua;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Classic Mac OS X Aqua gel checkbox widget. */
public final class AquaCheckbox extends Button {
    private boolean checked;

    public AquaCheckbox(int x, int y, int w, int h, boolean checked, OnPress onPress) {
        super(x, y, w, h, Component.empty(), onPress, DEFAULT_NARRATION);
        this.checked = checked;
    }

    public void setChecked(boolean checked) {
        this.checked = checked;
    }

    @Override
    protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int u;
        if (!this.active) {
            u = 64;
        } else if (this.checked) {
            u = this.isHoveredOrFocused() ? 48 : 32;
        } else {
            u = this.isHoveredOrFocused() ? 16 : 0;
        }
        int ix = getX() + (width - 14) / 2;
        int iy = getY() + (height - 14) / 2;
        RenderSystem.enableBlend();
        gui.blit(AquaTheme.ATLAS, ix, iy, u, 80, 14, 14, AquaTheme.TEX_W, AquaTheme.TEX_H);
        RenderSystem.disableBlend();
    }
}
