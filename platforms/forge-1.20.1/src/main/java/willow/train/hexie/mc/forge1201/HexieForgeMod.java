package willow.train.hexie.mc.forge1201;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.ForgeBaseRegistries;
import willow.train.hexie.mc.forge1201.base.HexieEffects;
import willow.train.hexie.mc.forge1201.base.HexieSeatEntity;
import willow.train.hexie.mc.forge1201.base.HexieSounds;
import willow.train.hexie.mc.forge1201.builder.ForgeBuilderRegistries;
import willow.train.hexie.mc.forge1201.carbody.ForgeCarbodyRegistries;
import willow.train.hexie.mc.forge1201.consist.ForgeConsistRegistries;
import willow.train.hexie.mc.forge1201.consist.ForgeConsistRuntimeBridge;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.forge1201.custom.ForgeCustomRegistries;
import willow.train.hexie.mc.forge1201.custom.FreePlaceBlock;
import willow.train.hexie.mc.forge1201.itrains.StaticITrainsService;
import willow.train.hexie.mc.forge1201.network.ForgeNetworkChannel;
import willow.train.hexie.mc.forge1201.render.HexieForgeClientInit;
import willow.train.hexie.mc.forge1201.running.ForgeRunningRegistries;
import willow.train.hexie.mc.forge1201.signage.ForgeSignageRegistries;
import willow.train.hexie.mc.forge1201.signage.SignageNetworkHandlers;
import willow.train.hexie.mc.forge1201.station.ForgeStationRegistries;
import willow.train.hexie.mc.forge1201.station.StationNetworkHandlers;
import willow.train.hexie.mc.forge1201.traincontrol.ForgeCabBridge;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;

/**
 * Minecraft 1.20.1 Forge compatibility entrypoint (100% symmetric with NeoForge 1.21.1).
 * Binds all Forge-native zone registries, server state, networking, and the API-6 render adapter into {@link HexieCore}.
 */
@Mod(HexieCore.MOD_ID)
public final class HexieForgeMod {
    public static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Forge-1.20.1");

    public HexieForgeMod(FMLJavaModLoadingContext context) {
        IEventBus modBus = context.getModEventBus();
        HexieSounds.register(modBus);
        HexieEffects.register(modBus);
        ForgeBaseRegistries.register(modBus);
        ForgeConsistRegistries.register(modBus);
        ForgeRunningRegistries.register(modBus);
        ForgeCarbodyRegistries.register(modBus);
        ForgeBuilderRegistries.register(modBus);
        ForgeStationRegistries.register(modBus);
        ForgeSignageRegistries.register(modBus);
        ForgeCustomRegistries.register(modBus);
        ForgeHexieServerState.registerLifecycleHooks();

        ForgeNetworkChannel networkChannel = new ForgeNetworkChannel();
        networkChannel.registerChannel();
        HexieCore.initialize(networkChannel);
        ForgeConsistRuntimeBridge.registerLifecycleAndNetwork();
        ForgeCabBridge.registerNetwork();
        StationNetworkHandlers.register();
        SignageNetworkHandlers.register();
        CustomNetworkHandlers.register();
        StaticITrainsService.register();
        FreePlaceBlock.setSeatEntityHook(new FreePlaceBlock.SeatEntityHook() {
            @Override public boolean isSeatEntity(Entity entity) {
                return entity instanceof HexieSeatEntity;
            }
            @Override public Entity createSeatEntity(Level level) {
                return new HexieSeatEntity(ForgeBaseRegistries.SEAT_ENTITY.get(), level);
            }
        });
        if (FMLEnvironment.dist == Dist.CLIENT) {
            HexieForgeClientInit.install(modBus);
        }
        LOGGER.info("HeXie V3 initialized on Minecraft 1.20.1 Forge");
    }
}
