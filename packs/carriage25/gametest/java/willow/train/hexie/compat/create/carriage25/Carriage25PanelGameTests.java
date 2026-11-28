package willow.train.hexie.compat.create.carriage25;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import java.util.Arrays;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH2PanelBlockView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelExtension;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingsView;

@GameTestHolder("hexie")
@PrefixGameTestTemplate(false)
public final class Carriage25PanelGameTests {
    private static final String[] NAMES = {"carriage25g_panel_bottom", "carriage25g_panel_upper"};
    private static Block block(String name) { return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("hexie", name)); }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void placementGeometryAndPersistence(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        for (String name : NAMES) {
            var panel = block(name);
            helper.assertTrue(panel instanceof CRH2PanelBlockView, "25G panel must share the CRH shell interfaces");
            var view = (CRH2PanelBlockView) panel;
            helper.assertTrue(HexieBridges.partBlock().panelExtension(panel.defaultBlockState()) == PanelExtension.SIDE,
                    "Panel must register for continuous side placement");
            helper.assertTrue(MovingInteractionBehaviour.REGISTRY.get(panel) != null, "Assembled-panel interactions must be installed");
            helper.assertTrue(HexieBridges.toolOps().carriagePartCatalog().palette("Carriage25G").stream().anyMatch(stack -> stack.is(panel.asItem())),
                    "Panel must appear in the 25G item palette");
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                clear(helper, pos);
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                player.setPos(Vec3.atCenterOf(pos.relative(facing.getOpposite(), 3)));
                player.setYRot(facing.toYRot());
                var stack = new ItemStack(panel, 2);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                stack.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack,
                        new BlockHitResult(Vec3.atLowerCornerOf(pos).add(.5, 0, .5), Direction.UP, pos.below(), false)));
                var placed = level.getBlockState(pos);
                helper.assertTrue(placed.is(panel) && placed.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing && stack.getCount() == 1,
                        "Normal placement must use the CRH orientation and consume one panel");
                helper.assertTrue(view.partCells(level, pos, placed).size() == 1, "One-block sheets must occupy one cell");
                for (DoorHingeSide hinge : DoorHingeSide.values()) {
                    var state = placed.setValue(BlockStateProperties.DOOR_HINGE, hinge);
                    var outline = state.getShape(level, pos, CollisionContext.empty());
                    var collision = state.getCollisionShape(level, pos, CollisionContext.empty());
                    helper.assertTrue(outline.bounds().equals(bounds(facing)) && collision.bounds().equals(bounds(facing)),
                            "Mirrored and rotated collision must match the authored two-pixel sheet");
                    helper.assertTrue(view.markingDepth(.5) == 1 / 16d, "Markings must sit on the exterior face");
                    for (Mirror mirror : Mirror.values())
                        helper.assertTrue(state.mirror(mirror).mirror(mirror) == state, "Double mirroring must restore the panel state");
                    helper.assertTrue(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), NbtUtils.writeBlockState(state)) == state,
                            "Panel orientation and handedness must survive saving");
                    var drops = Block.getDrops(state, level, pos, null);
                    helper.assertTrue(drops.size() == 1 && drops.getFirst().is(panel.asItem()) && drops.getFirst().getCount() == 1,
                            "Plain panels must drop one matching item");
                }
                var entity = level.getBlockEntity(pos);
                helper.assertTrue(entity instanceof VehicleMarkingsView && entity.getType().isValid(placed),
                        "The shared panel entity type must accept the new panel");
                var markings = (VehicleMarkingsView) entity;
                markings.update(new String[] {"25G", "A", "001"}, true);
                markings.setHarmony(0, 1);
                var restored = BlockEntity.loadStatic(pos, placed, entity.saveWithFullMetadata(level.registryAccess()), level.registryAccess());
                helper.assertTrue(restored instanceof VehicleMarkingsView restoredMarkings
                                && Arrays.equals(restoredMarkings.fields(), new String[] {"25G", "A", "001"})
                                && restoredMarkings.descriptionLeft() && restoredMarkings.harmony(0) == 1,
                        "Editable panel markings must survive entity save/load");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void continuousPlacement(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(pos.above(4)));
        for (String sourceName : NAMES) for (String heldName : NAMES) {
            var source = block(sourceName);
            var held = block(heldName);
            for (Direction facing : Direction.Plane.HORIZONTAL) for (DoorHingeSide hinge : DoorHingeSide.values()) {
                for (Direction direction : new Direction[] {facing.getClockWise(), facing.getCounterClockWise(), Direction.UP, Direction.DOWN}) {
                    clear(helper, pos);
                    var state = source.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
                            .setValue(BlockStateProperties.DOOR_HINGE, hinge);
                    level.setBlock(pos, state, Block.UPDATE_ALL);
                    var stack = new ItemStack(held, 2);
                    player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                    state.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, edge(pos, facing, direction));
                    var placed = level.getBlockState(pos.relative(direction));
                    helper.assertTrue(placed.is(held) && placed.getValue(BlockStateProperties.HORIZONTAL_FACING) == facing
                                    && placed.getValue(BlockStateProperties.DOOR_HINGE) == hinge,
                            "Upper/lower sheets must extend along the panel plane with matching orientation and handedness");
                    helper.assertTrue(stack.getCount() == 1 && level.getBlockState(pos) == state, "Extension must consume one item and preserve the source");
                }
            }
        }
        var source = block(NAMES[0]);
        var state = source.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        clear(helper, pos);
        level.setBlock(pos, state, Block.UPDATE_ALL);
        for (Direction direction : new Direction[] {Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN})
            level.setBlock(pos.relative(direction), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        var stack = new ItemStack(block(NAMES[1]), 2);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var result = state.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, edge(pos, Direction.NORTH, Direction.EAST));
        helper.assertTrue(result == ItemInteractionResult.FAIL && stack.getCount() == 2,
                "Blocked placement must preserve occupied cells and the held stack");
        helper.succeed();
    }

    @GameTest(template = "carriage25_floor_empty", batch = "carriage25")
    public static void mixedCrhPlacement(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(1, 1, 1));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(pos.above(4)));
        for (String name : NAMES) for (String reference : new String[] {"crh1a_panel_nowindow", "crh2a_panel_nowindow"}) {
            for (boolean newSource : new boolean[] {false, true}) {
                clear(helper, pos);
                var source = block(newSource ? name : reference);
                var held = block(newSource ? reference : name);
                var state = source.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                        .setValue(BlockStateProperties.DOOR_HINGE, DoorHingeSide.RIGHT);
                level.setBlock(pos, state, Block.UPDATE_ALL);
                var stack = new ItemStack(held, 2);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                state.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, edge(pos, Direction.NORTH, Direction.EAST));
                var placed = level.getBlockState(pos.east());
                helper.assertTrue(placed.is(held) && placed.getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.NORTH
                                && placed.getValue(BlockStateProperties.DOOR_HINGE) == DoorHingeSide.RIGHT && stack.getCount() == 1,
                        "25G sheets must share continuous placement with CRH1A/CRH2A panels");
            }
        }
        helper.succeed();
    }

    private static BlockHitResult edge(BlockPos pos, Direction facing, Direction direction) {
        return new BlockHitResult(Vec3.atLowerCornerOf(pos).add(.5 + direction.getStepX() * .49,
                .5 + direction.getStepY() * .49, .5 + direction.getStepZ() * .49), facing.getOpposite(), pos, false);
    }

    private static AABB bounds(Direction facing) {
        return switch (facing) {
            case EAST -> new AABB(15 / 16d, 0, 0, 17 / 16d, 1, 1);
            case SOUTH -> new AABB(0, 0, 15 / 16d, 1, 1, 17 / 16d);
            case WEST -> new AABB(-1 / 16d, 0, 0, 1 / 16d, 1, 1);
            default -> new AABB(0, 0, -1 / 16d, 1, 1, 1 / 16d);
        };
    }

    private static void clear(GameTestHelper helper, BlockPos pos) {
        for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
            helper.getLevel().setBlock(pos.offset(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
    }
}
