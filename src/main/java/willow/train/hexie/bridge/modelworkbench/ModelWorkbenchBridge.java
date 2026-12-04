package willow.train.hexie.bridge.modelworkbench;

import net.minecraft.server.MinecraftServer;

/**
 * Server-side content-addressed asset store bridge for Model Workbench ("忘了") imported meshes & textures.
 */
public interface ModelWorkbenchBridge {
    byte[] getAsset(MinecraftServer server, String hash);
    boolean hasAsset(MinecraftServer server, String hash);
    String putAsset(MinecraftServer server, byte[] bytes);
    void putAsset(MinecraftServer server, String expectedHash, byte[] bytes);
}
