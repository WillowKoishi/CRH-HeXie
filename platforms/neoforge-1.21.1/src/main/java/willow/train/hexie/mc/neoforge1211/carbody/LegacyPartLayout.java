package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import willow.train.hexie.carbody.PartCatalog;

/** Explicit migration boundary: absent/false means the old single-root layout is still intact. */
public final class LegacyPartLayout {
    public static final BooleanProperty OCCUPIED = BooleanProperty.create("occupied");

    private LegacyPartLayout() {}

    public static BlockState placed(BlockState state) {
        return supports(state) ? state.setValue(OCCUPIED, true) : state;
    }

    public static boolean supports(BlockState state) {
        if (state.getBlock() instanceof PartStructure ps && ps.requiresLayoutMigration()) {
            return false;
        }
        return state.hasProperty(OCCUPIED)
                && PanelExtensionBridge.definitionOf(state).extension() == PartCatalog.Extension.SIDE;
    }

    public static Map<BlockPos, BlockState> cells(BlockGetter level, BlockPos root, BlockState state) {
        var result = new LinkedHashMap<BlockPos, BlockState>();
        result.put(root, state);
        if (!supports(state) || !state.getValue(OCCUPIED)) return result;
        var shape = state.getShape(level, root);
        if (shape.isEmpty()) return result;
        var bounds = shape.bounds();
        Direction.Axis normal = state.getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis();
        Direction.Axis tangent = normal == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
        for (int u = (int) Math.floor(bounds.min(tangent) + 1e-6); u < (int) Math.ceil(bounds.max(tangent) - 1e-6); u++) {
            for (int y = (int) Math.floor(bounds.minY + 1e-6); y < (int) Math.ceil(bounds.maxY - 1e-6); y++) {
                if (u == 0 && y == 0) continue;
                if (Math.abs(u) > 3 || Math.abs(y) > 3) {
                    throw new IllegalStateException("Vehicle side part exceeds its declared member range");
                }
                BlockPos offset = normal == Direction.Axis.X ? new BlockPos(0, y, u) : new BlockPos(u, y, 0);
                result.put(root.offset(offset), PartMemberBlock.withOwnerOffset(
                        NeoForgeCarbodyRegistries.VEHICLE_PART_MEMBER.get().defaultBlockState(),
                        new BlockPos(-offset.getX(), -offset.getY(), -offset.getZ())));
            }
        }
        return result;
    }

    public static void removed(Level level, BlockPos pos, BlockState old, BlockState next, boolean moving) {
        if (!moving && !old.is(next.getBlock()) && supports(old) && old.getValue(OCCUPIED)) {
            PartInstallation.removeOtherCells(level, pos, cells(level, pos, old));
        }
    }

    public static void schedule(Level level, BlockPos pos, BlockState state, boolean moving) {
        if (!level.isClientSide && !moving && !PartInstallation.mutating() && supports(state)) {
            level.scheduleTick(pos, state.getBlock(), 1);
        }
    }

    public static boolean upgrade(Level level, BlockPos root, BlockState state) {
        if (!supports(state)) return true;
        BlockState installed = placed(state);
        return PartInstallation.install(level, cells(level, root, installed), root::equals, pos -> true);
    }
}
