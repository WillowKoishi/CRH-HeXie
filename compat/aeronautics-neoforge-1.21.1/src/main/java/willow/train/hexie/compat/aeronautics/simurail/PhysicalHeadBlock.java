package willow.train.hexie.compat.aeronautics.simurail;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;

/** One CRH2A fishhead item, with the SimuRail physical bogey control block protruding one cell behind its floor. */
public final class PhysicalHeadBlock extends Crh2aHeadBlocks.Crh2aHeadBlock {
    private final Supplier<Block> controller;

    public PhysicalHeadBlock(Properties properties, Supplier<Block> controller) {
        super(properties);
        this.controller = controller;
    }

    @Override
    public boolean hasPhysicalBogey() {
        return true;
    }

    @Override
    public boolean requiresTrackForBogey() {
        return false;
    }

    @Override
    public BlockPlaceContext placementContext(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        if (!face.getAxis().isHorizontal() || context.replacingClickedOnBlock()) return context;
        BlockPos rear = context.getClickedPos().relative(face.getOpposite());
        if (!context.getLevel().getBlockState(rear).canBeReplaced()) {
            BlockPos root = context.getClickedPos().relative(face);
            BlockPlaceContext shifted = BlockPlaceContext.at(context, root, face);
            return shifted.getClickedPos().equals(root) && shifted.canPlace() ? shifted : null;
        }
        return context;
    }

    @Override
    public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
        Map<BlockPos, BlockState> cells = new LinkedHashMap<>(super.partCells(level, root, state));
        Direction facing = state.getValue(FACING);
        BlockPos control = root.relative(facing.getOpposite());
        Block block = controller.get();
        BlockState previous = level instanceof Level world && !world.hasChunkAt(control)
                ? block.defaultBlockState()
                : level.getBlockState(control);
        cells.put(control, (previous.is(block) ? previous : block.defaultBlockState()).setValue(FACING, facing));
        return cells;
    }

    @Override
    public void bogeyChanged(Crh2aHeadBlocks.Crh2aHeadBlockEntity head) {
        Level level = head.getLevel();
        if (level == null || level.isClientSide || head.isCarriageView()
                || level.getBlockEntity(head.getBlockPos()) != head) {
            return;
        }
        BlockPos control = head.getBlockPos().relative(head.getBlockState().getValue(FACING).getOpposite());
        if (level.getBlockEntity(control) instanceof Crh2aHeadBlocks.HeadController bogey) {
            bogey.syncFromHead(head);
        }
    }

    @Override
    public void onBlockStateChange(LevelReader world, BlockPos root, BlockState before, BlockState after) {
        if (!(world instanceof Level level) || level.isClientSide || PartInstallation.mutating()
                || !before.is(this) || !after.is(this) || before.getValue(FACING) == after.getValue(FACING)) {
            super.onBlockStateChange(world, root, before, after);
            return;
        }
        BlockPos oldControl = root.relative(before.getValue(FACING).getOpposite());
        Crh2aHeadBlocks.HeadController oldBogey = level.getBlockEntity(oldControl) instanceof Crh2aHeadBlocks.HeadController b ? b : null;
        CompoundTag settings = oldBogey == null ? new CompoundTag() : oldBogey.safeSettings();
        CompoundTag saved = oldBogey == null ? null : oldBogey.asBlockEntity().saveWithFullMetadata(level.registryAccess());
        BlockPos newControl = root.relative(after.getValue(FACING).getOpposite());
        super.onBlockStateChange(world, root, before, after);
        Map<BlockPos, BlockState> oldCells = partCells(level, root, before);
        Map<BlockPos, BlockState> newCells = partCells(level, root, after);
        boolean available = PartInstallation.available(level, newCells,
                pos -> level.getBlockState(pos).equals(oldCells.get(pos)), pos -> true);
        if (available && oldBogey != null) {
            oldBogey.beforeMove(newControl);
        }
        boolean installed = available && PartInstallation.replace(level, oldCells, newCells, pos -> false, pos -> true, () -> {
            if (saved == null || !(level.getBlockEntity(newControl) instanceof Crh2aHeadBlocks.HeadController moved)) return;
            CompoundTag data = saved.copy();
            data.putInt("x", newControl.getX());
            data.putInt("y", newControl.getY());
            data.putInt("z", newControl.getZ());
            data.remove("pivot");
            data.remove("pivot_offset");
            data.remove("pivot_rot");
            moved.asBlockEntity().loadWithComponents(data, level.registryAccess());
            moved.afterMove();
        });
        if (!installed) {
            PartInstallation.install(level, Map.of(root, before), root::equals, pos -> true);
            if (oldBogey != null) {
                oldBogey.beforeMove(oldControl);
            }
        }
        if (level.getBlockEntity(root) instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity head) {
            if (!settings.isEmpty()) {
                head.updatePhysicalBogeyData(settings);
            }
            if (installed) {
                bogeyChanged(head);
            }
        }
    }
}
