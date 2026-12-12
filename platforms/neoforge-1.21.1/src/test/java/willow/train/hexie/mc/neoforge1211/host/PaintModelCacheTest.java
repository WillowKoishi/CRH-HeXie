package willow.train.hexie.mc.neoforge1211.host;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.render.ProceduralMeshSpec;
import static org.junit.jupiter.api.Assertions.*;

class PaintModelCacheTest {
    private final PaintModelCache cache = new PaintModelCache();
    private final Set<String> compiled = new HashSet<>();
    private final AtomicInteger builds = new AtomicInteger();
    private final Set<String> ready = new HashSet<>();

    private PaintModelCache.Batch batch() {
        return cache.new Batch(ready::contains, compiled::contains, spec -> {
            builds.incrementAndGet();
            assertTrue(compiled.add(spec.geometryId()));
        });
    }

    private static PaintModelCache.Key panel(PanelConfig config) {
        return new PaintModelCache.Key(Face.NORTH, config, null, false, null);
    }

    @Test
    void reusesOneModelAcrossSessionsLocationsAndPresetNames() {
        var config = PanelConfig.DEFAULT.withFrontHash("1".repeat(64));
        ready.add(config.frontHash());
        var first = batch().resolve(panel(config.withPreset("a", "first")));
        var second = batch().resolve(panel(config.withPreset("b", "second")));
        assertSame(first, second);
        var a = first.place(44, 5, -256);
        var b = second.place(-16, 60, 7123);
        assertEquals(a.geometryId(), b.geometryId());
        assertNotEquals(a.localPose(), b.localPose());
        assertEquals(1, builds.get());
    }

    @Test
    void localCutoutMeshesMatchWorldVerticesMaterialsAndUvs() {
        int x = -2448, y = 77, z = -1096;
        var panel = PanelConfig.DEFAULT.withFrontHash("1".repeat(64)).withGeometry(2.5f, 1.3f);
        var roof = RoofConfig.DEFAULT.withGeometry(6.2f, 1.5f);
        var omni = OmniConfig.DEFAULT.withGeometry(10, 13, 9, 1, -1, 2);
        for (var facing : new Face[]{Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST}) {
            comparePlaced(new PaintModelCache.Key(facing, panel, null, false, null), x, y, z,
                    CustomSceneEmitter.buildFreePaintPanelMesh("test", 1L, x, y, z, facing, panel, h -> true));
            comparePlaced(new PaintModelCache.Key(facing, null, null, false, omni), x, y, z,
                    CustomSceneEmitter.buildFreePaintOmniMesh("test", 1L, x, y, z, facing, omni, h -> true));
            for (boolean open : new boolean[]{false, true}) {
                comparePlaced(new PaintModelCache.Key(facing, null, roof, open, null), x, y, z,
                        CustomSceneEmitter.buildFreePaintRoofMesh("test", 1L, x, y, z, facing, roof, open, h -> true));
            }
        }
    }

    private static void comparePlaced(PaintModelCache.Key key, int x, int y, int z, ProceduralMeshSpec world) {
        var local = key.build("test", 1L, h -> true);
        assertFalse(local.isEmpty());
        assertEquals(world.triangles().size(), local.triangles().size());
        for (int i = 0; i < local.triangles().size(); i++) {
            var t = local.triangles().get(i);
            var w = world.triangles().get(i);
            assertEquals(w.faceId(), t.faceId());
            assertEquals(w.materialId(), t.materialId());
            assertEquals(w.argb(), t.argb());
            assertEquals(w.translucent(), t.translucent());
            assertArrayEquals(new double[]{w.ax(), w.ay(), w.az(), w.bx(), w.by(), w.bz(), w.cx(), w.cy(), w.cz()},
                    new double[]{t.ax()+x, t.ay()+y, t.az()+z, t.bx()+x, t.by()+y, t.bz()+z, t.cx()+x, t.cy()+y, t.cz()+z}, 1e-7);
            assertArrayEquals(new double[]{w.anx(), w.any(), w.anz(), w.bnx(), w.bny(), w.bnz(), w.cnx(), w.cny(), w.cnz(),
                            w.au(), w.av(), w.bu(), w.bv(), w.cu(), w.cv()},
                    new double[]{t.anx(), t.any(), t.anz(), t.bnx(), t.bny(), t.bnz(), t.cnx(), t.cny(), t.cnz(),
                            t.au(), t.av(), t.bu(), t.bv(), t.cu(), t.cv()}, 1e-7);
        }
    }

    @Test
    void pendingResourcesCannotReplaceTheCompleteModel() {
        var config = PanelConfig.DEFAULT.withFrontHash("2".repeat(64));
        var key = panel(config);
        var missing = batch().resolve(key);
        assertFalse(missing.complete());
        assertTrue(missing.geometryId().endsWith("~pending"));
        ready.add(config.frontHash());
        var hit = batch().resolve(key);
        assertTrue(hit.complete());
        assertNotEquals(missing.geometryId(), hit.geometryId());
        ready.clear();
        assertFalse(batch().resolve(key).complete());
        ready.add(config.frontHash());
        assertSame(hit, batch().resolve(key));
        assertEquals(2, builds.get());
    }

    @Test
    void changesToGeometryFacingOrRoofStateProduceDistinctModels() {
        var b = batch();
        b.resolve(panel(PanelConfig.DEFAULT));
        b.resolve(panel(PanelConfig.DEFAULT.withEdgeColor(0x123456)));
        b.resolve(new PaintModelCache.Key(Face.SOUTH, PanelConfig.DEFAULT, null, false, null));
        b.resolve(new PaintModelCache.Key(Face.NORTH, null, RoofConfig.DEFAULT, true, null));
        b.resolve(new PaintModelCache.Key(Face.NORTH, null, RoofConfig.DEFAULT, false, null));
        assertEquals(5, builds.get());
    }

    @Test
    void diskOrCompilerHitNeedsNoBuildAndReloadRechecksAvailability() {
        var key = panel(PanelConfig.DEFAULT);
        var original = batch().resolve(key);
        cache.clear();
        assertEquals(original, batch().resolve(key));
        assertEquals(1, builds.get());
        compiled.clear();
        assertEquals(original, batch().resolve(key));
        assertEquals(2, builds.get());
    }
}
