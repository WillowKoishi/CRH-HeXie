package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;

/**
 * Shared horizontal carbody block base supporting multi-block {@link PartStructure} ownership,
 * {@link LegacyPartLayout} migration, native {@link HexieWrenchable} atomic rotation, and
 * Z7 {@link PanelExtensionBridge} coplanar extension (zero Create / zero HexieBridges).
 */
public class HorizontalBlockBase extends Block implements HexieWrenchable, PartStructure {
    /** Optional Z8 signage mount hook implemented by display-capable panels without Z7->Z8 coupling. */
    public interface DisplayMountSupport {
        void addDisplayProperties(StateDefinition.Builder<Block, BlockState> builder);
        BlockState mirrorDisplay(BlockState state, Mirror mirror);
        List<ItemStack> appendDisplayDrops(BlockState state, List<ItemStack> baseDrops);
    }

    public static final DirectionProperty HORIZENTAL_FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;

    public HorizontalBlockBase(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(LegacyPartLayout.OCCUPIED, false));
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
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        BlockState rotated = rotate(state, mirror.getRotation(state.getValue(FACING)));
        return (this instanceof DisplayMountSupport support) ? support.mirrorDisplay(rotated, mirror) : rotated;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LegacyPartLayout.OCCUPIED);
        if (this instanceof DisplayMountSupport support) {
            support.addDisplayProperties(builder);
        }
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        List<ItemStack> base = List.of(this.asItem().getDefaultInstance());
        return (this instanceof DisplayMountSupport support) ? support.appendDisplayDrops(state, base) : base;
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
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
        super.onPlace(state, level, pos, previous, moving);
        LegacyPartLayout.schedule(level, pos, state, moving);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
        LegacyPartLayout.schedule(level, pos, state, moving);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        LegacyPartLayout.upgrade(level, pos, state);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        BlockState rotated = getRotatedBlockState(state, context.getClickedFace());
        if (rotated.equals(state)) return InteractionResult.PASS;
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (!PartInstallation.replace(level, partCells(level, pos, state), partCells(level, pos, rotated),
                at -> false,
                at -> context.getPlayer() == null
                        || context.getPlayer().mayUseItemAt(at, context.getClickedFace(), context.getItemInHand()))) {
            return InteractionResult.FAIL;
        }
        HexieWrenchable.playRotateSound(level, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
        return ext != null ? ext : super.useItemOn(stack, state, level, pos, player, hand, hit);
    }
}
