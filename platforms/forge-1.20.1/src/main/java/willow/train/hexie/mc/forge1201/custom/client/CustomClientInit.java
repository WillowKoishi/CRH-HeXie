package willow.train.hexie.mc.forge1201.custom.client;

import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.common.MinecraftForge;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.forge1201.custom.CustomClientHooks;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.forge1201.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.forge1201.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.forge1201.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.forge1201.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.forge1201.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.forge1201.itrains.client.ITrainsScreen;

/**
 * Client-only wiring for Z9 Custom studios/editors, Z0 iTrains Aqua screen, asset cache, and Channel F stickers.
 *
 * <p>ZERO {@code BlockEntityRenderer}s, ZERO manual {@code VertexConsumer} rendering, ZERO renderer-internal leaks:
 * all 3D studio turntables, sign previews, and world gizmos route exclusively through API-6 Channels B/D/E.
 */
public final class CustomClientInit {
    private CustomClientInit() {}

    public static void install(IEventBus modBus) {
        CustomClientHooks.setPaintHooks(
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    PanelConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be)
                            ? be.config() : CustomClientAssetCache.activeBrushPanelConfig();
                    mc.setScreen(new FreePaintStudioScreen(initial, cfg -> {
                        CustomClientAssetCache.setActiveBrushPanelConfig(cfg);
                        CustomNetworkHandlers.sendPaintPanelApply(pos, cfg);
                    }));
                },
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    RoofConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be)
                            ? be.config() : CustomClientAssetCache.activeBrushRoofConfig();
                    mc.setScreen(new FreePaintRoofStudioScreen(initial, cfg -> {
                        CustomClientAssetCache.setActiveBrushRoofConfig(cfg);
                        CustomNetworkHandlers.sendPaintRoofApply(pos, cfg);
                    }));
                },
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new FreePaintStudioScreen(
                            CustomClientAssetCache.activeBrushPanelConfig(),
                            CustomClientAssetCache::setActiveBrushPanelConfig));
                },
                (level, pos, isRoof, sample) -> {
                    if (isRoof) {
                        if (sample && level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
                            CustomClientAssetCache.setActiveBrushRoofConfig(be.config());
                        } else {
                            CustomNetworkHandlers.sendPaintRoofApply(pos, CustomClientAssetCache.activeBrushRoofConfig());
                        }
                    } else {
                        if (sample && level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
                            CustomClientAssetCache.setActiveBrushPanelConfig(be.config());
                        } else {
                            CustomNetworkHandlers.sendPaintPanelApply(pos, CustomClientAssetCache.activeBrushPanelConfig());
                        }
                    }
                    if (Minecraft.getInstance().player != null) {
                        Minecraft.getInstance().player.displayClientMessage(
                                Component.literal(sample ? "已取样当前涂装" : "已应用画笔涂装"), true);
                    }
                });

        CustomClientHooks.setStickerEditorOpener((pos, face, mode) ->
                Minecraft.getInstance().setScreen(new StickerEditorScreen(pos, face, mode)));

        CustomClientHooks.setStickerModeOpener(mode ->
                Minecraft.getInstance().setScreen(new StickerModeScreen(mode)));

        CustomClientHooks.setFreePlaceEditorOpener(pos -> {
            Minecraft mc = Minecraft.getInstance();
            FreePlaceConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)
                    ? be.config() : FreePlaceConfig.DEFAULT;
            mc.setScreen(new FreePlaceEditScreen(pos, initial));
        });

        CustomClientHooks.setWorkbenchHooks(
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    SceneConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be)
                            ? be.config() : SceneConfig.EMPTY;
                    mc.setScreen(new ModelWorkbenchScreen(pos, initial));
                },
                (pos, face) -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new ModelWorkbenchScreen(pos, SceneConfig.EMPTY));
                });

        CustomClientHooks.setITrainsOpener(payload -> {
            if (payload == null || payload.length == 0) return;
            ITrainsSnapshot snapshot = ITrainsSnapshot.readBuf(new FriendlyByteBuf(Unpooled.wrappedBuffer(payload)));
            Minecraft.getInstance().execute(() -> Minecraft.getInstance().setScreen(new ITrainsScreen(snapshot)));
        });

        CustomNetworkHandlers.setClientReceivers(
                CustomClientAssetCache::putLocalBlob,
                StickerClientController::onChunkSync,
                StickerClientController::hasStickerTouching);

        modBus.addListener(CustomClientInit::registerReloadListeners);
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            StickerClientController.clearAll();
            CustomClientAssetCache.clearAll();
        });
    }

    private static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> CustomClientAssetCache.clearAll());
    }
}
