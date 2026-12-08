package willow.train.hexie.mc.neoforge1211.host;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import willow.train.hexie.base.host.WorldHost;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * MC 1.21.1 NeoForge implementation of API-1 {@link WorldHost}.
 */
public final class NeoForgeWorldHost implements WorldHost {
    private final MinecraftServer server;

    public NeoForgeWorldHost(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    public MinecraftServer server() {
        return server;
    }

    @Override
    public long serverGameTick() {
        ServerLevel overworld = server.overworld();
        return overworld != null ? overworld.getGameTime() : server.getTickCount();
    }

    @Override
    public Path worldDataDirectory() {
        return server.getWorldPath(LevelResource.ROOT);
    }

    @Override
    public Optional<BlockSpace> staticWorldSpace(String dimensionId) {
        if (dimensionId == null || dimensionId.isBlank()) return Optional.empty();
        ResourceLocation loc = ResourceLocation.tryParse(dimensionId);
        if (loc == null) return Optional.empty();
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, loc);
        ServerLevel level = server.getLevel(key);
        return level == null ? Optional.empty() : Optional.of(new NeoForgeLevelBlockSpace(level));
    }

    @Override
    public boolean hasPlayer(UUID playerId) {
        var playerList = server.getPlayerList();
        return playerId != null && playerList != null && playerList.getPlayer(playerId) != null;
    }
}
