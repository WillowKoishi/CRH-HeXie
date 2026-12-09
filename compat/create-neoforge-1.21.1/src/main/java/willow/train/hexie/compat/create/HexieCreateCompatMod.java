package willow.train.hexie.compat.create;

import com.simibubi.create.foundation.data.CreateRegistrate;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.SemaphoreBlockInit;
import willow.train.hexie.compat.create.blocks.SemaphoreEntityInit;
import willow.train.hexie.compat.create.blocks.SignalPlacementFacingPacket;
import willow.train.hexie.compat.create.blocks.StandardTrackPavingDataInit;
import willow.train.hexie.compat.create.blocks.TrackBallastPacket;
import willow.train.hexie.compat.create.client.CreateCompatClientInit;
import willow.train.hexie.compat.create.shadow.CreateConsoleTimetableBridge;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntityInit;
import willow.train.hexie.compat.create.signal.CreateOccupancyBridge;
import willow.train.hexie.compat.create.signal.CreateSignalDispatchBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgeCreativeTabs;

/**
 * Optional Create 6 compatibility mod for CRH HeXie on NeoForge 1.21.1.
 * Registers HeXie's Create-style tracks, ballast paving, adjustable semaphores,
 * and bridges into Create's track graph, signaling, and train occupancy systems.
 */
@Mod(HexieCreateCompatMod.MOD_ID)
public final class HexieCreateCompatMod {
    public static final String MOD_ID = "hexie_create";
    public static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Create-Compat");

    private static final CreateRegistrate REGISTRATE = CreateRegistrate.create(HexieCore.MOD_ID);

    static {
        REGISTRATE.defaultCreativeTab((ResourceKey<CreativeModeTab>) null);
    }

    public HexieCreateCompatMod(IEventBus modBus) {
        REGISTRATE.registerEventListeners(modBus);

        StandardTrackPavingDataInit.register(modBus);
        CreateTrackRegistries.register(modBus);
        SemaphoreBlockInit.register();
        SemaphoreEntityInit.register();
        ShadowCarriageEntityInit.register();

        modBus.addListener(HexieCreateCompatMod::onRegisterPayloads);
        modBus.addListener(HexieCreateCompatMod::onBuildCreativeTab);
        modBus.addListener(HexieCreateCompatMod::onCommonSetup);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            CreateCompatClientInit.register(modBus);
        }

        LOGGER.info("HeXie Create Compat initialized");
    }

    public static CreateRegistrate registrate() {
        return REGISTRATE;
    }

    public static ResourceLocation hexieId(String path) {
        return ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, path);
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
            CreateConsoleTimetableBridge.register();
            CreateSignalDispatchBridge.register();
            CreateOccupancyBridge.register();
        });
    }
}
