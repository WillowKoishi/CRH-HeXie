package willow.train.hexie.animation.emitter;

import java.util.List;
import org.junit.jupiter.api.Test;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.render.DynamicTextureSpec;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchAssetsTest {
    private static final String MESH = "a".repeat(64), PNG = "b".repeat(64);

    @Test
    void emptyMeshAndMissingTextureCannotPoisonTheReadyGeometryKey() {
        class Source implements CarriageDynamicVisualEmitter.AssetAvailability {
            int reads, looks;
            boolean loaded, painted;
            public WorkbenchMeshData meshForHash(String hash) {
                assertEquals(MESH, hash);
                reads++;
                return loaded ? WorkbenchMeshData.BUILTIN_CUBE : WorkbenchMeshData.EMPTY;
            }
            public boolean hasTexture(String hash) {
                assertEquals(PNG, hash);
                looks++;
                return painted;
            }
            public long assetGeneration() { return 0; }
            public DynamicTextureSpec textureSpec(String id, String hash) { return null; }
        }
        var assets = new Source();
        var node = WorkbenchModels.Node.createImportedModel("test", MESH, PNG, "obj");
        var cfg = new WorkbenchModels.SceneConfig(List.of(node, node), 1);
        var pending = new CarriageDynamicVisualEmitter.WorkbenchAssets(cfg, assets, false);
        assets.loaded = true;
        var unpainted = new CarriageDynamicVisualEmitter.WorkbenchAssets(cfg, assets, false);
        assets.painted = true;
        var ready = new CarriageDynamicVisualEmitter.WorkbenchAssets(cfg, assets, false);
        assertEquals(3, assets.reads);
        assertEquals(3, assets.looks);
        assertFalse(pending.complete);
        assertTrue(pending.meshForHash(MESH).isEmpty());
        assertFalse(unpainted.hasTexture(PNG));
        assertNotEquals(pending.readyMask, unpainted.readyMask);
        assertNotEquals(unpainted.readyMask, ready.readyMask);
        assertTrue(ready.complete);
        assertEquals(List.of(PNG), ready.textureHashes());
        assertSame(WorkbenchMeshData.BUILTIN_CUBE, ready.meshForHash(MESH));
    }
}
