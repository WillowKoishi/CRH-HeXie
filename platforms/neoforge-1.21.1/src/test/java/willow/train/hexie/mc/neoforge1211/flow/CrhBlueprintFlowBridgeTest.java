package willow.train.hexie.mc.neoforge1211.flow;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.workbench.WorkbenchColliderPlanner;
import willow.train.hexie.flow.CarriageFlowLayout;
import willow.train.hexie.mc.neoforge1211.custom.WorkbenchNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.running.bogey.BogeyTuning;

import static org.junit.jupiter.api.Assertions.*;

class CrhBlueprintFlowBridgeTest {

    @Test
    void normalizeAndClassifySplitsShellAndInteriorOnStandardCarriage() {
        List<Cell> cells = new ArrayList<>();
        // Build a 5x5x4 carriage shifted to negative/offset world coordinates (-10..-6, 3..7, -2..1)
        for (int x = -10; x <= -6; x++) {
            for (int y = 3; y <= 7; y++) {
                for (int z = -2; z <= 1; z++) {
                    cells.add(new Cell(x, y, z));
                }
            }
        }

        var result = CrhBlueprintFlowAdapter.normalizeAndClassify(cells);
        assertFalse(result.isEmpty());
        assertEquals(-10, result.minX());
        assertEquals(3, result.minY());
        assertEquals(-2, result.minZ());
        assertEquals(5, result.width());
        assertEquals(5, result.height());
        assertEquals(4, result.length());

        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            int nx = c.x() - result.minX();
            int ny = c.y() - result.minY();
            boolean shell = result.shellFlags()[i];
            if (ny == 0) {
                assertFalse(shell, "Floor layer (ny=0) should stay interior");
            } else if (ny >= 3) {
                assertTrue(shell, "Top 2 layers (ny=3,4) should be shell");
            } else if (nx == 0 || nx == 4) {
                assertTrue(shell, "Outer side walls above floor should be shell");
            } else {
                assertFalse(shell, "Inner seats/corridor (0<nx<w-1, ny<h-2) should stay interior");
            }
        }
    }

    @Test
    void tinyStructureFallsBackToAllInteriorSoNothingDisappears() {
        List<Cell> tiny = List.of(
                new Cell(5, 10, 2),
                new Cell(6, 10, 2),
                new Cell(5, 11, 2),
                new Cell(6, 11, 2)
        );
        var result = CrhBlueprintFlowAdapter.normalizeAndClassify(tiny);
        assertEquals(2, result.width());
        assertEquals(2, result.height());
        assertEquals(1, result.length());
        for (boolean shell : result.shellFlags()) {
            assertFalse(shell, "All cells in a 2-high tiny structure must fall back to shell=false");
        }
    }

    @Test
    void lruPreviewCacheReusesEvictsAndRespectsPins() {
        class FakePreview implements AutoCloseable {
            final AtomicBoolean closed = new AtomicBoolean();
            @Override public void close() { closed.set(true); }
        }

        var cache = new CrhBlueprintFlowAdapter.LruPreviewCache<String, FakePreview>(2);
        AtomicInteger created = new AtomicInteger();

        var leaseA = cache.acquire("a", () -> { created.incrementAndGet(); return new FakePreview(); });
        assertNotNull(leaseA);
        FakePreview previewA = leaseA.value();

        // Cache hit reuses same preview
        var leaseA2 = cache.acquire("a", () -> { created.incrementAndGet(); return new FakePreview(); });
        assertNotNull(leaseA2);
        assertSame(previewA, leaseA2.value());
        assertEquals(1, created.get());

        leaseA.close();
        leaseA2.close();
        assertFalse(previewA.closed.get(), "Unpinned entry within capacity remains warm");

        // Add 'b' and 'c': 'a' is LRU unpinned and must be evicted & closed
        var leaseB = cache.acquire("b", () -> { created.incrementAndGet(); return new FakePreview(); });
        assertNotNull(leaseB);
        var leaseC = cache.acquire("c", () -> { created.incrementAndGet(); return new FakePreview(); });
        assertNotNull(leaseC);

        assertTrue(previewA.closed.get(), "LRU unpinned 'a' must close upon eviction");
        assertEquals(2, cache.size());

        // Add 'd' while both 'b' and 'c' are pinned: oldest pinned ('b') detaches but stays open until released
        FakePreview previewB = leaseB.value();
        var leaseD = cache.acquire("d", () -> { created.incrementAndGet(); return new FakePreview(); });
        assertNotNull(leaseD);
        assertFalse(previewB.closed.get(), "Pinned evicted preview must not close while in use");
        assertEquals(2, cache.size());

        leaseB.close();
        assertTrue(previewB.closed.get(), "Detached preview must close immediately when last lease releases");

        // Clear increments epoch and closes remaining unpinned entries, deferring pinned ones
        int epochBefore = cache.epoch();
        FakePreview previewC = leaseC.value();
        FakePreview previewD = leaseD.value();
        leaseC.close(); // unpin C before clear; keep D pinned

        cache.clear();
        assertEquals(epochBefore + 1, cache.epoch());
        assertEquals(0, cache.size());
        assertTrue(previewC.closed.get(), "Unpinned entry closes immediately on clear()");
        assertFalse(previewD.closed.get(), "Pinned entry waits for lease release on clear()");

        leaseD.close();
        assertTrue(previewD.closed.get(), "Pinned entry closes immediately once released after clear()");
    }

    @Test
    void embeddedWidgetBoundsAndControlsScaleToArbitraryScreenCoordinates() {
        try (EmbeddedCarriageFlowWidget widget = new EmbeddedCarriageFlowWidget(210, 88, 262, 122)) {
            assertTrue(widget.contains(210, 88));
            assertTrue(widget.contains(471, 209));
            assertFalse(widget.contains(209, 88));
            assertFalse(widget.contains(472, 209));

            // All 5 right-edge controls should sit cleanly inside the right gutter (x in [455..468])
            int foundControls = 0;
            for (int y = 88; y < 210; y++) {
                int c = widget.controlAt(460, y);
                if (c == foundControls) {
                    foundControls++;
                }
            }
            assertEquals(5, foundControls, "All 5 Mac OS 7 control buttons must be clickable inside the right gutter");
            assertEquals(-1, widget.controlAt(250, 140), "Scene interior must not trigger control hit");
        }
    }

    @Test
    void sceneScaleAndViewportPanBoundsAdaptToViewportSize() {
        float standardScale = EmbeddedCarriageFlowWidget.computeSceneScale(241, 83, 5f, 5f);
        float tallScale = EmbeddedCarriageFlowWidget.computeSceneScale(241, 83, 5f, 12f);
        assertTrue(standardScale >= 10f && standardScale <= 15f, "Standard carriage should render near 12-13 px/block");
        assertTrue(tallScale < standardScale && tallScale >= 4.5f, "Tall structures must scale down to stay framed");

        // Viewport translation invariance: shifting both viewport and projected bounds by (+300, +150) yields identical clamp
        double c1 = EmbeddedCarriageFlowWidget.clampPanToViewport(
                100.0, 20.0, 140.0, 40.0, 90.0, 10.0, 5.0, 10.0, 250.0, 30.0, 110.0, 12.0);
        double c2 = EmbeddedCarriageFlowWidget.clampPanToViewport(
                100.0, 320.0, 440.0, 190.0, 240.0, 10.0, 5.0, 310.0, 550.0, 180.0, 260.0, 12.0);
        assertEquals(c1, c2, 1e-6, "Pan clamp must be purely relative to widget viewport bounds");

        Matrix4f cam1 = new Matrix4f()
                .translate(130f, 82f, 200f)
                .scale(12f, -12f, 12f)
                .rotateX((float) Math.toRadians(44f))
                .rotateY((float) Math.toRadians(142f));
        Matrix4f cam2 = new Matrix4f()
                .translate(430f, 232f, 200f)
                .scale(12f, -12f, 12f)
                .rotateX((float) Math.toRadians(44f))
                .rotateY((float) Math.toRadians(142f));
        double h1 = EmbeddedCarriageFlowWidget.panForHalfVisibleInViewport(
                cam1, 20.0, 5.0, 5.0, 19.0, 1, 10.0, 250.0, 30.0, 110.0);
        double h2 = EmbeddedCarriageFlowWidget.panForHalfVisibleInViewport(
                cam2, 20.0, 5.0, 5.0, 19.0, 1, 310.0, 550.0, 180.0, 260.0);
        assertTrue(Double.isFinite(h1));
        assertEquals(h1, h2, 1e-4, "Half-visible neighbor pan must be invariant to widget screen position");
    }

    @Test
    void widgetSpriteAtlasUvsFitInside256x256TextureBounds() {
        int texW = EmbeddedCarriageFlowWidget.WIDGETS_TEX_W;
        int texH = EmbeddedCarriageFlowWidget.WIDGETS_TEX_H;
        assertEquals(256, texW);
        assertEquals(256, texH);

        int[][] rects = {
                {EmbeddedCarriageFlowWidget.FLOW_FRAME_U, EmbeddedCarriageFlowWidget.FLOW_FRAME_V,
                        EmbeddedCarriageFlowWidget.FLOW_FRAME_W, EmbeddedCarriageFlowWidget.FLOW_FRAME_H},
                {EmbeddedCarriageFlowWidget.FLOW_STRIP_U, EmbeddedCarriageFlowWidget.FLOW_STRIP_V,
                        EmbeddedCarriageFlowWidget.FLOW_STRIP_W, EmbeddedCarriageFlowWidget.FLOW_STRIP_H},
                {EmbeddedCarriageFlowWidget.FLOW_STATUS_U, EmbeddedCarriageFlowWidget.FLOW_STATUS_V,
                        EmbeddedCarriageFlowWidget.FLOW_STATUS_W, EmbeddedCarriageFlowWidget.FLOW_STATUS_H},
                {EmbeddedCarriageFlowWidget.FLOW_GUTTER_U, EmbeddedCarriageFlowWidget.FLOW_GUTTER_V,
                        EmbeddedCarriageFlowWidget.FLOW_GUTTER_W, EmbeddedCarriageFlowWidget.FLOW_GUTTER_H},
                {EmbeddedCarriageFlowWidget.FLOW_MARKER_U, EmbeddedCarriageFlowWidget.FLOW_MARKER_V,
                        EmbeddedCarriageFlowWidget.FLOW_MARKER_W, EmbeddedCarriageFlowWidget.FLOW_MARKER_H},
                {EmbeddedCarriageFlowWidget.DIVIDER_V_U, EmbeddedCarriageFlowWidget.DIVIDER_V_V,
                        EmbeddedCarriageFlowWidget.DIVIDER_V_W, EmbeddedCarriageFlowWidget.DIVIDER_V_H}
        };
        for (int[] r : rects) {
            assertTrue(r[0] >= 0 && r[1] >= 0 && r[0] + r[2] <= texW && r[1] + r[3] <= texH,
                    "Sprite rect out of texture bounds");
        }

        // Verify all 5 control buttons x roof up/down x 3 states (normal/hover/disabled)
        assertEquals(0, EmbeddedCarriageFlowWidget.controlSpriteU(0, true));
        assertEquals(16, EmbeddedCarriageFlowWidget.controlSpriteU(0, false));
        assertEquals(32, EmbeddedCarriageFlowWidget.controlSpriteU(1, true));
        assertEquals(48, EmbeddedCarriageFlowWidget.controlSpriteU(2, true));
        assertEquals(64, EmbeddedCarriageFlowWidget.controlSpriteU(3, true));
        assertEquals(80, EmbeddedCarriageFlowWidget.controlSpriteU(4, true));

        assertEquals(160, EmbeddedCarriageFlowWidget.controlSpriteV(true, false));
        assertEquals(176, EmbeddedCarriageFlowWidget.controlSpriteV(true, true));
        assertEquals(192, EmbeddedCarriageFlowWidget.controlSpriteV(false, false));
        assertEquals(192, EmbeddedCarriageFlowWidget.controlSpriteV(false, true));
    }

    @Test
    void compactStripScaleAndCarriageFlowAreaHitTest() {
        assertEquals(14, EmbeddedCarriageFlowWidget.STRIP_H);
        float standardStripScale = EmbeddedCarriageFlowWidget.computeStripScale(EmbeddedCarriageFlowWidget.STRIP_H, 5f);
        float tallStripScale = EmbeddedCarriageFlowWidget.computeStripScale(EmbeddedCarriageFlowWidget.STRIP_H, 10f);
        assertTrue(standardStripScale >= 1.0f && standardStripScale <= 1.35f,
                "Compact 2D strip scale should be noticeably smaller (~1.22 px/block)");
        assertTrue(tallStripScale < standardStripScale && tallStripScale >= 0.75f,
                "Tall carriages should scale down inside compact 14px strip");

        try (EmbeddedCarriageFlowWidget widget = new EmbeddedCarriageFlowWidget(140, 40, 262, 122)) {
            // Top 2D strip interior (x=141..400, y=41..54) -> inside flow area
            assertTrue(widget.isOverCarriageFlowArea(200, 47));
            // Main 3D scene interior (x=141..381, y=56..146) -> inside flow area
            assertTrue(widget.isOverCarriageFlowArea(260, 100));
            // Right-side control gutter (x=383..400, y=56..146) -> NOT inside flow area
            assertFalse(widget.isOverCarriageFlowArea(390, 100));
            // Bottom status bar (y=148..160) -> NOT inside flow area
            assertFalse(widget.isOverCarriageFlowArea(200, 154));
            // Outside widget -> NOT inside flow area
            assertFalse(widget.isOverCarriageFlowArea(130, 100));
        }
    }

    @Test
    void collectVariantIdsKeepsClickedBlockFirstAndFallsBackCleanly() {
        ResourceLocation seatA = ResourceLocation.fromNamespaceAndPath("hexie", "seat_a");
        ResourceLocation seatB = ResourceLocation.fromNamespaceAndPath("hexie", "seat_b");
        ResourceLocation seatC = ResourceLocation.fromNamespaceAndPath("hexie", "seat_c");
        ResourceLocation groupId = ResourceLocation.fromNamespaceAndPath("hexie", "seats");
        ResourceLocation soloBlock = ResourceLocation.fromNamespaceAndPath("minecraft", "iron_block");

        CarriageFlowAssets.Model model = new CarriageFlowAssets.Model(
                ResourceLocation.fromNamespaceAndPath("hexie", "test_model"),
                Component.literal("Test"),
                0.5, 0.5, 5, 5, 19,
                List.of(),
                Map.of(seatA, List.of(groupId), seatB, List.of(groupId), seatC, List.of(groupId)),
                Map.of(groupId, List.of(seatA, seatB, seatC)),
                null, null, null);

        // Clicked block is always first, followed by remaining group members in deterministic order
        assertEquals(List.of(seatB, seatA, seatC),
                CrhBlueprintFlowAdapter.collectVariantIds(seatB, List.of(model)));
        // Unassigned block falls back cleanly to singleton list
        assertEquals(List.of(soloBlock),
                CrhBlueprintFlowAdapter.collectVariantIds(soloBlock, List.of(model)));
    }

    @Test
    void rayTriangleIntersectionHandlesFrontBackMissAndSegmentBounds() {
        Vec3 start = new Vec3(0.25, 0.25, 2.0);
        Vec3 dir = new Vec3(0.0, 0.0, -4.0);
        // Front-facing triangle on z=0
        double tFront = CarriageFlowPreview.intersectRayTriangle(
                start, dir, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0);
        assertEquals(0.5, tFront, 1e-6);

        // Reversed winding (back face) should also hit because workbench meshes are double-sided
        double tBack = CarriageFlowPreview.intersectRayTriangle(
                start, dir, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0);
        assertEquals(0.5, tBack, 1e-6);

        // Outside triangle bounds -> NaN
        assertTrue(Double.isNaN(CarriageFlowPreview.intersectRayTriangle(
                new Vec3(1.5, 1.5, 2.0), dir, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0)));

        // Parallel to triangle plane -> NaN
        assertTrue(Double.isNaN(CarriageFlowPreview.intersectRayTriangle(
                start, new Vec3(1.0, 0.0, 0.0), 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0)));

        // Behind segment end -> NaN
        assertTrue(Double.isNaN(CarriageFlowPreview.intersectRayTriangle(
                start, new Vec3(0.0, 0.0, -1.0), 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0)));
    }

    @Test
    void parseMaterialTextureRefClassifiesWorkbenchAndPaintMaterials() {
        var solid = CarriageFlowPreview.parseMaterialTextureRef("solid");
        assertEquals(CarriageFlowPreview.MaterialTextureRef.Kind.SOLID, solid.kind());

        var wbOpaque = CarriageFlowPreview.parseMaterialTextureRef("paint:sm_abc123:cutout");
        assertEquals(CarriageFlowPreview.MaterialTextureRef.Kind.WORKBENCH_SMOOTH, wbOpaque.kind());
        assertEquals("abc123", wbOpaque.key());
        assertFalse(wbOpaque.translucent());

        var wbTranslucent = CarriageFlowPreview.parseMaterialTextureRef("paint:sm_tr_def456:translucent");
        assertEquals(CarriageFlowPreview.MaterialTextureRef.Kind.WORKBENCH_SMOOTH, wbTranslucent.kind());
        assertEquals("def456", wbTranslucent.key());
        assertTrue(wbTranslucent.translucent());

        var paint = CarriageFlowPreview.parseMaterialTextureRef("paint:feedbeef:cutout");
        assertEquals(CarriageFlowPreview.MaterialTextureRef.Kind.PAINT_HASH, paint.kind());
        assertEquals("feedbeef", paint.key());

        var builtin = CarriageFlowPreview.parseMaterialTextureRef("paint:builtin_25g_front");
        assertEquals(CarriageFlowPreview.MaterialTextureRef.Kind.BUILTIN, builtin.kind());
        assertEquals("paint:builtin_25g_front", builtin.key());
    }

    @Test
    void workbenchBlueprintSeedsAssetsBuildsMeshAndPreservesNormalizedColliderAnchors(@TempDir Path tempCache) throws Exception {
        Path sampleCrh = Path.of("run/client/hexie_blueprints/312122.crh");
        if (!Files.isRegularFile(sampleCrh)) {
            sampleCrh = Path.of("platforms/neoforge-1.21.1/run/client/hexie_blueprints/312122.crh");
        }
        if (!Files.isRegularFile(sampleCrh)) {
            return; // Optional local sample file
        }
        CrhArchive archive = CrhArchiveCodec.decode(sampleCrh);
        assertFalse(archive.embeddedAssets().isEmpty(), "Sample .crh must contain embedded workbench assets");

        CustomClientAssetCache.setCacheDirOverride(tempCache);
        try {
            CrhBlueprintFlowAdapter.seedEmbeddedAssets(archive);
            var assets = CustomClientAssetCache.manager();

            int workbenchCount = 0;
            int colliderCount = 0;
            for (CrhArchive.CarriageEntry car : archive.carriages()) {
                List<Cell> coords = new ArrayList<>(car.blocks().keySet());
                var bounds = CrhBlueprintFlowAdapter.normalizeAndClassify(coords);
                for (Map.Entry<Cell, BlockStateData> entry : car.blocks().entrySet()) {
                    Cell orig = entry.getKey();
                    BlockPos normPos = new BlockPos(
                            orig.x() - bounds.minX(), orig.y() - bounds.minY(), orig.z() - bounds.minZ());
                    BlockStateData data = entry.getValue();
                    if (data.payload().orElse(null) instanceof ModelWorkbenchCellData wbData) {
                        workbenchCount++;
                        ProceduralMeshSpec mesh = CustomSceneEmitter.buildWorkbenchMesh(
                                "test_wb_" + workbenchCount, 1L, wbData, 0.0f,
                                assets::meshForHash, h -> assets.rgbaForHash(h) != null);
                        assertFalse(mesh.isEmpty(), "ModelWorkbench must produce non-empty procedural triangles after seeding");
                        // Verify round-trip NBT used by ModelWorkbenchItem.withConfig
                        CompoundTag tag = new CompoundTag();
                        WorkbenchNbtCodec.writeWorkbenchCellData(tag, wbData, normPos);
                        var decodedScene = WorkbenchNbtCodec.readScene(tag);
                        assertFalse(decodedScene.isEmpty());
                    } else if (data.payload().orElse(null) instanceof WorkbenchColliderCellData colData
                            && colData.anchorOffset().isPresent()) {
                        colliderCount++;
                        CompoundTag colTag = new CompoundTag();
                        WorkbenchNbtCodec.writeColliderCellData(colTag, colData, normPos);
                        WorkbenchColliderCellData roundTripped = WorkbenchNbtCodec.readColliderCellData(colTag, normPos);
                        assertEquals(colData.anchorOffset(), roundTripped.anchorOffset(),
                                "Collider relative anchor offset must survive normalization + NBT round-trip");
                        Cell expectedOrigAnchor = new Cell(
                                orig.x() + colData.anchorOffset().get().x(),
                                orig.y() + colData.anchorOffset().get().y(),
                                orig.z() + colData.anchorOffset().get().z());
                        Cell resolvedNormAnchor = WorkbenchColliderPlanner.resolveAnchorCell(
                                new Cell(normPos.getX(), normPos.getY(), normPos.getZ()), roundTripped).orElseThrow();
                        assertEquals(new Cell(
                                expectedOrigAnchor.x() - bounds.minX(),
                                expectedOrigAnchor.y() - bounds.minY(),
                                expectedOrigAnchor.z() - bounds.minZ()), resolvedNormAnchor);
                    }
                }
            }
            assertTrue(workbenchCount > 0, "Sample blueprint must contain at least one ModelWorkbench block");
            assertTrue(colliderCount > 0, "Sample blueprint must contain at least one ModelWorkbenchCollider block");
        } finally {
            CustomClientAssetCache.clearAll();
            CustomClientAssetCache.setCacheDirOverride(null);
        }
    }

    @Test
    void placementMetricsAlignBogeyCenterlineRailheadAndFallbackCleanly() {
        // Asymmetric body spanning x=-2..4 (geometric center x=1.5 -> normX=3.5),
        // with front & rear bogeys at x=1 (normX=3.5? wait: let's put bogeys at x=2 -> normX=4.5!)
        Map<Cell, BlockStateData> blocks = new java.util.LinkedHashMap<>();
        for (int x = -2; x <= 4; x++) {
            for (int z = 0; z < 10; z++) {
                blocks.put(new Cell(x, 0, z), new BlockStateData(new BlockId("minecraft", "iron_block")));
            }
        }
        // Floor height 24 (locomotive offset 0.4074)
        List<CrhArchive.BogeySnapshot> bogeys = List.of(
                new CrhArchive.BogeySnapshot("hexie:cw2", 0.0, MountType.BOLSTERED, new Point3(2.5, 0.5, 2.5), 0.5, false),
                new CrhArchive.BogeySnapshot("hexie:cw2", 0.0, MountType.BOLSTERED, new Point3(2.5, 0.5, 7.5), 0.5, false));
        CrhArchive.CarriageEntry car = new CrhArchive.CarriageEntry(
                7, 1, 10, 5.0, 5.0, false, 24, blocks, bogeys, List.of(), Map.of());
        var bounds = CrhBlueprintFlowAdapter.normalizeAndClassify(new ArrayList<>(blocks.keySet()));
        var metrics = CrhBlueprintFlowAdapter.computePlacementMetrics(car, bounds);

        assertTrue(metrics.hasBogeys());
        // Bogeys at orig x=2.5 -> normX = 2.5 - (-2) = 4.5 (body center is 3.5 -> proves bogey centerline wins!)
        assertEquals(4.5, metrics.alignX(), 1e-6, "alignX must follow front & rear bogey centerline, not asymmetric body center");
        // Bogey at normY=0.5 with floorHeight=24 (offset 0.4074): treadY = 0.5 - 0.75 - 0.4074 = -0.6574 -> alignY = 0.75 - (-0.6574) = 1.4074
        assertEquals(1.0 + BogeyTuning.floorOffset(24), metrics.alignY(), 1e-6, "Bogey wheel tread must rest exactly on railhead 0.75");
        assertEquals(BogeyTuning.RAIL_SURFACE_HEIGHT, (0.5 - 0.75 - BogeyTuning.floorOffset(24)) + metrics.alignY(), 1e-6);

        // Zero-bogey structure falls back to visual center X and visualMinY on railhead 0.75
        CrhArchive.CarriageEntry noBogeyCar = new CrhArchive.CarriageEntry(
                7, 1, 10, 5.0, 5.0, false, 20, blocks, List.of(), List.of(), Map.of());
        var noBogeyMetrics = CrhBlueprintFlowAdapter.computePlacementMetrics(noBogeyCar, bounds);
        assertFalse(noBogeyMetrics.hasBogeys());
        assertEquals(3.5, noBogeyMetrics.alignX(), 1e-6);
        assertEquals(BogeyTuning.RAIL_SURFACE_HEIGHT, noBogeyMetrics.alignY(), 1e-6);
        assertEquals(BogeyTuning.RAIL_SURFACE_HEIGHT, noBogeyMetrics.visualBottomY(), 1e-6);
    }

    @Test
    void realCrhBlueprintsComputeAccurateVisualBoundsBogeyAlignmentAndNonOverlappingLayout(@TempDir Path tempCache) throws Exception {
        Path crh380b = resolveSampleBlueprint("312122.crh");
        Path crh25b = resolveSampleBlueprint("test25b.crh");
        if (crh380b == null || crh25b == null) {
            return;
        }

        CustomClientAssetCache.setCacheDirOverride(tempCache);
        try {
            CrhArchive arch380 = CrhArchiveCodec.decode(crh380b);
            CrhArchive arch25b = CrhArchiveCodec.decode(crh25b);
            CrhBlueprintFlowAdapter.seedEmbeddedAssets(arch380);
            CrhBlueprintFlowAdapter.seedEmbeddedAssets(arch25b);

            List<CrhBlueprintFlowAdapter.CarriagePlacementMetrics> allMetrics = new ArrayList<>();
            List<Double> gaps = new ArrayList<>();

            for (CrhArchive arch : List.of(arch380, arch25b)) {
                for (int ci = 0; ci < arch.carriages().size(); ci++) {
                    CrhArchive.CarriageEntry car = arch.carriages().get(ci);
                    var bounds = CrhBlueprintFlowAdapter.normalizeAndClassify(new ArrayList<>(car.blocks().keySet()));
                    var m = CrhBlueprintFlowAdapter.computePlacementMetrics(car, bounds);

                    // Verify bogey centerline alignment and railhead contact if archive has bogeys
                    if (!car.bogeys().isEmpty()) {
                        assertTrue(m.hasBogeys());
                        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                        double frontX = 0.0, rearX = 0.0;
                        double minTreadY = Double.POSITIVE_INFINITY;
                        for (CrhArchive.BogeySnapshot b : car.bogeys()) {
                            double nx = b.localPosition().x() - bounds.minX();
                            double ny = b.localPosition().y() - bounds.minY();
                            double nz = b.localPosition().z() - bounds.minZ();
                            if (nz < minZ) { minZ = nz; frontX = nx; }
                            if (nz > maxZ) { maxZ = nz; rearX = nx; }
                            minTreadY = Math.min(minTreadY, ny - 0.75 - car.floorOffset());
                        }
                        assertEquals(0.0, ((frontX + rearX) * 0.5) - m.alignX(), 1e-6,
                                "Front & rear bogey centerline must sit on track center X=0");
                        assertEquals(BogeyTuning.RAIL_SURFACE_HEIGHT, minTreadY + m.alignY(), 1e-6,
                                "Bogey wheel tread must rest cleanly on railhead top Y=0.75");
                    }

                    // Verify visual bounds enclose all workbench triangles
                    var assets = CustomClientAssetCache.manager();
                    for (Map.Entry<Cell, BlockStateData> e : car.blocks().entrySet()) {
                        if (e.getValue().payload().orElse(null) instanceof ModelWorkbenchCellData wb) {
                            int nx = e.getKey().x() - bounds.minX();
                            int ny = e.getKey().y() - bounds.minY();
                            int nz = e.getKey().z() - bounds.minZ();
                            ProceduralMeshSpec mesh = CustomSceneEmitter.buildWorkbenchMesh(
                                    "verify_wb", 1L, wb, 0.0f,
                                    assets::meshForHash, h -> assets.rgbaForHash(h) != null);
                            for (ProceduralMeshSpec.Tri t : mesh.triangles()) {
                                assertTrue(nx + t.ax() >= m.visualMinX() - 1e-6 && nx + t.ax() <= m.visualMaxX() + 1e-6);
                                assertTrue(nz + t.az() >= m.visualMinZ() - 1e-6 && nz + t.az() <= m.visualMaxZ() + 1e-6);
                                assertTrue(nz + t.bz() >= m.visualMinZ() - 1e-6 && nz + t.bz() <= m.visualMaxZ() + 1e-6);
                                assertTrue(nz + t.cz() >= m.visualMinZ() - 1e-6 && nz + t.cz() <= m.visualMaxZ() + 1e-6);
                            }
                        }
                    }

                    allMetrics.add(m);
                    gaps.add(CrhBlueprintFlowAdapter.DEFAULT_GAP);
                }
            }

            // Specifically assert 312122.crh (CRH380B workbench overhang) exceeds raw collider block length (11 -> ~25.87)
            assertTrue(allMetrics.get(0).visualLength() > 20.0,
                    "312122.crh visualLength must capture full ModelWorkbench mesh overhang (~25.87), not raw 11-block colliders");
            assertEquals(2.5, allMetrics.get(0).alignX(), 1e-6,
                    "312122.crh must align to bogey centerline X=2.5 (fixing +1.0 block lateral shift from raw width/2=1.5)");

            // Build CarriageFlowLayout across 312122.crh + test25b.crh and assert zero visual overlap!
            assertTrue(allMetrics.size() >= 2);
            double[] lengths = allMetrics.stream().mapToDouble(CrhBlueprintFlowAdapter.CarriagePlacementMetrics::visualLength).toArray();
            double[] gapArr = gaps.stream().mapToDouble(Double::doubleValue).toArray();
            CarriageFlowLayout layout = new CarriageFlowLayout(lengths, gapArr, gapArr);
            for (int i = 0; i + 1 < allMetrics.size(); i++) {
                var a = allMetrics.get(i);
                var b = allMetrics.get(i + 1);
                double aMaxWorldZ = layout.center(i) + (a.visualMaxZ() - a.alignZ());
                double bMinWorldZ = layout.center(i + 1) + (b.visualMinZ() - b.alignZ());
                double clearance = bMinWorldZ - aMaxWorldZ;
                assertEquals(CrhBlueprintFlowAdapter.DEFAULT_GAP * 2.0, clearance, 1e-6,
                        "Adjacent carriages must maintain exact non-overlapping visual coupling clearance");
            }
        } finally {
            CustomClientAssetCache.clearAll();
            CustomClientAssetCache.setCacheDirOverride(null);
        }
    }

    private static Path resolveSampleBlueprint(String fileName) {
        Path p = Path.of("run/client/hexie_blueprints", fileName);
        if (Files.isRegularFile(p)) {
            return p;
        }
        p = Path.of("platforms/neoforge-1.21.1/run/client/hexie_blueprints", fileName);
        return Files.isRegularFile(p) ? p : null;
    }
}
