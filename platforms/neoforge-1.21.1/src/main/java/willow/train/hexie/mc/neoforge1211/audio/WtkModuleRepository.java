package willow.train.hexie.mc.neoforge1211.audio;

import java.io.InputStream;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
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
 * Deduplicates concurrent in-flight loads so prewarming and playback never compile the same track twice.
 */
public final class WtkModuleRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-WillowTracker-Repo");

    private record CacheKey(ResourceLocation location, int sampleRate) {}

    // An entry holds either an in-flight compilation or its successful result. Replace the
    // entire generation on reload so a job from an old pack can never publish into the new one.
    private volatile Map<CacheKey, CompletableFuture<Optional<CompiledModule>>> modules = new ConcurrentHashMap<>();

    public void clearCache() {
        modules = new ConcurrentHashMap<>();
    }

    public Optional<CompiledModule> getCached(ResourceLocation location, int sampleRate) {
        if (location == null) return Optional.empty();
        var entry = modules.get(new CacheKey(location, sampleRate));
        return entry != null && entry.state() == Future.State.SUCCESS
                ? entry.resultNow() : Optional.empty();
    }

    /**
     * Decodes and compiles a {@code .wtk} asset on the calling (background) thread, reusing cached
     * or in-flight {@link CompiledModule} instances for identical {@code (location, sampleRate)}.
     */
    public Optional<CompiledModule> loadBlocking(
            ResourceManager resourceManager,
            ResourceLocation location,
            RuntimeConfig runtimeConfig) {
        return loadAsync(resourceManager, location, runtimeConfig, Runnable::run).join();
    }

    public CompletableFuture<Optional<CompiledModule>> loadAsync(
            ResourceManager resourceManager,
            ResourceLocation location,
            RuntimeConfig runtimeConfig,
            Executor backgroundExecutor) {
        Objects.requireNonNull(resourceManager, "resourceManager");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(runtimeConfig, "runtimeConfig");
        Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");

        CacheKey key = new CacheKey(location, runtimeConfig.sampleRate());
        var generation = modules;
        var entry = new CompletableFuture<Optional<CompiledModule>>();
        var existing = generation.putIfAbsent(key, entry);
        // Callers may cancel their own request without cancelling another speaker's stream.
        if (existing != null) return existing.copy();

        try {
            CompletableFuture.supplyAsync(() -> decodeAndCompileFromResources(key, resourceManager, runtimeConfig),
                    backgroundExecutor).whenComplete((result, error) -> {
                // A completion handler may retry immediately, even on this same worker.
                if (error != null || result.isEmpty()) generation.remove(key, entry);
                if (error == null) entry.complete(result);
                else entry.completeExceptionally(error);
            });
        } catch (RuntimeException | Error failure) {
            // Submission failed. Release any concurrent waiters and let the next request retry.
            generation.remove(key, entry);
            entry.completeExceptionally(failure);
            throw failure;
        }
        return entry.copy();
    }

    /** Pure byte-array entry point usable in headless unit tests without a Minecraft ResourceManager. */
    public Optional<CompiledModule> compileBytes(
            ResourceLocation location,
            byte[] bytes,
            RuntimeConfig runtimeConfig) {
        var generation = modules;
        CacheKey key = new CacheKey(location, runtimeConfig.sampleRate());
        var result = compile(key, bytes, runtimeConfig);
        if (result.isPresent()) generation.put(key, CompletableFuture.completedFuture(result));
        return result;
    }

    private static Optional<CompiledModule> decodeAndCompileFromResources(
            CacheKey key,
            ResourceManager resourceManager,
            RuntimeConfig runtimeConfig) {
        try {
            Optional<Resource> resource = resourceManager.getResource(key.location());
            if (resource.isEmpty()) {
                LOGGER.warn("WTK music resource not found: {}", key.location());
                return Optional.empty();
            }
            try (InputStream in = resource.get().open()) {
                return compile(key, in.readAllBytes(), runtimeConfig);
            }
        } catch (Exception ex) {
            LOGGER.error("Failed to load WTK resource {}", key.location(), ex);
            return Optional.empty();
        }
    }

    private static Optional<CompiledModule> compile(CacheKey key, byte[] bytes, RuntimeConfig runtimeConfig) {
        try {
            ModuleData module = WtkCodec.decode(bytes);
            return Optional.of(TrackerCompiler.compile(module, runtimeConfig));
        } catch (Exception ex) {
            LOGGER.error("Failed to decode or compile WTK resource {}", key.location(), ex);
            return Optional.empty();
        }
    }
}
