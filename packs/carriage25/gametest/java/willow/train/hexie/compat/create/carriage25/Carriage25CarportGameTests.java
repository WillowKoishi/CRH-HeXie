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
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelExtension;

@GameTestHolder("hexie")
@PrefixGameTestTemplate(false)
public final class Carriage25CarportGameTests {
    private static final String[] NAMES = {"carriage25g_carport_mid", "carriage25g_carport_side"};
    private static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath("hexie", name); }
    private static BlockHitResult hit(BlockPos pos, Direction face) {
        return new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void shellInteraction(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var wrench = new ItemStack(BuiltInRegistries.ITEM.get(id("harmony_wrench")));
        for (String name : NAMES) {
            var roof = BuiltInRegistries.BLOCK.get(id(name));
            helper.assertTrue(!roof.defaultBlockState().getValue(BlockStateProperties.OPEN), "New roofs must show the complete shell");
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                for (DoorHingeSide hinge : DoorHingeSide.values()) {
                    var initial = roof.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                            .setValue(BlockStateProperties.DOOR_HINGE, hinge);
                    level.setBlock(pos, initial, Block.UPDATE_ALL);
                    player.setItemInHand(InteractionHand.MAIN_HAND, wrench);
                    for (Direction face : Direction.values()) {
                        initial.useItemOn(wrench, level, player, InteractionHand.MAIN_HAND, hit(pos, face));
                        var open = level.getBlockState(pos);
                        helper.assertTrue(open == initial.setValue(BlockStateProperties.OPEN, true), "Wrench must hide only the complete roof on every face");
                        open.useItemOn(wrench, level, player, InteractionHand.MAIN_HAND, hit(pos, face));
                        helper.assertTrue(level.getBlockState(pos) == initial, "Second wrench click must restore the complete roof");
                    }
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    player.setItemInHand(InteractionHand.OFF_HAND, wrench);
                    initial.useItemOn(ItemStack.EMPTY, level, player, InteractionHand.MAIN_HAND, hit(pos, Direction.UP));
                    var open = level.getBlockState(pos);
                    helper.assertTrue(open.getValue(BlockStateProperties.OPEN), "Empty main hand must recognize the offhand wrench");
                    open.useWithoutItem(level, player, hit(pos, Direction.UP));
                    helper.assertTrue(level.getBlockState(pos) == open, "Offhand wrench must not also mirror the roof");
                    player.getAbilities().mayBuild = false;
                    helper.assertTrue(open.useItemOn(wrench, level, player, InteractionHand.OFF_HAND, hit(pos, Direction.DOWN)) == ItemInteractionResult.FAIL
                            && level.getBlockState(pos) == open, "Restricted players must not change roofs");
                    player.getAbilities().mayBuild = true;
                    player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                    open.useWithoutItem(level, player, hit(pos, Direction.UP));
                    helper.assertTrue(level.getBlockState(pos) == open.cycle(BlockStateProperties.DOOR_HINGE), "Empty hands must mirror without closing the roof");
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void placementAndPersistence(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        for (String name : NAMES) {
            var roof = BuiltInRegistries.BLOCK.get(id(name));
            helper.assertTrue(MovingInteractionBehaviour.REGISTRY.get(roof) != null, "Assembled roof interactions must be registered");
            helper.assertTrue(HexieBridges.partBlock().panelExtension(roof.defaultBlockState()) == PanelExtension.ROOF,
                    "Roofs must register for shared continuous placement");
            helper.assertTrue(HexieBridges.toolOps().carriagePartCatalog().palette("Carriage25G").stream().anyMatch(stack -> stack.is(roof.asItem())),
                    "Both roofs must appear in the 25G palette");
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                clear(helper, pos);
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                player.setPos(Vec3.atCenterOf(pos.relative(facing, 3)));
                player.setYRot(facing.getOpposite().toYRot());
                var stack = new ItemStack(roof, 2);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                stack.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack,
                        new BlockHitResult(Vec3.atLowerCornerOf(pos).add(.5, 0, .5), Direction.UP, pos.below(), false)));
                var placed = level.getBlockState(pos);
                helper.assertTrue(placed.is(roof) && placed.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing
                        && !placed.getValue(BlockStateProperties.OPEN) && stack.getCount() == 1,
                        "Placement must face the player with the complete roof visible");
                var full = placed.getCollisionShape(level, pos);
                var skeleton = placed.setValue(BlockStateProperties.OPEN, true).getCollisionShape(level, pos);
                helper.assertTrue(!skeleton.isEmpty() && Shapes.joinIsNotEmpty(full, skeleton, BooleanOp.ONLY_FIRST)
                        && !Shapes.joinIsNotEmpty(skeleton, full, BooleanOp.ONLY_FIRST),
                        "Hiding the complete shell must leave only the skeleton collision");
                helper.assertTrue(Math.abs(full.max(Direction.Axis.Y) - (name.endsWith("mid") ? 19.2 : 17.2) / 16) < 1e-7
                        && Math.abs(skeleton.max(Direction.Axis.Y) - (name.endsWith("mid") ? 12d : 11d) / 16) < 1e-7,
                        "Collision height must match the transformed Blockbench meshes: " + name + " full="
                                + full.max(Direction.Axis.Y) + " skeleton=" + skeleton.max(Direction.Axis.Y));
                for (var state : roof.getStateDefinition().getPossibleStates()) {
                    helper.assertTrue(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), NbtUtils.writeBlockState(state)) == state,
                            "Shell, facing and handedness must survive saving");
                    for (Mirror mirror : Mirror.values())
                        helper.assertTrue(state.mirror(mirror).mirror(mirror) == state, "Double reflection must restore roof state");
                    var drops = Block.getDrops(state, level, pos, null);
                    helper.assertTrue(drops.size() == 1 && drops.getFirst().is(roof.asItem()) && drops.getFirst().getCount() == 1,
                            "Every roof variant must drop one matching item");
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void continuousPlacement(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(pos.above(3)));
        for (String name : NAMES) {
            var roof = BuiltInRegistries.BLOCK.get(id(name));
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                for (DoorHingeSide hinge : DoorHingeSide.values()) {
                    for (boolean open : new boolean[] {false, true}) {
                        for (Direction direction : new Direction[] {facing.getClockWise(), facing.getCounterClockWise()}) {
                            for (InteractionHand hand : InteractionHand.values()) {
                                clear(helper, pos);
                                var source = roof.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                                        .setValue(BlockStateProperties.DOOR_HINGE, hinge).setValue(BlockStateProperties.OPEN, open);
                                level.setBlock(pos, source, Block.UPDATE_ALL);
                                var stack = new ItemStack(roof, 2);
                                player.setItemInHand(hand, stack);
                                var edge = new BlockHitResult(Vec3.atCenterOf(pos).add(direction.getStepX() * .49, .4, direction.getStepZ() * .49), Direction.UP, pos, false);
                                source.useItemOn(stack, level, player, hand, edge);
                                var placed = level.getBlockState(pos.relative(direction));
                                helper.assertTrue(placed.is(roof) && placed.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing
                                        && placed.getValue(BlockStateProperties.DOOR_HINGE) == hinge && placed.getValue(BlockStateProperties.OPEN) == open,
                                        "Roof extension must follow the train axis and copy facing, mirror and shell selection");
                                helper.assertTrue(stack.getCount() == 1 && level.getBlockState(pos) == source && level.isEmptyBlock(pos.above()),
                                        "Extension must preserve the source and consume one roof at the same height");
                                player.setItemInHand(hand, ItemStack.EMPTY);
                            }
                        }
                    }
                }
            }
            clear(helper, pos);
            var source = roof.defaultBlockState();
            level.setBlock(pos, source, Block.UPDATE_ALL);
            level.setBlock(pos.east(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(pos.west(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            var stack = new ItemStack(roof, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            helper.assertTrue(source.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, hit(pos, Direction.UP)) == ItemInteractionResult.FAIL
                    && stack.getCount() == 2 && level.isEmptyBlock(pos.above()), "Blocked roof extension must fail without consuming an item");
        }
        helper.succeed();
    }

    private static void clear(GameTestHelper helper, BlockPos pos) {
        for (var at : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)))
            helper.getLevel().setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }
}
