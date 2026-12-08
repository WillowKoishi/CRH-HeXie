package willow.train.hexie.mc.neoforge1211.signage.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.GuiText;

/** Scaled {@link ItemStack} icon widget shared by HeXie custom GUI screens. */
public class RenderableItem {
    private final ItemStack stack;
    private Font font;
    private boolean renderCount = false;
    private int width = 16, height = 16;

    public RenderableItem(ItemStack stack, int width, int height) {
        this.stack = stack;
        this.font = Minecraft.getInstance().font;
        this.width = width;
        this.height = height;
    }

    public void render(@Nullable GuiGraphics pose, ItemRenderer renderer, int x, int y, int width, int height) {
        if (stack == null) {
            return;
        }
        renderItem(pose, stack, x, y, width, height);
        if (renderCount && stack.isStackable() && stack.getCount() > 1 && pose != null) {
            String count = String.valueOf(stack.getCount());
            int w = font.width(count);
            GuiText.draw(pose, font, count, x + width - w, y + height - font.lineHeight, 0xffffff);
        }
    }

    public void render(@Nullable GuiGraphics pose, ItemRenderer renderer, int x, int y) {
        render(pose, renderer, x, y, width, height);
    }

    public void renderCentered(@Nullable GuiGraphics pose, ItemRenderer renderer, int centerX, int centerY,
                               int width, int height) {
        render(pose, renderer, centerX - width / 2, centerY - height / 2);
    }

    public void renderCentered(@Nullable GuiGraphics pose, ItemRenderer renderer, int centerX, int centerY) {
        renderCentered(pose, renderer, centerX, centerY, width, height);
    }

    private void renderItem(@Nullable GuiGraphics graphics, ItemStack item, int x, int y, int width, int height) {
        if (graphics == null) {
            GuiGraphics fallback = new GuiGraphics(
                    Minecraft.getInstance(), Minecraft.getInstance().renderBuffers().bufferSource());
            renderItem(fallback, item, x, y, width, height);
            fallback.flush();
            return;
        }
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(width / 16.0F, height / 16.0F, 1.0F);
        graphics.renderItem(item, 0, 0);
        graphics.pose().popPose();
    }
}
