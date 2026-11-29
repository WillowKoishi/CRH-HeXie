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
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("hexie")
@PrefixGameTestTemplate(false)
public final class Carriage25FoldingDoorGameTests {
    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("hexie", path); }
    private static Block door() { return BuiltInRegistries.BLOCK.get(id("carriage25g_folding_door")); }
    private static BlockHitResult hit(BlockPos pos) { return new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false); }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void foldingDoorPlacesBothHalvesWithClickedHinge(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var block = door();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        helper.assertTrue(MovingInteractionBehaviour.REGISTRY.get(block) != null,
                "Captured carriages need the same folding-door controls");
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            Direction right = facing.getClockWise();
            player.setPos(Vec3.atCenterOf(pos.relative(facing, 3)));
            player.setYRot(facing.getOpposite().toYRot());
            for (DoorHingeSide expected : DoorHingeSide.values()) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                double side = expected == DoorHingeSide.RIGHT ? .25 : -.25;
                Vec3 where = Vec3.atLowerCornerOf(pos).add(
                        .5 + side * right.getStepX(), 0, .5 + side * right.getStepZ());
                var stack = new ItemStack(block);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                stack.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack,
                        new BlockHitResult(where, Direction.UP, pos.below(), false)));
                var lower = level.getBlockState(pos);
                var upper = level.getBlockState(pos.above());
                helper.assertTrue(lower.is(block) && upper.is(block) && stack.isEmpty(),
                        "Placement must create exactly one complete two-block door");
                helper.assertTrue(lower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                                && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER,
                        "The door halves must have their correct heights");
                helper.assertTrue(lower.getValue(DoorBlock.FACING) == facing
                                && upper.getValue(DoorBlock.FACING) == facing
                                && lower.getValue(DoorBlock.HINGE) == expected
                                && upper.getValue(DoorBlock.HINGE) == expected,
                        "Both halves must use the clicked left/right hinge in all four directions");
                helper.assertTrue(!lower.getValue(DoorBlock.OPEN) && !upper.getValue(DoorBlock.OPEN),
                        "The newly placed door must be closed");
            }
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        var blocked = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, blocked);
        blocked.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, blocked,
                new BlockHitResult(Vec3.atLowerCornerOf(pos).add(.5, 0, .5), Direction.UP, pos.below(), false)));
        helper.assertTrue(level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).is(Blocks.STONE)
                        && blocked.getCount() == 1, "Placement must respect an occupied upper cell");
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void foldingDoorOpensMirrorsAndClearsPassage(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var block = door();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var wrench = new ItemStack(BuiltInRegistries.ITEM.get(id("harmony_wrench")));
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            var lower = block.defaultBlockState().setValue(DoorBlock.FACING, facing);
            level.setBlock(pos, lower, Block.UPDATE_ALL);
            level.setBlock(pos.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
            lower = level.getBlockState(pos);
            var plate = lower.getCollisionShape(level, pos);
            helper.assertTrue(plate.toAabbs().size() == 1
                            && Math.abs(plate.toAabbs().getFirst().getXsize() * plate.toAabbs().getFirst().getZsize() - 3 / 16d) < 1e-8,
                    "Each closed half must be a one-block-wide thin plate");
            helper.assertTrue(!Shapes.joinIsNotEmpty(plate, level.getBlockState(pos.above()).getCollisionShape(level, pos.above()),
                            BooleanOp.NOT_SAME), "The closed plate must cover both vertical cells");
            helper.assertTrue(lower.useWithoutItem(level, player, hit(pos)) == InteractionResult.CONSUME,
                    "Ordinary right click must open the door");
            var opened = level.getBlockState(pos);
            helper.assertTrue(opened.getValue(DoorBlock.OPEN) && level.getBlockState(pos.above()).getValue(DoorBlock.OPEN),
                    "Opening either half must synchronize the complete door");
            helper.assertTrue(opened.getCollisionShape(level, pos).isEmpty()
                            && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty(),
                    "The two-block doorway must be passable while open");
            player.setItemInHand(InteractionHand.MAIN_HAND, wrench);
            helper.assertTrue(opened.useItemOn(wrench, level, player, InteractionHand.MAIN_HAND, hit(pos))
                            == ItemInteractionResult.CONSUME, "The Harmony wrench must mirror the door");
            var mirrored = level.getBlockState(pos);
            helper.assertTrue(mirrored.getValue(DoorBlock.HINGE) != opened.getValue(DoorBlock.HINGE)
                            && level.getBlockState(pos.above()).getValue(DoorBlock.HINGE) == mirrored.getValue(DoorBlock.HINGE)
                            && mirrored.getValue(DoorBlock.OPEN), "Mirroring must update both halves without closing");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            helper.assertTrue(mirrored.useWithoutItem(level, player, hit(pos)) == InteractionResult.CONSUME
                            && !level.getBlockState(pos).getValue(DoorBlock.OPEN)
                            && !level.getBlockState(pos.above()).getValue(DoorBlock.OPEN),
                    "A second ordinary right click must close the whole door");
            helper.assertTrue(Block.getDrops(level.getBlockState(pos), level, pos, null).size() == 1
                            && Block.getDrops(level.getBlockState(pos.above()), level, pos.above(), null).isEmpty(),
                    "Breaking the two-block door must drop only one item");
        }
        for (var state : block.getStateDefinition().getPossibleStates())
            helper.assertTrue(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), NbtUtils.writeBlockState(state)) == state,
                    "Saved doors must retain facing, hinge, open state and half");
        helper.succeed();
    }
}
