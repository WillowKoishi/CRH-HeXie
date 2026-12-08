package willow.train.hexie.mc.neoforge1211;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.HexieEffects;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.NeoForgeBaseRegistries;
import willow.train.hexie.mc.neoforge1211.base.RecipeInit;
import willow.train.hexie.mc.neoforge1211.base.RecipeSerializerInit;
import willow.train.hexie.mc.neoforge1211.base.VehicleConfig;
import willow.train.hexie.mc.neoforge1211.builder.BuilderNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeBuilderRegistries;
import willow.train.hexie.mc.neoforge1211.carbody.NeoForgeCarbodyRegistries;
import willow.train.hexie.mc.neoforge1211.carbody.PartLayoutMigration;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRegistries;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.network.NeoForgeNetworkChannel;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgeCreativeTabs;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgePacksRegistries;
import willow.train.hexie.mc.neoforge1211.packs.PackUiNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.signage.CarriageNumberInteraction;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;
import willow.train.hexie.mc.neoforge1211.signage.SignageNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.station.NeoForgeStationRegistries;
import willow.train.hexie.mc.neoforge1211.station.StationNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Minecraft 1.21.1 NeoForge compatibility entrypoint.
 * Binds NeoForge-native zone registries, server state, networking, common setup hooks, and client init
 * into {@link HexieCore} with zero third-party mod bootstrap dependencies.
 */
@Mod(HexieCore.MOD_ID)
public final class HexieNeoForgeMod {
    public static final Logger LOGGER = LoggerFactory.getLogger("HeXie-NeoForge-1.21.1");
    public static final String MOD_ID = HexieCore.MOD_ID;
    public static final boolean INTERNAL_TEST = false;

    public HexieNeoForgeMod(IEventBus modBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.SERVER, VehicleConfig.SPEC, "hexie-server.toml");

        HexieSounds.register(modBus);
        HexieEffects.register(modBus);
        RecipeInit.register(modBus);
        RecipeSerializerInit.register(modBus);
        NeoForgeBaseRegistries.register(modBus);
        NeoForgeConsistRegistries.register(modBus);
        NeoForgeRunningRegistries.register(modBus);
        NeoForgeCarbodyRegistries.register(modBus);
        NeoForgeBuilderRegistries.register(modBus);
        NeoForgeStationRegistries.register(modBus);
        NeoForgeSignageRegistries.register(modBus);
        NeoForgeCustomRegistries.register(modBus);
        NeoForgePacksRegistries.register(modBus);
        NeoForgeCreativeTabs.register(modBus);
        NeoForgeHexieServerState.registerLifecycleHooks();

        NeoForgeNetworkChannel networkChannel = new NeoForgeNetworkChannel();
        modBus.addListener(networkChannel::onRegisterPayloads);
        HexieCore.initialize(networkChannel);

        NeoForgeConsistRuntimeBridge.registerLifecycleAndNetwork();
        NeoForgeCabBridge.registerNetwork();
        BogeyAttachmentStore.registerNetwork();
        BogeyAttachmentStore.registerEvents();
        HarmonyWrenchItem.registerNetwork();
        BuilderNetworkHandlers.register();
        StationNetworkHandlers.register();
        SignageNetworkHandlers.register();
        CustomNetworkHandlers.register();
        NeoForgeITrainsBridge.register();
        PackUiNetworkHandlers.register();

        modBus.addListener(this::onCommonSetup);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            HexieNeoForgeClientInit.install(modBus);
        }
        LOGGER.info("HeXie V3 initialized on Minecraft 1.21.1 NeoForge");
    }

    private void onCommonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            CarriageNumberInteraction.registerWrenchHook(
                    HexieWrenchable::isHarmonyWrench,
                    HarmonyWrenchItem::cancelPending);
            NeoForgePacksRegistries.registerPackInteractions();
            Crh1AndCrh2DoorBlocks.Crh1DoorRepair.registerEvents();
            PartLayoutMigration.registerEvents();
            FreePlaceBlock.setSeatEntityHook(new FreePlaceBlock.SeatEntityHook() {
                @Override
                public boolean isSeatEntity(Entity entity) {
                    return entity instanceof HexieSeatEntity;
                }

                @Override
                public Entity createSeatEntity(Level level) {
                    return new HexieSeatEntity(NeoForgeBaseRegistries.SEAT_ENTITY.get(), level);
                }
            });
        });
    }

    public static ResourceLocation asResource(String name) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, name);
    }
}
