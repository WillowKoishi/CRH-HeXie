package willow.train.hexie.mc.neoforge1211.running;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.Tags;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Standalone MC 1.21.1 coupler block matching original {@code AbstractCouplerBlock} / {@code JanneyCouplerBlock} /
 * {@code ModelCouplerBlock} / {@code ScharfenbergCouplerBlock}:
 * exact JSON-loaded VoxelShapes, {@link HexieWrenchable} rotation, horizontal-face/support placement facing,
 * exact triangle-mesh cover-vs-head routing via {@link CouplerAdapterRules}, reversible adapter mount/unmount
 * with unconditional Creative refund, server-only cover/knuckle animation ticker, and multi-layer adapter drops.
 */
public class UniversalCouplerBlock extends HorizontalDirectionalBlock
        implements EntityBlock, HexieWrenchable, AdapterMountableCoupler {
    public static final MapCodec<UniversalCouplerBlock> CODEC = simpleCodec(UniversalCouplerBlock::new);
    public static final BooleanProperty ASSEMBLED = BooleanProperty.create("assembled");
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    private final String defaultCouplerModelId;
    private final boolean hasOpenProperty;
    private final boolean allowsAdapters;
    private final boolean hasCoverToggle;
    private final boolean hasMovableKnuckle;
    private final @Nullable CouplerGeometryLoader.CouplerShapeSet geometry;
    private final @Nullable CouplerAdapterRules.CouplerSurfaceMesh surfaceMesh;

    public UniversalCouplerBlock(Properties properties) {
        this(properties, CouplerAdapterRules.KNUCKLE_MODEL, true, true, true, false,
                "/data/hexie/general_janney_coupler_geometry.json");
    }

    public UniversalCouplerBlock(Properties properties, String defaultCouplerModelId, boolean hasOpenProperty) {
        this(properties, defaultCouplerModelId, hasOpenProperty, false, true, hasOpenProperty, null);
    }

    public UniversalCouplerBlock(Properties properties, String defaultCouplerModelId,
                                 boolean hasOpenProperty, boolean defaultOpen,
                                 boolean allowsAdapters, boolean hasCoverToggle,
                                 @Nullable String geometryResource) {
        super(properties.dynamicShape());
        String canonical = CouplerAdapterRules.canonicalizeModelId(defaultCouplerModelId);
        this.defaultCouplerModelId = canonical.isEmpty() ? CouplerAdapterRules.KNUCKLE_MODEL : canonical;
        this.hasOpenProperty = hasOpenProperty;
        this.allowsAdapters = allowsAdapters && !CouplerAdapterRules.isDirectOnlyModel(this.defaultCouplerModelId);
        this.geometry = CouplerGeometryLoader.load(geometryResource);
        this.surfaceMesh = CouplerAdapterRules.CouplerSurfaceMesh.loadResource(geometryResource);
        this.hasCoverToggle = hasCoverToggle || (this.geometry != null && this.geometry.data().hasCovers());
        this.hasMovableKnuckle = this.geometry != null && this.geometry.data().hasKnuckle();
        BlockState def = stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(ASSEMBLED, false);
        if (hasOpenProperty && def.hasProperty(OPEN)) {
            def = def.setValue(OPEN, defaultOpen);
        }
        registerDefaultState(def);
    }

    @Override
    public String defaultCouplerModelId() {
        return defaultCouplerModelId;
    }

    public boolean allowsAdapters() {
        return allowsAdapters;
    }

    @Override
    public boolean allowsCouplerAdapters() {
        return allowsAdapters;
    }

    @Override
    public boolean allowsAdapters(@Nullable BlockState state) {
        return allowsAdapters;
    }

    @Override
    public boolean hasCoverToggle() {
        return hasCoverToggle;
    }

    @Override
    public boolean hasMovableKnuckle() {
        return hasMovableKnuckle;
    }

    public @Nullable CouplerGeometryLoader.CouplerShapeSet geometry() {
        return geometry;
    }

    @Override
    public @Nullable CouplerGeometryLoader.CouplerShapeSet couplerGeometry() {
        return geometry;
    }

    @Override
    public @Nullable CouplerAdapterRules.CouplerSurfaceMesh couplerSurfaceMesh() {
        return surfaceMesh;
    }

    public boolean hasOpenProperty() {
        return hasOpenProperty;
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ASSEMBLED, OPEN);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState support = context.getLevel().getBlockState(context.getClickedPos().below());
        Direction face = context.getClickedFace();
        Direction facing = face.getAxis().isHorizontal()
                ? face
                : support.hasProperty(HorizontalDirectionalBlock.FACING)
                        ? support.getValue(HorizontalDirectionalBlock.FACING)
                        : context.getHorizontalDirection();
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (geometry != null) {
            boolean open = state.hasProperty(OPEN) && state.getValue(OPEN);
            return geometry.shape(state.getValue(FACING), open);
        }
        return super.getShape(state, level, pos, context);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return hasCollision ? getShape(state, level, pos, context) : Shapes.empty();
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        List<ItemStack> drops = new ArrayList<>(super.getDrops(state, params));
        AdapterMountableCoupler.appendAdapterDrops(params, drops);
        return drops;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        UniversalCouplerBlockEntity be = UniversalCouplerBlockEntity.create(pos, state);
        be.setCouplerModelId(defaultCouplerModelId);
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
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (type != NeoForgeRunningRegistries.UNIVERSAL_COUPLER_BE.get()) {
            return null;
        }
        // Client cover & rescue animations advance lazily on demand in UniversalCouplerBlockEntity using level.getGameTime(),
        // avoiding hundreds of idle client BlockEntityTickers in dense yards & depots.
        if (level != null && level.isClientSide) {
            return null;
        }
        if ((geometry != null && state.hasProperty(BlockStateProperties.OPEN))
                || UniversalCouplerBlockEntity.hasPhysicalCouplers()) {
            return (world, pos, blockState, entity) -> {
                if (entity instanceof UniversalCouplerBlockEntity couplerBe) {
                    couplerBe.tickCoverAnimation();
                }
            };
        }
        return null;
    }

    public static boolean toggleCover(Level level, BlockPos pos, BlockState state) {
        return state != null
                && state.hasProperty(BlockStateProperties.OPEN)
                && (level.isClientSide || level.setBlock(pos, state.cycle(BlockStateProperties.OPEN), Block.UPDATE_ALL));
    }

    /**
     * Classifies a hit against the coupler's authored triangle mesh and any mounted rescue adapter mesh,
     * delegating verbatim surface classification and ray clipping to {@link CouplerAdapterRules}.
     */
    public static @Nullable CouplerAdapterRules.HitClassification classifySurfaceHit(
            AdapterMountableCoupler coupler,
            BlockState state,
            BlockPos pos,
            @Nullable UniversalCouplerBlockEntity entity,
            @Nullable Player player,
            BlockHitResult hit) {
        CouplerAdapterRules.CouplerSurfaceMesh mesh = coupler.couplerSurfaceMesh();
        if (mesh == null || hit == null) {
            return null;
        }
        Face facing = NeoForgeLevelBlockSpace.toFace(coupler.couplerFacing(state));
        float progress = entity != null
                ? entity.coverProgress(1.0f)
                : (state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN) ? 1.0f : 0.0f);
        String baseModel = CouplerAdapterRules.canonicalizeModelId(coupler.couplerModelId(state));
        CouplerCellData.AdapterRecord adapterStack = entity != null ? entity.adapter() : null;
        float rescueProgress = entity != null ? entity.rescueKnuckleProgress(1.0f) : 0.0f;

        Vec3 hitLoc = hit.getLocation();
        Vec localHit = new Vec(hitLoc.x - pos.getX(), hitLoc.y - pos.getY(), hitLoc.z - pos.getZ());
        Face hitFace = NeoForgeLevelBlockSpace.toFace(hit.getDirection());

        var clientPick = NeoForgeRayPickBridge.currentPick(pos);
        if (clientPick != null) {
            var part = clientPick.surface();
            return part == null ? null : new CouplerAdapterRules.HitClassification(
                    localHit, hitFace, part.isHeadSurface(), part, clientPick.adapterIndex());
        }

        // 1. Exact native-surface probe (±1e-4 along hitFace normal, <= 1e-8 match) verbatim to CouplerInteraction.classifyHit.
        CouplerAdapterRules.HitClassification exact = CouplerAdapterRules.classifyHit(
                mesh, facing, progress, baseModel, adapterStack, rescueProgress, localHit, hitFace);
        if (exact != null) {
            return exact;
        }
        // 2. When hit landed on the vanilla VoxelShape AABB envelope outside a slanted mesh triangle,
        //    clip the player's actual eye ray through hitLoc against the exact cover/head/adapter triangles.
        if (player == null) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        Vec localEye = new Vec(eye.x - pos.getX(), eye.y - pos.getY(), eye.z - pos.getZ());
        Vec delta = localHit.subtract(localEye);
        double distSq = delta.lengthSquared();
        if (!Double.isFinite(distSq) || distSq < 1e-12) {
            return null;
        }
        double invLen = 1.0 / Math.sqrt(distSq);
        Vec localEnd = localHit.add(delta.scale(invLen * 2.0));
        return CouplerAdapterRules.clipLocal(
                mesh, facing, progress, baseModel, adapterStack, rescueProgress, localEye, localEnd);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (HexieWrenchable.isHarmonyWrench(stack) || stack.is(Tags.Items.TOOLS_WRENCH)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        UniversalCouplerBlockEntity entity = level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity be
                ? be
                : null;
        CouplerAdapterRules.HitClassification surface = surfaceMesh != null
                ? classifySurfaceHit(this, state, pos, entity, player, hit)
                : null;
        String heldAdapterId = "";
        if (stack.getItem() instanceof RescueCouplerItem) {
            ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
            heldAdapterId = rl != null ? rl.toString() : RescueCouplerItem.ADAPTER_ID;
        }
        CouplerAdapterRules.InteractionContext ctx = buildInteractionContext(
                state, entity, player, false, heldAdapterId, false, surface);
        CouplerAdapterRules.ActionDecision decision = CouplerAdapterRules.decideUseItemOn(ctx);
        return switch (decision.kind()) {
            case PASS -> ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            case TOGGLE_COVER -> {
                if (!level.mayInteract(player, pos)) {
                    yield ItemInteractionResult.FAIL;
                }
                toggleCouplerCover(level, pos, state);
                yield ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            default -> ItemInteractionResult.FAIL;
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        ItemStack mainHand = player.getMainHandItem();
        if (HexieWrenchable.isHarmonyWrench(mainHand) || mainHand.is(Tags.Items.TOOLS_WRENCH)) {
            return InteractionResult.PASS;
        }
        UniversalCouplerBlockEntity entity = level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity be
                ? be
                : null;
        CouplerAdapterRules.HitClassification surface = surfaceMesh != null
                ? classifySurfaceHit(this, state, pos, entity, player, hit)
                : null;
        CouplerAdapterRules.InteractionContext ctx = buildInteractionContext(
                state, entity, player, false, "", mainHand.isEmpty(), surface);
        CouplerAdapterRules.ActionDecision decision = CouplerAdapterRules.decideUseWithoutItem(ctx);
        return switch (decision.kind()) {
            case TOGGLE_COVER -> {
                if (!level.mayInteract(player, pos)) {
                    yield InteractionResult.FAIL;
                }
                toggleCouplerCover(level, pos, state);
                yield InteractionResult.sidedSuccess(level.isClientSide);
            }
            case UNMOUNT_ADAPTER -> {
                if (entity == null || !level.mayInteract(player, pos)) {
                    yield InteractionResult.PASS;
                }
                if (player.isShiftKeyDown() && mainHand.isEmpty() && entity.uncouplePhysical()) {
                    yield InteractionResult.sidedSuccess(level.isClientSide);
                }
                if (!level.isClientSide) {
                    CouplerCellData.AdapterRecord removed = entity.removeOuter();
                    if (removed != null
                            && (decision.unmountOutcome() == null || decision.unmountOutcome().returnItemToPlayer())) {
                        ItemStack item = RescueCouplerItem.stack(removed);
                        if (!item.isEmpty() && !player.getInventory().add(item)) {
                            player.drop(item, false);
                        }
                    }
                }
                yield InteractionResult.sidedSuccess(level.isClientSide);
            }
            case FAIL -> InteractionResult.FAIL;
            default -> {
                if (player.isShiftKeyDown() && mainHand.isEmpty() && entity != null
                        && level.mayInteract(player, pos) && entity.uncouplePhysical()) {
                    yield InteractionResult.sidedSuccess(level.isClientSide);
                }
                yield InteractionResult.PASS;
            }
        };
    }

    private CouplerAdapterRules.InteractionContext buildInteractionContext(
            BlockState state,
            @Nullable UniversalCouplerBlockEntity entity,
            Player player,
            boolean holdingWrench,
            String heldAdapterId,
            boolean mainHandEmpty,
            @Nullable CouplerAdapterRules.HitClassification surface) {
        return new CouplerAdapterRules.InteractionContext(
                defaultCouplerModelId,
                allowsAdapters,
                surfaceMesh != null,
                hasCoverToggle,
                isCoverOpen(state),
                isCouplerAssembled(state),
                entity != null ? entity.adapterItemId() : "",
                holdingWrench,
                heldAdapterId,
                mainHandEmpty,
                player.isShiftKeyDown(),
                player.isSpectator(),
                player.mayBuild(),
                player.getAbilities().instabuild,
                surface);
    }

    /** Coupler variant whose blockstate JSON declares only {@code facing} and {@code assembled} (Scharfenberg). */
    public static final class NoOpenCouplerBlock extends UniversalCouplerBlock {
        public static final MapCodec<NoOpenCouplerBlock> NO_OPEN_CODEC = simpleCodec(
                p -> new NoOpenCouplerBlock(p, CouplerAdapterRules.SCHARFENBERG_MODEL, false,
                        "/data/hexie/scharfenberg_coupler_geometry.json"));

        public NoOpenCouplerBlock(Properties properties, String modelId) {
            this(properties, modelId, !CouplerAdapterRules.isDirectOnlyModel(modelId),
                    CouplerAdapterRules.isDirectOnlyModel(modelId)
                            ? "/data/hexie/scharfenberg_coupler_geometry.json"
                            : null);
        }

        public NoOpenCouplerBlock(Properties properties, String modelId, boolean allowsAdapters,
                                  @Nullable String geometryResource) {
            super(properties, modelId, false, false, allowsAdapters, false, geometryResource);
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return NO_OPEN_CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, ASSEMBLED);
        }
    }
}
