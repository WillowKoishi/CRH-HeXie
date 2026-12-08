package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.Crh2PartCellLayout;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.carbody.SideMirrorBlockBase;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.signage.CarriageMarkingMenu;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.PanelAttachmentHit;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayColumn;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PanelTextMenu;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingPartEntity;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;

/**
 * Thin MC 1.21.1 modular 16-cell ({@code part=0..15}) carbody blocks for CRH2A, CRH1A, and
 * Carriage25G panels, floors, carports, and skirts, delegating all per-cell geometry and
 * clipping to {@link Crh2PartCellLayout} and {@link PackCollisionShapes}.
 */
public final class Part16Blocks {
    private Part16Blocks() {}

    /**
     * Modular 16-cell vehicle part block matching original {@code CRH2PartBlock} 1:1.
     */
    public static class Part16Block extends HorizontalBlockBase {
        public static final IntegerProperty PART = IntegerProperty.create("part", 0, 15);

        private final Crh2PartCellLayout geometry;
        private final boolean floor;

        public Part16Block(BlockBehaviour.Properties properties, String model) {
            this(properties, model, "crh2a_floor".equals(model));
        }

        public Part16Block(BlockBehaviour.Properties properties, String model, boolean floor) {
            super(properties.dynamicShape());
            this.geometry = Crh2PartCellLayout.load(model);
            this.floor = floor;
            registerDefaultState(defaultBlockState().setValue(PART, 0));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(PART);
        }

        public final Crh2PartCellLayout geometry() {
            return geometry;
        }

        public final boolean isFloor() {
            return floor;
        }

        public boolean hasRemoteShape() {
            return geometry.isRemote();
        }

        public static boolean isRightHinge(BlockState state) {
            return state.hasProperty(BlockStateProperties.DOOR_HINGE)
                    && state.getValue(BlockStateProperties.DOOR_HINGE) == DoorHingeSide.RIGHT;
        }

        public int partCount() {
            return geometry.partCount();
        }

        public BlockPos offset(int index, BlockState state) {
            return geometry.offset(index, state.getValue(FACING), isRightHinge(state));
        }

        public BlockPos offset(int index, Direction facing) {
            return geometry.offset(index, facing, false);
        }

        public BlockPos root(BlockPos pos, BlockState state) {
            int index = state.getValue(PART);
            return index < partCount() ? pos.subtract(offset(index, state)) : pos;
        }

        @Override
        public boolean requiresLayoutMigration() {
            return true;
        }

        @Override
        public boolean usesCrh2StepTolerance() {
            return true;
        }

        @Override
        public AABB placementBounds(BlockState state) {
            return geometry.bounds(state.getValue(FACING), isRightHinge(state));
        }

        @Override
        public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return root(pos, state);
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
            Map<BlockPos, BlockState> cells = new LinkedHashMap<>();
            for (int i = 0; i < partCount(); i++) {
                cells.put(root.offset(offset(i, state)), state.setValue(PART, i));
            }
            return cells;
        }

        @Override
        public RenderShape getRenderShape(BlockState state) {
            return state.getValue(PART) == 0 ? RenderShape.MODEL : RenderShape.INVISIBLE;
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return geometry.piece(state.getValue(PART), state.getValue(FACING), isRightHinge(state));
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return floor && state.getValue(PART) == 0
                    ? PackCollisionShapes.FLOOR_COLLISION
                    : getShape(state, level, pos, context);
        }

        public boolean canFitSide(Level level, BlockPos pos, BlockState state) {
            return PartInstallation.available(level, partCells(level, pos, state), at -> false, at -> true);
        }

        public boolean fillSide(Level level, BlockPos root, BlockState state) {
            return PartInstallation.install(level, partCells(level, root, state), at -> false, at -> true);
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!moving && !state.is(next.getBlock())) {
                PartInstallation.removeOtherCells(
                        level, pos, partCells(level, root(pos, state), state.setValue(PART, 0)));
            }
            super.onRemove(state, level, pos, next, moving);
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            if (state.getValue(PART) == 0) return super.getDrops(state, builder);
            var origin = builder.getOptionalParameter(LootContextParams.ORIGIN);
            if (origin == null) return List.of();
            BlockPos at = root(BlockPos.containing(origin), state);
            BlockState owner = builder.getLevel().getBlockState(at);
            return owner.is(this) && owner.getValue(PART) == 0 ? super.getDrops(owner, builder) : List.of();
        }

        @Override
        public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
            if (!level.isClientSide && state.getValue(PART) != 0) {
                level.destroyBlock(root(pos, state), !player.isCreative(), player);
            }
            return super.playerWillDestroy(level, pos, state, player);
        }

        @Override
        public InteractionResult onWrenched(BlockState state, UseOnContext context) {
            Level level = context.getLevel();
            BlockPos rootPos = root(context.getClickedPos(), state);
            BlockState owner = level.getBlockState(rootPos);
            if (!owner.is(this) || owner.getValue(PART) != 0) return InteractionResult.PASS;
            BlockState rotated = getRotatedBlockState(owner, context.getClickedFace());
            if (rotated.equals(owner)) return InteractionResult.PASS;
            if (level.isClientSide) return InteractionResult.SUCCESS;
            if (!PartInstallation.replace(level, partCells(level, rootPos, owner), partCells(level, rootPos, rotated),
                    at -> false,
                    at -> context.getPlayer() == null
                            || context.getPlayer().mayUseItemAt(at, context.getClickedFace(), context.getItemInHand()))) {
                return InteractionResult.FAIL;
            }
            HexieWrenchable.playRotateSound(level, rootPos);
            return InteractionResult.SUCCESS;
        }

        @Override
        public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
            BlockPos rootPos = root(context.getClickedPos(), state);
            BlockState owner = context.getLevel().getBlockState(rootPos);
            if (!owner.is(this)) return InteractionResult.PASS;
            return super.onSneakWrenched(owner, new UseOnContext(
                    context.getLevel(), context.getPlayer(), context.getHand(), context.getItemInHand(),
                    new BlockHitResult(Vec3.atCenterOf(rootPos), context.getClickedFace(), rootPos, false)));
        }

        @Override
        protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
            super.onPlace(state, level, pos, previous, moving);
            if (!level.isClientSide && (state.getValue(PART) == 0 || hasRemoteShape()) && !moving) {
                level.scheduleTick(pos, this, 1);
            }
        }

        @Override
        protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (hasRemoteShape() && state.getValue(PART) != 0) {
                level.removeBlock(pos, false);
                return;
            }
            if (state.getValue(PART) == 0) {
                fillSide(level, pos, state);
            }
        }

        @Override
        protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
            if (!level.isClientSide && !moving && !PartInstallation.mutating()) {
                BlockPos rootPos = root(pos, state);
                if (level.hasChunkAt(rootPos) && level.getBlockState(rootPos).is(this)) {
                    level.scheduleTick(rootPos, this, 1);
                }
            }
        }
    }

    /**
     * Handed CRH2A exterior wall panel supporting markings, Harmony emblems, custom labels,
     * and electronic passenger displays (1:1 to original {@code CRH2PanelBlock}).
     */
    public static class Crh2PanelBlock extends Part16Block
            implements EntityBlock, VehicleMarkingSurface, PassengerDisplayPanel {
        public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;

        public Crh2PanelBlock(BlockBehaviour.Properties properties, String model) {
            super(properties, model);
            registerDefaultState(defaultBlockState()
                    .setValue(HINGE, DoorHingeSide.LEFT)
                    .setValue(PanelDisplayMount.PROPERTY, PanelDisplayMount.NONE)
                    .setValue(PanelDisplayColumn.PROPERTY, PanelDisplayColumn.ROOT));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(HINGE);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState base = super.getStateForPlacement(context);
            return base == null ? null : base.setValue(HINGE, SideMirrorBlockBase.getHinge(context));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return mirror == Mirror.NONE ? state : super.mirror(state, mirror).cycle(HINGE);
        }

        @Override
        public boolean isDisplayRoot(BlockState state) {
            return state.getValue(PART) == 0;
        }

        @Override
        public BlockPos markingRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return root(pos, state);
        }

        @Override
        public AABB markingBounds(BlockState state) {
            return placementBounds(state.setValue(FACING, Direction.NORTH));
        }

        @Override
        public AABB markingRenderBounds(BlockState state) {
            return placementBounds(state);
        }

        @Override
        public AABB displayPlacementBounds(BlockState state) {
            return placementBounds(state);
        }

        @Override
        public double markingDepth(double localY) {
            return 3.0 / 16.0 - Math.max(0.0, localY - 1.0) * 0.025;
        }

        public double markingDepth() {
            return 3.0 / 16.0;
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new VehicleMarkingPartEntity(pos, state);
        }

        public VehicleMarkingPartEntity markingEntity(Level level, BlockPos pos, BlockState state) {
            BlockPos owner = root(pos, state);
            BlockState ownerState = level.getBlockState(owner);
            if (!ownerState.is(this) || ownerState.getValue(PART) != 0) return null;
            if (!level.isClientSide && level.getBlockEntity(owner) == null) {
                level.setBlockEntity(new VehicleMarkingPartEntity(owner, ownerState));
            }
            return level.getBlockEntity(owner) instanceof VehicleMarkingPartEntity entity ? entity : null;
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (!(stack.getItem() instanceof ColoredBrushItem)) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (level != player.level() || !player.mayBuild() || player.isSpectator()) {
                return ItemInteractionResult.FAIL;
            }
            if (level.isClientSide) return ItemInteractionResult.SUCCESS;
            VehicleMarkingPartEntity entity = markingEntity(level, pos, state);
            if (entity == null) return ItemInteractionResult.FAIL;
            entity.selectMarkingSlot(markingSlot(state, entity.getBlockPos(), hit.getLocation()));
            if (player instanceof ServerPlayer server) {
                CarriageMarkingMenu.openStatic(server, entity);
            }
            return ItemInteractionResult.CONSUME;
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            if (level != player.level() || !player.mayBuild() || player.isSpectator()
                    || !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            VehicleMarkingPartEntity entity = markingEntity(level, pos, state);
            if (entity == null) return InteractionResult.PASS;
            PartStructures.Root resolved = PartStructures.resolve(level, pos, state);
            if (resolved == null || PanelAttachmentHit.displayRegion(level, resolved, hit)) {
                return InteractionResult.PASS;
            }
            PanelAttachmentHit.Target target = PanelAttachmentHit.resolve(level, pos, hit);
            if (player.isShiftKeyDown() && target.kind() == PanelAttachmentHit.Kind.PANEL_TEXT) {
                if (player instanceof ServerPlayer server) {
                    PanelTextMenu.open(server, entity, target.slot(), InteractionHand.MAIN_HAND);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            if (target.kind() == PanelAttachmentHit.Kind.PANEL_TEXT) {
                return InteractionResult.PASS;
            }
            if (target.kind() == PanelAttachmentHit.Kind.HARMONY) {
                if (!level.isClientSide) entity.toggleHarmony(target.slot());
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            int logoSlot = PanelAttachmentHit.lowerMarkingSlot(level, resolved, hit);
            if (logoSlot < 0) return InteractionResult.PASS;
            if (!entity.hasAnyMarkingText()) return InteractionResult.PASS;
            if (!level.isClientSide) {
                entity.selectMarkingSlot(logoSlot);
                entity.toggleDescription();
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    /**
     * CRH1A wide-window &amp; shell panel block (1:1 to original {@code CRH1PanelBlock}).
     */
    public static class Crh1PanelBlock extends Crh2PanelBlock {
        public Crh1PanelBlock(BlockBehaviour.Properties properties) {
            super(properties, "crh1a_panel_wide_window");
        }

        public Crh1PanelBlock(BlockBehaviour.Properties properties, String model) {
            super(properties, model);
        }

        @Override
        public double markingDepth(double y) {
            double height = Math.clamp(y * 16.0, 0.0, 32.0);
            if (height <= 7.9) return (0.6 + 2.0 * height / 7.9) / 16.0;
            if (height <= 16.0) return (2.6 - 0.1 * (height - 7.9) / 8.1) / 16.0;
            return (2.5 - 0.7 * (height - 16.0) / 16.0) / 16.0;
        }

        @Override
        public double markingDepth() {
            return markingDepth(1.0);
        }

        @Override
        public double harmonyMarkingOffsetY() {
            return 2.0 / 16.0;
        }
    }

    /**
     * CRH1A plain / small-window panel block (1:1 to original {@code CRH1PlainPanelBlock}).
     */
    public static final class Crh1PlainPanelBlock extends Crh1PanelBlock {
        public Crh1PlainPanelBlock(BlockBehaviour.Properties properties, String model) {
            super(properties, model);
        }
    }

    /**
     * CRH2A floor cell with half-height walking collision ({@code crh2a_floor}).
     */
    public static final class Crh2aFloorBlock extends Part16Block {
        public Crh2aFloorBlock(BlockBehaviour.Properties properties) {
            super(properties, "crh2a_floor", true);
        }
    }

    /**
     * CRH1A floor cell with independent left/right visual bogey skirts toggled by Harmony Wrench
     * on the corresponding lateral faces (1:1 to original {@code CRH1FloorBlock}).
     */
    public static final class Crh1FloorBlock extends Part16Block {
        public static final BooleanProperty BOGEY_SKIRT_LEFT = BooleanProperty.create("bogey_skirt");
        public static final BooleanProperty BOGEY_SKIRT_RIGHT = BooleanProperty.create("bogey_skirt_right");

        public Crh1FloorBlock(BlockBehaviour.Properties properties) {
            super(properties, "crh1a_floor", true);
            registerDefaultState(defaultBlockState()
                    .setValue(BOGEY_SKIRT_LEFT, false)
                    .setValue(BOGEY_SKIRT_RIGHT, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(BOGEY_SKIRT_LEFT, BOGEY_SKIRT_RIGHT);
        }

        public static BooleanProperty skirtProperty(BlockState state, Direction side) {
            Direction facing = state.getValue(FACING);
            if (side == facing.getCounterClockWise()) return BOGEY_SKIRT_LEFT;
            if (side == facing.getClockWise()) return BOGEY_SKIRT_RIGHT;
            return null;
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            BlockState mirrored = super.mirror(state, mirror);
            return mirror == Mirror.NONE ? mirrored : mirrored
                    .setValue(BOGEY_SKIRT_LEFT, state.getValue(BOGEY_SKIRT_RIGHT))
                    .setValue(BOGEY_SKIRT_RIGHT, state.getValue(BOGEY_SKIRT_LEFT));
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            BooleanProperty skirt = skirtProperty(state, hit.getDirection());
            if (!HexieWrenchable.isHarmonyWrench(stack) || player.isShiftKeyDown() || skirt == null) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (player.isSpectator() || !player.mayBuild() || player.level() != level) {
                return ItemInteractionResult.FAIL;
            }
            PartStructures.Root resolved = PartStructures.resolve(level, pos, state);
            if (resolved == null || resolved.structure() != this
                    || !PartInstallation.complete(level, resolved.pos(), resolved.state(), this)) {
                return ItemInteractionResult.FAIL;
            }
            boolean changed = PartInstallation.replace(level,
                    partCells(level, resolved.pos(), resolved.state()),
                    partCells(level, resolved.pos(), resolved.state().cycle(skirt)),
                    at -> false,
                    at -> level.mayInteract(player, at) && player.mayUseItemAt(at, hit.getDirection(), stack));
            return changed ? ItemInteractionResult.sidedSuccess(level.isClientSide) : ItemInteractionResult.FAIL;
        }
    }

    /**
     * CRH2A centre roof with 4 Harmony-Wrench-cycled appearances ({@code false/true/cable/flat})
     * synchronized across all occupied part cells (1:1 to original {@code VariantPartBlock}).
     */
    public static final class Crh2aAntennaCarportBlock extends Part16Block {
        public enum Appearance implements StringRepresentable {
            ANTENNA("false"),
            ANTENNA_2("true"),
            CABLE("cable"),
            FLAT("flat");

            private final String serializedName;

            Appearance(String serializedName) {
                this.serializedName = serializedName;
            }

            @Override
            public String getSerializedName() {
                return serializedName;
            }
        }

        public static final EnumProperty<Appearance> ALTERNATE = EnumProperty.create("alternate", Appearance.class);

        public Crh2aAntennaCarportBlock(BlockBehaviour.Properties properties) {
            this(properties, "crh2a_carport_mid_antenna");
        }

        public Crh2aAntennaCarportBlock(BlockBehaviour.Properties properties, String model) {
            super(properties, model);
            registerDefaultState(defaultBlockState().setValue(ALTERNATE, Appearance.ANTENNA));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(ALTERNATE);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (!HexieWrenchable.isHarmonyWrench(stack) || player.isShiftKeyDown()) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (player.isSpectator() || !player.mayBuild()) {
                return ItemInteractionResult.FAIL;
            }
            PartStructures.Root resolved = PartStructures.resolve(level, pos, state);
            if (resolved == null || resolved.structure() != this
                    || !PartInstallation.complete(level, resolved.pos(), resolved.state(), this)) {
                return ItemInteractionResult.FAIL;
            }
            Map<BlockPos, BlockState> before = partCells(level, resolved.pos(), resolved.state());
            Map<BlockPos, BlockState> after = partCells(level, resolved.pos(), resolved.state().cycle(ALTERNATE));
            boolean changed = PartInstallation.replace(level, before, after,
                    at -> false,
                    at -> level.mayInteract(player, at) && player.mayUseItemAt(at, hit.getDirection(), stack));
            return changed ? ItemInteractionResult.sidedSuccess(level.isClientSide) : ItemInteractionResult.FAIL;
        }
    }
}
