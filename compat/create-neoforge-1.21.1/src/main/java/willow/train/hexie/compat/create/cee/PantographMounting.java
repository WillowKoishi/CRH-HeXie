package willow.train.hexie.compat.create.cee;

import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.base.space.BlockId;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;

public final class PantographMounting {
    static final ResourceLocation CEE_PANTOGRAPH = ResourceLocation.parse("electroenergetics:pantograph");
    // Stored only on the shadow. The native contraption omits HeXie roof blocks.
    public static final String OFFSET = "HeXieMountY";
    public static final String EXPANDABLE = "IsExpandable";

    public interface PawMount {
        double hexie$offset();
        void hexie$setExpandable(boolean expanded);
    }

    private PantographMounting() {}

    public static boolean isPaw(BlockId id) {
        return "pantographsandwires".equals(id.namespace()) && "pantograph".equals(id.path());
    }

    public static boolean isSupported(BlockId id) {
        return isPaw(id) || (CEE_PANTOGRAPH.getNamespace().equals(id.namespace())
                && CEE_PANTOGRAPH.getPath().equals(id.path()));
    }

    public static double renderOffset(BlockEntity entity) {
        if (entity instanceof PawMount mount && Double.isFinite(mount.hexie$offset())) return mount.hexie$offset();
        return offset(entity.getLevel(), entity.getBlockPos());
    }

    private static double captured(CompoundTag tag, BlockGetter world, BlockPos pos) {
        return tag != null && tag.contains(OFFSET) ? tag.getDouble(OFFSET) : offset(world, pos);
    }

    public static double offset(BlockGetter level, BlockPos pos) {
        var support = pos.below();
        var state = level.getBlockState(support);
        if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("hexie")) return 0;
        var shape = state.getShape(level, support);
        if (shape.isEmpty()) return 0;
        double top = shape.max(Direction.Axis.Y);
        return top > 0 && top < 1 ? top - 1 : 0;
    }

    public static double movingOffset(MovementContext context) {
        return captured(context.blockEntityData, context.contraption.getContraptionWorld(), context.localPos);
    }

    public static double movingOffset(Carriage carriage, BlockPos local) {
        var entity = carriage.anyAvailableEntity();
        if (entity == null || !(entity.getContraption() instanceof CarriageContraption view)) return 0;
        var block = view.getBlocks().get(local);
        if (block == null || !BuiltInRegistries.BLOCK.getKey(block.state().getBlock()).equals(CEE_PANTOGRAPH)) return 0;
        return captured(block.nbt(), view.getContraptionWorld(), local);
    }
}
