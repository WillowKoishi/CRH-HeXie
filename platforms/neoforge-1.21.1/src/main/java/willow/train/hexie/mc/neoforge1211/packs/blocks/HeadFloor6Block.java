package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;

/**
 * Shared invisible load-bearing 6-part ({@code part=0..5}) head floor cell for CRH1A and SS7D heads,
 * verbatim to {@code CRH1HeadFloorBlock} and {@code SS7DHeadFloorBlock}:
 * <ul>
 *   <li>Exact {@link HeadLayoutMath#offset6} root resolution and {@link HeadLayoutMath#mirrorPart6}
 *       horizontal mirroring ({@code P1-22});</li>
 *   <li>Full unit-cube outline/collision matching {@code EmuCollision.ForCRH1HeadFloorBlock} and
 *       {@code SS7DHeadFloorBlock};</li>
 *   <li>Schedules root repair tick in {@link #neighborChanged} strictly for {@link Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock}
 *       owners (ZERO dead scheduled tick for {@link Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock}, Batch 4 Dir #8).</li>
 * </ul>
 */
public final class HeadFloor6Block extends Block implements PartStructure {
    public static final DirectionProperty FACING = PackBlockProperties.FACING;
    public static final IntegerProperty PART = PackBlockProperties.PART_6;

    public HeadFloor6Block(BlockBehaviour.Properties properties) {
        super(properties.dynamicShape());
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(PART, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    /** P1-22: Mirrors both {@link #FACING} and {@link #PART} via {@link HeadLayoutMath#mirrorPart6(int)}. */
    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE) return state;
        int part = state.getValue(PART);
        return rotate(state, mirror.getRotation(state.getValue(FACING)))
                .setValue(PART, HeadLayoutMath.mirrorPart6(part));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    @Override
    public boolean isPartMember() {
        return true;
    }

    @Override
    public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
        return pos.subtract(PackHeadCollisionGeometry.offset6(state.getValue(PART), state.getValue(FACING)));
    }

    @Override
    public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState ignored) {
        if (level == null || root == null) return Map.of();
        BlockState owner = level.getBlockState(root);
        if (owner.getBlock() instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock head && head.floorBlock() == this) {
            return head.partCells(level, root, owner);
        }
        if (owner.getBlock() instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock head && head.floorBlock() == this) {
            return head.partCells(level, root, owner);
        }
        return Map.of();
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        PartStructures.Root root = PartStructures.resolve(level, pos, state);
        return root == null ? ItemStack.EMPTY : root.state().getBlock().asItem().getDefaultInstance();
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var origin = params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return List.of();
        PartStructures.Root root = PartStructures.resolve(params.getLevel(), BlockPos.containing(origin), state);
        if (root != null && root.state().getBlock() instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock head) {
            return List.of(head.asItem().getDefaultInstance());
        }
        return List.of();
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        PartStructures.Root root = PartStructures.resolve(level, pos, state);
        if (!level.isClientSide && root != null) {
            level.destroyBlock(root.pos(), !player.isCreative(), player);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!level.isClientSide && !moving && !state.is(next.getBlock()) && !PartInstallation.mutating()) {
            PartStructures.Root root = PartStructures.resolve(level, pos, state);
            if (root != null) {
                PartInstallation.removeOtherCells(
                        level, pos, root.structure().partCells(level, root.pos(), root.state()));
            }
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                   Block block, BlockPos from, boolean moving) {
        if (level.isClientSide || moving || PartInstallation.mutating()) return;
        BlockPos root = partRoot(level, pos, state);
        if (level.hasChunkAt(root)) {
            BlockState owner = level.getBlockState(root);
            if (owner.getBlock() instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock crh1
                    && crh1.floorBlock() == this) {
                level.scheduleTick(root, crh1, 1);
            }
        }
    }
}
