package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackTargetingBlockItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries.TrackBed;

/** Shared validation and server/client painting helpers for straight and curved ballast tracks. */
public final class TrackBallast {
    private TrackBallast() {}

    public static boolean enabled(BlockState state) {
        return state.getBlock() instanceof TrackBlock track
                && CreateTrackRegistries.bed(track.getMaterial()) == TrackBed.BALLAST;
    }

    public static boolean canPaint(Player player, ItemStack stack) {
        return fillState(player, stack) != null;
    }

    /** Both straight and curved track validate the exact block state whose material they store. */
    public static BlockState fillState(Player player, ItemStack stack) {
        if (!player.mayBuild() || player.isSpectator() || player.isShiftKeyDown()
                || !(stack.getItem() instanceof BlockItem item)
                || item instanceof TrackTargetingBlockItem
                || item.getBlock() instanceof TrackBlock) {
            return null;
        }
        BlockState state = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY)
                .apply(item.getBlock().defaultBlockState());
        var world = EmptyBlockGetter.INSTANCE;
        return state.getRenderShape() == RenderShape.MODEL
                && state.isCollisionShapeFullBlock(world, BlockPos.ZERO)
                && Block.isShapeFullBlock(state.getShape(world, BlockPos.ZERO)) ? state : null;
    }

    public static boolean apply(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player) {
        if (!enabled(state)) {
            return false;
        }
        BlockState texture = fillState(player, stack);
        if (texture == null) {
            return false;
        }
        if (!level.isClientSide && level.mayInteract(player, pos)) {
            // Let TrackBlock handle station clicks, including creative placement with any held block.
            for (var area : StationBlockEntity.assemblyAreas.get(level).values()) {
                if (area.isInside(pos)) {
                    return false;
                }
            }
            if (!state.getValue(TrackBlock.HAS_BE)) {
                level.setBlockAndUpdate(pos, state.setValue(TrackBlock.HAS_BE, true));
            }
            if (level.getBlockEntity(pos) instanceof TrackBlockEntity track) {
                paint(track, null, texture);
                for (var curve : track.getConnections().values()) {
                    if (CreateTrackRegistries.bed(curve.getMaterial()) == TrackBed.BALLAST) {
                        paint(track, curve.getKey(), texture);
                    }
                }
            }
        }
        return true;
    }

    public static void paint(TrackBlockEntity track, BlockPos target, BlockState state) {
        ((BallastData) track).hexie$setBallast(target, state);
        if (target != null && track.getLevel() != null && track.getLevel().hasChunkAt(target)
                && track.getLevel().getBlockEntity(target) instanceof TrackBlockEntity other) {
            ((BallastData) other).hexie$setBallast(track.getBlockPos(), state);
        }
    }
}
