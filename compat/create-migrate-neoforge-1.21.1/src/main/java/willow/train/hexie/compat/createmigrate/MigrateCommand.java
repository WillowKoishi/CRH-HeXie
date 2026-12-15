package willow.train.hexie.compat.createmigrate;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.simibubi.create.Create;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;
import willow.train.hexie.mc.neoforge1211.custom.PaintRegistrySavedData;

/**
 * Operator command {@code /hexie_migrate} for inspecting and manually triggering legacy Create
 * save migration or converting world-placed standalone bogey blocks into bogey attachments.
 */
public final class MigrateCommand {
    private MigrateCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("hexie_migrate")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status")
                        .executes(ctx -> showStatus(ctx.getSource())))
                .then(Commands.literal("run")
                        .executes(ctx -> runMigration(ctx.getSource())))
                .then(Commands.literal("world_bogeys")
                        .executes(ctx -> convertWorldBogeys(ctx.getSource(), 64))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 256))
                                .executes(ctx -> convertWorldBogeys(
                                        ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "radius"))))));
    }

    private static int showStatus(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        LegacyMigrationSavedData state = LegacyMigrationSavedData.getOrCreate(server);
        var assets = PaintRegistrySavedData.get(server).lastLegacyImport();
        int missing = FreePaintServerStore.lifecycle()
                .map(store -> store.missingRegisteredPaints(store.activePaintHashes()).size())
                .orElse(assets.missingPaints());
        int liveCreateTrains = (Create.RAILWAYS != null && Create.RAILWAYS.trains != null)
                ? Create.RAILWAYS.trains.size()
                : 0;
        source.sendSuccess(() -> Component.translatable(
                "hexie_create_migrate.cmd.status",
                state.totalAssetsMigrated(),
                state.migratedCreateTrains().size(),
                state.migratedAssemblies().size(),
                state.migratedEntities().size(),
                liveCreateTrains, LegacyCreateTrainMigrator.pending(server), missing, assets.failed()), false);
        return 1;
    }

    private static int runMigration(CommandSourceStack source) {
        LegacyCreateTrainMigrator.MigrationResult result =
                LegacyCreateTrainMigrator.migrateServer(source.getServer());
        var assets = PaintRegistrySavedData.get(source.getServer()).lastLegacyImport();
        source.sendSuccess(() -> Component.translatable(
                "hexie_create_migrate.cmd.run",
                result.trainsMigrated(),
                result.assetsMigrated(), LegacyCreateTrainMigrator.pending(source.getServer()),
                assets.missingPaints(), assets.failed()), false);
        return Math.max(1, result.trainsMigrated() + result.assetsMigrated());
    }

    private static int convertWorldBogeys(CommandSourceStack source, int radius) {
        ServerLevel level = source.getLevel();
        BlockPos center = BlockPos.containing(source.getPosition());
        int converted = LegacyCreateTrainMigrator.convertWorldStandaloneBogeys(level, center, radius);
        source.sendSuccess(() -> Component.translatable(
                "hexie_create_migrate.cmd.world_bogeys",
                converted,
                radius), false);
        return converted;
    }
}
