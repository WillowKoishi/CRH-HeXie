package willow.train.hexie.compat.create;

import com.simibubi.create.foundation.data.CreateRegistrate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.SemaphoreBlockInit;
import willow.train.hexie.compat.create.blocks.SemaphoreEntityInit;
import willow.train.hexie.compat.create.blocks.SignalPlacementFacingPacket;
import willow.train.hexie.compat.create.blocks.StandardTrackPavingDataInit;
import willow.train.hexie.compat.create.blocks.TrackBallastPacket;
import willow.train.hexie.compat.create.builder.CreateSchematicConverter;
import willow.train.hexie.compat.create.client.CreateCompatClientInit;
import willow.train.hexie.compat.create.console.CreateCustomConsoleWirelessBridge;
import willow.train.hexie.compat.create.dining.BasinCooking;
import willow.train.hexie.compat.create.shadow.CreateConsoleTimetableBridge;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntityInit;
import willow.train.hexie.compat.create.signal.CreateOccupancyBridge;
import willow.train.hexie.compat.create.signal.CreateSignalDispatchBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.mc.neoforge1211.builder.CreateSchematicBridge;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgeCreativeTabs;

/**
 * Isolated bootstrap for {@link HexieCreateCompatMod}; only class-loaded when Create is installed.
 */
public final class HexieCreateCompatBootstrap {
    private static final CreateRegistrate REGISTRATE = CreateRegistrate.create(HexieCore.MOD_ID);

    static {
        REGISTRATE.defaultCreativeTab((ResourceKey<CreativeModeTab>) null);
    }

    private HexieCreateCompatBootstrap() {
    }

    public static CreateRegistrate registrate() {
        return REGISTRATE;
    }

    static void init(IEventBus modBus) {
        REGISTRATE.registerEventListeners(modBus);

        StandardTrackPavingDataInit.register(modBus);
        CreateTrackRegistries.register(modBus);
        SemaphoreBlockInit.register();
        SemaphoreEntityInit.register();
        BasinCooking.register();
        ShadowCarriageEntityInit.register();

        modBus.addListener(HexieCreateCompatBootstrap::onRegisterPayloads);
        modBus.addListener(HexieCreateCompatBootstrap::onBuildCreativeTab);
        modBus.addListener(HexieCreateCompatBootstrap::onCommonSetup);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            CreateCompatClientInit.register(modBus);
        }

        HexieCreateCompatMod.LOGGER.info("HeXie Create Compat initialized");
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(TrackBallastPacket.TYPE, TrackBallastPacket.CODEC, TrackBallastPacket::handle);
        registrar.playToServer(SignalPlacementFacingPacket.TYPE, SignalPlacementFacingPacket.CODEC,
                SignalPlacementFacingPacket::handle);
    }

    private static void onBuildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (!event.getTabKey().equals(NeoForgeCreativeTabs.HEXIE_MAIN.getKey())) {
            return;
        }
        event.accept(CreateTrackRegistries.STANDARD_TRACK.get());
        event.accept(CreateTrackRegistries.BALLASTLESS_TRACK.get());
        event.accept(CreateTrackRegistries.TIELESS_TRACK.get());
        event.accept(SemaphoreBlockInit.HX_SEMAPHORE.get());
        event.accept(SemaphoreBlockInit.ADJUSTABLE_SEMAPHORE.get());
    }

    private static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            CreateTrackGraphBridge.register();
            CreateShadowTrainManager.register();
            NeoForgeITrainsBridge.setTrainNameResolver(id -> CreateShadowTrainManager.shadowTrain(id)
                    .map(train -> train.name == null ? "" : train.name.getString()).orElse(""));
            CreateConsoleTimetableBridge.register();
            CreateSignalDispatchBridge.register();
            CreateOccupancyBridge.register();
            CreateSchematicBridge.register(new CreateSchematicConverter());
            CreateCustomConsoleWirelessBridge.register();
        });
    }
}
