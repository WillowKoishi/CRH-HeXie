package willow.train.hexie.ui.events.inventory;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.core.creative.CreativeCatalog;
import willow.train.hexie.core.creative.ItemBackground;

/** Drawn only by container-slot and HUD-hotbar hooks, never by the item/model renderer. */
public final class ItemBackgroundRenderer {
    private ItemBackgroundRenderer() {}

    public static void render(GuiGraphics gui, ItemStack stack, int x, int y) {
        if (stack.isEmpty()) {
            return;
        }
        ItemBackground background = CreativeCatalog.get().itemBackground(stack);
        if (background == null) {
            return;
        }
        int size = ItemBackground.FRAME_SIZE;
        int frame = background.frameAt(Util.getMillis());
        // Finish queued slot fills before the immediate texture blit. Item/decorations follow normally.
        gui.flush();
        gui.blit(background.texture(), x, y, 0.0F, (float) (frame * size),
                size, size, size, size * background.frames());
    }
}
