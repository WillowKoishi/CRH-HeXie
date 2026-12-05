package willow.train.hexie.compat.create.paint;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.SnapshotCarriageView;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;

/**
 * Allows Harmony Wrench (和谐扳手, non-sneaking right-click) to toggle the blue AC-cutout crown
 * ({@link BlockStateProperties#OPEN}) on assembled Create / Snapshot trains in-place.
 */
public final class CreateFreePaintRoofInteraction extends MovingInteractionBehaviour {
    @Override
    public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                           AbstractContraptionEntity entity) {
        var contraption = entity.getContraption();
        if (player.isSpectator() || !player.mayBuild() || player.level() != entity.level()
                || contraption == null || !entity.canInteractWithBlock(player, pos, 4)) {
            return false;
        }
        var info = contraption.getBlocks().get(pos);
        if (info == null || !info.state().is(HexieBridges.worldRegistry().blockInit().freePaintRoof())) {
            return false;
        }
        var stack = player.getItemInHand(hand);
        if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND
                && player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) {
            stack = player.getOffhandItem();
        }
        if (!(stack.getItem() instanceof FloorSwitcherItemView) || player.isShiftKeyDown()) {
            return false;
        }

        var frame = entity instanceof SnapshotCarriageView snapshot
                ? HexieBridges.createPlayer().frame(snapshot, 1) : null;
        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
        var from = frame == null ? entity.toLocalVector(eye, 1) : frame.local(eye);
        var to = frame == null ? entity.toLocalVector(end, 1) : frame.local(end);
        var hit = info.state().getShape(contraption.getContraptionWorld(), pos).clip(from, to, pos);
        if (hit == null) return false;

        Vec3 center = Vec3.atCenterOf(pos);
        Vec3 worldCenter = frame == null ? entity.toGlobalVector(center, 1) : frame.world(center);
        BlockPos worldPos = BlockPos.containing(worldCenter);
        if (!entity.level().mayInteract(player, worldPos)
                || !player.mayUseItemAt(worldPos, hit.getDirection(), stack)) {
            return false;
        }

        if (!entity.level().isClientSide) {
            BlockState next = info.state().cycle(BlockStateProperties.OPEN);
            entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
            entity.level().playSound(null, worldCenter.x, worldCenter.y, worldCenter.z,
                    next.getValue(BlockStateProperties.OPEN) ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                    SoundSource.BLOCKS, 0.7f, next.getValue(BlockStateProperties.OPEN) ? 1.15f : 0.92f);
        }
        return true;
    }
}
