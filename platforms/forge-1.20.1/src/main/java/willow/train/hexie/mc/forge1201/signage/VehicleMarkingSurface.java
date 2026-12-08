package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.SignTypography;

/** The panel block owns placement geometry; the root block entity owns editable marking content. */
public interface VehicleMarkingSurface {
    BlockPos markingRoot(BlockGetter level, BlockPos pos, BlockState state);

    AABB markingBounds(BlockState state);

    AABB markingRenderBounds(BlockState state);

    double markingDepth(double localY);

    default double harmonyMarkingOffsetY() {
        return 0d;
    }

    default PanelMarkingStyle defaultMarkingStyle() {
        return PanelMarkingStyle.EMU_3;
    }

    default int defaultMarkingColor() {
        return SignTypography.EMU_DARK;
    }

    /** Optional placement-bounds override for multi-cell curved panels (e.g. CRH2PartBlock). */
    default AABB displayPlacementBounds(BlockState state) {
        return null;
    }

    default Direction markingFacing(BlockState state) {
        return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
    }

    default int markingSlots(BlockState state) {
        return markingBounds(state).getXsize() > 1.5 ? 2 : 1;
    }

    default int markingSlot(BlockState state, BlockPos root, Vec3 hit) {
        AABB bounds = markingBounds(state);
        double x = hit.x - root.getX() - 0.5;
        double z = hit.z - root.getZ() - 0.5;
        double localX = 0.5 + switch (markingFacing(state)) {
            case EAST -> z;
            case SOUTH -> -x;
            case WEST -> -z;
            default -> x;
        };
        return markingSlots(state) > 1 && localX >= (bounds.minX + bounds.maxX) / 2d ? 1 : 0;
    }
}
