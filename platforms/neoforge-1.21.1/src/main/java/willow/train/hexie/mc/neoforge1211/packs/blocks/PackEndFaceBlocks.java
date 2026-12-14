package willow.train.hexie.mc.neoforge1211.packs.blocks;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsItem;
import willow.train.hexie.mc.neoforge1211.packs.PackUiNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.running.AdapterMountableCoupler;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.RescueCouplerItem;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlockEntity;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.packs.crh2a.Crh2aPack;

/**
 * Thin MC 1.21.1 rolling-stock end-face blocks ({@link Crh1aEndFaceBlock}, {@link Crh2aEndFaceBlock},
 * and {@link Carriage25GEndFaceBlock}):
 * <ul>
 *   <li>All 3 share {@link UniversalCouplerBlockEntity} ({@code hexie:coupler}), implement
 *       {@link StaticPlayerShellBlock} ({@code P1-21}), and implement {@link AdapterMountableCoupler}
 *       with exact Batch 4 Dir #4/#5 canonical models and adapter flags;</li>
 *   <li>All static collision shells, render/control bounds, and 25G door/coupler/wall ray-picking
 *       delegate strictly to {@link PackHeadCollisionGeometry} and {@link PackHeadGeometryCatalog}.</li>
 * </ul>
 */
public final class PackEndFaceBlocks {
    private PackEndFaceBlocks() {}

    /**
     * Shared coupler-backed end-face base matching original {@code AbstractCouplerBlock} behavior
     * for {@link Crh1aEndFaceBlock}, {@link Crh2aEndFaceBlock}, and {@link Carriage25GEndFaceBlock}.
     */
    public abstract static class EndFaceCouplerBlockBase extends HorizontalDirectionalBlock
            implements EntityBlock, AdapterMountableCoupler, StaticPlayerShellBlock {
        public static final BooleanProperty ASSEMBLED = UniversalCouplerBlock.ASSEMBLED;

        @Override
        public boolean acceptsCouplerHit(BlockPos pos) {
            var picked = NeoForgeRayPickBridge.currentPick(pos);
            return picked != null && picked.part().isCouplerTarget();
        }

        protected EndFaceCouplerBlockBase(BlockBehaviour.Properties properties) {
            super(properties.dynamicShape());
            registerDefaultState(stateDefinition.any()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(ASSEMBLED, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, ASSEMBLED);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            Direction face = context.getClickedFace();
            Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection();
            return defaultBlockState().setValue(FACING, facing);
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.rotate(mirror.getRotation(state.getValue(FACING)));
        }

        public Direction facing(BlockState state) {
            return state.getValue(FACING);
        }

        public boolean assembled(BlockState state) {
            return state.getValue(ASSEMBLED);
        }

        public BlockState carriageRenderState(BlockState state, boolean shiftedBase) {
            return state.setValue(ASSEMBLED, true);
        }

        @Override
        protected RenderShape getRenderShape(BlockState state) {
            return RenderShape.MODEL;
        }

        public abstract VoxelShape couplerShape(BlockState state);

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return couplerShape(state);
        }

        @Override
        protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                               CollisionContext context) {
            return couplerShape(state);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            UniversalCouplerBlockEntity be = UniversalCouplerBlockEntity.create(pos, state);
            be.setCouplerModelId(defaultCouplerModelId());
            return be;
        }

        @Override
        protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                       BlockPos neighborPos, boolean movedByPiston) {
            super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity coupler) {
                coupler.onNeighborSignalChanged();
            }
        }

        @Override
        public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
                Level level, BlockState state, BlockEntityType<T> type) {
            if (type != NeoForgeRunningRegistries.UNIVERSAL_COUPLER_BE.get()
                    || (level != null && level.isClientSide)
                    || !UniversalCouplerBlockEntity.hasPhysicalCouplers()) {
                return null;
            }
            return (world, pos, blockState, entity) -> {
                if (entity instanceof UniversalCouplerBlockEntity coupler) {
                    coupler.tickCoverAnimation();
                }
            };
        }

        @Override
        protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
            List<ItemStack> drops = new ArrayList<>(super.getDrops(state, params));
            AdapterMountableCoupler.appendAdapterDrops(params, drops);
            return drops;
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.getItem() instanceof ITrainsItem) {
                return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
            }
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            if (!acceptsCouplerHit(pos)) return InteractionResult.PASS;
            InteractionResult res = AdapterMountableCoupler.tryUnmountOuterAdapter(this, state, level, pos, player);
            if (res.consumesAction()) {
                return res;
            }
            if (player.isShiftKeyDown() && player.getMainHandItem().isEmpty()
                    && level.mayInteract(player, pos)
                    && level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity coupler
                    && coupler.uncouplePhysical()) {
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return res;
        }
    }

    /**
     * CRH1A end wall, integral floor, semi-permanent coupler, and flexible inner gangway
     * (1:1 to original {@code CRH1EndFaceBlock}).
     */
    public static final class Crh1aEndFaceBlock extends EndFaceCouplerBlockBase {
        public static final MapCodec<Crh1aEndFaceBlock> CODEC = simpleCodec(Crh1aEndFaceBlock::new);
        public static final String COUPLER_MODEL = CouplerAdapterRules.CRH1A_SEMIPERMANENT_MODEL;
        public static final double BELLOWS_BASE_Z = -1.0 / 16.0;
        public static final double BELLOWS_FRONT_Z = -8.0 / 16.0;
        public static final double MAX_BELLOWS_THICKNESS = 8.0 / 16.0;
        public static final double AXIS_Z = (24.0 - 18.4) / 16.0 - 0.5;
        public static final Point3 CONTACT = new Point3(0.0, 10.6 / 16.0 - 0.5, (24.0 - 32.1) / 16.0 - 0.5);

        public Crh1aEndFaceBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        public VoxelShape couplerShape(BlockState state) {
            return Shapes.block();
        }

        @Override
        public String defaultCouplerModelId() {
            return COUPLER_MODEL;
        }

        @Override
        public boolean allowsCouplerAdapters() {
            return Crh1aPack.ENDFACE_COUPLER_POLICY.allowsAdapters();
        }

        public Point3 start() {
            return new Point3(CONTACT.x(), CONTACT.y(), BELLOWS_BASE_Z - MAX_BELLOWS_THICKNESS - 0.5);
        }

        public Point3 complete() {
            return CONTACT;
        }

        public double maxExtension() {
            return 2.0 * (MAX_BELLOWS_THICKNESS - (BELLOWS_BASE_Z - BELLOWS_FRONT_Z));
        }

        @Override
        public HeadShellKind headShellKind() {
            return HeadShellKind.CRH1A_ENDFACE;
        }
    }

    /**
     * CRH2A end wall, gangways, semi-automatic coupler, and 4 Harmony-Wrench-cycled appearance variants
     * (1:1 to original {@code CRH2EndFaceBlock}).
     */
    public static final class Crh2aEndFaceBlock extends EndFaceCouplerBlockBase {
        public enum Type implements StringRepresentable {
            ORIGINAL("original"),
            TILTED("tilted"),
            HORIZONTAL_WIRED("horizontal_wired"),
            HORIZONTAL_PLAIN("horizontal_plain");

            private final String name;

            Type(String name) {
                this.name = name;
            }

            @Override
            public String getSerializedName() {
                return name;
            }

            public boolean isHorizontal() {
                return this == HORIZONTAL_WIRED || this == HORIZONTAL_PLAIN;
            }

            public boolean blackCableCompatible(Type other) {
                return this != ORIGINAL && other != null && other != ORIGINAL
                        && isHorizontal() == other.isHorizontal();
            }

            public Component displayName() {
                return Component.translatable("block.hexie.crh2a_endface.variant." + name);
            }
        }

        public static final EnumProperty<Type> VARIANT = EnumProperty.create("variant", Type.class);
        public static final MapCodec<Crh2aEndFaceBlock> CODEC = simpleCodec(Crh2aEndFaceBlock::new);
        public static final String COUPLER_MODEL = CouplerAdapterRules.CRH2_SEMIAUTO_MODEL;
        public static final double AXIS_Z = -0.08125;
        public static final double BELLOWS_BASE_Z = -1.0 / 16.0;
        public static final double BELLOWS_FRONT_Z = -5.0 / 16.0;
        public static final double MAX_BELLOWS_THICKNESS = 5.0 / 16.0;

        public Crh2aEndFaceBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(VARIANT, Type.ORIGINAL));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(VARIANT);
        }

        public static Type type(BlockState state) {
            return state.getOptionalValue(VARIANT).orElse(Type.ORIGINAL);
        }

        public static boolean blackCableCompatible(BlockState first, BlockState second) {
            return first.getBlock() instanceof Crh2aEndFaceBlock
                    && second.getBlock() instanceof Crh2aEndFaceBlock
                    && type(first).blackCableCompatible(type(second));
        }

        public static void showVariant(Player player, BlockState state) {
            if (!player.level().isClientSide) {
                player.displayClientMessage(
                        Component.translatable("block.hexie.crh2a_endface.variant.changed",
                                type(state).displayName()),
                        true);
            }
        }

        public static List<AABB> playerBoxes(Direction facing) {
            return PackHeadCollisionGeometry.crh2aEndFaceBoxes(facing);
        }

        public static AABB bounds(Direction facing) {
            return PackHeadCollisionGeometry.headRenderBounds(HeadShellKind.CRH2A_ENDFACE, facing);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            ItemStack tool = stack;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) {
                tool = player.getOffhandItem();
            }
            if (!HexieWrenchable.isHarmonyWrench(tool) || player.isShiftKeyDown()) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)
                    || !player.mayUseItemAt(pos, hit.getDirection(), tool)) {
                return ItemInteractionResult.FAIL;
            }
            BlockState next = state.cycle(VARIANT);
            // Same-block state change retains the coupler block entity and its installed adapters.
            if (!level.isClientSide) {
                if (!level.setBlock(pos, next, Block.UPDATE_ALL)) {
                    return ItemInteractionResult.FAIL;
                }
                showVariant(player, next);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public VoxelShape couplerShape(BlockState state) {
            return Shapes.block();
        }

        @Override
        public String defaultCouplerModelId() {
            return COUPLER_MODEL;
        }

        @Override
        public boolean allowsCouplerAdapters() {
            return Crh2aPack.ENDFACE_COUPLER_POLICY.allowsAdapters();
        }

        public Point3 start() {
            return new Point3(0.0, -0.05, BELLOWS_BASE_Z - MAX_BELLOWS_THICKNESS - 0.5);
        }

        public Point3 complete() {
            return new Point3(0.0, -0.05, -0.8125);
        }

        public double maxExtension() {
            return 2.0 * (MAX_BELLOWS_THICKNESS - (BELLOWS_BASE_Z - BELLOWS_FRONT_Z));
        }

        @Override
        public HeadShellKind headShellKind() {
            return HeadShellKind.CRH2A_ENDFACE;
        }
    }

    /**
     * 25G passenger coach DC600V end face: central floor owner cell, switchable AC/non-AC roof shroud
     * &amp; drain pipes, outward-swinging end door, deformable bellows, canonical {@code "hexie:knuckle"}
     * Janney coupler accepting reversible rescue adapters ({@code P1-19} / Batch 4 Dir #4), and
     * ColoredBrush-only end-face marking editor (1:1 to original {@code Carriage25GEndFaceBlock}).
     */
    public static final class Carriage25GEndFaceBlock extends EndFaceCouplerBlockBase implements HexieWrenchable {
        public enum Variant implements StringRepresentable {
            AC("ac"),
            NO_AC("no_ac");

            private final String serialized;

            Variant(String serialized) {
                this.serialized = serialized;
            }

            @Override
            public String getSerializedName() {
                return serialized;
            }

            public Component displayName() {
                return Component.translatable("block.hexie.carriage25g_endface_dc600.variant." + serialized);
            }
        }

        public static final MapCodec<Carriage25GEndFaceBlock> CODEC = simpleCodec(Carriage25GEndFaceBlock::new);
        public static final EnumProperty<Variant> VARIANT = EnumProperty.create("variant", Variant.class);
        public static final BooleanProperty OPEN = PackBlockProperties.OPEN;
        /** Canonical V3 knuckle coupler model ID (Batch 4 Dir #4). */
        public static final String COUPLER_MODEL = CouplerAdapterRules.KNUCKLE_MODEL;

        public static final double COUPLER_PIVOT_X = 0.5;
        public static final double COUPLER_PIVOT_Y = 0.6265625;
        public static final double COUPLER_PIVOT_Z = 0.0515625;
        public static final double BELLOWS_SIDE_BASE_Z = -0.3125;
        public static final double BELLOWS_BOTTOM_BASE_Z = -0.0625;
        public static final double BELLOWS_FRONT_Z = -0.540625;
        public static final double BELLOWS_TOP_FRONT_Z = -0.546875;
        public static final double BELLOWS_MAX_REACH_Z = -0.665625;
        public static final double BELLOWS_SIDE_MAX_THICKNESS = BELLOWS_SIDE_BASE_Z - BELLOWS_MAX_REACH_Z;
        public static final double BELLOWS_BOTTOM_MAX_THICKNESS = BELLOWS_BOTTOM_BASE_Z - BELLOWS_MAX_REACH_Z;
        public static final double DOOR_HINGE_X = PackHeadGeometryCatalog.CARRIAGE25G_DOOR_HINGE_X;
        public static final double DOOR_HINGE_Z = PackHeadGeometryCatalog.CARRIAGE25G_DOOR_HINGE_Z;
        public static final float DOOR_OPEN_ANGLE = PackHeadGeometryCatalog.CARRIAGE25G_DOOR_OPEN_ANGLE;
        public static final Point3 CONTACT = new Point3(0.0, 0.62541 - 0.5, -1.10);

        private static final VoxelShape FLOOR_SHAPE =
                PackCollisionShapes.toVoxelShape(PackHeadGeometryCatalog.carriage25gEndFaceFloorBoxes(Face.NORTH));

        public Carriage25GEndFaceBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState()
                    .setValue(VARIANT, Variant.AC)
                    .setValue(OPEN, false));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(VARIANT, OPEN);
        }

        @Override
        public VoxelShape couplerShape(BlockState state) {
            return FLOOR_SHAPE;
        }

        @Override
        public String defaultCouplerModelId() {
            return COUPLER_MODEL;
        }

        @Override
        public boolean allowsCouplerAdapters() {
            return Carriage25Pack.ENDFACE_ALLOWS_ADAPTERS;
        }

        public Point3 start() {
            return new Point3(0.0, CONTACT.y(), BELLOWS_MAX_REACH_Z - 0.5);
        }

        public Point3 complete() {
            return CONTACT;
        }

        public double maxExtension() {
            return 2.0 * (BELLOWS_FRONT_Z - BELLOWS_MAX_REACH_Z);
        }

        @Override
        public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
                Level level, BlockState state, BlockEntityType<T> type) {
            if (type != NeoForgeRunningRegistries.UNIVERSAL_COUPLER_BE.get()) {
                return null;
            }
            if (level != null && level.isClientSide) {
                return null;
            }
            return (world, pos, blockState, entity) -> {
                if (entity instanceof UniversalCouplerBlockEntity coupler) {
                    coupler.tickCoverAnimation();
                }
            };
        }

        @Override
        public HeadShellKind headShellKind() {
            return HeadShellKind.CARRIAGE25G_ENDFACE;
        }

        @Override
        public boolean isShellDoorOpen(BlockState state) {
            return state != null && state.hasProperty(OPEN) && state.getValue(OPEN);
        }

        @Override
        public boolean isShellAirConditioned(BlockState state) {
            return state == null || !state.hasProperty(VARIANT) || state.getValue(VARIANT) == Variant.AC;
        }

        public static AABB renderBounds(Direction facing) {
            return PackHeadCollisionGeometry.headRenderBounds(HeadShellKind.CARRIAGE25G_ENDFACE, facing);
        }

        public AABB controlBounds(BlockState state) {
            return PackHeadCollisionGeometry.controlBounds(HeadShellKind.CARRIAGE25G_ENDFACE, state.getValue(FACING));
        }

        public boolean showHarmonyWrenchTooltip() {
            return true;
        }

        public BlockState toggleVariant(BlockState state) {
            return state.cycle(VARIANT);
        }

        public void showVariant(Player player, BlockState state) {
            if (!player.level().isClientSide) {
                player.displayClientMessage(
                        Component.translatable("block.hexie.carriage25g_endface_dc600.variant.changed",
                                state.getValue(VARIANT).displayName()),
                        true);
            }
        }

        public String variantPropertyName() {
            return VARIANT.getName();
        }

        public String variantSerializedName(BlockState state) {
            return state.getValue(VARIANT).getSerializedName();
        }

        public BlockState toggleDoor(BlockState state) {
            return state.cycle(OPEN);
        }

        public boolean isDoorOpen(BlockState state) {
            return state.getValue(OPEN);
        }

        public boolean isDoorHit(BlockState state, float progress, Vec3 localFrom, Vec3 localTo, BlockPos pos) {
            return isDoorHit(state, progress, false, localFrom, localTo, pos);
        }

        public boolean isDoorHit(BlockState state, float progress, boolean hasAdapter,
                                 Vec3 localFrom, Vec3 localTo, BlockPos pos) {
            return PackHeadCollisionGeometry.isCarriage25gDoorHit(
                    pos, state.getValue(FACING), progress, hasAdapter, localFrom, localTo);
        }

        public Optional<PackHeadGeometryCatalog.RayHit> pickPart(
                BlockState state, float progress, boolean hasAdapter, Vec3 from, Vec3 to, BlockPos pos) {
            return PackHeadCollisionGeometry.pickCarriage25gEndFace(
                    pos, state.getValue(FACING), progress, hasAdapter, from, to);
        }

        public boolean bypassCouplerInteraction(BlockState state, boolean holdingHarmonyWrench,
                                                boolean holdingBrush, boolean holdingAdapter,
                                                float coverProgress, boolean hasAdapter,
                                                Vec3 localFrom, Vec3 localTo, BlockPos pos) {
            if (holdingHarmonyWrench || holdingBrush) return true;
            if (holdingAdapter) return false;
            Optional<PackHeadGeometryCatalog.RayHit> hit = PackHeadCollisionGeometry.pickCarriage25gEndFace(
                    pos, state.getValue(FACING), coverProgress, hasAdapter, localFrom, localTo);
            return hit.isEmpty() || !(PackHeadGeometryCatalog.TAG_COUPLER_HEAD.equals(hit.get().partTag())
                    || PackHeadGeometryCatalog.TAG_COUPLER_FLOOR.equals(hit.get().partTag())
                    || PackHeadGeometryCatalog.TAG_COUPLER_ADAPTER.equals(hit.get().partTag()));
        }

        /** Harmony Wrench non-sneak click cycles AC/non-AC roof shroud instead of rotating facing. */
        @Override
        public InteractionResult onWrenched(BlockState state, UseOnContext context) {
            if (HexieWrenchable.isHarmonyWrench(context.getItemInHand())) {
                Player player = context.getPlayer();
                Level level = context.getLevel();
                BlockPos pos = context.getClickedPos();
                if (player != null && !canEdit(player, level, pos, context.getClickedFace(), context.getItemInHand())) {
                    return InteractionResult.FAIL;
                }
                BlockState next = toggleVariant(state);
                if (!level.isClientSide) {
                    if (!level.setBlock(pos, next, Block.UPDATE_ALL)) {
                        return InteractionResult.FAIL;
                    }
                    if (player != null) {
                        showVariant(player, next);
                    }
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return HexieWrenchable.super.onWrenched(state, context);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.getItem() instanceof ITrainsItem) {
                return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
            }
            ItemStack tool = stack;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) {
                tool = player.getOffhandItem();
            }
            if (HexieWrenchable.isHarmonyWrench(tool) && !player.isShiftKeyDown()) {
                if (!canEdit(player, level, pos, hit.getDirection(), tool)) {
                    return ItemInteractionResult.FAIL;
                }
                BlockState next = toggleVariant(state);
                if (!level.isClientSide) {
                    if (!level.setBlock(pos, next, Block.UPDATE_ALL)) {
                        return ItemInteractionResult.FAIL;
                    }
                    showVariant(player, next);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (tool.getItem() instanceof ColoredBrushItem && !player.isShiftKeyDown()) {
                if (!canEdit(player, level, pos, hit.getDirection(), tool)) {
                    return ItemInteractionResult.FAIL;
                }
                if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                    if (level.getBlockEntity(pos) == null) {
                        BlockEntity created = newBlockEntity(pos, state);
                        if (created != null) {
                            level.setBlockEntity(created);
                        }
                    }
                    PackUiNetworkHandlers.openEndFace25g(serverPlayer, pos);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (stack.getItem() instanceof RescueCouplerItem) {
                return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
            }
            if (player.isShiftKeyDown()) {
                return super.useItemOn(stack, state, level, pos, player, hand, hit);
            }
            var picked = NeoForgeRayPickBridge.currentPick(pos);
            if (picked != null ? picked.part() == PickSubPart.ENDFACE_DOOR : hit.getLocation().y - pos.getY() >= 0.98) {
                if (!canEdit(player, level, pos, hit.getDirection(), stack)) {
                    return ItemInteractionResult.FAIL;
                }
                toggleDoorInWorld(state, level, pos, player);
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            var picked = NeoForgeRayPickBridge.currentPick(pos);
            if ((picked != null && picked.part() != PickSubPart.ENDFACE_DOOR)
                    || player.isShiftKeyDown()
                    || player.getMainHandItem().getItem() instanceof RescueCouplerItem
                    || player.getOffhandItem().getItem() instanceof RescueCouplerItem
                    || HexieWrenchable.isHarmonyWrench(player.getOffhandItem())
                    || player.getOffhandItem().getItem() instanceof ColoredBrushItem) {
                return super.useWithoutItem(state, level, pos, player, hit);
            }
            if (!canEdit(player, level, pos, hit.getDirection(), ItemStack.EMPTY)) {
                return InteractionResult.FAIL;
            }
            toggleDoorInWorld(state, level, pos, player);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        private void toggleDoorInWorld(BlockState state, Level level, BlockPos pos, Player player) {
            BlockState next = toggleDoor(state);
            if (!level.isClientSide && level.setBlock(pos, next, Block.UPDATE_ALL)) {
                boolean open = next.getValue(OPEN);
                level.gameEvent(player, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            }
        }

        private static boolean canEdit(Player player, Level level, BlockPos pos, Direction face, ItemStack stack) {
            return !player.isSpectator() && player.mayBuild() && player.level() == level
                    && level.mayInteract(player, pos) && player.mayUseItemAt(pos, face, stack);
        }
    }
}
