package willow.train.hexie.mc.neoforge1211.packs.blocks;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.SignTypography;

/**
 * Thin MC 1.21.1 Carriage25G DC600V structural, door, boarding-step, and FreePlace AC blocks,
 * delegating all collision shapes and geometry bounds to {@link PackCollisionShapes} and
 * {@link PackShapeCatalog}.
 */
public final class Carriage25GBlocks {
    private Carriage25GBlocks() {}

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }

    private static AABB toMcAabb(willow.train.hexie.base.spatial.model.AABB box) {
        return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    /**
     * 25G sheet panel sharing CRH shell placement, handedness, markings, and electronic displays
     * (1:1 to original {@code Carriage25GPanelBlock}).
     */
    public static final class Carriage25GPanelBlock extends Part16Blocks.Crh2PanelBlock {
        public Carriage25GPanelBlock(BlockBehaviour.Properties properties, String model) {
            super(properties, model);
        }

        @Override
        public double markingDepth(double y) {
            return 1.0 / 16.0;
        }

        @Override
        public double markingDepth() {
            return 1.0 / 16.0;
        }

        @Override
        public PanelMarkingStyle defaultMarkingStyle() {
            return PanelMarkingStyle.SERIES_25;
        }

        @Override
        public int defaultMarkingColor() {
            return SignTypography.RED;
        }
    }

    /**
     * 320-state 25G floor cell with independent left/right beams and 5 rotatable underbody
     * equipment variants (1:1 to original {@code Carriage25GFloorBlock}).
     */
    public static final class Carriage25GFloorBlock extends HorizontalDirectionalBlock implements HexieWrenchable {
        public static final MapCodec<Carriage25GFloorBlock> CODEC = simpleCodec(Carriage25GFloorBlock::new);
        public static final BooleanProperty SIDE_BEAM_LEFT = BooleanProperty.create("side_beam_left");
        public static final BooleanProperty SIDE_BEAM_RIGHT = BooleanProperty.create("side_beam_right");
        /** Empty, vacuum toilet, brake module, battery, DC600V inverter. */
        public static final IntegerProperty EQUIPMENT = IntegerProperty.create("equipment", 0, 4);
        public static final IntegerProperty EQUIPMENT_ROTATION = IntegerProperty.create("equipment_rotation", 0, 3);
        private static final AABB RENDER_BOUNDS = new AABB(-1.5, -0.125, -1.5, 2.5, 1.0, 2.5);

        public Carriage25GFloorBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(SIDE_BEAM_LEFT, false)
                    .setValue(SIDE_BEAM_RIGHT, false)
                    .setValue(EQUIPMENT, 0)
                    .setValue(EQUIPMENT_ROTATION, 0));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, SIDE_BEAM_LEFT, SIDE_BEAM_RIGHT, EQUIPMENT, EQUIPMENT_ROTATION);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            if (mirror == Mirror.NONE) return state;
            return state.setValue(FACING, mirror.mirror(state.getValue(FACING)))
                    .setValue(EQUIPMENT_ROTATION, Math.floorMod(2 - state.getValue(EQUIPMENT_ROTATION), 4));
        }

        public BlockState wrenchState(BlockState state, Direction face) {
            Direction facing = state.getValue(FACING);
            if (face == facing) return state.cycle(SIDE_BEAM_LEFT);
            if (face == facing.getOpposite()) return state.cycle(SIDE_BEAM_RIGHT);
            if (face.getAxis() == Direction.Axis.Y) return state.cycle(EQUIPMENT);
            return null;
        }

        public BlockState rotateEquipment(BlockState state) {
            return state.getValue(EQUIPMENT) == 0 ? state : state.cycle(EQUIPMENT_ROTATION);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            ItemStack wrench = stack;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
            if (HexieWrenchable.isHarmonyWrench(wrench) && !player.isShiftKeyDown()) {
                BlockState next = wrenchState(state, hit.getDirection());
                if (next != null) {
                    if (!canEdit(player, level, pos, hit, wrench)) return ItemInteractionResult.FAIL;
                    if (!level.isClientSide && !level.setBlock(pos, next, Block.UPDATE_ALL)) {
                        return ItemInteractionResult.FAIL;
                    }
                    return ItemInteractionResult.sidedSuccess(level.isClientSide);
                }
            }
            ItemInteractionResult placement = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            return placement != null ? placement : super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            if (!player.getMainHandItem().isEmpty()
                    || HexieWrenchable.isHarmonyWrench(player.getOffhandItem())) {
                return InteractionResult.PASS;
            }
            BlockState next = rotateEquipment(state);
            if (next == state) return InteractionResult.PASS;
            if (!canEdit(player, level, pos, hit, ItemStack.EMPTY)) return InteractionResult.FAIL;
            if (!level.isClientSide && !level.setBlock(pos, next, Block.UPDATE_ALL)) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.FLOOR_25G_OUTLINE;
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.FLOOR_COLLISION;
        }

        public AABB modelRenderBounds(BlockState state) {
            return RENDER_BOUNDS;
        }
    }

    /**
     * 25G roof segment whose permanent skeleton remains when the outer shell is opened by
     * Harmony Wrench, deriving {@link #modelRenderBounds} strictly from the {@code "full"} shape union
     * (1:1 to original {@code Carriage25GCarportBlock}).
     */
    public static final class Carriage25GCarportBlock extends HorizontalBlockBase {
        public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
        public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;

        private final Map<Direction, VoxelShape> fullShapes;
        private final Map<Direction, VoxelShape> skeletonShapes;
        private final AABB renderBounds;

        public Carriage25GCarportBlock(BlockBehaviour.Properties properties, String model) {
            super(properties);
            registerDefaultState(defaultBlockState()
                    .setValue(OPEN, false)
                    .setValue(HINGE, DoorHingeSide.LEFT));
            this.fullShapes = PackCollisionShapes.loadCarriage25Boxes(model, "full");
            this.skeletonShapes = PackCollisionShapes.loadCarriage25Boxes(model, "skeleton");
            VoxelShape fullNorth = PackCollisionShapes.get(this.fullShapes, Direction.NORTH);
            this.renderBounds = fullNorth.isEmpty() ? new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0) : fullNorth.bounds();
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(OPEN, HINGE);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        public BlockState toggleRoof(BlockState state) {
            return state.cycle(OPEN);
        }

        public BlockState mirrorRoof(BlockState state) {
            return state.cycle(HINGE);
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return mirror == Mirror.NONE ? state : super.mirror(state, mirror).cycle(HINGE);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            ItemStack wrench = stack;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
            if (HexieWrenchable.isHarmonyWrench(wrench) && !player.isShiftKeyDown()) {
                if (!canEdit(player, level, pos, hit, wrench)) return ItemInteractionResult.FAIL;
                if (!level.isClientSide && !level.setBlock(pos, toggleRoof(state), Block.UPDATE_ALL)) {
                    return ItemInteractionResult.FAIL;
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        @Override
        public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                Player player, BlockHitResult hit) {
            if (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            if (!canEdit(player, level, pos, hit, ItemStack.EMPTY)) return InteractionResult.FAIL;
            if (!level.isClientSide && !level.setBlock(pos, mirrorRoof(state), Block.UPDATE_ALL)) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.get(state.getValue(OPEN) ? skeletonShapes : fullShapes, state.getValue(FACING));
        }

        public AABB modelRenderBounds(BlockState state) {
            return PackCollisionShapes.rotateBox(renderBounds, state.getValue(FACING));
        }
    }

    /**
     * Two-block 25G inward-swinging folding door (1:1 to original {@code Carriage25GFoldingDoorBlock}).
     */
    public static final class Carriage25GFoldingDoorBlock extends DoorBlock implements HexieWrenchable {
        public static final MapCodec<Carriage25GFoldingDoorBlock> CODEC = simpleCodec(Carriage25GFoldingDoorBlock::new);

        public Carriage25GFoldingDoorBlock(BlockBehaviour.Properties properties) {
            super(BlockSetType.OAK, properties);
        }

        @Override
        public MapCodec<? extends DoorBlock> codec() {
            return CODEC;
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            if (state == null) return null;
            Direction face = context.getClickedFace();
            Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
            Direction right = facing.getClockWise();
            BlockPos pos = context.getClickedPos();
            Vec3 hit = context.getClickLocation();
            double side = (hit.x - pos.getX() - 0.5) * right.getStepX()
                    + (hit.z - pos.getZ() - 0.5) * right.getStepZ();
            return state.setValue(FACING, facing)
                    .setValue(HINGE, side > 0 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
        }

        @Override
        public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
            return true;
        }

        public BlockState toggleDoor(BlockState state) {
            return state.cycle(OPEN);
        }

        public BlockState mirrorDoor(BlockState state) {
            return state.cycle(HINGE);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            ItemStack wrench = stack;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
            if (HexieWrenchable.isHarmonyWrench(wrench) && !player.isShiftKeyDown()) {
                BlockPos lowerPos = state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
                BlockPos upperPos = lowerPos.above();
                BlockState lower = level.getBlockState(lowerPos);
                BlockState upper = level.getBlockState(upperPos);
                if (!lower.is(this) || !upper.is(this) || !canEdit(player, level, pos, hit, wrench)) {
                    return ItemInteractionResult.FAIL;
                }
                if (!level.isClientSide) {
                    DoorHingeSide side = lower.getValue(HINGE) == DoorHingeSide.LEFT
                            ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT;
                    level.setBlock(lowerPos, lower.setValue(HINGE, side), Block.UPDATE_ALL);
                    level.setBlock(upperPos, level.getBlockState(upperPos).setValue(HINGE, side), Block.UPDATE_ALL);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        @Override
        public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                Player player, BlockHitResult hit) {
            if (HexieWrenchable.isHarmonyWrench(player.getMainHandItem())
                    || HexieWrenchable.isHarmonyWrench(player.getOffhandItem())) {
                return InteractionResult.PASS;
            }
            if (!canEdit(player, level, pos, hit, player.getMainHandItem())) return InteractionResult.FAIL;
            BlockState next = state.cycle(OPEN);
            level.setBlock(pos, next, 10);
            level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public void setOpen(@org.jetbrains.annotations.Nullable net.minecraft.world.entity.Entity entity, Level level, BlockState state, BlockPos pos, boolean open) {
            if (state.is(this) && state.getValue(OPEN) != open) {
                level.setBlock(pos, state.setValue(OPEN, open), 10);
                level.gameEvent(entity, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            }
        }

        @Override
        protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                       BlockPos neighborPos, boolean movedByPiston) {
            boolean powered = level.hasNeighborSignal(pos)
                    || level.hasNeighborSignal(pos.relative(state.getValue(HALF) == DoubleBlockHalf.LOWER
                            ? Direction.UP : Direction.DOWN));
            if (!this.defaultBlockState().is(neighborBlock) && powered != state.getValue(POWERED)) {
                if (powered != state.getValue(OPEN)) {
                    level.gameEvent(null, powered ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
                }
                level.setBlock(pos, state.setValue(POWERED, powered).setValue(OPEN, powered), 2);
            }
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.get(PackCollisionShapes.CARRIAGE25G_FOLDING_DOOR_PLATE, state.getValue(FACING));
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return state.getValue(OPEN)
                    ? Shapes.empty()
                    : PackCollisionShapes.get(PackCollisionShapes.CARRIAGE25G_FOLDING_DOOR_PLATE, state.getValue(FACING));
        }

        public AABB modelRenderBounds(BlockState state) {
            AABB north = new AABB(-0.1, 0.0, -0.1, 1.1, 2.02, state.getValue(OPEN) ? 0.94 : 0.13);
            if (state.getValue(HALF) == DoubleBlockHalf.UPPER) north = north.move(0.0, -1.0, 0.0);
            return PackCollisionShapes.rotateBox(north, state.getValue(FACING));
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return state.getValue(HALF) == DoubleBlockHalf.UPPER ? List.of() : super.getDrops(state, builder);
        }
    }

    /**
     * 25G folding-door boarding steps: a full cube when closed and walkable stair treads when open
     * (1:1 to original {@code Carriage25GFoldingDoorLadderBlock}; strictly NOT climbable).
     */
    public static final class Carriage25GFoldingDoorLadderBlock extends HorizontalDirectionalBlock
            implements HexieWrenchable {
        public static final MapCodec<Carriage25GFoldingDoorLadderBlock> CODEC =
                simpleCodec(Carriage25GFoldingDoorLadderBlock::new);
        public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
        public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;

        private static final Map<Direction, VoxelShape>[] LADDER_SHAPES =
                PackCollisionShapes.loadCarriage25LadderOutlines();
        private static final AABB RENDER_BOUNDS =
                toMcAabb(PackShapeCatalog.carriage25Bounds("carriage25g_foldingdoor_ladder"));

        public Carriage25GFoldingDoorLadderBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(OPEN, false)
                    .setValue(HINGE, DoorHingeSide.LEFT));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, OPEN, HINGE);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            Direction facing = context.getHorizontalDirection().getOpposite();
            Direction sideAxis = facing.getClockWise();
            BlockPos pos = context.getClickedPos();
            Vec3 hit = context.getClickLocation();
            double side = (hit.x - pos.getX() - 0.5) * sideAxis.getStepX()
                    + (hit.z - pos.getZ() - 0.5) * sideAxis.getStepZ();
            return defaultBlockState()
                    .setValue(FACING, facing)
                    .setValue(HINGE, side > 0 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return mirror == Mirror.NONE
                    ? state
                    : state.setValue(FACING, mirror.mirror(state.getValue(FACING))).cycle(HINGE);
        }

        public BlockState toggleCover(BlockState state) {
            return state.cycle(OPEN);
        }

        public BlockState mirrorLadder(BlockState state) {
            return state.cycle(HINGE);
        }

        @Override
        public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
            ItemStack wrench = stack;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) wrench = player.getOffhandItem();
            if (HexieWrenchable.isHarmonyWrench(wrench) && !player.isShiftKeyDown()) {
                if (!canEdit(player, level, pos, hit, wrench)) return ItemInteractionResult.FAIL;
                if (!level.isClientSide && !level.setBlock(pos, mirrorLadder(state), Block.UPDATE_ALL)) {
                    return ItemInteractionResult.FAIL;
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        @Override
        public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                Player player, BlockHitResult hit) {
            if (player.isShiftKeyDown()
                    || HexieWrenchable.isHarmonyWrench(player.getMainHandItem())
                    || HexieWrenchable.isHarmonyWrench(player.getOffhandItem())) {
                return InteractionResult.PASS;
            }
            if (!canEdit(player, level, pos, hit, player.getMainHandItem())) return InteractionResult.FAIL;
            BlockState next = toggleCover(state);
            if (!level.isClientSide) {
                if (!level.setBlock(pos, next, Block.UPDATE_ALL)) return InteractionResult.FAIL;
                level.playSound(null, pos,
                        next.getValue(OPEN) ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                        SoundSource.BLOCKS, 1.0f, 1.0f);
                level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            if (!state.getValue(OPEN)) return Shapes.block();
            int variant = state.getValue(HINGE) == DoorHingeSide.RIGHT ? 2 : 1;
            return PackCollisionShapes.get(LADDER_SHAPES[variant], state.getValue(FACING));
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return state.getValue(OPEN)
                    ? PackCollisionShapes.get(LADDER_SHAPES[0], state.getValue(FACING))
                    : Shapes.block();
        }

        public AABB modelRenderBounds(BlockState state) {
            return PackCollisionShapes.rotateBox(RENDER_BOUNDS, state.getValue(FACING));
        }
    }

    /**
     * Fixed-model FreePlace roof air-conditioner unit ({@code carriage25g_ac_kld29},
     * {@code carriage25g_ac_kld40}) with a centered {@code 0.5 x 0.5} placement reference probe
     * and full posed selection/collision geometry (1:1 to original {@code Carriage25AirConditionerBlock}).
     */
    public static final class Carriage25AirConditionerBlock extends FreePlaceBlock {
        private final willow.train.hexie.base.spatial.model.AABB coreModelBounds;
        private final AABB modelBounds;

        public Carriage25AirConditionerBlock(BlockBehaviour.Properties properties, String model) {
            super(properties, fullModelId(model));
            this.coreModelBounds = PackShapeCatalog.carriage25Bounds(modelPath(model));
            this.modelBounds = toMcAabb(this.coreModelBounds);
        }

        public Carriage25AirConditionerBlock(BlockBehaviour.Properties properties, FreePlaceModel model) {
            this(properties, model.id());
        }

        private static String fullModelId(String model) {
            if (model == null || model.isBlank()) return FreePlaceModel.ID_AC_KLD29;
            return model.contains(":") ? model : "hexie:" + model;
        }

        private static String modelPath(String model) {
            String id = fullModelId(model);
            return id.startsWith("hexie:") ? id.substring("hexie:".length()) : id;
        }

        public AABB modelBounds() {
            return modelBounds;
        }

        public willow.train.hexie.base.spatial.model.AABB coreModelBounds() {
            return coreModelBounds;
        }

        @Override
        protected MapCodec<? extends BaseEntityBlock> codec() {
            String path = modelPath(defaultModelId());
            return simpleCodec(props -> new Carriage25AirConditionerBlock(props, path));
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return posedShape(level, pos);
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return posedShape(level, pos);
        }

        private VoxelShape posedShape(BlockGetter level, BlockPos pos) {
            FreePlaceConfig cfg = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                    ? be.config()
                    : normalizeConfig(null);
            return Shapes.create(toMcAabb(cfg.transformedBounds(coreModelBounds)));
        }

        @Override
        public willow.train.hexie.base.spatial.model.AABB placementBounds(FreePlaceConfig config) {
            FreePlaceConfig safe = normalizeConfig(config);
            willow.train.hexie.base.spatial.model.AABB rotated = safe.transformedBounds(coreModelBounds);
            double cx = (rotated.minX() + rotated.maxX()) * 0.5;
            double cz = (rotated.minZ() + rotated.maxZ()) * 0.5;
            return new willow.train.hexie.base.spatial.model.AABB(
                    cx - 0.25, rotated.minY(), cz - 0.25,
                    cx + 0.25, rotated.maxY(), cz + 0.25);
        }
    }
}
