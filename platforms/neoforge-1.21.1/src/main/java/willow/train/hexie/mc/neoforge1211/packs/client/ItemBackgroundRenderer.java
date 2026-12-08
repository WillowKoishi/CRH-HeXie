package willow.train.hexie.mc.neoforge1211.packs.client;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.creative.ItemBackgroundSpec;
import willow.train.hexie.mc.neoforge1211.packs.creative.NeoForgeCreativeCatalogAdapter;

/** Drawn only by container-slot and HUD-hotbar hooks, never by the item/model renderer. */
public final class ItemBackgroundRenderer {
    private ItemBackgroundRenderer() {}

    public static void render(GuiGraphics gui, ItemStack stack, int x, int y) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ItemBackgroundSpec background = NeoForgeCreativeCatalogAdapter.itemBackground(stack);
        if (background == null) {
            return;
        }
        ResourceLocation texture = NeoForgeCreativeCatalogAdapter.toResourceLocation(background.texture());
        if (texture == null) {
            return;
        }
        int size = ItemBackgroundSpec.FRAME_SIZE;
        int frame = background.frameAt(Util.getMillis());
        // Finish queued slot fills before the immediate texture blit. Item/decorations follow normally.
        gui.flush();
        gui.blit(texture, x, y, 0.0F, (float) (frame * size),
                size, size, size, size * background.frames());
    }
}
