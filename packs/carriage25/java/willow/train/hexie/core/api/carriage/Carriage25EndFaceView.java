package willow.train.hexie.core.api.carriage;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.core.api.interaction.CouplerInteractionFilter;

/** Shared 25G DC600V end-face operations for placed blocks, Create contraption interaction, and client renderers. */
public interface Carriage25EndFaceView extends CouplerInteractionFilter {
    BlockState toggleVariant(BlockState state);
    void showVariant(Player player, BlockState state);
    String variantPropertyName();
    String variantSerializedName(BlockState state);
    BlockState toggleDoor(BlockState state);
    boolean isDoorOpen(BlockState state);
    boolean isDoorHit(BlockState state, float progress, Vec3 localFrom, Vec3 localTo, BlockPos pos);
}
