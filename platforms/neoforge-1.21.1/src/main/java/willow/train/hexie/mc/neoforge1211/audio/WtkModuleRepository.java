package willow.train.hexie.mc.neoforge1211.audio;

import java.io.InputStream;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.music.tracker.api.CompiledModule;
import willow.music.tracker.api.RuntimeConfig;
import willow.music.tracker.api.TrackerCompiler;
import willow.music.tracker.codec.WtkCodec;
import willow.music.tracker.core.sequencer.ModuleData;

/**
 * Thread-safe WTK decode and compile cache keyed by {@code (ResourceLocation, sampleRate)}.
 * All heavy decode/compile work executes off the Minecraft client render/audio threads.
 */
public final class WtkModuleRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-WillowTracker-Repo");

    private record CacheKey(ResourceLocation location, int sampleRate) {}

    private final Map<CacheKey, CompiledModule> cache = new ConcurrentHashMap<>();

    public void clearCache() {
        cache.clear();
    }

    public Optional<CompiledModule> getCached(ResourceLocation location, int sampleRate) {
        if (location == null) return Optional.empty();
        return Optional.ofNullable(cache.get(new CacheKey(location, sampleRate)));
    }

    /**
     * Decodes and compiles a {@code .wtk} asset on the calling (background) thread, reusing cached
     * {@link CompiledModule} instances for identical {@code (location, sampleRate)}.
     */
    public Optional<CompiledModule> loadBlocking(
            ResourceManager resourceManager,
            ResourceLocation location,
            RuntimeConfig runtimeConfig) {
        Objects.requireNonNull(resourceManager, "resourceManager");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(runtimeConfig, "runtimeConfig");

        CacheKey key = new CacheKey(location, runtimeConfig.sampleRate());
        CompiledModule cached = cache.get(key);
        if (cached != null) {
            return Optional.of(cached);
        }

        Optional<Resource> resOpt = resourceManager.getResource(location);
        if (resOpt.isEmpty()) {
            LOGGER.warn("WTK music resource not found: {}", location);
            return Optional.empty();
        }
        try (InputStream in = resOpt.get().open()) {
            byte[] bytes = in.readAllBytes();
            return compileBytes(key, bytes, runtimeConfig);
        } catch (Exception ex) {
            LOGGER.error("Failed to load WTK resource {}", location, ex);
            return Optional.empty();
        }
    }

    public CompletableFuture<Optional<CompiledModule>> loadAsync(
            ResourceManager resourceManager,
            ResourceLocation location,
            RuntimeConfig runtimeConfig,
            Executor backgroundExecutor) {
        Optional<CompiledModule> cached = getCached(location, runtimeConfig.sampleRate());
        if (cached.isPresent()) {
            return CompletableFuture.completedFuture(cached);
        }
        return CompletableFuture.supplyAsync(
                () -> loadBlocking(resourceManager, location, runtimeConfig),
                backgroundExecutor);
    }

    /** Pure byte-array entry point usable in headless unit tests without a Minecraft ResourceManager. */
    public Optional<CompiledModule> compileBytes(
            ResourceLocation location,
            byte[] bytes,
            RuntimeConfig runtimeConfig) {
        return compileBytes(new CacheKey(location, runtimeConfig.sampleRate()), bytes, runtimeConfig);
    }

    private Optional<CompiledModule> compileBytes(CacheKey key, byte[] bytes, RuntimeConfig runtimeConfig) {
        try {
            ModuleData module = WtkCodec.decode(bytes);
            CompiledModule compiled = TrackerCompiler.compile(module, runtimeConfig);
            cache.put(key, compiled);
            return Optional.of(compiled);
        } catch (Exception ex) {
            LOGGER.error("Failed to decode or compile WTK resource {}", key.location(), ex);
            return Optional.empty();
        }
    }
}
