package willow.train.hexie.custom.asset;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import static org.junit.jupiter.api.Assertions.*;

class CustomAssetReloadTest {
    private final CustomClientAssetManager assets = new CustomClientAssetManager();
    private final AtomicInteger misses = new AtomicInteger();

    private static void await(BooleanSupplier done) throws InterruptedException {
        long start = System.nanoTime();
        while (!done.getAsBoolean()) {
            assertTrue(System.nanoTime() - start < 5_000_000_000L, "Timed out waiting for asset");
            Thread.sleep(2);
        }
    }

    private static byte[] png() throws Exception {
        var img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, 0x9a123456);
        var out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "png", out));
        return out.toByteArray();
    }

    @Test
    void manifestUsesIndexAndOnlyDecodesOnDemand(@TempDir Path path) throws Exception {
        var data = png();
        String hash = AssetHash.ofBytes(data).hex();
        var panel = PanelConfig.DEFAULT.withFrontHash(hash);
        var first = PaintPresetEntry.ofPanel("one", "first", panel, "", 1L);
        var second = PaintPresetEntry.ofPanel("two", "second", panel, "", 2L);
        assets.configureCacheDir(path);
        assertTrue(assets.putBlob(AssetKind.PAINT_PNG, hash, data, true));
        var cold = new CustomClientAssetManager();
        cold.configureCacheDir(path);
        assertTrue(cold.applyManifest(10, List.of(hash), List.of(first)).isEmpty());
        assertNull(cold.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        await(() -> !cold.isDiskLoadInFlight(hash));
        var pixels = cold.rgbaForHashNonBlocking(hash, null);
        assertNotNull(pixels);
        cold.onServerDisconnect();
        assertTrue(cold.applyManifest(1, List.of(hash), List.of(second)).isEmpty());
        assertSame(pixels, cold.rgbaForHashNonBlocking(hash, null));
        assertFalse(cold.isDiskLoadInFlight(hash));
        assertEquals(0, misses.get());
    }

    @Test
    void stalePaintIndexCannotServeWrongPixelsOrBlockRecovery(@TempDir Path path) throws Exception {
        String hash = AssetHash.ofBytes(png()).hex();
        var preset = PaintPresetEntry.ofPanel("p", "test", PanelConfig.DEFAULT.withFrontHash(hash), "", 0);
        Files.createDirectories(path.resolve("paints"));
        Files.writeString(path.resolve("paints/index.json"), "[\"" + hash + "\"]");
        assets.configureCacheDir(path);
        assertTrue(assets.applyManifest(1, List.of(hash), List.of(preset)).isEmpty());
        assertNull(assets.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        await(() -> misses.get() == 1);
        assertFalse(assets.indexedPaintHashesSnapshot().contains(hash));
        assertEquals(List.of(hash), assets.applyManifest(2, List.of(hash), List.of(preset)));
    }

    @Test
    void compressedImagesAreDecodedOffThreadAndSurviveRepeatDelivery() throws Exception {
        byte[] bytes = png();
        String hash = AssetHash.ofBytes(bytes).hex();
        assertTrue(assets.putBlob(AssetKind.WORKBENCH_PNG, hash, bytes, false));
        assertNull(assets.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        await(() -> !assets.isDiskLoadInFlight(hash));
        var first = assets.rgbaForHashNonBlocking(hash, null);
        assertNotNull(first);
        long before = assets.generation();
        assertTrue(assets.putBlob(AssetKind.WORKBENCH_PNG, hash, bytes.clone(), false));
        assertEquals(before, assets.generation());
        assets.onResourceReload();
        assets.onServerDisconnect();
        assertSame(first, assets.rgbaForHashNonBlocking(hash, null));
        bytes[0] = 0;
        assertFalse(assets.putBlob(AssetKind.WORKBENCH_PNG, hash, bytes, false));
        assertSame(first, assets.rgbaForHashNonBlocking(hash, null));
        assertEquals(0, misses.get());
    }

    @Test
    void meshDecodeIsDeferredButWarmHitsAreImmediate() throws Exception {
        var cube = WorkbenchMeshData.BUILTIN_CUBE;
        byte[] bytes = cube.encodeGzip();
        String hash = AssetHash.ofBytes(bytes).hex();
        assertTrue(assets.putBlob(AssetKind.WORKBENCH_MESH, hash, bytes, false));
        assertTrue(assets.meshForHashNonBlocking(hash, k -> misses.incrementAndGet()).isEmpty());
        await(() -> !assets.isDiskLoadInFlight(hash));
        var first = assets.meshForHashNonBlocking(hash, null);
        assertFalse(first.isEmpty());
        long before = assets.generation();
        assertTrue(assets.putBlob(AssetKind.WORKBENCH_MESH, hash, bytes.clone(), false));
        assertEquals(before, assets.generation());
        assertSame(first, assets.meshForHashNonBlocking(hash, null));
        assertEquals(0, misses.get());
    }

    @Test
    void concurrentWrongFormatProbeCannotSwallowTheImageRequest() throws Exception {
        byte[] bytes = png();
        String hash = AssetHash.ofBytes(bytes).hex();
        assets.putBlob(AssetKind.WORKBENCH_PNG, hash, bytes, false);
        assets.rawBlob(hash)[0] = 0;
        assertArrayEquals(bytes, assets.rawBlob(hash));
        assertTrue(assets.meshForHashNonBlocking(hash, k -> misses.incrementAndGet()).isEmpty());
        assertNull(assets.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        await(() -> !assets.isDiskLoadInFlight(hash));
        assertNotNull(assets.rgbaForHashNonBlocking(hash, null));
        assertEquals(0, misses.get());
    }

    @Test
    void missingBytesNotifyAfterBackgroundProbeAndRecoverWhenDelivered() throws Exception {
        byte[] bytes = png();
        String hash = AssetHash.ofBytes(bytes).hex();
        assertNull(assets.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        await(() -> misses.get() == 1);
        assertTrue(assets.onStickerImageReceived(hash, bytes));
        assertNotNull(assets.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        assertEquals(1, misses.get());
    }

    @Test
    void stickerDeliveryPublishesPixelsAndStillPersistsOnRepeat(@TempDir Path path) throws Exception {
        byte[] bytes = png();
        String hash = AssetHash.ofBytes(bytes).hex();
        assets.configureCacheDirs(null, null, path);
        assets.enqueueStickerImage(hash, bytes);
        await(() -> !assets.isDiskLoadInFlight(hash));
        var first = assets.rgbaForHashNonBlocking(hash, null);
        assertNotNull(first);
        assertArrayEquals(new byte[]{0x12, 0x34, 0x56, (byte) 0x9a}, java.util.Arrays.copyOf(first.rgba(), 4));
        long before = assets.generation();
        assertTrue(assets.onStickerImageReceived(hash, bytes));
        assertSame(first, assets.rgbaForHashNonBlocking(hash, null));
        assertEquals(before, assets.generation());
        var cold = new CustomClientAssetManager();
        cold.configureCacheDirs(null, null, path);
        assertNull(cold.rgbaForHashNonBlocking(hash, k -> misses.incrementAndGet()));
        await(() -> !cold.isDiskLoadInFlight(hash));
        assertArrayEquals(first.rgba(), cold.rgbaForHashNonBlocking(hash, null).rgba());
        assertEquals(0, misses.get());
    }
}
