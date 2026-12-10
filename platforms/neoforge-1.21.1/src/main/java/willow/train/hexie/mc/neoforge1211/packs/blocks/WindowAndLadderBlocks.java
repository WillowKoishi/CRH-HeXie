package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.Map;
import java.util.function.Function;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.carbody.LegacyPartLayout;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;
import willow.train.hexie.mc.neoforge1211.signage.PanelConversion;

/**
 * Shared 25-series and CR200J window, boarding-ladder, isolation-door, 25Z multi-type mid panel,
 * and 25Z level-window block archetypes replacing the purged {@code PackBlockArchetypes} monolith.
 *
 * <p>All collision/outline shapes delegate to {@link PackCollisionShapes} (zero inline coordinates).
 * Boarding ladders extend {@link TrapDoorBlock} verbatim to original {@code Train25GLadderBlock}
 * and NEVER declare climbability (Turn 96-98 Override #4).
 */
public final class WindowAndLadderBlocks {
    private WindowAndLadderBlocks() {}

    /** Resolves exact {@code VehicleWindowBlock} shape from {@code PackCollisionShapes} JSON definitions. */
    public static VoxelShape vehicleWindowShape(BlockState state, int variantType) {
        String key = variantType == 0
                ? "window_single"
                : (state.getValue(TrapDoorBlock.HALF) == Half.TOP ? "window_double_right" : "window_double_left");
        return PackCollisionShapes.jsonShape(key, state.getValue(TrapDoorBlock.FACING));
    }

    /**
     * Shared {@code VehicleWindowBlock} base: {@link TrapDoorBlock} properties plus
     * {@link LegacyPartLayout#OCCUPIED}, reverse-facing placement, horizontal half-as-hinge mirror,
     * multi-cell {@link PartStructure} lifecycle, and atomic {@link HexieWrenchable} rotation.
     */
    public abstract static class VehicleWindowBase extends TrapDoorBlock implements PartStructure, HexieWrenchable {
        protected final int variantType;
        @Nullable
        private final Function<BlockState, VoxelShape> customShape;

        protected VehicleWindowBase(BlockBehaviour.Properties properties,
                                    int variantType,
                                    @Nullable Function<BlockState, VoxelShape> customShape) {
            super(BlockSetType.OAK, properties);
            this.variantType = variantType;
            this.customShape = customShape;
            this.registerDefaultState(this.stateDefinition.any()
                    .setValue(LegacyPartLayout.OCCUPIED, false)
                    .setValue(FACING, Direction.NORTH)
                    .setValue(OPEN, false)
                    .setValue(HALF, Half.BOTTOM)
                    .setValue(POWERED, false)
                    .setValue(WATERLOGGED, false));
        }

        public final int variantType() {
            return variantType;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(LegacyPartLayout.OCCUPIED);
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return customShape != null ? customShape.apply(state) : vehicleWindowShape(state, variantType);
        }

        @Nullable
        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState()
                    .setValue(FACING, context.getHorizontalDirection().getOpposite())
                    .setValue(HALF, PackBlockProperties.computeHorizontalHalf(context))
                    .setValue(OPEN, false)
                    .setValue(POWERED, false)
                    .setValue(WATERLOGGED, PackBlockProperties.isWaterloggedAt(context));
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return mirror == Mirror.NONE ? state : super.mirror(state, mirror).cycle(HALF);
        }

        @Override
        public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return pos;
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
            return LegacyPartLayout.cells(level, root, state);
        }

        @Override
        protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
            super.onPlace(state, level, pos, previous, moving);
            LegacyPartLayout.schedule(level, pos, state, moving);
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            LegacyPartLayout.removed(level, pos, state, next, moving);
            super.onRemove(state, level, pos, next, moving);
        }

        @Override
        public void onBlockStateChange(LevelReader world, BlockPos pos, BlockState oldState, BlockState nextState) {
            if (world instanceof Level level) {
                PartInstallation.stateChanged(level, pos, oldState, nextState);
            }
        }

        @Override
        protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                       Block block, BlockPos from, boolean moving) {
            super.neighborChanged(state, level, pos, block, from, moving);
            LegacyPartLayout.schedule(level, pos, state, moving);
        }

        @Override
        protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            LegacyPartLayout.upgrade(level, pos, state);
        }

        @Override
        public InteractionResult onWrenched(BlockState state, UseOnContext context) {
            BlockState next = getRotatedBlockState(state, context.getClickedFace());
            BlockPos pos = context.getClickedPos();
            Level level = context.getLevel();
            if (state.equals(next)) {
                return InteractionResult.PASS;
            }
            if (!PartInstallation.replace(level, partCells(level, pos, state), partCells(level, pos, next),
                    p -> false,
                    p -> context.getPlayer() == null
                            || context.getPlayer().mayUseItemAt(p, context.getClickedFace(), context.getItemInHand()))) {
                return InteractionResult.FAIL;
            }
            HexieWrenchable.playRotateSound(level, pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    /**
     * Openable 25-series / CR200J carriage window (verbatim {@code TrainOpenableWindowBlock}):
     * supports coplanar panel extension and wooden-door-sound open/close toggling.
     */
    public static class FacingHalfOpenBlock extends VehicleWindowBase {
        public FacingHalfOpenBlock(BlockBehaviour.Properties properties, int variantType) {
            super(properties, variantType, null);
        }

        public FacingHalfOpenBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            super(properties, 0, shape);
        }

        public boolean isOpen(BlockState state) {
            return state.getValue(OPEN);
        }

        private InteractionResult toggleWindow(BlockState state, Level level, BlockPos pos, Player player) {
            BlockState next = state.cycle(OPEN);
            level.setBlock(pos, next, 10);
            level.gameEvent(player, isOpen(next) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            level.playSound(player, pos,
                    next.getValue(OPEN) ? SoundEvents.WOODEN_DOOR_OPEN : SoundEvents.WOODEN_DOOR_CLOSE,
                    SoundSource.BLOCKS, 10.0F, 10.0F);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            return toggleWindow(state, level, pos, player);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.isEmpty() || HexieWrenchable.isHarmonyWrench(stack)) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (ext != null) {
                return ext;
            }
            return InteractionResults.toItemResult(toggleWindow(state, level, pos, player));
        }
    }

    /**
     * Unopenable sealed 25-series / CR200J carriage window (verbatim {@code TrainUnOpenableWindowBlock}):
     * retains {@link VehicleWindowBase} blockstates, reverse-facing coplanar extension, and multi-cell layout
     * without toggling open by hand.
     */
    public static class FacingHalfBlock extends VehicleWindowBase {
        public FacingHalfBlock(BlockBehaviour.Properties properties) {
            this(properties, 1);
        }

        public FacingHalfBlock(BlockBehaviour.Properties properties, int variantType) {
            super(properties, variantType, null);
        }

        public FacingHalfBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            super(properties, 1, shape);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            return InteractionResult.PASS;
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            return ext != null ? ext : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
    }

    /**
     * 25B/25G interior isolation door ({@code isolation_door_25bg}, registered block-only per Dir #8):
     * rotates 90 degrees CCW when opened with iron-door audio and preserves exact 2-block-tall outline &amp; occlusion.
     */
    public static class TrainIsolationDoorBlock extends TrapDoorBlock {
        public TrainIsolationDoorBlock(BlockBehaviour.Properties properties) {
            super(BlockSetType.OAK, properties);
            this.registerDefaultState(this.stateDefinition.any()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(OPEN, false)
                    .setValue(HALF, Half.BOTTOM)
                    .setValue(POWERED, false)
                    .setValue(WATERLOGGED, false));
        }

        private static VoxelShape resolveShape(BlockState state) {
            return PackCollisionShapes.get(
                    state.getValue(OPEN)
                            ? PackCollisionShapes.ISOLATION_DOOR_25BG_OPEN
                            : PackCollisionShapes.ISOLATION_DOOR_25BG,
                    state.getValue(FACING));
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return resolveShape(state);
        }

        @Override
        protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
            return resolveShape(state);
        }

        @Nullable
        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState()
                    .setValue(FACING, context.getHorizontalDirection())
                    .setValue(HALF, Half.BOTTOM)
                    .setValue(OPEN, false)
                    .setValue(POWERED, false)
                    .setValue(WATERLOGGED, PackBlockProperties.isWaterloggedAt(context));
        }

        @Override
        protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                         LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
            return state;
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        public boolean isOpen(BlockState state) {
            return state.getValue(OPEN);
        }

        private InteractionResult toggleDoor(BlockState state, Level level, BlockPos pos, Player player) {
            BlockState next = state.cycle(OPEN);
            level.setBlock(pos, next, 10);
            level.gameEvent(player, isOpen(next) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                       Block neighborBlock, BlockPos neighborPos, boolean movedByPiston) {
            if (level.isClientSide) return;
            boolean powered = level.hasNeighborSignal(pos);
            if (powered != state.getValue(POWERED)) {
                if (state.getValue(OPEN) != powered) {
                    state = state.setValue(OPEN, powered);
                    level.gameEvent(null, powered ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
                }
                level.setBlock(pos, state.setValue(POWERED, powered), 2);
            }
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            return toggleDoor(state, level, pos, player);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.isEmpty()) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            return InteractionResults.toItemResult(toggleDoor(state, level, pos, player));
        }
    }

    /**
     * 25-series &amp; CR200J passenger boarding staircase trapdoor (verbatim {@code Train25GLadderBlock}):
     * full-cube closed cover vs 19-box walkable open steps from {@link PackCollisionShapes}.
     * NEVER overrides {@code isLadder} and NEVER receives the {@code minecraft:climbable} tag (Override #4).
     */
    public static class Train25LadderBlock extends TrapDoorBlock implements HexieWrenchable {
        public Train25LadderBlock(BlockBehaviour.Properties properties) {
            super(BlockSetType.OAK, properties);
            this.registerDefaultState(this.stateDefinition.any()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(OPEN, false)
                    .setValue(HALF, Half.BOTTOM)
                    .setValue(POWERED, false)
                    .setValue(WATERLOGGED, false));
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.get(
                    state.getValue(OPEN)
                            ? PackCollisionShapes.LADDER_25_OPEN
                            : PackCollisionShapes.LADDER_25_CLOSED,
                    state.getValue(FACING));
        }

        @Nullable
        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState()
                    .setValue(FACING, context.getHorizontalDirection())
                    .setValue(HALF, PackBlockProperties.computeHorizontalHalf(context))
                    .setValue(OPEN, false)
                    .setValue(POWERED, false)
                    .setValue(WATERLOGGED, PackBlockProperties.isWaterloggedAt(context));
        }

        @Override
        protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                         LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
            return state;
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        public boolean isOpen(BlockState state) {
            return state.getValue(OPEN);
        }

        private InteractionResult toggleLadder(BlockState state, Level level, BlockPos pos, Player player) {
            BlockState next = state.cycle(OPEN);
            level.setBlock(pos, next, 10);
            level.gameEvent(player, isOpen(next) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            return toggleLadder(state, level, pos, player);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.isEmpty() || HexieWrenchable.isHarmonyWrench(stack)) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            return InteractionResults.toItemResult(toggleLadder(state, level, pos, player));
        }
    }

    /**
     * 25Z multi-type mid wall panel ({@code panel_25z_original_mid}, verbatim {@code MultiType25ZMidBlock}):
     * right-clicking with {@code colored_brush} cycles {@code type} across {@code 0 -> 1 -> 2 -> 0}
     * with happy-villager particles and level-up audio.
     */
    public static class MultiType25ZMidBlock extends ExtendableHorizontalBlock {
        public static final IntegerProperty TYPE = PackBlockProperties.TYPE_3;

        public MultiType25ZMidBlock(BlockBehaviour.Properties properties) {
            super(properties);
            this.registerDefaultState(this.defaultBlockState().setValue(TYPE, 0));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(TYPE);
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.get(PackCollisionShapes.PANEL_THIN, state.getValue(FACING));
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return super.getStateForPlacement(context).setValue(TYPE, 0);
        }

        public BlockState getStateForPlacement(BlockPlaceContext context, Direction direction, int type) {
            return super.getStateForPlacement(context).setValue(TYPE, type).setValue(FACING, direction);
        }

        private InteractionResult interact(BlockState state, Level level, BlockPos pos,
                                           Player player, InteractionHand hand, BlockHitResult hit) {
            if (player.getItemInHand(hand).is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) {
                if (level.isClientSide) {
                    RandomSource rand = level.random;
                    int count = 12 + rand.nextInt(4);
                    for (int i = 0; i < count; i++) {
                        level.addParticle(
                                ParticleTypes.HAPPY_VILLAGER,
                                pos.getX() + rand.nextDouble(),
                                pos.getY() + rand.nextDouble(),
                                pos.getZ() + rand.nextDouble(),
                                rand.nextDouble() * 0.1,
                                rand.nextDouble() * 0.1,
                                rand.nextDouble() * 0.1);
                    }
                    level.playSound(player, pos, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 8.0F, 1.0F);
                    return InteractionResult.SUCCESS;
                }
                level.setBlock(pos, state.cycle(TYPE), Block.UPDATE_CLIENTS);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return InteractionResult.FAIL;
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            return interact(state, level, pos, player, InteractionHand.MAIN_HAND, hit);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.isEmpty()) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (ext != null) {
                return ext;
            }
            return InteractionResults.toItemResult(interact(state, level, pos, player, hand, hit));
        }
    }

    /**
     * 25Z 3-wide level window ({@code original_color_window_25z_level}, verbatim {@code Window25ZLevel}):
     * Colored Brush toggles {@code type} ({@code 0 <-> 1}) via {@link PanelConversion#apply} (consuming brush
     * durability and replacing all occupied cells atomically); empty main hand toggles {@code open} ({@link #MIRROR})
     * with wooden-door audio.
     */
    public static class Window25ZLevelBlock extends ExtendableHorizontalBlock {
        public static final EnumProperty<DoorHingeSide> HINGE = PackBlockProperties.HINGE;
        public static final BooleanProperty MIRROR = PackBlockProperties.OPEN;
        public static final IntegerProperty TYPE = PackBlockProperties.TYPE_2;

        public Window25ZLevelBlock(BlockBehaviour.Properties properties) {
            super(properties);
            this.registerDefaultState(this.defaultBlockState()
                    .setValue(HINGE, DoorHingeSide.LEFT)
                    .setValue(TYPE, 0)
                    .setValue(MIRROR, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(HINGE, TYPE, MIRROR);
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return PackCollisionShapes.get(PackCollisionShapes.WINDOW_25Z_LEVEL, state.getValue(FACING));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return mirror == Mirror.NONE ? state : super.mirror(state, mirror).cycle(HINGE);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return super.getStateForPlacement(context)
                    .setValue(HINGE, PackBlockProperties.computeHinge(context))
                    .setValue(TYPE, 0)
                    .setValue(MIRROR, false);
        }

        public BlockState getStateForPlacement(BlockPlaceContext context, Direction direction,
                                               int type, DoorHingeSide hinge) {
            return super.getStateForPlacement(context)
                    .setValue(FACING, direction)
                    .setValue(HINGE, hinge)
                    .setValue(TYPE, type)
                    .setValue(MIRROR, false);
        }

        public boolean isMirrored(BlockState state) {
            return state.getValue(MIRROR);
        }

        private InteractionResult interact(BlockState state, Level level, BlockPos pos,
                                           Player player, InteractionHand hand, BlockHitResult hit) {
            if (player.getItemInHand(hand).is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) {
                BlockState target = defaultBlockState().setValue(TYPE, state.getValue(TYPE) == 1 ? 0 : 1);
                return PanelConversion.apply(level, pos, state, target, player, hand, hit, true);
            }
            if (player.getMainHandItem().isEmpty()) {
                BlockState next = state.cycle(MIRROR);
                level.setBlock(pos, next, 10);
                level.gameEvent(player, isMirrored(next) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
                level.playSound(player, pos,
                        next.getValue(MIRROR) ? SoundEvents.WOODEN_DOOR_OPEN : SoundEvents.WOODEN_DOOR_CLOSE,
                        SoundSource.BLOCKS, 10.0F, 10.0F);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return InteractionResult.PASS;
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            return interact(state, level, pos, player, InteractionHand.MAIN_HAND, hit);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.isEmpty()) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (ext != null) {
                return ext;
            }
            return InteractionResults.toItemResult(interact(state, level, pos, player, hand, hit));
        }
    }
}
