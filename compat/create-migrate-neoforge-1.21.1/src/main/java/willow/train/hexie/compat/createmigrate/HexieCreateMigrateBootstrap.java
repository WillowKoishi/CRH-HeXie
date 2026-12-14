package willow.train.hexie.compat.createmigrate;

import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.mc.neoforge1211.custom.PaintRegistrySavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * Isolated bootstrap for {@link HexieCreateMigrateMod}; only class-loaded when Create is installed.
 */
final class HexieCreateMigrateBootstrap {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final DeferredRegister<EntityType<?>> LEGACY_ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, "hexie");

    static final DeferredHolder<EntityType<?>, EntityType<LegacyAssembledCarriageEntity>> LEGACY_CARRIAGE_ENTITY =
            LEGACY_ENTITIES.register("create_assembled_carriage", () ->
                    EntityType.Builder.of(LegacyAssembledCarriageEntity::new, MobCategory.MISC)
                            .sized(0.25F, 0.25F)
                            .clientTrackingRange(4)
                            .updateInterval(20)
                            .build("hexie:create_assembled_carriage"));


    private static long lastGraphGeneration;

    private HexieCreateMigrateBootstrap() {
    }

    static void init(IEventBus modEventBus) {
        LEGACY_ENTITIES.register(modEventBus);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            modEventBus.addListener(ClientHooks::onRegisterRenderers);
        }

        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, HexieCreateMigrateBootstrap::onServerStarted);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, HexieCreateMigrateBootstrap::afterTrackSync);
        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateBootstrap::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateBootstrap::onPlayerLoggedIn);
        LOGGER.info("[HeXie Create Migrate] Legacy Create save migration module initialized.");
    }

    private static void afterTrackSync(ServerTickEvent.Post event) {
        long generation = CreateTrackGraphBridge.syncGeneration();
        if (generation == lastGraphGeneration) return;
        lastGraphGeneration = generation;
        try {
            if (LegacyCreateTrainMigrator.pending(event.getServer()) > 0)
                LegacyCreateTrainMigrator.migrateTrains(event.getServer());
        } catch (RuntimeException ex) {
            LOGGER.error("[HeXie Create Migrate] Could not finish migration after track sync", ex);
        }
    }

    private static void onServerStarted(ServerStartedEvent event) {
        lastGraphGeneration = CreateTrackGraphBridge.syncGeneration();
        try {
            LegacyCreateTrainMigrator.MigrationResult result =
                    LegacyCreateTrainMigrator.migrateServer(event.getServer(),
                            PaintRegistrySavedData.get(event.getServer()).lastLegacyImport());
            if (result.trainsMigrated() > 0 || result.assetsMigrated() > 0) {
                LegacyMigrationSavedData state = LegacyMigrationSavedData.getOrCreate(event.getServer());
                for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
                    if (state.consumePlayerNotice(player.getUUID())) {
                        player.sendSystemMessage(Component.translatable(
                                "hexie_create_migrate.notice.done",
                                state.sessionTrainsMigrated(),
                                state.sessionAssetsMigrated()));
                    }
                }
            }
        } catch (Exception ex) {
            LOGGER.error("[HeXie Create Migrate] Automatic legacy world migration pass failed", ex);
        }
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        MigrateCommand.register(event.getDispatcher());
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LegacyMigrationSavedData state = LegacyMigrationSavedData.getOrCreate(player.server);
        if (state.consumePlayerNotice(player.getUUID())) {
            player.sendSystemMessage(Component.translatable(
                    "hexie_create_migrate.notice.done",
                    state.sessionTrainsMigrated(),
                    state.sessionAssetsMigrated()));
        }
    }

    private static final class ClientHooks {
        private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
            event.registerEntityRenderer(LEGACY_CARRIAGE_ENTITY.get(), NoopRenderer::new);
        }
    }

    private static final class NoopRenderer extends EntityRenderer<LegacyAssembledCarriageEntity> {
        private static final ResourceLocation MISSING = ResourceLocation.withDefaultNamespace("textures/misc/unknown_server.png");

        private NoopRenderer(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override
        public boolean shouldRender(LegacyAssembledCarriageEntity entity, Frustum camera, double camX, double camY, double camZ) {
            return false;
        }

        @Override
        public ResourceLocation getTextureLocation(LegacyAssembledCarriageEntity entity) {
            return MISSING;
        }
    }
}
