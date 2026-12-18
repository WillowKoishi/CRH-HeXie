package willow.train.hexie.mc.neoforge1211.packs.blocks;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.function.Function;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase.DisplayMountSupport;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;

/**
 * Shared facing, hinge-mirrored, passenger-display, glass-panel, and static-front block archetypes
 * replacing the purged {@code PackBlockArchetypes} monolith.
 *
 * <p>Every block shape is injected from {@code PackCollisionShapes} (backed 1:1 by {@code :core}
 * {@code PackShapeCatalog}) with zero inline coordinate arrays.
 */
public final class FacingAndHingeBlocks {
    private FacingAndHingeBlocks() {}

    /**
     * Horizontal extendable block with configurable outline and optional collision {@link VoxelShape}
     * (covers {@code CarPortBlockBGKZ}, {@code TopPanelSlabBlock}, {@code DF11GCarportBlock},
     * {@code DF11GCowcatcherBlock}, {@code BSP25TAirConditionBlock}, and {@code SS7DPanelBlock}).
     */
    public static class FacingBlock extends ExtendableHorizontalBlock {
        private final Function<BlockState, VoxelShape> outlineShape;
        @Nullable
        private final Function<BlockState, VoxelShape> collisionShape;

        public FacingBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            this(properties, shape, null);
        }

        public FacingBlock(BlockBehaviour.Properties properties,
                           Function<BlockState, VoxelShape> outlineShape,
                           @Nullable Function<BlockState, VoxelShape> collisionShape) {
            super(properties);
            this.outlineShape = outlineShape != null ? outlineShape : s -> Shapes.block();
            this.collisionShape = collisionShape;
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return outlineShape.apply(state);
        }

        @Override
        protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                               CollisionContext context) {
            return collisionShape != null ? collisionShape.apply(state) : getShape(state, level, pos, context);
        }
    }

    /**
     * Horizontal extendable block supporting mounted electronic passenger displays
     * (covers {@code DF11GPanel3Wide}, {@code HXD3DPanelBlocks}, and center roof panels).
     */
    public static class DisplayFacingBlock extends FacingBlock implements PassengerDisplayPanel {
        private final boolean passengerDisplays;

        public DisplayFacingBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            this(properties, shape, null, true);
        }

        public DisplayFacingBlock(BlockBehaviour.Properties properties,
                                  Function<BlockState, VoxelShape> outlineShape,
                                  @Nullable Function<BlockState, VoxelShape> collisionShape) {
            this(properties, outlineShape, collisionShape, true);
        }

        public DisplayFacingBlock(BlockBehaviour.Properties properties,
                                  Function<BlockState, VoxelShape> outlineShape,
                                  @Nullable Function<BlockState, VoxelShape> collisionShape,
                                  boolean passengerDisplays) {
            super(properties, outlineShape, collisionShape);
            this.passengerDisplays = passengerDisplays;
        }

        @Override
        public boolean supportsPassengerDisplay() {
            return passengerDisplays;
        }
    }

    /**
     * Horizontal glass panel with empty visual shape, full skylight propagation, and passenger display support
     * (verbatim {@code TrainGlassPanelBlock}).
     */
    public static class GlassFacingBlock extends DisplayFacingBlock {
        public GlassFacingBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            super(properties, shape);
        }

        public GlassFacingBlock(BlockBehaviour.Properties properties,
                                Function<BlockState, VoxelShape> outlineShape,
                                @Nullable Function<BlockState, VoxelShape> collisionShape) {
            super(properties, outlineShape, collisionShape);
        }

        @Override
        protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos,
                                            CollisionContext context) {
            return Shapes.empty();
        }

        @Override
        protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
            return 1.0F;
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return true;
        }
    }

    /**
     * Horizontal extendable block with left/right {@code hinge} side mirroring
     * (covers {@code SideMirrorBlockBase}, {@code DF11GMirrorCarportBlock}, {@code DF11GEndFaceBlock},
     * and non-display {@code PanelBlock25Side} skirt corners).
     */
    public static class FacingHingeBlock extends FacingBlock {
        public static final EnumProperty<DoorHingeSide> HINGE = PackBlockProperties.HINGE;

        public FacingHingeBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            this(properties, shape, null);
        }

        public FacingHingeBlock(BlockBehaviour.Properties properties,
                                Function<BlockState, VoxelShape> outlineShape,
                                @Nullable Function<BlockState, VoxelShape> collisionShape) {
            super(properties, outlineShape, collisionShape);
            this.registerDefaultState(this.defaultBlockState().setValue(HINGE, DoorHingeSide.LEFT));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(HINGE);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return super.getStateForPlacement(context)
                    .setValue(HINGE, PackBlockProperties.computeHinge(context));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            if (mirror == Mirror.NONE) {
                return state;
            }
            BlockState cycled = rotate(state, mirror.getRotation(state.getValue(FACING))).cycle(HINGE);
            return (this instanceof DisplayMountSupport support) ? support.mirrorDisplay(cycled, mirror) : cycled;
        }
    }

    /**
     * Hinge-mirrored extendable block supporting electronic passenger displays and Z8 bottom/mid panel conversions
     * (covers {@code OrdinaryTrainPanelBlock}, {@code PanelBlock25Side}, {@code TrainSealedWindowBlock},
     * and {@code CR200jPanelBlocks}).
     */
    public static class DisplayFacingHingeBlock extends FacingHingeBlock implements PassengerDisplayPanel {
        private final boolean passengerDisplays;

        public DisplayFacingHingeBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            this(properties, shape, null, true);
        }

        public DisplayFacingHingeBlock(BlockBehaviour.Properties properties,
                                       Function<BlockState, VoxelShape> outlineShape,
                                       @Nullable Function<BlockState, VoxelShape> collisionShape) {
            this(properties, outlineShape, collisionShape, true);
        }

        public DisplayFacingHingeBlock(BlockBehaviour.Properties properties,
                                       Function<BlockState, VoxelShape> outlineShape,
                                       @Nullable Function<BlockState, VoxelShape> collisionShape,
                                       boolean passengerDisplays) {
            super(properties, outlineShape, collisionShape);
            this.passengerDisplays = passengerDisplays;
        }

        @Override
        public boolean supportsPassengerDisplay() {
            return passengerDisplays;
        }
    }

    /**
     * Hinge-mirrored glass upper panel with empty visual shape, full skylight propagation, passenger displays,
     * and Z8 upper-panel sticker conversion (verbatim {@code OrdinaryTrainUpperPanelBlock}).
     */
    public static class GlassFacingHingeBlock extends DisplayFacingHingeBlock {
        public GlassFacingHingeBlock(BlockBehaviour.Properties properties, Function<BlockState, VoxelShape> shape) {
            super(properties, shape);
        }

        public GlassFacingHingeBlock(BlockBehaviour.Properties properties,
                                     Function<BlockState, VoxelShape> outlineShape,
                                     @Nullable Function<BlockState, VoxelShape> collisionShape) {
            super(properties, outlineShape, collisionShape);
        }

        @Override
        protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos,
                                            CollisionContext context) {
            return Shapes.empty();
        }

        @Override
        protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
            return 1.0F;
        }

        @Override
        protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
            return true;
        }
    }

    /**
     * Static locomotive front module facing opposite to the placer with no {@code occupied} layout property
     * (verbatim {@code DF11GFrontBlock} used by {@code df11g_front2}, {@code hxd3d_front}, and {@code qj_pot_carcass}).
     */
    public static class StaticFrontBlock extends HorizontalDirectionalBlock {
        public static final MapCodec<StaticFrontBlock> CODEC = simpleCodec(StaticFrontBlock::new);

        public StaticFrontBlock(BlockBehaviour.Properties properties) {
            super(properties);
            this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override
        protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return List.of(this.asItem().getDefaultInstance());
        }
    }
}
