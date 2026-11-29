package willow.train.hexie.compat.create.carriage25;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("hexie")
@PrefixGameTestTemplate(false)
public final class Carriage25LadderGameTests {
    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("hexie", path); }
    private static Block ladder() { return BuiltInRegistries.BLOCK.get(id("carriage25g_foldingdoor_ladder")); }
    private static BlockHitResult hit(BlockPos pos) { return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false); }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void boardingLadderInteractions(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var block = ladder();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var wrench = new ItemStack(BuiltInRegistries.ITEM.get(id("harmony_wrench")));
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            var closed = block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
            level.setBlock(pos, closed, Block.UPDATE_ALL);
            closed.useWithoutItem(level, player, hit(pos));
            var opened = level.getBlockState(pos);
            helper.assertTrue(opened == closed.cycle(BlockStateProperties.OPEN), "Ordinary right click must open the cover");
            player.setItemInHand(InteractionHand.MAIN_HAND, wrench);
            opened.useItemOn(wrench, level, player, InteractionHand.MAIN_HAND, hit(pos));
            var mirrored = level.getBlockState(pos);
            helper.assertTrue(mirrored == opened.cycle(BlockStateProperties.DOOR_HINGE), "Wrench must mirror the complete ladder without closing the cover");
            mirrored.useItemOn(wrench, level, player, InteractionHand.MAIN_HAND, hit(pos));
            helper.assertTrue(level.getBlockState(pos) == opened, "Second wrench click must restore the original handedness");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, wrench);
            opened.useItemOn(ItemStack.EMPTY, level, player, InteractionHand.MAIN_HAND, hit(pos));
            mirrored = level.getBlockState(pos);
            helper.assertTrue(mirrored == opened.cycle(BlockStateProperties.DOOR_HINGE), "Offhand wrench must mirror once");
            helper.assertTrue(mirrored.useWithoutItem(level, player, hit(pos)) == InteractionResult.PASS
                    && level.getBlockState(pos) == mirrored, "Offhand wrench must not also toggle the cover");
            player.getAbilities().mayBuild = false;
            helper.assertTrue(mirrored.useItemOn(wrench, level, player, InteractionHand.OFF_HAND, hit(pos)) == ItemInteractionResult.FAIL
                    && level.getBlockState(pos) == mirrored, "Restricted players must not change handedness");
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            helper.assertTrue(mirrored.useWithoutItem(level, player, hit(pos)) == InteractionResult.FAIL
                    && level.getBlockState(pos) == mirrored, "Restricted players must not toggle the cover");
            player.getAbilities().mayBuild = true;
            // Vanilla forwards PASS_TO_DEFAULT_BLOCK_INTERACTION to useWithoutItem even with an item held.
            var held = new ItemStack(Blocks.STONE);
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            helper.assertTrue(mirrored.useItemOn(held, level, player, InteractionHand.MAIN_HAND, hit(pos))
                    == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION, "Ordinary held items must retain default block interaction");
            mirrored.useWithoutItem(level, player, hit(pos));
            helper.assertTrue(level.getBlockState(pos) == mirrored.cycle(BlockStateProperties.OPEN), "Ordinary right click must close the cover while retaining its mirror");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void boardingLadderPlacementCollisionAndSave(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var block = ladder();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        helper.assertTrue(MovingInteractionBehaviour.REGISTRY.get(block) != null, "Moving-carriage interactions must be installed");
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            player.setPos(Vec3.atCenterOf(pos.relative(facing, 3)));
            player.setYRot(facing.getOpposite().toYRot());
            var stack = new ItemStack(block, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            stack.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack,
                    new BlockHitResult(Vec3.atLowerCornerOf(pos).add(.5, 0, .5), Direction.UP, pos.below(), false)));
            var state = level.getBlockState(pos);
            helper.assertTrue(state.is(block) && stack.getCount() == 1 && !state.getValue(BlockStateProperties.OPEN)
                    && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing, "Placement must face the player with a closed cover");
            var closed = state.getCollisionShape(level, pos);
            helper.assertTrue(!Shapes.joinIsNotEmpty(closed, Shapes.block(), BooleanOp.NOT_SAME), "Closed collision must be exactly one cube");
            for (DoorHingeSide hinge : DoorHingeSide.values()) {
                var opened = state.setValue(BlockStateProperties.OPEN, true).setValue(BlockStateProperties.DOOR_HINGE, hinge);
                var collision = opened.getCollisionShape(level, pos);
                helper.assertTrue(Shapes.joinIsNotEmpty(Shapes.block(), collision, BooleanOp.ONLY_FIRST), "Opening must expose a stair-shaped passage");
                double[] depths = {.1, .22, .4, .8}, heights = {.13125, .425, .6875, 1};
                for (int i = 0; i < depths.length; i++) {
                    var from = rotate(new Vec3(.5, 2, depths[i]), facing).add(Vec3.atLowerCornerOf(pos));
                    var to = rotate(new Vec3(.5, -1, depths[i]), facing).add(Vec3.atLowerCornerOf(pos));
                    var clipped = collision.clip(from, to, pos);
                    helper.assertTrue(clipped != null && Math.abs(clipped.getLocation().y - pos.getY() - heights[i]) < 1e-6,
                            "Open collision must follow each authored tread and the landing: " + facing + " tread=" + i);
                }
                double x = hinge == DoorHingeSide.LEFT ? .1 : .9;
                var from = rotate(new Vec3(x, 1.3, -1), facing).add(Vec3.atLowerCornerOf(pos));
                var to = rotate(new Vec3(x, 1.3, 1), facing).add(Vec3.atLowerCornerOf(pos));
                helper.assertTrue(opened.getShape(level, pos).clip(from, to, pos) != null
                        && collision.clip(from, to, pos) == null, "The flipped cover must remain selectable above the stair-only collision");
            }
        }
        for (var state : block.getStateDefinition().getPossibleStates()) {
            helper.assertTrue(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), NbtUtils.writeBlockState(state)) == state,
                    "Facing, cover and mirror must survive saving");
            for (Mirror mirror : Mirror.values())
                helper.assertTrue(state.mirror(mirror).mirror(mirror) == state, "Double reflection must restore the ladder");
            helper.assertTrue(state.rotate(Rotation.CLOCKWISE_90).rotate(Rotation.CLOCKWISE_90)
                    .rotate(Rotation.CLOCKWISE_90).rotate(Rotation.CLOCKWISE_90) == state, "Four turns must restore the ladder");
            var drops = Block.getDrops(state, level, pos, null);
            helper.assertTrue(drops.size() == 1 && drops.getFirst().is(block.asItem()), "Every ladder state must drop its own item once");
        }
        helper.succeed();
    }

    private static Vec3 rotate(Vec3 p, Direction facing) {
        return switch (facing) {
            case EAST -> new Vec3(1 - p.z, p.y, p.x);
            case SOUTH -> new Vec3(1 - p.x, p.y, 1 - p.z);
            case WEST -> new Vec3(p.z, p.y, 1 - p.x);
            default -> p;
        };
    }
}
