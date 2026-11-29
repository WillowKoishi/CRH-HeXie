package willow.train.hexie.compat.create.block;

import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.api.contraption.transformable.MovedBlockTransformerRegistries;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.Rotation;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.api.interaction.HexieTransformableBlockEntity;

public final class CreateHeadTransformCompat {
    private CreateHeadTransformCompat() {}

    public static void register() {
        MovedBlockTransformerRegistries.BLOCK_ENTITY_TRANSFORMERS.register(
                HexieBridges.worldRegistry().crh2aHeadBlockEntity(), (entity, transform) -> {
                    if (entity instanceof HexieTransformableBlockEntity head) {
                        head.transformLongitudinal(transform::unapplyWithoutOffset, transform::applyWithoutOffsetUncentered);
                    }
                });
        MovedBlockTransformerRegistries.BLOCK_ENTITY_TRANSFORMERS.register(
                HexieBridges.worldRegistry().blockEntitiesInit().freePlace(), (entity, transform) -> {
                    if (entity instanceof FreePlaceBlockEntityView freePlace) {
                        Rotation rot = (transform.rotationAxis == null || transform.rotationAxis == Direction.Axis.Y)
                                ? transform.rotation : Rotation.NONE;
                        freePlace.setConfig(freePlace.config().transform(transform.mirror, rot));
                    }
                });
        // Every two-block DoorBlock (including pack doors such as carriage25g_folding_door) must be brittle so
        // Create's Contraption.addBlocksToWorld places both halves in pass 2 without DoorBlock.updateShape erasing them.
        BlockMovementChecks.registerBrittleCheck(state ->
                state.getBlock() instanceof DoorBlock
                        ? BlockMovementChecks.CheckResult.SUCCESS
                        : BlockMovementChecks.CheckResult.PASS);
    }
}
