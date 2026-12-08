package willow.train.hexie.mc.neoforge1211.flow;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.flow.CarriageFlowPreviewEmitter;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;

/**
 * Isolated reload &amp; background tick pre-warming cache for pure-{@code :core} CarriageFlow
 * preview emitters ({@link CarriageFlowPreviewEmitter}).
 *
 * <p><strong>Cache Lifetime Contract (Override #3 / AMEND-2):</strong> {@link #clearPreviews()}
 * runs strictly on resource reload ({@link #reloads}) and client disconnect
 * ({@link #onLoggingOut}) — NEVER on {@code ChunkEvent.Unload} or chunk/level churn.
 */
final class CarriageFlowPreviewCache {
    private static volatile CarriageFlowAssetsAdapter.LoadedCatalog assets =
            CarriageFlowAssetsAdapter.LoadedCatalog.EMPTY;
    private static final Map<BlockId, CarriageFlowPreviewEmitter> PREVIEWS = new HashMap<>();
    private static final Set<BlockId> FAILED = new HashSet<>();

    private CarriageFlowPreviewCache() {}

    static void reloads(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            clearPreviews();
            assets = CarriageFlowAssetsAdapter.reloadAll(resources);
            CarriageFlowClient.resourceGeneration++;
        });
    }

    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) {
            mc.execute(CarriageFlowPreviewCache::clearPreviews);
        } else {
            clearPreviews();
        }
    }

    static void clearPreviews() {
        CarriageFlowClient.closeViews();
        PREVIEWS.clear();
        FAILED.clear();
    }

    static void tickCache(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.getOverlay() == null) {
            warmPreviews();
        }
    }

    static void warmPreviews() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        for (CarriageFlowCatalog.ModelSpec model : assets.models()) {
            warmModel(model);
        }
    }

    static CarriageFlowAssetsAdapter.LoadedCatalog catalog(@Nullable CarriageFlowCatalog.PageSpec page) {
        if (page == null) {
            return CarriageFlowAssetsAdapter.LoadedCatalog.EMPTY;
        }
        warmPreviews();
        CarriageFlowAssetsAdapter.LoadedCatalog snapshot = assets;
        Map<BlockId, CarriageFlowCatalog.ModelSpec> byId = new HashMap<>();
        for (CarriageFlowCatalog.ModelSpec model : snapshot.models()) {
            byId.put(model.id(), model);
        }
        for (CarriageFlowCatalog.ModelSpec custom : CarriageFlowCatalog.customModels().values()) {
            byId.putIfAbsent(custom.id(), custom);
        }
        List<CarriageFlowCatalog.ModelSpec> models = new ArrayList<>();
        Map<BlockId, ItemStack> schematics = new LinkedHashMap<>();
        for (BlockId id : page.carriageIds()) {
            CarriageFlowCatalog.ModelSpec model = byId.get(id);
            if (model == null) {
                continue;
            }
            warmModel(model);
            if (PREVIEWS.containsKey(id)) {
                models.add(model);
                ItemStack schematic = snapshot.schematicFor(id);
                if (!schematic.isEmpty()) {
                    schematics.put(id, schematic);
                }
            }
        }
        return new CarriageFlowAssetsAdapter.LoadedCatalog(
                new CarriageFlowCatalog.Catalog(models, snapshot.errors()),
                schematics);
    }

    static @Nullable CarriageFlowPreviewEmitter preview(@Nullable BlockId id) {
        return id == null ? null : PREVIEWS.get(id);
    }

    private static void warmModel(CarriageFlowCatalog.ModelSpec model) {
        BlockId id = model.id();
        if (PREVIEWS.containsKey(id) || FAILED.contains(id)) {
            return;
        }
        try {
            PREVIEWS.put(id, new CarriageFlowPreviewEmitter(model));
        } catch (RuntimeException e) {
            FAILED.add(id);
            HexieNeoForgeMod.LOGGER.warn("Could not bake carriage preview {}", id, e);
        }
    }
}
