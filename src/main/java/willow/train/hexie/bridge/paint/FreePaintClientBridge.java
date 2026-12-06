package willow.train.hexie.bridge.paint;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.PaintPresetEntry;

/**
 * Client-side Free Paint cache, UI, saved preset inventory, and reactive texture readiness bridge.
 */
public interface FreePaintClientBridge {
    /** Opens the Free Paint pixel editor for a placed world block. */
    void openWorldEditor(BlockPos pos);

    /** Opens the Free Paint pixel editor for a custom callback target (e.g., assembled Create contraption block). */
    void openCustomEditor(FreePaintConfig initialConfig, String titleSuffix, Consumer<FreePaintConfig> onApply);

    /** Opens the Free Paint studio (not bound to a block; lets player create/manage Creative Mode presets). */
    void openStudioEditor();

    /** Currently selected active config on the client (for quick-stamping with Shift+Right-Click). */
    FreePaintConfig activeStampConfig();

    /** Sets the client active stamp config (e.g., Alt+Right-Click sample). */
    void setActiveStampConfig(FreePaintConfig config);

    /** Opens the Free Paint Roof 3D studio editor for a placed world roof block. */
    void openWorldRoofEditor(BlockPos pos);

    /** Opens the Free Paint Roof 3D editor for a custom callback target (e.g., Create contraption). */
    void openCustomRoofEditor(FreePaintRoofConfig initialConfig, String titleSuffix,
                              Consumer<FreePaintRoofConfig> onApply);

    /** Opens the standalone Free Paint Roof studio. */
    void openRoofStudioEditor();

    /** Currently active Free Paint Roof config for brush quick-stamping. */
    FreePaintRoofConfig activeRoofStampConfig();

    /** Sets the active Free Paint Roof config for quick-stamping. */
    void setActiveRoofStampConfig(FreePaintRoofConfig config);

    /** Opens the Free Paint Omni Block 3D studio editor for a placed world omni block. */
    void openWorldOmniEditor(BlockPos pos);

    /** Opens the Free Paint Omni Block 3D editor for a custom callback target (e.g., Create contraption). */
    void openCustomOmniEditor(FreePaintOmniConfig initialConfig, String titleSuffix,
                              Consumer<FreePaintOmniConfig> onApply);

    /** Opens the standalone Free Paint Omni Block studio. */
    void openOmniStudioEditor();

    /** Currently active Free Paint Omni Block config for brush quick-stamping. */
    FreePaintOmniConfig activeOmniStampConfig();

    /** Sets the active Free Paint Omni Block config for quick-stamping. */
    void setActiveOmniStampConfig(FreePaintOmniConfig config);

    /** Returns raw PNG bytes from client memory/disk cache if present, or null (and queues lazy batch request). */
    byte[] getOrRequestBlob(String hash);

    /** Returns raw PNG bytes immediately if cached locally without triggering a network request. */
    byte[] getCachedBlob(String hash);

    /** Stores a newly encoded local PNG blob into client memory + disk cache immediately before/during upload. */
    void putLocalBlob(String hash, byte[] pngBytes);

    /** Called when server sends initial manifest on login; queues missing preset images and acknowledges the manifest. */
    void onManifestSync(long manifestVersion, Set<String> serverActiveHashes, List<PaintPresetEntry> presets);

    /** Called when server broadcasts a delta (added/removed hashes, updated/deleted presets). */
    void onManifestDelta(long manifestVersion, List<String> addedHashes, List<String> removedHashes,
                         List<PaintPresetEntry> upsertedPresets, List<String> removedPresetIds);

    /** Called when server replies to a lazy batch request or pushes newly uploaded blobs. */
    void onBlobsReceived(Map<String, byte[]> blobs);

    /** Returns true if the current server advertises this hash; this is not proof of a durable file. */
    boolean serverKnowsHash(String hash);

    /** Current synced saved presets list (for Creative Mode inventory & one-click livery switcher). */
    List<PaintPresetEntry> savedPresets();

    /** Builds ItemStacks for all saved presets to display in Creative Mode inventory. */
    List<ItemStack> buildPresetItemStacks();

    /** Monotonic revision incremented whenever any blob arrives or is evicted, so renderer rebakes affected panels. */
    long textureCacheRevision();

    /** Registers a listener notified whenever saved presets change (used by Creative inventory UI). */
    void addPresetChangeListener(Runnable listener);

    /** Clears transient server-session state on disconnect (preserves persistent local disk cache!). */
    void onDisconnect();

    /** Notifies client cache about hashes referenced by visible blocks/contraptions to trigger batched lazy fetch. */
    void requestMissingHashes(Collection<String> hashes);
}
