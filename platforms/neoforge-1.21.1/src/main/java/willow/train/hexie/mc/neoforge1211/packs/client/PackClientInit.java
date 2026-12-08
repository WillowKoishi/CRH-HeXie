package willow.train.hexie.mc.neoforge1211.packs.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;

/**
 * Client-only bootstrap registering the 3 container-validated pack signage editor screens
 * ({@code D3-16}) on {@link RegisterMenuScreensEvent} and installing pure-client static head
 * shell SAT collision ({@code P1-21}).
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class PackClientInit {
    private PackClientInit() {}

    public static void install() {
        StaticHeadShellCollisionHook.install();
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(NeoForgeSignageRegistries.HEAD_NUMBER_MENU.get(), HeadNumberScreen::new);
        event.register(NeoForgeSignageRegistries.SS7D_NUMBER_MENU.get(), SS7DNumberScreen::new);
        event.register(NeoForgeSignageRegistries.CARRIAGE25_ENDFACE_MENU.get(), Carriage25EndFaceMarkingScreen::new);
    }
}
