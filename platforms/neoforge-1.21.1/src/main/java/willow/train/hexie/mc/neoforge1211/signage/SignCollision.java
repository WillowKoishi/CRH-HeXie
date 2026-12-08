package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Exact VoxelShapes for Z8 editable sign blocks (verbatim from {@code SignCollision}). */
public final class SignCollision {
    private static final VoxelShape SOUTH_PANEL = Block.box(0, 0, 15, 16, 16, 17);
    private static final VoxelShape EAST_PANEL = Block.box(15, 0, 0, 17, 16, 16);
    private static final VoxelShape NORTH_PANEL = Block.box(0, 0, -1, 16, 16, 1);
    private static final VoxelShape WEST_PANEL = Block.box(-1, 0, 0, 1, 16, 16);
    private static final VoxelShape SPEED_SLAB = Block.box(0, 8, 0, 16, 16, 16);

    private SignCollision() {}

    public static VoxelShape panelShape(BlockState state) {
        Direction facing = state.getValue(SignBlockBase.FACING);
        return switch (facing) {
            case NORTH -> NORTH_PANEL;
            case SOUTH -> SOUTH_PANEL;
            case WEST -> WEST_PANEL;
            default -> EAST_PANEL;
        };
    }

    public static VoxelShape speedSlabShape() {
        return SPEED_SLAB;
    }
}
