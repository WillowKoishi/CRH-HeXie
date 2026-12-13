package willow.train.hexie.mc.neoforge1211.running;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.mc.neoforge1211.network.NeoForgeNetworkChannel;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.running.coupler.CouplerDataProtocol;

/**
 * NeoForge 1.21.1 datapack reload, S2C sync, and client disconnect bridge for {@link CouplerCatalog}.
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class CouplerDataReloadBridge {
    private static final Gson GSON = new Gson();
    private static final String DIRECTORY = "vehicle/couplers";

    private CouplerDataReloadBridge() {}

    @SubscribeEvent
    public static void reload(AddReloadListenerEvent event) {
        event.addListener(new SimpleJsonResourceReloadListener(GSON, DIRECTORY) {
            @Override
            protected void apply(
                    Map<ResourceLocation, JsonElement> files,
                    ResourceManager resources,
                    ProfilerFiller profiler) {
                Map<String, String> sorted = new LinkedHashMap<>(files.size());
                files.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .forEach(entry -> sorted.put(entry.getKey().toString(), GSON.toJson(entry.getValue())));
                CouplerCatalog catalog = CouplerCatalog.instance();
                catalog.setModLoadedPredicate(ModList.get()::isLoaded);
                catalog.reload(sorted, ModList.get()::isLoaded, CouplerDataReloadBridge::validateDefinition);
            }
        });
    }

    @SubscribeEvent
    public static void sync(OnDatapackSyncEvent event) {
        CouplerCatalog catalog = CouplerCatalog.instance();
        String syncedJson = catalog.synchronizedJson();
        if (syncedJson.getBytes(StandardCharsets.UTF_8).length > CouplerDataProtocol.MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Coupler definitions JSON exceeds MAX_LENGTH (" + CouplerDataProtocol.MAX_LENGTH + " bytes)");
        }
        ServerPlayer player = event.getPlayer();
        if (player != null) {
            if (player.getServer() != null
                    && player.getServer().getPlayerList().getPlayer(player.getUUID()) != null) {
                CouplerDataProtocol.sendToPlayer(HexieCore.network(), player.getUUID(), catalog);
            } else if (player.connection != null) {
                byte[] payload = CouplerDataProtocol.encodeSyncPayload(catalog);
                PacketDistributor.sendToPlayer(
                        player,
                        new NeoForgeNetworkChannel.RawEnvelope(
                                CouplerDataProtocol.SYNC_DEFINITIONS_S2C.toString(), payload));
            }
        } else {
            CouplerDataProtocol.sendToAll(HexieCore.network(), catalog);
        }
    }

    public static void clearSyncedOverlay() {
        CouplerCatalog.instance().clearSyncedOverlay();
    }

    @EventBusSubscriber(modid = HexieCore.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class ModEvents {
        private ModEvents() {}

        @SubscribeEvent
        public static void onCommonSetup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> {
                var catalog = CouplerCatalog.instance();
                catalog.setModLoadedPredicate(ModList.get()::isLoaded);
                catalog.setAdapterCodec(new ForeignAdapterCodec());
            });
        }
    }

    @EventBusSubscriber(modid = HexieCore.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ClientModEvents {
        private ClientModEvents() {}

        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent event) {
            event.enqueueWork(() -> {
                CouplerCatalog.instance().setModLoadedPredicate(ModList.get()::isLoaded);
                NetworkChannel channel = HexieCore.network();
                if (!(channel instanceof NeoForgeNetworkChannel neoChannel)
                        || !neoChannel.hasHandler(PacketDirection.S2C, CouplerDataProtocol.SYNC_DEFINITIONS_S2C)) {
                    CouplerDataProtocol.installClientHandler(channel);
                }
            });
        }
    }

    @EventBusSubscriber(modid = HexieCore.MOD_ID, value = Dist.CLIENT)
    public static final class ClientEvents {
        private ClientEvents() {}

        @SubscribeEvent
        public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
            CouplerCatalog.instance().clearSyncedOverlay();
        }
    }

    public static final class ForeignAdapterCodec implements CouplerCatalog.AdapterCodec {
        @Override public CouplerCellData.AdapterRecord read(OpaqueNbtFallback payload) {
            return BlockEntityPayloadCodec.readCouplerAdapter(BlockEntityPayloadCodec.decodeTagGzip(payload.gzippedNbt()));
        }

        @Override public OpaqueNbtFallback write(OpaqueNbtFallback payload, CouplerCellData.AdapterRecord adapter) {
            var tag = BlockEntityPayloadCodec.decodeTagGzip(payload.gzippedNbt());
            if (tag == null) throw new IllegalArgumentException("Invalid headstock block entity data");
            BlockEntityPayloadCodec.writeCouplerAdapter(tag, adapter);
            byte[] bytes = BlockEntityPayloadCodec.encodeTagGzip(tag);
            if (bytes.length == 0) throw new IllegalArgumentException("Cannot encode headstock block entity data");
            return new OpaqueNbtFallback(payload.blockEntityTypeId(), bytes);
        }
    }

    private static void validateDefinition(CouplerCatalog.Definition def) {
        ResourceLocation blockId = ResourceLocation.parse(def.selector().blockId().toString());
        if (!BuiltInRegistries.BLOCK.containsKey(blockId)) {
            throw new IllegalArgumentException("Unknown block " + blockId);
        }
        Block block = BuiltInRegistries.BLOCK.get(blockId);
        Map<String, String> selectorProps = def.selector().properties();
        applyProperties(block.defaultBlockState(), selectorProps);

        String facingProp = def.facing().property();
        if (facingProp != null && block.getStateDefinition().getProperty(facingProp) == null) {
            throw new IllegalArgumentException("Unknown property " + facingProp);
        }

        if (def.stationary() != null && !def.stationary().selfBlock()) {
            validateExternalPart(def.stationary());
        }
        if (!def.moving().selfBlock()) {
            validateExternalPart(def.moving());
        }

        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            if (!matches(state, selectorProps)) {
                continue;
            }
            if (facingProp != null) {
                horizontal(value(state, facingProp));
            }
            if (def.stationary() != null && def.stationary().selfBlock()) {
                applyProperties(state, def.stationary().properties());
            }
            if (def.moving().selfBlock()) {
                applyProperties(state, def.moving().properties());
            }
        }
    }

    private static void validateExternalPart(CouplerCatalog.RenderPartSpec part) {
        ResourceLocation renderId = ResourceLocation.parse(part.blockId().toString());
        if (!BuiltInRegistries.BLOCK.containsKey(renderId)) {
            throw new IllegalArgumentException("Unknown render block " + renderId);
        }
        applyProperties(BuiltInRegistries.BLOCK.get(renderId).defaultBlockState(), part.properties());
    }

    private static boolean matches(BlockState state, Map<String, String> properties) {
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (!value(state, entry.getKey()).equals(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static String value(BlockState state, String name) {
        Property<?> property = state.getBlock().getStateDefinition().getProperty(name);
        if (property == null) {
            throw new IllegalArgumentException("Unknown property " + name);
        }
        return propertyValue(state, property);
    }

    private static <T extends Comparable<T>> String propertyValue(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static BlockState applyProperties(BlockState state, Map<String, String> properties) {
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            Property<?> property = state.getBlock().getStateDefinition().getProperty(entry.getKey());
            if (property == null) {
                throw new IllegalArgumentException("Unknown property " + entry.getKey());
            }
            state = set(state, property, entry.getValue());
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState set(BlockState state, Property<T> property, String text) {
        return state.setValue(
                property,
                property.getValue(text)
                        .orElseThrow(() -> new IllegalArgumentException("Invalid property value " + text)));
    }

    private static void horizontal(String value) {
        Direction direction = Direction.byName(value);
        if (direction == null || !direction.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("Expected horizontal facing");
        }
    }
}
