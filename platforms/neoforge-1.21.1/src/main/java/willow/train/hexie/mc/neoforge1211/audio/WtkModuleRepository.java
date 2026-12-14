package willow.train.hexie.mc.neoforge1211.audio;

import java.io.InputStream;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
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

    private final Map<CacheKey, CompiledModule> cache = new ConcurrentHashMap<>();
    private final Map<CacheKey, CompletableFuture<Optional<CompiledModule>>> inFlight = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong(0L);

    public void clearCache() {
        generation.incrementAndGet();
        cache.clear();
        inFlight.clear();
    }

    public Optional<CompiledModule> getCached(ResourceLocation location, int sampleRate) {
        if (location == null) return Optional.empty();
        return Optional.ofNullable(cache.get(new CacheKey(location, sampleRate)));
    }

    /**
     * Decodes and compiles a {@code .wtk} asset on the calling (background) thread, reusing cached
     * or in-flight {@link CompiledModule} instances for identical {@code (location, sampleRate)}.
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

        CompletableFuture<Optional<CompiledModule>> existing = inFlight.get(key);
        if (existing != null) {
            return existing.join();
        }

        CompletableFuture<Optional<CompiledModule>> created = new CompletableFuture<>();
        CompletableFuture<Optional<CompiledModule>> racer = inFlight.putIfAbsent(key, created);
        if (racer != null) {
            return racer.join();
        }

        try {
            Optional<CompiledModule> loaded = decodeAndCompileFromResources(key, resourceManager, runtimeConfig);
            created.complete(loaded);
            return loaded;
        } catch (Throwable t) {
            created.complete(Optional.empty());
            LOGGER.error("Unexpected failure loading WTK resource {}", location, t);
            return Optional.empty();
        } finally {
            inFlight.remove(key, created);
        }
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
        CompiledModule cached = cache.get(key);
        if (cached != null) {
            return CompletableFuture.completedFuture(Optional.of(cached));
        }

        CompletableFuture<Optional<CompiledModule>> existing = inFlight.get(key);
        if (existing != null) {
            return existing;
        }

        CompletableFuture<Optional<CompiledModule>> created = new CompletableFuture<>();
        CompletableFuture<Optional<CompiledModule>> racer = inFlight.putIfAbsent(key, created);
        if (racer != null) {
            return racer;
        }

        backgroundExecutor.execute(() -> {
            try {
                Optional<CompiledModule> loaded = decodeAndCompileFromResources(key, resourceManager, runtimeConfig);
                created.complete(loaded);
            } catch (Throwable t) {
                created.complete(Optional.empty());
                LOGGER.error("Unexpected failure loading WTK resource {}", location, t);
            } finally {
                inFlight.remove(key, created);
            }
        });
        return created;
    }

    /** Pure byte-array entry point usable in headless unit tests without a Minecraft ResourceManager. */
    public Optional<CompiledModule> compileBytes(
            ResourceLocation location,
            byte[] bytes,
            RuntimeConfig runtimeConfig) {
        return compileBytes(
                new CacheKey(location, runtimeConfig.sampleRate()),
                bytes,
                runtimeConfig,
                generation.get());
    }

    private Optional<CompiledModule> decodeAndCompileFromResources(
            CacheKey key,
            ResourceManager resourceManager,
            RuntimeConfig runtimeConfig) {
        long loadGeneration = generation.get();
        Optional<Resource> resOpt = resourceManager.getResource(key.location());
        if (resOpt.isEmpty()) {
            LOGGER.warn("WTK music resource not found: {}", key.location());
            return Optional.empty();
        }
        try (InputStream in = resOpt.get().open()) {
            byte[] bytes = in.readAllBytes();
            return compileBytes(key, bytes, runtimeConfig, loadGeneration);
        } catch (Exception ex) {
            LOGGER.error("Failed to load WTK resource {}", key.location(), ex);
            return Optional.empty();
        }
    }

    private Optional<CompiledModule> compileBytes(
            CacheKey key,
            byte[] bytes,
            RuntimeConfig runtimeConfig,
            long loadGeneration) {
        try {
            ModuleData module = WtkCodec.decode(bytes);
            CompiledModule compiled = TrackerCompiler.compile(module, runtimeConfig);
            if (generation.get() == loadGeneration) {
                cache.put(key, compiled);
            }
            return Optional.of(compiled);
        } catch (Exception ex) {
            LOGGER.error("Failed to decode or compile WTK resource {}", key.location(), ex);
            return Optional.empty();
        }
    }
}
