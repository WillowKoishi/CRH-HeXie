package willow.train.hexie.mc.neoforge1211.packs.blocks;

import com.mojang.serialization.MapCodec;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.TrainDoorBlock;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;

/**
 * Thin MC 1.21.1 SS7D and HXD3D locomotive structural and cab-door blocks, delegating all
 * directional collision/outline shapes to {@link PackCollisionShapes}.
 */
public final class LocomotiveBlocks {
    private LocomotiveBlocks() {}

    /**
     * Shared SS7D roof segment base using the authored north side as its outward direction
     * (1:1 to original {@code SS7DCarportBlock}).
     */
    public static class Ss7dCarportBlock extends HorizontalBlockBase {
        private final Map<Direction, VoxelShape> collisionShapes;

        public Ss7dCarportBlock(BlockBehaviour.Properties properties, boolean side) {
            super(properties);
            this.collisionShapes = side ? PackCollisionShapes.SS7D_CARPORT_SIDE : PackCollisionShapes.SS7D_CARPORT_MID;
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState base = super.getStateForPlacement(context);
            return base == null ? null : base.setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.get(collisionShapes, state.getValue(FACING));
        }
    }

    /**
     * SS7D side roof with Colored-Brush appearance toggle ({@code open}) and empty-hand mirroring
     * ({@code hinge}) (1:1 to original {@code SS7DSideCarportBlock}).
     */
    public static final class Ss7dSideCarportBlock extends Ss7dCarportBlock {
        public static final BooleanProperty ALTERNATE = BlockStateProperties.OPEN;
        public static final EnumProperty<DoorHingeSide> SIDE = BlockStateProperties.DOOR_HINGE;

        public Ss7dSideCarportBlock(BlockBehaviour.Properties properties) {
            super(properties, true);
            registerDefaultState(defaultBlockState()
                    .setValue(ALTERNATE, false)
                    .setValue(SIDE, DoorHingeSide.LEFT));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(ALTERNATE, SIDE);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            if (!(stack.getItem() instanceof ColoredBrushItem)) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (!allowed(level, pos, player, hit, stack)) return ItemInteractionResult.FAIL;
            if (level.isClientSide) return ItemInteractionResult.SUCCESS;
            if (!level.setBlock(pos, state.cycle(ALTERNATE), Block.UPDATE_ALL)) return ItemInteractionResult.FAIL;
            if (!player.isCreative()) {
                player.setItemInHand(hand, ColoredBrushItem.onEffectiveUse(stack));
            }
            return ItemInteractionResult.CONSUME;
        }

        @Override
        public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                Player player, BlockHitResult hit) {
            if (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            if (!allowed(level, pos, player, hit, ItemStack.EMPTY)) return InteractionResult.FAIL;
            if (!level.isClientSide && !level.setBlock(pos, state.cycle(SIDE), Block.UPDATE_ALL)) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        public static boolean allowed(Level level, BlockPos pos, Player player, BlockHitResult hit, ItemStack stack) {
            return player.level() == level && player.mayBuild() && !player.isSpectator()
                    && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
        }
    }

    /**
     * SS7D center roof with 5 Harmony-Wrench-cycled appearances ({@code plain}, {@code equipment_1},
     * {@code equipment_2}, {@code vent}, {@code cables}) and empty-hand mirroring
     * (1:1 to original {@code SS7DCenterCarportBlock}).
     */
    public static final class Ss7dCenterCarportBlock extends Ss7dCarportBlock {
        public enum Appearance implements StringRepresentable {
            PLAIN("plain"),
            EQUIPMENT_1("equipment_1"),
            EQUIPMENT_2("equipment_2"),
            VENT("vent"),
            CABLES("cables");

            private final String serializedName;

            Appearance(String serializedName) {
                this.serializedName = serializedName;
            }

            @Override
            public String getSerializedName() {
                return serializedName;
            }
        }

        public static final EnumProperty<Appearance> APPEARANCE =
                EnumProperty.create("appearance", Appearance.class);
        public static final EnumProperty<DoorHingeSide> SIDE = BlockStateProperties.DOOR_HINGE;
        private static final AABB CABLE_RENDER_BOUNDS = new AABB(-7.0, 0.0, -1.0, 8.0, 1.5, 2.0);

        public Ss7dCenterCarportBlock(BlockBehaviour.Properties properties) {
            super(properties, false);
            registerDefaultState(defaultBlockState()
                    .setValue(APPEARANCE, Appearance.PLAIN)
                    .setValue(SIDE, DoorHingeSide.LEFT));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(APPEARANCE, SIDE);
        }

        public BlockState cycleAppearance(BlockState state) {
            return state.cycle(APPEARANCE);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            if (!HexieWrenchable.isHarmonyWrench(stack) || player.isShiftKeyDown()) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, hit.getDirection(), stack)) {
                return ItemInteractionResult.FAIL;
            }
            if (!level.isClientSide && !level.setBlock(pos, state.cycle(APPEARANCE), Block.UPDATE_ALL)) {
                return ItemInteractionResult.FAIL;
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                Player player, BlockHitResult hit) {
            if (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, hit.getDirection(), ItemStack.EMPTY)) {
                return InteractionResult.FAIL;
            }
            if (!level.isClientSide && !level.setBlock(pos, state.cycle(SIDE), Block.UPDATE_ALL)) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        /** Old captured carriages predate one or both of these additive roof properties. */
        public static CompoundTag upgradeSnapshotProperties(CompoundTag properties) {
            if (properties.contains(APPEARANCE.getName()) && properties.contains(SIDE.getName())) return properties;
            CompoundTag upgraded = properties.copy();
            if (!upgraded.contains(APPEARANCE.getName())) {
                upgraded.putString(APPEARANCE.getName(), Appearance.PLAIN.getSerializedName());
            }
            if (!upgraded.contains(SIDE.getName())) {
                upgraded.putString(SIDE.getName(), DoorHingeSide.LEFT.getSerializedName());
            }
            return upgraded;
        }

        public AABB modelRenderBounds(BlockState state) {
            return PackCollisionShapes.rotateBox(CABLE_RENDER_BOUNDS, state.getValue(FACING));
        }
    }

    /**
     * Standalone one-block SS7D locomotive floor with 5 Harmony-Wrench-cycled equipment states
     * (1:1 to original {@code SS7DFloorBlock}).
     */
    public static final class Ss7dFloorBlock extends HorizontalDirectionalBlock implements HexieWrenchable {
        public static final MapCodec<Ss7dFloorBlock> CODEC = simpleCodec(Ss7dFloorBlock::new);
        /** 0 is the original plain floor; 1-4 are the four equipment orientations. */
        public static final IntegerProperty EQUIPMENT = IntegerProperty.create("equipment", 0, 4);
        private static final AABB RENDER_BOUNDS = new AABB(-1.0, -0.125, -1.0, 2.0, 1.0, 2.0);

        public Ss7dFloorBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(EQUIPMENT, 0));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, EQUIPMENT);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state, mirror.getRotation(state.getValue(FACING)));
        }

        public BlockState cycleEquipment(BlockState state) {
            return state.cycle(EQUIPMENT);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            if (HexieWrenchable.isHarmonyWrench(stack) && !player.isShiftKeyDown()) {
                if (player.isSpectator() || !player.mayBuild() || player.level() != level
                        || !level.mayInteract(player, pos) || !player.mayUseItemAt(pos, hit.getDirection(), stack)) {
                    return ItemInteractionResult.FAIL;
                }
                if (!level.isClientSide && !level.setBlock(pos, state.cycle(EQUIPMENT), Block.UPDATE_ALL)) {
                    return ItemInteractionResult.FAIL;
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            ItemInteractionResult placement = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            return placement != null ? placement : super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        /** Snapshots written before the equipment option represent an empty underbody. */
        public static CompoundTag upgradeSnapshotProperties(CompoundTag properties) {
            if (properties.contains(EQUIPMENT.getName())) return properties;
            CompoundTag upgraded = properties.copy();
            upgraded.putString(EQUIPMENT.getName(), "0");
            return upgraded;
        }

        public AABB modelRenderBounds(BlockState state) {
            return RENDER_BOUNDS;
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.SS7D_FLOOR_OUTLINE;
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.SS7D_FLOOR_COLLISION;
        }
    }

    /**
     * Two-block SS7D locomotive door with fixed frame and hinged leaf, atomically mirrored across
     * both halves by Harmony Wrench (1:1 to original {@code SS7DDoorBlock}).
     */
    public static final class Ss7dDoorBlock extends TrainDoorBlock {
        public Ss7dDoorBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            if (state == null) return null;
            Direction right = state.getValue(FACING).getClockWise();
            BlockPos pos = context.getClickedPos();
            Vec3 hit = context.getClickLocation();
            double side = (hit.x - pos.getX() - 0.5) * right.getStepX()
                    + (hit.z - pos.getZ() - 0.5) * right.getStepZ();
            return state.setValue(HINGE, side < 0 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            if (!HexieWrenchable.isHarmonyWrench(stack) || player.isShiftKeyDown()) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (player.isSpectator() || !player.mayBuild()) return ItemInteractionResult.FAIL;

            BlockPos lower = state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
            BlockPos upper = lower.above();
            BlockState bottom = level.getBlockState(lower);
            BlockState top = level.getBlockState(upper);
            if (!bottom.is(this) || !top.is(this)
                    || bottom.getValue(HALF) != DoubleBlockHalf.LOWER
                    || top.getValue(HALF) != DoubleBlockHalf.UPPER
                    || !bottom.setValue(HALF, DoubleBlockHalf.UPPER).equals(top)) {
                return ItemInteractionResult.FAIL;
            }

            Map<BlockPos, BlockState> previous = new LinkedHashMap<>();
            previous.put(lower, bottom);
            previous.put(upper, top);
            Map<BlockPos, BlockState> next = new LinkedHashMap<>();
            next.put(lower, bottom.cycle(HINGE));
            next.put(upper, top.cycle(HINGE));
            boolean changed = PartInstallation.replace(level, previous, next,
                    at -> false,
                    at -> level.mayInteract(player, at) && player.mayUseItemAt(at, hit.getDirection(), stack));
            return changed ? ItemInteractionResult.sidedSuccess(level.isClientSide) : ItemInteractionResult.FAIL;
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.ss7dDoorShape(
                    state.getValue(HINGE) == DoorHingeSide.RIGHT,
                    state.getValue(OPEN),
                    state.getValue(HALF) == DoubleBlockHalf.UPPER,
                    state.getValue(FACING));
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return state.getValue(OPEN) ? Shapes.empty() : getShape(state, world, pos, context);
        }
    }

    /**
     * Two-block HXD3D cab door delegating closed, open-outline, and open-collision shapes to
     * {@link PackCollisionShapes} (1:1 to original {@code HXD3DCabDoorBlock}).
     */
    public static final class Hxd3dCabDoorBlock extends TrainDoorBlock {
        public Hxd3dCabDoorBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            Direction facing = state.getValue(FACING);
            return state.getValue(OPEN)
                    ? PackCollisionShapes.get(PackCollisionShapes.HXD3D_CAB_DOOR_OPEN_OUTLINE, facing)
                    : PackCollisionShapes.get(PackCollisionShapes.HXD3D_CAB_DOOR_CLOSED, facing);
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            Direction facing = state.getValue(FACING);
            return state.getValue(OPEN)
                    ? PackCollisionShapes.get(PackCollisionShapes.HXD3D_CAB_DOOR_OPEN_COLLISION, facing)
                    : PackCollisionShapes.get(PackCollisionShapes.HXD3D_CAB_DOOR_CLOSED, facing);
        }
    }
}
