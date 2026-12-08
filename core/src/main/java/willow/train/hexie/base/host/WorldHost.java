package willow.train.hexie.base.host;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.space.BlockSpace;

/**
 * API-1: Minimal host SPI supplied by the active Minecraft compatibility layer
 * (1.20.1 Forge / 1.21.1 NeoForge / headless test harness).
 */
public interface WorldHost {
    long serverGameTick();

    Path worldDataDirectory();

    Optional<BlockSpace> staticWorldSpace(String dimensionId);

    boolean hasPlayer(UUID playerId);
}
