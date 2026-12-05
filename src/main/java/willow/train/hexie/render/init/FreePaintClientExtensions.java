package willow.train.hexie.render.init;

import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.render.item.FreePaintPanelItemRenderer;
import willow.train.hexie.render.item.FreePaintRoofItemRenderer;

/** Registers custom dynamic 3D item renderers for {@code hexie:free_paint_panel} and {@code hexie:free_paint_roof}. */
final class FreePaintClientExtensions {
    private FreePaintClientExtensions() {}

    static void registerItemExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return FreePaintPanelItemRenderer.getInstance();
            }
        }, HexieBridges.worldRegistry().blockInit().freePaintPanel().asItem());

        event.registerItem(new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return FreePaintRoofItemRenderer.getInstance();
            }
        }, HexieBridges.worldRegistry().blockInit().freePaintRoof().asItem());
    }
}
