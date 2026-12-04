package willow.train.hexie.bridge.paint;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintPresetEntry;

/**
 * Server-authoritative lifecycle, content-addressed blob storage, and saved livery preset bridge for Free Paint.
 */
public interface FreePaintBridge {
    record ManifestSnapshot(long version, Set<String> activeHashes, List<PaintPresetEntry> presets) {}

    record SaveBlobResult(String hash, boolean newlyAdded, long manifestVersion) {}

    record EvictResult(List<String> evictedHashes, long manifestVersion) {}

    /** Stores and validates a PNG blob on the server; returns null if invalid. */
    SaveBlobResult saveBlob(MinecraftServer server, byte[] pngBytes);

    /** Loads raw PNG bytes from server blob store, or null if absent. */
    byte[] loadBlob(MinecraftServer server, String hash);

    /** Returns true if the server currently tracks/stores this hash. */
    boolean hasBlob(MinecraftServer server, String hash);

    /** Adjusts reference counts when a FreePaint panel is loaded, edited, or removed in the world. */
    void onConfigApplied(Level level, FreePaintConfig previous, FreePaintConfig next);

    /** Increments refcounts for a loaded block entity without a prior config. */
    void retainConfig(MinecraftServer server, FreePaintConfig config);

    /** Decrements refcounts for a removed block entity. */
    void releaseConfig(MinecraftServer server, FreePaintConfig config);

    /** Adjusts reference counts for arbitrary paint hash sets (e.g., Free Paint Roof). */
    void onHashesApplied(Level level, Collection<String> previousHashes, Collection<String> nextHashes);

    /** Increments refcounts for a set of hashes. */
    void retainHashes(MinecraftServer server, Collection<String> hashes);

    /** Decrements refcounts for a set of hashes. */
    void releaseHashes(MinecraftServer server, Collection<String> hashes);

    /** Saves or updates a named livery preset (appears in Creative Mode inventory). Returns updated manifest version. */
    long upsertPreset(MinecraftServer server, PaintPresetEntry preset);

    /** Deletes a named livery preset. Returns updated manifest version, or -1 if not found. */
    long deletePreset(MinecraftServer server, String presetId);

    /** Current authoritative server manifest snapshot (hashes + saved presets). */
    ManifestSnapshot manifestSnapshot(MinecraftServer server);

    /** Runs grace-period garbage collection for unreferenced blobs. */
    EvictResult collectGarbage(MinecraftServer server);
}
