package willow.train.hexie.mc.neoforge1211.consist;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.*;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractRequest;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;

import static org.junit.jupiter.api.Assertions.*;

class MovingBlockInteractionTest {
    private static RegistryAccess registries;
    private final CarriageBlockSpace space = new CarriageBlockSpace(UUID.randomUUID());
    private final Cell cell = new Cell(1, -2, 3);
    private final BlockStateData barrel = new BlockStateData(new BlockId("minecraft", "barrel"));

    @BeforeAll static void bootstrap() {
        if (LoadingModList.get() == null) LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @AfterEach void reset() { MovingContainer.clearSessions(); }

    private MovingContainer load() {
        return MovingContainer.getOrLoad(space, cell, registries,
                () -> new BarrelBlockEntity(new BlockPos(1, -2, 3), Blocks.BARREL.defaultBlockState()));
    }

    @Test void simultaneousViewersShareInventoryAndLastClosePersistsChanges() {
        space.setBlock(cell, barrel);
        var first = load();
        first.startOpen(null);
        first.setItem(0, new ItemStack(Items.DIAMOND, 7));
        var second = load();
        assertSame(first, second);
        second.startOpen(null);
        first.stopOpen(null);
        assertSame(second, load());
        assertEquals(3, second.removeItem(0, 3).getCount());
        long revision = space.revision();
        second.setChanged();
        assertEquals(revision, space.revision());
        second.stopOpen(null);

        var reopened = load();
        assertNotSame(first, reopened);
        assertTrue(reopened.getItem(0).is(Items.DIAMOND));
        assertEquals(4, reopened.getItem(0).getCount());
        reopened.clearContent();
        assertTrue(load().isEmpty());
    }

    @Test void staleMenuCannotWriteThroughReplacementOrLeakToAnotherCarriage() {
        space.setBlock(cell, barrel);
        var old = load();
        old.startOpen(null);
        old.setItem(1, new ItemStack(Items.GOLD_INGOT));
        var other = new CarriageBlockSpace(UUID.randomUUID());
        other.setBlock(cell, barrel);
        assertTrue(MovingContainer.getOrLoad(other, cell, registries,
                () -> new BarrelBlockEntity(new BlockPos(1, -2, 3), Blocks.BARREL.defaultBlockState())).isEmpty());
        space.removeBlock(cell);
        old.clearContent();
        assertTrue(space.getBlock(cell).isAir());
        assertNull(load());
        old.stopOpen(null);
    }

    @Test void nativeStateWritebackKeepsPayloadAndForeignProperties() {
        var original = new BlockStateData(new BlockId("minecraft", "oak_door"),
                Map.of("half", "upper", "open", "false", "extra", "keep"))
                .withPayload(new OpaqueNbtFallback(new byte[]{1, 2, 3}));
        var door = BlockEntityEditMenu.resolveBlockState(original);
        var updated = CarriageLocalLevel.mergeState(original, door.setValue(DoorBlock.OPEN, true));
        assertEquals("true", updated.properties().get("open"));
        assertEquals("upper", updated.properties().get("half"));
        assertEquals("keep", updated.properties().get("extra"));
        assertEquals(original.payload(), updated.payload());
        assertTrue(MovingBlockInteractions.supports(original));
        assertTrue(MovingBlockInteractions.supports(barrel));
        assertFalse(MovingBlockInteractions.supports(new BlockStateData(new BlockId("minecraft", "stone"))));
    }

    @Test void platformHandlerRunsOnceOnlyForValidatedHits() {
        UUID train = UUID.randomUUID();
        UUID car = space.spaceId();
        var definition = new CarriageDefinition(car, List.of(
                new BogeyDefinition(UUID.randomUUID(), "test:bogey", 0,
                        new BogeyGeometry(.5, List.of(-1., 1.)),
                        new BogeyParameters(100000, 80000, 100000, 0, .5, 1))), List.of(), 6, 6);
        var consists = new ConsistManager();
        consists.createConsist(train, List.of(definition), List.of(false), List.of(),
                Map.of(car, Map.of(cell, barrel)), VehicleKind.NATIVE);
        var engine = new CarriageInteractionEngine(consists);
        Vec hit = new Vec(1.5, -1, 3.5);
        var message = new InteractMsg(train, car, cell, Face.UP, hit, false, false);
        var player = UUID.randomUUID();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.BiPredicate<CarriageBlockSpace, BlockStateData> handler = (target, data) -> {
            assertSame(consists.blockSpace(car).orElseThrow(), target);
            assertEquals(barrel, data);
            calls.incrementAndGet();
            return true;
        };
        String dim = ConsistTopology.DEFAULT_DIMENSION_ID;
        for (var request : List.of(
                new InteractRequest(player, dim, hit, true, false, true, message, BlockId.AIR, BlockId.AIR, 1),
                new InteractRequest(player, "minecraft:the_nether", hit, false, false, true, message, BlockId.AIR, BlockId.AIR, 1),
                new InteractRequest(player, dim, new Vec(0, 300, 0), false, false, true, message, BlockId.AIR, BlockId.AIR, 1))) {
            assertFalse(engine.interact(request, handler).handled());
        }
        assertEquals(0, calls.get());
        var valid = new InteractRequest(player, dim, hit, false, false, true, message, BlockId.AIR, BlockId.AIR, 2);
        assertTrue(engine.interact(valid, handler).handled());
        assertEquals(1, calls.get());
    }

    @Test void multipleSlotChangesKeepTheFirstPatchBaseAndOnlyFinalState() {
        long initial = space.revision();
        space.setBlock(cell, barrel);
        var inventory = load();
        inventory.setItem(0, new ItemStack(Items.APPLE, 3));
        inventory.removeItem(0, 2);
        assertTrue(space.revision() > initial + 1);
        assertEquals(initial, space.pendingCellBaseRevision());
        assertEquals(1, space.drainPendingCellChanges().size());
        assertEquals(space.revision(), space.pendingCellBaseRevision());
        assertEquals(1, load().getItem(0).getCount());
    }

    @Test void mountingAnInventoryRetiresItsExistingMenuWithoutTouchingOtherCells() {
        space.setBlock(cell, barrel);
        var old = load();
        old.startOpen(null);
        old.setItem(0, new ItemStack(Items.APPLE, 5));
        NeoForgeCarriageInteractionAdapter.onStorageMounted(space, new Cell(4, 5, 6));
        assertSame(old, load());
        NeoForgeCarriageInteractionAdapter.onStorageMounted(space, cell);
        old.clearContent();
        old.stopOpen(null);
        assertEquals(5, load().getItem(0).getCount());
    }
}
