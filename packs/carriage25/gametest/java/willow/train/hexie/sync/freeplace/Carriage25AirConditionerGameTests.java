package willow.train.hexie.sync.freeplace;

import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.core.freeplace.FreePlaceSurface;

@GameTestHolder("hexie")
@PrefixGameTestTemplate(false)
public final class Carriage25AirConditionerGameTests {
    private static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath("hexie", name); }
    private static final String[] NAMES = {"carriage25g_ac_kld29", "carriage25g_ac_kld40"};

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void airConditionerGeometryAndSave(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        for (String name : NAMES) {
            Block block = BuiltInRegistries.BLOCK.get(id(name));
            var type = (FreePlaceBlockType) block;
            helper.assertTrue(type.placementModels().length == 1, "Air conditioners must retain their own fixed model");
            var stack = new ItemStack(block);
            helper.assertTrue(FreePlaceConfig.readItemModelId(stack).equals("hexie:" + name), "Plain stacks must preview their own model");
            FreePlaceConfig.writeItemModelId(stack, "hard_seat");
            helper.assertTrue(FreePlaceConfig.readItemModelId(stack).equals("hexie:" + name), "Seat tags must not change an air conditioner");
            level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_ALL);
            var be = level.getBlockEntity(pos);
            helper.assertTrue(be instanceof FreePlaceBlockEntityView && be.getType().isValid(block.defaultBlockState()),
                    "The shared free-place entity must accept pack blocks");
            var view = (FreePlaceBlockEntityView) be;
            for (float yaw : new float[] {0, 45, 90, 180, 270}) {
                var cfg = new FreePlaceConfig("hexie:" + name, yaw, 15, -10, .125f, -.5f, -.25f);
                view.setConfig(cfg);
                AABB probe = type.placementBounds(cfg);
                helper.assertTrue(Math.abs(probe.getXsize() - .5) < 1e-7 && Math.abs(probe.getZsize() - .5) < 1e-7,
                        "Only the placement probe must stay at 0.5 x 0.5");
                var full = cfg.transformedBounds(cfg.model().bounds());
                var state = level.getBlockState(pos);
                helper.assertTrue(state.getShape(level, pos).bounds().equals(full)
                                && state.getCollisionShape(level, pos).bounds().equals(full),
                        "Player selection and collision must cover the complete posed air conditioner");
                helper.assertTrue(full.getXsize() > .5 && full.getZsize() > .5, "Physical geometry must exceed the placement probe");
                helper.assertTrue(cfg.seatWorldPositions(pos).isEmpty(), "Air conditioners must not provide chair seats");
                var restored = BlockEntity.loadStatic(pos, state, be.saveWithFullMetadata(level.registryAccess()), level.registryAccess());
                helper.assertTrue(restored instanceof FreePlaceBlockEntityView saved && saved.config().equals(cfg),
                        "Air-conditioner ID, rotation and offsets must survive saving");
            }
            var drops = Block.getDrops(block.defaultBlockState(), level, pos, be);
            helper.assertTrue(drops.size() == 1 && drops.getFirst().is(block.asItem()), "Drops must preserve the air-conditioner item type");
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        for (var model : new FreePlaceModel[] {FreePlaceModel.HARD_SEAT, FreePlaceModel.SOFT_SEAT}) {
            var chairStack = new ItemStack(BuiltInRegistries.ITEM.get(model.itemId()));
            helper.assertTrue(FreePlaceConfig.readItemModelId(chairStack).equals(model.id()),
                    "Each dedicated chair item must retain its own model");
            FreePlaceConfig.writeItemModelId(chairStack, "hexie:carriage25g_ac_kld29");
            helper.assertTrue(FreePlaceConfig.readItemModelId(chairStack).equals(model.id()),
                    "Air-conditioner tags must not change a dedicated chair item");
        }
        helper.assertTrue(FreePlaceConfig.DEFAULT.seatWorldPositions(pos).size() == 4
                && FreePlaceConfig.DEFAULT.withModel(FreePlaceModel.SOFT_SEAT.id()).seatWorldPositions(pos).size() == 1,
                "Existing chair seat counts must be preserved");
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void airConditionerPlacementPackets(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = FakePlayerFactory.getMinecraft(level);
        player.setPos(Vec3.atCenterOf(pos.above(3)));
        player.getAbilities().instabuild = false;
        player.getAbilities().mayBuild = true;
        IPayloadContext context = (IPayloadContext) Proxy.newProxyInstance(IPayloadContext.class.getClassLoader(),
                new Class<?>[] {IPayloadContext.class}, (proxy, method, args) -> {
                    if (method.getName().equals("player")) return player;
                    if (method.getName().equals("enqueueWork")) {
                        if (args[0] instanceof Runnable action) { action.run(); return CompletableFuture.completedFuture(null); }
                        return CompletableFuture.completedFuture(((Supplier<?>) args[0]).get());
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        for (String name : NAMES) {
            Block block = BuiltInRegistries.BLOCK.get(id(name));
            var type = (FreePlaceBlockType) block;
            for (InteractionHand hand : InteractionHand.values()) {
                clear(helper, pos);
                level.setBlock(pos.below(), Blocks.STONE_SLAB.defaultBlockState(), Block.UPDATE_ALL);
                for (Direction side : Direction.Plane.HORIZONTAL)
                    level.setBlock(pos.relative(side), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                var shape = level.getBlockState(pos.below()).getCollisionShape(level, pos.below());
                var hit = shape.clip(Vec3.atCenterOf(pos.above()), Vec3.atCenterOf(pos.below(2)), pos.below());
                var surface = FreePlaceSurface.find(shape, pos.below(), hit);
                var offset = surface.offset(pos, true);
                var cfg = new FreePlaceConfig(type.defaultModelId(), 90, 0, 0, (float) offset.x, (float) offset.y, (float) offset.z);
                helper.assertTrue(level.getBlockCollisions(null, cfg.transformedBounds(cfg.model().bounds()).move(pos)).iterator().hasNext(),
                        "The test must really overlap neighboring blocks with the full model");
                var stack = new ItemStack(block, 2);
                player.setItemInHand(hand, stack);
                new FreePlacePlacePacket(pos, hand, cfg).handle(context);
                helper.assertTrue(level.getBlockState(pos).is(block) && stack.getCount() == 1,
                        "The packet must place the held air conditioner and consume exactly one item");
                var view = (FreePlaceBlockEntityView) level.getBlockEntity(pos);
                helper.assertTrue(view.config().equals(cfg) && view.config().offsetY() == -.5f,
                        "Actual placement must preserve the slab-aligned preview configuration");
                var edited = new FreePlaceConfig("hard_seat", 180, 15, 25, .25f, -.5f, -.125f);
                new FreePlaceUpdatePacket(pos, edited).handle(context);
                helper.assertTrue(view.config().modelId().equals(type.defaultModelId()) && view.config().yaw() == 180,
                        "Pose editing must retain the fixed air-conditioner model");
                player.setItemInHand(hand, ItemStack.EMPTY);
            }
            clear(helper, pos);
            level.setBlock(pos.east(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            var blocked = type.normalizeConfig(null).withOffset(1, 0, 0);
            helper.assertTrue(level.getBlockCollisions(null, type.placementBounds(blocked).move(pos)).iterator().hasNext(),
                    "The center reference must really overlap an existing block");
            var stack = new ItemStack(block, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            new FreePlacePlacePacket(pos, InteractionHand.MAIN_HAND, blocked).handle(context);
            helper.assertTrue(level.getBlockState(pos).is(block) && level.getBlockState(pos.east()).is(Blocks.STONE)
                            && stack.getCount() == 1,
                    "Even a blocked model center must permit placement without removing existing blocks");
        }
        helper.succeed();
    }

    private static void clear(GameTestHelper helper, BlockPos pos) {
        for (var at : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)))
            helper.getLevel().setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }
}
