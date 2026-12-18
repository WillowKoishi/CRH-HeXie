package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.io.IOException;
import java.util.Map;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;

final class CarriageFlowPreviewCache {
    static void shaders(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "carriage_preview"),
                    DefaultVertexFormat.POSITION_TEX), shader -> CarriageFlowPreview.shader = shader);
        } catch (IOException e) { throw new IllegalStateException("Cannot load carriage preview shader", e); }
    }

    static void reloads(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            clearPreviews();
            CarriageFlowPages.reload(resources);
            var requested = new java.util.LinkedHashSet<net.minecraft.resources.ResourceLocation>();
            for (var page : CarriageFlowPages.all()) requested.addAll(page.carriages());
            assets = CarriageFlowAssets.load(resources, java.util.List.copyOf(requested));
            CarriageFlowClient.resourceGeneration++;
        });
    }

    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) {
            mc.execute(CarriageFlowPreviewCache::clearPreviews);
        } else {
            clearPreviews();
        }
    }

    private static CarriageFlowAssets.Catalog assets = new CarriageFlowAssets.Catalog(java.util.List.of(), java.util.List.of());
    private static final Map<net.minecraft.resources.ResourceLocation, CarriageFlowPreview> PREVIEWS = new java.util.HashMap<>();
    private static final java.util.Set<net.minecraft.resources.ResourceLocation> FAILED = new java.util.HashSet<>();
    private static net.minecraft.client.multiplayer.ClientLevel previewLevel;
    private static boolean previewsReady;

    private static void clearPreviews() {
        // Views borrow meshes; only the cache owns their lifetime.
        CarriageFlowClient.closeViews();
        PREVIEWS.values().forEach(CarriageFlowPreview::close);
        PREVIEWS.clear();
        FAILED.clear();
        previewLevel = null;
        previewsReady = false;
        CrhBlueprintFlowAdapter.clearCache();
        CarriageFlowRenderLayer.releaseTarget();
    }

    static void tickCache(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (previewLevel != mc.level) changeLevel(mc.level);
        if (!previewsReady && mc.level != null && mc.getOverlay() == null) warmPreviews();
    }

    private static void changeLevel(net.minecraft.client.multiplayer.ClientLevel level) {
        clearPreviews();
        previewLevel = level;
    }

    static void warmPreviews() {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (previewLevel != level) changeLevel(level);
        if (level == null || previewsReady) return;
        var geometry = new CarriageFlowPreview.PickGeometryPool();
        for (var model : assets.models()) {
            if (PREVIEWS.containsKey(model.id()) || FAILED.contains(model.id())) continue;
            try { PREVIEWS.put(model.id(), new CarriageFlowPreview(model, geometry)); }
            catch (RuntimeException e) {
                FAILED.add(model.id());
                HexieNeoForgeMod.LOGGER.warn("Could not bake carriage preview {}", model.id(), e);
            }
        }
        previewsReady = true;
    }

    static CarriageFlowAssets.Catalog catalog(CarriageFlowPages.Page page) {
        if (page == null) return new CarriageFlowAssets.Catalog(java.util.List.of(), assets.errors());
        var byId = new java.util.HashMap<net.minecraft.resources.ResourceLocation, CarriageFlowAssets.Model>();
        for (var model : assets.models()) byId.put(model.id(), model);
        var models = new java.util.ArrayList<CarriageFlowAssets.Model>();
        for (var id : page.carriages()) if (PREVIEWS.containsKey(id)) models.add(byId.get(id));
        return new CarriageFlowAssets.Catalog(java.util.List.copyOf(models), assets.errors());
    }

    static CarriageFlowAssets.Catalog loadedAssets() { return assets; }

    static CarriageFlowPreview preview(net.minecraft.resources.ResourceLocation id) { return PREVIEWS.get(id); }
}
