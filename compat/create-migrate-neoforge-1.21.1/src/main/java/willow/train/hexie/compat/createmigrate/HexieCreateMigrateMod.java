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
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * Detachable legacy Create world migration module ({@code hexie_create_migrate}).
 *
 * <p>Zero coupling into {@code :core}, {@code :platforms:neoforge-1.21.1}, or
 * {@code :compat:create-neoforge-1.21.1}. Safe to unplug from future versions once legacy saves
 * have been opened and migrated.</p>
 */
@Mod(HexieCreateMigrateMod.MOD_ID)
public final class HexieCreateMigrateMod {
    public static final String MOD_ID = "hexie_create_migrate";
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Wait 2 ticks after ServerStarted so Create's GlobalRailwayManager and CreateTrackGraphBridge finish initial sync. */
    private static final int INITIAL_MIGRATION_DELAY_TICKS = 2;

    private static final DeferredRegister<EntityType<?>> LEGACY_ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, "hexie");

    public static final DeferredHolder<EntityType<?>, EntityType<LegacyAssembledCarriageEntity>> LEGACY_CARRIAGE_ENTITY =
            LEGACY_ENTITIES.register("create_assembled_carriage", () ->
                    EntityType.Builder.of(LegacyAssembledCarriageEntity::new, MobCategory.MISC)
                            .sized(0.25F, 0.25F)
                            .clientTrackingRange(4)
                            .updateInterval(20)
                            .build("hexie:create_assembled_carriage"));

    private static volatile boolean serverActive = false;
    private static volatile boolean initialPassCompleted = false;
    private static int ticksSinceStart = 0;

    public HexieCreateMigrateMod(IEventBus modEventBus) {
        LEGACY_ENTITIES.register(modEventBus);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            modEventBus.addListener(ClientHooks::onRegisterRenderers);
        }

        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateMod::onServerStarted);
        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateMod::onServerStopping);
        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateMod::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateMod::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(HexieCreateMigrateMod::onPlayerLoggedIn);
        LOGGER.info("[HeXie Create Migrate] Legacy Create save migration module initialized.");
    }

    static boolean initialPassCompleted() {
        return initialPassCompleted;
    }

    private static void onServerStarted(ServerStartedEvent event) {
        serverActive = true;
        initialPassCompleted = false;
        ticksSinceStart = 0;
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        serverActive = false;
        initialPassCompleted = false;
        ticksSinceStart = 0;
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        if (!serverActive || initialPassCompleted) {
            return;
        }
        ticksSinceStart++;
        if (ticksSinceStart < INITIAL_MIGRATION_DELAY_TICKS) {
            return;
        }
        initialPassCompleted = true;
        try {
            LegacyCreateTrainMigrator.MigrationResult result =
                    LegacyCreateTrainMigrator.migrateServer(event.getServer(), false);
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
        if (!initialPassCompleted) {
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
