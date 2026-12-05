package willow.train.hexie.bridge.modelworkbench;

import net.minecraft.core.BlockPos;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData;

/**
 * Client-side controller bridge for the Model Workbench ("忘了") editor, live preview, camera override,
 * and lazy content-addressed mesh/texture asset cache.
 */
public interface ModelWorkbenchClientBridge {
    void openEditor(BlockPos pos);

    /** Returns the anchor BlockPos if the 3D editor is currently open, else null. */
    BlockPos activeEditorPos();

    /** Returns the unsaved draft config if the editor is currently open for {@code pos}, else null. */
    ModelWorkbenchConfig activeEditorDraft(BlockPos pos);

    /** Returns the active editor's door preview progress [0..1], or Float.NaN if not previewing for {@code pos}. */
    float activeEditorDoorPreview(BlockPos pos);

    /** Returns true when the orbit modeling camera override is active. */
    boolean isCameraOverrideActive();

    /** Fills [x, y, z, yawDeg, pitchDeg, fovOverride] for the active orbit camera; returns false if inactive. */
    boolean fillCameraOverride(double[] out6);

    /** Returns cached raw bytes (HXMB or PNG) or triggers a lazy fetch from the server and returns null. */
    byte[] getOrRequestBlob(String hash);

    /** Returns decoded mesh data for {@code meshHash} (including {@code builtin:cube}), or null if still loading. */
    WorkbenchMeshData getOrRequestMesh(String meshHash);

    /** Stores a freshly imported or received blob in memory + disk cache and bumps revision. */
    void receiveBlob(String hash, byte[] bytes);

    /** Monotonic revision incremented whenever a new blob finishes downloading/importing. */
    long assetCacheRevision();
}
