package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.serialization.MapCodec;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;

/**
 * MC 1.21.1 native Carriage Assembly Bench (造车台) 2-block-wide block delegating empty-tool build
 * activation, pre-expand conflict checking, CarriageFlow prefab floppy expansion (via Z9A
 * {@link CarriageFlowPrefabBridge#resolveIfPrefab}), and atomic extract-pack-clear directly to Z6
 * {@link CarriageAssemblyBench}.
 *
 * <p>Occupies two horizontal blocks: {@link BenchPart#PRIMARY} (left half holding the
 * {@link CarriageAssemblyBenchBlockEntity} and full 2-block visual model) and
 * {@link BenchPart#SECONDARY} at {@code primaryPos.relative(facing)} (right half). Existing
 * single-block benches from older 1.21.1 saves deserialize into {@link BenchPart#LEGACY} (the
 * default value of {@link #PART}), auto-upgrading to {@link BenchPart#PRIMARY} +
 * {@link BenchPart#SECONDARY} whenever the adjacent block is free, and continuing to operate
 * safely as a single block without self-destructing if that neighbor is occupied.
 *
 * <p>Floppies must be inserted through the {@link AssemblyBenchMenu} GUI (direct RMB insertion is
 * disabled so right-clicking the bench while holding a floppy opens the GUI cleanly).
 */
public final class CarriageAssemblyBenchBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final MapCodec<CarriageAssemblyBenchBlock> CODEC = simpleCodec(CarriageAssemblyBenchBlock::new);
    public static final EnumProperty<BenchPart> PART = EnumProperty.create("part", BenchPart.class);

    private static final ThreadLocal<Boolean> SUPPRESS_PARTNER_UPDATES =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    public enum BenchPart implements StringRepresentable {
        LEGACY("legacy"),
        PRIMARY("primary"),
        SECONDARY("secondary");

        private final String serializedName;

        BenchPart(String serializedName) {
            this.serializedName = serializedName;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }

    public CarriageAssemblyBenchBlock(Properties props) {
        super(props);
        // Default to LEGACY so existing 1-block saves lacking the 'part' property load safely
        // without triggering partner-missing self-destruction.
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(PART, BenchPart.LEGACY));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    public static boolean isSecondary(BlockState state) {
        return state.hasProperty(PART) && state.getValue(PART) == BenchPart.SECONDARY;
    }

    public static boolean isPrimary(BlockState state) {
        return state.hasProperty(PART) && state.getValue(PART) == BenchPart.PRIMARY;
    }

    public static boolean isLegacy(BlockState state) {
        return state.hasProperty(PART) && state.getValue(PART) == BenchPart.LEGACY;
    }

    public static BlockPos secondaryPos(BlockPos primaryPos, Direction facing) {
        return primaryPos.relative(facing);
    }

    public static BlockPos primaryPos(BlockPos pos, BlockState state) {
        if (isSecondary(state) && state.hasProperty(FACING)) {
            return pos.relative(state.getValue(FACING).getOpposite());
        }
        return pos;
    }

    public static boolean isMatchingPrimary(BlockState state, Direction facing) {
        return state.is(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH.get())
                && state.getValue(PART) == BenchPart.PRIMARY
                && state.getValue(FACING) == facing;
    }

    public static boolean isMatchingSecondary(BlockState state, Direction facing) {
        return state.is(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH.get())
                && state.getValue(PART) == BenchPart.SECONDARY
                && state.getValue(FACING) == facing;
    }

    /** Only claim completely empty space or disposable bench void helpers when auto-upgrading legacy saves. */
    static boolean canAutoClaimForLegacy(BlockState neighborState) {
        return neighborState.isAir()
                || neighborState.is(NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get());
    }

    static boolean canOccupySecondary(BlockState state) {
        return state.isAir()
                || state.is(NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get())
                || state.canBeReplaced();
    }

    static boolean isSuppressingPartnerUpdates() {
        return Boolean.TRUE.equals(SUPPRESS_PARTNER_UPDATES.get());
    }

    static void runSuppressingPartnerUpdates(Runnable action) {
        Boolean previous = SUPPRESS_PARTNER_UPDATES.get();
        SUPPRESS_PARTNER_UPDATES.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            if (Boolean.TRUE.equals(previous)) {
                SUPPRESS_PARTNER_UPDATES.set(Boolean.TRUE);
            } else {
                SUPPRESS_PARTNER_UPDATES.remove();
            }
        }
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return CarriageAssemblyBenchGeometry.shapeFor(state.getValue(FACING), isSecondary(state));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return CarriageAssemblyBenchGeometry.shapeFor(state.getValue(FACING), isSecondary(state));
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // Perpendicular to player's look direction so the long capture box lies horizontally across in front of the player.
        Direction facing = ctx.getHorizontalDirection().getClockWise();
        BlockPos pos = ctx.getClickedPos();
        BlockPos secondary = secondaryPos(pos, facing);
        Level level = ctx.getLevel();
        if (!level.isInWorldBounds(secondary)
                || !level.getWorldBorder().isWithinBounds(secondary)
                || !level.getBlockState(secondary).canBeReplaced(ctx)) {
            return null;
        }
        return defaultBlockState()
                .setValue(FACING, facing)
                .setValue(PART, BenchPart.PRIMARY);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return isSecondary(state) ? null : new CarriageAssemblyBenchBlockEntity(pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (player.isSpectator()) return InteractionResult.PASS;
        BlockPos primaryPos = primaryPos(pos, state);
        if (isSecondary(state)) {
            BlockState primaryState = level.getBlockState(primaryPos);
            if (!isMatchingPrimary(primaryState, state.getValue(FACING))) {
                return InteractionResult.PASS;
            }
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level.getBlockEntity(primaryPos) instanceof CarriageAssemblyBenchBlockEntity be)) {
            return InteractionResult.PASS;
        }
        if (level instanceof ServerLevel sl && isLegacy(be.getBlockState())) {
            be.tryUpgradeLegacyBench(sl);
        }
        CarriageAssemblyBench bench = be.bench();
        if (player.isShiftKeyDown() && bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            var res = be.extractFloppyStack(level, player.getGameProfile().getName());
            if (res.success() && !res.floppy().isEmpty()) {
                ItemStack out = res.floppy();
                if (player.getMainHandItem().isEmpty()) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, out);
                } else {
                    player.getInventory().placeItemBackInInventory(out);
                }
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
            } else {
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
            }
            return InteractionResult.CONSUME;
        }

        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inv, p) -> new AssemblyBenchMenu(id, inv, primaryPos, be,
                                    ContainerLevelAccess.create(level, primaryPos)),
                            Component.translatable("block.hexie.carriage_assembly_bench")),
                    buf -> AssemblyBenchMenu.writeOpenData(buf, primaryPos, bench));
        }
        return InteractionResult.CONSUME;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (isSuppressingPartnerUpdates()) {
            return state;
        }
        BenchPart part = state.getValue(PART);
        Direction facing = state.getValue(FACING);
        if (part == BenchPart.PRIMARY && direction == facing) {
            if (!isMatchingSecondary(neighborState, facing)) {
                return Blocks.AIR.defaultBlockState();
            }
        } else if (part == BenchPart.SECONDARY && direction == facing.getOpposite()) {
            if (!isMatchingPrimary(neighborState, facing)) {
                return Blocks.AIR.defaultBlockState();
            }
        } else if (part == BenchPart.LEGACY && direction == facing && canAutoClaimForLegacy(neighborState)
                && level instanceof ServerLevel sl) {
            BlockPos immutable = pos.immutable();
            sl.getServer().execute(() -> CarriageAssemblyBenchBlockEntity.tryUpgradeLegacyBenchAt(sl, immutable));
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && player.isCreative() && isSecondary(state)) {
            BlockPos primaryPos = primaryPos(pos, state);
            BlockState primaryState = level.getBlockState(primaryPos);
            if (isMatchingPrimary(primaryState, state.getValue(FACING))) {
                runSuppressingPartnerUpdates(() -> level.setBlock(
                        primaryPos, Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS));
                level.levelEvent(player, 2001, primaryPos, Block.getId(primaryState));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide || oldState.is(state.getBlock()) || isSecondary(state)) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be) {
            if (isLegacy(state) && level instanceof ServerLevel sl) {
                be.scheduleLegacyUpgrade(sl);
            }
            be.reconcileVoidHelpers(level);
        }
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || isSecondary(state)) {
            return;
        }
        if (isPrimary(state)) {
            Direction facing = state.getValue(FACING);
            BlockPos secondary = secondaryPos(pos, facing);
            if (level.isInWorldBounds(secondary)
                    && !isMatchingSecondary(level.getBlockState(secondary), facing)) {
                runSuppressingPartnerUpdates(() -> level.setBlock(
                        secondary,
                        state.setValue(PART, BenchPart.SECONDARY),
                        Block.UPDATE_ALL));
            }
        }
        if (level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be) {
            be.reconcileVoidHelpers(level);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            if (!isSecondary(state) && level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be) {
                be.clearAllVoidHelpers(level);
                CarriageAssemblyBench bench = be.bench();
                if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING && bench.insertedFloppy().isPresent()) {
                    Block.popResource(level, pos, be.mirrorFloppyStack());
                }
            }
            if (isPrimary(state) && !isSuppressingPartnerUpdates()) {
                Direction facing = state.getValue(FACING);
                BlockPos secondary = secondaryPos(pos, facing);
                if (level.isInWorldBounds(secondary)
                        && level.isLoaded(secondary)
                        && isMatchingSecondary(level.getBlockState(secondary), facing)) {
                    runSuppressingPartnerUpdates(() -> level.setBlock(
                            secondary, Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS));
                }
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
