package willow.train.hexie.builder.carrier;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.running.CouplerDataReloadBridge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;

class RailwaysHookTest {
    private static final Map<String, String> STYLES = Map.of(
            "knuckle_coupler", "knuckle", "split_knuckle_coupler", "knuckle_split",
            "link_and_pin", "link", "link_and_pin_linkless", "linkless", "screwlink_coupler", "screwlink");
    private static final Cell POS = new Cell(0, 1, -4);
    private final CouplerCatalog catalog = CouplerCatalog.instance();
    private final Map<String, String> json = new TreeMap<>();

    @BeforeEach void load() throws IOException {
        for (String prefix : List.of("", "wooden_headstock_", "copycat_headstock_")) {
            for (String type : STYLES.keySet()) {
                String path = "railways/" + prefix + type;
                try (var in = getClass().getResourceAsStream("/data/hexie/vehicle/couplers/" + path + ".json")) {
                    assertNotNull(in, path);
                    json.put("hexie:" + path, new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        catalog.reload(json, "railways"::equals);
    }

    @AfterEach void clear() { catalog.clearAll(); }

    private static BlockStateData block(String block, String style) {
        return new BlockStateData(BlockId.parse("railways:" + block), Map.of(
                "facing", "south", "style", style, "upside_down", "true"));
    }

    @Test void allDefinitionsRoundTripWithoutTurningBuffersIntoHooks() {
        assertEquals(15, catalog.size());
        var client = new CouplerCatalog();
        client.installSyncedJson(catalog.synchronizedJson(), "railways"::equals, null);
        assertEquals(15, client.size());
        for (String block : List.of("link_and_pin", "headstock", "copycat_headstock")) {
            for (String style : STYLES.values()) {
                var def = client.resolveExternal(block(block, style)).orElseThrow();
                assertEquals(style.startsWith("knuckle") ? "hexie:knuckle"
                        : style.startsWith("link") ? "railways:link_and_pin" : "railways:screwlink", def.model());
                assertEquals(style, def.movingState().properties().get("style"));
                assertEquals("north", def.movingState().properties().get("facing"));
                if ("link_and_pin".equals(block)) {
                    assertTrue(def.fixedState().isAir());
                } else {
                    assertEquals("plain", def.fixedState().properties().get("style"));
                    assertEquals("true", def.fixedState().properties().get("upside_down"));
                    assertEquals(-.1875, def.movingOffset().z());
                }
            }
            assertTrue(client.find(block(block, "plain")).isEmpty());
            assertTrue(client.find(block(block, "buffer")).isEmpty());
        }
        client.installSyncedJson(catalog.synchronizedJson(), mod -> false, null);
        assertTrue(client.isEmpty());
    }

    @Test void adapterRoundTripPreservesTheNativeCopycatPayload() {
        var local = new CouplerCatalog();
        local.reload(json, "railways"::equals);
        local.setAdapterCodec(new CouplerDataReloadBridge.ForeignAdapterCodec());
        var original = new CompoundTag();
        original.putString("id", "railways:copycat_headstock");
        original.putString("Material", "minecraft:oak_planks");
        var block = block("copycat_headstock", "knuckle").withPayload(
                new OpaqueNbtFallback("railways:copycat_headstock", BlockEntityPayloadCodec.encodeTagGzip(original)));
        var adapter = new CouplerCellData.AdapterRecord("hexie:crh2a_rescue_coupler",
                "railways:knuckle", "hexie:crh2_auto", .25);
        var mounted = local.withAdapter(block, adapter);
        assertEquals(adapter, local.adapter(mounted));
        var unmounted = local.withAdapter(mounted, null);
        assertNull(local.adapter(unmounted));
        assertEquals(original, BlockEntityPayloadCodec.decodeTagGzip(
                unmounted.payloadAs(OpaqueNbtFallback.class).orElseThrow().gzippedNbt()));
    }

    @Test void pickupPreservesEndpointAdapterAndCopycatMaterialWhenCellIsStale() throws IOException {
        var original = new CompoundTag();
        original.putString("id", "railways:copycat_headstock");
        original.putString("Material", "minecraft:oak_planks");
        var cells = Map.of(POS, block("copycat_headstock", "knuckle").withPayload(
                new OpaqueNbtFallback("railways:copycat_headstock", BlockEntityPayloadCodec.encodeTagGzip(original))));
        var carId = UUID.randomUUID();
        var space = new CarriageBlockSpace(carId, 1, cells);
        var entry = new CrhArchive.CarriageEntry(1, 1, 1, 4, 4, false, cells, List.of(), List.of(), Map.of());
        var registry = new CouplerRegistry();
        var hook = DeployAndPickupService.buildCanonicalCouplings(entry, space, registry).getFirst();
        var adapter = new CouplerAdapter("hexie:crh2a_rescue_coupler", "railways:knuckle", "hexie:crh2_auto", .25);
        var profile = BuiltinBogeyProfile.CW2;
        var bogey = new BogeyDefinition(UUID.randomUUID(), "hexie:cw2", 0, profile.geometry(), profile.operating());
        var def = new CarriageDefinition(carId, List.of(bogey), List.of(hook.withAdapter(adapter)), 4, 4);
        var manager = new ConsistManager();
        manager.createConsist(UUID.randomUUID(), List.of(def), List.of(false), List.of(), Map.of(carId, cells), VehicleKind.NATIVE);

        catalog.setAdapterCodec(new CouplerDataReloadBridge.ForeignAdapterCodec());
        try (var store = new ContentAssetStore(null)) {
            var packed = DeployAndPickupService.pickUpCarriageWithFloppy(carId, manager, store,
                    new ArchiveParticipant.Registry(), "Copycat", "tester", 1_700_000_000_000L, "3.1.0");
            assertTrue(packed.success(), packed.message());
            var car = CrhArchiveCodec.decode(CrhArchiveCodec.encode(packed.archive())).carriages().getFirst();
            var restored = new CarriageBlockSpace(UUID.randomUUID(), 1, car.blocks());
            var hooks = DeployAndPickupService.buildCanonicalCouplings(car, restored, registry);
            assertEquals(1, hooks.size());
            assertEquals(adapter, hooks.getFirst().adapter());
            var cleared = catalog.withAdapter(restored.getBlock(POS), null);
            assertEquals(original, BlockEntityPayloadCodec.decodeTagGzip(
                    cleared.payloadAs(OpaqueNbtFallback.class).orElseThrow().gzippedNbt()));
        } finally {
            catalog.setAdapterCodec(null);
        }
    }

    @Test void deployRecoversMissingArchiveHookWithRailwaysGeometry() {
        var cells = Map.of(POS, block("copycat_headstock", "knuckle_split"));
        var car = new CrhArchive.CarriageEntry(1, 1, 1, 4, 4, false, cells, List.of(), List.of(), Map.of());
        var space = new CarriageBlockSpace(UUID.randomUUID(), 1, cells);
        var endpoints = DeployAndPickupService.buildCanonicalCouplings(car, space, new CouplerRegistry());
        assertEquals(1, endpoints.size());
        var hook = endpoints.getFirst();
        assertEquals("hexie:knuckle", hook.model());
        assertEquals(-.25, hook.start().z());
        assertEquals(0, hook.complete().z());
        assertEquals(.5, hook.axis().z());
        assertEquals(.5, hook.maxExtension());
    }

    @Test void trackCouplerMustWaitForTheRetractableHeadToExtend() {
        var head = new BlockStateData(Crh1aPack.HEAD_ID, Map.of("facing", "north", "open", "true"))
                .withPayload(HeadCellData.Crh1Head.DEFAULT.beginAnimation(false, 100));
        var space = new CarriageBlockSpace(UUID.randomUUID(), 1, Map.of(POS, head));
        var contact = new Point3(0, 0, -2.9);
        var hook = new CouplingEndpoint(UUID.randomUUID(), new Point3(.5, 1.5, -3.5), CouplingFacing.NORTH,
                new CouplingEndpoint.Axis(0, -.95), contact, contact, CouplingKind.RIGID, "hexie:scharfenberg");
        assertFalse(CarriageInteractionEngine.isCouplerReady(space, hook, 131));
        assertTrue(CarriageInteractionEngine.isCouplerReady(space, hook, 132));
        space.setBlock(POS, head.withProperty("open", "false"));
        assertFalse(CarriageInteractionEngine.isCouplerReady(space, hook, 133));
    }

    @Test void emitMovingModelOnceAndDropItOnDataReload() {
        var emitter = new CarriageDynamicVisualEmitter();
        var cells = Map.of(POS, block("headstock", "screwlink"));
        var context = new CarriageDynamicVisualEmitter.CarriageEmitContext(UUID.randomUUID(), UUID.randomUUID(),
                404L, null, null, cells, List.of(), 0, null, Map.of(), Map.of(), null, 1, .5f,
                null, null, null, null, null, null, null);
        assertEquals(1, countHooks(emitter, context));
        catalog.reload(json, mod -> false);
        assertEquals(0, countHooks(emitter, context));
    }

    private static long countHooks(CarriageDynamicVisualEmitter emitter, CarriageDynamicVisualEmitter.CarriageEmitContext context) {
        var builder = RenderSubmission.builder("test", 1, .5f);
        emitter.emitCarriageDynamics(context, builder);
        return builder.build().groups().stream().flatMap(group -> group.parts().stream())
                .filter(part -> part.geometryId().startsWith("blockstate:railways:link_and_pin[")
                        && part.geometryId().contains("style=screwlink")).count();
    }
}