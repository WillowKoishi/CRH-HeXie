package willow.train.hexie.mc.neoforge1211;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.VoxelShape;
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
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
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
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;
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
        willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge.registerNetwork();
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
            registerExternalBlockCollisionResolver();
            BlockStateRotator.setExternalBlockRotation(CopycatPanels::rotate);
        });
    }

    private record CachedBlockCollision(List<AABB> localBoxes, boolean climbable) {}
    private static final ConcurrentHashMap<BlockState, CachedBlockCollision> EXTERNAL_COLLISION_CACHE =
            new ConcurrentHashMap<>(512);

    private static void registerExternalBlockCollisionResolver() {
        CarriageCollisionShapeCatalog.setExternalBlockCollisionResolver((stateData, cell) -> {
            BlockState mcState = BlockEntityEditMenu.resolveBlockState(stateData);
            if (mcState == null || mcState.isAir()) {
                return Optional.of(CarriageCollisionShapeCatalog.CellShape.EMPTY);
            }
            CachedBlockCollision cached = EXTERNAL_COLLISION_CACHE.get(mcState);
            if (cached == null) {
                try {
                    BlockState shapeState = mcState;
                    // Create's SlidingDoorBlock hides its closed collision shape when visible=false outside
                    // ContraptionWorld (EmptyBlockGetter is not ContraptionWorld). Normalize visible=true on
                    // any DoorBlock carrying a "visible" BooleanProperty so closed doors stay solid and open
                    // doors use their open passable shape.
                    if (shapeState.getBlock() instanceof DoorBlock) {
                        for (Property<?> prop : shapeState.getProperties()) {
                            if (prop instanceof BooleanProperty bp
                                    && "visible".equals(bp.getName())
                                    && !shapeState.getValue(bp)) {
                                shapeState = shapeState.setValue(bp, true);
                                break;
                            }
                        }
                    }
                    VoxelShape shape = shapeState.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
                    List<AABB> localBoxes;
                    if (shape == null || shape.isEmpty()) {
                        localBoxes = List.of();
                    } else {
                        List<net.minecraft.world.phys.AABB> mcBoxes = shape.toAabbs();
                        if (mcBoxes.isEmpty()) {
                            localBoxes = List.of();
                        } else {
                            List<AABB> converted = new ArrayList<>(mcBoxes.size());
                            for (int i = 0, n = mcBoxes.size(); i < n; i++) {
                                net.minecraft.world.phys.AABB b = mcBoxes.get(i);
                                if (b.maxX > b.minX && b.maxY > b.minY && b.maxZ > b.minZ) {
                                    converted.add(new AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
                                }
                            }
                            localBoxes = converted.isEmpty() ? List.of() : List.copyOf(converted);
                        }
                    }
                    boolean climbable = !stateData.blockId().isHexie() && mcState.is(BlockTags.CLIMBABLE);
                    cached = new CachedBlockCollision(localBoxes, climbable);
                    EXTERNAL_COLLISION_CACHE.put(mcState, cached);
                } catch (Throwable ignored) {
                    return Optional.empty();
                }
            }
            if (cached.localBoxes().isEmpty()) {
                return Optional.of(new CarriageCollisionShapeCatalog.CellShape(List.of(), cached.climbable()));
            }
            return Optional.of(new CarriageCollisionShapeCatalog.CellShape(
                    CarriageCollisionShapeCatalog.translateToConvex(cached.localBoxes(), cell),
                    cached.climbable()));
        });
    }

    public static ResourceLocation asResource(String name) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, name);
    }
}
