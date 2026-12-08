package willow.train.hexie.mc.neoforge1211.packs;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.carbody.PartBlockItem;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlock;

/**
 * Places a driving console and its bundled driver/cab seat together atomically at the exact cell floor
 * ({@code seatPos.getY() == root.getY()}); both remain independent blocks once placed
 * (matching original {@code DrivingConsoleItem} 1:1).
 */
public final class DrivingConsoleItem extends PartBlockItem {
    private final Supplier<? extends Block> seatBlock;

    public DrivingConsoleItem(Block block, Properties properties, Supplier<? extends Block> seatBlock) {
        super(block, properties);
        this.seatBlock = Objects.requireNonNull(seatBlock, "seatBlock");
    }

    public Supplier<? extends Block> seatBlock() {
        return seatBlock;
    }

    private Map<BlockPos, BlockState> placementCells(BlockPos root, BlockState state) {
        Direction facing = state.hasProperty(PackDrivingConsoleBlock.FACING)
                ? state.getValue(PackDrivingConsoleBlock.FACING)
                : Direction.NORTH;
        Map<BlockPos, BlockState> cells = new LinkedHashMap<>();
        cells.put(root, state);
        Block seat = seatBlock.get();
        BlockState seatState = seat.defaultBlockState();
        if (seatState.hasProperty(HorizontalDirectionalBlock.FACING)) {
            seatState = seatState.setValue(HorizontalDirectionalBlock.FACING, facing);
        }
        cells.put(root.relative(facing.getOpposite()), seatState);
        return cells;
    }

    private static boolean mayPlace(BlockPlaceContext context, BlockPos pos) {
        return context.getPlayer() == null
                || context.getPlayer().mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand());
    }

    @Override
    public boolean canFit(BlockPlaceContext context, BlockPos root, BlockState state) {
        return super.canFit(context, root, state)
                && PartInstallation.available(context.getLevel(), placementCells(root, state),
                        pos -> false, pos -> mayPlace(context, pos));
    }

    @Override
    protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
        return PartInstallation.install(context.getLevel(), placementCells(context.getClickedPos(), state),
                pos -> false, pos -> mayPlace(context, pos));
    }
}
