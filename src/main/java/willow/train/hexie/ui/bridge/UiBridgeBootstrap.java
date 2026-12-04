package willow.train.hexie.ui.bridge;

import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.ui.sticker.StickerClientController;

/** Composition hooks for the common and physical-client setup phases. */
public final class UiBridgeBootstrap {
    private UiBridgeBootstrap() {}

    public static void install() {
        var menus = new UiMenus();
        HexieBridges.registerUi(() -> menus);
    }

    public static void installClient() {
        HexieBridges.Client.registerClientCarriageUi(new ClientCarriageUi());
        StickerClientController.install();
        willow.train.hexie.ui.freeplace.FreePlaceClientController.install();
        willow.train.hexie.ui.paint.FreePaintClientController.install();
        willow.train.hexie.ui.modelworkbench.ModelWorkbenchClientController.install();
    }

    public static void registerScreens(RegisterMenuScreensEvent event) {
        ClientCarriageUi.registerScreens(event);
    }
}
