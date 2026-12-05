package willow.train.hexie.compat.create.interaction;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;

/**
 * Allows toggling custom keyframed moving doors on assembled Create trains by right-clicking either
 * the workbench anchor block or any of its cross-block collider proxies, updating all linked collider
 * open states and invalidating contraption colliders automatically.
 */
public final class ModelWorkbenchDoorInteraction extends MovingInteractionBehaviour {
    @Override
    public boolean handlePlayerInteraction(Player player, InteractionHand activeHand, BlockPos localPos,
                                           AbstractContraptionEntity contraptionEntity) {
        Contraption contraption = contraptionEntity.getContraption();
        StructureBlockInfo info = contraption.getBlocks().get(localPos);
        if (info == null) return false;

        var blocks = HexieBridges.worldRegistry().blockInit();
        BlockPos anchorLocal = localPos;
        if (info.state().is(blocks.modelWorkbenchCollider())) {
            // Find the linked workbench anchor block on this contraption
            BlockPos found = findAnchorForCollider(contraption, localPos);
            if (found == null) return false;
            anchorLocal = found;
            info = contraption.getBlocks().get(anchorLocal);
            if (info == null) return false;
        }
        if (!info.state().is(blocks.modelWorkbench()) || !info.state().hasProperty(BlockStateProperties.OPEN)) {
            return false;
        }
        ModelWorkbenchConfig cfg = ModelWorkbenchConfig.readNbt(info.nbt());
        if (!cfg.hasDoorRoots()) return false;

        boolean nextOpen = !info.state().getValue(BlockStateProperties.OPEN);
        if (!player.level().isClientSide) {
            BlockState nextAnchor = info.state().setValue(BlockStateProperties.OPEN, nextOpen);
            setContraptionBlockData(contraptionEntity, anchorLocal,
                    new StructureBlockInfo(anchorLocal, nextAnchor, info.nbt()));

            // Update any collider blocks within the collision range of this anchor
            for (var entry : contraption.getBlocks().entrySet()) {
                BlockPos bp = entry.getKey();
                StructureBlockInfo ci = entry.getValue();
                if (!ci.state().is(blocks.modelWorkbenchCollider())) continue;
                if (bp.distManhattan(anchorLocal) > 36) continue;
                if (ci.state().hasProperty(BlockStateProperties.OPEN)
                        && ci.state().getValue(BlockStateProperties.OPEN) != nextOpen) {
                    setContraptionBlockData(contraptionEntity, bp,
                            new StructureBlockInfo(bp, ci.state().setValue(BlockStateProperties.OPEN, nextOpen), ci.nbt()));
                }
            }
            contraption.invalidateColliders();
            player.level().playSound(null, contraptionEntity.blockPosition(),
                    nextOpen ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                    SoundSource.BLOCKS, 0.7f, 1.0f);
        }
        return true;
    }

    private static BlockPos findAnchorForCollider(Contraption contraption, BlockPos colliderLocal) {
        var blocks = HexieBridges.worldRegistry().blockInit();
        BlockPos best = null;
        int bestDist = Integer.MAX_VALUE;
        for (var entry : contraption.getBlocks().entrySet()) {
            if (entry.getValue().state().is(blocks.modelWorkbench())) {
                int d = entry.getKey().distManhattan(colliderLocal);
                if (d < bestDist && d <= 36) {
                    bestDist = d;
                    best = entry.getKey();
                }
            }
        }
        return best;
    }
}
